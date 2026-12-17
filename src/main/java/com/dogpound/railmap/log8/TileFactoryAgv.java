package com.dogpound.railmap.log8;

import com.dogpound.railmap.factory.block.TilePort;
import com.dogpound.railmap.factory.conveyor.TileConveyor;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.stn7.EntityAgv;
import com.dogpound.railmap.stn7.TileAgvDispatcher;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

import java.util.*;

/**
 * Factory AGV Fleet Desk (batch 8 #19): the batch 7 AGV dispatcher (stn7 - fleet, jobs, AUTO, batteries + chargers,
 * laser scanners, zone control, stand-off and strand alarms, recorder) driving a fleet of small factory tote AGVs
 * that carry PARTS between the factory's machine hatches instead of containers between cranes.
 * <ul>
 *   <li>Stations P1-P6 (Signal Wrench): a factory machine's item hatch or controller (HATCH), a conveyor belt (BELT), or
 *       any inventory - chest, AS/RS P&amp;D station, paint booth, curing oven (STORE).</li>
 *   <li>Taught routes: set FROM and TO, then Signal-Wrench floor blocks onto WAYPOINT one after another - the AGVs
 *       drive that route (the guide path between the points) for the FROM-TO leg. CLEAR ROUTE forgets it.</li>
 *   <li>A trip carries one tote (up to a stack); AUTO keeps parts flowing FROM to TO (a kanban loop).</li>
 * </ul>
 */
public class TileFactoryAgv extends TileAgvDispatcher {
    static final String[] FKIND = {"---", "HATCH", "BELT", "STORE"};
    static final double[] SPEED = {1.0, 0.5, 1.5};
    static final int MAX_WP = 16;

    /** taught routes: from * PTS + to -> waypoints {x, y, z} */
    final Map<Integer, List<double[]>> routes = new HashMap<>();
    final int[] wpi = new int[8], lastPhase = new int[8];

    @Override public String wiredName() { return "Factory AGV fleet " + pos.getX() + "," + pos.getZ(); }
    @Override protected int fleetCount() { return Log8Config.fagvCount; }
    @Override protected String kindName(int k) { return FKIND[Math.max(0, Math.min(3, k))]; }
    @Override protected String boxName(ItemStack s) { return s.isEmpty() ? "empty tote" : s.getCount() + "x " + s.getDisplayName(); }
    @Override protected EntityAgv makeEntity(int i) { return new EntityFactoryAgv(world, pos, i); }
    @Override protected void custody(ItemStack box, int pt, String text) { }
    @Override protected double speed() { return Log8Config.fagvSpeed * SPEED[Math.floorMod(ctl.get("s_speed"), 3)]; }

    @Override
    protected int kind(int i) {
        BlockPos p = point(i);
        if (p == null || !world.isBlockLoaded(p)) return 0;
        TileEntity t = world.getTileEntity(p);
        if (t instanceof TilePort || t instanceof TileMachine) return handler(i) != null ? 1 : 0;
        if (t instanceof TileConveyor) return 2;
        return inv(t) != null ? 3 : 0;
    }

    @Override
    protected IItemHandler handler(int i) {
        BlockPos p = point(i);
        if (p == null || !world.isBlockLoaded(p)) return null;
        TileEntity t = world.getTileEntity(p);
        if (t instanceof TileMachine m) return ctl.get("s_side") == 1 ? m.inputView() : m.outputView();
        return inv(t);
    }

    @Override
    protected int boxesAt(int i) {
        IItemHandler h = handler(i);
        int n = 0;
        if (h != null) for (int s = 0; s < h.getSlots(); s++) if (!h.extractItem(s, 1, true).isEmpty()) n++;
        return n;
    }

    @Override
    protected boolean room(int i) {
        IItemHandler h = handler(i);
        if (h == null) return false;
        for (int s = 0; s < h.getSlots(); s++) if (h.getStackInSlot(s).isEmpty() || h.getStackInSlot(s).getCount() < Math.min(h.getSlotLimit(s), h.getStackInSlot(s).getMaxStackSize())) return true;
        return false;
    }

    @Override
    protected ItemStack take(int i) {
        IItemHandler h = handler(i);
        if (h == null) return ItemStack.EMPTY;
        for (int s = 0; s < h.getSlots(); s++) {
            ItemStack x = h.extractItem(s, Log8Config.fagvLoad, true);
            if (!x.isEmpty()) return h.extractItem(s, x.getCount(), false);
        }
        return ItemStack.EMPTY;
    }

    @Override
    protected boolean put(int i, ItemStack box) {
        IItemHandler h = handler(i);
        if (h == null || !ItemHandlerHelper.insertItemStacked(h, box.copy(), true).isEmpty()) return false;
        return ItemHandlerHelper.insertItemStacked(h, box.copy(), false).isEmpty();
    }

    @Override
    protected double[] access(int i) {
        BlockPos p = point(i);
        if (p == null) return home(0);
        EnumFacing f = EnumFacing.getFacingFromVector(pos.getX() - p.getX(), 0, pos.getZ() - p.getZ());
        if (f.getAxis() == EnumFacing.Axis.Y) f = EnumFacing.NORTH;
        int y = p.getY();
        BlockPos stand = p.offset(f);
        while (y > p.getY() - 4 && world.isAirBlock(new BlockPos(stand.getX(), y - 1, stand.getZ()))) y--;
        return new double[]{p.getX() + 0.5 + f.getXOffset() * 1.2, y, p.getZ() + 0.5 + f.getZOffset() * 1.2};
    }

    /** the AGV follows the taught route of its FROM-TO leg, then the guide path to the station */
    @Override
    protected boolean drive(int idx, Agv a, double[] t) {
        if (idx < wpi.length && lastPhase[idx] != a.phase) { lastPhase[idx] = a.phase; wpi[idx] = 0; }
        if (idx < wpi.length && a.phase == TO_DROP) {
            List<double[]> r = routes.get(a.from * PTS + a.to);
            if (r != null) {
                while (wpi[idx] < r.size()) {
                    if (super.drive(idx, a, r.get(wpi[idx]))) wpi[idx]++;
                    else return false;
                }
            }
        }
        return super.drive(idx, a, t);
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (pick.distanceSq(pos) > (double) Log8Config.fagvReach * Log8Config.fagvReach) return "§cOut of the AGV area (" + Log8Config.fagvReach + " blocks from the desk)";
        if (control.equals("wp")) {
            int key = sFrom() * PTS + sTo();
            if (sFrom() == sTo()) return "§eSet FROM and TO to the leg you are teaching first";
            List<double[]> r = routes.computeIfAbsent(key, k -> new ArrayList<>());
            if (r.size() >= MAX_WP) return "§cThat route already has " + MAX_WP + " waypoints - CLEAR ROUTE to start again";
            r.add(new double[]{pick.getX() + 0.5, pick.getY() + 1, pick.getZ() + 0.5});
            event("ROUTE P" + (sFrom() + 1) + ">P" + (sTo() + 1) + " waypoint " + r.size() + " at " + pick.getX() + "," + (pick.getY() + 1) + "," + pick.getZ() + " taught by " + who(who));
            controlsChanged();
            return "§aWaypoint " + r.size() + " of route P" + (sFrom() + 1) + " > P" + (sTo() + 1);
        }
        if (control.length() != 2 || control.charAt(0) != 'p' || !Character.isDigit(control.charAt(1))) return null;
        int i = control.charAt(1) - '1';
        if (i < 0 || i >= PTS) return null;
        long was = pt[i];
        pt[i] = pick.toLong();
        int k = kind(i);
        if (k == 0) { pt[i] = was; return "§cA station is a machine hatch / controller, a conveyor belt or an inventory"; }
        event("STATION P" + (i + 1) + " = " + FKIND[k] + " at " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who));
        controlsChanged();
        return "§aP" + (i + 1) + " = " + FKIND[k] + " at " + pick.getX() + " " + pick.getY() + " " + pick.getZ();
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "clrrt": {
                List<double[]> r = routes.remove(sFrom() * PTS + sTo());
                event("ROUTE P" + (sFrom() + 1) + ">P" + (sTo() + 1) + " cleared by " + who(p));
                return "§7Route P" + (sFrom() + 1) + " > P" + (sTo() + 1) + " cleared (" + (r == null ? 0 : r.size()) + " waypoints)";
            }
            case "wp": {
                List<double[]> r = routes.get(sFrom() * PTS + sTo());
                return "§7Route P" + (sFrom() + 1) + " > P" + (sTo() + 1) + ": " + (r == null ? "not taught (guide path)" : r.size() + " waypoints") + " - pick a floor block with the Signal Wrench and click here to add one";
            }
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected void serverTick() {
        super.serverTick();
        if (age % 20 != 13) return;
        boolean on = powered();
        List<double[]> r = routes.get(sFrom() * PTS + sTo());
        put("rt", on && r != null && !r.isEmpty());
        text("wps", on ? (r == null ? "GUIDE" : r.size() + " WP") : "");
        put("side", on && ctl.get("s_side") == 1);
        int carried = 0;
        for (Agv a : agvs) if (!a.box.isEmpty()) carried += a.box.getCount();
        text("parts", on ? carried + " PCS" : "");
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        if (page == 4) {
            Scr s = new Scr("Factory AGV Fleet " + at(), !powered() ? "§cNO 12 V" : busyCount() + "/" + agvs.size() + " busy", page, "FLEET", "STATIONS", "JOBS", "LOG", "ROUTES");
            s.line("§fTaught routes (FROM > TO): the AGV drives through the waypoints in order, then to the station.");
            for (Map.Entry<Integer, List<double[]>> e : new TreeMap<>(routes).entrySet()) {
                StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "§eP%d > P%d §f%d wp:", e.getKey() / PTS + 1, e.getKey() % PTS + 1, e.getValue().size()));
                for (double[] w : e.getValue()) b.append(String.format(Locale.ROOT, " §7(%.0f %.0f %.0f)", w[0], w[1], w[2]));
                s.line(b.toString());
            }
            if (routes.isEmpty()) s.line("§8No routes taught - every leg uses the guide path (along X, then Z).");
            s.line("§7Teach: set FROM + TO on the desk, pick floor blocks with the Signal Wrench and click WAYPOINT for each, in order.");
            s.line("§7HATCH stations: the SIDE key picks the machine's INPUT (deliver) or OUTPUT (collect) view when you link the controller itself.");
            return s.build();
        }
        NBTTagCompound t = super.screen(p, page);
        t.setString("title", "Factory AGV Fleet " + at());
        NBTTagList tabs = t.getTagList("tabs", 8);
        if (tabs.tagCount() > 1) tabs.set(1, new NBTTagString("STATIONS"));
        tabs.appendTag(new NBTTagString("ROUTES"));
        t.setTag("tabs", tabs);
        return t;
    }

    int busyCount() { int n = 0; for (Agv a : agvs) if (a.phase != IDLE && a.phase != CHARGING) n++; return n; }

    @Override
    protected void store(NBTTagCompound t) {
        super.store(t);
        NBTTagCompound r = new NBTTagCompound();
        for (Map.Entry<Integer, List<double[]>> e : routes.entrySet()) {
            NBTTagList l = new NBTTagList();
            for (double[] w : e.getValue()) { NBTTagCompound c = new NBTTagCompound(); c.setDouble("x", w[0]); c.setDouble("y", w[1]); c.setDouble("z", w[2]); l.appendTag(c); }
            r.setTag(String.valueOf(e.getKey()), l);
        }
        t.setTag("routes", r);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        super.restore(t);
        routes.clear();
        NBTTagCompound r = t.getCompoundTag("routes");
        for (String k : r.getKeySet()) {
            NBTTagList l = r.getTagList(k, 10);
            List<double[]> w = new ArrayList<>();
            for (int i = 0; i < l.tagCount(); i++) { NBTTagCompound c = l.getCompoundTagAt(i); w.add(new double[]{c.getDouble("x"), c.getDouble("y"), c.getDouble("z")}); }
            try { routes.put(Integer.parseInt(k), w); } catch (NumberFormatException ignored) { }
        }
    }
}
