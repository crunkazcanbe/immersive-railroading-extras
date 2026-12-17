package com.dogpound.railmap.power7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.Locale;
import java.util.Random;

/**
 * Brake Dynamometer (batch 7 #74): an inertia dyno - a flywheel stack standing in for the vehicle's mass on one wheel,
 * a 150 kW drive motor on 480 V, and the brake rigging pressing a set of composition brake blocks (a depot spare) on a
 * wheel tread. Real physics at 10 Hz: the flywheel's kinetic energy (½ m v² for the selected axle load) is spun up by
 * the motor (a real load on the grid) and taken out by the blocks: F = μ(T, v) x block force (bar x 12 kN), the heat
 * goes into the tread and blocks (they fade over 200 °C), the blower cools them.
 * <p>
 * The test (UIC 541-3 style): three stops in a row from the set speed at the set pressure, no cooling between - the
 * stopping distance against the target for the nominal friction (±15 %), the mean μ (0.22-0.35), the fade from the
 * first to the third stop (85 %+ kept), the peak tread temperature (400 °C max) and what is left of the blocks (15 mm
 * minimum). CERTIFY / REJECT like the motor bench.
 */
public class TileBrakeDyno extends TestBench {
    static final double[] LOAD_T = {10, 15, 20, 22.5};
    static final int[] SPEED = {40, 80, 120, 160};
    static final double[] BAR = {1.5, 2.5, 3.5, 3.8};
    static final double MOTOR_W = 150_000, KN_PER_BAR = 12_000, HEAT_J_PER_K = 60_000, MU_NOM = 0.27, AMB = 25;

    double v, temp = AMB, wearMm;           // flywheel m/s, tread / block °C, block wear this fixture
    boolean spinning, braking, blower;
    double stopDist, stopTime, stopMuSum, stopMuN, stopV0, peakT, lastMu;
    int stops, autoLeft;
    final double[] sDist = new double[3], sMu = new double[3], sPeak = new double[3], sTarget = new double[3];
    String verdict = "";
    double motorW;

    public TileBrakeDyno() { super(new Supply(Elec.Level.AC480)); }

    @Override protected ItemSpare.Spare accepts() { return ItemSpare.Spare.BRAKE_BLOCKS; }
    @Override protected void clearResults() { stops = 0; verdict = ""; wearMm = 0; autoLeft = 0; braking = false; spinning = false; for (int i = 0; i < 3; i++) { sDist[i] = 0; sMu[i] = 0; sPeak[i] = 0; sTarget[i] = 0; } }

    @Override public String wiredName() { return "Brake dynamometer " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : !loaded() ? "no blocks fitted" : String.format(Locale.ROOT, "%.0f km/h · %.0f °C · stop %d/3 %s", v * 3.6, temp, stops, verdict); }
    @Override public int wiredLamp() { return !live() ? 3 : verdict.startsWith("FAIL") ? 2 : 1; }

    double massKg() { return LOAD_T[Math.floorMod(ctl.get("s_load") + 1, LOAD_T.length)] * 1000 / 2; }   // one wheel's share, default 15 t axle
    int speedSet() { return SPEED[Math.floorMod(ctl.get("s_speed") + 2, SPEED.length)]; }                   // default 120 km/h
    double bar() { return BAR[Math.floorMod(ctl.get("s_press") + 2, BAR.length)]; }                         // default 3.5 bar
    boolean guard() { return ctl.get("s_guard") == 1; }

    // ---- this set of blocks ------------------------------------------------------------------------------------------
    double bad() { return 1 - condition() / 100; }
    double mu0() { Random r = rng(11); return MU_NOM + (r.nextDouble() - 0.5) * 0.04 - bad() * 0.07 * (0.5 + r.nextDouble()); }   // glazed / contaminated when worn
    double fadeK() { return 0.25 + bad() * 0.8 + rng(12).nextDouble() * 0.15; }
    double thicknessMm() { return Math.max(0, 12 + 38 * (1 - bad()) - wearMm); }

    /** friction now: fades above 200 °C, a little higher at low speed */
    double mu() { return Math.max(0.05, mu0() * (1 - fadeK() * Math.max(0, temp - 200) / 400) * (1 + 0.12 * Math.max(0, 1 - v / 12.5))); }
    double force() { return braking ? mu() * bar() * KN_PER_BAR : 0; }
    double targetDist() { double a = MU_NOM * bar() * KN_PER_BAR / massKg(); double v0 = speedSet() / 3.6; return v0 * v0 / (2 * a); }

    String spin(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (!loaded()) return "§eNo brake blocks fitted - hold a Brake Block Set and press LOAD";
        if (!guard()) return "§cFlywheel guard OPEN - close it";
        if (ctl.get("m_estop") == 1) return "§cE-stop is in";
        if (braking) return "§eBrake is applied";
        spinning = true;
        PackSounds.play(world, pos, "grid.motor_start", 0.9f, 0.8f);
        return "§bSpinning up to " + speedSet() + " km/h (" + Math.round(massKg() / 1000.0 * 10) / 10.0 + " t per wheel)";
    }

    String apply(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (!loaded()) return "§eNo blocks fitted";
        if (v < speedSet() / 3.6 * 0.97) return String.format(Locale.ROOT, "§eNot at test speed yet (%.0f of %d km/h)", v * 3.6, speedSet());
        spinning = false; braking = true;
        stopDist = 0; stopTime = 0; stopMuSum = 0; stopMuN = 0; stopV0 = v; peakT = temp;
        PackSounds.play(world, pos, "cab.brake_apply", 1f, 0.9f);
        note(String.format(Locale.ROOT, "BRAKE APPLIED %.0f km/h %.1f bar", v * 3.6, bar()));
        return "§bBrake applied at " + bar() + " bar";
    }

    void stopDone() {
        braking = false;
        double mean = stopMuN == 0 ? 0 : stopMuSum / stopMuN;
        lastMu = mean;
        if (stops < 3) { sDist[stops] = stopDist; sMu[stops] = mean; sPeak[stops] = peakT; sTarget[stops] = targetDist(); }
        stops++;
        event(String.format(Locale.ROOT, "STOP %d from %.0f km/h: %.0f m in %.1f s (target %.0f m), mean mu %.3f, peak %.0f °C", stops, stopV0 * 3.6, stopDist, stopTime, targetDist(), mean, peakT));
        PackSounds.play(world, pos, "cab.brake_release", 0.8f, 1f);
        if (stops >= 3) judge();
        else if (autoLeft > 0) { autoLeft--; spinning = true; }
    }

    void judge() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 3; i++) if (sTarget[i] > 0 && Math.abs(sDist[i] / sTarget[i] - 1) > 0.15) { b.append(" DIST").append(i + 1); break; }
        double meanMu = (sMu[0] + sMu[1] + sMu[2]) / 3;
        if (meanMu < 0.22 || meanMu > 0.35) b.append(" MU");
        if (sMu[0] > 0 && sMu[2] / sMu[0] < 0.85) b.append(" FADE");
        if (Math.max(sPeak[0], Math.max(sPeak[1], sPeak[2])) > 400) b.append(" HEAT");
        if (thicknessMm() < 15) b.append(" WORN");
        verdict = b.length() == 0 ? "PASS" : "FAIL" + b;
        autoLeft = 0;
        event(String.format(Locale.ROOT, "BRAKE TEST %s: mean mu %.3f, fade %.0f %%, thickness %.0f mm", verdict, meanMu, sMu[0] > 0 ? sMu[2] / sMu[0] * 100 : 0, thicknessMm()));
        if (verdict.startsWith("FAIL")) AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":fail", AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "BRAKE BLOCKS s/n " + serial() + " FAILED the dyno test at " + at() + ": " + verdict, pos, false);
    }

    @Override
    protected void serverTick() {
        if (age % 2 != 0) return;
        double dt = 0.1;
        boolean on = live();
        if ((spinning || braking) && (!on || ctl.get("m_estop") == 1 || !guard())) {
            String why = !on ? "supply lost" : ctl.get("m_estop") == 1 ? "EMERGENCY STOP" : "GUARD OPENED";
            if (spinning || braking) event("DYNO STOPPED: " + why + " - flywheel coasting down on the parking brake");
            spinning = false; braking = false; autoLeft = 0;
        }
        double m = massKg(), sp = P7Config.benchSpeedup;
        motorW = 0;
        if (spinning) {
            double target = speedSet() / 3.6;
            if (v < target) {
                double f = Math.min(MOTOR_W / Math.max(1, v), 20_000);
                motorW = Math.min(MOTOR_W, f * Math.max(1, v));
                v = Math.min(target, v + f / m * dt * sp);                         // spin-up time compressed
            } else {
                v = target; motorW = 4000;
                if (autoLeft > 0 && stops < 3) apply(null);
            }
        } else if (braking) {
            double f = force();
            double dv = f / m * dt;
            double vNew = Math.max(0, v - dv);
            double e = 0.5 * m * (v * v - vNew * vNew);
            stopDist += (v + vNew) / 2 * dt;
            stopTime += dt;
            stopMuSum += mu(); stopMuN++;
            temp += e / HEAT_J_PER_K;
            wearMm += e / 4.0e8;                                                   // ~1 mm per 400 MJ
            peakT = Math.max(peakT, temp);
            v = vNew;
            if (v <= 0.05) { v = 0; stopDone(); }
        } else v = Math.max(0, v - 0.02 * dt * sp);                                 // bearing / windage drag
        temp -= (temp - AMB) * (blower ? 0.01 : 0.002) * dt * (spinning ? sp : 1);   // tread cooling, time constant ~8 min still air / ~2 min blower
        if (braking && temp > 350 && age % 10 == 0 && world instanceof WorldServer ws)
            ws.spawnParticle(temp > 450 ? EnumParticleTypes.FLAME : EnumParticleTypes.SMOKE_NORMAL, pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5, 3, 0.2, 0.1, 0.2, 0.01);
        if (age % 20 == 0) {
            double w = !on ? 0 : motorW + (blower ? 3000 : 0) + 300;
            mainsTick(w); postLoad(w);
            standing("hot", on && temp > 400, AlarmManager.Cat.FIRE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "BRAKE DYNO %s TREAD %.0f °C - over the 400 °C limit", at(), temp));
        }
        put("pwr", powered()); put("sup", on); put("loaded", on && loaded()); put("guard", on && guard());
        put("spin", on && spinning); put("speed", on && v >= speedSet() / 3.6 * 0.97 && !braking); put("apply", on && braking); put("blow", on && blower);
        put("hot", on && temp > 300); put("fade", on && braking && mu() < mu0() * 0.85); put("pass", on && verdict.startsWith("PASS")); put("fail", on && verdict.startsWith("FAIL"));
        put("auto", on && autoLeft > 0);
        put("kmhg", (int) Math.round(v * 3.6)); put("tg", (int) Math.round(temp)); put("kng", (int) Math.round(force() / 1000)); put("barg", (int) Math.round(bar() * 10));
        text("kmh", on ? String.format(Locale.ROOT, "%.0f", v * 3.6) : "");
        text("dist", on ? String.format(Locale.ROOT, "%.0f", stopDist) : "");
        text("mu", on ? String.format(Locale.ROOT, "%.3f", braking ? mu() : lastMu) : "");
        text("temp", on ? String.format(Locale.ROOT, "%.0f", temp) : "");
        text("line", !on ? "" : !loaded() ? "NO BLOCKS" : braking ? "STOP " + (stops + 1) + " BRAKING" : !verdict.isEmpty() ? verdict : spinning ? "SPIN UP " + speedSet() : String.format(Locale.ROOT, "STOPS %d/3 TGT %.0fM", stops, targetDist()));
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "load": return loadPart(p);
            case "unload": if (v > 0.5) return "§cWait for the flywheel to stop"; return unloadPart(p);
            case "spin": return spin(p);
            case "apply": return apply(p);
            case "release": if (!braking) return "§7Brake not applied"; braking = false; note("BRAKE RELEASED (stop abandoned)"); return "§7Released";
            case "coast": spinning = false; autoLeft = 0; return "§7Drive off - coasting";
            case "blower": blower = !blower; note("BLOWER " + (blower ? "ON" : "OFF")); return blower ? "§aBlower ON" : "§7Blower OFF";
            case "auto": {
                if (stops >= 3) clearStops();
                String r = spin(p);
                if (r.startsWith("§b")) { autoLeft = 3 - stops; note("AUTO 3-STOP TEST by " + who(p)); return "§bAuto test: " + autoLeft + " stops from " + speedSet() + " km/h at " + bar() + " bar"; }
                return r;
            }
            case "clear": clearStops(); return "§7Results cleared";
            case "cert":
                if (!loaded()) return "§eNo blocks fitted";
                if (!verdict.equals("PASS")) return "§cNeeds a PASSED 3-stop test (" + (verdict.isEmpty() ? "not run" : verdict) + ")";
                certify(String.format(Locale.ROOT, "BRAKE PASS mu %.3f fade %.0f%% %.0f mm @%d km/h %.1f bar", (sMu[0] + sMu[1] + sMu[2]) / 3, sMu[2] / sMu[0] * 100, thicknessMm(), speedSet(), bar()), p);
                return "§aCertificate stamped on s/n " + serial();
            case "reject":
                if (!loaded()) return "§eNo blocks fitted";
                if (!verdict.startsWith("FAIL")) return "§eIt has not failed a test";
                reject(verdict, Math.min(condition() + 5, thicknessMm() < 15 ? 5 : 40), p);
                return "§6Rejected - it is a core now";
            default: return null;
        }
    }

    void clearStops() { stops = 0; verdict = ""; for (int i = 0; i < 3; i++) { sDist[i] = 0; sMu[i] = 0; sPeak[i] = 0; sTarget[i] = 0; } }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Brake Dynamometer " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : braking ? "§6BRAKING" : spinning ? "§bSPIN-UP" : "§aREADY", page, "LIVE", "RESULTS", "LOG");
        switch (page) {
            case 1 -> {
                s.line(loaded() ? "§7Fitted: §f" + part().getDisplayName() + " §7s/n §f" + serial() + String.format(Locale.ROOT, "  §7thickness §f%.0f mm", thicknessMm()) : "§eNo blocks fitted");
                if (loaded() && part().getTagCompound().hasKey("p7cert")) s.line("§aCertified: " + part().getTagCompound().getString("p7certAt"));
                for (int i = 0; i < 3; i++)
                    s.line(i < stops ? String.format(Locale.ROOT, "§fSTOP %d  §7%.0f m §8(target %.0f m, %+.0f %%)  §7mean μ §f%.3f  §7peak §f%.0f °C", i + 1, sDist[i], sTarget[i], (sDist[i] / Math.max(1, sTarget[i]) - 1) * 100, sMu[i], sPeak[i]) : "§8STOP " + (i + 1) + "  -");
                s.line(verdict.isEmpty() ? "§8No verdict yet - 3 stops in a row" : (verdict.startsWith("PASS") ? "§a" : "§c") + "RESULT: " + verdict);
                s.line("§8Limits: distance ±15 %, mean μ 0.22-0.35, fade ≥ 85 %, peak ≤ 400 °C, ≥ 15 mm left");
                s.button("auto", "AUTO 3 STOPS", Scr.BLUE).button("cert", "CERTIFY", Scr.GREEN).button("reject", "REJECT", Scr.AMBER).button("clear", "CLEAR", Scr.GREY);
                s.button("load", "LOAD", Scr.GREY).button("unload", "UNLOAD", Scr.GREY);
            }
            case 2 -> logPage(s);
            default -> {
                s.bar("SPEED", v * 3.6, 170, 0x3080D0, String.format(Locale.ROOT, "%.1f km/h (set %d)", v * 3.6, speedSet()));
                s.bar("BRAKE FORCE", force() / 1000, 15, 0xC09020, String.format(Locale.ROOT, "%.1f kN at %.1f bar  μ %.3f", force() / 1000, bar(), braking ? mu() : 0));
                s.bar("TREAD TEMP", temp, 500, temp > 400 ? 0xC03020 : temp > 300 ? 0xC09020 : 0x30A050, String.format(Locale.ROOT, "%.0f °C", temp));
                s.bar("STOP", stopDist, Math.max(1, targetDist() * 1.3), 0x30A050, String.format(Locale.ROOT, "%.0f m / target %.0f m, %.1f s", stopDist, targetDist(), stopTime));
                s.bar("DRIVE", motorW / 1000, MOTOR_W / 1000, 0x505860, String.format(Locale.ROOT, "%.0f kW", motorW / 1000));
                s.line(String.format(Locale.ROOT, "§7Inertia: §f%.1f t §7per wheel (%.1f t axle)  §7kinetic energy §f%.2f MJ", massKg() / 1000, massKg() * 2 / 1000, 0.5 * massKg() * v * v / 1e6));
                s.line("§7Guard: §f" + (guard() ? "CLOSED" : "§cOPEN") + "  §7blower: §f" + (blower ? "ON" : "off") + "  §7supply: §f" + mains.what);
                s.button("spin", "SPIN UP", Scr.BLUE).button("apply", "APPLY BRAKE", Scr.RED).button("release", "RELEASE", Scr.GREY).button("coast", "DRIVE OFF", Scr.GREY);
                s.button("blower", blower ? "BLOWER OFF" : "BLOWER ON", blower ? Scr.GREEN : Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        storeSlot(t);
        t.setDouble("v", v); t.setDouble("temp", temp); t.setDouble("wear", wearMm); t.setBoolean("blower", blower); t.setInteger("stops", stops); t.setString("verdict", verdict);
        for (int i = 0; i < 3; i++) { t.setDouble("sd" + i, sDist[i]); t.setDouble("sm" + i, sMu[i]); t.setDouble("sp" + i, sPeak[i]); t.setDouble("st" + i, sTarget[i]); }
    }
    @Override protected void restore(NBTTagCompound t) {
        restoreSlot(t);
        v = t.getDouble("v"); temp = t.hasKey("temp") ? t.getDouble("temp") : AMB; wearMm = t.getDouble("wear"); blower = t.getBoolean("blower"); stops = t.getInteger("stops"); verdict = t.getString("verdict");
        for (int i = 0; i < 3; i++) { sDist[i] = t.getDouble("sd" + i); sMu[i] = t.getDouble("sm" + i); sPeak[i] = t.getDouble("sp" + i); sTarget[i] = t.getDouble("st" + i); }
    }
}
