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

/** A US sign post: one block per category, the face is picked in the Settings Console (drawn by UsSignRenderer). */
public class BlockUsSign extends Block {
    public static final PropertyDirection FACING = BlockHorizontal.FACING;
    private static final AxisAlignedBB POST = new AxisAlignedBB(5 / 16.0, 0, 5 / 16.0, 11 / 16.0, 1, 11 / 16.0);

    public final UsSign.Cat cat;

    public BlockUsSign(UsSign.Cat cat) {
        super(Material.IRON);
        this.cat = cat;
        setRegistryName(RailMap.MODID, cat.id);
        setTranslationKey(RailMap.MODID + "." + cat.id);
        setCreativeTab(RailMapTab.INSTANCE);
        setHardness(1.2f);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING); }

    @Override
    public IBlockState getStateForPlacement(World w, BlockPos p, EnumFacing f, float hx, float hy, float hz, int meta, EntityLivingBase placer, EnumHand hand) {
        return getDefaultState().withProperty(FACING, placer.getHorizontalFacing().getOpposite());
    }

    @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(meta & 3)); }
    @Override public int getMetaFromState(IBlockState s) { return s.getValue(FACING).getHorizontalIndex(); }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileUsSign(); }
    @Override @SuppressWarnings("deprecation") public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return POST; }
    @Override @SuppressWarnings("deprecation") public boolean isOpaqueCube(IBlockState s) { return false; }
    @Override @SuppressWarnings("deprecation") public boolean isFullCube(IBlockState s) { return false; }

    /** bare hand: open the sign picker (the Settings Console) */
    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (!player.getHeldItem(hand).isEmpty() || !(world.getTileEntity(pos) instanceof TileUsSign te)) return false;
        if (!world.isRemote && player instanceof EntityPlayerMP mp)
            RailMap.NETWORK.sendTo(com.dogpound.railmap.network.PacketSettings.data(te), mp);
        return true;
    }

    @Override
    public void addInformation(ItemStack stack, World world, List<String> tip, ITooltipFlag flag) {
        tip.add("§7" + cat.faces().size() + " real US signs on one post: right-click to pick,");
        tip.add("§7sneak + mouse wheel flips through them");
    }
}
