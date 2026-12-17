package com.dogpound.railmap.proc8;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 8 C commands (factory process plants):
 * /irextras glassline [list|selftest]    glass float lines (pull rate, tin exit window, lehr stress, furnace loop)
 * /irextras kiln [list|selftest]         cement kilns (LSF of a blend, free lime, drive torque, strength class)
 * /irextras chemreactor [list|selftest]  reactors + columns (Arrhenius, relief, reflux purity, runaway)
 * /irextras papermill [list|selftest]    paper mills (basis weight, reel moisture)
 * /irextras moulding [list|selftest]     moulding shops (shot judge: short / flash / warp / splay, pipe wall)
 * /irextras proc8 [list|selftest]        all of them
 */
public final class Proc8Command {
    private Proc8Command() {}

    static final List<String> CMDS = Arrays.asList("glassline", "kiln", "chemreactor", "papermill", "moulding", "proc8");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("proc8");
        try {
            if (sub.equals("selftest")) {
                if (all || c.equals("glassline")) pass(s, "Glass float line", TileGlassLine.selftest());
                if (all || c.equals("kiln")) pass(s, "Cement kiln", TileCementKiln.selftest());
                if (all || c.equals("chemreactor")) pass(s, "Chemical reactor + column", TileChemPlant.selftest());
                if (all || c.equals("papermill")) pass(s, "Paper mill", TilePaperMill.selftest());
                if (all || c.equals("moulding")) pass(s, "Moulding shop", TileMoulding.selftest());
                return true;
            }
            Class<? extends Plant8> k = switch (c) {
                case "glassline" -> TileGlassLine.class; case "kiln" -> TileCementKiln.class; case "chemreactor" -> TileChemPlant.class;
                case "papermill" -> TilePaperMill.class; case "moulding" -> TileMoulding.class; default -> Plant8.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid()) { Plant8 p = (Plant8) t; say(s, "§f" + p.wiredName() + " §7" + p.gearState()); n++; }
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
