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
 * Traction Mode Selector (batch 7 A #5): a big five-way rotary (FREIGHT / PASSENGER / HEAVY HAUL / LOW ADHESION /
 * ECONOMY) and a CONFIRM button - the mode only changes at a stand or with power off (an interlock lamp says so). The
 * mode really changes the loco: the controller's power ramp (acceleration) and power cap, the brake valve's service
 * application rate, heavy-haul dynamic-brake blending, and in LOW ADHESION the automatic sanders, traction control and
 * wheel-slide protection are forced on. 12 V + 120 / 240 V AC.
 */
public class TileModeSelector extends TileCab7 {
    public TileModeSelector() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Traction mode selector " + pos.getX() + "," + pos.getZ(); }
    @Override protected double watts() { return 40; }

    int pre() { return Math.floorMod(ctl.get("s_pre"), 5); }

    static boolean canChange(Locomotive l, Cab7Data.Unit u) { return Cab7Sim.kmh(l) < 1 || u.notch <= 1 && l.getThrottle() < 0.01f; }

    @Override
    protected String press(String id, EntityPlayer who) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        switch (id) {
            case "s_pre": {
                ctl.set("s_pre", (pre() + (who != null && who.isSneaking() ? 4 : 1)) % 5);
                return "§7Preselected §f" + Cab7Data.MODES[pre()] + (u != null && pre() != u.mode ? " §e- press CONFIRM" : "");
            }
            case "confirm": {
                if (l == null || u == null) return "§7No locomotive linked";
                if (pre() == u.mode) return "§7Already in " + Cab7Data.MODES[u.mode];
                if (!canChange(l, u)) return "§cMode change interlocked - stop, or shut off power (handle OFF), then CONFIRM";
                return apply(l, u, pre(), who(who));
            }
            default: return null;
        }
    }

    String apply(Locomotive l, Cab7Data.Unit u, int mode, String who) {
        int was = u.mode;
        u.mode = mode;
        SimData.Car c = SimData.get(world).of(l.getUUID());
        if (mode == 3) { c.autoSand = true; c.tractionControl = true; if (!u.active(Faults.F.SPEED)) c.wsp = true; }
        SimData.get(world).markDirty();
        Cab7Data.get(world).markDirty();
        PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1f);
        Recorder.event(world, name(l) + ": traction mode " + Cab7Data.MODES[was] + " -> " + Cab7Data.MODES[mode] + " by " + who);
        u.note(world, "MODE " + Cab7Data.MODES[mode]);
        return "§aTraction mode " + Cab7Data.MODES[mode] + String.format(Locale.ROOT, " §7- ramp %.0f %%/s, power cap %d %%, service %.2f bar/s%s", Cab7Data.RAMP[mode] * 100,
                Math.round(Cab7Data.CAP[mode] * 100), Cab7Data.SVC[mode], mode == 3 ? ", sanders + traction control ON" : mode == 2 ? ", dynamic brake blending" : "");
    }

    @Override
    protected void refresh(Locomotive l, Cab7Data.Unit u) {
        int m = u == null ? -1 : Math.floorMod(u.mode, 5);
        for (int i = 0; i < 5; i++) put("m" + i, i == m);
        put("pend", u != null && pre() != m);
        put("lock", u != null && l != null && !canChange(l, u));
        int show = u != null && pre() != m ? pre() : Math.max(0, m);
        put("g_cap", (int) Math.round(Cab7Data.CAP[show] * 100));
        put("g_ramp", (int) Math.round(Cab7Data.RAMP[show] * 200));
        put("g_brk", (int) Math.round(Cab7Data.SVC[show] * 200));
        if (l == null || u == null) { lines("NO LOCOMOTIVE", "WITHIN " + Cab7Config.reach + " BLOCKS", "", ""); return; }
        lines("ACTIVE " + Cab7Data.MODES[m], pre() != m ? "PRESELECT " + Cab7Data.MODES[pre()] + " - CONFIRM" : cut(name(l), 26),
                String.format(Locale.ROOT, "CAP %d%% RAMP %.0f%%/S", Math.round(Cab7Data.CAP[show] * 100), Cab7Data.RAMP[show] * 100),
                String.format(Locale.ROOT, "SVC %.2f BAR/S%s", Cab7Data.SVC[show], show == 3 ? " SAND ON" : show == 2 ? " DB BLEND" : ""));
    }

    @Override
    protected String state(Locomotive l, Cab7Data.Unit u) { return Cab7Data.MODES[Math.floorMod(u.mode, 5)] + (pre() != u.mode ? " (preselect " + Cab7Data.MODES[pre()] + ")" : ""); }

    @Override
    protected Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u) {
        Scr s = new Scr("Traction Mode Selector", l == null ? "§7not linked" : "§f" + name(l), page, "MODES", "LOG");
        if (l == null || u == null) return s;
        if (page == 1) { for (String x : u.log) s.line("§7" + x); if (u.log.isEmpty()) s.line("§8(no events yet)"); return s; }
        s.line("§7Active: §f§l" + Cab7Data.MODES[Math.floorMod(u.mode, 5)] + (canChange(l, u) ? "" : "   §c(interlocked - moving with power on)"));
        String[] what = {"steady ramp for long trains, full power", "fast ramp and hard braking for short, light trains", "slowest ramp, full power, dynamic brake blended into service applications",
                "70 % power, gentle ramp, sanders + traction control + WSP forced on", "75 % power cap, moderate ramp - saves fuel / energy"};
        for (int i = 0; i < 5; i++)
            s.line((i == u.mode ? "§a▶ " : "§7  ") + Cab7Data.MODES[i] + String.format(Locale.ROOT, " §8cap %d%% ramp %.0f%%/s svc %.2f bar/s - %s", Math.round(Cab7Data.CAP[i] * 100), Cab7Data.RAMP[i] * 100, Cab7Data.SVC[i], what[i]));
        for (int i = 0; i < 5; i++) s.button("m" + i, Cab7Data.MODES[i], i == u.mode ? Scr.GREEN : Scr.GREY);
        return s;
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.length() == 2 && a.charAt(0) == 'm' && Character.isDigit(a.charAt(1))) {
            if (!live()) return "§cNo 12 V / supply";
            Locomotive l = loco();
            if (l == null) return "§7No locomotive linked";
            Cab7Data.Unit u = Cab7Data.get(world).of(l.getUUID());
            ctl.set("s_pre", a.charAt(1) - '0');
            controlsChanged();
            if (!canChange(l, u)) return "§cMode change interlocked - stop, or handle OFF";
            return pre() == u.mode ? "§7Already in " + Cab7Data.MODES[u.mode] : apply(l, u, pre(), who(p));
        }
        return super.screenAction(p, page, a);
    }
}
