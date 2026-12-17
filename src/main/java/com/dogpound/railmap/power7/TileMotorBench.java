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
 * Traction Motor Test Bench (batch 7 #73): an AC traction motor (depot spare: new, remanufactured or a used core) on a
 * test bed, coupled to a load machine, with the test-room console. Five real acceptance tests, each measured off the
 * one motor on the bed (its serial + true condition decide what it reads):
 * <ol>
 *   <li>IR + PI - 1 kV insulation resistance and polarisation index: pass over 5 MΩ and PI 2.0+</li>
 *   <li>RES - winding resistance of the three phases: imbalance 2 % at most</li>
 *   <li>SURGE - turn-to-turn surge comparison (HV key): waveform match 95 %+; a shorted turn flashes over</li>
 *   <li>RUN - no-load run up to the set speed: current, bearing vibration 2.8 mm/s at most (ISO 10816 class II);
 *   7.1 mm/s trips</li>
 *   <li>LOAD - back-to-back heat run at rated torque: efficiency 92 %+, winding temperature rise 125 K at most
 *   (class H) - time-compressed by P7Config.benchSpeedup</li>
 * </ol>
 * The guard must be CLOSED to run; the E-stop drops it all. Power is real: 15 kW at no load, the losses (~60 kW) of the
 * back-to-back pair on the heat run, from a 480 V supply. CERTIFY (all five passed) / REJECT (to a core).
 */
public class TileMotorBench extends TestBench {
    static final String[] TEST = {"IR + PI", "RES", "SURGE", "RUN", "LOAD"};
    static final String[] TID = {"t_ir", "t_res", "t_surge", "t_run", "t_load"};
    static final int[] SECS = {10, 4, 6, 20, 60};
    static final int RATED_RPM = 3600, RATED_NM = 1900;
    final int[] result = {-1, -1, -1, -1, -1};      // -1 not run, 0 fail, 1 pass
    final String[] value = {"", "", "", "", ""};
    int running = -1, runT;
    boolean auto;
    double rpm, amps, nm, wTemp = 25, vib;

    public TileMotorBench() { super(new Supply(Elec.Level.AC480)); }

    @Override protected ItemSpare.Spare accepts() { return ItemSpare.Spare.TRACTION_MOTOR; }
    @Override protected void clearResults() { for (int i = 0; i < 5; i++) { result[i] = -1; value[i] = ""; } running = -1; auto = false; wTemp = 25; }

    @Override public String wiredName() { return "Traction motor bench " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : !loaded() ? "bed empty" : String.format(Locale.ROOT, "s/n %s · %s · %d/5 passed", serial(), running >= 0 ? "TESTING " + TEST[running] : "idle", passed()); }
    @Override public int wiredLamp() { return !live() ? 3 : failed() ? 2 : 1; }

    boolean guard() { return ctl.get("s_guard") == 1; }
    boolean hvKey() { return ctl.get("k_hv") == 1; }
    double speedSet() { return new double[]{0.25, 0.5, 0.75, 1.0}[Math.floorMod(ctl.get("s_spd") + 3, 4)]; }
    int passed() { int n = 0; for (int r : result) if (r == 1) n++; return n; }
    boolean failed() { for (int r : result) if (r == 0) return true; return false; }

    // ---- what this one motor really measures -------------------------------------------------------------------------
    double bad() { return 1 - condition() / 100; }
    double irMohm() { Random r = rng(1); double v = Math.pow(10, 0.5 + 3 * (1 - bad())) * (0.6 + r.nextDouble() * 0.8); return r.nextDouble() < bad() * bad() ? v / 60 : v; }
    double pi() { Random r = rng(2); return 1.2 + 2.6 * (1 - bad()) + (r.nextDouble() - 0.5) * 0.4; }
    double[] ohms() { Random r = rng(3); double base = 0.0182, sp = 0.002 + bad() * 0.05 * r.nextDouble(); return new double[]{base, base * (1 + sp * (r.nextDouble() - 0.3)), base * (1 - sp * r.nextDouble())}; }
    double imbalance() { double[] o = ohms(); double lo = Math.min(o[0], Math.min(o[1], o[2])), hi = Math.max(o[0], Math.max(o[1], o[2])); return (hi - lo) / ((o[0] + o[1] + o[2]) / 3) * 100; }
    boolean turnFault() { return rng(4).nextDouble() < bad() * bad() * 0.8; }
    double surgeMatch() { return turnFault() ? 78 + rng(5).nextDouble() * 10 : 100 - bad() * 6 * rng(5).nextDouble(); }
    double vibration() { Random r = rng(6); return 0.6 + bad() * 4.5 * r.nextDouble() + (r.nextDouble() < bad() * 0.6 ? 3.0 : 0); }
    double efficiency() { return 95.6 - bad() * 5 - rng(7).nextDouble() * 0.8; }
    double tempRise() { return 68 + bad() * 85 + rng(8).nextDouble() * 10; }

    String start(int t, EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (!loaded()) return "§eNo motor on the bed - hold a Traction Motor spare and press LOAD";
        if (running >= 0) return "§eTest " + TEST[running] + " running - STOP it first";
        if (ctl.get("m_estop") == 1) return "§cE-stop is in";
        if (t == 2 && !hvKey()) return "§eSurge test needs the HV TEST key ON";
        if (t >= 3 && !guard()) return "§cTest-cell guard OPEN - close it before the motor turns";
        running = t; runT = 0;
        note("TEST " + TEST[t] + " started by " + who(p));
        if (t >= 3) PackSounds.play(world, pos, "grid.motor_start", 0.9f, 1f);
        return "§bTest " + TEST[t] + " running (" + (t == 4 ? Math.round(SECS[t]) + " s, compressed heat run" : SECS[t] + " s") + ")";
    }

    void stopRun(String why) {
        if (running < 0) return;
        if (why != null) { result[running] = 0; value[running] = why; event("TEST " + TEST[running] + " ABORTED: " + why); }
        running = -1; auto = false;
    }

    void finishTest() {
        int t = running;
        switch (t) {
            case 0 -> { double ir = irMohm(), pi = pi(); result[0] = ir >= 5 && pi >= 2 ? 1 : 0; value[0] = String.format(Locale.ROOT, "%.0f MΩ PI %.2f", ir, pi); }
            case 1 -> { double[] o = ohms(); double im = imbalance(); result[1] = im <= 2 ? 1 : 0; value[1] = String.format(Locale.ROOT, "%.2f/%.2f/%.2f mΩ %.1f%%", o[0] * 1000, o[1] * 1000, o[2] * 1000, im); }
            case 2 -> {
                double m = surgeMatch(); result[2] = m >= 95 ? 1 : 0; value[2] = String.format(Locale.ROOT, "match %.1f %%", m);
                if (turnFault()) {
                    PackSounds.play(world, pos, "grid.arc_crack", 1.2f, 1.3f);
                    if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.CRIT_MAGIC, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 15, 0.3, 0.2, 0.3, 0.3);
                    trip("flash", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "TRACTION MOTOR s/n " + serial() + " FLASHED OVER on the surge test (shorted turn) at " + at());
                }
            }
            case 3 -> { double v = vibration(); result[3] = v <= 2.8 ? 1 : 0; value[3] = String.format(Locale.ROOT, "%.0f rpm %.1f A vib %.2f mm/s", rpm, amps, v); }
            default -> { double e = efficiency(), dt = tempRise(); result[4] = e >= 92 && dt <= 125 ? 1 : 0; value[4] = String.format(Locale.ROOT, "eff %.1f %% rise %.0f K", e, dt); }
        }
        event(String.format(Locale.ROOT, "TEST %s %s: %s", TEST[t], result[t] == 1 ? "PASS" : "FAIL", value[t]));
        if (t >= 3) PackSounds.play(world, pos, "grid.motor_stop", 0.8f, 1f);
        running = -1;
        if (auto && t < 4 && !(t == 1 && !hvKey())) { String r = start(t + 1, null); if (!r.startsWith("§b")) { auto = false; note("AUTO SEQUENCE stopped: " + r.replaceAll("§.", "")); } }
        else auto = false;
    }

    @Override
    protected void serverTick() {
        if (age % 5 != 1) return;
        boolean on = live();
        if (running >= 0 && (!on || ctl.get("m_estop") == 1)) stopRun(!on ? "supply / 12 V lost" : "EMERGENCY STOP");
        if (running >= 3 && !guard()) stopRun("GUARD OPENED - motor tripped");
        double tgtRpm = running == 3 ? RATED_RPM * speedSet() : running == 4 ? RATED_RPM : 0;
        double sp = P7Config.benchSpeedup;
        rpm += (tgtRpm - rpm) * (tgtRpm > rpm ? 0.08 : 0.15);
        if (rpm < 5) rpm = 0;
        nm = running == 4 ? RATED_NM * Math.min(1, runT / 40.0) : 0;
        vib = loaded() && rpm > 100 ? vibration() * rpm / RATED_RPM : 0;
        amps = running == 3 ? 28 + 6 * rpm / RATED_RPM : running == 4 ? 28 + 260 * nm / RATED_NM : running == 0 || running == 2 ? 0.002 : 0;
        double riseTarget = running == 4 ? tempRise() : running == 3 ? 12 : 0;
        wTemp += ((25 + riseTarget) - wTemp) * (running == 4 ? 0.006 * sp : 0.01);
        if (running >= 0) {
            runT++;
            if (running == 3 && vib > 7.1) { stopRun(String.format(Locale.ROOT, "VIBRATION TRIP %.1f mm/s", vib)); trip("vib", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "MOTOR BENCH " + at() + " vibration trip " + String.format(Locale.ROOT, "%.1f mm/s", vib)); }
        }
        if (running >= 0 && runT * 5 >= SECS[running] * 20) finishTest();
        if (age % 20 == 1) {
            double w = !on ? 0 : running == 4 ? 60000 : running == 3 ? 15000 * speedSet() : running >= 0 ? 800 : 200;
            mainsTick(w); postLoad(w);
            if (vib > 2.8 && running == 3) PackSounds.play(world, pos, "machine.lathe", 0.3f, 0.6f + (float) (rpm / RATED_RPM));
        }
        put("pwr", powered()); put("sup", on); put("loaded", on && loaded()); put("guard", on && guard()); put("hv", on && hvKey() && running == 2);
        put("run", on && running >= 0); put("auto", on && auto);
        for (int i = 0; i < 5; i++) { put("p" + i, on && result[i] == 1); put("f" + i, on && result[i] == 0); put("r" + i, on && running == i); }
        put("rpmg", (int) Math.round(rpm)); put("ag", (int) Math.round(amps)); put("vibg", (int) Math.round(vib * 10)); put("tg", (int) Math.round(wTemp));
        text("rpm", on ? String.format(Locale.ROOT, "%.0f", rpm) : "");
        text("amps", on ? String.format(Locale.ROOT, "%.1f", amps) : "");
        text("nm", on ? String.format(Locale.ROOT, "%.0f", nm) : "");
        text("temp", on ? String.format(Locale.ROOT, "%.0f", wTemp) : "");
        text("vib", on ? String.format(Locale.ROOT, "%.2f", vib) : "");
        text("line", !on ? "" : !loaded() ? "BED EMPTY" : running >= 0 ? "TEST " + TEST[running] + " " + (SECS[running] - runT / 4) + "S" : passed() == 5 ? "ALL PASS - CERTIFY" : failed() ? "FAILED - REJECT" : "SN " + serial());
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        for (int i = 0; i < 5; i++) if (id.equals(TID[i])) return start(i, p);
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "load": return loadPart(p);
            case "unload": if (running >= 0) return "§cStop the test first"; return unloadPart(p);
            case "auto": { String r = start(0, p); if (r.startsWith("§b")) { auto = true; note("AUTO SEQUENCE by " + who(p)); } return r; }
            case "stop": if (running < 0) return "§7Nothing running"; stopRun("stopped by " + who(p)); return "§7Stopped";
            case "cert":
                if (!loaded()) return "§eNothing on the bed";
                if (passed() < 5) return "§cAll five tests must PASS (" + passed() + "/5)";
                certify(String.format(Locale.ROOT, "TM PASS %s | %s | %s | %s | %s", value[0], value[1], value[2], value[3], value[4]), p);
                PackSounds.play(world, pos, "alarm.recorder", 0.7f, 1f);
                return "§aCertificate stamped on s/n " + serial() + " - UNLOAD it to the stores";
            case "reject": {
                if (!loaded()) return "§eNothing on the bed";
                if (!failed()) return "§eNo test has failed - nothing to reject it for";
                String why = ""; for (int i = 0; i < 5; i++) if (result[i] == 0) why += (why.isEmpty() ? "" : ", ") + TEST[i];
                reject(why + " failed", measured(), p);
                return "§6Rejected - it is a core now (Remanufacturing Bench)";
            }
            default: return null;
        }
    }

    /** the condition the bench works out from what it measured */
    double measured() {
        double c = 100;
        if (result[0] == 0) c = Math.min(c, 25); if (result[2] == 0) c = Math.min(c, 30); if (result[3] == 0) c = Math.min(c, 45); if (result[4] == 0) c = Math.min(c, 40); if (result[1] == 0) c = Math.min(c, 50);
        return Math.min(c, condition() + 5);
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Traction Motor Test Bench " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : running >= 0 ? "§bTESTING" : "§aREADY", page, "TESTS", "LIVE", "LOG");
        switch (page) {
            case 1 -> {
                s.bar("SPEED", rpm, RATED_RPM * 1.1, 0x3080D0, String.format(Locale.ROOT, "%.0f rpm", rpm));
                s.bar("TORQUE", nm, RATED_NM * 1.2, 0xC09020, String.format(Locale.ROOT, "%.0f N·m", nm));
                s.bar("CURRENT", amps, 350, 0xC09020, String.format(Locale.ROOT, "%.1f A", amps));
                s.bar("VIBRATION", vib, 8, vib > 2.8 ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.2f mm/s (limit 2.8, trip 7.1)", vib));
                s.bar("WINDING", wTemp, 200, wTemp - 25 > 125 ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.0f °C (rise %.0f K, class H 125 K)", wTemp, wTemp - 25));
                s.line("§7Supply: §f" + mains.what + "  §7guard: §f" + (guard() ? "CLOSED" : "§cOPEN") + "  §7HV key: §f" + (hvKey() ? "ON" : "off"));
                s.button("stop", "STOP", Scr.RED);
            }
            case 2 -> logPage(s);
            default -> {
                s.line(loaded() ? "§7On the bed: §f" + part().getDisplayName() + " §7s/n §f" + serial() : "§eBed empty - hold a Traction Motor spare and press LOAD");
                if (loaded() && part().getTagCompound().hasKey("p7cert")) s.line("§aCertified: " + part().getTagCompound().getString("p7certAt"));
                String[] lim = {"≥ 5 MΩ, PI ≥ 2.0", "imbalance ≤ 2 %", "match ≥ 95 %", "vib ≤ 2.8 mm/s", "eff ≥ 92 %, rise ≤ 125 K"};
                for (int i = 0; i < 5; i++)
                    s.line(String.format(Locale.ROOT, "%s%-8s §7%-26s %s", result[i] == 1 ? "§a✔ " : result[i] == 0 ? "§c✘ " : running == i ? "§b► " : "§8○ ", TEST[i], lim[i],
                            result[i] < 0 ? (running == i ? "§brunning" : "§8-") : (result[i] == 1 ? "§a" : "§c") + value[i]));
                for (int i = 0; i < 5; i++) s.button(TID[i], TEST[i], running == i ? Scr.BLUE : result[i] == 1 ? Scr.GREEN : result[i] == 0 ? Scr.RED : Scr.GREY);
                s.button("auto", "AUTO ALL", Scr.BLUE).button("cert", "CERTIFY", Scr.GREEN).button("reject", "REJECT", Scr.AMBER).button("load", "LOAD", Scr.GREY).button("unload", "UNLOAD", Scr.GREY);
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
        for (int i = 0; i < 5; i++) { t.setInteger("res" + i, result[i]); t.setString("val" + i, value[i]); }
        t.setDouble("wTemp", wTemp);
    }
    @Override protected void restore(NBTTagCompound t) {
        restoreSlot(t);
        for (int i = 0; i < 5; i++) { result[i] = t.hasKey("res" + i) ? t.getInteger("res" + i) : -1; value[i] = t.getString("val" + i); }
        wTemp = t.hasKey("wTemp") ? t.getDouble("wTemp") : 25;
    }
}
