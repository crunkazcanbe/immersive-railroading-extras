package com.dogpound.railmap.body9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.qm8.Cert;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.steel8.ItemSteel;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Boiler Shop (batch 9 #6): a locomotive boiler from flat plate to a certified pressure vessel, in one 3-wide bay.
 * <ul>
 *   <li>DESIGN, frozen at NEW JOB: size (barrel 1200 / 1500 / 1800 mm, 2-4 courses, 110-190 tubes + superheater flues),
 *   plate thickness, design pressure, seam joint (double-riveted lap η 0.70, double / triple-riveted butt strap 0.80 /
 *   0.87), firebox (copper or steel) and staybolt pitch. The DESIGN page works the real sums: barrel MAWP =
 *   2·(UTS/4.5)·t·η/D, stay load P·p² on a 19 mm core (75 MPa), the stayed flat plate P = t²·S·C/p² (C 2.1). The plate's
 *   UTS / yield come off its quality-lab certificate (qm8 Cert) - uncertified plate is taken as S275; rejected plate is
 *   refused.</li>
 *   <li>PLATE BENDING ROLLS (3-roll pyramid, bottom rolls 900 mm apart): every PASS pushes the top roll down a step; the
 *   plate takes the loaded curvature 2d/(a²+d²) and springs back elastically - k_f = k - 1.5·k_y + 0.5·k_y³/k² with
 *   k_y = 2·σy/(E·t) - so the plate's own yield decides where it ends up. Roll force 2M/a from the elastic-plastic
 *   moment. PREBEND the ends first or the long seam peaks. ACCEPT a course within ±4 % of the radius (A ±1.5 %); an
 *   over-rolled course is scrap. AUTO rolls in three passes and corrects for the plate's measured springback.</li>
 *   <li>FIREBOX + stays: wrapper and inner box (copper or steel), staybolts screwed and riveted over.</li>
 *   <li>RIVETING: an induction rivet heater and a 450 kN hydraulic riveter drive every seam (long seams by rows of the
 *   joint, the circumferential seams, the foundation ring). Rivet flow stress falls with heat (≈ 67 MPa at 1050 °C,
 *   180 at 800); the squeeze must beat 3·σf·A_head. Cold rivets and a weak squeeze stay loose, over 1250 °C burns
 *   them, an out-of-round course or an un-prebent seam fits up badly - each loose rivet is a leak waiting for the test.</li>
 *   <li>TUBES: INSERT, then the roller EXPANDER thins each tube wall to the set % (6-12 % seals; under = leaks, over =
 *   cracked ligament: replace the tube). BEAD the firebox ends.</li>
 *   <li>HYDROSTATIC TEST at 1.5 x design: VENT open while you FILL, closed before you PUMP (trapped air = stored energy,
 *   the inspector refuses the test). The pump ramps at the set bar/min against the water's stiffness (K_eff 1.2 GPa, plus
 *   any air) until the pressure switch stops it; ISOLATE and HOLD: leaks bleed Q = c·√(P/Pt) and the pressure decays by
 *   K/V per litre. WALKDOWN finds the weeping rivets and tubes. Pass = decay ≤ 2 %, no leak seen, pump isolated. Past
 *   yield at the seam the barrel BULGES (condemned). Fail = DRAIN, REDRIVE / RE-EXPAND what was found, test again.</li>
 *   <li>CERTIFY: the Certified Locomotive Boiler with its record (serial, MAWP, test, decay, plate, inspector, date).</li>
 * </ul>
 * 12 V + 480 V 3φ (rolls 55 kW, rivet heater 60 kW, riveter pump, expander, test pump).
 */
public class TileBoilerShop extends Shape8Tile {
    // ---- design tables ------------------------------------------------------------------------------------------------
    static final String[] SIZE = {"SMALL", "MEDIUM", "LARGE"};
    static final int[] D_MM = {1200, 1500, 1800}, COURSES = {2, 3, 4}, TUBES = {110, 150, 190}, FLUES = {0, 18, 24}, STAYS = {420, 650, 900}, VOL_L = {4000, 7000, 10500};
    static final int[] THK = {12, 14, 16, 18, 20}, PRESS = {10, 12, 14, 16, 18, 21};
    static final String[] JOINT = {"LAP2", "BUTT2", "BUTT3"};
    static final double[] ETA = {0.70, 0.80, 0.87};
    static final int[] ROWS = {2, 4, 6};
    static final int[] SET = {2, 4, 6, 8, 12}, RIVT = {900, 1000, 1050, 1100, 1200}, RIVP = {100, 140, 180, 220}, EXP = {4, 6, 8, 10, 12, 14};
    static final int[] RAMP = {1, 2, 5, 10}, HOLD = {5, 10, 15, 30}, PITCH = {90, 100, 110, 120};
    static final String[] FBOX = {"COPPER", "STEEL"};
    static final String[] STAGE = {"IDLE", "ROLLING", "FIREBOX", "RIVETING", "TUBES", "HYDRO TEST", "REWORK", "PASSED"};
    static final double A = 0.45, E = 205e3, COURSE_W = 1.8, ROLL_CAP_KN = 450, CYL_KN_PER_BAR = 2.01, HEAD_MM2 = 973, PUMP_LPM = 8, K_WATER = 12000;
    static final double FOS = 4.5, STAY_CORE_MM2 = 283.5, STAY_ALLOW = 75, C_STAYED = 2.1;

    // ---- the job (saved) ----------------------------------------------------------------------------------------------
    int stage, serial, jSize = 1, jThk = 16, jPress = 14, jJoint = 2, jFbox, jPitch = 100;
    double ys = 275, uts = 430, ysNom = 275;
    String grade = "S275 UNCERT";
    int course, plateCredit, rivCredit, tubeCredit, stayCredit, passes, autoLeft;
    final double[] kp = new double[4], err = new double[4];
    final boolean[] prebent = new boolean[4];
    double depth, forgeT = 20;
    int passT, pbendT, fbT, rivTotal, rivDone, loose, burnt, tubeTotal, insT, tubesIn, tubesExp, walkT, rwT, drainT;
    boolean driving, expanding, fbDone, needPlate;
    // hydro
    double fillL, airFrac, p, pHold0, peakP;
    int holdT, tests;
    boolean pumping, holding, holdDone, bulged, relief, voidIso, passed, staysSpawned;
    String result = "";
    final List<Leak> leaks = new ArrayList<>();
    int made, scrapped;
    // ---- live ---------------------------------------------------------------------------------------------------------
    double force, rollProgress, tubeRedLast;
    final Trend tP = new Trend(240), tForge = new Trend(240), tForce = new Trend(240), tLeak = new Trend(240);

    /** a leak site: R rivet, T tube end, S staybolt, F firebox plate; c = L/min at full test pressure, opens above open·Pt */
    static final class Leak {
        char type; int seam, idx; double c, open; boolean found, replace;
        Leak(char type, int seam, int idx, double c, double open, boolean replace) { this.type = type; this.seam = seam; this.idx = idx; this.c = c; this.open = open; this.replace = replace; }
        String enc() { return type + "," + seam + "," + idx + "," + (float) c + "," + (float) open + "," + (found ? 1 : 0) + "," + (replace ? 1 : 0); }
        static Leak dec(String s) {
            String[] a = s.split(",");
            if (a.length < 7) return null;
            Leak l = new Leak(a[0].charAt(0), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Double.parseDouble(a[3]), Double.parseDouble(a[4]), a[6].equals("1"));
            l.found = a[5].equals("1");
            return l;
        }
    }

    public TileBoilerShop() {
        super(new Supply(Elec.Level.AC480), new String[]{"Boiler plate rack (plates, hot coils)", "Stock bin (steel / iron ingots: rivets, tubes, stays; copper)", "Certified boilers"},
                new int[]{18, 18, 4}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_size", "1"}, {"s_thk", "2"}, {"s_press", "2"}, {"s_joint", "2"}, {"s_set", "2"}, {"s_rivt", "2"}, {"s_rivp", "2"}, {"s_exp", "2"},
                {"s_ramp", "1"}, {"s_hold", "1"}, {"s_pitch", "1"}, {"s_bead", "1"}, {"k_vent", "1"}})
            ctl.set(d[0], Integer.parseInt(d[1]));            // comes commissioned on sensible settings
    }

    @Override protected boolean accepts(int k, ItemStack s) {
        if (Cert.rejected(s)) return false;
        return k == 0 ? plate(s) || ItemSteel.is(s, ItemSteel.M.COIL) : k == 1 && stock(s);
    }
    static boolean stock(ItemStack s) { return steel(s) || ore(s, "ingotIron", "ingotCopper"); }
    static boolean ferrous(ItemStack s) { return steel(s) || ore(s, "ingotIron"); }
    static boolean copper(ItemStack s) { return ore(s, "ingotCopper"); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean auto() { return ctl.get("k_auto") == 1; }
    boolean vent() { return ctl.get("k_vent") == 1; }
    boolean iso() { return ctl.get("k_iso") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    boolean ok() { return live() && runKey() && !estop() && !dcsEsd; }
    int courses() { return COURSES[jSize]; }
    double dM() { return D_MM[jSize] / 1000.0; }
    double pt() { return 1.5 * jPress; }
    int volL() { return VOL_L[jSize]; }

    // ---- the physics (static: the self-test runs them) -----------------------------------------------------------------
    /** loaded curvature (1/m) of the plate under a top-roll depression d (m) between bottom rolls 2a apart */
    static double kLoaded(double d) { return d <= 0 ? 0 : 2 * d / (A * A + d * d); }
    /** elastic limit curvature of a plate t mm thick, yield ys MPa */
    static double kYield(double ys, double tMm) { return 2 * ys / (E * tMm / 1000); }
    /** permanent curvature after springback (elastic - perfectly plastic plate) */
    static double kSpring(double k, double ys, double tMm) {
        double ky = kYield(ys, tMm);
        return k <= ky ? 0 : k - 1.5 * ky + 0.5 * ky * ky * ky / (k * k);
    }
    /** top-roll force (kN) bending a 1.8 m wide plate to loaded curvature k */
    static double rollForce(double k, double ys, double tMm) {
        double t = tMm / 1000, ky = kYield(ys, tMm), mp = ys * 1e6 * COURSE_W * t * t / 4;
        double m = k <= ky ? mp * (2.0 / 3.0) * k / ky : mp * (1 - ky * ky / (k * k) / 3);
        return 2 * m / A / 1000;
    }
    /** depression (m) that leaves the plate at curvature kt after springback (bisection) */
    static double depthFor(double kt, double ys, double tMm) {
        double lo = 0, hi = A;
        for (int i = 0; i < 60; i++) { double m = (lo + hi) / 2; if (kSpring(kLoaded(m), ys, tMm) < kt) lo = m; else hi = m; }
        return (lo + hi) / 2;
    }
    /** barrel maximum allowable working pressure (bar) */
    static double mawp(double uts, double tMm, double eta, double dM) { return 2 * (uts / FOS) * (tMm / 1000) * eta / dM * 10; }
    /** hoop stress at the seam (MPa) at P bar */
    static double seamStress(double pBar, double dM, double tMm, double eta) { return pBar / 10 * dM / (2 * tMm / 1000 * eta); }
    /** the most the staybolts carry (bar) at pitch p mm */
    static double stayMawp(int pitch) { return STAY_ALLOW * STAY_CORE_MM2 / ((double) pitch * pitch) * 10; }
    /** the stayed flat firebox plate (bar): copper 14 mm at 50 MPa, steel 10 mm at 90 MPa */
    static double plateMawp(int fbox, int pitch) { double t = fbox == 0 ? 14 : 10, s = fbox == 0 ? 50 : 90; return t * t * s * C_STAYED / ((double) pitch * pitch) * 10; }
    /** hot rivet flow stress (MPa) at T °C */
    static double rivetFlow(double t) { return 30 + 450 * Math.exp(-(Math.max(600, t) - 600) / 180); }
    /** squeeze needed to form the head (kN) */
    static double rivetNeed(double t) { return 3 * rivetFlow(t) * HEAD_MM2 / 1000; }
    /** effective bulk modulus of the filled boiler (bar), with a fraction of air at gauge pressure p */
    static double kEff(double air, double pBar) { return 1 / ((1 - air) / K_WATER + air / (pBar + 1)); }
    /** leak flow (L/min) of all open leaks at pressure p */
    static double leakFlow(List<Leak> l, double pBar, double ptBar) {
        double q = 0;
        for (Leak x : l) if (pBar >= x.open * ptBar) q += x.c * Math.sqrt(pBar / ptBar);
        return q;
    }

    /** rivets in each seam: long seams (one per course), circumferential seams, the foundation ring */
    int[] seams() {
        int c = courses();
        int[] s = new int[c + (c + 1) + 1];
        for (int i = 0; i < c; i++) s[i] = ROWS[jJoint] * 24;
        int circ = (int) Math.round(Math.PI * dM() / 0.06 * 2);
        for (int i = 0; i <= c; i++) s[c + i] = circ;
        s[s.length - 1] = 180;
        return s;
    }
    String seamName(int s) {
        int c = courses();
        if (s < c) return "COURSE " + (s + 1) + " LONG SEAM";
        if (s < 2 * c + 1) return s == c ? "SMOKEBOX RING SEAM" : s == 2 * c ? "THROAT SEAM" : "CIRC SEAM " + (s - c);
        return "FOUNDATION RING";
    }
    String leakName(Leak l) {
        return switch (l.type) {
            case 'R' -> seamName(l.seam) + " RIVET " + l.idx;
            case 'T' -> "TUBE " + l.idx + (l.seam == 0 ? " SMOKEBOX END" : " FIREBOX END") + (l.replace ? " (CRACKED - REPLACE)" : "");
            case 'S' -> "STAYBOLT " + l.idx;
            default -> "FIREBOX PLATE " + l.idx;
        };
    }

    // ---- stock credits (an ingot = 100 rivets / 8 tubes / 25 stays; a hot coil = 4 plates) -----------------------------
    boolean plateOne() {
        if (plateCredit > 0) { plateCredit--; return true; }
        if (!take(0, Shape8Tile::plate, 1).isEmpty()) return true;
        if (!take(0, s -> ItemSteel.is(s, ItemSteel.M.COIL), 1).isEmpty()) { plateCredit += 3; return true; }
        return false;
    }
    int platesAvail() { return plateCredit + count(0, Shape8Tile::plate) + 4 * count(0, s -> ItemSteel.is(s, ItemSteel.M.COIL)); }
    boolean credit(int[] c, int per) { if (c[0] > 0) return true; if (take(1, TileBoilerShop::ferrous, 1).isEmpty()) return false; c[0] += per; return true; }

    // ---- once a second -------------------------------------------------------------------------------------------------
    @Override protected double watts() {
        if (!live()) return 0;
        double w = 15_000;
        if (passT > 0 || pbendT > 0) w += 55_000;
        if (stage == 3 && forgeT > 300) w += 60_000;
        if (driving) w += 22_000;
        if (expanding) w += 7_000;
        if (pumping) w += 4_000;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double sp = Body9Config.boilerSpeedup;
        boolean go = ok();
        if (!go && (driving || expanding || pumping)) { driving = expanding = pumping = false; event("SHOP STOPPED: " + (!on ? "supply / 12 V lost" : estop() ? "E-STOP" : dcsEsd ? "DCS FACTORY ESD" : "RUN key off")); }
        force = 0;
        // ---- rolls ----
        if (pbendT > 0 && go && --pbendT == 0) { prebent[course] = true; event("COURSE " + (course + 1) + " ends PREBENT in the press"); }
        if (passT > 0 && go) {
            force = rollForce(kLoaded(depth / 1000), ys, jThk);
            if (--passT == 0) finishPass();
        }
        if (passT == 0 && autoLeft > 0 && go && stage == 1) autoPass();
        // ---- firebox ----
        if (fbT > 0 && go && --fbT == 0) { fbDone = true; stage = 3; event("FIREBOX + " + STAYS[jSize] + " STAYS fitted - riveting next"); }
        // ---- rivet heater + riveter ----
        double rt = RIVT[ix("s_rivt", RIVT.length)];
        boolean heat = go && stage == 3;
        forgeT += heat ? Math.max(-40, Math.min(4 * sp, rt - forgeT)) : Math.max(-6 * sp, 20 - forgeT);
        if (driving && go && stage == 3) driveRivets(sp);
        // ---- tubes ----
        if (insT > 0 && go && --insT == 0) { tubesIn = tubeTotal; event(tubeTotal + " TUBES + FLUES in the tubeplates - EXPAND them"); }
        if (expanding && go && stage == 4) expandTubes(sp);
        // ---- hydro ----
        hydro(sp, go);
        // ---- walkdown / rework timers ----
        if (walkT > 0 && --walkT == 0) walkdown();
        if (rwT > 0 && go && --rwT == 0) reworkOne();
        if (drainT > 0 && --drainT == 0) { fillL = 0; airFrac = 0; p = 0; event("BOILER DRAINED"); if (passed) stage = 7; else if (stage == 5 && tests > 0) stage = 6; }
        if (ctl.get("k_eject") == 1 && on) eject();
        tP.add((float) p); tForge.add((float) forgeT); tForce.add((float) force); tLeak.add((float) leakFlow(leaks, p, pt()));
        alarms(on);
        panel(on);
    }

    void finishPass() {
        double k = kSpring(kLoaded(depth / 1000), ys, jThk);
        if (k > kp[course]) kp[course] = k;
        passes++;
        double kt = 2 / dM();
        err[course] = (kp[course] - kt) / kt * 100;
        note(String.format(Locale.ROOT, "PASS %d course %d: top roll %.0f mm, %.0f kN -> R %.0f mm (%+.1f %%)", passes, course + 1, depth, force, kp[course] > 0 ? 1000 / kp[course] : 0, err[course]));
        if (err[course] > 4) event(String.format(Locale.ROOT, "COURSE %d OVER-ROLLED (%+.1f %%) - scrap it and roll a new plate", course + 1, err[course]));
        PackSounds.play(world, pos, "machine.press", 0.6f, 0.7f);
    }

    String startPass(double newDepth, EntityPlayer p) {
        if (stage != 1) return "§7The rolls are not in use (stage " + STAGE[stage] + ")";
        if (passT > 0 || pbendT > 0) return "§eThe rolls are busy";
        if (needPlate) { if (!plateOne()) return "§cThe plate rack is empty - put boiler plate in it for course " + (course + 1); needPlate = false; }
        double f = rollForce(kLoaded(newDepth / 1000), ys, jThk);
        if (f > ROLL_CAP_KN) { trip("ovl", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "BENDING ROLL OVERLOAD at boiler shop %s: %.0f kN asked of %.0f - thinner or softer plate", tag(), f, ROLL_CAP_KN)); return "§cThe rolls would be overloaded (" + f0(f) + " kN)"; }
        depth = newDepth;
        passT = Math.max(1, (int) Math.round(18 / Body9Config.boilerSpeedup));
        PackSounds.play(world, pos, "grid.motor_start", 0.7f, 0.8f);
        return String.format(Locale.ROOT, "§bPass at %.0f mm top-roll depression (%s)", depth, who(p));
    }

    /** AUTO: three passes - 80 % of the nominal depth, then the depth worked out from the springback it measured */
    void autoPass() {
        double kt = 2 / dM();
        double meas = ys * (1 + world.rand.nextGaussian() * 0.002);          // the template + laser read back the springback
        double d = depthFor(kt, autoLeft == 3 ? ysNom : meas, jThk) * 1000;
        if (autoLeft == 3) d *= 0.8;
        autoLeft--;
        if (d <= depth) { if (autoLeft == 0) note("AUTO done - course " + (course + 1) + String.format(Locale.ROOT, " at %+.1f %%", err[course])); return; }
        startPass(d, null);
    }

    String acceptCourse(EntityPlayer p) {
        if (stage != 1) return "§7Nothing on the rolls";
        if (passT > 0) return "§eWait for the pass to finish";
        double e = err[course];
        if (kp[course] <= 0 || e < -4) return String.format(Locale.ROOT, "§cCourse %d is under-rolled (%+.1f %%) - more passes", course + 1, kp[course] <= 0 ? -100 : e);
        if (e > 4) {
            scrapped++;
            give(scrapOut(1));
            kp[course] = 0; err[course] = 0; prebent[course] = false; depth = 0;
            needPlate = !plateOne();
            if (needPlate) { event("COURSE " + (course + 1) + " SCRAPPED (over-rolled) - the plate rack is empty"); return "§cOver-rolled course scrapped - and the plate rack is empty"; }
            event("COURSE " + (course + 1) + " SCRAPPED (over-rolled) - a new plate is on the rolls");
            return "§cOver-rolled: scrapped. A fresh plate is on the rolls";
        }
        event(String.format(Locale.ROOT, "COURSE %d ACCEPTED: R %.0f mm %+.1f %% grade %s%s (%s)", course + 1, 1000 / kp[course], e, Math.abs(e) <= 1.5 ? "A" : "B", prebent[course] ? "" : " NOT PREBENT", who(p)));
        if (course + 1 < courses()) {
            course++; depth = 0;
            needPlate = !plateOne();
            if (needPlate) return "§eAccepted - the plate rack is empty: fill it to roll course " + (course + 1);
            return "§aAccepted - course " + (course + 1) + " on the rolls";
        }
        stage = 2;
        return "§aAll " + courses() + " courses rolled - start the FIREBOX";
    }

    String startFirebox(EntityPlayer p) {
        if (stage != 2) return "§7Not at the firebox stage (" + STAGE[stage] + ")";
        if (fbT > 0) return "§eFirebox assembly running";
        int cu = jFbox == 0 ? 6 : 0, pl = jFbox == 0 ? 2 : 4, stayIngots = (int) Math.ceil((STAYS[jSize] - stayCredit) / 25.0);
        if (platesAvail() < pl) return "§cFirebox needs " + pl + " plates (wrapper" + (jFbox == 0 ? "" : " + steel inner box") + ")";
        if (count(1, TileBoilerShop::copper) < cu) return "§cA copper firebox needs " + cu + " copper ingots in the stock bin";
        if (count(1, TileBoilerShop::ferrous) < Math.max(0, stayIngots)) return "§cStaybolts need " + stayIngots + " steel / iron ingots";
        for (int i = 0; i < pl; i++) plateOne();
        if (cu > 0) take(1, TileBoilerShop::copper, cu);
        if (stayIngots > 0) take(1, TileBoilerShop::ferrous, stayIngots);
        stayCredit = Math.max(0, stayCredit + stayIngots * 25 - STAYS[jSize]);
        fbT = Math.max(2, (int) Math.round(300 / Body9Config.boilerSpeedup));
        event("FIREBOX assembly: " + FBOX[jFbox] + " box, " + STAYS[jSize] + " stays at " + jPitch + " mm (" + who(p) + ")");
        PackSounds.play(world, pos, "machine.air_tool", 0.8f, 1f);
        return "§bFirebox + stays going in (" + fbT + " s)";
    }

    void driveRivets(double sp) {
        int[] seams = seams();
        double avail = RIVP[ix("s_rivp", RIVP.length)] * CYL_KN_PER_BAR;
        int n = Math.max(1, (int) Math.round(0.5 * sp));
        int[] c = {rivCredit};
        for (int k = 0; k < n && rivDone < rivTotal; k++) {
            if (!credit(c, 100)) { driving = false; event("RIVETER STOPPED - no steel / iron ingots for rivets in the stock bin"); break; }
            c[0]--;
            int seam = 0, idx = rivDone;
            while (seam < seams.length - 1 && idx >= seams[seam]) { idx -= seams[seam]; seam++; }
            double tr = forgeT - 60 + world.rand.nextGaussian() * 25;
            double need = rivetNeed(tr), r = avail / need;
            double pl = 0.0004;
            boolean burn = tr > 1250;
            if (tr < 900) pl += 0.25 + (900 - tr) / 300;
            else if (tr < 950) pl += 0.04;
            if (r < 0.9) pl += 0.5; else if (r < 1.1) pl += 0.06;
            if (seam < courses()) { pl += Math.abs(err[seam]) * 0.006; if (!prebent[seam]) pl += 0.04; }
            if (burn) pl += 0.3;
            if (Body9Config.defects && world.rand.nextDouble() < pl) {
                if (burn) burnt++; else loose++;
                addLeak(new Leak('R', seam, idx + 1, burn ? 0.02 + world.rand.nextDouble() * 0.08 : 0.05 + world.rand.nextDouble() * 0.55, burn ? 0.6 + world.rand.nextDouble() * 0.3 : 0.2 + world.rand.nextDouble() * 0.5, false));
            }
            rivDone++;
        }
        rivCredit = c[0];
        if (world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.steam_hammer", 0.5f, 1.3f);
        if (rivDone >= rivTotal) {
            driving = false; stage = 4;
            tubeTotal = TUBES[jSize] + FLUES[jSize];
            event(String.format(Locale.ROOT, "RIVETING COMPLETE: %d rivets (%d loose, %d burnt by the gang's own count) - tubes next", rivTotal, loose, burnt));
        }
    }

    void addLeak(Leak l) {
        if (leaks.size() < 64) { leaks.add(l); return; }
        Leak x = leaks.get(world.rand.nextInt(leaks.size()));                // past 64 sites: a known one gets worse
        x.c += l.c; x.open = Math.min(x.open, l.open);
    }

    String insertTubes(EntityPlayer p) {
        if (stage != 4) return "§7Not at the tube stage (" + STAGE[stage] + ")";
        if (tubesIn > 0 || insT > 0) return "§7Tubes already " + (insT > 0 ? "going in" : "in");
        int need = (int) Math.ceil((tubeTotal - tubeCredit) / 8.0);
        if (count(1, TileBoilerShop::ferrous) < Math.max(0, need)) return "§c" + tubeTotal + " tubes + flues need " + need + " steel / iron ingots";
        if (need > 0) take(1, TileBoilerShop::ferrous, need);
        tubeCredit = Math.max(0, tubeCredit + need * 8 - tubeTotal);
        insT = Math.max(2, (int) Math.round(tubeTotal / Body9Config.boilerSpeedup / 2));
        event("INSERTING " + TUBES[jSize] + " small tubes + " + FLUES[jSize] + " superheater flues (" + who(p) + ")");
        return "§bTubes going in (" + insT + " s)";
    }

    void expandTubes(double sp) {
        int n = Math.max(1, (int) Math.round(0.17 * sp));
        double set = EXP[ix("s_exp", EXP.length)];
        boolean bead = ctl.get("s_bead") == 1;
        for (int k = 0; k < n && tubesExp < tubesIn; k++) {
            tubesExp++;
            for (int end = 0; end < 2; end++) {
                double red = set + world.rand.nextGaussian() * 0.8;
                tubeRedLast = red;
                if (!Body9Config.defects) continue;
                if (red < 5.5) addLeak(new Leak('T', end, tubesExp, (5.5 - red) * 0.08 + 0.01, 0.3, false));
                else if (red > 12.5) addLeak(new Leak('T', end, tubesExp, 0.15, 0.7, true));
                else if (end == 1 && !bead && world.rand.nextDouble() < 0.03) addLeak(new Leak('T', end, tubesExp, 0.03, 0.5, false));
            }
        }
        if (world.getTotalWorldTime() % 60 < 20) PackSounds.play(world, pos, "machine.air_tool", 0.5f, 1.4f);
        if (tubesExp >= tubesIn) { expanding = false; stage = 5; event("ALL TUBES EXPANDED (" + (int) set + " % wall reduction, " + (bead ? "beaded" : "NOT beaded") + ") - ready for the HYDROSTATIC TEST"); }
    }

    // ---- the hydrostatic test -------------------------------------------------------------------------------------------
    void hydro(double sp, boolean go) {
        if (stage != 5 && stage != 6 && stage != 7) return;
        double v = volL(), ptb = pt();
        if (fillL < v && fillT > 0) {
            fillL = Math.min(v, fillL + 60 * sp);                               // 60 L/s fill main
            if (fillL >= v) { fillT = 0; airFrac = vent() ? 0 : 0.05; event("BOILER FULL" + (vent() ? " - air vented" : " - VENT WAS SHUT: air trapped")); }
        }
        if (fillL < v) return;
        double dt = sp;                                                           // seconds of the real test this second
        double k = kEff(airFrac, p);
        double dp = 0;
        if (pumping && go && !(holding && iso())) {
            if (vent()) { pumping = false; event("PUMP STOPPED - the vent is open, water at the vent"); }
            else {
                double target = ctl.get("k_byp") == 1 ? 1.2 * ptb : ptb;
                double byRamp = RAMP[ix("s_ramp", RAMP.length)] / 60.0 * dt, byPump = k / v * PUMP_LPM / 60 * dt;
                if (holding) byRamp = Math.max(0, pHold0 - p);                    // not isolated: the pump makes up the leakage
                dp += Math.max(0, Math.min(Math.min(byRamp, byPump), target - p));
                if (!holding && p + dp >= ptb - 0.05 && ctl.get("k_byp") == 0) { pumping = false; event(String.format(Locale.ROOT, "AT TEST PRESSURE %.1f bar - pressure switch stopped the pump: ISOLATE and HOLD", ptb)); PackSounds.play(world, pos, "grid.relay_click", 1f, 1f); }
            }
        }
        double q = leakFlow(leaks, p, ptb);
        dp -= Math.min(p, k / v * q / 60 * dt);
        if (vent() && p > 0) dp = -p;                                             // the vent was opened under pressure
        p = Math.max(0, p + dp);
        peakP = Math.max(peakP, p);
        if (p > 1.1 * ptb) { p = 1.1 * ptb; if (!relief) { relief = true; trip("relief", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "TEST RELIEF VALVE LIFTED at boiler shop %s: %.1f bar (110 %% of test) - pressure switch bypassed", tag(), p)); } }
        // the shell: past yield at the seam it bulges; the stays + flat plates past theirs weep
        if (!bulged && seamStress(p, dM(), jThk, ETA[jJoint]) > ys) {
            bulged = true; pumping = false;
            trip("bulge", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "BOILER BARREL BULGED at boiler shop %s: %.0f MPa at the seam > yield %.0f - %s", tag(), seamStress(p, dM(), jThk, ETA[jJoint]), ys, Body9Config.bulgeCondemns ? "CONDEMNED" : "test failed"));
            PackSounds.play(world, pos, "machine.clunk", 1.5f, 0.4f);
        }
        double fbLimit = Math.min(stayMawp(jPitch), plateMawp(jFbox, jPitch));
        if (!staysSpawned && p > 1.4 * fbLimit) {
            staysSpawned = true;
            int n = 3 + (int) ((p / fbLimit - 1.4) * 20);
            for (int i = 0; i < n; i++) addLeak(new Leak(world.rand.nextBoolean() ? 'S' : 'F', 0, 1 + world.rand.nextInt(STAYS[jSize]), 0.1 + world.rand.nextDouble() * 0.3, 0.0, false));
            event(String.format(Locale.ROOT, "FIREBOX STAYS / PLATES DISTORTING at %.1f bar (stayed surface good for %.1f) - leaks at the stays", p, fbLimit));
        }
        if (holding && holdT > 0) {
            if (!iso()) voidIso = true;
            if (--holdT == 0) endHold();
        }
    }
    int fillT;

    void endHold() {
        holding = false; holdDone = true; tests++;
        double decay = pHold0 > 0 ? (pHold0 - p) / pHold0 * 100 : 100;
        long seen = leaks.stream().filter(l -> l.found).count();
        List<String> why = new ArrayList<>();
        if (airFrac > 0) why.add("air not vented");
        if (voidIso) why.add("pump not isolated - decay not proven");
        if (decay > 2) why.add(String.format(Locale.ROOT, "pressure fell %.1f %%", decay));
        if (seen > 0) why.add(seen + " leaks seen");
        if (bulged) why.add("barrel bulged");
        passed = why.isEmpty();
        result = String.format(Locale.ROOT, "TEST %d at %.1f bar for %d min: decay %.2f %% - %s", tests, pHold0, HOLD[ix("s_hold", HOLD.length)], decay, passed ? "PASSED" : "FAILED: " + String.join(", ", why));
        event(result);
        if (!passed) trip("fail", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HYDROSTATIC TEST FAILED at boiler shop " + tag() + ": " + String.join(", ", why) + " - DRAIN and rework");
        else AlarmManager.get(world).clear(akey("fail"));
        PackSounds.play(world, pos, passed ? "grid.relay_click" : "machine.clunk", 1f, passed ? 1.4f : 0.8f);
    }

    void walkdown() {
        int f = 0, open = 0;
        for (Leak l : leaks) if (p >= l.open * pt() && p > 0) { open++; if (!l.found && world.rand.nextDouble() < 0.9) { l.found = true; f++; } }
        event(String.format(Locale.ROOT, "WALKDOWN at %.1f bar: %d new leaks marked (%d leaking in all)", p, f, open));
        if (f > 0) PackSounds.play(world, pos, "machine.bubbles", 0.8f, 1.2f);
    }

    void reworkOne() {
        Leak l = null;
        for (Leak x : leaks) if (x.found) { l = x; break; }
        if (l == null) { event("REWORK complete - nothing marked left: TEST again"); return; }
        int[] c = {l.type == 'T' ? tubeCredit : rivCredit};
        boolean tube = l.type == 'T';
        if (tube && l.replace || !tube) {
            if (!credit(c, tube ? 8 : 100)) { event("REWORK HELD - no steel / iron ingots in the stock bin"); return; }
            c[0]--;
        }
        if (tube) tubeCredit = c[0]; else rivCredit = c[0];
        String n = leakName(l);
        if (tube && !l.replace && world.rand.nextDouble() > 0.85) { l.c *= 0.5; l.found = false; note("RE-EXPANDED " + n + " - still weeping?"); }
        else { leaks.remove(l); note((tube ? l.replace ? "TUBE REPLACED " : "RE-EXPANDED " : l.type == 'R' ? "RIVET CUT OUT + REDRIVEN " : "STAY CAULKED ") + n); }
        PackSounds.play(world, pos, tube ? "machine.air_tool" : "machine.steam_hammer", 0.6f, 1.2f);
        boolean more = leaks.stream().anyMatch(x -> x.found);
        if (more) rwT = Math.max(1, (int) Math.round(30 / Body9Config.boilerSpeedup));
        else event("REWORK complete - FILL and TEST again");
    }

    String certify(EntityPlayer p) {
        if (stage != 7 || !passed) return "§cNo passed test to certify (" + STAGE[stage] + ")";
        if (fillL > 0) return "§cDrain the boiler first";
        double mawp = Math.min(jPress, Math.min(mawp(uts, jThk, ETA[jJoint], dM()), Math.min(stayMawp(jPitch), plateMawp(jFbox, jPitch))));
        String sn = String.format(Locale.ROOT, "B9-%04d", ++serial + (int) (pos.toLong() & 0xFF) * 100);
        String date = com.dogpound.railmap.alarm.Recorder.clock(world, world.getTotalWorldTime());
        double r = 0; for (int i = 0; i < courses(); i++) r = Math.max(r, Math.abs(err[i]));
        ItemStack s = ItemBody9.make(ItemBody9.Prod.BOILER, sn, String.format(Locale.ROOT, "✔ Hydro-tested %.1f bar · MAWP %.1f bar", pt(), mawp),
                String.format(Locale.ROOT, "%s barrel %d mm x %d mm %s, %s joints (η %.2f)", SIZE[jSize], D_MM[jSize], jThk, grade, JOINT[jJoint], ETA[jJoint]),
                String.format(Locale.ROOT, "%d courses, worst roundness %.1f %% · %d rivets · %d tubes + %d flues", courses(), r, rivTotal, TUBES[jSize], FLUES[jSize]),
                String.format(Locale.ROOT, "%s firebox, %d stays at %d mm · %d test(s)", FBOX[jFbox], STAYS[jSize], jPitch, tests),
                result, "Inspector " + who(p) + " · " + date + " · boiler shop " + tag());
        if (!give(s)) return "§cThe certified-boiler bay is full";
        made++;
        event("CERTIFIED BOILER " + sn + String.format(Locale.ROOT, " MAWP %.1f bar (", mawp) + who(p) + ")");
        PackSounds.play(world, pos, "grid.breaker_close", 1f, 1.2f);
        resetJob();
        return "§aBoiler " + sn + " certified - in the boiler bay";
    }

    void resetJob() {
        stage = 0; course = 0; depth = 0; passes = 0; autoLeft = 0; passT = pbendT = fbT = insT = walkT = rwT = drainT = fillT = 0;
        Arrays.fill(kp, 0); Arrays.fill(err, 0); Arrays.fill(prebent, false);
        rivTotal = rivDone = loose = burnt = tubeTotal = tubesIn = tubesExp = 0;
        driving = expanding = fbDone = needPlate = pumping = holding = holdDone = bulged = relief = voidIso = passed = staysSpawned = false;
        fillL = airFrac = p = pHold0 = peakP = 0; holdT = 0; tests = 0; result = ""; leaks.clear();
        AlarmManager.get(world).clear(akey("fail")); AlarmManager.get(world).clear(akey("bulge")); AlarmManager.get(world).clear(akey("relief"));
    }

    String newJob(EntityPlayer p) {
        if (stage != 0) return "§7A job is in the shop (" + STAGE[stage] + ") - finish it or SCRAP it";
        ItemStack first = ItemStack.EMPTY;
        for (int i = 0; i < stores[0].getSizeInventory(); i++) { ItemStack s = stores[0].getStackInSlot(i); if (!s.isEmpty()) { first = s; break; } }
        jSize = ix("s_size", 3); jThk = THK[ix("s_thk", THK.length)]; jPress = PRESS[ix("s_press", PRESS.length)]; jJoint = ix("s_joint", 3); jFbox = ix("s_fbox", 2); jPitch = PITCH[ix("s_pitch", PITCH.length)];
        NBTTagCompound c = Cert.get(first);
        if (c != null && c.getBoolean("pass")) { grade = c.getString("grade"); uts = c.getFloat("uts"); ysNom = c.getFloat("ys") > 0 ? c.getFloat("ys") : uts * 0.62; }
        else { grade = "S275 UNCERT"; uts = 430; ysNom = 275; }
        if (!plateOne()) return "§cThe plate rack is empty - boiler plate (Reinforced Steel Plate, any steel plate, or a hot coil)";
        ys = ysNom * (1 + world.rand.nextGaussian() * 0.04);                      // the heat's own yield - the rolls find it out
        stage = 1; course = 0; depth = 0;
        rivTotal = Arrays.stream(seams()).sum();
        event(String.format(Locale.ROOT, "NEW BOILER: %s %d mm, %d mm %s plate, %d bar design, %s, %s firebox (%s)", SIZE[jSize], D_MM[jSize], jThk, grade, jPress, JOINT[jJoint], FBOX[jFbox], who(p)));
        return "§aBoiler job started - course 1 on the bending rolls";
    }

    void trip(String k, AlarmManager.Cat c, AlarmManager.Sev s, String text) { AlarmManager.get(world).raise(world, akey(k), c, s, text, pos, false); event("TRIP " + text); }

    void alarms(boolean on) {
        alarm("cold", on && driving && forgeT - 60 < 900, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "COLD RIVETS at boiler shop %s: heater %.0f °C - loose rivets will leak at the test", tag(), forgeT));
        alarm("air", on && fillL >= volL() && airFrac > 0 && p > 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "AIR TRAPPED IN THE BOILER UNDER TEST at boiler shop " + tag() + " - stored energy: drain, refill with the VENT open");
        alarm("leaks", on && leaks.stream().anyMatch(l -> l.found) && (stage == 5 || stage == 6), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "LEAKS MARKED on the boiler at boiler shop " + tag() + " - drain, REDRIVE / RE-EXPAND");
        alarm("over", on && stage == 1 && err[course] > 4, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "COURSE OVER-ROLLED at boiler shop " + tag() + " - ACCEPT scraps it");
        alarm("short", on && stage == 1 && needPlate && platesAvail() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "PLATE RACK EMPTY at boiler shop " + tag());
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Boiler shop " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        double ptb = pt();
        boolean full = fillL >= volL();
        long seen = leaks.stream().filter(l -> l.found).count();
        put("run", on && stage > 0); put("rolll", on && passT > 0); put("pbl", on && pbendT > 0); put("ovl", on && stage == 1 && err[course] > 4);
        put("fbl", on && fbT > 0); put("frgl", on && stage == 3 && forgeT - 60 >= 950); put("drvl", on && driving); put("expl", on && expanding); put("insl", on && insT > 0);
        put("filll", on && fillT > 0); put("pmpl", on && pumping); put("atpl", on && full && p >= ptb - 0.1); put("holdl", on && holding); put("leakl", on && seen > 0);
        put("passl", on && passed); put("faill", on && holdDone && !passed); put("bulgl", on && bulged); put("reliefl", on && relief); put("airl", on && full && airFrac > 0);
        put("esdl", powered() && dcsEsd); put("fulll", on && outFree() == 0); put("autol", on && auto()); put("isol", on && iso()); put("ventl", on && vent()); put("rwl", on && rwT > 0);
        put("g_p", (int) Math.round(Math.min(100, p / Math.max(1, 1.2 * ptb) * 100)));
        put("g_force", (int) Math.round(Math.min(100, force / ROLL_CAP_KN * 100)));
        put("g_forge", (int) Math.round(Math.min(100, forgeT / 1300 * 100)));
        put("g_riv", rivTotal == 0 ? 0 : rivDone * 100 / rivTotal);
        put("g_tube", tubeTotal == 0 ? 0 : tubesExp * 100 / tubeTotal);
        put("g_fill", (int) Math.round(fillL / volL() * 100));
        int hs = holdSecs();
        put("g_hold", holding ? (hs - holdT) * 100 / Math.max(1, hs) : holdDone ? 100 : 0);
        put("g_round", stage == 1 ? (int) Math.round(Math.max(0, Math.min(100, 50 + err[course] * 10))) : 50);
        text("d_msg", msg());
        text("d_stage", STAGE[stage] + (stage == 1 ? " C" + (course + 1) + "/" + courses() : ""));
        text("d_press", String.format(Locale.ROOT, "%.1f / %.1f BAR", p, stage >= 5 ? ptb : 0.0));
        text("d_round", stage == 1 && kp[course] > 0 ? String.format(Locale.ROOT, "R %.0f MM %+.1f%%", 1000 / kp[course], err[course]) : stage == 1 ? "FLAT  D " + f0(depth) + " MM" : "R TARGET " + D_MM[jSize] / 2);
        text("d_forge", String.format(Locale.ROOT, "RIVET %.0fC %.0fKN", forgeT, RIVP[ix("s_rivp", RIVP.length)] * CYL_KN_PER_BAR));
        text("d_riv", "RIV " + rivDone + "/" + rivTotal);
        text("d_tube", "TUBE " + tubesExp + "/" + tubeTotal);
        text("d_hold", holding ? String.format(Locale.ROOT, "HOLD %d:%02d DP %.2f%%", holdT * (int) Body9Config.boilerSpeedup / 60, holdT * (int) Body9Config.boilerSpeedup % 60, pHold0 > 0 ? (pHold0 - p) / pHold0 * 100 : 0) : holdDone ? (passed ? "TEST PASSED" : "TEST FAILED") : "HOLD " + HOLD[ix("s_hold", HOLD.length)] + " MIN");
        text("d_job", stage == 0 ? "NO JOB" : String.format(Locale.ROOT, "%s %dMM %dBAR %s", SIZE[jSize], jThk, jPress, JOINT[jJoint]));
    }
    int holdSecs() { return Math.max(1, (int) Math.round(HOLD[ix("s_hold", HOLD.length)] * 60 / Body9Config.boilerSpeedup)); }

    String msg() {
        if (!runKey()) return "RUN KEY OFF";
        if (estop()) return "E-STOP";
        if (dcsEsd) return "DCS ESD";
        return switch (stage) {
            case 0 -> "READY - NEW JOB";
            case 1 -> passT > 0 ? "ROLLING PASS" : pbendT > 0 ? "PREBENDING" : err[course] > 4 ? "OVER-ROLLED" : Math.abs(err[course]) <= 4 && kp[course] > 0 ? "ACCEPT OR PASS" : "PASS";
            case 2 -> fbT > 0 ? "FIREBOX " + fbT + "S" : "START FIREBOX";
            case 3 -> driving ? "DRIVING RIVETS" : "DRIVE";
            case 4 -> insT > 0 ? "INSERTING" : expanding ? "EXPANDING" : tubesIn == 0 ? "INSERT TUBES" : "EXPAND";
            case 5 -> fillT > 0 ? "FILLING" : fillL < volL() ? "FILL" : pumping ? "PUMPING" : holding ? "HOLDING" : walkT > 0 ? "WALKDOWN" : holdDone ? passed ? "DRAIN + CERTIFY" : "DRAIN + REWORK" : "PUMP";
            case 6 -> rwT > 0 ? "REWORKING" : "REWORK OR FILL";
            default -> "CERTIFY";
        };
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { driving = expanding = pumping = false; autoLeft = 0; event("E-STOP (" + who(p) + ")"); } return estop() ? "§cE-STOP - rolls, riveter, expander and test pump stop" : "§aE-stop released"; }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zin": return openStore(p, 0);
            case "zstk": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (!runKey() && !id.equals("drain") && !id.equals("walk")) return "§cRUN key is OFF";
        if (estop() || dcsEsd) return "§cE-STOP / factory ESD";
        switch (id) {
            case "newjob": return newJob(p);
            case "pass": {
                if (auto()) { if (stage != 1) return "§7Nothing on the rolls"; autoLeft = 3; return "§bAUTO: three passes with springback correction"; }
                return startPass(depth + SET[ix("s_set", SET.length)], p);
            }
            case "back": {
                if (stage != 1 || passT > 0) return "§7Rolls busy / not in use";
                depth = Math.max(0, depth - SET[ix("s_set", SET.length)]); return String.format(Locale.ROOT, "§7Top roll raised to %.0f mm (the plate keeps the curvature it has)", depth);
            }
            case "pbend": {
                if (stage != 1) return "§7Nothing on the rolls";
                if (prebent[course]) return "§7Course " + (course + 1) + " ends are prebent";
                if (kp[course] > 0) return "§cPrebend before the first pass - too late for this course";
                if (needPlate) { if (!plateOne()) return "§cThe plate rack is empty"; needPlate = false; }
                pbendT = Math.max(1, (int) Math.round(20 / Body9Config.boilerSpeedup)); return "§bPrebending the plate ends in the press";
            }
            case "accept": return acceptCourse(p);
            case "fbox": return startFirebox(p);
            case "drive": {
                if (stage != 3) return "§7Not at the riveting stage (" + STAGE[stage] + ")";
                driving = !driving; event((driving ? "RIVETING started" : "RIVETING paused") + String.format(Locale.ROOT, " - heater %.0f °C, squeeze %.0f kN (", forgeT, RIVP[ix("s_rivp", RIVP.length)] * CYL_KN_PER_BAR) + who(p) + ")");
                return driving ? "§bRiveter driving" : "§eRiveter paused";
            }
            case "insert": return insertTubes(p);
            case "expand": {
                if (stage != 4 || tubesIn == 0) return "§7Insert the tubes first";
                expanding = !expanding; return expanding ? "§bExpanding at " + EXP[ix("s_exp", EXP.length)] + " % wall reduction" : "§eExpander paused";
            }
            case "fill": {
                if (stage != 5 && stage != 6) return "§7The boiler is not ready for test (" + STAGE[stage] + ")";
                if (fillL >= volL()) return "§7Full";
                if (rwT > 0) return "§eRework in progress";
                stage = 5; fillT = 1; holdDone = false; passed = false; voidIso = false; relief = false; peakP = 0;
                event("FILLING " + volL() + " L" + (vent() ? " - vent open" : " - VENT SHUT") + " (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.wash", 0.8f, 1f);
                return "§bFilling the boiler (" + volL() + " L)";
            }
            case "pump": {
                if (stage != 5 || fillL < volL()) return "§cFill the boiler first";
                if (bulged) return "§cThe barrel is bulged - SCRAP the job";
                if (vent()) return "§cClose the VENT before pumping";
                pumping = !pumping; if (pumping) PackSounds.play(world, pos, "machine.pump", 0.8f, 1f);
                return pumping ? "§bTest pump running at " + RAMP[ix("s_ramp", RAMP.length)] + " bar/min to " + f1s(pt()) + " bar" : "§eTest pump stopped";
            }
            case "hold": {
                if (stage != 5 || this.p < pt() - 0.2) return "§cNot at test pressure (" + f1s(this.p) + " / " + f1s(pt()) + " bar)";
                if (holding) return "§7Holding";
                holding = true; holdT = holdSecs(); pHold0 = this.p; voidIso = !iso();
                event(String.format(Locale.ROOT, "HOLD started at %.2f bar for %d min - pump %s", this.p, HOLD[ix("s_hold", HOLD.length)], iso() ? "isolated" : "NOT ISOLATED"));
                return "§bHold started" + (iso() ? "" : " §e(the pump is not isolated - the test won't count)");
            }
            case "walk": {
                if (fillL < volL() || this.p < 0.5 * pt()) return "§cWalkdowns are done at over half the test pressure";
                if (walkT > 0) return "§7Walking down";
                walkT = 3; return "§bInspector walking down the boiler with a lamp and a mirror";
            }
            case "drain": {
                if (fillL <= 0) return "§7Empty";
                if (pumping) return "§cStop the pump first";
                holding = false; drainT = Math.max(2, (int) Math.round(volL() / 60.0 / Body9Config.boilerSpeedup)); this.p = 0;
                return "§bDraining (" + drainT + " s)";
            }
            case "rework": {
                if (fillL > 0) return "§cDrain the boiler first";
                if (leaks.stream().noneMatch(l -> l.found)) return "§7Nothing marked - test (FILL) again";
                if (rwT > 0) return "§7Reworking";
                stage = Math.max(stage, 6); rwT = 1; return "§bCutting out and redriving the marked rivets, re-expanding / replacing the marked tubes";
            }
            case "certify": return certify(p);
            case "scrap": {
                if (stage == 0) return "§7No job";
                give(scrapOut(Math.max(1, courses())));
                scrapped++;
                event("JOB SCRAPPED at " + STAGE[stage] + (bulged ? " (bulged barrel)" : "") + " (" + who(p) + ")");
                resetJob();
                return "§cBoiler scrapped - steel scrap in the bay";
            }
            default: return null;
        }
    }

    // ---- the screen ------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer pl, int page) {
        double ptb = pt();
        Pg s = new Pg("Boiler Shop " + tag(), (stage == 0 ? "§7IDLE" : "§a" + STAGE[stage]) + String.format(Locale.ROOT, " §f%s %d mm %d bar", SIZE[jSize], jThk, jPress), page,
                "OVERVIEW", "DESIGN", "ROLLS", "RIVETS+TUBES", "HYDRO TEST", "LEAKS", "LOG");
        int G = Pg.GREEN, Am = Pg.AMBER, R = Pg.RED, Gy = Pg.GREY;
        switch (page) {
            case 1 -> {
                double eta = ETA[ix("s_joint", 3)], t = THK[ix("s_thk", THK.length)], d = D_MM[ix("s_size", 3)] / 1000.0, pd = PRESS[ix("s_press", PRESS.length)];
                int pit = PITCH[ix("s_pitch", PITCH.length)], fb = ix("s_fbox", 2);
                double mw = mawp(stage == 0 ? 430 : uts, t, eta, d), sm = stayMawp(pit), pm = plateMawp(fb, pit);
                double sst = seamStress(1.5 * pd, d, t, eta);
                s.line("§7Design (the selectors; frozen at NEW JOB). Plate in the rack: §f" + (stage == 0 ? "taken at NEW JOB" : grade + String.format(Locale.ROOT, " UTS %.0f YS %.0f MPa", uts, ys)));
                s.line(String.format(Locale.ROOT, "§7Barrel §f%.0f mm §7x §f%.0f mm§7, joint §f%s η %.2f §7-> MAWP = 2·(UTS/%.1f)·t·η/D = §f%.1f bar", d * 1000, t, JOINT[ix("s_joint", 3)], eta, FOS, mw));
                s.line(String.format(Locale.ROOT, "§7Stays §f%d mm §7pitch, 19 mm core at %.0f MPa -> §f%.1f bar§7; %s flat plate (C %.1f) -> §f%.1f bar", pit, STAY_ALLOW, sm, FBOX[fb].toLowerCase(Locale.ROOT), C_STAYED, pm));
                s.line(String.format(Locale.ROOT, "§7Test 1.5 x %.0f = §f%.1f bar§7: seam stress §f%.0f MPa §7vs yield ~%.0f %s", pd, 1.5 * pd, sst, stage == 0 ? 275.0 : ys, sst > (stage == 0 ? 275 : ys) ? "§c- WILL BULGE" : sst > 0.75 * (stage == 0 ? 275 : ys) ? "§e- high" : "§a- ok"));
                double lim = Math.min(mw, Math.min(sm, pm));
                s.line(lim >= pd ? String.format(Locale.ROOT, "§aDesign %.0f bar is within the MAWP %.1f bar", pd, lim) : String.format(Locale.ROOT, "§cDesign %.0f bar is OVER the weakest part (%.1f bar) - the test will find it", pd, lim));
                s.bar("BARREL MAWP", mw, 30, mw >= pd ? G : R, f1s(mw) + " bar");
                s.bar("STAYS", sm, 30, sm >= pd ? G : R, f1s(sm) + " bar");
                s.bar("FLAT PLATE", pm, 30, pm >= pd ? G : R, f1s(pm) + " bar");
                s.bar("SEAM @ TEST", sst, 400, sst > 275 ? R : G, f0(sst) + " MPa");
                s.button("s_size", "SIZE " + SIZE[ix("s_size", 3)], Pg.BLUE).button("s_thk", "PLATE " + (int) t + "MM", Pg.BLUE).button("s_press", "DESIGN " + (int) pd + " BAR", Pg.PURPLE)
                        .button("s_joint", JOINT[ix("s_joint", 3)], Pg.PURPLE).button("s_fbox", FBOX[fb], Pg.AMBER).button("s_pitch", "STAYS " + pit + "MM", Pg.GREY).button("newjob", "NEW JOB", Pg.GREEN);
            }
            case 2 -> {
                double kt = 2 / dM();
                s.line(String.format(Locale.ROOT, "§7Target R §f%.0f mm §7· plate §f%d mm %s §7(true yield found by the rolls) · top roll §f%.0f mm §7· step §f%d mm §7· %s",
                        1000 / kt, jThk, grade, depth, SET[ix("s_set", SET.length)], auto() ? "§aAUTO" : "§7manual"));
                for (int i = 0; i < courses(); i++)
                    s.line(String.format(Locale.ROOT, "%s COURSE %d  §f%s  §7err §f%+.1f %%  §7prebent %s", i == course && stage == 1 ? "§b>" : "§7 ", i + 1,
                            kp[i] > 0 ? f0(1000 / kp[i]) + " mm" : "flat", err[i], prebent[i] ? "§aYES" : "§cNO"));
                s.pen("ROLL kN", 0xFF6060, 0, ROLL_CAP_KN, Double.NaN, tForce.get()).span("last 4 min");
                s.bar("ROLL FORCE", force, ROLL_CAP_KN, force > ROLL_CAP_KN * 0.9 ? R : G, f0(force) + " kN");
                s.bar("ROUNDNESS", Math.min(8, Math.abs(err[course])), 8, Math.abs(err[course]) <= 1.5 ? G : Math.abs(err[course]) <= 4 ? Am : R, String.format(Locale.ROOT, "%+.1f %% (A ±1.5, B ±4)", err[course]));
                s.button("pbend", "PREBEND", Pg.AMBER).button("pass", auto() ? "AUTO ROLL" : "PASS +" + SET[ix("s_set", SET.length)], Pg.BLUE).button("back", "RAISE", Pg.GREY)
                        .button("s_set", "STEP " + SET[ix("s_set", SET.length)] + "MM", Pg.GREY).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("accept", "ACCEPT", Pg.GREEN);
            }
            case 3 -> {
                double avail = RIVP[ix("s_rivp", RIVP.length)] * CYL_KN_PER_BAR, tr = forgeT - 60;
                s.line(String.format(Locale.ROOT, "§7Rivet heater §f%.0f °C §7(set %d) -> rivet at the riveter ~§f%.0f °C§7: flow stress §f%.0f MPa§7, needs §f%.0f kN§7, riveter gives §f%.0f kN §7(%s)",
                        forgeT, RIVT[ix("s_rivt", RIVT.length)], tr, rivetFlow(tr), rivetNeed(tr), avail, avail >= 1.1 * rivetNeed(tr) ? "§aok" : "§cweak"));
                int[] sm = seams();
                StringBuilder b = new StringBuilder("§7Seams: ");
                for (int i = 0; i < sm.length; i++) b.append(i == 0 ? "" : " · ").append(sm[i]);
                s.line(b + "  §7= §f" + rivTotal + " rivets§7, driven §f" + rivDone + "§7 (" + loose + " loose, " + burnt + " burnt counted)");
                s.line(String.format(Locale.ROOT, "§7Tubes §f%d §7+ flues §f%d§7: inserted %d, expanded %d at §f%d %% §7(6-12 %% seals) · last %.1f %% · beading %s",
                        TUBES[jSize], FLUES[jSize], tubesIn, tubesExp, EXP[ix("s_exp", EXP.length)], tubeRedLast, ctl.get("s_bead") == 1 ? "§aON" : "§cOFF"));
                s.pen("HEATER °C", 0xFFB020, 0, 1300, RIVT[ix("s_rivt", RIVT.length)], tForge.get()).span("last 4 min");
                s.bar("RIVETS", rivDone, Math.max(1, rivTotal), G, rivDone + " / " + rivTotal);
                s.bar("TUBES", tubesExp, Math.max(1, tubeTotal), G, tubesExp + " / " + tubeTotal);
                s.button("fbox", "FIREBOX", Pg.AMBER).button("s_rivt", "HEAT " + RIVT[ix("s_rivt", RIVT.length)] + "C", Pg.AMBER).button("s_rivp", "SQUEEZE " + RIVP[ix("s_rivp", RIVP.length)] + "BAR", Pg.PURPLE)
                        .button("drive", driving ? "PAUSE" : "DRIVE", Pg.BLUE).button("insert", "INSERT", Pg.GREY).button("s_exp", "EXPAND " + EXP[ix("s_exp", EXP.length)] + "%", Pg.PURPLE)
                        .button("s_bead", "BEAD", ctl.get("s_bead") == 1 ? Pg.GREEN : Pg.GREY).button("expand", expanding ? "PAUSE" : "EXPAND", Pg.BLUE);
            }
            case 4 -> {
                s.pen("PRESSURE bar", 0x40C0FF, 0, Math.max(5, 1.2 * ptb), ptb, tP.get()).pen("LEAK L/min", 0xFF6060, 0, 2, Double.NaN, tLeak.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Boiler §f%.0f / %d L §7· vent %s §7· air §f%.1f %% §7· K_eff §f%.0f bar §7· pump %s §7· isolated %s",
                        fillL, volL(), vent() ? "§eOPEN" : "§aSHUT", airFrac * 100, kEff(airFrac, p), pumping ? "§aRUN" : "§7off", iso() ? "§aYES" : "§cNO"));
                s.line(String.format(Locale.ROOT, "§7Test §f%.1f bar §7(1.5 x %d) · now §f%.2f bar §7· peak %.2f · leak flow §f%.3f L/min §7· seam stress §f%.0f MPa", ptb, jPress, p, peakP, leakFlow(leaks, p, ptb), seamStress(p, dM(), jThk, ETA[jJoint])));
                if (!result.isEmpty()) s.line((passed ? "§a" : "§c") + result);
                s.button("k_vent", "VENT", vent() ? Pg.AMBER : Pg.GREY).button("fill", "FILL", Pg.BLUE).button("s_ramp", "RAMP " + RAMP[ix("s_ramp", RAMP.length)] + "/MIN", Pg.GREY).button("pump", pumping ? "PUMP OFF" : "PUMP", Pg.BLUE)
                        .button("k_iso", "ISOLATE", iso() ? Pg.GREEN : Pg.GREY).button("s_hold", "HOLD " + HOLD[ix("s_hold", HOLD.length)] + "MIN", Pg.GREY).button("hold", "HOLD", Pg.PURPLE)
                        .button("walk", "WALKDOWN", Pg.AMBER).button("drain", "DRAIN", Pg.GREY).button("certify", "CERTIFY", Pg.GREEN);
            }
            case 5 -> {
                long seen = leaks.stream().filter(l -> l.found).count();
                s.line(String.format(Locale.ROOT, "§7Marked leaks: §f%d §7(the walkdown only finds what weeps at the pressure it is done at)", seen));
                int n = 0;
                for (Leak l : leaks) if (l.found && n++ < 18) s.line(String.format(Locale.ROOT, "§c● §f%s §7%.2f L/min", leakName(l), l.c));
                if (seen == 0) s.line("§8(nothing marked)");
                s.line(String.format(Locale.ROOT, "§7Made §a%d §7· scrapped §c%d §7· tests on this job §f%d", made, scrapped, tests));
                s.button("rework", "REWORK", Pg.AMBER).button("fill", "RETEST", Pg.BLUE).button("scrap", "SCRAP JOB", Pg.RED).button("ack", "ACK", Pg.AMBER).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 6 -> logLines(s);
            default -> {
                boolean full = fillL >= volL();
                s.box(1, 26, 14, 12, stage == 1 ? 0x2A70D0 : Gy, "ROLLS/" + (stage == 1 ? "C" + (course + 1) : "-"), "pass");
                s.box(17, 26, 12, 12, stage == 2 ? 0xC08010 : fbDone ? 0x2A8A50 : Gy, "FIREBOX", "fbox");
                s.box(31, 10, 8, 10, forgeT > 900 ? 0xD06020 : Gy, "HEATER/" + f0(forgeT), "s_rivt");
                s.box(31, 26, 14, 12, stage == 3 ? 0x2A70D0 : Gy, "RIVETER/" + (rivTotal == 0 ? 0 : rivDone * 100 / rivTotal) + "%", "drive");
                s.box(47, 26, 14, 12, stage == 4 ? 0x2A70D0 : Gy, "TUBES/" + tubesExp, "expand");
                s.box(63, 22, 18, 18, bulged ? 0xC03020 : holding ? 0x7040B0 : full ? 0x3A6A8A : Gy, "HYDRO/" + f1s(p) + "BAR", "pump");
                s.box(63, 8, 8, 8, vent() ? 0xC08010 : Gy, "VENT", "k_vent");
                s.box(83, 24, 15, 14, passed ? 0x2A8A50 : outFree() == 0 ? 0xC03020 : Gy, "CERT/" + made, "certify");
                for (double x : new double[]{15, 29, 45, 61, 81}) s.pipe(x, 32, x + 2, 32, 0x707880, stage > 0);
                s.pipe(35, 20, 35, 26, 0xD06020, driving);
                s.bar("STAGE", stage, 7, G, STAGE[stage]);
                s.bar("PRESSURE", p, Math.max(1, 1.2 * ptb), relief || bulged ? R : holding ? Pg.PURPLE : G, String.format(Locale.ROOT, "%.1f / %.1f bar", p, ptb));
                s.bar("PLATE RACK", platesAvail(), 16, platesAvail() == 0 ? Am : G, platesAvail() + " plates");
                s.bar("STOCK BIN", count(1, TileBoilerShop::ferrous), 64, G, count(1, TileBoilerShop::ferrous) + " ingots, " + count(1, TileBoilerShop::copper) + " copper");
                s.button("newjob", "NEW JOB", Pg.GREEN).button("k_run", "RUN", runKey() ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER).button("scrap", "SCRAP", Pg.RED);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Boiler shop " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %s %d mm %d bar · %.1f bar · leaks marked %d · made %d", STAGE[stage], SIZE[jSize], jThk, jPress, p, leaks.stream().filter(l -> l.found).count(), made);
    }
    @Override public int wiredLamp() { return !live() ? 3 : bulged || relief || outFree() == 0 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("stage", STAGE[stage]); m.put("pressureBar", p); m.put("testBar", pt()); m.put("rivets", rivDone); m.put("boilers", made); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        int[] iv = {stage, serial, jSize, jThk, jPress, jJoint, jFbox, jPitch, course, plateCredit, rivCredit, tubeCredit, stayCredit, passes, autoLeft, passT, pbendT, fbT,
                rivTotal, rivDone, loose, burnt, tubeTotal, insT, tubesIn, tubesExp, walkT, rwT, drainT, holdT, tests, made, scrapped, fillT};
        t.setIntArray("iv", iv);
        t.setDouble("ys", ys); t.setDouble("uts", uts); t.setDouble("ysNom", ysNom); t.setString("grade", grade); t.setDouble("depth", depth); t.setDouble("forgeT", forgeT);
        for (int i = 0; i < 4; i++) { t.setDouble("kp" + i, kp[i]); t.setDouble("err" + i, err[i]); t.setBoolean("pb" + i, prebent[i]); }
        t.setDouble("fillL", fillL); t.setDouble("air", airFrac); t.setDouble("p", p); t.setDouble("p0", pHold0); t.setDouble("peak", peakP);
        int fl = 0; boolean[] bs = {driving, expanding, fbDone, pumping, holding, holdDone, bulged, relief, voidIso, passed, staysSpawned, needPlate};
        for (int i = 0; i < bs.length; i++) if (bs[i]) fl |= 1 << i;
        t.setInteger("fl", fl);
        t.setString("result", result);
        StringBuilder b = new StringBuilder();
        for (Leak l : leaks) b.append(l.enc()).append(';');
        t.setString("leaks", b.toString());
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        int[] iv = t.getIntArray("iv");
        if (iv.length >= 34) {
            int k = 0;
            stage = iv[k++]; serial = iv[k++]; jSize = Math.floorMod(iv[k++], 3); jThk = iv[k++]; jPress = iv[k++]; jJoint = Math.floorMod(iv[k++], 3); jFbox = Math.floorMod(iv[k++], 2); jPitch = iv[k++];
            course = iv[k++]; plateCredit = iv[k++]; rivCredit = iv[k++]; tubeCredit = iv[k++]; stayCredit = iv[k++]; passes = iv[k++]; autoLeft = iv[k++]; passT = iv[k++]; pbendT = iv[k++]; fbT = iv[k++];
            rivTotal = iv[k++]; rivDone = iv[k++]; loose = iv[k++]; burnt = iv[k++]; tubeTotal = iv[k++]; insT = iv[k++]; tubesIn = iv[k++]; tubesExp = iv[k++]; walkT = iv[k++]; rwT = iv[k++]; drainT = iv[k++];
            holdT = iv[k++]; tests = iv[k++]; made = iv[k++]; scrapped = iv[k++]; fillT = iv[k];
            stage = Math.max(0, Math.min(7, stage)); course = Math.max(0, Math.min(3, course));
            if (jThk <= 0) jThk = 16; if (jPress <= 0) jPress = 14; if (jPitch <= 0) jPitch = 100;
        }
        ys = t.hasKey("ys") ? t.getDouble("ys") : 275; uts = t.hasKey("uts") ? t.getDouble("uts") : 430; ysNom = t.hasKey("ysNom") ? t.getDouble("ysNom") : 275;
        grade = t.hasKey("grade") ? t.getString("grade") : "S275 UNCERT"; depth = t.getDouble("depth"); forgeT = t.hasKey("forgeT") ? t.getDouble("forgeT") : 20;
        for (int i = 0; i < 4; i++) { kp[i] = t.getDouble("kp" + i); err[i] = t.getDouble("err" + i); prebent[i] = t.getBoolean("pb" + i); }
        fillL = t.getDouble("fillL"); airFrac = t.getDouble("air"); p = t.getDouble("p"); pHold0 = t.getDouble("p0"); peakP = t.getDouble("peak");
        int fl = t.getInteger("fl");
        driving = (fl & 1) != 0; expanding = (fl & 2) != 0; fbDone = (fl & 4) != 0; pumping = (fl & 8) != 0; holding = (fl & 16) != 0; holdDone = (fl & 32) != 0;
        bulged = (fl & 64) != 0; relief = (fl & 128) != 0; voidIso = (fl & 256) != 0; passed = (fl & 512) != 0; staysSpawned = (fl & 1024) != 0; needPlate = (fl & 2048) != 0;
        result = t.getString("result");
        leaks.clear();
        for (String s : t.getString("leaks").split(";")) if (!s.isEmpty()) { try { Leak l = Leak.dec(s); if (l != null) leaks.add(l); } catch (RuntimeException ignored) { } }
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        // springback: an elastic-only bend leaves the plate flat; a deep bend keeps most of it; stiffer = more springback
        if (kSpring(kYield(275, 16) * 0.9, 275, 16) != 0) bad.add("an elastic bend left a set");
        double k = 1.6, kf = kSpring(k, 275, 16);
        if (kf <= 0 || kf >= k) bad.add("springback out of range");
        if (kSpring(k, 355, 16) >= kf) bad.add("a stronger plate does not spring back more");
        // R 750 at 16 mm S275: loaded R ~630 mm, ~190 mm depression (a real 3-roll machine's setting)
        double d = depthFor(2 / 1.5, 275, 16);
        if (d < 0.12 || d > 0.26) bad.add(String.format(Locale.ROOT, "depth for R750 = %.0f mm (120-260 expected)", d * 1000));
        if (Math.abs(kSpring(kLoaded(d), 275, 16) - 2 / 1.5) > 1e-4) bad.add("depthFor does not invert the springback");
        double f = rollForce(kLoaded(d), 275, 16);
        if (f < 80 || f > 300) bad.add(String.format(Locale.ROOT, "roll force %.0f kN (80-300 expected)", f));
        if (rollForce(kLoaded(d), 355, 20) > ROLL_CAP_KN) bad.add("the rolls can't bend the thickest standard plate");
        // MAWP: S275 16 mm triple butt on a 1500 mm barrel ~ 17-18 bar; stays at 100 mm ~ 21 bar
        double m = mawp(430, 16, 0.87, 1.5);
        if (Math.abs(m - 17.7) > 0.5) bad.add(String.format(Locale.ROOT, "MAWP %.1f bar (17.7 expected)", m));
        if (Math.abs(stayMawp(100) - 21.3) > 0.5) bad.add(String.format(Locale.ROOT, "stay MAWP %.1f bar (21.3 expected)", stayMawp(100)));
        if (plateMawp(0, 120) >= plateMawp(0, 90)) bad.add("wider stay pitch does not weaken the flat plate");
        // the standard design (MEDIUM 16 mm BUTT3 14 bar, stays 100) holds its test without yield
        if (seamStress(21, 1.5, 16, 0.87) > 275) bad.add("the default design bulges at its own test");
        // rivets: hot = soft; 450 kN closes a 1050 °C rivet with margin, 200 kN does not close an 850 °C one
        if (rivetFlow(1050) >= rivetFlow(850)) bad.add("rivet flow stress does not fall with heat");
        if (RIVP[3] * CYL_KN_PER_BAR < 1.1 * rivetNeed(1050) || 100 * CYL_KN_PER_BAR > rivetNeed(850)) bad.add("riveter force vs rivet need");
        // hydro: no leaks = no decay; a 0.5 L/min leak in 7000 L drops ~0.86 bar a minute
        List<Leak> none = new ArrayList<>();
        if (leakFlow(none, 21, 21) != 0) bad.add("leak flow with no leaks");
        List<Leak> one = new ArrayList<>(); one.add(new Leak('R', 0, 1, 0.5, 0.2, false));
        double rate = kEff(0, 21) / 7000 * leakFlow(one, 21, 21);
        if (Math.abs(rate - 0.857) > 0.05) bad.add(String.format(Locale.ROOT, "decay %.2f bar/min (0.86 expected)", rate));
        if (leakFlow(one, 3, 21) != 0) bad.add("a leak open below its opening pressure");
        if (kEff(0.05, 10) > 500) bad.add("trapped air does not soften the test");
        Leak x = Leak.dec(new Leak('T', 1, 104, 0.15, 0.7, true).enc());
        if (x == null || x.type != 'T' || x.idx != 104 || !x.replace) bad.add("leak record round trip");
        return bad;
    }
}
