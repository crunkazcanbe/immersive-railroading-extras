package com.dogpound.railmap.auto;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.Recorder;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * R1 US pulse-code cab signalling with ATC speed enforcement (PRR / Amtrak 4-aspect, 100 Hz carrier). Inside code
 * territory - within reach of a powered, in-service Cab Signal Code Rack (TileCabCodeRack), or everywhere with the
 * {@code cabSignals} config - the rails carry a code taken from the next signal's aspect:
 * <pre>
 *   180 ppm  CLEAR             next signal proceed            line speed
 *   120 ppm  APPROACH MEDIUM   next signal restricted speed   72 km/h (45 mph)
 *    75 ppm  APPROACH          next signal at STOP            48 km/h (30 mph)
 *     0      RESTRICTING       no code (no signal ahead)      32 km/h (20 mph)
 * </pre>
 * Over the code's speed: the overspeed alarm sounds (cab alerter) - the driver has {@link #GRACE_TICKS} to get back
 * under it, else the ATC makes a penalty application (throttle off, full service brake) until the train is 5 km/h under
 * the code speed. A train nobody rides gets the penalty at once. Stopping AT the red is train protection's job
 * (Protection: braking curve + emergency brake); passing it is a SPAD (DriverAids).
 */
public final class CabCodes {
    private CabCodes() {}

    public static final int[] CODES = {180, 120, 75, 0};
    public static final String[] NAMES = {"CLEAR", "APPROACH MEDIUM", "APPROACH", "RESTRICTING"};
    public static final double[] KMH = {Double.MAX_VALUE, 72, 48, 32};
    static final long GRACE_TICKS = 120;
    public static final int REACH = 512;

    static final class State { int code = -1, dim; long overSince, tick; boolean penalty; double x, z, speed; String name = ""; }
    private static final Map<UUID, State> STATES = new HashMap<>();
    /** live code racks: pos -> tick last seen live */
    private static final Map<Integer, Map<Long, Long>> RACKS = new HashMap<>();

    public static void clear() { STATES.clear(); }

    public static void rackLive(World w, BlockPos p, boolean live) {
        Map<Long, Long> m = RACKS.computeIfAbsent(w.provider.getDimension(), k -> new HashMap<>());
        if (live) m.put(p.toLong(), w.getTotalWorldTime()); else m.remove(p.toLong());
    }

    /** is (x, z) inside code territory? */
    public static boolean territory(World w, double x, double z) {
        if (com.dogpound.railmap.safety.SigConfig.cabSignals) return true;
        Map<Long, Long> m = RACKS.get(w.provider.getDimension());
        if (m == null) return false;
        long now = w.getTotalWorldTime();
        for (Map.Entry<Long, Long> e : m.entrySet()) {
            if (now - e.getValue() > 60) continue;
            BlockPos p = BlockPos.fromLong(e.getKey());
            double dx = p.getX() + 0.5 - x, dz = p.getZ() + 0.5 - z;
            if (dx * dx + dz * dz <= (double) REACH * REACH) return true;
        }
        return false;
    }

    /** the code index (0..3) from what lies ahead: the nearest signal decides */
    static int code(List<Wayside.Limit> limits, double cur) {
        double near = Double.MAX_VALUE;
        int c = 3;
        for (Wayside.Limit l : limits) {
            if (!l.signal) continue;
            double dd = l.distance - cur;
            if (dd < -1 || dd >= near) continue;
            near = dd;
            c = l.stop ? 2 : l.kmh < 1e6 ? 1 : 0;
        }
        return c;
    }

    /** current code for the cab display / desk (-1 = dark territory) */
    public static int codeOf(UUID loco) { State s = STATES.get(loco); return s == null ? -1 : s.code; }
    public static boolean penalty(UUID loco) { State s = STATES.get(loco); return s != null && s.penalty; }

    /** trains in code territory near p (the code rack's TRAINS page): name, code index, km/h, state */
    public static List<Object[]> near(World w, BlockPos p, double r) {
        List<Object[]> o = new java.util.ArrayList<>();
        long now = w.getTotalWorldTime();
        for (State s : STATES.values()) {
            if (s.dim != w.provider.getDimension() || now - s.tick > 40 || s.code < 0) continue;
            double dx = s.x - p.getX(), dz = s.z - p.getZ();
            if (dx * dx + dz * dz <= r * r) o.add(new Object[]{s.name, s.code, s.speed, s.penalty ? "PENALTY" : s.overSince > 0 ? "OVERSPEED" : "OK"});
        }
        return o;
    }

    public static String label(int code) { return code < 0 ? "" : "CAB " + CODES[code] + " " + NAMES[code] + (KMH[code] < 1e6 ? " " + Math.round(KMH[code]) + " km/h" : ""); }

    /**
     * Protection, twice a second, for every protected manual train: work out the code and enforce it. Returns a cab note
     * while the overspeed alarm sounds / the penalty holds, else null.
     */
    static String step(World world, Locomotive loco, List<Wayside.Limit> limits, double cur, double speed, List<EntityPlayer> riders, long now) {
        if (!territory(world, loco.getPosition().x, loco.getPosition().z)) { STATES.remove(loco.getUUID()); return null; }
        State s = STATES.computeIfAbsent(loco.getUUID(), u -> new State());
        int c = code(limits, cur);
        s.dim = world.provider.getDimension(); s.tick = now; s.x = loco.getPosition().x; s.z = loco.getPosition().z; s.speed = speed; s.name = DriverAids.label(loco);
        if (s.code >= 0 && c > s.code && !riders.isEmpty())                                   // downgrade: the cab alerter
            DriverAids.cabWarn(loco.getUUID(), "cab code " + CODES[c] + " " + NAMES[c], now);
        s.code = c;
        double lim = KMH[c];
        if (s.penalty) {
            if (speed <= lim - 5) {
                s.penalty = false;
                s.overSince = 0;
                for (EntityPlayer r : riders) Autopilot.tell(r, "§a✔ ATC released - " + label(c));
                return null;
            }
            loco.setThrottle(0);
            loco.setTrainBrake(1);
            return "ATC PENALTY - " + label(c);
        }
        if (speed <= lim + 2) { s.overSince = 0; return null; }
        if (s.overSince == 0) {
            s.overSince = now;
            for (EntityPlayer r : riders) Autopilot.tell(r, "§6⚠ CAB SIGNAL OVERSPEED: " + label(c) + " - brake now (" + Math.round(speed) + " km/h)");
        }
        if (riders.isEmpty() || now - s.overSince >= GRACE_TICKS) {
            s.penalty = true;
            loco.setThrottle(0);
            loco.setTrainBrake(1);
            String text = DriverAids.label(loco) + ": ATC penalty brake - " + Math.round(speed) + " km/h on " + label(c);
            Recorder.event(world, text);
            for (EntityPlayer r : riders) Autopilot.tell(r, "§c⛔ " + text);
            return "ATC PENALTY - " + label(c);
        }
        return "OVERSPEED - " + label(c) + " - brake within " + Math.max(0, (GRACE_TICKS - (now - s.overSince)) / 20) + " s";
    }
}
