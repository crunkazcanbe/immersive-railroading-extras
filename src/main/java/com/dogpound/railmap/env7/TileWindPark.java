package com.dogpound.railmap.env7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.grid.Wind;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.weather.Weather;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Wind Turbine Park Control Room (batch 7 #93): the SCADA desk for up to twelve of the mod's Wind Turbines (grid_wind with
 * their Wind Tower Sections). It reads each one live - hub-height wind, rotor rpm, real output - and runs what a park
 * controller runs:
 * <ul>
 *   <li>YAW: the nacelle drives round at 0.5 °/s to the wind (AUTO) or to where the operator turns it (MAN, YAW L / R);
 *   misaligned by more than 25° for 30 s it is stopped, and restarted once it has yawed in;</li>
 *   <li>PITCH: fine pitch below rated wind, pitched out above 12 m/s to hold rated power, feathered (90°) when stopped;</li>
 *   <li>VIBRATION: nacelle mm/s RMS from rotor speed, yaw error, ice on the blades (the weather cell) and each rotor's own
 *   imbalance; 4.5 mm/s alarms, 7.1 mm/s trips the turbine (RESET + START by hand);</li>
 *   <li>STORM SHUTDOWN at the set wind speed, restarted 3 m/s below it after a minute;</li>
 *   <li>CURTAILMENT: the grid asks for less - turbines are stopped one at a time to hold the park under the cap.</li>
 * </ul>
 * It stops and starts them through each turbine's own wired control (a padlocked turbine refuses). 12 V + 120/240 V.
 */
public class TileWindPark extends P7Tile {
    static final int MAX = 12;
    static final int[] STORM_V = {18, 20, 22, 25}, CAP = {100, 75, 50, 25};
    static final double[] RATED_KW = {250, 1500, 3000};

    final List<Long> turb = new ArrayList<>();
    final double[] yaw = new double[MAX], pitch = new double[MAX], vib = new double[MAX], manYaw = new double[MAX];
    final int[] misT = new int[MAX];
    final String[] why = new String[MAX];               // why the desk stopped it (null = it didn't)
    int stormClearT, curtT;
    boolean storm;
    double windHub, parkKw, ratedKw;

    public TileWindPark() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); Arrays.fill(manYaw, -1); }

    @Override public String wiredName() { return "Wind park desk " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : String.format(Locale.ROOT, "%d turbines · %.2f MW of %.1f · wind %.1f m/s%s%s", turb.size(), parkKw / 1000, ratedKw / 1000, windHub, storm ? " · STORM STOP" : "", mains.ok ? "" : " · NO SUPPLY"); }
    @Override public int wiredLamp() { return !powered() ? 3 : storm ? 2 : 1; }

    int sel() { return Math.floorMod(ctl.get("s_turb"), MAX); }
    boolean yawAuto() { return ctl.get("s_yaw") == 0; }
    boolean stormOn() { return ctl.get("s_storm") == 1; }
    int stormV() { return STORM_V[Math.floorMod(ctl.get("s_stormv"), STORM_V.length)]; }
    int cap() { return CAP[Math.floorMod(ctl.get("s_cap"), CAP.length)]; }

    TileGrid t(int i) {
        if (i >= turb.size()) return null;
        BlockPos p = BlockPos.fromLong(turb.get(i));
        if (!world.isBlockLoaded(p)) return null;
        TileEntity e = world.getTileEntity(p);
        return e instanceof TileGrid g && g.kind() == GridKind.WIND ? g : null;
    }
    static double rated(TileGrid g) { return g.towerSections() > 0 ? RATED_KW[Math.max(0, Math.min(2, g.rotorSize()))] : 500; }
    static double kw(TileGrid g) { return g.pv("out") * Elec.W_PER_FE_T / 1000; }

    static double angDiff(double a, double b) { double d = ((a - b) % 360 + 540) % 360 - 180; return d; }
    /** the pitch a turbine holds: fine below rated wind, pitched out to hold rated power above 12 m/s, feathered stopped */
    static double pitchFor(double v, boolean turning) { return !turning ? 90 : v <= 12 ? 0 : Math.min(25, 2.2 * (v - 12)); }
    /** nacelle vibration, mm/s RMS */
    static double vibFor(double rpm, double yawErr, double iceMm, double imbalance, double v, boolean turning) {
        if (!turning) return 0.3;
        return 0.8 + rpm * 0.06 + Math.abs(yawErr) * 0.05 + iceMm * 1.2 + imbalance * rpm * 0.04 + (v > 20 ? (v - 20) * 0.3 : 0);
    }
    /** each rotor's own small mass imbalance, 0..1, fixed by where it stands */
    static double imbalance(long p) { long h = p * 0x9E3779B97F4A7C15L; return ((h >>> 40) & 0xFFFF) / 65535.0; }

    int find() {
        List<TileGrid> l = new ArrayList<>();
        for (TileEntity e : new ArrayList<>(world.loadedTileEntityList))
            if (e instanceof TileGrid g && !g.isInvalid() && g.kind() == GridKind.WIND && g.getPos().distanceSq(pos) < 512 * 512) l.add(g);
        l.sort(Comparator.comparingDouble(g -> g.getPos().distanceSq(pos)));
        turb.clear();
        Arrays.fill(why, null); Arrays.fill(manYaw, -1);
        for (int i = 0; i < Math.min(MAX, l.size()); i++) { turb.add(l.get(i).getPos().toLong()); yaw[i] = Wind.from(world); }
        controlsChanged();
        return turb.size();
    }

    String cmd(int i, String what, String reason) {
        TileGrid g = t(i);
        if (g == null) return "§cTurbine " + (i + 1) + " not reachable";
        String r = g.wiredPress(what, wiredName());
        g.controlsChanged();
        if (r != null && r.contains("LOCKED OUT")) return r;
        why[i] = what.equals("stop") ? reason : null;
        return r;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 13) return;
        boolean on = live() && ctl.get("m_estop") == 0;
        mainsTick(live() ? 600 : 0);
        postLoad(live() ? 600 : 0);
        if (turb.isEmpty() && age % 1200 == 13) find();
        double dir = Wind.from(world);
        parkKw = 0; ratedKw = 0; windHub = 0;
        for (int i = 0; i < turb.size(); i++) {
            TileGrid g = t(i);
            if (g == null) continue;
            double v = Wind.at(world, g.hubHeightM());
            windHub = Math.max(windHub, v);
            boolean turning = g.rotorTurning();
            double target = yawAuto() || manYaw[i] < 0 ? dir : manYaw[i];
            double d = angDiff(target, yaw[i]);
            yaw[i] = ((yaw[i] + Math.max(-0.5, Math.min(0.5, d))) % 360 + 360) % 360;
            double err = angDiff(dir, yaw[i]);
            double pt = pitchFor(v, turning);
            pitch[i] += Math.max(-5, Math.min(5, pt - pitch[i]));
            vib[i] = vibFor(g.rotorRpm(), err, Weather.on() ? Weather.iceMm(world, g.getPos().up(g.towerSections() + 1)) : 0, imbalance(turb.get(i)), v, turning);
            parkKw += kw(g); ratedKw += rated(g);
            if (!on) continue;
            if (turning && vib[i] > 7.1 && Env7Config.vibTrips) {
                cmd(i, "stop", "VIB");
                trip("vib" + i, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "WIND TURBINE %d VIBRATION TRIP %.1f mm/s (limit 7.1)", i + 1, vib[i]));
            }
            standing("vibh" + i, turning && vib[i] > 4.5, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "WIND TURBINE %d HIGH VIBRATION %.1f mm/s", i + 1, vib[i]));
            misT[i] = turning && Math.abs(err) > 25 ? misT[i] + 1 : 0;
            if (misT[i] >= 30) { cmd(i, "stop", "YAW"); event(String.format(Locale.ROOT, "TURBINE %d STOPPED - yaw misaligned %.0f° for 30 s", i + 1, err)); misT[i] = 0; }
            if ("YAW".equals(why[i]) && Math.abs(err) < 10) { cmd(i, "start", null); event("TURBINE " + (i + 1) + " yawed in - restarted"); }
        }
        if (on) { stormControl(); curtail(); }
        else if (ctl.get("m_estop") == 1) for (int i = 0; i < turb.size(); i++) { TileGrid g = t(i); if (g != null && g.rotorTurning()) cmd(i, "stop", "ESTOP"); }
        lamps();
    }

    void stormControl() {
        boolean was = storm;
        if (stormOn() && windHub > stormV()) { storm = true; stormClearT = 0; }
        else if (storm) { stormClearT = windHub < stormV() - 3 ? stormClearT + 1 : 0; if (stormClearT >= 60 || !stormOn()) storm = false; }
        if (storm) for (int i = 0; i < turb.size(); i++) { TileGrid g = t(i); if (g != null && g.rotorTurning()) cmd(i, "stop", "STORM"); }
        if (storm && !was) { event(String.format(Locale.ROOT, "STORM SHUTDOWN: %.1f m/s at hub over the %d m/s limit", windHub, stormV())); standing("storm", true, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "WIND PARK " + at() + " STORM SHUTDOWN"); }
        if (!storm && was) {
            standing("storm", false, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "");
            int k = 0; for (int i = 0; i < turb.size(); i++) if ("STORM".equals(why[i])) { cmd(i, "start", null); k++; }
            event("STORM OVER - " + k + " turbine(s) restarted");
        }
    }

    void curtail() {
        double allowed = ratedKw * cap() / 100.0;
        if (++curtT < 10) return;
        curtT = 0;
        if (parkKw > allowed * 1.02) {
            for (int i = turb.size() - 1; i >= 0; i--) { TileGrid g = t(i); if (g != null && g.rotorTurning()) { cmd(i, "stop", "CURTAIL"); event(String.format(Locale.ROOT, "CURTAILED turbine %d: park %.0f kW over the %d %% cap (%.0f kW)", i + 1, parkKw, cap(), allowed)); return; } }
        }
        for (int i = 0; i < turb.size(); i++) {
            if (!"CURTAIL".equals(why[i])) continue;
            TileGrid g = t(i);
            if (g == null) continue;
            double expect = rated(g) * Wind.curve(Wind.at(world, g.hubHeightM()));
            if (parkKw + expect <= allowed && !storm) { cmd(i, "start", null); event("turbine " + (i + 1) + " released from curtailment"); }
            return;
        }
    }

    void lamps() {
        boolean p = powered();
        int i = sel();
        put("pwr", p); put("sup", p && mains.ok); put("storm", p && storm); put("auto", p && yawAuto()); put("est", p && ctl.get("m_estop") == 1);
        boolean curt = false, vh = false, ym = false;
        for (int k = 0; k < MAX; k++) {
            TileGrid g = t(k);
            String n = String.valueOf(k + 1);
            put("tr" + n, p && g != null && g.rotorTurning());
            put("tf" + n, p && g != null && !g.rotorTurning() && (why[k] != null || g.pv("fault") == 1));
            put("ts" + n, p && k == i);
            curt |= "CURTAIL".equals(why[k]); vh |= g != null && vib[k] > 4.5; ym |= misT[k] > 0;
        }
        put("curt", p && curt); put("vib", p && vh); put("yawe", p && ym);
        TileGrid g = t(i);
        double dir = Wind.from(world);
        put("windg", (int) Math.round(windHub)); put("parkg", ratedKw <= 0 ? 0 : (int) Math.round(parkKw / ratedKw * 100));
        put("vibg", g == null ? 0 : (int) Math.round(vib[i] * 10)); put("pitchg", g == null ? 0 : (int) Math.round(pitch[i]));
        text("wind", String.format(Locale.ROOT, "%.1f M/S", windHub));
        text("dir", "FROM " + Wind.compass(dir) + String.format(Locale.ROOT, " %03.0f", dir));
        text("park", String.format(Locale.ROOT, "%.2f MW", parkKw / 1000));
        text("cap", "CAP " + cap() + "%");
        text("tsel", g == null ? "T" + (i + 1) + (i < turb.size() ? " LOST" : " NONE") : String.format(Locale.ROOT, "T%d %.0f KW %s", i + 1, kw(g), why[i] == null ? (g.rotorTurning() ? "RUN" : "IDLE") : why[i]));
        text("yaw", g == null ? "" : String.format(Locale.ROOT, "YAW %03.0f %+.0f", yaw[i], angDiff(dir, yaw[i])));
        text("pitch", g == null ? "" : String.format(Locale.ROOT, "PITCH %.0f", pitch[i]));
        text("vibx", g == null ? "" : String.format(Locale.ROOT, "%.1f MM/S", vib[i]));
        text("rpm", g == null ? "" : String.format(Locale.ROOT, "%.1f RPM", g.rotorRpm()));
        text("line", !p ? "" : !mains.ok ? "NO SUPPLY" : storm ? "STORM SHUTDOWN" : ctl.get("m_estop") == 1 ? "PARK E-STOP" : turb.isEmpty() ? "PRESS FIND" : turb.size() + " TURBINES ONLINE");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        int i = sel();
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "find": { int n = find(); event("FIND: " + n + " wind turbine(s) within 512 blocks"); return "§a" + n + " wind turbine(s) on the SCADA"; }
            case "start": case "stop": {
                String l = lockedOut(p); if (l != null) return l;
                if (id.equals("start") && ctl.get("m_estop") == 1) return "§cPark E-STOP is in";
                if (id.equals("start") && storm) return "§cStorm shutdown active";
                if (id.equals("start") && "VIB".equals(why[i])) return "§cVibration trip - RESET first";
                String r = cmd(i, id, "MANUAL");
                event("TURBINE " + (i + 1) + " " + id.toUpperCase(Locale.ROOT) + " by " + who(p));
                return r;
            }
            case "reset": {
                String l = lockedOut(p); if (l != null) return l;
                if ("VIB".equals(why[i]) || "ESTOP".equals(why[i])) { why[i] = "MANUAL"; AlarmManager.get(world).clear("p7:" + pos.toLong() + ":vib" + i); }
                TileGrid g = t(i); if (g != null) g.wiredPress("reset", wiredName());
                return "§aTurbine " + (i + 1) + " reset - press START";
            }
            case "yawl": case "yawr": {
                String l = lockedOut(p); if (l != null) return l;
                if (yawAuto()) return "§eYAW is on AUTO - turn it to MAN";
                if (t(i) == null) return "§7No turbine " + (i + 1);
                manYaw[i] = ((manYaw[i] < 0 ? yaw[i] : manYaw[i]) + (id.equals("yawl") ? -10 : 10) + 360) % 360;
                return String.format(Locale.ROOT, "§eTurbine %d yaw target %03.0f°", i + 1, manYaw[i]);
            }
            case "startall": case "stopall": {
                String l = lockedOut(p); if (l != null) return l;
                boolean start = id.equals("startall");
                if (start && (storm || ctl.get("m_estop") == 1)) return "§cStorm shutdown / E-STOP active";
                int k = 0;
                for (int j = 0; j < turb.size(); j++) { if (start && "VIB".equals(why[j])) continue; if (cmd(j, start ? "start" : "stop", "MANUAL") != null) k++; }
                event((start ? "START ALL" : "STOP ALL") + " by " + who(p) + " - " + k + " turbine(s)");
                return "§e" + k + " turbine(s) " + (start ? "released" : "stopped");
            }
            case "ack": for (int k = 0; k < MAX; k++) AlarmManager.get(world).clear("p7:" + pos.toLong() + ":vib" + k); return "§7Acknowledged";
            case "m_estop":
                if (ctl.get("m_estop") == 0) { ctl.set("m_estop", 1); for (int j = 0; j < turb.size(); j++) cmd(j, "stop", "ESTOP"); event("PARK E-STOP by " + who(p)); return "§cPARK EMERGENCY STOP - every turbine braked"; }
                return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Wind Turbine Park Control Room " + at(), !powered() ? "§cNO 12 V" : String.format(Locale.ROOT, "§f%.2f MW", parkKw / 1000), page, "PARK", "TURBINES", "LOG");
        double dir = Wind.from(world);
        switch (page) {
            case 1 -> {
                for (int i = 0; i < turb.size(); i++) {
                    TileGrid g = t(i);
                    if (g == null) { s.line("§8T" + (i + 1) + " not loaded"); continue; }
                    s.line(String.format(Locale.ROOT, "%sT%-2d §f%5.0f kW §7of %4.0f  %4.1f m/s %4.1f rpm  yaw %03.0f (%+3.0f) pitch %2.0f  vib %s%.1f§7  %s", sel() == i ? "§e" : "§7", i + 1, kw(g), rated(g),
                            Wind.at(world, g.hubHeightM()), g.rotorRpm(), yaw[i], angDiff(dir, yaw[i]), pitch[i], vib[i] > 7.1 ? "§c" : vib[i] > 4.5 ? "§e" : "§a", vib[i], why[i] == null ? (g.rotorTurning() ? "§arun" : "§7idle") : "§c" + why[i]));
                }
                if (turb.isEmpty()) s.line("§7No turbines - press FIND");
                s.button("startall", "START ALL", Scr.GREEN).button("stopall", "STOP ALL", Scr.RED).button("find", "FIND", Scr.BLUE);
            }
            case 2 -> logPage(s);
            default -> {
                s.bar("PARK OUTPUT", parkKw, Math.max(1, ratedKw), 0x30A050, String.format(Locale.ROOT, "%.2f MW of %.2f MW installed, cap %d %%", parkKw / 1000, ratedKw / 1000, cap()));
                s.bar("HUB WIND", windHub, 30, windHub > stormV() ? 0xC03020 : 0x3070C0, String.format(Locale.ROOT, "%.1f m/s from %s (storm stop at %d m/s %s)", windHub, Wind.compass(dir), stormV(), stormOn() ? "ON" : "OFF"));
                int run = 0; for (int i = 0; i < turb.size(); i++) { TileGrid g = t(i); if (g != null && g.rotorTurning()) run++; }
                s.line("§7Turbines: §f" + run + " running of " + turb.size() + "  §7yaw: §f" + (yawAuto() ? "AUTO" : "MANUAL") + (storm ? "  §cSTORM SHUTDOWN" : ""));
                s.line("§7Supply: §f" + mains.what);
                for (int c = 0; c < CAP.length; c++) s.button("cap" + c, CAP[c] + " %", CAP[c] == cap() ? Scr.GREEN : Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("cap") && a.length() == 4) { ctl.set("s_cap", a.charAt(3) - '0'); controlsChanged(); event("CAP " + cap() + " % by " + who(p)); return "§eCurtailment cap " + cap() + " %"; }
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        long[] a = new long[turb.size()]; for (int i = 0; i < a.length; i++) a[i] = turb.get(i);
        NBTTagCompound l = new NBTTagCompound();
        for (int i = 0; i < a.length; i++) {
            NBTTagCompound c = new NBTTagCompound();
            c.setLong("p", a[i]); c.setDouble("yaw", yaw[i]); c.setDouble("man", manYaw[i]); c.setString("why", why[i] == null ? "" : why[i]);
            l.setTag(String.valueOf(i), c);
        }
        t.setTag("turb", l); t.setBoolean("storm", storm);
    }
    @Override protected void restore(NBTTagCompound t) {
        turb.clear();
        NBTTagCompound l = t.getCompoundTag("turb");
        for (int i = 0; i < MAX && l.hasKey(String.valueOf(i)); i++) {
            NBTTagCompound c = l.getCompoundTag(String.valueOf(i));
            turb.add(c.getLong("p")); yaw[i] = c.getDouble("yaw"); manYaw[i] = c.hasKey("man") ? c.getDouble("man") : -1; why[i] = c.getString("why").isEmpty() ? null : c.getString("why");
        }
        storm = t.getBoolean("storm");
    }
}
