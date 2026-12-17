package com.dogpound.railmap.fac11;

import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.Protection;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.industry.Station;
import com.dogpound.railmap.industry.TileIndustry;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * R3 (12-15): the Plant SCADA Hub's power-system pages - FREQUENCY (every island's Hz, df/dt, generation vs load, a
 * 2-minute 1 s trend), GENERATION (every unit: click = start / stop), PROTECTION (the protection event log: trips,
 * distance / differential, arc flashes, unit trips) and BLACK START (the restoration checklist, ticked from the live
 * plant, with the breakers and units to work it step by step - ENGINEER key).
 */
final class HubPower {
    private HubPower() {}

    static final int R = TileScadaHub.RANGE;

    /** the island the hub watches: the live AC network with the most rotating plant within range */
    static GridData.Net main(TileScadaHub h, GridData d) {
        GridData.Net best = null; int bn = -1;
        for (GridData.Net n : d.nets()) {
            if (n.level == null || !n.level.ac || !n.problem.isEmpty() || !near(h, n)) continue;
            int g = 0;                                                             // the biggest island in range: most generating
            for (long p : n.nodes) { GridData.Node x = d.nodes().get(p); if (x != null && x.kind.rotating() && x.feeding()) g += Math.max(1, x.kva); if (x != null && x.kind == GridKind.STATION && x.feeding()) g += 100000; }
            if (g > bn) { bn = g; best = n; }
        }
        return best;
    }

    static boolean near(TileScadaHub h, GridData.Net n) {
        double r2 = (double) R * R;
        for (long p : n.nodes) if (BlockPos.fromLong(p).distanceSq(h.getPos()) <= r2) return true;
        return false;
    }

    /** once a second: the trend */
    static void sample(TileScadaHub h) {
        GridData d = GridData.get(h.getWorld());
        GridData.Net n = main(h, d);
        h.hz1.add(n == null ? 0f : (float) (n.hzPu * n.level.hz));
        h.gen1.add(n == null ? 0f : (float) ((n.genW + n.hvdcW) / 1e6));
        h.load1.add(n == null ? 0f : (float) (n.pW / 1e6));
    }

    static void frequency(TileScadaHub h, Pg s) {
        GridData d = GridData.get(h.getWorld());
        GridData.Net m = main(h, d);
        int n = 0;
        for (GridData.Net x : d.nets()) {
            if (x.level == null || !x.level.ac || !near(h, x) || n >= 6) continue;
            n++;
            if (!x.problem.isEmpty()) { s.line("§8#" + x.id + " " + x.level.label + " DEAD - " + x.problem); continue; }
            double hz = x.hzPu * x.level.hz;
            String c = hz < 58.8 ? "§c" : hz < 59.7 || hz > 60.3 ? "§e" : "§a";
            s.line(c + "#" + x.id + " " + x.level.label + " §7" + com.dogpound.railmap.grid.Frequency.line(x));
        }
        if (n == 0) s.line("§8No AC network within " + R + " blocks");
        s.pen("Hz", Pg.GREEN, 56, 61, 59.5, h.hz1.get());
        double top = 1;
        for (float v : h.load1.get()) top = Math.max(top, v * 1.3);
        for (float v : h.gen1.get()) top = Math.max(top, v * 1.3);
        s.pen("GEN MW", Pg.CYAN, 0, top, Double.NaN, h.gen1.get());
        s.pen("LOAD MW", Pg.AMBER, 0, top, Double.NaN, h.load1.get());
        s.span("last 2 min (1 s) - " + (m == null ? "no island" : "island #" + m.id));
        s.line("§7UFLS: Auto Controllers shed REMOTE breakers below 59.1 Hz (non-essential first); IEDs with 81U trip their feeder. Units trip at 57 Hz.");
    }

    // ---- units -------------------------------------------------------------------------------------------------------
    static final class Unit {
        String label; int colour; String id; double mw, max; boolean online;
    }

    static List<Unit> units(TileScadaHub h) {
        List<Unit> l = new ArrayList<>();
        double r2 = (double) R * R;
        GridData d = GridData.get(h.getWorld());
        for (TileEntity t : new ArrayList<>(h.getWorld().loadedTileEntityList)) {
            if (t.getPos().distanceSq(h.getPos()) > r2) continue;
            if (t instanceof TileIndustry ti && ti.gridLive()) {
                Unit u = new Unit();
                u.id = "un:" + t.getPos().toLong();
                if (ti.station() != null) {
                    Station st = ti.station();
                    String[] w = st.line().split(" · ");
                    u.online = st.state == 3;
                    u.colour = st.state == 3 ? Pg.GREEN : st.state == 4 ? Pg.RED : st.state == 0 ? Pg.GREY : Pg.AMBER;
                    u.label = w[0].replace(" unit", "") + "/" + (w.length > 1 ? w[1].replace(" of ", "/") : "");
                } else {
                    u.online = ti.hvdc().on;
                    u.colour = ti.hvdc().on ? (ti.hvdc().pW > 0 ? Pg.PURPLE : Pg.AMBER) : Pg.GREY;
                    u.label = "HVDC " + (ti.hvdc().on ? "ON" : "BLOCKED") + String.format(Locale.ROOT, "/%.2f MW", ti.hvdc().pW / 1e6);
                }
                l.add(u);
            } else if (t instanceof TileGrid g && g.kind().rotating()) {
                GridData.Node n = d.node(t.getPos());
                if (n == null) continue;
                Unit u = new Unit();
                u.id = "un:" + t.getPos().toLong();
                u.online = n.feeding();
                boolean spin = n.speed > 0.9f;
                u.colour = n.feeding() ? Pg.GREEN : spin ? Pg.AMBER : Pg.GREY;
                u.label = g.kind().label.replace(" Generator", "") + "/" + (n.feeding() ? String.format(Locale.ROOT, "%.2f MW", Math.max(0, n.pm) * n.kva / 1000.0) : spin ? "RUNNING" : "STOPPED");
                l.add(u);
            }
        }
        return l;
    }

    static void generation(TileScadaHub h, Pg s) {
        List<Unit> us = units(h);
        GridData d = GridData.get(h.getWorld());
        GridData.Net m = main(h, d);
        s.line(String.format(Locale.ROOT, "§7%d units · island %s · click a unit to START / STOP it%s", us.size(),
                m == null ? "-" : String.format(Locale.ROOT, "%.2f Hz, gen %.2f MW, load %.2f MW", m.hzPu * m.level.hz, (m.genW + m.hvdcW) / 1e6, m.pW / 1e6), h.engineer() ? "" : " · §8ENGINEER key to operate"));
        int i = 0;
        for (Unit u : us) {
            if (i >= 12) break;
            s.box(1 + (i % 4) * 25, 2 + (i / 4) * 16, 23.5, 14, u.colour, u.label, u.id);
            i++;
        }
        double top = 1;
        for (float v : h.gen1.get()) top = Math.max(top, v * 1.3);
        s.pen("GEN MW", Pg.CYAN, 0, top, Double.NaN, h.gen1.get());
        s.pen("LOAD MW", Pg.AMBER, 0, top, Double.NaN, h.load1.get());
    }

    static void protection(TileScadaHub h, Pg s) {
        Deque<String> ev = Protection.events(h.getWorld());
        s.line("§7Protection events (trips, 21 distance / 87 differential, intertrips, arc flashes, unit trips), newest first");
        int n = 0;
        for (String e : ev) {
            if (n++ >= 18) break;
            String c = e.contains("ARC FLASH") ? "§6" : e.contains("NOTHING") || e.contains("FAILED") || e.contains("MIS-") ? "§c" : e.contains("TRIPPED") || e.contains("tripped") ? "§e" : "§7";
            s.line(c + e);
        }
        if (ev.isEmpty()) s.line("§8none since the server started");
        GridData d = GridData.get(h.getWorld());
        double r2 = (double) R * R;
        int t = 0;
        for (Map.Entry<Long, GridData.Node> e : d.nodes().entrySet())
            if (e.getValue().kind == GridKind.BREAKER && e.getValue().breaker == 2 && BlockPos.fromLong(e.getKey()).distanceSq(h.getPos()) <= r2) t++;
        s.line(t == 0 ? "§aNo breaker tripped in range" : "§c" + t + " breaker(s) TRIPPED in range - reset them at the breaker or on the BLACK START page");
    }

    // ---- black start -----------------------------------------------------------------------------------------------------
    static void blackStart(TileScadaHub h, Pg s) {
        GridData d = GridData.get(h.getWorld());
        double r2 = (double) R * R;
        List<Unit> us = units(h);
        boolean anyLive = false, bsRunning = false, bsOn = false, bigOn = false, auxOn = true, loadsOn = true;
        int auxN = 0, loadN = 0;
        for (GridData.Net n : d.nets()) if (n.level != null && n.level.ac && n.problem.isEmpty() && near(h, n) && n.intake) anyLive = true;
        List<long[]> brk = new ArrayList<>();                                   // {pos, stage, prio}
        List<BlockPos> stations = new ArrayList<>();                            // the plant this page restores: what is near the stations
        for (Map.Entry<Long, GridData.Node> e : d.nodes().entrySet()) if (e.getValue().kind == GridKind.STATION) stations.add(BlockPos.fromLong(e.getKey()));
        java.util.function.Predicate<BlockPos> plant = p -> { for (BlockPos q : stations) if (q.distanceSq(p) <= 48 * 48) return true; return false; };
        boolean feedersOpen = true;
        for (Map.Entry<Long, GridData.Node> e : d.nodes().entrySet()) {
            GridData.Node n = e.getValue();
            BlockPos ep = BlockPos.fromLong(e.getKey());
            if (ep.distanceSq(h.getPos()) > r2 || !plant.test(ep)) continue;
            boolean bsSet = n.kind == GridKind.DIESEL && n.kva >= 100 && n.lvl(com.dogpound.railmap.grid.Elec.Level.AC480) == com.dogpound.railmap.grid.Elec.Level.AC480;   // a 480 V black-start genset (not a little station-service set)
            if (bsSet && n.speed > 0.9f) bsRunning = true;
            if (bsSet && n.feeding()) bsOn = true;
            if (n.kind == GridKind.STATION && n.feeding()) bigOn = true;
            if (n.kind == GridKind.BREAKER) {
                int st = n.get("bstage", 0), pr = n.get("prio", 2);
                brk.add(new long[]{e.getKey(), st, pr});
                if (st == 1) { auxN++; if (n.breaker != 0) auxOn = false; }
                if (st >= 3 && st <= 4 || st == 0) { loadN++; if (n.breaker != 0) loadsOn = false; else feedersOpen = false; }
            }
        }
        for (TileEntity t : new ArrayList<>(h.getWorld().loadedTileEntityList))
            if (t instanceof TileIndustry ti && ti.station() != null && t.getPos().distanceSq(h.getPos()) <= r2 && ti.station().state >= 2 && ti.kind() == com.dogpound.railmap.industry.IndustryKind.HYDRO_STATION) bsRunning = true;
        for (TileEntity t : new ArrayList<>(h.getWorld().loadedTileEntityList))
            if (t instanceof TileIndustry ti && ti.station() != null && t.getPos().distanceSq(h.getPos()) <= r2 && ti.kind() == com.dogpound.railmap.industry.IndustryKind.HYDRO_STATION && ti.station().state == 3) bsOn = true;
        String[] steps = {
                (anyLive ? "§8-" : "§a✔") + " 1 Grid dead: confirm it, open what tripped (it all comes back in order)",
                (bsRunning ? "§a✔" : "§e▶") + " 2 Start the BLACK-START unit (diesel genset / hydro - they need no grid supply)",
                (bsOn ? "§a✔" : "§e▶") + " 3 Close its GCB onto the DEAD bus (it energises the auxiliary board)",
                (auxN == 0 ? "§8-" : auxOn ? "§a✔" : "§e▶") + " 4 Close the AUXILIARY breakers (stage 1) - coal / gas units get their 480 V fans and pumps",
                (bigOn ? "§a✔" : "§e▶") + " 5 Start the big units; they synchronise onto the island by themselves",
                (loadN == 0 ? "§8-" : loadsOn ? "§a✔" : "§e▶") + " 6 Pick up load a feeder at a time - critical, then essential, then the rest - watch the Hz"};
        // the checklist down the left of the mimic (ticked from the live plant), the units and breakers to work it on the right
        boolean[] done = {feedersOpen || bsOn || bigOn, bsRunning, bsOn, auxN > 0 && auxOn, bigOn, loadN > 0 && loadsOn};
        String[] short_ = {"1 DEAD - OPEN FDRS", "2 START BS UNIT", "3 BS GCB ON DEAD BUS", "4 AUX BOARD LIVE", "5 BIG UNITS ON", "6 LOADS CRIT>ESS>NON"};
        int next = -1;
        for (int k = 0; k < 6; k++) if (!done[k] && next < 0) next = k;
        for (int k = 0; k < 6; k++) s.box(1, 1 + k * 8.2, 30, 7.6, done[k] ? Pg.GREEN : k == next ? Pg.AMBER : Pg.GREY, (done[k] ? "OK " : k == next ? "> " : "") + short_[k], "noop");
        s.line(next < 0 ? "§a✔ Grid restored - every step done" : "§e▶ Next: " + steps[next].substring(steps[next].indexOf(' ', 3) + 1));
        if (!h.engineer()) s.line("§8Working it from here needs the ENGINEER key");
        us.removeIf(u -> !plant.test(BlockPos.fromLong(Long.parseLong(u.id.substring(3)))) && !u.label.startsWith("HVDC"));
        int i = 0;
        for (Unit u : us) { if (i >= 6) break; s.box(33 + (i % 3) * 22.3, 1 + (i / 3) * 10, 21.5, 9.4, u.colour, u.label, u.id); i++; }
        brk.sort(Comparator.comparingLong((long[] b) -> b[1] == 0 ? 3 : b[1]).thenComparingLong(b -> -b[2]));
        i = 0;
        for (long[] b : brk) {
            if (i >= 9) break;
            GridData.Node n = d.nodes().get(b[0]);
            String st = n.breaker == 0 ? "CLOSED" : n.breaker == 2 ? "TRIPPED" : "OPEN";
            String stg = b[1] == 1 ? "AUX" : b[1] == 2 ? "TX" : b[1] == 4 ? "TRAC" : b[1] == 5 ? "MAN" : new String[]{"CRIT", "ESS", "NON"}[(int) Math.max(0, Math.min(2, b[2]))];
            BlockPos bp = BlockPos.fromLong(b[0]);
            s.box(33 + (i % 3) * 22.3, 21 + (i / 3) * 9.6, 21.5, 9, n.breaker == 0 ? Pg.RED : n.breaker == 2 ? Pg.AMBER : Pg.GREEN, stg + " " + bp.getX() + "/" + st, "bk:" + b[0]);
            i++;
        }
        s.line("§8Breakers: RED = closed (live), GREEN = open, AMBER = tripped (click resets it first). Their key must be in REMOTE.");
    }

    // ---- operating from the hub -------------------------------------------------------------------------------------
    static String push(TileScadaHub h, String id, EntityPlayer p) {
        if (!h.engineer()) return "§cOperating the power system from the hub needs the ENGINEER key";
        long at = Long.parseLong(id.substring(3));
        BlockPos bp = BlockPos.fromLong(at);
        String who = (p == null ? "SCADA" : p.getName()) + " (SCADA hub)";
        TileEntity t = h.getWorld().getTileEntity(bp);
        String r;
        if (id.startsWith("un:")) {
            if (t instanceof TileIndustry ti) {
                boolean on = ti.station() != null ? ti.station().state >= 1 && ti.station().state <= 3 : ti.hvdc() != null && ti.hvdc().on;
                r = ti.controlPress(on ? "stop" : "start", p);
            } else if (t instanceof TileGrid g) {
                GridData.Node n = GridData.get(h.getWorld()).node(bp);
                boolean spin = n != null && n.speed > 0.9f;
                r = n != null && n.feeding() ? g.remote("stop", who) : spin ? g.remote("gcbclose", who) : g.remote("start", who);
            } else r = "§cUnit not loaded";
        } else {
            if (!(t instanceof TileGrid g)) return "§cBreaker not loaded";
            GridData.Node n = GridData.get(h.getWorld()).node(bp);
            r = n == null ? "gone" : n.breaker == 2 ? g.remote("reset", who) : n.breaker == 0 ? g.remote("open", who) : g.remote("close", who);
        }
        Protection.event(h.getWorld(), "SCADA " + id.substring(0, 2) + " " + bp.getX() + " " + bp.getY() + " " + bp.getZ() + ": " + (r == null ? "" : r.replaceAll("§.", "")) + " (" + who + ")");
        return r == null ? "" : r.startsWith("ok") ? "§a" + r : r;
    }
}
