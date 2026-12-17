package com.dogpound.railmap.infra;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * 12-11 her review ("I see the wire end before touching the machine"): does the single-block device at p take its mains
 * from a grid cable touching it? Then the Power Cable runs right up to it (BlockGrid.conn) and GearInlets draws its
 * mains inlet where the cable lands. Same on both sides: a GearSupply table entry, or a tile carrying its own Supply /
 * Mains / GridFeed (the classes that look for "the grid cable touching it").
 */
public final class MainsGear {
    private MainsGear() {}

    private static final ClassValue<Boolean> OWN = new ClassValue<Boolean>() {
        @Override protected Boolean computeValue(Class<?> c) {
            for (Class<?> k = c; k != null && k != TileEntity.class; k = k.getSuperclass())
                for (java.lang.reflect.Field f : k.getDeclaredFields()) {
                    Class<?> t = f.getType();
                    if (t == Supply.class || t == com.dogpound.railmap.depot.Mains.class || t == com.dogpound.railmap.track.GridFeed.class) return true;
                }
            return false;
        }
    };

    public static boolean takes(IBlockAccess w, BlockPos p) {
        TileEntity t = w.getTileEntity(p);
        if (t == null || t instanceof com.dogpound.railmap.grid.TileGrid || t instanceof com.dogpound.railmap.big.TileBigPart
                || t instanceof com.dogpound.railmap.big.TileBigPort || t instanceof com.dogpound.railmap.wire.TileWire
                || t instanceof com.dogpound.railmap.factory.machine.TileMachine) return false;
        if (com.dogpound.railmap.big.BlockBigMachine.formed(w.getBlockState(p))) return false;   // a multiblock: its Power Inlet port
        ResourceLocation rl = w.getBlockState(p).getBlock().getRegistryName();
        if (rl != null && GearSupply.of(rl.getPath()) != null) return true;
        return OWN.get(t.getClass());
    }
}
