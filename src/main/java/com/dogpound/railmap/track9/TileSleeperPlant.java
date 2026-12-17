package com.dogpound.railmap.track9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.steel8.ItemSteel;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Concrete Sleeper Plant (batch 9 #2): long-line pretensioned monoblock sleepers on two 100 m casting beds.
 * <ul>
 *   <li>OIL the moulds, lay 8 STRANDs (7 mm, 1770 MPa: Fpk 68 kN) from the pay-off, TENSION them with the jack to the
 *   target force - the stroke is the real elongation δ = F·L / (E·A) (≈ 0.67 m at 50 kN on 100 m) - and LOCK the
 *   wedges (6 mm draw-in loss). Past 0.8 Fpk strands can snap.</li>
 *   <li>POUR: the batcher mixes cement, sand and gravel at the w/c ratio (Abrams: f28 = 96.5 / 7^(w/c) MPa); the paver's
 *   vibrators run the set time (short = honeycombing, long = segregation).</li>
 *   <li>CURE under the steam hoods: preset delay, ramp rate, maximum temperature, hold. Strength from the equivalent age
 *   (Arrhenius, Q/R 4000 K) on the steam-cured high-early cement curve f(t) = f28 · t / (0.7 + 0.98 t). Fast ramps
 *   micro-crack, concrete over 70 °C risks delayed ettringite.</li>
 *   <li>DETENSION once the transfer strength is reached (slow jack release, or fast flame cutting = end cracks), SAW the
 *   line into sleepers with the diamond saw, inspect: effective prestress after losses ≥ 300 kN and the rail-seat
 *   moment ≥ 26 kN·m (UIC 60, 22.5 t axle) - good sleepers carry irTie, so Immersive Railroading and the track layers
 *   take them; rejects are crushed to gravel.</li>
 * </ul>
 * 12 V + 480 V 3φ (hydraulic pump, batcher, vibrators, 120 kW steam generator, saw).
 */
public class TileSleeperPlant extends Shape8Tile {
    static final int PER_BED = 8, WIRES = 8;
    static final double FPK = 68.1, L_BED = 100, E_GPA = 195, A_MM2 = 38.5, DRAW_IN_MM = 6, ES_LOSS = 0.045, LT_LOSS = 0.15, P_MIN = 300, M_REQ = 26;
    static final int[] FORCE = {45, 50, 55, 60}, VIB = {30, 60, 90, 150}, PRE = {1, 2, 3, 4}, RAMP = {10, 15, 20, 30}, TMAX = {55, 60, 65, 70, 80}, TRANS = {30, 35, 40};
    static final double[] WC = {0.32, 0.36, 0.40, 0.45};
    static final String[] STAGE = {"EMPTY", "OILED", "STRANDS", "TENSIONED", "LOCKED", "CAST", "DETENSIONED"};

    /** one casting bed */
    static final class Bed {
        int st, wires, snapped;
        double force, lockF, pourT, wc, vib, f28, ageH, eqH, concT = 20, chamT = 20, maxT = 20, maxRamp, preset, fci;
        boolean hood, honey, seg, slip, endCrack, micro;

        NBTTagCompound save() {
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("st", st); t.setInteger("wires", wires); t.setInteger("snapped", snapped);
            double[] v = {force, lockF, pourT, wc, vib, f28, ageH, eqH, concT, chamT, maxT, maxRamp, preset, fci};
            for (int i = 0; i < v.length; i++) t.setDouble("v" + i, v[i]);
            t.setBoolean("hood", hood); t.setBoolean("honey", honey); t.setBoolean("seg", seg); t.setBoolean("slip", slip); t.setBoolean("endCrack", endCrack); t.setBoolean("micro", micro);
            return t;
        }

        void load(NBTTagCompound t) {
            st = t.getInteger("st"); wires = t.getInteger("wires"); snapped = t.getInteger("snapped");
            double[] v = new double[14];
            for (int i = 0; i < v.length; i++) v[i] = t.getDouble("v" + i);
            force = v[0]; lockF = v[1]; pourT = v[2]; wc = v[3]; vib = v[4]; f28 = v[5]; ageH = v[6]; eqH = v[7]; concT = v[8]; chamT = v[9]; maxT = v[10]; maxRamp = v[11]; preset = v[12]; fci = v[13];
            hood = t.getBoolean("hood"); honey = t.getBoolean("honey"); seg = t.getBoolean("seg"); slip = t.getBoolean("slip"); endCrack = t.getBoolean("endCrack"); micro = t.getBoolean("micro");
        }

        double strength() { return st >= 5 ? strengthAt(f28, eqH / 24) : 0; }
        void clear() { load(new NBTTagCompound()); concT = chamT = maxT = 20; }
    }

    // ---- saved -----------------------------------------------------------------------------------------------------------
    final Bed[] beds = {new Bed(), new Bed()};
    int strandLoads, sawT, sawBed = -1, made, rejected, snaps;
    double blade = 1;
    final List<String> results = new ArrayList<>();
    // ---- live ------------------------------------------------------------------------------------------------------------
    boolean pumping;
    final Trend tT1 = new Trend(240), tT2 = new Trend(240), tF1 = new Trend(240), tF2 = new Trend(240), tJack = new Trend(240);

    public TileSleeperPlant() {
        super(new Supply(Elec.Level.AC480), new String[]{"Aggregate bin (sand, gravel)", "Cement silo (cement, concrete powder)", "Strand + shoulders (steel, rail clips)", "Finished sleepers"},
                new int[]{18, 9, 9, 27}, new boolean[]{true, true, true});
        for (String[] d : new String[][]{{"s_force", "1"}, {"s_wc", "1"}, {"s_vib", "1"}, {"s_pre", "2"}, {"s_ramp", "1"}, {"s_max", "1"}, {"s_trans", "1"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? sand(s) || gravel(s) : k == 1 ? cement(s) : k == 2 && (strandSteel(s) || clips(s)); }

    static boolean sand(ItemStack s) { return ore(s, "sand"); }
    static boolean gravel(ItemStack s) { return s.getItem() == Item.getItemFromBlock(Blocks.GRAVEL) || ore(s, "gravel"); }
    static boolean cement(ItemStack s) { return s.getItem() == Item.getItemFromBlock(Blocks.CONCRETE_POWDER) || ore(s, "dustCement", "cement", "itemCement"); }
    static boolean strandSteel(ItemStack s) { return ItemSteel.is(s, ItemSteel.M.BILLET) || steel(s); }
    static boolean clips(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.CLIPS || ore(s, "railClip"); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int sel() { return ix("s_bed", 2); }
    Bed bed() { return beds[sel()]; }
    int forceSet() { return FORCE[ix("s_force", 4)]; }
    double wcSet() { return WC[ix("s_wc", 4)]; }
    int vibSet() { return VIB[ix("s_vib", 4)]; }
    int presetH() { return PRE[ix("s_pre", 4)]; }
    int rampSet() { return RAMP[ix("s_ramp", 4)]; }
    int maxSet() { return TMAX[ix("s_max", 5)]; }
    int transSet() { return TRANS[ix("s_trans", 3)]; }
    boolean ok() { return live() && !estop() && !dcsEsd; }
    boolean steamOn() { return ctl.get("k_steam") == 1 && ok(); }
    boolean pumpOn() { return ctl.get("k_pump") == 1 && ok(); }
    boolean auto() { return ctl.get("k_auto") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }

    // ---- concrete + prestress (static: the self-test runs them) ----------------------------------------------------------
    /** Abrams: 28-day cube strength (MPa) from the water/cement ratio */
    static double f28(double wc) { return 96.5 / Math.pow(7, wc); }
    /** steam-cured high-early cement: strength at an equivalent age of d days at 20 °C */
    static double strengthAt(double f28, double d) { return d <= 0 ? 0 : f28 * d / (0.7 + 0.98 * d); }
    /** Arrhenius age factor at T °C against 20 °C (Q/R = 4000 K) */
    static double ageFactor(double T) { return Math.exp(4000 * (1 / 293.0 - 1 / (T + 273))); }
    /** jack stroke (mm) of one strand at F kN on the 100 m bed */
    static double elongation(double kN) { return kN * 1000 * L_BED / (E_GPA * 1e9 * A_MM2 * 1e-6) * 1000; }
    /** force left in a strand after the wedges draw in */
    static double afterLock(double kN) { double d = elongation(kN); return d <= 0 ? 0 : kN * (1 - DRAW_IN_MM / d); }
    /** effective prestress (kN) in a sleeper after elastic shortening and long-term losses */
    static double pEff(double lockKN, int wires) { return lockKN * wires * (1 - ES_LOSS) * (1 - LT_LOSS); }
    /** positive rail-seat moment capacity (kN·m) from the prestress and the concrete */
    static double mCap(double pEff, double f28) { return 0.06 * pEff + 0.25 * f28; }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 12_000;
        if (pumping) w += 22_000;
        for (Bed b : beds) { if (b.pourT > 0) w += 75_000; if (b.st == 5 && b.hood && steamOn()) w += 120_000; }
        if (sawT > 0) w += 45_000;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double dtH = Track9Config.cureSpeedup / 3600.0;                       // plant hours this real second
        pumping = false;
        for (int i = 0; i < 2; i++) {
            Bed b = beds[i];
            // ---- tensioning: the jack ramps 2 kN a second while the pump runs ----
            if (b.st == 3 && b.force < forceSet() + 8 && ctl.get("jack" + i) == 1) {
                if (!pumpOn()) ctl.set("jack" + i, 0);
                else {
                    pumping = true;
                    b.force = Math.min(FPK, b.force + 2);
                    if (auto() && b.force >= forceSet()) { ctl.set("jack" + i, 0); note("BED " + (i + 1) + " jack at target " + forceSet() + " kN"); }
                    if (Track9Config.strandSnaps && b.force > 0.8 * FPK) {
                        double p = (b.force / FPK - 0.8) * 0.25;
                        int lost = 0;
                        for (int w = 0; w < b.wires; w++) if (world.rand.nextDouble() < p) lost++;
                        if (lost > 0) snap(i, b, lost);
                    }
                }
            }
            if (b.st == 3 && b.force >= forceSet() + 8) ctl.set("jack" + i, 0);
            // ---- pouring ----
            if (b.pourT > 0 && ok() && --b.pourT == 0) {
                b.st = 5; b.ageH = 0; b.eqH = 0; b.concT = 20; b.chamT = 20; b.maxT = 20; b.maxRamp = 0;
                event(String.format(Locale.ROOT, "BED %d CAST: w/c %.2f (f28 %.0f MPa), vibrated %.0f s%s%s", i + 1, b.wc, b.f28, b.vib, b.honey ? " - HONEYCOMBING" : "", b.seg ? " - SEGREGATION" : ""));
                if (auto()) b.hood = true;
            }
            // ---- curing ----
            if (b.st == 5) {
                b.ageH += dtH;
                double target = 20;
                if (b.hood && steamOn() && b.ageH > b.preset) target = Math.min(maxSet(), 20 + (b.ageH - b.preset) * rampSet());
                double prev = b.chamT;
                b.chamT += (target - b.chamT) * Math.min(1, dtH * 2);
                double ramp = dtH > 0 ? (b.chamT - prev) / dtH : 0;
                if (b.ageH > 0.25) b.maxRamp = Math.max(b.maxRamp, ramp);
                double hyd = b.ageH > 2 && b.ageH < 14 ? 6 : 0;                     // the heat of hydration
                b.concT += (b.chamT + hyd - b.concT) * Math.min(1, dtH * 1.2);
                b.maxT = Math.max(b.maxT, b.concT);
                b.eqH += dtH * ageFactor(b.concT);
                if (auto() && b.strength() >= transSet() + 2 && sawBed != i) detension(i, null);
            }
        }
        if (sawT > 0 && ok() && --sawT == 0 && sawBed >= 0) finishSaw(sawBed);
        if (auto() && on) autoStep();
        if (ctl.get("k_eject") == 1 && on) eject();
        tT1.add((float) (beds[0].st == 5 ? beds[0].concT : Float.NaN)); tT2.add((float) (beds[1].st == 5 ? beds[1].concT : Float.NaN));
        tF1.add((float) beds[0].strength()); tF2.add((float) beds[1].strength()); tJack.add((float) Math.max(beds[0].st == 3 ? beds[0].force : 0, beds[1].st == 3 ? beds[1].force : 0));
        alarms(on);
        panel(on);
        if (pumping && world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.jack", 0.4f, 1.0f);
        for (Bed b : beds) if (b.st == 5 && b.hood && steamOn() && b.chamT > 35 && world instanceof WorldServer ws && world.rand.nextInt(4) == 0)
            ws.spawnParticle(EnumParticleTypes.CLOUD, pos.getX() + world.rand.nextDouble(), pos.getY() + 0.9, pos.getZ() + 0.5, 2, 0.6, 0.05, 0.2, 0.01);
    }

    void snap(int i, Bed b, int lost) {
        b.wires -= lost; b.snapped += lost; snaps += lost;
        AlarmManager.get(world).raise(world, akey("snap") + ":" + world.getTotalWorldTime(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR,
                String.format(Locale.ROOT, "STRAND SNAPPED on bed %d at sleeper plant %s: %d strand(s) at %.1f kN (%.0f %% Fpk) - keep clear of the bed ends", i + 1, tag(), lost, b.force, b.force / FPK * 100), pos, false);
        event(String.format(Locale.ROOT, "BED %d: %d STRAND(S) SNAPPED at %.1f kN", i + 1, lost, b.force));
        PackSounds.play(world, pos, "machine.explosion", 0.4f, 1.8f);
    }

    // ---- the steps (a push or AUTO; on the bed the BED selector points at) ----------------------------------------------------
    String oil(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st != 0) return "§cBed " + (i + 1) + " is " + STAGE[b.st];
        b.clear(); b.st = 1;
        return "§aBed " + (i + 1) + " cleaned and mould oil sprayed";
    }

    String strand(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st != 1) return b.st == 0 ? "§cOIL the moulds first" : "§cBed " + (i + 1) + " is " + STAGE[b.st];
        if (strandLoads <= 0) {
            ItemStack s = take(2, TileSleeperPlant::strandSteel, 1);
            if (s.isEmpty()) return "§cNo steel for the strand pay-off (a steel billet = 16 bed loads, an ingot = 1)";
            strandLoads += ItemSteel.is(s, ItemSteel.M.BILLET) ? 16 : 1;
        }
        strandLoads--;
        b.st = 2; b.wires = WIRES; b.snapped = 0; b.force = 0;
        PackSounds.play(world, pos, "machine.conveyor", 0.5f, 1.2f);
        return "§a" + WIRES + " strands run out along bed " + (i + 1) + " and anchored (" + strandLoads + " loads left on the pay-off)";
    }

    String tension(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st == 2) b.st = 3;
        if (b.st != 3) return "§cBed " + (i + 1) + " is " + STAGE[b.st];
        if (!pumpOn()) return "§cHydraulic pump off (PUMP key)";
        ctl.set("jack" + i, 1);
        return String.format(Locale.ROOT, "§bJacking bed %d toward %d kN per strand (stroke %.0f mm)", i + 1, forceSet(), elongation(forceSet()));
    }

    String lock(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st != 3) return "§cNothing being tensioned on bed " + (i + 1);
        if (b.force < 20) return "§cThe strands are slack (" + f1s(b.force) + " kN)";
        ctl.set("jack" + i, 0);
        b.lockF = afterLock(b.force);
        b.st = 4;
        event(String.format(Locale.ROOT, "BED %d LOCKED: jack %.1f kN, %.0f mm stroke, after draw-in %.1f kN x %d strands", i + 1, b.force, elongation(b.force), b.lockF, b.wires));
        PackSounds.play(world, pos, "machine.clunk", 0.6f, 1.3f);
        return String.format(Locale.ROOT, "§aWedges seated: %.1f kN per strand after draw-in", b.lockF);
    }

    String pour(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st != 4) return b.st == 3 ? "§cLOCK the strands first" : "§cBed " + (i + 1) + " is " + STAGE[b.st];
        for (Bed o : beds) if (o.pourT > 0) return "§eThe paver is busy";
        int cem = 4, sand = 4, grav = 6, clip = PER_BED / 2;
        if (count(1, TileSleeperPlant::cement) < cem || count(0, TileSleeperPlant::sand) < sand || count(0, TileSleeperPlant::gravel) < grav || count(2, TileSleeperPlant::clips) < clip)
            return "§cA bed needs " + cem + " cement + " + sand + " sand + " + grav + " gravel + " + clip + " rail clips (cast-in shoulders)";
        take(1, TileSleeperPlant::cement, cem); take(0, TileSleeperPlant::sand, sand); take(0, TileSleeperPlant::gravel, grav); take(2, TileSleeperPlant::clips, clip);
        b.wc = wcSet() + world.rand.nextGaussian() * 0.01; b.f28 = f28(b.wc); b.vib = vibSet(); b.preset = presetH();
        double need = b.wc < 0.35 ? 60 : 45;
        b.honey = b.vib < need && world.rand.nextDouble() < (need - b.vib) / 40 + 0.3;
        b.seg = b.vib > 120 && world.rand.nextDouble() < 0.5 + (b.wc - 0.4);
        b.pourT = 8 + (int) (b.vib / 15);
        PackSounds.play(world, pos, "machine.conveyor", 0.8f, 0.7f);
        return String.format(Locale.ROOT, "§bPaving bed %d: w/c %.2f, vibrators %d s", i + 1, b.wc, vibSet());
    }

    String hood(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st != 5) return "§cNothing cast on bed " + (i + 1);
        b.hood = !b.hood;
        return b.hood ? "§aSteam hood down over bed " + (i + 1) + (steamOn() ? "" : " §7(steam generator off)") : "§7Hood lifted off bed " + (i + 1);
    }

    String detension(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st != 5) return "§cBed " + (i + 1) + " is " + STAGE[b.st];
        if (!pumpOn() && ix("s_rel", 2) == 0) return "§cSlow release needs the hydraulic pump";
        b.fci = b.strength();
        if (b.fci < 15) return String.format(Locale.ROOT, "§cOnly %.0f MPa - the concrete would crush round the strands", b.fci);
        b.slip = world.rand.nextDouble() < Math.max(0, Math.min(1, (35 - b.fci) / 10));
        b.endCrack = ix("s_rel", 2) == 1 && world.rand.nextDouble() < 0.25;
        b.micro = b.maxRamp > 20 && world.rand.nextDouble() < (b.maxRamp - 20) / 15 + 0.2;
        b.st = 6; b.hood = false;
        event(String.format(Locale.ROOT, "BED %d DETENSIONED at %.1f MPa (%s release)%s", i + 1, b.fci, ix("s_rel", 2) == 1 ? "FAST flame-cut" : "slow jack", b.slip ? " - STRAND SLIP" : ""));
        PackSounds.play(world, pos, ix("s_rel", 2) == 1 ? "machine.welding" : "machine.jack", 0.6f, 0.9f);
        return String.format(Locale.ROOT, "§aStrands released at %.1f MPa", b.fci);
    }

    String saw(int i, EntityPlayer p) {
        Bed b = beds[i];
        if (b.st != 6) return "§cBed " + (i + 1) + " is not detensioned";
        if (sawT > 0) return "§eThe saw is cutting";
        if (blade <= 0) return "§cThe diamond blade is worn out - BLADE CHANGE";
        if (outFree() < 2) return "§cThe sleeper stack is full";
        sawT = 16; sawBed = i;
        PackSounds.play(world, pos, "machine.saw", 0.7f, 0.8f);
        return "§bSawing bed " + (i + 1) + " into " + PER_BED + " sleepers";
    }

    void finishSaw(int i) {
        Bed b = beds[i];
        sawBed = -1;
        blade = Math.max(0, blade - 0.04);
        double pe = pEff(b.lockF, b.wires), mc = mCap(pe, b.f28);
        double defRisk = b.maxT > 70 ? (b.maxT - 70) / 15 : 0;
        String rec = String.format(Locale.ROOT, "B70 monoblock · %d x %.1f kN · Peff %.0f kN · fci %.0f MPa\nw/c %.2f f28 %.0f MPa · Tmax %.0f °C · ramp %.0f °C/h · Mr %.1f kN·m", b.wires, b.lockF, pe, b.fci, b.wc, b.f28, b.maxT, b.maxRamp, mc);
        int good = 0;
        Map<String, Integer> why = new LinkedHashMap<>();
        for (int k = 0; k < PER_BED; k++) {
            String w = b.slip && world.rand.nextDouble() < 0.7 ? "strand slip at transfer"
                    : b.honey && world.rand.nextDouble() < 0.6 ? "honeycombing"
                    : b.seg && world.rand.nextDouble() < 0.4 ? "segregation"
                    : b.endCrack && (k == 0 || k == PER_BED - 1 || world.rand.nextDouble() < 0.2) ? "end cracks"
                    : b.micro && world.rand.nextDouble() < 0.3 ? "steam-cure micro-cracking"
                    : world.rand.nextDouble() < defRisk ? "DEF risk (over 70 °C)"
                    : blade < 0.1 && world.rand.nextDouble() < 0.5 ? "chipped saw cut"
                    : pe < P_MIN ? "under-prestressed" : mc < M_REQ ? "rail-seat moment" : "";
            if (w.isEmpty()) good++; else why.merge(w, 1, Integer::sum);
        }
        if (good > 0) give(ItemTrack9.make(ItemTrack9.Prod.CONCRETE_SLEEPER, good, "B70", rec));
        if (good < PER_BED) give(new ItemStack(Blocks.GRAVEL, PER_BED - good));
        made += good; rejected += PER_BED - good;
        String res = String.format(Locale.ROOT, "%sBED %d: %d / %d good §7- fci %.0f · Peff %.0f kN · Mr %.1f%s", good == PER_BED ? "§a" : good > 0 ? "§e" : "§c", i + 1, good, PER_BED, b.fci, pe, mc, why.isEmpty() ? "" : " · " + why);
        results.add(0, res); while (results.size() > 14) results.remove(results.size() - 1);
        event(res.replaceAll("§.", ""));
        b.clear();
    }

    void autoStep() {
        for (int i = 0; i < 2; i++) {
            Bed b = beds[i];
            if (b.st == 0) oil(i, null);
            else if (b.st == 1) strand(i, null);
            else if ((b.st == 2 || b.st == 3) && b.force < forceSet() && ctl.get("jack" + i) == 0 && pumpOn()) tension(i, null);
            else if (b.st == 3 && b.force >= forceSet()) lock(i, null);
            else if (b.st == 4) pour(i, null);
            else if (b.st == 6 && sawT == 0) saw(i, null);
        }
    }

    void alarms(boolean on) {
        for (int i = 0; i < 2; i++) {
            Bed b = beds[i];
            alarm("hot" + i, on && b.st == 5 && b.concT > 70, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "SLEEPER BED %d CONCRETE %.0f °C at %s - over 70 °C risks delayed ettringite", i + 1, b.concT, tag()));
            alarm("ramp" + i, on && b.st == 5 && b.maxRamp > 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "SLEEPER BED %d STEAM RAMP %.0f °C/h at %s (limit 20)", i + 1, b.maxRamp, tag()));
            alarm("ready" + i, on && b.st == 5 && b.strength() >= transSet(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "SLEEPER BED %d at transfer strength (%.0f MPa) at %s - DETENSION", i + 1, b.strength(), tag()));
        }
        alarm("blade", on && blade < 0.1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "SLEEPER SAW BLADE WORN at " + tag() + " - BLADE CHANGE");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Sleeper plant " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        Bed s = bed();
        put("pumpl", pumping); put("tenl", on && s.st == 3); put("lockl", on && s.st == 4); put("pourl", on && (beds[0].pourT > 0 || beds[1].pourT > 0)); put("vibl", on && (beds[0].pourT > 0 || beds[1].pourT > 0));
        put("steaml", steamOn()); put("autol", on && auto()); put("sawl", on && sawT > 0); put("bladel", on && blade < 0.1); put("fulll", on && outFree() == 0); put("esdl", powered() && dcsEsd);
        put("snapl", on && (beds[0].snapped > 0 || beds[1].snapped > 0)); put("defl", on && (beds[0].concT > 70 || beds[1].concT > 70)); put("rampl", on && (beds[0].maxRamp > 20 || beds[1].maxRamp > 20));
        for (int i = 0; i < 2; i++) {
            Bed b = beds[i];
            put("curel" + (i + 1), on && b.st == 5 && b.hood); put("strl" + (i + 1), on && b.st == 5 && b.strength() >= transSet());
            for (int k = 1; k <= 6; k++) {
                boolean busy = k == 3 && ctl.get("jack" + i) == 1 || k == 4 && b.pourT > 0 || k == 5 && b.hood && steamOn();
                put("t" + (i + 1) + k, on && b.st == k ? (busy ? 3 : 2) : 0);
            }
            put("g_t" + (i + 1), b.st == 5 ? (int) Math.round(Math.min(100, b.concT)) : 0);
            put("g_f" + (i + 1), b.st >= 5 ? (int) Math.round(Math.min(100, b.strength() * 2)) : 0);
            text("d_b" + (i + 1), String.format(Locale.ROOT, "BED%d %s", i + 1, b.st == 3 ? String.format(Locale.ROOT, "%.1fKN", b.force) : b.st == 5 ? String.format(Locale.ROOT, "%.0fMPA %.0fC", b.strength(), b.concT) : STAGE[b.st]));
            text("d_cure" + (i + 1), b.st == 5 ? String.format(Locale.ROOT, "%.1fH EQ%.0fH %s", b.ageH, b.eqH, b.hood ? "HOOD" : "OPEN") : "-");
        }
        double jf = s.st == 3 ? s.force : s.st >= 4 ? s.lockF : 0;
        put("g_jack", (int) Math.round(jf / FPK * 100)); put("g_elong", (int) Math.round(Math.min(100, elongation(jf) / 9)));
        put("g_blade", (int) Math.round(blade * 100)); put("g_cem", (int) Math.min(100, count(1, TileSleeperPlant::cement) * 100 / (9 * 64.0) * 3));
        text("d_jack", String.format(Locale.ROOT, "B%d %.1fKN %.0fMM", sel() + 1, jf, elongation(jf)));
        text("d_conc", String.format(Locale.ROOT, "WC %.2f F28 %.0f", wcSet(), f28(wcSet())));
        text("d_made", String.format(Locale.ROOT, "GOOD %d REJ %d", made, rejected));
        text("d_msg", results.isEmpty() ? "SET " + forceSet() + "KN " + maxSet() + "C" : results.get(0).replaceAll("§.", "").split(" -")[0]);
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { ctl.set("jack0", 0); ctl.set("jack1", 0); event("E-STOP (" + who(p) + ") - jack, paver, steam and saw stopped"); } return estop() ? "§cE-STOP - jack, paver, steam and saw stopped" : "§aE-stop released"; }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zagg": return openStore(p, 0);
            case "zcem": return openStore(p, 1);
            case "zstr": return openStore(p, 2);
            case "zout": return openStore(p, 3);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cHeld by the DCS factory ESD";
        int i = sel();
        switch (id) {
            case "oil": return oil(i, p);
            case "strand": return strand(i, p);
            case "tension": return tension(i, p);
            case "tstop": ctl.set("jack" + i, 0); return "§7Jack pump valve closed on bed " + (i + 1) + String.format(Locale.ROOT, " (%.1f kN)", beds[i].force);
            case "lock": return lock(i, p);
            case "pour": return pour(i, p);
            case "hood": return hood(i, p);
            case "detension": return detension(i, p);
            case "saw": return saw(i, p);
            case "bladechg": if (sawT > 0) return "§cThe saw is cutting"; blade = 1; event("SAW BLADE CHANGED (" + who(p) + ")"); return "§aNew diamond blade fitted";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Concrete Sleeper Plant " + tag(), String.format(Locale.ROOT, "§fbed 1 %s · bed 2 %s · good %d rejected %d", STAGE[beds[0].st], STAGE[beds[1].st], made, rejected), page,
                "OVERVIEW", "PRESTRESS", "CURING", "QUALITY", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        Bed b = bed();
        switch (page) {
            case 1 -> {
                s.pen("JACK kN", 0xFFB020, 0, 70, forceSet(), tJack.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Strand: 7 mm, fpk 1770 MPa, A %.1f mm², Fpk §f%.1f kN §7· 0.8 Fpk §f%.1f kN §7· bed %d m · pay-off §f%d §7loads", A_MM2, FPK, 0.8 * FPK, (int) L_BED, strandLoads));
                s.line(String.format(Locale.ROOT, "§7Target §f%d kN §7→ stroke §f%.0f mm§7, after %d mm draw-in §f%.1f kN§7, effective in the sleeper §f%.0f kN §7(min %d)", forceSet(), elongation(forceSet()), (int) DRAW_IN_MM, afterLock(forceSet()), pEff(afterLock(forceSet()), WIRES), (int) P_MIN));
                for (int i = 0; i < 2; i++) { Bed x = beds[i]; s.line(String.format(Locale.ROOT, "  §fBED %d §7%s · %d strands%s · jack %.1f kN · locked %.1f kN", i + 1, STAGE[x.st], x.wires, x.snapped > 0 ? " §c(" + x.snapped + " snapped)§7" : "", x.force, x.lockF)); }
                s.bar("JACK", b.st == 3 ? b.force : b.lockF, FPK, (b.st == 3 ? b.force : b.lockF) > 0.8 * FPK ? R : G, String.format(Locale.ROOT, "%.1f kN (%.0f %% Fpk) %.0f mm", b.st == 3 ? b.force : b.lockF, (b.st == 3 ? b.force : b.lockF) / FPK * 100, elongation(b.st == 3 ? b.force : b.lockF)));
                s.button("s_bed", "BED " + (sel() + 1), Pg.PURPLE).button("oil", "OIL", Pg.GREY).button("strand", "STRANDS", Pg.BLUE).button("k_pump", "PUMP", pumpOn() ? Pg.GREEN : Pg.GREY).button("s_force", forceSet() + " KN", Pg.PURPLE)
                        .button("tension", "TENSION", Pg.AMBER).button("tstop", "HOLD", Pg.GREY).button("lock", "LOCK", Pg.GREEN);
            }
            case 2 -> {
                s.pen("BED 1 °C", 0xFF8030, 0, 90, maxSet(), tT1.get()).pen("BED 2 °C", 0xFFFF60, 0, 90, Double.NaN, tT2.get()).pen("BED 1 MPa", 0x60C0FF, 0, 60, transSet(), tF1.get()).pen("BED 2 MPa", 0x60FF60, 0, 60, Double.NaN, tF2.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Steam schedule: preset §f%d h §7· ramp §f%d °C/h §7(limit 20) · max §f%d °C §7(over 70 = DEF) · transfer §f%d MPa §7· 1 real s = %.2f plant h", presetH(), rampSet(), maxSet(), transSet(), Track9Config.cureSpeedup / 3600));
                s.line(String.format(Locale.ROOT, "§7Mix: w/c §f%.2f §7→ f28 §f%.1f MPa §7· vibrate §f%d s §7(w/c < 0.35 wants 60 s; over 120 s segregates)", wcSet(), f28(wcSet()), vibSet()));
                for (int i = 0; i < 2; i++) { Bed x = beds[i]; if (x.st == 5) s.line(String.format(Locale.ROOT, "  §fBED %d §7age %.1f h · equivalent %.0f h · concrete %.0f °C (max %.0f) · hood %s §7· §f%.1f MPa", i + 1, x.ageH, x.eqH, x.concT, x.maxT, x.hood ? "§aON" : "§7off", x.strength())); }
                s.bar("BED 1", beds[0].strength(), 60, beds[0].strength() >= transSet() ? G : A, f1s(beds[0].strength()) + " MPa");
                s.bar("BED 2", beds[1].strength(), 60, beds[1].strength() >= transSet() ? G : A, f1s(beds[1].strength()) + " MPa");
                s.button("s_wc", "W/C " + wcSet(), Pg.PURPLE).button("s_vib", "VIB " + vibSet() + "S", Pg.PURPLE).button("pour", "POUR", Pg.AMBER).button("k_steam", "STEAM", steamOn() ? Pg.GREEN : Pg.GREY).button("hood", "HOOD", Pg.BLUE)
                        .button("s_pre", "PRESET " + presetH() + "H", Pg.PURPLE).button("s_ramp", "RAMP " + rampSet(), Pg.PURPLE).button("s_max", "MAX " + maxSet() + "C", Pg.PURPLE).button("s_trans", "TRANSFER " + transSet(), Pg.PURPLE)
                        .button("s_rel", ix("s_rel", 2) == 1 ? "FAST CUT" : "SLOW JACK", Pg.PURPLE).button("detension", "DETENSION", Pg.RED);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Good sleepers §a%d §7· rejected §c%d §7· strands snapped §f%d §7· saw blade §f%.0f %%", made, rejected, snaps, blade * 100));
                s.line(String.format(Locale.ROOT, "§7Acceptance: effective prestress ≥ %d kN · rail-seat moment ≥ %d kN·m · no slip, honeycombing, segregation, end or micro cracks", (int) P_MIN, (int) M_REQ));
                for (String r : results) s.line(r);
                s.button("saw", "SAW", Pg.AMBER).button("bladechg", "BLADE CHANGE", Pg.GREY).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> logLines(s);
            default -> {
                s.box(2, 4, 10, 10, count(0, x -> true) > 0 ? 0x8A7A5A : Gy, "AGG/" + count(0, TileSleeperPlant::sand) + "+" + count(0, TileSleeperPlant::gravel), "zagg");
                s.box(2, 18, 10, 10, count(1, x -> true) > 0 ? 0x9A9A9A : Gy, "CEMENT/" + count(1, TileSleeperPlant::cement), "zcem");
                s.box(15, 10, 10, 12, beds[0].pourT > 0 || beds[1].pourT > 0 ? 0xD0A020 : Gy, "BATCHER", "pour");
                s.box(2, 34, 10, 10, strandLoads > 0 ? 0x6A6AA0 : Gy, "STRAND/" + strandLoads, "strand");
                for (int i = 0; i < 2; i++) {
                    Bed x = beds[i];
                    int col = x.st == 5 ? (x.hood && steamOn() ? 0xC05020 : 0x8A7A5A) : x.st == 3 ? 0xD0A020 : x.st == 4 ? 0x3A8A50 : x.st == 6 ? 0x2A70D0 : x.st > 0 ? 0x5A6070 : 0x303438;
                    s.box(30, 6 + i * 20, 52, 12, col, "BED " + (i + 1) + "/" + STAGE[x.st] + (x.st == 5 ? " " + f0(x.strength()) + " MPA" : x.st == 3 ? " " + f1s(x.force) + " KN" : ""), "");
                    s.box(84, 6 + i * 20, 6, 12, ctl.get("jack" + i) == 1 ? 0xD0A020 : Gy, "JACK", "");
                }
                s.box(91, 22, 8, 10, sawT > 0 ? 0xB04020 : Gy, "SAW", "saw");
                s.box(91, 36, 8, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT", "zout");
                s.pipe(12, 9, 15, 14, 0x8A7A5A, beds[0].pourT > 0 || beds[1].pourT > 0); s.pipe(12, 23, 15, 18, 0x9A9A9A, beds[0].pourT > 0 || beds[1].pourT > 0);
                s.pipe(25, 16, 30, 12, 0x8A7A5A, beds[0].pourT > 0); s.pipe(25, 16, 30, 32, 0x8A7A5A, beds[1].pourT > 0);
                s.pipe(12, 39, 30, 32, 0x808080, false); s.pipe(82, 32, 91, 27, 0x808080, sawT > 0); s.pipe(95, 32, 95, 36, 0x808080, false);
                s.bar("BED 1", beds[0].strength(), 60, beds[0].strength() >= transSet() ? G : A, STAGE[beds[0].st] + " " + f1s(beds[0].strength()) + " MPa");
                s.bar("BED 2", beds[1].strength(), 60, beds[1].strength() >= transSet() ? G : A, STAGE[beds[1].st] + " " + f1s(beds[1].strength()) + " MPa");
                s.bar("BLADE", blade, 1, blade < 0.1 ? R : G, f0(blade * 100) + " %");
                s.button("s_bed", "BED " + (sel() + 1), Pg.PURPLE).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("k_steam", "STEAM", steamOn() ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Sleeper plant " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "bed 1 %s %.0f MPa · bed 2 %s %.0f MPa · good %d rejected %d", STAGE[beds[0].st], beds[0].strength(), STAGE[beds[1].st], beds[1].strength(), made, rejected);
    }
    @Override public int wiredLamp() { return !live() ? 3 : blade < 0.1 || beds[0].concT > 70 || beds[1].concT > 70 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("bed1", STAGE[beds[0].st]); m.put("bed2", STAGE[beds[1].st]); m.put("good", made); m.put("rejected", rejected); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setTag("bed0", beds[0].save()); t.setTag("bed1", beds[1].save());
        t.setInteger("strandLoads", strandLoads); t.setInteger("sawT", sawT); t.setInteger("sawBed", sawBed); t.setInteger("made", made); t.setInteger("rej", rejected); t.setInteger("snaps", snaps);
        t.setDouble("blade", blade);
        t.setString("results", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        beds[0].load(t.getCompoundTag("bed0")); beds[1].load(t.getCompoundTag("bed1"));
        strandLoads = t.getInteger("strandLoads"); sawT = t.getInteger("sawT"); sawBed = t.hasKey("sawBed") ? t.getInteger("sawBed") : -1; made = t.getInteger("made"); rejected = t.getInteger("rej"); snaps = t.getInteger("snaps");
        blade = t.hasKey("blade") ? t.getDouble("blade") : 1;
        results.clear(); for (String r : t.getString("results").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (Math.abs(f28(0.40) - 44.3) > 0.5) bad.add(String.format(Locale.ROOT, "Abrams f28(0.40) = %.1f, want 44.3", f28(0.40)));
        if (f28(0.32) < 50) bad.add("w/c 0.32 should reach C50");
        if (Math.abs(elongation(50) - 666) > 5) bad.add(String.format(Locale.ROOT, "50 kN on 100 m stretches %.0f mm, want ~666", elongation(50)));
        if (afterLock(50) >= 50 || afterLock(50) < 49) bad.add("draw-in loss");
        // 60 °C steam for 10 h after a 3 h preset gets a w/c 0.36 mix past 35 MPa transfer; 20 °C for 10 h does not
        double eq = 3 + 2 * ageFactor(40) + 10 * ageFactor(60);
        if (strengthAt(f28(0.36), eq / 24) < 35) bad.add(String.format(Locale.ROOT, "steam cure only %.1f MPa", strengthAt(f28(0.36), eq / 24)));
        if (strengthAt(f28(0.36), 13 / 24.0) >= 35) bad.add("13 h at 20 °C should not reach transfer strength");
        if (ageFactor(60) < 4 || ageFactor(60) > 7) bad.add(String.format(Locale.ROOT, "age factor at 60 °C %.1f", ageFactor(60)));
        // prestress: 50 kN x 8 passes, 45 kN x 8 is under-stressed
        if (pEff(afterLock(50), WIRES) < P_MIN) bad.add(String.format(Locale.ROOT, "8 x 50 kN gives Peff %.0f kN", pEff(afterLock(50), WIRES)));
        if (pEff(afterLock(45), WIRES) >= P_MIN) bad.add("8 x 45 kN should be under-prestressed");
        if (pEff(afterLock(50), WIRES - 1) >= P_MIN) bad.add("a snapped strand at 50 kN should be under-prestressed");
        if (mCap(pEff(afterLock(50), WIRES), f28(0.36)) < M_REQ) bad.add("a normal sleeper fails the rail-seat moment");
        if (0.8 * FPK > 55 || 0.8 * FPK < 54) bad.add("0.8 Fpk");
        Bed b = new Bed(); b.st = 5; b.force = 51; b.hood = true; b.eqH = 77;
        Bed c = new Bed(); c.load(b.save());
        if (c.st != 5 || c.force != 51 || !c.hood || c.eqH != 77) bad.add("bed save / load");
        return bad;
    }
}
