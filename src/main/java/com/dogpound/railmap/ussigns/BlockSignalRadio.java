package com.dogpound.railmap.ussigns;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import java.util.List;

/** Signal-call radio box on a post (see {@link TileSignalRadio}); right-click opens its settings. */
public class BlockSignalRadio extends Block {
    public static final PropertyDirection FACING = BlockHorizontal.FACING;
    private static final AxisAlignedBB BOX = new AxisAlignedBB(4 / 16.0, 0, 4 / 16.0, 12 / 16.0, 1, 12 / 16.0);

    public BlockSignalRadio() {
        super(Material.IRON);
        setRegistryName(RailMap.MODID, "signal_radio");
        setTranslationKey(RailMap.MODID + ".signal_radio");
        setCreativeTab(RailMapTab.INSTANCE);
        setHardness(2f);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING); }
    @Override public IBlockState getStateFromMeta(int m) { return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(m & 3)); }
    @Override public int getMetaFromState(IBlockState s) { return s.getValue(FACING).getHorizontalIndex(); }
    @Override public IBlockState getStateForPlacement(World w, BlockPos p, EnumFacing f, float hx, float hy, float hz, int meta, EntityLivingBase placer, EnumHand hand) { return getDefaultState().withProperty(FACING, placer.getHorizontalFacing().getOpposite()); }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileSignalRadio(); }
    @Override @SuppressWarnings("deprecation") public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return BOX; }
    @Override @SuppressWarnings("deprecation") public boolean isOpaqueCube(IBlockState s) { return false; }
    @Override @SuppressWarnings("deprecation") public boolean isFullCube(IBlockState s) { return false; }
    @Override @SuppressWarnings("deprecation") public boolean canProvidePower(IBlockState s) { return true; }
    @Override @SuppressWarnings("deprecation") public int getWeakPower(IBlockState s, IBlockAccess w, BlockPos p, EnumFacing side) { return w.getTileEntity(p) instanceof TileSignalRadio r ? r.output : 0; }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (!player.getHeldItem(hand).isEmpty() || !(world.getTileEntity(pos) instanceof TileSignalRadio te)) return false;
        if (!world.isRemote && player instanceof EntityPlayerMP mp) RailMap.NETWORK.sendTo(com.dogpound.railmap.network.PacketSettings.data(te), mp);
        return true;
    }

    @Override
    public void addInformation(ItemStack stack, World world, List<String> tip, ITooltipFlag flag) {
        tip.add("§7Calls each passing locomotive's signal on the radio:");
        tip.add("§7\"PRIDE 4512 east, approach, milepost 52.3\" (spoken)");
    }
}
