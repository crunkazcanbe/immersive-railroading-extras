package com.dogpound.railmap.stn7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.economy.PassengerData;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.server.StationData;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * Station Energy Management Desk (batch 7 #67). Every station machine on mains (depot.Mains: lamps, shelter heaters,
 * lifts, escalators, kiosks, vending, toilets, chargers ...) within reach is metered by its load group, and switched by
 * the desk: each group's selector is ON / AUTO / OFF. AUTO follows the energy-saving schedule:
 * <pre>
 *   LIGHTING   on at night inside service hours (and while it is raining)
 *   HVAC       heaters / fans inside service hours
 *   LIFTS      lifts + escalators inside service hours
 *   SHOPS      kiosks, vending, toilets, offices: service hours less an hour each end
 *   CHARGING   chargers only off-peak (22-07), never in the tariff peaks
 * </pre>
 * The DEMAND LIMIT sheds whole groups (charging, then shops, then HVAC, then lighting - never lifts) while the station
 * draws more than the limit, and restores them one at a time once it is 15 % under. Life-safety loads (emergency
 * lighting, help points, PIS / PA, security, doors, crowd panels, fire gear) are never switched. A switched-off machine
 * really has no mains: it goes dark / stops (depot.Mains asks {@link #off}). With no 12 V the desk fails safe: nothing
 * is switched off. ALL ON overrides everything for an hour (cleaning, events).
 */
public class TileEnergyDesk extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final com.dogpound.railmap.ctl.Drawers drawers = new com.dogpound.railmap.ctl.Drawers(this, new String[]{"dr1", "dr2"}, new String[]{"Meter log drawer", "Fuses + spares cupboard"}, new int[]{9, 18});
    @Override public net.minecraft.inventory.IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); }

    public static final String[] GRP = {"light", "hvac", "lift", "shop", "chg"};
    public static final String[] GRP_N = {"LIGHTING", "HVAC", "LIFTS", "SHOPS", "CHARGING"};
    static final int OTHER = 5;
    static final int[] SHED_ORDER = {4, 3, 1, 0};
    static final int[] OPEN_H = {5, 6, 7, 4}, CLOSE_H = {24, 23, 22, 25};
    static final int[] LIMIT_KW = {0, 20, 40, 80, 160};

    // ---- the hook depot.Mains calls ---------------------------------------------------------------------------------
    private static final Map<Integer, Map<Long, TileEnergyDesk>> DESKS = new HashMap<>();

    /** the load group of a station machine by its name (OTHER = not switched; -1 = life safety, never switched) */
    public static int group(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.contains("emergency") || n.contains("help") || n.contains("pis") || n.startsWith("pa ") || n.contains(" pa ") || n.contains("security") || n.contains("crowd")
                || n.contains("door") || n.contains("fire") || n.contains("alarm") || n.contains("cctv") || n.contains("camera") || n.contains("signal") || n.contains("exit sign")) return -1;
        if (n.contains("charg") || n.contains("ev point") || n.contains("scooter")) return 4;
        if (n.contains("lift") || n.contains("escalator") || n.contains("travelator")) return 2;
        if (n.contains("heater") || n.contains("hvac") || n.contains("fan") || n.contains("vent") || n.contains("air con") || n.contains("heating")) return 1;
        if (n.contains("lamp") || n.contains("light") || n.contains("lumin") || n.contains("canopy") || n.contains("flood") || n.contains("sign")) return 0;
        if (n.contains("kiosk") || n.contains("vending") || n.contains("shop") || n.contains("cafe") || n.contains("toilet") || n.contains("office") || n.contains("locker")
                || n.contains("counter") || n.contains("bag") || n.contains("buffet") || n.contains("bar ") || n.contains("ticket machine") || n.contains("photo")) return 3;
        return OTHER;
    }

    /**
     * depot.Mains, once a second for every machine on mains: true = a desk in reach has it switched off right now. Every
     * desk in reach also meters it (what it asks for, and whether it got it).
     */
    public static boolean off(World w, BlockPos p, String name, long load) {
        if (w == null || w.isRemote) return false;
        Map<Long, TileEnergyDesk> m = DESKS.get(w.provider.getDimension());
        if (m == null || m.isEmpty()) return false;
        int g = group(name);
        boolean off = false;
        double r2 = (double) Stn7Config.energyRadius * Stn7Config.energyRadius;
        for (Iterator<TileEnergyDesk> it = m.values().iterator(); it.hasNext(); ) {
            TileEnergyDesk d = it.next();
            if (d.isInvalid() || d.getWorld() != w) { it.remove(); continue; }
            if (d.getPos().distanceSq(p) > r2 || d.getPos().equals(p)) continue;
            boolean o = d.wantsOff(g);
            off |= o;
            d.meter(g, load, o);
        }
        return off;
    }

    static void clearAll() { DESKS.clear(); }

    // ---- state ------------------------------------------------------------------------------------------------------
    final double[] accW = new double[6], accDemW = new double[6], lastW = new double[6], lastDemW = new double[6];
    final int[] accN = new int[6], lastN = new int[6], accOff = new int[6], lastOff = new int[6];
    int shed;                  // how many groups of SHED_ORDER are shed by the demand limit
    int overS, underS;
    long overrideUntil;
    double kwhDay, kwhYesterday, kwhTotal;
    long costDay, costYesterday;
    long day = -1;
    final boolean[] wasOff = new boolean[5];
    double costAcc;

    public TileEnergyDesk() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Energy desk " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V - fails safe (nothing switched)" : String.format(Locale.ROOT, "%.1f kW · %.1f kWh today · %s", totalKw(), kwhDay, shed > 0 ? "SHEDDING " + shed : "within limit"); }
    @Override public int wiredLamp() { return !live() ? 3 : shed > 0 ? 2 : 1; }

    @Override
    public void validate() {
        super.validate();
        if (world != null && !world.isRemote) DESKS.computeIfAbsent(world.provider.getDimension(), k -> new HashMap<>()).put(pos.toLong(), this);
    }

    @Override public void invalidate() { super.invalidate(); if (world != null) { Map<Long, TileEnergyDesk> m = DESKS.get(world.provider.getDimension()); if (m != null) m.remove(pos.toLong()); } }
    @Override public void onChunkUnload() { super.onChunkUnload(); invalidate(); }

    int sel(int g) { return Math.floorMod(ctl.get("s_" + GRP[g]), 3); }   // 0 ON, 1 AUTO, 2 OFF
    int hour() { return PassengerData.hour(world); }
    int openH() { return OPEN_H[Math.floorMod(ctl.get("s_open"), OPEN_H.length)]; }
    int closeH() { return CLOSE_H[Math.floorMod(ctl.get("s_close"), CLOSE_H.length)]; }
    int limitKw() { return LIMIT_KW[Math.floorMod(ctl.get("s_limit"), LIMIT_KW.length)]; }

    static boolean inHours(int h, int open, int close) {
        if (close > 24) return true;                   // 24 h service
        return h >= open && h < close;
    }

    static boolean peak(int h) { return h >= 7 && h < 10 || h >= 16 && h < 19; }

    /** the schedule: is the group wanted on now (AUTO) */
    boolean scheduleOn(int g) {
        int h = hour(), o = openH(), c = closeH();
        boolean open = inHours(h, o, c);
        switch (g) {
            case 0: return open && (!world.isDaytime() || world.isRaining());
            case 1: case 2: return open;
            case 3: return c > 24 || inHours(h, o + 1, c - 1);
            case 4: return !peak(h) && (h >= 22 || h < 7);
            default: return true;
        }
    }

    /** is this group switched off right now (fails safe: no 12 V / config off / override = nothing off) */
    boolean wantsOff(int g) {
        if (g < 0 || g >= 5 || !Stn7Config.energySwitching || !powered()) return false;
        if (world.getTotalWorldTime() < overrideUntil) return false;
        if (sel(g) == 2) return true;
        for (int i = 0; i < shed && i < SHED_ORDER.length; i++) if (SHED_ORDER[i] == g) return true;
        return sel(g) == 1 && !scheduleOn(g);
    }

    void meter(int g, long load, boolean off) {
        int k = g < 0 ? OTHER : g;
        double w = load * Elec.W_PER_FE_T / 20.0;
        accDemW[k] += w;
        accN[k]++;
        if (off) accOff[k]++; else accW[k] += w;
    }

    double totalKw() { double s = 0; for (double v : lastW) s += v; return s / 1000; }
    double demandKw() { double s = 0; for (double v : lastDemW) s += v; return s / 1000; }

    @Override
    protected void serverTick() {
        if (age % 20 != 7) return;
        if (!DESKS.containsKey(world.provider.getDimension()) || !DESKS.get(world.provider.getDimension()).containsKey(pos.toLong())) validate();
        mainsTick(live() ? 250 : 0);
        System.arraycopy(accW, 0, lastW, 0, 6); System.arraycopy(accDemW, 0, lastDemW, 0, 6);
        System.arraycopy(accN, 0, lastN, 0, 6); System.arraycopy(accOff, 0, lastOff, 0, 6);
        Arrays.fill(accW, 0); Arrays.fill(accDemW, 0); Arrays.fill(accN, 0); Arrays.fill(accOff, 0);
        boolean on = live();
        long d = world.getWorldTime() / 24000L;
        if (day != d) { if (day >= 0) { kwhYesterday = kwhDay; costYesterday = costDay; event(String.format(Locale.ROOT, "DAY END: %.1f kWh, cost %s", kwhDay, com.dogpound.railmap.economy.Coins.fmt(costDay))); } day = d; kwhDay = 0; costDay = 0; }
        double kw = totalKw();
        double kwh = kw / 3600.0 * 72;                                     // a game second is 72 real-world seconds of station time (20 min day)
        kwhDay += kwh; kwhTotal += kwh;
        costAcc += kwh * (peak(hour()) ? Stn7Config.peakCents : Stn7Config.offPeakCents);
        if (costAcc >= 1) { long c = (long) costAcc; costDay += c; costAcc -= c; }
        // demand limit: shed a group every 5 s over, restore one every 30 s 15 % under
        int lim = limitKw();
        if (on && lim > 0 && Stn7Config.energySwitching) {
            double have = demandKw();
            if (kw > lim) { overS++; underS = 0; if (overS >= 5 && shed < SHED_ORDER.length) { shed++; overS = 0; event(String.format(Locale.ROOT, "DEMAND %.1f kW > LIMIT %d kW - SHED %s", kw, lim, GRP_N[SHED_ORDER[shed - 1]])); PackSounds.play(world, pos, "grid.contactor_open", 0.7f, 1f); } }
            else if (shed > 0 && have < lim * 0.85) { underS++; overS = 0; if (underS >= 30) { event("DEMAND BACK UNDER LIMIT - RESTORE " + GRP_N[SHED_ORDER[shed - 1]]); shed--; underS = 0; PackSounds.play(world, pos, "grid.contactor_close", 0.7f, 1f); } }
            else { overS = 0; underS = 0; }
        } else if (shed > 0) { event("DEMAND LIMIT OFF - all groups restored"); shed = 0; }
        standing("shed", on && shed > 0, AlarmManager.Cat.POWER, AlarmManager.Sev.MINOR, "ENERGY DESK " + at() + ": demand limit shedding " + shed + " load group(s)");
        // the lamps, displays and dials
        for (int g = 0; g < 5; g++) {
            boolean off = wantsOff(g);
            if (off != wasOff[g] && lastN[g] > 0) event(GRP_N[g] + (off ? " SWITCHED OFF" : " SWITCHED ON") + " (" + lastN[g] + " machines)");
            wasOff[g] = off;
            boolean shedG = false; for (int i = 0; i < shed; i++) shedG |= SHED_ORDER[i] == g;
            put("on_" + GRP[g], on && !off && lastN[g] > 0);
            put("off_" + GRP[g], on && off);
            put("shed_" + GRP[g], on && shedG);
            text("kw_" + GRP[g], on ? String.format(Locale.ROOT, "%.1f", lastW[g] / 1000) : "");
            text("n_" + GRP[g], on ? lastN[g] - lastOff[g] + "/" + lastN[g] : "");
            put("s_" + GRP[g], sel(g));
        }
        put("pwr", powered()); put("sup", on);
        put("peak", on && peak(hour())); put("night", on && !world.isDaytime()); put("limit", on && shed > 0); put("ovr", on && world.getTotalWorldTime() < overrideUntil);
        boolean eco = true; for (int g = 0; g < 5; g++) eco &= sel(g) == 1; put("eco", on && eco);
        put("g_kw", on ? (int) Math.round(kw) : 0); put("g_lim", on ? lim : 0);
        text("kwt", on ? String.format(Locale.ROOT, "%.1f", kw) : "");
        text("kwh", on ? String.format(Locale.ROOT, "%.0f", kwhDay) : "");
        text("cost", on ? com.dogpound.railmap.economy.Coins.fmt(costDay) : "");
        text("clock", on ? com.dogpound.railmap.depot.DepotClock.hhmm(world) : "");
        text("line", on ? (world.getTotalWorldTime() < overrideUntil ? "ALL ON OVERRIDE" : shed > 0 ? "SHEDDING " + GRP_N[SHED_ORDER[shed - 1]] : "SERVICE " + openH() + "-" + Math.min(24, closeH())) : "");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "allon": {
                if (!powered()) return "§cNo 12 V";
                if (ctl.get("k_auth") != 1) return "§eAUTHORITY key is OFF";
                boolean was = world.getTotalWorldTime() < overrideUntil;
                overrideUntil = was ? 0 : world.getTotalWorldTime() + 1000;
                event(was ? "ALL ON override cancelled by " + who(p) : "ALL ON override (1 h) by " + who(p));
                return was ? "§7Override cancelled - schedule back in force" : "§aEverything ON for an hour";
            }
            case "eco": {
                if (!powered()) return "§cNo 12 V";
                if (ctl.get("k_auth") != 1) return "§eAUTHORITY key is OFF";
                for (int g = 0; g < 5; g++) ctl.set("s_" + GRP[g], 1);
                event("ECO SCHEDULE: every group to AUTO by " + who(p));
                return "§aEvery load group on the energy-saving schedule";
            }
            case "reset": kwhDay = 0; costDay = 0; costAcc = 0; event("Meters reset by " + who(p)); return "§7Today's kWh and cost reset";
            case "ack": return "§7" + gearState();
            default:
                if (id.startsWith("s_") && ctl.get("k_auth") != 1 && !id.equals("s_open") && !id.equals("s_close")) return "§eAUTHORITY key is OFF - the group selectors are locked";
                return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Station Energy Management Desk " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : String.format(Locale.ROOT, "§a%.1f kW", totalKw()), page, "LOADS", "SCHEDULE", "LOG");
        Long st = com.dogpound.railmap.station.StationFacilities.stationOf(world, pos);
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§fService hours %02d:00 - %s   now %s %s", openH(), closeH() > 24 ? "24 h" : String.format(Locale.ROOT, "%02d:00", closeH()), com.dogpound.railmap.depot.DepotClock.hhmm(world), peak(hour()) ? "§cPEAK TARIFF" : "§aoff-peak"));
                s.line("§7AUTO rules: LIGHTING night + open · HVAC / LIFTS open · SHOPS open -1 h each end · CHARGING 22-07 off-peak");
                for (int g = 0; g < 5; g++) s.line(String.format(Locale.ROOT, "§f%-9s §7selector %-4s  schedule %s  -> %s", GRP_N[g], new String[]{"ON", "AUTO", "OFF"}[sel(g)], scheduleOn(g) ? "§aON" : "§8OFF", wantsOff(g) ? "§cOFF" : "§aON"));
                s.line("§7Demand limit: " + (limitKw() == 0 ? "none" : limitKw() + " kW") + " · shed order CHARGING > SHOPS > HVAC > LIGHTING (lifts never)");
                s.button("eco", "ECO SCHEDULE", Scr.GREEN).button("allon", "ALL ON 1 H", Scr.AMBER);
            }
            case 2 -> logPage(s);
            default -> {
                s.line("§7Station: §f" + (st == null ? "none within 48 blocks" : StationData.get(world).names().get(st)) + "§7 · reach " + Stn7Config.energyRadius + " blocks");
                for (int g = 0; g < 6; g++) {
                    String n = g < 5 ? GRP_N[g] : "OTHER/SAFETY";
                    s.bar(n, lastW[g] / 1000, Math.max(5, limitKw() > 0 ? limitKw() : 50), g < 5 && wantsOff(g) ? 0x606060 : 0x30C060,
                            String.format(Locale.ROOT, "%.1f kW of %.1f · %d on / %d", lastW[g] / 1000, lastDemW[g] / 1000, lastN[g] - lastOff[g], lastN[g]));
                }
                s.line(String.format(Locale.ROOT, "§fTotal §e%.1f kW§f (demand %.1f) · today %.1f kWh %s · yesterday %.1f kWh %s", totalKw(), demandKw(), kwhDay,
                        com.dogpound.railmap.economy.Coins.fmt(costDay), kwhYesterday, com.dogpound.railmap.economy.Coins.fmt(costYesterday)));
                s.button("reset", "RESET METERS", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) { drawers.write(t); t.setInteger("shed", shed); t.setLong("ovr", overrideUntil); t.setDouble("kwhD", kwhDay); t.setDouble("kwhY", kwhYesterday); t.setDouble("kwhT", kwhTotal); t.setLong("costD", costDay); t.setLong("costY", costYesterday); t.setLong("day", day); }
    @Override protected void restore(NBTTagCompound t) { drawers.read(t); shed = t.getInteger("shed"); overrideUntil = t.getLong("ovr"); kwhDay = t.getDouble("kwhD"); kwhYesterday = t.getDouble("kwhY"); kwhTotal = t.getDouble("kwhT"); costDay = t.getLong("costD"); costYesterday = t.getLong("costY"); day = t.hasKey("day") ? t.getLong("day") : -1; }
}
