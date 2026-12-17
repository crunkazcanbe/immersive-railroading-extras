package com.dogpound.railmap.fac11;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.init.SoundEvents;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Fire Door (her ChatGPT factory list #28, 12-11): a 2-high steel fire door held open on a 12 V magnetic hold-open.
 * It swings shut by itself the moment a FIRE alarm stands within 24 blocks (F+G panel, fire alarm panel, sprinkler flow
 * switch, a burn-out) or fire burns within 4 blocks, and stays shut while the alarm stands - people can still push
 * through (it closes behind them after 3 s). With the alarm cleared, right-click it back onto its magnet.
 */
public class TileFireDoor extends TileEntity implements ITickable {
    public static final PropertyDirection FACING = BlockHorizontal.FACING;
    public static final PropertyBool OPEN = PropertyBool.create("open");
    long passUntil;

    @Override
    public void update() {
        if (world.isRemote || (world.getTotalWorldTime() + pos.toLong()) % 10 != 0) return;
        IBlockState s = world.getBlockState(pos);
        if (!(s.getBlock() instanceof BlockFireDoor)) return;
        boolean fire = fireNear();
        if (s.getValue(OPEN) && fire && world.getTotalWorldTime() > passUntil) {
            world.setBlockState(pos, s.withProperty(OPEN, false), 3);
            world.playSound(null, pos, SoundEvents.BLOCK_IRON_DOOR_CLOSE, SoundCategory.BLOCKS, 1.2f, 0.7f);
            com.dogpound.railmap.alarm.Recorder.event(world, "Fire door " + pos.getX() + "," + pos.getY() + "," + pos.getZ() + " released - closed on the fire alarm");
        }
    }

    boolean fireNear() {
        double r2 = 24 * 24;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all())
            if (a.active && a.cat == AlarmManager.Cat.FIRE && a.pos != 0 && BlockPos.fromLong(a.pos).distanceSq(pos) <= r2) return true;
        for (BlockPos q : BlockPos.getAllInBox(pos.add(-4, -2, -4), pos.add(4, 3, 4))) if (world.getBlockState(q).getMaterial() == Material.FIRE) return true;
        return false;
    }

    @Override public boolean shouldRefresh(World w, BlockPos p, IBlockState o, IBlockState n) { return o.getBlock() != n.getBlock(); }
    @Override public NBTTagCompound writeToNBT(NBTTagCompound t) { super.writeToNBT(t); return t; }

    public static class BlockFireDoor extends Block implements ITileEntityProvider {
        public BlockFireDoor() {
            super(Material.IRON);
            setRegistryName(RailMap.MODID, "fire_door");
            setTranslationKey(RailMap.MODID + ".fire_door");
            setHardness(4f);
            setResistance(30f);
            setCreativeTab(com.dogpound.railmap.RailMapTab.INSTANCE);
            setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH).withProperty(OPEN, true));
        }

        @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING, OPEN); }
        @Override public IBlockState getStateFromMeta(int m) { return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(m & 3)).withProperty(OPEN, (m & 4) != 0); }
        @Override public int getMetaFromState(IBlockState s) { return s.getValue(FACING).getHorizontalIndex() | (s.getValue(OPEN) ? 4 : 0); }
        @Override public TileEntity createNewTileEntity(World w, int m) { return new TileFireDoor(); }
        @Override public boolean isOpaqueCube(IBlockState s) { return false; }
        @Override public boolean isFullCube(IBlockState s) { return false; }
        @Override public BlockFaceShape getBlockFaceShape(IBlockAccess w, IBlockState s, BlockPos p, EnumFacing f) { return BlockFaceShape.UNDEFINED; }
        @Override public BlockRenderLayer getRenderLayer() { return BlockRenderLayer.CUTOUT; }

        @Override
        public IBlockState getStateForPlacement(World w, BlockPos p, EnumFacing f, float x, float y, float z, int m, EntityLivingBase pl) {
            return getDefaultState().withProperty(FACING, pl.getHorizontalFacing().getOpposite());
        }

        /** the leaf: shut = across the opening at the back of the block, open = folded against the hinge side */
        static AxisAlignedBB leaf(IBlockState s) {
            EnumFacing f = s.getValue(FACING);
            double t = 3 / 16.0;
            if (!s.getValue(OPEN)) {
                switch (f) {
                    case NORTH: return new AxisAlignedBB(0, 0, 1 - t, 1, 2, 1);
                    case SOUTH: return new AxisAlignedBB(0, 0, 0, 1, 2, t);
                    case WEST: return new AxisAlignedBB(1 - t, 0, 0, 1, 2, 1);
                    default: return new AxisAlignedBB(0, 0, 0, t, 2, 1);
                }
            }
            switch (f) {
                case NORTH: return new AxisAlignedBB(0, 0, 0, t, 2, 1);
                case SOUTH: return new AxisAlignedBB(1 - t, 0, 0, 1, 2, 1);
                case WEST: return new AxisAlignedBB(0, 0, 1 - t, 1, 2, 1);
                default: return new AxisAlignedBB(0, 0, 0, 1, 2, t);
            }
        }

        @Override public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { AxisAlignedBB b = leaf(s); return new AxisAlignedBB(b.minX, 0, b.minZ, b.maxX, 1, b.maxZ); }
        @Nullable @Override public AxisAlignedBB getCollisionBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return leaf(s); }
        @Override public AxisAlignedBB getSelectedBoundingBox(IBlockState s, World w, BlockPos p) { return leaf(s).offset(p); }

        @Override
        public void addCollisionBoxToList(IBlockState s, World w, BlockPos p, AxisAlignedBB e, List<AxisAlignedBB> l, @Nullable Entity ent, boolean b) {
            addCollisionBoxToList(p, e, l, leaf(s));
        }

        @Override
        public boolean onBlockActivated(World w, BlockPos p, IBlockState s, EntityPlayer pl, EnumHand h, EnumFacing f, float x, float y, float z) {
            if (w.isRemote) return true;
            TileFireDoor t = w.getTileEntity(p) instanceof TileFireDoor d ? d : null;
            boolean fire = t != null && t.fireNear();
            if (s.getValue(OPEN)) {
                w.setBlockState(p, s.withProperty(OPEN, false), 3);
                w.playSound(null, p, SoundEvents.BLOCK_IRON_DOOR_CLOSE, SoundCategory.BLOCKS, 1f, 0.8f);
                pl.sendStatusMessage(new TextComponentString("§7Fire door shut by hand"), true);
            } else {
                w.setBlockState(p, s.withProperty(OPEN, true), 3);
                w.playSound(null, p, SoundEvents.BLOCK_IRON_DOOR_OPEN, SoundCategory.BLOCKS, 1f, 0.8f);
                if (fire && t != null) { t.passUntil = w.getTotalWorldTime() + 60; pl.sendStatusMessage(new TextComponentString("§cFIRE ALARM - the door closes behind you in 3 s"), true); }
                else pl.sendStatusMessage(new TextComponentString("§aFire door held open on its magnet"), true);
            }
            return true;
        }

        @Override
        public void addInformation(ItemStack s, @Nullable World w, List<String> t, ITooltipFlag f) {
            t.add("§7Steel fire door (2 high) on a magnetic hold-open: shuts itself on a FIRE alarm");
            t.add("§7within 24 blocks or fire within 4. Right-click: open / shut (needs 2 blocks of height).");
        }
    }
}
