package com.dogpound.railmap.track9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.qm8.Cert;
import com.dogpound.railmap.qm8.QmData;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.steel8.Heat;
import com.dogpound.railmap.steel8.ItemSteel;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Rail Rolling Mill (batch 9 #1): turns continuous-cast steel billets (steel8) into flat-bottom rail with a qm8 mill
 * certificate.
 * <ul>
 *   <li>REHEAT: a coal / coke fired walking-beam furnace (6 billets) heats toward its setpoint; a billet is SOAKED after
 *   10 plant-minutes within 25 °C of it. Hot and long = scale (yield loss, surface pits).</li>
 *   <li>DESCALER (200 bar water) then the reversing BREAKDOWN stand: 5 / 7 / 9 box passes. Roll force from the hot flow
 *   stress σ(T) ≈ 120·exp(2600(1/T − 1/1373 K)) MPa and the draft: F = 1.15·σ·b·√(R·Δh). Past 5 MN the stand trips and the
 *   bar COBBLES.</li>
 *   <li>UNIVERSAL tandem UR-E-UF: three finishing passes to the PROFILE (49E1 / 54E1 / 60E1); the finishing temperature
 *   (FRT) wants 880-1050 °C. A 150 mm billet gives a 2.9-3.6 : 1 reduction - under 3 : 1 risks centre porosity. Roll
 *   wear and the UF gap offset set the head height (±0.5 mm).</li>
 *   <li>HOT SAW, HEAD HARDENING (air quench of the head from > 720 °C: +140..330 MPa - R350HT), COOLING BED (6 rails,
 *   cool to 60 °C), ROLLER STRAIGHTENER (camber in, camber out and residual web stress: ≤ 0.5 mm/m, ≤ 250 MPa),
 *   ULTRASONIC (internal) + EDDY-CURRENT (surface) inspection with selectable gain (misses vs false calls).</li>
 *   <li>CUT TO LENGTH: 25 m sections (the factory's irRail, Immersive Railroading + the track layers take them) or the
 *   depot's 18 m 60 kg/m Rail Length; every bar is a qm8 lot judged against the SPEC (AUTO = best rail grade).</li>
 * </ul>
 * 12 V + 4.16 kV 3φ (stand motors 3-4 MW while rolling).
 */
public class TileRailMill extends Shape8Tile {
    static final String[] PROF = {"49E1", "54E1", "60E1"};
    static final double[] KGM = {49.4, 54.8, 60.2}, AREA = {6297, 6977, 7686};
    static final int[] FCE = {1150, 1200, 1250, 1280}, BDP = {5, 7, 9};
    static final double[] UF = {-0.3, 0, 0.3};
    static final int[] HHQ = {140, 210, 270, 330};
    static final double[] STRK = {0.55, 0.75, 0.88, 0.95};
    static final double[] MISS = {0.4, 0.1, 0.03}, FALSE = {0, 0.02, 0.08};
    static final String[] GAIN = {"LOW", "NORM", "HIGH"};
    static final String[] SPEC = {"AUTO", "R200", "R260", "R350HT"};
    static final String[] CUT = {"25M IR", "18M LEN"};
    static final double BILLET_MM2 = 150 * 150, BD_CAP = 5.0, UNI_CAP = 4.4, CROP = 1.5;
    static final String[] ST = {"FURNACE", "BREAKDOWN", "UNIVERSAL", "HOT SAW", "HEAD HARDEN", "COOLING BED", "STRAIGHTENER", "INSPECTION"};

    /** one bar through the mill */
    static final class Bar {
        int st, passes;
        double T = 25, t, soak, ox, units = 1, c = 0.7, mn = 1.0, si = 0.3, p = 0.015, s = 0.015, frt, hh, camber, resid, dim, red, maxF;
        String grade = "", heat = "", bdef = "", surf = "", inner = "", prof = "";
        boolean desc;

        NBTTagCompound save() {
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("st", st); t.setInteger("passes", passes);
            double[] v = {T, this.t, soak, ox, units, c, mn, si, p, s, frt, hh, camber, resid, dim, red, maxF};
            for (int i = 0; i < v.length; i++) t.setDouble("v" + i, v[i]);
            t.setString("grade", grade); t.setString("heat", heat); t.setString("bdef", bdef); t.setString("surf", surf); t.setString("inner", inner); t.setString("prof", prof);
            t.setBoolean("desc", desc);
            return t;
        }

        static Bar load(NBTTagCompound t) {
            Bar b = new Bar();
            b.st = t.getInteger("st"); b.passes = t.getInteger("passes");
            double[] v = new double[17];
            for (int i = 0; i < v.length; i++) v[i] = t.getDouble("v" + i);
            b.T = v[0]; b.t = v[1]; b.soak = v[2]; b.ox = v[3]; b.units = v[4]; b.c = v[5]; b.mn = v[6]; b.si = v[7]; b.p = v[8]; b.s = v[9];
            b.frt = v[10]; b.hh = v[11]; b.camber = v[12]; b.resid = v[13]; b.dim = v[14]; b.red = v[15]; b.maxF = v[16];
            b.grade = t.getString("grade"); b.heat = t.getString("heat"); b.bdef = t.getString("bdef"); b.surf = t.getString("surf"); b.inner = t.getString("inner"); b.prof = t.getString("prof");
            b.desc = t.getBoolean("desc");
            return b;
        }

        String name() { return (grade.isEmpty() ? "UNGRADED" : grade) + (heat.isEmpty() ? "" : " " + heat); }
    }

    // ---- saved -----------------------------------------------------------------------------------------------------------
    final List<Bar> bars = new ArrayList<>();
    double wear, fuelS;
    int rollChgT, made, scrapped, sections, lengths, cobbles;
    boolean cobbled;
    final List<String> results = new ArrayList<>();
    // ---- live ------------------------------------------------------------------------------------------------------------
    double lastBdF, lastUniF, kwNow;
    final Trend tFce = new Trend(240), tBar = new Trend(240), tForce = new Trend(240), tBed = new Trend(240);

    public TileRailMill() {
        super(new Supply(Elec.Level.MV4160), new String[]{"Billet rack (steel billets)", "Furnace fuel bunker (coal, coke)", "Finished rail"}, new int[]{18, 9, 27}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_fce", "2"}, {"s_desc", "1"}, {"s_bd", "1"}, {"s_uf", "1"}, {"s_hhq", "1"}, {"s_str", "2"}, {"s_ut", "1"}, {"s_ec", "1"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? billet(s) : k == 1 && fuel(s); }

    static boolean billet(ItemStack s) { return ItemSteel.is(s, ItemSteel.M.BILLET) && !Cert.rejected(s); }
    static boolean fuel(ItemStack s) { return coke(s) || s.getItem() == Items.COAL || ore(s, "fuelCoal", "charcoal"); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int prof() { return ix("s_prof", 3); }
    int fceSet() { return FCE[ix("s_fce", 4)]; }
    int bdPasses() { return BDP[ix("s_bd", 3)]; }
    int hhq() { return ix("s_hhq", 4); }
    int strk() { return ix("s_str", 4); }
    boolean running() { return ctl.get("k_run") == 1 && live() && !estop() && !dcsEsd && rollChgT == 0 && !cobbled; }
    boolean firing() { return ctl.get("k_fce") == 1 && live() && !estop() && !dcsEsd; }
    boolean auto() { return ctl.get("k_auto") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }

    List<Bar> at(int st) { List<Bar> l = new ArrayList<>(); for (Bar b : bars) if (b.st == st) l.add(b); return l; }
    Bar one(int st) { for (Bar b : bars) if (b.st == st) return b; return null; }

    // ---- metallurgy + mechanics (static: the self-test runs them) -------------------------------------------------------
    /** hot flow stress (MPa) of plain-carbon steel at T °C */
    static double sigma(double T) { return 120 * Math.exp(2600 * (1 / (T + 273) - 1 / 1373.0)); }
    /** breakdown stand force (MN) for one of n box passes at T °C: 300 mm total draft, 1.1 m rolls, 160 mm wide */
    static double bdForce(double T, int n) { return 1.15 * sigma(T) * 0.16 * Math.sqrt(0.55 * 0.30 / n); }
    /** universal finishing pass force (MN): web + flanges ~0.30 m in contact, 12 mm draft, 0.9 m rolls */
    static double uniForce(double T) { return 1.15 * sigma(T) * 0.30 * Math.sqrt(0.45 * 0.012); }
    /** radiation + convection loss of a bar in air, °C per plant-second */
    static double airLoss(double T) { return (T - 25) * 0.0012 * Math.pow(Math.max(0, T) / 1000, 3); }
    static double reduction(int prof) { return BILLET_MM2 / AREA[prof]; }
    /** tensile strength (MPa) from chemistry, head hardening and the finishing temperature */
    static double uts(double c, double mn, double hh, double frt) { return 390 + 760 * c + (mn - 1.0) * 90 + hh - (frt > 1050 ? 20 : 0); }
    /** whole sections of len m from a bar of units of steel at kg/m with ox % scale loss, after two crop ends */
    static int pieces(double units, double kgm, double ox, double len) { double m = units * Heat.UNIT_T * 1000 / kgm * (1 - ox / 100) - 2 * CROP; return (int) Math.max(0, Math.floor(m / len)); }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 25_000;
        if (firing()) w += 90_000;
        Bar bd = one(1), un = one(2);
        if (bd != null && bd.t > 0) w += 3_200_000;
        if (un != null && un.t > 0) w += 4_000_000;
        if (one(3) != null) w += 150_000;
        Bar h = one(4); if (h != null && h.t > 0) w += 250_000.0 * (hhq() + 1) / 4;
        if (one(6) != null) w += 300_000;
        if (one(7) != null) w += 30_000;
        if (!at(5).isEmpty()) w += 40_000;
        kwNow = w / 1000;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double dt = Track9Config.millSpeedup;
        // ---- furnace ----
        boolean burn = firing() && !at(0).isEmpty();
        if (burn) {
            fuelS -= dt;
            if (fuelS <= 0) { if (!take(1, TileRailMill::fuel, 1).isEmpty()) fuelS += 600; else fuelS = 0; }
        }
        boolean lit = burn && fuelS > 0;
        double fceT = 0;
        for (Bar b : at(0)) {
            double tg = lit ? fceSet() + 50 : 25;
            b.T += (tg - b.T) * (1 - Math.exp(-dt / (lit ? 1500.0 : 20000.0)));
            if (b.T >= fceSet() - 25) b.soak += dt; else b.soak = Math.max(0, b.soak - dt);
            b.ox += dt * 1.5e-5 * Math.exp((b.T - 1150) / 70);
            fceT = Math.max(fceT, b.T);
        }
        // ---- the rolling line (one bar per stage) ----
        if (rollChgT > 0 && (rollChgT -= dt) <= 0) { rollChgT = 0; wear = 0; event("ROLL CHANGE complete - new BD + universal roll sets"); }
        for (Bar b : bars) if (b.st >= 1 && b.st <= 4) b.T -= airLoss(b.T) * dt;
        Bar bd = one(1);
        if (bd != null && bd.t > 0 && running()) { bd.t -= dt; if (bd.t <= 0) bdPassDone(bd); }
        Bar un = one(2);
        if (un != null && un.t > 0 && running()) { un.t -= dt; if (un.t <= 0) uniDone(un); }
        Bar sw = one(3);
        if (sw != null && sw.t > 0 && running()) { sw.t -= dt; if (sw.t <= 0) note("HOT SAW cut crops: " + sw.name()); }
        Bar hh = one(4);
        if (hh != null && hh.t > 0) { hh.t -= dt; if (hh.t <= 0) hhDone(hh); }
        for (Bar b : at(5)) b.T += (25 - b.T) * (1 - Math.exp(-dt * 0.004));
        Bar st = one(6);
        if (st != null && st.t > 0 && running()) { st.t -= dt; if (st.t <= 0) strDone(st); }
        Bar in = one(7);
        if (in != null && in.t > 0 && on) { in.t -= dt; if (in.t <= 0) inspect(in); }
        if (auto() && on) autoStep();
        if (ctl.get("k_eject") == 1 && on) eject();
        // ---- trends, alarms, panel ----
        tFce.add((float) (at(0).isEmpty() ? Float.NaN : fceT));
        Bar hot = bd != null ? bd : un;
        tBar.add((float) (hot != null ? hot.T : Float.NaN));
        tForce.add((float) Math.max(lastBdF, lastUniF)); lastBdF *= 0.5; lastUniF *= 0.5;
        tBed.add((float) at(5).size());
        alarms(on, lit);
        panel(on, lit, fceT);
        if (lit && world.getTotalWorldTime() % 80 < 20) PackSounds.play(world, pos, "machine.furnace", 0.35f, 0.7f);
    }

    // ---- stage work ----------------------------------------------------------------------------------------------------------
    void bdPassDone(Bar b) {
        double f = bdForce(b.T, bdPasses()) * (1 + world.rand.nextGaussian() * 0.02);
        lastBdF = f; b.maxF = Math.max(b.maxF, f);
        b.T -= 12; b.passes++;
        wear += 0.002;
        PackSounds.play(world, pos, "machine.mill_bang", 0.7f, 0.8f);
        if (f > BD_CAP) { cobble(b, String.format(Locale.ROOT, "BREAKDOWN STAND OVERLOAD %.2f MN (limit %.1f) on pass %d at %.0f °C", f, BD_CAP, b.passes, b.T)); return; }
        note(String.format(Locale.ROOT, "BD pass %d/%d: %.2f MN at %.0f °C", b.passes, bdPasses(), f, b.T));
        if (b.passes < bdPasses() && auto()) b.t = 4;
    }

    void uniDone(Bar b) {
        double f = uniForce(b.T - 30) * (1 + world.rand.nextGaussian() * 0.02);
        lastUniF = f; b.maxF = Math.max(b.maxF, f);
        b.T -= 45; b.frt = b.T;
        wear += 0.02;
        b.prof = PROF[prof()];
        b.red = reduction(prof());
        b.dim = UF[ix("s_uf", 3)] + wear * 0.7 + world.rand.nextGaussian() * 0.08;
        PackSounds.play(world, pos, "machine.mill_bang", 0.9f, 1.1f);
        if (f > UNI_CAP) { cobble(b, String.format(Locale.ROOT, "UNIVERSAL STAND OVERLOAD %.2f MN (limit %.1f) - FRT %.0f °C, the bar is too cold", f, UNI_CAP, b.frt)); return; }
        event(String.format(Locale.ROOT, "ROLLED %s %s: FRT %.0f °C, %.2f MN, reduction %.2f:1, head %+.2f mm", b.prof, b.name(), b.frt, f, b.red, b.dim));
    }

    void hhDone(Bar b) {
        double eff = Math.max(0, Math.min(1, (b.T - 650) / 120));
        b.hh = HHQ[hhq()] * eff;
        b.camber += 0.8 * (hhq() + 1) * eff;
        if (hhq() == 3 && b.c > 0.76 && world.rand.nextDouble() < 0.5) b.inner = "martensite in the head (quench too hard for the carbon)";
        b.T = Math.min(b.T, 480);
        note(String.format(Locale.ROOT, "HEAD HARDENED %s: +%.0f MPa (entry efficiency %.0f %%)", b.name(), b.hh, eff * 100));
        PackSounds.play(world, pos, "machine.fan", 0.6f, 1.2f);
        b.st = 5;
    }

    void strDone(Bar b) {
        double in = b.camber;
        b.camber = in * (1 - STRK[strk()]) + Math.abs(world.rand.nextGaussian()) * 0.05;
        b.resid = 90 + strk() * 40 + in * 12;
        note(String.format(Locale.ROOT, "STRAIGHTENED %s: camber %.2f -> %.2f mm/m, residual web stress %.0f MPa", b.name(), in, b.camber, b.resid));
        PackSounds.play(world, pos, "machine.press", 0.5f, 1.3f);
    }

    void cobble(Bar b, String why) {
        cobbles++;
        if (!Track9Config.cobbles) { note("would have cobbled (off in config): " + why); return; }
        bars.remove(b);
        cobbled = true; scrapped++;
        give(scrapOut(Math.max(1, (int) Math.round(b.units * 3))));
        AlarmManager.get(world).raise(world, akey("cobble") + ":" + world.getTotalWorldTime(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "COBBLE at rail mill " + tag() + ": " + why + ". Mill tripped - COBBLE CLEAR", pos, false);
        event("COBBLE: " + why);
        PackSounds.play(world, pos, "machine.explosion", 0.6f, 1.4f);
        if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.LAVA, pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5, 12, 0.6, 0.1, 0.3, 0.0);
    }

    /** UT + eddy current + dimensions + straightness, then the qm8 certificate and cut to length */
    void inspect(Bar b) {
        Random r = world.rand;
        // the true faults of this bar
        List<String> innerT = new ArrayList<>(), surfT = new ArrayList<>();
        if (!b.inner.isEmpty()) innerT.add(b.inner);
        if (b.red < 3 && r.nextDouble() < 0.3) innerT.add("centre porosity (reduction " + String.format(Locale.ROOT, "%.2f", b.red) + ":1)");
        if (!b.bdef.isEmpty() && r.nextDouble() < 0.5) innerT.add("inclusions from the cast (" + b.bdef + ")");
        if (!b.desc && r.nextDouble() < 0.7) surfT.add("rolled-in scale pits (descaler off)");
        if (b.ox > 1.5 && r.nextDouble() < 0.4) surfT.add("heavy furnace scale");
        if (wear > 0.8 && r.nextDouble() < (wear - 0.8) * 3) surfT.add("roll marks (worn rolls)");
        if (b.frt < 880 && r.nextDouble() < 0.5) surfT.add("laps (rolled too cold)");
        // what the instruments call
        int ug = ix("s_ut", 3), eg = ix("s_ec", 3);
        String ut = "", ec = "";
        for (String d : innerT) if (r.nextDouble() >= MISS[ug]) { ut = d; break; }
        if (ut.isEmpty() && r.nextDouble() < FALSE[ug]) ut = "UT indication (false call - gain too high)";
        for (String d : surfT) if (r.nextDouble() >= MISS[eg]) { ec = d; break; }
        if (ec.isEmpty() && r.nextDouble() < FALSE[eg]) ec = "EC indication (false call - gain too high)";
        String why = !ut.isEmpty() ? "UT: " + ut : !ec.isEmpty() ? "EC: " + ec
                : Math.abs(b.dim) > 0.5 ? String.format(Locale.ROOT, "head height %+.2f mm (±0.5)", b.dim)
                : b.camber > 0.5 ? String.format(Locale.ROOT, "straightness %.2f mm/m (0.5)", b.camber)
                : b.resid > 250 ? String.format(Locale.ROOT, "residual web stress %.0f MPa (250)", b.resid) : "";
        // the material (chemistry + heat treatment)
        Cert.Meas m = new Cert.Meas();
        m.c = b.c; m.mn = b.mn; m.si = b.si; m.p = b.p; m.s = b.s; m.cr = 0.03; m.ni = 0.02; m.cu = 0.04;
        m.uts = uts(b.c, b.mn, b.hh, b.frt) + r.nextGaussian() * 15;
        m.ys = m.uts * 0.62;
        m.el = Math.max(1, 13.5 - (m.uts - 900) / 160 - (b.frt > 1050 ? 1.5 : 0) + r.nextGaussian() * 0.5);
        m.ue = m.el * 0.55; m.hb = m.uts / 3.3;
        String spec = SPEC[ix("s_spec", 4)];
        Cert.Grade g = why.isEmpty() ? Cert.judge(Cert.Fam.RAIL, m, spec) : null;
        if (why.isEmpty() && g == null) why = Cert.why(Cert.Fam.RAIL, m, spec);
        int lot = QmData.get(world).nextLot();
        String date = Recorder.clock(world, world.getTotalWorldTime());
        NBTTagCompound cert = Cert.make(lot, Cert.Fam.RAIL, m, g, why, date, "Rail mill " + tag());
        QmData.get(world).result(Cert.Fam.RAIL.name(), g != null, date + " " + Cert.lotName(lot) + " " + b.prof + " " + (g == null ? "REJECTED " + why : g.name));
        boolean len = ix("s_cut", 2) == 1;
        if (len && prof() != 2) len = false;
        int n = pieces(b.units, KGM[indexOf(b.prof)], b.ox, len ? 18 : 25);
        String rec = String.format(Locale.ROOT, "%s %s heat %s · %s · FRT %.0f °C · HH +%.0f MPa\nhead %+.2f mm · camber %.2f mm/m · resid %.0f MPa · %s", b.prof, len ? "18 m" : "25 m", b.heat.isEmpty() ? "-" : b.heat, Cert.lotName(lot), b.frt, b.hh, b.dim, b.camber, b.resid, "Rail mill " + tag());
        bars.remove(b);
        if (g == null) {
            scrapped++;
            give(scrapOut(Math.max(1, n * 2)));
            addResult(String.format(Locale.ROOT, "§c%s %s REJECTED §7- %s", Cert.lotName(lot), b.prof, why));
        } else {
            made++;
            for (int i = 0; i < n; i++) {
                ItemStack s = len ? ItemSpare.stack(ItemSpare.Spare.RAIL, 1) : ItemMaterial.make(ItemMaterial.M.RAIL, 1);
                Cert.stamp(s, cert);
                ItemTrack9.stamp(s, g.name, rec);
                if (!give(s)) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, s);
            }
            if (len) lengths += n; else sections += n;
            give(scrapOut(2));
            addResult(String.format(Locale.ROOT, "§a%s %s %s §7- %d x %s · %.0f HBW · FRT %.0f", Cert.lotName(lot), b.prof, g.name, n, len ? "18 m length" : "25 m section", m.hb, b.frt));
        }
        event(results.get(0).replaceAll("§.", ""));
        PackSounds.play(world, pos, "machine.saw", 0.6f, 1.0f);
    }

    static int indexOf(String prof) { for (int i = 0; i < PROF.length; i++) if (PROF[i].equals(prof)) return i; return 2; }
    void addResult(String s) { results.add(0, s); while (results.size() > 14) results.remove(results.size() - 1); }

    // ---- moving bars along (a push or AUTO) ------------------------------------------------------------------------------------
    String chargeBillet(EntityPlayer p) {
        if (at(0).size() >= 6) return "§eThe furnace is full (6 billets)";
        ItemStack s = take(0, TileRailMill::billet, 1);
        if (s.isEmpty()) return "§cNo steel billet in the billet rack (the continuous caster makes them)";
        Bar b = new Bar();
        b.units = ItemSteel.units(s);
        b.grade = ItemSteel.str(s, "grade"); b.heat = ItemSteel.str(s, "heat"); b.bdef = ItemSteel.str(s, "defects");
        Heat.Grade hg = Heat.grade(b.grade);
        Random r = new Random(b.heat.hashCode() * 31L + b.grade.hashCode());
        if (hg != null) {
            b.c = hg.cAim() + r.nextGaussian() * (hg.cMax - hg.cMin) / 6; b.mn = hg.mnAim() + r.nextGaussian() * (hg.mnMax - hg.mnMin) / 6; b.si = hg.siAim();
            b.p = hg.pMax * (0.4 + r.nextDouble() * 0.5); b.s = hg.sMax * (0.4 + r.nextDouble() * 0.5);
        } else { b.c = 0.45 + r.nextGaussian() * 0.03; b.mn = 0.8; b.si = 0.25; b.p = 0.02; b.s = 0.02; }
        bars.add(b);
        PackSounds.play(world, pos, "machine.clunk", 0.6f, 0.8f);
        return "§aBillet " + b.name() + " charged into the furnace (" + at(0).size() + "/6)";
    }

    String discharge(EntityPlayer p) {
        if (!running()) return why();
        if (one(1) != null) return "§eThe breakdown stand is busy";
        Bar best = null;
        for (Bar b : at(0)) if (best == null || b.soak > best.soak) best = b;
        if (best == null) return "§cThe furnace is empty - CHARGE a billet";
        if (best.T < 1000) return String.format(Locale.ROOT, "§cThe hottest billet is only %.0f °C - it would wreck the stand", best.T);
        best.st = 1; best.passes = 0; best.desc = ix("s_desc", 2) == 1;
        if (best.desc) best.T -= 15;
        best.t = 4;
        event(String.format(Locale.ROOT, "DISCHARGED %s at %.0f °C (%s, soaked %.0f min)%s", best.name(), best.T, best.soak >= 600 ? "soaked" : "NOT SOAKED", best.soak / 60, best.desc ? ", descaled" : ", DESCALER OFF"));
        if (best.soak < 600) best.inner = best.inner.isEmpty() && world.rand.nextDouble() < 0.3 ? "cold core (not soaked) - internal tearing" : best.inner;
        PackSounds.play(world, pos, "machine.pump", 0.6f, 1.4f);
        return "§aBillet out to the descaler and breakdown stand";
    }

    String pass(EntityPlayer p) {
        if (!running()) return why();
        Bar b = one(1);
        if (b == null) return "§cNo bar at the breakdown stand";
        if (b.t > 0) return "§eRolling";
        if (b.passes >= bdPasses()) return "§7Breakdown passes done - UNIVERSAL";
        b.t = 4;
        return "§bPass " + (b.passes + 1) + "/" + bdPasses();
    }

    String universal(EntityPlayer p) {
        if (!running()) return why();
        Bar b = one(1);
        if (b == null || b.t > 0 || b.passes < bdPasses()) return "§cNo finished breakdown bar waiting";
        if (one(2) != null) return "§eThe universal tandem is busy";
        b.st = 2; b.t = 6; b.T -= 10;
        return "§bUR-E-UF finishing " + PROF[prof()];
    }

    String saw(EntityPlayer p) {
        Bar b = one(2);
        if (b == null || b.t > 0) return "§cNo rolled rail at the hot saw";
        if (one(3) != null) return "§eThe hot saw is busy";
        b.st = 3; b.t = 4;
        PackSounds.play(world, pos, "machine.saw", 0.7f, 1.2f);
        return "§bHot saw: cropping the ends";
    }

    String headHarden(EntityPlayer p) {
        Bar b = one(3);
        if (b == null || b.t > 0) return "§cNo sawn rail waiting";
        if (one(4) != null) return "§eThe head hardening line is busy";
        if (at(5).size() >= 6) return "§cThe cooling bed is full - STRAIGHTEN";
        if (ctl.get("k_hh") == 1 && live()) { b.st = 4; b.t = 30; return "§bAir-quenching the head (level " + (hhq() + 1) + ")"; }
        b.st = 5;
        return "§7Head hardening bypassed - onto the cooling bed";
    }

    String straighten(EntityPlayer p) {
        if (!running()) return why();
        if (one(6) != null) return "§eThe straightener is busy";
        Bar cool = null;
        for (Bar b : at(5)) if (b.T <= 80) { cool = b; break; }
        if (cool == null) return at(5).isEmpty() ? "§cThe cooling bed is empty" : String.format(Locale.ROOT, "§cNo rail cool enough (≤ 80 °C) - the coolest is %.0f °C", at(5).stream().mapToDouble(b -> b.T).min().orElse(0));
        cool.camber += 1.0 + Math.abs(world.rand.nextGaussian()) * 0.3;
        cool.st = 6; cool.t = 10;
        return "§bInto the roller straightener (level " + (strk() + 1) + ")";
    }

    String inspectPush(EntityPlayer p) {
        Bar b = one(6);
        if (b == null || b.t > 0) return "§cNo straightened rail waiting";
        if (one(7) != null) return "§eInspection busy";
        if (outFree() < 2) return "§cThe finished rail bay is full";
        b.st = 7; b.t = 10;
        return "§bUltrasonic + eddy-current inspection";
    }

    String why() {
        if (!live()) return "§cNo power";
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cHeld by the DCS factory ESD";
        if (cobbled) return "§cCOBBLE on the mill - COBBLE CLEAR";
        if (rollChgT > 0) return "§eRoll change in progress";
        return "§cMill drives off (RUN key)";
    }

    void autoStep() {
        if (at(0).size() < 6 && count(0, TileRailMill::billet) > 0) chargeBillet(null);
        Bar b;
        if (running() && one(1) == null) for (Bar f : at(0)) if (f.soak >= 600) { discharge(null); break; }
        if ((b = one(1)) != null && b.t <= 0 && running() && b.passes < bdPasses()) b.t = 4;
        if ((b = one(1)) != null && b.t <= 0 && b.passes >= bdPasses() && one(2) == null && running()) universal(null);
        if ((b = one(2)) != null && b.t <= 0 && one(3) == null) saw(null);
        if ((b = one(3)) != null && b.t <= 0 && one(4) == null && at(5).size() < 6) headHarden(null);
        if (one(6) == null && running()) for (Bar c : at(5)) if (c.T <= 80) { straighten(null); break; }
        if ((b = one(6)) != null && b.t <= 0 && one(7) == null && outFree() >= 2) inspectPush(null);
    }

    void alarms(boolean on, boolean lit) {
        alarm("fuel", on && firing() && !at(0).isEmpty() && !lit, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "RAIL MILL FURNACE OUT OF FUEL at " + tag() + " - coal / coke into the bunker");
        alarm("wear", on && wear > 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "RAIL MILL ROLLS WORN (%.0f %%) at %s - ROLL CHANGE", wear * 100, tag()));
        alarm("cob", powered() && cobbled, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "RAIL MILL COBBLED at " + tag() + " - clear the stands (COBBLE CLEAR)");
        alarm("bed", on && at(5).size() >= 6, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "RAIL MILL COOLING BED FULL at " + tag() + " - straighten and inspect");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Rail mill " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on, boolean lit, double fceT) {
        Bar bd = one(1), un = one(2);
        put("runl", running()); put("fcel", on && lit); put("autol", on && auto());
        boolean soaked = false; for (Bar b : at(0)) soaked |= b.soak >= 600; put("soakl", on && soaked);
        put("descl", on && ix("s_desc", 2) == 1); put("bdl", on && bd != null && bd.t > 0); put("unil", on && un != null && un.t > 0);
        put("sawl", on && one(3) != null); put("hhl", on && one(4) != null && one(4).t > 0); put("bedl", on && at(5).size() >= 6);
        put("strl", on && one(6) != null && one(6).t > 0); put("utl", on && one(7) != null); put("ecl", on && one(7) != null);
        put("cobl", powered() && cobbled); put("ovll", on && Math.max(lastBdF / BD_CAP, lastUniF / UNI_CAP) > 0.9); put("weal", on && wear > 0.8);
        put("fulll", on && outFree() == 0); put("esdl", powered() && dcsEsd); put("rejl", on && !results.isEmpty() && results.get(0).startsWith("§c")); put("hhon", on && ctl.get("k_hh") == 1);
        List<Bar> f = at(0), bed = at(5);
        for (int i = 0; i < 6; i++) put("f" + i, on && i < f.size() ? (f.get(i).soak >= 600 ? 2 : 3) : 0);
        for (int i = 0; i < 6; i++) put("b" + i, on && i < bed.size() ? (bed.get(i).T <= 80 ? 2 : 1) : 0);
        put("g_fce", (int) Math.round(Math.max(0, Math.min(100, fceT / 13))));
        put("g_bdf", (int) Math.round(Math.min(100, lastBdF / BD_CAP * 100))); put("g_unf", (int) Math.round(Math.min(100, lastUniF / UNI_CAP * 100)));
        Bar hotb = bd != null ? bd : un;
        put("g_bar", hotb == null ? 0 : (int) Math.round(Math.max(0, Math.min(100, (hotb.T - 700) / 6))));
        put("g_hh", ctl.get("k_hh") == 1 ? (hhq() + 1) * 25 : 0); put("g_bed", bed.size() * 100 / 6); put("g_wear", (int) Math.round(Math.min(100, wear * 100)));
        put("g_fuel", (int) Math.min(100, count(1, TileRailMill::fuel) * 100 / (9 * 64.0) * 4));
        text("d_fce", f.isEmpty() ? "FCE EMPTY SET " + fceSet() : String.format(Locale.ROOT, "FCE %d %.0fC/%d", f.size(), fceT, fceSet()));
        text("d_bd", bd == null ? "BD IDLE " + bdPasses() + "P" : String.format(Locale.ROOT, "BD P%d/%d %.0fC", bd.passes, bdPasses(), bd.T));
        text("d_uni", un == null ? "UNI " + PROF[prof()] : String.format(Locale.ROOT, "UNI %s %.0fC", PROF[prof()], un.T));
        Bar h = one(4);
        text("d_hh", ctl.get("k_hh") == 1 ? (h == null ? "HH READY L" + (hhq() + 1) : String.format(Locale.ROOT, "HH L%d %.0fC", hhq() + 1, h.T)) : "HH BYPASS");
        double coolest = bed.stream().mapToDouble(b -> b.T).min().orElse(0);
        text("d_bed", bed.isEmpty() ? "BED EMPTY" : String.format(Locale.ROOT, "BED %d/6 MIN %.0fC", bed.size(), coolest));
        Bar s = one(6);
        text("d_str", s == null ? "STR L" + (strk() + 1) : String.format(Locale.ROOT, "STR CAMBER %.2f", s.camber));
        text("d_insp", "UT " + GAIN[ix("s_ut", 3)] + " EC " + GAIN[ix("s_ec", 3)]);
        text("d_made", String.format(Locale.ROOT, "GOOD %d REJ %d", made, scrapped));
        text("d_msg", cobbled ? "COBBLE - CLEAR" : rollChgT > 0 ? "ROLL CHANGE" : results.isEmpty() ? "SPEC " + SPEC[ix("s_spec", 4)] : results.get(0).replaceAll("§.", "").split(" -")[0]);
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) event("E-STOP (" + who(p) + ") - stand drives and burners off"); return estop() ? "§cE-STOP - mill drives and furnace burners off" : "§aE-stop released"; }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zin": return openStore(p, 0);
            case "zfuel": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "charge": return chargeBillet(p);
            case "disch": return discharge(p);
            case "pass": return pass(p);
            case "univ": return universal(p);
            case "saw": return saw(p);
            case "hh": return headHarden(p);
            case "str": return straighten(p);
            case "insp": return inspectPush(p);
            case "rollchg": {
                if (one(1) != null || one(2) != null) return "§cBars in the stands - roll them out first";
                if (rollChgT > 0) return "§eRoll change in progress";
                rollChgT = 120; event("ROLL CHANGE started (" + who(p) + ")"); return "§bChanging the roll sets (2 plant-min)";
            }
            case "cobble": {
                if (!cobbled) return "§7No cobble";
                cobbled = false; AlarmManager.get(world).clear(akey("cob")); event("COBBLE CLEARED (" + who(p) + ")"); return "§aStands cleared - mill ready";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Rail Rolling Mill " + tag(), (running() ? "§aRUN " : "§7stopped ") + String.format(Locale.ROOT, "§f%s · spec %s · good %d rejected %d · %.0f kW", PROF[prof()], SPEC[ix("s_spec", 4)], made, scrapped, kwNow), page,
                "OVERVIEW", "REHEAT + ROLLING", "FINISHING", "QUALITY", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        switch (page) {
            case 1 -> {
                s.pen("FURNACE °C", 0xFF8030, 800, 1350, fceSet(), tFce.get()).pen("BAR °C", 0xFFFF60, 800, 1350, 950, tBar.get()).pen("STAND MN", 0xFF4040, 0, 6, BD_CAP, tForce.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Furnace §f%s §7set §f%d °C §7· fuel §f%d §7· burner %s", at(0).size() + "/6", fceSet(), count(1, TileRailMill::fuel), firing() ? "§aON" : "§7off"));
                for (Bar b : at(0)) s.line(String.format(Locale.ROOT, "  §f%-16s §7%.0f °C · soak %.0f/10 min · scale %.2f %%%s", b.name(), b.T, b.soak / 60, b.ox, b.soak >= 600 ? " §aSOAKED" : ""));
                s.line(String.format(Locale.ROOT, "§7Breakdown: %d passes · σ(1100 °C) %.0f MPa · force at 1100 °C %.2f MN, at 950 °C %.2f MN (limit %.1f)", bdPasses(), sigma(1100), bdForce(1100, bdPasses()), bdForce(950, bdPasses()), BD_CAP));
                s.line(String.format(Locale.ROOT, "§7Universal %s: reduction %.2f:1%s · UF gap %+.1f mm · roll wear %.0f %%", PROF[prof()], reduction(prof()), reduction(prof()) < 3 ? " §6(< 3:1 centre porosity risk)" : "", UF[ix("s_uf", 3)], wear * 100));
                s.bar("BD FORCE", lastBdF, 6, lastBdF > BD_CAP * 0.9 ? R : G, f2(lastBdF) + " MN");
                s.bar("UNI FORCE", lastUniF, 6, lastUniF > UNI_CAP * 0.9 ? R : G, f2(lastUniF) + " MN");
                s.bar("ROLL WEAR", wear, 1, wear > 0.8 ? A : G, f0(wear * 100) + " %");
                s.button("k_fce", "BURNERS", firing() ? Pg.GREEN : Pg.GREY).button("s_fce", "SET " + fceSet(), Pg.PURPLE).button("charge", "CHARGE", Pg.AMBER).button("disch", "DISCHARGE", Pg.AMBER)
                        .button("s_desc", "DESCALE " + (ix("s_desc", 2) == 1 ? "ON" : "OFF"), Pg.PURPLE).button("s_bd", bdPasses() + " PASSES", Pg.PURPLE).button("pass", "BD PASS", Pg.BLUE)
                        .button("s_prof", PROF[prof()], Pg.PURPLE).button("s_uf", "UF " + UF[ix("s_uf", 3)], Pg.PURPLE).button("univ", "UNIVERSAL", Pg.BLUE).button("rollchg", "ROLL CHANGE", Pg.GREY).button("cobble", "COBBLE CLEAR", cobbled ? Pg.RED : Pg.GREY);
            }
            case 2 -> {
                s.pen("BED RAILS", 0x60C0FF, 0, 6, Double.NaN, tBed.get()).span("last 4 min");
                Bar h = one(4);
                s.line(String.format(Locale.ROOT, "§7Head hardening %s §7level §f%d §7(+%d MPa at full entry temperature, entry must be > 720 °C)%s", ctl.get("k_hh") == 1 ? "§aON" : "§7BYPASS", hhq() + 1, HHQ[hhq()], h == null ? "" : String.format(Locale.ROOT, " · in: §f%.0f °C", h.T)));
                s.line("§7Cooling bed (to 60-80 °C before straightening):");
                for (Bar b : at(5)) s.line(String.format(Locale.ROOT, "  §f%s %-16s §7%.0f °C · FRT %.0f · HH +%.0f%s", b.prof, b.name(), b.T, b.frt, b.hh, b.T <= 80 ? " §aCOOL" : ""));
                if (at(5).isEmpty()) s.line("  §8(empty)");
                s.line(String.format(Locale.ROOT, "§7Straightener level §f%d§7: removes %.0f %% of camber, residual web stress ≈ 90 + %d + 12 × camber MPa (limit 250)", strk() + 1, STRK[strk()] * 100, strk() * 40));
                s.bar("BED", at(5).size(), 6, at(5).size() >= 6 ? A : G, at(5).size() + " / 6");
                s.button("saw", "HOT SAW", Pg.AMBER).button("k_hh", "HEAD HARDEN", ctl.get("k_hh") == 1 ? Pg.GREEN : Pg.GREY).button("s_hhq", "HH LEVEL " + (hhq() + 1), Pg.PURPLE).button("hh", "TO HH / BED", Pg.BLUE)
                        .button("s_str", "STR LEVEL " + (strk() + 1), Pg.PURPLE).button("str", "STRAIGHTEN", Pg.BLUE).button("s_ut", "UT " + GAIN[ix("s_ut", 3)], Pg.PURPLE).button("s_ec", "EC " + GAIN[ix("s_ec", 3)], Pg.PURPLE).button("insp", "INSPECT", Pg.AMBER);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Certified bars §a%d §7· rejected §c%d §7· cobbles §f%d §7· 25 m sections §f%d §7· 18 m lengths §f%d", made, scrapped, cobbles, sections, lengths));
                s.line(String.format(Locale.ROOT, "§7Spec §f%s §7· cut §f%s §7(18 m lengths are 60E1 only) · rail mill yield %.0f %%", SPEC[ix("s_spec", 4)], CUT[ix("s_cut", 2)], QmData.get(world).yield(Cert.Fam.RAIL.name()) * 100));
                for (String r : results) s.line(r);
                s.button("s_spec", "SPEC " + SPEC[ix("s_spec", 4)], Pg.PURPLE).button("s_cut", CUT[ix("s_cut", 2)], Pg.PURPLE).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> logLines(s);
            default -> {
                double fx = 2;
                s.box(fx, 4, 14, 14, firing() ? 0xC05020 : Gy, "FURNACE/" + at(0).size() + " BILLETS", "charge");
                s.box(19, 6, 6, 10, ix("s_desc", 2) == 1 ? 0x2A70D0 : Gy, "DESC", "s_desc");
                Bar bd = one(1), un = one(2);
                s.box(28, 4, 10, 14, bd != null ? (bd.t > 0 ? 0xD0A020 : 0x8A6A30) : Gy, "BD/" + (bd == null ? "-" : bd.passes + "P"), "pass");
                s.box(41, 4, 14, 14, un != null ? 0xD0A020 : Gy, "UR-E-UF/" + PROF[prof()], "univ");
                s.box(58, 4, 8, 14, one(3) != null ? 0xB04020 : Gy, "SAW", "saw");
                s.box(69, 4, 10, 14, one(4) != null ? 0x40A0E0 : ctl.get("k_hh") == 1 ? 0x2A5070 : Gy, "HH/L" + (hhq() + 1), "hh");
                s.box(50, 26, 30, 10, at(5).size() >= 6 ? 0xC03020 : 0x6A6AA0, "COOLING BED/" + at(5).size() + " of 6", "");
                s.box(34, 26, 12, 10, one(6) != null ? 0xD0A020 : Gy, "STRAIGHT", "str");
                s.box(18, 26, 12, 10, one(7) != null ? 0x30A050 : Gy, "UT + EC", "insp");
                s.box(2, 26, 12, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "RAIL OUT", "zout");
                s.pipe(16, 11, 19, 11, 0xFF8030, bd != null); s.pipe(25, 11, 28, 11, 0xFF8030, bd != null); s.pipe(38, 11, 41, 11, 0xFF8030, un != null);
                s.pipe(55, 11, 58, 11, 0xFF8030, one(3) != null); s.pipe(66, 11, 69, 11, 0xFF8030, one(4) != null); s.pipe(74, 18, 74, 26, 0xFFB020, false);
                s.pipe(50, 31, 46, 31, 0x808080, one(6) != null); s.pipe(34, 31, 30, 31, 0x808080, one(7) != null); s.pipe(18, 31, 14, 31, 0x808080, false);
                s.bar("FURNACE", at(0).size(), 6, G, at(0).size() + " billets · " + count(0, TileRailMill::billet) + " in the rack");
                s.bar("FUEL", count(1, TileRailMill::fuel), 9 * 64, count(1, TileRailMill::fuel) == 0 ? R : G, count(1, TileRailMill::fuel) + " coal / coke");
                s.bar("ROLL WEAR", wear, 1, wear > 0.8 ? A : G, f0(wear * 100) + " %");
                s.button("k_run", "MILL RUN", running() ? Pg.GREEN : Pg.GREY).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("disch", "DISCHARGE", Pg.AMBER).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Rail mill " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · furnace %d · bed %d · %s · good %d rejected %d%s", running() ? "RUN" : "stopped", at(0).size(), at(5).size(), PROF[prof()], made, scrapped, cobbled ? " · COBBLED" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : cobbled || wear > 0.8 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("profile", PROF[prof()]); m.put("good", made); m.put("rejected", scrapped); m.put("rollWear", wear); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        NBTTagList l = new NBTTagList();
        for (Bar b : bars) l.appendTag(b.save());
        t.setTag("bars", l);
        t.setDouble("wear", wear); t.setDouble("fuelS", fuelS);
        t.setInteger("rollChgT", rollChgT); t.setInteger("made", made); t.setInteger("scrapped", scrapped); t.setInteger("sections", sections); t.setInteger("lengths", lengths); t.setInteger("cobbles", cobbles);
        t.setBoolean("cobbled", cobbled);
        t.setString("results", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        bars.clear();
        NBTTagList l = t.getTagList("bars", 10);
        for (int i = 0; i < l.tagCount(); i++) bars.add(Bar.load(l.getCompoundTagAt(i)));
        wear = t.getDouble("wear"); fuelS = t.getDouble("fuelS");
        rollChgT = t.getInteger("rollChgT"); made = t.getInteger("made"); scrapped = t.getInteger("scrapped"); sections = t.getInteger("sections"); lengths = t.getInteger("lengths"); cobbles = t.getInteger("cobbles");
        cobbled = t.getBoolean("cobbled");
        results.clear(); for (String r : t.getString("results").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    @Override public void dropAll() {
        super.dropAll();
        for (Bar b : bars) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, scrapOut(Math.max(1, (int) Math.round(b.units * 3))));
        bars.clear();
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (sigma(900) <= sigma(1100)) bad.add("flow stress does not rise as the bar cools");
        if (Math.abs(sigma(1100) - 120) > 1) bad.add(String.format(Locale.ROOT, "σ(1100 °C) = %.0f MPa, want 120", sigma(1100)));
        // 7 passes at a normal 1150 °C bar roll inside the breakdown limit; 5 passes at 950 °C overload it
        if (bdForce(1150, 7) >= BD_CAP) bad.add(String.format(Locale.ROOT, "7 passes at 1150 °C need %.2f MN (limit %.1f)", bdForce(1150, 7), BD_CAP));
        if (bdForce(950, 5) <= BD_CAP) bad.add("5 passes at 950 °C should overload the breakdown stand");
        if (bdForce(1000, 9) >= bdForce(1000, 5)) bad.add("more passes do not lower the force");
        if (uniForce(950) >= UNI_CAP) bad.add(String.format(Locale.ROOT, "universal at 950 °C %.2f MN over the limit", uniForce(950)));
        if (uniForce(780) <= UNI_CAP) bad.add("a 780 °C bar should overload the universal stand");
        if (reduction(2) >= 3 || reduction(0) < 3) bad.add("reduction ratios (60E1 < 3:1 < 49E1 from a 150 mm billet)");
        // grades: an R260 billet rolls to R260, with head hardening L2-L3 to R350HT; a factory 0.45 C billet to R200
        Cert.Meas m = meas(0.71, 1.0, 0, 980);
        Cert.Grade g = Cert.judge(Cert.Fam.RAIL, m, "AUTO");
        if (g == null || !g.name.equals("R260")) bad.add("R260 billet, no HH -> " + (g == null ? "none" : g.name) + String.format(Locale.ROOT, " (UTS %.0f HB %.0f)", m.uts, m.hb));
        m = meas(0.76, 1.0, HHQ[1], 980); g = Cert.judge(Cert.Fam.RAIL, m, "AUTO");
        if (g == null || !g.name.equals("R350HT")) bad.add("R260 billet + HH L2 -> " + (g == null ? "none" : g.name) + String.format(Locale.ROOT, " (UTS %.0f HB %.0f)", m.uts, m.hb));
        m = meas(0.45, 0.8, 0, 980); g = Cert.judge(Cert.Fam.RAIL, m, "AUTO");
        if (g == null || !g.name.equals("R200")) bad.add("0.45 C billet -> " + (g == null ? "none" : g.name) + String.format(Locale.ROOT, " (UTS %.0f HB %.0f A %.1f)", m.uts, m.hb, m.el));
        // straightening: no HH + level 3 passes both limits, HH level 4 + straightener level 4 fails residual stress
        double cam = 2.5, after = cam * (1 - STRK[2]), res = 90 + 2 * 40 + cam * 12;
        if (after > 0.5 || res > 250) bad.add(String.format(Locale.ROOT, "normal rail fails straightening: %.2f mm/m %.0f MPa", after, res));
        cam = 2.5 + 0.8 * 4; res = 90 + 3 * 40 + cam * 12;
        if (res <= 250) bad.add("HH L4 + straightener L4 should over-stress the web");
        // cut plan: one 4.1 t billet = 2 x 25 m of 60E1, 3 x 25 m of 49E1, 3 x 18 m lengths of 60E1
        if (pieces(1, KGM[2], 0.5, 25) != 2 || pieces(1, KGM[0], 0.5, 25) != 3 || pieces(1, KGM[2], 0.5, 18) != 3) bad.add(String.format(Locale.ROOT, "cut plan %d / %d / %d", pieces(1, KGM[2], 0.5, 25), pieces(1, KGM[0], 0.5, 25), pieces(1, KGM[2], 0.5, 18)));
        Bar b = new Bar(); b.T = 1234; b.passes = 3; b.grade = "R260"; b.desc = true; b.inner = "x";
        Bar back = Bar.load(b.save());
        if (back.T != 1234 || back.passes != 3 || !back.grade.equals("R260") || !back.desc || !back.inner.equals("x")) bad.add("bar save / load");
        return bad;
    }

    static Cert.Meas meas(double c, double mn, double hh, double frt) {
        Cert.Meas m = new Cert.Meas();
        m.c = c; m.mn = mn; m.si = 0.3; m.p = 0.012; m.s = 0.012;
        m.uts = uts(c, mn, hh, frt); m.ys = m.uts * 0.62; m.el = 13.5 - (m.uts - 900) / 160; m.ue = m.el * 0.55; m.hb = m.uts / 3.3;
        return m;
    }
}
