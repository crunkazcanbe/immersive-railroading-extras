package com.dogpound.railmap.log8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.ctl.Drawers;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Paint Curing Oven (batch 8 #20): an electric convection box oven for painted parts - insulated cabinet, 18 kW heater
 * bank, recirculation fan, exhaust fan and stack, temperature controller, independent high-limit, solvent LEL monitor,
 * door interlock and a chart recorder.
 * <ul>
 *   <li>START runs the safety PURGE first (the exhaust fan clears four oven volumes, 30 s) - only then may the heaters
 *       come on (NFPA 86). The controller holds the SETPOINT (140-220 C); parts cure faster the hotter it is (every 10 C
 *       doubles the rate), a part is cured after the configured time at 180 C, and left far too long or above 235 C it
 *       yellows (overbake).</li>
 *   <li>Wet parts give off solvent: the exhaust fan must run, at 25 % LEL the heaters trip. The high-limit trips at
 *       250 C (RESET once it has cooled). The door is interlocked above 70 C. 12 V + 480 V; the heaters are a real load.</li>
 *   <li>Belts, hoppers and AGVs load it (insert = the rack) and unload it (only cured or unpainted parts come out).</li>
 * </ul>
 */
public class TileCuringOven extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final Drawers drawers = new Drawers(this, new String[]{"rack"}, new String[]{"Oven rack"}, new int[]{9});
    @Override public IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); }

    public static final int[] SP = {140, 160, 180, 200, 220};
    static final double HEATER_KW = 18, HI_LIMIT = 250, PURGE_S = 30;

    public double temp = 20, lel, duty;
    double purge;
    boolean cycle, hiTrip, flameOk;
    int cured, overbaked;
    final ArrayDeque<Integer> chart = new ArrayDeque<>();

    public TileCuringOven() { super(new Supply(Elec.Level.AC480, Elec.Level.AC208)); }

    @Override public String wiredName() { return "Curing oven " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V" : String.format(Locale.ROOT, "%s · %.0f C (set %d) · heaters %.0f %% · %d wet parts · %d cured", cycle ? purge < PURGE_S ? "PURGING" : "RUNNING" : "OFF", temp, setpoint(), duty * 100, wetCount(), cured); }
    @Override public int wiredLamp() { return !powered() ? 3 : hiTrip || lel >= 25 ? 2 : 1; }

    int setpoint() { return SP[Math.floorMod(ctl.get("s_sp"), SP.length)]; }
    boolean fan() { return live() && ctl.get("s_fan") == 1; }
    boolean on() { return live() && ctl.get("k_on") == 1 && ctl.get("m_estop") == 0 && cycle; }
    int wetCount() { int n = 0; IInventory r = drawers.storage(0); for (int i = 0; i < r.getSizeInventory(); i++) if (Paint.wet(r.getStackInSlot(i))) n += r.getStackInSlot(i).getCount(); return n; }

    private final IItemHandler face = new ItemStackHandler(0) {
        @Override public int getSlots() { return 9; }
        @Override public ItemStack getStackInSlot(int s) { return drawers.storage(0).getStackInSlot(s); }
        @Override public ItemStack insertItem(int s, ItemStack st, boolean sim) { return new InvWrapper(drawers.storage(0)).insertItem(s, st, sim); }
        @Override public ItemStack extractItem(int s, int n, boolean sim) { return Paint.wet(drawers.storage(0).getStackInSlot(s)) ? ItemStack.EMPTY : new InvWrapper(drawers.storage(0)).extractItem(s, n, sim); }
        @Override public int getSlotLimit(int s) { return 64; }
        @Override public void setStackInSlot(int s, ItemStack st) { drawers.storage(0).setInventorySlotContents(s, st); }
    };
    @Override public boolean hasCapability(Capability<?> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @Override @SuppressWarnings("unchecked") public <T> T getCapability(Capability<T> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY ? (T) face : super.getCapability(c, f); }

    /** one second of the oven's heat balance: {temp, duty} - controller PI-ish on the error, losses to the room + exhaust */
    static double[] heat(double t, int sp, boolean heaters, boolean exhaust, double load) {
        double duty = heaters ? Math.max(0, Math.min(1, (sp - t) * 0.12 + 0.35 * (sp - 20) / 200.0)) : 0;
        double gain = duty * HEATER_KW * 0.55 / (1 + load * 0.02);                       // C per second at full heat, less with a loaded rack
        double loss = (t - 20) * (0.012 + (exhaust ? 0.006 : 0));
        return new double[]{t + gain - loss, duty};
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 3) return;
        boolean pw = powered();
        if (cycle && (!live() || ctl.get("k_on") != 1 || ctl.get("m_estop") == 1)) { cycle = false; event("CYCLE STOPPED (" + (!live() ? "no supply" : ctl.get("m_estop") == 1 ? "E-stop" : "key off") + ")"); }
        if (cycle && !fan()) { if (purge > 0) note("EXHAUST FAN OFF - purge lost, heaters off"); purge = 0; }
        else if (cycle && purge < PURGE_S) { purge++; if (purge >= PURGE_S) { event("PURGE COMPLETE - heaters enabled"); PackSounds.play(world, pos, "grid.contactor_close", 0.6f, 1.1f); } }
        int wet = wetCount();
        boolean heaters = on() && purge >= PURGE_S && !hiTrip && lel < 25;
        double[] h = heat(temp, setpoint(), heaters, fan(), countAll());
        temp = h[0]; duty = h[1];
        lel = Math.max(0, Math.min(100, lel + (temp > 60 ? wet * 0.08 * (temp / 180) : wet * 0.01) - lel * (fan() ? 0.25 : 0.01)));
        if (temp >= HI_LIMIT && !hiTrip) { hiTrip = true; trip("hilimit", AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "CURING OVEN " + at() + ": HIGH-LIMIT TRIP at " + Math.round(temp) + " C"); }
        double w = !live() ? 0 : 300 + (fan() ? 1500 : 0) + (on() ? 1100 : 0) + duty * HEATER_KW * 1000;
        mainsTick(w);
        postLoad(w);
        // cure
        IInventory r = drawers.storage(0);
        for (int i = 0; i < r.getSizeInventory(); i++) {
            ItemStack s = r.getStackInSlot(i);
            if (s.isEmpty() || Paint.coatOf(s) == null) continue;
            boolean wasWet = Paint.wet(s), wasOver = Paint.coatOf(s).getBoolean("over");
            if (Paint.cure(s, temp)) {
                if (wasWet && !Paint.wet(s)) { cured += s.getCount(); event("CURED " + s.getCount() + "x " + s.getDisplayName() + String.format(Locale.ROOT, " at %.0f C", temp)); }
                if (!wasOver && Paint.coatOf(s).getBoolean("over")) { overbaked += s.getCount(); event("OVERBAKED " + s.getCount() + "x " + s.getDisplayName() + " - yellowed"); }
                r.markDirty();
            }
        }
        if (age % 100 == 3) { chart.addLast((int) Math.round(temp)); while (chart.size() > 48) chart.removeFirst(); }
        standing("lel", pw && lel >= 25, AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "CURING OVEN " + at() + ": SOLVENT " + Math.round(lel) + " % LEL - heaters tripped");
        standing("fan", pw && cycle && !fan(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CURING OVEN " + at() + ": EXHAUST FAN OFF - no purge, heaters locked out");
        standing("estop", pw && ctl.get("m_estop") == 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CURING OVEN " + at() + ": EMERGENCY STOP");
        display();
    }

    int countAll() { int n = 0; IInventory r = drawers.storage(0); for (int i = 0; i < r.getSizeInventory(); i++) n += r.getStackInSlot(i).getCount(); return n; }

    /** the least-cured wet part's progress, % */
    int curePct() {
        int pct = 100; boolean any = false;
        IInventory r = drawers.storage(0);
        for (int i = 0; i < r.getSizeInventory(); i++) { NBTTagCompound c = Paint.coatOf(r.getStackInSlot(i)); if (c != null && c.getBoolean("wet")) { any = true; pct = Math.min(pct, (int) (c.getDouble("cure") * 100 / Log8Config.cureSeconds)); } }
        return any ? pct : 0;
    }

    void display() {
        boolean on = powered();
        put("pwr", on); put("sup", live()); put("run", on && on()); put("purge", on && cycle && purge < PURGE_S); put("heat", on && duty > 0.02); put("fanl", on && fan());
        put("attemp", on && on() && Math.abs(temp - setpoint()) < 5); put("hi", on && hiTrip); put("lel", on && lel >= 25); put("lelw", on && lel >= 10);
        put("wet", on && wetCount() > 0); put("cured", on && countAll() > 0 && wetCount() == 0); put("estop", ctl.get("m_estop") == 1); put("hot", on && temp > 70);
        put("g_t", on ? (int) Math.round(temp) : 0); put("g_lel", on ? (int) Math.round(lel) : 0); put("g_kw", on && mains.ok ? (int) Math.round(mains.kw) : 0); put("g_cure", on ? curePct() : 0);
        text("temp", on ? String.format(Locale.ROOT, "%3.0f C", temp) : "");
        text("sp", on ? setpoint() + " C" : "");
        text("cure", on ? curePct() + " %" : "");
        text("line", on ? ctl.get("m_estop") == 1 ? "E-STOP" : hiTrip ? "HIGH LIMIT TRIP" : !cycle ? "PRESS START" : purge < PURGE_S ? "PURGE " + Math.round(purge) + "/" + Math.round(PURGE_S) + " S" : wetCount() > 0 ? "CURING " + wetCount() : "HOLDING" : "");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("rack") && temp > 70) return String.format(Locale.ROOT, "§cOven at %.0f C - the door is interlocked above 70 C (let it cool, or load and unload by conveyor)", temp);
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "start": {
                if (lockedOut(p) != null) return lockedOut(p);
                if (ctl.get("k_on") != 1) return "§eOVEN key is OFF";
                if (hiTrip) return "§cHigh-limit tripped - RESET it once below " + Math.round(HI_LIMIT - 50) + " C";
                if (!fan()) return "§eRun the EXHAUST fan first (purge)";
                cycle = true; purge = 0;
                event("CYCLE START by " + who(p) + " - purging, set " + setpoint() + " C");
                return "§aPurging " + Math.round(PURGE_S) + " s, then heating to " + setpoint() + " C";
            }
            case "stop": cycle = false; event("CYCLE STOP by " + who(p)); return "§7Heaters off - the fan keeps running if it is switched on";
            case "reset": if (hiTrip && temp > HI_LIMIT - 50) return "§cStill " + Math.round(temp) + " C - too hot to reset"; hiTrip = false; return "§aReset";
            case "ack": return "§7" + gearState();
            default: return null;
        }
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.equals("start") || a.equals("stop") || a.equals("reset")) return controlPress(a, p);
        return super.screenAction(p, page, a);
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Paint Curing Oven " + at(), !powered() ? "§cNO 12 V" : hiTrip ? "§cHIGH LIMIT" : on() ? "§a" + Math.round(temp) + " C" : "§7OFF", page, "OVEN", "PARTS", "CHART", "LOG");
        switch (page) {
            case 1 -> {
                IInventory r = drawers.storage(0);
                for (int i = 0; i < r.getSizeInventory(); i++) {
                    ItemStack st = r.getStackInSlot(i);
                    if (st.isEmpty()) continue;
                    NBTTagCompound c = Paint.coatOf(st);
                    s.line(c == null ? "§7" + st.getCount() + "x " + st.getDisplayName() + " (no paint)" : String.format(Locale.ROOT, "§f%dx %s §7%s %.0f um · %s · cure %.0f %%", st.getCount(), st.getDisplayName(), Paint.hex(c.getInteger("rgb")), c.getDouble("dft"),
                            c.getBoolean("wet") ? "§eWET§7" : c.getBoolean("over") ? "§6OVERBAKED§7" : "§aCURED§7", c.getDouble("cure") * 100 / Log8Config.cureSeconds));
                }
                if (countAll() == 0) s.line("§8The rack is empty.");
                s.line(String.format(Locale.ROOT, "§7%d parts cured here, %d overbaked. A part needs %d s at 180 C (every 10 C hotter halves it).", cured, overbaked, Log8Config.cureSeconds));
            }
            case 2 -> {
                StringBuilder b = new StringBuilder("§e");
                String bars = "▁▂▃▄▅▆▇█";
                for (int v : chart) b.append(bars.charAt(Math.max(0, Math.min(7, v * 8 / 260))));
                s.line("§fTemperature chart (one mark every 5 s, 0-260 C):");
                s.line(b.toString());
                s.line("§7Setpoint " + setpoint() + " C · high limit " + Math.round(HI_LIMIT) + " C");
            }
            case 3 -> logPage(s);
            default -> {
                s.line(String.format(Locale.ROOT, "§fCycle %s · %s · door %s", cycle ? purge < PURGE_S ? "PURGING" : "RUNNING" : "OFF", mains.status(), temp > 70 ? "§cINTERLOCKED" : "§afree"));
                s.bar("TEMPERATURE", temp, 260, temp > 235 ? 0xC02020 : 0xE07020, String.format(Locale.ROOT, "%.0f C (set %d)", temp, setpoint()));
                s.bar("HEATERS", duty, 1, 0xC04040, String.format(Locale.ROOT, "%.0f %%  %.1f kW", duty * 100, duty * HEATER_KW));
                s.bar("PURGE", Math.min(purge, PURGE_S), PURGE_S, 0x40A0C0, purge >= PURGE_S ? "complete" : Math.round(purge) + " s");
                s.bar("SOLVENT", lel, 100, lel >= 25 ? 0xC02020 : lel >= 10 ? 0xC08010 : 0x30C060, String.format(Locale.ROOT, "%.0f %% LEL", lel));
                s.bar("CURE", curePct(), 100, 0x30C060, wetCount() + " wet parts");
                s.button("start", "START", Scr.GREEN).button("stop", "STOP", Scr.GREY).button("reset", "RESET", Scr.RED);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        drawers.write(t);
        t.setDouble("temp", temp); t.setDouble("lel", lel); t.setDouble("purge", purge); t.setBoolean("cycle", cycle); t.setBoolean("hi", hiTrip);
        t.setInteger("cured", cured); t.setInteger("over", overbaked);
        int[] c = new int[chart.size()]; int i = 0; for (int v : chart) c[i++] = v;
        t.setIntArray("chart", c);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        drawers.read(t);
        temp = t.hasKey("temp") ? t.getDouble("temp") : 20; lel = t.getDouble("lel"); purge = t.getDouble("purge"); cycle = t.getBoolean("cycle"); hiTrip = t.getBoolean("hi");
        cured = t.getInteger("cured"); overbaked = t.getInteger("over");
        chart.clear(); for (int v : t.getIntArray("chart")) chart.add(v);
    }
}
