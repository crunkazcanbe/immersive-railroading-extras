package com.dogpound.railmap.env7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Disruptions;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.weather.TilePumpStation;
import com.dogpound.railmap.weather.Weather;
import com.dogpound.railmap.weather.WeatherData;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Flood Barrier Control Desk (batch 7 #91 - extends the drainage of the weather cells, the pump stations and the flood
 * warning outstation). It works up to eight real Flood Gate blocks (hydraulic flap gates - a closed gate is a solid wall)
 * and three barrier drainage pumps, and watches two levels:
 * <ul>
 *   <li>RIVER STAGE outside the barrier: the real water standing against each gate's river side (blocks = metres) plus the
 *   river's rain surge (it rises in rain, much faster in a thunderstorm, and falls slowly after);</li>
 *   <li>INSIDE: the water in the protected cell's track formation (the weather model, mm; 150 mm = the rail head).</li>
 * </ul>
 * River over the sill pours in through every OPEN gate (a weir: q ~ h^1.5) and floods the formation; the pumps take it
 * back out (0.8 mm/s each, 22 kW). AUTO closes every gate when the stage reaches the CLOSE AT setting; opening again needs
 * the AUTHORITY key. A closed gate closes the line through it (a real incident hold the driverless trains obey), a
 * formation over the rail head closes the protected section, and ALERT puts a 30 km/h flood-watch TSR over it.
 * Supply 240 / 480 V (pumps + the gates' hydraulic power pack) and 12 V control.
 */
public class TileFloodDesk extends P7Tile {
    static final int GATES = 8;
    static final double[] CLOSE_AT = {0.3, 0.5, 0.8, 1.0};
    static final String[] LEVELS = {"NORMAL", "ALERT", "ALARM", "FLOOD"};
    static final double PUMP_W = 22_000, PACK_W = 7_500, PUMP_MM_S = 0.8, MOVE_S = 10;

    final long[] gate = new long[GATES];
    final int[] moveT = new int[GATES];
    final boolean[] moveClose = new boolean[GATES], jam = new boolean[GATES];
    final boolean[] run = new boolean[3];
    final double[] runMin = new double[3];
    final boolean[] seized = new boolean[3];
    long section = Long.MIN_VALUE;
    double surge, stage, inside, rate, inflow;
    final double[] hist = new double[30];
    int hi, level, tsrId;
    boolean tsrAuto, manualHold, autoClosed;
    long forcedUntil;
    /** the line holds this desk keeps (in memory, like the incident holds: re-made after a restart) */
    final transient Set<Long> holding = new HashSet<>();

    public TileFloodDesk() { super(new Supply(Elec.Level.AC240, Elec.Level.AC480)); Arrays.fill(gate, Long.MIN_VALUE); }

    @Override public String wiredName() { return "Flood barrier desk " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() {
        return !powered() ? "dark - no 12 V" : String.format(Locale.ROOT, "%s · river %.2f m (close at %.1f) · inside %.0f mm · gates %d/%d closed · pumps %d%s",
                LEVELS[level], stage, closeAt(), inside, closedCount(), gateCount(), runCount(), mains.ok ? "" : " · NO SUPPLY");
    }
    @Override public int wiredLamp() { return !powered() ? 3 : level >= 2 ? 3 : level == 1 ? 2 : 1; }

    double closeAt() { return CLOSE_AT[Math.floorMod(ctl.get("s_close"), CLOSE_AT.length)]; }
    boolean auto() { return ctl.get("s_mode") == 1; }
    int pumpMode() { return Math.floorMod(ctl.get("s_pumps"), 3); }
    boolean auth() { return ctl.get("k_auth") == 1; }
    int sel() { return Math.floorMod(ctl.get("s_gate"), GATES); }
    BlockPos sectionPos() { return section == Long.MIN_VALUE ? pos : BlockPos.fromLong(section); }
    WeatherData.Cell cell() { return Weather.cell(world, sectionPos()); }

    IBlockState gateState(int i) {
        if (gate[i] == Long.MIN_VALUE) return null;
        BlockPos p = BlockPos.fromLong(gate[i]);
        if (!world.isBlockLoaded(p)) return null;
        IBlockState s = world.getBlockState(p);
        return s.getBlock() instanceof BlockFloodGate ? s : null;
    }
    int gateCount() { int n = 0; for (long g : gate) if (g != Long.MIN_VALUE) n++; return n; }
    int closedCount() { int n = 0; for (int i = 0; i < GATES; i++) { IBlockState s = gateState(i); if (s != null && BlockFloodGate.closed(s)) n++; } return n; }
    int runCount() { int n = 0; for (boolean r : run) if (r) n++; return n; }

    /** water standing against a gate's river side, in blocks (= metres) */
    double depthAt(int i) {
        IBlockState s = gateState(i);
        if (s == null) return 0;
        BlockPos r = BlockPos.fromLong(gate[i]).offset(BlockFloodGate.river(s));
        int n = 0;
        while (n < 6 && world.getBlockState(r.up(n)).getMaterial() == Material.WATER) n++;
        return n;
    }

    /** the river's rain surge, metres per second of game time for a precipitation level 0-3 (rise minus recession) */
    static double surgeRate(int precip) { return (precip >= 3 ? 0.0025 : precip == 2 ? 0.0008 : precip == 1 ? 0.0002 : 0) - 0.0003; }
    /** weir flow through one open gate, mm of formation water per second, for river stage h metres over the sill */
    static double weir(double h) { return h <= 0.15 ? 0 : 2.5 * Math.pow(h - 0.15, 1.5); }
    static int levelOf(double stage, double closeAt, double inside) {
        return inside >= 225 ? 3 : inside >= 150 || stage >= closeAt ? 2 : inside >= 60 || stage >= closeAt - 0.2 ? 1 : 0;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 3) return;
        WeatherData.Cell c = cell();
        int precip = Weather.on() ? c.precip : world.isThundering() ? 3 : world.isRaining() ? 2 : 0;
        surge = E7.clamp(surge + surgeRate(precip), 0, 3);
        double real = 0; for (int i = 0; i < GATES; i++) real = Math.max(real, depthAt(i));
        stage = real + surge;
        boolean on = live() && ctl.get("m_estop") == 0;

        // gates: the hydraulic pack moves them (10 s each)
        double packW = 0;
        for (int i = 0; i < GATES; i++) {
            if (moveT[i] <= 0) continue;
            if (!on) { moveT[i] = 0; event("GATE " + (i + 1) + " STOPPED MID-TRAVEL - " + (ctl.get("m_estop") == 1 ? "E-STOP" : "no power")); continue; }
            packW += PACK_W;
            if (--moveT[i] > 0) continue;
            BlockPos gp = BlockPos.fromLong(gate[i]);
            if (BlockFloodGate.set(world, gp, moveClose[i])) { jam[i] = false; event("GATE " + (i + 1) + (moveClose[i] ? " CLOSED" : " OPEN") + " at " + gp.getX() + "," + gp.getZ()); }
            else { jam[i] = true; trip("jam" + i, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "FLOOD GATE " + (i + 1) + " FAILED TO CLOSE at " + gp.getX() + "," + gp.getZ() + " - obstructed"); }
        }

        // inflow through open gates over the sill
        inflow = 0;
        if (Env7Config.floodInflow && Weather.on()) {
            for (int i = 0; i < GATES; i++) { IBlockState s = gateState(i); if (s != null && !BlockFloodGate.closed(s)) inflow += weir(stage); }
            inflow = Math.min(inflow, 20);
            if (inflow > 0) { c.water += inflow; WeatherData.get(world).markDirty(); }
        }

        // drainage pumps: duty at 40 mm, assist at 100 mm, the third at 180, all stop under 10 mm; HAND runs all three
        boolean[] want = new boolean[3];
        int pm = pumpMode();
        if (on && pm == 2) Arrays.fill(want, true);
        else if (on && pm == 1) {
            boolean any = runCount() > 0;
            want[0] = c.water > 40 || any && c.water > 10;
            want[1] = c.water > 100 || run[1] && c.water > 10;
            want[2] = c.water > 180 || run[2] && c.water > 10;
        }
        double need = packW;
        for (int i = 0; i < 3; i++) { if (seized[i]) want[i] = false; if (want[i]) need += PUMP_W; }
        double share = mainsTick(need);
        boolean supplyOk = need == 0 || share > 0.5;
        postLoad(need * Math.min(1, share));
        for (int i = 0; i < 3; i++) {
            run[i] = want[i] && supplyOk;
            if (!run[i]) continue;
            runMin[i] += 1 / 60.0;
            c.water = Math.max(0, c.water - PUMP_MM_S);
            if (runMin[i] > 400 && !seized[i]) { seized[i] = true; run[i] = false; trip("seize" + i, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "FLOOD BARRIER PUMP " + (i + 1) + " SEIZED at " + at() + " - overdue service"); }
        }
        if (runCount() > 0) WeatherData.get(world).markDirty();
        inside = c.water;
        if (age % 200 == 3) { hist[hi % hist.length] = inside; hi++; }
        int n = Math.min(hi, hist.length);
        double oldest = n == 0 ? inside : hist[hi >= hist.length ? hi % hist.length : 0];
        rate = n < 2 ? 0 : (inside - oldest) / (n * 10 / 60.0);

        // levels, AUTO close
        int was = level;
        level = levelOf(stage, closeAt(), inside);
        if (level != was) event("LEVEL " + LEVELS[level] + String.format(Locale.ROOT, " - river %.2f m, inside %.0f mm", stage, inside));
        if (on && auto() && stage >= closeAt() && !autoClosed) {
            int k = 0;
            for (int i = 0; i < GATES; i++) if (startMove(i, true)) k++;
            autoClosed = true;
            if (k > 0) event(String.format(Locale.ROOT, "AUTO CLOSE: river %.2f m reached %.1f m - %d gate(s) closing", stage, closeAt(), k));
        }
        if (stage < closeAt() - 0.25) autoClosed = false;

        lineControl(c, on);
        if (forcedUntil != 0 && world.getTotalWorldTime() >= forcedUntil) { forcedUntil = 0; for (TilePumpStation p : cellPumps()) p.force(false); note("cell pump stations back on their float switches"); }

        standing("alert", powered() && level == 1, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "FLOOD BARRIER " + at() + " ALERT: river " + String.format(Locale.ROOT, "%.2f m", stage));
        standing("alarm", powered() && level >= 2, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MAJOR, "FLOOD BARRIER " + at() + " " + LEVELS[Math.max(2, level)] + String.format(Locale.ROOT, ": river %.2f m, formation %.0f mm", stage, inside));
        standing("pump", powered() && !supplyOk, AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, "FLOOD BARRIER " + at() + " PUMPS / GATES NO SUPPLY: " + mains.what);
        standing("inflow", powered() && inflow > 0.5, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MAJOR, "FLOOD BARRIER " + at() + " RIVER POURING IN THROUGH OPEN GATES");

        boolean p = powered();
        put("pwr", p); put("sup", p && mains.ok); put("auto", p && auto()); put("alert", p && level == 1); put("alarm", p && level == 2); put("flood", p && level == 3);
        put("holdl", p && !holding.isEmpty()); put("tsrl", p && E7.tsrLive(world, tsrId)); put("inflow", p && inflow > 0); put("rain", p && precip >= 2);
        put("pf", p && (seized[0] || seized[1] || seized[2] || !supplyOk)); put("est", p && ctl.get("m_estop") == 1);
        for (int i = 0; i < 3; i++) put("p" + (i + 1), p && run[i]);
        for (int i = 0; i < GATES; i++) {
            IBlockState s = gateState(i);
            String k = String.valueOf(i + 1);
            put("gc" + k, p && s != null && BlockFloodGate.closed(s) && moveT[i] == 0);
            put("go" + k, p && s != null && !BlockFloodGate.closed(s) && moveT[i] == 0);
            put("gm" + k, p && (moveT[i] > 0 || jam[i]));
            put("gs" + k, p && sel() == i);
        }
        put("stg", (int) Math.round(stage * 100)); put("ing", (int) Math.round(inside)); put("rtg", (int) Math.round(Math.max(0, rate) * 10));
        text("stage", String.format(Locale.ROOT, "%.2f M", stage));
        text("inside", String.format(Locale.ROOT, "%.0f MM", inside));
        text("rate", String.format(Locale.ROOT, "%+.1f MM/MIN", rate));
        text("thr", String.format(Locale.ROOT, "CLOSE %.1f M", closeAt()));
        text("rainx", new String[]{"DRY", "LIGHT RAIN", "RAIN", "STORM"}[Math.max(0, Math.min(3, precip))]);
        text("gsel", gateText(sel()));
        text("line", !powered() ? "" : !mains.ok ? "NO SUPPLY" : LEVELS[level] + (holding.isEmpty() ? "" : " LINE CLOSED"));
    }

    String gateText(int i) {
        if (gate[i] == Long.MIN_VALUE) return "G" + (i + 1) + " NOT LINKED";
        IBlockState s = gateState(i);
        if (s == null) return "G" + (i + 1) + " LOST";
        return "G" + (i + 1) + " " + (jam[i] ? "JAMMED" : moveT[i] > 0 ? (moveClose[i] ? "CLOSING " : "OPENING ") + moveT[i] + "S" : BlockFloodGate.closed(s) ? "CLOSED" : "OPEN") + String.format(Locale.ROOT, " %.1fM", depthAt(i));
    }

    boolean startMove(int i, boolean close) {
        IBlockState s = gateState(i);
        if (s == null || moveT[i] > 0 || BlockFloodGate.closed(s) == close) return false;
        moveT[i] = (int) MOVE_S; moveClose[i] = close; jam[i] = false;
        return true;
    }

    /** the line through closed gates and over a flooded formation is closed; ALERT = 30 km/h flood-watch TSR */
    void lineControl(WeatherData.Cell c, boolean on) {
        Set<Long> want = new HashSet<>();
        if (Env7Config.floodHolds) {
            for (int i = 0; i < GATES; i++) { IBlockState s = gateState(i); if (s != null && BlockFloodGate.closed(s)) want.add(gate[i]); }
            if (inside >= 150 || manualHold) want.add(sectionPos().toLong());
        }
        for (Long k : want) if (!holding.contains(k)) {
            BlockPos b = BlockPos.fromLong(k);
            boolean sec = k == sectionPos().toLong() && (inside >= 150 || manualHold);
            Disruptions.hold(world, "env7flood:" + pos.toLong() + ":" + k, sec ? "flooded formation / barrier closure" : "flood gate closed", b.getX() + 0.5, b.getY(), b.getZ() + 0.5, sec ? 40 : 10);
            event("LINE CLOSED at " + b.getX() + "," + b.getZ() + (sec ? " (protected section)" : " (gate closed)"));
        }
        for (Long k : new ArrayList<>(holding)) if (!want.contains(k)) {
            Disruptions.release(world, "env7flood:" + pos.toLong() + ":" + k, "flood barrier: clear");
            BlockPos b = BlockPos.fromLong(k);
            event("LINE REOPENED at " + b.getX() + "," + b.getZ());
        }
        holding.clear(); holding.addAll(want);
        if (on && auto()) {
            if (level >= 1 && !E7.tsrLive(world, tsrId)) { tsrId = E7.tsr(world, tsrId, "flood watch " + Weather.name(c), sectionPos(), 48, 30, wiredName()); tsrAuto = true; event("FLOOD-WATCH TSR 30 km/h requested (#" + tsrId + ")"); }
            else if (level == 0 && tsrAuto && E7.tsrLive(world, tsrId)) { tsrId = E7.lift(world, tsrId, wiredName()); tsrAuto = false; event("flood-watch TSR lifted"); }
        }
    }

    void releaseAll() { for (Long k : holding) Disruptions.release(world, "env7flood:" + pos.toLong() + ":" + k, "flood barrier desk removed"); holding.clear(); }

    @Override public void invalidate() { if (world != null && !world.isRemote && !holding.isEmpty() && world.getTileEntity(pos) != this) releaseAll(); super.invalidate(); }

    List<TilePumpStation> cellPumps() {
        List<TilePumpStation> l = new ArrayList<>();
        BlockPos s = sectionPos();
        for (TilePumpStation p : TilePumpStation.all(world)) if (p.getPos().getX() >> 6 == s.getX() >> 6 && p.getPos().getZ() >> 6 == s.getZ() >> 6) l.add(p);
        return l;
    }

    int find() {
        List<BlockPos> f = new ArrayList<>();
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int dx = -48; dx <= 48; dx++) for (int dz = -48; dz <= 48; dz++) {
            if (!world.isBlockLoaded(q.setPos(pos.getX() + dx, pos.getY(), pos.getZ() + dz))) continue;
            for (int dy = -8; dy <= 8; dy++) if (world.getBlockState(q.setPos(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz)).getBlock() instanceof BlockFloodGate) f.add(q.toImmutable());
        }
        f.sort(Comparator.comparingDouble(b -> b.distanceSq(pos)));
        Arrays.fill(gate, Long.MIN_VALUE);
        for (int i = 0; i < Math.min(GATES, f.size()); i++) gate[i] = f.get(i).toLong();
        controlsChanged();
        return Math.min(GATES, f.size());
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.equals("section")) { section = pick.toLong(); event("PROTECTED SECTION set to " + pick.getX() + "," + pick.getZ() + " by " + who(who)); controlsChanged(); return "§aProtected section: weather cell " + Weather.name(Weather.cell(world, pick)); }
        if (control.equals("gate") || control.startsWith("gs") || control.startsWith("gc") || control.startsWith("go")) {
            if (!(world.getBlockState(pick).getBlock() instanceof BlockFloodGate)) return "§cThat is not a Flood Gate";
            for (long g : gate) if (g == pick.toLong()) return "§7Already linked";
            int i = sel();
            gate[i] = pick.toLong(); moveT[i] = 0; jam[i] = false;
            event("GATE " + (i + 1) + " linked at " + pick.getX() + "," + pick.getY() + "," + pick.getZ());
            controlsChanged();
            return "§aGate " + (i + 1) + " linked (turn GATE to choose the slot)";
        }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "close": case "open": {
                String l = lockedOut(p); if (l != null) return l;
                if (ctl.get("m_estop") == 1) return "§cE-STOP is in - pull it out";
                boolean close = id.equals("close");
                if (!close && !auth()) return "§cOpening a flood gate needs the AUTHORITY key";
                int i = sel();
                if (gateState(i) == null) return "§cGate " + (i + 1) + " is not linked (Signal-Wrench a gate onto GATE, or FIND)";
                if (!startMove(i, close)) return "§7Gate " + (i + 1) + " is already " + (close ? "closed" : "open") + " or moving";
                note("GATE " + (i + 1) + (close ? " CLOSE" : " OPEN") + " by " + who(p));
                return (close ? "§eGate " : "§aGate ") + (i + 1) + (close ? " closing" : " opening") + " - 10 s";
            }
            case "closeall": case "openall": {
                String l = lockedOut(p); if (l != null) return l;
                if (ctl.get("m_estop") == 1) return "§cE-STOP is in";
                boolean close = id.equals("closeall");
                if (!close && !auth()) return "§cOpening the barrier needs the AUTHORITY key";
                int k = 0; for (int i = 0; i < GATES; i++) if (startMove(i, close)) k++;
                event((close ? "CLOSE ALL" : "OPEN ALL") + " by " + who(p) + " - " + k + " gate(s)");
                return k == 0 ? "§7Nothing to move" : "§e" + k + " gate(s) " + (close ? "closing" : "opening");
            }
            case "find": { int n = find(); event("FIND: " + n + " flood gate(s) within 48 blocks"); return "§a" + n + " flood gate(s) linked"; }
            case "pumps": {
                if (!powered()) return "§cNo 12 V";
                List<TilePumpStation> l = cellPumps();
                if (l.isEmpty()) return "§7No drainage pump station in the protected cell";
                for (TilePumpStation ps : l) ps.force(true);
                forcedUntil = world.getTotalWorldTime() + 12000;
                event("CELL PUMP STATIONS FORCED ON (" + l.size() + ") by " + who(p) + " for 10 min");
                return "§a" + l.size() + " pump station(s) forced on for 10 min";
            }
            case "tsr": {
                if (!powered()) return "§cNo 12 V";
                if (E7.tsrLive(world, tsrId)) { tsrId = E7.lift(world, tsrId, who(p)); tsrAuto = false; event("FLOOD-WATCH TSR lifted by " + who(p)); return "§eTSR being taken out"; }
                tsrId = E7.tsr(world, 0, "flood watch " + Weather.name(cell()), sectionPos(), 48, 30, who(p) + " (flood barrier)"); tsrAuto = false;
                event("FLOOD-WATCH TSR 30 km/h (#" + tsrId + ") by " + who(p));
                return "§6Flood-watch TSR 30 km/h requested (#" + tsrId + ")";
            }
            case "hold": {
                if (!powered()) return "§cNo 12 V";
                if (!Env7Config.floodHolds) return "§7Line closures are switched off in the config";
                if (manualHold && !auth()) return "§cReopening the line needs the AUTHORITY key";
                manualHold = !manualHold; event((manualHold ? "PROTECTED SECTION CLOSED" : "PROTECTED SECTION REOPENED") + " by " + who(p));
                return manualHold ? "§cProtected section CLOSED to trains" : "§aProtected section reopened";
            }
            case "ack": for (int i = 0; i < GATES; i++) { jam[i] = false; AlarmManager.get(world).clear("p7:" + pos.toLong() + ":jam" + i); } return "§7Acknowledged";
            case "svc": {
                if (!auth()) return "§cService needs the AUTHORITY key (isolates the pumps)";
                for (int i = 0; i < 3; i++) { runMin[i] = 0; seized[i] = false; AlarmManager.get(world).clear("p7:" + pos.toLong() + ":seize" + i); }
                event("BARRIER PUMPS SERVICED by " + who(p));
                return "§aAll three pumps serviced";
            }
            case "gate": return "§7Hold a Signal Wrench: pick a Flood Gate, then click GATE (slot = the GATE selector)";
            case "section": return "§7Hold a Signal Wrench: pick a block on the protected railway, then click SECTION";
            case "m_estop":
                if (ctl.get("m_estop") == 0) { ctl.set("m_estop", 1); Arrays.fill(moveT, 0); event("E-STOP by " + who(p)); return "§cE-STOP - gate motors and pumps stopped"; }
                return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Flood Barrier Control Desk " + at(), !powered() ? "§cNO 12 V" : "§f" + LEVELS[level], page, "LIVE", "GATES", "PUMPS", "LOG");
        switch (page) {
            case 1 -> {
                for (int i = 0; i < GATES; i++) {
                    if (gate[i] == Long.MIN_VALUE) { s.line("§8G" + (i + 1) + " - not linked"); continue; }
                    BlockPos g = BlockPos.fromLong(gate[i]);
                    s.line((sel() == i ? "§e> " : "§f  ") + gateText(i) + String.format(Locale.ROOT, " §7at %d %d %d", g.getX(), g.getY(), g.getZ()));
                }
                s.button("closeall", "CLOSE ALL", Scr.AMBER).button("openall", "OPEN ALL", Scr.GREEN).button("find", "FIND GATES", Scr.BLUE);
            }
            case 2 -> {
                for (int i = 0; i < 3; i++) s.line(String.format(Locale.ROOT, "§fPump %d: %s §7%.0f running min (service at 400)", i + 1, seized[i] ? "§cSEIZED" : run[i] ? "§aRUNNING" : "§7standby", runMin[i]));
                s.line("§7Mode: §f" + new String[]{"OFF", "AUTO (40 / 100 / 180 mm)", "HAND"}[pumpMode()] + "  §7supply: §f" + mains.what);
                s.line("§7Cell pump stations: §f" + cellPumps().size() + (forcedUntil > world.getTotalWorldTime() ? " §6(forced on)" : ""));
                s.button("pumps", "FORCE CELL PUMPS", Scr.BLUE).button("svc", "SERVICE PUMPS", Scr.GREY);
            }
            case 3 -> logPage(s);
            default -> {
                s.bar("RIVER STAGE", stage, 3, stage >= closeAt() ? 0xC03020 : 0x3070C0, String.format(Locale.ROOT, "%.2f m over the sill (rain surge %.2f m), close at %.1f m", stage, surge, closeAt()));
                s.bar("FORMATION", inside, 300, inside >= 150 ? 0xC03020 : inside >= 60 ? 0xC09020 : 0x30A050, String.format(Locale.ROOT, "%.0f mm (rail head 150), %+.1f mm/min", inside, rate));
                s.bar("INFLOW", inflow, 20, inflow > 0 ? 0xC03020 : 0x505860, String.format(Locale.ROOT, "%.2f mm/s through open gates", inflow));
                s.line("§7Gates: §f" + closedCount() + " closed of " + gateCount() + "  §7pumps running: §f" + runCount() + "  §7protected: §f" + Weather.name(cell()));
                s.line("§7Line: §f" + (holding.isEmpty() ? "open" : "§cCLOSED at " + holding.size() + " place(s)") + "  §7TSR: §f" + (E7.tsrLive(world, tsrId) ? "#" + tsrId + " 30 km/h" : "none"));
                s.button("closeall", "CLOSE ALL", Scr.AMBER).button("tsr", "TSR ON/OFF", Scr.AMBER).button("hold", "CLOSE / OPEN LINE", Scr.RED).button("pumps", "FORCE PUMPS", Scr.BLUE);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) {
        long[] g = gate.clone();
        int[] gi = new int[GATES * 2]; for (int i = 0; i < GATES; i++) { gi[i * 2] = (int) (g[i] >> 32); gi[i * 2 + 1] = (int) g[i]; }
        t.setIntArray("gates", gi);
        t.setLong("section", section); t.setDouble("surge", surge); t.setInteger("tsr", tsrId); t.setBoolean("tsrAuto", tsrAuto); t.setBoolean("mhold", manualHold); t.setBoolean("autoClosed", autoClosed);
        for (int i = 0; i < 3; i++) { t.setDouble("rm" + i, runMin[i]); t.setBoolean("sz" + i, seized[i]); }
    }
    @Override protected void restore(NBTTagCompound t) {
        int[] gi = t.getIntArray("gates");
        Arrays.fill(gate, Long.MIN_VALUE);
        for (int i = 0; i < GATES && gi.length >= GATES * 2; i++) gate[i] = ((long) gi[i * 2] << 32) | (gi[i * 2 + 1] & 0xFFFFFFFFL);
        section = t.hasKey("section") ? t.getLong("section") : Long.MIN_VALUE; surge = t.getDouble("surge"); tsrId = t.getInteger("tsr"); tsrAuto = t.getBoolean("tsrAuto"); manualHold = t.getBoolean("mhold"); autoClosed = t.getBoolean("autoClosed");
        for (int i = 0; i < 3; i++) { runMin[i] = t.getDouble("rm" + i); seized[i] = t.getBoolean("sz" + i); }
    }
}
