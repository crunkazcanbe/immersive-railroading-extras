package com.dogpound.railmap.big7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.api.Transport;
import com.dogpound.railmap.auto.Disruptions;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.safety.Chaos;
import com.dogpound.railmap.safety.SafetyData;
import com.dogpound.railmap.safety.TileFaultLab;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.storage.WorldInfo;

import java.util.*;

/**
 * Physical Scenario Selector Desk (batch 7 #112): eight big labelled challenge buttons, each starting a REAL exercise
 * through the systems the railway already has:
 * <ol>
 *   <li>BLACKOUT - the Fault Lab's chaos SUBSTATION TRIP (a loaded breaker in the lab zone trips);</li>
 *   <li>BLOCKED TUNNEL - incident control closes the line around the TARGET (Disruptions hold): trains stop short;</li>
 *   <li>SEVERE WEATHER - a thunderstorm for the exercise time (lightning trips unprotected lines, rain, adhesion);</li>
 *   <li>FREIGHT DISRUPTION - the freight yard at TARGET is closed: freight trains held, FREIGHT alarm standing;</li>
 *   <li>COMMS PARTITION, 6 TUNNEL FIRE, 7 FIBRE CUT, 8 PIS LOSS - the matching Fault Lab chaos scenarios.</li>
 * </ol>
 * Chaos scenarios need a linked Fault Lab console in TEST MODE (Signal Wrench it onto LAB). Holds need a TARGET (wrench
 * any block on the line onto TGT). The EXERCISE key arms the desk; DURATION and RADIUS set the exercise. While it runs
 * the desk counts every new alarm and how fast the operators acknowledge them, and the trains held; at the end (time
 * up, END, or the chaos run finishing) it releases everything it did, grades the response and writes the report.
 */
public class TileScenarioDesk extends P7Tile {
    static final String[] NAME = {"BLACKOUT", "BLOCKED TUNNEL", "SEVERE WEATHER", "FREIGHT DISRUPTION", "COMMS PARTITION", "TUNNEL FIRE", "FIBRE CUT", "PIS LOSS"};
    /** the Fault Lab chaos scenario behind each button (-1 = run by the desk itself) */
    static final int[] CHAOS = {0, -1, -1, -1, 1, 4, 3, 6};
    static final int[] DUR_MIN = {2, 5, 10, 20};
    static final int[] RADIUS = {32, 64, 128};

    long lab = Long.MIN_VALUE, tgt = Long.MIN_VALUE;
    int running = -1;
    long start, end;
    boolean ourStorm;
    final Set<Integer> before = new HashSet<>();
    final Map<Integer, Long> ackSecs = new HashMap<>();
    int peakHeld;
    final List<String> report = new ArrayList<>();
    String lastGrade = "";

    public TileScenarioDesk() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Scenario desk " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "supply: " + mains.what : running >= 0 ? "EXERCISE " + NAME[running] + " " + left() + " s left" : "ready" + (lastGrade.isEmpty() ? "" : " - last grade " + lastGrade); }

    int left() { return running < 0 ? 0 : (int) Math.max(0, (end - world.getTotalWorldTime()) / 20); }
    int radius() { return RADIUS[Math.min(2, ctl.get("s_rad"))]; }
    boolean labReady() { SafetyData d = SafetyData.get(world); return lab != Long.MIN_VALUE && d.testMode && d.labPos == lab; }
    String holdKey() { return "b7exercise:" + pos.toLong(); }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.equals("lab")) {
            if (!(world.getTileEntity(pick) instanceof TileFaultLab)) return "§cLAB links to a Fault Lab console";
            lab = pick.toLong(); event("LAB linked to the Fault Lab at " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who)); controlsChanged();
            return "§aFault Lab linked - put it in TEST MODE to run chaos exercises";
        }
        if (control.equals("tgt")) { tgt = pick.toLong(); event("TARGET set to " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who)); controlsChanged(); return "§aExercise target set"; }
        return null;
    }

    String begin(int i, EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (ctl.get("k_arm") != 1) return "§eTurn the EXERCISE key to ARMED first";
        if (running >= 0) return "§c" + NAME[running] + " is running - END it first";
        String r;
        if (CHAOS[i] >= 0) {
            if (!labReady()) return lab == Long.MIN_VALUE ? "§cLink a Fault Lab console onto LAB (Signal Wrench)" : "§cThe linked Fault Lab is not in TEST MODE";
            r = Chaos.start(world, BlockPos.fromLong(lab), SafetyData.get(world).labRadius, ctl.get("s_guard") == 0, CHAOS[i], "scenario desk / " + who(p));
            if (!Chaos.running(world)) return r;
        } else if (i == 2) {
            if (!Big7Config.weatherExercise) return "§cSevere weather exercises are switched off (irextras_big7.cfg)";
            WorldInfo wi = world.getWorldInfo();
            ourStorm = !wi.isThundering();
            int t = DUR_MIN[ctl.get("s_dur")] * 1200;
            wi.setRaining(true); wi.setRainTime(t); wi.setThundering(true); wi.setThunderTime(t); wi.setCleanWeatherTime(0);
            r = "§6Severe weather: thunderstorm for " + DUR_MIN[ctl.get("s_dur")] + " min";
        } else {
            if (tgt == Long.MIN_VALUE) return "§cSet a TARGET first: Signal Wrench a block on the line, click TGT";
            BlockPos t = BlockPos.fromLong(tgt);
            Disruptions.Incident in = Disruptions.hold(world, holdKey(), "EXERCISE " + NAME[i], t.getX() + 0.5, t.getY(), t.getZ() + 0.5, radius());
            if (in == null) return "§cIncident control (disruptionRecovery) is switched off";
            r = "§6" + NAME[i] + ": line closed " + radius() + " m around " + t.getX() + " " + t.getZ();
        }
        running = i; start = world.getTotalWorldTime(); end = start + DUR_MIN[ctl.get("s_dur")] * 1200L;
        before.clear(); ackSecs.clear(); peakHeld = 0; report.clear();
        for (AlarmManager.Alarm a : AlarmManager.get(world).all()) before.add(a.id);
        report.add("EXERCISE " + NAME[i] + " " + Recorder.clock(world, start) + " by " + who(p));
        event("EXERCISE " + NAME[i] + " STARTED by " + who(p) + " (" + DUR_MIN[ctl.get("s_dur")] + " min)");
        PackSounds.play(world, pos, "alarm.annunciator", 1f, 0.8f);
        return r;
    }

    void finish(String why) {
        if (running < 0) return;
        int i = running;
        if (CHAOS[i] >= 0) { if (Chaos.running(world)) Chaos.abort(world, "scenario desk"); report.addAll(Chaos.lastReport(world)); }
        else if (i == 2) { if (ourStorm) { WorldInfo wi = world.getWorldInfo(); wi.setThundering(false); wi.setRaining(false); wi.setCleanWeatherTime(6000); } }
        else Disruptions.release(world, holdKey(), "exercise over");
        int newA = 0, acked = 0; long sum = 0;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all()) if (!before.contains(a.id)) { newA++; if (a.acked) acked++; }
        for (long s : ackSecs.values()) sum += s;
        double avg = ackSecs.isEmpty() ? 0 : sum / (double) ackSecs.size();
        lastGrade = grade(newA, acked, avg);
        report.add(String.format(Locale.ROOT, "END (%s) after %d s: %d new alarms, %d acknowledged, mean ack %.0f s, peak %d trains held - GRADE %s",
                why, (world.getTotalWorldTime() - start) / 20, newA, acked, avg, peakHeld, lastGrade));
        running = -1;
        event("EXERCISE " + NAME[i] + " ENDED (" + why + ") - grade " + lastGrade);
        controlsChanged();
    }

    /** A: everything acknowledged inside 30 s on average ... F: alarms left standing unanswered */
    static String grade(int raised, int acked, double avgAckS) {
        if (raised == 0) return "N/A";
        double score = 100 - (raised - acked) * 100.0 / raised * 0.6 - Math.min(40, avgAckS / 3);
        return score >= 90 ? "A" : score >= 75 ? "B" : score >= 60 ? "C" : score >= 45 ? "D" : "F";
    }

    @Override
    protected void serverTick() {
        if (age % 20 == 6) mainsTick(live() ? 150 : 0);
        if (running >= 0 && age % 20 == 0) {
            long now = world.getTotalWorldTime();
            for (AlarmManager.Alarm a : AlarmManager.get(world).all())
                if (!before.contains(a.id) && a.acked && !ackSecs.containsKey(a.id)) ackSecs.put(a.id, Math.max(0, (now - a.first) / 20));
            if (tgt != Long.MIN_VALUE) {
                BlockPos t = BlockPos.fromLong(tgt);
                int held = 0;
                for (Transport.Vehicle v : Transport.vehicles(world)) if (v.speedKmh < 1 && t.distanceSq(v.x, v.y, v.z) < (radius() + 100.0) * (radius() + 100.0)) held++;
                peakHeld = Math.max(peakHeld, held);
            }
            if (!live()) finish("desk lost power");
            else if (CHAOS[running] >= 0 && !Chaos.running(world)) finish("chaos run complete");
            else if (now >= end) finish("time up");
        }
        if (age % 10 != 1) return;
        boolean on = live();
        for (int i = 0; i < 8; i++) put("w" + (i + 1), !on ? 0 : running == i ? 1 : CHAOS[i] >= 0 ? labReady() ? 2 : 0 : i == 2 || tgt != Long.MIN_VALUE ? 2 : 0);
        int newA = 0;
        if (running >= 0) for (AlarmManager.Alarm a : AlarmManager.get(world).all()) if (!before.contains(a.id) && a.active) newA++;
        put("pwr", powered()); put("sup", on); put("l_lab", on && labReady()); put("l_tgt", on && tgt != Long.MIN_VALUE); put("run", on && running >= 0);
        put("arm", on && ctl.get("k_arm") == 1); put("alm", on && newA > 0);
        put("g_alm", on ? newA : 0); put("g_held", on ? peakHeld : 0);
        text("d_scn", on ? running >= 0 ? NAME[running] : "NO EXERCISE" : "");
        text("d_time", on && running >= 0 ? String.format(Locale.ROOT, "%02d:%02d", left() / 60, left() % 60) : on ? DUR_MIN[ctl.get("s_dur")] + " MIN" : "");
        text("d_grade", on ? lastGrade.isEmpty() ? "-" : "GRADE " + lastGrade : "");
        standing("frt", on && running == 3, AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MAJOR, "EXERCISE: freight yard closed at " + (tgt == Long.MIN_VALUE ? "-" : BlockPos.fromLong(tgt).getX() + "," + BlockPos.fromLong(tgt).getZ()));
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.length() == 2 && id.charAt(0) == 'c' && Character.isDigit(id.charAt(1))) {
            int i = id.charAt(1) - '1';
            return i < 0 || i >= 8 ? null : begin(i, p);
        }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "end": if (running < 0) return "§7No exercise running"; finish("ended by " + who(p)); return "§aExercise ended - grade " + lastGrade;
            case "lab": return "§7Signal Wrench a Fault Lab console, then click LAB";
            case "tgt": return "§7Signal Wrench any block on the line, then click TGT";
            case "s_dur": case "s_rad": if (running >= 0) return "§eLocked while the exercise runs"; return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Scenario Selector Desk " + at(), !live() ? "§cDEAD" : running >= 0 ? "§6RUNNING " + left() + " s" : "§aREADY", page, "EXERCISES", "REPORT", "LOG");
        switch (page) {
            case 1 -> { for (String l : report) s.line("§7" + l); if (report.isEmpty()) s.line("§8No exercise run yet"); }
            case 2 -> logPage(s);
            default -> {
                s.line("§7Fault Lab: " + (lab == Long.MIN_VALUE ? "§cnot linked" : labReady() ? "§aTEST MODE" : "§elinked, not in test mode"));
                s.line("§7Target: " + (tgt == Long.MIN_VALUE ? "§cnot set" : BlockPos.fromLong(tgt).getX() + " " + BlockPos.fromLong(tgt).getY() + " " + BlockPos.fromLong(tgt).getZ()) + "§7, radius " + radius() + " m, duration " + DUR_MIN[ctl.get("s_dur")] + " min");
                for (int i = 0; i < 8; i++) {
                    s.line((running == i ? "§6> " : "§f  ") + (i + 1) + " " + NAME[i] + " §8" + (CHAOS[i] >= 0 ? "(Fault Lab chaos " + Chaos.NAMES[CHAOS[i]] + ")" : i == 2 ? "(thunderstorm)" : "(line hold at target)"));
                    s.button("c" + (i + 1), NAME[i], running == i ? Scr.AMBER : Scr.GREY);
                }
                s.button("end", "END", Scr.RED);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) {
        t.setLong("lab", lab); t.setLong("tgt", tgt); t.setInteger("run", running); t.setLong("st", start); t.setLong("en", end); t.setBoolean("storm", ourStorm); t.setString("grade", lastGrade);
    }
    @Override protected void restore(NBTTagCompound t) {
        lab = t.hasKey("lab") ? t.getLong("lab") : Long.MIN_VALUE; tgt = t.hasKey("tgt") ? t.getLong("tgt") : Long.MIN_VALUE;
        running = t.hasKey("run") ? t.getInteger("run") : -1; start = t.getLong("st"); end = t.getLong("en"); ourStorm = t.getBoolean("storm"); lastGrade = t.getString("grade");
    }
}
