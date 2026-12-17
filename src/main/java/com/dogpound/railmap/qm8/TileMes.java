package com.dogpound.railmap.qm8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.Planner;
import com.dogpound.railmap.factory.TilePlanner;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * MES / OEE Dashboard (batch 8 F #22): the factory's manufacturing execution system on a 3-wide supervisor desk. It
 * watches every commissioned factory plant and food bottling line within 96 blocks, once a second:
 * <ul>
 *   <li>DOWNTIME REASON CODES: a stopped plant is coded automatically from what it is really doing (BREAKDOWN,
 *   E-STOP, NO POWER, STARVED, BLOCKED OUTPUT, HOLD - energy / air / fire trip, PLANNER HOLD, IDLE); the operator can
 *   re-code the current stop (CHANGEOVER, MAINTENANCE, PLANNED STOP, QUALITY, NO OPERATOR). PLANNED STOP is taken out of
 *   the planned time, as in real OEE.</li>
 *   <li>OEE = AVAILABILITY (run / planned time) x PERFORMANCE (output / run time at the plant's best demonstrated rate)
 *   x QUALITY (the quality lab's first-pass yield of the material the plant makes - steel, rail, fabrications; the
 *   bottling line's own good / total), per plant and plant-wide, per shift and since commissioning.</li>
 *   <li>WORK ORDERS across all plants: quantity, due time, release / hold, progress counted from what the plant really
 *   makes; FROM PLAN raises them from the nearest Production Planning Console's demand. Late orders alarm.</li>
 *   <li>SHIFT REPORTS every 8 game hours (or SHIFT END with the supervisor key): OEE, output, the top loss per plant.</li>
 * </ul>
 * 12 V + 120-240 V AC.
 */
public class TileMes extends DcsTile {
    static final int RANGE = 96, SHIFT = 8000;
    static final String[] CODE = {"RUNNING", "BREAKDOWN", "E-STOP", "NO POWER", "STARVED", "BLOCKED OUTPUT", "HOLD", "PLANNER HOLD", "IDLE", "CHANGEOVER", "MAINTENANCE", "PLANNED STOP", "QUALITY", "NO OPERATOR"};
    static final int C_RUN = 0, C_IDLE = 8, C_FIRST_OP = 9, C_PLANNED = 11;
    static final int[] QTY = {10, 25, 50, 100, 250, 500, 1000};
    static final int[] DUE_H = {1, 2, 4, 8, 24};

    /** one plant / line the MES follows */
    static final class St {
        long key; String name = ""; String fam = "";
        long planned, run, made, rej; int lastMade = -1, lastRej = -1; double best;           // best demonstrated, items per second
        long sPlanned, sRun, sMade, sRej;                                                      // this shift
        final long[] down = new long[CODE.length], sDown = new long[CODE.length];
        int code, opCode = -1; long stopSecs; boolean seen;
        final Deque<int[]> window = new ArrayDeque<>();                                       // made counter, 1 s samples, for the best rate

        double a(boolean shift) { long p = shift ? sPlanned : planned; return p == 0 ? 1 : (shift ? sRun : run) / (double) p; }
        double p(boolean shift) { long r = shift ? sRun : run; return r == 0 || best <= 0 ? (r == 0 ? 1 : 0) : Math.min(1, (shift ? sMade : made) / (r * best)); }
    }

    static final class Wo {
        int id, qty, done, state;                    // 0 queued, 1 released, 2 complete, 3 closed
        long plant, due; String plantName = "", by = "";
        String stateName() { return new String[]{"QUEUED", "RELEASED", "COMPLETE", "CLOSED"}[state]; }
    }

    final Map<Long, St> sts = new LinkedHashMap<>();
    final List<Wo> wos = new ArrayList<>();
    final Deque<String> reports = new ArrayDeque<>();
    int sel, woSel, woSeq, shiftNo = 1;
    long shiftStart;
    final Trend tOee = new Trend(240), tSel = new Trend(240);

    @Override public String wiredName() { return "MES / OEE dashboard " + tag(); }
    @Override protected double watts() { return 900; }

    List<St> list() { List<St> l = new ArrayList<>(); for (St s : sts.values()) if (s.seen) l.add(s); return l; }
    St selected() { List<St> l = list(); return l.isEmpty() ? null : l.get(Math.floorMod(sel, l.size())); }
    Wo woSelected() { return wos.isEmpty() ? null : wos.get(Math.floorMod(woSel, wos.size())); }
    boolean sup() { return ctl.get("k_sup") == 1; }
    int qty() { return QTY[Math.floorMod(ctl.get("s_qty"), QTY.length)]; }
    int dueH() { return DUE_H[Math.floorMod(ctl.get("s_due"), DUE_H.length)]; }

    /** the material a plant makes, for the lab's yield */
    static String famOf(MachineType t) {
        if (t == null) return "";
        return switch (t) {
            case BLAST_FURNACE, ARC_FURNACE, SMELTER -> Cert.Fam.STEEL.name();
            case ROLLING_MILL -> Cert.Fam.RAIL.name();
            case WELDING_CELL, ASSEMBLY_LINE -> Cert.Fam.STEEL.name();
            case WIRE_DRAWER -> Cert.Fam.COPPER.name();
            default -> "";
        };
    }

    double q(St s, boolean shift) {
        if (s.fam.equals("LINE")) { long m = shift ? s.sMade : s.made, r = shift ? s.sRej : s.rej; return m + r == 0 ? 1 : m / (double) (m + r); }
        return s.fam.isEmpty() ? 1 : QmData.get(world).yield(s.fam);
    }
    double oee(St s, boolean shift) { return s.a(shift) * s.p(shift) * q(s, shift); }

    double plantOee(boolean shift) {
        double w = 0, sum = 0;
        for (St s : list()) { double k = shift ? s.sPlanned : s.planned; sum += oee(s, shift) * k; w += k; }
        return w == 0 ? 0 : sum / w;
    }

    /** auto reason code of a factory plant's current state */
    static int code(TileMachine m) {
        if (m.burnt) return 1;
        if (m.dcsEstop()) return 2;
        String f = m.planFault();
        if (f.startsWith("no power")) return 3;
        if (f.contains("no room")) return 5;
        if (f.startsWith("HOLD")) return 6;
        if (!m.planHold.isEmpty()) return 7;
        if (m.planRunning()) return m.dcsBin() == 0 && m.type() != MachineType.BOREHOLE_PUMP && m.type() != MachineType.WATER_TOWER && m.type() != MachineType.UNLOADER ? 4 : C_RUN;
        return f.isEmpty() ? C_IDLE : 1;
    }

    @Override
    protected void second() {
        long now = world.getTotalWorldTime();
        if (shiftStart == 0) shiftStart = now;
        if (!live()) return;
        for (St s : sts.values()) s.seen = false;
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) {
            if (t.isInvalid() || t.getPos().distanceSq(pos) > (double) RANGE * RANGE) continue;
            int c, made, rej = 0; String name, fam;
            if (t instanceof TileMachine m && m.formed() && m.type() != null) { c = code(m); made = m.dcsMade(); name = DcsTile.name(m); fam = famOf(m.type()); }
            else if (t instanceof TileBottling b) { c = b.mesCode(); made = b.good; rej = b.rejects; name = "BOTTLING " + t.getPos().getX() + "," + t.getPos().getZ(); fam = "LINE"; }
            else continue;
            St s = sts.computeIfAbsent(t.getPos().toLong(), k -> new St());
            s.key = t.getPos().toLong(); s.name = name; s.fam = fam; s.seen = true;
            int dm = s.lastMade < 0 || made < s.lastMade ? 0 : made - s.lastMade, dr = s.lastRej < 0 || rej < s.lastRej ? 0 : rej - s.lastRej;
            s.lastMade = made; s.lastRej = rej;
            if (c == C_RUN) { s.opCode = -1; s.stopSecs = 0; } else s.stopSecs++;
            int eff = c != C_RUN && s.opCode >= 0 ? s.opCode : c;
            s.code = eff;
            boolean planned = eff != C_PLANNED;
            if (planned) { s.planned++; s.sPlanned++; }
            if (eff == C_RUN) { s.run++; s.sRun++; }
            s.down[eff]++; s.sDown[eff]++;
            s.made += dm; s.sMade += dm; s.rej += dr; s.sRej += dr;
            s.window.addLast(new int[]{made, eff == C_RUN ? 1 : 0});
            while (s.window.size() > 120) s.window.removeFirst();
            if (s.window.size() >= 60) {                                                        // best demonstrated rate over a 2-minute window of pure running
                boolean allRun = true; for (int[] w : s.window) if (w[1] == 0) { allRun = false; break; }
                if (allRun) s.best = Math.max(s.best, (s.window.getLast()[0] - s.window.getFirst()[0]) / (double) (s.window.size() - 1));
            }
            for (Wo w : wos) if (w.state == 1 && w.plant == s.key && dm > 0) {
                w.done += dm;
                if (w.done >= w.qty) { w.state = 2; event("WORK ORDER WO-" + w.id + " COMPLETE: " + w.done + "/" + w.qty + " on " + w.plantName); PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f); }
            }
        }
        if (now - shiftStart >= SHIFT) shiftEnd("auto");
        if (age % 300 < 20) { tOee.add((float) (plantOee(true) * 100)); St s = selected(); tSel.add(s == null ? Float.NaN : (float) (oee(s, true) * 100)); }
        boolean late = false;
        for (Wo w : wos) if ((w.state == 0 || w.state == 1) && now > w.due) late = true;
        alarm("late", late, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "WORK ORDER LATE on MES " + tag() + " - see the WORK ORDERS page");
        alarm("oee", list().size() > 0 && shiftSecs() > 600 && plantOee(true) < 0.4, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "PLANT OEE %.0f %% this shift on MES %s - check the DOWNTIME pareto", plantOee(true) * 100, tag()));
        St s = selected();
        boolean uncoded = false; for (St x : list()) if (x.code == C_IDLE && x.stopSecs > 600 && x.opCode < 0) uncoded = true;
        alarm("code", uncoded, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "LONG UNCODED STOP on MES " + tag() + " - a plant idle 10 min: give it a reason code");
        double po = plantOee(true);
        put("run", s != null && s.code == C_RUN); put("down", s != null && s.code != C_RUN); put("wc", po >= 0.85); put("low", list().size() > 0 && po < 0.6);
        put("latel", late); put("wodone", wos.stream().anyMatch(w -> w.state == 2)); put("plan", planner() != null); put("supl", sup()); put("opc", s != null && s.opCode >= 0);
        put("g_oee", (int) Math.round(po * 100));
        put("g_a", s == null ? 0 : (int) Math.round(s.a(true) * 100)); put("g_p", s == null ? 0 : (int) Math.round(s.p(true) * 100)); put("g_q", s == null ? 0 : (int) Math.round(q(s, true) * 100));
        text("plant", s == null ? "NO PLANTS" : s.name);
        text("oee", s == null ? "OEE --" : String.format(Locale.ROOT, "OEE %.0f%%", oee(s, true) * 100));
        text("apq", s == null ? "" : String.format(Locale.ROOT, "A%.0f P%.0f Q%.0f", s.a(true) * 100, s.p(true) * 100, q(s, true) * 100));
        text("coded", s == null ? "" : CODE[s.code] + (s.code != C_RUN ? " " + s.stopSecs / 60 + "M" : ""));
        Wo w = woSelected();
        text("wo", w == null ? "NO WORK ORDERS" : "WO-" + w.id + " " + w.done + "/" + w.qty + " " + w.stateName());
        text("shiftd", String.format(Locale.ROOT, "SHIFT %d  %s LEFT", shiftNo, hm(Math.max(0, SHIFT - (now - shiftStart)))));
        text("plt", String.format(Locale.ROOT, "PLANT %.0f%%", po * 100));
        text("qty", "QTY " + qty() + " DUE " + dueH() + "H");
    }

    long shiftSecs() { long n = 0; for (St s : list()) n = Math.max(n, s.sPlanned); return n; }
    static String hm(long ticks) { long m = ticks * 60 / 1000; return String.format(Locale.ROOT, "%d:%02d", m / 60, m % 60); }

    TilePlanner planner() {
        TilePlanner best = null; double d = 1e18;
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList))
            if (t instanceof TilePlanner p && !t.isInvalid() && t.getPos().distanceSq(pos) < (double) RANGE * RANGE && t.getPos().distanceSq(pos) < d) { best = p; d = t.getPos().distanceSq(pos); }
        return best;
    }

    void shiftEnd(String how) {
        StringBuilder r = new StringBuilder(String.format(Locale.ROOT, "SHIFT %d %s (%s): plant OEE %.0f %%", shiftNo, Recorder.clock(world, world.getTotalWorldTime()), how, plantOee(true) * 100));
        long made = 0;
        for (St s : list()) {
            made += s.sMade;
            int top = -1; for (int i = 1; i < CODE.length; i++) if (s.sDown[i] > 0 && (top < 0 || s.sDown[i] > s.sDown[top])) top = i;
            r.append(String.format(Locale.ROOT, "\n  %s: OEE %.0f %% (A %.0f P %.0f Q %.0f) made %d%s", s.name, oee(s, true) * 100, s.a(true) * 100, s.p(true) * 100, q(s, true) * 100, s.sMade, top < 0 ? "" : " · top loss " + CODE[top] + " " + s.sDown[top] / 60 + " min"));
        }
        r.append("\n  total made ").append(made);
        reports.addFirst(r.toString());
        while (reports.size() > 6) reports.removeLast();
        event(String.format(Locale.ROOT, "SHIFT %d REPORT: plant OEE %.0f %%, %d made", shiftNo, plantOee(true) * 100, made));
        for (St s : sts.values()) { s.sPlanned = s.sRun = s.sMade = s.sRej = 0; Arrays.fill(s.sDown, 0); }
        shiftNo++; shiftStart = world.getTotalWorldTime();
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("k_sup")) { ctl.set(id, sup() ? 0 : 1); note("SUPERVISOR KEY " + (sup() ? "ON" : "off") + " (" + who(p) + ")"); return sup() ? "§aSupervisor key ON" : "§7Supervisor key off"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        List<St> l = list();
        if (id.startsWith("pick:")) { try { sel = Integer.parseInt(id.substring(5)); } catch (NumberFormatException e) { return null; } St s = selected(); return s == null ? "" : "§7" + s.name; }
        switch (id) {
            case "prv": case "nxt": if (l.isEmpty()) return "§cNo plants within " + RANGE + " blocks"; sel = Math.floorMod(sel + (id.equals("nxt") ? 1 : -1), l.size()); return "§7" + selected().name;
            case "wprv": case "wnxt": if (wos.isEmpty()) return "§7No work orders"; woSel = Math.floorMod(woSel + (id.equals("wnxt") ? 1 : -1), wos.size()); return "§7WO-" + woSelected().id;
            case "code": {
                St s = selected();
                if (s == null) return "§cNo plant";
                if (s.code == C_RUN) return "§7" + s.name + " is running - nothing to code";
                s.opCode = s.opCode < C_FIRST_OP ? C_FIRST_OP : s.opCode + 1 >= CODE.length ? -1 : s.opCode + 1;
                note("CODE " + s.name + ": " + (s.opCode < 0 ? "auto" : CODE[s.opCode]) + " (" + who(p) + ")");
                return "§eStop coded: " + (s.opCode < 0 ? "AUTO (" + CODE[s.code] + ")" : CODE[s.opCode]);
            }
            case "newwo": {
                St s = selected();
                if (s == null) return "§cNo plant";
                if (wos.size() >= 12) return "§cWork order list full - CLOSE finished ones";
                Wo w = new Wo(); w.id = ++woSeq; w.plant = s.key; w.plantName = s.name; w.qty = qty(); w.due = world.getTotalWorldTime() + dueH() * 1000L; w.by = who(p);
                wos.add(w); woSel = wos.size() - 1;
                event("WORK ORDER WO-" + w.id + " raised: " + w.qty + " on " + w.plantName + ", due in " + dueH() + " h (" + who(p) + ")");
                return "§aWO-" + w.id + " queued - RELEASE it to the floor";
            }
            case "rel": {
                Wo w = woSelected();
                if (w == null) return "§7No work order";
                if (w.state >= 2) return "§7WO-" + w.id + " is " + w.stateName();
                w.state = w.state == 1 ? 0 : 1;
                if (w.state == 1 && world.getTileEntity(BlockPos.fromLong(w.plant)) instanceof TileMachine m && !m.planRunning() && !m.dcsEstop()) m.press("start", null);
                event("WO-" + w.id + " " + (w.state == 1 ? "RELEASED" : "HELD") + " (" + who(p) + ")");
                return w.state == 1 ? "§aWO-" + w.id + " released - " + w.plantName + " started" : "§eWO-" + w.id + " held";
            }
            case "close": {
                Wo w = woSelected();
                if (w == null) return "§7No work order";
                if (!sup()) return "§cClosing a work order needs the supervisor key";
                wos.remove(w); woSel = Math.max(0, woSel - 1);
                event("WO-" + w.id + " CLOSED at " + w.done + "/" + w.qty + " (" + who(p) + ")");
                return "§7WO-" + w.id + " closed";
            }
            case "fromplan": {
                TilePlanner tp = planner();
                if (tp == null) return "§cNo Production Planning Console within " + RANGE + " blocks";
                Planner.Plan pl = tp.plan();
                if (pl == null) return "§cThe planner has no plan yet (turn it to ADVISE / AUTO)";
                int n = 0;
                for (Planner.PlantRow r : pl.rows) {
                    if (wos.size() >= 12) break;
                    double dem = pl.demand.getOrDefault(r.stage, 0.0); int plants = Math.max(1, pl.plants.getOrDefault(r.stage, 1));
                    int q = (int) Math.ceil(dem / plants);
                    if (q <= 0 || r.m == null) continue;
                    boolean has = false; for (Wo w : wos) if (w.plant == r.m.getPos().toLong() && w.state < 2) has = true;
                    if (has) continue;
                    Wo w = new Wo(); w.id = ++woSeq; w.plant = r.m.getPos().toLong(); w.plantName = DcsTile.name(r.m); w.qty = q; w.due = world.getTotalWorldTime() + 1000; w.by = "planner"; w.state = 1;
                    wos.add(w); n++;
                }
                event("FROM PLAN: " + n + " work order(s) released from the planner's demand (" + who(p) + ")");
                return n == 0 ? "§7The plan wants nothing new" : "§a" + n + " work order(s) raised and released from the plan (1 h each)";
            }
            case "shift": if (!sup()) return "§cEnding the shift needs the supervisor key"; shiftEnd(who(p)); return "§aShift report written";
            case "reset": if (!sup()) return "§cResetting the counters needs the supervisor key"; sts.clear(); event("MES counters reset (" + who(p) + ")"); return "§eAll OEE counters reset";
            default: return null;
        }
    }

    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%d plants · plant OEE %.0f %% this shift · %d work orders · shift %d", list().size(), plantOee(true) * 100, wos.size(), shiftNo);
    }
    @Override public int wiredLamp() { return !live() ? 3 : wos.stream().anyMatch(w -> w.state < 2 && world.getTotalWorldTime() > w.due) ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("plants", list().size()); m.put("oeeShift", Math.round(plantOee(true) * 100)); m.put("oeeTotal", Math.round(plantOee(false) * 100)); m.put("workOrders", wos.size()); m.put("shift", shiftNo); }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        List<St> l = list();
        St s = selected();
        Pg g = new Pg("MES / OEE " + tag(), String.format(Locale.ROOT, "§fplant OEE %.0f %% §7shift %d", plantOee(true) * 100, shiftNo), page, "OVERVIEW", "OEE", "WORK ORDERS", "DOWNTIME", "SHIFTS", "LOG");
        switch (page) {
            case 1 -> {
                g.pen("PLANT OEE %", 0x60FF60, 0, 100, 85, tOee.get()).pen("SELECTED %", 0xFFB020, 0, 100, Double.NaN, tSel.get()).span("15 s samples");
                if (s == null) g.line("§8No plants within " + RANGE + " blocks");
                else {
                    g.line("§f" + s.name + " §7- " + CODE[s.code] + (s.code != C_RUN ? " for " + s.stopSecs / 60 + " min" : "") + " · best rate §f" + String.format(Locale.ROOT, "%.1f /min", s.best * 60));
                    g.bar("AVAIL", s.a(true), 1, Pg.BLUE, String.format(Locale.ROOT, "%.0f %% (%d / %d s)", s.a(true) * 100, s.sRun, s.sPlanned));
                    g.bar("PERF", s.p(true), 1, Pg.PURPLE, String.format(Locale.ROOT, "%.0f %% (%d made)", s.p(true) * 100, s.sMade));
                    g.bar("QUALITY", q(s, true), 1, Pg.CYAN, String.format(Locale.ROOT, "%.0f %%%s", q(s, true) * 100, s.fam.equals("LINE") ? " (" + s.sRej + " rejects)" : s.fam.isEmpty() ? " (no lab data)" : " (lab yield " + s.fam.toLowerCase(Locale.ROOT) + ", " + QmData.get(world).tested(s.fam) + " lots)"));
                    g.bar("OEE", oee(s, true), 1, oee(s, true) >= 0.85 ? Pg.GREEN : oee(s, true) >= 0.6 ? Pg.AMBER : Pg.RED, String.format(Locale.ROOT, "%.0f %% shift · %.0f %% lifetime", oee(s, true) * 100, oee(s, false) * 100));
                }
                g.button("prv", "< PLANT", Pg.GREY).button("nxt", "PLANT >", Pg.GREY).button("code", "REASON CODE", Pg.AMBER).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                long now = world.getTotalWorldTime();
                for (int i = 0; i < wos.size(); i++) {
                    Wo w = wos.get(i);
                    boolean late = w.state < 2 && now > w.due;
                    g.bar((i == Math.floorMod(woSel, wos.size()) ? "> " : "") + "WO-" + w.id, w.done, Math.max(1, w.qty), w.state == 2 ? Pg.GREEN : late ? Pg.RED : w.state == 1 ? Pg.BLUE : Pg.GREY,
                            w.done + "/" + w.qty + " " + w.stateName() + " " + w.plantName + (w.state < 2 ? (late ? " LATE" : " due " + hm(w.due - now)) : ""));
                }
                if (wos.isEmpty()) g.line("§8No work orders. Pick a plant, set QTY / DUE, press NEW WO - or FROM PLAN.");
                g.line("§7New order: §f" + qty() + " §7on §f" + (s == null ? "-" : s.name) + " §7due in §f" + dueH() + " h" + (planner() != null ? " §7· planner linked" : ""));
                g.button("newwo", "NEW WO", Pg.GREEN).button("rel", "RELEASE/HOLD", Pg.BLUE).button("close", "CLOSE WO", Pg.RED).button("wprv", "< WO", Pg.GREY).button("wnxt", "WO >", Pg.GREY)
                        .button("s_qty", "QTY", Pg.PURPLE).button("s_due", "DUE", Pg.PURPLE).button("fromplan", "FROM PLAN", Pg.CYAN).button("prv", "< PLANT", Pg.GREY).button("nxt", "PLANT >", Pg.GREY);
            }
            case 3 -> {
                long[] tot = new long[CODE.length];
                for (St x : l) for (int i = 0; i < CODE.length; i++) tot[i] += s == null || x == s ? x.sDown[i] : 0;
                Integer[] idx = new Integer[CODE.length - 1]; for (int i = 0; i < idx.length; i++) idx[i] = i + 1;
                Arrays.sort(idx, (a, b) -> Long.compare(tot[b], tot[a]));
                long max = Math.max(1, tot[idx[0]]);
                g.line("§7Downtime pareto this shift - " + (s == null ? "all plants" : "§f" + s.name) + " §7(running " + tot[0] / 60 + " min)");
                int n = 0;
                for (int i : idx) { if (tot[i] == 0 || n++ >= 8) continue; g.bar(CODE[i], tot[i], max, i >= C_FIRST_OP ? Pg.PURPLE : i == 1 || i == 2 ? Pg.RED : Pg.AMBER, tot[i] / 60 + " min " + tot[i] % 60 + " s"); }
                if (n == 0) g.line("§aNo downtime this shift");
                g.button("code", "REASON CODE", Pg.AMBER).button("prv", "< PLANT", Pg.GREY).button("nxt", "PLANT >", Pg.GREY);
            }
            case 4 -> {
                for (String r : reports) for (String line : r.split("\n")) g.line(line.startsWith("  ") ? "§7" + line : "§f" + line);
                if (reports.isEmpty()) g.line("§8No shift reports yet - one every 8 game hours");
                g.button("shift", "SHIFT END", Pg.BLUE).button("reset", "RESET OEE", Pg.RED);
            }
            case 5 -> { for (String x : log) g.line("§7" + x); if (log.isEmpty()) g.line("§8(no events yet)"); }
            default -> {
                int n = Math.min(12, l.size());
                for (int i = 0; i < n; i++) {
                    St x = l.get(i);
                    int col = x.code == C_RUN ? Pg.GREEN : x.code == 1 || x.code == 2 ? Pg.RED : x.code == C_PLANNED ? Pg.BLUE : x.code >= C_FIRST_OP ? Pg.PURPLE : Pg.AMBER;
                    g.box(2 + (i % 4) * 24.5, 2 + (i / 4) * 16, 22.5, 14, col, x.name + "/" + CODE[x.code] + "/OEE " + Math.round(oee(x, true) * 100) + "%", "pick:" + i);
                }
                if (l.isEmpty()) g.line("§8No commissioned factory plants or bottling lines within " + RANGE + " blocks");
                g.line(String.format(Locale.ROOT, "§7Plant OEE §f%.0f %% §7this shift · §f%.0f %% §7lifetime · %d plants · world class is 85 %%", plantOee(true) * 100, plantOee(false) * 100, l.size()));
                g.button("prv", "< PLANT", Pg.GREY).button("nxt", "PLANT >", Pg.GREY).button("code", "REASON CODE", Pg.AMBER).button("ack", "ACK", Pg.AMBER);
            }
        }
        return g.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        NBTTagList a = new NBTTagList();
        for (St s : sts.values()) {
            NBTTagCompound c = new NBTTagCompound();
            c.setLong("k", s.key); c.setString("n", s.name); c.setString("f", s.fam); c.setLong("pl", s.planned); c.setLong("ru", s.run); c.setLong("ma", s.made); c.setLong("rj", s.rej); c.setDouble("b", s.best);
            c.setLong("spl", s.sPlanned); c.setLong("sru", s.sRun); c.setLong("sma", s.sMade); c.setLong("srj", s.sRej);
            int[] d = new int[CODE.length * 2]; for (int i = 0; i < CODE.length; i++) { d[i] = (int) s.down[i]; d[CODE.length + i] = (int) s.sDown[i]; }
            c.setIntArray("d", d); c.setInteger("op", s.opCode);
            a.appendTag(c);
        }
        t.setTag("sts", a);
        NBTTagList w = new NBTTagList();
        for (Wo o : wos) { NBTTagCompound c = new NBTTagCompound(); c.setInteger("id", o.id); c.setInteger("q", o.qty); c.setInteger("d", o.done); c.setInteger("s", o.state); c.setLong("p", o.plant); c.setLong("due", o.due); c.setString("pn", o.plantName); c.setString("by", o.by); w.appendTag(c); }
        t.setTag("wos", w);
        NBTTagList r = new NBTTagList(); for (String x : reports) r.appendTag(new NBTTagString(x)); t.setTag("rep", r);
        t.setInteger("sel", sel); t.setInteger("wsel", woSel); t.setInteger("wseq", woSeq); t.setInteger("shift", shiftNo); t.setLong("shiftAt", shiftStart);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        sts.clear();
        NBTTagList a = t.getTagList("sts", 10);
        for (int i = 0; i < a.tagCount(); i++) {
            NBTTagCompound c = a.getCompoundTagAt(i); St s = new St();
            s.key = c.getLong("k"); s.name = c.getString("n"); s.fam = c.getString("f"); s.planned = c.getLong("pl"); s.run = c.getLong("ru"); s.made = c.getLong("ma"); s.rej = c.getLong("rj"); s.best = c.getDouble("b");
            s.sPlanned = c.getLong("spl"); s.sRun = c.getLong("sru"); s.sMade = c.getLong("sma"); s.sRej = c.getLong("srj");
            int[] d = c.getIntArray("d"); if (d.length == CODE.length * 2) for (int k = 0; k < CODE.length; k++) { s.down[k] = d[k]; s.sDown[k] = d[CODE.length + k]; }
            s.opCode = c.hasKey("op") ? c.getInteger("op") : -1;
            sts.put(s.key, s);
        }
        wos.clear();
        NBTTagList w = t.getTagList("wos", 10);
        for (int i = 0; i < w.tagCount(); i++) { NBTTagCompound c = w.getCompoundTagAt(i); Wo o = new Wo(); o.id = c.getInteger("id"); o.qty = c.getInteger("q"); o.done = c.getInteger("d"); o.state = c.getInteger("s"); o.plant = c.getLong("p"); o.due = c.getLong("due"); o.plantName = c.getString("pn"); o.by = c.getString("by"); wos.add(o); }
        reports.clear(); NBTTagList r = t.getTagList("rep", 8); for (int i = 0; i < r.tagCount(); i++) reports.addLast(r.getStringTagAt(i));
        sel = t.getInteger("sel"); woSel = t.getInteger("wsel"); woSeq = t.getInteger("wseq"); shiftNo = Math.max(1, t.getInteger("shift")); shiftStart = t.getLong("shiftAt");
    }

    /** the OEE arithmetic without a world */
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        St s = new St(); s.best = 1.0;
        for (int i = 0; i < 1000; i++) { s.planned++; s.sPlanned++; if (i < 900) { s.run++; s.sRun++; s.made++; s.sMade++; } }
        if (Math.abs(s.a(true) - 0.9) > 1e-9) bad.add("availability 900/1000 != 0.9");
        if (Math.abs(s.p(true) - 1.0) > 1e-9) bad.add("performance at the best rate != 1");
        s.made = s.sMade = 450;
        if (Math.abs(s.p(true) - 0.5) > 1e-9) bad.add("performance at half rate != 0.5");
        St e = new St();
        if (e.a(true) != 1 || e.p(true) != 1) bad.add("a plant with no data should read 100 % (not NaN)");
        if (CODE[C_PLANNED].equals("PLANNED STOP") == false || CODE[C_IDLE].equals("IDLE") == false) bad.add("reason code table out of order");
        return bad;
    }
}
