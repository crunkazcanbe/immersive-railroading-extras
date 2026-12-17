package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.cabinet.Cabinet;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ohle.OhleData;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.server.Electric;
import com.dogpound.railmap.server.RailProps;
import com.dogpound.railmap.sim.EngineSim;
import com.dogpound.railmap.sim.SimData;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;

import java.util.Locale;

/**
 * HV Traction Cabinet (batch 7 A #3): the locomotive's traction equipment cabinet. Upper panel: MAIN ISOLATOR
 * (off-load: line contactor must be open), EARTH switch (only with the isolator open - key interlock), HV LIVE /
 * EARTHED / line contactor / module lamps, contactor flags, line-or-DC-link kV and traction current, the fault codes
 * and FAULT RESET. The doors (the cabinet system - cabinet/Cabinet) really open: inside are the MCBs and HV fuses of
 * the line contactor and the four traction inverter modules (TM1-4); an MCB off isolates that module, a blown fuse must
 * be replaced with a Cartridge Fuse. Opening a door with the HV live opens the line contactor (door interlock) and
 * raises an alarm. When it is linked to a locomotive it really gates that loco's traction (Cab7Config.hvGatesTraction).
 * 12 V + 480 V 3-phase auxiliary supply (module blowers, contactor coils).
 */
public class TileHvCabinet extends TileCab7 {
    private boolean wasDoorLive;

    public TileHvCabinet() { super(new Supply(Elec.Level.AC480)); }

    @Override public String wiredName() { return "HV traction cabinet " + pos.getX() + "," + pos.getZ(); }
    @Override protected double watts() { Locomotive l = linked == null ? null : loco(); Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).peek(l.getUUID()); return u != null && u.lcClosed ? 4000 : 400; }

    public boolean doorOpen() { return ctl.get(Cabinet.DOOR + "1") == 1 || ctl.get(Cabinet.DOOR + "2") == 1; }

    @Override
    protected void onLink(Locomotive l) {
        Cab7Data d = Cab7Data.get(world);
        for (Cab7Data.Unit o : d.all().values()) if (o.hvPos == pos.toLong()) o.hvPos = 0;
        Cab7Data.Unit u = d.of(l.getUUID());
        u.hvPos = pos.toLong();
        ctl.set("s_isol", u.isolClosed ? 1 : 0);
        ctl.set("k_earth", u.earthed ? 1 : 0);
    }

    /** the HV the loco has right now: kV and what it is */
    static double[] hvSource(net.minecraft.world.World w, Locomotive l, StringBuilder what) {
        RailProps.Props pr = RailProps.get(w).peek(l.getUUID());
        if (pr != null && Electric.isElectric(l, pr)) {
            OhleData.Pan pan = OhleData.get(w).pans.get(l.getUUID());
            if (pr.source == 1 && (pan == null || pan.up && pan.vcb)) { what.append("25 KV OHLE"); return new double[]{25.0 * Math.max(0.6, pr.supplied)}; }
            if (pr.source == 2 || pr.source == 3) { what.append("BATTERY"); return new double[]{1.5 * Math.max(0.2, pr.battery)}; }
            what.append(pan != null && !pan.up ? "PANTOGRAPH DOWN" : pan != null && !pan.vcb ? "VCB OPEN" : "NO LINE");
            return new double[]{0};
        }
        SimData.Car c = SimData.get(w).peek(l.getUUID());
        if (c != null && c.phase == EngineSim.RUN) { what.append("MAIN ALTERNATOR"); return new double[]{0.6 + 0.9 * l.getThrottle()}; }
        what.append("ENGINE STOPPED");
        return new double[]{0};
    }

    @Override
    protected String press(String id, EntityPlayer who) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        if (u != null && u.hvPos != pos.toLong()) onLink(l);
        switch (id) {
            case "s_isol": {
                if (u == null) return "§7No locomotive linked";
                if (u.isolClosed && u.lcClosed) return "§cOff-load isolator: the line contactor is CLOSED - controller to OFF first";
                if (!u.isolClosed && u.earthed) return "§cKey interlock: EARTH switch is in EARTH - put it to RUN first";
                if (!u.isolClosed && doorOpen()) return "§cDoor interlock: shut the cabinet doors first";
                u.isolClosed = !u.isolClosed;
                ctl.set("s_isol", u.isolClosed ? 1 : 0);
                PackSounds.play(world, pos, u.isolClosed ? "grid.contactor_close" : "grid.contactor_open", 1f, 0.7f);
                Recorder.event(world, name(l) + ": HV MAIN ISOLATOR " + (u.isolClosed ? "CLOSED" : "OPENED") + " by " + who(who));
                u.note(world, "MAIN ISOLATOR " + (u.isolClosed ? "CLOSED" : "OPEN"));
                return u.isolClosed ? "§aMain isolator CLOSED - traction circuit live" : "§eMain isolator OPEN - traction isolated";
            }
            case "k_earth": {
                if (u == null) return "§7No locomotive linked";
                if (!u.earthed && u.isolClosed) return "§cKey interlock: open the MAIN ISOLATOR before earthing";
                u.earthed = !u.earthed;
                ctl.set("k_earth", u.earthed ? 1 : 0);
                PackSounds.play(world, pos, "grid.relay_clunk", 1f, 0.6f);
                Recorder.event(world, name(l) + ": traction circuit " + (u.earthed ? "EARTHED" : "earth removed") + " by " + who(who));
                u.note(world, u.earthed ? "EARTHED - SAFE TO OPEN" : "EARTH REMOVED");
                return u.earthed ? "§aTraction circuit EARTHED - safe to open the cabinet" : "§eEarth switch to RUN";
            }
            case "reset": {
                if (u == null) return "§7No locomotive linked";
                PackSounds.play(world, pos, "grid.relay_click", 0.8f, 1f);
                return Cab7Sim.reset(world, l, u, who(who));
            }
            case "ack": return "§7" + Cab7Alarms.ack(world, l == null ? "cab7:" : "cab7:" + l.getUUID(), who(who)) + " alarm(s) acknowledged";
            default: return null;
        }
    }

    @Override
    protected void refresh(Locomotive l, Cab7Data.Unit u) {
        if (l != null && u != null && u.hvPos != pos.toLong() && u.hvPos == 0) onLink(l);
        boolean mine = u != null && u.hvPos == pos.toLong();
        if (mine) { put("s_isol", u.isolClosed ? 1 : 0); put("k_earth", u.earthed ? 1 : 0); }
        StringBuilder src = new StringBuilder();
        double kv = l == null ? 0 : hvSource(world, l, src)[0];
        boolean hvLive = mine && u.isolClosed && !u.earthed && kv > 0;
        put("hvl", hvLive);
        put("earthl", mine && u.earthed);
        put("lc", mine && u.lcClosed);
        put("f_lc", mine && u.lcClosed);
        for (int i = 1; i <= 4; i++) {
            boolean ok = mine && (u.tmTrip & (1 << (i - 1))) == 0 && Cabinet.ok(this, "tm" + i);
            put("tm" + i, ok);
            put("f_mc" + i, ok && u.lcClosed);
        }
        put("eflt", mine && (u.lcTrip || u.injected(Faults.F.EARTH)));
        put("trip", mine && (u.lcTrip || u.tmTrip != 0));
        put("door", doorOpen());
        put("g_kv", hvLive || mine && u.isolClosed ? (int) Math.round(kv) : 0);
        put("g_amp", mine ? (int) Math.round(Math.min(2000, u.kw * 1000 / Math.max(600, kv * 1000))) : 0);
        // door interlock: a door opened with HV live
        boolean doorLive = doorOpen() && hvLive;
        if (doorLive && !wasDoorLive) {
            Recorder.event(world, wiredName() + ": door opened with the HV LIVE - line contactor opened by the door interlock");
            Cab7Alarms.trip(world, "cab7:" + l.getUUID() + ":door", AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, name(l) + ": HV CABINET DOOR OPENED LIVE - isolate and earth first", pos);
            PackSounds.play(world, pos, "arc_buzz", 1f, 1f);
        }
        wasDoorLive = doorLive;
        Cab7Alarms.set(world, "cab7hv:" + pos.toLong() + ":aux", powered() && !mains.ok, AlarmManager.Cat.POWER, AlarmManager.Sev.MINOR,
                wiredName() + ": NO 480 V AUX - blowers / contactor coils dead, no traction (" + mains.what + ")", pos);
        if (l == null || u == null) { lines("NO LOCOMOTIVE", "WITHIN " + Cab7Config.reach + " BLOCKS", "", ""); return; }
        if (!mine) { lines(cut(name(l), 22), "LINKED TO ANOTHER", "HV CABINET", "PRESS SELECT"); return; }
        StringBuilder why = new StringBuilder();
        double avail = Cab7Sim.available(world, l, u, why);
        String f1 = "", f2 = "";
        java.util.List<String> codes = codes(u);
        if (!codes.isEmpty()) f1 = codes.get(0);
        if (codes.size() > 1) f2 = codes.get(1);
        lines(cut(name(l), 18) + (hvLive ? " HV LIVE" : u.earthed ? " EARTHED" : " ISOLATED"),
                String.format(Locale.ROOT, "%s %.1f KV AVAIL %d%%", src.length() > 14 ? src.substring(0, 14) : src, kv, Math.round(avail * 100)),
                f1.isEmpty() ? (why.length() > 0 ? why.toString().trim() : "NO FAULTS") : f1,
                f2);
    }

    /** the fault codes standing on this loco's traction side */
    static java.util.List<String> codes(Cab7Data.Unit u) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (u.lcTrip) out.add("E400 EARTH FAULT LC LOCKOUT");
        if (u.tmTrip == 0xF) out.add("T130 MODULES OVERTEMP");
        else for (int i = 0; i < 4; i++) if ((u.tmTrip & (1 << i)) != 0) out.add("T2" + (i + 1) + "0 TM" + (i + 1) + " INVERTER TRIP");
        if (u.active(Faults.F.LINECONT)) out.add("C310 LC FAILED TO CLOSE");
        if (u.active(Faults.F.SPEED)) out.add("S110 SPEED PROBE AX1");
        if (u.active(Faults.F.TMTEMP)) out.add("T120 TM1 TEMP IMPLAUSIBLE");
        if (u.active(Faults.F.BLOWER) && u.tmTrip != 0xF) out.add("T131 TM BLOWER STOPPED");
        return out;
    }

    @Override
    protected String state(Locomotive l, Cab7Data.Unit u) {
        return (u.isolClosed ? "isolator closed" : "ISOLATED") + (u.earthed ? " · EARTHED" : "") + (u.lcClosed ? " · LC closed" : "") + " · modules " + u.modulesOk() + "/4"
                + (doorOpen() ? " · DOOR OPEN" : "");
    }

    @Override
    protected Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u) {
        Scr s = new Scr("HV Traction Cabinet", l == null ? "§7not linked" : "§f" + name(l), page, "STATUS", "MODULES", "FAULTS", "LOG");
        if (l == null || u == null) return s;
        StringBuilder src = new StringBuilder();
        double kv = hvSource(world, l, src)[0];
        StringBuilder why = new StringBuilder();
        double avail = Cab7Sim.available(world, l, u, why);
        switch (page) {
            case 1 -> {
                for (int i = 1; i <= 4; i++) {
                    boolean trip = (u.tmTrip & (1 << (i - 1))) != 0, mcb = ctl.get(Cabinet.MCB + "tm" + i) == 0;
                    int fuse = ctl.get(Cabinet.FUSE + "tm" + i);
                    s.line(String.format(Locale.ROOT, "§fTM%d inverter  %s  §7MCB F%d %s  §7fuse FU%d %s", i, trip ? "§cTRIPPED" : "§aOK", 4 + i, mcb ? "§aON" : "§eOFF",
                            4 + i, fuse == 0 ? "§aOK" : fuse == 1 ? "§eOUT" : "§cBLOWN"));
                }
                s.line(String.format(Locale.ROOT, "§7Module heat (blower model): §f%.0f §7(trip at 20)", u.heat));
                s.bar("TRACTION AVAILABLE", avail, 1, 0x30A050, Math.round(avail * 100) + " %");
            }
            case 2 -> {
                java.util.List<String> codes = codes(u);
                if (codes.isEmpty()) s.line("§aNo traction faults");
                for (String c : codes) s.line("§c" + c);
                for (Faults.F f : Faults.F.values()) if (u.active(f) && f.ordinal() < 6) { s.line("§e" + f.code + " " + f.name + ": §7" + f.symptom); s.line("§7  Procedure: §f" + f.procedure); }
                s.button("reset", "FAULT RESET", Scr.AMBER).button("ack", "ACK ALARMS", Scr.BLUE);
            }
            case 3 -> { for (String x : u.log) s.line("§7" + x); if (u.log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.line("§7HV source: §f" + src + String.format(Locale.ROOT, " §7- §f%.1f kV", kv));
                s.line("§7Main isolator: " + (u.isolClosed ? "§aCLOSED" : "§eOPEN") + "   §7earth switch: " + (u.earthed ? "§eEARTH" : "§fRUN") + "   §7doors: " + (doorOpen() ? "§cOPEN" : "§fshut"));
                s.line("§7Line contactor: " + (u.lcClosed ? "§aCLOSED" : u.lcTrip ? "§cLOCKED OUT" : "§7open") + "   §7modules: §f" + u.modulesOk() + "/4");
                s.line("§7Aux supply: §f" + mains.what);
                if (why.length() > 0) s.line("§eLimiting: " + why.toString().trim());
                s.bar("LINE / DC LINK", kv, 30, 0xC03030, String.format(Locale.ROOT, "%.1f kV", kv));
                s.bar("TRACTION CURRENT", u.kw * 1000 / Math.max(600, kv * 1000), 2000, 0xC09020, Math.round(u.kw * 1000 / Math.max(600, kv * 1000)) + " A");
                s.button("s_isol", u.isolClosed ? "OPEN ISOLATOR" : "CLOSE ISOLATOR", u.isolClosed ? Scr.AMBER : Scr.GREEN).button("k_earth", u.earthed ? "EARTH OFF" : "EARTH ON", Scr.GREY)
                        .button("reset", "FAULT RESET", Scr.AMBER);
            }
        }
        return s;
    }
}
