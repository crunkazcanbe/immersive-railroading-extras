package com.dogpound.railmap.proc7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.dcs7.Pid;
import com.dogpound.railmap.factory.conveyor.TileConveyor;
import com.dogpound.railmap.freight.CargoRules;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;

import java.util.*;

/**
 * Industrial Weigh-Feeder Controller (batch 7 H #107): a short belt feeder under a 27-slot hopper, on load cells, with
 * its controller. It meters what is in the hopper onto the factory conveyor it stands over / beside at a TARGET MASS
 * FLOW (0.5 .. 12 t/h):
 * <ul>
 *   <li>belt loading (kg/m) = the SHEAR GATE opening x the material's bulk (50 kg grain, 80 kg ore / bulk, 40 kg other
 *   items per item) - and it bridges in the hopper now and then (loading drops; the VIBRATOR breaks the arch);</li>
 *   <li>flow = loading x belt speed; AUTO / BATCH run a PI loop (dcs7 Pid) on the belt speed to hold the target, MAN
 *   lets SPD+ / SPD- set it; what really leaves goes onto the conveyor item by item (no room = CHUTE BLOCKED);</li>
 *   <li>the load cells read with a ZERO drift that grows with time and a SPAN error - ZERO with the belt running empty,
 *   SPAN CAL with the test chain; the totalizer and the actual rate read through them (TRUE totals on the screen);</li>
 *   <li>it starts / stops the conveyor line under it and steps its speed so the belt never chokes.</li>
 * </ul>
 * Alarms: FLOW DEVIATION, HOPPER LOW, CHUTE BLOCKED, NO CONVEYOR, ZERO DRIFT. 12 V + 480 V 3φ (belt drive).
 */
public class TileWeighFeeder extends DcsTile implements IFurniture {
    static final double[] SP = {0.5, 1, 2, 3, 4, 6, 8, 12};
    static final int[] GATE = {25, 50, 75, 100};
    static final String[] MODE = {"MAN", "AUTO", "BATCH"};
    static final double[] BATCH_T = {0.5, 1, 2, 5, 10, 20};
    static final double VMAX = 0.30;                 // m/s
    static final double KGM_FULL = 30;               // kg per m of belt at a full gate, per 50 kg of item mass

    final InventoryBasic hopper = new InventoryBasic("Feeder hopper", true, 27);
    final Pid pid = new Pid();
    double u, acc, flowTrue, flowMeas, totTrue, totMeas, batchMeas, zero, span = 1.0, bridge;
    long zeroAt, spanAt;
    boolean started;
    int devSecs, blockedSecs;
    boolean batchDone;
    final Trend tSp = new Trend(240), tPv = new Trend(240), tSpd = new Trend(240);

    public TileWeighFeeder() { super(new Supply(Elec.Level.AC480)); hopper.addInventoryChangeListener(i -> markDirty()); }

    @Override public IInventory storage(int k) { return k == 0 ? hopper : null; }
    @Override public String storeName(int k) { return "Feeder hopper"; }
    @Override public int storeSize(int k) { return 27; }
    @Override public void dropAll() { InventoryHelper.dropInventoryItems(world, pos, hopper); }

    int mode() { return Math.floorMod(ctl.get("s_mode"), MODE.length); }
    double sp() { return SP[Math.floorMod(ctl.get("s_sp"), SP.length)]; }
    int gate() { return GATE[Math.floorMod(ctl.get("s_gate"), GATE.length)]; }
    double batchT() { return BATCH_T[Math.floorMod(ctl.get("s_batch"), BATCH_T.length)]; }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    boolean running() { return live() && runKey() && !estop() && started && !(mode() == 2 && batchDone); }

    /** kg per item of the material in the hopper */
    static double kgPer(ItemStack s) {
        if (s.isEmpty()) return 50;
        CargoRules.Cargo c = CargoRules.cargo(s);
        return c == CargoRules.Cargo.GRAIN ? 50 : c == CargoRules.Cargo.BULK ? 80 : 40;
    }

    int firstSlot() { for (int i = 0; i < hopper.getSizeInventory(); i++) if (!hopper.getStackInSlot(i).isEmpty()) return i; return -1; }
    int hopperItems() { int n = 0; for (int i = 0; i < hopper.getSizeInventory(); i++) n += hopper.getStackInSlot(i).getCount(); return n; }
    double hopperKg() { double n = 0; for (int i = 0; i < hopper.getSizeInventory(); i++) { ItemStack s = hopper.getStackInSlot(i); n += s.getCount() * kgPer(s); } return n; }
    int hopperPct() { return Math.min(100, hopperItems() * 100 / (27 * 64)); }
    /** zero drift as % of a 12 t/h span */
    double zeroPct() { return zero / (12000 / 3600.0) * 100; }

    TileConveyor conveyor() {
        EnumFacing f = controlFacing();
        for (EnumFacing d : new EnumFacing[]{EnumFacing.DOWN, f, f.rotateY(), f.rotateYCCW(), f.getOpposite()})
            if (world.getTileEntity(pos.offset(d)) instanceof TileConveyor c) return c;
        return null;
    }
    EnumFacing conveyorSide() {
        for (EnumFacing d : EnumFacing.values()) if (world.getTileEntity(pos.offset(d)) instanceof TileConveyor) return d;
        return EnumFacing.DOWN;
    }

    @Override public String wiredName() { return "Weigh-feeder " + tag(); }
    @Override protected double watts() { return 300 + 4500 * (running() ? u / 100 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s %s · SP %.1f t/h PV %.2f t/h · belt %.0f%% · total %.2f t%s", MODE[mode()], running() ? "RUN" : "STOP", sp(), flowMeas * 3.6, u, totMeas / 1000, conveyor() == null ? " · NO CONVEYOR" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : devSecs > 10 || blockedSecs > 3 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("spTph", sp()); m.put("pvTph", flowMeas * 3.6); m.put("totalT", totMeas / 1000); m.put("beltPct", u); m.put("supply", mains.what); }

    // ---- the physics: once a second -----------------------------------------------------------------------------
    @Override
    protected void second() {
        long now = world.getTotalWorldTime();
        if (zeroAt == 0) zeroAt = now;
        if (spanAt == 0) spanAt = now;
        span = 1 + Math.min(0.05, (now - spanAt) / 24000.0 * 0.006);                  // belt-tension / idler wear
        TileConveyor c = conveyor();
        boolean run = running() && c != null;
        // load cells: the zero creeps with temperature and dust build-up, the span with wear (both reset by calibration)
        zero = Math.min(0.5, (now - zeroAt) / 24000.0 * 0.08);
        if (world.rand.nextInt(900) == 0 && hopperItems() > 0) bridge = 0.5 + world.rand.nextDouble() * 0.4;          // the material arches over the outlet
        int slot = firstSlot();
        ItemStack s = slot < 0 ? ItemStack.EMPTY : hopper.getStackInSlot(slot);
        double kg = kgPer(s);
        double loading = slot < 0 ? 0 : gate() / 100.0 * KGM_FULL * kg / 50 * (1 - bridge);                       // kg/m
        double spKgS = sp() * 1000 / 3600;
        // the loop: belt speed is the manipulated variable, the measured flow the PV (both in % of the 12 t/h span)
        double span100 = 12000 / 3600.0;
        if (!run) { u = mode() == 0 ? u : 0; pid.track(flowMeas / span100 * 100, spKgS / span100 * 100, 0.6, u); }
        else if (mode() == 0) pid.track(flowMeas / span100 * 100, spKgS / span100 * 100, 0.6, u);
        else u = pid.step(flowMeas / span100 * 100, spKgS / span100 * 100, 0.6, 6, 0, 1);
        double v = run ? u / 100 * VMAX : 0;
        flowTrue = loading * v;
        // what really leaves: whole items onto the conveyor, a slug at a time
        int moved = 0;
        if (run && flowTrue > 0 && slot >= 0) {
            acc += flowTrue / kg;
            EnumFacing side = conveyorSide();
            while (acc >= 1) {
                int n = (int) Math.min(4, Math.min(acc, s.getCount()));
                if (n <= 0) break;
                ItemStack slug = s.copy(); slug.setCount(n);
                if (!c.accept(slug, side.getOpposite(), true).isEmpty()) break;                                 // no room on the belt
                c.accept(slug, side.getOpposite(), false);
                s.shrink(n); acc -= n; moved += n;
                if (s.isEmpty()) { hopper.setInventorySlotContents(slot, ItemStack.EMPTY); slot = firstSlot(); if (slot < 0) break; s = hopper.getStackInSlot(slot); }
            }
            blockedSecs = acc >= 4 ? blockedSecs + 1 : 0;
            if (blockedSecs > 0) { flowTrue = moved * kg; acc = Math.min(acc, 4); }
        } else { blockedSecs = 0; if (!run) acc = 0; }
        if (moved > 0) hopper.markDirty();
        flowMeas = run ? Math.max(0, flowTrue * span + zero * (v / VMAX)) : 0;          // a stopped belt is tared out
        totTrue += flowTrue; totMeas += flowMeas;
        if (mode() == 2 && run) { batchMeas += flowMeas; if (batchMeas >= batchT() * 1000) { batchDone = true; event(String.format(Locale.ROOT, "BATCH COMPLETE %.2f t (true %.2f t)", batchMeas / 1000, totTrue / 1000)); PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f); } }
        // the conveyor under it: runs while it feeds, steps its speed so the belt never chokes
        if (c != null && runKey() && !estop()) {
            int want = u > 70 ? 2 : u > 30 ? 1 : 0;
            if (run && (!c.run || c.spd != want)) { c.wiredPress(c.run ? "speed" : "start", "weigh-feeder"); }
        }
        tSp.add((float) sp()); tPv.add((float) (flowMeas * 3.6)); tSpd.add((float) u);
        boolean dev = run && mode() > 0 && Math.abs(flowMeas - spKgS) > spKgS * 0.1;
        devSecs = dev ? devSecs + 1 : 0;
        boolean on = live();
        alarm("dev", on && devSecs > 15, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "FLOW DEVIATION at weigh-feeder %s: SP %.1f t/h, PV %.2f t/h - gate too small, hopper bridged or belt at its limit", tag(), sp(), flowMeas * 3.6));
        alarm("low", on && runKey() && hopperPct() < 5, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HOPPER LOW at weigh-feeder " + tag() + " - refill it");
        alarm("blk", on && blockedSecs > 3, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "CHUTE BLOCKED at weigh-feeder " + tag() + " - the conveyor below is full or stopped");
        alarm("nocv", on && runKey() && c == null, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "NO CONVEYOR at weigh-feeder " + tag() + " - put a factory conveyor under / beside it");
        alarm("zero", on && Math.abs(zeroPct()) > 2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "ZERO DRIFT %.1f %% at weigh-feeder %s - run the belt empty and press ZERO", zeroPct(), tag()));
        // panel
        put("run", run); put("man", on && mode() == 0); put("auto", on && mode() == 1); put("bat", on && mode() == 2); put("bdone", on && batchDone);
        put("devl", on && devSecs > 15); put("lowl", on && hopperPct() < 5); put("blkl", on && blockedSecs > 3); put("cvl", on && c != null && c.moving); put("brg", on && bridge > 0.05);
        put("g_flow", (int) Math.min(100, flowMeas * 3.6 / 12 * 100)); put("g_spd", (int) Math.round(u)); put("g_hop", hopperPct());
        text("pv", String.format(Locale.ROOT, "%.2f", flowMeas * 3.6));
        text("sp", String.format(Locale.ROOT, "SP %.1f T/H", sp()));
        text("tot", String.format(Locale.ROOT, "%.3f T", totMeas / 1000));
        text("bt", mode() == 2 ? String.format(Locale.ROOT, "B %.2f/%.1f", batchMeas / 1000, batchT()) : String.format(Locale.ROOT, "BELT %.0f%%", u));
        text("cal", String.format(Locale.ROOT, "Z %+.1f%% S %.3f", zeroPct(), span));
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (estop()) { started = false; TileConveyor c = conveyor(); if (c != null) c.wiredPress("stop", "weigh-feeder"); event("E-STOP (" + who(p) + ")"); } return estop() ? "§cE-STOP - feeder and conveyor stopped" : "§aE-stop released"; }
        if (id.equals("s_mode")) { ctl.set(id, Math.floorMod(ctl.get(id) + 1, MODE.length)); note("MODE " + MODE[mode()]); return "§eMode " + MODE[mode()] + (mode() == 1 ? " - the PI loop holds the mass flow" : mode() == 2 ? " - feeds the batch, then stops" : " - SPD+ / SPD- set the belt"); }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("hop")) { if (p == null) return "§7The hopper is filled by hand"; p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE, world, pos.getX(), pos.getY(), pos.getZ()); return ""; }
        return super.controlPress(id, p);
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start": if (!runKey()) return "§cRUN key is OFF"; if (estop()) return "§cE-STOP is in"; if (conveyor() == null) return "§cNo conveyor under / beside the feeder"; started = true; batchDone = false; event("START " + MODE[mode()] + " SP " + sp() + " t/h (" + who(p) + ")"); return "§aFeeder started";
            case "stop": started = false; event("STOP (" + who(p) + ")"); return "§eFeeder stopped";
            case "spdu": if (mode() != 0) return "§7Belt speed is the loop's in " + MODE[mode()] + " - switch to MAN"; u = Math.min(100, u + 10); return "§7Belt " + f0(u) + " %";
            case "spdd": if (mode() != 0) return "§7Belt speed is the loop's in " + MODE[mode()] + " - switch to MAN"; u = Math.max(0, u - 10); return "§7Belt " + f0(u) + " %";
            case "vib": { boolean was = bridge > 0.05; bridge = Math.max(0, bridge - 0.3); PackSounds.play(world, pos, "machine.clunk", 0.8f, 0.6f); return was ? "§aVibrator - the arch over the outlet breaks up" : "§7Vibrator - the hopper was flowing freely"; }
            case "zero":
                if (!running() || hopperItems() > 0) return "§cZERO needs the belt RUNNING with the hopper EMPTY";
                zeroAt = world.getTotalWorldTime(); zero = 0; event("ZERO calibrated (" + who(p) + ")"); return "§aZero set - the load cells read 0 on the empty belt";
            case "span": { double was = span; spanAt = world.getTotalWorldTime(); span = 1.0; event(String.format(Locale.ROOT, "SPAN CAL with the test chain: factor %.3f -> 1.000 (%s)", was, who(p))); return "§aSpan calibrated"; }
            case "rtot": totMeas = 0; totTrue = 0; batchMeas = 0; batchDone = false; event("totalizer reset (" + who(p) + ")"); return "§7Totalizer reset";
            case "rbat": batchMeas = 0; batchDone = false; return "§7Batch reset - START feeds another " + batchT() + " t";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Weigh-Feeder " + tag(), (running() ? "§aRUN " : "§7STOP ") + MODE[mode()] + String.format(Locale.ROOT, " §f%.2f t/h", flowMeas * 3.6), page, "TREND", "CALIBRATION", "TOTALS", "LOG");
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§7Zero §f%+.2f %% §7of span (drifts ~0.08 kg/s a day) · span factor §f%.3f", zeroPct(), span));
                s.line("§7ZERO: run the belt empty, then press ZERO.  SPAN: hang the test chain, press SPAN CAL.");
                s.line(String.format(Locale.ROOT, "§7Material §f%s §7- %.0f kg per item · shear gate §f%d %% §7· loading §f%.1f kg/m", firstSlot() < 0 ? "none" : hopper.getStackInSlot(firstSlot()).getDisplayName(), kgPer(firstSlot() < 0 ? ItemStack.EMPTY : hopper.getStackInSlot(firstSlot())), gate(), gate() / 100.0 * KGM_FULL * kgPer(firstSlot() < 0 ? ItemStack.EMPTY : hopper.getStackInSlot(firstSlot())) / 50 * (1 - bridge)));
                s.line(bridge > 0.05 ? String.format(Locale.ROOT, "§cHopper BRIDGED: flow down %.0f %% - press VIBRATOR", bridge * 100) : "§aHopper flowing freely");
                s.bar("ZERO", Math.abs(zeroPct()), 5, Math.abs(zeroPct()) > 2 ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%+.2f %%", zeroPct()));
                s.bar("HOPPER", hopperPct(), 100, hopperPct() < 5 ? Pg.RED : Pg.CYAN, hopperItems() + " items, " + f0(hopperKg()) + " kg");
                s.button("zero", "ZERO", Pg.GREEN).button("span", "SPAN CAL", Pg.BLUE).button("vib", "VIBRATOR", Pg.AMBER).button("s_gate", "GATE", Pg.PURPLE);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Totalizer (as weighed) §f%.3f t   §7true mass §f%.3f t   §7error §f%+.2f %%", totMeas / 1000, totTrue / 1000, totTrue > 0 ? (totMeas - totTrue) / totTrue * 100 : 0));
                s.line(String.format(Locale.ROOT, "§7Batch §f%.2f / %.1f t %s", batchMeas / 1000, batchT(), batchDone ? "§aCOMPLETE" : ""));
                s.line(String.format(Locale.ROOT, "§7Belt speed §f%.0f %% §7(%.2f m/s) · drive §f%.1f kW", u, u / 100 * VMAX, watts() / 1000));
                s.bar("BATCH", batchMeas / 1000, batchT(), batchDone ? Pg.GREEN : Pg.BLUE, String.format(Locale.ROOT, "%.2f t", batchMeas / 1000));
                s.button("s_batch", "BATCH SIZE", Pg.PURPLE).button("rbat", "NEW BATCH", Pg.BLUE).button("rtot", "RESET TOTAL", Pg.GREY);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.pen("SP t/h", 0xFFFFFF, 0, 12, Double.NaN, tSp.get()).pen("PV t/h", 0x60FF60, 0, 12, sp(), tPv.get()).pen("BELT %", 0xFFB020, 0, 100, Double.NaN, tSpd.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7SP §f%.1f t/h  §7PV §a%.2f t/h  §7belt §f%.0f %%  §7mode §f%s  §7conveyor %s", sp(), flowMeas * 3.6, u, MODE[mode()], conveyor() == null ? "§cNONE" : "§aOK"));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_sp", "SETPOINT", Pg.BLUE).button("s_mode", "MODE", Pg.PURPLE).button("spdu", "SPD+", Pg.GREY).button("spdd", "SPD-", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        t.setTag("hop", TileFurniture.save(hopper)); t.setDouble("u", u); t.setDouble("tot", totMeas); t.setDouble("totT", totTrue); t.setDouble("bat", batchMeas);
        t.setBoolean("bdone", batchDone); t.setLong("zeroAt", zeroAt); t.setLong("spanAt", spanAt); t.setBoolean("on", started); t.setDouble("bridge", bridge);
    }
    @Override
    protected void restore(NBTTagCompound t) {
        TileFurniture.load(hopper, t.getCompoundTag("hop")); u = t.getDouble("u"); totMeas = t.getDouble("tot"); totTrue = t.getDouble("totT"); batchMeas = t.getDouble("bat");
        batchDone = t.getBoolean("bdone"); zeroAt = t.getLong("zeroAt"); spanAt = t.getLong("spanAt"); started = t.getBoolean("on"); bridge = t.getDouble("bridge");
    }

    // ---- self-test: the feeder maths without a world ------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // full gate, grain: 30 kg/m x 0.3 m/s = 9 kg/s = 32.4 t/h > the 12 t/h top setpoint: every setpoint reachable
        if (KGM_FULL * VMAX * 3.6 < SP[SP.length - 1]) bad.add("full gate + full speed can't reach the top setpoint");
        // the PI loop on a first-order belt: settles on 4 t/h within 2 minutes
        Pid pid = new Pid();
        double flow = 0, loading = 0.5 * KGM_FULL, sp = 4000 / 3600.0, span = 12000 / 3600.0;
        for (int k = 0; k < 120; k++) { double u = pid.step(flow / span * 100, sp / span * 100, 0.6, 6, 0, 1); flow = loading * u / 100 * VMAX; }
        if (Math.abs(flow - sp) > sp * 0.03) bad.add(String.format(Locale.ROOT, "PI loop: 4 t/h target, %.2f t/h after 2 min", flow * 3.6));
        if (kgPer(ItemStack.EMPTY) <= 0) bad.add("item mass");
        return bad;
    }
}
