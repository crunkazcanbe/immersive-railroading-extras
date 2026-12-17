package com.dogpound.railmap.tech8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.TileDcsStation;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.oredict.OreDictionary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Batch 8 D shared base (high-tech factories): dcs7's DcsTile (working model controls, 12 V terminal on the WIRED page,
 * a real 480 V 3φ supply that burns out on the wrong voltage, the paged GuiDcs7 screen with mimic + trends, standing
 * alarms + recorder events) plus two real inventories: the INPUT store (k = 0) the plant draws its raw materials from
 * and the OUTPUT store (k = 1) it puts finished goods in - both open from the model's zones, drop when it is broken.
 * <p>
 * DCS7 compatibility: a DCS Operator Station within 48 blocks with its ESD mushroom in E-stops these plants too, and
 * their temperature loops are dcs7 Pid blocks.
 */
public abstract class T8Tile extends DcsTile implements IFurniture {
    protected final InventoryBasic in, out;
    private final String inName, outName;
    private int esdCheck;
    private boolean esdSeen;

    protected T8Tile(String inName, int inSize, String outName, int outSize) {
        super(new Supply(Elec.Level.AC480));
        this.inName = inName; this.outName = outName;
        in = new InventoryBasic(inName, true, inSize);
        out = new InventoryBasic(outName, true, outSize);
        in.addInventoryChangeListener(i -> markDirty());
        out.addInventoryChangeListener(i -> markDirty());
    }

    // ---- IFurniture: the two stores ---------------------------------------------------------------------------------
    @Override public IInventory storage(int k) { return k == 0 ? in : k == 1 ? out : null; }
    @Override public String storeName(int k) { return k == 0 ? inName : outName; }
    @Override public int storeSize(int k) { return k == 0 ? in.getSizeInventory() : out.getSizeInventory(); }
    @Override public void dropAll() { InventoryHelper.dropInventoryItems(world, pos, in); InventoryHelper.dropInventoryItems(world, pos, out); }

    // ---- E-stop: the plant's own mushroom or a DCS station's ESD ----------------------------------------------------
    protected boolean ownEstop() { return ctl.get("m_estop") == 1; }
    /** checked every 5 s (a scan of the loaded tiles) */
    protected boolean dcsEsd() {
        if (world == null || world.isRemote) return esdSeen;
        if (esdCheck-- > 0) return esdSeen;
        esdCheck = 5;
        boolean e = false;
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList))
            if (t instanceof TileDcsStation d && !t.isInvalid() && t.getPos().distanceSq(pos) <= 48 * 48 && d.controlValue("m_esd") == 1) { e = true; break; }
        if (e && !esdSeen) event("DCS ESD received - plant emergency-stopped");
        esdSeen = e;
        return e;
    }
    protected boolean estop() { return ownEstop() || esdSeen; }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) {
            ctl.set(id, ownEstop() ? 0 : 1);
            if (ownEstop()) { PackSounds.play(world, pos, "ctl.mushroom", 1f, 0.8f); onEstop(); event("E-STOP (" + who(p) + ")"); }
            return ownEstop() ? "§c§lE-STOP - the plant stops where it is" : "§aE-stop released - restart from the panel";
        }
        return mech(id, p);
    }

    /** the E-stop just went in: stop drives, close valves */
    protected void onEstop() {}
    /** other keys / selectors (null = it just turns) */
    protected String mech(String id, EntityPlayer p) { return null; }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("inv") || id.equals("outv")) {
            if (p == null) return "§7The stores are worked by hand";
            p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + (id.equals("inv") ? 0 : 1), world, pos.getX(), pos.getY(), pos.getZ());
            return "";
        }
        return super.controlPress(id, p);
    }

    // ---- ingredients ------------------------------------------------------------------------------------------------
    /** one raw material: an ore-dictionary name (any mod's), else the item (meta -1 = any) */
    public static final class Ing {
        final String ore; final Item item; final int meta; public final int n; final String label;
        public Ing(String ore, Item item, int meta, int n, String label) { this.ore = ore; this.item = item; this.meta = meta; this.n = n; this.label = label; }
        boolean matches(ItemStack s) {
            if (s.isEmpty()) return false;
            if (ore != null) for (int id : OreDictionary.getOreIDs(s)) if (OreDictionary.getOreName(id).equals(ore)) return true;
            return item != null && s.getItem() == item && (meta < 0 || s.getMetadata() == meta);
        }
        public String label() { return n + "x " + label; }
    }

    protected int count(Ing g) {
        int c = 0;
        for (int i = 0; i < in.getSizeInventory(); i++) { ItemStack s = in.getStackInSlot(i); if (g.matches(s)) c += s.getCount(); }
        return c;
    }

    /** the first missing material (null = all there) */
    protected Ing missing(Ing... gs) { for (Ing g : gs) if (count(g) < g.n) return g; return null; }

    protected void take(Ing... gs) {
        for (Ing g : gs) {
            int need = g.n;
            for (int i = 0; i < in.getSizeInventory() && need > 0; i++) {
                ItemStack s = in.getStackInSlot(i);
                if (!g.matches(s)) continue;
                int k = Math.min(need, s.getCount());
                s.shrink(k); need -= k;
                if (s.isEmpty()) in.setInventorySlotContents(i, ItemStack.EMPTY);
            }
        }
        in.markDirty();
    }

    /** the first input slot holding this item (with a predicate on the stack) */
    protected int find(java.util.function.Predicate<ItemStack> p) {
        for (int i = 0; i < in.getSizeInventory(); i++) if (p.test(in.getStackInSlot(i))) return i;
        return -1;
    }

    /** room for the whole stack in the output store */
    protected boolean fits(ItemStack s) {
        int left = s.getCount();
        for (int i = 0; i < out.getSizeInventory() && left > 0; i++) {
            ItemStack o = out.getStackInSlot(i);
            if (o.isEmpty()) left -= s.getMaxStackSize();
            else if (ItemStack.areItemsEqual(o, s) && ItemStack.areItemStackTagsEqual(o, s)) left -= o.getMaxStackSize() - o.getCount();
        }
        return left <= 0;
    }

    /** put a stack in the output store (call fits() first); true when it all went in */
    protected boolean deliver(ItemStack s) {
        if (!fits(s)) return false;
        ItemStack left = s.copy();
        for (int i = 0; i < out.getSizeInventory() && !left.isEmpty(); i++) {
            ItemStack o = out.getStackInSlot(i);
            if (!o.isEmpty() && ItemStack.areItemsEqual(o, left) && ItemStack.areItemStackTagsEqual(o, left)) {
                int k = Math.min(left.getCount(), o.getMaxStackSize() - o.getCount());
                o.grow(k); left.shrink(k);
            }
        }
        for (int i = 0; i < out.getSizeInventory() && !left.isEmpty(); i++)
            if (out.getStackInSlot(i).isEmpty()) { out.setInventorySlotContents(i, left.copy()); left = ItemStack.EMPTY; }
        out.markDirty();
        return left.isEmpty();
    }

    protected int inItems() { int n = 0; for (int i = 0; i < in.getSizeInventory(); i++) n += in.getStackInSlot(i).getCount(); return n; }
    protected int outFreeSlots() { int n = 0; for (int i = 0; i < out.getSizeInventory(); i++) if (out.getStackInSlot(i).isEmpty()) n++; return n; }

    /** what the recipe needs, for the screen: green when there, red when short */
    protected List<String> bom(Ing... gs) {
        List<String> l = new ArrayList<>();
        for (Ing g : gs) { int c = count(g); l.add((c >= g.n ? "§a" : "§c") + g.label() + " §7(" + c + " in store)"); }
        return l;
    }

    /** the inventories go in NBT under their own tags */
    protected void saveStores(NBTTagCompound t) { t.setTag("t8in", TileFurniture.save(in)); t.setTag("t8out", TileFurniture.save(out)); }
    protected void loadStores(NBTTagCompound t) { TileFurniture.load(in, t.getCompoundTag("t8in")); TileFurniture.load(out, t.getCompoundTag("t8out")); }

    @Override
    protected void serverTick() { if (age % 20 == (int) (pos.toLong() & 15)) dcsEsd(); super.serverTick(); }

    protected static String f1s(double v) { return String.format(Locale.ROOT, "%.1f", v); }
    protected static double clamp(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }
    /** a quality factor: 1 inside ±tol of the target, falling to 0 at ±(tol + span) */
    protected static double window(double v, double target, double tol, double span) {
        double e = Math.abs(v - target) - tol;
        return e <= 0 ? 1 : Math.max(0, 1 - e / span);
    }
}
