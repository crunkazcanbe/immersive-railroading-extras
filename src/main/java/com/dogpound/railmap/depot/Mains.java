package com.dogpound.railmap.depot;

import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.wire.Terminal;
import com.dogpound.railmap.wire.WireNet;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Mains power for the heavy depot and station machines (wheel lathe, bogie drop, wash plant, lift, escalator, lamps,
 * heaters): an IR Extras grid cable or machine touching the block, 120-480 V AC. Each second the running machine draws
 * its load in FE from that network (intakes, generators and batteries really give it up). 4.16 kV or more into a
 * 480 V motor burns its electronics out (the 12 V terminal's board - a screwdriver fixes it); DC or 12-48 V is just
 * the wrong supply. The 12 V terminal still powers the controls and screens.
 */
public final class Mains {
    public int state;                   // 0 none, 1 ok
    public String what = "no mains";
    public long fe;                     // drawn in the last second
    /** its cabinet's main MCB is off or fuse out (cabinet.Cabinet; memory only) */
    public boolean isolated;
    private int age = -1, hot, trips;

    /** once a second: look for a supply and draw `load` FE from it (0 = idle, just look). Returns true when state changed. */
    public boolean tick(World w, BlockPos p, Terminal term, String name, long load) {
        boolean changed = look(w, p, term, name, load);
        feedsControl(term);
        return changed;
    }

    private boolean look(World w, BlockPos p, Terminal term, String name, long load) {
        if (age < 0) age = (int) (p.toLong() & 15);
        if (age++ % 20 != 0) return false;
        int was = state;
        fe = 0;
        if (isolated) { state = 0; what = "isolated at its cabinet main MCB / fuse"; return was != state; }
        if (term != null && term.fail != null) { state = 0; what = term.failText(); return was != state; }   // a failed part: it can't run
        if (term != null && term.tripped) { state = 0; what = "TRIPPED on overload - screwdriver to reset"; return was != state; }
        try { if (com.dogpound.railmap.stn7.TileEnergyDesk.off(w, p, name, load)) { state = 0; what = "switched off by the station energy desk"; return was != state; } } catch (RuntimeException | LinkageError ignored) { }   // batch 7 #67
        if (!DepotConfig.mainsRequired) { state = 1; what = "mains not required (config)"; return was != state; }
        state = 0;
        what = "no mains - lay a grid cable to it (120-480 V AC)";
        GridData d = GridData.get(w);
        int fpi = 0;
        for (java.util.Map.Entry<BlockPos, EnumFacing> fp : com.dogpound.railmap.big.Big.feedPoints(w, p)) {   // its controller, then its frame
            BlockPos nb = fp.getKey();
            boolean onFrame = fpi++ >= 6;
            if (d.node(nb) == null) continue;
            GridData.Net n = d.netAt(nb, fp.getValue());
            if (n == null) continue;
            if (onFrame && (n.level == null || !n.level.ac || n.level.volts < 100 || n.level.volts > 690)) continue;   // on the frame only a proper supply counts
            if (!n.problem.isEmpty()) { what = "mains dead: " + n.problem; continue; }
            Elec.Level L = n.level;
            if (L != null && L.volts > 690) {
                if (term != null && !term.burnt && term.fail == null) {
                    term.fail(w, p, load > 0 ? Terminal.Fail.WINDING : Terminal.Fail.PCB, "fed " + L.label + " (built for 120-480 V)", name); WireNet.burnOut(w, p, name, L.label);
                    if (load > 0) com.dogpound.railmap.infra.Faults.severe(w, p, name, com.dogpound.railmap.infra.Faults.Size.HEAVY, "fed " + L.label + " (built for 120-480 V)");   // a running motor on HV: fire
                }
                what = "BURNT OUT - fed " + L.label;
                return true;
            }
            if (L != null && (!L.ac || L.volts < 100)) { what = "wrong supply: " + L.label + " (needs 120-480 V AC)"; continue; }
            if (load > 0 && L != null) {                                         // overload: the supply breaker trips (I squared t; a dead short at once)
                double a = com.dogpound.railmap.infra.Supply.amps(load * 100.0, L), cap = com.dogpound.railmap.infra.Supply.capacityA(d.node(nb), L), ratio = a / cap;
                if (ratio >= 1) hot += ratio >= 3 ? 100 : (int) Math.ceil(ratio * ratio); else hot = Math.max(0, hot - 1);
                if (hot >= 20 && term != null) {
                    hot = 0;
                    term.tripped = true;
                    if (++trips >= 3 && term.fail == null) { trips = 0; term.fail(w, p, Terminal.Fail.CONTACTOR, "contacts welded after repeated overload trips", name); }
                    String why = String.format(java.util.Locale.ROOT, "overload %.0f A on a %.0f A feed", a, cap);
                    what = "TRIPPED: " + why + " - lay a bigger cable, screwdriver to reset";
                    com.dogpound.railmap.infra.Faults.trip(w, p, name, why);
                    if (ratio >= 5) {                                            // a dead short: the motor is gone, heavy plant burns
                        if (term.fail == null) { term.fail(w, p, Terminal.Fail.WINDING, "dead short - " + why, name); WireNet.burnOut(w, p, name, L.label); }
                        com.dogpound.railmap.infra.Faults.severe(w, p, name, L.volts >= 400 ? com.dogpound.railmap.infra.Faults.Size.HEAVY : com.dogpound.railmap.infra.Faults.Size.SMALL, "dead short - " + why);
                    }
                    return true;
                }
            }
            if (load > 0) {
                long got = d.draw(n, load);
                if (got < load) { what = "supply can't carry the load (" + got + "/" + load + " FE)"; continue; }
                fe = got;
            }
            state = 1;
            what = L == null ? "mains" : L.label;
            break;
        }
        if (state == 0) {                                                       // station emergency power (batch 3 #30): battery / standby generator
            String em = null;
            try { em = com.dogpound.railmap.stn.EmergencyPower.feed(w, p, name, load); } catch (RuntimeException | LinkageError ignored) { }
            if (em != null) { state = 1; what = em; fe = load; }
        }
        return was != state;
    }

    public boolean ok() { return state == 1; }

    /** a live mains supply runs the gear's own control transformer, so its panel needs no 12 V wire laid to it */
    public void feedsControl(Terminal term) { if (term != null) term.selfPowered = state == 1; }

    public void write(NBTTagCompound t) { t.setByte("mains", (byte) state); t.setString("mainsW", what); }
    public void read(NBTTagCompound t) { state = t.getByte("mains"); what = t.getString("mainsW"); }
}
