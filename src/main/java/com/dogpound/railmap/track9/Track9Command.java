package com.dogpound.railmap.track9;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 9 track works commands:
 * /irextras railmill [list|selftest]   rail rolling mills (flow stress, stand force, reduction, hardness -> grade, cut plan)
 * /irextras sleepers [list|selftest]   concrete sleeper plants (Abrams, maturity, strand elongation, losses)
 * /irextras turnout  [list|selftest]   turnout shops (Hadfield chemistry, quench, planer force, geometry)
 * /irextras track9 [list|selftest]     all three
 */
public final class Track9Command {
    private Track9Command() {}

    static final List<String> CMDS = Arrays.asList("railmill", "sleepers", "turnout", "track9");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("track9");
        try {
            if (sub.equals("selftest")) {
                if (all || c.equals("railmill")) pass(s, "Rail mill (flow stress, stand force, reduction, hardness, grade, cut plan)", TileRailMill.selftest());
                if (all || c.equals("sleepers")) pass(s, "Sleeper plant (Abrams, maturity, strand elongation, prestress losses)", TileSleeperPlant.selftest());
                if (all || c.equals("turnout")) pass(s, "Turnout shop (Hadfield melt, quench, planer, geometry)", TileTurnoutShop.selftest());
                return true;
            }
            Class<? extends TileEntity> k = switch (c) { case "railmill" -> TileRailMill.class; case "sleepers" -> TileSleeperPlant.class; case "turnout" -> TileTurnoutShop.class; default -> TileEntity.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (!t.isInvalid() && (all ? t instanceof TileRailMill || t instanceof TileSleeperPlant || t instanceof TileTurnoutShop : k.isInstance(t))) {
                    com.dogpound.railmap.shape8.Shape8Tile d = (com.dogpound.railmap.shape8.Shape8Tile) t;
                    say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++;
                }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest]");
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
