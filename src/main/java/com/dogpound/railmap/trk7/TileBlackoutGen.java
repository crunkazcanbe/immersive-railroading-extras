package com.dogpound.railmap.trk7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.safety.SafetyTicker;
import com.dogpound.railmap.safety.TileRadioMast;
import com.dogpound.railmap.safety.TileSignalBattery;
import com.dogpound.railmap.signal.SignalRegistry;
import com.dogpound.railmap.signal.TileSignalMast;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Blackout and Recovery Scenario Generator (batch 7 K #118): the training officer's exercise desk. GENERATE draws a
 * random combination of real failures inside its zone (the faults enabled on the FAULT selectors, as many as the
 * DIFFICULTY says), START injects them into the live railway - each through the real code path, so the real alarms,
 * screens and repairs follow - and the clock runs while the operator recovers:
 * <ul>
 *   <li>FAILED TRANSFORMER - a grid transformer burns out (TileGrid.burnOut: smoke, alarm, dead network downstream);
 *       recovered when it has been repaired (screwdriver);</li>
 *   <li>DEAD SIGNAL BATTERY - a signal battery cabinet found flat with its charger failed (low-voltage disconnect, the
 *       gear it backs goes dark when its mains goes); recovered when the charger is repaired and the string has
 *       recharged past its disconnect (or, with no cabinet in the zone, a signal's 12 V electronics fail);</li>
 *   <li>BROKEN RADIO LINK - a radio mast's electronics fail (off air: trains lose their link); recovered when it is back
 *       on air;</li>
 *   <li>OVERLOADED FEEDER - the busiest closed breaker in the zone takes a rising extra demand (cold-load pickup) the
 *       grid solve really carries; the operator must shed it (open the breaker) before protection trips it, then
 *       restore it (close again) - a protection trip costs points.</li>
 * </ul>
 * The exercise is graded when every fault is recovered or the time (Trk7Config.scenarioMinutes) runs out: points for
 * each fault by how fast it was recovered, less for trips, nothing for one left broken; A-F grade, kept with the last
 * results and written to the recorder. ABORT puts everything back exactly as it was. Off unless the EXERCISE key is ON
 * (and Trk7Config.scenarioAllowed). 12 V control plus a 120 / 240 V supply.
 */
public class TileBlackoutGen extends P7Tile {
    static final String[] KIND = {"FAILED TRANSFORMER", "DEAD SIGNAL BATTERY", "BROKEN RADIO LINK", "OVERLOADED FEEDER"};
    static final String[] SHORT = {"TX", "BATT", "RADIO", "FEEDER"};
    static final int[] RADIUS = {128, 64, 256, 512};

    static final class Fault {
        int kind; long pos; long at, fixedAt = -1, shedAt = -1; boolean tripped, mastFallback; double extraW; String what = "";
        NBTTagCompound write() { NBTTagCompound t = new NBTTagCompound(); t.setInteger("k", kind); t.setLong("p", pos); t.setLong("at", at); t.setLong("fx", fixedAt); t.setLong("sh", shedAt); t.setBoolean("tr", tripped); t.setBoolean("mf", mastFallback); t.setDouble("w", extraW); t.setString("w2", what); return t; }
        static Fault read(NBTTagCompound t) { Fault f = new Fault(); f.kind = t.getInteger("k"); f.pos = t.getLong("p"); f.at = t.getLong("at"); f.fixedAt = t.getLong("fx"); f.shedAt = t.getLong("sh"); f.tripped = t.getBoolean("tr"); f.mastFallback = t.getBoolean("mf"); f.extraW = t.getDouble("w"); f.what = t.getString("w2"); return f; }
    }

    /** the drawn combination (kinds), before START */
    final List<Integer> plan = new ArrayList<>();
    final List<Fault> faults = new ArrayList<>();
    boolean running;
    long startAt;
    int lastScore = -1;
    String lastGrade = "";
    final Deque<String> results = new ArrayDeque<>();

    public TileBlackoutGen() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Scenario generator " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : running ? "EXERCISE RUNNING " + fixedCount() + "/" + faults.size() + " recovered, " + elapsed() / 60 + " min" : lastGrade.isEmpty() ? "ready" : "last exercise: grade " + lastGrade + " (" + lastScore + ")"; }
    @Override public int wiredLamp() { return !live() ? 3 : running ? 2 : 1; }

    boolean exKey() { return ctl.get("k_ex") == 1; }
    int radius() { return RADIUS[Math.floorMod(ctl.get("s_rad"), RADIUS.length)]; }
    int difficulty() { return 1 + Math.floorMod(ctl.get("s_diff"), 4); }
    boolean enabled(int k) { return ctl.get("s_f" + k) == 0 && (k != 0 || Trk7Config.scenarioBurnsTransformer); }   // selectors start ON
    long elapsed() { return running ? (world.getTotalWorldTime() - startAt) / 20 : 0; }
    int fixedCount() { int n = 0; for (Fault f : faults) if (f.fixedAt >= 0) n++; return n; }
    boolean in(BlockPos p) { return p.distanceSq(pos) <= (double) radius() * radius(); }

    // ---- scoring (static for the self-test) -------------------------------------------------------------------------
    /** points for one fault out of `each`: full within 2 min, falling to a quarter at the time limit; 0 if never; trips -40 % */
    static double points(double each, long secsToFix, boolean fixed, boolean tripped, long limitS) {
        if (!fixed) return 0;
        double t = Math.max(0, secsToFix - 120) / (double) Math.max(1, limitS - 120);
        double p = each * Math.max(0.25, 1 - 0.75 * Math.min(1, t));
        return tripped ? p * 0.6 : p;
    }

    static String grade(int score) { return score >= 90 ? "A" : score >= 75 ? "B" : score >= 60 ? "C" : score >= 45 ? "D" : "F"; }

    // ---- picking targets --------------------------------------------------------------------------------------------
    <T extends TileEntity> List<T> zone(Class<T> k) { return Trk7.near(world, pos, radius(), k); }

    TileGrid pickTransformer() {
        List<TileGrid> l = new ArrayList<>();
        for (TileGrid g : zone(TileGrid.class)) if ((g.kind() == GridKind.TRANSFORMER || g.kind() == GridKind.TRACTION) && !g.isBurnt()) l.add(g);
        return l.isEmpty() ? null : l.get(world.rand.nextInt(l.size()));
    }

    TileGrid pickFeeder() {
        GridData d = GridData.get(world);
        TileGrid best = null; double amps = -1;
        for (TileGrid g : zone(TileGrid.class)) {
            if (g.kind() != GridKind.BREAKER || g.breakerState() != 0 || g.isBurnt()) continue;
            GridData.Node n = d.node(g.getPos());
            if (n != null && n.amps > amps) { amps = n.amps; best = g; }
        }
        return best;
    }

    /** which of the enabled faults can be made in this zone (and why not) */
    List<String> feasibility(List<Integer> ok) {
        List<String> why = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            if (!enabled(k)) continue;
            boolean can = switch (k) {
                case 0 -> pickTransformer() != null;
                case 1 -> !zone(TileSignalBattery.class).isEmpty() || anyMast();
                case 2 -> anyRadio();
                default -> pickFeeder() != null;
            };
            if (can) ok.add(k); else why.add(KIND[k] + ": " + new String[]{"no transformer in the zone", "no signal battery cabinet or signal", "no radio mast on air", "no closed grid breaker"}[k]);
        }
        return why;
    }

    boolean anyMast() { for (TileSignalMast m : SignalRegistry.masts(world.provider.getDimension())) if (!m.isInvalid() && in(m.getPos()) && !m.term().burnt) return true; return false; }
    boolean anyRadio() { for (TileRadioMast m : SafetyTicker.radioMasts(world)) if (!m.isInvalid() && in(m.getPos()) && m.healthy()) return true; return false; }

    // ---- inject / check / undo --------------------------------------------------------------------------------------
    Fault inject(int k) {
        Fault f = new Fault(); f.kind = k; f.at = world.getTotalWorldTime();
        switch (k) {
            case 0 -> {
                TileGrid g = pickTransformer(); if (g == null) return null;
                f.pos = g.getPos().toLong(); f.what = g.kind().label + " " + xyz(g.getPos());
                TileGrid.burnOut(world, g.getPos(), "EXERCISE: winding failure (scenario generator " + at() + ")");
            }
            case 1 -> {
                List<TileSignalBattery> bs = zone(TileSignalBattery.class);
                if (!bs.isEmpty()) {
                    TileSignalBattery b = bs.get(world.rand.nextInt(bs.size()));
                    f.pos = b.getPos().toLong(); f.what = "signal battery cabinet " + xyz(b.getPos());
                    b.scenarioFlat(); b.term().burnt = true; b.gearChanged();
                } else {
                    for (TileSignalMast m : SignalRegistry.masts(world.provider.getDimension()))
                        if (!m.isInvalid() && in(m.getPos()) && !m.term().burnt) { f.pos = m.getPos().toLong(); f.mastFallback = true; f.what = m.wiredName() + " " + xyz(m.getPos()); m.term().burnt = true; m.gearChanged(); break; }
                    if (f.pos == 0) return null;
                }
            }
            case 2 -> {
                List<TileRadioMast> ms = new ArrayList<>();
                for (TileRadioMast m : SafetyTicker.radioMasts(world)) if (!m.isInvalid() && in(m.getPos()) && m.healthy()) ms.add(m);
                if (ms.isEmpty()) return null;
                TileRadioMast m = ms.get(world.rand.nextInt(ms.size()));
                f.pos = m.getPos().toLong(); f.what = "radio mast " + m.cell() + " " + xyz(m.getPos());
                m.term().burnt = true; m.gearChanged();
            }
            default -> {
                TileGrid g = pickFeeder(); if (g == null) return null;
                f.pos = g.getPos().toLong(); f.what = "feeder breaker " + xyz(g.getPos()); f.extraW = 50_000;
            }
        }
        return f;
    }

    /** is this fault recovered now? (also tracks the feeder's shed / trip) */
    boolean recovered(Fault f) {
        BlockPos p = BlockPos.fromLong(f.pos);
        if (!world.isBlockLoaded(p)) return false;
        TileEntity t = world.getTileEntity(p);
        switch (f.kind) {
            case 0: return t instanceof TileGrid g && !g.isBurnt();
            case 1:
                if (f.mastFallback) return t instanceof TileSignalMast m && !m.term().burnt;
                return t instanceof TileSignalBattery b && !b.term().burnt && !b.flat();
            case 2: return t instanceof TileRadioMast m && m.healthy();
            default: {
                if (!(t instanceof TileGrid g)) return false;
                byte s = g.breakerState();
                if (f.shedAt < 0 && s != 0) {
                    f.shedAt = world.getTotalWorldTime(); f.tripped = s == 2;
                    event("FEEDER " + (f.tripped ? "TRIPPED by protection" : "SHED by the operator") + " after " + (f.shedAt - f.at) / 20 + " s");
                }
                return f.shedAt >= 0 && s == 0;
            }
        }
    }

    void undo(Fault f) {
        BlockPos p = BlockPos.fromLong(f.pos);
        if (!world.isBlockLoaded(p)) return;
        TileEntity t = world.getTileEntity(p);
        switch (f.kind) {
            case 0 -> { if (t instanceof TileGrid g && g.isBurnt()) g.repair(); }
            case 1 -> {
                if (t instanceof TileSignalBattery b) { b.term().burnt = false; b.scenarioRestore(); b.gearChanged(); }
                else if (t instanceof TileSignalMast m) { m.term().burnt = false; m.gearChanged(); }
            }
            case 2 -> { if (t instanceof TileRadioMast m) { m.term().burnt = false; m.gearChanged(); } }
            default -> { }
        }
    }

    static String xyz(BlockPos p) { return p.getX() + "," + p.getY() + "," + p.getZ(); }

    void finish(String why) {
        long limit = Trk7Config.scenarioMinutes * 60L;
        double each = 100.0 / Math.max(1, faults.size()), score = 0;
        StringBuilder b = new StringBuilder();
        for (Fault f : faults) {
            boolean fixed = f.fixedAt >= 0;
            double pts = points(each, fixed ? (f.fixedAt - f.at) / 20 : limit, fixed, f.tripped, limit);
            score += pts;
            b.append(String.format(Locale.ROOT, " %s %s %.0f/%.0f;", SHORT[f.kind], fixed ? (f.fixedAt - f.at) / 20 + "s" + (f.tripped ? " TRIP" : "") : "NOT RECOVERED", pts, each));
        }
        lastScore = (int) Math.round(score);
        lastGrade = grade(lastScore);
        running = false;
        String line = String.format(Locale.ROOT, "%s GRADE %s (%d) - %s:%s", com.dogpound.railmap.depot.DepotClock.hhmm(world), lastGrade, lastScore, why, b);
        results.addFirst(line);
        while (results.size() > 8) results.removeLast();
        event("EXERCISE GRADED " + lastGrade + " (" + lastScore + " / 100) - " + why);
        AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":graded", AlarmManager.Cat.CONSOLE, AlarmManager.Sev.INFO, "EXERCISE COMPLETE at " + at() + ": grade " + lastGrade + " (" + lastScore + ")", pos, false);
        PackSounds.play(world, pos, "alarm.recorder", 0.8f, 1f);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": if (p != null) PacketOps6.open(p, this, 0); return "";
            case "generate": {
                String l = lockedOut(p); if (l != null) return l;
                if (running) return "§7Exercise running";
                List<Integer> ok = new ArrayList<>();
                List<String> why = feasibility(ok);
                if (ok.isEmpty()) return "§cNothing to fail in a " + radius() + " m zone: " + String.join("; ", why);
                Collections.shuffle(ok, world.rand);
                plan.clear(); plan.addAll(ok.subList(0, Math.min(difficulty(), ok.size())));
                StringBuilder s = new StringBuilder();
                for (int k : plan) s.append(SHORT[k]).append(' ');
                note("GENERATED: " + s.toString().trim() + (why.isEmpty() ? "" : " (not possible here: " + String.join("; ", why) + ")"));
                return "§eScenario drawn: " + s.toString().trim() + " - turn the EXERCISE key and START";
            }
            case "start": {
                String l = lockedOut(p); if (l != null) return l;
                if (!Trk7Config.scenarioAllowed) return "§cScenarios are switched off (config irextras_trk7 scenarioAllowed)";
                if (!exKey()) return "§eEXERCISE key OFF - the training officer's key arms the generator";
                if (running) return "§7Exercise already running";
                if (plan.isEmpty()) return "§cGENERATE a scenario first";
                faults.clear();
                for (int k : plan) { Fault f = inject(k); if (f != null) { faults.add(f); event("INJECTED " + KIND[k] + ": " + f.what); } }
                if (faults.isEmpty()) return "§cNone of the drawn faults could be made any more - GENERATE again";
                running = true; startAt = world.getTotalWorldTime(); plan.clear();
                PackSounds.play(world, pos, "alarm.klaxon", 0.6f, 1f);
                return "§cEXERCISE STARTED - " + faults.size() + " failures in the zone. Recover the railway!";
            }
            case "abort": {
                if (!running) return "§7No exercise running";
                for (Fault f : faults) undo(f);
                running = false;
                event("EXERCISE ABORTED by " + who(p) + " - every injected fault put back");
                faults.clear();
                return "§eAborted - everything restored";
            }
            case "grade": { if (!running) return "§7No exercise running"; finish("ended early by " + who(p)); return "§aGraded: " + lastGrade + " (" + lastScore + ")"; }
            default: return null;
        }
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 13) return;
        mainsTick(80);
        if (running) {
            GridData d = GridData.get(world);
            for (Fault f : faults) {
                if (f.fixedAt >= 0) continue;
                if (f.kind == 3 && f.shedAt < 0) {                    // the rising cold-load demand on the feeder
                    GridData.Node n = d.node(BlockPos.fromLong(f.pos));
                    if (n != null && n.breaker == 0) { f.extraW = Math.min(4_000_000, f.extraW * 1.12 + 20_000); n.extW += f.extraW; }
                }
                if (recovered(f)) { f.fixedAt = world.getTotalWorldTime(); event("RECOVERED " + KIND[f.kind] + " (" + f.what + ") in " + (f.fixedAt - f.at) / 20 + " s"); PackSounds.play(world, pos, "ui.beep_ok", 0.8f, 1f); }
            }
            if (fixedCount() == faults.size()) finish("every fault recovered");
            else if (elapsed() >= Trk7Config.scenarioMinutes * 60L) finish("time up");
        }
        standing("ex", running, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.INFO, "EXERCISE IN PROGRESS - scenario generator " + at() + " (" + radius() + " m zone)");
        boolean on = powered();
        put("pwr", on); put("sup", on && mains.ok); put("arm", on && exKey()); put("run", on && running); put("plan", on && !plan.isEmpty());
        for (int k = 0; k < 4; k++) {
            Fault f = null; for (Fault x : faults) if (x.kind == k) f = x;
            put("f" + k + "r", on && running && f != null && f.fixedAt < 0);
            put("f" + k + "g", on && f != null && f.fixedAt >= 0);
            put("f" + k + "p", on && !running && plan.contains(k));
            put("f" + k + "e", on && enabled(k));
        }
        put("gA", on && !running && lastGrade.equals("A")); put("gF", on && !running && (lastGrade.equals("F") || lastGrade.equals("D")));
        put("timeg", running ? (int) Math.min(100, elapsed() * 100 / (Trk7Config.scenarioMinutes * 60L)) : 0);
        put("recg", faults.isEmpty() ? 0 : fixedCount() * 100 / faults.size());
        long el = elapsed();
        text("clock", String.format(Locale.ROOT, "%02d:%02d", el / 60, el % 60));
        text("score", lastScore < 0 ? "--" : String.valueOf(lastScore));
        text("grade", lastGrade.isEmpty() ? "-" : lastGrade);
        text("line", running ? fixedCount() + "/" + faults.size() + " RECOVERED" : !plan.isEmpty() ? "DRAWN: " + planText() : lastGrade.isEmpty() ? "READY" : "LAST GRADE " + lastGrade);
    }

    String planText() { StringBuilder s = new StringBuilder(); for (int k : plan) s.append(SHORT[k]).append(' '); return s.toString().trim(); }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Blackout & Recovery Scenario Generator " + at(), !powered() ? "§cNO 12 V" : !mains.ok ? "§cNO SUPPLY" : running ? "§cEXERCISE" : "§aREADY", page, "EXERCISE", "RESULTS", "LOG");
        switch (page) {
            case 1 -> {
                for (String r : results) s.line("§f" + r);
                if (results.isEmpty()) s.line("§8No exercises graded yet");
                s.line("§7Scoring: each fault an equal share of 100 - full marks within 2 min, falling to a quarter at " + Trk7Config.scenarioMinutes + " min; a protection trip on the feeder costs 40 %; a fault left broken scores 0. A ≥ 90, B ≥ 75, C ≥ 60, D ≥ 45.");
            }
            case 2 -> logPage(s);
            default -> {
                s.line("§7Zone §f" + radius() + " m§7, difficulty §f" + difficulty() + " fault(s)§7, time limit §f" + Trk7Config.scenarioMinutes + " min§7, exercise key §f" + (exKey() ? "ON" : "OFF"));
                if (running) {
                    s.bar("TIME", elapsed(), Trk7Config.scenarioMinutes * 60.0, 0xC08010, String.format(Locale.ROOT, "%d:%02d of %d min", elapsed() / 60, elapsed() % 60, Trk7Config.scenarioMinutes));
                    for (Fault f : faults) {
                        String st = f.fixedAt >= 0 ? "§a✔ RECOVERED in " + (f.fixedAt - f.at) / 20 + " s" : f.kind == 3 && f.shedAt >= 0 ? "§e" + (f.tripped ? "TRIPPED" : "SHED") + " - now restore it" : "§c✖ OPEN";
                        s.line("§f" + KIND[f.kind] + " §7" + f.what + "  " + st + (f.kind == 3 && f.shedAt < 0 ? String.format(Locale.ROOT, " §7(+%.0f kW demand)", f.extraW / 1000) : ""));
                    }
                    s.button("grade", "GRADE NOW", Scr.BLUE).button("abort", "ABORT + RESTORE", Scr.RED);
                } else {
                    s.line(plan.isEmpty() ? "§8No scenario drawn - GENERATE" : "§eDrawn: §f" + planText());
                    for (int k = 0; k < 4; k++) s.line((enabled(k) ? "§a● " : "§8○ ") + KIND[k]);
                    if (!lastGrade.isEmpty()) s.line("§7Last exercise: §f" + lastGrade + " (" + lastScore + ")");
                    s.button("generate", "GENERATE", Scr.AMBER).button("start", "START", Scr.RED);
                }
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) {
        t.setBoolean("run", running); t.setLong("start", startAt); t.setInteger("score", lastScore); t.setString("grade", lastGrade);
        int[] pl = new int[plan.size()]; for (int i = 0; i < pl.length; i++) pl[i] = plan.get(i); t.setIntArray("plan", pl);
        NBTTagList fl = new NBTTagList(); for (Fault f : faults) fl.appendTag(f.write()); t.setTag("faults", fl);
        t.setString("results", String.join("\n", results)); t.setString("log", String.join("\n", log));
    }
    @Override protected void restore(NBTTagCompound t) {
        running = t.getBoolean("run"); startAt = t.getLong("start"); lastScore = t.hasKey("score") ? t.getInteger("score") : -1; lastGrade = t.getString("grade");
        plan.clear(); for (int k : t.getIntArray("plan")) plan.add(k);
        faults.clear(); NBTTagList fl = t.getTagList("faults", 10); for (int i = 0; i < fl.tagCount(); i++) faults.add(Fault.read(fl.getCompoundTagAt(i)));
        results.clear(); for (String s : t.getString("results").split("\n")) if (!s.isEmpty()) results.addLast(s);
        log.clear(); for (String s : t.getString("log").split("\n")) if (!s.isEmpty()) log.addLast(s);
    }
}
