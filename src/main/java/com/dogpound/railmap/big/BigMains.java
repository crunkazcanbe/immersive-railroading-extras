package com.dogpound.railmap.big;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.depot.Mains;
import com.dogpound.railmap.wire.Terminal;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

/**
 * Mains for a machine that never needed any as a compact block but does at full size (loco workshop, industries):
 * while the block is not formed it is always ok (old worlds unchanged); formed, it needs a 120-480 V AC grid cable
 * touching the master block like the depot machines (depot.Mains: over 690 V burns the 12 V terminal out - the usual
 * screwdriver repair), and a lost supply is a standing POWER alarm until it comes back.
 */
public final class BigMains {
    public final Mains mains = new Mains();
    private boolean alarmed;

    public boolean formed(TileEntity t) { return t.getWorld() != null && BlockBigMachine.formed(t.getWorld().getBlockState(t.getPos())); }

    /** every tick (Mains looks once a second); load = FE drawn while running. True when the state changed. */
    public boolean tick(TileEntity t, Terminal term, String name, long load) {
        if (t.getWorld() == null || t.getWorld().isRemote || !formed(t)) return false;
        boolean ch = mains.tick(t.getWorld(), t.getPos(), term, name, load);
        if (ch) {
            String key = "bigmains:" + t.getPos().toLong();
            if (!mains.ok() && !alarmed) { AlarmManager.get(t.getWorld()).raise(t.getWorld(), key, AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, name + ": " + mains.what, t.getPos(), true); alarmed = true; }
            else if (mains.ok() && alarmed) { AlarmManager.get(t.getWorld()).clear(key); alarmed = false; }
        }
        return ch;
    }

    /** a compact block needs none */
    public boolean ok(TileEntity t) { return !formed(t) || mains.ok(); }
    public String what(TileEntity t) { return formed(t) ? mains.what : "mains not needed (compact)"; }

    public void write(NBTTagCompound t) { mains.write(t); }
    public void read(NBTTagCompound t) { mains.read(t); }
}
