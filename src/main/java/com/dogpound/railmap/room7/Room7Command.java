package com.dogpound.railmap.room7;

import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.RailwayData;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 B control room commands:
 * /irextras opswall [list|selftest]                                         walls, their size / mode; region builder check
 * /irextras regdesk [list|order <train> hold|regulate|short|cancel|release|selftest]   driverless trains + orders; give an order
 * /irextras recovery [calc [margin] [hold]|apply|clear|selftest]            forecast / apply / withdraw a recovery plan
 * /irextras territory [list|selftest]                                       territories, dispatchers, trains
 * /irextras priority [show|selftest]                                        the policy in force / staged, precedence now
 * /irextras handover [list|selftest]                                        shift reports
 */
public final class Room7Command {
    private Room7Command() {}

    static final Set<String> CMDS = new HashSet<>(Arrays.asList("opswall", "regdesk", "recovery", "territory", "priority", "handover"));

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0 || !CMDS.contains(a[0].toLowerCase(Locale.ROOT))) return false;
        String c = a[0].toLowerCase(Locale.ROOT), sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            switch (c) {
                case "opswall" -> wall(w, s, sub);
                case "regdesk" -> desk(w, s, sub, a);
                case "recovery" -> recovery(w, s, sub, a);
                case "territory" -> territory(w, s, sub);
                case "priority" -> priority(w, s, sub);
                default -> handover(w, s, sub);
            }
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    static <T> List<T> tiles(World w, Class<T> k) {
        List<T> l = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) if (k.isInstance(t) && !t.isInvalid()) l.add(k.cast(t));
        return l;
    }

    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL: " + b);
    }

    static void check(List<String> bad, boolean ok, String what) { if (!ok) bad.add(what); }

    // ---- #11 -----------------------------------------------------------------------------------------------------------
    static void wall(World w, ICommandSender s, String sub) {
        if (sub.equals("selftest")) {
            List<String> bad = new ArrayList<>();
            String[] st = {"GOOD SERVICE", "NO SERVICE", "MINOR DELAYS", "SEVERE DELAYS", "PART SUSPENDED", "SUSPENDED"};
            for (int i = 1; i < st.length; i++) check(bad, TileOpsWall.severity(st[i]) > TileOpsWall.severity(st[i - 1]), "severity order " + st[i - 1] + " < " + st[i]);
            Set<Integer> cols = new HashSet<>();
            for (String x : st) cols.add(Room.lineColour(x));
            check(bad, cols.size() >= 5, "line status colours not distinct");
            check(bad, TileOpsWall.pad("ABCDEFGHIJ", 6).length() == 6, "pad width");
            Room.Region r = Room.region(w, null);
            check(bad, r.trains == RailwayData.get(w).trains().size() - countUnloaded(w), "network region misses trains (" + r.trains + ")");
            pass(s, "Operations wall (status order, colours, network region)", bad);
            return;
        }
        List<TileOpsWall> l = tiles(w, TileOpsWall.class);
        int walls = 0;
        for (TileOpsWall t : l) if (t.isMaster()) {
            walls++;
            int[] wl = TileOpsWall.wall(w, t.getPos());
            say(s, "§f" + wl[3] + " x " + wl[4] + " wall at " + t.getPos().getX() + "," + t.getPos().getY() + "," + t.getPos().getZ() + " §7" + t.gearState());
        }
        say(s, "§6Operations walls: §f" + walls + " §7(" + l.size() + " tiles) - opswall [list|selftest]");
    }

    static int countUnloaded(World w) { int n = 0; for (RailwayData.AutoTrain a : RailwayData.get(w).trains().values()) if (Autopilot.find(w, a.loco) == null) n++; return n; }

    // ---- #12 -----------------------------------------------------------------------------------------------------------
    static void desk(World w, ICommandSender s, String sub, String[] a) {
        Room7Data d = Room7Data.get(w);
        switch (sub) {
            case "order" -> {
                if (a.length < 4) { say(s, "§7regdesk order <train label> hold|regulate|short|cancel|release"); return; }
                RailwayData.AutoTrain t = find(w, a[2]);
                if (t == null) { say(s, "§cNo driverless train called " + a[2]); return; }
                String act = a[3].toUpperCase(Locale.ROOT);
                if (act.equals("SHORT-TURN") || act.equals("STURN")) act = "SHORT";
                say(s, Regulation.order(w, s instanceof EntityPlayer p ? p : null, t.loco, act));
            }
            case "selftest" -> {
                List<String> bad = new ArrayList<>();
                check(bad, TileRegDesk.policy(new int[]{5, 4, 3, 3, 1}).equals("E>P>M=R>F"), "policy string " + TileRegDesk.policy(new int[]{5, 4, 3, 3, 1}));
                for (int v : TileRegDesk.HW) check(bad, TileRegDesk.idx(TileRegDesk.HW, v) >= 0, "headway table");
                check(bad, TileRegDesk.idx(TileRegDesk.HW, 7) == -1, "idx miss");
                check(bad, Regulation.flags(new Room7Data(), UUID.randomUUID()).isEmpty(), "flags on a clean train");
                Room7Data x = new Room7Data();
                UUID u = UUID.randomUUID();
                x.held.put(u, "t"); x.recovering.add(u);
                check(bad, Regulation.flags(x, u).equals("HOLD RECOV"), "flags " + Regulation.flags(x, u));
                check(bad, Regulation.who("bob@Central").equals("bob"), "cancel owner parse");
                pass(s, "Regulation desk (policy string, knob tables, order flags)", bad);
            }
            default -> {
                say(s, "§6Driverless trains: §f" + RailwayData.get(w).trains().size() + " §7headway " + d.headwayS + " s, margin " + d.marginPct + " %, overtaking " + (d.overtake ? "on" : "off"));
                for (RailwayData.AutoTrain t : RailwayData.get(w).trains().values()) {
                    Autopilot.Run r = Autopilot.run(t.loco);
                    say(s, "§f" + Regulation.label(t) + " §7" + t.line + " late " + Regulation.late(w, t.loco) + " s §e" + Regulation.flags(d, t.loco) + " §7" + (r == null ? "" : r.status));
                }
                say(s, "§7regdesk [list|order <train> hold|regulate|short|cancel|release|selftest]");
            }
        }
    }

    static RailwayData.AutoTrain find(World w, String label) {
        for (RailwayData.AutoTrain t : RailwayData.get(w).trains().values()) if (Regulation.label(t).equalsIgnoreCase(label) || t.loco.toString().startsWith(label)) return t;
        return null;
    }

    // ---- #14 -----------------------------------------------------------------------------------------------------------
    static void recovery(World w, ICommandSender s, String sub, String[] a) {
        String who = s.getName();
        switch (sub) {
            case "calc", "apply" -> {
                int m = a.length > 2 ? Integer.parseInt(a[2]) : 10, h = a.length > 3 ? Integer.parseInt(a[3]) : 120;
                Recovery.Result r = Recovery.compute(w, m, h, 1, 5);
                say(s, String.format(Locale.ROOT, "§6Forecast: §f%d trains, %d connections, %d blocks §7| late %d -> %d | delay %.1f -> %.1f min | conn kept %d -> %d",
                        r.trains.size(), r.conns.size(), r.blocks, r.lateAsRun, r.lateRev, r.sumAsRun / 60, r.sumRev / 60, r.keptAsRun, r.keptRev));
                if (sub.equals("apply")) say(s, "§a" + Recovery.apply(w, r, who));
            }
            case "clear" -> say(s, Recovery.clear(w, who));
            case "selftest" -> {
                List<Long> st = Arrays.asList(1L, 2L, 3L);
                List<String> bad = new ArrayList<>();
                check(bad, Recovery.upcoming(st, RailwayData.Mode.SHUTTLE, 2, 1, 4, false).equals(Arrays.asList(2L, 1L, 2L, 3L)), "shuttle bounce " + Recovery.upcoming(st, RailwayData.Mode.SHUTTLE, 2, 1, 4, false));
                check(bad, Recovery.upcoming(st, RailwayData.Mode.LINE, 1, 1, 3, true).equals(Arrays.asList(2L, 3L, 1L)), "loop wrap " + Recovery.upcoming(st, RailwayData.Mode.LINE, 1, 1, 3, true));
                check(bad, Recovery.dwellCut(30, 10) == 9, "dwell cut 30 s at 10 % = " + Recovery.dwellCut(30, 10));
                check(bad, Recovery.dwellCut(Room7Config.minDwellS, 20) == 0, "dwell cut below the minimum dwell");
                check(bad, Recovery.dwellCut(20, 0) == 0, "dwell cut with no margin");
                Recovery.Result r = Recovery.compute(w, 10, 120, 1, 5);
                for (Recovery.Train t : r.trains) for (Recovery.Stop sp : t.stops) {
                    if (sp.revised < sp.booked - 1e-6) { bad.add(t.label + " revised before booked at " + sp.name); break; }
                    if (sp.revised > sp.asRun + t.hold + 1e-6) { bad.add(t.label + " revised later than as-running at " + sp.name); break; }
                }
                check(bad, r.keptRev >= r.keptAsRun, "revised plan keeps fewer connections");
                pass(s, "Recovery calculator (stop walk, dwell cuts, forecast on " + r.trains.size() + " live trains)", bad);
            }
            default -> {
                Room7Data d = Room7Data.get(w);
                say(s, "§6Recovery plan: §f" + (d.planLive(w.getTotalWorldTime()) ? d.recovering.size() + " trains, " + d.conn.size() + " connection holds, by " + d.planBy : "none") + " §7(kept " + d.planKept + ", missed " + d.planMissed + ")");
                say(s, "§7recovery [calc [margin%] [hold s]|apply|clear|selftest]");
            }
        }
    }

    // ---- #15 -----------------------------------------------------------------------------------------------------------
    static void territory(World w, ICommandSender s, String sub) {
        if (sub.equals("selftest")) {
            List<String> bad = new ArrayList<>();
            Room7Data x = new Room7Data();
            Room7Data.Territory big = x.newTerritory("BIG", -100, -100, 100, 100), small = x.newTerritory("SMALL", 10, 10, 20, 20);
            check(bad, x.territoryAt(15, 15) == small, "nested: the smaller territory must win");
            check(bad, x.territoryAt(-50, 0) == big, "outer territory");
            check(bad, x.territoryAt(500, 0) == null, "outside");
            check(bad, big.contains(100.5, 100.5) && !big.contains(101.5, 0), "edge blocks");
            check(bad, small.area() == 121, "area " + small.area());
            check(bad, small.mayAct("anyone"), "unstaffed: anyone may act");
            small.dispatcher = "Alice";
            check(bad, small.mayAct("alice") && !small.mayAct("bob"), "dispatcher only");
            small.permitted.add("Bob");
            check(bad, small.mayAct("bob"), "permitted player");
            check(bad, small.colour != big.colour, "territory colours");
            pass(s, "Territories (nesting, bounds, permissions)", bad);
            return;
        }
        Room7Data d = Room7Data.get(w);
        Map<Integer, List<RailwayData.AutoTrain>> by = Room7Ticker.byTerritory(w);
        say(s, "§6Territories: §f" + d.territories.size() + " §7(permissions " + (Room7Config.territoryPermissions ? "on" : "off") + ")");
        for (Room7Data.Territory t : d.territories)
            say(s, "§f" + t.name + " §7" + t.bounds() + " §f" + (t.dispatcher.isEmpty() ? "§cunstaffed" : t.dispatcher) + " §7permits " + t.permitted + " trains " + by.getOrDefault(t.id, Collections.emptyList()).size());
        say(s, "§7outside every territory: " + by.getOrDefault(0, Collections.emptyList()).size() + " trains - territory [list|selftest]");
    }

    // ---- #18 -----------------------------------------------------------------------------------------------------------
    static void priority(World w, ICommandSender s, String sub) {
        if (sub.equals("selftest")) {
            List<String> bad = new ArrayList<>();
            Room7Data x = new Room7Data();
            check(bad, Regulation.rank(w, x, Regulation.TClass.PASSENGER, 0) == 0, "policy OFF must rank nothing");
            x.activeMode = 1;
            check(bad, Regulation.rank(w, x, Regulation.TClass.PASSENGER, 0) > Regulation.rank(w, x, Regulation.TClass.FREIGHT, 0), "strict: passenger over freight");
            x.active[0] = 1; x.active[1] = 5;
            check(bad, Regulation.rank(w, x, Regulation.TClass.EMERGENCY, 0) > Regulation.rank(w, x, Regulation.TClass.PASSENGER, 9999), "emergency must always win");
            x.activeMode = 2;
            double f0 = Regulation.rank(w, x, Regulation.TClass.FREIGHT, 0), f10 = Regulation.rank(w, x, Regulation.TClass.FREIGHT, 600), f99 = Regulation.rank(w, x, Regulation.TClass.FREIGHT, 99999);
            check(bad, Math.abs(f10 - f0 - 2) < 1e-6 && Math.abs(f99 - f0 - 2) < 1e-6, "weighted: 10 min late = +2 levels, capped");
            x.activeMode = 1;
            check(bad, Regulation.rank(w, x, Regulation.TClass.FREIGHT, 99999) == Regulation.rank(w, x, Regulation.TClass.FREIGHT, 0), "strict ignores lateness");
            check(bad, !TilePrioritySelector.staged(new Room7Data()), "fresh policy shows staged");
            pass(s, "Traffic priority (off / strict / weighted, emergency first)", bad);
            return;
        }
        Room7Data d = Room7Data.get(w);
        say(s, "§6Policy in force: §f" + Regulation.MODES[d.activeMode] + " " + TileRegDesk.policy(d.active) + (d.policyBy.isEmpty() ? "" : " §7by " + d.policyBy) + " §7staged " + Regulation.MODES[d.stagedMode] + " " + TileRegDesk.policy(d.staged));
        say(s, "§7overtaking " + (d.overtake ? "on" : "off") + ", priority holds " + d.priorityHolds + " - priority [show|selftest]");
    }

    // ---- #20 -----------------------------------------------------------------------------------------------------------
    static void handover(World w, ICommandSender s, String sub) {
        if (sub.equals("selftest")) {
            List<String> bad = new ArrayList<>();
            Room7Data.Report r = new Room7Data.Report();
            for (int i = 0; i < 4; i++) r.read("Bob", i);
            check(bad, !r.readAll("bob"), "4 of 5 sections must not be enough");
            r.read("BOB", 4);
            check(bad, r.readAll("Bob"), "all sections read (case-insensitive)");
            check(bad, r.pending(), "new report pending");
            r.accepted = "Bob";
            check(bad, !r.pending(), "accepted report still pending");
            List<List<String>> rep = Room.shiftReport(w, null);
            check(bad, rep.size() == Room7Data.SECTIONS.length, "report sections " + rep.size());
            pass(s, "Handover (read-every-page rule, report sections: " + rep.get(0).size() + " faults, " + rep.get(3).size() + " disabled gear live)", bad);
            return;
        }
        Room7Data d = Room7Data.get(w);
        say(s, "§6Shift reports: §f" + d.reports.size());
        for (Room7Data.Report r : d.reports) {
            Room7Data.Territory t = d.territory(r.terr);
            say(s, "§f#" + r.id + " §7" + (t == null ? "?" : t.name) + " from " + (r.from.isEmpty() ? "(unstaffed)" : r.from) + " -> " + (r.withdrawn ? "withdrawn" : r.accepted.isEmpty() ? "§ePENDING" : r.accepted));
        }
        say(s, "§7handover [list|selftest]");
    }
}
