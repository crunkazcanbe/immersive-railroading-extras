package com.dogpound.railmap.tech8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;

import java.util.List;
import java.util.Locale;

/**
 * What the batch 8 D factories hand on to each other (metadata = ordinal, append only): the battery line's wound +
 * filled cells for the formation racks, the fab's processed wafers for the prober, the mill's greige cloth for the dye
 * vat, and the finished moquette upholstery the train interiors are fitted with. Each carries its lot's measured quality
 * ("q", 0-100) and lot number in NBT.
 */
public class ItemTech8 extends net.minecraft.item.Item {
    public enum M {
        UNFORMED_CELL("unformed_cell", "Unformed Cell (wound + filled)", "From the Battery Electrode Line: needs a Formation Charging Rack before it is a battery cell"),
        WAFER("processed_wafer", "Processed Wafer", "From the Cleanroom Fab Bay: probe it on a Wafer Prober to get control circuits / cards"),
        GREIGE("greige_fabric", "Greige Fabric (loom state)", "From the Textile Mill: undyed cloth - dye and finish it in a Dye Vat"),
        UPHOLSTERY("upholstery", "Moquette Upholstery", "From the Dye Vat: flame-retardant seat moquette - fits out train interiors (Interior Kit)");
        public final String id, label, tip;
        M(String id, String label, String tip) { this.id = id; this.label = label; this.tip = tip; }
    }

    public ItemTech8() {
        setRegistryName(RailMap.MODID, "tech8_material");
        setTranslationKey(RailMap.MODID + ".tech8_material");
        setHasSubtypes(true);
        setCreativeTab(RailMapTab.INSTANCE);
    }

    public static M of(ItemStack s) { M[] m = M.values(); return m[Math.min(m.length - 1, Math.max(0, s.getMetadata()))]; }
    public static boolean is(ItemStack s, M m) { return !s.isEmpty() && s.getItem() instanceof ItemTech8 && s.getMetadata() == m.ordinal(); }

    /** a lot's product: quality 0-100, lot number, and any extra (colour, design, FR) the caller sets */
    public static ItemStack make(M m, int n, int q, int lot) {
        ItemStack s = new ItemStack(Tech8Registry.material, n, m.ordinal());
        NBTTagCompound t = new NBTTagCompound();
        t.setInteger("q", Math.max(0, Math.min(100, q)));
        t.setInteger("lot", lot);
        s.setTagCompound(t);
        return s;
    }

    public static int q(ItemStack s) { return s.hasTagCompound() && s.getTagCompound().hasKey("q") ? s.getTagCompound().getInteger("q") : 70; }
    public static int tag(ItemStack s, String k, int dflt) { return s.hasTagCompound() && s.getTagCompound().hasKey(k) ? s.getTagCompound().getInteger(k) : dflt; }

    @Override
    public String getItemStackDisplayName(ItemStack s) {
        M m = of(s);
        if (m == M.UPHOLSTERY && s.hasTagCompound() && s.getTagCompound().hasKey("col"))
            return m.label + " (" + pretty(EnumDyeColor.byMetadata(s.getTagCompound().getInteger("col")).getName()) + ")";
        if (m == M.WAFER && tag(s, "design", 0) == 1) return m.label + " (CTRL CARD reticle)";
        return m.label;
    }

    static String pretty(String n) { n = n.replace('_', ' '); return n.substring(0, 1).toUpperCase(Locale.ROOT) + n.substring(1); }

    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (M m : M.values()) l.add(new ItemStack(this, 1, m.ordinal())); }

    @Override
    public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        t.add("§7" + of(s).tip);
        if (!s.hasTagCompound()) return;
        NBTTagCompound n = s.getTagCompound();
        t.add(String.format(Locale.ROOT, "§8Lot %d · quality %d %%", n.getInteger("lot"), n.getInteger("q")));
        if (of(s) == M.WAFER) t.add(String.format(Locale.ROOT, "§8D0 %.2f /cm² · CD error %d nm", n.getInteger("d0") / 100.0, n.getInteger("cd")));
        if (of(s) == M.UPHOLSTERY) t.add(n.getBoolean("fr") ? "§aFlame-retardant finish (EN 45545 HL2)" : "§cNo FR finish - not for passenger stock");
        if (of(s) == M.GREIGE) t.add("§8Weave " + (n.getInteger("weave") == 2 ? "MOQUETTE (pile)" : n.getInteger("weave") == 1 ? "TWILL" : "PLAIN"));
    }
}
