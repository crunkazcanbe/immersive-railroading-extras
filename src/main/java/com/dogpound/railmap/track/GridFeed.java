package com.dogpound.railmap.track;

import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Heavy loads on the real grid (point heaters, tunnel jet fans): a Power Cable or grid machine touching the block at
 * 400 V .. 11 kV feeds it, and what it uses is drawn from that network once a second like any other load.
 * Faults (her rule 2026-10-26), latched on the gear's 12 V terminal: more than the feed can carry trips its supply
 * breaker (sparks; screwdriver resets it), five times more is a dead short; a level above 11 kV (13.8 kV, 25 kV, 69 kV)
 * burns its motors / heaters out at once - both of those set heavy plant on fire.
 */
public final class GridFeed {
    private GridFeed() {}

    /** the last call's result for display */
    public static final class Result { public boolean ok; public String what = ""; public double kw; }

    /** draw kw for one second from a touching grid network; kw <= 0 just checks the supply */
    public static Result draw(World w, BlockPos pos, double kw) {
        Result r = new Result();
        if (!TrackConfig.heatersAndFansNeedGrid) { r.ok = true; r.kw = kw; r.what = "local supply (config)"; return r; }
        com.dogpound.railmap.wire.Terminal term = w.getTileEntity(pos) instanceof com.dogpound.railmap.wire.IWiredGear g ? g.term() : null;
        String name = term == null ? "Plant" : ((com.dogpound.railmap.wire.IWiredGear) w.getTileEntity(pos)).wiredName();
        if (term != null && term.burnt) { r.what = "BURNT OUT - screwdriver to repair"; return r; }
        if (term != null && term.tripped) { r.what = "supply TRIPPED - screwdriver to reset"; return r; }
        GridData d = GridData.get(w);
        r.what = "no grid supply (lay a Power Cable to it, 400 V - 11 kV)";
        for (EnumFacing f : EnumFacing.values()) {
            BlockPos nb = pos.offset(f);
            if (d.node(nb) == null) continue;
            GridData.Net n = d.netAt(nb, f.getOpposite());
            if (n == null) continue;
            if (!n.problem.isEmpty()) { r.what = "grid supply dead: " + n.problem; continue; }
            if (n.level == null || n.level.volts < 380) { r.what = "grid supply too low: " + (n.level == null ? "no voltage" : n.level.label); continue; }
            if (n.level.volts > 11000) {
                r.what = "grid supply too high: " + n.level.label + " (needs a transformer down to 400 V - 11 kV)";
                if (term != null && !term.burnt) {                                  // way over its insulation: flashover, the plant burns
                    term.burnt = true;
                    com.dogpound.railmap.wire.WireNet.burnOut(w, pos, name, n.level.label);
                    com.dogpound.railmap.infra.Faults.severe(w, pos, name, com.dogpound.railmap.infra.Faults.Size.HEAVY, "fed " + n.level.label + " (built for 400 V - 11 kV)");
                    r.what = "BURNT OUT - fed " + n.level.label;
                    return r;
                }
                continue;
            }
            if (kw <= 0) { r.ok = true; r.what = n.level.label + " available"; return r; }
            if (term != null) {                                                     // overload: trip; five times over = a dead short
                double a = com.dogpound.railmap.infra.Supply.amps(kw * 1000, n.level), cap = com.dogpound.railmap.infra.Supply.capacityA(d.node(nb), n.level);
                if (a > cap * 1.25) {
                    term.tripped = true;
                    String why = String.format(java.util.Locale.ROOT, "overload %.0f A on a %.0f A feed", a, cap);
                    com.dogpound.railmap.infra.Faults.trip(w, pos, name, why);
                    if (a >= cap * 5) { term.burnt = true; com.dogpound.railmap.infra.Faults.severe(w, pos, name, com.dogpound.railmap.infra.Faults.Size.HEAVY, "dead short - " + why); }
                    r.what = "supply TRIPPED: " + why;
                    return r;
                }
            }
            long want = Math.max(1, Math.round(kw * 1000 / Elec.W_PER_FE_T * 20));      // FE for one second
            long got = d.draw(n, want);
            r.ok = got >= want * 0.9;
            r.kw = kw * got / (double) want;
            r.what = n.level.label + (r.ok ? String.format(java.util.Locale.ROOT, " · %.1f kW", r.kw) : " · supply can't carry the load");
            return r;
        }
        return r;
    }
}
