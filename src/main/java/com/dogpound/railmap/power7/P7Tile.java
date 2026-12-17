package com.dogpound.railmap.power7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Batch 7 D shared base: InfraTile (working model controls, 12 V terminal on the WIRED page, real mains Supply that
 * burns out on overvoltage) + the batch-6 device screen (PacketOps6.Screen / GuiOps6Screen) + an event log, standing
 * alarms raised once on the way in and cleared on the way out, and a recorder line for everything that matters.
 */
public abstract class P7Tile extends InfraTile implements PacketOps6.Screen {
    protected final Deque<String> log = new ArrayDeque<>();

    protected P7Tile(Supply mains) { super(mains); }

    protected String at() { return pos.getX() + "," + pos.getY() + "," + pos.getZ(); }

    protected void note(String s) {
        log.addFirst(com.dogpound.railmap.depot.DepotClock.hhmm(world) + " " + s);
        while (log.size() > 40) log.removeLast();
    }

    /** a log line that also goes on the train-graph recorder */
    protected void event(String s) { note(s); Recorder.event(world, wiredName() + ": " + s); }

    static boolean active(net.minecraft.world.World w, String key) {
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) if (a.key.equals(key) && a.active) return true;
        return false;
    }

    /** standing alarm: raised once when it comes in, cleared when it goes; true = it just came in */
    protected boolean standing(String key, boolean on, AlarmManager.Cat cat, AlarmManager.Sev sev, String text) {
        String k = "p7:" + pos.toLong() + ":" + key;
        boolean was = active(world, k);
        if (on && !was) { AlarmManager.get(world).raise(world, k, cat, sev, text, pos, true); note("ALARM " + text); return true; }
        if (!on && was) AlarmManager.get(world).clear(k);
        return false;
    }

    /** a momentary alarm (a trip): waits for ACK on the console */
    protected void trip(String key, AlarmManager.Cat cat, AlarmManager.Sev sev, String text) {
        AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":" + key, cat, sev, text, pos, false);
        event("TRIP " + text);
    }

    /** a grid machine touching this block (null = none) */
    protected TileGrid touching(com.dogpound.railmap.grid.GridKind k) {
        for (EnumFacing f : EnumFacing.values()) {
            BlockPos q = pos.offset(f);
            if (world.isBlockLoaded(q) && world.getTileEntity(q) instanceof TileGrid g && (k == null || g.kind() == k)) return g;
        }
        return null;
    }

    /** put a real load on the grid the solve sees (generator droop, voltage drop): the Supply's touching node */
    protected void postLoad(double watts) {
        if (mains == null || mains.at == null || watts <= 0) return;
        GridData.Node n = GridData.get(world).node(mains.at);
        if (n != null) n.extW += watts;
    }

    /** the supply's live voltage and frequency (per unit) */
    protected double vPu() {
        if (mains == null || mains.net == null || !mains.ok) return 0;
        GridData.Node n = mains.at == null ? null : GridData.get(world).node(mains.at);
        return n != null && n.pu > 0 ? n.pu : mains.net.puSource * mains.net.volt;
    }
    protected double hzPu() { return mains == null || mains.net == null || !mains.ok ? 0 : mains.net.hzPu; }

    protected String lockedOut(EntityPlayer p) { return !powered() ? "§cNo 12 V control power" : !live() ? "§cNo supply: " + mains.what : null; }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) { return com.dogpound.railmap.controls.IControlled.operate(this, a, p); }

    protected void logPage(com.dogpound.railmap.ops6.Scr s) {
        for (String l : log) s.line("§7" + l);
        if (log.isEmpty()) s.line("§8(no events yet)");
    }
}
