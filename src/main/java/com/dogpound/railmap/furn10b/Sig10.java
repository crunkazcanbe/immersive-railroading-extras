package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.block.BlockOfficePart;
import com.dogpound.railmap.block.BlockStationDevice;
import com.dogpound.railmap.block.BlockWideDesk;
import com.dogpound.railmap.furn10a.SigBus;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.wire.IWiredMachine;
import com.dogpound.railmap.wire.WireNet;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * The batch 10 factory signal bus (requested feature). A
 * machine's control wire is a multi-drop bus: every machine whose control terminal is landed on the SAME colour run
 * (wires, chases, radios, data links - WireNet.bus) hears what any of them raises:
 * <pre>
 *   START / STOP / ESTOP / RESET     line commands (a remote button panel, a line master, the order terminal)
 *   RECIPE &lt;n|name&gt;                 recipe / product select
 *   JOB_DONE &lt;what&gt;                 a machine finished a job - a downstream machine set to START ON JOB DONE starts
 *   FAULT &lt;text&gt;                    a machine tripped
 *   ORDER &lt;furniture id&gt; x&lt;qty&gt;     an order for the Furniture Final Assembly Line
 * </pre>
 * The six line signals (START, STOP, ESTOP, RECIPE, JOB DONE, FAULT) travel on batch 10 A's {@code furn10a.SigBus}
 * with a line GROUP (1-8), so the sawmill / finishing line (furn10a) and these shops (furn10b) start each other: every
 * batch 10 B machine is a {@code SigBus.Node} too. ORDER and RESET are batch 10 B's own ({@link Rx}). Any other wired
 * machine on the bus gets START / STOP / ESTOP as a press of its own "start" / "stop" / "m_estop" panel control when it
 * has one - the same thing a Control Button would do.
 */
public final class Sig10 {
    private Sig10() {}

    public enum S { START, STOP, ESTOP, RESET, RECIPE, JOB_DONE, FAULT, ORDER }

    /** a machine that understands bus signals */
    public interface Rx {
        /** a signal arrived from `fromName` at `from`; returns what it did (for the sender's log; null = ignored) */
        String onSignal(World w, BlockPos from, String fromName, S s, String arg);
    }

    private static int depth;

    /** the ends of a machine's 12 V control bus: every other machine on its control colour (desk side blocks too) */
    public static Set<BlockPos> peers(World w, BlockPos at) {
        Set<BlockPos> out = new LinkedHashSet<>();
        TileEntity me = w.getTileEntity(at);
        int col = me instanceof IWiredMachine m ? m.ctlWire() : -1;
        if (col < 0) return out;
        List<BlockPos> starts = new ArrayList<>();
        starts.add(at);
        IBlockState st = w.getBlockState(at);
        if (st.getBlock() instanceof BlockWideDesk) starts.addAll(Arrays.asList(BlockOfficePart.parts(at, st.getValue(BlockStationDevice.FACING))));
        for (BlockPos s : starts)
            for (BlockPos p : WireNet.bus(w, s))
                if (!p.equals(at) && w.getTileEntity(p) instanceof IWiredMachine m && m.ctlWire() == col) out.add(p);
        return out;
    }

    /** the batch 10 A line signal a batch 10 B signal travels as (null = ORDER / RESET: batch 10 B only) */
    public static SigBus.Sig shared(S s) {
        return switch (s) { case START -> SigBus.Sig.START; case STOP -> SigBus.Sig.STOP; case ESTOP -> SigBus.Sig.ESTOP; case RECIPE -> SigBus.Sig.RECIPE; case JOB_DONE -> SigBus.Sig.JOB_DONE; case FAULT -> SigBus.Sig.FAULT; default -> null; };
    }
    public static S of(SigBus.Sig s) {
        return switch (s) { case START -> S.START; case STOP -> S.STOP; case ESTOP -> S.ESTOP; case RECIPE -> S.RECIPE; case JOB_DONE -> S.JOB_DONE; case FAULT -> S.FAULT; };
    }

    /** raise a signal on `from`'s bus on line group `group` (1-8); returns how many machines took it */
    public static int raise(World w, BlockPos from, String name, S s, String arg, int group) {
        if (w == null || w.isRemote || depth > 3) return 0;              // a JOB DONE starting a machine that finishes at once is fine; a loop is not
        depth++;
        try {
            int n = 0;
            SigBus.Sig sh = shared(s);
            if (sh != null) {                                                   // every SigBus node on the wire (10 A and 10 B) on this group
                int a = 0;
                if (s == S.RECIPE) try { a = Integer.parseInt(arg.trim()); } catch (NumberFormatException ignored) {}
                n += SigBus.raise(w, from, name, sh, group, a);
            }
            for (BlockPos p : peers(w, from)) {
                TileEntity t = w.getTileEntity(p);
                if (t == null || t.isInvalid()) continue;
                if (sh != null && t instanceof SigBus.Node) continue;           // already told on SigBus
                if (t instanceof Rx r) { if (r.onSignal(w, from, name, s, arg == null ? "" : arg) != null) n++; }
                else if (t instanceof IWiredMachine m && generic(m, s)) n++;
            }
            return n;
        } finally { depth--; }
    }

    /** a machine that is not batch 10: press its own start / stop / E-stop like a Control Button would */
    static boolean generic(IWiredMachine m, S s) {
        Panel p = m.wiredPanel();
        if (p == null) return false;
        String[] ids = switch (s) { case START -> new String[]{"start", "cycle", "run"}; case STOP -> new String[]{"stop"}; case ESTOP -> new String[]{"m_estop", "estop"}; default -> null; };
        if (ids == null) return false;
        for (String id : ids)
            for (Panel.C c : p.cs)
                if (c.id.equals(id)) {
                    if (s == S.ESTOP && m.wiredState(id) == 1) return true;          // already latched
                    m.wiredPress(id, "12 V bus");
                    return true;
                }
        return false;
    }

    public static S parse(String s) { try { return S.valueOf(s.toUpperCase(Locale.ROOT).replace(' ', '_')); } catch (IllegalArgumentException e) { return null; } }

    /** "ORDER" argument: furniture id and quantity */
    public static String order(String id, int qty) { return id + " x" + qty; }
    public static String[] parseOrder(String a) {
        String[] p = a.trim().split(" x");
        if (p.length != 2 || p[0].isEmpty()) return null;
        try { int q = Integer.parseInt(p[1].trim()); return q > 0 && q <= 64 ? new String[]{p[0].trim(), String.valueOf(q)} : null; } catch (NumberFormatException e) { return null; }
    }

    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        String[] o = parseOrder(order("sofa_pink", 4));
        if (o == null || !o[0].equals("sofa_pink") || !o[1].equals("4")) bad.add("order round trip");
        if (parseOrder("sofa_pink x0") != null || parseOrder("x4") != null || parseOrder("junk") != null) bad.add("bad orders accepted");
        if (parse("job done") != S.JOB_DONE || parse("nonsense") != null) bad.add("signal names");
        return bad;
    }
}
