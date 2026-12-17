package com.dogpound.railmap.env7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.steam.TileWaterColumn;
import com.dogpound.railmap.weather.Weather;
import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;

import java.util.*;

/**
 * Water Treatment Plant Desk (batch 7 #99): the operator's desk of a small conventional works - raw water pump on the
 * water beside the plant, coagulant dosing, a clarifier, two rapid gravity filters, lime dosing (pH and softening), UV
 * disinfection, a 200 m³ clear-water tank and two high-lift pumps on the treated-water main. The main really supplies
 * every Water Column (its tank, with the softened hardness that goes on to the boilers' scale) and every factory Water
 * Inlet (water towers) within Env7Config.mainRange blocks.
 * <ul>
 *   <li>raw turbidity from the source (swamp, river, sea) and the rain on the catchment; raw pH and hardness from the biome;</li>
 *   <li>clarifier removal peaks at the right coagulant dose for the turbidity (jar-test curve) - too little or too much both fail;</li>
 *   <li>filters load up (head loss / pressure) with what the clarifier lets through; over 2.4 m they break through;
 *   BACKWASH (60 s, 30 L/s of treated water, the air blower) cleans them - AUTO at 2.0 m;</li>
 *   <li>off-spec water (over 1 NTU, pH outside 6.5-8.5, UV off) is DIVERTED to waste, never to the tank.</li>
 * </ul>
 * Coagulant is fed as clay (10 kg a ball), lime as bone meal (5 kg each): CHEM FILL with them in hand. 12 V + 480 V.
 */
public class TileWaterPlant extends P7Tile {
    static final int TANK = 200_000;
    static final int[] FLOW = {50, 100, 200, 400}, DOSE = {0, 10, 20, 30, 40}, LIME = {0, 5, 10, 20};
    static final double HL_CLEAN = 0.3, HL_BREAK = 2.4, HL_AUTO = 2.0, HL_K = 1e-5;

    double tank, coagKg = 200, limeKg = 100, delivered, ntuRaw, ntuClar, ntuOut, phOut, hardOut, uvHours;
    final double[] hl = {HL_CLEAN, HL_CLEAN};
    final int[] bwT = new int[2];
    boolean rawOn, offspec, dry, p1, p2, tankFull;
    int consumers;
    final transient List<Long> mainTaps = new ArrayList<>();
    double lastDeliv;

    public TileWaterPlant() { super(new Supply(Elec.Level.AC480)); }

    @Override public String wiredName() { return "Water treatment desk " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : String.format(Locale.ROOT, "%s · %.1f NTU out · pH %.1f · tank %.0f m³ · delivered %.0f m³%s", rawOn ? (offspec ? "OFF-SPEC (diverting)" : "PRODUCING") : "raw pump stopped", ntuOut, phOut, tank / 1000, delivered / 1000, mains.ok ? "" : " · NO SUPPLY"); }
    @Override public int wiredLamp() { return !live() ? 3 : offspec || dry ? 2 : 1; }

    int flow() { return FLOW[Math.floorMod(ctl.get("s_flow"), FLOW.length)]; }
    int dose() { return coagKg > 0 ? DOSE[Math.floorMod(ctl.get("s_dose"), DOSE.length)] : 0; }
    int lime() { return limeKg > 0 ? LIME[Math.floorMod(ctl.get("s_lime"), LIME.length)] : 0; }
    int hlMode() { return Math.floorMod(ctl.get("s_hl"), 3); }
    boolean bwAuto() { return ctl.get("s_bw") == 1; }
    boolean uv() { return ctl.get("s_uv") == 1; }

    /** water blocks the raw pump can draw on (a pond, a river beside the plant) */
    int source() {
        int n = 0;
        for (BlockPos q : BlockPos.getAllInBoxMutable(pos.add(-3, -3, -3), pos.add(3, 1, 3))) if (world.getBlockState(q).getMaterial() == Material.WATER) n++;
        return n;
    }

    static double rawNtu(Biome b, int precip, double cellWaterMm) {
        String n = String.valueOf(b.getRegistryName()).toLowerCase(Locale.ROOT);
        double base = n.contains("swamp") ? 35 : n.contains("river") ? 12 : n.contains("ocean") || n.contains("beach") ? 6 : 8;
        return base + precip * 15 + cellWaterMm / 10;
    }
    static double rawPh(Biome b) { String n = String.valueOf(b.getRegistryName()).toLowerCase(Locale.ROOT); return n.contains("swamp") ? 6.3 : n.contains("desert") || n.contains("mesa") ? 7.9 : 7.2; }
    static int rawPpm(Biome b) {                      // the same hardness the water column reads off its biome
        double rain = b.getRainfall(), temp = b.getDefaultTemperature();
        return (int) Math.max(40, Math.min(450, 60 + 330 * (1 - rain) * (temp > 1.5 ? 1.2 : temp < 0.3 ? 0.6 : 1)));
    }
    /** the jar-test curve: fraction of turbidity the clarifier takes out at a coagulant dose (mg/L) for a raw turbidity */
    static double removal(double ntu, double dose) {
        double opt = 5 + 0.6 * ntu;
        return Math.max(0.2, 0.95 * Math.exp(-Math.pow((dose - opt) / (0.5 * opt + 5), 2)));
    }
    static double filterOut(double clar, double headloss) { return clar * (headloss > HL_BREAK ? 0.4 : 0.03); }
    static double ph(double raw, double dose, double lime) { return raw - 0.012 * dose + 0.05 * lime; }
    static boolean onSpec(double ntu, double ph, boolean uv) { return ntu <= 1.0 && ph >= 6.5 && ph <= 8.5 && uv; }

    void findTaps() {
        mainTaps.clear();
        double r2 = (double) Env7Config.mainRange * Env7Config.mainRange;
        for (TileEntity e : new ArrayList<>(world.loadedTileEntityList)) {
            if (e.isInvalid() || e.getPos().distanceSq(pos) > r2) continue;
            if (e instanceof TileWaterColumn) { mainTaps.add(e.getPos().toLong()); continue; }
            net.minecraft.util.ResourceLocation id = world.getBlockState(e.getPos()).getBlock().getRegistryName();
            if (id != null && id.getPath().equals("water_inlet") && handler(e) != null) mainTaps.add(e.getPos().toLong());
        }
        mainTaps.sort(Comparator.comparingDouble(l -> BlockPos.fromLong(l).distanceSq(pos)));
        consumers = mainTaps.size();
    }

    static IFluidHandler handler(TileEntity e) {
        for (EnumFacing f : EnumFacing.values()) if (e.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, f)) return e.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, f);
        return e.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, null) ? e.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, null) : null;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 15) return;
        if (age % 600 == 15 || mainTaps.isEmpty() && age % 200 == 15) findTaps();
        boolean on = live() && ctl.get("m_estop") == 0;
        Biome b = world.getBiome(pos);
        com.dogpound.railmap.weather.WeatherData.Cell c = Weather.cell(world, pos);
        int precip = Weather.on() ? c.precip : world.isThundering() ? 3 : world.isRaining() ? 2 : 0;
        ntuRaw = rawNtu(b, precip, Weather.on() ? c.water : 0);

        // raw pump: AUTO tank control 95 % stop / 80 % start
        int src = source();
        boolean wasDry = dry;
        dry = rawOn && src < 8;
        if (dry && !wasDry) trip("dry", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "WATER WORKS " + at() + " RAW PUMP DRY-RUN - no water source (needs 8+ water blocks within 3)");
        if (tank >= TANK * 0.95) tankFull = true; else if (tank < TANK * 0.8) tankFull = false;
        boolean rawRun = on && rawOn && !dry && !tankFull;
        // filters
        for (int i = 0; i < 2; i++) {
            if (bwT[i] > 0) { if (on) { bwT[i]--; tank = Math.max(0, tank - 30); if (bwT[i] == 0) { hl[i] = HL_CLEAN; event("FILTER " + (i + 1) + " BACKWASH COMPLETE"); } } else bwT[i] = 0; }
            else if (on && bwAuto() && hl[i] >= HL_AUTO && bwT[1 - i] == 0) startBw(i, "AUTO at " + String.format(Locale.ROOT, "%.1f m", hl[i]));
        }
        int online = (bwT[0] == 0 ? 1 : 0) + (bwT[1] == 0 ? 1 : 0);
        double q = rawRun && online > 0 ? flow() : 0;
        int dose = dose(), lime = lime();
        ntuClar = ntuRaw * (1 - removal(ntuRaw, dose));
        double worstHl = 0;
        for (int i = 0; i < 2; i++) if (bwT[i] == 0) { hl[i] += ntuClar * (q / online) * HL_K; worstHl = Math.max(worstHl, hl[i]); }
        ntuOut = q > 0 ? filterOut(ntuClar, worstHl) : 0;
        phOut = ph(rawPh(b), dose, lime);
        hardOut = rawPpm(b) * (1 - Math.min(0.7, lime / 30.0));
        boolean uvOn = uv() && on;
        if (uvOn && q > 0) uvHours += 1 / 50.0;
        boolean was = offspec;
        offspec = q > 0 && !onSpec(ntuOut, phOut, uvOn);
        if (offspec && !was) event(String.format(Locale.ROOT, "OFF-SPEC: %.2f NTU, pH %.1f, UV %s - DIVERTED TO WASTE", ntuOut, phOut, uvOn ? "on" : "OFF"));
        if (!offspec && was) event("back on spec - into the clear-water tank");
        if (q > 0 && !offspec) tank = Math.min(TANK, tank + q);
        if (q > 0) { coagKg = Math.max(0, coagKg - dose * q / 1e6); limeKg = Math.max(0, limeKg - lime * q / 1e6); }

        // high-lift pumps to the main
        int hm = hlMode();
        double avail = 0;
        if (on && hm > 0 && tank > 1000) avail = Math.min(tank, 300);        // two high-lift pumps, 150 L/s each
        double sent = 0;
        int ppm = (int) Math.round(hardOut);
        for (long l : mainTaps) {
            if (sent >= avail) break;
            BlockPos tp = BlockPos.fromLong(l);
            if (!world.isBlockLoaded(tp)) continue;
            TileEntity e = world.getTileEntity(tp);
            int want = (int) Math.min(250, avail - sent);
            int got = 0;
            if (e instanceof TileWaterColumn col) got = col.fromMains(want, ppm);
            else if (e != null) { IFluidHandler h = handler(e); if (h != null) got = h.fill(new FluidStack(FluidRegistry.WATER, want), true); }
            sent += got;
        }
        tank -= sent; delivered += sent; lastDeliv = sent;
        p1 = sent > 0 || hm == 2 && on && tank > 1000; p2 = sent > 150 || hm == 2 && on && tank > 1000;

        double w = (rawRun ? 15_000 * flow() / 100.0 : 0) + (uvOn ? 3000 : 0) + (bwT[0] > 0 || bwT[1] > 0 ? 11_000 : 0) + (p1 ? 30_000 : 0) + (p2 ? 30_000 : 0) + 500;
        double share = mainsTick(live() ? w : 0);
        postLoad(live() ? w * Math.min(1, share) : 0);
        if (live() && share < 0.5 && (rawOn || hm > 0)) { rawOn = false; trip("supply", AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, "WATER WORKS " + at() + " PUMPS STOPPED - supply too weak (" + Math.round(share * 100) + " %)"); }

        standing("offspec", powered() && offspec, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "WATER WORKS %s OFF-SPEC %.2f NTU pH %.1f - diverting", at(), ntuOut, phOut));
        standing("low", powered() && tank < TANK * 0.1 && consumers > 0, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "WATER WORKS " + at() + " CLEAR-WATER TANK LOW");
        standing("chem", powered() && (coagKg < 50 || limeKg < 20), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "WATER WORKS " + at() + " CHEMICALS LOW (coagulant " + Math.round(coagKg) + " kg, lime " + Math.round(limeKg) + " kg)");
        standing("brk", powered() && (hl[0] > HL_BREAK || hl[1] > HL_BREAK), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "WATER WORKS " + at() + " FILTER BREAKTHROUGH - backwash");
        lamps(rawRun, uvOn);
    }

    void startBw(int i, String why) { bwT[i] = 60; event("FILTER " + (i + 1) + " BACKWASH - " + why); }

    void lamps(boolean rawRun, boolean uvOn) {
        boolean p = powered();
        put("pwr", p); put("sup", p && mains.ok); put("raw", p && rawRun); put("dry", p && dry); put("p1", p && p1); put("p2", p && p2); put("uv", p && uvOn);
        put("bwl1", p && bwT[0] > 0); put("bwl2", p && bwT[1] > 0); put("offspec", p && offspec); put("lowtank", p && tank < TANK * 0.1); put("cheml", p && (coagKg < 50 || limeKg < 20));
        put("auto", p && bwAuto()); put("brk", p && (hl[0] > HL_BREAK || hl[1] > HL_BREAK)); put("est", p && ctl.get("m_estop") == 1);
        put("tankg", (int) Math.round(tank * 100 / TANK)); put("ntug", (int) Math.round(Math.min(50, ntuOut * 10))); put("phg", (int) Math.round(phOut * 10));
        put("hlg1", (int) Math.round(hl[0] * 10)); put("hlg2", (int) Math.round(hl[1] * 10));
        text("flow", (rawRun ? flow() : 0) + " L/S");
        text("ntuin", String.format(Locale.ROOT, "RAW %.1f NTU", ntuRaw));
        text("ntuout", String.format(Locale.ROOT, "%.2f NTU", ntuOut));
        text("ph", String.format(Locale.ROOT, "PH %.1f", phOut));
        text("tank", String.format(Locale.ROOT, "%.0f M3", tank / 1000));
        text("hl1", bwT[0] > 0 ? "BW " + bwT[0] + "S" : String.format(Locale.ROOT, "%.0f KPA", hl[0] * 9.81));
        text("hl2", bwT[1] > 0 ? "BW " + bwT[1] + "S" : String.format(Locale.ROOT, "%.0f KPA", hl[1] * 9.81));
        text("deliv", String.format(Locale.ROOT, "%.0f M3", delivered / 1000));
        text("hard", String.format(Locale.ROOT, "%.0f PPM", hardOut));
        text("coag", String.format(Locale.ROOT, "ALUM %.0f KG", coagKg));
        text("limex", String.format(Locale.ROOT, "LIME %.0f KG", limeKg));
        text("line", !mains.ok ? "NO SUPPLY" : dry ? "RAW PUMP DRY" : offspec ? "DIVERTING" : rawRun ? "PRODUCING" : consumers + " TAPS ON MAIN");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "rawstart": {
                String l = lockedOut(p); if (l != null) return l;
                if (ctl.get("m_estop") == 1) return "§cE-STOP is in";
                if (source() < 8) return "§cNo raw water: the plant needs 8+ water blocks within 3 blocks (a pond or river)";
                rawOn = true; dry = false; AlarmManager.get(world).clear("p7:" + pos.toLong() + ":dry"); event("RAW PUMP START by " + who(p)); return "§aRaw water pump running";
            }
            case "rawstop": rawOn = false; event("RAW PUMP STOP by " + who(p)); return "§7Raw pump stopped";
            case "bw1": case "bw2": {
                String l = lockedOut(p); if (l != null) return l;
                int i = id.charAt(2) - '1';
                if (bwT[i] > 0) return "§7Filter " + (i + 1) + " already backwashing";
                if (bwT[1 - i] > 0) return "§eOne filter at a time - the other is backwashing";
                if (tank < 3000) return "§cNot enough treated water in the tank to backwash (needs 3 m³)";
                startBw(i, "by " + who(p)); return "§bFilter " + (i + 1) + " backwash - 60 s";
            }
            case "chem": {
                if (p == null) return "§cChemicals are delivered by hand";
                int clay = E7.count(p, s -> s.getItem() == Items.CLAY_BALL), bone = E7.count(p, s -> s.getItem() == Items.DYE && s.getMetadata() == 15);
                int ct = Math.min(clay, (int) ((2000 - coagKg) / 10)), bt = Math.min(bone, (int) ((1000 - limeKg) / 5));
                if (ct <= 0 && bt <= 0) return "§7Carry clay balls (coagulant, 10 kg each) or bone meal (lime, 5 kg each) - tanks hold 2000 / 1000 kg";
                if (ct > 0) { E7.take(p, s -> s.getItem() == Items.CLAY_BALL, ct); coagKg += ct * 10; }
                if (bt > 0) { E7.take(p, s -> s.getItem() == Items.DYE && s.getMetadata() == 15, bt); limeKg += bt * 5; }
                event(String.format(Locale.ROOT, "CHEMICALS delivered by %s: +%d kg coagulant, +%d kg lime", who(p), ct * 10, bt * 5));
                return String.format(Locale.ROOT, "§aCoagulant %.0f kg, lime %.0f kg", coagKg, limeKg);
            }
            case "find": findTaps(); return "§a" + consumers + " water column(s) / water inlet(s) on the main within " + Env7Config.mainRange + " blocks";
            case "ack": AlarmManager.get(world).clear("p7:" + pos.toLong() + ":dry"); AlarmManager.get(world).clear("p7:" + pos.toLong() + ":supply"); return "§7Acknowledged";
            case "m_estop":
                if (ctl.get("m_estop") == 0) { ctl.set("m_estop", 1); rawOn = false; event("E-STOP by " + who(p)); return "§cE-STOP - every pump stopped"; }
                return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Water Treatment Plant Desk " + at(), !powered() ? "§cNO 12 V" : offspec ? "§cOFF-SPEC" : rawOn ? "§aPRODUCING" : "§7STANDBY", page, "PROCESS", "FILTERS", "MAIN", "LOG");
        switch (page) {
            case 1 -> {
                for (int i = 0; i < 2; i++) s.bar("FILTER " + (i + 1), hl[i], 3, hl[i] > HL_BREAK ? 0xC03020 : hl[i] > HL_AUTO ? 0xC09020 : 0x30A050,
                        bwT[i] > 0 ? "BACKWASHING " + bwT[i] + " s" : String.format(Locale.ROOT, "head loss %.2f m (%.0f kPa) - auto backwash %.1f, breakthrough %.1f", hl[i], hl[i] * 9.81, HL_AUTO, HL_BREAK));
                s.line("§7Backwash: §f" + (bwAuto() ? "AUTO" : "MANUAL") + "  §7uses 30 L/s of treated water for 60 s + the air blower");
                s.button("bw1", "BACKWASH F1", Scr.BLUE).button("bw2", "BACKWASH F2", Scr.BLUE);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7High-lift: §f%s  §7delivered: §f%.1f m³ §7(%.0f L/s now)  §7hardness %s%.0f ppm", new String[]{"OFF", "AUTO", "HAND"}[hlMode()], delivered / 1000, lastDeliv, "§f", hardOut));
                int k = 0;
                for (long l : mainTaps) {
                    if (k++ >= 10) break;
                    BlockPos b = BlockPos.fromLong(l);
                    TileEntity e = world.isBlockLoaded(b) ? world.getTileEntity(b) : null;
                    s.line(String.format(Locale.ROOT, "§7%s §fat %d %d %d §7(%.0f blocks)", e instanceof TileWaterColumn ? "Water column" : "Water inlet", b.getX(), b.getY(), b.getZ(), Math.sqrt(b.distanceSq(pos))));
                }
                if (mainTaps.isEmpty()) s.line("§7Nothing on the main within " + Env7Config.mainRange + " blocks (water columns, factory water inlets)");
                s.button("find", "FIND TAPS", Scr.BLUE);
            }
            case 3 -> logPage(s);
            default -> {
                s.bar("RAW TURBIDITY", ntuRaw, 100, 0x8a6a40, String.format(Locale.ROOT, "%.1f NTU raw -> %.1f clarified (dose %d mg/L, best %.0f)", ntuRaw, ntuClar, dose(), 5 + 0.6 * ntuRaw));
                s.bar("FILTERED", ntuOut, 2, ntuOut > 1 ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.2f NTU (limit 1.0)", ntuOut));
                s.bar("PH", phOut, 14, phOut < 6.5 || phOut > 8.5 ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "pH %.2f (6.5-8.5), lime %d mg/L", phOut, lime()));
                s.bar("CLEAR WATER", tank, TANK, tank < TANK * 0.1 ? 0xC03020 : 0x3070C0, String.format(Locale.ROOT, "%.0f of %d m³", tank / 1000, TANK / 1000));
                s.line(String.format(Locale.ROOT, "§7Coagulant §f%.0f kg  §7lime §f%.0f kg  §7UV §f%s §7(%.0f lamp h)  §7source §f%d water blocks", coagKg, limeKg, uv() ? "ON" : "OFF", uvHours, source()));
                s.button("rawstart", "RAW START", Scr.GREEN).button("rawstop", "RAW STOP", Scr.GREY).button("chem", "CHEM FILL", Scr.AMBER);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        t.setDouble("tank", tank); t.setDouble("coag", coagKg); t.setDouble("lime", limeKg); t.setDouble("deliv", delivered); t.setDouble("uvh", uvHours);
        t.setDouble("hl0", hl[0]); t.setDouble("hl1", hl[1]); t.setBoolean("raw", rawOn);
    }
    @Override protected void restore(NBTTagCompound t) {
        tank = t.getDouble("tank"); coagKg = t.hasKey("coag") ? t.getDouble("coag") : 200; limeKg = t.hasKey("lime") ? t.getDouble("lime") : 100; delivered = t.getDouble("deliv"); uvHours = t.getDouble("uvh");
        hl[0] = t.hasKey("hl0") ? t.getDouble("hl0") : HL_CLEAN; hl[1] = t.hasKey("hl1") ? t.getDouble("hl1") : HL_CLEAN; rawOn = t.getBoolean("raw");
    }
}
