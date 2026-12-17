package com.dogpound.railmap.steel8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.fluid.ModFluids;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Continuous Caster (batch 8 A #3): a curved-mould caster - ladle turret with two arms, tundish with stopper rod, copper
 * mould on its hydraulic oscillator, three secondary spray zones, withdrawal / straightener, a travelling oxy-fuel torch
 * and the run-out table. One slab strand (1600 x 220 mm) or four billet strands (150 x 150 mm). 12 V + 480 V / 4.16 kV.
 * <p>
 * Casting, the real way: crane a RELEASED ladle onto the turret's standby arm, TURRET ROTATE it over the tundish; INSERT
 * DUMMY BAR, TUNDISH PREHEAT, open the ladle SLIDE GATE (SHROUD on); when the tundish holds 40 % open the stopper (MLC
 * AUTO holds the mould level) and CAST START. The shell leaving the mould grows as K·√t: too fast a speed, too hot a
 * superheat or too little mould water and it is too thin - BREAKOUT. Oscillation off or too slow for the speed (no
 * negative strip) sticks the shell - STICKER. Sprays too soft leave a liquid core past the end of the machine (bulging,
 * centre segregation); too hard crack the surface at the straightener (700-900 °C trough). The torch cuts every CUT
 * LENGTH (needs oxygen) - slabs 4 / 6 / 8 units, billets 6 m each, graded A / B / C with their defects. Sequence cast:
 * crane the next ladle onto the standby arm and rotate before the tundish runs dry.
 */
public class TileCaster extends S8Tile {
    static final double[] V_SLAB = {0.6, 0.8, 1.0, 1.2, 1.4, 1.6};       // m/min
    static final double[] CUT = {6, 9, 12};
    static final String[] SPRAY = {"SOFT", "MED", "HARD"};
    static final double[] SPRAY_K = {0.85, 1.0, 1.15}, MW_K = {0.85, 1.0, 1.08};
    static final int[] CPM = {80, 120, 160};
    static final double UPM = 2 / 3.0;                                    // units of steel per metre of casting length
    static final double TUND_CAP = 7, MOULD_L = 0.8, STROKE = 0.006;

    final InventoryBasic supplies = inv("Caster supplies (mould powder)", 9, this), out = inv("Caster run-out table", 27, this);
    final FluidTank o2 = new FluidTank(4000);
    public double turret, turretTo;
    double tund, tundT = 25, tundPre = 25, level, stopper, len, castLen, powderM, oscOffS, stickS, lowLevelS;
    NBTTagCompound tc = new NBTTagCompound();
    boolean dummy, casting, breakout, preheating, firstFill = true;
    int dummyT, clearT, cuts, heats;
    double qIncl, qCrack, qSeg, qOsc;
    String lastQ = "";
    final Deque<String> products = new ArrayDeque<>();
    final Trend tLvl = new Trend(240), tV = new Trend(240), tTT = new Trend(240), tShell = new Trend(240);

    public TileCaster() { super(new Supply(Elec.Level.AC480, Elec.Level.MV4160), 2); }

    @Override public IInventory storage(int k) { return k == 0 ? supplies : k == 1 ? out : null; }
    @Override protected IInventory chargeInv() { return supplies; }
    @Override protected IInventory outInv() { return out; }
    @Override protected FluidTank[] tanks() { return new FluidTank[]{o2}; }
    @Override protected boolean tankTakes(int i, FluidStack f) { return TileBof.isOxygen(f); }

    /** arm i: 0° = over the tundish (casting), 180° = the standby side behind the caster */
    double armDeg(int i) { return turret + 180 * i; }
    boolean atCast(int i) { return Math.abs(Math.cos(Math.toRadians(armDeg(i))) - 1) < 1e-3; }
    boolean atStandby(int i) { return Math.abs(Math.cos(Math.toRadians(armDeg(i))) + 1) < 1e-3; }
    int castArm() { return atCast(0) ? 0 : atCast(1) ? 1 : -1; }
    boolean rotating() { return Math.abs(turret - turretTo) > 0.01; }
    @Override protected double[] spotPx(int i) { double a = Math.toRadians(armDeg(i)); return new double[]{8 + 18 * Math.sin(a), 20, 30 - 18 * Math.cos(a)}; }
    @Override public String spotName(int i) { return "TURRET ARM " + (i == 0 ? "A" : "B"); }
    @Override public String canTake(int i) { return rotating() ? "turret rotating" : atCast(i) && ctl.get("s_gate") == 1 ? "slide gate open" : !atStandby(i) && !atCast(i) ? "arm not in position" : null; }
    @Override public String canPut(int i, ItemStack l) { return !ladle[i].isEmpty() ? "arm occupied" : rotating() ? "turret rotating" : !atStandby(i) ? "load the standby arm (behind the caster)" : null; }

    boolean keyOn() { return ctl.get("k_ctl") == 1; }
    boolean billet() { return ctl.get("s_sect") == 1; }
    double speed() { return V_SLAB[Math.floorMod(ctl.get("s_speed"), V_SLAB.length)] * (billet() ? 1.6 : 1); }
    double cutLen() { return CUT[Math.floorMod(ctl.get("s_cut"), CUT.length)]; }
    boolean osc() { return ctl.get("s_osc") == 1; }
    int cpm() { return CPM[Math.floorMod(ctl.get("s_cpm"), CPM.length)]; }
    boolean mlcAuto() { return ctl.get("s_mlc") == 1; }
    boolean gate() { return ctl.get("s_gate") == 1; }
    boolean shroud() { return ctl.get("s_shroud") == 1; }
    double sprayK() { double s = 0; for (String z : new String[]{"s_z1", "s_z2", "s_z3"}) s += SPRAY_K[Math.floorMod(ctl.get(z), 3)]; return s / 3; }
    double mwK() { return MW_K[Math.floorMod(ctl.get("s_mw"), 3)]; }
    double liquidus() { return tc.hasKey("C") ? Heat.liquidus(tc) : 1520; }
    double superheat() { return tund > 0 ? tundT - liquidus() : 0; }

    /** shell thickness at the mould exit, mm (K·√t, K falling with superheat, rising with mould water) */
    public static double shell(double v, boolean billet, double superheat, double mwK) {
        double k = (billet ? 26 : 24) * mwK * (1 - Math.max(0, superheat - 25) / 150);
        return k * Math.sqrt(MOULD_L / Math.max(0.1, v));
    }
    /** metallurgical length (m): where the last liquid freezes */
    public static double lmet(double v, boolean billet, double sprayK) { double half = billet ? 75 : 110, k2 = (billet ? 30 : 27) * sprayK; return v * Math.pow(half / k2, 2); }
    public static double machineLen(boolean billet) { return billet ? 18 : 28; }
    /** the fastest speed the oscillation still gives negative strip at (m/min) */
    public static double vNegStrip(int cpm) { return Math.PI * cpm * STROKE * 2 / 2; }
    /** straightener surface temperature °C */
    static double tStraight(double v, double sprayK) { return 1050 - 520 * (sprayK - 0.85) + 60 * (v - 1.0); }

    @Override public String wiredName() { return "Continuous caster " + tag(); }
    @Override protected double watts() { return (60_000 + (casting ? 450_000 : 0) + (rotating() ? 55_000 : 0) + (preheating ? 0 : 0)) * S8Config.powerScale; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s %s · %.2f m/min · tundish %.1f t %.0f °C · mould %.0f %% · %d cuts%s", billet() ? "BILLET" : "SLAB", casting ? "CASTING" : breakout ? "BREAKOUT" : "idle", casting ? speed() : 0, tund * Heat.UNIT_T, tundT, level, cuts, gate() ? " · gate open" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : breakout ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("casting", casting); m.put("speed", casting ? speed() : 0); m.put("tundishT", tund * Heat.UNIT_T); m.put("mouldLevel", level); m.put("cuts", cuts); m.put("breakout", breakout); m.put("supply", mains.what); }

    @Override
    protected void fast() {
        if (world.isRemote) return;
        if (rotating() && live() && keyOn() && !estop()) {
            turret += Math.signum(turretTo - turret) * Math.min(1.0, Math.abs(turretTo - turret));
            if (!rotating()) { turret = turretTo % 360; turretTo = turret; event("TURRET in position - arm " + (castArm() == 0 ? "A" : "B") + " casting"); }
            if (age % 3 == 0) put("tur", (int) Math.round(turret * 10));
        }
    }

    @Override
    protected void second() {
        double dt = dt();
        boolean ok = live() && keyOn() && !estop();
        if (!ok && casting) stopCast(estop() ? "E-STOP" : "control / supply lost", true);
        if (estop() && gate()) ctl.set("s_gate", 0);
        for (int i = 0; i < 2; i++) if (!ladle[i].isEmpty()) Heat.cool(ladle[i], dt, true);
        if (dummyT > 0 && --dummyT == 0) { dummy = true; event("DUMMY BAR in the mould - ready to cast"); }
        if (clearT > 0 && --clearT == 0) { breakout = false; event("BREAKOUT CLEARED - strand cut out, reinsert the dummy bar"); }
        if (preheating) { tundPre = Math.min(1150, tundPre + 15 * dt / 8); if (tundPre >= 1100) { preheating = false; note("tundish preheated " + f0(tundPre) + " °C"); } }
        else if (tund <= 0) tundPre = Math.max(25, tundPre - 2 * dt / 8);
        // ladle -> tundish
        int ca = castArm();
        ItemStack l = ca < 0 ? ItemStack.EMPTY : ladle[ca];
        if (gate() && ok && !l.isEmpty() && Heat.full(l) && !Heat.frozen(l) && tund < TUND_CAP) {
            double q = Math.min(Math.min(Heat.units(l), TUND_CAP - tund), 0.2 * dt);
            NBTTagCompound h = Heat.of(l);
            double tin = h.getDouble("t") - (shroud() ? 8 : 14);
            if (firstFill) { tin -= Math.max(0, 1100 - tundPre) / 8; firstFill = false; if (tundPre < 900) note("COLD TUNDISH - the first steel chills " + f0((1100 - tundPre) / 8) + " °C"); }
            mix(h, q, tin);
            Heat.pour(l, -(int) Math.round(q * Heat.MB), null);
            if (!shroud()) { qIncl += 0.02 * dt / 8; tc.setDouble("N", tc.getDouble("N") + 0.5 * dt / 8); }
            if (!Heat.full(l)) { ctl.set("s_gate", 0); event("LADLE EMPTY on arm " + (ca == 0 ? "A" : "B") + " - gate closed (" + f1(tund * Heat.UNIT_T) + " t in the tundish)"); heats++; }
        }
        if (tund > 0) tundT -= (shroud() ? 0.6 : 1.0) / 60 * dt;
        // the strand
        if (casting) castTick(dt, ok);
        else { level = Math.max(0, level - 2); stopper = 0; }
        if (tund > 0 && tundT < liquidus()) {
            event("TUNDISH FROZE " + f0(tundT) + " °C - skull to scrap");
            for (int i = 0; i < Math.max(1, Math.round(tund)); i++) emit(ItemMaterial.make(ItemMaterial.M.SCRAP, 1));
            tund = 0; firstFill = true;
            if (casting) stopCast("tundish freeze-off", true);
            trip("freeze", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CASTER " + tag() + " tundish FROZE - cast lost");
        }
        alarms();
        tLvl.add((float) (casting ? level : Float.NaN)); tV.add((float) (casting ? speed() : 0)); tTT.add(tund > 0 ? (float) tundT : Float.NaN);
        tShell.add(casting ? (float) shell(speed(), billet(), superheat(), mwK()) : Float.NaN);
        lamps();
    }

    void mix(NBTTagCompound h, double q, double tin) {
        double a = tund / Math.max(1e-9, tund + q), b = 1 - a;
        for (String k : new String[]{"C", "Mn", "Si", "S", "P", "Al", "O", "N"}) tc.setDouble(k, tc.getDouble(k) * a + h.getDouble(k) * b);
        tundT = tund <= 0 ? tin : tundT * a + tin * b;
        tund += q;
        String g = h.getBoolean("released") ? h.getString("grade") : "UNVERIFIED";
        if (b > 0.5 || !tc.hasKey("grade")) tc.setString("grade", g);
        else if (!tc.getString("grade").equals(g)) tc.setString("grade", "MIXED");      // the intermix zone of a grade change
        tc.setString("heat", h.getString("heat"));
    }

    void castTick(double dt, boolean ok) {
        double v = speed(), qOut = UPM * v / 60 * dt;
        // mould level: MLC auto holds 75 %, manual: the stopper selector
        double qIn;
        if (mlcAuto()) { stopper = clamp(qOut / Math.max(1e-6, UPM * 1.8 / 60 * dt) + (75 - level) * 0.01, 0, 1); }
        else stopper = new double[]{0, 0.45, 1.0}[Math.floorMod(ctl.get("s_stop"), 3)];
        qIn = Math.min(tund, stopper * UPM * 1.8 / 60 * dt * (tundT < liquidus() + 8 ? 0.6 : 1));     // a cold tundish clogs the nozzle
        tund -= qIn;
        level = clamp(level + (qIn - qOut) / (UPM * 0.8) * 100 + (mlcAuto() ? world.rand.nextGaussian() * 1.5 : 0), 0, 120);
        if (level >= 105) { breakout("MOULD OVERFLOW", local(8, 14, 8), 1.5); return; }
        if (level < 35 && tund > 0) { lowLevelS += dt; qIncl += 0.05 * dt / 8; }
        // the shell and the oscillation
        double sh = shell(v, billet(), superheat(), mwK()), min = billet() ? 8 : 9;
        boolean lube = powderM > 0 || billet();
        if (!osc()) oscOffS += dt; else oscOffS = 0;
        boolean stick = oscOffS > 3 || (osc() && v > vNegStrip(cpm())) || !lube;
        stickS = stick ? stickS + dt : Math.max(0, stickS - dt);
        if (S8Config.breakouts) {
            if (sh < min && world.rand.nextDouble() < (min - sh) / min * 0.25 * dt / 8) { breakout(String.format(Locale.ROOT, "THIN SHELL %.1f mm at the mould exit", sh), local(8, 6, 8), 2); return; }
            if (stickS > 40 && world.rand.nextDouble() < 0.15) { breakout("STICKER - the shell tore in the mould", local(8, 6, 8), 2); return; }
            if (lmet(v, billet(), sprayK()) > machineLen(billet()) * 1.08 && world.rand.nextDouble() < 0.02 * dt / 8) { breakout("LIQUID CORE bulged at the end of the machine", local(8, 2, -8), 2); return; }
        }
        // quality as it casts
        if (lmet(v, billet(), sprayK()) > machineLen(billet()) || superheat() > 40) qSeg += 0.03 * dt / 8;
        double ts = tStraight(v, sprayK());
        if (ts > 700 && ts < 900 && tc.getDouble("Al") > 0.02) qCrack += 0.05 * dt / 8;
        if (cpm() < 100) qOsc += 0.01 * dt / 8;
        if (!lube) qIncl += 0.04 * dt / 8;
        // mould powder: a bag every 2 units cast (slabs)
        if (!billet()) { powderM -= v * dt / 60; if (powderM <= 0 && !takeOne(supplies, s -> ItemSteel.is(s, ItemSteel.M.POWDER)).isEmpty()) powderM += 2 / UPM; }
        double adv = v * dt / 60;
        len += adv; castLen += adv;
        if (tund <= 0.01 && level < 5) { cut(true); stopCast("TAIL OUT - tundish empty, cast finished", false); return; }
        if (ctl.get("s_torch") == 0 && len >= cutLen()) cut(false);
        if (len > cutLen() + 4) stopCast("RUN-OUT OVERRUN - the torch did not cut", true);
        if (age % 40 < 20) PackSounds.play(world, pos, "machine.bubbles", 0.4f, 0.8f);
    }

    void cut(boolean tail) {
        if (len < 0.5) return;
        if (S8Config.torchNeedsOxygen && o2.getFluidAmount() < 5) { if (age % 100 < 20) tell("§cCaster torch: no oxygen - pipe O2 into the caster"); return; }
        if (S8Config.torchNeedsOxygen) o2.drainInternal(5, true);
        double score = qIncl + qCrack + qSeg + qOsc;
        String q = score < 1 ? "A" : score < 3 ? "B" : "C";
        List<String> def = new ArrayList<>();
        if (qIncl >= 0.5) def.add("INCLUSIONS"); if (qCrack >= 0.5) def.add("TRANSVERSE CRACKS"); if (qSeg >= 0.5) def.add("CENTRE SEGREGATION"); if (qOsc >= 0.5) def.add("DEEP OSC MARKS");
        String grade = tc.getString("grade");
        double units = len * UPM;
        ItemStack prod;
        if (billet()) {
            int n = (int) Math.max(1, Math.round(units));
            prod = ItemSteel.product(ItemSteel.M.BILLET, n, grade, 1, q, tc.getString("heat"));
        } else prod = ItemSteel.product(ItemSteel.M.SLAB, 1, grade, Math.round(units * 10) / 10.0, q, tc.getString("heat"));
        prod.getTagCompound().setDouble("len", Math.round(len * 10) / 10.0);
        prod.getTagCompound().setString("defects", String.join(", ", def));
        prod.getTagCompound().setTag("chem", tc.copy());
        if (!emit(prod)) tell("§cCaster run-out table full - empty it");
        cuts++;
        lastQ = q;
        String line = String.format(Locale.ROOT, "%s %s %.1f m %.1f t %s %s%s", billet() ? "BILLETS x" + prod.getCount() : "SLAB", grade, len, units * Heat.UNIT_T, q, tc.getString("heat"), def.isEmpty() ? "" : " " + def);
        products.addFirst(line); while (products.size() > 10) products.removeLast();
        note("TORCH CUT " + line + (tail ? " (tail)" : ""));
        PackSounds.play(world, pos, "machine.welding", 0.8f, 0.7f);
        len = 0; qIncl = 0; qCrack = 0; qSeg = 0; qOsc = 0;
    }

    void breakout(String why, net.minecraft.util.math.Vec3d at, double units) {
        double u = Math.min(units + tund * 0.3, Math.max(1, tund));
        tund = Math.max(0, tund - u);
        casting = false; breakout = true; dummy = false; ctl.set("s_gate", 0); level = 0; len = 0;
        for (int i = 0; i < 4; i++) emit(ItemMaterial.make(ItemMaterial.M.SCRAP, 1));
        trip("bo", AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, "CASTER " + tag() + " BREAKOUT: " + why);
        spill(at, u, "caster breakout - " + why);
    }

    void stopCast(String why, boolean abnormal) {
        if (!casting) return;
        casting = false; dummy = false;
        if (abnormal) { ctl.set("s_gate", 0); trip("stop", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CASTER " + tag() + " cast stopped: " + why); }
        else event(why);
        if (tund <= 0.01) { tund = 0; firstFill = true; }
    }

    void alarms() {
        boolean c = casting;
        double sh = shell(speed(), billet(), superheat(), mwK());
        alarm("shell", c && sh < (billet() ? 9.5 : 10.5), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CASTER " + tag() + " thin shell " + f1(sh) + " mm - slow down / more mould water");
        alarm("stick", c && stickS > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CASTER " + tag() + " STICKER WARNING - " + (!osc() ? "oscillation OFF" : speed() > vNegStrip(cpm()) ? "no negative strip at " + cpm() + " cpm" : "no mould powder"));
        alarm("lcore", c && lmet(speed(), billet(), sprayK()) > machineLen(billet()), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CASTER " + tag() + " liquid core past the machine end (" + f1(lmet(speed(), billet(), sprayK())) + " m) - harder sprays / slower");
        alarm("tlow", c && tund < 1.2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CASTER " + tag() + " tundish low " + f1(tund * Heat.UNIT_T) + " t - next ladle (turret)");
        alarm("tcold", tund > 0 && superheat() < 12, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CASTER " + tag() + " tundish superheat " + f0(superheat()) + " °C - freeze-off risk");
        alarm("powder", c && !billet() && powderM <= 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CASTER " + tag() + " NO MOULD POWDER in the supplies");
        alarm("o2", S8Config.torchNeedsOxygen && c && o2.getFluidAmount() < 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CASTER " + tag() + " torch oxygen low");
        alarm("bo", breakout, AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "CASTER " + tag() + " BREAKOUT - CLEAR the strand");
    }

    void lamps() {
        boolean on = live();
        double sh = shell(speed(), billet(), superheat(), mwK());
        put("gate", on && gate()); put("shr", on && shroud()); put("tund", on && tund > 2.8); put("pre", on && tundPre >= 1000); put("dum", on && dummy); put("cast", on && casting);
        put("oscl", on && osc() && casting); put("mlc", on && mlcAuto()); put("stk", on && stickS > 0); put("bo", on && breakout); put("thin", on && casting && sh < 10.5); put("lcl", on && casting && lmet(speed(), billet(), sprayK()) > machineLen(billet()));
        put("trch", on && casting && len > cutLen() - 0.5); put("o2l", on && o2.getFluidAmount() >= 20); put("pwd", on && powderM <= 0 && !billet()); put("armA", on && castArm() == 0); put("armB", on && castArm() == 1); put("rot", on && rotating()); put("esd", estop());
        put("g_ml", (int) Math.round(level)); put("g_tun", (int) Math.round(tund * Heat.UNIT_T)); put("g_v", (int) Math.round((casting ? speed() : 0) * 100)); put("g_shell", (int) Math.round(casting ? sh : 0));
        put("g_mwt", (int) Math.round(casting ? 6.5 / mwK() * (speed() / 1.0) : 0)); put("g_sh", (int) Math.round(Math.max(0, superheat())));
        text("d_v", casting ? String.format(Locale.ROOT, "%.2f", speed()) : "0.00"); text("d_len", f1(len)); text("d_cut", f0(cutLen())); text("d_tun", f1(tund * Heat.UNIT_T)); text("d_tt", tund > 0 ? f0(tundT) : "----");
        text("d_sh", tund > 0 ? f0(superheat()) : "---"); text("d_shell", casting ? f1(sh) : "--.-"); text("d_lmet", f1(lmet(speed(), billet(), sprayK()))); text("d_heat", tc.getString("heat")); text("d_grade", tc.getString("grade"));
        text("d_count", String.valueOf(cuts)); text("line", breakout ? "BREAKOUT" : casting ? "CASTING " + (billet() ? "4 BILLET" : "SLAB") + " Q" + lastQ : rotating() ? "TURRET ROTATING" : dummy ? "READY TO CAST" : "INSERT DUMMY BAR");
        put("lvl", (int) Math.round(level)); put("strand", (int) Math.round(len * 10)); put("castng", casting ? 1 : 0); put("bil", billet() ? 1 : 0); put("tundu", (int) Math.round(tund * 10));
        put("la", ladle[0].isEmpty() ? 0 : Heat.full(ladle[0]) ? 2 : 1); put("lb", ladle[1].isEmpty() ? 0 : Heat.full(ladle[1]) ? 2 : 1);
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (estop()) { ctl.set("s_gate", 0); stopCast("E-STOP", true); event("E-STOP (" + who(p) + ")"); } return estop() ? "§c§lCASTER E-STOP - gate closed, strand stopped" : "§aE-stop released"; }
        if (id.equals("s_sect") && (casting || tund > 0)) return "§eChange the section between casts";
        if (id.equals("s_gate") && ctl.get(id) == 0) {
            int ca = castArm();
            if (ca < 0 || ladle[ca].isEmpty()) return "§cNo ladle over the tundish";
            if (!keyOn() || !live()) return "§cGate hydraulics need control power";
            event("SLIDE GATE OPEN arm " + (ca == 0 ? "A" : "B") + " - " + Heat.brief(ladle[ca]) + " (" + who(p) + ")");
        }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (!keyOn() && !id.equals("ladle") && !id.equals("sup") && !id.equals("out")) return "§eTurn the CONTROL key ON";
        switch (id) {
            case "sup": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "out": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE + 1, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "ladle": return handLadle(p);
            case "dummy": if (casting || breakout) return "§cNot now"; if (dummy) return "§7Dummy bar already in"; dummyT = 10; note("DUMMY BAR inserting (" + who(p) + ")"); return "§aDummy bar driving up into the mould - 10 s";
            case "preheat": if (tund > 0) return "§7Tundish already has steel"; preheating = !preheating; return preheating ? "§6Tundish preheat burners ON" : "§7Preheat off";
            case "start": {
                if (breakout) return "§cBreakout - CLEAR first";
                if (!dummy) return "§cINSERT DUMMY BAR";
                if (casting) return "§7Casting";
                if (tund < TUND_CAP * 0.4) return "§eTundish below 40 % (" + f1(tund * Heat.UNIT_T) + " t) - open the ladle gate and wait";
                if (!osc()) return "§cOscillation OFF";
                casting = true; level = 60; len = 0; powderM = Math.max(powderM, 0); preheating = false;
                if (!billet() && powderM <= 0 && !takeOne(supplies, s -> ItemSteel.is(s, ItemSteel.M.POWDER)).isEmpty()) powderM = 2 / UPM;
                event("CAST START " + (billet() ? "4-strand billet" : "slab") + " " + f1(speed()) + " m/min, " + tc.getString("grade") + " heat " + tc.getString("heat") + " (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.press", 1f, 0.6f);
                return "§aCasting";
            }
            case "stop": if (!casting) return "§7Not casting"; cut(true); stopCast("CAST STOP by " + who(p), false); ctl.set("s_gate", 0); return "§7Cast stopped - tail out";
            case "turret": {
                if (rotating()) return "§7Rotating";
                if (gate()) return "§cClose the slide gate first";
                turretTo = turret + 180;
                event("TURRET ROTATE (" + who(p) + ")"); PackSounds.play(world, pos, "grid.motor_start", 0.8f, 0.7f);
                return "§aTurret rotating 180°";
            }
            case "cut": if (!casting) return "§7Not casting"; cut(false); return "§6Torch cut";
            case "clear": if (!breakout) return "§7No breakout"; clearT = 30; return "§aClearing the strand - 30 s";
            default: return null;
        }
    }

    // ---- the screen -----------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Continuous Caster " + tag(), (casting ? "§aCASTING " : breakout ? "§cBREAKOUT " : "§7IDLE ") + tc.getString("grade"), page, "PROCESS", "TRENDS", "QUALITY", "TURRET", "LOG");
        double v = speed();
        switch (page) {
            case 1 -> {
                s.pen("MOULD LVL %", 0x50C0FF, 0, 110, 75, tLvl.get()).pen("SPEED m/min", 0x60FF60, 0, 3, Double.NaN, tV.get()).pen("TUNDISH °C", 0xFF6040, 1480, 1620, liquidus() + 25, tTT.get())
                        .pen("SHELL mm", 0xE0E0E0, 0, 30, billet() ? 8 : 9, tShell.get()).span("last 4 min (x" + f0(dt()) + ")");
                s.line(String.format(Locale.ROOT, "§7Shell at mould exit §f%.1f mm§7 (min %d) · superheat §f%.0f °C§7 (aim 20-35) · stopper %.0f %%", shell(v, billet(), superheat(), mwK()), billet() ? 8 : 9, superheat(), stopper * 100));
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Negative strip up to §f%.2f m/min§7 at %d cpm, stroke 6 mm - casting at §f%.2f§7 %s", vNegStrip(cpm()), cpm(), v, v > vNegStrip(cpm()) ? "§cNO NEGATIVE STRIP" : "§aOK"));
                s.line(String.format(Locale.ROOT, "§7Metallurgical length §f%.1f m§7 of a %.0f m machine %s", lmet(v, billet(), sprayK()), machineLen(billet()), lmet(v, billet(), sprayK()) > machineLen(billet()) ? "§cLIQUID CORE AT THE END" : "§aOK"));
                double ts = tStraight(v, sprayK());
                s.line(String.format(Locale.ROOT, "§7Straightener surface §f%.0f °C§7 %s", ts, ts > 700 && ts < 900 ? "§eIN THE DUCTILITY TROUGH (Al-killed grades crack)" : "§aclear of the 700-900 °C trough"));
                s.line(String.format(Locale.ROOT, "§7Running defects for this piece: incl %.1f  cracks %.1f  segregation %.1f  osc %.1f", qIncl, qCrack, qSeg, qOsc));
                s.line("§f§lLast products:");
                for (String x : products) s.line("§7" + x);
                if (products.isEmpty()) s.line("§8(none cast yet)");
            }
            case 3 -> {
                for (int i = 0; i < 2; i++)
                    s.line(String.format(Locale.ROOT, "§fARM %s §7%s: §f%s", i == 0 ? "A" : "B", atCast(i) ? "CASTING POSITION" : atStandby(i) ? "STANDBY (crane)" : "moving", Heat.brief(ladle[i])));
                s.line(String.format(Locale.ROOT, "§7Tundish §f%.1f t §7of %.0f t, §f%.0f °C§7, refractory preheat %.0f °C%s", tund * Heat.UNIT_T, TUND_CAP * Heat.UNIT_T, tundT, tundPre, preheating ? " §6(burners on)" : ""));
                s.line("§7Tundish chemistry: §f" + (tc.hasKey("C") ? Heat.chem(tc) : "-"));
                s.line(String.format(Locale.ROOT, "§7Sequence: §f%d ladles§7, %.0f m cast, %d cuts", heats, castLen, cuts));
                s.button("turret", "TURRET ROTATE", Pg.BLUE).button("preheat", "PREHEAT", Pg.AMBER).button("sup", "SUPPLIES", Pg.GREY).button("out", "RUN-OUT TABLE", Pg.GREY);
            }
            case 4 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> mimic(s, v);
        }
        return s.build();
    }

    void mimic(Pg s, double v) {
        for (int i = 0; i < 2; i++) {
            ItemStack l = ladle[i];
            double x = atCast(i) ? 22 : 2;
            s.box(x, 2, 16, 10, l.isEmpty() ? 0x303840 : Heat.full(l) ? (atCast(i) && gate() ? 0xFF8A2E : 0xC06010) : 0x505860, "ARM " + (i == 0 ? "A" : "B") + (l.isEmpty() ? "" : " " + f0(Heat.tonnes(l)) + "T"), "");
        }
        s.box(18, 15, 26, 7, tund > 0 ? 0xC06010 : tundPre > 900 ? 0x806020 : 0x303840, String.format(Locale.ROOT, "TUNDISH %.0fT %.0fC", tund * Heat.UNIT_T, tund > 0 ? tundT : tundPre), "");
        s.box(26, 24, 10, 6, breakout ? 0xB02020 : casting ? 0x2050B0 : 0x404850, String.format(Locale.ROOT, "MOULD %.0f%%", level), "");
        String[] zones = {"s_z1", "s_z2", "s_z3"};
        for (int i = 0; i < 3; i++) s.box(38 + i * 14, 24 + i * 5, 12, 5, casting ? new int[]{0x20A0C0, 0x2080D0, 0x2060E0}[Math.floorMod(ctl.get(zones[i]), 3)] : 0x404850, "Z" + (i + 1) + " " + SPRAY[Math.floorMod(ctl.get(zones[i]), 3)], "");
        s.box(80, 40, 18, 7, casting && len > cutLen() - 0.5 ? 0xFFC040 : 0x505860, "TORCH " + f1(len) + "/" + f0(cutLen()) + "M", "");
        s.box(2, 40, 30, 7, 0x283040, "RUN-OUT " + cuts + " CUTS Q" + lastQ, "out");
        s.pipe(30, 12, 30, 15, 0xFF8A2E, gate() && castArm() >= 0);
        s.pipe(31, 22, 31, 24, 0xFF8A2E, casting);
        s.pipe(36, 28, 80, 44, 0xFF6020, casting);
        s.pipe(80, 44, 32, 44, 0xA06040, casting);
        s.bar("MOULD", level, 110, level > 95 || level < 35 ? Pg.RED : Pg.GREEN, f0(level) + " % (MLC " + (mlcAuto() ? "AUTO" : "MAN") + ")");
        s.bar("SPEED", casting ? v : 0, 3, Pg.CYAN, String.format(Locale.ROOT, "%.2f m/min %s", casting ? v : 0, billet() ? "x4 billet" : "slab"));
        s.bar("SHELL", casting ? shell(v, billet(), superheat(), mwK()) : 0, 30, shell(v, billet(), superheat(), mwK()) < 10.5 ? Pg.RED : Pg.GREEN, f1(shell(v, billet(), superheat(), mwK())) + " mm");
        s.bar("SUPERHEAT", Math.max(0, superheat()), 80, superheat() < 15 || superheat() > 40 ? Pg.AMBER : Pg.GREEN, f0(superheat()) + " °C");
        s.button("dummy", "DUMMY BAR", Pg.GREY).button("preheat", "PREHEAT", Pg.AMBER).button("start", "CAST START", Pg.GREEN).button("stop", "CAST STOP", Pg.RED).button("turret", "TURRET", Pg.BLUE).button("cut", "CUT", Pg.AMBER).button("clear", "CLEAR BO", Pg.GREY);
    }

    @Override protected void store(NBTTagCompound t) {
        saveBase(t);
        t.setDouble("turret", turret); t.setDouble("turretTo", turretTo); t.setDouble("tund", tund); t.setDouble("tundT", tundT); t.setDouble("tundPre", tundPre); t.setTag("tc", tc);
        t.setBoolean("dummy", dummy); t.setBoolean("bo", breakout); t.setDouble("castLen", castLen); t.setInteger("cuts", cuts); t.setInteger("heats", heats); t.setDouble("powderM", powderM); t.setBoolean("ff", firstFill);
    }
    @Override protected void restore(NBTTagCompound t) {
        loadBase(t);
        turret = t.getDouble("turret"); turretTo = t.hasKey("turretTo") ? t.getDouble("turretTo") : turret; tund = t.getDouble("tund"); tundT = t.hasKey("tundT") ? t.getDouble("tundT") : 25; tundPre = t.hasKey("tundPre") ? t.getDouble("tundPre") : 25; tc = t.getCompoundTag("tc");
        dummy = t.getBoolean("dummy"); breakout = t.getBoolean("bo"); castLen = t.getDouble("castLen"); cuts = t.getInteger("cuts"); heats = t.getInteger("heats"); powderM = t.getDouble("powderM"); firstFill = !t.hasKey("ff") || t.getBoolean("ff");
        casting = false;                                           // a reload stops the strand; restart with the dummy bar
    }

    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double s = shell(1.0, false, 25, 1.0);
        if (s < 15 || s > 25) bad.add("slab shell at 1.0 m/min " + s + " mm (real 15-22)");
        if (shell(2.5, false, 60, 0.85) >= 9) bad.add("a fast hot cast should give a thin shell");
        double lm = lmet(1.2, false, 1.0);
        if (lm < 15 || lm > 25) bad.add("slab metallurgical length at 1.2 m/min " + lm + " m (real 18-22)");
        if (lmet(1.6, false, 0.85) <= machineLen(false)) bad.add("soft sprays at 1.6 m/min should leave a liquid core");
        if (vNegStrip(80) > 1.6 || vNegStrip(160) < 1.6) bad.add("negative strip limits wrong: " + vNegStrip(80) + " / " + vNegStrip(160));
        double units = 9 * UPM;
        if (Math.abs(units - 6) > 1e-9) bad.add("a 9 m slab should be 6 units");
        return bad;
    }
}
