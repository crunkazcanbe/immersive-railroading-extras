package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import java.util.*;

/**
 * Batch Sequencer Cabinet (batch 7 E #104): an ISA-88-style sequence controller that runs a batch across the factory
 * plants within 32 blocks, step by step.
 * <ul>
 *   <li>steps: START / STOP a plant, SET one of its selectors, WAIT n s, WAIT HOT (the plant up to its working
 *   temperature), WAIT MAKE n (the plant turns out n more), CHECK (interlock: the plant must be running and healthy);</li>
 *   <li>START runs it; PAUSE holds it at the current step (plants keep going), RESUME carries on; MODE STEP = each step
 *   waits for a STEP push (commissioning); ABORT stops every plant the batch started (safe state); RESET clears it;</li>
 *   <li>interlocks: a plant the batch uses E-stopped, burnt or faulted puts it in HELD with an alarm; a step that runs
 *   over its time limit (10 min) HOLDS with STEP TIMEOUT; the cabinet's own E-STOP aborts;</li>
 *   <li>the program: three templates (STEEL HEAT, RAIL RUN, SLEEPERS) or edit it step by step on the SCREEN (EDIT key).</li>
 * </ul>
 * Batch start / end / holds / aborts go in the recorder with the batch number. 12 V + 120 / 240 V AC.
 */
public class TileBatchSeq extends DcsTile {
    static final int RANGE = 32, TIMEOUT = 600;
    enum K { START, STOP, SET, WAIT, HOT, MAKE, CHECK }
    enum St { IDLE, RUNNING, PAUSED, HELD, COMPLETE, ABORTED }

    static final class Step {
        K k; MachineType t; String p = ""; int a;
        Step(K k, MachineType t, String p, int a) { this.k = k; this.t = t; this.p = p == null ? "" : p; this.a = a; }
        String enc() { return k.name() + "|" + (t == null ? "" : t.name()) + "|" + p + "|" + a; }
        static Step dec(String s) {
            String[] x = s.split("\\|", -1);
            try { return new Step(K.valueOf(x[0]), x[1].isEmpty() ? null : MachineType.valueOf(x[1]), x[2], Integer.parseInt(x[3])); } catch (RuntimeException e) { return null; }
        }
        String show() {
            String tl = t == null ? "?" : TileDcsStation.shortName(t);
            switch (k) {
                case WAIT: return "WAIT " + a + " S";
                case SET: { Panel.C c = t == null ? null : TileRecipeCtl.param(t, p); return "SET " + tl + " " + (c == null ? p : c.label + " " + c.positions[Math.min(c.positions.length - 1, a)]); }
                case MAKE: return "WAIT " + tl + " MAKES " + a;
                case HOT: return "WAIT " + tl + " HOT";
                default: return k.name() + " " + tl;
            }
        }
    }

    final List<Step> prog = new ArrayList<>();
    St st = St.IDLE;
    int cur, batchNo, cursor;
    long stepAt, holdAt;
    int madeAt = -1;
    String why = "";
    final Set<Long> started = new HashSet<>();
    final List<String> history = new ArrayList<>();

    public TileBatchSeq() { template(0); }

    void template(int i) {
        prog.clear();
        switch (i) {
            case 1 -> {   // RAIL RUN
                prog.add(new Step(K.SET, MachineType.ROLLING_MILL, "gap", 2));
                prog.add(new Step(K.START, MachineType.ROLLING_MILL, "", 0));
                prog.add(new Step(K.CHECK, MachineType.ROLLING_MILL, "", 0));
                prog.add(new Step(K.MAKE, MachineType.ROLLING_MILL, "", 16));
                prog.add(new Step(K.STOP, MachineType.ROLLING_MILL, "", 0));
            }
            case 2 -> {   // SLEEPERS
                prog.add(new Step(K.START, MachineType.SAWMILL, "", 0));
                prog.add(new Step(K.WAIT, null, "", 30));
                prog.add(new Step(K.START, MachineType.TIE_PLANT, "", 0));
                prog.add(new Step(K.CHECK, MachineType.TIE_PLANT, "", 0));
                prog.add(new Step(K.MAKE, MachineType.TIE_PLANT, "", 8));
                prog.add(new Step(K.STOP, MachineType.TIE_PLANT, "", 0));
                prog.add(new Step(K.STOP, MachineType.SAWMILL, "", 0));
            }
            default -> {  // STEEL HEAT
                prog.add(new Step(K.START, MachineType.COKE_OVEN, "", 0));
                prog.add(new Step(K.HOT, MachineType.COKE_OVEN, "", 0));
                prog.add(new Step(K.SET, MachineType.BLAST_FURNACE, "blast", 1));
                prog.add(new Step(K.START, MachineType.BLAST_FURNACE, "", 0));
                prog.add(new Step(K.HOT, MachineType.BLAST_FURNACE, "", 0));
                prog.add(new Step(K.CHECK, MachineType.COKE_OVEN, "", 0));
                prog.add(new Step(K.MAKE, MachineType.BLAST_FURNACE, "", 8));
                prog.add(new Step(K.STOP, MachineType.BLAST_FURNACE, "", 0));
                prog.add(new Step(K.STOP, MachineType.COKE_OVEN, "", 0));
            }
        }
        cursor = 0;
    }
    static final String[] TEMPLATES = {"STEEL HEAT", "RAIL RUN", "SLEEPERS"};

    boolean stepMode() { return ctl.get("s_mode") == 1; }
    boolean editKey() { return ctl.get("k_edit") == 1; }

    @Override public String wiredName() { return "Batch sequencer " + tag(); }
    @Override protected double watts() { return 90; }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : "batch " + batchNo + " " + st + (st == St.RUNNING || st == St.PAUSED || st == St.HELD ? " step " + (cur + 1) + "/" + prog.size() + " " + (cur < prog.size() ? prog.get(cur).show() : "") : "") + (why.isEmpty() ? "" : " · " + why); }
    @Override public int wiredLamp() { return !live() ? 3 : st == St.HELD || st == St.ABORTED ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("state", st.name()); m.put("step", cur + 1); m.put("steps", prog.size()); m.put("batch", batchNo); m.put("why", why); }

    TileMachine target(MachineType t) {
        if (t == null) return null;
        for (TileMachine m : plants(world, pos, RANGE)) if (m.type() == t) return m;
        return null;
    }

    /** one step: true = done, go on */
    boolean exec(Step s) {
        long secs = (world.getTotalWorldTime() - stepAt) / 20;
        if (s.k == K.WAIT) return secs >= s.a;
        TileMachine m = target(s.t);
        if (m == null) { hold("no " + (s.t == null ? "plant" : s.t.label) + " within " + RANGE + " blocks"); return false; }
        switch (s.k) {
            case START:
                if (!m.planRunning()) { String r = m.press("start", null); if (!m.planRunning()) { hold("START refused: " + r.replaceAll("§.", "")); return false; } }
                started.add(m.getPos().toLong());
                return true;
            case STOP: if (m.planRunning()) m.press("stop", null); return true;
            case SET: m.planSet(s.p, s.a); return true;
            case HOT: return m.dcsHeated() ? m.dcsTemp() >= m.dcsWorkTemp() : true;
            case MAKE:
                if (madeAt < 0) madeAt = m.dcsMade();
                return m.dcsMade() - madeAt >= s.a;
            case CHECK:
                if (!m.planRunning() || !state(m).equals("RUN")) { hold("INTERLOCK: " + m.type().label + " not running healthy (" + state(m) + ")"); return false; }
                return true;
            default: return true;
        }
    }

    void hold(String w) {
        if (st != St.HELD) { st = St.HELD; holdAt = world.getTotalWorldTime(); event("batch " + batchNo + " HELD at step " + (cur + 1) + ": " + w); PackSounds.play(world, pos, "grid.relay_click", 0.7f, 0.8f); }
        why = w;
    }

    /** every plant the batch uses that has gone bad holds the batch */
    String interlock() {
        for (long p : started) {
            TileMachine m = plant(world, p);
            if (m == null) return "a plant of the batch is gone";
            String s = state(m);
            if (s.equals("E-STOP") || s.equals("BURNT") || s.equals("FAULT")) return "INTERLOCK: " + m.type().label + " " + s + (m.planFault().isEmpty() ? "" : " - " + m.planFault());
        }
        return "";
    }

    @Override
    protected void second() {
        boolean on = live();
        if (ctl.get("m_estop") == 1 && (st == St.RUNNING || st == St.PAUSED || st == St.HELD)) abort("cabinet E-STOP");
        if (on && (st == St.RUNNING || st == St.HELD)) {
            String il = interlock();
            if (!il.isEmpty()) hold(il);
            else if (st == St.RUNNING && cur < prog.size()) {
                if ((world.getTotalWorldTime() - stepAt) / 20 > TIMEOUT && prog.get(cur).k != K.WAIT) hold("STEP TIMEOUT (" + TIMEOUT / 60 + " min) on " + prog.get(cur).show());
                else if (exec(prog.get(cur))) {
                    note("batch " + batchNo + " step " + (cur + 1) + " done: " + prog.get(cur).show());
                    PackSounds.play(world, pos, "grid.relay_click", 0.5f, 1.3f);
                    if (stepMode()) { st = St.PAUSED; why = "STEP mode - push STEP"; }
                    next();
                }
            }
        } else if (!on && st == St.RUNNING) hold("controller lost power");
        alarm("hold", on && st == St.HELD, AlarmManager.Cat.AUTO, AlarmManager.Sev.MINOR, "BATCH " + batchNo + " HELD at step " + (cur + 1) + ": " + why + " (sequencer " + tag() + ")");
        boolean blink = world.getTotalWorldTime() / 10 % 2 == 0;
        put("run", on && st == St.RUNNING); put("pause", on && st == St.PAUSED && blink); put("held", on && st == St.HELD && blink); put("done", on && st == St.COMPLETE); put("abort", on && st == St.ABORTED);
        put("smode", on && stepMode()); put("edit", on && editKey());
        for (int i = 0; i < 12; i++) put("st" + i, !on || i >= prog.size() ? 0 : i < cur || st == St.COMPLETE ? 2 : i == cur && st != St.IDLE ? (st == St.HELD ? 1 : 3) : 0);
        put("g_prog", prog.isEmpty() ? 0 : (st == St.COMPLETE ? 100 : cur * 100 / prog.size()));
        text("bno", "BATCH " + batchNo + " " + st.name());
        text("step", cur < prog.size() && st != St.IDLE && st != St.COMPLETE ? (cur + 1) + " " + prog.get(cur).show() : st == St.COMPLETE ? "ALL " + prog.size() + " STEPS DONE" : prog.size() + " STEPS READY");
        long secs = st == St.IDLE || st == St.COMPLETE ? 0 : (world.getTotalWorldTime() - stepAt) / 20;
        text("tmr", String.format(Locale.ROOT, "T %02d:%02d", secs / 60, secs % 60));
        text("why", why.length() > 30 ? why.substring(0, 30) : why);
    }

    void next() { cur++; stepAt = world.getTotalWorldTime(); madeAt = -1; if (cur >= prog.size()) finish(); }

    void finish() {
        st = St.COMPLETE; why = "";
        long mins = (world.getTotalWorldTime() - batchStart) / 1200;
        event("batch " + batchNo + " COMPLETE (" + prog.size() + " steps, " + mins + " min)");
        history.add(0, "#" + batchNo + " COMPLETE " + mins + " min");
        while (history.size() > 20) history.remove(history.size() - 1);
        started.clear();
    }
    long batchStart;

    void abort(String w) {
        int n = 0;
        for (long p : started) { TileMachine m = plant(world, p); if (m != null && m.planRunning()) { m.press("stop", null); n++; } }
        st = St.ABORTED; why = w;
        event("batch " + batchNo + " ABORTED at step " + (cur + 1) + ": " + w + " - " + n + " plant(s) stopped");
        history.add(0, "#" + batchNo + " ABORTED step " + (cur + 1) + " (" + w + ")");
        AlarmManager.get(world).raise(world, akey("abort"), AlarmManager.Cat.AUTO, AlarmManager.Sev.MINOR, "BATCH " + batchNo + " ABORTED: " + w + " (sequencer " + tag() + ")", pos, false);
        started.clear();
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set("m_estop", ctl.get("m_estop") == 1 ? 0 : 1); return ctl.get("m_estop") == 1 ? "§c§lSEQUENCER E-STOP - batch aborted, plants stopped" : "§eE-STOP released - RESET, then START a new batch"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start": {
                if (ctl.get("m_estop") == 1) return "§cE-STOP is in";
                if (st == St.RUNNING || st == St.PAUSED || st == St.HELD) return "§7Batch " + batchNo + " is " + st + " - RESUME, or ABORT it";
                if (prog.isEmpty()) return "§cThe program has no steps";
                batchNo++; cur = 0; st = St.RUNNING; why = ""; stepAt = world.getTotalWorldTime(); batchStart = stepAt; madeAt = -1; started.clear();
                event("batch " + batchNo + " STARTED (" + prog.size() + " steps, " + (stepMode() ? "STEP" : "AUTO") + " mode) by " + who(p));
                return "§aBatch " + batchNo + " started";
            }
            case "pause": if (st != St.RUNNING) return "§7Not running"; st = St.PAUSED; why = "paused by " + who(p); event("batch " + batchNo + " PAUSED at step " + (cur + 1) + " (" + who(p) + ")"); return "§ePaused";
            case "resume": {
                if (st != St.PAUSED && st != St.HELD) return "§7Nothing to resume";
                if (st == St.HELD) { String il = interlock(); if (!il.isEmpty()) return "§cStill held: " + il; }
                st = St.RUNNING; why = ""; stepAt = world.getTotalWorldTime();
                event("batch " + batchNo + " RESUMED at step " + (cur + 1) + " (" + who(p) + ")");
                return "§aResumed";
            }
            case "step": {
                if (st != St.PAUSED && st != St.HELD) return "§7STEP works while PAUSED (or in STEP mode)";
                if (cur >= prog.size()) return "§7No more steps";
                st = St.RUNNING; why = "";
                if (stepMode()) { stepAt = world.getTotalWorldTime(); return "§eStep " + (cur + 1) + ": " + prog.get(cur).show(); }
                event("batch " + batchNo + " step " + (cur + 1) + " SKIPPED by " + who(p));
                next();
                return "§eSkipped to step " + (cur + 1);
            }
            case "abort": if (st != St.RUNNING && st != St.PAUSED && st != St.HELD) return "§7No batch to abort"; abort("ABORT by " + who(p)); return "§cBatch aborted";
            case "reset": if (st == St.RUNNING || st == St.PAUSED || st == St.HELD) return "§7ABORT the batch first"; st = St.IDLE; cur = 0; why = ""; AlarmManager.get(world).clear(akey("abort")); return "§7Reset - ready";
            default:
                if (id.startsWith("tpl")) { if (!editKey()) return "§cEDIT key"; if (st == St.RUNNING || st == St.PAUSED || st == St.HELD) return "§cNot while a batch runs"; template(id.charAt(3) - '0'); event("program loaded: " + TEMPLATES[id.charAt(3) - '0'] + " (" + who(p) + ")"); return "§eLoaded " + TEMPLATES[id.charAt(3) - '0']; }
                if (id.startsWith("ed:")) return edit(id.substring(3), p);
                return null;
        }
    }

    private String edit(String c, EntityPlayer p) {
        if (!editKey()) return "§cTurn the EDIT key first";
        if (st == St.RUNNING || st == St.PAUSED || st == St.HELD) return "§cNot while a batch runs";
        List<MachineType> kinds = Arrays.asList(MachineType.values());
        if (c.equals("ins")) { if (prog.size() >= 12) return "§c12 steps max"; prog.add(Math.min(prog.size(), cursor + 1), new Step(K.WAIT, null, "", 10)); cursor = Math.min(prog.size() - 1, cursor + 1); return "§eStep inserted"; }
        if (c.equals("up")) { cursor = Math.max(0, cursor - 1); return ""; }
        if (c.equals("dn")) { cursor = Math.min(Math.max(0, prog.size() - 1), cursor + 1); return ""; }
        if (prog.isEmpty()) return "§7No steps - INSERT one";
        Step s = prog.get(Math.min(cursor, prog.size() - 1));
        switch (c) {
            case "del": prog.remove(s); cursor = Math.max(0, Math.min(cursor, prog.size() - 1)); return "§eStep deleted";
            case "kind": s.k = K.values()[(s.k.ordinal() + 1) % K.values().length]; if (s.k != K.WAIT && s.t == null) s.t = MachineType.COKE_OVEN; s.p = ""; s.a = s.k == K.WAIT ? 10 : s.k == K.MAKE ? 8 : 0; if (s.k == K.SET) firstParam(s); return "§e" + s.show();
            case "plant": { s.t = kinds.get(((s.t == null ? -1 : kinds.indexOf(s.t)) + 1) % kinds.size()); if (s.k == K.SET) firstParam(s); return "§e" + s.show(); }
            case "param": {
                if (s.k != K.SET || s.t == null) return "§7Only a SET step has a setting";
                List<Panel.C> ps = params(s.t);
                if (ps.isEmpty()) return "§7That plant has no settings";
                int i = 0; for (int k = 0; k < ps.size(); k++) if (ps.get(k).id.equals(s.p)) i = k + 1;
                s.p = ps.get(i % ps.size()).id; s.a = 0; return "§e" + s.show();
            }
            case "aup": case "adn": {
                int d = c.equals("aup") ? 1 : -1;
                if (s.k == K.WAIT) s.a = Math.max(5, Math.min(1800, s.a + d * 5));
                else if (s.k == K.MAKE) s.a = Math.max(1, Math.min(256, s.a + d));
                else if (s.k == K.SET) { Panel.C pc = TileRecipeCtl.param(s.t, s.p); if (pc != null) s.a = Math.floorMod(s.a + d, pc.positions.length); }
                return "§e" + s.show();
            }
            default: return "§7?";
        }
    }

    private static void firstParam(Step s) { List<Panel.C> ps = params(s.t); s.p = ps.isEmpty() ? "" : ps.get(0).id; s.a = 0; }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Batch Sequencer " + tag(), "§fBATCH " + batchNo + " " + (st == St.HELD ? "§c" : st == St.RUNNING ? "§a" : "§e") + st, page, "SEQUENCE", "EDIT", "HISTORY", "LOG");
        switch (page) {
            case 1 -> {
                s.line("§7Program (" + prog.size() + "/12 steps)" + (editKey() ? "" : " §c- turn the EDIT key to change it"));
                for (int i = 0; i < prog.size(); i++) s.line((i == cursor ? "§e> " : "§7  ") + (i + 1) + ". §f" + prog.get(i).show());
                s.button("ed:up", "CURSOR UP", Pg.GREY).button("ed:dn", "CURSOR DN", Pg.GREY).button("ed:ins", "INSERT", Pg.GREEN).button("ed:del", "DELETE", Pg.RED).button("ed:kind", "KIND >", Pg.PURPLE)
                        .button("ed:plant", "PLANT >", Pg.PURPLE).button("ed:param", "SETTING >", Pg.BLUE).button("ed:aup", "VALUE +", Pg.CYAN).button("ed:adn", "VALUE -", Pg.CYAN);
                for (int i = 0; i < TEMPLATES.length; i++) s.button("tpl" + i, "LOAD " + TEMPLATES[i], Pg.AMBER);
            }
            case 2 -> { for (String h : history) s.line("§7" + h); if (history.isEmpty()) s.line("§8(no batches yet)"); }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                double cw = 100.0 / Math.max(1, Math.min(6, prog.size()));
                for (int i = 0; i < prog.size(); i++) {
                    int col = i < cur || st == St.COMPLETE ? Pg.GREEN : i == cur && st == St.RUNNING ? Pg.BLUE : i == cur && st == St.HELD ? Pg.RED : i == cur && st == St.PAUSED ? Pg.AMBER : Pg.GREY;
                    int row = i / 6, c = i % 6;
                    s.box(c * cw + 1, 2 + row * 24, cw - 2, 18, col, (i + 1) + "/" + prog.get(i).show().replace(" ", "/"), "");
                    if (c < 5 && i + 1 < prog.size()) s.pipe(c * cw + cw - 1, 11 + row * 24, (c + 1) * cw + 1, 11 + row * 24, i < cur ? 0x30A050 : 0x404850, i == cur && st == St.RUNNING);
                }
                s.line("§7State §f" + st + (why.isEmpty() ? "" : " §c" + why) + "   §7mode §f" + (stepMode() ? "STEP" : "AUTO"));
                if (cur < prog.size() && st != St.IDLE && st != St.COMPLETE) {
                    Step x = prog.get(cur);
                    TileMachine m = target(x.t);
                    s.line("§7Step " + (cur + 1) + ": §f" + x.show() + "  §7for §f" + (world.getTotalWorldTime() - stepAt) / 20 + " s" + (m == null ? "" : "  §7plant §f" + state(m) + (m.dcsHeated() ? " " + f0(m.dcsTemp()) + "/" + m.dcsWorkTemp() + " °C" : "") + (x.k == K.MAKE && madeAt >= 0 ? "  made " + (m.dcsMade() - madeAt) + "/" + x.a : "")));
                }
                s.button("start", "START", Pg.GREEN).button("pause", "PAUSE", Pg.AMBER).button("resume", "RESUME", Pg.GREEN).button("step", "STEP", Pg.BLUE).button("abort", "ABORT", Pg.RED)
                        .button("reset", "RESET", Pg.GREY).button("s_mode", stepMode() ? "MODE AUTO" : "MODE STEP", Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        NBTTagList l = new NBTTagList();
        for (Step s : prog) l.appendTag(new NBTTagString(s.enc()));
        t.setTag("prog", l);
        t.setString("st", st.name()); t.setInteger("cur", cur); t.setInteger("bno", batchNo); t.setLong("stepAt", stepAt); t.setLong("bstart", batchStart); t.setInteger("madeAt", madeAt); t.setString("why", why);
        long[] a = new long[started.size()]; int i = 0; for (long p : started) a[i++] = p;
        NBTTagList sl = new NBTTagList(); for (long p : a) sl.appendTag(new NBTTagString(Long.toString(p)));
        t.setTag("started", sl);
        NBTTagList h = new NBTTagList(); for (String x : history) h.appendTag(new NBTTagString(x)); t.setTag("hist", h);
    }
    @Override
    protected void restore(NBTTagCompound t) {
        if (t.hasKey("prog")) { prog.clear(); NBTTagList l = t.getTagList("prog", 8); for (int i = 0; i < l.tagCount(); i++) { Step s = Step.dec(l.getStringTagAt(i)); if (s != null) prog.add(s); } }
        try { st = St.valueOf(t.getString("st")); } catch (IllegalArgumentException e) { st = St.IDLE; }
        cur = t.getInteger("cur"); batchNo = t.getInteger("bno"); stepAt = t.getLong("stepAt"); batchStart = t.getLong("bstart"); madeAt = t.hasKey("madeAt") ? t.getInteger("madeAt") : -1; why = t.getString("why");
        started.clear(); NBTTagList sl = t.getTagList("started", 8); for (int i = 0; i < sl.tagCount(); i++) try { started.add(Long.parseLong(sl.getStringTagAt(i))); } catch (NumberFormatException ignored) { }
        history.clear(); NBTTagList h = t.getTagList("hist", 8); for (int i = 0; i < h.tagCount(); i++) history.add(h.getStringTagAt(i));
    }
}
