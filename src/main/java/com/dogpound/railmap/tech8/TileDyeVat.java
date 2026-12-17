package com.dogpound.railmap.tech8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.dcs7.Pid;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Textile Mill - Dye Vat + Finishing (batch 8 D #16): a pressure beam-dyeing vessel that dyes greige bolts with acid
 * dyes (wool) and finishes them into flame-retardant seat moquette for the train interiors.
 * <p>The cycle: FILL to the LIQUOR RATIO -> RAMP at the set °C/min (a dcs7 PID on the steam valve tracks the ramp) ->
 * HOLD 45 min at the top temperature -> SHADE CHECK (SPECTRO reads ΔE against the standard; ACCEPT, or ADD a shading
 * addition and hold again) -> RINSE -> FR FINISH (bone meal = the phosphate flame retardant, railway seats must pass
 * EN 45545 HL2) -> DRY. Dye uptake (exhaustion) needs heat (it starts above ~60 °C) and acid (pH 4.5 - DOSE ACID; the
 * bath drifts back up). A fast ramp through 60-90 °C, a short liquor or the CIRCULATION PUMP off dyes unlevel (streaks).
 * 1 dye per bolt, the colour of the first dye in the store. 1 s = 1 simulated minute.</p>
 */
public class TileDyeVat extends T8Tile {
    static final int[] TOP = {80, 90, 98, 105};
    static final double[] RAMP = {0.5, 1, 2, 3};
    static final int[] LR = {5, 8, 10, 15};
    static final String[] STEP = {"IDLE", "FILL", "RAMP", "HOLD", "CHECK", "RINSE", "FINISH", "DRY", "DONE"};
    static final int IDLE = 0, FILL = 1, RAMPS = 2, HOLD = 3, CHECK = 4, RINSE = 5, FINISH = 6, DRY = 7, DONE = 8;
    static final int MAX_BOLTS = 4;

    int step, bolts, colour = -1, q0, lot, holdMin, made, adds;
    double temp = 20, sp = 20, ph = 7, exh, level = 1, de = Double.NaN, steam, prog, fill;
    boolean measured, fr;
    final Pid pid = new Pid();
    final Trend tT = new Trend(240), tSp = new Trend(240), tPh = new Trend(240), tExh = new Trend(240);

    public TileDyeVat() { super("Greige + dye + FR", 9, "Moquette upholstery", 9); }

    int top() { return TOP[Math.floorMod(ctl.get("s_temp"), TOP.length)]; }
    double ramp() { return RAMP[Math.floorMod(ctl.get("s_ramp"), RAMP.length)]; }
    int lr() { return LR[Math.floorMod(ctl.get("s_lr"), LR.length)]; }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean frKey() { return ctl.get("k_fr") == 1; }
    boolean pump() { return ctl.get("k_pump") == 1; }
    boolean active() { return live() && runKey() && !estop() && step > IDLE && step < DONE; }

    static Ing fr() { return new Ing(null, Items.DYE, 15, 1, "bone meal (phosphate FR)"); }

    /** dye uptake per minute: zero under 60 °C, fastest near the boil and at pH 4.5 */
    static double uptake(double t, double ph) {
        if (t < 60) return 0;
        double ft = Math.min(1, (t - 60) / 40.0), fp = ph <= 5 ? 1 : Math.max(0.15, 1 - (ph - 5) * 0.45);
        return 0.05 * ft * fp;
    }

    /** ΔE against the standard: under-exhausted shades are pale, unlevel ones patchy */
    static double deltaE(double exh, double level) { return Math.max(0, (1 - exh) * 12) + (1 - level) * 6; }

    @Override public String wiredName() { return "Dye vat " + tag(); }
    @Override protected double watts() { return 800 + (pump() ? 7500 : 0) + (active() && step == DRY ? 25000 : 0) + (active() && step == FILL ? 2200 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %d bolts %s · %.0f / %.0f C · pH %.1f · exhaustion %.0f %%%s", STEP[step], bolts, colour < 0 ? "" : EnumDyeColor.byDyeDamage(colour).getName(), temp, sp, ph, exh * 100, estop() ? " · E-STOP" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || temp > 102 && !pump() ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("step", STEP[step]); m.put("tempC", temp); m.put("ph", ph); m.put("exhaustion", exh); m.put("made", made); m.put("supply", mains.what); }

    @Override
    protected void second() {
        boolean on = live(), act = active();
        double k = Tech8Config.processSpeed;
        // the setpoint generator and the steam valve PID
        if (act && step == RAMPS) sp = Math.min(top(), sp + ramp() * k);
        else if (act && (step == HOLD || step == CHECK)) sp = top();
        else if (step >= RINSE || step == IDLE || step == DONE) sp = 20;
        if (act && step >= RAMPS && step <= CHECK) steam = pid.step((temp - 20) / 100 * 100, (sp - 20) / 100 * 100, 6, 20, 0, 1);
        else { steam = 0; pid.track((temp - 20) / 100 * 100, (sp - 20) / 100 * 100, 6, 0); }
        double mass = 1 + lr() / 10.0;                                                 // more liquor heats slower
        temp += (steam / 100 * 4.5 - (temp - 20) * 0.006) / mass * k;
        if (step >= RINSE) temp += (25 - temp) * 0.2;
        if (step > FILL && step < RINSE) ph += (7 - ph) * 0.004 * k;                  // the bath buffers back up
        if (act) run(k);
        tT.add((float) temp); tSp.add((float) sp); tPh.add((float) ph); tExh.add((float) (exh * 100));
        alarm("ph", on && act && step >= RAMPS && step <= HOLD && ph > 5.5 && temp > 60, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "DYE BATH pH %.1f at vat %s - acid dyes need pH 4.5: DOSE ACID", ph, tag()));
        alarm("lev", on && act && level < 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "UNLEVEL DYEING at vat " + tag() + " - ramp too fast / short liquor / pump off");
        alarm("chk", on && step == CHECK && !measured, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "Dye vat " + tag() + " at SHADE CHECK - read the spectrophotometer");
        alarm("pmp", on && act && temp > 100 && !pump(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "DYE VAT " + tag() + " over 100 C with the circulation pump off - local boiling");
        put("run", on && act); put("esd", powered() && estop()); put("filll", on && step == FILL); put("heatl", on && steam > 5); put("holdl", on && step == HOLD);
        put("chkl", on && step == CHECK); put("rinsel", on && step == RINSE); put("frl", on && step == FINISH); put("dryl", on && step == DRY); put("donel", on && step == DONE);
        put("phl", on && ph <= 5); put("levl", on && act && level < 0.8); put("pmpl", on && pump());
        put("g_t", (int) clamp(temp / 130 * 100, 0, 100)); put("g_ph", (int) clamp((ph - 3) / 5 * 100, 0, 100)); put("g_exh", (int) (exh * 100)); put("g_stm", (int) steam);
        text("temp", String.format(Locale.ROOT, "%.0f/%.0f C", temp, sp));
        text("ph", String.format(Locale.ROOT, "PH %.1f", ph));
        text("exh", String.format(Locale.ROOT, "EXH %.0f%%", exh * 100));
        text("de", Double.isNaN(de) ? "DE --" : String.format(Locale.ROOT, "DE %.1f", de));
        text("step", STEP[step] + (step == HOLD ? " " + holdMin : ""));
        text("lr", "LR 1:" + lr() + " " + ramp() + "C");
        text("lot", (colour < 0 ? "NO DYE" : EnumDyeColor.byDyeDamage(colour).getName().toUpperCase(Locale.ROOT).replace('_', ' ')) + " " + bolts);
        text("made", "MADE " + made);
    }

    void run(double k) {
        switch (step) {
            case FILL -> { fill += 0.1 * k; if (fill >= 1) { step = RAMPS; sp = temp; ph = 7; note("FILLED to 1:" + lr() + " - ramping at " + ramp() + " C/min"); } }
            case RAMPS -> {
                exh = Math.min(1, exh + uptake(temp, ph) * (1 - exh) * k);
                if (temp >= 60 && temp <= 90) {                                         // the critical range: dye strikes fast
                    double r = ramp() > 1 ? (ramp() - 1) * 0.004 : 0;
                    level -= (r + (lr() <= 5 ? 0.002 : 0) + (pump() ? 0 : 0.01)) * k;
                }
                if (temp >= top() - 1) { step = HOLD; holdMin = 45; note(String.format(Locale.ROOT, "AT TEMPERATURE %d C - hold 45 min (exhaustion %.0f %%)", top(), exh * 100)); }
            }
            case HOLD -> {
                exh = Math.min(1, exh + uptake(temp, ph) * (1 - exh) * k);
                if (!pump()) level -= 0.005 * k;
                else level = Math.min(1, level + 0.0015 * k);                           // migration evens it out a little
                holdMin -= (int) Math.max(1, k);
                if (holdMin <= 0) { step = CHECK; measured = false; de = Double.NaN; PackSounds.play(world, pos, "ui.beep_ok", 0.5f, 0.8f); note("HOLD done - SHADE CHECK"); }
            }
            case CHECK -> exh = Math.min(1, exh + uptake(temp, ph) * (1 - exh) * k * 0.5);
            case RINSE -> { prog += 0.1 * k; if (prog >= 1) { prog = 0; step = FINISH; } }
            case FINISH -> {
                prog += 0.1 * k;
                if (prog >= 1) {
                    prog = 0;
                    if (frKey() && missing(frArr()) == null) { take(frArr()); fr = true; note("FR FINISH applied (phosphate)"); }
                    else note(frKey() ? "FR FINISH SKIPPED - no bone meal in the store" : "FR finish OFF");
                    step = DRY;
                }
            }
            case DRY -> { prog += 0.08 * k; if (prog >= 1) finish(); }
            default -> {}
        }
        level = clamp(level, 0, 1);
    }

    Ing[] frArr() { return new Ing[]{fr()}; }

    void finish() {
        double d = deltaE(exh, level);
        int q = (int) Math.round(clamp(q0 * (d <= 1 ? 1 : Math.max(0.4, 1 - (d - 1) * 0.12)) * (fr ? 1 : 0.85), 0, 100));
        ItemStack s = ItemTech8.make(ItemTech8.M.UPHOLSTERY, bolts * 2, q, lot);
        s.getTagCompound().setInteger("col", EnumDyeColor.byDyeDamage(colour).getMetadata());
        s.getTagCompound().setBoolean("fr", fr);
        if (!deliver(s)) { prog = 1; return; }
        made += bolts * 2;
        event(String.format(Locale.ROOT, "LOT %d DONE: %d moquette pieces, %s, ΔE %.1f, level %.0f %%, %s, quality %d %%", lot, bolts * 2, EnumDyeColor.byDyeDamage(colour).getName(), d, level * 100, fr ? "FR finished" : "NOT FR", q));
        PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f);
        step = DONE; bolts = 0; prog = 0;
    }

    /** load greige bolts + 1 dye each, start the cycle */
    String load() {
        int dye = find(s -> !s.isEmpty() && s.getItem() == Items.DYE && s.getMetadata() != 15);
        if (dye < 0) return "§cNo dye in the store (any dye but bone meal)";
        int col = in.getStackInSlot(dye).getMetadata();
        int n = 0, qs = 0, dyes = 0;
        for (int i = 0; i < in.getSizeInventory(); i++) if (ItemTech8.is(in.getStackInSlot(i), ItemTech8.M.GREIGE)) n += in.getStackInSlot(i).getCount();
        for (int i = 0; i < in.getSizeInventory(); i++) { ItemStack x = in.getStackInSlot(i); if (!x.isEmpty() && x.getItem() == Items.DYE && x.getMetadata() == col) dyes += x.getCount(); }
        n = Math.min(MAX_BOLTS, Math.min(n, dyes));
        if (n == 0) return "§cNo greige bolts in the store";
        int got = 0;
        for (int i = 0; i < in.getSizeInventory() && got < n; i++) {
            ItemStack x = in.getStackInSlot(i);
            if (!ItemTech8.is(x, ItemTech8.M.GREIGE)) continue;
            int t = Math.min(n - got, x.getCount());
            int wq = ItemTech8.q(x), wv = ItemTech8.tag(x, "weave", 0);
            qs += t * (wv == 2 ? wq : (int) (wq * 0.8));                            // seat moquette is the pile weave; flat cloth makes poorer upholstery
            x.shrink(t); got += t;
            if (x.isEmpty()) in.setInventorySlotContents(i, ItemStack.EMPTY);
        }
        take(new Ing(null, Items.DYE, col, got, "dye"));
        bolts = got; colour = col; q0 = qs / got; lot = made / 2 + 1; exh = 0; level = 1; ph = 7; fill = 0; fr = false; de = Double.NaN; measured = false; adds = 0; prog = 0;
        step = FILL;
        PackSounds.play(world, pos, "machine.bubbles", 0.8f, 1f);
        event("LOADED " + got + " bolts + " + got + " " + EnumDyeColor.byDyeDamage(col).getName() + " dye - filling");
        return "§a" + got + " bolts loaded - filling to 1:" + lr();
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start": {
                if (!runKey()) return "§cRUN key is OFF";
                if (estop()) return "§cE-STOP is in" + (ownEstop() ? "" : " (DCS ESD)");
                if (step == DONE) step = IDLE;
                if (step != IDLE) return "§7Cycle already running (" + STEP[step] + ")";
                return load();
            }
            case "acid": {
                if (step < FILL || step >= RINSE) return "§7No bath to dose";
                ph = Math.max(3, ph - 0.6); PackSounds.play(world, pos, "machine.pump", 0.5f, 1.4f); return String.format(Locale.ROOT, "§aAcid dosed - pH %.1f", ph);
            }
            case "spectro": {
                if (step != CHECK && step != HOLD) return "§7Nothing to read - shade check comes after the hold";
                de = deltaE(exh, level); measured = true;
                note(String.format(Locale.ROOT, "SPECTRO: ΔE %.2f (exhaustion %.0f %%, level %.0f %%)", de, exh * 100, level * 100));
                return String.format(Locale.ROOT, de <= 1 ? "§aΔE %.2f - on shade, ACCEPT" : "§eΔE %.2f - off shade: ADD (shading addition) or ACCEPT as seconds", de);
            }
            case "accept": {
                if (step != CHECK) return "§7Not at shade check";
                if (!measured) return "§cRead the spectrophotometer first";
                step = RINSE; prog = 0; event(String.format(Locale.ROOT, "SHADE ACCEPTED ΔE %.2f (%s) - rinse + finish", de, who(p))); return "§aAccepted - rinsing";
            }
            case "add": {
                if (step != CHECK) return "§7Not at shade check";
                int d = find(s -> !s.isEmpty() && s.getItem() == Items.DYE && s.getMetadata() == colour);
                if (d < 0) return "§cA shading addition needs 1 more " + EnumDyeColor.byDyeDamage(colour).getName() + " dye";
                in.decrStackSize(d, 1); in.markDirty();
                exh = Math.max(0, exh - 0.15); step = HOLD; holdMin = 15; adds++; measured = false;
                note("SHADING ADDITION " + adds + " - hold 15 min"); return "§eShading addition in - holding 15 min";
            }
            case "abort": {
                if (step == IDLE || step == DONE) return "§7Nothing running";
                event("CYCLE ABORTED at " + STEP[step] + " - " + bolts + " bolts dumped (" + who(p) + ")");
                step = IDLE; bolts = 0; return "§eCycle aborted - the cloth is lost";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Dye Vat + Finishing " + tag(), "§f" + STEP[step] + String.format(Locale.ROOT, " %.0f C", temp) + (estop() ? " §cE-STOP" : ""), page, "PROCESS", "TRENDS", "SHADE", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("TEMP C", 0xFF5040, 0, 130, Double.NaN, tT.get()).pen("SP C", 0xFFFFFF, 0, 130, Double.NaN, tSp.get()).pen("pH", 0x60C0FF, 3, 8, 4.5, tPh.get()).pen("EXHAUST %", 0x60FF60, 0, 100, 95, tExh.get()).span("last 4 h (1 s = 1 min)");
                s.line(String.format(Locale.ROOT, "§7Steam valve §f%.0f %% §7· ramp §f%.1f C/min §7· top §f%d C §7· liquor 1:%d", steam, ramp(), top(), lr()));
                s.button("s_ramp", "RAMP", Pg.BLUE).button("s_temp", "TOP TEMP", Pg.BLUE).button("acid", "DOSE ACID", Pg.AMBER).button("k_pump", "PUMP", Pg.CYAN);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Colour §f%s §7· %d bolts · base quality §f%d %% §7· additions §f%d", colour < 0 ? "-" : EnumDyeColor.byDyeDamage(colour).getName(), bolts, q0, adds));
                s.bar("EXHAUSTION", exh * 100, 100, exh >= 0.95 ? Pg.GREEN : Pg.AMBER, f0(exh * 100) + " %");
                s.bar("LEVELNESS", level * 100, 100, level >= 0.9 ? Pg.GREEN : level >= 0.8 ? Pg.AMBER : Pg.RED, f0(level * 100) + " %");
                s.bar("dE", Double.isNaN(de) ? 0 : Math.min(de, 5), 5, Double.isNaN(de) ? Pg.GREY : de <= 1 ? Pg.GREEN : Pg.RED, Double.isNaN(de) ? "not read" : f2(de));
                s.line("§7Pass: ΔE ≤ 1.0. FR finish " + (frKey() ? "§aON" : "§cOFF") + " §7(EN 45545 HL2 - passenger seats need it)");
                s.button("spectro", "SPECTRO", Pg.PURPLE).button("accept", "ACCEPT", Pg.GREEN).button("add", "ADD DYE", Pg.AMBER).button("k_fr", "FR FINISH", Pg.CYAN).button("abort", "ABORT", Pg.RED);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                String[] nm = {"FILL", "RAMP", "HOLD", "CHECK", "RINSE", "FR", "DRY"};
                for (int i = 0; i < 7; i++) {
                    int st = i + 1;
                    int col = step == st ? (active() ? Pg.GREEN : Pg.AMBER) : step > st && step != DONE || step == DONE ? Pg.BLUE : Pg.GREY;
                    s.box(2 + i * 14, 4, 12, 10, col, nm[i], st == CHECK ? "spectro" : "");
                    if (i < 6) s.pipe(14 + i * 14, 9, 16 + i * 14, 9, 0x90A0B0, step == st && active());
                }
                s.box(2, 22, 30, 18, temp > 60 ? Pg.RED : Pg.BLUE, String.format(Locale.ROOT, "VAT %.0fC PH %.1f", temp, ph), "acid");
                s.box(36, 22, 28, 18, colour < 0 ? Pg.GREY : Pg.PURPLE, colour < 0 ? "NO DYE" : EnumDyeColor.byDyeDamage(colour).getName().toUpperCase(Locale.ROOT) + " x" + bolts, "inv");
                s.box(68, 22, 30, 18, Pg.GREEN, "MOQUETTE " + made, "outv");
                s.pipe(32, 31, 36, 31, 0x90A0B0, pump() && active());
                s.line(String.format(Locale.ROOT, "§7%s · %.0f/%.0f C · pH %.1f · exhaustion %.0f %% · level %.0f %% · ΔE %s", STEP[step], temp, sp, ph, exh * 100, level * 100, Double.isNaN(de) ? "--" : f2(de)));
                s.line("§7Load: greige bolts (Textile Mill) + 1 dye a bolt; bone meal for the FR finish");
                s.button("start", "LOAD + START", Pg.GREEN).button("acid", "ACID", Pg.AMBER).button("spectro", "SPECTRO", Pg.PURPLE).button("accept", "ACCEPT", Pg.GREEN).button("ack", "ACK", Pg.AMBER).button("inv", "STORE", Pg.GREY);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        saveStores(t);
        t.setInteger("step", step); t.setInteger("bolts", bolts); t.setInteger("col", colour); t.setInteger("q0", q0); t.setInteger("lot", lot); t.setInteger("hold", holdMin); t.setInteger("made", made); t.setInteger("adds", adds);
        t.setDouble("temp", temp); t.setDouble("sp", sp); t.setDouble("ph", ph); t.setDouble("exh", exh); t.setDouble("lev", level); t.setDouble("de", Double.isNaN(de) ? -1 : de); t.setDouble("prog", prog); t.setDouble("fill", fill);
        t.setBoolean("meas", measured); t.setBoolean("fr", fr);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        loadStores(t);
        step = t.getInteger("step"); bolts = t.getInteger("bolts"); colour = t.hasKey("col") ? t.getInteger("col") : -1; q0 = t.getInteger("q0"); lot = t.getInteger("lot"); holdMin = t.getInteger("hold"); made = t.getInteger("made"); adds = t.getInteger("adds");
        temp = t.hasKey("temp") ? t.getDouble("temp") : 20; sp = t.hasKey("sp") ? t.getDouble("sp") : 20; ph = t.hasKey("ph") ? t.getDouble("ph") : 7; exh = t.getDouble("exh"); level = t.hasKey("lev") ? t.getDouble("lev") : 1;
        de = t.hasKey("de") && t.getDouble("de") >= 0 ? t.getDouble("de") : Double.NaN; prog = t.getDouble("prog"); fill = t.getDouble("fill");
        measured = t.getBoolean("meas"); fr = t.getBoolean("fr");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (uptake(50, 4.5) != 0) bad.add("dye should not strike under 60 C");
        if (uptake(98, 4.5) < uptake(98, 7) * 3) bad.add("acid should speed the uptake");
        // a textbook cycle (1 C/min to 98 C, pH 4.5, 45 min hold) exhausts over 95 %: on shade
        double exh = 0, t = 20;
        while (t < 98) { exh = Math.min(1, exh + uptake(t, 4.5) * (1 - exh)); t += 1; }
        for (int i = 0; i < 45; i++) exh = Math.min(1, exh + uptake(98, 4.5) * (1 - exh));
        if (exh < 0.95) bad.add(String.format(Locale.ROOT, "textbook cycle exhausts only %.0f %%", exh * 100));
        if (deltaE(exh, 1) > 1) bad.add(String.format(Locale.ROOT, "textbook cycle ΔE %.2f", deltaE(exh, 1)));
        // neutral bath: badly off shade
        double e2 = 0; t = 20;
        while (t < 98) { e2 = Math.min(1, e2 + uptake(t, 7) * (1 - e2)); t += 1; }
        for (int i = 0; i < 45; i++) e2 = Math.min(1, e2 + uptake(98, 7) * (1 - e2));
        if (deltaE(e2, 1) <= 1) bad.add("a neutral bath should come out pale");
        // the steam PID holds 98 C
        Pid pid = new Pid(); double temp = 20, sp = 20;
        for (int i = 0; i < 200; i++) { sp = Math.min(98, sp + 1); double u = pid.step(temp - 20, sp - 20, 6, 20, 0, 1); temp += (u / 100 * 4.5 - (temp - 20) * 0.006) / 2.0; }
        if (Math.abs(temp - 98) > 2) bad.add(String.format(Locale.ROOT, "steam loop: 98 C target, %.1f C", temp));
        return bad;
    }
}
