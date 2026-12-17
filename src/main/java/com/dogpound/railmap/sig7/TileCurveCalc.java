package com.dogpound.railmap.sig7;

import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.mod.math.Vec3d;
import com.dogpound.railmap.RailMapConfig;
import com.dogpound.railmap.auto.Protection;
import com.dogpound.railmap.track.Rails;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.Locale;

/**
 * Overspeed / braking curve calculator (batch 7 #26): the braking curve train protection uses, worked out from the
 * service BRAKE RATE (0.5-1.3 m/s2), the rail ADHESION (dry / damp / wet / leaf fall / ice, or AUTO from the weather at
 * the train), the GRADIENT (-3..+3 %, or AUTO - measured from each train's own climb), and the REACTION + brake build-up
 * time (1-6 s): a = rate x adhesion + g x grade, stop = v t + v2 / 2a. With the ISSUE key on, protection (auto.Protection)
 * brakes every driven train within its COVERAGE to this curve instead of its fixed one. Screen: the stopping-distance
 * table, the nearest train live (its speed, grade, stopping distance, whether protection is braking it), and the
 * permitted speed for a TARGET distance.
 */
public class TileCurveCalc extends Sig7Tile {
    static final String[] PAGES = {"CURVE", "LIVE TRAIN", "TARGET", "EVENTS"};
    static final double[] RATE = {0.5, 0.7, 0.9, 1.1, 1.3};
    static final String[] ADH_N = {"AUTO", "DRY", "DAMP", "WET", "LEAVES", "ICE"};
    static final double[] ADH = {-1, 1.0, 0.85, 0.7, 0.45, 0.3};
    static final double[] GRADE = {Double.NaN, -3, -2, -1, 0, 1, 2, 3};
    static final double[] REACT = {1, 2, 3, 4, 6};
    static final int[] COVER = {256, 1024, Integer.MAX_VALUE};
    static final int[] TARGET = {200, 400, 800, 1600};

    private int served;
    private String lastServed = "";

    public TileCurveCalc() { super(0); }

    @Override public String wiredName() { return "Braking curve calculator " + Sig7.xz(pos); }

    double rate() { return RATE[Math.floorMod(ctl.get("s_rate"), RATE.length)]; }
    double react() { return REACT[Math.floorMod(ctl.get("s_react"), REACT.length)]; }
    int target() { return TARGET[Math.floorMod(ctl.get("s_tgt"), TARGET.length)]; }
    boolean issued() { return on() && ctl.get("k_issue") == 1; }
    boolean covers(double x, double z) { long c = COVER[Math.floorMod(ctl.get("s_cover"), COVER.length)]; double dx = x - pos.getX(), dz = z - pos.getZ(); return c == Integer.MAX_VALUE || dx * dx + dz * dz <= (double) c * c; }

    /** adhesion factor at a place: the selector, or AUTO from the weather there */
    double adhesion(World w, BlockPos at) {
        int s = Math.floorMod(ctl.get("s_adh"), ADH.length);
        if (s != 0) return ADH[s];
        if (!w.isRainingAt(at.up(2)) && !w.isRaining()) return 1.0;
        boolean cold = w.getBiome(at).getTemperature(at) < 0.15f;
        return cold ? 0.3 : w.isRainingAt(at.up(2)) ? 0.7 : 0.85;
    }

    /** grade in % (+ = rising): the selector, or AUTO = the train's measured grade */
    double grade(double measured) {
        double g = GRADE[Math.floorMod(ctl.get("s_grade"), GRADE.length)];
        return Double.isNaN(g) ? measured : g;
    }

    /** protection's deceleration for this train (reaction time folded in at its speed) */
    double decelFor(World w, Locomotive l, double kmh, double measuredGrade) {
        Vec3d p = l.getPosition();
        double a = Sig7.decel(rate(), adhesion(w, new BlockPos(p.x, p.y, p.z)), grade(measuredGrade));
        served++;
        lastServed = Rails.name(l);
        return Sig7.folded(kmh, a, react());
    }

    @Override
    public String gearState() { return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS (" + mains.what + ") - curve withdrawn" : (issued() ? "curve ISSUED to protection" : "calculating (not issued)") + String.format(Locale.ROOT, " · a %.2f m/s2", Sig7.decel(rate(), adhesion(world, pos), grade(0))); }

    @Override public int wiredLamp() { return !powered() ? 3 : !on() ? 2 : 1; }

    @Override
    protected void serverTick() {
        if (age % 20 == 15) mainsTick(60);
        if (age % 10 != 0) return;
        boolean pw = powered();
        Locomotive l = Sig7.nearestLoco(world, pos, 64);
        if (l != null) Sig7Hooks.measure(l);
        double kmh = l == null ? 0 : Math.abs(l.getCurrentSpeed().metric());
        double mg = l == null ? 0 : Sig7Hooks.grade(l.getUUID());
        BlockPos at = l == null ? pos : new BlockPos(l.getPosition().x, l.getPosition().y, l.getPosition().z);
        double adh = adhesion(world, at), a = Sig7.decel(rate(), adh, grade(mg)), t = react();
        double stop = Sig7.stopDist(kmh, a, t);
        boolean pen = l != null && Protection.penalised(l.getUUID());
        put("l_pwr", pw);
        put("l_mains", pw && on());
        put("l_iss", pw && issued());
        put("l_pen", pw && pen);
        put("l_low", pw && adh < 0.75);
        put("g_dec", pw ? (int) Math.min(100, a / 1.5 * 100) : 0);
        put("g_spd", pw ? (int) Math.min(100, kmh / 160 * 100) : 0);
        put("g_dist", pw ? (int) Math.min(100, stop / 2000 * 100) : 0);
        text("adec", pw ? Sig7.f2(a) + " M/S2" : "");
        switch (page(PAGES.length)) {
            case 0 -> screen(String.format(Locale.ROOT, "A %.2f M/S2 T %.0fS ADH %.2f", a, t, adh),
                    line(40, a, t), line(80, a, t), line(120, a, t), line(160, a, t),
                    issued() ? "ISSUED TO PROTECTION  " + served : "NOT ISSUED - FIXED " + Sig7.f2(RailMapConfig.autopilotBraking * 1.3));
            case 1 -> screen(l == null ? "NO TRAIN WITHIN 64 M" : Sig7.clean(Rails.name(l)),
                    l == null ? "" : String.format(Locale.ROOT, "SPEED %.0f KM/H", kmh),
                    l == null ? "" : String.format(Locale.ROOT, "GRADE %+.1f%%%s", grade(mg), Double.isNaN(GRADE[Math.floorMod(ctl.get("s_grade"), GRADE.length)]) ? " MEASURED" : " SET"),
                    l == null ? "" : String.format(Locale.ROOT, "STOPS IN %.0f M", stop),
                    l == null ? "" : pen ? "PROTECTION BRAKING" : "UNDER THE CURVE",
                    l == null || !issued() || !covers(at.getX(), at.getZ()) ? "NOT ON THIS CURVE" : "ON THIS CURVE");
            case 2 -> screen("TARGET " + target() + " M",
                    String.format(Locale.ROOT, "PERMITTED %.0f KM/H", Sig7.permitted(target(), a, t)),
                    String.format(Locale.ROOT, "REACTION RUN %.0f M AT 100", 100 / 3.6 * t),
                    String.format(Locale.ROOT, "FIXED CURVE %.0f KM/H", Sig7.permitted(target(), RailMapConfig.autopilotBraking * 1.3, 0)),
                    "LAST TRAIN " + Sig7.clean(lastServed),
                    "RATE " + rate() + " ADH " + ADH_N[Math.floorMod(ctl.get("s_adh"), ADH.length)]);
            default -> screen(logLines("EVENTS", 6));
        }
    }

    private static String line(int kmh, double a, double t) { return String.format(Locale.ROOT, "%3d KM/H  STOP %5.0f M", kmh, Sig7.stopDist(kmh, a, t)); }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.equals("k_issue")) {
            boolean now = ctl.get("k_issue") == 0;
            ctl.set("k_issue", now ? 1 : 0);
            event(now ? "CURVE ISSUED A " + Sig7.f2(Sig7.decel(rate(), adhesion(world, pos), grade(0))) : "CURVE WITHDRAWN");
            return now ? "§aCurve issued: protection brakes covered trains to it" : "§eCurve withdrawn: protection back on its fixed curve";
        }
        if (id.startsWith("s_") || id.startsWith("k_") || id.startsWith("m_")) return null;
        if (!powered()) return "§cCalculator dark - no 12 V";
        if (id.equals("print") && p != null) {
            double a = Sig7.decel(rate(), adhesion(world, pos), grade(0)), t = react();
            p.sendMessage(new TextComponentString(String.format(Locale.ROOT, "§b-- braking curve: a %.2f m/s2 (rate %.1f, adhesion %.2f, grade %+.1f %%), reaction %.0f s --", a, rate(), adhesion(world, pos), grade(0), t)));
            for (int v = 20; v <= 200; v += 20) p.sendMessage(new TextComponentString(String.format(Locale.ROOT, "§7%3d km/h  stops in %5.0f m", v, Sig7.stopDist(v, a, t))));
            return "§7Curve table printed";
        }
        return id.equals("ack") ? "§7Nothing to acknowledge" : null;
    }
}
