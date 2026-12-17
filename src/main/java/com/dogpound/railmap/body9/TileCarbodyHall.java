package com.dogpound.railmap.body9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.qm8.Cert;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Carbody Welding Hall (batch 9 #7): a body-in-white line for coaches, goods wagons and locomotive cabs, in one 3-wide bay.
 * <ul>
 *   <li>UNDERFRAME JIG: sole bars, bolsters and cross-members MIG-welded in a clamped jig with a PRE-CAMBER (0-40 mm) -
 *   the finished body sags under its own weight and the weld shrinkage, so the jig bows it up first.</li>
 *   <li>SIDEWALL / ROOF / END-WALL JIGS + 4 SPOT-WELD ROBOTS: every spot is a real resistance weld - heat Q = I²·R·t with the
 *   contact resistance falling with electrode force (R ∝ F^-½), current density falling as the copper tips mushroom
 *   ((6 mm / tip)²; zinc on galvanized sheet and aluminium wear them fast). The nugget grows with √(Q - Q0) up to
 *   5.5·√t; under 4·√t (AWS D8.9) it is UNDERSIZE; power past what the force holds (or far too much heat) is
 *   EXPULSION - a splash and a hole. TIP DRESS reshapes the caps (20 dresses, then new caps: a copper ingot); the
 *   current STEPPER raises the current as they wear. Aluminium needs 2-3x the current.</li>
 *   <li>BODY-IN-WHITE FRAMING JIG: the panels go onto the underframe; the weld SEQUENCE (BALANCED / ONE-SIDE / SKIP) and
 *   the clamps decide the distortion; SEAM SEALER (rubber seals) goes into the roof and side seams.</li>
 *   <li>CMM DIMENSIONAL CHECK: length ±5, width ±3, diagonal difference ≤ 6, twist ≤ 3 mm, camber on target ±4.
 *   STRAIGHTEN (flame straightening) takes out most of the worst deviation.</li>
 *   <li>MONSOON WATER-TIGHTNESS TEST: spray at 2-6 L/m²·min for 5-15 min; leaks (unsealed seams, expulsion holes,
 *   weak spots in the roof) show wet - INSPECT inside with a lamp, SEAL what is marked, spray again. The spec test is
 *   ≥ 4 L/m²·min for ≥ 10 min with nothing found.</li>
 *   <li>RELEASE: the Carbody Shell with its record (serial, dimensions, spot statistics, tests, inspector, date) - the
 *   Locomotive Works takes it (Body9Config) and the paint shop paints it.</li>
 * </ul>
 * 12 V + 480 V 3φ (the weld transformers are a heavy pulsed load: ~ 150 kVA a gun).
 */
public class TileCarbodyHall extends Shape8Tile {
    static final String[] TYPE = {"COACH", "WAGON", "CAB"};
    static final double[] L_M = {23.5, 14.0, 4.2};
    static final int[] UF_PLATES = {8, 5, 2}, SHEETS = {16, 10, 4}, SEALS = {6, 4, 2}, UF_T = {240, 160, 60}, FR_T = {300, 200, 80};
    static final int[][] SPOTS = {{1600, 1600, 1400, 300, 300}, {900, 900, 800, 250, 250}, {300, 300, 250, 200, 200}};
    static final String[] PANEL = {"SIDEWALL L", "SIDEWALL R", "ROOF", "END A", "END B"};
    static final double[][] T_MM = {{1.5, 2.0, 3.0}, {2.0, 2.5, 3.0}};               // steel / aluminium sheet by type
    static final String[] MAT = {"STEEL", "ALUMINIUM"};
    static final int[] KA = {8, 9, 10, 11, 12, 14, 18, 22, 26, 30}, CYC = {6, 8, 10, 12, 15, 20}, CAMBER = {0, 5, 10, 15, 20, 25, 30, 35, 40}, SPRAY = {2, 4, 6}, WDUR = {5, 10, 15};
    static final double[] KN = {2.0, 2.5, 3.0, 3.5, 4.0, 5.0};
    static final String[] SEQ = {"BALANCED", "ONE-SIDE", "SKIP"};
    static final double[] SEQ_H = {1.0, 1.6, 0.75};
    static final double[] SAG = {10, 6, 0}, CAMB_TGT = {8, 4, 0};
    static final String[] STAGE = {"IDLE", "UNDERFRAME", "PANELS", "FRAMING", "DIMENSIONS", "WATER TEST", "RELEASE"};
    static final double TIP0 = 6.0, LEN_TOL = 5, WID_TOL = 3, DIAG_TOL = 6, TWIST_TOL = 3, CAMB_TOL = 4;

    // ---- the job (saved) ----------------------------------------------------------------------------------------------
    int stage, serial, jType, jMat, jCamber, made;
    int ufT, frT, panel, measT, strT, sprayT, inspT, sealT, dressT, dresses, capSets = 1;
    final int[] done = new int[5], good = new int[5], under = new int[5], expel = new int[5];
    double tip = TIP0, lastNug, lastQ, minNug;
    boolean robots, galv, measured, sprayFull, sealed, ufHot, frHot;
    double h = 1, devLen, devWid, diag, twist, camber;
    int straightens, sprays;
    String sheetGrade = "";
    final List<Leak> leaks = new ArrayList<>();
    // ---- live ---------------------------------------------------------------------------------------------------------
    final Trend tNug = new Trend(240), tTip = new Trend(240), tKa = new Trend(240);
    int recentExp, recentUnder;

    /** a leak: S seam (panel), P spot hole (panel, spot no); wet = showed water at the spray; found = marked inside */
    static final class Leak {
        char type; int panel, idx; boolean wet, found;
        Leak(char type, int panel, int idx) { this.type = type; this.panel = panel; this.idx = idx; }
        String enc() { return type + "," + panel + "," + idx + "," + (wet ? 1 : 0) + "," + (found ? 1 : 0); }
        static Leak dec(String s) {
            String[] a = s.split(",");
            if (a.length < 5) return null;
            Leak l = new Leak(a[0].charAt(0), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
            l.wet = a[3].equals("1"); l.found = a[4].equals("1");
            return l;
        }
    }

    public TileCarbodyHall() {
        super(new Supply(Elec.Level.AC480), new String[]{"Steel rack (plates)", "Sheet rack (galvanized / cold-rolled / aluminium sheet)", "Consumables (rubber seals = sealant, copper = electrode caps)", "Carbody shells"},
                new int[]{18, 27, 9, 4}, new boolean[]{true, true, true});
        for (String[] d : new String[][]{{"s_ka", "2"}, {"s_cyc", "3"}, {"s_kn", "2"}, {"s_camber", "4"}, {"s_seq", "0"}, {"s_spray", "1"}, {"s_wdur", "1"}, {"k_clamp", "1"}, {"k_step", "1"}, {"s_sealer", "1"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) {
        if (Cert.rejected(s)) return false;
        return k == 0 ? plate(s) : k == 1 ? sheet(s) || alu(s) : k == 2 && (seal(s) || ore(s, "ingotCopper"));
    }
    static boolean sheet(ItemStack s) { return ore(s, "plateGalvanized", "plateSteelCold", "plateTinplate", "sheetSteel", "plateSteel", "plateIron"); }
    static boolean galvSheet(ItemStack s) { return ore(s, "plateGalvanized"); }
    static boolean alu(ItemStack s) { return ore(s, "plateAluminum", "plateAluminium", "sheetAluminum", "sheetAluminium", "ingotAluminum", "ingotAluminium"); }
    static boolean seal(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == ItemPart.Part.SEAL || ore(s, "slimeball"); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    boolean clamp() { return ctl.get("k_clamp") == 1; }
    boolean stepper() { return ctl.get("k_step") == 1; }
    boolean ok() { return live() && runKey() && !estop() && !dcsEsd; }
    double tMm() { return T_MM[jMat][jType]; }
    int spotsTotal() { int n = 0; for (int x : SPOTS[jType]) n += x; return n; }
    int spotsDone() { int n = 0; for (int x : done) n += x; return n; }

    // ---- the physics (static: the self-test runs them) ----------------------------------------------------------------
    /** contact resistance (Ω) at electrode force kN */
    static double resist(int mat, double kn) { return (mat == 0 ? 100e-6 : 30e-6) * Math.sqrt(3.0 / kn); }
    /** heat into the spot (J): current kA, weld cycles (60 Hz), force kN, tip diameter mm, stepper on */
    static double heat(int mat, double ka, int cyc, double kn, double tipMm, boolean step) {
        double i = ka * 1000 * (step ? tipMm / TIP0 : 1), j = Math.pow(TIP0 / tipMm, 2);
        return i * i * resist(mat, kn) * (cyc / 60.0) * j;
    }
    /** power density figure (W) the force must hold the molten nugget against */
    static double power(int mat, double ka, double kn, double tipMm, boolean step) {
        double i = ka * 1000 * (step ? tipMm / TIP0 : 1);
        return i * i * resist(mat, kn) * Math.pow(TIP0 / tipMm, 2);
    }
    static double pExp(int mat, double kn) { return (mat == 0 ? 11000 : 30000) * kn / 3.0; }
    static double q0(int mat, double t) { return mat == 0 ? 600 * t / 1.5 : 1500 * t / 2; }
    static double qRef(int mat, double t) { return mat == 0 ? 1600 * t / 1.5 : 4000 * t / 2; }
    /** nugget diameter (mm) from the heat; 0 = no fusion (stuck / cold weld) */
    static double nugget(int mat, double t, double q) {
        double f = (q - q0(mat, t)) / (qRef(mat, t) - q0(mat, t));
        return f <= 0 ? 0 : 5.5 * Math.sqrt(t) * Math.sqrt(Math.min(1.6, f));
    }
    static double minNugget(double t) { return 4 * Math.sqrt(t); }
    /** 0 good, 1 undersize, 2 expulsion */
    static int spot(int mat, double t, double ka, int cyc, double kn, double tipMm, boolean step, double scatter) {
        double q = heat(mat, ka, cyc, kn, tipMm, step) * scatter;
        if (power(mat, ka, kn, tipMm, step) * scatter > pExp(mat, kn) || q > 1.8 * qRef(mat, t)) return 2;
        return nugget(mat, t, q) < minNugget(t) ? 1 : 0;
    }
    /** tip growth per spot (mm): bare steel, galvanized (zinc alloys into the copper), aluminium */
    static double wear(int mat, boolean galv) { return mat == 1 ? 0.004 : galv ? 0.0012 : 0.0004; }

    // ---- once a second -------------------------------------------------------------------------------------------------
    @Override protected double watts() {
        if (!live()) return 0;
        double w = 12_000;
        if (ufT > 0 || frT > 0) w += 45_000;                                  // MIG sets, jig hydraulics
        if (robots) w += 4 * 150_000 * 0.25;                                  // 4 guns at ~25 % duty
        if (sprayT > 0) w += 30_000;                                          // monsoon pumps
        if (strT > 0) w += 5_000;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double sp = Body9Config.carbodySpeedup;
        boolean go = ok();
        if (!go && robots) { robots = false; event("ROBOTS STOPPED: " + (!on ? "supply / 12 V lost" : estop() ? "E-STOP" : dcsEsd ? "DCS FACTORY ESD" : "RUN key off")); }
        recentExp = Math.max(0, recentExp - 1); recentUnder = Math.max(0, recentUnder - 1);
        if (ufT > 0 && go && --ufT == 0) { ufHot = true; stage = 2; panel = 0; event("UNDERFRAME welded in the jig (pre-camber " + jCamber + " mm" + (clamp() ? "" : ", UNCLAMPED") + ") - panels next"); }
        if (dressT > 0 && --dressT == 0) { tip = TIP0; event(String.format(Locale.ROOT, "TIPS DRESSED (%d / 20 on this cap set)", dresses)); }
        if (robots && go && stage == 2) robotWeld(sp);
        if (frT > 0 && go && --frT == 0) frame();
        if (measT > 0 && --measT == 0) { measured = true; event(dimLine()); }
        if (strT > 0 && go && --strT == 0) straighten();
        if (sprayT > 0 && go) sprayTick(sp);
        if (inspT > 0 && --inspT == 0) inspect();
        if (sealT > 0 && go && --sealT == 0) sealOne();
        if (ctl.get("k_eject") == 1 && on) eject();
        tTip.add((float) tip); tKa.add((float) KA[ix("s_ka", KA.length)]);
        alarms(on);
        panel(on);
    }

    void robotWeld(double sp) {
        int n = Math.max(1, (int) Math.round(3.2 * sp));
        double ka = KA[ix("s_ka", KA.length)], kn = KN[ix("s_kn", KN.length)];
        int cyc = CYC[ix("s_cyc", CYC.length)];
        double t = tMm();
        double nsum = 0; int nn = 0;
        for (int k = 0; k < n && panel < 5; k++) {
            double sc = 1 + world.rand.nextGaussian() * 0.06;
            int r = spot(jMat, t, ka, cyc, kn, tip, stepper(), sc);
            double nug = r == 2 ? 0 : nugget(jMat, t, heat(jMat, ka, cyc, kn, tip, stepper()) * sc);
            done[panel]++;
            if (r == 0) good[panel]++;
            else if (r == 1) { under[panel]++; recentUnder = 3; if (panel == 2 && Body9Config.defects && world.rand.nextDouble() < 0.01) addLeak(new Leak('P', panel, done[panel])); }
            else { expel[panel]++; recentExp = 3; if (Body9Config.defects && world.rand.nextDouble() < (panel == 2 ? 0.15 : 0.08)) addLeak(new Leak('P', panel, done[panel])); }
            if (r != 2) { nsum += nug; nn++; }
            tip += wear(jMat, galv);
            if (done[panel] >= SPOTS[jType][panel]) {
                event(String.format(Locale.ROOT, "%s done: %d spots, %d good, %d undersize, %d expulsion", PANEL[panel], done[panel], good[panel], under[panel], expel[panel]));
                panel++;
            }
        }
        if (nn > 0) { lastNug = nsum / nn; tNug.add((float) lastNug); }
        lastQ = heat(jMat, ka, cyc, kn, tip, stepper());
        if (world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, recentExp > 0 ? "grid.arc_crack" : "machine.servo", 0.5f, 1.3f);
        if (panel >= 5) { robots = false; stage = 3; event("ALL PANELS SPOT-WELDED - into the framing jig (FRAME)"); }
    }

    void addLeak(Leak l) { if (leaks.size() < 64) leaks.add(l); }

    String startFrame(EntityPlayer p) {
        if (stage != 3) return "§7Not at framing (" + STAGE[stage] + ")";
        if (frT > 0) return "§eFraming in progress";
        int need = SEALS[jType];
        boolean sealer = ctl.get("s_sealer") == 1;
        int got = 0;
        if (sealer) for (int i = 0; i < need && !take(2, TileCarbodyHall::seal, 1).isEmpty(); i++) got++;
        sealed = sealer && got >= need;
        if (Body9Config.defects) {
            int unsealed = sealer ? need - got : need;
            for (int i = 0; i < unsealed * 3; i++) addLeak(new Leak('S', world.rand.nextBoolean() ? 2 : world.rand.nextInt(5), 1 + world.rand.nextInt(Math.max(1, (int) L_M[jType] * 2))));
        }
        frT = Math.max(2, (int) Math.round(FR_T[jType] / Body9Config.carbodySpeedup));
        h = SEQ_H[ix("s_seq", 3)] * (clamp() ? 1 : 2);
        event("FRAMING: panels onto the underframe, " + SEQ[ix("s_seq", 3)] + " sequence" + (clamp() ? "" : ", UNCLAMPED") + ", seam sealer " + (sealed ? "in" : sealer ? "SHORT (" + got + "/" + need + " seals)" : "OFF") + " (" + who(p) + ")");
        PackSounds.play(world, pos, "machine.welding", 0.8f, 1f);
        return "§bFraming the body-in-white (" + frT + " s)";
    }

    void frame() {
        frHot = true;
        double hh = h, len = L_M[jType] / 23.5;
        int und = 0; for (int x : under) und += x;
        double weak = (double) und / Math.max(1, spotsTotal());
        devLen = world.rand.nextGaussian() * 1.5 * hh * Math.max(0.4, len);
        devWid = world.rand.nextGaussian() * 1.0 * hh;
        diag = Math.abs(world.rand.nextGaussian() * 2.5 * hh * (ix("s_seq", 3) == 1 ? 2 : 1));
        twist = Math.abs(world.rand.nextGaussian() * 1.0 * hh);
        camber = jCamber - predictedSag() - weak * 20 * len + world.rand.nextGaussian() * 1.2 * hh;
        stage = 4; measured = false;
        event("BODY-IN-WHITE FRAMED - onto the CMM (MEASURE)");
    }

    /** how much the body drops off the jig's pre-camber: own weight (aluminium is softer) + weld shrinkage */
    double predictedSag() { return SAG[jType] * (jMat == 1 ? 1.5 : 1) + 2 * SEQ_H[ix("s_seq", 3)] * (clamp() ? 1 : 2) * L_M[jType] / 23.5; }

    boolean dimsOk() { return Math.abs(devLen) <= LEN_TOL && Math.abs(devWid) <= WID_TOL && diag <= DIAG_TOL && twist <= TWIST_TOL && Math.abs(camber - CAMB_TGT[jType]) <= CAMB_TOL; }

    String dimLine() {
        return String.format(Locale.ROOT, "CMM: length %+.1f, width %+.1f, diagonal diff %.1f, twist %.1f, camber %+.1f (target %+.0f) mm - %s",
                devLen, devWid, diag, twist, camber, CAMB_TGT[jType], dimsOk() ? "IN TOLERANCE" : "OUT OF TOLERANCE");
    }

    void straighten() {
        straightens++;
        double[] r = {Math.abs(devLen) / LEN_TOL, Math.abs(devWid) / WID_TOL, diag / DIAG_TOL, twist / TWIST_TOL, Math.abs(camber - CAMB_TGT[jType]) / CAMB_TOL};
        int w = 0; for (int i = 1; i < 5; i++) if (r[i] > r[w]) w = i;
        double k = 0.35 + world.rand.nextDouble() * 0.15;                      // what is left after the heat spots
        switch (w) {
            case 0 -> devLen *= k;
            case 1 -> devWid *= k;
            case 2 -> diag *= k;
            case 3 -> twist *= k;
            default -> camber = CAMB_TGT[jType] + (camber - CAMB_TGT[jType]) * k;
        }
        measured = false;
        event("FLAME STRAIGHTENED the " + new String[]{"length", "width", "diagonal", "twist", "camber"}[w] + " - MEASURE again");
    }

    void sprayTick(double sp) {
        double rate = SPRAY[ix("s_spray", SPRAY.length)];
        double pDetect = 1 - Math.exp(-rate / 3.0 * sp / 60);                // per real-minute chance a leak shows wet, by spray rate
        for (Leak l : leaks) if (!l.wet && world.rand.nextDouble() < pDetect) l.wet = true;
        if (world.getTotalWorldTime() % 60 < 20) PackSounds.play(world, pos, "machine.wash", 0.5f, 1f);
        if (--sprayT == 0) {
            sprays++;
            sprayFull = rate >= 4 && WDUR[ix("s_wdur", WDUR.length)] >= 10;
            long wet = leaks.stream().filter(l -> l.wet).count();
            event(String.format(Locale.ROOT, "MONSOON TEST %d done: %d L/m²·min for %d min%s - INSPECT inside", sprays, (int) rate, WDUR[ix("s_wdur", WDUR.length)], sprayFull ? "" : " (below the spec: 4 L/m²·min, 10 min)"));
            if (wet > 0) PackSounds.play(world, pos, "machine.bubbles", 0.6f, 1f);
        }
    }

    void inspect() {
        int f = 0;
        for (Leak l : leaks) if (l.wet && !l.found && world.rand.nextDouble() < 0.9) { l.found = true; f++; }
        long seen = leaks.stream().filter(l -> l.found).count();
        event("INSPECTION inside with a lamp: " + f + " new leaks marked, " + seen + " marked in all");
    }

    void sealOne() {
        Leak l = null;
        for (Leak x : leaks) if (x.found) { l = x; break; }
        if (l == null) { event("SEALING complete - SPRAY again"); return; }
        if (world.rand.nextInt(3) == 0 && take(2, TileCarbodyHall::seal, 1).isEmpty()) { event("SEALING HELD - no sealant (rubber seals) in the consumables bin"); return; }
        leaks.remove(l);
        note("SEALED " + leakName(l));
        sprayFull = false;
        if (leaks.stream().anyMatch(x -> x.found)) sealT = Math.max(1, (int) Math.round(20 / Body9Config.carbodySpeedup));
        else event("SEALING complete - SPRAY again");
    }

    String leakName(Leak l) { return (l.type == 'S' ? PANEL[l.panel] + " SEAM AT " + l.idx / 2.0 + " M" : PANEL[l.panel] + " SPOT " + l.idx + " (EXPULSION HOLE)"); }

    boolean waterOk() { return sprayFull && leaks.stream().noneMatch(l -> l.found || l.wet); }

    String release(EntityPlayer p) {
        if (stage != 5) return "§7Not at release (" + STAGE[stage] + ")";
        if (!waterOk()) return "§cWater test not passed: spray at ≥ 4 L/m²·min for ≥ 10 min, inspect, nothing marked";
        if (sprayT > 0 || inspT > 0) return "§eTest in progress";
        String sn = String.format(Locale.ROOT, "C9-%04d", ++serial + (int) (pos.toLong() & 0xFF) * 100);
        int g = 0, u = 0, e = 0; for (int i = 0; i < 5; i++) { g += good[i]; u += under[i]; e += expel[i]; }
        String date = com.dogpound.railmap.alarm.Recorder.clock(world, world.getTotalWorldTime());
        ItemBody9.Prod pr = new ItemBody9.Prod[]{ItemBody9.Prod.COACH_SHELL, ItemBody9.Prod.WAGON_SHELL, ItemBody9.Prod.CAB_SHELL}[jType];
        ItemStack s = ItemBody9.make(pr, sn, String.format(Locale.ROOT, "✔ Dimensions + water-tightness passed · %s %.1f m", MAT[jMat], L_M[jType]),
                String.format(Locale.ROOT, "%.1f mm %s sheet%s · %d spots: %d good, %d undersize, %d expulsion", tMm(), MAT[jMat].toLowerCase(Locale.ROOT), galv ? " (galvanized)" : "", g + u + e, g, u, e),
                String.format(Locale.ROOT, "L %+.1f W %+.1f diag %.1f twist %.1f camber %+.1f mm · %d straightening(s)", devLen, devWid, diag, twist, camber, straightens),
                String.format(Locale.ROOT, "Seam sealer %s · %d monsoon test(s) at %d L/m²·min", sealed ? "in" : "short", sprays, SPRAY[ix("s_spray", SPRAY.length)]),
                "Inspector " + who(p) + " · " + date + " · carbody hall " + tag());
        if (!give(s)) return "§cThe shell bay is full";
        made++;
        event("RELEASED " + pr.label + " " + sn + " (" + who(p) + ")");
        PackSounds.play(world, pos, "grid.breaker_close", 1f, 1.2f);
        resetJob();
        return "§a" + pr.label + " " + sn + " released - in the shell bay (paint it in the paint shop)";
    }

    void resetJob() {
        stage = 0; panel = 0; ufT = frT = measT = strT = sprayT = inspT = sealT = 0;
        Arrays.fill(done, 0); Arrays.fill(good, 0); Arrays.fill(under, 0); Arrays.fill(expel, 0);
        robots = measured = sprayFull = sealed = ufHot = frHot = false;
        devLen = devWid = diag = twist = camber = 0; straightens = sprays = 0; leaks.clear();
    }

    String newBody(EntityPlayer p) {
        if (stage != 0) return "§7A body is in the hall (" + STAGE[stage] + ") - finish it or SCRAP it";
        jType = ix("s_type", 3); jMat = ix("s_mat", 2); jCamber = CAMBER[ix("s_camber", CAMBER.length)];
        int pl = UF_PLATES[jType], sh = SHEETS[jType];
        if (count(0, Shape8Tile::plate) < pl) return "§cThe underframe needs " + pl + " steel plates in the steel rack";
        int have = jMat == 0 ? count(1, TileCarbodyHall::sheet) : count(1, TileCarbodyHall::alu);
        if (have < sh) return "§c" + TYPE[jType] + " panels need " + sh + " " + (jMat == 0 ? "steel sheets (galvanized / cold-rolled / plate)" : "aluminium sheets or ingots") + " in the sheet rack";
        take(0, Shape8Tile::plate, pl);
        galv = jMat == 0 && count(1, TileCarbodyHall::galvSheet) >= sh;
        ItemStack f = take(1, jMat == 0 ? (galv ? TileCarbodyHall::galvSheet : TileCarbodyHall::sheet) : TileCarbodyHall::alu, sh);
        NBTTagCompound c = Cert.get(f);
        sheetGrade = c != null && c.getBoolean("pass") ? c.getString("grade") : "";
        stage = 1; panel = 0;
        ufT = Math.max(2, (int) Math.round(UF_T[jType] / Body9Config.carbodySpeedup));
        event(String.format(Locale.ROOT, "NEW %s BODY (%s, %.1f mm%s): underframe in the jig, pre-camber %d mm (%s)", TYPE[jType], MAT[jMat], tMm(), galv ? " galvanized" : "", jCamber, who(p)));
        PackSounds.play(world, pos, "machine.welding", 0.8f, 0.9f);
        return "§a" + TYPE[jType] + " body started - underframe welding (" + ufT + " s)";
    }

    void trip(String k, AlarmManager.Cat c, AlarmManager.Sev s, String text) { AlarmManager.get(world).raise(world, akey(k), c, s, text, pos, false); event("TRIP " + text); }

    void alarms(boolean on) {
        alarm("tip", on && robots && tip > TIP0 * 1.2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "ELECTRODE TIPS WORN at carbody hall %s: %.2f mm - TIP DRESS (nuggets shrinking)", tag(), tip));
        alarm("exp", on && robots && recentExp > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "SPOT-WELD EXPULSION at carbody hall " + tag() + " - lower the current or raise the electrode force");
        alarm("und", on && robots && recentUnder > 0 && lastNug < minNugget(tMm()), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "UNDERSIZE NUGGETS at carbody hall %s: %.1f mm < %.1f - more current / time, dress the tips", tag(), lastNug, minNugget(tMm())));
        alarm("dims", on && stage == 4 && measured && !dimsOk(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BODY OUT OF TOLERANCE at carbody hall " + tag() + " - STRAIGHTEN");
        alarm("leaks", on && stage == 5 && leaks.stream().anyMatch(l -> l.found), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "WATER LEAKS MARKED in the body at carbody hall " + tag() + " - SEAL");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Carbody hall " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        double t = tMm(), mn = minNugget(t);
        long seen = leaks.stream().filter(l -> l.found).count();
        put("run", on && stage > 0); put("ufl", on && ufT > 0); put("robl", on && robots); put("frml", on && frT > 0); put("cmml", on && measT > 0); put("strl", on && strT > 0);
        put("wetl", on && sprayT > 0); put("insl", on && inspT > 0); put("leakl", on && seen > 0); put("dimok", on && stage >= 4 && measured && dimsOk()); put("dimbad", on && stage == 4 && measured && !dimsOk());
        put("passl", on && stage == 5 && waterOk()); put("tipl", on && tip > TIP0 * 1.2); put("expl", on && recentExp > 0); put("undl", on && recentUnder > 0); put("dressl", on && dressT > 0);
        put("clampl", on && clamp()); put("stepl", on && stepper()); put("seall", on && ctl.get("s_sealer") == 1); put("esdl", powered() && dcsEsd); put("fulll", on && outFree() == 0);
        put("steell", on && jMat == 0); put("alul", on && jMat == 1);
        put("g_ka", (int) Math.round(KA[ix("s_ka", KA.length)] / 30.0 * 100));
        put("g_tip", (int) Math.round(Math.min(100, (tip - TIP0) / (TIP0 * 0.4) * 100)));
        put("g_nug", (int) Math.round(Math.min(100, lastNug / (5.5 * Math.sqrt(t) * 1.3) * 100)));
        put("g_prog", stage == 2 ? spotsDone() * 100 / Math.max(1, spotsTotal()) : stage == 1 ? 100 - ufT * 100 / Math.max(1, (int) Math.round(UF_T[jType] / Body9Config.carbodySpeedup)) : stage >= 4 ? 100 : 0);
        put("g_spray", sprayT > 0 ? SPRAY[ix("s_spray", SPRAY.length)] * 100 / 6 : 0);
        double worst = Math.max(Math.max(Math.abs(devLen) / LEN_TOL, Math.abs(devWid) / WID_TOL), Math.max(Math.max(diag / DIAG_TOL, twist / TWIST_TOL), Math.abs(camber - CAMB_TGT[jType]) / CAMB_TOL));
        put("g_dev", stage >= 4 && measured ? (int) Math.round(Math.min(100, worst * 50)) : 0);
        put("g_camb", stage >= 4 && measured ? (int) Math.round(Math.max(0, Math.min(100, 50 + camber * 1.25))) : 50);
        text("d_msg", msg());
        text("d_stage", STAGE[stage] + (stage == 2 && panel < 5 ? " " + PANEL[panel] : ""));
        text("d_spot", String.format(Locale.ROOT, "%dKA %dCY %.1fKN", KA[ix("s_ka", KA.length)], CYC[ix("s_cyc", CYC.length)], KN[ix("s_kn", KN.length)]));
        text("d_nug", String.format(Locale.ROOT, "NUGGET %.1f MIN %.1f", lastNug, mn));
        text("d_tip", String.format(Locale.ROOT, "TIP %.2fMM DR %d/20", tip, dresses));
        text("d_cnt", "SPOTS " + spotsDone() + "/" + (stage == 0 ? 0 : spotsTotal()));
        text("d_dims", stage >= 4 && measured ? String.format(Locale.ROOT, "L%+.1f W%+.1f D%.1f T%.1f", devLen, devWid, diag, twist) : "CMM --");
        text("d_camb", stage >= 4 && measured ? String.format(Locale.ROOT, "CAMBER %+.1f TGT %+.0f", camber, CAMB_TGT[jType]) : "CAMBER SET " + CAMBER[ix("s_camber", CAMBER.length)]);
        text("d_job", stage == 0 ? "NO BODY" : TYPE[jType] + " " + MAT[jMat] + " " + f1s(t) + "MM");
    }

    String msg() {
        if (!runKey()) return "RUN KEY OFF";
        if (estop()) return "E-STOP";
        if (dcsEsd) return "DCS ESD";
        return switch (stage) {
            case 0 -> "READY - NEW BODY";
            case 1 -> "UNDERFRAME " + ufT + "S";
            case 2 -> robots ? "ROBOTS WELDING" : dressT > 0 ? "TIP DRESSING" : "ROBOTS STOPPED";
            case 3 -> frT > 0 ? "FRAMING " + frT + "S" : "FRAME";
            case 4 -> measT > 0 ? "MEASURING" : strT > 0 ? "STRAIGHTENING" : !measured ? "MEASURE" : dimsOk() ? "ACCEPT DIMS" : "STRAIGHTEN";
            default -> sprayT > 0 ? "SPRAYING " + sprayT + "S" : inspT > 0 ? "INSPECTING" : sealT > 0 ? "SEALING" : waterOk() ? "RELEASE" : "SPRAY / INSPECT";
        };
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { robots = false; event("E-STOP (" + who(p) + ")"); } return estop() ? "§cE-STOP - robots, jigs and booth stop" : "§aE-stop released"; }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zplate": return openStore(p, 0);
            case "zsheet": return openStore(p, 1);
            case "zcons": return openStore(p, 2);
            case "zout": return openStore(p, 3);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (!runKey()) return "§cRUN key is OFF";
        if (estop() || dcsEsd) return "§cE-STOP / factory ESD";
        switch (id) {
            case "newbody": return newBody(p);
            case "robots": {
                if (stage != 2) return "§7No panels in the jigs (" + STAGE[stage] + ")";
                if (dressT > 0) return "§eTips being dressed";
                robots = !robots;
                if (robots) event(String.format(Locale.ROOT, "ROBOTS START %s: %d kA %d cyc %.1f kN, tips %.2f mm, stepper %s (%s)", PANEL[panel], KA[ix("s_ka", KA.length)], CYC[ix("s_cyc", CYC.length)], KN[ix("s_kn", KN.length)], tip, stepper() ? "on" : "off", who(p)));
                return robots ? "§bSpot-weld robots running" : "§eRobots stopped";
            }
            case "dress": {
                if (robots) return "§cStop the robots first";
                if (dressT > 0) return "§7Dressing";
                if (dresses >= 20) {
                    if (take(2, s -> ore(s, "ingotCopper"), 1).isEmpty()) return "§cThe caps are dressed out (20) - new caps need a copper ingot in the consumables bin";
                    dresses = 0; capSets++; event("NEW ELECTRODE CAPS fitted (set " + capSets + ")");
                }
                dresses++; dressT = Math.max(1, (int) Math.round(8 / Body9Config.carbodySpeedup));
                PackSounds.play(world, pos, "machine.lathe", 0.6f, 1.6f);
                return "§bTip dresser cutting the caps back to " + TIP0 + " mm";
            }
            case "frame": return startFrame(p);
            case "measure": {
                if (stage != 4) return "§7Nothing on the CMM (" + STAGE[stage] + ")";
                if (measT > 0 || strT > 0) return "§7Busy";
                measT = Math.max(1, (int) Math.round(30 / Body9Config.carbodySpeedup)); return "§bCMM probing the body (" + measT + " s)";
            }
            case "straight": {
                if (stage != 4) return "§7Nothing to straighten";
                if (!measured) return "§cMEASURE first - the CMM says where to put the heat";
                if (dimsOk()) return "§7In tolerance - ACCEPT";
                if (strT > 0) return "§7Straightening";
                strT = Math.max(1, (int) Math.round(60 / Body9Config.carbodySpeedup)); PackSounds.play(world, pos, "machine.furnace", 0.6f, 1.2f);
                return "§bFlame-straightening the worst deviation (" + strT + " s)";
            }
            case "accdim": {
                if (stage != 4) return "§7Nothing on the CMM";
                if (!measured || !dimsOk()) return "§cNot measured in tolerance";
                stage = 5; event("DIMENSIONS ACCEPTED (" + who(p) + ") - " + dimLine()); return "§aDimensions accepted - into the monsoon booth";
            }
            case "spray": {
                if (stage != 5) return "§7Nothing in the booth (" + STAGE[stage] + ")";
                if (sprayT > 0 || sealT > 0) return "§7Busy";
                sprayT = Math.max(2, (int) Math.round(WDUR[ix("s_wdur", WDUR.length)] * 60 / Body9Config.carbodySpeedup));
                for (Leak l : leaks) l.wet = false;
                sprayFull = false;
                return "§bMonsoon spray " + SPRAY[ix("s_spray", SPRAY.length)] + " L/m²·min for " + WDUR[ix("s_wdur", WDUR.length)] + " min";
            }
            case "inspect": {
                if (stage != 5) return "§7Nothing in the booth";
                if (sprays == 0 || sprayT > 0) return "§cSpray first";
                inspT = 3; return "§bInspector inside the body with a lamp";
            }
            case "seal": {
                if (stage != 5 || leaks.stream().noneMatch(l -> l.found)) return "§7Nothing marked to seal";
                if (sealT > 0 || sprayT > 0) return "§7Busy";
                sealT = 1; return "§bSealing the marked leaks";
            }
            case "release": return release(p);
            case "scrap": {
                if (stage == 0) return "§7No body";
                give(scrapOut(Math.max(1, UF_PLATES[jType] / 2)));
                event("BODY SCRAPPED at " + STAGE[stage] + " (" + who(p) + ")");
                resetJob();
                return "§cBody scrapped - steel scrap in the bay";
            }
            default: return null;
        }
    }

    // ---- the screen ------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer pl, int page) {
        double t = tMm();
        Pg s = new Pg("Carbody Welding Hall " + tag(), (stage == 0 ? "§7IDLE" : "§a" + STAGE[stage]) + (stage == 0 ? "" : " §f" + TYPE[jType] + " " + MAT[jMat]), page,
                "OVERVIEW", "BODY", "SPOT WELD", "DIMENSIONS", "WATER TEST", "LOG");
        int G = Pg.GREEN, Am = Pg.AMBER, R = Pg.RED, Gy = Pg.GREY;
        switch (page) {
            case 1 -> {
                int ty = ix("s_type", 3), ma = ix("s_mat", 2);
                s.line(String.format(Locale.ROOT, "§7Next body: §f%s %s §7%.1f m, %.1f mm sheet, §f%d §7plates + §f%d §7sheets, §f%d §7spots, seam sealer %d seals", TYPE[ty], MAT[ma], L_M[ty], T_MM[ma][ty], UF_PLATES[ty], SHEETS[ty], Arrays.stream(SPOTS[ty]).sum(), SEALS[ty]));
                double sag = SAG[ty] * (ma == 1 ? 1.5 : 1) + 2 * SEQ_H[ix("s_seq", 3)] * (clamp() ? 1 : 2) * L_M[ty] / 23.5;
                s.line(String.format(Locale.ROOT, "§7Camber: target after framing §f%+.0f ±%.0f mm§7; expected drop ~§f%.1f mm §7-> pre-camber the jig ~§f%.0f mm §7(set %d)", CAMB_TGT[ty], CAMB_TOL, sag, CAMB_TGT[ty] + sag, CAMBER[ix("s_camber", CAMBER.length)]));
                s.line(String.format(Locale.ROOT, "§7In the racks: §f%d §7plates, §f%d §7steel sheet (%d galvanized), §f%d §7aluminium, §f%d §7seals, §f%d §7copper", count(0, Shape8Tile::plate), count(1, TileCarbodyHall::sheet), count(1, TileCarbodyHall::galvSheet), count(1, TileCarbodyHall::alu), count(2, TileCarbodyHall::seal), count(2, x -> ore(x, "ingotCopper"))));
                if (stage > 0) s.line(String.format(Locale.ROOT, "§7This body: §f%s %s %.1f mm%s§7, pre-camber %d mm%s", TYPE[jType], MAT[jMat], t, galv ? " galvanized" : "", jCamber, sheetGrade.isEmpty() ? "" : ", sheet cert " + sheetGrade));
                s.button("s_type", "TYPE " + TYPE[ty], Pg.BLUE).button("s_mat", MAT[ma], Pg.PURPLE).button("s_camber", "CAMBER " + CAMBER[ix("s_camber", CAMBER.length)], Pg.GREY)
                        .button("s_seq", SEQ[ix("s_seq", 3)], Pg.GREY).button("k_clamp", "CLAMPS", clamp() ? Pg.GREEN : Pg.GREY).button("s_sealer", "SEALER", ctl.get("s_sealer") == 1 ? Pg.GREEN : Pg.GREY).button("newbody", "NEW BODY", Pg.GREEN);
            }
            case 2 -> {
                double ka = KA[ix("s_ka", KA.length)], kn = KN[ix("s_kn", KN.length)];
                int cyc = CYC[ix("s_cyc", CYC.length)];
                double q = heat(jMat, ka, cyc, kn, tip, stepper()), pw = power(jMat, ka, kn, tip, stepper());
                s.line(String.format(Locale.ROOT, "§7Schedule §f%.0f kA %d cyc %.1f kN §7· R §f%.0f µΩ §7· heat §f%.0f J §7(fusion %.0f, full %.0f) · power §f%.1f kW §7of %.1f before expulsion",
                        ka, cyc, kn, resist(jMat, kn) * 1e6, q, q0(jMat, t), qRef(jMat, t), pw / 1000, pExp(jMat, kn) / 1000));
                s.line(String.format(Locale.ROOT, "§7Nugget now §f%.1f mm §7(min 4√t = %.1f, full 5.5√t = %.1f) · tips §f%.2f mm §7(%d/20 dresses, cap set %d) · stepper %s",
                        nugget(jMat, t, q), minNugget(t), 5.5 * Math.sqrt(t), tip, dresses, capSets, stepper() ? "§aON" : "§7off"));
                for (int i = 0; i < 5; i++) if (stage > 0)
                    s.line(String.format(Locale.ROOT, "%s %-10s §f%4d/%4d §a%4d good §e%3d small §c%3d expel", i == panel && stage == 2 ? "§b>" : "§7 ", PANEL[i], done[i], SPOTS[jType][i], good[i], under[i], expel[i]));
                s.pen("NUGGET mm", 0x60FF60, 0, 10, minNugget(t), tNug.get()).pen("TIP mm", 0xFFB020, 5, 9, Double.NaN, tTip.get()).pen("kA", 0x40C0FF, 0, 32, Double.NaN, tKa.get()).span("last 4 min");
                s.button("robots", robots ? "STOP ROBOTS" : "START ROBOTS", Pg.BLUE).button("s_ka", ka + " KA", Pg.PURPLE).button("s_cyc", cyc + " CYC", Pg.PURPLE).button("s_kn", kn + " KN", Pg.PURPLE)
                        .button("k_step", "STEPPER", stepper() ? Pg.GREEN : Pg.GREY).button("dress", "TIP DRESS", Pg.AMBER);
            }
            case 3 -> {
                if (stage < 4 || !measured) s.line("§7" + (stage < 4 ? "The body is not framed yet." : "Not measured - MEASURE."));
                else {
                    s.line("§7" + dimLine());
                    s.bar("LENGTH", Math.abs(devLen), LEN_TOL * 2, Math.abs(devLen) <= LEN_TOL ? G : R, String.format(Locale.ROOT, "%+.1f mm (±%.0f)", devLen, LEN_TOL));
                    s.bar("WIDTH", Math.abs(devWid), WID_TOL * 2, Math.abs(devWid) <= WID_TOL ? G : R, String.format(Locale.ROOT, "%+.1f mm (±%.0f)", devWid, WID_TOL));
                    s.bar("DIAGONALS", diag, DIAG_TOL * 2, diag <= DIAG_TOL ? G : R, String.format(Locale.ROOT, "%.1f mm (≤%.0f)", diag, DIAG_TOL));
                    s.bar("TWIST", twist, TWIST_TOL * 2, twist <= TWIST_TOL ? G : R, String.format(Locale.ROOT, "%.1f mm (≤%.0f)", twist, TWIST_TOL));
                    s.bar("CAMBER", Math.abs(camber - CAMB_TGT[jType]), CAMB_TOL * 2, Math.abs(camber - CAMB_TGT[jType]) <= CAMB_TOL ? G : R, String.format(Locale.ROOT, "%+.1f mm (target %+.0f ±%.0f)", camber, CAMB_TGT[jType], CAMB_TOL));
                }
                s.line("§7Straightenings on this body: §f" + straightens);
                s.button("frame", "FRAME", Pg.BLUE).button("measure", "MEASURE", Pg.BLUE).button("straight", "STRAIGHTEN", Pg.AMBER).button("accdim", "ACCEPT DIMS", Pg.GREEN);
            }
            case 4 -> {
                long wet = leaks.stream().filter(l -> l.wet).count(), seen = leaks.stream().filter(l -> l.found).count();
                s.line(String.format(Locale.ROOT, "§7Monsoon §f%d L/m²·min §7for §f%d min §7(spec ≥ 4 / ≥ 10) · tests %d · %s", SPRAY[ix("s_spray", SPRAY.length)], WDUR[ix("s_wdur", WDUR.length)], sprays, sprayT > 0 ? "§bSPRAYING " + sprayT + " s" : sprayFull ? "§alast test to spec" : "§7"));
                s.line(String.format(Locale.ROOT, "§7Wet patches seen: §f%d§7, marked: §f%d §7· seam sealer %s", wet, seen, sealed ? "§ain" : "§cshort / off"));
                int n = 0;
                for (Leak l : leaks) if (l.found && n++ < 14) s.line("§c● §f" + leakName(l));
                s.line(waterOk() ? "§aWATER-TIGHT - RELEASE" : "§7Not proven yet");
                s.button("s_spray", SPRAY[ix("s_spray", SPRAY.length)] + " L/M2", Pg.GREY).button("s_wdur", WDUR[ix("s_wdur", WDUR.length)] + " MIN", Pg.GREY).button("spray", "SPRAY", Pg.BLUE)
                        .button("inspect", "INSPECT", Pg.AMBER).button("seal", "SEAL", Pg.PURPLE).button("release", "RELEASE", Pg.GREEN).button("scrap", "SCRAP", Pg.RED);
            }
            case 5 -> logLines(s);
            default -> {
                s.box(1, 28, 16, 12, stage == 1 ? 0x2A70D0 : stage > 1 ? 0x2A8A50 : Gy, "UNDERFRAME", "");
                for (int i = 0; i < 5; i++) s.box(19 + i * 6.2, 10, 5.6, 9, stage == 2 && panel == i ? 0x2A70D0 : stage > 2 || stage == 2 && panel > i ? 0x2A8A50 : Gy, PANEL[i].replace("SIDEWALL ", "SW").replace("END ", "E"), "robots");
                s.box(19, 28, 30, 12, stage == 3 ? 0x2A70D0 : stage > 3 ? 0x2A8A50 : Gy, "FRAMING/" + SEQ[ix("s_seq", 3)], "frame");
                s.box(51, 28, 14, 12, stage == 4 ? measured && !dimsOk() ? 0xC03020 : 0x2A70D0 : stage > 4 ? 0x2A8A50 : Gy, "CMM", "measure");
                s.box(67, 28, 14, 12, stage == 5 ? sprayT > 0 ? 0x20A0C0 : leaks.stream().anyMatch(l -> l.found) ? 0xC08010 : 0x2A70D0 : Gy, "MONSOON", "spray");
                s.box(83, 28, 15, 12, outFree() == 0 ? 0xC03020 : Gy, "SHELLS/" + made, "release");
                for (double x : new double[]{17, 49, 65, 81}) s.pipe(x, 34, x + 2, 34, 0x707880, stage > 0);
                s.pipe(34, 19, 34, 28, 0x707880, stage == 2);
                s.bar("STAGE", stage, 6, G, STAGE[stage]);
                s.bar("SPOTS", spotsDone(), Math.max(1, stage == 0 ? 1 : spotsTotal()), G, spotsDone() + " / " + (stage == 0 ? 0 : spotsTotal()));
                s.bar("NUGGET", lastNug, 5.5 * Math.sqrt(t) * 1.3, lastNug < minNugget(t) ? R : G, String.format(Locale.ROOT, "%.1f mm (min %.1f)", lastNug, minNugget(t)));
                s.bar("TIPS", tip - TIP0, TIP0 * 0.4, tip > TIP0 * 1.2 ? Am : G, String.format(Locale.ROOT, "%.2f mm", tip));
                s.button("newbody", "NEW BODY", Pg.GREEN).button("k_run", "RUN", runKey() ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Carbody hall " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %s %s · spots %d/%d · tips %.2f mm · made %d", STAGE[stage], TYPE[jType], MAT[jMat], spotsDone(), spotsTotal(), tip, made);
    }
    @Override public int wiredLamp() { return !live() ? 3 : outFree() == 0 || stage == 4 && measured && !dimsOk() ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("stage", STAGE[stage]); m.put("spots", spotsDone()); m.put("tipMm", tip); m.put("nuggetMm", lastNug); m.put("shells", made); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setIntArray("iv", new int[]{stage, serial, jType, jMat, jCamber, made, ufT, frT, panel, measT, strT, sprayT, inspT, sealT, dressT, dresses, capSets, straightens, sprays});
        t.setIntArray("done", done); t.setIntArray("good", good); t.setIntArray("under", under); t.setIntArray("expel", expel);
        t.setDouble("tip", tip); t.setDouble("nug", lastNug); t.setDouble("h", h);
        t.setDouble("dl", devLen); t.setDouble("dw", devWid); t.setDouble("dg", diag); t.setDouble("tw", twist); t.setDouble("cb", camber);
        int fl = 0; boolean[] bs = {robots, galv, measured, sprayFull, sealed, ufHot, frHot};
        for (int i = 0; i < bs.length; i++) if (bs[i]) fl |= 1 << i;
        t.setInteger("fl", fl);
        t.setString("sg", sheetGrade);
        StringBuilder b = new StringBuilder();
        for (Leak l : leaks) b.append(l.enc()).append(';');
        t.setString("leaks", b.toString());
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        int[] iv = t.getIntArray("iv");
        if (iv.length >= 19) {
            int k = 0;
            stage = Math.max(0, Math.min(6, iv[k++])); serial = iv[k++]; jType = Math.floorMod(iv[k++], 3); jMat = Math.floorMod(iv[k++], 2); jCamber = iv[k++]; made = iv[k++];
            ufT = iv[k++]; frT = iv[k++]; panel = Math.max(0, Math.min(5, iv[k++])); measT = iv[k++]; strT = iv[k++]; sprayT = iv[k++]; inspT = iv[k++]; sealT = iv[k++]; dressT = iv[k++];
            dresses = iv[k++]; capSets = Math.max(1, iv[k++]); straightens = iv[k++]; sprays = iv[k];
        }
        copy(t.getIntArray("done"), done); copy(t.getIntArray("good"), good); copy(t.getIntArray("under"), under); copy(t.getIntArray("expel"), expel);
        tip = t.hasKey("tip") ? t.getDouble("tip") : TIP0; lastNug = t.getDouble("nug"); h = t.hasKey("h") ? t.getDouble("h") : 1;
        devLen = t.getDouble("dl"); devWid = t.getDouble("dw"); diag = t.getDouble("dg"); twist = t.getDouble("tw"); camber = t.getDouble("cb");
        int fl = t.getInteger("fl");
        robots = (fl & 1) != 0; galv = (fl & 2) != 0; measured = (fl & 4) != 0; sprayFull = (fl & 8) != 0; sealed = (fl & 16) != 0; ufHot = (fl & 32) != 0; frHot = (fl & 64) != 0;
        sheetGrade = t.getString("sg");
        leaks.clear();
        for (String s : t.getString("leaks").split(";")) if (!s.isEmpty()) { try { Leak l = Leak.dec(s); if (l != null) leaks.add(l); } catch (RuntimeException ignored) { } }
    }
    static void copy(int[] from, int[] to) { for (int i = 0; i < Math.min(from.length, to.length); i++) to[i] = from[i]; }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        // the default schedule (10 kA, 12 cyc, 3 kN) on new tips makes a good nugget on 1.5 mm steel; on 2 mm aluminium it does not
        if (spot(0, 1.5, 10, 12, 3.0, TIP0, true, 1) != 0) bad.add(String.format(Locale.ROOT, "default steel schedule is not good: nugget %.1f mm", nugget(0, 1.5, heat(0, 10, 12, 3.0, TIP0, true))));
        if (spot(1, 2.0, 10, 12, 3.0, TIP0, true, 1) == 0) bad.add("aluminium welds at steel current");
        if (spot(1, 2.0, 26, 10, 3.0, TIP0, true, 1) != 0) bad.add("aluminium schedule 26 kA / 10 cyc / 3 kN is not good");
        // more force = less contact resistance and more expulsion margin; too much current expels
        if (resist(0, 4) >= resist(0, 2)) bad.add("contact resistance does not fall with force");
        if (spot(0, 1.5, 14, 12, 2.0, TIP0, true, 1) != 2) bad.add("14 kA at 2 kN does not expel");
        // worn tips without the stepper make undersize nuggets; with the stepper the current follows the tip
        double worn = TIP0 * 1.4;
        if (spot(0, 1.5, 10, 12, 3.0, worn, false, 1) != 1) bad.add("worn tips without the stepper still weld full size");
        if (nugget(0, 1.5, heat(0, 10, 12, 3.0, worn, true)) <= nugget(0, 1.5, heat(0, 10, 12, 3.0, worn, false))) bad.add("the stepper does not help worn tips");
        // nugget limits: 4√t at 1.5 mm = 4.9 mm, full 6.7 mm
        if (Math.abs(minNugget(1.5) - 4.90) > 0.01) bad.add("min nugget");
        if (nugget(0, 1.5, 0) != 0) bad.add("a nugget with no heat");
        if (wear(0, true) <= wear(0, false) || wear(1, false) <= wear(0, true)) bad.add("tip wear order bare < galvanized < aluminium");
        // the camber the BODY page suggests lands in tolerance (coach steel: 20 mm jig -> ~+8 mm)
        double sag = SAG[0] + 2 * SEQ_H[0] * L_M[0] / 23.5;
        if (Math.abs(20 - sag - CAMB_TGT[0]) > CAMB_TOL / 2) bad.add(String.format(Locale.ROOT, "coach camber from a 20 mm jig %.1f (target %.0f)", 20 - sag, CAMB_TGT[0]));
        // spot counts and stock fit
        for (int ty = 0; ty < 3; ty++) if (Arrays.stream(SPOTS[ty]).sum() < 500) bad.add(TYPE[ty] + " has too few spots");
        Leak x = Leak.dec(new Leak('P', 2, 412).enc());
        if (x == null || x.type != 'P' || x.panel != 2 || x.idx != 412) bad.add("leak record round trip");
        return bad;
    }
}
