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
 * Dual Air-Brake Console (batch 7 A #2): the automatic brake valve (RELEASE / RUNNING / LAP / SERVICE / EMERGENCY) and
 * the independent (loco) brake valve (RELEASE, APPLY 1-3, FULL), both drawn as real swinging handles, a CUT-IN key,
 * and the four air gauges every cab has: main reservoir, equalising reservoir, brake pipe, brake cylinder. Cab7Sim
 * works the pneumatics (bar) and drives IR's train and independent brakes from them; the gauges read it live. You hear
 * the air: application exhaust, release, the emergency dump. 12 V + 120 / 240 V AC (the valve's electro-pneumatic
 * unit); without it the valve is cut out and the brakes stay as they are.
 */
public class TileAirBrakeConsole extends TileCab7 {
    private long lastHiss;

    public TileAirBrakeConsole() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Air brake console " + pos.getX() + "," + pos.getZ(); }
    @Override protected double watts() { return 120; }

    boolean cutIn() { return ctl.get("k_cut") == 1; }

    @Override
    protected String press(String id, EntityPlayer who) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        boolean back = who != null && who.isSneaking();
        switch (id) {
            case "k_cut": {
                boolean on = !cutIn();
                ctl.set("k_cut", on ? 1 : 0);
                if (u != null && l != null) {
                    u.cutIn = on;
                    if (on) {                                    // pick the brake up where it is: handle to LAP
                        u.bp = u.er = 5.0 - l.getTrainBrakePos() * 1.5;
                        u.autoH = l.getEmergency() ? 4 : 2;
                        u.wroteBrake = l.getTrainBrakePos();
                        u.indH = Math.round(l.getIndependentBrake() * 4);
                        u.wroteInd = u.indH / 4f;
                    }
                    Recorder.event(world, name(l) + ": brake valve CUT " + (on ? "IN" : "OUT") + " at the console by " + who(who));
                }
                PackSounds.play(world, pos, "cab.key", 0.6f, 1f);
                return on ? "§aBrake valve CUT IN - handle at " + (u == null ? "LAP" : Cab7Data.AUTO[u.autoH]) : "§eBrake valve CUT OUT - the console no longer controls the brakes";
            }
            case "h_auto": {
                if (l == null || u == null) return "§7No locomotive linked";
                if (!cutIn()) return "§eBrake valve is CUT OUT - turn the CUT-IN key first";
                int was = u.autoH, n = Math.max(0, Math.min(4, was + (back ? -1 : 1)));
                if (was == 4 && n < 4) {
                    if (Cab7Sim.kmh(l) > 1) return "§cEmergency: the handle stays in EMERGENCY until the train has stopped";
                    if (world.getTotalWorldTime() - u.emgSince < 100) return "§cEmergency: wait for the reset timer (" + (5 - (world.getTotalWorldTime() - (long) u.emgSince) / 20) + " s)";
                }
                if (n == was) return "§7Automatic brake " + Cab7Data.AUTO[n];
                u.autoH = n;
                handleSound(was, n);
                if (n == 4) Recorder.event(world, name(l) + ": EMERGENCY brake from the brake console by " + who(who) + String.format(Locale.ROOT, " at %.0f km/h", Cab7Sim.kmh(l)));
                return "§7Automatic brake §f" + Cab7Data.AUTO[n] + (n == 0 ? " §8(fast charge - overcharges the pipe; move to RUNNING)" : n == 3 ? " §8(graduated application - LAP to hold it)" : "") + " §8(sneak-click toward RELEASE)";
            }
            case "h_ind": {
                if (l == null || u == null) return "§7No locomotive linked";
                if (!cutIn()) return "§eBrake valve is CUT OUT";
                int was = u.indH, n = Math.max(0, Math.min(4, was + (back ? -1 : 1)));
                u.indH = n;
                PackSounds.play(world, pos, n > was ? "cab.brake_apply" : "cab.brake_release", 0.5f, 1.1f);
                return "§7Independent brake §f" + Cab7Data.IND[n];
            }
            case "ack": return "§7" + Cab7Alarms.ack(world, l == null ? "cab7:" : "cab7:" + l.getUUID(), who(who)) + " alarm(s) acknowledged";
            default: return null;
        }
    }

    private void handleSound(int was, int n) {
        String s = n == 4 ? "cab.brake_emergency" : n == 3 ? "cab.brake_apply" : n < was && n <= 1 ? "cab.brake_release" : "cab.lever";
        PackSounds.play(world, pos, s, n == 4 ? 1f : 0.7f, PackSounds.vary(world));
    }

    @Override
    protected void refresh(Locomotive l, Cab7Data.Unit u) {
        put("autoh", u == null ? 2 : u.autoH);
        put("indh", u == null ? 0 : u.indH);
        boolean on = live() && cutIn() && l != null && u != null;
        if (on) { u.brakeAt = world.getTotalWorldTime(); u.brakePos = pos.toLong(); u.cutIn = true; }
        if (l == null || u == null) {
            for (String g : new String[]{"g_mr", "g_er", "g_bp", "g_bc"}) put(g, 0);
            lines("NO LOCOMOTIVE", "WITHIN " + Cab7Config.reach + " BLOCKS", "");
            return;
        }
        double mr = l.getMainAirReservoir() * 10, bc = l.getBrakeCylinderPressure() * 3.8;
        SimData.Car c = SimData.get(world).peek(l.getUUID());
        put("g_mr", (int) Math.round(mr * 10));
        put("g_er", (int) Math.round((on ? u.er : 5.0 - l.getTrainBrakePos() * 1.5) * 10));
        put("g_bp", (int) Math.round((on ? u.bp : 5.0 - l.getTrainBrakePos() * 1.5) * 10));
        put("g_bc", (int) Math.round(bc * 10));
        put("emg", u.autoH == 4 || l.getEmergency());
        put("comp", c != null && c.compRun);
        put("lowair", mr < 6);
        put("rel", bc < 0.2 && l.getTrainBrakePos() < 0.02f);
        put("flow", on && Math.abs(u.flow) > 0.05);
        put("cutl", on);
        put("dyn", u.dynByUs);
        put("ovr", on && u.bp > 5.1);
        text("d_auto", cutIn() ? Cab7Data.AUTO[u.autoH] : "CUT OUT");
        text("d_ind", Cab7Data.IND[Math.max(0, Math.min(4, u.indH))]);
        lines(String.format(Locale.ROOT, "MR %.1f ER %.1f BP %.1f", mr, on ? u.er : 5.0 - l.getTrainBrakePos() * 1.5, on ? u.bp : 5.0 - l.getTrainBrakePos() * 1.5),
                String.format(Locale.ROOT, "BC %.1f BAR TRAIN %d%%", bc, Math.round(l.getTrainBrakePos() * 100)),
                Cab7Data.MODES[Math.floorMod(u.mode, 5)] + String.format(Locale.ROOT, " SVC %.2f BAR/S", Cab7Data.SVC[Math.floorMod(u.mode, 5)]));
        // the air you hear: exhaust while the pipe vents, a sigh when it recharges
        long now = world.getTotalWorldTime();
        if (on && Math.abs(u.flow) > 0.12 && now - lastHiss > 30) { lastHiss = now; PackSounds.play(world, pos, "air_release", (float) Math.min(0.6, Math.abs(u.flow) * 0.4), u.flow < 0 ? 0.8f : 1.2f); }
    }

    @Override
    protected String state(Locomotive l, Cab7Data.Unit u) {
        return (cutIn() ? Cab7Data.AUTO[u.autoH] : "CUT OUT") + String.format(Locale.ROOT, " · BP %.1f bar · MR %.1f bar", u.bp, l.getMainAirReservoir() * 10);
    }

    @Override
    protected Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u) {
        Scr s = new Scr("Dual Air-Brake Console", l == null ? "§7not linked" : "§f" + name(l), page, "GAUGES", "VALVES", "LOG");
        if (l == null || u == null) return s;
        double mr = l.getMainAirReservoir() * 10, bc = l.getBrakeCylinderPressure() * 3.8;
        switch (page) {
            case 1 -> {
                s.line("§7Automatic brake valve: §f" + (cutIn() ? Cab7Data.AUTO[u.autoH] : "CUT OUT"));
                s.line("§7Independent brake valve: §f" + Cab7Data.IND[Math.max(0, Math.min(4, u.indH))]);
                s.line(String.format(Locale.ROOT, "§7Service rate (%s mode): §f%.2f bar/s §7- full service at 3.4 bar ER", Cab7Data.MODES[Math.floorMod(u.mode, 5)], Cab7Data.SVC[Math.floorMod(u.mode, 5)]));
                s.line("§7Train: §f" + l.getTrain(false).size() + " vehicles §7(longer trains charge the pipe slower)");
                if (u.mode == 2) s.line("§7Heavy haul: §fdynamic brake blended into SERVICE applications");
                for (int i = 0; i < 5; i++) s.button("a" + i, Cab7Data.AUTO[i], u.autoH == i ? Scr.GREEN : i == 4 ? Scr.RED : Scr.GREY);
                for (int i = 0; i < 5; i++) s.button("i" + i, "IND " + Cab7Data.IND[i], u.indH == i ? Scr.GREEN : Scr.GREY);
            }
            case 2 -> { for (String x : u.log) s.line("§7" + x); if (u.log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.bar("MAIN RESERVOIR", mr, 10, mr < 6 ? 0xB02020 : 0xC03030, String.format(Locale.ROOT, "%.2f bar", mr));
                s.bar("EQUALISING RES", u.er, 6, 0x30A050, String.format(Locale.ROOT, "%.2f bar", u.er));
                s.bar("BRAKE PIPE", u.bp, 6, 0x3080D0, String.format(Locale.ROOT, "%.2f bar  (flow %+.2f bar/s)", u.bp, u.flow));
                s.bar("BRAKE CYLINDER", bc, 3.8, 0xC09020, String.format(Locale.ROOT, "%.2f bar", bc));
                s.line("§7Train brake: §f" + Math.round(l.getTrainBrakePos() * 100) + " %   §7independent: §f" + Math.round(l.getIndependentBrake() * 100) + " %"
                        + (l.getEmergency() ? "   §c§lEMERGENCY" : ""));
                if (u.active(Faults.F.BPLEAK)) s.line("§eBrake pipe flow indicator lit in RUNNING - the pipe is leaking");
                if (mr < 6) s.line("§cLOW MAIN RESERVOIR - the compressor isn't keeping up");
                s.button("ack", "ACK ALARMS", Scr.AMBER);
            }
        }
        return s;
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        Locomotive l = loco();
        if (!live()) return "§cNo 12 V / supply";
        if (l != null && (a.startsWith("a") || a.startsWith("i")) && a.length() == 2 && Character.isDigit(a.charAt(1))) {
            Cab7Data.Unit u = Cab7Data.get(world).of(l.getUUID());
            int want = a.charAt(1) - '0';
            String r = null;
            for (int k = 0; k < 6; k++) {
                int cur = a.charAt(0) == 'a' ? u.autoH : u.indH;
                if (cur == want) break;
                r = cur > want ? sneakPress(a.charAt(0) == 'a' ? "h_auto" : "h_ind", p) : press(a.charAt(0) == 'a' ? "h_auto" : "h_ind", null);
                if (r != null && r.startsWith("§c")) break;
            }
            controlsChanged();
            return r;
        }
        return super.screenAction(p, page, a);
    }

    /** the GUI's "move toward release" (as if sneak-clicking the handle) */
    private String sneakPress(String id, EntityPlayer p) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        if (u == null) return "§7No locomotive linked";
        if (id.equals("h_ind")) { u.indH = Math.max(0, u.indH - 1); PackSounds.play(world, pos, "cab.brake_release", 0.5f, 1.1f); return "§7Independent brake §f" + Cab7Data.IND[u.indH]; }
        if (!cutIn()) return "§eBrake valve is CUT OUT";
        if (u.autoH == 4 && (Cab7Sim.kmh(l) > 1 || world.getTotalWorldTime() - u.emgSince < 100)) return "§cEmergency: stop and wait 5 s before releasing";
        int was = u.autoH;
        u.autoH = Math.max(0, was - 1);
        handleSound(was, u.autoH);
        return "§7Automatic brake §f" + Cab7Data.AUTO[u.autoH];
    }
}
