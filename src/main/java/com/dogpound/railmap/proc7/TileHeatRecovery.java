package com.dogpound.railmap.proc7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.freight6.TileGrainDryer;
import com.dogpound.railmap.stn.StnUtil;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Waste Heat Recovery Control Panel (batch 7 H #109): a pumped hot-water / thermal-oil loop with exhaust-gas heat
 * exchangers on the hot plants' stacks and three routes out.
 * <ul>
 *   <li>SOURCES: every running coke oven, blast furnace, smelter, refinery and arc furnace within 32 blocks - what
 *   its stack gives = (flue temperature - 150 °C) x its size, through the exchanger's effectiveness (fouling grows,
 *   SOOT BLOW cleans it - pump off);</li>
 *   <li>ROUTE valves (0 .. 100 %): DRYERS - into the plenum of every FIRING Grain Dryer within 32 blocks (real coal
 *   saved: its burner burns less); PREHEAT - combustion air for the hot plants (their energy draw falls up to 30 %);
 *   SPACE HEAT / DUMP - the air-blast cooler that throws the rest away;</li>
 *   <li>the loop: temperature rises with heat not taken out; over 120 °C it boils - the DUMP opens by itself (AUTO
 *   DUMP key) or the relief lifts and the loop trips;</li>
 *   <li>savings: kWh recovered, coal saved in the dryers, FE saved on the plants.</li>
 * </ul>
 * Alarms: LOOP OVERTEMP, PUMP FAIL (no mains / pump off with heat on), HX FOULED. 12 V + 120 / 240 V AC (the pump).
 */
public class TileHeatRecovery extends DcsTile {
    static final int RANGE = 32;
    static final int[] VALVE = {0, 25, 50, 75, 100};
    double loopT = 40, fouling, qIn, qDry, qPre, qDump, kwhRec, coalSaved, feSaved;
    boolean tripped;
    int nSrc, nDry, nPre;
    final Trend tLoop = new Trend(240), tIn = new Trend(240), tUsed = new Trend(240);
    final List<String> srcs = new ArrayList<>(), sinks = new ArrayList<>();

    int v(String id) { return VALVE[Math.floorMod(ctl.get(id), VALVE.length)]; }
    boolean pump() { return ctl.get("k_pump") == 1 && live() && !tripped; }
    boolean autoDump() { return ctl.get("k_adump") == 1; }
    double effectiveness() { return Math.max(0.2, 0.75 - fouling); }

    @Override public String wiredName() { return "Waste heat recovery " + tag(); }
    @Override protected double watts() { return 150 + (pump() ? 2200 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "loop %.0f C · recovering %.0f kW from %d stacks · dryers %.0f preheat %.0f dump %.0f kW%s", loopT, qIn, nSrc, qDry, qPre, qDump, tripped ? " · TRIPPED" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : tripped || loopT > 110 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("loopC", loopT); m.put("recoveredKw", qIn); m.put("kwhRecovered", kwhRec); m.put("coalSaved", coalSaved); m.put("supply", mains.what); }

    static boolean hot(TileMachine m) {
        MachineType t = m.type();
        return t == MachineType.COKE_OVEN || t == MachineType.BLAST_FURNACE || t == MachineType.SMELTER || t == MachineType.REFINERY || t == MachineType.ARC_FURNACE;
    }

    /** kW a stack gives at this flue temperature (the plant's own process heat that went up the chimney) */
    static double stackKw(MachineType t, double flueC) {
        double size = t == MachineType.BLAST_FURNACE ? 1.6 : t == MachineType.REFINERY ? 0.5 : t == MachineType.COKE_OVEN ? 1.2 : 1.0;
        return Math.max(0, flueC - 150) * 0.25 * size;
    }

    @Override
    protected void second() {
        long now = world.getTotalWorldTime();
        srcs.clear(); sinks.clear();
        boolean pump = pump();
        // sources
        List<TileMachine> hotPlants = new ArrayList<>();
        double avail = 0;
        for (TileMachine m : plants(world, pos, RANGE)) {
            if (!hot(m)) continue;
            hotPlants.add(m);
            double flue = m.planRunning() ? m.dcsTemp() * 0.45 : 0;                                       // flue gas leaves at about half the hearth temperature
            double kw = m.planRunning() ? stackKw(m.type(), flue) * effectiveness() : 0;
            if (kw > 0) { avail += kw; srcs.add(String.format(Locale.ROOT, "%s  flue %.0f C  -> %.0f kW", name(m), flue, kw)); }
        }
        nSrc = srcs.size();
        qIn = pump ? avail * (loopT < 115 ? 1 : 0.5) : 0;
        // sinks: dryers, preheat, dump - each valve takes its share of what the loop carries, limited by what the sink can take
        double carry = qIn + Math.max(0, loopT - 60) * 2;                                                     // the loop's own stored heat
        double dDry = 0, dPre = 0;
        List<TileGrainDryer> dryers = StnUtil.near(world, TileGrainDryer.class, pos, RANGE);
        nDry = 0;
        for (TileGrainDryer d : dryers) if (d.burning()) nDry++;
        double wantDry = pump ? Math.min(carry * v("s_dry") / 100.0, nDry * 150) : 0;
        if (wantDry > 0) {
            double each = wantDry / nDry;
            for (TileGrainDryer d : dryers) {
                if (!d.burning()) continue;
                float pts = (float) (each * 0.2 * Proc7Config.heatCredit);                                     // 100 kW = 20 fuel points a second
                if (d.wasteHeat(pts)) { dDry += each; coalSaved += pts / 400.0; sinks.add(String.format(Locale.ROOT, "Dryer %d,%d  firing  +%.0f kW (%.2f coal/min saved)", d.getPos().getX(), d.getPos().getZ(), each, pts * 60 / 400)); }
            }
        }
        for (TileGrainDryer d : dryers) if (!d.burning()) sinks.add(String.format(Locale.ROOT, "Dryer %d,%d  burner off - takes nothing", d.getPos().getX(), d.getPos().getZ()));
        double wantPre = pump ? carry * v("s_pre") / 100.0 : 0;
        nPre = 0;
        for (TileMachine m : hotPlants) if (m.planRunning()) nPre++;
        if (wantPre > 0 && nPre > 0) {
            double each = Math.min(wantPre / nPre, 120);
            for (TileMachine m : hotPlants) {
                if (!m.planRunning()) continue;
                float a = (float) Math.min(0.3, each / 400);
                m.heatAssist = a; m.heatAssistAt = now;
                dPre += each;
                feSaved += m.type().power * m.dcsLoad() * a * 20;
                sinks.add(String.format(Locale.ROOT, "%s  air preheat +%.0f kW  (-%.0f %% draw)", name(m), each, a * 100));
            }
        }
        boolean dumpForced = autoDump() && loopT > 105;
        double wantDump = pump ? carry * (dumpForced ? 1 : v("s_dump") / 100.0) : 0;
        double dDump = Math.min(wantDump, Math.max(0, carry - dDry - dPre));
        qDry = dDry; qPre = dPre; qDump = dDump;
        // loop energy balance (a 2 m³ water loop: ~0.12 °C per kW-second here)
        double net = qIn - dDry - dPre - dDump - (loopT - 20) * 0.3;
        loopT = Math.max(20, loopT + net * 0.012);
        if (!pump && avail > 0) loopT += 0.4;                                                                  // stagnant exchangers cook
        if (loopT > 130 && !tripped) { tripped = true; event("LOOP RELIEF LIFTED at " + f0(loopT) + " C - loop tripped, pump stopped"); }
        if (pump && qIn > 0) fouling = Math.min(0.55, fouling + 0.00004);
        kwhRec += (dDry + dPre) / 3600 * 72;
        tLoop.add((float) loopT); tIn.add((float) qIn); tUsed.add((float) (dDry + dPre));
        boolean on = live();
        alarm("hot", on && loopT > 115, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "HEAT RECOVERY LOOP OVERTEMP " + f0(loopT) + " C at " + tag() + " - open DUMP / a sink valve");
        alarm("pump", on && avail > 0 && !pump, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HEAT RECOVERY PUMP OFF at " + tag() + " with hot stacks - exchangers stagnant" + (tripped ? " (loop tripped: RESET)" : ""));
        alarm("foul", on && fouling > 0.3, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "HEAT EXCHANGERS FOULED at " + tag() + String.format(Locale.ROOT, " - effectiveness %.0f %%, SOOT BLOW them", effectiveness() * 100));
        put("pmp", pump); put("trp", on && tripped); put("hotl", on && loopT > 115); put("dmpl", on && (dumpForced || v("s_dump") > 0) && pump); put("drl", on && qDry > 0); put("prl", on && qPre > 0);
        put("srcl", on && nSrc > 0); put("fl", on && fouling > 0.3); put("adl", autoDump());
        put("g_loop", (int) Math.min(100, loopT / 140 * 100)); put("g_rec", (int) Math.min(100, qIn / 600 * 100)); put("g_eff", (int) Math.round(effectiveness() * 100));
        text("lt", f0(loopT) + " C");
        text("kw", String.format(Locale.ROOT, "IN %.0f KW", qIn));
        text("use", String.format(Locale.ROOT, "D%.0f P%.0f X%.0f", qDry, qPre, qDump));
        text("sav", String.format(Locale.ROOT, "%.0f KWH %.1f COAL", kwhRec, coalSaved));
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("k_pump")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); note("pump " + (ctl.get(id) == 1 ? "ON" : "OFF")); return ctl.get(id) == 1 ? (tripped ? "§cPump selected - but the loop is TRIPPED: RESET" : "§aCirculation pump ON") : "§7Pump OFF"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "rst": if (!tripped) return "§7Not tripped"; if (loopT > 100) return "§cLoop still " + f0(loopT) + " C - cool it under 100 (DUMP)"; tripped = false; event("loop trip reset (" + who(p) + ")"); return "§aLoop reset - pump may run";
            case "soot": if (ctl.get("k_pump") == 1) return "§cStop the pump before soot blowing"; double was = fouling; fouling = 0; event(String.format(Locale.ROOT, "SOOT BLOW: effectiveness %.0f -> %.0f %% (%s)", (0.75 - was) * 100, 75.0, who(p))); return "§aExchangers soot-blown";
            case "rsav": kwhRec = 0; coalSaved = 0; feSaved = 0; return "§7Savings counters reset";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Waste Heat Recovery " + tag(), String.format(Locale.ROOT, "§floop %.0f C §7in §f%.0f kW", loopT, qIn), page, "MIMIC", "TREND", "SAVINGS", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("LOOP C", 0xFF6040, 0, 140, 115, tLoop.get()).pen("IN kW", 0xFFB020, 0, 800, Double.NaN, tIn.get()).pen("USED kW", 0x60FF60, 0, 800, Double.NaN, tUsed.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Recovered §f%.0f kW §7· used §a%.0f kW §7· dumped §c%.0f kW §7· exchanger effectiveness §f%.0f %%", qIn, qDry + qPre, qDump, effectiveness() * 100));
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Heat put to use §f%.0f kWh", kwhRec));
                s.line(String.format(Locale.ROOT, "§7Coal saved in the grain dryers §f%.1f §7items", coalSaved));
                s.line(String.format(Locale.ROOT, "§7Energy saved on the hot plants (air preheat) §f%.0f FE", feSaved));
                for (String l : sinks) s.line("§7> " + l);
                s.bar("EFFECTIVENESS", effectiveness() * 100, 100, fouling > 0.3 ? Pg.AMBER : Pg.GREEN, f0(effectiveness() * 100) + " %");
                s.button("soot", "SOOT BLOW", Pg.AMBER).button("rsav", "RESET COUNT", Pg.GREY);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                int y = 4;
                for (int i = 0; i < Math.min(4, srcs.size()); i++) { s.box(2, y, 22, 8, Pg.RED, srcs.get(i).split("  ")[0], ""); s.pipe(24, y + 4, 36, 24, Pg.AMBER, pump()); y += 11; }
                if (srcs.isEmpty()) s.box(2, 18, 22, 10, Pg.GREY, "NO HOT STACKS", "");
                s.box(36, 16, 16, 16, tripped ? Pg.RED : loopT > 115 ? Pg.AMBER : Pg.BLUE, "LOOP " + f0(loopT) + "C", "k_pump");
                s.pipe(52, 24, 66, 8, Pg.AMBER, qDry > 0).pipe(52, 24, 66, 24, Pg.AMBER, qPre > 0).pipe(52, 24, 66, 40, Pg.AMBER, qDump > 0);
                s.box(66, 3, 30, 10, qDry > 0 ? Pg.GREEN : Pg.GREY, "DRYERS " + v("s_dry") + "% " + f0(qDry) + "KW", "s_dry");
                s.box(66, 19, 30, 10, qPre > 0 ? Pg.GREEN : Pg.GREY, "PREHEAT " + v("s_pre") + "% " + f0(qPre) + "KW", "s_pre");
                s.box(66, 35, 30, 10, qDump > 0 ? Pg.AMBER : Pg.GREY, "DUMP " + v("s_dump") + "% " + f0(qDump) + "KW", "s_dump");
                s.line("§7Click a route to step its valve, the loop to start / stop the pump.  " + nDry + " dryers firing, " + nPre + " hot plants running.");
                s.bar("LOOP", loopT, 140, loopT > 115 ? Pg.RED : Pg.GREEN, f0(loopT) + " C");
                s.button("k_pump", "PUMP", Pg.BLUE).button("k_adump", "AUTO DUMP", Pg.PURPLE).button("rst", "RESET", Pg.BLUE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) { t.setDouble("loop", loopT); t.setDouble("foul", fouling); t.setDouble("kwh", kwhRec); t.setDouble("coal", coalSaved); t.setDouble("fe", feSaved); t.setBoolean("trip", tripped); }
    @Override
    protected void restore(NBTTagCompound t) { loopT = t.hasKey("loop") ? t.getDouble("loop") : 40; fouling = t.getDouble("foul"); kwhRec = t.getDouble("kwh"); coalSaved = t.getDouble("coal"); feSaved = t.getDouble("fe"); tripped = t.getBoolean("trip"); }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (stackKw(MachineType.BLAST_FURNACE, 1500 * 0.45) < 150) bad.add("a hot blast furnace gives too little");
        if (stackKw(MachineType.REFINERY, 420 * 0.45) > 30) bad.add("a refinery column gives too much");
        if (stackKw(MachineType.SMELTER, 100) != 0) bad.add("a cold stack gives heat");
        // the loop balance: 300 kW in with nothing out heats; all out holds
        double t = 60; for (int k = 0; k < 60; k++) t += (300 - (t - 20) * 0.3) * 0.012;
        if (t < 100) bad.add("unloaded loop doesn't heat: " + t);
        return bad;
    }
}
