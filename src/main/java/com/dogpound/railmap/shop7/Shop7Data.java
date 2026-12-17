package com.dogpound.railmap.shop7;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.util.Constants;

import java.util.*;

/**
 * Batch 7 F workshop records (irextras_shop7): each vehicle's bogie alignment state (#72), its vibration readings
 * (#75), and the reliability history the dashboard works from (#80): in-service failures, component removals with
 * their life, and the km each fleet ran per game day. A vehicle nobody has looked at has no entry - it is treated as
 * aligned from the moment it is first seen, so old worlds don't suddenly find their whole fleet out of square.
 */
public final class Shop7Data extends WorldSavedData {
    private static final String NAME = "irextras_shop7";

    /** one vehicle's two bogies: measured state at kmAt (base) - the drift since is added on top (Alignment) */
    public static final class Align {
        public double kmAt;
        public final float[] tram = new float[2], yaw = new float[2];
        public final float[][] h = new float[2][4];
        public final int[][] shims = new int[2][4];
        public long certTick;
        public boolean certPass;
        public int adjustments;

        NBTTagCompound save() {
            NBTTagCompound t = new NBTTagCompound();
            t.setDouble("km", kmAt); t.setLong("cert", certTick); t.setBoolean("pass", certPass); t.setInteger("adj", adjustments);
            for (int b = 0; b < 2; b++) {
                t.setFloat("t" + b, tram[b]); t.setFloat("y" + b, yaw[b]);
                int[] hs = new int[4];
                for (int c = 0; c < 4; c++) hs[c] = Math.round(h[b][c] * 1000);
                t.setIntArray("h" + b, hs);
                t.setIntArray("s" + b, shims[b].clone());
            }
            return t;
        }

        static Align load(NBTTagCompound t) {
            Align a = new Align();
            a.kmAt = t.getDouble("km"); a.certTick = t.getLong("cert"); a.certPass = t.getBoolean("pass"); a.adjustments = t.getInteger("adj");
            for (int b = 0; b < 2; b++) {
                a.tram[b] = t.getFloat("t" + b); a.yaw[b] = t.getFloat("y" + b);
                int[] hs = t.getIntArray("h" + b), ss = t.getIntArray("s" + b);
                for (int c = 0; c < 4; c++) { if (hs.length == 4) a.h[b][c] = hs[c] / 1000f; if (ss.length == 4) a.shims[b][c] = ss[c]; }
            }
            return a;
        }
    }

    /** a saved vibration reading: tick, axlebox, overall mm/s RMS, envelope gE, kmh */
    public static final class Vib {
        public long tick; public int box; public float rms, ge, kmh;
    }

    /** a failure in service (Fleet), or a corrective REPAIR card (counted from FleetData's jobs instead) */
    public static final class Fail {
        public long tick; public UUID unit; public String name = "", def = "", why = "";
    }

    /** a component taken off a vehicle (FleetData.replace) with the km it ran */
    public static final class Removal {
        public long tick; public int kind; public String serial = "", def = ""; public double lifeKm; public int repairs;
    }

    /** a finished depot job card, archived (FleetData keeps only the last 80): turnaround, defects, bad actors */
    public static final class JobRec {
        public int id, kind, part; public long created, started, done; public UUID unit; public String name = "", def = "";
    }

    public final Map<UUID, Align> align = new HashMap<>();
    public final LinkedList<JobRec> jobs = new LinkedList<>();
    final transient Set<Integer> jobIds = new HashSet<>();
    public final Map<UUID, LinkedList<Vib>> vib = new HashMap<>();
    public final LinkedList<Fail> fails = new LinkedList<>();
    public final LinkedList<Removal> removals = new LinkedList<>();
    /** fleet (vehicle definition) -> game day -> km run that day */
    public final Map<String, TreeMap<Integer, Double>> fleetKm = new HashMap<>();
    /** the odometer last seen per unit (not saved: the first look after a restart only sets it) */
    final transient Map<UUID, Double> lastKm = new HashMap<>();

    public Shop7Data() { super(NAME); }
    public Shop7Data(String n) { super(n); }

    public static Shop7Data get(World w) {
        MapStorage s = w.getPerWorldStorage();
        Shop7Data d = (Shop7Data) s.getOrLoadData(Shop7Data.class, NAME);
        if (d == null) { d = new Shop7Data(); s.setData(NAME, d); }
        return d;
    }

    public void addVib(UUID u, Vib v) {
        LinkedList<Vib> l = vib.computeIfAbsent(u, k -> new LinkedList<>());
        l.addFirst(v);
        while (l.size() > 16) l.removeLast();
        markDirty();
    }

    public void addKm(String def, int day, double km) {
        TreeMap<Integer, Double> m = fleetKm.computeIfAbsent(def.isEmpty() ? "?" : def, k -> new TreeMap<>());
        m.merge(day, km, Double::sum);
        while (m.size() > 120) m.pollFirstEntry();
        markDirty();
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        align.clear(); vib.clear(); fails.clear(); removals.clear(); fleetKm.clear(); jobs.clear(); jobIds.clear();
        NBTTagList jl = t.getTagList("jobs", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < jl.tagCount(); i++) {
            NBTTagCompound c = jl.getCompoundTagAt(i);
            JobRec j = new JobRec(); j.id = c.getInteger("i"); j.kind = c.getInteger("k"); j.part = c.getInteger("p"); j.created = c.getLong("c"); j.started = c.getLong("s"); j.done = c.getLong("d");
            j.name = c.getString("n"); j.def = c.getString("f");
            try { j.unit = UUID.fromString(c.getString("u")); } catch (IllegalArgumentException e) { j.unit = new UUID(0, 0); }
            jobs.add(j); jobIds.add(j.id);
        }
        NBTTagCompound a = t.getCompoundTag("align");
        for (String k : a.getKeySet()) try { align.put(UUID.fromString(k), Align.load(a.getCompoundTag(k))); } catch (IllegalArgumentException ignored) { }
        NBTTagCompound v = t.getCompoundTag("vib");
        for (String k : v.getKeySet()) {
            try {
                LinkedList<Vib> l = new LinkedList<>();
                NBTTagList tl = v.getTagList(k, Constants.NBT.TAG_COMPOUND);
                for (int i = 0; i < tl.tagCount(); i++) {
                    NBTTagCompound c = tl.getCompoundTagAt(i);
                    Vib x = new Vib(); x.tick = c.getLong("t"); x.box = c.getInteger("b"); x.rms = c.getFloat("r"); x.ge = c.getFloat("g"); x.kmh = c.getFloat("v");
                    l.add(x);
                }
                vib.put(UUID.fromString(k), l);
            } catch (IllegalArgumentException ignored) { }
        }
        NBTTagList fl = t.getTagList("fails", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < fl.tagCount(); i++) {
            NBTTagCompound c = fl.getCompoundTagAt(i);
            Fail f = new Fail(); f.tick = c.getLong("t"); f.name = c.getString("n"); f.def = c.getString("d"); f.why = c.getString("w");
            try { f.unit = UUID.fromString(c.getString("u")); } catch (IllegalArgumentException e) { f.unit = new UUID(0, 0); }
            fails.add(f);
        }
        NBTTagList rl = t.getTagList("rem", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < rl.tagCount(); i++) {
            NBTTagCompound c = rl.getCompoundTagAt(i);
            Removal r = new Removal(); r.tick = c.getLong("t"); r.kind = c.getInteger("k"); r.serial = c.getString("s"); r.def = c.getString("d"); r.lifeKm = c.getDouble("km"); r.repairs = c.getInteger("r");
            removals.add(r);
        }
        NBTTagCompound km = t.getCompoundTag("km");
        for (String def : km.getKeySet()) {
            TreeMap<Integer, Double> m = new TreeMap<>();
            NBTTagCompound c = km.getCompoundTag(def);
            for (String d : c.getKeySet()) try { m.put(Integer.parseInt(d), c.getDouble(d)); } catch (NumberFormatException ignored) { }
            fleetKm.put(def, m);
        }
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        NBTTagCompound a = new NBTTagCompound();
        for (Map.Entry<UUID, Align> e : align.entrySet()) a.setTag(e.getKey().toString(), e.getValue().save());
        t.setTag("align", a);
        NBTTagCompound v = new NBTTagCompound();
        for (Map.Entry<UUID, LinkedList<Vib>> e : vib.entrySet()) {
            NBTTagList tl = new NBTTagList();
            for (Vib x : e.getValue()) {
                NBTTagCompound c = new NBTTagCompound();
                c.setLong("t", x.tick); c.setInteger("b", x.box); c.setFloat("r", x.rms); c.setFloat("g", x.ge); c.setFloat("v", x.kmh);
                tl.appendTag(c);
            }
            v.setTag(e.getKey().toString(), tl);
        }
        t.setTag("vib", v);
        NBTTagList fl = new NBTTagList();
        for (Fail f : fails) {
            NBTTagCompound c = new NBTTagCompound();
            c.setLong("t", f.tick); c.setString("u", f.unit.toString()); c.setString("n", f.name); c.setString("d", f.def); c.setString("w", f.why);
            fl.appendTag(c);
        }
        t.setTag("fails", fl);
        NBTTagList rl = new NBTTagList();
        for (Removal r : removals) {
            NBTTagCompound c = new NBTTagCompound();
            c.setLong("t", r.tick); c.setInteger("k", r.kind); c.setString("s", r.serial); c.setString("d", r.def); c.setDouble("km", r.lifeKm); c.setInteger("r", r.repairs);
            rl.appendTag(c);
        }
        t.setTag("rem", rl);
        NBTTagCompound km = new NBTTagCompound();
        for (Map.Entry<String, TreeMap<Integer, Double>> e : fleetKm.entrySet()) {
            NBTTagCompound c = new NBTTagCompound();
            for (Map.Entry<Integer, Double> d : e.getValue().entrySet()) c.setDouble(String.valueOf(d.getKey()), d.getValue());
            km.setTag(e.getKey(), c);
        }
        t.setTag("km", km);
        NBTTagList jl = new NBTTagList();
        for (JobRec j : jobs) {
            NBTTagCompound c = new NBTTagCompound();
            c.setInteger("i", j.id); c.setInteger("k", j.kind); c.setInteger("p", j.part); c.setLong("c", j.created); c.setLong("s", j.started); c.setLong("d", j.done);
            c.setString("u", j.unit.toString()); c.setString("n", j.name); c.setString("f", j.def);
            jl.appendTag(c);
        }
        t.setTag("jobs", jl);
        return t;
    }
}
