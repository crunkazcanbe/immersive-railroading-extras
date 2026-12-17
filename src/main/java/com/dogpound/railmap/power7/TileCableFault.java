package com.dogpound.railmap.power7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.Insulation;
import com.dogpound.railmap.grid.Permits;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Cable Fault Location Bench (batch 7 #37): the cable test van's kit on a bench - insulation tester, TDR (time-domain
 * reflectometer), Murray-loop resistance bridge and a surge generator ("thumper") with arc-reflection. The test leads
 * go on a REAL feeder: Signal-Wrench a cable block (or its breaker) and click the LEAD clamp. The feeder must be dead
 * (it is checked like a permit check - leads on a live cable wreck the set, screwdriver repair).
 * <ul>
 *   <li>IR: megger the whole run - the worst insulation along it, pass / fail at 1 MΩ per kV + 1 MΩ.</li>
 *   <li>TDR: a pulse down the cable; the trace shows a dip at a low-resistance (earth) fault, a peak at an open
 *   (burnt-through) conductor and at the far end. The distance needs the right VELOCITY FACTOR for the cable
 *   (PVC ~0.62, MV XLPE ~0.56, HV ~0.55): a wrong VF reads the wrong distance. High-resistance faults do NOT show.</li>
 *   <li>BRIDGE: Murray loop - balance the dial until the galvanometer is centred; distance = 2L x ratio. Low-R only.</li>
 *   <li>SURGE: with the HV key on, charge and FIRE at 4-32 kV: if that breaks the fault down it flashes over - you hear
 *   the bang and see the smoke at the real spot (walk the route), and arc reflection gives the distance even for a
 *   high-resistance fault. Shots well above the cable's rating age healthy insulation (P7Config.thumpAges).</li>
 * </ul>
 * TRAINING key: INJECT a fault (earth or high-resistance) into the dead feeder; CLEAR puts it right. Real faults are
 * repaired with the screwdriver on the cable as always.
 */
public class TileCableFault extends P7Tile {
    static final int[] RANGE = {100, 250, 500, 1000, 2000};
    static final double[] VF = {0.50, 0.54, 0.56, 0.58, 0.60, 0.62, 0.66};
    static final int[] KV = {4, 8, 16, 32};
    static final String[] MODE = {"IR", "TDR", "BRIDGE", "SURGE"};
    static final int SEG = 20;

    long lead = Long.MIN_VALUE;
    // last measurement of the run
    final List<long[]> path = new ArrayList<>();    // {pos, distance m}
    double length;
    String reading = "", found = "";
    double cursor, bridge = 500;
    int charge, shots;
    boolean hvOn;
    final Set<Long> injected = new HashSet<>();
    long liveSince;

    public TileCableFault() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Cable fault bench " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : lead == Long.MIN_VALUE ? "test leads not connected" : MODE[mode()] + " · " + (found.isEmpty() ? reading : "FOUND " + found); }
    @Override public int wiredLamp() { return !live() ? 3 : hvOn ? 2 : 1; }

    int mode() { return Math.floorMod(ctl.get("s_mode"), MODE.length); }
    int range() { return RANGE[Math.floorMod(ctl.get("s_range"), RANGE.length)]; }
    double vfSet() { return VF[Math.floorMod(ctl.get("s_vf") + 2, VF.length)]; }     // default position = 0.56
    int kv() { return KV[Math.floorMod(ctl.get("s_kv"), KV.length)]; }
    boolean hvKey() { return ctl.get("k_hv") == 1; }
    boolean training() { return ctl.get("k_train") == 1; }

    // ---- the cable run -----------------------------------------------------------------------------------------------
    /** walk the cable from the lead point: every cable block and its distance (1 block = 1 m); stops at machines and at a burnt-through block */
    static List<long[]> walk(GridData d, long start) {
        List<long[]> out = new ArrayList<>();
        Map<Long, Integer> dist = new HashMap<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        dist.put(start, 0); q.add(start);
        while (!q.isEmpty()) {
            long cur = q.poll();
            GridData.Node cn = d.nodes().get(cur);
            if (cn == null) continue;
            if (cn.kind == GridKind.CABLE) out.add(new long[]{cur, dist.get(cur)});
            if (cur != start && (cn.kind != GridKind.CABLE || cn.burnt)) continue;
            BlockPos p = BlockPos.fromLong(cur);
            for (EnumFacing f : EnumFacing.values()) {
                long nb = p.offset(f).toLong();
                GridData.Node nn = d.nodes().get(nb);
                if (nn == null || dist.containsKey(nb)) continue;
                if (nn.kind != GridKind.CABLE) continue;        // the run ends at the next machine
                dist.put(nb, dist.get(cur) + 1);
                q.add(nb);
            }
        }
        return out;
    }

    /** fault type at a cable block: E earth (low-R), H high-resistance, O open, or 0 */
    static char fault(GridData.Node n) { return n.burnt ? 'O' : n.efault != 0 ? 'E' : n.insul < 0.5f ? 'H' : 0; }

    /** voltage at which a fault flashes over (kV) */
    static double breakdownKv(GridData.Node n) { return n.efault != 0 ? 2 : n.burnt ? 99 : 4 + (n.insul - 0.25) * 80; }

    /** the cable's true velocity factor by its insulation */
    static double vfTrue(GridData.Node n) {
        if (n == null) return 0.56;
        Elec.Spec s = n.cable();
        return s == null || s.ins == null ? 0.56 : switch (s.ins) { case LV -> 0.62; case MV -> 0.56; case HV -> 0.55; };
    }

    void refresh() {
        path.clear(); length = 0;
        if (lead == Long.MIN_VALUE) return;
        GridData d = GridData.get(world);
        path.addAll(walk(d, lead));
        for (long[] e : path) length = Math.max(length, e[1]);
    }

    long[] firstFault(GridData d, String types) {
        long[] best = null;
        for (long[] e : path) { GridData.Node n = d.nodes().get(e[0]); if (n == null) continue; char f = fault(n); if (f != 0 && types.indexOf(f) >= 0 && (best == null || e[1] < best[1])) best = e; }
        return best;
    }

    boolean deadCheck(EntityPlayer p) {
        BlockPos lp = BlockPos.fromLong(lead);
        if (!Permits.liveNow(world, lp)) return true;
        if (P7Config.liveLeadsBurn) {
            term.burnt = true;
            if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.SMOKE_LARGE, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 30, 0.4, 0.3, 0.4, 0.02);
            PackSounds.play(world, pos, "grid.arc_crack", 1.2f, 0.8f);
            trip("live", AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "CABLE FAULT SET " + at() + " DESTROYED: test leads put on a LIVE cable at " + lp.getX() + " " + lp.getY() + " " + lp.getZ() + " - screwdriver to repair");
            controlsChanged();
        }
        return false;
    }

    void located(long[] e, String how) {
        BlockPos fp = BlockPos.fromLong(e[0]);
        found = String.format(Locale.ROOT, "%d M -> %d %d %d", e[1], fp.getX(), fp.getY(), fp.getZ());
        event("FAULT LOCATED by " + how + ": " + e[1] + " m from the lead, cable block " + fp.getX() + " " + fp.getY() + " " + fp.getZ());
        AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":found", AlarmManager.Cat.FAULT, AlarmManager.Sev.INFO,
                "CABLE FAULT LOCATED " + e[1] + " m from " + BlockPos.fromLong(lead).getX() + "," + BlockPos.fromLong(lead).getZ() + " at " + fp.getX() + " " + fp.getY() + " " + fp.getZ() + " (" + how + ")", fp, false);
    }

    // ---- the tests ---------------------------------------------------------------------------------------------------
    String run(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (lead == Long.MIN_VALUE) return "§eConnect the test leads: Signal-Wrench a cable block, then click the LEAD clamp";
        if (!deadCheck(p)) return "§c⚡ THE CABLE IS LIVE" + (P7Config.liveLeadsBurn ? " - the set is wrecked" : " - leads refused") + ". Open + earth it first";
        refresh();
        GridData d = GridData.get(world);
        if (path.isEmpty()) return "§eNo cable from the lead point - pick a cable block or the breaker at the end of one";
        switch (mode()) {
            case 0 -> {                                                            // megger
                GridData.Node worst = null;
                for (long[] e : path) { GridData.Node n = d.nodes().get(e[0]); if (n != null && (worst == null || n.efault > worst.efault || n.efault == worst.efault && n.insul < worst.insul)) worst = n; }
                Elec.Level lv = levelOf(d);
                double testV = lv == null ? 1000 : lv.volts;
                boolean ok = worst == null || Insulation.passes(worst, testV);
                reading = "IR " + (worst == null ? "-" : Insulation.megohms(worst)) + (ok ? " PASS" : " FAIL");
                note(String.format(Locale.ROOT, "IR TEST %.0f m run: lowest %s - %s", length, worst == null ? "-" : Insulation.megohms(worst), ok ? "PASS" : "FAIL"));
                return (ok ? "§a" : "§c") + reading;
            }
            case 1 -> {
                long[] f = firstFault(d, "EO");
                reading = f == null ? "TDR NO EVENT TO END" : "TDR EVENT FOUND";
                note(String.format(Locale.ROOT, "TDR PULSE range %d m VF %.2f", range(), vfSet()));
                return "§bPulse sent - read the trace on the SCREEN, move the cursor onto the reflection";
            }
            case 2 -> { reading = "BRIDGE " + Math.round(bridge) + " PERMILLE"; return "§bBridge energised - balance the dial until the galvanometer is centred"; }
            default -> { return "§eSURGE mode: HV key ON, then FIRE"; }
        }
    }

    Elec.Level levelOf(GridData d) {
        GridData.Net n = d.netOf(BlockPos.fromLong(lead));
        return n == null ? null : n.level;
    }

    /** the trace the TDR shows: one amplitude per segment (0.5 = flat, < 0.5 = dip, > 0.5 = peak) and the event markers */
    double[] trace(GridData d) {
        double[] t = new double[SEG];
        Arrays.fill(t, 0.5);
        if (path.isEmpty()) return t;
        double vfT = vfTrue(d.nodes().get(path.get(0)[0]));
        double seg = range() / (double) SEG;
        boolean blocked = false;
        List<long[]> sorted = new ArrayList<>(path);
        sorted.sort(Comparator.comparingLong(e -> e[1]));
        for (long[] e : sorted) {
            GridData.Node n = d.nodes().get(e[0]);
            if (n == null || blocked) continue;
            char f = fault(n);
            if (f != 'E' && f != 'O') continue;
            double shown = e[1] * vfSet() / vfT;
            int i = (int) (shown / seg);
            if (i < SEG) t[i] = f == 'E' ? 0.05 : 0.95;
            blocked = true;                                                        // little gets past a short / an open
        }
        if (!blocked) { double shown = length * vfSet() / vfT; int i = (int) (shown / seg); if (i < SEG) t[i] = 0.85; }   // the far end (open into the next machine)
        return t;
    }

    double cursorTrue(GridData d) { return path.isEmpty() ? 0 : cursor * vfTrue(d.nodes().get(path.get(0)[0])) / vfSet(); }

    String checkCursor() {
        GridData d = GridData.get(world);
        long[] f = firstFault(d, "EO");
        if (f != null && Math.abs(cursorTrue(d) - f[1]) <= 2.5) { located(f, "TDR"); return "§aCursor on the reflection: fault " + f[1] + " m"; }
        return null;
    }

    double galv(GridData d) {
        long[] f = firstFault(d, "E");
        if (f == null || path.isEmpty()) return 0;                                 // no low-R fault: the bridge can't balance on anything
        double x = 2 * length * bridge / 1000.0;
        return Math.max(-1, Math.min(1, (x - f[1]) / Math.max(4, length * 0.25)));
    }

    String fire(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (mode() != 3) return "§eTurn the mode selector to SURGE";
        if (!hvKey()) return "§eHV ENABLE key is OFF";
        if (ctl.get("m_estop") == 1) return "§cHV emergency stop is in";
        if (lead == Long.MIN_VALUE) return "§eConnect the test leads first";
        if (charge < 100) return "§eSurge capacitor charging " + charge + " %";
        if (!deadCheck(p)) return "§c⚡ THE CABLE IS LIVE";
        refresh();
        GridData d = GridData.get(world);
        charge = 0; shots++;
        PackSounds.play(world, pos, "grid.arc_crack", 0.7f, 1.4f);
        long[] hit = null;
        for (long[] e : path) {
            GridData.Node n = d.nodes().get(e[0]);
            if (n == null || fault(n) == 0 || fault(n) == 'O') continue;
            if (kv() >= breakdownKv(n) && (hit == null || e[1] < hit[1])) hit = e;
        }
        Elec.Level lv = levelOf(d);
        if (P7Config.thumpAges && lv != null && kv() * 1000.0 > 3 * lv.volts / Math.sqrt(3)) {
            for (long[] e : path) { GridData.Node n = d.nodes().get(e[0]); if (n != null && n.efault == 0) n.insul = Math.max(0.26f, n.insul - 0.002f); }
            d.markDirty();
        }
        if (hit == null) { note("SURGE " + kv() + " kV: no breakdown"); return "§7" + kv() + " kV shot - no flashover. Raise the voltage (or the fault is an open / there is none)"; }
        BlockPos fp = BlockPos.fromLong(hit[0]);
        if (world.isBlockLoaded(fp)) {
            PackSounds.play(world, fp, "grid.arc_crack", 2.0f, 0.6f);
            if (world instanceof WorldServer ws) {
                ws.spawnParticle(EnumParticleTypes.SMOKE_NORMAL, fp.getX() + 0.5, fp.getY() + 1.1, fp.getZ() + 0.5, 25, 0.3, 0.2, 0.3, 0.03);
                ws.spawnParticle(EnumParticleTypes.CRIT_MAGIC, fp.getX() + 0.5, fp.getY() + 0.9, fp.getZ() + 0.5, 12, 0.2, 0.1, 0.2, 0.2);
            }
        }
        located(hit, "SURGE / ARC REFLECTION " + kv() + " kV");
        return "§aFLASHOVER at " + kv() + " kV - arc reflection " + hit[1] + " m. Listen for the bang along the route";
    }

    String inject(EntityPlayer p) {
        if (!P7Config.allowInject) return "§7Fault injection is switched off in the config";
        if (!training()) return "§eTurn the TRAINING key first";
        if (lead == Long.MIN_VALUE) return "§eConnect the test leads first";
        if (Permits.liveNow(world, BlockPos.fromLong(lead))) return "§cOnly into a DEAD feeder";
        refresh();
        if (path.isEmpty()) return "§eNo cable on the leads";
        GridData d = GridData.get(world);
        long[] e = path.get(world.rand.nextInt(path.size()));
        GridData.Node n = d.nodes().get(e[0]);
        boolean earth = world.rand.nextBoolean();
        if (earth) { n.insul = 0.2f; n.efault = 1; } else n.insul = 0.3f + world.rand.nextFloat() * 0.15f;
        injected.add(e[0]);
        d.touch();
        event("TRAINING FAULT injected (" + (earth ? "earth, low-R" : "high-resistance") + ") by " + who(p));
        found = "";
        return "§dTraining fault injected somewhere on the " + Math.round(length) + " m run - find it";
    }

    String clearInjected(EntityPlayer p) {
        GridData d = GridData.get(world);
        int n = 0;
        for (long l : injected) { GridData.Node nd = d.nodes().get(l); if (nd != null) { Insulation.renew(nd); n++; } }
        injected.clear();
        if (n > 0) { d.touch(); event("TRAINING FAULTS CLEARED (" + n + ") by " + who(p)); }
        found = "";
        return n == 0 ? "§7No training faults to clear" : "§aCleared " + n + " training fault(s)";
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("lead")) return null;
        GridData.Node n = GridData.get(world).node(pick);
        if (n == null) return "§cNot a grid block";
        if (n.kind != GridKind.CABLE && n.kind != GridKind.BREAKER && n.kind != GridKind.ISOLATOR) return "§cClip the leads on a cable end (a cable block, or the breaker / disconnector at its end)";
        lead = pick.toLong(); found = ""; reading = "";
        refresh();
        event("TEST LEADS on " + n.kind.label + " at " + pick.getX() + " " + pick.getY() + " " + pick.getZ() + " (" + Math.round(length) + " m of cable)");
        return "§aLeads connected: " + Math.round(length) + " m of cable on the run";
    }

    @Override
    protected void serverTick() {
        if (age % 10 != 2) return;
        if (lead != Long.MIN_VALUE && age % 100 == 2) refresh();                  // the run as it is now (cables added / removed / burnt)
        boolean on = live();
        boolean charging = on && mode() == 3 && hvKey() && ctl.get("m_estop") == 0 && lead != Long.MIN_VALUE && charge < 100;
        if (charging) charge = Math.min(100, charge + 10);
        if (!(on && hvKey() && ctl.get("m_estop") == 0)) charge = 0;
        hvOn = on && mode() == 3 && hvKey() && charge > 0;
        if (age % 20 == 2) { mainsTick(charging ? 3000 : on ? 150 : 0); postLoad(charging ? 3000 : 0); }
        GridData d = GridData.get(world);
        boolean liveCable = lead != Long.MIN_VALUE && Permits.liveNow(world, BlockPos.fromLong(lead));
        standing("hv", hvOn, AlarmManager.Cat.FAULT, AlarmManager.Sev.MINOR, "SURGE TEST IN PROGRESS from " + at() + " - keep clear of the cable route");
        put("pwr", powered()); put("sup", on); put("dead", on && lead != Long.MIN_VALUE && !liveCable); put("livew", on && liveCable);
        put("hv", hvOn); put("chg", charging); put("rdy", on && charge >= 100); put("flt", on && !found.isEmpty()); put("train", on && training());
        put("galv", on && mode() == 2 ? (int) Math.round(50 + 50 * galv(d)) : 50);
        put("kvg", on && hvOn ? kv() * charge / 100 : 0);
        GridData.Node w = null;
        for (long[] e : path) { GridData.Node n = d.nodes().get(e[0]); if (n != null && (w == null || n.insul < w.insul)) w = n; }
        put("mohm", on && w != null ? (int) Math.round(Math.max(0, Math.min(100, w.efault != 0 ? 0 : w.insul * 100))) : 0);
        text("len", on ? String.valueOf(Math.round(length)) : "");
        text("dist", on ? String.format(Locale.ROOT, "%.1f", mode() == 2 ? 2 * length * bridge / 1000.0 : cursor) : "");
        text("res", on ? (mode() == 2 ? Math.round(bridge) + " PM" : MODE[mode()]) : "");
        text("line", on ? (!found.isEmpty() ? "FOUND " + found : reading.isEmpty() ? (lead == Long.MIN_VALUE ? "NO LEADS" : "READY " + MODE[mode()]) : reading) : "");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "lead": return lead == Long.MIN_VALUE ? "§7Test lead clamp: Signal-Wrench a cable block (or its breaker), then click here" : "§7Leads on " + BlockPos.fromLong(lead).getX() + " " + BlockPos.fromLong(lead).getY() + " " + BlockPos.fromLong(lead).getZ() + " - " + Math.round(length) + " m";
            case "run": return run(p);
            case "cur_l": case "cur_r": case "cur_L": case "cur_R": {
                double step = range() / 200.0 * (Character.isUpperCase(id.charAt(4)) ? 10 : 1);
                cursor = Math.max(0, Math.min(range(), cursor + (id.toLowerCase(Locale.ROOT).endsWith("r") ? step : -step)));
                String hit = mode() == 1 ? checkCursor() : null;
                return hit != null ? hit : String.format(Locale.ROOT, "§7Cursor %.1f m", cursor);
            }
            case "bal_u": case "bal_d": case "bal_U": case "bal_D": {
                if (mode() != 2) return "§eTurn the mode selector to BRIDGE";
                bridge = Math.max(0, Math.min(1000, bridge + (id.endsWith("u") ? 1 : id.endsWith("d") ? -1 : id.endsWith("U") ? 20 : -20)));
                GridData d = GridData.get(world);
                double g = galv(d);
                long[] f = firstFault(d, "E");
                if (f != null && Math.abs(g) < 0.02 && live()) { located(f, "MURRAY LOOP"); return String.format(Locale.ROOT, "§aBALANCED at %.0f ‰: %.1f m", bridge, 2 * length * bridge / 1000.0); }
                return String.format(Locale.ROOT, "§7Ratio %.0f ‰ - galvanometer %s", bridge, f == null ? "dead (no low-resistance fault)" : g > 0 ? "right" : "left");
            }
            case "thump": return fire(p);
            case "inject": return inject(p);
            case "clear": return clearInjected(p);
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Cable Fault Location Bench " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : "§a" + MODE[mode()], page, "TDR TRACE", "RUN + BRIDGE", "LOG");
        GridData d = GridData.get(world);
        switch (page) {
            case 1 -> {
                s.line(lead == Long.MIN_VALUE ? "§eNo test leads connected" : String.format(Locale.ROOT, "§7Leads at §f%s§7, run §f%.0f m§7 of cable, %d blocks", BlockPos.fromLong(lead).toString().replace("BlockPos", ""), length, path.size()));
                if (!path.isEmpty()) {
                    GridData.Node n0 = d.nodes().get(path.get(0)[0]);
                    Elec.Spec sp = n0 == null ? null : n0.cable();
                    if (sp != null) s.line(String.format(Locale.ROOT, "§7Cable: §f%s %.0f mm² %s§7, loop resistance §f%.3f Ω", sp.mat.label, sp.mm2, sp.ins.label, 2 * length * sp.mat.rho20 / Math.max(1, sp.mm2)));
                }
                s.line("§7Murray loop ratio: §f" + Math.round(bridge) + " ‰ §7-> §f" + String.format(Locale.ROOT, "%.1f m", 2 * length * bridge / 1000.0));
                s.bar("GALVANOMETER", 0.5 + galv(d) / 2, 1, Math.abs(galv(d)) < 0.02 ? 0x30A050 : 0xC09020, Math.abs(galv(d)) < 0.02 ? "BALANCED" : galv(d) > 0 ? "<<< turn down" : "turn up >>>");
                s.line("§7Surge: §f" + kv() + " kV §7charge §f" + charge + " % §7shots §f" + shots + (hvKey() ? " §cHV ENABLED" : " §7HV off"));
                s.line("§7Last: §f" + (reading.isEmpty() ? "-" : reading) + (found.isEmpty() ? "" : "  §aFOUND " + found));
                if (training()) s.line("§dTRAINING: " + injected.size() + " injected fault(s) on this bench");
                s.button("run", "TEST / PULSE", Scr.BLUE).button("bal_D", "BRIDGE -20", Scr.GREY).button("bal_d", "BRIDGE -1", Scr.GREY).button("bal_u", "BRIDGE +1", Scr.GREY);
                s.button("bal_U", "BRIDGE +20", Scr.GREY).button("thump", "FIRE SURGE", Scr.RED).button("inject", "INJECT FAULT", 0x8040A0).button("clear", "CLEAR TRAINING", Scr.GREEN);
            }
            case 2 -> logPage(s);
            default -> {
                double[] t = trace(d);
                double seg = range() / (double) SEG;
                for (int i = 0; i < SEG && i < 14; i++) {
                    boolean cur = cursor >= i * seg && cursor < (i + 1) * seg;
                    s.bar(String.format(Locale.ROOT, "%s%4.0f-%4.0f m", cur ? "> " : "  ", i * seg, (i + 1) * seg), t[i], 1, t[i] < 0.3 ? 0xC03020 : t[i] > 0.7 ? 0x3080D0 : 0x30A050,
                            t[i] < 0.3 ? "DIP (short / earth)" : t[i] > 0.7 ? "PEAK (open / end)" : "");
                }
                s.line(String.format(Locale.ROOT, "§7Range §f%d m§7 (first 14 of %d divisions), VF §f%.2f§7, cursor §f%.1f m", range(), SEG, vfSet(), cursor));
                s.button("cur_L", "<< 10", Scr.GREY).button("cur_l", "< 1", Scr.GREY).button("cur_r", "1 >", Scr.GREY).button("cur_R", "10 >>", Scr.GREY);
                s.button("run", "PULSE", Scr.BLUE);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        t.setLong("lead", lead); t.setString("reading", reading); t.setString("found", found); t.setDouble("cursor", cursor); t.setDouble("bridge", bridge); t.setInteger("shots", shots);
        net.minecraft.nbt.NBTTagList inj = new net.minecraft.nbt.NBTTagList();
        for (long l : injected) inj.appendTag(new net.minecraft.nbt.NBTTagLong(l));
        t.setTag("inj", inj);
    }
    @Override protected void restore(NBTTagCompound t) {
        lead = t.hasKey("lead") ? t.getLong("lead") : Long.MIN_VALUE; reading = t.getString("reading"); found = t.getString("found"); cursor = t.getDouble("cursor");
        bridge = t.hasKey("bridge") ? t.getDouble("bridge") : 500; shots = t.getInteger("shots");
        injected.clear();
        net.minecraft.nbt.NBTTagList inj = t.getTagList("inj", 4);
        for (int i = 0; i < inj.tagCount(); i++) if (inj.get(i) instanceof net.minecraft.nbt.NBTTagLong l) injected.add(l.getLong());
    }
}
