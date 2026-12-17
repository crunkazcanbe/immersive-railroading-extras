package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.wire.IWiredMachine;
import com.dogpound.railmap.wire.WireNet;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;
import java.util.Locale;

/**
 * The 12 V signal bus of the batch 10 furniture factory (requested feature). A machine's control terminal is a multi-drop I/O card on the
 * Instrument Wire it is landed on (WireNet.bus - wires, chases and radios, the same walk the console's WIRED page uses).
 * It sends six discrete signals - START, STOP, E-STOP, RECIPE n, JOB DONE, FAULT - each tagged with a GROUP (1-8, a
 * real line address so two lines can share one wire). Every Node on the bus whose LISTEN group matches reacts:
 * that is how a sawmill's JOB DONE starts the finishing line, how one machine's TX buttons remote-start another, and
 * how a line-wide E-stop zone drops every machine on it. Public so other packages (furn10b) can join the same bus.
 */
public final class SigBus {
    private SigBus() {}

    public enum Sig {
        START("START", "ST"), STOP("STOP", "SP"), ESTOP("E-STOP", "ES"), RECIPE("RECIPE", "RC"), JOB_DONE("JOB DONE", "JD"), FAULT("FAULT", "FT");
        public final String label, abbr;
        Sig(String label, String abbr) { this.label = label; this.abbr = abbr; }
    }

    /** a machine on the bus */
    public interface Node extends IWiredMachine {
        /** a signal on the wire; true = this node acted on it (its listen group matched) */
        boolean busSignal(Sig s, int group, int arg, String from);
    }

    private static int depth;

    /**
     * Put a signal on the bus reaching `from` (the sender's terminal). Returns how many machines took it. Re-entry is
     * capped (a JOB DONE that starts a machine that instantly finishes cannot loop the wire forever).
     */
    public static int raise(World w, BlockPos from, String name, Sig s, int group, int arg) {
        if (w == null || w.isRemote || depth > 4) return 0;
        depth++;
        int n = 0;
        try {
            List<BlockPos> bus = WireNet.bus(w, from);
            for (BlockPos p : bus) {
                if (p.equals(from) || !w.isBlockLoaded(p)) continue;
                TileEntity t = w.getTileEntity(p);
                if (t instanceof Node node && !t.isInvalid() && node.busSignal(s, group, arg, name)) n++;
            }
        } finally { depth--; }
        return n;
    }

    /** does a node listening on rx (0 = off) take a signal sent on group g */
    public static boolean hears(int rx, int g) { return rx > 0 && rx == g; }

    /** what a node does with a signal: the reaction table of the I/O card (pure - the self-test runs it) */
    public enum Act { NONE, START, STOP, HOLD_ESTOP, HOLD_FAULT, SET_RECIPE, REFUSED_LOCAL }

    public static Act react(Sig s, boolean remote, boolean startOnDone, boolean holdOnFault) {
        switch (s) {
            case STOP: return Act.STOP;                                   // a stop is always obeyed (fail safe)
            case ESTOP: return Act.HOLD_ESTOP;                            // and an E-stop always latches
            case START: return remote ? Act.START : Act.REFUSED_LOCAL;
            case RECIPE: return remote ? Act.SET_RECIPE : Act.REFUSED_LOCAL;
            case JOB_DONE: return !startOnDone ? Act.NONE : remote ? Act.START : Act.REFUSED_LOCAL;
            case FAULT: return holdOnFault ? Act.HOLD_FAULT : Act.NONE;
            default: return Act.NONE;
        }
    }

    public static String line(Sig s, int g, int arg) { return s.label + (s == Sig.RECIPE ? " " + (arg + 1) : "") + " G" + g; }

    static String shortName(String n) { String u = n.toUpperCase(Locale.ROOT); return u.length() > 22 ? u.substring(0, 22) : u; }

    static java.util.List<String> selftest() {
        java.util.List<String> bad = new java.util.ArrayList<>();
        if (!hears(3, 3) || hears(0, 3) || hears(2, 3)) bad.add("listen group matching");
        if (react(Sig.STOP, false, false, false) != Act.STOP) bad.add("STOP must be obeyed in LOCAL");
        if (react(Sig.ESTOP, false, false, false) != Act.HOLD_ESTOP) bad.add("E-STOP must latch in LOCAL");
        if (react(Sig.START, false, true, true) != Act.REFUSED_LOCAL) bad.add("START in LOCAL must be refused");
        if (react(Sig.START, true, false, false) != Act.START) bad.add("START in REMOTE");
        if (react(Sig.JOB_DONE, true, true, false) != Act.START || react(Sig.JOB_DONE, true, false, false) != Act.NONE) bad.add("JOB DONE chaining");
        if (react(Sig.FAULT, true, false, true) != Act.HOLD_FAULT || react(Sig.FAULT, true, false, false) != Act.NONE) bad.add("FAULT hold");
        if (react(Sig.RECIPE, true, false, false) != Act.SET_RECIPE) bad.add("RECIPE in REMOTE");
        if (!line(Sig.RECIPE, 2, 0).equals("RECIPE 1 G2")) bad.add("signal text " + line(Sig.RECIPE, 2, 0));
        return bad;
    }
}
