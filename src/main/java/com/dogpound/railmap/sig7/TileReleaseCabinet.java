package com.dogpound.railmap.sig7;

import cam72cam.immersiverailroading.library.SwitchState;
import cam72cam.mod.math.Vec3i;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Interlocking;
import com.dogpound.railmap.graph.TrainNode;
import com.dogpound.railmap.server.TrainTracker;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Route release timer cabinet (batch 7 #22): the approach locking, time release and sectional release of the real
 * interlocking's dispatcher routes (auto.Interlocking) whose entrance signal is within 128 blocks.
 * <ul>
 *   <li>CANCEL on a route whose entrance signal is cleared with a train in its approach zone (100 / 200 / 400 m) does
 *       NOT free the route: the signal is replaced to STOP at once (held by this cabinet) and the switches stay locked
 *       until the TIME RELEASE (30 / 60 / 120 / 180 s) runs out - then the route is cancelled for real. With nothing
 *       approaching it cancels at once.</li>
 *   <li>SECTIONAL RELEASE: with a train in the route, each switch is freed (Interlocking.release) as soon as the train has
 *       cleared it, instead of the whole route waiting for the train to leave.</li>
 *   <li>EMERGENCY RELEASE key: frees a timing route at once - counted on the sealed counter, MAJOR alarm.</li>
 * </ul>
 */
public class TileReleaseCabinet extends Sig7Tile {
    static final String[] PAGES = {"ROUTES", "SELECTED", "TIMERS", "EVENTS"};
    static final int[] DELAY = {30, 60, 120, 180};
    static final int[] APPROACH = {100, 200, 400};
    static final int RANGE = 128;

    /** entrance signal pos -> world tick the time release ends */
    private final Map<Long, Long> timers = new LinkedHashMap<>();
    /** route owner -> switches a train has been over / already released */
    private final Map<String, Set<Vec3i>> seen = new HashMap<>(), freed = new HashMap<>();
    private int err, released;
    private int pick;

    public TileReleaseCabinet() { super(0); }

    @Override public String wiredName() { return "Route release cabinet " + Sig7.xz(pos); }

    boolean inService() { return on() && ctl.get("k_en") == 1; }
    int delay() { return DELAY[Math.floorMod(ctl.get("s_delay"), DELAY.length)]; }
    int approach() { return APPROACH[Math.floorMod(ctl.get("s_appr"), APPROACH.length)]; }
    boolean sectional() { return Sig7Config.sectionalRelease && ctl.get("s_sect") == 1; }

    List<Interlocking.Route> mine() {
        List<Interlocking.Route> o = new ArrayList<>();
        for (Interlocking.Route r : Interlocking.routes(world)) if (r.start.distanceSq(pos) <= RANGE * RANGE) o.add(r);
        o.sort(Comparator.comparingLong(r -> r.start.toLong()));
        return o;
    }

    Interlocking.Route selected(List<Interlocking.Route> l) { return l.isEmpty() ? null : l.get(Math.floorMod(pick, l.size())); }

    /** approach locked: the route's entrance is cleared and a train is within the approach zone */
    boolean approachLocked(Interlocking.Route r) {
        if (r.entered) return false;
        double a = approach();
        for (TrainNode t : TrainTracker.latest(world)) {
            double dx = t.x - r.start.getX() - 0.5, dz = t.z - r.start.getZ() - 0.5;
            if (dx * dx + dz * dz <= a * a && Math.abs(t.y - r.start.getY()) < 8) return true;
        }
        return false;
    }

    @Override
    public void holds(Map<Long, String> hold, List<Object[]> zones) {
        if (!Sig7Config.holds) return;
        for (Long s : timers.keySet()) hold.put(s, "route cancelled - time release running");   // replaced to STOP at once
    }

    @Override
    public String gearState() {
        return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS (" + mains.what + ") - timers frozen, routes stay locked" : (inService() ? "in service" : "key OFF") + " · " + mine().size() + " routes · " + timers.size() + " timing";
    }

    @Override public int wiredLamp() { return !powered() ? 3 : !timers.isEmpty() || !on() ? 2 : 1; }

    @Override
    protected void serverTick() {
        if (age % 20 == 5) mainsTick(40);
        if (age % 10 != 0) return;
        long now = world.getTotalWorldTime();
        boolean pw = powered();
        List<Interlocking.Route> l = mine();
        // ---- time releases running out (a dead cabinet holds everything locked: fail safe)
        if (on()) {
            for (Iterator<Map.Entry<Long, Long>> it = timers.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Long, Long> e = it.next();
                if (now < e.getValue()) continue;
                it.remove();
                BlockPos s = BlockPos.fromLong(e.getKey());
                String r = Interlocking.cancelRoute(world, s);
                released++;
                event("TIME RELEASE ENDED " + Sig7.xz(s) + " ROUTE FREED");
                clearAlarm("s7rel:" + e.getKey());
                if (!r.startsWith("Route cancelled")) event("ROUTE ALREADY GONE " + Sig7.xz(s));
            }
            Set<Long> live = new HashSet<>();
            for (Interlocking.Route r : l) live.add(r.start.toLong());
            timers.keySet().removeIf(k -> { if (!live.contains(k)) { clearAlarm("s7rel:" + k); return true; } return false; });
        }
        // ---- sectional release behind trains
        if (inService() && sectional()) {
            for (Interlocking.Route r : l) {
                if (!r.entered) continue;
                Set<Vec3i> sn = seen.computeIfAbsent(r.owner, k -> new HashSet<>()), fr = freed.computeIfAbsent(r.owner, k -> new HashSet<>());
                for (Map.Entry<Vec3i, SwitchState> e : r.path.switches.entrySet()) {
                    Vec3i v = e.getKey();
                    if (fr.contains(v)) continue;
                    BlockPos b = new BlockPos(v.x, v.y, v.z);
                    if (Sig7.trainNear(world, b, 3.5)) sn.add(v);
                    else if (sn.contains(v)) {
                        Interlocking.release(world, v, r.owner);
                        fr.add(v);
                        event("SECTION FREED PTS " + Sig7.xz(b));
                    }
                }
            }
            Set<String> owners = new HashSet<>();
            for (Interlocking.Route r : l) owners.add(r.owner);
            seen.keySet().retainAll(owners);
            freed.keySet().retainAll(owners);
        }
        // ---- the panel
        Interlocking.Route s = selected(l);
        boolean al = s != null && approachLocked(s);
        Long exp = s == null ? null : timers.get(s.start.toLong());
        put("l_pwr", pw);
        put("l_mains", pw && on());
        put("l_set", pw && s != null);
        put("l_al", pw && al);
        put("l_tmr", pw && !timers.isEmpty());
        put("l_sect", pw && inService() && sectional());
        put("l_err", pw && err > 0);
        put("g_tmr", exp == null ? 0 : (int) Math.max(0, Math.min(100, (exp - now) * 100 / (delay() * 20L))));
        text("ctr", String.format(Locale.ROOT, "%04d", err));
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                o[0] = "ROUTES " + l.size() + (inService() ? " IN SERVICE" : " KEY OFF");
                for (int i = 0; i < 5; i++) {
                    if (i >= l.size()) { o[i + 1] = i == 0 ? "NO ROUTES SET NEARBY" : ""; continue; }
                    Interlocking.Route r = l.get(i);
                    Long t = timers.get(r.start.toLong());
                    o[i + 1] = (r == s ? ">" : " ") + Sig7.xz(r.start) + ">" + Sig7.xz(r.end) + " " + (t != null ? "TR " + Math.max(0, (t - now) / 20) + "S" : r.entered ? "TRAIN IN" : approachLocked(r) ? "APPR LOCK" : "SET");
                }
                screen(o);
            }
            case 1 -> screen(s == null ? "NO ROUTE SELECTED" : "ROUTE " + Sig7.xz(s.start) + ">" + Sig7.xz(s.end),
                    s == null ? "" : Math.round(s.path.length) + " M  " + s.path.switches.size() + " PTS LOCKED",
                    s == null ? "" : "ENTRANCE " + entrance(s),
                    s == null ? "" : al ? "APPROACH LOCKED " + approach() + " M" : s.entered ? "TRAIN IN ROUTE" : "NO TRAIN APPROACHING",
                    s == null ? "" : exp != null ? "TIME RELEASE " + Math.max(0, (exp - now) / 20) + " S" : "CANCEL DELAY " + delay() + " S",
                    s == null ? "" : "SECTIONAL " + (sectional() ? "ON" : "OFF") + "  FREED " + freed.getOrDefault(s.owner, Collections.emptySet()).size());
            case 2 -> {
                String[] o = new String[6];
                o[0] = "TIMERS " + timers.size() + "  RELEASED " + released;
                int i = 1;
                for (Map.Entry<Long, Long> e : timers.entrySet()) { if (i > 4) break; o[i++] = Sig7.xz(e.getKey()) + " " + Math.max(0, (e.getValue() - now) / 20) + " S LEFT"; }
                o[5] = "EMERGENCY RELEASES " + err;
                screen(o);
            }
            default -> screen(logLines("EVENTS", 6));
        }
    }

    private String entrance(Interlocking.Route r) {
        TileSignalMast m = Sig7.mast(world, r.start.toLong());
        return m == null ? "NOT LOADED" : m.shownAspect().label.toUpperCase(Locale.ROOT);
    }

    /** CANCEL: the approach-locked route goes on the timer, else it is cancelled at once */
    String cancel(Interlocking.Route r, String who) {
        long k = r.start.toLong();
        if (timers.containsKey(k)) return "§7Time release already running on that route";
        if (r.entered) return "§7A train is in that route - it releases behind the train" + (sectional() ? " (sectional release ON)" : "");
        if (!approachLocked(r)) {
            Interlocking.cancelRoute(world, r.start);
            event("ROUTE CANCELLED " + Sig7.xz(r.start) + " NO APPROACH");
            return "§aRoute cancelled - no train approaching, released at once";
        }
        timers.put(k, world.getTotalWorldTime() + delay() * 20L);
        markDirty();
        event("APPROACH LOCKED - TIME RELEASE " + delay() + " S " + Sig7.xz(r.start));
        alarm("s7rel:" + k, AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MINOR, "Route from " + Sig7.xz(r.start) + " cancelled with a train approaching - signal replaced, time release " + delay() + " s (" + who + ")");
        return "§6Signal replaced to STOP - train approaching: route stays locked for " + delay() + " s";
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.equals("k_err")) {
            if (!on()) return "§cCabinet dead - no supply";
            Interlocking.Route r = selected(mine());
            if (r == null || !timers.containsKey(r.start.toLong())) return "§7The emergency release only works on a route that is timing out";
            timers.remove(r.start.toLong());
            Interlocking.cancelRoute(world, r.start);
            err++;
            markDirty();
            clearAlarm("s7rel:" + r.start.toLong());
            event("EMERGENCY RELEASE " + Sig7.xz(r.start) + " COUNT " + err);
            AlarmManager.get(world).raise(world, "s7err:" + pos.toLong(), AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MAJOR,
                    "EMERGENCY ROUTE RELEASE used at " + wiredName() + " by " + who(p) + " (count " + err + ") - check the approach is clear", pos, true);
            return "§cEmergency release: route freed at once. Counter now " + err;
        }
        if (id.startsWith("s_") || id.startsWith("k_") || id.startsWith("m_")) return null;
        if (!powered()) return "§cCabinet dark - no 12 V";
        List<Interlocking.Route> l = mine();
        switch (id) {
            case "prev", "next" -> {
                if (l.isEmpty()) return "§7No routes set within " + RANGE + " blocks";
                pick = Math.floorMod(pick + (id.equals("next") ? 1 : -1), l.size());
                Interlocking.Route r = l.get(pick);
                return "§7Route " + Sig7.xz(r.start) + " > " + Sig7.xz(r.end);
            }
            case "cancel" -> {
                if (!inService()) return "§7Turn the IN SERVICE key first (and the cabinet needs its mains supply)";
                Interlocking.Route r = selected(l);
                return r == null ? "§7No route selected" : cancel(r, who(p));
            }
            case "ack" -> { AlarmManager.get(world).clear("s7err:" + pos.toLong()); return "§7Emergency release alarm acknowledged"; }
            default -> { return null; }
        }
    }

    @Override
    protected void save7(NBTTagCompound t) {
        NBTTagCompound m = new NBTTagCompound();                          // world ticks are saved with the world: absolute ends
        for (Map.Entry<Long, Long> e : timers.entrySet()) m.setLong(String.valueOf(e.getKey()), e.getValue());
        t.setTag("timers", m);
        t.setInteger("err", err);
        t.setInteger("released", released);
        t.setInteger("pick", pick);
    }

    @Override
    protected void load7(NBTTagCompound t) {
        timers.clear();
        NBTTagCompound m = t.getCompoundTag("timers");
        for (String k : m.getKeySet()) try { timers.put(Long.parseLong(k), m.getLong(k)); } catch (NumberFormatException ignored) { }
        err = t.getInteger("err");
        released = t.getInteger("released");
        pick = t.getInteger("pick");
    }
}
