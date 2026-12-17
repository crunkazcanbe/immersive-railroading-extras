package com.dogpound.railmap.engine9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.build6a.Diesel;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

import java.util.*;
import java.util.function.Predicate;

/**
 * Diesel Engine Works (batch 9 #8): an engine assembly line on a pallet conveyor and a soundproof test cell with a
 * dynamometer. Three engine families - the same ones sim/EngineSim runs on the road (8-cyl switcher, 12-cyl road,
 * 16-cyl heavy haul).
 * <ol>
 *   <li>BLOCK MACHINING: the steel block casting is line-bored (main bearing saddles) and the liner bores finished.
 *   Feed FINE / NORM / FAST trades time for the line-bore alignment (spec 25 µm); RE-BORE improves it.</li>
 *   <li>CRANK, HEADS, TURBO stations: the parts are fitted (power-unit kits + gear train + main bearings from the CNC,
 *   head gaskets, turbocharger) and a DC NUTRUNNER tightens the bolts in a real tightening program - SNUG 30 %, 70 %,
 *   FINAL 100 %, then ANGLE (turbo flange: SNUG + FINAL). Stages must go in order and the pattern must be right
 *   (main caps SPIRAL from the centre out, heads and flange CROSS): a skipped stage or a wrong pattern distorts the
 *   bores; every bolt reads torque + angle against a ±5 % window (NOK bolts are re-hit by running the stage again);
 *   the transducer DRIFTS until it is CALibrated. The line PLC holds the pallet until the station reports OK (crank
 *   TURN torque ≤ 150 N·m, turbo END PLAY 50-120 µm and the turbo PRIMEd) - the BYPASS key forces it, at a price.</li>
 *   <li>TEST CELL: door shut, ventilation and cooling water on, PRELUBE (road / heavy engines), START, then the
 *   RUN-IN schedule (IDLE, N2 25 %, N4 50 %, N6 75 %, N8 100 % - 45 min, time-compressed) on the dyno. Live: rpm,
 *   kW, BSFC (Coriolis fuel meter, real diesel from the day tank), smoke opacity, boost, oil pressure, coolant,
 *   exhaust, crankcase pressure (oil-mist detector). Protection trips: low lube oil, high water, oil mist, overspeed
 *   (lose the dyno under load), fuel starvation, door / ventilation interlocks.</li>
 *   <li>CERTIFY: run-in complete + the N8 point ≥ 97 % rated power, BSFC ≤ 222 g/kWh, smoke ≤ 25 %, oil ≥ 1.4 bar at
 *   idle and ≥ 3.8 bar at N8 = a Certified Diesel Engine (its test certificate in the tooltip). A failed engine gets a
 *   DIAGNOSIS from its symptoms and goes back to that station for REWORK - or SCRAP.</li>
 * </ol>
 * 12 V + 480 V 3φ. The certified engines feed the Locomotive Works (build6a, when Engine9Config switches it on).
 */
public class TileEngineWorks extends Shape8Tile {
    static final String[] STN = {"BLOCK", "CRANK", "HEADS", "TURBO", "CELL"};
    static final String[] STAGE = {"SNUG 30%", "70%", "FINAL 100%", "ANGLE"};
    static final double[] STAGE_K = {0.30, 0.70, 1.00, 1.00};
    static final String[] ORDER = {"SPIRAL", "CROSS", "LINEAR"};
    static final int[] TQ_NM = {0, 1350, 800, 140};
    static final int[] ANGLE = {0, 60, 90, 0};
    static final int[] RIGHT_ORDER = {0, 0, 1, 1};
    static final int[][] PROGRAM = {{}, {0, 1, 2, 3}, {0, 1, 2, 3}, {0, 2}};
    static final String[] FEED = {"FINE", "NORM", "FAST"};
    static final double[] FEED_S = {30, 20, 12}, FEED_UM = {0, 6, 16};
    static final String[] NOTCH = {"IDLE", "N1", "N2", "N3", "N4", "N5", "N6", "N7", "N8"};
    static final double[] LOAD = {0, 0.25, 0.5, 0.75, 1.0};
    /** run-in schedule: notch, dyno load, minutes (real) */
    static final int[] RI_NOTCH = {0, 2, 4, 6, 8};
    static final double[] RI_LOAD = {0, 0.25, 0.5, 0.75, 1.0}, RI_MIN = {5, 5, 10, 10, 15};
    static final double RUNIN_S = 30 * 60, TQ_WIN = 0.05, TURN_MAX = 150, ALIGN_MAX = 25, KW_MIN = 0.97, BSFC_MAX = 222, SMOKE_MAX = 25, OIL_IDLE = 1.4, OIL_N8 = 3.8, CCP_TRIP = 8;
    static final int TANK = 20000;

    // ---- the line (one pallet) -------------------------------------------------------------------------------------------
    int lFam = -1, lAt = -1;
    double boreT, align = -1, dist, turnNm = -1, endplay = -1;
    double crankQ = 1, headQ = 1, turboQ = 1;
    boolean fitted, primed, forced, rwk;
    int bores, passes, calT;
    int[] bs = new int[0], nok = new int[0];
    double drift, lastNm, lastDeg;
    String lastPass = "";
    long lSn;
    // ---- the cell --------------------------------------------------------------------------------------------------------
    int cFam = -1, phase, step = -1;
    double cAlign, cCrank, cHead, cTurbo, fric = 1, oilF = 1, comp = 1, boostF = 1, perf = 1;
    boolean cPrimed, dry, cForced, fedNotPrimed;
    double rpm, kw, oilP, coolT = 25, boost, smoke, bsfc, ccp, exh = 25, preT, crankT, runin, stepT, maxSmoke, spike, steadyT, lastLoadKw, fuelLh, fuelUsedL;
    int lastNotchSeen, lastLoadSeen;
    long cSn;
    String tripped = "";
    final double[] ptKw = new double[9], ptBsfc = new double[9], ptSmoke = new double[9], ptOil = new double[9];
    int made, scrapped, reworks;
    final List<String> records = new ArrayList<>();
    final FluidTank fuel = new FluidTank(TANK) { @Override public boolean canFillFluidType(FluidStack f) { return Diesel.isDiesel(f); } };
    // ---- live ------------------------------------------------------------------------------------------------------------
    final Trend tRpm = new Trend(240), tKw = new Trend(240), tOil = new Trend(240), tCool = new Trend(240), tSmoke = new Trend(240), tBoost = new Trend(240);
    String msg = "";

    public TileEngineWorks() {
        super(new Supply(Elec.Level.AC480), new String[]{"Block castings (steel ingots)", "Parts cage (kits, gears, bearings, gaskets, turbo, ECU)", "Certified engines out"}, new int[]{18, 27, 9}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_feed", "1"}, {"s_order", "0"}, {"s_door", "0"}}) ctl.set(d[0], Integer.parseInt(d[1]));
        Arrays.fill(ptKw, -1);
    }

    // ---- materials -------------------------------------------------------------------------------------------------------
    static boolean ip(ItemStack s, ItemPart.Part p) { return !s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == p; }
    static Predicate<ItemStack> P(ItemPart.Part p) { return s -> ip(s, p); }
    static final Predicate<ItemStack> KIT = s -> ItemSpare.is(s, ItemSpare.Spare.POWER_KIT);
    @Override protected boolean accepts(int k, ItemStack s) {
        if (k == 0) return steel(s);
        return k == 1 && (KIT.test(s) || ip(s, ItemPart.Part.GEARBOX) || ip(s, ItemPart.Part.BEARING) || ip(s, ItemPart.Part.SEAL) || ip(s, ItemPart.Part.CIRCUIT) || ip(s, ItemPart.Part.FAN) || ip(s, ItemPart.Part.SHAFT));
    }
    static ItemEngine9.Fam F(int f) { return ItemEngine9.Fam.values()[Math.max(0, Math.min(2, f))]; }
    static final int[] BLOCK_STEEL = {4, 6, 8}, KITS = {1, 2, 3}, BEARINGS = {2, 3, 4}, SEALS = {2, 3, 4}, ECUS = {1, 1, 2};

    // ---- controls --------------------------------------------------------------------------------------------------------
    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int famSel() { return ix("s_fam", 3); }
    int feed() { return ix("s_feed", 3); }
    int stageSel() { return ix("s_stage", 4); }
    int orderSel() { return ix("s_order", 3); }
    boolean doorShut() { return ctl.get("s_door") == 1; }
    boolean vent() { return ctl.get("k_vent") == 1 && live(); }
    boolean water() { return ctl.get("k_cool") == 1 && live(); }
    boolean dyno() { return ctl.get("k_dyno") == 1 && live(); }
    boolean auto() { return ctl.get("k_auto") == 1; }
    boolean bypass() { return ctl.get("k_byp") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    int notch() { return auto() && step >= 0 && step < RI_NOTCH.length ? RI_NOTCH[step] : ix("s_notch", 9); }
    double loadSet() { return !dyno() ? 0 : auto() && step >= 0 && step < RI_LOAD.length ? RI_LOAD[step] : LOAD[ix("s_load", 5)]; }
    int bolts(int st) { ItemEngine9.Fam f = F(lFam); return st == 1 ? (f.cyl / 2 + 1) * 2 : st == 2 ? f.cyl * 4 : st == 3 ? 6 : 0; }

    // ---- the physics (static: the self-test runs them) -------------------------------------------------------------------
    /** governor speed for a notch */
    static double govRpm(ItemEngine9.Fam f, int n) { return f.sim.idle + (f.sim.max - f.sim.idle) * n / 8.0; }
    /** brake power the engine can make at this notch (kW) */
    static double avail(ItemEngine9.Fam f, int n, double comp, double boostF, double fric, double perf, double runin) {
        double r = govRpm(f, n) / f.sim.max;
        return f.kw * Math.pow(r, 1.6) * comp * Math.sqrt(boostF) / fric * perf * (0.975 + 0.025 * Math.min(1, runin)) * (n == 0 ? 0.04 : 1);
    }
    /** brake specific fuel consumption (g/kWh) at a fraction of rated power */
    static double bsfc(double frac, double comp, double fric, double perf) { return 200 * fric / comp / perf * (1 + 0.35 * Math.pow(1 - Math.min(1, frac), 2)); }
    /** fuel flow (L/h) - idle burns on friction alone */
    static double fuelLh(ItemEngine9.Fam f, double kw, double bsfc, double rpmFrac) { return Math.max(f.cyl * 1.6 * (0.5 + rpmFrac), bsfc * kw / 1000) / 0.84; }
    /** lube oil pressure (bar) */
    static double oilBar(double rpmFrac, double oilF, double coolT) { return (0.8 + 4.4 * rpmFrac) * oilF * (1 - Math.max(0, coolT - 85) * 0.01); }
    /** steady smoke opacity (%) */
    static double smokeOf(double frac, double comp, double boostF, boolean turbo, double runin) { return 2 + (turbo ? 30 * Math.max(0, frac - boostF * 1.05) * 6 : 0) + (1 - comp) * 70 + (1 - Math.min(1, runin)) * 3; }
    /** crankcase pressure (mbar): blow-by past the rings and a lifted head gasket */
    static double ccpOf(double frac, double comp, double runin, boolean dry) { return 0.5 + ((1 - comp) * 45 + (1 - Math.min(1, runin)) * 2) * frac + (dry ? 1.5 : 0); }
    /** station quality from the tightening result */
    static double quality(double dist, int nokLeft, double incomplete) { return Math.max(0.3, Math.min(1, 1 - 0.1 * dist - 0.06 * nokLeft - 0.6 * incomplete)); }
    /** the line-bore alignment a boring pass reaches (µm) */
    static double boreUm(int feed, double before, double rnd) { double fresh = 8 + FEED_UM[feed] + rnd * 10; return before < 0 ? fresh : Math.min(before, fresh * 0.6 + before * 0.2); }
    /** which station a failed engine goes back to: 0 block, 1 crank, 2 heads, 3 turbo */
    static int diagnose(double kwFrac, double bsfc, double smoke, double oilN8, double ccpMax, boolean turbo, double boostF, double comp, double fric, double oilF) {
        double sCrank = oilN8 < OIL_N8 ? (OIL_N8 - oilN8) * 4 + (1 - oilF) * 5 : 0;
        double sHeads = (ccpMax > 4 ? (ccpMax - 4) * 0.5 : 0) + (kwFrac < KW_MIN ? (1 - comp) * 30 : 0);
        double sTurbo = turbo && smoke > SMOKE_MAX ? (smoke - SMOKE_MAX) * 0.2 + (1 - boostF) * 10 : 0;
        double sBlock = (bsfc > BSFC_MAX ? (bsfc - BSFC_MAX) * 0.2 : 0) + (kwFrac < KW_MIN || bsfc > BSFC_MAX ? (fric - 1) * 40 : 0);
        double[] s = {sBlock, sCrank, sHeads, sTurbo};
        int best = 0;
        for (int i = 1; i < 4; i++) if (s[i] > s[best]) best = i;
        return best;
    }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 40_000;
        if (boreT > 0) w += 90_000;
        if (calT > 0) w += 5_000;
        if (ctl.get("k_vent") == 1) w += 75_000;
        if (ctl.get("k_cool") == 1) w += 30_000;
        if (ctl.get("k_dyno") == 1) w += 20_000;
        if (phase == 1) w += 15_000;
        return w;
    }

    // =====================================================================================================================
    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double sp = Engine9Config.cellSpeedup;
        if (boreT > 0) {
            if (!on || estop() || dcsEsd) { boreT = 0; align = Math.max(align, 60); event("BORING ABORTED - spindle stopped mid-cut, the bores need RE-BORE"); }
            else if ((boreT -= sp / 10) <= 0) {
                boreT = 0; bores++;
                align = boreUm(feed(), align, world.rand.nextDouble());
                event(String.format(Locale.ROOT, "LINE BORE pass %d (%s): alignment %.0f µm %s", bores, FEED[feed()], align, align <= ALIGN_MAX ? "IN SPEC" : "OUT - RE-BORE"));
                PackSounds.play(world, pos, align <= ALIGN_MAX ? "ui.beep_ok" : "ui.beep_error", 0.8f, 1f);
            } else if (age % 40 < 20) PackSounds.play(world, pos, "machine.lathe", 0.5f, 0.7f);
        }
        if (calT > 0 && --calT == 0) { drift = 0; event("NUTRUNNER CALIBRATED against the reference transducer - drift 0.0 %"); }
        cell(on, sp);
        if (ctl.get("k_eject") == 1 && on) eject();
        tRpm.add((float) rpm); tKw.add((float) kw); tOil.add((float) oilP); tCool.add((float) coolT); tSmoke.add((float) smoke); tBoost.add((float) boost);
        alarms(on);
        panel(on);
    }

    // ---- the test cell, once a second ------------------------------------------------------------------------------------
    void cell(boolean on, double sp) {
        if (cFam < 0) { rpm = kw = oilP = boost = smoke = ccp = 0; coolT += (25 - coolT) * 0.02; exh += (25 - exh) * 0.05; return; }
        ItemEngine9.Fam f = F(cFam);
        String stop = null;
        if (phase > 0) {
            if (!on) stop = "POWER LOST - engine control dead";
            else if (estop() || dcsEsd) stop = "E-STOP / FACTORY ESD";
            else if (!doorShut()) stop = "CELL DOOR OPENED - interlock";
            else if (!vent()) stop = "CELL VENTILATION OFF - CO / fume interlock";
        }
        if (stop != null) { shutdown(stop, true); return; }
        switch (phase) {
            case 1 -> {                                                              // prelube
                preT += sp;
                oilP += (0.6 * oilF - oilP) * 0.3;
                if (preT >= prelubeNeed(f) && preT - sp < prelubeNeed(f)) { note("PRELUBE complete - oil in every bearing"); PackSounds.play(world, pos, "machine.pump", 0.5f, 1.2f); }
            }
            case 2 -> {                                                              // cranking
                crankT += 1;
                rpm = 90 + world.rand.nextInt(30);
                if (crankT >= Math.max(2, f.sim.crankS)) {
                    phase = 3; rpm = f.sim.idle; steadyT = 0;
                    event("ENGINE STARTED s/n " + Long.toHexString(cSn & 0xFFFFFF).toUpperCase(Locale.ROOT) + (dry ? " - DRY START (no prelube)" : ""));
                    PackSounds.play(world, pos, "grid.motor_start", 1.2f, 0.6f);
                    if (f.turbo() && !cPrimed && !fedNotPrimed) { fedNotPrimed = true; boostF *= 0.82; event("TURBO NOT PRIMED - the turbo bearings ran dry on start-up: boost lost"); AlarmManager.get(world).raise(world, akey("turbo"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "TURBOCHARGER started dry at engine works " + tag() + " - bearing damage, low boost", pos, false); }
                }
            }
            case 3 -> run(f, sp);
            default -> { rpm *= 0.4; kw = 0; boost *= 0.5; smoke *= 0.7; oilP *= 0.5; ccp += (0 - ccp) * 0.2; coolT += ((water() ? 25 : coolT) - coolT) * 0.01 * sp / 10; exh += (25 - exh) * 0.03 * sp / 10; }
        }
    }

    double prelubeNeed(ItemEngine9.Fam f) { return f.sim.prelube <= 0 ? 0 : f.sim.prelube * 15; }

    void run(ItemEngine9.Fam f, double sp) {
        int n = notch();
        double L = loadSet();
        if (n != lastNotchSeen || ctl.get("s_load") != lastLoadSeen) { if (n > lastNotchSeen && L > 0) spike = f.turbo() ? 18 * (1.1 - boostF) + 6 : 4; lastNotchSeen = n; lastLoadSeen = ctl.get("s_load"); steadyT = 0; }
        double target = govRpm(f, n);
        // losing the dyno under load: the governor can't catch it
        if (!dyno() && lastLoadKw > f.kw * 0.5) { rpm = target + f.sim.max * 0.2 * lastLoadKw / f.kw; note(String.format(Locale.ROOT, "DYNO LOAD LOST at %.0f kW - speed flare to %.0f rpm", lastLoadKw, rpm)); }
        else rpm += (target - rpm) * 0.5;
        double want = L * avail(f, n, comp, boostF, fric, perf, runin);
        kw += (want - kw) * 0.5;
        lastLoadKw = dyno() ? kw : 0;
        double frac = kw / f.kw, rf = rpm / f.sim.max;
        boost = f.sim.maxBoostKpa * Math.pow(Math.max(0, frac), 0.8) * boostF;
        spike *= 0.6;
        smoke = smokeOf(frac, comp, boostF, f.turbo(), runin) + spike + (fedNotPrimed ? 6 * frac : 0);
        maxSmoke = Math.max(maxSmoke, smoke);
        bsfc = kw > 30 ? bsfc(frac, comp, fric, perf) : 0;
        fuelLh = fuelLh(f, kw, bsfc(frac, comp, fric, perf), rf);
        // coolant: the thermostat holds 82 °C with the cell's cooling water on
        if (water()) coolT += (Math.min(82 + 6 * frac, 40 + 60 * frac + 30) - coolT) * 0.04 * sp / 10 + 0.01;
        else coolT += (0.25 + 1.4 * frac) * sp / 10;
        oilP = oilBar(rf, oilF, coolT);
        ccp = ccpOf(frac, comp, runin, dry);
        exh = 180 + 380 * frac * fric / Math.max(0.5, boostF) + spike * 4;
        // fuel from the day tank
        double ml = fuelLh / 3600 * 1000 * sp * Engine9Config.fuelScale;
        fuelUsedL += fuelLh / 3600 * sp;
        if (Engine9Config.needFuel && ml > 0) {
            int want2 = (int) Math.floor(ml + world.rand.nextDouble());
            FluidStack got = want2 > 0 ? fuel.drain(want2, true) : null;
            if (want2 > 0 && (got == null || got.amount < want2)) { shutdown("FUEL STARVATION - the day tank is empty (pipe diesel in)", true); return; }
        }
        // run-in: the rings seat under load
        if (L > 0) runin = Math.min(1, runin + sp / RUNIN_S * (0.4 + 0.6 * L));
        // the run-in schedule
        if (auto() && step >= 0) {
            stepT += sp;
            if (stepT >= RI_MIN[step] * 60) { capture(n, L); step++; stepT = 0; if (step >= RI_NOTCH.length) { step = -1; ctl.set("k_auto", 0); event("RUN-IN SCHEDULE COMPLETE - " + Math.round(runin * 100) + " % seated, N8 point " + Math.round(ptKw[8]) + " kW - shut down and CERTIFY"); PackSounds.play(world, pos, "ui.beep_ok", 1f, 1f); } else note("RUN-IN step " + (step + 1) + "/5: " + NOTCH[RI_NOTCH[step]] + " at " + Math.round(RI_LOAD[step] * 100) + " % load"); }
        } else if (auto() && step < 0 && runin < 1) { step = 0; stepT = 0; event("RUN-IN SCHEDULE started"); }
        else if (!auto() && (steadyT += 1) >= 20 && (L >= 1 || n == 0)) { if (ptKw[n] < 0 || steadyT == 20) capture(n, L); }
        // protection
        if (Engine9Config.cellTrips) {
            if (oilP < 1.0 && crankT++ > 8) { shutdown(String.format(Locale.ROOT, "LOW LUBE OIL PRESSURE %.1f bar - shutdown", oilP), true); return; }
            if (coolT > 105) { shutdown(String.format(Locale.ROOT, "HIGH WATER TEMPERATURE %.0f °C - shutdown (cooling water?)", coolT), true); return; }
            if (ccp > CCP_TRIP) { shutdown(String.format(Locale.ROOT, "OIL MIST DETECTOR - crankcase pressure %.1f mbar", ccp), true); return; }
            if (rpm > f.sim.max * 1.15) { shutdown(String.format(Locale.ROOT, "OVERSPEED %.0f rpm - shutdown", rpm), true); return; }
        }
        if (age % 40 < 20) PackSounds.play(world, pos, "grid.motor_run", 0.4f + (float) frac * 0.6f, 0.5f + (float) rf * 0.6f);
        if (frac > 0.3 && smoke > 15 && world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.SMOKE_LARGE, pos.getX() - 0.6, pos.getY() + 2.2, pos.getZ() + 0.6, 2 + (int) (smoke / 15), 0.1, 0.1, 0.1, 0.01);
    }

    /** a power-curve point at this notch */
    void capture(int n, double L) {
        if (L < 1 && n != 0) return;
        ptKw[n] = kw; ptBsfc[n] = bsfc; ptSmoke[n] = smoke; ptOil[n] = oilP;
        note(String.format(Locale.ROOT, "POINT %s: %.0f kW, BSFC %.0f g/kWh, smoke %.0f %%, oil %.1f bar", NOTCH[n], kw, bsfc, smoke, oilP));
    }

    void shutdown(String why, boolean trip) {
        if (phase == 0) return;
        phase = 0; preT = 0; crankT = 0; step = -1; ctl.set("k_auto", 0); lastLoadKw = 0;
        if (trip) {
            tripped = why;
            AlarmManager.get(world).raise(world, akey("trip"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "TEST CELL TRIP at engine works " + tag() + ": " + why, pos, false);
            event("TRIP " + why);
            PackSounds.play(world, pos, "grid.motor_stop", 1f, 0.6f);
        } else event("ENGINE STOPPED: " + why);
    }

    // ---- the line --------------------------------------------------------------------------------------------------------
    String load(EntityPlayer p) {
        if (lAt >= 0) return "§eThe pallet still carries a " + F(lFam).label + " (" + STN[lAt] + ")";
        int f = famSel();
        if (take(0, Shape8Tile::steel, BLOCK_STEEL[f]).isEmpty()) return "§cA " + F(f).label + " block needs " + BLOCK_STEEL[f] + " steel ingots in the block castings bin";
        lFam = f; lAt = 0; rwk = false; align = -1; bores = 0; dist = 0; turnNm = -1; endplay = -1; fitted = false; primed = false; forced = false; crankQ = headQ = turboQ = 1; lSn = world.rand.nextLong(); bs = new int[0]; nok = new int[0];
        event("BLOCK LOADED on the pallet: " + F(f).label + " (" + who(p) + ")");
        PackSounds.play(world, pos, "machine.clunk", 0.8f, 0.8f);
        return "§aBlock on the boring mill - BORE it";
    }

    String bore(EntityPlayer p) {
        if (lAt != 0) return "§cNo block at the boring mill";
        if (boreT > 0) return "§eBoring in progress";
        boreT = FEED_S[feed()];
        event((align < 0 ? "LINE BORE" : "RE-BORE") + " started, feed " + FEED[feed()]);
        return "§bBoring the main bearing saddles and liner bores (" + FEED[feed()] + ")";
    }

    String fit(EntityPlayer p) {
        if (lAt < 1 || lAt > 3) return "§cThe pallet is not at an assembly station";
        if (fitted) return "§7Already fitted - run the tightening program";
        int f = lFam;
        if (lAt == 1) {
            if (count(1, KIT) < KITS[f] || count(1, P(ItemPart.Part.GEARBOX)) < 1 || count(1, P(ItemPart.Part.BEARING)) < BEARINGS[f])
                return "§cCRANK station needs " + KITS[f] + " Power Unit Overhaul Kits, 1 Gearbox (gear train) and " + BEARINGS[f] + " Ball Bearings in the parts cage";
            take(1, KIT, KITS[f]); take(1, P(ItemPart.Part.GEARBOX), 1); take(1, P(ItemPart.Part.BEARING), BEARINGS[f]);
        } else if (lAt == 2) {
            if (count(1, P(ItemPart.Part.SEAL)) < SEALS[f]) return "§cHEADS station needs " + SEALS[f] + " Seals (head gaskets) in the parts cage";
            take(1, P(ItemPart.Part.SEAL), SEALS[f]);
        } else {
            if (count(1, P(ItemPart.Part.FAN)) < 1 || count(1, P(ItemPart.Part.SHAFT)) < 1) return "§cTURBO station needs 1 Cooling Fan (compressor wheel) and 1 Steel Shaft (rotor) in the parts cage";
            take(1, P(ItemPart.Part.FAN), 1); take(1, P(ItemPart.Part.SHAFT), 1);
        }
        fitted = true; bs = new int[bolts(lAt)]; nok = new int[bs.length]; dist = 0;
        event("FITTED at " + STN[lAt] + ": " + (lAt == 1 ? "crankshaft, rods, pistons, liners, main caps + gear train" : lAt == 2 ? F(f).cyl + " cylinder heads + gaskets" : "turbocharger, V-band, oil feed"));
        PackSounds.play(world, pos, "machine.jack", 0.8f, 0.9f);
        return "§a" + bs.length + " bolts started by hand - run the program: SNUG, 70 %, FINAL" + (lAt == 3 ? "" : ", ANGLE");
    }

    /** one nutrunner pass at the selected stage over every bolt, in the selected pattern */
    String runPass(EntityPlayer p) {
        if (lAt < 1 || lAt > 3) return "§cNo station to tighten";
        if (!fitted) return "§cFIT the parts first";
        if (calT > 0) return "§eNutrunner on the calibration rig";
        int[] prog = PROGRAM[lAt];
        int k = -1;
        for (int i = 0; i < prog.length; i++) if (prog[i] == stageSel()) k = i;
        if (k < 0) return "§cThe turbo flange program is SNUG then FINAL - no " + STAGE[stageSel()];
        int hit = 0, bad = 0, skipped = 0;
        for (int b = 0; b < bs.length; b++) {
            if (bs[b] > k + 1) continue;
            if (bs[b] == k + 1 && nok[b] == 0) continue;
            if (bs[b] < k) skipped += k - bs[b];
            double tq = TQ_NM[lAt] * STAGE_K[prog[k]], rd = tq * (1 + drift + world.rand.nextGaussian() * 0.015);
            double deg = prog[k] == 3 ? ANGLE[lAt] * (1 + drift * 0.5 + world.rand.nextGaussian() * 0.02) : 0;
            boolean ok = Math.abs(rd / tq - 1) <= TQ_WIN && (prog[k] != 3 || Math.abs(deg / ANGLE[lAt] - 1) <= TQ_WIN * 1.5);
            nok[b] = ok ? 0 : 1; bs[b] = k + 1; hit++; if (!ok) bad++;
            lastNm = prog[k] == 3 ? TQ_NM[lAt] * 1.12 * (1 + drift) : rd; lastDeg = deg;
        }
        if (hit == 0) return "§7Every bolt is already at " + STAGE[prog[k]];
        if (skipped > 0) { dist += 0.4 * Math.min(4, (double) skipped / bs.length * 2); note("STAGE SKIPPED on " + STN[lAt] + " - bolts went straight to " + STAGE[prog[k]]); }
        if (k >= 1 && orderSel() != RIGHT_ORDER[lAt]) { dist += 0.5; note("WRONG PATTERN " + ORDER[orderSel()] + " on " + STN[lAt] + " (should be " + ORDER[RIGHT_ORDER[lAt]] + ")"); }
        drift += world.rand.nextGaussian() * 0.006 + 0.002;
        passes++;
        lastPass = String.format(Locale.ROOT, "%s %s %s: %d bolts, %d NOK", STN[lAt], STAGE[prog[k]], ORDER[orderSel()], hit, bad);
        note(lastPass);
        PackSounds.play(world, pos, "machine.air_tool", 0.9f, 0.9f + (float) k * 0.1f);
        return (bad > 0 ? "§e" : "§a") + lastPass + String.format(Locale.ROOT, " · last %.0f N·m%s", lastNm, lastDeg > 0 ? String.format(Locale.ROOT, " %.0f°", lastDeg) : "");
    }

    boolean complete() { if (bs.length == 0) return false; int full = PROGRAM[lAt].length; for (int b = 0; b < bs.length; b++) if (bs[b] < full || nok[b] != 0) return false; return true; }
    int nokLeft() { int n = 0; for (int x : nok) n += x; return n; }
    double incomplete() { if (bs.length == 0) return 1; int full = PROGRAM[lAt].length, miss = 0; for (int x : bs) miss += full - Math.min(full, x); return (double) miss / (bs.length * full); }

    String turn(EntityPlayer p) {
        if (lAt != 1 || !fitted) return "§cThe turn check is done at the CRANK station with the caps fitted";
        turnNm = 55 + 180 * dist + Math.max(0, align - 10) * 2.5 + incomplete() * 300 + world.rand.nextDouble() * 15;
        event(String.format(Locale.ROOT, "CRANK TURN TORQUE %.0f N·m (max %.0f) %s", turnNm, TURN_MAX, turnNm <= TURN_MAX ? "OK" : "TOO TIGHT - bores distorted"));
        PackSounds.play(world, pos, "machine.servo", 0.8f, 0.6f);
        return (turnNm <= TURN_MAX ? "§a" : "§c") + String.format(Locale.ROOT, "Crank turns at %.0f N·m (max %.0f)", turnNm, TURN_MAX);
    }

    String endPlay(EntityPlayer p) {
        if (lAt != 3 || !fitted) return "§cEnd play is measured at the TURBO station";
        endplay = 70 + world.rand.nextGaussian() * 18 + dist * 25;
        boolean ok = endplay >= 50 && endplay <= 120;
        event(String.format(Locale.ROOT, "TURBO END PLAY %.0f µm (50-120) %s", endplay, ok ? "OK" : "OUT"));
        return (ok ? "§a" : "§c") + String.format(Locale.ROOT, "Rotor end play %.0f µm (50-120)", endplay);
    }

    String next(EntityPlayer p) {
        if (lAt < 0) return "§cNo pallet on the line - LOAD a block";
        if (boreT > 0) return "§eBoring in progress";
        boolean last = lAt == 3 || (lAt == 2 && !F(lFam).turbo());
        String hold = null;
        if (lAt == 0 && align < 0) hold = "the block is not bored";
        else if (lAt == 0 && align > ALIGN_MAX) hold = String.format(Locale.ROOT, "alignment %.0f µm > %.0f - RE-BORE", align, ALIGN_MAX);
        else if (lAt >= 1 && !fitted) hold = "parts not fitted";
        else if (lAt >= 1 && !complete()) hold = "tightening not complete (" + nokLeft() + " NOK, " + Math.round(incomplete() * 100) + " % stages missing)";
        else if (lAt == 1 && (turnNm < 0 || turnNm > TURN_MAX)) hold = turnNm < 0 ? "crank TURN check not done" : "crank turn torque too high";
        else if (lAt == 3 && (endplay < 50 || endplay > 120)) hold = endplay < 0 ? "turbo END PLAY not measured" : "turbo end play out of limits";
        else if (lAt == 3 && !primed) hold = "turbo not PRIMEd with oil";
        if (hold != null && lAt == 0 && align < 0) return "§cPLC holds the pallet: " + hold;
        if (hold != null && !bypass()) return "§cPLC holds the pallet: " + hold + " §7(BYPASS key forces it)";
        if (hold != null) { forced = true; event("PLC BYPASS at " + STN[lAt] + ": " + hold + " (" + who(p) + ")"); }
        if (lAt >= 1) {
            double q = quality(dist, nokLeft(), lAt >= 1 && fitted ? incomplete() : 1);
            if (lAt == 1) crankQ = Math.min(q, turnNm > TURN_MAX ? 0.6 : 1);
            else if (lAt == 2) headQ = q;
            else turboQ = Math.min(q, endplay >= 50 && endplay <= 120 ? 1 : 0.7);
            note(String.format(Locale.ROOT, "%s released, quality %.0f %%", STN[lAt], q * 100));
        }
        if (last || rwk) return toCell(p);
        lAt++; fitted = false; bs = new int[0]; nok = new int[0]; dist = 0;
        PackSounds.play(world, pos, "machine.clunk", 0.7f, 1.1f);
        return "§aPallet indexed to " + STN[lAt] + " - FIT the parts";
    }

    String toCell(EntityPlayer p) {
        if (cFam >= 0) return "§cThe test cell is occupied - certify or scrap that engine first";
        if (doorShut()) return "§cOpen the test cell door to roll the engine in";
        if (!rwk && count(1, P(ItemPart.Part.CIRCUIT)) < ECUS[lFam]) return "§cThe engine needs " + ECUS[lFam] + " Control Circuits (governor / ECU) in the parts cage before the cell";
        if (!rwk) take(1, P(ItemPart.Part.CIRCUIT), ECUS[lFam]);
        rwk = false;
        cFam = lFam; cSn = lSn; cAlign = align; cCrank = crankQ; cHead = headQ; cTurbo = turboQ; cPrimed = primed || !F(lFam).turbo(); cForced = forced;
        fric = 1 + Math.max(0, align - 15) * 0.002 + (1 - crankQ) * 0.12;
        oilF = 0.4 + 0.6 * crankQ;
        comp = 0.86 + 0.14 * headQ;
        boostF = F(lFam).turbo() ? 0.75 + 0.25 * turboQ : 1;
        perf = 0.997 + world.rand.nextDouble() * 0.008;
        phase = 0; runin = 0; step = -1; maxSmoke = 0; dry = false; fedNotPrimed = false; tripped = ""; fuelUsedL = 0; coolT = 25;
        Arrays.fill(ptKw, -1); Arrays.fill(ptBsfc, 0); Arrays.fill(ptSmoke, 0); Arrays.fill(ptOil, 0);
        event("ENGINE INTO THE TEST CELL: " + F(cFam).label + " s/n " + Long.toHexString(cSn & 0xFFFFFF).toUpperCase(Locale.ROOT) + (forced ? " (built with PLC BYPASS)" : ""));
        lFam = -1; lAt = -1; bs = new int[0]; nok = new int[0]; fitted = false;
        PackSounds.play(world, pos, "machine.servo", 0.8f, 0.7f);
        return "§aEngine rolled into the cell - shut the door, ventilation + cooling water ON, PRELUBE, START";
    }

    // ---- the cell's buttons ----------------------------------------------------------------------------------------------
    String prelube(EntityPlayer p) {
        if (cFam < 0) return "§cNo engine in the cell";
        if (phase != 0) return "§7The engine is " + (phase == 1 ? "on prelube" : "running");
        if (F(cFam).sim.prelube <= 0) return "§7A switcher engine has no prelube pump - just START";
        phase = 1; preT = 0; note("PRELUBE pump on");
        return "§bPrelube pump running (" + Math.round(prelubeNeed(F(cFam)) / Engine9Config.cellSpeedup) + " s)";
    }

    String start(EntityPlayer p) {
        if (cFam < 0) return "§cNo engine in the cell";
        if (phase >= 2) return "§7Already " + (phase == 2 ? "cranking" : "running");
        if (!doorShut()) return "§cCell door open - interlock";
        if (!vent()) return "§cCell ventilation off - interlock";
        if (Engine9Config.needFuel && fuel.getFluidAmount() <= 0) return "§cDay tank empty - pipe diesel into the engine works";
        ItemEngine9.Fam f = F(cFam);
        if (prelubeNeed(f) > 0 && (phase != 1 || preT < prelubeNeed(f))) { dry = true; oilF *= 0.9; AlarmManager.get(world).raise(world, akey("dry"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "DRY START at engine works " + tag() + " - started without a full prelube", pos, false); }
        phase = 2; crankT = 0; tripped = "";
        if (!water()) note("STARTED WITHOUT COOLING WATER - watch the coolant temperature");
        PackSounds.play(world, pos, "cab.compressor", 1f, 0.7f);
        return "§bCranking...";
    }

    String cert(EntityPlayer p) {
        if (cFam < 0) return "§cNo engine in the cell";
        if (phase != 0) return "§cShut the engine down first";
        List<String> fail = failures();
        if (!fail.isEmpty()) {
            int d = diag();
            return "§cNOT CERTIFIED: " + String.join(", ", fail) + " §7- diagnosis: " + STN[d] + " (REWORK sends it back there, or SCRAP)";
        }
        ItemEngine9.Fam f = F(cFam);
        String sn = Long.toHexString(cSn & 0xFFFFFF).toUpperCase(Locale.ROOT);
        String c = String.format(Locale.ROOT, "Test cert s/n %s: N8 %.0f kW (%.1f %%) at %.0f rpm\nBSFC %.0f g/kWh · smoke max %.0f %% · oil %.1f / %.1f bar\nRun-in %.0f %% · %.0f L fuel · %s %s%s",
                sn, ptKw[8], ptKw[8] / f.kw * 100, f.sim.max, ptBsfc[8], maxSmoke, ptOil[0], ptOil[8], runin * 100, fuelUsedL, DepotClock.stamp(world), wiredName(), cForced ? " · PLC BYPASS noted" : "");
        ItemStack e = ItemEngine9.make(f, c);
        if (!give(e)) return "§cEngines-out bay full";
        made++;
        String r = String.format(Locale.ROOT, "§a%s s/n %s CERTIFIED §7%.0f kW, BSFC %.0f, smoke %.0f %%", f.label, sn, ptKw[8], ptBsfc[8], maxSmoke);
        records.add(0, r); while (records.size() > 14) records.remove(records.size() - 1);
        event(r.replaceAll("§.", ""));
        cFam = -1;
        PackSounds.play(world, pos, "ui.beep_ok", 1f, 1.2f);
        return r;
    }

    List<String> failures() {
        ItemEngine9.Fam f = F(cFam);
        List<String> l = new ArrayList<>();
        if (runin < 1) l.add("run-in " + Math.round(runin * 100) + " %");
        if (ptKw[8] < 0) l.add("no N8 full-load point");
        else {
            if (ptKw[8] < f.kw * KW_MIN) l.add(String.format(Locale.ROOT, "power %.1f %%", ptKw[8] / f.kw * 100));
            if (ptBsfc[8] > BSFC_MAX) l.add(String.format(Locale.ROOT, "BSFC %.0f", ptBsfc[8]));
            if (ptOil[8] < OIL_N8) l.add(String.format(Locale.ROOT, "oil %.1f bar at N8", ptOil[8]));
        }
        if (ptKw[0] < 0) l.add("no idle point");
        else if (ptOil[0] < OIL_IDLE) l.add(String.format(Locale.ROOT, "oil %.1f bar at idle", ptOil[0]));
        if (maxSmoke > SMOKE_MAX) l.add(String.format(Locale.ROOT, "smoke %.0f %%", maxSmoke));
        if (!tripped.isEmpty()) l.add("tripped: " + tripped);
        return l;
    }

    int diag() {
        ItemEngine9.Fam f = F(cFam);
        double kwFrac = ptKw[8] < 0 ? avail(f, 8, comp, boostF, fric, perf, 1) / f.kw : ptKw[8] / f.kw;
        double oil8 = ptKw[8] < 0 ? oilBar(1, oilF, 82) : ptOil[8];
        double b = ptKw[8] < 0 ? bsfc(1, comp, fric, perf) : ptBsfc[8];
        return diagnose(kwFrac, b, maxSmoke, oil8, ccpOf(1, comp, 1, dry), f.turbo(), boostF, comp, fric, oilF);
    }

    String rework(EntityPlayer p) {
        if (cFam < 0) return "§cNo engine in the cell";
        if (phase != 0) return "§cShut the engine down first";
        if (lAt >= 0) return "§cThe line pallet is busy - finish that engine first";
        if (failures().isEmpty()) return "§7This engine passes - CERTIFY it";
        int d = diag();
        lFam = cFam; lSn = cSn; lAt = d; align = d == 0 ? 60 : cAlign; crankQ = cCrank; headQ = cHead; turboQ = cTurbo; primed = cPrimed; forced = cForced; rwk = true;
        fitted = d >= 1; bs = new int[d >= 1 ? bolts(d) : 0]; nok = new int[bs.length]; dist = 0; turnNm = -1; endplay = -1;
        if (d == 1) crankQ = 1; else if (d == 2) headQ = 1; else if (d == 3) turboQ = 1;
        cFam = -1; reworks++;
        event("REWORK: engine back to the " + STN[d] + " station (" + who(p) + ")");
        return "§eEngine back on the pallet at " + STN[d] + (d == 0 ? " - RE-BORE it" : " - bolts slackened: run the whole tightening program again");
    }

    String scrap(EntityPlayer p) {
        if (cFam < 0) return "§cNo engine in the cell";
        if (phase != 0) return "§cShut the engine down first";
        if (!give(scrapOut(BLOCK_STEEL[cFam] / 2))) return "§cOutput bay full";
        scrapped++;
        event("ENGINE SCRAPPED s/n " + Long.toHexString(cSn & 0xFFFFFF).toUpperCase(Locale.ROOT) + " (" + who(p) + ")");
        cFam = -1;
        return "§cEngine scrapped - the block goes back as Steel Scrap";
    }

    // ---- alarms + the model's panel ---------------------------------------------------------------------------------------
    void alarms(boolean on) {
        boolean run = phase == 3;
        alarm("oil", on && run && oilP < 1.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "LUBE OIL PRESSURE LOW on the test engine at engine works %s: %.1f bar", tag(), oilP));
        alarm("cool", on && run && coolT > 95, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "COOLANT HOT on the test engine at engine works %s: %.0f °C", tag(), coolT));
        alarm("smoke", on && run && smoke > SMOKE_MAX, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "SMOKE OPACITY %.0f %% at engine works %s (limit %.0f)", smoke, tag(), SMOKE_MAX));
        alarm("mist", on && run && ccp > CCP_TRIP * 0.6, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "CRANKCASE PRESSURE HIGH at engine works %s: %.1f mbar (oil mist)", tag(), ccp));
        alarm("fuel", on && cFam >= 0 && Engine9Config.needFuel && fuel.getFluidAmount() < TANK / 10, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "TEST CELL DAY TANK LOW at engine works " + tag() + " - " + fuel.getFluidAmount() + " mB of diesel");
        alarm("cal", on && Math.abs(drift) > 0.035, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "NUTRUNNER CALIBRATION DUE at engine works %s: drift %.1f %%", tag(), drift * 100));
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Engine works " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        ItemEngine9.Fam f = cFam >= 0 ? F(cFam) : null;
        boolean run = phase == 3;
        put("borl", on && boreT > 0); put("alnl", on && lAt == 0 && align >= 0 && align <= ALIGN_MAX); put("fitl", on && fitted); put("okl", on && lAt >= 1 && complete());
        put("nokl", on && nokLeft() > 0); put("call", on && (Math.abs(drift) > 0.035 || calT > 0)); put("turnl", on && turnNm >= 0 && turnNm <= TURN_MAX); put("priml", on && primed);
        put("bypl", on && bypass()); put("dorl", on && doorShut()); put("ventl", vent()); put("watl", water()); put("dynl", dyno());
        put("prel", on && phase == 1); put("runl", on && run); put("autl", on && step >= 0); put("oill", on && run && oilP < 1.8); put("hotl", on && run && coolT > 95);
        put("smkl", on && run && smoke > SMOKE_MAX); put("mstl", on && run && ccp > CCP_TRIP * 0.6); put("ovsl", on && f != null && rpm > f.sim.max * 1.05); put("fuell", on && fuel.getFluidAmount() < TANK / 10);
        put("tripl", on && !tripped.isEmpty()); put("passl", on && cFam >= 0 && phase == 0 && failures().isEmpty()); put("esdl", powered() && dcsEsd); put("fulll", on && outFree() == 0);
        put("g_rpm", f == null ? 0 : (int) Math.round(rpm / (f.sim.max * 1.2) * 100)); put("g_kw", f == null ? 0 : (int) Math.round(kw / f.kw * 100)); put("g_oil", (int) Math.round(oilP / 6 * 100));
        put("g_cool", (int) Math.round(Math.min(100, coolT / 120 * 100))); put("g_boost", f == null || !f.turbo() ? 0 : (int) Math.round(boost / f.sim.maxBoostKpa * 100)); put("g_smoke", (int) Math.round(Math.min(100, smoke * 2)));
        put("g_fuel", fuel.getFluidAmount() * 100 / TANK); put("g_exh", (int) Math.round(Math.min(100, exh / 650 * 100))); put("g_ccp", (int) Math.round(Math.min(100, ccp / CCP_TRIP * 100)));
        text("d_line", lAt < 0 ? "LINE EMPTY" : F(lFam).name() + " " + STN[lAt]);
        text("d_bore", boreT > 0 ? String.format(Locale.ROOT, "BORING %.0fS", boreT) : align < 0 ? "ALIGN ---" : String.format(Locale.ROOT, "ALIGN %.0f UM", align));
        text("d_tq", lastPass.isEmpty() ? "NUTRUNNER READY" : String.format(Locale.ROOT, "%.0fNM %.0fD NOK%d", lastNm, lastDeg, nokLeft()));
        text("d_stage", STAGE[stageSel()] + " " + ORDER[orderSel()]);
        text("d_rpm", f == null ? "RPM ---" : String.format(Locale.ROOT, "%.0f RPM %s", rpm, NOTCH[notch()]));
        text("d_kw", f == null ? "KW ---" : String.format(Locale.ROOT, "%.0f KW %.0f%%", kw, kw / f.kw * 100));
        text("d_bsfc", f == null ? "BSFC ---" : String.format(Locale.ROOT, "%.0f G/KWH %.0f L/H", bsfc, phase == 3 ? fuelLh : 0));
        text("d_smoke", f == null ? "SMOKE ---" : String.format(Locale.ROOT, "SMOKE %.0f%% MAX %.0f", smoke, maxSmoke));
        text("d_oil", f == null ? "OIL ---" : String.format(Locale.ROOT, "OIL %.1fB W%.0fC", oilP, coolT));
        text("d_boost", f == null ? "BOOST ---" : f.turbo() ? String.format(Locale.ROOT, "BOOST %.0f KPA", boost) : "ROOTS BLOWN");
        text("d_step", f == null ? "CELL EMPTY" : step >= 0 ? String.format(Locale.ROOT, "STEP %d/5 %.1f MIN", step + 1, (RI_MIN[step] * 60 - stepT) / 60) : String.format(Locale.ROOT, "RUN-IN %.0f%%", runin * 100));
        text("d_fuel", String.format(Locale.ROOT, "DAY TANK %d L", fuel.getFluidAmount() / 1000));
        text("d_msg", !on ? "" : !tripped.isEmpty() && cFam >= 0 ? "TRIP " + tripped.toUpperCase(Locale.ROOT) : msg.isEmpty() ? (phase == 3 ? "ENGINE RUNNING" : cFam >= 0 ? "ENGINE IN CELL" : "READY") : msg.replaceAll("§.", "").toUpperCase(Locale.ROOT));
        if (world.getTotalWorldTime() % 100 == 0) msg = "";
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { boreT = 0; event("E-STOP (" + who(p) + ")"); } return estop() ? "§cE-STOP - boring mill, nutrunners and the test engine stopped" : "§aE-stop released"; }
        if (id.equals("s_fam") && lAt >= 0) return "§cA " + F(lFam).label + " is on the line - finish it before changing the family";
        if (id.equals("s_door") && phase >= 2) return "§cThe door is locked while the engine runs - STOP it first";
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zblk": return openStore(p, 0);
            case "zparts": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cDCS factory ESD active";
        String r;
        switch (id) {
            case "load": r = load(p); break;
            case "bore": r = bore(p); break;
            case "fit": r = fit(p); break;
            case "run": r = runPass(p); break;
            case "cal": if (calT > 0) r = "§eCalibrating"; else { calT = 5; r = String.format(Locale.ROOT, "§bNutrunner on the reference transducer (drift %.1f %%)", drift * 100); } break;
            case "turn": r = turn(p); break;
            case "endp": r = endPlay(p); break;
            case "prime": if (lAt != 3 || !fitted) r = "§cPrime the turbo at the TURBO station"; else { primed = true; PackSounds.play(world, pos, "machine.pump", 0.6f, 1.4f); r = "§aTurbo bearings primed with 0.5 L of clean oil"; note("TURBO PRIMED"); } break;
            case "next": r = next(p); break;
            case "prelube": r = prelube(p); break;
            case "start": r = start(p); break;
            case "stop": if (phase == 0) r = "§7Engine not running"; else { shutdown("normal stop (" + who(p) + ")", false); r = "§7Engine stopping"; } break;
            case "cert": r = cert(p); break;
            case "rework": r = rework(p); break;
            case "scrap": r = scrap(p); break;
            case "reset": tripped = ""; r = "§7Trip reset"; break;
            default: return null;
        }
        if (r != null) msg = r;
        return r;
    }

    // ---- fluid: the cell's day tank ---------------------------------------------------------------------------------------
    @Override public boolean hasCapability(Capability<?> c, EnumFacing f) { return c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @Override @SuppressWarnings("unchecked")
    public <T> T getCapability(Capability<T> c, EnumFacing f) { return c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY ? (T) fuel : super.getCapability(c, f); }

    // ---- screens ---------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        ItemEngine9.Fam cf = cFam >= 0 ? F(cFam) : null;
        Pg s = new Pg("Diesel Engine Works - Assembly Line + Test Cell " + tag(), (phase == 3 ? "§aRUNNING " : "§7") + (cf == null ? "cell empty" : cf.name()) + String.format(Locale.ROOT, " §f· made %d scrap %d rework %d", made, scrapped, reworks), page,
                "LINE", "NUTRUNNER", "TEST CELL", "TRENDS", "POWER CURVE", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        switch (page) {
            case 1 -> {
                s.line("§7Station §f" + (lAt < 0 ? "-" : STN[lAt]) + (lAt >= 1 && lAt <= 3 ? String.format(Locale.ROOT, " §7· target §f%d N·m%s §7· pattern §f%s", TQ_NM[lAt], ANGLE[lAt] > 0 ? " + " + ANGLE[lAt] + "°" : "", ORDER[RIGHT_ORDER[lAt]]) : ""));
                s.line(String.format(Locale.ROOT, "§7Selected §f%s %s §7· transducer drift §f%+.1f %% §7(cal over 3.5 %%) · passes %d", STAGE[stageSel()], ORDER[orderSel()], drift * 100, passes));
                if (lAt >= 1 && lAt <= 3 && fitted) {
                    int[] prog = PROGRAM[lAt];
                    for (int k = 0; k < prog.length; k++) { int n = 0; for (int x : bs) if (x >= k + 1) n++; s.bar(STAGE[prog[k]], n, bs.length, n == bs.length ? G : A, n + " / " + bs.length + " bolts"); }
                    s.bar("NOK", nokLeft(), Math.max(1, bs.length), nokLeft() > 0 ? R : G, nokLeft() + " bolts outside ±5 % - run that stage again");
                    s.line(String.format(Locale.ROOT, "§7Bore distortion from the tightening §f%.1f §7· last %s", dist, lastPass));
                } else s.line("§8(no parts fitted at a tightening station)");
                if (lAt == 1) s.line("§7Crank turn torque §f" + (turnNm < 0 ? "not checked" : f0(turnNm) + " N·m") + " §7(max 150)");
                if (lAt == 3) s.line("§7Turbo end play §f" + (endplay < 0 ? "not measured" : f0(endplay) + " µm") + " §7(50-120) · primed " + (primed ? "§aYES" : "§cNO"));
                s.button("s_stage", STAGE[stageSel()], Pg.PURPLE).button("s_order", ORDER[orderSel()], Pg.PURPLE).button("run", "RUN PASS", Pg.GREEN).button("cal", "CAL", Pg.AMBER).button("fit", "FIT", Pg.BLUE)
                        .button("turn", "TURN", Pg.GREY).button("endp", "END PLAY", Pg.GREY).button("prime", "PRIME", Pg.GREY).button("next", "NEXT", Pg.BLUE);
            }
            case 2 -> {
                if (cf == null) s.line("§8Test cell empty - an engine rolls in from the last station (NEXT).");
                else {
                    s.line(String.format(Locale.ROOT, "§7%s s/n §f%s §7· %s · run-in §f%.0f %%%s", cf.label, Long.toHexString(cSn & 0xFFFFFF).toUpperCase(Locale.ROOT), new String[]{"STOPPED", "PRELUBE", "CRANKING", "RUNNING"}[phase], runin * 100, step >= 0 ? " §b· AUTO step " + (step + 1) + "/5" : ""));
                    s.line(String.format(Locale.ROOT, "§7%.0f rpm (%s) · §f%.0f kW §7of %d · BSFC §f%.0f g/kWh §7· fuel §f%.0f L/h §7(%.0f L used)", rpm, NOTCH[notch()], kw, cf.kw, bsfc, phase == 3 ? fuelLh : 0, fuelUsedL));
                    s.line(String.format(Locale.ROOT, "§7Oil §f%.1f bar §7· coolant §f%.0f °C §7· boost §f%.0f kPa §7· exhaust §f%.0f °C §7· crankcase §f%.1f mbar §7· smoke §f%.0f %%", oilP, coolT, boost, exh, ccp, smoke));
                    if (!tripped.isEmpty()) s.line("§cLAST TRIP: " + tripped);
                }
                s.bar("SPEED", rpm, cf == null ? 1 : cf.sim.max * 1.2, cf != null && rpm > cf.sim.max * 1.05 ? R : G, f0(rpm) + " rpm");
                s.bar("POWER", kw, cf == null ? 1 : cf.kw, G, f0(kw) + " kW");
                s.bar("OIL", oilP, 6, oilP < 1.8 && phase == 3 ? R : G, f1s(oilP) + " bar");
                s.bar("COOLANT", coolT, 120, coolT > 95 ? R : G, f0(coolT) + " °C");
                s.bar("SMOKE", smoke, 60, smoke > SMOKE_MAX ? A : G, f0(smoke) + " %");
                s.bar("DAY TANK", fuel.getFluidAmount(), TANK, fuel.getFluidAmount() < TANK / 10 ? A : G, fuel.getFluidAmount() + " mB diesel");
                s.button("prelube", "PRELUBE", Pg.BLUE).button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_notch", NOTCH[ix("s_notch", 9)], Pg.PURPLE).button("s_load", "LOAD " + Math.round(LOAD[ix("s_load", 5)] * 100) + "%", Pg.PURPLE)
                        .button("k_dyno", "DYNO", dyno() ? Pg.GREEN : Pg.GREY).button("k_auto", "RUN-IN AUTO", auto() ? Pg.GREEN : Pg.GREY).button("k_cool", "WATER", water() ? Pg.GREEN : Pg.GREY).button("k_vent", "VENT", vent() ? Pg.GREEN : Pg.GREY).button("reset", "RESET TRIP", Pg.AMBER);
            }
            case 3 -> {
                double mx = cf == null ? 1500 : cf.sim.max;
                s.pen("RPM", 0x60C0FF, 0, mx * 1.2, mx, tRpm.get()).pen("kW", 0xFF6060, 0, cf == null ? 3500 : cf.kw * 1.1, cf == null ? 0 : cf.kw, tKw.get()).pen("OIL bar", 0x30E060, 0, 6, OIL_N8, tOil.get())
                        .pen("WATER °C", 0xFFB020, 0, 120, 95, tCool.get()).pen("SMOKE %", 0xB0B0B0, 0, 60, SMOKE_MAX, tSmoke.get()).pen("BOOST kPa", 0xC080FF, 0, 260, cf == null ? 0 : cf.sim.maxBoostKpa, tBoost.get()).span("last 4 min");
                s.button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> {
                if (cf == null) s.line("§8No engine in the cell.");
                else {
                    s.line(String.format(Locale.ROOT, "§7Rated §f%d kW at %.0f rpm §7· pass: N8 ≥ %.0f kW, BSFC ≤ %.0f, smoke ≤ %.0f %%, oil ≥ %.1f idle / %.1f N8", cf.kw, cf.sim.max, cf.kw * KW_MIN, BSFC_MAX, SMOKE_MAX, OIL_IDLE, OIL_N8));
                    for (int n = 0; n <= 8; n++) if (ptKw[n] >= 0) s.bar(NOTCH[n], ptKw[n], cf.kw, n == 8 && ptKw[n] < cf.kw * KW_MIN ? R : G, String.format(Locale.ROOT, "%.0f kW · %.0f g/kWh · %.0f %% · %.1f bar", ptKw[n], ptBsfc[n], ptSmoke[n], ptOil[n]));
                    List<String> fl = failures();
                    s.line(fl.isEmpty() ? "§aALL TESTS PASSED - stop the engine and CERTIFY" : "§eOpen: " + String.join(", ", fl));
                    if (!fl.isEmpty() && runin >= 1) s.line("§7Diagnosis from the symptoms: §f" + STN[diag()] + " station");
                }
                for (String r : records) s.line(r);
                s.button("cert", "CERTIFY", Pg.GREEN).button("rework", "REWORK", Pg.AMBER).button("scrap", "SCRAP", Pg.RED).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 5 -> logLines(s);
            default -> {
                for (int i = 0; i < 4; i++) {
                    boolean here = lAt == i;
                    int col = !here ? Gy : i == 0 ? (boreT > 0 ? 0xD06020 : align >= 0 && align <= ALIGN_MAX ? 0x2A8A50 : 0x6A6A90) : complete() ? 0x2A8A50 : fitted ? 0xC08010 : 0x6A6A90;
                    String sub = !here ? "-" : i == 0 ? (boreT > 0 ? "BORING" : align < 0 ? "LOADED" : f0(align) + "UM") : !fitted ? "FIT" : nokLeft() > 0 ? nokLeft() + " NOK" : complete() ? "OK" : "TQ";
                    s.box(2 + i * 17, 26, 14, 14, col, STN[i] + "/" + sub, new String[]{"bore", "run", "run", "run"}[i]);
                    if (i < 3) s.pipe(16 + i * 17, 33, 19 + i * 17, 33, 0x808080, here);
                }
                s.pipe(65, 33, 72, 33, 0x808080, false);
                s.box(72, 6, 26, 34, cf == null ? Gy : phase == 3 ? 0x2A8A50 : !tripped.isEmpty() ? 0xC03020 : 0x3A6A9A, "TEST CELL/" + (cf == null ? "empty" : cf.name() + "/" + (phase == 3 ? f0(kw) + "KW" : "STOP")), "start");
                s.box(2, 4, 14, 14, 0x3A5A40, "BLOCKS/" + count(0, Shape8Tile::steel), "zblk");
                s.box(20, 4, 14, 14, 0x3A5A40, "PARTS/" + count(1, x -> true), "zparts");
                s.box(54, 4, 14, 14, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "zout");
                s.pipe(9, 18, 9, 26, 0x806040, false); s.pipe(27, 18, 27, 26, 0x806040, false);
                s.bar("DAY TANK", fuel.getFluidAmount(), TANK, fuel.getFluidAmount() < TANK / 10 ? A : G, fuel.getFluidAmount() + " mB");
                s.bar("RUN-IN", runin * 100, 100, runin >= 1 ? G : A, f0(runin * 100) + " %");
                s.bar("NUTRUNNER", Math.abs(drift) * 100, 6, Math.abs(drift) > 0.035 ? R : G, String.format(Locale.ROOT, "drift %+.1f %%", drift * 100));
                s.button("s_fam", "JOB " + F(famSel()).name(), Pg.PURPLE).button("load", "LOAD", Pg.BLUE).button("s_feed", "FEED " + FEED[feed()], Pg.PURPLE).button("bore", "BORE", Pg.BLUE).button("fit", "FIT", Pg.BLUE)
                        .button("run", "RUN PASS", Pg.GREEN).button("next", "NEXT", Pg.BLUE).button("k_byp", "BYPASS", bypass() ? Pg.RED : Pg.GREY).button("s_door", doorShut() ? "DOOR SHUT" : "DOOR OPEN", Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Engine works " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "line %s · cell %s · made %d scrap %d", lAt < 0 ? "empty" : F(lFam).name() + " at " + STN[lAt], cFam < 0 ? "empty" : F(cFam).name() + (phase == 3 ? String.format(Locale.ROOT, " %.0f kW", kw) : " stopped"), made, scrapped);
    }
    @Override public int wiredLamp() { return !live() ? 3 : !tripped.isEmpty() && cFam >= 0 || (phase == 3 && (oilP < 1.8 || coolT > 95)) ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("rpm", rpm); m.put("kW", kw); m.put("oilBar", oilP); m.put("made", made); m.put("fuelMb", fuel.getFluidAmount()); m.put("supply", mains.what); }

    // ---- NBT -------------------------------------------------------------------------------------------------------------
    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setTag("fuel", fuel.writeToNBT(new NBTTagCompound()));
        t.setIntArray("ln", new int[]{lFam, lAt, bores, passes, calT, fitted ? 1 : 0, primed ? 1 : 0, forced ? 1 : 0, rwk ? 1 : 0});
        t.setIntArray("bs", bs); t.setIntArray("nok", nok);
        double[] lv = {boreT, align, dist, turnNm, endplay, crankQ, headQ, turboQ, drift, lastNm, lastDeg};
        for (int i = 0; i < lv.length; i++) t.setDouble("l" + i, lv[i]);
        t.setLong("lSn", lSn); t.setString("lastPass", lastPass);
        t.setIntArray("cn", new int[]{cFam, phase, step, cPrimed ? 1 : 0, dry ? 1 : 0, cForced ? 1 : 0, fedNotPrimed ? 1 : 0, made, scrapped, reworks});
        double[] cv = {cAlign, cCrank, cHead, cTurbo, fric, oilF, comp, boostF, perf, coolT, preT, crankT, runin, stepT, maxSmoke, fuelUsedL};
        for (int i = 0; i < cv.length; i++) t.setDouble("c" + i, cv[i]);
        t.setLong("cSn", cSn); t.setString("trip", tripped);
        for (int n = 0; n < 9; n++) { t.setDouble("pk" + n, ptKw[n]); t.setDouble("pb" + n, ptBsfc[n]); t.setDouble("ps" + n, ptSmoke[n]); t.setDouble("po" + n, ptOil[n]); }
        t.setString("rec", String.join("\n", records));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        fuel.readFromNBT(t.getCompoundTag("fuel"));
        int[] ln = t.getIntArray("ln");
        if (ln.length >= 8) { lFam = ln[0]; lAt = ln[1]; bores = ln[2]; passes = ln[3]; calT = ln[4]; fitted = ln[5] == 1; primed = ln[6] == 1; forced = ln[7] == 1; rwk = ln.length > 8 && ln[8] == 1; }
        bs = t.getIntArray("bs"); nok = t.getIntArray("nok"); if (nok.length != bs.length) nok = new int[bs.length];
        if (t.hasKey("l0")) { boreT = t.getDouble("l0"); align = t.getDouble("l1"); dist = t.getDouble("l2"); turnNm = t.getDouble("l3"); endplay = t.getDouble("l4"); crankQ = t.getDouble("l5"); headQ = t.getDouble("l6"); turboQ = t.getDouble("l7"); drift = t.getDouble("l8"); lastNm = t.getDouble("l9"); lastDeg = t.getDouble("l10"); }
        lSn = t.getLong("lSn"); lastPass = t.getString("lastPass");
        int[] cn = t.getIntArray("cn");
        if (cn.length >= 10) { cFam = cn[0]; phase = cn[1]; step = cn[2]; cPrimed = cn[3] == 1; dry = cn[4] == 1; cForced = cn[5] == 1; fedNotPrimed = cn[6] == 1; made = cn[7]; scrapped = cn[8]; reworks = cn[9]; }
        if (t.hasKey("c0")) { cAlign = t.getDouble("c0"); cCrank = t.getDouble("c1"); cHead = t.getDouble("c2"); cTurbo = t.getDouble("c3"); fric = t.getDouble("c4"); oilF = t.getDouble("c5"); comp = t.getDouble("c6"); boostF = t.getDouble("c7"); perf = t.getDouble("c8"); coolT = t.getDouble("c9"); preT = t.getDouble("c10"); crankT = t.getDouble("c11"); runin = t.getDouble("c12"); stepT = t.getDouble("c13"); maxSmoke = t.getDouble("c14"); fuelUsedL = t.getDouble("c15"); }
        cSn = t.getLong("cSn"); tripped = t.getString("trip");
        for (int n = 0; n < 9; n++) { ptKw[n] = t.hasKey("pk" + n) ? t.getDouble("pk" + n) : -1; ptBsfc[n] = t.getDouble("pb" + n); ptSmoke[n] = t.getDouble("ps" + n); ptOil[n] = t.getDouble("po" + n); }
        records.clear(); for (String r : t.getString("rec").split("\n")) if (!r.isEmpty()) records.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        for (ItemEngine9.Fam f : ItemEngine9.Fam.values()) {
            // a good build at N8 full load makes ≥ 97 % rated; worn heads (comp 0.9) do not
            double good = avail(f, 8, 1, 1, 1.01, 1.0, 1) / f.kw, worn = avail(f, 8, 0.9, 1, 1.01, 1.0, 1) / f.kw;
            if (good < KW_MIN || good > 1.05) bad.add(String.format(Locale.ROOT, "%s good build %.3f of rated", f, good));
            if (worn >= KW_MIN) bad.add(String.format(Locale.ROOT, "%s bad heads still %.3f of rated", f, worn));
            double lh = fuelLh(f, f.kw, bsfc(1, 1, 1, 1), 1);
            double expect = f.kw * 0.200 / 0.84;
            if (Math.abs(lh - expect) > expect * 0.05) bad.add(String.format(Locale.ROOT, "%s fuel %.0f L/h (expected ~%.0f)", f, lh, expect));
            if (govRpm(f, 0) != f.sim.idle || govRpm(f, 8) != f.sim.max) bad.add(f + " governor end points");
            if (f.turbo() == (f.sim.maxBoostKpa <= 0)) bad.add(f + " turbo flag");
        }
        if (bsfc(1, 1, 1, 1) > BSFC_MAX || bsfc(1, 1, 1.12, 1) <= BSFC_MAX) bad.add("BSFC: good ≤ limit, a 12 % friction block over it");
        if (bsfc(0.25, 1, 1, 1) <= bsfc(1, 1, 1, 1)) bad.add("BSFC should rise at part load");
        if (oilBar(1, 1, 82) < OIL_N8 || oilBar(1, 0.4 + 0.6 * 0.5, 82) >= OIL_N8) bad.add("oil pressure: good crank passes, a half-quality crank fails");
        for (ItemEngine9.Fam f : ItemEngine9.Fam.values()) if (oilBar(f.sim.idle / f.sim.max, 1, 82) < OIL_IDLE) bad.add(f + " idle oil pressure");
        if (smokeOf(1, 1, 1, true, 1) > SMOKE_MAX || smokeOf(1, 1, 0.8, true, 1) <= SMOKE_MAX) bad.add("smoke: good turbo clean, a damaged turbo smokes");
        if (ccpOf(1, 1, 1, false) > CCP_TRIP * 0.6 || ccpOf(1, 0.8, 1, false) <= CCP_TRIP) bad.add("crankcase pressure: a lifted gasket must trip the oil-mist detector");
        if (quality(0, 0, 0) != 1 || quality(1, 0, 0) >= 1 || quality(0, 0, 1) > 0.5) bad.add("station quality");
        if (boreUm(0, -1, 0.5) > ALIGN_MAX || boreUm(2, -1, 1.0) <= ALIGN_MAX || boreUm(1, 40, 0.5) >= 40) bad.add("boring: FINE in spec, FAST rough, RE-BORE improves");
        if (diagnose(1, 205, 8, 2.5, 1, true, 1, 1, 1, 0.7) != 1) bad.add("diagnosis: low oil -> CRANK");
        if (diagnose(1, 205, 40, 4.5, 1, true, 0.8, 1, 1, 1) != 3) bad.add("diagnosis: smoke + low boost -> TURBO");
        if (diagnose(0.9, 210, 12, 4.5, 6, true, 1, 0.9, 1, 1) != 2) bad.add("diagnosis: blow-by + low power -> HEADS");
        if (diagnose(1, 235, 8, 4.5, 1, false, 1, 1, 1.12, 1) != 0) bad.add("diagnosis: high BSFC + friction -> BLOCK");
        double sum = 0; for (double m : RI_MIN) sum += m;
        if (sum != 45) bad.add("run-in schedule " + sum + " min (45)");
        // the run-in seats the rings within the schedule's loaded time
        double ri = 0; for (int i = 0; i < RI_MIN.length; i++) if (RI_LOAD[i] > 0) ri += RI_MIN[i] * 60 / RUNIN_S * (0.4 + 0.6 * RI_LOAD[i]);
        if (ri < 1) bad.add(String.format(Locale.ROOT, "run-in schedule seats only %.0f %%", ri * 100));
        if (PROGRAM.length != TQ_NM.length || STAGE.length != STAGE_K.length) bad.add("tightening tables");
        return bad;
    }
}
