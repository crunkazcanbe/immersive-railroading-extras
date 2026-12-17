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

/**
 * Porcelain Works (batch 10 #8): slip blunger, plaster-mould casting bench (toilet / sink / tub), tile press, drying
 * room, glaze spray booth and a tunnel kiln with a programmed firing curve - sanitary ware and tiles.
 * <ul>
 *   <li>SLIP: 10 kg of body (2 clay + 1 sand / feldspar) blunged with WATER litres: SG = (10 + w) / (3.85 + w); casting
 *   slip wants 1.75-1.82.</li>
 *   <li>CASTING: the plaster mould sucks water out and a wall builds as L = k·√t (k ≈ 1.2 mm/√min at SG 1.78, slower in a
 *   wet mould - every cast wets it, it dries back slowly). Toilet 7-10 mm, sink 6-9, tub 8-11. DEMOULD when the time is
 *   up (early = thin). TILES are dust-pressed instead (PRESS bar).</li>
 *   <li>DRYING ROOM: moisture falls at r = 3·(T/45)·(1-RH)/0.5 %/h; faster than the piece's crack limit (tub 2.8, toilet
 *   3.2, sink 3.6, tile 6 %/h) cracks it. Dry under 1 % before glazing.</li>
 *   <li>GLAZE: spray coats of ~150 µm; 300-500 µm (grade A 350-450). Booth extraction must run.</li>
 *   <li>TUNNEL KILN: ramp °C/h to the peak, soak, cool. Through the 573 °C quartz inversion faster than 150 °C/h up (or
 *   200 °C/h down) dunts (cracks) the ware - big pieces worst. Water absorption 8·e^-((peak-1150)/40 + soak/90) %:
 *   vitreous china ≤ 0.5 %, over 1.5 % underfired; slump index (peak-1260)/25 + soak/120 over 1 sags, over 1.6 bloats.</li>
 * </ul>
 * 12 V + 240 V (blunger, spray booth fans, dryer heaters and the kiln's elements).
 */
public class TilePorcelain extends F10Tile {
    static final String[] WARE = {"TOILET", "SINK", "TUB", "TILES"};
    static final int[] WARE_SLIP = {3, 1, 4, 0};
    static final double[][] WALL = {{7, 10}, {6, 9}, {8, 11}, {0, 99}};
    static final double[] CRACK = {3.2, 3.6, 2.8, 6.0};
    static final double[] SIZE = {1.0, 0.6, 1.6, 0.3};
    static final double[] WATER = {3.5, 4.0, 4.5, 5.0};
    static final int[] CAST_MIN = {30, 45, 60, 90}, TPRESS = {200, 300, 400};
    static final int[] RH = {30, 50, 70, 90}, DRYT = {30, 45, 60, 80};
    static final String[] GLAZE = {"WHITE", "BONE", "BLACK"};
    static final int[] RAMP = {60, 100, 150, 250, 400}, PEAK = {1180, 1220, 1250, 1280, 1310}, SOAK = {0, 30, 60, 120}, COOL = {100, 200, 400};
    static final String[] DEFECT = {"thin wall", "thick wall", "drying crack", "glaze crawl (thin)", "glaze runs (thick)", "dunting crack", "underfired - porous", "slumped / bloated", "lamination"};
    static final int CAR = 4, DRYER = 6, RACK = 6;
    // piece: 0 ware, 1 stage (0 green, 1 dry, 2 glazed), 2 moisture %, 3 wall mm, 4 glaze µm, 5 worst dry rate, 6 defect, 7 grade, 8 glaze colour, 9 press bar

    // ---- saved ---------------------------------------------------------------------------------------------------------
    double slipL, slipSg = 1.78, mouldWet, castT = -1, castMin, kilnT = 25, fireT, worstUp, worstDown;
    int castWare = -1, phase;                              // kiln phase: 0 idle, 1 ramp, 2 soak, 3 cool, 4 done (unload)
    final List<double[]> dryer = new ArrayList<>(), rack = new ArrayList<>(), car = new ArrayList<>();
    final int[] defects = new int[DEFECT.length];
    final int[] byWare = new int[WARE.length];
    // ---- live ----------------------------------------------------------------------------------------------------------
    double dryRate;
    final Trend tKiln = new Trend(240), tSet = new Trend(240), tDry = new Trend(240);

    public TilePorcelain() {
        super(new Supply(Elec.Level.AC240), new String[]{"Body bin (clay, sand / feldspar)", "Glaze bin (bone meal, dye)", "Fired ware out"}, new int[]{18, 9, 9}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_water", "1"}, {"s_cast", "1"}, {"s_tpress", "1"}, {"s_rh", "1"}, {"s_dryt", "1"}, {"s_coats", "2"}, {"s_ramp", "2"}, {"s_peak", "2"}, {"s_soak", "2"}, {"s_cool", "1"}, {"k_booth", "1"}, {"k_auto", "1"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    static boolean clay(ItemStack s) { return s.getItem() == Items.CLAY_BALL || ore(s, "clay", "dustClay", "itemClay"); }
    static boolean sand(ItemStack s) { return ore(s, "sand", "dustQuartz", "gemFeldspar", "dustFeldspar"); }
    static boolean glazeMat(ItemStack s) { return s.getItem() == Items.DYE || ore(s, "dye", "dyeWhite", "dyeBlack", "dyeBrown"); }
    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? clay(s) || sand(s) : k == 1 && glazeMat(s); }

    int ware() { return ix("s_ware", WARE.length); }
    @Override protected String recipeSel() { return "s_ware"; }
    @Override protected String[] recipeNames() { return WARE; }
    @Override public boolean busy() { return castWare >= 0 || !dryer.isEmpty() || !rack.isEmpty() || !car.isEmpty() || phase != 0; }
    double hsp() { return sp() * 12; }                                        // dryer + kiln: hours compressed further

    // ---- the physics ---------------------------------------------------------------------------------------------------
    static double sg(double water) { return (10 + water) / (3.85 + water); }
    /** cast wall (mm) after `min` minutes in a mould of wetness 0..1 from slip of SG */
    static double wall(double min, double sg, double wet) { return 1.2 * Math.sqrt(min) * (sg - 1) / 0.78 * (1 - 0.6 * wet); }
    /** drying rate (%/h) at T °C and relative humidity % */
    static double dryRate(double t, double rh) { return 3.0 * (t / 45.0) * (1 - rh / 100.0) / 0.5; }
    static double absorption(double peak, double soakMin) { return 8 * Math.exp(-(peak - 1150) / 40.0 - soakMin / 90.0); }
    static double slump(double peak, double soakMin) { return (peak - 1260) / 25.0 + soakMin / 120.0; }
    /** chance a piece dunts going through 573 °C at this rate (°C/h), heating or cooling */
    static double dunt(double rate, boolean up, double size) { double lim = up ? 150 : 200; return rate <= lim ? 0 : Math.min(0.95, (rate - lim) / lim * 0.8 * size); }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 3_000;
        if (castWare >= 0) w += 1_500;
        if (!dryer.isEmpty()) w += 6_000 * DRYT[ix("s_dryt", 4)] / 45.0;
        if (ctl.get("k_booth") == 1) w += 4_000;
        if (phase == 1 || phase == 2) w += 36_000;
        return w;
    }

    @Override
    protected void run(boolean on) {
        double sp = sp(), hs = hsp();
        mouldWet = Math.max(0, mouldWet - 0.002 * sp);
        // casting bench
        if (on && castWare >= 0 && castT >= 0) castT += sp / 60.0;
        if (on && auto() && castWare >= 0 && castWare != 3 && castT >= castMin) demould(null);
        // drying room
        dryRate = dryRate(DRYT[ix("s_dryt", 4)], RH[ix("s_rh", 4)]);
        if (on)
            for (Iterator<double[]> it = dryer.iterator(); it.hasNext(); ) {
                double[] p = it.next();
                double r = dryRate * (p[2] > 8 ? 1 : 0.6);                    // the falling-rate period below the critical moisture
                p[5] = Math.max(p[5], p[2] > 8 ? r : 0);
                p[2] = Math.max(0.3, p[2] - r * hs / 3600);
                if (p[2] <= 1 && rack.size() < RACK) {                       // dry: to the glaze line's rack
                    if (p[5] > CRACK[(int) p[0]] && world.rand.nextDouble() < Math.min(0.95, (p[5] - CRACK[(int) p[0]]) / CRACK[(int) p[0]] * 2.5)) p[6] = p[6] < 0 ? 2 : p[6];
                    p[1] = 1;
                    rack.add(p); it.remove();
                    note(WARE[(int) p[0]] + " dry (" + fmt("%.1f", p[2]) + " %, worst rate " + fmt("%.1f", p[5]) + " %/h)" + (p[6] == 2 ? " - CRACKED" : ""));
                }
            }
        if (on && auto()) {
            if (castWare < 0 && ctl.get("k_pin") == 1) start(null);
            if (ctl.get("k_booth") == 1) for (double[] p : rack) if (p[1] == 1) { glaze(null); break; }
            if (phase == 0 && !car.isEmpty() && (car.size() >= CAR || rackGlazed() == 0 && dryer.isEmpty() && castWare < 0)) fire(null);
            if (phase == 0 && car.size() < CAR && rackGlazed() > 0) loadCar(null);
            if (phase == 4) unload(null);
        }
        // kiln
        double set = kilnT;
        if (phase == 1) {
            double ramp = RAMP[ix("s_ramp", 5)], peak = PEAK[ix("s_peak", 5)];
            double dT = ramp * hs / 3600;
            if (kilnT < 650 && kilnT + dT > 500) worstUp = Math.max(worstUp, ramp);
            kilnT = Math.min(peak, kilnT + dT);
            if (kilnT >= peak) { phase = 2; fireT = 0; note(fmt("KILN at peak %.0f °C - soaking", peak)); }
            set = kilnT;
        } else if (phase == 2) {
            fireT += hs / 60;
            if (fireT >= SOAK[ix("s_soak", 4)]) { phase = 3; note("KILN soak done - cooling"); }
        } else if (phase == 3) {
            double cool = COOL[ix("s_cool", 3)], dT = cool * hs / 3600;
            if (kilnT > 500 && kilnT - dT < 650) worstDown = Math.max(worstDown, cool);
            kilnT = Math.max(60, kilnT - dT);
            if (kilnT <= 80) { phase = 4; event("KILN CAR fired and cool - UNLOAD"); PackSounds.play(world, pos, "station.chime_two_tone", 0.6f, 1f); }
        } else kilnT += (25 - kilnT) * 0.002 * sp;
        if (!on && (phase == 1 || phase == 2)) { phase = 3; note("KILN power lost - cooling with the car in"); }
        if ((phase == 1 || phase == 2) && world.getTotalWorldTime() % 80 < 20) { PackSounds.play(world, pos, "machine.furnace", 0.3f, 1.1f); if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.SMOKE_NORMAL, pos.getX() - 0.4, pos.getY() + 2.0, pos.getZ() + 0.8, 2, 0.05, 0.05, 0.05, 0.01); }
        tKiln.add((float) kilnT); tSet.add((float) set); tDry.add((float) dryRate);
        alarm("booth", on && ctl.get("k_booth") == 0 && rackGlazed() < rack.size(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "GLAZE BOOTH EXTRACTION OFF at " + wiredName() + " - turn the BOOTH key on to spray");
        alarm("ramp", on && phase == 1 && RAMP[ix("s_ramp", 5)] > 150 && kilnT > 450 && kilnT < 650, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, fmt("KILN RAMPING %d °C/h THROUGH THE QUARTZ INVERSION at %s - dunting risk", RAMP[ix("s_ramp", 5)], wiredName()));
        alarm("dry", on && !dryer.isEmpty() && dryRate > minCrack(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, fmt("DRYER TOO FAST (%.1f %%/h) for the %s in it at %s - more humidity / less heat", dryRate, worstWare(), wiredName()));
        panel(on);
    }

    double minCrack() { double m = 99; for (double[] p : dryer) if (p[2] > 8) m = Math.min(m, CRACK[(int) p[0]]); return m; }
    String worstWare() { double m = 99; String w = ""; for (double[] p : dryer) if (CRACK[(int) p[0]] < m) { m = CRACK[(int) p[0]]; w = WARE[(int) p[0]]; } return w; }
    int rackGlazed() { int n = 0; for (double[] p : rack) if (p[1] == 2) n++; return n; }

    // ---- actions -------------------------------------------------------------------------------------------------------
    String mix(EntityPlayer p) {
        if (slipL > 60) return "§eThe blunger tank is full";
        if (count(0, TilePorcelain::clay) < 2 || count(0, TilePorcelain::sand) < 1) return "§cA slip batch takes 2 clay + 1 sand (feldspar) from the body bin";
        take(0, TilePorcelain::clay, 2); take(0, TilePorcelain::sand, 1);
        double w = WATER[ix("s_water", 4)], s = sg(w);
        slipSg = slipL > 0 ? (slipSg * slipL + s * 10) / (slipL + 10) : s;
        slipL += 10;
        PackSounds.play(world, pos, "machine.wash", 0.5f, 0.8f);
        return fmt("§aSlip batch blunged: SG %.3f (tank %.0f L at %.3f)", s, slipL, slipSg);
    }

    String cast(EntityPlayer p) {
        int w = ware();
        if (castWare >= 0) return "§eThe bench is busy (" + WARE[castWare] + ")";
        if (w == 3) return press(p);
        double need = WARE_SLIP[w] * 10;
        if (slipL < need) {
            if (auto()) while (slipL < need && mix(p).startsWith("§a")) {}
            if (slipL < need) return "§c" + WARE[w] + " takes " + (int) need + " L of slip - MIX SLIP (tank " + Math.round(slipL) + " L)";
        }
        slipL -= need;
        castWare = w; castT = 0; castMin = CAST_MIN[ix("s_cast", 4)];
        note("CAST " + WARE[w] + fmt(": %.0f L slip SG %.3f into the mould (%.0f %% wet), %d min", need, slipSg, mouldWet * 100, (int) castMin));
        PackSounds.play(world, pos, "machine.pump", 0.5f, 1.2f);
        return "§a" + WARE[w] + " mould filled - DEMOULD after " + (int) castMin + " min";
    }

    String press(EntityPlayer p) {
        if (dryer.size() >= DRYER) return "§cThe drying room is full";
        if (count(0, TilePorcelain::clay) < 1 || count(0, TilePorcelain::sand) < 1) return "§cTiles: 1 clay + 1 sand per press stroke (4 tiles)";
        take(0, TilePorcelain::clay, 1); take(0, TilePorcelain::sand, 1);
        int bar = TPRESS[ix("s_tpress", 3)];
        double[] pc = {3, 0, 6, 0, 0, 0, -1, 0, ix("s_glaze", 3), bar};
        if (bar >= 400 && world.rand.nextDouble() < 0.35) pc[6] = 8;               // too much pressure: trapped air laminates
        dryer.add(pc);
        PackSounds.play(world, pos, "machine.press", 0.6f, 1.1f);
        note("TILE PRESS: 4 tiles at " + bar + " bar");
        return "§a4 tiles pressed at " + bar + " bar - into the drying room";
    }

    String demould(EntityPlayer p) {
        if (castWare < 0 || castWare == 3) return "§7Nothing in the mould";
        if (dryer.size() >= DRYER) return "§cThe drying room is full - wait for it";
        double l = wall(castT, slipSg, mouldWet);
        double[] pc = {castWare, 0, 19, l, 0, 0, -1, 0, ix("s_glaze", 3), 0};
        double[] w = WALL[castWare];
        if (l < w[0]) pc[6] = 0; else if (l > w[1]) pc[6] = 1;
        else if (l < w[0] + 0.5 || l > w[1] - 0.5) pc[7] = 1;
        mouldWet = Math.min(1, mouldWet + 0.25 * SIZE[castWare]);
        slipL = Math.min(80, slipL + WARE_SLIP[castWare] * 10 * 0.45);             // the excess slip drains back to the tank
        dryer.add(pc);
        event(fmt("DEMOULDED %s after %.0f min: wall %.1f mm (%.0f-%.0f)%s", WARE[castWare], castT, l, w[0], w[1], pc[6] >= 0 ? " - " + DEFECT[(int) pc[6]].toUpperCase(Locale.ROOT) : ""));
        castWare = -1; castT = -1;
        PackSounds.play(world, pos, "machine.door_close", 0.5f, 1.3f);
        return fmt("§aDemoulded, wall %.1f mm - into the drying room", l);
    }

    String glaze(EntityPlayer p) {
        if (ctl.get("k_booth") == 0) return "§cBooth extraction OFF - no spraying without it";
        double[] pc = null;
        for (double[] x : rack) if (x[1] == 1) { pc = x; break; }
        if (pc == null) return "§7No dry bisque waiting on the glaze rack";
        if (take(1, TilePorcelain::glazeMat, 1).isEmpty()) return "§cGlaze bin empty: bone meal / dye";
        int coats = ix("s_coats", 4) + 1;
        pc[4] = coats * 150 + world.rand.nextGaussian() * 25;
        pc[8] = ix("s_glaze", 3);
        pc[1] = 2;
        if (pc[4] < 300) pc[6] = pc[6] < 0 ? 3 : pc[6]; else if (pc[4] > 500) pc[6] = pc[6] < 0 ? 4 : pc[6];
        else if (pc[4] < 350 || pc[4] > 450) pc[7] = 1;
        PackSounds.play(world, pos, "alarm.gas_release", 0.3f, 1.6f);
        note(fmt("GLAZED %s %s: %.0f µm (%d coats)", WARE[(int) pc[0]], GLAZE[(int) pc[8]], pc[4], coats));
        return fmt("§a%s sprayed: %.0f µm", WARE[(int) pc[0]], pc[4]);
    }

    String loadCar(EntityPlayer p) {
        if (phase != 0) return "§cThe kiln car is in the kiln";
        int n = 0;
        for (Iterator<double[]> it = rack.iterator(); it.hasNext() && car.size() < CAR; ) { double[] x = it.next(); if (x[1] == 2) { car.add(x); it.remove(); n++; } }
        return n == 0 ? "§7No glazed ware on the rack" : "§a" + n + " piece" + (n == 1 ? "" : "s") + " set on the kiln car (" + car.size() + "/" + CAR + ")";
    }

    String fire(EntityPlayer p) {
        if (phase != 0) return "§eThe kiln is already firing";
        if (car.isEmpty()) return "§cThe kiln car is empty - LOAD CAR";
        phase = 1; worstUp = 0; worstDown = 0;
        event(fmt("KILN FIRING %d pieces: %d °C/h to %d °C, soak %d min, cool %d °C/h (%s)", car.size(), RAMP[ix("s_ramp", 5)], PEAK[ix("s_peak", 5)], SOAK[ix("s_soak", 4)], COOL[ix("s_cool", 3)], who(p)));
        PackSounds.play(world, pos, "grid.contactor_close", 0.6f, 1f);
        return "§aKiln car pushed in - firing";
    }

    String unload(EntityPlayer p) {
        if (phase != 4) return phase == 0 ? "§7The kiln is cold and empty" : "§cStill firing - " + fmt("%.0f °C", kilnT);
        double peak = PEAK[ix("s_peak", 5)], soak = SOAK[ix("s_soak", 4)], ab = absorption(peak, soak), sl = slump(peak, soak);
        int good = 0;
        for (Iterator<double[]> it = car.iterator(); it.hasNext(); ) {
            double[] pc = it.next();
            int w = (int) pc[0];
            double d = dunt(worstUp, true, SIZE[w]) + dunt(worstDown, false, SIZE[w]) + (w == 3 && pc[9] < 250 ? 0.25 : 0);
            if (pc[6] < 0 && world.rand.nextDouble() < d) pc[6] = 5;
            if (pc[6] < 0 && ab > 1.5) pc[6] = 6;
            if (pc[6] < 0 && sl > 1.6) pc[6] = 7;
            if (ab > 0.5 || sl > 1) pc[7] = 1;
            boolean scrap = pc[6] >= 0 && F10bConfig.realisticScrap;
            ItemStack out = scrap ? ItemStack.EMPTY : ItemFurnPart.make(new ItemFurnPart.Part[]{ItemFurnPart.Part.PORC_TOILET, ItemFurnPart.Part.PORC_SINK, ItemFurnPart.Part.PORC_TUB, ItemFurnPart.Part.TILE}[w], pc[6] >= 0 || pc[7] > 0 ? "B" : "A");
            if (!scrap) out.setCount(w == 3 ? 4 : 1);
            if (!scrap && !give(out)) { note("OUTPUT FULL - ware left on the car"); return "§cOutput full"; }
            it.remove();
            String rec = fmt("%s %s: wall %.1f mm, glaze %.0f µm, dried at %.1f %%/h, fired %d °C/h -> %.0f °C soak %.0f, absorption %.2f %%", WARE[w], GLAZE[(int) pc[8]], pc[3], pc[4], pc[5], (int) worstUp, peak, soak, ab);
            if (scrap) { defects[(int) pc[6]]++; reject(WARE[w] + " REJECT: " + DEFECT[(int) pc[6]] + " (" + rec + ")"); }
            else { byWare[w]++; good++; jobDone(WARE[w], rec + " grade " + (pc[6] >= 0 || pc[7] > 0 ? "B" : "A")); }
        }
        phase = 0;
        PackSounds.play(world, pos, "machine.clunk", 0.5f, 0.8f);
        return "§aKiln car unloaded: " + good + " good";
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    @Override
    protected String start(EntityPlayer p) {
        if (!live()) return "§cNo power";
        if (castWare >= 0) return "§eCasting " + WARE[castWare];
        if (dryer.size() >= DRYER) return "§eThe drying room is full";
        return cast(p);
    }

    @Override protected String stop(EntityPlayer p) { ctl.set("k_auto", 0); return "§eAUTO off - the kiln finishes its program"; }

    @Override
    protected String act(String id, EntityPlayer p) {
        switch (id) {
            case "mix": return mix(p);
            case "cast": return cast(p);
            case "demould": return demould(p);
            case "glaze": return glaze(p);
            case "load": return loadCar(p);
            case "fire": return fire(p);
            case "unload": return unload(p);
            case "drain": { double l = slipL; slipL = 0; return "§7Slip tank drained (" + Math.round(l) + " L)"; }
            case "kilnstop": if (phase == 1 || phase == 2) { phase = 3; event("KILN PROGRAM ABORTED (" + who(p) + ") - cooling"); return "§eKiln program aborted - cooling at the set rate"; } return "§7Kiln not heating";
            default: return null;
        }
    }

    @Override protected void onEstop() { if (phase == 1 || phase == 2) { phase = 3; note("E-STOP - kiln elements off, cooling"); } }

    // ---- panel + screen --------------------------------------------------------------------------------------------------
    void panel(boolean on) {
        put("runl", on && (castWare >= 0 || phase == 1 || phase == 2 || !dryer.isEmpty())); put("castl", on && castWare >= 0); put("castok", on && castWare >= 0 && castWare != 3 && castT >= castMin); put("dryl", on && !dryer.isEmpty()); put("boothl", on && ctl.get("k_booth") == 1);
        put("rampl", on && phase == 1); put("soakl", on && phase == 2); put("cooll", on && phase == 3); put("donel", on && phase == 4); put("quartzl", on && kilnT > 500 && kilnT < 650 && (phase == 1 || phase == 3));
        put("drfast", on && !dryer.isEmpty() && dryRate > minCrack()); put("slipl", on && slipSg >= 1.75 && slipSg <= 1.82 && slipL > 0);
        for (int i = 0; i < DRYER; i++) put("dr" + i, on && i < dryer.size() ? (dryer.get(i)[2] > 8 ? 3 : 2) : 0);
        for (int i = 0; i < CAR; i++) put("car" + i, on && i < car.size() ? (phase == 1 || phase == 2 ? 1 : phase == 4 ? 2 : 3) : 0);
        put("g_kiln", (int) Math.round(Math.min(100, kilnT / 14))); put("g_slip", (int) Math.round(Math.min(100, slipL / 80 * 100))); put("g_sg", (int) Math.round(Math.max(0, Math.min(100, (slipSg - 1.6) / 0.3 * 100))));
        put("g_mould", (int) Math.round(mouldWet * 100)); put("g_dry", (int) Math.round(Math.min(100, dryRate / 8 * 100))); put("g_cast", castWare >= 0 && castWare != 3 ? (int) Math.round(Math.min(100, castT / Math.max(1, castMin) * 100)) : 0);
        text("d_slip", fmt("SLIP %.0fL SG %.3f", slipL, slipSg));
        text("d_cast", castWare < 0 ? "MOULD " + WARE[ware()] + " READY" : castWare == 3 ? "PRESS" : fmt("%s %.0f/%.0fMIN %.1fMM", WARE[castWare], castT, castMin, wall(castT, slipSg, mouldWet)));
        text("d_dry", fmt("DRY %d/%d %.1f%%/H", dryer.size(), DRYER, dryRate));
        text("d_glaze", fmt("RACK %d GLZ %d", rack.size() - rackGlazed(), rackGlazed()));
        text("d_kiln", new String[]{"KILN IDLE ", "RAMP ", "SOAK ", "COOL ", "UNLOAD "}[phase] + fmt("%.0fC", kilnT));
        text("d_prog", fmt("%d/H %dC %dM", RAMP[ix("s_ramp", 5)], PEAK[ix("s_peak", 5)], SOAK[ix("s_soak", 4)]));
        text("d_made", fmt("GOOD %d REJ %d", made, scrapped));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Porcelain Works " + tag(), new String[]{"§7kiln idle", "§cRAMP", "§6SOAK", "§bCOOL", "§aUNLOAD"}[phase] + fmt(" §f%.0f °C · dryer %d · rack %d · car %d · good %d rej %d", kilnT, dryer.size(), rack.size(), car.size(), made, scrapped), page,
                "MIMIC", "SLIP + CAST", "DRYER + GLAZE", "KILN", "QC", "BUS", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                s.line(fmt("§7Slip tank §f%.0f L §7at SG §f%.3f §7(1.75-1.82) · next batch with §f%.1f L §7water -> SG %.3f", slipL, slipSg, WATER[ix("s_water", 4)], sg(WATER[ix("s_water", 4)])));
                s.line(fmt("§7Mould wetness §f%.0f %% §7(slower casting) · %s §7cast §f%d min §7-> wall §f%.1f mm §7(%s %.0f-%.0f)", mouldWet * 100, WARE[ware()], CAST_MIN[ix("s_cast", 4)], wall(CAST_MIN[ix("s_cast", 4)], slipSg, mouldWet), WARE[ware()], WALL[ware()][0], WALL[ware()][1]));
                if (castWare >= 0 && castWare != 3) s.bar("WALL", wall(castT, slipSg, mouldWet), 14, wall(castT, slipSg, mouldWet) < WALL[castWare][0] ? A : wall(castT, slipSg, mouldWet) > WALL[castWare][1] ? R : G, fmt("%.1f mm after %.0f min", wall(castT, slipSg, mouldWet), castT));
                s.bar("SLIP", slipL, 80, slipL < 10 ? A : G, fmt("%.0f L", slipL));
                s.button("s_water", "WATER " + WATER[ix("s_water", 4)] + "L", Pg.BLUE).button("mix", "MIX SLIP", Pg.AMBER).button("s_ware", WARE[ware()], Pg.PURPLE).button("s_cast", CAST_MIN[ix("s_cast", 4)] + " MIN", Pg.BLUE)
                        .button("cast", "CAST / PRESS", Pg.GREEN).button("demould", "DEMOULD", Pg.AMBER).button("s_tpress", TPRESS[ix("s_tpress", 3)] + " BAR", Pg.BLUE).button("drain", "DRAIN", Pg.GREY);
            }
            case 2 -> {
                s.pen("DRY %/h", 0x60C0FF, 0, 10, minCrack() < 99 ? minCrack() : Double.NaN, tDry.get()).span("last 4 min");
                s.line(fmt("§7Drying room §f%d °C %d %% RH §7-> §f%.1f %%/h §7(crack limits: tub 2.8, toilet 3.2, sink 3.6, tiles 6)", DRYT[ix("s_dryt", 4)], RH[ix("s_rh", 4)], dryRate));
                for (double[] pc : dryer) s.line(fmt("  §f%s §7moisture §f%.1f %% §7worst rate %.1f%s", WARE[(int) pc[0]], pc[2], pc[5], pc[5] > CRACK[(int) pc[0]] ? " §cOVER LIMIT" : ""));
                s.line(fmt("§7Glaze: §f%s §7· %d coats = ~%d µm (300-500) · booth %s §7· rack: %d dry, %d glazed", GLAZE[ix("s_glaze", 3)], ix("s_coats", 4) + 1, (ix("s_coats", 4) + 1) * 150, ctl.get("k_booth") == 1 ? "§aEXTRACTING" : "§cOFF", rack.size() - rackGlazed(), rackGlazed()));
                s.button("s_dryt", DRYT[ix("s_dryt", 4)] + " °C", Pg.BLUE).button("s_rh", RH[ix("s_rh", 4)] + " % RH", Pg.BLUE).button("s_glaze", GLAZE[ix("s_glaze", 3)], Pg.PURPLE).button("s_coats", (ix("s_coats", 4) + 1) + " COATS", Pg.BLUE)
                        .button("k_booth", "BOOTH", ctl.get("k_booth") == 1 ? Pg.GREEN : Pg.GREY).button("glaze", "SPRAY", Pg.AMBER);
            }
            case 3 -> {
                s.pen("KILN °C", 0xFF8030, 0, 1400, 573, tKiln.get()).span("last 4 min");
                double peak = PEAK[ix("s_peak", 5)], soak = SOAK[ix("s_soak", 4)];
                s.line(fmt("§7Program: §f%d °C/h §7to §f%.0f °C§7, soak §f%.0f min§7, cool §f%d °C/h §7· predicted absorption §f%.2f %% §7(≤ 0.5 vitreous) · slump index §f%.2f", RAMP[ix("s_ramp", 5)], peak, soak, COOL[ix("s_cool", 3)], absorption(peak, soak), slump(peak, soak)));
                s.line(fmt("§7Through 573 °C: up %s §7· down %s §7(limits 150 / 200 °C/h)", worstUp > 150 ? "§c" + (int) worstUp : "§f" + (int) worstUp, worstDown > 200 ? "§c" + (int) worstDown : "§f" + (int) worstDown));
                for (double[] pc : car) s.line(fmt("  §fcar: %s %s §7glaze %.0f µm", WARE[(int) pc[0]], GLAZE[(int) pc[8]], pc[4]));
                s.bar("KILN", kilnT, 1400, kilnT > 500 && kilnT < 650 ? A : G, fmt("%.0f °C", kilnT));
                s.button("s_ramp", RAMP[ix("s_ramp", 5)] + " °C/H", Pg.BLUE).button("s_peak", PEAK[ix("s_peak", 5)] + " °C", Pg.PURPLE).button("s_soak", SOAK[ix("s_soak", 4)] + " MIN", Pg.BLUE).button("s_cool", "COOL " + COOL[ix("s_cool", 3)], Pg.BLUE)
                        .button("load", "LOAD CAR", Pg.AMBER).button("fire", "FIRE", Pg.RED).button("unload", "UNLOAD", Pg.GREEN).button("kilnstop", "ABORT", Pg.GREY);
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
                s.box(1, 4, 11, 12, 0x8A7A5A, "BODY/" + count(0, x -> true), "z0").box(15, 4, 12, 12, slipL > 0 ? 0xB0A080 : 0x404850, "SLIP/" + Math.round(slipL) + "L", "mix");
                s.box(30, 4, 14, 12, castWare >= 0 ? 0x30A050 : 0x404850, "MOULD/" + (castWare >= 0 ? WARE[castWare] : WARE[ware()]), castWare >= 0 ? "demould" : "cast");
                s.box(48, 4, 16, 12, dryer.isEmpty() ? 0x404850 : dryRate > minCrack() ? 0xC08010 : 0x3A7090, "DRYER/" + dryer.size() + "/" + DRYER, "");
                s.box(68, 4, 14, 12, rack.isEmpty() ? 0x404850 : 0x7A6AA0, "GLAZE/" + rackGlazed() + "/" + rack.size(), "glaze");
                s.box(20, 26, 60, 14, phase == 1 || phase == 2 ? 0xC05020 : phase == 3 ? 0x3A70B0 : phase == 4 ? 0x30A050 : 0x404850, "TUNNEL KILN/" + fmt("%.0f °C", kilnT), phase == 0 ? "fire" : phase == 4 ? "unload" : "");
                s.box(4, 28, 12, 10, car.isEmpty() ? 0x404850 : 0x8A6040, "CAR/" + car.size(), "load");
                s.box(85, 26, 13, 14, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "z2");
                s.pipe(12, 10, 15, 10, 0xB0A080, false).pipe(27, 10, 30, 10, 0xB0A080, castWare >= 0).pipe(44, 10, 48, 10, 0x909090, false).pipe(64, 10, 68, 10, 0x909090, false)
                        .pipe(75, 16, 10, 28, 0x909090, false).pipe(16, 33, 20, 33, 0x909090, phase != 0).pipe(80, 33, 85, 33, 0x909090, phase == 4);
                s.bar("KILN", kilnT, 1400, kilnT > 500 && kilnT < 650 ? A : G, fmt("%.0f °C %s", kilnT, new String[]{"idle", "ramp", "soak", "cool", "unload"}[phase]));
                s.button("s_ware", WARE[ware()], Pg.PURPLE).button("start", "CAST", Pg.GREEN).button("demould", "DEMOULD", Pg.AMBER).button("glaze", "SPRAY", Pg.AMBER).button("load", "LOAD CAR", Pg.AMBER)
                        .button("fire", "FIRE", Pg.RED).button("unload", "UNLOAD", Pg.GREEN).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Porcelain Works " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return fmt("kiln %s %.0f °C · slip %.0f L · dryer %d · rack %d · car %d · good %d rej %d", new String[]{"idle", "RAMP", "SOAK", "COOL", "UNLOAD"}[phase], kilnT, slipL, dryer.size(), rack.size(), car.size(), made, scrapped);
    }

    @Override
    protected void put10(NBTTagCompound t) {
        double[] v = {slipL, slipSg, mouldWet, castT, castMin, kilnT, fireT, worstUp, worstDown};
        for (int i = 0; i < v.length; i++) t.setDouble("pv" + i, v[i]);
        t.setInteger("castWare", castWare); t.setInteger("phase", phase);
        t.setString("dryer", enc(dryer)); t.setString("rack", enc(rack)); t.setString("car", enc(car));
        t.setIntArray("defects", defects); t.setIntArray("byWare", byWare);
    }

    @Override
    protected void get10(NBTTagCompound t) {
        if (!t.hasKey("pv0")) return;
        slipL = t.getDouble("pv0"); slipSg = t.getDouble("pv1"); mouldWet = t.getDouble("pv2"); castT = t.getDouble("pv3"); castMin = t.getDouble("pv4"); kilnT = t.getDouble("pv5"); fireT = t.getDouble("pv6"); worstUp = t.getDouble("pv7"); worstDown = t.getDouble("pv8");
        castWare = t.getInteger("castWare"); phase = Math.floorMod(t.getInteger("phase"), 5);
        dec(t.getString("dryer"), dryer); dec(t.getString("rack"), rack); dec(t.getString("car"), car);
        int[] a = t.getIntArray("defects"); System.arraycopy(a, 0, defects, 0, Math.min(a.length, defects.length));
        a = t.getIntArray("byWare"); System.arraycopy(a, 0, byWare, 0, Math.min(a.length, byWare.length));
    }

    static String enc(List<double[]> l) {
        StringBuilder b = new StringBuilder();
        for (double[] m : l) { if (b.length() > 0) b.append(';'); for (int i = 0; i < m.length; i++) b.append(i == 0 ? "" : ",").append(m[i]); }
        return b.toString();
    }
    static void dec(String s, List<double[]> l) {
        l.clear();
        if (s.isEmpty()) return;
        for (String m : s.split(";")) { String[] p = m.split(","); double[] d = new double[10]; for (int i = 0; i < Math.min(10, p.length); i++) d[i] = Double.parseDouble(p[i]); l.add(d); }
    }

    // ---- self-test ----------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (sg(4.0) < 1.75 || sg(4.0) > 1.82) bad.add(fmt("default water gives SG %.3f", sg(4.0)));
        if (sg(5.0) >= 1.75) bad.add("5 L water should be too thin");
        double w45 = wall(45, sg(4.0), 0);
        if (w45 < WALL[0][0] || w45 > WALL[0][1]) bad.add(fmt("45 min toilet wall %.1f mm", w45));
        if (wall(45, sg(4.0), 0.8) >= w45) bad.add("a wet mould should cast slower");
        if (wall(30, sg(4.0), 0) >= WALL[2][0] && wall(90, sg(4.0), 0) <= WALL[2][0]) bad.add("tub window unreachable");
        double r = dryRate(45, 50);
        if (r > CRACK[0] || r < 2) bad.add(fmt("45 °C 50 %% RH dries at %.1f %%/h (toilet limit 3.2)", r));
        if (dryRate(80, 30) <= CRACK[3] * 0.9) bad.add("80 °C 30 % RH should crack even tiles");
        if (dryRate(45, 70) > CRACK[2]) bad.add("70 % RH should be safe for a tub");
        if (absorption(1250, 60) > 0.5) bad.add(fmt("1250 °C 60 min absorption %.2f %%", absorption(1250, 60)));
        if (absorption(1180, 0) < 1.5) bad.add("1180 °C no soak should be underfired");
        if (slump(1250, 60) > 1 || slump(1310, 120) < 1.6) bad.add("slump index");
        if (dunt(150, true, 1) != 0 || dunt(400, true, 1.6) < 0.5 || dunt(200, false, 1) != 0) bad.add("dunting rule");
        List<double[]> back = new ArrayList<>(); dec(enc(Collections.singletonList(new double[]{2, 2, 0.5, 9.1, 410, 2.6, -1, 0, 1, 0})), back);
        if (back.size() != 1 || back.get(0)[4] != 410 || back.get(0)[6] != -1) bad.add("piece save / load");
        return bad;
    }
}
