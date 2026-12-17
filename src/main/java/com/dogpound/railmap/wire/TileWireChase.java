package com.dogpound.railmap.wire;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;

/** A Wire Chase Wall: every wire colour and the 12 V pair run hidden inside it; it can look like any block. */
public class TileWireChase extends TileEntity {
    public String camo = "";
    public int camoMeta;
    /** faces with a hole drilled through (bit per EnumFacing index): wire only goes in / out where there's a hole */
    public int holes;
    /** a power cable pulled through the chase (requested feature): its conductor spec
     *  key, "-" = the legacy cable, "" = none. The chase is then a cable node of the grid that joins only at its holes
     *  (and the chase blocks next to it carrying power too) */
    public String power = "";
    public boolean hasPower() { return !power.isEmpty(); }

    /** faces power may leave by: drilled holes, plus a neighbouring chase that also carries a power cable (inside the wall) */
    public int powerSides() {
        int m = holes;
        if (world != null) for (net.minecraft.util.EnumFacing f : net.minecraft.util.EnumFacing.values())
            if (world.getTileEntity(pos.offset(f)) instanceof TileWireChase o && o.hasPower()) m |= 1 << f.getIndex();
        return m;
    }

    /** server: (re)register the pulled-through cable with the grid, with the faces it may join at */
    public void gridSync() {
        if (world == null || world.isRemote) return;
        com.dogpound.railmap.grid.GridData d = com.dogpound.railmap.grid.GridData.get(world);
        if (!hasPower()) { if (d.node(pos) != null && d.node(pos).kind == com.dogpound.railmap.grid.GridKind.CABLE) d.remove(pos); return; }
        com.dogpound.railmap.grid.GridData.Node n = d.node(pos);
        if (n == null) { d.add(pos, com.dogpound.railmap.grid.GridKind.CABLE); n = d.node(pos); n.temp = 20; }
        n.spec = "-".equals(power) ? "" : power;
        n.sides = powerSides();
        d.touch();
    }

    public boolean hole(net.minecraft.util.EnumFacing f) { return (holes >> f.getIndex() & 1) != 0; }
    public void setHole(net.minecraft.util.EnumFacing f, boolean on) { holes = on ? holes | 1 << f.getIndex() : holes & ~(1 << f.getIndex()); sync(); gridSync(); }

    /** can wire pass between this chase and the thing on face f? Another chase (inside the wall) or a gauge / panel /
     *  radio mounted over the face always can (its case covers the hole); anything else needs a drilled hole */
    public boolean opensTo(net.minecraft.util.EnumFacing f) {
        if (hole(f) || world == null) return true;
        TileEntity t = world.getTileEntity(pos.offset(f));
        return t instanceof TileWireChase || t instanceof com.dogpound.railmap.grid.TileInstrument || t instanceof IWiredGear || t instanceof TileGaugePanel || t instanceof TileRadio
                || t instanceof com.dogpound.railmap.block.TileDataLink;
    }

    public IBlockState camoState() {
        if (camo.isEmpty()) return null;
        Block b = Block.REGISTRY.getObject(new ResourceLocation(camo));
        if (b == null || b == net.minecraft.init.Blocks.AIR) return null;
        try { return b.getStateFromMeta(camoMeta); } catch (Exception e) { return b.getDefaultState(); }
    }

    /** keep this tile (and its disguise / holes) when the block flips between plain and disguised - Forge would replace it */
    @Override
    public boolean shouldRefresh(net.minecraft.world.World w, net.minecraft.util.math.BlockPos p, IBlockState oldState, IBlockState newState) {
        return oldState.getBlock() != newState.getBlock();
    }

    public void sync() {
        markDirty();
        if (world != null) { IBlockState s = world.getBlockState(pos); world.notifyBlockUpdate(pos, s, s, 3); world.markBlockRangeForRenderUpdate(pos.add(-1, -1, -1), pos.add(1, 1, 1)); }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound t) { super.writeToNBT(t); t.setString("camo", camo); t.setInteger("camoMeta", camoMeta); t.setInteger("holes", holes); t.setString("power", power); return t; }
    @Override public void readFromNBT(NBTTagCompound t) { super.readFromNBT(t); camo = t.getString("camo"); camoMeta = t.getInteger("camoMeta"); holes = t.getInteger("holes"); power = t.getString("power"); }
    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager n, SPacketUpdateTileEntity p) { readFromNBT(p.getNbtCompound()); }
}
