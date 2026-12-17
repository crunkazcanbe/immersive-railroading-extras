package com.dogpound.railmap.room7;

import com.dogpound.railmap.alarm.Recorder;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;

import java.util.*;

/**
 * The control room's saved state (batch 7 B), per dimension: dispatcher territories (#15), the regulator's orders on
 * driverless trains (#12), the traffic priority policy (#18), each train's running lateness, the applied timetable
 * recovery plan (#14) and the shift handover reports (#20).
 */
public final class Room7Data extends WorldSavedData {
    static final String NAME = "irextras_room7";

    // ---- #15 territories ------------------------------------------------------------------------------------------
    public static final class Territory {
        public int id, colour;
        public String name = "";
        public int x1, z1, x2, z2;
        /** the signed-on dispatcher ("" = unstaffed) */
        public String dispatcher = "";
        public final Set<String> permitted = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        public boolean needStaff = true;
        public long since;

        public boolean contains(double x, double z) { return x >= Math.min(x1, x2) && x <= Math.max(x1, x2) + 1 && z >= Math.min(z1, z2) && z <= Math.max(z1, z2) + 1; }
        public int area() { return (Math.abs(x2 - x1) + 1) * (Math.abs(z2 - z1) + 1); }
        public String bounds() { return Math.min(x1, x2) + "," + Math.min(z1, z2) + " to " + Math.max(x1, x2) + "," + Math.max(z1, z2); }
        public boolean mayAct(String who) { return dispatcher.isEmpty() || dispatcher.equalsIgnoreCase(who) || permitted.contains(who); }
    }

    public final List<Territory> territories = new ArrayList<>();
    int nextTerr = 1;

    public Territory territory(int id) { for (Territory t : territories) if (t.id == id) return t; return null; }
    public Territory territoryAt(double x, double z) {
        Territory best = null;
        for (Territory t : territories) if (t.contains(x, z) && (best == null || t.area() < best.area())) best = t;   // nested: the smaller one wins
        return best;
    }

    public Territory newTerritory(String name, int x1, int z1, int x2, int z2) {
        Territory t = new Territory();
        t.id = nextTerr++;
        t.name = name;
        t.x1 = x1; t.z1 = z1; t.x2 = x2; t.z2 = z2;
        t.colour = new int[]{0x3A7BD5, 0xD5763A, 0x3AD57B, 0xC23AD5, 0xD5C23A, 0x3AC9D5, 0xD53A5E, 0x8A8A8A}[(t.id - 1) % 8];
        territories.add(t);
        markDirty();
        return t;
    }

    // ---- #12 regulation ---------------------------------------------------------------------------------------------
    /** train -> who ordered it */
    public final Map<UUID, String> held = new HashMap<>(), regulated = new HashMap<>(), shortTurn = new HashMap<>(), cancelled = new HashMap<>();
    /** train -> TrafficClass ordinal, set at the regulation desk (absent = worked out from the train) */
    public final Map<UUID, Integer> classOverride = new HashMap<>();
    public int headwayS = 180, marginPct = 10;
    public boolean overtake = true;

    // ---- #18 traffic priority policy --------------------------------------------------------------------------------
    /** priority level 1..5 per TrafficClass (EMERGENCY, PASSENGER, MAIL, PERISHABLES, FREIGHT); staged on the knobs, active after APPLY */
    public final int[] staged = {5, 4, 3, 3, 1}, active = {5, 4, 3, 3, 1};
    /** 0 OFF, 1 STRICT, 2 WEIGHTED (lateness lifts a train), 3 TIME OF DAY (peaks: passenger first, night: freight first) */
    public int stagedMode, activeMode;
    public String policyBy = "";
    public long policyAt;
    public int priorityHolds;

    // ---- lateness ---------------------------------------------------------------------------------------------------
    /** train -> seconds late, from its booked run and dwell times */
    public final Map<UUID, Integer> late = new HashMap<>();

    // ---- #14 applied recovery plan ----------------------------------------------------------------------------------
    public static final class ConnHold {
        public UUID train, feeder;
        public long station, until, created;
    }

    public final Set<UUID> recovering = new HashSet<>();
    public final List<ConnHold> conn = new ArrayList<>();
    public long planAt, planUntil;
    public String planBy = "";
    public int planMargin, planKept, planMissed;

    public boolean planLive(long now) { return planUntil > now && (!recovering.isEmpty() || !conn.isEmpty()); }

    // ---- #20 handover -----------------------------------------------------------------------------------------------
    public static final String[] SECTIONS = {"FAULTS", "HELD TRAINS", "PERMITS", "DISABLED GEAR", "INCIDENTS"};

    public static final class Report {
        public int id, terr;
        public String from = "", accepted = "", note = "";
        public long at, acceptedAt;
        public boolean withdrawn;
        public final List<List<String>> sections = new ArrayList<>();
        /** who has read which sections (bit per section) */
        public final Map<String, Integer> viewed = new HashMap<>();

        public boolean pending() { return !withdrawn && accepted.isEmpty(); }
        public boolean readAll(String who) { return Integer.bitCount(viewed.getOrDefault(who.toLowerCase(Locale.ROOT), 0)) >= SECTIONS.length; }
        public void read(String who, int section) { viewed.merge(who.toLowerCase(Locale.ROOT), 1 << section, (a, b) -> a | b); }
    }

    public final List<Report> reports = new ArrayList<>();
    int nextReport = 1;

    public Report report(int id) { for (Report r : reports) if (r.id == id) return r; return null; }
    public Report pendingFor(int terr) { for (Report r : reports) if (r.terr == terr && r.pending()) return r; return null; }

    // ---- control room log -------------------------------------------------------------------------------------------
    public final Deque<String> log = new ArrayDeque<>();

    public void log(World w, String s, boolean record) {
        log.addFirst(Recorder.clock(w, w.getTotalWorldTime()) + " " + s);
        while (log.size() > 60) log.removeLast();
        if (record) Recorder.event(w, s);
        markDirty();
    }

    // ---- storage ----------------------------------------------------------------------------------------------------
    public Room7Data() { super(NAME); }
    public Room7Data(String n) { super(n); }

    public static Room7Data get(World w) {
        MapStorage st = w.getPerWorldStorage();
        Room7Data d = (Room7Data) st.getOrLoadData(Room7Data.class, NAME);
        if (d == null) { d = new Room7Data(); st.setData(NAME, d); }
        return d;
    }

    private static NBTTagCompound map(Map<UUID, String> m) { NBTTagCompound t = new NBTTagCompound(); for (Map.Entry<UUID, String> e : m.entrySet()) t.setString(e.getKey().toString(), e.getValue()); return t; }
    private static void map(NBTTagCompound t, Map<UUID, String> m) { m.clear(); for (String k : t.getKeySet()) try { m.put(UUID.fromString(k), t.getString(k)); } catch (IllegalArgumentException ignored) {} }
    private static NBTTagList strs(Collection<String> c) { NBTTagList l = new NBTTagList(); for (String s : c) l.appendTag(new NBTTagString(s)); return l; }
    private static List<String> strs(NBTTagList l) { List<String> o = new ArrayList<>(); for (int i = 0; i < l.tagCount(); i++) o.add(l.getStringTagAt(i)); return o; }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        NBTTagList tl = new NBTTagList();
        for (Territory x : territories) {
            NBTTagCompound c = new NBTTagCompound();
            c.setInteger("id", x.id); c.setInteger("col", x.colour); c.setString("name", x.name);
            c.setIntArray("box", new int[]{x.x1, x.z1, x.x2, x.z2});
            c.setString("disp", x.dispatcher); c.setTag("perm", strs(x.permitted)); c.setBoolean("staff", x.needStaff); c.setLong("since", x.since);
            tl.appendTag(c);
        }
        t.setTag("terr", tl); t.setInteger("nextTerr", nextTerr);
        t.setTag("held", map(held)); t.setTag("reg", map(regulated)); t.setTag("st", map(shortTurn)); t.setTag("canc", map(cancelled));
        NBTTagCompound co = new NBTTagCompound();
        for (Map.Entry<UUID, Integer> e : classOverride.entrySet()) co.setInteger(e.getKey().toString(), e.getValue());
        t.setTag("cls", co);
        NBTTagCompound lt = new NBTTagCompound();
        for (Map.Entry<UUID, Integer> e : late.entrySet()) lt.setInteger(e.getKey().toString(), e.getValue());
        t.setTag("late", lt);
        t.setInteger("hw", headwayS); t.setInteger("margin", marginPct); t.setBoolean("ovt", overtake);
        t.setIntArray("pStaged", staged); t.setIntArray("pActive", active); t.setInteger("pSm", stagedMode); t.setInteger("pAm", activeMode);
        t.setString("pBy", policyBy); t.setLong("pAt", policyAt); t.setInteger("pHolds", priorityHolds);
        t.setTag("rec", strs(recovering.stream().map(UUID::toString).collect(java.util.stream.Collectors.toList())));
        NBTTagList cl = new NBTTagList();
        for (ConnHold h : conn) {
            NBTTagCompound c = new NBTTagCompound();
            c.setString("t", h.train.toString()); c.setString("f", h.feeder.toString()); c.setLong("s", h.station); c.setLong("u", h.until); c.setLong("c", h.created);
            cl.appendTag(c);
        }
        t.setTag("conn", cl);
        t.setLong("planAt", planAt); t.setLong("planUntil", planUntil); t.setString("planBy", planBy); t.setInteger("planM", planMargin); t.setInteger("planK", planKept); t.setInteger("planX", planMissed);
        NBTTagList rl = new NBTTagList();
        for (Report r : reports) {
            NBTTagCompound c = new NBTTagCompound();
            c.setInteger("id", r.id); c.setInteger("terr", r.terr); c.setString("from", r.from); c.setString("acc", r.accepted); c.setString("note", r.note);
            c.setLong("at", r.at); c.setLong("accAt", r.acceptedAt); c.setBoolean("wd", r.withdrawn);
            for (int i = 0; i < r.sections.size(); i++) c.setTag("s" + i, strs(r.sections.get(i)));
            NBTTagCompound v = new NBTTagCompound();
            for (Map.Entry<String, Integer> e : r.viewed.entrySet()) v.setInteger(e.getKey(), e.getValue());
            c.setTag("viewed", v);
            rl.appendTag(c);
        }
        t.setTag("reports", rl); t.setInteger("nextRep", nextReport);
        t.setTag("log", strs(log));
        return t;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        territories.clear();
        NBTTagList tl = t.getTagList("terr", 10);
        for (int i = 0; i < tl.tagCount(); i++) {
            NBTTagCompound c = tl.getCompoundTagAt(i);
            Territory x = new Territory();
            x.id = c.getInteger("id"); x.colour = c.getInteger("col"); x.name = c.getString("name");
            int[] b = c.getIntArray("box");
            if (b.length == 4) { x.x1 = b[0]; x.z1 = b[1]; x.x2 = b[2]; x.z2 = b[3]; }
            x.dispatcher = c.getString("disp"); x.permitted.addAll(strs(c.getTagList("perm", 8))); x.needStaff = !c.hasKey("staff") || c.getBoolean("staff"); x.since = c.getLong("since");
            territories.add(x);
        }
        nextTerr = Math.max(1, t.getInteger("nextTerr"));
        map(t.getCompoundTag("held"), held); map(t.getCompoundTag("reg"), regulated); map(t.getCompoundTag("st"), shortTurn); map(t.getCompoundTag("canc"), cancelled);
        classOverride.clear();
        NBTTagCompound co = t.getCompoundTag("cls");
        for (String k : co.getKeySet()) try { classOverride.put(UUID.fromString(k), co.getInteger(k)); } catch (IllegalArgumentException ignored) {}
        late.clear();
        NBTTagCompound lt = t.getCompoundTag("late");
        for (String k : lt.getKeySet()) try { late.put(UUID.fromString(k), lt.getInteger(k)); } catch (IllegalArgumentException ignored) {}
        if (t.hasKey("hw")) { headwayS = t.getInteger("hw"); marginPct = t.getInteger("margin"); overtake = t.getBoolean("ovt"); }
        int[] a = t.getIntArray("pStaged"), b = t.getIntArray("pActive");
        if (a.length == 5) System.arraycopy(a, 0, staged, 0, 5);
        if (b.length == 5) System.arraycopy(b, 0, active, 0, 5);
        stagedMode = t.getInteger("pSm"); activeMode = t.getInteger("pAm"); policyBy = t.getString("pBy"); policyAt = t.getLong("pAt"); priorityHolds = t.getInteger("pHolds");
        recovering.clear();
        for (String s : strs(t.getTagList("rec", 8))) try { recovering.add(UUID.fromString(s)); } catch (IllegalArgumentException ignored) {}
        conn.clear();
        NBTTagList cl = t.getTagList("conn", 10);
        for (int i = 0; i < cl.tagCount(); i++) {
            NBTTagCompound c = cl.getCompoundTagAt(i);
            try {
                ConnHold h = new ConnHold();
                h.train = UUID.fromString(c.getString("t")); h.feeder = UUID.fromString(c.getString("f")); h.station = c.getLong("s"); h.until = c.getLong("u"); h.created = c.getLong("c");
                conn.add(h);
            } catch (IllegalArgumentException ignored) {}
        }
        planAt = t.getLong("planAt"); planUntil = t.getLong("planUntil"); planBy = t.getString("planBy"); planMargin = t.getInteger("planM"); planKept = t.getInteger("planK"); planMissed = t.getInteger("planX");
        reports.clear();
        NBTTagList rl = t.getTagList("reports", 10);
        for (int i = 0; i < rl.tagCount(); i++) {
            NBTTagCompound c = rl.getCompoundTagAt(i);
            Report r = new Report();
            r.id = c.getInteger("id"); r.terr = c.getInteger("terr"); r.from = c.getString("from"); r.accepted = c.getString("acc"); r.note = c.getString("note");
            r.at = c.getLong("at"); r.acceptedAt = c.getLong("accAt"); r.withdrawn = c.getBoolean("wd");
            for (int s = 0; s < SECTIONS.length; s++) r.sections.add(strs(c.getTagList("s" + s, 8)));
            NBTTagCompound v = c.getCompoundTag("viewed");
            for (String k : v.getKeySet()) r.viewed.put(k, v.getInteger(k));
            reports.add(r);
        }
        nextReport = Math.max(1, t.getInteger("nextRep"));
        log.clear();
        log.addAll(strs(t.getTagList("log", 8)));
    }
}
