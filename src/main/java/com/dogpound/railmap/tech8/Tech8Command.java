package com.dogpound.railmap.tech8;

import com.dogpound.railmap.dcs7.DcsTile;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 8 D commands (high-tech factories):
 * /irextras cellline [list|selftest]     battery electrode lines (coat weight, drying, porosity, oven PID)
 * /irextras formation [list|selftest]    formation racks (LFP curve, a whole CC/CV/discharge run, grading, heat)
 * /irextras fab [list|selftest]          fab cleanroom bays (particle balance, furnace PID, oxide / etch maths)
 * /irextras prober [list|selftest]       wafer probers (die map, Poisson yield, packaging)
 * /irextras textile [list|selftest]      textile mills (twist / strength, ends down, spinning rate)
 * /irextras dyevat [list|selftest]       dye vats (uptake, ΔE, steam PID)
 * /irextras tech8 selftest | give        every batch 8 D self-test | a test kit of raw materials (op)
 */
public final class Tech8Command {
    private Tech8Command() {}

    static final List<String> CMDS = Arrays.asList("cellline", "formation", "fab", "prober", "textile", "dyevat", "tech8");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (sub.equals("selftest")) {
                boolean all = c.equals("tech8");
                if (all || c.equals("cellline")) pass(s, "Battery electrode line (coat, dry, porosity, oven PID)", TileCellLine.selftest());
                if (all || c.equals("formation")) pass(s, "Formation rack (LFP curve, CC/CV run, grading, heat)", TileFormationRack.selftest());
                if (all || c.equals("fab")) pass(s, "Fab cleanroom (particles, furnace PID, oxide, etch)", TileFabBay.selftest());
                if (all || c.equals("prober")) pass(s, "Wafer prober (die map, yield, packaging)", TileWaferProber.selftest());
                if (all || c.equals("textile")) pass(s, "Textile mill (twist, ends down, spinning)", TileTextileMill.selftest());
                if (all || c.equals("dyevat")) pass(s, "Dye vat (uptake, shade, steam PID)", TileDyeVat.selftest());
                return true;
            }
            if (sub.equals("give") && c.equals("tech8") && s instanceof EntityPlayer p && s.canUseCommand(2, "irextras")) {
                ItemStack[] kit = {new ItemStack(net.minecraft.init.Items.IRON_INGOT, 16), new ItemStack(net.minecraft.init.Items.DYE, 8, 4), new ItemStack(net.minecraft.init.Items.REDSTONE, 32),
                        new ItemStack(net.minecraft.init.Items.COAL, 8), new ItemStack(net.minecraft.init.Items.GOLD_INGOT, 8), new ItemStack(net.minecraft.init.Items.SLIME_BALL, 4),
                        new ItemStack(net.minecraft.init.Items.PAPER, 4), new ItemStack(net.minecraft.init.Items.QUARTZ, 16), new ItemStack(net.minecraft.init.Blocks.SAND, 16),
                        new ItemStack(net.minecraft.init.Items.GLOWSTONE_DUST, 16), new ItemStack(net.minecraft.init.Items.GOLD_NUGGET, 16), new ItemStack(net.minecraft.init.Blocks.WOOL, 32),
                        new ItemStack(net.minecraft.init.Items.DYE, 8, 1), new ItemStack(net.minecraft.init.Items.DYE, 8, 15)};
                for (ItemStack k : kit) if (!p.inventory.addItemStackToInventory(k)) p.dropItem(k, false);
                say(s, "§aBatch 8 D test kit given (line, fab, mill + dye vat raw materials)");
                return true;
            }
            Class<? extends DcsTile> k = switch (c) {
                case "cellline" -> TileCellLine.class; case "formation" -> TileFormationRack.class; case "fab" -> TileFabBay.class;
                case "prober" -> TileWaferProber.class; case "textile" -> TileTextileMill.class; case "dyevat" -> TileDyeVat.class; default -> T8Tile.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid()) { DcsTile d = (DcsTile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++; }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest]" + (c.equals("tech8") ? " | give" : ""));
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
