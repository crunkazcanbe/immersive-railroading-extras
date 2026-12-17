package com.dogpound.railmap.wheel9;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 9 B commands (wheelsets + bogies):
 * /irextras wheelset  [list|selftest]   wheelset shops (press-fit physics, chart judging, Ra, heater, tables)
 * /irextras bogieframe [list|selftest]  bogie frame shops (heat input, weld defects, Hollomon-Jaffe)
 * /irextras bogieline [list|selftest]   bogie assembly lines (ΔQ/Q, twist, shims, brake, job NBT)
 * /irextras wheel9 [list|selftest]      all three
 */
public final class W9Command {
    private W9Command() {}

    static final List<String> CMDS = Arrays.asList("wheelset", "bogieframe", "bogieline", "wheel9");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("wheel9");
        try {
            if (sub.equals("selftest")) {
                if (all || c.equals("wheelset")) pass(s, "Wheelset shop (press-fit, chart band, Ra, heater)", TileWheelsetShop.selftest());
                if (all || c.equals("bogieframe")) pass(s, "Bogie frame shop (heat input, weld defects, Hollomon-Jaffe)", TileBogieFrame.selftest());
                if (all || c.equals("bogieline")) pass(s, "Bogie assembly (ΔQ/Q, twist, shims, brake, NBT)", TileBogieAssembly.selftest());
                return true;
            }
            Class<?> k = switch (c) { case "wheelset" -> TileWheelsetShop.class; case "bogieframe" -> TileBogieFrame.class; case "bogieline" -> TileBogieAssembly.class; default -> W9Tile.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid()) { W9Tile d = (W9Tile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++; }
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
