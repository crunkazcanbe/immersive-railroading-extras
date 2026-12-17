package com.dogpound.railmap.log8;

import com.dogpound.railmap.freight.TileYardGantry;
import com.dogpound.railmap.safety.SafetyTile;
import net.minecraft.command.ICommandSender;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 8 E commands (list = every one loaded with its state; selftest = the maths):
 * /irextras bridgecrane [list|selftest]
 * /irextras asrs      [list|selftest]
 * /irextras fagv      [list|selftest]
 * /irextras paintshop [list|selftest]     (booths + ovens)
 * /irextras log8 selftest                 all four
 */
public final class Log8Command {
    private Log8Command() {}

    static final List<String> NAMES = Arrays.asList("bridgecrane", "asrs", "fagv", "paintshop", "log8");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (c.equals("log8")) { for (String n : NAMES) if (!n.equals("log8")) run(w, s, n, "selftest"); return true; }
            run(w, s, c, sub);
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    static void list(World w, ICommandSender s, Class<? extends SafetyTile> k, String title) {
        List<SafetyTile> l = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) if (k.isInstance(t) && !t.isInvalid()) l.add((SafetyTile) t);
        say(s, "§6" + title + ": §f" + l.size());
        for (SafetyTile t : l) say(s, "§f" + t.getPos().getX() + " " + t.getPos().getY() + " " + t.getPos().getZ() + " §7" + t.gearState());
    }

    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§c" + what + " FAIL: " + b);
    }

    static void run(World w, ICommandSender s, String c, String sub) {
        boolean st = sub.equals("selftest");
        switch (c) {
            case "bridgecrane" -> { if (st) pass(s, "Overhead crane", craneTest()); else list(w, s, TileBridgeCrane.class, "Overhead cranes"); }
            case "asrs" -> { if (st) pass(s, "AS/RS", asrsTest()); else { list(w, s, TileAsrs.class, "AS/RS controllers"); list(w, s, TileAsrsIo.class, "P&D stations"); } }
            case "fagv" -> { if (st) pass(s, "Factory AGVs", fagvTest()); else list(w, s, TileFactoryAgv.class, "Factory AGV desks"); }
            default -> { if (st) pass(s, "Paint shop", paintTest()); else { list(w, s, TilePaintBooth.class, "Paint booths"); list(w, s, TileCuringOven.class, "Curing ovens"); } }
        }
    }

    // ---- self-tests ---------------------------------------------------------------------------------------------------
    static List<String> craneTest() {
        List<String> bad = new ArrayList<>();
        // a 0.5 m swing on 6 m of rope: ANTI-SWAY settles it in 4 s, without it it still swings after 4 s
        double[] a = {0.5, 0}, f = {0.5, 0};
        for (int i = 0; i < 80; i++) { a = TileYardGantry.sway(a[0], a[1], 0, 6, true); f = TileYardGantry.sway(f[0], f[1], 0, 6, false); }
        if (Math.abs(a[0]) > 0.05) bad.add(String.format(Locale.ROOT, "anti-sway leaves %.2f m after 4 s", a[0]));
        double peak = 0; for (int i = 0; i < 80; i++) { f = TileYardGantry.sway(f[0], f[1], 0, 6, false); peak = Math.max(peak, Math.abs(f[0])); }
        if (peak < 0.2) bad.add(String.format(Locale.ROOT, "no anti-sway: only %.2f m swing left", peak));
        double iron = TileBridgeCrane.blockTonnes(Blocks.IRON_BLOCK.getDefaultState(), null), stone = TileBridgeCrane.blockTonnes(Blocks.STONE.getDefaultState(), null), wood = TileBridgeCrane.blockTonnes(Blocks.PLANKS.getDefaultState(), null);
        if (Math.abs(iron - 7.8) > 0.01 || Math.abs(stone - 2.6) > 0.01 || wood > 1) bad.add(String.format(Locale.ROOT, "weights iron %.1f stone %.1f wood %.1f", iron, stone, wood));
        if (TileBridgeCrane.itemTonnes(new ItemStack(Items.IRON_INGOT, 64)) > 1) bad.add("a stack of ingots weighs over a tonne");
        double v = 0; int n = 0;
        while (v < 1.6 / 20 - 1e-9 && n < 400) { v = TileBridgeCrane.ramp(v, 1.6 / 20, 0.6); n++; }
        if (n < 40 || n > 120) bad.add("bridge ramp to full speed takes " + n + " ticks (want 2-6 s)");
        if (TileBridgeCrane.clamp(5) != 2 || TileBridgeCrane.clamp(-7) != -2) bad.add("joystick clamp");
        return bad;
    }

    static List<String> asrsTest() {
        List<String> bad = new ArrayList<>();
        TileAsrs t = new TileAsrs();
        t.io = BlockPos.ORIGIN.toLong(); t.end = new BlockPos(20, 0, 0).toLong();
        if (t.dir() == null || t.len() != 20) bad.add("aisle geometry");
        t.end = new BlockPos(20, 0, 3).toLong();
        if (t.dir() != null) bad.add("a bent aisle is accepted");
        t.end = new BlockPos(0, 0, -16).toLong();
        if (t.dir() != net.minecraft.util.EnumFacing.NORTH || t.len() != 16) bad.add("aisle along -Z");
        int ticks = 0;
        while (!t.move(12, 6) && ticks < 2000) ticks++;
        double secs = ticks / 20.0, ideal = Math.max(12 / Log8Config.stackerTravel, 6 / Log8Config.stackerHoist);
        if (ticks >= 2000 || secs < ideal || secs > ideal + 6) bad.add(String.format(Locale.ROOT, "crane move 12 m x 6 m took %.1f s (ideal %.1f s)", secs, ideal));
        if (Math.abs(t.cs - 12) > 1e-6 || Math.abs(t.cz - 6) > 1e-6) bad.add("crane did not stop on the spot");
        TileAsrs.Loc l = new TileAsrs.Loc(BlockPos.ORIGIN, 1, 7, -1, 3.5);
        if (!l.name().equals("07-L-04B")) bad.add("location name " + l.name());
        if (!TileAsrs.key(new ItemStack(Items.DYE, 1, 4)).equals(TileAsrs.key(new ItemStack(Items.DYE, 9, 4))) || TileAsrs.key(new ItemStack(Items.DYE, 1, 4)).equals(TileAsrs.key(new ItemStack(Items.DYE, 1, 5)))) bad.add("stock keys");
        if (TileAsrs.SLOTTING.length != 3) bad.add("slotting rules");
        return bad;
    }

    static List<String> fagvTest() {
        List<String> bad = new ArrayList<>();
        if (TileFactoryAgv.FKIND.length != 4 || TileFactoryAgv.SPEED.length != 3) bad.add("tables");
        if (Log8Config.fagvCount > 6) bad.add("fleet larger than the desk's six rows");
        if (TileFactoryAgv.MAX_WP < 4) bad.add("routes too short");
        if (com.dogpound.railmap.stn7.TileAgvDispatcher.PHASE.length != 8) bad.add("the stn7 phase table moved");
        return bad;
    }

    static List<String> paintTest() {
        List<String> bad = new ArrayList<>();
        int cyan = Paint.mix(new int[]{1, 0, 0, 0, 0}), white = Paint.mix(new int[]{0, 0, 0, 0, 1}), black = Paint.mix(new int[]{0, 0, 0, 1, 0}), yel = Paint.mix(new int[]{0, 0, 1, 0, 0});
        int red = Paint.mix(new int[]{0, 1, 1, 0, 0}), pink = Paint.mix(new int[]{0, 1, 0, 0, 3});
        if (((cyan >> 16) & 255) > 120 || (cyan & 255) < 150) bad.add("cyan is " + Paint.hex(cyan));
        if (((white >> 16) & 255) < 220 || (white & 255) < 220) bad.add("white is " + Paint.hex(white));
        if (((black >> 16) & 255) > 60) bad.add("black is " + Paint.hex(black));
        if ((yel & 255) > 120 || ((yel >> 16) & 255) < 200) bad.add("yellow is " + Paint.hex(yel));
        if (((red >> 16) & 255) < 150 || ((red >> 8) & 255) > 120) bad.add("red is " + Paint.hex(red));
        if (((pink >> 16) & 255) <= ((Paint.mix(new int[]{0, 1, 0, 0, 0}) >> 16) & 255)) bad.add("white does not lighten magenta");
        if (Paint.nearestDye(0xB02E26) != EnumDyeColor.RED) bad.add("nearest dye to red is " + Paint.nearestDye(0xB02E26));
        if (Paint.quality(40) != 0 || Paint.quality(100) != 1 || Paint.quality(180) != 2) bad.add("film thickness bands");
        double[] p = Paint.pigment(new ItemStack(Items.DYE, 1, EnumDyeColor.CYAN.getDyeDamage()));
        if (p == null || p[0] <= 0 || p[1] != 0) bad.add("cyan dye pigment");
        if (TilePaintBooth.litres(100, 64, 0.85) >= TilePaintBooth.litres(100, 64, 0.55)) bad.add("electrostatic guns use more paint");
        ItemStack w = Paint.coat(new ItemStack(Blocks.WOOL, 3), 0x3050C0, 90);
        if (w.getMetadata() != EnumDyeColor.BLUE.getMetadata() || !Paint.wet(w)) bad.add("wool painted blue is meta " + w.getMetadata());
        for (int i = 0; i < Log8Config.cureSeconds; i++) Paint.cure(w, 180);
        if (Paint.wet(w)) bad.add("not cured after the cure time at 180 C");
        // the oven heats 20 -> 180 C inside 90 s and holds within 8 C; with no heaters it cools
        double tt = 20; int sec = 0;
        while (tt < 175 && sec < 300) { tt = TileCuringOven.heat(tt, 180, true, true, 0)[0]; sec++; }
        if (sec > 90) bad.add("oven takes " + sec + " s to reach 175 C");
        for (int i = 0; i < 300; i++) tt = TileCuringOven.heat(tt, 180, true, true, 0)[0];
        if (Math.abs(tt - 180) > 8) bad.add(String.format(Locale.ROOT, "oven settles at %.0f C (set 180)", tt));
        double cool = TileCuringOven.heat(180, 180, false, true, 0)[0];
        if (cool >= 180) bad.add("oven does not cool with the heaters off");
        return bad;
    }
}
