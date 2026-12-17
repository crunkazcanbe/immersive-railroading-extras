package com.dogpound.railmap.furn10b;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.oredict.OreDictionary;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;

/**
 * Pride Furniture's Furniture Workbench catalog, read by reflection (IR Extras does not need Pride Furniture): every
 * piece of furniture, its category, how many one build makes, its workbench ingredients and the real item. The
 * Furniture Final Assembly Line builds from it; without Pride Furniture the catalog is empty and the line says so.
 */
public final class Catalog {
    private Catalog() {}

    public static final class Entry {
        public final String id, category; public final int count;
        public final List<PartsMap.In> ins;
        public final List<PartsMap.Need> needs;
        final Object recipe;
        Entry(String id, String category, int count, List<PartsMap.In> ins, Object recipe) {
            this.id = id; this.category = category; this.count = count; this.ins = ins; this.recipe = recipe;
            needs = PartsMap.map(id, category, ins);
        }
        /** the real furniture item (one build) */
        public ItemStack output() {
            try { Object o = recipe.getClass().getMethod("output").invoke(recipe); if (o instanceof ItemStack s && !s.isEmpty()) return s.copy(); } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
            Item i = Item.getByNameOrId("pridefurniture:" + id);
            return i == null ? ItemStack.EMPTY : new ItemStack(i, Math.max(1, count));
        }
        public String name() {
            ItemStack s = output();
            return s.isEmpty() ? id : s.getDisplayName();
        }
    }

    private static List<Entry> cache;
    private static String why = "";

    public static boolean present() { return Loader.isModLoaded("pridefurniture"); }

    /** why the catalog is empty ("" = it is not) */
    public static String why() { all(); return why; }

    public static List<Entry> all() {
        if (cache != null) return cache;
        List<Entry> l = new ArrayList<>();
        if (!present()) { why = "Pride Furniture is not installed - the line has no catalog and makes nothing"; return cache = l; }
        try {
            Class<?> c = Class.forName("com.dogpound.furniture.WorkbenchRecipes");
            Method m = c.getMethod("all");
            for (Object r : (List<?>) m.invoke(null)) {
                Class<?> rc = r.getClass();
                String id = (String) rc.getField("id").get(r), cat = (String) rc.getField("category").get(r);
                int n = rc.getField("count").getInt(r);
                List<PartsMap.In> ins = new ArrayList<>();
                for (Object i : (List<?>) rc.getField("ings").get(r)) {
                    Class<?> ic = i.getClass();
                    Field fi = ic.getField("item");
                    Item it = (Item) fi.get(i);
                    String ore = (String) ic.getField("ore").get(i);
                    ins.add(new PartsMap.In(it == null || it.getRegistryName() == null ? null : it.getRegistryName().toString(), ic.getField("data").getInt(i), ore, ic.getField("count").getInt(i)));
                }
                l.add(new Entry(id, cat, n, ins, r));
            }
            why = l.isEmpty() ? "Pride Furniture's workbench catalog is empty" : "";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            why = "could not read Pride Furniture's catalog: " + e;
            com.dogpound.railmap.RailMap.LOG.warn("[IR Extras] furniture catalog: {}", e.toString());
            l.clear();
        }
        return cache = l;
    }

    public static Entry get(String id) { for (Entry e : all()) if (e.id.equals(id)) return e; return null; }

    public static List<String> categories() {
        Set<String> s = new LinkedHashSet<>();
        for (Entry e : all()) s.add(e.category);
        return new ArrayList<>(s);
    }

    public static List<Entry> in(String category) {
        List<Entry> l = new ArrayList<>();
        for (Entry e : all()) if (category == null || e.category.equals(category)) l.add(e);
        return l;
    }

    /** does this stack fill this need (a part by ore name, or a raw item + data) */
    public static boolean fits(PartsMap.Need n, ItemStack s) {
        if (s.isEmpty()) return false;
        if (n.ore != null) { for (int id : OreDictionary.getOreIDs(s)) if (OreDictionary.getOreName(id).equals(n.ore)) return true; return false; }
        return s.getItem().getRegistryName() != null && s.getItem().getRegistryName().toString().equals(n.item) && (n.data < 0 || s.getMetadata() == n.data);
    }
}
