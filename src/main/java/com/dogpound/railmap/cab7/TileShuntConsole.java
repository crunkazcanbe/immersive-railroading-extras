package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;

import java.util.Locale;

/**
 * Shunting Joystick Console (batch 7 A #8): a spring-centred joystick (push forward / pull back through three speed
 * steps each way - COUPLE speed, 5 km/h, full shunt speed), SHUNT CONTROL key, COUPLING mode (AUTO slows the loco down
 * the real braking curve to the target coupling speed as it closes on the next vehicle, then stops it once coupled),
 * the target coupling speed, the live distance to the next vehicle along the track, a DEADMAN button (no press for
 * Cab7Config.deadmanS while moving: buzzer, then a penalty brake that latches until reset at a stand) and an E-STOP.
 * The loco is driven through Cab7Sim (throttle + independent brake). 12 V + 120 / 240 V AC.
 */
public class TileShuntConsole extends TileCab7 {
    static final String[] CSPD = {"2", "3", "4", "5"};
    private long lastBuzz, coupledFlash;

    public TileShuntConsole() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Shunting console " + pos.getX() + "," + pos.getZ(); }
    @Override protected double watts() { return 80; }

    boolean on() { return ctl.get("k_shunt") == 1; }
    int joy() { return Math.max(-3, Math.min(3, ctl.get("joy"))); }
    double coupleKmh() { return Integer.parseInt(CSPD[Math.floorMod(ctl.get("s_cspd"), 4)]); }
    boolean autoCouple() { return Math.floorMod(ctl.get("s_cmode"), 2) == 1; }

    double stepKmh(int s) { return s <= 0 ? 0 : s == 1 ? coupleKmh() : s == 2 ? Math.min(5, Cab7Config.shuntMaxKmh) : Cab7Config.shuntMaxKmh; }

    @Override
    protected String press(String id, EntityPlayer who) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        long now = world.getTotalWorldTime();
        if (u != null) u.lastDm = Math.max(u.lastDm, id.equals("joy") || id.equals("dm") ? now : u.lastDm);
        switch (id) {
            case "k_shunt": {
                boolean o = !on();
                ctl.set("k_shunt", o ? 1 : 0);
                ctl.set("joy", 0);
                if (u != null) { u.lastDm = now; u.carsBefore = l.getTrain(false).size(); }
                if (l != null) Recorder.event(world, name(l) + ": shunting console " + (o ? "IN CONTROL" : "released") + " by " + who(who));
                return o ? "§aShunting console in control of " + (l == null ? "nothing (no loco linked)" : name(l)) : "§eShunting console released - loco stopped";
            }
            case "joy": {
                if (!on()) return "§eTurn the SHUNT CONTROL key first";
                if (l == null || u == null) return "§7No locomotive linked";
                if (u.penalty) return "§cPenalty brake latched - stop, joystick centre, press DEADMAN to reset";
                int j = Math.max(-3, Math.min(3, joy() + (who != null && who.isSneaking() ? -1 : 1)));
                if (Integer.signum(j) != 0 && Integer.signum(joy()) != 0 && Integer.signum(j) != Integer.signum(joy())) j = 0;   // through centre
                if (j != 0 && Cab7Sim.kmh(l) > 0.5 && Integer.signum(j) != Math.round(Math.signum(l.getReverser()))) return "§eStop before changing direction";
                ctl.set("joy", j);
                u.carsBefore = l.getTrain(false).size();
                PackSounds.play(world, pos, "ctl.lever", 0.5f, 1.2f);
                return "§7Joystick " + (j == 0 ? "CENTRE (stop)" : (j > 0 ? "FORWARD " : "REVERSE ") + Math.abs(j) + " - " + Math.round(stepKmh(Math.abs(j))) + " km/h") + " §8(sneak-click pulls back)";
            }
            case "center": ctl.set("joy", 0); return "§7Joystick CENTRE - stopping";
            case "dm": {
                if (u == null || l == null) return "§7No locomotive linked";
                u.dmWarn = false;
                if (u.penalty) {
                    if (Cab7Sim.kmh(l) > 0.5 || joy() != 0 || ctl.get("estop") == 1) return "§cPenalty reset needs: stopped, joystick centre, E-STOP released";
                    u.penalty = false;
                    if (!(u.cutIn && now - u.brakeAt < Cab7Sim.CLAIM)) l.setTrainBrake(0);
                    Recorder.event(world, name(l) + ": shunting penalty brake reset by " + who(who));
                    u.note(world, "PENALTY RESET");
                    return "§aPenalty brake reset";
                }
                return "";
            }
            case "estop": {
                boolean in = ctl.get("estop") != 1;
                ctl.set("estop", in ? 1 : 0);
                if (in && l != null && u != null) {
                    penalty(l, u, "E-STOP pressed at the shunting console by " + who(who));
                    PackSounds.play(world, pos, "cab.brake_emergency", 1f, 1f);
                    return "§c§lE-STOP - emergency brake";
                }
                return "§7E-STOP released (twist) - press DEADMAN at a stand to reset";
            }
            case "horn": if (l != null) l.setHorn(10, who == null ? null : who.getUniqueID()); return "";
            default: return null;
        }
    }

    void penalty(Locomotive l, Cab7Data.Unit u, String why) {
        if (u.penalty) return;
        u.penalty = true;
        ctl.set("joy", 0);
        l.setThrottle(0);
        l.setTrainBrake(1);
        l.setIndependentBrake(1);
        Recorder.event(world, name(l) + ": " + why + String.format(Locale.ROOT, " at %.1f km/h", Cab7Sim.kmh(l)));
        u.note(world, "PENALTY: " + why);
    }

    @Override
    protected void refresh(Locomotive l, Cab7Data.Unit u) {
        put("joyv", joy() + 3);
        long now = world.getTotalWorldTime();
        boolean act = live() && on() && l != null && u != null;
        put("act", act);
        if (l == null || u == null) { put("near", false); lines("NO LOCOMOTIVE", "WITHIN " + Cab7Config.reach + " BLOCKS", ""); text("d_gap", "---"); return; }
        double kmh = Cab7Sim.kmh(l);
        int dir = joy() != 0 ? Integer.signum(joy()) : l.getReverser() < -0.1f ? -1 : 1;
        Cab7Sim.Ahead a = Cab7Sim.ahead(world, l, dir, 150);
        u.gap = a.gap;
        double want = stepKmh(Math.abs(joy()));
        String why = "";
        if (autoCouple() && a.gap >= 0 && want > 0) {
            double allowed = coupleKmh() + Math.sqrt(2 * 0.25 * Math.max(0, a.gap - 1.5)) * 3.6;   // the braking curve down to coupling speed
            if (allowed < want) { want = allowed; why = "BRAKING CURVE"; }
        }
        int cars = l.getTrain(false).size();
        if (act && u.carsBefore > 0 && cars > u.carsBefore) {
            Recorder.event(world, name(l) + String.format(Locale.ROOT, ": COUPLED to %s at %.1f km/h (shunting console)", a.gapWhat.isEmpty() ? "a vehicle" : a.gapWhat, kmh));
            u.note(world, String.format(Locale.ROOT, "COUPLED AT %.1f KM/H%s", kmh, kmh > coupleKmh() + 1 ? " - TOO FAST" : ""));
            PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f);
            coupledFlash = now + 100;
            if (autoCouple()) ctl.set("joy", 0);
            want = autoCouple() ? 0 : want;
        }
        if (cars != u.carsBefore) u.carsBefore = cars;
        if (act) {
            u.shuntAt = now; u.shuntPos = pos.toLong();
            u.shuntDir = joy() == 0 ? 0 : Integer.signum(joy());
            u.shuntKmh = joy() == 0 ? 0 : want;
            // deadman
            if (kmh > 0.5 && !u.penalty) {
                long idle = now - u.lastDm, lim = Cab7Config.deadmanS * 20L;
                u.dmWarn = idle > lim;
                if (u.dmWarn && now - lastBuzz >= 20) { lastBuzz = now; PackSounds.play(world, pos, "buzzer", 0.9f, 1.2f); }
                if (idle > lim + 100) penalty(l, u, "DEADMAN not acknowledged - penalty brake");
            } else { u.dmWarn = false; if (kmh <= 0.5) u.lastDm = Math.max(u.lastDm, now - Cab7Config.deadmanS * 10L); }
        }
        put("dmw", act && u.dmWarn);
        put("pen", u.penalty);
        put("near", a.gap >= 0 && a.gap < 20);
        put("cpl", now < coupledFlash);
        put("stopd", kmh < 0.3);
        put("dirf", l.getReverser() > 0.5f);
        put("dirr", l.getReverser() < -0.5f);
        put("g_gap", a.gap < 0 ? 100 : (int) Math.round(Math.min(100, a.gap)));
        put("g_spd", (int) Math.round(Math.min(20, kmh)));
        text("d_gap", a.gap < 0 ? "CLEAR" : String.format(Locale.ROOT, "%.1f M", a.gap));
        text("d_spd", u.active(Faults.F.SPEED) ? "---" : String.format(Locale.ROOT, "%.1f", kmh));
        lines(cut(name(l), 18) + (act ? " SHUNT" : " IDLE"),
                (joy() == 0 ? "STOP" : (joy() > 0 ? "FWD " : "REV ") + Math.round(want * 10) / 10.0 + " KM/H") + (autoCouple() ? " AUTO CPL " + CSPD[Math.floorMod(ctl.get("s_cspd"), 4)] : ""),
                u.penalty ? "PENALTY - RESET AT STAND" : u.dmWarn ? "DEADMAN!" : a.gap >= 0 ? cut((a.gapWhat.isEmpty() ? "VEHICLE" : a.gapWhat.toUpperCase(Locale.ROOT)), 16) + " " + why : "TRACK CLEAR 150 M");
    }

    @Override
    protected String state(Locomotive l, Cab7Data.Unit u) {
        return (on() ? "IN CONTROL" : "released") + " · joystick " + joy() + (u.penalty ? " · PENALTY" : "") + (u.gap >= 0 ? String.format(Locale.ROOT, " · next vehicle %.1f m", u.gap) : "");
    }

    @Override
    protected Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u) {
        Scr s = new Scr("Shunting Joystick Console", l == null ? "§7not linked" : "§f" + name(l), page, "SHUNTING", "LOG");
        if (l == null || u == null) return s;
        if (page == 1) { for (String x : u.log) s.line("§7" + x); if (u.log.isEmpty()) s.line("§8(no events yet)"); return s; }
        double kmh = Cab7Sim.kmh(l);
        s.line("§7Control: " + (on() ? "§aSHUNT CONSOLE" : "§7released") + "   §7joystick: §f" + (joy() == 0 ? "CENTRE" : (joy() > 0 ? "FWD " : "REV ") + Math.abs(joy())));
        s.line("§7Coupling: §f" + (autoCouple() ? "AUTO" : "OFF") + "   §7target coupling speed: §f" + CSPD[Math.floorMod(ctl.get("s_cspd"), 4)] + " km/h");
        s.line(u.gap >= 0 ? String.format(Locale.ROOT, "§7Next vehicle: §f%s §7in §f%.1f m", u.gap >= 0 ? (TileCab7.cut(Cab7Sim.ahead(world, l, 0, 150).gapWhat, 30)) : "", u.gap) : "§7Track clear for 150 m");
        if (u.penalty) s.line("§c§lPENALTY BRAKE §r§c- stop, joystick centre, E-STOP out, then DEADMAN");
        else if (u.dmWarn) s.line("§e§lDEADMAN - press it now");
        s.bar("SPEED", kmh, 20, 0x3080D0, String.format(Locale.ROOT, "%.1f km/h", kmh));
        s.bar("DISTANCE", u.gap < 0 ? 100 : Math.min(100, u.gap), 100, u.gap >= 0 && u.gap < 10 ? 0xC09020 : 0x30A050, u.gap < 0 ? "clear" : String.format(Locale.ROOT, "%.1f m", u.gap));
        s.button("joy", "PUSH FWD", Scr.GREEN).button("center", "CENTRE", Scr.AMBER).button("dm", "DEADMAN", Scr.AMBER).button("estop", "E-STOP", Scr.RED);
        return s;
    }
}
