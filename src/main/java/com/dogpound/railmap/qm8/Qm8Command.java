package com.dogpound.railmap.qm8;

import com.dogpound.railmap.dcs7.DcsTile;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 8 F commands (factory quality + management):
 * /irextras qualitylab [list|selftest|cert]   quality labs (cert = the certificate on the item in your hand)
 * /irextras mes [list|selftest]                MES / OEE dashboards
 * /irextras bottling [list|selftest]           food bottling lines
 * /irextras firegas [list|selftest]            factory fire + gas panels and detectors
 * /irextras qm8 selftest                       every batch 8 F self-test
 */
public final class Qm8Command {
    private Qm8Command() {}

    static final List<String> CMDS = Arrays.asList("qualitylab", "mes", "bottling", "firegas", "qm8");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (sub.equals("selftest")) {
                if (c.equals("qualitylab") || c.equals("qm8")) pass(s, "Quality lab (grades, lot repeatability, stress-strain curve)", TileQualityLab.selftest());
                if (c.equals("mes") || c.equals("qm8")) pass(s, "MES (OEE arithmetic, reason codes)", TileMes.selftest());
                if (c.equals("bottling") || c.equals("qm8")) pass(s, "Bottling line (fill scatter, foaming, recipes)", TileBottling.selftest());
                if (c.equals("firegas") || c.equals("qm8")) pass(s, "Fire + gas (LEL dispersion, leak growth / decay)", TileFgPanel.selftest());
                return true;
            }
            if (sub.equals("cert") && s.getCommandSenderEntity() instanceof EntityPlayer p) {
                ItemStack h = p.getHeldItemMainhand();
                List<String> t = new ArrayList<>();
                Cert.tooltip(h, t);
                if (t.isEmpty()) say(s, "§7" + (h.isEmpty() ? "Hold an item" : h.getDisplayName() + " has no certificate" + (Cert.family(h) == null ? " (and the lab can't test it)" : " - " + Cert.family(h).label)));
                for (String l : t) say(s, l);
                say(s, String.format(Locale.ROOT, "§7Exchange factor x%.2f · rolling mill / welding cell %s", Cert.factor(h), Cert.rejected(h) && Qm8Config.plantsRefuseRejects ? "§cREFUSE it" : "§aaccept it"));
                return true;
            }
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
                if (t.isInvalid()) continue;
                boolean match = switch (c) { case "qualitylab" -> t instanceof TileQualityLab; case "mes" -> t instanceof TileMes; case "bottling" -> t instanceof TileBottling; case "firegas" -> t instanceof TileFgPanel || t instanceof TileFgDetector; default -> t instanceof DcsTile && t.getClass().getPackage() == Qm8Command.class.getPackage() || t instanceof TileFgDetector; };
                if (!match) continue;
                com.dogpound.railmap.wire.IWiredGear g = (com.dogpound.railmap.wire.IWiredGear) t;
                say(s, "§f" + g.wiredName() + " §7" + g.gearState()); n++;
            }
            if (c.equals("qualitylab")) { QmData d = QmData.get(w); for (Map.Entry<String, int[]> e : d.stats.entrySet()) say(s, "§7 " + e.getKey() + ": " + e.getValue()[1] + "/" + e.getValue()[0] + " lots passed"); }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest" + (c.equals("qualitylab") ? "|cert" : "") + "]");
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
