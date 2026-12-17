package com.dogpound.railmap.fac11;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Condition Monitoring + Auto-Lube Cabinet (her ChatGPT factory list #29, 12-11): predictive maintenance on top of the
 * breakdown / repair system. Wireless vibration + temperature sensors on every machine within 32 blocks (factory plants
 * and the full-size machines):
 * <ul>
 *   <li>DASHBOARD: per machine the overall vibration (mm/s RMS, ISO 10816 zone A-D), bearing temperature, wear of the
 *   bearings / belts (the same wear that makes them fail - Terminal.wear), lubrication %, operating hours, and the
 *   REMAINING USEFUL LIFE: a straight line through the wear trend -> hours until the bearings / belts give up.</li>
 *   <li>MACHINE: the selected machine's vibration, temperature and lube trends (20 min at 10 s).</li>
 *   <li>WORK ORDERS: everything due - zone C / D vibration, hot bearings, dry bearings, RUL under 1 h.</li>
 *   <li>LUBE: the centralised grease system. Running machines use their grease up (dry bearings wear 2-4x faster and run
 *   hot + rough). With LUBE AUTO the pump greases every machine under 60 % (a slime ball = one grease shot, +40 %);
 *   GREASE NOW runs a cycle by hand.</li>
 *   <li>PM SERVICE: with the selected machine STOPPED, fits a new bearing set from the SPARES drawer (a Ball Bearing,
 *   or a Drive Belt for belt drives) before it fails - wear back to 0, lube 100 %.</li>
 * </ul>
 * Alarms: VIBRATION ALERT (C) / DANGER (D), BEARING HOT, LUBE LOW, SERVICE DUE, GREASE EMPTY. 12 V + 120 / 240 V AC.
 */
public class TileCondMon extends DcsTile implements IFurniture {
    public static int RANGE = 32;
    static final String[] STORES = {"Grease cartridges (slime balls)", "PM spares (ball bearings, drive belts)"};
    final InventoryBasic[] inv = {new InventoryBasic(STORES[0], true, 9), new InventoryBasic(STORES[1], true, 9)};
    final List<Long> seen = new ArrayList<>();
    final Map<Long, Trend[]> trends = new HashMap<>();
    /** wear samples for the remaining-life line: pos -> {hours, wear} pairs */
    final Map<Long, Deque<double[]>> hist = new HashMap<>();
    long sel;
    int pumpFlash, lastCycle, strokes;
    /** grease pump strokes before its motor winding gives up (Copper Winding part) */
    public static int PUMP_LIFE = 600;

    public TileCondMon() { for (InventoryBasic i : inv) i.addInventoryChangeListener(x -> markDirty()); }

    @Override public IInventory storage(int k) { return k >= 0 && k < 2 ? inv[k] : null; }
    @Override public String storeName(int k) { return STORES[k]; }
    @Override public int storeSize(int k) { return 9; }
    @Override public void dropAll() { for (InventoryBasic i : inv) InventoryHelper.dropInventoryItems(world, pos, i); }

    @Override public String wiredName() { return "Condition monitor " + tag(); }
    @Override protected double watts() { return 90 + (pumpFlash > 0 ? 370 : 0); }
    boolean autoLube() { return ctl.get("k_lube") == 1; }
    int grease() { int n = 0; for (int i = 0; i < 9; i++) { ItemStack s = inv[0].getStackInSlot(i); if (s.getItem() == Items.SLIME_BALL) n += s.getCount(); } return n; }

    List<Plant> plants() { List<Plant> l = new ArrayList<>(); for (long p : seen) { Plant x = Plant.at(world, BlockPos.fromLong(p)); if (x != null && x.term != null) l.add(x); } return l; }

    /** remaining useful life, hours (NaN: not enough trend yet / not wearing) */
    double rul(Plant p) {
        Deque<double[]> h = hist.get(p.pos.toLong());
        if (h == null || h.size() < 3) return Double.NaN;
        double n = h.size(), sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (double[] q : h) { sx += q[0]; sy += q[1]; sxx += q[0] * q[0]; sxy += q[0] * q[1]; }
        double d = n * sxx - sx * sx;
        if (Math.abs(d) < 1e-12) return Double.NaN;
        double slope = (n * sxy - sx * sy) / d;                                      // wear per run hour
        if (slope <= 1e-6) return Double.NaN;
        return (1 - p.wear()) / slope;
    }

    String rulText(Plant p) { double r = rul(p); return Double.isNaN(r) ? "--" : r > 99 ? ">99 h" : String.format(Locale.ROOT, "%.1f h", r); }

    @Override
    public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        List<Plant> l = plants();
        int due = 0; for (Plant p : l) if (due(p) != null) due++;
        return l.size() + " machines monitored · " + due + " work orders · grease " + grease() + (autoLube() ? " · AUTO LUBE" : "");
    }

    @Override public int wiredLamp() { return !live() ? 3 : grease() == 0 ? 2 : 1; }

    @Override
    public void gearInfo(Map<String, Object> m) {
        List<Plant> l = plants();
        int worst = 100, due = 0;
        for (Plant p : l) { worst = Math.min(worst, p.health()); if (due(p) != null) due++; }
        m.put("machines", l.size()); m.put("worstHealth", worst); m.put("workOrders", due); m.put("grease", grease());
        Plant s = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
        if (s != null) { m.put("selVib", Math.round(s.vibration(world.rand) * 100) / 100.0); m.put("selTemp", Math.round(s.bearingTemp())); m.put("selRul", rul(s)); m.put("selHealth", s.health()); }
    }

    /** why this machine needs a work order (null: healthy) */
    String due(Plant p) {
        double v = p.vibration(world.rand);
        if (p.term != null && p.term.fail != null) return "FAILED: " + p.term.fail.label + " - repair";
        if (Plant.zone(v).equals("D")) return String.format(Locale.ROOT, "VIBRATION DANGER %.1f mm/s - stop + change bearings", v);
        if (p.bearingTemp() > 85) return String.format(Locale.ROOT, "BEARING HOT %.0f °C", p.bearingTemp());
        if (p.lube() < 20) return "DRY BEARINGS - grease (lube " + p.lube() + " %)";
        double r = rul(p);
        if (!Double.isNaN(r) && r < 1 || p.wear() > 0.85) return "SERVICE DUE - RUL " + rulText(p) + ", wear " + Math.round(p.wear() * 100) + " %";
        if (Plant.zone(v).equals("C")) return String.format(Locale.ROOT, "VIBRATION ALERT %.1f mm/s - plan a service", v);
        return null;
    }

    @Override
    protected void second() {
        if (pumpFlash > 0) pumpFlash--;
        boolean on = live();
        if (age % 100 < 20 || seen.isEmpty()) { seen.clear(); for (Plant p : Plant.scan(world, pos, RANGE)) seen.add(p.pos.toLong()); }
        List<Plant> l = plants();
        int alert = 0, danger = 0, hot = 0, dry = 0, svc = 0, worst = 100;
        Plant worstP = null;
        for (Plant p : l) {
            double v = p.vibration(world.rand);
            String z = Plant.zone(v);
            if (z.equals("C")) alert++;
            if (z.equals("D")) danger++;
            if (p.bearingTemp() > 85) hot++;
            if (p.lube() < 20) dry++;
            double r = rul(p);
            if (!Double.isNaN(r) && r < 1 || p.wear() > 0.85) svc++;
            if (p.health() < worst) { worst = p.health(); worstP = p; }
            long k = p.pos.toLong();
            if (age % 200 < 20) {                                                   // every 10 s
                Trend[] t = trends.computeIfAbsent(k, x -> new Trend[]{new Trend(120), new Trend(120), new Trend(120)});
                t[0].add((float) v); t[1].add((float) p.bearingTemp()); t[2].add(p.lube());
                Deque<double[]> h = hist.computeIfAbsent(k, x -> new ArrayDeque<>());
                if (h.isEmpty() || p.hours() - h.peekLast()[0] > 0.01) { h.addLast(new double[]{p.hours(), p.wear()}); while (h.size() > 40) h.removeFirst(); }
                if (!h.isEmpty() && p.wear() < h.peekLast()[1] - 0.05) h.clear();        // serviced: start a new line
            }
        }
        trends.keySet().retainAll(seen); hist.keySet().retainAll(seen);
        if (on && age % 100 < 20) for (Plant p : l) {                              // R4: the trend calls the fitters BEFORE it fails
            String why = p.term != null && p.term.fail == null ? due(p) : null;
            if (why != null && (why.startsWith("VIBRATION") || why.startsWith("BEARING") || p.wear() >= 0.6))   // a real trend, not a stale RUL fit just after a service
                com.dogpound.railmap.incident.IncidentLog.get(world).workOrder(world, p.pos, p.name(), "PREDICTED: " + why, "CONDITION MONITOR " + tag(), false);
        }
        if (on && autoLube() && age % 200 < 20) lubeCycle(l, false);
        alarm("vibC", on && alert > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "VIBRATION ALERT (ISO zone C) on " + alert + " machine(s) - condition monitor " + tag());
        alarm("vibD", on && danger > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "VIBRATION DANGER (ISO zone D) on " + danger + " machine(s) - bearings about to fail - condition monitor " + tag());
        alarm("hot", on && hot > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "BEARING HOT on " + hot + " machine(s) - condition monitor " + tag());
        alarm("dry", on && dry > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LUBE LOW on " + dry + " machine(s) - grease them - condition monitor " + tag());
        alarm("svc", on && svc > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "SERVICE DUE on " + svc + " machine(s) (remaining life under 1 h) - condition monitor " + tag());
        alarm("grease", on && autoLube() && grease() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "GREASE EMPTY at the auto-lube " + tag() + " - slime balls into the grease drawer");
        put("alertL", on && alert > 0); put("dangerL", on && danger > 0 && age % 40 < 20); put("hotL", on && hot > 0); put("lubeL", on && dry > 0);
        put("svcL", on && svc > 0); put("pumpL", on && pumpFlash > 0); put("autoL", on && autoLube()); put("emptyL", on && grease() == 0);
        put("g_worst", on ? 100 - worst : 0);
        put("g_grease", on ? Math.min(100, grease() * 100 / 64) : 0);
        text("d_mach", on ? l.size() + " MCH " + (alert + danger) + " VIB" : "");
        text("d_worst", on && worstP != null ? worstP.name().split(" ")[0] + " " + worst + "%" : "");
        Plant s = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
        text("d_sel", on && s != null ? String.format(Locale.ROOT, "%.1fMM %.0fC", s.vibration(world.rand), s.bearingTemp()) : on ? "SELECT" : "");
    }

    /** one grease shot into every machine under 60 % (or every one, by hand) */
    int lubeCycle(List<Plant> l, boolean all) {
        int n = 0;
        for (Plant p : l) {
            if (p.term == null || p.lube() >= (all ? 95 : 60)) continue;
            if (term.fail != null) break;
            if (!takeGrease()) { note("GREASE EMPTY - " + p.name() + " not greased"); break; }
            p.term.lube = Math.min(100, p.term.lube + 40);
            if (++strokes >= PUMP_LIFE) term.fail(world, pos, com.dogpound.railmap.wire.Terminal.Fail.WINDING, "grease pump motor burnt out after " + strokes + " strokes", wiredName());
            p.te.markDirty();
            n++;
            if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.SLIME, p.pos.getX() + 0.5, p.pos.getY() + 1.2, p.pos.getZ() + 0.5, 6, 0.3, 0.2, 0.3, 0.02);
        }
        if (n > 0) { pumpFlash = 4; lastCycle = (int) (world.getTotalWorldTime() / 20); note("LUBE CYCLE: " + n + " machine(s) greased"); PackSounds.play(world, pos, "machine.clunk", 0.5f, 0.8f); }
        return n;
    }

    boolean takeGrease() {
        for (int i = 0; i < 9; i++) { ItemStack s = inv[0].getStackInSlot(i); if (s.getItem() == Items.SLIME_BALL) { s.shrink(1); if (s.isEmpty()) inv[0].setInventorySlotContents(i, ItemStack.EMPTY); inv[0].markDirty(); return true; } }
        return false;
    }

    String pmService(EntityPlayer p) {
        Plant x = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
        if (x == null || x.term == null) return "§cSelect a machine first (DASHBOARD, or PREV / NEXT)";
        if (x.running()) return "§cSTOP " + x.fullName() + " first - no bearing change on a turning machine (lock it out)";
        if (x.term.fail != null) return "§cIt has already failed (" + x.term.fail.label + ") - repair it the normal way: multimeter, wrench, part, screwdriver";
        for (ItemPart.Part want : new ItemPart.Part[]{ItemPart.Part.BEARING, ItemPart.Part.BELT})
            for (int i = 0; i < 9; i++) {
                ItemStack s = inv[1].getStackInSlot(i);
                if (s.getItem() == com.dogpound.railmap.proxy.CommonProxy.part && s.getMetadata() == want.ordinal()) {
                    s.shrink(1); if (s.isEmpty()) inv[1].setInventorySlotContents(i, ItemStack.EMPTY); inv[1].markDirty();
                    int was = (int) Math.round(x.wear() * 100);
                    x.term.wear = 0; x.term.lube = 100; x.te.markDirty();
                    hist.remove(x.pos.toLong());
                    event("PM SERVICE on " + x.name() + ": new " + want.label + " fitted at " + was + " % wear (" + who(p) + ")");
                    PackSounds.play(world, x.pos, "machine.clunk", 0.8f, 1.2f);
                    return "§a" + want.label + " fitted on " + x.fullName() + " - wear 0 %, greased";
                }
            }
        return "§cNo Ball Bearing or Drive Belt in the SPARES drawer";
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        int z = switch (id) { case "zgrease" -> 0; case "zspares" -> 1; default -> -1; };
        if (z >= 0) { if (p == null) return "§7The drawers are filled by hand"; p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + z, world, pos.getX(), pos.getY(), pos.getZ()); return ""; }
        return super.controlPress(id, p);
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        List<Plant> l = plants();
        switch (id) {
            case "lubenow": { int n = lubeCycle(l, true); return n > 0 ? "§a" + n + " machine(s) greased" : grease() == 0 ? "§cNo grease (slime balls)" : "§7All bearings are full"; }
            case "svc": return pmService(p);
            case "next": case "prev": {
                if (l.isEmpty()) return "§7No machines in range";
                int i = 0; for (int k = 0; k < l.size(); k++) if (l.get(k).pos.toLong() == sel) i = k;
                i = Math.floorMod(i + (id.equals("next") ? 1 : -1), l.size());
                sel = l.get(i).pos.toLong();
                return "§b" + l.get(i).fullName() + " §7health " + l.get(i).health() + " % · RUL " + rulText(l.get(i));
            }
            default:
                if (id.startsWith("sel:")) { sel = Long.parseLong(id.substring(4)); jump = true; return ""; }
                return null;
        }
    }

    boolean jump;

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        if (jump) { jump = false; page = 1; }
        List<Plant> l = plants();
        Pg s = new Pg("Condition Monitoring " + tag(), Recorder.clock(world, world.getTotalWorldTime()), page, "DASHBOARD", "MACHINE", "WORK ORDERS", "LUBE");
        Plant x = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
        switch (page) {
            case 1 -> {
                if (x == null) { s.line("§7Select a machine on the DASHBOARD"); break; }
                double v = x.vibration(world.rand);
                s.line(String.format(Locale.ROOT, "§b%s§7 · %s · %.2f mm/s zone %s · %.0f °C · lube %d %% · %.1f run h · RUL %s · health %d %%", x.fullName(), x.state(), v, Plant.zone(v), x.bearingTemp(), x.lube(), x.hours(), rulText(x), x.health()));
                Trend[] t = trends.get(sel);
                s.span("last 20 min (10 s)");
                if (t != null) {
                    s.pen("VIB mm/s", Pg.PURPLE, 0, 12, 7.1, t[0].get());
                    s.pen("BRG °C", Pg.AMBER, 0, 120, 85, t[1].get());
                    s.pen("LUBE %", Pg.CYAN, 0, 100, 20, t[2].get());
                }
                s.bar("WEAR", x.wear() * 100, 100, x.wear() > 0.85 ? Pg.RED : x.wear() > 0.6 ? Pg.AMBER : Pg.GREEN, Math.round(x.wear() * 100) + " % of bearing / belt life");
                String d = due(x);
                s.line(d == null ? "§aNo work order - healthy" : "§6WORK ORDER: " + d);
                s.button("svc", "PM SERVICE", Pg.GREEN).button("lubenow", "GREASE", Pg.CYAN).button("prev", "<", Pg.GREY).button("next", ">", Pg.GREY);
            }
            case 2 -> {
                int n = 0;
                for (Plant q : l) { String d = due(q); if (d != null) { s.line("§6" + q.name() + " §f" + d); n++; } }
                if (n == 0) s.line("§aNo work orders - every machine is healthy");
            }
            case 3 -> {
                s.bar("GREASE", grease(), 64, grease() == 0 ? Pg.RED : Pg.CYAN, grease() + " shots (slime balls)");
                s.line("§7AUTO LUBE " + (autoLube() ? "§aON§7 - greases every machine under 60 % each 10 s" : "§cOFF§7 - turn the LUBE key") + (lastCycle > 0 ? " · last cycle " + Recorder.clock(world, lastCycle * 20L) : ""));
                for (Plant q : l) s.bar(q.name(), q.lube(), 100, q.lube() < 20 ? Pg.RED : q.lube() < 60 ? Pg.AMBER : Pg.CYAN, q.lube() + " %");
                s.button("lubenow", "GREASE NOW", Pg.CYAN);
            }
            default -> {
                s.line("§7" + l.size() + " machines within " + RANGE + " blocks - vibration zone, bearing °C, wear, lube, hours, RUL - click for its trends");
                int i = 0;
                for (Plant q : l) {
                    if (i >= 30) break;
                    double v = q.vibration(world.rand);
                    String z = Plant.zone(v);
                    int col = z.equals("D") || q.health() < 15 ? Pg.RED : z.equals("C") || q.lube() < 20 || q.health() < 40 ? Pg.AMBER : Pg.GREEN;
                    s.box(1 + (i % 5) * 19.8, 2 + (i / 5) * 8, 19, 7, col, q.name().replaceAll(" -?\\d+,-?\\d+$", "") + "/" + String.format(Locale.ROOT, "%s %.1f %.0fC L%d RUL %s", z, v, q.bearingTemp(), q.lube(), rulText(q)), "sel:" + q.pos.toLong());
                    i++;
                }
            }
        }
        return s.build();
    }

    /** grease (slime balls) and PM spares come in by hopper / belt / belt tunnel too */
    private final net.minecraftforge.items.IItemHandler input = new net.minecraftforge.items.IItemHandler() {
        @Override public int getSlots() { return 1; }
        @Override public ItemStack getStackInSlot(int i) { return ItemStack.EMPTY; }
        @Override public ItemStack insertItem(int i, ItemStack st, boolean sim) {
            int k = st.getItem() == Items.SLIME_BALL ? 0 : st.getItem() == com.dogpound.railmap.proxy.CommonProxy.part && (st.getMetadata() == ItemPart.Part.BEARING.ordinal() || st.getMetadata() == ItemPart.Part.BELT.ordinal()) ? 1 : -1;
            return k < 0 ? st : net.minecraftforge.items.ItemHandlerHelper.insertItemStacked(new net.minecraftforge.items.wrapper.InvWrapper(inv[k]), st, sim);
        }
        @Override public ItemStack extractItem(int i, int n, boolean sim) { return ItemStack.EMPTY; }
        @Override public int getSlotLimit(int i) { return 64; }
    };

    @Override public boolean hasCapability(net.minecraftforge.common.capabilities.Capability<?> c, net.minecraft.util.EnumFacing f) { return c == net.minecraftforge.items.CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @SuppressWarnings("unchecked")
    @Override public <T> T getCapability(net.minecraftforge.common.capabilities.Capability<T> c, net.minecraft.util.EnumFacing f) {
        return c == net.minecraftforge.items.CapabilityItemHandler.ITEM_HANDLER_CAPABILITY ? (T) input : super.getCapability(c, f);
    }

    @Override
    protected void store(NBTTagCompound t) { for (int i = 0; i < 2; i++) t.setTag("inv" + i, TileFurniture.save(inv[i])); t.setLong("sel", sel); t.setInteger("strokes", strokes); }

    @Override
    protected void restore(NBTTagCompound t) { for (int i = 0; i < 2; i++) TileFurniture.load(inv[i], t.getCompoundTag("inv" + i)); sel = t.getLong("sel"); strokes = t.getInteger("strokes"); }
}
