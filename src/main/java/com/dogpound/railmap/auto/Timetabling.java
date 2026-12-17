package com.dogpound.railmap.auto;

import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.plan.Timetable;
import com.dogpound.railmap.safety.SafetyData;
import com.dogpound.railmap.server.StationData;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * R4: the booked timetable ({@link Timetable}, which existed as a plan with nothing running it) now drives the
 * driverless trains. A train given a service runs its calls: at each booked stop it stands until the booked departure
 * (early trains wait, late ones go as soon as their dwell is done), its lateness against the booked arrival/departure
 * is kept ({@link #lateSeconds}, which {@link Disruptions#delaySeconds} reports, so arrivals boards, PIS, punctuality,
 * delay repay and the regulation desk all see it), the platform starting signal (CTC) stays at danger until it
 * departs, and ARS only sets a route from a platform {@link #ARS_LEAD_S} s before the booked departure.
 * A service's calls are one cycle; when the last call is the first station again the next run chains on at
 * +headway (a late train keeps its slot and runs late rather than waiting a whole headway).
 */
public final class Timetabling {
    private Timetabling() {}

    public static final int ARS_LEAD_S = 30;
    private static final Map<UUID, Integer> LATE = new HashMap<>();

    /** seconds late against the booked times (0 = on time / early / not timetabled) */
    public static int lateSeconds(UUID train) { Integer v = LATE.get(train); return v == null ? 0 : Math.max(0, v); }

    static void refresh(RailwayData.AutoTrain a) { if (a.service > 0) LATE.put(a.loco, a.lateS); else LATE.remove(a.loco); }

    public static Timetable.Service service(RailwayData d, RailwayData.AutoTrain a) { return a.service <= 0 ? null : d.timetable.byId(a.service); }

    /** the booked departure tick from the call the train is at, -1 if none */
    public static long bookedDeparture(RailwayData d, RailwayData.AutoTrain a) {
        Timetable.Service s = service(d, a);
        if (s == null || a.runDep <= 0 || a.ttCall < 0 || a.ttCall >= s.calls.size()) return -1;
        return a.runDep + s.calls.get(a.ttCall).departOffset;
    }

    /** Autopilot.arrive: match the stop to a booked call, start / chain runs, book the arrival lateness */
    static void arrived(World w, RailwayData d, RailwayData.AutoTrain a, long st, long now) {
        Timetable.Service s = service(d, a);
        if (s == null || s.calls.isEmpty()) return;
        int last = s.calls.size() - 1;
        if (a.runDep <= 0) {
            if (s.calls.get(0).station != st) return;                              // positioning to its origin: not in service yet
            a.runDep = s.nextDeparture(now + 100 - s.calls.get(0).departOffset);
            a.ttCall = 0; a.lateS = 0;
        } else {
            int j = -1;
            for (int i = a.ttCall + 1; i <= last; i++) if (s.calls.get(i).station == st) { j = i; break; }
            if (j < 0) return;                                                     // not a booked stop (ticket call, VIA...)
            a.ttCall = j;
            a.lateS = (int) ((now - (a.runDep + s.calls.get(j).arriveOffset)) / 20);
            if (j == last) {
                Recorder.event(w, "TIMETABLE " + s.name + ": " + label(a) + " arrived " + name(w, st) + " " + lateText(a.lateS));
                if (s.calls.get(0).station == st && s.headway > 0) {                // the cycle closes here: next run from this platform
                    long next = a.runDep + s.headway;
                    if (now - next > s.headway / 2) next = s.nextDeparture(now + 100);
                    a.runDep = next; a.ttCall = 0;
                } else { a.runDep = 0; a.ttCall = 0; }
            }
        }
        refresh(a);
        d.markDirty();
    }

    /** Autopilot departure gate: null = may go, else why it stands (booked departure not reached) */
    static String departure(World w, RailwayData d, RailwayData.AutoTrain a, long now) {
        long b = bookedDeparture(d, a);
        if (b < 0 || now >= b) return null;
        return "booked to depart in " + (b - now + 19) / 20 + " s (" + service(d, a).name + ")";
    }

    /** Autopilot.depart: book the departure lateness, move to the next call */
    static void departed(World w, RailwayData d, RailwayData.AutoTrain a, long now) {
        long b = bookedDeparture(d, a);
        if (b < 0) return;
        a.lateS = (int) ((now - b) / 20);
        if (a.lateS >= 60) Recorder.event(w, "TIMETABLE " + service(d, a).name + ": " + label(a) + " departed " + lateText(a.lateS));
        refresh(a);
        d.markDirty();
    }

    /** ARS (R1) for a timetabled train standing at a platform: hold its route until shortly before the booked departure */
    static boolean arsHold(World w, SafetyData.TrainRec t) {
        RailwayData d = RailwayData.get(w);
        long now = w.getTotalWorldTime();
        for (UUID u : t.members) {
            RailwayData.AutoTrain a = d.train(u);
            if (a == null || a.service <= 0) continue;
            Autopilot.Run r = Autopilot.run(u);
            if (r == null || !r.dwelling) return false;
            long b = bookedDeparture(d, a);
            return b > 0 && now < b - ARS_LEAD_S * 20L;
        }
        return false;
    }

    public static String lateText(int s) {
        if (s < -5) return "EARLY " + (-s) + " s";
        if (s < 30) return "ON TIME";
        return "+" + (s < 120 ? s + " s" : s / 60 + " min") + " LATE";
    }

    static String label(RailwayData.AutoTrain a) { return a.label.isEmpty() ? a.loco.toString().substring(0, 6) : a.label; }

    static String name(World w, long st) { return Autopilot.nameOf(StationData.get(w), st); }

    // ---- /irextras tt ------------------------------------------------------------------------------------------------
    /**
     * tt add <name> <headwayS> <firstInS> <Station:arrS:depS|Station:arrS:depS|...>  (offsets from the run's departure;
     * end with the first station again for a repeating cycle) · tt del <id> · tt list · tt assign <id|off> (nearest loco)
     */
    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length < 2 || !a[0].equalsIgnoreCase("tt")) return false;
        RailwayData d = RailwayData.get(w);
        long now = w.getTotalWorldTime();
        try {
            switch (a[1].toLowerCase(Locale.ROOT)) {
                case "add" -> {
                    Timetable.Service sv = d.timetable.create(a[2].replace('_', ' '));
                    sv.headway = Integer.parseInt(a[3]) * 20;
                    sv.firstDeparture = now + Integer.parseInt(a[4]) * 20L;
                    for (String c : String.join(" ", java.util.Arrays.copyOfRange(a, 5, a.length)).split("\\|")) {
                        String[] p = c.trim().split(":");
                        Long st = null;
                        for (Map.Entry<Long, String> e : StationData.get(w).names().entrySet())
                            if (e.getValue().equalsIgnoreCase(p[0].replace('_', ' '))) st = e.getKey();
                        if (st == null) { d.timetable.remove(sv.id); say(s, "§cNo station called '" + p[0] + "'"); return true; }
                        sv.calls.add(new Timetable.Call(st, Integer.parseInt(p[1]) * 20, Integer.parseInt(p[2]) * 20));
                    }
                    d.markDirty();
                    say(s, "§aService " + sv.id + " " + sv.name + ": " + sv.calls.size() + " calls, every " + sv.headway / 20 + " s, first in " + a[4] + " s");
                }
                case "del" -> { say(s, d.timetable.remove(Integer.parseInt(a[2])) ? "Service removed" : "No such service"); d.markDirty(); }
                case "assign" -> {
                    RailwayData.AutoTrain t = null;
                    double bd = 64 * 64;
                    net.minecraft.util.math.Vec3d at = s.getPositionVector();
                    for (cam72cam.immersiverailroading.entity.Locomotive l : cam72cam.mod.world.World.get(w).getEntities(cam72cam.immersiverailroading.entity.Locomotive.class)) {
                        RailwayData.AutoTrain x = d.train(l.getUUID());
                        if (x == null) continue;
                        double dd = l.getPosition().distanceToSquared(new cam72cam.mod.math.Vec3d(at.x, at.y, at.z));
                        if (dd < bd) { bd = dd; t = x; }
                    }
                    if (t == null) { say(s, "§cNo driverless train within 64 blocks"); return true; }
                    t.service = a[2].equalsIgnoreCase("off") ? 0 : Integer.parseInt(a[2]);
                    t.runDep = 0; t.ttCall = 0; t.lateS = 0;
                    refresh(t);
                    d.markDirty();
                    say(s, label(t) + (t.service == 0 ? " off the timetable" : " runs service " + t.service + " from its origin"));
                }
                default -> {
                    if (d.timetable.services().isEmpty()) say(s, "§7No booked services");
                    for (Timetable.Service sv : d.timetable.services()) {
                        StringBuilder b = new StringBuilder("§b" + sv.id + " " + sv.name + "§7 every " + sv.headway / 20 + " s, next " + Math.max(0, (sv.nextDeparture(now) - now) / 20) + " s:");
                        for (Timetable.Call c : sv.calls) b.append(' ').append(name(w, c.station)).append(' ').append(c.arriveOffset / 20).append('/').append(c.departOffset / 20);
                        say(s, b.toString());
                    }
                    for (RailwayData.AutoTrain t : d.trains().values()) {
                        if (t.service <= 0) continue;
                        long bdp = bookedDeparture(d, t);
                        Timetable.Service sv = service(d, t);
                        say(s, "§e" + label(t) + "§7 svc " + t.service + (sv == null ? " (missing)" : t.runDep <= 0 ? " positioning to its origin" : " call " + (t.ttCall + 1) + "/" + sv.calls.size()
                                + " " + name(w, sv.calls.get(t.ttCall).station) + (bdp > now ? ", booked dep in " + (bdp - now) / 20 + " s" : "")) + " · " + lateText(t.lateS)
                                + " · fares $" + String.format(Locale.ROOT, "%.2f", t.fares / 100.0));
                    }
                }
            }
        } catch (RuntimeException e) {
            say(s, "§ctt add <name> <headwayS> <firstInS> <Station:arrS:depS|...> · tt del <id> · tt list · tt assign <id|off> (" + e + ")");
        }
        return true;
    }

    private static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
}
