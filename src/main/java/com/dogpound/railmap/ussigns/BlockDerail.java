package com.dogpound.railmap.ussigns;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import java.util.List;

/** The working derail: place it beside the track, throw the lever by hand (or by redstone). See {@link TileDerail}. */
public class BlockDerail extends Block {
    public static final PropertyDirection FACING = BlockHorizontal.FACING;
    public static final PropertyBool ON = PropertyBool.create("on");
    private static final AxisAlignedBB BOX = new AxisAlignedBB(0, 0, 0, 1, 0.45, 1);

    public BlockDerail() {
        super(Material.IRON);
        setRegistryName(RailMap.MODID, "derail_device");
        setTranslationKey(RailMap.MODID + ".derail_device");
        setCreativeTab(RailMapTab.INSTANCE);
        setHardness(25f);   // hard enough that IR stock running into it doesn't smash it
        setResistance(60f);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH).withProperty(ON, true));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING, ON); }
    @Override public IBlockState getStateFromMeta(int m) { return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(m & 3)).withProperty(ON, (m & 4) != 0); }
    @Override public int getMetaFromState(IBlockState s) { return s.getValue(FACING).getHorizontalIndex() | (s.getValue(ON) ? 4 : 0); }

    @Override
    public IBlockState getStateForPlacement(World w, BlockPos p, EnumFacing f, float hx, float hy, float hz, int meta, EntityLivingBase placer, EnumHand hand) {
        return getDefaultState().withProperty(FACING, towardTrack(w, p, placer.getHorizontalFacing().getOpposite()));
    }

    /** The shoe is modelled reaching 0.78 m out of the block's north face onto the near rail of an IR track whose
     *  edge block is the north neighbour; so face the block toward the track it stands beside. */
    public static EnumFacing towardTrack(net.minecraft.world.IBlockAccess w, BlockPos p, EnumFacing fallback) {
        if (isRail(w, p.offset(fallback))) return fallback;
        for (EnumFacing f : EnumFacing.HORIZONTALS) if (isRail(w, p.offset(f))) return f;
        return fallback;
    }

    private static boolean isRail(net.minecraft.world.IBlockAccess w, BlockPos p) {
        net.minecraft.util.ResourceLocation id = w.getBlockState(p).getBlock().getRegistryName();
        return id != null && id.getNamespace().equals("immersiverailroading");
    }

    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileDerail(); }
    @Override @SuppressWarnings("deprecation") public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return BOX; }
    @Override @SuppressWarnings("deprecation") public boolean isOpaqueCube(IBlockState s) { return false; }
    @Override @SuppressWarnings("deprecation") public boolean isFullCube(IBlockState s) { return false; }

    /** bare hand throws the lever */
    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (!player.getHeldItem(hand).isEmpty() || !(world.getTileEntity(pos) instanceof TileDerail d)) return false;
        if (!world.isRemote) player.sendStatusMessage(new TextComponentString(d.toggle()), true);
        return true;
    }

    /** redstone edges work it: power on = lift it clear, power off = back on the rail */
    @Override
    @SuppressWarnings("deprecation")
    public void neighborChanged(IBlockState state, World world, BlockPos pos, Block from, BlockPos fromPos) {
        if (world.isRemote || !(world.getTileEntity(pos) instanceof TileDerail d)) return;
        boolean p = world.isBlockPowered(pos);
        if (p != d.powered) { d.powered = p; d.set(!p); d.markDirty(); }
    }

    @Override
    public void addInformation(ItemStack stack, World world, List<String> tip, ITooltipFlag flag) {
        tip.add("§7Place on the ground right beside the track bed (the shoe clamps on the near rail). Right-click: throw the lever ON / OFF");
        tip.add("§7ON: IR cars that roll over it go on the ground. Redstone lifts it clear");
    }
}
