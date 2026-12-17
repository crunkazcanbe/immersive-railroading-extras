package com.dogpound.railmap.shop7;

import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.depot.FleetData;
import com.dogpound.railmap.server.WearData;
import com.dogpound.railmap.sim.SimData;
import com.dogpound.railmap.track.Rails;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.world.World;

import java.util.*;

/**
 * What the Bearing Vibration Analyzer (#75) reads at one axlebox, built from the vehicle's real state: its bearing
 * wear (one bearing on the vehicle is the bad one - which one, and whether outer race, inner race or roller, is fixed
 * per vehicle; the others carry a third of it), its wheel flat (on one axle) and out-of-roundness, its bogie
 * misalignment (#72: 1X + 2X), and on locomotives the engine firing frequency and the traction-motor magnetic hum.
 * <p>
 * Defect frequencies from the shaft speed fr = v / (pi D) and a taper-roller cartridge (20 rollers, d/D 0.17, 10 deg):
 * BPFO = Nb/2 fr (1 - r cos a), BPFI = Nb/2 fr (1 + r cos a), BSF = D/2d fr (1 - (r cos a)^2), FTF = fr/2 (1 - r cos a).
 * Bearing damage shows first in the envelope (gE, stage 2), then as velocity peaks with harmonics (stage 3, inner race
 * with 1X sidebands), then as a raised noise floor (stage 4). Severity: overall velocity RMS in ISO 10816 zones.
 * The diagnosis reads the spectrum it made (peaks over threshold), not the hidden wear.
 */
public final class Vibration {
    private Vibration() {}

    public static final int BINS = 120;
    static final int NB = 20;
    static final double R = 0.17 * Math.cos(Math.toRadians(10));
    public static final String[] ZONE = {"A", "B", "C", "D"};
    public static final String[] ZONE_TXT = {"A good", "B acceptable", "C restricted - plan work", "D DAMAGE - take out of service"};

    public static int zone(double rms) { return rms < 1.8 ? 0 : rms < 4.5 ? 1 : rms < 7.1 ? 2 : 3; }

    public static double[] defects(double fr) {
        return new double[]{NB / 2.0 * fr * (1 - R), NB / 2.0 * fr * (1 + R), 1 / (2 * 0.17) * fr * (1 - R * R), fr / 2 * (1 - R)};
    }

    static long hash(UUID u, int k) {
        long h = u.getLeastSignificantBits() ^ (u.getMostSignificantBits() * 0x9E3779B97F4A7C15L) ^ (k * 0xC2B2AE3D27D4EB4FL);
        h ^= h >>> 31; h *= 0xBF58476D1CE4E5B9L; h ^= h >>> 29;
        return h & Long.MAX_VALUE;
    }

    public static int boxes(EntityRollingStock s) { return Rails.axles(s) * 2; }
    public static int badBox(UUID u, int boxes) { return (int) (hash(u, 1) % Math.max(1, boxes)); }
    /** 0 outer race, 1 inner race, 2 rolling element */
    public static int defectType(UUID u) { long h = hash(u, 3) % 20; return h < 12 ? 0 : h < 17 ? 1 : 2; }
    static int flatAxle(UUID u, int axles) { return (int) (hash(u, 2) % Math.max(1, axles)); }

    /** a measurement; rng gives the noise (world rand on the server, a fixed seed in the self-test) */
    public static NBTTagCompound measure(World w, EntityRollingStock s, int box, Random rng) {
        UUID u = s.getUUID();
        WearData.Record r = WearData.get(w).of(u);
        SimData.Car car = SimData.get(w).of(u);
        FleetData f = FleetData.get(w);
        FleetData.Comp ws = f.comp(f.unit(u), FleetData.Kind.WHEELS, w.getTotalWorldTime());
        double kmh = Alignment.kmh(s);
        boolean rig = false;
        if (kmh < 3 && Alignment.rotating(w, u)) { kmh = Alignment.ROT_KMH; rig = true; }
        int axles = Rails.axles(s), boxes = axles * 2;
        box = Math.floorMod(box, boxes);
        double rpm = 0, throttle = 0;
        boolean loco = s instanceof Locomotive;
        if (loco) { rpm = car.rpm; try { throttle = ((Locomotive) s).getThrottle(); } catch (RuntimeException ignored) { } }
        return build(u, box, boxes, kmh, ws.diameter <= 0 ? 920 : ws.diameter, r.wear, car.flatMm, Alignment.misalignVib(w, u, r.km, r.wear[WearData.Part.WHEELS.ordinal()]),
                loco, rpm, throttle, rig, rng);
    }

    /** the pure maths (the self-test calls it directly) */
    public static NBTTagCompound build(UUID u, int box, int boxes, double kmh, double diaMm, float[] wear, float flatMm, double misalign,
                                       boolean loco, double rpm, double throttle, boolean onRig, Random rng) {
        NBTTagCompound t = new NBTTagCompound();
        t.setInteger("box", box); t.setInteger("boxes", boxes); t.setDouble("kmh", kmh); t.setBoolean("rig", onRig);
        if (kmh < 3) {
            t.setBoolean("still", true);
            t.setString("diag", "NO SHAFT ROTATION - measure on a moving train (over 3 km/h) or spin the wheelsets on a Bogie Alignment Rig (ROTATE)");
            return t;
        }
        double fr = kmh / 3.6 / (Math.PI * diaMm / 1000);
        double[] d = defects(fr);
        double fmax = Math.max(60, Math.min(1000, Math.ceil(d[1] * 4.5 / 10) * 10));
        double bw = BINS / fmax;
        double[] vel = new double[BINS], env = new double[BINS];
        double sp = Math.sqrt(Math.max(0.2, kmh / 60));                     // amplitudes grow with speed
        int axle = box / 2;
        int bad = badBox(u, boxes), type = defectType(u);
        double bear = wear[WearData.Part.BEARINGS.ordinal()] * (box == bad ? 1 : 0.3);
        double wheels = wear[WearData.Part.WHEELS.ordinal()];
        List<String> peaks = new ArrayList<>();
        // ---- bearing defect ----
        double df = d[type == 0 ? 0 : type == 1 ? 1 : 2];
        String dn = type == 0 ? "BPFO" : type == 1 ? "BPFI" : "BSF";
        double envA = bear < 20 ? 0 : Math.min(3.5, (bear - 20) / 25.0);
        double velA = bear < 55 ? 0 : Math.min(4.5, (bear - 55) / 12.0) * sp;
        for (int h = 1; h <= 5; h++) {
            add(env, df * h, bw, envA / h);
            if (type == 1) { add(env, df * h - fr, bw, envA / (2.5 * h)); add(env, df * h + fr, bw, envA / (2.5 * h)); }
            if (type == 2) add(env, d[3] * h, bw, envA / (3 * h));            // cage modulation
            if (h <= 4) {
                add(vel, df * h, bw, velA / (1 + 0.6 * (h - 1)));
                if (type == 1 && velA > 0) { add(vel, df * h - fr, bw, velA / (3 * h)); add(vel, df * h + fr, bw, velA / (3 * h)); }
            }
        }
        // ---- wheels: flat (impacts once a turn, many harmonics) + out of round, misalignment 1X + 2X ----
        double flat = axle == flatAxle(u, Math.max(1, boxes / 2)) ? flatMm : 0;
        double oor = Math.max(0, wheels - 30) / 70.0 * 1.2 * sp;
        add(vel, fr, bw, 0.25 * sp + oor + flat * 0.06 * sp + misalign * 0.35 * sp);
        add(vel, 2 * fr, bw, oor * 0.5 + flat * 0.05 * sp + misalign * 0.8 * sp);
        add(vel, 3 * fr, bw, oor * 0.25 + flat * 0.045 * sp);
        for (int h = 4; h <= 12 && flat > 0; h++) add(vel, h * fr, bw, flat * 0.04 * sp * Math.exp(-(h - 4) * 0.12));
        // ---- locomotive: engine firing order (V12, 4-stroke: 6 firings / rev) and 2 x 50 Hz motor hum ----
        if (loco && rpm > 100) {
            double fire = rpm / 60 * 6;
            add(vel, fire, bw, 0.3 + wear[WearData.Part.ENGINE.ordinal()] * 0.015);
            add(vel, rpm / 60, bw, 0.15 + wear[WearData.Part.ENGINE.ordinal()] * 0.008);
        }
        if (loco && throttle > 0.05) add(vel, 100, bw, (0.1 + wear[WearData.Part.ELECTRICAL.ordinal()] * 0.012) * throttle);
        // ---- noise: the floor rises with speed and in stage 4 ----
        double floor = 0.04 * sp + (bear > 85 ? (bear - 85) * 0.012 * sp : 0);
        double efloor = 0.05 + bear * 0.003;
        double sum = 0, esum = 0;
        for (int i = 0; i < BINS; i++) {
            vel[i] += floor * (0.5 + rng.nextDouble());
            env[i] += efloor * (0.5 + rng.nextDouble());
            sum += vel[i] * vel[i];
            esum += env[i] * env[i];
        }
        double rms = Math.sqrt(sum / 1.5), ge = Math.sqrt(esum / 4);
        // ---- what the analyzer finds in it ----
        String[] names = {"1X", "2X", "BPFO", "BPFI", "BSF", "FTF"};
        double[] fs = {fr, 2 * fr, d[0], d[1], d[2], d[3]};
        for (int i = 0; i < fs.length; i++) {
            int b = (int) Math.round(fs[i] * bw);
            if (b < 1 || b >= BINS) continue;
            peaks.add(String.format(Locale.ROOT, "%.2f|%s|%.3f|%.3f", fs[i], names[i], vel[b], env[b]));
        }
        List<String> diag = new ArrayList<>();
        double e1 = at(env, df, bw), base = efloor * 1.5;
        if (e1 > base * 3 && at(env, df * 2, bw) > base * 1.6) {
            int stage = at(vel, df, bw) > floor * 6 ? (floor > 0.04 * sp * 2 ? 4 : 3) : 2;
            diag.add((type == 0 ? "OUTER RACE" : type == 1 ? "INNER RACE" : "ROLLER") + " DEFECT at " + dn + " " + String.format(Locale.ROOT, "%.1f Hz", df) + " - stage " + stage + (type == 1 ? " (1X sidebands)" : ""));
        }
        if (at(vel, 2 * fr, bw) > Math.max(0.6, at(vel, fr, bw) * 0.7)) diag.add("HIGH 2X - bogie misalignment: check it on the alignment rig");
        if (at(vel, 6 * fr, bw) > 0.35 && at(vel, 8 * fr, bw) > 0.25) diag.add("1X HARMONIC COMB - WHEEL FLAT on axle " + (axle + 1) + ": wheel lathe");
        else if (at(vel, fr, bw) > 1.2) diag.add("HIGH 1X - out-of-round wheels: reprofile at the wheel lathe");
        if (diag.isEmpty()) diag.add(rms < 1.8 && ge < 1 ? "NO DEFECT FOUND" : "RAISED LEVEL - no clear defect pattern, trend it");
        int z = zone(rms);
        t.setDouble("fr", fr); t.setDouble("fmax", fmax); t.setDouble("rms", rms); t.setDouble("ge", ge); t.setInteger("zone", z);
        t.setIntArray("vel", toInt(vel)); t.setIntArray("env", toInt(env));
        t.setIntArray("def", toInt(d));
        NBTTagList pl = new NBTTagList();
        for (String p : peaks) pl.appendTag(new NBTTagString(p));
        t.setTag("peaks", pl);
        t.setString("diag", String.join(";", diag));
        return t;
    }

    static void add(double[] a, double f, double binsPerHz, double amp) {
        if (amp <= 0) return;
        double x = f * binsPerHz;
        int c = (int) Math.round(x);
        for (int k = -1; k <= 1; k++) {
            int i = c + k;
            if (i < 1 || i >= a.length) continue;
            double wgt = k == 0 ? 1 : 0.35;                                   // Hanning leakage into the next bins
            a[i] = Math.sqrt(a[i] * a[i] + (amp * wgt) * (amp * wgt));
        }
    }

    static double at(double[] a, double f, double binsPerHz) {
        int i = (int) Math.round(f * binsPerHz);
        return i < 1 || i >= a.length ? 0 : a[i];
    }

    static int[] toInt(double[] a) { int[] o = new int[a.length]; for (int i = 0; i < a.length; i++) o[i] = (int) Math.round(a[i] * 1000); return o; }
}
