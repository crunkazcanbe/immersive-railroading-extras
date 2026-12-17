package com.dogpound.railmap.irmb9;

import cam72cam.immersiverailroading.tile.TileMultiblock;
import cam72cam.mod.block.BlockEntity;
import cam72cam.mod.energy.IEnergy;
import cam72cam.mod.math.Vec3i;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;

/**
 * Batch 9 #11: reading and driving Immersive Railroading's own multiblock tiles from IR Extras, through IR's public
 * TileMultiblock API (craft progress / mode / item, container, energy). The one private thing needed - which part of
 * the structure a tile is (its offset) - is read by reflection, so her IR fork is left untouched.
 */
public final class IrMb {
    private IrMb() {}

    private static Field offField;
    private static Method offGetter;
    private static boolean looked;

    /** the TileMultiblock at p, or null (unloaded, not IR, not formed) */
    public static TileMultiblock at(World w, BlockPos p) {
        if (p == null || !w.isBlockLoaded(p)) return null;
        TileEntity t = w.getTileEntity(p);
        if (t instanceof cam72cam.mod.block.tile.TileEntity u && !t.isInvalid()) {
            BlockEntity be = u.instance();
            if (be instanceof TileMultiblock m && m.isLoaded()) return m;
        }
        return null;
    }

    /** where in its structure this tile is (IR's private offset) */
    public static int[] offset(TileMultiblock m) {
        try {
            if (!looked) {
                looked = true;
                try { offField = TileMultiblock.class.getDeclaredField("offset"); offField.setAccessible(true); }
                catch (NoSuchFieldException e) {
                    for (Method k : TileMultiblock.class.getMethods()) if (k.getName().endsWith("$get$offset") && k.getParameterCount() == 0) offGetter = k;
                }
            }
            Object o = offField != null ? offField.get(m) : offGetter != null ? offGetter.invoke(m) : null;
            return o instanceof Vec3i v ? new int[]{v.x, v.y, v.z} : null;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    public static long origin(TileMultiblock m) {
        try { return m.getOrigin().internal().toLong(); } catch (RuntimeException e) { return Long.MIN_VALUE; }
    }

    static boolean same(int[] a, int[] b) { return a != null && b != null && a[0] == b[0] && a[1] == b[1] && a[2] == b[2]; }

    public enum Role { CRAFTER, IN, OUT, POWER, FLUID }

    /** the role tiles of one formed machine (positions), found among the loaded tiles */
    public static Map<Role, BlockPos> roles(World w, IrKind k, long origin) {
        Map<Role, BlockPos> r = new EnumMap<>(Role.class);
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
            if (!(t instanceof cam72cam.mod.block.tile.TileEntity u) || t.isInvalid()) continue;
            if (!(u.instance() instanceof TileMultiblock m) || !m.isLoaded() || !k.ir.equals(m.getName()) || origin(m) != origin) continue;
            int[] o = offset(m);
            if (same(o, k.crafter)) r.put(Role.CRAFTER, t.getPos());
            if (same(o, k.in)) r.put(Role.IN, t.getPos());
            if (same(o, k.out)) r.put(Role.OUT, t.getPos());
            if (same(o, k.power)) r.put(Role.POWER, t.getPos());
            if (same(o, k.fluid)) r.put(Role.FLUID, t.getPos());
        }
        return r;
    }

    /** the origin of the nearest formed machine of this kind within r blocks (MIN_VALUE = none) */
    public static long nearest(World w, IrKind k, BlockPos at, int r) {
        long best = Long.MIN_VALUE;
        double bd = (double) r * r;
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
            if (!(t instanceof cam72cam.mod.block.tile.TileEntity u) || t.isInvalid()) continue;
            if (!(u.instance() instanceof TileMultiblock m) || !m.isLoaded() || !k.ir.equals(m.getName())) continue;
            double d = t.getPos().distanceSq(at);
            if (d <= bd) { bd = d; best = origin(m); }
        }
        return best;
    }

    public static IEnergy energy(TileMultiblock m) {
        try { return m == null ? null : m.getEnergy(null); } catch (RuntimeException e) { return null; }
    }

    /** RF a tick IR's machines draw while working */
    public static int powerRequired() {
        return (int) Math.ceil(32 * cam72cam.immersiverailroading.Config.ConfigBalance.machinePowerFactor);
    }

    /** molten volume a full casting basin holds */
    public static double basinMax() { return cam72cam.immersiverailroading.multiblock.CastingMultiblock.max_volume; }
}
