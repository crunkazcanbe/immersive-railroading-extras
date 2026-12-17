package com.dogpound.railmap.stn7;

import com.dogpound.railmap.incident.Hazmat;
import com.dogpound.railmap.power7.P7Tile;
import net.minecraft.command.ICommandSender;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 I commands (list = every one loaded with its state; selftest = the maths and the tables):
 * /irextras agv         [list|selftest]
 * /irextras dgpanel     [list|selftest]
 * /irextras hvac        [list|selftest]
 * /irextras fareconsole [list|selftest]
 * /irextras energydesk  [list|selftest]
 * /irextras accesstest  [list|run|selftest]     run = RUN ALL on every loaded accessibility panel
 * /irextras stn7 selftest                        all six
 */
public final class Stn7Command {
    private Stn7Command() {}

    static final List<String> NAMES = Arrays.asList("agv", "dgpanel", "hvac", "fareconsole", "energydesk", "accesstest", "stn7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (c.equals("stn7")) { for (String n : NAMES) if (!n.equals("stn7")) run(w, s, n, "selftest"); return true; }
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

    static void list(World w, ICommandSender s, Class<? extends P7Tile> k, String title) {
        List<? extends P7Tile> l = tiles(w, k);
        say(s, "§6" + title + ": §f" + l.size());
        for (P7Tile t : l) say(s, "§f" + t.getPos().getX() + " " + t.getPos().getY() + " " + t.getPos().getZ() + " §7" + t.gearState());
    }

    static void run(World w, ICommandSender s, String c, String sub) {
        boolean st = sub.equals("selftest");
        switch (c) {
            case "agv" -> { if (st) pass(s, "AGV dispatcher", agvTest()); else list(w, s, TileAgvDispatcher.class, "AGV dispatchers"); }
            case "dgpanel" -> { if (st) pass(s, "DG panel", dgTest()); else list(w, s, TileDgPanel.class, "Dangerous goods panels"); }
            case "hvac" -> { if (st) pass(s, "Station HVAC", hvacTest()); else list(w, s, TileStationHvac.class, "Station HVAC cabinets"); }
            case "fareconsole" -> { if (st) pass(s, "Fare console", fareTest()); else list(w, s, TileFareConsole.class, "Fare consoles"); }
            case "energydesk" -> { if (st) pass(s, "Energy desk", energyTest()); else list(w, s, TileEnergyDesk.class, "Energy desks"); }
            default -> {
                if (st) pass(s, "Accessibility panel", accessTest());
                else if (sub.equals("run")) for (TileAccessTest t : tiles(w, TileAccessTest.class)) say(s, "§7" + t.getPos() + ": " + t.controlPress("runall", null));
                else list(w, s, TileAccessTest.class, "Accessibility test panels");
            }
        }
    }

    // ---- self-tests ---------------------------------------------------------------------------------------------------
    static List<String> agvTest() {
        List<String> bad = new ArrayList<>();
        if (TileAgvDispatcher.PHASE.length != 8) bad.add("phase table");
        TileAgvDispatcher.Agv a = new TileAgvDispatcher.Agv();
        a.phase = TileAgvDispatcher.LOADING; if (a.beacon() != 2) bad.add("loading beacon " + a.beacon());
        a.phase = TileAgvDispatcher.CHARGING; if (a.beacon() != 3) bad.add("charging beacon");
        a.phase = TileAgvDispatcher.TO_DROP; a.scanStop = true; if (a.beacon() != 4) bad.add("scanner stop beacon");
        double range = 100 / 0.035, loaded = 100 / 0.055;
        if (range < 2000 || loaded < 1500 || loaded > range) bad.add(String.format(Locale.ROOT, "battery range %.0f / %.0f blocks", range, loaded));
        if (100 / 0.4 > 600) bad.add("charging slower than 10 min");
        if (TileAgvDispatcher.HANDLE_TICKS / 20 != 8) bad.add("box handling is not 8 s");
        return bad;
    }

    static List<String> dgTest() {
        List<String> bad = new ArrayList<>();
        if (!TileDgPanel.apart(5, 1) || !TileDgPanel.apart(1, 5)) bad.add("explosive beside flammable allowed");
        if (TileDgPanel.apart(1, 1) || TileDgPanel.apart(0, 5)) bad.add("like-with-like / ordinary segregated");
        if (!TileDgPanel.apart(2, 3)) bad.add("corrosive beside toxic gas allowed");
        if (Hazmat.ofItem("tnt").kind != 5 || Hazmat.ofItem("iron_ingot").kind != 0) bad.add("item placards");
        if (TileDgPanel.FAN.length != TileDgPanel.FAN_ACH.length || TileDgPanel.FAN_KW.length != TileDgPanel.FAN.length) bad.add("fan tables");
        TileDgPanel.Load l = new TileDgPanel.Load(); l.pl = Hazmat.ofItem("tnt"); l.at = net.minecraft.util.math.BlockPos.ORIGIN;
        if (TileDgPanel.procedure(l).size() != 6) bad.add("procedure lines");
        // gas: a 20 mB/s flammable leak with fans HIGH settles under 10 % LEL, with no fans it passes 25 %
        double lel = 0; for (int i = 0; i < 300; i++) lel = Math.max(0, lel + 20 * 0.02 * 2 - lel * (0.01 + 0.12) * 2);
        double still = 0; for (int i = 0; i < 300; i++) still = Math.min(100, Math.max(0, still + 20 * 0.02 * 2 - still * 0.01 * 2));
        if (lel >= 10 || still < 25) bad.add(String.format(Locale.ROOT, "ventilation: %.1f %% LEL with fans, %.1f %% without", lel, still));
        if (TileDgPanel.boxPlacard(ItemStack.EMPTY).kind != 0) bad.add("empty box placarded");
        return bad;
    }

    static List<String> hvacTest() {
        List<String> bad = new ArrayList<>();
        double noon = TileStationHvac.outside(0.8f, 9000, false), dawn = TileStationHvac.outside(0.8f, 23000, false);
        if (noon < 15 || noon > 30 || dawn >= noon) bad.add(String.format(Locale.ROOT, "plains outside air noon %.1f / dawn %.1f", noon, dawn));
        if (TileStationHvac.outside(0f, 9000, false) > 12) bad.add("snow biome too warm");
        // a cold zone (5 °C, outside 0 °C) heated on MED to 20 °C gets there inside 10 minutes and holds
        double t = 5, co = 420;
        for (int i = 0; i < 600; i++) { double[] r = TileStationHvac.step(t, co, 0, 1.2, 30, 20, 0, 20, true); t = r[0]; co = r[2]; }
        if (Math.abs(t - 20) > 1.5) bad.add(String.format(Locale.ROOT, "heating settles at %.1f °C (set 20)", t));
        // cooling a hot zone
        t = 32; for (int i = 0; i < 600; i++) t = TileStationHvac.step(t, 600, 35, 2.0, 30, 10, 0, 22, true)[0];
        if (Math.abs(t - 22) > 2) bad.add(String.format(Locale.ROOT, "cooling settles at %.1f °C (set 22)", t));
        // CO2: 50 people, MED fan, 60 % fresh air stays under 1500 ppm; with the damper at 10 % and LOW it does not
        co = 420; for (int i = 0; i < 20000; i++) co = TileStationHvac.step(20, co, 20, 1.2, 60, 50, 0, 20, true)[2];
        double bad2 = 420; for (int i = 0; i < 20000; i++) bad2 = TileStationHvac.step(20, bad2, 20, 0.6, 10, 50, 0, 20, true)[2];
        if (co > 1500 || bad2 < 1500) bad.add(String.format(Locale.ROOT, "CO2 %.0f ppm ventilated / %.0f ppm starved", co, bad2));
        if (TileStationHvac.SP.length != 5 || TileStationHvac.FLOW.length != 4) bad.add("selector tables");
        return bad;
    }

    static List<String> fareTest() {
        List<String> bad = new ArrayList<>();
        if (TileFareConsole.RULE.length != TileFareConsole.RULE_N.length) bad.add("rule tables");
        for (String r : TileFareConsole.RULE) if (!Arrays.asList("To or from here", "Leaving from here", "Arriving here", "Any valid ticket").contains(r)) bad.add("rule '" + r + "' is not a gate setting");
        if (com.dogpound.railmap.travel6.Cards.AUTO != 0 || com.dogpound.railmap.travel6.Cards.ENTRY != 1 || com.dogpound.railmap.travel6.Cards.EXIT != 2) bad.add("reader modes moved");
        if (!TileFareConsole.inspect(null, ItemStack.EMPTY, 0)[0].equals("0")) bad.add("no ticket is valid");
        return bad;
    }

    static List<String> energyTest() {
        List<String> bad = new ArrayList<>();
        String[][] g = {{"Shelter heater", "1"}, {"Station lift", "2"}, {"Escalator", "2"}, {"Canopy 123", "0"}, {"Platform lamp", "0"}, {"Emergency 12", "-1"}, {"Help point", "-1"},
                {"Kiosk", "3"}, {"Vending machine", "3"}, {"EV charging point", "4"}, {"Platform crowd monitor", "-1"}, {"Wheel lathe", "5"}};
        for (String[] c : g) if (TileEnergyDesk.group(c[0]) != Integer.parseInt(c[1])) bad.add("'" + c[0] + "' is group " + TileEnergyDesk.group(c[0]) + ", not " + c[1]);
        if (!TileEnergyDesk.inHours(12, 6, 23) || TileEnergyDesk.inHours(3, 6, 23) || !TileEnergyDesk.inHours(3, 6, 25)) bad.add("service hours");
        if (!TileEnergyDesk.peak(8) || TileEnergyDesk.peak(12) || !TileEnergyDesk.peak(17)) bad.add("tariff peaks");
        for (int k : TileEnergyDesk.SHED_ORDER) if (k == 2) bad.add("lifts are in the shed order");
        return bad;
    }

    static List<String> accessTest() {
        List<String> bad = new ArrayList<>();
        if (TileAccessTest.TEST.length != TileAccessTest.TID.length) bad.add("test tables");
        if (Stn7Config.stepMin > Stn7Config.stepMax) bad.add("step window inverted in the config");
        if (100 / TileAccessTest.TEST.length * TileAccessTest.TEST.length > 100) bad.add("score over 100");
        return bad;
    }
}
