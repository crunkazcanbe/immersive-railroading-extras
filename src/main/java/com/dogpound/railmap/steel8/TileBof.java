package com.dogpound.railmap.steel8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.fluid.ModFluids;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Basic Oxygen Furnace (batch 8 A #1): a 99 t top-blown converter on its trunnion ring, tilt drive, water-cooled oxygen
 * lance, off-gas hood + ID fan, operator pulpit. 12 V control + 13.8 kV / 4.16 kV 3φ supply.
 * <p>
 * A heat, like the real shop floor:
 * <ol>
 *   <li>TILT to the charge side (-45°), CHARGE SCRAP (from the charge bay: Steel Scrap, pig iron ingots, scrap), then
 *   CHARGE HOT METAL from the hot metal tank (molten iron piped from the Induction Smelter / Tinkers' molten iron, 144 mB a
 *   unit, 1350 °C, 4.4 % C 0.5 % Si). The CHARGE MODEL page tells you how much scrap hits the aim tap temperature;</li>
 *   <li>back upright, OFF-GAS FAN on, LANCE WATER on, lower the lance into the blow window (15-45 %; low = hard blow,
 *   high = soft), O2 VALVE OPEN (oxygen from the oxygen tank - piped from the Electrolysis Plant - or the on-site ASU).
 *   The bath model is real mass and heat balance: oxygen goes to Si first, then C (CO), Mn and Fe (FeO into the slag);
 *   each reaction heats the bath, melting scrap and lime cool it; lime makes a basic slag that takes the phosphorus;</li>
 *   <li>off-gas CO falls as the carbon runs out; SUBLANCE sample (in-blow or at blow end) reads C and temperature;
 *   reblow if needed; too soft a blow foams the slag - SLOPPING; too low a lance burns the tip;</li>
 *   <li>a ladle on the tap-side ladle car (Ladle Crane or by hand when empty), TILT to tap (>= 85°), TAP: steel runs
 *   into the ladle with the tap additions (FeMn / FeSi / Al from the charge bay, set on the selectors); the slag
 *   detector lights at the end - TAP STOP or SLAG DART, or slag carries over (phosphorus reversion);</li>
 *   <li>SLAG SPLASH (lining life), tilt past -80° and SLAG OFF into the slag pot; RELINE when the lining is worn
 *   (32 brick blocks).</li>
 * </ol>
 */
public class TileBof extends S8Tile {
    static final double[] FLOW = {0, 300, 450, 600};              // Nm3/min
    static final int CAP = Heat.CAP_UNITS;
    // hot metal and scrap chemistry
    static final double HM_C = 4.4, HM_SI = 0.5, HM_MN = 0.40, HM_P = 0.090, HM_S = 0.030, HM_T = 1350;
    static final double SC_C = 0.08, SC_SI = 0.05, SC_MN = 0.40, SC_P = 0.015, SC_S = 0.020;

    /** the liquid bath + slag: one mass and heat balance, shared by the live vessel, the charge model and the self-test */
    public static final class Bath {
        public double liq, scrap, c, si, mn, p, s, t = 25, feo, cao, sio2, o, o2, fracC, decarb;
        double kg() { return liq * Heat.UNIT_T * 1000; }

        void addHotMetal(double units, double tHm) { mix(units, HM_C, HM_SI, HM_MN, HM_P, HM_S, tHm); }
        void mix(double units, double cc, double ssi, double mmn, double pp, double ss, double tt) {
            double a = liq / Math.max(1e-9, liq + units), b = 1 - a;
            c = c * a + cc * b; si = si * a + ssi * b; mn = mn * a + mmn * b; p = p * a + pp * b; s = s * a + ss * b; t = liq <= 0 ? tt : t * a + tt * b;
            liq += units;
        }

        /** one step of dtS plant seconds blowing flow Nm3/min at lance softness 0 (hard) .. 1 (soft) */
        void blow(double dtS, double flow, double soft) {
            if (liq <= 0.01) return;
            double m = kg();
            double nm3 = flow / 60 * dtS;
            o2 += nm3;
            double q = 0;                                                 // kJ released
            double siKg = si * m / 100, siNeed = siKg / 1.25;
            double toSi = Math.min(nm3 * 0.7, siNeed);
            si -= toSi * 1.25 / m * 100; q += toSi * 1.25 * 31000; sio2 += toSi * 1.25 * 60 / 28;
            double rest = nm3 - toSi;
            double eta = (0.92 - 0.25 * soft) * (c > 0.35 ? 1 : Math.max(0.05, c / 0.35));
            double cKg = c * m / 100;
            double toC = Math.min(rest * eta, cKg / 1.07);
            c -= toC * 1.07 / m * 100; q += toC * 1.07 * 9200 * 0.9;
            fracC = nm3 <= 0 ? 0 : toC / nm3;
            decarb = toC * 1.07 / Math.max(1e-6, dtS) * 60;              // kg C / min
            rest -= toC;
            double mnKg = Math.max(0, (mn - 0.10) * m / 100);
            double toMn = Math.min(rest * (0.10 + 0.1 * soft), mnKg / 4.9);
            mn -= toMn * 4.9 / m * 100; q += toMn * 4.9 * 7000;
            rest -= toMn;
            double fe = rest * 5.0;                                       // the rest burns iron into the slag
            feo += fe * 72 / 56; liq -= fe / (Heat.UNIT_T * 1000); q += fe * 4860;
            t += q / (kg() * Heat.CP);
            t -= 3.0 / 60 * dtS;                                          // vessel + off-gas losses
            melt(dtS);
            slagWork(dtS, soft);
            o = Heat.oxygenEq(c) * (1 + 0.3 * soft);
        }

        /** scrap melts into the bath, taking its heat */
        void melt(double dtS) {
            if (scrap <= 0 || liq <= 0) return;
            double k = 0.006 * Math.max(0.2, (t - 1150) / 100);
            double u = Math.min(scrap, scrap * (1 - Math.exp(-k * dtS)) + (scrap < 0.02 ? scrap : 0));
            if (u <= 0) return;
            scrap -= u;
            mix(u, SC_C, SC_SI, SC_MN, SC_P, SC_S, t);                   // same temperature, then pay the melting heat
            t -= 1370 * u * Heat.UNIT_T * 1000 / (kg() * Heat.CP);
        }

        void slagWork(double dtS, double soft) {
            double b = basicity();
            double feoPerT = feo / Math.max(1, liq * Heat.UNIT_T);
            double rate = 0.004 * Math.min(1, b / 3) * Math.min(1, feoPerT / 15) * (t < 1680 ? 1 : 0.5);
            p *= Math.exp(-rate * dtS);
            s *= Math.exp(-0.0008 * Math.min(1, b / 3) * dtS);
        }

        double basicity() { return cao / Math.max(1, sio2); }
        double slagKg() { return cao + sio2 + feo; }

        void lime(double kg) { cao += kg; if (liq > 0) t -= kg * 1600 / (kg() * Heat.CP); }

        void write(NBTTagCompound n) {
            n.setDouble("liq", liq); n.setDouble("scr", scrap); n.setDouble("C", c); n.setDouble("Si", si); n.setDouble("Mn", mn); n.setDouble("P", p); n.setDouble("S", s);
            n.setDouble("T", t); n.setDouble("feo", feo); n.setDouble("cao", cao); n.setDouble("sio2", sio2); n.setDouble("O", o); n.setDouble("o2", o2);
        }
        void read(NBTTagCompound n) {
            liq = n.getDouble("liq"); scrap = n.getDouble("scr"); c = n.getDouble("C"); si = n.getDouble("Si"); mn = n.getDouble("Mn"); p = n.getDouble("P"); s = n.getDouble("S");
            t = n.hasKey("T") ? n.getDouble("T") : 25; feo = n.getDouble("feo"); cao = n.getDouble("cao"); sio2 = n.getDouble("sio2"); o = n.getDouble("O"); o2 = n.getDouble("o2");
        }
    }

    /** the static charge model: blow a trial heat to the grade's end carbon, return the end temperature */
    public static double trial(double hm, double scrap, double limeKg, Heat.Grade g) {
        Bath b = new Bath();
        b.addHotMetal(hm, HM_T);
        b.scrap = scrap;
        b.lime(limeKg);
        for (int i = 0; i < 3600 && (b.c > g.blowEndC() || b.scrap > 0.01); i++) b.blow(1, 450, 0.3);
        return b.t;
    }

    /** scrap units that hit the grade's tap temperature with this much hot metal (bisection on the trial blow) */
    public static double scrapFor(double hm, Heat.Grade g) {
        double lime = limeFor(hm);
        double lo = 0, hi = Math.max(0, CAP - hm);
        if (trial(hm, hi, lime, g) > g.tapTemp()) return hi;
        if (trial(hm, lo, lime, g) < g.tapTemp()) return 0;
        for (int i = 0; i < 20; i++) { double mid = (lo + hi) / 2; if (trial(hm, mid, lime, g) > g.tapTemp()) lo = mid; else hi = mid; }
        return lo;
    }
    static double limeFor(double hm) { return Math.ceil(hm * Heat.UNIT_T * 55 / 1000) * 1000; }   // ~55 kg/t of hot metal

    // ---- state ------------------------------------------------------------------------------------------------------
    final Bath bath = new Bath();
    final InventoryBasic bay = inv("BOF charge bay", 18, this), pot = inv("BOF slag pot", 9, this);
    final FluidTank hotMetal = new FluidTank(CAP * Heat.MB), oxygen = new FluidTank(16000);
    double tilt, lance = 100, lanceWaterT = 25, lining = 100, asuO2, tapUnits0, slagCarry, smpC = -1, smpT = -1;
    boolean fanOn, lwater, o2open, tapping, dart, lanceBurnt, slopping, autoUp;
    int smpTimer, splashT, relineT, heats, lchangeT;
    String heatNo = "", phase = "EMPTY";
    final Trend tT = new Trend(240), tC = new Trend(240), tCO = new Trend(240), tFlow = new Trend(240);

    public TileBof() { super(new Supply(Elec.Level.MV4160, Elec.Level.MV13800), 1); }

    @Override public IInventory storage(int k) { return k == 0 ? bay : k == 1 ? pot : null; }
    @Override protected IInventory chargeInv() { return bay; }
    @Override protected IInventory outInv() { return pot; }
    @Override protected FluidTank[] tanks() { return new FluidTank[]{hotMetal, oxygen}; }
    @Override protected boolean tankTakes(int i, FluidStack f) { return i == 0 ? isHotMetal(f) : isOxygen(f); }
    @Override protected double[] spotPx(int i) { return new double[]{8, 1.6, 26}; }
    @Override public String spotName(int i) { return "TAP-SIDE LADLE CAR"; }
    @Override public String canTake(int i) { return tapping ? "tapping into it" : null; }

    static boolean isHotMetal(FluidStack f) {
        if (f == null) return false;
        String n = f.getFluid().getName();
        if (n.equals("iron") || n.equals("pig_iron") || n.equals("pigiron") || n.equals("hot_metal")) return true;
        String ore = ModFluids.oreOf(f);
        return f.getFluid() == ModFluids.MOLTEN && ore != null && ore.toLowerCase(Locale.ROOT).contains("iron");
    }
    static boolean isOxygen(FluidStack f) { return f != null && (f.getFluid() == ModFluids.OXYGEN || f.getFluid().getName().equals("oxygen")); }

    static boolean isScrap(ItemStack s) {
        return !s.isEmpty() && (s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.SCRAP || ore(s, "scrapSteel", "scrapIron", "ingotIron", "ingotPigIron", "ingotSteel", "nuggetIron"));
    }
    static double scrapUnits(ItemStack s) { return ore(s, "nuggetIron") ? 1 / 9.0 : 1; }
    static boolean isLime(ItemStack s) { return ItemSteel.is(s, ItemSteel.M.LIME) || ore(s, "dustQuicklime", "dustLime", "itemLime"); }
    static boolean isBrick(ItemStack s) { return !s.isEmpty() && (s.getItem() == Item.getItemFromBlock(Blocks.BRICK_BLOCK) || s.getItem() == Item.getItemFromBlock(Blocks.NETHER_BRICK) || ore(s, "blockBrick")); }

    Heat.Grade grade() { return Heat.grade(ctl.get("s_grade")); }
    double flowSel() { return FLOW[Math.floorMod(ctl.get("s_o2"), FLOW.length)]; }
    boolean asu() { return ctl.get("s_o2src") == 1; }
    boolean keyOn() { return ctl.get("k_ctl") == 1; }
    boolean upright() { return Math.abs(tilt) < 3; }
    boolean chargePos() { return tilt <= -38 && tilt >= -65; }
    boolean tapPos() { return tilt >= 85; }
    double soft() { return clamp((lance - 15) / 30, 0, 1); }
    boolean blowing() { return o2open && bath.liq > 0; }
    int tapAdd(String id) { return Math.floorMod(ctl.get(id), 4); }

    @Override public String wiredName() { return "BOF " + tag(); }
    @Override protected double watts() {
        double w = 20_000 + (fanOn ? 600_000 : 0) + (asu() && keyOn() ? 3_000_000 : 0) + (ctl.get("s_tilt") != 0 ? 250_000 : 0) + (ctl.get("s_lance") != 0 ? 75_000 : 0);
        return w * S8Config.powerScale;
    }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %.1f t bath %.0f °C C %.2f %% · tilt %.0f° lance %.0f %% · O2 %s · lining %.0f %%", phase, bath.liq * Heat.UNIT_T, bath.t, bath.c, tilt, lance, o2open ? f0(flowSel()) + " Nm3/min" : "closed", lining);
    }
    @Override public int wiredLamp() { return !live() ? 3 : slopping || lanceBurnt || lining < 10 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("phase", phase); m.put("bathT", bath.liq * Heat.UNIT_T); m.put("tempC", bath.t); m.put("carbon", bath.c); m.put("tilt", tilt); m.put("lance", lance); m.put("lining", lining); m.put("supply", mains.what); }

    // ---- every tick: the tilt drive and the lance hoist move ------------------------------------------------------
    @Override
    protected void fast() {
        if (world.isRemote) return;
        boolean ok = live() && keyOn() && !estop();
        int st = ctl.get("s_tilt"), sl = ctl.get("s_lance");
        double was = tilt, wasL = lance;
        if (ok && st != 0) {
            double dir = st == 1 ? -1 : 1;
            if (dir < 0 && tilt > -100 || dir > 0 && tilt < 110) {
                if (o2open && Math.abs(tilt + dir * 0.3) >= 3) { closeO2("vessel tilting"); }
                else if (lance < 90 && Math.abs(tilt + dir * 0.3) >= 3) { ctl.set("s_tilt", 0); tell("§cTILT INTERLOCK: the lance is in the vessel - raise it first"); }
                else tilt = clamp(tilt + dir * 0.3, -100, 110);
            }
        }
        if (ok && autoUp && st == 0) { tilt = Math.abs(tilt) <= 0.3 ? 0 : tilt - Math.signum(tilt) * 0.3; if (tilt == 0) autoUp = false; }
        if (!ok || st != 0) autoUp = false;
        if (ok && sl != 0 && !(sl == 1 && !upright())) lance = clamp(lance + (sl == 1 ? -0.4 : 0.4), 0, 100);
        if (sl == 1 && !upright() && ok) { ctl.set("s_lance", 0); tell("§cLANCE INTERLOCK: the vessel is not upright"); }
        if (age % 4 == 0 && (Math.abs(was - tilt) > 0 || Math.abs(wasL - lance) > 0)) { put("tilt", (int) Math.round(tilt * 10)); put("lnc", (int) Math.round(lance * 10)); }
    }

    void closeO2(String why) { if (o2open) { o2open = false; event("O2 valve CLOSED - " + why); PackSounds.play(world, pos, "alarm.gas_release", 0.6f, 1.2f); } }

    // ---- once a second -------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        double dt = dt();
        boolean ok = live() && keyOn();
        if (estop() && (o2open || tapping)) { closeO2("EMERGENCY STOP"); tapping = false; event("E-STOP: blow and tap stopped"); }
        if (!ok) { closeO2(!powered() ? "control power lost" : !keyOn() ? "control key OFF" : "supply lost"); fanOn = fanOn && live(); }
        if (ok && asu()) asuO2 = Math.min(4000, asuO2 + 2.5 * dt);           // the air separation unit fills its buffer
        // the lance: cooling water heats with the lance in the hot vessel
        double heatIn = lance < 90 && bath.liq > 0 ? (blowing() ? 25 : 6) * (1 - lance / 100) : 0;
        lanceWaterT += (lwater ? (25 + heatIn - lanceWaterT) * 0.5 : heatIn * 4 - (lanceWaterT - 25) * 0.02);
        if (!lanceBurnt && lance < 90 && bath.liq > 0 && (!lwater && lanceWaterT > 150 || blowing() && lance < 8 && world.rand.nextInt(6) == 0)) {
            lanceBurnt = true; closeO2("LANCE TIP BURNT");
            trip("lance", AlarmManager.Cat.MACHINE, AlarmManager.Sev.CRITICAL, "BOF " + tag() + " LANCE TIP BURNT - water leak into the vessel: raise the lance, LANCE CHANGE");
            PackSounds.play(world, pos, "machine.explosion", 0.8f, 1.3f);
        }
        // the blow
        double flow = flowSel();
        if (o2open) {
            String why = !fanOn ? "OFF-GAS FAN stopped - fume escape" : !lwater ? "no lance cooling water" : !upright() ? "vessel not upright" : lance > 60 ? "lance above the O2 permissive (60 %)" : lanceBurnt ? "lance burnt" : bath.liq <= 0 ? "vessel empty" : flow <= 0 ? "flow set to 0" : null;
            double need = flow / 60 * dt / 10;                              // mB: 1 mB = 10 Nm3
            if (why == null) {
                double have = asu() ? asuO2 : oxygen.getFluidAmount();
                if (have < need) why = asu() ? "ASU oxygen buffer empty" : "oxygen tank empty - pipe O2 in";
                else if (asu()) asuO2 -= need; else oxygen.drainInternal((int) Math.ceil(need), true);
            }
            if (why != null) {
                closeO2(why);
                if (why.startsWith("OFF-GAS")) trip("fume", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "BOF " + tag() + " blow tripped: " + why);
            } else {
                double cBefore = bath.c;
                bath.blow(dt, flow, soft());
                if (cBefore > 0.3 && bath.c <= 0.3) event(String.format(Locale.ROOT, "decarburisation slowing - CO %.0f %%, ~%.0f °C", 90 * bath.fracC, bath.t));
                // slopping: a soft blow on a big foaming slag in the main decarb period
                double foam = bath.slagKg() / Math.max(1, bath.liq * Heat.UNIT_T) * soft() * (bath.c > 0.5 ? 1 : 0.2);
                slopping = foam > 60;
                if (slopping && world.rand.nextInt(5) == 0) {
                    double lost = bath.liq * 0.02;
                    bath.liq -= lost; bath.feo *= 0.9;
                    spill(local(8, 30, 8), lost, "BOF SLOPPING - foaming slag over the mouth (lance too high / soft blow)");
                }
                if (age % 100 < 20) PackSounds.play(world, pos, "machine.arc_furnace", 0.6f, 0.6f);
            }
        } else { bath.fracC = 0; bath.decarb = 0; slopping = false; }
        if (!blowing() && bath.liq > 0) { bath.melt(dt); bath.t -= 1.5 / 60 * dt; }   // standing bath
        // the sublance
        if (smpTimer > 0 && --smpTimer == 0) {
            smpC = Math.max(0.01, bath.c + (world.rand.nextGaussian() * 0.008));
            smpT = bath.t + world.rand.nextGaussian() * 4;
            event(String.format(Locale.ROOT, "SUBLANCE: C %.3f %%  T %.0f °C  (aim C <= %.2f, tap %.0f °C)", smpC, smpT, grade().blowEndC(), grade().tapTemp()));
            PackSounds.play(world, pos, "ui.beep_ok", 1f, 1f);
        }
        if (splashT > 0 && --splashT == 0) { lining = Math.min(100, lining + 0.8); event("SLAG SPLASH done - lining coated (" + f0(lining) + " %)"); }
        if (relineT > 0 && --relineT == 0) { lining = 100; event("RELINED - new working lining"); }
        if (lchangeT > 0 && --lchangeT == 0) { lanceBurnt = false; lanceWaterT = 25; event("LANCE CHANGED"); }
        tapTick(dt);
        phase = relineT > 0 ? "RELINING" : tapping ? "TAPPING" : blowing() ? "BLOWING" : smpTimer > 0 ? "SAMPLING" : bath.liq > 0 ? (bath.o2 > 0 ? "BLOW END / TURNDOWN" : "CHARGED") : bath.scrap > 0 ? "SCRAP CHARGED" : bath.slagKg() > 0 ? "SLAG IN VESSEL" : "EMPTY";
        alarms();
        trends();
        lamps();
    }

    void tapTick(double dt) {
        ItemStack l = ladle[0];
        if (!tapping) return;
        String why = l.isEmpty() ? "no ladle on the car" : !tapPos() ? "vessel tilted back" : bath.liq <= 0.02 ? null : Heat.mb(l) >= Heat.CAP_UNITS * Heat.MB ? "ladle FULL" : null;
        if (why != null || bath.liq <= 0.02) { endTap(why == null ? "bath empty" : why); return; }
        double rate = (tilt > 100 ? 0.10 : 0.067) * dt;
        double u = Math.min(rate, bath.liq);
        u = Math.min(u, (Heat.CAP_UNITS * Heat.MB - Heat.mb(l)) / (double) Heat.MB);
        NBTTagCompound src = new NBTTagCompound();
        src.setDouble("t", bath.t - 35); src.setDouble("C", bath.c); src.setDouble("Mn", bath.mn); src.setDouble("Si", bath.si); src.setDouble("S", bath.s); src.setDouble("P", bath.p);
        src.setDouble("O", bath.o); src.setDouble("N", 25); src.setDouble("Al", 0);
        Heat.pour(l, (int) Math.round(u * Heat.MB), src);
        bath.liq -= u;
        boolean end = bath.liq < tapUnits0 * 0.12;
        put("slagdet", end ? 1 : 0);
        if (end && tilt > 95 && !dart) {                                  // the vortex pulls slag into the ladle
            slagCarry += 400 * dt / 8;
            NBTTagCompound h = Heat.of(l);
            h.setDouble("P", h.getDouble("P") + 0.0015 * dt / 8);
            h.setDouble("slag", h.getDouble("slag") + 400 * dt / 8);
        }
    }

    void startTap(EntityPlayer p) {
        ItemStack l = ladle[0];
        tapping = true; dart = false; slagCarry = 0; tapUnits0 = bath.liq;
        if (heatNo.isEmpty()) heatNo = Heat.heatNo(world);
        NBTTagCompound h = Heat.of(l);
        if (Heat.mb(l) == 0) { h.setString("heat", heatNo); h.setString("aim", grade().id); h.setDouble("t", Math.max(h.getDouble("t"), 900)); }
        event("TAP START heat " + heatNo + " " + f1(bath.liq * Heat.UNIT_T) + " t at " + f0(bath.t) + " °C, C " + f3(bath.c) + " (" + who(p) + ")");
        PackSounds.play(world, pos, "machine.furnace", 1f, 0.7f);
    }

    void endTap(String why) {
        tapping = false;
        put("slagdet", 0);
        ItemStack l = ladle[0];
        if (!l.isEmpty() && Heat.mb(l) > 0) {
            NBTTagCompound h = Heat.of(l);
            StringBuilder adds = new StringBuilder();
            addTap(h, "s_tfemn", ItemSteel.M.FEMN, "FEMN", 400, adds);
            addTap(h, "s_tfesi", ItemSteel.M.FESI, "FESI", 400, adds);
            addTap(h, "s_tal", ItemSteel.M.ALWIRE, "AL", 100, adds);
            h.setInteger("life", h.getInteger("life") - 1);
            h.setBoolean("released", false);
            event(String.format(Locale.ROOT, "TAP END (%s): ladle %s, slag carry-over %.0f kg%s", why, Heat.brief(l), slagCarry, adds));
            if (slagCarry > 1500) AlarmManager.get(world).raise(world, akey("carry"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BOF " + tag() + " heavy slag carry-over " + f0(slagCarry) + " kg into ladle " + heatNo + " - phosphorus reversion", pos, false);
        }
        lining -= 0.25 + (bath.t > 1680 ? 0.3 : 0) + (bath.feo / Math.max(1, tapUnits0 * Heat.UNIT_T) > 25 ? 0.2 : 0);
        heats++;
        if (bath.liq <= 0.02) { bath.liq = 0; heatNo = ""; bath.o2 = 0; smpC = -1; smpT = -1; }
    }

    void addTap(NBTTagCompound h, String sel, ItemSteel.M m, String el, double kg, StringBuilder log) {
        int n = tapAdd(sel), got = 0;
        for (int i = 0; i < n; i++) { if (takeOne(bay, s -> ItemSteel.is(s, m) || m == ItemSteel.M.FEMN && ore(s, "dustManganese", "ingotManganese") || m == ItemSteel.M.FESI && ore(s, "itemSilicon", "dustSilicon") || m == ItemSteel.M.ALWIRE && ore(s, "ingotAluminum", "ingotAluminium")).isEmpty()) break; got++; }
        if (got > 0) log.append(", ").append(Heat.alloy(h, el, kg * got));
        if (got < n) log.append(", §e").append(n - got).append(" x ").append(m.label).append(" missing");
    }

    void alarms() {
        alarm("slop", slopping, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "BOF " + tag() + " SLOPPING - lower the lance / cut the flow");
        alarm("lwt", lanceWaterT > 70, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "BOF " + tag() + " lance water outlet " + f0(lanceWaterT) + " °C");
        alarm("hot", bath.liq > 0 && bath.t > 1720, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BOF " + tag() + " bath over-temperature " + f0(bath.t) + " °C - lining wear");
        alarm("lining", lining < 15, AlarmManager.Cat.MACHINE, lining < 5 ? AlarmManager.Sev.MAJOR : AlarmManager.Sev.MINOR, "BOF " + tag() + " lining " + f0(lining) + " % - SLAG SPLASH / RELINE");
        alarm("o2low", !asu() && keyOn() && oxygen.getFluidAmount() < 500, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "BOF " + tag() + " oxygen tank low (" + oxygen.getFluidAmount() + " mB)");
        alarm("cold", bath.liq > 0 && bath.t < 1450, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BOF " + tag() + " bath cold " + f0(bath.t) + " °C - too much scrap / long wait");
    }

    void trends() {
        tT.add((float) (bath.liq > 0 ? bath.t : Float.NaN));
        tC.add((float) (bath.liq > 0 ? bath.c : Float.NaN));
        tCO.add((float) (blowing() ? 90 * bath.fracC : 0));
        tFlow.add((float) (blowing() ? flowSel() : 0));
    }

    void lamps() {
        boolean on = live();
        put("fan", on && fanOn); put("lwat", on && lwater); put("o2", on && o2open); put("blow", on && blowing()); put("upr", on && upright());
        put("chg", on && chargePos()); put("tap", on && tapPos()); put("ldl", on && !ladle[0].isEmpty()); put("slop", on && slopping); put("hot", on && bath.t > 1700 && bath.liq > 0);
        put("lburn", on && lanceBurnt); put("smp", on && smpTimer > 0); put("co", on && blowing() && bath.fracC > 0.5); put("lin", on && lining < 15); put("esd", estop());
        put("asu", on && asu()); put("tapping", on && tapping);
        put("g_tilt", (int) Math.round(tilt + 100)); put("g_lance", (int) Math.round(lance)); put("g_o2", (int) Math.round(blowing() ? flowSel() : 0)); put("g_temp", (int) Math.round(bath.liq > 0 ? bath.t : 25));
        put("g_co", (int) Math.round(blowing() ? 90 * bath.fracC : 0)); put("g_lwt", (int) Math.round(lanceWaterT));
        text("d_temp", bath.liq > 0 ? f0(bath.t) : "----");
        text("d_c", smpC < 0 ? "-.---" : f3(smpC));
        text("d_o2", f0(bath.o2));
        text("d_tilt", String.format(Locale.ROOT, "%+.0f", tilt));
        text("d_lance", f0(lance));
        text("d_hm", f1(hotMetal.getFluidAmount() / (double) Heat.MB));
        text("d_bath", f1(bath.liq * Heat.UNIT_T));
        text("d_heat", heatNo.isEmpty() ? "-----" : heatNo);
        text("d_grade", grade().id);
        text("line", phase + (lanceBurnt ? " LANCE BURNT" : "") + (slopping ? " SLOPPING" : ""));
        put("bathu", (int) Math.round(bath.liq * 10)); put("slagkg", (int) Math.min(30000, bath.slagKg()));
    }

    // ---- the pushes ----------------------------------------------------------------------------------------------
    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (estop()) { closeO2("E-STOP"); tapping = false; ctl.set("s_tilt", 0); ctl.set("s_lance", 0); event("E-STOP by " + who(p)); } return estop() ? "§c§lBOF EMERGENCY STOP" : "§aE-stop released"; }
        if (id.equals("s_grade") && (blowing() || tapping)) return "§eGrade is set before the blow";
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (!keyOn() && !id.equals("ladle") && !id.equals("bay") && !id.equals("pot")) return "§eTurn the CONTROL key ON";
        switch (id) {
            case "bay": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "pot": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE + 1, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "ladle": return handLadle(p);
            case "fanon": if (!fanOn) { fanOn = true; note("OFF-GAS FAN START (" + who(p) + ")"); PackSounds.play(world, pos, "grid.motor_start", 1f, 0.8f); } return "§aID fan running - hood under suction";
            case "fanoff": if (blowing()) return "§cNot while blowing"; fanOn = false; return "§7Off-gas fan stopped";
            case "lwater": lwater = !lwater; note("LANCE WATER " + (lwater ? "ON" : "OFF") + " (" + who(p) + ")"); return lwater ? "§aLance cooling water on" : (lance < 90 && bath.liq > 0 ? "§c§lLance water OFF with the lance in the vessel!" : "§7Lance cooling water off");
            case "o2open": {
                if (lanceBurnt) return "§cLance burnt - LANCE CHANGE";
                if (!fanOn) return "§cPermissive: OFF-GAS FAN";
                if (!lwater) return "§cPermissive: LANCE WATER";
                if (!upright()) return "§cPermissive: vessel upright";
                if (lance > 60) return "§cPermissive: lance below 60 %";
                if (bath.liq <= 0) return "§cNothing to blow - charge hot metal";
                if (flowSel() <= 0) return "§eSet the O2 FLOW";
                if (!o2open) { o2open = true; if (heatNo.isEmpty()) heatNo = Heat.heatNo(world); event("O2 VALVE OPEN " + f0(flowSel()) + " Nm3/min, lance " + f0(lance) + " % - BLOW heat " + heatNo + " (" + who(p) + ")"); PackSounds.play(world, pos, "alarm.gas_release", 1f, 0.6f); }
                return "§aBlowing";
            }
            case "o2close": closeO2("by " + who(p)); return "§7O2 valve closed";
            case "chscrap": {
                if (!chargePos()) return "§cTilt to the charge position (-40 to -65°)";
                if (blowing() || tapping) return "§cNot now";
                double room = CAP - bath.liq - bath.scrap, got = 0;
                for (int i = 0; i < bay.getSizeInventory() && room > 0.5; i++) {
                    ItemStack s = bay.getStackInSlot(i);
                    while (isScrap(s) && room >= scrapUnits(s) - 1e-9 && !s.isEmpty()) { got += scrapUnits(s); room -= scrapUnits(s); s.shrink(1); }
                    if (s.isEmpty()) bay.setInventorySlotContents(i, ItemStack.EMPTY);
                }
                bay.markDirty();
                if (got <= 0) return "§eNo scrap in the charge bay (Steel Scrap, pig iron, scrap ingots)";
                bath.scrap += got;
                if (bath.liq <= 0) bath.t = Math.max(bath.t, 25);
                event("SCRAP CHARGED " + f1(got * Heat.UNIT_T) + " t (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.mill_bang", 1f, 0.6f);
                return "§aScrap charged: " + f1(got * Heat.UNIT_T) + " t";
            }
            case "chhm": {
                if (!chargePos()) return "§cTilt to the charge position (-40 to -65°)";
                if (blowing() || tapping) return "§cNot now";
                double u = Math.min(hotMetal.getFluidAmount() / (double) Heat.MB, CAP - bath.liq - bath.scrap);
                if (u < 0.05) return hotMetal.getFluidAmount() == 0 ? "§eHot metal tank empty - pipe molten iron in (Induction Smelter fluid hatch)" : "§eVessel full";
                hotMetal.drainInternal((int) Math.round(u * Heat.MB), true);
                bath.addHotMetal(u, HM_T);
                event("HOT METAL CHARGED " + f1(u * Heat.UNIT_T) + " t at " + f0(HM_T) + " °C (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.furnace", 1f, 0.5f);
                return "§aHot metal charged";
            }
            case "lime": {
                int n = 0;
                for (int i = 0; i < 4; i++) { if (takeOne(bay, TileBof::isLime).isEmpty()) break; n++; }
                if (n == 0) return "§eNo Burnt Lime in the charge bay";
                bath.lime(1000 * n);
                note("LIME " + n + " t added (" + who(p) + ")");
                return "§aLime " + n + " t into the vessel - basicity " + f1(bath.basicity());
            }
            case "sample": {
                if (bath.liq <= 0) return "§eNothing to sample";
                if (!upright()) return "§eSublance works with the vessel upright";
                if (smpTimer > 0) return "§eSampling...";
                smpTimer = 10; note("SUBLANCE down (" + who(p) + ")"); return "§aSublance probe in - 10 s";
            }
            case "tap": {
                if (ladle[0].isEmpty()) return "§cNo ladle on the tap-side car";
                if (Heat.frozen(ladle[0])) return "§cThe ladle has a frozen skull - Ladle Furnace DESKULL";
                if (Heat.of(ladle[0]).getInteger("life") <= 0) return "§cLadle lining worn out - reline it at the Ladle Furnace";
                if (!tapPos()) return "§cTilt to the tap position (>= 85°)";
                if (blowing()) return "§cClose the O2 first";
                if (bath.liq <= 0.05) return "§eNothing to tap";
                if (bath.scrap > 0.05) return "§cUnmelted scrap in the vessel - keep blowing";
                startTap(p); return "§6Tapping into the ladle";
            }
            case "tapstop": if (tapping) endTap("TAP STOP by " + who(p)); ctl.set("s_tilt", 1); return "§7Tap stopped - tilting back";
            case "dart": if (!tapping) return "§7Only while tapping"; dart = true; note("SLAG DART dropped (" + who(p) + ")"); return "§aSlag dart in the tap hole";
            case "deslag": {
                if (tilt > -78) return "§cTilt past -80° over the slag pot";
                if (bath.liq > 0.1) return "§cSteel still in the vessel";
                if (bath.slagKg() < 100) return "§7No slag";
                int n = (int) Math.max(1, Math.round(bath.slagKg() / 2000));
                ItemStack sl = ItemMaterial.make(ItemMaterial.M.SLAG, n);
                if (!emit(sl)) return "§cSlag pot full - empty it";
                event("SLAG OFF " + f0(bath.slagKg()) + " kg (basicity " + f1(bath.basicity()) + ") -> " + n + " slag");
                bath.feo = 0; bath.cao = 0; bath.sio2 = 0; bath.liq = 0; bath.scrap = Math.max(0, bath.scrap); bath.t = 25; heatNo = "";
                return "§aSlag poured off";
            }
            case "splash": {
                if (bath.liq > 0.1 || bath.slagKg() < 500) return "§eSplash after tapping, with slag in the vessel";
                if (!upright() || lance > 30 || lanceBurnt || !lwater || !fanOn) return "§cUpright, lance below 30 %, water and fan on";
                splashT = 6; note("SLAG SPLASH with nitrogen (" + who(p) + ")"); return "§aNitrogen splashing the slag onto the lining";
            }
            case "reline": {
                if (bath.liq > 0 || bath.scrap > 0) return "§cEmpty the vessel first";
                if (lining > 60) return "§7Lining still " + f0(lining) + " %";
                if (count(bay, TileBof::isBrick) < 32) return "§eNeeds 32 brick blocks in the charge bay";
                for (int i = 0; i < 32; i++) takeOne(bay, TileBof::isBrick);
                relineT = 60; event("RELINE started (" + who(p) + ")"); return "§aBricklayers in - 60 s";
            }
            case "lchange": if (lance < 95) return "§cRaise the lance to park first"; lchangeT = 20; return "§aLance change - 20 s";
            case "park": ctl.set("s_lance", 2); return "§7Lance to park";
            case "upright": if (lance < 90) return "§cRaise the lance first"; autoUp = true; return "§7Tilting to upright";
            default:
                if (id.startsWith("grade")) { ctl.set("s_grade", id.charAt(5) - '0'); return "§eAim grade " + grade().name; }
                return null;
        }
    }

    // ---- the screen -----------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Basic Oxygen Furnace " + tag(), phase + (heatNo.isEmpty() ? "" : " " + heatNo), page, "PROCESS", "TRENDS", "CHARGE MODEL", "HEAT", "LOG");
        Heat.Grade g = grade();
        switch (page) {
            case 1 -> {
                s.pen("BATH °C", 0xFF6040, 1200, 1800, g.tapTemp(), tT.get()).pen("C % x100", 0xE0E0E0, 0, 450, g.blowEndC() * 100, scale(tC.get(), 100))
                        .pen("CO %", 0x60FF60, 0, 100, Double.NaN, tCO.get()).pen("O2 Nm3/min", 0x50C0FF, 0, 700, Double.NaN, tFlow.get()).span("last 4 min (x" + f0(dt()) + " plant time)");
                s.line(String.format(Locale.ROOT, "§7Decarburisation §f%.0f kg C/min§7, CO §f%.0f %%§7, O2 blown §f%.0f Nm3§7 (%.0f Nm3/t)", bath.decarb, 90 * bath.fracC, bath.o2, bath.o2 / Math.max(0.1, bath.liq * Heat.UNIT_T)));
                s.button("o2open", "O2 OPEN", Pg.GREEN).button("o2close", "O2 CLOSE", Pg.RED).button("sample", "SUBLANCE", Pg.BLUE);
            }
            case 2 -> {
                double hm = hotMetal.getFluidAmount() / (double) Heat.MB + bath.liq;
                s.line("§f§lSTATIC CHARGE MODEL §7aim §f" + g.name + " §7(" + g.use + ")");
                s.line(String.format(Locale.ROOT, "§7Blow-end aim C §f<= %.2f %%§7, tap temperature §f%.0f °C§7 (liquidus %.0f + 110)", g.blowEndC(), g.tapTemp(), g.liquidus()));
                if (hm < 1) s.line("§eNo hot metal in the tank or the vessel - pipe molten iron into the BOF");
                else {
                    double sc = scrapFor(hm, g);
                    s.line(String.format(Locale.ROOT, "§7With §f%.1f t§7 hot metal: charge §a%.1f t scrap§7 (%.0f %% of the charge) and §a%.0f t lime", hm * Heat.UNIT_T, sc * Heat.UNIT_T, sc / (sc + hm) * 100, limeFor(hm) / 1000));
                    s.line(String.format(Locale.ROOT, "§7Predicted end temperature with what is charged now: §f%.0f °C", trial(Math.max(0.1, bath.liq > 0 ? bath.liq : hm), bath.scrap, Math.max(bath.cao, 0), g)));
                }
                s.line(String.format(Locale.ROOT, "§7Charge bay: §f%d§7 scrap items, §f%d§7 lime, §f%d§7 FeMn, §f%d§7 FeSi, §f%d§7 Al, §f%d§7 bricks", count(bay, TileBof::isScrap), count(bay, TileBof::isLime),
                        count(bay, x -> ItemSteel.is(x, ItemSteel.M.FEMN)), count(bay, x -> ItemSteel.is(x, ItemSteel.M.FESI)), count(bay, x -> ItemSteel.is(x, ItemSteel.M.ALWIRE)), count(bay, TileBof::isBrick)));
                s.line(String.format(Locale.ROOT, "§7Tap additions: §f%d FeMn  %d FeSi  %d Al §7(set on the pulpit selectors)", tapAdd("s_tfemn"), tapAdd("s_tfesi"), tapAdd("s_tal")));
                for (int i = 0; i < Heat.GRADES.length; i++) s.button("grade" + i, Heat.GRADES[i].id, i == Math.floorMod(ctl.get("s_grade"), Heat.GRADES.length) ? Pg.GREEN : Pg.GREY);
                s.button("bay", "CHARGE BAY", Pg.BLUE).button("pot", "SLAG POT", Pg.GREY);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§fBath §7%.1f t liquid + %.1f t solid scrap  §f%.0f °C", bath.liq * Heat.UNIT_T, bath.scrap * Heat.UNIT_T, bath.t));
                s.line(String.format(Locale.ROOT, "§7(true) C §f%.3f§7 Si §f%.3f§7 Mn §f%.3f§7 P §f%.4f§7 S §f%.4f§7 O §f%.0f ppm", bath.c, bath.si, bath.mn, bath.p, bath.s, bath.o));
                s.line(smpC < 0 ? "§8No sublance result yet" : String.format(Locale.ROOT, "§aSUBLANCE: C %.3f %%  T %.0f °C", smpC, smpT));
                s.line(String.format(Locale.ROOT, "§7Slag §f%.0f kg§7: CaO %.0f SiO2 %.0f FeO %.0f, basicity §f%.2f", bath.slagKg(), bath.cao, bath.sio2, bath.feo, bath.basicity()));
                s.line(String.format(Locale.ROOT, "§7Lining §f%.1f %%§7, heats this campaign §f%d§7, lance water %.0f °C%s", lining, heats, lanceWaterT, lanceBurnt ? " §cLANCE BURNT" : ""));
                s.line("§7Ladle: §f" + Heat.brief(ladle[0]));
                if (!ladle[0].isEmpty() && Heat.full(ladle[0])) s.line("§7       " + Heat.chem(Heat.of(ladle[0])));
                s.bar("LINING", lining, 100, lining < 15 ? Pg.RED : Pg.GREEN, f0(lining) + " %");
                s.bar("SLAG", bath.slagKg(), 20000, Pg.AMBER, f0(bath.slagKg()) + " kg");
                s.button("splash", "SLAG SPLASH", Pg.BLUE).button("deslag", "SLAG OFF", Pg.AMBER).button("reline", "RELINE", Pg.GREY).button("lchange", "LANCE CHANGE", Pg.GREY);
            }
            case 4 -> logPage(s);
            default -> mimic(s);
        }
        return s.build();
    }

    static float[] scale(float[] a, float k) { float[] o = new float[a.length]; for (int i = 0; i < a.length; i++) o[i] = a[i] * k; return o; }

    void mimic(Pg s) {
        boolean bl = blowing();
        int hm = hotMetal.getFluidAmount() > 0 ? 0x803010 : 0x303840;
        s.box(2, 4, 16, 8, hm, "HOT METAL " + f1(hotMetal.getFluidAmount() / (double) Heat.MB * Heat.UNIT_T) + "T", "");
        s.box(2, 15, 16, 7, oxygen.getFluidAmount() > 0 || asu() ? 0x2050B0 : 0x303840, (asu() ? "ASU " + f0(asuO2) : "O2 TANK " + oxygen.getFluidAmount()), "");
        s.box(2, 25, 16, 7, bay.isEmpty() ? 0x303840 : 0x505860, "CHARGE BAY", "bay");
        s.box(38, 2, 16, 6, fanOn ? 0x1F8A3A : 0x505860, fanOn ? "ID FAN RUN" : "ID FAN OFF", "");
        s.box(40, 10, 12, 4, lanceBurnt ? 0xB02020 : bl ? 0x20A0C0 : 0x404850, "LANCE " + f0(lance) + "%", "");
        s.box(34, 16, 24, 20, slopping ? 0xB02020 : bl ? 0xC06010 : bath.liq > 0 ? 0x803010 : 0x303840,
                String.format(Locale.ROOT, "VESSEL %+.0f° %.0fT %.0fC", tilt, bath.liq * Heat.UNIT_T, bath.liq > 0 ? bath.t : 0), "");
        s.box(70, 26, 20, 10, ladle[0].isEmpty() ? 0x303840 : Heat.full(ladle[0]) ? 0xC06010 : 0x505860, ladle[0].isEmpty() ? "NO LADLE" : "LADLE " + f0(Heat.tonnes(ladle[0])) + "T", "");
        s.box(70, 40, 20, 7, bath.slagKg() > 0 ? 0x806020 : 0x303840, "SLAG " + f0(bath.slagKg()) + " KG", "pot");
        s.box(66, 4, 30, 8, 0x283040, "FLARE / GAS RECOVERY", "");
        s.pipe(18, 8, 34, 22, 0xFF8A2E, bath.liq > 0 && chargePos());
        s.pipe(18, 18, 46, 12, 0x30A0D0, bl);
        s.pipe(46, 8, 46, 10, 0x808080, false);
        s.pipe(54, 5, 66, 8, 0xA0A0A0, fanOn && bl);
        s.pipe(58, 30, 70, 30, 0xFF8A2E, tapping);
        s.bar("TILT", tilt + 100, 210, tapPos() ? Pg.AMBER : chargePos() ? Pg.BLUE : Pg.GREEN, String.format(Locale.ROOT, "%+.0f° (charge -45 · tap >= 85)", tilt));
        s.bar("LANCE", 100 - lance, 100, lance < 15 ? Pg.RED : lance <= 45 ? Pg.GREEN : Pg.AMBER, f0(lance) + " % (blow window 15-45)");
        s.bar("BATH", bath.liq > 0 ? bath.t : 0, 1800, bath.t > 1700 ? Pg.RED : Pg.AMBER, bath.liq > 0 ? f0(bath.t) + " °C aim " + f0(grade().tapTemp()) : "-");
        s.bar("O2", bl ? flowSel() : 0, 700, Pg.CYAN, bl ? f0(flowSel()) + " Nm3/min" : "valve closed");
        s.button("fanon", "FAN START", Pg.GREEN).button("lwater", "LANCE WATER", Pg.BLUE).button("o2open", "O2 OPEN", Pg.GREEN).button("o2close", "O2 CLOSE", Pg.RED)
                .button("chscrap", "CHG SCRAP", Pg.GREY).button("chhm", "CHG HOT METAL", Pg.AMBER).button("lime", "LIME", Pg.GREY).button("tap", "TAP", Pg.AMBER).button("tapstop", "TAP STOP", Pg.RED).button("dart", "SLAG DART", Pg.GREY);
    }

    void logPage(Pg s) { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("grade") || a.equals("bay") || a.equals("pot") || a.equals("upright")) { String r = push(a, p); controlsChanged(); return r; }
        return super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        saveBase(t);
        NBTTagCompound b = new NBTTagCompound(); bath.write(b); t.setTag("bath", b);
        t.setDouble("tilt", tilt); t.setDouble("lance", lance); t.setDouble("lwt", lanceWaterT); t.setDouble("lining", lining); t.setDouble("asu", asuO2);
        t.setBoolean("fan", fanOn); t.setBoolean("lw", lwater); t.setBoolean("lb", lanceBurnt); t.setInteger("heats", heats); t.setString("heatNo", heatNo);
        t.setDouble("smpC", smpC); t.setDouble("smpT", smpT);
    }
    @Override protected void restore(NBTTagCompound t) {
        loadBase(t);
        bath.read(t.getCompoundTag("bath"));
        tilt = t.getDouble("tilt"); lance = t.hasKey("lance") ? t.getDouble("lance") : 100; lanceWaterT = t.hasKey("lwt") ? t.getDouble("lwt") : 25; lining = t.hasKey("lining") ? t.getDouble("lining") : 100; asuO2 = t.getDouble("asu");
        fanOn = t.getBoolean("fan"); lwater = t.getBoolean("lw"); lanceBurnt = t.getBoolean("lb"); heats = t.getInteger("heats"); heatNo = t.getString("heatNo");
        smpC = t.hasKey("smpC") ? t.getDouble("smpC") : -1; smpT = t.hasKey("smpT") ? t.getDouble("smpT") : -1;
        o2open = false; tapping = false;                                  // a reload stops the blow and the tap (fail safe)
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------
    public static List<String> selftest() {
        List<String> bad = new java.util.ArrayList<>();
        Heat.Grade g = Heat.grade("S235");
        Bath b = new Bath();
        b.addHotMetal(18, HM_T); b.scrap = 5; b.lime(6000);
        double o2 = 0;
        for (int i = 0; i < 3000 && b.c > 0.05; i++) { b.blow(1, 450, 0.3); o2 += 450 / 60.0; }
        if (b.c > 0.06) bad.add("blow did not decarburise: C " + b.c);
        if (b.si > 0.02) bad.add("silicon not oxidised: " + b.si);
        if (b.t < 1550 || b.t > 1800) bad.add("blow end temperature unrealistic: " + b.t);
        double perT = o2 / ((18 + 5) * Heat.UNIT_T);
        if (perT < 35 || perT > 80) bad.add("oxygen use " + perT + " Nm3/t (real 45-60)");
        if (b.p > HM_P * 0.5) bad.add("phosphorus not removed with lime: " + b.p);
        if (b.scrap > 0.01) bad.add("scrap did not melt");
        double s1 = scrapFor(18, g), s2 = scrapFor(18, Heat.grade("R260"));
        if (s1 <= 0 || s1 > 12) bad.add("charge model scrap for S235 out of range: " + s1);
        if (Math.abs(trial(18, s1, limeFor(18), g) - g.tapTemp()) > 15 && s1 > 0 && s1 < CAP - 18) bad.add("charge model misses the tap temperature");
        if (s2 < 0) bad.add("charge model negative");
        // chemistry helpers
        NBTTagCompound h = new NBTTagCompound(); h.setInteger("mb", 24 * Heat.MB); h.setDouble("t", 1600); h.setDouble("C", 0.05); h.setDouble("O", 500);
        Heat.alloy(h, "AL", 300);
        if (h.getDouble("O") > 30) bad.add("aluminium did not deoxidise: O " + h.getDouble("O"));
        Heat.alloy(h, "FEMN", 800);
        if (h.getDouble("Mn") < 0.4 || h.getDouble("Mn") > 0.9) bad.add("FeMn recovery wrong: Mn " + h.getDouble("Mn"));
        return bad;
    }
}
