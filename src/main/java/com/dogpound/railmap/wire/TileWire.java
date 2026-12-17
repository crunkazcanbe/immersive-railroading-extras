package com.dogpound.railmap.wire;

import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.AxisAlignedBB;

/** One block of Instrument Wire: up to 16 colours laid side by side on the floor, or a Bundled Cable (all 16). */
public class TileWire extends TileEntity {
    private int mask;

    public boolean bundled() { return world != null && world.getBlockState(pos).getBlock() instanceof BlockWire b && b.bundled; }
    /** 12-12 Trunk Cable (12 V + mains + all 16 signal colours, data rides them) or its Breakout Box */
    public boolean trunk() { return world != null && world.getBlockState(pos).getBlock() instanceof BlockTrunk; }
    public boolean breakout() { return world != null && world.getBlockState(pos).getBlock() instanceof BlockTrunk b && b.breakout; }
    public int mask() { return trunk() ? 0x1FFFF : bundled() ? 0xFFFF : mask; }
    public boolean has(int c) { return c >= 0 && c <= WireNet.POWER && (mask() >> c & 1) != 0; }
    public int count() { return Integer.bitCount(mask()); }

    public boolean add(int c) {
        if (has(c)) return false;
        mask |= 1 << c; sync(); return true;
    }

    /** pull the last-laid colour out; -1 if none left */
    public int removeLast() {
        if (mask == 0) return -1;
        int c = 31 - Integer.numberOfLeadingZeros(mask);
        mask &= ~(1 << c); sync();
        return c;
    }
    public int rawMask() { return mask; }

    /** a trunk brings its mains conductor's spec up to date when its chunk loads (no neighbour lookups here: the chunk's
     *  tile map is being walked - touching a neighbour's tile crashed the server with a ConcurrentModificationException) */
    @Override public void onLoad() {
        if (world == null || world.isRemote || !trunk()) return;
        com.dogpound.railmap.grid.GridData d = com.dogpound.railmap.grid.GridData.get(world);
        com.dogpound.railmap.grid.GridData.Node n = d.node(pos);
        if (n != null && !BlockTrunk.SPEC.equals(n.spec)) { n.spec = BlockTrunk.SPEC; d.touch(); }
    }

    public void sync() {
        markDirty();
        if (world != null) { IBlockState s = world.getBlockState(pos); world.notifyBlockUpdate(pos, s, s, 3); world.markBlockRangeForRenderUpdate(pos.add(-1, -1, -1), pos.add(1, 1, 1)); }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound t) { super.writeToNBT(t); t.setInteger("mask", mask); return t; }
    @Override public void readFromNBT(NBTTagCompound t) { super.readFromNBT(t); mask = t.getInteger("mask"); }
    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager n, SPacketUpdateTileEntity p) { readFromNBT(p.getNbtCompound()); }
    @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(pos).grow(0.1); }
}
