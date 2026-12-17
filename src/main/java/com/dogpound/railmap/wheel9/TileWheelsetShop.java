package com.dogpound.railmap.wheel9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.shape8.ItemShape8;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;
import java.util.function.Predicate;

/**
 * Wheelset Shop (batch 9 #4): turns batch 8's rough wheel castings (foundry) and forged axle blanks (forge shop) into
 * CERTIFIED WHEELSETS - the depot's own Wheelset spare with a test certificate, so the Bogie Drop, the stores and the
 * Locomotive Works take it unchanged. One wheelset at a time goes through seven stations:
 * <ol>
 *   <li>WHEEL BORING MILL - bores the hub to the BORE setpoint (0.01 mm steps); feed sets the bore finish Ra = f²/8r and
 *   the cycle time; the insert wears and the size scatter grows until NEW INSERT.</li>
 *   <li>AXLE JOURNAL LATHE - turns the two wheel seats to the SEAT setpoint and the journals; DEEP ROLL burnishes the
 *   journals and fillets (Ra 0.4, fatigue strength).</li>
 *   <li>300 t WHEEL PRESS - the interference δ = seat - bore gives the contact pressure p = Eδ/2d·(1-(d/D)²) and the
 *   force rises F(x) = μ·p·π·d·x as the hub slides on: a LIVE FORCE-vs-DISTANCE CHART that must stay inside the pass
 *   band (EN 13260 style: final 4d..6d kN), with no stick-slip drop (dry or rough bores gall). Out of band = PRESS OFF,
 *   the wheel is scrap. The back-to-back gauge is measured after the second wheel.</li>
 *   <li>INDUCTION HEATER - bearing inner rings to the shrink-fit window (90-150 °C; AUTO holds 110 °C), then FIT on the
 *   journal before it cools (Newton cooling); too cold seizes halfway, too hot tempers the ring.</li>
 *   <li>DYNAMIC BALANCING - spin, read the residual unbalance of both planes (g·m) against the speed class E1 / E2 / E3,
 *   CORRECT L / R mills balance pockets (three per plane at most).</li>
 *   <li>ULTRASONIC TEST - CALibrate on the reference block, set the gain, SCAN: an A-scan along the axle with the
 *   reporting level; a real flaw (a few % of castings / forgings hide one) is an indication and the wheelset is
 *   quarantined. Gain too low misses small flaws; too high shows grass.</li>
 *   <li>CERTIFY - the certificate (serial, press forces, δ, back-to-back, unbalance, UT) goes on the wheelset.</li>
 * </ol>
 * 12 V control + 480 V 3φ.
 */
public class TileWheelsetShop extends W9Tile {
    // ---- the wheelset (UIC 920 mm wheel on a 200 mm wheel seat) --------------------------------------------------------------
    static final double D = 200.0, HUB_OD = 320.0, HUB_L = 180.0, E = 210000, MU_OIL = 0.12, MU_DRY = 0.18, CAP_KN = 2942;
    static final double FMIN = 4 * D, FMAX = 6 * D;
    static final int N = 61;                                                  // chart samples along the stroke (every 3 mm)
    static final double[] FEED = {0.10, 0.15, 0.20, 0.30};
    static final double[] SPEED = {1, 2, 4};
    static final String[] SPEEDN = {"SLOW", "NORM", "FAST"};
    static final double[] CLASS = {50, 75, 125};
    static final String[] CLASSN = {"E1", "E2", "E3"};
    static final int[] GAUGE = {1435, 1000, 1520};
    static final double[] B2B = {1360, 930, 1440};
    static final double[] GAIN = {-6, 0, 6};
    static final double REPORT = 50;                                         // % DAC reporting level
    static final String[] ST = {"BORE", "TURN", "PRESS L", "PRESS R", "BEARINGS", "BALANCE", "UT"};

    // ---- saved: the job --------------------------------------------------------------------------------------------------
    final List<double[]> bored = new ArrayList<>();                          // bored wheels waiting: {bore Ø, bore Ra}
    boolean axleDone, rolled, galled;
    final double[] seat = new double[2];
    double seatRa, journalRa;
    final boolean[] pressed = new boolean[2], pressOk = new boolean[2], fitted = new boolean[2];
    final double[] pressF = new double[2], delta = new double[2];
    final String[] pressWhy = {"", ""};
    final float[][] curve = new float[2][N];
    double b2b;
    double uL, uR;
    final int[] corr = new int[2];
    boolean balMeasured, utDone, utClear;
    String utWhy = "";
    boolean flaw, flawBig, jobOpen;
    double flawAt;
    // ---- saved: the machines ---------------------------------------------------------------------------------------------
    int boreSet = 19977, seatSet = 20000;                                    // hundredths of a mm
    double insertWear, boreT, turnT, pressX = -1, ringT = 20, balT, corrT, utT, calT;
    int corrPlane, calLeft, made, scrapped;
    boolean ringIn, heating;
    final List<String> results = new ArrayList<>();
    // ---- live ------------------------------------------------------------------------------------------------------------
    float[] ascan = new float[80];
    double forceNow, rpm;
    int pressSide;
    final Trend tTemp = new Trend(180), tForce = new Trend(180);

    public TileWheelsetShop() {
        super(new Supply(Elec.Level.AC480), new String[]{"Wheel castings (foundry)", "Axle blanks (forge shop)", "Axle bearings", "Certified wheelsets"},
                new int[]{9, 9, 9, 9}, new boolean[]{true, true, true});
        Arrays.fill(ascan, Float.NaN);
        ctl.set("s_speed", 1); ctl.set("s_lube", 1); ctl.set("s_bfeed", 1); ctl.set("s_lfeed", 1); ctl.set("s_class", 1); ctl.set("s_gain", 1); ctl.set("s_heat", 2);
        for (float[] c : curve) Arrays.fill(c, Float.NaN);
    }

    static boolean wheel(ItemStack s) { return ItemShape8.of(s) == ItemShape8.Prod.WHEEL_CASTING && s.getItem() instanceof ItemShape8; }
    static boolean axle(ItemStack s) { return ItemShape8.of(s) == ItemShape8.Prod.AXLE_FORGING && s.getItem() instanceof ItemShape8; }
    static boolean bearing(ItemStack s) { return ItemSpare.is(s, ItemSpare.Spare.AXLE_BEARING) || (!s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == ItemPart.Part.BEARING); }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? wheel(s) : k == 1 ? axle(s) : k == 2 && bearing(s); }

    // ---- the physics (static: the screens, the live press and the self-test use the same maths) ----------------------------
    static double ra(double f, double r) { return f * f / (8 * r) * 1000; }
    /** contact pressure (MPa) of a diametral interference δ (mm) on a solid axle in a hub */
    static double pressure(double delta) { return E * delta / (2 * D) * (1 - (D / HUB_OD) * (D / HUB_OD)); }
    /** press force (kN) after x mm of engagement */
    static double force(double delta, double mu, double x) { return mu * pressure(delta) * Math.PI * D * x / 1000; }
    static double bandLo(double x) { return Math.max(0, FMIN * x / HUB_L - 0.15 * FMIN); }
    static double bandHi(double x) { return FMAX * x / HUB_L + 0.15 * FMAX; }
    /** judge a finished chart ("" = pass) */
    static String judge(float[] c) {
        double max = 0;
        for (int i = 0; i < N; i++) {
            float v = c[i];
            if (Float.isNaN(v)) return "stroke incomplete";
            double x = HUB_L * i / (N - 1);
            if (x > 20 && v < max - Math.max(25, 0.1 * max)) return fmt("stick-slip drop %.0f kN at %.0f mm (galling)", max - v, x);
            max = Math.max(max, v);
            if (x >= HUB_L * 0.25 && (v < bandLo(x) || v > bandHi(x))) return fmt("%.0f kN at %.0f mm outside the band", v, x);
        }
        double fin = c[N - 1];
        if (fin < FMIN) return fmt("final %.0f kN < %.0f (loose fit)", fin, FMIN);
        if (fin > FMAX) return fmt("final %.0f kN > %.0f (over-tight)", fin, FMAX);
        return "";
    }
    /** ring temperature after dt s: induction power P (W) into a 3 kg ring, Newton cooling to 20 °C */
    static double heatStep(double t, double watts, double dt) { return t + (watts / (3 * 460) - 0.004 * (t - 20)) * dt; }

    double bore() { return boreSet / 100.0; }
    double seatSp() { return seatSet / 100.0; }
    boolean oil() { return ctl.get("s_lube") == 1; }
    double feedB() { return FEED[ix("s_bfeed", 4)]; }
    double feedL() { return FEED[ix("s_lfeed", 4)]; }
    int gaugeIx() { return ix("s_gauge", 3); }
    double sp() { return W9Config.wheelSpeedup; }
    int pressedN() { return (pressed[0] ? 1 : 0) + (pressed[1] ? 1 : 0); }
    boolean balanced() { return balMeasured && Math.max(uL, uR) <= CLASS[ix("s_class", 3)]; }
    boolean b2bOk() { return pressed[0] && pressed[1] && Math.abs(b2b - B2B[gaugeIx()]) <= 1.0; }
    boolean ready() { return pressOk[0] && pressOk[1] && pressed[0] && pressed[1] && b2bOk() && fitted[0] && fitted[1] && balanced() && utDone && utClear; }
    boolean busy() { return boreT > 0 || turnT > 0 || pressX >= 0 || balT > 0 || corrT > 0 || utT > 0 || calT > 0; }

    void openJob() {
        if (jobOpen) return;
        jobOpen = true;
        Random r = world.rand;
        flaw = r.nextDouble() < W9Config.flawChance; flawBig = r.nextBoolean(); flawAt = 200 + r.nextDouble() * 1800;
        uL = 30 + r.nextDouble() * 170; uR = 30 + r.nextDouble() * 170;
    }

    // ---- ticking ---------------------------------------------------------------------------------------------------------
    @Override protected double watts() {
        if (!live()) return 0;
        return 2000 + (boreT > 0 ? 22000 : 0) + (turnT > 0 ? 30000 : 0) + (pressX >= 0 ? 45000 : 0) + (heating ? heaterW() : 0) + (balT > 0 || corrT > 0 ? 7500 : 0);
    }
    double heaterW() { int h = ix("s_heat", 3); return h == 0 ? 3000 : h == 1 ? 8000 : ringT < 110 ? 8000 : 400; }

    @Override
    protected void fast() {
        if (world == null || world.isRemote || !live()) return;
        double dt = sp() / 20;
        if (ringIn) {
            ringT = heatStep(ringT, heating ? heaterW() : 0, dt);
            if (heating && ringT > 150) { heating = false; ringIn = false; ringT = 20; scrapped++; event("RING OVERHEATED past 150 °C - bearing tempered, scrapped"); alarmOnce("hot", AlarmManager.Sev.MINOR, "BEARING RING OVERHEATED at " + wiredName() + " - the bearing is scrap (use AUTO 110 °C)"); }
        }
        if (pressX >= 0) pressTick(dt);
    }

    void pressTick(double dt) {
        int s = pressSide;
        double v = SPEED[ix("s_speed", 3)];
        pressX = Math.min(HUB_L, pressX + v * dt);
        double mu = oil() ? MU_OIL : MU_DRY;
        double[] wb = curStick;
        for (int i = 0; i < N; i++) {
            double x = HUB_L * i / (N - 1);
            if (!Float.isNaN(curve[s][i]) || x > pressX + 1e-9) continue;
            double f = force(delta[s], mu, x) * (1 + (v > 2 ? 0.04 : 0)) + 15 + world.rand.nextGaussian() * 2;
            if (wb != null && x > wb[0]) f = f * (((int) ((x - wb[0]) / 9)) % 2 == 0 ? 1.18 : 0.72);   // stick-slip: grab, tear, grab
            curve[s][i] = (float) Math.max(0, f);
            forceNow = f;
        }
        tForce.add((float) forceNow);
        if (forceNow > CAP_KN) { endPress("PRESS STALLED - " + f0(forceNow) + " kN is past the 300 t (2942 kN) capacity"); return; }
        if (pressX >= HUB_L) endPress(null);
    }

    double[] curStick;          // galling onset {x} for the stroke in progress (null = clean)

    void endPress(String stall) {
        int s = pressSide;
        pressX = -1;
        pressed[s] = true;
        pressF[s] = Float.isNaN(curve[s][N - 1]) ? forceNow : curve[s][N - 1];
        String why = stall != null ? stall : judge(curve[s]);
        if (stall != null) for (int i = 0; i < N; i++) if (Float.isNaN(curve[s][i])) curve[s][i] = (float) forceNow;
        pressOk[s] = why.isEmpty();
        pressWhy[s] = why;
        if (curStick != null) galled = true;
        curStick = null;
        if (pressed[0] && pressed[1]) {
            double over = (SPEED[ix("s_speed", 3)] > 2 ? 0.45 : 0) + world.rand.nextGaussian() * 0.3;
            b2b = B2B[gaugeIx()] + over + world.rand.nextGaussian() * 0.2;
        }
        String side = s == 0 ? "L" : "R";
        if (pressOk[s]) { event(fmt("PRESS %s PASS - final %.0f kN, δ %.3f mm%s", side, pressF[s], delta[s], pressed[0] && pressed[1] ? fmt(", back-to-back %.1f mm", b2b) : "")); PackSounds.play(world, pos, "ui.beep_ok", 0.8f, 1f); }
        else { event("PRESS " + side + " REJECT - " + why); alarmOnce("band", AlarmManager.Sev.MINOR, "WHEEL PRESS " + side + " OUT OF BAND at " + wiredName() + ": " + why + " - PRESS OFF"); PackSounds.play(world, pos, "ui.beep_error", 0.8f, 1f); }
        PackSounds.play(world, pos, "machine.press", 1f, 0.7f);
    }

    void alarmOnce(String k, AlarmManager.Sev sev, String text) { AlarmManager.get(world).raise(world, akey(k), AlarmManager.Cat.MACHINE, sev, text, pos, false); }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        if ((busy() || heating) && (!on || estop() || dcsEsd)) stopAll(!on ? "power lost" : estop() ? "EMERGENCY STOP" : "DCS factory ESD");
        double s = sp();
        if (boreT > 0 && (boreT -= s) <= 0) {
            boreT = 0;
            double sigma = 0.004 + insertWear * 0.02;
            double d = bore() + world.rand.nextGaussian() * sigma + insertWear * 0.01;
            double r = ra(feedB(), 1.2) * (1 + insertWear * 0.5);
            bored.add(new double[]{d, r});
            insertWear = Math.min(1, insertWear + 0.09);
            event(fmt("BORED wheel %d: Ø%.3f mm, Ra %.1f µm (set %.2f, insert %.0f %% worn)", bored.size() + pressedN(), d, r, bore(), insertWear * 100));
        }
        if (turnT > 0 && (turnT -= s) <= 0) {
            turnT = 0; axleDone = true;
            for (int i = 0; i < 2; i++) seat[i] = seatSp() + world.rand.nextGaussian() * 0.006;
            seatRa = ra(feedL(), 1.6);
            journalRa = rolled ? 0.4 : seatRa;
            event(fmt("AXLE TURNED: seats Ø%.3f / %.3f mm, Ra %.1f µm, journals Ra %.1f%s", seat[0], seat[1], seatRa, journalRa, rolled ? " (deep rolled)" : ""));
        }
        if (balT > 0) { rpm = Math.min(300, rpm + 60); if ((balT -= 1) <= 0) { balT = 0; balMeasured = true; event(fmt("BALANCE measured: L %.0f g·m, R %.0f g·m (class %s ≤ %.0f) %s", uL, uR, CLASSN[ix("s_class", 3)], CLASS[ix("s_class", 3)], balanced() ? "IN" : "OUT")); } }
        else rpm = Math.max(0, rpm - 100);
        if (corrT > 0 && (corrT -= s) <= 0) {
            corrT = 0;
            double k = 0.12 + world.rand.nextDouble() * 0.33;
            if (corrPlane == 0) uL = uL * k + world.rand.nextDouble() * 6; else uR = uR * k + world.rand.nextDouble() * 6;
            balMeasured = false;
            event("BALANCE POCKET milled in plane " + (corrPlane == 0 ? "L" : "R") + " - spin again to measure");
        }
        if (calT > 0 && (calT -= 1) <= 0) { calT = 0; calLeft = 10; event("UT CALIBRATED on the reference block (DAC set, valid 10 scans)"); }
        if (utT > 0) utTick();
        tTemp.add((float) ringT);
        if (!ringIn && ringT > 20) ringT = 20;
        if (ctl.get("k_eject") == 1 && on) eject();
        alarms(on);
        panel(on);
        if (on && (boreT > 0 || turnT > 0) && world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.lathe", 0.5f, 0.6f);
        if (on && pressX >= 0) PackSounds.play(world, pos, "machine.jack", 0.5f, 0.8f);
        if (on && heating && world.getTotalWorldTime() % 60 < 20) PackSounds.play(world, pos, "grid.hum_medium", 0.4f, 1.3f);
    }

    void utTick() {
        utT -= 1;
        int done = (int) Math.round((1 - utT / 20.0) * ascan.length);
        double g = Math.pow(10, GAIN[ix("s_gain", 3)] / 20);
        for (int i = 0; i < Math.min(ascan.length, done); i++) {
            if (!Float.isNaN(ascan[i])) continue;
            double depth = 2200.0 * i / (ascan.length - 1);
            double a = (12 + world.rand.nextDouble() * 10 + (world.rand.nextDouble() < 0.06 ? 14 : 0)) * g;   // grass
            if (i < 3) a = 140;                                                                               // initial pulse
            if (i >= ascan.length - 2) a = 110;                                                               // back wall
            if (flaw && Math.abs(depth - flawAt) < 30) a = Math.max(a, (flawBig ? 140 : 70) * g);
            ascan[i] = (float) Math.min(150, a);
        }
        if (utT <= 0) {
            utT = 0; utDone = true;
            double worst = 0, at = 0;
            for (int i = 3; i < ascan.length - 2; i++) if (ascan[i] > worst) { worst = ascan[i]; at = 2200.0 * i / (ascan.length - 1); }
            utClear = worst < REPORT;
            utWhy = utClear ? fmt("clear - max %.0f %% DAC at %s dB", worst, gainText()) : fmt("INDICATION %.0f %% DAC at %.0f mm", worst, at);
            if (utClear) event("UT SCAN CLEAR (" + utWhy + ")");
            else { event("UT " + utWhy + " - wheelset QUARANTINED (re-scan at 0 dB if you suspect grass)"); alarmOnce("ut", AlarmManager.Sev.MAJOR, "UT INDICATION at " + wiredName() + ": " + utWhy); PackSounds.play(world, pos, "alarm.annunciator", 0.8f, 1f); }
        }
    }

    String gainText() { double g = GAIN[ix("s_gain", 3)]; return (g > 0 ? "+" : "") + f0(g); }

    @Override
    protected void stopAll(String why) {
        boolean any = busy() || heating;
        boreT = 0; turnT = 0; balT = 0; corrT = 0; calT = 0; heating = false;
        if (utT > 0) { utT = 0; Arrays.fill(ascan, Float.NaN); }
        if (pressX >= 0) endPress("stroke interrupted (" + why + ")");
        if (any) event("STOPPED: " + why);
    }

    void alarms(boolean on) {
        commonAlarms(on);
        alarm("insert", on && insertWear >= 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "BORING INSERT WORN at " + wiredName() + " - NEW INSERT (bore scatter is growing)");
        alarm("hold", on && jobOpen && (!pressOk[0] && pressed[0] || !pressOk[1] && pressed[1]), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "REJECTED PRESS-FIT waiting at " + wiredName() + " - PRESS OFF the wheel");
    }

    int chartTile(int seg) {
        int s = pressX >= 0 ? pressSide : ix("s_side", 2);
        int i0 = seg * (N - 1) / 12, i1 = (seg + 1) * (N - 1) / 12;
        boolean any = false, bad = false;
        for (int i = i0; i <= i1; i++) {
            float v = curve[s][i];
            if (Float.isNaN(v)) continue;
            any = true;
            double x = HUB_L * i / (N - 1);
            if (x >= HUB_L * 0.25 && (v < bandLo(x) || v > bandHi(x))) bad = true;
        }
        return !any ? 0 : bad ? 1 : 2;
    }

    void panel(boolean on) {
        put("l_bore", on && boreT > 0); put("l_turn", on && turnT > 0); put("l_heat", on && heating); put("l_hot", on && ringIn && ringT >= 90 && ringT <= 150);
        put("l_cold", on && ringIn && !heating && ringT < 90); put("l_press", on && pressX >= 0); put("l_pass", on && ready()); put("l_fail", on && (pressed[0] && !pressOk[0] || pressed[1] && !pressOk[1] || utDone && !utClear));
        put("l_bal", on && (balT > 0 || corrT > 0)); put("l_ut", on && utT > 0); put("l_cal", on && calLeft > 0); put("l_ind", on && utDone && !utClear); put("l_esd", powered() && (dcsEsd || estop())); put("l_full", on && outFree() == 0);
        put("l_oil", on && oil()); put("l_roll", on && ctl.get("k_roll") == 1);
        for (int i = 0; i < 12; i++) put("c" + i, on ? chartTile(i) : 0);
        put("st0", on ? tileOf(bored.size() + pressedN() >= 2, false, boreT > 0) : 0);
        put("st1", on ? tileOf(axleDone, false, turnT > 0) : 0);
        for (int i = 0; i < 2; i++) put("st" + (2 + i), on ? tileOf(pressed[i] && pressOk[i], pressed[i] && !pressOk[i], pressX >= 0 && pressSide == i) : 0);
        put("st4", on ? tileOf(fitted[0] && fitted[1], false, heating) : 0);
        put("st5", on ? tileOf(balanced(), balMeasured && !balanced(), balT > 0 || corrT > 0) : 0);
        put("st6", on ? tileOf(utDone && utClear, utDone && !utClear, utT > 0 || calT > 0) : 0);
        put("g_force", (int) Math.round(Math.min(100, (pressX >= 0 ? forceNow : 0) / 15)));
        put("g_temp", (int) Math.round(Math.min(100, ringIn ? ringT / 2 : 0)));
        put("g_rpm", (int) Math.round(rpm / 3));
        put("g_wear", (int) Math.round(insertWear * 100));
        int ps = pressX >= 0 ? pressSide : ix("s_side", 2);
        text("d_bore", fmt("BORE SET %.2f", bore()));
        text("d_seat", fmt("SEAT SET %.2f", seatSp()));
        text("d_int", fmt("INT L %s R %s", pressed[0] || pressX >= 0 && pressSide == 0 ? fmt("%.3f", delta[0]) : "-", pressed[1] || pressX >= 0 && pressSide == 1 ? fmt("%.3f", delta[1]) : "-"));
        text("d_force", pressX >= 0 ? fmt("F %.0f KN", forceNow) : pressed[ps] ? fmt("F%s %.0f KN", ps == 0 ? "L" : "R", pressF[ps]) : "F - KN");
        text("d_stroke", pressX >= 0 ? fmt("X %.0f MM", pressX) : pressed[0] && pressed[1] ? fmt("B2B %.1f", b2b) : "X - MM");
        text("d_temp", ringIn ? fmt("RING %.0f C", ringT) : "RING -");
        text("d_bal", balMeasured ? fmt("L%.0f R%.0f GM", uL, uR) : rpm > 0 ? fmt("%.0f RPM", rpm) : "BAL -");
        text("d_ut", utT > 0 ? fmt("SCAN %.0f %%", (1 - utT / 20) * 100) : utDone ? (utClear ? "UT CLEAR" : "UT INDICATION") : calLeft > 0 ? "UT CAL " + calLeft : "UT NOT CAL");
        text("d_msg", msg());
    }

    String msg() {
        if (estop()) return "E-STOP";
        if (dcsEsd) return "DCS ESD";
        if (ready()) return "READY TO CERTIFY";
        if (pressX >= 0) return "PRESSING " + (pressSide == 0 ? "L" : "R");
        if (!jobOpen) return "LOAD WHEELS + AXLE";
        if (bored.size() + pressedN() < 2 && boreT <= 0) return "BORE WHEEL " + (bored.size() + pressedN() + 1);
        if (!axleDone && turnT <= 0) return "TURN THE AXLE";
        for (int i = 0; i < 2; i++) if (pressed[i] && !pressOk[i]) return "PRESS OFF " + (i == 0 ? "L" : "R");
        for (int i = 0; i < 2; i++) if (!pressed[i]) return "PRESS " + (i == 0 ? "L" : "R");
        if (!b2bOk()) return "B2B OUT - SCRAP";
        for (int i = 0; i < 2; i++) if (!fitted[i]) return "HEAT + FIT BRG " + (i == 0 ? "L" : "R");
        if (!balanced()) return balMeasured ? "CORRECT BALANCE" : "SPIN BALANCE";
        if (!utDone) return calLeft > 0 ? "UT SCAN" : "UT CALIBRATE";
        return utClear ? "CERTIFY" : "UT REJECT";
    }

    // ---- buttons ---------------------------------------------------------------------------------------------------------
    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zwheel": return openStore(p, 0);
            case "zaxle": return openStore(p, 1);
            case "zbrg": return openStore(p, 2);
            case "zout": return openStore(p, 3);
            default: return super.controlPress(id, p);
        }
    }

    String go() {
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cDCS factory ESD active";
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        String g;
        switch (id) {
            case "bm": case "bp": boreSet = Math.max(19940, Math.min(20000, boreSet + (id.equals("bp") ? 1 : -1))); return fmt("§eBore setpoint Ø%.2f mm §7(seat %.2f → δ %.2f mm, aim 0.18-0.27)", bore(), seatSp(), seatSp() - bore());
            case "sm": case "spp": seatSet = Math.max(19980, Math.min(20030, seatSet + (id.equals("spp") ? 1 : -1))); return fmt("§eSeat setpoint Ø%.2f mm §7(δ %.2f mm)", seatSp(), seatSp() - bore());
            case "binsert": if (boreT > 0) return "§cThe mill is cutting"; insertWear = 0; note("NEW BORING INSERT"); return "§aNew boring insert";
            case "bore": {
                if ((g = go()) != null) return g;
                if (boreT > 0) return "§7Boring";
                if (bored.size() + pressedN() >= 2) return "§7Both wheels are bored";
                if (take(0, TileWheelsetShop::wheel, 1).isEmpty()) return "§cNo rough wheel casting in the wheel bin (make them at the Foundry)";
                openJob();
                boreT = 180 * 0.15 / feedB();
                event(fmt("BORING wheel %d to Ø%.2f mm at f %.2f mm/rev (%s)", bored.size() + pressedN() + 1, bore(), feedB(), who(p)));
                return fmt("§aBoring mill cycle start - Ø%.2f, %.0f s", bore(), boreT / sp());
            }
            case "turn": {
                if ((g = go()) != null) return g;
                if (turnT > 0) return "§7Turning";
                if (axleDone) return "§7The axle is already turned";
                if (take(1, TileWheelsetShop::axle, 1).isEmpty()) return "§cNo forged axle blank in the axle bin (forge them at the Forge Shop)";
                openJob();
                rolled = ctl.get("k_roll") == 1;
                turnT = 240 * 0.15 / feedL() + (rolled ? 60 : 0);
                event(fmt("TURNING the axle: seats Ø%.2f at f %.2f%s (%s)", seatSp(), feedL(), rolled ? " + deep rolling" : "", who(p)));
                return fmt("§aAxle lathe cycle start - %.0f s", turnT / sp());
            }
            case "adv": {
                if ((g = go()) != null) return g;
                if (pressX >= 0) return "§7Pressing";
                int s = ix("s_side", 2);
                if (pressed[s]) return "§c" + (s == 0 ? "L" : "R") + " is already pressed" + (pressOk[s] ? "" : " - PRESS OFF first");
                if (!axleDone) return "§cTurn the axle first";
                if (bored.isEmpty()) return "§cNo bored wheel ready";
                double[] w = bored.remove(0);
                delta[s] = seat[s] - w[0];
                Arrays.fill(curve[s], Float.NaN);
                double gallP = !W9Config.galling ? 0 : (oil() ? 0.03 : 0.45) + (w[1] > 3.2 ? 0.35 : 0) + (galled ? 0.1 : 0);
                curStick = world.rand.nextDouble() < gallP ? new double[]{40 + world.rand.nextDouble() * 100} : null;
                pressSide = s; pressX = 0; forceNow = 0;
                event(fmt("PRESS %s: wheel bore Ø%.3f on seat Ø%.3f, δ %.3f mm, %s, %s (%s)", s == 0 ? "L" : "R", w[0], seat[s], delta[s], oil() ? "press-fit oil" : "DRY", SPEEDN[ix("s_speed", 3)], who(p)));
                return fmt("§aRam advancing - δ %.3f mm; watch the chart", delta[s]);
            }
            case "stop": if (pressX < 0) return "§7Ram idle"; endPress("stroke stopped by " + who(p)); return "§eRam stopped - the wheel is part-pressed: PRESS OFF";
            case "off": {
                int s = ix("s_side", 2);
                if (pressX >= 0) return "§cRam moving";
                if (!pressed[s]) return "§7Nothing pressed on " + (s == 0 ? "L" : "R");
                if (pressOk[s] && fitted[s]) return "§cA bearing is fitted on that journal";
                give(scrapOut(1));
                pressed[s] = false; pressOk[s] = false; pressWhy[s] = ""; Arrays.fill(curve[s], Float.NaN);
                if (galled) { seat[s] -= 0.06; galled = false; note("Galled seat dressed by hand: Ø" + f2s(seat[s])); }
                scrapped++;
                AlarmManager.get(world).clear(akey("band"));
                event("PRESSED OFF wheel " + (s == 0 ? "L" : "R") + " - the wheel is scrap (bore a new one)");
                PackSounds.play(world, pos, "machine.press", 1f, 0.5f);
                return "§eWheel pressed off and scrapped";
            }
            case "heat": {
                if ((g = go()) != null) return g;
                if (heating) { heating = false; return fmt("§7Heater off - ring %.0f °C", ringT); }
                if (!ringIn) { if (take(2, TileWheelsetShop::bearing, 1).isEmpty()) return "§cNo axle bearing in the bearing bin"; ringIn = true; ringT = 20; }
                heating = true;
                return "§aInduction heater ON (" + new String[]{"LOW 3 kW", "HIGH 8 kW", "AUTO 110 °C"}[ix("s_heat", 3)] + ")";
            }
            case "fit": {
                if ((g = go()) != null) return g;
                int s = fitted[0] ? 1 : 0;
                if (fitted[0] && fitted[1]) return "§7Both bearings are on";
                if (!pressed[s] || !pressOk[s]) return "§cPress the " + (s == 0 ? "L" : "R") + " wheel first";
                if (!ringIn) return "§cHeat a bearing ring first";
                heating = false; ringIn = false;
                double t = ringT; ringT = 20;
                if (t < 90) { scrapped++; event(fmt("BEARING SEIZED halfway on journal %s - ring only %.0f °C; cut off, scrap", s == 0 ? "L" : "R", t)); return "§cThe ring seized halfway (too cold) - bearing scrapped"; }
                fitted[s] = true;
                event(fmt("BEARING FITTED on journal %s at %.0f °C%s", s == 0 ? "L" : "R", t, journalRa > 0.8 ? " (journal Ra " + f1s(journalRa) + " - rough)" : ""));
                PackSounds.play(world, pos, "machine.air_tool", 0.7f, 1f);
                return fmt("§aBearing shrunk on at %.0f °C", t);
            }
            case "bal": {
                if ((g = go()) != null) return g;
                if (!(fitted[0] && fitted[1])) return "§cFit both bearings first (it spins on them)";
                if (balT > 0 || corrT > 0) return "§7Balancing";
                balT = 6; rpm = 0;
                return "§aSpinning up to 300 rpm - measuring both planes";
            }
            case "corrl": case "corrr": {
                if ((g = go()) != null) return g;
                int pl = id.equals("corrl") ? 0 : 1;
                if (!balMeasured) return "§cMeasure first (SPIN)";
                if (balT > 0 || corrT > 0) return "§7Balancing";
                if (corr[pl] >= 3) return "§cThree pockets already in plane " + (pl == 0 ? "L" : "R") + " - the web is at its limit (SCRAP JOB)";
                corr[pl]++; corrPlane = pl; corrT = 20;
                return "§aMilling a balance pocket in plane " + (pl == 0 ? "L" : "R");
            }
            case "cal": if ((g = go()) != null) return g; if (utT > 0) return "§7Scanning"; calT = 5; return "§aCalibrating the probe on the reference block (5 s)";
            case "scan": {
                if ((g = go()) != null) return g;
                if (utT > 0 || calT > 0) return "§7Busy";
                if (calLeft <= 0) return "§cCALIBRATE on the reference block first";
                if (!jobOpen || !axleDone) return "§cNo turned axle to scan";
                calLeft--; utT = 20; utDone = false; Arrays.fill(ascan, Float.NaN);
                AlarmManager.get(world).clear(akey("ut"));
                return "§aUT scan along the axle at " + gainText() + " dB";
            }
            case "cert": {
                if (!ready()) return "§cNot ready: " + msg().toLowerCase(Locale.ROOT);
                String serial = nextSerial("WS");
                NBTTagCompound d = new NBTTagCompound();
                d.setString("serial", serial); d.setFloat("fL", (float) pressF[0]); d.setFloat("fR", (float) pressF[1]); d.setFloat("dL", (float) delta[0]); d.setFloat("dR", (float) delta[1]);
                d.setFloat("b2b", (float) b2b); d.setFloat("uL", (float) uL); d.setFloat("uR", (float) uR); d.setString("class", CLASSN[ix("s_class", 3)]); d.setInteger("gauge", GAUGE[gaugeIx()]);
                d.setBoolean("rolled", rolled); d.setBoolean("flaw", flaw);                                          // a small flaw a -6 dB scan missed rides along, hidden
                String c = fmt("W9 %s · %d mm · press %.0f/%.0f kN · δ %.2f/%.2f · B2B %.1f · %s %.0f/%.0f g·m · UT clear%s", serial, GAUGE[gaugeIx()], pressF[0], pressF[1], delta[0], delta[1], b2b, CLASSN[ix("s_class", 3)], uL, uR, rolled ? " · deep rolled" : "");
                ItemStack w = certify(ItemSpare.stack(ItemSpare.Spare.WHEELSET, 1), c, d);
                if (!give(w)) return "§cThe wheelset rack is full";
                made++;
                results.add(0, "§a" + c); trim();
                event("CERTIFIED " + serial);
                PackSounds.play(world, pos, "ui.stamp", 1f, 1f);
                newJob();
                return "§aCertified wheelset " + serial;
            }
            case "scrapjob": {
                if (busy()) return "§cStop the machines first";
                if (!jobOpen) return "§7No job";
                int n = bored.size() + pressedN() + (axleDone ? 1 : 0);
                if (n > 0 && !give(scrapOut(n))) return "§cThe rack is full";
                scrapped++;
                results.add(0, "§cSCRAPPED job: " + msg().toLowerCase(Locale.ROOT) + (utDone && !utClear ? " · " + utWhy : "")); trim();
                event("JOB SCRAPPED by " + who(p) + " (" + n + " Steel Scrap)");
                newJob();
                return "§eJob scrapped - " + n + " Steel Scrap";
            }
            case "reset": for (String k : new String[]{"band", "ut", "hot"}) AlarmManager.get(world).clear(akey(k)); return "§7Reset";
            default: return null;
        }
    }

    void trim() { while (results.size() > 14) results.remove(results.size() - 1); }

    void newJob() {
        bored.clear(); axleDone = false; rolled = false; galled = false; jobOpen = false; flaw = false;
        Arrays.fill(pressed, false); Arrays.fill(pressOk, false); Arrays.fill(fitted, false); Arrays.fill(pressF, 0); Arrays.fill(delta, 0); Arrays.fill(corr, 0);
        pressWhy[0] = ""; pressWhy[1] = ""; b2b = 0; balMeasured = false; utDone = false; utClear = false; utWhy = "";
        for (float[] c : curve) Arrays.fill(c, Float.NaN);
        Arrays.fill(ascan, Float.NaN);
    }

    // ---- screens ---------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Wheelset Shop " + tag(), "§f" + msg() + fmt(" §7· certified %d · scrap %d", made, scrapped), page, "MIMIC", "BORE + TURN", "PRESS", "BEARINGS", "BALANCE + UT", "CERTS", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                s.line(fmt("§bWheel boring mill §7- set Ø§f%.2f §7· feed §f%.2f §7mm/rev → bore Ra §f%.1f µm %s §7· insert §f%.0f %% §7worn", bore(), feedB(), ra(feedB(), 1.2), ra(feedB(), 1.2) > 3.2 ? "§c(>3.2: galling risk)" : "§a(≤3.2)", insertWear * 100));
                for (int i = 0; i < bored.size(); i++) s.line(fmt("§7  bored wheel %d: §fØ%.3f mm §7Ra %.1f", i + 1, bored.get(i)[0], bored.get(i)[1]));
                s.line(fmt("§bAxle journal lathe §7- seat set Ø§f%.2f §7· feed §f%.2f §7· deep roll %s §7· %s", seatSp(), feedL(), ctl.get("k_roll") == 1 ? "§aON" : "§7off", axleDone ? fmt("§aseats Ø%.3f / %.3f, Ra %.1f, journals Ra %.1f", seat[0], seat[1], seatRa, journalRa) : turnT > 0 ? fmt("§eturning %.0f s", turnT / sp()) : "§7not turned"));
                s.line(fmt("§7Designed interference δ = §f%.2f mm §7→ final force §f%.0f kN §7oiled (band %.0f-%.0f)", seatSp() - bore(), force(seatSp() - bore(), MU_OIL, HUB_L), FMIN, FMAX));
                s.bar("BORE", boreT > 0 ? 180 * 0.15 / feedB() - boreT : 0, 180 * 0.15 / feedB(), G, boreT > 0 ? f0(boreT / sp()) + " s" : "idle");
                s.bar("LATHE", turnT > 0 ? 1 : 0, 1, G, turnT > 0 ? f0(turnT / sp()) + " s" : "idle");
                s.bar("INSERT", insertWear * 100, 100, insertWear > 0.8 ? A : G, f0(insertWear * 100) + " %");
                s.button("bm", "BORE -0.01", Pg.BLUE).button("bp", "BORE +0.01", Pg.BLUE).button("s_bfeed", "BORE F " + feedB(), Pg.PURPLE).button("bore", "BORE", Pg.GREEN).button("binsert", "NEW INSERT", Pg.GREY)
                        .button("sm", "SEAT -0.01", Pg.BLUE).button("spp", "SEAT +0.01", Pg.BLUE).button("s_lfeed", "LATHE F " + feedL(), Pg.PURPLE).button("k_roll", "DEEP ROLL", ctl.get("k_roll") == 1 ? Pg.GREEN : Pg.GREY).button("turn", "TURN", Pg.GREEN);
            }
            case 2 -> {
                int sd = pressX >= 0 ? pressSide : ix("s_side", 2);
                float[] lo = new float[N], hi = new float[N];
                for (int i = 0; i < N; i++) { double x = HUB_L * i / (N - 1); lo[i] = (float) bandLo(x); hi[i] = (float) bandHi(x); }
                s.pen("FORCE " + (sd == 0 ? "L" : "R") + " kN", 0x60FF60, 0, 1500, Double.NaN, curve[sd]).pen("BAND MIN", 0xC08010, 0, 1500, Double.NaN, lo).pen("BAND MAX", 0xFF5050, 0, 1500, Double.NaN, hi).span("stroke 0-180 mm (x) · force 0-1500 kN");
                for (int i = 0; i < 2; i++) s.line(fmt("§7%s: %s", i == 0 ? "L" : "R", !pressed[i] ? (pressX >= 0 && pressSide == i ? fmt("§epressing x %.0f mm, F %.0f kN", pressX, forceNow) : "§8not pressed") : pressOk[i] ? fmt("§aPASS §7final §f%.0f kN §7δ %.3f", pressF[i], delta[i]) : "§cREJECT §7" + pressWhy[i]));
                s.line(pressed[0] && pressed[1] ? fmt("§7Back-to-back §f%.1f mm §7(target %.0f ±1 for %d mm gauge) %s", b2b, B2B[gaugeIx()], GAUGE[gaugeIx()], b2bOk() ? "§aOK" : "§cOUT") : fmt("§7Gauge §f%d mm §7- back-to-back target %.0f ±1 mm", GAUGE[gaugeIx()], B2B[gaugeIx()]));
                s.button("s_side", "SIDE " + (ix("s_side", 2) == 0 ? "L" : "R"), Pg.PURPLE).button("s_lube", oil() ? "OIL" : "DRY", oil() ? Pg.GREEN : Pg.AMBER).button("s_speed", "SPEED " + SPEEDN[ix("s_speed", 3)], Pg.BLUE).button("s_gauge", "GAUGE " + GAUGE[gaugeIx()], Pg.PURPLE)
                        .button("adv", "RAM ADVANCE", Pg.GREEN).button("stop", "RAM STOP", Pg.AMBER).button("off", "PRESS OFF", Pg.RED).button("reset", "RESET", Pg.GREY);
            }
            case 3 -> {
                s.pen("RING °C", 0xFF8040, 0, 200, 110, tTemp.get()).span("last 3 min · fit window 90-150 °C (setpoint line = AUTO 110 °C)");
                s.line(fmt("§7Heater §f%s §7· %s §7· ring %s", new String[]{"LOW 3 kW", "HIGH 8 kW", "AUTO 110 °C"}[ix("s_heat", 3)], heating ? "§aON" : "§7off", ringIn ? fmt("§f%.0f °C %s", ringT, ringT < 90 ? "§e(too cold to fit)" : ringT <= 150 ? "§a(in the window)" : "§c(overheated)") : "§8none loaded"));
                s.line(fmt("§7Journals: L %s §7· R %s §7· journal Ra §f%.1f µm", fitted[0] ? "§abearing on" : "§8bare", fitted[1] ? "§abearing on" : "§8bare", journalRa));
                s.line(fmt("§7Bearing bin: §f%d", count(2, TileWheelsetShop::bearing)));
                s.bar("RING", ringIn ? ringT : 0, 200, ringT > 150 ? R : ringT >= 90 ? G : A, ringIn ? f0(ringT) + " °C" : "-");
                s.button("s_heat", "HEAT " + new String[]{"LOW", "HIGH", "AUTO"}[ix("s_heat", 3)], Pg.PURPLE).button("heat", heating ? "HEATER OFF" : "HEATER ON", heating ? Pg.AMBER : Pg.GREEN).button("fit", "FIT BEARING", Pg.GREEN).button("zbrg", "BEARING BIN", Pg.GREY);
            }
            case 4 -> {
                s.pen("A-SCAN % DAC", 0x60FF60, 0, 150, REPORT, ascan).span("axle 0-2200 mm · dashed = reporting level 50 % DAC");
                s.line(fmt("§7Balance class §f%s ≤ %.0f g·m §7· %s", CLASSN[ix("s_class", 3)], CLASS[ix("s_class", 3)], balMeasured ? fmt("L §f%.0f §7R §f%.0f g·m %s", uL, uR, balanced() ? "§aIN" : "§cOUT") : balT > 0 ? fmt("§espinning %.0f rpm", rpm) : "§8not measured"));
                s.line(fmt("§7Pockets milled L %d / 3 · R %d / 3", corr[0], corr[1]));
                s.line(fmt("§7UT: %s §7· gain §f%s dB §7· %s", calLeft > 0 ? "§acalibrated (" + calLeft + " scans)" : "§cnot calibrated", gainText(), utT > 0 ? "§escanning" : utDone ? (utClear ? "§a" : "§c") + utWhy : "§8not scanned"));
                s.bar("PLANE L", balMeasured ? uL : 0, 200, balMeasured && uL > CLASS[ix("s_class", 3)] ? R : G, balMeasured ? f0(uL) + " g·m" : "-");
                s.bar("PLANE R", balMeasured ? uR : 0, 200, balMeasured && uR > CLASS[ix("s_class", 3)] ? R : G, balMeasured ? f0(uR) + " g·m" : "-");
                s.button("s_class", "CLASS " + CLASSN[ix("s_class", 3)], Pg.PURPLE).button("bal", "SPIN + MEASURE", Pg.GREEN).button("corrl", "CORRECT L", Pg.BLUE).button("corrr", "CORRECT R", Pg.BLUE)
                        .button("cal", "UT CALIBRATE", Pg.CYAN).button("s_gain", "GAIN " + gainText() + " dB", Pg.PURPLE).button("scan", "UT SCAN", Pg.GREEN);
            }
            case 5 -> {
                s.line(fmt("§7Certified §a%d §7· scrapped §c%d §7· rack §f%d §7free", made, scrapped, outFree()));
                for (String r : results) s.line(r);
                if (results.isEmpty()) s.line("§8(no wheelsets yet)");
                s.button("cert", "CERTIFY", ready() ? Pg.GREEN : Pg.GREY).button("scrapjob", "SCRAP JOB", Pg.RED).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("zout", "RACK", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 6 -> logLines(s);
            default -> {
                String[] stn = ST;
                int[] st = new int[7];
                for (int i = 0; i < 7; i++) st[i] = ctl.get("st" + i);
                String[] ids = {"bore", "turn", "adv", "adv", "fit", "bal", "scan"};
                double[][] at = {{4, 8}, {4, 30}, {28, 18}, {44, 18}, {60, 18}, {76, 8}, {76, 30}};
                for (int i = 0; i < 7; i++) s.box(at[i][0], at[i][1], 14, 10, st[i] == 2 ? 0x2A8A50 : st[i] == 1 ? 0xC03020 : st[i] == 3 ? 0xC08010 : 0x405870, stn[i] + "/" + new String[]{"-", "FAULT", "DONE", "BUSY"}[st[i]], ids[i]);
                s.pipe(18, 13, 28, 23, 0x808890, boreT > 0); s.pipe(18, 35, 28, 23, 0x808890, turnT > 0); s.pipe(42, 23, 44, 23, 0x808890, pressX >= 0);
                s.pipe(58, 23, 60, 23, 0x808890, heating); s.pipe(74, 23, 76, 13, 0x808890, balT > 0); s.pipe(74, 23, 76, 35, 0x808890, utT > 0);
                s.box(4, 42, 12, 7, 0x5A5A5A, "WHEELS/" + count(0, TileWheelsetShop::wheel), "zwheel"); s.box(18, 42, 12, 7, 0x5A5A5A, "AXLES/" + count(1, TileWheelsetShop::axle), "zaxle");
                s.box(32, 42, 12, 7, 0x5A5A5A, "BRGS/" + count(2, TileWheelsetShop::bearing), "zbrg"); s.box(80, 42, 16, 7, outFree() == 0 ? 0xC03020 : 0x2A70D0, "RACK/" + made, "zout");
                s.line("§7Next: §f" + msg() + (pressX >= 0 ? fmt(" §7· x %.0f mm · F %.0f kN", pressX, forceNow) : ""));
                s.bar("FORCE", pressX >= 0 ? forceNow : 0, 1500, forceNow > FMAX ? R : G, pressX >= 0 ? f0(forceNow) + " kN" : "-");
                s.button("bore", "BORE", Pg.GREEN).button("turn", "TURN", Pg.GREEN).button("adv", "PRESS", Pg.GREEN).button("heat", "HEAT", Pg.AMBER).button("fit", "FIT", Pg.GREEN)
                        .button("bal", "BALANCE", Pg.GREEN).button("scan", "UT SCAN", Pg.GREEN).button("cert", "CERTIFY", ready() ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Wheelset shop " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return fmt("%s · certified %d scrap %d", msg(), made, scrapped);
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || dcsEsd || utDone && !utClear ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("step", msg()); m.put("made", made); m.put("scrap", scrapped); m.put("force", forceNow); m.put("supply", mains.what); }

    // ---- NBT ---------------------------------------------------------------------------------------------------------------
    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t); storeSerial(t);
        double[] b = new double[bored.size() * 2];
        for (int i = 0; i < bored.size(); i++) { b[i * 2] = bored.get(i)[0]; b[i * 2 + 1] = bored.get(i)[1]; }
        t.setString("bored", Arrays.toString(b));
        t.setIntArray("n", new int[]{boreSet, seatSet, corrPlane, calLeft, made, scrapped, corr[0], corr[1], pressSide});
        t.setIntArray("b", new int[]{axleDone ? 1 : 0, rolled ? 1 : 0, galled ? 1 : 0, pressed[0] ? 1 : 0, pressed[1] ? 1 : 0, pressOk[0] ? 1 : 0, pressOk[1] ? 1 : 0, fitted[0] ? 1 : 0, fitted[1] ? 1 : 0,
                balMeasured ? 1 : 0, utDone ? 1 : 0, utClear ? 1 : 0, flaw ? 1 : 0, flawBig ? 1 : 0, jobOpen ? 1 : 0, ringIn ? 1 : 0, heating ? 1 : 0});
        double[] d = {seat[0], seat[1], seatRa, journalRa, pressF[0], pressF[1], delta[0], delta[1], b2b, uL, uR, flawAt, insertWear, boreT, turnT, ringT, balT, corrT, utT, calT};
        for (int i = 0; i < d.length; i++) t.setDouble("d" + i, d[i]);
        for (int s = 0; s < 2; s++) { int[] a = new int[N]; for (int i = 0; i < N; i++) a[i] = Float.floatToIntBits(curve[s][i]); t.setIntArray("curve" + s, a); }
        t.setString("why0", pressWhy[0]); t.setString("why1", pressWhy[1]); t.setString("utWhy", utWhy);
        t.setString("res", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t); restoreSerial(t);
        bored.clear();
        String bs = t.getString("bored").replaceAll("[\\[\\]\\s]", "");
        if (!bs.isEmpty()) { String[] q = bs.split(","); for (int i = 0; i + 1 < q.length; i += 2) bored.add(new double[]{Double.parseDouble(q[i]), Double.parseDouble(q[i + 1])}); }
        int[] n = t.getIntArray("n");
        if (n.length >= 9) { boreSet = n[0]; seatSet = n[1]; corrPlane = n[2]; calLeft = n[3]; made = n[4]; scrapped = n[5]; corr[0] = n[6]; corr[1] = n[7]; pressSide = n[8]; }
        int[] b = t.getIntArray("b");
        if (b.length >= 17) {
            axleDone = b[0] == 1; rolled = b[1] == 1; galled = b[2] == 1; pressed[0] = b[3] == 1; pressed[1] = b[4] == 1; pressOk[0] = b[5] == 1; pressOk[1] = b[6] == 1; fitted[0] = b[7] == 1; fitted[1] = b[8] == 1;
            balMeasured = b[9] == 1; utDone = b[10] == 1; utClear = b[11] == 1; flaw = b[12] == 1; flawBig = b[13] == 1; jobOpen = b[14] == 1; ringIn = b[15] == 1; heating = b[16] == 1;
        }
        if (t.hasKey("d0")) {
            double[] d = new double[20];
            for (int i = 0; i < d.length; i++) d[i] = t.getDouble("d" + i);
            seat[0] = d[0]; seat[1] = d[1]; seatRa = d[2]; journalRa = d[3]; pressF[0] = d[4]; pressF[1] = d[5]; delta[0] = d[6]; delta[1] = d[7]; b2b = d[8]; uL = d[9]; uR = d[10]; flawAt = d[11];
            insertWear = d[12]; boreT = d[13]; turnT = d[14]; ringT = d[15]; balT = d[16]; corrT = d[17]; utT = d[18]; calT = d[19];
        }
        pressX = -1;                                                         // a stroke never survives a reload: it is judged incomplete
        for (int s = 0; s < 2; s++) { int[] a = t.getIntArray("curve" + s); for (int i = 0; i < N; i++) curve[s][i] = i < a.length ? Float.intBitsToFloat(a[i]) : Float.NaN; }
        pressWhy[0] = t.getString("why0"); pressWhy[1] = t.getString("why1"); utWhy = t.getString("utWhy");
        if (utT > 0) { utT = 0; utDone = false; }
        results.clear(); for (String r : t.getString("res").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        // p = Eδ/2d(1-(d/D)²): δ 0.23 mm on 200 / 320 mm → 73.6 MPa; oiled final force ≈ 1000 kN (inside 800-1200)
        if (Math.abs(pressure(0.23) - 73.58) > 0.1) bad.add("contact pressure " + pressure(0.23));
        double f = force(0.23, MU_OIL, HUB_L);
        if (f < FMIN || f > FMAX) bad.add("nominal δ 0.23 oiled gives " + f0(f) + " kN, outside the band");
        if (force(0.10, MU_OIL, HUB_L) >= FMIN) bad.add("a loose fit (δ 0.10) passes");
        if (force(0.40, MU_OIL, HUB_L) <= FMAX) bad.add("an over-tight fit (δ 0.40) passes");
        if (force(0.23, MU_DRY, HUB_L) <= force(0.23, MU_OIL, HUB_L)) bad.add("dry is not tighter than oiled");
        // a clean linear chart passes, a stick-slip chart and an incomplete chart fail
        float[] c = new float[N];
        for (int i = 0; i < N; i++) c[i] = (float) force(0.23, MU_OIL, HUB_L * i / (N - 1));
        if (!judge(c).isEmpty()) bad.add("clean chart fails: " + judge(c));
        float[] g = c.clone(); g[40] = g[39] * 0.7f;
        if (judge(g).isEmpty()) bad.add("stick-slip chart passes");
        float[] h = c.clone(); h[N - 1] = Float.NaN;
        if (judge(h).isEmpty()) bad.add("incomplete stroke passes");
        // Ra = f²/8r; the heater reaches the window and Newton cooling brings it back down
        if (Math.abs(ra(0.15, 1.2) - 2.34375) > 1e-6) bad.add("Ra formula");
        double t = 20; for (int i = 0; i < 60; i++) t = heatStep(t, 3000, 1);
        if (t < 90 || t > 150) bad.add("LOW heater after 60 s: " + f0(t) + " °C");
        double cool = heatStep(120, 0, 10);
        if (cool >= 120 || cool < 100) bad.add("cooling " + cool);
        if (bandLo(HUB_L) != FMIN * 0.85 || bandHi(HUB_L) != FMAX * 1.15) bad.add("band ends");
        if (ST.length != 7 || CLASS.length != CLASSN.length || GAUGE.length != B2B.length) bad.add("tables");
        return bad;
    }
}
