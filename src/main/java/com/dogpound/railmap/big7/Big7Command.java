package com.dogpound.railmap.big7;

import com.dogpound.railmap.power7.P7Tile;
import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 L commands (list = every one loaded with its state; selftest = the maths and the tables):
 * /irextras twin         [list|selftest]
 * /irextras scenariodesk [list|end|selftest]     end = end every running exercise
 * /irextras deskbuilder  [list|selftest]
 * /irextras master       [list|selftest]
 * /irextras trainer      [list|selftest]
 * /irextras big7 selftest                        all five
 */
public final class Big7Command {
    private Big7Command() {}

    static final List<String> NAMES = Arrays.asList("twin", "scenariodesk", "deskbuilder", "master", "trainer", "big7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (c.equals("big7")) { for (String n : NAMES) if (!n.equals("big7")) run(w, s, n, "selftest"); return true; }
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
            case "twin" -> { if (st) pass(s, "Digital twin", twinTest()); else list(w, s, TileTwin.class, "Digital twins"); }
            case "scenariodesk" -> {
                if (st) pass(s, "Scenario desk", scenarioTest());
                else if (sub.equals("end")) for (TileScenarioDesk t : tiles(w, TileScenarioDesk.class)) { t.finish("ended by command"); say(s, "§7" + t.getPos() + ": " + t.gearState()); }
                else list(w, s, TileScenarioDesk.class, "Scenario desks");
            }
            case "deskbuilder" -> {
                if (st) pass(s, "Desk builder", deskTest());
                else { list(w, s, TileDeskHead.class, "Desk controllers"); list(w, s, TileDeskModule.class, "Desk modules"); }
            }
            case "master" -> { if (st) pass(s, "Master console", masterTest()); else list(w, s, TileMasterConsole.class, "Master consoles"); }
            default -> { if (st) pass(s, "Training simulator", Lessons.selftest()); else list(w, s, TileTrainer.class, "Training simulators"); }
        }
    }

    // ---- self-tests ---------------------------------------------------------------------------------------------------
    static List<String> twinTest() {
        List<String> bad = new ArrayList<>();
        // a twin with no world: the view maths. 2x2 table, 100 m network, centre 50/50
        TileTwin t = new TileTwin() { @Override public net.minecraft.util.EnumFacing controlFacing() { return net.minecraft.util.EnumFacing.NORTH; } };
        t.tw = 2; t.td = 2; t.bounds = new int[]{0, 60, 0, 100, 80, 100}; t.cx = 50; t.cz = 50;
        double[] o = t.toTable(50, 50);
        if (Math.abs(o[0]) > 1e-9 || Math.abs(o[1]) > 1e-9) bad.add("the view centre is not the table centre");
        double[] a = t.toTable(100, 50);
        if (Math.abs(Math.hypot(a[0], a[1]) - 50 * t.scale()) > 1e-6) bad.add("scale is not uniform");
        if (Math.hypot(a[0], a[1]) > 1.0) bad.add(String.format(Locale.ROOT, "the network does not fit a 2x2 table at 1x (edge at %.2f blocks)", Math.hypot(a[0], a[1])));
        double[] n = t.toTable(50, 0);                              // world north must be the far side: the desk faces north, so far = south (+z)
        if (n[1] < 0.3) bad.add(String.format(Locale.ROOT, "world north is not at the far edge (z %.2f)", n[1]));
        for (double[] p : new double[][]{{12, 87}, {99, 3}, {50.5, 50.5}}) {
            double[] tt = t.toTable(p[0], p[1]), back = t.toWorld(tt[0], tt[1]);
            if (Math.abs(back[0] - p[0]) > 1e-6 || Math.abs(back[1] - p[1]) > 1e-6) bad.add("toWorld is not the inverse of toTable at " + p[0] + "," + p[1]);
        }
        if (t.toHeight(60) != 0 || t.toHeight(80) <= 0) bad.add("heights");
        int pk = TileTwin.pack(37, 1234, new int[]{0, 0, 0, 0, 0, 0});
        if (pk >>> 16 != 37 || (pk & 0xFFFF) != 1234 || pk == -1) bad.add("track point packing");
        return bad;
    }

    static List<String> scenarioTest() {
        List<String> bad = new ArrayList<>();
        if (TileScenarioDesk.NAME.length != 8 || TileScenarioDesk.CHAOS.length != 8) bad.add("button tables");
        for (int c : TileScenarioDesk.CHAOS) if (c >= com.dogpound.railmap.safety.Chaos.NAMES.length) bad.add("chaos index " + c + " does not exist");
        if (!com.dogpound.railmap.safety.Chaos.NAMES[TileScenarioDesk.CHAOS[0]].contains("SUBSTATION")) bad.add("BLACKOUT is not the substation trip");
        if (!com.dogpound.railmap.safety.Chaos.NAMES[TileScenarioDesk.CHAOS[5]].contains("TUNNEL")) bad.add("TUNNEL FIRE is not the tunnel fire");
        if (!TileScenarioDesk.grade(4, 4, 10).equals("A")) bad.add("all acked in 10 s is not an A: " + TileScenarioDesk.grade(4, 4, 10));
        if (!TileScenarioDesk.grade(4, 0, 0).equals("F")) bad.add("nothing acked is not an F: " + TileScenarioDesk.grade(4, 0, 0));
        if (!TileScenarioDesk.grade(0, 0, 0).equals("N/A")) bad.add("no alarms must not be graded");
        return bad;
    }

    static List<String> deskTest() {
        List<String> bad = new ArrayList<>();
        if (TileDeskModule.TYPES.length != TileDeskModule.SLOTS.length) bad.add("module tables");
        com.dogpound.railmap.grid.Panel.T P = com.dogpound.railmap.grid.Panel.T.PUSH, G = com.dogpound.railmap.grid.Panel.T.GAUGE, S = com.dogpound.railmap.grid.Panel.T.SELECTOR, K = com.dogpound.railmap.grid.Panel.T.KEY, L = com.dogpound.railmap.grid.Panel.T.LAMP;
        if (!TileDeskModule.fits("b1", P) || TileDeskModule.fits("b1", G) || TileDeskModule.fits("b1", L)) bad.add("a button binds to the wrong controls");
        if (!TileDeskModule.fits("g1", G) || TileDeskModule.fits("g1", P)) bad.add("a gauge binds to the wrong controls");
        if (!TileDeskModule.fits("e1", S) || TileDeskModule.fits("e1", P)) bad.add("an encoder binds to the wrong controls");
        if (!TileDeskModule.fits("k_1", K)) bad.add("a key switch can't drive a key");
        for (int i = 0; i < TileDeskModule.TYPES.length; i++) if (!(Big7Registry.module(i) instanceof TileDeskModule m) || m.type != i) bad.add("module " + TileDeskModule.TYPES[i] + " tile has the wrong type");
        return bad;
    }

    static List<String> masterTest() {
        List<String> bad = new ArrayList<>();
        if (TileMasterConsole.SUB.length != TileMasterConsole.CMD.length) bad.add("subsystem tables");
        for (String[] c : TileMasterConsole.CMD) if (c.length != 4 || !c[3].equals("LOCATE")) bad.add("command legends");
        return bad;
    }
}
