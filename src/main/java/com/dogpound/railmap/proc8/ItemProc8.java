package com.dogpound.railmap.proc8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;

import java.util.List;

/** What the batch 8 C process plants make (one item, a subtype each). */
public class ItemProc8 extends Item {
    public enum P {
        FLOAT_GLASS("float_glass", "Float Glass Sheet", "From the Glass Float Line: flat, annealed soda-lime glass. Cuts into panes or glass blocks"),
        CLINKER("clinker", "Cement Clinker", "Out of the rotary kiln's cooler: grind it with a little gypsum into cement"),
        CEMENT("portland_cement", "Portland Cement (bag)", "From the cement mill: + sand + gravel = concrete powder"),
        PAPER_ROLL("paper_roll", "Paper Roll", "A reel off the paper machine: cut it into 16 sheets of paper"),
        PELLETS("plastic_pellets", "Plastic Pellets", "Polymer from the Chemical Reactor: the moulding shop's resin"),
        HOUSING("plastic_housing", "Moulded Plastic Housing", "Injection moulded: control panels, lamp bodies, hand-held radios"),
        GEAR("plastic_gear", "Moulded Plastic Gear", "Injection moulded: quiet gear trains, meters, clocks"),
        PIPE("plastic_pipe", "Plastic Pipe (6 m)", "Extruded HDPE pressure pipe: water mains and cable ducts");

        public final String id, label, tip;
        P(String id, String label, String tip) { this.id = id; this.label = label; this.tip = tip; }
    }

    public ItemProc8() {
        setRegistryName(RailMap.MODID, "proc8_product");
        setTranslationKey(RailMap.MODID + ".proc8_product");
        setHasSubtypes(true);
        setCreativeTab(RailMapTab.INSTANCE);
    }

    public static P of(ItemStack s) { P[] v = P.values(); return v[Math.max(0, Math.min(v.length - 1, s.getMetadata()))]; }

    public static ItemStack make(P p, int n) { return new ItemStack(Proc8Registry.product, n, p.ordinal()); }

    public static boolean is(ItemStack s, P p) { return !s.isEmpty() && s.getItem() == Proc8Registry.product && s.getMetadata() == p.ordinal(); }

    @Override public String getTranslationKey(ItemStack s) { return "item." + RailMap.MODID + ".proc8_" + of(s).id; }

    @Override
    public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> items) {
        if (isInCreativeTab(tab)) for (P p : P.values()) items.add(new ItemStack(this, 1, p.ordinal()));
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) { t.add("§7" + of(s).tip); }
}
