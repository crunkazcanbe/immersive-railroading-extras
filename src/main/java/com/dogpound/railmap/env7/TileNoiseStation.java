package com.dogpound.railmap.env7;

import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.biz.BizData;
import com.dogpound.railmap.biz.Towns;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;

/**
 * Noise and Vibration Monitoring Station (batch 7 #97 - extends the environment accounting's town noise): a Class 1
 * sound level meter on a 4 m mast (windshield, bird spikes) and a buried triaxial geophone, logging in a roadside
 * cabinet. Every second it adds up the sound of every moving train within 200 blocks - rolling noise per vehicle
 * (30 log v), diesel engines, electric fans; 6 dB per doubled distance - over the background (and rain on the
 * windshield), and the ground vibration (peak particle velocity, falls off as distance^-1.5) of the trains within 60.
 * It keeps LAeq,1s, the LAmax of each pass, the hourly LAeq and the day (07-22) / night (22-07) LAeq, against limits set
 * on the selectors. MONITOR only logs; RECOMMEND raises the speed that would meet the limit (from the measured pass:
 * L ~ 30 log v, PPV ~ v); IMPOSE puts that speed out as a real TSR (lifted at the next period change). QUIET HOURS
 * holds that TSR all night. The microphone drifts (config) - calibrate it with the CAL key and the 94 dB calibrator.
 * 12 V + 120 / 240 V (mic heater, modem).
 */
public class TileNoiseStation extends P7Tile {
    static final int[] DAY = {55, 60, 65, 70}, NIGHT = {45, 50, 55, 60}, LMAX = {70, 75, 80, 85};
    static final double[] PPV = {0.3, 1.0, 3.0};
    static final String[] ACT = {"MONITOR", "RECOMMEND", "IMPOSE"};

    double laeq = 35, ppv, drift;
    double passMax, passKmh, passPpv, passPpvKmh, lastPassMax, lastPassKmh, lastPassPpv;
    int quietT, passes, exceed, recKmh, tsrId;
    final double[] buckets = new double[10];          // 5 s energy buckets: the last game hour (1000 ticks)
    double bucketE, periodE; int bucketN, periodN, bi;
    double leqH = 35, leqPeriod = 35, lmaxPeriod;
    boolean night, lastNight, tsrAuto, hourExc;
    long lastCal;

    public TileNoiseStation() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Noise station " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : String.format(Locale.ROOT, "LAeq %.1f dB · 1h %.1f · LAmax %.1f · PPV %.2f mm/s · %s%s", laeq, leqH, lmaxPeriod, ppv, ACT[act()], mains.ok ? "" : " · NO SUPPLY"); }
    @Override public int wiredLamp() { return !live() ? 3 : exceed > 0 ? 2 : 1; }

    int dayLim() { return DAY[Math.floorMod(ctl.get("s_day"), DAY.length)]; }
    int nightLim() { return NIGHT[Math.floorMod(ctl.get("s_night"), NIGHT.length)]; }
    int lmaxLim() { return LMAX[Math.floorMod(ctl.get("s_lmax"), LMAX.length)]; }
    double ppvLim() { return PPV[Math.floorMod(ctl.get("s_ppv"), PPV.length)]; }
    int act() { return Math.floorMod(ctl.get("s_act"), ACT.length); }
    boolean quiet() { return ctl.get("s_quiet") == 1; }
    boolean calDue() { return world.getTotalWorldTime() - lastCal > 48000 || Math.abs(drift) > 1; }

    /** one vehicle's A-weighted level at distance d (m): rolling noise 30 log v, a diesel's engine, an electric's fans */
    static double vehicleDb(double kmh, double d, boolean loco, boolean diesel) {
        double l25 = 65 + 30 * Math.log10(Math.max(10, kmh) / 50);
        if (loco) l25 = 10 * Math.log10(Math.pow(10, l25 / 10) + Math.pow(10, (diesel ? 77 : 67) / 10.0));
        return l25 - 20 * Math.log10(Math.max(3, d) / 25);
    }
    /** peak particle velocity mm/s at d (m) */
    static double ppv(double kmh, double d, boolean loco) { return (loco ? 0.6 : 0.3) * (kmh / 50) * Math.pow(Math.max(3, d) / 10, -1.5); }
    static double dbSum(double a, double b) { return 10 * Math.log10(Math.pow(10, a / 10) + Math.pow(10, b / 10)); }
    /** the speed that brings a measured pass down to the limit: noise L ~ 30 log v, vibration PPV ~ v; rounded down to 5 km/h, 20 at least */
    static int speedFor(double kmh, double lmax, double lim, double ppvMeas, double ppvLim) {
        double v = kmh;
        if (lmax > lim) v = Math.min(v, kmh * Math.pow(10, (lim - lmax) / 30));
        if (ppvMeas > ppvLim && ppvMeas > 0) v = Math.min(v, kmh * ppvLim / ppvMeas);
        return Math.max(20, (int) (Math.floor(v / 5) * 5));
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 9) return;
        boolean on = live();
        mainsTick(on ? 150 : 0);
        postLoad(on ? 150 : 0);
        long now = world.getTotalWorldTime();
        int hr = DepotClock.hour(world);
        night = hr >= 22 || hr < 7;
        if (on && Env7Config.micDrift > 0) drift += Env7Config.micDrift / 1200.0 * ((pos.toLong() & 1) == 0 ? 1 : -1);
        // measure
        double e = Math.pow(10, (world.isRaining() ? 45 : 35) / 10.0), pv = 0, loudKmh = 0, loud = 0;
        boolean train = false;
        for (EntityMoveableRollingStock s : E7.stock(world)) {
            double v = E7.kmh(s);
            if (v < 2) continue;
            cam72cam.mod.math.Vec3d p = s.getPosition();
            double d = Math.sqrt(p.distanceToSquared(new cam72cam.mod.math.Vec3d(pos.getX() + 0.5, pos.getY() + 4, pos.getZ() + 0.5)));
            if (d > 200) continue;
            boolean loco = s instanceof Locomotive, diesel = s instanceof cam72cam.immersiverailroading.entity.LocomotiveDiesel ld && !ld.prideElectric;
            double l = vehicleDb(v, d, loco, diesel);
            e += Math.pow(10, l / 10);
            if (l > loud) { loud = l; loudKmh = v; }
            if (d < 60) { double q = ppv(v, d, loco); if (q > pv) pv = q; }
            train = true;
        }
        double trueDb = 10 * Math.log10(e);
        laeq = trueDb + drift; ppv = pv;
        if (!on) return;
        // integrate
        bucketE += Math.pow(10, laeq / 10); bucketN++;
        periodE += Math.pow(10, laeq / 10); periodN++;
        if (bucketN >= 5) { buckets[bi++ % buckets.length] = bucketE / bucketN; bucketE = 0; bucketN = 0;
            double s = 0; int n = Math.min(bi, buckets.length); for (int i = 0; i < n; i++) s += buckets[i];
            leqH = 10 * Math.log10(s / Math.max(1, n));
            boolean exc = leqH > (night ? nightLim() : dayLim());
            if (exc && !hourExc && bi >= buckets.length) { exceed++; event(String.format(Locale.ROOT, "HOURLY LAeq %.1f dB over the %s limit %d dB", leqH, night ? "night" : "day", night ? nightLim() : dayLim())); }
            hourExc = exc;
        }
        leqPeriod = 10 * Math.log10(periodE / Math.max(1, periodN));
        lmaxPeriod = Math.max(lmaxPeriod, laeq);
        // a pass: from the first train sound to five quiet seconds after
        if (train && loud > 50) { quietT = 0; if (laeq > passMax) { passMax = laeq; passKmh = loudKmh; } if (pv > passPpv) { passPpv = pv; passPpvKmh = loudKmh; } }
        else if (passMax > 0 && ++quietT >= 5) endPass();
        // period change: lift the TSR this station put out, start a new period
        if (night != lastNight) {
            event(String.format(Locale.ROOT, "%s PERIOD ENDED: LAeq %.1f dB (limit %d), LAmax %.1f dB, %d pass(es), %d exceedance(s)", lastNight ? "NIGHT" : "DAY", leqPeriod, lastNight ? nightLim() : dayLim(), lmaxPeriod, passes, exceed));
            lastNight = night; periodE = 0; periodN = 0; lmaxPeriod = 0; passes = 0; exceed = 0;
            if (tsrAuto) { tsrId = E7.lift(world, tsrId, wiredName()); tsrAuto = false; event("noise TSR lifted at the period change"); }
        }
        if (quiet() && night && act() == 2 && !E7.tsrLive(world, tsrId)) {
            tsrId = E7.tsr(world, 0, "quiet hours " + pos.getX() + "," + pos.getZ(), pos, 96, recKmh > 0 ? recKmh : 40, wiredName()); tsrAuto = true;
            event("QUIET HOURS: " + (recKmh > 0 ? recKmh : 40) + " km/h TSR until 07:00 (#" + tsrId + ")");
        }
        standing("cal", calDue(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "NOISE STATION " + at() + " CALIBRATION DUE");
        lamps(train);
    }

    void endPass() {
        passes++;
        lastPassMax = passMax; lastPassKmh = passKmh; lastPassPpv = passPpv;
        boolean nExc = night && passMax > lmaxLim(), vExc = passPpv > ppvLim();
        String msg = String.format(Locale.ROOT, "PASS LAmax %.1f dB at %.0f km/h, PPV %.2f mm/s", passMax, passKmh, passPpv);
        if (nExc || vExc) {
            exceed++;
            recKmh = speedFor(Math.max(passKmh, passPpvKmh), passMax, nExc ? lmaxLim() : 999, passPpv, vExc ? ppvLim() : 999);
            msg += (nExc ? " - OVER the night LAmax " + lmaxLim() + " dB" : "") + (vExc ? " - OVER the PPV limit " + ppvLim() + " mm/s" : "") + " - " + recKmh + " km/h would meet it";
            if (act() >= 1) AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":exc", AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "NOISE STATION " + at() + ": " + (nExc ? "NOISE" : "VIBRATION") + " LIMIT EXCEEDED - recommend " + recKmh + " km/h", pos, false);
            if (act() == 2 && !E7.tsrLive(world, tsrId)) { tsrId = E7.tsr(world, 0, "noise " + pos.getX() + "," + pos.getZ(), pos, 96, recKmh, wiredName()); tsrAuto = true; msg += " - TSR #" + tsrId + " imposed"; }
        }
        event(msg);
        passMax = 0; passKmh = 0; passPpv = 0; passPpvKmh = 0; quietT = 0;
    }

    Towns.Town town() {
        Towns.Town best = null; double bd = 256 * 256;
        for (Towns.Town t : BizData.get(world).towns.towns.values()) { double d = t.at().distanceSq(pos); if (d < bd) { bd = d; best = t; } }
        return best;
    }

    void lamps(boolean train) {
        boolean p = powered();
        put("pwr", p); put("sup", p && mains.ok); put("train", p && train); put("exc", p && exceed > 0); put("night", p && night); put("tsrl", p && E7.tsrLive(world, tsrId));
        put("rec", p); put("vib", p && ppv > ppvLim()); put("cal", p && calDue());
        put("dbg", (int) Math.round(laeq)); put("ppvg", (int) Math.round(Math.min(50, ppv * 10)));
        text("laeq", String.format(Locale.ROOT, "%.1f DB", laeq));
        text("lmax", String.format(Locale.ROOT, "MAX %.1f", lmaxPeriod));
        text("leqh", String.format(Locale.ROOT, "1H %.1f", leqH));
        text("ppv", String.format(Locale.ROOT, "%.2f MM/S", ppv));
        Towns.Town t = town();
        text("town", t == null ? "NO TOWN NEAR" : t.name.toUpperCase(Locale.ROOT));
        text("period", (night ? "NIGHT LIM " + nightLim() : "DAY LIM " + dayLim()) + " " + ACT[act()].charAt(0));
        text("line", !mains.ok ? "NO SUPPLY" : calDue() ? "CAL DUE" : recKmh > 0 ? "REC " + recKmh + " KM/H" : "LOGGING");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "calib": {
                String l = lockedOut(p); if (l != null) return l;
                if (ctl.get("k_cal") != 1) return "§cTurn the CAL key first (it stops the logging during the check)";
                double read = 94 + drift;
                event(String.format(Locale.ROOT, "CALIBRATION by %s: 94.0 dB calibrator read %.1f dB - adjusted %+.1f dB", who(p), read, -drift));
                drift = 0; lastCal = world.getTotalWorldTime();
                return String.format(Locale.ROOT, "§aCalibrator 94.0 dB read %.1f dB - corrected", read);
            }
            case "reset": lmaxPeriod = laeq; recKmh = 0; return "§7Max hold and recommendation reset";
            case "tsr": {
                String l = lockedOut(p); if (l != null) return l;
                if (E7.tsrLive(world, tsrId)) { tsrId = E7.lift(world, tsrId, who(p)); tsrAuto = false; event("noise TSR lifted by " + who(p)); return "§eTSR being taken out"; }
                int k = recKmh > 0 ? recKmh : 40;
                tsrId = E7.tsr(world, 0, "noise " + pos.getX() + "," + pos.getZ(), pos, 96, k, who(p) + " (noise station)"); tsrAuto = false;
                event("noise TSR " + k + " km/h by " + who(p));
                return "§6Noise TSR " + k + " km/h requested (#" + tsrId + ")";
            }
            case "ack": AlarmManager.get(world).clear("p7:" + pos.toLong() + ":exc"); exceed = 0; return "§7Acknowledged";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Noise and Vibration Monitoring Station " + at(), !powered() ? "§cNO 12 V" : String.format(Locale.ROOT, "§f%.1f dB(A)", laeq), page, "LIVE", "LIMITS", "LOG");
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§7Day 07-22 LAeq limit: §f%d dB   §7night 22-07: §f%d dB   §7night LAmax: §f%d dB   §7PPV: §f%.1f mm/s", dayLim(), nightLim(), lmaxLim(), ppvLim()));
                s.line("§7Action: §f" + ACT[act()] + "   §7quiet hours: §f" + (quiet() ? "ON (TSR all night when IMPOSE)" : "off"));
                s.line(String.format(Locale.ROOT, "§7Last pass: §f%.1f dB at %.0f km/h, PPV %.2f mm/s  §7recommended: §f%s", lastPassMax, lastPassKmh, lastPassPpv, recKmh > 0 ? recKmh + " km/h" : "-"));
                Towns.Town t = town();
                if (t != null) s.line(String.format(Locale.ROOT, "§7Nearest town: §f%s §7(%s) railway Leq yesterday §f%.1f dB", t.name, t.tier(), BizData.get(world).env.noiseAt(t.at(), t.barriers)));
                for (int i = 0; i < ACT.length; i++) s.button("act" + i, ACT[i], act() == i ? Scr.GREEN : Scr.GREY);
                s.button("tsr", "TSR ON/OFF", Scr.AMBER);
            }
            case 2 -> logPage(s);
            default -> {
                s.bar("LAeq,1s", laeq, 110, laeq > (night ? nightLim() : dayLim()) ? 0xC09020 : 0x30A050, String.format(Locale.ROOT, "%.1f dB(A)%s", laeq, Math.abs(drift) > 0.05 ? String.format(Locale.ROOT, " (mic drift %+.1f)", drift) : ""));
                s.bar("LAeq,1h", leqH, 110, leqH > (night ? nightLim() : dayLim()) ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.1f dB, %s period so far %.1f dB", leqH, night ? "night" : "day", leqPeriod));
                s.bar("LAmax", lmaxPeriod, 110, night && lmaxPeriod > lmaxLim() ? 0xC03020 : 0x3070C0, String.format(Locale.ROOT, "%.1f dB this period", lmaxPeriod));
                s.bar("PPV", ppv, 5, ppv > ppvLim() ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.2f mm/s (limit %.1f)", ppv, ppvLim()));
                s.line(String.format(Locale.ROOT, "§7Passes this period: §f%d  §7exceedances: §f%d  §7TSR: §f%s  §7calibrated: §f%s", passes, exceed, E7.tsrLive(world, tsrId) ? "#" + tsrId : "none", calDue() ? "§eDUE" : "ok"));
                s.button("calib", "CALIBRATE", Scr.BLUE).button("reset", "RESET MAX", Scr.GREY).button("ack", "ACK", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("act") && a.length() == 4) { ctl.set("s_act", a.charAt(3) - '0'); controlsChanged(); event("ACTION " + ACT[act()] + " by " + who(p)); return "§e" + ACT[act()]; }
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        t.setDouble("drift", drift); t.setLong("cal", lastCal); t.setInteger("tsr", tsrId); t.setBoolean("tsrAuto", tsrAuto); t.setInteger("rec", recKmh);
        t.setDouble("pE", periodE); t.setInteger("pN", periodN); t.setDouble("lmaxP", lmaxPeriod); t.setInteger("passes", passes); t.setInteger("exc", exceed); t.setBoolean("night", lastNight);
    }
    @Override protected void restore(NBTTagCompound t) {
        drift = t.getDouble("drift"); lastCal = t.getLong("cal"); tsrId = t.getInteger("tsr"); tsrAuto = t.getBoolean("tsrAuto"); recKmh = t.getInteger("rec");
        periodE = t.getDouble("pE"); periodN = t.getInteger("pN"); lmaxPeriod = t.getDouble("lmaxP"); passes = t.getInteger("passes"); exceed = t.getInteger("exc"); lastNight = t.getBoolean("night"); night = lastNight;
    }

    @Override public void onLoad() { super.onLoad(); if (world != null && !world.isRemote && lastCal == 0) lastCal = world.getTotalWorldTime(); }
}
