package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.infra.Supply;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * Shared base of the batch 7 E factory-automation gear: InfraTile's working controls + 12 V terminal + a real
 * 120 / 240 V AC supply from the grid (the screens, the I/O racks and the PCs run on it). With no 12 V or no mains,
 * screens, lamps and gauges go dark and pushes are refused; keys, selectors and mushrooms (k_ / s_ / m_) stay put.
 * A SCREEN push opens the device's paged GUI (GuiDcs7).
 */
public abstract class DcsTile extends InfraTile implements PacketDcs7.Screen {
    protected final Deque<String> log = new ArrayDeque<>();

    protected DcsTile() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }
    /** batch 7 H: gear with a different mains (480 V 3φ drives) */
    protected DcsTile(Supply s) { super(s); }

    /** watts drawn while live (monitors, PCs, I/O racks) */
    protected abstract double watts();
    /** once a second after the mains tick */
    protected abstract void second();
    /** a powered push (null = default behaviour) */
    protected abstract String push(String id, EntityPlayer p);

    @Override
    protected void serverTick() {
        if (age % 20 != (int) (pos.toLong() & 15)) { fast(); return; }
        mainsTick(powered() ? watts() : 0);
        put("pwr", powered()); put("sup", mains.ok);
        second();
        fast();
    }

    /** every tick (cheap things only) */
    protected void fast() {}

    @Override
    public int controlValue(String id) {
        if (id.startsWith("k_") || id.startsWith("s_") || id.startsWith("m_")) return ctl.get(id);
        if (id.equals("pwr")) return powered() ? 1 : 0;
        if (id.equals("sup")) return live() ? 1 : 0;
        if (!live()) return 0;
        return super.controlValue(id);
    }

    @Override public String ptext(String key) {
        if (live()) return super.ptext(key);
        String f = term.fail != null ? term.faultScreen(ctl.texts, key) : null;          // a failed part: its code on the screen
        return f == null ? "" : term.glitch(f, world);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.startsWith("k_") || id.startsWith("s_") || id.startsWith("m_")) return mechanical(id, p);
        if (!powered()) return "§cDead - no 12 V";
        if (!live()) return "§cNo mains (" + mains.what + ")";
        if (id.equals("screen")) { PacketDcs7.open(p, this, 0); return ""; }
        if (id.equals("ack")) { ackAll(p); return "§7Alarms acknowledged"; }
        return push(id, p);
    }

    /** a key / selector / mushroom (works dead): null = it just turns / latches */
    protected String mechanical(String id, EntityPlayer p) { return null; }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (!live()) return "§cThe screen is dark (" + (powered() ? mains.what : "no 12 V") + ")";
        if (a.startsWith("alt:")) a = a.substring(4);
        if (layout().control(a) != null) return com.dogpound.railmap.controls.IControlled.operate(this, a, p);
        String r = controlPress(a, p);                                               // a soft key that only exists on the screen
        controlsChanged();
        return r;
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------
    protected String tag() { return pos.getX() + "," + pos.getY() + "," + pos.getZ(); }

    protected void note(String s) {
        log.addFirst(com.dogpound.railmap.alarm.Recorder.clock(world, world.getTotalWorldTime()) + " " + s);
        while (log.size() > 40) log.removeLast();
    }

    protected void event(String s) { note(s); Recorder.event(world, wiredName() + ": " + s); }

    protected String akey(String k) { return "dcs7:" + pos.toLong() + ":" + k; }

    static boolean active(World w, String key) {
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) if (a.key.equals(key) && a.active) return true;
        return false;
    }

    /** a standing alarm raised once on the way in, cleared on the way out; true when it just came in */
    protected boolean alarm(String k, boolean on, AlarmManager.Cat cat, AlarmManager.Sev sev, String text) {
        String key = akey(k);
        boolean was = active(world, key);
        if (on && !was) { AlarmManager.get(world).raise(world, key, cat, sev, text, pos, true); note("ALM " + text); return true; }
        if (!on && was) { AlarmManager.get(world).clear(key); note("RTN " + k); }
        return false;
    }

    protected void ackAll(EntityPlayer p) {
        String pre = "dcs7:" + pos.toLong();
        for (AlarmManager.Alarm a : AlarmManager.get(world).all()) if (a.key.startsWith(pre) && !a.acked) AlarmManager.get(world).ack(a.id, who(p));
    }

    @Override public void invalidate() { super.invalidate(); if (world != null && !world.isRemote) clearAlarms(); }
    protected void clearAlarms() {
        String pre = "dcs7:" + pos.toLong();
        for (AlarmManager.Alarm a : new ArrayList<>(AlarmManager.get(world).all())) if (a.key.startsWith(pre)) AlarmManager.get(world).clear(a.key);
    }

    /** every commissioned factory plant within r blocks, nearest first */
    public static List<TileMachine> plants(World w, BlockPos at, int r) {
        List<TileMachine> l = new ArrayList<>();
        double r2 = (double) r * r;
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
            if (t instanceof TileMachine m && !t.isInvalid() && m.formed() && m.type() != null && t.getPos().distanceSq(at) <= r2) l.add(m);
        l.sort(Comparator.comparingDouble(m -> m.getPos().distanceSq(at)));
        return l;
    }

    public static TileMachine plant(World w, long p) {
        BlockPos b = BlockPos.fromLong(p);
        return w.isBlockLoaded(b) && w.getTileEntity(b) instanceof TileMachine m && m.formed() ? m : null;
    }

    /** short tag of a plant for screens: "BLAST FCE 12,64" */
    public static String name(TileMachine m) {
        String l = m.type().label.toUpperCase(Locale.ROOT).replace("FURNACE", "FCE").replace("ROBOTIC ", "").replace("PLANT", "PLT");
        return (l.length() > 16 ? l.substring(0, 16) : l) + " " + m.getPos().getX() + "," + m.getPos().getZ();
    }

    public static String state(TileMachine m) {
        if (m.burnt) return "BURNT";
        if (m.dcsEstop()) return "E-STOP";
        String f = m.planFault();
        if (!f.isEmpty() && !f.startsWith("no power")) return "FAULT";
        return m.planRunning() ? "RUN" : "STOP";
    }

    public static int stateColour(TileMachine m) {
        switch (state(m)) {
            case "RUN": return Pg.GREEN;
            case "STOP": return Pg.GREY;
            case "FAULT": return Pg.AMBER;
            default: return Pg.RED;
        }
    }

    /** a small ring buffer of one-second samples for a trend pen */
    public static final class Trend {
        final float[] buf;
        int n, head;
        public Trend(int size) { buf = new float[size]; }
        public void add(float v) { buf[head] = v; head = (head + 1) % buf.length; n = Math.min(buf.length, n + 1); }
        public float[] get() { float[] o = new float[n]; for (int i = 0; i < n; i++) o[i] = buf[(head - n + i + buf.length) % buf.length]; return o; }
        public float last() { return n == 0 ? Float.NaN : buf[(head - 1 + buf.length) % buf.length]; }
        public void clear() { n = 0; head = 0; }
    }

    /** the selectors of a plant's own panel: id, label, positions (what a recipe or a sequence step can set) */
    public static List<com.dogpound.railmap.grid.Panel.C> params(MachineType t) {
        List<com.dogpound.railmap.grid.Panel.C> l = new ArrayList<>();
        for (com.dogpound.railmap.grid.Panel.C c : t.panel().cs)
            if (c.t == com.dogpound.railmap.grid.Panel.T.SELECTOR && c.positions != null && c.positions.length > 1 && !c.id.equals("hoa")) l.add(c);
        return l;
    }

    protected static String f0(double v) { return String.format(Locale.ROOT, "%.0f", v); }
    protected static String f2(double v) { return String.format(Locale.ROOT, "%.2f", v); }
}
