package com.dogpound.railmap.qm8;

import com.dogpound.railmap.RailMap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;

import java.util.*;

/**
 * Batch 8 F world data shared by the quality lab and the MES: the lot number counter, per-material lab statistics
 * (lots tested / passed, used as the MES quality factor of the plants that make that material) and the last 40
 * certificates issued (the lab's register).
 */
public class QmData extends WorldSavedData {
    public static final String NAME = RailMap.MODID + "_qm8";
    public int lotSeq;
    /** family name -> {tested, passed} */
    public final Map<String, int[]> stats = new LinkedHashMap<>();
    public final Deque<String> register = new ArrayDeque<>();

    public QmData() { super(NAME); }
    public QmData(String n) { super(n); }

    public static QmData get(World w) {
        MapStorage s = w.getPerWorldStorage();
        QmData d = (QmData) s.getOrLoadData(QmData.class, NAME);
        if (d == null) { d = new QmData(); s.setData(NAME, d); }
        return d;
    }

    public int nextLot() { lotSeq++; markDirty(); return lotSeq; }

    public void result(String fam, boolean pass, String line) {
        int[] a = stats.computeIfAbsent(fam, k -> new int[2]);
        a[0]++; if (pass) a[1]++;
        register.addFirst(line);
        while (register.size() > 40) register.removeLast();
        markDirty();
    }

    /** first-pass yield of a material (1 with no tests yet) */
    public double yield(String fam) { int[] a = stats.get(fam); return a == null || a[0] == 0 ? 1 : a[1] / (double) a[0]; }
    public int tested(String fam) { int[] a = stats.get(fam); return a == null ? 0 : a[0]; }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        lotSeq = t.getInteger("lot");
        stats.clear();
        NBTTagCompound s = t.getCompoundTag("stats");
        for (String k : s.getKeySet()) { int[] a = s.getIntArray(k); if (a.length == 2) stats.put(k, a); }
        register.clear();
        NBTTagList l = t.getTagList("reg", 8);
        for (int i = 0; i < l.tagCount(); i++) register.addLast(l.getStringTagAt(i));
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        t.setInteger("lot", lotSeq);
        NBTTagCompound s = new NBTTagCompound();
        for (Map.Entry<String, int[]> e : stats.entrySet()) s.setIntArray(e.getKey(), e.getValue());
        t.setTag("stats", s);
        NBTTagList l = new NBTTagList();
        for (String r : register) l.appendTag(new NBTTagString(r));
        t.setTag("reg", l);
        return t;
    }
}
