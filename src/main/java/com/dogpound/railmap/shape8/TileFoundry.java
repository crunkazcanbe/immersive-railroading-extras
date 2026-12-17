package com.dogpound.railmap.shape8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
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

/**
 * Railway Foundry (batch 8 #6): sand moulding line, cupola, induction furnace, ladle + pouring station, cooling line,
 * shakeout, fettling and inspection - castings for rolling stock.
 * <ul>
 *   <li>SAND PLANT: the muller mixes silica sand + clay (bentonite) with water to the MOISTURE setpoint: compactability
 *   ≈ 12.5 × moisture (target 38-48 %); wet sand = gas porosity, dry sand = crumbling moulds (sand inclusions). The
 *   shakeout returns 80 % of the sand (reclamation).</li>
 *   <li>MOULDING: a jolt-squeeze machine rams flasks round the PATTERN - BRAKE BLOCK (grey iron), KNUCKLE (cast steel,
 *   needs a core) or WHEEL (cast steel) - onto the mould line (6 places).</li>
 *   <li>CUPOLA (grey iron): blast air through a coke bed melts charges of pig iron (iron ingots) and steel scrap with coke
 *   (coke ratio 1:8 .. 1:12) and flux. Melt rate from the blast, tap temperature from the coke ratio, CARBON EQUIVALENT
 *   from the charge mix (brake blocks want CE 3.9-4.4). The well fills - TAP it before it floods the tuyeres.</li>
 *   <li>INDUCTION FURNACE (steel): melts steel scrap / ingots at its power (≈ 0.6 kWh per kg to melt, then superheat);
 *   the lining wears with every heat and faster when it is overheated - RELINE it or it RUNS OUT.</li>
 *   <li>LADLE + POUR: tap the selected furnace into the 1.2 t ladle (it loses ~1.2 °C a second), pour the next mould:
 *   iron 1360-1420 °C, steel 1560-1620 °C. Too cold = misrun / cold shut, too hot = burn-on / shrinkage, the wrong
 *   metal for the pattern = scrap. INOCULATE iron in the ladle (fewer chill defects).</li>
 *   <li>COOLING + SHAKEOUT: each casting must cool long enough before shakeout (a steel wheel 150 s) or it hot-tears;
 *   then shot blast, riser cutting and MPI. Good BRAKE BLOCKS / KNUCKLES leave as depot spares (Brake Block Set /
 *   Coupler Knuckle); good WHEELS as rough wheel castings for the CNC machining center; rejects as Steel Scrap.</li>
 * </ul>
 * 12 V + 480 V 3φ (blower, muller, moulding hydraulics, shot blast, the induction furnace's 250-1000 kW).
 */
public class TileFoundry extends Shape8Tile {
    static final String[] PAT = {"BRAKE BLOCK", "KNUCKLE", "WHEEL"};
    static final int[] PAT_KG = {160, 150, 450}, PAT_SAND = {8, 10, 20}, PAT_COOL = {60, 90, 150};
    static final boolean[] PAT_STEEL = {false, true, true};
    static final int[] BLAST = {60, 80, 100, 120};
    static final int[] COKE = {8, 10, 12};
    static final String[] MIX = {"PIG RICH", "BALANCED", "SCRAP RICH"};
    static final int[] IFPOW = {250, 500, 750, 1000};
    static final double[] MOIST = {3.0, 3.4, 3.8, 4.2};
    static final int[] SHAKE = {60, 90, 120, 180};
    static final String[] TAP = {"CUPOLA", "INDUCTION"};
    static final double ITEM_KG = 50, LADLE_KG = 1200, WELL_KG = 3000, IF_KG = 1000;
    static final String[] DEFECT = {"misrun", "cold shut", "gas porosity", "sand inclusion", "shrinkage", "hot tear", "hardness / chill", "wrong metal", "burn-on"};

    // ---- saved ----------------------------------------------------------------------------------------------------------
    double greenSand, moisture = 3.4, bedCoke, well, wellCe = 4.1, wellT = 1200, slag, ifSolid, ifLiquid, ifT = 25, lining = 100, ladleKg, ladleT, ladleCe;
    int ladleMetal;                                  // 0 empty, 1 iron, 2 steel
    boolean ladleInoc;
    int stack;                                       // charges stacked in the cupola shaft
    int mouldT, mullT, relineT, fettleT, made, rejected;
    final int[] madeBy = new int[3];
    final int[] defects = new int[DEFECT.length];
    /** the mould line: pattern, state (0 rammed, 1 poured), kg, pour °C, metal, CE, cooling s, sand moisture, inoculated */
    final List<double[]> moulds = new ArrayList<>();
    final List<double[]> fettle = new ArrayList<>();
    final List<String> results = new ArrayList<>();
    // ---- live -----------------------------------------------------------------------------------------------------------
    double meltRate, blastNm3;
    final Trend tWell = new Trend(240), tLadle = new Trend(240), tIf = new Trend(240), tCe = new Trend(240);

    public TileFoundry() {
        super(new Supply(Elec.Level.AC480), new String[]{"Charge bin (coke, iron, scrap, steel, flux)", "Sand bin (sand + clay)", "Castings out"}, new int[]{27, 9, 18}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_blast", "2"}, {"s_coke", "1"}, {"s_mix", "1"}, {"s_ifpow", "3"}, {"s_moist", "1"}, {"s_shake", "3"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? coke(s) || pig(s) || scrap(s) || steel(s) || flux(s) : k == 1 && (sand(s) || clay(s)); }

    static boolean flux(ItemStack s) { return ore(s, "stoneLimestone", "limestone", "dustLimestone") || (s.getItem() == Items.DYE && s.getMetadata() == 15); }
    static boolean sand(ItemStack s) { return ore(s, "sand"); }
    static boolean clay(ItemStack s) { return s.getItem() == Items.CLAY_BALL || ore(s, "clay", "dustClay"); }
    static boolean steelCharge(ItemStack s) { return scrap(s) || steel(s); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int pattern() { return ix("s_pat", 3); }
    int blast() { return BLAST[ix("s_blast", 4)]; }
    int cokeRatio() { return COKE[ix("s_coke", 3)]; }
    int mix() { return ix("s_mix", 3); }
    int ifPow() { return IFPOW[ix("s_ifpow", 4)]; }
    double moistSet() { return MOIST[ix("s_moist", 4)]; }
    int shake() { return SHAKE[ix("s_shake", 4)]; }
    int tapFrom() { return ix("s_tap", 2); }
    boolean blastOn() { return ctl.get("k_blast") == 1 && live() && !estop() && !dcsEsd; }
    boolean ifOn() { return ctl.get("k_if") == 1 && live() && !estop() && !dcsEsd; }
    boolean auto() { return ctl.get("k_auto") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }

    // ---- metallurgy (static: the self-test runs them) -----------------------------------------------------------------
    /** carbon equivalent of a cupola melt from the fraction of steel in the charge and the coke ratio (carbon pick-up) */
    static double ce(double fSteel, int cokeRatio) { return 4.45 * (1 - fSteel) + (3.0 + (12 - cokeRatio) * 0.15) * fSteel; }   // steel scrap picks carbon up from the coke (synthetic iron)
    /** cupola tap temperature (°C) from the coke ratio and the blast (% of nominal) */
    static double cupolaT(int cokeRatio, int blast) { return 1440 + (12 - cokeRatio) * 22 + (blast - 100) * 0.6; }
    /** cupola melt rate (kg/s) at a blast (% of nominal 6000 Nm³/h, ~3 t/h of iron) */
    static double cupolaRate(int blast, int cokeRatio) { return 3000 / 3600.0 * blast / 100 * (10.0 / cokeRatio) * 0.9 + 0.08; }
    /** kg of steel melted per second by an induction furnace at kW (0.6 kWh/kg) */
    static double ifMelt(double kw) { return kw / 0.6 / 3600; }
    /** green-sand compactability (%) from moisture (%) */
    static double compact(double m) { return 12.5 * m; }
    static double[] window(boolean steel) { return steel ? new double[]{1560, 1620} : new double[]{1360, 1420}; }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 15_000;
        if (blastOn()) w += 75_000 * blast() / 100;
        if (ifOn() && (ifSolid > 0 || ifLiquid > 0)) w += ifPow() * 1000.0;
        if (mullT > 0) w += 30_000;
        if (mouldT > 0) w += 22_000;
        if (fettleT > 0) w += 45_000;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double sp = Shape8Config.foundrySpeedup;
        // ---- sand plant ----
        if (mullT > 0 && --mullT == 0) { greenSand = Math.min(400, greenSand + 40); moisture = moistSet() + world.rand.nextGaussian() * 0.12; note(String.format(Locale.ROOT, "MULLER batch done - green sand %.0f, moisture %.2f %%", greenSand, moisture)); }
        moisture += (moistSet() - moisture) * 0.01;                                   // the sand conditioner trims it
        if (auto() && on && mullT == 0 && greenSand < 60) startMull(null);
        // ---- moulding ----
        if (mouldT > 0 && --mouldT == 0) {
            int pt = pattern();
            greenSand -= PAT_SAND[pt];
            moulds.add(new double[]{pt, 0, PAT_KG[pt], 0, 0, 0, 0, moisture, 0});
            note("MOULD rammed: " + PAT[pt] + " (" + moulds.size() + " on the line)");
            PackSounds.play(world, pos, "machine.press", 0.5f, 1.4f);
        }
        if (auto() && on && mouldT == 0 && moulds.size() < 6 && greenSand >= PAT_SAND[pattern()]) startMould(null);
        // ---- cupola ----
        meltRate = 0; blastNm3 = 0;
        if (auto() && blastOn() && stack < 3) charge(null);
        if (blastOn() && bedCoke > 0) {
            blastNm3 = 6000.0 * blast() / 100;
            if (stack > 0) {
                meltRate = cupolaRate(blast(), cokeRatio());
                double m = meltRate * sp;
                double fSteel = new double[]{0.15, 0.4, 0.75}[mix()];
                double ce = ce(fSteel, cokeRatio()) + world.rand.nextGaussian() * 0.04;
                wellCe = well + m > 0 ? (wellCe * well + ce * m) / (well + m) : ce;
                double tt = cupolaT(cokeRatio(), blast()) - (bedCoke < 20 ? 120 : 0);
                wellT = well + m > 0 ? (wellT * well + tt * m) / (well + m) : tt;
                well += m; slag += m * 0.05;
                stackKg -= m;
                if (stackKg <= 0) { stack--; stackKg += stack > 0 ? 10 * ITEM_KG : 0; if (stack == 0) stackKg = 0; }
            }
            bedCoke = Math.max(0, bedCoke - meltRate * sp * 0.09 - 0.02 * sp);           // the bed burns with the iron it melts; the charge coke renews it
        }
        wellT -= well > 0 && !blastOn() ? 0.5 * sp / 10 : 0;
        if (well > WELL_KG) { slag += well - WELL_KG; well = WELL_KG; }
        // ---- induction furnace ----
        if (relineT > 0 && --relineT == 0) { lining = 100; event("INDUCTION FURNACE RELINED"); }
        if (ifOn() && relineT == 0) {
            if (ifSolid > 0) { double m = Math.min(ifSolid, ifMelt(ifPow()) * sp); ifSolid -= m; ifLiquid += m; ifT = Math.max(ifT, 1530); }
            else if (ifLiquid > 0) ifT += ifPow() * sp / (ifLiquid * 0.82) * 0.9;          // superheat: P / (m c)
            if (ifT > 1700 && ifLiquid > 0) lining -= 0.05 * sp;
            lining -= ifLiquid > 0 ? 0.002 * sp : 0;
        }
        if (ifLiquid > 0 && !ifOn()) ifT -= 0.4 * sp / 4;
        if (ifLiquid <= 0) ifT += (25 - ifT) * 0.01;
        if (lining < 5 && ifLiquid > 0 && Shape8Config.runOuts) runOut();
        // ---- ladle ----
        if (ladleKg > 0) ladleT -= 0.6 * Math.min(3, sp / 3);
        // ---- cooling, shakeout, fettling ----
        for (double[] m : moulds) if (m[1] == 1) m[6] += sp / 4;
        while (!moulds.isEmpty() && moulds.get(0)[1] == 1 && (auto() && moulds.get(0)[6] >= shake() || moulds.get(0)[6] >= 300)) shakeout(null);
        if (fettleT > 0 && --fettleT == 0 && !fettle.isEmpty()) inspect(fettle.remove(0));
        if (fettleT == 0 && !fettle.isEmpty() && (auto() || fettle.size() > 3)) fettleT = 8;
        if (ctl.get("k_eject") == 1 && on) eject();
        // ---- trends, alarms, panel ----
        tWell.add((float) (well > 0 ? wellT : Float.NaN)); tLadle.add((float) (ladleKg > 0 ? ladleT : Float.NaN)); tIf.add((float) ifT); tCe.add((float) wellCe);
        alarms(on);
        panel(on);
        if (blastOn() && world.getTotalWorldTime() % 60 < 20) { PackSounds.play(world, pos, "machine.furnace", 0.4f, 0.8f); if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.SMOKE_LARGE, pos.getX() - 0.3, pos.getY() + 2.1, pos.getZ() + 0.6, 4, 0.1, 0.1, 0.1, 0.01); }
    }
    double stackKg, cokeAcc;

    String startMull(EntityPlayer p) {
        if (mullT > 0) return "§eThe muller is running";
        if (count(1, TileFoundry::sand) < 4 || count(1, TileFoundry::clay) < 1) return "§cSand bin needs 4 sand + 1 clay a batch";
        take(1, TileFoundry::sand, 4); take(1, TileFoundry::clay, 1);
        mullT = 6; return "§bMulling a batch of green sand (6 s)";
    }

    String startMould(EntityPlayer p) {
        if (mouldT > 0) return "§eThe moulding machine is busy";
        if (moulds.size() >= 6) return "§cThe mould line is full - pour and shake out";
        if (greenSand < PAT_SAND[pattern()]) return "§cNot enough green sand (" + f0(greenSand) + ", " + PAT[pattern()] + " needs " + PAT_SAND[pattern()] + ") - MULL";
        mouldT = pattern() == 1 ? 8 : 5;
        return "§bRamming a " + PAT[pattern()] + " mould" + (pattern() == 1 ? " + setting the core" : "");
    }

    String charge(EntityPlayer p) {
        if (stack >= 5) return "§eThe shaft is full (5 charges)";
        int metal = 10, cokeN = (int) Math.floor(cokeAcc + 10.0 / cokeRatio());
        int steelN = new int[]{2, 4, 7}[mix()], pigN = metal - steelN;
        if (count(0, Shape8Tile::coke) < cokeN || count(0, Shape8Tile::pig) < pigN || count(0, TileFoundry::steelCharge) < steelN)
            return "§cA charge needs " + cokeN + " coke + " + pigN + " iron + " + steelN + " steel scrap / steel (" + MIX[mix()] + ")";
        take(0, Shape8Tile::coke, cokeN); take(0, Shape8Tile::pig, pigN); take(0, TileFoundry::steelCharge, steelN);
        cokeAcc += 10.0 / cokeRatio() - cokeN;
        boolean fl = !take(0, TileFoundry::flux, 1).isEmpty();
        if (!fl) slag += 40;                                                              // no flux: sticky slag
        bedCoke = Math.min(300, bedCoke + cokeN * ITEM_KG);
        stack++; if (stackKg <= 0) stackKg = metal * ITEM_KG;
        PackSounds.play(world, pos, "machine.clunk", 0.6f, 0.7f);
        return "§aCharge dropped (" + stack + " in the shaft)" + (fl ? "" : " §7- no flux");
    }

    String tap(EntityPlayer p) {
        int from = tapFrom();
        if (ladleKg > 0 && ladleMetal != (from == 0 ? 1 : 2)) return "§cThe ladle holds " + (ladleMetal == 1 ? "iron" : "steel") + " - pour it out first";
        double room = LADLE_KG - ladleKg;
        if (room < 50) return "§eThe ladle is full";
        double got;
        if (from == 0) {
            if (well < 50) return "§cThe cupola well is empty";
            got = Math.min(room, well); ladleT = ladleKg > 0 ? (ladleT * ladleKg + wellT * got) / (ladleKg + got) : wellT - 15; ladleCe = wellCe; well -= got; ladleMetal = 1;
        } else {
            if (ifLiquid < 50) return "§cNo liquid steel in the induction furnace";
            if (ifSolid > 0) return "§cThe charge is not all molten yet";
            got = Math.min(room, ifLiquid); ladleT = ladleKg > 0 ? (ladleT * ladleKg + ifT * got) / (ladleKg + got) : ifT - 20; ladleCe = 0.5; ifLiquid -= got; ladleMetal = 2;
        }
        ladleKg += got; ladleInoc = false;
        event(String.format(Locale.ROOT, "TAPPED %s: %.0f kg at %.0f °C into the ladle (%s)", TAP[from], got, ladleT, who(p)));
        PackSounds.play(world, pos, "machine.arc_furnace", 0.7f, 1.3f);
        return String.format(Locale.ROOT, "§aTapped %.0f kg at %.0f °C", got, ladleT);
    }

    String pour(EntityPlayer p) {
        if (ladleKg <= 0) return "§cThe ladle is empty - TAP a furnace";
        double[] m = null;
        for (double[] x : moulds) if (x[1] == 0) { m = x; break; }
        if (m == null) return "§cNo rammed mould waiting at the pouring station";
        if (ladleKg < m[2]) return "§cThe ladle has " + f0(ladleKg) + " kg - the " + PAT[(int) m[0]] + " mould takes " + f0(m[2]) + " kg";
        ladleKg -= m[2];
        m[1] = 1; m[3] = ladleT; m[4] = ladleMetal; m[5] = ladleCe; m[8] = ladleInoc ? 1 : 0;
        double[] w = window(ladleMetal == 2);
        event(String.format(Locale.ROOT, "POURED %s at %.0f °C (%s window %.0f-%.0f) by %s", PAT[(int) m[0]], ladleT, ladleMetal == 2 ? "steel" : "iron", w[0], w[1], who(p)));
        if (ladleKg < 1) { ladleKg = 0; ladleMetal = 0; }
        PackSounds.play(world, pos, "machine.bubbles", 0.8f, 0.6f);
        if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.LAVA, pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.4, 6, 0.2, 0.1, 0.1, 0.0);
        return "§aPoured";
    }

    void shakeout(EntityPlayer p) {
        double[] m = moulds.remove(0);
        greenSand = Math.min(400, greenSand + PAT_SAND[(int) m[0]] * 0.8);
        fettle.add(m);
        note(String.format(Locale.ROOT, "SHAKEOUT %s after %.0f s (needs %d)%s", PAT[(int) m[0]], m[6], PAT_COOL[(int) m[0]], p == null ? "" : " by " + p.getName()));
        PackSounds.play(world, pos, "machine.crusher", 0.5f, 1.2f);
    }

    /** shot blast, riser cut, MPI: what is wrong with this casting (-1 = sound) */
    int defect(double[] m) {
        int pt = (int) m[0];
        boolean steel = PAT_STEEL[pt];
        if ((m[4] == 2) != steel) return 7;
        double[] w = window(m[4] == 2);
        Random r = world.rand;
        double tp = m[3];
        if (tp < w[0] - 40 && r.nextDouble() < 0.9) return 0;
        if (tp < w[0] && r.nextDouble() < (w[0] - tp) / 50) return 1;
        if (tp > w[1] && r.nextDouble() < (tp - w[1]) / 60) return r.nextBoolean() ? 4 : 8;
        double c = compact(m[7]);
        if (c > 48 && r.nextDouble() < (c - 48) / 10) return 2;
        if (c < 38 && r.nextDouble() < (38 - c) / 8) return 3;
        if (m[6] < PAT_COOL[pt] && r.nextDouble() < (PAT_COOL[pt] - m[6]) / PAT_COOL[pt] * (steel ? 1.4 : 0.8)) return 5;
        if (!steel && (m[5] < 3.9 || m[5] > 4.4) && r.nextDouble() < (m[8] == 1 ? 0.4 : 0.8)) return 6;
        if (!steel && m[8] == 0 && r.nextDouble() < 0.06) return 6;
        return r.nextDouble() < 0.02 ? 2 : -1;
    }

    void inspect(double[] m) {
        int pt = (int) m[0];
        int d = defect(m);
        ItemStack out;
        String res;
        if (d >= 0) { out = scrapOut(2); defects[d]++; rejected++; res = "§c" + PAT[pt] + " REJECT: " + DEFECT[d]; }
        else {
            made++; madeBy[pt]++;
            String rec = String.format(Locale.ROOT, "Cast %.0f °C%s, MPI clear", m[3], m[4] == 1 ? String.format(Locale.ROOT, " CE %.2f", m[5]) : "");
            out = pt == 0 ? spare(ItemSpare.Spare.BRAKE_BLOCKS) : pt == 1 ? spare(ItemSpare.Spare.COUPLER) : ItemShape8.make(ItemShape8.Prod.WHEEL_CASTING, 1);
            res = "§a" + PAT[pt] + " SOUND §7- " + rec;
        }
        if (!give(out)) { fettle.add(0, m); fettleT = 0; return; }
        results.add(0, res); while (results.size() > 14) results.remove(results.size() - 1);
        event(res.replaceAll("§.", ""));
        PackSounds.play(world, pos, "machine.air_tool", 0.4f, 1f);
    }

    void runOut() {
        double lost = ifLiquid;
        ifLiquid = 0; ifSolid = 0; ifT = 25; lining = 0;
        AlarmManager.get(world).raise(world, akey("runout"), AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, String.format(Locale.ROOT, "INDUCTION FURNACE RUN-OUT at foundry %s - %.0f kg of steel through the worn lining into the pit. Furnace tripped: RELINE it", tag(), lost), pos, false);
        event(String.format(Locale.ROOT, "RUN-OUT: %.0f kg lost through the lining", lost));
        PackSounds.play(world, pos, "machine.explosion", 0.8f, 0.8f);
        PackSounds.play(world, pos, "alarm.fire_bell", 1f, 1f);
        if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.LAVA, pos.getX() + 0.5, pos.getY() + 0.3, pos.getZ() + 0.5, 30, 0.6, 0.1, 0.6, 0.0);
    }

    void alarms(boolean on) {
        alarm("well", on && well > WELL_KG * 0.9, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CUPOLA WELL NEARLY FULL at foundry " + tag() + " - TAP before it floods the tuyeres");
        alarm("bed", on && blastOn() && bedCoke < 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CUPOLA BED COKE LOW at foundry " + tag() + " - charge coke");
        alarm("lining", on && lining < 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "INDUCTION FURNACE LINING THIN (%.0f %%) at foundry %s - empty and RELINE it", lining, tag()));
        double[] w = window(ladleMetal == 2);
        alarm("ladle", on && ladleKg > 0 && ladleT < w[0], AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "LADLE COLD at foundry %s: %.0f °C (pour %s from %.0f °C)", tag(), ladleT, ladleMetal == 2 ? "steel" : "iron", w[0]));
        double c = compact(moisture);
        alarm("sand", on && greenSand > 0 && (c < 38 || c > 48), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "GREEN SAND OUT OF SPEC at foundry %s: moisture %.2f %%, compactability %.0f %%", tag(), moisture, c));
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Foundry " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        double[] w = window(ladleMetal == 2);
        put("blastl", blastOn()); put("ifl", ifOn() && (ifSolid > 0 || ifLiquid > 0)); put("autol", on && auto()); put("welll", on && well > WELL_KG * 0.9); put("bedl", on && blastOn() && bedCoke < 20);
        put("linl", on && lining < 20); put("ladl", on && ladleKg > 0 && ladleT < w[0]); put("ladok", on && ladleKg > 0 && ladleT >= w[0] && ladleT <= w[1]); put("hotl", on && ladleKg > 0 && ladleT > w[1]);
        put("sandl", on && (compact(moisture) < 38 || compact(moisture) > 48)); put("mull", on && mullT > 0); put("mldl", on && mouldT > 0); put("fetl", on && fettleT > 0); put("fulll", on && outFree() == 0); put("esdl", powered() && dcsEsd);
        for (int i = 0; i < 6; i++) put("ml" + i, on && i < moulds.size() ? (moulds.get(i)[1] == 1 ? (moulds.get(i)[6] >= PAT_COOL[(int) moulds.get(i)[0]] ? 2 : 1) : 3) : 0);
        put("g_well", (int) Math.round(well / WELL_KG * 100)); put("g_ladle", (int) Math.round(ladleKg / LADLE_KG * 100)); put("g_if", (int) Math.round((ifSolid + ifLiquid) / IF_KG * 100));
        put("g_blast", blastOn() ? blast() * 100 / 120 : 0); put("g_lin", (int) Math.round(lining)); put("g_sand", (int) Math.round(greenSand / 400 * 100));
        put("g_ltemp", ladleKg > 0 ? (int) Math.round(Math.max(0, Math.min(100, (ladleT - 1250) / 450 * 100))) : 0);
        text("d_cup", well > 0 || blastOn() ? String.format(Locale.ROOT, "CUP %.0fKG %.0fC", well, wellT) : "CUPOLA COLD");
        text("d_ce", String.format(Locale.ROOT, "CE %.2f ST %d", wellCe, stack));
        text("d_if", ifSolid + ifLiquid > 0 ? String.format(Locale.ROOT, "IF %.0fKG %.0fC", ifSolid + ifLiquid, ifT) : "IF EMPTY " + f0(lining) + "%");
        text("d_ladle", ladleKg > 0 ? String.format(Locale.ROOT, "LADLE %.0f %.0fC", ladleKg, ladleT) : "LADLE EMPTY");
        text("d_sand", String.format(Locale.ROOT, "SAND %.0f M%.1f C%.0f", greenSand, moisture, compact(moisture)));
        text("d_pat", PAT[pattern()] + " " + moulds.size() + "/6");
        text("d_made", String.format(Locale.ROOT, "GOOD %d SCRAP %d", made, rejected));
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) event("E-STOP (" + who(p) + ") - blast off, induction off"); return estop() ? "§cE-STOP - cupola blast and induction furnace off" : "§aE-stop released"; }
        if (id.equals("k_blast") && ctl.get(id) == 0 && bedCoke <= 0) {
            if (count(0, Shape8Tile::coke) < 4) return "§cLight the cupola on a coke bed: 4 coke in the charge bin first";
            take(0, Shape8Tile::coke, 4); bedCoke = 200; note("COKE BED lit (4 coke)");
        }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zch": return openStore(p, 0);
            case "zsand": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (estop() && !id.equals("shake") && !id.equals("fettle")) return "§cE-STOP is in";
        switch (id) {
            case "mull": return startMull(p);
            case "mould": return startMould(p);
            case "charge": if (!blastOn()) return "§cBlast the cupola first (BLAST key)"; return charge(p);
            case "ifch": {
                if (relineT > 0) return "§eRelining in progress";
                double room = IF_KG - ifSolid - ifLiquid;
                int n = (int) Math.min(count(0, TileFoundry::steelCharge), Math.floor(room / ITEM_KG));
                if (n <= 0) return room < ITEM_KG ? "§eThe induction furnace is full" : "§cNo steel scrap / steel ingots in the charge bin";
                take(0, TileFoundry::steelCharge, n); ifSolid += n * ITEM_KG;
                return "§aCharged " + n + " x 50 kg of steel into the induction furnace";
            }
            case "tap": return tap(p);
            case "pour": return pour(p);
            case "inoc": {
                if (ladleMetal != 1) return "§7Inoculation is for iron in the ladle";
                if (ladleInoc) return "§7Already inoculated";
                ladleInoc = true; ladleT -= 5; return "§aFerrosilicon inoculant added to the ladle stream";
            }
            case "deslag": { double s = slag; slag = 0; return "§7Slag tapped off (" + f0(s) + " kg)"; }
            case "shake": {
                if (moulds.isEmpty() || moulds.get(0)[1] == 0) return "§cNo poured mould at the shakeout";
                double[] m = moulds.get(0); boolean early = m[6] < PAT_COOL[(int) m[0]];
                shakeout(p); return early ? "§6Shaken out EARLY (" + f0(m[6]) + " of " + PAT_COOL[(int) m[0]] + " s) - hot tear risk" : "§aShaken out";
            }
            case "fettle": if (fettle.isEmpty()) return "§7Nothing at the fettling bench"; if (fettleT > 0) return "§eFettling"; fettleT = 8; return "§bShot blast, riser cut and MPI (8 s)";
            case "reline": {
                if (ifLiquid + ifSolid > 0) return "§cEmpty the induction furnace first";
                if (relineT > 0) return "§eRelining";
                if (count(1, TileFoundry::sand) < 4 || count(1, TileFoundry::clay) < 2) return "§cA reline takes 4 sand + 2 clay from the sand bin";
                take(1, TileFoundry::sand, 4); take(1, TileFoundry::clay, 2);
                relineT = 60; AlarmManager.get(world).clear(akey("runout")); event("RELINING the induction furnace (" + who(p) + ")"); return "§bRelining (60 s)";
            }
            case "drop": { bedCoke = 0; stack = 0; stackKg = 0; event("CUPOLA BOTTOM DROPPED - campaign over (" + who(p) + ")"); PackSounds.play(world, pos, "machine.clunk", 1f, 0.5f); return "§7Bottom doors dropped - the cupola is out"; }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Railway Foundry " + tag(), (blastOn() ? "§aBLAST " : "§7cold ") + String.format(Locale.ROOT, "§f%s · %d/6 moulds · good %d scrap %d", PAT[pattern()], moulds.size(), made, rejected), page,
                "OVERVIEW", "MELT", "SAND + MOULDS", "QUALITY", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        double[] w = window(ladleMetal == 2);
        switch (page) {
            case 1 -> {
                s.pen("CUPOLA °C", 0xFF8030, 1300, 1700, Double.NaN, tWell.get()).pen("LADLE °C", 0xFFFF60, 1300, 1700, (w[0] + w[1]) / 2, tLadle.get()).pen("IF °C", 0x60C0FF, 1300, 1750, 1600, tIf.get()).pen("CE", 0x60FF60, 3, 5, 4.15, tCe.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Cupola: blast §f%.0f Nm³/h §7· coke 1:%d · §f%s §7· melt §f%.1f t/h §7· shaft §f%d §7charges · bed coke §f%.0f kg §7· slag %.0f kg", blastNm3, cokeRatio(), MIX[mix()], meltRate * 3.6, stack, bedCoke, slag));
                s.line(String.format(Locale.ROOT, "§7Induction: §f%d kW §7· solid §f%.0f §7liquid §f%.0f kg §7at §f%.0f °C §7· lining §f%.0f %%", ifPow(), ifSolid, ifLiquid, ifT, lining));
                s.bar("WELL", well, WELL_KG, well > WELL_KG * 0.9 ? R : G, String.format(Locale.ROOT, "%.0f kg %.0f °C CE %.2f", well, wellT, wellCe));
                s.bar("LADLE", ladleKg, LADLE_KG, ladleKg > 0 && (ladleT < w[0] || ladleT > w[1]) ? A : G, ladleKg > 0 ? String.format(Locale.ROOT, "%.0f kg %s %.0f °C", ladleKg, ladleMetal == 2 ? "steel" : "iron", ladleT) : "empty");
                s.bar("INDUCTION", ifSolid + ifLiquid, IF_KG, G, f0(ifLiquid) + " liquid / " + f0(ifSolid) + " solid");
                s.bar("LINING", lining, 100, lining < 20 ? R : G, f0(lining) + " %");
                s.button("k_blast", "BLAST", blastOn() ? Pg.GREEN : Pg.GREY).button("charge", "CHARGE", Pg.AMBER).button("s_coke", "COKE 1:" + cokeRatio(), Pg.PURPLE).button("s_mix", MIX[mix()], Pg.PURPLE).button("s_blast", "BLAST " + blast() + "%", Pg.BLUE)
                        .button("k_if", "INDUCTION", ifOn() ? Pg.GREEN : Pg.GREY).button("ifch", "IF CHARGE", Pg.AMBER).button("s_ifpow", ifPow() + " KW", Pg.BLUE).button("s_tap", "TAP " + TAP[tapFrom()], Pg.PURPLE).button("tap", "TAP", Pg.RED)
                        .button("inoc", "INOCULATE", Pg.GREY).button("deslag", "DESLAG", Pg.GREY).button("reline", "RELINE", Pg.AMBER).button("drop", "DROP BOTTOM", Pg.GREY);
            }
            case 2 -> {
                double c = compact(moisture);
                s.line(String.format(Locale.ROOT, "§7Green sand §f%.0f §7units · moisture §f%.2f %% §7(set %.1f) · compactability §f%.0f %% §7(38-48) · sand bin §f%d §7sand §f%d §7clay", greenSand, moisture, moistSet(), c, count(1, TileFoundry::sand), count(1, TileFoundry::clay)));
                s.line("§7Mould line (pouring station first):");
                for (int i = 0; i < moulds.size(); i++) {
                    double[] m = moulds.get(i);
                    s.line(String.format(Locale.ROOT, "  §f%d %-11s %s", i + 1, PAT[(int) m[0]], m[1] == 0 ? "§erammed - waiting for metal" : String.format(Locale.ROOT, "§bpoured %.0f °C %s · cooled %.0f / %d s%s", m[3], m[4] == 2 ? "steel" : "iron", m[6], PAT_COOL[(int) m[0]], m[6] >= PAT_COOL[(int) m[0]] ? " §aREADY" : "")));
                }
                if (moulds.isEmpty()) s.line("  §8(empty)");
                s.line("§7Fettling queue: §f" + fettle.size());
                s.bar("COMPACT", c, 60, c < 38 || c > 48 ? A : G, f0(c) + " %");
                s.bar("SAND", greenSand, 400, greenSand < 20 ? A : G, f0(greenSand));
                s.button("mull", "MULL", Pg.BLUE).button("s_moist", "WATER " + moistSet() + "%", Pg.PURPLE).button("s_pat", PAT[pattern()], Pg.PURPLE).button("mould", "RAM MOULD", Pg.AMBER).button("pour", "POUR", Pg.RED)
                        .button("s_shake", "SHAKEOUT " + shake() + "S", Pg.PURPLE).button("shake", "SHAKE OUT", Pg.AMBER).button("fettle", "FETTLE", Pg.GREY).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Sound castings §a%d §7(brake block sets %d · knuckles %d · wheels %d) · scrapped §c%d", made, madeBy[0], madeBy[1], madeBy[2], rejected));
                StringBuilder b = new StringBuilder("§7Defects: ");
                for (int i = 0; i < DEFECT.length; i++) if (defects[i] > 0) b.append("§f").append(DEFECT[i]).append(" §c").append(defects[i]).append("  ");
                s.line(b.toString());
                for (String r : results) s.line(r);
                s.button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> logLines(s);
            default -> {
                s.box(2, 4, 12, 12, greenSand > 20 ? 0x8A7040 : Gy, "SAND/" + f0(greenSand), "mull");
                s.box(2, 22, 12, 10, mouldT > 0 ? 0xD0A020 : 0x5A6070, "MOULD/" + PAT[pattern()].split(" ")[0], "mould");
                s.box(20, 2, 10, 26, blastOn() ? 0xC05020 : Gy, "CUPOLA/" + f0(well) + "kg", "charge");
                s.box(33, 14, 10, 14, ifLiquid > 0 ? 0xD06030 : Gy, "IF/" + f0(ifT), "ifch");
                s.box(26, 34, 12, 10, ladleKg > 0 ? (ladleT >= w[0] && ladleT <= w[1] ? 0x30A050 : 0xC08010) : Gy, "LADLE/" + f0(ladleKg), "tap");
                for (int i = 0; i < 6; i++) {
                    int col = i < moulds.size() ? (moulds.get(i)[1] == 0 ? 0x8A7A5A : moulds.get(i)[6] >= PAT_COOL[(int) moulds.get(i)[0]] ? 0x3A8A50 : 0xB04020) : 0x303438;
                    s.box(46 + i * 7.5, 36, 6.5, 8, col, i < moulds.size() ? PAT[(int) moulds.get(i)[0]].substring(0, 2) : "-", i == 0 ? "pour" : "");
                }
                s.box(91, 20, 8, 12, fettle.isEmpty() ? Gy : 0x6A6AA0, "FETTLE/" + fettle.size(), "fettle");
                s.box(91, 4, 8, 12, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT", "zout");
                s.pipe(14, 27, 46, 40, 0x8A7040, mouldT > 0);
                s.pipe(25, 28, 30, 34, 0xFF8030, false); s.pipe(38, 28, 34, 34, 0xFF8030, false);
                s.pipe(38, 39, 46, 40, 0xFFB020, false); s.pipe(88, 40, 91, 26, 0x808080, fettleT > 0); s.pipe(95, 20, 95, 16, 0x808080, false);
                s.bar("LADLE", ladleKg > 0 ? ladleT - 1250 : 0, 450, ladleKg > 0 && (ladleT < w[0] || ladleT > w[1]) ? A : G, ladleKg > 0 ? String.format(Locale.ROOT, "%.0f °C (pour %.0f-%.0f)", ladleT, w[0], w[1]) : "empty");
                s.bar("CUPOLA", well, WELL_KG, well > WELL_KG * 0.9 ? R : G, String.format(Locale.ROOT, "%.0f kg CE %.2f", well, wellCe));
                s.bar("CHARGE BIN", count(0, x -> true), 27 * 64, G, count(0, Shape8Tile::coke) + " coke · " + count(0, Shape8Tile::pig) + " iron · " + count(0, TileFoundry::steelCharge) + " steel");
                s.bar("SAND", compact(moisture), 60, compact(moisture) < 38 || compact(moisture) > 48 ? A : G, String.format(Locale.ROOT, "compact %.0f %%", compact(moisture)));
                s.button("tap", "TAP", Pg.RED).button("pour", "POUR", Pg.RED).button("mould", "RAM MOULD", Pg.AMBER).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Foundry " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "cupola %s %.0f kg · IF %.0f kg %.0f °C · ladle %.0f kg · %d moulds · good %d scrap %d", blastOn() ? "BLAST" : "off", well, ifLiquid + ifSolid, ifT, ladleKg, moulds.size(), made, rejected);
    }
    @Override public int wiredLamp() { return !live() ? 3 : lining < 20 || well > WELL_KG * 0.9 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("cupolaKg", well); m.put("ladleKg", ladleKg); m.put("ladleC", ladleT); m.put("good", made); m.put("scrap", rejected); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        double[] v = {greenSand, moisture, bedCoke, well, wellCe, wellT, slag, ifSolid, ifLiquid, ifT, lining, ladleKg, ladleT, ladleCe, stackKg, cokeAcc};
        for (int i = 0; i < v.length; i++) t.setDouble("v" + i, v[i]);
        t.setInteger("ladleMetal", ladleMetal); t.setBoolean("inoc", ladleInoc); t.setInteger("stack", stack);
        t.setInteger("mouldT", mouldT); t.setInteger("mullT", mullT); t.setInteger("relineT", relineT); t.setInteger("fettleT", fettleT); t.setInteger("made", made); t.setInteger("rej", rejected);
        t.setIntArray("madeBy", madeBy); t.setIntArray("defects", defects);
        t.setString("moulds", enc(moulds)); t.setString("fettle", enc(fettle)); t.setString("results", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        if (t.hasKey("v0")) {
            greenSand = t.getDouble("v0"); moisture = t.getDouble("v1"); bedCoke = t.getDouble("v2"); well = t.getDouble("v3"); wellCe = t.getDouble("v4"); wellT = t.getDouble("v5"); slag = t.getDouble("v6");
            ifSolid = t.getDouble("v7"); ifLiquid = t.getDouble("v8"); ifT = t.getDouble("v9"); lining = t.getDouble("v10"); ladleKg = t.getDouble("v11"); ladleT = t.getDouble("v12"); ladleCe = t.getDouble("v13"); stackKg = t.getDouble("v14"); cokeAcc = t.getDouble("v15");
        }
        ladleMetal = t.getInteger("ladleMetal"); ladleInoc = t.getBoolean("inoc"); stack = t.getInteger("stack");
        mouldT = t.getInteger("mouldT"); mullT = t.getInteger("mullT"); relineT = t.getInteger("relineT"); fettleT = t.getInteger("fettleT"); made = t.getInteger("made"); rejected = t.getInteger("rej");
        int[] a = t.getIntArray("madeBy"); System.arraycopy(a, 0, madeBy, 0, Math.min(a.length, 3));
        a = t.getIntArray("defects"); System.arraycopy(a, 0, defects, 0, Math.min(a.length, defects.length));
        dec(t.getString("moulds"), moulds); dec(t.getString("fettle"), fettle);
        results.clear(); for (String r : t.getString("results").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    static String enc(List<double[]> l) {
        StringBuilder b = new StringBuilder();
        for (double[] m : l) { if (b.length() > 0) b.append(';'); for (int i = 0; i < m.length; i++) b.append(i == 0 ? "" : ",").append(m[i]); }
        return b.toString();
    }
    static void dec(String s, List<double[]> l) {
        l.clear();
        if (s.isEmpty()) return;
        for (String m : s.split(";")) { String[] p = m.split(","); double[] d = new double[9]; for (int i = 0; i < Math.min(9, p.length); i++) d[i] = Double.parseDouble(p[i]); l.add(d); }
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        // brake blocks (grey iron) want CE 3.9-4.4: the BALANCED mix at 1:10 lands in it, SCRAP RICH at 1:12 below
        double ceBal = ce(0.4, 10), ceScrap = ce(0.75, 12), cePig = ce(0.15, 8);
        if (ceBal < 3.9 || ceBal > 4.4) bad.add(String.format(Locale.ROOT, "balanced charge CE %.2f not 3.9-4.4", ceBal));
        if (ceScrap >= 3.9) bad.add(String.format(Locale.ROOT, "scrap-rich charge CE %.2f should be under 3.9 (chill)", ceScrap));
        if (cePig <= ceBal) bad.add("pig-rich charge not higher in CE");
        // cupola tap temperature: hotter with more coke, and a 1:10 / 100 % cupola taps inside the iron pouring window + a ladle margin
        if (cupolaT(8, 100) <= cupolaT(12, 100)) bad.add("more coke does not run hotter");
        if (cupolaT(10, 100) < window(false)[1] || cupolaT(10, 100) > 1600) bad.add(String.format(Locale.ROOT, "1:10 cupola taps at %.0f °C", cupolaT(10, 100)));
        double r = cupolaRate(100, 10) * 3.6;
        if (r < 2 || r > 4) bad.add(String.format(Locale.ROOT, "nominal cupola melts %.1f t/h (2-4 expected)", r));
        // induction furnace: 1 t at 1000 kW melts in ~36 min real time
        double min = 1000 / ifMelt(1000) / 60;
        if (min < 30 || min > 42) bad.add(String.format(Locale.ROOT, "1 t at 1 MW melts in %.0f min", min));
        // green sand: the middle two moisture settings give compactability in the 38-48 window
        if (compact(MOIST[1]) < 38 || compact(MOIST[2]) > 48) bad.add("moisture settings vs compactability window");
        if (PAT.length != PAT_KG.length || PAT.length != PAT_SAND.length || PAT.length != PAT_COOL.length || PAT.length != PAT_STEEL.length) bad.add("pattern tables");
        if (enc(Collections.singletonList(new double[]{2, 1, 450, 1590, 2, 0.5, 120, 3.4, 0})).isEmpty()) bad.add("mould encoding");
        List<double[]> back = new ArrayList<>(); dec(enc(Collections.singletonList(new double[]{2, 1, 450, 1590, 2, 0.5, 120, 3.4, 1})), back);
        if (back.size() != 1 || back.get(0)[3] != 1590 || back.get(0)[8] != 1) bad.add("mould save / load");
        return bad;
    }
}
