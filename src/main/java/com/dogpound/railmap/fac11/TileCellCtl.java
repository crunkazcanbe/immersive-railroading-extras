package com.dogpound.railmap.fac11;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.program.ProgramData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Production Cell Controller (her ChatGPT factory list #30, 12-11): makes the machines round it ONE modular cell - the
 * way real plants are built from cells that can be added, chained and locked out on their own.
 * <ul>
 *   <li>The cell = every machine within the CELL SIZE (4 / 6 / 8 / 12 blocks each way, ±4 up and down).</li>
 *   <li>CYCLE START starts them one after another (2 s apart, nearest first = upstream first); CYCLE STOP stops them in
 *   reverse. E-STOP mushroom: every machine of the cell E-stopped.</li>
 *   <li>MODE: AUTO (runs, guarded), MANUAL (each machine from its own panel, no guarding), MAINT = LOCKOUT: everything
 *   held stopped, starts refused - safe to work inside.</li>
 *   <li>GUARDING: in AUTO the area scanner stops the whole cell when a person walks into it while it runs (a protective
 *   stop, not an E-stop) - CELL GUARD alarm; RESET + CYCLE START to go again.</li>
 *   <li>RUN PERMIT: a Logic Controller / desk channel (CH 1-8, or none). Chain cells: cell 2's permit = the channel cell 1
 *   puts its RUNNING on (OUT CH) - the line starts and stops as one.</li>
 *   <li>The andon stack light: green running, amber starting / stopping / manual, red fault / guard / E-stop, blue
 *   lockout. Counters: machines, running, faults, the cell's availability.</li>
 * </ul>
 * 12 V + 120 / 240 V AC. Telemetry (Logic Controller "Machine value" / touch screens): running, state, machines, faults.
 */
public class TileCellCtl extends DcsTile {
    static final int[] SIZE = {4, 6, 8, 12};
    static final String[] MODE = {"AUTO", "MANUAL", "MAINT"};
    final List<Long> seen = new ArrayList<>();
    /** sequencing: +1 starting, -1 stopping, 0 idle; idx = next machine */
    int seq, idx, wait;
    boolean cycleOn, guardTrip;
    long runTicks, onTicks;
    long sel;

    @Override public String wiredName() { return "Production cell " + tag(); }
    @Override protected double watts() { return 140; }
    int size() { return SIZE[Math.floorMod(ctl.get("s_size"), SIZE.length)]; }
    int mode() { return Math.floorMod(ctl.get("s_mode"), MODE.length); }
    int permitCh() { return Math.floorMod(ctl.get("s_perm"), 9); }
    int outCh() { return Math.floorMod(ctl.get("s_out"), 9); }
    boolean permit() { return permitCh() == 0 || ProgramData.get(world).ch(permitCh()); }
    AxisAlignedBB zone() { int r = size(); return new AxisAlignedBB(pos.add(-r, -4, -r), pos.add(r + 1, 5, r + 1)); }

    List<Plant> cell() {
        List<Plant> l = new ArrayList<>();
        for (long p : seen) { Plant x = Plant.at(world, BlockPos.fromLong(p)); if (x != null) l.add(x); }
        return l;
    }

    String state(List<Plant> l) {
        if (mode() == 2) return "LOCKOUT";
        if (ctl.get("m_estop") == 1) return "E-STOP";
        if (guardTrip) return "GUARD STOP";
        for (Plant p : l) { String s = p.state(); if (!s.equals("RUN") && !s.equals("STOP")) return "FAULT"; }
        if (seq == 1) return "STARTING";
        if (seq == -1) return "STOPPING";
        int run = 0; for (Plant p : l) if (p.running()) run++;
        return run == 0 ? "STOPPED" : run == l.size() ? "RUNNING" : "PART RUN";
    }

    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : state(cell()) + " · " + seen.size() + " machines · " + MODE[mode()] + (permit() ? "" : " · NO PERMIT"); }
    @Override public int wiredLamp() { String s = state(cell()); return !live() ? 3 : s.equals("FAULT") || s.equals("GUARD STOP") || s.equals("E-STOP") ? 2 : 1; }

    @Override
    public void gearInfo(Map<String, Object> m) {
        List<Plant> l = cell();
        int run = 0, flt = 0; for (Plant p : l) { if (p.running()) run++; String s = p.state(); if (!s.equals("RUN") && !s.equals("STOP")) flt++; }
        m.put("machines", l.size()); m.put("runningCount", run); m.put("running", run > 0 && run == l.size() ? 1 : 0); m.put("faults", flt);
        m.put("state", state(l)); m.put("mode", MODE[mode()]); m.put("availability", onTicks == 0 ? 0 : Math.round(runTicks * 100.0 / onTicks));
    }

    @Override
    protected void second() {
        boolean on = live();
        if (age % 100 < 20 || seen.isEmpty()) { seen.clear(); for (Plant p : Plant.scan(world, pos, size() + 24)) { int[] b = p.bounds(); if (zone().intersects(new AxisAlignedBB(b[0], b[1], b[2], b[3] + 1, b[4] + 1, b[5] + 1))) seen.add(p.pos.toLong()); } }
        List<Plant> l = cell();
        int run = 0; for (Plant p : l) if (p.running()) run++;
        if (on) { onTicks++; if (run > 0 && run == l.size()) runTicks++; }
        // lockout: everything held stopped
        if (mode() == 2) { seq = 0; cycleOn = false; for (Plant p : l) if (p.running()) p.press("stop"); }
        // guarding: a person inside a running AUTO cell
        if (on && mode() == 0 && run > 0 && !guardTrip && ctl.get("k_mute") == 0) {
            List<EntityPlayer> in = world.getEntitiesWithinAABB(EntityPlayer.class, zone(), x -> x != null && !x.isSpectator());
            if (!in.isEmpty()) {
                guardTrip = true; cycleOn = false; seq = 0;
                for (Plant p : l) if (p.running()) p.press("stop");
                event("GUARD STOP: " + in.get(0).getName() + " entered the running cell");
                world.playSound(null, pos, net.minecraft.init.SoundEvents.BLOCK_NOTE_BASS, net.minecraft.util.SoundCategory.BLOCKS, 1.5f, 0.5f);
            }
        }
        // run permit lost: a cycle stop
        if (on && cycleOn && !permit()) { cycleOn = false; seq = -1; idx = l.size() - 1; note("RUN PERMIT CH" + permitCh() + " lost - cycle stop"); }
        // the start / stop sequence, a machine every 2 s
        if (on && seq != 0 && --wait <= 0) {
            wait = 2;
            if (seq == 1) {
                if (idx >= l.size()) { seq = 0; note("CYCLE START complete: " + l.size() + " machines running"); }
                else { Plant p = l.get(idx++); if (!p.running()) p.press("start"); }
            } else {
                if (idx < 0) { seq = 0; note("CYCLE STOP complete"); }
                else { Plant p = l.get(Math.min(idx--, l.size() - 1)); if (p.running()) p.press("stop"); }
            }
        }
        if (outCh() > 0) { boolean r = on && run > 0 && run == l.size(); ProgramData pd = ProgramData.get(world); if (pd.ch(outCh()) != r) pd.setChannel(outCh(), r); }
        String st = state(l);
        alarm("guard", on && guardTrip, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CELL GUARD STOP at production cell " + tag() + " - someone walked into the running cell; RESET then CYCLE START");
        alarm("fault", on && st.equals("FAULT"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "MACHINE FAULT in production cell " + tag());
        boolean blink = age % 40 < 20;
        put("grnL", on && st.equals("RUNNING"));
        put("ambL", on && (st.equals("STARTING") || st.equals("STOPPING") || st.equals("PART RUN") || mode() == 1) && (blink || mode() == 1));
        put("redL", on && (st.equals("FAULT") || st.equals("GUARD STOP") || st.equals("E-STOP")) && (blink || !st.equals("GUARD STOP")));
        put("bluL", on && mode() == 2);
        put("permL", on && permit()); put("outL", on && outCh() > 0 && run > 0 && run == l.size());
        text("d_state", on ? st : "");
        text("d_count", on ? l.size() + " MCH " + run + " RUN" : "");
        text("d_cfg", on ? MODE[mode()] + " R" + size() + (permitCh() > 0 ? " P" + permitCh() : "") + (outCh() > 0 ? " O" + outCh() : "") : "");
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        int n = switch (id) { case "s_size" -> SIZE.length; case "s_mode" -> MODE.length; case "s_perm", "s_out" -> 9; default -> 0; };
        if (id.equals("m_estop")) {
            ctl.set(id, ctl.get(id) == 1 ? 0 : 1);
            if (ctl.get(id) == 1) { seq = 0; cycleOn = false; for (Plant x : cell()) x.press("estop"); event("CELL E-STOP by " + who(p)); return "§c§lCELL E-STOP"; }
            return "§eE-stop released - RESET the cell";
        }
        if (n == 0) return null;
        ctl.set(id, Math.floorMod(ctl.get(id) + (p != null && p.isSneaking() ? -1 : 1), n));
        seen.clear();
        String what = switch (id) { case "s_size" -> "CELL SIZE ±" + size() + " blocks"; case "s_mode" -> "MODE " + MODE[mode()] + (mode() == 2 ? " - LOCKED OUT, safe to work inside" : ""); case "s_perm" -> permitCh() == 0 ? "RUN PERMIT: none" : "RUN PERMIT from channel " + permitCh(); default -> outCh() == 0 ? "OUT: none" : "RUNNING goes out on channel " + outCh(); };
        event(what + " (" + who(p) + ")");
        return "§e" + what;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        List<Plant> l = cell();
        switch (id) {
            case "cstart": {
                if (mode() == 2) return "§9Cell LOCKED OUT (MAINT) - turn MODE to AUTO first";
                if (ctl.get("m_estop") == 1) return "§cE-STOP is pressed";
                if (guardTrip) return "§cGUARD STOP - RESET first";
                if (!permit()) return "§cNo RUN PERMIT on channel " + permitCh();
                if (l.isEmpty()) return "§7No machines in the cell";
                cycleOn = true; seq = 1; idx = 0; wait = 0;
                event("CYCLE START (" + who(p) + ")");
                return "§aCycle start: " + l.size() + " machines, one every 2 s";
            }
            case "cstop": cycleOn = false; seq = -1; idx = l.size() - 1; wait = 0; event("CYCLE STOP (" + who(p) + ")"); return "§eCycle stop";
            case "rst": {
                guardTrip = false;
                int n = 0; for (Plant x : l) if (x.estopped() || x.tripped()) { x.resetEsd(); n++; }
                event("CELL RESET (" + who(p) + ")");
                return "§aCell reset" + (n > 0 ? " - " + n + " machine(s) reset" : "");
            }
            default:
                if (id.startsWith("sel:")) { sel = Long.parseLong(id.substring(4)); jump = true; return ""; }
                if (id.startsWith("fp:")) {
                    Plant x = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
                    if (x == null) return "§cSelect a machine first";
                    if (id.equals("fp:start") && mode() == 2) return "§9Cell LOCKED OUT";
                    return x.command(id.substring(3), p);
                }
                return null;
        }
    }

    boolean jump;

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        if (jump) { jump = false; page = 1; }
        List<Plant> l = cell();
        String st = state(l);
        Pg s = new Pg("Production Cell " + tag(), Recorder.clock(world, world.getTotalWorldTime()) + " " + st, page, "CELL", "FACEPLATE", "EVENTS");
        switch (page) {
            case 1 -> { Plant x = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel)); if (x == null) s.line("§7Pick a machine on CELL"); else x.faceplate(s, world); }
            case 2 -> { for (String e : log) s.line("§7" + e); }
            default -> {
                s.line(String.format(Locale.ROOT, "§f%s§7 · mode %s · ±%d blocks · permit %s · out %s · availability %d %%", st, MODE[mode()], size(), permitCh() == 0 ? "none" : "CH" + permitCh() + (permit() ? " §aON§7" : " §cOFF§7"), outCh() == 0 ? "none" : "CH" + outCh(), onTicks == 0 ? 0 : runTicks * 100 / onTicks));
                double w = l.isEmpty() ? 20 : Math.min(20, 96.0 / l.size());
                for (int i = 0; i < l.size(); i++) {
                    Plant x = l.get(i);
                    double bx = 2 + i * w;
                    s.box(bx, 18, w - 3, 12, x.colour(), (i + 1) + " " + x.name().replaceAll(" -?\\d+,-?\\d+$", "") + "/" + x.state(), "sel:" + x.pos.toLong());
                    if (i > 0) s.pipe(bx - 3, 24, bx, 24, x.running() ? Pg.GREEN : Pg.GREY, x.running());
                }
                s.button("cstart", "CYCLE START", Pg.GREEN).button("cstop", "CYCLE STOP", Pg.GREY).button("rst", "RESET", Pg.BLUE);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) { t.setBoolean("cyc", cycleOn); t.setBoolean("guard", guardTrip); t.setLong("run", runTicks); t.setLong("on", onTicks); t.setLong("sel", sel); }

    @Override
    protected void restore(NBTTagCompound t) { cycleOn = t.getBoolean("cyc"); guardTrip = t.getBoolean("guard"); runTicks = t.getLong("run"); onTicks = t.getLong("on"); sel = t.getLong("sel"); }
}
