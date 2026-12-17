package com.dogpound.railmap.shape8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Cold Rolling + Galvanizing Line (batch 8 #5): a continuous strip line in one 3-wide bay, fed with hot-rolled plate
 * (the Rolling Mill's Reinforced Steel Plate, or any mod's steel / iron plate) and finished into galvanized sheet,
 * tinplate or bare cold-rolled sheet. Real line, section by section:
 * <ul>
 *   <li>ENTRY: the uncoiler pays a 48 m, 3.0 mm coil into the entry ACCUMULATOR; when it runs out the WELDER joins the
 *   next one (12 s, entry stopped) while the accumulator keeps the process section running. Empty accumulator = the
 *   line stands.</li>
 *   <li>PICKLING: 3 HCl tanks dissolve the mill scale. Residence time vs the time the acid needs (temperature,
 *   strength, iron loading - Arrhenius-like); too fast or too weak = scale rolled in. The acid weakens with every m²;
 *   REGEN (the acid regeneration plant) restores it.</li>
 *   <li>TANDEM COLD MILL: four 4-high stands, reduction schedule EVEN / FRONT / BACK to the target gauge. Roll force
 *   per stand from the strip's work-hardened flow stress, the contact arc √(RΔh), friction (emulsion on / off) and the
 *   interstand tension: F = (1.155σ - t)·w·L·Qp, 18 MN a stand; the drive power F·L·v/R, 5 MW a stand. AGC holds the
 *   gauge; rolls wear (km) and heat up (emulsion); thin + high tension + hot rolls breaks the strip.</li>
 *   <li>ANNEALING furnace: 740-780 °C recrystallises the cold-worked strip (lower = hard, higher = coarse grain).</li>
 *   <li>ZINC POT 450-470 °C (zinc ingots, 1 = 50 kg) + AIR KNIVES: coating weight per side ∝ √v · gap^0.8 / √P (an
 *   X-ray gauge measures it; CWC closes the loop on the knife pressure). Dross builds up - SKIM it. TIN mode plates
 *   tin electrolytically instead (very accurate); CR mode bypasses the coating (OIL it).</li>
 *   <li>EXIT: tension leveller (flatness in I-units vs thinning), passivation, oiling, flying shear (a sheet every 120 m),
 *   recoiler. Each sheet is graded A / B by gauge, coating, flatness, pickling, annealing and pot condition; rejects
 *   become Steel Scrap for the arc furnace / foundry.</li>
 * </ul>
 * 12 V + 4.16 kV 3φ (the mill drives are a real multi-megawatt load on the grid).
 */
public class TileColdLine extends Shape8Tile {
    static final double H_IN = 3.0, WIDTH = 1.25, ROLL_R = 0.275, STAND_MN = 18, STAND_MW = 5;
    static final double COIL_M = 48, SHEET_M = 120, ACC_CAP = 60, PICKLE_M = 12, ZN_KG = 50, POT_CAP = 2000;
    static final double[] GAUGE = {1.20, 0.80, 0.60, 0.50, 0.40};
    static final String[] SCHED = {"EVEN", "FRONT", "BACK"};
    static final double[][] SCHED_W = {{1, 1, 1, 1}, {1.4, 1.15, 0.9, 0.55}, {0.75, 0.95, 1.1, 1.2}};
    static final int[] TENS = {40, 80, 120};
    static final String[] TENS_N = {"LOW", "NORM", "HIGH"};
    static final int[] SPD = {40, 60, 90, 120, 150, 180};
    static final int[] PTEMP = {60, 70, 80, 85}, FTEMP = {700, 740, 780, 820}, ZTEMP = {450, 455, 460, 465, 470};
    static final int[] KPA = {20, 30, 40, 50, 60, 80}, KGAP = {6, 8, 10, 12, 15};
    static final int[] ZCLASS = {100, 140, 180, 275};
    static final double[] TCLASS = {2.8, 5.6, 8.4, 11.2};
    static final double[] LEV = {0.5, 1.0, 1.5};
    static final String[] PROD = {"GALV", "TIN", "CR"};

    // ---- state (saved) -------------------------------------------------------------------------------------------------
    double entryM, acc, exitM, lineV, acidC = 16, acidT = 25, acidFe, furnT = 25, potT = 25, potKg, dross, kpa = 40, rollT = 30, gaugeDev;
    final double[] rollKm = new double[4];
    boolean started, threaded = true, broken;
    int weldT, regenT, threadT, rollT_, skimT, coilNo = 1, coilSheets, madeA, madeB, madeR;
    double coilM, coilDevSum, coilCoatSum; int coilN;
    final List<String> coils = new ArrayList<>();
    // ---- live (not saved) ----------------------------------------------------------------------------------------------
    final double[] force = new double[4], power = new double[4], h = new double[5];
    double coatMeas, scale, flat, tRes, tReq;
    int sheetFlags;                 // B / R reasons gathered over the current sheet (bit set)
    String sheetWhy = "";
    final Trend tSpd = new Trend(240), tDev = new Trend(240), tCoat = new Trend(240), tPot = new Trend(240), tF4 = new Trend(240);

    public TileColdLine() {
        super(new Supply(Elec.Level.MV4160), new String[]{"Entry coil bay (hot-rolled plate)", "Zinc / tin ingots", "Finished sheet"}, new int[]{18, 9, 18}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_ptemp", "2"}, {"s_ftemp", "1"}, {"s_ztemp", "2"}, {"s_kpa", "2"}, {"s_kgap", "2"}, {"s_coat", "3"}, {"s_spd", "3"}, {"s_gauge", "2"}, {"s_tens", "1"}, {"s_emul", "1"}, {"s_pass", "1"}, {"s_oil", "1"}, {"s_weld", "1"}, {"s_sched", "1"}, {"s_lev", "1"}})
            ctl.set(d[0], Integer.parseInt(d[1]));            // a new line comes commissioned on sensible settings
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? plate(s) : k == 1 && (zinc(s) || tin(s)); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int prod() { return ix("s_prod", 3); }
    double gauge() { return GAUGE[ix("s_gauge", GAUGE.length)]; }
    int sched() { return ix("s_sched", 3); }
    int tens() { return TENS[ix("s_tens", 3)]; }
    int spdSet() { return SPD[ix("s_spd", SPD.length)]; }
    double coatTarget() { int i = ix("s_coat", 4); return prod() == 1 ? TCLASS[i] : ZCLASS[i]; }
    String coatName() { int i = ix("s_coat", 4); return prod() == 0 ? "Z" + ZCLASS[i] : prod() == 1 ? "E" + TCLASS[i] : "BARE"; }
    boolean emul() { return ctl.get("s_emul") == 1; }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean agc() { return ctl.get("k_agc") == 1; }
    boolean cwc() { return ctl.get("k_cwc") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    boolean autoWeld() { return ctl.get("s_weld") == 1; }
    boolean running() { return live() && started && runKey() && !estop() && !dcsEsd && threaded && !broken; }
    int metalIngots() { return count(1, prod() == 1 ? Shape8Tile::tin : Shape8Tile::zinc); }

    // ---- the physics (static: the self-test runs them) -------------------------------------------------------------------
    /** strip thickness after each stand: h[0] = entry .. h[4] = exit (true strain split by the schedule weights) */
    static double[] passes(double hin, double hout, double[] w) {
        double tot = Math.log(hin / hout), sw = 0; for (double x : w) sw += x;
        double[] r = new double[w.length + 1]; r[0] = hin;
        for (int i = 0; i < w.length; i++) r[i + 1] = r[i] * Math.exp(-tot * w[i] / sw);
        r[w.length] = hout;
        return r;
    }
    /** work-hardened flow stress of low-carbon steel (MPa) at true strain e (Hollomon, pre-strain 0.02) */
    static double flow(double e) { return 530 * Math.pow(0.02 + e, 0.26); }
    /** roll force (MN) of a stand taking hi -> ho (mm), cumulative strain before eIn, tension (MPa), friction mu */
    static double rollForce(double hi, double ho, double eIn, double tensMpa, double mu) {
        double dh = (hi - ho) / 1000, L = Math.sqrt(ROLL_R * dh), havg = (hi + ho) / 2000;
        double eMid = eIn + Math.log(hi / ho) / 2;
        double k = Math.max(50, 1.155 * flow(eMid) - tensMpa);
        double qp = 1 + 0.4 * mu * L / havg;
        return k * 1e6 * WIDTH * L * qp / 1e6;
    }
    /** coating weight per side (g/m²) from line speed (m/min), knife gap (mm) and pressure (kPa) */
    static double coatSide(double v, double gap, double kpa) { return 140 * Math.sqrt(Math.max(1, v) / 120) * Math.pow(gap / 10, 0.8) / Math.sqrt(Math.max(5, kpa) / 40); }
    /** seconds of pickling the scale needs at temperature T (°C), acid strength C (%) and iron loading Fe (g/L) */
    static double pickleNeed(double T, double C, double fe) { return 20 * Math.exp((80 - T) / 15) * (14 / Math.max(2, C)) * (1 + fe / 150); }

    // ---- once a second ---------------------------------------------------------------------------------------------------
    @Override protected double watts() {
        double w = 60_000;                                                         // HMI, hydraulics, pumps at rest
        if (!live()) return 0;
        for (double p : power) w += p * 1e6;
        w += lineV > 0 ? 350_000 : 0;                                              // bridles, furnace fans, recoiler
        w += potT < ZTEMP[ix("s_ztemp", 5)] && prod() == 0 ? 400_000 : prod() == 0 ? 120_000 : 0;   // pot inductors
        w += regenT > 0 ? 600_000 : 0;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double sp = Shape8Config.lineSpeedup;
        double hOut = gauge(), ratio = hOut / H_IN;
        if (started && (!runKey() || estop() || dcsEsd || !on)) { if (lineV > 5) event("LINE STOPPED: " + (!on ? "supply / 12 V lost" : estop() ? "E-STOP" : dcsEsd ? "DCS FACTORY ESD" : "RUN key off")); started = false; }
        // ---- timers (welder, regen, threading, roll change, skimming) ----
        if (weldT > 0 && --weldT == 0) { entryM += COIL_M; event("WELD complete - new coil on the line (" + f0(entryM) + " m)"); PackSounds.play(world, pos, "machine.welding", 0.6f, 1.2f); }
        if (regenT > 0 && --regenT == 0) { acidC = 16; acidFe = 0; event("ACID REGEN complete - HCl 16 %, iron 0 g/L"); }
        if (threadT > 0 && --threadT == 0) { threaded = true; broken = false; event("STRIP THREADED - ready to start"); }
        if (rollT_ > 0 && --rollT_ == 0) { Arrays.fill(rollKm, 0); rollT = 30; event("WORK ROLL CHANGE complete - fresh ground rolls in all four stands"); }
        if (skimT > 0 && --skimT == 0) { dross = 0; give(ItemMaterial.make(ItemMaterial.M.SLAG, 1)); event("POT SKIMMED - top dross off"); }
        if (on && entryM <= 0.01 && weldT == 0 && autoWeld() && runKey()) startWeld(null);
        // ---- line speed: ramps to the setpoint, limited by what the accumulator can give ----
        double tgt = running() ? spdSet() : 0;
        lineV += Math.max(-40, Math.min(25, tgt - lineV));
        if (lineV < 0.5) lineV = 0;
        double vExitReal = lineV / 60;                                             // m/s, the physics
        double exitStep = vExitReal * sp;                                          // m this second (compressed)
        double need = exitStep * ratio;                                            // entry-thickness metres the process takes
        double feed = weldT == 0 && entryM > 0 ? Math.min(entryM, Math.max(0, Math.min(ACC_CAP - acc + need, need * 1.6 + 2))) : 0;
        entryM -= feed; acc += feed;
        if (acc < need) { exitStep = acc / ratio; need = acc; lineV = exitStep / sp * 60; vExitReal = lineV / 60; }
        acc -= need;
        // ---- pickling ----
        double ptarget = PTEMP[ix("s_ptemp", 4)];
        acidT += Math.max(-0.5, Math.min(0.4, ptarget - acidT));
        double vEntryReal = vExitReal * ratio;
        tRes = vEntryReal > 0 ? PICKLE_M / vEntryReal : 999;
        tReq = pickleNeed(acidT, acidC, acidFe);
        scale = lineV > 0 ? Math.max(0, 1 - tRes / tReq) : 0;
        double m2 = need * WIDTH * 2;
        acidC = Math.max(0, acidC - m2 * 0.0009); acidFe = Math.min(300, acidFe + m2 * 0.025);
        // ---- the mill ----
        double[] w = SCHED_W[sched()];
        double[] hh = passes(H_IN, hOut, w);
        System.arraycopy(hh, 0, h, 0, 5);
        double mu = emul() ? 0.05 : 0.09, e = 0;
        int over = -1;
        for (int i = 0; i < 4; i++) {
            force[i] = lineV > 0 ? rollForce(hh[i], hh[i + 1], e, i == 0 ? tens() / 2.0 : tens(), mu) * (1 + rollKm[i] / 400) : 0;
            double L = Math.sqrt(ROLL_R * (hh[i] - hh[i + 1]) / 1000);
            power[i] = force[i] * L * (vExitReal * hOut / hh[i + 1]) / ROLL_R;      // MW
            e += Math.log(hh[i] / hh[i + 1]);
            if (force[i] > STAND_MN || power[i] > STAND_MW) over = i;
            rollKm[i] += exitStep / 1000;
        }
        double rTarget = 40 + (emul() ? 8 : 55) * lineV / 120;
        rollT += (rTarget - rollT) * 0.05;
        if (over >= 0 && lineV > 0) {
            trip("ovl" + over, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "STAND %d OVERLOAD at cold line %s: %.1f MN / %.1f MW - lighten the schedule, raise the tension or put the emulsion on", over + 1, tag(), force[over], power[over]));
            stripBreak("stand " + (over + 1) + " overload");
        } else if (Shape8Config.stripBreaks && lineV > 0) {
            double p = 0.0004 * sp * (tens() >= 120 ? 4 : 1) * (hOut <= 0.5 ? 3 : 1) * (rollT > 85 ? 6 : 1) * (lineV / 120);
            if (world.rand.nextDouble() < p) stripBreak(tens() >= 120 ? "high tension on thin strip" : rollT > 85 ? "hot rolls (emulsion)" : "edge crack");
        }
        double sig = (agc() ? 0.25 : 1.5) + rollKm[3] / 100 * 0.5 + Math.max(0, rollT - 50) / 50;
        gaugeDev = lineV > 0 ? gaugeDev * 0.7 + world.rand.nextGaussian() * sig * 0.55 - LEV[ix("s_lev", 3)] * 0.15 : 0;
        // ---- furnace, pot, knives ----
        double ft = FTEMP[ix("s_ftemp", 4)];
        furnT += Math.max(-4, Math.min(6, ft - furnT));
        double zt = ZTEMP[ix("s_ztemp", 5)];
        if (on && prod() == 0) potT += Math.max(-0.6, Math.min(3, zt - potT)); else potT += (25 - potT) * 0.002;   // channel inductors keep the pot molten
        if (prod() == 0 && potKg < POT_CAP - ZN_KG && count(1, Shape8Tile::zinc) > 0 && on) { take(1, Shape8Tile::zinc, 1); potKg += ZN_KG; potT -= 1.5; }
        if (cwc() && lineV > 0 && prod() == 0 && coatMeas > 0) kpa = Math.max(10, Math.min(90, kpa * Math.pow(coatMeas / coatTarget(), 0.6)));
        else if (!cwc()) kpa = KPA[ix("s_kpa", KPA.length)];
        double gap = KGAP[ix("s_kgap", KGAP.length)];
        if (lineV <= 0) coatMeas = 0;
        else if (prod() == 0) coatMeas = 2 * coatSide(lineV, gap, kpa) * (1 + world.rand.nextGaussian() * 0.015) * (potT < 450 ? 0.85 : 1);
        else if (prod() == 1) coatMeas = coatTarget() * (1 + world.rand.nextGaussian() * 0.02);
        else coatMeas = 0;
        double area = exitStep * WIDTH;
        if (prod() == 0 && lineV > 0) { potKg = Math.max(0, potKg - coatMeas * area / 1000); dross = Math.min(20, dross + exitStep / 120 * (0.15 + Math.max(0, potT - 455) * 0.03)); }
        if (prod() == 1 && lineV > 0) tinUse += coatMeas * area / 1000;
        while (tinUse >= ZN_KG && take(1, Shape8Tile::tin, 1).getCount() > 0) tinUse -= ZN_KG;
        double lev = LEV[ix("s_lev", 3)];
        flat = lineV > 0 ? (5 + Math.max(0, rollT - 45) / 2 + (sched() == 2 ? 4 : 0) + (tens() <= 40 ? 5 : 0)) * (1 - 0.35 * lev) : 0;
        // ---- what is wrong with this metre of strip ----
        if (lineV > 0) {
            if (scale > 0.25) flag(0, "R", "scale rolled in (under-pickled)"); else if (scale > 0) flag(1, "B", "light scale");
            if (Math.abs(gaugeDev) > 4) flag(2, "R", "gauge off"); else if (Math.abs(gaugeDev) > 1.5) flag(3, "B", "gauge ±" + f1s(Math.abs(gaugeDev)) + "%");
            if (furnT < 720) flag(4, "B", "hard - not recrystallised"); else if (furnT > 800) flag(5, "B", "coarse grain");
            if (flat > 40) flag(6, "R", "bad shape"); else if (flat > 10) flag(7, "B", "flatness " + f0(flat) + " I");
            if (rollKm[3] > 50) flag(8, "B", "roll marks");
            if (prod() == 0) {
                double tg = coatTarget();
                if (coatMeas < tg * 0.95) flag(9, "R", "coating under " + coatName());
                else if (coatMeas > tg * 1.3) flag(10, "B", "heavy coating");
                if (potT < 446) flag(11, "R", "pot cold - bare spots"); else if (potT < 452) flag(12, "B", "poor adhesion");
                if (potT > 468) flag(13, "B", "brittle alloy layer");
                if (dross > 6) flag(14, "B", "dross pick-up");
                if (potKg < 200) flag(15, "R", "pot empty - uncoated");
                if (ctl.get("s_pass") == 0) flag(16, "B", "no passivation (white rust)");
            } else if (prod() == 1) {
                if (metalIngots() == 0 && tinUse > 0) flag(17, "R", "no tin anodes");
            } else if (ctl.get("s_oil") == 0) flag(18, "B", "not oiled (rust)");
            coilDevSum += Math.abs(gaugeDev); coilCoatSum += coatMeas; coilN++;
        }
        exitM += exitStep; coilM += exitStep;
        if (exitM >= SHEET_M) cutSheet();
        // ---- eject, alarms, trends, panel ----
        if (ctl.get("k_eject") == 1 && on) eject();
        tSpd.add((float) lineV); tDev.add((float) gaugeDev); tCoat.add((float) coatMeas); tPot.add((float) potT); tF4.add((float) force[3]);
        alarms(on);
        panel(on);
        if (lineV > 0 && world.getTotalWorldTime() % 80 < 20) PackSounds.play(world, pos, "machine.mill_bang", 0.35f, 0.6f + (float) (lineV / 300));
    }
    double tinUse;

    void flag(int bit, String g, String why) {
        if ((sheetFlags & (1 << bit)) != 0) return;
        sheetFlags |= 1 << bit;
        if (g.equals("R")) sheetFlags |= 1 << 30;
        sheetWhy += (sheetWhy.isEmpty() ? "" : ", ") + why;
    }

    void cutSheet() {
        int p = prod();
        boolean rej = (sheetFlags & (1 << 30)) != 0, b = sheetFlags != 0 && !rej;
        String grade = rej ? "R" : b ? "B" : "A";
        String spec = String.format(Locale.ROOT, "%.2f mm %s", gauge(), coatName());
        ItemStack s = rej ? scrapOut(1) : ItemShape8.make(p == 0 ? ItemShape8.Prod.GALV_SHEET : p == 1 ? ItemShape8.Prod.TINPLATE : ItemShape8.Prod.CR_SHEET, grade, spec);
        if (!give(s)) { exitM = SHEET_M; if (started) { started = false; event("RECOILER FULL - line stopped (empty the finished-sheet bin)"); } return; }
        exitM -= SHEET_M;
        coilSheets++;
        if (rej) madeR++; else if (b) madeB++; else madeA++;
        note(String.format(Locale.ROOT, "SHEET %d.%d %s grade %s%s", coilNo, coilSheets, spec, grade, sheetWhy.isEmpty() ? "" : " (" + sheetWhy + ")"));
        PackSounds.play(world, pos, "machine.saw", 0.4f, 1.6f);
        sheetFlags = 0; sheetWhy = "";
        if (coilSheets >= 8) cutCoil(null);
    }

    void cutCoil(EntityPlayer p) {
        if (coilM < 1) return;
        String r = String.format(Locale.ROOT, "COIL %d: %.0f m, %d sheets, gauge ±%.2f %%, %s %s", coilNo, coilM, coilSheets, coilN > 0 ? coilDevSum / coilN : 0, coatName(), prod() == 0 && coilN > 0 ? f0(coilCoatSum / coilN) + " g/m²" : "");
        coils.add(0, r); while (coils.size() > 12) coils.remove(coils.size() - 1);
        event(r + (p == null ? "" : " (cut by " + p.getName() + ")"));
        coilNo++; coilSheets = 0; coilM = 0; coilDevSum = 0; coilCoatSum = 0; coilN = 0;
    }

    void stripBreak(String why) {
        if (broken) return;
        broken = true; threaded = false; started = false; lineV = 0;
        trip("brk", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "STRIP BREAK at cold line " + tag() + " (" + why + ") - THREAD the strip again");
        PackSounds.play(world, pos, "machine.clunk", 1.2f, 0.5f);
        give(scrapOut(1));
    }

    void trip(String k, AlarmManager.Cat c, AlarmManager.Sev s, String text) { AlarmManager.get(world).raise(world, akey(k), c, s, text, pos, false); event("TRIP " + text); }

    String startWeld(EntityPlayer p) {
        if (weldT > 0) return "§eWelding already";
        if (entryM > 0.5) return "§7The entry coil still has " + f0(entryM) + " m - the welder joins the next one when it runs out";
        if (take(0, Shape8Tile::plate, 1).isEmpty()) return "§cEntry coil bay empty - put hot-rolled plate in it";
        weldT = 12;
        event("WELDER joining a new coil" + (p == null ? " (AUTO)" : " (" + p.getName() + ")"));
        PackSounds.play(world, pos, "machine.welding", 0.8f, 1f);
        return "§bWelding the next coil on (12 s) - the accumulator feeds the line meanwhile";
    }

    void alarms(boolean on) {
        alarm("acc", on && started && acc < 5 && weldT == 0 && entryM <= 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "ACCUMULATOR EMPTY at cold line " + tag() + " - no entry coil: fill the entry bay (AUTO WELD) - the line stands");
        alarm("acid", on && acidC < 7, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "PICKLE ACID WEAK at cold line %s: HCl %.1f %%, iron %.0f g/L - press REGEN", tag(), acidC, acidFe));
        alarm("scale", on && lineV > 0 && scale > 0.25, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "UNDER-PICKLED STRIP at cold line " + tag() + " - slow down, heat the acid or regenerate it");
        alarm("pot", on && prod() == 0 && (potT < 448 || potT > 470 || potKg < 300) && lineV > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "ZINC POT FAULT at cold line %s: %.0f °C, %.0f kg", tag(), potT, potKg));
        alarm("coat", on && prod() == 0 && lineV > 0 && (coatMeas < coatTarget() * 0.95 || coatMeas > coatTarget() * 1.3), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "COATING OFF TARGET at cold line %s: %.0f g/m² for %s - knife pressure / gap or CWC", tag(), coatMeas, coatName()));
        alarm("dross", on && dross > 6, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "DROSS BUILD-UP in the zinc pot at cold line " + tag() + " - SKIM");
        alarm("roll", on && rollKm[3] > 50, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "WORK ROLLS WORN at cold line %s (%.0f km) - ROLL CHANGE", tag(), rollKm[3]));
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Cold line " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        put("run", on && lineV > 0); put("thr", on && threaded); put("brk", on && broken); put("weldl", on && weldT > 0); put("accl", on && acc < 10);
        put("acidl", on && acidC < 7); put("potl", on && prod() == 0 && (potT < 448 || potT > 470 || potKg < 300)); put("coatl", on && lineV > 0 && prod() == 0 && (coatMeas < coatTarget() * 0.95 || coatMeas > coatTarget() * 1.3));
        put("rolll", on && rollKm[3] > 50); put("fulll", on && outFree() == 0); put("esdl", powered() && dcsEsd); put("agcl", on && agc()); put("cwcl", on && cwc());
        put("galvl", on && prod() == 0); put("tinl", on && prod() == 1); put("crl", on && prod() == 2); put("regl", on && regenT > 0); put("skml", on && skimT > 0);
        put("g_spd", (int) Math.round(lineV / 180 * 100)); put("g_acc", (int) Math.round(acc / ACC_CAP * 100));
        for (int i = 0; i < 4; i++) put("g_f" + (i + 1), (int) Math.round(force[i] / STAND_MN * 100));
        put("g_pot", (int) Math.round(Math.max(0, Math.min(100, (potT - 430) / 60 * 100))));
        put("g_coat", prod() == 2 ? 0 : (int) Math.round(Math.min(100, coatMeas / Math.max(0.1, coatTarget()) * 50)));
        put("g_acid", (int) Math.round(acidC / 16 * 100));
        text("d_spd", String.format(Locale.ROOT, "%.0f M/MIN", lineV));
        text("d_gauge", String.format(Locale.ROOT, "%.3f %+.1f%%", gauge() * (1 + gaugeDev / 100), gaugeDev));
        text("d_coat", prod() == 2 ? "BARE CR" : String.format(Locale.ROOT, "%s %.0fG", coatName(), coatMeas));
        text("d_pot", prod() == 0 ? String.format(Locale.ROOT, "POT %.0fC %.0fKG", potT, potKg) : prod() == 1 ? "TIN CELLS " + metalIngots() + " ANODES" : "POT BYPASSED");
        text("d_fce", String.format(Locale.ROOT, "FCE %.0fC", furnT));
        text("d_acid", String.format(Locale.ROOT, "HCL %.1f%% %.0fC", acidC, acidT));
        text("d_coil", String.format(Locale.ROOT, "COIL %d SH %d", coilNo, coilSheets));
        text("d_msg", !runKey() ? "RUN KEY OFF" : broken ? "STRIP BROKEN - THREAD" : !threaded ? "THREADING" : weldT > 0 ? "WELDING " + weldT + "S" : started ? (lineV < spdSet() - 1 ? "ACCEL / ACC LOW" : "RUNNING") : "READY - START");
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { started = false; lineV = 0; event("E-STOP (" + who(p) + ")"); } return estop() ? "§cE-STOP - the whole line stops" : "§aE-stop released"; }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zin": return openStore(p, 0);
            case "zzn": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start":
                if (!runKey()) return "§cRUN key is OFF"; if (estop()) return "§cE-STOP is in"; if (dcsEsd) return "§cDCS factory ESD active";
                if (!threaded) return "§cStrip not threaded - THREAD it";
                if (rollT_ > 0) return "§eRoll change in progress";
                if (acc <= 0 && entryM <= 0) return "§cNo strip in the entry - put plate in the entry bay and WELD";
                if (prod() == 0 && potKg < 200) return "§cZinc pot nearly empty - put zinc ingots in";
                if (prod() == 0 && potT < 445) return String.format(Locale.ROOT, "§cZinc pot still heating (%.0f °C) - the zinc melts at 420, galvanize from 450", potT);
                started = true; event("LINE START " + PROD[prod()] + " " + gauge() + " mm " + coatName() + " at " + spdSet() + " m/min (" + who(p) + ")");
                PackSounds.play(world, pos, "grid.motor_start", 1f, 0.7f);
                return "§aLine starting - " + spdSet() + " m/min";
            case "stop": started = false; event("LINE STOP (" + who(p) + ")"); return "§eLine ramping down";
            case "weld": return startWeld(p);
            case "thread":
                if (threaded) return "§7The strip is threaded";
                if (lineV > 0) return "§cStop the line first";
                threadT = 20; event("THREADING the strip through the line (" + who(p) + ")"); return "§bThreading (20 s)";
            case "rollchg":
                if (lineV > 0 || started) return "§cRoll change needs the line STOPPED";
                if (rollT_ > 0) return "§eRoll change in progress";
                rollT_ = 30; event("WORK ROLL CHANGE started (" + who(p) + ")"); PackSounds.play(world, pos, "machine.jack", 0.8f, 0.8f); return "§bChanging the work rolls (30 s)";
            case "regen":
                if (regenT > 0) return "§eRegeneration running"; regenT = 60; event("ACID REGEN started (" + who(p) + ")"); return "§bAcid regeneration plant running (60 s, 600 kW)";
            case "skim":
                if (prod() != 0) return "§7No zinc pot in use"; if (skimT > 0) return "§eSkimming"; skimT = 15; return "§bSkimming the top dross (15 s)";
            case "cut": cutCoil(p); return "§7Flying shear - coil cut";
            default: return null;
        }
    }

    // ---- the screen ------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Cold Rolling + " + (prod() == 0 ? "Galvanizing" : prod() == 1 ? "Tinning" : "Annealing") + " Line " + tag(),
                (lineV > 0 ? "§aRUN " : broken ? "§cSTRIP BROKEN " : "§7STOP ") + String.format(Locale.ROOT, "§f%.0f m/min %.2f mm %s", lineV, gauge(), coatName()), page,
                "OVERVIEW", "TRENDS", "MILL", "COATING", "QUALITY", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        switch (page) {
            case 1 -> {
                s.pen("SPEED m/min", 0xFFFFFF, 0, 200, spdSet(), tSpd.get()).pen("GAUGE %", 0x60FF60, -5, 5, 0, tDev.get())
                        .pen(prod() == 1 ? "TIN g/m²" : "COAT g/m²", 0x40C0FF, 0, prod() == 1 ? 25 : 400, prod() == 2 ? Double.NaN : coatTarget(), tCoat.get())
                        .pen("POT °C", 0xFFB020, 430, 490, ZTEMP[ix("s_ztemp", 5)], tPot.get()).pen("F4 MN", 0xFF6060, 0, 20, Double.NaN, tF4.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Exit gauge §f%.3f mm §7(%+.2f %%) · AGC %s · roll temp §f%.0f °C §7· flatness §f%.0f I", gauge() * (1 + gaugeDev / 100), gaugeDev, agc() ? "§aON" : "§cOFF", rollT, flat));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_spd", "SPEED " + spdSet(), Pg.BLUE).button("k_agc", "AGC", agc() ? Pg.GREEN : Pg.GREY).button("k_cwc", "CWC", cwc() ? Pg.GREEN : Pg.GREY);
            }
            case 2 -> {
                s.line("§7Stand  §fentry → exit mm   red %   force MN   power MW   roll km");
                double e = 0;
                for (int i = 0; i < 4; i++) {
                    double red = (1 - h[i + 1] / Math.max(1e-6, h[i])) * 100;
                    s.line(String.format(Locale.ROOT, "%s S%d   §f%.3f → %.3f   %4.1f   %5.2f   %4.2f   %5.1f", force[i] > STAND_MN * 0.9 ? "§c" : "§a", i + 1, h[i], h[i + 1], red, force[i], power[i], rollKm[i]));
                    e += Math.log(h[i] / Math.max(1e-6, h[i + 1]));
                }
                s.line(String.format(Locale.ROOT, "§7Total reduction §f%.0f %% §7(true strain %.2f) · schedule §f%s §7· interstand tension §f%d MPa §7· emulsion %s · μ %.2f",
                        (1 - gauge() / H_IN) * 100, e, SCHED[sched()], tens(), emul() ? "§aON" : "§cOFF", emul() ? 0.05 : 0.09));
                for (int i = 0; i < 4; i++) s.bar("STAND " + (i + 1), force[i], STAND_MN, force[i] > STAND_MN * 0.9 ? R : G, String.format(Locale.ROOT, "%.1f MN %.2f MW", force[i], power[i]));
                s.bar("ROLLS", rollKm[3], 60, rollKm[3] > 50 ? R : G, f0(rollKm[3]) + " km (change at 50)");
                s.bar("ROLL TEMP", rollT, 120, rollT > 85 ? R : G, f0(rollT) + " °C");
                s.button("s_gauge", "GAUGE " + gauge(), Pg.BLUE).button("s_sched", SCHED[sched()], Pg.PURPLE).button("s_tens", "TENSION " + TENS_N[ix("s_tens", 3)], Pg.PURPLE).button("s_emul", "EMULSION", emul() ? Pg.GREEN : Pg.GREY)
                        .button("k_agc", "AGC", agc() ? Pg.GREEN : Pg.GREY).button("rollchg", "ROLL CHANGE", Pg.AMBER).button("thread", "THREAD", Pg.BLUE).button("s_lev", "LEVELLER " + LEV[ix("s_lev", 3)] + "%", Pg.GREY);
            }
            case 3 -> {
                if (prod() == 0) {
                    s.line(String.format(Locale.ROOT, "§7Zinc pot §f%.0f °C §7(set %d) · §f%.0f kg §7(%d ingots in the bin, 1 = 50 kg) · dross §f%.1f %%", potT, ZTEMP[ix("s_ztemp", 5)], potKg, metalIngots(), dross));
                    s.line(String.format(Locale.ROOT, "§7Air knives §f%.0f kPa §7(%s) gap §f%d mm §7· line §f%.0f m/min §7→ §f%.0f g/m² §7per side", kpa, cwc() ? "§aCWC auto" : "manual", KGAP[ix("s_kgap", KGAP.length)], lineV, lineV > 0 ? coatSide(lineV, KGAP[ix("s_kgap", KGAP.length)], kpa) : 0));
                    s.line(String.format(Locale.ROOT, "§7X-ray gauge §f%.0f g/m² §7total, target §f%s §7(A: 100-115 %%, B: 95-130 %%) · passivation %s", coatMeas, coatName(), ctl.get("s_pass") == 1 ? "§aON" : "§cOFF"));
                    s.bar("POT TEMP", potT - 430, 60, potT < 450 || potT > 468 ? R : G, f0(potT) + " °C");
                    s.bar("POT LEVEL", potKg, POT_CAP, potKg < 300 ? R : G, f0(potKg) + " kg");
                    s.bar("COATING", coatMeas, coatTarget() * 2, coatMeas < coatTarget() * 0.95 ? R : coatMeas > coatTarget() * 1.3 ? A : G, f0(coatMeas) + " / " + coatName());
                    s.bar("DROSS", dross, 10, dross > 6 ? A : G, f1s(dross) + " %");
                } else if (prod() == 1) {
                    s.line(String.format(Locale.ROOT, "§7Electrolytic tinning cells: §f%s §7- coating §f%.2f g/m² §7(target %.1f) · tin anodes §f%d ingots §7(1 = 50 kg) · used %.1f kg", coatName(), coatMeas, coatTarget(), metalIngots(), tinUse));
                    s.line("§7The zinc pot is bypassed; the flow-melt reflows the tin after plating.");
                } else s.line("§7Continuous annealing only - coating bypassed. Oil the strip (OIL) against rust.");
                s.line(String.format(Locale.ROOT, "§7Annealing furnace §f%.0f °C §7(set %d; 740-780 recrystallises cleanly)", furnT, FTEMP[ix("s_ftemp", 4)]));
                s.button("s_prod", "PRODUCT " + PROD[prod()], Pg.PURPLE).button("s_coat", "CLASS " + coatName(), Pg.BLUE).button("s_ztemp", "POT " + ZTEMP[ix("s_ztemp", 5)] + "C", Pg.AMBER).button("s_kpa", "KNIFE " + KPA[ix("s_kpa", KPA.length)] + "KPA", Pg.GREY)
                        .button("s_kgap", "GAP " + KGAP[ix("s_kgap", KGAP.length)] + "MM", Pg.GREY).button("k_cwc", "CWC", cwc() ? Pg.GREEN : Pg.GREY).button("skim", "SKIM DROSS", Pg.AMBER).button("s_pass", "PASSIVATE", ctl.get("s_pass") == 1 ? Pg.GREEN : Pg.GREY)
                        .button("s_ftemp", "FCE " + FTEMP[ix("s_ftemp", 4)] + "C", Pg.AMBER).button("s_oil", "OIL", ctl.get("s_oil") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 4 -> {
                s.line(String.format(Locale.ROOT, "§7Made: §aA %d   §eB %d   §cRejected %d §7(→ steel scrap)", madeA, madeB, madeR));
                s.line(String.format(Locale.ROOT, "§7Current sheet §f%.0f / %.0f m §7- %s", exitM, SHEET_M, sheetFlags == 0 ? "§aclean so far" : ((sheetFlags & (1 << 30)) != 0 ? "§cREJECT: " : "§eB: ") + sheetWhy));
                for (String c : coils) s.line("§f" + c);
                if (coils.isEmpty()) s.line("§8(no coils finished yet)");
                s.button("cut", "CUT COIL", Pg.GREY).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> logLines(s);
            default -> {
                boolean r = lineV > 0;
                int cS = r ? 0x2A70D0 : 0x404850;
                s.box(1, 28, 8, 12, entryM > 0 ? 0x2A70D0 : Gy, "UNCOIL/" + f0(entryM) + "m", "weld");
                s.box(11, 30, 7, 8, weldT > 0 ? 0xD0A020 : Gy, "WELD/" + (weldT > 0 ? weldT + "s" : autoWeld() ? "AUTO" : "MAN"), "s_weld");
                s.box(20, 10, 7, 30, acc < 10 ? 0xC03020 : 0x3A6A8A, "ACC/" + f0(acc / ACC_CAP * 100) + "%", "");
                s.box(29, 30, 11, 9, acidC < 7 ? 0xC08010 : 0x4A7A40, "PICKLE/" + f1s(acidC) + "%", "regen");
                for (int i = 0; i < 4; i++) s.box(42 + i * 4.5, 24, 3.8, 15, force[i] > STAND_MN * 0.9 ? 0xC03020 : r ? 0x2A8A50 : Gy, "S" + (i + 1), "");
                s.box(61, 6, 8, 30, furnT > 700 ? 0xA04020 : Gy, "FCE/" + f0(furnT), "s_ftemp");
                s.box(71, 34, 8, 10, prod() == 0 ? (potT >= 450 ? 0x8A8A9A : 0xC03020) : Gy, prod() == 1 ? "TIN" : "POT/" + f0(potT), "skim");
                s.box(71, 24, 8, 6, prod() == 0 ? 0x4060A0 : Gy, "KNIFE/" + f0(kpa), "k_cwc");
                s.box(81, 28, 7, 10, 0x505A60, "LEVEL", "s_lev");
                s.box(90, 28, 9, 12, outFree() == 0 ? 0xC03020 : r ? 0x2A70D0 : Gy, "RECOIL/" + coilSheets, "cut");
                s.pipe(9, 34, 11, 34, cS, r); s.pipe(18, 34, 20, 34, cS, r); s.pipe(27, 34, 29, 34, cS, r); s.pipe(40, 34, 42, 34, cS, r);
                s.pipe(59, 32, 61, 32, cS, r); s.pipe(69, 32, 71, 32, cS, r); s.pipe(79, 30, 81, 30, cS, r); s.pipe(88, 33, 90, 33, cS, r);
                s.bar("SPEED", lineV, 180, r ? G : Gy, String.format(Locale.ROOT, "%.0f / %d m/min", lineV, spdSet()));
                s.bar("ACCUMULATOR", acc, ACC_CAP, acc < 10 ? R : G, f0(acc) + " m");
                s.bar("GAUGE", Math.abs(gaugeDev), 5, Math.abs(gaugeDev) > 1.5 ? A : G, String.format(Locale.ROOT, "%.3f mm %+.2f %%", gauge() * (1 + gaugeDev / 100), gaugeDev));
                s.bar(prod() == 1 ? "TIN" : "COATING", coatMeas, Math.max(1, coatTarget() * 2), prod() == 2 ? Gy : G, prod() == 2 ? "bare" : f0(coatMeas) + " g/m² " + coatName());
                s.bar("PICKLING", Math.min(tRes, 60), 60, scale > 0 ? R : G, String.format(Locale.ROOT, "%.0f s in the acid, needs %.0f s", Math.min(tRes, 999), tReq));
                s.bar("ENTRY BAY", count(0, Shape8Tile::plate), 64, G, count(0, Shape8Tile::plate) + " plates");
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("weld", "WELD", Pg.AMBER).button("s_spd", "SPEED " + spdSet(), Pg.BLUE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Cold rolling line " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s %s · %.0f m/min · %.2f mm %s · A%d B%d R%d", PROD[prod()], lineV > 0 ? "RUN" : broken ? "STRIP BROKEN" : "STOP", lineV, gauge(), coatName(), madeA, madeB, madeR);
    }
    @Override public int wiredLamp() { return !live() ? 3 : broken || outFree() == 0 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("speed", lineV); m.put("gaugeMm", gauge()); m.put("coat", coatMeas); m.put("potC", potT); m.put("sheetsA", madeA); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setDouble("entryM", entryM); t.setDouble("acc", acc); t.setDouble("exitM", exitM); t.setDouble("acidC", acidC); t.setDouble("acidT", acidT); t.setDouble("acidFe", acidFe);
        t.setDouble("furnT", furnT); t.setDouble("potT", potT); t.setDouble("potKg", potKg); t.setDouble("dross", dross); t.setDouble("kpa", kpa); t.setDouble("rollT", rollT); t.setDouble("tinUse", tinUse);
        for (int i = 0; i < 4; i++) t.setDouble("rk" + i, rollKm[i]);
        t.setBoolean("started", started); t.setBoolean("thr", threaded); t.setBoolean("brk", broken);
        t.setInteger("weldT", weldT); t.setInteger("regenT", regenT); t.setInteger("threadT", threadT); t.setInteger("rcT", rollT_); t.setInteger("skimT", skimT);
        t.setInteger("coilNo", coilNo); t.setInteger("coilSh", coilSheets); t.setDouble("coilM", coilM); t.setInteger("mA", madeA); t.setInteger("mB", madeB); t.setInteger("mR", madeR);
        t.setInteger("flags", sheetFlags); t.setString("why", sheetWhy);
        t.setString("coils", String.join("\n", coils));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        entryM = t.getDouble("entryM"); acc = t.getDouble("acc"); exitM = t.getDouble("exitM"); acidC = t.hasKey("acidC") ? t.getDouble("acidC") : 16; acidT = t.hasKey("acidT") ? t.getDouble("acidT") : 25; acidFe = t.getDouble("acidFe");
        furnT = t.hasKey("furnT") ? t.getDouble("furnT") : 25; potT = t.hasKey("potT") ? t.getDouble("potT") : 25; potKg = t.getDouble("potKg"); dross = t.getDouble("dross"); kpa = t.hasKey("kpa") ? t.getDouble("kpa") : 40; rollT = t.hasKey("rollT") ? t.getDouble("rollT") : 30; tinUse = t.getDouble("tinUse");
        for (int i = 0; i < 4; i++) rollKm[i] = t.getDouble("rk" + i);
        started = t.getBoolean("started"); threaded = !t.hasKey("thr") || t.getBoolean("thr"); broken = t.getBoolean("brk");
        weldT = t.getInteger("weldT"); regenT = t.getInteger("regenT"); threadT = t.getInteger("threadT"); rollT_ = t.getInteger("rcT"); skimT = t.getInteger("skimT");
        coilNo = Math.max(1, t.getInteger("coilNo")); coilSheets = t.getInteger("coilSh"); coilM = t.getDouble("coilM"); madeA = t.getInteger("mA"); madeB = t.getInteger("mB"); madeR = t.getInteger("mR");
        sheetFlags = t.getInteger("flags"); sheetWhy = t.getString("why");
        coils.clear(); for (String c : t.getString("coils").split("\n")) if (!c.isEmpty()) coils.add(c);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        for (double[] w : SCHED_W) {
            double[] hh = passes(H_IN, 0.6, w);
            if (Math.abs(hh[4] - 0.6) > 1e-9 || Math.abs(hh[0] - H_IN) > 1e-9) bad.add("schedule ends wrong");
            for (int i = 0; i < 4; i++) if (hh[i + 1] >= hh[i]) bad.add("a stand that does not reduce");
        }
        // EVEN schedule to 0.6 mm with emulsion and normal tension: every stand 4-15 MN (a real tandem mill's range)
        double[] hh = passes(H_IN, 0.6, SCHED_W[0]);
        double e = 0;
        for (int i = 0; i < 4; i++) {
            double f = rollForce(hh[i], hh[i + 1], e, 80, 0.05);
            if (f < 4 || f > 15) bad.add(String.format(Locale.ROOT, "stand %d force %.1f MN out of 4-15", i + 1, f));
            e += Math.log(hh[i] / hh[i + 1]);
        }
        // dry rolling (no emulsion) and no tension take more force
        if (rollForce(1.0, 0.7, 1.0, 0, 0.09) <= rollForce(1.0, 0.7, 1.0, 80, 0.05)) bad.add("friction / tension do not raise the force");
        // air knives: 120 m/min, 10 mm, 40 kPa = about Z275; more pressure = thinner
        double z = 2 * coatSide(120, 10, 40);
        if (Math.abs(z - 280) > 15) bad.add(String.format(Locale.ROOT, "knife model gives %.0f g/m² at 120/10/40 (Z275 expected)", z));
        if (coatSide(120, 10, 80) >= coatSide(120, 10, 40)) bad.add("more knife pressure does not thin the coating");
        // pickling: hotter / stronger acid needs less time
        if (pickleNeed(85, 16, 0) >= pickleNeed(60, 16, 0) || pickleNeed(80, 16, 0) >= pickleNeed(80, 6, 0)) bad.add("pickling kinetics");
        // mass: one 48 m plate at 3 mm makes 48*3/0.6 = 240 m of 0.6 mm = 2 sheets
        if (Math.abs(COIL_M * H_IN / 0.6 / SHEET_M - 2) > 1e-9) bad.add("strip mass balance");
        return bad;
    }
}
