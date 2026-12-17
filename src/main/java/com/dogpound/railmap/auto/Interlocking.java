package com.dogpound.railmap.auto;

import cam72cam.immersiverailroading.library.SwitchState;
import cam72cam.immersiverailroading.tile.TileRail;
import cam72cam.immersiverailroading.tile.TileRailBase;
import cam72cam.immersiverailroading.util.SwitchUtil;
import cam72cam.mod.math.Vec3i;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapConfig;
import com.dogpound.railmap.graph.TrainNode;
import com.dogpound.railmap.server.TrainTracker;
import com.dogpound.railmap.signal.SignalRegistry;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The interlocking: the part of a real control point that makes it impossible to line two
 * routes across each other.
 * <p>
 * Every switch a route needs is <b>locked</b> to its owner (a dispatcher route, or a driverless
 * train) in the position that route wants. Anyone else may share a lock that wants the same
 * position — two trains following each other through a straight switch — but nobody may
 * throw it the other way until the lock is released. Locks release themselves once the train
 * that needed them has gone by, and time out if it never comes.
 * <p>
 * Dispatcher <b>routes</b> ("entrance-exit" in real CTC: click the signal you start at, then the
 * signal you want to reach) live here too.
 */
public final class Interlocking {
    /** A lock that nobody has refreshed for this many ticks falls off. */
    private static final long LOCK_TTL = 20 * 90;

    private static final class Lock {
        SwitchState state;
        final Map<String, Long> owners = new HashMap<>();
    }

    /** One lined dispatcher route. */
    public static final class Route {
        public final BlockPos start, end;
        public final TrackPath path;
        public final String owner;
        /** Set once a train has entered: the entrance signal has dropped behind it. */
        public boolean entered;
        public long lastOccupied;
        /** R1: points in the overlap past the exit signal, locked where they lie */
        public final Map<Vec3i, SwitchState> overlapSw = new HashMap<>();
        public final List<double[]> overlapPts = new ArrayList<>();
        /** R1: flank protection - points called away from the route, and signals held at STOP (pos -> why) */
        public final Map<Vec3i, SwitchState> flankSw = new HashMap<>();
        public final Map<Long, String> flankSigs = new HashMap<>();
        /** set by ARS: the headcode it was set for ("" = by hand) */
        public String ars = "";

        Route(BlockPos start, BlockPos end, TrackPath path) {
            this.start = start;
            this.end = end;
            this.path = path;
            this.owner = "route@" + start.toLong();
        }
    }

    private static final Map<Integer, Map<Vec3i, Lock>> LOCKS = new HashMap<>();
    private static final Map<Integer, List<Route>> ROUTES = new HashMap<>();

    private Interlocking() {}

    public static void clear() {
        LOCKS.clear();
        ROUTES.clear();
        Diamonds.clear();
    }

    // ---- switch locks --------------------------------------------------------------------

    /**
     * Lock the switch at {@code pos} for {@code owner} in {@code want} and throw it if needed.
     * Returns false if another owner holds it the other way, or a train is standing on it.
     */
    public static boolean claim(World world, Vec3i pos, SwitchState want, String owner) {
        int dim = world.provider.getDimension();
        Map<Vec3i, Lock> locks = LOCKS.computeIfAbsent(dim, d -> new HashMap<>());
        long now = world.getTotalWorldTime();
        Lock lock = locks.get(pos);
        if (lock != null) {
            lock.owners.values().removeIf(t -> now - t > LOCK_TTL);
            lock.owners.remove(owner);
            if (lock.owners.isEmpty()) {
                locks.remove(pos);
                lock = null;
            } else if (lock.state != want) {
                return false;                  // someone else holds it the other way
            }
        }
        cam72cam.mod.world.World umc = cam72cam.mod.world.World.get(world);
        TileRail sw = switchAt(umc, pos);
        if (sw == null) return true;           // switch gone: nothing to hold
        SwitchState cur = safeState(sw);
        if (cur != want) {
            if (occupied(world, pos, 4) || onPoints(world, sw)) return false;   // never throw points under a train
            if (com.dogpound.railmap.safety.FaultLab.stuck(world, new BlockPos(pos.x, pos.y, pos.z))) return false;   // jammed points (fault lab)
            if (com.dogpound.railmap.track.TrackHooks.throwVeto(world, new BlockPos(pos.x, pos.y, pos.z), want, true) != null) return false;   // #14 point machine refuses / failed
            sw.setSwitchForced(want);
            sw.markDirty();
        }
        if (lock == null) {
            lock = new Lock();
            lock.state = want;
            locks.put(pos, lock);
        }
        lock.owners.put(owner, now);
        return true;
    }

    /** Release every switch {@code owner} holds (a train that finished, a cancelled route). */
    public static void releaseAll(World world, String owner) {
        Diamonds.releaseAll(world, owner);                               // batch-3 #6: diamond locks go with the switch locks
        Map<Vec3i, Lock> locks = LOCKS.get(world.provider.getDimension());
        if (locks == null) return;
        Iterator<Map.Entry<Vec3i, Lock>> it = locks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Vec3i, Lock> e = it.next();
            e.getValue().owners.remove(owner);
            if (e.getValue().owners.isEmpty()) it.remove();
        }
    }

    public static void release(World world, Vec3i pos, String owner) {
        Map<Vec3i, Lock> locks = LOCKS.get(world.provider.getDimension());
        if (locks == null) return;
        Lock l = locks.get(pos);
        if (l == null) return;
        l.owners.remove(owner);
        if (l.owners.isEmpty()) locks.remove(pos);
    }

    /** Hand a switch back to redstone (IR's "auto"), unless something has it locked. */
    public static boolean setAuto(World world, BlockPos pos) {
        if (isLocked(world, pos)) return false;
        TileRail sw = switchAt(cam72cam.mod.world.World.get(world), new Vec3i(pos.getX(), pos.getY(), pos.getZ()));
        if (sw == null) return false;
        sw.setSwitchForced(SwitchState.NONE);
        sw.markDirty();
        return true;
    }

    /** batch-3 #15: who holds the switch at pos locked the other way from `want` (null = free, or locked the same way) */
    public static String lockedAgainst(World world, Vec3i pos, SwitchState want) {
        Map<Vec3i, Lock> locks = LOCKS.get(world.provider.getDimension());
        Lock l = locks == null ? null : locks.get(pos);
        if (l == null || l.state == want) return null;
        long now = world.getTotalWorldTime();
        for (Map.Entry<String, Long> e : l.owners.entrySet()) if (now - e.getValue() <= LOCK_TTL) return e.getKey();
        return null;
    }

    /** True when the board may not throw this switch by hand: something has it locked. */
    public static boolean isLocked(World world, BlockPos pos) {
        Map<Vec3i, Lock> locks = LOCKS.get(world.provider.getDimension());
        if (locks == null || locks.isEmpty()) return false;
        long now = world.getTotalWorldTime();
        for (Map.Entry<Vec3i, Lock> e : locks.entrySet()) {
            Vec3i v = e.getKey();
            if (Math.abs(v.x - pos.getX()) <= 1 && Math.abs(v.y - pos.getY()) <= 1 && Math.abs(v.z - pos.getZ()) <= 1) {
                for (long t : e.getValue().owners.values()) if (now - t <= LOCK_TTL) return true;
            }
        }
        return false;
    }

    // ---- dispatcher routes ---------------------------------------------------------------

    public static List<Route> routes(World world) {
        List<Route> l = ROUTES.get(world.provider.getDimension());
        return l == null ? new ArrayList<>() : new ArrayList<>(l);
    }

    /**
     * Line a route from the signal at {@code start} to the signal at {@code end}: find the way
     * along the track the entrance signal faces, lock and throw every switch, then clear the
     * entrance signal. Returns a line for the dispatcher.
     */
    public static String setRoute(World world, BlockPos start, BlockPos end) {
        TileEntity a = world.getTileEntity(start), b = world.getTileEntity(end);
        if (!(a instanceof TileSignalMast from)) return "Pick a signal to start the route at";
        if (!(b instanceof TileSignalMast to)) return "Pick a signal to end the route at";
        if (start.equals(end)) return "A route needs two different signals";
        for (Route r : routes(world)) if (r.start.equals(start)) return "A route is already set from that signal — cancel it first";
        String fh = heldBy(world, start);
        if (fh != null) return "Conflict: that signal is locked at STOP - " + fh;

        Vec3i g = from.governedRail(), h = to.governedRail();
        if (g == null) return "The entrance signal is not beside any track";
        if (h == null) return "The exit signal is not beside any track";
        cam72cam.mod.world.World umc = cam72cam.mod.world.World.get(world);
        TileRail rail = umc.getBlockEntity(g, TileRail.class);
        if (rail == null) return "The entrance track is not loaded";
        EnumFacing f = from.facing();
        Vec3i behind = new Vec3i(g.x - f.getXOffset(), g.y, g.z - f.getZOffset());
        TrackPath path = TrackPath.find(umc, rail, behind, RailMapConfig.routeSearchBlocks, TrackPath.piece(h));
        if (path == null) return "No way along the track from that signal to the other one";
        trimEntrance(path, start, f);                                      // R1: the route starts AT the signal, not at its IR piece's far end
        String unsafe = com.dogpound.railmap.safety.RouteCheck.check(world, from, to, path);   // the safety case (#28): why a route is refused
        if (unsafe != null) return unsafe;

        Route route = new Route(start, end, path);
        // Every switch first; if any refuses, undo so a half-lined route never exists.
        for (Map.Entry<Vec3i, SwitchState> e : path.switches.entrySet()) {
            if (!claim(world, e.getKey(), e.getValue(), route.owner)) {
                releaseAll(world, route.owner);
                return "Conflict: a switch on that route is locked or occupied";
            }
        }
        String dia = Diamonds.claimRoute(world, path, route.owner);      // batch-3 #6: diamond crossings on the route
        if (dia != null) {
            releaseAll(world, route.owner);
            return "Conflict: " + dia;
        }
        for (TrainNode t : TrainTracker.latest(world)) {
            if (onRoute(path, t, 1)) {
                releaseAll(world, route.owner);
                return "Route is occupied by a train";
            }
        }
        String ov = lockOverlap(world, umc, to, route);
        if (ov == null) ov = flank(world, umc, route);
        if (ov != null) {
            releaseAll(world, route.owner);
            return "Conflict: " + ov;
        }
        ROUTES.computeIfAbsent(world.provider.getDimension(), d -> new ArrayList<>()).add(route);
        if (from.mode() != TileSignalMast.Mode.CTC) from.cycleModeTo(TileSignalMast.Mode.CTC);
        from.setRoute(true);
        com.dogpound.railmap.safety.SigHooks.routeSet(world, start, end);          // batch-3 #19 route macro recording
        return "Route set: " + Math.round(path.length) + " m, " + path.switches.size() + " switch(es) locked"
                + (route.overlapSw.isEmpty() ? "" : ", " + route.overlapSw.size() + " in the overlap")
                + (route.flankSw.isEmpty() && route.flankSigs.isEmpty() ? "" : ", flank: " + route.flankSw.size() + " points / " + route.flankSigs.size() + " signal(s) held " + heldList(route));
    }

    public static String cancelRoute(World world, BlockPos start) {
        List<Route> l = ROUTES.get(world.provider.getDimension());
        if (l == null) return "No route from that signal";
        for (Iterator<Route> it = l.iterator(); it.hasNext(); ) {
            Route r = it.next();
            if (!r.start.equals(start)) continue;
            it.remove();
            drop(world, r);
            return "Route cancelled";
        }
        return "No route from that signal";
    }

    private static void drop(World world, Route r) {
        releaseAll(world, r.owner);
        if (world.isBlockLoaded(r.start) && world.getTileEntity(r.start) instanceof TileSignalMast m) m.setRoute(false);
    }

    /**
     * Once a second: a train entering the route drops the entrance signal to Stop behind it (one
     * train per route, exactly like the real thing); the locks come off once the route is empty
     * again for a few seconds.
     */
    public static void tick(World world) {
        Ars.tick(world);                                                   // R1 automatic route setting
        List<Route> l = ROUTES.get(world.provider.getDimension());
        if (l == null || l.isEmpty()) return;
        long now = world.getTotalWorldTime();
        List<TrainNode> trains = TrainTracker.latest(world);
        for (Iterator<Route> it = l.iterator(); it.hasNext(); ) {
            Route r = it.next();
            boolean any = false;
            for (TrainNode t : trains) if (onRoute(r.path, t, 2.5)) { any = true; break; }
            // Keep the locks alive while the route stands.
            for (Map.Entry<Vec3i, SwitchState> e : r.path.switches.entrySet()) touch(world, e.getKey(), r.owner, now);
            for (Vec3i v : r.overlapSw.keySet()) touch(world, v, r.owner, now);
            for (Vec3i v : r.flankSw.keySet()) touch(world, v, r.owner, now);
            Diamonds.touch(world, r.path, r.owner);
            if (any) {
                r.lastOccupied = now;
                if (!r.entered) {
                    r.entered = true;
                    if (world.isBlockLoaded(r.start) && world.getTileEntity(r.start) instanceof TileSignalMast m) m.setRoute(false);
                }
            } else if (r.entered && now - r.lastOccupied > 60) {
                it.remove();
                drop(world, r);
            }
        }
    }

    private static void touch(World world, Vec3i pos, String owner, long now) {
        Map<Vec3i, Lock> locks = LOCKS.get(world.provider.getDimension());
        if (locks == null) return;
        Lock lock = locks.get(pos);
        if (lock != null && lock.owners.containsKey(owner)) lock.owners.put(owner, now);
    }


    // ---- R1: overlap locking, flank protection, opposing locking ----------------------------

    /** Points in the overlap (SafetyData.overlap m past the exit signal) are locked where they lie. */
    private static String lockOverlap(World world, cam72cam.mod.world.World umc, TileSignalMast to, Route route) {
        int need = com.dogpound.railmap.safety.SafetyData.get(world).overlap;
        Vec3i g = to.governedRail();
        if (need <= 0 || g == null) return null;
        TileRail rail = umc.getBlockEntity(g, TileRail.class);
        if (rail == null) return null;
        EnumFacing f = to.facing();
        TrackPath ov = TrackPath.ahead(umc, rail, new Vec3i(g.x - f.getXOffset(), g.y, g.z - f.getZOffset()), need);
        for (TrackPath.Step s : ov.steps) {
            if (s.points != null) route.overlapPts.add(s.points);
            TileRail sw = switchAt(umc, s.pos);
            if (sw == null) continue;
            Vec3i sp = sw.getPos();
            SwitchState st = safeState(sw);
            if (st == SwitchState.NONE || route.path.switches.containsKey(sp) || route.overlapSw.containsKey(sp)) continue;
            if (!claim(world, sp, st, route.owner)) return "overlap - points at " + sp.x + "," + sp.z + " are locked the other way";
            route.overlapSw.put(sp, st);
        }
        return null;
    }

    /**
     * Flank protection and opposing locking. Every other signal within 300 blocks whose line ahead (the way the points lie)
     * runs into this route is a threat: first the last set of points before it joins the route is called to the other
     * position (and locked there) if that leads it away; otherwise the signal is held at STOP while the route stands.
     * A threat signal that already has a route set from it is a conflicting route: refused.
     */
    private static TrackPath flankRoute;
    private static BlockPos flankStart;
    private static double[] routeStep(Vec3i pos) { for (TrackPath.Step st : flankRoute.steps) if (st.pos.equals(pos)) return st.points; return null; }
    private static double sq(double a, double b) { return a * a + b * b; }

    private static String flank(World world, cam72cam.mod.world.World umc, Route route) {
        flankRoute = route.path;                                             // ponytail: server thread only
        flankStart = route.start;
        Map<Vec3i, Integer> idx = new HashMap<>();
        for (int i = 0; i < route.path.steps.size(); i++) idx.putIfAbsent(route.path.steps.get(i).pos, i);
        List<TileSignalMast> all = SignalRegistry.masts(world.provider.getDimension());
        Map<Vec3i, BlockPos> gov = new HashMap<>();
        for (TileSignalMast m : all) { Vec3i g = m.governedRail(); if (g != null) gov.put(g, m.getPos()); }
        for (TileSignalMast m : all) {
            BlockPos mp = m.getPos();
            if (mp.equals(route.start) || m.getWorld() != world) continue;
            if (mp.distanceSq(route.start) > 300 * 300 && mp.distanceSq(route.end) > 300 * 300) continue;
            String why = threat(umc, m, idx, gov, route.end.equals(mp));
            if (why == null) continue;
            String label = xz(route.start) + " > " + xz(route.end);
            for (Route other : routes(world))
                if (other.start.equals(mp)) return "route from " + xz(mp) + " runs into this one (" + why + ")";
            // try the points: the last facing switch on its way in, called the other way
            TrackPath tp = pathOf(umc, m, 300);
            Vec3i cand = null;
            SwitchState was = null;
            if (tp != null) for (TrackPath.Step s : tp.steps) {
                if (idx.containsKey(s.pos)) break;
                TileRail sw = switchAt(umc, s.pos);
                if (sw == null) continue;
                Vec3i sp = sw.getPos();
                if (route.path.switches.containsKey(sp) || route.overlapSw.containsKey(sp)) continue;
                cand = sp;
                was = safeState(sw);
            }
            if (cand != null && was != SwitchState.NONE) {
                SwitchState away = was == SwitchState.TURN ? SwitchState.STRAIGHT : SwitchState.TURN;
                if (claim(world, cand, away, route.owner)) {
                    if (threat(umc, m, idx, gov, route.end.equals(mp)) == null) { route.flankSw.put(cand, away); continue; }
                    release(world, cand, route.owner);                              // did not lead it away: put it back
                    TileRail sw = switchAt(umc, cand);
                    if (sw != null && !isLocked(world, new BlockPos(cand.x, cand.y, cand.z))) { sw.setSwitchForced(was); sw.markDirty(); }
                }
            }
            route.flankSigs.put(mp.toLong(), (why.startsWith("opposing") ? "opposing locking" : "flank protection") + " of route " + label);
        }
        return null;
    }

    /** null = the signal's line does not foul the route; else "flank" / "opposing" */
    private static String threat(cam72cam.mod.world.World umc, TileSignalMast m, Map<Vec3i, Integer> idx, Map<Vec3i, BlockPos> gov, boolean isExit) {
        TrackPath tp = pathOf(umc, m, 300);
        if (tp == null) return null;
        for (int k = 0; k < tp.steps.size(); k++) {
            Integer at = idx.get(tp.steps.get(k).pos);
            if (at == null) {
                BlockPos o = k > 0 ? gov.get(tp.steps.get(k).pos) : null;
                if (o != null && !o.equals(m.getPos())) return null;      // another signal stands first: that one protects the route
                continue;
            }
            double[] tq = tp.steps.get(k).points, rq = null;
            for (Map.Entry<Vec3i, Integer> e : idx.entrySet()) if (e.getValue().equals(at)) rq = routeStep(e.getKey());
            boolean backwards;
            if (tq != null && rq != null && tq.length >= 3 && rq.length >= 6) {
                double ex = tq[0], ez = tq[2];                                   // where it comes onto the route piece
                backwards = sq(ex - rq[rq.length - 3], ez - rq[rq.length - 1]) < sq(ex - rq[0], ez - rq[2]);   // from its far end
            } else {
                Integer next = k + 1 < tp.steps.size() ? idx.get(tp.steps.get(k + 1).pos) : null;
                backwards = next != null && next < at;
            }
            if (at == 0) {                                                       // on the entrance piece: only what stands past the entrance counts
                double[] d0 = flankRoute.headingAt(0);
                BlockPos st = flankStart, mp = m.getPos();
                if ((mp.getX() - st.getX()) * d0[0] + (mp.getZ() - st.getZ()) * d0[1] < 0) return null;
            }
            if (backwards) return "opposing";
            return isExit ? null : "flank";
        }
        return null;
    }

    private static TrackPath pathOf(cam72cam.mod.world.World umc, TileSignalMast m, double budget) {
        Vec3i g = m.governedRail();
        if (g == null || !umc.isBlockLoaded(g)) return null;
        TileRail rail = umc.getBlockEntity(g, TileRail.class);
        if (rail == null) return null;
        EnumFacing f = m.facing();
        return TrackPath.ahead(umc, rail, new Vec3i(g.x - f.getXOffset(), g.y, g.z - f.getZOffset()), budget);
    }

    /**
     * The entrance signal's piece can be 60 m+ long and reach back behind the signal; the train waiting at the signal
     * stands on it. Keep only the part of the first piece ahead of the signal, so the waiting train does not occupy the
     * route it is waiting for (ARS / dispatcher refused "occupied" for ever).
     */
    static void trimEntrance(TrackPath path, BlockPos sig, EnumFacing f) {
        if (path.steps.isEmpty()) return;
        TrackPath.Step s0 = path.steps.get(0);
        if (s0.points == null || s0.points.length < 6) return;
        List<Double> keep = new ArrayList<>();
        double sx = sig.getX() + 0.5, sz = sig.getZ() + 0.5;
        for (int i = 0; i + 2 < s0.points.length; i += 3)
            if ((s0.points[i] - sx) * f.getXOffset() + (s0.points[i + 2] - sz) * f.getZOffset() > 3)   // past the signal: the entrance drops only once the train is by it
                for (int k = 0; k < 3; k++) keep.add(s0.points[i + k]);
        if (keep.size() >= 3 && keep.size() < s0.points.length) {
            double[] q = new double[keep.size()];
            for (int i = 0; i < q.length; i++) q[i] = keep.get(i);
            if (q.length == 3) q = new double[]{sx, s0.points[1], sz, q[0], q[1], q[2]};
            path.steps.set(0, new TrackPath.Step(s0.pos, q, s0.distance));
        }
    }

    private static String xz(BlockPos p) { return p.getX() + "," + p.getZ(); }

    static String heldList(Route r) { StringBuilder b = new StringBuilder(); for (Long k : r.flankSigs.keySet()) b.append(b.length() == 0 ? "(" : " ").append(xz(BlockPos.fromLong(k))); return b.append(b.length() > 0 ? ")" : "").toString(); }

    /** the route holding this signal at STOP (flank / opposing), or null */
    public static String heldBy(World world, BlockPos sig) {
        for (Route r : routes(world)) { String w = r.flankSigs.get(sig.toLong()); if (w != null) return w; }
        return null;
    }

    /** SafetyHolds: every flank / opposing signal of a standing route reads STOP */
    public static void holds(World world, Map<Long, String> hold) {
        for (Route r : routes(world)) for (Map.Entry<Long, String> e : r.flankSigs.entrySet()) hold.putIfAbsent(e.getKey(), e.getValue());
    }

    // ---- helpers -------------------------------------------------------------------------

    static boolean onRoute(TrackPath path, TrainNode t, double radius) {
        for (TrackPath.Step s : path.steps) {
            if (s.points == null) {
                double dx = s.pos.x + 0.5 - t.x, dz = s.pos.z + 0.5 - t.z;
                if (dx * dx + dz * dz <= radius * radius + 1) return true;
                continue;
            }
            for (int i = 0; i < s.points.length; i += 3) {
                double dx = s.points[i] - t.x, dz = s.points[i + 2] - t.z;
                if (dx * dx + dz * dz <= radius * radius && Math.abs(s.points[i + 1] - t.y) < 4) return true;
            }
        }
        return false;
    }

    /**
     * Any vehicle with its middle within 8.5 m of the switch's centre-line: a bogie may be on the blades. (The 4 m check
     * round the switch's own block missed a car standing further along the points - 12-09 a hopper was split and turned
     * over when the points moved under it.)
     */
    static boolean onPoints(World world, TileRail sw) {
        double[] wp = com.dogpound.railmap.signal.TrackFollower.worldPath(sw);
        if (wp == null || wp.length < 6) return occupied(world, sw.getPos(), 10);
        for (TrainNode t : TrainTracker.latest(world)) {
            if (Math.abs(t.y - wp[1]) > 4) continue;
            for (int i = 0; i + 5 < wp.length; i += 3) {
                double ax = wp[i], az = wp[i + 2], dx = wp[i + 3] - ax, dz = wp[i + 5] - az, l2 = dx * dx + dz * dz;
                double k = l2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((t.x - ax) * dx + (t.z - az) * dz) / l2));
                double qx = ax + dx * k - t.x, qz = az + dz * k - t.z;
                if (qx * qx + qz * qz <= 8.5 * 8.5) return true;
            }
        }
        return false;
    }

    static boolean occupied(World world, Vec3i pos, double radius) {
        for (TrainNode t : TrainTracker.latest(world)) {
            double dx = t.x - pos.x - 0.5, dz = t.z - pos.z - 0.5;
            if (dx * dx + dz * dz <= radius * radius && Math.abs(t.y - pos.y) < 4) return true;
        }
        return false;
    }

    /** what a switch is showing right now (NONE if there is no switch there) */
    public static SwitchState stateAt(World world, BlockPos p) {
        TileRail sw = switchAt(cam72cam.mod.world.World.get(world), new Vec3i(p.getX(), p.getY(), p.getZ()));
        return sw == null ? SwitchState.NONE : safeState(sw);
    }

    static TileRail switchAt(cam72cam.mod.world.World umc, Vec3i pos) {
        if (!umc.isBlockLoaded(pos)) return null;
        TileRailBase base = umc.getBlockEntity(pos, TileRailBase.class);
        if (base == null) return null;
        TileRail t = base instanceof TileRail tr ? tr : base.getParentTile();
        return t == null ? null : TrackPath.switchOf(t);
    }

    static SwitchState safeState(TileRail sw) {
        try {
            // IR only answers for a switch's TURN leg; asked about the switch piece itself it says NONE, so a train
            // standing on the points could never re-claim them after a replan ("waiting for a switch" for ever, 12-09)
            if (sw.info != null && sw.info.settings.type == cam72cam.immersiverailroading.library.TrackItems.SWITCH) {
                SwitchState f = sw.info.switchForced != SwitchState.NONE ? sw.info.switchForced : sw.info.switchState;
                return f == SwitchState.NONE ? SwitchState.STRAIGHT : f;
            }
            return SwitchUtil.getSwitchState(sw);
        } catch (RuntimeException e) {
            RailMap.LOG.debug("[irextras] switch state unreadable at {}", sw.getPos());
            return SwitchState.NONE;
        }
    }
}
