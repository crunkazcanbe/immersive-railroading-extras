package com.dogpound.railmap.tech8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.proxy.CommonProxy;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Battery Cell Factory - Formation Charging Rack (batch 8 D #14): 8 channels of 16 cells each. Unformed cells from the
 * electrode line get their first charge here, which grows the SEI layer on the anode; the protocol is the real one for
 * LFP cells:
 * <pre>CC charge to 3.65 V -> CV hold until I &lt; C/20 -> REST -> capacity DISCHARGE to 2.50 V -> CHARGE to 30 % SOC
 * (shipping) -> AGE: the open-circuit voltage drop over the ageing time is the self-discharge (K value)</pre>
 * A slow formation rate (C/20) grows a better SEI (less first-cycle lithium loss, more capacity) than a fast one (C/2),
 * which is quick but costs capacity and heats the cells. Weak cells (low line quality) have more internal resistance,
 * lose more capacity, self-discharge faster and - pushed too hard without the rack fans - can go into thermal runaway.
 * Grades: A (&ge; 47 Ah, K &lt; 2 mV/day) and B (&ge; 42 Ah, K &lt; 4) become Battery Cells (the mod's part, which grid batteries,
 * UPSs, battery trains, radios... are made from); C is scrapped to steel scrap for the arc furnace.
 * The rack draws real power while charging; with REGEN on the capacity discharge feeds back to the grid.
 * Process time: 1 s = 4 simulated minutes (x processSpeed).
 */
public class TileFormationRack extends T8Tile {
    static final String[] RATE = {"C/20", "C/10", "C/5", "C/2"};
    static final double[] RATE_C = {0.05, 0.1, 0.2, 0.5};
    static final int[] AGE_H = {12, 24, 48, 72};
    static final String[] STATE = {"EMPTY", "READY", "CC CHG", "CV HOLD", "REST", "DISCHG", "SHIP CHG", "AGEING", "DONE", "FAULT"};
    static final int EMPTY = 0, READY = 1, CC = 2, CV = 3, REST = 4, DIS = 5, SHIP = 6, AGE = 7, DONE = 8, FAULT = 9;
    static final double CNOM = 50, VMAX = 3.65, VMIN = 2.50, PER = 16;

    /** one channel: up to 16 cells from one lot, formed together */
    static final class Ch {
        int state, n, q, lot, grade;
        double soc, v = 3.0, i, t = 22, ah, cap, sei, k, ocvAge, ageH, restH, rate;
        NBTTagCompound save() {
            NBTTagCompound c = new NBTTagCompound();
            c.setInteger("s", state); c.setInteger("n", n); c.setInteger("q", q); c.setInteger("lot", lot); c.setInteger("g", grade);
            c.setDouble("soc", soc); c.setDouble("v", v); c.setDouble("i", i); c.setDouble("t", t); c.setDouble("ah", ah); c.setDouble("cap", cap);
            c.setDouble("sei", sei); c.setDouble("k", k); c.setDouble("oa", ocvAge); c.setDouble("ageH", ageH); c.setDouble("restH", restH); c.setDouble("rate", rate);
            return c;
        }
        void load(NBTTagCompound c) {
            state = c.getInteger("s"); n = c.getInteger("n"); q = c.getInteger("q"); lot = c.getInteger("lot"); grade = c.getInteger("g");
            soc = c.getDouble("soc"); v = c.getDouble("v"); i = c.getDouble("i"); t = c.hasKey("t") ? c.getDouble("t") : 22; ah = c.getDouble("ah"); cap = c.getDouble("cap");
            sei = c.getDouble("sei"); k = c.getDouble("k"); ocvAge = c.getDouble("oa"); ageH = c.getDouble("ageH"); restH = c.getDouble("restH"); rate = c.getDouble("rate");
        }
        /** the cell's real capacity once the SEI has taken its lithium */
        double capTrue() { return CNOM * (0.86 + 0.14 * q / 100.0) * (1 - sei); }
        double r() { return 0.004 * (1 + (100 - q) / 40.0); }
    }

    final Ch[] ch = new Ch[8];
    int gradeA, gradeB, gradeC, runaways;
    double kwNow, kwhIn, kwhBack;
    boolean started;
    final Trend[] tV = new Trend[8];
    final Trend tKw = new Trend(240), tT = new Trend(240);

    public TileFormationRack() {
        super("Unformed cell infeed", 9, "Formed cells + scrap", 9);
        for (int c = 0; c < 8; c++) { ch[c] = new Ch(); tV[c] = new Trend(120); }
    }

    int rateIx() { return Math.floorMod(ctl.get("s_rate"), RATE.length); }
    double rate() { return RATE_C[rateIx()]; }
    int ageH() { return AGE_H[Math.floorMod(ctl.get("s_age"), AGE_H.length)]; }
    int sel() { return Math.floorMod(ctl.get("s_ch"), 8); }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean fans() { return ctl.get("k_fan") == 1; }
    boolean regen() { return ctl.get("k_regen") == 1; }
    boolean forming() { return live() && runKey() && !estop() && started; }

    /** LFP open-circuit voltage: steep at both ends, the long 3.2-3.35 V plateau in the middle */
    static double ocv(double soc) {
        soc = Math.max(0, Math.min(1, soc));
        if (soc < 0.1) return 2.5 + soc / 0.1 * 0.7;
        if (soc > 0.95) return 3.34 + (soc - 0.95) / 0.05 * 0.31;
        return 3.2 + (soc - 0.1) / 0.85 * 0.14;
    }

    @Override public String wiredName() { return "Formation rack " + tag(); }
    @Override protected double watts() { return 600 + (fans() ? 900 : 0) + Math.max(0, kwNow * 1000); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        int busy = 0; for (Ch c : ch) if (c.state >= CC && c.state <= AGE) busy++;
        return String.format(Locale.ROOT, "%s · %d/8 channels forming at %s · %.1f kW · grades A %d B %d C %d%s", forming() ? "RUN" : "STOP", busy, RATE[rateIx()], kwNow, gradeA, gradeB, gradeC, estop() ? " · E-STOP" : "");
    }
    @Override public int wiredLamp() { if (!live()) return 3; for (Ch c : ch) if (c.state == FAULT || c.t > 55) return 2; return 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("kw", kwNow); m.put("gradeA", gradeA); m.put("gradeB", gradeB); m.put("gradeC", gradeC); m.put("kwhIn", kwhIn); m.put("kwhBack", kwhBack); m.put("supply", mains.what); }

    @Override protected void onEstop() { started = false; for (Ch c : ch) c.i = 0; }

    // ---- once a second ------------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        boolean on = live(), run = forming();
        double hours = 4 / 60.0 * Tech8Config.processSpeed;          // 1 s = 4 simulated minutes
        double kw = 0;
        double hottest = 22;
        for (int x = 0; x < 8; x++) {
            Ch c = ch[x];
            if (c.state == EMPTY || c.state == FAULT || c.state == DONE || c.state == READY) { c.i = 0; c.t += (22 - c.t) * 0.1; c.v = c.state == EMPTY ? 0 : ocv(c.soc); tV[x].add((float) c.v); continue; }
            if (!run) { c.i = 0; c.v = ocv(c.soc); c.t += (22 - c.t) * 0.1; tV[x].add((float) c.v); continue; }
            step(x, c, hours);
            kw += c.v * c.i * c.n / 1000;
            hottest = Math.max(hottest, c.t);
            tV[x].add((float) c.v);
        }
        kwNow = kw < 0 && !regen() ? 0 : kw;                       // without regen the discharge goes into the load resistors
        if (kw > 0) kwhIn += kw / 3600; else if (regen()) kwhBack += -kw / 3600;
        tKw.add((float) kwNow); tT.add((float) hottest);
        // alarms
        boolean hot = false, fault = false;
        for (Ch c : ch) { hot |= c.t > 55 && c.state != FAULT; fault |= c.state == FAULT; }
        alarm("hot", on && hot, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CELL OVER-TEMPERATURE in formation rack " + tag() + " - lower the rate / fans on");
        alarm("flt", on && fault, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "Formation rack " + tag() + " channel FAULT - UNLOAD the scrapped cells");
        alarm("full", on && outFreeSlots() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "Formation rack " + tag() + " output store full");
        // panel
        put("run", on && run); put("esd", powered() && estop()); put("fanl", on && fans()); put("regl", on && regen() && kw < 0);
        for (int x = 0; x < 8; x++) {
            Ch c = ch[x];
            put("c" + x, on && c.state >= CC && c.state <= DONE ? (c.state == DONE ? 1 : 1) : 0);
            put("f" + x, on && (c.state == FAULT || c.t > 55));
            put("d" + x, on && c.state == DONE);
        }
        Ch s = ch[sel()];
        put("g_v", on ? (int) clamp((s.v - 2.4) / 1.4 * 100, 0, 100) : 0);
        put("g_i", on ? (int) clamp(Math.abs(s.i) / (CNOM * 0.5) * 100, 0, 100) : 0);
        put("g_t", on ? (int) clamp(s.t, 0, 100) : 0);
        put("g_kw", on ? (int) clamp(kwNow / 25 * 100, 0, 100) : 0);
        text("chs", String.format(Locale.ROOT, "CH%d %s", sel() + 1, STATE[s.state]));
        text("chv", String.format(Locale.ROOT, "%.3f V", s.v));
        text("chi", String.format(Locale.ROOT, "%+.1f A", s.i));
        text("cht", String.format(Locale.ROOT, "%.0f C", s.t));
        text("chah", String.format(Locale.ROOT, "%.1f AH", s.state >= REST ? s.cap : s.ah));
        text("kw", String.format(Locale.ROOT, "%.1f KW", kwNow));
        text("grd", String.format(Locale.ROOT, "A%d B%d C%d", gradeA, gradeB, gradeC));
        for (int x = 0; x < 8; x++) text("v" + x, ch[x].state == EMPTY ? "--" : String.format(Locale.ROOT, "%.2f", ch[x].v));
    }

    void step(int x, Ch c, double hours) {
        double ct = c.capTrue();
        double heat;
        switch (c.state) {
            case CC -> {
                c.i = c.rate * CNOM;
                c.soc += c.i * hours / ct;
                c.ah += c.i * hours;
                c.sei = Math.min(0.15, c.sei + c.i * hours / CNOM * (0.02 + c.rate * 0.1) * (1.4 - c.q / 250.0));   // SEI growth eats lithium: more at high rate
                c.v = ocv(c.soc) + c.i * c.r();
                if (c.v >= VMAX || c.soc >= 1) { c.state = CV; note("CH" + (x + 1) + " lot " + c.lot + " CC done at " + f2(c.v) + " V -> CV hold"); }
            }
            case CV -> {
                c.v = VMAX;
                c.i = Math.max(0, (VMAX - ocv(c.soc)) / c.r());
                c.i = Math.min(c.i, c.rate * CNOM);
                c.soc += c.i * hours / ct; c.ah += c.i * hours;
                if (c.i < Math.min(CNOM / 20, c.rate * CNOM * 0.5) || c.soc >= 1) { c.state = REST; c.restH = 0; c.i = 0; note("CH" + (x + 1) + " charged " + f1s(c.ah) + " Ah in -> rest"); }
            }
            case REST -> { c.i = 0; c.v = ocv(c.soc); c.restH += hours; if (c.restH >= 1) { c.state = DIS; c.cap = 0; } }
            case DIS -> {
                c.i = -c.rate * CNOM;
                c.soc += c.i * hours / ct; c.cap += -c.i * hours;
                c.v = ocv(c.soc) + c.i * c.r();
                if (c.v <= VMIN || c.soc <= 0) { c.soc = Math.max(0, c.soc); c.state = SHIP; note(String.format(Locale.ROOT, "CH%d capacity test: %.1f Ah (nominal %.0f)", x + 1, c.cap, CNOM)); }
            }
            case SHIP -> {
                c.i = c.rate * CNOM;
                c.soc += c.i * hours / ct;
                c.v = ocv(c.soc) + c.i * c.r();
                if (c.soc >= 0.3) { c.state = AGE; c.i = 0; c.ageH = 0; c.ocvAge = ocv(c.soc); }
            }
            case AGE -> {
                c.i = 0;
                c.ageH += hours * 6;                                    // ageing racks run ahead (shelf time)
                double kmv = 0.6 + (100 - c.q) * 0.045 + c.sei * 6;       // self-discharge, mV per day
                c.soc -= kmv / 1000 / 24 * hours * 6 / 0.14 * 0.1;       // the plateau: 0.14 V over 85 % SOC
                c.v = ocv(c.soc);
                c.k = kmv;
                if (c.ageH >= ageH()) grade(x, c);
            }
            default -> {}
        }
        // heat: I²R plus the SEI reaction, out through the rack fans
        heat = c.i * c.i * c.r() * 0.5 + (c.state == CC ? c.rate * 4 : 0);
        c.t += heat - (c.t - 22) * (fans() ? 0.12 : 0.03);
        if (c.t > 80 && Tech8Config.thermalRunaway && c.q < 60) runaway(x, c);
        else if (c.t > 95) runaway(x, c);
    }

    void runaway(int x, Ch c) {
        c.state = FAULT; c.i = 0; runaways++; gradeC += c.n;
        if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.SMOKE_LARGE, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 40, 0.3, 0.3, 0.3, 0.03);
        PackSounds.play(world, pos, "alarm.fire_bell", 1f, 1f);
        String m = String.format(Locale.ROOT, "THERMAL RUNAWAY in formation rack %s channel %d (lot %d, %.0f C) - %d cells vented, channel scrapped", tag(), x + 1, c.lot, c.t, c.n);
        AlarmManager.get(world).raise(world, akey("run" + x), AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, m, pos, false);
        event(m);
    }

    void grade(int x, Ch c) {
        int g = c.cap >= 47 && c.k < 2 ? 1 : c.cap >= 42 && c.k < 4 ? 2 : 3;
        c.grade = g; c.state = DONE; c.i = 0;
        if (g == 1) gradeA += c.n; else if (g == 2) gradeB += c.n; else gradeC += c.n;
        event(String.format(Locale.ROOT, "CH%d lot %d GRADE %s: %.1f Ah, K %.1f mV/day, SEI loss %.1f %% (%d cells)", x + 1, c.lot, "?ABC".charAt(g), c.cap, c.k, c.sei * 100, c.n));
        PackSounds.play(world, pos, "ui.beep_ok", 0.6f, g == 3 ? 0.6f : 1.2f);
        unload(x);
    }

    /** a finished / faulted channel's cells into the output store (done = battery cells, C / fault = steel scrap) */
    boolean unload(int x) {
        Ch c = ch[x];
        if (c.state != DONE && c.state != FAULT) return false;
        ItemStack s = c.state == DONE && c.grade <= 2 ? new ItemStack(CommonProxy.part, c.n, com.dogpound.railmap.item.ItemPart.Part.BATTERY.ordinal())
                : ItemMaterial.make(ItemMaterial.M.SCRAP, Math.max(1, c.n / 4));
        if (!deliver(s)) return false;
        ch[x] = new Ch(); tV[x].clear();
        return true;
    }

    /** fill empty channels with unformed cells (same lot together, 16 a channel) */
    int load() {
        int filled = 0;
        for (int x = 0; x < 8; x++) {
            if (ch[x].state != EMPTY) continue;
            int slot = find(s -> ItemTech8.is(s, ItemTech8.M.UNFORMED_CELL));
            if (slot < 0) break;
            ItemStack s = in.getStackInSlot(slot);
            int n = (int) Math.min(PER, s.getCount());
            Ch c = new Ch();
            c.state = READY; c.n = n; c.q = ItemTech8.q(s); c.lot = ItemTech8.tag(s, "lot", 0); c.soc = 0.0; c.v = ocv(0);
            ch[x] = c;
            s.shrink(n); if (s.isEmpty()) in.setInventorySlotContents(slot, ItemStack.EMPTY);
            in.markDirty();
            filled++;
        }
        return filled;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "load": { int n = load(); PackSounds.play(world, pos, "machine.clunk", 0.6f, 1.2f); return n == 0 ? "§7No empty channel or no unformed cells in the infeed" : "§a" + n + " channel(s) loaded - START begins formation at " + RATE[rateIx()]; }
            case "start": {
                if (!runKey()) return "§cRUN key is OFF";
                if (estop()) return "§cE-STOP is in";
                int n = 0;
                for (Ch c : ch) if (c.state == READY) { c.state = CC; c.rate = rate(); n++; }
                started = true;
                event("FORMATION START at " + RATE[rateIx()] + ", ageing " + ageH() + " h, " + n + " new channel(s) (" + who(p) + ")");
                return "§aFormation running - " + n + " channel(s) started at " + RATE[rateIx()];
            }
            case "stop": started = false; event("FORMATION PAUSED (" + who(p) + ")"); return "§eFormation paused - channels hold their state of charge";
            case "unload": { int n = 0; for (int x = 0; x < 8; x++) if (unload(x)) n++; return n == 0 ? "§7Nothing finished (or the output store is full)" : "§a" + n + " channel(s) unloaded"; }
            case "abort": {
                Ch c = ch[sel()];
                if (c.state == EMPTY) return "§7Channel " + (sel() + 1) + " is empty";
                c.state = FAULT; c.i = 0; gradeC += c.n; event("CH" + (sel() + 1) + " ABORTED by " + who(p) + " - cells scrapped");
                return "§eChannel " + (sel() + 1) + " aborted";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Formation Charging Rack " + tag(), (forming() ? "§aFORMING " : "§7STOP ") + RATE[rateIx()] + String.format(Locale.ROOT, " §f%.1f kW", kwNow), page, "CHANNELS", "CURVES", "GRADING", "LOG");
        switch (page) {
            case 1 -> {
                int x = sel();
                s.pen("CH" + (x + 1) + " V", 0x60FF60, 2.4, 3.8, VMAX, tV[x].get()).pen("RACK kW", 0xFFB020, 0, 25, Double.NaN, tKw.get()).pen("HOTTEST C", 0xFF5040, 0, 100, 55, tT.get()).span("last 2-4 min (1 s = 4 min)");
                Ch c = ch[x];
                s.line(String.format(Locale.ROOT, "§7CH%d §f%s §7lot %d · %d cells · q %d %% · SOC §f%.0f %% §7· V §f%.3f §7· I §f%+.1f A §7· T §f%.0f C", x + 1, STATE[c.state], c.lot, c.n, c.q, c.soc * 100, c.v, c.i, c.t));
                s.line(String.format(Locale.ROOT, "§7charged §f%.1f Ah §7· discharge capacity §f%.1f Ah §7· SEI lithium loss §f%.1f %% §7· K §f%.1f mV/day", c.ah, c.cap, c.sei * 100, c.k));
                s.button("s_ch", "NEXT CH", Pg.BLUE).button("s_rate", "RATE", Pg.PURPLE).button("abort", "ABORT CH", Pg.RED);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§aGrade A §f%d §7(>= 47 Ah, K < 2 mV/day)   §eGrade B §f%d §7(>= 42 Ah, K < 4)   §cGrade C §f%d §7(scrap)", gradeA, gradeB, gradeC));
                s.line(String.format(Locale.ROOT, "§7Thermal runaways §f%d §7· energy in §f%.1f kWh §7· back to the grid (regen) §f%.1f kWh", runaways, kwhIn, kwhBack));
                s.line("§7Slow formation grows a thin, dense SEI: more capacity, lower K. C/2 is quick, hot and costs a grade.");
                int tot = gradeA + gradeB + gradeC;
                s.bar("GRADE A", gradeA, Math.max(1, tot), Pg.GREEN, gradeA + "");
                s.bar("GRADE B", gradeB, Math.max(1, tot), Pg.AMBER, gradeB + "");
                s.bar("GRADE C", gradeC, Math.max(1, tot), Pg.RED, gradeC + "");
                s.button("s_age", "AGEING", Pg.PURPLE).button("k_regen", "REGEN", Pg.CYAN).button("unload", "UNLOAD", Pg.GREEN).button("outv", "OUT STORE", Pg.GREY);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                for (int x = 0; x < 8; x++) {
                    Ch c = ch[x];
                    int col = c.state == FAULT ? Pg.RED : c.state == DONE ? Pg.CYAN : c.state >= CC ? (forming() ? Pg.GREEN : Pg.AMBER) : c.state == READY ? Pg.BLUE : Pg.GREY;
                    s.box(2 + (x % 4) * 24.5, 2 + (x / 4) * 22, 22, 18, col, "CH" + (x + 1) + " " + STATE[c.state] + (c.state == EMPTY ? "" : String.format(Locale.ROOT, " %.2fV %.0fC", c.v, c.t)), "s_ch");
                }
                s.line(String.format(Locale.ROOT, "§7Rate §f%s §7· ageing §f%d h §7· fans %s §7· regen %s §7· §f%.1f kW", RATE[rateIx()], ageH(), fans() ? "§aON" : "§cOFF", regen() ? "§aON" : "§7OFF", kwNow));
                int inCells = 0; for (int i = 0; i < in.getSizeInventory(); i++) if (ItemTech8.is(in.getStackInSlot(i), ItemTech8.M.UNFORMED_CELL)) inCells += in.getStackInSlot(i).getCount();
                s.line("§7Infeed: §f" + inCells + " §7unformed cells");
                s.button("load", "LOAD", Pg.BLUE).button("start", "START", Pg.GREEN).button("stop", "PAUSE", Pg.AMBER).button("unload", "UNLOAD", Pg.GREEN).button("k_fan", "FANS", Pg.CYAN).button("ack", "ACK", Pg.AMBER).button("inv", "INFEED", Pg.GREY);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        saveStores(t);
        NBTTagList l = new NBTTagList();
        for (Ch c : ch) l.appendTag(c.save());
        t.setTag("ch", l);
        t.setInteger("ga", gradeA); t.setInteger("gb", gradeB); t.setInteger("gc", gradeC); t.setInteger("ra", runaways);
        t.setDouble("kwhIn", kwhIn); t.setDouble("kwhBack", kwhBack); t.setBoolean("on", started);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        loadStores(t);
        NBTTagList l = t.getTagList("ch", 10);
        for (int x = 0; x < 8; x++) { ch[x] = new Ch(); if (x < l.tagCount()) ch[x].load(l.getCompoundTagAt(x)); }
        gradeA = t.getInteger("ga"); gradeB = t.getInteger("gb"); gradeC = t.getInteger("gc"); runaways = t.getInteger("ra");
        kwhIn = t.getDouble("kwhIn"); kwhBack = t.getDouble("kwhBack"); started = t.getBoolean("on");
    }

    // ---- self-test: a whole formation run without a world ---------------------------------------------------------
    /** runs one channel through the protocol: returns {capacity Ah, K, peak temp, seconds} */
    static double[] simulate(int q, double rateC, boolean fans) {
        TileFormationRack r = new TileFormationRack();
        r.ctl.set("k_fan", fans ? 1 : 0);
        Ch c = new Ch(); c.state = CC; c.n = 16; c.q = q; c.rate = rateC; c.soc = 0;
        double peak = 0; int s = 0;
        double hours = 4 / 60.0;
        while (c.state != AGE && s < 5000) { r.stepNoWorld(c, hours); peak = Math.max(peak, c.t); s++; }
        double kmv = 0.6 + (100 - c.q) * 0.045 + c.sei * 6;
        return new double[]{c.cap, kmv, peak, s};
    }

    /** step() without the world-touching parts (grade / runaway / notes) */
    void stepNoWorld(Ch c, double hours) {
        double ct = c.capTrue();
        switch (c.state) {
            case CC -> { c.i = c.rate * CNOM; c.soc += c.i * hours / ct; c.ah += c.i * hours; c.sei = Math.min(0.15, c.sei + c.i * hours / CNOM * (0.02 + c.rate * 0.1) * (1.4 - c.q / 250.0)); c.v = ocv(c.soc) + c.i * c.r(); if (c.v >= VMAX || c.soc >= 1) c.state = CV; }
            case CV -> { c.v = VMAX; c.i = Math.min(c.rate * CNOM, Math.max(0, (VMAX - ocv(c.soc)) / c.r())); c.soc += c.i * hours / ct; if (c.i < Math.min(CNOM / 20, c.rate * CNOM * 0.5) || c.soc >= 1) { c.state = REST; c.restH = 0; c.i = 0; } }
            case REST -> { c.restH += hours; if (c.restH >= 1) { c.state = DIS; c.cap = 0; } }
            case DIS -> { c.i = -c.rate * CNOM; c.soc += c.i * hours / ct; c.cap += -c.i * hours; c.v = ocv(c.soc) + c.i * c.r(); if (c.v <= VMIN || c.soc <= 0) { c.soc = Math.max(0, c.soc); c.state = SHIP; } }
            case SHIP -> { c.i = c.rate * CNOM; c.soc += c.i * hours / ct; if (c.soc >= 0.3) c.state = AGE; }
            default -> {}
        }
        double heat = c.i * c.i * c.r() * 0.5 + (c.state == CC ? c.rate * 4 : 0);
        c.t += heat - (c.t - 22) * (fans() ? 0.12 : 0.03);
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (ocv(0) != 2.5 || Math.abs(ocv(0.5) - 3.266) > 0.01 || ocv(1) < 3.59) bad.add("LFP OCV curve");
        double[] slow = simulate(90, 0.1, true), fast = simulate(90, 0.5, true), weak = simulate(30, 0.5, false);
        if (!(slow[0] >= 47 && slow[1] < 2)) bad.add(String.format(Locale.ROOT, "a good cell at C/10 should grade A: %.1f Ah K %.2f", slow[0], slow[1]));
        if (!(fast[0] < slow[0])) bad.add(String.format(Locale.ROOT, "C/2 should cost capacity: %.1f vs %.1f Ah", fast[0], slow[0]));
        if (!(fast[3] < slow[3])) bad.add("C/2 should be quicker than C/10");
        if (!(weak[2] > 55)) bad.add(String.format(Locale.ROOT, "a weak cell at C/2 without fans should overheat: peak %.0f C", weak[2]));
        if (!(slow[2] < 55)) bad.add(String.format(Locale.ROOT, "C/10 with fans should stay cool: peak %.0f C", slow[2]));
        if (slow[3] > 600) bad.add("C/10 formation takes " + slow[3] + " s - too slow to play");
        return bad;
    }
}
