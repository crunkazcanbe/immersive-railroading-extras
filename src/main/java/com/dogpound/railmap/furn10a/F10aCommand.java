package com.dogpound.railmap.furn10a;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 10 A commands (furniture factory #1-5):
 * /irextras sawmill | lathecnc | finishline | upholstery | glassshop [list|selftest]
 * /irextras furn10a [list|selftest|parts|bus]   all five, the pfPart* ore names, the 12 V bus state of each
 * /irextras furn10 selftest                     batch 10 A's half (then falls through so batch 10 B can add its own)
 */
public final class F10aCommand {
    private F10aCommand() {}

    static final List<String> CMDS = Arrays.asList("sawmill", "lathecnc", "finishline", "upholstery", "glassshop", "furn10a", "furn10");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("furn10a") || c.equals("furn10");
        try {
            if (sub.equals("selftest")) {
                if (all) pass(s, "Furniture factory base (12 V bus reactions, grades, pieces)", F10Tile.baseSelftest());
                if (all || c.equals("sawmill")) pass(s, "Sawmill (deviation, kerf, yield, MDF)", TileSawmill.selftest());
                if (all || c.equals("lathecnc")) pass(s, "Lathe + CNC (surface speed, chip load, programs)", TileLatheCnc.selftest());
                if (all || c.equals("finishline")) pass(s, "Finishing line (Ra, colour ΔE, cure, quality)", TileFinishLine.selftest());
                if (all || c.equals("upholstery")) pass(s, "Upholstery (foam index, seams, springs)", TileUpholstery.selftest());
                if (all || c.equals("glassshop")) pass(s, "Glass shop (temper stress, quench, silver reflectance)", TileGlassShop.selftest());
                return !c.equals("furn10");                                  // furn10: let batch 10 B add its half
            }
            if (c.equals("furn10")) return false;
            if (sub.equals("parts")) {
                for (ItemPfPart.Var v : ItemPfPart.VARS) say(s, "§f" + v.meta + " §7" + v.label + " §b" + v.ore() + (v.oreVariant() == null ? "" : " §3" + v.oreVariant()));
                return true;
            }
            Class<?> k = switch (c) { case "sawmill" -> TileSawmill.class; case "lathecnc" -> TileLatheCnc.class; case "finishline" -> TileFinishLine.class;
                case "upholstery" -> TileUpholstery.class; case "glassshop" -> TileGlassShop.class; default -> F10Tile.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid()) {
                    F10Tile d = (F10Tile) t;
                    say(s, "§f" + d.wiredName() + " §7" + d.gearState());
                    if (sub.equals("bus")) say(s, "   §712 V bus: listen " + F10Tile.RX[d.rxGroup()] + " talk " + d.txGroup() + (d.remote() ? " REMOTE" : " LOCAL") + " · sent " + d.txCount + " got " + d.rxCount + (d.busHold ? " §cHOLD" : ""));
                    n++;
                }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest" + (c.equals("furn10a") ? "|parts|bus" : "") + "]");
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
