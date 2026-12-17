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
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Hot Strip Mill + coiler (batch 8 A #4): walking-beam reheating furnace (hydrogen / fuel-gas burners or induction),
 * high-pressure descaler, a reversing roughing stand R1 (5 passes 220 -> 35 mm), a six-stand finishing train F1-F6 with
 * loopers and hydraulic AGC, laminar cooling banks and the down-coiler. 12 V + 13.8 kV 3φ main drives.
 * <p>
 * Slabs from the caster go in the slab yard (input). The furnace (AUTO or CHARGE) heats up to 4 to the zone set point;
 * DISCHARGE rolls the hottest one at >= 1150 °C. The pass schedule is computed for the TARGET GAUGE: roll force per pass
 * from the flow stress (falling with temperature) x width x √(R·Δh) - a stand over its limit trips (COBBLE); the strip
 * cools pass by pass (thin strip and a slow mill lose heat fast) to the finishing temperature FDT (aim > 860 °C, below
 * Ar3 it rolls two-phase), then the laminar banks cool it to the coiling temperature CT. AGC holds the gauge (off: skid
 * marks + roll wear show as gauge error); loopers hold the inter-stand tension (off: cobbles). OUTPUT COIL makes
 * Hot-Rolled Coils; OUTPUT SHEAR cuts the strip (or a coil put back in the yard) into Reinforced Steel Plates - the part
 * every IR Extras machine and the Robotic Welding Cell is built from. Billets belong to the Rolling Mill's RAIL pass.
 * Roll change every ~400 t; descaler and laminar cooling take water (piped in).
 */
public class TileStripMill extends S8Tile {
    static final double[] GAUGE = {2.0, 2.5, 3.0, 4.0, 6.0, 8.0};
    static final double[] SPEED = {0.8, 1.0, 1.2};
    static final double[] FSET = {1200, 1250, 1280};
    static final double[] CT = {550, 600, 650};
    static final double[] LIMIT = {45, 35, 35, 35, 28, 28, 28};          // MN: R1, F1..F6
    static final String[] STAND = {"R1", "F1", "F2", "F3", "F4", "F5", "F6"};
    static final double W = 1.6, R = 0.35, TRANSFER = 35;

    final InventoryBasic yard = inv("Mill slab yard / decoiler", 9, this), out = inv("Mill coil yard", 27, this);
    final FluidTank fuel = new FluidTank(8000), water = new FluidTank(16000);
    final List<ItemStack> furnace = new ArrayList<>();
    final List<Double> fT = new ArrayList<>();
    boolean main;
    int phase, phaseT, cobbleT, rollT, coils;
    double rollTons, curUnits, curFdt, curCt, curGauge, curErr;
    ItemStack cur = ItemStack.EMPTY;
    double[] force = new double[7], loadPct = new double[7], tempAt = new double[7], hAt = new double[7];
    String curDefects = "", lastCoil = "";
    boolean curShear, curDecoil, cobbled;
    final Trend tFdt = new Trend(240), tCt = new Trend(240), tF = new Trend(240), tErr = new Trend(240);

    public TileStripMill() { super(new Supply(Elec.Level.MV13800), 0); }

    @Override public IInventory storage(int k) { return k == 0 ? yard : k == 1 ? out : null; }
    @Override protected IInventory chargeInv() { return yard; }
    @Override protected IInventory outInv() { return out; }
    @Override protected FluidTank[] tanks() { return new FluidTank[]{fuel, water}; }
    @Override protected boolean tankTakes(int i, FluidStack f) { return i == 0 ? isFuel(f) : f.getFluid() == FluidRegistry.WATER; }
    @Override protected double[] spotPx(int i) { return new double[]{8, 0, 8}; }

    static boolean isFuel(FluidStack f) {
        if (f == null) return false;
        if (f.getFluid() == ModFluids.HYDROGEN) return true;
        String n = f.getFluid().getName();
        return n.equals("hydrogen") || n.equals("naturalgas") || n.equals("natural_gas") || n.equals("gas") || n.equals("methane") || n.equals("syngas") || n.equals("fuelgas");
    }

    boolean keyOn() { return ctl.get("k_ctl") == 1; }
    boolean agc() { return ctl.get("k_agc") == 1; }
    boolean loopers() { return ctl.get("s_loop") == 1; }
    double gauge() { return GAUGE[Math.floorMod(ctl.get("s_gauge"), GAUGE.length)]; }
    double spd() { return SPEED[Math.floorMod(ctl.get("s_speed"), SPEED.length)]; }
    double fset() { return FSET[Math.floorMod(ctl.get("s_fset"), FSET.length)]; }
    double ctAim() { return CT[Math.floorMod(ctl.get("s_ct"), CT.length)]; }
    boolean induction() { return ctl.get("s_fuel") == 1; }
    boolean shear() { return ctl.get("s_out") == 1; }
    boolean descaler() { return ctl.get("s_desc") == 1; }
    boolean laminar() { return ctl.get("s_lam") == 1; }
    boolean autoFce() { return ctl.get("s_auto") == 1; }
    boolean rollCool() { return ctl.get("s_rcool") == 1; }
    boolean rolling() { return phase > 0; }

    /** one pass: entry / exit thickness (mm), entry temperature, roll force (MN) */
    public static final class Pass { public double h0, h1, t, f; }

    /** flow stress (MPa) of hot steel: falls ~exponentially with temperature, rises with strain */
    static double flow(double t, double strain) { return 140 * Math.exp(0.0028 * (1100 - t)) * Math.pow(Math.max(0.05, strain), 0.12); }
    static double force(double t, double h0, double h1) {
        double dh = Math.max(0.0001, (h0 - h1) / 1000);
        return 1.15 * flow(t, Math.log(h0 / h1)) * W * Math.sqrt(R * dh) * 1.15;
    }

    /** the pass schedule: R1 5 passes to the transfer bar, then F1..F6 to the gauge; [0..4] roughing, [5..10] finishing */
    public static Pass[] schedule(double t0, double gauge, double speedK, boolean descale) {
        Pass[] p = new Pass[11];
        double h = 220, t = t0 - (descale ? 30 : 10);
        double r = Math.pow(TRANSFER / 220, 1 / 5.0);
        for (int i = 0; i < 5; i++) { p[i] = new Pass(); p[i].h0 = h; p[i].h1 = h * r; p[i].t = t; p[i].f = force(t, p[i].h0, p[i].h1); h = p[i].h1; t -= 25; }
        t -= 40 / speedK;                                                  // the transfer bar's wait on the delay table
        double tot = Math.log(TRANSFER / gauge);
        double[] w = {0.24, 0.21, 0.18, 0.15, 0.12, 0.10};
        for (int i = 0; i < 6; i++) {
            Pass q = new Pass(); q.h0 = h; q.h1 = h * Math.exp(-tot * w[i]); q.t = t; q.f = force(t, q.h0, q.h1);
            p[5 + i] = q; h = q.h1;
            t -= (10 + 100 / Math.max(1, q.h1)) / speedK;
        }
        p[10].t = p[10].t;                                               // F6 entry
        return p;
    }
    public static double fdt(Pass[] p, double speedK) { return p[10].t - (10 + 100 / Math.max(1, p[10].h1)) / speedK; }

    @Override public String wiredName() { return "Hot strip mill " + tag(); }
    @Override protected double watts() {
        double w = 40_000 + (main ? 500_000 : 0) + (rolling() && !curDecoil ? 8_000_000 : 0);
        if (induction()) w += 4_000_000 * heatingCount();
        return w * S8Config.powerScale;
    }
    int heatingCount() { int n = 0; for (double t : fT) if (t < fset() - 5) n++; return n; }

    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · furnace %d slabs · aim %.1f mm · %d coils · rolls %.0f t%s", rolling() ? "ROLLING " + new String[]{"", "ROUGHING", "FINISHING", "COILING"}[phase] : main ? "MAIN ON" : "main off", furnace.size(), gauge(), coils, rollTons, cobbleT > 0 ? " · COBBLE" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : cobbleT > 0 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("rolling", rolling()); m.put("furnaceSlabs", furnace.size()); m.put("gaugeMm", gauge()); m.put("coils", coils); m.put("rollTons", rollTons); m.put("supply", mains.what); }

    @Override
    protected void second() {
        double dt = dt();
        boolean ok = live() && keyOn() && !estop();
        if (!ok && main) { main = false; event("MAIN DRIVES OFF - " + (estop() ? "E-STOP" : "control / supply lost")); if (rolling()) cobble("mill stopped with strip in the stands"); }
        // the furnace
        boolean fuelOk = induction() ? ok : fuel.getFluidAmount() > 0 && ok;
        for (int i = 0; i < fT.size(); i++) {
            double t = fT.get(i);
            if (fuelOk && t < fset() + 20) {
                if (!induction()) fuel.drainInternal((int) Math.ceil(0.1 * dt), true);
                t += (fset() + 30 - t) * 0.003 * dt;
            } else t -= 0.4 * dt / 8;
            fT.set(i, t);
        }
        if (autoFce() && ok) {
            if (furnace.size() < 4 && !yardSlab().isEmpty()) charge(null);
            if (!rolling() && main && cobbleT == 0 && hottest() >= 0 && fT.get(hottest()) >= 1150 && outRoom()) discharge(null);
            if (!rolling() && main && cobbleT == 0 && shear() && furnace.isEmpty()) { int c = yardCoil(); if (c >= 0) decoil(c); }
        }
        if (rollT > 0 && --rollT == 0) { rollTons = 0; event("ROLL CHANGE done - new work rolls in F1-F6"); }
        if (cobbleT > 0 && --cobbleT == 0) { cobbled = false; event("COBBLE CLEARED - mill ready"); }
        if (rolling()) rollTick(ok);
        alarms();
        tFdt.add(rolling() && phase >= 2 ? (float) curFdt : Float.NaN); tCt.add(rolling() && phase >= 3 ? (float) curCt : Float.NaN);
        double fmax = 0; for (double x : loadPct) fmax = Math.max(fmax, x); tF.add(rolling() ? (float) fmax : 0); tErr.add(rolling() && phase >= 2 ? (float) curErr : Float.NaN);
        lamps();
    }

    ItemStack yardSlab() { for (int i = 0; i < yard.getSizeInventory(); i++) if (ItemSteel.is(yard.getStackInSlot(i), ItemSteel.M.SLAB)) return yard.getStackInSlot(i); return ItemStack.EMPTY; }
    int yardCoil() { for (int i = 0; i < yard.getSizeInventory(); i++) if (ItemSteel.is(yard.getStackInSlot(i), ItemSteel.M.COIL)) return i; return -1; }
    int hottest() { int b = -1; for (int i = 0; i < fT.size(); i++) if (b < 0 || fT.get(i) > fT.get(b)) b = i; return b; }

    String charge(EntityPlayer p) {
        if (furnace.size() >= 4) return "§eFurnace full (4 slabs)";
        for (int i = 0; i < yard.getSizeInventory(); i++) {
            ItemStack s = yard.getStackInSlot(i);
            if (ItemSteel.is(s, ItemSteel.M.BILLET)) { if (p != null) return "§eBillets go to the Rolling Mill's RAIL pass, not the strip mill"; continue; }
            if (!ItemSteel.is(s, ItemSteel.M.SLAB)) continue;
            furnace.add(yard.decrStackSize(i, 1)); fT.add(25.0);
            note("SLAB CHARGED " + ItemSteel.str(furnace.get(furnace.size() - 1), "grade") + (p == null ? " (auto)" : " (" + who(p) + ")"));
            PackSounds.play(world, pos, "machine.clunk", 0.8f, 0.7f);
            return "§aSlab charged into the furnace";
        }
        return "§eNo slab in the yard";
    }

    String discharge(EntityPlayer p) {
        if (!main) return "§cMAIN DRIVES ON";
        if (rolling()) return "§eMill busy";
        if (cobbleT > 0 || cobbled) return "§cCobble - CLEAR the mill";
        int h = hottest();
        if (h < 0) return "§eFurnace empty";
        double t = fT.get(h);
        if (t < 1150) return "§cHottest slab only " + f0(t) + " °C (discharge >= 1150)";
        cur = furnace.remove(h); fT.remove(h);
        curDecoil = false; curShear = shear();
        plan(t);
        phase = 1; phaseT = 0;
        event(String.format(Locale.ROOT, "DISCHARGE %s %.0f °C -> %.1f mm, FDT %.0f (%s)", ItemSteel.str(cur, "grade"), t, gauge(), curFdt, p == null ? "auto" : who(p)));
        return "§aRolling";
    }

    void decoil(int slot) {
        cur = yard.decrStackSize(slot, 1);
        curDecoil = true; curShear = true; phase = 3; phaseT = 0; curUnits = ItemSteel.units(cur);
        java.util.Arrays.fill(loadPct, 0);
        note("DECOILER: shearing " + cur.getDisplayName());
    }

    /** compute the whole run for this slab now, play it out over the phases */
    void plan(double t0) {
        Pass[] p = schedule(t0, gauge(), spd(), descaler() && water.getFluidAmount() >= 400);
        for (int i = 0; i < 7; i++) {
            Pass q = i == 0 ? p[0] : p[4 + i];
            if (i == 0) { double fm = 0; for (int k = 0; k < 5; k++) fm = Math.max(fm, p[k].f); force[0] = fm; tempAt[0] = p[0].t; hAt[0] = p[4].h1; }
            else { force[i] = q.f * (rollTons > 400 ? 1.06 : 1); tempAt[i] = q.t; hAt[i] = q.h1; }
            loadPct[i] = force[i] / LIMIT[i] * 100;
        }
        curFdt = fdt(p, spd());
        boolean wet = water.getFluidAmount() >= 400;
        if (wet) water.drainInternal(400, true);
        int banks = !laminar() || !wet ? 0 : (int) clamp(Math.round((curFdt - ctAim()) / 38), 0, 8);
        curCt = curFdt - (banks * 38 + 25) + world.rand.nextGaussian() * (banks > 0 ? 8 : 15);
        double err = agc() ? Math.abs(world.rand.nextGaussian()) * 0.5 : 3 + Math.abs(world.rand.nextGaussian()) * 2 + Math.min(4, rollTons / 150);
        curErr = err; curGauge = gauge() * (1 + (world.rand.nextBoolean() ? 1 : -1) * err / 100);
        curUnits = ItemSteel.units(cur) * 0.975;
        List<String> def = new ArrayList<>();
        if (curFdt < 860) def.add(curFdt < 820 ? "ROLLED BELOW AR3" : "LOW FDT");
        if (Math.abs(curCt - ctAim()) > 40) def.add("CT OFF AIM");
        if (err > 2.5) def.add("GAUGE OUT OF TOLERANCE");
        if (!descaler() || !wet) def.add("ROLLED-IN SCALE");
        if (rollTons > 600 || !rollCool()) def.add("ROLL MARKS");
        String q = ItemSteel.str(cur, "q");
        int score = (q.equals("B") ? 1 : q.equals("C") ? 3 : 0) + def.size() + (def.contains("ROLLED BELOW AR3") ? 2 : 0);
        curDefects = (ItemSteel.str(cur, "defects").isEmpty() ? "" : ItemSteel.str(cur, "defects") + (def.isEmpty() ? "" : ", ")) + String.join(", ", def);
        if (!cur.hasTagCompound()) cur.setTagCompound(new net.minecraft.nbt.NBTTagCompound());   // a bare slab (creative, other mods, JEI) has no tag yet
        cur.getTagCompound().setString("q", score == 0 ? "A" : score <= 2 ? "B" : "C");
    }

    void rollTick(boolean ok) {
        if (!ok || !main) return;
        phaseT++;
        if (phase == 1) {                                          // roughing: 5 passes, R1 reversing
            put("rp", phaseT);
            if (phaseT == 1) PackSounds.play(world, pos, "machine.mill_bang", 1f, 0.6f);
            if (loadPct[0] > 100) { cobble(String.format(Locale.ROOT, "R1 OVERLOAD %.0f MN (limit %.0f) - slab too cold", force[0], LIMIT[0])); return; }
            if (phaseT >= 5) { phase = 2; phaseT = 0; }
        } else if (phase == 2) {                                   // finishing train
            for (int i = 1; i < 7; i++) if (loadPct[i] > 100) { cobble(String.format(Locale.ROOT, "%s OVERLOAD %.0f MN (limit %.0f)", STAND[i], force[i], LIMIT[i])); return; }
            if (phaseT == 1 && S8Config.cobbles) {
                double pc = 0.003 + (loopers() ? 0 : 0.15) + (spd() > 1.1 && gauge() < 2.6 && !agc() ? 0.05 : 0) + (rollTons > 600 ? 0.02 : 0);
                if (world.rand.nextDouble() < pc) { cobble(loopers() ? "strip wandered in the stands" : "LOOPERS OFF - tension lost between stands"); return; }
            }
            if (phaseT == 2) PackSounds.play(world, pos, "machine.press", 0.9f, 1.4f);
            if (phaseT >= 4) { phase = 3; phaseT = 0; }
        } else if (phase == 3) {                                   // laminar cooling + coiler / shear
            if (phaseT >= (curDecoil ? 3 : 4)) finish();
        }
    }

    void finish() {
        ItemStack prod;
        String grade = ItemSteel.str(cur, "grade"), heat = ItemSteel.str(cur, "heat");
        if (curShear) {
            int n = (int) Math.floor(curUnits + 1e-6);
            prod = new ItemStack(com.dogpound.railmap.proxy.CommonProxy.part, Math.max(1, n), 0);
            lastCoil = n + " x Reinforced Steel Plate (" + grade + ")";
        } else {
            prod = ItemSteel.product(ItemSteel.M.COIL, 1, grade, Math.round(curUnits * 100) / 100.0, ItemSteel.str(cur, "q"), heat);
            NBTTagCompound t = prod.getTagCompound();
            t.setDouble("mm", Math.round(curGauge * 100) / 100.0); t.setDouble("fdt", Math.round(curFdt)); t.setDouble("ct", Math.round(curCt)); t.setDouble("err", Math.round(curErr * 10) / 10.0);
            t.setString("defects", curDefects);
            if (cur.hasTagCompound() && cur.getTagCompound().hasKey("chem")) t.setTag("chem", cur.getTagCompound().getTag("chem"));
            lastCoil = String.format(Locale.ROOT, "COIL %s %.2f mm %.1f t Q%s FDT %.0f CT %.0f", grade, curGauge, curUnits * Heat.UNIT_T, t.getString("q"), curFdt, curCt);
        }
        if (!emit(prod)) tell("§cCoil yard full - empty it");
        if (!curDecoil) { rollTons += curUnits * Heat.UNIT_T * (rollCool() ? 1 : 2); coils++; }
        event((curDecoil ? "SHEARED " : "ROLLED ") + lastCoil + (curDefects.isEmpty() ? "" : " [" + curDefects + "]"));
        cur = ItemStack.EMPTY; phase = 0; phaseT = 0;
        java.util.Arrays.fill(loadPct, 0);
    }

    void cobble(String why) {
        double u = cur.isEmpty() ? 0 : curDecoil ? 0 : ItemSteel.units(cur);
        for (int i = 0; i < Math.max(1, Math.round(u * 0.6)); i++) emit(ItemMaterial.make(ItemMaterial.M.SCRAP, 1));
        cur = ItemStack.EMPTY; phase = 0; phaseT = 0; cobbled = true; cobbleT = 0;
        java.util.Arrays.fill(loadPct, 0);
        trip("cobble", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "HOT STRIP MILL " + tag() + " COBBLE: " + why + " - strip wrecked, CLEAR the mill");
        PackSounds.play(world, pos, "machine.explosion", 0.9f, 1.4f);
    }

    void alarms() {
        alarm("wear", rollTons > 400, AlarmManager.Cat.MACHINE, rollTons > 600 ? AlarmManager.Sev.MAJOR : AlarmManager.Sev.MINOR, "HOT STRIP MILL " + tag() + " work rolls " + f0(rollTons) + " t - ROLL CHANGE");
        alarm("fuel", !induction() && !furnace.isEmpty() && fuel.getFluidAmount() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HOT STRIP MILL " + tag() + " reheating furnace out of fuel gas - pipe hydrogen in or switch to INDUCTION");
        alarm("water", (descaler() || laminar()) && water.getFluidAmount() < 400, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HOT STRIP MILL " + tag() + " no water for descaler / laminar cooling");
        alarm("cob", cobbled, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "HOT STRIP MILL " + tag() + " cobble in the mill - CLEAR");
    }

    void lamps() {
        boolean on = live();
        put("main", on && main); put("furn", on && heatingCount() > 0); put("rdy", on && hottest() >= 0 && fT.get(hottest()) >= 1150);
        for (int i = 0; i < 7; i++) {
            boolean act = rolling() && (i == 0 ? phase == 1 : phase == 2);
            put("st" + i, on && act);
            put("g_" + STAND[i].toLowerCase(Locale.ROOT), on && rolling() && !curDecoil ? (int) Math.round(loadPct[i]) : 0);
        }
        put("loop", on && loopers()); put("agc", on && agc()); put("desc", on && descaler() && water.getFluidAmount() >= 400); put("lam", on && laminar() && water.getFluidAmount() >= 400); put("coil", on && phase == 3);
        put("cob", on && cobbled); put("ovl", on && rolling() && max(loadPct) > 90); put("fdtl", on && rolling() && curFdt < 860); put("wear", on && rollTons > 400); put("fuel", on && (induction() || fuel.getFluidAmount() > 0)); put("wat", on && water.getFluidAmount() >= 400);
        put("rchg", on && rollT > 0); put("esd", estop());
        put("g_fdt", (int) Math.round(rolling() ? curFdt : 0)); put("g_ct", (int) Math.round(rolling() && phase >= 3 ? curCt : 0)); put("g_spd", (int) Math.round(rolling() ? spd() * 10 * 100 / 12 : 0));
        put("g_furn", (int) Math.round(fT.isEmpty() ? 25 : fT.get(hottest())));
        text("d_furn", fT.isEmpty() ? "----" : f0(fT.get(hottest()))); text("d_gauge", rolling() && phase >= 2 ? String.format(Locale.ROOT, "%.2f", curGauge) : "-.--"); text("d_fdt", rolling() ? f0(curFdt) : "---");
        text("d_ct", rolling() && phase >= 3 ? f0(curCt) : "---"); text("d_err", rolling() && phase >= 2 ? f1(curErr) : "-.-"); text("d_speed", f1(spd() * 10)); text("d_tons", f0(rollTons)); text("d_coils", String.valueOf(coils));
        text("d_grade", cur.isEmpty() ? "-" : ItemSteel.str(cur, "grade")); text("d_aim", f1(gauge()));
        text("line", cobbled ? "COBBLE - CLEAR" : rollT > 0 ? "ROLL CHANGE" : rolling() ? new String[]{"", "ROUGHING R1", "FINISHING F1-F6", curDecoil ? "SHEARING" : "COILING"}[phase] : lastCoil.isEmpty() ? "READY" : lastCoil);
        put("mph", phase); put("mpt", phaseT); put("nfce", furnace.size()); put("shr", curShear ? 1 : 0);
    }

    static double max(double[] a) { double m = 0; for (double x : a) m = Math.max(m, x); return m; }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (estop()) { if (rolling()) cobble("E-STOP with strip in the mill"); main = false; event("E-STOP (" + who(p) + ")"); } return estop() ? "§c§lMILL E-STOP" : "§aE-stop released"; }
        if ((id.equals("s_gauge") || id.equals("s_out")) && rolling()) return "§eChange it between pieces";
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (!keyOn() && !id.equals("yard") && !id.equals("cyard")) return "§eTurn the CONTROL key ON";
        switch (id) {
            case "yard": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "cyard": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE + 1, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "mainon": if (estop()) return "§cE-stop in"; if (!main) { main = true; event("MAIN DRIVES ON (" + who(p) + ")"); PackSounds.play(world, pos, "grid.motor_start", 1f, 0.6f); } return "§aMain drives running";
            case "mainoff": if (rolling()) return "§cStrip in the mill"; main = false; return "§7Main drives off";
            case "charge": return charge(p);
            case "discharge": return discharge(p);
            case "shear": {
                if (!main) return "§cMAIN DRIVES ON"; if (rolling()) return "§eMill busy"; if (!shear()) return "§eSet OUTPUT to SHEAR";
                int c = yardCoil(); if (c < 0) return "§eNo coil in the yard"; decoil(c); return "§aDecoiling + shearing";
            }
            case "rollchg": if (rolling()) return "§cMill busy"; rollT = 30; return "§aRoll change - 30 s";
            case "clear": if (!cobbled) return "§7No cobble"; cobbleT = 40; return "§aCutting the cobble out - 40 s";
            default: return null;
        }
    }

    // ---- the screen ----------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Hot Strip Mill " + tag(), (main ? "§aMAIN ON" : "§7MAIN OFF") + " aim " + f1(gauge()) + " mm" + (shear() ? " SHEAR" : " COIL"), page, "PROCESS", "TRENDS", "PASS SCHEDULE", "FURNACE", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("FDT °C", 0xFF6040, 700, 1000, 880, tFdt.get()).pen("CT °C", 0x60FF60, 400, 800, ctAim(), tCt.get()).pen("MAX LOAD %", 0xFFE040, 0, 120, 100, tF.get()).pen("GAUGE ERR %", 0x50C0FF, 0, 10, 1, tErr.get()).span("last 4 min");
                s.line("§7Last: §f" + (lastCoil.isEmpty() ? "-" : lastCoil));
            }
            case 2 -> {
                double t0 = fT.isEmpty() ? fset() : Math.max(1150, fT.get(hottest()));
                Pass[] ps = schedule(t0, gauge(), spd(), descaler());
                s.line(String.format(Locale.ROOT, "§f§lPASS SCHEDULE §7slab 220 x 1600 mm at %.0f °C -> §f%.1f mm§7, speed x%.1f", t0, gauge(), spd()));
                for (int i = 0; i < ps.length; i++) {
                    Pass q = ps[i]; double lim = i < 5 ? LIMIT[0] : LIMIT[i - 4];
                    s.line(String.format(Locale.ROOT, "§7%-5s %6.1f -> %6.1f mm  %4.0f °C  §f%5.1f MN§7 / %.0f  %s", i < 5 ? "R1." + (i + 1) : STAND[i - 4], q.h0, q.h1, q.t, q.f, lim, q.f > lim ? "§cOVER" : q.f > lim * 0.9 ? "§eHIGH" : "§aok"));
                }
                s.line(String.format(Locale.ROOT, "§7Predicted FDT §f%.0f °C§7 (aim > 860) · CT aim %.0f °C", fdt(ps, spd()), ctAim()));
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Zone set point §f%.0f °C§7 · fuel %s §7· %d slabs in", fset(), induction() ? "§fINDUCTION (" + f0(4 * S8Config.powerScale) + " MW a slab)" : "§fGAS " + fuel.getFluidAmount() + " mB " + (fuel.getFluid() == null ? "" : fuel.getFluid().getLocalizedName()), furnace.size()));
                for (int i = 0; i < furnace.size(); i++) s.bar("SLAB " + (i + 1), fT.get(i), 1300, fT.get(i) >= 1150 ? Pg.GREEN : Pg.AMBER, f0(fT.get(i)) + " °C " + ItemSteel.str(furnace.get(i), "grade") + " " + ItemSteel.str(furnace.get(i), "q"));
                s.line(String.format(Locale.ROOT, "§7Water %d mB · work rolls §f%.0f t§7 since change · %d coils", water.getFluidAmount(), rollTons, coils));
                s.button("charge", "CHARGE", Pg.BLUE).button("discharge", "DISCHARGE", Pg.AMBER).button("rollchg", "ROLL CHANGE", Pg.GREY).button("yard", "SLAB YARD", Pg.GREY).button("cyard", "COIL YARD", Pg.GREY);
            }
            case 4 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> mimic(s);
        }
        return s.build();
    }

    void mimic(Pg s) {
        s.box(1, 6, 14, 14, heatingCount() > 0 ? 0xC06010 : furnace.isEmpty() ? 0x303840 : 0x806020, "FCE " + furnace.size() + " " + (fT.isEmpty() ? "" : f0(fT.get(hottest())) + "C"), "");
        s.box(17, 9, 6, 8, descaler() ? 0x20A0C0 : 0x404850, "DSC", "");
        for (int i = 0; i < 7; i++) {
            double x = i == 0 ? 25 : 35 + (i - 1) * 7;
            boolean act = rolling() && !curDecoil && (i == 0 ? phase == 1 : phase == 2);
            s.box(x, 6, 6, 14, cobbled ? 0xB02020 : loadPct[i] > 100 ? 0xB02020 : act ? 0xC08010 : 0x505860, STAND[i], "");
        }
        s.box(78, 9, 10, 8, laminar() ? 0x2060E0 : 0x404850, "LAM", "");
        s.box(89, 6, 10, 14, phase == 3 ? 0xC06010 : 0x505860, curShear ? "SHEAR" : "COILER", "");
        s.pipe(15, 13, 25, 13, 0xFF8A2E, phase == 1);
        s.pipe(31, 13, 35, 13, 0xFF8A2E, phase == 2);
        s.pipe(76, 13, 89, 13, 0xFF8A2E, phase >= 2);
        for (int i = 0; i < 7; i++) s.bar(STAND[i], rolling() ? loadPct[i] : 0, 120, loadPct[i] > 100 ? Pg.RED : loadPct[i] > 90 ? Pg.AMBER : Pg.GREEN, rolling() ? String.format(Locale.ROOT, "%.1f MN %.0f %% · %.1f mm · %.0f °C", force[i], loadPct[i], hAt[i], tempAt[i]) : "-");
        s.line(String.format(Locale.ROOT, "§7FDT §f%s§7  CT §f%s§7  gauge §f%s§7 (aim %.1f, AGC %s)", rolling() ? f0(curFdt) : "-", rolling() && phase >= 3 ? f0(curCt) : "-", rolling() && phase >= 2 ? String.format(Locale.ROOT, "%.2f", curGauge) : "-", gauge(), agc() ? "§aON§7" : "§cOFF§7"));
        s.button("mainon", "MAIN ON", Pg.GREEN).button("mainoff", "MAIN OFF", Pg.GREY).button("charge", "CHARGE", Pg.BLUE).button("discharge", "DISCHARGE", Pg.AMBER).button("shear", "DECOIL+SHEAR", Pg.GREY).button("clear", "CLEAR COBBLE", Pg.RED);
    }

    @Override public void dropAll() {
        super.dropAll();
        for (ItemStack s : furnace) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, s);
        furnace.clear(); fT.clear();
    }

    @Override protected void store(NBTTagCompound t) {
        saveBase(t);
        NBTTagList l = new NBTTagList();
        for (int i = 0; i < furnace.size(); i++) { NBTTagCompound c = furnace.get(i).writeToNBT(new NBTTagCompound()); c.setDouble("fT", fT.get(i)); l.appendTag(c); }
        t.setTag("fce", l); t.setDouble("rollTons", rollTons); t.setInteger("coils", coils); t.setBoolean("cobbled", cobbled); t.setString("lastCoil", lastCoil);
        if (!cur.isEmpty()) t.setTag("cur", cur.writeToNBT(new NBTTagCompound()));
    }
    @Override protected void restore(NBTTagCompound t) {
        loadBase(t);
        furnace.clear(); fT.clear();
        NBTTagList l = t.getTagList("fce", 10);
        for (int i = 0; i < l.tagCount(); i++) { NBTTagCompound c = l.getCompoundTagAt(i); furnace.add(new ItemStack(c)); fT.add(c.getDouble("fT")); }
        rollTons = t.getDouble("rollTons"); coils = t.getInteger("coils"); cobbled = t.getBoolean("cobbled"); lastCoil = t.getString("lastCoil");
        if (t.hasKey("cur")) { ItemStack c = new ItemStack(t.getCompoundTag("cur")); if (!c.isEmpty()) { yardBack(c); } }
        main = false; phase = 0;                                                // a reload stops the mill; the piece goes back to the yard
    }
    void yardBack(ItemStack c) { for (int i = 0; i < yard.getSizeInventory(); i++) if (yard.getStackInSlot(i).isEmpty()) { yard.setInventorySlotContents(i, c); return; } }

    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        Pass[] p = schedule(1250, 3.0, 1.0, true);
        if (Math.abs(p[4].h1 - TRANSFER) > 0.01) bad.add("roughing does not end at the transfer bar: " + p[4].h1);
        if (Math.abs(p[10].h1 - 3.0) > 0.01) bad.add("finishing does not reach the gauge: " + p[10].h1);
        double f1 = p[5].f;
        if (f1 < 10 || f1 > 35) bad.add("F1 roll force " + f1 + " MN (real 15-30)");
        double fdt = fdt(p, 1.0);
        if (fdt < 820 || fdt > 950) bad.add("FDT for 3 mm from 1250 °C: " + fdt + " (real 860-900)");
        if (fdt(schedule(1250, 2.0, 0.8, true), 0.8) >= fdt) bad.add("thin + slow should finish colder");
        if (force(900, 30, 20) <= force(1100, 30, 20)) bad.add("colder steel must need more force");
        if (schedule(1100, 2.0, 0.8, true)[5].f <= p[5].f) bad.add("a cold slab must load F1 more");
        return bad;
    }
}
