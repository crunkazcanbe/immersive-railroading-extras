package com.dogpound.railmap.trk7;

import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.immersiverailroading.tile.TileRail;
import com.dogpound.railmap.track.Rails;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 K shared helpers: walking the real Immersive Railroading track a works machine stands on (the block above
 * the rail, facing along the line, like the 6a tamper), the trains near a worksite, and the restart panels' signal
 * holds (TrackHooks.holds calls {@link #holds}).
 */
public final class Trk7 {
    private Trk7() {}

    /**
     * The rail blocks of the line under a machine standing one block above the rail, one per metre from -R to +R
     * along `along` (a rail block within one block either side covers gentle curves). Ordered from -R to +R.
     */
    public static List<BlockPos> railLine(World w, BlockPos machine, EnumFacing along, int R) {
        List<BlockPos> out = new ArrayList<>();
        EnumFacing lat = along.rotateY();
        for (int k = -R; k <= R; k++) {
            BlockPos c = machine.offset(along, k);
            BlockPos hit = null;
            for (int dy = 0; dy <= 2 && hit == null; dy++)
                for (int l : new int[]{0, -1, 1}) {
                    BlockPos p = c.offset(lat, l).down(dy);
                    if (w.isBlockLoaded(p) && Rails.pieceAt(w, p) != null) { hit = p; break; }
                }
            if (hit != null) out.add(hit);
        }
        return out;
    }

    /** the distinct IR track pieces (their origin blocks) under a list of rail blocks, in order */
    public static List<BlockPos> pieces(World w, List<BlockPos> line) {
        Map<Long, BlockPos> m = new LinkedHashMap<>();
        for (BlockPos p : line) { TileRail r = Rails.pieceAt(w, p); if (r != null) { BlockPos k = Rails.pos(r); m.putIfAbsent(k.toLong(), k); } }
        return new ArrayList<>(m.values());
    }

    /** how many rail blocks wide the track is to one side of this rail block (to its outer edge) */
    public static int edge(World w, BlockPos rail, EnumFacing side) {
        int k = 1;
        while (k <= 4 && Rails.pieceAt(w, rail.offset(side, k)) != null) k++;
        return k;
    }

    /** IR stock within r of a point: null = none; else its name (moving = only stock rolling faster than 0.5 km/h) */
    public static String stockNear(World w, BlockPos c, int r, boolean moving) {
        try {
            for (EntityRollingStock s : cam72cam.mod.world.World.get(w).getEntities(EntityRollingStock.class)) {
                if (s.isDead()) continue;
                cam72cam.mod.math.Vec3d v = s.getPosition();
                if (c.distanceSq(v.x, v.y, v.z) > (double) r * r) continue;
                if (moving) { cam72cam.mod.math.Vec3d m = s.getVelocity(); if (m == null || Math.sqrt(m.x * m.x + m.z * m.z) * 20 * 3.6 < 0.5) continue; }
                return Rails.name(s);
            }
        } catch (LinkageError | RuntimeException ignored) { }
        return null;
    }

    /** every IR vehicle within r: {name, moving} */
    public static List<String[]> stockList(World w, BlockPos c, int r) {
        List<String[]> out = new ArrayList<>();
        try {
            for (EntityRollingStock s : cam72cam.mod.world.World.get(w).getEntities(EntityRollingStock.class)) {
                if (s.isDead()) continue;
                cam72cam.mod.math.Vec3d v = s.getPosition();
                if (c.distanceSq(v.x, v.y, v.z) > (double) r * r) continue;
                cam72cam.mod.math.Vec3d m = s.getVelocity();
                double kmh = m == null ? 0 : Math.sqrt(m.x * m.x + m.z * m.z) * 20 * 3.6;
                out.add(new String[]{Rails.name(s), kmh >= 0.5 ? "MOVING" : "STANDING", String.format(Locale.ROOT, "%.0f", kmh)});
            }
        } catch (LinkageError | RuntimeException ignored) { }
        return out;
    }

    /** loaded tiles of a kind within r of a point */
    public static <T> List<T> near(World w, BlockPos c, double r, Class<T> k) {
        List<T> out = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
            if (k.isInstance(t) && !t.isInvalid() && t.getPos().distanceSq(c) <= r * r) out.add(k.cast(t));
        return out;
    }

    // ---- restart panels hold their region's signals (SafetyHolds via TrackHooks) ---------------------------------
    private static final Set<TileRestartPanel> PANELS = Collections.newSetFromMap(new WeakHashMap<>());
    static void add(TileRestartPanel p) { PANELS.add(p); }
    static void remove(TileRestartPanel p) { PANELS.remove(p); }

    public static void holds(World w, Map<Long, String> hold, List<Object[]> zones) {
        if (!Trk7Config.restartHoldsSignals) return;
        for (TileRestartPanel p : new ArrayList<>(PANELS)) {
            if (p.isInvalid() || p.getWorld() != w) continue;
            try { p.holds(zones); } catch (RuntimeException ignored) { }
        }
    }
}
