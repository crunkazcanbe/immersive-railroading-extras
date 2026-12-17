package com.dogpound.railmap.track9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.qm8.Cert;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.steel8.Heat;
import com.dogpound.railmap.steel8.ItemSteel;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.ItemHandlerHelper;

import java.util.*;

/**
 * Turnout Shop (batch 9 #3): switches and crossings.
 * <ul>
 *   <li>FROG FOUNDRY: a 2.5 t induction furnace melts steel (100 kg a piece) with high-carbon ferro-manganese (400 kg:
 *   80 % Mn, 6.5 % C) into Hadfield manganese steel - C 1.0-1.4 %, Mn 11-14 %, Mn/C ≥ 10 (ASTM A128). Trim with coke
 *   (10 kg C) or manganese (25 kg). ANALYSE, POUR the crossing for the turnout TYPE (450 / 600 / 750 kg) at liquidus +
 *   50..100 °C, cool, shake out.</li>
 *   <li>HEAT TREATMENT: solution anneal (≥ 1040 °C, ≥ 60 min hold), open the DOOR and QUENCH into water inside 30 s, the
 *   water under 40 °C - otherwise grain-boundary carbides make it brittle. Explosive depth hardening (EDH) 0-3 shots
 *   (≈ 210 + 60 HB a shot; 3 shots can crack it).</li>
 *   <li>BLADE PLANER: planes a certified rail to the 40 mm switch toe taper: cutting force F = kc·d·f (kc = 1800 + 3·HB
 *   N/mm², tool limit 15 kN), finish Ra = f² / 32r (≤ 12.5 µm), tool wear.</li>
 *   <li>LAYOUT BED: bearers (irTie - our concrete sleepers or creosoted timber) + clips, then stock / closure / check
 *   rails, two blades and the frog. MEASURE gauge (1435 ± 2 mm), check-rail flangeway (42 ± 1 mm, shims) and toe gap
 *   (0-1 mm, stretcher shims), THROW test with the test point machine (≤ 3.5 kN, closes both ways) and CERTIFY the
 *   turnout panel.</li>
 * </ul>
 * 12 V + 480 V 3φ (induction furnace up to 2 MW, HT furnace, planer, overhead crane).
 */
public class TileTurnoutShop extends Shape8Tile {
    static final String[] TYPE = {"1:9", "1:12", "1:15"};
    static final int[] FROG_KG = {450, 600, 750}, RAILS = {6, 8, 10}, BEARERS = {10, 14, 18}, CLIPS = {3, 4, 5}, KMH = {40, 50, 60};
    static final int[] IFKW = {500, 1000, 1500, 2000}, ANN = {1000, 1040, 1070, 1100}, HOLD = {30, 60, 90, 120}, SHOTS = {0, 1, 2, 3}, DEPTH = {2, 3, 4, 5}, GAUGE_ADJ = {-2, -1, 0, 1, 2};
    static final double[] FEED = {0.5, 0.8, 1.2};
    static final double IF_CAP = 2500, STEEL_KG = 100, FEMN_KG = 400, TOOL_MAX = 15, TOE_DEPTH = 40, RA_MAX = 12.5, THROW_MAX = 3.5;

    // ---- saved -----------------------------------------------------------------------------------------------------------
    double solid, liquid, ifT = 25, cKg, mnKg, water = 20;
    boolean analysed;
    /** cast frogs cooling in their moulds: type, pour °C, cooled s, C %, Mn % */
    final List<double[]> moulds = new ArrayList<>();
    /** as-cast frogs waiting for heat treatment: type, pour °C, C %, Mn % */
    final List<double[]> asCast = new ArrayList<>();
    /** the frog in the HT furnace: type, pour °C, C %, Mn %, hold s, peak °C (empty = none) */
    double[] ht = null;
    double htT = 25, doorS = -1;
    /** quenched, waiting for EDH: type, pour °C, C %, Mn %, hold min, anneal °C, quench delay s, water °C */
    double[] quenched = null;
    ItemStack planing = ItemStack.EMPTY;
    double planT, planF, tool;
    int frogs, blades, panels, scrapped;
    // layout bed
    int bedSt, bedType;
    double e1, e2, e3, measured = Double.NaN, thrown = Double.NaN, lastThrow;
    boolean lubed;
    String bedRec = "", bedGrade = "";
    final List<String> results = new ArrayList<>();
    // ---- live ------------------------------------------------------------------------------------------------------------
    final Trend tIf = new Trend(240), tHt = new Trend(240), tWater = new Trend(240), tPlan = new Trend(240);

    public TileTurnoutShop() {
        super(new Supply(Elec.Level.AC480), new String[]{"Melt charge (steel, ferro-manganese, coke, manganese, sand)", "Rail + component rack (rail, blades, frogs)", "Bearers + fittings (sleepers, rail clips)", "Finished (frogs, blades, turnout panels)"},
                new int[]{27, 18, 18, 27}, new boolean[]{true, true, true});
        for (String[] d : new String[][]{{"s_type", "1"}, {"s_ifkw", "2"}, {"s_ann", "2"}, {"s_hold", "1"}, {"s_edh", "2"}, {"s_depth", "2"}, {"s_feed", "1"}, {"s_chk", "2"}, {"s_toe", "0"}, {"s_gauge", "2"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) {
        return switch (k) {
            case 0 -> steelCharge(s) || femn(s) || coke(s) || mn(s) || ore(s, "sand");
            case 1 -> rail(s) || ItemTrack9.is(s, ItemTrack9.Prod.SWITCH_BLADE) || ItemTrack9.is(s, ItemTrack9.Prod.MN_FROG);
            case 2 -> ore(s, "irTie") || clip(s);
            default -> false;
        };
    }

    static boolean steelCharge(ItemStack s) { return steel(s) || scrap(s); }
    static boolean femn(ItemStack s) { return ItemSteel.is(s, ItemSteel.M.FEMN) || ore(s, "ingotFerromanganese", "dustFerromanganese"); }
    static boolean mn(ItemStack s) { return ore(s, "ingotManganese", "dustManganese"); }
    static boolean rail(ItemStack s) { return !s.isEmpty() && !Cert.rejected(s) && (s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.RAIL || s.getItem() instanceof ItemSpare && s.getMetadata() == ItemSpare.Spare.RAIL.ordinal() || ore(s, "irRail")); }
    static boolean clip(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.CLIPS || ore(s, "railClip"); }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int type() { return ix("s_type", 3); }
    int ifkw() { return IFKW[ix("s_ifkw", 4)]; }
    int ann() { return ANN[ix("s_ann", 4)]; }
    int hold() { return HOLD[ix("s_hold", 4)]; }
    int shots() { return SHOTS[ix("s_edh", 4)]; }
    int depth() { return DEPTH[ix("s_depth", 4)]; }
    double feed() { return FEED[ix("s_feed", 3)]; }
    int chk() { return ix("s_chk", 5); }
    int toe() { return ix("s_toe", 5); }
    int gaugeAdj() { return GAUGE_ADJ[ix("s_gauge", 5)]; }
    boolean ok() { return live() && !estop() && !dcsEsd; }
    boolean ifOn() { return ctl.get("k_if") == 1 && ok(); }
    boolean htOn() { return ctl.get("k_ht") == 1 && ok(); }
    boolean coolOn() { return ctl.get("k_cool") == 1 && ok(); }
    boolean planOn() { return ctl.get("k_plan") == 1 && ok(); }
    boolean auto() { return ctl.get("k_auto") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    double kg() { return solid + liquid; }
    double cPct() { return kg() <= 0 ? 0 : cKg / kg() * 100; }
    double mnPct() { return kg() <= 0 ? 0 : mnKg / kg() * 100; }

    // ---- metallurgy + machining (static: the self-test runs them) ---------------------------------------------------------
    static boolean hadfield(double c, double mn) { return c >= 1.0 && c <= 1.4 && mn >= 11 && mn <= 14 && mn / c >= 10; }
    static double liquidus(double c, double mn) { return Heat.liquidus(c, 0.6, mn, 0.04, 0.01); }
    static double[] pourWindow(double c, double mn) { double l = liquidus(c, mn); return new double[]{l + 50, l + 100}; }
    /** why the anneal + quench leaves carbides on the grain boundaries ("" = clean austenite) */
    static String carbides(double annealC, double holdMin, double delayS, double waterC) {
        if (annealC < 1040) return String.format(Locale.ROOT, "anneal %.0f °C under 1040", annealC);
        if (holdMin < 60) return String.format(Locale.ROOT, "hold %.0f min under 60", holdMin);
        if (delayS > 30) return String.format(Locale.ROOT, "quench delay %.0f s over 30", delayS);
        if (waterC > 40) return String.format(Locale.ROOT, "quench water %.0f °C over 40", waterC);
        return "";
    }
    static double edhHb(int shots) { return 210 + 60 * shots; }
    /** planer cutting force (kN) at depth d mm, feed f mm, into rail of hb */
    static double cutForce(double d, double f, double hb) { return (1800 + 3 * hb) * d * f / 1000; }
    /** surface roughness Ra (µm) at feed f, 2 mm nose radius */
    static double ra(double f) { return f * f / (32 * 2.0) * 1000; }
    /** planing time (plant s) for the 40 mm toe at d, f */
    static double planTime(double d, double f) { return Math.ceil(TOE_DEPTH / d) * (70 / f) * 0.6; }
    static double flangeway(double e2, int chk) { return 42 + e2 + (chk - 2) * 1.0; }
    static double toeGap(double e3, int toe) { return e3 - toe * 0.6; }
    static double throwForce(boolean lubed, double gap) { return 2.2 + (lubed ? 0 : 1.0) + (gap < 0 ? 2 - gap * 2 : 0); }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 15_000;
        if (ifOn() && kg() > 0) w += ifkw() * 1000.0;
        if (htOn()) w += ht != null ? 180_000 : 40_000;
        if (coolOn()) w += 15_000;
        if (planOn() && !planing.isEmpty()) w += 55_000;
        return w;
    }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        double dt = Track9Config.shopSpeedup;
        // ---- induction furnace ----
        if (ifOn() && kg() > 0) {
            if (solid > 0) { double m = Math.min(solid, ifkw() / 0.6 / 3600 * dt); solid -= m; liquid += m; ifT = Math.max(ifT, liquidus(cPct(), mnPct())); }
            else ifT += ifkw() * dt / (liquid * 0.82) * 0.9;
        } else if (liquid > 0) ifT -= 0.3 * dt;
        if (kg() <= 0) ifT += (25 - ifT) * 0.02;
        if (liquid > 0 && !ifOn() && ifT < liquidus(cPct(), mnPct()) - 30) { solid += liquid; liquid = 0; event("THE MELT FROZE in the induction furnace - power it back up"); }
        // ---- moulds cooling ----
        for (double[] m : moulds) m[2] += dt;
        // ---- HT furnace ----
        double target = htOn() ? ann() + 10 : 25;
        if (doorS >= 0) { doorS += Math.min(dt, 5);                       // the crane transfer is not time-compressed (an operator's job)
            target = Math.min(target, 600); }
        htT += (target - htT) * (1 - Math.exp(-dt / (htOn() ? 900.0 : 3000.0)));
        if (ht != null) { if (htT >= ann() - 15 && doorS < 0) ht[4] += dt; ht[5] = Math.max(ht[5], htT); }
        // ---- quench water ----
        water += (20 - water) * (1 - Math.exp(-dt / (coolOn() ? 120.0 : 4000.0)));
        // ---- planer ----
        if (!planing.isEmpty() && planOn() && planT > 0) { planT -= dt; tool += planF / 10 * dt / 4000; if (planT <= 0) planDone(); }
        if (auto() && on) autoStep();
        if (ctl.get("k_eject") == 1 && on) eject();
        tIf.add((float) (kg() > 0 ? ifT : Float.NaN)); tHt.add((float) htT); tWater.add((float) water); tPlan.add((float) (planing.isEmpty() ? 0 : planF));
        alarms(on);
        panel(on);
        if (ifOn() && kg() > 0 && world.getTotalWorldTime() % 60 < 20) PackSounds.play(world, pos, "machine.arc_furnace", 0.3f, 1.4f);
        if (!planing.isEmpty() && planOn() && world.getTotalWorldTime() % 40 < 20) PackSounds.play(world, pos, "machine.lathe", 0.4f, 0.6f);
    }

    // ---- frog foundry ----------------------------------------------------------------------------------------------------
    String charge(EntityPlayer p) {
        int n = 0;
        while (n < 5 && kg() + STEEL_KG <= IF_CAP && !take(0, TileTurnoutShop::steelCharge, 1).isEmpty()) { solid += STEEL_KG; cKg += STEEL_KG * 0.002; mnKg += STEEL_KG * 0.006; n++; }
        if (n == 0) return kg() + STEEL_KG > IF_CAP ? "§eThe furnace is full (2.5 t)" : "§cNo steel scrap / steel in the melt bin";
        analysed = false;
        PackSounds.play(world, pos, "machine.clunk", 0.6f, 0.9f);
        return String.format(Locale.ROOT, "§aCharged %d x 100 kg of steel (%.0f kg in the furnace)", n, kg());
    }

    String alloy(String what, EntityPlayer p) {
        if (kg() <= 0) return "§cCharge steel first";
        switch (what) {
            case "alloy" -> { if (kg() + FEMN_KG > IF_CAP + 200) return "§eNo room for 400 kg of ferro-manganese"; if (take(0, TileTurnoutShop::femn, 1).isEmpty()) return "§cNo ferro-manganese (the steelworks ladle furnace uses it too)"; solid += FEMN_KG; mnKg += FEMN_KG * 0.80; cKg += FEMN_KG * 0.065; }
            case "recarb" -> { if (take(0, Shape8Tile::coke, 1).isEmpty()) return "§cNo coke"; cKg += 10; }
            default -> { if (take(0, TileTurnoutShop::mn, 1).isEmpty()) return "§cNo manganese ingot / dust"; mnKg += 25; solid += 25; }
        }
        analysed = false;
        return String.format(Locale.ROOT, "§aAdded - charge now %.0f kg (analyse once molten)", kg());
    }

    String analyse(EntityPlayer p) {
        if (liquid < 100 || solid > 0) return "§cThe spectrometer needs a molten, fully melted bath";
        analysed = true;
        double c = cPct(), m = mnPct();
        double[] w = pourWindow(c, m);
        return String.format(Locale.ROOT, "%sC %.2f %% Mn %.1f %% Mn/C %.1f §7- %s · pour %.0f-%.0f °C", hadfield(c, m) ? "§a" : "§c", c, m, m / Math.max(0.01, c), hadfield(c, m) ? "Hadfield in spec" : "OFF SPEC (C 1.0-1.4, Mn 11-14, Mn/C ≥ 10)", w[0], w[1]);
    }

    String pour(EntityPlayer p) {
        int t = type();
        if (liquid < FROG_KG[t] || solid > 0) return "§cNeed " + FROG_KG[t] + " kg molten (have " + f0(liquid) + ", solid " + f0(solid) + ")";
        if (moulds.size() >= 3) return "§cThree moulds cooling - shake one out";
        if (count(0, s -> ore(s, "sand")) < 4) return "§cA frog mould takes 4 sand (melt bin)";
        take(0, s -> ore(s, "sand"), 4);
        double c = cPct(), m = mnPct();
        double f = FROG_KG[t] / liquid;
        cKg -= cKg * f; mnKg -= mnKg * f; liquid -= FROG_KG[t];
        moulds.add(new double[]{t, ifT, 0, c, m});
        event(String.format(Locale.ROOT, "POURED %s frog: %.0f °C, C %.2f Mn %.1f (%s)", TYPE[t], ifT, c, m, who(p)));
        PackSounds.play(world, pos, "machine.bubbles", 0.8f, 0.6f);
        if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.LAVA, pos.getX() + 0.8, pos.getY() + 0.6, pos.getZ() + 0.5, 6, 0.2, 0.1, 0.1, 0.0);
        return String.format(Locale.ROOT, "§aPoured the %s crossing at %.0f °C", TYPE[t], ifT);
    }

    String shake(EntityPlayer p) {
        if (moulds.isEmpty()) return "§cNo mould";
        if (asCast.size() >= 4) return "§cThe HT queue is full";
        double[] m = moulds.get(0);
        if (m[2] < 1800) return String.format(Locale.ROOT, "§cStill cooling: %.0f of 30 plant-min", m[2] / 60);
        moulds.remove(0);
        asCast.add(new double[]{m[0], m[1], m[3], m[4]});
        PackSounds.play(world, pos, "machine.crusher", 0.5f, 1.1f);
        return "§aShaken out - fettle and load it into the HT furnace";
    }

    String htLoad(EntityPlayer p) {
        if (ht != null) return "§eThe HT furnace is occupied";
        if (asCast.isEmpty()) return "§cNo as-cast frog waiting";
        double[] a = asCast.remove(0);
        ht = new double[]{a[0], a[1], a[2], a[3], 0, htT};
        doorS = -1;
        return "§aFrog in the HT furnace - " + ann() + " °C, hold " + hold() + " min";
    }

    String door(EntityPlayer p) {
        if (ht == null) return "§cThe HT furnace is empty";
        if (doorS >= 0) return "§eThe door is open - QUENCH";
        doorS = 0;
        PackSounds.play(world, pos, "machine.door_open", 0.6f, 0.8f);
        return "§6Door open - the crane has the frog: QUENCH now (30 s)";
    }

    String quench(EntityPlayer p) {
        if (ht == null || doorS < 0) return "§cOpen the HT furnace DOOR first";
        double delay = doorS;
        quenched = new double[]{ht[0], ht[1], ht[2], ht[3], ht[4] / 60, ht[5], delay, water};
        water += 15;
        ht = null; doorS = -1;
        event(String.format(Locale.ROOT, "QUENCHED frog: annealed %.0f °C %.0f min, transfer %.0f s, water %.0f °C", quenched[5], quenched[4], delay, quenched[7]));
        PackSounds.play(world, pos, "machine.bubbles", 1f, 0.5f);
        if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.CLOUD, pos.getX() + 0.2, pos.getY() + 0.8, pos.getZ() + 0.5, 20, 0.3, 0.2, 0.3, 0.02);
        return String.format(Locale.ROOT, "§aQuenched after %.0f s transfer", delay);
    }

    String edh(EntityPlayer p) {
        if (quenched == null) return "§cNo quenched frog";
        if (!room(ItemTrack9.make(ItemTrack9.Prod.MN_FROG, 1))) return "§cNo room for the frog";
        double[] q = quenched;
        int t = (int) q[0], n = shots();
        String carb = carbides(q[5], q[4], q[6], q[7]);
        double[] w = pourWindow(q[2], q[3]);
        double hb = edhHb(n) + world.rand.nextGaussian() * 8;
        String why = !hadfield(q[2], q[3]) ? String.format(Locale.ROOT, "chemistry C %.2f Mn %.1f", q[2], q[3])
                : q[1] < w[0] ? String.format(Locale.ROOT, "misrun (poured %.0f °C)", q[1])
                : q[1] > w[1] && world.rand.nextDouble() < (q[1] - w[1]) / 40 ? "hot tear (poured too hot)"
                : !carb.isEmpty() ? "carbide embrittlement: " + carb
                : n == 3 && world.rand.nextDouble() < 0.1 ? "EDH crack" : "";
        quenched = null;
        if (n > 0) PackSounds.play(world, pos, "machine.explosion", 0.5f + 0.15f * n, 1.2f);
        if (!why.isEmpty()) {
            scrapped++; give(scrapOut(FROG_KG[t] / 100));
            addResult("§c" + TYPE[t] + " FROG REJECTED §7- " + why);
            return "§cFrog rejected: " + why;
        }
        frogs++;
        String grade = "Mn13" + (hb >= 320 ? " EDH" : " AQ");
        ItemStack s = ItemTrack9.make(ItemTrack9.Prod.MN_FROG, 1, grade, String.format(Locale.ROOT, "%s crossing · C %.2f Mn %.1f %% · poured %.0f °C\nannealed %.0f °C %.0f min · quench %.0f s %.0f °C · %d EDH shots %.0f HBW · Turnout shop %s", TYPE[t], q[2], q[3], q[1], q[5], q[4], q[6], q[7], n, hb, tag()));
        s.getTagCompound().setInteger("t9type", t);
        toRack(s);
        addResult(String.format(Locale.ROOT, "§a%s FROG %s §7- %.0f HBW", TYPE[t], grade, hb));
        event(results.get(0).replaceAll("§.", ""));
        return "§aFrog finished: " + grade;
    }

    /** a component into the rail rack (where the layout bed takes it from), else the finished bin */
    void toRack(ItemStack s) {
        InventoryBasic r = stores[1];
        ItemStack left = ItemHandlerHelper.insertItemStacked(new net.minecraftforge.items.wrapper.InvWrapper(r), s, false);
        if (!left.isEmpty() && !give(left)) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, left);
    }

    // ---- planer ----------------------------------------------------------------------------------------------------------
    String plane(EntityPlayer p) {
        if (!planing.isEmpty()) return planT > 0 ? "§ePlaning" : "§7Done";
        if (!planOn()) return "§cPlaner drive off (PLANER key)";
        if (tool >= 1) return "§cThe planer tool is worn out - TOOL CHANGE";
        ItemStack r = take(1, TileTurnoutShop::rail, 1);
        if (r.isEmpty()) return "§cNo rail in the rack (rejected rail is refused)";
        double hb = Cert.get(r) != null ? Cert.get(r).getFloat("hb") : 280;
        planF = cutForce(depth(), feed(), hb) * (1 + tool * 0.3);
        if (planF > TOOL_MAX && Track9Config.toolBreakage) {
            tool = 1; scrapped++;
            give(scrapOut(1));
            AlarmManager.get(world).raise(world, akey("tool") + ":" + world.getTotalWorldTime(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "PLANER TOOL BROKEN at turnout shop %s: %.1f kN (limit %.0f) - TOOL CHANGE", tag(), planF, TOOL_MAX), pos, false);
            event(String.format(Locale.ROOT, "PLANER OVERLOAD %.1f kN - tool broken, rail scrapped", planF));
            PackSounds.play(world, pos, "machine.mill_bang", 0.8f, 1.6f);
            return String.format(Locale.ROOT, "§c%.1f kN breaks the tool (limit %.0f) - less depth or feed", planF, TOOL_MAX);
        }
        planing = r; planT = planTime(depth(), feed());
        return String.format(Locale.ROOT, "§bPlaning the switch toe: %d mm x %.1f mm, %.1f kN, %.0f plant-s", depth(), feed(), planF, planT);
    }

    void planDone() {
        ItemStack r = planing;
        planing = ItemStack.EMPTY; planT = 0;
        double rr = ra(feed()) * (1 + tool * 0.5), toeErr = tool * 0.8 + world.rand.nextGaussian() * 0.1;
        NBTTagCompound c = Cert.get(r);
        String grade = c == null ? "UNCERT" : c.getString("grade");
        if (rr > RA_MAX || Math.abs(toeErr) > 0.5) {
            scrapped++; give(scrapOut(1));
            addResult(String.format(Locale.ROOT, "§cBLADE REJECTED §7- %s", rr > RA_MAX ? String.format(Locale.ROOT, "Ra %.1f µm (≤ %.1f)", rr, RA_MAX) : String.format(Locale.ROOT, "toe %+.2f mm", toeErr)));
            return;
        }
        blades++;
        ItemStack b = ItemTrack9.make(ItemTrack9.Prod.SWITCH_BLADE, 1, grade, String.format(Locale.ROOT, "from rail %s · toe taper 40 mm · Ra %.1f µm · toe %+.2f mm · Turnout shop %s", c == null ? "uncertified" : c.getString("lot"), rr, toeErr, tag()));
        toRack(b);
        addResult(String.format(Locale.ROOT, "§aSWITCH BLADE %s §7- Ra %.1f µm", grade, rr));
        event(results.get(0).replaceAll("§.", ""));
    }

    // ---- layout bed --------------------------------------------------------------------------------------------------------
    String lay(EntityPlayer p) {
        if (bedSt != 0) return "§cThe layout bed is busy - CERTIFY or the panel is still on it";
        int t = type();
        if (count(2, s -> ore(s, "irTie")) < BEARERS[t] || count(2, TileTurnoutShop::clip) < CLIPS[t]) return "§cA " + TYPE[t] + " turnout needs " + BEARERS[t] + " bearers (irTie) + " + CLIPS[t] + " rail clips";
        take(2, s -> ore(s, "irTie"), BEARERS[t]); take(2, TileTurnoutShop::clip, CLIPS[t]);
        bedSt = 1; bedType = t; lubed = false; measured = Double.NaN; thrown = Double.NaN;
        PackSounds.play(world, pos, "machine.clunk", 0.5f, 0.7f);
        return "§a" + BEARERS[bedType] + " bearers laid out for a " + TYPE[t] + " turnout";
    }

    String rails(EntityPlayer p) {
        if (bedSt != 1) return bedSt == 0 ? "§cLAY the bearers first" : "§cThe rails are on";
        int t = bedType;
        ItemStack frog = ItemStack.EMPTY;
        for (int i = 0; i < stores[1].getSizeInventory(); i++) { ItemStack s = stores[1].getStackInSlot(i); if (ItemTrack9.is(s, ItemTrack9.Prod.MN_FROG) && s.hasTagCompound() && s.getTagCompound().getInteger("t9type") == t) { frog = s; break; } }
        if (frog.isEmpty()) return "§cNo " + TYPE[t] + " manganese frog in the rack";
        if (count(1, TileTurnoutShop::rail) < RAILS[t] || count(1, s -> ItemTrack9.is(s, ItemTrack9.Prod.SWITCH_BLADE)) < 2) return "§cNeed " + RAILS[t] + " rails + 2 switch blades in the rack";
        final ItemStack want = frog;
        ItemStack f = take(1, s -> s == want, 1);
        ItemStack r = take(1, TileTurnoutShop::rail, RAILS[t]);
        ItemStack b = take(1, s -> ItemTrack9.is(s, ItemTrack9.Prod.SWITCH_BLADE), 2);
        NBTTagCompound rc = Cert.get(r);
        bedGrade = rc == null ? "UNCERT" : rc.getString("grade");
        bedRec = "frog " + ItemTrack9.grade(f) + " · blades " + ItemTrack9.grade(b) + " · rail " + bedGrade;
        Random rnd = world.rand;
        e1 = rnd.nextGaussian() * 1.2; e2 = rnd.nextGaussian() * 1.6; e3 = 1.5 + Math.abs(rnd.nextGaussian()) * 0.8;
        bedSt = 2;
        PackSounds.play(world, pos, "machine.clunk", 0.8f, 0.6f);
        return "§aStock + closure + check rails, both blades and the " + TYPE[t] + " frog set on the bearers - MEASURE";
    }

    double gauge() { return 1435 + e1 + gaugeAdj(); }
    long shimKey() { return gaugeAdj() * 100L + chk() * 10L + toe() + (lubed ? 1000 : 0); }
    boolean geomOk() { return Math.abs(gauge() - 1435) <= 2 && Math.abs(flangeway(e2, chk()) - 42) <= 1 && toeGap(e3, toe()) >= 0 && toeGap(e3, toe()) <= 1; }

    String measure(EntityPlayer p) {
        if (bedSt != 2) return "§cNothing to measure";
        measured = shimKey();
        double fw = flangeway(e2, chk()), tg = toeGap(e3, toe());
        return String.format(Locale.ROOT, "%sGauge %.1f mm (1435 ± 2) · flangeway %.1f mm (42 ± 1) · toe gap %.1f mm (0-1)%s", geomOk() ? "§a" : "§e", gauge(), fw, tg, tg < 0 ? " §cBINDING" : "");
    }

    String throwTest(EntityPlayer p) {
        if (bedSt != 2) return "§cNo turnout on the bed";
        double tg = toeGap(e3, toe());
        lastThrow = throwForce(lubed, tg) + world.rand.nextGaussian() * 0.1;
        boolean pass = lastThrow <= THROW_MAX && tg >= 0 && tg <= 1;
        thrown = pass ? shimKey() : Double.NaN;
        PackSounds.play(world, pos, "machine.servo", 0.7f, 0.8f);
        return String.format(Locale.ROOT, "%sThrow %.2f kN (≤ %.1f) · closes %s", pass ? "§a" : "§c", lastThrow, THROW_MAX, tg < 0 ? "NO - blade binds" : tg > 1 ? "NO - toe gap open" : "both ways");
    }

    String certify(EntityPlayer p) {
        if (bedSt != 2) return "§cNo turnout on the bed";
        if (Double.isNaN(measured) || measured != shimKey()) return "§cMEASURE after the last adjustment";
        if (!geomOk()) return "§cGeometry out of tolerance - adjust the shims";
        if (Double.isNaN(thrown) || thrown != shimKey()) return "§cTHROW TEST after the last adjustment";
        ItemStack s = ItemTrack9.make(ItemTrack9.Prod.TURNOUT_PANEL, 1, "CV " + TYPE[bedType] + " " + bedGrade,
                String.format(Locale.ROOT, "%s turnout · %d km/h diverging · %s\ngauge %.1f · flangeway %.1f · toe %.1f mm · throw %.2f kN · Turnout shop %s", TYPE[bedType], KMH[bedType], bedRec, gauge(), flangeway(e2, chk()), toeGap(e3, toe()), lastThrow, tag()));
        if (!give(s)) return "§cThe finished bin is full";
        panels++; bedSt = 0;
        addResult(String.format(Locale.ROOT, "§aTURNOUT PANEL CV %s %s §7- throw %.2f kN", TYPE[bedType], bedGrade, lastThrow));
        event(results.get(0).replaceAll("§.", "") + " (" + who(p) + ")");
        return "§aTurnout panel certified and lifted off the bed";
    }

    void addResult(String s) { results.add(0, s); while (results.size() > 14) results.remove(results.size() - 1); }

    void autoStep() {
        if (ifOn() && liquid >= FROG_KG[type()] && solid == 0 && moulds.size() < 3 && analysed && hadfield(cPct(), mnPct())) { double[] w = pourWindow(cPct(), mnPct()); if (ifT >= w[0] && ifT <= w[1]) pour(null); }
        if (!moulds.isEmpty() && moulds.get(0)[2] >= 1800 && asCast.size() < 4) shake(null);
        if (ht == null && !asCast.isEmpty() && htOn()) htLoad(null);
        if (ht != null && doorS < 0 && ht[4] >= hold() * 60) door(null);
        else if (ht != null && doorS >= 0) quench(null);
        if (quenched != null) edh(null);
        if (planing.isEmpty() && planOn() && tool < 1 && count(1, s -> ItemTrack9.is(s, ItemTrack9.Prod.SWITCH_BLADE)) < 2 && count(1, TileTurnoutShop::rail) > RAILS[type()]) plane(null);
    }

    void alarms(boolean on) {
        alarm("water", on && water > 40, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "QUENCH TANK %.0f °C at turnout shop %s - cooler on before the next quench", water, tag()));
        alarm("door", on && doorS > 30, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "HT FURNACE DOOR OPEN with the frog out at turnout shop " + tag() + " - QUENCH it");
        alarm("chem", on && analysed && !hadfield(cPct(), mnPct()), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "MANGANESE MELT OFF SPEC at %s: C %.2f Mn %.1f %%", tag(), cPct(), mnPct()));
        alarm("toolw", on && tool >= 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PLANER TOOL WORN at turnout shop " + tag() + " - TOOL CHANGE");
        alarm("soak", on && ht != null && doorS < 0 && ht[4] >= hold() * 60 + 600, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "FROG ANNEAL COMPLETE at turnout shop " + tag() + " - open the door and QUENCH");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "Turnout shop " + tag() + " held by the DCS FACTORY ESD");
        outFullAlarm(on && outFree() == 0);
    }

    void panel(boolean on) {
        double c = cPct(), m = mnPct();
        double[] w = pourWindow(c, m);
        put("ifl", ifOn() && kg() > 0); put("meltl", on && liquid > 0 && solid == 0); put("chemok", on && analysed && hadfield(c, m)); put("chembad", on && analysed && !hadfield(c, m));
        put("pourl", on && liquid >= FROG_KG[type()] && solid == 0 && ifT >= w[0] && ifT <= w[1]); put("htl", htOn()); put("soakl", on && ht != null && ht[4] >= hold() * 60);
        put("doorl", on && doorS >= 0); put("qtl", on && water > 40); put("edhl", on && quenched != null); put("planl", on && !planing.isEmpty()); put("toolw", on && tool >= 1);
        put("ovll", on && !planing.isEmpty() && planF > TOOL_MAX * 0.9); put("layl", on && bedSt >= 1); put("measl", on && bedSt == 2 && !Double.isNaN(measured) && measured == shimKey() && geomOk());
        boolean thr = bedSt == 2 && !Double.isNaN(thrown) && thrown == shimKey();
        put("throwok", on && thr); put("throwbad", on && bedSt == 2 && !thr && lastThrow > 0); put("certl", on && thr && geomOk());
        put("fulll", on && outFree() == 0); put("esdl", powered() && dcsEsd); put("autol", on && auto()); put("coolon", coolOn());
        put("l1", on && bedSt >= 1 ? 2 : 0); put("l2", on && bedSt == 2 ? 2 : 0); put("l3", on && bedSt == 2 ? (!Double.isNaN(measured) && measured == shimKey() ? (geomOk() ? 2 : 1) : 3) : 0); put("l4", on && bedSt == 2 ? (thr ? 2 : 3) : 0);
        put("g_if", (int) Math.round(kg() / IF_CAP * 100)); put("g_ift", kg() > 0 ? (int) Math.round(Math.max(0, Math.min(100, (ifT - 1200) / 4))) : 0);
        put("g_ht", (int) Math.round(Math.min(100, htT / 12))); put("g_water", (int) Math.round(Math.min(100, water))); put("g_plf", (int) Math.round(Math.min(100, planing.isEmpty() ? 0 : planF / TOOL_MAX * 100)));
        put("g_tool", (int) Math.round(Math.min(100, tool * 100))); put("g_throw", (int) Math.round(Math.min(100, lastThrow / 5 * 100))); put("g_mn", (int) Math.round(Math.min(100, m * 5)));
        text("d_melt", kg() > 0 ? String.format(Locale.ROOT, "IF %.0fKG %.0fC", kg(), ifT) : "IF EMPTY");
        text("d_chem", kg() > 0 ? String.format(Locale.ROOT, "C%.2f MN%.1f %s", c, m, analysed ? "OK" : "EST") : "NO MELT");
        text("d_frog", moulds.isEmpty() ? "MOULDS 0 " + TYPE[type()] : String.format(Locale.ROOT, "MOULD %d %.0fMIN", moulds.size(), moulds.get(0)[2] / 60));
        text("d_ht", ht != null ? String.format(Locale.ROOT, "HT %.0fC %.0f/%dM", htT, ht[4] / 60, hold()) : String.format(Locale.ROOT, "HT %.0fC Q%d", htT, asCast.size()));
        text("d_quench", doorS >= 0 ? String.format(Locale.ROOT, "DOOR %.0fS W%.0fC", doorS, water) : String.format(Locale.ROOT, "WATER %.0fC", water));
        text("d_plan", planing.isEmpty() ? String.format(Locale.ROOT, "PLANER %dX%.1f", depth(), feed()) : String.format(Locale.ROOT, "%.1fKN %.0fS", planF, planT));
        text("d_bed", bedSt == 0 ? "BED EMPTY " + TYPE[type()] : (bedSt == 1 ? "BEARERS " : "PANEL ") + TYPE[bedType]);
        text("d_meas", bedSt == 2 ? String.format(Locale.ROOT, "G%.1f F%.1f T%.1f", gauge(), flangeway(e2, chk()), toeGap(e3, toe())) : "-");
        text("d_made", String.format(Locale.ROOT, "F%d B%d P%d", frogs, blades, panels));
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) event("E-STOP (" + who(p) + ") - furnaces, planer and crane stopped"); return estop() ? "§cE-STOP - furnaces, planer and crane stopped" : "§aE-stop released"; }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zmelt": return openStore(p, 0);
            case "zrail": return openStore(p, 1);
            case "zbear": return openStore(p, 2);
            case "zout": return openStore(p, 3);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cHeld by the DCS factory ESD";
        switch (id) {
            case "charge": return charge(p);
            case "alloy": case "recarb": case "trim": return alloy(id, p);
            case "analyse": return analyse(p);
            case "pour": return pour(p);
            case "shake": return shake(p);
            case "htload": return htLoad(p);
            case "door": return door(p);
            case "quench": return quench(p);
            case "edh": return edh(p);
            case "plane": return plane(p);
            case "toolchg": if (!planing.isEmpty()) return "§cA blade is on the planer"; tool = 0; event("PLANER TOOL CHANGED (" + who(p) + ")"); return "§aNew planer insert";
            case "lay": return lay(p);
            case "rails": return rails(p);
            case "measure": return measure(p);
            case "throw": return throwTest(p);
            case "lube": if (bedSt != 2) return "§cNo turnout on the bed"; lubed = true; return "§aSlide chairs greased";
            case "certify": return certify(p);
            case "drain": { if (liquid > 0 || solid > 0) { int n = (int) (kg() / 100); give(scrapOut(Math.max(1, n))); event("FURNACE EMPTIED to pig moulds (" + f0(kg()) + " kg) by " + who(p)); solid = liquid = cKg = mnKg = 0; analysed = false; return "§7Furnace emptied - the metal is scrap"; } return "§7The furnace is empty"; }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Turnout Shop " + tag(), String.format(Locale.ROOT, "§f%s · frogs %d · blades %d · panels %d · scrapped %d", TYPE[type()], frogs, blades, panels, scrapped), page,
                "OVERVIEW", "FROG FOUNDRY", "BLADE PLANER", "LAYOUT BED", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        double c = cPct(), m = mnPct();
        double[] w = pourWindow(c, m);
        switch (page) {
            case 1 -> {
                s.pen("MELT °C", 0xFF8030, 1200, 1650, (w[0] + w[1]) / 2, tIf.get()).pen("HT °C", 0xFFFF60, 0, 1200, ann(), tHt.get()).pen("WATER °C", 0x60C0FF, 0, 80, 40, tWater.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Induction §f%d kW §7· §f%.0f §7kg (%.0f solid) at §f%.0f °C §7· C §f%.2f §7Mn §f%.1f %% §7Mn/C %.1f %s", ifkw(), kg(), solid, ifT, c, m, m / Math.max(0.01, c), analysed ? (hadfield(c, m) ? "§aIN SPEC" : "§cOFF SPEC") : "§7(estimate - ANALYSE)"));
                s.line(String.format(Locale.ROOT, "§7Pour window §f%.0f-%.0f °C §7· %s frog %d kg · moulds cooling §f%d §7· as-cast waiting §f%d", w[0], w[1], TYPE[type()], FROG_KG[type()], moulds.size(), asCast.size()));
                s.line(String.format(Locale.ROOT, "§7HT furnace §f%.0f °C §7(set %d) · %s · water §f%.0f °C §7· EDH §f%d §7shots (≈ %.0f HBW)", htT, ann(), ht == null ? "empty" : String.format(Locale.ROOT, "frog held %.0f / %d min%s", ht[4] / 60, hold(), doorS >= 0 ? String.format(Locale.ROOT, " §6DOOR OPEN %.0f s", doorS) : ""), water, shots(), edhHb(shots())));
                s.bar("FURNACE", kg(), IF_CAP, G, f0(kg()) + " kg");
                s.bar("MN", m, 20, analysed && !hadfield(c, m) ? R : G, String.format(Locale.ROOT, "%.1f %% (11-14)", m));
                s.bar("WATER", water, 80, water > 40 ? R : G, f0(water) + " °C");
                s.button("k_if", "INDUCTION", ifOn() ? Pg.GREEN : Pg.GREY).button("s_ifkw", ifkw() + " KW", Pg.PURPLE).button("charge", "CHARGE", Pg.AMBER).button("alloy", "FEMN", Pg.AMBER).button("recarb", "COKE", Pg.GREY).button("trim", "MN TRIM", Pg.GREY)
                        .button("analyse", "ANALYSE", Pg.BLUE).button("s_type", "TYPE " + TYPE[type()], Pg.PURPLE).button("pour", "POUR", Pg.RED).button("shake", "SHAKE OUT", Pg.AMBER)
                        .button("k_ht", "HT FCE", htOn() ? Pg.GREEN : Pg.GREY).button("s_ann", ann() + " C", Pg.PURPLE).button("s_hold", hold() + " MIN", Pg.PURPLE).button("htload", "LOAD HT", Pg.BLUE).button("door", "DOOR", Pg.AMBER).button("quench", "QUENCH", Pg.RED)
                        .button("k_cool", "COOLER", coolOn() ? Pg.GREEN : Pg.GREY).button("s_edh", shots() + " SHOTS", Pg.PURPLE).button("edh", "EDH", Pg.RED).button("drain", "EMPTY FCE", Pg.GREY);
            }
            case 2 -> {
                s.pen("CUT kN", 0xFF4040, 0, 20, TOOL_MAX, tPlan.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Depth §f%d mm §7· feed §f%.1f mm §7→ R260 (280 HB) force §f%.1f kN§7, R350HT (370 HB) §f%.1f kN §7(limit %.0f) · Ra §f%.1f µm §7(≤ %.1f) · time §f%.0f §7plant-s", depth(), feed(), cutForce(depth(), feed(), 280), cutForce(depth(), feed(), 370), TOOL_MAX, ra(feed()), RA_MAX, planTime(depth(), feed())));
                s.line(String.format(Locale.ROOT, "§7Rack: §f%d §7rails · §f%d §7blades · §f%d §7frogs · tool wear §f%.0f %%", count(1, TileTurnoutShop::rail), count(1, x -> ItemTrack9.is(x, ItemTrack9.Prod.SWITCH_BLADE)), count(1, x -> ItemTrack9.is(x, ItemTrack9.Prod.MN_FROG)), tool * 100));
                if (!planing.isEmpty()) s.line(String.format(Locale.ROOT, "§bPlaning §f%s §7- %.1f kN, %.0f plant-s left", planing.getDisplayName(), planF, planT));
                s.bar("TOOL", tool, 1, tool >= 1 ? R : tool > 0.7 ? A : G, f0(tool * 100) + " % worn");
                s.button("k_plan", "PLANER", planOn() ? Pg.GREEN : Pg.GREY).button("s_depth", depth() + " MM", Pg.PURPLE).button("s_feed", "FEED " + feed(), Pg.PURPLE).button("plane", "PLANE BLADE", Pg.AMBER).button("toolchg", "TOOL CHANGE", Pg.GREY);
            }
            case 3 -> {
                int t = bedSt == 0 ? type() : bedType;
                s.line(String.format(Locale.ROOT, "§7%s turnout: %d bearers + %d clips, %d rails, 2 blades, a %s frog · %d km/h diverging", TYPE[t], BEARERS[t], CLIPS[t], RAILS[t], TYPE[t], KMH[t]));
                if (bedSt == 2) {
                    double tg = toeGap(e3, toe());
                    s.line(String.format(Locale.ROOT, "§7Gauge §f%.1f mm §7(1435 ± 2, baseplate %+d) · flangeway §f%.1f mm §7(42 ± 1, %d shims) · toe gap §f%.1f mm §7(0-1, %d shims)%s", gauge(), gaugeAdj(), flangeway(e2, chk()), chk(), tg, toe(), tg < 0 ? " §cBINDS" : ""));
                    s.line(String.format(Locale.ROOT, "§7Measured: %s §7· throw test: %s §7· chairs %s", !Double.isNaN(measured) && measured == shimKey() ? "§aCURRENT" : "§eSTALE", !Double.isNaN(thrown) && thrown == shimKey() ? String.format(Locale.ROOT, "§aPASSED %.2f kN", lastThrow) : "§eNOT DONE", lubed ? "§agreased" : "§7dry"));
                    s.line("§7" + bedRec);
                }
                for (String r : results) s.line(r);
                s.button("s_type", "TYPE " + TYPE[type()], Pg.PURPLE).button("lay", "LAY BEARERS", Pg.BLUE).button("rails", "SET RAILS", Pg.BLUE).button("s_gauge", "GAUGE " + (gaugeAdj() >= 0 ? "+" : "") + gaugeAdj(), Pg.PURPLE)
                        .button("s_chk", "CHECK SHIM " + chk(), Pg.PURPLE).button("s_toe", "TOE SHIM " + toe(), Pg.PURPLE).button("measure", "MEASURE", Pg.AMBER).button("lube", "GREASE", Pg.GREY).button("throw", "THROW TEST", Pg.AMBER)
                        .button("certify", "CERTIFY", Pg.GREEN).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> logLines(s);
            default -> {
                s.box(2, 4, 12, 14, kg() > 0 ? (liquid > 0 ? 0xD06030 : 0x8A6A30) : Gy, "INDUCT/" + f0(kg()) + "KG", "charge");
                s.box(17, 4, 12, 14, moulds.isEmpty() ? Gy : 0xB04020, "MOULDS/" + moulds.size(), "pour");
                s.box(32, 4, 12, 14, ht != null ? (doorS >= 0 ? 0xFF8030 : 0xC05020) : Gy, "HT FCE/" + f0(htT) + "C", ht == null ? "htload" : doorS < 0 ? "door" : "quench");
                s.box(47, 4, 10, 14, water > 40 ? 0xC03020 : 0x2A70D0, "QUENCH/" + f0(water) + "C", "quench");
                s.box(60, 4, 10, 14, quenched != null ? 0xD0A020 : Gy, "EDH/" + shots(), "edh");
                s.box(2, 28, 20, 12, planing.isEmpty() ? Gy : 0xD0A020, "PLANER/" + (planing.isEmpty() ? "IDLE" : f1s(planF) + " KN"), "plane");
                s.box(26, 28, 44, 14, bedSt == 0 ? 0x303438 : bedSt == 1 ? 0x5A6070 : geomOk() ? 0x3A8A50 : 0xC08010, "LAYOUT BED/" + (bedSt == 0 ? "EMPTY" : TYPE[bedType] + (bedSt == 1 ? " BEARERS" : " PANEL")), bedSt == 2 ? "measure" : "lay");
                s.box(74, 4, 12, 14, 0x6A6AA0, "RACK/" + count(1, x -> true), "zrail");
                s.box(88, 28, 10, 14, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT", "zout");
                s.pipe(14, 11, 17, 11, 0xFF8030, false); s.pipe(29, 11, 32, 11, 0x808080, false); s.pipe(44, 11, 47, 11, 0xFF8030, doorS >= 0); s.pipe(57, 11, 60, 11, 0x808080, false);
                s.pipe(70, 11, 74, 11, 0x808080, false); s.pipe(80, 18, 60, 28, 0x808080, false); s.pipe(22, 34, 26, 34, 0x808080, !planing.isEmpty()); s.pipe(70, 35, 88, 35, 0x808080, false);
                s.bar("MELT", kg(), IF_CAP, analysed && !hadfield(c, m) ? R : G, String.format(Locale.ROOT, "%.0f kg C %.2f Mn %.1f", kg(), c, m));
                s.bar("TOOL", tool, 1, tool >= 1 ? R : G, f0(tool * 100) + " %");
                s.button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("analyse", "ANALYSE", Pg.BLUE).button("certify", "CERTIFY", Pg.GREEN).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Turnout shop " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "melt %.0f kg %.0f °C · HT %.0f °C · planer %s · bed %s · frogs %d blades %d panels %d", kg(), ifT, htT, planing.isEmpty() ? "idle" : "cutting", bedSt == 0 ? "empty" : TYPE[bedType], frogs, blades, panels);
    }
    @Override public int wiredLamp() { return !live() ? 3 : water > 40 || tool >= 1 || doorS > 30 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> mp) { mp.put("meltKg", kg()); mp.put("frogs", frogs); mp.put("blades", blades); mp.put("panels", panels); mp.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        double[] v = {solid, liquid, ifT, cKg, mnKg, water, htT, doorS, planT, planF, tool, e1, e2, e3, measured, thrown, lastThrow};
        for (int i = 0; i < v.length; i++) t.setDouble("v" + i, v[i]);
        t.setBoolean("analysed", analysed); t.setBoolean("lubed", lubed);
        t.setString("moulds", enc(moulds)); t.setString("asCast", enc(asCast));
        t.setString("ht", ht == null ? "" : enc(Collections.singletonList(ht))); t.setString("quenched", quenched == null ? "" : enc(Collections.singletonList(quenched)));
        t.setTag("planing", planing.writeToNBT(new NBTTagCompound()));
        t.setInteger("frogs", frogs); t.setInteger("blades", blades); t.setInteger("panels", panels); t.setInteger("scrapped", scrapped); t.setInteger("bedSt", bedSt); t.setInteger("bedType", bedType);
        t.setString("bedRec", bedRec); t.setString("bedGrade", bedGrade);
        t.setString("results", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        if (t.hasKey("v0")) {
            solid = t.getDouble("v0"); liquid = t.getDouble("v1"); ifT = t.getDouble("v2"); cKg = t.getDouble("v3"); mnKg = t.getDouble("v4"); water = t.getDouble("v5"); htT = t.getDouble("v6"); doorS = t.getDouble("v7");
            planT = t.getDouble("v8"); planF = t.getDouble("v9"); tool = t.getDouble("v10"); e1 = t.getDouble("v11"); e2 = t.getDouble("v12"); e3 = t.getDouble("v13"); measured = t.getDouble("v14"); thrown = t.getDouble("v15"); lastThrow = t.getDouble("v16");
        }
        analysed = t.getBoolean("analysed"); lubed = t.getBoolean("lubed");
        dec(t.getString("moulds"), moulds); dec(t.getString("asCast"), asCast);
        List<double[]> one = new ArrayList<>();
        dec(t.getString("ht"), one); ht = one.isEmpty() ? null : one.get(0);
        dec(t.getString("quenched"), one); quenched = one.isEmpty() ? null : one.get(0);
        planing = t.hasKey("planing") ? new ItemStack(t.getCompoundTag("planing")) : ItemStack.EMPTY;
        frogs = t.getInteger("frogs"); blades = t.getInteger("blades"); panels = t.getInteger("panels"); scrapped = t.getInteger("scrapped"); bedSt = t.getInteger("bedSt"); bedType = t.getInteger("bedType");
        bedRec = t.getString("bedRec"); bedGrade = t.getString("bedGrade");
        results.clear(); for (String r : t.getString("results").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    @Override public void dropAll() {
        super.dropAll();
        if (!planing.isEmpty()) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, planing);
        planing = ItemStack.EMPTY;
    }

    static String enc(List<double[]> l) {
        StringBuilder b = new StringBuilder();
        for (double[] m : l) { if (b.length() > 0) b.append(';'); for (int i = 0; i < m.length; i++) b.append(i == 0 ? "" : ",").append(m[i]); }
        return b.toString();
    }
    static void dec(String s, List<double[]> l) {
        l.clear();
        if (s.isEmpty()) return;
        for (String m : s.split(";")) { String[] p = m.split(","); double[] d = new double[p.length]; for (int i = 0; i < p.length; i++) d[i] = Double.parseDouble(p[i]); l.add(d); }
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // the standard charge: 20 x 100 kg steel + one 400 kg high-carbon FeMn lands in Hadfield
        double kg = 2000 + FEMN_KG, c = (2000 * 0.002 + FEMN_KG * 0.065) / kg * 100, mn = (2000 * 0.006 + FEMN_KG * 0.8) / kg * 100;
        if (!hadfield(c, mn)) bad.add(String.format(Locale.ROOT, "standard charge C %.2f Mn %.1f not Hadfield", c, mn));
        double c2 = (1000 * 0.002 + FEMN_KG * 0.065) / 1400 * 100, mn2 = (1000 * 0.006 + FEMN_KG * 0.8) / 1400 * 100;
        if (hadfield(c2, mn2)) bad.add("10 steel + 1 FeMn should be too rich in manganese");
        double l = liquidus(1.2, 13);
        if (l < 1350 || l > 1420) bad.add(String.format(Locale.ROOT, "Hadfield liquidus %.0f °C", l));
        if (!carbides(1070, 60, 20, 30).isEmpty()) bad.add("a good anneal + quench shows carbides");
        if (carbides(1070, 60, 45, 30).isEmpty() || carbides(1000, 90, 10, 20).isEmpty() || carbides(1070, 60, 10, 55).isEmpty()) bad.add("slow transfer / low anneal / hot water should give carbides");
        if (edhHb(2) < 320 || edhHb(0) > 250) bad.add("EDH hardness");
        // planer: 4 x 0.8 on R260 is fine, 5 x 1.2 on R350HT breaks the tool, 0.8 feed meets Ra, 1.2 does not
        if (cutForce(4, 0.8, 280) > TOOL_MAX || cutForce(5, 1.2, 370) <= TOOL_MAX) bad.add(String.format(Locale.ROOT, "planer forces %.1f / %.1f kN", cutForce(4, 0.8, 280), cutForce(5, 1.2, 370)));
        if (ra(0.8) > RA_MAX || ra(1.2) <= RA_MAX) bad.add(String.format(Locale.ROOT, "Ra %.1f / %.1f µm", ra(0.8), ra(1.2)));
        // geometry: two toe shims close a 2 mm gap, four bind; binding fails the throw
        if (toeGap(2.0, 2) < 0 || toeGap(2.0, 2) > 1 || toeGap(2.0, 4) >= 0) bad.add("toe shims");
        if (throwForce(true, 0.5) > THROW_MAX || throwForce(false, -0.3) <= THROW_MAX) bad.add("throw force");
        if (Math.abs(flangeway(0, 2) - 42) > 1e-9) bad.add("flangeway nominal");
        List<double[]> back = new ArrayList<>(); dec(enc(Collections.singletonList(new double[]{1, 1450, 1.2, 12.8, 3600, 1075})), back);
        if (back.size() != 1 || back.get(0)[5] != 1075) bad.add("frog save / load");
        return bad;
    }
}
