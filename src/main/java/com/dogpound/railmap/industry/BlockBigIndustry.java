package com.dogpound.railmap.industry;

import com.dogpound.railmap.big.BlockBigUnit;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * An industry building that is also a full-size plant (phase 1): placed new it is the operator desk with the works
 * behind it; old ones stay the one-block industry with its 3x3 model. Trains, silos, pits, the comparator and the
 * Signal Wrench settings (sneak) work as BlockIndustry's always did.
 */
public class BlockBigIndustry extends BlockBigUnit {
    public final IndustryKind kind;

    public BlockBigIndustry(IndustryKind kind) {
        super("industry_" + kind.id, Material.IRON, () -> new TileIndustry(kind), new double[]{0, 0, 0, 16, 16, 16}, false, kind.tip,
                "Put a Loading Silo or Unloading Pit next to it; trains carry its goods",
                "Sneak-right-click with the Signal Wrench: production settings + stockpile");
        this.kind = kind;
        setHardness(3f);
    }

    @Override public boolean hasComparatorInputOverride(IBlockState state) { return true; }

    @Override
    public int getComparatorInputOverride(IBlockState state, World world, BlockPos pos) {
        return world.getTileEntity(pos) instanceof TileIndustry t ? t.comparator() : 0;
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing f,
                                    float hx, float hy, float hz) {
        if (super.onBlockActivated(world, pos, state, player, hand, f, hx, hy, hz)) return true;   // sneak + empty hand: expand
        if (!world.isRemote && world.getTileEntity(pos) instanceof TileIndustry t)
            player.sendStatusMessage(new net.minecraft.util.text.TextComponentString(t.statusLine()), true);
        return true;
    }
}
