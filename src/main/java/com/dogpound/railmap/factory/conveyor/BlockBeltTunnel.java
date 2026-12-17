package com.dogpound.railmap.factory.conveyor;

import com.dogpound.railmap.factory.Factory;
import com.dogpound.railmap.factory.ore.FactoryTab;
import net.minecraft.block.Block;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.util.ITooltipFlag;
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

/**
 * Belt Tunnel (requested feature): a steel housing with rubber flaps
 * that sits ON a belt conveyor (the block above it). What the belt carries under it is sorted where the belt ends:
 * straight on, or out through the side openings onto a belt / into an inventory beside the belt. Each opening can carry
 * a filter; a side set to IN pulls items out of the inventory beside it onto the belt instead.
 */
public class BlockBeltTunnel extends Block implements ITileEntityProvider {
    public static final PropertyEnum<EnumFacing.Axis> AXIS = PropertyEnum.create("axis", EnumFacing.Axis.class, EnumFacing.Axis.X, EnumFacing.Axis.Z);
    private static final AxisAlignedBB BOX = new AxisAlignedBB(0, 0, 0, 1, 8 / 16.0, 1);

    public BlockBeltTunnel() {
        super(Material.IRON);
        setRegistryName(Factory.MODID, "belt_tunnel");
        setTranslationKey(Factory.MODID + ".belt_tunnel");
        setHardness(2.5f); setSoundType(SoundType.METAL);
        setCreativeTab(FactoryTab.INSTANCE);
        setDefaultState(blockState.getBaseState().withProperty(AXIS, EnumFacing.Axis.Z));
    }

    static boolean flatBelt(IBlockAccess w, BlockPos p) {
        IBlockState s = w.getBlockState(p);
        return s.getBlock() instanceof BlockConveyor && BlockConveyor.slope(w, p, s.getValue(BlockConveyor.FACING)) == BlockConveyor.Shape.STRAIGHT;
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, AXIS); }
    @Override public IBlockState getStateFromMeta(int m) { return getDefaultState(); }
    @Override public int getMetaFromState(IBlockState s) { return 0; }
    @Override @SuppressWarnings("deprecation")
    public IBlockState getActualState(IBlockState s, IBlockAccess w, BlockPos p) {
        IBlockState b = w.getBlockState(p.down());
        return b.getBlock() instanceof BlockConveyor ? s.withProperty(AXIS, b.getValue(BlockConveyor.FACING).getAxis()) : s;
    }
    @Override public boolean canPlaceBlockAt(World w, BlockPos p) { return super.canPlaceBlockAt(w, p) && flatBelt(w, p.down()); }
    @Override @SuppressWarnings("deprecation")
    public void neighborChanged(IBlockState s, World w, BlockPos p, Block b, BlockPos from) {
        if (!(w.getBlockState(p.down()).getBlock() instanceof BlockConveyor)) { dropBlockAsItem(w, p, s, 0); w.setBlockToAir(p); }
        else w.markBlockRangeForRenderUpdate(p, p);
    }
    @Override @SuppressWarnings("deprecation") public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return BOX; }
    @Override @SuppressWarnings("deprecation") public boolean isOpaqueCube(IBlockState s) { return false; }
    @Override @SuppressWarnings("deprecation") public boolean isFullCube(IBlockState s) { return false; }
    @Override public TileEntity createNewTileEntity(World w, int meta) { return new TileBeltTunnel(); }

    @Override
    public boolean onBlockActivated(World w, BlockPos p, IBlockState s, EntityPlayer pl, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (hand != EnumHand.MAIN_HAND || !(w.getTileEntity(p) instanceof TileBeltTunnel t)) return false;
        if (!w.isRemote) pl.sendStatusMessage(new TextComponentString(t.click(side, pl.getHeldItem(hand), pl.isSneaking())), true);
        return true;
    }

    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        t.add("§7Sits on a Belt Conveyor: sorts what the belt carries where it ends");
        t.add("§7Straight on or out of a side opening onto a belt / into an inventory");
        t.add("§eRight-click an opening with an item: filter · empty hand on a side: OUT / IN / OFF");
        t.add("§eRight-click the roof: SPLIT / ROUND ROBIN / OVERFLOW");
        t.add("§7A side set to IN pulls from the inventory beside it onto the belt");
        t.add("§8Sneak + empty hand on an opening: clear its filter · a redstone signal holds it");
    }
}
