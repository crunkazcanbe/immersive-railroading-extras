package com.dogpound.railmap.auto;

import cam72cam.mod.math.Vec3i;
import com.dogpound.railmap.signal.Aspect;
import com.dogpound.railmap.signal.SignalRegistry;
import com.dogpound.railmap.signal.TileSignalBridge;
import com.dogpound.railmap.signal.TileSignalMast;
import com.dogpound.railmap.signal.TileSpeedSign;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * What the engineer sees out of the window: every signal facing the train and every speed sign
 * along a route, turned into speed restrictions at a distance.
 * <p>
 * A signal or sign only counts if it faces the oncoming train — a signal for the other track
 * direction must not stop us — which is judged against the route's heading at that piece.
 */
public final class Wayside {
    /** One restriction: from {@code distance} blocks ahead, go no faster than {@code kmh}. */
    public static final class Limit {
        public final double distance;
        public final double kmh;
        /** True for a signal at Stop: the train must stand short of it. */
        public final boolean stop;
        public final String what;
        public final BlockPos where;
        /** from a lineside signal's aspect (not a speed sign): moving-block trains run past these on their authority */
        public boolean signal;

        Limit(double distance, double kmh, boolean stop, String what, BlockPos where) {
            this.distance = distance;
            this.kmh = kmh;
            this.stop = stop;
            this.what = what;
            this.where = where;
        }
    }

    /** blocks short of a red flag / derail the PTC target sits: distances are from the loco's middle, its head end is ~half a loco ahead */
    private static final double STOP_SHORT = 10;

    private Wayside() {}

    /** Signals and signs along {@code path}, nearest first. */
    public static List<Limit> read(net.minecraft.world.World world, TrackPath path) {
        List<Limit> out = new ArrayList<>();
        if (path.steps.isEmpty()) return out;
        int dim = world.provider.getDimension();

        for (TileSignalMast mast : SignalRegistry.masts(dim)) {
            if (mast.isInvalid()) continue;
            Vec3i g = mast.governedRail();
            if (g == null) continue;
            int i = path.indexOf(g);
            if (i < 0 || !governs(mast.facing(), path.headingAt(i))) continue;
            double d = at(path, i, mast.getPos());
            add(out, d, mast.aspect(), mast.getPos(), mast.style().label);
            double shortM = mast.aspect().isStop() ? com.dogpound.railmap.safety.SignalSighting.deficit(world, mast.getPos()) : 0;   // #24: a red the driver can't see in time -> brake early
            if (shortM > 0) {
                Limit cl = new Limit(Math.max(0, d - shortM), com.dogpound.railmap.safety.SignalSighting.CAUTION_KMH, false, mast.style().label + ": poor sighting - caution", mast.getPos());
                cl.signal = true;                                  // part of the signal: moving-block trains run on their authority
                out.add(cl);
            }
        }
        for (TileSignalBridge b : SignalRegistry.bridges(dim)) {
            if (b.isInvalid() || !b.isController()) continue;
            for (TileSignalBridge.Head h : b.heads()) {
                int i = path.indexOf(new Vec3i(h.rail.getX(), h.rail.getY(), h.rail.getZ()));
                if (i < 0 || !governs(b.facing(), path.headingAt(i))) continue;
                double d = at(path, i, b.getPos());
                add(out, d, h.aspect, b.getPos(), "Signal bridge");
            }
        }
        for (TileSpeedSign sign : SignalRegistry.speedSigns(dim)) {
            if (sign.isInvalid()) continue;
            BlockPos p = sign.getPos();
            double d = path.distanceTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5, 4.5);
            if (d < 0) continue;
            int i = nearestStep(path, d);
            if (!facesTrain(sign.facing(), path.headingAt(i))) continue;
            out.add(new Limit(d, sign.kmh(), false, "Speed limit " + sign.mph() + " mph", p));
        }
        // US signs (12-06): speed boards / slow-order boards / flags, and derails lying on the rail (PTC knows them)
        java.util.Set<com.dogpound.railmap.ussigns.TileUsSign> us = com.dogpound.railmap.ussigns.TileUsSign.ALL.get(dim);
        if (us != null) for (com.dogpound.railmap.ussigns.TileUsSign sign : us) {
            com.dogpound.railmap.ussigns.UsSign f = sign.face();
            if (sign.isInvalid() || f.role == com.dogpound.railmap.ussigns.UsSign.Role.NONE || f.role == com.dogpound.railmap.ussigns.UsSign.Role.ADVANCE) continue;
            BlockPos p = sign.getPos();
            double d = path.distanceTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5, 4.5);
            if (d < 0 || !facesTrain(sign.facing(), path.headingAt(nearestStep(path, d)))) continue;
            switch (f.role) {
                case STOP -> out.add(new Limit(Math.max(0, d - STOP_SHORT), 0, true, f.label, p));   // the head end stops short, not the loco's middle
                case RESUME -> out.add(new Limit(d, 999, false, f.label, p));
                default -> { double k = sign.limitKmh(); if (k > 0) out.add(new Limit(d, k, false, f.label + " " + Math.round(k / 1.609344) + " mph", p)); }
            }
        }
        java.util.Set<com.dogpound.railmap.ussigns.TileDerail> drs = com.dogpound.railmap.ussigns.TileDerail.ALL.get(dim);
        if (drs != null) for (com.dogpound.railmap.ussigns.TileDerail dr : drs) {
            if (dr.isInvalid() || !dr.onRail() || !dr.reportsToPtc()) continue;
            BlockPos p = dr.getPos();
            double d = path.distanceTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5, 3.5);
            if (d >= 0) out.add(new Limit(Math.max(0, d - STOP_SHORT), 0, true, "Derail ON the rail", p));
        }
        // disruption: stand at the last signal before a blocked stretch (or short of it where there is none)
        Object[] hit = Disruptions.onPath(dim, path);
        if (hit != null) {
            double edge = (double) hit[0];
            Disruptions.Incident in = (Disruptions.Incident) hit[1];
            double sig = -1;                                   // the last signal before it
            for (Limit l : out) if (l.signal && l.distance < edge - 5 && l.distance > sig) sig = l.distance;
            if (sig > 0) out.add(new Limit(sig, 0, true, Disruptions.why(in), in.pos()));
            out.add(new Limit(Math.max(0, edge - 25), 0, true, Disruptions.why(in), in.pos()));   // backstop if that's already behind us
        }
        for (Object[] x : com.dogpound.railmap.weather.Weather.onPath(world, path)) {   // #63-66 weather speed restrictions
            Limit wl = new Limit((double) x[0], (double) x[1], (boolean) x[2], (String) x[3], (BlockPos) x[4]);
            wl.signal = (boolean) x[5];                         // poor visibility: CBTC trains run on their in-cab authority
            out.add(wl);
        }
        for (Object[] x : com.dogpound.railmap.track.TrackHooks.restrictions(world, path))   // #13/#15 TSRs: poor track, restricted structures
            out.add(new Limit((double) x[0], (double) x[1], false, (String) x[2], (BlockPos) x[3]));
        for (Object[] x : com.dogpound.railmap.track.TrackHooks.stops(world, path))   // batch-3 #7 single-line sections: wait for the direction
            out.add(new Limit((double) x[0], (double) x[1], (boolean) x[2], (String) x[3], (BlockPos) x[4]));
        for (Object[] x : com.dogpound.railmap.planning.TempWorks.restrictions(world, path))   // next-48 #7 temporary configurations (TSR, single-line working, hand-worked LX, length)
            out.add(new Limit((double) x[0], (double) x[1], (boolean) x[2], (String) x[3], (BlockPos) x[4]));
        for (Object[] x : com.dogpound.railmap.safety.SigHooks.restrictions(world, path)) {   // batch-3 #12 balise telegrams, #46 route knowledge
            Limit bl = new Limit((double) x[0], (double) x[1], (boolean) x[2], (String) x[3], (BlockPos) x[4]);
            bl.signal = (boolean) x[5];
            out.add(bl);
        }
        out.sort((a, b) -> Double.compare(a.distance, b.distance));
        return out;
    }

    private static void add(List<Limit> out, double d, Aspect a, BlockPos pos, String label) {
        if (a == Aspect.DARK) return;                // not signalled / not computed: no restriction
        boolean stop = a.isStop();
        double kmh = stop ? 0 : a.speedKmh >= 999 ? Double.MAX_VALUE : a.speedKmh;
        Limit sl = new Limit(d, kmh, stop, label + ": " + a.label, pos);
        sl.signal = true;
        out.add(sl);
    }

    /**
     * R1 12-13: a signal mast / bridge FACING is the way its block runs (SignalEngine, Interlocking routes, the model's
     * lamps point back the other way at the train) - so the train that reads it travels along its facing. Wayside used
     * the sign rule (face toward the train), so trains obeyed the signal pointing the other way, whose aspect was worked
     * out for the block behind them.
     */
    /** R1: where along the path the signal stands (its point abreast on the line), not the start of its IR piece - on a
     *  67 m piece trains were stopped (and SPAD'd) at the piece's start, tens of metres short of the signal */
    static double at(TrackPath path, int i, BlockPos p) {
        double px = p.getX() + 0.5, pz = p.getZ() + 0.5, best = 4.5 * 4.5, bestD = -1, before = i == 0 ? 0 : path.steps.get(i - 1).distance;
        double[] q = path.steps.get(i).points;
        if (q != null && q.length >= 6) {                                    // project onto the piece's polyline (a straight is 2 points)
            double run = 0;
            for (int k = 0; k + 5 < q.length; k += 3) {
                double ax = q[k], az = q[k + 2], dx = q[k + 3] - ax, dz = q[k + 5] - az, l2 = dx * dx + dz * dz, len = Math.sqrt(l2);
                double t = l2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (pz - az) * dz) / l2));
                double ex = ax + dx * t - px, ez = az + dz * t - pz;
                if (ex * ex + ez * ez < best) { best = ex * ex + ez * ez; bestD = run + len * t; }
                run += len;
            }
            if (bestD >= 0) return before + Math.min(bestD, Math.max(0, path.steps.get(i).distance - before));
        }
        return before;
    }

    static boolean governs(EnumFacing facing, double[] heading) {
        return facing.getXOffset() * heading[0] + facing.getZOffset() * heading[1] > 0.3;
    }

    /** The sign's face points back along the track, towards the train that reads it. */
    static boolean facesTrain(EnumFacing facing, double[] heading) {
        double dot = facing.getXOffset() * heading[0] + facing.getZOffset() * heading[1];
        return dot < -0.3;
    }

    private static int nearestStep(TrackPath path, double d) {
        for (int i = 0; i < path.steps.size(); i++) if (path.steps.get(i).distance >= d) return i;
        return path.steps.size() - 1;
    }

    /**
     * Braking curve: the fastest a train may go now and still get down to {@code targetKmh}
     * within {@code distance} blocks at {@code decel} m/s².
     */
    public static double allowed(double distance, double targetKmh, double decel) {
        double vt = Math.max(0, targetKmh) / 3.6;
        double v = Math.sqrt(vt * vt + 2 * decel * Math.max(0, distance));
        return v * 3.6;
    }
}
