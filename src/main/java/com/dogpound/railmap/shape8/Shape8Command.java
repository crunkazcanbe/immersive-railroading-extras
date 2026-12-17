package com.dogpound.railmap.shape8;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 8 B commands (metal shaping):
 * /irextras coldline [list|selftest]           cold rolling + galvanizing lines (roll force, knives, pickling, mass balance)
 * /irextras foundry  [list|selftest]           foundries (CE, cupola, induction melt, sand)
 * /irextras forge    [list|selftest]           forge shops (flow stress, press force, passes, hammer blows)
 * /irextras cnc      [list|selftest|template]  CNC machining centers (Ra, Taylor, spindle curve, every template passes CHECK);
 *                                              template = write the safe template into every program of every loaded CNC
 * /irextras shape8 [list|selftest]             all four
 */
public final class Shape8Command {
    private Shape8Command() {}

    static final List<String> CMDS = Arrays.asList("coldline", "foundry", "forge", "cnc", "shape8");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("shape8");
        try {
            if (sub.equals("selftest")) {
                if (all || c.equals("coldline")) pass(s, "Cold rolling line (passes, roll force, knives, pickling, mass)", TileColdLine.selftest());
                if (all || c.equals("foundry")) pass(s, "Foundry (CE, cupola, induction melt, sand)", TileFoundry.selftest());
                if (all || c.equals("forge")) pass(s, "Forge (flow stress, press force, passes, hammer)", TileForge.selftest());
                if (all || c.equals("cnc")) pass(s, "CNC (Ra, Taylor, spindle curve, templates)", TileCnc.selftest());
                return true;
            }
            if (sub.equals("template") && c.equals("cnc")) {
                int n = 0;
                for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) if (t instanceof TileCnc k && !t.isInvalid()) { for (int p = 0; p < 6; p++) k.template(p); k.markDirty(); n++; }
                say(s, "§aTemplate programs written into " + n + " CNC machining centers");
                return true;
            }
            Class<? extends Shape8Tile> k = switch (c) { case "coldline" -> TileColdLine.class; case "foundry" -> TileFoundry.class; case "forge" -> TileForge.class; case "cnc" -> TileCnc.class; default -> Shape8Tile.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid()) { Shape8Tile d = (Shape8Tile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++; }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest" + (c.equals("cnc") ? "|template" : "") + "]");
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
