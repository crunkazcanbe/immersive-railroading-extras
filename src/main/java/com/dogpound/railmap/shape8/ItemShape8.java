package com.dogpound.railmap.shape8;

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

/**
 * Batch 8 B products (metal shaping): what the cold rolling + galvanizing line, the foundry and the forge make, and what
 * the CNC machining center turns into rolling-stock spares and industrial parts. Each carries its own inspection record
 * (grade, measured values, where and when) in NBT - the tooltip shows it.
 */
public class ItemShape8 extends Item {
    public enum Prod {
        GALV_SHEET("s8_galv_sheet", "Galvanized Steel Sheet", "Cold-rolled, annealed and hot-dip zinc coated on the galvanizing line - roofing, ducts, wagon bodies", "plateGalvanized"),
        TINPLATE("s8_tinplate", "Tinplate Sheet", "Cold-rolled sheet electro-tinned on the line - cans and food-grade containers", "plateTinplate"),
        CR_SHEET("s8_cr_sheet", "Cold-Rolled Steel Sheet", "Pickled, cold-reduced and annealed bare sheet - oiled against rust", "plateSteelCold"),
        WHEEL_CASTING("s8_wheel_casting", "Cast Steel Wheel (rough)", "From the foundry: a rough wheel casting - turn and bore it at the CNC machining center, then press two onto a forged axle", null),
        AXLE_FORGING("s8_axle_forging", "Forged Axle Blank", "Open-die forged on the 5000 t press - the CNC machining center turns it into the axle of a wheelset", null),
        CRANK_FORGING("s8_crank_forging", "Forged Crankshaft", "Twisted-throw crankshaft forged on the 5000 t press - machined at the CNC into a Power Unit Overhaul Kit", null),
        GEAR_FORGING("s8_gear_forging", "Drop-Forged Gear Blank", "Closed-die forged under the drop hammer - the CNC cuts the teeth", null),
        ROD_FORGING("s8_rod_forging", "Drop-Forged Connecting Rod", "Closed-die forged and trimmed under the drop hammer - the CNC bores the big and small ends", null);
        public final String id, label, tip, ore;
        Prod(String id, String label, String tip, String ore) { this.id = id; this.label = label; this.tip = tip; this.ore = ore; }
    }

    public ItemShape8() {
        setRegistryName(RailMap.MODID, "shape8");
        setTranslationKey(RailMap.MODID + ".shape8");
        setHasSubtypes(true);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static Prod of(ItemStack s) { Prod[] p = Prod.values(); return p[Math.min(p.length - 1, Math.max(0, s.getMetadata()))]; }

    public static ItemStack make(Prod p, int n) { return Shape8Registry.item == null ? ItemStack.EMPTY : new ItemStack(Shape8Registry.item, n, p.ordinal()); }

    /** a product with its inspection record */
    public static ItemStack make(Prod p, String grade, String record) {
        ItemStack s = make(p, 1);
        if (s.isEmpty()) return s;
        NBTTagCompound t = new NBTTagCompound();
        t.setString("s8grade", grade);
        t.setString("s8rec", record);
        s.setTagCompound(t);
        return s;
    }

    @Override public String getItemStackDisplayName(ItemStack s) {
        String g = s.hasTagCompound() ? s.getTagCompound().getString("s8grade") : "";
        return of(s).label + (g.isEmpty() ? "" : " (grade " + g + ")");
    }
    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (Prod p : Prod.values()) l.add(new ItemStack(this, 1, p.ordinal())); }
    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        t.add("§7" + of(s).tip);
        if (s.hasTagCompound() && s.getTagCompound().hasKey("s8rec")) t.add("§b" + s.getTagCompound().getString("s8rec"));
    }
}
