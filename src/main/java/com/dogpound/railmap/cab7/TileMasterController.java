package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sim.SimData;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;

import java.util.Locale;

/**
 * Master Traction Controller (batch 7 A #1): a notched power handle OFF - SHUNT - 1..8 - FULL on a cab pedestal, with
 * the reverser, a control key, sanders, horn and fault reset. Its handle (drawn swinging through the notches by
 * Cab7Client) sets the notch; Cab7Sim ramps the loco's real throttle toward it at the traction mode's rate, cuts back
 * on wheel slip and hot traction motors, and holds the HV cabinet's limits. Gauges: tractive effort, traction power,
 * speed, motor temperature. 12 V + 120 / 240 V AC.
 */
public class TileMasterController extends TileCab7 {
    public TileMasterController() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Master controller " + pos.getX() + "," + pos.getZ(); }
    @Override protected double watts() { return 150; }

    boolean keyOn() { return ctl.get("k_ctl") == 1; }

    @Override
    protected String press(String id, EntityPlayer who) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        switch (id) {
            case "k_ctl": {
                boolean on = !keyOn();
                ctl.set("k_ctl", on ? 1 : 0);
                if (!on && u != null) { u.notch = 0; if (l != null) l.setThrottle(0); u.applied = 0; }
                if (l != null) Recorder.event(world, name(l) + ": master controller key " + (on ? "ON" : "OFF") + " by " + who(who));
                return on ? "§aController key ON - " + (l == null ? "no locomotive linked" : "driving " + name(l)) : "§eController key OFF - handle to OFF, control released";
            }
            case "s_rev": {
                if (!live()) return "§cNo 12 V / supply - the reverser is electrically locked";
                if (l == null) return "§7No locomotive linked";
                float rv = l.getReverser();
                int p = Math.round(rv) + (who != null && who.isSneaking() ? -1 : 1);
                p = Math.max(-1, Math.min(1, p));
                if (Cab7Sim.kmh(l) > 3 && Math.round(rv) != p) return "§eReverser locked - stop first";
                if (u != null && u.notch > 1) return "§eReverser locked - handle to OFF or SHUNT first";
                l.setReverser(p);
                ctl.set("s_rev", p + 1);
                PackSounds.play(world, pos, "cab.reverser", 0.7f, 1f);
                return "§7Reverser " + new String[]{"REVERSE", "NEUTRAL", "FORWARD"}[p + 1] + " §8(sneak-click for reverse)";
            }
            case "handle": {
                if (!keyOn()) return "§eController key is OFF - turn the CONTROL key first";
                if (l == null || u == null) return "§7No locomotive linked";
                int was = u.notch, n = Math.max(0, Math.min(10, was + (who != null && who.isSneaking() ? -1 : 1)));
                if (n > 1 && Math.abs(l.getReverser()) < 0.5f) return "§eReverser in NEUTRAL - set FORWARD or REVERSE before taking power";
                if (n > was && u.emgByUs) return "§cEmergency brake applied - no power until it is released";
                if (n > was && u.penalty) return "§cPenalty brake from the shunting console - reset it first";
                u.notch = n;
                if (n == 0) { u.applied = 0; l.setThrottle(0); }
                ctl.set("notch", n);
                PackSounds.play(world, pos, "cab.notch", 0.7f, 0.9f + n * 0.02f);
                if (n == 10) { Recorder.event(world, name(l) + ": FULL power (mode cap overridden) by " + who(who)); u.note(world, "FULL POWER"); }
                return "§7Power handle " + Cab7Data.NOTCH[n] + (n == 1 ? " §8(holds ~10 km/h)" : n == 10 ? " §6(mode power cap overridden)" : "") + " §8(sneak-click to notch back)";
            }
            case "sand": {
                if (l == null) return "§7No locomotive linked";
                SimData.get(world).of(l.getUUID()).sandHold = 3;
                return l.prideSandLevel() <= 0 && l.prideSandLevel() > -1 ? "§cSandbox empty" : "§7Sanders 3 s";
            }
            case "horn": if (l != null) l.setHorn(10, who == null ? null : who.getUniqueID()); return "";
            case "reset": return l == null || u == null ? "§7No locomotive linked" : Cab7Sim.reset(world, l, u, who(who));
            default: return null;
        }
    }

    @Override
    protected void refresh(Locomotive l, Cab7Data.Unit u) {
        boolean on = live() && keyOn() && l != null;
        put("notch", u == null ? 0 : u.notch);
        if (u != null && on) { u.ctlAt = world.getTotalWorldTime(); u.ctlPos = pos.toLong(); }
        if (l != null) put("s_rev", Math.round(l.getReverser()) + 1);
        SimData.Car c = l == null ? null : SimData.get(world).peek(l.getUUID());
        double kmh = l == null ? 0 : Cab7Sim.kmh(l);
        boolean spdBad = u != null && u.active(Faults.F.SPEED);
        double tm = c == null || Double.isNaN(c.tmC) ? 0 : c.tmC;
        if (u != null && u.active(Faults.F.TMTEMP)) tm = 255;
        StringBuilder why = new StringBuilder();
        double avail = l == null || u == null ? 0 : Cab7Sim.available(world, l, u, why);
        put("act", on);
        put("lc", u != null && u.lcClosed);
        put("slip", c != null && c.slip);
        put("tmhot", tm > 170);
        put("plim", u != null && (u.capped || avail < 1));
        put("shunt", u != null && u.notch == 1);
        put("full", u != null && u.notch == 10);
        put("flt", u != null && (u.lcTrip || u.tmTrip != 0 || u.inj != 0 || u.latched != 0));
        put("g_te", u == null ? 0 : (int) Math.round(u.tePct));
        put("g_kw", u == null ? 0 : (int) Math.round(Math.min(100, u.kw / 30)));   // 0..3000 kW
        put("g_spd", spdBad ? 0 : (int) Math.round(kmh));
        put("g_tm", (int) Math.round(tm));
        text("d_n", u == null ? "" : on ? Cab7Data.NOTCH[Math.max(0, Math.min(10, u.notch))] : "KEY");
        if (l == null || u == null) { lines("NO LOCOMOTIVE", "WITHIN " + Cab7Config.reach + " BLOCKS", "", ""); return; }
        String status = !keyOn() ? "CONTROL KEY OFF" : u.slipCut ? "WHEEL SLIP - POWER CUT" : u.tmCut ? "TM HOT - DERATED" : why.length() > 0 ? why.toString().trim() : u.capped ? "MODE POWER CAP" : "READY";
        lines(cut(name(l), 18) + " " + Cab7Data.MODES[Math.floorMod(u.mode, 5)],
                String.format(Locale.ROOT, "PWR %d KW TE %d%%", Math.round(u.kw), Math.round(u.tePct)),
                spdBad ? String.format(Locale.ROOT, "SPD --- ACC %+.2f", u.accel) : String.format(Locale.ROOT, "SPD %d ACC %+.2f M/S2", Math.round(kmh), u.accel),
                status);
    }

    @Override
    protected String state(Locomotive l, Cab7Data.Unit u) {
        return (keyOn() ? "key ON" : "key off") + " · " + Cab7Data.NOTCH[Math.max(0, Math.min(10, u.notch))] + " · " + Math.round(u.kw) + " kW";
    }

    @Override
    protected Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u) {
        Scr s = new Scr("Master Traction Controller", l == null ? "§7not linked" : "§f" + name(l), page, "CONTROLLER", "TRACTION", "LOG");
        if (l == null || u == null) return s;
        SimData.Car c = SimData.get(world).peek(l.getUUID());
        StringBuilder why = new StringBuilder();
        double avail = Cab7Sim.available(world, l, u, why);
        int mode = Math.floorMod(u.mode, 5);
        switch (page) {
            case 1 -> {
                double tm = c == null || Double.isNaN(c.tmC) ? 0 : c.tmC;
                s.bar("TRACTIVE EFFORT", u.tePct, 100, 0x3080D0, Math.round(u.tePct) + " %");
                s.bar("TRACTION POWER", u.kw, 3000, 0x30A050, Math.round(u.kw) + " kW");
                s.bar("APPLIED THROTTLE", u.applied, 1, 0xC09020, Math.round(u.applied * 100) + " %");
                s.bar("TM TEMPERATURE", u.active(Faults.F.TMTEMP) ? 255 : tm, 250, tm > 170 ? 0xB02020 : 0x30A050, (u.active(Faults.F.TMTEMP) ? "255 (sensor?)" : Math.round(tm) + " C"));
                s.line(String.format(Locale.ROOT, "§7Acceleration §f%+.2f m/s²   §7adhesion §f%d %%   §7wheel slip §f%s", u.accel, Math.round(l.adhesionCoefficient() * 100), c != null && c.slip ? "§cSLIPPING" : "no"));
                s.line("§7Sanders: §f" + (c != null && c.autoSand ? "AUTO" : "manual") + "   §7traction control: §f" + (c != null && c.tractionControl ? "ON" : "OFF"));
            }
            case 2 -> { for (String x : u.log) s.line("§7" + x); if (u.log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.line("§7Handle: §f§l" + Cab7Data.NOTCH[Math.max(0, Math.min(10, u.notch))] + "   §7key: §f" + (keyOn() ? "ON" : "OFF") + "   §7reverser: §f" + new String[]{"REVERSE", "NEUTRAL", "FORWARD"}[Math.round(l.getReverser()) + 1]);
                s.line("§7Mode: §f" + Cab7Data.MODES[mode] + String.format(Locale.ROOT, "   §7ramp §f%.0f %%/s   §7power cap §f%d %%", Cab7Data.RAMP[mode] * 100, Math.round(Cab7Data.CAP[mode] * 100)));
                s.line("§7HV available: §f" + Math.round(avail * 100) + " %" + (why.length() > 0 ? " §e(" + why.toString().trim() + ")" : ""));
                s.line("§7Line contactor: " + (u.lcClosed ? "§aCLOSED" : "§7open") + "   §7modules OK: §f" + u.modulesOk() + "/4");
                if (u.slipCut) s.line("§eWheel slip: traction control is cutting power");
                if (u.tmCut) s.line("§eTraction motors hot: power derated");
                s.bar("THROTTLE", u.applied, 1, 0xC09020, Math.round(u.applied * 100) + " % of " + Math.round(Math.min(avail * (u.notch == 10 ? 1 : Cab7Data.CAP[mode]), 1) * 100) + " %");
                s.button("handle", "NOTCH +", Scr.GREEN).button("off", "HANDLE OFF", Scr.RED).button("reset", "FAULT RESET", Scr.AMBER).button("sand", "SAND", Scr.BLUE);
            }
        }
        return s;
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.equals("off")) {
            Locomotive l = loco();
            if (l != null) { Cab7Data.Unit u = Cab7Data.get(world).of(l.getUUID()); u.notch = 0; u.applied = 0; l.setThrottle(0); ctl.set("notch", 0); controlsChanged(); }
            PackSounds.play(world, pos, "cab.notch", 0.7f, 0.8f);
            return "§7Power handle OFF";
        }
        return super.screenAction(p, page, a);
    }
}
