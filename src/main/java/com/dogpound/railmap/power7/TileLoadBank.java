package com.dogpound.railmap.power7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.Locale;

/**
 * Load Bank Test Cabinet (batch 7 #32): a portable 390 kW resistive load bank on 208 / 240 / 480 V 3-phase. Six load
 * step switches (5, 10, 25, 50, 100, 200 kW) put a REAL load on the network it touches - the grid solve sees it, so an
 * islanded generator droops in frequency and the voltage sags, and its breaker can trip on overload. A resistive load
 * draws P = P_rated x V² (a sagging network takes less).
 * <p>
 * Interlocks like the real thing: the elements may only be loaded once the cooling blower runs and its air-flow switch
 * proves air (3 s); losing air dumps the load; element over-temperature (450 °C), sustained underfrequency
 * (P7Config.loadUfPct for 3 s) or undervoltage (85 % for 3 s) dump the load and trip. AUTO runs the genset commissioning
 * test: 25 / 50 / 75 / 100 % of the selected rating, each step held P7Config.loadStepS seconds, recording the transient
 * dip and the settled voltage and frequency of each step (ISO 8528-5 class G2 style limits) and a PASS / FAIL report.
 */
public class TileLoadBank extends P7Tile {
    static final int[] STEP_KW = {5, 10, 25, 50, 100, 200};
    static final String[] STEP_ID = {"s_k5", "s_k10", "s_k25", "s_k50", "s_k100", "s_k200"};
    static final int[] RATED = {50, 100, 200, 400};
    static final double FAN_W = 7500, T_TRIP = 450, AMB = 25;

    boolean fanOn, loadOn;
    int airT, ufT, uvT;
    double temp = AMB, kwNow, vNow, hzNow;
    String tripWhy = "";
    // auto test: stage 0 idle, 1-4 the steps, 5 done
    int stage, stageT;
    final double[] dipV = new double[4], dipHz = new double[4], endV = new double[4], endHz = new double[4], stepKw = new double[4];
    String verdict = "";
    double kwh;

    public TileLoadBank() { super(new Supply(Elec.Level.AC208, Elec.Level.AC240, Elec.Level.AC480)); }

    @Override public String wiredName() { return "Load bank " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : String.format(Locale.ROOT, "%s · %.0f kW · %.0f V %.2f Hz · elements %.0f °C%s", loadOn ? "LOADED" : fanOn ? "FAN ONLY" : "IDLE", kwNow, vNow, hzNow, temp, tripWhy.isEmpty() ? "" : " · TRIPPED " + tripWhy); }
    @Override public int wiredLamp() { return !live() ? 3 : !tripWhy.isEmpty() ? 2 : 1; }

    boolean keyOn() { return ctl.get("k_on") == 1; }
    boolean auto() { return ctl.get("s_mode") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    int rated() { return RATED[Math.floorMod(ctl.get("s_rated"), RATED.length)]; }
    boolean air() { return fanOn && airT >= 3; }

    /** kW the switches ask for (manual) or the auto step */
    double selKw() {
        if (auto()) return stage >= 1 && stage <= 4 ? rated() * stage / 4.0 : 0;
        double k = 0;
        for (int i = 0; i < STEP_KW.length; i++) if (ctl.get(STEP_ID[i]) == 1) k += STEP_KW[i];
        return k;
    }

    void dump(String why, boolean isTrip) {
        boolean was = loadOn;
        loadOn = false;
        if (stage >= 1 && stage <= 4) { verdict = "ABORTED: " + why; stage = 0; event("AUTO TEST ABORTED - " + why); }
        if (isTrip) {
            tripWhy = why;
            trip("trip", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "LOAD BANK " + at() + " TRIPPED: " + why);
            PackSounds.play(world, pos, "grid.relay_clunk", 1f, 0.9f);
        } else if (was) note("LOAD DUMPED - " + why);
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 7) return;
        boolean ok = live() && keyOn() && !estop();
        if (!ok) { if (loadOn) dump(!powered() ? "control power lost" : estop() ? "EMERGENCY STOP" : !keyOn() ? "key OFF" : "supply lost", estop()); fanOn = fanOn && ok; }
        airT = fanOn && ok ? Math.min(10, airT + 1) : 0;
        if (loadOn && !air()) dump("AIR FLOW LOST", true);

        double vpu = vPu(), hz = hzPu();
        double want = loadOn ? selKw() * 1000 * vpu * vpu : 0;
        double share = mainsTick((fanOn ? FAN_W : 0) + want);
        if (loadOn && share < 0.5) dump("supply too weak (" + Math.round(share * 100) + " %)", true);
        kwNow = loadOn ? want * share / 1000 : 0;
        postLoad((fanOn ? FAN_W : 0) + kwNow * 1000);
        kwh += kwNow / 3600;
        Elec.Level lv = mains.level;
        vNow = lv == null || !mains.ok ? 0 : lv.volts * vpu;
        hzNow = lv == null || !mains.ok ? 0 : lv.hz * hz;

        // the elements: heated by the load, carried off by the blower
        double cool = air() ? 0.25 : 0.02;
        temp += kwNow * 0.9 / 5.2 - cool * (temp - AMB);
        if (temp > T_TRIP && loadOn) dump(String.format(Locale.ROOT, "ELEMENT OVER-TEMPERATURE %.0f °C", temp), true);
        if (loadOn) {
            ufT = hz < P7Config.loadUfPct / 100.0 ? ufT + 1 : 0;
            uvT = vpu < 0.85 ? uvT + 1 : 0;
            if (ufT >= 3) dump(String.format(Locale.ROOT, "UNDERFREQUENCY %.2f Hz", hzNow), true);
            else if (uvT >= 3) dump(String.format(Locale.ROOT, "UNDERVOLTAGE %.0f V", vNow), true);
        } else { ufT = 0; uvT = 0; }

        autoTick(vpu, hz);
        standing("hot", temp > 350, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LOAD BANK " + at() + " ELEMENTS HOT " + Math.round(temp) + " °C");

        boolean on = powered();
        put("pwr", on); put("sup", on && mains.ok); put("fan", on && fanOn); put("air", on && air()); put("load", on && loadOn);
        put("hot", on && temp > 350); put("trip", on && !tripWhy.isEmpty()); put("uf", on && ufT > 0); put("uv", on && uvT > 0);
        put("auto", on && auto() && stage >= 1 && stage <= 4); put("pass", on && verdict.startsWith("PASS")); put("fail", on && (verdict.startsWith("FAIL") || verdict.startsWith("ABORT")));
        for (int i = 0; i < STEP_KW.length; i++) put("l" + STEP_KW[i], on && loadOn && (auto() ? false : ctl.get(STEP_ID[i]) == 1));
        put("kwg", (int) Math.round(kwNow)); put("vg", (int) Math.round(vpu * 100)); put("hzg", (int) Math.round(hz * 100)); put("tg", (int) Math.round(temp));
        text("kw", String.format(Locale.ROOT, "%.1f", kwNow));
        text("volts", String.format(Locale.ROOT, "%.0f", vNow));
        text("hz", String.format(Locale.ROOT, "%.2f", hzNow));
        text("amps", lv == null ? "0" : String.format(Locale.ROOT, "%.0f", lv.amps(kwNow * 1000)));
        text("temp", String.format(Locale.ROOT, "%.0f", temp));
        text("line", !tripWhy.isEmpty() ? "TRIP " + tripWhy : stage >= 1 && stage <= 4 ? String.format(Locale.ROOT, "AUTO STEP %d %d%% %ds", stage, stage * 25, P7Config.loadStepS - stageT)
                : verdict.isEmpty() ? String.format(Locale.ROOT, "SEL %.0f KW", selKw()) : verdict);
    }

    void autoTick(double vpu, double hz) {
        if (stage < 1 || stage > 4) return;
        int i = stage - 1;
        stageT++;
        if (stageT <= 5) { dipV[i] = Math.min(dipV[i], vpu); dipHz[i] = Math.min(dipHz[i], hz); }
        stepKw[i] = Math.max(stepKw[i], kwNow);
        if (stageT < P7Config.loadStepS) return;
        endV[i] = vpu; endHz[i] = hz;
        event(String.format(Locale.ROOT, "STEP %d %%: %.0f kW  dip %.1f %% V / %.1f %% Hz, settled %.1f %% V / %.2f %% Hz", stage * 25, stepKw[i], (1 - dipV[i]) * 100, (1 - dipHz[i]) * 100, endV[i] * 100, endHz[i] * 100));
        if (stage == 4) { finish(); return; }
        stage++; stageT = 0;
        dipV[stage - 1] = vpu; dipHz[stage - 1] = hz;
    }

    /** ISO 8528-5 G2-style limits: transient dip <= 20 % V / 10 % Hz, settled within 5 % V / 2.5 % Hz */
    static String judge(double[] dV, double[] dHz, double[] eV, double[] eHz) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (1 - dV[i] > 0.20) b.append(" V-dip@").append((i + 1) * 25);
            if (1 - dHz[i] > 0.10) b.append(" Hz-dip@").append((i + 1) * 25);
            if (Math.abs(eV[i] - 1) > 0.05) b.append(" V@").append((i + 1) * 25);
            if (Math.abs(eHz[i] - 1) > 0.025) b.append(" Hz@").append((i + 1) * 25);
        }
        return b.length() == 0 ? "PASS" : "FAIL" + b;
    }

    void finish() {
        verdict = judge(dipV, dipHz, endV, endHz) + String.format(Locale.ROOT, " %dKW", rated());
        stage = 5;
        loadOn = false;
        event("AUTO LOAD TEST " + verdict);
        if (verdict.startsWith("FAIL"))
            AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":fail", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LOAD BANK TEST FAILED at " + at() + ": " + verdict, pos, false);
        PackSounds.play(world, pos, "alarm.recorder", 0.8f, 1f);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "fanon": {
                String l = lockedOut(p); if (l != null) return l;
                if (!keyOn()) return "§eTurn the control key ON";
                if (estop()) return "§cEmergency stop is in - pull it out";
                if (!fanOn) { fanOn = true; note("BLOWER START by " + who(p)); PackSounds.play(world, pos, "grid.motor_start", 0.8f, 1.2f); }
                return "§aBlower running - air proven in 3 s";
            }
            case "fanoff":
                if (loadOn) return "§cDump the load first - the elements would cook";
                if (temp > 120) return String.format(Locale.ROOT, "§eCool-down run: elements still %.0f °C (blower stops below 120 °C)", temp);
                fanOn = false; note("BLOWER STOP by " + who(p)); return "§7Blower stopped";
            case "apply": {
                String l = lockedOut(p); if (l != null) return l;
                if (!tripWhy.isEmpty()) return "§cTripped: " + tripWhy + " - RESET first";
                if (!air()) return "§cNo air flow proven - start the blower and wait";
                if (auto()) return "§eAUTO mode: press START TEST";
                if (selKw() <= 0) return "§eNo load steps switched in";
                loadOn = true; event(String.format(Locale.ROOT, "LOAD APPLIED %.0f kW by %s", selKw(), who(p)));
                PackSounds.play(world, pos, "grid.relay_clunk", 0.9f, 1f);
                return "§aLoad applied";
            }
            case "dump": dump("by hand (" + who(p) + ")", false); return "§7Load dumped";
            case "start": {
                String l = lockedOut(p); if (l != null) return l;
                if (!auto()) return "§eTurn MODE to AUTO first";
                if (!tripWhy.isEmpty()) return "§cTripped: RESET first";
                if (!air()) return "§cNo air flow proven - start the blower";
                stage = 1; stageT = 0; verdict = "";
                double v = vPu(), h = hzPu();
                for (int i = 0; i < 4; i++) { dipV[i] = 1; dipHz[i] = 1; endV[i] = 0; endHz[i] = 0; stepKw[i] = 0; }
                dipV[0] = v; dipHz[0] = h;
                loadOn = true;
                event("AUTO LOAD TEST STARTED " + rated() + " kW by " + who(p));
                return "§aAuto test: 25 / 50 / 75 / 100 %, " + P7Config.loadStepS + " s each";
            }
            case "reset":
                if (temp > T_TRIP - 50) return "§cElements still too hot to reset";
                if (tripWhy.isEmpty()) return "§7Nothing to reset";
                note("TRIP RESET by " + who(p) + " (" + tripWhy + ")"); tripWhy = ""; return "§aReset";
            case "m_estop":
                if (ctl.get("m_estop") == 0 && loadOn) { ctl.set("m_estop", 1); dump("EMERGENCY STOP", true); fanOn = false; return "§cEMERGENCY STOP"; }
                return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Load Bank Test Cabinet " + at(), !powered() ? "§cNO 12 V" : !mains.ok ? "§cNO SUPPLY" : loadOn ? "§6LOADED" : "§aREADY", page, "LIVE", "AUTO TEST", "LOG");
        switch (page) {
            case 1 -> {
                s.line("§7Rating: §f" + rated() + " kW  §7step hold: §f" + P7Config.loadStepS + " s  §7limits: dip ≤ 20 % V / 10 % Hz, settled ±5 % V / ±2.5 % Hz");
                for (int i = 0; i < 4; i++) {
                    boolean done = stage > i + 1 || stage == 5;
                    s.line(String.format(Locale.ROOT, "§f%3d %%  §7%6.1f kW  dip §f%5.1f %% V %5.1f %% Hz  §7settled §f%5.1f %% V %6.2f %% Hz %s", (i + 1) * 25, stepKw[i],
                            (1 - dipV[i]) * 100, (1 - dipHz[i]) * 100, endV[i] * 100, endHz[i] * 100, done ? "" : stage == i + 1 ? "§e(running)" : "§8(-)"));
                }
                s.line(verdict.isEmpty() ? "§8No result yet" : (verdict.startsWith("PASS") ? "§a" : "§c") + "RESULT: " + verdict);
                for (int i = 0; i < RATED.length; i++) s.button("rated" + i, RATED[i] + " KW", RATED[i] == rated() ? Scr.GREEN : Scr.GREY);
                s.button("start", "START TEST", Scr.BLUE).button("dump", "ABORT", Scr.RED);
            }
            case 2 -> logPage(s);
            default -> {
                s.bar("LOAD", kwNow, 400, loadOn ? 0xC08010 : 0x505860, String.format(Locale.ROOT, "%.1f kW of %.0f selected", kwNow, selKw()));
                s.bar("VOLTAGE", vPu(), 1.2, vPu() < 0.85 ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.0f V (%.1f %%)", vNow, vPu() * 100));
                s.bar("FREQUENCY", hzPu(), 1.1, hzPu() < P7Config.loadUfPct / 100.0 ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.2f Hz", hzNow));
                s.bar("ELEMENTS", temp, T_TRIP, temp > 350 ? 0xC03020 : 0xC09020, String.format(Locale.ROOT, "%.0f °C (trip %.0f)", temp, T_TRIP));
                s.line("§7Supply: §f" + mains.what + "  §7(built for " + mains.built() + ")");
                s.line("§7Blower: §f" + (fanOn ? air() ? "RUNNING, air proven" : "starting" : "stopped") + "  §7energy dissipated: §f" + String.format(Locale.ROOT, "%.1f kWh", kwh));
                s.line("§7Network: §f" + (mains.net == null ? "-" : (mains.net.utility ? "utility (stiff, 60 Hz held)" : "ISLAND - generators set the frequency")));
                if (!tripWhy.isEmpty()) s.line("§cTRIPPED: " + tripWhy);
                s.button("fanon", "BLOWER START", Scr.GREEN).button("fanoff", "BLOWER STOP", Scr.GREY).button("apply", "APPLY LOAD", Scr.AMBER).button("dump", "DUMP LOAD", Scr.RED);
                s.button("reset", "RESET TRIP", Scr.BLUE);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("rated")) { if (stage >= 1 && stage <= 4) return "§eTest running"; ctl.set("s_rated", a.charAt(5) - '0'); controlsChanged(); return "§eRating " + rated() + " kW"; }
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        t.setBoolean("fan", fanOn); t.setBoolean("load", loadOn); t.setDouble("temp", temp); t.setString("trip", tripWhy); t.setString("verdict", verdict); t.setDouble("kwh", kwh);
        t.setInteger("stage", stage); t.setInteger("stageT", stageT);
        for (int i = 0; i < 4; i++) { t.setDouble("dv" + i, dipV[i]); t.setDouble("dh" + i, dipHz[i]); t.setDouble("ev" + i, endV[i]); t.setDouble("eh" + i, endHz[i]); t.setDouble("sk" + i, stepKw[i]); }
    }
    @Override protected void restore(NBTTagCompound t) {
        fanOn = t.getBoolean("fan"); loadOn = t.getBoolean("load"); temp = t.hasKey("temp") ? t.getDouble("temp") : AMB; tripWhy = t.getString("trip"); verdict = t.getString("verdict"); kwh = t.getDouble("kwh");
        stage = t.getInteger("stage"); stageT = t.getInteger("stageT");
        for (int i = 0; i < 4; i++) { dipV[i] = t.getDouble("dv" + i); dipHz[i] = t.getDouble("dh" + i); endV[i] = t.getDouble("ev" + i); endHz[i] = t.getDouble("eh" + i); stepKw[i] = t.getDouble("sk" + i); }
    }
}
