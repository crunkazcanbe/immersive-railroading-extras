package com.dogpound.railmap.infra;

import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.TileGrid;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Locale;

/**
 * A machine's real mains supply from the IR Extras grid (her rule 2026-10-11: "its real supply at the right voltage
 * from the grid ... no supply means it doesn't run"), the way the factory's Power Inlet does it: a cable, breaker or
 * transformer of a grid network TOUCHING the machine feeds it. The machine is built for a range of levels; a level it is
 * not built for is refused (wrong kind: AC for DC) or locks it out (undervoltage), and overvoltage burns it out after a
 * warning - the screwdriver repairs it (its 12 V terminal goes BURNT too, so the usual screwdriver click fixes both).
 * What it draws is a real load on that network (GridData.draw, and the touching node's drawThis).
 */
public final class Supply {
    private final Elec.Level[] built;
    public boolean ok, burnt;
    /** its cabinet's main MCB is off or fuse out (cabinet.Cabinet; memory only) */
    public boolean isolated;
    /** wired to a network at a level it is built for (even if that network is dead right now) */
    public boolean connected;
    public String what = "no grid supply touching it";
    public Elec.Level level;
    public double share, kw;
    private int over;
    /** how big the plant is: what a bad fault does to it (Faults) - from its highest built level, a table can raise it */
    public Faults.Size size;
    /** its 12 V terminal: an overload trip latches there (the screwdriver resets it) - null = recloses by itself after 30 s */
    public transient com.dogpound.railmap.wire.Terminal term;
    /** what the messages and alarms call it */
    public transient String name = "Machine";
    /** the supply breaker opened on overload (memory; a terminal keeps the latch across saves) */
    public boolean tripped;
    public String tripWhy = "";
    private int hot, reclose;
    /** last second's network (not saved) */
    public transient GridData.Net net;
    public transient BlockPos at;

    public Supply(Elec.Level... built) {
        this.built = built;
        double v = maxVolts();
        size = v >= 4000 ? Faults.Size.BIG : v >= 400 ? Faults.Size.HEAVY : Faults.Size.SMALL;
    }

    /** the supply side of the screen code: NO SUPPLY / WRONG VOLTAGE / TRIPPED (null = fine) */
    public String code() {
        if (ok) return null;
        if (tripped) return "TRIPPED";
        if (burnt) return "BURNT OUT";
        return level != null && !connected && net != null ? "WRONG VOLTAGE" : "NO SUPPLY";
    }

    /** current a load of `watts` draws at level `lv` (3-phase: per line) */
    public static double amps(double watts, Elec.Level lv) { return lv == null || lv.volts <= 0 ? 0 : lv.amps(watts / 0.9); }   // pf 0.9

    /**
     * what the grid node it is fed from can carry, A: a cable its ampacity, a converter its kVA at that level; other
     * machines (breakers, busbars of an intake) are not the weak link here
     */
    public static double capacityA(GridData.Node n, Elec.Level lv) {
        if (n == null || lv == null) return Double.MAX_VALUE;
        if (n.kind == com.dogpound.railmap.grid.GridKind.CABLE) return n.cable().ampacity() * Math.max(0.3, n.derate);
        if (n.kind.converter() && n.kva > 0) return lv.amps(n.kva * 1000.0);
        return Double.MAX_VALUE;
    }

    public String built() {
        StringBuilder b = new StringBuilder();
        for (Elec.Level l : built) b.append(b.length() == 0 ? "" : " / ").append(l.label);
        return b.toString();
    }

    private double maxVolts() { double m = 0; for (Elec.Level l : built) m = Math.max(m, l.volts); return m; }

    private boolean fits(Elec.Level lv) { for (Elec.Level l : built) if (l == lv) return true; return false; }

    /**
     * Once a second: find the network touching pos, judge its level, draw {@code watts} for one second.
     * Returns the share delivered (0..1). {@code burn} is told when overvoltage destroys the machine.
     */
    public double tick(World w, BlockPos pos, double watts, Runnable burn, java.util.function.Consumer<String> warn) {
        double got = look(w, pos, watts, burn, warn);
        if (term != null) term.selfPowered = ok;                                // a live supply runs the gear's own control transformer
        return got;
    }

    private double look(World w, BlockPos pos, double watts, Runnable burn, java.util.function.Consumer<String> warn) {
        net = null; at = null; share = 0; kw = 0;
        if (isolated) { ok = false; connected = false; what = "isolated at its cabinet main MCB / fuse"; return 0; }
        if (term != null && term.fail != null) { ok = false; connected = false; what = term.failText(); return 0; }   // a failed part: it can't run
        if (burnt) { ok = false; connected = false; what = "BURNT OUT - screwdriver to repair"; return 0; }
        if (tripped && term != null && !term.tripped) tripped = false;              // reset at the terminal (screwdriver)
        if (tripped && term == null && ++reclose >= 30) { tripped = false; reclose = 0; }
        if (tripped) { ok = false; connected = false; what = "TRIPPED: " + tripWhy + (term != null ? " - screwdriver to reset" : " - recloses by itself"); return 0; }
        GridData d = GridData.get(w);
        GridData.Node node = null;
        int fpi = 0;
        for (java.util.Map.Entry<BlockPos, EnumFacing> fp : com.dogpound.railmap.big.Big.feedPoints(w, pos)) {   // its controller, then its frame
            BlockPos q = fp.getKey();
            boolean onFrame = fpi++ >= 6;
            if (!w.isBlockLoaded(q) || d.node(q) == null) continue;               // any grid block, a plain cable too (cables have no tile entity)
            GridData.Net n = d.netAt(q, fp.getValue());
            if (n == null) continue;
            if (onFrame && !fits(n.level)) continue;                         // on the frame only its own voltage counts: a stray cable brushing it never burns it
            net = n; node = d.node(q); at = q;
            break;
        }
        if (net == null) { ok = false; connected = false; level = null; what = "no grid supply touching it (needs " + built() + ")"; over = 0; return 0; }
        level = net.level;
        connected = false;
        if (level == null) { ok = false; what = "legacy network has no voltage level - give its cables a spec"; return 0; }
        if (level.volts > maxVolts() * 1.15) {                               // too much: a warning, then it goes
            ok = false;
            what = "OVERVOLTAGE: fed " + level.label + ", built for " + built();
            boolean badly = level.volts >= maxVolts() * 2;                       // a badly wrong voltage: heavy plant goes fast
            over += badly && size != Faults.Size.SMALL ? 3 : 1;
            if (over >= 15 && over < 18 && warn != null) warn.accept("§6⚠ fed " + level.label + " - built for " + built() + "! Open the breaker NOW");
            if (over >= 30) {
                over = 0; burnt = true; what = "BURNT OUT - fed " + level.label;
                if (burn != null) burn.run();
                if (badly) Faults.severe(w, pos, name, size, "fed " + level.label + ", built for " + built());
            }
            return 0;
        }
        over = Math.max(0, over - 2);
        if (!fits(level)) {
            ok = false;
            boolean kindOk = false;
            for (Elec.Level l : built) kindOk |= l.ac == level.ac;
            what = !kindOk ? (level.ac ? "needs DC, fed " : "needs AC, fed ") + level.label : "WRONG VOLTAGE: " + level.label + " (needs " + built() + ") - locked out";
            return 0;
        }
        connected = true;                                                    // wired to a network it is built for
        if (!net.problem.isEmpty()) { ok = false; what = "supply dead: " + net.problem; return 0; }
        ok = true;
        what = level.label;
        if (watts <= 0) { share = 1; return 1; }
        double a = amps(watts, level), cap = capacityA(node, level), ratio = a / cap;
        if (ratio >= 1) {                                                    // overload: I squared t, a dead short is instant
            hot += ratio >= 3 ? 100 : (int) Math.ceil(ratio * ratio);
            if (hot >= 20) {
                hot = 0; tripped = true; reclose = 0; ok = false;
                tripWhy = String.format(Locale.ROOT, "overload %.0f A on a %.0f A feed", a, cap);
                if (term != null) term.tripped = true;
                what = "TRIPPED: " + tripWhy;
                Faults.trip(w, pos, name, tripWhy);
                if (ratio >= 5) {                                            // that much is a dead short, not a load
                    burnt = true;
                    if (burn != null) burn.run();
                    Faults.severe(w, pos, name, size, "dead short - " + tripWhy);
                }
                if (warn != null) warn.accept("§c⚡ supply TRIPPED: " + tripWhy + " - lay a bigger cable, then reset it with a screwdriver");
                return 0;
            }
        } else hot = Math.max(0, hot - 1);
        long fe = Math.max(1, Math.round(watts / 100));                       // 1 FE / s = 100 W
        long got = d.draw(net, fe);
        if (node != null) node.drawThis += got;
        share = Math.min(1, got / (double) fe);
        kw = watts * share / 1000;
        if (share < 0.5) { ok = false; what = "supply too weak: " + Math.round(share * 100) + "% of " + Math.round(watts / 1000) + " kW"; }
        return share;
    }

    public String status() { return (ok ? "§a" : burnt || tripped ? "§c" : "§e") + what + (ok && kw > 0 ? String.format(Locale.ROOT, " §7(%.1f kW)", kw) : ""); }

    public void write(NBTTagCompound t) { t.setBoolean("supBurnt", burnt); t.setBoolean("supTrip", tripped); t.setString("supTripW", tripWhy); }
    public void read(NBTTagCompound t) { burnt = t.getBoolean("supBurnt"); tripped = t.getBoolean("supTrip"); tripWhy = t.getString("supTripW"); }
}
