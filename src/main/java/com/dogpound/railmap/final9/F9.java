package com.dogpound.railmap.final9;

import cam72cam.immersiverailroading.IRItems;
import cam72cam.immersiverailroading.items.ItemRollingStock;
import cam72cam.immersiverailroading.library.Gauge;
import cam72cam.immersiverailroading.registry.EntityRollingStockDefinition;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.item.ItemPart;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraftforge.oredict.OreDictionary;

import java.util.function.Predicate;

/** batch 9 #10 shared helpers: IR vehicle items, fit-out materials, the job a vehicle item belongs to */
public final class F9 {
    private F9() {}

    // ---- IR vehicle items --------------------------------------------------------------------------------------------
    public static boolean isStock(ItemStack s) {
        if (s.isEmpty()) return false;
        try { return new cam72cam.mod.item.ItemStack(s).is(IRItems.ITEM_ROLLING_STOCK); } catch (LinkageError | RuntimeException e) { return false; }
    }

    public static EntityRollingStockDefinition def(ItemStack s) {
        try { return new ItemRollingStock.Data(new cam72cam.mod.item.ItemStack(s)).def; } catch (LinkageError | RuntimeException e) { return null; }
    }

    public static Gauge gauge(ItemStack s) {
        try { return new ItemRollingStock.Data(new cam72cam.mod.item.ItemStack(s)).gauge; } catch (LinkageError | RuntimeException e) { return null; }
    }

    /**
     * the job this vehicle item belongs to at this stage: its own tag first, else the oldest job of the same vehicle
     * waiting at the stage (a vehicle picked back up off the track has lost its tag); null = none
     */
    public static NBTTagCompound jobFor(World w, ItemStack s, String stage) {
        F9Data d = F9Data.get(w);
        NBTTagCompound j = d.job(F9Data.jobOf(s));
        if (j != null && j.getString("stage").equals(stage)) return j;
        EntityRollingStockDefinition df = def(s);
        return df == null ? null : d.waiting(stage, df.defID);
    }

    // ---- fit-out materials (the factory's own parts, any mod's by ore dictionary) ------------------------------------------
    public static boolean ore(ItemStack s, String... names) {
        if (s.isEmpty()) return false;
        for (int id : OreDictionary.getOreIDs(s)) { String n = OreDictionary.getOreName(id); for (String x : names) if (n.equals(x)) return true; }
        return false;
    }
    public static Predicate<ItemStack> part(ItemPart.Part p) { return s -> !s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == p; }
    public static Predicate<ItemStack> spare(ItemSpare.Spare p) { return s -> ItemSpare.is(s, p); }
    public static final Predicate<ItemStack> PIPE = s -> ore(s, "ingotIron", "ingotCopper", "ingotSteel");
    public static final Predicate<ItemStack> PLANK = s -> ore(s, "plankWood");
    public static final Predicate<ItemStack> WOOL = s -> !s.isEmpty() && s.getItem() == Item.getItemFromBlock(Blocks.WOOL);
    public static final Predicate<ItemStack> GLASS = s -> !s.isEmpty() && (s.getItem() == Item.getItemFromBlock(Blocks.GLASS_PANE) || ore(s, "paneGlass"));
    public static final Predicate<ItemStack> GLOW = s -> ore(s, "dustGlowstone");

    public static String f0(double v) { return String.format(java.util.Locale.ROOT, "%.0f", v); }
    public static String f1(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }
    public static String f2(double v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }
    public static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }
}
