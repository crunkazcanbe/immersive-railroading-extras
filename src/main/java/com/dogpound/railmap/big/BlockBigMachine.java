package com.dogpound.railmap.big;

import com.dogpound.railmap.block.BlockWideDesk;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The master of a full-size machine: the operator's control console (the 3-wide desk with all its live buttons and
 * screens, still a BlockWideDesk so its side parts and the 12 V terminal work as before) and, when FORMED, the real
 * machine behind it: invisible solid BlockBigParts reserve the footprint and BigRenderer draws it full scale.
 * <p>
 * Old saves: blocks placed before this (meta 0-3) load unformed and stay the compact diorama they were, working the
 * same; sneak + right-click with an empty hand expands one to full size when the space behind it is clear.
 */
public class BlockBigMachine extends BlockWideDesk {
    public static final PropertyBool FORMED = PropertyBool.create("formed");
    public static final List<BlockBigMachine> ALL = new ArrayList<>();

    public BlockBigMachine(String id, Material m, Supplier<TileEntity> tile, String... tips) {
        super(id, m, tile, tips);
        setDefaultState(getDefaultState().withProperty(FORMED, false));
        ALL.add(this);
    }

    public String name() { return getRegistryName() == null ? "" : getRegistryName().getPath(); }
    public BigSpec spec() { return BigSpec.of(name()); }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING, FORMED); }
    @Override public IBlockState getStateFromMeta(int meta) { return super.getStateFromMeta(meta & 3).withProperty(FORMED, (meta & 4) != 0); }
    @Override public int getMetaFromState(IBlockState s) { return super.getMetaFromState(s) | (s.getValue(FORMED) ? 4 : 0); }

    public static boolean formed(IBlockState s) { return s.getBlock() instanceof BlockBigMachine && s.getValue(FORMED); }

    @Override
    public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state, EntityLivingBase placer, ItemStack stack) {
        super.onBlockPlacedBy(world, pos, state, placer, stack);
        if (!world.isRemote && state.getValue(FORMED)) Big.form(world, pos, state);
    }

    @Override
    public void breakBlock(World world, BlockPos pos, IBlockState state) {
        if (!world.isRemote && state.getValue(FORMED)) Big.unform(world, pos, state);
        super.breakBlock(world, pos, state);
    }

    /** formed: only the console is in this block now (the rest of it was the diorama); you can reach past it */
    @Override
    public net.minecraft.util.math.AxisAlignedBB getBoundingBox(IBlockState s, net.minecraft.world.IBlockAccess w, BlockPos p) {
        BigSpec sp = s.getValue(FORMED) ? spec() : null;
        if (sp == null) return super.getBoundingBox(s, w, p);
        double[] c = sp.console;
        return rotated(s.getValue(FACING), c[0], c[1], c[2], c[3], Math.max(c[4], 2), c[5]);
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (hand != EnumHand.MAIN_HAND || !player.isSneaking() || !player.getHeldItemMainhand().isEmpty()) return false;
        if (!world.isRemote) Big.expand(world, pos, player);
        return true;
    }
}
