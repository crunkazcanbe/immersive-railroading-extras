package com.dogpound.railmap.industry;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.items.ItemStackHandler;

/** nine slots of an industry's stockpile as a chest (the full-size plant's IN / OUT bays on its desk) */
final class StockView implements IInventory {
    private final TileIndustry t;
    private final ItemStackHandler h;
    private final int from;
    private final String name;

    StockView(TileIndustry t, ItemStackHandler h, int from, String name) { this.t = t; this.h = h; this.from = from; this.name = name; }

    @Override public int getSizeInventory() { return 9; }
    @Override public boolean isEmpty() { for (int i = 0; i < 9; i++) if (!getStackInSlot(i).isEmpty()) return false; return true; }
    @Override public ItemStack getStackInSlot(int i) { return h.getStackInSlot(from + i); }
    @Override public ItemStack decrStackSize(int i, int n) { return h.extractItem(from + i, n, false); }
    @Override public ItemStack removeStackFromSlot(int i) { ItemStack s = h.getStackInSlot(from + i); h.setStackInSlot(from + i, ItemStack.EMPTY); return s; }
    @Override public void setInventorySlotContents(int i, ItemStack s) { h.setStackInSlot(from + i, s); }
    @Override public int getInventoryStackLimit() { return 64; }
    @Override public void markDirty() { t.markDirty(); }
    @Override public boolean isUsableByPlayer(EntityPlayer p) { return !t.isInvalid() && p.getDistanceSq(t.getPos()) < 64 * 64; }
    @Override public void openInventory(EntityPlayer p) {}
    @Override public void closeInventory(EntityPlayer p) {}
    @Override public boolean isItemValidForSlot(int i, ItemStack s) { return from == 0 && t.accepts(s); }
    @Override public int getField(int id) { return 0; }
    @Override public void setField(int id, int v) {}
    @Override public int getFieldCount() { return 0; }
    @Override public void clear() { for (int i = 0; i < 9; i++) h.setStackInSlot(from + i, ItemStack.EMPTY); }
    @Override public String getName() { return name; }
    @Override public boolean hasCustomName() { return true; }
    @Override public ITextComponent getDisplayName() { return new TextComponentString(name); }
}
