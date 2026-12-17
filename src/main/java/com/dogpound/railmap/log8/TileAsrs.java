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
 * AS/RS Controller (batch 8 #18): the warehouse control system desk of an automated high-bay warehouse.
 * <ul>
 *   <li>The aisle: Signal-Wrench the P&amp;D conveyor station at the aisle head onto IO and the far end of the aisle onto
 *       END (straight, along X or Z). Rack modules stacked on both sides of the aisle, facing it, are the rack - the
 *       controller counts every bay it finds (RACK FORMED) and labels them (aisle position - side - level).</li>
 *   <li>The stacker crane runs the aisle on its floor rail and top guide: travel and hoist at once on real ramps, the
 *       telescopic forks reach into either side or back into the P&amp;D station. STORE takes what is on the inbound lane
 *       into a location (slotting: NEAREST, ABC - fast movers low and near the front, or SPREAD); RETRIEVE (screen, STOCK
 *       page) brings a stack out to the outbound lane. AUTO stores everything that arrives.</li>
 *   <li>Safety: aisle light curtain / door interlock (a player in the aisle holds the crane - MAINT key for work in the
 *       aisle), E-stop, end-of-aisle limits; a full rack or an incomplete one alarms. No 12 V or no 480 V: the crane
 *       stands. Every store and retrieve is a recorder event.</li>
 * </ul>
 */
public class TileAsrs extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final Drawers drawers = new Drawers(this, new String[]{"dr1", "dr2"}, new String[]{"Barcode labels + manuals", "Spare totes and parts"}, new int[]{9, 18});
    @Override public IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); if (!carry.isEmpty()) { net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, carry); carry = ItemStack.EMPTY; } }

    public static final String[] SLOTTING = {"NEAREST", "ABC", "SPREAD"};
    static final int FORK_TICKS = 24, XFER_TICKS = 10;

    /** a location: the bay module, its tote (0 lower, 1 upper), its aisle position (1..len), side (-1 left, 1 right), height */
    public static final class Loc {
        public final BlockPos bay; public final int tote, k, side; public final double z;
        Loc(BlockPos bay, int tote, int k, int side, double z) { this.bay = bay; this.tote = tote; this.k = k; this.side = side; this.z = z; }
        public String name() { return String.format(Locale.ROOT, "%02d-%s-%02d%s", k, side < 0 ? "L" : "R", (int) Math.floor(z) + 1, tote == 0 ? "A" : "B"); }
    }

    /** one step of the crane's sequence */
    static final class Step {
        final char op;          // G goto, O forks out, I forks in, P pick, D drop
        final double s, z; final int side; final Loc loc;
        Step(char op, double s, double z, int side, Loc loc) { this.op = op; this.s = s; this.z = z; this.side = side; this.loc = loc; }
    }

    public long io = Long.MIN_VALUE, end = Long.MIN_VALUE;
    // the crane (synced)
    public double cs, cz, fork, vs, vz;
    public int forkSide;            // -1 left, 1 right, 0 back into the P&D station
    public ItemStack carry = ItemStack.EMPTY;
    // sequencing
    final ArrayDeque<Step> steps = new ArrayDeque<>();
    final ArrayDeque<String[]> jobs = new ArrayDeque<>();   // {"S"} store one inbound stack / {"R", key, count}
    String task = "";
    int stepT;
    // the rack (rescanned every 5 s; not saved)
    final List<Loc> locs = new ArrayList<>();
    int bays;
    // stats
    int stores, retrieves, cyclesHour, stockPage;
    final ArrayDeque<Long> cycleTimes = new ArrayDeque<>();
    final Map<String, Integer> hits = new HashMap<>();       // item key -> retrievals (ABC class)
    double wattSum; int wattN;
    boolean intrusion, wasMoving;
    public double drawS = Double.NaN, drawZ, drawF;
    /** the rack height, synced for the renderer */
    public int rhSync = 2;

    public TileAsrs() { super(new Supply(Elec.Level.AC480, Elec.Level.AC208)); }

    @Override public String wiredName() { return "AS/RS controller " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V" : String.format(Locale.ROOT, "%d bays · %d / %d locations used · %s · %d stored, %d retrieved", bays, usedLocs(), locs.size(), task.isEmpty() ? "idle" : task, stores, retrieves); }
    @Override public int wiredLamp() { return !powered() ? 3 : intrusion || ctl.get("m_estop") == 1 ? 2 : 1; }
    @Override public AxisAlignedBB getRenderBoundingBox() { return INFINITE_EXTENT_AABB; }

    // ---- geometry ----------------------------------------------------------------------------------------------------
    public BlockPos ioPos() { return io == Long.MIN_VALUE ? null : BlockPos.fromLong(io); }
    public BlockPos endPos() { return end == Long.MIN_VALUE ? null : BlockPos.fromLong(end); }
    /** the aisle direction (io -> end), or null if it is not a straight X / Z line */
    public EnumFacing dir() {
        BlockPos a = ioPos(), b = endPos();
        if (a == null || b == null) return null;
        int dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
        if (dx != 0 && dz != 0 || dx == 0 && dz == 0) return null;
        return EnumFacing.getFacingFromVector(dx, 0, dz);
    }
    public int len() { BlockPos a = ioPos(), b = endPos(); return a == null || b == null ? 0 : Math.abs(b.getX() - a.getX()) + Math.abs(b.getZ() - a.getZ()); }
    /** left of the aisle (looking from io to end) */
    static EnumFacing left(EnumFacing d) { return d.rotateYCCW(); }
    /** the world centre of aisle position s (0 = beside the P&D station) */
    public double[] at(double s) {
        BlockPos a = ioPos(); EnumFacing d = dir();
        if (a == null || d == null) return new double[]{pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5};
        return new double[]{a.getX() + 0.5 + d.getXOffset() * (1 + s), a.getY(), a.getZ() + 0.5 + d.getZOffset() * (1 + s)};
    }
    public int rackHeight() { int h = 0; for (Loc l : locs) h = Math.max(h, (int) Math.floor(l.z) + 1); return Math.max(h, 2); }

    void scan() {
        locs.clear(); bays = 0;
        EnumFacing d = dir();
        BlockPos a = ioPos();
        if (d == null || a == null || len() > Log8Config.aisleMax) return;
        int n = len();
        for (int k = 1; k <= n; k++)
            for (int side : new int[]{-1, 1}) {
                EnumFacing sf = side < 0 ? left(d) : left(d).getOpposite();
                for (int y = 0; y < Log8Config.rackMax; y++) {
                    BlockPos p = a.offset(d, k).offset(sf).up(y);
                    if (!world.isBlockLoaded(p)) continue;
                    if (!(world.getTileEntity(p) instanceof TileAsrsBay bay)) continue;
                    bays++;
                    for (int tote = 0; tote < 2; tote++) {
                        Loc l = new Loc(p, tote, k, side, y + tote * 0.5);
                        locs.add(l);
                    }
                    String name = String.format(Locale.ROOT, "%02d-%s-%02d", k, side < 0 ? "L" : "R", y + 1);
                    if (!name.equals(bay.loc)) { bay.loc = name; bay.markDirty(); }
                }
            }
    }

    TileAsrsBay bay(Loc l) { return world.isBlockLoaded(l.bay) && world.getTileEntity(l.bay) instanceof TileAsrsBay b ? b : null; }
    TileAsrsIo ioStation() { BlockPos p = ioPos(); return p != null && world.isBlockLoaded(p) && world.getTileEntity(p) instanceof TileAsrsIo s ? s : null; }
    int usedLocs() { int n = 0; for (Loc l : locs) { TileAsrsBay b = bay(l); if (b != null && b.used(l.tote) > 0) n++; } return n; }

    /** any inventory a block offers (capability or plain IInventory) */
    public static IItemHandler handler(TileEntity t) {
        if (t == null) return null;
        if (t.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null)) return t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        return t instanceof IInventory i && i.getSizeInventory() > 0 ? new InvWrapper(i) : null;
    }

    static String key(ItemStack s) { return s.getItem().getRegistryName() + "@" + s.getMetadata() + (s.hasTagCompound() ? "#" + s.getTagCompound().hashCode() : ""); }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("io") && !control.equals("end")) return null;
        if (pick.distanceSq(pos) > 64 * 64) return "§cToo far from the controller (64 blocks)";
        if (control.equals("io") && !(world.getTileEntity(pick) instanceof TileAsrsIo)) return "§cIO is the AS/RS P&D Conveyor Station at the aisle head";
        if (!carry.isEmpty() || !steps.isEmpty()) return "§cThe crane is busy - HOLD and let it finish first";
        if (control.equals("io")) io = pick.toLong(); else end = pick.toLong();
        cs = 0; cz = 0.5; fork = 0;
        scan();
        String r = dir() == null ? "§e" + control.toUpperCase(Locale.ROOT) + " set - the aisle must run straight along X or Z from IO to END"
                : len() > Log8Config.aisleMax ? "§cThe aisle is " + len() + " long - at most " + Log8Config.aisleMax : "§aAisle " + len() + " long, " + bays + " rack modules, " + locs.size() + " locations";
        event(control.toUpperCase(Locale.ROOT) + " set at " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who) + " - " + bays + " bays");
        controlsChanged();
        return r;
    }

    // ---- job planning ------------------------------------------------------------------------------------------------
    boolean running() { return live() && ctl.get("k_on") == 1 && ctl.get("m_estop") == 0 && ctl.get("hold") == 0 && !intrusion && ctl.get("k_maint") == 0; }
    boolean auto() { return ctl.get("s_mode") == 1; }

    /** the best location for a stack: one already holding it with room first, then an empty one by the slotting rule */
    Loc slotFor(ItemStack s) {
        Loc best = null; double bestScore = Double.MAX_VALUE;
        int rule = Math.floorMod(ctl.get("s_slot"), 3);
        boolean fast = hits.getOrDefault(key(s), 0) >= 3;
        int h = rackHeight();
        for (Loc l : locs) {
            TileAsrsBay b = bay(l);
            if (b == null) continue;
            InvWrapper w = b.handler(l.tote);
            if (!ItemHandlerHelper.insertItemStacked(w, s.copy(), true).isEmpty() && ItemHandlerHelper.insertItemStacked(w, s.copy(), true).getCount() == s.getCount()) continue;
            boolean same = false, empty = true;
            for (int i = 0; i < 9; i++) { ItemStack x = w.getStackInSlot(i); if (!x.isEmpty()) { empty = false; if (ItemHandlerHelper.canItemStacksStack(x, s)) same = true; } }
            double travel = Math.max(l.k / Log8Config.stackerTravel, l.z / Log8Config.stackerHoist);   // the crane moves both at once
            double score = switch (rule) {
                case 1 -> (fast ? travel : (len() - l.k) + (h - l.z)) ;                                 // ABC: fast movers near + low, slow ones far + high
                case 2 -> -Math.abs(l.k - len() / 2.0) * 0.1 + b.used() * 2;                         // spread the load over the rack
                default -> travel;
            };
            if (same) score -= 1000;                                                                 // consolidate
            else if (!empty) score += 100;                                                           // mixed totes last
            if (score < bestScore) { bestScore = score; best = l; }
        }
        return best;
    }

    /** the location holding the most of an item key */
    Loc slotHolding(String key) {
        Loc best = null; int most = 0;
        for (Loc l : locs) {
            TileAsrsBay b = bay(l);
            if (b == null) continue;
            int n = 0;
            for (int i = 0; i < 9; i++) { ItemStack x = b.tote(l.tote).getStackInSlot(i); if (!x.isEmpty() && key(x).equals(key)) n += x.getCount(); }
            if (n > most || n == most && n > 0 && best != null && l.k < best.k) { most = n; best = l; }
        }
        return best;
    }

    void plan() {
        if (!steps.isEmpty() || !running() || dir() == null) return;
        if (!carry.isEmpty()) { task = "PUT BACK"; putBack(); return; }
        TileAsrsIo st = ioStation();
        if (st == null) return;
        if (jobs.isEmpty() && auto() && st.used(0) > 0) jobs.add(new String[]{"S"});
        String[] j = jobs.poll();
        if (j == null) { if (cs > 0.05 && ctl.get("k_park") == 1) { steps.add(new Step('G', 0, 0.5, 0, null)); task = "PARK"; } else task = ""; return; }
        if (j[0].equals("S")) {
            ItemStack s = st.first(0);
            if (s.isEmpty()) { task = ""; return; }
            Loc l = slotFor(s);
            if (l == null) { note("RACK FULL - can't store " + s.getDisplayName()); task = "RACK FULL"; return; }
            task = "STORE " + l.name();
            steps.add(new Step('G', 0, 0.5, 0, null)); steps.add(new Step('O', 0, 0.5, 0, null)); steps.add(new Step('P', 0, 0.5, 0, null)); steps.add(new Step('I', 0, 0.5, 0, null));
            steps.add(new Step('G', l.k - 1, l.z, l.side, l)); steps.add(new Step('O', l.k - 1, l.z, l.side, l)); steps.add(new Step('D', l.k - 1, l.z, l.side, l)); steps.add(new Step('I', l.k - 1, l.z, l.side, l));
        } else {
            Loc l = slotHolding(j[1]);
            if (l == null) { note("RETRIEVE: none left of " + j[1]); task = ""; return; }
            if (st.used(1) >= 9) { jobs.addFirst(j); task = "OUTBOUND FULL"; return; }
            task = "RETRIEVE " + l.name();
            pendingKey = j[1]; pendingCount = Integer.parseInt(j[2]);
            steps.add(new Step('G', l.k - 1, l.z, l.side, l)); steps.add(new Step('O', l.k - 1, l.z, l.side, l)); steps.add(new Step('P', l.k - 1, l.z, l.side, l)); steps.add(new Step('I', l.k - 1, l.z, l.side, l));
            steps.add(new Step('G', 0, 0.5, 0, null)); steps.add(new Step('O', 0, 0.5, 0, null)); steps.add(new Step('D', 0, 0.5, 0, null)); steps.add(new Step('I', 0, 0.5, 0, null));
        }
        cycleStart = world.getTotalWorldTime();
    }

    String pendingKey = ""; int pendingCount; long cycleStart;

    // ---- the crane ---------------------------------------------------------------------------------------------------
    static double ramp(double v, double cmd, double accel) { double a = accel / 400.0; return v + Math.max(-a, Math.min(a, cmd - v)); }

    /** one tick toward (s, z): both axes on ramps, slowing for the stop. true = there */
    boolean move(double s, double z) {
        double ds = s - cs, dz = z - cz;
        double vmaxS = Log8Config.stackerTravel / 20, vmaxZ = Log8Config.stackerHoist / 20;
        double cmdS = Math.signum(ds) * Math.min(vmaxS, Math.sqrt(2 * 1.0 / 400 * Math.abs(ds)));        // brake curve at 1 m/s2
        double cmdZ = Math.signum(dz) * Math.min(vmaxZ, Math.sqrt(2 * 0.8 / 400 * Math.abs(dz)));
        vs = ramp(vs, cmdS, 1.0); vz = ramp(vz, cmdZ, 0.8);
        if (Math.abs(ds) < 0.01 && Math.abs(vs) < 0.01) { cs = s; vs = 0; } else cs += Math.abs(vs) > Math.abs(ds) ? ds : vs;
        if (Math.abs(dz) < 0.01 && Math.abs(vz) < 0.01) { cz = z; vz = 0; } else cz += Math.abs(vz) > Math.abs(dz) ? dz : vz;
        cs = Math.max(0, Math.min(Math.max(0, len() - 1), cs));
        return cs == s && cz == z;
    }

    void stepCrane() {
        Step st = steps.peek();
        if (st == null) return;
        if (!running()) { vs = 0; vz = 0; return; }
        double kw = 0;
        switch (st.op) {
            case 'G' -> {
                if (fork > 0.01) { fork = Math.max(0, fork - 1.0 / FORK_TICKS); break; }
                if (move(st.s, st.z)) { steps.poll(); stepT = 0; }
                kw = Math.abs(vs) * 20 / Log8Config.stackerTravel * 7.5 + (vz > 0 ? Math.abs(vz) * 20 / Log8Config.stackerHoist * 11 : -Math.abs(vz) * 3);
            }
            case 'O' -> { forkSide = st.side; fork = Math.min(1, fork + 1.0 / FORK_TICKS); kw = 0.75; if (fork >= 1) { steps.poll(); stepT = 0; } }
            case 'I' -> { fork = Math.max(0, fork - 1.0 / FORK_TICKS); kw = 0.75; if (fork <= 0) { steps.poll(); stepT = 0; } }
            case 'P', 'D' -> { if (++stepT >= XFER_TICKS) { transfer(st); steps.poll(); stepT = 0; } kw = 1.1; }
            default -> steps.poll();
        }
        wattSum += (kw + 0.5) * 1000; wattN++;
    }

    void transfer(Step st) {
        TileAsrsIo io = ioStation();
        if (st.op == 'P') {
            if (st.loc == null) {                                                    // from the inbound lane
                if (io == null) { abort("P&D station gone"); return; }
                for (int i = 0; i < 9; i++) if (!io.lane(0).getStackInSlot(i).isEmpty()) { carry = io.lane(0).removeStackFromSlot(i); io.markDirty(); break; }
                if (carry.isEmpty()) { abort("nothing on the inbound lane"); return; }
                io.scanned();
                PackSounds.play(world, io.getPos(), "ui.beep_ok", 0.5f, 1.4f);
            } else {
                TileAsrsBay b = bay(st.loc);
                if (b == null) { abort("rack module " + st.loc.name() + " gone"); return; }
                InvWrapper w = b.handler(st.loc.tote);
                for (int i = 0; i < 9 && carry.isEmpty(); i++) { ItemStack x = w.getStackInSlot(i); if (!x.isEmpty() && key(x).equals(pendingKey)) carry = w.extractItem(i, Math.min(pendingCount, x.getCount()), false); }
                b.busy();
                if (carry.isEmpty()) { abort("location " + st.loc.name() + " was empty (cycle count error)"); return; }
            }
            PackSounds.play(world, pos, "machine.servo", 0.4f, 1.2f);
        } else {
            if (carry.isEmpty()) return;
            if (st.loc == null) {
                if (io == null) { abort("P&D station gone"); return; }
                ItemStack rest = ItemHandlerHelper.insertItemStacked(new InvWrapper(io.lane(1)), carry.copy(), false);
                io.markDirty(); io.scanned();
                event(String.format(Locale.ROOT, "RETRIEVED %dx %s to the outbound lane", carry.getCount() - rest.getCount(), carry.getDisplayName()));
                retrieves++; hits.merge(key(carry), 1, Integer::sum);
                carry = rest;
                if (!carry.isEmpty()) { note("Outbound full - " + carry.getCount() + " go back to the rack"); putBack(); }
            } else {
                TileAsrsBay b = bay(st.loc);
                if (b == null) { abort("rack module " + st.loc.name() + " gone"); return; }
                ItemStack rest = ItemHandlerHelper.insertItemStacked(b.handler(st.loc.tote), carry.copy(), false);
                b.busy();
                event(String.format(Locale.ROOT, "STORED %dx %s at %s", carry.getCount() - rest.getCount(), carry.getDisplayName(), st.loc.name()));
                stores++;
                carry = rest;
                if (!carry.isEmpty()) putBack();
            }
            cycleTimes.addLast(world.getTotalWorldTime());
            PackSounds.play(world, pos, "machine.servo", 0.4f, 0.9f);
        }
        sync();
    }

    /** what is left on the forks goes to another location */
    void putBack() {
        Loc l = slotFor(carry);
        if (l == null) { abort("no room for " + carry.getCount() + "x " + carry.getDisplayName()); return; }
        steps.clear();
        steps.add(new Step('I', cs, cz, forkSide, null));
        steps.add(new Step('G', l.k - 1, l.z, l.side, l)); steps.add(new Step('O', l.k - 1, l.z, l.side, l)); steps.add(new Step('D', l.k - 1, l.z, l.side, l)); steps.add(new Step('I', l.k - 1, l.z, l.side, l));
    }

    void abort(String why) {
        steps.clear();
        steps.add(new Step('I', cs, cz, forkSide, null));
        event("CYCLE ABORTED: " + why);
        trip("abort", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "AS/RS " + at() + ": cycle aborted - " + why);
        if (!carry.isEmpty()) putBack();
    }

    void sync() { net.minecraft.block.state.IBlockState s = world.getBlockState(pos); world.notifyBlockUpdate(pos, s, s, 3); }

    boolean aisleOccupied() {
        EnumFacing d = dir();
        BlockPos a = ioPos();
        if (d == null || a == null || !Log8Config.aisleInterlock) return false;
        BlockPos b0 = a.offset(d), b1 = a.offset(d, Math.max(1, len()));
        AxisAlignedBB bb = new AxisAlignedBB(Math.min(b0.getX(), b1.getX()), a.getY(), Math.min(b0.getZ(), b1.getZ()), Math.max(b0.getX(), b1.getX()) + 1, a.getY() + rackHeight() + 1, Math.max(b0.getZ(), b1.getZ()) + 1);
        return !world.getEntitiesWithinAABB(EntityPlayer.class, bb, p -> p != null && !p.isSpectator()).isEmpty();
    }

    @Override
    protected void serverTick() {
        boolean was = intrusion;
        if (age % 5 == 0) intrusion = ctl.get("k_maint") == 0 && aisleOccupied();
        if (intrusion && !was) { event("AISLE INTRUSION - light curtain broken, crane held"); PackSounds.play(world, pos, "alarm.klaxon", 0.6f, 1.2f); }
        stepCrane();
        boolean moving = vs != 0 || vz != 0 || (fork > 0 && fork < 1);
        if (moving && age % 5 == 0 || moving != wasMoving) sync();
        wasMoving = moving;
        if (age % 100 == 3) scan();
        if (age % 20 != 11) return;
        double w = wattN == 0 ? 0 : wattSum / wattN; wattSum = 0; wattN = 0;
        mainsTick(live() ? w : 300);
        postLoad(w);
        plan();
        long now = world.getTotalWorldTime();
        while (!cycleTimes.isEmpty() && now - cycleTimes.peekFirst() > 72000) cycleTimes.pollFirst();
        cyclesHour = cycleTimes.size();
        boolean on = powered();
        standing("intr", on && intrusion, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "AS/RS " + at() + ": AISLE INTRUSION - person in the aisle, stacker crane held");
        standing("estop", on && ctl.get("m_estop") == 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "AS/RS " + at() + ": EMERGENCY STOP");
        standing("full", on && dir() != null && !locs.isEmpty() && "RACK FULL".equals(task), AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MINOR, "AS/RS " + at() + ": RACK FULL - inbound goods can't be stored");
        standing("inc", on && dir() != null && bays < 2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "AS/RS " + at() + ": RACK NOT FORMED - put rack modules along the aisle, facing it");
        standing("geo", on && ioPos() != null && endPos() != null && (dir() == null || len() > Log8Config.aisleMax), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "AS/RS " + at() + ": AISLE NOT STRAIGHT / TOO LONG");
        display();
    }

    int stockTotal() { int n = 0; for (Loc l : locs) { TileAsrsBay b = bay(l); if (b != null) for (int i = 0; i < 9; i++) n += b.tote(l.tote).getStackInSlot(i).getCount(); } return n; }

    /** the stock, by item: prototype + total */
    List<Object[]> stock() {
        Map<String, Object[]> m = new LinkedHashMap<>();
        for (Loc l : locs) {
            TileAsrsBay b = bay(l);
            if (b == null) continue;
            for (int i = 0; i < 9; i++) {
                ItemStack x = b.tote(l.tote).getStackInSlot(i);
                if (x.isEmpty()) continue;
                Object[] e = m.computeIfAbsent(key(x), k -> new Object[]{x.copy(), 0, 0});
                e[1] = (int) e[1] + x.getCount(); e[2] = (int) e[2] + 1;
            }
        }
        List<Object[]> l = new ArrayList<>(m.values());
        l.sort((a, b) -> Integer.compare((int) b[1], (int) a[1]));
        return l;
    }

    void display() {
        boolean on = powered();
        TileAsrsIo st = ioStation();
        put("pwr", on); put("sup", live()); put("run", on && running()); put("auto", on && auto()); put("holdl", on && ctl.get("hold") == 1);
        put("estop", ctl.get("m_estop") == 1); put("intr", on && intrusion); put("maint", on && ctl.get("k_maint") == 1);
        put("full", on && "RACK FULL".equals(task)); put("inc", on && bays < 2); put("busy", on && !steps.isEmpty()); put("carry", on && !carry.isEmpty());
        put("inl", on && st != null && st.used(0) > 0); put("outl", on && st != null && st.used(1) > 0); put("geo", on && dir() != null);
        int used = usedLocs();
        put("g_fill", on && !locs.isEmpty() ? used * 100 / locs.size() : 0);
        put("g_kw", on && mains.ok ? (int) Math.round(mains.kw) : 0);
        put("g_cyc", on ? cyclesHour : 0);
        text("posc", on ? String.format(Locale.ROOT, "X%4.1f Y%4.1f", cs, cz) : "");
        text("task", on ? DepotLike.cut(task.isEmpty() ? "IDLE" : task, 16) : "");
        text("stock", on ? stockTotal() + " PCS" : "");
        text("locs", on ? used + "/" + locs.size() : "");
        text("bays", on ? String.valueOf(bays) : "");
        text("jobs", on ? String.valueOf(jobs.size()) : "");
        text("line", on ? ctl.get("m_estop") == 1 ? "E-STOP" : intrusion ? "AISLE INTRUSION" : ctl.get("k_maint") == 1 ? "MAINTENANCE" : ctl.get("k_on") != 1 ? "SYSTEM OFF" : dir() == null ? "LINK IO + END" : (auto() ? "AUTO " : "MAN ") + stores + "S " + retrieves + "R" : "");
        for (int i = 0; i < 12; i++) {                                                              // the aisle mimic: 12 columns of fill
            int k = i + 1;
            int tot = 0, full = 0;
            for (Loc l : locs) if ((l.k - 1) * 12 / Math.max(1, len()) == i) { tot++; TileAsrsBay b = bay(l); if (b != null && b.used(l.tote) > 0) full++; }
            put("m" + k, !on || tot == 0 || full == 0 ? 0 : full < tot ? 2 : 3);            // tile: dark empty, steady = stock, slow flash = full
            put("cr" + k, on && dir() != null && (int) (cs * 12 / Math.max(1, len())) == i);
        }
    }

    /** small shared helper */
    static final class DepotLike { static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n); } }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "io": case "end": { BlockPos b = id.equals("io") ? ioPos() : endPos(); return b == null ? "§7Not linked - pick it with the Signal Wrench, then click here" : "§b" + id.toUpperCase(Locale.ROOT) + " at " + b.getX() + " " + b.getY() + " " + b.getZ() + " · aisle " + len() + " · " + bays + " bays"; }
            case "store": { if (lockedOut(p) != null) return lockedOut(p); TileAsrsIo s = ioStation(); if (s == null || s.used(0) == 0) return "§eNothing on the inbound lane"; jobs.add(new String[]{"S"}); return "§aStore job queued (" + jobs.size() + ")"; }
            case "home": jobs.clear(); if (steps.isEmpty()) steps.add(new Step('G', 0, 0.5, 0, null)); task = "HOME"; event("HOME by " + who(p)); return "§7Crane to the P&D station";
            case "hold": ctl.set("hold", ctl.get("hold") == 1 ? 0 : 1); event((ctl.get("hold") == 1 ? "HOLD" : "RESUME") + " by " + who(p)); return ctl.get("hold") == 1 ? "§eHOLD" : "§aResumed";
            case "reset": { int n = jobs.size(); jobs.clear(); if (carry.isEmpty()) steps.clear(); intrusion = false; event("RESET by " + who(p) + " (" + n + " jobs cleared)"); return "§aReset"; }
            case "rescan": scan(); return "§a" + bays + " rack modules, " + locs.size() + " locations";
            case "ack": return "§7" + gearState();
            default: return null;
        }
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("ret")) {
            if (lockedOut(p) != null) return lockedOut(p);
            List<Object[]> st = stock();
            int i = stockPage * 8 + Integer.parseInt(a.substring(3));
            if (i >= st.size()) return null;
            ItemStack x = (ItemStack) st.get(i)[0];
            jobs.add(new String[]{"R", key(x), String.valueOf(Math.min(64, x.getMaxStackSize()))});
            event("RETRIEVE " + x.getDisplayName() + " requested by " + who(p));
            return "§aRetrieve queued: " + x.getDisplayName();
        }
        if (a.equals("pgdn")) { stockPage++; return null; }
        if (a.equals("pgup")) { stockPage = Math.max(0, stockPage - 1); return null; }
        if (a.equals("rescan") || a.equals("store") || a.equals("home") || a.equals("reset") || a.equals("hold")) return controlPress(a, p);
        return super.screenAction(p, page, a);
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("AS/RS High-Bay Warehouse " + at(), !powered() ? "§cNO 12 V" : intrusion ? "§cAISLE INTRUSION" : running() ? "§a" + (task.isEmpty() ? "IDLE" : task) : "§eSTOPPED", page, "CRANE", "STOCK", "RACK", "JOBS", "LOG");
        switch (page) {
            case 1 -> {
                List<Object[]> st = stock();
                int pages = Math.max(1, (st.size() + 7) / 8);
                stockPage = Math.min(stockPage, pages - 1);
                s.line(String.format(Locale.ROOT, "§f%d kinds · %d pieces · page %d / %d  §7(click to retrieve a stack to the outbound lane)", st.size(), stockTotal(), stockPage + 1, pages));
                for (int i = 0; i < 8; i++) {
                    int k = stockPage * 8 + i;
                    if (k >= st.size()) break;
                    Object[] e = st.get(k);
                    s.line(String.format(Locale.ROOT, "§e%d §f%-28s §a%6d §7in %d slots", i + 1, ((ItemStack) e[0]).getDisplayName(), (int) e[1], (int) e[2]));
                    s.button("ret" + i, DepotLike.cut((i + 1) + " " + ((ItemStack) e[0]).getDisplayName(), 18), Scr.BLUE);
                }
                s.button("pgup", "< PAGE", Scr.GREY).button("pgdn", "PAGE >", Scr.GREY).button("store", "STORE INBOUND", Scr.GREEN);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§fAisle %d · rack %d high · %d modules · %d locations · %d used · slotting %s", len(), rackHeight(), bays, locs.size(), usedLocs(), SLOTTING[Math.floorMod(ctl.get("s_slot"), 3)]));
                int h = rackHeight();
                for (int side : new int[]{-1, 1}) {
                    s.line(side < 0 ? "§7LEFT side (level top to bottom, aisle position left to right):" : "§7RIGHT side:");
                    for (int y = h - 1; y >= 0; y--) {
                        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "§7%02d ", y + 1));
                        for (int k = 1; k <= Math.min(len(), 40); k++) {
                            char c = '·'; String col = "§8";
                            for (Loc l : locs) if (l.k == k && l.side == side && (int) Math.floor(l.z) == y && l.tote == 0) {
                                TileAsrsBay bb = bay(l);
                                int u = bb == null ? 0 : bb.used();
                                c = u == 0 ? '□' : u >= 18 ? '■' : '▣'; col = u == 0 ? "§a" : u >= 18 ? "§c" : "§e";
                            }
                            if (Math.round(cs) + 1 == k && y == (int) Math.floor(cz)) { c = 'X'; col = "§b"; }
                            b.append(col).append(c);
                        }
                        s.line(b.toString());
                    }
                }
                s.button("rescan", "RESCAN RACK", Scr.BLUE);
            }
            case 3 -> {
                s.line("§fTask: " + (task.isEmpty() ? "idle" : task) + " · " + steps.size() + " steps left · " + jobs.size() + " jobs queued");
                for (String[] j : jobs) s.line("§7  " + (j[0].equals("S") ? "STORE inbound" : "RETRIEVE " + j[1] + " x" + j[2]));
                s.line(String.format(Locale.ROOT, "§7Stores %d · retrieves %d · %d cycles in the last hour", stores, retrieves, cyclesHour));
                s.button("store", "STORE", Scr.GREEN).button("home", "HOME", Scr.GREY).button("hold", ctl.get("hold") == 1 ? "RESUME" : "HOLD", Scr.AMBER).button("reset", "RESET", Scr.RED);
            }
            case 4 -> logPage(s);
            default -> {
                s.line(String.format(Locale.ROOT, "§fMode %s · %s · aisle %d · %d bays · %s", auto() ? "AUTO" : "MANUAL", mains.status(), len(), bays, carry.isEmpty() ? "§7forks empty" : "§eon forks: " + carry.getCount() + "x " + carry.getDisplayName()));
                s.bar("TRAVEL", cs, Math.max(1, len() - 1), 0x4080C0, String.format(Locale.ROOT, "%.1f m  %+.2f m/s", cs, vs * 20));
                s.bar("HOIST", cz, Math.max(1, rackHeight()), 0xC0A030, String.format(Locale.ROOT, "%.1f m  %+.2f m/s", cz, vz * 20));
                s.bar("FORKS", fork, 1, 0x40A060, forkSide == 0 ? "to the P&D station" : forkSide < 0 ? "LEFT" : "RIGHT");
                s.bar("RACK FILL", usedLocs(), Math.max(1, locs.size()), 0x8060C0, usedLocs() + " / " + locs.size() + " locations");
                s.bar("DRIVES", powered() && mains.ok ? mains.kw : 0, 20, 0xC06040, String.format(Locale.ROOT, "%.1f kW", powered() && mains.ok ? mains.kw : 0));
                TileAsrsIo st = ioStation();
                s.line(st == null ? "§cNo P&D station linked (IO)" : String.format(Locale.ROOT, "§7P&D station: inbound %d stacks, outbound %d stacks", st.used(0), st.used(1)));
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        drawers.write(t);
        t.setLong("io", io); t.setLong("end", end);
        t.setInteger("rh", world != null && !world.isRemote ? rackHeight() : rhSync);
        t.setDouble("cs", cs); t.setDouble("cz", cz); t.setDouble("fork", fork); t.setInteger("fs", forkSide);
        if (!carry.isEmpty()) t.setTag("carry", carry.writeToNBT(new NBTTagCompound()));
        t.setInteger("stores", stores); t.setInteger("retr", retrieves); t.setString("task", task);
        NBTTagCompound h = new NBTTagCompound();
        for (Map.Entry<String, Integer> e : hits.entrySet()) h.setInteger(e.getKey(), e.getValue());
        t.setTag("hits", h);
        net.minecraft.nbt.NBTTagList jl = new net.minecraft.nbt.NBTTagList();
        for (String[] j : jobs) jl.appendTag(new net.minecraft.nbt.NBTTagString(String.join("|", j)));
        t.setTag("jobs", jl);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        drawers.read(t);
        io = t.hasKey("io") ? t.getLong("io") : Long.MIN_VALUE; end = t.hasKey("end") ? t.getLong("end") : Long.MIN_VALUE;
        rhSync = Math.max(2, t.getInteger("rh"));
        cs = t.getDouble("cs"); cz = t.getDouble("cz"); fork = t.getDouble("fork"); forkSide = t.getInteger("fs");
        carry = t.hasKey("carry") ? new ItemStack(t.getCompoundTag("carry")) : ItemStack.EMPTY;
        stores = t.getInteger("stores"); retrieves = t.getInteger("retr"); task = t.getString("task");
        hits.clear();
        NBTTagCompound h = t.getCompoundTag("hits");
        for (String k : h.getKeySet()) hits.put(k, h.getInteger(k));
        if (world == null || !world.isRemote) {
            jobs.clear();
            net.minecraft.nbt.NBTTagList jl = t.getTagList("jobs", 8);
            for (int i = 0; i < jl.tagCount(); i++) jobs.add(jl.getStringTagAt(i).split("\\|"));
        }
        if (world != null && world.isRemote && Double.isNaN(drawS)) { drawS = cs; drawZ = cz; drawF = fork; }
    }
}
