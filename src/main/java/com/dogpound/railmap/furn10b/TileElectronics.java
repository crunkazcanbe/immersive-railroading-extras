package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;
import java.util.function.Predicate;

/**
 * Appliance Electronics Line (batch 10 #9): SMT pick-and-place, a 5-zone reflow oven, an LCD (ACF) bonder, a motor
 * winder, a heating-element coiler, a compressor assembly cell and a functional test station.
 * <ul>
 *   <li>SMT: placement σ grows with the speed (CPH); fine-pitch parts tolerate 0.1 mm. VACUUM must hold.</li>
 *   <li>REFLOW (240 V only - on 120 V the oven is locked out): the board follows each zone with a 45 s time constant
 *   through five 0.7 m zones at the belt speed. SAC305 wants a peak of 235-255 °C (238-252 grade A), time above 217 °C of
 *   45-90 s (55-85 A), heating ramp ≤ 3 °C/s (tombstones / solder balls), cooling ≤ 4 °C/s.</li>
 *   <li>BOND: anisotropic conductive film at 180-200 °C and 2-3 MPa; ALIGN camera on or the leads short.</li>
 *   <li>WIND: 12 coils of `turns` on a 0.12 m mean turn: no-load current (55/turns)² A (≤ 1.3), torque 55/turns (≥
 *   0.85), copper loss at 2 A = I²·R(AWG) ≤ 40 W. VARNISH or it fails the 1500 V hipot.</li>
 *   <li>COIL: nichrome R = ρL/A; at 240 V P = V²/R wants 1800-2200 W (1900-2100 A); surface load over 18 W/cm² burns
 *   it out.</li>
 *   <li>ASSY (compressor): evacuate to under 500 µmHg (P = 50 + 760000·e^-1.5t), charge 55 g R600a (50-60).</li>
 *   <li>TEST: ICT, pixel test, no-load current + hipot, wattage, pull-down - the defects show up here.</li>
 * </ul>
 * 12 V + 120 V (benches) / 240 V (the reflow oven's 12 kW of heaters needs 240).
 */
public class TileElectronics extends F10Tile {
    static final String[] PROD = {"CONTROL BOARD", "LCD MODULE", "MOTOR", "HEATING ELEMENT", "COMPRESSOR"};
    static final String[] ST = {"SMT PLACE", "REFLOW", "LCD BOND", "MOTOR WIND", "ELEMENT COIL", "COMPRESSOR ASSY", "TEST"};
    static final int SMT = 0, REFLOW = 1, BOND = 2, WIND = 3, COIL = 4, ASSY = 5, TEST = 6;
    static final int[][] ROUTE = {{SMT, REFLOW, TEST}, {SMT, REFLOW, BOND, TEST}, {WIND, TEST}, {COIL, TEST}, {WIND, ASSY, TEST}};
    static final int[] YIELD = {2, 1, 1, 2, 1};
    static final ItemFurnPart.Part[] OUT = {ItemFurnPart.Part.PCB, ItemFurnPart.Part.SCREEN, ItemFurnPart.Part.MOTOR, ItemFurnPart.Part.HEATER, ItemFurnPart.Part.COMPRESSOR};
    static final int[] CPH = {10_000, 20_000, 30_000, 40_000}, COMPS = {120, 60};
    static final int[] Z1 = {130, 150, 170}, Z2 = {160, 180, 200}, Z3 = {180, 200, 220}, Z4 = {250, 265, 280, 295}, Z5 = {150, 100, 60};
    static final double[] BELT = {0.5, 0.6, 0.7, 0.8, 1.0};
    static final int[] BONDT = {160, 180, 200, 220}, BONDP = {1, 2, 3, 4};
    static final int[] TURNS = {40, 50, 55, 60, 70}, AWG = {21, 23, 25};
    static final double[] OHM_M = {0.0412, 0.0656, 0.104};
    static final double[] WIRE = {0.5, 0.6, 0.8, 1.0}, LEN = {5, 6.5, 7.5, 9};
    static final int[] VAC = {2, 5, 10, 20}, CHARGE = {40, 55, 70, 85};
    static final String[] DEFECT = {"misplaced part", "cold joints", "tombstones / solder balls", "burnt board", "open bond lines", "shorted leads", "bond overheated", "motor overcurrent", "weak motor", "winding overheats", "hipot fail", "element wattage", "element burnt out", "moisture in system", "wrong charge", "leak"};

    // ---- saved ---------------------------------------------------------------------------------------------------------
    int prod = -1, step, grade, defect = -1;
    double t, nozzle = 100;
    boolean wait;
    String rec = "", meas = "";
    final int[] defects = new int[DEFECT.length];
    // ---- live ----------------------------------------------------------------------------------------------------------
    double[] lastProfile;
    double boardT = 25;
    final Trend tBoard = new Trend(240);

    public TileElectronics() {
        super(new Supply(Elec.Level.AC120, Elec.Level.AC240), new String[]{"Electronic parts (redstone, gold nuggets, quartz, glass panes, glowstone)", "Metal + winding stock (iron, copper, snowballs / ice = refrigerant)", "Tested parts out"},
                new int[]{18, 18, 18}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_cph", "1"}, {"s_z1", "1"}, {"s_z2", "1"}, {"s_z3", "1"}, {"s_z4", "1"}, {"s_z5", "1"}, {"s_belt", "1"}, {"s_bondt", "1"}, {"s_bondp", "1"}, {"s_turns", "2"},
                {"s_awg", "1"}, {"s_wire", "1"}, {"s_len", "2"}, {"s_vac", "2"}, {"s_charge", "1"}, {"k_vac", "1"}, {"k_align", "1"}, {"k_varnish", "1"}, {"k_auto", "1"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    static boolean redstone(ItemStack s) { return s.getItem() == Items.REDSTONE || ore(s, "dustRedstone"); }
    static boolean gold(ItemStack s) { return s.getItem() == Items.GOLD_NUGGET || ore(s, "nuggetGold"); }
    static boolean quartz(ItemStack s) { return s.getItem() == Items.QUARTZ || ore(s, "gemQuartz", "itemSilicon"); }
    static boolean pane(ItemStack s) { return s.getItem() == Item.getItemFromBlock(net.minecraft.init.Blocks.GLASS_PANE) || ore(s, "paneGlass"); }
    static boolean glow(ItemStack s) { return s.getItem() == Items.GLOWSTONE_DUST || ore(s, "dustGlowstone"); }
    static boolean iron(ItemStack s) { return s.getItem() == Items.IRON_INGOT || ore(s, "ingotIron", "ingotSteel"); }
    static boolean copper(ItemStack s) { return ore(s, "ingotCopper", "wireCopper"); }
    static boolean refrigerant(ItemStack s) { return s.getItem() == Items.SNOWBALL || s.getItem() == Item.getItemFromBlock(net.minecraft.init.Blocks.ICE) || s.getItem() == Item.getItemFromBlock(net.minecraft.init.Blocks.PACKED_ICE); }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? redstone(s) || gold(s) || quartz(s) || pane(s) || glow(s) : k == 1 && (iron(s) || copper(s) || refrigerant(s) || redstone(s)); }

    int product() { return ix("s_prod", PROD.length); }
    @Override protected String recipeSel() { return "s_prod"; }
    @Override protected String[] recipeNames() { return PROD; }
    @Override public boolean busy() { return prod >= 0; }
    int station() { return prod < 0 ? -1 : ROUTE[prod][step]; }
    boolean on240() { return mains != null && mains.ok && mains.level == Elec.Level.AC240; }

    // ---- the physics ---------------------------------------------------------------------------------------------------
    static double placeSigma(int cph) { return 0.015 + 0.0008 * (cph / 1000.0 - 10); }
    /** P(one fine-pitch part off by more than 0.1 mm) on a board of n parts at this σ (normal tail, 20 fine-pitch parts in 120) */
    static double misplace(double sigma, int n) { double z = 0.1 / sigma, tail = Math.exp(-z * z / 2) / (z * 2.5066) ; return 1 - Math.pow(1 - Math.min(1, tail), n / 6.0); }
    /** board temperature through the oven: {peak °C, time above 217 °C s, max heating ramp °C/s, max cooling °C/s} */
    static double[] profile(int[] zones, double belt) {
        double tb = 25, peak = 25, tal = 0, up = 0, down = 0, dt = 0.5, secs = 0.7 / belt * 60;
        for (int z : zones)
            for (double t = 0; t < secs; t += dt) {
                double d = (z - tb) / 45.0 * dt;
                up = Math.max(up, d / dt); down = Math.max(down, -d / dt);
                tb += d; peak = Math.max(peak, tb);
                if (tb > 217) tal += dt;
            }
        return new double[]{peak, tal, up, down};
    }
    static double noLoadAmps(int turns) { double k = 55.0 / turns; return k * k; }
    static double torque(int turns) { return 55.0 / turns; }
    static double copperLoss(int turns, int awg) { return 4 * turns * 12 * 0.12 * OHM_M[awg]; }
    /** nichrome element: {ohms, watts at 240 V, surface load W/cm²} */
    static double[] element(double dMm, double lenM) {
        double a = Math.PI * Math.pow(dMm / 2000, 2), r = 1.10e-6 * lenM / a, w = 240 * 240 / r;
        return new double[]{r, w, w / (Math.PI * dMm / 10 * lenM * 100)};
    }
    static double vacuum(double min) { return 50 + 760_000 * Math.exp(-1.5 * min); }

    int[] zones() { return new int[]{Z1[ix("s_z1", 3)], Z2[ix("s_z2", 3)], Z3[ix("s_z3", 3)], Z4[ix("s_z4", 4)], Z5[ix("s_z5", 3)]}; }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 1_500;
        if (on240()) w += 4_000;                                             // the oven idles hot when it can
        if (prod >= 0 && !wait && !estop()) w += switch (station()) { case SMT -> 3_000; case REFLOW -> 12_000; case BOND -> 1_500; case WIND -> 2_000; case COIL -> 1_000; case ASSY -> 3_000; default -> 500; };
        return w;
    }

    @Override
    protected void run(boolean on) {
        double sp = sp();
        if (on && prod >= 0 && !wait) {
            int st = station();
            if (st == REFLOW && !on240()) { wait = true; event("REFLOW OVEN LOCKED OUT - it needs 240 V, fed " + (mains.level == null ? "nothing" : mains.level.label)); alarm("v240", true, AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, "REFLOW OVEN at " + wiredName() + " needs 240 V - the benches run on 120 V but the oven does not"); }
            else {
                t -= sp;
                if (st == REFLOW && lastProfile != null) boardT = Math.min(lastProfile[0], boardT + (lastProfile[0] - boardT) * 0.3);
                if (world.getTotalWorldTime() % 60 < 20) PackSounds.play(world, pos, st == SMT ? "machine.servo" : st == WIND || st == COIL ? "machine.lathe" : st == ASSY ? "machine.pump" : "grid.relay_click", 0.4f, 1.3f);
                if (t <= 0) finishStation(st);
            }
        }
        if (!(on && prod >= 0 && station() == REFLOW)) boardT += (25 - boardT) * 0.2;
        alarm("v240", on && prod >= 0 && station() == REFLOW && !on240(), AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, "REFLOW OVEN at " + wiredName() + " needs 240 V");
        alarm("nozzle", on && nozzle < 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SMT NOZZLES WORN (" + Math.round(nozzle) + " %) at " + wiredName() + " - CLEAN NOZZLES");
        tBoard.add((float) boardT);
        panel(on);
    }

    void bad(int d) { if (defect < 0) defect = d; }

    void finishStation(int st) {
        Random r = world.rand;
        String note;
        switch (st) {
            case SMT -> {
                int cph = CPH[ix("s_cph", 4)];
                double sg = placeSigma(cph) * (1 + (100 - nozzle) / 100);
                nozzle = Math.max(0, nozzle - 0.8);
                if (ctl.get("k_vac") == 0 || r.nextDouble() < misplace(sg, COMPS[prod])) bad(0);
                note = fmt("%d parts at %d CPH, σ %.3f mm%s", COMPS[prod], cph, sg, ctl.get("k_vac") == 0 ? ", VACUUM OFF" : "");
            }
            case REFLOW -> {
                double[] pf = profile(zones(), BELT[ix("s_belt", 5)]);
                lastProfile = pf;
                if (pf[0] > 260) bad(3); else if (pf[0] < 235 || pf[1] < 45) bad(1); else if (pf[2] > 3.0 && r.nextDouble() < 0.6) bad(2);
                else if (pf[0] > 255 || pf[1] > 90) grade = 1;
                if (pf[0] < 238 || pf[0] > 252 || pf[1] < 55 || pf[1] > 85 || pf[3] > 4) grade = 1;
                note = fmt("peak %.0f °C, TAL %.0f s, ramp %.1f / -%.1f °C/s", pf[0], pf[1], pf[2], pf[3]);
            }
            case BOND -> {
                int bt = BONDT[ix("s_bondt", 4)], bp = BONDP[ix("s_bondp", 4)];
                if (ctl.get("k_align") == 0 && r.nextDouble() < 0.6) bad(5);
                else if (bt < 180 || bp < 2) bad(4); else if (bt > 200) bad(6); else if (bp > 3) grade = 1;
                note = fmt("ACF %d °C %d MPa, align %s", bt, bp, ctl.get("k_align") == 1 ? "camera" : "by eye");
            }
            case WIND -> {
                int tn = TURNS[ix("s_turns", 5)], aw = ix("s_awg", 3);
                double i0 = noLoadAmps(tn), tq = torque(tn), cu = copperLoss(tn, aw);
                if (i0 > 1.3) bad(7); else if (tq < 0.85) bad(8); else if (cu > 40) bad(9);
                else if (cu > 30 || i0 > 1.15) grade = 1;
                if (ctl.get("k_varnish") == 0 && r.nextDouble() < 0.5) bad(10);
                meas = fmt("I0 %.2f A, Cu loss %.0f W", i0, cu);
                note = fmt("12 x %d turns AWG %d: no-load %.2f A, torque %.2f pu, Cu loss %.0f W%s", tn, AWG[aw], i0, tq, cu, ctl.get("k_varnish") == 1 ? ", varnished" : ", NOT varnished");
            }
            case COIL -> {
                double[] e = element(WIRE[ix("s_wire", 4)], LEN[ix("s_len", 4)]);
                if (e[2] > 18) bad(12); else if (e[1] < 1800 || e[1] > 2200) bad(11); else if (e[1] < 1900 || e[1] > 2100) grade = 1;
                meas = fmt("%.0f W", e[1]);
                note = fmt("%.1f mm x %.0f m nichrome: %.1f Ω, %.0f W at 240 V, %.1f W/cm²", WIRE[ix("s_wire", 4)], LEN[ix("s_len", 4)], e[0], e[1], e[2]);
            }
            case ASSY -> {
                double v = vacuum(VAC[ix("s_vac", 4)]);
                int g = CHARGE[ix("s_charge", 4)];
                if (v > 1000) bad(13); else if (g < 50 || g > 60) bad(14); else if (r.nextDouble() < 0.03) bad(15); else if (v > 500) grade = 1;
                meas = fmt("%.0f µmHg %d g", v, g);
                note = fmt("brazed, evacuated %d min to %.0f µmHg, charged %d g R600a", VAC[ix("s_vac", 4)], v, g);
            }
            default -> {
                note = defect >= 0 ? "FAIL " + DEFECT[defect] : "PASS" + (meas.isEmpty() ? "" : " (" + meas + ")");
                PackSounds.play(world, pos, defect >= 0 ? "ui.beep_error" : "ui.beep_ok", 0.6f, 1f);
            }
        }
        rec += (rec.isEmpty() ? "" : "; ") + note;
        note(ST[st] + ": " + note);
        step++;
        if (step >= ROUTE[prod].length) { finish(); return; }
        int nx = ROUTE[prod][step];
        if (defect >= 0 && F10bConfig.realisticScrap && nx != TEST) { while (ROUTE[prod][step] != TEST) step++; }   // a known reject goes straight to TEST to be logged
        t = stationTime();
        wait = !auto();
    }

    double stationTime() {
        return switch (station()) {
            case SMT -> COMPS[prod] * 3600.0 / CPH[ix("s_cph", 4)] + 20;
            case REFLOW -> 5 * 0.7 / BELT[ix("s_belt", 5)] * 60;
            case BOND -> 25;
            case WIND -> TURNS[ix("s_turns", 5)] * 12 / 6.0;
            case COIL -> 30;
            case ASSY -> 60 + VAC[ix("s_vac", 4)] * 60;
            default -> 20;
        };
    }

    void finish() {
        boolean scrap = defect >= 0 && F10bConfig.realisticScrap;
        int p = prod;
        ItemStack out = scrap ? ItemStack.EMPTY : ItemFurnPart.make(OUT[p], defect >= 0 || grade > 0 ? "B" : "A");
        if (!scrap) out.setCount(YIELD[p]);
        if (!scrap && !give(out)) { wait = true; step = ROUTE[p].length - 1; t = 1; note("OUTPUT FULL - held at TEST"); return; }
        if (scrap) { defects[defect]++; reject(PROD[p] + " FAIL: " + DEFECT[defect] + " (" + rec + ")"); }
        else jobDone(PROD[p], YIELD[p] + " x " + OUT[p].label + " grade " + (defect >= 0 || grade > 0 ? "B" : "A") + " - " + rec);
        prod = -1; step = 0; defect = -1; grade = 0; rec = ""; meas = ""; wait = false;
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    @Override
    protected String start(EntityPlayer p) {
        if (!live()) return "§cNo power";
        if (prod >= 0) {
            if (!wait) return "§eRunning " + PROD[prod] + " at " + ST[station()];
            if (station() == REFLOW && !on240()) return "§cThe reflow oven needs 240 V";
            AlarmManager.get(world).clear(akey("v240"));
            if (t <= 0) t = stationTime();
            wait = false;
            return "§a" + ST[station()] + " running";
        }
        if (outFree() == 0) return "§cOutput full";
        int pr = product();
        String miss = kit(pr, true);
        if (miss != null) return "§c" + PROD[pr] + " needs " + miss;
        kit(pr, false);
        prod = pr; step = 0; grade = 0; defect = -1; rec = ""; meas = "";
        t = stationTime(); wait = false;
        note("START " + PROD[pr] + " (" + who(p) + ")");
        PackSounds.play(world, pos, "grid.relay_clunk", 0.5f, 1.2f);
        return "§a" + PROD[pr] + " started at " + ST[station()];
    }

    /** check (dry) or take a job's materials; returns what is missing (null = all there) */
    String kit(int pr, boolean dry) {
        Predicate<ItemStack> wind = s -> copper(s) || redstone(s);
        Object[][] need = switch (pr) {
            case 0 -> new Object[][]{{0, (Predicate<ItemStack>) TileElectronics::redstone, 2, "2 redstone"}, {0, (Predicate<ItemStack>) TileElectronics::gold, 1, "a gold nugget"}, {0, (Predicate<ItemStack>) TileElectronics::quartz, 1, "a quartz (ICs)"}};
            case 1 -> new Object[][]{{0, (Predicate<ItemStack>) TileElectronics::pane, 1, "a glass pane"}, {0, (Predicate<ItemStack>) TileElectronics::glow, 1, "glowstone dust (backlight)"}, {0, (Predicate<ItemStack>) TileElectronics::redstone, 1, "a redstone (driver)"}};
            case 2 -> new Object[][]{{1, (Predicate<ItemStack>) TileElectronics::iron, 2, "2 iron ingots (laminations)"}, {1, wind, 2, "2 copper / redstone (winding)"}};
            case 3 -> new Object[][]{{1, (Predicate<ItemStack>) TileElectronics::iron, 1, "an iron ingot (sheath)"}, {1, (Predicate<ItemStack>) TileElectronics::redstone, 1, "a redstone (resistance wire)"}};
            default -> new Object[][]{{1, (Predicate<ItemStack>) TileElectronics::iron, 3, "3 iron ingots (shell + crank)"}, {1, wind, 1, "a copper / redstone (motor)"}, {1, (Predicate<ItemStack>) TileElectronics::refrigerant, 2, "2 snowballs / ice (R600a)"}};
        };
        for (Object[] n : need) {
            @SuppressWarnings("unchecked") Predicate<ItemStack> f = (Predicate<ItemStack>) n[1];
            if (dry && count((Integer) n[0], f) < (Integer) n[2]) return (String) n[3] + " in the " + ((Integer) n[0] == 0 ? "parts" : "stock") + " bin";
            if (!dry) take((Integer) n[0], f, (Integer) n[2]);
        }
        return null;
    }

    @Override protected String stop(EntityPlayer p) { if (prod < 0) return "§7Idle"; wait = true; return "§eHeld at " + ST[station()]; }
    @Override protected void onEstop() { if (prod >= 0) wait = true; }

    @Override
    protected String act(String id, EntityPlayer p) {
        switch (id) {
            case "next": if (prod < 0) return "§7No job"; return wait ? start(p) : "§7Running";
            case "nozzle": nozzle = 100; note("SMT NOZZLES cleaned"); return "§aPick-and-place nozzles cleaned";
            case "profile": { double[] pf = profile(zones(), BELT[ix("s_belt", 5)]); lastProfile = pf; return fmt("§bProfile: peak %.0f °C, TAL %.0f s, ramp %.1f °C/s, cool %.1f °C/s", pf[0], pf[1], pf[2], pf[3]); }
            case "scrapjob": if (prod < 0) return "§7No job"; reject(PROD[prod] + " pulled by " + who(p)); prod = -1; step = 0; defect = -1; wait = false; return "§7Job scrapped";
            default: return null;
        }
    }

    // ---- panel + screen --------------------------------------------------------------------------------------------------
    void panel(boolean on) {
        int st = station();
        for (int i = 0; i < ST.length; i++) put("st" + i, on && st == i ? (wait ? 3 : 1) : 0);
        double[] pf = profile(zones(), BELT[ix("s_belt", 5)]);
        put("runl", on && prod >= 0 && !wait); put("waitl", on && prod >= 0 && wait); put("l240", on && on240()); put("l120", on && mains.ok && mains.level == Elec.Level.AC120);
        put("vacl", on && ctl.get("k_vac") == 1); put("alignl", on && ctl.get("k_align") == 1); put("varnl", on && ctl.get("k_varnish") == 1); put("rejl", on && defect >= 0);
        put("profok", on && pf[0] >= 238 && pf[0] <= 252 && pf[1] >= 55 && pf[1] <= 85 && pf[2] <= 3); put("passl", on && prod >= 0 && st == TEST && defect < 0); put("faill", on && prod >= 0 && st == TEST && defect >= 0);
        for (int i = 0; i < 5; i++) put("zl" + i, on && on240() ? 1 : 0);
        put("g_peak", (int) Math.round(Math.max(0, Math.min(100, (pf[0] - 200) / 80 * 100)))); put("g_tal", (int) Math.round(Math.min(100, pf[1] / 120 * 100))); put("g_board", (int) Math.round(Math.min(100, boardT / 3)));
        put("g_nozzle", (int) Math.round(nozzle)); put("g_job", prod < 0 ? 0 : (int) Math.round(100.0 * step / ROUTE[prod].length));
        double[] el = element(WIRE[ix("s_wire", 4)], LEN[ix("s_len", 4)]);
        put("g_watt", (int) Math.round(Math.min(100, el[1] / 30)));
        text("d_job", prod < 0 ? "IDLE " + cut(PROD[product()], 14) : cut(PROD[prod] + " " + ST[st] + (wait ? " HOLD" : ""), 22));
        text("d_prof", fmt("PK %.0f TAL %.0f", pf[0], pf[1]));
        text("d_zone", fmt("%d %d %d %d %d", zones()[0], zones()[1], zones()[2], zones()[3], zones()[4]));
        text("d_wind", fmt("%dT AWG%d %.2fA", TURNS[ix("s_turns", 5)], AWG[ix("s_awg", 3)], noLoadAmps(TURNS[ix("s_turns", 5)])));
        text("d_coil", fmt("%.0fW %.1fWCM2", el[1], el[2]));
        text("d_comp", fmt("%.0fUM %dG", vacuum(VAC[ix("s_vac", 4)]), CHARGE[ix("s_charge", 4)]));
        text("d_supply", mains.ok && mains.level != null ? mains.level.label.toUpperCase(Locale.ROOT) + (on240() ? " OVEN OK" : " NO OVEN") : "NO SUPPLY");
        text("d_made", fmt("GOOD %d FAIL %d", made, scrapped));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Appliance Electronics Line " + tag(), (prod >= 0 ? (wait ? "§eHOLD " : "§aRUN ") + PROD[prod] + " · " + ST[station()] : "§7idle · " + PROD[product()]) + " §f· " + (on240() ? "240 V" : mains.ok ? "§e120 V (no reflow)" : "§cno supply") + fmt(" §f· good %d fail %d", made, scrapped), page,
                "MIMIC", "SMT + REFLOW", "WIND + COIL", "LCD + COMPRESSOR", "TEST", "BUS", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                double[] pf = profile(zones(), BELT[ix("s_belt", 5)]);
                s.pen("BOARD °C", 0xFF8030, 0, 300, 217, tBoard.get()).span("last 4 min");
                s.line(fmt("§7SMT §f%d CPH §7· σ §f%.3f mm §7· nozzles §f%.0f %% §7· vacuum %s §7· P(misplace) on a control board §f%.1f %%", CPH[ix("s_cph", 4)], placeSigma(CPH[ix("s_cph", 4)]), nozzle, ctl.get("k_vac") == 1 ? "§aON" : "§cOFF", 100 * misplace(placeSigma(CPH[ix("s_cph", 4)]), 120)));
                s.line(fmt("§7Reflow zones §f%d / %d / %d / %d / %d °C §7belt §f%.1f m/min §7-> peak §f%.0f °C §7(238-252) TAL §f%.0f s §7(55-85) ramp §f%.1f §7(≤3) cool §f%.1f §7(≤4)", zones()[0], zones()[1], zones()[2], zones()[3], zones()[4], BELT[ix("s_belt", 5)], pf[0], pf[1], pf[2], pf[3]));
                if (!on240()) s.line("§cThe reflow oven is locked out: it needs a 240 V supply");
                s.bar("PEAK", pf[0] - 200, 80, pf[0] > 255 || pf[0] < 235 ? R : pf[0] > 252 || pf[0] < 238 ? A : G, fmt("%.0f °C", pf[0])).bar("TAL", pf[1], 120, pf[1] < 45 || pf[1] > 90 ? R : pf[1] < 55 || pf[1] > 85 ? A : G, fmt("%.0f s", pf[1]));
                s.button("s_cph", CPH[ix("s_cph", 4)] / 1000 + "K CPH", Pg.BLUE).button("k_vac", "VACUUM", ctl.get("k_vac") == 1 ? Pg.GREEN : Pg.GREY).button("nozzle", "CLEAN NOZZLES", Pg.AMBER)
                        .button("s_z1", "Z1 " + zones()[0], Pg.PURPLE).button("s_z2", "Z2 " + zones()[1], Pg.PURPLE).button("s_z3", "Z3 " + zones()[2], Pg.PURPLE).button("s_z4", "Z4 " + zones()[3], Pg.RED).button("s_z5", "COOL " + zones()[4], Pg.BLUE)
                        .button("s_belt", BELT[ix("s_belt", 5)] + " M/MIN", Pg.BLUE).button("profile", "RUN PROFILER", Pg.GREY);
            }
            case 2 -> {
                int tn = TURNS[ix("s_turns", 5)], aw = ix("s_awg", 3);
                double[] el = element(WIRE[ix("s_wire", 4)], LEN[ix("s_len", 4)]);
                s.line(fmt("§7Motor: 12 x §f%d §7turns AWG §f%d §7-> no-load §f%.2f A §7(≤1.30) · torque §f%.2f §7(≥0.85) · Cu loss §f%.0f W §7(≤40) · varnish %s", tn, AWG[aw], noLoadAmps(tn), torque(tn), copperLoss(tn, aw), ctl.get("k_varnish") == 1 ? "§aON" : "§cOFF"));
                s.line(fmt("§7Element: §f%.1f mm §7x §f%.0f m §7nichrome -> §f%.1f Ω %.0f W §7at 240 V (1800-2200) · surface §f%.1f W/cm² §7(≤18)", WIRE[ix("s_wire", 4)], LEN[ix("s_len", 4)], el[0], el[1], el[2]));
                s.bar("ELEMENT W", el[1], 3000, el[1] < 1800 || el[1] > 2200 ? R : el[1] < 1900 || el[1] > 2100 ? A : G, fmt("%.0f W", el[1]));
                s.button("s_turns", tn + " TURNS", Pg.PURPLE).button("s_awg", "AWG " + AWG[aw], Pg.PURPLE).button("k_varnish", "VARNISH", ctl.get("k_varnish") == 1 ? Pg.GREEN : Pg.GREY).button("s_wire", WIRE[ix("s_wire", 4)] + " MM", Pg.BLUE).button("s_len", LEN[ix("s_len", 4)] + " M", Pg.BLUE);
            }
            case 3 -> {
                s.line(fmt("§7LCD bond: ACF §f%d °C %d MPa §7(180-200 °C, 2-3 MPa) · align camera %s", BONDT[ix("s_bondt", 4)], BONDP[ix("s_bondp", 4)], ctl.get("k_align") == 1 ? "§aON" : "§cOFF"));
                s.line(fmt("§7Compressor: evacuate §f%d min §7-> §f%.0f µmHg §7(<500) · charge §f%d g §7R600a (50-60)", VAC[ix("s_vac", 4)], vacuum(VAC[ix("s_vac", 4)]), CHARGE[ix("s_charge", 4)]));
                s.button("s_bondt", BONDT[ix("s_bondt", 4)] + " °C", Pg.PURPLE).button("s_bondp", BONDP[ix("s_bondp", 4)] + " MPA", Pg.PURPLE).button("k_align", "ALIGN CAM", ctl.get("k_align") == 1 ? Pg.GREEN : Pg.GREY)
                        .button("s_vac", VAC[ix("s_vac", 4)] + " MIN VAC", Pg.BLUE).button("s_charge", CHARGE[ix("s_charge", 4)] + " G", Pg.BLUE);
            }
            case 4 -> {
                qcLines(s);
                StringBuilder b = new StringBuilder("§7Failures: ");
                for (int i = 0; i < DEFECT.length; i++) if (defects[i] > 0) b.append("§f").append(DEFECT[i]).append(" §c").append(defects[i]).append("  ");
                s.line(b.toString());
                s.button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> busPage(s);
            case 6 -> logLines(s);
            default -> {
                int st = station();
                String[] lab = {"SMT", "REFLOW", "BOND", "WIND", "COIL", "ASSY", "TEST"};
                double[][] xy = {{14, 4}, {32, 4}, {56, 4}, {14, 26}, {32, 26}, {50, 26}, {72, 15}};
                for (int i = 0; i < ST.length; i++)
                    s.box(xy[i][0], xy[i][1], i == REFLOW ? 20 : 14, 11, st == i ? (wait ? 0xC08010 : 0x30A050) : i == REFLOW && !on240() ? 0x602020 : 0x404850, lab[i], i == REFLOW ? "profile" : i == SMT ? "nozzle" : "");
                s.box(1, 4, 10, 11, 0x3A5A40, "PARTS/" + count(0, x -> true), "z0").box(1, 26, 10, 11, 0x5A6070, "STOCK/" + count(1, x -> true), "z1").box(88, 15, 11, 11, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "z2");
                s.pipe(11, 9, 14, 9, 0x909090, st == SMT).pipe(28, 9, 32, 9, 0x909090, st == REFLOW).pipe(52, 9, 56, 9, 0x909090, st == BOND).pipe(70, 9, 72, 18, 0x909090, false).pipe(52, 12, 72, 18, 0x909090, false)
                        .pipe(11, 31, 14, 31, 0x909090, st == WIND).pipe(28, 31, 32, 31, 0x909090, false).pipe(46, 31, 50, 31, 0x909090, st == ASSY).pipe(64, 31, 72, 22, 0x909090, false).pipe(86, 20, 88, 20, 0x909090, st == TEST);
                s.bar("JOB", prod < 0 ? 0 : step, prod < 0 ? 1 : ROUTE[prod].length, prod < 0 ? 0x505860 : wait ? A : G, prod < 0 ? "idle - " + PROD[product()] : PROD[prod] + " " + (step + 1) + "/" + ROUTE[prod].length + " " + ST[st]);
                s.button("s_prod", PROD[product()], Pg.PURPLE).button("start", "START", Pg.GREEN).button("next", "NEXT STEP", Pg.BLUE).button("stop", "HOLD", Pg.AMBER).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("scrapjob", "SCRAP", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Electronics Line " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return (prod < 0 ? "idle (" + PROD[product()] + ")" : PROD[prod] + " at " + ST[station()] + (wait ? " HOLD" : "")) + " · " + (on240() ? "240 V" : "120 V - no reflow") + " · good " + made;
    }

    @Override
    protected void put10(NBTTagCompound t) {
        t.setInteger("prod", prod); t.setInteger("step", step); t.setInteger("grade", grade); t.setInteger("defect", defect);
        t.setDouble("t", this.t); t.setDouble("nozzle", nozzle); t.setBoolean("wait", wait); t.setString("rec", rec); t.setString("meas", meas); t.setIntArray("defects", defects);
    }

    @Override
    protected void get10(NBTTagCompound t) {
        if (!t.hasKey("prod")) return;
        prod = t.getInteger("prod"); step = t.getInteger("step"); grade = t.getInteger("grade"); defect = t.getInteger("defect");
        this.t = t.getDouble("t"); nozzle = t.getDouble("nozzle"); wait = t.getBoolean("wait"); rec = t.getString("rec"); meas = t.getString("meas");
        int[] a = t.getIntArray("defects"); System.arraycopy(a, 0, defects, 0, Math.min(a.length, defects.length));
        if (prod >= ROUTE.length || prod >= 0 && step >= ROUTE[prod].length) { prod = -1; step = 0; }
    }

    // ---- self-test ----------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double[] pf = profile(new int[]{Z1[1], Z2[1], Z3[1], Z4[1], Z5[1]}, BELT[1]);
        if (pf[0] < 238 || pf[0] > 252 || pf[1] < 55 || pf[1] > 85 || pf[2] > 3) bad.add(fmt("default reflow profile peak %.0f TAL %.0f ramp %.1f", pf[0], pf[1], pf[2]));
        double[] cold = profile(new int[]{150, 180, 200, 250, 100}, 1.0);
        if (cold[0] >= 235 && cold[1] >= 45) bad.add("a fast belt at 250 °C should give cold joints");
        double[] hot = profile(new int[]{150, 180, 200, 295, 100}, 0.5);
        if (hot[0] <= 260) bad.add("295 °C at 0.5 m/min should burn the board");
        if (profile(new int[]{170, 180, 200, 265, 100}, 0.6)[2] <= 3) bad.add("a 170 °C first zone should ramp over 3 °C/s");
        if (misplace(placeSigma(10_000), 120) > 0.02 || misplace(placeSigma(40_000), 120) < 0.05) bad.add(fmt("SMT misplace odds %.3f / %.3f", misplace(placeSigma(10_000), 120), misplace(placeSigma(40_000), 120)));
        if (noLoadAmps(55) > 1.15 || copperLoss(55, 1) > 30 || noLoadAmps(50) > 1.3 || noLoadAmps(40) <= 1.3 || torque(70) >= 0.85 || copperLoss(50, 1) > 30 || copperLoss(70, 2) <= 40) bad.add("motor winding limits");
        double[] e = element(0.6, 7.5);
        if (e[1] < 1900 || e[1] > 2100 || e[2] > 18) bad.add(fmt("default element %.0f W %.1f W/cm²", e[1], e[2]));
        if (element(0.5, 4)[2] <= 18) bad.add("short thin element should burn out");
        if (vacuum(10) > 500 || vacuum(2) < 1000) bad.add("vacuum curve");
        if (ROUTE.length != PROD.length || YIELD.length != PROD.length || OUT.length != PROD.length) bad.add("route tables");
        return bad;
    }
}
