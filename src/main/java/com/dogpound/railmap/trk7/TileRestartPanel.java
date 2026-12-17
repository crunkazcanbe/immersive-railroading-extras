package com.dogpound.railmap.trk7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.safety.SafetyTicker;
import com.dogpound.railmap.safety.TileAxleEvaluator;
import com.dogpound.railmap.safety.TileRadioMast;
import com.dogpound.railmap.signal.SignalRegistry;
import com.dogpound.railmap.signal.TileSignalMast;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.wire.Comms;
import com.dogpound.railmap.wire.IWiredGear;
import com.dogpound.railmap.wire.TileRtu;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Controlled Restart Panel (batch 7 K #16): brings a failed railway region back in stages after a blackout, the way a
 * real control centre does, each stage a check of the REAL systems inside the region (its radius around the panel):
 * <ol>
 *   <li>TRACK CLEAR - every axle counter section in the region CLEAR, no IR vehicle moving; standing trains listed and
 *       ACCEPTED by the operator as known;</li>
 *   <li>ENERGISE - the grid breakers in the region closed one at a time by SCADA (TileGrid.remote "close": the same
 *       interlocks, LOCAL / REMOTE key, permits, padlocks), then every piece of 12 V gear in the region powered;</li>
 *   <li>COMMS TEST - every field RTU on a path, its CPU running and its data FRESH; every radio mast on air;</li>
 *   <li>SIGNALS INITIALISE - every signal in the region powered, lamps proven, standing at STOP;</li>
 *   <li>AUTHORISE SERVICE - with the AUTHORITY key: the region's signals are released and trains may run.</li>
 * </ol>
 * From BEGIN RESTART until service is authorised every signal in the region is HELD at STOP (Trk7Config
 * .restartHoldsSignals, SafetyHolds via TrackHooks), and a standing alarm says a restart is in progress. 12 V control
 * plus a 48 V DC / 120-240 V AC supply.
 */
public class TileRestartPanel extends P7Tile {
    static final int[] RADIUS = {64, 128, 256, 32};
    static final String[] STAGE = {"TRACK CLEAR", "ENERGISE", "COMMS TEST", "SIGNALS INIT", "AUTHORISE"};

    /** 0 normal, 1-5 the stage being worked, 6 = service authorised */
    int st;
    final boolean[] ok = new boolean[5], bad = new boolean[5];
    boolean accepted;
    long startAt;
    final List<String> results = new ArrayList<>();
    /** breakers still to close in the energise sequence */
    final Deque<Long> closing = new ArrayDeque<>();
    int closeT;

    public TileRestartPanel() { super(new Supply(Elec.Level.DC48, Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public void onLoad() { super.onLoad(); if (world != null && !world.isRemote) Trk7.add(this); }
    @Override public void invalidate() { super.invalidate(); Trk7.remove(this); }
    @Override public void onChunkUnload() { super.onChunkUnload(); Trk7.remove(this); }

    @Override public String wiredName() { return "Restart panel " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : st == 0 ? "NORMAL - region in service" : st == 6 ? "SERVICE AUTHORISED" : "RESTART: stage " + st + " " + STAGE[st - 1]; }
    @Override public int wiredLamp() { return !live() ? 3 : st >= 1 && st <= 5 ? 2 : 1; }

    int radius() { return RADIUS[Math.floorMod(ctl.get("s_rad"), RADIUS.length)]; }
    boolean ctlKey() { return ctl.get("k_ctl") == 1; }
    boolean authKey() { return ctl.get("k_auth") == 1; }
    boolean in(BlockPos p) { return p.distanceSq(pos) <= (double) radius() * radius(); }
    boolean holding() { return st >= 1 && st <= 5 && live(); }

    /** SafetyHolds zone while a restart is in progress */
    void holds(List<Object[]> zones) {
        if (st >= 1 && st <= 5) zones.add(new Object[]{pos.getX() + 0.5, pos.getZ() + 0.5, (double) radius(), "controlled restart in progress (" + STAGE[st - 1] + ") - " + wiredName()});
    }

    // ---- the stage checks: each fills `results` and returns true when the stage is proven --------------------------
    boolean checkTrack() {
        results.clear();
        int dist = 0, sec = 0;
        for (TileAxleEvaluator e : SafetyTicker.evaluators(world)) {
            if (!in(e.getPos())) continue;
            for (int i = 0; i < TileAxleEvaluator.N; i++) {
                sec++;
                if (!e.clear(i)) { dist++; results.add("§c✖ " + e.sectionLine(i) + " §7(reset it at the evaluator once the line is proven clear)"); }
            }
        }
        List<String[]> stock = Trk7.stockList(world, pos, radius());
        int moving = 0;
        for (String[] s : stock) { if (s[1].equals("MOVING")) moving++; results.add((s[1].equals("MOVING") ? "§c✖ " : accepted ? "§a✔ " : "§e? ") + s[0] + " " + s[1] + " " + s[2] + " km/h"); }
        results.add(0, String.format(Locale.ROOT, "§7%d axle sections, %d not clear · %d vehicles, %d moving%s", sec, dist, stock.size(), moving, stock.size() > moving && !accepted ? " - press ACCEPT once the standing trains are known" : ""));
        return dist == 0 && moving == 0 && (accepted || stock.isEmpty());
    }

    List<TileGrid> breakers() {
        List<TileGrid> l = new ArrayList<>();
        for (TileGrid g : Trk7.near(world, pos, radius(), TileGrid.class)) if (g.kind() == GridKind.BREAKER) l.add(g);
        return l;
    }

    boolean checkPower() {
        results.clear();
        int open = 0, burnt = 0, closed = 0, unpw = 0, gear = 0;
        for (TileGrid b : breakers()) {
            byte s = b.breakerState();
            if (b.isBurnt()) { burnt++; results.add("§c✖ breaker " + xyz(b.getPos()) + " BURNT OUT - screwdriver"); }
            else if (s == 0) closed++;
            else { open++; results.add((s == 2 ? "§c✖ breaker " : "§e? breaker ") + xyz(b.getPos()) + (s == 2 ? " TRIPPED" : " OPEN")); }
        }
        for (TileEntity t : Trk7.near(world, pos, radius(), TileEntity.class)) {
            if (!(t instanceof IWiredGear g) || t == this) continue;
            gear++;
            if (!g.term().powered()) { unpw++; if (unpw <= 8) results.add("§c✖ no 12 V: " + g.wiredName() + " " + xyz(t.getPos())); }
        }
        results.add(0, String.format(Locale.ROOT, "§7Breakers: %d closed, %d open / tripped, %d burnt · 12 V gear: %d of %d powered", closed, open, burnt, gear - unpw, gear));
        return open == 0 && burnt == 0 && unpw == 0;
    }

    boolean checkComms() {
        results.clear();
        int rtus = 0, badR = 0, masts = 0, badM = 0;
        for (TileRtu r : Trk7.near(world, pos, radius(), TileRtu.class)) {
            rtus++;
            Comms.Rtu x = r.rec();
            String why = !r.powered() ? "no 12 V" : !x.cpuOk ? "CPU FAILED" : x.path == 0 ? "NO PATH" : Comms.stale(world, x) ? "data STALE" : null;
            if (why != null) { badR++; results.add("§c✖ " + r.id() + " " + why); } else results.add("§a✔ " + r.id() + " on link " + (x.path == 1 ? "A (fibre)" : "B (radio)") + String.format(Locale.ROOT, ", %.0f ms", x.latencyMs));
        }
        for (TileRadioMast m : SafetyTicker.radioMasts(world)) {
            if (m.isInvalid() || !in(m.getPos())) continue;
            masts++;
            if (!m.healthy()) { badM++; results.add("§c✖ radio mast " + m.cell() + " OFF AIR - " + m.gearState()); } else results.add("§a✔ radio mast " + m.cell() + " on air");
        }
        results.add(0, String.format(Locale.ROOT, "§7%d RTUs (%d failed), %d radio masts (%d off air)", rtus, badR, masts, badM));
        return badR == 0 && badM == 0;
    }

    boolean checkSignals() {
        results.clear();
        int n = 0, badS = 0;
        for (TileSignalMast m : SignalRegistry.masts(world.provider.getDimension())) {
            if (m.isInvalid() || !in(m.getPos())) continue;
            n++;
            String why = !m.term().powered() ? "DARK - no 12 V" : m.lampFailed() ? "LAMP FAILED" : Trk7Config.restartHoldsSignals && !m.shownAspect().isStop() ? "not at STOP (" + m.shownAspect().label + ")" : null;
            if (why != null) { badS++; results.add("§c✖ " + m.wiredName() + " " + xyz(m.getPos()) + " " + why); }
        }
        results.add(0, String.format(Locale.ROOT, "§7%d signals, %d not ready%s", n, badS, Trk7Config.restartHoldsSignals ? " · all held at STOP by this panel" : ""));
        return badS == 0;
    }

    static String xyz(BlockPos p) { return p.getX() + "," + p.getY() + "," + p.getZ(); }

    /** run the check of the current stage; on a pass, move on */
    String check(EntityPlayer p) {
        if (st < 1 || st > 4) return "§7Nothing to check";
        int i = st - 1;
        boolean pass = switch (st) { case 1 -> checkTrack(); case 2 -> checkPower(); case 3 -> checkComms(); default -> checkSignals(); };
        ok[i] = pass; bad[i] = !pass;
        event(STAGE[i] + (pass ? " PROVEN" : " NOT PROVEN") + " - " + (results.isEmpty() ? "" : results.get(0).replaceAll("§.", "")) + " (" + who(p) + ")");
        PackSounds.play(world, pos, pass ? "ui.beep_ok" : "ui.beep_error", 0.8f, 1f);
        if (pass) { st++; if (st == 2) note("next: ENERGISE closes the region's breakers in sequence"); }
        return (pass ? "§a" + STAGE[i] + " proven - next: " + STAGE[st - 1] : "§c" + STAGE[i] + " NOT proven: " + (results.size() > 1 ? results.get(1).replaceAll("§.", "") : results.isEmpty() ? "" : results.get(0).replaceAll("§.", "")));
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": if (p != null) PacketOps6.open(p, this, 0); return "";
            case "begin": {
                String l = lockedOut(p); if (l != null) return l;
                if (!ctlKey()) return "§eCONTROL key OFF";
                if (st >= 1 && st <= 5) return "§7Restart already in progress (" + STAGE[st - 1] + ")";
                st = 1; Arrays.fill(ok, false); Arrays.fill(bad, false); accepted = false; startAt = world.getTotalWorldTime(); results.clear(); closing.clear();
                event("CONTROLLED RESTART BEGUN for a " + radius() + " m region by " + who(p) + " - signals held");
                return "§aRestart begun: " + radius() + " m region, every signal in it held at STOP. Stage 1: TRACK CLEAR";
            }
            case "check": { String l = lockedOut(p); if (l != null) return l; return check(p); }
            case "accept": {
                if (st != 1) return "§7ACCEPT is for stage 1 (standing trains)";
                accepted = true; event("standing trains ACCEPTED as known by " + who(p)); return "§eStanding trains accepted - CHECK again";
            }
            case "energise": {
                String l = lockedOut(p); if (l != null) return l;
                if (st != 2) return "§7ENERGISE is stage 2" + (st < 2 ? " - prove the track clear first" : "");
                closing.clear();
                for (TileGrid b : breakers()) if (b.breakerState() != 0 && !b.isBurnt()) closing.add(b.getPos().toLong());
                if (closing.isEmpty()) return "§7No open breakers in the region - CHECK the 12 V gear";
                closeT = 0;
                event("ENERGISING: " + closing.size() + " breakers to close in sequence by " + who(p));
                return "§aClosing " + closing.size() + " breakers, one every 3 s";
            }
            case "commtest": {
                String l = lockedOut(p); if (l != null) return l;
                if (st != 3) return "§7COMMS TEST is stage 3";
                return check(p);
            }
            case "siginit": {
                String l = lockedOut(p); if (l != null) return l;
                if (st != 4) return "§7SIGNALS INIT is stage 4";
                return check(p);
            }
            case "authorise": {
                String l = lockedOut(p); if (l != null) return l;
                if (st != 5) return st < 5 ? "§cNot yet - stage " + st + " (" + STAGE[Math.max(0, st - 1)] + ") isn't proven" : "§7Nothing to authorise";
                if (!authKey()) return "§eAUTHORITY key OFF - the duty manager's key authorises service";
                ok[4] = true; st = 6;
                event(String.format(Locale.ROOT, "SERVICE AUTHORISED by %s after %d min - region released", who(p), (world.getTotalWorldTime() - startAt) / 1200));
                PackSounds.play(world, pos, "alarm.recorder", 0.8f, 1f);
                return "§aSERVICE AUTHORISED - signals released";
            }
            case "abandon": {
                if (st < 1 || st > 5) return "§7No restart in progress";
                event("RESTART ABANDONED at " + STAGE[st - 1] + " by " + who(p) + " - signals released");
                st = 0; closing.clear(); return "§eRestart abandoned";
            }
            case "normal": if (st == 6) { st = 0; return "§7Panel back to NORMAL"; } return "§7Only after service is authorised";
            default: return null;
        }
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 11) return;
        mainsTick(60);
        if (!closing.isEmpty() && live() && ++closeT >= 3) {
            closeT = 0;
            long l = closing.poll();
            BlockPos b = BlockPos.fromLong(l);
            if (world.isBlockLoaded(b) && world.getTileEntity(b) instanceof TileGrid g) {
                String r = g.remote("close", wiredName());
                if (r.equals("ok")) event("breaker " + xyz(b) + " CLOSED");
                else { event("breaker " + xyz(b) + " REFUSED: " + r); trip("refuse" + l, AlarmManager.Cat.POWER, AlarmManager.Sev.MINOR, "RESTART: breaker " + xyz(b) + " would not close - " + r); }
            }
            if (closing.isEmpty()) note("energise sequence done - CHECK");
        }
        standing("restart", holding(), AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR, "CONTROLLED RESTART IN PROGRESS at " + at() + " (" + (st >= 1 && st <= 5 ? STAGE[st - 1] : "") + ") - " + radius() + " m region held");
        boolean on = powered();
        put("pwr", on); put("sup", on && mains.ok); put("hold", on && holding()); put("norm", on && st == 0); put("auth", on && st == 6); put("seq", on && !closing.isEmpty());
        for (int i = 0; i < 5; i++) {
            put("s" + (i + 1) + "r", on && st == i + 1 && !bad[i]);
            put("s" + (i + 1) + "g", on && (ok[i] || st > i + 1));
            put("s" + (i + 1) + "f", on && st == i + 1 && bad[i]);
        }
        put("kctl", on && ctlKey()); put("kauth", on && authKey());
        put("progg", st == 0 ? 0 : Math.min(100, (st - 1) * 20));
        long el = st >= 1 && st <= 6 ? (world.getTotalWorldTime() - startAt) / 20 : 0;
        text("elapsed", String.format(Locale.ROOT, "%02d:%02d", el / 60, el % 60));
        text("stage", st == 0 ? "NORMAL" : st == 6 ? "AUTHORISED" : STAGE[st - 1]);
        text("rad", radius() + " M");
        text("line", results.isEmpty() ? (st >= 1 && st <= 5 ? "PRESS CHECK" : "") : results.get(0).replaceAll("§.", "").toUpperCase(Locale.ROOT));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Controlled Restart Panel " + at(), !powered() ? "§cNO 12 V" : !mains.ok ? "§cNO SUPPLY" : st == 0 ? "§aNORMAL" : st == 6 ? "§aAUTHORISED" : "§6RESTART " + st + "/5", page, "STAGES", "RESULTS", "LOG");
        switch (page) {
            case 1 -> {
                for (String r : results) s.line(r);
                if (results.isEmpty()) s.line("§8No check run yet");
                s.button("check", "CHECK", Scr.BLUE).button("accept", "ACCEPT TRAINS", Scr.AMBER);
            }
            case 2 -> logPage(s);
            default -> {
                s.line("§7Region: §f" + radius() + " m round the panel  §7signal holds: §f" + (Trk7Config.restartHoldsSignals ? "ON" : "OFF (config)"));
                for (int i = 0; i < 5; i++)
                    s.line((ok[i] || st > i + 1 ? "§a✔ " : st == i + 1 ? bad[i] ? "§c✖ " : "§e▶ " : "§8· ") + (i + 1) + "  " + STAGE[i]);
                if (!closing.isEmpty()) s.line("§eEnergise sequence: " + closing.size() + " breakers left");
                s.button("begin", "BEGIN", Scr.BLUE).button("check", "CHECK", Scr.GREEN).button("energise", "ENERGISE", Scr.AMBER).button("authorise", "AUTHORISE", Scr.GREEN).button("abandon", "ABANDON", Scr.RED);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) {
        t.setInteger("st", st); t.setBoolean("acc", accepted); t.setLong("start", startAt);
        for (int i = 0; i < 5; i++) { t.setBoolean("ok" + i, ok[i]); t.setBoolean("bad" + i, bad[i]); }
        long[] c = new long[closing.size()]; int k = 0; for (long l : closing) c[k++] = l;
        net.minecraft.nbt.NBTTagList cl = new net.minecraft.nbt.NBTTagList(); for (long l : c) cl.appendTag(new net.minecraft.nbt.NBTTagLong(l)); t.setTag("closing", cl);
        t.setString("log", String.join("\n", log));
    }
    @Override protected void restore(NBTTagCompound t) {
        st = t.getInteger("st"); accepted = t.getBoolean("acc"); startAt = t.getLong("start");
        for (int i = 0; i < 5; i++) { ok[i] = t.getBoolean("ok" + i); bad[i] = t.getBoolean("bad" + i); }
        closing.clear();
        net.minecraft.nbt.NBTTagList cl = t.getTagList("closing", net.minecraftforge.common.util.Constants.NBT.TAG_LONG);
        for (int i = 0; i < cl.tagCount(); i++) closing.add(((net.minecraft.nbt.NBTTagLong) cl.get(i)).getLong());
        log.clear(); for (String s : t.getString("log").split("\n")) if (!s.isEmpty()) log.addLast(s);
    }
}
