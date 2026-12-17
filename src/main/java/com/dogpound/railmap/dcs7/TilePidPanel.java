package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.factory.machine.TileMachine;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * PID Loop Tuning Panel (batch 7 E #102): a single-loop controller faceplate with real P / I / D knobs, closed round a
 * real heated plant (coke oven, blast furnace, refinery column, smelter) - its burners follow this panel's output while
 * LOOP ENABLE is ON, and the plant's own POWER/HEAT selector takes over again 3 s after the panel stops (no 12 V, no
 * mains, key OFF, broken). The process has a real lag, a 2 s transport delay and a 3 s thermocouple lag, so too much
 * gain or too little reset time OSCILLATES - the trend shows it and the loop alarms.
 * <ul>
 *   <li>GAIN Kc, RESET Ti (s/repeat, OFF = P-only: it droops below SP), RATE Td (s), SETPOINT (% of the plant's top
 *   temperature); sneak-click turns a knob back;</li>
 *   <li>MODE MAN (OUT▲ / OUT▼ set the output; the integral tracks it so AUTO takes over bumplessly) / AUTO;</li>
 *   <li>NEXT LOOP picks the next heated plant within 24 blocks; AUTO-TUNE runs a relay test (output ±20 % about where it
 *   is), measures the limit cycle and offers Tyreus-Luyben settings; APPLY turns the knobs to them;</li>
 *   <li>lamps: LINK, AUTO, MAN, HI DEV (more than 5 % off SP for 30 s), OSC (a sustained limit cycle), TUNE, OUT LIM.</li>
 * </ul>
 * The SCREEN: a live trend (PV, SP, OUT), the loop's performance (IAE, overshoot, oscillation period) and a log.
 */
public class TilePidPanel extends DcsTile {
    public static final double[] KC = {0.2, 0.5, 1, 2, 3, 5, 8, 12, 20, 30};
    public static final double[] TI = {0, 2, 5, 10, 15, 20, 30, 60, 120, 300};
    public static final double[] TD = {0, 0.5, 1, 2, 4, 8};
    public static final int[] SP = {70, 75, 80, 85, 88, 90, 92, 95};

    long link;                          // the plant's pos (0 = none)
    final Pid pid = new Pid();
    Pid.Relay tune;
    double sugKc = -1, sugTi = -1, manOut;
    private final double[] dead = new double[4];
    private int di;
    private double meas = Double.NaN, iae, peak;
    private int devT, crossT;
    private final Deque<Long> crossings = new ArrayDeque<>();
    private boolean lastSign;
    final Trend tPv = new Trend(240), tSp = new Trend(240), tOut = new Trend(240);

    @Override public String wiredName() { return "PID loop panel " + tag(); }
    @Override protected double watts() { return 60; }

    double kc() { return KC[Math.floorMod(ctl.get("s_kc"), KC.length)]; }
    double ti() { return TI[Math.floorMod(ctl.get("s_ti"), TI.length)]; }
    double td() { return TD[Math.floorMod(ctl.get("s_td"), TD.length)]; }
    int spPct() { return SP[Math.floorMod(ctl.get("s_sp"), SP.length)]; }
    boolean auto() { return ctl.get("s_mode") == 1; }
    boolean enabled() { return ctl.get("k_en") == 1; }
    TileMachine plant() { TileMachine m = link == 0 ? null : plant(world, link); return m != null && m.dcsHeated() ? m : null; }
    double spC(TileMachine m) { return m.dcsMaxTemp() * spPct() / 100.0; }

    @Override
    public String gearState() {
        TileMachine m = plant();
        return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : m == null ? "no loop linked (NEXT LOOP)"
                : String.format(Locale.ROOT, "%s %s PV %.0f °C SP %.0f °C OUT %.0f%% Kc %s Ti %s Td %s%s", name(m), enabled() ? auto() ? "AUTO" : "MAN" : "OFF", meas, spC(m), pid.out, f2(kc()), ti() == 0 ? "OFF" : f0(ti()), f2(td()), tune != null ? " TUNING" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : active(world, akey("osc")) || active(world, akey("dev")) ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("supply", mains.what); m.put("pv", meas); m.put("out", pid.out); m.put("kc", kc()); m.put("ti", ti()); m.put("td", td()); m.put("mode", auto() ? "AUTO" : "MAN"); }

    /** the loop runs every 10 ticks (0.5 s), like a DCS controller's scan */
    @Override
    protected void fast() {
        if (age % 10 != 3) return;
        TileMachine m = plant();
        boolean run = live() && enabled() && m != null;
        if (m == null) { meas = Double.NaN; return; }
        double raw = m.dcsTemp();
        if (Double.isNaN(meas)) { meas = raw; Arrays.fill(dead, raw); }
        double delayed = dead[di]; dead[di] = raw; di = (di + 1) % dead.length;      // 2 s of transport delay
        meas += (delayed - meas) * (0.5 / 3.0);                                     // thermocouple in its thermowell
        double span = m.dcsMaxTemp() - 25, pv = (meas - 25) / span * 100, sp = (spC(m) - 25) / span * 100;
        if (!run) { pid.track(pv, sp, kc(), pid.out); tune = null; sample(pv, sp); return; }
        double u;
        if (tune != null) {
            u = tune.step(pv, sp, 0.5);
            if (tune.done) {
                sugKc = tune.kc(); sugTi = tune.ti();
                event(String.format(Locale.ROOT, "AUTO-TUNE done on %s: Ku %.2f Pu %.0f s -> Kc %.2f Ti %.0f s (APPLY to use)", name(m), tune.ku, tune.pu, sugKc, sugTi));
                pid.track(pv, sp, kc(), u); tune = null;
            } else if (tune.t > 300) { event("AUTO-TUNE aborted - no limit cycle in 300 s"); pid.track(pv, sp, kc(), u); tune = null; }
        } else if (auto()) u = pid.step(pv, sp, kc(), ti(), td(), 0.5);
        else { pid.track(pv, sp, kc(), manOut); u = manOut; }
        pid.out = u;
        m.dcsOut = (float) (u / 100); m.dcsOutAt = world.getTotalWorldTime();
        double e = sp - pv;
        iae += Math.abs(e) * 0.5;
        if (e < 0) peak = Math.max(peak, -e);
        boolean sign = e > 0;
        if (sign != lastSign && Math.abs(e) > 0.5) { crossings.addLast(world.getTotalWorldTime()); lastSign = sign; }
        while (!crossings.isEmpty() && world.getTotalWorldTime() - crossings.peekFirst() > 1200) crossings.removeFirst();
        devT = auto() && tune == null && Math.abs(e) > 5 ? devT + 1 : 0;
        sample(pv, sp);
    }

    private void sample(double pv, double sp) { tPv.add((float) pv); tSp.add((float) sp); tOut.add((float) pid.out); }

    /** a sustained limit cycle: 4+ error crossings in the last minute while in AUTO */
    boolean oscillating() { return enabled() && auto() && tune == null && crossings.size() >= 4 && amplitude() > 1.5; }
    double amplitude() {
        float[] a = tPv.get();
        double lo = 1e9, hi = -1e9;
        for (int i = Math.max(0, a.length - 120); i < a.length; i++) { lo = Math.min(lo, a[i]); hi = Math.max(hi, a[i]); }
        return a.length == 0 ? 0 : (hi - lo) / 2;
    }

    @Override
    protected void second() {
        TileMachine m = plant();
        boolean on = live();
        boolean osc = on && m != null && oscillating();
        boolean dev = on && m != null && devT >= 60;
        boolean blink = world.getTotalWorldTime() / 10 % 2 == 0;
        alarm("osc", osc, AlarmManager.Cat.AUTO, AlarmManager.Sev.MINOR, "LOOP OSCILLATING " + (m == null ? "" : name(m)) + String.format(Locale.ROOT, " ±%.0f °C - cut GAIN or lengthen RESET (PID panel %s)", m == null ? 0 : amplitude() * (m.dcsMaxTemp() - 25) / 100, tag()));
        alarm("dev", dev, AlarmManager.Cat.AUTO, AlarmManager.Sev.MINOR, "LOOP DEVIATION HIGH " + (m == null ? "" : name(m)) + " - PV more than 5 % off setpoint for 30 s (PID panel " + tag() + ")");
        alarm("lost", powered() && enabled() && link != 0 && m == null, AlarmManager.Cat.AUTO, AlarmManager.Sev.MINOR, "PID panel " + tag() + " LOST ITS LOOP - plant gone or decommissioned");
        put("link", on && m != null); put("auto", on && enabled() && auto()); put("man", on && enabled() && !auto());
        put("hdev", on && dev && blink); put("osc", on && osc && blink); put("tune", on && tune != null && blink); put("lim", on && enabled() && (pid.out >= 99.9 || pid.out <= 0.1));
        put("g_pv", m == null || Double.isNaN(meas) ? 0 : (int) Math.round(Math.max(0, Math.min(100, (meas - 25) / (m.dcsMaxTemp() - 25) * 100))));
        put("g_out", (int) Math.round(pid.out));
        put("g_dev", m == null || Double.isNaN(meas) ? 50 : (int) Math.round(Math.max(0, Math.min(100, 50 + (meas - spC(m)) / (m.dcsMaxTemp() - 25) * 500))));
        text("pv", m == null || Double.isNaN(meas) ? "----" : String.format(Locale.ROOT, "%4.0f", meas));
        text("sp", m == null ? "----" : String.format(Locale.ROOT, "%4.0f", spC(m)));
        text("out", String.format(Locale.ROOT, "%5.1f", pid.out));
        text("tag", m == null ? "NO LOOP" : "TIC " + name(m));
        text("tun", "KC " + f2(kc()) + " TI " + (ti() == 0 ? "OFF" : f0(ti())) + " TD " + f2(td()));
        text("sug", tune != null ? "TUNING " + tune.crossings + "/3" : sugKc > 0 ? "SUG KC " + f2(sugKc) + " TI " + f0(sugTi) : "");
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        int n = switch (id) { case "s_kc" -> KC.length; case "s_ti" -> TI.length; case "s_td" -> TD.length; case "s_sp" -> SP.length; default -> 0; };
        if (n > 0) {
            int v = Math.floorMod(ctl.get(id) + (p != null && p.isSneaking() ? -1 : 1), n);
            ctl.set(id, v);
            String what = id.equals("s_kc") ? "GAIN Kc " + f2(kc()) : id.equals("s_ti") ? "RESET Ti " + (ti() == 0 ? "OFF" : f0(ti()) + " s") : id.equals("s_td") ? "RATE Td " + f2(td()) + " s" : "SETPOINT " + spPct() + " %";
            TileMachine m = plant();
            if (id.equals("s_sp") && m != null) what += " = " + f0(spC(m)) + " °C";
            event(what + " (" + who(p) + ")");
            return "§e" + what;
        }
        if (id.equals("s_mode")) {
            ctl.set("s_mode", auto() ? 0 : 1);
            if (!auto()) manOut = pid.out;
            event((auto() ? "AUTO" : "MAN") + " (" + who(p) + ")");
            return "§e" + (auto() ? "AUTO - the PID drives the burners" : "MAN - OUT▲ / OUT▼ set the burners");
        }
        if (id.equals("k_en")) {
            ctl.set("k_en", enabled() ? 0 : 1);
            event("LOOP " + (enabled() ? "ENABLED" : "DISABLED - plant back on its own selector") + " (" + who(p) + ")");
            return enabled() ? "§aLoop enabled" : "§eLoop disabled - the plant's own POWER/HEAT selector rules again in 3 s";
        }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "loop": {
                List<TileMachine> l = new ArrayList<>();
                for (TileMachine m : plants(world, pos, 24)) if (m.dcsHeated()) l.add(m);
                if (l.isEmpty()) return "§cNo heated plant (coke oven, blast furnace, refinery, smelter) within 24 blocks";
                int i = 0;
                for (int k = 0; k < l.size(); k++) if (l.get(k).getPos().toLong() == link) i = k + 1;
                TileMachine m = l.get(i % l.size());
                link = m.getPos().toLong(); meas = Double.NaN; pid.reset(); tune = null; sugKc = -1; iae = 0; peak = 0; crossings.clear();
                tPv.clear(); tSp.clear(); tOut.clear();
                event("loop -> " + name(m));
                return "§aLoop: " + m.type().label + " at " + m.getPos().getX() + "," + m.getPos().getZ() + " (work temperature " + m.dcsWorkTemp() + " °C)";
            }
            case "tune": {
                if (plant() == null || !enabled()) return "§cLink a loop and enable it first";
                if (tune != null) { tune = null; event("AUTO-TUNE cancelled"); return "§eAuto-tune cancelled"; }
                tune = new Pid.Relay(pid.out, 20);
                event("AUTO-TUNE started (relay ±20 % about " + f0(pid.out) + " %)");
                return "§eAuto-tune: the output now swings ±20 % - wait for 3 cycles";
            }
            case "apply": {
                if (sugKc <= 0) return "§7No tuning suggestion yet - run AUTO-TUNE";
                ctl.set("s_kc", nearest(KC, sugKc)); ctl.set("s_ti", nearest(TI, sugTi)); ctl.set("s_td", 0);
                event("APPLIED tuning Kc " + f2(kc()) + " Ti " + f0(ti()) + " (" + who(p) + ")");
                return "§aKnobs set: Kc " + f2(kc()) + ", Ti " + f0(ti()) + " s, Td 0";
            }
            case "oup": case "odn": {
                if (auto()) return "§7In AUTO the PID sets the output - switch MODE to MAN";
                manOut = Math.max(0, Math.min(100, manOut + (id.equals("oup") ? 5 : -5)));
                return "§eOutput " + f0(manOut) + " %";
            }
            case "spu": case "spd": {
                ctl.set("s_sp", Math.max(0, Math.min(SP.length - 1, ctl.get("s_sp") + (id.equals("spu") ? 1 : -1))));
                return "§eSetpoint " + spPct() + " %";
            }
            case "clr": iae = 0; peak = 0; return "§7Performance counters cleared";
            default: return null;
        }
    }

    static int nearest(double[] tab, double v) {
        int best = 0;
        for (int i = 0; i < tab.length; i++) if (tab[i] > 0 && Math.abs(Math.log(tab[i] / v)) < Math.abs(Math.log(Math.max(1e-6, tab[best]) / v))) best = i;
        return best;
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        TileMachine m = plant();
        Pg s = new Pg("PID Loop " + (m == null ? "- no loop" : "TIC " + name(m)), live() ? (enabled() ? auto() ? "§aAUTO" : "§eMAN" : "§7OFF") : "§cDARK", page, "TREND", "TUNING", "LOG");
        double span = m == null ? 100 : m.dcsMaxTemp() - 25;
        switch (page) {
            case 1 -> {
                s.line("§7Loop: §f" + (m == null ? "none" : m.type().label + " at " + m.getPos().getX() + "," + m.getPos().getY() + "," + m.getPos().getZ()));
                s.line("§7Gain Kc §f" + f2(kc()) + "   §7Reset Ti §f" + (ti() == 0 ? "OFF (P-only: droops below SP)" : f0(ti()) + " s/repeat") + "   §7Rate Td §f" + f2(td()) + " s");
                s.line("§7Process: heater lag ~12 s up / 25 s down, 2 s transport delay, 3 s thermocouple lag");
                s.line("§7Too much GAIN or too short RESET = it oscillates. More RATE damps it, but amplifies noise.");
                if (tune != null) s.line(String.format(Locale.ROOT, "§eAUTO-TUNE running: %.0f s, %d/3 cycles, output %.0f ±20 %%", tune.t, tune.crossings, tune.bias));
                if (sugKc > 0) s.line(String.format(Locale.ROOT, "§aSuggested (Tyreus-Luyben): Kc %.2f  Ti %.0f s  -> knobs Kc %s Ti %s", sugKc, sugTi, f2(KC[nearest(KC, sugKc)]), f0(TI[nearest(TI, sugTi)])));
                if (m != null) {
                    double[] r = Pid.test(kc(), ti(), td(), m.dcsMaxTemp(), spC(m));
                    s.line(String.format(Locale.ROOT, "§7Offline step test with these knobs: last minute %s%.0f - %.0f °C §7(SP %.0f)", r[1] - r[0] > 2 ? "§c" : "§a", 25 + r[0] * span / 100, 25 + r[1] * span / 100, spC(m)));
                }
                s.bar("GAIN", Math.floorMod(ctl.get("s_kc"), KC.length) + 1, KC.length, Pg.CYAN, "Kc " + f2(kc()));
                s.bar("RESET", Math.floorMod(ctl.get("s_ti"), TI.length) + 1, TI.length, Pg.PURPLE, ti() == 0 ? "OFF" : f0(ti()) + " s");
                s.bar("RATE", Math.floorMod(ctl.get("s_td"), TD.length) + 1, TD.length, Pg.AMBER, f2(td()) + " s");
                s.bar("SETPOINT", spPct(), 100, Pg.WHITE, m == null ? spPct() + " %" : f0(spC(m)) + " °C");
                s.button("s_kc", "GAIN +", Pg.CYAN).button("alt:s_kc", "GAIN -", Pg.CYAN).button("s_ti", "RESET +", Pg.PURPLE).button("alt:s_ti", "RESET -", Pg.PURPLE).button("s_td", "RATE +", Pg.AMBER)
                        .button("alt:s_td", "RATE -", Pg.AMBER).button("tune", tune == null ? "AUTO-TUNE" : "CANCEL TUNE", Pg.BLUE).button("apply", "APPLY", Pg.GREEN).button("loop", "NEXT LOOP", Pg.GREY).button("clr", "CLEAR STATS", Pg.GREY);
            }
            case 2 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.pen("PV %", 0xFF5050, 0, 100, Double.NaN, tPv.get()).pen("SP %", 0xFFFFFF, 0, 100, Double.NaN, tSp.get()).pen("OUT %", 0x50C0FF, 0, 100, Double.NaN, tOut.get()).span("last 2 min, 0.5 s scan");
                s.line(String.format(Locale.ROOT, "§7PV §f%s °C  §7SP §f%s °C  §7OUT §f%.1f %%  §7Mode §f%s", Double.isNaN(meas) ? "--" : f0(meas), m == null ? "--" : f0(spC(m)), pid.out, !enabled() ? "OFF (plant on its own selector)" : tune != null ? "AUTO-TUNE" : auto() ? "AUTO" : "MAN"));
                s.line(String.format(Locale.ROOT, "§7IAE §f%.0f %%·s  §7max overshoot §f%.1f %% (%.0f °C)  §7limit cycle §f±%.1f %% %s", iae, peak, peak * span / 100, amplitude(), oscillating() ? "§cOSCILLATING" : "§aquiet"));
                if (m != null) s.line("§7Plant: §f" + m.type().label + " " + state(m) + "  §7needs §f" + m.dcsWorkTemp() + " °C §7to work, actual §f" + f0(m.dcsTemp()) + " °C");
                s.button("s_mode", auto() ? "TO MAN" : "TO AUTO", Pg.AMBER).button("oup", "OUT +5%", Pg.BLUE).button("odn", "OUT -5%", Pg.BLUE).button("spu", "SP +", Pg.WHITE).button("spd", "SP -", Pg.WHITE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("alt:s_")) {                                                  // turn a knob back
            if (!live()) return "§cThe screen is dark";
            String id = a.substring(4);
            int n = id.equals("s_kc") ? KC.length : id.equals("s_ti") ? TI.length : id.equals("s_td") ? TD.length : SP.length;
            ctl.set(id, Math.floorMod(ctl.get(id) - 2, n));                          // operate() below steps it +1 again
            a = id;
        }
        return super.screenAction(p, page, a);
    }

    @Override
    protected void store(NBTTagCompound t) {
        t.setLong("link", link); t.setDouble("integ", pid.integ); t.setDouble("pout", pid.out); t.setDouble("man", manOut); t.setDouble("sugKc", sugKc); t.setDouble("sugTi", sugTi);
    }
    @Override
    protected void restore(NBTTagCompound t) {
        link = t.getLong("link"); pid.integ = t.getDouble("integ"); pid.out = t.getDouble("pout"); manOut = t.getDouble("man");
        sugKc = t.hasKey("sugKc") ? t.getDouble("sugKc") : -1; sugTi = t.hasKey("sugTi") ? t.getDouble("sugTi") : -1;
    }
}
