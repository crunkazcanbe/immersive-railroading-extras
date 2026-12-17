package com.dogpound.railmap.power7;

import com.dogpound.railmap.block.BlockWideDesk;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.item.ItemSignalWrench;
import com.dogpound.railmap.safety.SafetyTile;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.function.Supplier;

/** a three-wide batch 7 D desk / panel whose controls the Signal Wrench can link (the way SafetyBlock does it for one-block gear) */
public class P7Desk extends BlockWideDesk {
    public P7Desk(String id, Supplier<TileEntity> tile, String... tips) { super(id, Material.IRON, tile, tips); }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (!(player.getHeldItem(hand).getItem() instanceof ItemSignalWrench)) return false;
        if (!(world.getTileEntity(pos) instanceof SafetyTile g)) return false;
        if (world.isRemote) return true;
        Panel.C c = IControlled.aimed(g, player);
        BlockPos pick = ItemSignalWrench.getPick(player.getHeldItem(hand));
        String r;
        if (c == null) r = "§7Aim the wrench at the control you want to link";
        else if (pick == null) r = "§7Pick something with the Signal Wrench first, then click " + c.label.replace("|", " ");
        else r = g.link(c.id, pick, player);
        if (r == null) r = "§7The wrench can't link anything to " + (c == null ? "that" : c.label.replace("|", " "));
        player.sendStatusMessage(new TextComponentString(r), true);
        return true;
    }
}
