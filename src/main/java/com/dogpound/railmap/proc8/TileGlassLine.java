package com.dogpound.railmap.proc8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Glass Float Line (batch 8 C #9): a Pilkington float line in four sections.
 * <ul>
 *   <li>BATCH HOUSE + MELTING FURNACE: the charger pushes sand (and cullet - broken glass, which melts with less energy)
 *   into an electrically boosted furnace; the melt only takes batch over ~1300 °C; under 1500 °C seeds (bubbles) stay
 *   in the glass; over 1620 °C the crown refractory is at risk;</li>
 *   <li>TIN BATH: the melt floats out flat on molten tin. The bath heaters set where the ribbon leaves (~600 °C: too
 *   cold it marks on the lift-out rolls, too hot it sags); the tin needs a hydrogen atmosphere (pipe hydrogen in from an
 *   Electrolysis Plant) or it oxidises into dross that specks the glass (SKIM it, TOP UP with tin ingots);</li>
 *   <li>ANNEALING LEHR: cools the ribbon slowly - too fast for the thickness leaves stress, the sheets crack, and a lot
 *   of stress breaks the ribbon (trip, RESET rethreads);</li>
 *   <li>CUTTING: score + snap into Float Glass Sheets, panes or glass blocks; rejects and anything the warehouse can't
 *   take go to the cullet crusher and back to the batch house.</li>
 * </ul>
 * Output = 3.6 m wide ribbon x speed; thickness from the top rollers. 12 V + 480 V 3φ or 4.16 kV.
 */
public class TileGlassLine extends Plant8 {
    static final int[] FT = {1450, 1500, 1550, 1600}, CHG = {0, 25, 50, 75, 100}, SPD = {5, 8, 12, 16, 20}, THK = {3, 4, 6, 8, 10, 12};
    static final double[] LEHR = {0.6, 1.0, 1.6};
    static final double WIDTH = 3.6, SHEET_M2 = 6.0, SAND_T = 0.25, MELT_MAX = 30;
    static final String[] CUT = {"SHEETS", "PANES", "BLOCKS"};

    double ft = 25, melt, tinT = 25, exitT = 25, tinLvl = 100, dross, stress, area, rejAcc, chgAcc, kwh;
    double pSeeds, pTin, pMarks, pCrack, yieldPct = 100;
    long sheets;

    public TileGlassLine() {
        super(420, new String[]{"BATCH HOUSE", "TIN STORE", "WAREHOUSE"}, new int[]{27, 9, 27}, new int[]{8000}, Elec.Level.AC480, Elec.Level.MV4160);
    }

    @Override protected String label() { return "GLASS FLOAT LINE"; }
    @Override protected int productStore() { return 2; }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? sand(s) || cullet(s) : k == 1 && ore(s, "ingotTin"); }
    @Override protected boolean fluidOk(FluidStack f) { return fluidNamed(f, "hydrogen", "nitrogen"); }

    static boolean sand(ItemStack s) { return is(s, Item.getItemFromBlock(Blocks.SAND)) || ore(s, "sand"); }
    static boolean cullet(ItemStack s) { return is(s, Item.getItemFromBlock(Blocks.GLASS)) || is(s, Item.getItemFromBlock(Blocks.GLASS_PANE)) || ore(s, "blockGlass", "paneGlass"); }

    int thk() { return sv("s_thk", THK); }
    int spd() { return sv("s_spd", SPD); }
    double level() { return melt / MELT_MAX * 100; }
    boolean h2() { return key("k_h2") && tanks[0].getFluidAmount() > 0; }

    /** t of glass a second the ribbon carries out at this speed and thickness */
    static double pull(int spdMpm, int thkMm) { return WIDTH * thkMm / 1000.0 * spdMpm / 60.0 * 2.5; }
    /** ribbon temperature where it leaves the tin bath */
    static double exit(int bath, int spdMpm) { return 520 + 45 * bath + 4 * spdMpm; }
    /** lehr stress index (1 = the limit for this thickness and speed) */
    static double stressIx(double lehr, int spdMpm, int thkMm) { return lehr * spdMpm / 12.0 * thkMm / 6.0; }

    @Override
    protected void process(boolean on) {
        boolean burn = key("k_burn") && live();
        int fSet = sv("s_ft", FT);
        double u = burn ? clamp(0.85 + (fSet - ft) / 40.0, 0, 1) * share : 0;
        // the charger feeds a hot furnace whether or not the ribbon is pulling (a real float furnace is never left empty):
        // fill it while the line is stopped, then START draws on the melt
        double chg = burn ? sv("s_chg", CHG) / 100.0 : 0;
        // melting furnace: heat in vs. the cold batch it takes
        ft = lag(ft, 25 + 1750 * u - (chg > 0 ? 120 * chg : 0), 60);
        boolean melts = ft > 1300;
        if (chg > 0 && melts && melt < MELT_MAX) {
            chgAcc += chg * 0.08 * Proc8Config.speed;
            while (chgAcc >= 1 && melt < MELT_MAX) {
                chgAcc -= 1;
                if (take(0, TileGlassLine::cullet, 1)) melt += SAND_T;                     // cullet first: less energy
                else if (take(0, TileGlassLine::sand, 1)) melt += SAND_T;
                else { chgAcc = 0; break; }
            }
        }
        // tin bath
        int bath = Math.floorMod(ctl.get("s_bath"), 3);
        boolean pulling = on && melt > 0.5 && ft > 1300;
        double bathTarget = burn || pulling ? 450 + 150 * bath + (pulling ? 300 : 0) : 25;
        tinT = lag(tinT, bathTarget, 40);
        exitT = pulling ? lag(exitT, exit(bath, spd()), 10) : lag(exitT, 25, 30);
        if (tinT > 300) {
            if (key("k_h2") && tanks[0].getFluidAmount() >= 5) { tanks[0].drain(5, true); dross = Math.max(0, dross - 0.0005); }
            else { dross = Math.min(1, dross + 0.002); if (Proc8Config.tinOxidation) tinLvl = Math.max(0, tinLvl - 0.01); }
        }
        // lehr + cutting
        stress = pulling ? stressIx(LEHR[Math.floorMod(ctl.get("s_lehr"), 3)], spd(), thk()) : lag(stress, 0, 5);
        load = 0.15 + 0.85 * u + (pulling ? 0.1 : 0);
        if (pulling) {
            double mult = Proc8Config.speed * share;
            double t = Math.min(melt, pull(spd(), thk()) * mult);
            melt -= t;
            area += WIDTH * spd() / 60.0 * mult;
            pSeeds = clamp((1500 - ft) / 150.0, 0, 1) * 0.5 + (level() < 20 ? 0.15 : 0);
            pTin = clamp(dross * 0.8, 0, 0.8);
            pMarks = exitT < 570 ? clamp((570 - exitT) / 60, 0, 0.6) : exitT > 650 ? clamp((exitT - 650) / 60, 0, 0.6) : 0;
            pCrack = stress > 1.2 ? clamp((stress - 1.2) * 0.8, 0, 1) : 0;
            double pRej = clamp(pSeeds + pTin + pMarks + pCrack, 0, 1);
            yieldPct = (1 - pRej) * 100;
            while (area >= SHEET_M2) {
                area -= SHEET_M2;
                rejAcc += pRej;
                boolean bad = rejAcc >= 1 || !key("k_cut");
                if (rejAcc >= 1) rejAcc -= 1;
                if (bad || !give(2, cut())) { scrap++; give(0, new ItemStack(Blocks.GLASS)); }      // cullet crusher -> batch house
                else { made++; sheets++; }
            }
            if (stress > 2.0) tripOut(String.format(Locale.ROOT, "RIBBON BREAK in the lehr - stress %.1f (cool slower or run thinner / slower)", stress));
            if (tinLvl < 60) tripOut("TIN BATH LOW - the ribbon touched the bath bottom (TOP UP with tin ingots)");
            if (melt <= 0.5) tripOut("RIBBON BREAK - the melt ran out (charge the furnace)");
            spin("r1", spd() * 7); spin("r2", spd() * 7); spin("r3", spd() * 7);
        } else { yieldPct = 0; }
        kwh += mains.kw / 3600.0;
        tA.add((float) ft); tB.add((float) exitT); tC.add(pulling ? spd() : 0); tD.add((float) yieldPct);
        boolean lv = live();
        alarm("cold", lv && on && ft < 1480, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "GLASS FURNACE COLD " + f0(ft) + " C at " + tag() + " - seeds in the glass" + (burn ? "" : " (burners OFF)"));
        alarm("crown", lv && ft > 1620, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "GLASS FURNACE CROWN OVERTEMP " + f0(ft) + " C at " + tag());
        alarm("melt", lv && on && level() < 15, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "GLASS MELT LOW " + f0(level()) + " % at " + tag() + " - charge sand / cullet");
        alarm("ox", lv && tinT > 300 && !h2(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "TIN BATH OXIDISING at " + tag() + " - no hydrogen atmosphere (pipe H2 in, H2 key ON)");
        alarm("stress", lv && pulling && stress > 1.2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "LEHR STRESS %.1f at %s - sheets cracking", stress, tag()));
        put("brnl", lv && burn); put("lowl", lv && level() < 15); put("h2l", lv && h2()); put("oxl", lv && tinT > 300 && !h2()); put("strl", lv && stress > 1.2);
        put("cutl", lv && pulling && key("k_cut")); put("seedl", lv && pSeeds > 0.05 && pulling); put("crownl", lv && ft > 1620); put("chgl", lv && chg > 0 && melts && melt < MELT_MAX);
        put("g_ft", (int) ft); put("g_lvl", (int) level()); put("g_tin", (int) exitT); put("g_h2", tanks[0].getFluidAmount() * 100 / tanks[0].getCapacity());
        put("g_spd", pulling ? spd() : 0); put("g_str", (int) Math.min(100, stress * 50)); put("g_kw", (int) Math.min(100, load * 100));
        text("ft", f0(ft) + " C");
        text("tt", "EXIT " + f0(exitT) + " C");
        text("spd", spd() + " M/MIN " + thk() + " MM");
        text("tpd", String.format(Locale.ROOT, "%.0f T/DAY", pulling ? pull(spd(), thk()) * 86400 : 0));
        text("yld", String.format(Locale.ROOT, "YIELD %.0f %%", yieldPct));
        text("lvl", String.format(Locale.ROOT, "MELT %.1f T", melt));
    }

    ItemStack cut() {
        switch (Math.floorMod(ctl.get("s_cut"), 3)) {
            case 1: return new ItemStack(Blocks.GLASS_PANE, 8);
            case 2: return new ItemStack(Blocks.GLASS, 2);
            default: return ItemProc8.make(ItemProc8.P.FLOAT_GLASS, 1);
        }
    }

    @Override
    protected String permissive() {
        if (ft < 1300) return "Furnace " + f0(ft) + " C - fire the burners (BURNERS key) and wait for 1300 C+";
        if (melt < 1) return "No melt in the furnace - set the CHARGER above 0 % with sand / cullet in the BATCH HOUSE and let the hot furnace fill (it charges while stopped)";
        return null;
    }

    @Override protected String resetBlock() { return tinLvl < 60 ? "Tin bath still low - TOP UP with tin ingots" : null; }

    @Override
    protected String act(String id, EntityPlayer p) {
        switch (id) {
            case "skim": {
                if (dross < 0.01) return "§7The bath is clean";
                double was = dross; dross = 0; tinLvl = Math.max(0, tinLvl - 2);
                event(String.format(Locale.ROOT, "dross skimmed (%.0f %% -> 0, 2 %% tin lost) (%s)", was * 100, who(p)));
                return "§aDross skimmed off the tin bath";
            }
            case "tin": {
                if (tinLvl >= 99) return "§7The tin bath is full";
                if (!take(1, s -> ore(s, "ingotTin"), 1)) return "§cNo tin ingots in the TIN STORE";
                tinLvl = Math.min(100, tinLvl + 5);
                return String.format(Locale.ROOT, "§aTin topped up - bath %.0f %%", tinLvl);
            }
            default: return null;
        }
    }

    @Override protected String headline() { return String.format(Locale.ROOT, "furnace %.0f C · melt %.1f t · %d m/min %d mm · yield %.0f %%", ft, melt, spd(), thk(), yieldPct); }
    @Override protected String[] tabs() { return new String[]{"MIMIC", "TREND", "QUALITY"}; }

    @Override
    protected void page(Pg s, int page) {
        switch (page) {
            case 1 -> {
                s.pen("FURNACE C", 0xFF6040, 0, 1700, sv("s_ft", FT), tA.get()).pen("EXIT C", 0xFFB020, 400, 800, 610, tB.get())
                        .pen("M/MIN", 0x60C0FF, 0, 25, Double.NaN, tC.get()).pen("YIELD %", 0x60FF60, 0, 100, Double.NaN, tD.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Pull §f%.0f t/day §7· melt §f%.1f t (%.0f %%) §7· energy §f%.0f kWh", run ? pull(spd(), thk()) * 86400 : 0, melt, level(), kwh));
            }
            case 2 -> {
                s.bar("SEEDS", pSeeds * 100, 100, Pg.AMBER, String.format(Locale.ROOT, "%.0f %% - furnace %s", pSeeds * 100, ft < 1500 ? "too cold" : "ok"));
                s.bar("TIN SPECK", pTin * 100, 100, Pg.AMBER, String.format(Locale.ROOT, "%.0f %% - dross %.0f %%", pTin * 100, dross * 100));
                s.bar("ROLL MARKS", pMarks * 100, 100, Pg.AMBER, String.format(Locale.ROOT, "%.0f %% - exit %.0f C (570-650)", pMarks * 100, exitT));
                s.bar("CRACKS", pCrack * 100, 100, Pg.RED, String.format(Locale.ROOT, "%.0f %% - stress %.2f", pCrack * 100, stress));
                s.bar("TIN BATH", tinLvl, 100, tinLvl < 80 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.0f %% · %s", tinLvl, h2() ? "H2 blanket" : "NO H2"));
                s.bar("YIELD", yieldPct, 100, Pg.GREEN, String.format(Locale.ROOT, "%.0f %%", yieldPct));
                s.line("§7Cutting: §f" + CUT[Math.floorMod(ctl.get("s_cut"), 3)] + " §7· cutter " + (key("k_cut") ? "§aON" : "§cOFF (all to cullet)") + " §7· sheets made §f" + sheets);
                s.line("§7Lehr cooling index = lehr rate x speed/12 x thickness/6: over 1.2 the sheets crack, over 2 the ribbon breaks.");
                s.button("skim", "SKIM DROSS", Pg.AMBER).button("tin", "TOP UP TIN", Pg.BLUE).button("s_cut", "CUT MODE", Pg.PURPLE).button("k_cut", "CUTTER", Pg.GREEN).button("k_h2", "H2 VALVE", Pg.CYAN);
            }
            default -> {
                s.box(1, 16, 14, 16, Pg.GREY, "BATCH " + count(0, x -> sand(x) || cullet(x)), "z_0");
                s.pipe(15, 24, 19, 24, Pg.AMBER, sv("s_chg", CHG) > 0 && key("k_burn") && live() && ft > 1300);
                s.box(19, 10, 22, 26, ft > 1620 ? Pg.RED : ft > 1300 ? Pg.AMBER : Pg.GREY, "FURNACE " + f0(ft) + "C", "k_burn");
                s.pipe(41, 26, 45, 26, Pg.AMBER, run);
                s.box(45, 18, 22, 14, h2() ? Pg.CYAN : Pg.RED, "TIN " + f0(tinLvl) + "% " + f0(exitT) + "C", "k_h2");
                s.pipe(67, 25, 71, 25, Pg.AMBER, run);
                s.box(71, 18, 15, 14, stress > 1.2 ? Pg.AMBER : Pg.BLUE, "LEHR " + String.format(Locale.ROOT, "%.1f", stress), "s_lehr");
                s.pipe(86, 25, 89, 25, Pg.AMBER, run);
                s.box(89, 16, 10, 18, key("k_cut") ? Pg.GREEN : Pg.GREY, "CUT", "k_cut");
                s.box(89, 38, 10, 10, full(2) ? Pg.RED : Pg.GREEN, "WH", "z_2");
                s.box(45, 38, 22, 9, Pg.GREY, "TIN STORE " + count(1, x -> ore(x, "ingotTin")), "z_1");
                s.bar("FURNACE", ft, 1700, ft < 1480 ? Pg.AMBER : Pg.GREEN, f0(ft) + " C (SP " + sv("s_ft", FT) + ")");
                s.bar("MELT", level(), 100, level() < 15 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.1f t", melt));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("reset", "RESET", Pg.BLUE).button("ack", "ACK", Pg.AMBER)
                        .button("s_ft", "FURNACE SP", Pg.PURPLE).button("s_chg", "CHARGER", Pg.PURPLE).button("s_bath", "BATH HEAT", Pg.PURPLE).button("s_spd", "SPEED", Pg.PURPLE).button("s_thk", "THICKNESS", Pg.PURPLE).button("s_lehr", "LEHR", Pg.PURPLE);
            }
        }
    }

    @Override
    protected void store8(NBTTagCompound t) {
        t.setDouble("ft", ft); t.setDouble("melt", melt); t.setDouble("tinT", tinT); t.setDouble("exitT", exitT); t.setDouble("tinL", tinLvl); t.setDouble("dross", dross);
        t.setDouble("area", area); t.setDouble("rej", rejAcc); t.setDouble("chg", chgAcc); t.setDouble("kwh", kwh); t.setLong("sheets", sheets);
    }

    @Override
    protected void restore8(NBTTagCompound t) {
        ft = t.hasKey("ft") ? t.getDouble("ft") : 25; melt = t.getDouble("melt"); tinT = t.hasKey("tinT") ? t.getDouble("tinT") : 25; exitT = t.getDouble("exitT");
        tinLvl = t.hasKey("tinL") ? t.getDouble("tinL") : 100; dross = t.getDouble("dross"); area = t.getDouble("area"); rejAcc = t.getDouble("rej"); chgAcc = t.getDouble("chg");
        kwh = t.getDouble("kwh"); sheets = t.getLong("sheets");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double p = pull(12, 6) * 86400;
        if (p < 600 || p > 1200) bad.add("6 mm at 12 m/min should pull 600-1200 t/day, got " + p);
        if (exit(1, 12) < 570 || exit(1, 12) > 650) bad.add("NORM bath at 12 m/min leaves the window: " + exit(1, 12));
        if (exit(0, 5) >= 570) bad.add("LOW bath at 5 m/min should be too stiff");
        if (stressIx(1.0, 12, 6) > 1.2) bad.add("normal lehr at the design point cracks");
        if (stressIx(1.6, 20, 12) < 2) bad.add("fast lehr on thick fast glass should break the ribbon");
        double ft = 25; for (int k = 0; k < 600; k++) ft = lag(ft, 25 + 1750 * clamp(0.85 + (1550 - ft) / 40.0, 0, 1), 60);
        if (Math.abs(ft - 1550) > 30) bad.add("furnace doesn't settle on 1550: " + ft);
        return bad;
    }
}
