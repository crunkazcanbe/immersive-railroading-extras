package com.dogpound.railmap.env7;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 J commands (list = every one loaded with its state; selftest = the physics and the tables):
 * /irextras floodbarrier [list|find|selftest]     find = every desk links the flood gates within 48 blocks
 * /irextras slope        [list|selftest]
 * /irextras windpark     [list|find|selftest]
 * /irextras noisemon     [list|selftest]
 * /irextras watertreat   [list|selftest]
 * /irextras env7 selftest                          all five
 */
public final class Env7Command {
    private Env7Command() {}

    static final List<String> NAMES = Arrays.asList("floodbarrier", "slope", "windpark", "noisemon", "watertreat", "env7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (c.equals("env7")) { for (String n : NAMES) if (!n.equals("env7")) run(w, s, n, "selftest"); return true; }
            run(w, s, c, sub);
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    static <T> List<T> tiles(World w, Class<T> k) {
        List<T> l = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) if (k.isInstance(t) && !t.isInvalid()) l.add(k.cast(t));
        return l;
    }

    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§c" + what + " FAIL: " + b);
    }

    static void list(World w, ICommandSender s, Class<? extends com.dogpound.railmap.power7.P7Tile> k, String title) {
        List<? extends com.dogpound.railmap.power7.P7Tile> l = tiles(w, k);
        say(s, "§6" + title + ": §f" + l.size());
        for (com.dogpound.railmap.power7.P7Tile t : l) say(s, "§f" + t.getPos().getX() + " " + t.getPos().getY() + " " + t.getPos().getZ() + " §7" + t.gearState());
    }

    static void run(World w, ICommandSender s, String c, String sub) {
        boolean st = sub.equals("selftest");
        switch (c) {
            case "floodbarrier" -> {
                if (st) pass(s, "Flood barrier", floodTest());
                else if (sub.equals("find")) for (TileFloodDesk t : tiles(w, TileFloodDesk.class)) say(s, "§7" + t.getPos() + ": " + t.find() + " gate(s)");
                else list(w, s, TileFloodDesk.class, "Flood barrier desks");
            }
            case "slope" -> { if (st) pass(s, "Slope console", slopeTest()); else list(w, s, TileSlopeConsole.class, "Slope consoles"); }
            case "windpark" -> {
                if (st) pass(s, "Wind park", windTest());
                else if (sub.equals("find")) for (TileWindPark t : tiles(w, TileWindPark.class)) say(s, "§7" + t.getPos() + ": " + t.find() + " turbine(s)");
                else list(w, s, TileWindPark.class, "Wind park desks");
            }
            case "noisemon" -> { if (st) pass(s, "Noise station", noiseTest()); else list(w, s, TileNoiseStation.class, "Noise stations"); }
            default -> { if (st) pass(s, "Water treatment", waterTest()); else list(w, s, TileWaterPlant.class, "Water treatment desks"); }
        }
    }

    static String f(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    // ---- self-tests ---------------------------------------------------------------------------------------------------
    static List<String> floodTest() {
        List<String> bad = new ArrayList<>();
        if (TileFloodDesk.surgeRate(3) <= 0 || TileFloodDesk.surgeRate(0) >= 0) bad.add("the river must rise in a storm and fall when dry");
        double t = 0; int secs = 0; while (t < 1.0 && secs < 3600) { t += TileFloodDesk.surgeRate(3); secs++; }
        if (secs < 300 || secs > 900) bad.add("a storm raises the river 1 m in " + secs + " s (want 5-15 min)");
        if (TileFloodDesk.weir(0.15) != 0) bad.add("water at the sill pours over");
        if (Math.abs(TileFloodDesk.weir(1.15) - 2.5) > 1e-9) bad.add("weir at 1 m head " + f(TileFloodDesk.weir(1.15)));
        if (TileFloodDesk.weir(2.15) / TileFloodDesk.weir(1.15) < 2.7) bad.add("weir flow not ~ h^1.5");
        if (TileFloodDesk.levelOf(0, 0.5, 0) != 0 || TileFloodDesk.levelOf(0.35, 0.5, 0) != 1 || TileFloodDesk.levelOf(0.5, 0.5, 0) != 2 || TileFloodDesk.levelOf(0, 0.5, 160) != 2 || TileFloodDesk.levelOf(0, 0.5, 300) != 3)
            bad.add("level ladder NORMAL / ALERT / ALARM / FLOOD");
        if (TileFloodDesk.CLOSE_AT.length != 4) bad.add("CLOSE AT table");
        // three pumps beat the inflow of one gate at 1 m head
        if (3 * TileFloodDesk.PUMP_MM_S < TileFloodDesk.weir(1.0) * 0.5) bad.add("pumps far too weak for one leaky gate");
        return bad;
    }

    static List<String> slopeTest() {
        List<String> bad = new ArrayList<>();
        double dry = TileSlopeConsole.fos(26.565, 0, 0), wet45 = TileSlopeConsole.fos(45, 0, 1), clay = TileSlopeConsole.fos(45, 2, 1);
        if (dry < 1.3) bad.add("a dry 1:2 soil cutting is not green (FoS " + f(dry) + ")");
        if (wet45 >= 1.3) bad.add("a saturated 45° soil cutting is still green (FoS " + f(wet45) + ")");
        if (clay >= 1.0) bad.add("a saturated 45° clay cutting does not fail (FoS " + f(clay) + ")");
        if (TileSlopeConsole.fos(45, 2, 1, true) < 1.3) bad.add("soil nails do not save the wet clay cutting");
        if (TileSlopeConsole.fos(3, 0, 1) < 9) bad.add("flat ground has a factor of safety");
        if (TileSlopeConsole.fos(45, 3, 1) < 1.3) bad.add("wet 45° rock fails (FoS " + f(TileSlopeConsole.fos(45, 3, 1)) + ")");
        if (TileSlopeConsole.fos(35, 1, 0) >= TileSlopeConsole.fos(30, 1, 0)) bad.add("steeper sand is not less safe");
        // hand-worked: SOIL 26.565° (1:2), m 0: 12/(19*1.5*0.4472*0.8944) + tan28/0.5 = 1.0526 + 1.0634
        if (Math.abs(dry - 2.116) > 0.01) bad.add("infinite-slope formula: " + f(dry) + " (2.116)");
        if (TileSlopeConsole.creep(1.3) != 0 || Math.abs(TileSlopeConsole.creep(1.0) - 40) > 1e-9) bad.add("creep curve");
        double m = 0; for (int i = 0; i < 100; i++) m = Math.min(1, m + TileSlopeConsole.soak(3, m, false));
        if (m < 0.99) bad.add("a storm does not saturate a slope in 100 steps (" + f(m) + ")");
        double md = 0; for (int i = 0; i < 100; i++) md = Math.min(1, md + TileSlopeConsole.soak(2, md, true));
        if (md > 0.6) bad.add("counterfort drains don't lower the water table (" + f(md) + ")");
        if (TileSlopeConsole.soak(0, 0.5, false) >= 0) bad.add("a dry spell does not drain the slope");
        if (TileSlopeConsole.tarp(2, 0, 10, false) != 0 || TileSlopeConsole.tarp(1.2, 0, 10, false) != 1 || TileSlopeConsole.tarp(1.05, 0, 10, false) != 2 || TileSlopeConsole.tarp(2, 12, 10, false) != 2 || TileSlopeConsole.tarp(2, 0, 10, true) != 3)
            bad.add("TARP GREEN / AMBER / RED / FAILED");
        return bad;
    }

    static List<String> windTest() {
        List<String> bad = new ArrayList<>();
        if (Math.abs(TileWindPark.angDiff(10, 350) - 20) > 1e-9 || Math.abs(TileWindPark.angDiff(350, 10) + 20) > 1e-9) bad.add("yaw error wraps wrong");
        if (TileWindPark.pitchFor(8, true) != 0 || TileWindPark.pitchFor(5, false) != 90 || Math.abs(TileWindPark.pitchFor(20, true) - 17.6) > 1e-9 || TileWindPark.pitchFor(40, true) != 25) bad.add("pitch schedule");
        double a = TileWindPark.vibFor(15, 0, 0, 0.2, 10, true), b = TileWindPark.vibFor(15, 30, 0, 0.2, 10, true), c = TileWindPark.vibFor(15, 0, 3, 0.2, 10, true);
        if (b <= a || c <= a) bad.add("yaw error / ice do not raise vibration");
        if (a > 4.5) bad.add(String.format(Locale.ROOT, "a healthy turbine at 15 rpm vibrates %.1f mm/s", a));
        if (TileWindPark.vibFor(15, 0, 5, 1, 10, true) < 7.1) bad.add("5 mm of ice does not trip a turbine");
        for (long p = 1; p < 200; p += 7) { double i = TileWindPark.imbalance(p); if (i < 0 || i > 1) { bad.add("imbalance out of 0..1"); break; } }
        if (TileWindPark.STORM_V.length != 4 || TileWindPark.CAP.length != 4) bad.add("selector tables");
        return bad;
    }

    static List<String> noiseTest() {
        List<String> bad = new ArrayList<>();
        if (Math.abs(TileNoiseStation.vehicleDb(50, 25, false, false) - 65) > 1e-9) bad.add("a wagon at 50 km/h, 25 m is not 65 dB");
        if (Math.abs(TileNoiseStation.vehicleDb(50, 25, false, false) - TileNoiseStation.vehicleDb(50, 50, false, false) - 6.02) > 0.01) bad.add("not 6 dB per doubled distance");
        if (Math.abs(TileNoiseStation.vehicleDb(100, 25, false, false) - 65 - 9.03) > 0.01) bad.add("rolling noise not 30 log v");
        if (TileNoiseStation.vehicleDb(50, 25, true, true) <= TileNoiseStation.vehicleDb(50, 25, true, false)) bad.add("a diesel is not louder than an electric");
        if (Math.abs(TileNoiseStation.dbSum(60, 60) - 63.01) > 0.01) bad.add("dB addition");
        if (TileNoiseStation.speedFor(100, 86, 80, 0, 999) != 60) bad.add("6 dB over at 100 km/h should ask 60 km/h, got " + TileNoiseStation.speedFor(100, 86, 80, 0, 999));
        if (TileNoiseStation.speedFor(80, 0, 999, 2, 1) != 40) bad.add("double the PPV limit should halve the speed");
        if (TileNoiseStation.speedFor(30, 100, 60, 0, 999) != 20) bad.add("the asked speed never goes under 20 km/h");
        if (Math.abs(TileNoiseStation.ppv(50, 10, false) / TileNoiseStation.ppv(50, 40, false) - 8) > 1e-6) bad.add("PPV not distance^-1.5");
        return bad;
    }

    static List<String> waterTest() {
        List<String> bad = new ArrayList<>();
        double ntu = 8, opt = 5 + 0.6 * ntu;
        if (TileWaterPlant.removal(ntu, opt) < 0.94) bad.add("the right dose does not clarify");
        if (TileWaterPlant.removal(ntu, 0) > 0.5 || TileWaterPlant.removal(ntu, 40) > TileWaterPlant.removal(ntu, opt)) bad.add("under / overdosing works as well as the right dose");
        double out = TileWaterPlant.filterOut(ntu * (1 - TileWaterPlant.removal(ntu, opt)), 1.0);
        if (out > 1.0) bad.add("clean filters after a good dose leave " + f(out) + " NTU");
        if (TileWaterPlant.filterOut(5, 2.5) < 1.0) bad.add("a filter past breakthrough still polishes");
        if (!TileWaterPlant.onSpec(0.3, 7.2, true) || TileWaterPlant.onSpec(0.3, 7.2, false) || TileWaterPlant.onSpec(1.5, 7.2, true) || TileWaterPlant.onSpec(0.3, 6.0, true)) bad.add("spec check (1 NTU, pH 6.5-8.5, UV)");
        if (TileWaterPlant.ph(7.2, 40, 0) >= 7.2 || TileWaterPlant.ph(7.2, 20, 10) <= TileWaterPlant.ph(7.2, 20, 0)) bad.add("coagulant must lower pH, lime raise it");
        // a filter at 400 L/s on 0.5 NTU clarified water reaches the auto backwash in 5-60 min
        double hl = TileWaterPlant.HL_CLEAN; int s = 0; while (hl < TileWaterPlant.HL_AUTO && s < 7200) { hl += 0.5 * 200 * TileWaterPlant.HL_K * 2; s++; }
        if (s < 300 || s > 3600) bad.add("filter run " + s + " s");
        return bad;
    }
}
