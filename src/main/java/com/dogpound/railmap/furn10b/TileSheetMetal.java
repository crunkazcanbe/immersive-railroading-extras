package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.*;
import java.util.function.Predicate;

/**
 * Sheet Metal Shop (batch 10 #6): guillotine shear, CNC turret punch, 100 t press brake, spot welder, roll-forming /
 * hinge-curling line, zinc die-casting cell and a plating line - appliance shells, cabinet hinges, drawer slides and
 * knobs for the furniture factory.
 * <ul>
 *   <li>SHEAR: blade clearance (% of the 1.2 mm sheet) against the ideal for the steel; burr height grows with the
 *   mismatch and the blade's wear - over 0.10 mm is a reject. REGRIND the blade.</li>
 *   <li>CNC PUNCH: hits per minute vs positional error (sheet slip); tool wear, 3x faster dry (LUBE key); a worn tool
 *   pulls slugs. TOOL CHANGE.</li>
 *   <li>PRESS BRAKE: air-bend tonnage P = 1.42·Rm·t²/V·L (kN); springback ≈ 90°·K·(V / 8t) - mild steel ~1°, stainless
 *   ~2.5°. OVERBEND so the part springs back to 90° ± 1°. Too small a V-die overloads the 100 t brake.</li>
 *   <li>SPOT WELD: nugget diameter grows with current and weld time; the tip mushrooms with every weld (lower current
 *   density) - DRESS it. Under 4√t is a cold weld, over 6√t is expulsion.</li>
 *   <li>FORMING: roll-forming speed vs twist / flare (slides), knuckle curl (hinges).</li>
 *   <li>DIE CAST + PLATING (knobs): the die wants 180-230 °C (DIE HEAT key; shots heat it); the bath plates at a current
 *   density for a time - thickness = J·t·rate: brass 6-10 µm, chrome 0.3-0.6 µm at 40-50 °C, black oxide 0.5-2.5 µm.
 *   Too high a current density burns the deposit.</li>
 * </ul>
 * 12 V + 480 V 3φ (shear, turret, brake hydraulics, a 60 kVA welder, the die-cast cell and plating rectifiers).
 */
public class TileSheetMetal extends F10Tile {
    static final String[] PROD = {"METAL SHELL", "HINGES", "SLIDES", "KNOBS"};
    static final String[] ST = {"SHEAR", "CNC PUNCH", "PRESS BRAKE", "SPOT WELD", "FORMING", "DIE CAST", "PLATING"};
    static final int SHEAR = 0, PUNCH = 1, BRAKE = 2, WELD = 3, FORM = 4, CAST = 5, PLATE = 6;
    static final int[][] ROUTE = {{SHEAR, PUNCH, BRAKE, WELD}, {SHEAR, PUNCH, FORM}, {SHEAR, FORM}, {CAST, PLATE}};
    static final int[] YIELD = {1, 4, 2, 2};
    static final String[] MAT = {"MILD", "STAINLESS"}, FIN = {"BRASS", "CHROME", "BLACK"};
    static final int[] CLEAR = {3, 6, 9, 12}, HPM = {200, 400, 600, 800}, VDIE = {6, 8, 10, 12}, OB = {0, 1, 2, 3, 4}, KA = {6, 8, 10, 12}, CYC = {5, 10, 15, 20}, RF = {10, 20, 30, 40};
    static final double[] AMP = {1, 2, 4, 8};
    static final int[] PMIN = {5, 10, 20, 40};
    static final double T = 1.2;                                         // sheet thickness, mm
    static final String[] DEFECT = {"burr", "slug pull / hole position", "bend angle", "cold weld", "weld expulsion", "twist / flare", "cold shut", "die soldering", "plating thin", "plating thick / burnt", "milky chrome"};

    // ---- saved ---------------------------------------------------------------------------------------------------------
    int prod = -1, step, grade, defect = -1, mat, fin, finished;
    double t, blade = 100, tool = 100, tip = 6.0, dieT = 25, bathT = 22, anode;
    boolean wait;
    String rec = "";
    final int[] defects = new int[DEFECT.length];
    // ---- live ----------------------------------------------------------------------------------------------------------
    double tons, lastAngle = Double.NaN, lastNugget = Double.NaN, lastBurr = Double.NaN, lastUm = Double.NaN;
    final Trend tTon = new Trend(240), tDie = new Trend(240), tBath = new Trend(240), tTip = new Trend(240);

    public TileSheetMetal() {
        super(new Supply(Elec.Level.AC480), new String[]{"Sheet + bar stock (iron / steel ingots, steel sheet)", "Die-cast + plating stock (nuggets / zinc, gold nugget / copper, nickel / quartz, coal)", "Parts out"},
                new int[]{18, 18, 18}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_clear", "1"}, {"s_hpm", "1"}, {"s_vdie", "1"}, {"s_ob", "1"}, {"s_ka", "2"}, {"s_cyc", "1"}, {"s_rf", "0"}, {"s_amp", "2"}, {"s_pmin", "2"}, {"k_lube", "1"}, {"k_auto", "1"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    // ---- materials -----------------------------------------------------------------------------------------------------
    static boolean mild(ItemStack s) { return s.getItem() == Items.IRON_INGOT || ore(s, "ingotIron"); }
    static boolean stainless(ItemStack s) { return steel(s) || ore(s, "plateSteel", "plateSteelCold", "plateStainlessSteel", "ingotStainlessSteel"); }
    static boolean castMetal(ItemStack s) { return s.getItem() == Items.IRON_NUGGET || ore(s, "ingotZinc", "nuggetZinc", "nuggetIron"); }
    static boolean brass(ItemStack s) { return s.getItem() == Items.GOLD_NUGGET || ore(s, "ingotCopper", "ingotBrass", "nuggetGold"); }
    static boolean chrome(ItemStack s) { return s.getItem() == Items.QUARTZ || ore(s, "ingotNickel", "ingotChrome", "ingotChromium", "gemQuartz"); }
    static boolean blackOx(ItemStack s) { return s.getItem() == Items.COAL || ore(s, "coal", "charcoal", "dustCoal"); }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? mild(s) || stainless(s) : k == 1 && (castMetal(s) || brass(s) || chrome(s) || blackOx(s)); }

    int product() { return ix("s_prod", PROD.length); }
    @Override protected String recipeSel() { return "s_prod"; }
    @Override protected String[] recipeNames() { return PROD; }
    @Override public boolean busy() { return prod >= 0; }
    int station() { return prod < 0 ? -1 : ROUTE[prod][step]; }

    // ---- the physics (static: the self-test runs it) --------------------------------------------------------------------
    /** ideal shear clearance (% of t) for a steel */
    static double idealClear(int mat) { return mat == 1 ? 10 : 7; }
    /** burr height (mm) from the clearance and the blade condition (% sharp) */
    static double burr(double clear, int mat, double blade) { return 0.02 + 0.009 * Math.abs(clear - idealClear(mat)) + 0.0012 * (100 - blade); }
    /** turret positional error (mm) at hits per minute (sheet slip) */
    static double punchErr(int hpm) { return 0.02 + 0.00012 * (hpm - 200); }
    /** air-bend force, kN: UTS MPa, t mm, V-die mm, bend length m */
    static double brakeKn(double uts, double t, double v, double len) { return 1.42 * uts * t * t / v * len; }
    static double uts(int mat) { return mat == 1 ? 620 : 400; }
    /** springback in degrees of a 90° air bend */
    static double springback(int mat, double v, double t) { return 90 * (mat == 1 ? 0.028 : 0.011) * (v / (8 * t)); }
    /** spot weld nugget diameter (mm) from the current (kA), weld cycles (60 Hz), tip face (mm), steel */
    static double nugget(double ka, int cyc, double tip, int mat) { return 0.55 * ka * (6.0 / tip) * Math.sqrt(cyc / 10.0) * (mat == 1 ? 1.15 : 1.0); }
    /** plating thickness (µm) from the current density (A/dm²) and minutes */
    static double plate(int fin, double amp, double min) { return fin == 0 ? 0.12 * amp * min : fin == 1 ? 0.0075 * amp * min : 0.05 * min; }
    static double[] window(int fin) { return fin == 0 ? new double[]{5, 12, 6, 10} : fin == 1 ? new double[]{0.25, 0.8, 0.3, 0.6} : new double[]{0.5, 2.5, 0.8, 2.0}; }
    /** highest current density each bath takes before the deposit burns (black oxide is not plated: amps do nothing) */
    static double maxAmp(int fin) { return fin == 0 ? 4.5 : fin == 1 ? 9 : 99; }

    // ---- power ---------------------------------------------------------------------------------------------------------
    @Override protected double watts() {
        if (!live()) return 0;
        double w = 12_000;
        int st = station();
        if (prod >= 0 && !wait && !estop()) w += switch (st) { case SHEAR -> 15_000; case PUNCH -> 22_000; case BRAKE -> 18_000 + tons * 40; case WELD -> 60_000; case FORM -> 15_000; case CAST -> 30_000; default -> AMP[ix("s_amp", 4)] * 600 + 2000; };
        if (ctl.get("k_dieht") == 1) w += 9_000;
        if (ctl.get("k_bath") == 1) w += 6_000;
        return w;
    }

    // ---- the shop, once a second ----------------------------------------------------------------------------------------
    @Override
    protected void run(boolean on) {
        double sp = sp();
        // die and bath heaters
        double dieGoal = on && ctl.get("k_dieht") == 1 ? 250 : 25;
        dieT += (dieGoal - dieT) * 0.004 * sp;
        double bathGoal = on && ctl.get("k_bath") == 1 ? 46 : 22;
        bathT += (bathGoal - bathT) * 0.003 * sp;
        tons = 0;
        if (on && prod >= 0 && !wait) {
            int st = station();
            if (st == BRAKE) tons = brakeKn(uts(mat), T, VDIE[ix("s_vdie", 4)], 0.6) / 9.81;
            if (st == BRAKE && tons > 100) { fault(2, "PRESS BRAKE OVERLOAD " + Math.round(tons) + " t in a " + VDIE[ix("s_vdie", 4)] + " mm die"); }
            else {
                t -= sp;
                if (st == CAST && world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.press", 0.4f, 1.6f);
                if (st == WELD && world.rand.nextInt(3) == 0 && world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.FIREWORKS_SPARK, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.3, 3, 0.1, 0.05, 0.1, 0.05);
                if (t <= 0) finishStation(st);
            }
        }
        tTon.add((float) tons); tDie.add((float) dieT); tBath.add((float) bathT); tTip.add((float) tip);
        alarm("blade", on && blade < 25, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SHEAR BLADE DULL (" + Math.round(blade) + " %) at " + wiredName() + " - REGRIND");
        alarm("tool", on && tool < 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "TURRET PUNCH TOOL WORN (" + Math.round(tool) + " %) at " + wiredName() + " - TOOL CHANGE");
        alarm("tip", on && tip > 7.2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, fmt("WELD TIPS MUSHROOMED (%.1f mm) at %s - DRESS", tip, wiredName()));
        alarm("bath", on && fin == 1 && prod == 3 && (bathT < 40 || bathT > 50), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, fmt("CHROME BATH %.0f °C at %s - wants 40-50 °C (BATH HEAT key)", bathT, wiredName()));
        panel(on);
    }

    void fault(int code, String text) {
        event(text);
        alarm("ovl", true, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, text + " at " + wiredName() + " - job held, change the die (V-DIE) and START");
        wait = true;
    }

    void finishStation(int st) {
        Random r = world.rand;
        String note;
        switch (st) {
            case SHEAR -> {
                double c = CLEAR[ix("s_clear", 4)], b = burr(c, mat, blade);
                lastBurr = b;
                blade = Math.max(0, blade - 0.6 * (mat == 1 ? 1.6 : 1));
                if (b > 0.10) bad(0); else if (b > 0.06) grade = 1;
                note = fmt("sheared, clearance %.0f %% burr %.3f mm", c, b);
                PackSounds.play(world, pos, "machine.mill_bang", 0.6f, 1.3f);
            }
            case PUNCH -> {
                int hpm = HPM[ix("s_hpm", 4)];
                double e = punchErr(hpm);
                tool = Math.max(0, tool - (ctl.get("k_lube") == 1 ? 0.4 : 1.2) * (prod == 0 ? 2 : 1));
                if (e > 0.1 || tool < 20 && r.nextDouble() < (20 - tool) / 25) bad(1); else if (e > 0.06) grade = 1;
                note = fmt("punched at %d hpm, error %.3f mm, tool %.0f %%", hpm, e, tool);
                PackSounds.play(world, pos, "machine.press", 0.5f, 1.8f);
            }
            case BRAKE -> {
                double v = VDIE[ix("s_vdie", 4)], sb = springback(mat, v, T), ang = 90 + OB[ix("s_ob", 5)] - sb + r.nextGaussian() * 0.15;
                lastAngle = ang;
                double d = Math.abs(ang - 90);
                if (d > 1) bad(2); else if (d > 0.5) grade = 1;
                note = fmt("bent 4 x, springback %.1f°, angle %.1f°", sb, ang);
                PackSounds.play(world, pos, "machine.jack", 0.6f, 0.9f);
            }
            case WELD -> {
                double dn = nugget(KA[ix("s_ka", 4)], CYC[ix("s_cyc", 4)], tip, mat) + r.nextGaussian() * 0.12, lo = 4 * Math.sqrt(T), hi = 6 * Math.sqrt(T), mid = 5 * Math.sqrt(T);
                lastNugget = dn;
                tip = Math.min(9, tip + 8 * 0.012);
                if (dn < lo) bad(3); else if (dn > hi) bad(4); else if (Math.abs(dn - mid) > 0.6) grade = 1;
                note = fmt("8 spots, nugget %.1f mm (%.1f-%.1f)", dn, lo, hi);
                PackSounds.play(world, pos, "machine.welding", 0.7f, 1.1f);
            }
            case FORM -> {
                double tw = 0.05 * RF[ix("s_rf", 4)] * (ctl.get("k_lube") == 1 ? 1 : 1.4) + r.nextGaussian() * 0.08;
                if (tw > 1.5) bad(5); else if (tw > 1.0) grade = 1;
                note = prod == 1 ? fmt("knuckles curled, twist %.2f°", tw) : fmt("roll-formed at %d m/min, twist %.2f°", RF[ix("s_rf", 4)], tw);
                PackSounds.play(world, pos, "machine.lathe", 0.5f, 1.2f);
            }
            case CAST -> {
                if (dieT < 160 && r.nextDouble() < (160 - dieT) / 80) bad(6); else if (dieT > 250 && r.nextDouble() < 0.5) bad(7); else if (dieT < 180 || dieT > 230) grade = 1;
                dieT += 6;
                note = fmt("2 knobs shot, die %.0f °C", dieT);
            }
            default -> {                                                     // PLATE
                double a = AMP[ix("s_amp", 4)], um = plate(fin, a, PMIN[ix("s_pmin", 4)]);
                double[] wdw = window(fin);
                lastUm = um;
                if (a > maxAmp(fin)) bad(9);
                else if (fin == 1 && (bathT < 40 || bathT > 50) && r.nextDouble() < 0.7) bad(10);
                else if (um < wdw[0]) bad(8); else if (um > wdw[1]) bad(9);
                else if (um < wdw[2] || um > wdw[3]) grade = 1;
                note = fmt("%s %.2f µm at %.0f A/dm² %d min, bath %.0f °C", FIN[fin], um, a, PMIN[ix("s_pmin", 4)], bathT);
                PackSounds.play(world, pos, "machine.bubbles", 0.5f, 1.4f);
            }
        }
        rec += (rec.isEmpty() ? "" : "; ") + note;
        note(ST[st] + ": " + note + (defect >= 0 ? " - " + DEFECT[defect].toUpperCase(Locale.ROOT) : ""));
        step++;
        if (step >= ROUTE[prod].length) { finish(); return; }
        if (defect >= 0 && F10bConfig.realisticScrap) { finish(); return; }   // a reject leaves the line at once
        if (!enterStation()) { wait = true; return; }
        wait = !auto();
    }

    void bad(int d) { if (defect < 0) defect = d; }

    /** set up the next station's time (and take its consumables); false = it cannot start */
    boolean enterStation() {
        int st = station();
        double time = switch (st) {
            case SHEAR -> 20;
            case PUNCH -> (prod == 0 ? 24 : 6) * 60.0 / HPM[ix("s_hpm", 4)] + 8;
            case BRAKE -> 24;
            case WELD -> 24;
            case FORM -> prod == 1 ? 30 : 2.4 / RF[ix("s_rf", 4)] * 60 + 10;
            case CAST -> 15;
            default -> PMIN[ix("s_pmin", 4)] * 60.0;
        };
        if (st == PLATE) {
            fin = ix("s_fin", 3);
            if (anode < 1) {
                Predicate<ItemStack> f = fin == 0 ? TileSheetMetal::brass : fin == 1 ? TileSheetMetal::chrome : TileSheetMetal::blackOx;
                if (take(1, f, 1).isEmpty()) { note("PLATING: no " + new String[]{"brass anode (gold nugget / copper)", "nickel-chrome salts (quartz / nickel)", "black oxide salts (coal)"}[fin] + " - job held"); return false; }
                anode += fin == 0 ? 4 : 8;
            }
            anode -= 2;
        }
        t = time;
        return true;
    }

    void finish() {
        int p = prod, n = YIELD[p];
        boolean scrap = defect >= 0 && F10bConfig.realisticScrap;
        ItemStack out = scrap ? scrapOut(1) : ItemFurnPart.make(part(p), defect >= 0 ? "B" : grade == 0 ? "A" : "B");
        if (!scrap) out.setCount(n);
        if (!give(out)) { wait = true; step = Math.min(step, ROUTE[p].length - 1); note("OUTPUT FULL - job held"); return; }
        if (scrap) { defects[defect]++; reject(PROD[p] + " REJECT: " + DEFECT[defect] + " (" + rec + ")"); }
        else { finished++; jobDone(PROD[p], n + " x " + part(p).label + " grade " + (grade == 0 ? "A" : "B") + " - " + rec); }
        prod = -1; step = 0; defect = -1; grade = 0; rec = ""; wait = false;
        PackSounds.play(world, pos, "machine.clunk", 0.5f, 1.2f);
    }

    ItemFurnPart.Part part(int p) {
        return switch (p) { case 0 -> ItemFurnPart.Part.METAL_SHELL; case 1 -> ItemFurnPart.Part.HINGE; case 2 -> ItemFurnPart.Part.SLIDE;
            default -> new ItemFurnPart.Part[]{ItemFurnPart.Part.KNOB_BRASS, ItemFurnPart.Part.KNOB_CHROME, ItemFurnPart.Part.KNOB_BLACK}[fin]; };
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    @Override
    protected String start(EntityPlayer p) {
        if (!live()) return "§cNo power";
        if (prod >= 0) {
            if (!wait) return "§eRunning: " + PROD[prod] + " at " + ST[station()];
            AlarmManager.get(world).clear(akey("ovl"));
            if (station() == BRAKE && brakeKn(uts(mat), T, VDIE[ix("s_vdie", 4)], 0.6) / 9.81 > 100) return "§cStill over 100 t in this die - pick a bigger V-DIE";
            if (t <= 0 && !enterStation()) return "§cThe " + ST[station()] + " cannot start - see the log";
            wait = false;
            return "§a" + ST[station()] + " cycling";
        }
        if (outFree() == 0) return "§cParts bin full";
        int pr = product();
        mat = ix("s_mat", 2);
        if (pr == 3) { if (take(1, TileSheetMetal::castMetal, 1).isEmpty()) return "§cKnobs need an iron nugget / zinc in the die-cast bin"; }
        else if (take(0, mat == 1 ? TileSheetMetal::stainless : TileSheetMetal::mild, 1).isEmpty()) return "§c" + PROD[pr] + " needs " + (mat == 1 ? "a steel ingot / sheet (STAINLESS)" : "an iron ingot (MILD)") + " in the stock bin";
        prod = pr; step = 0; grade = 0; defect = -1; rec = ""; fin = ix("s_fin", 3); t = 0;
        if (!enterStation()) { wait = true; return "§eJob loaded, held"; }
        wait = false;
        note("START " + PROD[pr] + (pr == 3 ? " " + FIN[fin] : " " + MAT[mat]) + " (" + who(p) + ")");
        PackSounds.play(world, pos, "grid.motor_start", 0.5f, 1f);
        return "§a" + PROD[pr] + " started at the " + ST[station()];
    }

    @Override
    protected String stop(EntityPlayer p) {
        if (prod < 0) return "§7Idle";
        wait = true;
        return "§eHeld after this step: " + PROD[prod] + " at " + ST[station()];
    }

    @Override protected void onEstop() { if (prod >= 0) wait = true; }

    @Override
    protected String act(String id, EntityPlayer p) {
        switch (id) {
            case "next": if (prod < 0) return "§7No job"; if (!wait) return "§7Cycling already"; return start(p);
            case "regrind": if (prod >= 0 && station() == SHEAR && !wait) return "§cThe shear is cutting"; blade = 100; event("SHEAR BLADES reground (" + who(p) + ")"); PackSounds.play(world, pos, "machine.lathe", 0.5f, 1.6f); return "§aShear blades reground";
            case "toolchg": if (prod >= 0 && station() == PUNCH && !wait) return "§cThe turret is punching"; tool = 100; event("TURRET TOOLS changed (" + who(p) + ")"); return "§aPunch + die changed";
            case "dress": tip = 6.0; note("WELD TIPS dressed"); PackSounds.play(world, pos, "machine.air_tool", 0.5f, 1.4f); return "§aElectrode tips dressed back to 6 mm";
            case "scrapjob": if (prod < 0) return "§7No job"; reject(PROD[prod] + " pulled off the line by " + who(p)); prod = -1; step = 0; defect = -1; wait = false; return "§7Job scrapped";
            default: return null;
        }
    }

    // ---- panel + screen --------------------------------------------------------------------------------------------------
    void panel(boolean on) {
        int st = station();
        for (int i = 0; i < ST.length; i++) put("st" + i, on && st == i ? (wait ? 3 : 1) : 0);
        put("runl", on && prod >= 0 && !wait); put("waitl", on && prod >= 0 && wait); put("lubel", on && ctl.get("k_lube") == 1);
        put("bladel", on && blade < 25); put("tooll", on && tool < 20); put("tipl", on && tip > 7.2); put("ovll", on && tons > 90);
        put("diel", on && dieT >= 180 && dieT <= 230); put("bathl", on && bathT >= 40 && bathT <= 50); put("rejl", on && defect >= 0);
        put("g_blade", (int) Math.round(blade)); put("g_tool", (int) Math.round(tool)); put("g_ton", (int) Math.round(tons)); put("g_tip", (int) Math.round((tip - 6) / 3 * 100));
        put("g_die", (int) Math.round(Math.min(100, dieT / 3))); put("g_bath", (int) Math.round(Math.min(100, bathT * 1.5))); put("g_job", prod < 0 ? 0 : (int) Math.round(100.0 * step / ROUTE[prod].length));
        text("d_job", prod < 0 ? "IDLE " + PROD[product()] : cut(PROD[prod] + " " + ST[st] + (wait ? " HOLD" : " " + Math.max(0, Math.round(t / sp())) + "S"), 22));
        text("d_shear", Double.isNaN(lastBurr) ? "BURR --" : fmt("BURR %.3f MM", lastBurr));
        text("d_brake", Double.isNaN(lastAngle) ? fmt("SB %.1f V%d", springback(ix("s_mat", 2), VDIE[ix("s_vdie", 4)], T), VDIE[ix("s_vdie", 4)]) : fmt("ANGLE %.1f SB %.1f", lastAngle, springback(mat, VDIE[ix("s_vdie", 4)], T)));
        text("d_weld", Double.isNaN(lastNugget) ? fmt("TIP %.1f MM", tip) : fmt("NUG %.1f TIP %.1f", lastNugget, tip));
        text("d_plate", Double.isNaN(lastUm) ? FIN[ix("s_fin", 3)] + " " + fmt("%.0fC", bathT) : fmt("%.2fUM %.0fC", lastUm, bathT));
        text("d_made", fmt("GOOD %d REJ %d", made, scrapped));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Sheet Metal Shop " + tag(), (prod >= 0 ? (wait ? "§eHOLD " : "§aRUN ") + PROD[prod] + " · " + ST[station()] : "§7idle · " + PROD[product()]) + fmt(" §f· good %d rej %d", made, scrapped), page,
                "MIMIC", "SHEAR + PUNCH", "BRAKE + WELD", "CAST + PLATE", "QC", "BUS", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                double c = CLEAR[ix("s_clear", 4)];
                s.line(fmt("§7Shear: clearance §f%.0f %% §7of 1.2 mm (ideal %.0f %% for %s) · predicted burr §f%.3f mm §7· blade §f%.0f %%", c, idealClear(ix("s_mat", 2)), MAT[ix("s_mat", 2)], burr(c, ix("s_mat", 2), blade), blade));
                s.line(fmt("§7Turret: §f%d hpm §7· position error §f%.3f mm §7(0.10 limit) · tool §f%.0f %% §7· lube %s", HPM[ix("s_hpm", 4)], punchErr(HPM[ix("s_hpm", 4)]), tool, ctl.get("k_lube") == 1 ? "§aON" : "§cDRY (3x wear)"));
                s.bar("BLADE", blade, 100, blade < 25 ? R : G, fmt("%.0f %%", blade)).bar("TOOL", tool, 100, tool < 20 ? R : G, fmt("%.0f %%", tool)).bar("BURR", burr(c, ix("s_mat", 2), blade), 0.15, burr(c, ix("s_mat", 2), blade) > 0.1 ? R : G, fmt("%.3f mm", burr(c, ix("s_mat", 2), blade)));
                s.button("s_mat", MAT[ix("s_mat", 2)], Pg.PURPLE).button("s_clear", "CLEAR " + (int) c + "%", Pg.PURPLE).button("s_hpm", HPM[ix("s_hpm", 4)] + " HPM", Pg.BLUE).button("k_lube", "LUBE", ctl.get("k_lube") == 1 ? Pg.GREEN : Pg.GREY)
                        .button("regrind", "REGRIND", Pg.AMBER).button("toolchg", "TOOL CHANGE", Pg.AMBER);
            }
            case 2 -> {
                s.pen("BRAKE t", 0xFFB020, 0, 120, 100, tTon.get()).pen("TIP mm", 0x60C0FF, 5.5, 9, 7.2, tTip.get()).span("last 4 min");
                double v = VDIE[ix("s_vdie", 4)], kn = brakeKn(uts(ix("s_mat", 2)), T, v, 0.6), sb = springback(ix("s_mat", 2), v, T);
                s.line(fmt("§7Press brake: V-die §f%.0f mm §7(%.1f t) · tonnage §f%.1f t §7of 100 · springback §f%.2f° §7· overbend §f%d° §7-> lands at §f%.1f°", v, v / T, kn / 9.81, sb, OB[ix("s_ob", 5)], 90 + OB[ix("s_ob", 5)] - sb));
                double dn = nugget(KA[ix("s_ka", 4)], CYC[ix("s_cyc", 4)], tip, ix("s_mat", 2));
                s.line(fmt("§7Spot welder: §f%d kA %d cyc §7· tip §f%.2f mm §7· nugget §f%.1f mm §7(cold < %.1f, expulsion > %.1f)", KA[ix("s_ka", 4)], CYC[ix("s_cyc", 4)], tip, dn, 4 * Math.sqrt(T), 6 * Math.sqrt(T)));
                s.button("s_vdie", "V-DIE " + (int) v, Pg.PURPLE).button("s_ob", "OVERBEND " + OB[ix("s_ob", 5)], Pg.PURPLE).button("s_ka", KA[ix("s_ka", 4)] + " KA", Pg.BLUE).button("s_cyc", CYC[ix("s_cyc", 4)] + " CYC", Pg.BLUE)
                        .button("dress", "DRESS TIPS", Pg.AMBER).button("s_rf", "ROLL " + RF[ix("s_rf", 4)] + " M/MIN", Pg.BLUE);
            }
            case 3 -> {
                s.pen("DIE °C", 0xFF8030, 0, 300, 205, tDie.get()).pen("BATH °C", 0x60FF60, 0, 70, 45, tBath.get()).span("last 4 min");
                int f = ix("s_fin", 3);
                double um = plate(f, AMP[ix("s_amp", 4)], PMIN[ix("s_pmin", 4)]);
                double[] w = window(f);
                s.line(fmt("§7Die cast: die §f%.0f °C §7(180-230) · heater %s", dieT, ctl.get("k_dieht") == 1 ? "§aON" : "§8off"));
                s.line(fmt("§7Plating: §f%s §7at §f%.0f A/dm² §7for §f%d min §7-> §f%.2f µm §7(window %.2f-%.2f, grade A %.2f-%.2f) · bath §f%.0f °C §7· anode %.0f", FIN[f], AMP[ix("s_amp", 4)], PMIN[ix("s_pmin", 4)], um, w[0], w[1], w[2], w[3], bathT, anode));
                if (AMP[ix("s_amp", 4)] > maxAmp(f)) s.line("§cThat current density burns a " + FIN[f] + " deposit (max " + maxAmp(f) + " A/dm²)");
                s.bar("PLATE µm", um, w[1] * 1.3, um < w[0] || um > w[1] ? R : um < w[2] || um > w[3] ? A : G, fmt("%.2f µm", um));
                s.button("s_fin", FIN[f], Pg.PURPLE).button("s_amp", AMP[ix("s_amp", 4)] + " A/DM2", Pg.BLUE).button("s_pmin", PMIN[ix("s_pmin", 4)] + " MIN", Pg.BLUE)
                        .button("k_dieht", "DIE HEAT", ctl.get("k_dieht") == 1 ? Pg.GREEN : Pg.GREY).button("k_bath", "BATH HEAT", ctl.get("k_bath") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 4 -> {
                qcLines(s);
                StringBuilder b = new StringBuilder("§7Defects: ");
                for (int i = 0; i < DEFECT.length; i++) if (defects[i] > 0) b.append("§f").append(DEFECT[i]).append(" §c").append(defects[i]).append("  ");
                s.line(b.toString());
                s.button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> busPage(s);
            case 6 -> logLines(s);
            default -> {
                int st = station();
                String[] lab = {"SHEAR", "PUNCH", "BRAKE", "WELD", "FORM", "CAST", "PLATE"};
                double[][] xy = {{14, 6}, {30, 6}, {46, 6}, {62, 6}, {46, 26}, {14, 34}, {34, 34}};
                for (int i = 0; i < ST.length; i++)
                    s.box(xy[i][0], xy[i][1], 13, 11, st == i ? (wait ? 0xC08010 : 0x30A050) : 0x404850, lab[i] + "/" + (i == SHEAR ? fmt("%.0f%%", blade) : i == PUNCH ? fmt("%.0f%%", tool) : i == WELD ? fmt("%.1f", tip) : i == CAST ? fmt("%.0fC", dieT) : i == PLATE ? fmt("%.0fC", bathT) : ""), i == SHEAR ? "regrind" : i == PUNCH ? "toolchg" : i == WELD ? "dress" : "");
                s.box(1, 6, 10, 11, 0x5A6070, "STOCK/" + count(0, x -> true), "z0").box(1, 34, 10, 11, 0x5A6070, "CAST/" + count(1, x -> true), "z1").box(84, 16, 14, 14, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "z2");
                s.pipe(11, 11, 14, 11, 0x808080, st == SHEAR).pipe(27, 11, 30, 11, 0x808080, st == PUNCH).pipe(43, 11, 46, 11, 0x808080, st == BRAKE).pipe(59, 11, 62, 11, 0x808080, st == WELD).pipe(75, 11, 84, 22, 0x808080, false)
                        .pipe(36, 17, 46, 30, 0x808080, st == FORM).pipe(59, 31, 84, 24, 0x808080, false).pipe(11, 39, 14, 39, 0x808080, st == CAST).pipe(27, 39, 34, 39, 0xC0A040, st == PLATE).pipe(47, 39, 84, 26, 0x808080, false);
                s.bar("JOB", prod < 0 ? 0 : step, prod < 0 ? 1 : ROUTE[prod].length, prod < 0 ? 0x505860 : wait ? A : G, prod < 0 ? "idle - " + PROD[product()] : PROD[prod] + " " + (step + 1) + "/" + ROUTE[prod].length + " " + ST[st] + (wait ? " HOLD" : ""));
                s.button("s_prod", PROD[product()], Pg.PURPLE).button("start", "START", Pg.GREEN).button("next", "NEXT STEP", Pg.BLUE).button("stop", "HOLD", Pg.AMBER).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("scrapjob", "SCRAP JOB", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Sheet Metal Shop " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return prod < 0 ? "idle (" + PROD[product()] + ") · good " + made + " rej " + scrapped : PROD[prod] + " at " + ST[station()] + (wait ? " HOLD" : "") + " · good " + made;
    }

    @Override
    protected void put10(NBTTagCompound t) {
        t.setInteger("prod", prod); t.setInteger("step", step); t.setInteger("grade", grade); t.setInteger("defect", defect); t.setInteger("mat", mat); t.setInteger("fin", fin); t.setInteger("fin2", finished);
        t.setDouble("t", this.t); t.setDouble("blade", blade); t.setDouble("tool", tool); t.setDouble("tip", tip); t.setDouble("dieT", dieT); t.setDouble("bathT", bathT); t.setDouble("anode", anode);
        t.setBoolean("wait", wait); t.setString("rec", rec); t.setIntArray("defects", defects);
    }

    @Override
    protected void get10(NBTTagCompound t) {
        if (!t.hasKey("prod")) return;
        prod = t.getInteger("prod"); step = t.getInteger("step"); grade = t.getInteger("grade"); defect = t.getInteger("defect"); mat = t.getInteger("mat"); fin = t.getInteger("fin"); finished = t.getInteger("fin2");
        this.t = t.getDouble("t"); blade = t.getDouble("blade"); tool = t.getDouble("tool"); tip = t.getDouble("tip"); dieT = t.getDouble("dieT"); bathT = t.getDouble("bathT"); anode = t.getDouble("anode");
        wait = t.getBoolean("wait"); rec = t.getString("rec");
        int[] a = t.getIntArray("defects"); System.arraycopy(a, 0, defects, 0, Math.min(a.length, defects.length));
        if (prod >= ROUTE.length || prod >= 0 && step >= ROUTE[prod].length) { prod = -1; step = 0; }
    }

    // ---- self-test ----------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // shear: the ideal clearance with a sharp blade is under the 0.06 mm grade-A burr, 3 % on stainless is a reject when dull
        if (burr(7, 0, 100) > 0.06) bad.add(fmt("ideal mild shear burr %.3f", burr(7, 0, 100)));
        if (burr(3, 1, 30) <= 0.10) bad.add("tight clearance on dull blade not a reject");
        if (punchErr(800) > 0.1 || punchErr(200) >= punchErr(800)) bad.add("turret error vs speed");
        // brake: 8 mm die on 1.2 mm mild over 0.6 m is ~6 t; a 6 mm die needs more; springback mild ~1°, stainless ~2.5°
        double t8 = brakeKn(400, 1.2, 8, 0.6) / 9.81;
        if (t8 < 4 || t8 > 9) bad.add(fmt("8 mm die tonnage %.1f t", t8));
        if (brakeKn(400, 1.2, 6, 0.6) <= brakeKn(400, 1.2, 8, 0.6)) bad.add("smaller die not more force");
        double sm = springback(0, 8, 1.2), ss = springback(1, 8, 1.2);
        if (sm < 0.5 || sm > 1.5 || ss < 2 || ss > 3.2) bad.add(fmt("springback mild %.2f stainless %.2f", sm, ss));
        // with the default settings (V8, 1° overbend) a mild part lands inside ±1°
        if (Math.abs(90 + 1 - sm - 90) > 1) bad.add("default overbend misses 90°");
        // weld: 10 kA 10 cyc on a fresh tip lands in the 4√t..6√t window; 6 kA 5 cyc is cold; 12 kA 20 cyc expels; a mushroomed tip goes cold
        double lo = 4 * Math.sqrt(1.2), hi = 6 * Math.sqrt(1.2);
        double dn = nugget(10, 10, 6, 0);
        if (dn < lo || dn > hi) bad.add(fmt("nominal nugget %.2f", dn));
        if (nugget(6, 5, 6, 0) >= lo) bad.add("6 kA 5 cyc not cold");
        if (nugget(12, 20, 6, 0) <= hi) bad.add("12 kA 20 cyc no expulsion");
        if (nugget(10, 10, 8.5, 0) >= lo) bad.add("mushroomed tip does not go cold");
        // plating: the default settings for each finish land in grade A somewhere; chrome needs high current density
        if (plate(0, 4, 20) < window(0)[2] || plate(0, 4, 20) > window(0)[3]) bad.add(fmt("brass 4 A 20 min %.2f µm", plate(0, 4, 20)));
        if (plate(1, 8, 5) < window(1)[2] || plate(1, 8, 5) > window(1)[3]) bad.add(fmt("chrome 8 A 5 min %.2f µm", plate(1, 8, 5)));
        if (plate(2, 1, 20) < window(2)[2] || plate(2, 1, 20) > window(2)[3]) bad.add("black oxide 20 min");
        if (8 <= maxAmp(0)) bad.add("8 A/dm² should burn brass");
        if (ROUTE.length != PROD.length || YIELD.length != PROD.length) bad.add("route tables");
        return bad;
    }
}
