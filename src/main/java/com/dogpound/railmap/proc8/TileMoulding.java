package com.dogpound.railmap.proc8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Plastics Moulding Shop (batch 8 C #13): a 300 t injection moulding machine and a 110 mm pipe extrusion line on one
 * barrel (MODE selector).
 * <ul>
 *   <li>BARREL: four heater zones (feed -> nozzle) follow the profile setpoint; the screw adds shear heat with rpm;
 *   melt left sitting hot degrades (PURGE it). The hopper dryer takes the moisture out of the resin (wet = splay);</li>
 *   <li>INJECTION: the cycle really runs - CLAMP CLOSE, INJECT, HOLD, COOL (screw recovery), OPEN + EJECT. Each shot is
 *   judged: injection pressure vs. what the melt needs (SHORT SHOT), clamp tonnage vs. projected area x cavity
 *   pressure (FLASH), hold time (SINK MARKS), cooling + mould temperature (WARP - chilled water!), melt over 260 C
 *   (BURN), wet resin (SPLAY). Rejects are reground back into the hopper (80 %);</li>
 *   <li>EXTRUSION: screw rpm = kg/h; haul-off speed sets the wall thickness of the 110 mm pipe -> SDR, checked against
 *   the selected class (+-8 %); the vacuum sizing tank needs water. A 6 m length is cut into a Plastic Pipe.</li>
 * </ul>
 * Resin = Plastic Pellets from the Chemical Reactor (or any mod's plastic / rubber). 12 V + 480 V 3φ.
 */
public class TileMoulding extends Plant8 {
    static final int[] BZ = {180, 200, 220, 240, 260}, RPM = {40, 80, 120, 160}, IP = {600, 900, 1200, 1500}, HOLD = {1, 2, 4, 6}, COOL = {5, 10, 15, 20}, CLAMP = {100, 200, 300}, SDR = {11, 17, 21, 26};
    static final double[] HOFF = {1, 2, 4, 6, 8};
    static final String[] MODE = {"INJECTION", "EXTRUSION"}, MOULD = {"HOUSING", "GEAR X4"}, PHASE = {"IDLE", "CLOSE", "INJECT", "HOLD", "COOL", "EJECT"};
    /** shot weight (g), projected area (cm2), base fill pressure (bar), hold needed (s), cool needed dry / with chilled water (s), parts a shot */
    static final double[][] PART = {{180, 200, 900, 4, 15, 10, 1}, {160, 48, 700, 2, 10, 5, 4}};
    static final double PELLET_G = 100, PIPE_M = 6, OD = 110;

    double[] z = {25, 25, 25, 25};
    double melt = 25, wetness = 0.2, degr, mouldT = 25, resinG, regrindG, pipeM, wall, lastRequired;
    int phase, phaseT;
    long shots;
    String lastDefect = "", colour = "NATURAL";

    public TileMoulding() {
        super(180, new String[]{"RESIN HOPPER", "MASTERBATCH", "PARTS BIN"}, new int[]{27, 9, 27}, new int[]{8000}, Elec.Level.AC480);
    }

    @Override protected String label() { return "MOULDING SHOP"; }
    @Override protected int productStore() { return 2; }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? resin(s) : k == 1 && ore(s, "dye"); }
    @Override protected boolean fluidOk(FluidStack f) { return f.getFluid() == FluidRegistry.WATER; }
    static boolean resin(ItemStack s) { return ItemProc8.is(s, ItemProc8.P.PELLETS) || ore(s, "itemPlastic", "sheetPlastic", "dustPlastic", "itemRubber", "plastic"); }

    int mode() { return Math.floorMod(ctl.get("s_mode"), 2); }
    int mould() { return Math.floorMod(ctl.get("s_mould"), 2); }

    /** bar the melt needs to fill the mould */
    static double fillNeed(int mould, double meltC) { return PART[mould][2] + (230 - meltC) * (mould == 0 ? 15 : 12); }
    /** clamp tonnes the shot needs (cavity pressure ~45 % of injection) */
    static double clampNeed(int mould, double injBar) { return PART[mould][1] * injBar * 0.45 / 1000; }
    /** pipe wall (mm) from output (g/s) and haul-off (m/min) on a 110 mm pipe */
    static double wall(double gps, double mpm) { return mpm <= 0 ? 0 : gps * 60 / 1000 / mpm / (Math.PI * OD / 1000 * 0.001 * 950); }

    /** judge one shot: "" = good, else the defect */
    static String judge(int mould, double meltC, double wet, double degraded, int ip, int clampT, int hold, int cool, boolean water, double mouldC) {
        if (meltC > 260 || degraded > 1) return "BURN MARKS";
        if (meltC < 195 || ip < fillNeed(mould, meltC)) return "SHORT SHOT";
        if (clampT < clampNeed(mould, ip)) return "FLASH";
        if (hold < PART[mould][3]) return "SINK MARKS";
        if (cool < (water ? PART[mould][5] : PART[mould][4]) || mouldC > 85) return "WARP";
        if (wet > 0.1) return "SPLAY";
        return "";
    }

    boolean feedResin(double g) {
        while (resinG < g) {
            if (regrindG >= PELLET_G) { regrindG -= PELLET_G; resinG += PELLET_G; continue; }
            if (!take(0, TileMoulding::resin, 1)) return false;
            resinG += PELLET_G;
        }
        resinG -= g;
        return true;
    }

    @Override
    protected void process(boolean on) {
        boolean lv = live();
        boolean heat = key("k_heat") && lv;
        int sp = sv("s_bz", BZ);
        double[] zs = {sp - 30, sp - 15, sp, sp + 5};
        for (int i = 0; i < 4; i++) z[i] = lag(z[i], heat ? 25 + (zs[i] - 25) * Math.min(1, share * 1.05) : 25, 15);
        int rpm = sv("s_rpm", RPM);
        melt = (z[2] + z[3]) / 2 + (on ? rpm * 0.08 : 0);
        wetness = key("k_dry") && lv ? Math.max(0.02, wetness - 0.01) : Math.min(0.3, wetness + 0.0005);
        boolean water = tanks[0].getFluidAmount() >= 10;
        double mult = Proc8Config.speed * share;
        if (heat && melt > 150 && !(on && phase > 0) && !(on && mode() == 1)) degr += melt > 240 ? 0.004 : 0.0015;   // melt sitting in a hot barrel
        // chiller + mould
        if (water && lv) { tanks[0].drain(on ? 5 : 1, true); mouldT = lag(mouldT, 45, 12); } else mouldT = lag(mouldT, on ? 110 : 25, 60);
        // masterbatch colour (one dye per 32 shots)
        ItemStack dye = first(1, x -> ore(x, "dye"));
        colour = dye.isEmpty() ? "NATURAL" : dye.getDisplayName().toUpperCase(Locale.ROOT).replace(" DYE", "");
        double gps = rpm * 0.35 * mult;
        if (!on || melt < 150) { if (phase != 0 && !on) phase = 0; }
        else if (mode() == 0) injection(rpm, water, mult);
        else extrusion(gps, water);
        load = clamp((heat ? 0.25 : 0) + (on ? 0.4 * rpm / 160 : 0) + (on && phase == 2 ? 0.3 : 0), 0, 1);
        spin("sc", on ? (mode() == 0 ? (phase == 4 ? rpm * 1.0 : 0) : rpm * 1.0) : 0);
        spin("ho", on && mode() == 1 ? HOFF[Math.floorMod(ctl.get("s_hoff"), 5)] * 20 : 0);
        tA.add((float) melt); tB.add((float) mouldT); tC.add((float) (mode() == 0 ? (phase == 2 ? sv("s_ip", IP) : 0) / 10.0 : wall * 10)); tD.add((float) (made + scrap > 0 ? 100.0 * made / (made + scrap) : 100));
        boolean resLow = count(0, TileMoulding::resin) < 4;
        alarm("hot", lv && mouldT > 85, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "MOULD HOT " + f0(mouldT) + " C at " + tag() + " - chilled water (pipe water in)");
        alarm("res", lv && on && resLow, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "MOULDING RESIN LOW at " + tag() + " - Plastic Pellets into the hopper");
        alarm("deg", lv && degr > 0.7, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BARREL MELT DEGRADING at " + tag() + " - PURGE it");
        put("htl", heat); put("dryl", lv && key("k_dry")); put("wetl", lv && wetness > 0.1); put("cll", lv && phase >= 1 && phase <= 4); put("injl", lv && phase == 2); put("hdl", lv && phase == 3);
        put("cooll", lv && phase == 4); put("ejl", lv && phase == 5); put("mhl", lv && mouldT > 85); put("resl", lv && resLow); put("vacl", lv && water); put("degl", lv && degr > 0.7);
        for (String d : new String[]{"SHORT SHOT", "FLASH", "SINK MARKS", "WARP", "BURN MARKS", "SPLAY", "OUT OF TOL"}) put("d_" + d.substring(0, 2).toLowerCase(Locale.ROOT), lv && lastDefect.equals(d));
        for (int i = 0; i < 4; i++) put("g_z" + (i + 1), (int) z[i]);
        put("g_mt", (int) mouldT); put("g_ip", lv && phase == 2 ? sv("s_ip", IP) : lv && phase == 3 ? sv("s_ip", IP) / 2 : 0); put("g_rpm", on ? rpm : 0); put("g_wall", (int) Math.round(wall * 10));
        text("melt", "MELT " + f0(melt) + " C");
        text("cyc", mode() == 0 ? PHASE[phase] + " " + phaseT + "S" : String.format(Locale.ROOT, "%.1f M", pipeM));
        text("shot", mode() == 0 ? "SHOT " + shots : String.format(Locale.ROOT, "%.0f KG/H", gps * 3.6));
        text("def", lastDefect.isEmpty() ? "GOOD" : lastDefect);
        text("sdr", mode() == 1 ? String.format(Locale.ROOT, "WALL %.1f SDR %.0f", wall, wall > 0 ? OD / wall : 0) : MOULD[mould()]);
        text("mode", MODE[mode()]);
    }

    void injection(int rpm, boolean water, double mult) {
        int hold = sv("s_hold", HOLD), cool = sv("s_cool", COOL);
        double shotG = PART[mould()][0];
        int recovery = (int) Math.ceil(shotG / (rpm * 0.35 * Math.max(0.1, mult)));
        if (phase == 0) { phase = 1; phaseT = 0; }
        phaseT++;
        int len = switch (phase) { case 1 -> 1; case 2 -> 1; case 3 -> hold; case 4 -> Math.max(cool, recovery); default -> 1; };
        if (phaseT < len) return;
        phaseT = 0;
        if (phase == 2 && !feedResin(shotG)) { phase = 0; tripOut("RESIN HOPPER EMPTY - no shot"); return; }
        if (phase == 5) {
            shots++;
            lastRequired = fillNeed(mould(), melt);
            String d = judge(mould(), melt, wetness, degr, sv("s_ip", IP), sv("s_clamp", CLAMP), hold, cool, tanks[0].getFluidAmount() >= 10, mouldT);
            lastDefect = d;
            mouldT += 3;
            degr = Math.max(0, degr - 0.25);
            if (shots % 32 == 0) take(1, x -> ore(x, "dye"), 1);
            int n = (int) PART[mould()][6];
            ItemStack part = ItemProc8.make(mould() == 0 ? ItemProc8.P.HOUSING : ItemProc8.P.GEAR, n);
            if (d.isEmpty() && give(2, part)) made += n;
            else { scrap += n; regrindG += shotG * 0.8; if (d.isEmpty()) lastDefect = "BIN FULL"; }
            phase = 1;
            return;
        }
        phase++;
    }

    void extrusion(double gps, boolean water) {
        phase = 0;
        double hoff = HOFF[Math.floorMod(ctl.get("s_hoff"), 5)];
        if (!feedResin(gps)) { tripOut("RESIN HOPPER EMPTY - the extruder starved"); return; }
        wall = wall(gps, hoff);
        double want = OD / sv("s_sdr", SDR);
        pipeM += hoff / 60.0 * Proc8Config.speed;
        if (pipeM >= PIPE_M) {
            pipeM -= PIPE_M;
            String d = melt > 235 || degr > 1 ? "BURN MARKS" : melt < 185 ? "SHORT SHOT" : !water ? "WARP" : Math.abs(wall - want) / want > 0.08 ? "OUT OF TOL" : wetness > 0.1 ? "SPLAY" : "";
            lastDefect = d;
            if (d.isEmpty() && give(2, ItemProc8.make(ItemProc8.P.PIPE, 1))) made++;
            else { scrap++; regrindG += gps * PIPE_M / hoff * 60 * 0.8; }
        }
    }

    @Override protected String permissive() { return melt < 180 ? "Barrel " + f0(melt) + " C - HEATERS on and wait for the melt (180 C+)" : null; }

    @Override
    protected String act(String id, EntityPlayer p) {
        if (!id.equals("purge")) return null;
        if (melt < 150) return "§cThe barrel is cold - nothing to purge";
        if (!feedResin(PELLET_G)) return "§cNo resin to purge with";
        degr = 0; scrap++;
        event("barrel purged (" + who(p) + ")");
        return "§aBarrel purged - fresh melt";
    }

    @Override protected String headline() { return MODE[mode()] + String.format(Locale.ROOT, " · melt %.0f C · mould %.0f C · %s", melt, mouldT, lastDefect.isEmpty() ? "last part GOOD" : "last: " + lastDefect); }
    @Override protected String[] tabs() { return new String[]{"MIMIC", "TREND", "SETUP"}; }

    @Override
    protected void page(Pg s, int page) {
        switch (page) {
            case 1 -> {
                s.pen("MELT C", 0xFF6040, 150, 300, sv("s_bz", BZ), tA.get()).pen("MOULD C", 0x60C0FF, 0, 120, 45, tB.get()).pen(mode() == 0 ? "INJ BAR/10" : "WALL MMx10", 0xFFB020, 0, 160, Double.NaN, tC.get())
                        .pen("YIELD %", 0x60FF60, 0, 100, Double.NaN, tD.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Shots §f%d §7· good §a%d §7· rejected §c%d §7· regrind §f%.0f g §7· colour §f%s", shots, made, scrap, regrindG, colour));
            }
            case 2 -> {
                int m = mould();
                if (mode() == 0) {
                    double need = fillNeed(m, melt), cl = clampNeed(m, sv("s_ip", IP));
                    s.bar("INJ PRESS", sv("s_ip", IP), 1600, sv("s_ip", IP) < need ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%d bar (needs %.0f)", sv("s_ip", IP), need));
                    s.bar("CLAMP", sv("s_clamp", CLAMP), 300, sv("s_clamp", CLAMP) < cl ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%d t (needs %.0f)", sv("s_clamp", CLAMP), cl));
                    s.bar("HOLD", sv("s_hold", HOLD), 6, sv("s_hold", HOLD) < PART[m][3] ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%d s (needs %.0f)", sv("s_hold", HOLD), PART[m][3]));
                    s.bar("COOL", sv("s_cool", COOL), 20, Pg.BLUE, String.format(Locale.ROOT, "%d s (needs %.0f, %.0f with chilled water)", sv("s_cool", COOL), PART[m][4], PART[m][5]));
                    s.line(String.format(Locale.ROOT, "§7Mould §f%s §7· shot %.0f g · projected %.0f cm2 · cycle about §f%d s", MOULD[m], PART[m][0], PART[m][1], 3 + sv("s_hold", HOLD) + Math.max(sv("s_cool", COOL), (int) Math.ceil(PART[m][0] / (sv("s_rpm", RPM) * 0.35)))));
                } else {
                    double want = OD / sv("s_sdr", SDR);
                    s.bar("WALL", wall, 15, Math.abs(wall - want) / want > 0.08 ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%.2f mm (SDR %d wants %.2f)", wall, sv("s_sdr", SDR), want));
                    s.bar("OUTPUT", sv("s_rpm", RPM) * 0.35 * 3.6, 220, Pg.BLUE, String.format(Locale.ROOT, "%.0f kg/h", sv("s_rpm", RPM) * 0.35 * 3.6));
                    s.bar("HAUL-OFF", HOFF[Math.floorMod(ctl.get("s_hoff"), 5)], 8, Pg.CYAN, HOFF[Math.floorMod(ctl.get("s_hoff"), 5)] + " m/min");
                    s.bar("LENGTH", pipeM, PIPE_M, Pg.GREEN, String.format(Locale.ROOT, "%.1f / 6 m", pipeM));
                }
                for (int i = 0; i < 4; i++) s.bar("ZONE " + (i + 1), z[i], 300, Pg.RED, f0(z[i]) + " C");
                s.bar("RESIN H2O", wetness * 100, 30, wetness > 0.1 ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%.2f %%", wetness));
                s.bar("DEGRADED", degr * 100, 100, degr > 0.7 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.0f %%", degr * 100));
                s.button("s_ip", "INJ PRESS", Pg.PURPLE).button("s_clamp", "CLAMP", Pg.PURPLE).button("s_hold", "HOLD", Pg.PURPLE).button("s_cool", "COOL", Pg.PURPLE).button("s_mould", "MOULD", Pg.PURPLE)
                        .button("s_hoff", "HAUL-OFF", Pg.PURPLE).button("s_sdr", "SDR", Pg.PURPLE).button("s_rpm", "SCREW RPM", Pg.PURPLE).button("purge", "PURGE", Pg.AMBER).button("k_dry", "DRYER", Pg.CYAN);
            }
            default -> {
                s.box(1, 2, 14, 12, count(0, TileMoulding::resin) < 4 ? Pg.AMBER : Pg.GREY, "HOPPER " + count(0, TileMoulding::resin), "z_0");
                s.box(1, 16, 14, 8, key("k_dry") ? Pg.GREEN : Pg.GREY, "DRYER", "k_dry");
                s.pipe(8, 24, 8, 30, Pg.GREY, run);
                s.box(1, 30, 40, 10, key("k_heat") ? Pg.RED : Pg.GREY, "BARREL " + f0(melt) + "C", "k_heat");
                s.pipe(41, 35, 46, 35, Pg.AMBER, run);
                if (mode() == 0) {
                    s.box(46, 24, 20, 22, phase >= 1 && phase <= 4 ? Pg.BLUE : Pg.GREY, "MOULD " + f0(mouldT) + "C", "s_mould");
                    s.box(66, 24, 14, 22, Pg.GREY, "CLAMP " + sv("s_clamp", CLAMP) + "T", "s_clamp");
                    s.box(46, 6, 34, 12, lastDefect.isEmpty() ? Pg.GREEN : Pg.RED, PHASE[phase] + " " + (lastDefect.isEmpty() ? "GOOD" : lastDefect), "");
                } else {
                    s.box(46, 30, 14, 10, Pg.AMBER, "DIE", "s_sdr");
                    s.box(60, 28, 16, 14, tanks[0].getFluidAmount() >= 10 ? Pg.CYAN : Pg.RED, "VAC TANK", "");
                    s.box(76, 28, 12, 14, Pg.GREY, "HAUL-OFF", "s_hoff");
                    s.pipe(60, 35, 90, 35, Pg.GREY, run);
                    s.box(46, 6, 34, 12, lastDefect.isEmpty() ? Pg.GREEN : Pg.RED, String.format(Locale.ROOT, "WALL %.1f %s", wall, lastDefect.isEmpty() ? "OK" : lastDefect), "");
                }
                s.box(84, 2, 15, 12, full(2) ? Pg.RED : Pg.GREEN, "BIN", "z_2");
                s.box(84, 16, 15, 8, Pg.GREY, colour.length() > 8 ? colour.substring(0, 8) : colour, "z_1");
                s.bar("MELT", melt, 300, melt > 260 ? Pg.RED : melt < 195 ? Pg.AMBER : Pg.GREEN, f0(melt) + " C");
                s.bar("MOULD", mouldT, 120, mouldT > 85 ? Pg.RED : Pg.GREEN, f0(mouldT) + " C · chiller " + (tanks[0].getFluidAmount() >= 10 ? "ON" : "NO WATER"));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("reset", "RESET", Pg.BLUE).button("ack", "ACK", Pg.AMBER).button("purge", "PURGE", Pg.GREY)
                        .button("s_mode", "MODE", Pg.PURPLE).button("k_heat", "HEATERS", Pg.RED).button("s_bz", "BARREL SP", Pg.PURPLE).button("s_rpm", "SCREW RPM", Pg.PURPLE).button("k_dry", "DRYER", Pg.CYAN);
            }
        }
    }

    @Override
    protected void store8(NBTTagCompound t) {
        for (int i = 0; i < 4; i++) t.setDouble("z" + i, z[i]);
        t.setDouble("wet", wetness); t.setDouble("degr", degr); t.setDouble("mouldT", mouldT); t.setDouble("resinG", resinG); t.setDouble("regrind", regrindG); t.setDouble("pipeM", pipeM);
        t.setInteger("phase", phase); t.setInteger("phaseT", phaseT); t.setLong("shots", shots); t.setString("def", lastDefect);
    }

    @Override
    protected void restore8(NBTTagCompound t) {
        for (int i = 0; i < 4; i++) z[i] = t.hasKey("z" + i) ? t.getDouble("z" + i) : 25;
        wetness = t.hasKey("wet") ? t.getDouble("wet") : 0.2; degr = t.getDouble("degr"); mouldT = t.hasKey("mouldT") ? t.getDouble("mouldT") : 25; resinG = t.getDouble("resinG");
        regrindG = t.getDouble("regrind"); pipeM = t.getDouble("pipeM"); phase = t.getInteger("phase"); phaseT = t.getInteger("phaseT"); shots = t.getLong("shots"); lastDefect = t.getString("def");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (!judge(0, 230, 0.02, 0, 1200, 200, 4, 15, true, 45).isEmpty()) bad.add("a housing at the design point is not good: " + judge(0, 230, 0.02, 0, 1200, 200, 4, 15, true, 45));
        if (!judge(0, 230, 0.02, 0, 1200, 100, 4, 15, true, 45).equals("FLASH")) bad.add("100 t on a housing at 1200 bar should flash");
        if (!judge(0, 205, 0.02, 0, 900, 300, 4, 15, true, 45).equals("SHORT SHOT")) bad.add("cold melt at 900 bar should short-shot");
        if (!judge(1, 230, 0.02, 0, 900, 100, 2, 5, true, 45).isEmpty()) bad.add("gears with chilled water at 5 s should be good");
        if (!judge(1, 230, 0.02, 0, 900, 100, 2, 5, false, 45).equals("WARP")) bad.add("gears without chilled water at 5 s should warp");
        if (!judge(0, 230, 0.2, 0, 1200, 200, 4, 15, true, 45).equals("SPLAY")) bad.add("wet resin should splay");
        double w = wall(160 * 0.35, 2);
        if (w < 4.5 || w > 6) bad.add("160 rpm at 2 m/min should make about SDR 21 (5.2 mm), got " + w);
        return bad;
    }
}
