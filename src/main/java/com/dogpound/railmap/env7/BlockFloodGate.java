package com.dogpound.railmap.env7;

import com.dogpound.railmap.block.BlockStationDevice;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

/**
 * Flood Gate (batch 7 #91): a hydraulic drop-down flap gate in a concrete sill. OPEN it lies flat in the sill (walk and
 * drive over it); CLOSED it stands up as a solid steel wall with its seals - water cannot pass a closed gate. Place it
 * from the DRY side: the river is on the far side. The Flood Barrier Control Desk works it by its hydraulic power pack;
 * right-click with an empty hand to wind it by hand (no power needed - the hand pump on the side).
 */
public class BlockFloodGate extends BlockStationDevice {
    public static final PropertyBool CLOSED = PropertyBool.create("closed");
    private static final AxisAlignedBB SILL = new AxisAlignedBB(0, 0, 0, 1, 2 / 16.0, 1);

    public BlockFloodGate() {
        super("flood_gate", Material.IRON,
                "Flood Gate: hydraulic drop-down flap gate - lies flat in its sill open, a solid steel wall closed",
                "Place it from the DRY side (the river beyond). The Flood Barrier Control Desk closes / opens it; empty hand = hand pump");
        setHardness(6f);
        setResistance(60f);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH).withProperty(CLOSED, false));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING, CLOSED); }
    @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(meta & 3)).withProperty(CLOSED, (meta & 4) != 0); }
    @Override public int getMetaFromState(IBlockState s) { return s.getValue(FACING).getHorizontalIndex() | (s.getValue(CLOSED) ? 4 : 0); }

    @Override public boolean isOpaqueCube(IBlockState s) { return false; }
    @Override public boolean isFullCube(IBlockState s) { return false; }
    @Override public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return s.getValue(CLOSED) ? FULL_BLOCK_AABB : SILL; }
    @Override public AxisAlignedBB getCollisionBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return s.getValue(CLOSED) ? FULL_BLOCK_AABB : SILL; }

    public static boolean closed(IBlockState s) { return s.getBlock() instanceof BlockFloodGate && s.getValue(CLOSED); }
    /** the river side of the gate (it was placed from the dry side) */
    public static EnumFacing river(IBlockState s) { return s.getValue(FACING).getOpposite(); }

    /** swing the gate; false = something stands in its way */
    public static boolean set(World w, BlockPos p, boolean close) {
        IBlockState s = w.getBlockState(p);
        if (!(s.getBlock() instanceof BlockFloodGate)) return false;
        if (s.getValue(CLOSED) == close) return true;
        if (close && !w.getEntitiesWithinAABB(net.minecraft.entity.Entity.class, new AxisAlignedBB(p).shrink(0.05)).isEmpty()) return false;
        w.setBlockState(p, s.withProperty(CLOSED, close), 3);
        w.playSound(null, p, close ? SoundEvents.BLOCK_IRON_DOOR_CLOSE : SoundEvents.BLOCK_IRON_DOOR_OPEN, SoundCategory.BLOCKS, 1f, 0.5f);
        return true;
    }

    @Override
    public boolean onBlockActivated(World w, BlockPos p, IBlockState s, EntityPlayer pl, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (!pl.getHeldItem(hand).isEmpty()) return false;
        if (w.isRemote) return true;
        boolean close = !s.getValue(CLOSED);
        String r = set(w, p, close) ? (close ? "§eGate wound CLOSED by the hand pump" : "§aGate wound OPEN by the hand pump") : "§cSomething is standing in the gate - it can't close";
        if (!r.startsWith("§c")) com.dogpound.railmap.alarm.Recorder.event(w, "Flood gate " + p.getX() + "," + p.getZ() + (close ? " closed" : " opened") + " by hand (" + pl.getName() + ")");
        pl.sendStatusMessage(new TextComponentString(r), true);
        return true;
    }
}
