package com.dogpound.railmap.sig7;

import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.immersiverailroading.library.SwitchState;
import cam72cam.immersiverailroading.tile.TileRail;
import cam72cam.mod.math.Vec3d;
import com.dogpound.railmap.auto.Interlocking;
import com.dogpound.railmap.graph.TrainNode;
import com.dogpound.railmap.safety.FaultLab;
import com.dogpound.railmap.server.TrainTracker;
import com.dogpound.railmap.signal.Aspect;
import com.dogpound.railmap.signal.TileSignalMast;
import com.dogpound.railmap.track.Rails;
import com.dogpound.railmap.track.TrackHooks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Locale;

/** Shared reads of the real railway for the batch 7 C signalling gear: signals, points, trains, the braking curve maths. */
public final class Sig7 {
    private Sig7() {}

    // ---- signals ------------------------------------------------------------------------------------------------------

    /** the linked signal mast at p (0 = none), if it is loaded */
    public static TileSignalMast mast(World w, long p) {
        if (p == 0) return null;
        BlockPos b = BlockPos.fromLong(p);
        return w.isBlockLoaded(b) && w.getTileEntity(b) instanceof TileSignalMast m ? m : null;
    }

    /** one letter for an aspect on the screens (the lettering font has A-Z only) */
    public static char letter(Aspect a) {
        if (a == null) return '.';
        return switch (a) {
            case CLEAR -> 'G';
            case ADVANCE_APPROACH -> 'F';
            case MEDIUM_CLEAR -> 'M';
            case APPROACH_MEDIUM -> 'N';
            case MEDIUM_APPROACH -> 'H';
            case APPROACH -> 'Y';
            case RESTRICTING -> 'L';
            case STOP_AND_PROCEED -> 'P';
            case STOP -> 'R';
            case DARK -> 'D';
            case CAB_SPEED -> 'C';
            case LIMITED_CLEAR -> 'K';
            case APPROACH_LIMITED -> 'A';
            case LIMITED_APPROACH -> 'J';
            case MEDIUM_APPROACH_MEDIUM -> 'E';
            case SLOW_CLEAR -> 'S';
            case APPROACH_SLOW -> 'W';
            case MEDIUM_APPROACH_SLOW -> 'X';
            case SLOW_APPROACH -> 'Z';
            case APPROACH_RESTRICTING -> 'Q';
        };
    }

    /** the lamps an aspect lights on a mast with this many heads: {red, yellow, green, lunar} (a flashing lamp counts half) */
    public static double[] lamps(Aspect a, int heads) {
        double[] o = new double[4];
        if (a == null) return o;
        for (int h = 0; h < Math.max(1, Math.min(3, heads)); h++) {
            Aspect.Lamp l = a.lamp(h);
            double k = l.flashing ? 0.5 : 1;
            switch (l) {
                case RED -> o[0] += k;
                case YELLOW, YELLOW_FLASH -> o[1] += k;
                case GREEN, GREEN_FLASH -> o[2] += k;
                case LUNAR -> o[3] += k;
                default -> { }
            }
        }
        return o;
    }

    /** LED signal unit current at 12 V, amps (0.45 A per lit unit) */
    public static double lampAmps(Aspect shown, int heads) {
        double[] l = lamps(shown, heads);
        return 0.45 * (l[0] + l[1] + l[2] + l[3]);
    }

    public static boolean green(Aspect a) { return a == Aspect.CLEAR || a == Aspect.ADVANCE_APPROACH || a == Aspect.MEDIUM_CLEAR || a == Aspect.APPROACH_MEDIUM; }

    // ---- points -------------------------------------------------------------------------------------------------------

    /** the switch at / beside p (its TileRail position), or null */
    public static BlockPos switchPos(World w, BlockPos p) {
        TileRail s = Rails.switchOf(w, p);
        return s == null ? null : Rails.pos(s);
    }

    public static cam72cam.mod.math.Vec3i vec(BlockPos p) { return new cam72cam.mod.math.Vec3i(p.getX(), p.getY(), p.getZ()); }

    /** where the IR switch lies: 1 normal (straight), 2 reverse (turn), 0 none / unreadable */
    public static int lies(World w, BlockPos sw) {
        SwitchState s = Interlocking.stateAt(w, sw);
        return s == SwitchState.STRAIGHT ? 1 : s == SwitchState.TURN ? 2 : 0;
    }

    /** the position the points are PROVEN in (0 = no detection): a point machine's detection, jammed points, else IR */
    public static int proven(World w, BlockPos sw) {
        if (!w.isBlockLoaded(sw) || Rails.switchOf(w, sw) == null) return 0;
        if (FaultLab.stuck(w, sw)) return 0;
        if (TrackHooks.detection(w, sw) != null) return 0;
        return lies(w, sw);
    }

    /** why the points can't be detected (null = detected) */
    public static String noDetection(World w, BlockPos sw) {
        if (!w.isBlockLoaded(sw)) return "not loaded";
        if (Rails.switchOf(w, sw) == null) return "switch gone";
        if (FaultLab.stuck(w, sw)) return "points jammed";
        return TrackHooks.detection(w, sw);
    }

    public static SwitchState state(int pos) { return pos == 2 ? SwitchState.TURN : SwitchState.STRAIGHT; }
    public static String posName(int p) { return p == 1 ? "NORMAL" : p == 2 ? "REVERSE" : "NO DET"; }

    // ---- trains -------------------------------------------------------------------------------------------------------

    public static boolean trainNear(World w, BlockPos p, double r) {
        for (TrainNode t : TrainTracker.latest(w)) {
            double dx = t.x - p.getX() - 0.5, dz = t.z - p.getZ() - 0.5;
            if (dx * dx + dz * dz <= r * r && Math.abs(t.y - p.getY()) < 5) return true;
        }
        return false;
    }

    public static Locomotive nearestLoco(World mc, BlockPos at, double r) {
        Locomotive best = null;
        double bd = r * r;
        for (Locomotive l : cam72cam.mod.world.World.get(mc).getEntities(Locomotive.class)) {
            Vec3d p = l.getPosition();
            double q = at.distanceSqToCenter(p.x, p.y, p.z);
            if (q < bd) { bd = q; best = l; }
        }
        return best;
    }

    public static String xz(BlockPos p) { return p.getX() + "/" + p.getZ(); }
    public static String xz(long p) { return p == 0 ? "----" : xz(BlockPos.fromLong(p)); }

    // ---- the braking curve (#26) --------------------------------------------------------------------------------------

    public static final double G = 9.81;

    /** effective deceleration, m/s2: brake rate x adhesion, plus gravity's help uphill (grade in %, + = rising) */
    public static double decel(double rate, double adhesion, double gradePct) { return Math.max(0.05, rate * adhesion + G * gradePct / 100.0); }

    /** stopping distance, m, from v (km/h): the reaction / brake build-up time at speed, then the curve */
    public static double stopDist(double kmh, double a, double tReact) { double v = kmh / 3.6; return v * tReact + v * v / (2 * a); }

    /** the highest speed (km/h) that stops within d metres */
    public static double permitted(double d, double a, double tReact) {
        if (d <= 0) return 0;
        return 3.6 * a * (-tReact + Math.sqrt(tReact * tReact + 2 * d / a));
    }

    /** one deceleration that gives the same stop from v as {@code a} plus the reaction time does (for train protection) */
    public static double folded(double kmh, double a, double tReact) {
        double v = kmh / 3.6;
        if (v < 1) return a;
        return v * v / (2 * stopDist(kmh, a, tReact));
    }

    /** text the lettering font can draw (A-Z 0-9 - . : > $ / % + and space) */
    public static String clean(String s) { return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 .:/%+>$-]", ""); }

    static String f1(double v) { return String.format(Locale.ROOT, "%.1f", v); }
    static String f2(double v) { return String.format(Locale.ROOT, "%.2f", v); }
}
