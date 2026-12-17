package com.dogpound.railmap.wheel9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Bogie Frame Shop (batch 9 #5, first half): steel plate becomes a measured H-frame.
 * <ol>
 *   <li>WELDING JIG - LOAD 8 plates (side-beam flanges + webs, cross beams, spring-seat and brake brackets), CLAMP, TACK.</li>
 *   <li>TWO WELDING ROBOTS weld 12 seams (R1 the left side beam, R2 the right). Heat input Q = η·U·I/v (MAG, η 0.8) must sit
 *   in 0.8-1.8 kJ/mm, the arc voltage must match the current (U ≈ 14 + 0.05·I), THROUGH-ARC SEAM TRACKING follows the
 *   joint (off = the fit-up offset goes straight into the weld: > 1.5 mm = lack of fusion), INTERPASS WAIT holds a robot
 *   until its side is under 250 °C, the fume extractor and the closed cell door are interlocks. BALANCED sequencing
 *   halves the distortion. Defective seams are GOUGEd and re-welded by hand.</li>
 *   <li>STRESS-RELIEF FURNACE - setpoint, soak and ramp rate: the frame thermocouple lags the furnace; the
 *   Hollomon-Jaffe parameter P = T(20 + log t)/1000 must reach 17.2; over 630 °C the frame sags, ramping faster than
 *   150 °C/h twists it.</li>
 *   <li>CMM - probes 24 points: wheelbase ±0.5, diagonals ≤ 1.0, axle-guide parallelism ≤ 0.3, spring-seat twist ≤ 1.0,
 *   side-beam camber ≤ 1.5 mm. FLAME STRAIGHTEN takes out half the twist and camber - but heat after stress relief puts
 *   the stresses back, so it goes through the furnace again.</li>
 *   <li>RELEASE - a Bogie Frame item with its CMM record (the assembly line reads its twist).</li>
 * </ol>
 * 12 V control + 480 V 3φ (the robots' welding sets, the furnace elements).
 */
public class TileBogieFrame extends W9Tile {
    static final int SEAMS = 12, PLATES = 8;
    static final double[] SEAM_L = {2200, 2200, 2200, 2200, 600, 600, 600, 600, 300, 300, 300, 300};
    static final String[] SEAM_N = {"SB-L TOP", "SB-R TOP", "SB-L BOT", "SB-R BOT", "XB-1 L", "XB-1 R", "XB-2 L", "XB-2 R", "SPR L1", "SPR R1", "SPR L2", "SPR R2"};
    static final int[] AMPS = {220, 260, 300, 340};
    static final int[] VOLTS = {24, 27, 30, 33};
    static final int[] WSPD = {4, 6, 8, 10};
    static final int[] SP = {550, 580, 600, 620, 650};
    static final int[] SOAK = {1, 2, 3, 4};
    static final int[] RAMP = {50, 100, 150, 200};
    static final double QMIN = 0.8, QMAX = 1.8, IP_MAX = 250, P_MIN = 17.2;
    static final String[] FEAT = {"WHEELBASE", "DIAGONALS", "PARALLEL", "TWIST", "CAMBER"};
    static final double[] TOL = {0.5, 1.0, 0.3, 1.0, 1.5};
    static final int CMM_PTS = 24;

    // ---- saved: the job ------------------------------------------------------------------------------------------------------
    int phase;                    // 0 empty, 1 loaded, 2 clamped, 3 tacked (welding), 4 welded
    final int[] seam = new int[SEAMS];               // 0 not welded, 1 welding, 2 OK, 3 defect
    final double[] offset = new double[SEAMS];
    final String[] seamWhy = new String[SEAMS];
    final double[] ipT = {20, 20};                    // interpass temperature of each side beam
    final double[] robT = {0, 0};                     // seconds into the seam each robot is welding
    final int[] robSeam = {-1, -1};
    double distortion, wireUsed, lastQ;
    boolean srDone, cmmDone, robotsRun;
    int straightens, repairSeam = -1;
    double repairT;
    // furnace
    int fStage;                   // 0 off, 1 heat (free to 300), 2 ramp, 3 soak, 4 cool, 5 done
    double fPV = 20, fTC = 20, fSoakH, fP, srRelief;
    boolean fSag, fFast;
    // CMM
    double cmmT;
    final double[] meas = new double[5];
    double twist, camber, wbErr, diag, par;
    int made, scrapped;
    final List<String> results = new ArrayList<>();
    // ---- live ------------------------------------------------------------------------------------------------------------
    final Trend tPV = new Trend(240), tTC = new Trend(240), tIp = new Trend(240);

    public TileBogieFrame() {
        super(new Supply(Elec.Level.AC480), new String[]{"Frame plates (steel plate)", "Welding wire (steel ingots)", "Measured bogie frames"}, new int[]{18, 9, 9}, new boolean[]{true, true});
        Arrays.fill(seamWhy, "");
        ctl.set("s_seq", 1); ctl.set("k_track", 1); ctl.set("s_amps", 1); ctl.set("s_volts", 1); ctl.set("s_wspd", 1); ctl.set("s_sp", 2); ctl.set("s_soak", 1); ctl.set("s_ramp", 1);
        ctl.set("k_fume", 1); ctl.set("s_cell", 1); ctl.set("k_ipwait", 1);
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? plate(s) : k == 1 && steel(s); }

    // ---- the maths --------------------------------------------------------------------------------------------------------
    /** heat input kJ/mm (MAG η 0.8) */
    static double heatInput(double amps, double volts, double mmPerS) { return 0.8 * amps * volts / (mmPerS * 1000); }
    /** the arc voltage this current wants (spray transfer) */
    static double rightVolts(double amps) { return 14 + 0.05 * amps; }
    /** Hollomon-Jaffe tempering parameter, T in °C, t in hours */
    static double hollomon(double tC, double hours) { return (tC + 273.15) * (20 + Math.log10(Math.max(0.01, hours))) / 1000; }
    /** what a seam comes out as: "" = OK, else the defect */
    static String seamDefect(double q, double amps, double volts, double offsetMm, double ip) {
        if (Math.abs(offsetMm) > 1.5) return fmt("off the joint %.1f mm - lack of fusion", offsetMm);
        if (q < QMIN) return fmt("Q %.2f kJ/mm - cold lap / lack of fusion", q);
        if (q > QMAX) return fmt("Q %.2f kJ/mm - undercut, burn-through", q);
        if (Math.abs(volts - rightVolts(amps)) > 3) return fmt("%.0f V at %.0f A - unstable arc, porosity", volts, amps);
        if (ip > IP_MAX) return fmt("interpass %.0f °C - hard HAZ", ip);
        return "";
    }

    int amps() { return AMPS[ix("s_amps", 4)]; }
    int volts() { return VOLTS[ix("s_volts", 4)]; }
    int wspd() { return WSPD[ix("s_wspd", 4)]; }
    double q() { return heatInput(amps(), volts(), wspd()); }
    boolean balancedSeq() { return ctl.get("s_seq") == 1; }
    boolean tracking() { return ctl.get("k_track") == 1; }
    boolean cellClosed() { return ctl.get("s_cell") == 1; }
    boolean fume() { return ctl.get("k_fume") == 1; }
    int defects() { int n = 0; for (int s : seam) if (s == 3) n++; return n; }
    int weldedOk() { int n = 0; for (int s : seam) if (s == 2) n++; return n; }
    boolean allWelded() { for (int s : seam) if (s != 2) return false; return true; }
    boolean cmmPass() { if (!cmmDone) return false; for (int i = 0; i < 5; i++) if (Math.abs(meas[i]) > TOL[i]) return false; return true; }
    boolean releasable() { return phase == 4 && allWelded() && srDone && cmmDone && cmmPass(); }
    boolean busy() { return robotsRun || repairT > 0 || fStage > 0 && fStage < 5 || cmmT > 0; }
    /** something powered is running (the furnace's controlled cool needs no power) */
    boolean active() { return robotsRun || repairT > 0 || fStage >= 1 && fStage <= 3 || cmmT > 0; }

    // ---- ticking ---------------------------------------------------------------------------------------------------------
    @Override protected double watts() {
        if (!live()) return 0;
        double w = 2500 + (fume() ? 5500 : 0);
        for (int r = 0; r < 2; r++) if (robSeam[r] >= 0) w += amps() * volts() / 0.85;
        if (fStage >= 1 && fStage <= 3) w += fPV < fsp() ? 90000 : 30000;
        if (cmmT > 0) w += 1500;
        return w;
    }

    double fsp() { return SP[ix("s_sp", 5)]; }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        if (active() && (!on || estop() || dcsEsd)) stopAll(!on ? "power lost" : estop() ? "EMERGENCY STOP" : "DCS factory ESD");
        double ws = W9Config.weldSpeedup;
        for (int r = 0; r < 2; r++) ipT[r] = 20 + (ipT[r] - 20) * Math.exp(-ws / 600.0);     // a side beam cools, τ 10 min
        if (robotsRun) robotStep(ws);
        if (repairT > 0 && (repairT -= ws) <= 0) {
            repairT = 0;
            seam[repairSeam] = 2; seamWhy[repairSeam] = "";
            distortion += SEAM_L[repairSeam] / 1000 * 0.35;
            event("REPAIRED seam " + SEAM_N[repairSeam] + " (gouged + re-welded by hand)");
            repairSeam = -1;
            if (allWelded()) phase = 4;
        }
        if (fStage > 0 && fStage < 5) furnaceStep(W9Config.furnaceSpeedup);
        if (cmmT > 0 && (cmmT -= ws / 10) <= 0) { cmmT = 0; finishCmm(); }
        tPV.add((float) fPV); tTC.add((float) fTC); tIp.add((float) Math.max(ipT[0], ipT[1]));
        if (ctl.get("k_eject") == 1 && on) eject();
        alarms(on);
        panel(on);
        if (on && (robSeam[0] >= 0 || robSeam[1] >= 0) && world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.welding", 0.7f, 1f);
        if (on && fStage >= 1 && fStage <= 3 && world.getTotalWorldTime() % 80 < 20) PackSounds.play(world, pos, "machine.furnace", 0.5f, 0.8f);
        if (on && cmmT > 0 && world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.servo", 0.4f, 1.2f);
    }

    /** the next seam a robot takes, by the chosen sequence: R1 = even (left beam) seams, R2 = odd (right beam) */
    int nextSeam(int r) {
        if (!balancedSeq()) {                                                    // sequential: R1 finishes the left beam, then R2 does the right
            if (r == 1) for (int i = 0; i < SEAMS; i += 2) if (seam[i] == 0 || seam[i] == 1) return -1;
        }
        for (int i = r; i < SEAMS; i += 2) if (seam[i] == 0) return i;
        return -1;
    }

    void robotStep(double ws) {
        if (!cellClosed() || !fume()) { robotsRun = false; for (int r = 0; r < 2; r++) if (robSeam[r] >= 0) { seam[robSeam[r]] = 0; robSeam[r] = -1; robT[r] = 0; } event(!cellClosed() ? "CELL DOOR OPENED - robots stopped" : "FUME EXTRACTION OFF - robots stopped"); return; }
        boolean any = false;
        for (int r = 0; r < 2; r++) {
            if (robSeam[r] < 0) {
                int n = nextSeam(r);
                if (n < 0) continue;
                if (ctl.get("k_ipwait") == 1 && ipT[r] > IP_MAX - 30) { any = true; continue; }       // interpass wait
                if (wireUsed >= 1 && take(1, Shape8Tile::steel, 1).isEmpty()) { robotsRun = false; event("OUT OF WELDING WIRE - load steel ingots"); return; }
                if (wireUsed >= 1) wireUsed -= 1;
                robSeam[r] = n; robT[r] = 0; seam[n] = 1;
            }
            any = true;
            int n = robSeam[r];
            robT[r] += ws;
            double tNeed = SEAM_L[n] / wspd();
            if (robT[r] >= tNeed) {
                double qq = q();
                lastQ = qq;
                double off = tracking() ? offset[n] * 0.15 : offset[n];
                String why = W9Config.weldDefects ? seamDefect(qq, amps(), volts(), off, ipT[r]) : "";
                seam[n] = why.isEmpty() ? 2 : 3; seamWhy[n] = why;
                ipT[r] += 55 * qq * SEAM_L[n] / 1000;
                distortion += qq * SEAM_L[n] / 1000 * 0.42 * (balancedSeq() ? 0.45 : 1.0) * (qq > 1.4 ? 1.4 : 1);
                wireUsed += 0.34;
                robSeam[r] = -1; robT[r] = 0;
                note(fmt("R%d seam %s: Q %.2f kJ/mm, offset %.1f mm%s", r + 1, SEAM_N[n], qq, off, why.isEmpty() ? " OK" : " DEFECT " + why));
                if (!why.isEmpty()) AlarmManager.get(world).raise(world, akey("seam"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "WELD DEFECT at " + wiredName() + ": " + SEAM_N[n] + " " + why, pos, false);
            }
        }
        if (!any) {
            robotsRun = false;
            if (allWelded()) { phase = 4; event(fmt("WELDING COMPLETE - 12 seams, distortion index %.1f", distortion)); }
            else event("ROBOTS DONE - " + defects() + " defective seams to GOUGE + RE-WELD");
            PackSounds.play(world, pos, "ui.robot", 0.8f, 1f);
        }
    }

    void furnaceStep(double fs) {
        double dtH = fs / 3600;                                               // furnace hours this second
        double sp = fsp(), ramp = RAMP[ix("s_ramp", 4)];
        switch (fStage) {
            case 1 -> { fPV = Math.min(300, fPV + 400 * dtH); if (fPV >= 300) fStage = 2; }
            case 2 -> { fPV = Math.min(sp, fPV + ramp * dtH); if (ramp > 150) fFast = true; if (fPV >= sp && fTC >= sp - 10) { fStage = 3; fSoakH = 0; event(fmt("SOAK at %.0f °C (frame TC %.0f °C)", fPV, fTC)); } }
            case 3 -> { fPV = sp; fSoakH += dtH; if (fTC > 630) fSag = true; if (fSoakH >= SOAK[ix("s_soak", 4)]) { fStage = 4; fP = hollomon(fTC, fSoakH); event(fmt("SOAK COMPLETE - %.1f h at %.0f °C, P = %.2f %s", fSoakH, fTC, fP, fP >= P_MIN ? "(relieved)" : "§c(too low)")); } }
            case 4 -> { fPV = Math.max(20, fPV - Math.min(ramp, 150) * dtH); if (fTC <= 300) { fStage = 5; finishSr(); } }
            default -> {}
        }
        fTC += (fPV - fTC) * Math.min(1, dtH / 0.3);                          // frame thermocouple lags, τ 0.3 h
    }

    void finishSr() {
        srRelief = Math.max(0, Math.min(1, (fP - 15.6) / 1.8)) * 0.9;
        boolean ok = fP >= P_MIN;
        if (fSag) distortion += 3.5;
        if (fFast) distortion += 1.5;
        srDone = ok;
        cmmDone = false;
        event(fmt("STRESS RELIEF %s - P %.2f, residual stress -%.0f %%%s%s", ok ? "OK" : "INSUFFICIENT (run it again hotter or longer)", fP, srRelief * 100, fSag ? ", FRAME SAGGED (over 630 °C)" : "", fFast ? ", ramp too fast" : ""));
        fSag = false; fFast = false;
        fPV = 20; fTC = 20;
        PackSounds.play(world, pos, "machine.door_open", 0.8f, 0.7f);
    }

    /** the frame's true geometry from its welding + furnace history */
    void geometry() {
        Random r = new Random(pos.toLong() * 31 + serialNo * 7919L + (long) (distortion * 1000) + straightens);
        double d = distortion;
        twist = d * 0.11 * (r.nextBoolean() ? 1 : -1) * (0.7 + r.nextDouble() * 0.6);
        camber = d * 0.08 * (0.7 + r.nextDouble() * 0.6);
        wbErr = d * 0.025 * r.nextGaussian();
        diag = d * 0.05 * Math.abs(r.nextGaussian());
        par = d * 0.012 * Math.abs(r.nextGaussian()) + 0.04;
    }

    void finishCmm() {
        Random r = world.rand;
        double[] v = {wbErr, diag, par, twist, camber};
        for (int i = 0; i < 5; i++) meas[i] = v[i] + r.nextGaussian() * 0.01;
        cmmDone = true;
        boolean ok = cmmPass();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 5; i++) b.append(FEAT[i]).append(' ').append(f2s(meas[i])).append(Math.abs(meas[i]) > TOL[i] ? "!" : "").append(i < 4 ? ", " : "");
        event("CMM " + (ok ? "PASS" : "OUT OF TOLERANCE") + ": " + b);
        PackSounds.play(world, pos, ok ? "ui.beep_ok" : "ui.beep_error", 0.8f, 1f);
    }

    int cmmPoints() { return cmmT > 0 ? (int) Math.round((1 - cmmT / CMM_PTS / 2.0) * CMM_PTS) : cmmDone ? CMM_PTS : 0; }

    @Override
    protected void stopAll(String why) {
        boolean any = active();
        robotsRun = false;
        for (int r = 0; r < 2; r++) if (robSeam[r] >= 0) { seam[robSeam[r]] = 3; seamWhy[robSeam[r]] = "arc stopped mid-seam (crater)"; robSeam[r] = -1; robT[r] = 0; }
        if (repairT > 0) { repairT = 0; repairSeam = -1; }
        if (fStage >= 1 && fStage <= 3) { fStage = 4; note("FURNACE: elements off, controlled cool"); }
        cmmT = 0;
        if (any) event("STOPPED: " + why);
    }

    void alarms(boolean on) {
        commonAlarms(on);
        alarm("ip", on && (ipT[0] > IP_MAX || ipT[1] > IP_MAX), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "INTERPASS TEMPERATURE over 250 °C at " + wiredName());
        alarm("fume", on && robotsRun && !fume(), AlarmManager.Cat.FIRE, AlarmManager.Sev.MINOR, "WELD FUME EXTRACTION OFF at " + wiredName());
        alarm("ftemp", on && fPV > 640, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "STRESS-RELIEF FURNACE OVER-TEMPERATURE at " + wiredName());
    }

    void panel(boolean on) {
        put("l_jig", on && phase >= 1); put("l_clamp", on && phase >= 2); put("l_tack", on && phase >= 3);
        put("l_r1", on && robSeam[0] >= 0); put("l_r2", on && robSeam[1] >= 0); put("l_track", on && tracking()); put("l_ip", on && (ipT[0] > IP_MAX - 30 || ipT[1] > IP_MAX - 30));
        put("l_fume", on && fume()); put("l_door", on && cellClosed()); put("l_furn", on && fStage >= 1 && fStage <= 2); put("l_soak", on && fStage == 3); put("l_cool", on && fStage == 4);
        put("l_cmm", on && cmmT > 0); put("l_pass", on && releasable()); put("l_fail", on && (defects() > 0 || cmmDone && !cmmPass())); put("l_sr", on && srDone);
        put("l_esd", powered() && (dcsEsd || estop())); put("l_full", on && outFree() == 0);
        for (int i = 0; i < SEAMS; i++) put("s" + i, on ? (seam[i] == 2 ? 2 : seam[i] == 3 ? 1 : seam[i] == 1 ? 3 : 0) : 0);
        int pts = cmmPoints();
        for (int i = 0; i < 5; i++) { boolean shown = cmmDone || pts >= (i + 1) * CMM_PTS / 5; put("m" + i, on && shown ? (Math.abs(cmmDone ? meas[i] : 0) > TOL[i] ? 1 : cmmDone ? 2 : 3) : 0); }
        put("g_ip", (int) Math.round(Math.min(100, Math.max(ipT[0], ipT[1]) / 3)));
        put("g_furn", (int) Math.round(Math.min(100, fPV / 7)));
        put("g_dist", (int) Math.round(Math.min(100, distortion * 5)));
        put("g_wire", (int) Math.round(Math.min(100, count(1, Shape8Tile::steel) * 100.0 / 64)));
        int act = robSeam[0] >= 0 ? robSeam[0] : robSeam[1];
        text("d_seam", act >= 0 ? fmt("SEAM %s", SEAM_N[act]) : fmt("SEAMS %d/12 OK", weldedOk()));
        text("d_arc", fmt("%dA %dV %dMM/S", amps(), volts(), wspd()));
        text("d_q", fmt("Q %.2f KJ/MM", q()));
        text("d_ip", fmt("IP L%.0f R%.0f C", ipT[0], ipT[1]));
        text("d_furn", fmt("FCE %.0f SP %d", fPV, (int) fsp()));
        text("d_soak", fStage == 3 ? fmt("SOAK %.1f/%dH", fSoakH, SOAK[ix("s_soak", 4)]) : fmt("TC %.0f C", fTC));
        text("d_lmp", fP > 0 ? fmt("P %.2f", fP) : fmt("P SET %.2f", hollomon(fsp(), SOAK[ix("s_soak", 4)])));
        text("d_cmm", cmmT > 0 ? fmt("CMM PT %d/%d", pts, CMM_PTS) : cmmDone ? fmt("TW %.2f CA %.2f", meas[3], meas[4]) : "CMM -");
        text("d_msg", msg());
    }

    String msg() {
        if (estop()) return "E-STOP";
        if (dcsEsd) return "DCS ESD";
        if (releasable()) return "RELEASE FRAME";
        switch (phase) {
            case 0: return "LOAD 8 PLATES";
            case 1: return "CLAMP THE JIG";
            case 2: return "TACK WELD";
            case 3: return robotsRun ? "ROBOTS WELDING" : defects() > 0 ? "GOUGE + REWELD " + defects() : "START ROBOTS";
            default:
                if (repairT > 0) return "REPAIRING";
                if (fStage > 0 && fStage < 5) return new String[]{"", "FCE HEATING", "FCE RAMP", "FCE SOAK", "FCE COOLING"}[fStage];
                if (!srDone) return "STRESS RELIEVE";
                if (cmmT > 0) return "CMM MEASURING";
                if (!cmmDone) return "CMM MEASURE";
                return straightens >= 3 ? "SCRAP FRAME" : "STRAIGHTEN";
        }
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zplate": return openStore(p, 0);
            case "zwire": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if ((estop() || dcsEsd) && !Arrays.asList("reset", "fabort").contains(id)) return estop() ? "§cE-STOP is in" : "§cDCS factory ESD active";
        switch (id) {
            case "load": {
                if (phase != 0) return "§7The jig is loaded";
                if (take(0, Shape8Tile::plate, PLATES).isEmpty()) return "§cThe jig takes " + PLATES + " steel plates (" + count(0, Shape8Tile::plate) + " in the rack)";
                newJob();
                phase = 1;
                Random r = world.rand;
                for (int i = 0; i < SEAMS; i++) offset[i] = r.nextGaussian() * 1.2;
                event("PLATES LOADED into the welding jig (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.clunk", 0.8f, 0.8f);
                return "§aEight plates craned into the jig";
            }
            case "clamp": if (phase != 1) return phase == 0 ? "§cLoad the plates first" : "§7Clamped"; phase = 2; PackSounds.play(world, pos, "grid.relay_clunk", 0.8f, 0.7f); return "§aHydraulic clamps closed - 6 clamps on";
            case "tack": {
                if (phase != 2) return phase < 2 ? "§cClamp first" : "§7Tacked";
                phase = 3;
                for (int i = 0; i < SEAMS; i++) offset[i] *= 0.85;                    // a good tack pulls the joint in a little
                PackSounds.play(world, pos, "machine.welding", 0.8f, 1.2f);
                return "§aTack welds placed - ready for the robots";
            }
            case "weld": {
                if (phase != 3) return phase < 3 ? "§cLoad, clamp and tack first" : "§7Welding is complete";
                if (robotsRun) return "§7Robots running";
                if (!cellClosed()) return "§cClose the cell door (light curtain)";
                if (!fume()) return "§cFume extraction must be ON";
                if (nextSeam(0) < 0 && nextSeam(1) < 0) return defects() > 0 ? "§cOnly defective seams left - GOUGE + RE-WELD them" : "§7Nothing to weld";
                robotsRun = true;
                event(fmt("ROBOTS START: %dA %dV %d mm/s, Q %.2f kJ/mm, %s sequence, tracking %s (%s)", amps(), volts(), wspd(), q(), balancedSeq() ? "balanced" : "sequential", tracking() ? "ON" : "OFF", who(p)));
                return fmt("§aRobots welding - Q %.2f kJ/mm %s", q(), q() < QMIN || q() > QMAX ? "§c(outside 0.8-1.8!)" : "");
            }
            case "whold": if (!robotsRun) return "§7Robots idle"; robotsRun = false; for (int r = 0; r < 2; r++) if (robSeam[r] >= 0) { seam[robSeam[r]] = 0; robSeam[r] = -1; robT[r] = 0; } return "§eRobots held at the end of the pass - the interrupted seams restart";
            case "repair": {
                if (repairT > 0) return "§7Repair in progress";
                int n = -1; for (int i = 0; i < SEAMS; i++) if (seam[i] == 3) { n = i; break; }
                if (n < 0) return "§7No defective seam";
                if (robotsRun) return "§cHold the robots first";
                if (take(1, Shape8Tile::steel, 1).isEmpty()) return "§cNo welding wire (steel ingot)";
                repairSeam = n; repairT = SEAM_L[n] / 3 + 120;
                AlarmManager.get(world).clear(akey("seam"));
                return "§aArc-air gouging " + SEAM_N[n] + " and re-welding by hand";
            }
            case "furn": {
                if (phase != 4) return "§cWeld (and repair) every seam first";
                if (fStage > 0 && fStage < 5) return "§7Furnace running";
                if (srDone) return "§7Already stress relieved";
                fStage = 1; fPV = 20; fTC = 20; fP = 0; fSoakH = 0; fSag = false; fFast = false;
                event(fmt("FURNACE PROGRAM: %d °C, soak %d h, ramp %d °C/h - P will be %.2f (need %.1f) (%s)", (int) fsp(), SOAK[ix("s_soak", 4)], RAMP[ix("s_ramp", 4)], hollomon(fsp(), SOAK[ix("s_soak", 4)]), P_MIN, who(p)));
                PackSounds.play(world, pos, "machine.door_close", 0.8f, 0.7f);
                return "§aFrame in on the car - furnace program started";
            }
            case "fabort": if (fStage == 0 || fStage == 5) return "§7Furnace idle"; fStage = 4; return "§eFurnace program aborted - controlled cool";
            case "cmm": {
                if (phase != 4) return "§cWeld the frame first";
                if (fStage > 0 && fStage < 5) return "§cThe frame is in the furnace";
                if (cmmT > 0) return "§7Measuring";
                geometry();
                cmmT = CMM_PTS * 2; cmmDone = false;
                return "§aCMM probing " + CMM_PTS + " points";
            }
            case "straighten": {
                if (!cmmDone || cmmPass()) return cmmDone ? "§7The frame is in tolerance" : "§cMeasure it first";
                if (straightens >= 3) return "§cThree heats already - the steel is done (SCRAP)";
                straightens++;
                distortion *= 0.5;
                cmmDone = false;
                if (srDone) { srDone = false; fStage = 0; note("Flame heat after stress relief - it must go through the furnace again"); }
                event("FLAME STRAIGHTENED (" + straightens + "/3) by " + who(p));
                return "§aFlame straightened - " + (srDone ? "" : "stress relieve again, then ") + "re-measure";
            }
            case "release": {
                if (!releasable()) return "§cNot ready: " + msg().toLowerCase(Locale.ROOT);
                String serial = nextSerial("FS");
                NBTTagCompound r = new NBTTagCompound();
                r.setString("serial", serial); r.setBoolean("pass", true); r.setString("why", "");
                r.setFloat("twist", (float) meas[3]); r.setFloat("camber", (float) meas[4]); r.setFloat("wb", (float) meas[0]); r.setFloat("diag", (float) meas[1]); r.setFloat("par", (float) meas[2]);
                r.setFloat("q", (float) lastQ); r.setFloat("P", (float) fP); r.setInteger("straightens", straightens);
                r.setString("line", fmt("WB %+.2f · diag %.2f · par %.2f · twist %+.2f · camber %.2f mm · P %.2f · Q %.2f", meas[0], meas[1], meas[2], meas[3], meas[4], fP, lastQ));
                r.setString("at", stamp());
                ItemStack s = ItemWheel9.make(ItemWheel9.Prod.BOGIE_FRAME);
                if (s.isEmpty()) return "§cNo frame item registered";
                s.setTagCompound(new NBTTagCompound()); s.getTagCompound().setTag("w9", r);
                if (!give(s)) return "§cThe frame rack is full";
                made++;
                results.add(0, "§a" + serial + " §7" + r.getString("line")); trim();
                event("FRAME RELEASED " + serial);
                PackSounds.play(world, pos, "ui.stamp", 1f, 1f);
                newJob();
                return "§aFrame " + serial + " released to the assembly line";
            }
            case "scrapjob": {
                if (busy()) return "§cStop the robots / furnace / CMM first";
                if (phase == 0) return "§7No frame";
                if (!give(scrapOut(PLATES))) return "§cThe rack is full";
                scrapped++;
                results.add(0, "§cSCRAPPED frame: " + msg().toLowerCase(Locale.ROOT)); trim();
                event("FRAME SCRAPPED by " + who(p));
                newJob();
                return "§eFrame cut up - " + PLATES + " Steel Scrap";
            }
            case "reset": for (String k : new String[]{"seam"}) AlarmManager.get(world).clear(akey(k)); return "§7Reset";
            default: return null;
        }
    }

    void trim() { while (results.size() > 14) results.remove(results.size() - 1); }

    void newJob() {
        phase = 0; Arrays.fill(seam, 0); Arrays.fill(offset, 0); Arrays.fill(seamWhy, ""); robSeam[0] = robSeam[1] = -1; robT[0] = robT[1] = 0;
        distortion = 0; srDone = false; cmmDone = false; robotsRun = false; straightens = 0; repairSeam = -1; repairT = 0; fStage = 0; fP = 0; cmmT = 0; Arrays.fill(meas, 0);
    }

    // ---- screens ---------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Bogie Frame Shop " + tag(), "§f" + msg() + fmt(" §7· frames %d · scrap %d", made, scrapped), page, "MIMIC", "ROBOTS", "SEAMS", "FURNACE", "CMM", "FRAMES", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                s.pen("INTERPASS °C", 0xFF8040, 0, 400, IP_MAX, tIp.get()).span("last 4 min · dashed = 250 °C interpass limit");
                s.line(fmt("§7Arc §f%d A %d V %d mm/s §7→ Q §f%.2f kJ/mm %s §7· voltage for %d A ≈ §f%.0f V %s", amps(), volts(), wspd(), q(), q() < QMIN || q() > QMAX ? "§c(window 0.8-1.8)" : "§a(in window)", amps(), rightVolts(amps()), Math.abs(volts() - rightVolts(amps())) > 3 ? "§c(mismatch)" : "§a(OK)"));
                for (int r = 0; r < 2; r++) s.line(fmt("§7R%d (%s beam): %s §7· interpass §f%.0f °C", r + 1, r == 0 ? "left" : "right", robSeam[r] >= 0 ? fmt("§awelding %s %.0f / %.0f mm", SEAM_N[robSeam[r]], robT[r] * wspd(), SEAM_L[robSeam[r]]) : "§8idle", ipT[r]));
                s.line(fmt("§7Sequence §f%s §7· seam tracking %s §7· interpass wait %s §7· fume %s §7· cell %s", balancedSeq() ? "BALANCED" : "SEQUENTIAL", tracking() ? "§aON" : "§cOFF", ctl.get("k_ipwait") == 1 ? "§aON" : "§eOFF", fume() ? "§aON" : "§cOFF", cellClosed() ? "§aCLOSED" : "§cOPEN"));
                s.bar("DISTORT", distortion, 20, distortion > 10 ? R : distortion > 6 ? A : G, f1s(distortion));
                s.button("s_amps", AMPS[ix("s_amps", 4)] + " A", Pg.BLUE).button("s_volts", VOLTS[ix("s_volts", 4)] + " V", Pg.BLUE).button("s_wspd", WSPD[ix("s_wspd", 4)] + " MM/S", Pg.BLUE).button("s_seq", balancedSeq() ? "BALANCED" : "SEQUENTIAL", Pg.PURPLE)
                        .button("k_track", "TRACKING", tracking() ? Pg.GREEN : Pg.GREY).button("k_ipwait", "IP WAIT", ctl.get("k_ipwait") == 1 ? Pg.GREEN : Pg.GREY).button("k_fume", "FUME", fume() ? Pg.GREEN : Pg.GREY).button("s_cell", cellClosed() ? "CELL CLOSED" : "CELL OPEN", Pg.PURPLE)
                        .button("weld", "ROBOTS START", Pg.GREEN).button("whold", "HOLD", Pg.AMBER);
            }
            case 2 -> {
                for (int i = 0; i < SEAMS; i++) s.line(fmt("%s%-9s §7%4.0f mm §8%s", seam[i] == 2 ? "§a" : seam[i] == 3 ? "§c" : seam[i] == 1 ? "§e" : "§7", SEAM_N[i], SEAM_L[i], seam[i] == 3 ? seamWhy[i] : seam[i] == 2 ? "OK" : seam[i] == 1 ? "welding" : (tracking() ? "" : fmt("fit-up offset %.1f mm", offset[i]))));
                s.button("load", "LOAD PLATES", Pg.GREY).button("clamp", "CLAMP", Pg.BLUE).button("tack", "TACK", Pg.BLUE).button("weld", "ROBOTS START", Pg.GREEN).button("repair", "GOUGE + REWELD", Pg.AMBER).button("reset", "RESET", Pg.GREY);
            }
            case 3 -> {
                s.pen("FURNACE °C", 0xFF6040, 0, 700, fsp(), tPV.get()).pen("FRAME TC °C", 0xFFD060, 0, 700, Double.NaN, tTC.get()).span("last 4 min (" + f0(W9Config.furnaceSpeedup) + "x) · dashed = setpoint");
                s.line(fmt("§7Program §f%d °C §7soak §f%d h §7ramp §f%d °C/h §7→ P §f%.2f §7(need ≥ %.1f) %s", (int) fsp(), SOAK[ix("s_soak", 4)], RAMP[ix("s_ramp", 4)], hollomon(fsp(), SOAK[ix("s_soak", 4)]), P_MIN, hollomon(fsp(), SOAK[ix("s_soak", 4)]) >= P_MIN ? "§aOK" : "§cLOW"));
                s.line(fmt("§7Stage §f%s §7· PV §f%.0f §7· frame TC §f%.0f °C §7· soaked §f%.1f h §7· %s", new String[]{"OFF", "HEAT TO 300", "RAMP", "SOAK", "COOL", "DONE"}[fStage], fPV, fTC, fSoakH, srDone ? fmt("§arelieved (P %.2f, -%.0f %%)", fP, srRelief * 100) : "§7not relieved"));
                if (fsp() > 630) s.line("§cSetpoint over 630 °C: the frame will sag");
                if (RAMP[ix("s_ramp", 4)] > 150) s.line("§cRamp over 150 °C/h: thick-thin gradients will twist the frame");
                s.button("s_sp", (int) fsp() + " °C", Pg.BLUE).button("s_soak", SOAK[ix("s_soak", 4)] + " H SOAK", Pg.BLUE).button("s_ramp", RAMP[ix("s_ramp", 4)] + " °C/H", Pg.BLUE).button("furn", "START PROGRAM", Pg.GREEN).button("fabort", "ABORT", Pg.RED);
            }
            case 4 -> {
                int pts = cmmPoints();
                s.line(fmt("§7CMM §f%s §7· %d / %d points · straightened %d / 3", cmmT > 0 ? "measuring" : cmmDone ? (cmmPass() ? "§aPASS" : "§cOUT") : "idle", pts, CMM_PTS, straightens));
                for (int i = 0; i < 5; i++) {
                    boolean shown = cmmDone;
                    s.line(fmt("§7%-10s §f%s §7(tol ±%.1f mm) %s", FEAT[i], shown ? fmt("%+.3f mm", meas[i]) : "-", TOL[i], shown ? (Math.abs(meas[i]) > TOL[i] ? "§cOUT" : "§aOK") : ""));
                    s.bar(FEAT[i], shown ? Math.abs(meas[i]) : 0, TOL[i] * 2, shown && Math.abs(meas[i]) > TOL[i] ? R : G, shown ? f2s(meas[i]) : "-");
                }
                s.button("cmm", "MEASURE", Pg.CYAN).button("straighten", "FLAME STRAIGHTEN", Pg.AMBER);
            }
            case 5 -> {
                s.line(fmt("§7Frames released §a%d §7· scrapped §c%d §7· rack %d free · plates §f%d §7· wire §f%d", made, scrapped, outFree(), count(0, Shape8Tile::plate), count(1, Shape8Tile::steel)));
                for (String r : results) s.line(r);
                if (results.isEmpty()) s.line("§8(no frames yet)");
                s.button("release", "RELEASE FRAME", releasable() ? Pg.GREEN : Pg.GREY).button("scrapjob", "SCRAP FRAME", Pg.RED).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("zout", "RACK", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 6 -> logLines(s);
            default -> {
                s.box(4, 6, 20, 16, phase >= 3 ? 0x2A8A50 : phase >= 1 ? 0xC08010 : 0x405870, "JIG/" + new String[]{"EMPTY", "LOADED", "CLAMPED", "TACKED", "WELDED"}[phase], "clamp");
                s.box(28, 4, 12, 9, robSeam[0] >= 0 ? 0xE0A020 : 0x405870, "R1/" + (robSeam[0] >= 0 ? SEAM_N[robSeam[0]] : "idle"), "weld");
                s.box(28, 15, 12, 9, robSeam[1] >= 0 ? 0xE0A020 : 0x405870, "R2/" + (robSeam[1] >= 0 ? SEAM_N[robSeam[1]] : "idle"), "weld");
                s.box(46, 6, 20, 16, fStage >= 1 && fStage <= 3 ? 0xC04010 : srDone ? 0x2A8A50 : 0x405870, "FURNACE/" + f0(fPV) + " °C", "furn");
                s.box(72, 6, 20, 16, cmmT > 0 ? 0xC08010 : cmmDone ? (cmmPass() ? 0x2A8A50 : 0xC03020) : 0x405870, "CMM/" + (cmmDone ? (cmmPass() ? "PASS" : "OUT") : cmmPoints() + " pts"), "cmm");
                s.pipe(24, 14, 28, 9, 0xE0A020, robSeam[0] >= 0); s.pipe(24, 14, 28, 20, 0xE0A020, robSeam[1] >= 0); s.pipe(40, 14, 46, 14, 0x808890, fStage > 0 && fStage < 5); s.pipe(66, 14, 72, 14, 0x808890, cmmT > 0);
                s.box(4, 34, 14, 8, 0x5A5A5A, "PLATES/" + count(0, Shape8Tile::plate), "zplate"); s.box(22, 34, 14, 8, 0x5A5A5A, "WIRE/" + count(1, Shape8Tile::steel), "zwire");
                s.box(78, 34, 18, 8, outFree() == 0 ? 0xC03020 : 0x2A70D0, "FRAMES/" + made, "zout");
                s.line(fmt("§7Next: §f%s §7· seams %d OK / %d defect · distortion %.1f", msg(), weldedOk(), defects(), distortion));
                s.bar("Q kJ/mm", q(), 2.5, q() < QMIN || q() > QMAX ? R : G, f2s(q()));
                s.bar("INTERPASS", Math.max(ipT[0], ipT[1]), 400, Math.max(ipT[0], ipT[1]) > IP_MAX ? R : G, f0(Math.max(ipT[0], ipT[1])) + " °C");
                s.button("load", "LOAD", Pg.GREY).button("clamp", "CLAMP", Pg.BLUE).button("tack", "TACK", Pg.BLUE).button("weld", "WELD", Pg.GREEN).button("furn", "FURNACE", Pg.AMBER).button("cmm", "CMM", Pg.CYAN).button("release", "RELEASE", releasable() ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Bogie frame shop " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return fmt("%s · frames %d scrap %d", msg(), made, scrapped);
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || dcsEsd || defects() > 0 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("step", msg()); m.put("made", made); m.put("scrap", scrapped); m.put("furnace", fPV); m.put("supply", mains.what); }

    // ---- NBT ---------------------------------------------------------------------------------------------------------------
    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t); storeSerial(t);
        t.setIntArray("seam", seam.clone());
        t.setIntArray("n", new int[]{phase, straightens, repairSeam, fStage, made, scrapped, robSeam[0], robSeam[1]});
        t.setIntArray("b", new int[]{srDone ? 1 : 0, cmmDone ? 1 : 0, robotsRun ? 1 : 0, fSag ? 1 : 0, fFast ? 1 : 0});
        double[] d = {ipT[0], ipT[1], robT[0], robT[1], distortion, wireUsed, lastQ, repairT, fPV, fTC, fSoakH, fP, srRelief, cmmT, meas[0], meas[1], meas[2], meas[3], meas[4], twist, camber, wbErr, diag, par};
        for (int i = 0; i < d.length; i++) t.setDouble("d" + i, d[i]);
        for (int i = 0; i < SEAMS; i++) { t.setDouble("off" + i, offset[i]); t.setString("why" + i, seamWhy[i]); }
        t.setString("res", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t); restoreSerial(t);
        int[] sm = t.getIntArray("seam"); for (int i = 0; i < SEAMS; i++) seam[i] = i < sm.length ? sm[i] : 0;
        int[] n = t.getIntArray("n");
        if (n.length >= 8) { phase = n[0]; straightens = n[1]; repairSeam = n[2]; fStage = n[3]; made = n[4]; scrapped = n[5]; robSeam[0] = n[6]; robSeam[1] = n[7]; }
        int[] b = t.getIntArray("b");
        if (b.length >= 5) { srDone = b[0] == 1; cmmDone = b[1] == 1; robotsRun = b[2] == 1; fSag = b[3] == 1; fFast = b[4] == 1; }
        if (t.hasKey("d0")) {
            double[] d = new double[24];
            for (int i = 0; i < d.length; i++) d[i] = t.getDouble("d" + i);
            ipT[0] = d[0]; ipT[1] = d[1]; robT[0] = d[2]; robT[1] = d[3]; distortion = d[4]; wireUsed = d[5]; lastQ = d[6]; repairT = d[7]; fPV = d[8]; fTC = d[9]; fSoakH = d[10]; fP = d[11]; srRelief = d[12]; cmmT = d[13];
            for (int i = 0; i < 5; i++) meas[i] = d[14 + i];
            twist = d[19]; camber = d[20]; wbErr = d[21]; diag = d[22]; par = d[23];
        }
        for (int i = 0; i < SEAMS; i++) { offset[i] = t.getDouble("off" + i); seamWhy[i] = t.getString("why" + i); }
        if (repairSeam < 0) repairT = 0;
        results.clear(); for (String r : t.getString("res").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        // Q = 0.8·U·I/v: 260 A, 27 V, 6 mm/s = 0.936 kJ/mm (in window); the defaults weld clean
        if (Math.abs(heatInput(260, 27, 6) - 0.936) > 1e-9) bad.add("heat input");
        if (!seamDefect(heatInput(260, 27, 6), 260, 27, 0.3, 120).isEmpty()) bad.add("default arc makes a defect: " + seamDefect(heatInput(260, 27, 6), 260, 27, 0.3, 120));
        if (seamDefect(heatInput(220, 24, 10), 220, 24, 0, 100).isEmpty()) bad.add("cold fast weld (Q 0.42) passes");
        if (seamDefect(heatInput(340, 33, 4), 340, 33, 0, 100).isEmpty()) bad.add("hot slow weld (Q 2.2) passes");
        if (seamDefect(0.94, 260, 33, 0, 100).isEmpty()) bad.add("33 V at 260 A passes");
        if (seamDefect(0.94, 260, 27, 2.0, 100).isEmpty()) bad.add("2 mm off the joint passes");
        if (seamDefect(0.94, 260, 27, 0, 280).isEmpty()) bad.add("280 °C interpass passes");
        // Hollomon-Jaffe: 600 °C 1 h = 17.46 (OK), 550 °C 4 h too low, 580 °C 2 h OK
        if (Math.abs(hollomon(600, 1) - 17.463) > 0.01) bad.add("Hollomon P " + hollomon(600, 1));
        if (hollomon(550, 4) >= P_MIN || hollomon(580, 2) < P_MIN) bad.add("P thresholds");
        // the default furnace program (600 °C, 2 h) is enough
        if (hollomon(SP[2], SOAK[1]) < P_MIN) bad.add("default program too weak");
        if (SEAM_L.length != SEAMS || SEAM_N.length != SEAMS || FEAT.length != TOL.length) bad.add("tables");
        return bad;
    }
}
