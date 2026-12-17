package com.dogpound.railmap.power7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;
import java.util.Random;

/**
 * Battery Cell Monitoring Cabinet (batch 7 #38): the BMS for a REAL Battery Storage block (touching it, or linked
 * with the Signal Wrench on the BAT terminal). The battery's string is 24 Li-ion modules (14S each); every module has
 * its own capacity (manufacturing spread), state of health, internal resistance, state of charge and temperature.
 * The string's charge / discharge (the Battery Storage's real energy flow) moves each module by its own capacity, so
 * they drift apart; resistance heats them (I²R); they age with throughput, faster when hot and at the ends of the
 * charge window (P7Config.cellAgeing).
 * <p>
 * The BMS protects the string like a real one (P7Config.bmsTrip): the weakest module empty -> CHARGE ONLY until it is
 * back over 20 %; the fullest module full -> DISCHARGE ONLY; a module over 60 °C -> the string is OPENED (the battery
 * stops) until it cools and is RESET. Passive BALANCING (key) bleeds the high modules down toward the lowest.
 * Replace a weak module: turn the ISOLATOR key (string opened), select it, hold 2 Battery Cells and press REPLACE -
 * the new module comes pre-charged to the string's level.
 */
public class TileCellMonitor extends P7Tile {
    static final int N = 24, CELLS_PER_MODULE = 14;
    final double[] cap = new double[N], soh = new double[N], res = new double[N], soc = new double[N], temp = new double[N];
    final int[] fitted = new int[N];      // replacements per slot
    boolean init;
    long bat = Long.MIN_VALUE;
    double lastBankSoc = -1, crate;
    int sel, prevMode = -1;
    String bms = "";                       // "" ok, UV charge-only, OV discharge-only, OT string open
    boolean isolatedByUs;

    public TileCellMonitor() { super(new Supply(Elec.Level.DC48, Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Battery cell monitor " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : battery() == null ? "no Battery Storage linked" : String.format(Locale.ROOT, "SOC %.0f %% · spread %.0f mV · Tmax %.0f °C · min SOH %.0f %%%s", mean(soc) * 100, spreadMv(), max(temp), min(soh) * 100, bms.isEmpty() ? "" : " · BMS " + bms); }
    @Override public int wiredLamp() { return !live() ? 3 : !bms.isEmpty() || worst() >= 2 ? 2 : 1; }

    boolean balancing() { return ctl.get("k_bal") == 1; }
    boolean isolated() { return ctl.get("k_iso") == 1; }

    // ---- the battery ------------------------------------------------------------------------------------------------
    GridData.Node battery() {
        GridData d = GridData.get(world);
        if (bat != Long.MIN_VALUE) { GridData.Node n = d.nodes().get(bat); return n != null && n.kind == GridKind.BATTERY ? n : null; }
        TileGrid g = touching(GridKind.BATTERY);
        return g == null ? null : d.node(g.getPos());
    }

    static double ocv(double s) { s = Math.max(0, Math.min(1, s)); return 3.0 + 1.15 * s - 0.35 * Math.exp(-12 * s); }
    double cellV(int i) { return ocv(soc[i]) - crate * res[i] * 0.05 * Math.signum(lastDelta); }
    double moduleV(int i) { return cellV(i) * CELLS_PER_MODULE; }

    static double mean(double[] a) { double s = 0; for (double v : a) s += v; return s / a.length; }
    static double min(double[] a) { double m = Double.MAX_VALUE; for (double v : a) m = Math.min(m, v); return m; }
    static double max(double[] a) { double m = -Double.MAX_VALUE; for (double v : a) m = Math.max(m, v); return m; }
    double spreadMv() { double lo = 9, hi = 0; for (int i = 0; i < N; i++) { lo = Math.min(lo, cellV(i)); hi = Math.max(hi, cellV(i)); } return init ? (hi - lo) * 1000 : 0; }

    /** 0 healthy, 1 balancing, 2 weak, 3 failed / hot */
    int state(int i) { return soh[i] < 0.6 || res[i] > 3.0 || temp[i] > 55 ? 3 : soh[i] < 0.8 || temp[i] > 45 ? 2 : balancing() && soc[i] > min(soc) + 0.005 ? 1 : 0; }
    int worst() { int w = 0; if (init) for (int i = 0; i < N; i++) w = Math.max(w, state(i)); return w; }

    void fresh(int i, double s, Random r) { cap[i] = 0.96 + r.nextDouble() * 0.08; soh[i] = 1 - r.nextDouble() * 0.01; res[i] = 0.7 + r.nextDouble() * 0.2; soc[i] = s; temp[i] = 25; }

    void setup(double bankSoc) {
        Random r = new Random(pos.toLong());
        for (int i = 0; i < N; i++) fresh(i, bankSoc, r);
        init = true;
        event(String.format(Locale.ROOT, "BMS COMMISSIONED: 24 modules at %.0f %%", bankSoc * 100));
    }

    double lastDelta;

    /** once a second: follow the real battery, move each module by its own capacity, heat, age, balance, protect */
    void cells(GridData.Node b) {
        double bankSoc = b.energy / (double) Math.max(1, GridKind.BATTERY.capacity);
        if (!init) setup(bankSoc);
        if (lastBankSoc < 0) lastBankSoc = bankSoc;
        double dS = bankSoc - lastBankSoc;
        lastBankSoc = bankSoc;
        lastDelta = dS;
        crate = Math.abs(dS) * 3600;                                               // C-rate: fraction of capacity per hour
        double amb = 25, avgCap = 0;
        for (int i = 0; i < N; i++) avgCap += cap[i] * soh[i];
        avgCap /= N;
        boolean bal = balancing() && live();
        double lo = min(soc);
        for (int i = 0; i < N; i++) {
            soc[i] = Math.max(0, Math.min(1, soc[i] + dS * avgCap / (cap[i] * soh[i])));
            if (bal && soc[i] > lo + 0.005) soc[i] -= Math.min(0.0004, soc[i] - lo);    // bleed resistor
            double heat = crate * crate * res[i] * 0.6 + (bal && soc[i] > lo + 0.005 ? 0.05 : 0);
            double nb = (temp[Math.max(0, i - 1)] + temp[Math.min(N - 1, i + 1)]) / 2;
            temp[i] += heat - (temp[i] - amb) * 0.02 + (nb - temp[i]) * 0.01;
            double stress = (soc[i] < 0.1 || soc[i] > 0.95 ? 2 : 1) * Math.pow(2, (temp[i] - 25) / 10);
            soh[i] = Math.max(0.3, soh[i] - Math.abs(dS) * 2.5e-5 * stress * P7Config.cellAgeing);
            res[i] = Math.max(res[i], 0.8 * (1 + 3 * (1 - soh[i])));
        }
        protect(b, dS);
    }

    void protect(GridData.Node b, double dS) {
        GridData d = GridData.get(world);
        double lo = min(soc), hi = max(soc), tmax = max(temp);
        if (!P7Config.bmsTrip) { bms = ""; return; }
        if (tmax > 60 && !bms.equals("OT")) {
            bms = "OT"; b.batOn = false; d.touch();
            trip("ot", AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, String.format(Locale.ROOT, "BATTERY MODULE OVER-TEMPERATURE %.0f °C at %s - BMS OPENED THE STRING", tmax, at()));
            PackSounds.play(world, pos, "alarm.klaxon", 1f, 1f);
            return;
        }
        if (bms.equals("OT")) return;                                              // latched until RESET
        if (lo <= 0.02 && dS <= 0 && b.batMode != 0) {
            prevMode = b.batMode; b.batMode = 0; d.markDirty(); bms = "UV";
            trip("uv", AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, "BATTERY " + at() + ": weakest module EMPTY - BMS set CHARGE ONLY");
        } else if (hi >= 0.995 && dS >= 0 && b.batMode != 2 && bms.isEmpty()) {
            prevMode = b.batMode; b.batMode = 2; d.markDirty(); bms = "OV";
            trip("ov", AlarmManager.Cat.POWER, AlarmManager.Sev.MINOR, "BATTERY " + at() + ": fullest module FULL - BMS set DISCHARGE ONLY (balance the string)");
        } else if (bms.equals("UV") && lo > 0.2 || bms.equals("OV") && hi < 0.97) {
            if (prevMode >= 0) { b.batMode = prevMode; d.markDirty(); }
            event("BMS " + bms + " cleared - battery mode restored");
            bms = ""; prevMode = -1;
        }
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 11) return;
        mainsTick(live() ? (balancing() ? 400 : 120) : 0);
        GridData.Node b = battery();
        boolean on = live();
        if (b != null) {
            if (isolated() && b.batOn) { b.batOn = false; isolatedByUs = true; GridData.get(world).touch(); event("STRING ISOLATED at the cabinet"); }
            if (!isolated() && isolatedByUs && !bms.equals("OT")) { b.batOn = true; isolatedByUs = false; GridData.get(world).touch(); event("STRING ISOLATOR closed"); }
            if (on) cells(b);
        }
        boolean link = b != null && init;
        standing("weak", on && link && worst() >= 2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BATTERY " + at() + ": module(s) weak / hot - min SOH " + Math.round(min(soh) * 100) + " %, Tmax " + Math.round(max(temp)) + " °C");
        standing("spread", on && link && spreadMv() > 150, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BATTERY " + at() + ": module voltage spread " + Math.round(spreadMv()) + " mV - balance the string");
        put("pwr", powered()); put("sup", on); put("link", on && b != null); put("bal", on && balancing()); put("iso", on && isolated());
        put("trip", on && !bms.isEmpty()); put("uv", on && bms.equals("UV")); put("ov", on && bms.equals("OV")); put("ot", on && bms.equals("OT"));
        put("chg", on && link && lastDelta > 0); put("dis", on && link && lastDelta < 0);
        for (int i = 0; i < N; i++) put("m" + (i + 1), !on || !link ? 0 : switch (state(i)) { case 3 -> 1; case 2 -> 2; case 1 -> 3; default -> 0; });
        put("socg", on && link ? (int) Math.round(mean(soc) * 100) : 0);
        put("tg", on && link ? (int) Math.round(max(temp)) : 0);
        put("dg", on && link ? (int) Math.round(Math.min(300, spreadMv())) : 0);
        double sv = 0; for (int i = 0; i < N; i++) sv += moduleV(i);
        text("v", on && link ? String.format(Locale.ROOT, "%.0f", sv) : "");
        text("sel", on && link ? String.format(Locale.ROOT, "M%02d %.2fV %.0fC %.0f%%", sel + 1, cellV(sel), temp[sel], soh[sel] * 100) : "");
        text("line", !on ? "" : b == null ? "NO BATTERY LINKED" : !bms.isEmpty() ? "BMS " + (bms.equals("UV") ? "CHARGE ONLY" : bms.equals("OV") ? "DISCH ONLY" : "STRING OPEN") : String.format(Locale.ROOT, "SOC %.0f%% %.2fC", mean(soc) * 100, crate));
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("bat")) return null;
        GridData.Node n = GridData.get(world).node(pick);
        if (n == null || n.kind != GridKind.BATTERY) return "§cThe BAT terminal goes to a Battery Storage block";
        bat = pick.toLong(); init = false; lastBankSoc = -1;
        event("LINKED to Battery Storage at " + pick.getX() + " " + pick.getY() + " " + pick.getZ());
        return "§aMonitoring the Battery Storage at " + pick.getX() + " " + pick.getY() + " " + pick.getZ();
    }

    String replace(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (!init) return "§eNo battery being monitored";
        if (!isolated()) return "§cTurn the ISOLATOR key first - the string is live (arc flash)";
        if (p == null) return "§7Modules are changed by hand at the cabinet";
        ItemStack h = p.getHeldItemMainhand();
        boolean cell = !h.isEmpty() && h.getItem() == com.dogpound.railmap.proxy.CommonProxy.part && h.getMetadata() == ItemPart.Part.BATTERY.ordinal();
        if (!cell || h.getCount() < 2 && !p.isCreative()) return "§eHold 2 Battery Cells (a 14S module) to replace module M" + (sel + 1);
        if (!p.isCreative()) h.shrink(2);
        double old = soh[sel];
        fresh(sel, mean(soc), world.rand);
        fitted[sel]++;
        event(String.format(Locale.ROOT, "MODULE M%02d REPLACED (old SOH %.0f %%) by %s", sel + 1, old * 100, p.getName()));
        PackSounds.play(world, pos, "machine.clunk", 0.8f, 1.1f);
        return "§aModule M" + (sel + 1) + " replaced and pre-charged to " + Math.round(mean(soc) * 100) + " %";
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.startsWith("m") && id.length() <= 3 && Character.isDigit(id.charAt(1))) { sel = Math.max(0, Math.min(N - 1, Integer.parseInt(id.substring(1)) - 1)); return "§bModule M" + (sel + 1) + " selected"; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "sel_l": sel = Math.floorMod(sel - 1, N); return "§7Module M" + (sel + 1);
            case "sel_r": sel = Math.floorMod(sel + 1, N); return "§7Module M" + (sel + 1);
            case "replace": return replace(p);
            case "reset": {
                if (!bms.equals("OT")) return bms.isEmpty() ? "§7Nothing latched" : "§eBMS " + bms + " clears by itself as the modules recover";
                if (max(temp) > 45) return String.format(Locale.ROOT, "§cStill %.0f °C - wait for it to cool below 45 °C", max(temp));
                GridData.Node b = battery();
                if (b != null && !isolated()) { b.batOn = true; GridData.get(world).touch(); }
                bms = ""; event("BMS OVER-TEMPERATURE RESET by " + who(p));
                return "§aBMS reset - string closed";
            }
            case "bat": return battery() == null ? "§7BAT terminal: Signal-Wrench a Battery Storage block and click here (or place the cabinet touching it)" : "§7Monitoring " + (bat == Long.MIN_VALUE ? "the touching Battery Storage" : "the linked Battery Storage");
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Battery Cell Monitoring " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : bms.isEmpty() ? "§aBMS OK" : "§cBMS " + bms, page, "M1-12", "M13-24", "SUMMARY", "LOG");
        switch (page) {
            case 0, 1 -> {
                if (!init) s.line("§eNo battery monitored yet (needs 12 V, supply and a Battery Storage)");
                else for (int i = page * 12; i < page * 12 + 12; i++) {
                    int st = state(i);
                    s.bar(String.format(Locale.ROOT, "%sM%02d", i == sel ? "> " : "  ", i + 1), soc[i], 1, st >= 3 ? 0xC03020 : st == 2 ? 0xC09020 : st == 1 ? 0x3080D0 : 0x30A050,
                            String.format(Locale.ROOT, "%.0f%%  %.2f V/cell  %.0f °C  SOH %.0f%%  %.2f mΩ%s", soc[i] * 100, cellV(i), temp[i], soh[i] * 100, res[i], fitted[i] > 0 ? "  (new x" + fitted[i] + ")" : ""));
                }
                s.button("sel_l", "< MODULE", Scr.GREY).button("sel_r", "MODULE >", Scr.GREY).button("replace", "REPLACE M" + (sel + 1), Scr.AMBER).button("reset", "BMS RESET", Scr.BLUE);
            }
            case 3 -> logPage(s);
            default -> {
                GridData.Node b = battery();
                s.bar("STRING SOC", init ? mean(soc) : 0, 1, 0x30A050, init ? String.format(Locale.ROOT, "%.1f %%  (Battery Storage reports %.1f %%)", mean(soc) * 100, b == null ? 0 : b.energy * 100.0 / GridKind.BATTERY.capacity) : "-");
                s.bar("SPREAD", Math.min(300, spreadMv()), 300, spreadMv() > 150 ? 0xC03020 : 0x30A050, Math.round(spreadMv()) + " mV between modules");
                s.bar("HOTTEST", init ? max(temp) : 0, 70, init && max(temp) > 45 ? 0xC03020 : 0x30A050, init ? String.format(Locale.ROOT, "%.0f °C", max(temp)) : "-");
                s.bar("WORST HEALTH", init ? min(soh) : 0, 1, init && min(soh) < 0.8 ? 0xC09020 : 0x30A050, init ? String.format(Locale.ROOT, "%.1f %%", min(soh) * 100) : "-");
                s.line(String.format(Locale.ROOT, "§7Current: §f%.2f C §7(%s)  §7balancing: §f%s  §7isolator: §f%s", crate, lastDelta > 0 ? "charging" : lastDelta < 0 ? "discharging" : "idle", balancing() ? "AUTO" : "OFF", isolated() ? "ISOLATED" : "closed"));
                s.line("§7Battery inverter: §f" + (b == null ? "-" : (b.batOn ? "ON" : "OFF") + " · mode " + new String[]{"CHARGE only", "AUTO", "DISCHARGE only"}[Math.max(0, Math.min(2, b.batMode))]));
                s.line("§7BMS: §f" + (bms.isEmpty() ? "normal" : bms.equals("UV") ? "UNDER-VOLTAGE - charge only until the weakest module is over 20 %" : bms.equals("OV") ? "OVER-VOLTAGE - discharge only until the fullest is under 97 %" : "OVER-TEMPERATURE - string OPEN, cool + RESET"));
                s.button("reset", "BMS RESET", Scr.BLUE).button("bal", balancing() ? "BALANCE: AUTO" : "BALANCE: OFF", balancing() ? Scr.GREEN : Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.equals("bal")) { ctl.set("k_bal", balancing() ? 0 : 1); controlsChanged(); note("BALANCING " + (balancing() ? "AUTO" : "OFF") + " by " + who(p)); return "§eBalancing " + (balancing() ? "AUTO" : "OFF"); }
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        t.setBoolean("init", init); t.setLong("bat", bat); t.setInteger("sel", sel); t.setString("bms", bms); t.setInteger("prevMode", prevMode); t.setBoolean("isoUs", isolatedByUs);
        for (int i = 0; i < N; i++) { t.setDouble("cap" + i, cap[i]); t.setDouble("soh" + i, soh[i]); t.setDouble("res" + i, res[i]); t.setDouble("soc" + i, soc[i]); t.setDouble("t" + i, temp[i]); t.setInteger("fit" + i, fitted[i]); }
    }
    @Override protected void restore(NBTTagCompound t) {
        init = t.getBoolean("init"); bat = t.hasKey("bat") ? t.getLong("bat") : Long.MIN_VALUE; sel = t.getInteger("sel"); bms = t.getString("bms"); prevMode = t.hasKey("prevMode") ? t.getInteger("prevMode") : -1; isolatedByUs = t.getBoolean("isoUs");
        for (int i = 0; i < N; i++) { cap[i] = t.getDouble("cap" + i); soh[i] = t.getDouble("soh" + i); res[i] = t.getDouble("res" + i); soc[i] = t.getDouble("soc" + i); temp[i] = t.hasKey("t" + i) ? t.getDouble("t" + i) : 25; fitted[i] = t.getInteger("fit" + i); }
    }
}
