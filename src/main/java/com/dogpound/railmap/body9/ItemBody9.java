package com.dogpound.railmap.body9;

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
 * Batch 9 #6-7 products (metadata = ordinal, append only): the Boiler Shop's certified locomotive boiler and the Carbody
 * Welding Hall's body-in-white shells. Each carries its own record (serial, the test results, who signed it off and
 * when) in NBT - the tooltip shows it. The Locomotive Works takes them (Body9Config), the paint shop paints them.
 */
public class ItemBody9 extends Item {
    public enum Prod {
        BOILER("b9_boiler", "Certified Locomotive Boiler", "Rolled, riveted, tubed and hydrostatically tested at the Boiler Shop - the heart of a steam locomotive"),
        COACH_SHELL("b9_coach_shell", "Coach Carbody Shell", "Body-in-white of a passenger coach: underframe, sidewalls, roof and ends spot-welded, measured and water-tested"),
        WAGON_SHELL("b9_wagon_shell", "Wagon Carbody Shell", "Body-in-white of a covered goods wagon, measured and water-tested"),
        CAB_SHELL("b9_cab_shell", "Locomotive Cab Shell", "Welded driving cab for a locomotive, measured and water-tested");
        public final String id, label, tip;
        Prod(String id, String label, String tip) { this.id = id; this.label = label; this.tip = tip; }
    }

    public ItemBody9() {
        setRegistryName(RailMap.MODID, "body9");
        setTranslationKey(RailMap.MODID + ".body9");
        setHasSubtypes(true);
        setMaxStackSize(1);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static Prod of(ItemStack s) { Prod[] p = Prod.values(); return p[Math.min(p.length - 1, Math.max(0, s.getMetadata()))]; }
    public static boolean is(ItemStack s, Prod p) { return !s.isEmpty() && s.getItem() instanceof ItemBody9 && of(s) == p; }
    /** a boiler with a hydrostatic-test certificate (creative ones without a record count too) */
    public static boolean certBoiler(ItemStack s) { return is(s, Prod.BOILER); }
    public static boolean shell(ItemStack s) { return is(s, Prod.COACH_SHELL) || is(s, Prod.WAGON_SHELL) || is(s, Prod.CAB_SHELL); }

    public static ItemStack make(Prod p, String serial, String head, String... rec) {
        if (Body9Registry.item == null) return ItemStack.EMPTY;
        ItemStack s = new ItemStack(Body9Registry.item, 1, p.ordinal());
        NBTTagCompound t = new NBTTagCompound();
        t.setString("b9serial", serial);
        t.setString("b9head", head);
        t.setString("b9rec", String.join("\n", rec));
        s.setTagCompound(t);
        return s;
    }

    @Override public String getItemStackDisplayName(ItemStack s) {
        String n = s.hasTagCompound() ? s.getTagCompound().getString("b9serial") : "";
        return of(s).label + (n.isEmpty() ? "" : " " + n);
    }
    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (Prod p : Prod.values()) l.add(new ItemStack(this, 1, p.ordinal())); }
    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        t.add("§7" + of(s).tip);
        if (!s.hasTagCompound()) return;
        NBTTagCompound n = s.getTagCompound();
        if (!n.getString("b9head").isEmpty()) t.add("§a" + n.getString("b9head"));
        for (String l : n.getString("b9rec").split("\n")) if (!l.isEmpty()) t.add("§8 " + l);
    }
}
