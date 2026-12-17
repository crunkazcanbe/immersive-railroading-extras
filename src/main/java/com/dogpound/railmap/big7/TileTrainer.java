package com.dogpound.railmap.big7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.ops6.SimCore;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Operator Training Simulator Cabinet (batch 7 #114): graded lessons on signals, breakers, traction and dispatching
 * (Lessons). Pick COURSE and LEVEL, START; the cabinet's own signal head, breaker mimic, traction instruments and
 * junction lamps show the exercise and the six response keys answer it (their legends change with the course). The
 * INSTRUCTOR key enables INJECT (a fault on the current task) and ABORT. Results: score, grade, pass / fail; each
 * trainee's best grade per course is kept; a safety-critical error (SPAD, earthing a live feeder, closing onto an
 * earth) raises a CONTROL ROOM alarm for the instructor and every lesson goes on the recorder.
 */
public class TileTrainer extends P7Tile {
    Lessons.Run run;
    String trainee = "";
    final Map<String, Integer> best = new TreeMap<>();     // trainee + course -> level * 1000 + score of the best pass
    final Deque<String> results = new ArrayDeque<>();

    public TileTrainer() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Training simulator " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "supply: " + mains.what : run != null && !run.done ? Lessons.COURSE[run.course] + " L" + run.level + " - " + trainee : "idle"; }

    int course() { return Math.min(3, ctl.get("s_course")); }
    int level() { return Math.min(4, ctl.get("s_lvl")) + 1; }
    boolean active() { return run != null && !run.done; }

    String start(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (active()) return "§eA lesson is running - ABORT it first (instructor key)";
        run = Lessons.start(course(), level(), world.getTotalWorldTime() ^ pos.toLong());
        trainee = p == null ? "console" : p.getName();
        event("LESSON " + Lessons.COURSE[run.course] + " L" + run.level + " started - trainee " + trainee);
        PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f);
        return "§a" + Lessons.COURSE[run.course] + " level " + run.level + ": " + run.prompt;
    }

    void ended() {
        String r = run.result;
        results.addFirst(trainee + ": " + r);
        while (results.size() > 20) results.removeLast();
        String k = trainee + " " + Lessons.COURSE[run.course];
        if (run.passed) best.merge(k, run.level * 1000 + run.score, Math::max);
        event("LESSON RESULT " + trainee + ": " + r);
        if (run.critical) AlarmManager.get(world).raise(world, "b7train:" + pos.toLong(), AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR, "TRAINING " + at() + ": safety-critical error by " + trainee + " - " + r, pos, false);
        PackSounds.play(world, pos, run.passed ? "ui.beep_ok" : "ui.beep_error", 0.8f, run.passed ? 1.2f : 0.8f);
    }

    @Override
    protected void serverTick() {
        if (age % 20 == 10) mainsTick(live() ? 300 : 0);
        boolean on = live();
        if (active()) {
            if (!on) { run.finish("simulator lost power"); ended(); }
            else { run.tick(); if (run.done) ended(); }
        }
        if (age % 5 != 0) return;
        Lessons.Run r = run;
        boolean show = on && r != null;
        int c = r == null ? course() : r.course;
        put("pwr", powered()); put("sup", on); put("run", on && active()); put("inst", on && ctl.get("k_inst") == 1);
        put("pass", show && r.done && r.passed); put("fail", show && r.done && !r.passed);
        for (int k = 0; k < 6; k++) text("d_r" + (k + 1), on ? Lessons.KEYS[c][k] : "");
        text("d_prompt", show ? r.done ? r.result : r.prompt : on ? "SELECT COURSE + LEVEL, START" : "");
        text("d_task", show ? r.course == 2 ? String.format(Locale.ROOT, "%.0f S", r.sim.t) : "TASK " + Math.min(r.tasks, r.task + 1) + "/" + r.tasks : on ? Lessons.COURSE[course()] + " L" + level() : "");
        text("d_score", show ? "SCORE " + (r.course == 2 ? Math.round(r.sim.score) : r.score) : "");
        text("d_trainee", show ? trainee.toUpperCase(Locale.ROOT) : "");
        put("g_time", show && !r.done && r.course != 2 ? Math.max(0, 100 - r.taskTicks * 100 / Math.max(1, r.limit)) : 0);
        boolean live = show && !r.done;
        // signal head: 0 red 1 yellow 2 double yellow 3 green 4 dark 5 flashing yellow
        int a = live && r.course == 0 ? r.aspect : live && r.course == 2 ? nextAspect(r.sim) : -1;
        boolean flash = (age / 10) % 2 == 0;
        put("asp_r", a == 0); put("asp_y1", a == 1 || a == 2 || a == 5 && flash); put("asp_y2", a == 2 || a == 5 && flash); put("asp_g", a == 3);
        boolean bk = live && r.course == 1;
        put("la_c", bk && !r.aOpen); put("la_o", bk && r.aOpen); put("lb_c", bk && !r.bOpen); put("lb_o", bk && r.bOpen);
        put("lc_c", bk && !r.cOpen); put("lc_o", bk && r.cOpen && !r.cTrip); put("lc_t", bk && r.cTrip); put("le", bk && r.earth); put("lf", bk && r.cLive());
        boolean tr = live && r.course == 2;
        put("g_spd", tr ? (int) Math.round(r.sim.v * 3.6) : 0);
        put("l_aws", tr && r.sim.awsHorn); put("l_vig", tr && r.sim.vigWarn); put("l_slip", tr && (r.sim.slip || r.sim.slide)); put("l_eb", tr && r.sim.eb);
        text("d_drive", tr ? String.format(Locale.ROOT, "N%d B%s LIM %.0f STOP %.0fM", r.sim.notch, r.sim.brake == 8 ? "E" : String.valueOf(r.sim.brake), r.sim.limitAt(r.sim.pos), r.sim.stopAt - r.sim.pos) : "");
        boolean ds = live && r.course == 3;
        put("l_wa", ds && r.waitA >= 0); put("l_wb", ds && r.waitB >= 0); put("l_rm", ds && r.route == 0); put("l_rb", ds && r.route == 1);
        put("l_pf", ds && r.ptsFail); put("l_tc", ds && r.tcFail); put("l_pa", ds && r.prioA == 1); put("l_pb", ds && r.prioA == 0);
    }

    /** the aspect of the next signal ahead of the simulated train (-1 = none in sight) */
    static int nextAspect(SimCore s) {
        for (SimCore.Sig g : s.sigs) if (g.at >= s.pos && g.at - s.pos < 1500) return g.aspect;
        return -1;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.length() == 2 && id.charAt(0) == 'r' && Character.isDigit(id.charAt(1))) {
            int k = id.charAt(1) - '1';
            if (k < 0 || k > 5) return null;
            if (!live()) return "§cSimulator dead";
            if (!active()) return "§7No lesson running - pick COURSE + LEVEL and START";
            String r = run.press(k);
            if (run.done) ended();
            return r == null ? "§7" + Lessons.KEYS[run.course][k] : (r.startsWith("Correct") || r.startsWith("Task complete") || r.startsWith("Route set") ? "§a" : "§e") + r;
        }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "start": return start(p);
            case "abort": {
                if (!active()) return "§7Nothing to abort";
                if (ctl.get("k_inst") != 1) return "§eABORT needs the INSTRUCTOR key";
                run.finish("aborted by the instructor"); ended(); return "§eLesson aborted";
            }
            case "inject": {
                if (!active()) return "§7No lesson running";
                if (ctl.get("k_inst") != 1) return "§eINJECT needs the INSTRUCTOR key";
                String what;
                switch (run.course) {
                    case 0 -> { run.aspect = 4; what = "signal lamp failure (head dark)"; }
                    case 1 -> { if (run.goal == 0) { run.cStuck = true; what = "breaker C mechanism stuck"; } else { run.faultOn = true; what = "fault still on feeder C"; } }
                    case 2 -> { run.sim.leavesFrom = run.sim.pos + 200; run.sim.leavesTo = run.sim.pos + 900; run.sim.wet = true; what = "leaf fall ahead (low adhesion)"; }
                    default -> { run.ptsFail = true; what = "points failed to detect"; }
                }
                run.note("INSTRUCTOR FAULT: " + what);
                event("INSTRUCTOR injected " + what + " (" + trainee + ")");
                return "§6Injected: " + what;
            }
            case "s_course": case "s_lvl": if (active()) return "§eLocked while a lesson runs"; return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Operator Training Simulator " + at(), !live() ? "§cDEAD" : active() ? "§6" + Lessons.COURSE[run.course] + " L" + run.level : "§aREADY", page, "LESSON", "RESULTS", "BEST", "LOG");
        switch (page) {
            case 1 -> { for (String r : results) s.line("§7" + r); if (results.isEmpty()) s.line("§8No lessons yet"); }
            case 2 -> { for (Map.Entry<String, Integer> e : best.entrySet()) s.line("§f" + e.getKey() + "  §aLEVEL " + e.getValue() / 1000 + "  " + e.getValue() % 1000 + "/100 " + Lessons.grade(e.getValue() % 1000, false)); if (best.isEmpty()) s.line("§8No passes yet"); }
            case 3 -> logPage(s);
            default -> {
                if (run == null) s.line("§7Pick COURSE and LEVEL on the cabinet, then START");
                else {
                    s.line("§f" + (run.done ? run.result : run.prompt));
                    if (run.course == 2) for (String e : run.sim.events) s.line("§7" + e);
                    else for (String e : run.log) s.line("§7" + e);
                }
                int c = run == null ? course() : run.course;
                for (int k = 0; k < 6; k++) if (!Lessons.KEYS[c][k].equals("-")) s.button("r" + (k + 1), Lessons.KEYS[c][k], Scr.GREY);
                s.button("start", "START", Scr.GREEN);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) {
        NBTTagCompound b = new NBTTagCompound();
        for (Map.Entry<String, Integer> e : best.entrySet()) b.setInteger(e.getKey(), e.getValue());
        t.setTag("best", b);
        t.setString("res", String.join("\n", results));
    }
    @Override protected void restore(NBTTagCompound t) {
        best.clear();
        NBTTagCompound b = t.getCompoundTag("best");
        for (String k : b.getKeySet()) best.put(k, b.getInteger(k));
        results.clear();
        if (!t.getString("res").isEmpty()) results.addAll(Arrays.asList(t.getString("res").split("\n")));
    }
}
