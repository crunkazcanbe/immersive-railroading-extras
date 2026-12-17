package com.dogpound.railmap.big;

import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.wire.IWiredGear;
import com.dogpound.railmap.wire.WireNet;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;

/** a port of a full-size machine: its master (TileBigPart), the voltage class it is marked with, and whether it is live */
public class TileBigPort extends TileBigPart implements ITickable {
    public String level = "AC480";
    public boolean live;
    /** R3: what the port is - "pwr" Power Inlet, "ctl" 12 V, "gen" a generator / converter AC terminal, "dc" an HVDC pole */
    public String kind = "pwr";

    /** R3: a terminal the plant feeds OUT of (its grid node sits on this block) */
    public boolean terminal() { return kind.equals("gen") || kind.equals("dc"); }

    void initPort(BlockPos master, String level) {
        init(master, new net.minecraft.util.math.AxisAlignedBB[]{FULL});
        this.level = level;
    }

    private boolean control() { return getBlockType() instanceof BlockBigPort b && b.control; }

    /** once a second: lamp on while the port has its supply (12 V DC on the control port, a live net on the inlet) */
    @Override
    public void update() {
        if (world.isRemote || (world.getTotalWorldTime() + pos.hashCode()) % 20 != 0) return;
        boolean was = live;
        live = control() ? WireNet.power(world, pos).state == 1 : terminal() ? terminalLive() : supplied() != null;
        if (live != was) { markDirty(); world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 3); }
    }

    /** the live network touching the inlet's outside, as "480V 3~" (null = none) */
    public String supplied() {
        GridData d = GridData.get(world);
        BlockPos m = master();
        for (EnumFacing f : EnumFacing.values()) {
            BlockPos q = pos.offset(f);
            if (q.equals(m) || world.getTileEntity(q) instanceof TileBigPart) continue;
            if (d.node(q) == null) continue;                                    // any grid block, a plain cable too
            GridData.Net n = d.netAt(q, f.getOpposite());
            if (n != null && n.problem.isEmpty() && n.level != null) return n.level.label;
        }
        return null;
    }

    /** a generator / HVDC terminal is live while its own grid node is energised */
    boolean terminalLive() {
        GridData d = GridData.get(world);
        GridData.Net n = d.node(pos) == null ? null : d.netOf(pos);
        return n != null && n.problem.isEmpty() && n.level != null;
    }

    String describe(boolean control) {
        if (terminal()) {
            GridData.Node nd = GridData.get(world).node(pos);
            GridData.Net n = nd == null ? null : GridData.get(world).netOf(pos);
            String what = kind.equals("dc") ? "HVDC DC pole terminal" : "Generator / converter terminal";
            return (live ? "§a" + what + " LIVE: " + n.level.label : "§c" + what + " dead" + (n != null && !n.problem.isEmpty() ? " (" + n.problem + ")" : ""))
                    + "§7 - marked " + level + ", cable to the switchyard from its plug face" + (nd != null && nd.gcb ? " · breaker CLOSED" : " · breaker open");
        }
        BlockPos m = master();
        TileEntity t = m == null ? null : world.getTileEntity(m);
        String who = t instanceof IWiredGear g ? g.wiredName() : "machine";
        if (control) return (live ? "§a12 V Control Port LIVE" : "§c12 V Control Port DEAD - lay the 12 V DC pair to it") + "§7 - " + who
                + (t instanceof IWiredGear g && g.ctlWire() >= 0 ? ", control colour " + WireNet.name(g.ctlWire()) : ", no control colour landed (Instrument Wire on this port)");
        String s = supplied();
        return (s != null ? "§aPower Inlet LIVE: " + s : "§cPower Inlet DEAD") + "§7 - marked " + level + " for the " + who;
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        super.writeToNBT(t);
        t.setString("lv", level); t.setBoolean("live", live); t.setString("pk", kind);
        return t;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        super.readFromNBT(t);
        if (t.hasKey("lv")) level = t.getString("lv");
        live = t.getBoolean("live");
        if (t.hasKey("pk")) kind = t.getString("pk");
        if (world != null && world.isRemote) world.markBlockRangeForRenderUpdate(pos, pos);
    }
}
