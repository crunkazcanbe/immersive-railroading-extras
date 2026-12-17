package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.*;
import java.util.function.Predicate;

/**
 * Stone Fabrication Shop (batch 10 #7): water-cooled bridge saw, CNC edge profiler, a 7-head line polisher and a 60°
 * gloss meter - countertop slabs for the furniture factory.
 * <ul>
 *   <li>BRIDGE SAW: blade temperature rises with the stone's hardness, the feed and the rpm and falls with the cooling
 *   water: T = 25 + 18·H·feed·(rpm/1400)·30/(flow+5). Over 120 °C the diamond segments glaze (a bad cut); dry it
 *   cracks the slab. Too fast a feed for the stone chips the edge. The segments wear with every cut - RETIP them
 *   (a diamond, or 4 flint). The slurry builds up in the recirculation tank - DESLUDGE it or the cooling suffers.</li>
 *   <li>EDGE PROFILER: EASED (1 pass), BEVEL (2), BULLNOSE (3), OGEE (4); a fast router feed on soft or deep profiles
 *   chips them.</li>
 *   <li>POLISHER: heads 50 · 100 · 200 · 400 · 800 · 1500 · 3000 grit. Polish UP TO the grit the finish wants, in
 *   sequence (SKIP a grit = scratches the next one cannot remove). High pressure is quicker but burns marble.</li>
 *   <li>GLOSS METER: gloss units at 60°: POLISHED wants 80+ GU (70+ grade B), HONED 10-25 GU. Butcher block is sanded
 *   and oiled (satin 15-40 GU).</li>
 * </ul>
 * 12 V + 480 V 3φ (30 kW saw, 11 kW profiler spindle, 7 x 5.5 kW polishing heads, the water pump).
 */
public class TileStoneFab extends F10Tile {
    static final String[] STONE = {"GRANITE", "MARBLE", "QUARTZ", "BUTCHER", "BLACK", "WHITE", "CONCRETE"};
    static final double[] HARD = {1.0, 0.55, 1.1, 0.25, 1.15, 0.6, 0.8};
    static final double[] SHINE = {1.0, 0.96, 1.0, 0.45, 1.08, 0.95, 0.84};
    static final ItemFurnPart.Part[] OUT = {ItemFurnPart.Part.CT_GRANITE, ItemFurnPart.Part.CT_MARBLE, ItemFurnPart.Part.CT_QUARTZ, ItemFurnPart.Part.CT_BUTCHER, ItemFurnPart.Part.CT_BLACK, ItemFurnPart.Part.CT_WHITE, ItemFurnPart.Part.CT_CONCRETE};
    static final String[] ST = {"BRIDGE SAW", "EDGE PROFILER", "POLISHER", "GLOSS METER"};
    static final int[] RPM = {1000, 1400, 1800, 2200}, FLOW = {10, 20, 30, 40};
    static final double[] FEED = {1, 2, 3, 4}, PFEED = {0.5, 1, 1.5, 2};
    static final String[] PROF = {"EASED", "BEVEL", "BULLNOSE", "OGEE"};
    static final int[] PASSES = {1, 2, 3, 4};
    static final int[] GRIT = {50, 100, 200, 400, 800, 1500, 3000};
    static final double[] GU = {3, 5, 8, 15, 35, 65, 86};
    static final String[] UPTO = {"200", "400", "800", "1500", "3000"};
    static final int[] UPTO_HEAD = {2, 3, 4, 5, 6};
    static final String[] SKIP = {"NONE", "SKIP 100", "SKIP 400", "SKIP 800"};
    static final String[] PRESS = {"LOW", "MED", "HIGH"};
    static final String[] FINISH = {"POLISHED", "HONED"};
    static final String[] DEFECT = {"glazed blade / burnt cut", "slab cracked (dry cut)", "chipped edge", "chipped profile", "polish scratches", "burn marks", "low gloss", "honed too shiny"};

    // ---- saved ---------------------------------------------------------------------------------------------------------
    int job = -1, step, stone, grade, defect = -1;
    double t, segments = 100, slurry, bladeT = 25, lastGu = Double.NaN, scratches;
    boolean wait;
    String rec = "";
    final int[] defects = new int[DEFECT.length];
    final int[] byStone = new int[STONE.length];
    // ---- live ----------------------------------------------------------------------------------------------------------
    int head = -1;
    final Trend tBlade = new Trend(240), tGloss = new Trend(240), tSlurry = new Trend(240);

    public TileStoneFab() {
        super(new Supply(Elec.Level.AC480), new String[]{"Slab rack (granite, diorite = marble, quartz, obsidian, concrete, planks)", "Saw + polish consumables (diamond / flint, slime / glue for butcher block)", "Countertops out"},
                new int[]{18, 9, 9}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_rpm", "1"}, {"s_feed", "1"}, {"s_flow", "1"}, {"s_pfeed", "1"}, {"s_upto", "4"}, {"s_press", "1"}, {"k_auto", "1"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    // ---- materials -----------------------------------------------------------------------------------------------------
    static boolean block(ItemStack s, Block b, int meta) { return !s.isEmpty() && s.getItem() == Item.getItemFromBlock(b) && (meta < 0 || s.getMetadata() == meta); }
    static Predicate<ItemStack> slab(int k) {
        return switch (k) {
            case 0 -> s -> block(s, Blocks.STONE, 1) || block(s, Blocks.STONE, 2) || ore(s, "stoneGranite", "stoneGranitePolished");
            case 1 -> s -> block(s, Blocks.STONE, 3) || block(s, Blocks.STONE, 4) || ore(s, "stoneMarble", "stoneDiorite", "stoneDioritePolished");
            case 2 -> s -> block(s, Blocks.QUARTZ_BLOCK, -1) || ore(s, "blockQuartz");
            case 3 -> s -> ore(s, "plankWood");
            case 4 -> s -> block(s, Blocks.OBSIDIAN, -1) || ore(s, "stoneBasalt", "obsidian");
            case 5 -> s -> block(s, Blocks.CONCRETE, 0);
            default -> s -> !s.isEmpty() && s.getItem() == Item.getItemFromBlock(Blocks.CONCRETE) && s.getMetadata() != 0 || ore(s, "blockConcrete");
        };
    }
    static int perSlab(int k) { return k == 3 ? 4 : 2; }
    static boolean anySlab(ItemStack s) { for (int k = 0; k < STONE.length; k++) if (slab(k).test(s)) return true; return false; }
    static boolean diamond(ItemStack s) { return s.getItem() == Items.DIAMOND || ore(s, "gemDiamond"); }
    static boolean flint(ItemStack s) { return s.getItem() == Items.FLINT; }
    static boolean glue(ItemStack s) { return s.getItem() == Items.SLIME_BALL || ore(s, "slimeball", "itemGlue"); }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? anySlab(s) : k == 1 && (diamond(s) || flint(s) || glue(s)); }

    int sel() { return ix("s_stone", STONE.length); }
    @Override protected String recipeSel() { return "s_stone"; }
    @Override protected String[] recipeNames() { return STONE; }
    @Override public boolean busy() { return job >= 0; }
    int flow() { return ctl.get("k_water") == 1 ? FLOW[ix("s_flow", 4)] : 0; }

    // ---- the physics -----------------------------------------------------------------------------------------------------
    /** blade temperature (°C) from hardness, feed (m/min), rpm and the effective water flow (l/min; 0 = dry) */
    static double bladeTemp(double h, double feed, int rpm, double flow) { return 25 + 18 * h * feed * (rpm / 1400.0) * (flow <= 0 ? 12 : 30 / (flow + 5)); }
    /** cooling water lost to slurry in the tank (0..1 of the flow) */
    static double effFlow(int flow, double slurry) { return flow * (1 - Math.max(0, slurry - 40) / 100); }
    /** too fast for this stone: the edge chips (feed · hardness over 3.2; soft stone tears at too low an rpm) */
    static boolean chips(double h, double feed, int rpm) { return h * feed > 3.2 || h > 0.9 && rpm < 1200 && feed > 2; }
    /** gloss (GU at 60°) from the last head used, the stone, skipped grits */
    static double gloss(int lastHead, int stone, double scratches) { return lastHead < 0 ? 2 : GU[lastHead] * SHINE[stone] * (1 - Math.min(0.6, scratches)); }
    /** a skipped grit: the scratches the next head cannot remove (0..1) */
    static double skipScratch(int skip) { return skip == 0 ? 0 : skip == 1 ? 0.12 : skip == 2 ? 0.2 : 0.16; }
    static int skipHead(int skip) { return skip == 1 ? 1 : skip == 2 ? 3 : skip == 3 ? 4 : -1; }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 8_000 + (ctl.get("k_water") == 1 ? 4_000 : 0);
        if (job >= 0 && !wait && !estop()) w += switch (step) { case 0 -> 30_000 * RPM[ix("s_rpm", 4)] / 1400.0; case 1 -> 11_000; case 2 -> 38_500; default -> 500; };
        return w;
    }

    @Override
    protected void run(boolean on) {
        double sp = sp();
        boolean saw = on && job >= 0 && !wait && step == 0;
        double eff = effFlow(flow(), slurry);
        double goal = saw ? bladeTemp(HARD[stone], FEED[ix("s_feed", 4)], RPM[ix("s_rpm", 4)], eff) : 25;
        bladeT += (goal - bladeT) * Math.min(1, 0.05 * sp);
        if (saw) slurry = Math.min(100, slurry + 0.02 * sp * HARD[stone]);
        if (on && job >= 0 && !wait && step == 2) slurry = Math.min(100, slurry + 0.01 * sp);
        head = -1;
        if (on && job >= 0 && !wait) {
            t -= sp;
            if (step == 0 && bladeT > 120 && eff > 0) bad(0);
            if (step == 0 && eff <= 0 && HARD[stone] > 0.3) bad(1);
            if (step == 2) head = polishHead();
            if (world.getTotalWorldTime() % 60 < 20) PackSounds.play(world, pos, step == 0 ? "machine.saw" : step == 2 ? "machine.wash" : "machine.lathe", 0.4f, step == 0 ? 0.8f : 1.2f);
            if (step == 0 && world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.WATER_SPLASH, pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.6, 6, 0.3, 0.05, 0.2, 0.02);
            if (t <= 0) finishStation();
        }
        tBlade.add((float) bladeT); tSlurry.add((float) slurry); tGloss.add((float) (Double.isNaN(lastGu) ? 0 : lastGu));
        alarm("hot", on && bladeT > 110, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, fmt("BRIDGE SAW BLADE %.0f °C at %s - more cooling water / slower feed", bladeT, wiredName()));
        alarm("dry", on && job >= 0 && step == 0 && !wait && flow() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "BRIDGE SAW CUTTING DRY at " + wiredName() + " - WATER key");
        alarm("seg", on && segments < 15, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SAW SEGMENTS WORN (" + Math.round(segments) + " %) at " + wiredName() + " - RETIP");
        alarm("slurry", on && slurry > 60, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SLURRY TANK " + Math.round(slurry) + " % at " + wiredName() + " - DESLUDGE");
        panel(on);
    }

    /** which polishing head is on the slab now (the station time runs through the used heads in order) */
    int polishHead() {
        int last = UPTO_HEAD[ix("s_upto", 5)], skip = skipHead(ix("s_skip", 4));
        List<Integer> used = new ArrayList<>();
        for (int h = 0; h <= last; h++) if (h != skip) used.add(h);
        double total = polishTime(), done = total - t;
        int k = (int) Math.min(used.size() - 1, Math.max(0, done / total * used.size()));
        return used.get(k);
    }

    double polishTime() {
        int last = UPTO_HEAD[ix("s_upto", 5)], n = last + 1 - (skipHead(ix("s_skip", 4)) >= 0 && skipHead(ix("s_skip", 4)) <= last ? 1 : 0);
        return n * 40.0 / new double[]{0.7, 1, 1.4}[ix("s_press", 3)];
    }

    void bad(int d) { if (defect < 0) defect = d; }

    void finishStation() {
        Random r = world.rand;
        String note;
        switch (step) {
            case 0 -> {
                double f = FEED[ix("s_feed", 4)];
                segments = Math.max(0, segments - HARD[stone] * f * 0.8);
                if (chips(HARD[stone], f, RPM[ix("s_rpm", 4)]) && r.nextDouble() < 0.7) bad(2);
                if (segments < 15 && r.nextDouble() < 0.4) bad(0);
                note = fmt("sawn at %d rpm %.0f m/min, blade peak %.0f °C, water %.0f l/min", RPM[ix("s_rpm", 4)], f, bladeT, effFlow(flow(), slurry));
                PackSounds.play(world, pos, "machine.mill_bang", 0.4f, 0.7f);
            }
            case 1 -> {
                int pr = ix("s_prof", 4);
                double pf = PFEED[ix("s_pfeed", 4)];
                if (pf * PASSES[pr] * HARD[stone] > 4.5 || stone == 1 && pf > 1.5 && pr >= 2) { if (r.nextDouble() < 0.6) bad(3); else grade = 1; }
                note = fmt("%s edge, %d passes at %.1f m/min", PROF[pr], PASSES[pr], pf);
            }
            case 2 -> {
                int skip = ix("s_skip", 4), last = UPTO_HEAD[ix("s_upto", 5)];
                scratches = skipHead(skip) >= 0 && skipHead(skip) < last ? skipScratch(skip) : 0;
                if (ix("s_press", 3) == 2 && (stone == 1 || stone == 5) && r.nextDouble() < 0.6) bad(5);
                note = fmt("polished to %d grit%s, %s pressure", GRIT[last], skip > 0 ? " (" + SKIP[skip] + ")" : "", PRESS[ix("s_press", 3)]);
            }
            default -> {
                int last = UPTO_HEAD[ix("s_upto", 5)];
                double gu = gloss(stone == 3 ? Math.min(last, 3) : last, stone, scratches) + r.nextGaussian() * 1.5;
                if (stone == 3) gu = Math.min(40, gu + 10);                    // butcher block: oiled satin
                lastGu = gu;
                int fn = ix("s_finish", 2);
                if (stone == 3) { if (gu < 15) grade = 1; }
                else if (fn == 0) { if (gu < 70) bad(6); else if (gu < 80) grade = 1; }
                else { if (gu > 30) bad(7); else if (gu > 25 || gu < 10) grade = 1; }
                if (scratches > 0) grade = 1;
                note = fmt("gloss %.0f GU at 60° (%s)", gu, stone == 3 ? "oiled" : FINISH[fn]);
                PackSounds.play(world, pos, "ui.beep_ok", 0.5f, 1f);
            }
        }
        rec += (rec.isEmpty() ? "" : "; ") + note;
        note(ST[step] + ": " + note + (defect >= 0 ? " - " + DEFECT[defect].toUpperCase(Locale.ROOT) : ""));
        step++;
        if (step >= ST.length || defect >= 0 && F10bConfig.realisticScrap) { finish(); return; }
        t = stationTime();
        wait = !auto();
    }

    double stationTime() {
        return switch (step) {
            case 0 -> 3.2 / FEED[ix("s_feed", 4)] * 60;
            case 1 -> PASSES[ix("s_prof", 4)] * 3.2 / PFEED[ix("s_pfeed", 4)] * 60 / 4;
            case 2 -> polishTime();
            default -> 10;
        };
    }

    void finish() {
        boolean scrap = defect >= 0 && F10bConfig.realisticScrap;
        ItemStack out = scrap ? ItemStack.EMPTY : ItemFurnPart.make(OUT[stone], defect >= 0 || grade > 0 ? "B" : "A");
        if (!scrap && !give(out)) { wait = true; step = ST.length - 1; t = 1; note("OUTPUT FULL - slab held at the gloss meter"); return; }
        if (scrap) { defects[defect]++; reject(STONE[stone] + " slab REJECT: " + DEFECT[defect] + " (" + rec + ")"); }
        else { byStone[stone]++; jobDone(STONE[stone], STONE[stone] + " countertop grade " + (defect >= 0 || grade > 0 ? "B" : "A") + " - " + rec); }
        job = -1; step = 0; defect = -1; grade = 0; rec = ""; wait = false; scratches = 0;
        PackSounds.play(world, pos, "machine.clunk", 0.5f, 0.9f);
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    @Override
    protected String start(EntityPlayer p) {
        if (!live()) return "§cNo power";
        if (job >= 0) {
            if (!wait) return "§eRunning: " + STONE[stone] + " at the " + ST[step];
            if (t <= 0) t = stationTime();
            wait = false;
            return "§a" + ST[step] + " running";
        }
        if (outFree() == 0) return "§cCountertop rack full";
        int k = sel();
        if (k != 3 && flow() == 0) return "§cWATER on first - the bridge saw never cuts stone dry";
        if (count(0, slab(k)) < perSlab(k)) return "§c" + STONE[k] + " needs " + perSlab(k) + " " + new String[]{"granite", "diorite / marble", "quartz blocks", "planks", "obsidian", "white concrete", "concrete"}[k] + " in the slab rack";
        if (k == 3 && take(1, TileStoneFab::glue, 1).isEmpty()) return "§cButcher block staves are edge-glued: a slime ball (glue) in the consumables bin";
        take(0, slab(k), perSlab(k));
        stone = k; job = k; step = 0; grade = 0; defect = -1; rec = ""; scratches = 0;
        t = stationTime(); wait = false;
        note("START " + STONE[k] + " slab (" + who(p) + ")");
        PackSounds.play(world, pos, "grid.motor_start", 0.5f, 0.8f);
        return "§a" + STONE[k] + " slab on the bridge saw";
    }

    @Override protected String stop(EntityPlayer p) { if (job < 0) return "§7Idle"; wait = true; return "§eHeld at the " + ST[step]; }
    @Override protected void onEstop() { if (job >= 0) wait = true; }

    @Override
    protected String act(String id, EntityPlayer p) {
        switch (id) {
            case "next": if (job < 0) return "§7No slab"; return wait ? start(p) : "§7Running";
            case "retip": {
                if (job >= 0 && step == 0 && !wait) return "§cThe saw is cutting";
                if (take(1, TileStoneFab::diamond, 1).isEmpty() && take(1, TileStoneFab::flint, 4).isEmpty()) return "§cRetipping takes a diamond (or 4 flint) from the consumables bin";
                segments = 100; event("SAW BLADE RETIPPED (" + who(p) + ")"); PackSounds.play(world, pos, "machine.welding", 0.5f, 1.3f); return "§aNew diamond segments brazed on";
            }
            case "desludge": slurry = 0; note("SLURRY TANK DESLUDGED"); PackSounds.play(world, pos, "machine.pump", 0.6f, 0.8f); return "§aSlurry tank pumped out";
            case "measure": return Double.isNaN(lastGu) ? "§7No slab measured yet" : fmt("§bLast slab: %.0f GU at 60°", lastGu);
            case "scrapjob": if (job < 0) return "§7No slab"; reject(STONE[stone] + " slab pulled by " + who(p)); job = -1; step = 0; defect = -1; wait = false; return "§7Slab scrapped";
            default: return null;
        }
    }

    // ---- panel + screen --------------------------------------------------------------------------------------------------
    void panel(boolean on) {
        for (int i = 0; i < ST.length; i++) put("st" + i, on && job >= 0 && step == i ? (wait ? 3 : 1) : 0);
        for (int i = 0; i < GRIT.length; i++) put("hd" + i, on && head == i ? 1 : on && job >= 0 && step == 2 && i <= UPTO_HEAD[ix("s_upto", 5)] && i != skipHead(ix("s_skip", 4)) ? 2 : 0);
        put("runl", on && job >= 0 && !wait); put("waitl", on && job >= 0 && wait); put("waterl", on && flow() > 0); put("hotl", on && bladeT > 110);
        put("segl", on && segments < 15); put("slul", on && slurry > 60); put("rejl", on && defect >= 0); put("gul", on && !Double.isNaN(lastGu) && lastGu >= 80);
        put("g_blade", (int) Math.round(Math.min(100, bladeT / 1.6))); put("g_seg", (int) Math.round(segments)); put("g_flow", flow() * 100 / 40); put("g_slurry", (int) Math.round(slurry));
        put("g_gloss", Double.isNaN(lastGu) ? 0 : (int) Math.round(Math.min(100, lastGu))); put("g_rpm", RPM[ix("s_rpm", 4)] * 100 / 2200);
        put("g_job", job < 0 ? 0 : (int) Math.round(100.0 * step / ST.length));
        text("d_job", job < 0 ? "IDLE " + STONE[sel()] : cut(STONE[stone] + " " + ST[step] + (wait ? " HOLD" : " " + Math.max(0, Math.round(t / sp())) + "S"), 22));
        text("d_saw", fmt("BLADE %.0fC SEG %.0f", bladeT, segments));
        text("d_prof", PROF[ix("s_prof", 4)] + " " + PFEED[ix("s_pfeed", 4)] + "M");
        text("d_pol", head >= 0 ? "HEAD " + GRIT[head] + " GRIT" : "UP TO " + GRIT[UPTO_HEAD[ix("s_upto", 5)]]);
        text("d_gloss", Double.isNaN(lastGu) ? "GLOSS -- GU" : fmt("GLOSS %.0f GU", lastGu));
        text("d_made", fmt("GOOD %d REJ %d", made, scrapped));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Stone Fabrication Shop " + tag(), (job >= 0 ? (wait ? "§eHOLD " : "§aRUN ") + STONE[stone] + " · " + ST[step] : "§7idle · " + STONE[sel()]) + fmt(" §f· good %d rej %d", made, scrapped), page,
                "MIMIC", "SAW", "PROFILE + POLISH", "QC", "BUS", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                s.pen("BLADE °C", 0xFF8030, 0, 200, 120, tBlade.get()).pen("SLURRY %", 0xA08060, 0, 100, 60, tSlurry.get()).span("last 4 min");
                int k = job >= 0 ? stone : sel();
                double pred = bladeTemp(HARD[k], FEED[ix("s_feed", 4)], RPM[ix("s_rpm", 4)], effFlow(flow(), slurry));
                s.line(fmt("§7%s hardness §f%.2f §7· blade §f%d rpm §7· feed §f%.0f m/min §7· water §f%d l/min §7(effective %.0f, slurry %.0f %%) -> blade §f%.0f °C §7(limit 120)%s",
                        STONE[k], HARD[k], RPM[ix("s_rpm", 4)], FEED[ix("s_feed", 4)], flow(), effFlow(flow(), slurry), slurry, pred, chips(HARD[k], FEED[ix("s_feed", 4)], RPM[ix("s_rpm", 4)]) ? " §c· CHIPS at this feed" : ""));
                s.bar("BLADE", bladeT, 200, bladeT > 120 ? R : bladeT > 90 ? A : G, fmt("%.0f °C", bladeT)).bar("SEGMENTS", segments, 100, segments < 15 ? R : G, fmt("%.0f %%", segments)).bar("SLURRY", slurry, 100, slurry > 60 ? A : G, fmt("%.0f %%", slurry));
                s.button("k_water", "WATER", flow() > 0 ? Pg.GREEN : Pg.RED).button("s_flow", FLOW[ix("s_flow", 4)] + " L/MIN", Pg.BLUE).button("s_rpm", RPM[ix("s_rpm", 4)] + " RPM", Pg.BLUE).button("s_feed", FEED[ix("s_feed", 4)] + " M/MIN", Pg.BLUE)
                        .button("retip", "RETIP", Pg.AMBER).button("desludge", "DESLUDGE", Pg.GREY);
            }
            case 2 -> {
                s.line(fmt("§7Profile §f%s §7(%d passes) at §f%.1f m/min", PROF[ix("s_prof", 4)], PASSES[ix("s_prof", 4)], PFEED[ix("s_pfeed", 4)]));
                int last = UPTO_HEAD[ix("s_upto", 5)];
                StringBuilder b = new StringBuilder("§7Heads: ");
                for (int i = 0; i < GRIT.length; i++) b.append(i == head ? "§a[" : i > last ? "§8" : i == skipHead(ix("s_skip", 4)) ? "§c" : "§f").append(GRIT[i]).append(i == head ? "] " : " ");
                s.line(b.toString());
                int k = job >= 0 ? stone : sel();
                double pred = gloss(last, k, skipHead(ix("s_skip", 4)) >= 0 && skipHead(ix("s_skip", 4)) < last ? skipScratch(ix("s_skip", 4)) : 0);
                s.line(fmt("§7Finish §f%s §7· predicted gloss §f%.0f GU §7(polished 80+, honed 10-25) · pressure §f%s §7· %.0f s of polishing", FINISH[ix("s_finish", 2)], pred, PRESS[ix("s_press", 3)], polishTime()));
                s.bar("GLOSS", pred, 100, ix("s_finish", 2) == 0 ? (pred >= 80 ? G : pred >= 70 ? A : R) : (pred <= 25 && pred >= 10 ? G : R), fmt("%.0f GU", pred));
                s.button("s_prof", PROF[ix("s_prof", 4)], Pg.PURPLE).button("s_pfeed", PFEED[ix("s_pfeed", 4)] + " M/MIN", Pg.BLUE).button("s_upto", "UP TO " + UPTO[ix("s_upto", 5)], Pg.PURPLE)
                        .button("s_skip", SKIP[ix("s_skip", 4)], Pg.GREY).button("s_press", PRESS[ix("s_press", 3)], Pg.BLUE).button("s_finish", FINISH[ix("s_finish", 2)], Pg.PURPLE);
            }
            case 3 -> {
                qcLines(s);
                StringBuilder b = new StringBuilder("§7By stone: ");
                for (int i = 0; i < STONE.length; i++) if (byStone[i] > 0) b.append("§f").append(STONE[i]).append(" §a").append(byStone[i]).append("  ");
                s.line(b.toString());
                b = new StringBuilder("§7Defects: ");
                for (int i = 0; i < DEFECT.length; i++) if (defects[i] > 0) b.append("§f").append(DEFECT[i]).append(" §c").append(defects[i]).append("  ");
                s.line(b.toString());
                s.pen("GLOSS GU", 0x60FF60, 0, 100, 80, tGloss.get()).span("last 4 min");
                s.button("measure", "GLOSS READ", Pg.BLUE).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> busPage(s);
            case 5 -> logLines(s);
            default -> {
                String[] lab = {"SAW", "PROFILER", "POLISHER", "GLOSS"};
                for (int i = 0; i < ST.length; i++)
                    s.box(16 + i * 18, 14, 15, 14, job >= 0 && step == i ? (wait ? 0xC08010 : 0x30A050) : 0x404850, lab[i] + "/" + (i == 0 ? fmt("%.0fC", bladeT) : i == 1 ? PROF[ix("s_prof", 4)] : i == 2 ? (head >= 0 ? GRIT[head] + "" : "") : Double.isNaN(lastGu) ? "" : fmt("%.0fGU", lastGu)), i == 0 ? "retip" : i == 3 ? "measure" : "");
                s.box(1, 14, 12, 14, 0x7A7468, "SLABS/" + count(0, x -> true), "z0").box(86, 14, 13, 14, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "z2");
                s.box(16, 36, 22, 10, slurry > 60 ? 0xA08040 : 0x2A6090, "WATER/" + flow() + "L", "k_water").box(44, 36, 16, 10, 0x6A6458, "SLURRY/" + Math.round(slurry) + "%", "desludge");
                for (int i = 0; i < ST.length; i++) s.pipe(i == 0 ? 13 : 13 + i * 18, 21, 16 + i * 18, 21, 0x909090, job >= 0 && step == i && !wait);
                s.pipe(85, 21, 86, 21, 0x909090, false).pipe(27, 36, 23, 28, 0x40A0E0, flow() > 0).pipe(38, 41, 44, 41, 0x806040, flow() > 0);
                s.bar("JOB", job < 0 ? 0 : step, ST.length, job < 0 ? 0x505860 : wait ? A : G, job < 0 ? "idle - " + STONE[sel()] : STONE[stone] + " " + (step + 1) + "/" + ST.length + " " + ST[step]);
                s.button("s_stone", STONE[sel()], Pg.PURPLE).button("start", "START", Pg.GREEN).button("next", "NEXT STEP", Pg.BLUE).button("stop", "HOLD", Pg.AMBER).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("scrapjob", "SCRAP SLAB", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Stone Fab Shop " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return job < 0 ? "idle (" + STONE[sel()] + ") · good " + made + " rej " + scrapped : STONE[stone] + " at the " + ST[step] + (wait ? " HOLD" : "") + fmt(" · blade %.0f °C", bladeT);
    }

    @Override
    protected void put10(NBTTagCompound t) {
        t.setInteger("job", job); t.setInteger("step", step); t.setInteger("stone", stone); t.setInteger("grade", grade); t.setInteger("defect", defect);
        t.setDouble("t", this.t); t.setDouble("seg", segments); t.setDouble("slurry", slurry); t.setDouble("bladeT", bladeT); t.setDouble("gu", Double.isNaN(lastGu) ? -1 : lastGu); t.setDouble("scr", scratches);
        t.setBoolean("wait", wait); t.setString("rec", rec); t.setIntArray("defects", defects); t.setIntArray("byStone", byStone);
    }

    @Override
    protected void get10(NBTTagCompound t) {
        if (!t.hasKey("job")) return;
        job = t.getInteger("job"); step = t.getInteger("step"); stone = Math.floorMod(t.getInteger("stone"), STONE.length); grade = t.getInteger("grade"); defect = t.getInteger("defect");
        this.t = t.getDouble("t"); segments = t.getDouble("seg"); slurry = t.getDouble("slurry"); bladeT = t.getDouble("bladeT"); lastGu = t.getDouble("gu") < 0 ? Double.NaN : t.getDouble("gu"); scratches = t.getDouble("scr");
        wait = t.getBoolean("wait"); rec = t.getString("rec");
        int[] a = t.getIntArray("defects"); System.arraycopy(a, 0, defects, 0, Math.min(a.length, defects.length));
        a = t.getIntArray("byStone"); System.arraycopy(a, 0, byStone, 0, Math.min(a.length, byStone.length));
        if (step >= ST.length) { job = -1; step = 0; }
    }

    // ---- self-test ----------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double nominal = bladeTemp(1.0, 2, 1400, 20);
        if (nominal > 90 || nominal < 40) bad.add(fmt("granite at 2 m/min 1400 rpm 20 l/min: blade %.0f °C", nominal));
        if (bladeTemp(1.0, 2, 1400, 0) < 300) bad.add("a dry cut is not far over the limit");
        if (bladeTemp(1.15, 4, 2200, 10) <= 120) bad.add("black granite flat out on little water should glaze");
        if (effFlow(20, 80) >= 20 || effFlow(20, 10) != 20) bad.add("slurry vs cooling");
        if (!chips(1.15, 3, 1400) || chips(0.55, 2, 1400)) bad.add("chipping rule");
        double pol = gloss(6, 0, 0), hon = gloss(3, 0, 0), skip = gloss(6, 0, skipScratch(2)), marble = gloss(6, 1, 0);
        if (pol < 80) bad.add(fmt("granite to 3000 grit %.0f GU (needs 80+)", pol));
        if (hon < 10 || hon > 25) bad.add(fmt("granite honed at 400 grit %.0f GU", hon));
        if (skip >= 80) bad.add("skipping 400 still reaches 80 GU");
        if (marble < 80) bad.add(fmt("marble polished %.0f GU", marble));
        if (gloss(6, 6, 0) >= 80 || gloss(6, 6, 0) < 70) bad.add("polished concrete should land in grade B (70-80 GU)");
        if (STONE.length != HARD.length || STONE.length != SHINE.length || STONE.length != OUT.length) bad.add("stone tables");
        if (GRIT.length != GU.length) bad.add("grit tables");
        return bad;
    }
}
