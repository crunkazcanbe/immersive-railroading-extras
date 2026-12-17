package com.dogpound.railmap.track9;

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
 * Batch 9 track works products (metadata = ordinal, append only). Rails are NOT here: the rail mill makes the factory's
 * own Steel Rail Section (irRail) and Rail Lengths (depot spare) with a qm8 mill certificate. These are what the sleeper
 * plant and the turnout shop make; each carries its production record in NBT ("t9rec", shown in the tooltip).
 */
public class ItemTrack9 extends Item {
    public enum Prod {
        CONCRETE_SLEEPER("t9_concrete_sleeper", "Prestressed Concrete Sleeper", "Long-line pretensioned monoblock sleeper with cast-in rail shoulders. Immersive Railroading track and the track layers take it (irTie)", "irTie"),
        MN_FROG("t9_mn_frog", "Cast Manganese Crossing (Frog)", "Hadfield austenitic manganese steel, solution annealed + water quenched - the crossing nose of a turnout", "railFrog"),
        SWITCH_BLADE("t9_switch_blade", "Planed Switch Blade", "A rail planed to the switch toe taper - two go into every turnout", "railSwitchBlade"),
        TURNOUT_PANEL("t9_turnout_panel", "Turnout Panel", "A complete switch + crossing assembled and tested on the layout bed: blades, stock rails, frog, check rails, bearers", "railTurnout");
        public final String id, label, tip, ore;
        Prod(String id, String label, String tip, String ore) { this.id = id; this.label = label; this.tip = tip; this.ore = ore; }
    }

    public ItemTrack9() {
        setRegistryName(RailMap.MODID, "track9");
        setTranslationKey(RailMap.MODID + ".track9");
        setHasSubtypes(true);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static Prod of(ItemStack s) { Prod[] p = Prod.values(); return p[Math.min(p.length - 1, Math.max(0, s.getMetadata()))]; }
    public static boolean is(ItemStack s, Prod p) { return !s.isEmpty() && s.getItem() instanceof ItemTrack9 && s.getMetadata() == p.ordinal(); }

    public static ItemStack make(Prod p, int n) { return Track9Registry.item == null ? ItemStack.EMPTY : new ItemStack(Track9Registry.item, n, p.ordinal()); }

    /** a product with its record and a class / grade shown in the name */
    public static ItemStack make(Prod p, int n, String grade, String record) {
        ItemStack s = make(p, n);
        if (s.isEmpty()) return s;
        stamp(s, grade, record);
        return s;
    }

    /** writes our record onto any stack (rails from the mill too) */
    public static void stamp(ItemStack s, String grade, String record) {
        if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound());
        s.getTagCompound().setString("t9grade", grade);
        s.getTagCompound().setString("t9rec", record);
    }

    public static String grade(ItemStack s) { return s.hasTagCompound() ? s.getTagCompound().getString("t9grade") : ""; }

    @Override public String getItemStackDisplayName(ItemStack s) { String g = grade(s); return of(s).label + (g.isEmpty() ? "" : " (" + g + ")"); }
    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (Prod p : Prod.values()) l.add(new ItemStack(this, 1, p.ordinal())); }
    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        t.add("§7" + of(s).tip);
        if (s.hasTagCompound() && s.getTagCompound().hasKey("t9rec")) for (String l : s.getTagCompound().getString("t9rec").split("\n")) t.add("§b" + l);
    }
}
