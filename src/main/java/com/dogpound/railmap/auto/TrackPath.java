package com.dogpound.railmap.auto;

import cam72cam.immersiverailroading.library.SwitchState;
import cam72cam.immersiverailroading.library.TrackItems;
import cam72cam.immersiverailroading.tile.TileRail;
import cam72cam.immersiverailroading.tile.TileRailBase;
import cam72cam.immersiverailroading.util.SwitchUtil;
import cam72cam.mod.math.Vec3i;
import cam72cam.mod.world.World;
import com.dogpound.railmap.signal.TrackFollower;

import java.util.ArrayList;
import java.util.PriorityQueue;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A route along real track: the pieces in order, the distance to each, and how every switch on
 * the way has to lie. Built two ways:
 * <ul>
 *   <li>{@link #find} — search every leg at every junction for a way to a target (a station,
 *       a signal). This is what lets a driverless train, or a dispatcher's route, get
 *       anywhere on the railroad.</li>
 *   <li>{@link #ahead} — follow the switches as they lie right now, the way a train would
 *       actually go. Train protection uses this for trains a person is driving.</li>
 * </ul>
 * Distances are in blocks, which in Immersive Railroading are metres.
 */
public final class TrackPath {
    /** One piece of the route. */
    public static final class Step {
        public final Vec3i pos;
        public final double[] points;
        /** Distance from the start of the route to the far end of this piece. */
        public final double distance;

        Step(Vec3i pos, double[] points, double distance) {
            this.pos = pos;
            this.points = points;
            this.distance = distance;
        }
    }

    public final List<Step> steps = new ArrayList<>();
    /** Switch piece position → the way it must lie for this route. */
    public final Map<Vec3i, SwitchState> switches = new LinkedHashMap<>();
    public double length;
    /** Set by {@link #find}: the step index where the target was reached, else -1. */
    public int targetIndex = -1;
    /** R4: the search ran into track in unloaded chunks before reaching the target - this route only goes that far
     *  (a driverless train drives to its end on a braking curve and replans as the chunks load ahead of it) */
    public boolean partial;

    /** Distance along the route to the point nearest (x,z), or -1 if the route never passes within {@code radius}. */
    public double distanceTo(double x, double y, double z, double radius) {
        double r2 = radius * radius;
        double before = 0;
        for (Step s : steps) {
            if (s.points != null) {
                for (int i = 0; i < s.points.length; i += 3) {
                    if (Math.abs(s.points[i + 1] - y) > 4) continue;
                    double dx = s.points[i] - x, dz = s.points[i + 2] - z;
                    if (dx * dx + dz * dz <= r2) {
                        double frac = s.points.length <= 3 ? 1 : (double) i / (s.points.length - 3);
                        return before + (s.distance - before) * frac;
                    }
                }
            }
            before = s.distance;
        }
        return -1;
    }

    public boolean contains(Vec3i pos) {
        for (Step s : steps) if (s.pos.equals(pos)) return true;
        return false;
    }

    /** Index of the step for this piece, or -1. */
    public int indexOf(Vec3i pos) {
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).pos.equals(pos)) return i;
        return -1;
    }

    /** Direction of travel (unit x,z) through step {@code i}. */
    public double[] headingAt(int i) {
        Step s = steps.get(i);
        double[] p = s.points;
        if (p == null || p.length < 6) {
            if (i + 1 < steps.size()) {
                Vec3i a = s.pos, b = steps.get(i + 1).pos;
                return norm(b.x - a.x, b.z - a.z);
            }
            return new double[]{ 0, 0 };
        }
        // Points are stored in piece order, which may run against travel: orient by the next piece.
        double fx = p[p.length - 3] - p[0], fz = p[p.length - 1] - p[2];
        if (i + 1 < steps.size()) {
            Vec3i n = steps.get(i + 1).pos;
            double toNextA = sq(p[0] - n.x - 0.5, p[2] - n.z - 0.5);
            double toNextB = sq(p[p.length - 3] - n.x - 0.5, p[p.length - 1] - n.z - 0.5);
            if (toNextA < toNextB) { fx = -fx; fz = -fz; }
        } else if (i > 0) {
            Vec3i b = steps.get(i - 1).pos;
            double fromA = sq(p[0] - b.x - 0.5, p[2] - b.z - 0.5);
            double fromB = sq(p[p.length - 3] - b.x - 0.5, p[p.length - 1] - b.z - 0.5);
            if (fromB < fromA) { fx = -fx; fz = -fz; }
        }
        return norm(fx, fz);
    }

    // ---- building ------------------------------------------------------------------------

    /** Follow the track the way the points lie now, up to {@code budget} blocks. */
    public static TrackPath ahead(World world, TileRail start, Vec3i cameFrom, double budget) {
        TrackFollower f = new TrackFollower(world, budget);
        TrackPath out = new TrackPath();
        TileRail cur = start;
        Vec3i from = cameFrom;
        Set<Long> seen = new HashSet<>();
        while (cur != null && out.length < budget && seen.add(cur.getPos().toLong())) {
            out.add(cur);
            List<TileRail> next = f.candidatesAhead(cur, from);
            if (next.isEmpty()) break;
            TileRail pick = next.size() == 1 ? next.get(0) : byPoints(next);
            from = cur.getPos();
            cur = pick;
        }
        return out;
    }

    /**
     * Search for a way from {@code start} (heading away from {@code cameFrom}) to any piece for
     * which {@code goal} says yes. Breadth-first on distance, so the shortest route along the
     * track wins; every junction is tried both ways. Returns null if nothing within
     * {@code budget} blocks reaches it.
     */
    /** why the last find() came back empty: where its search got furthest (diagnostics: /irextras walk) */
    public static String lastFail = "";

    public static TrackPath find(World world, TileRail start, Vec3i cameFrom, double budget, Goal goal) {
        TrackFollower f = new TrackFollower(world, budget);
        PriorityQueue<Node> open = new PriorityQueue<>((x, y) -> Double.compare(x.dist, y.dist));
        Map<Long, Double> best = new HashMap<>();
        open.add(new Node(start, cameFrom, null, pieceLength(start)));
        int expanded = 0;
        Node far = null, edge = null;
        double edgeAway = Double.MAX_VALUE;
        while (!open.isEmpty() && expanded++ < 6000) {
            Node n = open.poll();
            if (far == null || n.dist > far.dist) far = n;
            long key = n.rail.getPos().toLong() * 31 + (n.from == null ? 0 : n.from.toLong());
            Double b = best.get(key);
            if (b != null && b <= n.dist) continue;
            best.put(key, n.dist);
            if (goal.reached(n.rail)) return n.build();
            if (n.dist > budget) continue;
            List<TileRail> next = f.candidatesAhead(n.rail, n.from);
            // R4: the line goes on into unloaded chunks here (a yard turnout beside it may still be loaded, so not only
            // when nothing is found): remember the edge nearest the target (or the farthest one)
            if (endUnloaded(world, n.rail, n.from)) {
                double a = goal.away(n.rail);
                if (edge == null || (!Double.isNaN(a) ? a < edgeAway : n.dist > edge.dist)) { edge = n; edgeAway = a; }
            }
            for (TileRail t : next) {
                if (Disruptions.blocked(t)) continue;           // blocked by a wreck / failed train (only when routing around it)
                open.add(new Node(t, n.rail.getPos(), n, n.dist + pieceLength(t)));
            }
        }
        if (edge != null) { TrackPath p = edge.build(); p.targetIndex = -1; p.partial = true; lastFail = "route runs into unloaded chunks at " + edge.rail.getPos(); return p; }
        lastFail = far == null ? "nothing searched" : String.format(java.util.Locale.ROOT, "got %.0f m to the piece at %s (%d expanded), no way on from there",
                far.dist, far.rail.getPos(), expanded);
        return null;
    }

    /**
     * "Came from" for a walk that sets off along (dx, dz) from a train at (px, py, pz) on {@code rail}: just past the BACK
     * end of that piece. (A point a few metres behind the train is still inside a long piece, near whichever end it is
     * closer to, so the walk could set off the wrong way.)
     */
    public static Vec3i behind(TileRail rail, double px, double py, double pz, double dx, double dz) {
        Vec3i from = new Vec3i(Math.floor(px - dx * 2.5), Math.floor(py), Math.floor(pz - dz * 2.5));
        double[] wp = TrackFollower.worldPath(rail);
        if (wp != null && wp.length >= 6) {
            double ax = wp[0], az = wp[2], bx = wp[wp.length - 3], bz = wp[wp.length - 1];
            boolean aBehind = (ax - px) * dx + (az - pz) * dz < (bx - px) * dx + (bz - pz) * dz;
            double ex = aBehind ? ax : bx, ez = aBehind ? az : bz;
            from = new Vec3i(Math.floor(ex - dx * 1.5), Math.floor(py), Math.floor(ez - dz * 1.5));
        }
        return from;
    }

    /** R4: is the track beyond the far end of this piece (leaving {@code from} behind) in a chunk that isn't loaded? */
    static boolean endUnloaded(World world, TileRail rail, Vec3i from) {
        double[] p = TrackFollower.worldPath(rail);
        if (p == null || p.length < 6) return false;
        int n = p.length / 3;
        boolean fromStart = from == null || sq(p[0] - from.x - 0.5, p[2] - from.z - 0.5) <= sq(p[(n - 1) * 3] - from.x - 0.5, p[(n - 1) * 3 + 2] - from.z - 0.5);
        int e = fromStart ? n - 1 : 0, in = fromStart ? n - 2 : 1;
        double dx = p[e * 3] - p[in * 3], dz = p[e * 3 + 2] - p[in * 3 + 2], l = Math.sqrt(dx * dx + dz * dz);
        if (l < 1e-6) return false;
        for (double d : new double[]{1, 2.5, 8}) {
            Vec3i q = new Vec3i(Math.floor(p[e * 3] + dx / l * d), Math.floor(p[e * 3 + 1]), Math.floor(p[e * 3 + 2] + dz / l * d));
            if (!world.isBlockLoaded(q)) return true;
            for (int dy = -1; dy <= 1; dy++) {                              // a long piece's gag is loaded but its parent (the piece's
                TileRailBase b = world.getBlockEntity(new Vec3i(q.x, q.y + dy, q.z), TileRailBase.class);   // own tile) sits in an unloaded chunk
                if (b != null && !(b instanceof TileRail) && b.getParent() != null && !world.isBlockLoaded(b.getParent())) return true;
            }
        }
        return false;
    }

    /** What a route is looking for. */
    public interface Goal {
        boolean reached(TileRail rail);
        /** R4: straight-line distance from a piece to the target (ranks partial routes; NaN = unknown) */
        default double away(TileRail rail) { return Double.NaN; }
    }

    /** Goal: a piece that passes within {@code radius} blocks of a point. */
    public static Goal near(double x, double y, double z, double radius) {
        double r2 = radius * radius;
        return new Goal() {
            @Override public boolean reached(TileRail rail) {
                double[] p = TrackFollower.worldPath(rail);
                if (p == null) {
                    Vec3i v = rail.getPos();
                    return sq(v.x + 0.5 - x, v.z + 0.5 - z) <= r2 && Math.abs(v.y - y) <= 4;
                }
                for (int i = 0; i < p.length; i += 3) {
                    if (Math.abs(p[i + 1] - y) <= 4 && sq(p[i] - x, p[i + 2] - z) <= r2) return true;
                }
                return false;
            }
            @Override public double away(TileRail rail) { Vec3i v = rail.getPos(); return Math.sqrt(sq(v.x + 0.5 - x, v.z + 0.5 - z)); }
        };
    }

    /** Goal: exactly this piece. */
    public static Goal piece(Vec3i pos) {
        return rail -> rail.getPos().equals(pos);
    }

    private void add(TileRail rail) {
        double[] p = TrackFollower.worldPath(rail);
        // A piece's points run from whichever end IR built it from, not the way the route travels.
        // distanceTo interpolates along them, so a piece crossed "backwards" measured distances the
        // wrong way round -- on a 30 m straight the distance to a station was off by up to 30 m and
        // grew as the train closed in, so a driverless train never braked for it.
        if (p != null && p.length >= 6 && !steps.isEmpty()) {
            Step prev = steps.get(steps.size() - 1);
            if (prev.points != null && prev.points.length >= 6) {
                if (steps.size() == 1 && nearestEnd(prev.points, p) == 0) {
                    // The first piece had no predecessor to orient by: its START touches this one, so flip it.
                    steps.set(0, new Step(prev.pos, reversed(prev.points), prev.distance));
                    prev = steps.get(0);
                }
                int n = prev.points.length;
                double ex = prev.points[n - 3], ez = prev.points[n - 1];
                if (dist2(ex, ez, p[p.length - 3], p[p.length - 1]) < dist2(ex, ez, p[0], p[2])) p = reversed(p);
            }
        }
        length += p == null ? 1 : Math.max(0.5, polyLength(p));
        steps.add(new Step(rail.getPos(), p, length));
    }

    private static final class Node {
        final TileRail rail;
        final Vec3i from;
        final Node prev;
        final double dist;

        Node(TileRail rail, Vec3i from, Node prev, double dist) {
            this.rail = rail;
            this.from = from;
            this.prev = prev;
            this.dist = dist;
        }

        TrackPath build() {
            List<TileRail> order = new ArrayList<>();
            for (Node n = this; n != null; n = n.prev) order.add(0, n.rail);
            TrackPath out = new TrackPath();
            for (TileRail r : order) out.add(r);
            out.targetIndex = out.steps.size() - 1;
            for (int i = 0; i + 1 < order.size(); i++) requireSwitch(out, order.get(i), order.get(i + 1));
            return out;
        }
    }

    /**
     * Record how a switch must lie for a train to go from {@code a} to {@code b}. Facing moves
     * (into the points) choose the leg; trailing moves (back through from a leg) need the points
     * set for the leg we arrive on, or IR takes the train down the wrong one.
     */
    private static void requireSwitch(TrackPath out, TileRail a, TileRail b) {
        TileRail swA = switchOf(a), swB = switchOf(b);
        if (swB != null) {
            SwitchState want = isTurnLeg(b) ? SwitchState.TURN : SwitchState.STRAIGHT;
            if (swA != null && swA.getPos().equals(swB.getPos())) return;   // moving within one switch
            out.switches.putIfAbsent(swB.getPos(), want);
        }
        if (swA != null && (swB == null || !swA.getPos().equals(swB.getPos()))) {
            SwitchState want = isTurnLeg(a) ? SwitchState.TURN : SwitchState.STRAIGHT;
            out.switches.putIfAbsent(swA.getPos(), want);
        }
    }

    /** The switch this piece belongs to (itself, or the switch whose turn leg it is). */
    static TileRail switchOf(TileRail rail) {
        try {
            if (rail.info != null && rail.info.settings.type == TrackItems.SWITCH) return rail;
            TileRail sw = rail.findSwitchParent();
            if (sw != null && sw.info != null && sw.info.settings.type == TrackItems.SWITCH) return sw;
        } catch (RuntimeException | LinkageError ignored) {
            // older IR: no switch parent lookup, treat as plain track
        }
        return null;
    }

    private static boolean isTurnLeg(TileRail rail) {
        return rail.info != null && rail.info.settings.type == TrackItems.TURN;
    }

    private static TileRail byPoints(List<TileRail> options) {
        for (TileRail t : options) {
            try {
                if (SwitchUtil.getSwitchState(t) == SwitchState.TURN) return t;
            } catch (RuntimeException ignored) {
                // fall through
            }
        }
        for (TileRail t : options) if (!isTurnLeg(t)) return t;
        return options.get(0);
    }

    private static double pieceLength(TileRail rail) {
        double[] p = TrackFollower.worldPath(rail);
        return p == null ? 1 : Math.max(0.5, polyLength(p));
    }

    private static double[] reversed(double[] p) {
        double[] r = new double[p.length];
        for (int i = 0; i < p.length; i += 3) {
            int j = p.length - 3 - i;
            r[i] = p[j]; r[i + 1] = p[j + 1]; r[i + 2] = p[j + 2];
        }
        return r;
    }

    private static double dist2(double ax, double az, double bx, double bz) {
        return (ax - bx) * (ax - bx) + (az - bz) * (az - bz);
    }

    /** 0 if {@code a}'s first point is the end nearest to piece {@code b}, else 1 (its last point). */
    private static int nearestEnd(double[] a, double[] b) {
        double first = Math.min(dist2(a[0], a[2], b[0], b[2]), dist2(a[0], a[2], b[b.length - 3], b[b.length - 1]));
        double last = Math.min(dist2(a[a.length - 3], a[a.length - 1], b[0], b[2]), dist2(a[a.length - 3], a[a.length - 1], b[b.length - 3], b[b.length - 1]));
        return first < last ? 0 : 1;
    }

    static double polyLength(double[] p) {
        double L = 0;
        for (int i = 3; i < p.length; i += 3) {
            double dx = p[i] - p[i - 3], dz = p[i + 2] - p[i - 1];
            L += Math.sqrt(dx * dx + dz * dz);
        }
        return L;
    }

    private static double sq(double a, double b) {
        return a * a + b * b;
    }

    private static double[] norm(double x, double z) {
        double l = Math.sqrt(x * x + z * z);
        return l < 1e-9 ? new double[]{ 0, 0 } : new double[]{ x / l, z / l };
    }
}
