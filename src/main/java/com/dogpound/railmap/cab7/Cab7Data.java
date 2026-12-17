package com.dogpound.railmap.cab7;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.util.Constants;

import java.util.*;

/**
 * Batch 7 A cab equipment: the state each locomotive's cab gear shares (one record per IR locomotive). The seven blocks
 * (master controller, air-brake console, HV traction cabinet, driver display, mode selector, shunting console, fault
 * board) each link to one loco and read / write its record here, so together they work as one cab: the mode selector's
 * mode changes how fast the controller ramps and how hard the brake valve applies, the HV cabinet's isolator decides
 * whether any traction reaches the wheels, and the fault board's injected faults show up on every one of them.
 * Saved with the world; a loco nothing was ever linked to has no record (old saves: nothing changes).
 */
public final class Cab7Data extends WorldSavedData {
    private static final String NAME = "irextras_cab7";

    public static final String[] MODES = {"FREIGHT", "PASSENGER", "HEAVY HAUL", "LOW ADHESION", "ECONOMY"};
    /** per mode: power cap, throttle ramp (fraction / s), service brake rate (bar / s), shunt speed km/h */
    static final double[] CAP = {1.0, 1.0, 1.0, 0.7, 0.75};
    static final double[] RAMP = {0.18, 0.45, 0.10, 0.08, 0.25};
    static final double[] SVC = {0.20, 0.50, 0.15, 0.25, 0.35};
    /** controller positions: 0 OFF, 1 SHUNT, 2..9 notch 1-8, 10 FULL */
    public static final String[] NOTCH = {"OFF", "SHUNT", "1", "2", "3", "4", "5", "6", "7", "8", "FULL"};
    /** automatic brake handle: 0 RELEASE, 1 RUNNING, 2 LAP, 3 SERVICE, 4 EMERGENCY */
    public static final String[] AUTO = {"RELEASE", "RUNNING", "LAP", "SERVICE", "EMERGENCY"};
    /** independent brake handle: 0 RELEASE, 1-4 APPLY */
    public static final String[] IND = {"RELEASE", "APPLY 1", "APPLY 2", "APPLY 3", "FULL"};

    public static final class Unit {
        // ---- traction mode (mode selector)
        public int mode;
        // ---- master controller
        public int notch;                 // NOTCH index
        public long ctlPos;               // the controller block that owns it (0 none)
        public transient double applied;  // throttle the ramp has reached (0..1)
        public transient float wrote = -1;
        public transient double kw, tePct, accel, lastKmh = -1;
        public transient boolean slipCut, tmCut, capped;
        public transient double shuntI;
        /** last tick each block re-claimed this loco (Cab7Sim.CLAIM) */
        public transient long ctlAt = -1000, brakeAt = -1000, shuntAt = -1000;
        public transient boolean ctlWas, shuntWas;
        // ---- air brake (console)
        public int autoH = 2, indH;       // handle positions (LAP, RELEASE by default)
        public boolean cutIn;
        public long brakePos;
        public double er = 5.0, bp = 5.0;
        public transient float wroteBrake = -1, wroteInd = -1;
        public transient boolean dynByUs;
        public transient boolean emgByUs;
        public transient double emgSince, flow;
        public transient long lastAir;
        // ---- HV traction cabinet
        public long hvPos;                // the cabinet linked to this loco (0 none)
        public boolean isolClosed = true, earthed;
        public int tmTrip;                // bit per traction module (1..4 -> bits 0..3)
        public boolean lcTrip;
        public transient boolean lcClosed, hvSeen;
        public transient long hvSeenAt;
        public transient double heat;     // traction module heat (blower-fault model), s at high power
        // ---- injected faults (fault board): bit per Faults.F
        public int inj;
        /** latched effects still standing after the board switch went back to NORMAL (bit per fault) */
        public int latched;
        public final Set<String> acked = new HashSet<>();
        public boolean wspSaved = true, wspHeld;
        // ---- shunting console
        public long shuntPos;
        public boolean penalty;
        public transient long lastDm;
        public transient int shuntDir;
        public transient double shuntKmh;
        public transient boolean dmWarn;
        public transient int carsBefore = -1;
        public transient double gap = -1;
        public final LinkedList<String> log = new LinkedList<>();

        public void note(World w, String s) {
            log.addFirst(com.dogpound.railmap.depot.DepotClock.hhmm(w) + " " + s);
            while (log.size() > 24) log.removeLast();
        }

        NBTTagCompound write() {
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("mode", mode); t.setInteger("notch", notch); t.setLong("ctl", ctlPos);
            t.setInteger("autoH", autoH); t.setInteger("indH", indH); t.setBoolean("cut", cutIn); t.setLong("brk", brakePos);
            t.setDouble("er", er); t.setDouble("bp", bp);
            t.setLong("hv", hvPos); t.setBoolean("isol", isolClosed); t.setBoolean("earth", earthed); t.setInteger("tmTrip", tmTrip); t.setBoolean("lcTrip", lcTrip);
            t.setInteger("inj", inj); t.setInteger("latched", latched); t.setBoolean("wspSaved", wspSaved); t.setBoolean("wspHeld", wspHeld);
            t.setLong("shunt", shuntPos); t.setBoolean("pen", penalty);
            NBTTagList a = new NBTTagList();
            for (String s : acked) a.appendTag(new net.minecraft.nbt.NBTTagString(s));
            t.setTag("acked", a);
            NBTTagList l = new NBTTagList();
            for (String s : log) l.appendTag(new net.minecraft.nbt.NBTTagString(s));
            t.setTag("log", l);
            return t;
        }

        static Unit read(NBTTagCompound t) {
            Unit u = new Unit();
            u.mode = t.getInteger("mode"); u.notch = t.getInteger("notch"); u.ctlPos = t.getLong("ctl");
            u.autoH = t.getInteger("autoH"); u.indH = t.getInteger("indH"); u.cutIn = t.getBoolean("cut"); u.brakePos = t.getLong("brk");
            u.er = t.getDouble("er"); u.bp = t.getDouble("bp");
            u.hvPos = t.getLong("hv"); u.isolClosed = t.getBoolean("isol"); u.earthed = t.getBoolean("earth"); u.tmTrip = t.getInteger("tmTrip"); u.lcTrip = t.getBoolean("lcTrip");
            u.inj = t.getInteger("inj"); u.latched = t.getInteger("latched"); u.wspSaved = t.getBoolean("wspSaved"); u.wspHeld = t.getBoolean("wspHeld");
            u.shuntPos = t.getLong("shunt"); u.penalty = t.getBoolean("pen");
            NBTTagList a = t.getTagList("acked", Constants.NBT.TAG_STRING);
            for (int i = 0; i < a.tagCount(); i++) u.acked.add(a.getStringTagAt(i));
            NBTTagList l = t.getTagList("log", Constants.NBT.TAG_STRING);
            for (int i = 0; i < l.tagCount(); i++) u.log.add(l.getStringTagAt(i));
            return u;
        }

        public boolean injected(Faults.F f) { return (inj & f.bit()) != 0; }
        public boolean active(Faults.F f) { return ((inj | latched) & f.bit()) != 0; }
        public int modulesOk() { int n = 0; for (int i = 0; i < 4; i++) if ((tmTrip & (1 << i)) == 0) n++; return n; }
    }

    final Map<UUID, Unit> units = new HashMap<>();

    public Cab7Data() { super(NAME); }
    public Cab7Data(String n) { super(n); }

    public static Cab7Data get(World w) {
        MapStorage s = w.getPerWorldStorage();
        Cab7Data d = (Cab7Data) s.getOrLoadData(Cab7Data.class, NAME);
        if (d == null) { d = new Cab7Data(); s.setData(NAME, d); }
        return d;
    }

    public Unit of(UUID id) { Unit u = units.computeIfAbsent(id, k -> new Unit()); markDirty(); return u; }
    public Unit peek(UUID id) { return units.get(id); }
    public Map<UUID, Unit> all() { return units; }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        units.clear();
        NBTTagList l = t.getTagList("units", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < l.tagCount(); i++) {
            NBTTagCompound c = l.getCompoundTagAt(i);
            units.put(new UUID(c.getLong("hi"), c.getLong("lo")), Unit.read(c));
        }
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        NBTTagList l = new NBTTagList();
        for (Map.Entry<UUID, Unit> e : units.entrySet()) {
            NBTTagCompound c = e.getValue().write();
            c.setLong("hi", e.getKey().getMostSignificantBits());
            c.setLong("lo", e.getKey().getLeastSignificantBits());
            l.appendTag(c);
        }
        t.setTag("units", l);
        return t;
    }
}
