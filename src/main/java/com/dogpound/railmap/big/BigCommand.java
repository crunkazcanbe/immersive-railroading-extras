package com.dogpound.railmap.big;

import net.minecraft.block.state.IBlockState;
import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Locale;

/**
 * /irextras big                  every full-size machine loaded: formed (full size) or compact (an old save's)
 * /irextras big expand x y z     grow a compact one to full size (the same as sneak + right-click with an empty hand)
 * /irextras big check x y z      is its footprint whole (every invisible part there and pointing at it)
 * /irextras big collapse x y z   take a full-size factory plant back to its bare controller (its free casing goes)
 * (a factory plant's controller: expand builds its real casing + ports full size on an empty site)
 */
public final class BigCommand {
    private BigCommand() {}

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0 || !a[0].equalsIgnoreCase("big")) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if ((sub.equals("expand") || sub.equals("check") || sub.equals("collapse")) && a.length >= 5) {
                BlockPos p = new BlockPos(Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
                if (w.getTileEntity(p) instanceof com.dogpound.railmap.factory.machine.TileMachine tm) {
                    say(s, sub.equals("expand") ? tm.bigExpand(null) : sub.equals("collapse") ? tm.bigCollapse("taken down by command")
                            : tm.bigExpanded() ? "§aFull-size factory plant" : "§eNot full size");
                    return true;
                }
                say(s, sub.equals("expand") ? Big.expandAt(w, p) : sub.equals("check") ? check(w, p) : "§cOnly a full-size factory plant collapses");
                return true;
            }
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
                IBlockState st = w.getBlockState(t.getPos());
                if (t.isInvalid() || !(st.getBlock() instanceof BlockBigMachine b)) continue;
                BigSpec sp = b.spec();
                BlockPos p = t.getPos();
                say(s, String.format("§f%s §7at %d %d %d facing %s: %s", b.getLocalizedName(), p.getX(), p.getY(), p.getZ(), st.getValue(BlockBigMachine.FACING),
                        sp == null ? "§cno full-size model" : st.getValue(BlockBigMachine.FORMED) ? "§aFULL SIZE §7" + sp.w + " x " + sp.d + " x " + sp.h + ", " + sp.cells.size() + " parts" : "§ecompact (sneak + right-click with an empty hand to expand)"));
                n++;
            }
            say(s, "§6" + n + " full-size machine(s) loaded. §7big [list|expand x y z|check x y z|collapse x y z]");
        } catch (RuntimeException e) { say(s, "§c" + e); }
        return true;
    }

    static String check(World w, BlockPos m) {
        IBlockState st = w.getBlockState(m);
        if (!(st.getBlock() instanceof BlockBigMachine b) || b.spec() == null) return "§cNot a full-size machine";
        if (!st.getValue(BlockBigMachine.FORMED)) return "§eCompact (not expanded)";
        int ok = 0, bad = 0;
        for (BigSpec.Cell c : b.spec().cells) {
            BlockPos p = BigSpec.cell(m, st.getValue(BlockBigMachine.FACING), c.dx, c.dy, c.dz);
            if (w.getTileEntity(p) instanceof TileBigPart t && m.equals(t.master())) ok++; else bad++;
        }
        return (bad == 0 ? "§a" : "§c") + ok + " parts in place, " + bad + " missing or taken";
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
}
