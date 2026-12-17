package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Wood Lathe + CNC Router (batch 10 #2), 240 V.
 * <ul>
 *   <li>BLANK PREP: rip / cross-cut the blank (lumber for legs, boards for spindles and trim, boards + plywood for
 *   drawer boxes, MDF / plywood / boards for door panels).</li>
 *   <li>LATHE: spindle 500-3000 rpm; surface speed v = π·D·n / 60000 m/s wants 3-14 m/s; roughing a square blank wants
 *   rpm × D(in) ≤ 6000 or it CATCHES (the blank is thrown). Tool-rest gap 3 / 6 / 10 mm (bigger = more chatter and
 *   catches), a steady rest for long spindles (L/D &gt; 12 whips without it), gouge wear.</li>
 *   <li>CNC ROUTER: G-code programs with M6 tool changes from a 6-pocket carousel (T1 6 mm upcut, T2 12 mm straight,
 *   T3 14° dovetail, T4 60° V-bit, T5 ogee profile, T6 panel raiser). Chip load = feed / (rpm × flutes): under the
 *   window scorches, over it tears out, way over snaps small cutters; big cutters have a tip-speed rpm limit (the panel
 *   raiser throws its inserts over 16 000 rpm). Joinery: DOVETAIL (strong, slow) or DADO.</li>
 *   <li>QC GAUGE: dimensions + surface - grade A / B / reject.</li>
 * </ul>
 */
public class TileLatheCnc extends F10Tile {
    static final String[] RCP = {"LEG", "SPINDLE", "OGEE TRIM", "ROPE TRIM", "DRAWER BOX", "RAISED DOOR", "SHAKER DOOR"};
    static final String[] PRG = {"O1001", "O1002", "O2001", "O2002", "O3001", "O4001", "O4002"};
    static final String[] ST = {"BLANK PREP", "LATHE", "CNC ROUTER", "QC GAUGE"};
    static final int[] RPM = {500, 1000, 1500, 2000, 2500, 3000};
    static final int[] REST = {3, 6, 10};
    static final int[] SRPM = {12000, 15000, 18000, 21000, 24000};
    static final int[] RFEED = {2, 4, 6, 8, 10};
    static final String[] JOIN = {"DOVETAIL", "DADO"};
    /** tools: name, diameter mm, flutes, chip-load window lo..hi mm, rpm limit */
    static final String[] TOOL = {"T1 6MM UPCUT", "T2 12MM STRAIGHT", "T3 14DEG DOVETAIL", "T4 60DEG V-BIT", "T5 OGEE", "T6 PANEL RAISER"};
    static final double[] TDIA = {6, 12, 12.7, 12, 32, 85};
    static final int[] FLUTES = {2, 2, 2, 2, 3, 3};
    static final double[] CL_LO = {0.05, 0.10, 0.08, 0.06, 0.10, 0.12}, CL_HI = {0.12, 0.25, 0.18, 0.14, 0.25, 0.30};
    static final int[] RPM_MAX = {24000, 24000, 24000, 24000, 21000, 16000};

    /** a program: blank diameter (lathe, mm; 0 = router only), length mm, tool ops {tool, cut length m} */
    static int[][] ops(int r, int join) {
        return switch (r) {
            case 2 -> new int[][]{{0, 5}, {4, 10}};
            case 3 -> new int[][]{{3, 12}, {0, 4}};
            case 4 -> join == 0 ? new int[][]{{1, 3}, {2, 8}, {0, 4}} : new int[][]{{1, 6}, {0, 4}};
            case 5 -> new int[][]{{5, 6}, {0, 5}};
            case 6 -> new int[][]{{1, 8}, {0, 5}};
            default -> new int[0][];
        };
    }
    static double blankD(int r) { return r == 0 ? 75 : r == 1 ? 40 : 0; }
    static double blankL(int r) { return r == 0 ? 720 : r == 1 ? 600 : 0; }

    // ---- saved ----
    final double[] wear = new double[6];
    double gouge;
    int curTool = -1, broken = -1, catches;
    // ---- live ----
    double lastV, lastCl, lastRpmD;
    int prgLine;
    final Trend tCl = new Trend(240), tV = new Trend(240);

    public TileLatheCnc() {
        super(new Supply(Elec.Level.AC240), new String[]{"Blank rack (lumber, boards)", "Sheet rack (plywood, MDF)", "Turned + routed parts"}, new int[]{18, 18, 27}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_rpm", "2"}, {"s_rest", "0"}, {"s_srpm", "2"}, {"s_rfeed", "1"}, {"s_qty", "2"}, {"k_steady", "1"}, {"k_dust", "1"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) {
        return k == 0 ? ItemPfPart.fam(s, "Lumber") || ItemPfPart.fam(s, "Board") || ore(s, "plankWood") : k == 1 && (ItemPfPart.fam(s, "Plywood") || ItemPfPart.fam(s, "MDF"));
    }

    static boolean lumber(ItemStack s) { return ItemPfPart.fam(s, "Lumber"); }
    static boolean board(ItemStack s) { return ItemPfPart.fam(s, "Board"); }
    static boolean plank(ItemStack s) { return ore(s, "plankWood") && !ItemPfPart.is(s); }
    static boolean ply(ItemStack s) { return ItemPfPart.fam(s, "Plywood"); }
    static boolean mdf(ItemStack s) { return ItemPfPart.fam(s, "MDF"); }

    // ---- physics -----------------------------------------------------------------------------------------------------------
    static double surface(double dMm, int rpm) { return Math.PI * dMm * rpm / 60000; }
    /** roughing a square blank: rpm × diameter in inches */
    static double rpmD(double dMm, int rpm) { return rpm * dMm / 25.4; }
    static double chipLoad(int feedMpm, int rpm, int flutes) { return feedMpm * 1000.0 / (rpm * (double) flutes); }
    /** 0 ok, 1 scorch (too small), 2 tear-out (too big), 3 snap (way too big) */
    static int clBand(int tool, double cl) { return cl < CL_LO[tool] * 0.7 ? 1 : cl > CL_HI[tool] * 2 ? 3 : cl > CL_HI[tool] * 1.3 ? 2 : 0; }
    /** lathe quality: torn grain under 3 m/s, burnish over 14, rest gap, gouge wear, whip */
    static double latheQ(double v, int rest, double gouge, boolean whip) {
        return 100 - (v < 3 ? 25 : v > 14 ? 10 : 0) - (rest >= 10 ? 12 : rest >= 6 ? 4 : 0) - (gouge > 0.8 ? 15 : gouge * 6) - (whip ? 25 : 0);
    }
    /** chance a square blank catches on the rest */
    static double catchP(double rpmD, int rest) { return clamp((rpmD / 6000 - 1) * 1.2, 0, 0.9) + (rest >= 10 ? 0.08 : 0); }

    /** the program as G-code lines (shown on the PROGRAM page) */
    static List<String> gcode(int r, int join) {
        List<String> l = new ArrayList<>();
        int n = 10;
        l.add(fmt("%%%s (%s)", PRG[r], RCP[r]));
        l.add(fmt("N%d G21 G90 G17 (MM ABS XY)", n)); n += 10;
        if (r <= 1) {
            l.add(fmt("N%d (LATHE) M3 S%s", n, "[RPM]")); n += 10;
            l.add(fmt("N%d G0 X%.0f Z2", n, blankD(r) / 2 + 5)); n += 10;
            l.add(fmt("N%d G71 U2 R0.5 (ROUGH TO ROUND)", n)); n += 10;
            l.add(fmt("N%d G1 Z-%.0f F0.4 (PROFILE %s)", n, blankL(r), r == 0 ? "TAPER + BEAD" : "VASE + COVES")); n += 10;
            l.add(fmt("N%d G70 (FINISH PASS)", n)); n += 10;
            l.add(fmt("N%d M5 M30", n));
            return l;
        }
        for (int[] o : ops(r, join)) {
            l.add(fmt("N%d M6 T%d (%s)", n, o[0] + 1, TOOL[o[0]])); n += 10;
            l.add(fmt("N%d M3 S[SRPM] M8", n)); n += 10;
            l.add(fmt("N%d G0 X0 Y0 Z25", n)); n += 10;
            l.add(fmt("N%d G1 Z-%d F[FEED]", n, o[0] == 5 ? 9 : o[0] == 2 ? 12 : 6)); n += 10;
            l.add(fmt("N%d G1 X%d Y0 (%s, %d M OF CUT)", n, o[1] * 100, r == 4 && o[0] == 2 ? "DOVETAIL PINS + TAILS" : r == 4 && o[0] == 1 ? (join == 0 ? "BOTTOM GROOVE" : "DADOES + GROOVE") : r >= 5 && o[0] != 0 ? "PANEL FIELD" : "PROFILE", o[1])); n += 10;
            l.add(fmt("N%d G0 Z25 M9", n)); n += 10;
        }
        l.add(fmt("N%d M5 G28 M30", n));
        return l;
    }

    // ---- the line ------------------------------------------------------------------------------------------------------------
    @Override protected String[] recipes() { return RCP; }
    @Override protected String[] stations() { return ST; }
    @Override protected double speedup() { return F10aConfig.speedup; }
    @Override protected String title() { return "Lathe + CNC"; }
    @Override protected double maxKw() { return 25; }
    @Override protected String halted() { return broken >= 0 ? "CUTTER " + TOOL[broken] + " BROKEN - TOOL NEW on that pocket" : ""; }
    int join() { return ix("s_join", 2); }

    @Override
    protected Piece load(int r) {
        Piece p = new Piece();
        p.v("q", 100);
        switch (r) {
            case 0 -> { if (take(0, TileLatheCnc::lumber, 1).isEmpty()) { starve = "a leg needs a lumber blank"; return null; } }
            case 1, 2, 3 -> {
                if (take(0, TileLatheCnc::board, 1).isEmpty()) {
                    if (take(0, TileLatheCnc::plank, 2).isEmpty()) { starve = RCP[r] + " needs a planed board (or 2 planks, grade B at best)"; return null; }
                    p.v("q", 80);
                }
            }
            case 4 -> {
                if (count(0, TileLatheCnc::board) < 2 || count(1, TileLatheCnc::ply) < 1) { starve = "a drawer box needs 2 boards + 1 plywood (bottom)"; return null; }
                take(0, TileLatheCnc::board, 2); take(1, TileLatheCnc::ply, 1);
            }
            default -> {
                if (take(1, TileLatheCnc::mdf, 1).isEmpty() && take(1, TileLatheCnc::ply, 1).isEmpty() && take(0, TileLatheCnc::board, 2).isEmpty()) { starve = "a door panel needs MDF, plywood or 2 boards"; return null; }
            }
        }
        return p;
    }

    @Override
    protected double time(Piece p, int st) {
        int r = p.rcp;
        switch (st) {
            case 0: return 10;
            case 1: return r <= 1 ? 30 + blankL(r) / 20 : 0;
            case 2: {
                if (r <= 1) return 0;
                double t = 0;
                int tool = curTool;
                for (int[] o : ops(r, join())) { if (o[0] != tool) { t += 8; tool = o[0]; } t += o[1] * 60.0 / RFEED[ix("s_rfeed", 5)]; }
                return t;
            }
            case 3: return 6;
            default: return 0;
        }
    }

    @Override
    protected void done(Piece p, int st) {
        int r = p.rcp;
        if (st == 0) PackSounds.play(world, pos, "machine.saw", 0.5f, 1.3f);
        if (st == 1 && r <= 1) lathe(p);
        if (st == 2 && r > 1) router(p);
        if (st == 3) {
            double q = p.v("q") + world.rand.nextGaussian() * 3;
            p.v("q", q);
            if (F10Tile.grade(q).isEmpty()) p.reject(p.s("note").isEmpty() ? fmt("QC gauge: out of tolerance (q %.0f)", q) : p.s("note"));
            PackSounds.play(world, pos, "ui.beep_ok", 0.3f, 1.2f);
        }
    }

    void lathe(Piece p) {
        int r = p.rcp, rpm = RPM[ix("s_rpm", 6)], rest = REST[ix("s_rest", 3)];
        double d = blankD(r), v = surface(d, rpm), rd = rpmD(d, rpm);
        boolean whip = blankL(r) / d > 12 && ctl.get("k_steady") != 1;
        lastV = v; lastRpmD = rd;
        gouge += 0.01 * (v / 8);
        double q = p.v("q") + latheQ(v, rest, gouge, whip) - 100;
        if (whip) p.s("note", "whip chatter - long spindle without the steady rest");
        else if (v < 3) p.s("note", fmt("torn grain at %.1f m/s - speed up", v));
        p.v("q", q);
        PackSounds.play(world, pos, "machine.lathe", 0.7f, 0.6f + rpm / 3000f);
        if (world.rand.nextDouble() < catchP(rd, rest)) {
            catches++;
            p.reject(fmt("CATCH - the gouge dug in at %d rpm (rpm x D %.0f, keep it under 6000)", rpm, rd));
            if (F10aConfig.breakage) {
                AlarmManager.get(world).raise(world, akey("catch") + ":" + world.getTotalWorldTime(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR,
                        fmt("LATHE CATCH at %s: blank thrown at %d rpm - slow down for roughing", tag(), rpm), pos, false);
                PackSounds.play(world, pos, "machine.clunk", 1.0f, 0.6f);
                send(SigBus.Sig.FAULT, 0);
            }
        }
    }

    void router(Piece p) {
        int r = p.rcp, srpm = SRPM[ix("s_srpm", 5)], feed = RFEED[ix("s_rfeed", 5)];
        double q = p.v("q");
        int lines = gcode(r, join()).size();
        prgLine = lines - 1;
        for (int[] o : ops(r, join())) {
            int t = o[0];
            if (t != curTool) { curTool = t; PackSounds.play(world, pos, "machine.servo", 0.6f, 1.2f); note("ATC: M6 T" + (t + 1) + " " + TOOL[t]); }
            if (srpm > RPM_MAX[t]) {
                if (F10aConfig.breakage) { broken = t; p.reject(fmt("%s THREW ITS INSERTS at %d rpm (limit %d)", TOOL[t], srpm, RPM_MAX[t])); event(p.why); PackSounds.play(world, pos, "grid.arc_crack", 1f, 0.7f); send(SigBus.Sig.FAULT, 0); return; }
                q -= 40; p.s("note", "over tip speed - ripped profile");
            }
            double cl = chipLoad(feed, srpm, FLUTES[t]);
            lastCl = cl;
            int band = clBand(t, cl);
            wear[t] += o[1] / 40.0 * (band == 1 ? 2.0 : 1.0);
            if (band == 1) { q -= 20; p.s("note", fmt("scorch marks: chip load %.3f mm with %s (min %.2f)", cl, TOOL[t], CL_LO[t] * 0.7)); }
            if (band == 2) { q -= 25; p.s("note", fmt("tear-out: chip load %.3f mm with %s (max %.2f)", cl, TOOL[t], CL_HI[t] * 1.3)); }
            if (band == 3 && F10aConfig.breakage && TDIA[t] <= 12.7) { broken = t; p.reject(fmt("%s SNAPPED - chip load %.3f mm", TOOL[t], cl)); event(p.why); send(SigBus.Sig.FAULT, 0); return; }
            if (band == 3) { q -= 40; p.s("note", "chatter, burnt and torn - chip load far too high"); }
            if (wear[t] > 0.8) q -= 12;
        }
        if (r == 4) { q += join() == 0 ? 5 : -5; p.s("join", JOIN[join()]); }
        if (ctl.get("k_dust") != 1) q -= 8;
        p.v("q", q);
        PackSounds.play(world, pos, "machine.saw", 0.5f, 1.8f);
    }

    @Override
    protected boolean finish(Piece p) {
        String g = F10Tile.grade(p.v("q"));
        if (g.isEmpty()) g = "B";
        int meta, n;
        switch (p.rcp) {
            case 0 -> { meta = ItemPfPart.LEG; n = 1; }
            case 1 -> { meta = ItemPfPart.SPINDLE; n = 2; }
            case 2, 3 -> { meta = ItemPfPart.TRIM; n = 4; }
            case 4 -> { meta = ItemPfPart.DRAWER; n = 1; }
            default -> { meta = ItemPfPart.DOOR; n = 1; }
        }
        ItemStack out = ItemPfPart.make(meta, n, g, wiredName());
        NBTTagCompound rec = ItemPfPart.rec(out);
        if (rec != null) rec.setString("note", p.rcp == 4 ? p.s("join") + " joints" : p.rcp >= 2 ? PRG[p.rcp] + " " + RCP[p.rcp] : "turned " + RPM[ix("s_rpm", 6)] + " rpm");
        if (!room(out)) return false;
        give(out);
        if (ctl.get("k_dust") == 1 && world.rand.nextInt(3) == 0) give(ItemMaterial.make(ItemMaterial.M.SAWDUST, 1));
        addResult(fmt("§a%d x %s §7grade %s · q %.0f%s", n, ItemPfPart.VARS.get(meta).label, g, p.v("q"), p.s("note").isEmpty() ? "" : " · " + p.s("note")));
        return true;
    }

    @Override
    protected void process(double dt) {
        Piece l = at(1), c = at(2);
        tV.add((float) (l != null && l.rcp <= 1 && running() ? surface(blankD(l.rcp), RPM[ix("s_rpm", 6)]) : 0));
        tCl.add((float) (c != null && c.rcp > 1 && running() && curTool >= 0 ? chipLoad(RFEED[ix("s_rfeed", 5)], SRPM[ix("s_srpm", 5)], FLUTES[curTool]) : 0));
        if (c != null && c.rcp > 1 && running()) {
            int total = gcode(c.rcp, join()).size();
            double full = Math.max(1, time(c, 2));
            prgLine = (int) clamp((1 - c.t / full) * total, 0, total - 1);
        }
    }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 1_500 + (ctl.get("k_dust") == 1 ? 3_000 : 0);
        Piece l = at(1), c = at(2);
        if (running() && l != null && l.rcp <= 1) w += 2_200;
        if (running() && c != null && c.rcp > 1) w += 9_000 + 3_000;                     // spindle + servo drives
        kwNow = w / 1000;
        return w;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zblank": return openStore(p, 0);
            case "zsheet": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push2(String id, EntityPlayer p) {
        switch (id) {
            case "sharpen": {
                if (at(1) != null && running()) return "§cThe lathe is turning - STOP first";
                gouge = 0; event("GOUGES SHARPENED (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.air_tool", 0.5f, 1.6f);
                return "§aGouges honed";
            }
            case "toolnew": {
                if (running()) return "§cSTOP before opening the tool carousel";
                int t = ix("s_tool", 6);
                wear[t] = 0;
                if (broken == t) broken = -1;
                event("NEW CUTTER in pocket " + TOOL[t] + " (" + who(p) + ")");
                return "§aNew " + TOOL[t] + " in its pocket - tool length measured";
            }
            case "home": {
                if (running()) return "§cRunning";
                curTool = -1; prgLine = 0;
                PackSounds.play(world, pos, "machine.servo", 0.6f, 0.9f);
                return "§aRouter homed (G28), tool returned to the carousel";
            }
            default: return null;
        }
    }

    @Override
    protected void panel2(boolean on) {
        Piece l = at(1), c = at(2);
        put("lathel", on && l != null && l.rcp <= 1 && running()); put("routl", on && c != null && c.rcp > 1 && running()); put("prepl", on && at(0) != null); put("qcl", on && at(3) != null);
        put("steadyl", on && ctl.get("k_steady") == 1); put("dustl", on && ctl.get("k_dust") == 1); put("brkl", powered() && broken >= 0);
        put("gougel", on && gouge > 0.8); put("catchl", on && lastRpmD > 6000);
        double cl = curTool >= 0 ? chipLoad(RFEED[ix("s_rfeed", 5)], SRPM[ix("s_srpm", 5)], FLUTES[curTool]) : 0;
        int band = curTool >= 0 ? clBand(curTool, cl) : 0;
        put("scorchl", on && band == 1); put("tearl", on && band >= 2);
        for (int t = 0; t < 6; t++) put("t" + (t + 1), on ? (broken == t ? 1 : curTool == t ? 2 : wear[t] > 0.8 ? 3 : 0) : 0);
        put("g_rpm", pct(RPM[ix("s_rpm", 6)], 3000)); put("g_srpm", pct(SRPM[ix("s_srpm", 5)], 24000)); put("g_gouge", pct(gouge, 1));
        put("g_tool", curTool >= 0 ? pct(wear[curTool], 1) : 0); put("g_cl", curTool >= 0 ? pct(cl, CL_HI[curTool] * 2) : 0);
        int r = rcp();
        double d = blankD(r) > 0 ? blankD(r) : 75;
        text("d_prg", PRG[r] + " " + RCP[r]);
        text("d_lathe", fmt("LATHE %d RPM %.1fM/S", RPM[ix("s_rpm", 6)], surface(d, RPM[ix("s_rpm", 6)])));
        text("d_router", fmt("SPDL %dK F%d", SRPM[ix("s_srpm", 5)] / 1000, RFEED[ix("s_rfeed", 5)]));
        text("d_tool", curTool < 0 ? "NO TOOL" : TOOL[curTool]);
        text("d_cl", curTool < 0 ? "CL -" : fmt("CL %.3fMM", cl));
        List<String> g = gcode(c != null ? c.rcp : r, join());
        text("d_gline", g.get(Math.min(g.size() - 1, Math.max(0, prgLine))).replaceAll("[^A-Z0-9 .:\\-/%+]", ""));
        text("d_msg", broken >= 0 ? "TOOL BROKEN" : !starve.isEmpty() && jobOn ? "STARVED" : results.isEmpty() ? "READY " + RCP[r] : results.get(0).replaceAll("§.", "").split(" ·")[0]);
    }

    @Override
    protected void alarms2(boolean on) {
        fault("brk", powered() && broken >= 0, AlarmManager.Sev.MAJOR, "CNC ROUTER CUTTER BROKEN at " + tag() + (broken >= 0 ? ": " + TOOL[broken] : "") + " - TOOL NEW");
        alarm("gouge", on && gouge > 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LATHE GOUGES DULL at " + tag() + " - SHARPEN");
        boolean dull = false;
        for (double w : wear) dull |= w > 0.8;
        alarm("dull", on && dull, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CNC ROUTER CUTTER WORN at " + tag() + " - see the TOOLS page");
    }

    @Override protected String[] tabs() { return new String[]{"OVERVIEW", "LATHE", "PROGRAM", "TOOLS"}; }

    @Override
    protected void page(Pg s, int page) {
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                s.pen("SURFACE m/s", 0x60FF90, 0, 20, 8, tV.get()).span("last 4 min");
                int rpm = RPM[ix("s_rpm", 6)];
                s.line(fmt("§7Spindle §f%d rpm §7· rest gap §f%d mm §7· steady rest %s §7· gouges §f%.0f %% §7· catches §f%d", rpm, REST[ix("s_rest", 3)], ctl.get("k_steady") == 1 ? "§aIN" : "§7out", gouge * 100, catches));
                for (int r = 0; r <= 1; r++) {
                    double d = blankD(r);
                    s.line(fmt("  §f%-8s §7D%.0f x %.0f mm · v %.1f m/s · rpm×D %.0f%s%s", RCP[r], d, blankL(r), surface(d, rpm), rpmD(d, rpm), rpmD(d, rpm) > 6000 ? fmt(" §cCATCH RISK %.0f %%", catchP(rpmD(d, rpm), REST[ix("s_rest", 3)]) * 100) : " §asafe",
                            blankL(r) / d > 12 ? " · L/D " + f0(blankL(r) / d) + (ctl.get("k_steady") == 1 ? " steady rest in" : " §6WHIPS") : ""));
                }
                s.bar("GOUGE", gouge, 1, gouge > 0.8 ? R : G, f0(gouge * 100) + " %");
                s.button("s_rpm", rpm + " RPM", Pg.PURPLE).button("s_rest", "REST " + REST[ix("s_rest", 3)] + " MM", Pg.PURPLE).button("k_steady", "STEADY REST", ctl.get("k_steady") == 1 ? Pg.GREEN : Pg.GREY).button("sharpen", "SHARPEN", Pg.GREY);
            }
            case 2 -> {
                s.pen("CHIP LOAD mm", 0xFFC040, 0, 0.6, Double.NaN, tCl.get()).span("last 4 min");
                Piece c = at(2);
                int r = c != null ? c.rcp : rcp();
                List<String> g = gcode(r, join());
                s.line(fmt("§7Program §f%s %s §7· spindle §f%d rpm §7· feed §f%d m/min §7· joinery §f%s §7· cycle ~%.0f s", PRG[r], RCP[r], SRPM[ix("s_srpm", 5)], RFEED[ix("s_rfeed", 5)], JOIN[join()], r > 1 ? cycle(r) : 30 + blankL(r) / 20));
                for (int i = 0; i < g.size(); i++) s.line((c != null && i == prgLine ? "§a> " : "§8  ") + g.get(i));
                s.button("s_rcp", RCP[rcp()], Pg.PURPLE).button("s_join", JOIN[join()], Pg.PURPLE).button("s_srpm", SRPM[ix("s_srpm", 5)] / 1000 + "K RPM", Pg.PURPLE).button("s_rfeed", RFEED[ix("s_rfeed", 5)] + " M/MIN", Pg.PURPLE).button("home", "HOME G28", Pg.GREY);
            }
            case 3 -> {
                int srpm = SRPM[ix("s_srpm", 5)], feed = RFEED[ix("s_rfeed", 5)];
                s.line(fmt("§7Carousel (spindle %d rpm, feed %d m/min) - chip load window per cutter:", srpm, feed));
                for (int t = 0; t < 6; t++) {
                    double cl = chipLoad(feed, srpm, FLUTES[t]);
                    int b = clBand(t, cl);
                    s.line(fmt("  %s%-18s §7D%.0f %dfl · CL %.3f (%.2f-%.2f) %s · limit %d rpm%s · wear %.0f %%", t == curTool ? "§a" : "§f", TOOL[t], TDIA[t], FLUTES[t], cl, CL_LO[t], CL_HI[t],
                            b == 0 ? "§aok" : b == 1 ? "§6SCORCH" : b == 2 ? "§6TEAR-OUT" : "§cSNAP", RPM_MAX[t], srpm > RPM_MAX[t] ? " §cOVER" : "", wear[t] * 100) + (broken == t ? " §cBROKEN" : ""));
                    s.bar(TOOL[t].substring(0, 2), wear[t], 1, broken == t ? R : wear[t] > 0.8 ? A : G, f0(wear[t] * 100) + " %");
                }
                s.button("s_tool", "POCKET " + TOOL[ix("s_tool", 6)].substring(0, 2), Pg.PURPLE).button("toolnew", "TOOL NEW", broken >= 0 ? Pg.RED : Pg.GREY).button("k_dust", "DUST", ctl.get("k_dust") == 1 ? Pg.GREEN : Pg.GREY);
            }
            default -> {
                mimicLine(s, 6, new String[]{"BLANK PREP", "LATHE", "CNC ROUTER", "QC GAUGE"}, new String[]{"zblank", "sharpen", "home", "zout"}, new int[]{0x8A6A30, 0xC08040, 0x4080C0, 0x30A050});
                s.box(4, 28, 20, 10, 0x8A6A30, "BLANKS/" + count(0, x -> true), "zblank");
                s.box(28, 28, 20, 10, 0x9A8050, "SHEETS/" + count(1, x -> true), "zsheet");
                s.box(52, 28, 20, 10, broken >= 0 ? 0xC03020 : 0x405070, "ATC/" + (curTool < 0 ? "-" : "T" + (curTool + 1)), "toolnew");
                s.box(76, 28, 20, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "zout");
                s.bar("GOUGE", gouge, 1, gouge > 0.8 ? R : G, f0(gouge * 100) + " %");
                s.bar("CUTTER", curTool < 0 ? 0 : wear[curTool], 1, G, curTool < 0 ? "-" : TOOL[curTool]);
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_rcp", RCP[rcp()], Pg.PURPLE).button("s_qty", "QTY " + QTY[ix("s_qty", QTY.length)], Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
    }

    double cycle(int r) { double t = 0; int tool = -1; for (int[] o : ops(r, join())) { if (o[0] != tool) { t += 8; tool = o[0]; } t += o[1] * 60.0 / RFEED[ix("s_rfeed", 5)]; } return t; }

    @Override
    protected void store2(NBTTagCompound t) {
        for (int i = 0; i < 6; i++) t.setDouble("wear" + i, wear[i]);
        t.setDouble("gouge", gouge); t.setInteger("curTool", curTool); t.setInteger("broken", broken); t.setInteger("catches", catches);
    }

    @Override
    protected void restore2(NBTTagCompound t) {
        for (int i = 0; i < 6; i++) wear[i] = t.getDouble("wear" + i);
        gouge = t.getDouble("gouge"); curTool = t.hasKey("curTool") ? t.getInteger("curTool") : -1; broken = t.hasKey("broken") ? t.getInteger("broken") : -1; catches = t.getInteger("catches");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // a 75 mm leg at 1500 rpm: 5.9 m/s, rpm×D 4429 - safe; at 3000 rpm 8858 - catch risk
        if (Math.abs(surface(75, 1500) - 5.89) > 0.02) bad.add(fmt("v(75 mm, 1500) = %.2f", surface(75, 1500)));
        if (catchP(rpmD(75, 1500), 3) > 0) bad.add("1500 rpm leg roughing should be safe");
        if (catchP(rpmD(75, 3000), 3) < 0.3) bad.add("3000 rpm leg roughing should be risky");
        if (latheQ(2, 3, 0, false) >= latheQ(6, 3, 0, false)) bad.add("torn grain at 2 m/s not worse than 6 m/s");
        if (latheQ(6, 3, 0, true) >= 80) bad.add("whip should cost grade A");
        // chip load: 4 m/min, 18k, 2 flutes = 0.111 mm - fine for T2, scorches nothing; 10 m/min 12k 2fl = 0.417 snaps T1
        double cl = chipLoad(4, 18000, 2);
        if (Math.abs(cl - 0.111) > 0.001) bad.add(fmt("chip load %.4f", cl));
        if (clBand(1, cl) != 0) bad.add("T2 at 0.111 mm should be in the window");
        if (clBand(0, chipLoad(10, 12000, 2)) != 3) bad.add("T1 at 0.417 mm should snap");
        if (clBand(5, chipLoad(2, 24000, 3)) != 1) bad.add("panel raiser at 2 m/min 24k should scorch");
        // programs: every router recipe has ops, the drawer box uses the dovetail cutter only with DOVETAIL joinery
        for (int r = 2; r < RCP.length; r++) if (ops(r, 0).length == 0) bad.add("no ops for " + RCP[r]);
        boolean dt = false; for (int[] o : ops(4, 0)) dt |= o[0] == 2;
        boolean dt2 = false; for (int[] o : ops(4, 1)) dt2 |= o[0] == 2;
        if (!dt || dt2) bad.add("dovetail cutter use by joinery");
        if (!gcode(5, 0).get(2).contains("M6 T6")) bad.add("raised door program should start with M6 T6: " + gcode(5, 0).get(2));
        if (RPM_MAX[5] >= SRPM[4]) bad.add("the panel raiser needs a tip-speed limit under max spindle");
        return bad;
    }
}
