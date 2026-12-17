package com.dogpound.railmap.big;

import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.depot.DepotDesk;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.item.ItemSignalWrench;
import com.dogpound.railmap.safety.SafetyTicker;
import com.dogpound.railmap.safety.SafetyTile;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import java.util.function.Supplier;

/**
 * A production machine that was one block (or a 3-wide desk) and is now a full-size machine too (phase 1 of "every real
 * production machine at full size"): new ones place formed - the operator desk on this block, the machine behind it;
 * old ones stay the compact block they were (no side parts unless the compact one was a wide desk) until sneak +
 * empty-hand expands them. Keeps what SafetyBlock / DepotBlock / P7Desk / DepotDesk did: the Signal Wrench links a
 * picked block to the control you aim at, breaking it tells the safety systems and drops its storages.
 */
public class BlockBigUnit extends BlockBigMachine {
    private final double[] box;
    private final boolean wide;

    /** box: the compact block's bounding box (north model px, null = the default); wide: the compact form is a 3-wide desk */
    public BlockBigUnit(String id, Material m, Supplier<TileEntity> tile, double[] box, boolean wide, String... tips) {
        super(id, m, tile, tips);
        this.box = box;
        this.wide = wide;
        setHardness(2.5f);
    }

    @Override protected boolean sideParts(IBlockState s) { return wide || s.getValue(FORMED); }

    @Override
    public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) {
        if (s.getValue(FORMED) || box == null) return super.getBoundingBox(s, w, p);
        return rotated(s.getValue(FACING), box[0], box[1], box[2], box[3], Math.min(16, box[4]), box[5]);
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (player.getHeldItem(hand).getItem() instanceof ItemSignalWrench) {
            String r = wrench(world, pos, player, hand);
            if (r != null) {
                if (!world.isRemote && !r.isEmpty()) player.sendStatusMessage(new TextComponentString(r), true);
                return true;
            }
        }
        return super.onBlockActivated(world, pos, state, player, hand, side, hx, hy, hz);
    }

    /** the Signal Wrench links what it picked to the aimed control: null = this machine links nothing */
    static String wrench(World world, BlockPos pos, EntityPlayer player, EnumHand hand) {
        TileEntity t = world.getTileEntity(pos);
        if (!(t instanceof IControlled m) || !(t instanceof SafetyTile || t instanceof DepotDesk.Linkable)) return null;
        if (world.isRemote) return "";
        Panel.C c = IControlled.aimed(m, player);
        BlockPos pick = ItemSignalWrench.getPick(player.getHeldItem(hand));
        if (c == null) return "§7Aim the wrench at the control you want to link";
        if (pick == null) return "§7Pick something with the Signal Wrench first, then click " + c.label.replace("|", " ");
        String r = t instanceof SafetyTile g ? g.link(c.id, pick, player) : ((DepotDesk.Linkable) t).link(c.id, pick);
        return r != null ? r : "§7The wrench can't link anything to " + c.label.replace("|", " ");
    }

    @Override
    public void breakBlock(World world, BlockPos pos, IBlockState state) {
        if (!world.isRemote) SafetyTicker.removed(world, pos);
        // (BlockWideDesk drops the storages)
        super.breakBlock(world, pos, state);
    }
}
