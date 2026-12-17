package com.dogpound.railmap.furn10b;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 10 B commands (furniture factory: metal, stone, porcelain, electronics, final assembly):
 * /irextras sheetmetal | stonefab | porcelain | electronics | assemblyline | orderterm [list|selftest]
 * /irextras furn10b [list|selftest|catalog|parts &lt;furniture id&gt;|order &lt;furniture id&gt; [qty]]
 *     catalog = what the assembly line reads from Pride Furniture; parts = the parts recipe of one piece;
 *     order = put an order on the nearest loaded assembly line (testing)
 * /irextras furn10 selftest   batch 10 B's half (batch 10 A's handler runs first and falls through to this one)
 */
public final class F10bCommand {
    private F10bCommand() {}

    static final List<String> CMDS = Arrays.asList("sheetmetal", "stonefab", "porcelain", "electronics", "assemblyline", "orderterm", "furn10b", "furn10");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("furn10b") || c.equals("furn10");
        try {
            if (sub.equals("selftest")) {
                if (all) { pass(s, "Parts map (workbench recipe -> pfPart parts)", PartsMap.selftest()); pass(s, "12 V signal bus (orders, signal names)", Sig10.selftest()); }
                if (all || c.equals("sheetmetal")) pass(s, "Sheet metal shop (burr, turret, tonnage, springback, nugget, plating)", TileSheetMetal.selftest());
                if (all || c.equals("stonefab")) pass(s, "Stone fab shop (blade heat, slurry, chipping, gloss)", TileStoneFab.selftest());
                if (all || c.equals("porcelain")) pass(s, "Porcelain works (slip SG, cast wall, drying, firing, dunting)", TilePorcelain.selftest());
                if (all || c.equals("electronics")) pass(s, "Electronics line (reflow profile, SMT, winding, element, vacuum)", TileElectronics.selftest());
                if (all || c.equals("assemblyline") || c.equals("orderterm")) pass(s, "Assembly line (torque, rework table)", TileAssemblyLine.selftest());
                return true;
            }
            if (c.equals("furn10")) return false;
            if (all && sub.equals("catalog")) {
                List<Catalog.Entry> l = Catalog.all();
                if (l.isEmpty()) { say(s, "§c" + Catalog.why()); return true; }
                for (String cat : Catalog.categories()) say(s, "§f" + cat + " §7" + Catalog.in(cat).size());
                say(s, "§6" + l.size() + " pieces in Pride Furniture's catalog");
                return true;
            }
            if (all && sub.equals("parts") && a.length > 2) {
                Catalog.Entry e = Catalog.get(a[2]);
                if (e == null) { say(s, "§c" + (Catalog.all().isEmpty() ? Catalog.why() : "no such piece: " + a[2])); return true; }
                say(s, "§f" + e.name() + " §7workbench: " + e.ins);
                say(s, "§7parts: §f" + e.needs);
                return true;
            }
            if (all && sub.equals("order") && a.length > 2) {
                int q = a.length > 3 ? Integer.parseInt(a[3]) : 1;
                TileAssemblyLine best = null;
                double bd = Double.MAX_VALUE;
                for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                    if (t instanceof TileAssemblyLine l && !t.isInvalid()) { double d = t.getPos().distanceSq(s.getPosition()); if (d < bd) { bd = d; best = l; } }
                say(s, best == null ? "§cNo assembly line loaded" : best.addOrder(a[2], Math.max(1, Math.min(64, q)), "command"));
                return true;
            }
            Class<?> k = switch (c) { case "sheetmetal" -> TileSheetMetal.class; case "stonefab" -> TileStoneFab.class; case "porcelain" -> TilePorcelain.class; case "electronics" -> TileElectronics.class;
                case "assemblyline" -> TileAssemblyLine.class; case "orderterm" -> TileOrderTerminal.class; default -> null; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if ((k == null ? t instanceof F10Tile || t instanceof TileOrderTerminal : k.isInstance(t)) && !t.isInvalid()) {
                    com.dogpound.railmap.dcs7.DcsTile d = (com.dogpound.railmap.dcs7.DcsTile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++;
                }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest" + (all ? "|catalog|parts <id>|order <id> [qty]" : "") + "]");
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
