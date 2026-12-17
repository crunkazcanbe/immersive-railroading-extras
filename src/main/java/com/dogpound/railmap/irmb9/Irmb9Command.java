package com.dogpound.railmap.irmb9;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 9 #11-12 commands:
 * /irextras irmb [list]     every IR machine control panel: link, state, loops, grades
 * /irextras irmb selftest   quality score / grade bands / speed factor / interlock + trip tables
 * /irextras irmb parts      realistic production: what each machine's cycle needs and what the names resolve to now
 * /irextras irmb guard      realistic production: run the guard once and say how many IR machines it holds
 */
public final class Irmb9Command {
    private Irmb9Command() {}

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0 || !a[0].equalsIgnoreCase("irmb")) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            switch (sub) {
                case "selftest" -> {
                    List<String> bad = TileIrPanel.selftest();
                    if (bad.isEmpty()) say(s, "§aIR machine panels self-test PASSED (score, grades, speed factor, interlocks, trips - all 5 machines)");
                    else for (String b : bad) say(s, "§cFAIL " + b);
                }
                case "parts" -> {
                    say(s, "§6Realistic production is " + (Irmb9Config.realisticProduction ? "§aON" : "§7OFF") + " §7(config/irextras_irmb9.cfg)");
                    for (IrKind k : IrKind.values()) for (RealProd.Req r : RealProd.needs(k, null)) say(s, "§f" + k.label + " §7cycle: " + r + " §8[" + String.join("/", r.names()) + "]");
                    say(s, "§7Casting a wheel / bogie / frame component needs wheelsets / bogie frames / slabs instead (see the panel's FEED page)");
                }
                case "guard" -> {
                    if (!Irmb9Config.realisticProduction) { say(s, "§7Realistic production is OFF - the guard holds nothing"); return true; }
                    say(s, "§6" + RealProd.guard(w) + " §7IR machine(s) held for lack of a live linked panel");
                }
                default -> {
                    int n = 0;
                    for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                        if (t instanceof TileIrPanel p && !t.isInvalid()) { say(s, "§f" + p.wiredName() + " §7" + p.gearState() + (p.linked() ? "" : " §c(not linked)")); n++; }
                    say(s, "§6" + n + " IR machine panel(s) loaded. §7irmb [list|selftest|parts|guard]");
                }
            }
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
}
