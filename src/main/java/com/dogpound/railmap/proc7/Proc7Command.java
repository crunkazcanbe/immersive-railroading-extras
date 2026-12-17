package com.dogpound.railmap.proc7;

import com.dogpound.railmap.dcs7.DcsTile;
import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 H commands (factory 2):
 * /irextras weighfeeder [list|selftest]   weigh-feeders (PI loop settles, every setpoint reachable)
 * /irextras compressors [list|selftest]   compressor sequencing cabinets (receiver sums, specific power)
 * /irextras heatrecovery [list|selftest]  waste heat recovery panels (stack heat, loop balance)
 * /irextras energyopt [list|selftest]     energy optimizers (tariff bands, slack sums, job save / load)
 * /irextras bulkflow [list|selftest]      bulk cargo flow control rooms
 * /irextras proc7 selftest                every batch 7 H self-test
 */
public final class Proc7Command {
    private Proc7Command() {}

    static final List<String> CMDS = Arrays.asList("weighfeeder", "compressors", "heatrecovery", "energyopt", "bulkflow", "proc7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (sub.equals("selftest")) {
                if (c.equals("weighfeeder") || c.equals("proc7")) pass(s, "Weigh-feeder (PI loop, setpoint range)", TileWeighFeeder.selftest());
                if (c.equals("compressors") || c.equals("proc7")) pass(s, "Compressor sequencer (receiver, specific power)", TileCompressorSeq.selftest());
                if (c.equals("heatrecovery") || c.equals("proc7")) pass(s, "Waste heat recovery (stack heat, loop balance)", TileHeatRecovery.selftest());
                if (c.equals("energyopt") || c.equals("proc7")) pass(s, "Energy optimizer (tariff bands, slack, save / load)", TileEnergyOpt.selftest());
                if (c.equals("bulkflow") || c.equals("proc7")) pass(s, "Bulk flow control room", TileBulkFlow.selftest());
                return true;
            }
            Class<? extends DcsTile> k = switch (c) { case "weighfeeder" -> TileWeighFeeder.class; case "compressors" -> TileCompressorSeq.class; case "heatrecovery" -> TileHeatRecovery.class; case "energyopt" -> TileEnergyOpt.class; case "bulkflow" -> TileBulkFlow.class; default -> DcsTile.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid() && t.getClass().getPackage() == Proc7Command.class.getPackage()) { DcsTile d = (DcsTile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++; }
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
