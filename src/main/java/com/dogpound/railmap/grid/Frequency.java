package com.dogpound.railmap.grid;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * R3 (12-15): the frequency of an AC island, worked out from the power balance once a second (the solver calls it).
 * <p>
 * Every synchronous machine on the island (diesel sets, steam turbines, full-size power stations) shares one speed.
 * Each has a governor: droop (5 %: a 1 % frequency drop asks for 20 % more power), a secondary / AGC loop that slowly
 * walks its setpoint back to 60 Hz, a ramp limit (a coal unit is slow, a hydro set quick) and a ceiling (fuel, the
 * boiler, the water it has). The rotating mass carries the difference until the governors catch up:
 * df/dt = (P mech + P HVDC - P load) / (2 &Sigma; H S). Load falls a little with frequency (damping D = 1.5).
 * So a load step dips the frequency, a big one past what the units can ramp to keeps it low (UFLS - the Auto
 * Controller or an IED's 81U - must shed), and losing a unit is a sudden dip. Utility-tied networks stay at 60 Hz.
 * <p>
 * Each machine keeps the island frequency in its node (hz), so a rebuilt network (a breaker operating) starts from
 * where its machines were.
 */
public final class Frequency {
    private Frequency() {}

    static final double DROOP = 0.05, AGC = 0.15, DAMP = 1.5;

    /** defaults for gear that does not set its own (TileGrid gensets): ramp pu/s, inertia H s */
    static double ramp(GridData.Node n) { return n.gRamp >= 0 ? n.gRamp : n.kind == GridKind.DIESEL ? 0.35 : 0.12; }
    static double inertia(GridData.Node n) { return n.gH > 0 ? n.gH : n.kind == GridKind.DIESEL ? 1.2 : 4.0; }
    static double ceiling(GridData.Node n) { return n.gMax >= 0 ? n.gMax : 1.1; }

    /**
     * the island's frequency (pu) after one second with pLoad watts of load on it; sets each machine's hz / pm and the
     * network's rocof / genW / hvdcW. Returns 1 if the network is utility-tied or has no rotating machine.
     */
    static double island(GridData d, GridData.Net n, double pLoad, boolean utility) {
        List<GridData.Node> gens = new ArrayList<>();
        double hvdc = 0;
        for (long p : n.nodes) {
            GridData.Node nd = d.nodes().get(p);
            if (nd == null) continue;
            if (nd.kind.rotating() && nd.feeding()) gens.add(nd);
            if (nd.kind == GridKind.HVDC && nd.feeding()) hvdc += nd.hvdcW;
        }
        n.hvdcW = hvdc;
        if (utility || gens.isEmpty()) {
            for (GridData.Node g : gens) { g.hz = 0; g.pm = Math.min(1, pLoad / Math.max(1, ratingW(g) * gens.size())); g.pset = g.pm; }
            n.rocof = 0; n.genW = 0;
            return 1;
        }
        double f = 0, sw = 0, hs = 0;
        for (GridData.Node g : gens) {
            double s = ratingW(g);
            double gf = g.hz > 0 ? g.hz : g.speed > 0.5 ? g.speed : 1;      // just closed on: its own shaft speed
            f += gf * s; sw += s; hs += inertia(g) * s;
            if (g.hz <= 0) { g.pm = Math.min(ceiling(g), pLoad / Math.max(1, sw)); g.pset = g.pm; }   // a fresh unit picks up its share
        }
        f /= sw;
        double f0 = f;
        final int steps = 20;
        final double dt = 1.0 / steps;
        double mech = 0;
        for (int i = 0; i < steps; i++) {
            mech = 0;
            for (GridData.Node g : gens) {
                double top = ceiling(g), lo = Math.min(g.gMin, top);
                g.pset = Math.max(lo, Math.min(top, g.pset + AGC * (1 - f) / DROOP * dt));   // secondary control: back to 60 Hz
                double target = Math.max(0, Math.min(top, g.pset + (1 - f) / DROOP));   // droop may unload it below its minimum (it runs light, a little fast)
                double r = ramp(g) * dt;
                g.pm += Math.max(-3 * r, Math.min(r, target - g.pm));            // unloading (fuel / gate closing) is quicker than loading
                if (g.pm > top) g.pm = top;
                mech += g.pm * ratingW(g);
            }
            double load = pLoad * (1 + DAMP * (f - 1));
            f += (mech + hvdc - load) / (2 * hs) * dt;
            f = Math.max(0.80, Math.min(1.06, f));
        }
        for (GridData.Node g : gens) g.hz = f;
        n.rocof = f - f0;
        n.genW = mech;
        return f;
    }

    static double ratingW(GridData.Node g) { return Math.max(1000, g.kva * 1000.0); }

    /** one line for the SCADA hub / commands */
    public static String line(GridData.Net n) {
        if (n.level == null || !n.level.ac) return "DC";
        return String.format(Locale.ROOT, "%.3f Hz  df/dt %+.3f Hz/s  gen %s  HVDC %s  load %s%s", n.level.hz * n.hzPu, n.rocof * n.level.hz,
                Elec.si(n.genW, "W"), Elec.si(n.hvdcW, "W"), Elec.si(n.pW, "W"), n.utility ? "  (utility-tied)" : "  (island)");
    }
}
