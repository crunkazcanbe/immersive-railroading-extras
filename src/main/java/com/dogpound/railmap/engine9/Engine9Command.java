package com.dogpound.railmap.engine9;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 9 #8-9 commands:
 * /irextras engineworks [list|selftest|fuel]   diesel engine works (power, BSFC, oil, smoke, crankcase, diagnosis, run-in);
 *                                               fuel = fill every loaded day tank with diesel (testing)
 * /irextras motorworks  [list|selftest|resin]  traction motor works (viscosity, ageing, ISO 1940, VPI, condition);
 *                                               resin = fill every loaded resin storage tank (testing)
 * /irextras engine9 [list|selftest]            both
 */
public final class Engine9Command {
    private Engine9Command() {}

    static final List<String> CMDS = Arrays.asList("engineworks", "motorworks", "engine9");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("engine9");
        try {
            if (sub.equals("selftest")) {
                if (all || c.equals("engineworks")) pass(s, "Engine works (power, BSFC, fuel, oil, smoke, crankcase, boring, diagnosis, run-in)", TileEngineWorks.selftest());
                if (all || c.equals("motorworks")) pass(s, "Motor works (resin viscosity + ageing, ISO 1940, VPI fill + impregnation, condition)", TileMotorWorks.selftest());
                return true;
            }
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
                if (t.isInvalid()) continue;
                if (t instanceof TileEngineWorks e && (all || c.equals("engineworks"))) {
                    if (sub.equals("fuel") && dieselName() != null) { e.fuel.fill(new net.minecraftforge.fluids.FluidStack(net.minecraftforge.fluids.FluidRegistry.getFluid(dieselName()), TileEngineWorks.TANK), true); e.markDirty(); }
                    say(s, "§f" + e.wiredName() + " §7" + e.gearState() + " §8(day tank " + e.fuel.getFluidAmount() + " mB)"); n++;
                } else if (t instanceof TileMotorWorks m && (all || c.equals("motorworks"))) {
                    if (sub.equals("resin")) { m.resinL = TileMotorWorks.TANK_L; m.resinAge = 0; m.gelled = false; m.markDirty(); }
                    say(s, "§f" + m.wiredName() + " §7" + m.gearState()); n++;
                }
            }
            if (sub.equals("fuel") && dieselName() == null) say(s, "§cNo fluid called diesel is registered");
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest" + (c.equals("engineworks") ? "|fuel" : c.equals("motorworks") ? "|resin" : "") + "]");
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static String dieselName() {
        for (String k : net.minecraftforge.fluids.FluidRegistry.getRegisteredFluids().keySet()) if (k.toLowerCase(Locale.ROOT).contains("diesel")) return k;
        return null;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
