package com.dogpound.railmap.room7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.Disruptions;
import com.dogpound.railmap.auto.Dispatcher;
import com.dogpound.railmap.auto.RailwayData;
import com.dogpound.railmap.server.StationData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * What the regulator (#12), the recovery plan (#14) and the traffic priority policy (#18) do to real driverless
 * services. Autopilot asks {@link #departure} when a train's dwell is up; a non-null answer keeps it at the platform.
 * <ul>
 *   <li>CANCEL: the service ends at the next stop and stands there out of service (ticket holders are re-offered to
 *   other trains, riders are set down) until RELEASE reinstates it;</li>
 *   <li>HOLD: kept at its next stop until released;</li>
 *   <li>SHORT-TURN: at its next stop it turns back (shuttle: reverses; loop line: runs straight back to the first
 *   station) - once;</li>
 *   <li>REGULATE: kept at each stop until the even headway (desk HEADWAY knob) behind the train before has passed; a
 *   late regulated train has its dwells cut instead (RECOVERY MARGIN knob) - never below Room7Config.minDwellS;</li>
 *   <li>recovery plan: connection holds (the connecting train waits for its feeder, up to its limit) and dwell cuts;</li>
 *   <li>traffic priority (policy ON + desk OVERTAKING on): a train is held at its stop while a train of a higher
 *   priority closes on that same stop, so the higher one gets the path (capped by Room7Config.maxOvertakeHoldS).</li>
 * </ul>
 * EMERGENCY trains ignore regulation, connection and priority holds (never HOLD / CANCEL orders).
 */
public final class Regulation {
    private Regulation() {}

    public enum TClass {
        EMERGENCY("EMERG", 'E'), PASSENGER("PASS", 'P'), MAIL("MAIL", 'M'), PERISHABLES("PERISH", 'R'), FREIGHT("FREIGHT", 'F');
        public final String shortName;
        public final char letter;
        TClass(String s, char c) { shortName = s; letter = c; }
    }

    static final String[] MODES = {"OFF", "STRICT", "WEIGHTED", "TIME OF DAY"};

    /** train -> tick its current stop's hold started (overtake / regulate caps), and the station it was for */
    private static final Map<UUID, long[]> HOLD_START = new HashMap<>();
    /** line|station|direction -> tick the last train left */
    static final Map<String, Long> LAST_DEP = new HashMap<>();

    // ---- traffic classes ----------------------------------------------------------------------------------------------
    public static TClass classOf(World w, RailwayData data, RailwayData.AutoTrain a, Locomotive l) {
        Integer o = Room7Data.get(w).classOverride.get(a.loco);
        if (o != null && o >= 0 && o < TClass.values().length) return TClass.values()[o];
        String s = (a.label + " " + a.line).toUpperCase(Locale.ROOT);
        if (s.contains("EMERG") || s.contains("RESCUE") || s.contains("RELIEF") || s.contains("BREAKDOWN")) return TClass.EMERGENCY;
        if (s.contains("MAIL") || s.contains("POST") || s.contains("RPO") || s.contains("PARCEL")) return TClass.MAIL;
        if (s.contains("PERISH") || s.contains("REEFER") || s.contains("FOOD") || s.contains("FRUIT") || s.contains("MILK") || s.contains("FISH")) return TClass.PERISHABLES;
        RailwayData.Line ln = data.line(a.line);
        if (ln != null) for (int k = 0; k < ln.stations.size(); k++) {
            RailwayData.Order od = ln.order(k);
            if (od == RailwayData.Order.LOAD || od == RailwayData.Order.UNLOAD || od == RailwayData.Order.FULL_LOAD) return TClass.FREIGHT;
        }
        if (l != null) try { if (Autopilot.cargoUnits(l) > 0) return TClass.FREIGHT; } catch (RuntimeException | LinkageError ignored) {}
        return TClass.PASSENGER;
    }

    /** the policy's rank of a class right now (higher goes first); 0 = policy OFF */
    public static double rank(World w, Room7Data d, TClass c, int lateS) {
        if (d.activeMode == 0) return 0;
        double r = d.active[c.ordinal()];
        if (d.activeMode == 2) r += Math.min(2.0, lateS / 300.0);                 // weighted: a late train gains one level per 5 min, up to 2
        if (d.activeMode == 3) {
            long h = (Math.floorMod(w.getWorldTime() + 6000, 24000L)) / 1000;     // 0..23 clock hours
            boolean peak = h >= 6 && h < 9 || h >= 16 && h < 19, night = h >= 22 || h < 5;
            if (peak && c == TClass.PASSENGER) r += 1.5;
            if (night && (c == TClass.FREIGHT || c == TClass.MAIL || c == TClass.PERISHABLES)) r += 1.5;
        }
        if (c == TClass.EMERGENCY) r += 10;                                        // emergency always outranks everything
        return r;
    }

    public static int late(World w, UUID train) { return Math.max(Room7Data.get(w).late.getOrDefault(train, 0), Disruptions.delaySeconds(train)); }

    /** booked running time (s) from one stop to the next: the learnt booked time, else distance at 70 % of line speed */
    static double bookedRun(World w, RailwayData.AutoTrain a, long from, long to) {
        Long b = com.dogpound.railmap.incident.Analytics.get(w).booked().get(from + ">" + to);
        if (b != null) return b / 20.0;
        BlockPos p = BlockPos.fromLong(from), q = BlockPos.fromLong(to);
        return Math.hypot(p.getX() - q.getX(), p.getZ() - q.getZ()) * 1.25 / Math.max(1, a.maxKmh / 3.6 * 0.7);
    }

    static String label(RailwayData.AutoTrain a) { return a.label.isEmpty() ? a.loco.toString().substring(0, 6) : a.label; }

    // ---- the Autopilot hook ---------------------------------------------------------------------------------------------
    /** a driverless train's dwell is up at r.dwellStation: null = let it go, else why it stays */
    public static String departure(World w, RailwayData data, RailwayData.AutoTrain a, Locomotive loco, long now) {
        Room7Data d = Room7Data.get(w);
        Autopilot.Run run = Autopilot.run(a.loco);
        if (run == null) return null;
        long st = run.dwellStation;
        StationData sd = StationData.get(w);
        String here = Autopilot.nameOf(sd, st);
        if (d.cancelled.containsKey(a.loco)) {
            if (d.cancelled.get(a.loco).indexOf('@') < 0) {                        // first time: end the service here
                d.cancelled.put(a.loco, d.cancelled.get(a.loco) + "@" + here);
                int moved = 0;
                for (RailwayData.Call c : new ArrayList<>(data.calls())) {
                    if (!a.loco.equals(c.train)) continue;
                    if (c.state == RailwayData.CallState.RIDING) { data.removeCall(c); tell(w, c.passenger, "[TRAIN] " + label(a) + " is CANCELLED - this service terminates at " + here); }
                    else { c.train = null; c.state = RailwayData.CallState.WAITING; moved++; }
                }
                data.markDirty();
                d.log(w, "CANCELLED " + label(a) + " terminated at " + here + " (" + moved + " tickets re-offered)", true);
            }
            return "CANCELLED - out of service (" + who(d.cancelled.get(a.loco)) + ")";
        }
        if (d.held.containsKey(a.loco)) return "HELD by the regulation desk (" + d.held.get(a.loco) + ")";
        TClass cls = classOf(w, data, a, loco);
        if (d.shortTurn.containsKey(a.loco)) {
            RailwayData.Line ln = data.line(a.line);
            String by = d.shortTurn.remove(a.loco);
            if (ln != null && ln.stations.size() > 1) {
                if (a.mode == RailwayData.Mode.SHUTTLE) { a.direction = -a.direction; a.index = Math.max(0, Math.min(ln.stations.size() - 1, ln.stations.indexOf(st) < 0 ? a.index : ln.stations.indexOf(st))); }
                else a.index = ln.stations.size() - 1;                             // loop: next stop = the first station, straight there
                data.markDirty();
                d.log(w, "SHORT-TURN " + label(a) + " at " + here + " (" + by + ")" + (a.mode == RailwayData.Mode.SHUTTLE ? " - reversed" : " - back to " + Autopilot.nameOf(sd, ln.stations.get(0))), true);
            }
        }
        if (cls == TClass.EMERGENCY) { HOLD_START.remove(a.loco); return null; }
        long[] hs = HOLD_START.get(a.loco);
        if (hs == null || hs[1] != st) HOLD_START.put(a.loco, hs = new long[]{now, st});
        long heldFor = (now - hs[0]) / 20;
        // recovery plan: connections
        for (Iterator<Room7Data.ConnHold> it = d.conn.iterator(); it.hasNext(); ) {
            Room7Data.ConnHold h = it.next();
            if (!h.train.equals(a.loco) || h.station != st) continue;
            Long arr = Room7Ticker.arrivedAt(h.feeder, st);
            RailwayData.AutoTrain f = data.trains().get(h.feeder);
            if (arr != null && arr >= h.created || f == null) { it.remove(); d.planKept++; d.markDirty(); d.log(w, "CONNECTION KEPT at " + here + ": " + label(a) + " met " + (f == null ? "feeder" : label(f)), false); continue; }
            if (now >= h.until) { it.remove(); d.planMissed++; d.markDirty(); d.log(w, "CONNECTION MISSED at " + here + ": " + label(a) + " could not wait longer for " + label(f), true); continue; }
            return "HELD for connection from " + label(f) + " (" + (h.until - now) / 20 + " s max)";
        }
        // regulate: even headways
        if (d.regulated.containsKey(a.loco) && !a.line.isEmpty() && late(w, a.loco) < 30) {
            Long last = LAST_DEP.get(a.line + "|" + st + "|" + a.direction);
            if (last != null) {
                double gap = (now - last) / 20.0;
                if (gap < d.headwayS && heldFor < d.headwayS) return String.format(Locale.ROOT, "REGULATING headway %.0f / %d s", gap, d.headwayS);
            }
        }
        // traffic priority: a higher-priority train closing on this stop gets the path
        if (d.activeMode != 0 && d.overtake && heldFor < Room7Config.maxOvertakeHoldS) {
            double me = rank(w, d, cls, late(w, a.loco));
            for (RailwayData.AutoTrain b : data.trains().values()) {
                if (b == a) continue;
                Autopilot.Run rb = Autopilot.run(b.loco);
                if (rb == null || rb.dwelling || rb.metresToStop < 0 || rb.metresToStop > Room7Config.conflictRangeM) continue;
                Long nb = Dispatcher.nextStop(data, b);
                if (nb == null || nb != st) continue;
                if (rb.speedKmh < 1 && heldFor > 10) continue;                     // it's stopped behind us: holding on would deadlock
                Locomotive lb = Autopilot.find(w, b.loco);
                TClass cb = classOf(w, data, b, lb);
                double them = rank(w, d, cb, late(w, b.loco));
                if (them > me) {
                    if (heldFor == 0) { d.priorityHolds++; d.log(w, "PRIORITY: " + label(a) + " (" + cls.shortName + ") held at " + here + " for " + label(b) + " (" + cb.shortName + ") closing " + Math.round(rb.metresToStop) + " m", true); }
                    return "HELD for priority " + cb.shortName + " " + label(b);
                }
            }
        }
        HOLD_START.remove(a.loco);
        return null;
    }

    static String who(String s) { int i = s.indexOf('@'); return i < 0 ? s : s.substring(0, i); }

    private static void tell(World w, String name, String msg) {
        if (w.getMinecraftServer() == null) return;
        net.minecraft.entity.player.EntityPlayerMP p = w.getMinecraftServer().getPlayerList().getPlayerByUsername(name);
        if (p != null) p.sendMessage(new net.minecraft.util.text.TextComponentString(msg));
    }

    // ---- desk orders ----------------------------------------------------------------------------------------------------
    /** null = allowed; else why not. Territories: only the signed-on dispatcher / permitted players (ops override, logged) */
    public static String denied(World w, EntityPlayer p, double x, double z, String what) {
        if (!Room7Config.territoryPermissions || p == null) return null;
        Room7Data.Territory t = Room7Data.get(w).territoryAt(x, z);
        if (t == null || t.mayAct(p.getName())) return null;
        if (p.canUseCommand(2, "irextras")) { Room7Data.get(w).log(w, "OVERRIDE: " + p.getName() + " (op) " + what + " in territory " + t.name + " (dispatcher " + t.dispatcher + ")", true); return null; }
        return "§cTerritory " + t.name + " is worked by " + t.dispatcher + " - ask them, or get permitted at the Partition Controller";
    }

    /** HOLD / REGULATE / SHORT / CANCEL / RELEASE one train; returns the message */
    public static String order(World w, EntityPlayer p, UUID train, String act) {
        RailwayData data = RailwayData.get(w);
        RailwayData.AutoTrain a = data.trains().get(train);
        if (a == null) return "§cNo such driverless train";
        Room7Data d = Room7Data.get(w);
        Locomotive l = Autopilot.find(w, train);
        if (l != null) { String no = denied(w, p, l.getPosition().x, l.getPosition().z, act + " " + label(a)); if (no != null) return no; }
        String by = p == null ? "console" : p.getName();
        TClass c = classOf(w, data, a, l);
        String r;
        switch (act) {
            case "HOLD" -> {
                if (c == TClass.EMERGENCY) return "§cEmergency trains can't be held";
                if (d.held.remove(train) != null) r = "§a" + label(a) + " released";
                else { d.held.put(train, by); r = "§e" + label(a) + " will be HELD at its next stop"; }
            }
            case "REGULATE" -> {
                if (d.regulated.remove(train) != null) r = "§7" + label(a) + " off regulation";
                else { d.regulated.put(train, by); r = "§e" + label(a) + " REGULATED to " + d.headwayS + " s headway, " + d.marginPct + " % recovery margin"; }
            }
            case "SHORT" -> {
                RailwayData.Line ln = data.line(a.line);
                if (ln == null || ln.stations.size() < 2) return "§cShort-turn needs a line with two or more stops";
                if (d.shortTurn.remove(train) != null) r = "§7Short-turn of " + label(a) + " withdrawn";
                else { d.shortTurn.put(train, by); r = "§e" + label(a) + " will SHORT-TURN at its next stop"; }
            }
            case "CANCEL" -> {
                if (c == TClass.EMERGENCY) return "§cEmergency trains can't be cancelled";
                if (d.cancelled.containsKey(train)) return "§7Already cancelled - RELEASE reinstates it";
                d.cancelled.put(train, by);
                r = "§c" + label(a) + " CANCELLED - terminates at its next stop";
                com.dogpound.railmap.room7.A7.trip(w, "room7:canc:" + train, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.INFO, "SERVICE CANCELLED: " + label(a) + " (" + a.line + ") by " + by, l == null ? BlockPos.ORIGIN : new BlockPos(l.getPosition().x, l.getPosition().y, l.getPosition().z));
            }
            case "RELEASE" -> {
                boolean any = d.held.remove(train) != null | d.regulated.remove(train) != null | d.shortTurn.remove(train) != null | d.cancelled.remove(train) != null | d.recovering.remove(train);
                d.conn.removeIf(h -> h.train.equals(train));
                r = any ? "§a" + label(a) + " released - all regulator orders lifted, back in service" : "§7No orders on " + label(a);
            }
            default -> { return "§7?"; }
        }
        d.markDirty();
        d.log(w, act + " " + label(a) + " by " + by + ": " + r.substring(2), true);
        return r;
    }

    /** the orders on a train, short: H R S C (recovery: V) */
    public static String flags(Room7Data d, UUID t) {
        StringBuilder b = new StringBuilder();
        if (d.held.containsKey(t)) b.append("HOLD ");
        if (d.regulated.containsKey(t)) b.append("REG ");
        if (d.shortTurn.containsKey(t)) b.append("STURN ");
        if (d.cancelled.containsKey(t)) b.append("CANC ");
        if (d.recovering.contains(t)) b.append("RECOV ");
        for (Room7Data.ConnHold h : d.conn) if (h.train.equals(t)) { b.append("CONN "); break; }
        return b.toString().trim();
    }

    public static void clear() { HOLD_START.clear(); LAST_DEP.clear(); }
}
