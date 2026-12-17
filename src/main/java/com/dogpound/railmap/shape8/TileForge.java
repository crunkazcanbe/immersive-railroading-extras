package com.dogpound.railmap.shape8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Forge Shop: 5000 t open-die hydraulic press with a rail-bound manipulator, a 5 t drop hammer with closed impression
 * dies and a trim press, an induction billet heater and the hydraulic accumulator station (batch 8 #7).
 * <ul>
 *   <li>HEATER: steel ingots (3 for an axle, 4 for a crankshaft, 1 for a gear blank or con rod) heat to the forging
 *   temperature - under PYROMETER control it holds the setpoint, in MAN it keeps heating (over 1300 °C the steel BURNS
 *   and is scrap).</li>
 *   <li>PRESS: the manipulator GRIPs the billet and feeds it bite by bite; each stroke needs F = σ(T)·b·D·1.2 (×1.8 in
 *   the crank dies). Flow stress rises steeply as the steel cools (85 MPa at 1200 °C, ~180 at 900 °C): a cold forging
 *   stalls the 49 MN press - REHEAT it. Every pass reduces the section 15 %; ROTATE 90° between passes or it folds
 *   (a LAP). Below 850 °C it cracks. Strokes need TWO-HAND (L + R within a second) - or AUTO FORGE runs the passes.
 *   The laser gauge stops AUTO on size; overforging below 95 % of size is scrap. A crankshaft then gets 3 TWISTs.</li>
 *   <li>DROP HAMMER: blow energy m·g·h (5 t ram, 0.5-2 m drop) fills the impression die against the work σ·V·ε; fill
 *   it to 100 % then TRIM the flash. Too few blows = underfill. Cold dies (preheat them!) crack.</li>
 *   <li>HYDRAULICS: every stroke draws the accumulator down; the pumps (2 × 1.2 MW at 4.16 kV - a real grid load)
 *   recharge it. Low pressure = less force; hot oil trips the pumps.</li>
 * </ul>
 * 12 V + 4.16 kV 3φ.
 */
public class TileForge extends Shape8Tile {
    static final String[] JOB = {"AXLE", "CRANKSHAFT", "GEAR BLANK", "CON ROD"};
    static final int[] JOB_INGOTS = {3, 4, 1, 1};
    static final double[] JOB_KG = {1200, 1600, 30, 14};
    static final double[] JOB_D0 = {400, 500, 0, 0}, JOB_DT = {210, 300, 0, 0};
    static final boolean[] JOB_HAMMER = {false, false, true, true};
    static final String[] DIE = {"FLAT", "CRANK", "GEAR", "ROD"};
    static final double PRESS_MN = 49.0, ACC_NOM = 210, ACC_MAX = 250, RAM_KG = 5000, DRAFT = 0.15, HEATER_KW = 2000;
    static final int[] HEAT = {25, 50, 75, 100}, FTEMP = {1100, 1150, 1200, 1250};
    static final String[] SPEED = {"SLOW", "NORM", "FAST"};
    static final double[] SPEED_K = {0.9, 1.0, 1.15};
    static final double[] DROP = {0.5, 1.0, 1.5, 2.0}, BITE = {0.5, 0.7, 0.9};

    // ---- saved ----------------------------------------------------------------------------------------------------------
    int hJob = -1;            // what is in the heater (-1 empty)
    double hT = 25;
    int wJob = -1, wAt;       // the workpiece: job, where (0 heater-side table, 1 manipulator / press, 2 hammer anvil)
    double wT, wD, wFill, wFlash, wMinT = 9999;
    int passes, bites, twists, blows, strokes;
    boolean gripped, rotated = true, moved = true, lap, crack, burnt, autoRun;
    double acc = 210, oilT = 35, dieT = 25, lastF;
    int pressDie, hammerDie = 2, dieChangeT, made, scrapped;
    double pressDieLife = 100, hammerDieLife = 100;
    long tl, tr;               // two-hand buttons' press times
    final List<String> records = new ArrayList<>();
    // ---- live -----------------------------------------------------------------------------------------------------------
    final Trend tF = new Trend(240), tT = new Trend(240), tAcc = new Trend(240), tHt = new Trend(240);
    String msg = "";

    public TileForge() {
        super(new Supply(Elec.Level.MV4160), new String[]{"Billet rack (steel ingots)", "Forgings out"}, new int[]{18, 18}, new boolean[]{true});
        for (String[] d : new String[][]{{"s_heat", "3"}, {"s_ftemp", "2"}, {"s_speed", "1"}, {"s_drop", "3"}, {"s_bite", "1"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 && steel(s); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int job() { return ix("s_job", 4); }
    int heatPct() { return HEAT[ix("s_heat", 4)]; }
    int ftemp() { return FTEMP[ix("s_ftemp", 4)]; }
    double speedK() { return SPEED_K[ix("s_speed", 3)]; }
    double drop() { return DROP[ix("s_drop", 4)]; }
    double bite() { return BITE[ix("s_bite", 3)]; }
    boolean pyro() { return ctl.get("s_hctl") == 0; }
    boolean pumps() { return ctl.get("k_pump") == 1 && live() && !estop() && !dcsEsd && oilT < 70; }
    boolean autoMode() { return ctl.get("k_mode") == 1; }
    boolean dieHeat() { return ctl.get("k_dieheat") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }

    // ---- the mechanics (static: the self-test runs them) ----------------------------------------------------------------
    /** hot flow stress of carbon steel (MPa) at T (°C) and the strain-rate factor of the press speed */
    static double flowStress(double T, double rateK) { return 85 * Math.exp(0.0025 * (1200 - T)) * rateK; }
    /** press force (MN) for one bite b (mm) across a section D (mm) */
    static double pressForce(double T, double bite, double D, double rateK, boolean crankDie) { return flowStress(T, rateK) * (bite / 1000) * (D / 1000) * 1.2 * (crankDie ? 1.8 : 1); }
    /** length (mm) of a round of mass kg and diameter D mm */
    static double length(double kg, double D) { return kg / 7850 / (Math.PI * Math.pow(D / 1000, 2) / 4) * 1000; }
    /** passes of 15 % from D0 to Dt */
    static int passesNeeded(double d0, double dt) { return (int) Math.ceil(Math.log(dt / d0) / Math.log(1 - DRAFT) - 1e-9); }
    /** % of the impression one hammer blow fills: blow energy / the work to fill the die */
    static double blowFill(double dropM, double T, double kg) { double e = RAM_KG * 9.81 * dropM * 0.85, w = flowStress(T, 1.15) * 1e6 * (kg / 7850) * 1.4; return e / w * 100; }
    double fmax() { return PRESS_MN * Math.min(1, acc / ACC_NOM); }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 150_000;                                                         // manipulator, controls, cooling
        if (pumps() && acc < ACC_MAX - 1) w += 2_400_000;
        if (hJob >= 0 && (!pyro() || hT < ftemp() - 5)) w += HEATER_KW * 1000 * heatPct() / 100.0;
        else if (hJob >= 0) w += HEATER_KW * 1000 * 0.15;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double sp = Shape8Config.forgeSpeedup;
        if ((estop() || dcsEsd || !on) && autoRun) { autoRun = false; event("AUTO FORGE stopped: " + (!on ? "power lost" : "E-STOP / ESD")); }
        // ---- heater ----
        if (hJob >= 0 && on && !estop()) {
            double kw = HEATER_KW * heatPct() / 100.0;
            if (pyro() && hT >= ftemp()) kw = HEATER_KW * 0.15 * Math.min(1, (ftemp() + 5 - hT) / 5);
            double was = hT;
            hT += kw * 0.7 / (JOB_KG[hJob] * 0.65) * sp - (hT - 25) * 0.0008 * sp;
            if (pyro() && hT > ftemp() + 3) hT = Math.max(was, ftemp() + 3);                 // the pyrometer cuts the power at the setpoint
            if (hT > 1300 && !burnt) { burnt = true; trip("burn", AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "BILLET OVERHEATED to %.0f °C at forge %s - BURNT steel, scrap it", hT, tag())); }
        } else if (hJob >= 0) hT -= (hT - 25) * 0.002 * sp;
        // ---- workpiece cooling (real seconds: radiation; small pieces cool fast) ----
        if (wJob >= 0) {
            double k = JOB_HAMMER[wJob] ? 6 : 0.9;
            wT -= k * Math.pow((wT + 273) / 1473, 4);
            wMinT = Math.min(wMinT, wT);
        }
        // ---- hydraulics ----
        if (pumps()) acc = Math.min(ACC_MAX, acc + 4 * sp / 8);
        oilT += (35 - oilT) * 0.01 + (pumps() && acc < ACC_MAX ? 0.05 : 0);
        if (oilT >= 70 && ctl.get("k_pump") == 1) { ctl.set("k_pump", 0); trip("oil", AlarmManager.Sev.MAJOR, "HYDRAULIC OIL OVERTEMPERATURE at forge " + tag() + " - pumps tripped"); }
        // ---- dies ----
        if (dieChangeT > 0 && --dieChangeT == 0) {
            if (JOB_HAMMER[job()]) { hammerDie = job(); hammerDieLife = 100; } else { pressDie = job(); pressDieLife = 100; }
            dieT = 25; event("DIE CHANGE complete: " + DIE[job()] + " dies in - preheat them");
        }
        dieT += dieHeat() ? Math.min(2 * sp / 8, 260 - dieT) : (25 - dieT) * 0.004;
        // ---- AUTO FORGE: one bite a second ----
        if (autoRun) autoStep();
        if (ctl.get("k_eject") == 1 && on) eject();
        tF.add((float) lastF); tT.add((float) (wJob >= 0 ? wT : Float.NaN)); tAcc.add((float) acc); tHt.add((float) (hJob >= 0 ? hT : Float.NaN));
        lastF *= 0.5;
        alarms(on);
        panel(on);
    }

    void trip(String k, AlarmManager.Sev s, String text) { AlarmManager.get(world).raise(world, akey(k), AlarmManager.Cat.MACHINE, s, text, pos, false); event("TRIP " + text); }

    // ---- the press -----------------------------------------------------------------------------------------------------
    String stroke(EntityPlayer p) {
        if (wJob < 0 || wAt != 1) return "§cNothing under the press - TRANSFER a hot billet to the manipulator";
        if (!gripped) return "§cThe manipulator is not gripping it - GRIP";
        if (!pumps() && acc < 120) return "§cNo hydraulic pressure - start the PUMPS";
        if (pressDie != (wJob == 1 ? 1 : 0)) return "§cWrong press dies (" + DIE[pressDie] + ") for a " + JOB[wJob];
        if (pressDieLife <= 0) return "§cThe press dies are cracked - DIE CHANGE";
        if (wD <= JOB_DT[wJob] * 1.03 && (wJob != 1 || twists >= 3)) return "§aOn size - RELEASE it";
        if (wD <= JOB_DT[wJob] * 1.03) return "§eOn size - a crankshaft now needs 3 TWISTs";
        if (!moved) { wT -= 6; return "§7Already pressed here - TRAVEL to the next bite (the dies just chill it)"; }
        double b = bite() * wD;
        double f = pressForce(wT, b, wD, speedK(), wJob == 1);
        lastF = f;
        acc -= Math.min(f, fmax()) / PRESS_MN * 6;
        oilT += 0.12;
        strokes++;
        PackSounds.play(world, pos, "machine.press", 1.0f, 0.55f);
        if (f > fmax()) {
            wT -= 8;
            trip("ovl", AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "PRESS OVERLOAD at forge %s: %.1f MN needed, %.1f MN available (%.0f °C, %.0f bar) - reheat the forging or recharge", tag(), f, fmax(), wT, acc));
            return String.format(Locale.ROOT, "§cPRESS STALLED - %.0f t needed, %.0f t available", f * 102, fmax() * 102);
        }
        if (!rotated && bites == 0 && passes > 0 && world.rand.nextDouble() < 0.5) { lap = true; note("LAP folded in - pressed the same face twice (no ROTATE)"); }
        if (bite() < 0.6 && world.rand.nextDouble() < 0.15) { lap = true; note("LAP - bite too short for the section"); }
        if (wT < 850 && Shape8Config.dieCracks && world.rand.nextDouble() < (850 - wT) / 200) { crack = true; note(String.format(Locale.ROOT, "CRACK opened - forged at %.0f °C", wT)); trip("crk", AlarmManager.Sev.MINOR, "FORGING CRACKED at forge " + tag() + " - worked below 850 °C"); }
        wT += 2 - (dieT > 150 ? 3 : 7);
        pressDieLife -= 0.1 + (dieT < 150 ? 0.3 : 0);
        moved = false;
        bites++;
        int need = (int) Math.ceil(length(JOB_KG[wJob], wD) / b);
        if (bites >= need) {
            wD *= 1 - DRAFT; passes++; bites = 0; rotated = false; moved = true;
            note(String.format(Locale.ROOT, "PASS %d done - section %.0f mm (target %.0f), %.0f °C", passes, wD, JOB_DT[wJob], wT));
            if (wD < JOB_DT[wJob] * 0.95) note("OVERFORGED - under size");
        }
        return String.format(Locale.ROOT, "§bStroke %.0f t · bite %d/%d · Ø %.0f mm · %.0f °C", f * 102, bites, need, wD, wT);
    }

    void autoStep() {
        if (wJob < 0 || wAt != 1 || !gripped) { autoRun = false; return; }
        if (wD <= JOB_DT[wJob] * 1.03) {
            if (wJob == 1 && twists < 3) { String r = twist(null); if (!r.startsWith("§a")) { autoRun = false; msg = r; } return; }
            autoRun = false; event("AUTO FORGE on size: Ø " + f0(wD) + " mm"); release(null); return;
        }
        if (wT < 900) { autoRun = false; event(String.format(Locale.ROOT, "AUTO FORGE paused - forging down to %.0f °C: REHEAT", wT)); PackSounds.play(world, pos, "ui.beep_error", 0.8f, 1f); return; }
        if (!rotated && bites == 0 && passes > 0) { rotated = true; PackSounds.play(world, pos, "machine.servo", 0.6f, 0.8f); return; }
        if (!moved) { moved = true; return; }
        String r = stroke(null);
        if (r.startsWith("§c")) { autoRun = false; msg = r; }
    }

    String twist(EntityPlayer p) {
        if (wJob != 1 || wAt != 1) return "§7Only a crankshaft in the crank dies is twisted";
        if (wD > JOB_DT[1] * 1.03) return "§cDraw it to size first";
        if (twists >= 3) return "§7All three throws are twisted";
        if (wT < 1000) { if (Shape8Config.dieCracks) { crack = true; note("CRACK - twisted cold"); } return "§cToo cold to twist (" + f0(wT) + " °C, needs 1000) - REHEAT"; }
        twists++; wT -= 15; PackSounds.play(world, pos, "machine.jack", 1f, 0.5f);
        note("THROW " + twists + " twisted 120°");
        return "§aThrow " + twists + "/3 twisted";
    }

    // ---- the hammer ----------------------------------------------------------------------------------------------------
    String blow(EntityPlayer p) {
        if (wJob < 0 || wAt != 2) return "§cNothing on the anvil";
        if (hammerDie != wJob) return "§cWrong hammer dies (" + DIE[hammerDie] + ") for a " + JOB[wJob];
        if (hammerDieLife <= 0) return "§cThe hammer die is cracked - DIE CHANGE";
        if (!pumps()) return "§cNo hydraulic power for the ram lift - PUMPS";
        double f = blowFill(drop(), wT, JOB_KG[wJob]);
        blows++;
        if (wFill >= 100) { wFlash += f * 0.3; hammerDieLife -= 1.0; }
        wFill = Math.min(100, wFill + f);
        wT += 5 - 15;
        dieT = Math.min(450, dieT + 8);
        hammerDieLife -= 0.2;
        acc -= 1.5;
        if (dieT < 150 && Shape8Config.dieCracks && world.rand.nextDouble() < 0.15) { hammerDieLife = 0; trip("die", AlarmManager.Sev.MINOR, "HAMMER DIE CRACKED at forge " + tag() + " - struck cold (preheat the dies)"); }
        if (wT < 850 && Shape8Config.dieCracks && world.rand.nextDouble() < (850 - wT) / 250) crack = true;
        PackSounds.play(world, pos, "machine.steam_hammer", 1.2f, 0.9f);
        if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.FLAME, pos.getX() + 1.5, pos.getY() + 0.6, pos.getZ() + 0.5, 6, 0.2, 0.05, 0.2, 0.05);
        return String.format(Locale.ROOT, "§bBlow %d: %.0f kJ, die %.0f %% full%s", blows, RAM_KG * 9.81 * drop() * 0.85 / 1000, wFill, wFlash > 0 ? " (flash)" : "");
    }

    String trim(EntityPlayer p) {
        if (wJob < 0 || wAt != 2) return "§cNothing on the anvil";
        String why = wFill < 97 ? "underfill (" + f0(wFill) + " %)" : null;
        finish(why);
        PackSounds.play(world, pos, "machine.press", 0.8f, 1.3f);
        return "§7Trimmed";
    }

    // ---- moving the work -----------------------------------------------------------------------------------------------
    String load(EntityPlayer p) {
        if (hJob >= 0) return "§eThe heater is occupied";
        if (dieChangeT > 0) return "§eDie change in progress";
        int j = job();
        if (take(0, Shape8Tile::steel, JOB_INGOTS[j]).isEmpty()) return "§cA " + JOB[j] + " billet needs " + JOB_INGOTS[j] + " steel ingots in the billet rack";
        hJob = j; hT = 25; burnt = false;
        event("BILLET LOADED for a " + JOB[j] + " (" + f0(JOB_KG[j]) + " kg)" + (p == null ? "" : " by " + p.getName()));
        return "§aBillet in the heater - heating to " + ftemp() + " °C";
    }

    String xfer(EntityPlayer p) {
        if (hJob < 0) {
            if (wJob >= 0 && wAt != 0) return "§7The work is already out";
            return "§cThe heater is empty - LOAD a billet";
        }
        if (wJob >= 0) return "§cThe press / hammer still has work on it";
        if (burnt) { hJob = -1; give(scrapOut(JOB_INGOTS[job()])); scrapped++; burnt = false; return "§cBurnt billet sent to scrap"; }
        if (hT < 1000) return "§eToo cold to forge (" + f0(hT) + " °C) - wait for the heater";
        wJob = hJob; wT = hT; hJob = -1; wMinT = wT; hT = 25;
        if (JOB_HAMMER[wJob]) { wAt = 2; wFill = 0; wFlash = 0; blows = 0; }
        else if (wD <= 0 || passes == 0) { wAt = 1; wD = JOB_D0[wJob]; passes = 0; bites = 0; twists = 0; gripped = false; rotated = true; moved = true; }
        else wAt = 1;
        lap = lap && wD > 0; crack = crack && wD > 0;
        PackSounds.play(world, pos, "machine.servo", 0.8f, 0.7f);
        event(String.format(Locale.ROOT, "TRANSFER %s at %.0f °C to the %s", JOB[wJob], wT, wAt == 2 ? "hammer" : "manipulator"));
        return "§aTransferred at " + f0(wT) + " °C";
    }

    String reheat(EntityPlayer p) {
        if (wJob < 0) return "§7Nothing to reheat";
        if (hJob >= 0) return "§cThe heater is occupied";
        if (JOB_HAMMER[wJob]) return "§7Hammer work is finished in one heat - trim it";
        autoRun = false; gripped = false;
        hJob = wJob; hT = wT; int keepJob = wJob; wJob = -1; wAt = 0;
        event("REHEAT " + JOB[keepJob] + " from " + f0(hT) + " °C (section " + f0(wD) + " mm kept)");
        return "§bBack in the heater";
    }

    String release(EntityPlayer p) {
        if (wJob < 0 || wAt != 1) return "§7Nothing in the manipulator";
        if (wD > JOB_DT[wJob] * 1.03 || (wJob == 1 && twists < 3)) { gripped = false; return "§eReleased - not finished (Ø " + f0(wD) + " mm)"; }
        finish(wD < JOB_DT[wJob] * 0.95 ? "under size (Ø " + f0(wD) + " mm)" : null);
        return "§aForging done";
    }

    void finish(String fault) {
        int j = wJob;
        if (fault == null && burnt) fault = "burnt";
        if (fault == null && crack) fault = "crack";
        if (fault == null && lap) fault = "lap";
        boolean b = fault == null && (wMinT < 900 || (!JOB_HAMMER[j] && wD < JOB_DT[j] * 0.98) || wFlash > 40);
        String grade = fault != null ? "R" : b ? "B" : "A";
        String rec = JOB_HAMMER[j] ? String.format(Locale.ROOT, "%d blows, %s", blows, grade) : String.format(Locale.ROOT, "Ø%.0f mm, %d passes, %s", JOB_DT[j], passes, grade);
        ItemStack out = fault != null ? scrapOut(JOB_INGOTS[j]) : ItemShape8.make(new ItemShape8.Prod[]{ItemShape8.Prod.AXLE_FORGING, ItemShape8.Prod.CRANK_FORGING, ItemShape8.Prod.GEAR_FORGING, ItemShape8.Prod.ROD_FORGING}[j], grade, rec);
        if (!give(out)) { msg = "§cForgings bin full"; return; }
        if (fault != null) scrapped++; else made++;
        String r = (fault != null ? "§c" + JOB[j] + " SCRAP: " + fault : (b ? "§e" : "§a") + JOB[j] + " grade " + grade) + String.format(Locale.ROOT, " §7- Ø %.0f mm, %d passes, %d blows, coldest %.0f °C", wD, passes, blows, wMinT);
        records.add(0, r); while (records.size() > 14) records.remove(records.size() - 1);
        event(r.replaceAll("§.", ""));
        wJob = -1; wAt = 0; wD = 0; passes = 0; bites = 0; twists = 0; blows = 0; wFill = 0; wFlash = 0; gripped = false; lap = false; crack = false; burnt = false; autoRun = false; wMinT = 9999;
    }

    void alarms(boolean on) {
        alarm("acc", on && acc < 150, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "ACCUMULATOR LOW at forge %s: %.0f bar - press force derated", tag(), acc));
        alarm("oilhot", on && oilT > 60, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "HYDRAULIC OIL HOT at forge %s: %.0f °C", tag(), oilT));
        alarm("cold", on && wJob >= 0 && wT < 900, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "FORGING TOO COLD at forge %s: %.0f °C - REHEAT", tag(), wT));
        alarm("dies", on && (pressDieLife <= 0 || hammerDieLife <= 0), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "DIES WORN OUT / CRACKED at forge " + tag() + " - DIE CHANGE");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Forge " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        long now = world.getTotalWorldTime();
        put("pumpl", pumps()); put("accl", on && acc < 150); put("oill", on && oilT > 60); put("heatl", on && hJob >= 0 && hT < ftemp() - 5); put("hotl", on && hJob >= 0 && hT >= ftemp() - 5 && !burnt);
        put("burnl", on && burnt); put("gripl", on && gripped); put("presl", on && now - ctl.pressAt < 30 && (ctl.pressId.equals("pl") || ctl.pressId.equals("pr"))); put("ovll", on && lastF > fmax() * 0.98);
        put("coldl", on && wJob >= 0 && wT < 900); put("crkl", on && (crack || lap)); put("diel", on && (pressDieLife <= 0 || hammerDieLife <= 0)); put("dhl", on && dieT >= 150); put("autol", on && autoRun);
        put("esdl", powered() && dcsEsd); put("fulll", on && outFree() == 0); put("twol", on && (now - tl < 20 || now - tr < 20)); put("rotl", on && wJob >= 0 && !rotated && bites == 0 && passes > 0);
        put("g_acc", (int) Math.round(acc / ACC_MAX * 100)); put("g_force", (int) Math.round(lastF / PRESS_MN * 100)); put("g_temp", wJob >= 0 ? (int) Math.round(Math.max(0, Math.min(100, (wT - 700) / 600 * 100))) : 0);
        put("g_htr", hJob >= 0 ? (int) Math.round(Math.max(0, Math.min(100, hT / 1300 * 100))) : 0); put("g_oil", (int) Math.round(oilT)); put("g_die", (int) Math.round(Math.min(100, dieT / 3)));
        put("g_fill", (int) Math.round(wJob >= 0 && wAt == 2 ? wFill : 0)); put("g_dia", wJob >= 0 && wAt == 1 ? (int) Math.round(Math.max(0, Math.min(100, (JOB_D0[wJob] - wD) / (JOB_D0[wJob] - JOB_DT[wJob]) * 100))) : 0);
        text("d_force", String.format(Locale.ROOT, "%.0f T / %.0f T", lastF * 102, fmax() * 102));
        text("d_temp", wJob >= 0 ? String.format(Locale.ROOT, "WORK %.0fC", wT) : "NO WORK");
        text("d_htr", hJob >= 0 ? String.format(Locale.ROOT, "HTR %.0fC %s", hT, JOB[hJob].substring(0, 4)) : "HEATER EMPTY");
        text("d_dia", wJob >= 0 && wAt == 1 ? String.format(Locale.ROOT, "D %.0f/%.0f", wD, JOB_DT[wJob]) : "D ---");
        text("d_pass", wJob >= 0 && wAt == 1 ? String.format(Locale.ROOT, "P%d B%d T%d", passes, bites, twists) : "P- B-");
        text("d_acc", String.format(Locale.ROOT, "%.0f BAR %.0fC", acc, oilT));
        text("d_job", JOB[job()] + " " + DIE[job()]);
        text("d_ham", wJob >= 0 && wAt == 2 ? String.format(Locale.ROOT, "FILL %.0f%% %dBL", wFill, blows) : String.format(Locale.ROOT, "DIE %.0fC", dieT));
        text("d_msg", !on ? "" : autoRun ? "AUTO FORGING" : msg.isEmpty() ? (wJob >= 0 ? JOB[wJob] + " ON " + (wAt == 2 ? "ANVIL" : "PRESS") : hJob >= 0 ? "HEATING" : "READY") : msg.replaceAll("§.", "").toUpperCase(Locale.ROOT));
        if (now % 100 == 0) msg = "";
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { autoRun = false; event("E-STOP (" + who(p) + ")"); } return estop() ? "§cE-STOP - press, hammer, manipulator and heater stopped" : "§aE-stop released"; }
        if (id.equals("s_job") && (wJob >= 0 || hJob >= 0)) return "§cFinish the work in progress before changing the job";
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zbil": return openStore(p, 0);
            case "zout": return openStore(p, 1);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cDCS factory ESD active";
        long now = world.getTotalWorldTime();
        String r;
        switch (id) {
            case "load": r = load(p); break;
            case "xfer": r = xfer(p); break;
            case "grip": if (wJob < 0 || wAt != 1) r = "§cNothing at the manipulator"; else { gripped = true; PackSounds.play(world, pos, "machine.servo", 0.6f, 1.2f); r = "§aTongs closed"; } break;
            case "rel": r = release(p); break;
            case "rot": if (!gripped) r = "§cGrip it first"; else { rotated = true; PackSounds.play(world, pos, "machine.servo", 0.6f, 0.8f); r = "§aRotated 90°"; } break;
            case "trav": if (!gripped) r = "§cGrip it first"; else { moved = true; r = "§7Manipulator travels one bite"; } break;
            case "pl": case "pr": {
                if (id.equals("pl")) tl = now; else tr = now;
                if (Math.abs(tl - tr) > 20) { r = "§7Two-hand control: press " + (id.equals("pl") ? "R" : "L") + " within a second"; break; }
                tl = tr = -100;
                if (autoMode()) {
                    if (wJob < 0 || wAt != 1 || !gripped) { r = "§cAUTO needs a gripped forging under the press"; break; }
                    autoRun = true; event("AUTO FORGE started (" + who(p) + ")"); r = "§bAUTO FORGE running - bites, rotations and the laser gauge"; break;
                }
                r = stroke(p);
                break;
            }
            case "stopa": autoRun = false; r = "§eAUTO stopped"; break;
            case "twist": r = twist(p); break;
            case "blow": r = blow(p); break;
            case "trim": r = trim(p); break;
            case "reheat": r = reheat(p); break;
            case "dies": {
                if (wJob >= 0 || dieChangeT > 0) { r = "§cThe press / hammer must be empty for a die change"; break; }
                dieChangeT = 30; event("DIE CHANGE to " + DIE[job()] + " (" + who(p) + ")"); PackSounds.play(world, pos, "machine.jack", 0.8f, 0.7f); r = "§bDie cart in - changing to " + DIE[job()] + " dies (30 s)"; break;
            }
            default: return null;
        }
        if (r != null) msg = r;
        return r;
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Forge Shop - 5000 t Press + Drop Hammer " + tag(), (autoRun ? "§bAUTO " : "§7") + JOB[job()] + String.format(Locale.ROOT, " §f%.0f bar · made %d scrap %d", acc, made, scrapped), page,
                "PRESS", "TRENDS", "HAMMER", "HYDRAULICS + DIES", "QUALITY", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        switch (page) {
            case 1 -> {
                s.pen("FORCE MN", 0xFF6060, 0, 55, PRESS_MN, tF.get()).pen("WORK °C", 0xFFB020, 700, 1300, 900, tT.get()).pen("HEATER °C", 0xFF8030, 0, 1350, ftemp(), tHt.get()).pen("ACCUM bar", 0x60C0FF, 0, 260, ACC_NOM, tAcc.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Flow stress now §f%.0f MPa §7· next stroke needs §f%.1f MN §7of §f%.1f §7available", wJob >= 0 ? flowStress(wT, speedK()) : 0, wJob >= 0 && wAt == 1 ? pressForce(wT, bite() * wD, wD, speedK(), wJob == 1) : 0, fmax()));
                s.button("pl", "2-HAND L", Pg.RED).button("pr", "2-HAND R", Pg.RED).button("stopa", "STOP AUTO", Pg.GREY).button("reheat", "REHEAT", Pg.AMBER).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                if (wJob >= 0 && wAt == 2) {
                    s.line(String.format(Locale.ROOT, "§7On the anvil: §f%s §7at §f%.0f °C §7· die §f%.0f %% full §7· flash %.0f %% · blows %d", JOB[wJob], wT, wFill, wFlash, blows));
                    s.line(String.format(Locale.ROOT, "§7Blow energy §f%.0f kJ §7(5 t ram from %.1f m) fills §f%.0f %% §7a blow at this heat", RAM_KG * 9.81 * drop() * 0.85 / 1000, drop(), blowFill(drop(), wT, JOB_KG[wJob])));
                } else s.line("§7Anvil empty - the hammer forges GEAR BLANKS and CON RODS in closed impression dies.");
                s.line(String.format(Locale.ROOT, "§7Hammer die §f%s §7· life §f%.0f %% §7· die temperature §f%.0f °C §7(strike above 150 °C, preheat %s)", DIE[hammerDie], hammerDieLife, dieT, dieHeat() ? "§aON" : "§cOFF"));
                s.bar("FILL", wJob >= 0 && wAt == 2 ? wFill : 0, 100, G, f0(wJob >= 0 && wAt == 2 ? wFill : 0) + " %");
                s.bar("DIE TEMP", dieT, 300, dieT < 150 ? A : G, f0(dieT) + " °C");
                s.button("blow", "BLOW", Pg.RED).button("s_drop", "DROP " + drop() + " M", Pg.PURPLE).button("trim", "TRIM", Pg.AMBER).button("k_dieheat", "DIE PREHEAT", dieHeat() ? Pg.GREEN : Pg.GREY).button("xfer", "TRANSFER", Pg.BLUE);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Accumulator §f%.0f bar §7(nominal %.0f, max %.0f) · pumps %s · oil §f%.0f °C §7(trip 70) · press force available §f%.0f t", acc, ACC_NOM, ACC_MAX, pumps() ? "§aRUN 2 × 1.2 MW" : "§cOFF", oilT, fmax() * 102));
                s.line(String.format(Locale.ROOT, "§7Press dies §f%s §7life §f%.0f %% §7· hammer dies §f%s §7life §f%.0f %% §7· die temp §f%.0f °C%s", DIE[pressDie], pressDieLife, DIE[hammerDie], hammerDieLife, dieT, dieChangeT > 0 ? " §e· DIE CHANGE " + dieChangeT + " s" : ""));
                s.bar("ACCUMULATOR", acc, ACC_MAX, acc < 150 ? R : G, f0(acc) + " bar");
                s.bar("OIL", oilT, 80, oilT > 60 ? R : G, f0(oilT) + " °C");
                s.bar("PRESS DIES", pressDieLife, 100, pressDieLife < 20 ? A : G, f0(pressDieLife) + " %");
                s.bar("HAMMER DIES", hammerDieLife, 100, hammerDieLife < 20 ? A : G, f0(hammerDieLife) + " %");
                s.button("k_pump", "PUMPS", pumps() ? Pg.GREEN : Pg.GREY).button("s_job", "JOB " + JOB[job()], Pg.PURPLE).button("dies", "DIE CHANGE", Pg.AMBER).button("k_dieheat", "DIE PREHEAT", dieHeat() ? Pg.GREEN : Pg.GREY).button("s_speed", "SPEED " + SPEED[ix("s_speed", 3)], Pg.BLUE);
            }
            case 4 -> {
                s.line(String.format(Locale.ROOT, "§7Forgings made §a%d §7· scrapped §c%d §7· strokes %d", made, scrapped, strokes));
                for (String r : records) s.line(r);
                if (records.isEmpty()) s.line("§8(no forgings yet)");
                s.button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> logLines(s);
            default -> {
                s.box(2, 30, 14, 14, hJob >= 0 ? (burnt ? 0xC03020 : hT >= ftemp() - 5 ? 0xD06020 : 0xA05030) : Gy, "HEATER/" + (hJob >= 0 ? f0(hT) + "C" : "empty"), "load");
                s.box(20, 30, 14, 10, wJob >= 0 && wAt == 1 ? (gripped ? 0x2A70D0 : 0x6A6A90) : Gy, "MANIP/" + (gripped ? "GRIP" : "open"), "grip");
                s.box(38, 4, 22, 40, wJob >= 0 && wAt == 1 ? (wT < 900 ? 0xC08010 : 0x2A8A50) : Gy, "5000 T PRESS/" + (wJob >= 0 && wAt == 1 ? "D " + f0(wD) : "-") + "/" + DIE[pressDie], "rot");
                s.box(66, 10, 14, 34, wJob >= 0 && wAt == 2 ? 0x2A8A50 : Gy, "HAMMER/" + (wJob >= 0 && wAt == 2 ? f0(wFill) + "%" : "-") + "/" + DIE[hammerDie], "blow");
                s.box(84, 30, 14, 14, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "zout");
                s.box(84, 4, 14, 20, pumps() ? 0x3A6A9A : Gy, "ACCUM/" + f0(acc), "k_pump");
                s.pipe(16, 37, 20, 37, 0xFFB020, false); s.pipe(34, 35, 38, 35, 0xFFB020, gripped); s.pipe(16, 40, 66, 40, 0x806040, false); s.pipe(80, 37, 84, 37, 0x808080, false);
                s.pipe(84, 14, 60, 14, 0x60C0FF, pumps()); s.pipe(84, 20, 80, 20, 0x60C0FF, pumps());
                s.bar("WORK", wJob >= 0 ? wT - 700 : 0, 600, wJob >= 0 && wT < 900 ? R : G, wJob >= 0 ? f0(wT) + " °C " + JOB[wJob] : "none");
                s.bar("SECTION", wJob >= 0 && wAt == 1 ? JOB_D0[wJob] - wD : 0, wJob >= 0 && wAt == 1 ? JOB_D0[wJob] - JOB_DT[wJob] : 1, G, wJob >= 0 && wAt == 1 ? String.format(Locale.ROOT, "Ø %.0f → %.0f mm, pass %d", wD, JOB_DT[wJob], passes) : "-");
                s.bar("FORCE", lastF, PRESS_MN, lastF > fmax() * 0.98 ? R : G, String.format(Locale.ROOT, "%.0f t", lastF * 102));
                s.bar("BILLETS", count(0, Shape8Tile::steel), 64, G, count(0, Shape8Tile::steel) + " ingots in the rack");
                s.button("load", "LOAD", Pg.BLUE).button("xfer", "TRANSFER", Pg.BLUE).button("grip", "GRIP", Pg.GREY).button("rot", "ROTATE 90", Pg.GREY).button("trav", "TRAVEL", Pg.GREY)
                        .button("pl", "2-HAND L", Pg.RED).button("pr", "2-HAND R", Pg.RED).button("k_mode", autoMode() ? "MODE AUTO" : "MODE MAN", Pg.PURPLE).button("twist", "TWIST", Pg.AMBER).button("rel", "RELEASE", Pg.GREEN);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Forge shop " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · heater %s · work %s · %.0f bar · made %d scrap %d", JOB[job()], hJob >= 0 ? f0(hT) + " °C" : "empty", wJob >= 0 ? JOB[wJob] + " " + f0(wT) + " °C" : "none", acc, made, scrapped);
    }
    @Override public int wiredLamp() { return !live() ? 3 : oilT > 60 || acc < 150 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("accBar", acc); m.put("workC", wT); m.put("made", made); m.put("scrap", scrapped); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setInteger("hJob", hJob); t.setDouble("hT", hT); t.setInteger("wJob", wJob); t.setInteger("wAt", wAt);
        double[] v = {wT, wD, wFill, wFlash, wMinT, acc, oilT, dieT, pressDieLife, hammerDieLife};
        for (int i = 0; i < v.length; i++) t.setDouble("v" + i, v[i]);
        t.setIntArray("n", new int[]{passes, bites, twists, blows, strokes, pressDie, hammerDie, dieChangeT, made, scrapped});
        t.setIntArray("b", new int[]{gripped ? 1 : 0, rotated ? 1 : 0, moved ? 1 : 0, lap ? 1 : 0, crack ? 1 : 0, burnt ? 1 : 0});
        t.setString("rec", String.join("\n", records));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        hJob = t.hasKey("hJob") ? t.getInteger("hJob") : -1; hT = t.getDouble("hT"); wJob = t.hasKey("wJob") ? t.getInteger("wJob") : -1; wAt = t.getInteger("wAt");
        if (t.hasKey("v0")) { wT = t.getDouble("v0"); wD = t.getDouble("v1"); wFill = t.getDouble("v2"); wFlash = t.getDouble("v3"); wMinT = t.getDouble("v4"); acc = t.getDouble("v5"); oilT = t.getDouble("v6"); dieT = t.getDouble("v7"); pressDieLife = t.getDouble("v8"); hammerDieLife = t.getDouble("v9"); }
        int[] n = t.getIntArray("n");
        if (n.length >= 10) { passes = n[0]; bites = n[1]; twists = n[2]; blows = n[3]; strokes = n[4]; pressDie = n[5]; hammerDie = n[6]; dieChangeT = n[7]; made = n[8]; scrapped = n[9]; }
        int[] b = t.getIntArray("b");
        if (b.length >= 6) { gripped = b[0] == 1; rotated = b[1] == 1; moved = b[2] == 1; lap = b[3] == 1; crack = b[4] == 1; burnt = b[5] == 1; }
        records.clear(); for (String r : t.getString("rec").split("\n")) if (!r.isEmpty()) records.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        if (Math.abs(flowStress(1200, 1) - 85) > 1e-6) bad.add("flow stress at 1200 °C");
        double s900 = flowStress(900, 1);
        if (s900 < 150 || s900 > 220) bad.add(String.format(Locale.ROOT, "flow stress at 900 °C %.0f MPa (150-220)", s900));
        // an axle at the start (Ø400, bite 0.7D) is well inside the press at 1200 °C
        double fa = pressForce(1200, 280, 400, 1, false);
        if (fa > PRESS_MN * 0.5 || fa < 5) bad.add(String.format(Locale.ROOT, "axle first bite %.1f MN at 1200 °C", fa));
        // a crankshaft in the crank dies fits at 1200 °C but stalls the press at 900 °C (the reheat lesson)
        double fc = pressForce(1200, 350, 500, 1, true), fcCold = pressForce(900, 350, 500, 1, true);
        if (fc > PRESS_MN) bad.add(String.format(Locale.ROOT, "crankshaft at 1200 °C needs %.1f MN > 49", fc));
        if (fcCold <= PRESS_MN) bad.add(String.format(Locale.ROOT, "crankshaft at 900 °C only %.1f MN - should stall", fcCold));
        int pa = passesNeeded(JOB_D0[0], JOB_DT[0]);
        if (pa < 3 || pa > 6) bad.add("axle passes " + pa);
        // volume constant: the axle bar gets longer as it gets thinner
        if (length(1200, 210) <= length(1200, 400)) bad.add("length / section");
        // hammer: a 2 m drop fills a gear blank die in 3-8 blows at 1200 °C, more when cold
        double bf = blowFill(2.0, 1200, JOB_KG[2]);
        int blows = (int) Math.ceil(100 / bf);
        if (blows < 3 || blows > 8) bad.add(String.format(Locale.ROOT, "gear blank fills in %d blows (%.0f %% a blow)", blows, bf));
        if (blowFill(2.0, 950, 30) >= bf) bad.add("cold steel fills as fast as hot");
        if (JOB.length != JOB_INGOTS.length || JOB.length != JOB_KG.length || JOB.length != DIE.length) bad.add("job tables");
        return bad;
    }
}
