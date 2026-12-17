package com.dogpound.railmap.log8;

import com.dogpound.railmap.depot.DepotTile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.Locale;

/**
 * AS/RS Pick-up / Drop-off Conveyor Station (batch 8 #18): the aisle head's in / out conveyor - an INBOUND lane (belts,
 * hoppers, AGVs and players put goods in: the crane stores them) and an OUTBOUND lane (the crane delivers retrievals
 * here; belts and hoppers take them away). Light curtain, barcode reader, profile (over-height) check, lane lamps.
 * Pipes and belts see one inventory: insert = inbound, extract = outbound. Mechanical rollers; lamps + reader want 12 V.
 */
public class TileAsrsIo extends DepotTile {
    private boolean resync;
    public int scanFlash;
    long scans;

    public TileAsrsIo() { super(new String[]{"in", "out"}, new String[]{"Inbound lane (to be stored)", "Outbound lane (retrieved)"}, new int[]{9, 9}); }

    @Override public String wiredName() { return "AS/RS P&D station"; }
    @Override public String gearState() { return String.format(Locale.ROOT, "inbound %d stacks · outbound %d stacks · %d scans", used(0), used(1), scans); }

    public InventoryBasic lane(int k) { return store(k); }
    public int used(int k) { int n = 0; for (int i = 0; i < 9; i++) if (!store(k).getStackInSlot(i).isEmpty()) n++; return n; }
    public ItemStack first(int k) { for (int i = 0; i < 9; i++) if (!store(k).getStackInSlot(i).isEmpty()) return store(k).getStackInSlot(i); return ItemStack.EMPTY; }
    void scanned() { scanFlash = 10; scans++; put("scan", powered()); }

    /** the face the outside world sees: insert -> inbound, extract <- outbound */
    private final IItemHandler face = new ItemStackHandler(0) {
        @Override public int getSlots() { return 18; }
        @Override public ItemStack getStackInSlot(int s) { return s < 9 ? store(0).getStackInSlot(s) : store(1).getStackInSlot(s - 9); }
        @Override public ItemStack insertItem(int s, ItemStack st, boolean sim) { return s < 9 ? new InvWrapper(store(0)).insertItem(s, st, sim) : st; }
        @Override public ItemStack extractItem(int s, int n, boolean sim) { return s >= 9 ? new InvWrapper(store(1)).extractItem(s - 9, n, sim) : ItemStack.EMPTY; }
        @Override public int getSlotLimit(int s) { return 64; }
        @Override public void setStackInSlot(int s, ItemStack st) { if (s < 9) store(0).setInventorySlotContents(s, st); else store(1).setInventorySlotContents(s - 9, st); }
    };

    @Override public boolean hasCapability(Capability<?> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @Override @SuppressWarnings("unchecked") public <T> T getCapability(Capability<T> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY ? (T) face : super.getCapability(c, f); }

    @Override public void markDirty() { super.markDirty(); resync = true; }
    @Override protected String press(String id, EntityPlayer who) { return id.equals("ack") ? "§7" + gearState() : null; }

    @Override
    protected void work() {
        if (scanFlash > 0 && --scanFlash == 0) put("scan", false);
        if (age % 10 != 0) return;
        if (resync && world != null) { resync = false; net.minecraft.block.state.IBlockState bs = world.getBlockState(pos); world.notifyBlockUpdate(pos, bs, bs, 3); }
        boolean on = powered();
        put("pwr", on); put("inl", on && used(0) > 0); put("outl", on && used(1) > 0); put("infull", on && used(0) >= 9); put("outfull", on && used(1) >= 9);
        put("curtain", on);
        text("cnt", on ? used(0) + " IN " + used(1) + " OUT" : "");
    }

    @Override protected boolean keepTextUnpowered() { return false; }
    @Override protected void saveExtra(NBTTagCompound t) { t.setLong("scans", scans); }
    @Override protected void loadExtra(NBTTagCompound t) { scans = t.getLong("scans"); }
}
