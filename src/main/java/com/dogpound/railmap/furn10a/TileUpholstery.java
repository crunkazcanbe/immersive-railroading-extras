package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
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
 * Upholstery + Foam Shop (batch 10 #4), 240 V.
 * <ul>
 *   <li>FOAM POUR: polyol (slime) + isocyanate (gunpowder) at an isocyanate INDEX 90-110 (100-105 ideal: under is soft
 *   and tacky, 90 never cures, over is brittle, 110 scorches) into a mould at 25 / 40 / 55 °C.</li>
 *   <li>CURE RACK: demould at 5 / 10 / 20 min; the foam needs t = 12·2^((25 - T)/15) min (12 min at 25 °C, 6 at 40,
 *   3 at 55) - demoulded early it splits and collapses.</li>
 *   <li>COILER (mattresses): Bonnell coils from iron wire 12.5-15 gauge; spring rate k ∝ d⁴ (thicker = firmer);
 *   without the stress-relief oven the coils take a set.</li>
 *   <li>CUT TABLE: wool (any of 16 colours, by the fabric selector) or leather; MANUAL marker (slow, wastes a third)
 *   or NESTED (fast, tight); knife wear.</li>
 *   <li>SEWING: stitch 2.0-4.0 mm (2.5-3.5 upholstery; 2.0 perforates leather, 4.0 seams are weak), thread tension
 *   LOW (loops) / NORM / HIGH (puckers, breaks thread), needle wear, a leather needle for leather.</li>
 *   <li>STUFF + CLOSE: SOFT / MEDIUM / FIRM fill; a mattress's coil firmness should match its fill.</li>
 * </ul>
 */
public class TileUpholstery extends F10Tile {
    static final String[] RCP = {"FOAM", "CUSHION", "MATTRESS"};
    static final String[] ST = {"FOAM POUR", "CURE RACK", "COILER", "CUT TABLE", "SEWING", "STUFF + CLOSE"};
    static final int[] INDEX = {90, 95, 100, 105, 110}, MTEMP = {25, 40, 55}, DEMOULD = {5, 10, 20};
    static final double[] GAUGE = {12.5, 13, 14, 15};
    static final double[] WIRE_MM = {2.5, 2.3, 2.0, 1.8};
    static final String[] NEST = {"MANUAL", "NESTED"}, TENS = {"LOW", "NORM", "HIGH"}, FILL = {"SOFT", "MEDIUM", "FIRM"};
    static final double[] STITCH = {2.0, 2.5, 3.0, 3.5, 4.0};

    // ---- saved ----
    double knife, needle, mouldT = 20;
    int foams, cushions, mattresses;
    // ---- live ----
    double lastK;
    final Trend tMould = new Trend(240);

    public TileUpholstery() {
        super(new Supply(Elec.Level.AC240), new String[]{"Foam chemicals (slime = polyol, gunpowder = MDI)", "Fabric (wool, leather) + thread (string)", "Spring wire (iron) + foam blocks", "Cushions, mattresses, foam"},
                new int[]{18, 27, 18, 27}, new boolean[]{true, true, true});
        for (String[] d : new String[][]{{"s_index", "2"}, {"s_mtemp", "1"}, {"s_demould", "1"}, {"s_gauge", "1"}, {"s_nest", "1"}, {"s_stitch", "2"}, {"s_tens", "1"}, {"s_fill", "1"}, {"k_relief", "1"}, {"s_qty", "2"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) {
        return k == 0 ? polyol(s) || mdi(s) : k == 1 ? wool(s) >= 0 || s.getItem() == Items.LEATHER || thread(s) : k == 2 && (iron(s) || ItemPfPart.fam(s, "Foam"));
    }

    static boolean polyol(ItemStack s) { return s.getItem() == Items.SLIME_BALL || ore(s, "slimeball", "itemRubber"); }
    static boolean mdi(ItemStack s) { return s.getItem() == Items.GUNPOWDER || ore(s, "dustSulfur", "dustSaltpeter"); }
    static boolean thread(ItemStack s) { return s.getItem() == Items.STRING || ore(s, "string"); }
    static boolean iron(ItemStack s) { return ore(s, "ingotIron"); }
    /** wool colour 0-15, -1 = not wool */
    static int wool(ItemStack s) { return !s.isEmpty() && Block.getBlockFromItem(s.getItem()) == Blocks.WOOL ? s.getMetadata() & 15 : -1; }

    // ---- physics -------------------------------------------------------------------------------------------------------------
    static double foamQ(int index) { return index <= 90 ? 0 : index < 100 ? 100 - (100 - index) * 4 : index <= 105 ? 100 : 100 - (index - 105) * 6; }
    static double demouldMin(double T) { return 12 * Math.pow(2, (25 - T) / 15); }
    /** relative Bonnell spring rate (14 gauge = 1) */
    static double springRate(double wireMm) { return Math.pow(wireMm / 2.0, 4); }
    static int firmness(double rate) { return rate < 0.8 ? 0 : rate < 1.6 ? 1 : 2; }
    static double seamQ(double stitch, int tens, boolean leather) {
        double q = 100;
        if (stitch < 2.5) q -= leather ? 30 : 5;
        if (stitch > 3.5) q -= 15;
        if (tens == 0) q -= 15;
        if (tens == 2) q -= 10;
        return q;
    }

    @Override protected String[] recipes() { return RCP; }
    @Override protected String[] stations() { return ST; }
    @Override protected double speedup() { return F10aConfig.speedup; }
    @Override protected String title() { return "Upholstery Shop"; }
    @Override protected double maxKw() { return 20; }
    int fabric() { return ix("s_fab", ItemPfPart.FABRICS.length); }

    @Override
    protected Piece load(int r) {
        Piece p = new Piece();
        p.v("q", 100);
        switch (r) {
            case 0 -> {
                if (count(0, TileUpholstery::polyol) < 1 || count(0, TileUpholstery::mdi) < 1) { starve = "a foam pour needs polyol (slime ball) + isocyanate (gunpowder)"; return null; }
                take(0, TileUpholstery::polyol, 1); take(0, TileUpholstery::mdi, 1);
            }
            case 1 -> {
                int f = fabric();
                if (count(2, s -> ItemPfPart.fam(s, "Foam")) < 1) { starve = "a cushion needs a foam block (pour FOAM first)"; return null; }
                if (!fabricOk(f, 1)) return null;
                take(2, s -> ItemPfPart.fam(s, "Foam"), 1);
                takeFabric(f, 1);
                p.v("fab", f);
            }
            default -> {
                if (count(2, TileUpholstery::iron) < 4) { starve = "a mattress needs 4 iron ingots of spring wire"; return null; }
                if (count(2, s -> ItemPfPart.fam(s, "Foam")) < 2) { starve = "a mattress needs 2 foam blocks"; return null; }
                int f = fabric() == 16 ? 0 : fabric();
                if (!fabricOk(f, 3)) return null;
                take(2, TileUpholstery::iron, 4); take(2, s -> ItemPfPart.fam(s, "Foam"), 2);
                takeFabric(f, 3);
                p.v("fab", f);
            }
        }
        return p;
    }

    boolean fabricOk(int f, int n) {
        if (count(1, TileUpholstery::thread) < 1) { starve = "no thread (string) for the sewing station"; return false; }
        int have = f == 16 ? count(1, s -> s.getItem() == Items.LEATHER) / 2 : count(1, s -> wool(s) == f);
        if (have < n) { starve = "not enough " + ItemPfPart.FABRICS[f] + (f == 16 ? " (2 leather each)" : " wool") + " for " + n; return false; }
        return true;
    }

    void takeFabric(int f, int n) {
        take(1, TileUpholstery::thread, 1);
        if (f == 16) take(1, s -> s.getItem() == Items.LEATHER, 2 * n); else take(1, s -> wool(s) == f, n);
        if (ix("s_nest", 2) == 0 && world.rand.nextInt(3) == 0) {                        // manual marking wastes fabric
            if (f == 16) take(1, s -> s.getItem() == Items.LEATHER, 1); else take(1, s -> wool(s) == f, 1);
            note("CUT: manual marking wasted a piece of " + ItemPfPart.FABRICS[f]);
        }
    }

    @Override
    protected double time(Piece p, int st) {
        int r = p.rcp;
        switch (st) {
            case 0: return r == 0 ? 20 : 0;
            case 1: return r == 0 ? DEMOULD[ix("s_demould", 3)] * 60 : 0;
            case 2: return r == 2 ? 60 + (ctl.get("k_relief") == 1 ? 40 : 0) : 0;
            case 3: return r >= 1 ? (ix("s_nest", 2) == 0 ? 40 : 15) * (r == 2 ? 2 : 1) : 0;
            case 4: return r >= 1 ? 30 * STITCH[2] / STITCH[ix("s_stitch", 5)] * (r == 2 ? 3 : 1) : 0;
            case 5: return r >= 1 ? (r == 2 ? 50 : 20) : 0;
            default: return 0;
        }
    }

    @Override
    protected void done(Piece p, int st) {
        int r = p.rcp;
        double q = p.v("q");
        boolean leather = (int) p.v("fab") == 16 && r != 0;
        switch (st) {
            case 0 -> {
                if (r != 0) return;
                int idx = INDEX[ix("s_index", 5)];
                q = foamQ(idx);
                p.v("idx", idx); p.v("mt", mouldT);
                if (idx <= 90) p.reject("index 90 - the foam never cured (tacky mess)");
                else if (idx < 100) p.s("note", "soft + tacky (index " + idx + ")");
                else if (idx > 105) p.s("note", "brittle" + (idx >= 110 ? ", scorched core" : "") + " (index " + idx + ")");
                PackSounds.play(world, pos, "machine.bubbles", 0.6f, 0.8f);
            }
            case 1 -> {
                if (r != 0) return;
                double need = demouldMin(p.v("mt")), got = DEMOULD[ix("s_demould", 3)];
                p.v("need", need);
                if (got < need) p.reject(fmt("demoulded at %d min, needed %.0f at %.0f °C - split and collapsed", (int) got, need, p.v("mt")));
                PackSounds.play(world, pos, "machine.clunk", 0.4f, 1.3f);
            }
            case 2 -> {
                if (r != 2) return;
                double rate = springRate(WIRE_MM[ix("s_gauge", 4)]);
                lastK = rate;
                p.v("k", rate);
                if (ctl.get("k_relief") != 1) { q -= 20; p.s("note", "coils took a set (no stress relief)"); }
                PackSounds.play(world, pos, "machine.press", 0.5f, 1.5f);
            }
            case 3 -> {
                if (r == 0) return;
                knife += 0.01;
                if (knife > 0.8) { q -= 12; p.s("note", "frayed cut edges (dull knife)"); }
                PackSounds.play(world, pos, "machine.saw", 0.3f, 1.9f);
            }
            case 4 -> {
                if (r == 0) return;
                double stitch = STITCH[ix("s_stitch", 5)];
                int tens = ix("s_tens", 3);
                q += seamQ(stitch, tens, leather) - 100;
                needle += leather ? (ctl.get("k_lneedle") == 1 ? 0.02 : 0.08) : 0.01;
                if (leather && ctl.get("k_lneedle") != 1) { q -= 15; p.s("note", "skipped stitches - leather sewn with a cloth needle"); }
                if (needle > 0.8) { q -= 15; p.s("note", "skipped stitches (worn needle)"); }
                if (tens == 2 && world.rand.nextDouble() < 0.2) { q -= 10; note("SEWING: thread broke (tension HIGH) - re-threaded"); }
                if (stitch < 2.5 && leather) p.s("note", "perforated leather (stitch too short)");
                else if (stitch > 3.5) p.s("note", "weak seams (stitch too long)");
                else if (tens == 0) p.s("note", "loose loops (tension LOW)");
                PackSounds.play(world, pos, "machine.servo", 0.5f, 2.0f);
            }
            case 5 -> {
                if (r == 0) return;
                int fill = ix("s_fill", 3);
                p.v("fill", fill);
                if (r == 2 && firmness(p.v("k")) != fill) { q -= 10; p.s("note", "fill " + FILL[fill] + " on " + FILL[firmness(p.v("k"))] + " coils - lumpy feel"); }
                PackSounds.play(world, pos, "machine.air_tool", 0.4f, 1.0f);
            }
            default -> {}
        }
        p.v("q", q);
        int last = r == 0 ? 1 : 5;
        if (st == last && !p.bad && q < 55) p.reject(p.s("note").isEmpty() ? fmt("quality %.0f", q) : p.s("note"));
    }

    @Override
    protected boolean finish(Piece p) {
        String g = F10Tile.grade(p.v("q"));
        if (g.isEmpty()) g = "B";
        ItemStack out;
        String note;
        switch (p.rcp) {
            case 0 -> { out = ItemPfPart.make(ItemPfPart.FOAM, 2, g, wiredName()); note = fmt("index %.0f, mould %.0f °C", p.v("idx"), p.v("mt")); }
            case 1 -> { out = ItemPfPart.make(ItemPfPart.CUSHION + (int) p.v("fab"), 1, g, wiredName()); note = FILL[(int) p.v("fill")] + " fill, " + STITCH[ix("s_stitch", 5)] + " mm stitch"; }
            default -> { out = ItemPfPart.make(ItemPfPart.MATTRESS, 1, g, wiredName()); note = fmt("%s gauge Bonnell, %s fill", GAUGE[ix("s_gauge", 4)], FILL[(int) p.v("fill")]); }
        }
        NBTTagCompound rec = ItemPfPart.rec(out);
        if (rec != null) rec.setString("note", note);
        if (!room(out)) return false;
        give(out);
        if (p.rcp == 0) foams += 2; else if (p.rcp == 1) cushions++; else mattresses++;
        addResult(fmt("§a%d x %s §7grade %s · q %.0f · %s%s", out.getCount(), ItemPfPart.of(out).label, g, p.v("q"), note, p.s("note").isEmpty() ? "" : " · " + p.s("note")));
        return true;
    }

    @Override
    protected void process(double dt) {
        double set = ctl.get("k_mheat") == 1 && live() ? MTEMP[ix("s_mtemp", 3)] : 20;
        mouldT += (set - mouldT) * (1 - Math.exp(-dt / (set > mouldT ? 180.0 : 600.0)));
        tMould.add((float) mouldT);
    }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 800 + (ctl.get("k_mheat") == 1 ? 4_000 : 0) + (ctl.get("k_vent") == 1 ? 1_100 : 0);
        if (running() && at(2) != null && at(2).rcp == 2) w += 7_500 + (ctl.get("k_relief") == 1 ? 3_000 : 0);
        if (running() && at(3) != null && at(3).rcp >= 1) w += 1_500;
        if (running() && at(4) != null && at(4).rcp >= 1) w += 550;
        if (running() && at(0) != null && at(0).rcp == 0) w += 2_200;
        kwNow = w / 1000;
        return w;
    }

    @Override protected String startCheck(int r) { return r == 0 && ctl.get("k_vent") != 1 ? "Isocyanate fume extraction off - VENT key ON before pouring foam" : null; }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zchem": return openStore(p, 0);
            case "zfab": return openStore(p, 1);
            case "zwire": return openStore(p, 2);
            case "zout": return openStore(p, 3);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push2(String id, EntityPlayer p) {
        switch (id) {
            case "knifechg": knife = 0; event("CUT TABLE KNIFE CHANGED (" + who(p) + ")"); return "§aNew blade in the cutter";
            case "needlechg": {
                if (running() && at(4) != null) return "§cThe sewing head is running - STOP first";
                needle = 0; event("SEWING NEEDLE CHANGED (" + who(p) + ")");
                return "§aNew needle threaded";
            }
            default: return null;
        }
    }

    @Override
    protected void panel2(boolean on) {
        for (int k = 0; k < ST.length; k++) { Piece x = at(k); put("st" + k, on && x != null && (x.t > 0 || x.fin)); }
        put("mheatl", on && ctl.get("k_mheat") == 1); put("ventl", on && ctl.get("k_vent") == 1); put("reliefl", on && ctl.get("k_relief") == 1); put("lneedl", on && ctl.get("k_lneedle") == 1);
        put("knifel", on && knife > 0.8); put("needlel", on && needle > 0.8);
        int idx = INDEX[ix("s_index", 5)];
        put("idxl", on && (idx < 100 || idx > 105));
        put("g_mould", pct(mouldT, 70)); put("g_index", pct(idx - 85, 30)); put("g_knife", pct(knife, 1)); put("g_needle", pct(needle, 1)); put("g_spring", pct(springRate(WIRE_MM[ix("s_gauge", 4)]), 2.5));
        put("g_stitch", pct(STITCH[ix("s_stitch", 5)], 5));
        int f = fabric();
        text("d_fab", ItemPfPart.FABRICS[f].toUpperCase(Locale.ROOT) + (f == 16 ? "" : " WOOL"));
        text("d_foam", fmt("INDEX %d MOULD %.0fC", idx, mouldT));
        text("d_cure", fmt("DEMOULD %d NEED %.0f", DEMOULD[ix("s_demould", 3)], demouldMin(mouldT)));
        text("d_sew", fmt("STITCH %.1f %s", STITCH[ix("s_stitch", 5)], TENS[ix("s_tens", 3)]));
        text("d_coil", fmt("COIL %.1fGA K%.2f", GAUGE[ix("s_gauge", 4)], springRate(WIRE_MM[ix("s_gauge", 4)])));
        text("d_made", fmt("F%d C%d M%d", foams, cushions, mattresses));
        text("d_msg", !starve.isEmpty() && jobOn ? "STARVED" : results.isEmpty() ? "READY " + RCP[rcp()] : results.get(0).replaceAll("§.", "").split(" ·")[0]);
    }

    @Override
    protected void alarms2(boolean on) {
        alarm("vent", on && at(0) != null && at(0).rcp == 0 && ctl.get("k_vent") != 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "FOAM LINE POURING WITHOUT FUME EXTRACTION at " + tag() + " - isocyanate exposure");
        alarm("needle", on && needle > 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SEWING NEEDLE WORN at " + tag() + " - NEEDLE CHANGE");
        alarm("knife", on && knife > 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CUT TABLE KNIFE DULL at " + tag());
    }

    @Override protected String[] tabs() { return new String[]{"OVERVIEW", "FOAM", "CUT + SEW", "MATTRESS"}; }

    @Override
    protected void page(Pg s, int page) {
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                s.pen("MOULD °C", 0xFF8030, 0, 70, MTEMP[ix("s_mtemp", 3)], tMould.get()).span("last 4 min");
                int idx = INDEX[ix("s_index", 5)];
                s.line(fmt("§7Index §f%d §7→ foam quality §f%.0f §7(100-105 ideal) · mould §f%.0f °C §7(set %d, heater %s§7)", idx, foamQ(idx), mouldT, MTEMP[ix("s_mtemp", 3)], ctl.get("k_mheat") == 1 ? "§aON" : "§7off"));
                s.line(fmt("§7Demould §f%d min §7· needed at %.0f °C: §f%.1f min%s §7· fume extraction %s", DEMOULD[ix("s_demould", 3)], mouldT, demouldMin(mouldT), DEMOULD[ix("s_demould", 3)] < demouldMin(mouldT) ? " §cTOO EARLY" : " §aok", ctl.get("k_vent") == 1 ? "§aON" : "§cOFF"));
                for (int t : MTEMP) s.line(fmt("  §f%d °C mould §7→ demould after %.1f min", t, demouldMin(t)));
                s.bar("MOULD", mouldT, 70, G, f0(mouldT) + " °C");
                s.button("s_index", "INDEX " + idx, Pg.PURPLE).button("k_mheat", "MOULD HEAT", ctl.get("k_mheat") == 1 ? Pg.GREEN : Pg.GREY).button("s_mtemp", MTEMP[ix("s_mtemp", 3)] + " °C", Pg.PURPLE)
                        .button("s_demould", "DEMOULD " + DEMOULD[ix("s_demould", 3)], Pg.PURPLE).button("k_vent", "VENT", ctl.get("k_vent") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 2 -> {
                int f = fabric();
                double stitch = STITCH[ix("s_stitch", 5)];
                s.line(fmt("§7Fabric §f%s §7(in the bin: %d) · marking §f%s §7· knife §f%.0f %%", ItemPfPart.FABRICS[f], f == 16 ? count(1, x -> x.getItem() == Items.LEATHER) : count(1, x -> wool(x) == f), NEST[ix("s_nest", 2)], knife * 100));
                s.line(fmt("§7Stitch §f%.1f mm §7(%.1f per cm) · tension §f%s §7· needle §f%.0f %% §7%s · seam score cloth §f%.0f §7leather §f%.0f", stitch, 10 / stitch, TENS[ix("s_tens", 3)], needle * 100,
                        ctl.get("k_lneedle") == 1 ? "leather needle" : "cloth needle", seamQ(stitch, ix("s_tens", 3), false), seamQ(stitch, ix("s_tens", 3), true)));
                s.line(fmt("§7Fill §f%s §7· thread %d · cushions made §f%d", FILL[ix("s_fill", 3)], count(1, TileUpholstery::thread), cushions));
                s.bar("KNIFE", knife, 1, knife > 0.8 ? R : G, f0(knife * 100) + " %");
                s.bar("NEEDLE", needle, 1, needle > 0.8 ? R : G, f0(needle * 100) + " %");
                s.button("s_fab", ItemPfPart.FABRICS[f].toUpperCase(Locale.ROOT), Pg.PURPLE).button("s_nest", NEST[ix("s_nest", 2)], Pg.PURPLE).button("knifechg", "KNIFE CHANGE", Pg.GREY)
                        .button("s_stitch", stitch + " MM", Pg.PURPLE).button("s_tens", "TENSION " + TENS[ix("s_tens", 3)], Pg.PURPLE).button("k_lneedle", "LEATHER NEEDLE", ctl.get("k_lneedle") == 1 ? Pg.GREEN : Pg.GREY)
                        .button("needlechg", "NEEDLE CHANGE", Pg.GREY).button("s_fill", FILL[ix("s_fill", 3)], Pg.PURPLE);
            }
            case 3 -> {
                s.line("§7Bonnell coil: spring rate k ∝ d⁴ (14 gauge = 1.00):");
                for (int i = 0; i < GAUGE.length; i++) s.line(fmt("  §f%.1f gauge %.1f mm §7k %.2f → %s", GAUGE[i], WIRE_MM[i], springRate(WIRE_MM[i]), FILL[firmness(springRate(WIRE_MM[i]))]));
                s.line(fmt("§7Stress-relief oven %s §7· mattresses made §f%d", ctl.get("k_relief") == 1 ? "§aON" : "§cOFF (coils take a set)", mattresses));
                for (String r : results) s.line(r);
                s.button("s_gauge", GAUGE[ix("s_gauge", 4)] + " GA", Pg.PURPLE).button("k_relief", "STRESS RELIEF", ctl.get("k_relief") == 1 ? Pg.GREEN : Pg.GREY).button("s_fill", FILL[ix("s_fill", 3)], Pg.PURPLE)
                        .button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            default -> {
                mimicLine(s, 6, new String[]{"POUR", "CURE", "COILER", "CUT", "SEW", "STUFF"}, new String[]{"s_index", "s_demould", "k_relief", "knifechg", "needlechg", "s_fill"},
                        new int[]{0xD0C060, 0xB0A050, 0x8090A0, 0xA06080, 0x6060C0, 0x60A060});
                s.box(4, 28, 20, 10, 0xC0B040, "CHEMICALS/" + count(0, x -> true), "zchem");
                s.box(28, 28, 20, 10, ItemPfPart.FABRIC_RGB[fabric()], "FABRIC/" + count(1, x -> true), "zfab");
                s.box(52, 28, 20, 10, 0x8090A0, "WIRE+FOAM/" + count(2, x -> true), "zwire");
                s.box(76, 28, 20, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "zout");
                s.bar("MOULD", mouldT, 70, G, f0(mouldT) + " °C");
                s.bar("NEEDLE", needle, 1, needle > 0.8 ? R : G, f0(needle * 100) + " %");
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_rcp", RCP[rcp()], Pg.PURPLE).button("s_fab", ItemPfPart.FABRICS[fabric()].toUpperCase(Locale.ROOT), Pg.PURPLE)
                        .button("s_qty", "QTY " + QTY[ix("s_qty", QTY.length)], Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
    }

    @Override
    protected void store2(NBTTagCompound t) {
        t.setDouble("knife", knife); t.setDouble("needle", needle); t.setDouble("mouldT", mouldT);
        t.setInteger("foams", foams); t.setInteger("cushions", cushions); t.setInteger("mattresses", mattresses);
    }

    @Override
    protected void restore2(NBTTagCompound t) {
        knife = t.getDouble("knife"); needle = t.getDouble("needle"); mouldT = t.hasKey("mouldT") ? t.getDouble("mouldT") : 20;
        foams = t.getInteger("foams"); cushions = t.getInteger("cushions"); mattresses = t.getInteger("mattresses");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (foamQ(100) != 100 || foamQ(105) != 100 || foamQ(90) != 0 || foamQ(95) >= 100 || foamQ(110) >= 100) bad.add("foam index curve");
        if (Math.abs(demouldMin(25) - 12) > 1e-9 || Math.abs(demouldMin(40) - 6) > 1e-9 || Math.abs(demouldMin(55) - 3) > 1e-9) bad.add("demould times 12 / 6 / 3 min");
        if (DEMOULD[1] < demouldMin(40)) bad.add("the default 10 min demould should be safe at 40 °C");
        if (Math.abs(springRate(2.0) - 1) > 1e-9 || springRate(2.5) <= springRate(1.8)) bad.add("spring rate d^4");
        if (firmness(springRate(2.5)) != 2 || firmness(springRate(1.8)) != 0 || firmness(springRate(2.0)) != 1) bad.add("coil firmness bands");
        if (seamQ(3.0, 1, true) != 100 || seamQ(2.0, 1, true) >= seamQ(2.0, 1, false) || seamQ(4.0, 1, false) >= 100) bad.add("seam quality");
        if (!ItemPfPart.FABRICS[14].equals("Red") || !ItemPfPart.FABRICS[16].equals("Leather")) bad.add("fabric colours must follow the wool metadata");
        return bad;
    }
}
