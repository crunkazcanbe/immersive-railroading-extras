package com.dogpound.railmap.steel8;

import com.dogpound.railmap.dcs7.DcsTile;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 8 A commands (the steelworks):
 * /irextras bof [list|selftest]          BOFs (mass + heat balance blow, charge model, alloy chemistry)
 * /irextras lf [list|selftest]           ladle furnaces (trim to grade, heating rate, freezing)
 * /irextras ladlecrane [list|selftest]   ladle cranes (pendulum, anti-sway damping)
 * /irextras caster [list|selftest]       continuous casters (shell growth, metallurgical length, negative strip)
 * /irextras stripmill [list|selftest]    hot strip mills (pass schedule, roll force, FDT)
 * /irextras steel8 selftest              every batch 8 A self-test;  /irextras steel8 grades  the steel grades
 * /irextras steel8 ladle [units] [grade] (op) a full hot test ladle on the nearest ladle spot - for trying the crane / LF / caster
 */
public final class S8Command {
    private S8Command() {}

    static final List<String> CMDS = Arrays.asList("bof", "lf", "ladlecrane", "caster", "stripmill", "steel8");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (sub.equals("selftest")) {
                boolean all = c.equals("steel8");
                if (all || c.equals("bof")) pass(s, "BOF (blow mass/heat balance, charge model, alloys)", TileBof.selftest());
                if (all || c.equals("lf")) pass(s, "Ladle furnace (trim to R260, heating rate, freezing)", TileLadleFurnace.selftest());
                if (all || c.equals("ladlecrane")) pass(s, "Ladle crane (pendulum, anti-sway)", TileLadleCrane.selftest());
                if (all || c.equals("caster")) pass(s, "Continuous caster (shell, Lmet, negative strip)", TileCaster.selftest());
                if (all || c.equals("stripmill")) pass(s, "Hot strip mill (schedule, force, FDT)", TileStripMill.selftest());
                return true;
            }
            if (c.equals("steel8") && sub.equals("grades")) {
                for (Heat.Grade g : Heat.GRADES)
                    say(s, String.format(Locale.ROOT, "§f%-8s §7C %.2f-%.2f Mn %.2f-%.2f Si %.2f-%.2f S<%.3f P<%.3f Al %.3f-%.3f §8%s, liquidus %.0f, tap %.0f °C", g.id, g.cMin, g.cMax, g.mnMin, g.mnMax, g.siMin, g.siMax, g.sMax, g.pMax, g.alMin, g.alMax, g.billet ? "billet" : "slab", g.liquidus(), g.tapTemp()));
                return true;
            }
            if (c.equals("steel8") && sub.equals("oxygen")) {               // (op) fill the oxygen tanks of every steelworks plant within 64 m: a test feed
                if (!(s instanceof EntityPlayer p) || !p.canUseCommand(2, "")) { say(s, "§cOps only"); return true; }
                int n = 0;
                for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                    if (t instanceof S8Tile st && t.getDistanceSq(p.posX, p.posY, p.posZ) < 64 * 64)
                        for (net.minecraftforge.fluids.FluidTank tk : st.tanks())
                            if (tk.fill(new net.minecraftforge.fluids.FluidStack(com.dogpound.railmap.factory.fluid.ModFluids.OXYGEN, tk.getCapacity()), false) > 0) { tk.fill(new net.minecraftforge.fluids.FluidStack(com.dogpound.railmap.factory.fluid.ModFluids.OXYGEN, tk.getCapacity()), true); st.markDirty(); n++; }
                say(s, "§aTest oxygen: filled " + n + " oxygen tank(s)");
                return true;
            }
            if (c.equals("steel8") && sub.equals("hotmetal")) {             // (op) fill the nearest BOF's hot metal tank: a test charge, like the test ladle
                if (!(s instanceof EntityPlayer p) || !p.canUseCommand(2, "")) { say(s, "§cOps only"); return true; }
                TileBof best = null; double bd = 1e9;
                for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                    if (t instanceof TileBof b && b.getDistanceSq(p.posX, p.posY, p.posZ) < bd) { bd = b.getDistanceSq(p.posX, p.posY, p.posZ); best = b; }
                if (best == null) { say(s, "§eNo BOF loaded"); return true; }
                int got = best.hotMetal.fill(com.dogpound.railmap.factory.fluid.ModFluids.tagged(com.dogpound.railmap.factory.fluid.ModFluids.MOLTEN, "oreIron", best.hotMetal.getCapacity()), true);
                best.markDirty();
                say(s, "§aTest hot metal: " + got + " mB molten iron in the hot metal tank of the BOF at " + best.getPos());
                return true;
            }
            if (c.equals("steel8") && sub.equals("ladle")) {
                if (!(s instanceof EntityPlayer p) || !p.canUseCommand(2, "")) { say(s, "§cOps only"); return true; }
                int units = a.length > 2 ? Math.max(1, Math.min(Heat.CAP_UNITS, Integer.parseInt(a[2]))) : Heat.CAP_UNITS;
                Heat.Grade g = a.length > 3 && Heat.grade(a[3].toUpperCase(Locale.ROOT)) != null ? Heat.grade(a[3].toUpperCase(Locale.ROOT)) : Heat.GRADES[1];
                S8Tile best = null; int bi = -1; double bd = 1e9;
                for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                    if (t instanceof S8Tile st && !(t instanceof TileLadleCrane))
                        for (int i = 0; i < st.spots(); i++) { double d = st.spot(i).squareDistanceTo(p.getPositionVector()); if (st.ladle(i).isEmpty() && d < bd) { bd = d; best = st; bi = i; } }
                if (best == null) { say(s, "§eNo free ladle spot loaded"); return true; }
                ItemStack l = new ItemStack(S8Registry.ladle);
                NBTTagCompound h = Heat.of(l);
                h.setInteger("mb", units * Heat.MB); h.setDouble("t", g.liquidus() + 60); h.setDouble("C", g.cAim()); h.setDouble("Mn", g.mnAim()); h.setDouble("Si", g.siAim());
                h.setDouble("S", g.sMax * 0.6); h.setDouble("P", g.pMax * 0.6); h.setDouble("Al", g.alAim()); h.setDouble("O", 8); h.setDouble("N", 40); h.setDouble("lime", 1500);
                h.setString("heat", Heat.heatNo(w)); h.setString("aim", g.id);
                best.put(bi, l);
                say(s, "§aTest ladle " + Heat.brief(l) + " (" + g.id + ") set on " + best.spotName(bi) + " at " + best.getPos());
                return true;
            }
            Class<? extends DcsTile> k = switch (c) { case "bof" -> TileBof.class; case "lf" -> TileLadleFurnace.class; case "ladlecrane" -> TileLadleCrane.class; case "caster" -> TileCaster.class; case "stripmill" -> TileStripMill.class; default -> S8Tile.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid()) { DcsTile d = (DcsTile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++; }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest]" + (c.equals("steel8") ? " | grades | ladle [units] [grade]" : ""));
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
