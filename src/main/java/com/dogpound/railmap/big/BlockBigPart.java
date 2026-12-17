package com.dogpound.railmap.big;

import com.dogpound.railmap.RailMap;
import net.minecraft.block.Block;
import net.minecraft.block.material.EnumPushReaction;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Random;

/**
 * The invisible, solid rest of a full-size machine: you bump into the machine's real shape in this block (its boxes),
 * clicks on the controls bolted to the machine here are worked, any other click opens the machine's screens, and
 * breaking any part breaks (and drops) the whole machine.
 */
public class BlockBigPart extends Block {
    public BlockBigPart() {
        super(Material.IRON);
        setRegistryName(RailMap.MODID, "big_part");
        setTranslationKey(RailMap.MODID + ".big_part");
        setHardness(2.5f);
        setResistance(10f);
    }

    @Override public boolean hasTileEntity(IBlockState s) { return true; }
    @Override public TileEntity createTileEntity(World w, IBlockState s) { return new TileBigPart(); }

    static TileBigPart tile(IBlockAccess w, BlockPos p) { return w.getTileEntity(p) instanceof TileBigPart t ? t : null; }

    @Override
    public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) {
        TileBigPart t = tile(w, p);
        return t == null ? TileBigPart.FULL : t.union;
    }

    @Override
    public void addCollisionBoxToList(IBlockState s, World w, BlockPos p, AxisAlignedBB entityBox, List<AxisAlignedBB> out, @Nullable Entity e, boolean actual) {
        TileBigPart t = tile(w, p);
        if (t == null || t.boxes.length == 0) { addCollisionBoxToList(p, entityBox, out, TileBigPart.FULL); return; }
        for (AxisAlignedBB b : t.boxes) addCollisionBoxToList(p, entityBox, out, b);
    }

    /** aim at the machine's shape, not at the block's air */
    @Override
    @Nullable
    public RayTraceResult collisionRayTrace(IBlockState s, World w, BlockPos p, Vec3d a, Vec3d b) {
        TileBigPart t = tile(w, p);
        if (t == null || t.boxes.length == 0) return rayTrace(p, a, b, TileBigPart.FULL);
        RayTraceResult best = null;
        double bd = Double.MAX_VALUE;
        for (AxisAlignedBB x : t.boxes) {
            RayTraceResult r = rayTrace(p, a, b, x);
            if (r != null && r.hitVec.squareDistanceTo(a) < bd) { best = r; bd = r.hitVec.squareDistanceTo(a); }
        }
        return best;
    }

    @Override
    public boolean onBlockActivated(World w, BlockPos p, IBlockState s, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        return hand == EnumHand.MAIN_HAND && Big.click(w, p, player, hand, Big.reach(player, p, hx, hy, hz));
    }

    @Override
    public boolean removedByPlayer(IBlockState s, World w, BlockPos p, EntityPlayer player, boolean harvest) {
        if (!w.isRemote) Big.partBroken(w, p, !player.capabilities.isCreativeMode);
        return super.removedByPlayer(s, w, p, player, harvest);
    }

    @Override
    public void breakBlock(World w, BlockPos p, IBlockState s) {
        if (!w.isRemote) Big.partBroken(w, p, true);       // explosions, commands: the master (if still there) goes too
        super.breakBlock(w, p, s);
    }

    @Override
    public void neighborChanged(IBlockState s, World w, BlockPos p, Block b, BlockPos from) {
        if (!w.isRemote && Big.orphan(w, p)) w.setBlockToAir(p);
    }

    @Override
    public ItemStack getPickBlock(IBlockState s, RayTraceResult target, World w, BlockPos p, EntityPlayer player) {
        TileBigPart t = tile(w, p);
        BlockPos m = t == null ? null : t.master();
        return m == null ? ItemStack.EMPTY : new ItemStack(w.getBlockState(m).getBlock());
    }

    @Override public int quantityDropped(Random r) { return 0; }
    @Override public EnumBlockRenderType getRenderType(IBlockState s) { return EnumBlockRenderType.INVISIBLE; }
    @Override public boolean isOpaqueCube(IBlockState s) { return false; }
    @Override public boolean isFullCube(IBlockState s) { return false; }
    @Override public boolean isNormalCube(IBlockState s, IBlockAccess w, BlockPos p) { return false; }
    @Override public BlockFaceShape getBlockFaceShape(IBlockAccess w, IBlockState s, BlockPos p, EnumFacing f) { return BlockFaceShape.UNDEFINED; }
    @Override public EnumPushReaction getPushReaction(IBlockState s) { return EnumPushReaction.BLOCK; }
    @Override public boolean canCreatureSpawn(IBlockState s, IBlockAccess w, BlockPos p, EntityLiving.SpawnPlacementType t) { return false; }
    @Override public boolean canSilkHarvest(World w, BlockPos p, IBlockState s, EntityPlayer pl) { return false; }
}
