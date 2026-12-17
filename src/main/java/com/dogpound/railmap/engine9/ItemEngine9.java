package com.dogpound.railmap.engine9;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.factory.ore.FactoryTab;
import com.dogpound.railmap.sim.EngineSim;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;

import java.util.List;

/**
 * Batch 9 #8: a diesel engine that came off the Engine Works test cell. The metadata is its family (the same three
 * families sim/EngineSim runs on the road: switcher, road, heavy road); NBT "e9cert" is the test certificate (serial,
 * measured power at notch 8, BSFC, smoke opacity, oil pressure, run-in hours, the cell and the date).
 */
public class ItemEngine9 extends Item {
    public enum Fam {
        SWITCHER("e9_engine_switcher", "8-Cylinder Switcher Diesel Engine", EngineSim.Family.SWITCHER, 8, 1100),
        ROAD("e9_engine_road", "12-Cylinder Road Diesel Engine", EngineSim.Family.ROAD, 12, 2240),
        HEAVY("e9_engine_heavy", "16-Cylinder Heavy-Haul Diesel Engine", EngineSim.Family.HEAVY, 16, 3280);
        public final String id, label;
        public final EngineSim.Family sim;
        public final int cyl, kw;
        Fam(String id, String label, EngineSim.Family sim, int cyl, int kw) { this.id = id; this.label = label; this.sim = sim; this.cyl = cyl; this.kw = kw; }
        public boolean turbo() { return sim.maxBoostKpa > 0; }
    }

    public ItemEngine9() {
        setRegistryName(RailMap.MODID, "engine9");
        setTranslationKey(RailMap.MODID + ".engine9");
        setHasSubtypes(true);
        setMaxStackSize(1);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static Fam of(ItemStack s) { Fam[] p = Fam.values(); return p[Math.min(p.length - 1, Math.max(0, s.getMetadata()))]; }

    public static ItemStack make(Fam f, String cert) {
        if (Engine9Registry.item == null) return ItemStack.EMPTY;
        ItemStack s = new ItemStack(Engine9Registry.item, 1, f.ordinal());
        NBTTagCompound t = new NBTTagCompound();
        t.setString("e9cert", cert);
        s.setTagCompound(t);
        return s;
    }

    /** a test-cell certified engine (a creative-tab one has no certificate) */
    public static boolean certified(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemEngine9 && s.hasTagCompound() && s.getTagCompound().hasKey("e9cert"); }

    @Override public String getItemStackDisplayName(ItemStack s) { return (certified(s) ? "Certified " : "") + of(s).label; }
    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (Fam f : Fam.values()) l.add(new ItemStack(this, 1, f.ordinal())); }
    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag fl) {
        Fam f = of(s);
        t.add(String.format(java.util.Locale.ROOT, "§7%d cylinders · %d kW rated · %s · governor %.0f-%.0f rpm", f.cyl, f.kw, f.turbo() ? "turbocharged" : "Roots-blown", f.sim.idle, f.sim.max));
        if (certified(s)) for (String l : s.getTagCompound().getString("e9cert").split("\n")) t.add("§a" + l);
        else t.add("§8Not test-cell certified");
    }
}
