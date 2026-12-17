package com.dogpound.railmap.pax;

import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.incident.IncidentLog;
import com.dogpound.railmap.incident.TileMaintTerminal;
import com.dogpound.railmap.wire.IWiredGear;
import com.dogpound.railmap.wire.Terminal;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * R4 maintenance crews. Every open work order (IncidentLog: raised by hand on the Remote Maintenance Terminal, and now
 * also automatically by a part failure, by the Condition Monitor's predictive warnings and by grid wear) gets a
 * two-person crew from the nearest powered Remote Maintenance Terminal within {@link #REACH} blocks (its depot; at most
 * {@link #PER_DEPOT} jobs at once). The van drives out (distance at 8 m/s), the fitter walks the last metres to the
 * equipment (a visible uniformed crew member with a toolbag), works {@link #WORK_S} s and fixes it the way a player
 * would: a failed part is taken out, a new one fitted and the supply breaker reset; a predicted wear job is a service
 * (new bearings / belt, greased); a grid job is the screwdriver's work (burnt gear repaired, fan motor replaced, an
 * OPEN breaker overhauled - a closed one waits for switching). Jobs are memory only: after a restart the open orders
 * are simply crewed again.
 */
public final class MaintCrews {
    private MaintCrews() {}

    public static final int REACH = 512, PER_DEPOT = 2, WORK_S = 40;
    private static final String[] NAMES = {"Okafor", "Lindqvist", "Ramirez", "Tanaka", "Brennan", "Kowalski", "Haddad", "Moreau"};

    static final class Job {
        long depot, start, arriveAt, workUntil;
        int stage;                       // 0 travelling, 1 walking, 2 working
        String who;
        EntityCrew e;
    }

    private static final Map<Integer, Map<Integer, Job>> JOBS = new HashMap<>();

    /** once a second from IncidentTicker */
    public static void tick(World w, long now) {
        IncidentLog log = IncidentLog.get(w);
        Map<Integer, Job> jobs = JOBS.computeIfAbsent(w.provider.getDimension(), k -> new HashMap<>());
        for (Iterator<Map.Entry<Integer, Job>> it = jobs.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, Job> en = it.next();
            IncidentLog.WorkOrder o = order(log, en.getKey());
            if (o == null || o.done != 0) { gone(en.getValue()); it.remove(); continue; }
            if (step(w, log, o, en.getValue(), now)) { gone(en.getValue()); it.remove(); }
        }
        for (IncidentLog.WorkOrder o : log.orders) {
            if (o.done != 0 || jobs.containsKey(o.id)) continue;
            BlockPos at = BlockPos.fromLong(o.pos);
            if (!w.isBlockLoaded(at)) continue;
            BlockPos depot = depot(w, at, jobs);
            if (depot == null) continue;
            Job j = new Job();
            j.depot = depot.toLong(); j.start = now;
            j.who = NAMES[(o.id * 7 + (int) (now / 20)) % NAMES.length];
            j.arriveAt = now + Math.max(200, (long) (Math.sqrt(depot.distanceSq(at)) / 8 * 20));
            jobs.put(o.id, j);
            Recorder.event(w, String.format(Locale.ROOT, "CREW %s dispatched to W/O %d (%s - %s), ETA %d s", j.who, o.id, o.gear, o.fault, (j.arriveAt - now) / 20));
        }
    }

    /** a live crew's line for the terminal / tt list ("" = none) */
    public static String status(World w, int order) {
        Job j = JOBS.getOrDefault(w.provider.getDimension(), new HashMap<>()).get(order);
        if (j == null) return "";
        long now = w.getTotalWorldTime();
        return j.who + (j.stage == 0 ? " EN ROUTE " + Math.max(0, (j.arriveAt - now) / 20) + "S" : j.stage == 1 ? " ON SITE" : " WORKING " + Math.max(0, (j.workUntil - now) / 20) + "S");
    }

    private static IncidentLog.WorkOrder order(IncidentLog log, int id) {
        for (IncidentLog.WorkOrder o : log.orders) if (o.id == id) return o;
        return null;
    }

    private static BlockPos depot(World w, BlockPos at, Map<Integer, Job> jobs) {
        BlockPos best = null;
        double bd = (double) REACH * REACH;
        for (TileEntity te : w.loadedTileEntityList) {
            if (!(te instanceof TileMaintTerminal t) || te.isInvalid() || !t.term().powered()) continue;
            double d = te.getPos().distanceSq(at);
            if (d >= bd) continue;
            int busy = 0;
            for (Job j : jobs.values()) if (j.depot == te.getPos().toLong()) busy++;
            if (busy >= PER_DEPOT) continue;
            bd = d; best = te.getPos();
        }
        return best;
    }

    /** true = finished (or abandoned) */
    private static boolean step(World w, IncidentLog log, IncidentLog.WorkOrder o, Job j, long now) {
        BlockPos at = BlockPos.fromLong(o.pos);
        if (!w.isBlockLoaded(at)) return false;
        if (j.stage == 0) {
            if (now < j.arriveAt) return false;
            j.stage = 1;
            Recorder.event(w, "CREW " + j.who + " on site at W/O " + o.id + " " + o.gear);
        }
        EntityCrew e = crew(w, j, at);
        double dx = at.getX() + 0.5 - e.posX, dz = at.getZ() + 0.5 - e.posZ, d = Math.sqrt(dx * dx + dz * dz);
        if (j.stage == 1) {
            if (d > 2.2 && now - j.arriveAt < 400) { e.walkTo(at.getX() + 0.5 - dx / d * 1.8, at.getY(), at.getZ() + 0.5 - dz / d * 1.8, PaxGraph.yaw(dx, dz)); e.setNote("Walking to " + o.gear); return false; }
            j.stage = 2; j.workUntil = now + WORK_S * 20L;
        }
        e.stand(e.posX, e.posY, e.posZ, PaxGraph.yaw(dx, dz), false);
        e.setAction(3);
        e.setNote("W/O " + o.id + ": " + o.fault);
        if (now < j.workUntil) return false;
        String done = fix(w, at, j.who);
        if (done == null) { e.setNote("Waiting: switch it out (open + isolate) first"); j.workUntil = now + 200; return false; }
        o.done = now; o.closedWhy = "repaired by crew " + j.who + ": " + done;
        log.changed();
        Recorder.event(w, "W/O " + o.id + " CLOSED by crew " + j.who + " - " + done);
        return true;
    }

    /** do the repair; the line for the record, null = can't yet (closed breaker) */
    static String fix(World w, BlockPos at, String who) {
        TileEntity te = w.getTileEntity(at);
        if (te instanceof TileGrid g) {
            if (g.isBurnt()) return g.repair().replaceAll("§.", "");
            GridData d = GridData.get(w);
            GridData.Node n = d.node(at);
            if (n == null) return "inspected - nothing found";
            if (n.fanFail) { n.fanFail = false; n.fanHours = 0; d.markDirty(); return "cooling fan motor replaced"; }
            if (g.kind() == GridKind.BREAKER && n.wear > 0.5) {
                if (n.breaker == 0) return null;
                n.wear = 0; com.dogpound.railmap.grid.Insulation.renew(n); d.markDirty();
                com.dogpound.railmap.alarm.AlarmManager.get(w).clear("wear:" + at.toLong());
                return "breaker overhauled - new contacts";
            }
            if (g.kind() == GridKind.ARRESTER && n.surges > 0) { n.surges = 0; d.markDirty(); return "surge arrester replaced"; }
            return "inspected - in order";
        }
        Terminal t = term(w, at, te);
        if (t != null) {
            String r;
            if (t.fail != null) {
                String part = t.fail.part, label = t.fail.label;
                t.failOut = true;
                t.fitPart(part, w, at, "crew " + who);
                t.resetTrip("crew " + who);
                r = "new " + label + " fitted, supply breaker reset";
            } else {
                t.wear = 0; t.lube = 100;
                r = "serviced: new bearings + belt, greased (wear and vibration back to new)";
            }
            com.dogpound.railmap.infra.Faults.repaired(w, at);
            if (te instanceof IWiredGear g) g.gearChanged(); else if (te != null) te.markDirty();
            w.notifyBlockUpdate(at, w.getBlockState(at), w.getBlockState(at), 3);
            return r;
        }
        return te == null ? "equipment gone" : "inspected - in order";
    }

    /** a predictive order is done once the machine is back near new (serviced by hand or by a crew) */
    public static boolean serviced(World w, TileEntity te) {
        Terminal t = te == null ? null : term(w, te.getPos(), te);
        if (t != null) return t.fail == null && t.wear < Terminal.WEAR_LIFE / 10;
        if (te instanceof TileGrid g) { GridData.Node n = GridData.get(w).node(te.getPos()); return !g.isBurnt() && (n == null || n.wear < 0.5 && !n.fanFail && !(g.kind() == GridKind.ARRESTER && n.surges >= com.dogpound.railmap.grid.Lightning.ARRESTER_DUTY)); }
        return false;
    }

    /** the machine's own terminal: a factory plant / full-size machine (condition monitor's view) or any wired gear */
    static Terminal term(World w, BlockPos at, TileEntity te) {
        com.dogpound.railmap.fac11.Plant p = com.dogpound.railmap.fac11.Plant.at(w, at);
        if (p != null && p.term != null) return p.term;
        return te instanceof IWiredGear g ? g.term() : null;
    }

    private static EntityCrew crew(World w, Job j, BlockPos at) {
        if (j.e != null && !j.e.isDead) { j.e.keep(); return j.e; }
        BlockPos dep = BlockPos.fromLong(j.depot);
        double dx = dep.getX() - at.getX(), dz = dep.getZ() - at.getZ(), d = Math.max(1, Math.sqrt(dx * dx + dz * dz));
        double sx = at.getX() + 0.5 + dx / d * Math.min(d, 7), sz = at.getZ() + 0.5 + dz / d * Math.min(d, 7);   // the van parks ~7 m off, depot side
        EntityCrew e = new EntityCrew(w);
        e.staff = "maint:" + j.who;
        e.setVariant(EntityPax.makeVariant(Math.abs(j.who.hashCode()) % 6, EntityPax.ACC_BRIEFCASE, false, false, false, 5));
        e.setDestName("Maintenance fitter " + j.who);
        e.setPosition(sx, at.getY() + 1, sz);
        e.setPosition(sx, e.ground(sx, at.getY() + 1.5, sz), sz);
        e.keep();
        w.spawnEntity(e);
        j.e = e;
        return e;
    }

    /** /irextras maint [list] | maint wear x y z pct (op, test: age a machine's bearings to pct % of their life) */
    public static boolean command(World w, net.minecraft.command.ICommandSender s, String[] a) {
        if (a.length < 1 || !a[0].equalsIgnoreCase("maint")) return false;
        if (a.length > 5 && a[1].equalsIgnoreCase("wear")) {
            if (!s.canUseCommand(2, "irextras")) { say(s, "Needs op."); return true; }
            BlockPos p = new BlockPos(Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
            Terminal t = term(w, p, w.getTileEntity(p));
            if (t == null) {                                                       // nearest full-size machine / plant within 16
                java.util.List<com.dogpound.railmap.fac11.Plant> l = com.dogpound.railmap.fac11.Plant.scan(w, p, 16);
                if (!l.isEmpty() && l.get(0).term != null) { t = l.get(0).term; say(s, "Machine: " + l.get(0).name() + " at " + l.get(0).pos); }
            }
            if (t == null) { say(s, "No machine terminal there"); return true; }
            t.wear = Terminal.WEAR_LIFE * Integer.parseInt(a[5]) / 100;
            say(s, "Wear set to " + a[5] + " % of bearing life");
            return true;
        }
        if (a.length > 1 && a[1].equalsIgnoreCase("trips")) {                     // tripped breakers within 256 (after a storm); "trips close" recloses them (op)
            boolean close = a.length > 2 && a[2].equalsIgnoreCase("close") && s.canUseCommand(2, "irextras");
            BlockPos me = s.getPosition();
            int k = 0;
            for (Map.Entry<Long, GridData.Node> e : GridData.get(w).nodes().entrySet()) {
                if (e.getValue().kind != GridKind.BREAKER || e.getValue().breaker != 2) continue;
                BlockPos p = BlockPos.fromLong(e.getKey());
                if (p.distanceSq(me) > 256 * 256) continue;
                String r = close && w.getTileEntity(p) instanceof TileGrid g ? " -> " + g.remote("reset", "maint").replaceAll("§.", "") + " / " + g.remote("close", "maint").replaceAll("§.", "") : "";
                say(s, "TRIPPED breaker " + p.getX() + " " + p.getY() + " " + p.getZ() + r);
                k++;
            }
            if (k == 0) say(s, "No tripped breakers within 256");
            return true;
        }
        int n = 0;
        for (IncidentLog.WorkOrder o : IncidentLog.get(w).orders) {
            if (n++ >= 12) break;
            BlockPos p = BlockPos.fromLong(o.pos);
            String c = status(w, o.id);
            say(s, (o.done == 0 ? "§eOPEN " : "§7DONE ") + o.id + " " + o.gear + " @" + p.getX() + "," + p.getZ() + ": " + o.fault + " §7(" + o.by + ")"
                    + (o.done == 0 ? (c.isEmpty() ? " - no crew (needs a powered Remote Maintenance Terminal within " + REACH + ")" : " - crew " + c) : " - " + o.closedWhy));
        }
        if (n == 0) say(s, "No work orders");
        return true;
    }

    private static void say(net.minecraft.command.ICommandSender s, String m) { s.sendMessage(new net.minecraft.util.text.TextComponentString(m)); }

    private static void gone(Job j) { if (j.e != null) j.e.setDead(); }
}
