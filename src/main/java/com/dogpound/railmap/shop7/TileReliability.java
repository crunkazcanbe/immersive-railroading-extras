package com.dogpound.railmap.shop7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.DepotTile;
import com.dogpound.railmap.depot.Diagnostics;
import com.dogpound.railmap.depot.FleetData;
import com.dogpound.railmap.depot.Jobs;
import com.dogpound.railmap.ops6.Alarms6;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.server.WearData;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Fleet Reliability Dashboard (batch 7 F #80): a wall of KPI screens over a console. Every 5 s it works the figures
 * out of the depot's records (Reliability): MDBF against the TARGET, defects, failure rate, availability, turnaround,
 * MTTR, component life and the bad actors, for the PERIOD and FLEET picked on the console. Under target in the period
 * (with at least one failure) it lights TARGET MISSED and raises a standing alarm; availability under 80 % too.
 * SCREEN opens the full report, PRINT writes it into a book. 12 V only - it is a computer and screens.
 */
public class TileReliability extends DepotTile implements PacketOps6.Screen {
    static final int[] TARGET = {500, 1000, 2000, 5000, 10000, -1};
    static final String[] TARGET_L = {"500", "1000", "2000", "5000", "10000", "CFG"};
    int fleetIdx;                         // 0 = all, else index into the fleet list + 1
    Reliability.Stats last;
    int refreshes;
    boolean recalc;

    @Override public String wiredName() { return "Fleet reliability dashboard"; }
    @Override public String gearState() {
        if (!powered()) return "NO 12 V";
        if (last == null) return "starting";
        return String.format(Locale.ROOT, "%s %s · MDBF %s · avail %.0f %% · %d failures · %d open jobs", last.fleet, last.period, last.mdbf < 0 ? "no failures" : Math.round(last.mdbf) + " km", last.availability, last.failures, last.openJobs);
    }
    @Override public void gearInfo(Map<String, Object> m) {
        if (last == null) return;
        m.put("fleet", last.fleet); m.put("period", last.period); m.put("mdbfKm", Math.round(last.mdbf)); m.put("availabilityPct", Math.round(last.availability));
        m.put("failures", last.failures); m.put("defects", last.defects); m.put("openJobs", last.openJobs); m.put("target", target());
    }

    int period() { return Math.floorMod(ctl.get("s_period"), 4); }
    int target() { int t = TARGET[Math.floorMod(ctl.get("s_target"), TARGET.length)]; return t < 0 ? Shop7Config.mdbfTargetKm : t; }

    String fleet() {
        if (fleetIdx <= 0 || last == null || fleetIdx > last.fleets.size()) return null;
        return last.fleets.get(fleetIdx - 1);
    }

    boolean belowTarget() { return last != null && last.failures > 0 && last.mdbf < target(); }

    void refresh() {
        last = Reliability.compute(world, period(), fleet());
        if (fleetIdx > last.fleets.size()) { fleetIdx = 0; last = Reliability.compute(world, period(), null); }
        refreshes++;
    }

    @Override
    protected String mechanical(String id, EntityPlayer who) {
        if (id.equals("s_period") || id.equals("s_target")) recalc = true;     // the knob turns (default), the figures follow next tick
        return null;
    }

    @Override
    protected String press(String id, EntityPlayer who) {
        switch (id) {
            case "fleetp", "fleetm" -> {
                if (last == null) refresh();
                int n = last.fleets.size() + 1;
                fleetIdx = Math.floorMod(fleetIdx + (id.equals("fleetp") ? 1 : -1), n);
                refresh();
                return "§7Fleet: " + (fleet() == null ? "ALL" : fleet());
            }
            case "refresh" -> { refresh(); return "§7Figures recalculated"; }
            case "print" -> { return print(who); }
            case "ack" -> { AlarmManager.get(world).clear("rel:" + pos.toLong()); AlarmManager.get(world).clear("rel:" + pos.toLong() + ":avail"); return "§7Alarms acknowledged"; }
            case "screen" -> { if (last == null) refresh(); PacketOps6.open(who, this, 0); return ""; }
            default -> { return null; }
        }
    }

    static String km(double v) { return v < 0 ? "--" : v >= 100000 ? String.format(Locale.ROOT, "%.0fk", v / 1000) : String.format(Locale.ROOT, "%.0f", v); }
    static String h(double v) { return v < 0 ? "--" : String.format(Locale.ROOT, "%.1f", v); }

    String print(EntityPlayer who) {
        if (last == null) refresh();
        Reliability.Stats s = last;
        List<String> l = new ArrayList<>(report(s));
        l.add(0, "FLEET RELIABILITY REPORT");
        l.add(1, DepotClock.stamp(world) + " " + s.fleet + " " + s.period);
        ItemStack b = Diagnostics.book("Reliability " + s.fleet + " " + s.period, "Reliability desk", l);
        world.spawnEntity(new EntityItem(world, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, b));
        return "§7Report printed";
    }

    List<String> report(Reliability.Stats s) {
        List<String> l = new ArrayList<>();
        l.add(String.format(Locale.ROOT, "Units %d, in service %d, failed %d", s.units, s.inService, s.failedNow));
        l.add(String.format(Locale.ROOT, "Km %.0f, failures %d, defects %d", s.km, s.failures, s.defects));
        l.add("MDBF " + km(s.mdbf) + " km (target " + target() + ")");
        l.add("MDBD " + km(s.mdbd) + " km");
        l.add(String.format(Locale.ROOT, "Rate %.2f /1000 km, availability %.0f %%", s.ratePer1000, s.availability));
        l.add("Turnaround " + h(s.tatHours) + " h, MTTR " + h(s.mttrHours) + " h, " + s.jobsDone + " cards done, " + s.openJobs + " open");
        l.add("-- DEFECTS BY PART --");
        for (WearData.Part p : WearData.Part.values()) l.add(p.label + ": " + s.defectsByPart[p.ordinal()] + (s.failedPart[p.ordinal()] > 0 ? " (" + s.failedPart[p.ordinal()] + " FAILED now)" : ""));
        l.add("-- COMPONENT LIFE (km) --");
        for (FleetData.Kind k : FleetData.Kind.values())
            l.add(k.label + ": " + (s.removedByKind[k.ordinal()] > 0 ? s.removedByKind[k.ordinal()] + " off, mean " + km(s.lifeByKind[k.ordinal()]) : "none off") + ", fitted avg " + km(s.fittedLife[k.ordinal()]));
        l.add("-- BAD ACTORS (fail / defects) --");
        for (String[] a : s.badActors) l.add(a[0] + ": " + a[1] + " / " + a[2]);
        return l;
    }

    @Override
    protected void work() {
        if (age % 100 != 13 && !recalc) return;
        recalc = false;
        if (!powered()) { put("pwr", false); return; }
        refresh();
        Reliability.Stats s = last;
        boolean miss = belowTarget(), avail = s.units > 0 && s.availability < 80;
        if (Alarms6.set(world, "rel:" + pos.toLong(), miss, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR,
                String.format(Locale.ROOT, "FLEET RELIABILITY BELOW TARGET: %s MDBF %s km < %d km (%s)", s.fleet, km(s.mdbf), target(), s.period), pos))
            Recorder.event(world, "Reliability: " + s.fleet + " MDBF " + km(s.mdbf) + " km under the " + target() + " km target");
        Alarms6.set(world, "rel:" + pos.toLong() + ":avail", avail, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "FLEET AVAILABILITY LOW: %s %.0f %%", s.fleet, s.availability), pos);
        put("pwr", true); put("upd", refreshes % 2 == 0);
        put("tgtok", !miss); put("tgtbad", miss); put("availbad", avail); put("openhi", s.openJobs > 10);
        put("g_avail", (int) Math.round(s.availability));
        put("g_mdbf", s.mdbf < 0 ? 200 : (int) Math.round(Math.min(200, s.mdbf * 100 / target())));
        put("g_open", Math.min(50, s.openJobs));
        put("g_rate", (int) Math.round(Math.min(100, s.ratePer1000 * 10)));
        for (WearData.Part p : WearData.Part.values()) {
            int open = 0;
            for (FleetData.Job j : FleetData.get(world).openJobs(null)) if (j.kind == Jobs.REPAIR && j.part == p.ordinal()) open++;
            put("p" + p.ordinal(), s.failedPart[p.ordinal()] > 0 ? 1 : open > 0 ? 2 : 0);
        }
        text("mdbf", km(s.mdbf)); text("mdbd", km(s.mdbd)); text("rate", String.format(Locale.ROOT, "%.2f", s.ratePer1000));
        text("avail", String.format(Locale.ROOT, "%.0f", s.availability)); text("tat", h(s.tatHours)); text("mttr", h(s.mttrHours));
        text("nfail", String.valueOf(s.failures)); text("ndef", String.valueOf(s.defects)); text("nopen", String.valueOf(s.openJobs));
        text("units", s.inService + "/" + s.units); text("kmrun", km(s.km));
        text("fleet", cut(s.fleet.toUpperCase(Locale.ROOT), 18)); text("period", s.period); text("target", String.valueOf(target()));
        text("worst", s.badActors.isEmpty() ? "NO BAD ACTORS" : cut(("WORST " + s.badActors.get(0)[0]).toUpperCase(Locale.ROOT), 26));
        int topPart = -1, topN = 0;
        for (int p = 0; p < s.defectsByPart.length; p++) if (s.defectsByPart[p] > topN) { topN = s.defectsByPart[p]; topPart = p; }
        text("toppart", topPart < 0 ? "NO DEFECTS" : ("TOP DEFECT " + Reliability.part(topPart) + " " + topN));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        if (last == null) refresh();
        Reliability.Stats s = last;
        Scr sc = new Scr("Fleet Reliability - " + s.fleet + " - " + s.period, belowTarget() ? "§cBELOW TARGET" : "§aON TARGET", page, "SUMMARY", "COMPONENTS", "BAD ACTORS", "TURNAROUND", "FAILURES");
        switch (page) {
            case 1 -> {
                int top = 1;
                for (int k : s.defectsByPart) top = Math.max(top, k);
                for (WearData.Part pt : WearData.Part.values())
                    sc.bar("DEFECTS " + pt.label.toUpperCase(Locale.ROOT), s.defectsByPart[pt.ordinal()], top, s.failedPart[pt.ordinal()] > 0 ? Scr.RED : Scr.AMBER,
                            s.defectsByPart[pt.ordinal()] + " cards" + (s.failedPart[pt.ordinal()] > 0 ? ", " + s.failedPart[pt.ordinal()] + " FAILED now" : ""));
                for (FleetData.Kind k : FleetData.Kind.values())
                    sc.line(String.format(Locale.ROOT, "§7%-20s §f%s", k.label, s.removedByKind[k.ordinal()] > 0
                            ? s.removedByKind[k.ordinal()] + " off: mean " + km(s.lifeByKind[k.ordinal()]) + " km (" + km(s.minLife[k.ordinal()]) + "-" + km(s.maxLife[k.ordinal()]) + ")  §7fitted avg §f" + km(s.fittedLife[k.ordinal()]) + " km"
                            : "none off  §7fitted avg §f" + km(s.fittedLife[k.ordinal()]) + " km"));
            }
            case 2 -> {
                if (s.badActors.isEmpty()) sc.line("§aNo failures or defects in the period");
                int top = 1;
                for (String[] a : s.badActors) top = Math.max(top, Integer.parseInt(a[1]) * 3 + Integer.parseInt(a[2]));
                for (String[] a : s.badActors) sc.bar(a[0], Integer.parseInt(a[1]) * 3 + Integer.parseInt(a[2]), top, Integer.parseInt(a[1]) > 0 ? Scr.RED : Scr.AMBER, a[1] + " failures, " + a[2] + " defects");
                sc.line("§8Score = failures x 3 + defects");
            }
            case 3 -> {
                double top = 1;
                for (double v : s.tatByKind) top = Math.max(top, v);
                for (int k = 0; k < Jobs.KINDS.length; k++) sc.bar(Jobs.KINDS[k], s.tatByKind[k], top, Scr.BLUE, s.nByKind[k] > 0 ? h(s.tatByKind[k]) + " h avg, " + s.nByKind[k] + " cards" : "none");
                sc.line("§7All cards: turnaround §f" + h(s.tatHours) + " h§7, MTTR (work started -> done) §f" + h(s.mttrHours) + " h§7, open §f" + s.openJobs);
            }
            case 4 -> { if (s.recent.isEmpty()) sc.line("§aNo failures in service in the period"); for (String r : s.recent) sc.line("§c" + r); }
            default -> {
                sc.bar("MDBF vs TARGET", s.mdbf < 0 ? 2 : Math.min(2, s.mdbf / target()), 2, belowTarget() ? Scr.RED : Scr.GREEN, s.mdbf < 0 ? "no failures" : km(s.mdbf) + " km / " + target());
                sc.bar("AVAILABILITY", s.availability, 100, s.availability < 80 ? Scr.RED : Scr.GREEN, String.format(Locale.ROOT, "%.0f %% (%d / %d)", s.availability, s.inService, s.units));
                sc.bar("FAILURE RATE", Math.min(5, s.ratePer1000), 5, s.ratePer1000 > 1 ? Scr.AMBER : Scr.GREEN, String.format(Locale.ROOT, "%.2f per 1000 km", s.ratePer1000));
                sc.line(String.format(Locale.ROOT, "§7Km run §f%s§7, failures in service §f%d§7, defects §f%d§7, MDBD §f%s km", km(s.km), s.failures, s.defects, km(s.mdbd)));
                sc.line("§7Turnaround §f" + h(s.tatHours) + " h§7, MTTR §f" + h(s.mttrHours) + " h§7, open job cards §f" + s.openJobs);
                sc.line("§7Fleets: §f" + (s.fleets.isEmpty() ? "none yet" : String.join(", ", s.fleets)));
                for (int k = 0; k < 4; k++) sc.button("per" + k, Reliability.PERIOD[k], k == period() ? Scr.BLUE : Scr.GREY);
                sc.button("fleetm", "< FLEET", Scr.GREY).button("fleetp", "FLEET >", Scr.GREY).button("refresh", "REFRESH", Scr.GREEN).button("print", "PRINT", Scr.BLUE);
            }
        }
        return sc.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("per") && a.length() == 4) { ctl.set("s_period", a.charAt(3) - '0'); refresh(); controlsChanged(); return "§7Period " + Reliability.PERIOD[period()]; }
        return com.dogpound.railmap.controls.IControlled.operate(this, a, p);
    }

    @Override protected void saveExtra(NBTTagCompound t) { t.setInteger("fleet", fleetIdx); t.setInteger("ref", refreshes); }
    @Override protected void loadExtra(NBTTagCompound t) { fleetIdx = t.getInteger("fleet"); refreshes = t.getInteger("ref"); }
}
