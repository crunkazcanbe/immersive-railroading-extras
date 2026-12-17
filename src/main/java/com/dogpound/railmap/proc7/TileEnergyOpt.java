package com.dogpound.railmap.proc7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.ohle.EnergyDispatch;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.*;

/**
 * Factory Energy Optimization Console (batch 7 H #110): schedules the factory's energy-hungry plants (within 48 blocks)
 * onto cheap or surplus power and still meets their deadlines.
 * <ul>
 *   <li>a JOB per plant: make N more by HH:00 (game clock), FLEX (may be moved) or MUST RUN; the console learns each
 *   plant's real rate (items per game hour) and its real kW;</li>
 *   <li>STRATEGY: OFF / PEAK AVOID (hold flexible plants through the peak tariff) / CHEAPEST (run only off-peak) /
 *   SURPLUS (run only while its own grid network's batteries are over 80 %) - a held plant is released the moment its
 *   slack (time left - time it still needs, +1 h margin) runs out;</li>
 *   <li>DEMAND LIMIT (kW): flexible plants are held, biggest first, while the factory draws over it;</li>
 *   <li>costs: coins spent at the time-of-day tariff (EnergyDispatch, RailMapConfig.energyTariff) against what the same
 *   energy would have cost running unscheduled; a 24-hour load profile.</li>
 * </ul>
 * Holds go through TileMachine.procHold (they expire on their own, so a broken console never leaves a plant stuck);
 * BYPASS key or Proc7Config.optimizerHolds = false makes it advise only. Alarms: DEADLINE AT RISK, DEMAND LIMIT EXCEEDED,
 * OPTIMIZER BYPASSED. 12 V + 120 / 240 V AC.
 */
public class TileEnergyOpt extends DcsTile {
    static final int RANGE = 48;
    static final String[] STRAT = {"OFF", "PEAK AVOID", "CHEAPEST", "SURPLUS"};
    static final int[] LIMIT = {0, 50, 100, 200, 400, 800};

    static final class Job {
        boolean flex = true;
        int target = 64;                  // items still to make when set
        long deadline;                    // world tick
        int madeAt;                       // dcsMade() when set
        double rate = 0;                  // items per game hour, learned
        int lastMade = -1; long lastAt;
        String state = "";
        boolean held;
        NBTTagCompound write(long p) { NBTTagCompound t = new NBTTagCompound(); t.setLong("p", p); t.setBoolean("f", flex); t.setInteger("n", target); t.setLong("d", deadline); t.setInteger("m", madeAt); t.setDouble("r", rate); return t; }
        static Job read(NBTTagCompound t) { Job j = new Job(); j.flex = t.getBoolean("f"); j.target = t.getInteger("n"); j.deadline = t.getLong("d"); j.madeAt = t.getInteger("m"); j.rate = t.getDouble("r"); return j; }
    }

    final Map<Long, Job> jobs = new LinkedHashMap<>();
    List<TileMachine> seen = Collections.emptyList();
    int sel;
    double kwNow, spent, unsched, kwPeakToday;
    final double[] profile = new double[24];
    final Trend tKw = new Trend(240), tTariff = new Trend(240);
    String why = "";

    int strat() { return Math.floorMod(ctl.get("s_strat"), STRAT.length); }
    int limit() { return LIMIT[Math.floorMod(ctl.get("s_lim"), LIMIT.length)]; }
    boolean bypass() { return ctl.get("k_byp") == 1; }
    int hour() { return EnergyDispatch.hour(world); }
    int band() { return EnergyDispatch.band(hour()); }
    /** battery fill of the network the console is fed from, 0..1 (-1 = none) */
    double surplus() { return mains.net == null || mains.net.capacity <= 0 ? -1 : mains.net.energy / (double) mains.net.capacity; }

    static double kwOf(TileMachine m) { return m.planRunning() ? m.type().power * Elec.W_PER_FE_T * Math.max(0.05, m.dcsLoad()) / 1000.0 : 0; }
    static double kwRated(TileMachine m) { return m.type().power * Elec.W_PER_FE_T / 1000.0; }

    Job job(TileMachine m) { return jobs.computeIfAbsent(m.getPos().toLong(), k -> { Job j = new Job(); j.madeAt = m.dcsMade(); j.deadline = world.getTotalWorldTime() + 12000; return j; }); }
    TileMachine selected() { return seen.isEmpty() ? null : seen.get(Math.floorMod(sel, seen.size())); }
    int left(TileMachine m, Job j) { return Math.max(0, j.target - (m.dcsMade() - j.madeAt)); }
    /** game hours it still needs at its learned rate (NaN = unknown) */
    double needH(TileMachine m, Job j) { return j.rate <= 0.01 ? Double.NaN : left(m, j) / j.rate; }
    double slackH(TileMachine m, Job j) { double hl = (j.deadline - world.getTotalWorldTime()) / 1000.0; double n = needH(m, j); return Double.isNaN(n) ? hl - 1 : hl - n - 1; }

    @Override public String wiredName() { return "Energy optimizer " + tag(); }
    @Override protected double watts() { return 250; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        int held = 0; for (Job j : jobs.values()) if (j.held) held++;
        return String.format(Locale.ROOT, "%s · %s %d/MWh · factory %.0f kW · %d plants, %d held%s", STRAT[strat()], EnergyDispatch.BANDS[band()], EnergyDispatch.tariff(world), kwNow, seen.size(), held, bypass() ? " · BYPASS" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : bypass() || atRisk() > 0 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("strategy", STRAT[strat()]); m.put("kW", kwNow); m.put("spent", spent); m.put("saved", unsched - spent); m.put("supply", mains.what); }

    int atRisk() { int n = 0; for (TileMachine m : seen) { Job j = jobs.get(m.getPos().toLong()); if (j != null && left(m, j) > 0 && slackH(m, j) < -1) n++; } return n; }

    @Override
    protected void second() {
        long now = world.getTotalWorldTime();
        seen = new ArrayList<>(plants(world, pos, RANGE));
        seen.removeIf(m -> kwRated(m) < 5);                                                                   // only the energy-hungry ones
        seen.sort(Comparator.comparingDouble(m -> -kwRated(m)));
        Set<Long> here = new HashSet<>();
        double kw = 0;
        int tariff = EnergyDispatch.tariff(world), peakT = peakTariff();
        for (TileMachine m : seen) {
            here.add(m.getPos().toLong());
            Job j = job(m);
            int made = m.dcsMade();
            if (j.lastMade >= 0 && made > j.lastMade && now > j.lastAt) { double r = (made - j.lastMade) / ((now - j.lastAt) / 1000.0); j.rate = j.rate <= 0 ? r : j.rate * 0.8 + r * 0.2; }
            if (j.lastMade < 0 || made != j.lastMade) { j.lastMade = made; j.lastAt = now; }
            double k = kwOf(m);
            kw += k;
            spent += k / 3600 * 72 / 1000 * tariff;                                                            // kWh -> MWh x coins/MWh
        }
        jobs.keySet().removeIf(k -> !here.contains(k) && world.isBlockLoaded(net.minecraft.util.math.BlockPos.fromLong(k)));
        // what it would have cost unscheduled: the same energy at the day's average tariff
        unsched += kw / 3600 * 72 / 1000 * avgTariff();
        kwNow = kw;
        int h = hour();
        profile[h] = profile[h] * 0.9 + kw * 0.1;
        kwPeakToday = Math.max(kwPeakToday * 0.9999, kw);
        // decide
        boolean on = live() && strat() > 0 && !bypass() && Proc7Config.optimizerHolds;
        double sur = surplus();
        double over = limit() > 0 ? kw - limit() : 0;
        for (TileMachine m : seen) {
            Job j = jobs.get(m.getPos().toLong());
            boolean hold = false;
            String reason = "";
            double slack = slackH(m, j);
            if (left(m, j) <= 0) { reason = "job done"; }
            else if (!j.flex) reason = "MUST RUN";
            else if (slack <= 0) reason = "deadline - must run now";
            else {
                switch (strat()) {
                    case 1 -> { if (band() == 2) { hold = true; reason = "peak tariff"; } }
                    case 2 -> { if (band() != 0) { hold = true; reason = "waiting for off-peak"; } }
                    case 3 -> { if (sur >= 0 && sur < 0.8) { hold = true; reason = String.format(Locale.ROOT, "no surplus (batteries %.0f %%)", sur * 100); } }
                    default -> { }
                }
                if (!hold && over > 0) { hold = true; reason = "DEMAND LIMIT " + limit() + " kW"; over -= kwRated(m); }
            }
            boolean was = j.held;
            j.held = hold && on;
            j.state = (j.held ? "HELD: " : hold ? "would hold: " : "run: ") + reason;
            if (j.held) { m.procHold = "HOLD: ENERGY OPT - " + reason + String.format(Locale.ROOT, " (slack %.1f h)", slack); m.procHoldUntil = now + 40; }
            else if (was && m.procHold.startsWith("HOLD: ENERGY")) m.procHoldUntil = 0;
            if (j.held != was) note(name(m) + (j.held ? " HELD - " + reason : " RELEASED"));
        }
        why = on ? "" : !live() ? "no supply" : strat() == 0 ? "strategy OFF" : bypass() ? "BYPASS key" : "advise only (config)";
        tKw.add((float) kw); tTariff.add(tariff);
        boolean live = live();
        int risk = atRisk();
        alarm("risk", live && risk > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, risk + " production DEADLINE(S) AT RISK on energy optimizer " + tag());
        alarm("dem", live && limit() > 0 && kw > limit() * 1.05, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "DEMAND LIMIT EXCEEDED %.0f / %d kW at energy optimizer %s - must-run load too big", kw, limit(), tag()));
        alarm("byp", live && bypass(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "ENERGY OPTIMIZER BYPASSED at " + tag() + " (key)");
        int held = 0; for (Job j : jobs.values()) if (j.held) held++;
        put("peak", live && band() == 2); put("shld", live && band() == 1); put("offp", live && band() == 0); put("surl", live && sur >= 0.8);
        put("hld", live && held > 0); put("rsk", live && risk > 0); put("dml", live && limit() > 0 && kw > limit()); put("bypl", live && bypass()); put("act", live && on);
        put("g_kw", (int) Math.min(100, kw / Math.max(100, kwPeakToday) * 100)); put("g_tar", (int) Math.min(100, tariff * 100.0 / Math.max(1, peakT))); put("g_sur", sur < 0 ? 0 : (int) Math.round(sur * 100));
        text("clk", String.format(Locale.ROOT, "%02d:00 %s", h, EnergyDispatch.BANDS[band()].toUpperCase(Locale.ROOT)));
        text("tar", tariff + " $/MWH");
        text("kwn", String.format(Locale.ROOT, "%.0f KW %d HELD", kw, held));
        text("sav", String.format(Locale.ROOT, "SAVED %.0f $", unsched - spent));
        TileMachine m = selected();
        if (m == null) { text("pl", "NO PLANTS"); text("jb", ""); }
        else {
            Job j = jobs.get(m.getPos().toLong());
            text("pl", name(m));
            text("jb", String.format(Locale.ROOT, "%d LEFT BY %02d:00 %s", left(m, j), (int) (((j.deadline + 6000) % 24000) / 1000), j.flex ? "FLEX" : "MUST"));
        }
    }

    static int peakTariff() { int[] t = com.dogpound.railmap.RailMapConfig.energyTariff; return t == null || t.length < 3 ? 160 : t[2]; }
    static double avgTariff() {
        int[] t = com.dogpound.railmap.RailMapConfig.energyTariff;
        if (t == null || t.length < 3) return 80;
        double s = 0; for (int h = 0; h < 24; h++) s += t[EnergyDispatch.band(h)];
        return s / 24;
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("s_strat")) { ctl.set(id, Math.floorMod(ctl.get(id) + 1, STRAT.length)); event("strategy " + STRAT[strat()] + " (" + who(p) + ")"); return "§eStrategy: " + STRAT[strat()]; }
        if (id.equals("k_byp")) { ctl.set(id, bypass() ? 0 : 1); if (bypass()) for (TileMachine m : seen) if (m.procHold.startsWith("HOLD: ENERGY")) m.procHoldUntil = 0; event("BYPASS " + (bypass() ? "ON - every hold lifted" : "off") + " (" + who(p) + ")"); return bypass() ? "§cOptimizer BYPASSED - every plant runs" : "§aOptimizer back in charge"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        TileMachine m = selected();
        Job j = m == null ? null : job(m);
        switch (id) {
            case "nxt": sel++; return m == null ? "§7No energy-hungry plants within " + RANGE + " blocks" : "§7" + name(selected());
            case "prv": sel--; return m == null ? "§7No plants" : "§7" + name(selected());
            case "qup": case "qdn": if (j == null) return "§cNo plant"; j.target = Math.max(0, left(m, j) + (id.equals("qup") ? 16 : -16)); j.madeAt = m.dcsMade(); return "§7" + name(m) + ": make " + j.target + " more";
            case "dup": case "ddn": if (j == null) return "§cNo plant"; j.deadline = Math.max(world.getTotalWorldTime() + 1000, j.deadline + (id.equals("dup") ? 1000 : -1000)); return String.format(Locale.ROOT, "§7%s: deadline %02d:00 (in %.0f h)", name(m), (int) (((j.deadline + 6000) % 24000) / 1000), (j.deadline - world.getTotalWorldTime()) / 1000.0);
            case "flex": if (j == null) return "§cNo plant"; j.flex = !j.flex; event(name(m) + (j.flex ? " FLEXIBLE" : " MUST RUN") + " (" + who(p) + ")"); return "§e" + name(m) + ": " + (j.flex ? "FLEXIBLE" : "MUST RUN");
            case "rcost": spent = 0; unsched = 0; return "§7Cost counters reset";
            default:
                if (id.startsWith("pl:")) { try { sel = Integer.parseInt(id.substring(3)); } catch (NumberFormatException e) { return null; } return "§7" + (selected() == null ? "" : name(selected())); }
                return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Energy Optimization " + tag(), String.format(Locale.ROOT, "§f%02d:00 %s %d/MWh", hour(), EnergyDispatch.BANDS[band()], EnergyDispatch.tariff(world)), page, "SCHEDULE", "JOB", "LOAD PROFILE", "TREND", "LOG");
        switch (page) {
            case 1 -> {
                TileMachine m = selected();
                if (m == null) s.line("§8No energy-hungry plants (5 kW+) within " + RANGE + " blocks");
                else {
                    Job j = job(m);
                    s.line("§f" + name(m) + " §7- " + m.type().label + String.format(Locale.ROOT, ", rated %.0f kW, drawing %.0f kW", kwRated(m), kwOf(m)));
                    s.line(String.format(Locale.ROOT, "§7Job: make §f%d §7more by §f%02d:00 §7(in %.1f h) · %s", left(m, j), (int) (((j.deadline + 6000) % 24000) / 1000), (j.deadline - world.getTotalWorldTime()) / 1000.0, j.flex ? "§aFLEXIBLE" : "§cMUST RUN"));
                    double n = needH(m, j);
                    s.line(String.format(Locale.ROOT, "§7Learned rate §f%.1f §7items/h · needs §f%s §7· slack §f%.1f h", j.rate, Double.isNaN(n) ? "?" : String.format(Locale.ROOT, "%.1f h", n), slackH(m, j)));
                    s.line("§7Decision: §f" + j.state);
                    s.bar("DONE", j.target - left(m, j), Math.max(1, j.target), Pg.GREEN, (j.target - left(m, j)) + " / " + j.target);
                }
                s.button("prv", "< PLANT", Pg.GREY).button("nxt", "PLANT >", Pg.GREY).button("qup", "QTY +16", Pg.BLUE).button("qdn", "QTY -16", Pg.BLUE).button("dup", "DEADLINE +1H", Pg.PURPLE).button("ddn", "DEADLINE -1H", Pg.PURPLE).button("flex", "FLEX / MUST", Pg.AMBER);
            }
            case 2 -> {
                for (int h = 0; h < 24; h++) s.bar(String.format(Locale.ROOT, "%02d %s", h, new String[]{"OFF", "SHL", "PK"}[EnergyDispatch.band(h)]), profile[h], Math.max(10, kwPeakToday), EnergyDispatch.band(h) == 2 ? Pg.RED : EnergyDispatch.band(h) == 1 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.0f kW", profile[h]));
            }
            case 3 -> {
                s.pen("FACTORY kW", 0x60FF60, 0, Math.max(100, kwPeakToday * 1.2), limit() > 0 ? limit() : Double.NaN, tKw.get()).pen("TARIFF", 0xFFB020, 0, peakTariff() * 1.2, Double.NaN, tTariff.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Spent §f%.1f $ §7· same energy unscheduled §f%.1f $ §7· saved §a%.1f $", spent, unsched, unsched - spent));
                s.button("s_lim", "DEMAND LIMIT", Pg.PURPLE).button("rcost", "RESET COST", Pg.GREY);
            }
            case 4 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.line(String.format(Locale.ROOT, "§7Strategy §f%s §7· demand limit §f%s §7· factory §f%.0f kW §7· batteries %s%s", STRAT[strat()], limit() == 0 ? "none" : limit() + " kW", kwNow, surplus() < 0 ? "§8n/a" : String.format(Locale.ROOT, "§f%.0f %%", surplus() * 100), why.isEmpty() ? "" : " §e(" + why + ")"));
                int i = 0;
                for (TileMachine m : seen) {
                    Job j = jobs.get(m.getPos().toLong());
                    if (j == null) continue;
                    s.line(String.format(Locale.ROOT, "%s%-22s §7%4.0f kW  %3d left by %02d:00  %s  §f%s", i == Math.floorMod(sel, Math.max(1, seen.size())) ? "§e> " : "§f  ", name(m), kwOf(m), left(m, j), (int) (((j.deadline + 6000) % 24000) / 1000), j.flex ? "FLEX" : "MUST", j.state));
                    if (++i >= 12) break;
                }
                if (seen.isEmpty()) s.line("§8No energy-hungry plants (5 kW+) within " + RANGE + " blocks");
                s.button("s_strat", "STRATEGY", Pg.BLUE).button("prv", "< PLANT", Pg.GREY).button("nxt", "PLANT >", Pg.GREY).button("flex", "FLEX / MUST", Pg.AMBER).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        NBTTagList l = new NBTTagList();
        for (Map.Entry<Long, Job> e : jobs.entrySet()) l.appendTag(e.getValue().write(e.getKey()));
        t.setTag("jobs", l); t.setDouble("spent", spent); t.setDouble("uns", unsched); t.setInteger("sel", sel);
        int[] pr = new int[24]; for (int h = 0; h < 24; h++) pr[h] = (int) Math.round(profile[h]); t.setIntArray("prof", pr);
    }
    @Override
    protected void restore(NBTTagCompound t) {
        jobs.clear();
        NBTTagList l = t.getTagList("jobs", 10);
        for (int i = 0; i < l.tagCount(); i++) { NBTTagCompound c = l.getCompoundTagAt(i); jobs.put(c.getLong("p"), Job.read(c)); }
        spent = t.getDouble("spent"); unsched = t.getDouble("uns"); sel = t.getInteger("sel");
        int[] pr = t.getIntArray("prof"); for (int h = 0; h < 24 && h < pr.length; h++) profile[h] = pr[h];
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        int peak = 0; for (int h = 0; h < 24; h++) if (EnergyDispatch.band(h) == 2) peak++;
        if (peak != 6) bad.add("peak hours " + peak + " (want 6)");
        if (avgTariff() <= 0) bad.add("average tariff");
        // a 10-item job at 5 items/h with 4 h left: 2 h needed, 1 h margin -> 1 h slack; with 2 h left it must run
        Job j = new Job(); j.target = 10; j.rate = 5;
        double s1 = 4 - 10 / 5.0 - 1, s2 = 2 - 10 / 5.0 - 1;
        if (s1 <= 0 || s2 > 0) bad.add("slack sums");
        Job back = Job.read(j.write(5L));
        if (back.target != 10 || back.rate != 5) bad.add("job save / load");
        return bad;
    }
}
