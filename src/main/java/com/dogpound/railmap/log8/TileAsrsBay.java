package com.dogpound.railmap.log8;

import com.dogpound.railmap.depot.DepotTile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.Locale;

/**
 * AS/RS High-Bay Rack Module (batch 8 #18): one bay of the high-bay rack - roll-formed uprights with bolted bracing,
 * cantilever tote rails, two tote locations (lower / upper, 9 slots each - real storage, click a tote to open it),
 * a location label and a location lamp the controller lights when the stacker crane is working it. Stack them up the
 * aisle sides, facing the aisle, as high as you like: the AS/RS controller finds every module along its aisle (that is
 * the rack multiblock). Mechanical; the label and lamp want 12 V.
 */
public class TileAsrsBay extends DepotTile {
    private boolean resync;
    /** the controller lights this while the crane is at it (not saved) */
    public int busyTicks;
    public String loc = "";

    public TileAsrsBay() { super(new String[]{"t1", "t2"}, new String[]{"Tote - lower location", "Tote - upper location"}, new int[]{9, 9}); }

    @Override public String wiredName() { return "AS/RS rack module " + (loc.isEmpty() ? "" : loc); }
    @Override public String gearState() { return String.format(Locale.ROOT, "%s %d / 18 slots, %d items", loc.isEmpty() ? "not in an aisle" : loc, used(), count()); }

    public InventoryBasic tote(int k) { return store(k); }
    public InvWrapper handler(int k) { return new InvWrapper(store(k)); }

    public int count() { int n = 0; for (int k = 0; k < 2; k++) for (int i = 0; i < 9; i++) n += store(k).getStackInSlot(i).getCount(); return n; }
    public int used() { int n = 0; for (int k = 0; k < 2; k++) for (int i = 0; i < 9; i++) if (!store(k).getStackInSlot(i).isEmpty()) n++; return n; }
    public int used(int k) { int n = 0; for (int i = 0; i < 9; i++) if (!store(k).getStackInSlot(i).isEmpty()) n++; return n; }
    public ItemStack first(int k) { for (int i = 0; i < 9; i++) if (!store(k).getStackInSlot(i).isEmpty()) return store(k).getStackInSlot(i); return ItemStack.EMPTY; }

    @Override public void markDirty() { super.markDirty(); resync = true; }
    @Override protected String press(String id, EntityPlayer who) { return null; }

    @Override
    protected void work() {
        if (busyTicks > 0) { busyTicks--; if (busyTicks == 0) put("busy", false); }
        if (age % 10 != 0) return;
        if (resync && world != null) { resync = false; net.minecraft.block.state.IBlockState bs = world.getBlockState(pos); world.notifyBlockUpdate(pos, bs, bs, 3); }
        if (age % 20 != 0) return;
        boolean on = powered();
        put("pwr", on); put("busy", on && busyTicks > 0); put("full1", on && used(0) >= 9); put("full2", on && used(1) >= 9);
        put("fillg", used() * 100 / 18);
        text("loc", loc.isEmpty() ? "--" : loc);
    }

    void busy() { busyTicks = 60; put("busy", powered()); }

    @Override protected boolean keepTextUnpowered() { return true; }
    @Override protected void saveExtra(NBTTagCompound t) { t.setString("loc", loc); }
    @Override protected void loadExtra(NBTTagCompound t) { loc = t.getString("loc"); }
}
