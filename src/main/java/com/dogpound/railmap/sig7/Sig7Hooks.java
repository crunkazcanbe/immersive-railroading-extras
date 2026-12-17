package com.dogpound.railmap.sig7;

import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.mod.math.Vec3d;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.newrail6.NR6Tile;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Where batch 7 C plugs into the existing railway (one guarded line at each call site). */
public final class Sig7Hooks {
    private Sig7Hooks() {}

    /** per loco: last position {x, y, z} and its smoothed grade, % */
    private static final Map<UUID, double[]> TRACK = new HashMap<>();
    private static boolean warned;

    /** the grade this loco has been climbing (+) or descending (-), % - measured from its own movement */
    public static double grade(UUID loco) { double[] t = TRACK.get(loco); return t == null ? 0 : t[3]; }

    static void measure(Locomotive l) {
        Vec3d p = l.getPosition();
        double[] t = TRACK.get(l.getUUID());
        if (t == null) { TRACK.put(l.getUUID(), new double[]{p.x, p.y, p.z, 0}); return; }
        double h = Math.hypot(p.x - t[0], p.z - t[2]);
        if (h < 2) return;                                                 // wait for 2 m of travel
        double g = Math.max(-8, Math.min(8, (p.y - t[1]) / h * 100));
        t[3] = t[3] * 0.6 + g * 0.4;
        t[0] = p.x; t[1] = p.y; t[2] = p.z;
        if (TRACK.size() > 512) TRACK.clear();
    }

    /**
     * auto.Protection: the deceleration to brake this train to. An ISSUED braking curve (the nearest calculator covering
     * the train) replaces protection's fixed one; else {@code dflt}.
     */
    public static double decel(World w, Locomotive loco, double dflt, double kmh) {
        if (!Sig7Config.curveFeedsProtection) return dflt;
        try {
            measure(loco);
            Vec3d p = loco.getPosition();
            TileCurveCalc best = null;
            double bd = Double.MAX_VALUE;
            for (TileCurveCalc c : NR6Tile.live(w, TileCurveCalc.class)) {
                if (!c.issued() || !c.covers(p.x, p.z)) continue;
                double d = c.getPos().distanceSqToCenter(p.x, p.y, p.z);
                if (d < bd) { bd = d; best = c; }
            }
            return best == null ? dflt : best.decelFor(w, loco, kmh, grade(loco.getUUID()));
        } catch (LinkageError | RuntimeException e) {
            if (!warned) { warned = true; RailMap.LOG.warn("[irextras] braking curve hook failed: {}", e.toString()); }
            return dflt;
        }
    }
}
