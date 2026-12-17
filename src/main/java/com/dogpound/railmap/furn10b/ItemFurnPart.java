package com.dogpound.railmap.furn10b;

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
 * Batch 10 B furniture parts (metal + hardware, stone, porcelain, electronics). Pride Furniture's Furniture Workbench
 * (realisticParts) and the Furniture Final Assembly Line want them by ore name only (pfPart*), so any other mod's part
 * registered under the same name works too. Each part made by a batch 10 B shop carries its QC record in NBT.
 * Append only: metadata = ordinal.
 */
public class ItemFurnPart extends Item {
    public enum Part {
        METAL_SHELL("pf_metal_shell", "Appliance Metal Shell", "Sheared, punched, press-brake bent and spot-welded steel cabinet - fridges, stoves, washers", "pfPartMetalShell"),
        HINGE("pf_hinge", "Concealed Cabinet Hinge", "35 mm cup hinge: punched, curled and riveted at the sheet metal shop", "pfPartHinge"),
        SLIDE("pf_slide", "Ball-Bearing Drawer Slide", "Roll-formed full-extension slide with a ball cage", "pfPartSlide"),
        KNOB_BRASS("pf_knob_brass", "Brass Cabinet Knob", "Zinc die-cast knob, brass plated", "pfPartKnob", "pfPartKnobBrass"),
        KNOB_CHROME("pf_knob_chrome", "Chrome Cabinet Knob", "Zinc die-cast knob, nickel + bright chrome plated", "pfPartKnob", "pfPartKnobChrome"),
        KNOB_BLACK("pf_knob_black", "Matte Black Cabinet Knob", "Zinc die-cast knob, black oxide + lacquer", "pfPartKnob", "pfPartKnobBlack"),
        CT_GRANITE("pf_ct_granite", "Granite Countertop Slab", "Bridge-sawn, edge-profiled and polished granite", "pfPartCountertop", "pfPartCountertopGranite"),
        CT_MARBLE("pf_ct_marble", "Marble Countertop Slab", "Bridge-sawn, edge-profiled and polished marble", "pfPartCountertop", "pfPartCountertopMarble"),
        CT_QUARTZ("pf_ct_quartz", "Quartz Countertop Slab", "Engineered quartz, sawn and polished", "pfPartCountertop", "pfPartCountertopQuartz"),
        CT_BUTCHER("pf_ct_butcher", "Butcher Block Countertop", "Edge-glued hardwood staves, sanded and oiled", "pfPartCountertop", "pfPartCountertopButcher"),
        CT_BLACK("pf_ct_black", "Black Granite Countertop Slab", "Absolute black, polished to a mirror", "pfPartCountertop", "pfPartCountertopBlack"),
        CT_WHITE("pf_ct_white", "White Solid-Surface Countertop", "White quartz-acrylic solid surface", "pfPartCountertop", "pfPartCountertopWhite"),
        CT_CONCRETE("pf_ct_concrete", "Polished Concrete Countertop", "Cast concrete slab, ground and sealed", "pfPartCountertop", "pfPartCountertopConcrete"),
        PORC_TOILET("pf_porc_toilet", "Vitreous China Toilet Bowl", "Slip-cast, dried, glazed and fired at 1250 °C", "pfPartPorcelain", "pfPartPorcelainToilet"),
        PORC_SINK("pf_porc_sink", "Vitreous China Sink Basin", "Slip-cast, dried, glazed and fired at 1250 °C", "pfPartPorcelain", "pfPartPorcelainSink"),
        PORC_TUB("pf_porc_tub", "Porcelain Bathtub Shell", "Large slip-cast tub shell, glazed and fired", "pfPartPorcelain", "pfPartPorcelainTub"),
        TILE("pf_tile", "Glazed Porcelain Tile", "Dust-pressed porcelain tile, glazed and fired", "pfPartTile"),
        PCB("pf_pcb", "Appliance Control Board", "SMT-placed, reflow-soldered and in-circuit tested", "pfPartBoardPCB"),
        SCREEN("pf_screen", "LCD Display Module", "LCD glass bonded to its driver flex (ACF), backlight fitted", "pfPartScreen"),
        MOTOR("pf_motor", "Appliance Motor", "Wound, varnished and hipot-tested induction motor", "pfPartMotor"),
        HEATER("pf_heater", "Heating Element", "Nichrome coil in a sheathed element - wattage tested at 240 V", "pfPartHeatingElement"),
        COMPRESSOR("pf_compressor", "Refrigeration Compressor", "Hermetic reciprocating compressor, brazed, evacuated, charged and leak tested", "pfPartCompressor");
        public final String id, label, tip;
        public final String[] ores;
        Part(String id, String label, String tip, String... ores) { this.id = id; this.label = label; this.tip = tip; this.ores = ores; }
    }

    public ItemFurnPart() {
        setRegistryName(RailMap.MODID, "furn10b_part");
        setTranslationKey(RailMap.MODID + ".furn10b_part");
        setHasSubtypes(true);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static Part of(ItemStack s) { Part[] p = Part.values(); return p[Math.min(p.length - 1, Math.max(0, s.getMetadata()))]; }

    public static boolean is(ItemStack s, Part p) { return !s.isEmpty() && s.getItem() instanceof ItemFurnPart && of(s) == p; }

    public static ItemStack make(Part p, int n) { return F10bRegistry.part == null ? ItemStack.EMPTY : new ItemStack(F10bRegistry.part, n, p.ordinal()); }

    /** a part with its QC grade (A / B; the measured values stay in the shop's QC log so parts of a grade stack) */
    public static ItemStack make(Part p, String grade) {
        ItemStack s = make(p, 1);
        if (s.isEmpty()) return s;
        NBTTagCompound t = new NBTTagCompound();
        t.setString("f10grade", grade);
        s.setTagCompound(t);
        return s;
    }

    @Override public String getItemStackDisplayName(ItemStack s) {
        String g = s.hasTagCompound() ? s.getTagCompound().getString("f10grade") : "";
        return of(s).label + (g.isEmpty() ? "" : " (grade " + g + ")");
    }
    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (Part p : Part.values()) l.add(new ItemStack(this, 1, p.ordinal())); }
    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        t.add("§7" + of(s).tip);
        t.add("§8Furniture part: " + String.join(", ", of(s).ores));
        if (s.hasTagCompound() && s.getTagCompound().hasKey("f10grade")) t.add("§bQC grade " + s.getTagCompound().getString("f10grade") + (s.getTagCompound().getString("f10grade").equals("A") ? " - first quality" : " - in tolerance, cosmetic marks"));
    }
}
