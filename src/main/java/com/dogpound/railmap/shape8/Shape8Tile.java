package com.dogpound.railmap.shape8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.TileDcsStation;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.factory.conveyor.TileConveyor;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.oredict.OreDictionary;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Batch 8 B shared base (metal shaping): a batch 7 E DcsTile (working model controls, 12 V terminal on the WIRED page,
 * a real mains Supply from the grid, the GuiDcs7 paged screen with mimic + trends, dcs7 alarms that show in the DCS
 * Operator Station's alarm summary) plus:
 * <ul>
 *   <li>real inventories (IFurniture: the ZONE controls on the model open them as chest screens) - and the same
 *   inventories as an item handler, so factory conveyors, hoppers and any mod's pipes feed the input bins and pull the
 *   finished parts (the last store);</li>
 *   <li>EJECT: once a second the finished parts go onto a factory conveyor (or into an inventory) touching the machine;</li>
 *   <li>the factory ESD: a DCS Operator Station within 48 blocks with its ESD mushroom in E-stops this machine too.</li>
 * </ul>
 */
public abstract class Shape8Tile extends DcsTile implements IFurniture {
    protected final InventoryBasic[] stores;
    private final String[] storeNames;
    private final boolean[] input;
    private int esdScan;
    protected boolean dcsEsd;

    /** names / sizes / which stores are input bins (the last one is always the output) */
    protected Shape8Tile(Supply s, String[] names, int[] sizes, boolean[] input) {
        super(s);
        stores = new InventoryBasic[names.length];
        for (int i = 0; i < names.length; i++) { stores[i] = new InventoryBasic(names[i], true, sizes[i]); stores[i].addInventoryChangeListener(x -> markDirty()); }
        storeNames = names;
        this.input = input;
    }

    /** may this stack go into input store k (conveyors / pipes / hoppers) */
    protected abstract boolean accepts(int k, ItemStack s);

    protected InventoryBasic out() { return stores[stores.length - 1]; }

    // ---- IFurniture ----------------------------------------------------------------------------------------------------
    @Override public IInventory storage(int k) { return k >= 0 && k < stores.length ? stores[k] : null; }
    @Override public String storeName(int k) { return k >= 0 && k < stores.length ? storeNames[k] : ""; }
    @Override public int storeSize(int k) { return k >= 0 && k < stores.length ? stores[k].getSizeInventory() : 0; }
    @Override public void dropAll() { for (InventoryBasic i : stores) InventoryHelper.dropInventoryItems(world, pos, i); }

    protected String openStore(EntityPlayer p, int k) {
        if (p == null) return "§7The bins are filled by hand, conveyor or pipe";
        p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + k, world, pos.getX(), pos.getY(), pos.getZ());
        return "";
    }

    // ---- materials (any mod's, by ore dictionary, plus the factory's own) -----------------------------------------------
    public static boolean ore(ItemStack s, String... names) {
        if (s.isEmpty()) return false;
        for (int id : OreDictionary.getOreIDs(s)) { String n = OreDictionary.getOreName(id); for (String x : names) if (n.equals(x)) return true; }
        return false;
    }
    static boolean mat(ItemStack s, ItemMaterial.M m) { return !s.isEmpty() && s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == m; }
    static boolean part(ItemStack s, ItemPart.Part p) { return !s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == p; }
    static boolean prod(ItemStack s, ItemShape8.Prod p) { return !s.isEmpty() && s.getItem() instanceof ItemShape8 && ItemShape8.of(s) == p; }
    public static boolean steel(ItemStack s) { return ore(s, "ingotSteel") || mat(s, ItemMaterial.M.STEEL); }
    public static boolean scrap(ItemStack s) { return ore(s, "scrapSteel") || mat(s, ItemMaterial.M.SCRAP); }
    public static boolean pig(ItemStack s) { return ore(s, "ingotIron", "ingotPigIron"); }
    public static boolean coke(ItemStack s) { return ore(s, "fuelCoke") || mat(s, ItemMaterial.M.COKE); }
    public static boolean plate(ItemStack s) { return part(s, ItemPart.Part.PLATE) || ore(s, "plateSteel", "plateIron"); }
    public static boolean zinc(ItemStack s) { return ore(s, "ingotZinc"); }
    public static boolean tin(ItemStack s) { return ore(s, "ingotTin"); }

    protected static ItemStack scrapOut(int n) { return ItemMaterial.make(ItemMaterial.M.SCRAP, n); }
    protected static ItemStack spare(ItemSpare.Spare p) { return ItemSpare.stack(p, 1); }
    protected static ItemStack partOut(ItemPart.Part p, int n) { net.minecraft.item.Item it = com.dogpound.railmap.proxy.CommonProxy.part; return it == null ? ItemStack.EMPTY : new ItemStack(it, n, p.ordinal()); }

    // ---- inventory helpers ---------------------------------------------------------------------------------------------
    protected int count(int k, Predicate<ItemStack> f) {
        int n = 0;
        for (int i = 0; i < stores[k].getSizeInventory(); i++) { ItemStack s = stores[k].getStackInSlot(i); if (!s.isEmpty() && f.test(s)) n += s.getCount(); }
        return n;
    }

    /** take n matching items (all or nothing); the first one taken is returned (its NBT) */
    protected ItemStack take(int k, Predicate<ItemStack> f, int n) {
        if (count(k, f) < n) return ItemStack.EMPTY;
        ItemStack first = ItemStack.EMPTY;
        for (int i = 0; i < stores[k].getSizeInventory() && n > 0; i++) {
            ItemStack s = stores[k].getStackInSlot(i);
            if (s.isEmpty() || !f.test(s)) continue;
            int m = Math.min(n, s.getCount());
            if (first.isEmpty()) { first = s.copy(); first.setCount(1); }
            s.shrink(m); n -= m;
            if (s.isEmpty()) stores[k].setInventorySlotContents(i, ItemStack.EMPTY);
        }
        stores[k].markDirty();
        return first;
    }

    /** room for this whole stack in the output */
    protected boolean room(ItemStack s) {
        int left = s.getCount();
        InventoryBasic o = out();
        for (int i = 0; i < o.getSizeInventory() && left > 0; i++) {
            ItemStack x = o.getStackInSlot(i);
            if (x.isEmpty()) left -= s.getMaxStackSize();
            else if (ItemHandlerHelper.canItemStacksStack(x, s)) left -= x.getMaxStackSize() - x.getCount();
        }
        return left <= 0;
    }

    /** into the output (false = no room: nothing moved) */
    protected boolean give(ItemStack s) {
        if (s.isEmpty()) return true;
        if (!room(s)) return false;
        ItemStack left = s.copy();
        InventoryBasic o = out();
        for (int i = 0; i < o.getSizeInventory() && !left.isEmpty(); i++) {
            ItemStack x = o.getStackInSlot(i);
            if (!x.isEmpty() && ItemHandlerHelper.canItemStacksStack(x, left)) { int m = Math.min(left.getCount(), x.getMaxStackSize() - x.getCount()); x.grow(m); left.shrink(m); }
        }
        for (int i = 0; i < o.getSizeInventory() && !left.isEmpty(); i++) if (o.getStackInSlot(i).isEmpty()) { o.setInventorySlotContents(i, left.copy()); left = ItemStack.EMPTY; }
        o.markDirty();
        return true;
    }

    protected int outFree() { int n = 0; for (int i = 0; i < out().getSizeInventory(); i++) if (out().getStackInSlot(i).isEmpty()) n++; return n; }

    /** EJECT: one stack a second onto a conveyor / into an inventory touching the machine; returns what moved */
    protected int eject() {
        InventoryBasic o = out();
        int slot = -1;
        for (int i = 0; i < o.getSizeInventory(); i++) if (!o.getStackInSlot(i).isEmpty()) { slot = i; break; }
        if (slot < 0) return 0;
        ItemStack s = o.getStackInSlot(slot);
        for (EnumFacing f : EnumFacing.values()) {
            if (f == EnumFacing.UP) continue;
            TileEntity t = world.getTileEntity(pos.offset(f));
            if (t == null || t instanceof Shape8Tile) continue;
            ItemStack one = s.copy(); one.setCount(1);
            if (t instanceof TileConveyor c) {
                if (!c.accept(one, f.getOpposite(), true).isEmpty()) continue;
                c.accept(one, f.getOpposite(), false);
            } else if (t.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, f.getOpposite())) {
                IItemHandler h = t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, f.getOpposite());
                if (h == null || !ItemHandlerHelper.insertItem(h, one, true).isEmpty()) continue;
                ItemHandlerHelper.insertItem(h, one, false);
            } else continue;
            s.shrink(1);
            if (s.isEmpty()) o.setInventorySlotContents(slot, ItemStack.EMPTY);
            o.markDirty();
            return 1;
        }
        return 0;
    }

    // ---- the factory ESD (a DCS Operator Station in range with its ESD mushroom in) -------------------------------------
    protected boolean esdScan() {
        if (esdScan-- > 0) return dcsEsd;
        esdScan = 4;
        dcsEsd = false;
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList))
            if (t instanceof TileDcsStation d && !t.isInvalid() && t.getPos().distanceSq(pos) <= 48 * 48 && d.controlValue("m_esd") == 1 && d.powered()) { dcsEsd = true; break; }
        return dcsEsd;
    }

    protected void outFullAlarm(boolean on) { alarm("full", on, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "OUTPUT FULL at " + wiredName() + " - empty the finished-parts bin or put a conveyor beside it with EJECT on"); }

    // ---- inventories as an item handler (conveyors, hoppers, pipes) -----------------------------------------------------
    private final IItemHandler handler = new IItemHandler() {
        int[] at(int slot) { for (int k = 0; k < stores.length; k++) { if (slot < stores[k].getSizeInventory()) return new int[]{k, slot}; slot -= stores[k].getSizeInventory(); } return null; }
        @Override public int getSlots() { int n = 0; for (InventoryBasic i : stores) n += i.getSizeInventory(); return n; }
        @Override public ItemStack getStackInSlot(int slot) { int[] a = at(slot); return a == null ? ItemStack.EMPTY : stores[a[0]].getStackInSlot(a[1]); }
        @Override public int getSlotLimit(int slot) { return 64; }
        @Override public ItemStack insertItem(int slot, ItemStack s, boolean sim) {
            int[] a = at(slot);
            if (a == null || s.isEmpty() || a[0] >= input.length || !input[a[0]] || !accepts(a[0], s)) return s;
            InventoryBasic inv = stores[a[0]];
            ItemStack x = inv.getStackInSlot(a[1]);
            int lim = Math.min(64, s.getMaxStackSize());
            if (!x.isEmpty() && !ItemHandlerHelper.canItemStacksStack(x, s)) return s;
            int room = lim - (x.isEmpty() ? 0 : x.getCount());
            if (room <= 0) return s;
            int m = Math.min(room, s.getCount());
            if (!sim) { if (x.isEmpty()) inv.setInventorySlotContents(a[1], ItemHandlerHelper.copyStackWithSize(s, m)); else x.grow(m); inv.markDirty(); }
            return m >= s.getCount() ? ItemStack.EMPTY : ItemHandlerHelper.copyStackWithSize(s, s.getCount() - m);
        }
        @Override public ItemStack extractItem(int slot, int n, boolean sim) {
            int[] a = at(slot);
            if (a == null || a[0] != stores.length - 1 || n <= 0) return ItemStack.EMPTY;
            ItemStack x = stores[a[0]].getStackInSlot(a[1]);
            if (x.isEmpty()) return ItemStack.EMPTY;
            int m = Math.min(n, x.getCount());
            ItemStack r = ItemHandlerHelper.copyStackWithSize(x, m);
            if (!sim) { x.shrink(m); if (x.isEmpty()) stores[a[0]].setInventorySlotContents(a[1], ItemStack.EMPTY); stores[a[0]].markDirty(); }
            return r;
        }
    };

    @Override public boolean hasCapability(Capability<?> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @Override @SuppressWarnings("unchecked")
    public <T> T getCapability(Capability<T> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY ? (T) handler : super.getCapability(c, f); }

    protected void storeInv(NBTTagCompound t) { for (int i = 0; i < stores.length; i++) t.setTag("inv" + i, TileFurniture.save(stores[i])); }
    protected void restoreInv(NBTTagCompound t) { for (int i = 0; i < stores.length; i++) TileFurniture.load(stores[i], t.getCompoundTag("inv" + i)); }

    protected void logLines(com.dogpound.railmap.dcs7.Pg s) { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }

    protected static String f1s(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }
    protected static List<String> list() { return new ArrayList<>(); }
}
