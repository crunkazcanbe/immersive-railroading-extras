package com.dogpound.railmap.final9;

import cam72cam.immersiverailroading.library.Gauge;
import cam72cam.immersiverailroading.registry.CarPassengerDefinition;
import cam72cam.immersiverailroading.registry.DefinitionManager;
import cam72cam.immersiverailroading.registry.EntityRollingStockDefinition;
import cam72cam.immersiverailroading.registry.LocomotiveDefinition;
import cam72cam.immersiverailroading.registry.LocomotiveDieselDefinition;
import cam72cam.immersiverailroading.registry.LocomotiveSteamDefinition;
import com.dogpound.railmap.RailMap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Batch 9 #10 world data: the vehicle build JOBS that travel Final Assembly Hall -> Static Test Bay -> Test Track, and the
 * register of CERTIFICATES of fitness. A job is an NBT compound (so a new field never breaks an old save):
 * no, def, gauge, name, kind, t, stage, steps{id:1}, defects[{code,text,found,station}], st{test:"PASS|value"},
 * dy{test:"PASS|value"}, cert, uuid. The vehicle item carries {irxF9:{job:n}} so the next shop knows which job it is.
 */
public class F9Data extends WorldSavedData {
    public static final String NAME = RailMap.MODID + "_final9";
    public static final String TAG = "irxF9";
    public static final String[] STAGES = {"ASSEMBLY", "STATIC", "DYNAMIC", "CERTIFIED"};

    public int seq, certSeq;
    public final List<NBTTagCompound> jobs = new ArrayList<>();
    public final List<NBTTagCompound> certs = new ArrayList<>();

    public F9Data() { super(NAME); }
    public F9Data(String n) { super(n); }

    public static F9Data get(World w) {
        MapStorage s = w.getPerWorldStorage();
        F9Data d = (F9Data) s.getOrLoadData(F9Data.class, NAME);
        if (d == null) { d = new F9Data(); s.setData(NAME, d); }
        return d;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        seq = t.getInteger("seq"); certSeq = t.getInteger("certSeq");
        jobs.clear(); certs.clear();
        NBTTagList j = t.getTagList("jobs", 10), c = t.getTagList("certs", 10);
        for (int i = 0; i < j.tagCount(); i++) jobs.add(j.getCompoundTagAt(i));
        for (int i = 0; i < c.tagCount(); i++) certs.add(c.getCompoundTagAt(i));
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        t.setInteger("seq", seq); t.setInteger("certSeq", certSeq);
        NBTTagList j = new NBTTagList(), c = new NBTTagList();
        for (NBTTagCompound x : jobs) j.appendTag(x);
        for (NBTTagCompound x : certs) c.appendTag(x);
        t.setTag("jobs", j); t.setTag("certs", c);
        return t;
    }

    // ---- jobs --------------------------------------------------------------------------------------------------------
    public NBTTagCompound job(int no) { for (NBTTagCompound j : jobs) if (j.getInteger("no") == no) return j; return null; }

    /** a new job for this IR vehicle definition */
    public NBTTagCompound open(EntityRollingStockDefinition d, Gauge g) {
        NBTTagCompound j = new NBTTagCompound();
        j.setInteger("no", ++seq);
        j.setString("def", d.defID);
        j.setDouble("gauge", g.value());
        j.setString("name", d.name());
        j.setString("kind", kind(d));
        j.setDouble("t", tonnes(d, g));
        j.setString("stage", "ASSEMBLY");
        jobs.add(j);
        while (jobs.size() > 80) { int k = 0; for (int i = 0; i < jobs.size(); i++) if (jobs.get(i).getString("stage").equals("CERTIFIED")) { k = i; break; } jobs.remove(k); }
        markDirty();
        return j;
    }

    /** the oldest job waiting at this stage for this vehicle definition (null = none) */
    public NBTTagCompound waiting(String stage, String defId) {
        for (NBTTagCompound j : jobs) if (j.getString("stage").equals(stage) && (defId == null || j.getString("def").equals(defId))) return j;
        return null;
    }

    public String certify(NBTTagCompound j, String vehicle, String uuid, String by, long time) {
        String no = String.format(Locale.ROOT, "C9-%04d", ++certSeq);
        NBTTagCompound c = new NBTTagCompound();
        c.setString("no", no); c.setString("vehicle", vehicle); c.setString("uuid", uuid); c.setString("by", by); c.setLong("time", time);
        if (j != null) { c.setInteger("job", j.getInteger("no")); c.setTag("st", j.getCompoundTag("st").copy()); c.setTag("dy", j.getCompoundTag("dy").copy()); j.setString("stage", "CERTIFIED"); j.setString("cert", no); j.setString("uuid", uuid); }
        certs.add(0, c);
        while (certs.size() > 60) certs.remove(certs.size() - 1);
        markDirty();
        return no;
    }

    public static int jobOf(ItemStack s) { return s.hasTagCompound() && s.getTagCompound().hasKey(TAG) ? s.getTagCompound().getCompoundTag(TAG).getInteger("job") : 0; }
    public static void tagJob(ItemStack s, int no) {
        if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound());
        NBTTagCompound t = new NBTTagCompound(); t.setInteger("job", no);
        s.getTagCompound().setTag(TAG, t);
    }

    // ---- defects -----------------------------------------------------------------------------------------------------
    public static void defect(NBTTagCompound j, String code, String text, String station, boolean found) {
        NBTTagList l = j.getTagList("defects", 10);
        NBTTagCompound d = new NBTTagCompound();
        d.setString("code", code); d.setString("text", text); d.setString("station", station); d.setBoolean("found", found);
        l.appendTag(d);
        j.setTag("defects", l);
    }

    public static boolean has(NBTTagCompound j, String code) {
        NBTTagList l = j.getTagList("defects", 10);
        for (int i = 0; i < l.tagCount(); i++) if (l.getCompoundTagAt(i).getString("code").equals(code)) return true;
        return false;
    }

    /** mark every defect with this code found; true when there was one */
    public static boolean find(NBTTagCompound j, String code) {
        NBTTagList l = j.getTagList("defects", 10);
        boolean any = false;
        for (int i = 0; i < l.tagCount(); i++) if (l.getCompoundTagAt(i).getString("code").equals(code)) { l.getCompoundTagAt(i).setBoolean("found", true); any = true; }
        return any;
    }

    /** remove the found defects of these codes (rectified); returns how many */
    public static int rectify(NBTTagCompound j, String... codes) {
        NBTTagList l = j.getTagList("defects", 10), k = new NBTTagList();
        int n = 0;
        for (int i = 0; i < l.tagCount(); i++) {
            NBTTagCompound d = l.getCompoundTagAt(i);
            boolean hit = d.getBoolean("found") && (codes.length == 0 || java.util.Arrays.asList(codes).contains(d.getString("code")));
            if (hit) n++; else k.appendTag(d);
        }
        j.setTag("defects", k);
        return n;
    }

    public static List<NBTTagCompound> defects(NBTTagCompound j) {
        List<NBTTagCompound> r = new ArrayList<>();
        NBTTagList l = j.getTagList("defects", 10);
        for (int i = 0; i < l.tagCount(); i++) r.add(l.getCompoundTagAt(i));
        return r;
    }

    // ---- what a vehicle is -------------------------------------------------------------------------------------------
    public static EntityRollingStockDefinition def(String id) { try { return DefinitionManager.getDefinition(id); } catch (LinkageError | RuntimeException e) { return null; } }

    /** STEAM, DIESEL, ELECTRIC (any other locomotive), PAX (coaches + cab cars), FREIGHT */
    public static String kind(EntityRollingStockDefinition d) {
        if (d instanceof LocomotiveSteamDefinition) return "STEAM";
        if (d instanceof LocomotiveDefinition l && l.isCabCar()) return "PAX";
        if (d instanceof LocomotiveDieselDefinition) return "DIESEL";
        if (d instanceof LocomotiveDefinition) return "ELECTRIC";
        if (d instanceof CarPassengerDefinition) return "PAX";
        return "FREIGHT";
    }

    public static boolean loco(String kind) { return kind.equals("STEAM") || kind.equals("DIESEL") || kind.equals("ELECTRIC"); }

    public static double tonnes(EntityRollingStockDefinition d, Gauge g) { try { return Math.max(1, d.getWeight(g) / 1000.0); } catch (RuntimeException e) { return 30; } }

    public static String brief(NBTTagCompound j) {
        if (j == null) return "no job";
        return String.format(Locale.ROOT, "J%03d %s (%s %.0ft) %s", j.getInteger("no"), j.getString("name"), j.getString("kind"), j.getDouble("t"), j.getString("stage"));
    }
}
