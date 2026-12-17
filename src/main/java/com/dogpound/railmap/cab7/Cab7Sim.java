package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.EntityCoupleableRollingStock;
import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.immersiverailroading.entity.LocomotiveDiesel;
import cam72cam.immersiverailroading.tile.TileRail;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.auto.TrackPath;
import com.dogpound.railmap.auto.Wayside;
import com.dogpound.railmap.cabinet.Cabinet;
import com.dogpound.railmap.sim.CabControls;
import com.dogpound.railmap.sim.SimData;
import com.dogpound.railmap.signal.TrackFollower;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import cam72cam.mod.math.Vec3i;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.*;

/**
 * The batch 7 A cab, server side, four times a second for every locomotive that has cab gear linked to it:
 * <ul>
 *   <li><b>traction</b>: what reaches the wheels = the HV cabinet's line contactor and healthy traction modules x the
 *   mode's power cap x fault derates. The master controller (when its key is ON and its handle off OFF) ramps IR's
 *   throttle toward its notch at the mode's rate, backs off on wheel slip (AdhesionSim) and on hot traction motors
 *   (EngineSim's motor temperature); SHUNT holds a walking pace. Whoever drives (keyboard, autopilot) is held under
 *   the cap.</li>
 *   <li><b>air brake</b>: the console's automatic brake valve works an equalising reservoir and a brake pipe in bar
 *   (charging limited by the main reservoir and the train length, the leak fault); IR's train brake follows the pipe
 *   reduction (1.5 bar = full service). EMERGENCY dumps the pipe through the cab's own emergency path (CabControls).
 *   Any brake change the console didn't make (keyboard, train protection) puts its handle to LAP.</li>
 *   <li><b>faults</b>: injected faults trip modules, blow fuses, lock out the line contactor, stop the compressor,
 *   kill wheel-slide protection - the real effects, raised as alarms and on the recorder.</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Cab7Sim {
    private Cab7Sim() {}

    static final double DT = 0.25;
    /** a block's claim on a loco lapses this many ticks after it last refreshed it */
    static final long CLAIM = 40;

    @SubscribeEvent
    public static void tick(TickEvent.WorldTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.world.isRemote || e.world.getTotalWorldTime() % 5 != 2) return;
        World w = e.world;
        Cab7Data d = Cab7Data.get(w);
        if (d.units.isEmpty()) return;
        long now = w.getTotalWorldTime();
        for (Map.Entry<UUID, Cab7Data.Unit> en : new ArrayList<>(d.units.entrySet())) {
            Locomotive l = com.dogpound.railmap.auto.Autopilot.find(w, en.getKey());
            if (l == null || l.isDead()) continue;
            try { step(w, l, en.getValue(), now); }
            catch (LinkageError | RuntimeException ex) { RailMap.LOG.warn("[IR Extras] cab7 sim {}: {}", en.getKey(), ex.toString()); }
        }
    }

    static double kmh(Locomotive l) { return l.getCurrentSpeed() == null ? 0 : Math.abs(l.getCurrentSpeed().metric()); }

    static TileHvCabinet hv(World w, Cab7Data.Unit u, Locomotive l) {
        if (u.hvPos == 0) return null;
        BlockPos p = BlockPos.fromLong(u.hvPos);
        if (!w.isBlockLoaded(p)) return null;
        TileEntity t = w.getTileEntity(p);
        return t instanceof TileHvCabinet c && l.getUUID().equals(c.linked) ? c : null;
    }

    /** can the line contactor close (isolator, earth switch, cabinet alive, LC MCB, door interlock, trips, faults) */
    static boolean lineCan(World w, Locomotive l, Cab7Data.Unit u, TileHvCabinet t, StringBuilder why) {
        boolean gate = t != null && Cab7Config.hvGatesTraction;
        String no = u.lcTrip ? "LC LOCKED OUT" : u.active(Faults.F.LINECONT) ? "LC WON'T CLOSE" : null;
        if (no == null && gate)
            no = !t.live() ? "HV CABINET DEAD" : !u.isolClosed ? "ISOLATOR OPEN" : u.earthed ? "EARTHED" : t.doorOpen() ? "DOOR INTERLOCK" : !Cabinet.ok(t, "lc") ? "LC MCB OFF" : null;
        if (no != null && why != null) why.append(no).append(' ');
        return no == null;
    }

    /** the share of the loco's traction the HV side can give right now (1 = all of it); why gets the reasons */
    static double available(World w, Locomotive l, Cab7Data.Unit u, StringBuilder why) {
        TileHvCabinet t = hv(w, u, l);
        if (!lineCan(w, l, u, t, why)) return 0;
        boolean gate = t != null && Cab7Config.hvGatesTraction;
        int mods = 0;
        for (int i = 0; i < 4; i++) if ((u.tmTrip & (1 << i)) == 0 && (!gate || Cabinet.ok(t, "tm" + (i + 1)))) mods++;
        double a = mods / 4.0;
        if (mods < 4 && why != null) why.append(mods).append("/4 MODULES ");
        if (u.active(Faults.F.SPEED)) { a = Math.min(a, 0.4); if (why != null) why.append("SPEED SENSOR 40% "); }
        if (u.active(Faults.F.TMTEMP) && (t == null || Cabinet.ok(t, "tm1"))) { a = Math.min(a, 0.5); if (why != null) why.append("TM1 TEMP 50% "); }
        return a;
    }

    static void step(World w, Locomotive l, Cab7Data.Unit u, long now) {
        SimData.Car c = SimData.get(w).peek(l.getUUID());
        LocomotiveDiesel dl = l instanceof LocomotiveDiesel x ? x : null;
        double kmh = kmh(l);
        String name = TileCab7.name(l);
        // ---- standing fault effects
        if (u.active(Faults.F.SPEED)) { if (!u.wspHeld && c != null) { u.wspSaved = c.wsp; u.wspHeld = true; } if (c != null) c.wsp = false; }
        else if (u.wspHeld) { if (c != null) c.wsp = u.wspSaved; u.wspHeld = false; }
        if (u.active(Faults.F.COMPRESSOR) && c != null) c.compTrip = true;          // AuxSim then keeps IR's compressor off
        TileHvCabinet hv = hv(w, u, l);
        u.hvSeen = hv != null;
        boolean ctl = now - u.ctlAt < CLAIM, shunt = now - u.shuntAt < CLAIM, brake = now - u.brakeAt < CLAIM && u.cutIn;
        // a controller / shunting console that loses its 12 V or supply with power on: fail safe (power off, brake)
        if (!ctl && u.ctlWas) { u.ctlWas = false; u.applied = 0; l.setThrottle(0); u.note(w, "CONTROLLER LOST - power off"); }
        if (ctl) u.ctlWas = u.notch > 0;
        if (!shunt && u.shuntWas) { u.shuntWas = false; u.applied = 0; l.setThrottle(0); l.setIndependentBrake(1); u.note(w, "SHUNTING CONSOLE LOST - stopped"); }
        if (shunt) u.shuntWas = true;
        float throttle = l.getThrottle();
        boolean demand = throttle > 0.01f || ctl && u.notch > 0 || shunt && u.shuntDir != 0;
        // ---- earth fault (on TM3's circuit) and the TM2 inverter: trips while the line is closed
        boolean lc = demand && lineCan(w, l, u, hv, null);
        if (lc && u.injected(Faults.F.EARTH) && (hv == null || Cabinet.ok(hv, "tm3"))) {
            u.lcTrip = true; u.latched |= Faults.F.EARTH.bit(); lc = false;
            trip(w, l, u, "E400", "EARTH FAULT - line contactor tripped and locked out", hv);
        }
        if (u.injected(Faults.F.INVERTER) && (u.tmTrip & 2) == 0 && (hv == null || Cabinet.ok(hv, "tm2"))) {
            u.tmTrip |= 2; u.latched |= Faults.F.INVERTER.bit();
            if (hv != null && Cab7Config.faultsBlowFuses) { hv.controls().set(Cabinet.FUSE + "tm2", 2); hv.controlsChanged(); }
            trip(w, l, u, "T240", "TM2 INVERTER IGBT FAULT - module 2 tripped" + (hv != null && Cab7Config.faultsBlowFuses ? ", HV fuse FU6 blown" : ""), hv);
        }
        // blower fault: the modules heat at high power
        double power = Math.max(0, u.applied > 0 && (ctl || shunt) ? u.applied : throttle);
        if (u.active(Faults.F.BLOWER) && lc) u.heat += DT * Math.max(-0.5, (power - 0.3) * 3);
        else u.heat = Math.max(0, u.heat - DT * 0.6);
        u.heat = Math.max(0, u.heat);
        if (u.heat > 20 && u.tmTrip != 0xF) {
            u.tmTrip = 0xF; u.latched |= Faults.F.BLOWER.bit();
            trip(w, l, u, "T130", "TRACTION MODULES OVERTEMPERATURE - all four tripped (blower)", hv);
        }
        if (u.lcClosed != lc) {
            u.lcClosed = lc;
            if (hv != null) com.dogpound.railmap.sound.PackSounds.play(w, hv.getPos(), lc ? "grid.contactor_close" : "grid.contactor_open", 0.7f, 1f);
        }
        double avail = available(w, l, u, null);
        // ---- traction
        int mode = Math.floorMod(u.mode, Cab7Data.MODES.length);
        if (u.lastKmh >= 0) u.accel = (kmh - u.lastKmh) / 3.6 / DT;
        u.lastKmh = kmh;
        u.slipCut = false; u.tmCut = false; u.capped = false;
        if (shunt || ctl) {
            double target;
            boolean full = !shunt && u.notch == 10;
            double cap = avail * (full ? 1.0 : Cab7Data.CAP[mode]);
            if (shunt) target = shuntTarget(l, u, kmh);
            else if (u.notch <= 0) target = 0;
            else if (u.notch == 1) target = shuntHold(u, kmh, Math.min(Cab7Config.shuntMaxKmh, 10));
            else target = Math.min(1, (u.notch - 1) / 8.0);
            if (target > cap + 1e-6) { target = cap; u.capped = true; }
            if (c != null && c.slip) { target = Math.min(target, u.applied * 0.7); u.slipCut = true; }
            if (mode == 3 && c != null && (c.slip || target > 0.2)) c.sandHold = Math.max(c.sandHold, 1);
            double tm = c == null || Double.isNaN(c.tmC) ? 0 : c.tmC;
            if (tm > 170) { target = Math.min(target, tm > 190 ? 0.3 : 0.6); u.tmCut = true; }
            double up = Cab7Data.RAMP[mode] * DT * (shunt || u.notch == 1 ? 2 : 1), down = 0.5 * DT;
            u.applied += Math.max(-down, Math.min(up, target - u.applied));
            if (u.applied < 0.002) u.applied = 0;
            setThrottle(l, u, (float) u.applied);
        } else {
            u.applied = throttle;
            double cap = avail;
            if ((hv != null || u.inj != 0 || u.latched != 0) && throttle > cap + 0.01) {   // whoever drives stays under it
                float delta = l.getThrottleDelta() > 0 ? l.getThrottleDelta() : 0.125f;
                l.setThrottle((float) (Math.floor(cap / delta + 1e-6) * delta));
                u.capped = true;
            }
        }
        double v = kmh / 3.6;
        double te = 0;
        try { te = l.getTractiveEffortNewtons(l.getCurrentSpeed()); } catch (RuntimeException ignored) { }
        u.kw = Math.abs(te) * v / 1000;
        u.tePct = Math.min(100, 100 * l.getCurrentTractiveEffort());
        // ---- air brake
        if (brake) airBrake(w, l, u, dl, mode, kmh, now);
        else if (u.dynByUs && dl != null) { dl.setDynamicBrake(0); u.dynByUs = false; }
        // ---- standing alarms for this loco
        String k = "cab7:" + l.getUUID() + ":";
        Cab7Alarms.set(w, k + "lc", u.lcTrip, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, name + ": LINE CONTACTOR LOCKED OUT (earth fault) - RESET at the HV cabinet", pos(l));
        Cab7Alarms.set(w, k + "tm", u.tmTrip != 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR,
                name + ": " + (4 - u.modulesOk()) + " TRACTION MODULE(S) TRIPPED - " + Math.round(u.modulesOk() * 25) + " % power", pos(l));
        Cab7Alarms.set(w, k + "emg", u.emgByUs, AlarmManager.Cat.INCIDENT, AlarmManager.Sev.MAJOR, name + ": EMERGENCY BRAKE applied from the brake console", pos(l));
        Cab7Alarms.set(w, k + "pen", u.penalty, AlarmManager.Cat.INCIDENT, AlarmManager.Sev.MAJOR, name + ": SHUNTING DEADMAN PENALTY BRAKE - reset at the shunting console", pos(l));
        Cab7Alarms.set(w, k + "air", brake && l.getMainAirReservoir() * 10 < 6, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, name + ": LOW MAIN RESERVOIR AIR (< 6 bar)", pos(l));
    }

    static BlockPos pos(Locomotive l) { return new BlockPos(l.getPosition().x, l.getPosition().y, l.getPosition().z); }

    static void trip(World w, Locomotive l, Cab7Data.Unit u, String code, String text, TileHvCabinet hv) {
        String m = TileCab7.name(l) + ": " + code + " " + text;
        Recorder.event(w, m);
        u.note(w, code + " " + text);
        u.acked.remove(code);
        Cab7Alarms.trip(w, "cab7:" + l.getUUID() + ":" + code, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, m, hv != null ? hv.getPos() : pos(l));
        if (hv != null) com.dogpound.railmap.sound.PackSounds.play(w, hv.getPos(), "grid.relay_clunk", 1f, 0.8f);
    }

    /** RESET: clears every trip whose cause has gone; returns what it did */
    static String reset(World w, Locomotive l, Cab7Data.Unit u, String who) {
        TileHvCabinet hv = hv(w, u, l);
        List<String> done = new ArrayList<>(), still = new ArrayList<>();
        if (u.lcTrip) {
            if (u.injected(Faults.F.EARTH) && (hv == null || Cabinet.ok(hv, "tm3"))) still.add("EARTH FAULT STILL PRESENT");
            else { u.lcTrip = false; done.add("LINE CONTACTOR"); u.latched &= ~Faults.F.EARTH.bit(); }
        }
        if ((u.tmTrip & 2) != 0 && u.tmTrip != 0xF) {
            if (u.injected(Faults.F.INVERTER)) still.add("TM2 INVERTER FAULT STILL PRESENT");
            else if (hv != null && !Cabinet.ok(hv, "tm2")) still.add("TM2 FUSE / MCB OUT");
            else { u.tmTrip &= ~2; done.add("TM2"); u.latched &= ~Faults.F.INVERTER.bit(); }
        }
        if (u.tmTrip == 0xF) {
            if (u.heat > 5) still.add(String.format(Locale.ROOT, "MODULES STILL HOT (%.0f)", u.heat));
            else { u.tmTrip = u.injected(Faults.F.INVERTER) ? 2 : 0; done.add("MODULE OVERTEMP"); u.latched &= ~Faults.F.BLOWER.bit(); }
        } else if (u.tmTrip != 0 && (u.tmTrip & ~2) != 0) { u.tmTrip &= 2; done.add("MODULES"); }
        String r = done.isEmpty() && still.isEmpty() ? "§7RESET: nothing tripped" : (done.isEmpty() ? "" : "§aRESET: " + String.join(", ", done) + " back in") + (still.isEmpty() ? "" : " §c" + String.join(", ", still));
        if (!done.isEmpty()) { Recorder.event(w, TileCab7.name(l) + ": fault RESET (" + String.join(", ", done) + ") by " + who); u.note(w, "RESET " + String.join(", ", done)); }
        return r.trim();
    }

    private static void setThrottle(Locomotive l, Cab7Data.Unit u, float t) {
        if (Math.abs(t - u.wrote) > 0.004f || Math.abs(l.getThrottle() - t) > Math.max(0.07f, l.getThrottleDelta())) {
            l.setThrottle(t);
            u.wrote = t;
        }
    }

    /** SHUNT notch: hold a walking pace with a PI loop (throttle only; the driver brakes) */
    static double shuntHold(Cab7Data.Unit u, double kmh, double want) {
        double err = want - kmh;
        u.shuntI = Math.max(0, Math.min(0.35, u.shuntI + err * 0.004));
        return Math.max(0, Math.min(0.375, err * 0.06 + u.shuntI));
    }

    /** shunting console: speed / coupling control (throttle; it brakes with the independent brake) */
    static double shuntTarget(Locomotive l, Cab7Data.Unit u, double kmh) {
        if (u.penalty) { l.setIndependentBrake(1); u.shuntI = 0; return 0; }
        double want = u.shuntKmh;
        if (u.shuntDir == 0 || want <= 0) {
            u.shuntI = 0;
            l.setIndependentBrake(kmh > 0.3 ? (float) Math.min(1, 0.3 + kmh / 8) : 1f);
            return 0;
        }
        boolean wrongWay = kmh > 0.3 && Math.signum(l.getReverser()) != u.shuntDir;
        if (wrongWay) { l.setIndependentBrake(1); u.shuntI = 0; return 0; }
        if (kmh <= 0.3) l.setReverser(u.shuntDir);
        double err = want - kmh;
        u.shuntI = Math.max(0, Math.min(0.4, u.shuntI + err * 0.004));
        double thr = Math.max(0, Math.min(0.5, err * 0.07 + u.shuntI));
        float ind = err < -0.8 ? (float) Math.min(0.8, -err * 0.12) : 0f;
        l.setIndependentBrake(ind);
        if (ind > 0) thr = 0;
        return thr;
    }

    // =========================================================================================== air brake

    static void airBrake(World w, Locomotive l, Cab7Data.Unit u, LocomotiveDiesel dl, int mode, double kmh, long now) {
        double mr = Math.max(0, l.getMainAirReservoir() * 10);
        int cars = Math.max(1, l.getTrain(false).size());
        // someone else moved the train brake (keyboard, protection, radio): the handle goes to LAP and follows it
        if (!u.emgByUs && u.wroteBrake >= 0 && Math.abs(l.getTrainBrakePos() - u.wroteBrake) > 0.03f) {
            if (l.getEmergency()) { u.autoH = 4; u.emgByUs = false; u.bp = 0; u.er = 0; }
            else {
                u.autoH = 2;
                u.bp = u.er = 5.0 - l.getTrainBrakePos() * 1.5;
                u.note(w, "BRAKE CONSOLE OVERRIDDEN - handle to LAP");
            }
            u.wroteBrake = l.getTrainBrakePos();
            return;
        }
        double svc = Cab7Data.SVC[mode];
        switch (u.autoH) {
            case 0 -> u.er = approach(u.er, Math.min(5.4, mr), 1.0);                       // RELEASE: fast charge, overcharge
            case 1 -> u.er = u.er > 5.0 ? Math.max(5.0, u.er - 0.05 * DT) : approach(u.er, Math.min(5.0, mr), 0.5);   // RUNNING: feed valve 5.0
            case 3 -> u.er = Math.max(3.4, u.er - svc * DT);                                 // SERVICE: graduated reduction
            case 4 -> u.er = 0;                                                              // EMERGENCY
            default -> { }                                                                   // LAP: held
        }
        double before = u.bp;
        if (u.autoH == 4) u.bp = 0;
        else if (u.autoH != 2) {                                                             // the relay valve holds BP = ER
            double charge = 0.8 / (1 + cars / 15.0);
            if (u.bp < u.er) u.bp = Math.min(Math.min(u.er, Math.max(u.bp, mr - 0.1)), u.bp + charge * DT);
            else u.bp = Math.max(u.er, u.bp - 1.2 * DT);
        }
        if (u.active(Faults.F.BPLEAK) && u.autoH != 4) {
            double leak = 0.08 * DT;
            u.bp = Math.max(0, u.bp - leak);
            if (u.autoH == 0 || u.autoH == 1) u.bp = Math.min(Math.min(u.er, Math.max(u.bp, mr - 0.1)), u.bp + leak);   // the feed valve makes it up
        }
        u.flow = (u.bp - before) / DT + (u.active(Faults.F.BPLEAK) && (u.autoH == 0 || u.autoH == 1) ? 0.08 : 0);
        float frac = (float) Math.max(0, Math.min(1, (5.0 - u.bp) / 1.5));
        if (u.autoH == 4) {
            if (!u.emgByUs) {
                CabControls.apply(w, l, null, "abrk:emg");
                u.emgByUs = true;
                u.emgSince = now;
                u.note(w, String.format(Locale.ROOT, "EMERGENCY from the brake console at %.0f km/h", kmh));
            }
            frac = 1;
        } else if (u.emgByUs) {
            CabControls.apply(w, l, null, "abrk:lap");
            u.emgByUs = false;
        }
        if (Math.abs(frac - u.wroteBrake) > 0.01f || Math.abs(l.getTrainBrakePos() - frac) > 0.02f) {
            if (u.autoH != 4) l.setTrainBrake(frac);
            u.wroteBrake = l.getTrainBrakePos();
        }
        float ind = u.indH / 4f;
        if (Math.abs(ind - u.wroteInd) > 0.01f) { l.setIndependentBrake(ind); u.wroteInd = ind; }
        // heavy haul: dynamic brake blended into service applications (diesel, throttle shut)
        if (dl != null) {
            boolean blend = mode == 2 && u.autoH == 3 && u.applied < 0.01 && dl.getThrottle() < 0.01f;
            if (blend) { dl.setDynamicBrake(frac); u.dynByUs = true; }
            else if (u.dynByUs) { dl.setDynamicBrake(0); u.dynByUs = false; }
        }
    }

    static double approach(double v, double to, double rate) {
        return v < to ? Math.min(to, v + rate * DT) : Math.max(to, v - rate * DT);
    }

    // =========================================================================================== looking ahead

    /** one look along the track the way the train is heading: path, limits, gap to the next vehicle, gradients */
    public static final class Ahead {
        public TrackPath path;
        public double cur, gap = -1;
        public String gapWhat = "";
        public final List<Wayside.Limit> limits = new ArrayList<>();
        /** sampled every ~100 m: {distance m, grade %} */
        public final List<double[]> grades = new ArrayList<>();
    }

    private static final Map<String, Ahead> AHEAD = new HashMap<>();
    private static final Map<String, Long> AHEAD_AT = new HashMap<>();

    /** cached for a second per loco / direction / range; dir = +1 forward / -1 reverse (0: the reverser's way, forward in neutral) */
    public static Ahead ahead(World w, Locomotive l, int dir, double budget) {
        long now = w.getTotalWorldTime();
        if (dir == 0) dir = l.getReverser() < -0.1f ? -1 : 1;
        String key = l.getUUID() + ":" + dir + ":" + Math.round(budget);
        Long at = AHEAD_AT.get(key);
        Ahead a = AHEAD.get(key);
        if (a != null && at != null && now - at < 20 && now >= at) return a;
        if (AHEAD.size() > 256) { AHEAD.clear(); AHEAD_AT.clear(); }
        a = new Ahead();
        AHEAD.put(key, a);
        AHEAD_AT.put(key, now);
        cam72cam.mod.world.World umc = cam72cam.mod.world.World.get(w);
        cam72cam.mod.math.Vec3d p = l.getPosition();
        cam72cam.mod.math.Vec3d f = cam72cam.immersiverailroading.util.VecUtil.fromWrongYaw(dir, l.getRotationYaw());
        double fl = Math.sqrt(f.x * f.x + f.z * f.z);
        if (fl < 1e-6) return a;
        double dx = f.x / fl, dz = f.z / fl;
        TileRail rail = TrackFollower.railUnder(umc, p.x, p.y, p.z);
        if (rail == null) return a;
        Vec3i from = TrackPath.behind(rail, p.x, p.y, p.z, dx, dz);
        TrackPath path = TrackPath.ahead(umc, rail, from, budget);
        a.path = path;
        a.cur = Math.max(0, path.distanceTo(p.x, p.y, p.z, 3.5));
        // the front of our own train, then the nearest other vehicle beyond it
        Set<UUID> own = new HashSet<>();
        double front = a.cur;
        for (EntityCoupleableRollingStock s : l.getTrain(false)) {
            own.add(s.getUUID());
            cam72cam.mod.math.Vec3d q = s.getPosition();
            double dd = path.distanceTo(q.x, q.y, q.z, 3.0);
            if (dd >= 0) front = Math.max(front, dd + half(s));
        }
        front = Math.max(front, a.cur + half(l));
        double best = Double.MAX_VALUE;
        String what = "";
        for (EntityCoupleableRollingStock s : umc.getEntities(EntityCoupleableRollingStock.class)) {
            if (s.isDead() || own.contains(s.getUUID())) continue;
            cam72cam.mod.math.Vec3d q = s.getPosition();
            if (Math.abs(q.x - p.x) > budget + 30 || Math.abs(q.z - p.z) > budget + 30) continue;
            double dd = path.distanceTo(q.x, q.y, q.z, 2.6);
            if (dd < 0 || dd + half(s) < front) continue;
            double g = dd - half(s) - front;
            if (g < best) { best = g; what = com.dogpound.railmap.track.Rails.name(s); }
        }
        if (best < Double.MAX_VALUE) { a.gap = Math.max(0, best); a.gapWhat = what; }
        try { a.limits.addAll(Wayside.read(w, path)); } catch (RuntimeException | LinkageError ignored) { }
        // gradient profile from the path's own points
        double before = 0, lastD = -1, lastY = 0;
        for (TrackPath.Step s : path.steps) {
            if (s.points != null && s.points.length >= 3) {
                double y = s.points[1];
                if (lastD < 0) { lastD = before; lastY = y; }
                else if (before - lastD >= 100 || s == path.steps.get(path.steps.size() - 1)) {
                    double len = Math.max(1, before - lastD);
                    a.grades.add(new double[]{lastD - a.cur, (y - lastY) / len * 100});
                    lastD = before; lastY = y;
                }
            }
            before = s.distance;
        }
        return a;
    }

    static double half(EntityMoveableRollingStock s) {
        try { return s.getDefinition().getLength(s.gauge) / 2; } catch (RuntimeException e) { return 6; }
    }
}
