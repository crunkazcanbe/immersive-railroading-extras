package com.dogpound.railmap.shape8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;
import java.util.function.Predicate;

/**
 * CNC Turn-Mill Machining Center (batch 8 #8): a 1000 mm swing turn-mill with an 8-pocket tool changer, 37 kW / 2000 N·m
 * spindle, flood coolant, chip conveyor and a Fanuc-style control with a real G-CODE PROGRAM EDITOR on its screen.
 * <ul>
 *   <li>Six programs O1001-O1006 (WHEELSET, CRANK + RODS, GEARBOX, SHAFT, BEARING, HYDRAULIC CYLINDER), each up to 10
 *   blocks: operation (G72 FACE, G71 ROUGH, G70 FINISH, BORE, G83 DRILL, G76 THREAD, MILL, M-code PRESS FIT), tool
 *   pocket T1-T8, spindle speed S (rpm), feed F (mm/rev), and the program's M08 flood coolant. Edit them in EDIT mode
 *   (INS / DEL / OP / TOOL / S± / F±), CHECK simulates them, TEMPLATE writes a safe starting program.</li>
 *   <li>Cutting is real metal-cutting maths: Vc = πDS/1000, power Pc = kc·ap·f·Vc/60000 against the spindle's power and
 *   torque curve (LOAD %), Taylor tool life V·T^n = C (carbide C 400, n 0.25; CBN much longer; dry -30 %), surface
 *   finish Ra = f²/8r (built-up edge below 80 m/min), cycle time L/(f·S). Over 110 % the control FEED HOLDs, past 140 %
 *   the insert breaks; a pocket with the wrong tool for the operation CRASHES.</li>
 *   <li>Tool life management: each pocket's insert wears; at 0 % a SISTER tool of the same type takes over; INSERT puts
 *   a new insert in the selected pocket from the crib (flint = carbide, diamond = CBN).</li>
 *   <li>Door interlock, REFerence return after power-up, SINGLE BLOCK, FEED / SPINDLE OVERRIDE, CYCLE START, FEED HOLD,
 *   RESET; chips fill the bin (EMPTY CHIPS gives Steel Scrap), coolant runs down (fill with a water bucket).</li>
 *   <li>Every part is probed at M30: all required operations, Ra within spec, no broken tool = a WHEELSET / POWER KIT
 *   (depot spares) or a Gearbox / Steel Shaft / Ball Bearing / Hydraulic Cylinder (industrial parts); else scrap.</li>
 * </ul>
 * 12 V + 480 V 3φ.
 */
public class TileCnc extends Shape8Tile {
    // ---- operations and tools ----------------------------------------------------------------------------------------------
    static final String[] OP = {"FACE", "ROUGH", "FINISH", "BORE", "DRILL", "THREAD", "MILL", "PRESS"};
    static final String[] OP_G = {"G72", "G71", "G70", "G85", "G83", "G76", "G01", "M130"};
    static final int[] OP_TOOL = {0, 0, 1, 2, 3, 4, 5, -1};
    static final double[] OP_AP = {2.0, 3.0, 0.4, 1.0, 0, 0.3, 2.0, 0};
    static final String[] TOOL = {"ROUGH CNMG", "FINISH VNMG", "BORING BAR", "DRILL", "THREAD", "END MILL"};
    static final double[] NOSE_R = {1.2, 0.8, 0.4, 0.8, 0.2, 0.8};
    static final double SPINDLE_KW = 37, TORQUE_NM = 2000, MAX_RPM = 3000;
    static final int POCKETS = 8, LINES = 10;
    static final int[] POCKET_TYPE = {0, 1, 2, 3, 4, 5, 0, 1};
    // ---- the six parts -------------------------------------------------------------------------------------------------------
    static final String[] PART = {"WHEELSET", "CRANK + RODS", "GEARBOX", "STEEL SHAFT", "BALL BEARING", "HYD CYLINDER"};
    static final double[] KC = {2100, 1900, 1950, 2000, 2000, 2000};
    static final double[] RA = {3.2, 1.6, 3.2, 1.6, 1.6, 1.6};
    /** required operations, in order */
    static final int[][] REQ = {{0, 1, 2, 3, 7}, {0, 1, 2, 4, 3}, {0, 1, 3, 6, 2}, {0, 1, 2, 5}, {0, 1, 3, 2}, {0, 1, 3, 5, 2}};
    /** per part, per op: diameter (mm) and effective cut length (mm, all passes) */
    static final double[][] D = {{900, 900, 900, 200, 0, 0, 0, 0}, {180, 180, 180, 120, 12, 0, 0, 0}, {240, 240, 240, 60, 0, 0, 240, 0}, {80, 80, 80, 0, 0, 80, 0, 0}, {90, 90, 90, 50, 0, 0, 0, 0}, {120, 120, 120, 90, 0, 120, 0, 0}};
    static final double[][] L = {{80, 120, 80, 100, 0, 0, 0, 0}, {140, 300, 260, 140, 300, 0, 0, 0}, {80, 160, 140, 60, 400, 0, 260, 0}, {40, 200, 180, 0, 0, 60, 0, 0}, {50, 120, 100, 60, 0, 0, 0, 0}, {60, 260, 220, 300, 0, 60, 0, 0}};

    // ---- saved -----------------------------------------------------------------------------------------------------------------
    final List<int[]>[] prog = newProgs();                 // each block: op, pocket (1-8), S rpm, F x1000
    final boolean[] m08 = new boolean[6];
    final double[] life = new double[POCKETS];
    final boolean[] cbn = new boolean[POCKETS];
    int sel, cur, opPick, pocketSel;
    boolean running, hold, sbkWait, refDone, partIn, wasPowered;
    int line, made, scrapped;
    double lineT, cycT, chips, coolant = 100, worstRa;
    int opsDone;
    String fail = "";
    final List<String> results = new ArrayList<>();
    // ---- live ------------------------------------------------------------------------------------------------------------------
    double load, rpm, vc, raLast, refT;
    String checkText = "";
    final Trend tLoad = new Trend(240), tRpm = new Trend(240), tLife = new Trend(240);

    @SuppressWarnings("unchecked")
    static List<int[]>[] newProgs() { List<int[]>[] p = new List[6]; for (int i = 0; i < 6; i++) p[i] = new ArrayList<>(); return p; }

    public TileCnc() {
        super(new Supply(Elec.Level.AC480), new String[]{"Stock / blanks in", "Insert crib (flint = carbide, diamond = CBN)", "Finished parts"}, new int[]{18, 9, 18}, new boolean[]{true, true});
        Arrays.fill(life, 100);
        ctl.set("s_fov", 2); ctl.set("s_sov", 1);
    }

    @Override protected boolean accepts(int k, ItemStack s) {
        if (k == 1) return s.getItem() == Items.FLINT || ore(s, "gemDiamond");
        return k == 0 && (prod(s, ItemShape8.Prod.WHEEL_CASTING) || prod(s, ItemShape8.Prod.AXLE_FORGING) || prod(s, ItemShape8.Prod.CRANK_FORGING) || prod(s, ItemShape8.Prod.ROD_FORGING)
                || prod(s, ItemShape8.Prod.GEAR_FORGING) || steel(s) || part(s, ItemPart.Part.SEAL));
    }

    /** what part p takes from the stock bin */
    @SuppressWarnings("unchecked")
    static Object[][] needs(int p) {
        Predicate<ItemStack> wc = s -> prod(s, ItemShape8.Prod.WHEEL_CASTING), ax = s -> prod(s, ItemShape8.Prod.AXLE_FORGING), cr = s -> prod(s, ItemShape8.Prod.CRANK_FORGING),
                rd = s -> prod(s, ItemShape8.Prod.ROD_FORGING), gr = s -> prod(s, ItemShape8.Prod.GEAR_FORGING), st = Shape8Tile::steel, se = s -> part(s, ItemPart.Part.SEAL);
        switch (p) {
            case 0: return new Object[][]{{wc, 2, "rough wheel castings"}, {ax, 1, "forged axle blank"}};
            case 1: return new Object[][]{{cr, 1, "forged crankshaft"}, {rd, 2, "forged con rods"}};
            case 2: return new Object[][]{{gr, 2, "gear blanks"}, {st, 1, "steel ingot"}};
            case 3: return new Object[][]{{st, 1, "steel ingot"}};
            case 4: return new Object[][]{{st, 1, "steel ingot"}};
            default: return new Object[][]{{st, 2, "steel ingots"}, {se, 1, "rubber seal"}};
        }
    }
    static ItemStack result(int p) {
        switch (p) {
            case 0: return ItemSpare.stack(ItemSpare.Spare.WHEELSET, 1);
            case 1: return ItemSpare.stack(ItemSpare.Spare.POWER_KIT, 1);
            case 2: return partOut(ItemPart.Part.GEARBOX, 1);
            case 3: return partOut(ItemPart.Part.SHAFT, 2);
            case 4: return partOut(ItemPart.Part.BEARING, 2);
            default: return partOut(ItemPart.Part.HYDRAULIC, 1);
        }
    }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    boolean editMode() { return ctl.get("s_mode") == 0; }
    boolean doorClosed() { return ctl.get("s_door") == 1; }
    boolean sbk() { return ctl.get("k_sbk") == 1; }
    double fov() { return new double[]{0.5, 0.75, 1.0, 1.2, 1.5}[ix("s_fov", 5)]; }
    double sov() { return new double[]{0.8, 1.0, 1.2}[ix("s_sov", 3)]; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    static String ono(int p) { return "O" + (1001 + p); }

    // ---- cutting maths (static: CHECK, the live cut and the self-test all use them) ----------------------------------------
    static double vc(double d, double s) { return Math.PI * d * s / 1000; }
    /** available spindle power (kW) at S rpm: torque-limited low down, power-limited above */
    static double avail(double s) { return Math.min(SPINDLE_KW, TORQUE_NM * 2 * Math.PI * s / 60 / 1000); }
    /** cutting power (kW) of an operation */
    static double power(int op, double kc, double d, double s, double f) {
        if (op == 7) return 0;
        double v = vc(d, s);
        if (op == 4) return f * v * d * kc / 240000;                          // drilling (Sandvik)
        return kc * OP_AP[op] * f * v / 60000;
    }
    /** Taylor tool life (min) */
    static double taylor(double v, boolean cbn, boolean coolant) { double c = (cbn ? 900 : 400) * (coolant ? 1 : 0.7), n = cbn ? 0.3 : 0.25; return Math.pow(c / Math.max(1, v), 1 / n); }
    /** theoretical Ra (µm) of a turned surface */
    static double ra(double f, double r, double v) { return f * f / (8 * r) * 1000 * (v < 80 ? 1.5 : 1); }
    /** cut time (real seconds) */
    static double time(int op, double len, double s, double f) { return op == 7 ? 20 : 60 * len / Math.max(1e-6, f * s); }

    /** CHECK: the program simulated, line by line; [0] = summary, then one line each */
    List<String> check(int p) {
        List<String> out = new ArrayList<>();
        List<int[]> pr = prog[p];
        double tot = 0, maxLoad = 0;
        int done = 0, next = 0;
        List<String> issues = new ArrayList<>();
        for (int i = 0; i < pr.size(); i++) {
            int[] b = pr.get(i);
            int op = b[0], pk = b[1] - 1;
            double s = b[2], f = b[3] / 1000.0, d = D[p][op], len = L[p][op];
            String why = "";
            if (op != 7 && (pk < 0 || pk >= POCKETS || POCKET_TYPE[pk] != OP_TOOL[op])) why = "WRONG TOOL T" + (pk + 1);
            if (op != 7 && d <= 0) why = "not on this part";
            double v = vc(d, s), pw = power(op, KC[p], d, s, f), ld = op == 7 ? 0 : pw / Math.max(0.01, avail(s)) * 100, t = d > 0 || op == 7 ? time(op, len, s, f) : 0;
            double lifeUse = op == 7 || d <= 0 ? 0 : t / 60 / taylor(v, pk >= 0 && pk < POCKETS && cbn[pk], m08[p]) * 100;
            double r = op == 2 || op == 3 ? ra(f, NOSE_R[OP_TOOL[op]], v) : 0;
            if (s > MAX_RPM) why = "S over " + (int) MAX_RPM;
            if (ld > 110) why = why.isEmpty() ? "OVERLOAD" : why;
            if (r > RA[p]) why = why.isEmpty() ? "Ra " + String.format(Locale.ROOT, "%.1f", r) + " > " + RA[p] : why;
            if (!why.isEmpty()) issues.add("N" + (i + 1) * 10 + " " + why);
            if (next < REQ[p].length && REQ[p][next] == op) { next++; done++; }
            tot += t; maxLoad = Math.max(maxLoad, ld);
            out.add(String.format(Locale.ROOT, "%sN%03d %s %-6s T%d S%d F%.2f §7Vc %.0f load %.0f%% %.0fs life %.1f%%%s%s",
                    why.isEmpty() ? "§f" : "§c", (i + 1) * 10, OP_G[op], OP[op], pk + 1, b[2], f, v, ld, t, lifeUse, r > 0 ? String.format(Locale.ROOT, " Ra %.2f", r) : "", why.isEmpty() ? (lifeUse > 100 ? " §6(wears out the insert - sister tool)" : "") : " §c" + why));
        }
        if (done < REQ[p].length) issues.add("missing " + OP[REQ[p][done]] + " (needs " + reqText(p) + ")");
        out.add(0, issues.isEmpty() ? String.format(Locale.ROOT, "§aCHECK OK §7- cycle %.0f s real (%.0f s here), max load %.0f %%%s", tot, tot / Shape8Config.cncSpeedup, maxLoad, m08[p] ? "" : " §e(dry - no M08)")
                : "§cCHECK: " + String.join("; ", issues));
        return out;
    }

    static String reqText(int p) { StringBuilder b = new StringBuilder(); for (int o : REQ[p]) b.append(b.length() == 0 ? "" : " > ").append(OP[o]); return b.toString(); }

    /** a safe starting program for part p */
    void template(int p) {
        List<int[]> pr = prog[p];
        pr.clear();
        for (int op : REQ[p]) pr.add(defaults(p, op));
        m08[p] = true;
    }

    /** the recommended block for op on part p (also what INS starts a block with) */
    int[] defaults(int p, int op) {
        int pk = 0;
        if (op == 7) pk = 0;
        else for (int i = 0; i < POCKETS; i++) if (POCKET_TYPE[i] == OP_TOOL[op]) { pk = i + 1; break; }
        double d = Math.max(1, D[p][op]);
        double v = new double[]{170, 170, 160, 120, 80, 60, 150, 0}[op];
        double s = Math.min(MAX_RPM, Math.max(10, Math.round(v * 1000 / (Math.PI * d))));
        double f;
        switch (op) {
            case 0: f = 0.30; break;
            case 1: f = 0.35; break;
            case 2: case 3: f = Math.floor(Math.sqrt(0.7 * RA[p] * 8 * NOSE_R[OP_TOOL[op]] / 1000) * 100) / 100; break;
            case 4: f = 0.15; break;
            case 5: f = 1.50; break;
            case 6: f = 0.10; break;
            default: f = 0; s = 0;
        }
        if (op != 7) while (power(op, KC[p], d, s, f) / avail(s) > 0.85 && f > 0.06) f -= 0.02;
        return new int[]{op, pk, (int) s, (int) Math.round(f * 1000)};
    }

    // ---- once a second -----------------------------------------------------------------------------------------------------
    @Override protected double watts() {
        if (!live()) return 0;
        return 3000 + (running && !hold ? load / 100 * avail(rpm) * 1000 + 2500 : 0) + (refT > 0 ? 4000 : 0);
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        if (!powered() && wasPowered) refDone = false;
        wasPowered = powered();
        if (refT > 0 && --refT <= 0) { refDone = true; note("REFERENCE RETURN complete - X, Z, C, turret homed"); }
        if (running && (!on || estop() || dcsEsd)) { abort(!on ? "power lost" : estop() ? "EMERGENCY STOP" : "DCS factory ESD"); }
        if (running && !doorClosed()) { if (!hold) { hold = true; event("DOOR OPENED - feed hold, spindle stopped"); } }
        load = 0; vc = 0;
        if (running && !hold && !sbkWait) cutStep();
        if (!running || hold) rpm *= 0.5;
        if (ctl.get("k_eject") == 1 && on) eject();
        tLoad.add((float) load); tRpm.add((float) rpm); tLife.add((float) (activePocket() >= 0 ? life[activePocket()] : Float.NaN));
        alarms(on);
        panel(on);
        if (running && !hold && load > 0 && world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.lathe", 0.5f, 0.7f + (float) Math.min(1.0, rpm / 2000));
    }

    int activePocket() {
        if (!running || line >= prog[sel].size()) return -1;
        int[] b = prog[sel].get(line);
        return b[0] == 7 ? -1 : sister(b[1] - 1);
    }

    /** the pocket to cut with: the programmed one, or a sister of the same type when it is worn out */
    int sister(int pk) {
        if (pk < 0 || pk >= POCKETS) return pk;
        if (life[pk] > 0) return pk;
        for (int i = 0; i < POCKETS; i++) if (i != pk && POCKET_TYPE[i] == POCKET_TYPE[pk] && life[i] > 0) return i;
        return pk;
    }

    void cutStep() {
        List<int[]> pr = prog[sel];
        if (line >= pr.size()) { endCycle(); return; }
        int[] b = pr.get(line);
        int op = b[0];
        double sp = Shape8Config.cncSpeedup;
        if (op == 7) {                                                                     // M130 press-fit (wheels on the axle)
            lineT += sp;
            rpm = 0;
            if (lineT >= time(7, 0, 0, 0)) {
                boolean bored = (opsDone & (1 << 3)) != 0;
                if (!bored) fail = fail.isEmpty() ? "press-fit on unbored wheels" : fail;
                note("M130 PRESS FIT - " + (bored ? "force chart inside the window" : "§cno bore - interference wrong"));
                PackSounds.play(world, pos, "machine.press", 0.8f, 0.8f);
                nextLine(op);
            }
            return;
        }
        int pk0 = b[1] - 1, pk = sister(pk0);
        if (pk != pk0 && lineT == 0) note("TOOL LIFE: T" + (pk0 + 1) + " worn out - sister tool T" + (pk + 1) + " called");
        if (pk < 0 || pk >= POCKETS || POCKET_TYPE[pk] != OP_TOOL[op] || D[sel][op] <= 0) {
            if (Shape8Config.toolBreakage) { if (pk >= 0 && pk < POCKETS) life[pk] = 0; crash("WRONG TOOL / COLLISION at N" + (line + 1) * 10 + ": T" + (pk + 1) + " is a " + (pk >= 0 && pk < POCKETS ? TOOL[POCKET_TYPE[pk]] : "empty pocket") + " - " + OP[op] + " needs a " + TOOL[OP_TOOL[op]]); }
            else { hold = true; event("WRONG TOOL at N" + (line + 1) * 10 + " - feed hold"); }
            return;
        }
        if (life[pk] <= 0) { hold = true; event("TOOL T" + (pk + 1) + " WORN OUT - no sister tool: INSERT a new insert"); return; }
        double s = Math.min(MAX_RPM, b[2] * sov()), f = b[3] / 1000.0 * fov(), d = D[sel][op];
        rpm = s; vc = vc(d, s);
        double pw = power(op, KC[sel], d, s, f);
        load = pw / Math.max(0.01, avail(s)) * 100 * (coolant > 0 || !m08[sel] ? 1 : 1.05);
        if (load > 140 && Shape8Config.toolBreakage) { life[pk] = 0; crash(String.format(Locale.ROOT, "SPINDLE OVERLOAD %.0f %% - insert BROKEN in T%d at N%d", load, pk + 1, (line + 1) * 10)); return; }
        if (load > 110) { hold = true; AlarmManager.get(world).raise(world, akey("ovl"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "SPINDLE OVERLOAD %.0f %% at CNC %s - feed hold (lower F or the feed override)", load, tag()), pos, false); event(String.format(Locale.ROOT, "SPINDLE OVERLOAD %.0f %% - FEED HOLD", load)); return; }
        boolean cool = m08[sel] && coolant > 0;
        double tNeed = time(op, L[sel][op], s, f);
        double dt = Math.min(sp, tNeed - lineT);
        lineT += dt;
        life[pk] = Math.max(0, life[pk] - dt / 60 / taylor(vc, cbn[pk], cool) * 100);
        if (cool) coolant = Math.max(0, coolant - 0.05 * dt / sp);
        chips += op == 4 ? f * vc * d / 4 * 7.85e-3 * dt / 60 : OP_AP[op] * f * vc * 7.85e-3 * dt / 60;      // MRR (cm³/min) × 7.85 g/cm³
        if (chips >= 200) { hold = true; event("CHIP BIN FULL - EMPTY CHIPS"); }
        if (lineT >= tNeed - 1e-6) {
            if (op == 2 || op == 3) {
                double r = ra(f, NOSE_R[OP_TOOL[op]], vc) * (life[pk] < 15 ? 1.4 : 1) * (load > 90 ? 1.3 : 1);
                raLast = r; worstRa = Math.max(worstRa, r);
                if (r > RA[sel] && fail.isEmpty()) fail = String.format(Locale.ROOT, "%s Ra %.2f > %.1f", OP[op], r, RA[sel]);
            }
            if (!cool && op == 2 && fail.isEmpty() && world.rand.nextDouble() < 0.35) fail = "size out (thermal growth, dry)";
            nextLine(op);
        }
    }

    void nextLine(int op) {
        int need = 0; while (need < REQ[sel].length && (opsDone & (1 << REQ[sel][need])) != 0) need++;
        if (need < REQ[sel].length && REQ[sel][need] == op) opsDone |= 1 << op;
        line++; lineT = 0;
        if (sbk() && line < prog[sel].size()) sbkWait = true;
    }

    void endCycle() {
        running = false; hold = false; sbkWait = false;
        boolean all = true; for (int o : REQ[sel]) if ((opsDone & (1 << o)) == 0) all = false;
        if (!all && fail.isEmpty()) { int i = 0; while ((opsDone & (1 << REQ[sel][i])) != 0) i++; fail = "missing " + OP[REQ[sel][i]] + " (or out of order)"; }
        ItemStack out = fail.isEmpty() ? result(sel) : scrapOut(1);
        if (!give(out)) { running = true; hold = true; event("PARTS BIN FULL - empty it, then CYCLE START"); return; }
        partIn = false;
        String r = fail.isEmpty() ? String.format(Locale.ROOT, "§a%s %s PASS §7- worst Ra %.2f µm, %.0f s", ono(sel), PART[sel], worstRa, cycT) : "§c" + ono(sel) + " " + PART[sel] + " SCRAP: " + fail;
        if (fail.isEmpty()) made++; else scrapped++;
        results.add(0, r); while (results.size() > 14) results.remove(results.size() - 1);
        event(r.replaceAll("§.", ""));
        PackSounds.play(world, pos, fail.isEmpty() ? "ui.beep_ok" : "ui.beep_error", 0.8f, 1f);
    }

    void crash(String why) {
        fail = why; running = false; hold = false; sbkWait = false; rpm = 0;
        partIn = false; scrapped++;
        give(scrapOut(1));
        AlarmManager.get(world).raise(world, akey("crash"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CNC " + tag() + ": " + why, pos, false);
        event("ALARM " + why);
        results.add(0, "§c" + ono(sel) + " " + PART[sel] + " SCRAP: " + why);
        PackSounds.play(world, pos, "machine.clunk", 1.2f, 1.4f);
    }

    void abort(String why) {
        if (!running) return;
        running = false; hold = false; sbkWait = false;
        if (partIn) { scrapped++; give(scrapOut(1)); results.add(0, "§c" + ono(sel) + " aborted (" + why + ") - the part in the chuck is scrap"); }   // ponytail: no un-machining - any abort scraps the loaded stock
        partIn = false;
        event("CYCLE ABORTED: " + why);
    }

    void alarms(boolean on) {
        alarm("cool", on && coolant < 10, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "COOLANT LOW at CNC " + tag() + " - fill it (water bucket on the tank)");
        alarm("chips", on && chips >= 200, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CHIP BIN FULL at CNC " + tag() + " - EMPTY CHIPS");
        boolean worn = false; for (double l : life) if (l <= 0) worn = true;
        alarm("tool", on && worn, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "TOOL LIFE EXPIRED at CNC " + tag() + " - put new inserts in (crib: flint = carbide, diamond = CBN)");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "CNC " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    String blockText(int p, int i) {
        if (i < 0 || i >= prog[p].size()) return "";
        int[] b = prog[p].get(i);
        return b[0] == 7 ? String.format(Locale.ROOT, "N%03d M130 PRESS FIT", (i + 1) * 10) : String.format(Locale.ROOT, "N%03d T%02d %s S%d F%.2f", (i + 1) * 10, b[1], OP_G[b[0]], b[2], b[3] / 1000.0);
    }

    void panel(boolean on) {
        int ap = activePocket();
        put("run", on && running && !hold && !sbkWait); put("hold", on && running && (hold || sbkWait)); put("sbkl", on && sbk()); put("m08l", on && running && m08[sel] && coolant > 0);
        put("doorl", on && doorClosed()); put("refl", on && refDone); put("ovl", on && load > 100); put("editl", on && editMode()); put("meml", on && !editMode()); put("esdl", powered() && dcsEsd);
        boolean worn = false; for (double l : life) if (l < 10) worn = true;
        put("toolw", on && worn); put("chipl", on && chips >= 160); put("cooll", on && coolant < 15); put("fulll", on && outFree() == 0); put("partl", on && partIn);
        for (int i = 0; i < POCKETS; i++) put("pk" + i, on ? (life[i] <= 0 ? 1 : i == ap ? 2 : life[i] < 15 ? 3 : 0) : 0);
        put("g_load", (int) Math.round(Math.min(150, load))); put("g_rpm", (int) Math.round(rpm / MAX_RPM * 100)); put("g_cool", (int) Math.round(coolant)); put("g_chip", (int) Math.round(chips / 2));
        put("g_life", ap >= 0 ? (int) Math.round(life[ap]) : pocketSel >= 0 ? (int) Math.round(life[pocketSel]) : 0);
        text("d_prog", running ? String.format(Locale.ROOT, "%s N%03d", ono(sel), (line + 1) * 10) : String.format(Locale.ROOT, "%s %s", ono(sel), editMode() ? "EDIT" : "MEM"));
        text("d_line", running ? blockText(sel, line) : blockText(sel, cur));
        text("d_load", String.format(Locale.ROOT, "LOAD %.0f%%", load));
        text("d_rpm", String.format(Locale.ROOT, "S%.0f VC%.0f", rpm, vc));
        text("d_feed", String.format(Locale.ROOT, "FOV %.0f%% SOV %.0f%%", fov() * 100, sov() * 100));
        text("d_tool", String.format(Locale.ROOT, "T%d %s %.0f%%", (ap >= 0 ? ap : pocketSel) + 1, cbn[ap >= 0 ? ap : pocketSel] ? "CBN" : "CARB", life[ap >= 0 ? ap : pocketSel]));
        text("d_cyc", String.format(Locale.ROOT, "CYC %d:%02d PC %d", (int) cycT / 60, (int) cycT % 60, made));
        text("d_msg", !refDone ? "REF RETURN REQUIRED" : running ? (hold ? "FEED HOLD" : sbkWait ? "SINGLE BLOCK - CS" : PART[sel]) : fail.isEmpty() ? "READY " + PART[sel] : "ALM " + fail.toUpperCase(Locale.ROOT));
        if (running && !hold && !sbkWait) cycT += 1;
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) abort("EMERGENCY STOP"); return estop() ? "§cE-STOP - spindle and axes stopped" : "§aE-stop released"; }
        if (id.equals("s_mode") && running) return "§cCannot leave MEM mode during a cycle";
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zin": return openStore(p, 0);
            case "zcrib": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            case "zcool": {
                if (p == null) return "§7Coolant is filled by hand";
                ItemStack h = p.getHeldItemMainhand();
                if (h.getItem() != Items.WATER_BUCKET) return String.format(Locale.ROOT, "§7Coolant tank %.0f %% - hold a water bucket to top it up (it mixes the concentrate in)", coolant);
                if (coolant > 95) return "§7The coolant tank is full";
                coolant = Math.min(100, coolant + 25);
                if (!p.isCreative()) p.setHeldItem(net.minecraft.util.EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
                return String.format(Locale.ROOT, "§aCoolant topped up to %.0f %%", coolant);
            }
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        List<int[]> pr = prog[sel];
        switch (id) {
            case "cs": {
                if (estop()) return "§cE-STOP is in";
                if (dcsEsd) return "§cDCS factory ESD active";
                if (running && (hold || sbkWait)) { if (!doorClosed()) return "§cClose the door"; hold = false; sbkWait = false; AlarmManager.get(world).clear(akey("ovl")); return "§aCycle resumed"; }
                if (running) return "§7Running";
                if (editMode()) return "§cSwitch MODE to MEM to run";
                if (!refDone) return "§cREF RETURN first (axes not homed since power-up)";
                if (!doorClosed()) return "§cDoor OPEN - the interlock holds the cycle";
                if (pr.isEmpty()) return "§c" + ono(sel) + " is empty - write it in EDIT (or TEMPLATE)";
                if (chips >= 200) return "§cChip bin full";
                for (Object[] n : needs(sel)) { @SuppressWarnings("unchecked") Predicate<ItemStack> f = (Predicate<ItemStack>) n[0]; if (count(0, f) < (int) n[1]) return "§c" + PART[sel] + " needs " + n[1] + " " + n[2] + " in the stock bin"; }
                if (!room(result(sel))) return "§cThe finished-parts bin is full";
                for (Object[] n : needs(sel)) { @SuppressWarnings("unchecked") Predicate<ItemStack> f = (Predicate<ItemStack>) n[0]; take(0, f, (int) n[1]); }
                partIn = true; running = true; hold = false; sbkWait = false; line = 0; lineT = 0; cycT = 0; opsDone = 0; worstRa = 0; fail = "";
                event("CYCLE START " + ono(sel) + " " + PART[sel] + " (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.door_close", 0.6f, 1f);
                return "§aCycle start " + ono(sel);
            }
            case "fh": if (!running) return "§7No cycle"; hold = true; return "§eFEED HOLD";
            case "reset": if (running) abort("RESET by " + who(p)); hold = false; fail = ""; AlarmManager.get(world).clear(akey("ovl")); AlarmManager.get(world).clear(akey("crash")); return "§7Reset";
            case "ref": if (running) return "§cCycle running"; if (!doorClosed()) return "§cClose the door"; refT = 8; return "§bReference return - homing X, Z, C and the turret (8 s)";
            case "chips": { int n = (int) Math.floor(chips / 50); if (n <= 0) return String.format(Locale.ROOT, "§7%.0f kg of chips - not worth a skip yet (50 kg)", chips); if (!give(scrapOut(n))) return "§cParts bin full"; chips -= n * 50; return "§aChip skip emptied: " + n + " Steel Scrap"; }
            case "psel": pocketSel = (pocketSel + 1) % POCKETS; return String.format(Locale.ROOT, "§7Pocket T%d %s - %s %.0f %%", pocketSel + 1, TOOL[POCKET_TYPE[pocketSel]], cbn[pocketSel] ? "CBN" : "carbide", life[pocketSel]);
            case "insert": {
                if (running && activePocket() == pocketSel && !hold) return "§cThat tool is cutting - FEED HOLD first";
                boolean dia = count(1, s -> ore(s, "gemDiamond")) > 0 && (cbn[pocketSel] || count(1, s -> s.getItem() == Items.FLINT) == 0);
                if (dia) take(1, s -> ore(s, "gemDiamond"), 1);
                else if (take(1, s -> s.getItem() == Items.FLINT, 1).isEmpty()) return "§cThe insert crib is empty (flint = carbide insert, diamond = CBN)";
                life[pocketSel] = 100; cbn[pocketSel] = dia;
                note("NEW " + (dia ? "CBN" : "carbide") + " insert in T" + (pocketSel + 1));
                return "§aNew " + (dia ? "CBN" : "carbide") + " insert in T" + (pocketSel + 1) + " (" + TOOL[POCKET_TYPE[pocketSel]] + ")";
            }
            case "pprev": case "pnext": if (running) return "§cCycle running"; sel = Math.floorMod(sel + (id.equals("pnext") ? 1 : -1), 6); cur = 0; checkText = ""; return "§7" + ono(sel) + " " + PART[sel];
            case "check": { List<String> c = check(sel); checkText = c.get(0); return checkText; }
            default: break;
        }
        // ---- the program editor (EDIT mode only) ----
        if (!Arrays.asList("up", "down", "ins", "del", "op", "tool", "sp", "sm", "fp", "fm", "m08", "tmpl", "clr").contains(id)) return null;
        if (!editMode()) return "§cProgram editing needs MODE = EDIT";
        if (running) return "§cCycle running";
        checkText = "";
        switch (id) {
            case "up": cur = Math.max(0, cur - 1); return "§7" + blockText(sel, cur);
            case "down": cur = Math.min(Math.max(0, pr.size() - 1), cur + 1); return "§7" + blockText(sel, cur);
            case "ins": {
                if (pr.size() >= LINES) return "§cProgram full (" + LINES + " blocks)";
                int at = pr.isEmpty() ? 0 : cur + 1;
                pr.add(at, defaults(sel, opPick)); cur = at;
                return "§aInserted " + blockText(sel, cur);
            }
            case "del": if (pr.isEmpty()) return "§7Empty"; pr.remove(cur); cur = Math.max(0, Math.min(cur, pr.size() - 1)); return "§7Block deleted";
            case "op": {
                opPick = (opPick + 1) % OP.length;
                if (!pr.isEmpty()) { int[] d = defaults(sel, opPick); pr.set(cur, d); return "§e" + blockText(sel, cur); }
                return "§7INS will insert " + OP_G[opPick] + " " + OP[opPick];
            }
            case "tool": { if (pr.isEmpty()) return "§7Empty"; int[] b = pr.get(cur); b[1] = b[1] % POCKETS + 1; return "§e" + blockText(sel, cur) + " §7(" + TOOL[POCKET_TYPE[b[1] - 1]] + ")"; }
            case "sp": case "sm": { if (pr.isEmpty()) return "§7Empty"; int[] b = pr.get(cur); b[2] = (int) Math.max(10, Math.min(MAX_RPM, Math.round(b[2] * (id.equals("sp") ? 1.1 : 1 / 1.1)))); return "§e" + blockText(sel, cur); }
            case "fp": case "fm": { if (pr.isEmpty()) return "§7Empty"; int[] b = pr.get(cur); int step = b[0] == 5 ? 250 : 10; b[3] = Math.max(10, Math.min(3000, b[3] + (id.equals("fp") ? step : -step))); return "§e" + blockText(sel, cur); }
            case "m08": m08[sel] = !m08[sel]; return "§e" + ono(sel) + (m08[sel] ? " M08 flood coolant ON" : " runs DRY (M09)");
            case "tmpl": template(sel); cur = 0; event("TEMPLATE loaded into " + ono(sel) + " (" + who(p) + ")"); return "§aTemplate program written to " + ono(sel) + " - CHECK it, tune S / F";
            case "clr": pr.clear(); cur = 0; return "§7" + ono(sel) + " cleared";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("CNC Turn-Mill Machining Center " + tag(), (running ? (hold ? "§eHOLD " : "§aRUN ") : editMode() ? "§bEDIT " : "§7MEM ") + "§f" + ono(sel) + " " + PART[sel] + String.format(Locale.ROOT, " · made %d scrap %d", made, scrapped), page,
                "PROGRAM", "EDIT", "TOOLS", "TRENDS", "PARTS", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§b%s %s §7- needs §f%s §7· Ra ≤ %.1f µm · %s §7· mode %s", ono(sel), PART[sel], reqText(sel), RA[sel], m08[sel] ? "§aM08" : "§eDRY", editMode() ? "§bEDIT" : "§7MEM (switch to EDIT)"));
                List<int[]> pr = prog[sel];
                for (int i = 0; i < pr.size(); i++) s.line((i == cur ? "§e> " : "§7  ") + blockText(sel, i));
                if (pr.isEmpty()) s.line("§8  (empty program - INS adds a block, TEMPLATE writes a safe one)");
                s.line("§7  N" + (pr.size() + 1) * 10 + " M30");
                s.line("§7INS inserts: §f" + OP_G[opPick] + " " + OP[opPick] + (checkText.isEmpty() ? "" : "   " + checkText));
                s.button("pprev", "< PROG", Pg.GREY).button("pnext", "PROG >", Pg.GREY).button("up", "UP", Pg.GREY).button("down", "DOWN", Pg.GREY).button("check", "CHECK", Pg.CYAN)
                        .button("ins", "INS", Pg.GREEN).button("del", "DEL", Pg.RED).button("op", "OP", Pg.PURPLE).button("tool", "TOOL", Pg.PURPLE).button("m08", "M08", m08[sel] ? Pg.GREEN : Pg.GREY)
                        .button("sm", "S -", Pg.BLUE).button("sp", "S +", Pg.BLUE).button("fm", "F -", Pg.BLUE).button("fp", "F +", Pg.BLUE).button("tmpl", "TEMPLATE", Pg.AMBER)
                        .button("s_mode", editMode() ? "MODE EDIT" : "MODE MEM", Pg.PURPLE).button("clr", "CLEAR", Pg.GREY);
            }
            case 2 -> {
                for (int i = 0; i < POCKETS; i++) {
                    s.line(String.format(Locale.ROOT, "%sT%d §f%-12s §7%s §f%3.0f %%%s", i == pocketSel ? "§e> " : "§7  ", i + 1, TOOL[POCKET_TYPE[i]], cbn[i] ? "CBN    " : "carbide", life[i], life[i] <= 0 ? " §cEXPIRED" : life[i] < 15 ? " §6low" : i == activePocket() ? " §acutting" : ""));
                }
                s.line(String.format(Locale.ROOT, "§7Insert crib: §f%d §7carbide (flint), §f%d §7CBN (diamond) · sister tools T7 = T1, T8 = T2", count(1, x -> x.getItem() == Items.FLINT), count(1, x -> ore(x, "gemDiamond"))));
                for (int i = 0; i < POCKETS; i++) if (i < 4) s.bar("T" + (i + 1), life[i], 100, life[i] < 15 ? R : G, f0(life[i]) + " %");
                s.button("psel", "POCKET T" + (pocketSel + 1), Pg.PURPLE).button("insert", "NEW INSERT", Pg.GREEN).button("zcrib", "CRIB", Pg.GREY);
            }
            case 3 -> {
                s.pen("LOAD %", 0xFF6060, 0, 150, 100, tLoad.get()).pen("S rpm", 0x60C0FF, 0, MAX_RPM, Double.NaN, tRpm.get()).pen("TOOL LIFE %", 0x60FF60, 0, 100, Double.NaN, tLife.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Spindle §f%.0f rpm §7· Vc §f%.0f m/min §7· load §f%.0f %% §7of §f%.1f kW §7available · last Ra §f%.2f µm", rpm, vc, load, avail(rpm), raLast));
                s.button("cs", "CYCLE START", Pg.GREEN).button("fh", "FEED HOLD", Pg.AMBER).button("s_fov", "FEED " + Math.round(fov() * 100) + "%", Pg.BLUE).button("s_sov", "SPINDLE " + Math.round(sov() * 100) + "%", Pg.BLUE).button("reset", "RESET", Pg.RED);
            }
            case 4 -> {
                s.line(String.format(Locale.ROOT, "§7Parts made §a%d §7· scrapped §c%d §7· chips §f%.0f kg §7· coolant §f%.0f %%", made, scrapped, chips, coolant));
                for (String r : results) s.line(r);
                if (results.isEmpty()) s.line("§8(no parts yet)");
                s.button("chips", "EMPTY CHIPS", Pg.GREY).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> logLines(s);
            default -> {
                int ap = activePocket();
                for (int i = 0; i < POCKETS; i++) {
                    double a = i * Math.PI * 2 / POCKETS;
                    s.box(12 + Math.cos(a) * 9 - 3, 20 + Math.sin(a) * 15 - 3, 6, 6, life[i] <= 0 ? 0xC03020 : i == ap ? 0x30C060 : life[i] < 15 ? 0xC08010 : 0x405870, "T" + (i + 1), "psel");
                }
                s.box(30, 10, 22, 20, running && !hold ? 0x2A8A50 : running ? 0xC08010 : Gy, "SPINDLE/" + f0(rpm) + " rpm/" + f0(load) + "%", "fh");
                s.box(56, 12, 16, 16, partIn ? 0x8A7A5A : 0x303438, "CHUCK/" + (partIn ? PART[sel] : "empty"), "cs");
                s.box(30, 36, 16, 10, coolant < 15 ? 0xC08010 : 0x3A6A9A, "COOLANT/" + f0(coolant) + "%", "zcool");
                s.box(50, 36, 20, 10, chips >= 160 ? 0xC08010 : 0x5A5A5A, "CHIPS/" + f0(chips) + "kg", "chips");
                s.box(76, 6, 22, 12, doorClosed() ? 0x2A70D0 : 0xC08010, "DOOR/" + (doorClosed() ? "CLOSED" : "OPEN"), "s_door");
                s.box(76, 22, 22, 10, !refDone ? 0xC08010 : 0x2A8A50, "REF/" + (refDone ? "HOMED" : "REQUIRED"), "ref");
                s.box(76, 36, 22, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "PARTS/" + made, "zout");
                s.pipe(21, 20, 30, 20, 0x808890, running); s.pipe(52, 20, 56, 20, 0x808890, running && !hold); s.pipe(38, 30, 38, 36, 0x40A0E0, running && m08[sel] && !hold); s.pipe(60, 28, 60, 36, 0x808080, running && !hold);
                s.line("§7" + (running ? "§a" + blockText(sel, line) + String.format(Locale.ROOT, " §7(%.0f / %.0f s)", lineT, line < prog[sel].size() ? time(prog[sel].get(line)[0], L[sel][prog[sel].get(line)[0]], prog[sel].get(line)[2] * sov(), prog[sel].get(line)[3] / 1000.0 * fov()) : 0) : "§7" + (fail.isEmpty() ? "Ready" : "§cLast: " + fail)));
                s.bar("LOAD", load, 150, load > 100 ? R : load > 85 ? A : G, f0(load) + " %");
                s.bar("TOOL", ap >= 0 ? life[ap] : 0, 100, ap >= 0 && life[ap] < 15 ? A : G, ap >= 0 ? "T" + (ap + 1) + " " + f0(life[ap]) + " %" : "-");
                s.button("cs", "CYCLE START", Pg.GREEN).button("fh", "FEED HOLD", Pg.AMBER).button("reset", "RESET", Pg.RED).button("ref", "REF RETURN", Pg.BLUE).button("k_sbk", "SINGLE BLOCK", sbk() ? Pg.GREEN : Pg.GREY)
                        .button("pprev", "< PROG", Pg.GREY).button("pnext", "PROG >", Pg.GREY).button("s_door", doorClosed() ? "DOOR CLOSED" : "DOOR OPEN", Pg.PURPLE).button("s_mode", editMode() ? "MODE EDIT" : "MODE MEM", Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "CNC machining center " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s %s · %s · load %.0f %% · made %d scrap %d", ono(sel), PART[sel], running ? (hold ? "HOLD" : "RUN N" + (line + 1) * 10) : "idle", load, made, scrapped);
    }
    @Override public int wiredLamp() { return !live() ? 3 : !fail.isEmpty() || hold ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("program", ono(sel)); m.put("running", running); m.put("load", load); m.put("made", made); m.put("scrap", scrapped); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        for (int p = 0; p < 6; p++) {
            int[] a = new int[prog[p].size() * 4];
            for (int i = 0; i < prog[p].size(); i++) System.arraycopy(prog[p].get(i), 0, a, i * 4, 4);
            t.setIntArray("prog" + p, a);
            t.setBoolean("m08_" + p, m08[p]);
        }
        for (int i = 0; i < POCKETS; i++) { t.setDouble("life" + i, life[i]); t.setBoolean("cbn" + i, cbn[i]); }
        t.setIntArray("n", new int[]{sel, cur, opPick, pocketSel, line, made, scrapped, opsDone});
        t.setIntArray("b", new int[]{running ? 1 : 0, hold ? 1 : 0, sbkWait ? 1 : 0, refDone ? 1 : 0, partIn ? 1 : 0});
        t.setDouble("lineT", lineT); t.setDouble("cycT", cycT); t.setDouble("chips", chips); t.setDouble("coolant", coolant); t.setDouble("worstRa", worstRa);
        t.setString("fail", fail); t.setString("res", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        for (int p = 0; p < 6; p++) {
            prog[p].clear();
            int[] a = t.getIntArray("prog" + p);
            for (int i = 0; i + 3 < a.length; i += 4) prog[p].add(new int[]{a[i], a[i + 1], a[i + 2], a[i + 3]});
            m08[p] = t.getBoolean("m08_" + p);
        }
        for (int i = 0; i < POCKETS; i++) { life[i] = t.hasKey("life" + i) ? t.getDouble("life" + i) : 100; cbn[i] = t.getBoolean("cbn" + i); }
        int[] n = t.getIntArray("n");
        if (n.length >= 8) { sel = n[0]; cur = n[1]; opPick = n[2]; pocketSel = n[3]; line = n[4]; made = n[5]; scrapped = n[6]; opsDone = n[7]; }
        int[] b = t.getIntArray("b");
        if (b.length >= 5) { running = b[0] == 1; hold = b[1] == 1; sbkWait = b[2] == 1; refDone = b[3] == 1; partIn = b[4] == 1; }
        lineT = t.getDouble("lineT"); cycT = t.getDouble("cycT"); chips = t.getDouble("chips"); coolant = t.hasKey("coolant") ? t.getDouble("coolant") : 100; worstRa = t.getDouble("worstRa");
        fail = t.getString("fail");
        results.clear(); for (String r : t.getString("res").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        // Ra = f²/8r: 0.1 mm/rev with a 0.8 mm nose = 1.56 µm
        if (Math.abs(ra(0.1, 0.8, 200) - 1.5625) > 1e-6) bad.add("Ra formula");
        // Taylor: carbide at 200 m/min lasts (400/200)^4 = 16 min; faster wears quicker; dry wears quicker
        if (Math.abs(taylor(200, false, true) - 16) > 1e-6) bad.add("Taylor tool life");
        if (taylor(300, false, true) >= taylor(200, false, true) || taylor(200, false, false) >= taylor(200, false, true)) bad.add("tool life trends");
        if (avail(10) >= avail(500) || avail(3000) != SPINDLE_KW) bad.add("spindle power curve");
        // every part's TEMPLATE program passes its own CHECK (right tools, no overload, Ra in spec, ops in order)
        TileCnc c = new TileCnc();
        for (int p = 0; p < 6; p++) {
            c.template(p);
            String r = c.check(p).get(0);
            if (!r.contains("CHECK OK")) bad.add(PART[p] + " template: " + r.replaceAll("§.", ""));
            if (result(p).isEmpty() && com.dogpound.railmap.proxy.CommonProxy.part != null) bad.add(PART[p] + " has no result");
        }
        // a program missing its finish pass fails CHECK; a wrong tool fails CHECK
        c.template(3); c.prog[3].remove(2);
        if (c.check(3).get(0).contains("CHECK OK")) bad.add("a shaft with no FINISH passes CHECK");
        c.template(3); c.prog[3].get(1)[1] = 3;
        if (c.check(3).get(0).contains("CHECK OK")) bad.add("ROUGH with the boring bar passes CHECK");
        if (OP.length != OP_G.length || OP.length != OP_TOOL.length || OP.length != OP_AP.length) bad.add("op tables");
        return bad;
    }
}
