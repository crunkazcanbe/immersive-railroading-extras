package com.dogpound.railmap.big;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;

/** places a full-size machine only where all of it fits (and says what is in the way) */
public class ItemBlockBig extends ItemBlock {
    public ItemBlockBig(Block b) {
        super(b);
        setRegistryName(b.getRegistryName());
    }

    @Override
    public boolean placeBlockAt(ItemStack stack, EntityPlayer player, World world, BlockPos pos, EnumFacing side, float hx, float hy, float hz, IBlockState state) {
        BigSpec sp = block instanceof BlockBigMachine b ? b.spec() : null;
        if (sp != null) {
            List<BlockPos> in = new ArrayList<>();
            Big.free(world, pos, state.getValue(BlockBigMachine.FACING), sp, in, player);
            if (!in.isEmpty()) {
                if (!world.isRemote) player.sendStatusMessage(new TextComponentString(Big.blockedMsg(sp, pos, in)), true);
                return false;
            }
            state = state.withProperty(BlockBigMachine.FORMED, true);
        }
        return super.placeBlockAt(stack, player, world, pos, side, hx, hy, hz, state);
    }

    @Override
    public void addInformation(ItemStack stack, World world, List<String> tip, ITooltipFlag flag) {
        super.addInformation(stack, world, tip, flag);
        BigSpec sp = block instanceof BlockBigMachine b ? b.spec() : null;
        if (sp != null) tip.add("§bFull size: " + sp.w + " wide x " + sp.d + " deep x " + sp.h + " high §7(console at the front, the machine behind it)");
    }
}
