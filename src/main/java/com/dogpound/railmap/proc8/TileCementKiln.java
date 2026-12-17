package com.dogpound.railmap.proc8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cement Kiln (batch 8 C #10): a dry-process kiln line - 4-stage cyclone preheater tower with precalciner, a rotary
 * kiln that really turns, a grate clinker cooler and a ball mill with separator.
 * <ul>
 *   <li>RAW MEAL: what's in the silo is the raw meal - its oxides give the LIME SATURATION FACTOR
 *   LSF = CaO / (2.8 SiO2 + 1.18 Al2O3 + 0.65 Fe2O3). Blend quarry stone (limestone) with clay / gravel / sand / slag /
 *   iron ore until LSF is 92-98: too high is hard to burn (free lime), too low makes weak cement;</li>
 *   <li>KILN: the main burner (coal, coke, charcoal, sawdust or fuel oil) holds the burning zone; the ID fan sets the
 *   excess air (O2 2-4 %; too little makes CO and the ESP CO trip kills the kiln); feed only goes in over 1000 C;
 *   rpm and feed set the bed / drive torque and the residence time; too hot strips the coating and the shell scanner
 *   sees a hot spot (refractory damage, reline with bricks); stopping hot without the auxiliary drive bends the shell;</li>
 *   <li>COOLER: grate speed + cooling fans - hot clinker and poor secondary air;</li>
 *   <li>CEMENT MILL: clinker + ~5 % gypsum (none = flash set) -> Portland Cement bags, separator speed = fineness =
 *   strength class 32.5 / 42.5 / 52.5; or CONCRETE: cement + sand + gravel -> concrete powder for the Town Market.</li>
 * </ul>
 * 12 V + 480 V 3φ or 4.16 kV (kiln main drive, ID fan, mill).
 */
public class TileCementKiln extends Plant8 {
    static final int[] FEED = {0, 40, 60, 80, 100}, BZT = {1400, 1450, 1500}, ID = {50, 65, 80, 100}, CALC = {0, 40, 60}, BLAINE = {3000, 3600, 4200};
    static final double[] RPM = {1.0, 2.0, 3.0, 4.0}, GRATE = {0.7, 1.0, 1.4}, SEP_RATE = {0.2, 0.15, 0.1};
    static final String[] MILL = {"OFF", "CEMENT", "CONCRETE"}, FUEL = {"COAL", "OIL", "MIX"};

    double bzt = 25, o2 = 21, co, freeLime, shell = 25, coating = 0.5, torque, clinkerT = 25, secAir = 25, calcDeg, warp, hotFor;
    double feedAcc, clkAcc, fuelAcc, millAcc, clinkerQ = 1, strength, lsf, sm, am;
    double cao, sio2, al2o3, fe2o3, tph, ui = 0.5;
    int feedSlot;
    boolean noGyp;

    public TileCementKiln() {
        super(380, new String[]{"RAW MEAL SILO", "FUEL BUNKER", "GYPSUM AGG BRICK", "CLINKER STORE", "CEMENT DISPATCH"}, new int[]{27, 9, 18, 18, 27}, new int[]{8000},
                Elec.Level.AC480, Elec.Level.MV4160);
    }

    @Override protected String label() { return "CEMENT KILN"; }
    @Override protected int productStore() { return 4; }
    @Override protected boolean fluidOk(FluidStack f) { return fluidNamed(f, "diesel", "plant_oil", "creosote", "oil", "fuel"); }

    @Override
    protected boolean accepts(int k, ItemStack s) {
        switch (k) {
            case 0: return oxides(s) != null;
            case 1: return heat(s) > 0;
            case 2: return gypsum(s) || isSand(s) || isGravel(s) || brick(s);
            case 3: return ItemProc8.is(s, ItemProc8.P.CLINKER);
            default: return false;
        }
    }

    /** {CaO, SiO2, Al2O3, Fe2O3} in % of one raw item (null = not raw meal) */
    static double[] oxides(ItemStack s) {
        if (s.isEmpty()) return null;
        if (is(s, Item.getItemFromBlock(Blocks.COBBLESTONE)) || is(s, Item.getItemFromBlock(Blocks.STONE)) || ore(s, "limestone", "stoneLimestone", "blockLimestone", "cobblestone", "stone"))
            return new double[]{52, 4, 1, 0.5};
        if (isGravel(s)) return new double[]{5, 80, 6, 3};
        if (is(s, Items.CLAY_BALL)) return new double[]{1, 55, 25, 6};
        if (is(s, Item.getItemFromBlock(Blocks.CLAY))) return new double[]{4, 220, 100, 24};
        if (isSand(s)) return new double[]{0, 95, 2, 1};
        if (!s.isEmpty() && s.getItem() instanceof com.dogpound.railmap.factory.ore.ItemMaterial && s.getMetadata() == com.dogpound.railmap.factory.ore.ItemMaterial.M.SLAG.ordinal())
            return new double[]{40, 35, 12, 1};
        if (is(s, Item.getItemFromBlock(Blocks.IRON_ORE)) || ore(s, "oreIron")) return new double[]{0, 10, 2, 70};
        return null;
    }

    static boolean isSand(ItemStack s) { return is(s, Item.getItemFromBlock(Blocks.SAND)) || ore(s, "sand"); }
    static boolean isGravel(ItemStack s) { return is(s, Item.getItemFromBlock(Blocks.GRAVEL)) || ore(s, "gravel"); }
    static boolean gypsum(ItemStack s) { return ore(s, "dustGypsum", "gypsum", "itemGypsum", "blockGypsum"); }
    static boolean brick(ItemStack s) { return is(s, Items.BRICK) || is(s, Item.getItemFromBlock(Blocks.BRICK_BLOCK)) || ore(s, "ingotBrick"); }
    /** firing value of a solid fuel item (coal = 8) */
    static double heat(ItemStack s) {
        if (is(s, Items.COAL)) return 8;
        if (ore(s, "fuelCoke")) return 10;
        if (ore(s, "dustWood", "pulpWood")) return 1;
        if (is(s, Item.getItemFromBlock(Blocks.COAL_BLOCK))) return 72;
        return 0;
    }

    static double lsf(double c, double s, double a, double f) { double d = 2.8 * s + 1.18 * a + 0.65 * f; return d <= 0 ? 0 : 100 * c / d; }
    /** % free lime out of the kiln */
    static double freeLime(double bzt, double lsf, double rpm) { return clamp(0.5 + (1450 - bzt) / 40.0 + Math.max(0, lsf - 95) / 4.0, 0.2, 8) * (0.7 + 0.15 * rpm); }
    /** drive torque % from the bed depth */
    static double torque(double feedFrac, double rpm) { return 50 + 55 * feedFrac * 3 / rpm; }

    double rpm() { return RPM[Math.floorMod(ctl.get("s_rpm"), RPM.length)]; }

    void chemistry() {
        cao = sio2 = al2o3 = fe2o3 = 0;
        for (int i = 0; i < stores[0].getSizeInventory(); i++) {
            ItemStack s = stores[0].getStackInSlot(i);
            double[] o = oxides(s);
            if (o == null) continue;
            cao += o[0] * s.getCount(); sio2 += o[1] * s.getCount(); al2o3 += o[2] * s.getCount(); fe2o3 += o[3] * s.getCount();
        }
        lsf = lsf(cao, sio2, al2o3, fe2o3);
        sm = al2o3 + fe2o3 > 0 ? sio2 / (al2o3 + fe2o3) : 0;
        am = fe2o3 > 0 ? al2o3 / fe2o3 : 0;
    }

    /** one raw item out of the silo, slot by slot so the blend goes in as it is stored */
    boolean takeRaw() {
        int n = stores[0].getSizeInventory();
        for (int k = 0; k < n; k++) {
            int i = (feedSlot + k) % n;
            ItemStack s = stores[0].getStackInSlot(i);
            if (oxides(s) == null) continue;
            stores[0].decrStackSize(i, 1);
            feedSlot = (i + 1) % n;
            return true;
        }
        return false;
    }

    /** burn fuel for `need` heat units: true if it was there */
    boolean fuel(double need) {
        int mode = Math.floorMod(ctl.get("s_fuel"), 3);
        fuelAcc -= need;
        while (fuelAcc < 0) {
            boolean got = false;
            if (mode != 1) {
                for (int i = 0; i < stores[1].getSizeInventory() && !got; i++) {
                    ItemStack s = stores[1].getStackInSlot(i);
                    double h = heat(s);
                    if (h > 0) { stores[1].decrStackSize(i, 1); fuelAcc += h; got = true; }
                }
            }
            if (!got && mode != 0 && tanks[0].getFluidAmount() >= 100) { tanks[0].drain(100, true); fuelAcc += 4; got = true; }
            if (!got) { fuelAcc = 0; return false; }
        }
        return true;
    }

    @Override
    protected void process(boolean on) {
        boolean lv = live();
        chemistry();
        double rpm = on ? rpm() : lv && key("k_aux") ? 0.15 : 0;
        double feedFrac = on && bzt > 1000 && count(0, x -> oxides(x) != null) > 0 ? sv("s_feed", FEED) / 100.0 : 0;
        double calc = sv("s_calc", CALC) / 100.0;
        // main burner: PI on the burning zone temperature
        boolean burner = key("k_burn") && lv;
        double err = sv("s_bzt", BZT) - bzt;
        if (burner) ui = clamp(ui + err / 3000.0, 0, 1); else ui = 0.5;
        double u = burner ? clamp(ui + err / 150.0, 0.05, 1) * share : 0;
        boolean flame = burner && fuel(u * 0.12 * Proc8Config.speed * (1 + calc));
        double f = flame ? u : 0;
        // air + combustion
        double air = lv ? sv("s_id", ID) / 100.0 : 0;
        double need = 0.75 * f + 0.05 * feedFrac;
        double excess = air - need;
        o2 = clamp(excess * 14, 0, 21);
        co = excess < 0.05 ? (0.05 - excess) * 40000 : 50;
        // cooler -> secondary air
        boolean fans = key("k_fans") && lv;
        double grate = GRATE[Math.floorMod(ctl.get("s_grate"), 3)];
        clinkerT = lag(clinkerT, fans ? 60 + 120 * feedFrac / grate : 120 + 500 * feedFrac + bzt * 0.1, 20);
        secAir = lag(secAir, fans && feedFrac > 0 ? 1000 - 200 * (grate - 1) : bzt * 0.5, 20);
        // precalciner: how much CO2 is driven off before the kiln
        calcDeg = lag(calcDeg, feedFrac > 0 ? 30 + 60 * calc * (flame ? 1 : 0.3) : 0, 15);
        double target = 25 + 1900 * f + (secAir - 900) * 0.3 * (feedFrac > 0 ? 1 : 0) - 350 * feedFrac * (1.5 - calcDeg / 100) - Math.max(0, excess) * 400;
        bzt = lag(bzt, Math.max(25, target), 45);
        // bed, residence, quality
        torque = on ? torque(Math.max(0.05, feedFrac), Math.max(0.5, rpm)) : 0;
        freeLime = feedFrac > 0 ? freeLime(bzt, lsf, rpm) : freeLime;
        if (bzt > 1500) coating = Math.max(0, coating - 0.004); else if (bzt > 1380) coating = Math.min(1, coating + 0.002);
        shell = lag(shell, rpm > 0.5 || bzt > 600 ? 120 + Math.max(0, bzt - 800) * 0.25 + (1 - coating) * 220 : 25 + bzt * 0.2, 30);
        hotFor = shell > 450 ? hotFor + 1 : Math.max(0, hotFor - 2);
        if (hotFor > 60 && Proc8Config.kilnRefractoryWear) tripOut(String.format(Locale.ROOT, "REFRACTORY FAILURE - shell hot spot %.0f C held for a minute: RELINE with bricks", shell));
        // a hot kiln must keep turning
        if (!on && bzt > 250 && rpm < 0.1) warp += 1; else warp = Math.max(0, warp - 0.5);
        if (warp > 900) tripOut("KILN SHELL BENT - stopped hot without the AUXILIARY DRIVE");
        if (co > 5000 && feedFrac > 0) tripOut(String.format(Locale.ROOT, "ESP CO TRIP - %.0f ppm CO at the kiln inlet (open the ID fan / less fuel)", co));
        if (torque > 140) tripOut(String.format(Locale.ROOT, "KILN DRIVE OVERLOAD - torque %.0f %% (more rpm or less feed)", torque));
        // feed -> clinker
        double mult = Proc8Config.speed * share;
        if (feedFrac > 0) {
            feedAcc += 0.25 * feedFrac * mult;
            while (feedAcc >= 1) {
                feedAcc -= 1;
                if (!takeRaw()) { feedAcc = 0; break; }
                clkAcc += 0.62;                                                               // 38 % goes up the stack as CO2 (loss on ignition)
            }
            double q = clamp(1 - Math.max(0, freeLime - 1.5) * 0.2 - Math.abs(lsf - 95) * 0.01, 0.3, 1) * (clinkerT > 200 ? 0.9 : 1);
            while (clkAcc >= 1) {
                clkAcc -= 1;
                if (!give(3, ItemProc8.make(ItemProc8.P.CLINKER, 1))) { clkAcc = 0; tripOut("CLINKER STORE FULL - the cooler can't discharge (run the cement mill / empty it)"); break; }
                int have = count(3, x -> ItemProc8.is(x, ItemProc8.P.CLINKER));
                clinkerQ = (clinkerQ * (have - 1) + q) / Math.max(1, have);
                if (q < 0.6) scrap++;
            }
            tph = 0.25 * feedFrac * mult * 0.62 * 3600 * 0.05;                                // 1 item ~ 50 kg on the screens
        } else tph = 0;
        // cement mill (runs on its own: the mill house)
        int mill = lv ? Math.floorMod(ctl.get("s_mill"), 3) : 0;
        int sep = Math.floorMod(ctl.get("s_sep"), 3);
        strength = clinkerQ * Math.sqrt(BLAINE[sep] / 3600.0) * 52.5 * (noGyp ? 0.85 : 1);
        if (mill > 0 && count(3, x -> ItemProc8.is(x, ItemProc8.P.CLINKER)) > 0) {
            millAcc += SEP_RATE[sep] * mult;
            while (millAcc >= 1) {
                millAcc -= 1;
                if (mill == 1) {
                    if (room(4, ItemProc8.make(ItemProc8.P.CEMENT, 2)) < 2) { millAcc = 0; break; }
                    take(3, x -> ItemProc8.is(x, ItemProc8.P.CLINKER), 1);
                    if (made % 10 == 0) noGyp = !take(2, TileCementKiln::gypsum, 1);       // ~5 % gypsum: one per 5 grinds
                    give(4, ItemProc8.make(ItemProc8.P.CEMENT, 2));
                    made += 2;
                } else {
                    ItemStack powder = new ItemStack(Blocks.CONCRETE_POWDER, 8, 8);
                    if (count(2, TileCementKiln::isSand) < 2 || count(2, TileCementKiln::isGravel) < 2 || room(4, powder) < 8) { millAcc = 0; break; }
                    take(3, x -> ItemProc8.is(x, ItemProc8.P.CLINKER), 1);
                    take(2, TileCementKiln::isSand, 2); take(2, TileCementKiln::isGravel, 2);
                    give(4, powder);
                    made += 8;
                }
            }
        }
        load = clamp(0.2 * f + 0.35 * (rpm / 4) + 0.25 * air + (mill > 0 ? 0.3 : 0), 0, 1);
        spin("kr", rpm * 6);
        tA.add((float) bzt); tB.add((float) o2); tC.add((float) freeLime); tD.add((float) shell);
        alarm("co", lv && co > 2000, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "KILN CO HIGH %.0f ppm at %s - ESP trips at 5000", co, tag()));
        alarm("o2", lv && f > 0 && o2 < 1.5, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "KILN O2 LOW %.1f %% at %s", o2, tag()));
        alarm("hot", lv && shell > 400, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "KILN SHELL HOT SPOT %.0f C at %s - coating lost, cool the burning zone", shell, tag()));
        alarm("fl", lv && feedFrac > 0 && freeLime > 2.0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "CLINKER FREE LIME %.1f %% at %s", freeLime, tag()));
        alarm("tq", lv && torque > 115, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "KILN DRIVE TORQUE %.0f %% at %s", torque, tag()));
        alarm("ov", lv && warp > 300, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "KILN STOPPED HOT at " + tag() + " - turn it on the AUXILIARY DRIVE");
        alarm("flame", lv && burner && !flame, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "KILN FLAME FAILURE at " + tag() + " - no fuel (bunker / fuel oil)");
        put("brnl", lv && flame); put("fdl", lv && feedFrac > 0); put("col", lv && co > 2000); put("o2l", lv && f > 0 && o2 < 1.5); put("hotl", lv && shell > 400);
        put("fll", lv && freeLime > 2.0 && feedFrac > 0); put("tql", lv && torque > 115); put("auxl", lv && key("k_aux")); put("clkl", lv && clinkerT > 200);
        put("gypl", lv && noGyp && mill == 1); put("lsfl", lv && (lsf < 90 || lsf > 100)); put("mlll", lv && mill > 0); put("ovl", lv && warp > 300); put("fanl", fans);
        put("g_bzt", (int) bzt); put("g_o2", (int) Math.round(o2)); put("g_co", (int) Math.min(100, co / 100)); put("g_sh", (int) shell); put("g_tq", (int) torque);
        put("g_clk", (int) clinkerT); put("g_cal", (int) calcDeg); put("g_silo", count(0, x -> oxides(x) != null) * 100 / (27 * 64));
        text("bzt", "BZ " + f0(bzt) + " C");
        text("o2", String.format(Locale.ROOT, "O2 %.1f%% CO %.0f", o2, co));
        text("lsf", String.format(Locale.ROOT, "LSF %.0f SM %.1f", lsf, sm));
        text("fl", String.format(Locale.ROOT, "F-CAO %.1f %%", freeLime));
        text("cls", "CEM I " + cls(strength) + " R");
        text("tph", String.format(Locale.ROOT, "%.0f T/H %.1f RPM", tph, rpm));
    }

    static String cls(double mpa) { return mpa >= 52.5 ? "52.5" : mpa >= 42.5 ? "42.5" : mpa >= 32.5 ? "32.5" : "SUB"; }

    @Override
    protected String resetBlock() {
        if (trip.startsWith("REFRACTORY")) return "The kiln needs relining - stop, let it cool under 200 C, then RELINE (16 bricks in the GYPSUM AGG BRICK store)";
        if (trip.startsWith("KILN SHELL BENT")) return "The shell is bent - RELINE / straighten it cold (under 200 C, 16 bricks)";
        return null;
    }

    @Override
    protected String act(String id, EntityPlayer p) {
        if (!id.equals("reline")) return null;
        if (bzt > 200) return "§cKiln still " + f0(bzt) + " C - let it cool under 200 C (burner OFF, keep it turning)";
        int bricks = count(2, x -> is(x, Items.BRICK)) + count(2, x -> is(x, Item.getItemFromBlock(Blocks.BRICK_BLOCK))) * 4;
        if (bricks < 16) return "§cA reline needs 16 bricks (or 4 brick blocks) in the GYPSUM AGG BRICK store";
        int need = 16;
        while (need >= 4 && take(2, x -> is(x, Item.getItemFromBlock(Blocks.BRICK_BLOCK)), 1)) need -= 4;
        if (need > 0) take(2, x -> is(x, Items.BRICK), need);
        coating = 0.3; hotFor = 0; warp = 0; trip = "";
        event("kiln relined (" + who(p) + ")");
        return "§aBurning zone relined - fire it up slowly";
    }

    @Override protected String headline() { return String.format(Locale.ROOT, "BZ %.0f C · O2 %.1f %% · free lime %.1f %% · LSF %.0f · %s", bzt, o2, freeLime, lsf, "CEM I " + cls(strength)); }
    @Override protected String[] tabs() { return new String[]{"MIMIC", "TREND", "CHEMISTRY", "MILL"}; }

    @Override
    protected void page(Pg s, int page) {
        switch (page) {
            case 1 -> {
                s.pen("BZ C", 0xFF6040, 800, 1700, sv("s_bzt", BZT), tA.get()).pen("O2 %", 0x60C0FF, 0, 10, 3, tB.get()).pen("F-CaO %", 0xFFE060, 0, 5, 1.5, tC.get()).pen("SHELL C", 0xFF60FF, 0, 500, 400, tD.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Clinker §f%.0f t/h §7· torque §f%.0f %% §7· calcination §f%.0f %% §7· secondary air §f%.0f C §7· coating §f%.0f %%", tph, torque, calcDeg, secAir, coating * 100));
            }
            case 2 -> {
                double tot = cao + sio2 + al2o3 + fe2o3;
                s.bar("CaO", tot > 0 ? cao / tot * 100 : 0, 100, Pg.WHITE, String.format(Locale.ROOT, "%.1f %%", tot > 0 ? cao / tot * 100 : 0));
                s.bar("SiO2", tot > 0 ? sio2 / tot * 100 : 0, 100, Pg.AMBER, String.format(Locale.ROOT, "%.1f %%", tot > 0 ? sio2 / tot * 100 : 0));
                s.bar("Al2O3", tot > 0 ? al2o3 / tot * 100 : 0, 100, Pg.CYAN, String.format(Locale.ROOT, "%.1f %%", tot > 0 ? al2o3 / tot * 100 : 0));
                s.bar("Fe2O3", tot > 0 ? fe2o3 / tot * 100 : 0, 100, Pg.RED, String.format(Locale.ROOT, "%.1f %%", tot > 0 ? fe2o3 / tot * 100 : 0));
                s.bar("LSF", lsf, 120, lsf < 90 || lsf > 100 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.1f (aim 92-98)", lsf));
                s.bar("SM / AM", sm, 4, Pg.BLUE, String.format(Locale.ROOT, "SM %.2f (2-3) AM %.2f (1-4)", sm, am));
                s.bar("FREE LIME", freeLime, 5, freeLime > 2 ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%.2f %% (under 1.5)", freeLime));
                s.bar("CLINKER Q", clinkerQ * 100, 100, Pg.GREEN, String.format(Locale.ROOT, "%.0f %%", clinkerQ * 100));
                s.line("§7Limestone (stone, cobble) brings the CaO; clay, gravel and sand the silica + alumina; iron ore the Fe2O3; slag both.");
                s.line("§7Too much limestone: LSF over 100 - hard burning, free lime. Too little: LSF under 90 - weak cement.");
            }
            case 3 -> {
                int sep = Math.floorMod(ctl.get("s_sep"), 3);
                s.bar("CLINKER", count(3, x -> ItemProc8.is(x, ItemProc8.P.CLINKER)), 18 * 64, Pg.GREY, count(3, x -> ItemProc8.is(x, ItemProc8.P.CLINKER)) + " in store");
                s.bar("STRENGTH", strength, 62.5, Pg.GREEN, String.format(Locale.ROOT, "%.1f MPa -> CEM I %s", strength, cls(strength)));
                s.bar("BLAINE", BLAINE[sep], 5000, Pg.BLUE, BLAINE[sep] + " cm2/g");
                s.bar("GYPSUM", count(2, TileCementKiln::gypsum), 64, noGyp ? Pg.RED : Pg.GREEN, noGyp ? "NONE - flash set (-15 %)" : count(2, TileCementKiln::gypsum) + " in store");
                s.line("§7Mill: §f" + MILL[Math.floorMod(ctl.get("s_mill"), 3)] + " §7· CEMENT = 2 bags a clinker · CONCRETE = clinker + 2 sand + 2 gravel -> 8 concrete powder");
                s.button("s_mill", "MILL MODE", Pg.PURPLE).button("s_sep", "SEPARATOR", Pg.PURPLE).button("z_2", "GYPSUM AGG", Pg.BLUE).button("z_3", "CLINKER", Pg.BLUE).button("z_4", "DISPATCH", Pg.GREEN);
            }
            default -> {
                s.box(1, 4, 12, 12, lsf < 90 || lsf > 100 ? Pg.AMBER : Pg.GREY, "SILO LSF" + f0(lsf), "z_0");
                s.pipe(13, 10, 18, 10, Pg.AMBER, sv("s_feed", FEED) > 0 && run);
                s.box(18, 2, 14, 30, calcDeg > 70 ? Pg.GREEN : Pg.AMBER, "PREHTR " + f0(calcDeg) + "%", "s_calc");
                s.pipe(25, 32, 30, 36, Pg.AMBER, run);
                s.box(30, 34, 40, 9, shell > 400 ? Pg.RED : run ? Pg.AMBER : Pg.GREY, "KILN " + f0(bzt) + "C " + String.format(Locale.ROOT, "%.1f", rpm()) + "RPM", "s_rpm");
                s.box(70, 30, 10, 14, key("k_burn") ? Pg.RED : Pg.GREY, "BURNER", "k_burn");
                s.pipe(75, 44, 80, 46, Pg.AMBER, run);
                s.box(80, 40, 18, 9, clinkerT > 200 ? Pg.RED : Pg.BLUE, "COOLER " + f0(clinkerT) + "C", "s_grate");
                s.box(80, 18, 18, 12, Math.floorMod(ctl.get("s_mill"), 3) > 0 ? Pg.GREEN : Pg.GREY, "MILL " + MILL[Math.floorMod(ctl.get("s_mill"), 3)], "s_mill");
                s.pipe(89, 40, 89, 30, Pg.GREY, Math.floorMod(ctl.get("s_mill"), 3) > 0);
                s.box(80, 2, 18, 12, full(4) ? Pg.RED : Pg.GREEN, "DISPATCH", "z_4");
                s.box(36, 18, 16, 10, co > 2000 ? Pg.RED : Pg.CYAN, "ID FAN " + sv("s_id", ID) + "%", "s_id");
                s.bar("BURN ZONE", bzt, 1700, bzt < 1380 ? Pg.AMBER : bzt > 1500 ? Pg.RED : Pg.GREEN, f0(bzt) + " C (SP " + sv("s_bzt", BZT) + ")");
                s.bar("O2 / CO", o2, 10, o2 < 1.5 ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%.1f %% / %.0f ppm", o2, co));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("reset", "RESET", Pg.BLUE).button("ack", "ACK", Pg.AMBER).button("reline", "RELINE", Pg.GREY)
                        .button("k_burn", "BURNER", Pg.RED).button("k_aux", "AUX DRIVE", Pg.PURPLE).button("k_fans", "COOLER FANS", Pg.CYAN).button("s_feed", "FEED", Pg.PURPLE).button("s_bzt", "BZ SP", Pg.PURPLE);
            }
        }
    }

    @Override
    protected void store8(NBTTagCompound t) {
        double[] v = {bzt, o2, co, freeLime, shell, coating, clinkerT, secAir, calcDeg, warp, hotFor, feedAcc, clkAcc, fuelAcc, millAcc, clinkerQ};
        int[] a = new int[v.length * 2];
        for (int i = 0; i < v.length; i++) { long l = Double.doubleToLongBits(v[i]); a[i * 2] = (int) (l >>> 32); a[i * 2 + 1] = (int) l; }
        t.setIntArray("k8", a); t.setInteger("fslot", feedSlot); t.setBoolean("nogyp", noGyp);
    }

    @Override
    protected void restore8(NBTTagCompound t) {
        int[] a = t.getIntArray("k8");
        if (a.length >= 32) {
            double[] v = new double[16];
            for (int i = 0; i < 16; i++) v[i] = Double.longBitsToDouble((long) a[i * 2] << 32 | a[i * 2 + 1] & 0xFFFFFFFFL);
            bzt = v[0]; o2 = v[1]; co = v[2]; freeLime = v[3]; shell = v[4]; coating = v[5]; clinkerT = v[6]; secAir = v[7]; calcDeg = v[8]; warp = v[9]; hotFor = v[10];
            feedAcc = v[11]; clkAcc = v[12]; fuelAcc = v[13]; millAcc = v[14]; clinkerQ = v[15];
        }
        feedSlot = t.getInteger("fslot"); noGyp = t.getBoolean("nogyp");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double l41 = lsf(4 * 52 + 1, 4 * 4 + 55, 4 + 25, 2 + 6), l51 = lsf(5 * 52 + 1, 5 * 4 + 55, 5 + 25, 2.5 + 6);
        if (!(l41 < 92 && l51 > 98)) bad.add(String.format(Locale.ROOT, "4:1 / 5:1 limestone:clay should bracket LSF 92-98 (got %.1f / %.1f)", l41, l51));
        if (freeLime(1450, 95, 3) > 1.5) bad.add("a good burn at 1450 C, LSF 95, 3 rpm makes too much free lime: " + freeLime(1450, 95, 3));
        if (freeLime(1350, 105, 4) < 3) bad.add("a cold burn on a hot mix doesn't show free lime");
        if (torque(1.0, 3) > 115) bad.add("full feed at 3 rpm overloads the drive: " + torque(1.0, 3));
        if (torque(1.0, 1) < 140) bad.add("full feed at 1 rpm should overload the drive");
        if (!cls(53).equals("52.5") || !cls(40).equals("32.5")) bad.add("strength classes wrong");
        return bad;
    }
}
