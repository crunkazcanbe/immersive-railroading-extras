package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Sawmill + Panel Saw Line (batch 10 #1), 480 V 3φ.
 * <ul>
 *   <li>LOG CARRIAGE dogs the log and the HEADRIG band saw breaks it down: pattern LIVE / GRADE / QUARTER (yield vs
 *   figure), feed 20-80 m/min, blade kerf 1.6 / 2.1 / 3.0 mm and strain LOW / NORM / HIGH. Cut deviation (washboard,
 *   snaking) d = 0.15·(feed/20)^1.5·(0.6 + 1.6·wear)·hardness / (strain · stiffness(kerf)) mm - over 1 mm is grade B,
 *   over 2.5 mm reject. Kerf + slabs go to the sawdust silo. Saw motor load P = 30 + 1.2·feed·hardness·kerf/2.1 kW;
 *   over 150 kW the overload trips it. Blade wear past 100 % (or a hard abuse) snaps the band.</li>
 *   <li>EDGER: TIGHT (no wane, one board less) / NORMAL / FULL WIDTH (more boards, wane).</li>
 *   <li>PLANER (S4S): cutterhead 6000 rpm x 4 knives; knife marks per inch KMPI = 24000 / feed(in/min) - 20+ is a
 *   furniture finish, under 15 is ribbed; deep cuts with dull knives tear out.</li>
 *   <li>HOT PRESS (plywood: 3 lumber veneers + glue; MDF: 16 sawdust + resin): platen temperature heats to the
 *   setpoint; glue cure 1 - e^(-t/τ), τ = 60·2^((120-T)/10) s - under 0.9 delaminates. MDF density from press
 *   pressure (600 / 720 / 820 kg/m³; spec 600-800).</li>
 *   <li>PANEL SAW cuts sheets to size; without the scoring blade the bottom face chips.</li>
 * </ul>
 */
public class TileSawmill extends F10Tile {
    static final String[] RCP = {"LUMBER", "BOARDS", "PLYWOOD", "MDF"};
    static final String[] ST = {"CARRIAGE", "HEADRIG", "EDGER", "PLANER", "HOT PRESS", "PANEL SAW"};
    static final String[] PAT = {"LIVE", "GRADE", "QUARTER"};
    static final double[] PAT_YIELD = {0.62, 0.58, 0.50}, PAT_Q = {0, 5, 15};
    static final int[] FEED = {20, 40, 60, 80};
    static final double[] TENS = {0.7, 1.0, 1.25};
    static final String[] TENS_N = {"LOW", "NORM", "HIGH"};
    static final double[] KERF = {1.6, 2.1, 3.0};
    static final String[] EDGE = {"TIGHT", "NORMAL", "FULL"};
    static final int[] PFEED = {10, 20, 30, 40};
    static final double[] CUT = {0.8, 1.6, 2.4};
    static final int[] PTEMP = {100, 120, 140}, PTIME = {2, 4, 6, 8};
    static final String[] MDFP = {"LOW", "MED", "HIGH"};
    static final int[] MDF_DENS = {600, 720, 820};
    /** relative hardness: oak, spruce, birch, jungle, acacia, dark oak */
    static final double[] HARD = {1.2, 0.7, 1.0, 0.9, 1.3, 1.25};
    static final double MOTOR_KW = 150, SILO_MAX = 512;

    // ---- saved ----
    double blade, knives, silo, pressT = 20;
    boolean broken, tripped;
    int boards, logs;
    // ---- live ----
    double lastDev, lastKw, lastKmpi;
    final Trend tDev = new Trend(240), tPress = new Trend(240);

    public TileSawmill() {
        super(new Supply(Elec.Level.AC480), new String[]{"Log deck (any logs)", "Lumber rack + sawdust hopper", "Glue + resin bin (slime balls)", "Finished lumber + sheet stock"},
                new int[]{18, 18, 9, 27}, new boolean[]{true, true, true});
        for (String[] d : new String[][]{{"s_pat", "1"}, {"s_feed", "1"}, {"s_tens", "1"}, {"s_blade", "1"}, {"s_edge", "1"}, {"s_pfeed", "1"}, {"s_cut", "1"}, {"s_ptemp", "1"}, {"s_ptime", "1"}, {"s_mdfp", "1"}, {"k_score", "1"}, {"k_dust", "1"}, {"s_qty", "2"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? log(s) : k == 1 ? ItemPfPart.fam(s, "Lumber") || sawdust(s) : k == 2 && glue(s); }

    static boolean log(ItemStack s) { return ore(s, "logWood"); }
    static boolean glue(ItemStack s) { return s.getItem() == Items.SLIME_BALL || ore(s, "slimeball", "itemResin", "glue"); }
    static boolean sawdust(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.SAWDUST || ore(s, "dustWood", "pulpWood"); }

    /** species index of a log (vanilla log / log2; any other mod's log saws as oak) */
    static int species(ItemStack s) {
        Block b = Block.getBlockFromItem(s.getItem());
        if (b == Blocks.LOG) return s.getMetadata() & 3;
        if (b == Blocks.LOG2) return 4 + (s.getMetadata() & 1);
        return 0;
    }

    // ---- physics (static: the self-test runs it) ----------------------------------------------------------------------
    /** band saw stiffness from kerf: thicker band = stiffer */
    static double stiff(double kerf) { return 0.6 + 0.2 * kerf; }
    /** cut deviation in mm */
    static double deviation(int feed, double wear, double hard, double tens, double kerf) { return 0.15 * Math.pow(feed / 20.0, 1.5) * (0.6 + 1.6 * wear) * hard / (tens * stiff(kerf)); }
    static double sawKw(int feed, double hard, double kerf) { return 30 + 1.2 * feed * hard * kerf / 2.1; }
    /** boards from a log of diameter d cm: a 45 cm log in a GRADE pattern gives 6, kerf costs boards */
    static int lumberOut(double d, double yield, double kerf, int edge) {
        double n = 6 * Math.pow(d / 45, 2) * yield / 0.58 * (1 - (kerf - 2.1) * 0.08);
        return (int) Math.max(1, Math.round(n) + (edge == 0 ? -1 : edge == 2 ? 1 : 0));
    }
    /** sawdust units from the kerf and slabs of one log */
    static double sawdustOf(double d, double kerf, double yield) { return Math.pow(d / 45, 2) * (6 * kerf / 2.1 + 10 * (1 - yield)); }
    static double kmpi(int feedMpm) { return 24000 / (feedMpm * 39.37); }
    static double tau(double T) { return 60 * Math.pow(2, (120 - T) / 10); }
    static double cure(double T, double sec) { return 1 - Math.exp(-sec / tau(T)); }
    static String grade(double q, double dev) { return dev > 2.5 ? "" : F10Tile.grade(q); }

    // ---- the line ------------------------------------------------------------------------------------------------------
    @Override protected String[] recipes() { return RCP; }
    @Override protected String[] stations() { return ST; }
    @Override protected double speedup() { return F10aConfig.speedup; }
    @Override protected String title() { return "Sawmill"; }
    @Override protected double maxKw() { return 200; }
    @Override protected String halted() { return broken ? "BAND SAW BLADE BROKEN - BLADE CHANGE" : tripped ? "SAW MOTOR OVERLOAD TRIPPED - MOTOR RESET" : ""; }

    @Override protected String startCheck(int r) {
        if ((r == 2 || r == 3) && ctl.get("k_heat") != 1) return "Press platens cold - PRESS HEAT key ON first";
        return null;
    }

    @Override
    protected Piece load(int r) {
        Piece p = new Piece();
        switch (r) {
            case 0 -> {
                ItemStack s = take(0, TileSawmill::log, 1);
                if (s.isEmpty()) { starve = "no logs on the log deck"; return null; }
                int sp = species(s);
                p.v("sp", sp); p.v("d", 30 + world.rand.nextInt(31)); p.v("q", 100);
                logs++;
            }
            case 1 -> {
                ItemStack s = take(1, x -> ItemPfPart.fam(x, "Lumber"), 1);
                if (s.isEmpty()) { starve = "no lumber in the lumber rack (saw some LUMBER first)"; return null; }
                p.v("q", "A".equals(ItemPfPart.grade(s)) ? 90 : 70); p.v("sp", ItemPfPart.of(s).meta - ItemPfPart.LUMBER);
            }
            case 2 -> {
                if (count(1, x -> ItemPfPart.fam(x, "Lumber")) < 3) { starve = "plywood needs 3 lumber (veneer) in the lumber rack"; return null; }
                if (count(2, TileSawmill::glue) < 1) { starve = "no glue (slime ball) in the glue bin"; return null; }
                take(1, x -> ItemPfPart.fam(x, "Lumber"), 3); take(2, TileSawmill::glue, 1);
                p.v("q", 85);
            }
            default -> {
                double have = silo + count(1, TileSawmill::sawdust);
                if (have < 16) { starve = String.format(Locale.ROOT, "MDF needs 16 sawdust (silo %.0f + hopper %d)", silo, count(1, TileSawmill::sawdust)); return null; }
                if (count(2, TileSawmill::glue) < 1) { starve = "no resin (slime ball) in the glue bin"; return null; }
                double need = 16;
                double fromSilo = Math.min(silo, need); silo -= fromSilo; need -= fromSilo;
                if (need > 0) take(1, TileSawmill::sawdust, (int) Math.ceil(need));
                take(2, TileSawmill::glue, 1);
                p.v("q", 85);
            }
        }
        return p;
    }

    @Override
    protected double time(Piece p, int st) {
        int r = p.rcp;
        switch (st) {
            case 0: return r == 0 ? 8 : 0;
            case 1: return r == 0 ? 5 * 300.0 / FEED[ix("s_feed", 4)] + 6 : 0;
            case 2: return r == 0 ? 6 : 0;
            case 3: return r == 1 ? 3.0 * 60 / PFEED[ix("s_pfeed", 4)] + 4 : 0;
            case 4: return r >= 2 ? PTIME[ix("s_ptime", 4)] * 60 : 0;
            case 5: return r >= 2 ? 10 : 0;
            default: return 0;
        }
    }

    @Override protected boolean ready(int st) { return st != 4 || at(4) == null || at(4).rcp < 2 || pressT >= PTEMP[ix("s_ptemp", 3)] - 5; }

    @Override
    protected void done(Piece p, int st) {
        int r = p.rcp;
        if (st == 0 && r == 0) { PackSounds.play(world, pos, "machine.jack", 0.6f, 0.9f); note(fmt("Log dogged: %s D%.0f cm", ItemPfPart.WOODS[(int) p.v("sp")], p.v("d"))); }
        if (st == 1 && r == 0) headrig(p);
        if (st == 2 && r == 0) {
            int e = ix("s_edge", 3);
            p.v("q", p.v("q") + (e == 0 ? 8 : e == 2 ? -15 : 0));
            if (e == 2) p.s("note", "wane on the edges (FULL WIDTH edging)");
            PackSounds.play(world, pos, "machine.saw", 0.5f, 1.4f);
        }
        if (st == 3 && r == 1) planer(p);
        if (st == 4 && r >= 2) press(p);
        if (st == 5 && r >= 2) {
            if (ctl.get("k_score") != 1) { p.v("q", p.v("q") - 20); p.s("note", "chipped bottom face (scoring blade off)"); }
            PackSounds.play(world, pos, "machine.saw", 0.6f, 1.1f);
        }
        if (!p.bad && p.v("q") < 55) p.reject(p.s("note").isEmpty() ? fmt("quality %.0f", p.v("q")) : p.s("note"));
    }

    void headrig(Piece p) {
        int sp = (int) p.v("sp");
        double h = HARD[sp], kerf = KERF[ix("s_blade", 3)], tens = TENS[ix("s_tens", 3)];
        int feed = FEED[ix("s_feed", 4)];
        double dev = deviation(feed, blade, h, tens, kerf) * (1 + world.rand.nextGaussian() * 0.08);
        double kw = sawKw(feed, h, kerf);
        lastDev = dev; lastKw = kw;
        blade += 0.004 * h * feed / 40.0 * (ix("s_tens", 3) == 2 ? 1.5 : 1) * (kerf < 2 ? 1.3 : 1);
        int pat = ix("s_pat", 3);
        double yield = PAT_YIELD[pat];
        p.v("dev", dev);
        p.v("n", lumberOut(p.v("d"), yield, kerf, ix("s_edge", 3)));
        p.v("q", 100 - dev * 25 + PAT_Q[pat] - (blade > 0.8 ? 10 : 0));
        double dust = sawdustOf(p.v("d"), kerf, yield);
        if (ctl.get("k_dust") == 1) {
            silo += dust;
            if (silo > SILO_MAX) { int over = (int) (silo - SILO_MAX); silo = SILO_MAX; if (over > 0) spill(ItemMaterial.make(ItemMaterial.M.SAWDUST, Math.min(64, over))); }
        }
        if (dev > 2.5) p.reject(fmt("cut deviation %.1f mm (washboarding) - slow the feed, strain the blade, change it", dev));
        note(fmt("HEADRIG %s D%.0f: %s pattern, %d m/min, deviation %.2f mm, %.0f kW, %d boards", ItemPfPart.WOODS[sp], p.v("d"), PAT[pat], feed, dev, kw, (int) p.v("n")));
        PackSounds.play(world, pos, "machine.saw", 0.8f, 0.8f);
        if (kw > MOTOR_KW) {
            tripped = true;
            event(fmt("SAW MOTOR OVERLOAD %.0f kW (limit %.0f) - %s at %d m/min", kw, MOTOR_KW, ItemPfPart.WOODS[sp], feed));
        }
        if (F10aConfig.breakage && (blade >= 1.0 || dev > 3.5 && world.rand.nextDouble() < 0.3)) {
            broken = true;
            p.reject("BLADE SNAPPED in the cut");
            event(fmt("BAND SAW BLADE SNAPPED (wear %.0f %%, deviation %.1f mm)", blade * 100, dev));
            PackSounds.play(world, pos, "grid.arc_crack", 1.0f, 0.6f);
        }
    }

    void planer(Piece p) {
        int f = PFEED[ix("s_pfeed", 4)];
        double k = kmpi(f), cut = CUT[ix("s_cut", 3)];
        lastKmpi = k;
        knives += 0.003 * cut;
        double q = p.v("q") - (k < 15 ? 25 : k < 20 ? 10 : 0) - (knives > 0.8 ? 15 : 0);
        if (cut >= 2.4 && knives > 0.5 && world.rand.nextDouble() < 0.4) { q -= 30; p.s("note", "tear-out (deep cut, dull knives)"); }
        if (cut <= 0.8 && world.rand.nextDouble() < 0.3) { q -= 20; p.s("note", "skip planing - rough patches left (cut too light)"); }
        if (k < 15 && p.s("note").isEmpty()) p.s("note", fmt("ribbed surface %.0f KMPI", k));
        p.v("q", q);
        silo = Math.min(SILO_MAX, silo + (ctl.get("k_dust") == 1 ? cut * 1.5 : 0));
        PackSounds.play(world, pos, "machine.lathe", 0.5f, 1.6f);
    }

    void press(Piece p) {
        double T = pressT, sec = PTIME[ix("s_ptime", 4)] * 60;
        double c = cure(T, sec);
        p.v("cure", c);
        double q = p.v("q");
        if (c < 0.9) p.reject(fmt("DELAMINATED - glue cure %.0f %% (press %.0f °C, %d min)", c * 100, T, PTIME[ix("s_ptime", 4)]));
        if (p.rcp == 2 && T >= 140 && sec >= 360 && world.rand.nextDouble() < 0.4) { q -= 35; p.s("note", "steam blisters (too hot, too long)"); }
        if (p.rcp == 3) {
            int dens = MDF_DENS[ix("s_mdfp", 3)];
            p.v("dens", dens);
            if (dens < 650) { q -= 25; p.s("note", "soft edges - low density " + dens + " kg/m3"); }
            if (dens > 800) { q -= 30; p.s("note", "over-densified " + dens + " kg/m3 - brittle"); }
        }
        p.v("q", q);
        PackSounds.play(world, pos, "machine.press", 0.7f, 0.8f);
    }

    @Override
    protected boolean finish(Piece p) {
        String g = F10Tile.grade(p.v("q"));
        if (g.isEmpty()) g = "B";
        String line = wiredName();
        ItemStack out;
        switch (p.rcp) {
            case 0 -> out = ItemPfPart.make(ItemPfPart.LUMBER + (int) p.v("sp"), (int) p.v("n"), g, line);
            case 1 -> out = ItemPfPart.make(ItemPfPart.BOARD, 2, g, line);
            case 2 -> out = ItemPfPart.make(ItemPfPart.PLYWOOD, 3, g, line);
            default -> out = ItemPfPart.make(ItemPfPart.MDF, 2, g, line);
        }
        if (!room(out)) return false;
        give(out);
        boards += out.getCount();
        addResult(fmt("§a%d x %s §7grade %s · q %.0f%s", out.getCount(), ItemPfPart.of(out).label, g, p.v("q"), p.s("note").isEmpty() ? "" : " · " + p.s("note")));
        return true;
    }

    @Override protected void scrap(Piece p) { silo = Math.min(SILO_MAX, silo + 4); }

    @Override
    protected void process(double dt) {
        double set = ctl.get("k_heat") == 1 && live() ? PTEMP[ix("s_ptemp", 3)] : 20;
        pressT += (set - pressT) * (1 - Math.exp(-dt / (set > pressT ? 240.0 : 900.0)));
        tDev.add((float) lastDev);
        tPress.add((float) pressT);
    }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 8_000 + (ctl.get("k_dust") == 1 ? 15_000 : 0) + (ctl.get("k_heat") == 1 ? 30_000 : 0);
        Piece h = at(1), pl = at(3), ps = at(5);
        if (running() && h != null && h.rcp == 0) w += sawKw(FEED[ix("s_feed", 4)], HARD[(int) h.v("sp")], KERF[ix("s_blade", 3)]) * 1000;
        if (running() && pl != null && pl.rcp == 1) w += 22_000;
        if (running() && ps != null && ps.rcp >= 2) w += 11_000;
        kwNow = w / 1000;
        return w;
    }

    // ---- pushes ---------------------------------------------------------------------------------------------------------
    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zlog": return openStore(p, 0);
            case "zlum": return openStore(p, 1);
            case "zglue": return openStore(p, 2);
            case "zout": return openStore(p, 3);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push2(String id, EntityPlayer p) {
        switch (id) {
            case "bladechg": {
                if (running()) return "§cSTOP the line before changing the band";
                blade = 0; broken = false;
                event("BAND SAW BLADE CHANGED (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.air_tool", 0.6f, 1.0f);
                return "§aNew band fitted and strained";
            }
            case "knifechg": {
                if (running()) return "§cSTOP the line before changing the planer knives";
                knives = 0;
                event("PLANER KNIVES CHANGED (" + who(p) + ")");
                return "§aNew planer knives set";
            }
            case "mreset": {
                if (!tripped) return "§7The saw motor is not tripped";
                tripped = false;
                event("SAW MOTOR OVERLOAD RESET (" + who(p) + ")");
                return "§aMotor overload reset - slow the feed";
            }
            case "silodump": {
                int n = (int) Math.min(64, silo);
                if (n <= 0) return "§7The sawdust silo is empty";
                if (!give(ItemMaterial.make(ItemMaterial.M.SAWDUST, n))) return "§cNo room in the output for the sawdust";
                silo -= n;
                return "§a" + n + " sawdust bagged off the silo (fuel or MDF)";
            }
            default: return null;
        }
    }

    // ---- panel ------------------------------------------------------------------------------------------------------------
    @Override
    protected void panel2(boolean on) {
        Piece h = at(1);
        put("headl", on && h != null && h.rcp == 0 && h.t > 0); put("carl", on && at(0) != null); put("edgl", on && at(2) != null && at(2).rcp == 0);
        put("planl", on && at(3) != null && at(3).rcp == 1); put("pressl", on && at(4) != null && at(4).rcp >= 2); put("psawl", on && at(5) != null && at(5).rcp >= 2);
        put("bladel", on && blade > 0.8); put("brokl", powered() && broken); put("ovl", powered() && tripped); put("dustl", on && ctl.get("k_dust") == 1);
        put("heatl", on && ctl.get("k_heat") == 1); put("hotl", on && pressT >= PTEMP[ix("s_ptemp", 3)] - 5); put("scorel", on && ctl.get("k_score") == 1);
        put("silol", on && silo >= SILO_MAX * 0.9);
        put("g_blade", pct(blade, 1)); put("g_knife", pct(knives, 1)); put("g_dev", pct(lastDev, 3)); put("g_press", pct(pressT, 160)); put("g_silo", pct(silo, SILO_MAX));
        put("g_feed", pct(FEED[ix("s_feed", 4)], 80));
        text("d_boards", "BOARDS " + boards);
        text("d_saw", fmt("BAND %dM %.1fMM %s", FEED[ix("s_feed", 4)], KERF[ix("s_blade", 3)], TENS_N[ix("s_tens", 3)]));
        text("d_log", h != null && h.rcp == 0 ? fmt("LOG %s D%.0f", ItemPfPart.WOODS[(int) h.v("sp")].toUpperCase(Locale.ROOT), h.v("d")) : "LOGS " + count(0, TileSawmill::log));
        text("d_dev", fmt("DEV %.2fMM %.0fKW", lastDev, lastKw));
        text("d_plan", fmt("PLANER %.0f KMPI", kmpi(PFEED[ix("s_pfeed", 4)])));
        text("d_press", fmt("PRESS %.0f/%dC %dMIN", pressT, PTEMP[ix("s_ptemp", 3)], PTIME[ix("s_ptime", 4)]));
        text("d_silo", fmt("SAWDUST %.0f", silo));
        text("d_msg", broken ? "BLADE BROKEN" : tripped ? "MOTOR TRIPPED" : !starve.isEmpty() && jobOn ? "STARVED" : results.isEmpty() ? "READY " + RCP[rcp()] : results.get(0).replaceAll("§.", "").split(" ·")[0]);
    }

    @Override
    protected void alarms2(boolean on) {
        fault("broken", powered() && broken, AlarmManager.Sev.MAJOR, "SAWMILL BAND SAW BLADE BROKEN at " + tag() + " - BLADE CHANGE");
        fault("trip", powered() && tripped, AlarmManager.Sev.MAJOR, "SAWMILL SAW MOTOR OVERLOAD at " + tag() + " - slow the feed, MOTOR RESET");
        alarm("blade", on && blade > 0.8 && !broken, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, fmt("SAWMILL BLADE WORN %.0f %% at %s - change it before it snaps", blade * 100, tag()));
        alarm("knife", on && knives > 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SAWMILL PLANER KNIVES DULL at " + tag());
        alarm("dust", on && running() && ctl.get("k_dust") != 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SAWMILL running with DUST EXTRACTION OFF at " + tag() + " - fire and health hazard");
        alarm("silo", on && silo >= SILO_MAX, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SAWMILL SAWDUST SILO FULL at " + tag() + " - bag it off (SILO DUMP) or make MDF");
    }

    // ---- screens ----------------------------------------------------------------------------------------------------------
    @Override protected String[] tabs() { return new String[]{"OVERVIEW", "HEADRIG", "PLANER + PRESS", "QUALITY"}; }

    @Override
    protected void page(Pg s, int page) {
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                s.pen("DEVIATION mm", 0xFF6040, 0, 4, 1.0, tDev.get()).pen("LOAD kW", 0x60C0FF, 0, 200, MOTOR_KW, tKw.get()).span("last 4 min");
                int feed = FEED[ix("s_feed", 4)];
                double kerf = KERF[ix("s_blade", 3)], tens = TENS[ix("s_tens", 3)];
                s.line(fmt("§7Pattern §f%s §7(yield %.0f %%, figure +%.0f) · feed §f%d m/min §7· kerf §f%.1f mm §7· strain §f%s", PAT[ix("s_pat", 3)], PAT_YIELD[ix("s_pat", 3)] * 100, PAT_Q[ix("s_pat", 3)], feed, kerf, TENS_N[ix("s_tens", 3)]));
                s.line(fmt("§7Blade wear §f%.0f %% §7· saw motor limit §f%.0f kW §7· sawdust silo §f%.0f / %.0f", blade * 100, MOTOR_KW, silo, SILO_MAX));
                s.line("§7Predicted at this setting (deviation mm / motor kW):");
                for (int i = 0; i < ItemPfPart.WOODS.length; i++)
                    s.line(fmt("  §f%-8s §7%.2f mm · %.0f kW%s", ItemPfPart.WOODS[i], deviation(feed, blade, HARD[i], tens, kerf), sawKw(feed, HARD[i], kerf), sawKw(feed, HARD[i], kerf) > MOTOR_KW ? " §cOVERLOAD" : deviation(feed, blade, HARD[i], tens, kerf) > 1 ? " §6grade B" : ""));
                s.bar("BLADE", blade, 1, blade > 0.8 ? R : G, f0(blade * 100) + " %");
                s.bar("LAST DEV", lastDev, 3, lastDev > 1 ? A : G, f2(lastDev) + " mm");
                s.button("s_pat", PAT[ix("s_pat", 3)], Pg.PURPLE).button("s_feed", feed + " M/MIN", Pg.PURPLE).button("s_blade", "KERF " + kerf, Pg.PURPLE).button("s_tens", "STRAIN " + TENS_N[ix("s_tens", 3)], Pg.PURPLE)
                        .button("s_edge", "EDGE " + EDGE[ix("s_edge", 3)], Pg.PURPLE).button("bladechg", "BLADE CHANGE", broken ? Pg.RED : Pg.GREY).button("mreset", "MOTOR RESET", tripped ? Pg.RED : Pg.GREY)
                        .button("k_dust", "DUST EXTRACT", ctl.get("k_dust") == 1 ? Pg.GREEN : Pg.GREY).button("silodump", "SILO DUMP", Pg.AMBER);
            }
            case 2 -> {
                s.pen("PLATEN °C", 0xFF8030, 0, 160, PTEMP[ix("s_ptemp", 3)], tPress.get()).span("last 4 min");
                int pf = PFEED[ix("s_pfeed", 4)];
                s.line(fmt("§7Planer: §f%d m/min §7→ §f%.0f KMPI §7(20+ furniture, <15 ribbed) · cut §f%.1f mm §7· knives §f%.0f %%", pf, kmpi(pf), CUT[ix("s_cut", 3)], knives * 100));
                double T = PTEMP[ix("s_ptemp", 3)];
                s.line(fmt("§7Hot press: set §f%.0f °C §7now §f%.0f °C §7· τ = %.0f s · %d min → cure §f%.1f %% §7(need 90)", T, pressT, tau(T), PTIME[ix("s_ptime", 4)], cure(T, PTIME[ix("s_ptime", 4)] * 60) * 100));
                s.line(fmt("§7MDF pressure §f%s §7→ density §f%d kg/m³ §7(spec 600-800) · scoring blade %s", MDFP[ix("s_mdfp", 3)], MDF_DENS[ix("s_mdfp", 3)], ctl.get("k_score") == 1 ? "§aON" : "§cOFF"));
                s.bar("KNIVES", knives, 1, knives > 0.8 ? R : G, f0(knives * 100) + " %");
                s.bar("PLATEN", pressT, 160, pressT >= T - 5 ? G : A, f0(pressT) + " °C");
                s.button("s_pfeed", pf + " M/MIN", Pg.PURPLE).button("s_cut", "CUT " + CUT[ix("s_cut", 3)], Pg.PURPLE).button("knifechg", "KNIFE CHANGE", Pg.GREY)
                        .button("k_heat", "PRESS HEAT", ctl.get("k_heat") == 1 ? Pg.GREEN : Pg.GREY).button("s_ptemp", PTEMP[ix("s_ptemp", 3)] + " °C", Pg.PURPLE).button("s_ptime", PTIME[ix("s_ptime", 4)] + " MIN", Pg.PURPLE)
                        .button("s_mdfp", "MDF " + MDFP[ix("s_mdfp", 3)], Pg.PURPLE).button("k_score", "SCORING", ctl.get("k_score") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 3 -> {
                s.line(fmt("§7Logs sawn §f%d §7· boards + sheets made §f%d §7· good pieces §a%d §7· rejected §c%d", logs, boards, made, rejected));
                for (String r : results) s.line(r);
                s.button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            default -> {
                mimicLine(s, 6, new String[]{"CARRIAGE", "HEADRIG", "EDGER", "PLANER", "PRESS", "PANEL SAW"}, new String[]{"zlog", "bladechg", "s_edge", "knifechg", "k_heat", "k_score"},
                        new int[]{0x8A6A30, 0xD0A020, 0xC08040, 0x6090C0, 0xC05020, 0xA06030});
                s.box(4, 28, 18, 10, 0x8A6A30, "LOG DECK/" + count(0, TileSawmill::log), "zlog");
                s.box(26, 28, 18, 10, 0x9A8050, "LUMBER RACK/" + count(1, x -> ItemPfPart.fam(x, "Lumber")), "zlum");
                s.box(48, 28, 14, 10, silo >= SILO_MAX ? 0xC03020 : 0x7A6A50, "SAWDUST/" + f0(silo), "silodump");
                s.box(66, 28, 12, 10, 0x40A060, "GLUE/" + count(2, TileSawmill::glue), "zglue");
                s.box(82, 28, 14, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + boards, "zout");
                s.bar("BLADE", blade, 1, blade > 0.8 ? R : G, f0(blade * 100) + " %" + (broken ? " BROKEN" : ""));
                s.bar("LOAD", kwNow, 200, kwNow > MOTOR_KW ? R : G, f0(kwNow) + " kW");
                s.bar("PLATEN", pressT, 160, G, f0(pressT) + " °C");
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_rcp", RCP[rcp()], Pg.PURPLE).button("s_qty", "QTY " + QTY[ix("s_qty", QTY.length)], Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
    }

    @Override
    protected void store2(NBTTagCompound t) {
        t.setDouble("blade", blade); t.setDouble("knives", knives); t.setDouble("silo", silo); t.setDouble("pressT", pressT);
        t.setBoolean("broken", broken); t.setBoolean("tripped", tripped); t.setInteger("boards", boards); t.setInteger("logs", logs);
    }

    @Override
    protected void restore2(NBTTagCompound t) {
        blade = t.getDouble("blade"); knives = t.getDouble("knives"); silo = t.getDouble("silo"); pressT = t.hasKey("pressT") ? t.getDouble("pressT") : 20;
        broken = t.getBoolean("broken"); tripped = t.getBoolean("tripped"); boards = t.getInteger("boards"); logs = t.getInteger("logs");
    }

    // ---- self-test --------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // a sharp, normally strained 2.1 mm band in oak at 40 m/min cuts inside 1 mm; at 80 m/min with a worn blade it washboards
        double d1 = deviation(40, 0, HARD[0], 1.0, 2.1), d2 = deviation(80, 0.9, HARD[0], 1.0, 2.1);
        if (d1 >= 1.0) bad.add(fmt("oak 40 m/min sharp: %.2f mm, want < 1", d1));
        if (d2 <= 2.5) bad.add(fmt("oak 80 m/min worn: %.2f mm, want > 2.5", d2));
        if (deviation(40, 0, 1, 1.25, 2.1) >= deviation(40, 0, 1, 0.7, 2.1)) bad.add("more strain does not cut straighter");
        if (deviation(40, 0, 1, 1, 1.6) <= deviation(40, 0, 1, 1, 3.0)) bad.add("a thin band is not more flexible");
        // motor: spruce at 80 m/min fine, acacia at 80 m/min heavy kerf overloads
        if (sawKw(80, HARD[1], 2.1) > MOTOR_KW) bad.add("spruce at 80 m/min trips the motor");
        if (sawKw(80, HARD[4], 3.0) <= MOTOR_KW) bad.add("acacia at 80 m/min with a 3 mm band should overload");
        // yield: a 45 cm log gives 6 in GRADE pattern, QUARTER gives fewer, thin kerf gives at least as many
        if (lumberOut(45, PAT_YIELD[1], 2.1, 1) != 6) bad.add("45 cm GRADE log -> " + lumberOut(45, PAT_YIELD[1], 2.1, 1));
        if (lumberOut(45, PAT_YIELD[2], 2.1, 1) >= lumberOut(45, PAT_YIELD[0], 2.1, 1)) bad.add("quarter sawing should yield less than live sawing");
        if (lumberOut(45, PAT_YIELD[1], 1.6, 1) < lumberOut(45, PAT_YIELD[1], 3.0, 1)) bad.add("thin kerf yields less");
        if (sawdustOf(45, 3.0, 0.58) <= sawdustOf(45, 1.6, 0.58)) bad.add("a heavier kerf makes no more sawdust");
        // planer: 20 m/min is a furniture finish, 40 is ribbed
        if (kmpi(20) < 20 || kmpi(40) >= 20) bad.add(fmt("KMPI %.1f / %.1f", kmpi(20), kmpi(40)));
        // press: 120 °C 4 min cures, 100 °C 2 min delaminates
        if (cure(120, 240) < 0.9) bad.add(fmt("120 °C 4 min cure %.2f", cure(120, 240)));
        if (cure(100, 120) >= 0.9) bad.add(fmt("100 °C 2 min should under-cure (%.2f)", cure(100, 120)));
        if (Math.abs(tau(120) - 60) > 1e-9) bad.add("τ(120 °C) = 60 s");
        if (!grade(90, 3).isEmpty() || !grade(90, 0.5).equals("A")) bad.add("deviation reject band");
        return bad;
    }
}
