package com.dogpound.railmap.room7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.ConsoleControl;
import com.dogpound.railmap.auto.Disruptions;
import com.dogpound.railmap.auto.RailwayData;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.Permits;
import com.dogpound.railmap.server.StationData;
import com.dogpound.railmap.wire.IWiredGear;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * What the control room knows about a region (a dispatcher territory, or the whole network): its trains, line status,
 * disruptions, power, alarms - for the Regional Operations Wall (#11), the Partition Controller (#15) - and the shift
 * report a dispatcher hands over (#20): faults, held trains, permits, disabled gear, incidents.
 */
public final class Room {
    private Room() {}

    /** a region's picture right now */
    public static final class Region {
        public String name = "NETWORK", dispatcher = "";
        public int colour = 0x3A7BD5, trains, moving, held, late, incidents, powerFaults, gridNodes, alarms, unacked;
        public final Map<String, String> lines = new TreeMap<>();     // line -> GOOD SERVICE / MINOR DELAYS / SEVERE DELAYS / PART SUSPENDED / SUSPENDED
        public final List<String> notes = new ArrayList<>();
        public boolean pending;
    }

    static boolean in(Room7Data.Territory t, double x, double z) { return t == null || t.contains(x, z); }

    public static Region region(World w, Room7Data.Territory t) {
        Region r = new Region();
        Room7Data d = Room7Data.get(w);
        if (t != null) { r.name = t.name; r.dispatcher = t.dispatcher; r.colour = t.colour; r.pending = d.pendingFor(t.id) != null; }
        RailwayData data = RailwayData.get(w);
        int dim = w.provider.getDimension();
        List<Disruptions.Incident> inc = new ArrayList<>();
        for (Disruptions.Incident i : Disruptions.incidents(dim)) if (i.blocking() && in(t, i.x, i.z)) inc.add(i);
        r.incidents = inc.size();
        Map<String, Integer> worst = new HashMap<>(), heldBy = new HashMap<>(), count = new HashMap<>();
        for (RailwayData.AutoTrain a : data.trains().values()) {
            Locomotive l = Autopilot.find(w, a.loco);
            if (l == null || !in(t, l.getPosition().x, l.getPosition().z)) continue;
            r.trains++;
            Autopilot.Run run = Autopilot.run(a.loco);
            if (run != null && run.speedKmh > 1) r.moving++;
            int late = Regulation.late(w, a.loco);
            boolean held = Disruptions.isHeld(dim, a.loco) || ConsoleControl.held(dim, a.loco) || d.held.containsKey(a.loco) || d.cancelled.containsKey(a.loco);
            if (held) r.held++;
            if (late > Room7Config.lateS) r.late++;
            if (!a.line.isEmpty()) {
                count.merge(a.line, 1, Integer::sum);
                worst.merge(a.line, late, Math::max);
                if (Disruptions.isHeld(dim, a.loco)) heldBy.merge(a.line, 1, Integer::sum);
            }
        }
        // lines with a stop in the region
        StationData sd = StationData.get(w);
        for (RailwayData.Line ln : data.lines().values()) {
            boolean here = false;
            for (long s : ln.stations) { BlockPos p = BlockPos.fromLong(s); if (in(t, p.getX(), p.getZ())) { here = true; break; } }
            if (!here && !count.containsKey(ln.name)) continue;
            int n = count.getOrDefault(ln.name, 0), stuck = heldBy.getOrDefault(ln.name, 0), wl = worst.getOrDefault(ln.name, 0);
            String st = n == 0 ? "NO SERVICE" : stuck >= n ? "SUSPENDED" : stuck > 0 ? "PART SUSPENDED" : wl > 300 ? "SEVERE DELAYS" : wl > Room7Config.lateS ? "MINOR DELAYS" : "GOOD SERVICE";
            r.lines.put(ln.name, st);
        }
        // power: grid machines in the region
        GridData g = GridData.get(w);
        List<GridData.Net> nets = g.nets();
        for (Map.Entry<Long, GridData.Node> e : g.nodes().entrySet()) {
            BlockPos p = BlockPos.fromLong(e.getKey());
            if (!in(t, p.getX(), p.getZ())) continue;
            r.gridNodes++;
            GridData.Node n = e.getValue();
            boolean bad = n.burnt || n.breaker == 2 || n.hot || n.net >= 0 && n.net < nets.size() && !nets.get(n.net).problem.isEmpty();
            if (bad) r.powerFaults++;
        }
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) {
            if (!a.active && a.acked) continue;
            BlockPos p = BlockPos.fromLong(a.pos);
            if (a.pos != 0 && !in(t, p.getX(), p.getZ())) continue;
            if (a.pos == 0 && t != null) continue;
            r.alarms++;
            if (!a.acked) r.unacked++;
        }
        for (Disruptions.Incident i : inc) r.notes.add(i.kind + " " + i.what + " - " + i.phase.label + " (" + i.held.size() + " trains held)");
        return r;
    }

    public static String power(Region r) { return r.gridNodes == 0 ? "NO GRID" : r.powerFaults == 0 ? "POWER OK" : r.powerFaults + " POWER FAULTS"; }

    public static int lineColour(String s) {
        return switch (s) {
            case "GOOD SERVICE" -> 0x40D060;
            case "MINOR DELAYS" -> 0xF0C030;
            case "SEVERE DELAYS" -> 0xF07020;
            case "NO SERVICE" -> 0x808890;
            default -> 0xF03030;
        };
    }

    public static String code(String s) { int c = lineColour(s); return c == 0x40D060 ? "§a" : c == 0xF0C030 ? "§e" : c == 0xF07020 ? "§6" : c == 0x808890 ? "§7" : "§c"; }

    // ---- #20 shift report -------------------------------------------------------------------------------------------------
    public static List<List<String>> shiftReport(World w, Room7Data.Territory t) {
        List<List<String>> s = new ArrayList<>();
        for (int i = 0; i < Room7Data.SECTIONS.length; i++) s.add(new ArrayList<>());
        Room7Data d = Room7Data.get(w);
        int dim = w.provider.getDimension();
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) {
            if (!a.active && a.acked) continue;
            BlockPos p = BlockPos.fromLong(a.pos);
            if (a.pos != 0 && !in(t, p.getX(), p.getZ())) continue;
            s.get(0).add(a.sev + " " + a.text + (a.acked ? " (acked " + a.ackBy + ")" : " (UNACKED)") + (a.count > 1 ? " x" + a.count : ""));
        }
        RailwayData data = RailwayData.get(w);
        StationData sd = StationData.get(w);
        for (RailwayData.AutoTrain a : data.trains().values()) {
            Locomotive l = Autopilot.find(w, a.loco);
            if (l != null && !in(t, l.getPosition().x, l.getPosition().z)) continue;
            List<String> why = new ArrayList<>();
            if (d.held.containsKey(a.loco)) why.add("regulator HOLD (" + d.held.get(a.loco) + ")");
            if (d.cancelled.containsKey(a.loco)) why.add("CANCELLED (" + Regulation.who(d.cancelled.get(a.loco)) + ")");
            if (d.shortTurn.containsKey(a.loco)) why.add("short-turn pending");
            if (ConsoleControl.held(dim, a.loco)) why.add("console hold");
            if (Disruptions.isHeld(dim, a.loco)) why.add("incident hold");
            Autopilot.Run r = Autopilot.run(a.loco);
            if (why.isEmpty() && r != null && r.status != null && r.status.toUpperCase(Locale.ROOT).contains("HELD")) why.add(r.status);
            if (!why.isEmpty()) s.get(1).add(Regulation.label(a) + " (" + a.line + ") at " + (r == null ? "?" : r.dwelling ? Autopilot.nameOf(sd, r.dwellStation) : "line") + ": " + String.join(", ", why) + ", " + Regulation.late(w, a.loco) + " s late");
        }
        for (Permits.Permit p : Permits.get(w).live()) {
            BlockPos at = BlockPos.fromLong(p.equip != 0 ? p.equip : p.board);
            if (!in(t, at.getX(), at.getZ())) continue;
            s.get(2).add("PTW #" + p.id + " " + p.holder + ": " + p.what + " at " + at.getX() + "," + at.getZ());
        }
        for (TileEntity te : new ArrayList<>(w.loadedTileEntityList)) {
            if (!(te instanceof IWiredGear g) || te.isInvalid() || !in(t, te.getPos().getX(), te.getPos().getZ())) continue;
            if (te instanceof TileOpsWall ow && !ow.isMaster()) continue;            // wall tiles run off the controller tile
            if (g.term().burnt) s.get(3).add(g.wiredName() + ": BURNT OUT - screwdriver repair");
            else if (g.term().isolated) s.get(3).add(g.wiredName() + ": ISOLATED");
            else if (!g.term().powered()) s.get(3).add(g.wiredName() + ": no 12 V (" + g.term().what + ")");
            if (s.get(3).size() > 40) break;
        }
        GridData gd = GridData.get(w);
        for (Map.Entry<Long, GridData.Node> e : gd.nodes().entrySet()) {
            BlockPos p = BlockPos.fromLong(e.getKey());
            GridData.Node n = e.getValue();
            if (!in(t, p.getX(), p.getZ())) continue;
            if (n.burnt) s.get(3).add(n.kind + " " + p.getX() + "," + p.getZ() + ": BURNT " + n.burntWhy);
            else if (n.breaker == 2) s.get(3).add(n.kind + " " + p.getX() + "," + p.getZ() + ": TRIPPED");
            else if (n.breaker == 1) s.get(3).add(n.kind + " " + p.getX() + "," + p.getZ() + ": switched OPEN");
        }
        for (Disruptions.Incident i : Disruptions.incidents(dim)) if (in(t, i.x, i.z)) s.get(4).add("#" + i.id + " " + i.kind + " " + i.what + " - " + i.phase.label + ", " + i.held.size() + " trains held");
        for (int i = 0; i < Math.min(6, d.log.size()); i++) s.get(4).add("log: " + new ArrayList<>(d.log).get(i));
        return s;
    }
}
