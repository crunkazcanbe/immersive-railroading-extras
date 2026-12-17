package com.dogpound.railmap.trk7;

import com.dogpound.railmap.safety.SafetyTile;
import com.dogpound.railmap.track.TrackData.Metric;
import com.dogpound.railmap.track.TrackData.Seg;
import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 K commands (list = every one loaded with its state; selftest = the maths and the tables):
 * /irextras ballastreg   [list|selftest]
 * /irextras railrenew    [list|selftest]
 * /irextras bridgewinch  [list|selftest]
 * /irextras restartpanel [list|selftest]
 * /irextras blackoutgen  [list|abort|selftest]       abort = abort + restore every running exercise
 * /irextras trk7 selftest                            all five
 */
public final class Trk7Command {
    private Trk7Command() {}

    static final List<String> NAMES = Arrays.asList("ballastreg", "railrenew", "bridgewinch", "restartpanel", "blackoutgen", "trk7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (c.equals("trk7")) { for (String n : NAMES) if (!n.equals("trk7")) run(w, s, n, "selftest"); return true; }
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

    static void list(World w, ICommandSender s, Class<? extends SafetyTile> k, String title) {
        List<? extends SafetyTile> l = tiles(w, k);
        say(s, "§6" + title + ": §f" + l.size());
        for (SafetyTile t : l) say(s, "§f" + t.getPos().getX() + " " + t.getPos().getY() + " " + t.getPos().getZ() + " §7" + t.gearState());
    }

    static void run(World w, ICommandSender s, String c, String sub) {
        boolean st = sub.equals("selftest");
        switch (c) {
            case "ballastreg" -> { if (st) pass(s, "Ballast regulator", regTest()); else list(w, s, TileBallastRegulator.class, "Ballast regulators"); }
            case "railrenew" -> { if (st) pass(s, "Rail renewal train", renewTest()); else list(w, s, TileRailRenewal.class, "Rail renewal trains"); }
            case "bridgewinch" -> { if (st) pass(s, "Bridge inspection winch", winchTest()); else list(w, s, TileBridgeWinch.class, "Bridge inspection units"); }
            case "restartpanel" -> { if (st) pass(s, "Controlled restart panel", restartTest()); else list(w, s, TileRestartPanel.class, "Restart panels"); }
            default -> {
                if (st) pass(s, "Blackout scenario generator", scenarioTest());
                else if (sub.equals("abort")) for (TileBlackoutGen t : tiles(w, TileBlackoutGen.class)) say(s, "§7" + t.getPos() + ": " + t.controlPress("abort", null));
                else list(w, s, TileBlackoutGen.class, "Scenario generators");
            }
        }
    }

    /** a scratch piece of track (Seg's constructor is TrackData's own) */
    static int n;
    static Seg seg() { return new com.dogpound.railmap.track.TrackData("trk7selftest").seg(new net.minecraft.util.math.BlockPos(n++, 0, 0)); }

    static Seg worn() {
        Seg g = seg();
        g.set(Metric.FOULING, 55); g.set(Metric.LINE, 4.5); g.set(Metric.TWIST, 10); g.set(Metric.TOP, 2);
        g.set(Metric.RAIL, 10); g.set(Metric.SURFACE, 70); g.set(Metric.SLEEPERS, 35); g.set(Metric.GAUGE, 16);
        return g;
    }

    // ---- self-tests ---------------------------------------------------------------------------------------------------
    static List<String> regTest() {
        List<String> bad = new ArrayList<>();
        Seg a = worn(), b = worn(), c = worn();
        TileBallastRegulator.regulate(a, 3, 1, 1.0, 1.0);
        TileBallastRegulator.regulate(b, 0, 0, 0.0, 1.0);
        TileBallastRegulator.regulate(c, 3, 0, 1.0, 1.0);
        if (a.get(Metric.FOULING) >= 55) bad.add("brushing to the hopper does not clean the ballast");
        if (Math.abs(b.get(Metric.FOULING) - 55) > 1e-9 || Math.abs(b.get(Metric.LINE) - 4.5) > 1e-9) bad.add("a pass with everything raised changed the track");
        if (a.get(Metric.FOULING) >= c.get(Metric.FOULING)) bad.add("conveyor TO HOPPER should clean more than conveyor OFF");
        if (a.get(Metric.LINE) >= 4.5 || a.get(Metric.LINE) < Metric.LINE.fresh) bad.add(String.format(Locale.ROOT, "full shoulders give line %.2f (from 4.5)", a.get(Metric.LINE)));
        Seg f = seg(); f.set(Metric.FOULING, Metric.FOULING.fresh);
        TileBallastRegulator.regulate(f, 3, 1, 1, 5);
        if (f.get(Metric.FOULING) < Metric.FOULING.fresh) bad.add("cleaned below new ballast");
        if (TileBallastRegulator.WING.length != 4 || TileBallastRegulator.PLOUGH.length != 5 || TileBallastRegulator.CONV.length != 3) bad.add("joystick tables");
        if (Math.round(72 / TileBallastRegulator.SPEED[0]) != 72) bad.add("1 km/h is not 72 ticks a metre");
        return bad;
    }

    static List<String> renewTest() {
        List<String> bad = new ArrayList<>();
        // scope: rail only skips the sleeper stages, sleepers only skips the rail exchange
        if (TileRailRenewal.next(0, 1) != 0 || TileRailRenewal.next(2, 1) != 4) bad.add("rail-only stage order");
        if (TileRailRenewal.next(1, 2) != 2 || TileRailRenewal.next(4, 2) != 5) bad.add("sleepers-only stage order");
        int n = 0, s = TileRailRenewal.next(0, 0); while (s < 6) { n++; s = TileRailRenewal.next(s + 1, 0); }
        if (n != 6) bad.add("full renewal has " + n + " stages, not 6");
        int[] b = TileRailRenewal.bill(10, true, true);
        if (b[0] != (int) Math.ceil(10 * Trk7Config.railsPerM) || b[1] != (int) Math.ceil(10 * Trk7Config.tiesPerM) || b[2] < 1) bad.add("bill of materials " + Arrays.toString(b));
        if (TileRailRenewal.bill(10, false, true)[0] != 0 || TileRailRenewal.bill(10, true, false)[1] != 0) bad.add("scope does not change the bill");
        Seg g = worn();
        if (!TileRailRenewal.wants(g)) bad.add("worn track not marked");
        TileRailRenewal.renew(g, true, true, true);
        if (g.get(Metric.RAIL) != Metric.RAIL.fresh || g.get(Metric.SLEEPERS) != Metric.SLEEPERS.fresh || g.get(Metric.GAUGE) != Metric.GAUGE.fresh) bad.add("renewal does not restore rail / sleepers / gauge");
        if (g.get(Metric.TOP) < Metric.TOP.alert) bad.add("unconsolidated renewal leaves no TSR (top below alert)");
        if (TileRailRenewal.wants(g)) bad.add("renewed track still marked");
        Seg r = worn(); TileRailRenewal.renew(r, true, false, false);
        if (r.get(Metric.SLEEPERS) != 35) bad.add("rail-only renewal changed the sleepers");
        if (TileRailRenewal.STAGE.length != 6 || TileRailRenewal.SID.length != 6 || TileRailRenewal.SECS.length != 6) bad.add("stage tables");
        return bad;
    }

    static List<String> winchTest() {
        List<String> bad = new ArrayList<>();
        List<TileBridgeWinch.Defect> good = TileBridgeWinch.defects(12345L, 100, 1, 10), poor = TileBridgeWinch.defects(12345L, 20, 1, 10);
        if (poor.size() <= good.size()) bad.add("a poor structure has no more defects than a good one (" + poor.size() + " vs " + good.size() + ")");
        if (!TileBridgeWinch.defects(12345L, 20, 1, 10).get(0).id.equals(poor.get(0).id)) bad.add("defects not deterministic");
        int sevG = 0, sevP = 0; for (TileBridgeWinch.Defect d : good) sevG = Math.max(sevG, d.sev); for (TileBridgeWinch.Defect d : poor) sevP = Math.max(sevP, d.sev);
        if (sevP < sevG) bad.add("poor structure defects are milder");
        for (TileBridgeWinch.Defect d : TileBridgeWinch.defects(9L, 10, 0, 3)) if (d.zone >= 2) bad.add("a 3 m deep structure has a pier / scour defect");
        TileBridgeWinch.Defect soffit = new TileBridgeWinch.Defect("x", 0, 0, 2, 0.5, 1.5, 0.6);
        if (!TileBridgeWinch.sees(soffit, 20, 10, 1.5, true, 0, 40, 0, true)) bad.add("a soffit crack right above a lit, upturned camera is not seen");
        if (TileBridgeWinch.sees(soffit, 20, 10, 1.5, false, 0, 40, 0, true)) bad.add("soffit seen from outside the parapet");
        if (TileBridgeWinch.sees(soffit, 20, 10, 1.5, true, 0, 40, 0, false)) bad.add("soffit seen in the dark");
        if (TileBridgeWinch.sees(soffit, 20, 10, 1.5, true, 0, 0, 0, true)) bad.add("soffit seen with the camera level");
        if (TileBridgeWinch.sees(soffit, 20, 4, 1.5, true, -60, 40, 3, true)) bad.add("a defect 6 m ahead seen with the camera turned back");
        if (!TileBridgeWinch.sees(soffit, 20, 4, 1.5, true, 60, 40, 3, true)) bad.add("8x zoom turned toward it can't see a defect 6 m along the span");
        return bad;
    }

    static List<String> restartTest() {
        List<String> bad = new ArrayList<>();
        if (TileRestartPanel.STAGE.length != 5) bad.add("five stages");
        if (TileRestartPanel.RADIUS.length != 4) bad.add("radius table");
        if (!TileRestartPanel.STAGE[4].equals("AUTHORISE")) bad.add("last stage must be AUTHORISE");
        return bad;
    }

    static List<String> scenarioTest() {
        List<String> bad = new ArrayList<>();
        long lim = 20 * 60;
        if (TileBlackoutGen.points(25, 60, true, false, lim) != 25) bad.add("a fault fixed in a minute does not get full marks");
        if (TileBlackoutGen.points(25, lim, true, false, lim) != 25 * 0.25) bad.add("a fault fixed at the limit does not get a quarter");
        if (TileBlackoutGen.points(25, 60, false, false, lim) != 0) bad.add("an unrecovered fault scores");
        if (TileBlackoutGen.points(25, 60, true, true, lim) >= 25) bad.add("a protection trip costs nothing");
        double prev = 99; for (long t = 0; t <= lim; t += 60) { double p = TileBlackoutGen.points(25, t, true, false, lim); if (p > prev + 1e-9) { bad.add("points rise with time at " + t + " s"); break; } prev = p; }
        if (!TileBlackoutGen.grade(95).equals("A") || !TileBlackoutGen.grade(74).equals("C") || !TileBlackoutGen.grade(10).equals("F")) bad.add("grade bands");
        if (TileBlackoutGen.KIND.length != 4 || TileBlackoutGen.SHORT.length != 4) bad.add("fault tables");
        return bad;
    }
}
