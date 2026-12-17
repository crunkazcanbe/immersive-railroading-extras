package com.dogpound.railmap.final9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Static Test Bay (batch 9 #10): the vehicle stands on a pit road with shop air, a 480 V shore supply and a test van.
 * Five automatic test sequences, each with its live trend and a recorded result on the job:
 * <ul>
 *   <li>BRAKE (single-car test device): charge the brake pipe to 5.0 bar from the shop air, full service (BP -1.5 bar),
 *   brake cylinder must reach 3.6-4.0 bar; LAP 60 s - BP leak rate must be <= 0.35 bar/min; RELEASE - BC below 0.4 bar
 *   within 25 s. Under-torqued joints leak, cracked fittings leak a lot and starve the cylinder.</li>
 *   <li>INSULATION (megger, shore supply OFF): 500 / 1000 / 2500 V by the vehicle's highest circuit (traction 2500 V,
 *   coaches 1000 V, wagons / steam 500 V), the reading at 60 s must be >= 1 MΩ (2 MΩ traction). A bad crimp touching
 *   the cubicle reads well under 1 MΩ. Megger at 2500 V without the ELECTRONICS ISOLATED key turned destroys the control
 *   cards (a real classic).</li>
 *   <li>DOORS (coaches): open / close times, obstruction detection with the test block.</li>
 *   <li>LIGHTING (shore supply ON): saloon lux at the floor >= 150 (coaches), headlamps (locos), tail lamp (wagons).</li>
 *   <li>HVAC (shore ON): supply air ΔT after 120 s >= 8 K.</li>
 * </ul>
 * Found defects are RECTIFIED here with spares (seal, copper winding, control circuit, glowstone, fan) and the test
 * re-run; SIGN OFF when every test this vehicle has is PASS - it goes out to the Test Track with its job. 12 V control +
 * 480 V 3φ (the shore supply and the compressor). The manual brake handle works the air when no test is running.
 */
public class TileStaticTest extends Shape8Tile {
    public static final String[] TESTS = {"BRAKE", "INSUL", "DOORS", "LIGHTS", "HVAC"};
    static final String[] MEGV = {"500", "1000", "2500"}, BCMD = {"RELEASE", "LAP", "SERVICE", "EMERG"};
    static final double[] DUR = {180, 60, 30, 30, 120};

    ItemStack veh = ItemStack.EMPTY;
    int jobNo;
    int cur = -1;                         // the test running
    double t, mr, bp, bc, bpAtLap, bcMax, relT = -1, meg, lux, sat = 24, doorO, doorC;
    boolean shore, air, obstOk;
    final Trend tBp = new Trend(240), tBc = new Trend(240), tMeg = new Trend(240), tSat = new Trend(240);

    public TileStaticTest() {
        super(new Supply(Elec.Level.AC480, Elec.Level.AC208), new String[]{"Incoming road (from the Final Assembly Hall)", "Rectification spares", "Out road (to the Test Track)"},
                new int[]{4, 18, 4}, new boolean[]{true, true});
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? F9.isStock(s) : k == 1 && !F9.isStock(s); }

    NBTTagCompound job() { return jobNo == 0 || world == null ? null : F9Data.get(world).job(jobNo); }
    String kind() { NBTTagCompound j = job(); return j == null ? "F" : j.getString("kind"); }
    boolean has(String code) { NBTTagCompound j = job(); return j != null && F9Data.has(j, code); }
    boolean keyOn() { return ctl.get("k_bay") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1 || esdScan(); }
    boolean ok() { return live() && keyOn() && !estop(); }
    static double dt() { return F9Config.speedup; }

    /** does this vehicle have test i */
    boolean applies(int i) {
        String k = kind();
        return switch (i) { case 2 -> k.equals("PAX"); case 4 -> k.equals("PAX") || k.equals("DIESEL") || k.equals("ELECTRIC"); default -> true; };
    }

    int needV() { String k = kind(); return k.equals("DIESEL") || k.equals("ELECTRIC") ? 2 : k.equals("PAX") ? 1 : 0; }
    String result(int i) { NBTTagCompound j = job(); return j == null ? "" : j.getCompoundTag("st").getString(TESTS[i]); }
    boolean pass(int i) { return result(i).startsWith("PASS"); }
    void record(int i, boolean ok, String text) {
        NBTTagCompound j = job(); if (j == null) return;
        NBTTagCompound s = j.getCompoundTag("st"); s.setString(TESTS[i], (ok ? "PASS|" : "FAIL|") + text); j.setTag("st", s);
        F9Data.get(world).markDirty();
        event("J" + jobNo + " " + TESTS[i] + " " + (ok ? "PASS" : "FAIL") + " - " + text);
        PackSounds.play(world, pos, ok ? "ui.beep_ok" : "ui.beep_error", 1f, 1f);
        if (!ok) trip("fail" + i, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "STATIC TEST " + tag() + ": J" + jobNo + " " + TESTS[i] + " FAILED - " + text);
    }

    @Override public String wiredName() { return "Static test bay " + tag(); }
    @Override protected double watts() { return 3_000 + (air ? 22_000 : 0) + (shore ? 35_000 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return (veh.isEmpty() ? "road empty" : F9Data.brief(job())) + (cur >= 0 ? " · testing " + TESTS[cur] : "") + (shore ? " · SHORE ON" : "") + (air ? " · AIR" : "");
    }
    @Override public int wiredLamp() { if (!live()) return 3; for (int i = 0; i < 5; i++) if (result(i).startsWith("FAIL")) return 2; return 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("job", F9Data.brief(job())); for (int i = 0; i < 5; i++) m.put(TESTS[i], applies(i) ? result(i) : "n/a"); m.put("bpBar", bp); m.put("bcBar", bc); }

    // ---- once a second: the air, the shore supply and the test sequences -----------------------------------------------
    @Override
    protected void second() {
        double d = dt();
        boolean ok = ok();
        if (!ok) { if (cur >= 0) abort(estop() ? "E-STOP" : "no control power / key"); shore = false; }
        if (!live()) air = false;
        mr = air ? Math.min(8.5, mr + 0.4 * d) : Math.max(0, mr - 0.05 * d);
        double leak = veh.isEmpty() ? 0 : 0.08 + (has("LEAK") ? 0.5 : 0) + (has("CRACK") ? 1.2 : 0);    // bar/min of the brake pipe
        double bcCap = 3.8 - (has("CRACK") ? 0.5 : 0) - (has("LEAK") ? 0.1 : 0);
        int handle = Math.floorMod(ctl.get("s_bcmd"), 4);
        if (cur == 0) handle = t < 60 ? 0 : t < 90 ? 2 : t < 150 ? 1 : 0;
        if (veh.isEmpty()) { bp = 0; bc = 0; }
        else {
            switch (handle) {
                case 0 -> bp = mr > 5 ? Math.min(5.0, bp + 0.1 * d) : Math.max(0, bp - leak / 60 * d);
                case 1 -> bp = Math.max(0, bp - leak / 60 * d);
                case 2 -> bp = Math.max(3.5, bp - 0.3 * d);
                default -> bp = Math.max(0, bp - 2.0 * d);
            }
            double target = Math.min(bcCap, Math.max(0, (5.0 - bp) * 2.53));
            bc += (target - bc) * Math.min(1, d / 6);
        }
        if (cur >= 0) runTest(d);
        tBp.add((float) bp); tBc.add((float) bc); tMeg.add((float) Math.log10(Math.max(0.01, meg)) * 25); tSat.add((float) sat);
        alarm("air", !veh.isEmpty() && air && mr < 5 && age > 400, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "STATIC TEST " + tag() + ": shop air low " + F9.f1(mr) + " bar");
        lamps();
        if (ctl.get("s_eject") == 1) eject();
    }

    void runTest(double d) {
        t += d;
        NBTTagCompound j = job();
        if (j == null) { cur = -1; return; }
        switch (cur) {
            case 0 -> {
                if (!air) { abort("shop air off"); return; }
                if (t >= 90 && bpAtLap < 0) bpAtLap = bp;
                if (t >= 150 && leakRate < 0) leakRate = Math.max(0, (bpAtLap - bp) * 60 / Math.max(1, t - 90));
                if (t >= 60 && t < 150) bcMax = Math.max(bcMax, bc);
                if (t > 150 && relT < 0 && bc < 0.4) relT = t - 150;
                if (t >= DUR[0]) {
                    boolean okBc = bcMax >= 3.6 && bcMax <= 4.0, okLeak = leakRate <= 0.35, okRel = relT >= 0 && relT <= 25;
                    if (!okBc || !okLeak) { F9Data.find(j, "LEAK"); F9Data.find(j, "CRACK"); }
                    record(0, okBc && okLeak && okRel, String.format(Locale.ROOT, "BC %.2f bar, leak %.2f bar/min, release %s", bcMax, leakRate, relT < 0 ? "> 30 s" : F9.f0(relT) + " s"));
                    cur = -1;
                }
            }
            case 1 -> {
                double r = has("CRIMP") ? 0.4 + world.rand.nextDouble() * 0.3 : 300 + world.rand.nextDouble() * 900;
                meg = r * (1 - Math.exp(-t / 12));                                    // the cable capacitance charges
                if (t >= DUR[1]) {
                    double min = needV() == 2 ? 2 : 1;
                    if (meg < min) F9Data.find(j, "CRIMP");
                    record(1, meg >= min, String.format(Locale.ROOT, "%s MΩ at %s V (min %.0f)", meg >= 100 ? F9.f0(meg) : F9.f2(meg), MEGV[Math.floorMod(ctl.get("s_megv"), 3)], min));
                    cur = -1;
                }
            }
            case 2 -> {
                if (!shore) { abort("shore supply off"); return; }
                if (t >= DUR[2]) {
                    boolean card = has("CARD");
                    doorO = card ? 0 : 2.8 + world.rand.nextGaussian() * 0.15;
                    doorC = card ? 0 : has("DOOR_ADJ") ? 5.6 : 3.0 + world.rand.nextGaussian() * 0.2;
                    obstOk = !card && !has("DOOR_ADJ");
                    if (!obstOk) { F9Data.find(j, "DOOR_ADJ"); F9Data.find(j, "CARD"); }
                    record(2, obstOk && doorC <= 4, card ? "doors dead - no door control" : String.format(Locale.ROOT, "open %.1f s, close %.1f s, obstruction %s", doorO, doorC, obstOk ? "detected" : "NOT detected"));
                    cur = -1;
                }
            }
            case 3 -> {
                if (!shore) { abort("shore supply off"); return; }
                boolean dark = has("CARD") || has("CRIMP") && kind().equals("PAX");
                lux = dark ? 0 : has("LAMP") ? 70 : 220 + world.rand.nextGaussian() * 15;
                if (t >= DUR[3]) {
                    boolean okL = lux >= 150 || !kind().equals("PAX") && !dark && !has("LAMP");
                    if (!okL) { F9Data.find(j, "LAMP"); F9Data.find(j, "CARD"); F9Data.find(j, "CRIMP"); }
                    String what = kind().equals("PAX") ? F9.f0(lux) + " lux at the floor (min 150)" : F9Data.loco(kind()) ? (okL ? "headlamps + marker lamps lit" : "a headlamp circuit dead") : (okL ? "tail lamp lit" : "tail lamp dead");
                    record(3, okL, what);
                    cur = -1;
                }
            }
            case 4 -> {
                if (!shore) { abort("shore supply off"); return; }
                double dT = has("HVAC") ? 3 : has("CARD") ? 0 : 12;
                sat = 24 - dT * (1 - Math.exp(-t / 35));
                if (t >= DUR[4]) {
                    boolean okH = 24 - sat >= 8;
                    if (!okH) { F9Data.find(j, "HVAC"); F9Data.find(j, "CARD"); }
                    record(4, okH, String.format(Locale.ROOT, "supply air %.1f °C, ΔT %.1f K (min 8)", sat, 24 - sat));
                    cur = -1;
                }
            }
            default -> cur = -1;
        }
    }

    double leakRate = -1;

    void abort(String why) { if (cur >= 0) { event("TEST " + TESTS[cur] + " ABORTED - " + why); cur = -1; } }

    String start(int i, EntityPlayer p) {
        NBTTagCompound j = job();
        if (j == null) return "§eNo vehicle on the test road - LOAD";
        if (cur >= 0) return "§e" + TESTS[cur] + " running";
        if (!applies(i)) return "§7" + TESTS[i] + " - not fitted on a " + kind().toLowerCase(Locale.ROOT) + " vehicle";
        switch (i) {
            case 0 -> { if (!air) return "§cOpen the shop AIR"; bpAtLap = -1; leakRate = -1; bcMax = 0; relT = -1; }
            case 1 -> {
                if (shore) return "§c§lSHORE SUPPLY LIVE - switch it off before you megger";
                int v = Math.floorMod(ctl.get("s_megv"), 3);
                if (v < needV()) return "§cTest voltage " + MEGV[v] + " V too low for this vehicle - " + MEGV[needV()] + " V";
                if (v == 2 && ctl.get("k_isol") != 1 && !kind().equals("STEAM") && !kind().equals("FREIGHT")) {
                    F9Data.defect(j, "CARD", "Control electronics destroyed by a 2500 V megger (not isolated)", "WIRING", true);
                    F9Data.get(world).markDirty();
                    trip("card", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "STATIC TEST " + tag() + ": J" + jobNo + " CONTROL CARDS DAMAGED - 2500 V megger with the electronics not isolated");
                    PackSounds.play(world, pos, "grid.arc_crack", 0.8f, 1.4f);
                }
                meg = 0;
            }
            case 2, 3, 4 -> { if (!shore) return "§cSwitch the SHORE SUPPLY on"; sat = 24; lux = 0; }
            default -> { }
        }
        cur = i; t = 0;
        note(TESTS[i] + " test started (" + who(p) + ")");
        return "§a" + TESTS[i] + " test running - " + F9.f0(DUR[i] / dt()) + " s";
    }

    static final Predicate<ItemStack> SEAL = F9.part(ItemPart.Part.SEAL), WINDING = F9.part(ItemPart.Part.WINDING), CIRCUIT = F9.part(ItemPart.Part.CIRCUIT), FAN = F9.part(ItemPart.Part.FAN);

    String rectify(EntityPlayer p) {
        NBTTagCompound j = job();
        if (j == null) return "§eNo vehicle";
        List<String> found = new ArrayList<>();
        for (NBTTagCompound d : F9Data.defects(j)) if (d.getBoolean("found")) found.add(d.getString("code"));
        if (found.isEmpty()) return "§7No found defects";
        int n = 0;
        for (String c : new ArrayList<>(found)) {
            Predicate<ItemStack> part = switch (c) { case "LEAK", "CRACK" -> SEAL; case "CRIMP" -> WINDING; case "CARD" -> CIRCUIT; case "HVAC" -> FAN; case "LAMP" -> F9.GLOW; default -> null; };
            if (c.equals("HARD_LAND") || c.equals("PIN_BUSH")) continue;                // the body has to come off: the hall
            if (part != null && take(1, part, 1).isEmpty()) { tell("§eNo spare for " + c + " in the rectification spares"); continue; }
            n += F9Data.rectify(j, c);
            NBTTagCompound st = j.getCompoundTag("st");
            for (String tst : tests(c)) st.removeTag(tst);
        }
        F9Data.get(world).markDirty();
        if (n > 0) { event("J" + jobNo + " RECTIFIED " + n + " defect(s) - re-run the tests (" + who(p) + ")"); PackSounds.play(world, pos, "machine.air_tool", 1f, 1f); }
        return n > 0 ? "§a" + n + " defect(s) rectified - re-run their tests" : "§eNothing rectified (spares short, or running-gear defects: back to the hall)";
    }

    static String[] tests(String code) {
        return switch (code) { case "LEAK", "CRACK" -> new String[]{"BRAKE"}; case "CRIMP" -> new String[]{"INSUL", "LIGHTS"}; case "CARD" -> new String[]{"DOORS", "LIGHTS", "HVAC", "INSUL"}; case "DOOR_ADJ" -> new String[]{"DOORS"}; case "LAMP" -> new String[]{"LIGHTS"}; case "HVAC" -> new String[]{"HVAC"}; default -> new String[0]; };
    }

    String load(EntityPlayer p) {
        if (!veh.isEmpty()) return "§eA vehicle is already on the test road (J" + jobNo + ")";
        for (int i = 0; i < stores[0].getSizeInventory(); i++) {
            ItemStack s = stores[0].getStackInSlot(i);
            if (!F9.isStock(s)) continue;
            NBTTagCompound j = F9.jobFor(world, s, "STATIC");
            if (j == null) continue;
            veh = s.splitStack(1); stores[0].markDirty();
            jobNo = j.getInteger("no"); cur = -1; bp = 0; bc = 0;
            event("J" + jobNo + " ON THE TEST ROAD: " + j.getString("name") + " (" + who(p) + ")");
            return "§aJ" + jobNo + " " + j.getString("name") + " on the test road";
        }
        return "§eNo vehicle with a Final Assembly job awaiting static test in the incoming road";
    }

    String signOff(EntityPlayer p) {
        NBTTagCompound j = job();
        if (j == null) return "§eNo vehicle";
        if (cur >= 0) return "§eTest running";
        for (int i = 0; i < 5; i++) if (applies(i) && !pass(i)) return "§c" + TESTS[i] + " not passed";
        ItemStack out = veh.copy();
        F9Data.tagJob(out, jobNo);
        if (!give(out)) return "§cThe out road is full";
        j.setString("stage", "DYNAMIC"); F9Data.get(world).markDirty();
        event("J" + jobNo + " STATIC TESTS SIGNED OFF - to the test track (" + who(p) + ")");
        PackSounds.play(world, pos, "ui.stamp", 1f, 1f);
        veh = ItemStack.EMPTY; jobNo = 0; shore = false; bp = 0; bc = 0;
        return "§aSigned off - in the out road for the Test Track";
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (ctl.get(id) == 1) { abort("E-STOP"); shore = false; event("E-STOP - shore supply off (" + who(p) + ")"); } return ctl.get(id) == 1 ? "§c§lTEST BAY E-STOP - shore supply off" : "§aE-stop released"; }
        if (id.equals("k_isol")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); return ctl.get(id) == 1 ? "§aElectronics ISOLATED for the megger" : "§eElectronics connected"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "zin": return openStore(p, 0);
            case "zsp": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: break;
        }
        if (!keyOn()) return "§eTurn the BAY key ON";
        if (estop()) return "§cE-stop in";
        switch (id) {
            case "load": return load(p);
            case "signoff": return signOff(p);
            case "rectify": return rectify(p);
            case "eject": return eject() > 0 ? "§aEjected" : "§7Nothing to eject";
            case "abort": abort("by " + who(p)); return "§7Test aborted";
            case "shoreon": if (cur == 1) return "§cMegger connected!"; if (!shore) { shore = true; event("SHORE SUPPLY ON (" + who(p) + ")"); PackSounds.play(world, pos, "grid.contactor_close", 1f, 1f); } return "§aShore supply 480 V ON";
            case "shoreoff": if (shore) { shore = false; abort("shore supply off"); event("SHORE SUPPLY OFF (" + who(p) + ")"); PackSounds.play(world, pos, "grid.contactor_open", 1f, 1f); } return "§7Shore supply off";
            case "airon": air = true; PackSounds.play(world, pos, "cab.compressor", 0.7f, 1f); return "§aShop air on";
            case "airoff": air = false; return "§7Shop air off";
            default: break;
        }
        for (int i = 0; i < 5; i++) if (id.equals("t" + TESTS[i].toLowerCase(Locale.ROOT))) return start(i, p);
        return null;
    }

    void lamps() {
        boolean on = live();
        put("veh", on && !veh.isEmpty()); put("shore", on && shore); put("air", on && air); put("run", on && cur >= 0); put("esd", estop()); put("isol", ctl.get("k_isol") == 1);
        int found = 0; NBTTagCompound j = job();
        if (j != null) for (NBTTagCompound d : F9Data.defects(j)) if (d.getBoolean("found")) found++;
        put("def", on && found > 0);
        for (int i = 0; i < 5; i++) { String k = TESTS[i].toLowerCase(Locale.ROOT); put("p_" + k, on && applies(i) && pass(i)); put("f_" + k, on && result(i).startsWith("FAIL")); put("r_" + k, on && cur == i); }
        put("g_mr", on ? (int) Math.round(mr * 10) : 0); put("g_bp", on ? (int) Math.round(bp * 10) : 0); put("g_bc", on ? (int) Math.round(bc * 10) : 0);
        put("g_meg", on ? (int) Math.round(Math.max(0, Math.log10(Math.max(0.01, meg)) + 2) * 20) : 0); put("g_lux", on ? (int) Math.round(lux) : 0); put("g_sat", on ? (int) Math.round(sat) : 0);
        text("d_job", j == null ? "----" : String.format(Locale.ROOT, "J%03d", jobNo));
        text("d_bp", F9.f2(bp)); text("d_bc", F9.f2(bc)); text("d_mr", F9.f1(mr));
        text("d_meg", meg >= 100 ? F9.f0(meg) : F9.f2(meg)); text("d_lux", F9.f0(lux)); text("d_sat", F9.f1(sat));
        text("d_megv", MEGV[Math.floorMod(ctl.get("s_megv"), 3)]);
        text("d_t", cur >= 0 ? F9.f0(t) : "--");
        text("line", j == null ? "TEST ROAD EMPTY" : cur >= 0 ? TESTS[cur] + " TEST " + F9.f0(100 * t / DUR[cur]) + "%" : F9.cut(j.getString("name").toUpperCase(Locale.ROOT), 24));
    }

    // ---- the screen ------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        NBTTagCompound j = job();
        Pg s = new Pg("Static Test Bay " + tag(), j == null ? "ROAD EMPTY" : F9Data.brief(j), page, "TEST VAN", "BRAKE", "ELECTRICAL", "DEFECTS", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("BP bar", 0xFFE040, 0, 10, 5.0, tBp.get()).pen("BC bar", 0xFF6040, 0, 10, 3.8, tBc.get()).span("last 4 min (x" + F9.f0(dt()) + ")");
                s.line(String.format(Locale.ROOT, "§7MR §f%.1f§7 · BP §f%.2f§7 · BC §f%.2f bar§7 · handle §f%s%s", mr, bp, bc, BCMD[Math.floorMod(ctl.get("s_bcmd"), 4)], cur == 0 ? " §e(test device has the handle: " + (t < 60 ? "CHARGE" : t < 90 ? "FULL SERVICE" : t < 150 ? "LAP - leak check" : "RELEASE") + ")" : ""));
                s.line("§7Pass: BC 3.6 - 4.0 bar · BP leak ≤ 0.35 bar/min · release ≤ 25 s.  Result: " + res(0));
                s.button("airon", "AIR ON", Pg.GREEN).button("airoff", "AIR OFF", Pg.GREY).button("tbrake", "BRAKE TEST", Pg.BLUE).button("abort", "ABORT", Pg.RED);
            }
            case 2 -> {
                s.pen("MEGGER log", 0x50C0FF, 0, 100, 25, tMeg.get()).pen("SUPPLY AIR C", 0x80FF80, 0, 30, 16, tSat.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Megger §f%s V§7 (this vehicle needs %s V) · electronics %s · shore supply %s", MEGV[Math.floorMod(ctl.get("s_megv"), 3)], MEGV[needV()], ctl.get("k_isol") == 1 ? "§aISOLATED§7" : "§cCONNECTED§7", shore ? "§cLIVE§7" : "off"));
                for (int i = 1; i < 5; i++) s.line("§f" + TESTS[i] + " §7" + (applies(i) ? res(i) : "§8not fitted"));
                s.button("shoreon", "SHORE ON", Pg.AMBER).button("shoreoff", "SHORE OFF", Pg.GREY).button("tinsul", "MEGGER", Pg.BLUE).button("tdoors", "DOORS", Pg.BLUE).button("tlights", "LIGHTS", Pg.BLUE).button("thvac", "HVAC", Pg.BLUE).button("abort", "ABORT", Pg.RED);
            }
            case 3 -> { TileFinalAssembly.defects(s, j); s.button("rectify", "RECTIFY", Pg.AMBER).button("zsp", "SPARES", Pg.GREY); }
            case 4 -> logLines(s);
            default -> {
                s.box(2, 4, 16, 10, count(0, F9::isStock) > 0 ? Pg.BLUE : Pg.GREY, "INCOMING", "zin");
                s.box(24, 4, 48, 14, j == null ? 0x303840 : cur >= 0 ? Pg.AMBER : Pg.GREEN, j == null ? "ROAD EMPTY" : F9.cut(j.getString("name").toUpperCase(Locale.ROOT), 20), "");
                s.box(80, 4, 16, 10, outFree() < 4 ? Pg.GREEN : Pg.GREY, "OUT ROAD", "zout");
                s.box(24, 24, 14, 8, air ? Pg.CYAN : Pg.GREY, "AIR " + F9.f1(mr), "");
                s.box(42, 24, 14, 8, shore ? Pg.AMBER : Pg.GREY, shore ? "SHORE LIVE" : "SHORE OFF", "");
                s.box(60, 24, 14, 8, Pg.GREY, "SPARES", "zsp");
                s.pipe(31, 24, 40, 18, 0x50C0FF, air);
                s.pipe(49, 24, 48, 18, 0xFFE040, shore);
                s.pipe(18, 9, 24, 11, 0x50C0FF, j != null);
                s.pipe(72, 11, 80, 9, 0x50C0FF, false);
                for (int i = 0; i < 5; i++) s.bar(TESTS[i], !applies(i) ? 0 : pass(i) ? 1 : cur == i ? Math.min(1, t / DUR[i]) : 0, 1, !applies(i) ? Pg.GREY : pass(i) ? Pg.GREEN : result(i).startsWith("FAIL") ? Pg.RED : Pg.AMBER, applies(i) ? (cur == i ? "RUNNING" : result(i).isEmpty() ? "-" : result(i).replace("|", " ")) : "n/a");
                s.button("load", "LOAD", Pg.BLUE).button("signoff", "SIGN OFF", Pg.GREEN).button("rectify", "RECTIFY", Pg.AMBER).button("eject", "EJECT", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    String res(int i) { String r = result(i); return r.isEmpty() ? (cur == i ? "§erunning" : "§8not run") : (r.startsWith("PASS") ? "§aPASS §7" : "§cFAIL §7") + r.substring(5); }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("z") || a.startsWith("t") && !a.equals("test") || a.equals("load") || a.equals("signoff") || a.equals("rectify") || a.equals("eject") || a.equals("abort") || a.startsWith("shore") || a.startsWith("air")) {
            if (!live()) return "§cThe screen is dark";
            String r = push(a, p); controlsChanged(); return r;
        }
        return super.screenAction(p, page, a);
    }

    void trip(String k, AlarmManager.Cat c, AlarmManager.Sev sv, String text) {
        AlarmManager.get(world).raise(world, akey(k) + ":" + world.getTotalWorldTime(), c, sv, text, pos, false);
        event("TRIP " + text);
    }

    @Override public void dropAll() { super.dropAll(); if (!veh.isEmpty()) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, veh); veh = ItemStack.EMPTY; }

    @Override protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setTag("veh", veh.writeToNBT(new NBTTagCompound())); t.setInteger("job", jobNo);
        t.setDouble("mr", mr); t.setDouble("bp", bp); t.setDouble("bc", bc); t.setBoolean("air", air);
    }

    @Override protected void restore(NBTTagCompound t) {
        restoreInv(t);
        veh = t.hasKey("veh") ? new ItemStack(t.getCompoundTag("veh")) : ItemStack.EMPTY; jobNo = t.getInteger("job");
        mr = t.getDouble("mr"); bp = t.getDouble("bp"); bc = t.getDouble("bc"); air = t.getBoolean("air");
        shore = false; cur = -1;                                                       // a reload drops the shore contactor (fail safe)
    }

    /** the air brake model meets the UIC numbers; a leak and a crack fail the brake test; a crimp fails the megger */
    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double bcFull = Math.min(3.8, (5.0 - 3.5) * 2.53);
        if (Math.abs(bcFull - 3.8) > 0.01) bad.add("full service BC " + bcFull + " (UIC 3.8 bar)");
        if (Math.min(3.8, (5.0 - 4.5) * 2.53) > 1.4) bad.add("a 0.5 bar reduction gives too much BC");
        double rel = -6 * Math.log(0.4 / 3.8);
        if (rel > 25) bad.add("release time " + rel + " s");
        if (0.08 > 0.35 || 0.08 + 0.5 <= 0.35) bad.add("leak rates do not separate good from leaking");
        double crimp = 0.7 * (1 - Math.exp(-60 / 12.0)), good = 300 * (1 - Math.exp(-60 / 12.0));
        if (crimp >= 1 || good < 2) bad.add("megger readings " + crimp + " / " + good);
        double hv = 24 - (24 - 12 * (1 - Math.exp(-120 / 35.0))), hvBad = 3 * (1 - Math.exp(-120 / 35.0));
        if (hv < 8 || hvBad >= 8) bad.add("HVAC ΔT " + hv + " / " + hvBad);
        return bad;
    }
}
