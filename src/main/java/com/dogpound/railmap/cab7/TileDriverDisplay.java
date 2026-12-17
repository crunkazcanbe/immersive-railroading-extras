package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.immersiverailroading.entity.LocomotiveDiesel;
import com.dogpound.railmap.auto.DriverAids;
import com.dogpound.railmap.auto.Wayside;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.server.RailProps;
import com.dogpound.railmap.sim.SimData;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Multifunction Driver Display (batch 7 A #4): an 8-line cab screen with real physical keys - PAGE, ENTER, ESC and the
 * four arrows - over seven pages: SPEED (speed, next limit, driver advice), TRACTION (notch, applied power, tractive
 * effort, modules, slip, motor temperature), BRAKES (all four air pressures, handle positions), ROUTE (the gradient
 * profile ahead from the real track, 1 / 2 / 4 km), POWER (HV source, current, kW, the energy used since reset),
 * FAULTS (every fault code on the loco - UP / DOWN to pick one, ENTER acknowledges it and its alarm) and RESTRICTIONS
 * (speed limits, signals at danger and the next vehicle ahead). SCREEN opens the same pages full size. 12 V + 120/240 V.
 */
public class TileDriverDisplay extends TileCab7 {
    static final String[] PAGES = {"SPEED", "TRACTION", "BRAKES", "ROUTE", "POWER", "FAULTS", "RESTRICT"};
    static final int[] RANGE = {1000, 2000, 4000};
    private double kwh;
    private long lastE;

    public TileDriverDisplay() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Driver display " + pos.getX() + "," + pos.getZ(); }
    @Override protected double watts() { return 60; }

    int page() { return Math.floorMod(ctl.get("page"), PAGES.length); }
    int range() { return RANGE[Math.floorMod(ctl.get("rng"), 3)]; }
    boolean mph() { return ctl.get("mph") == 1; }

    @Override
    protected String press(String id, EntityPlayer who) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        PackSounds.play(world, pos, "ui.click", 0.4f, 1.3f);
        switch (id) {
            case "page": case "right": ctl.set("page", (page() + 1) % PAGES.length); ctl.set("cur", 0); return "§7" + PAGES[page()];
            case "left": ctl.set("page", Math.floorMod(page() - 1, PAGES.length)); ctl.set("cur", 0); return "§7" + PAGES[page()];
            case "esc": ctl.set("page", 0); ctl.set("cur", 0); return "§7SPEED (home)";
            case "up": ctl.set("cur", Math.max(0, ctl.get("cur") - 1)); return "";
            case "down": ctl.set("cur", Math.min(20, ctl.get("cur") + 1)); return "";
            case "enter": {
                switch (page()) {
                    case 0: ctl.set("mph", mph() ? 0 : 1); return "§7Speed units " + (mph() ? "MPH" : "KM/H");
                    case 3: case 6: ctl.set("rng", (ctl.get("rng") + 1) % 3); return "§7Look-ahead " + range() / 1000 + " km";
                    case 4: kwh = 0; return "§7Energy counter reset";
                    case 5: {
                        if (u == null || l == null) return "§7No locomotive";
                        List<String> f = faults(world, l, u);
                        if (f.isEmpty()) return "§aNo faults";
                        String pick = f.get(Math.min(f.size() - 1, ctl.get("cur")));
                        String code = pick.split(" ")[0];
                        u.acked.add(code);
                        int n = Cab7Alarms.ack(world, "cab7:" + l.getUUID() + ":" + code, who(who));
                        return "§7Fault " + code + " acknowledged" + (n > 0 ? " (alarm acked)" : "");
                    }
                    default: return "§7(no action on the " + PAGES[page()] + " page)";
                }
            }
            default: return null;
        }
    }

    /** every fault code standing on the loco: traction side, injected, engine management */
    static List<String> faults(net.minecraft.world.World w, Locomotive l, Cab7Data.Unit u) {
        List<String> out = new ArrayList<>(TileHvCabinet.codes(u));
        if (u.active(Faults.F.BPLEAK)) out.add("B510 BRAKE PIPE LEAK");
        if (u.active(Faults.F.COMPRESSOR)) out.add("A520 COMPRESSOR FAIL");
        if (u.penalty) out.add("D600 DEADMAN PENALTY");
        if (u.emgByUs) out.add("B590 EMERGENCY BRAKE");
        SimData.Car c = SimData.get(w).peek(l.getUUID());
        if (c != null) for (String f : c.faults) out.add(f.toUpperCase(Locale.ROOT));
        return out;
    }

    String spd(double kmh, Cab7Data.Unit u) {
        if (u != null && u.active(Faults.F.SPEED)) return "---";
        return mph() ? Math.round(kmh / 1.609) + " MPH" : Math.round(kmh) + " KM/H";
    }

    @Override
    protected void refresh(Locomotive l, Cab7Data.Unit u) {
        long now = world.getTotalWorldTime();
        if (u != null && lastE > 0 && now > lastE) kwh += u.kw * (now - lastE) / 20.0 / 3600;   // kW x hours
        lastE = now;
        text("d_title", PAGES[page()] + (l == null ? "" : " " + cut(name(l), 16)));
        put("page", page());
        if (l == null || u == null) { lines("NO LOCOMOTIVE", "WITHIN " + Cab7Config.reach + " BLOCKS", "", "", "", "", "", ""); put("flt", false); put("msg", false); return; }
        List<String> f = faults(world, l, u);
        boolean unacked = false;
        for (String x : f) if (!u.acked.contains(x.split(" ")[0])) unacked = true;
        put("flt", !f.isEmpty());
        put("msg", unacked);
        String[] t = new String[8];
        double kmh = Cab7Sim.kmh(l);
        int mode = Math.floorMod(u.mode, 5);
        SimData.Car c = SimData.get(world).peek(l.getUUID());
        switch (page()) {
            case 1 -> {
                StringBuilder why = new StringBuilder();
                double avail = Cab7Sim.available(world, l, u, why);
                double tm = c == null || Double.isNaN(c.tmC) ? 0 : c.tmC;
                t[0] = "NOTCH " + Cab7Data.NOTCH[Math.max(0, Math.min(10, u.notch))] + " " + Cab7Data.MODES[mode];
                t[1] = String.format(Locale.ROOT, "APPLIED %d%% THR %d%%", Math.round(u.applied * 100), Math.round(l.getThrottle() * 100));
                t[2] = String.format(Locale.ROOT, "TE %d%% POWER %d KW", Math.round(u.tePct), Math.round(u.kw));
                t[3] = String.format(Locale.ROOT, "AVAIL %d%% MODULES %d/4", Math.round(avail * 100), u.modulesOk());
                t[4] = "LC " + (u.lcClosed ? "CLOSED" : u.lcTrip ? "LOCKED OUT" : "OPEN");
                t[5] = (c != null && c.slip ? "WHEEL SLIP " : "ADHESION OK ") + Math.round(l.adhesionCoefficient() * 100) + "%";
                t[6] = u.active(Faults.F.TMTEMP) ? "TM TEMP 255 C ?" : String.format(Locale.ROOT, "TM TEMP %d C", Math.round(tm));
                t[7] = why.length() > 0 ? why.toString().trim() : "";
            }
            case 2 -> {
                double mr = l.getMainAirReservoir() * 10, bc = l.getBrakeCylinderPressure() * 3.8;
                boolean cut = Cab7Sim.kmh(l) >= 0 && u.cutIn && world.getTotalWorldTime() - u.brakeAt < Cab7Sim.CLAIM;
                t[0] = "AUTO " + (cut ? Cab7Data.AUTO[u.autoH] : "NOT CUT IN");
                t[1] = "IND " + Cab7Data.IND[Math.max(0, Math.min(4, u.indH))];
                t[2] = String.format(Locale.ROOT, "MR %.2f BAR%s", mr, mr < 6 ? " LOW" : "");
                t[3] = String.format(Locale.ROOT, "ER %.2f BAR", cut ? u.er : 5 - l.getTrainBrakePos() * 1.5);
                t[4] = String.format(Locale.ROOT, "BP %.2f BAR", cut ? u.bp : 5 - l.getTrainBrakePos() * 1.5);
                t[5] = String.format(Locale.ROOT, "BC %.2f BAR", bc);
                t[6] = String.format(Locale.ROOT, "TRAIN %d%% LOCO %d%%", Math.round(l.getTrainBrakePos() * 100), Math.round(l.getIndependentBrake() * 100));
                t[7] = l.getEmergency() ? "EMERGENCY BRAKE" : u.dynByUs ? "DYN BRAKE BLENDED" : "";
            }
            case 3 -> {
                Cab7Sim.Ahead a = Cab7Sim.ahead(world, l, 0, range());
                t[0] = "GRADIENT AHEAD " + range() / 1000 + " KM";
                int k = 1, skip = ctl.get("cur");
                for (double[] g : a.grades) {
                    if (g[0] < -50 || g[0] > range()) continue;
                    if (skip-- > 0) continue;
                    if (k > 7) break;
                    t[k++] = String.format(Locale.ROOT, "%4.1f KM %+5.1f%% %s", Math.max(0, g[0]) / 1000, g[1], g[1] > 0.5 ? "UP" : g[1] < -0.5 ? "DOWN" : "LEVEL");
                }
                if (a.path == null) t[1] = "NO TRACK UNDER LOCO";
                else if (k == 1) t[1] = "NO PROFILE DATA";
            }
            case 4 -> {
                StringBuilder src = new StringBuilder();
                double kv = TileHvCabinet.hvSource(world, l, src)[0];
                RailProps.Props pr = RailProps.get(world).peek(l.getUUID());
                t[0] = "SOURCE " + src;
                t[1] = String.format(Locale.ROOT, "VOLTAGE %.1f KV", kv);
                t[2] = String.format(Locale.ROOT, "CURRENT %d A", Math.round(u.kw * 1000 / Math.max(600, kv * 1000)));
                t[3] = String.format(Locale.ROOT, "TRACTION %d KW", Math.round(u.kw));
                t[4] = String.format(Locale.ROOT, "ENERGY %.1f KWH", kwh);
                t[5] = pr != null && pr.kwRegen > 0 ? "REGEN " + pr.kwRegen + " KW" : l instanceof LocomotiveDiesel && c != null ? String.format(Locale.ROOT, "FUEL %d L/H", Math.round(c.fuelLph)) : "";
                t[6] = c == null ? "" : String.format(Locale.ROOT, "AUX %s %d KW", c.auxSrc, Math.round(c.auxKw));
                t[7] = "ENTER: RESET ENERGY";
            }
            case 5 -> {
                if (f.isEmpty()) { t[0] = "NO FAULTS"; break; }
                int cur = Math.min(f.size() - 1, ctl.get("cur"));
                int first = Math.max(0, Math.min(cur - 3, f.size() - 7));
                t[0] = f.size() + " FAULTS - ENTER ACKS";
                for (int i = 0; i < 7 && first + i < f.size(); i++) {
                    String x = f.get(first + i);
                    t[i + 1] = (first + i == cur ? ">" : " ") + (u.acked.contains(x.split(" ")[0]) ? " " : "*") + x;
                }
            }
            case 6 -> {
                Cab7Sim.Ahead a = Cab7Sim.ahead(world, l, 0, range());
                int k = 0, skip = ctl.get("cur");
                if (a.gap >= 0 && a.gap < range()) t[k++] = String.format(Locale.ROOT, "VEHICLE IN %d M", Math.round(a.gap));
                for (Wayside.Limit lim : a.limits) {
                    double dd = lim.distance - a.cur;
                    if (dd < -2 || dd > range()) continue;
                    if (skip-- > 0) continue;
                    if (k > 7) break;
                    t[k++] = lim.stop ? String.format(Locale.ROOT, "STOP SIGNAL %d M", Math.round(dd))
                            : String.format(Locale.ROOT, "%s IN %d M", spd(lim.kmh, null), Math.round(dd));
                }
                if (k == 0) t[0] = a.path == null ? "NO TRACK UNDER LOCO" : "NO RESTRICTIONS " + range() / 1000 + " KM";
            }
            default -> {
                Cab7Sim.Ahead a = Cab7Sim.ahead(world, l, 0, 2000);
                Wayside.Limit next = null;
                for (Wayside.Limit lim : a.limits) if (lim.distance - a.cur > 0 && (next == null || lim.distance < next.distance)) next = lim;
                t[0] = cut(name(l), 16) + " " + Cab7Data.MODES[mode];
                t[1] = "SPEED " + spd(kmh, u);
                t[2] = next == null ? "NEXT LIMIT: NONE" : next.stop ? String.format(Locale.ROOT, "STOP IN %d M", Math.round(next.distance - a.cur))
                        : String.format(Locale.ROOT, "NEXT %s IN %d M", spd(next.kmh, null), Math.round(next.distance - a.cur));
                String adv = DriverAids.advice(l.getUUID());
                t[3] = adv == null || adv.isEmpty() ? "" : cut(adv.replaceAll("§.", "").toUpperCase(Locale.ROOT), 30);
                t[4] = String.format(Locale.ROOT, "ACCEL %+.2f M/S2", u.accel);
                t[5] = "NOTCH " + Cab7Data.NOTCH[Math.max(0, Math.min(10, u.notch))] + " BRK " + Cab7Data.AUTO[u.autoH];
                double gr = a.grades.isEmpty() ? 0 : a.grades.get(0)[1];
                t[6] = String.format(Locale.ROOT, "GRADE %+.1f%%", gr);
                t[7] = com.dogpound.railmap.depot.DepotClock.hhmm(world) + (f.isEmpty() ? "" : " " + f.size() + " FAULTS");
            }
        }
        lines(t);
    }

    @Override
    protected String state(Locomotive l, Cab7Data.Unit u) { return PAGES[page()] + " page"; }

    @Override
    protected Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u) {
        Scr s = new Scr("Multifunction Driver Display", l == null ? "§7not linked" : "§f" + name(l), page, PAGES);
        if (l == null || u == null || !live()) return s;
        int was = ctl.get("page"), cur = ctl.get("cur");
        ctl.set("page", Math.floorMod(page, PAGES.length));
        refresh(l, u);
        for (int i = 1; i <= 8; i++) { String x = ctl.text("d" + i); if (!x.isEmpty()) s.line((x.startsWith(">") ? "§e" : x.contains("*") && page == 5 ? "§c" : "§f") + x); }
        ctl.set("page", was);
        ctl.set("cur", cur);
        refresh(l, u);
        s.button("up", "▲ UP", Scr.GREY).button("down", "▼ DOWN", Scr.GREY).button("enter", "ENTER", Scr.GREEN).button("esc", "ESC", Scr.AMBER);
        return s;
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (!live()) return "§cNo 12 V / supply";
        if (page != page()) { ctl.set("page", Math.floorMod(page, PAGES.length)); ctl.set("cur", 0); }
        return super.screenAction(p, page, a);
    }

    @Override protected void storeMore(NBTTagCompound t) { t.setDouble("kwh", kwh); }
    @Override protected void restoreMore(NBTTagCompound t) { kwh = t.getDouble("kwh"); }
}
