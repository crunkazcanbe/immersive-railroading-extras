package com.dogpound.railmap.auto;

import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.safety.SafetyData;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * R1 Automatic Route Setting. A rule says "from this entrance signal to that exit signal, for trains whose headcode
 * matches". Once a second, a train standing at or approaching the entrance (its describer berth is that signal) with a
 * matching headcode - or, for "@Name" rules, whose next stop is that station (timetabled / driverless trains) - gets the
 * route set through the real interlocking (Interlocking.setRoute: every check, locking, overlap and flank protection).
 * Rules only work inside the reach of a powered CTC desk with its ARS key ON (TileCtcDesk.arsLive); a refused route is
 * retried every second and the reason is shown on the desk.
 */
public final class Ars {
    private Ars() {}

    /** desks that are live this second: pos -> world tick last seen live */
    private static final Map<Integer, Map<Long, Long>> DESKS = new HashMap<>();
    public static final int REACH = 256;

    public static void deskLive(World w, BlockPos p, boolean live) {
        Map<Long, Long> m = DESKS.computeIfAbsent(w.provider.getDimension(), k -> new HashMap<>());
        if (live) m.put(p.toLong(), w.getTotalWorldTime()); else m.remove(p.toLong());
    }

    static boolean covered(World w, BlockPos sig) {
        Map<Long, Long> m = DESKS.get(w.provider.getDimension());
        if (m == null) return false;
        long now = w.getTotalWorldTime();
        for (Map.Entry<Long, Long> e : m.entrySet())
            if (now - e.getValue() < 60 && BlockPos.fromLong(e.getKey()).distanceSq(sig) <= (double) REACH * REACH) return true;
        return false;
    }

    public static boolean matches(String pattern, SafetyData.TrainRec r) {
        String p = pattern == null || pattern.isEmpty() ? "*" : pattern.trim().toUpperCase(Locale.ROOT);
        if (p.startsWith("@")) return !r.dest.isEmpty() && r.dest.toUpperCase(Locale.ROOT).contains(p.substring(1));
        String hc = r.headcode.toUpperCase(Locale.ROOT);
        return hc.matches(p.replace("?", ".").replace("*", ".*"));
    }

    /** once a second (Autopilot -> Interlocking.tick) */
    static void tick(World w) {
        SafetyData d = SafetyData.get(w);
        if (!d.arsOn || d.ars.isEmpty()) return;
        for (SafetyData.ArsRule rule : d.ars) {
            BlockPos from = BlockPos.fromLong(rule.from);
            if (!w.isBlockLoaded(from) || !covered(w, from)) { rule.last = "no live CTC desk in reach"; continue; }
            boolean set = false;
            for (Interlocking.Route r : Interlocking.routes(w)) if (r.start.equals(from)) { set = true; break; }
            if (set) continue;
            if (rule.last.isEmpty() || rule.last.startsWith("no live")) rule.last = "waiting for a train";
            for (SafetyData.TrainRec t : d.trains.values()) {
                if (t.gone || t.berthPos != rule.from || !matches(rule.pattern, t)) continue;
                if (t.driverless && Timetabling.arsHold(w, t)) { rule.last = t.headcode + ": timetable - route at booked dep -" + Timetabling.ARS_LEAD_S + " s"; break; }   // R4 clock-driven ARS
                String res = Interlocking.setRoute(w, from, BlockPos.fromLong(rule.to));
                if (res.startsWith("Route set")) {
                    for (Interlocking.Route r : Interlocking.routes(w)) if (r.start.equals(from)) r.ars = t.headcode;
                    rule.last = "SET for " + t.headcode;
                    Recorder.event(w, "ARS: route " + xz(rule.from) + " > " + xz(rule.to) + " set for " + t.headcode);
                } else rule.last = t.headcode + ": " + res;
                break;
            }
        }
    }

    public static String add(World w, BlockPos from, BlockPos to, String pattern) {
        if (!(w.getTileEntity(from) instanceof TileSignalMast) || !(w.getTileEntity(to) instanceof TileSignalMast)) return "ARS: both ends must be signals";
        SafetyData d = SafetyData.get(w);
        for (SafetyData.ArsRule r : d.ars) if (r.from == from.toLong() && r.to == to.toLong()) { r.pattern = pattern; d.markDirty(); return "ARS rule updated: " + xz(r.from) + " > " + xz(r.to) + " for " + pattern; }
        SafetyData.ArsRule r = new SafetyData.ArsRule();
        r.from = from.toLong(); r.to = to.toLong(); r.pattern = pattern;
        d.ars.add(r);
        d.markDirty();
        return "ARS rule added: " + xz(r.from) + " > " + xz(r.to) + " for " + pattern;
    }

    public static String remove(World w, BlockPos from) {
        SafetyData d = SafetyData.get(w);
        int n = 0;
        for (Iterator<SafetyData.ArsRule> it = d.ars.iterator(); it.hasNext(); ) if (it.next().from == from.toLong()) { it.remove(); n++; }
        d.markDirty();
        return n == 0 ? "No ARS rule from that signal" : "ARS: " + n + " rule(s) from " + xz(from.toLong()) + " removed";
    }

    static String xz(long l) { BlockPos p = BlockPos.fromLong(l); return p.getX() + "," + p.getZ(); }

    /**
     * /irextras route set|cancel|list|ars ... (test + command blocks):
     * route set x y z x y z | route cancel x y z | route list | route ars add x y z x y z [pattern] | route ars del x y z
     * | route ars list | route ars on|off
     */
    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length < 2 || !a[0].equalsIgnoreCase("route")) return false;
        try {
            switch (a[1].toLowerCase(Locale.ROOT)) {
                case "set" -> say(s, Interlocking.setRoute(w, pos(a, 2), pos(a, 5)));
                case "cancel" -> say(s, Interlocking.cancelRoute(w, pos(a, 2)));
                case "list" -> {
                    if (Interlocking.routes(w).isEmpty()) say(s, "No routes set");
                    for (Interlocking.Route r : Interlocking.routes(w))
                        say(s, xz(r.start.toLong()) + " > " + xz(r.end.toLong()) + (r.entered ? " TRAIN IN" : " SET") + (r.ars.isEmpty() ? "" : " (ARS " + r.ars + ")")
                                + " · pts " + r.path.switches.size() + " · overlap " + r.overlapSw.size() + " · flank pts " + r.flankSw.size() + " · held " + r.flankSigs.size());
                }
                case "ars" -> {
                    SafetyData d = SafetyData.get(w);
                    String op = a.length > 2 ? a[2].toLowerCase(Locale.ROOT) : "list";
                    switch (op) {
                        case "add" -> say(s, add(w, pos(a, 3), pos(a, 6), a.length > 9 ? a[9] : "*"));
                        case "del" -> say(s, remove(w, pos(a, 3)));
                        case "on", "off" -> { d.arsOn = op.equals("on"); d.markDirty(); say(s, "ARS " + op.toUpperCase(Locale.ROOT)); }
                        default -> {
                            say(s, "ARS " + (d.arsOn ? "ON" : "OFF") + ", " + d.ars.size() + " rule(s)");
                            for (SafetyData.ArsRule r : d.ars) say(s, xz(r.from) + " > " + xz(r.to) + " for " + r.pattern + (r.last.isEmpty() ? "" : " - " + r.last));
                        }
                    }
                }
                default -> say(s, "route set|cancel|list|ars add|del|list|on|off");
            }
        } catch (RuntimeException e) {
            say(s, "route: " + e.getMessage());
        }
        return true;
    }

    private static BlockPos pos(String[] a, int i) {
        if (a.length < i + 3) throw new IllegalArgumentException("needs x y z");
        return new BlockPos(Integer.parseInt(a[i]), Integer.parseInt(a[i + 1]), Integer.parseInt(a[i + 2]));
    }

    private static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
}
