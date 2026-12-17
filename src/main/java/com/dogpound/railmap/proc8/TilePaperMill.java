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
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Paper Mill (batch 8 C #12): pulper -> refiner -> headbox -> fourdrinier wire -> press section -> dryer cans ->
 * calender -> reel.
 * <ul>
 *   <li>PULPER: fibre (logs, planks, sawdust from the Sawmill, sugar cane, waste paper / books) + water -> stock;
 *   the refiner beats it (more refining = stronger paper, more power);</li>
 *   <li>HEADBOX + WIRE: the jet / wire speed ratio sets formation (1.00 best; 0.96 / 1.04 flocs and breaks); the stock
 *   valve x machine speed sets the basis weight (g/m2) - the QCS in AUTO trims the stock valve to the target;</li>
 *   <li>PRESS: nip load -> dryness into the dryers; DRYERS: steam pressure -> reel moisture (aim 6-8 %: wet sheets
 *   break, over-dried is brittle and wastes steam);</li>
 *   <li>REEL: a full reel turns up into a Paper Roll (AUTO TURN-UP), or the SHEETER cuts plain paper; a web break sends
 *   the sheet to broke (back to the pulper) and needs THREAD at under 600 m/min.</li>
 * </ul>
 * 12 V + 480 V 3φ or 4.16 kV (the drives and refiner).
 */
public class TilePaperMill extends Plant8 {
    static final int[] SPD = {300, 450, 600, 800, 1000, 1200}, GSM = {60, 80, 100, 120}, STEAM = {1, 2, 3, 4, 5, 6};
    static final double[] JW = {0.96, 0.98, 1.00, 1.02, 1.04}, NIP = {0.40, 0.45, 0.50}, REF = {0.8, 1.0, 1.2};
    static final double WIDTH = 4.0, ROLL_KG = 400;

    double stock, valve = 0.5, gsm, moisture = 50, dryness, formation, breakIx, reel, reelKg, broke, waterUse, strength, pulpAcc;
    boolean web;
    long rolls, breaks;

    public TilePaperMill() {
        super(320, new String[]{"FIBRE YARD", "REEL STORE"}, new int[]{27, 27}, new int[]{16000}, Elec.Level.AC480, Elec.Level.MV4160);
    }

    @Override protected String label() { return "PAPER MILL"; }
    @Override protected int productStore() { return 1; }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 && fibre(s) > 0; }
    @Override protected boolean fluidOk(FluidStack f) { return f.getFluid() == FluidRegistry.WATER; }

    /** fibre units an item gives the pulper (recycled fibre counts, but weaker) */
    static double fibre(ItemStack s) {
        if (ore(s, "logWood")) return 4;
        if (ore(s, "plankWood")) return 1;
        if (ore(s, "dustWood", "pulpWood")) return 1;
        if (is(s, Items.REEDS)) return 0.5;
        if (is(s, Items.PAPER)) return 1;
        if (is(s, Items.BOOK)) return 3;
        if (ItemProc8.is(s, ItemProc8.P.PAPER_ROLL)) return 16;
        return 0;
    }

    int spd() { return sv("s_spd", SPD); }
    /** g/m2 from stock flow (kg/s of fibre) at speed (m/min) over the 4 m wire */
    static double basis(double fibreKgS, int spdMpm) { return spdMpm <= 0 ? 0 : fibreKgS * 1000 / (WIDTH * spdMpm / 60.0); }
    /** % moisture at the reel from press dryness and steam */
    static double reelMoisture(double pressDry, int steamBar, int spdMpm, double gsm) { return clamp(100 * (1 - pressDry) - steamBar * 16.0 * 600 / Math.max(300, spdMpm) * 80 / Math.max(40, gsm), 1, 60); }

    @Override
    protected void process(boolean on) {
        boolean lv = live();
        suckWater();
        double mult = Proc8Config.speed * share;
        // pulper: keep ~40 fibre-kg of stock in the chest
        if (lv && stock < 400 && tanks[0].getFluidAmount() >= 200) {
            pulpAcc += 0.5 * mult;
            while (pulpAcc >= 1 && stock < 400) {
                pulpAcc -= 1;
                boolean got = false;
                for (int i = 0; i < stores[0].getSizeInventory() && !got; i++) {
                    ItemStack s = stores[0].getStackInSlot(i);
                    double f = fibre(s);
                    if (f <= 0) continue;
                    stores[0].decrStackSize(i, 1);
                    stock += f * 25; tanks[0].drain(200, true); waterUse += 200;
                    got = true;
                }
                if (!got) { pulpAcc = 0; break; }
            }
        }
        if (broke > 0) { double b = Math.min(broke, 5); broke -= b; stock += b; }
        int spd = spd();
        double ref = REF[Math.floorMod(ctl.get("s_ref"), 3)];
        // headbox / QCS
        int target = sv("s_gsm", GSM);
        if (key("k_qcs") && on && web) valve = clamp(valve + (target - gsm) / 4000.0, 0.05, 1);
        double fibreKgS = on && web && stock > 0 ? Math.min(stock, valve * 8.0 * mult) : 0;
        stock -= fibreKgS;
        gsm = web && on ? lag(gsm, basis(fibreKgS, spd), 3) : 0;
        double jw = JW[Math.floorMod(ctl.get("s_jw"), JW.length)];
        formation = clamp(1 - Math.abs(jw - 1.0) * 18, 0, 1);
        dryness = NIP[Math.floorMod(ctl.get("s_nip"), 3)] - (spd > 900 ? 0.03 : 0);
        moisture = web && on ? lag(moisture, reelMoisture(dryness, sv("s_stm", STEAM), spd, Math.max(40, gsm)), 4) : lag(moisture, 50, 30);
        strength = formation * ref * (gsm / 80.0) * 100;
        // breaks: wet sheet, bad jet/wire, low stock, speed
        breakIx = (moisture > 12 ? (moisture - 12) * 0.08 : 0) + (formation < 0.4 ? 0.6 : 0) + (spd >= 1200 ? 0.15 : 0) + (stock < 5 && on ? 1 : 0);
        if (web && on && breakIx >= 1) {
            web = false; breaks++;
            broke += reelKg; reelKg = 0;
            event(String.format(Locale.ROOT, "WEB BREAK at %d m/min - moisture %.0f %%, formation %.0f %%%s", spd, moisture, formation * 100, stock < 5 ? ", out of stock" : ""));
        }
        // reel
        if (web && on && fibreKgS > 0) {
            double kg = fibreKgS * (1 + moisture / 100);
            if (moisture < 4) strength *= 0.7;                                                 // over-dried: brittle
            if (Math.floorMod(ctl.get("s_sht"), 2) == 1) {                                     // sheeter: plain paper
                reelKg += kg;
                while (reelKg >= ROLL_KG / 16) {
                    reelKg -= ROLL_KG / 16;
                    if (give(1, new ItemStack(Items.PAPER, 1))) made++; else { scrap++; broke += ROLL_KG / 16; }
                }
            } else {
                reelKg += kg;
                if (reelKg >= ROLL_KG && key("k_tu")) {
                    if (give(1, ItemProc8.make(ItemProc8.P.PAPER_ROLL, 1))) { made++; rolls++; event("reel turned up: roll " + rolls + String.format(Locale.ROOT, " (%.0f gsm, %.1f %% moisture)", gsm, moisture)); }
                    else { scrap++; broke += ROLL_KG; event("reel store full - the reel went to broke"); }
                    reelKg = 0;
                } else if (reelKg >= ROLL_KG * 1.2) { web = false; breaks++; broke += reelKg; reelKg = 0; event("REEL OVERFULL - web broke (turn-up is in MANUAL)"); }
            }
        }
        reel = reelKg / ROLL_KG * 100;
        double can = on && web ? spd / 1200.0 * 160 : on ? 30 : 0;
        spin("d1", can); spin("d2", can); spin("d3", can); spin("d4", can);
        load = clamp((on ? 0.3 + 0.4 * spd / 1200.0 : 0.05) + 0.2 * (ref - 0.8) / 0.4 + 0.1 * sv("s_stm", STEAM) / 6.0, 0, 1);
        tA.add((float) (on && web ? spd : 0)); tB.add((float) gsm); tC.add((float) moisture); tD.add((float) (formation * 100));
        alarm("brk", lv && on && !web, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "PAPER MACHINE WEB BREAK at " + tag() + " - THREAD the tail (under 600 m/min)");
        alarm("wet", lv && web && on && moisture > 10, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "REEL MOISTURE HIGH %.1f %% at %s - more steam / nip", moisture, tag()));
        alarm("water", lv && tanks[0].getFluidAmount() < 400, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PAPER MILL WATER LOW at " + tag() + " - pipe water in or set it by a water source");
        alarm("stock", lv && on && stock < 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PAPER MILL STOCK LOW at " + tag() + " - fibre into the FIBRE YARD");
        put("webl", lv && web); put("brkl", lv && on && !web); put("wetl", lv && moisture > 10 && web); put("dryl", lv && moisture < 4 && web); put("qcsl", lv && key("k_qcs"));
        put("tul", lv && key("k_tu")); put("shtl", lv && Math.floorMod(ctl.get("s_sht"), 2) == 1); put("h2ol", lv && tanks[0].getFluidAmount() < 400); put("stkl", lv && stock < 20); put("fml", lv && formation < 0.6);
        put("g_spd", on && web ? spd : 0); put("g_gsm", (int) gsm); put("g_moi", (int) Math.round(moisture)); put("g_stk", (int) Math.min(100, stock / 4)); put("g_reel", (int) reel);
        put("g_h2o", tanks[0].getFluidAmount() * 100 / tanks[0].getCapacity()); put("g_stm", sv("s_stm", STEAM)); put("g_vlv", (int) (valve * 100));
        text("spd", (on && web ? spd : 0) + " M/MIN");
        text("gsm", String.format(Locale.ROOT, "%.0f GSM SP %d", gsm, target));
        text("moi", String.format(Locale.ROOT, "H2O %.1f %%", moisture));
        text("reel", String.format(Locale.ROOT, "REEL %.0f %% #%d", reel, rolls + 1));
        text("jw", String.format(Locale.ROOT, "J/W %.2f FM %.0f", jw, formation * 100));
    }

    @Override
    protected String permissive() {
        if (tanks[0].getFluidAmount() < 400) return "No process water - pipe water in (or put the mill next to a water source)";
        if (stock < 20 && count(0, x -> fibre(x) > 0) == 0) return "No fibre - logs, planks, sawdust, sugar cane or waste paper into the FIBRE YARD";
        return null;
    }

    @Override
    protected String act(String id, EntityPlayer p) {
        switch (id) {
            case "thread": {
                if (!run) return "§cStart the machine first";
                if (web) return "§7The web is on the reel";
                if (spd() > 600) return "§cThread the tail at 600 m/min or slower";
                if (stock < 20) return "§cNo stock to make a sheet";
                web = true;
                event("tail threaded through to the reel at " + spd() + " m/min (" + who(p) + ")");
                return "§aTail threaded - sheet on the reel";
            }
            case "turnup": {
                if (reelKg < ROLL_KG * 0.25) return "§7The reel is nearly empty";
                if (!give(1, ItemProc8.make(ItemProc8.P.PAPER_ROLL, 1))) return "§cThe REEL STORE is full";
                made++; rolls++; reelKg = 0;
                return "§aReel turned up";
            }
            default: return null;
        }
    }

    @Override protected String headline() { return String.format(Locale.ROOT, "%s %d m/min · %.0f gsm · moisture %.1f %% · reel %.0f %%", web ? "web on" : "WEB DOWN", spd(), gsm, moisture, reel); }
    @Override protected String[] tabs() { return new String[]{"MIMIC", "TREND", "QCS"}; }

    @Override
    protected void page(Pg s, int page) {
        switch (page) {
            case 1 -> {
                s.pen("M/MIN", 0x60C0FF, 0, 1300, Double.NaN, tA.get()).pen("GSM", 0x60FF60, 0, 160, sv("s_gsm", GSM), tB.get()).pen("MOIST %", 0xFFB020, 0, 30, 7, tC.get()).pen("FORMATION", 0xFF60FF, 0, 100, Double.NaN, tD.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Breaks this shift §f%d §7· rolls §f%d §7· broke waiting §f%.0f kg §7· water used §f%.0f mB", breaks, rolls, broke, waterUse));
            }
            case 2 -> {
                s.bar("BASIS WT", gsm, 160, Math.abs(gsm - sv("s_gsm", GSM)) > 8 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.1f g/m2 (SP %d)", gsm, sv("s_gsm", GSM)));
                s.bar("MOISTURE", moisture, 20, moisture > 10 || moisture < 4 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.1f %% (6-8)", moisture));
                s.bar("FORMATION", formation * 100, 100, formation < 0.6 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.0f %%", formation * 100));
                s.bar("STRENGTH", strength, 150, Pg.BLUE, String.format(Locale.ROOT, "%.0f (tensile index)", strength));
                s.bar("PRESS DRY", dryness * 100, 100, Pg.CYAN, String.format(Locale.ROOT, "%.0f %%", dryness * 100));
                s.bar("STOCK VLV", valve * 100, 100, Pg.PURPLE, String.format(Locale.ROOT, "%.0f %% %s", valve * 100, key("k_qcs") ? "QCS AUTO" : "MANUAL"));
                s.bar("BREAK RISK", Math.min(1, breakIx) * 100, 100, breakIx > 0.6 ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%.0f %%", Math.min(1, breakIx) * 100));
                s.bar("REEL", reel, 100, Pg.GREEN, String.format(Locale.ROOT, "%.0f kg of %.0f", reelKg, ROLL_KG));
                s.button("vup", "STOCK VLV +", Pg.BLUE).button("vdn", "STOCK VLV -", Pg.BLUE).button("k_qcs", "QCS AUTO", Pg.GREEN).button("s_gsm", "GSM SP", Pg.PURPLE).button("s_stm", "STEAM", Pg.RED);
            }
            default -> {
                s.box(1, 4, 12, 12, Pg.GREY, "FIBRE", "z_0");
                s.box(1, 22, 12, 12, stock < 20 ? Pg.AMBER : Pg.BLUE, "PULPER " + f0(stock), "s_ref");
                s.pipe(13, 28, 18, 28, Pg.CYAN, run);
                s.box(18, 22, 10, 12, formation < 0.6 ? Pg.AMBER : Pg.BLUE, "HEADBOX", "s_jw");
                s.box(28, 30, 22, 6, web ? Pg.GREEN : Pg.RED, "WIRE", "s_jw");
                s.box(50, 26, 10, 10, Pg.GREY, "PRESS", "s_nip");
                s.box(60, 20, 22, 16, moisture > 10 ? Pg.AMBER : Pg.RED, "DRYERS " + sv("s_stm", STEAM) + "BAR", "s_stm");
                s.box(82, 24, 8, 10, Pg.GREY, "CAL", "");
                s.box(90, 20, 9, 16, reel > 90 ? Pg.AMBER : Pg.GREEN, "REEL", "turnup");
                s.box(84, 40, 15, 9, full(1) ? Pg.RED : Pg.GREEN, "STORE", "z_1");
                s.pipe(28, 36, 6, 36, Pg.GREY, broke > 0);
                s.bar("SPEED", run && web ? spd() : 0, 1300, Pg.BLUE, (run && web ? spd() : 0) + " m/min");
                s.bar("WATER", tanks[0].getFluidAmount(), tanks[0].getCapacity(), tanks[0].getFluidAmount() < 400 ? Pg.RED : Pg.CYAN, tanks[0].getFluidAmount() + " mB");
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("thread", "THREAD", Pg.BLUE).button("reset", "RESET", Pg.BLUE).button("ack", "ACK", Pg.AMBER)
                        .button("s_spd", "SPEED", Pg.PURPLE).button("s_jw", "JET/WIRE", Pg.PURPLE).button("s_nip", "NIP", Pg.PURPLE).button("k_tu", "AUTO TURNUP", Pg.GREEN).button("s_sht", "SHEETER", Pg.PURPLE);
            }
        }
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("vup") || id.equals("vdn")) {
            if (!live()) return "§cNo power";
            if (key("k_qcs")) return "§7The QCS has the stock valve - switch it to MANUAL";
            valve = clamp(valve + (id.equals("vup") ? 0.05 : -0.05), 0.05, 1);
            return String.format(Locale.ROOT, "§7Stock valve %.0f %%", valve * 100);
        }
        return super.controlPress(id, p);
    }

    @Override
    protected void store8(NBTTagCompound t) {
        t.setDouble("stock", stock); t.setDouble("valve", valve); t.setDouble("reelKg", reelKg); t.setDouble("broke", broke); t.setDouble("water", waterUse); t.setDouble("pulp", pulpAcc);
        t.setBoolean("web", web); t.setLong("rolls", rolls); t.setLong("breaks", breaks);
    }

    @Override
    protected void restore8(NBTTagCompound t) {
        stock = t.getDouble("stock"); valve = t.hasKey("valve") ? t.getDouble("valve") : 0.5; reelKg = t.getDouble("reelKg"); broke = t.getDouble("broke"); waterUse = t.getDouble("water");
        pulpAcc = t.getDouble("pulp"); web = t.getBoolean("web"); rolls = t.getLong("rolls"); breaks = t.getLong("breaks");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double g = basis(3.2, 600);
        if (Math.abs(g - 80) > 1) bad.add("basis weight arithmetic: " + g);
        double m = reelMoisture(0.45, 3, 600, 80);
        if (m < 4 || m > 10) bad.add("design point (45 % press dry, 3 bar, 600 m/min, 80 gsm) should reel at 4-10 % moisture, got " + m);
        if (reelMoisture(0.40, 1, 1200, 120) < 12) bad.add("low steam at full speed should reel wet");
        if (reelMoisture(0.50, 6, 300, 60) > 4) bad.add("max steam at crawl should over-dry");
        return bad;
    }
}
