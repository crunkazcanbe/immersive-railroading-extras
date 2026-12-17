package com.dogpound.railmap.room7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.RailwayData;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.*;

/**
 * Once a second (server): each driverless train's running lateness (actual run / dwell against the booked ones - the
 * booked runs carry the usual recovery allowance, so a punctual train claws lateness back), arrivals at each station
 * (connections), departures per line + stop + direction (headways), dwell cuts for recovering / late regulated trains,
 * the recovery plan's expiry, and the territory alarms (unstaffed with trains running, handover not acknowledged).
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Room7Ticker {
    private Room7Ticker() {}

    private static final Map<UUID, Boolean> WAS = new HashMap<>();
    /** train -> {station, tick} of its last departure */
    private static final Map<UUID, long[]> DEP = new HashMap<>();
    /** train -> station -> tick it last arrived there */
    private static final Map<UUID, Map<Long, Long>> ARR = new HashMap<>();
    private static final Map<UUID, Long> ARR_AT = new HashMap<>();

    static Long arrivedAt(UUID train, long station) { Map<Long, Long> m = ARR.get(train); return m == null ? null : m.get(station); }

    @SubscribeEvent
    public static void tick(TickEvent.WorldTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.world.isRemote || e.world.getTotalWorldTime() % 20 != 13) return;
        try { second(e.world, e.world.getTotalWorldTime()); }
        catch (RuntimeException | LinkageError ex) { RailMap.LOG.warn("[irextras] control room tick failed: {}", ex.toString()); }
    }

    static void second(World w, long now) {
        RailwayData data = RailwayData.get(w);
        Room7Data d = Room7Data.get(w);
        boolean dirty = false;
        for (RailwayData.AutoTrain a : data.trains().values()) {
            Autopilot.Run r = Autopilot.run(a.loco);
            if (r == null) continue;
            boolean dw = r.dwelling;
            Boolean was = WAS.put(a.loco, dw);
            if (was == null) continue;
            if (!was && dw) {                                                       // arrived
                ARR.computeIfAbsent(a.loco, k -> new HashMap<>()).put(r.dwellStation, now);
                ARR_AT.put(a.loco, now);
                long[] dep = DEP.get(a.loco);
                if (dep != null && dep[0] != r.dwellStation) {
                    double booked = Regulation.bookedRun(w, a, dep[0], r.dwellStation);
                    double actual = (now - dep[1]) / 20.0;
                    int nl = (int) Math.max(0, Math.min(7200, d.late.getOrDefault(a.loco, 0) + (actual - booked)));
                    d.late.put(a.loco, nl);
                    dirty = true;
                }
                int late = Regulation.late(w, a.loco);
                boolean recov = d.recovering.contains(a.loco) || d.regulated.containsKey(a.loco) && late >= 30;
                if (recov && late > 0) {
                    int margin = d.recovering.contains(a.loco) ? d.planMargin : d.marginPct;
                    int cut = (int) Math.min(late, Math.min(Math.max(0, a.dwellSeconds - Room7Config.minDwellS), a.dwellSeconds * margin * 3 / 100.0 + 1));
                    if (cut > 0 && Autopilot.adjustDwell(a.loco, now, -cut)) {
                        d.late.put(a.loco, Math.max(0, d.late.getOrDefault(a.loco, 0) - cut));
                        d.log(w, "RECOVERY: " + Regulation.label(a) + " dwell cut " + cut + " s (" + late + " s late)", false);
                    }
                }
            } else if (was && !dw) {                                                // departed
                long st = r.dwellStation;
                DEP.put(a.loco, new long[]{st, now});
                Regulation.LAST_DEP.put(a.line + "|" + st + "|" + a.direction, now);
                Long arr = ARR_AT.get(a.loco);
                if (arr != null) {
                    double over = (now - arr) / 20.0 - a.dwellSeconds;
                    if (over > 2) { d.late.put(a.loco, (int) Math.min(7200, d.late.getOrDefault(a.loco, 0) + over)); dirty = true; }
                }
            }
        }
        // forget trains that are gone
        Set<UUID> live = data.trains().keySet();
        if (d.late.keySet().retainAll(live) | d.held.keySet().retainAll(live) | d.regulated.keySet().retainAll(live) | d.shortTurn.keySet().retainAll(live)
                | d.cancelled.keySet().retainAll(live) | d.recovering.retainAll(live) | d.conn.removeIf(h -> !live.contains(h.train))) dirty = true;
        WAS.keySet().retainAll(live); DEP.keySet().retainAll(live); ARR.keySet().retainAll(live); ARR_AT.keySet().retainAll(live);
        // the recovery plan runs out
        if (d.planUntil > 0 && now >= d.planUntil && (!d.recovering.isEmpty() || !d.conn.isEmpty())) {
            d.recovering.clear(); d.conn.clear();
            d.log(w, "Recovery plan expired (kept " + d.planKept + ", missed " + d.planMissed + " connections)", true);
        }
        // territories
        Map<Integer, Integer> trainsIn = new HashMap<>();
        if (!d.territories.isEmpty()) for (RailwayData.AutoTrain a : data.trains().values()) {
            Locomotive l = Autopilot.find(w, a.loco);
            if (l == null) continue;
            Room7Data.Territory t = d.territoryAt(l.getPosition().x, l.getPosition().z);
            if (t != null) trainsIn.merge(t.id, 1, Integer::sum);
        }
        for (Room7Data.Territory t : d.territories) {
            BlockPos at = new BlockPos((t.x1 + t.x2) / 2, 64, (t.z1 + t.z2) / 2);
            int n = trainsIn.getOrDefault(t.id, 0);
            A7.set(w, "room7:terr:" + t.id + ":unstaffed", Room7Config.unstaffedAlarm && t.needStaff && t.dispatcher.isEmpty() && n > 0, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR,
                    "TERRITORY " + t.name + " UNSTAFFED - " + n + " driverless trains running, no dispatcher signed on", at);
            Room7Data.Report rp = d.pendingFor(t.id);
            A7.set(w, "room7:terr:" + t.id + ":handover", rp != null && now - rp.at > Room7Config.handoverAlarmMin * 1200L, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR,
                    "HANDOVER of " + t.name + " from " + rp(rp) + " NOT ACKNOWLEDGED after " + Room7Config.handoverAlarmMin + " min", at);
        }
        if (dirty) d.markDirty();
    }

    private static String rp(Room7Data.Report r) { return r == null ? "" : r.from; }

    /** trains in each territory id (0 = outside every territory), loaded locos only */
    static Map<Integer, List<RailwayData.AutoTrain>> byTerritory(World w) {
        Map<Integer, List<RailwayData.AutoTrain>> m = new HashMap<>();
        Room7Data d = Room7Data.get(w);
        for (RailwayData.AutoTrain a : RailwayData.get(w).trains().values()) {
            Locomotive l = Autopilot.find(w, a.loco);
            Room7Data.Territory t = l == null ? null : d.territoryAt(l.getPosition().x, l.getPosition().z);
            m.computeIfAbsent(t == null ? 0 : t.id, k -> new ArrayList<>()).add(a);
        }
        return m;
    }
}
