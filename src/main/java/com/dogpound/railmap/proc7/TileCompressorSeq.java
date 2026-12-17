package com.dogpound.railmap.proc7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.TileMaintenanceDepot;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.stn.StnUtil;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Compressor Sequencing Cabinet (batch 7 H #108): the master controller of a compressor house - four packaged screw
 * compressors (C1 / C2 15 kW 2.5 m³/min, C3 / C4 22 kW 3.6 m³/min), a 3 m³ receiver and the works air header.
 * <ul>
 *   <li>each compressor: HAND-OFF-AUTO, star-delta start (5 s), LOAD / UNLOAD / run-on timer (60 s unloaded then
 *   stops), max 6 starts an hour, discharge temperature (HIGH TEMP trip at 110 °C - RESET once cool), running hours
 *   and SERVICE DUE at 2000 h (SERVICE with the ENGINEER key);</li>
 *   <li>sequencing: the lead machine loads under the setpoint, each lag one 0.2 bar lower, all unload over SP + 0.5 bar;
 *   LEAD selector C1..C4 or AUTO (fewest hours leads, rotated every 24 h);</li>
 *   <li>the header feeds real users: Maintenance Depot air receivers within 48 blocks (their own compressors then stay
 *   off) and running welding cells / assembly lines (pneumatic tools, 0.6 m³/min each - held under 4 bar,
 *   Proc7Config.airStarvesPlants), plus the leaks (LEAK TEST measures them, FIX LEAKS with the ENGINEER key);</li>
 *   <li>receiver: dp = (Q in - Q out) x 1.013 / V each second; safety valve lifts at 11 bar.</li>
 * </ul>
 * Alarms: LOW PRESSURE, SAFETY VALVE LIFTED, C# HIGH TEMP TRIP, C# SERVICE DUE, NO COMPRESSOR AVAILABLE. 12 V + 480 V 3φ.
 */
public class TileCompressorSeq extends DcsTile {
    static final int N = 4, RANGE = 48;
    static final double[] KW = {15, 15, 22, 22}, FAD = {2.5, 2.5, 3.6, 3.6};
    static final double[] SP = {6.0, 6.5, 7.0, 7.5, 8.0, 8.5, 9.0};
    static final String[] HOA = {"OFF", "HAND", "AUTO"}, LEAD = {"C1", "C2", "C3", "C4", "AUTO"};
    static final double V = 3.0, USE_PER_PLANT = 0.6, USE_PER_DEPOT_TENTH = 0.15;

    /** per compressor: 0 stopped 1 starting 2 loaded 3 unloaded, timer, temp, hours, trip, starts this hour */
    final int[] st = new int[N], tmr = new int[N], starts = new int[N];
    final double[] temp = {20, 20, 20, 20}, hours = new double[N], svcAt = new double[N];
    final boolean[] trip = new boolean[N];
    double p = 7.0, qIn, qOut, leak = 0.4, kw, kwh, m3;
    long hourAt, rotAt;
    int leadNow, leakTest;
    double leakFrom;
    final Trend tP = new Trend(240), tIn = new Trend(240), tOut = new Trend(240);
    List<String> users = new ArrayList<>();

    public TileCompressorSeq() { super(new Supply(Elec.Level.AC480)); }

    double sp() { return SP[Math.floorMod(ctl.get("s_sp"), SP.length)]; }
    int hoa(int i) { return Math.floorMod(ctl.get("s_c" + i), HOA.length); }
    boolean engineer() { return ctl.get("k_eng") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    boolean serviceDue(int i) { return hours[i] - svcAt[i] >= 2000; }
    boolean available(int i) { return !trip[i] && hoa(i) == 2 && starts[i] < 6; }

    @Override public String wiredName() { return "Compressor sequencer " + tag(); }
    @Override protected double watts() { return 200 + kw * 1000; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        int run = 0; for (int i = 0; i < N; i++) if (st[i] == 2) run++;
        return String.format(Locale.ROOT, "header %.2f bar (SP %.1f) · %d loaded · in %.1f out %.1f m³/min · %.0f kW", p, sp(), run, qIn, qOut, kw);
    }
    @Override public int wiredLamp() { return !live() ? 3 : p < sp() - 1 || anyTrip() ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("bar", p); m.put("spBar", sp()); m.put("inM3min", qIn); m.put("outM3min", qOut); m.put("kW", kw); m.put("supply", mains.what); }
    boolean anyTrip() { for (boolean b : trip) if (b) return true; return false; }

    /** the order compressors load in (lead first) */
    int[] order() {
        int lead = Math.floorMod(ctl.get("s_lead"), LEAD.length);
        int first = lead < 4 ? lead : leadNow;
        int[] o = new int[N];
        for (int k = 0; k < N; k++) o[k] = (first + k) % N;
        return o;
    }

    /** the pneumatic plants on the header */
    static boolean pneumatic(TileMachine m) { return m.type() == MachineType.WELDING_CELL || m.type() == MachineType.ASSEMBLY_LINE; }

    @Override
    protected void second() {
        long now = world.getTotalWorldTime();
        boolean on = live() && !estop();
        if (now - hourAt >= 1000) { hourAt = now; Arrays.fill(starts, 0); }                               // a game hour
        if (now - rotAt >= 24000 || rotAt == 0) {                                                           // AUTO lead: fewest hours
            rotAt = now;
            int best = 0; for (int i = 1; i < N; i++) if (hours[i] < hours[best]) best = i;
            if (best != leadNow) { leadNow = best; note("lead rotated to C" + (best + 1)); }
        }
        // demand
        users = new ArrayList<>();
        double demand = leak;
        for (TileMaintenanceDepot d : StnUtil.near(world, TileMaintenanceDepot.class, pos, RANGE)) {
            int air = d.controls().vals.getOrDefault("air", 80);
            if (p * 10 > air + 2 && air < 100) {                                                            // the header tops its receiver up
                int add = (int) Math.min(4, Math.min(100 - air, p * 10 - air));
                d.controls().set("air", air + add); d.controlsChanged();
                demand += add * USE_PER_DEPOT_TENTH;
                users.add(String.format(Locale.ROOT, "Depot %d,%d  receiver %.1f bar  +%.1f m³/min", d.getPos().getX(), d.getPos().getZ(), (air + add) / 10.0, add * USE_PER_DEPOT_TENTH));
            } else users.add(String.format(Locale.ROOT, "Depot %d,%d  receiver %.1f bar", d.getPos().getX(), d.getPos().getZ(), air / 10.0));
        }
        for (TileMachine m : plants(world, pos, RANGE)) {
            if (!pneumatic(m)) continue;
            boolean using = m.planRunning();
            if (using) demand += USE_PER_PLANT;
            if (Proc7Config.airStarvesPlants && p < 4.0 && using) { m.procHold = "HOLD: AIR LOW - header " + f2(p) + " bar"; m.procHoldUntil = now + 40; }
            users.add(name(m) + (using ? String.format(Locale.ROOT, "  tools %.1f m³/min", USE_PER_PLANT) : "  idle") + (p < 4 && using ? "  §cSTARVED" : ""));
        }
        if (leakTest > 0) { demand = leak; leakTest--; if (leakTest == 0) { double drop = leakFrom - p; event(String.format(Locale.ROOT, "LEAK TEST: %.2f bar lost in 30 s -> leaks %.2f m³/min (%.0f %% of capacity)", drop, drop * V / 1.013 * 2, drop * V / 1.013 * 2 / 12.2 * 100)); } }
        // sequencing
        int[] o = order();
        double kwNow = 0, in = 0;
        for (int k = 0; k < N; k++) {
            int i = o[k];
            boolean want;
            if (!on || trip[i] || hoa(i) == 0 || (leakTest > 0)) want = false;
            else if (hoa(i) == 1) want = p < 10.0;                                                            // HAND: loads to the high limit
            else want = st[i] == 2 ? p < sp() + 0.5 : p < sp() - 0.2 * k;
            switch (st[i]) {
                case 0 -> { if (want && (hoa(i) == 1 || starts[i] < 6)) { st[i] = 1; tmr[i] = 5; starts[i]++; note("C" + (i + 1) + " start (star-delta)"); PackSounds.play(world, pos, "machine.clunk", 0.5f, 0.7f); } }
                case 1 -> { kwNow += KW[i] * 0.6; if (--tmr[i] <= 0) st[i] = 2; if (!on || trip[i] || hoa(i) == 0) st[i] = 0; }
                case 2 -> { if (!want) { st[i] = 3; tmr[i] = 60; } }
                case 3 -> { if (want) st[i] = 2; else if (--tmr[i] <= 0 || !on || hoa(i) == 0 || trip[i]) st[i] = 0; }
                default -> st[i] = 0;
            }
            if (!on || trip[i]) st[i] = 0;
            if (st[i] == 2) { kwNow += KW[i]; in += FAD[i] * (temp[i] > 100 ? 0.85 : 1); }
            if (st[i] == 3) kwNow += KW[i] * 0.3;
            if (st[i] >= 1) hours[i] += 0.02;                                                                 // 1 s = 72 s of the game clock
            double tgt = st[i] == 2 ? 82 + p * 2 + (serviceDue(i) ? 14 : 0) : st[i] == 3 ? 60 : 20;
            temp[i] += (tgt - temp[i]) * 0.05;
            if (temp[i] > 110 && !trip[i]) { trip[i] = true; st[i] = 0; event("C" + (i + 1) + " HIGH DISCHARGE TEMP TRIP " + f0(temp[i]) + " C"); }
        }
        double share = mainsTickShare();
        in *= share;
        qIn = in; qOut = demand; kw = kwNow; kwh += kwNow / 3600 * 72; m3 += in;
        p += (in - demand) / 60 * 1.013 / V * 10;                                                            // the ×10: a game second is a tenth of the real fill time
        if (p > 11) { p = 10.5; alarm("psv", true, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SAFETY VALVE LIFTED at compressor house " + tag() + " - a compressor in HAND?"); }
        else alarm("psv", false, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "");
        p = Math.max(0, p);
        tP.add((float) p); tIn.add((float) qIn); tOut.add((float) qOut);
        boolean live = live();
        alarm("low", live && p < sp() - 1.0, AlarmManager.Cat.MACHINE, p < 4 ? AlarmManager.Sev.MAJOR : AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "LOW AIR PRESSURE %.2f bar at compressor house %s (SP %.1f)", p, tag(), sp()));
        boolean any = false; for (int i = 0; i < N; i++) any |= available(i) || hoa(i) == 1 && !trip[i];
        alarm("none", live && !any, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "NO COMPRESSOR AVAILABLE at compressor house " + tag() + " - all OFF, tripped or out of starts");
        for (int i = 0; i < N; i++) {
            alarm("trip" + i, live && trip[i], AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "C" + (i + 1) + " HIGH TEMP TRIP at compressor house " + tag() + " - RESET once it cools");
            alarm("svc" + i, live && serviceDue(i), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "C" + (i + 1) + " SERVICE DUE (" + f0(hours[i]) + " h) at compressor house " + tag());
            put("ld" + i, live && st[i] == 2); put("ul" + i, live && st[i] == 3); put("sd" + i, live && st[i] == 1); put("tr" + i, live && trip[i]); put("sv" + i, live && serviceDue(i));
            put("g_t" + i, (int) Math.min(100, temp[i] / 120 * 100));
            text("h" + i, f0(hours[i]) + "H");
        }
        put("g_p", (int) Math.min(100, p / 12 * 100)); put("g_in", (int) Math.min(100, qIn / 12.2 * 100)); put("g_kw", (int) Math.min(100, kw / 74 * 100));
        put("lowp", live && p < sp() - 1); put("leakl", live && leakTest > 0); put("est", estop());
        text("bar", f2(p));
        text("spd", "SP " + String.format(Locale.ROOT, "%.1f", sp()) + " LEAD C" + (order()[0] + 1));
        text("flow", String.format(Locale.ROOT, "IN %.1f OUT %.1f", qIn, qOut));
        text("kwd", String.format(Locale.ROOT, "%.0f KW %.1f KW/M3", kw, qIn > 0 ? kw / qIn : 0));
    }

    /** the mains: compressors load on what the supply delivers (the base tick already drew it) */
    double mainsTickShare() { return live() ? Math.max(0, Math.min(1, mains.share)) : 0; }

    @Override
    protected String mechanical(String id, EntityPlayer pl) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { Arrays.fill(st, 0); event("E-STOP - every compressor stopped (" + who(pl) + ")"); } return estop() ? "§cE-STOP - all compressors stopped" : "§aE-stop released"; }
        if (id.startsWith("s_c")) { int i = id.charAt(3) - '0'; ctl.set(id, Math.floorMod(ctl.get(id) + 1, HOA.length)); note("C" + (i + 1) + " " + HOA[hoa(i)]); return "§eC" + (i + 1) + " " + HOA[hoa(i)]; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer pl) {
        switch (id) {
            case "rst": {
                int n = 0;
                for (int i = 0; i < N; i++) if (trip[i]) { if (temp[i] > 90) return "§cC" + (i + 1) + " still " + f0(temp[i]) + " C - let it cool under 90"; trip[i] = false; n++; }
                if (n > 0) event(n + " trip(s) reset (" + who(pl) + ")");
                return n > 0 ? "§aTrips reset" : "§7Nothing tripped";
            }
            case "svc": {
                if (!engineer()) return "§cSERVICE needs the ENGINEER key";
                int i = Math.floorMod(ctl.get("s_svc"), N);
                if (st[i] != 0 || hoa(i) != 0) return "§cC" + (i + 1) + ": switch it OFF (HOA) and let it stop first";
                event(String.format(Locale.ROOT, "C%d serviced at %.0f h - oil, separator, filters (%s)", i + 1, hours[i], who(pl)));
                svcAt[i] = hours[i];
                return "§aC" + (i + 1) + " serviced - next one due at " + f0(hours[i] + 2000) + " h";
            }
            case "leak": { if (leakTest > 0) return "§7Leak test running"; leakTest = 30; leakFrom = p; event("LEAK TEST started: compressors held, users isolated, 30 s (" + who(pl) + ")"); return "§eLeak test - watch the header pressure fall"; }
            case "fix": { if (!engineer()) return "§cFIX LEAKS needs the ENGINEER key"; double was = leak; leak = Math.max(0.1, leak * 0.5); event(String.format(Locale.ROOT, "leaks repaired: %.2f -> %.2f m³/min (%s)", was, leak, who(pl))); return "§aLeaks tagged and fixed"; }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer pl, int page) {
        Pg s = new Pg("Compressor House " + tag(), String.format(Locale.ROOT, "§f%.2f bar §7SP %.1f", p, sp()), page, "OVERVIEW", "TREND", "COMPRESSORS", "USERS", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("bar", 0x60FF60, 0, 12, sp(), tP.get()).pen("IN m³/min", 0x60A0FF, 0, 15, Double.NaN, tIn.get()).pen("OUT m³/min", 0xFFB020, 0, 15, Double.NaN, tOut.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Specific power §f%.1f kW per m³/min §7· energy §f%.0f kWh §7· air made §f%.0f m³", qIn > 0 ? kw / qIn : 0, kwh, m3 / 60));
                s.button("s_sp", "SETPOINT", Pg.BLUE).button("s_lead", "LEAD", Pg.PURPLE).button("leak", "LEAK TEST", Pg.AMBER);
            }
            case 2 -> {
                for (int i = 0; i < N; i++)
                    s.line(String.format(Locale.ROOT, "§fC%d §7%2.0f kW %.1f m³/min  §f%-5s %-8s §7%3.0f C  %5.0f h  starts %d/6%s", i + 1, KW[i], FAD[i], HOA[hoa(i)], stName(i), temp[i], hours[i], starts[i], trip[i] ? "  §cTRIP" : serviceDue(i) ? "  §eSERVICE" : ""));
                for (int i = 0; i < N; i++) s.bar("C" + (i + 1) + " TEMP", temp[i], 120, temp[i] > 100 ? Pg.RED : Pg.GREEN, f0(temp[i]) + " C");
                s.button("s_c0", "C1 HOA", Pg.GREY).button("s_c1", "C2 HOA", Pg.GREY).button("s_c2", "C3 HOA", Pg.GREY).button("s_c3", "C4 HOA", Pg.GREY).button("rst", "RESET", Pg.BLUE).button("s_svc", "SVC PICK", Pg.PURPLE).button("svc", "SERVICE", Pg.GREEN);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Leaks §f%.2f m³/min §7(%.0f %% of the house)", leak, leak / 12.2 * 100));
                for (String u : users) s.line("§7" + u);
                if (users.isEmpty()) s.line("§8No depots or pneumatic plants within " + RANGE + " blocks - the header only feeds its own leaks");
                s.button("leak", "LEAK TEST", Pg.AMBER).button("fix", "FIX LEAKS", Pg.GREEN);
            }
            case 4 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                for (int i = 0; i < N; i++) {
                    double x = 4 + i * 16;
                    int col = trip[i] ? Pg.RED : st[i] == 2 ? Pg.GREEN : st[i] == 3 ? Pg.AMBER : st[i] == 1 ? Pg.CYAN : Pg.GREY;
                    s.box(x, 4, 13, 12, col, "C" + (i + 1) + " " + stName(i), "s_c" + i);
                    s.pipe(x + 6.5, 16, x + 6.5, 24, Pg.BLUE, st[i] == 2);
                }
                s.pipe(10, 24, 58, 24, Pg.BLUE, qIn > 0);
                s.box(68, 16, 12, 18, p < sp() - 1 ? Pg.AMBER : Pg.BLUE, "RX " + f2(p), "");
                s.pipe(58, 24, 68, 24, Pg.BLUE, qIn > 0);
                s.pipe(80, 25, 96, 25, Pg.BLUE, qOut > 0);
                s.box(84, 36, 14, 10, Pg.PURPLE, "USERS " + String.format(Locale.ROOT, "%.1f", qOut), "");
                s.pipe(90, 25, 90, 36, Pg.BLUE, qOut > 0);
                s.line(String.format(Locale.ROOT, "§7Click a compressor to step its HOA.  In §f%.1f §7out §f%.1f m³/min §7· %.0f kW · lead C%d (%s)", qIn, qOut, kw, order()[0] + 1, LEAD[Math.floorMod(ctl.get("s_lead"), LEAD.length)]));
                s.bar("HEADER", p, 12, p < sp() - 1 ? Pg.RED : Pg.GREEN, f2(p) + " bar");
                s.button("s_sp", "SETPOINT", Pg.BLUE).button("s_lead", "LEAD", Pg.PURPLE).button("rst", "RESET", Pg.BLUE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    String stName(int i) { return trip[i] ? "TRIP" : new String[]{"STOP", "START", "LOAD", "UNLOAD"}[st[i]]; }

    @Override
    protected void store(NBTTagCompound t) {
        t.setDouble("p", p); t.setDouble("leak", leak); t.setDouble("kwh", kwh); t.setDouble("m3", m3); t.setInteger("lead", leadNow); t.setLong("rotAt", rotAt);
        for (int i = 0; i < N; i++) { t.setDouble("h" + i, hours[i]); t.setDouble("sv" + i, svcAt[i]); t.setBoolean("tr" + i, trip[i]); t.setDouble("t" + i, temp[i]); }
    }
    @Override
    protected void restore(NBTTagCompound t) {
        p = t.hasKey("p") ? t.getDouble("p") : 7.0; leak = t.hasKey("leak") ? t.getDouble("leak") : 0.4; kwh = t.getDouble("kwh"); m3 = t.getDouble("m3"); leadNow = t.getInteger("lead"); rotAt = t.getLong("rotAt");
        for (int i = 0; i < N; i++) { hours[i] = t.getDouble("h" + i); svcAt[i] = t.getDouble("sv" + i); trip[i] = t.getBoolean("tr" + i); temp[i] = t.hasKey("t" + i) ? t.getDouble("t" + i) : 20; }
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double total = 0; for (double f : FAD) total += f;
        if (Math.abs(total - 12.2) > 0.01) bad.add("house capacity " + total);
        // receiver: all four loaded against 6 m³/min demand gains pressure; none loaded loses it
        double dp = (total - 6) / 60 * 1.013 / V * 10;
        if (dp <= 0) bad.add("receiver doesn't fill");
        if ((0 - 6) / 60.0 * 1.013 / V * 10 >= 0) bad.add("receiver doesn't drain");
        for (int i = 0; i < N; i++) if (KW[i] / FAD[i] < 5 || KW[i] / FAD[i] > 8) bad.add("C" + (i + 1) + " specific power " + KW[i] / FAD[i]);
        return bad;
    }
}
