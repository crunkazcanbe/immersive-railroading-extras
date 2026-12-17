package com.dogpound.railmap.proc7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.conveyor.TileConveyor;
import com.dogpound.railmap.freight6.*;
import com.dogpound.railmap.stn.StnUtil;
import com.dogpound.railmap.wire.IWiredGear;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import java.util.*;

/**
 * Bulk Cargo Flow Control Room (batch 7 H #57): the 3-wide operator desk of a bulk terminal. It drives the REAL plant
 * within 32 blocks through their own controls (so every interlock of theirs still holds):
 * <ul>
 *   <li>Grain Silo bins (OUTLET GATE open / shut), Grain Pits (receiving gate), Grain Legs (START / STOP, the
 *   distributor = the diverter gate BIN 1-6 / DRYER), Grain Dryers (burner START / STOP, discharge bin), Grain Loadouts
 *   (the loading chute: SPOUT up / down, FROM BIN, START / STOP), factory Conveyor lines (START / STOP / SPEED) and
 *   Weigh-Feeders (START / STOP);</li>
 *   <li>a process-flow touchscreen: click a unit to select it, then OPEN / CLOSE / START / STOP / ROUTE / SPEED from
 *   the screen soft keys or the desk;</li>
 *   <li>LOAD TRAIN: the interlocked automatic sequence - open the loadout's bin gate, lower the chute, start the
 *   loadout, and when it stops raise the chute and shut the gate; any step that fails aborts it;</li>
 *   <li>the master E-STOP mushroom stops every leg, loadout, pit, dryer, conveyor line and feeder in range.</li>
 * </ul>
 * Alarms: E-STOP ACTIVE, LOAD SEQUENCE FAILED, BIN HIGH / LOW (bins over 95 / under 5 %). 12 V + 120 / 240 V AC.
 */
public class TileBulkFlow extends DcsTile {
    static final int RANGE = 32;
    enum K { SILO, PIT, LEG, DRYER, LOADOUT, CONV, FEEDER }

    static final class U {
        final K k; final TileEntity t; final String label;
        U(K k, TileEntity t, String label) { this.k = k; this.t = t; this.label = label; }
    }

    List<U> units = new ArrayList<>();
    int sel;
    /** LOAD TRAIN: 0 idle, 1 gate, 2 spout, 3 loading, 4 finish */
    int seq, seqWait;
    long seqLoadout;
    String seqWhy = "";

    boolean estop() { return ctl.get("m_estop") == 1; }

    @Override public String wiredName() { return "Bulk flow control room " + tag(); }
    @Override protected double watts() { return 600; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        int on = 0; for (U u : units) if (running(u)) on++;
        return units.size() + " units, " + on + " running" + (seq > 0 ? " · LOAD TRAIN step " + seq : "") + (estop() ? " · E-STOP" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || !seqWhy.isEmpty() ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("units", units.size()); m.put("sequence", seq); m.put("estop", estop()); m.put("supply", mains.what); }

    // ---- the plant ------------------------------------------------------------------------------------------------
    List<U> scan() {
        List<U> l = new ArrayList<>();
        List<TileGrainSilo> bins = Grain.bins(world, pos);
        for (int i = 0; i < bins.size(); i++) l.add(new U(K.SILO, bins.get(i), "BIN " + (i + 1)));
        int n = 0;
        for (TileGrainPit t : StnUtil.near(world, TileGrainPit.class, pos, RANGE)) l.add(new U(K.PIT, t, "PIT " + (++n)));
        n = 0; for (TileGrainLeg t : StnUtil.near(world, TileGrainLeg.class, pos, RANGE)) l.add(new U(K.LEG, t, "LEG " + (++n)));
        n = 0; for (TileGrainDryer t : StnUtil.near(world, TileGrainDryer.class, pos, RANGE)) l.add(new U(K.DRYER, t, "DRYER " + (++n)));
        n = 0; for (TileGrainLoadout t : StnUtil.near(world, TileGrainLoadout.class, pos, RANGE)) l.add(new U(K.LOADOUT, t, "LOADOUT " + (++n)));
        Set<Long> inLine = new HashSet<>();
        n = 0;
        for (TileConveyor c : StnUtil.near(world, TileConveyor.class, pos, RANGE)) {
            if (inLine.contains(c.getPos().toLong())) continue;
            for (TileConveyor m : TileConveyor.line(world, c.getPos(), 512)) inLine.add(m.getPos().toLong());
            l.add(new U(K.CONV, c, "CONV " + (++n)));
            if (n >= 8) break;
        }
        n = 0; for (TileWeighFeeder t : StnUtil.near(world, TileWeighFeeder.class, pos, RANGE)) l.add(new U(K.FEEDER, t, "FEEDER " + (++n)));
        return l;
    }

    static boolean running(U u) {
        return switch (u.k) {
            case SILO -> ((TileGrainSilo) u.t).gateOpen();
            case PIT -> ((IControlled) u.t).controls().get("gatel") == 1 || ((IWiredGear) u.t).gearState().contains("UNLOADING");
            case LEG -> ((TileGrainLeg) u.t).running();
            case DRYER -> ((TileGrainDryer) u.t).burning();
            case LOADOUT -> ((IControlled) u.t).controls().get("runl") == 1;
            case CONV -> ((TileConveyor) u.t).run && ((TileConveyor) u.t).moving;
            case FEEDER -> ((TileWeighFeeder) u.t).running();
        };
    }

    static String status(U u) {
        return switch (u.k) {
            case SILO -> { TileGrainSilo s = (TileGrainSilo) u.t; yield String.format(Locale.ROOT, "%d%% %s T %s", s.pct(), Grain.t(s.qty()), s.gateOpen() ? "GATE OPEN" : "GATE SHUT"); }
            case CONV -> { TileConveyor c = (TileConveyor) u.t; yield (c.estop ? "E-STOP" : c.run ? (c.moving ? "RUNNING" : "NO DRIVE") : "STOPPED") + " " + new String[]{"SLOW", "NORMAL", "FAST"}[Math.max(0, Math.min(2, c.spd))]; }
            default -> ((IWiredGear) u.t).gearState();
        };
    }

    /** work one of its own controls, the way a hand on its panel would */
    static String op(TileEntity t, String id) {
        if (t instanceof TileConveyor c) return c.wiredPress(id, "bulk control room");
        IControlled m = (IControlled) t;
        return m.layout().control(id) != null ? IControlled.operate(m, id, null) : m.controlPress(id, null);
    }

    U unit() { return units.isEmpty() ? null : units.get(Math.floorMod(sel, units.size())); }

    String act(U u, String what) {
        if (u == null) return "§7No bulk plant within " + RANGE + " blocks";
        if (estop() && (what.equals("start") || what.equals("open"))) return "§cMaster E-STOP is in";
        String r = switch (u.k) {
            case SILO -> what.equals("open") || what.equals("close") ? (((TileGrainSilo) u.t).gateOpen() == what.equals("open") ? "§7Already " + (what.equals("open") ? "open" : "shut") : op(u.t, "m_gate")) : "§7A bin has only its OUTLET GATE (OPEN / CLOSE)";
            case LOADOUT -> switch (what) { case "open", "close" -> (((IControlled) u.t).controls().get("m_spout") == 1) == what.equals("open") ? "§7Chute already " + (what.equals("open") ? "down" : "up") : op(u.t, "m_spout"); case "route" -> op(u.t, "s_bin"); case "speed" -> op(u.t, "s_qty"); default -> op(u.t, what); };
            case LEG -> what.equals("route") ? op(u.t, "s_route") : what.equals("start") || what.equals("stop") ? op(u.t, what) : "§7A leg: START / STOP / ROUTE (distributor)";
            case DRYER -> what.equals("route") ? op(u.t, "s_bin") : what.equals("start") || what.equals("stop") ? op(u.t, what) : "§7A dryer: START / STOP / ROUTE (discharge bin)";
            case PIT -> what.equals("start") || what.equals("open") ? op(u.t, "start") : what.equals("stop") || what.equals("close") ? op(u.t, "stop") : "§7A pit: OPEN / CLOSE its receiving gate";
            case CONV -> what.equals("speed") ? op(u.t, "speed") : what.equals("start") || what.equals("stop") ? op(u.t, what) : "§7A conveyor line: START / STOP / SPEED";
            case FEEDER -> what.equals("start") || what.equals("stop") ? op(u.t, what) : "§7A weigh-feeder: START / STOP";
        };
        note(u.label + " " + what.toUpperCase(Locale.ROOT) + ": " + strip(r));
        return r;
    }

    static String strip(String s) { return s == null ? "" : s.replaceAll("§.", ""); }

    @Override
    protected void second() {
        units = scan();
        boolean on = live();
        if (estop()) for (U u : units) if (running(u) && u.k != K.SILO) op(u.t, "stop");
        // LOAD TRAIN
        if (seq > 0) {
            TileGrainLoadout lo = world.getTileEntity(net.minecraft.util.math.BlockPos.fromLong(seqLoadout)) instanceof TileGrainLoadout l ? l : null;
            if (!on || estop() || lo == null) fail(lo == null ? "loadout gone" : "power / E-STOP");
            else {
                int b = Math.floorMod(lo.controls().get("s_bin"), Grain.MAX_BINS);
                TileGrainSilo bin = Grain.bin(world, lo.getPos(), b);
                switch (seq) {
                    case 1 -> { if (bin == null) fail("BIN " + (b + 1) + " missing"); else { if (!bin.gateOpen()) op(bin, "m_gate"); if (bin.gateOpen()) seq = 2; else fail("BIN " + (b + 1) + " gate won't open"); } }
                    case 2 -> { if (lo.controls().get("m_spout") != 1) op(lo, "m_spout"); seq = lo.controls().get("m_spout") == 1 ? 3 : 2; if (seq == 3) { seqWait = 3; String r = op(lo, "start"); if (lo.controls().get("runl") != 1 && !r.startsWith("§a")) fail(strip(r)); else event("LOAD TRAIN: loading from BIN " + (b + 1)); } }
                    case 3 -> { if (seqWait > 0) seqWait--; else if (lo.controls().get("runl") != 1) seq = 4; }   // the loadout reports RUN on its own second
                    case 4 -> { if (lo.controls().get("m_spout") == 1) op(lo, "m_spout"); if (bin != null && bin.gateOpen()) op(bin, "m_gate"); event("LOAD TRAIN complete: " + strip(lo.gearState())); seq = 0; }
                    default -> seq = 0;
                }
            }
        }
        alarm("est", on && estop(), AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MAJOR, "BULK TERMINAL E-STOP ACTIVE at control room " + tag());
        alarm("seq", on && !seqWhy.isEmpty(), AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MINOR, "LOAD SEQUENCE FAILED at control room " + tag() + ": " + seqWhy);
        int hi = 0, lo = 0, bins = 0, run = 0;
        for (U u : units) {
            if (running(u)) run++;
            if (u.k != K.SILO) continue;
            TileGrainSilo s = (TileGrainSilo) u.t;
            bins++;
            if (s.pct() >= 95) hi++;
            if (s.qty() > 0 && s.pct() <= 5) lo++;
        }
        put("est", estop()); put("sq1", on && seq == 1); put("sq2", on && seq == 2); put("sq3", on && seq == 3); put("sq4", on && seq == 4); put("sqf", on && !seqWhy.isEmpty());
        put("bhi", on && hi > 0); put("blo", on && lo > 0); put("runl", on && run > 0);
        for (int i = 0; i < Grain.MAX_BINS; i++) {
            TileGrainSilo s = null;
            for (U u : units) if (u.k == K.SILO && u.label.equals("BIN " + (i + 1))) s = (TileGrainSilo) u.t;
            put("lv" + i, on && s != null ? s.pct() : 0);
            put("gt" + i, on && s != null && s.gateOpen());
        }
        U u = unit();
        text("unit", u == null ? "NO PLANT" : u.label);
        text("ust", u == null ? "" : cut(strip(status(u)).toUpperCase(Locale.ROOT), 26));
        text("cnt", units.size() + " UNITS " + run + " RUN");
        text("seqd", seq > 0 ? "LOAD TRAIN STEP " + seq : seqWhy.isEmpty() ? "SEQ READY" : "SEQ FAIL");
    }

    static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }

    void fail(String why) { seqWhy = why; seq = 0; event("LOAD TRAIN ABORTED: " + why); }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) {
            ctl.set(id, estop() ? 0 : 1);
            if (estop()) { seq = 0; for (U u : units) if (u.k != K.SILO) op(u.t, "stop"); event("MASTER E-STOP - every unit stopped (" + who(p) + ")"); }
            else event("master E-stop released (" + who(p) + ")");
            return estop() ? "§c§lMASTER E-STOP - the terminal stopped" : "§aE-stop released - start units one by one";
        }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "nxt": sel++; return "§7Selected " + (unit() == null ? "nothing" : unit().label);
            case "prv": sel--; return "§7Selected " + (unit() == null ? "nothing" : unit().label);
            case "start": case "stop": case "open": case "close": case "route": case "speed": return act(unit(), id);
            case "load": {
                if (estop()) return "§cMaster E-STOP is in";
                if (seq > 0) return "§7LOAD TRAIN already running (step " + seq + ")";
                U u = unit();
                TileGrainLoadout lo = null;
                if (u != null && u.k == K.LOADOUT) lo = (TileGrainLoadout) u.t;
                else for (U x : units) if (x.k == K.LOADOUT) { lo = (TileGrainLoadout) x.t; break; }
                if (lo == null) return "§cNo Grain Loadout within " + RANGE + " blocks";
                seqLoadout = lo.getPos().toLong(); seq = 1; seqWhy = "";
                event("LOAD TRAIN started at loadout " + lo.getPos().getX() + "," + lo.getPos().getZ() + " (" + who(p) + ")");
                return "§aLOAD TRAIN - gate, chute, load, then shut down";
            }
            case "abort": if (seq == 0) return "§7No sequence running"; for (U x : units) if (x.k == K.LOADOUT && x.t.getPos().toLong() == seqLoadout) op(x.t, "stop"); fail("aborted by " + who(p)); return "§eSequence aborted";
            case "rseq": seqWhy = ""; return "§7Sequence alarm reset";
            default:
                if (id.startsWith("u:")) { try { sel = Integer.parseInt(id.substring(2)); } catch (NumberFormatException e) { return null; } return "§7Selected " + (unit() == null ? "nothing" : unit().label); }
                return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Bulk Cargo Flow " + tag(), (estop() ? "§cE-STOP " : "") + (seq > 0 ? "§aLOAD TRAIN " + seq : "§7" + units.size() + " units"), page, "PROCESS FLOW", "BINS", "LOADING", "UNITS", "LOG");
        U cur = unit();
        switch (page) {
            case 1 -> {
                for (U u : units) if (u.k == K.SILO) {
                    TileGrainSilo b = (TileGrainSilo) u.t;
                    s.bar(u.label, b.pct(), 100, b.pct() >= 95 ? Pg.RED : b.temp() >= 40 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%s t  %.1f %%H2O  %.0f C  %s", Grain.t(b.qty()), b.moist(), b.temp(), b.gateOpen() ? "OPEN" : "shut"));
                }
                if (units.stream().noneMatch(u -> u.k == K.SILO)) s.line("§8No Grain Silo bins within 24 blocks");
            }
            case 2 -> {
                for (U u : units) if (u.k == K.LOADOUT) {
                    IControlled c = (IControlled) u.t;
                    s.line("§f" + u.label + " §7" + ((IWiredGear) u.t).gearState() + " · chute " + (c.controls().get("m_spout") == 1 ? "§aDOWN" : "§7up") + " §7· from BIN " + (Math.floorMod(c.controls().get("s_bin"), Grain.MAX_BINS) + 1));
                    s.bar(u.label + " CAR", c.controls().get("carg"), 100, Pg.BLUE, c.controls().get("carg") + " %");
                }
                s.line(seq > 0 ? "§aLOAD TRAIN step " + seq + " of 4" : seqWhy.isEmpty() ? "§7LOAD TRAIN ready" : "§cLast sequence failed: " + seqWhy);
                s.button("load", "LOAD TRAIN", Pg.GREEN).button("abort", "ABORT", Pg.RED).button("rseq", "RESET", Pg.GREY).button("route", "FROM BIN", Pg.PURPLE).button("speed", "QTY", Pg.BLUE);
            }
            case 3 -> {
                int i = 0;
                for (U u : units) { s.line((i == Math.floorMod(sel, Math.max(1, units.size())) ? "§e> " : "§f  ") + u.label + " §7" + strip(status(u))); i++; }
                if (units.isEmpty()) s.line("§8Nothing within " + RANGE + " blocks");
            }
            case 4 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                // the mimic: pits -> legs -> (dryer) -> bins -> loadouts, conveyors + feeders underneath
                int i = 0;
                List<U> col0 = new ArrayList<>(), col1 = new ArrayList<>(), col2 = new ArrayList<>(), col3 = new ArrayList<>(), col4 = new ArrayList<>(), row = new ArrayList<>();
                for (U u : units) switch (u.k) { case PIT -> col0.add(u); case LEG -> col1.add(u); case DRYER -> col2.add(u); case SILO -> col3.add(u); case LOADOUT -> col4.add(u); default -> row.add(u); }
                double[] xs = {1, 20, 38, 56, 80};
                List<List<U>> cols = Arrays.asList(col0, col1, col2, col3, col4);
                for (int c = 0; c < 5; c++) {
                    List<U> l = cols.get(c);
                    for (int k = 0; k < l.size() && k < 6; k++) {
                        U u = l.get(k);
                        double y = 1 + k * (c == 3 ? 6 : 9), h = c == 3 ? 5 : 8;
                        boolean r = running(u);
                        int col = u == cur ? Pg.PURPLE : r ? Pg.GREEN : Pg.GREY;
                        if (u.k == K.SILO) { TileGrainSilo b = (TileGrainSilo) u.t; col = u == cur ? Pg.PURPLE : b.pct() >= 95 ? Pg.RED : b.gateOpen() ? Pg.GREEN : Pg.BLUE; }
                        s.box(xs[c], y, 16, h, col, u.label + (u.k == K.SILO ? " " + ((TileGrainSilo) u.t).pct() + "%" : r ? " RUN" : ""), "u:" + units.indexOf(u));
                        if (c < 4) s.pipe(xs[c] + 16, y + h / 2, xs[c + 1], y + h / 2, Pg.AMBER, r);
                    }
                }
                for (int k = 0; k < row.size() && k < 6; k++) {
                    U u = row.get(k);
                    s.box(1 + k * 16.5, 40, 15, 8, u == cur ? Pg.PURPLE : running(u) ? Pg.GREEN : Pg.GREY, u.label, "u:" + units.indexOf(u));
                    if (k > 0) s.pipe(k * 16.5 - 0.5, 44, 1 + k * 16.5, 44, Pg.AMBER, running(u));
                }
                s.line("§7Selected: §f" + (cur == null ? "nothing" : cur.label + " §7- " + strip(status(cur))) + "   §7click a unit to select it");
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("open", "OPEN", Pg.BLUE).button("close", "CLOSE", Pg.GREY).button("route", "ROUTE", Pg.PURPLE).button("speed", "SPEED", Pg.CYAN).button("load", "LOAD TRAIN", Pg.GREEN).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) { t.setInteger("sel", sel); t.setInteger("seq", seq); t.setLong("seqLo", seqLoadout); t.setString("seqWhy", seqWhy); }
    @Override
    protected void restore(NBTTagCompound t) { sel = t.getInteger("sel"); seq = t.getInteger("seq"); seqLoadout = t.getLong("seqLo"); seqWhy = t.getString("seqWhy"); }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (K.values().length != 7) bad.add("unit kinds");
        if (!strip("§aOK §7x").equals("OK x")) bad.add("strip");
        if (Grain.MAX_BINS != 6) bad.add("panel has 6 bin columns, Grain has " + Grain.MAX_BINS);
        return bad;
    }
}
