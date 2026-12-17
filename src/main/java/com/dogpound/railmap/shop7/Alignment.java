package com.dogpound.railmap.shop7;

import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.mod.math.Vec3d;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Bogie geometry (#72). Each bogie has a tram (difference of the wheelbase diagonals, mm), an axle parallelism / yaw
 * (mrad) and four corner ride heights (mm off nominal; the primary springs sag with km, a shim under a spring lifts
 * it 1 mm). The corner heights set the wheel loads: a diagonal twist of 1 mm moves about 1.1 % of the load from one
 * diagonal pair to the other (dQ/Q). All of it drifts with the km the vehicle runs (each bogie its own way, from its
 * id) and a little with wheel and bearing wear; the rig measures it and the fitter adjusts it out. Out of tolerance
 * it costs wheels (flanging, from tram / yaw) and bearings (overloaded corners) - Wear asks wheelFactor / bearingFactor.
 * Corners: 1 front left, 2 front right, 3 rear right, 4 rear left.
 */
public final class Alignment {
    private Alignment() {}

    /** units the rig's drive rollers are spinning (for the vibration analyzer): unit -> until tick */
    static final Map<UUID, Long> ROT = new HashMap<>();
    public static final double ROT_KMH = 30;

    public static boolean rotating(World w, UUID u) { Long t = ROT.get(u); return t != null && t >= w.getTotalWorldTime(); }

    /** -1..1, fixed per vehicle + key */
    static double seed(UUID u, int k) {
        long h = u.getMostSignificantBits() * 31 + u.getLeastSignificantBits() + k * 0x9E3779B97F4A7C15L;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return ((h & 0xFFFFL) / 65535.0) * 2 - 1;
    }

    /** the vehicle's alignment record; first sight = aligned now with a small factory residual */
    public static Shop7Data.Align of(World w, UUID u, double kmNow) {
        Shop7Data d = Shop7Data.get(w);
        Shop7Data.Align a = d.align.get(u);
        if (a == null) {
            a = new Shop7Data.Align();
            a.kmAt = kmNow;
            for (int b = 0; b < 2; b++) {
                a.tram[b] = (float) (seed(u, 40 + b) * 0.4);
                a.yaw[b] = (float) (seed(u, 42 + b) * 0.2);
                for (int c = 0; c < 4; c++) a.h[b][c] = (float) (seed(u, 44 + b * 4 + c) * 0.5);
            }
            d.align.put(u, a);
            d.markDirty();
        }
        return a;
    }

    static double k1000(Shop7Data.Align a, double km) { return Math.max(0, km - a.kmAt) / 1000.0 * Shop7Config.alignDriftPer1000km / 0.6; }

    /** tram mm, bogie b */
    public static double tram(UUID u, Shop7Data.Align a, int b, double km, float wheelWear) {
        double s = seed(u, b);
        return a.tram[b] + Math.signum(s) * (0.3 + 0.7 * Math.abs(s)) * 0.6 * k1000(a, km) + Math.signum(s) * wheelWear * 0.008;
    }

    /** axle parallelism mrad, bogie b */
    public static double yaw(UUID u, Shop7Data.Align a, int b, double km) {
        double s = seed(u, 10 + b);
        return a.yaw[b] + Math.signum(s) * (0.3 + 0.7 * Math.abs(s)) * 0.25 * k1000(a, km);
    }

    /** ride height off nominal mm, bogie b corner c (0..3) - springs sag, shims lift */
    public static double ride(UUID u, Shop7Data.Align a, int b, int c, double km, float bearingWear) {
        double s = Math.abs(seed(u, 20 + b * 4 + c));
        return a.h[b][c] - (0.3 + 0.7 * s) * 0.9 * k1000(a, km) - (c == (int) ((seed(u, 30 + b) + 1) * 1.99) ? bearingWear * 0.012 : 0);
    }

    /** diagonal wheel-load imbalance dQ/Q % (+ = corners 1 + 3 heavy) */
    public static double twist(UUID u, Shop7Data.Align a, int b, double km, float bearingWear) {
        double h1 = ride(u, a, b, 0, km, bearingWear), h2 = ride(u, a, b, 1, km, bearingWear), h3 = ride(u, a, b, 2, km, bearingWear), h4 = ride(u, a, b, 3, km, bearingWear);
        return ((h1 + h3) - (h2 + h4)) / 2 * 1.1;
    }

    /** wheel load of corner c in kN for a vehicle of this mass and axle count (each corner carries axles/2 wheels) */
    public static double wheelLoad(double twistPct, int c, double tonnes, int axles) {
        double q0 = tonnes * 9.81 / Math.max(2, axles * 2);
        double s = (c == 0 || c == 2) ? 1 : -1;
        return q0 * (1 + s * twistPct / 100);
    }

    /** the worst out-of-tolerance ratio of tram / yaw over both bogies (1 = on the limit) */
    public static double squareRatio(UUID u, Shop7Data.Align a, double km, float wheelWear) {
        double r = 0;
        for (int b = 0; b < 2; b++) r = Math.max(r, Math.max(Math.abs(tram(u, a, b, km, wheelWear)) / Shop7Config.tramTolMm, Math.abs(yaw(u, a, b, km)) / Shop7Config.yawTolMrad));
        return r;
    }

    public static double loadRatio(UUID u, Shop7Data.Align a, double km, float bearingWear) {
        double r = 0;
        for (int b = 0; b < 2; b++) {
            r = Math.max(r, Math.abs(twist(u, a, b, km, bearingWear)) / Shop7Config.loadTolPct);
            for (int c = 0; c < 4; c++) r = Math.max(r, Math.abs(ride(u, a, b, c, km, bearingWear)) / Shop7Config.rideTolMm * 0.8);
        }
        return r;
    }

    static double ramp(double ratio, double max) { return 1 + (max - 1) * Math.max(0, Math.min(1, (ratio - 1) / 2)); }

    /** server/Wear: wheel wear multiplier for this vehicle (1 = in tolerance) */
    public static double wheelFactor(World w, UUID u, double km, float wheelWear) {
        if (!Shop7Config.alignmentWear) return 1;
        try { return ramp(squareRatio(u, of(w, u, km), km, wheelWear), Shop7Config.alignWearMax); } catch (RuntimeException e) { return 1; }
    }

    /** server/Wear: bearing wear multiplier for this vehicle */
    public static double bearingFactor(World w, UUID u, double km, float bearingWear) {
        if (!Shop7Config.alignmentWear) return 1;
        try { return ramp(loadRatio(u, of(w, u, km), km, bearingWear), 1 + (Shop7Config.alignWearMax - 1) * 0.6); } catch (RuntimeException e) { return 1; }
    }

    /** the 2X (misalignment) vibration share 0..1 the analyzer sees */
    public static double misalignVib(World w, UUID u, double km, float wheelWear) {
        Shop7Data.Align a = Shop7Data.get(w).align.get(u);
        return a == null ? 0 : Math.min(2.5, squareRatio(u, a, km, wheelWear));
    }

    // ---- vehicles ------------------------------------------------------------------------------------------------------
    /** the rolling stock nearest pos (within reach horizontally, 3 vertically); standing = only ones not moving */
    public static EntityRollingStock near(World w, BlockPos pos, double reach, boolean standing) {
        EntityRollingStock best = null;
        double bd = reach * reach;
        try {
            for (EntityRollingStock s : cam72cam.mod.world.World.get(w).getEntities(EntityRollingStock.class)) {
                Vec3d p = s.getPosition();
                double d = pos.distanceSqToCenter(p.x, pos.getY() + 0.5, p.z);
                if (s.isDead() || Math.abs(p.y - pos.getY()) > 3 || d > bd) continue;
                if (standing && kmh(s) > 0.5) continue;
                bd = d; best = s;
            }
        } catch (LinkageError | RuntimeException ignored) { }
        return best;
    }

    public static double kmh(EntityRollingStock s) {
        try { return s instanceof EntityMoveableRollingStock m && m.getCurrentSpeed() != null ? Math.abs(m.getCurrentSpeed().metric()) : 0; } catch (RuntimeException e) { return 0; }
    }

    public static String name(World w, EntityRollingStock s) {
        String n = com.dogpound.railmap.depot.FleetData.get(w).unit(s.getUUID()).name;
        if (n == null || n.isEmpty()) try { n = s.getDefinition().name(); } catch (RuntimeException e) { n = "vehicle"; }
        return n;
    }
}
