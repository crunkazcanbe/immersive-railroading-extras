package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.*;

/**
 * Batch 10 A shared base (the furniture factory, machines 1-5). Batch 8's Shape8Tile (working model controls, the
 * 12 V terminal on the console WIRED page, a real mains Supply, chest-screen bins fed by conveyors / pipes, EJECT, the
 * DCS factory ESD, the paged GuiDcs7 screens) plus what every furniture machine shares:
 * <ul>
 *   <li>a STATION PIPELINE: pieces walk station to station (one per station), each station's physics in the machine;</li>
 *   <li>a JOB QUEUE: recipe x quantity jobs; START runs the head of the queue (or the selected recipe), JOB DONE when
 *   the quantity is good, then the next job if QUEUE AUTO is on;</li>
 *   <li>the 12 V SIGNAL I/O CARD (SigBus): START / STOP / E-STOP / RECIPE / JOB DONE / FAULT in and out on a group
 *   address, a LOCAL / REMOTE key, JOB DONE &rarr; START chaining, FAULT &rarr; HOLD, a line E-stop zone, TX buttons so
 *   one machine (or a Control Button / the console WIRED page pressing them) drives the others.</li>
 * </ul>
 */
public abstract class F10Tile extends Shape8Tile implements SigBus.Node {
    public static final int[] QTY = {1, 2, 4, 8, 16, 32, 64};
    static final String[] RX = {"OFF", "1", "2", "3", "4", "5", "6", "7", "8"}, TX = {"1", "2", "3", "4", "5", "6", "7", "8"};

    /** one workpiece on the line */
    public static final class Piece {
        public int st, rcp;
        public double t;
        public boolean fin, bad;
        public String why = "";
        public NBTTagCompound d = new NBTTagCompound();

        NBTTagCompound save() {
            NBTTagCompound x = new NBTTagCompound();
            x.setInteger("st", st); x.setInteger("rcp", rcp); x.setDouble("t", t); x.setBoolean("fin", fin); x.setBoolean("bad", bad); x.setString("why", why); x.setTag("d", d);
            return x;
        }
        static Piece load(NBTTagCompound x) {
            Piece p = new Piece();
            p.st = x.getInteger("st"); p.rcp = x.getInteger("rcp"); p.t = x.getDouble("t"); p.fin = x.getBoolean("fin"); p.bad = x.getBoolean("bad"); p.why = x.getString("why"); p.d = x.getCompoundTag("d");
            return p;
        }
        public double v(String k) { return d.getDouble(k); }
        public void v(String k, double x) { d.setDouble(k, x); }
        public String s(String k) { return d.getString(k); }
        public void s(String k, String x) { d.setString(k, x); }
        public void reject(String w) { if (!bad) { bad = true; why = w; } }
    }

    // ---- saved -----------------------------------------------------------------------------------------------------------
    protected final List<Piece> line = new ArrayList<>();
    protected final List<int[]> queue = new ArrayList<>();
    protected boolean jobOn, busHold, busEstop;
    protected int jobRcp = -1, jobQty, jobMade, jobBad, jobsDone, made, rejected, txCount, rxCount;
    protected final List<String> results = new ArrayList<>();
    protected final Deque<String> busLog = new ArrayDeque<>();
    // ---- live ------------------------------------------------------------------------------------------------------------
    protected final int[] sigIn = new int[6], sigOut = new int[6];
    protected String lastBus = "", starve = "";
    protected double kwNow;
    protected final Trend tKw = new Trend(240);

    protected F10Tile(Supply s, String[] names, int[] sizes, boolean[] input) { super(s, names, sizes, input); }

    // ---- what each machine says ------------------------------------------------------------------------------------------
    /** the recipe selector's positions (s_rcp) */
    protected abstract String[] recipes();
    /** the stations, first to last */
    protected abstract String[] stations();
    /** take the inputs of one piece of recipe rcp and return it (null = can't: set starve to why) */
    protected abstract Piece load(int rcp);
    /** plant-seconds the piece spends at station st */
    protected abstract double time(Piece p, int st);
    /** station st finished the piece (physics, quality; p.reject(why) scraps it) */
    protected abstract void done(Piece p, int st);
    /** the piece left the last station good: give the products (false = no room yet, it waits) */
    protected abstract boolean finish(Piece p);
    /** a rejected piece left the line (give scrap / sawdust / cullet) */
    protected void scrap(Piece p) {}
    /** time compression from the config */
    protected abstract double speedup();
    /** may station st work now (an oven still heating ...) */
    protected boolean ready(int st) { return true; }
    /** a reason the machine itself can't run (blade broken ...), "" = fine */
    protected String halted() { return ""; }
    /** continuous state, every second, running or not (temperatures, cures, wear recovery) */
    protected void process(double dt) {}
    /** can a job of this recipe start (null = yes, else why not) */
    protected String startCheck(int rcp) { return null; }
    /** the machine's own pushes */
    protected abstract String push2(String id, EntityPlayer p);
    /** the machine's own lamps, gauges, digits */
    protected abstract void panel2(boolean on);
    /** the machine's own alarms */
    protected abstract void alarms2(boolean on);
    /** the machine's own screen tabs (page 0 = overview mimic) */
    protected abstract String[] tabs();
    protected abstract void page(Pg s, int page);
    protected abstract String title();
    protected abstract void store2(NBTTagCompound t);
    protected abstract void restore2(NBTTagCompound t);

    // ---- state ---------------------------------------------------------------------------------------------------------------
    protected boolean estop() { return ctl.get("m_estop") == 1; }
    protected int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    public int rcp() { return ix("s_rcp", recipes().length); }
    protected int rxGroup() { return ix("s_rx", RX.length); }
    protected int txGroup() { return ix("s_tx", TX.length) + 1; }
    protected boolean remote() { return ctl.get("k_remote") == 1; }
    public boolean running() { return jobOn && live() && !estop() && !dcsEsd && !busHold && halted().isEmpty(); }
    protected Piece at(int st) { for (Piece p : line) if (p.st == st) return p; return null; }
    protected String jobName() { return jobRcp < 0 ? "-" : recipes()[Math.floorMod(jobRcp, recipes().length)]; }
    protected int inFlight() { int n = 0; for (Piece p : line) if (!p.bad) n++; return n; }

    // ---- the second ----------------------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double dt = speedup();
        process(dt);
        if (running()) advance(dt);
        else if (jobOn && on && !line.isEmpty()) { /* paused with work in it: keep it */ }
        if (ctl.get("k_eject") == 1 && on) eject();
        for (int i = 0; i < 6; i++) { if (sigIn[i] > 0) sigIn[i]--; if (sigOut[i] > 0) sigOut[i]--; }
        tKw.add((float) kwNow);
        alarms(on);
        alarms2(on);
        panel(on);
        panel2(on);
        if (running() && world.getTotalWorldTime() % 100 < 20) PackSounds.play(world, pos, "grid.motor_run", 0.25f, 1.0f);
    }

    void advance(double dt) {
        String[] st = stations();
        for (Piece p : line) if (p.t > 0 && ready(p.st)) p.t -= dt;
        for (int k = st.length - 1; k >= 0; k--) {
            Piece p = at(k);
            if (p == null || p.t > 0 || !ready(k)) continue;
            if (!p.fin) { p.fin = true; done(p, k); }
            if (p.bad) {
                line.remove(p); jobBad++; rejected++;
                scrap(p);
                addResult("§c" + jobName() + " REJECTED §7at " + st[k] + " - " + p.why);
                event("REJECT at " + st[k] + ": " + p.why);
                PackSounds.play(world, pos, "ui.beep_error", 0.5f, 1.0f);
                continue;
            }
            if (k == st.length - 1) {
                if (finish(p)) { line.remove(p); jobMade++; made++; PackSounds.play(world, pos, "ui.stamp", 0.4f, 1.2f); }
            } else if (at(k + 1) == null) {
                p.st = k + 1; p.fin = false; p.t = time(p, p.st);
            }
        }
        if (at(0) == null && jobMade + inFlight() < jobQty) {
            Piece np = load(jobRcp);
            if (np != null) { np.rcp = jobRcp; np.st = 0; np.fin = false; np.t = time(np, 0); line.add(np); starve = ""; PackSounds.play(world, pos, "machine.clunk", 0.4f, 1.0f); }
        }
        if (jobMade >= jobQty && line.isEmpty()) jobComplete();
    }

    void jobComplete() {
        jobsDone++;
        jobOn = false;
        String j = String.format(Locale.ROOT, "JOB DONE: %d x %s (%d rejected)", jobMade, jobName(), jobBad);
        event(j);
        addResult("§a" + j);
        int arg = jobRcp;
        jobRcp = -1;
        PackSounds.play(world, pos, "station.chime_two_tone", 0.6f, 1.0f);
        send(SigBus.Sig.JOB_DONE, arg);
        if (ctl.get("k_qauto") == 1 && !queue.isEmpty()) start("queue", false);
    }

    // ---- start / stop --------------------------------------------------------------------------------------------------------
    protected String start(String who, boolean remote) {
        if (!powered()) return "§cDead - no 12 V";
        if (!live()) return "§cNo mains (" + mains.what + ")";
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cHeld by the DCS factory ESD";
        if (busHold) return "§cHeld by the 12 V bus (" + (busEstop ? "line E-STOP" : "line FAULT") + ") - BUS RESET";
        String h = halted();
        if (!h.isEmpty()) return "§c" + h;
        if (jobOn) return "§eAlready running " + jobName();
        if (jobRcp < 0 || jobMade >= jobQty) {
            if (!queue.isEmpty()) { int[] q = queue.remove(0); jobRcp = q[0]; jobQty = q[1]; }
            else { jobRcp = rcp(); jobQty = QTY[ix("s_qty", QTY.length)]; }
            jobMade = 0; jobBad = 0;
        }
        String w = startCheck(jobRcp);
        if (w != null) return "§c" + w;
        jobOn = true;
        event("START " + jobQty + " x " + jobName() + " (" + who + (remote ? ", over the 12 V bus" : "") + ")");
        PackSounds.play(world, pos, "grid.motor_start", 0.6f, 1.0f);
        return "§aRunning: " + jobQty + " x " + jobName();
    }

    protected String stop(String who) {
        if (!jobOn) return "§7Not running";
        jobOn = false;
        event("STOP (" + who + ") - " + jobMade + "/" + jobQty + " " + jobName() + " done, work stays on the stations");
        PackSounds.play(world, pos, "grid.motor_stop", 0.6f, 1.0f);
        return "§eStopped - START carries on";
    }

    protected String abort(String who) {
        if (jobOn) return "§cSTOP first";
        if (jobRcp < 0 && line.isEmpty()) return "§7No job";
        for (Piece p : line) { rejected++; scrap(p); }
        line.clear();
        event("JOB ABORTED (" + who + "): " + jobName() + " " + jobMade + "/" + jobQty);
        jobRcp = -1; jobMade = 0; jobQty = 0;
        return "§eJob aborted - the stations were cleared";
    }

    // ---- the 12 V bus ----------------------------------------------------------------------------------------------------------
    /** put a signal on the wire (only with 12 V: a dead I/O card sends nothing) */
    protected int send(SigBus.Sig s, int arg) {
        if (!powered() || !F10aConfig.busSignals) return 0;
        sigOut[s.ordinal()] = 3;
        txCount++;
        int n = SigBus.raise(world, pos, wiredName(), s, txGroup(), arg);
        busNote("TX " + SigBus.line(s, txGroup(), arg) + " -> " + n + " machine" + (n == 1 ? "" : "s"));
        lastBus = "TX " + s.label + " G" + txGroup();
        return n;
    }

    @Override
    public boolean busSignal(SigBus.Sig s, int group, int arg, String from) {
        if (!powered() || !F10aConfig.busSignals || !SigBus.hears(rxGroup(), group)) return false;
        sigIn[s.ordinal()] = 3;
        rxCount++;
        lastBus = "RX " + s.label + " G" + group;
        SigBus.Act a = SigBus.react(s, remote(), ix("s_onjd", 2) == 1, ix("s_onflt", 2) == 1);
        String r;
        switch (a) {
            case START: r = start(from, true); break;
            case STOP: r = jobOn ? stop("bus: " + from) : "not running"; break;
            case HOLD_ESTOP:
                busHold = true; busEstop = true; jobOn = false;
                AlarmManager.get(world).raise(world, akey("busest"), AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "LINE E-STOP on the 12 V bus (group " + group + ", from " + from + ") holds " + wiredName() + " - BUS RESET at the machine", pos, true);
                PackSounds.play(world, pos, "alarm.klaxon", 0.5f, 1.0f);
                r = "held: line E-STOP";
                break;
            case HOLD_FAULT:
                busHold = true; jobOn = false;
                r = "held: upstream FAULT";
                break;
            case SET_RECIPE:
                if (jobOn) r = "recipe change refused - running";
                else { ctl.set("s_rcp", Math.floorMod(arg, recipes().length)); r = "recipe -> " + recipes()[rcp()]; }
                break;
            case REFUSED_LOCAL: r = "refused - LOCAL/REMOTE key in LOCAL"; break;
            default: r = "noted"; break;
        }
        busNote("RX " + SigBus.line(s, group, arg) + " from " + SigBus.shortName(from) + ": " + r.replaceAll("§.", ""));
        controlsChanged();
        return true;
    }

    void busNote(String s) {
        busLog.addFirst(Recorder.clock(world, world.getTotalWorldTime()) + " " + s);
        while (busLog.size() > 30) busLog.removeLast();
        note(s);
    }

    String busReset(EntityPlayer p) {
        if (!busHold) return "§7No bus hold";
        if (busEstop && p == null) return "§cA line E-STOP is reset at the machine, not remotely";
        busHold = false; busEstop = false;
        AlarmManager.get(world).clear(akey("busest"));
        event("BUS RESET (" + who(p) + ")");
        return "§aBus hold reset - START when ready";
    }

    /** a fault alarm that also tells the line (FAULT on the bus when it comes in) */
    protected void fault(String k, boolean on, AlarmManager.Sev sev, String text) {
        if (alarm(k, on, AlarmManager.Cat.MACHINE, sev, text)) send(SigBus.Sig.FAULT, 0);
    }

    // ---- controls ------------------------------------------------------------------------------------------------------------
    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) {
            ctl.set(id, estop() ? 0 : 1);
            if (estop()) {
                jobOn = false;
                event("E-STOP by " + who(p));
                if (ix("s_ezone", 2) == 1) send(SigBus.Sig.ESTOP, 0);
                return "§cE-STOP - every drive stopped" + (ix("s_ezone", 2) == 1 ? " §7(LINE zone: E-STOP sent on group " + txGroup() + ")" : "");
            }
            return "§aE-stop released - RESET alarms, then START";
        }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start": return start(who(p), false);
            case "stop": return stop(who(p));
            case "abort": return abort(who(p));
            case "qadd": {
                if (queue.size() >= 8) return "§cThe job queue is full (8)";
                queue.add(new int[]{rcp(), QTY[ix("s_qty", QTY.length)]});
                return "§aQueued " + QTY[ix("s_qty", QTY.length)] + " x " + recipes()[rcp()] + " (" + queue.size() + " in queue)";
            }
            case "qclr": queue.clear(); return "§7Job queue cleared";
            case "tx_start": return "§bSTART sent on group " + txGroup() + " to " + send(SigBus.Sig.START, 0) + " machine(s)";
            case "tx_stop": return "§bSTOP sent on group " + txGroup() + " to " + send(SigBus.Sig.STOP, 0) + " machine(s)";
            case "tx_estop": return "§cE-STOP sent on group " + txGroup() + " to " + send(SigBus.Sig.ESTOP, 0) + " machine(s)";
            case "tx_rcp": return "§bRECIPE " + (rcp() + 1) + " sent on group " + txGroup() + " to " + send(SigBus.Sig.RECIPE, rcp()) + " machine(s)";
            case "bus_reset": return busReset(p);
            default: return push2(id, p);
        }
    }

    // ---- panel ---------------------------------------------------------------------------------------------------------------
    void panel(boolean on) {
        put("runl", running()); put("stopl", on && !jobOn); put("jobl", on && jobRcp >= 0);
        put("starvl", on && jobOn && !starve.isEmpty()); put("holdl", powered() && busHold); put("reml", powered() && remote());
        put("busok", powered() && term.ctl >= 0); put("estl", powered() && estop()); put("esdl", powered() && dcsEsd);
        put("fulll", on && outFree() == 0); put("qautol", on && ctl.get("k_qauto") == 1);
        for (SigBus.Sig s : SigBus.Sig.values()) { put("bi_" + s.abbr.toLowerCase(Locale.ROOT), powered() && sigIn[s.ordinal()] > 0); put("bo_" + s.abbr.toLowerCase(Locale.ROOT), powered() && sigOut[s.ordinal()] > 0); }
        text("d_job", jobRcp < 0 ? "NO JOB " + recipes()[rcp()] : String.format(Locale.ROOT, "%s %d/%d", jobName(), jobMade, jobQty));
        text("d_q", queue.isEmpty() ? "QUEUE EMPTY" : String.format(Locale.ROOT, "QUEUE %d NEXT %s", queue.size(), recipes()[Math.floorMod(queue.get(0)[0], recipes().length)]));
        text("d_cnt", String.format(Locale.ROOT, "GOOD %d REJ %d", made, rejected));
        text("d_bus", lastBus.isEmpty() ? "BUS IDLE" : lastBus);
        text("d_busg", "RX " + RX[rxGroup()] + " TX " + txGroup() + (remote() ? " REM" : " LOC"));
        put("g_load", (int) Math.round(Math.min(100, kwNow / Math.max(1, maxKw()) * 100)));
    }

    /** full-scale of the load gauge, kW */
    protected abstract double maxKw();

    void alarms(boolean on) {
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, wiredName() + " held by the DCS FACTORY ESD");
        alarm("estop", powered() && estop(), AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "E-STOP pressed at " + wiredName());
        alarm("starve", on && jobOn && !starve.isEmpty(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, wiredName() + " STARVED: " + starve);
        fault("full", on && outFree() == 0, AlarmManager.Sev.MINOR, "OUTPUT FULL at " + wiredName() + " - empty the finished bin or EJECT onto a conveyor");
        alarm("hold", powered() && busHold && !busEstop, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, wiredName() + " held by a FAULT on the 12 V bus - BUS RESET");
    }

    // ---- screens -------------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        String[] own = tabs();
        String[] all = Arrays.copyOf(own, own.length + 3);
        all[own.length] = "JOBS"; all[own.length + 1] = "12V BUS"; all[own.length + 2] = "LOG";
        String right = (running() ? "§aRUN " : jobOn ? "§eHELD " : "§7idle ") + String.format(Locale.ROOT, "§f%s · job %s · good %d rejected %d · %.1f kW · %s",
                recipes()[rcp()], jobRcp < 0 ? "-" : jobName() + " " + jobMade + "/" + jobQty, made, rejected, kwNow, mains.what);
        Pg s = new Pg(title() + " " + tag(), right, page, all);
        if (page < own.length) page(s, page);
        else if (page == own.length) jobsPage(s);
        else if (page == own.length + 1) busPage(s);
        else logLines(s);
        return s.build();
    }

    void jobsPage(Pg s) {
        s.line(String.format(Locale.ROOT, "§7Running: §f%s §7· job §f%s §7· %d / %d good · %d rejected · jobs done §f%d", running() ? "§aYES" : jobOn ? "§eHELD" : "§7no",
                jobRcp < 0 ? "-" : jobName(), jobMade, jobQty, jobBad, jobsDone));
        if (!starve.isEmpty()) s.line("§6STARVED: " + starve);
        String h = halted();
        if (!h.isEmpty()) s.line("§cHALTED: " + h);
        s.line("§7Stations:");
        String[] st = stations();
        for (int k = 0; k < st.length; k++) {
            Piece p = at(k);
            s.line(String.format(Locale.ROOT, "  §f%-14s §7%s", st[k], p == null ? "§8empty" : (p.fin ? "§edone - waiting" : String.format(Locale.ROOT, "§b%s %.0f s", recipes()[Math.floorMod(p.rcp, recipes().length)], Math.max(0, p.t))) + (p.bad ? " §c" + p.why : "")));
        }
        s.line("§7Queue (" + queue.size() + "/8)" + (ctl.get("k_qauto") == 1 ? " §aAUTO NEXT" : " §7manual"));
        for (int i = 0; i < queue.size(); i++) s.line(String.format(Locale.ROOT, "  §f%d. %d x %s", i + 1, queue.get(i)[1], recipes()[Math.floorMod(queue.get(i)[0], recipes().length)]));
        s.line("§7Results:");
        for (String r : results) s.line("  " + r);
        s.bar("JOB", jobMade, Math.max(1, jobQty), Pg.GREEN, jobMade + " / " + jobQty);
        s.bar("QUEUE", queue.size(), 8, Pg.BLUE, queue.size() + " jobs");
        s.button("s_rcp", recipes()[rcp()], Pg.PURPLE).button("s_qty", "QTY " + QTY[ix("s_qty", QTY.length)], Pg.PURPLE).button("qadd", "QUEUE ADD", Pg.BLUE).button("qclr", "QUEUE CLEAR", Pg.GREY)
                .button("k_qauto", "AUTO NEXT", ctl.get("k_qauto") == 1 ? Pg.GREEN : Pg.GREY).button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("abort", "ABORT", Pg.GREY)
                .button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY);
    }

    void busPage(Pg s) {
        s.line(String.format(Locale.ROOT, "§7Control wire: %s §7· 12 V %s", term.ctl < 0 ? "§cnone landed (right-click with Instrument Wire)" : "§f" + com.dogpound.railmap.wire.WireNet.name(term.ctl), term.status()));
        s.line(String.format(Locale.ROOT, "§7LISTEN group §f%s §7· TALK group §f%d §7· key §f%s §7· JOB DONE in: §f%s §7· FAULT in: §f%s §7· E-STOP zone: §f%s",
                RX[rxGroup()], txGroup(), remote() ? "REMOTE" : "LOCAL", ix("s_onjd", 2) == 1 ? "START" : "ignore", ix("s_onflt", 2) == 1 ? "HOLD" : "ignore", ix("s_ezone", 2) == 1 ? "LINE" : "local"));
        s.line(String.format(Locale.ROOT, "§7Sent §f%d §7· received §f%d §7· hold: %s", txCount, rxCount, busHold ? (busEstop ? "§cLINE E-STOP" : "§6FAULT") : "§anone"));
        s.line("§8Chain: set this machine's TALK group = the next machine's LISTEN group, put the next one in REMOTE with JOB DONE -> START.");
        for (String l : busLog) s.line("§7" + l);
        if (busLog.isEmpty()) s.line("§8(no bus traffic yet)");
        for (SigBus.Sig g : SigBus.Sig.values())
            s.bar(g.label, (sigIn[g.ordinal()] > 0 ? 1 : 0) + (sigOut[g.ordinal()] > 0 ? 1 : 0), 2, sigIn[g.ordinal()] > 0 ? Pg.CYAN : sigOut[g.ordinal()] > 0 ? Pg.AMBER : Pg.GREY,
                    (sigIn[g.ordinal()] > 0 ? "IN " : "") + (sigOut[g.ordinal()] > 0 ? "OUT" : ""));
        s.button("s_rx", "LISTEN " + RX[rxGroup()], Pg.PURPLE).button("s_tx", "TALK " + txGroup(), Pg.PURPLE).button("k_remote", remote() ? "REMOTE" : "LOCAL", remote() ? Pg.GREEN : Pg.GREY)
                .button("s_onjd", ix("s_onjd", 2) == 1 ? "JD->START" : "JD IGNORE", Pg.PURPLE).button("s_onflt", ix("s_onflt", 2) == 1 ? "FAULT HOLD" : "FAULT IGN", Pg.PURPLE)
                .button("s_ezone", ix("s_ezone", 2) == 1 ? "ESTOP LINE" : "ESTOP LOCAL", Pg.PURPLE)
                .button("tx_start", "TX START", Pg.GREEN).button("tx_stop", "TX STOP", Pg.AMBER).button("tx_rcp", "TX RECIPE", Pg.BLUE).button("tx_estop", "TX E-STOP", Pg.RED)
                .button("bus_reset", "BUS RESET", busHold ? Pg.RED : Pg.GREY);
    }

    protected void addResult(String r) { results.add(0, r); while (results.size() > 12) results.remove(results.size() - 1); }

    /** the standard mimic tail: stations as boxes in a row (clickable to their push), output box, flows */
    protected void mimicLine(Pg s, double y, String[] labels, String[] ids, int[] cols) {
        int n = labels.length;
        double w = 90.0 / n;
        for (int i = 0; i < n; i++) {
            Piece p = at(i);
            int c = p == null ? 0x505860 : p.bad ? 0xB02020 : p.fin ? 0x30A050 : cols[i];
            s.box(4 + i * w, y, w - 3, 12, c, labels[i] + (p == null ? "" : "/" + recipes()[Math.floorMod(p.rcp, recipes().length)]), ids[i]);
            if (i > 0) s.pipe(4 + i * w - 3, y + 6, 4 + i * w, y + 6, 0xC0A060, running());
        }
    }

    // ---- wired / console -------------------------------------------------------------------------------------------------------
    @Override public String wiredName() { return title() + " " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %s · good %d rejected %d%s%s", running() ? "RUN" : jobOn ? "HELD" : "idle", jobRcp < 0 ? recipes()[rcp()] : jobName() + " " + jobMade + "/" + jobQty,
                made, rejected, busHold ? " · BUS HOLD" : "", halted().isEmpty() ? "" : " · " + halted());
    }
    @Override public int wiredLamp() { return !live() || busHold || !halted().isEmpty() ? 3 : running() ? 1 : 2; }
    @Override public void gearInfo(Map<String, Object> m) {
        m.put("running", running()); m.put("recipe", recipes()[rcp()]); m.put("job", jobRcp < 0 ? "" : jobName()); m.put("jobMade", jobMade); m.put("jobQty", jobQty);
        m.put("good", made); m.put("rejected", rejected); m.put("queue", queue.size()); m.put("busHold", busHold); m.put("listen", rxGroup()); m.put("talk", txGroup()); m.put("kw", kwNow);
    }

    // ---- save ------------------------------------------------------------------------------------------------------------------
    @Override
    protected final void store(NBTTagCompound t) {
        storeInv(t);
        NBTTagList l = new NBTTagList();
        for (Piece p : line) l.appendTag(p.save());
        t.setTag("line", l);
        int[] q = new int[queue.size() * 2];
        for (int i = 0; i < queue.size(); i++) { q[2 * i] = queue.get(i)[0]; q[2 * i + 1] = queue.get(i)[1]; }
        t.setIntArray("queue", q);
        t.setBoolean("jobOn", jobOn); t.setBoolean("busHold", busHold); t.setBoolean("busEstop", busEstop);
        t.setInteger("jobRcp", jobRcp); t.setInteger("jobQty", jobQty); t.setInteger("jobMade", jobMade); t.setInteger("jobBad", jobBad); t.setInteger("jobsDone", jobsDone);
        t.setInteger("made", made); t.setInteger("rejected", rejected); t.setInteger("txCount", txCount); t.setInteger("rxCount", rxCount);
        t.setString("results", String.join("\n", results));
        t.setString("busLog", String.join("\n", busLog));
        store2(t);
    }

    @Override
    protected final void restore(NBTTagCompound t) {
        restoreInv(t);
        line.clear();
        NBTTagList l = t.getTagList("line", 10);
        for (int i = 0; i < l.tagCount(); i++) line.add(Piece.load(l.getCompoundTagAt(i)));
        queue.clear();
        int[] q = t.getIntArray("queue");
        for (int i = 0; i + 1 < q.length; i += 2) queue.add(new int[]{q[i], q[i + 1]});
        jobOn = t.getBoolean("jobOn"); busHold = t.getBoolean("busHold"); busEstop = t.getBoolean("busEstop");
        jobRcp = t.hasKey("jobRcp") ? t.getInteger("jobRcp") : -1; jobQty = t.getInteger("jobQty"); jobMade = t.getInteger("jobMade"); jobBad = t.getInteger("jobBad"); jobsDone = t.getInteger("jobsDone");
        made = t.getInteger("made"); rejected = t.getInteger("rejected"); txCount = t.getInteger("txCount"); rxCount = t.getInteger("rxCount");
        results.clear(); for (String r : t.getString("results").split("\n")) if (!r.isEmpty()) results.add(r);
        busLog.clear(); for (String r : t.getString("busLog").split("\n")) if (!r.isEmpty()) busLog.addLast(r);
        restore2(t);
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------------------
    protected void spill(ItemStack s) { if (!give(s)) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, s); }
    protected static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
    protected static String fmt(String f, Object... a) { return String.format(Locale.ROOT, f, a); }
    protected static int pct(double v, double max) { return (int) Math.round(clamp(v / max * 100, 0, 100)); }
    /** grade from a 0-100 quality score: A ≥ 80, B ≥ 55, else reject */
    public static String grade(double q) { return q >= 80 ? "A" : q >= 55 ? "B" : ""; }

    static List<String> baseSelftest() {
        List<String> bad = new ArrayList<>(SigBus.selftest());
        if (!grade(85).equals("A") || !grade(60).equals("B") || !grade(40).isEmpty()) bad.add("grade bands");
        Piece p = new Piece(); p.st = 2; p.rcp = 1; p.t = 3.5; p.v("x", 1.25); p.s("w", "oak"); p.reject("why");
        Piece b = Piece.load(p.save());
        if (b.st != 2 || b.rcp != 1 || b.t != 3.5 || b.v("x") != 1.25 || !b.s("w").equals("oak") || !b.bad || !b.why.equals("why")) bad.add("piece save / load");
        return bad;
    }
}
