package com.dogpound.railmap.proc8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.FluidTankProperties;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.oredict.OreDictionary;

import java.util.*;
import java.util.function.Predicate;

/**
 * Batch 8 C process plant base (glass float line, cement kiln, chemical reactor + column, paper mill, moulding shop):
 * dcs7's working controls + 12 V terminal + a REAL mains supply (480 V 3φ, the big ones also 4.16 kV) + REAL stores.
 * <ul>
 *   <li>stores are chest screens (ZONE controls z_0, z_1 ... on the model, or the STOCK page) and an IItemHandler on the
 *   block: pipes, hoppers and the factory conveyors put feed in (only what that store takes) and pull products out;</li>
 *   <li>tank 0 is the plant's fluid inlet (water, hydrogen, fuel oil, feedstock); tanks 1.. are product tanks that
 *   pipes drain (IFluidHandler on the block);</li>
 *   <li>DISCHARGE AUTO pushes products into the inventory / pipe / conveyor touching it once a second;</li>
 *   <li>START is refused without 12 V + mains, with the E-STOP in, or while tripped; a trip needs RESET.</li>
 * </ul>
 * The plant's throughput follows the share of power the grid really delivered (a weak network slows it).
 */
public abstract class Plant8 extends DcsTile implements IFurniture {
    protected final InventoryBasic[] stores;
    protected final String[] storeNames;
    protected final FluidTank[] tanks;
    protected final double ratedKw;
    protected boolean run;
    protected String trip = "";
    /** 0..1: fraction of the rated draw this second */
    protected double load;
    /** power actually delivered this second (0..1) */
    protected double share;
    protected long made, scrap;
    protected final Trend tA = new Trend(240), tB = new Trend(240), tC = new Trend(240), tD = new Trend(240);

    protected Plant8(double ratedKw, String[] names, int[] sizes, int[] tankCaps, Elec.Level... levels) {
        super(new Supply(levels));
        this.ratedKw = ratedKw;
        this.storeNames = names;
        stores = new InventoryBasic[names.length];
        for (int i = 0; i < names.length; i++) { stores[i] = new InventoryBasic(names[i], true, sizes[i]); stores[i].addInventoryChangeListener(inv -> markDirty()); }
        tanks = new FluidTank[tankCaps.length];
        for (int i = 0; i < tankCaps.length; i++) tanks[i] = new FluidTank(tankCaps[i]);
    }

    // ---- what each plant says ---------------------------------------------------------------------------------------
    /** short name for alarms: "GLASS LINE" */
    protected abstract String label();
    /** may store k take this item (from a pipe / conveyor / hopper)? */
    protected abstract boolean accepts(int k, ItemStack s);
    /** the store pipes may pull products from */
    protected abstract int productStore();
    /** may tank 0 take this fluid? */
    protected boolean fluidOk(FluidStack f) { return false; }
    /** once a second; on = the plant is commanded to run, live, not tripped, no E-STOP */
    protected abstract void process(boolean on);
    /** a reason START is refused (null = fine) */
    protected String permissive() { return null; }
    /** a reason RESET is refused (null = fine) */
    protected String resetBlock() { return null; }
    /** the plant's own pushes (null = not mine) */
    protected abstract String act(String id, EntityPlayer p);
    /** tab names before STOCK and LOG */
    protected abstract String[] tabs();
    protected abstract void page(Pg s, int page);
    protected abstract String headline();
    protected abstract void store8(NBTTagCompound t);
    protected abstract void restore8(NBTTagCompound t);

    // ---- DcsTile ----------------------------------------------------------------------------------------------------
    @Override public String wiredName() { return label().charAt(0) + label().substring(1).toLowerCase(Locale.ROOT) + " " + tag(); }
    @Override protected double watts() { return 600 + (run ? ratedKw * 1000 * Math.max(0.1, load) : ratedKw * 30 * load); }
    @Override public int wiredLamp() { return !live() ? 3 : !trip.isEmpty() ? 2 : 1; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return (run ? "RUN" : "STOP") + (trip.isEmpty() ? "" : " · TRIPPED " + trip) + " · " + headline();
    }
    @Override public void gearInfo(Map<String, Object> m) { m.put("running", run); m.put("trip", trip); m.put("made", made); m.put("scrap", scrap); m.put("supply", mains.what); }

    @Override
    protected final void second() {
        boolean es = ctl.get("m_estop") == 1;
        if (run && (es || !live())) { run = false; event(es ? "E-STOP - plant brought to a safe stop" : "stopped - " + (powered() ? mains.what : "12 V control power lost")); }
        share = live() ? Math.max(0, Math.min(1, mains.share)) : 0;
        process(run && trip.isEmpty() && live() && !es);
        if (live() && ctl.get("s_dis") == 1) discharge();
        boolean on = live();
        put("runl", on && run); put("trpl", on && !trip.isEmpty()); put("esl", on && es); put("disl", on && ctl.get("s_dis") == 1);
        put("fulll", on && full(productStore()));
        alarm("trip", on && !trip.isEmpty(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, label() + " TRIPPED at " + tag() + ": " + trip);
        alarm("full", on && run && full(productStore()), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, label() + " PRODUCT STORE FULL at " + tag() + " - DISCHARGE AUTO / empty it");
        text("st", run ? "RUN" : trip.isEmpty() ? "STOP" : "TRIP");
        text("cnt", made + " OK " + scrap + " REJ");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.startsWith("z_")) return open(id, p);                          // doors and hatches open with no power
        return super.controlPress(id, p);
    }

    @Override
    protected final String push(String id, EntityPlayer p) {
        String r = act(id, p);
        if (r != null) return r;
        switch (id) {
            case "start": {
                if (!trip.isEmpty()) return "§cTripped: " + trip + " - RESET first";
                if (ctl.get("m_estop") == 1) return "§cThe E-STOP is in - twist it out";
                String why = permissive();
                if (why != null) return "§c" + why;
                if (!run) event("START (" + who(p) + ")");
                run = true;
                return "§aStarted";
            }
            case "stop": if (run) event("STOP (" + who(p) + ")"); run = false; return "§7Stopped";
            case "reset": {
                if (trip.isEmpty()) return "§7Nothing to reset";
                String no = resetBlock();
                if (no != null) return "§c" + no;
                event("trip reset: " + trip + " (" + who(p) + ")");
                trip = "";
                return "§aReset - START when ready";
            }
            case "rcnt": made = 0; scrap = 0; return "§7Shift counters reset";
            default: return null;
        }
    }

    protected void tripOut(String why) {
        if (!trip.isEmpty()) return;
        trip = why;
        run = false;
        event("TRIP: " + why);
    }

    private String open(String id, EntityPlayer p) {
        int k;
        try { k = Integer.parseInt(id.substring(2)); } catch (NumberFormatException e) { return null; }
        if (k < 0 || k >= stores.length) return null;
        if (p == null) return "§7That is opened by hand";
        p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + k, world, pos.getX(), pos.getY(), pos.getZ());
        world.playSound(null, pos, com.dogpound.railmap.sound.PackSounds.ev("machine.clunk"), net.minecraft.util.SoundCategory.BLOCKS, 0.5f, 1.2f);
        return "";
    }

    // ---- screen -----------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        String[] t = tabs();
        String[] all = Arrays.copyOf(t, t.length + 2);
        all[t.length] = "STOCK"; all[t.length + 1] = "LOG";
        Pg s = new Pg(label() + " " + tag(), (run ? "§aRUN " : trip.isEmpty() ? "§7STOP " : "§cTRIP ") + "§f" + headline(), page, all);
        if (page < t.length) page(s, page);
        else if (page == t.length) stock(s);
        else { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
        return s.build();
    }

    private void stock(Pg s) {
        for (int k = 0; k < stores.length; k++) {
            Map<String, Integer> sum = new LinkedHashMap<>();
            int used = 0;
            for (int i = 0; i < stores[k].getSizeInventory(); i++) {
                ItemStack st = stores[k].getStackInSlot(i);
                if (st.isEmpty()) continue;
                used++;
                sum.merge(st.getDisplayName(), st.getCount(), Integer::sum);
            }
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, Integer> e : sum.entrySet()) b.append(b.length() == 0 ? "" : ", ").append(e.getValue()).append(" ").append(e.getKey());
            s.line("§e" + storeNames[k] + " §7(" + used + "/" + stores[k].getSizeInventory() + " slots" + (k == productStore() ? ", pipes pull here" : "") + ")§f " + (b.length() == 0 ? "§8empty" : b));
            s.button("z_" + k, storeNames[k].length() > 12 ? storeNames[k].substring(0, 12) : storeNames[k], k == productStore() ? Pg.GREEN : Pg.BLUE);
        }
        for (int i = 0; i < tanks.length; i++) {
            FluidStack f = tanks[i].getFluid();
            s.bar(i == 0 ? "INLET" : "TANK " + i, tanks[i].getFluidAmount(), tanks[i].getCapacity(), i == 0 ? Pg.CYAN : Pg.AMBER, (f == null ? "empty" : f.getLocalizedName()) + " " + tanks[i].getFluidAmount() + " mB");
        }
        s.line(String.format(Locale.ROOT, "§7Shift: §a%d good §7· §c%d rejected §7· supply §f%s §7· drawing §f%.0f kW §7(%.0f %% delivered)", made, scrap, mains.what, mains.kw, share * 100));
        s.button("s_dis", ctl.get("s_dis") == 1 ? "DISCHARGE AUTO" : "DISCHARGE OFF", Pg.PURPLE).button("rcnt", "RESET COUNT", Pg.GREY);
    }

    // ---- stores -----------------------------------------------------------------------------------------------------
    @Override public IInventory storage(int k) { return k >= 0 && k < stores.length ? stores[k] : null; }
    @Override public String storeName(int k) { return storeNames[k]; }
    @Override public int storeSize(int k) { return stores[k].getSizeInventory(); }
    @Override public void dropAll() { for (InventoryBasic inv : stores) InventoryHelper.dropInventoryItems(world, pos, inv); }

    protected boolean full(int k) {
        for (int i = 0; i < stores[k].getSizeInventory(); i++) { ItemStack s = stores[k].getStackInSlot(i); if (s.isEmpty() || s.getCount() < s.getMaxStackSize()) return false; }
        return true;
    }

    protected int count(int k, Predicate<ItemStack> f) {
        int n = 0;
        for (int i = 0; i < stores[k].getSizeInventory(); i++) { ItemStack s = stores[k].getStackInSlot(i); if (!s.isEmpty() && f.test(s)) n += s.getCount(); }
        return n;
    }

    /** take n matching items out of store k (all or nothing) */
    protected boolean take(int k, Predicate<ItemStack> f, int n) {
        if (count(k, f) < n) return false;
        for (int i = 0; i < stores[k].getSizeInventory() && n > 0; i++) {
            ItemStack s = stores[k].getStackInSlot(i);
            if (s.isEmpty() || !f.test(s)) continue;
            int t = Math.min(n, s.getCount());
            stores[k].decrStackSize(i, t);
            n -= t;
        }
        return true;
    }

    /** the first matching stack of store k (EMPTY if none) - for weighting a mixed feed */
    protected ItemStack first(int k, Predicate<ItemStack> f) {
        for (int i = 0; i < stores[k].getSizeInventory(); i++) { ItemStack s = stores[k].getStackInSlot(i); if (!s.isEmpty() && f.test(s)) return s; }
        return ItemStack.EMPTY;
    }

    /** put into store k; false (nothing put) if it does not all fit */
    protected boolean give(int k, ItemStack s) {
        if (s.isEmpty()) return true;
        if (room(k, s) < s.getCount()) return false;
        ItemStack left = stores[k].addItem(s.copy());
        return left.isEmpty();
    }

    protected int room(int k, ItemStack s) {
        int r = 0;
        for (int i = 0; i < stores[k].getSizeInventory(); i++) {
            ItemStack c = stores[k].getStackInSlot(i);
            if (c.isEmpty()) r += s.getMaxStackSize();
            else if (ItemHandlerHelper.canItemStacksStack(c, s)) r += c.getMaxStackSize() - c.getCount();
        }
        return r;
    }

    public static boolean ore(ItemStack s, String... names) {
        if (s.isEmpty()) return false;
        for (int id : OreDictionary.getOreIDs(s)) { String n = OreDictionary.getOreName(id); for (String w : names) if (n.equals(w)) return true; }
        return false;
    }

    public static boolean is(ItemStack s, net.minecraft.item.Item i) { return !s.isEmpty() && s.getItem() == i; }

    public static boolean fluidNamed(FluidStack f, String... names) {
        if (f == null || f.getFluid() == null) return false;
        String n = f.getFluid().getName().toLowerCase(Locale.ROOT);
        for (String w : names) if (n.equals(w) || n.endsWith("_" + w) || n.endsWith(w)) return true;
        return false;
    }

    // ---- outside world ----------------------------------------------------------------------------------------------
    private boolean mine(BlockPos q) {
        if (q.equals(pos)) return true;
        for (BlockPos o : com.dogpound.railmap.block.BlockOfficePart.parts(pos, controlFacing())) if (o.equals(q)) return true;
        return false;
    }

    /** DISCHARGE AUTO: products into whatever inventory / conveyor / pipe touches the plant, product fluids into pipes */
    protected void discharge() {
        InventoryBasic out = stores[productStore()];
        for (EnumFacing f : EnumFacing.values()) {
            BlockPos n = pos.offset(f);
            if (mine(n) || !world.isBlockLoaded(n)) continue;
            TileEntity t = world.getTileEntity(n);
            if (t == null || t instanceof Plant8 pl && pl == this) continue;
            if (t.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, f.getOpposite())) {
                IItemHandler dst = t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, f.getOpposite());
                for (int i = 0; dst != null && i < out.getSizeInventory(); i++) {
                    ItemStack s = out.getStackInSlot(i);
                    if (s.isEmpty()) continue;
                    ItemStack try16 = s.copy(); try16.setCount(Math.min(16, s.getCount()));
                    ItemStack left = ItemHandlerHelper.insertItemStacked(dst, try16, false);
                    out.decrStackSize(i, try16.getCount() - left.getCount());
                }
            }
            if (tanks.length > 1 && t.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, f.getOpposite())) {
                IFluidHandler dst = t.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, f.getOpposite());
                for (int i = 1; dst != null && i < tanks.length; i++) {
                    FluidStack have = tanks[i].getFluid();
                    if (have == null || have.amount <= 0) continue;
                    FluidStack give = have.copy(); give.amount = Math.min(1000, have.amount);
                    int took = dst.fill(give, true);
                    if (took > 0) tanks[i].drain(took, true);
                }
            }
        }
    }

    /** a water source block touching the plant feeds the inlet tank like a pump intake (250 mB a second) */
    protected void suckWater() {
        if (tanks.length == 0 || tanks[0].getFluidAmount() >= tanks[0].getCapacity()) return;
        for (EnumFacing f : EnumFacing.values()) {
            IBlockState s = world.getBlockState(pos.offset(f));
            if (s.getMaterial() == Material.WATER && s.getPropertyKeys().contains(BlockLiquid.LEVEL) && s.getValue(BlockLiquid.LEVEL) == 0) {
                tanks[0].fill(new FluidStack(FluidRegistry.WATER, 250), true);
                return;
            }
        }
    }

    // ---- capabilities -----------------------------------------------------------------------------------------------
    private final IItemHandler items = new IItemHandler() {
        int[] at(int slot) {
            for (int k = 0; k < stores.length; k++) { if (slot < stores[k].getSizeInventory()) return new int[]{k, slot}; slot -= stores[k].getSizeInventory(); }
            return null;
        }
        @Override public int getSlots() { int n = 0; for (InventoryBasic s : stores) n += s.getSizeInventory(); return n; }
        @Override public ItemStack getStackInSlot(int slot) { int[] a = at(slot); return a == null ? ItemStack.EMPTY : stores[a[0]].getStackInSlot(a[1]); }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean sim) {
            int[] a = at(slot);
            if (a == null || stack.isEmpty() || a[0] == productStore() || !accepts(a[0], stack)) return stack;
            InventoryBasic inv = stores[a[0]];
            ItemStack cur = inv.getStackInSlot(a[1]);
            if (!cur.isEmpty() && !ItemHandlerHelper.canItemStacksStack(cur, stack)) return stack;
            int space = Math.min(64, stack.getMaxStackSize()) - cur.getCount();
            if (space <= 0) return stack;
            int put = Math.min(space, stack.getCount());
            if (!sim) {
                if (cur.isEmpty()) inv.setInventorySlotContents(a[1], ItemHandlerHelper.copyStackWithSize(stack, put));
                else { cur.grow(put); inv.markDirty(); }
            }
            return put == stack.getCount() ? ItemStack.EMPTY : ItemHandlerHelper.copyStackWithSize(stack, stack.getCount() - put);
        }
        @Override public ItemStack extractItem(int slot, int amount, boolean sim) {
            int[] a = at(slot);
            if (a == null || a[0] != productStore() || amount <= 0) return ItemStack.EMPTY;
            ItemStack cur = stores[a[0]].getStackInSlot(a[1]);
            if (cur.isEmpty()) return ItemStack.EMPTY;
            int n = Math.min(amount, cur.getCount());
            ItemStack o = ItemHandlerHelper.copyStackWithSize(cur, n);
            if (!sim) stores[a[0]].decrStackSize(a[1], n);
            return o;
        }
        @Override public int getSlotLimit(int slot) { return 64; }
    };

    private final IFluidHandler fluids = new IFluidHandler() {
        @Override public IFluidTankProperties[] getTankProperties() {
            IFluidTankProperties[] p = new IFluidTankProperties[tanks.length];
            for (int i = 0; i < tanks.length; i++) p[i] = new FluidTankProperties(tanks[i].getFluid(), tanks[i].getCapacity(), i == 0, i > 0);
            return p;
        }
        @Override public int fill(FluidStack r, boolean doFill) { return tanks.length == 0 || r == null || !fluidOk(r) ? 0 : tanks[0].fill(r, doFill); }
        @Override public FluidStack drain(FluidStack r, boolean doDrain) {
            if (r == null) return null;
            for (int i = 1; i < tanks.length; i++) if (r.isFluidEqual(tanks[i].getFluid())) return tanks[i].drain(r.amount, doDrain);
            return null;
        }
        @Override public FluidStack drain(int max, boolean doDrain) {
            for (int i = 1; i < tanks.length; i++) if (tanks[i].getFluidAmount() > 0) return tanks[i].drain(max, doDrain);
            return null;
        }
    };

    @Override
    public boolean hasCapability(Capability<?> cap, EnumFacing side) {
        return cap == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || cap == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY && tanks.length > 0 || super.hasCapability(cap, side);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getCapability(Capability<T> cap, EnumFacing side) {
        if (cap == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return (T) items;
        if (cap == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY && tanks.length > 0) return (T) fluids;
        return super.getCapability(cap, side);
    }

    // ---- save -------------------------------------------------------------------------------------------------------
    @Override
    protected final void store(NBTTagCompound t) {
        for (int k = 0; k < stores.length; k++) t.setTag("st" + k, TileFurniture.save(stores[k]));
        for (int i = 0; i < tanks.length; i++) t.setTag("tk" + i, tanks[i].writeToNBT(new NBTTagCompound()));
        t.setBoolean("run", run); t.setString("trip", trip); t.setLong("made", made); t.setLong("scrap", scrap); t.setDouble("load", load);
        store8(t);
    }

    @Override
    protected final void restore(NBTTagCompound t) {
        for (int k = 0; k < stores.length; k++) if (t.hasKey("st" + k)) TileFurniture.load(stores[k], t.getCompoundTag("st" + k));
        for (int i = 0; i < tanks.length; i++) { tanks[i].setFluid(null); if (t.hasKey("tk" + i)) tanks[i].readFromNBT(t.getCompoundTag("tk" + i)); }
        run = t.getBoolean("run"); trip = t.getString("trip"); made = t.getLong("made"); scrap = t.getLong("scrap"); load = t.getDouble("load");
        restore8(t);
    }

    // ---- small helpers ----------------------------------------------------------------------------------------------
    /** the value of selector id from its table (the model's positions in order) */
    protected int sv(String id, int[] table) { return table[Math.floorMod(ctl.get(id), table.length)]; }
    protected double sv(String id, double[] table) { return table[Math.floorMod(ctl.get(id), table.length)]; }
    protected boolean key(String id) { return ctl.get(id) == 1; }
    /** first-order lag toward a target (tau in seconds) */
    protected static double lag(double v, double target, double tau) { return v + (target - v) / Math.max(1, tau); }
    protected static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
    /** a rotating part's angle for a SYNCHRO control (degrees per second) */
    protected void spin(String id, double degPerSec) { put(id, Math.floorMod((int) Math.round(ctl.get(id) + Math.min(170, degPerSec)), 360)); }
}
