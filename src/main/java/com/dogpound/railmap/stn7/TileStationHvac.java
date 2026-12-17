package com.dogpound.railmap.stn7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.economy.PassengerData;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.station.IStationFacility;
import com.dogpound.railmap.station.StationFacilities;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;

/**
 * Station HVAC Control Cabinet (batch 7 #64): the air handling plant of a station - one air handler with a supply fan,
 * a heat-pump coil (heats and cools, COP 3) and a bag filter, feeding four zones (concourse, platforms, offices ...).
 * Link a zone with the Signal Wrench: pick the block where its room sensor should sit, click the zone's button.
 * <p>
 * Each zone is a real thermal model once a second: heat lost / gained through the building to the outside (biome
 * temperature, the time of day, rain), heat from the people in it (players near the sensor + the passengers waiting at
 * the station), the fresh air its damper lets in, and what the coil puts in. CO2 builds with people and is diluted by
 * fresh air. The supply fan's power is cube-law on the air flow against the filter's pressure drop, which rises as the
 * filter loads with dirt (it chokes the air flow) - FILTER with 4 paper in hand changes it. The plant draws its real
 * load from its 208 / 240 / 480 V supply. A fire alarm nearby puts it in SMOKE CONTROL (supply off, dampers open to
 * extract). As a station facility it counts towards the station's facilities score while every zone is comfortable.
 */
public class TileStationHvac extends P7Tile implements IStationFacility, com.dogpound.railmap.block.IFurniture {
    final com.dogpound.railmap.ctl.Drawers drawers = new com.dogpound.railmap.ctl.Drawers(this, new String[]{"dr1"}, new String[]{"Spare filters cupboard"}, new int[]{9});
    @Override public net.minecraft.inventory.IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); }

    static final int Z = 4;
    static final int[] SP = {20, 22, 24, 16, 18};
    static final String[] FAN = {"AUTO", "LOW", "MED", "HIGH", "OFF"};
    static final double[] FLOW = {0, 0.6, 1.2, 2.0};       // m3/s per zone at LOW / MED / HIGH
    static final int[] DAMP = {30, 60, 100, 10};
    static final String[] MODE = {"AUTO", "HEAT", "COOL", "VENT", "OFF"};
    static final double VOL = 600, C_ZONE = 450, UA = 0.35, COIL_KW = 30, COP = 3;

    final long[] zone = new long[Z];
    final double[] temp = {18, 18, 18, 18}, co2 = {600, 600, 600, 600}, coil = new double[Z], flow = new double[Z];
    final int[] badS = new int[Z];
    double dp = 80, kw, kwh, tout = 15;
    boolean smoke, wasSmoke;
    int selZone;

    public TileStationHvac() { super(new Supply(Elec.Level.AC208, Elec.Level.AC240, Elec.Level.AC480)); java.util.Arrays.fill(zone, Long.MIN_VALUE); }

    @Override public String wiredName() { return "Station HVAC " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V" : !live() ? "supply: " + mains.what : (smoke ? "SMOKE CONTROL" : MODE[mode()]) + String.format(Locale.ROOT, " · %.1f kW · filter %.0f Pa", kw, dp); }
    @Override public int wiredLamp() { return !live() ? 3 : smoke || dp > 250 ? 2 : 1; }

    int mode() { return Math.floorMod(ctl.get("s_mode"), MODE.length); }
    boolean running() { return live() && ctl.get("k_on") == 1 && mode() != 4; }
    int sp(int z) { return SP[Math.floorMod(ctl.get("s_sp" + (z + 1)), SP.length)]; }
    int fan(int z) { return Math.floorMod(ctl.get("s_fan" + (z + 1)), FAN.length); }
    int damper(int z) { return DAMP[Math.floorMod(ctl.get("s_dmp" + (z + 1)), DAMP.length)]; }
    BlockPos sensor(int z) { return zone[z] == Long.MIN_VALUE ? null : BlockPos.fromLong(zone[z]); }

    /** outside air: the biome's temperature, warmest mid-afternoon, coolest before dawn, rain takes 3 °C off */
    static double outside(float biomeTemp, long worldTime, boolean rain) {
        double base = 4 + 18 * Math.max(-0.5f, Math.min(2f, biomeTemp));
        double h = ((worldTime + 6000) % 24000) / 1000.0;
        return base + 5 * Math.cos((h - 15) / 24 * 2 * Math.PI) - (rain ? 3 : 0);
    }

    /** one second of one zone: returns {new temp, coil kW (+heat / -cool), new co2} */
    static double[] step(double t, double co, double out, double q, double damper, double people, int mode, int sp, boolean run) {
        double fresh = q * damper / 100.0;
        double load = UA * (out - t) + people * 0.1 + 0.6 + fresh * 1.2 * (out - t);   // kW: fabric + people + lights + fresh air
        double c = 0;
        if (run && q > 0) {
            double err = sp - t, cap = COIL_KW * q / 2.0;
            boolean heat = mode == 1 || mode == 0 && err > 0.5, cool = mode == 2 || mode == 0 && err < -0.5;
            if (heat && err > 0) c = Math.min(cap, err * 4 + Math.max(0, -load));
            else if (cool && err < 0) c = -Math.min(cap, -err * 4 + Math.max(0, load));
        }
        double nt = t + (load + c) / C_ZONE * 20;                               // the zone has the heat capacity of its air + fabric
        double nco = co + (people * 5e-6 * 1e6 - fresh * (co - 420)) / VOL;
        return new double[]{nt, c, Math.max(420, nco)};
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.length() == 2 && control.charAt(0) == 'z' && Character.isDigit(control.charAt(1))) {
            int z = control.charAt(1) - '1';
            if (z < 0 || z >= Z) return null;
            if (pick.distanceSq(pos) > 64 * 64) return "§cThat is more than 64 blocks from the plant - no duct reaches it";
            zone[z] = pick.toLong();
            event("ZONE " + (z + 1) + " sensor at " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who));
            controlsChanged();
            return "§aZone " + (z + 1) + " room sensor linked at " + pick.getX() + " " + pick.getY() + " " + pick.getZ();
        }
        return null;
    }

    int people(int z, BlockPos at) {
        int n = 0;
        for (EntityPlayer p : world.playerEntities) if (p.getDistanceSq(at) < 64) n++;
        Long st = StationFacilities.stationOf(world, at);
        if (st != null) { PassengerData.Stn s = PassengerData.get(world).stn(st); if (s != null) n += (int) Math.min(400, s.waitingTotal() / Math.max(1, active()) * 0.25); }
        return n;
    }

    int active() { int n = 0; for (long l : zone) if (l != Long.MIN_VALUE) n++; return n; }

    boolean fireNear() {
        int r = Stn7Config.hvacFireReach;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all())
            if (a.active && a.cat == AlarmManager.Cat.FIRE && a.pos != 0 && BlockPos.fromLong(a.pos).distanceSq(pos) < (double) r * r && !a.key.startsWith("p7:" + pos.toLong()) && !a.key.equals("infraburn:" + pos.toLong())) return true;
        return false;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 11) return;
        boolean on = live();
        smoke = on && fireNear();
        if (smoke != wasSmoke) { event(smoke ? "FIRE ALARM - SMOKE CONTROL: supply fans off, dampers open to extract" : "fire alarm cleared - normal control"); if (smoke) PackSounds.play(world, pos, "alarm.fire_bell", 0.6f, 1f); wasSmoke = smoke; }
        boolean run = running() && !smoke;
        tout = outside(world.getBiome(pos).getTemperature(pos), world.getWorldTime(), world.isRaining());
        double fanKw = 0, coilKw = 0, totQ = 0;
        double choke = Math.max(0.3, 1 - Math.max(0, dp - 80) / 600);
        boolean anyBad = false, co2Bad = false;
        double worstCo2 = 0;
        for (int z = 0; z < Z; z++) {
            BlockPos at = sensor(z);
            String k = String.valueOf(z + 1);
            if (at == null) { for (String c : new String[]{"h", "c", "al", "ok"}) put(c + k, false); text("t" + k, ""); continue; }
            int f = fan(z);
            double err = sp(z) - temp[z];
            int speed = f == 4 ? 0 : f == 0 ? (Math.abs(err) > 3 ? 3 : Math.abs(err) > 1.2 ? 2 : 1) : f;
            double q = run && mode() != 4 ? FLOW[speed] * choke : 0;
            if (smoke) q = 0;
            flow[z] = q;
            totQ += q;
            int ppl = world.isBlockLoaded(at) ? people(z, at) : 0;
            double[] r = step(temp[z], co2[z], tout, q, smoke ? 100 : damper(z), ppl, run ? (mode() == 3 ? -1 : mode()) : -1, sp(z), run && mode() != 3);
            if (!run && !smoke) r[0] = temp[z] + (UA * (tout - temp[z]) + ppl * 0.1) / C_ZONE * 20;
            temp[z] = r[0]; coil[z] = r[1]; co2[z] = smoke ? Math.max(420, co2[z] - 20) : r[2];
            coilKw += Math.abs(r[1]) / COP;
            boolean bad = temp[z] < 14 || temp[z] > 30 || co2[z] > 1500;
            badS[z] = bad ? badS[z] + 1 : 0;
            anyBad |= badS[z] > 60;
            co2Bad |= co2[z] > 1500;
            worstCo2 = Math.max(worstCo2, co2[z]);
            put("h" + k, on && coil[z] > 0.05); put("c" + k, on && coil[z] < -0.05); put("al" + k, on && badS[z] > 60); put("ok" + k, on && Math.abs(sp(z) - temp[z]) <= 2);
            text("t" + k, on ? String.format(Locale.ROOT, "%.1f", temp[z]) : "");
        }
        fanKw = totQ * (300 + dp) / 0.6 / 1000;
        kw = run ? fanKw + coilKw + 0.3 : on ? 0.2 : 0;
        double got = mainsTick(kw * 1000);
        if (run && got < 0.9) note("SUPPLY can't carry the plant (" + Math.round(got * 100) + " %)");
        postLoad(kw * 1000);
        kwh += kw / 3600 * 72;
        dp = Math.min(500, dp + totQ * Stn7Config.filterLoad);
        if (dp > 250 && dp - totQ * Stn7Config.filterLoad <= 250) event("FILTER DIRTY: " + Math.round(dp) + " Pa - change the filter");
        standing("comfort", on && anyBad, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "STATION HVAC " + at() + ": a zone out of comfort (temperature / CO2) for a minute");
        standing("filter", on && dp > 300, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "STATION HVAC " + at() + ": filter blocked " + Math.round(dp) + " Pa - air flow choked");
        standing("smoke", smoke, AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "STATION HVAC " + at() + ": SMOKE CONTROL MODE (fire alarm nearby)");
        put("pwr", powered()); put("sup", on); put("run", on && run && totQ > 0); put("fire", smoke); put("filt", on && dp > 250);
        put("frost", on && tout < 2 && totQ > 0); put("co2h", on && co2Bad); put("allok", on && facilityWorking());
        put("g_dp", on ? (int) Math.round(dp) : 0); put("g_co2", on ? (int) Math.round(worstCo2) : 0); put("g_kw", on ? (int) Math.round(kw) : 0); put("g_out", on ? (int) Math.round(tout + 20) : 0);
        text("kw", on ? String.format(Locale.ROOT, "%.1f", kw) : "");
        text("tout", on ? String.format(Locale.ROOT, "%.1f", tout) : "");
        text("co2", on ? String.valueOf(Math.round(worstCo2)) : "");
        text("dp", on ? String.valueOf(Math.round(dp)) : "");
        text("line", on ? (smoke ? "SMOKE CONTROL" : !run ? "PLANT STOPPED" : MODE[mode()] + " " + active() + " ZONES") : "");
        if (on && run && totQ > 0 && age % 200 == 11) PackSounds.play(world, pos, "machine.fan", 0.35f, 0.8f + (float) Math.min(0.4, totQ / 20));
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        if (id.length() == 2 && id.charAt(0) == 'z' && Character.isDigit(id.charAt(1))) {
            int z = id.charAt(1) - '1';
            if (z < 0 || z >= Z) return null;
            selZone = z;
            BlockPos at = sensor(z);
            return at == null ? "§7Zone " + (z + 1) + " has no sensor - pick a block with the Signal Wrench and click this button" :
                    String.format(Locale.ROOT, "§bZone %d: %.1f °C (set %d) · CO2 %.0f ppm · air %.1f m3/s · coil %+.1f kW", z + 1, temp[z], sp(z), co2[z], flow[z], coil[z]);
        }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "filter": {
                if (p == null) return "§7The filter is changed by hand at the cabinet";
                ItemStack h = p.getHeldItemMainhand();
                net.minecraft.inventory.IInventory cup = drawers.storage(0);
                int spare = -1;
                for (int i = 0; cup != null && i < cup.getSizeInventory(); i++) if (cup.getStackInSlot(i).getItem() == Items.PAPER && cup.getStackInSlot(i).getCount() >= 4) { spare = i; break; }
                boolean hand = h.getItem() == Items.PAPER && h.getCount() >= 4;
                if (!hand && spare < 0) return "§eHold 4 paper (a new bag filter), or keep spares in the filter cupboard, to change it";
                if (running() && !smoke) return "§eStop the plant first (CONTROL key OFF) - never change a filter with the fan running";
                if (hand) { if (!p.capabilities.isCreativeMode) h.shrink(4); } else cup.decrStackSize(spare, 4);
                event(String.format(Locale.ROOT, "FILTER CHANGED by %s (was %.0f Pa)", who(p), dp));
                dp = 80;
                PackSounds.play(world, pos, "machine.door_close", 0.6f, 1f);
                return "§aNew filter fitted - 80 Pa clean";
            }
            case "purge": {
                if (!running()) return "§eThe plant is stopped";
                for (int z = 0; z < Z; z++) co2[z] = Math.max(420, co2[z] - 300);
                event("PURGE: fresh-air boost by " + who(p));
                return "§aFresh-air purge: CO2 flushed";
            }
            case "reset": for (int z = 0; z < Z; z++) badS[z] = 0; kwh = 0; return "§7Alarms and kWh reset";
            case "ack": return "§7" + gearState();
            case "k_on": event("CONTROL " + (ctl.get("k_on") == 1 ? "OFF" : "ON") + " by " + who(p)); return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Station HVAC Control Cabinet " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : smoke ? "§cSMOKE CONTROL" : "§a" + MODE[mode()], page, "ZONES", "PLANT", "LOG");
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§fOutside air §e%.1f °C§f · supply %s · %s", tout, mains.what, running() ? "§aRUNNING" : "§8STOPPED"));
                s.bar("FILTER", dp, 400, dp > 250 ? 0xC04020 : 0x30C060, Math.round(dp) + " Pa" + (dp > 250 ? " DIRTY" : ""));
                s.bar("POWER", kw, 60, 0x4080E0, String.format(Locale.ROOT, "%.1f kW", kw));
                s.line(String.format(Locale.ROOT, "§7Energy since reset %.1f kWh · heat pump COP %.0f · fan law q x (300 + filter Pa) / 0.6", kwh, COP));
                s.button("filter", "CHANGE FILTER", Scr.AMBER).button("purge", "PURGE", Scr.BLUE).button("reset", "RESET", Scr.GREY);
            }
            case 2 -> logPage(s);
            default -> {
                for (int z = 0; z < Z; z++) {
                    BlockPos at = sensor(z);
                    if (at == null) { s.line("§8Zone " + (z + 1) + ": no sensor linked"); continue; }
                    s.line(String.format(Locale.ROOT, "§fZone %d §7@%d %d %d  §e%.1f °C§7 set %d · fan %s %.1f m3/s · damper %d %% · coil %+.1f kW · CO2 %s%.0f", z + 1, at.getX(), at.getY(), at.getZ(),
                            temp[z], sp(z), FAN[fan(z)], flow[z], damper(z), coil[z], co2[z] > 1500 ? "§c" : "§7", co2[z]));
                    s.bar("ZONE " + (z + 1), temp[z], 35, Math.abs(temp[z] - sp(z)) <= 2 ? 0x30C060 : 0xC08010, String.format(Locale.ROOT, "%.1f °C", temp[z]));
                }
            }
        }
        return s.build();
    }

    // ---- station facility -------------------------------------------------------------------------------------------
    @Override public String facilityKind() { return "Station HVAC"; }
    @Override public boolean facilityWorking() {
        if (!running() || smoke || active() == 0) return false;
        for (int z = 0; z < Z; z++) if (zone[z] != Long.MIN_VALUE && (Math.abs(temp[z] - sp(z)) > 3 || co2[z] > 1500)) return false;
        return true;
    }
    @Override public int facilityPoints() { return 6; }
    @Override public long dailyCost() { return 300; }

    @Override
    protected void store(NBTTagCompound t) { drawers.write(t);
        for (int z = 0; z < Z; z++) { t.setLong("zn" + z, zone[z]); t.setDouble("zt" + z, temp[z]); t.setDouble("zc" + z, co2[z]); }
        t.setDouble("dp", dp); t.setDouble("kwh", kwh);
    }

    @Override
    protected void restore(NBTTagCompound t) { drawers.read(t);
        for (int z = 0; z < Z; z++) { zone[z] = t.hasKey("zn" + z) ? t.getLong("zn" + z) : Long.MIN_VALUE; if (t.hasKey("zt" + z)) { temp[z] = t.getDouble("zt" + z); co2[z] = t.getDouble("zc" + z); } }
        if (t.hasKey("dp")) dp = t.getDouble("dp");
        kwh = t.getDouble("kwh");
    }
}
