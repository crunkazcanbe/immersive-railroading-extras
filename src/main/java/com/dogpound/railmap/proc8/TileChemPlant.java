package com.dogpound.railmap.proc8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.fluid.ModFluids;
import com.dogpound.railmap.grid.Elec;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Chemical Reactor + Distillation Column (batch 8 C #11): a jacketed, agitated continuous reactor feeding a 12-tray
 * column with reboiler and reflux.
 * <ul>
 *   <li>RECIPES (the selector only turns with the reactor empty - DRAIN it):
 *     BIODIESEL - plant oil + catalyst at ~60 C -> biodiesel (diesel) over the top, glycerol out of the bottom;
 *     CRACKING - creosote / crude oil over zeolite (quartz) at ~450 C, endothermic -> naphtha over the top, gas oil
 *     (diesel) out of the bottom, hydrogen off-gas;
 *     POLYMER - naphtha / ethylene + catalyst at ~80 C, strongly exothermic -> Plastic Pellets out of the pelletiser,
 *     unreacted monomer stripped off the top;</li>
 *   <li>REACTOR: feed pump, agitator (heat transfer + mixing), jacket COOL / OFF / STEAM by hand or the TIC in AUTO.
 *   Rate follows temperature (Arrhenius); an exothermic batch without cooling or agitation runs away - over 12 bar the
 *   relief valve lifts to the flare;</li>
 *   <li>COLUMN: reboiler duty x reflux ratio -> vapour, distillate, the tray temperature profile and the top purity
 *   (more reflux = purer and slower); too much vapour floods it, too little weeps. Off-spec distillate can be FLARED.</li>
 * </ul>
 * 12 V + 480 V 3φ (feed pump, agitator, reboiler heaters).
 */
public class TileChemPlant extends Plant8 {
    static final int[] FP = {0, 25, 50, 75, 100}, RT = {60, 80, 150, 300, 450}, REB = {0, 25, 50, 75, 100}, RR = {1, 2, 3, 5, 8};
    static final double[] AGI = {0.2, 0.6, 1.0, 1.1}, AGI_DEG = {0, 40, 90, 150};
    static final String[] RCP = {"BIODIESEL", "CRACKING", "POLYMER"};
    static final double[] TOPT = {60, 450, 80}, EXO = {0.2, -0.4, 1.0}, TBOIL = {65, 380, 70}, LIGHT_B = {250, 120, 120}, HEAVY_B = {290, 300, 300};
    static final int TRAYS = 12, FEED_TRAY = 6;
    /** adiabatic temperature rise (C) of a full conversion at EXO 1 */
    static final double HEAT = 250;

    double rT = 25, rP = 1, react, prod, conv, catAcc, pelAcc, lc, hc, top = 25, bot = 25, purity = 1, flood, xD = 1, dRate, bRate, flared;
    double[] trayT = new double[TRAYS];
    double madeAcc;
    boolean relief, noCat;

    public TileChemPlant() {
        super(260, new String[]{"CATALYST", "PELLET BAGGING"}, new int[]{9, 27}, new int[]{16000, 16000, 16000, 8000}, Elec.Level.AC480);
        java.util.Arrays.fill(trayT, 25);
    }

    int rcp() { return Math.floorMod(ctl.get("s_rcp"), 3); }

    @Override protected String label() { return "CHEMICAL REACTOR"; }
    @Override protected int productStore() { return 1; }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 && catalyst(s); }
    static boolean catalyst(ItemStack s) { return is(s, Items.QUARTZ) || ore(s, "gemQuartz", "dustQuartz", "dustNetherQuartz", "catalyst", "itemCatalyst"); }

    @Override
    protected boolean fluidOk(FluidStack f) {
        switch (rcp()) {
            case 0: return fluidNamed(f, "plant_oil", "seed_oil", "vegetable_oil", "plantoil");
            case 1: return fluidNamed(f, "creosote", "oil", "crude_oil", "crude");
            default: return fluidNamed(f, "naphtha", "ethylene", "ethene");
        }
    }

    Fluid light() { return rcp() == 0 ? ModFluids.prefer(ModFluids.DIESEL, "biodiesel", "diesel") : Proc8Registry.NAPHTHA; }
    Fluid heavy() { return rcp() == 0 ? Proc8Registry.GLYCEROL : rcp() == 1 ? ModFluids.prefer(ModFluids.DIESEL, "diesel") : null; }

    /** per-second conversion constant at temperature t (1/s) */
    static double k(int r, double t) { return clamp(0.01 * Math.exp((t - TOPT[r]) / 25.0), 0, 0.25); }
    /** reactor pressure (bar abs) */
    static double pressure(int r, double t) { return 1 + clamp((t - TBOIL[r]) / 12.0, 0, 50); }
    /** top purity from reflux ratio and vapour (flood index > 1 floods, vapour < 8 mB/s weeps) */
    static double purity(int rr, double vapour, double floodIx) {
        double eff = Math.min(1, rr / 2.5) * (floodIx > 1 ? 0.4 : 1) * (vapour < 8 ? 0.5 : 1);
        return 1 - Math.exp(-0.35 * TRAYS * eff);
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("s_rcp") && react + prod > 1) return "§cDrain the reactor before changing the recipe (" + f0(react + prod) + " mB in it)";
        if (id.equals("s_rcp") && tanks[0].getFluidAmount() > 0) return "§cThe feed tank still holds " + tanks[0].getFluid().getLocalizedName() + " - empty it before changing the recipe";
        return null;
    }

    @Override
    protected void process(boolean on) {
        boolean lv = live();
        int r = rcp();
        double mult = Proc8Config.speed * share;
        // feed pump
        double fp = on ? sv("s_fp", FP) / 100.0 : 0;
        if (fp > 0 && react + prod < 4000) {
            FluidStack got = tanks[0].drain((int) Math.ceil(40 * fp * mult), true);
            if (got != null) react += got.amount;
        }
        double level = (react + prod) / 4000.0;
        // agitator + jacket
        int ag = lv ? Math.floorMod(ctl.get("s_agi"), 4) : 0;
        double mix = AGI[ag];
        double duty;
        if (key("k_tic")) duty = lv ? clamp((sv("s_rt", RT) - rT) / 20.0, -1, 1) : 0;
        else duty = lv ? new double[]{-1, 0, 1}[Math.floorMod(ctl.get("s_jkt"), 3)] : 0;
        double jacket = duty * (duty > 0 ? 6 : 8) * (0.3 + 0.7 * mix) * share;
        // reaction
        noCat = count(0, TileChemPlant::catalyst) == 0;
        double cat = noCat ? new double[]{0.05, 0.3, 0}[r] : 1;
        double rate = react > 0 ? Math.min(react, react * k(r, rT) * mix * cat * Proc8Config.speed) : 0;
        react -= rate; prod += rate;
        if (rate > 0 && !noCat) { catAcc += rate / new double[]{4000, 2000, 1000}[r]; while (catAcc >= 1) { catAcc -= 1; take(0, TileChemPlant::catalyst, 1); } }
        double mass = Math.max(200, react + prod);
        rT += EXO[r] * rate * HEAT / mass * (ag == 0 ? 1.6 : 1) + jacket - (rT - 25) * 0.004;
        rT = Math.max(15, rT);
        rP = pressure(r, rT);
        conv = react + prod > 0 ? prod / (react + prod) : 0;
        if (rP > 12 && !relief) {
            relief = true;
            if (Proc8Config.reliefDumpsBatch) { flared += react + prod; react = 0; prod = 0; rT = Math.min(rT, TBOIL[r]); }
            tripOut(String.format(Locale.ROOT, "RELIEF VALVE LIFTED at %.1f bar - reactor %s to the flare (cooling / agitator!)", rP, Proc8Config.reliefDumpsBatch ? "dumped" : "vented"));
        }
        if (rP < 6) relief = false;
        // polymer: pellets drop out of the reactor
        if (r == 2) {
            pelAcc += prod; prod = 0;
            while (pelAcc >= 250) {
                if (!give(1, ItemProc8.make(ItemProc8.P.PELLETS, 1))) { tripOut("PELLET BAGGING FULL - empty it / DISCHARGE AUTO"); break; }
                pelAcc -= 250; made++;
            }
        }
        // overflow to the column (CSTR at steady state: what comes in goes out once it's half full)
        double out = level > 0.5 ? Math.min(react + prod, 40 * fp * mult + (level - 0.5) * 40) : 0;
        if (out > 0) {
            double fr = out / (react + prod);
            double outR = react * fr, outP = prod * fr;
            react -= outR; prod -= outP;
            if (r == 0) { lc += outP * 0.9; hc += outP * 0.1 + outR; }
            else if (r == 1) { lc += outP * 0.45; hc += outP * 0.40 + outR; gas(outP * 0.15); }
            else lc += outR + outP;                                                          // unreacted monomer to the stripper
        }
        // column
        double reb = lv ? sv("s_reb", REB) / 100.0 * share : 0;
        int rr = sv("s_rr", RR);
        double v = 40 * reb;
        flood = v * (rr / (rr + 1.0)) / 28.0;
        xD = v > 0 ? purity(rr, v, flood) : 0;
        double d = v / (rr + 1);
        double dl = Math.min(lc, d * xD), dh = Math.min(hc, d * (1 - xD));
        lc -= dl; hc -= dh;
        double bl = Math.max(0, lc - 500), bh = hc;
        lc -= bl; hc = 0;
        dRate = dl + dh; bRate = bl + bh;
        purity = dRate > 0 ? dl / dRate : purity;
        boolean offSpec = dRate > 0 && purity < 0.95;
        if (dRate > 0) {
            if (offSpec && Math.floorMod(ctl.get("s_rte"), 2) == 1) { flared += dRate; scrap++; }
            else { int took = tanks[1].fill(new FluidStack(light(), (int) Math.round(dRate)), true); flared += dRate - took; madeAcc += took; }
        }
        if (bRate > 0) {
            Fluid h = heavy();
            if (h == null) flared += bRate;
            else { int took = tanks[2].fill(new FluidStack(h, (int) Math.round(bRate)), true); flared += bRate - took; madeAcc += took; }
        }
        while (madeAcc >= 1000) { madeAcc -= 1000; made++; }
        // tray temperature profile
        double tTop = v > 0 ? LIGHT_B[r] + (1 - xD) * 40 : 25, tBot = v > 0 ? HEAVY_B[r] * (0.7 + 0.3 * reb) : 25;
        double spread = 1.5 / Math.max(0.2, Math.min(1, rr / 2.5));
        for (int i = 0; i < TRAYS; i++) {
            double s = 1 / (1 + Math.exp(-(i - FEED_TRAY) / spread));                       // tray 0 = top
            trayT[i] = lag(trayT[i], tTop + (tBot - tTop) * s, 20);
        }
        top = trayT[0]; bot = trayT[TRAYS - 1];
        load = clamp(0.15 * fp + 0.25 * (ag / 3.0) + 0.5 * reb + (duty > 0 ? 0.1 * duty : 0), 0, 1);
        spin("ag", AGI_DEG[ag]);
        tA.add((float) rT); tB.add((float) rP); tC.add((float) (purity * 100)); tD.add((float) (conv * 100));
        boolean hot = rT > sv("s_rt", RT) + 40 && react + prod > 0;
        alarm("hot", lv && hot, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "REACTOR HIGH TEMP %.0f C at %s - cool the jacket, agitator on", rT, tag()));
        alarm("pres", lv && rP > 9, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "REACTOR PRESSURE %.1f bar at %s (relief at 12)", rP, tag()));
        alarm("flood", lv && flood > 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "COLUMN FLOODING at " + tag() + " - less reboiler duty or reflux");
        alarm("spec", lv && offSpec, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "DISTILLATE OFF-SPEC %.1f %% at %s - more reflux", purity * 100, tag()));
        alarm("cat", lv && on && noCat && r != 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "REACTOR NO CATALYST at " + tag() + " (quartz in the CATALYST store)");
        put("agl", lv && ag > 0); put("fpl", lv && fp > 0); put("jcl", lv && duty < 0); put("jsl", lv && duty > 0); put("htl", lv && hot); put("prl", lv && rP > 9); put("rvl", lv && relief);
        put("catl", lv && noCat); put("fldl", lv && flood > 1); put("wpl", lv && v > 0 && v < 8); put("ospl", lv && offSpec); put("flrl", lv && (offSpec && Math.floorMod(ctl.get("s_rte"), 2) == 1 || relief)); put("ticl", lv && key("k_tic"));
        put("g_rt", (int) rT); put("g_rp", (int) Math.round(rP)); put("g_lv", (int) (level * 100)); put("g_x", (int) (conv * 100)); put("g_top", (int) top); put("g_bot", (int) bot);
        put("g_dp", (int) Math.min(150, flood * 100)); put("g_pur", (int) (purity * 100));
        for (int i = 0; i < 6; i++) put("ti" + i, (int) trayT[i * 2]);
        text("rt", f0(rT) + "/" + sv("s_rt", RT) + " C");
        text("rp", String.format(Locale.ROOT, "%.1f BAR", rP));
        text("x", String.format(Locale.ROOT, "CONV %.0f %%", conv * 100));
        text("pur", String.format(Locale.ROOT, "TOP %.1f %%", purity * 100));
        text("rcp", RCP[r]);
        text("dst", String.format(Locale.ROOT, "D %.0f B %.0f", dRate, bRate));
    }

    void gas(double mb) {
        int took = tanks[3].fill(new FluidStack(ModFluids.prefer(ModFluids.HYDROGEN, "hydrogen"), (int) Math.round(mb)), true);
        flared += mb - took;
    }

    @Override
    protected String act(String id, EntityPlayer p) {
        if (!id.equals("drain")) return null;
        if (run) return "§cStop the plant before draining the reactor";
        double was = react + prod;
        flared += was; react = 0; prod = 0; pelAcc = 0; lc = 0; hc = 0;
        event(String.format(Locale.ROOT, "reactor drained to the flare: %.0f mB (%s)", was, who(p)));
        return "§aReactor + column drained - the recipe may be changed";
    }

    @Override protected String resetBlock() { return rP > 6 ? String.format(Locale.ROOT, "Reactor still %.1f bar - cool it down first", rP) : null; }

    @Override protected String headline() { return String.format(Locale.ROOT, "%s · reactor %.0f C %.1f bar · conv %.0f %% · top %.1f %%", RCP[rcp()], rT, rP, conv * 100, purity * 100); }
    @Override protected String[] tabs() { return new String[]{"MIMIC", "TREND", "COLUMN"}; }

    @Override
    protected void page(Pg s, int page) {
        switch (page) {
            case 1 -> {
                s.pen("REACTOR C", 0xFF6040, 0, 600, sv("s_rt", RT), tA.get()).pen("BAR", 0xFF60FF, 0, 16, 12, tB.get()).pen("PURITY %", 0x60FF60, 50, 100, 95, tC.get()).pen("CONV %", 0x60C0FF, 0, 100, Double.NaN, tD.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Reactor §f%.0f mB §7(%.0f unreacted) · flared so far §c%.0f mB §7· catalyst §f%d", react + prod, react, flared, count(0, TileChemPlant::catalyst)));
            }
            case 2 -> {
                for (int i = 0; i < TRAYS; i++)
                    s.bar("TRAY " + (i + 1) + (i == FEED_TRAY ? " FEED" : i == 0 ? " TOP" : i == TRAYS - 1 ? " BTM" : ""), trayT[i], 500, i == FEED_TRAY ? Pg.AMBER : Pg.CYAN, f0(trayT[i]) + " C");
                s.line(String.format(Locale.ROOT, "§7Vapour §f%.0f mB/s §7· reflux §f%d:1 §7· distillate §f%.0f §7· bottoms §f%.0f mB/s §7· flood §f%.0f %%", 40 * sv("s_reb", REB) / 100.0, sv("s_rr", RR), dRate, bRate, flood * 100));
                s.button("s_reb", "REBOILER", Pg.RED).button("s_rr", "REFLUX", Pg.BLUE).button("s_rte", "OFF-SPEC ROUTE", Pg.AMBER);
            }
            default -> {
                s.box(1, 18, 12, 14, Pg.GREY, "FEED " + tanks[0].getFluidAmount(), "s_fp");
                s.pipe(13, 25, 18, 25, Pg.AMBER, sv("s_fp", FP) > 0 && run);
                s.box(18, 10, 20, 28, rP > 9 ? Pg.RED : rT > sv("s_rt", RT) + 40 ? Pg.AMBER : Pg.BLUE, "R-101 " + f0(rT) + "C", "s_agi");
                s.box(14, 40, 28, 8, key("k_tic") ? Pg.GREEN : Pg.GREY, "JACKET TIC " + (key("k_tic") ? "AUTO" : "MAN"), "k_tic");
                s.box(20, 2, 16, 6, Pg.GREY, "CAT " + count(0, TileChemPlant::catalyst), "z_0");
                s.pipe(38, 30, 50, 30, Pg.AMBER, run);
                s.box(50, 2, 14, 46, flood > 1 ? Pg.RED : Pg.CYAN, "C-201", "s_reb");
                s.pipe(64, 6, 74, 6, Pg.GREEN, dRate > 0);
                s.box(74, 1, 24, 10, purity < 0.95 ? Pg.AMBER : Pg.GREEN, "DIST " + tanks[1].getFluidAmount(), "s_rr");
                s.pipe(64, 44, 74, 44, Pg.AMBER, bRate > 0);
                s.box(74, 39, 24, 10, Pg.AMBER, "BTMS " + tanks[2].getFluidAmount(), "");
                s.box(74, 14, 24, 10, Pg.GREY, "H2 " + tanks[3].getFluidAmount(), "");
                s.box(74, 26, 24, 10, rcp() == 2 ? Pg.GREEN : Pg.GREY, "PELLETS " + count(1, x -> ItemProc8.is(x, ItemProc8.P.PELLETS)), "z_1");
                s.bar("REACTOR", rT, 600, Pg.RED, f0(rT) + " C · " + String.format(Locale.ROOT, "%.1f bar", rP));
                s.bar("CONVERSION", conv * 100, 100, Pg.GREEN, f0(conv * 100) + " %");
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("reset", "RESET", Pg.BLUE).button("ack", "ACK", Pg.AMBER).button("drain", "DRAIN", Pg.GREY)
                        .button("s_rcp", "RECIPE", Pg.PURPLE).button("s_fp", "FEED PUMP", Pg.PURPLE).button("s_agi", "AGITATOR", Pg.PURPLE).button("s_rt", "TIC SP", Pg.PURPLE).button("s_jkt", "JACKET MAN", Pg.PURPLE);
            }
        }
    }

    @Override
    protected void store8(NBTTagCompound t) {
        t.setDouble("rT", rT); t.setDouble("react", react); t.setDouble("prod", prod); t.setDouble("cat", catAcc); t.setDouble("pel", pelAcc); t.setDouble("lc", lc); t.setDouble("hc", hc);
        t.setDouble("flared", flared); t.setDouble("madeAcc", madeAcc); t.setBoolean("relief", relief);
    }

    @Override
    protected void restore8(NBTTagCompound t) {
        rT = t.hasKey("rT") ? t.getDouble("rT") : 25; react = t.getDouble("react"); prod = t.getDouble("prod"); catAcc = t.getDouble("cat"); pelAcc = t.getDouble("pel");
        lc = t.getDouble("lc"); hc = t.getDouble("hc"); flared = t.getDouble("flared"); madeAcc = t.getDouble("madeAcc"); relief = t.getBoolean("relief");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (k(0, 60) < 0.005 || k(0, 25) > k(0, 60)) bad.add("biodiesel rate doesn't rise with temperature");
        if (pressure(2, 80) > 3) bad.add("polymer at 80 C over-pressured");
        if (pressure(2, 210) < 12) bad.add("polymer runaway to 210 C must lift the relief");
        if (purity(3, 20, 0.5) < 0.95) bad.add("reflux 3:1 should make spec: " + purity(3, 20, 0.5));
        if (purity(1, 20, 0.5) > 0.9) bad.add("reflux 1:1 should be off-spec");
        if (purity(8, 40, 1.2) > 0.95) bad.add("a flooded column should lose purity");
        // an exothermic polymer batch with no cooling runs away; with the jacket cooling it holds
        double t = 80, r = 3000, peak = t; for (int i = 0; i < 300 && r > 0; i++) { double rate = Math.min(r, r * k(2, t)); r -= rate; t += EXO[2] * rate * HEAT / 3000 - (t - 25) * 0.004; peak = Math.max(peak, t); }
        if (pressure(2, peak) < 12) bad.add("an uncooled polymer batch should run away past the relief (peak " + peak + " C)");
        return bad;
    }
}
