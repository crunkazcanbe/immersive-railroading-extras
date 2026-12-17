package com.dogpound.railmap.net7;

import com.dogpound.railmap.cctv.TileCamera;
import com.dogpound.railmap.safety.SafetyTicker;
import com.dogpound.railmap.safety.TileRadioMast;
import com.dogpound.railmap.wire.TileRtu;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Batch 7 G (#81 #82 #83 #85 #90, railway networks) shared runtime. The network gear holds two kinds of real effect on
 * the railway's own field equipment, refreshed every second by the tile that causes it and gone 3 s after it stops
 * (so breaking a cabinet heals everything, and nothing is saved - a restart never leaves gear cut):
 * <ul>
 * <li>{@link #cut} - the device's network backhaul is down (wrong patch, dirty connector, switch port shut, wrong VLAN,
 * broadcast storm, SOC isolation): a Field RTU loses link A (fibre) and fails over to radio, a CCTV camera shows VIDEO
 * LOSS, a radio mast goes off air.</li>
 * <li>{@link #ctrlDown} - the device's controller is gone (both redundant controllers failed, or a compromised device
 * wiped): a Field RTU's CPU fails (covered gear STALE), a radio mast goes off air, a switch console goes dark.</li>
 * </ul>
 * Gear no batch 7 G equipment touches is never affected, so an old railway is unchanged until these are placed.
 */
public final class Net7 {
    private Net7() {}

    /** what a network device is: its service VLAN, the bandwidth it needs (Mbps) */
    public enum Dev {
        RTU(10, "SCADA", 0.2, "Field RTU"), CCTV(20, "VIDEO", 6.0, "CCTV camera"), RADIO(30, "GSM-R", 4.0, "Radio mast");
        public final int vlan; public final String svc, label; public final double mbps;
        Dev(int vlan, String svc, double mbps, String label) { this.vlan = vlan; this.svc = svc; this.mbps = mbps; this.label = label; }
        public static Dev of(TileEntity t) { return t instanceof TileRtu ? RTU : t instanceof TileCamera ? CCTV : t instanceof TileRadioMast ? RADIO : null; }
    }

    public static String vlanName(int v) { return switch (v) { case 10 -> "SCADA"; case 20 -> "VIDEO"; case 30 -> "GSM-R"; case 99 -> "MGMT"; case 1 -> "DEFAULT"; default -> "VL" + v; }; }

    private static final class Hold { String why; long until; Hold(String w, long u) { why = w; until = u; } }
    /** dim -> device pos -> source -> hold */
    private static final Map<Integer, Map<Long, Map<String, Hold>>> CUT = new ConcurrentHashMap<>(), CTRL = new ConcurrentHashMap<>();

    private static void hold(Map<Integer, Map<Long, Map<String, Hold>>> m, World w, BlockPos dev, String src, String why) {
        Map<Long, Map<String, Hold>> d = m.computeIfAbsent(w.provider.getDimension(), k -> new ConcurrentHashMap<>());
        if (why == null) { Map<String, Hold> s = d.get(dev.toLong()); if (s != null) s.remove(src); return; }
        d.computeIfAbsent(dev.toLong(), k -> new ConcurrentHashMap<>()).put(src, new Hold(why, w.getTotalWorldTime() + 60));
    }

    private static String read(Map<Integer, Map<Long, Map<String, Hold>>> m, World w, BlockPos p) {
        if (w == null || p == null) return null;
        Map<Long, Map<String, Hold>> d = m.get(w.provider.getDimension());
        if (d == null) return null;
        Map<String, Hold> s = d.get(p.toLong());
        if (s == null || s.isEmpty()) return null;
        long now = w.getTotalWorldTime();
        for (Hold h : s.values()) if (h.until >= now) return h.why;
        return null;
    }

    /** set (why != null) or clear this source's backhaul cut on a device; the source re-asserts it every second */
    public static void setCut(World w, BlockPos dev, String src, String why) { hold(CUT, w, dev, src, why); }
    public static void setCtrl(World w, BlockPos dev, String src, String why) { hold(CTRL, w, dev, src, why); }

    /** HOOK (TileRtu link A, TileCamera, TileRadioMast): why this device's network backhaul is down, or null */
    public static String cut(World w, BlockPos p) { return read(CUT, w, p); }
    /** HOOK (TileRtu CPU, TileRadioMast, TileNetSwitch): why this device's controller is lost, or null */
    public static String ctrlDown(World w, BlockPos p) { return read(CTRL, w, p); }

    /** network devices within r blocks, nearest first */
    public static List<TileEntity> devices(World w, BlockPos at, int r) {
        List<TileEntity> l = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
            if (!t.isInvalid() && Dev.of(t) != null && t.getPos().distanceSq(at) <= (double) r * r) l.add(t);
        l.sort(Comparator.comparingDouble(t -> t.getPos().distanceSq(at)));
        return l;
    }

    public static String where(long p) { BlockPos b = BlockPos.fromLong(p); return b.getX() + "," + b.getY() + "," + b.getZ(); }

    // ---- the GSM-R frequency plan (#83): ARFCN 955-974, downlink 921.2-925.0 MHz --------------------------------------
    public static final int ARFCN_LO = 955, ARFCN_HI = 974;
    public static double mhz(int arfcn) { return 921.2 + 0.2 * (arfcn - ARFCN_LO); }

    private static final Map<Integer, Map<Long, Integer>> PLAN = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> PLAN_AT = new ConcurrentHashMap<>();

    /**
     * a mast's channel: the one the analyzer's RETUNE set (saved), else the automatic plan - masts in position order,
     * each taking the lowest channel no mast within two cell radii already uses (so a fresh railway has no clashes)
     */
    public static int channel(World w, TileRadioMast m) {
        Integer o = Net7Data.get(w).freq.get(m.getPos().toLong());
        if (o != null) return o;
        int dim = w.provider.getDimension();
        long now = w.getTotalWorldTime();
        Map<Long, Integer> plan = PLAN.get(dim);
        if (plan == null || PLAN_AT.getOrDefault(dim, -100L) < now - 20) {
            plan = new HashMap<>();
            List<TileRadioMast> all = new ArrayList<>(SafetyTicker.radioMasts(w));
            all.sort(Comparator.comparingLong(t -> t.getPos().toLong()));
            Map<Long, Integer> fixed = Net7Data.get(w).freq;
            for (TileRadioMast a : all) {
                Integer f = fixed.get(a.getPos().toLong());
                if (f != null) { plan.put(a.getPos().toLong(), f); continue; }
                BitSet used = new BitSet();
                for (TileRadioMast b : all) {
                    if (b == a) continue;
                    Integer c = plan.containsKey(b.getPos().toLong()) ? plan.get(b.getPos().toLong()) : fixed.get(b.getPos().toLong());
                    if (c == null) continue;
                    double lim = 2.0 * Math.max(a.radius(), b.radius());
                    if (a.getPos().distanceSq(b.getPos()) <= lim * lim) used.set(c - ARFCN_LO);
                }
                int ch = used.nextClearBit(0);
                plan.put(a.getPos().toLong(), ARFCN_LO + (ch > ARFCN_HI - ARFCN_LO ? Math.floorMod(a.getPos().getX() + a.getPos().getZ(), 20) : ch));
            }
            PLAN.put(dim, plan);
            PLAN_AT.put(dim, now);
        }
        return plan.getOrDefault(m.getPos().toLong(), ARFCN_LO);
    }

    public static void replan(World w) { PLAN_AT.remove(w.provider.getDimension()); }

    /** minimum carrier-to-interference ratio (dB) GSM-R needs on a co-channel; under it the link fails */
    public static final double CI_MIN = 9;

    /**
     * HOOK (RadioNet best server): the co-channel C/I a receiver at x,y,z gets from mast m (dB) - its level over the
     * strongest other healthy mast on the same ARFCN. 99 = no co-channel signal.
     */
    public static double ci(World w, TileRadioMast m, double rssi, double x, double y, double z) {
        if (!Net7Config.coChannel) return 99;
        int ch = channel(w, m);
        double worst = -999;
        for (TileRadioMast o : SafetyTicker.radioMasts(w)) {
            if (o == m || !o.healthy() || channel(w, o) != ch) continue;
            double dx = x - o.getPos().getX(), dz = z - o.getPos().getZ(), lim = o.radius() * 2.0;
            if (dx * dx + dz * dz > lim * lim) continue;
            worst = Math.max(worst, com.dogpound.railmap.safety.RadioNet.rssi(w, o, x, y, z));
        }
        return worst < -900 ? 99 : rssi - worst;
    }

    /** a quiet receiver's noise floor in a bandwidth (dBm): kTB + noise figure, raised in a thunderstorm (static) */
    public static double noiseFloor(World w, double rbwHz, double nfDb) {
        return -174 + 10 * Math.log10(rbwHz) + nfDb + (w != null && w.isThundering() ? 8 : w != null && w.isRaining() ? 2 : 0);
    }
}
