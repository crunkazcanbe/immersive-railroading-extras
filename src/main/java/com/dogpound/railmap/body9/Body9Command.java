package com.dogpound.railmap.body9;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 9 #6-7 commands:
 * /irextras boilershop [list|selftest]   boiler shops (springback + auto rolling, rivet flow stress, MAWP, staybolts, hydro physics)
 * /irextras carbody    [list|selftest]   carbody halls (nugget growth, expulsion, tip wear, distortion + tolerances)
 * /irextras body9      [list|selftest]   both
 */
public final class Body9Command {
    private Body9Command() {}

    static final List<String> CMDS = Arrays.asList("boilershop", "carbody", "body9");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("body9");
        try {
            if (sub.equals("selftest")) {
                if (all || c.equals("boilershop")) pass(s, "Boiler shop (springback, rolling, rivets, MAWP, stays, hydro)", TileBoilerShop.selftest());
                if (all || c.equals("carbody")) pass(s, "Carbody hall (nugget, expulsion, tip wear, distortion)", TileCarbodyHall.selftest());
                return true;
            }
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
                if (t.isInvalid()) continue;
                boolean match = c.equals("boilershop") ? t instanceof TileBoilerShop : c.equals("carbody") ? t instanceof TileCarbodyHall : t instanceof TileBoilerShop || t instanceof TileCarbodyHall;
                if (!match) continue;
                com.dogpound.railmap.shape8.Shape8Tile d = (com.dogpound.railmap.shape8.Shape8Tile) t;
                say(s, "§f" + d.wiredName() + " §7" + d.gearState());
                n++;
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
