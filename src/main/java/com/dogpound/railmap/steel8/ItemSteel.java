package com.dogpound.railmap.steel8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.factory.ore.FactoryTab;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;

import java.util.List;
import java.util.Locale;

/**
 * Batch 8 A steelworks materials and products (metadata = ordinal, append only): the fluxes and ferro-alloys the BOF and
 * Ladle Furnace add, the caster's mould powder, and what the caster and the hot strip mill make - slabs, billets (an
 * ingotSteel: the Rolling Mill's RAIL pass takes them) and hot-rolled coils (sheared into Reinforced Steel Plates).
 */
public class ItemSteel extends Item {
    public enum M {
        LIME("burnt_lime", "Burnt Lime", "BOF / LF flux (1 t CaO): makes the basic slag that takes up phosphorus and sulphur"),
        FEMN("ferro_manganese", "Ferro-Manganese", "Alloy addition (400 kg, 80 % Mn): ~+0.3 % Mn in a 99 t heat"),
        FESI("ferro_silicon", "Ferro-Silicon", "Alloy addition / deoxidiser (400 kg, 75 % Si): ~+0.3 % Si in a 99 t heat"),
        ALWIRE("aluminium_wire", "Aluminium Wire Coil", "Deoxidiser (100 kg Al) for the LF wire feeder: kills the oxygen, then alloys"),
        POWDER("mould_powder", "Mould Powder", "Caster mould flux: lubricates the shell in the mould (one bag every 2 units cast)"),
        SLAB("steel_slab", "Steel Slab", "Continuously cast slab 1600 x 220 mm: reheat and roll it in the Hot Strip Mill"),
        BILLET("steel_billet", "Steel Billet", "Continuously cast billet 150 x 150 mm, 6 m: an ingotSteel - the Rolling Mill's RAIL pass takes it"),
        COIL("hot_coil", "Hot-Rolled Steel Coil", "From the Hot Strip Mill coiler: shear it into Reinforced Steel Plates on the mill's SHEAR line");
        public final String id, label, tip;
        M(String id, String label, String tip) { this.id = id; this.label = label; this.tip = tip; }
    }

    public ItemSteel() {
        setRegistryName(RailMap.MODID, "steel_mat");
        setTranslationKey(RailMap.MODID + ".steel_mat");
        setHasSubtypes(true);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static M of(ItemStack s) { M[] m = M.values(); return m[Math.min(m.length - 1, Math.max(0, s.getMetadata()))]; }
    public static boolean is(ItemStack s, M m) { return !s.isEmpty() && s.getItem() instanceof ItemSteel && s.getMetadata() == m.ordinal(); }
    public static ItemStack make(M m, int n) { return new ItemStack(S8Registry.steel, n, m.ordinal()); }

    /** a product with its heat data: grade, units of steel, quality class, and anything else the mill wrote */
    public static ItemStack product(M m, int n, String grade, double units, String q, String heat) {
        ItemStack s = make(m, n);
        NBTTagCompound t = new NBTTagCompound();
        t.setString("grade", grade == null ? "" : grade); t.setDouble("units", units); t.setString("q", q); t.setString("heat", heat == null ? "" : heat);
        s.setTagCompound(t);
        return s;
    }

    public static double units(ItemStack s) { return s.hasTagCompound() && s.getTagCompound().hasKey("units") ? s.getTagCompound().getDouble("units") : of(s) == M.BILLET ? 1 : 4; }
    public static String str(ItemStack s, String k) { return s.hasTagCompound() ? s.getTagCompound().getString(k) : ""; }

    @Override public int getItemStackLimit(ItemStack s) { M m = of(s); return m == M.SLAB || m == M.COIL ? 1 : 64; }
    @Override public String getItemStackDisplayName(ItemStack s) {
        M m = of(s);
        String g = str(s, "grade");
        if (m == M.COIL && s.hasTagCompound()) return String.format(Locale.ROOT, "%s %s %.1f mm", m.label, g, s.getTagCompound().getDouble("mm"));
        return g.isEmpty() ? m.label : m.label + " " + g;
    }
    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (M m : M.values()) l.add(new ItemStack(this, 1, m.ordinal())); }

    @Override
    public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        M m = of(s);
        t.add("§7" + m.tip);
        if (!s.hasTagCompound()) return;
        NBTTagCompound n = s.getTagCompound();
        if (m == M.SLAB || m == M.BILLET || m == M.COIL) {
            t.add(String.format(Locale.ROOT, "§f%s §7heat %s · %.1f units (%.1f t) · quality §f%s", n.getString("grade").isEmpty() ? "UNGRADED" : n.getString("grade"), n.getString("heat"), units(s), units(s) * Heat.UNIT_T, n.getString("q")));
            if (n.hasKey("len")) t.add(String.format(Locale.ROOT, "§7cut length %.1f m", n.getDouble("len")));
            if (m == M.COIL) t.add(String.format(Locale.ROOT, "§7%.2f mm x 1600 mm · FDT %.0f °C · CT %.0f °C · gauge error %.1f %%", n.getDouble("mm"), n.getDouble("fdt"), n.getDouble("ct"), n.getDouble("err")));
            if (!n.getString("defects").isEmpty()) t.add("§c" + n.getString("defects"));
        }
    }
}
