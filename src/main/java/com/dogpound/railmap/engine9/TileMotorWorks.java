package com.dogpound.railmap.engine9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.power7.TileMotorBench;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import java.util.*;
import java.util.function.Predicate;

/**
 * Traction Motor Works (batch 9 #9): a coil winding machine, a vacuum-pressure impregnation (VPI) plant with its cure
 * oven, a rotor bay with a two-plane dynamic balancing machine, and final assembly - which hands the motor to the
 * existing Traction Motor Test Bench (power7) for its acceptance tests.
 * <ol>
 *   <li>WINDING: NEW STATOR takes a laminated core, slot insulation and copper; the winder (WINDER key) forms and
 *   inserts the coils (AC 36 form-wound coils, DC 8 field coils). Wire TENSION LOW leaves loose coils, HIGH nicks the
 *   insulation (a shorted turn); SPEED FAST miscounts turns. SURGE CHECK finds bad coils, REWIND fixes one.</li>
 *   <li>VPI: PREHEAT in the oven (drives the moisture out), into the tank, close the LID, VACUUM below 1 mbar and hold
 *   (LEAK TEST: rise rate ≤ 5 mbar/min - a worn lid SEAL won't make it), FILL resin under vacuum (it only draws with a
 *   vacuum; cold resin is thick), PRESSURE 6 bar and hold (thick resin needs longer), VENT, DRAIN back to storage,
 *   then CURE at 160 °C with the stator ROTATING (or the resin drips out of the slots). The resin storage tank wants
 *   its CHILLER: warm resin ages and finally gels.</li>
 *   <li>ROTOR: AC = copper cage bars + induction-brazed end rings (BRAZE temperature matters); DC = armature coils + a
 *   commutator, SKIM it to ≤ 0.025 mm runout. BALANCE: SPIN measures both planes, CORRECT adds a weight in the
 *   selected plane from the LAST reading (a stale reading over-corrects; plane L moves R 15 % too) - to ISO 1940
 *   G2.5 at 3600 rpm.</li>
 *   <li>ASSEMBLE (2 bearings), then SEND TO BENCH: into the nearest empty Traction Motor Test Bench within 16 blocks,
 *   else the motors-out bin. The motor's true condition comes from how it was built - the bench finds it out.</li>
 * </ol>
 * 12 V + 480 V 3φ.
 */
public class TileMotorWorks extends Shape8Tile {
    static final String[] TYPE = {"AC", "DC"};
    static final int[] COILS = {36, 8}, STATOR_CU = {6, 3}, ROTOR_CU = {3, 4};
    static final double[] ROTOR_KG = {450, 600};
    static final String[] TENS = {"LOW", "NORM", "HIGH"}, WSPD = {"SLOW", "NORM", "FAST"}, BRAZE = {"LOW", "NORM", "HIGH"}, PREG = {"4 BAR", "6 BAR", "8 BAR"}, OVSP = {"120 C", "160 C"};
    static final double[] WRATE = {0.4, 1.0, 1.8}, MISCOUNT = {0.003, 0.015, 0.06}, NICK = {0.0, 0.005, 0.05}, LOOSE = {0.03, 0, 0};
    static final double[] PREG_MBAR = {5013, 7013, 9013};
    static final double ATM = 1013, VAC_OK = 1.0, RELIEF = 8500, TANK_L = 400, SUBMERGE_L = 120, ABSORB_L = 8, DRUM_L = 25, G = 2.5, RPM = 3600, TIR_MAX = 0.025;
    static final double VAC_DWELL = 1200, PRES_DWELL = 1800, PREHEAT_S = 7200, CURE_S = 4 * 3600;
    static final String[] LOC = {"WINDER", "OVEN PREHEAT", "VPI TANK", "OVEN CURE", "READY"};

    // ---- stator ----------------------------------------------------------------------------------------------------------
    int sType = -1, sLoc = -1, coilsN, wound;
    double wProg, loose, moisture = 1, statorT = 25, vacDwell, presDwell, minVac = ATM, cure, drip, imp = -1;
    int[] miscount = new int[0], nick = new int[0], found = new int[0];
    boolean filled, drained;
    // ---- VPI plant -------------------------------------------------------------------------------------------------------
    double P = ATM, tankL, resinL = 0, resinT = 22, resinAge, sealWear, ovT = 25, leakT, leakP0, leakRate = -1;
    boolean fillV, pressV, ventV, drainV, gelled;
    // ---- rotor -----------------------------------------------------------------------------------------------------------
    int rType = -1, skims;
    double rotorT, brazeQ = 1, tir = -1, uLx, uLy, uRx, uRy, mLx, mLy, mRx, mRy, spinT;
    boolean rotorDone, fresh;
    // ---- out -------------------------------------------------------------------------------------------------------------
    int made, toBench;
    final List<String> records = new ArrayList<>();
    final Trend tVac = new Trend(240), tPres = new Trend(240), tOven = new Trend(240), tResin = new Trend(240);
    String msg = "";
    int pumpS;

    public TileMotorWorks() {
        super(new Supply(Elec.Level.AC480), new String[]{"Copper + insulation", "VPI resin drums", "Cores, shafts, bearings, seals", "Motors out"}, new int[]{18, 9, 18, 9}, new boolean[]{true, true, true});
        for (String[] d : new String[][]{{"s_tens", "1"}, {"s_wspd", "1"}, {"s_braze", "1"}, {"s_preg", "1"}, {"s_ovsp", "0"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    // ---- materials -------------------------------------------------------------------------------------------------------
    static boolean ip(ItemStack s, ItemPart.Part p) { return !s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == p; }
    static Predicate<ItemStack> P(ItemPart.Part p) { return s -> ip(s, p); }
    static boolean copper(ItemStack s) { return ore(s, "ingotCopper") || ip(s, ItemPart.Part.WINDING); }
    static boolean resin(ItemStack s) { return ore(s, "slimeball", "itemResin", "materialResin", "itemRubber", "materialRubber"); }
    @Override protected boolean accepts(int k, ItemStack s) {
        if (k == 0) return copper(s) || ip(s, ItemPart.Part.INSULATOR);
        if (k == 1) return resin(s);
        return k == 2 && (ip(s, ItemPart.Part.CORE) || ip(s, ItemPart.Part.SHAFT) || ip(s, ItemPart.Part.BEARING) || ip(s, ItemPart.Part.SEAL));
    }
    /** copper units in the bin: an ingot = 1, a Winding = 4 */
    int cuUnits() { int n = 0; for (int i = 0; i < stores[0].getSizeInventory(); i++) { ItemStack s = stores[0].getStackInSlot(i); if (ip(s, ItemPart.Part.WINDING)) n += 4 * s.getCount(); else if (copper(s)) n += s.getCount(); } return n; }
    boolean takeCu(int n) {
        if (cuUnits() < n) return false;
        while (n > 0) {
            if (n >= 4 && count(0, P(ItemPart.Part.WINDING)) > 0) { take(0, P(ItemPart.Part.WINDING), 1); n -= 4; }
            else if (count(0, s -> ore(s, "ingotCopper")) > 0) { take(0, s -> ore(s, "ingotCopper"), 1); n--; }
            else { take(0, P(ItemPart.Part.WINDING), 1); n = 0; }
        }
        return true;
    }

    // ---- controls --------------------------------------------------------------------------------------------------------
    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int typeSel() { return ix("s_type", 2); }
    boolean lidShut() { return ctl.get("s_lid") == 1; }
    boolean pump() { return ctl.get("k_vac") == 1 && live() && !estop(); }
    boolean chiller() { return ctl.get("k_chill") == 1 && live(); }
    boolean oven() { return ctl.get("k_oven") == 1 && live() && !estop(); }
    boolean rotating() { return ctl.get("k_rot") == 1 && live(); }
    boolean winder() { return ctl.get("k_wind") == 1 && live() && !estop() && !dcsEsd; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    int plane() { return ix("s_plane", 2); }
    double ovSet() { return ix("s_ovsp", 2) == 0 ? 120 : 160; }

    // ---- the physics (static: the self-test runs them) -------------------------------------------------------------------
    /** VPI resin viscosity (cP) at T °C and age */
    static double visc(double T, double age) { return 250 * Math.exp(0.045 * (25 - T)) * (1 + age); }
    /** resin ageing per hour at T (doubles every 8 K) */
    static double agePerH(double T) { return 0.01 * Math.pow(2, (T - 20) / 8); }
    /** ISO 1940 permissible residual unbalance per plane (g·mm) */
    static double uPer(double kg) { return 9549 * G * kg / RPM / 2; }
    /** fill rate (L per real second at speedup 1) - only a vacuum draws the resin over */
    static double fillRate(double pMbar, double viscCp) { return Math.max(0, 2.0 * (ATM - pMbar) / ATM * 300 / viscCp); }
    /** the impregnation a cycle reached (0..1) */
    static double impregnation(double vacDwell, double minVac, double presDwell, double viscCp, double moisture, double drip) {
        double vq = Math.min(1, vacDwell / VAC_DWELL) * (minVac <= VAC_OK ? 1 : minVac <= 5 ? 0.85 : 0.6);
        double pq = Math.min(1, presDwell / (PRES_DWELL * Math.max(1, viscCp / 250)));
        return Math.max(0, vq * (0.3 + 0.7 * pq) * (1 - 0.35 * moisture) * (1 - drip));
    }
    /** the true condition (%) of the motor this build makes - what the test bench will find */
    static double condition(double imp, double cure, int miscounts, int nicks, double loose, double brazeQ, double balRatio, boolean dc, double tir) {
        double c = 100 * (0.55 + 0.45 * imp) * Math.min(1, 0.6 + 0.4 * cure) * (1 - 0.25 * Math.min(1, loose)) * brazeQ;
        if (miscounts > 0) c *= 0.6;
        if (nicks > 0) c *= 0.45;
        if (balRatio > 1) c *= 0.75; else if (balRatio > 0.6) c *= 0.97;
        if (dc && tir > TIR_MAX) c *= 0.8;
        return Math.max(5, Math.min(100, c));
    }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 20_000;
        if (winder() && sLoc == 0 && wound < coilsN) w += 15_000;
        if (oven()) w += ovT < ovSet() - 2 ? 60_000 : 18_000;
        if (pump()) w += 7_500;
        if (pressV && lidShut()) w += 11_000;
        if (chiller()) w += 8_000;
        if (spinT > 0) w += 22_000;
        if (rotorT > 0 && rType == 0) w += 50_000;
        return w;
    }

    // =====================================================================================================================
    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double sp = Engine9Config.motorSpeedup;
        wind(sp);
        vpi(on, sp);
        ovenTick(sp);
        rotorTick(sp);
        resinStore(sp);
        if (ctl.get("k_eject") == 1 && on) eject();
        tVac.add((float) Math.log10(Math.max(0.1, P))); tPres.add((float) ((P - ATM) / 1000)); tOven.add((float) ovT); tResin.add((float) resinT);
        alarms(on);
        panel(on);
    }

    void wind(double sp) {
        if (sLoc != 0 || wound >= coilsN || !winder()) return;
        wProg += WRATE[ix("s_wspd", 3)];                                      // coils per real second (the winder is not time-compressed)
        if (age % 40 < 20) PackSounds.play(world, pos, "machine.lathe", 0.4f, 1.3f);
        while (wProg >= 1 && wound < coilsN) {
            wProg -= 1;
            int t = ix("s_tens", 3), s = ix("s_wspd", 3);
            if (world.rand.nextDouble() < MISCOUNT[s]) miscount[wound] = 1;
            if (world.rand.nextDouble() < NICK[t]) nick[wound] = 1;
            loose += LOOSE[t];
            wound++;
            if (wound == coilsN) { ctl.set("k_wind", 0); event("STATOR WOUND: " + coilsN + " coils (" + TENS[t] + " tension, " + WSPD[s] + ") - SURGE CHECK it"); PackSounds.play(world, pos, "ui.beep_ok", 0.8f, 1f); }
        }
    }

    void vpi(boolean on, double sp) {
        double k = sp / 20;
        double leak = (lidShut() ? 0.02 + 0.18 * sealWear * sealWear : 400) * k;
        pumpS = pump() && lidShut() ? pumpS + 1 : 0;
        boolean pumping = pump() && leakT <= 0;
        if (ventV) P += (ATM - P) * 0.6;
        else if (pressV && lidShut() && on) P = Math.min(PREG_MBAR[ix("s_preg", 3)], P + 250 * k);
        else if (pumping) P = Math.max(0.05, P - P * 0.15 * k * 1.0) + leak;
        else P = Math.min(Math.max(P, ATM), P + leak);
        if (!lidShut()) P = Math.min(P, ATM) + (ATM - Math.min(P, ATM)) * 0.9;
        if (P > RELIEF) { P = RELIEF - 400; AlarmManager.get(world).raise(world, akey("relief"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "VPI RELIEF VALVE LIFTED at motor works " + tag() + " - regulator set too high", pos, false); note("RELIEF VALVE LIFTED"); }
        // the leak test: the pump valve shut, watch the rise
        if (leakT > 0) { leakT -= 1; if (leakT <= 0) { leakRate = (P - leakP0) / 10 * 60 / k; event(String.format(Locale.ROOT, "LEAK TEST: rise %.2f mbar/min (max 5.0) %s", leakRate, leakRate <= 5 ? "PASS" : "FAIL - change the lid SEAL")); } }
        if (sLoc == 2) {
            minVac = Math.min(minVac, P);
            if (P <= 1.5 && !filled) vacDwell += sp;
            // fill: resin drawn over from storage while there is a vacuum
            if (fillV && !gelled) {
                double v = visc(resinT, resinAge), q = Math.min(resinL, fillRate(P, v) * sp);
                resinL -= q; tankL += q; P = Math.min(ATM, P + q * 0.05);
                if (tankL >= SUBMERGE_L && !filled) { filled = true; fillV = false; event(String.format(Locale.ROOT, "STATOR SUBMERGED: %.0f L resin at %.0f cP drawn under %.1f mbar", tankL, v, P)); }
                if (resinL <= 0 && !filled) { fillV = false; note("RESIN STORAGE EMPTY during fill"); }
            }
            if (filled && P >= 5000 && tankL >= SUBMERGE_L) presDwell += sp;
            if (drainV && P >= ATM - 20 && tankL > 0) {
                if (!drained) { drained = true; imp = impregnation(vacDwell, minVac, presDwell, visc(resinT, resinAge), moisture, 0); tankL = Math.max(0, tankL - ABSORB_L); sealWear += 0.08;
                    event(String.format(Locale.ROOT, "DRAINING: impregnation %.0f %% (vac %.0f min ≤%.1f mbar, press %.0f min)", imp * 100, vacDwell / 60, minVac, presDwell / 60)); }
                double q = Math.min(tankL, 6 * sp);
                tankL -= q; resinL = Math.min(TANK_L, resinL + q);
                if (statorT > 60) resinT += q / Math.max(50, resinL) * (statorT - resinT) * 0.5;
                if (tankL <= 0) drainV = false;
            }
        } else if (drainV && tankL > 0) { double q = Math.min(tankL, 6 * sp); tankL -= q; resinL = Math.min(TANK_L, resinL + q); }
    }

    void ovenTick(double sp) {
        double k = sp / 20;
        if (oven()) ovT += Math.min(3 * k, Math.max(-1, ovSet() - ovT));
        else ovT += (25 - ovT) * 0.01 * k;
        boolean inOven = sLoc == 1 || sLoc == 3;
        statorT += ((inOven ? ovT : 25) - statorT) * 0.02 * k;
        if (sLoc == 1 && statorT >= 110) moisture = Math.max(0, moisture - sp / PREHEAT_S);
        if (sLoc == 3 && statorT >= 150 && cure < 1) {
            if (!rotating() && cure < 0.3) drip = Math.min(0.3, drip + sp / CURE_S * 0.8);
            double was = cure;
            cure = Math.min(1, cure + sp / CURE_S);
            if (was < 1 && cure >= 1) { event("CURE COMPLETE - 4 h at 160 °C" + (drip > 0.02 ? String.format(Locale.ROOT, " (%.0f %% of the resin dripped out - not rotated)", drip * 100) : "")); PackSounds.play(world, pos, "ui.beep_ok", 0.8f, 1f); }
        }
    }

    void rotorTick(double sp) {
        if (rotorT > 0) {
            rotorT -= sp / 20;
            if (rotorT <= 0) {
                rotorDone = true;
                double b = ix("s_braze", 3);
                brazeQ = rType == 1 ? 1 : b == 1 ? 0.98 + world.rand.nextDouble() * 0.02 : b == 0 ? 0.8 : 0.9;
                tir = rType == 1 ? 0.04 + world.rand.nextDouble() * 0.06 : 0;
                double a1 = world.rand.nextDouble() * Math.PI * 2, a2 = world.rand.nextDouble() * Math.PI * 2, m1 = 2000 + world.rand.nextDouble() * 4000, m2 = 2000 + world.rand.nextDouble() * 4000;
                uLx = m1 * Math.cos(a1); uLy = m1 * Math.sin(a1); uRx = m2 * Math.cos(a2); uRy = m2 * Math.sin(a2); fresh = false;
                event(rType == 0 ? String.format(Locale.ROOT, "CAGE ROTOR brazed (%s) - joint quality %.0f %%", BRAZE[ix("s_braze", 3)], brazeQ * 100) : String.format(Locale.ROOT, "ARMATURE wound, risers TIG-welded - commutator runout %.3f mm", tir));
            }
        }
        if (spinT > 0 && (spinT -= 1) <= 0) {
            mLx = uLx * (1 + world.rand.nextGaussian() * 0.01); mLy = uLy * (1 + world.rand.nextGaussian() * 0.01);
            mRx = uRx * (1 + world.rand.nextGaussian() * 0.01); mRy = uRy * (1 + world.rand.nextGaussian() * 0.01);
            fresh = true;
            double per = uPer(ROTOR_KG[rType]);
            event(String.format(Locale.ROOT, "BALANCE RUN: L %.0f g·mm @%.0f°, R %.0f g·mm @%.0f° (per plane %.0f, G2.5)", Math.hypot(mLx, mLy), ang(mLx, mLy), Math.hypot(mRx, mRy), ang(mRx, mRy), per));
            PackSounds.play(world, pos, "grid.motor_stop", 0.6f, 1.2f);
        }
    }

    /** the resin storage tank: chiller, ageing, the drums topping it up */
    void resinStore(double sp) {
        resinT += ((chiller() ? 12 : 22) - resinT) * 0.01 * sp / 20;
        if (resinL > 0 && !gelled) {
            resinAge += agePerH(resinT) * sp / 3600;
            if (Engine9Config.resinGel && resinAge >= 2) { gelled = true; event("RESIN GELLED in the storage tank - DUMP it and refill with fresh drums"); AlarmManager.get(world).raise(world, akey("gel"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "VPI RESIN GELLED at motor works " + tag() + " - the tank must be dumped", pos, false); }
        }
        if (!gelled && resinL <= TANK_L - DRUM_L && count(1, TileMotorWorks::resin) > 0) {
            take(1, TileMotorWorks::resin, 1);
            resinAge = resinAge * resinL / (resinL + DRUM_L);
            resinL += DRUM_L;
        }
    }

    static double ang(double x, double y) { return Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(y, x))), 360); }

    // ---- the buttons -----------------------------------------------------------------------------------------------------
    String newStator(EntityPlayer p) {
        if (sLoc >= 0) return "§eA stator is already in work (" + LOC[sLoc] + ")";
        int t = typeSel();
        if (count(2, P(ItemPart.Part.CORE)) < 1 || count(0, P(ItemPart.Part.INSULATOR)) < 1 || cuUnits() < STATOR_CU[t])
            return "§cA " + TYPE[t] + " stator needs 1 Laminated Core (cores bin), 1 Insulator (slot liners) and " + STATOR_CU[t] + " copper (ingots, or Windings = 4)";
        take(2, P(ItemPart.Part.CORE), 1); take(0, P(ItemPart.Part.INSULATOR), 1); takeCu(STATOR_CU[t]);
        sType = t; sLoc = 0; coilsN = COILS[t]; wound = 0; wProg = 0; loose = 0; moisture = 1; statorT = 25; vacDwell = 0; presDwell = 0; minVac = ATM; cure = 0; drip = 0; imp = -1;
        miscount = new int[coilsN]; nick = new int[coilsN]; found = new int[coilsN]; filled = false; drained = false;
        event("NEW " + TYPE[t] + " STATOR on the winder (" + coilsN + " coils) - " + who(p));
        return "§aCore on the winder - WINDER key to wind " + coilsN + " coils";
    }

    String surge(EntityPlayer p) {
        if (sLoc != 0 || wound == 0) return "§cSurge check the coils on the winder";
        int bad = 0;
        for (int i = 0; i < wound; i++) if ((miscount[i] | nick[i]) == 1) { found[i] = 1; bad++; }
        PackSounds.play(world, pos, "grid.hum_light", 0.6f, 1.6f);
        event("COIL SURGE CHECK: " + bad + " of " + wound + " coils off the reference waveform");
        return bad == 0 ? "§aAll " + wound + " coils match the reference waveform" : "§c" + bad + " coils fail the surge comparison - REWIND them";
    }

    String rewind(EntityPlayer p) {
        if (sLoc != 0) return "§cRewinding is done on the winder";
        for (int i = 0; i < wound; i++) if (found[i] == 1) {
            if (!takeCu(1)) return "§cA rewind needs 1 copper";
            found[i] = 0; miscount[i] = 0; nick[i] = 0;
            PackSounds.play(world, pos, "machine.lathe", 0.5f, 1.4f);
            note("COIL " + (i + 1) + " cut out and rewound");
            return "§aCoil " + (i + 1) + " rewound - SURGE CHECK again";
        }
        return "§7No coil is marked bad - SURGE CHECK first";
    }

    String move(EntityPlayer p) {
        switch (sLoc) {
            case -1: return "§cNo stator in work - NEW STATOR";
            case 0:
                if (wound < coilsN) return "§cStill winding (" + wound + "/" + coilsN + ")";
                sLoc = 1; event("STATOR into the oven for PREHEAT (dry-out 2 h at 120 °C)"); break;
            case 1:
                if (lidShut()) return "§cOpen the VPI LID to lower the stator in";
                if (tankL > 1) return "§cThe VPI tank still holds resin - DRAIN it";
                sLoc = 2; vacDwell = 0; presDwell = 0; minVac = ATM; filled = false; drained = false;
                event(String.format(Locale.ROOT, "STATOR into the VPI tank at %.0f °C, %.0f %% moisture left", statorT, moisture * 100)); break;
            case 2:
                if (lidShut()) return "§cVENT and open the LID first";
                if (filled && !drained) return "§cThe stator is still under resin - DRAIN";
                if (!filled) note("STATOR LIFTED OUT WITHOUT IMPREGNATION");
                if (imp < 0) imp = 0;
                sLoc = 3; event("STATOR into the oven for CURE (4 h at 160 °C, rotating)"); break;
            case 3:
                if (cure < 0.5) return "§cThe resin is still liquid (" + Math.round(cure * 100) + " % cured)";
                sLoc = 4; event("STATOR out of the oven, " + Math.round(cure * 100) + " % cured"); break;
            default: return "§7The stator is ready - ASSEMBLE";
        }
        PackSounds.play(world, pos, "machine.servo", 0.8f, 0.7f);
        return "§aStator moved: " + LOC[sLoc];
    }

    String leakTest(EntityPlayer p) {
        if (!lidShut()) return "§cClose the LID first";
        if (P > 50) return "§cPump it down below 50 mbar first";
        leakT = 10; leakP0 = P;
        return "§bPump valve shut - watching the rise for 10 s";
    }

    String rotor(EntityPlayer p) {
        if (rType >= 0) return "§eA rotor is already in the bay";
        int t = typeSel();
        if (count(2, P(ItemPart.Part.CORE)) < 1 || count(2, P(ItemPart.Part.SHAFT)) < 1 || cuUnits() < ROTOR_CU[t])
            return "§cA " + TYPE[t] + " rotor needs 1 Laminated Core, 1 Steel Shaft and " + ROTOR_CU[t] + " copper";
        take(2, P(ItemPart.Part.CORE), 1); take(2, P(ItemPart.Part.SHAFT), 1); takeCu(ROTOR_CU[t]);
        rType = t; rotorT = 20; rotorDone = false; skims = 0; tir = -1; fresh = false;
        event((t == 0 ? "CAGE ROTOR: bars in, end rings on the induction brazer (" + BRAZE[ix("s_braze", 3)] + ")" : "ARMATURE: coils into the slots, risers to the commutator") + " - " + who(p));
        PackSounds.play(world, pos, t == 0 ? "machine.welding" : "machine.lathe", 0.8f, 1f);
        return "§bBuilding the " + TYPE[t] + " rotor...";
    }

    String skim(EntityPlayer p) {
        if (rType != 1 || !rotorDone) return "§7Only a DC armature has a commutator to skim";
        if (skims >= 4) return "§cThe commutator is at its minimum diameter";
        skims++; tir = 0.005 + world.rand.nextDouble() * 0.02;
        PackSounds.play(world, pos, "machine.lathe", 0.8f, 1.6f);
        event(String.format(Locale.ROOT, "COMMUTATOR SKIMMED (%d): runout %.3f mm, mica undercut", skims, tir));
        return String.format(Locale.ROOT, "§aRunout %.3f mm (max %.3f)", tir, TIR_MAX);
    }

    String spin(EntityPlayer p) {
        if (rType < 0 || !rotorDone) return "§cNo finished rotor on the balancer";
        if (spinT > 0) return "§eMeasuring...";
        spinT = 5;
        PackSounds.play(world, pos, "grid.motor_start", 0.7f, 1.3f);
        return "§bBalancer running up to 600 rpm - measuring both planes";
    }

    String correct(EntityPlayer p) {
        if (rType < 0 || !rotorDone) return "§cNo rotor on the balancer";
        if (spinT > 0) return "§eWait for the balancer to stop";
        int pl = plane();
        double mx = pl == 0 ? mLx : mRx, my = pl == 0 ? mLy : mRy;
        if (Math.hypot(mx, my) < 1) return "§7No reading for that plane - SPIN first";
        double e = 1 + world.rand.nextGaussian() * 0.05, a = Math.toRadians(world.rand.nextGaussian() * 4);
        double cx = (mx * Math.cos(a) - my * Math.sin(a)) * e, cy = (mx * Math.sin(a) + my * Math.cos(a)) * e;
        if (pl == 0) { uLx -= cx; uLy -= cy; uRx -= 0.15 * cx; uRy -= 0.15 * cy; } else { uRx -= cx; uRy -= cy; uLx -= 0.15 * cx; uLy -= 0.15 * cy; }
        fresh = false;
        double grams = Math.hypot(cx, cy) / (pl == 0 ? 180 : 180);
        PackSounds.play(world, pos, "machine.air_tool", 0.6f, 1.5f);
        note(String.format(Locale.ROOT, "CORRECTION plane %s: %.0f g at %.0f° (r 180 mm)", pl == 0 ? "L" : "R", grams, (ang(mx, my) + 180) % 360));
        return String.format(Locale.ROOT, "§aAdded %.0f g in plane %s at %.0f° - SPIN to check", grams, pl == 0 ? "L" : "R", (ang(mx, my) + 180) % 360);
    }

    double balRatio() { if (rType < 0) return 9; double per = uPer(ROTOR_KG[rType]); return Math.max(Math.hypot(uLx, uLy), Math.hypot(uRx, uRy)) / per; }
    boolean balancedShown() { if (rType < 0 || !fresh) return false; double per = uPer(ROTOR_KG[rType]); return Math.hypot(mLx, mLy) <= per && Math.hypot(mRx, mRy) <= per; }

    String assemble(EntityPlayer p) {
        if (sLoc != 4) return "§cThe stator is not ready (" + (sLoc < 0 ? "none" : LOC[sLoc]) + ")";
        if (rType < 0 || !rotorDone) return "§cNo finished rotor";
        if (rType != sType) return "§cA " + TYPE[rType] + " rotor won't go in a " + TYPE[sType] + " stator";
        if (!balancedShown()) return "§cThe rotor has no in-tolerance balance run since its last correction - SPIN";
        if (rType == 1 && (tir < 0 || tir > TIR_MAX)) return String.format(Locale.ROOT, "§cCommutator runout %.3f mm > %.3f - SKIM it", tir, TIR_MAX);
        if (count(2, P(ItemPart.Part.BEARING)) < 2) return "§cAssembly needs 2 Ball Bearings in the cores bin";
        int mc = 0, nk = 0; for (int i = 0; i < coilsN; i++) { mc += miscount[i]; nk += nick[i]; }
        double cond = condition(Math.max(0, imp), cure, mc, nk, loose, brazeQ, balRatio(), sType == 1, tir);
        ItemStack m;
        String sn6;
        long sn = world.rand.nextLong();
        String rec = String.format(Locale.ROOT, "%s %d coils · VPI %.0f %% (≤%.1f mbar, %.0f min at %s) · cure %.0f %% · bal %.0f/%.0f g·mm%s",
                TYPE[sType], coilsN, Math.max(0, imp) * 100, minVac, presDwell / 60, PREG[ix("s_preg", 3)], cure * 100, Math.hypot(uLx, uLy), Math.hypot(uRx, uRy), sType == 1 ? String.format(Locale.ROOT, " · TIR %.3f", tir) : "");
        if (cond >= 66) {
            m = ItemSpare.stack(ItemSpare.Spare.TRACTION_MOTOR, 1);
            m.setTagCompound(new NBTTagCompound());
            m.getTagCompound().setString("grade", cond >= 88 ? "A" : "B");
        } else m = ItemSpare.core(ItemSpare.Spare.TRACTION_MOTOR, (float) cond, "new build at " + wiredName());
        NBTTagCompound t = m.getTagCompound();
        t.setLong("p7sn", sn);
        t.setString("e9rec", rec + " · " + DepotClock.stamp(world));
        sn6 = Long.toHexString(sn & 0xFFFFFFL).toUpperCase(Locale.ROOT);
        take(2, P(ItemPart.Part.BEARING), 2);
        String where = bench(m);
        if (where == null) { if (!give(m)) return "§cMotors-out bin full"; where = "the motors-out bin"; } else toBench++;
        made++;
        String r = String.format(Locale.ROOT, "§a%s traction motor s/n %s built §7- %s", TYPE[sType], sn6, rec);
        records.add(0, r); while (records.size() > 14) records.remove(records.size() - 1);
        event(r.replaceAll("§.", "") + " -> " + where);
        sType = -1; sLoc = -1; rType = -1; rotorDone = false; imp = -1; tir = -1; fresh = false; mLx = mLy = mRx = mRy = 0;
        PackSounds.play(world, pos, "machine.jack", 0.9f, 0.8f);
        return "§aMotor s/n " + sn6 + " assembled - " + where + (where.startsWith("the bench") ? " (run its five acceptance tests)" : "");
    }

    /** the hand-off: the nearest empty Traction Motor Test Bench within 16 blocks (null = none) */
    String bench(ItemStack m) {
        if (ctl.get("k_bench") != 1) return null;
        TileMotorBench best = null;
        double bd = 16 * 16 + 1;
        for (TileEntity te : new ArrayList<>(world.loadedTileEntityList))
            if (te instanceof TileMotorBench b && !te.isInvalid() && !b.loaded()) { double d = te.getPos().distanceSq(pos); if (d < bd) { bd = d; best = b; } }
        if (best == null) return null;
        best.storage(0).setInventorySlotContents(0, m);
        best.markDirty(); best.controlsChanged();
        return "the bench at " + best.getPos().getX() + "," + best.getPos().getY() + "," + best.getPos().getZ();
    }

    String seal(EntityPlayer p) {
        if (lidShut()) return "§cOpen the LID to change its seal";
        if (take(2, P(ItemPart.Part.SEAL), 1).isEmpty()) return "§cNeeds a Seal in the cores bin";
        sealWear = 0; note("LID SEAL changed (" + who(p) + ")");
        return "§aNew lid seal fitted";
    }

    String dump(EntityPlayer p) {
        if (resinL <= 0) return "§7The storage tank is empty";
        double l = resinL; resinL = 0; resinAge = 0; gelled = false;
        AlarmManager.get(world).clear(akey("gel"));
        event(String.format(Locale.ROOT, "RESIN DUMPED: %.0f L to hazardous waste (%s)", l, who(p)));
        return "§eStorage tank emptied - drums from the resin bin refill it";
    }

    // ---- alarms + the model's panel ---------------------------------------------------------------------------------------
    void alarms(boolean on) {
        alarm("vac", on && pumpS > 60 && P > VAC_OK, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "VPI VACUUM NOT REACHED at motor works %s: %.1f mbar - leaking lid seal", tag(), P));
        alarm("rtemp", on && resinL > 0 && resinT > 28, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "VPI RESIN WARM at motor works %s: %.0f °C - ageing fast (chiller?)", tag(), resinT));
        alarm("rlow", on && resinL < SUBMERGE_L + ABSORB_L && !(sLoc == 2 && filled), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "VPI RESIN LOW at motor works %s: %.0f L (a cycle needs %.0f)", tag(), resinL, SUBMERGE_L + ABSORB_L));
        alarm("seal", on && sealWear >= 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "VPI LID SEAL WORN at motor works " + tag() + " - change it");
        alarm("drip", on && sLoc == 3 && statorT >= 150 && cure < 0.3 && !rotating(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CURE OVEN: stator NOT ROTATING at motor works " + tag() + " - resin dripping out");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Motor works " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        int bad = 0; for (int x : found) bad += x;
        put("windl", on && winder() && sLoc == 0 && wound < coilsN); put("cntl", on && bad > 0); put("surl", on && sLoc == 0 && wound == coilsN && bad == 0);
        put("lidl", on && lidShut()); put("vacl", on && P <= VAC_OK); put("leakl", on && leakRate > 5); put("filll", on && fillV); put("presl", on && P >= 5000); put("ventl", on && ventV); put("drnl", on && drainV);
        put("ovnl", oven()); put("curl", on && sLoc == 3 && statorT >= 150 && cure < 1); put("rotl", rotating()); put("chl", chiller()); put("gell", on && (gelled || resinAge > 1.5));
        put("brzl", on && rotorT > 0); put("spinl", on && spinT > 0); put("ball", on && balancedShown()); put("tirl", on && rType == 1 && tir >= 0 && tir <= TIR_MAX);
        put("asml", on && sLoc == 4 && rotorDone && balancedShown()); put("benchl", on && ctl.get("k_bench") == 1); put("esdl", powered() && dcsEsd); put("fulll", on && outFree() == 0);
        put("g_vac", (int) Math.round(Math.max(0, Math.min(100, (3 - Math.log10(Math.max(0.1, Math.min(ATM, P)))) / 4 * 100)))); put("g_pres", (int) Math.round(Math.max(0, Math.min(100, (P - ATM) / 8000 * 100))));
        put("g_oven", (int) Math.round(Math.min(100, ovT / 200 * 100))); put("g_resin", (int) Math.round(resinL / TANK_L * 100)); put("g_visc", (int) Math.round(Math.min(100, visc(resinT, resinAge) / 1000 * 100)));
        put("g_unb", rType < 0 || !fresh ? 0 : (int) Math.round(Math.min(100, Math.max(Math.hypot(mLx, mLy), Math.hypot(mRx, mRy)) / uPer(ROTOR_KG[rType]) / 3 * 100)));
        put("g_wind", coilsN == 0 ? 0 : wound * 100 / coilsN); put("g_tank", (int) Math.round(Math.min(100, tankL / SUBMERGE_L * 100)));
        text("d_job", sLoc < 0 ? "NO STATOR " + TYPE[typeSel()] : TYPE[sType] + " " + LOC[sLoc]);
        text("d_coil", sLoc < 0 ? "COILS ---" : String.format(Locale.ROOT, "COIL %d/%d BAD %d", wound, coilsN, bad));
        text("d_wind", TENS[ix("s_tens", 3)] + " " + WSPD[ix("s_wspd", 3)]);
        text("d_vac", P < ATM - 5 ? String.format(Locale.ROOT, P < 10 ? "%.2f MBAR" : "%.0f MBAR", P) : String.format(Locale.ROOT, "%.1f BAR G", (P - ATM) / 1000));
        text("d_vpi", sLoc != 2 ? "VPI IDLE" : !filled ? String.format(Locale.ROOT, "VAC %.0f MIN", vacDwell / 60) : !drained ? String.format(Locale.ROOT, "PRES %.0f MIN", presDwell / 60) : "DRAINED");
        text("d_resin", String.format(Locale.ROOT, "%.0fL %.0fC %.0fCP", resinL, resinT, visc(resinT, resinAge)));
        text("d_oven", String.format(Locale.ROOT, "OVEN %.0fC %s", ovT, sLoc == 1 ? "DRY " + Math.round((1 - moisture) * 100) + "%" : sLoc == 3 ? "CURE " + Math.round(cure * 100) + "%" : ""));
        text("d_unb", rType < 0 || !fresh ? "UNB ---" : String.format(Locale.ROOT, "L%.0f R%.0f /%.0f", Math.hypot(mLx, mLy), Math.hypot(mRx, mRy), uPer(ROTOR_KG[rType])));
        text("d_ang", rType < 0 || !fresh ? (rotorT > 0 ? "BUILDING ROTOR" : "ANGLE ---") : String.format(Locale.ROOT, "L%.0fD R%.0fD", ang(mLx, mLy), ang(mRx, mRy)));
        text("d_tir", rType == 1 && tir >= 0 ? String.format(Locale.ROOT, "TIR %.3f MM", tir) : rType == 0 && rotorDone ? String.format(Locale.ROOT, "BRAZE %.0f%%", brazeQ * 100) : "ROTOR ---");
        text("d_msg", !on ? "" : msg.isEmpty() ? (sLoc >= 0 ? LOC[sLoc] : "READY") : msg.replaceAll("§.", "").toUpperCase(Locale.ROOT));
        if (world.getTotalWorldTime() % 100 == 0) msg = "";
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { ctl.set("k_wind", 0); fillV = pressV = false; event("E-STOP (" + who(p) + ")"); } return estop() ? "§cE-STOP - winder, pumps, compressor and oven stopped" : "§aE-stop released"; }
        if (id.equals("s_lid") && lidShut() && Math.abs(P - ATM) > 30) return "§cThe lid is locked: the tank is at " + (P < ATM ? f0(P) + " mbar" : f1s((P - ATM) / 1000) + " bar") + " - VENT it";
        if (id.equals("s_type") && (sLoc >= 0 || rType >= 0)) return "§cFinish the motor in work before changing the type";
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zcu": return openStore(p, 0);
            case "zres": return openStore(p, 1);
            case "zcore": return openStore(p, 2);
            case "zout": return openStore(p, 3);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cDCS factory ESD active";
        String r;
        switch (id) {
            case "newst": r = newStator(p); break;
            case "surge": r = surge(p); break;
            case "rewind": r = rewind(p); break;
            case "move": r = move(p); break;
            case "leak": r = leakTest(p); break;
            case "fill": if (sLoc != 2) r = "§cNo stator in the VPI tank"; else if (gelled) r = "§cThe resin has GELLED - DUMP it"; else if (P > 50) r = "§cResin only draws over under vacuum (" + f0(P) + " mbar)"; else { fillV = !fillV; ventV = false; r = fillV ? "§bFill valve open - resin drawing over" : "§7Fill valve shut"; } break;
            case "press": if (!lidShut()) r = "§cLid open"; else if (!filled) r = "§cFill the tank first"; else { pressV = !pressV; ventV = false; if (pressV) ctl.set("k_vac", 0); r = pressV ? "§bPressurizing to " + PREG[ix("s_preg", 3)] + " (vacuum valve shut)" : "§7Pressure valve shut"; } break;
            case "vent": ventV = !ventV; if (ventV) { pressV = false; fillV = false; ctl.set("k_vac", 0); } r = ventV ? "§7Vent open - tank to atmosphere" : "§7Vent shut"; break;
            case "drain": if (tankL <= 0) r = "§7Tank empty"; else if (P < ATM - 20) r = "§cVent or pressurize first - it won't drain against a vacuum"; else { drainV = !drainV; r = drainV ? "§bDraining resin back to storage" : "§7Drain shut"; } break;
            case "seal": r = seal(p); break;
            case "dump": r = dump(p); break;
            case "rotor": r = rotor(p); break;
            case "skim": r = skim(p); break;
            case "spin": r = spin(p); break;
            case "corr": r = correct(p); break;
            case "asm": r = assemble(p); break;
            default: return null;
        }
        if (r != null) msg = r;
        return r;
    }

    // ---- screens ---------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Traction Motor Works - Winding, VPI, Balancing " + tag(), "§7" + (sLoc < 0 ? "no stator" : TYPE[sType] + " " + LOC[sLoc]) + String.format(Locale.ROOT, " §f· built %d, %d to the bench", made, toBench), page,
                "OVERVIEW", "WINDING", "VPI", "TRENDS", "ROTOR + BALANCE", "LOG");
        int Gc = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        int bad = 0; for (int x : found) bad += x;
        switch (page) {
            case 1 -> {
                s.line(sLoc < 0 ? "§8No stator - NEW STATOR (core + insulator + copper)." : String.format(Locale.ROOT, "§7%s stator · §f%d / %d §7coils · tension §f%s §7· speed §f%s §7· surge-failed §f%d", TYPE[sType], wound, coilsN, TENS[ix("s_tens", 3)], WSPD[ix("s_wspd", 3)], bad));
                s.line(String.format(Locale.ROOT, "§7Coil looseness §f%.0f %% §7· copper in the bin §f%d §7units · insulators §f%d", loose * 100, cuUnits(), count(0, P(ItemPart.Part.INSULATOR))));
                s.bar("WOUND", wound, Math.max(1, coilsN), Gc, wound + " / " + coilsN);
                s.bar("SURGE FAIL", bad, Math.max(1, coilsN), bad > 0 ? R : Gc, bad + " coils");
                s.button("newst", "NEW STATOR", Pg.BLUE).button("k_wind", "WINDER", winder() ? Pg.GREEN : Pg.GREY).button("s_tens", "TENSION " + TENS[ix("s_tens", 3)], Pg.PURPLE).button("s_wspd", "SPEED " + WSPD[ix("s_wspd", 3)], Pg.PURPLE)
                        .button("surge", "SURGE CHECK", Pg.AMBER).button("rewind", "REWIND", Pg.AMBER).button("move", "MOVE STATOR", Pg.BLUE).button("s_type", "TYPE " + TYPE[typeSel()], Pg.PURPLE);
            }
            case 2 -> {
                double v = visc(resinT, resinAge);
                s.line(String.format(Locale.ROOT, "§7Tank §f%s §7· lid %s §7· resin in tank §f%.0f L §7(submerge %.0f) · storage §f%.0f L §7at §f%.0f °C %.0f cP §7age %.2f%s", P < ATM - 5 ? f1s(P) + " mbar" : f1s((P - ATM) / 1000) + " bar g", lidShut() ? "§aSHUT" : "§cOPEN", tankL, SUBMERGE_L, resinL, resinT, v, resinAge, gelled ? " §cGELLED" : ""));
                s.line(String.format(Locale.ROOT, "§7Vacuum dwell §f%.0f / %.0f min §7at ≤1.5 mbar (best %.2f) · pressure dwell §f%.0f / %.0f min §7· leak test §f%s §7· seal wear §f%.0f %%", vacDwell / 60, VAC_DWELL / 60, minVac, presDwell / 60, PRES_DWELL * Math.max(1, v / 250) / 60, leakRate < 0 ? "-" : f1s(leakRate) + " mbar/min", sealWear * 100));
                if (imp >= 0) s.line(String.format(Locale.ROOT, "§7Last impregnation §f%.0f %%", imp * 100));
                s.bar("VACUUM", Math.max(0, 3 - Math.log10(Math.max(0.1, Math.min(ATM, P)))), 4, P <= VAC_OK ? Gc : A, P < ATM - 5 ? f1s(P) + " mbar" : "atm");
                s.bar("PRESSURE", Math.max(0, P - ATM), 8000, P > 8000 ? R : Gc, f1s(Math.max(0, P - ATM) / 1000) + " bar g");
                s.bar("STORAGE", resinL, TANK_L, resinL < SUBMERGE_L + ABSORB_L ? A : Gc, f0(resinL) + " L");
                s.bar("OVEN", ovT, 200, Gc, f0(ovT) + " °C" + (sLoc == 3 ? " · cure " + Math.round(cure * 100) + " %" : sLoc == 1 ? " · dry " + Math.round((1 - moisture) * 100) + " %" : ""));
                s.button("s_lid", lidShut() ? "LID SHUT" : "LID OPEN", Pg.PURPLE).button("k_vac", "VAC PUMP", pump() ? Pg.GREEN : Pg.GREY).button("leak", "LEAK TEST", Pg.AMBER).button("fill", "FILL", fillV ? Pg.GREEN : Pg.BLUE).button("press", "PRESSURE", pressV ? Pg.GREEN : Pg.BLUE)
                        .button("vent", "VENT", ventV ? Pg.GREEN : Pg.GREY).button("drain", "DRAIN", drainV ? Pg.GREEN : Pg.BLUE).button("k_oven", "OVEN", oven() ? Pg.GREEN : Pg.GREY).button("k_rot", "ROTATE", rotating() ? Pg.GREEN : Pg.GREY).button("k_chill", "CHILLER", chiller() ? Pg.GREEN : Pg.GREY);
            }
            case 3 -> {
                s.pen("VAC log mbar", 0x60C0FF, -1, 3.1, 0, tVac.get()).pen("PRESS bar", 0xFF6060, 0, 9, 6, tPres.get()).pen("OVEN °C", 0xFFB020, 0, 200, 160, tOven.get()).pen("RESIN °C", 0x30E060, 0, 40, 12, tResin.get()).span("last 4 min");
                s.button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> {
                if (rType < 0) s.line("§8No rotor - ROTOR builds one (core + shaft + copper).");
                else {
                    double per = uPer(ROTOR_KG[rType]);
                    s.line(String.format(Locale.ROOT, "§7%s rotor %.0f kg · %s · permissible §f%.0f g·mm §7per plane (G2.5 at 3600 rpm)", TYPE[rType], ROTOR_KG[rType], rotorT > 0 ? "§eBUILDING" : "built", per));
                    if (fresh) s.line(String.format(Locale.ROOT, "§7Last run: L §f%.0f g·mm @ %.0f° §7· R §f%.0f g·mm @ %.0f°", Math.hypot(mLx, mLy), ang(mLx, mLy), Math.hypot(mRx, mRy), ang(mRx, mRy)));
                    else s.line("§eNo reading since the last correction - SPIN");
                    s.bar("PLANE L", fresh ? Math.hypot(mLx, mLy) : 0, per * 3, fresh && Math.hypot(mLx, mLy) <= per ? Gc : A, fresh ? f0(Math.hypot(mLx, mLy)) + " g·mm" : "-");
                    s.bar("PLANE R", fresh ? Math.hypot(mRx, mRy) : 0, per * 3, fresh && Math.hypot(mRx, mRy) <= per ? Gc : A, fresh ? f0(Math.hypot(mRx, mRy)) + " g·mm" : "-");
                    if (rType == 1) s.bar("COMM TIR", tir < 0 ? 0 : tir, 0.1, tir > TIR_MAX ? R : Gc, tir < 0 ? "-" : String.format(Locale.ROOT, "%.3f mm (%d skims)", tir, skims));
                }
                for (String r : records) s.line(r);
                s.button("rotor", "ROTOR", Pg.BLUE).button("s_braze", "BRAZE " + BRAZE[ix("s_braze", 3)], Pg.PURPLE).button("skim", "SKIM", Pg.GREY).button("spin", "SPIN", Pg.GREEN).button("s_plane", "PLANE " + (plane() == 0 ? "L" : "R"), Pg.PURPLE)
                        .button("corr", "CORRECT", Pg.AMBER).button("asm", "ASSEMBLE", Pg.GREEN).button("k_bench", "TO BENCH", ctl.get("k_bench") == 1 ? Pg.GREEN : Pg.GREY).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 5 -> logLines(s);
            default -> {
                s.box(2, 24, 16, 16, sLoc == 0 ? (bad > 0 ? 0xC08010 : 0x2A8A50) : Gy, "WINDER/" + (sLoc == 0 ? wound + "/" + coilsN : "-"), "k_wind");
                s.box(22, 24, 16, 16, sLoc == 1 || sLoc == 3 ? 0xD06020 : oven() ? 0x8A5030 : Gy, "OVEN/" + f0(ovT) + "C", "k_oven");
                s.box(42, 20, 18, 20, sLoc == 2 ? (P <= VAC_OK ? 0x2A70D0 : P > 5000 ? 0x7040B0 : 0x3A6A9A) : Gy, "VPI TANK/" + (P < ATM - 5 ? f1s(P) + "MB" : f1s((P - ATM) / 1000) + "BAR"), "s_lid");
                s.box(42, 2, 18, 12, gelled ? 0xC03020 : chiller() ? 0x2A70D0 : 0x3A5A40, "RESIN/" + f0(resinL) + "L " + f0(resinT) + "C", "k_chill");
                s.box(64, 24, 16, 16, rType >= 0 ? (balancedShown() ? 0x2A8A50 : 0xC08010) : Gy, "BALANCER/" + (rType < 0 ? "-" : TYPE[rType]), "spin");
                s.box(84, 24, 14, 16, sLoc == 4 && balancedShown() ? 0x2A8A50 : Gy, "ASSEMBLY/" + made, "asm");
                s.box(84, 4, 14, 14, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + toBench + " BENCH", "zout");
                s.pipe(18, 32, 22, 32, 0x808080, false); s.pipe(38, 32, 42, 32, 0x808080, false); s.pipe(51, 14, 51, 20, 0xC0A030, fillV || drainV); s.pipe(80, 32, 84, 32, 0x808080, false);
                s.bar("COILS", wound, Math.max(1, coilsN), Gc, sLoc < 0 ? "-" : wound + " / " + coilsN);
                s.bar("IMPREGNATION", Math.max(0, imp) * 100, 100, imp >= 0.85 ? Gc : A, imp < 0 ? "-" : f0(imp * 100) + " %");
                s.bar("CURE", cure * 100, 100, cure >= 1 ? Gc : A, f0(cure * 100) + " %");
                s.button("newst", "NEW STATOR", Pg.BLUE).button("k_wind", "WINDER", winder() ? Pg.GREEN : Pg.GREY).button("move", "MOVE STATOR", Pg.BLUE).button("k_vac", "VAC PUMP", pump() ? Pg.GREEN : Pg.GREY).button("fill", "FILL", Pg.BLUE)
                        .button("press", "PRESSURE", Pg.BLUE).button("drain", "DRAIN", Pg.BLUE).button("rotor", "ROTOR", Pg.BLUE).button("spin", "SPIN", Pg.GREEN).button("asm", "ASSEMBLE", Pg.GREEN);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Motor works " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "stator %s · VPI %s · resin %.0f L %.0f °C · rotor %s · built %d", sLoc < 0 ? "none" : TYPE[sType] + " " + LOC[sLoc], P < ATM - 5 ? f1s(P) + " mbar" : f1s((P - ATM) / 1000) + " bar", resinL, resinT, rType < 0 ? "none" : TYPE[rType], made);
    }
    @Override public int wiredLamp() { return !live() ? 3 : gelled || resinT > 28 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("vpiMbar", P); m.put("resinL", resinL); m.put("ovenC", ovT); m.put("made", made); m.put("supply", mains.what); }

    // ---- NBT -------------------------------------------------------------------------------------------------------------
    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setIntArray("n", new int[]{sType, sLoc, coilsN, wound, rType, skims, made, toBench, filled ? 1 : 0, drained ? 1 : 0, fillV ? 1 : 0, pressV ? 1 : 0, ventV ? 1 : 0, drainV ? 1 : 0, gelled ? 1 : 0, rotorDone ? 1 : 0, fresh ? 1 : 0});
        t.setIntArray("mc", miscount); t.setIntArray("nk", nick); t.setIntArray("fd", found);
        double[] v = {wProg, loose, moisture, statorT, vacDwell, presDwell, minVac, cure, drip, imp, P, tankL, resinL, resinT, resinAge, sealWear, ovT, leakT, leakP0, leakRate,
                rotorT, brazeQ, tir, uLx, uLy, uRx, uRy, mLx, mLy, mRx, mRy, spinT};
        for (int i = 0; i < v.length; i++) t.setDouble("v" + i, v[i]);
        t.setString("rec", String.join("\n", records));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        int[] n = t.getIntArray("n");
        if (n.length >= 17) { sType = n[0]; sLoc = n[1]; coilsN = n[2]; wound = n[3]; rType = n[4]; skims = n[5]; made = n[6]; toBench = n[7]; filled = n[8] == 1; drained = n[9] == 1; fillV = n[10] == 1; pressV = n[11] == 1; ventV = n[12] == 1; drainV = n[13] == 1; gelled = n[14] == 1; rotorDone = n[15] == 1; fresh = n[16] == 1; }
        miscount = t.getIntArray("mc"); nick = t.getIntArray("nk"); found = t.getIntArray("fd");
        if (miscount.length != coilsN) miscount = new int[coilsN];
        if (nick.length != coilsN) nick = new int[coilsN];
        if (found.length != coilsN) found = new int[coilsN];
        if (t.hasKey("v0")) {
            double[] v = new double[32];
            for (int i = 0; i < v.length; i++) v[i] = t.getDouble("v" + i);
            wProg = v[0]; loose = v[1]; moisture = v[2]; statorT = v[3]; vacDwell = v[4]; presDwell = v[5]; minVac = v[6]; cure = v[7]; drip = v[8]; imp = v[9]; P = v[10]; tankL = v[11]; resinL = v[12]; resinT = v[13]; resinAge = v[14]; sealWear = v[15]; ovT = v[16]; leakT = v[17]; leakP0 = v[18]; leakRate = v[19];
            rotorT = v[20]; brazeQ = v[21]; tir = v[22]; uLx = v[23]; uLy = v[24]; uRx = v[25]; uRy = v[26]; mLx = v[27]; mLy = v[28]; mRx = v[29]; mRy = v[30]; spinT = v[31];
        }
        records.clear(); for (String r : t.getString("rec").split("\n")) if (!r.isEmpty()) records.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (Math.abs(visc(25, 0) - 250) > 1e-6) bad.add("viscosity at 25 °C");
        if (visc(12, 0) <= visc(25, 0) * 1.5) bad.add("chilled resin should be much thicker");
        if (agePerH(36) < agePerH(20) * 3.9) bad.add("ageing doubles every 8 K");
        double per = uPer(450);
        if (per < 1400 || per > 1600) bad.add(String.format(Locale.ROOT, "AC rotor G2.5 permissible %.0f g·mm/plane (~1490)", per));
        if (fillRate(ATM, 250) != 0 || fillRate(1, 250) < 1.9) bad.add("resin draws only under vacuum");
        double good = impregnation(VAC_DWELL, 0.5, PRES_DWELL, 250, 0, 0);
        if (good < 0.99) bad.add("a full cycle impregnates ~100 %");
        if (impregnation(VAC_DWELL, 0.5, PRES_DWELL, 250, 1, 0) > 0.7) bad.add("a wet (unpreheated) stator should impregnate badly");
        if (impregnation(VAC_DWELL, 0.5, PRES_DWELL, 600, 0, 0) >= good) bad.add("thick resin needs a longer pressure dwell");
        if (impregnation(VAC_DWELL, 20, PRES_DWELL, 250, 0, 0) > 0.65) bad.add("a poor vacuum should leave voids");
        double cA = condition(1, 1, 0, 0, 0, 1, 0.3, false, 0);
        if (cA < 88) bad.add(String.format(Locale.ROOT, "a perfect build should be grade A (%.0f)", cA));
        if (condition(1, 1, 0, 1, 0, 1, 0.3, false, 0) >= 66) bad.add("a shorted turn should fail the bench");
        if (condition(1, 1, 1, 0, 0, 1, 0.3, false, 0) >= 66) bad.add("a miscounted coil should fail the bench");
        if (condition(0.4, 1, 0, 0, 0, 1, 0.3, false, 0) >= 88) bad.add("poor impregnation can't be grade A");
        if (condition(1, 1, 0, 0, 0, 1, 0.3, true, 0.05) >= 88) bad.add("a running-out commutator can't be grade A");
        // the vacuum a healthy seal reaches: P* = leak / (0.15 k) with k = 1
        if (0.02 / 0.15 > VAC_OK || (0.02 + 0.18) / 0.15 <= VAC_OK || 0.02 * 60 > 5 || (0.02 + 0.18 * 0.64) * 60 <= 5) bad.add("new seal reaches 1 mbar, a worn one does not");
        if (COILS.length != TYPE.length || STATOR_CU.length != TYPE.length || ROTOR_KG.length != TYPE.length) bad.add("type tables");
        return bad;
    }
}
