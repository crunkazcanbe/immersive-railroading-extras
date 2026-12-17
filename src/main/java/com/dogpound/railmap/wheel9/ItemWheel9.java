package com.dogpound.railmap.wheel9;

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
 * Batch 9 B intermediate product: the welded bogie frame from the Bogie Frame Shop. Its record (serial, weld heat
 * input, stress relief, the CMM results and pass / reject) rides in NBT "w9" - the Bogie Assembly Line reads the
 * measured twist from it. Wheelsets and bogies themselves are the depot's own spares (ItemSpare WHEELSET / BOGIE) with a
 * test certificate ("p7cert"), so the depot, stores and Locomotive Works take them unchanged.
 */
public class ItemWheel9 extends Item {
    public enum Prod {
        BOGIE_FRAME("w9_bogie_frame", "Bogie Frame (welded)", "Robot-welded H-frame: side beams, cross beams, spring seats and brake brackets - stress relieved and CMM-measured, then assembled on the Bogie Assembly Line");
        public final String id, label, tip;
        Prod(String id, String label, String tip) { this.id = id; this.label = label; this.tip = tip; }
    }

    public ItemWheel9() {
        setRegistryName(RailMap.MODID, "wheel9");
        setTranslationKey(RailMap.MODID + ".wheel9");
        setHasSubtypes(true);
        setMaxStackSize(1);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static Prod of(ItemStack s) { Prod[] p = Prod.values(); return p[Math.min(p.length - 1, Math.max(0, s.getMetadata()))]; }
    public static boolean is(ItemStack s, Prod p) { return !s.isEmpty() && s.getItem() instanceof ItemWheel9 && of(s) == p; }
    public static ItemStack make(Prod p) { return W9Registry.item == null ? ItemStack.EMPTY : new ItemStack(W9Registry.item, 1, p.ordinal()); }

    public static NBTTagCompound rec(ItemStack s) { return !s.isEmpty() && s.hasTagCompound() && s.getTagCompound().hasKey("w9") ? s.getTagCompound().getCompoundTag("w9") : null; }

    @Override public String getItemStackDisplayName(ItemStack s) {
        NBTTagCompound r = rec(s);
        return of(s).label + (r == null ? "" : r.getBoolean("pass") ? " " + r.getString("serial") : " (REJECTED)");
    }
    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (Prod p : Prod.values()) l.add(new ItemStack(this, 1, p.ordinal())); }
    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        t.add("§7" + of(s).tip);
        NBTTagCompound r = rec(s);
        if (r == null) { t.add("§8(no CMM record - unmeasured)"); return; }
        t.add((r.getBoolean("pass") ? "§a✔ CMM PASS " : "§c✖ REJECTED ") + "§7" + r.getString("serial") + (r.getString("why").isEmpty() ? "" : " §c" + r.getString("why")));
        t.add("§b" + r.getString("line"));
        t.add("§8" + r.getString("at"));
    }
}
