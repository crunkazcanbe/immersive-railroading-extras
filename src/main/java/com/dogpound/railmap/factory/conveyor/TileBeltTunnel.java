package com.dogpound.railmap.factory.conveyor;

import net.minecraft.block.state.IBlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

import java.util.ArrayList;
import java.util.List;

/** The sorting brain of a Belt Tunnel; the belt under it asks {@link #route} where each load goes. */
public class TileBeltTunnel extends TileEntity implements ITickable {
    public static final String[] MODES = {"SPLIT", "ROUND ROBIN", "OVERFLOW"};
    public static final String[] ROLES = {"OUT", "IN", "OFF"};
    public static final int PULL = 16;

    /** per horizontal side (EnumFacing horizontal index): filter item, role (sides only), items passed */
    public final ItemStack[] filter = {ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY};
    public final int[] role = new int[4], count = new int[4];
    public int mode, rr;
    public boolean held;
    /** client: when each side's flaps last moved */
    public final long[] swing = new long[4];

    public TileConveyor belt() { return world.getTileEntity(pos.down()) instanceof TileConveyor c ? c : null; }

    static boolean same(ItemStack a, ItemStack b) { return a.getItem() == b.getItem() && a.getMetadata() == b.getMetadata(); }

    /** something to deliver to on that side of the belt: a belt that does not run into ours, or an inventory */
    public boolean connected(TileConveyor b, EnumFacing d) {
        BlockPos q = d == b.facing() ? BlockConveyor.target(world, b.getPos(), d) : b.getPos().offset(d);
        TileEntity t = world.getTileEntity(q);
        if (t instanceof TileConveyor c) return d == b.facing() ? c.facing() != d.getOpposite() : !BlockConveyor.feeds(world, q, b.getPos());
        return t != null && t.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, d.getOpposite());
    }

    private ItemStack push(TileConveyor b, EnumFacing d, ItemStack s) {
        if (d == b.facing()) return b.forward(s);
        TileEntity t = world.getTileEntity(b.getPos().offset(d));
        if (t instanceof TileConveyor c) return c.accept(s, d.getOpposite(), false);
        IItemHandler h = t == null ? null : t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, d.getOpposite());
        return h == null ? s : ItemHandlerHelper.insertItemStacked(h, s, false);
    }

    /** the outputs this stack may leave by, straight on first */
    List<EnumFacing> outputs(TileConveyor b, ItemStack s) {
        EnumFacing f = b.facing();
        List<EnumFacing> outs = new ArrayList<>();
        for (EnumFacing d : new EnumFacing[]{f.rotateYCCW(), f.rotateY()}) if (role[d.getHorizontalIndex()] == 0 && connected(b, d)) outs.add(d);
        if (connected(b, f) || outs.isEmpty()) outs.add(0, f);           // an open belt end only spills when the tunnel has no side to send to
        boolean hit = false;
        for (EnumFacing d : outs) { ItemStack fl = filter[d.getHorizontalIndex()]; hit |= !fl.isEmpty() && same(fl, s); }
        final boolean want = hit;
        outs.removeIf(d -> { ItemStack fl = filter[d.getHorizontalIndex()]; return want ? fl.isEmpty() || !same(fl, s) : !fl.isEmpty(); });
        return outs;
    }

    /** called by the belt under the tunnel when a load reaches its end; returns what could not leave yet */
    public ItemStack route(TileConveyor b, ItemStack s) {
        if (held) return s;
        List<EnumFacing> outs = outputs(b, s);
        if (outs.isEmpty()) return s;
        ItemStack left = s.copy();
        int n = outs.size(), start = mode == 2 ? 0 : Math.floorMod(rr, n);
        if (mode == 0) {                                                   // SPLIT: an even share to every output, the odd ones take turns
            int share = left.getCount() / n, extra = left.getCount() % n;
            for (int i = 0; i < n && !left.isEmpty(); i++) {
                int want = share + (i < extra ? 1 : 0);
                if (want > 0) left.shrink(want - send(b, outs.get((start + i) % n), ItemHandlerHelper.copyStackWithSize(left, want)));
            }
            rr++;
        }
        for (int i = 0; i < n && !left.isEmpty(); i++) {                 // whole stack: next in turn (ROUND ROBIN) / nearest first (OVERFLOW); also SPLIT's leftovers
            int before = left.getCount();
            left.setCount(send(b, outs.get((start + i) % n), left.copy()));
            if (mode == 1 && left.getCount() < before) { rr = start + i + 1; break; }
        }
        if (left.getCount() != s.getCount()) { markDirty(); sync(); }
        return left;
    }

    /** returns how many did NOT go */
    private int send(TileConveyor b, EnumFacing d, ItemStack s) {
        int n = s.getCount(), rest = push(b, d, s).getCount();
        count[d.getHorizontalIndex()] += n - rest;
        return rest;
    }

    @Override
    public void update() {
        if (world.isRemote || world.getTotalWorldTime() % 10 != (pos.hashCode() & 7)) return;
        boolean h = world.isBlockPowered(pos);
        if (h != held) { held = h; sync(); }
        TileConveyor b = belt();
        if (b == null || held || !b.moving) return;
        EnumFacing f = b.facing();
        for (EnumFacing d : new EnumFacing[]{f.rotateYCCW(), f.rotateY()}) {  // IN sides: pull from the inventory beside the belt
            int i = d.getHorizontalIndex();
            if (role[i] != 1) continue;
            TileEntity t = world.getTileEntity(b.getPos().offset(d));
            if (t == null || t instanceof TileConveyor) continue;
            IItemHandler inv = t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, d.getOpposite());
            if (inv == null) continue;
            for (int slot = 0; slot < inv.getSlots(); slot++) {
                ItemStack got = inv.extractItem(slot, PULL, true);
                if (got.isEmpty() || !filter[i].isEmpty() && !same(filter[i], got)) continue;
                if (!b.accept(got, d, true).isEmpty()) break;                 // no room on the belt right now
                b.accept(inv.extractItem(slot, PULL, false), d, false);
                count[i] += got.getCount(); markDirty(); sync();
                break;
            }
        }
    }

    /** a right-click on a face; returns the action-bar line */
    public String click(EnumFacing side, ItemStack held, boolean sneak) {
        TileConveyor b = belt();
        if (b == null) return "§cNo belt under this tunnel";
        EnumFacing f = b.facing();
        if (side.getAxis() == EnumFacing.Axis.Y || side == f.getOpposite()) {
            if (sneak || side == f.getOpposite()) return status(b);
            mode = (mode + 1) % MODES.length; markDirty(); sync();
            return "§bBelt Tunnel: " + MODES[mode] + " §7- " + new String[]{"an even share to every open output", "whole loads to each output in turn", "straight on first, the sides when it is full"}[mode];
        }
        int i = side.getHorizontalIndex();
        String name = side == f ? "Straight on" : side == f.rotateYCCW() ? "Left opening" : "Right opening";
        if (!held.isEmpty()) {
            filter[i] = ItemHandlerHelper.copyStackWithSize(held, 1); markDirty(); sync();
            return "§b" + name + ": only " + held.getDisplayName();
        }
        if (sneak) { filter[i] = ItemStack.EMPTY; markDirty(); sync(); return "§7" + name + ": filter cleared"; }
        if (side == f) return status(b);
        role[i] = (role[i] + 1) % ROLES.length; markDirty(); sync();
        return "§b" + name + ": " + new String[]{"OUT §7- sorts onto the belt / into the inventory beside it", "IN §7- pulls from the inventory beside it onto the belt", "OFF §7- shut"}[role[i]];
    }

    private String status(TileConveyor b) {
        EnumFacing f = b.facing();
        StringBuilder sb = new StringBuilder("§7Belt Tunnel " + (held ? "§cHELD (redstone)" : "§b" + MODES[mode]) + "§7");
        for (EnumFacing d : new EnumFacing[]{f.rotateYCCW(), f, f.rotateY()}) {
            int i = d.getHorizontalIndex();
            sb.append(" · ").append(d == f ? "ahead" : d == f.rotateYCCW() ? "left" : "right").append(' ')
              .append(d == f ? "OUT" : ROLES[role[i]]).append(connected(b, d) ? "" : " (nothing there)")
              .append(filter[i].isEmpty() ? "" : " [" + filter[i].getDisplayName() + "]").append(' ').append(count[i]);
        }
        return sb.toString();
    }

    public void sync() { IBlockState s = world.getBlockState(pos); world.notifyBlockUpdate(pos, s, s, 2); }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        super.writeToNBT(t);
        for (int i = 0; i < 4; i++) if (!filter[i].isEmpty()) t.setTag("f" + i, filter[i].writeToNBT(new NBTTagCompound()));
        t.setIntArray("role", role); t.setIntArray("count", count);
        t.setInteger("mode", mode); t.setInteger("rr", rr); t.setBoolean("held", held);
        return t;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        super.readFromNBT(t);
        int[] r = t.getIntArray("role"), c = t.getIntArray("count");
        for (int i = 0; i < 4; i++) {
            filter[i] = t.hasKey("f" + i) ? new ItemStack(t.getCompoundTag("f" + i)) : ItemStack.EMPTY;
            if (r.length == 4) role[i] = Math.floorMod(r[i], ROLES.length);
            if (c.length == 4) {
                if (world != null && world.isRemote && c[i] != count[i]) swing[i] = world.getTotalWorldTime();
                count[i] = c[i];
            }
        }
        mode = Math.floorMod(t.getInteger("mode"), MODES.length); rr = t.getInteger("rr"); held = t.getBoolean("held");
    }

    @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(pos.down(), pos.add(1, 1, 1)); }
    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager n, SPacketUpdateTileEntity p) { readFromNBT(p.getNbtCompound()); }
}
