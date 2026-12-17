package com.dogpound.railmap.irmb9;

import cam72cam.immersiverailroading.IRItems;
import cam72cam.immersiverailroading.items.ItemRollingStockComponent;
import cam72cam.immersiverailroading.library.CraftingMachineMode;
import cam72cam.immersiverailroading.tile.TileMultiblock;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.oredict.OreDictionary;

import java.util.*;

/**
 * Batch 9 #12 "realistic production" (Irmb9Config.realisticProduction, default OFF - then nothing here runs):
 * <ul>
 *   <li>what each IR machine cycle needs from its panel's feed bin - the batch 8 / 9 parts, looked up by name (registry
 *   path, translation key, display name, ore names, the batch 8 product ids) so the batch 9 packages being written now
 *   are picked up when they appear; when no item in the game matches a part's names, the plain-steel fallback is taken;</li>
 *   <li>the guard: an IR machine with no live linked panel is held (its cycle frozen / the casting basin stopped) and
 *   gets a standing alarm.</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class RealProd {
    private RealProd() {}

    /** one part a cycle takes: label, how many, the names it goes by, and the fallback names */
    public static final class Req {
        public final String label;
        public final int n;
        final String[] want, fallback;
        Req(String label, int n, String[] want, String[] fallback) { this.label = label; this.n = n; this.want = want; this.fallback = fallback; }
        /** the names that count right now (the fallback only when nothing in the game answers to the real part) */
        public String[] names() { return exists(want) ? want : fallback; }
        public boolean fallingBack() { return !exists(want); }
        public boolean matches(ItemStack s) { if (s.isEmpty()) return false; String k = key(s); for (String t : names()) if (k.contains(t)) return true; return false; }
        @Override public String toString() { return n + " x " + label + (fallingBack() ? " (fallback: " + String.join("/", fallback) + ")" : ""); }
    }

    static final String[] STEEL = {"ingotsteel"};
    static Req r(String label, int n, String[] want, String... fb) { return new Req(label, n, want, fb.length == 0 ? STEEL : fb); }

    /** the parts one cycle of this machine needs (input = what IR is working on: the raw casting / craft item) */
    public static List<Req> needs(IrKind k, cam72cam.mod.item.ItemStack input) {
        List<Req> l = new ArrayList<>();
        switch (k) {
            case HAMMER -> {
                String c = component(input);
                if (c.contains("ROD")) l.add(r("forged rod blank", 1, new String[]{"s8_rod_forging", "rod_forging"}));
                else if (c.contains("CRANK")) l.add(r("forged crankshaft", 1, new String[]{"s8_crank_forging", "crank_forging"}));
                else l.add(r("graded steel billet", 1, new String[]{"steel_billet"}));
            }
            case PLATE -> l.add(r("hot-rolled coil / plate", 1, new String[]{"hot_coil", "s8_cr_sheet"}, "platesteel", "ingotsteel"));
            case RAIL -> l.add(r("steel rail section", 1, new String[]{"rail_section", "spare:rail_length|"}, "steel_billet", "ingotsteel"));
            case BOILER -> l.add(r("heavy boiler plate (hot coil)", 1, new String[]{"hot_coil"}, "platesteel", "ingotsteel"));
            case CASTING -> {
                List<String> comps = new ArrayList<>();
                try {
                    if (input != null && !input.isEmpty() && input.is(IRItems.ITEM_ROLLING_STOCK))
                        for (cam72cam.mod.item.ItemStack s : IRItems.ITEM_ROLLING_STOCK.getCastableComponents(input)) comps.add(component(s));
                    else comps.add(component(input));
                } catch (RuntimeException | LinkageError e) { comps.add(""); }
                int steel = 0, wheels = 0, bogies = 0, frames = 0;
                for (String c : comps) {
                    if (c.contains("WHEEL")) wheels++;
                    else if (c.contains("BOGEY")) bogies++;
                    else if (c.contains("FRAME")) frames++;
                    else steel++;
                }
                if (wheels > 0) l.add(r("wheelset", wheels, new String[]{"spare:wheelset|"}, "s8_wheel_casting", "ingotsteel"));
                if (bogies > 0) l.add(r("bogie / bogie frame", bogies, new String[]{"spare:bogie|", "bogie_frame"}, "steel_slab", "ingotsteel"));
                if (frames > 0) l.add(r("graded steel slab", frames, new String[]{"steel_slab"}));
                if (steel > 0 || l.isEmpty()) l.add(r("graded steel billet", Math.max(1, steel), new String[]{"steel_billet"}));
            }
        }
        return l;
    }

    /** IR's component type of a stack ("" = not a component) */
    static String component(cam72cam.mod.item.ItemStack s) {
        try {
            if (s != null && !s.isEmpty() && s.is(IRItems.ITEM_ROLLING_STOCK_COMPONENT)) return String.valueOf(new ItemRollingStockComponent.Data(s).componentType);
        } catch (RuntimeException | LinkageError ignored) {}
        return "";
    }

    // ---- names --------------------------------------------------------------------------------------------------------
    /** everything a stack goes by, lower case: registry path, translation key, display name, ore names, batch 8 ids */
    static String key(ItemStack s) {
        StringBuilder b = new StringBuilder();
        ResourceLocation rl = s.getItem().getRegistryName();
        if (rl != null) b.append(rl.getPath()).append('|');
        try { b.append(s.getTranslationKey()).append('|').append(s.getDisplayName().replace(' ', '_')).append('|'); } catch (RuntimeException ignored) {}
        for (int id : OreDictionary.getOreIDs(s)) b.append(OreDictionary.getOreName(id)).append('|');
        if (s.getItem() instanceof com.dogpound.railmap.steel8.ItemSteel) b.append(com.dogpound.railmap.steel8.ItemSteel.of(s).id).append('|');
        if (s.getItem() instanceof com.dogpound.railmap.depot.ItemSpare) b.append("spare:").append(com.dogpound.railmap.depot.ItemSpare.of(s).id).append('|');
        if (s.getItem() instanceof com.dogpound.railmap.shape8.ItemShape8) b.append(com.dogpound.railmap.shape8.ItemShape8.of(s).id).append('|');
        return b.toString().toLowerCase(Locale.ROOT);
    }

    private static List<String> all;
    private static final Map<String, Boolean> seen = new HashMap<>();

    /** does anything in the game answer to one of these names */
    static synchronized boolean exists(String[] names) {
        String k = String.join("/", names);
        Boolean b = seen.get(k);
        if (b != null) return b;
        if (all == null) {
            all = new ArrayList<>();
            for (Item it : Item.REGISTRY) {
                try {
                    NonNullList<ItemStack> l = NonNullList.create();
                    it.getSubItems(CreativeTabs.SEARCH, l);
                    if (l.isEmpty()) l.add(new ItemStack(it));
                    for (ItemStack s : l) all.add(key(s));
                } catch (RuntimeException | LinkageError ignored) {}
            }
        }
        b = false;
        outer:
        for (String s : all) for (String n : names) if (s.contains(n)) { b = true; break outer; }
        seen.put(k, b);
        return b;
    }

    // ---- the guard ----------------------------------------------------------------------------------------------------
    /** machines a live panel controls: dim:origin -> world time it last said so */
    static final Map<String, Long> AUTH = new HashMap<>();
    private static final Set<String> raised = new HashSet<>();

    static String mkey(World w, long origin) { return w.provider.getDimension() + ":" + origin; }
    static void authorise(World w, long origin) { AUTH.put(mkey(w, origin), w.getTotalWorldTime()); }
    static boolean authorised(World w, long origin) { Long t = AUTH.get(mkey(w, origin)); return t != null && w.getTotalWorldTime() - t <= 40; }

    @SubscribeEvent
    public static void tick(TickEvent.WorldTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.world.isRemote) return;
        World w = e.world;
        if (!Irmb9Config.realisticProduction) { if (!raised.isEmpty()) clearAll(w); return; }
        if (w.getTotalWorldTime() % 10 != 0) return;
        try { guard(w); } catch (RuntimeException | LinkageError ex) { /* IR missing or changed: realistic production just does nothing */ }
    }

    /** hold every crafting tile of the five machines that no live panel controls; returns how many are held */
    public static int guard(World w) {
        Set<String> now = new HashSet<>();
        int held = 0;
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
            if (!(t instanceof cam72cam.mod.block.tile.TileEntity u) || t.isInvalid()) continue;
            if (!(u.instance() instanceof TileMultiblock m) || !m.isLoaded()) continue;
            IrKind k = IrKind.byIr(m.getName());
            if (k == null || !IrMb.same(IrMb.offset(m), k.crafter)) continue;
            long o = IrMb.origin(m);
            if (authorised(w, o)) continue;
            held++;
            if (k == IrKind.CASTING) { if (m.getCraftMode() != CraftingMachineMode.STOPPED) m.setCraftMode(CraftingMachineMode.STOPPED); }
            else if (m.getCraftProgress() > 0 && m.getCraftProgress() < 100) m.setCraftProgress(100);
            String key = "irmb9:guard:" + mkey(w, o);
            now.add(key);
            if (raised.add(key))
                AlarmManager.get(w).raise(w, key, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "IR " + k.label + " at " + t.getPos().getX() + "," + t.getPos().getY() + "," + t.getPos().getZ()
                        + " HELD - realistic production: it needs a powered IR Extras control panel LINKed to it (and its parts in the feed bin)", t.getPos(), true);
        }
        String dim = "irmb9:guard:" + w.provider.getDimension() + ":";
        for (Iterator<String> i = raised.iterator(); i.hasNext(); ) { String key = i.next(); if (key.startsWith(dim) && !now.contains(key)) { AlarmManager.get(w).clear(key); i.remove(); } }
        return held;
    }

    private static void clearAll(World w) {
        String dim = "irmb9:guard:" + w.provider.getDimension() + ":";
        for (Iterator<String> i = raised.iterator(); i.hasNext(); ) { String k = i.next(); if (k.startsWith(dim)) { AlarmManager.get(w).clear(k); i.remove(); } }
    }
}
