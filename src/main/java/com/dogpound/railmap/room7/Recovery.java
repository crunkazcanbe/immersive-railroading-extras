package com.dogpound.railmap.room7;

import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.Disruptions;
import com.dogpound.railmap.auto.Dispatcher;
import com.dogpound.railmap.auto.RailwayData;
import com.dogpound.railmap.planning.TempWorks;
import com.dogpound.railmap.server.StationData;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * Timetable recovery calculator (#14). For every driverless line / shuttle train it forecasts its next stops three ways:
 * <ul>
 *   <li><b>BOOKED</b> - where the timetable wants it (now minus its lateness, then booked runs + dwells);</li>
 *   <li><b>AS RUNNING</b> - nothing done: it keeps its lateness, and a stretch blocked by a wreck / failure / incident
 *   hold adds Room7Config.blockClearMin minutes;</li>
 *   <li><b>REVISED</b> - the recovery plan: runs eat the timetable's recovery allowance (MARGIN %), dwells are cut (never
 *   below Room7Config.minDwellS), connections at interchanges (two lines meeting at a stop) are kept by holding the
 *   connecting train up to CONN HOLD seconds, and trains later than Room7Config.shortTurnS are short-turned (if the
 *   SHORT-TURN knob allows).</li>
 * </ul>
 * APPLY puts the revised plan on the real trains: dwell cuts on the late ones, connection holds and short-turns (all
 * worked by {@link Regulation#departure}); the plan lapses when its last forecast stop is due.
 */
public final class Recovery {
    private Recovery() {}

    public static final class Stop {
        public long station;
        public String name = "";
        public double booked, asRun, revised;   // departure, seconds from now
        public double arrAsRun, arrRev;          // arrival, seconds from now
        public boolean blocked, turned;
    }

    public static final class Train {
        public UUID id;
        public String label = "", line = "";
        public int late;
        public Regulation.TClass cls;
        public final List<Stop> stops = new ArrayList<>();
        public boolean shortTurn;
        public double hold;
    }

    public static final class Conn {
        public Train feeder, onward;
        public long station;
        public String name = "";
        public boolean keptAsRun, keptRev, byHold;
        public double hold;
    }

    public static final class Result {
        public long at;
        public int margin, connHoldMax, stMode, horizon, blocks;
        public final List<Train> trains = new ArrayList<>();
        public final List<Conn> conns = new ArrayList<>();
        public int lateAsRun, lateRev, keptAsRun, keptRev;
        public double sumAsRun, sumRev, maxAsRun, maxRev;
    }

    /** the stop sequence after `idx` (exclusive) the way Dispatcher.advance walks it */
    static List<Long> upcoming(List<Long> stations, RailwayData.Mode mode, int idx, int dir, int n, boolean includeFirst) {
        List<Long> out = new ArrayList<>();
        int size = stations.size();
        if (size == 0) return out;
        idx = Math.max(0, Math.min(size - 1, idx));
        if (includeFirst) out.add(stations.get(idx));
        for (int k = 0; out.size() < n && k < n * 2; k++) {
            if (mode == RailwayData.Mode.SHUTTLE) {
                if (size <= 1) break;
                int next = idx + dir;
                if (next >= size) { dir = -1; next = size - 2; }
                if (next < 0) { dir = 1; next = 1; }
                idx = next;
            } else idx = (idx + 1) % size;
            out.add(stations.get(idx));
        }
        return out;
    }

    static int dwellCut(int dwell, int margin) { return (int) Math.min(Math.max(0, dwell - Room7Config.minDwellS), dwell * margin * 3 / 100.0); }

    public static Result compute(World w, int margin, int connHoldMax, int stMode, int horizon) {
        Result res = new Result();
        long now = w.getTotalWorldTime();
        res.at = now; res.margin = margin; res.connHoldMax = connHoldMax; res.stMode = stMode; res.horizon = horizon;
        RailwayData data = RailwayData.get(w);
        StationData sd = StationData.get(w);
        List<Disruptions.Incident> blocks = new ArrayList<>();
        for (Disruptions.Incident in : Disruptions.incidents(w.provider.getDimension())) if (in.blocking()) blocks.add(in);
        for (RailwayData.AutoTrain a : data.trains().values()) {
            if (a.mode != RailwayData.Mode.LINE && a.mode != RailwayData.Mode.SHUTTLE) continue;
            RailwayData.Line ln = data.line(a.line);
            if (ln == null || ln.stations.size() < 2) continue;
            Autopilot.Run run = Autopilot.run(a.loco);
            if (run == null) continue;
            Train t = new Train();
            t.id = a.loco; t.label = Regulation.label(a); t.line = a.line;
            t.late = Regulation.late(w, a.loco);
            t.cls = Regulation.classOf(w, data, a, Autopilot.find(w, a.loco));
            double clock;                    // seconds from now that the train leaves its current / reaches its next stop
            List<Long> seq;
            long prev;
            if (run.dwelling) {
                clock = Math.max(0, Autopilot.dwellLeft(a.loco, now)) / 20.0;
                prev = run.dwellStation;
                seq = upcoming(ln.stations, a.mode, ln.stations.indexOf(prev) < 0 ? a.index : ln.stations.indexOf(prev), a.direction, horizon, false);
            } else {
                Long nx = Dispatcher.nextStop(data, a);
                if (nx == null) continue;
                double v = Math.max(5, run.speedKmh / 3.6);
                clock = run.metresToStop >= 0 ? run.metresToStop / v : 60;
                prev = -1;
                seq = upcoming(ln.stations, a.mode, ln.stations.indexOf(nx) < 0 ? a.index : ln.stations.indexOf(nx), a.direction, horizon, true);
            }
            double asRun = clock, rev = clock - (run.dwelling ? Math.min(clock, dwellCut(a.dwellSeconds, margin) * (t.late > 0 ? 1 : 0)) : 0);
            double booked = clock - t.late;
            boolean turn = stMode > 0 && t.late > Room7Config.shortTurnS;
            t.shortTurn = turn;
            boolean turned = false;
            for (long s : seq) {
                Stop sp = new Stop();
                sp.station = s; sp.name = Autopilot.nameOf(sd, s);
                double runS = prev == -1 ? 0 : Regulation.bookedRun(w, a, prev, s);
                boolean blocked = false;
                if (prev != -1) {
                    BlockPos p = BlockPos.fromLong(prev), q = BlockPos.fromLong(s);
                    for (Disruptions.Incident in : blocks) if (TempWorks.distToSegment(in.x, in.z, p.getX(), p.getZ(), q.getX(), q.getZ()) <= in.radius + 8) blocked = true;
                }
                sp.blocked = blocked;
                if (blocked) res.blocks++;
                double blockS = blocked ? Room7Config.blockClearMin * 60.0 : 0;
                booked += runS;
                asRun += runS + blockS;
                rev += runS * (1 - margin / 100.0) + blockS;
                if (turned) rev = Math.min(rev, booked + 60);                       // after the turn it works back on time
                rev = Math.max(rev, booked);                                          // never early
                sp.arrAsRun = asRun; sp.arrRev = rev;
                boolean lateHere = rev - booked > 0;
                booked += a.dwellSeconds;
                asRun += a.dwellSeconds;
                rev += lateHere ? a.dwellSeconds - dwellCut(a.dwellSeconds, margin) : a.dwellSeconds;
                rev = Math.max(rev, booked);
                sp.booked = booked; sp.asRun = asRun; sp.revised = rev;
                if (turn && !turned) { sp.turned = true; turned = true; }
                t.stops.add(sp);
                prev = s;
            }
            if (!t.stops.isEmpty()) res.trains.add(t);
        }
        // connections: a feeder arriving at a stop another line departs from, booked 0-10 min apart
        for (Train f : res.trains) for (Stop fs : f.stops) for (Train o : res.trains) {
            if (o == f || o.line.equals(f.line)) continue;
            for (int i = 0; i < o.stops.size(); i++) {
                Stop os = o.stops.get(i);
                if (os.station != fs.station) continue;
                double fArrBooked = fs.booked - (fs.asRun - fs.arrAsRun);
                double gap = os.booked - fArrBooked;
                if (gap < Room7Config.connectS || gap > 600) continue;
                Conn c = new Conn();
                c.feeder = f; c.onward = o; c.station = os.station; c.name = os.name;
                c.keptAsRun = fs.arrAsRun + Room7Config.connectS <= os.asRun;
                double need = fs.arrRev + Room7Config.connectS - os.revised;
                if (need <= 0) c.keptRev = true;
                else if (need <= connHoldMax && o.cls != Regulation.TClass.EMERGENCY) {
                    c.keptRev = true; c.byHold = true; c.hold = need;
                    o.hold += need;
                    for (int k = i; k < o.stops.size(); k++) { o.stops.get(k).revised += need; if (k > i) o.stops.get(k).arrRev += need; }
                }
                res.conns.add(c);
            }
        }
        for (Train t : res.trains) {
            double la = 0, lr = 0;
            for (Stop s : t.stops) { la = Math.max(la, s.asRun - s.booked); lr = Math.max(lr, s.revised - s.booked); }
            Stop last = t.stops.get(t.stops.size() - 1);
            double endA = last.asRun - last.booked, endR = last.revised - last.booked;
            if (endA > Room7Config.lateS) res.lateAsRun++;
            if (endR > Room7Config.lateS) res.lateRev++;
            res.sumAsRun += endA; res.sumRev += endR;
            res.maxAsRun = Math.max(res.maxAsRun, la); res.maxRev = Math.max(res.maxRev, lr);
        }
        for (Conn c : res.conns) { if (c.keptAsRun) res.keptAsRun++; if (c.keptRev) res.keptRev++; }
        return res;
    }

    /** put the revised plan on the trains */
    public static String apply(World w, Result r, String by) {
        Room7Data d = Room7Data.get(w);
        long now = w.getTotalWorldTime();
        d.recovering.clear(); d.conn.clear();
        int cuts = 0, holds = 0, turns = 0;
        double horizon = 300;
        for (Train t : r.trains) {
            if (t.late > 0) { d.recovering.add(t.id); cuts++; }
            if (t.shortTurn && r.stMode == 2 && !d.shortTurn.containsKey(t.id)) { d.shortTurn.put(t.id, by + " (recovery plan)"); turns++; }
            for (Stop s : t.stops) horizon = Math.max(horizon, s.revised);
        }
        for (Conn c : r.conns) {
            if (!c.byHold) continue;
            Room7Data.ConnHold h = new Room7Data.ConnHold();
            h.train = c.onward.id; h.feeder = c.feeder.id; h.station = c.station; h.created = now;
            Stop fs = null;
            for (Stop s : c.feeder.stops) if (s.station == c.station) { fs = s; break; }
            h.until = now + (long) (((fs == null ? 0 : fs.arrRev) + Room7Config.connectS + 30) * 20);
            d.conn.add(h);
            holds++;
        }
        d.planAt = now; d.planUntil = now + (long) (horizon * 20) + 2400; d.planBy = by; d.planMargin = r.margin; d.planKept = 0; d.planMissed = 0;
        d.markDirty();
        String m = "Recovery plan APPLIED by " + by + ": " + cuts + " trains recovering (" + r.margin + " % margin), " + holds + " connection holds, " + turns + " short-turns";
        d.log(w, m, true);
        return m;
    }

    public static String clear(World w, String by) {
        Room7Data d = Room7Data.get(w);
        if (!d.planLive(w.getTotalWorldTime())) return "§7No plan in force";
        d.recovering.clear(); d.conn.clear(); d.planUntil = 0;
        d.log(w, "Recovery plan withdrawn by " + by, true);
        return "§eRecovery plan withdrawn";
    }
}
