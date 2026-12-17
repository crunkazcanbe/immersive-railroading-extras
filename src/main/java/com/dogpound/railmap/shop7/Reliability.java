package com.dogpound.railmap.shop7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.depot.Condition;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.FleetData;
import com.dogpound.railmap.depot.Jobs;
import com.dogpound.railmap.server.WearData;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.*;

/**
 * Fleet reliability figures (#80), all from the depot's real records:
 * <ul>
 *   <li>MDBF - mean distance between (service-affecting) failures: the km the fleet ran in the period over the
 *       failures in service Fleet recorded (Fleet calls failure());</li>
 *   <li>MDBD - mean distance between defects: km over the corrective REPAIR job cards raised in the period;</li>
 *   <li>failure rate per 1000 km, availability (in SERVICE and not failed now), turnaround (job card raised -> done,
 *       game hours) and MTTR (work started -> done) per job kind;</li>
 *   <li>component life: the km each removed component ran (FleetData.replace calls removed()), and the life the fitted
 *       ones have run so far;</li>
 *   <li>bad actors: the vehicles with the most failures + defects.</li>
 * </ul>
 * FleetData keeps only its last 80 job cards, so finished ones are archived here; km per fleet per game day is
 * sampled every 10 s.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Reliability {
    private Reliability() {}

    public static final int[] PERIOD_DAYS = {1, 7, 30, 0};
    public static final String[] PERIOD = {"1D", "7D", "30D", "ALL"};

    public static String shortDef(String def) {
        if (def == null || def.isEmpty()) return "?";
        String s = def;
        int i = s.lastIndexOf('/');
        if (i >= 0) s = s.substring(i + 1);
        if (s.endsWith(".json")) s = s.substring(0, s.length() - 5);
        return s;
    }

    // ---- hooks ---------------------------------------------------------------------------------------------------------
    /** depot/Fleet: a vehicle failed in service */
    public static void failure(World w, UUID unit, FleetData.Unit u, String why) {
        try {
            Shop7Data d = Shop7Data.get(w);
            Shop7Data.Fail f = new Shop7Data.Fail();
            f.tick = w.getTotalWorldTime(); f.unit = unit; f.name = u.name; f.def = u.def; f.why = why == null ? "" : why;
            d.fails.addFirst(f);
            while (d.fails.size() > 1500) d.fails.removeLast();
            d.markDirty();
        } catch (RuntimeException ignored) { }
    }

    /** depot/FleetData.replace: a component came off after running lifeKm */
    public static void removed(World w, FleetData.Unit u, FleetData.Kind k, FleetData.Comp old) {
        try {
            Shop7Data d = Shop7Data.get(w);
            Shop7Data.Removal r = new Shop7Data.Removal();
            r.tick = w.getTotalWorldTime(); r.kind = k.ordinal(); r.serial = old.serial == null ? "" : old.serial; r.def = u.def; r.lifeKm = old.life(u.km); r.repairs = old.repairs;
            d.removals.addFirst(r);
            while (d.removals.size() > 1500) d.removals.removeLast();
            d.markDirty();
        } catch (RuntimeException ignored) { }
    }

    @SubscribeEvent
    public static void tick(TickEvent.WorldTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.side.isClient() || e.world.provider.getDimension() != 0) return;
        if (e.world.getTotalWorldTime() % 200 != 77) return;
        try { sample(e.world); } catch (LinkageError | RuntimeException ex) { RailMap.LOG.warn("[IR Extras] reliability sample failed: {}", ex.toString()); }
    }

    /** km per fleet per day, and the job archive */
    static void sample(World w) {
        FleetData f = FleetData.get(w);
        Shop7Data d = Shop7Data.get(w);
        int day = DepotClock.day(w);
        for (Map.Entry<UUID, FleetData.Unit> e : f.units().entrySet()) {
            FleetData.Unit u = e.getValue();
            Double was = d.lastKm.put(e.getKey(), u.km);
            if (was != null && u.km > was && u.km - was < 500) d.addKm(u.def, day, u.km - was);
        }
        for (FleetData.Job j : f.jobs) {
            if (j.state != 3 || d.jobIds.contains(j.id)) continue;
            Shop7Data.JobRec r = new Shop7Data.JobRec();
            r.id = j.id; r.kind = j.kind; r.part = j.part; r.created = j.created; r.started = j.started; r.done = j.done; r.unit = j.unit == null ? new UUID(0, 0) : j.unit;
            r.name = j.unitName; FleetData.Unit u = j.unit == null ? null : f.peek(j.unit); r.def = u == null ? "" : u.def;
            d.jobs.addFirst(r); d.jobIds.add(r.id);
            while (d.jobs.size() > 3000) d.jobIds.remove(d.jobs.removeLast().id);
            d.markDirty();
        }
    }

    // ---- the figures -------------------------------------------------------------------------------------------------------
    public static final class Stats {
        public String fleet = "ALL", period = "ALL";
        public int units, inService, failedNow, failures, defects, openJobs, jobsDone;
        public double km, mdbf = -1, mdbd = -1, ratePer1000 = 0, availability = 0, tatHours = -1, mttrHours = -1;
        public final double[] tatByKind = new double[Jobs.KINDS.length];
        public final int[] nByKind = new int[Jobs.KINDS.length];
        public final int[] defectsByPart = new int[WearData.Part.values().length];
        public final int[] removedByKind = new int[FleetData.Kind.values().length];
        public final double[] lifeByKind = new double[FleetData.Kind.values().length], minLife = new double[FleetData.Kind.values().length], maxLife = new double[FleetData.Kind.values().length];
        public final double[] fittedLife = new double[FleetData.Kind.values().length];
        public final int[] failedPart = new int[WearData.Part.values().length];
        public final List<String[]> badActors = new ArrayList<>();      // name, failures, defects
        public final List<String> recent = new ArrayList<>();
        public final List<String> fleets = new ArrayList<>();
    }

    /** periodIdx into PERIOD_DAYS, fleet = a short fleet name or null for all */
    public static Stats compute(World w, int periodIdx, String fleet) {
        Stats s = new Stats();
        FleetData f = FleetData.get(w);
        Shop7Data d = Shop7Data.get(w);
        WearData wd = WearData.get(w);
        int days = PERIOD_DAYS[Math.floorMod(periodIdx, PERIOD_DAYS.length)];
        s.period = PERIOD[Math.floorMod(periodIdx, PERIOD.length)];
        s.fleet = fleet == null ? "ALL" : fleet;
        long now = w.getTotalWorldTime(), from = days == 0 ? Long.MIN_VALUE : now - days * 24000L;
        int today = DepotClock.day(w);
        Set<String> fl = new TreeSet<>();
        for (FleetData.Unit u : f.units().values()) if (u.def != null && !u.def.isEmpty()) fl.add(shortDef(u.def));
        s.fleets.addAll(fl);
        // units, availability, fitted component life, km (ALL = odometers)
        long since = days == 0 ? 0 : 1;
        for (Map.Entry<UUID, FleetData.Unit> e : f.units().entrySet()) {
            FleetData.Unit u = e.getValue();
            if (fleet != null && !shortDef(u.def).equals(fleet)) continue;
            s.units++;
            if (u.role == FleetData.SERVICE && !u.failed) s.inService++;
            if (u.failed) s.failedNow++;
            if (since == 0) s.km += u.km;
            WearData.Record r = wd.peek(e.getKey());
            for (FleetData.Kind k : FleetData.Kind.values()) {
                FleetData.Comp c = u.comps[k.ordinal()];
                if (c != null) s.fittedLife[k.ordinal()] += c.life(u.km);
            }
            if (r != null) for (int p = 0; p < r.wear.length && p < s.failedPart.length; p++) if (r.wear[p] >= 100) s.failedPart[p]++;
        }
        if (s.units > 0) for (int k = 0; k < s.fittedLife.length; k++) s.fittedLife[k] /= s.units;
        if (since != 0)
            for (Map.Entry<String, TreeMap<Integer, Double>> e : d.fleetKm.entrySet()) {
                if (fleet != null && !shortDef(e.getKey()).equals(fleet)) continue;
                for (Map.Entry<Integer, Double> k : e.getValue().entrySet()) if (k.getKey() > today - days) s.km += k.getValue();
            }
        // failures in service
        Map<String, int[]> actors = new HashMap<>();
        for (Shop7Data.Fail x : d.fails) {
            if (x.tick < from || (fleet != null && !shortDef(x.def).equals(fleet))) continue;
            s.failures++;
            actors.computeIfAbsent(x.name, k -> new int[2])[0]++;
            if (s.recent.size() < 12) s.recent.add("D" + (today - (int) ((now - x.tick) / 24000)) + " " + x.name + ": " + x.why);
        }
        // defects (corrective cards raised), turnaround, MTTR - archived + still open in FleetData
        double tat = 0, mttr = 0; int nm = 0;
        Set<Integer> seen = new HashSet<>();
        for (Shop7Data.JobRec j : d.jobs) {
            seen.add(j.id);
            if (fleet != null && !shortDef(j.def).equals(fleet)) continue;
            if (j.kind == Jobs.REPAIR && j.created >= from) { s.defects++; if (j.part >= 0 && j.part < s.defectsByPart.length) s.defectsByPart[j.part]++; actors.computeIfAbsent(j.name, k -> new int[2])[1]++; }
            if (j.done >= from && j.done > j.created) {
                double h = DepotClock.hours(j.created, j.done);
                tat += h; s.jobsDone++;
                if (j.kind >= 0 && j.kind < s.tatByKind.length) { s.tatByKind[j.kind] += h; s.nByKind[j.kind]++; }
                if (j.started > 0 && j.done > j.started) { mttr += DepotClock.hours(j.started, j.done); nm++; }
            }
        }
        for (FleetData.Job j : f.jobs) {
            if (seen.contains(j.id)) continue;
            FleetData.Unit u = j.unit == null ? null : f.peek(j.unit);
            if (fleet != null && (u == null || !shortDef(u.def).equals(fleet))) continue;
            if (j.state < 3) s.openJobs++;
            if (j.kind == Jobs.REPAIR && j.created >= from && j.state != 4) { s.defects++; if (j.part >= 0 && j.part < s.defectsByPart.length) s.defectsByPart[j.part]++; actors.computeIfAbsent(j.unitName, k -> new int[2])[1]++; }
        }
        if (s.jobsDone > 0) s.tatHours = tat / s.jobsDone;
        if (nm > 0) s.mttrHours = mttr / nm;
        for (int k = 0; k < s.tatByKind.length; k++) if (s.nByKind[k] > 0) s.tatByKind[k] /= s.nByKind[k];
        // component life at removal
        Arrays.fill(s.minLife, Double.MAX_VALUE);
        for (Shop7Data.Removal r : d.removals) {
            if (r.tick < from || (fleet != null && !shortDef(r.def).equals(fleet)) || r.kind < 0 || r.kind >= s.removedByKind.length) continue;
            s.removedByKind[r.kind]++;
            s.lifeByKind[r.kind] += r.lifeKm;
            s.minLife[r.kind] = Math.min(s.minLife[r.kind], r.lifeKm);
            s.maxLife[r.kind] = Math.max(s.maxLife[r.kind], r.lifeKm);
        }
        for (int k = 0; k < s.lifeByKind.length; k++) { if (s.removedByKind[k] > 0) s.lifeByKind[k] /= s.removedByKind[k]; else s.minLife[k] = 0; }
        s.mdbf = s.failures > 0 ? s.km / s.failures : -1;
        s.mdbd = s.defects > 0 ? s.km / s.defects : -1;
        s.ratePer1000 = s.km > 0 ? (s.failures + s.defects) * 1000 / s.km : 0;
        s.availability = s.units > 0 ? s.inService * 100.0 / s.units : 0;
        actors.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue()[0] * 3 + b.getValue()[1], a.getValue()[0] * 3 + a.getValue()[1])).limit(8)
                .forEach(e -> s.badActors.add(new String[]{e.getKey(), String.valueOf(e.getValue()[0]), String.valueOf(e.getValue()[1])}));
        return s;
    }

    /** the part-index labels of Condition */
    static String part(int p) { return p == Condition.W ? "WHEELS" : p == Condition.B ? "BRAKES" : p == Condition.E ? "ENGINE" : p == Condition.BR ? "BEARINGS" : "ELECTRICS"; }
}
