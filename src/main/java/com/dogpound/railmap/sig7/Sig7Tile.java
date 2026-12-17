package com.dogpound.railmap.sig7;

import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.newrail6.NR6Tile;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.Arrays;

/**
 * Base of the batch 7 C signalling gear: NR6Tile's working controls, 12 V terminal, 120 / 240 V AC supply, paged screen,
 * event log, standing alarms and signal holds (NR6Ticker.holds picks every NR6Tile up), plus wrench-linked slots.
 */
public abstract class Sig7Tile extends NR6Tile {
    /** linked positions (signal masts or switches), 0 = empty */
    protected final long[] slot;
    /** the slot the detail page / buttons work on */
    protected int sel;

    protected Sig7Tile(int slots) {
        super(new Supply(Elec.Level.AC120, Elec.Level.AC240));
        slot = new long[slots];
    }

    /** 12 V and its mains supply: the gear works */
    protected boolean on() { return live(); }

    /** link a signal mast to slot i (the same mast again unlinks it) */
    protected String linkSignal(int i, BlockPos pick) {
        if (!(world.getTileEntity(pick) instanceof TileSignalMast m)) return "§7Pick a signal mast with the Signal Wrench (right-click the mast), then click the slot";
        if (pick.distanceSq(pos) > 256 * 256) return "§cThat signal is over 256 blocks away";
        if (slot[i] == pick.toLong()) { slot[i] = 0; changedSlots(); event("SLOT " + (i + 1) + " UNLINKED"); return "§e" + m.wiredName() + " unlinked from slot " + (i + 1); }
        for (int k = 0; k < slot.length; k++) if (slot[k] == pick.toLong()) slot[k] = 0;
        slot[i] = pick.toLong();
        sel = i;
        changedSlots();
        event("SLOT " + (i + 1) + " LINKED " + Sig7.xz(pick));
        return "§a" + m.wiredName() + " linked to slot " + (i + 1);
    }

    /** link a switch (picked track) to slot i */
    protected String linkSwitch(int i, BlockPos pick) {
        BlockPos sp = Sig7.switchPos(world, pick);
        if (sp == null) return "§7Pick a switch (right-click its track with the Signal Wrench), then click the slot";
        if (sp.distanceSq(pos) > 256 * 256) return "§cThose points are over 256 blocks away";
        if (slot[i] == sp.toLong()) { slot[i] = 0; changedSlots(); event("SLOT " + (i + 1) + " UNLINKED"); return "§eSwitch unlinked from slot " + (i + 1); }
        for (int k = 0; k < slot.length; k++) if (slot[k] == sp.toLong()) slot[k] = 0;
        slot[i] = sp.toLong();
        sel = i;
        changedSlots();
        event("SLOT " + (i + 1) + " LINKED PTS " + Sig7.xz(sp));
        return "§aSwitch at " + Sig7.xz(sp) + " linked to slot " + (i + 1);
    }

    protected void changedSlots() { markDirty(); }

    protected int linked() { int n = 0; for (long l : slot) if (l != 0) n++; return n; }

    @Override
    protected final void storeMore(NBTTagCompound t) {
        net.minecraft.nbt.NBTTagList l = new net.minecraft.nbt.NBTTagList();
        for (long v : slot) l.appendTag(new net.minecraft.nbt.NBTTagLong(v));
        t.setTag("s7slots", l);
        t.setInteger("s7sel", sel);
        save7(t);
    }

    @Override
    protected final void restoreMore(NBTTagCompound t) {
        Arrays.fill(slot, 0);
        net.minecraft.nbt.NBTTagList l = t.getTagList("s7slots", 4);
        for (int i = 0; i < Math.min(l.tagCount(), slot.length); i++) slot[i] = ((net.minecraft.nbt.NBTTagLong) l.get(i)).getLong();
        sel = Math.max(0, Math.min(slot.length - 1, t.getInteger("s7sel")));
        load7(t);
    }

    protected void save7(NBTTagCompound t) {}
    protected void load7(NBTTagCompound t) {}
}
