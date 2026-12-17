package com.dogpound.railmap.stn7;

import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.immersiverailroading.entity.Freight;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.TileContainerTerminal;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemContainer;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.scan.SwitchControl;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.*;

/**
 * AGV Dispatcher (batch 7 #53): the control desk of a fleet of automated guided vehicles that move containers around a
 * container yard. Link up to six TRANSFER POINTS with the Signal Wrench (pick, then click the point's button):
 * <ul>
 *   <li>a Container Terminal = its crane's APRON (the crane sets boxes down on / lifts them off the AGV there);</li>
 *   <li>a rail block = a RAIL LANE (the IR freight car standing within 4 blocks of it, stopped);</li>
 *   <li>any inventory (a chest at a truck bay, a warehouse dock) = a TRUCK GATE.</li>
 * </ul>
 * MANUAL: pick FROM and TO, DISPATCH - one box moves. AUTO: the dispatcher keeps moving boxes FROM -> TO while there is
 * a box to take and room to put it. Free AGVs (battery over 20 %) take the jobs nearest-first; they drive the guide
 * path (along X, then Z) at their real speed, slower loaded, lift the box on and off their deck (8 s), and come home to
 * their charging spots when low (charging is a real load on the desk's mains supply). Laser scanners stop an AGV for
 * anyone in its path (and it hoots); zone control stops it behind another AGV - a stand-off longer than 30 s is a
 * traffic alarm. A flat battery strands it (alarm; RESET tows it home). Every pick and drop is a custody event on the
 * box. E-STOP or no 12 V: every AGV stops where it is.
 */
public class TileAgvDispatcher extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final com.dogpound.railmap.ctl.Drawers drawers = new com.dogpound.railmap.ctl.Drawers(this, new String[]{"dr1", "dr2"}, new String[]{"Dispatcher's drawer", "Spare parts cupboard"}, new int[]{9, 18});
    @Override public net.minecraft.inventory.IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); dropBoxes(); }

    public static final int PTS = 6, MAX_JOBS = 12, HANDLE_TICKS = 160;
    public static final int IDLE = 0, TO_PICK = 1, LOADING = 2, TO_DROP = 3, UNLOADING = 4, HOME = 5, CHARGING = 6, STRANDED = 7;
    public static final String[] PHASE = {"IDLE", "TO PICK", "LOADING", "TO DROP", "UNLOADING", "TO CHARGER", "CHARGING", "STRANDED"};
    static final double[] SPEED_F = {1.0, 0.5, 1.5};

    public static final class Agv {
        public double x, y, z;
        public float yaw;
        public ItemStack box = ItemStack.EMPTY;
        public int phase, from = -1, to = -1, handle, wait, blockedT, entity = -1, moves;
        public double battery = 100, odo;
        public boolean scanStop, zoneStop;
        /** 0 idle, 1 moving, 2 handling, 3 charging, 4 stopped / fault */
        public int beacon() { return phase == STRANDED || scanStop || zoneStop && blockedT > 100 ? 4 : phase == LOADING || phase == UNLOADING ? 2 : phase == CHARGING ? 3 : phase == IDLE ? 0 : 1; }
    }

    protected final long[] pt = new long[PTS];
    public final List<Agv> agvs = new ArrayList<>();
    protected final ArrayDeque<int[]> jobs = new ArrayDeque<>();
    protected int movesDay, scanStops;
    long day = -1;
    boolean wasStop;

    public TileAgvDispatcher() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240, Elec.Level.AC208)); Arrays.fill(pt, Long.MIN_VALUE); }

    @Override public String wiredName() { return "AGV dispatcher " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V - fleet stopped" : agvs.size() + " AGVs · " + busy() + " busy · " + jobs.size() + " jobs queued · " + movesDay + " moves today"; }
    @Override public int wiredLamp() { if (!powered()) return 3; for (Agv a : agvs) if (a.phase == STRANDED || a.blockedT > 600) return 2; return 1; }

    protected boolean fleetOn() { return powered() && ctl.get("k_on") == 1 && ctl.get("m_estop") == 0 && ctl.get("hold") == 0; }
    protected boolean auto() { return ctl.get("s_mode") == 1; }
    protected int sFrom() { return Math.floorMod(ctl.get("s_from"), PTS); }
    protected int sTo() { return Math.floorMod(ctl.get("s_to"), PTS); }
    protected double speed() { return Stn7Config.agvSpeed * SPEED_F[Math.floorMod(ctl.get("s_speed"), 3)]; }
    int busy() { int n = 0; for (Agv a : agvs) if (a.phase != IDLE && a.phase != CHARGING) n++; return n; }

    /** batch 8 E factory fleet hooks (log8.TileFactoryAgv): fleet size, names, the AGV entity */
    protected int fleetCount() { return Stn7Config.agvCount; }
    protected String kindName(int k) { return KIND[Math.max(0, Math.min(KIND.length - 1, k))]; }
    protected String boxName(ItemStack s) { return ItemContainer.pretty(s); }
    protected EntityAgv makeEntity(int i) { return new EntityAgv(world, pos, i); }

    // ---- transfer points --------------------------------------------------------------------------------------------
    protected BlockPos point(int i) { return i < 0 || i >= PTS || pt[i] == Long.MIN_VALUE ? null : BlockPos.fromLong(pt[i]); }

    /** 0 none, 1 terminal apron, 2 rail lane, 3 truck gate (inventory) */
    protected int kind(int i) {
        BlockPos p = point(i);
        if (p == null || !world.isBlockLoaded(p)) return 0;
        TileEntity t = world.getTileEntity(p);
        if (t instanceof TileContainerTerminal) return 1;
        if (SwitchControl.isRail(world, p)) return 2;
        return inv(t) != null ? 3 : 0;
    }

    static final String[] KIND = {"---", "CRANE", "RAIL", "GATE"};

    protected static IItemHandler inv(TileEntity t) {
        if (t == null) return null;
        if (t.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null)) return t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        return t instanceof IInventory i && i.getSizeInventory() > 0 ? new InvWrapper(i) : null;
    }

    /** the stopped IR freight car (or other inventory entity) on a rail lane */
    IItemHandler car(BlockPos p) {
        try {
            cam72cam.mod.world.World w = cam72cam.mod.world.World.get(world);
            IItemHandler best = null;
            double bd = 16;
            if (w != null) for (EntityRollingStock s : w.getEntities(EntityRollingStock.class)) {
                if (s.isDead() || !(s instanceof Freight f) || f.cargoItems == null) continue;
                if (s instanceof EntityMoveableRollingStock m && m.getCurrentSpeed() != null && Math.abs(m.getCurrentSpeed().metric()) > 1) continue;
                cam72cam.mod.math.Vec3d v = s.getPosition();
                double d = (v.x - p.getX() - 0.5) * (v.x - p.getX() - 0.5) + (v.z - p.getZ() - 0.5) * (v.z - p.getZ() - 0.5);
                if (d < bd && Math.abs(v.y - p.getY()) < 3) { bd = d; best = f.cargoItems.internal; }
            }
            return best;
        } catch (RuntimeException | LinkageError e) { return null; }
    }

    protected IItemHandler handler(int i) {
        BlockPos p = point(i);
        return switch (kind(i)) { case 2 -> car(p); case 3 -> inv(world.getTileEntity(p)); default -> null; };
    }

    protected int boxesAt(int i) {
        int k = kind(i);
        if (k == 1) return ((TileContainerTerminal) world.getTileEntity(point(i))).apron.isEmpty() ? 0 : 1;
        IItemHandler h = handler(i);
        int n = 0;
        if (h != null) for (int s = 0; s < h.getSlots(); s++) if (ItemContainer.is(h.getStackInSlot(s))) n++;
        return n;
    }

    protected boolean room(int i) {
        int k = kind(i);
        if (k == 1) return ((TileContainerTerminal) world.getTileEntity(point(i))).apron.isEmpty();
        IItemHandler h = handler(i);
        if (h == null) return false;
        for (int s = 0; s < h.getSlots(); s++) if (h.getStackInSlot(s).isEmpty()) return true;
        return false;
    }

    protected ItemStack take(int i) {
        int k = kind(i);
        if (k == 1) {
            TileContainerTerminal t = (TileContainerTerminal) world.getTileEntity(point(i));
            if (t.apron.isEmpty()) return ItemStack.EMPTY;
            ItemStack b = t.apron; t.apron = ItemStack.EMPTY; sync(t);
            return b;
        }
        IItemHandler h = handler(i);
        if (h != null) for (int s = 0; s < h.getSlots(); s++) if (ItemContainer.is(h.getStackInSlot(s))) return h.extractItem(s, 1, false);
        return ItemStack.EMPTY;
    }

    protected boolean put(int i, ItemStack box) {
        int k = kind(i);
        if (k == 1) {
            TileContainerTerminal t = (TileContainerTerminal) world.getTileEntity(point(i));
            if (!t.apron.isEmpty()) return false;
            t.apron = box; sync(t);
            return true;
        }
        IItemHandler h = handler(i);
        return h != null && ItemHandlerHelper.insertItem(h, box.copy(), false).isEmpty();
    }

    void sync(TileEntity t) { t.markDirty(); net.minecraft.block.state.IBlockState s = world.getBlockState(t.getPos()); world.notifyBlockUpdate(t.getPos(), s, s, 3); }

    /** where an AGV stands to be served at a point: {x, y, z} */
    protected double[] access(int i) {
        BlockPos p = point(i);
        if (p == null) return home(0);
        if (kind(i) == 1) { EnumFacing b = ((TileContainerTerminal) world.getTileEntity(p)).controlFacing().getOpposite(); return new double[]{p.getX() + 0.5 + b.getXOffset() * 2.5, p.getY(), p.getZ() + 0.5 + b.getZOffset() * 2.5}; }
        if (kind(i) == 2) return new double[]{p.getX() + 0.5, p.getY(), p.getZ() + 0.5};
        EnumFacing f = EnumFacing.getFacingFromVector(pos.getX() - p.getX(), 0, pos.getZ() - p.getZ());
        if (f.getAxis() == EnumFacing.Axis.Y) f = EnumFacing.NORTH;
        return new double[]{p.getX() + 0.5 + f.getXOffset() * 1.5, p.getY(), p.getZ() + 0.5 + f.getZOffset() * 1.5};
    }

    /** an AGV's charging spot: in a row behind the desk */
    protected double[] home(int i) {
        EnumFacing b = controlFacing().getOpposite(), r = controlFacing().rotateYCCW();
        double off = (i - (fleetCount() - 1) / 2.0) * 2.5;
        return new double[]{pos.getX() + 0.5 + b.getXOffset() * 3.5 + r.getXOffset() * off, pos.getY(), pos.getZ() + 0.5 + b.getZOffset() * 3.5 + r.getZOffset() * off};
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.length() != 2 || control.charAt(0) != 'p' || !Character.isDigit(control.charAt(1))) return null;
        int i = control.charAt(1) - '1';
        if (i < 0 || i >= PTS) return null;
        if (pick.distanceSq(pos) > (double) Stn7Config.agvReach * Stn7Config.agvReach) return "§cOut of the AGV area (" + Stn7Config.agvReach + " blocks from the desk)";
        long was = pt[i];
        pt[i] = pick.toLong();
        int k = kind(i);
        if (k == 0) { pt[i] = was; return "§cA transfer point is a Container Terminal (its apron), an IR rail (a rail lane) or an inventory (a truck gate)"; }
        event("POINT P" + (i + 1) + " = " + KIND[k] + " at " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who));
        controlsChanged();
        return "§aP" + (i + 1) + " = " + KIND[k] + " at " + pick.getX() + " " + pick.getY() + " " + pick.getZ();
    }

    // ---- the fleet -------------------------------------------------------------------------------------------------
    void fleetSize() {
        while (agvs.size() < fleetCount()) { Agv a = new Agv(); double[] h = home(agvs.size()); a.x = h[0]; a.y = h[1]; a.z = h[2]; a.phase = CHARGING; agvs.add(a); }
        while (agvs.size() > fleetCount()) { Agv a = agvs.remove(agvs.size() - 1); kill(a); }
    }

    void kill(Agv a) { if (a.entity >= 0 && world.getEntityByID(a.entity) instanceof EntityAgv e) e.setDead(); a.entity = -1; }

    void entities() {
        boolean near = false;
        for (EntityPlayer p : world.playerEntities) if (p.getDistanceSq(pos) < 128 * 128) { near = true; break; }
        for (int i = 0; i < agvs.size(); i++) {
            Agv a = agvs.get(i);
            if (!near) { kill(a); continue; }
            if (a.entity >= 0 && world.getEntityByID(a.entity) instanceof EntityAgv e && !e.isDead) continue;
            EntityAgv e = makeEntity(i);
            e.setPosition(a.x, a.y, a.z);
            world.spawnEntity(e);
            a.entity = e.getEntityId();
        }
    }

    /** one tick of movement toward t (guide path: X first, then Z); true = there */
    protected boolean drive(int idx, Agv a, double[] t) {
        double sp = speed() / 20 * (a.box.isEmpty() ? 1 : 0.75);
        double dx = t[0] - a.x, dz = t[2] - a.z;
        if (Math.abs(dx) < 0.05 && Math.abs(dz) < 0.05) { a.x = t[0]; a.z = t[2]; a.y = t[1]; return true; }
        double mx = 0, mz = 0;
        if (Math.abs(dx) >= 0.05) mx = Math.signum(dx) * Math.min(sp, Math.abs(dx)); else mz = Math.signum(dz) * Math.min(sp, Math.abs(dz));
        // laser scanner: anyone (but another AGV) in the path ahead stops it
        if (age % 4 == idx % 4) {
            double hx = a.x + Math.signum(mx) * 1.6, hz = a.z + Math.signum(mz) * 1.6;
            AxisAlignedBB bb = new AxisAlignedBB(hx - 0.9, a.y, hz - 0.9, hx + 0.9, a.y + 2, hz + 0.9);
            boolean was = a.scanStop;
            a.scanStop = !world.getEntitiesWithinAABB(EntityLivingBase.class, bb, e -> e != null && e.isEntityAlive()).isEmpty();
            if (a.scanStop && !was) { scanStops++; PackSounds.play(world, a.x, a.y, a.z, "cab.horn", 0.5f, 1.6f); note("AGV " + (idx + 1) + " SCANNER STOP - someone in the path"); }
        }
        if (a.scanStop) return false;
        // zone control: another AGV ahead within 2.4 blocks (the lower number has right of way in a stand-off)
        a.zoneStop = false;
        for (int j = 0; j < agvs.size(); j++) {
            if (j == idx) continue;
            Agv o = agvs.get(j);
            double ox = o.x - a.x, oz = o.z - a.z;
            if (ox * ox + oz * oz > 2.4 * 2.4 || Math.abs(o.y - a.y) > 2) continue;
            if (ox * mx + oz * mz <= 0) continue;                          // behind us
            if (o.zoneStop && j > idx && a.blockedT > 200) continue;       // stand-off: we have priority after 10 s
            if (o.phase == CHARGING && a.phase == HOME) continue;          // driving into the charger row
            a.zoneStop = true;
        }
        if (a.zoneStop) { a.blockedT++; if (a.blockedT == 600) event("AGV " + (idx + 1) + " TRAFFIC STAND-OFF 30 s at " + Math.round(a.x) + "," + Math.round(a.z)); return false; }
        a.blockedT = 0;
        a.x += mx; a.z += mz;
        a.y += Math.signum(t[1] - a.y) * Math.min(0.08, Math.abs(t[1] - a.y));
        a.yaw = mx > 0 ? 270 : mx < 0 ? 90 : mz > 0 ? 0 : 180;
        double moved = Math.abs(mx) + Math.abs(mz);
        a.odo += moved;
        a.battery = Math.max(0, a.battery - moved * (a.box.isEmpty() ? 0.035 : 0.055));
        return false;
    }

    @Override
    protected void serverTick() {
        boolean on = powered();
        if (age % 20 == 9) {
            fleetSize();
            entities();
            long d = world.getWorldTime() / 24000L;
            if (d != day) { if (day >= 0) event("DAY END: " + movesDay + " moves"); day = d; movesDay = 0; }
            int charging = 0;
            for (Agv a : agvs) if (a.phase == CHARGING && a.battery < 100) charging++;
            double w = live() ? 150 + charging * 3000 : 0;
            double got = mainsTick(w);
            postLoad(w);
            if (live()) for (Agv a : agvs) if (a.phase == CHARGING) a.battery = Math.min(100, a.battery + 0.4 * got);
            if (on && fleetOn() && auto() && age % 40 == 9) autoJobs();
            if (on && fleetOn()) assign();
            display();
        }
        boolean stop = ctl.get("m_estop") == 1 || !on;
        if (stop != wasStop) { wasStop = stop; if (powered()) event(stop ? "E-STOP - all AGVs stopped" : "E-stop reset"); }
        standing("estop", powered() && ctl.get("m_estop") == 1, AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MAJOR, "AGV DISPATCHER " + at() + ": EMERGENCY STOP - fleet halted");
        if (!fleetOn()) return;
        for (int i = 0; i < agvs.size(); i++) step(i, agvs.get(i));
    }

    protected void step(int i, Agv a) {
        switch (a.phase) {
            case TO_PICK -> { if (drive(i, a, access(a.from))) { a.phase = LOADING; a.handle = 0; PackSounds.play(world, a.x, a.y, a.z, "machine.servo", 0.5f, 1f); } }
            case LOADING -> {
                if (++a.handle < HANDLE_TICKS) return;
                ItemStack b = take(a.from);
                if (b.isEmpty()) { note("AGV " + (i + 1) + ": nothing to take at P" + (a.from + 1) + " - job cancelled"); a.phase = HOME; return; }
                a.box = b;
                custody(b, a.from, "AGV " + (i + 1) + " loaded at P" + (a.from + 1) + " " + kindName(kind(a.from)));
                a.phase = TO_DROP;
            }
            case TO_DROP -> { if (drive(i, a, access(a.to))) { a.phase = UNLOADING; a.handle = 0; a.wait = 0; PackSounds.play(world, a.x, a.y, a.z, "machine.servo", 0.5f, 0.9f); } }
            case UNLOADING -> {
                if (++a.handle < HANDLE_TICKS) return;
                if (a.handle % 40 != 0) return;
                if (put(a.to, a.box.copy())) {
                    custody(a.box, a.to, "AGV " + (i + 1) + " set down at P" + (a.to + 1) + " " + kindName(kind(a.to)));
                    event(String.format(Locale.ROOT, "MOVE %s P%d>P%d by AGV %d", boxName(a.box), a.from + 1, a.to + 1, i + 1));
                    a.box = ItemStack.EMPTY; a.moves++; movesDay++;
                    a.phase = a.battery < 20 ? HOME : IDLE;
                } else if (++a.wait == 15) event("AGV " + (i + 1) + ": P" + (a.to + 1) + " FULL / not ready - waiting with " + boxName(a.box));
            }
            case HOME -> { if (drive(i, a, home(i))) a.phase = CHARGING; }
            case CHARGING -> { if (a.battery >= 90 && !jobs.isEmpty()) a.phase = IDLE; }
            default -> { }
        }
        if (a.battery <= 0 && a.phase != CHARGING && a.phase != STRANDED) {
            if (Stn7Config.agvStrand) { a.phase = STRANDED; event("AGV " + (i + 1) + " BATTERY FLAT - stranded at " + Math.round(a.x) + "," + Math.round(a.z) + (a.box.isEmpty() ? "" : " with " + boxName(a.box))); }
            else a.battery = 0.5;
        }
    }

    protected void custody(ItemStack box, int pt, String text) {
        try { com.dogpound.railmap.biz.BizData.get(world).custody.event(world, box, "AGV", point(pt), wiredName(), text); } catch (RuntimeException | LinkageError ignored) { }
    }

    void autoJobs() {
        int f = sFrom(), t = sTo();
        if (f == t || point(f) == null || point(t) == null) return;
        int pending = 0;
        for (int[] j : jobs) if (j[0] == f) pending++;
        for (Agv a : agvs) if (a.from == f && (a.phase == TO_PICK || a.phase == LOADING)) pending++;
        int to = 0;
        for (Agv a : agvs) if (a.to == t && (a.phase == TO_DROP || a.phase == UNLOADING)) to++;
        if (boxesAt(f) > pending && room(t) && to == 0 && jobs.size() < MAX_JOBS) jobs.add(new int[]{f, t});
    }

    void assign() {
        for (Iterator<int[]> it = jobs.iterator(); it.hasNext(); ) {
            int[] j = it.next();
            if (point(j[0]) == null || point(j[1]) == null) { it.remove(); continue; }
            double[] src = access(j[0]);
            Agv best = null;
            double bd = Double.MAX_VALUE;
            for (Agv a : agvs) {
                boolean free = a.phase == IDLE || a.phase == CHARGING && a.battery >= 50;
                if (!free || a.battery < 20 || !a.box.isEmpty()) continue;
                double d = Math.abs(a.x - src[0]) + Math.abs(a.z - src[2]);
                if (d < bd) { bd = d; best = a; }
            }
            if (best == null) return;
            best.from = j[0]; best.to = j[1]; best.phase = TO_PICK;
            note("JOB P" + (j[0] + 1) + ">P" + (j[1] + 1) + " to AGV " + (agvs.indexOf(best) + 1));
            it.remove();
        }
        for (int i = 0; i < agvs.size(); i++) { Agv a = agvs.get(i); if (a.phase == IDLE && (a.battery < 30 || jobs.isEmpty())) a.phase = HOME; }
    }

    void display() {
        boolean on = powered();
        int strand = 0, stand = 0, scan = 0, chg = 0;
        double util = 0;
        for (int i = 0; i < 6; i++) {
            String k = String.valueOf(i + 1);
            Agv a = i < agvs.size() ? agvs.get(i) : null;
            if (a == null) { put("g" + k, false); put("y" + k, false); put("b" + k, false); put("r" + k, false); text("bt" + k, ""); text("tk" + k, ""); continue; }
            int b = a.beacon();
            put("g" + k, on && b == 1); put("y" + k, on && b == 2); put("b" + k, on && b == 3); put("r" + k, on && b == 4);
            text("bt" + k, on ? Math.round(a.battery) + "%" : "");
            text("tk" + k, on ? (a.phase == TO_PICK || a.phase == LOADING || a.phase == TO_DROP || a.phase == UNLOADING ? "P" + (a.from + 1) + ">P" + (a.to + 1) + " " : "") + PHASE[a.phase] : "");
            if (a.phase == STRANDED) strand++;
            if (a.blockedT > 600) stand++;
            if (a.scanStop) scan++;
            if (a.phase == CHARGING) chg++;
            if (a.phase != IDLE && a.phase != CHARGING && a.phase != STRANDED) util++;
        }
        for (int i = 0; i < PTS; i++) {
            String k = String.valueOf(i + 1);
            int kd = kind(i);
            put("pt" + k, on && kd > 0);
            put("pl" + k, on && kd > 0 && boxesAt(i) > 0);
            text("pn" + k, on ? kindName(kd) + (kd > 0 ? " " + boxesAt(i) : "") : "");
        }
        boolean full = false;
        for (Agv a : agvs) full |= a.phase == UNLOADING && a.wait >= 15;
        standing("strand", on && strand > 0, AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MAJOR, "AGV DISPATCHER " + at() + ": " + strand + " AGV(s) stranded - flat battery");
        standing("traffic", on && stand > 0, AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MINOR, "AGV DISPATCHER " + at() + ": AGV traffic stand-off over 30 s");
        standing("full", on && full, AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MINOR, "AGV DISPATCHER " + at() + ": an AGV cannot set its box down (destination full / no car)");
        put("pwr", on); put("sup", live()); put("on", on && ctl.get("k_on") == 1); put("auto", on && auto()); put("holdl", on && ctl.get("hold") == 1); put("estop", ctl.get("m_estop") == 1);
        put("scan", on && scan > 0); put("block", on && stand > 0); put("chg", on && chg > 0); put("full", on && full); put("fault", on && strand > 0);
        put("g_util", on && !agvs.isEmpty() ? (int) Math.round(util * 100 / agvs.size()) : 0);
        put("g_kw", on ? (int) Math.round(chg * 3 + 0.15) : 0);
        put("g_q", on ? jobs.size() : 0);
        text("jobs", on ? String.valueOf(jobs.size()) : "");
        text("moves", on ? String.valueOf(movesDay) : "");
        text("route", on ? "P" + (sFrom() + 1) + " > P" + (sTo() + 1) : "");
        text("line", on ? ctl.get("m_estop") == 1 ? "E-STOP" : ctl.get("k_on") != 1 ? "FLEET OFF" : ctl.get("hold") == 1 ? "HOLD" : (auto() ? "AUTO " : "MANUAL ") + busy() + "/" + agvs.size() + " BUSY" : "");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        if (id.length() == 2 && id.charAt(0) == 'p' && Character.isDigit(id.charAt(1))) {
            int i = id.charAt(1) - '1';
            if (i < 0 || i >= PTS) return null;
            BlockPos b = point(i);
            return b == null ? "§7P" + (i + 1) + " is not linked - pick a Container Terminal, rail or chest with the Signal Wrench and click here"
                    : "§bP" + (i + 1) + ": " + kindName(kind(i)) + " at " + b.getX() + " " + b.getY() + " " + b.getZ() + " · " + boxesAt(i) + " box(es) · " + (room(i) ? "room" : "full");
        }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "dispatch": {
                if (!powered()) return "§cNo 12 V";
                int f = sFrom(), t = sTo();
                if (f == t) return "§eFROM and TO are the same point";
                if (point(f) == null || point(t) == null) return "§eLink P" + (f + 1) + " and P" + (t + 1) + " first";
                if (boxesAt(f) == 0) return "§eNo box waiting at P" + (f + 1);
                if (jobs.size() >= MAX_JOBS) return "§eThe job queue is full";
                jobs.add(new int[]{f, t});
                event("DISPATCH P" + (f + 1) + ">P" + (t + 1) + " by " + who(p));
                return "§aJob queued: P" + (f + 1) + " > P" + (t + 1) + (ctl.get("k_on") != 1 ? " §e(fleet key is OFF)" : "");
            }
            case "cancel": { int n = jobs.size(); jobs.clear(); event("QUEUE CLEARED (" + n + " jobs) by " + who(p)); return "§7" + n + " queued jobs cancelled"; }
            case "recall": {
                int n = 0;
                for (Agv a : agvs) if (a.box.isEmpty() && a.phase != STRANDED && a.phase != CHARGING) { a.phase = HOME; n++; }
                event("RECALL by " + who(p) + ": " + n + " AGVs to the chargers");
                return "§a" + n + " empty AGVs recalled (loaded ones finish their move)";
            }
            case "hold": ctl.set("hold", ctl.get("hold") == 1 ? 0 : 1); event((ctl.get("hold") == 1 ? "HOLD" : "RESUME") + " by " + who(p)); return ctl.get("hold") == 1 ? "§eFleet HOLD - every AGV pauses" : "§aFleet resumed";
            case "reset": {
                int n = 0;
                for (int i = 0; i < agvs.size(); i++) { Agv a = agvs.get(i); a.blockedT = 0; a.scanStop = false; if (a.phase == STRANDED) { a.phase = HOME; a.battery = 4; n++; event("AGV " + (i + 1) + " towed / jump-started home"); } }
                return "§aFaults reset" + (n > 0 ? ", " + n + " stranded AGV(s) sent home" : "");
            }
            case "ack": return "§7" + gearState();
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("AGV Dispatcher " + at(), !powered() ? "§cNO 12 V" : ctl.get("m_estop") == 1 ? "§cE-STOP" : "§a" + busy() + "/" + agvs.size() + " busy", page, "FLEET", "POINTS", "JOBS", "LOG");
        switch (page) {
            case 1 -> {
                for (int i = 0; i < PTS; i++) {
                    BlockPos b = point(i);
                    s.line(b == null ? "§8P" + (i + 1) + "  not linked" : String.format(Locale.ROOT, "§fP%d  %-5s @%d %d %d  §e%d box(es)§f  %s", i + 1, kindName(kind(i)), b.getX(), b.getY(), b.getZ(), boxesAt(i), room(i) ? "§aroom" : "§cfull"));
                }
                s.line("§7Link: pick a Container Terminal (crane apron), an IR rail (rail lane) or a chest / dock (truck gate) with the Signal Wrench, click P1-P6.");
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§fMode %s · route P%d > P%d · %d jobs queued · %d moves today", auto() ? "AUTO" : "MANUAL", sFrom() + 1, sTo() + 1, jobs.size(), movesDay));
                for (int[] j : jobs) s.line("§7  P" + (j[0] + 1) + " > P" + (j[1] + 1));
                s.button("dispatch", "DISPATCH", Scr.GREEN).button("cancel", "CLEAR QUEUE", Scr.GREY).button("recall", "RECALL", Scr.AMBER);
            }
            case 3 -> logPage(s);
            default -> {
                for (int i = 0; i < agvs.size(); i++) {
                    Agv a = agvs.get(i);
                    s.line(String.format(Locale.ROOT, "§fAGV %d  %s%-10s§f @%.0f %.0f  %s %s%s · %d moves · %.0f blk", i + 1, a.phase == STRANDED ? "§c" : "§a", PHASE[a.phase], a.x, a.z,
                            a.box.isEmpty() ? "§7empty" : "§e" + boxName(a.box), a.scanStop ? " §cSCANNER" : "", a.zoneStop ? " §6ZONE WAIT" : "", a.moves, a.odo));
                    s.bar("BATT " + (i + 1), a.battery, 100, a.battery < 20 ? 0xC02020 : a.battery < 50 ? 0xC08010 : 0x30C060, Math.round(a.battery) + " %");
                }
                s.button("hold", ctl.get("hold") == 1 ? "RESUME" : "HOLD", Scr.AMBER).button("reset", "RESET FAULTS", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public void invalidate() { super.invalidate(); if (world != null && !world.isRemote) for (Agv a : agvs) kill(a); }

    @Override
    protected void store(NBTTagCompound t) { drawers.write(t);
        for (int i = 0; i < PTS; i++) t.setLong("pt" + i, pt[i]);
        NBTTagList l = new NBTTagList();
        for (Agv a : agvs) {
            NBTTagCompound c = new NBTTagCompound();
            c.setDouble("x", a.x); c.setDouble("y", a.y); c.setDouble("z", a.z); c.setFloat("yaw", a.yaw); c.setInteger("ph", a.phase); c.setInteger("f", a.from); c.setInteger("t", a.to);
            c.setDouble("bat", a.battery); c.setDouble("odo", a.odo); c.setInteger("mv", a.moves); c.setInteger("h", a.handle);
            if (!a.box.isEmpty()) c.setTag("box", a.box.writeToNBT(new NBTTagCompound()));
            l.appendTag(c);
        }
        t.setTag("agvs", l);
        NBTTagList j = new NBTTagList();
        for (int[] x : jobs) { NBTTagCompound c = new NBTTagCompound(); c.setInteger("f", x[0]); c.setInteger("t", x[1]); j.appendTag(c); }
        t.setTag("jobs", j);
        t.setInteger("movesD", movesDay); t.setLong("day", day);
    }

    @Override
    protected void restore(NBTTagCompound t) { drawers.read(t);
        for (int i = 0; i < PTS; i++) pt[i] = t.hasKey("pt" + i) ? t.getLong("pt" + i) : Long.MIN_VALUE;
        NBTTagList l = t.getTagList("agvs", 10);
        List<Agv> was = new ArrayList<>(agvs);
        agvs.clear();
        for (int i = 0; i < l.tagCount(); i++) {
            NBTTagCompound c = l.getCompoundTagAt(i);
            Agv a = i < was.size() ? was.get(i) : new Agv();
            a.x = c.getDouble("x"); a.y = c.getDouble("y"); a.z = c.getDouble("z"); a.yaw = c.getFloat("yaw"); a.phase = c.getInteger("ph"); a.from = c.getInteger("f"); a.to = c.getInteger("t");
            a.battery = c.getDouble("bat"); a.odo = c.getDouble("odo"); a.moves = c.getInteger("mv"); a.handle = c.getInteger("h");
            a.box = c.hasKey("box") ? new ItemStack(c.getCompoundTag("box")) : ItemStack.EMPTY;
            agvs.add(a);
        }
        jobs.clear();
        NBTTagList j = t.getTagList("jobs", 10);
        for (int i = 0; i < j.tagCount(); i++) jobs.add(new int[]{j.getCompoundTagAt(i).getInteger("f"), j.getCompoundTagAt(i).getInteger("t")});
        movesDay = t.getInteger("movesD"); day = t.hasKey("day") ? t.getLong("day") : -1;
    }

    /** a dispatcher broken with boxes on AGVs: the boxes drop (IFurniture-like) */
    public void dropBoxes() {
        for (Agv a : agvs) if (!a.box.isEmpty()) { net.minecraft.inventory.InventoryHelper.spawnItemStack(world, a.x, a.y + 1, a.z, a.box); a.box = ItemStack.EMPTY; }
    }
}
