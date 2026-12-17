package com.dogpound.railmap.signal;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;

/**
 * Level-crossing road surface: concrete crossing panels flush with the rail heads, laid between the rails and out to
 * the ends of the ties, with the flangeway gaps open at both rails (standard gauge). IR's track occupies the blocks
 * the panels show in, so this block goes UNDER the track centre (it replaces the ground block there) and its model
 * draws the panels in the track block above - one per block along the crossing, facing along the track.
 */
public class BlockCrossingPanels extends Block {
    public static final PropertyDirection FACING = BlockHorizontal.FACING;

    public BlockCrossingPanels() {
        super(Material.ROCK);
        setRegistryName(RailMap.MODID, "crossing_panels");
        setTranslationKey(RailMap.MODID + ".crossing_panels");
        setCreativeTab(RailMapTab.INSTANCE);
        setHardness(2f);
        setResistance(10f);
        useNeighborBrightness = true;                       // the panels above are lit like the track, not like the ground
    }

    @Override
    public void addInformation(ItemStack stack, World world, List<String> tip, net.minecraft.client.util.ITooltipFlag flag) {
        tip.add("§7Road surface for a level crossing: concrete panels flush with the rail heads.");
        tip.add("§8Place it UNDER the track centre (in place of the ground block), facing along the track;");
        tip.add("§8one per block of road width. Flangeways stay open at both rails (standard gauge).");
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING); }
    @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(meta & 3)); }
    @Override public int getMetaFromState(IBlockState state) { return state.getValue(FACING).getHorizontalIndex(); }

    @Override
    public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing facing, float hitX, float hitY, float hitZ, int meta,
                                            EntityLivingBase placer, EnumHand hand) {
        return getDefaultState().withProperty(FACING, placer.getHorizontalFacing());
    }

    @Override public boolean isOpaqueCube(IBlockState state) { return false; }
}
