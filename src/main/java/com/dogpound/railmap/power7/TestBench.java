package com.dogpound.railmap.power7;

import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.infra.Supply;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.Locale;
import java.util.Random;

/**
 * The two certification benches (traction motor, brake dynamometer): one fixture that holds a depot spare
 * (ItemSpare: new, remanufactured or a used core), a hidden truth about that one part (its serial seeds the spread,
 * its condition sets how good it really is), and the paperwork: CERTIFY stamps the test certificate on the part (its
 * tooltip shows it; a core that passes is returned to service as grade T), REJECT turns a part that failed into a
 * core carrying the measured condition, ready for the Remanufacturing Bench.
 */
public abstract class TestBench extends P7Tile implements IFurniture {
    protected final InventoryBasic slot = new InventoryBasic("bench", false, 1);

    protected TestBench(Supply s) { super(s); }

    protected abstract ItemSpare.Spare accepts();
    /** a part went on / came off the fixture: forget the last results */
    protected abstract void clearResults();

    public ItemStack part() { return slot.getStackInSlot(0); }
    public boolean loaded() { return !part().isEmpty(); }

    /** how good the part really is, 0..100 (the bench has to find it out) */
    public double condition() {
        ItemStack s = part();
        if (s.isEmpty()) return 0;
        NBTTagCompound t = s.getTagCompound();
        Random r = rng(0);
        if (ItemSpare.isCore(s)) return t.getFloat("core");
        if (t != null && t.hasKey("grade")) return switch (t.getString("grade")) { case "A" -> 88 + r.nextDouble() * 10; case "B" -> 66 + r.nextDouble() * 14; default -> 80 + r.nextDouble() * 15; };
        return 95 + r.nextDouble() * 5;
    }

    /** a repeatable random stream for this one part (its serial) - the same part always measures the same */
    public Random rng(int salt) { long sn = part().hasTagCompound() ? part().getTagCompound().getLong("p7sn") : 0; return new Random(sn * 31 + salt); }

    public String serial() { return part().hasTagCompound() ? Long.toHexString(part().getTagCompound().getLong("p7sn") & 0xFFFFFFL).toUpperCase(Locale.ROOT) : "-"; }

    protected String loadPart(EntityPlayer p) {
        if (p == null) return "§7Parts are loaded by hand";
        if (loaded()) return "§eThe fixture is occupied - UNLOAD it first";
        ItemStack h = p.getHeldItemMainhand();
        if (h.isEmpty() || !(h.getItem() instanceof ItemSpare) || ItemSpare.of(h) != accepts()) return "§eHold a " + accepts().label + " (new, remanufactured or a used core) to load it";
        ItemStack one = h.splitStack(1);
        if (p.isCreative()) h.grow(1);
        if (!one.hasTagCompound()) one.setTagCompound(new NBTTagCompound());
        if (!one.getTagCompound().hasKey("p7sn")) one.getTagCompound().setLong("p7sn", world.rand.nextLong());
        slot.setInventorySlotContents(0, one);
        clearResults();
        event("LOADED " + one.getDisplayName() + " s/n " + serial() + " by " + p.getName());
        controlsChanged();
        return "§aLoaded " + one.getDisplayName() + " (s/n " + serial() + ")";
    }

    protected String unloadPart(EntityPlayer p) {
        if (!loaded()) return "§7The fixture is empty";
        ItemStack s = slot.removeStackFromSlot(0);
        clearResults();
        if (p != null && !p.addItemStackToInventory(s)) p.dropItem(s, false);
        else if (p == null) InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, s);
        note("UNLOADED " + s.getDisplayName() + " by " + who(p));
        controlsChanged();
        return "§7Unloaded " + s.getDisplayName();
    }

    /** a passed part gets its certificate (a passing core goes back into service as grade T) */
    protected void certify(String summary, EntityPlayer p) {
        ItemStack s = part();
        NBTTagCompound t = s.getTagCompound();
        if (ItemSpare.isCore(s)) { t.removeTag("core"); t.removeTag("from"); t.setString("grade", "T"); }
        t.setString("p7cert", summary);
        t.setString("p7certAt", DepotClock.stamp(world) + " " + wiredName() + " by " + who(p));
        event("CERTIFIED s/n " + serial() + ": " + summary);
    }

    /** a failed part becomes a core with the condition the bench measured */
    protected void reject(String why, double measured, EntityPlayer p) {
        ItemStack s = part();
        long sn = s.getTagCompound().getLong("p7sn");
        ItemStack core = ItemSpare.core(accepts(), (float) measured, "rejected at " + wiredName() + ": " + why);
        core.getTagCompound().setLong("p7sn", sn);
        slot.setInventorySlotContents(0, core);
        event("REJECTED s/n " + serial() + " (" + why + ") - now a core at " + Math.round(measured) + " % for remanufacture");
    }

    @Override public IInventory storage(int k) { return slot; }
    @Override public String storeName(int k) { return "Test fixture"; }
    @Override public int storeSize(int k) { return 1; }
    @Override public void dropAll() { if (loaded()) InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, slot.removeStackFromSlot(0)); }

    protected void storeSlot(NBTTagCompound t) { if (loaded()) t.setTag("part", part().writeToNBT(new NBTTagCompound())); }
    protected void restoreSlot(NBTTagCompound t) { slot.setInventorySlotContents(0, t.hasKey("part") ? new ItemStack(t.getCompoundTag("part")) : ItemStack.EMPTY); }
}
