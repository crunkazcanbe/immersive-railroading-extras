package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.cabinet.Cabinet;
import com.dogpound.railmap.controls.Layout;
import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * /irextras cab7                       every loaded batch 7 A cab block and the loco it is linked to
 * /irextras cab7 loco                  the cab state of the nearest locomotive (mode, notch, brake, HV, faults)
 * /irextras cab7 fault <1-8> on|off    inject / clear a fault on the nearest locomotive (as the switchboard does)
 * /irextras cab7 reset                 FAULT RESET on the nearest locomotive
 * /irextras cab7 selftest              tables, pneumatics, traction gating, fault latching, layouts + cabinet spec, a live look-ahead
 */
public final class Cab7Command {
    private Cab7Command() {}

    public static final String USAGE = "cab7 [loco|fault <1-8> on|off|reset|selftest]";

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0 || !a[0].equalsIgnoreCase("cab7")) return false;
        try { run(w, s, a); } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    static Locomotive nearest(World w, ICommandSender s) {
        Locomotive best = null;
        double bd = 64 * 64;
        net.minecraft.util.math.Vec3d at = s.getPositionVector();
        for (Locomotive l : cam72cam.mod.world.World.get(w).getEntities(Locomotive.class)) {
            double d = at.squareDistanceTo(l.getPosition().x, l.getPosition().y, l.getPosition().z);
            if (!l.isDead() && d < bd) { bd = d; best = l; }
        }
        return best;
    }

    private static void run(World w, ICommandSender s, String[] a) {
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "" -> {
                int n = 0;
                for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                    if (t instanceof TileCab7 c && !t.isInvalid()) {
                        BlockPos p = t.getPos();
                        say(s, "§f" + c.wiredName() + " §7" + p.getX() + "," + p.getY() + "," + p.getZ() + " · " + c.gearState());
                        n++;
                    }
                if (n == 0) say(s, "§7No cab7 blocks loaded");
                say(s, "§7" + USAGE);
            }
            case "loco" -> {
                Locomotive l = nearest(w, s);
                if (l == null) { say(s, "§7No locomotive within 64 blocks"); return; }
                Cab7Data.Unit u = Cab7Data.get(w).peek(l.getUUID());
                if (u == null) { say(s, "§7" + TileCab7.name(l) + ": no cab7 gear has linked to it"); return; }
                StringBuilder why = new StringBuilder();
                double av = Cab7Sim.available(w, l, u, why);
                say(s, "§b" + TileCab7.name(l) + "§7: mode §f" + Cab7Data.MODES[Math.floorMod(u.mode, 5)] + "§7 handle §f" + Cab7Data.NOTCH[Math.max(0, Math.min(10, u.notch))]
                        + String.format(Locale.ROOT, "§7 applied §f%d%%§7 throttle §f%d%%§7 · %d kW", Math.round(u.applied * 100), Math.round(l.getThrottle() * 100), Math.round(u.kw)));
                say(s, String.format(Locale.ROOT, "§7Brake §f%s%s§7 ER %.2f BP %.2f MR %.2f bar · train %d%% ind %d%%", Cab7Data.AUTO[u.autoH], u.cutIn ? "" : " (cut out)", u.er, u.bp,
                        l.getMainAirReservoir() * 10, Math.round(l.getTrainBrakePos() * 100), Math.round(l.getIndependentBrake() * 100)));
                say(s, "§7HV: isolator " + (u.isolClosed ? "closed" : "OPEN") + (u.earthed ? ", EARTHED" : "") + ", LC " + (u.lcClosed ? "closed" : u.lcTrip ? "LOCKED OUT" : "open")
                        + ", modules " + u.modulesOk() + "/4 · available §f" + Math.round(av * 100) + "%" + (why.length() > 0 ? " §e" + why.toString().trim() : ""));
                List<String> f = TileDriverDisplay.faults(w, l, u);
                say(s, f.isEmpty() ? "§aNo faults" : "§cFaults: " + String.join(", ", f));
            }
            case "fault" -> {
                Locomotive l = nearest(w, s);
                if (l == null || a.length < 4) { say(s, "§7/irextras cab7 fault <1-8> on|off (nearest loco)"); return; }
                Faults.F f = Faults.of(Integer.parseInt(a[2]) - 1);
                if (f == null) { say(s, "§c1-8"); return; }
                Cab7Data.Unit u = Cab7Data.get(w).of(l.getUUID());
                boolean on = a[3].equalsIgnoreCase("on");
                if (on) u.inj |= f.bit(); else { u.inj &= ~f.bit(); if (!f.latching) u.latched &= ~f.bit(); }
                com.dogpound.railmap.alarm.Recorder.event(w, TileCab7.name(l) + ": fault " + f.code + " " + f.name + (on ? " INJECTED" : " cleared") + " by command");
                say(s, (on ? "§c" : "§a") + f.sw + " " + f.name + (on ? " injected: §7" + f.symptom : " cleared"));
            }
            case "reset" -> {
                Locomotive l = nearest(w, s);
                if (l == null) { say(s, "§7No locomotive within 64 blocks"); return; }
                say(s, Cab7Sim.reset(w, l, Cab7Data.get(w).of(l.getUUID()), s.getName()));
            }
            case "selftest" -> selftest(w, s);
            default -> say(s, "§7" + USAGE);
        }
    }

    static final String[][] IDS = {
            {"cab_master_controller", "handle", "s_rev", "k_ctl", "sand", "horn", "reset", "sel", "test", "screen", "pwr", "sup", "link", "act", "lc", "slip", "tmhot", "plim", "shunt", "full", "flt",
                    "g_te", "g_kw", "g_spd", "g_tm", "d_n", "d1", "d4"},
            {"cab_air_brake_console", "h_auto", "h_ind", "k_cut", "ack", "sel", "test", "screen", "g_mr", "g_er", "g_bp", "g_bc", "emg", "comp", "lowair", "rel", "flow", "cutl", "dyn", "ovr",
                    "d_auto", "d_ind", "d1", "d3"},
            {"cab_hv_cabinet", "s_isol", "k_earth", "reset", "ack", "sel", "test", "screen", "hvl", "earthl", "lc", "tm1", "tm4", "eflt", "trip", "door", "f_lc", "f_mc1", "f_mc4", "g_kv", "g_amp",
                    "d1", "d4", "m_cab_door1", "m_cab_mcb_tm2", "m_cab_fuse_tm2", "m_cab_mcb_lc"},
            {"cab_driver_display", "page", "enter", "esc", "left", "right", "up", "down", "sel", "test", "screen", "flt", "msg", "d_title", "d1", "d8"},
            {"cab_mode_selector", "s_pre", "confirm", "sel", "test", "screen", "m0", "m4", "pend", "lock", "g_cap", "g_ramp", "g_brk", "d1", "d4"},
            {"cab_shunt_console", "k_shunt", "joy", "center", "s_cmode", "s_cspd", "dm", "estop", "horn", "sel", "test", "screen", "act", "dmw", "pen", "near", "cpl", "stopd", "dirf", "dirr",
                    "g_gap", "g_spd", "d_gap", "d_spd", "d1", "d3"},
            {"cab_fault_board", "k_inst", "s_f1", "s_f8", "t1", "t8", "ack", "info", "clear", "sel", "test", "screen", "inst", "d1", "d6"},
    };

    static void selftest(World w, ICommandSender s) {
        List<String> bad = new ArrayList<>();
        // tables
        if (Cab7Data.MODES.length != 5 || Cab7Data.CAP.length != 5 || Cab7Data.RAMP.length != 5 || Cab7Data.SVC.length != 5) bad.add("mode tables out of step");
        if (Cab7Data.NOTCH.length != 11 || !Cab7Data.NOTCH[1].equals("SHUNT") || !Cab7Data.NOTCH[10].equals("FULL")) bad.add("notch table");
        int bits = 0;
        for (Faults.F f : Faults.F.values()) { if ((bits & f.bit()) != 0) bad.add("fault bit clash " + f); bits |= f.bit(); }
        if (Faults.F.values().length != 8) bad.add("want 8 faults on the board");
        // unit save / load
        Cab7Data.Unit u = new Cab7Data.Unit();
        u.mode = 3; u.notch = 7; u.autoH = 3; u.indH = 2; u.cutIn = true; u.er = 4.2; u.bp = 4.3; u.isolClosed = false; u.earthed = true; u.tmTrip = 5; u.lcTrip = true; u.inj = 0x41; u.latched = 8;
        u.acked.add("T240"); u.log.add("x");
        Cab7Data.Unit r = Cab7Data.Unit.read(u.write());
        if (r.mode != 3 || r.notch != 7 || r.autoH != 3 || r.indH != 2 || !r.cutIn || Math.abs(r.bp - 4.3) > 1e-9 || r.isolClosed || !r.earthed || r.tmTrip != 5 || !r.lcTrip || r.inj != 0x41
                || r.latched != 8 || !r.acked.contains("T240") || r.log.size() != 1) bad.add("unit NBT round trip");
        // traction gating without a cabinet: all of it; faults derate / lock out
        Cab7Data.Unit g = new Cab7Data.Unit();
        if (Math.abs(Cab7Sim.available(w, null, g, null) - 1) > 1e-9) bad.add("no cabinet, no faults should give 100 %");
        g.tmTrip = 2;
        if (Math.abs(Cab7Sim.available(w, null, g, null) - 0.75) > 1e-9) bad.add("one module tripped should give 75 %");
        g.tmTrip = 0; g.inj = Faults.F.SPEED.bit();
        if (Math.abs(Cab7Sim.available(w, null, g, null) - 0.4) > 1e-9) bad.add("speed sensor fault should cap at 40 %");
        g.inj = Faults.F.TMTEMP.bit();
        if (Math.abs(Cab7Sim.available(w, null, g, null) - 0.5) > 1e-9) bad.add("TM temp sensor fault should derate to 50 %");
        g.inj = Faults.F.LINECONT.bit();
        if (Cab7Sim.available(w, null, g, null) != 0) bad.add("line contactor fault should give no traction");
        g.inj = 0; g.lcTrip = true;
        if (Cab7Sim.available(w, null, g, null) != 0) bad.add("a tripped line contactor should give no traction");
        g.lcTrip = false; g.latched = Faults.F.SPEED.bit();
        if (!g.active(Faults.F.SPEED) || g.injected(Faults.F.SPEED)) bad.add("latched vs injected");
        // pneumatics: the train brake follows the pipe reduction, 1.5 bar = full service
        if (Math.abs(Math.max(0, Math.min(1, (5.0 - 3.5) / 1.5)) - 1) > 1e-9 || Math.max(0, Math.min(1, (5.0 - 5.4) / 1.5)) != 0) bad.add("brake pipe -> train brake curve");
        if (Math.abs(Cab7Sim.approach(5.0, 5.4, 1.0) - 5.25) > 1e-9 || Math.abs(Cab7Sim.approach(5.0, 3.0, 1.0) - 4.75) > 1e-9) bad.add("reservoir approach rate");
        // SHUNT hold: pushes when slow, nothing when at speed + over
        Cab7Data.Unit h = new Cab7Data.Unit();
        if (Cab7Sim.shuntHold(h, 0, 10) <= 0) bad.add("shunt hold gives no power from a stand");
        h.shuntI = 0;
        if (Cab7Sim.shuntHold(h, 14, 10) > 0) bad.add("shunt hold powers above its speed");
        if (TileFaultBoard.wrap(Faults.F.INVERTER.procedure, 30).stream().anyMatch(x -> x.length() > 30)) bad.add("procedure wrap over 30 chars");
        // every block's model has the controls the code works, and the HV cabinet's real cabinet spec
        for (String[] b : IDS) {
            Layout l = Layout.of(b[0]);
            if (l.isEmpty()) { bad.add(b[0] + ": no controls layout"); continue; }
            for (int i = 1; i < b.length; i++) if (l.control(b[i]) == null) bad.add(b[0] + ": no control '" + b[i] + "' on the model");
        }
        Cabinet.Spec cs = Cabinet.of("cab_hv_cabinet");
        if (cs == null) bad.add("HV cabinet: no cabinet spec (doors)");
        else for (String fn : new String[]{"ctl", "scr", "main", "lc", "tm1", "tm2", "tm3", "tm4"}) if (cs.index(fn) == 0) bad.add("HV cabinet spec has no function " + fn);
        if (cs != null && cs.index("tm2") != 6) bad.add("TM2 fuse should be FU6 (the procedure says so), is FU" + cs.index("tm2"));
        // live: the nearest loco's look-ahead
        String live = "";
        Locomotive l = nearest(w, s);
        if (l != null) {
            Cab7Sim.Ahead a = Cab7Sim.ahead(w, l, 0, 300);
            if (a.path != null && a.path.length <= 0) bad.add("look-ahead path empty under " + TileCab7.name(l));
            live = ", live look-ahead for " + TileCab7.name(l) + (a.path == null ? " (not on track)" : String.format(Locale.ROOT, " (%.0f m path, %d limits, gap %s)", a.path.length, a.limits.size(),
                    a.gap < 0 ? "clear" : String.format(Locale.ROOT, "%.1f m", a.gap)));
        }
        if (bad.isEmpty()) say(s, "§aCab7 self-test PASSED (tables, unit save, traction gating + fault derates, pneumatics, shunt hold, 7 model layouts, HV cabinet spec" + live + ")");
        else for (String x : bad) say(s, "§cFAIL: " + x);
    }
}
