package com.dogpound.railmap.net7;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;

import java.util.HashMap;
import java.util.Map;

/** batch 7 G saved data: the GSM-R frequency plan the spectrum analyzer's RETUNE wrote (mast pos -> ARFCN) */
public class Net7Data extends WorldSavedData {
    static final String NAME = "irextras_net7";
    public final Map<Long, Integer> freq = new HashMap<>();

    public Net7Data() { super(NAME); }
    public Net7Data(String n) { super(n); }

    public static Net7Data get(World w) {
        MapStorage s = w.getPerWorldStorage();
        Net7Data d = (Net7Data) s.getOrLoadData(Net7Data.class, NAME);
        if (d == null) { d = new Net7Data(); s.setData(NAME, d); }
        return d;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        freq.clear();
        NBTTagList l = t.getTagList("freq", 10);
        for (int i = 0; i < l.tagCount(); i++) freq.put(l.getCompoundTagAt(i).getLong("p"), l.getCompoundTagAt(i).getInteger("a"));
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        NBTTagList l = new NBTTagList();
        for (Map.Entry<Long, Integer> e : freq.entrySet()) { NBTTagCompound c = new NBTTagCompound(); c.setLong("p", e.getKey()); c.setInteger("a", e.getValue()); l.appendTag(c); }
        t.setTag("freq", l);
        return t;
    }
}
