package com.dogpound.railmap.big;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

/**
 * One invisible block of a full-size machine: which master it belongs to (an offset, so a moved structure can't point
 * elsewhere) and the boxes of the machine inside it, already turned to the master's facing (block units).
 */
public class TileBigPart extends TileEntity {
    private int mx, my, mz;
    private boolean set;
    AxisAlignedBB[] boxes = new AxisAlignedBB[0];
    AxisAlignedBB union = FULL;
    static final AxisAlignedBB FULL = new AxisAlignedBB(0, 0, 0, 1, 1, 1);

    void init(BlockPos master, AxisAlignedBB[] b) {
        mx = master.getX() - pos.getX(); my = master.getY() - pos.getY(); mz = master.getZ() - pos.getZ();
        set = true;
        setBoxes(b);
        markDirty();
    }

    private void setBoxes(AxisAlignedBB[] b) {
        boxes = b;
        AxisAlignedBB u = null;
        for (AxisAlignedBB x : b) u = u == null ? x : u.union(x);
        union = u == null ? FULL : u;
    }

    /** the master, or null before it was set (a half-built structure is never torn down by mistake) */
    public BlockPos master() { return set ? pos.add(mx, my, mz) : null; }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        super.writeToNBT(t);
        if (!set) return t;
        t.setIntArray("m", new int[]{mx, my, mz});
        NBTTagList l = new NBTTagList();
        for (AxisAlignedBB b : boxes) for (double v : new double[]{b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ}) l.appendTag(new NBTTagFloat((float) v));
        t.setTag("b", l);
        return t;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        super.readFromNBT(t);
        int[] m = t.getIntArray("m");
        set = m.length == 3;
        if (!set) return;
        mx = m[0]; my = m[1]; mz = m[2];
        NBTTagList l = t.getTagList("b", 5);
        AxisAlignedBB[] b = new AxisAlignedBB[l.tagCount() / 6];
        for (int i = 0; i < b.length; i++)
            b[i] = new AxisAlignedBB(l.getFloatAt(i * 6), l.getFloatAt(i * 6 + 1), l.getFloatAt(i * 6 + 2), l.getFloatAt(i * 6 + 3), l.getFloatAt(i * 6 + 4), l.getFloatAt(i * 6 + 5));
        setBoxes(b);
    }

    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager n, SPacketUpdateTileEntity p) { readFromNBT(p.getNbtCompound()); }
}
