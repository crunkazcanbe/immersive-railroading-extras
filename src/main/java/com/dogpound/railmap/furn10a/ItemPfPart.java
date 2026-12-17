package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.factory.ore.FactoryTab;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;
import net.minecraftforge.oredict.OreDictionary;

import java.util.List;

/**
 * Batch 10 A furniture parts (requested feature): what the sawmill, the lathe + CNC,
 * the finishing line, the upholstery shop and the glass shop make. Each answers to an ore-dictionary name pfPart&lt;Name&gt;
 * (and a per-variant name such as pfPartLumberOak, pfPartFinishWalnut, pfPartCushionRed) - Pride Furniture's
 * Furniture Workbench matches by those names only, so neither mod needs the other. NBT "pf" carries the grade (A / B),
 * the line that made it and, once finished, the finish colour ("fin") - ore matching ignores NBT.
 */
public class ItemPfPart extends Item {
    public static final String[] WOODS = {"Oak", "Spruce", "Birch", "Jungle", "Acacia", "DarkOak"};
    public static final String[] FINISHES = {"Oak", "Walnut", "White", "Navy", "Sage", "Black", "Cherry", "Shabby"};
    public static final int[] FINISH_RGB = {0xB8864B, 0x5A3A22, 0xF2F0EA, 0x23315A, 0x9CAF88, 0x1C1C1E, 0x8E2E24, 0xD8D2C4};
    public static final String[] FABRICS = {"White", "Orange", "Magenta", "LightBlue", "Yellow", "Lime", "Pink", "Gray", "LightGray", "Cyan", "Purple", "Blue",
            "Brown", "Green", "Red", "Black", "Leather"};
    public static final int[] FABRIC_RGB = {0xE9ECEC, 0xF07613, 0xBD44B3, 0x3AAFD9, 0xF8C627, 0x70B919, 0xED8DAC, 0x3E4447, 0x8E8E86, 0x158991, 0x792AAC, 0x35399D,
            0x724728, 0x546D1B, 0xA12722, 0x141519, 0x7A4A28};
    public static final int[] WOOD_RGB = {0xB8945F, 0x7A5A34, 0xD7C185, 0xB1805A, 0xBA6337, 0x4F3218};

    /** one variant (= one meta): family (ore name pfPart + family), variant suffix ("" = none), label, tooltip, colour */
    public static final class Var {
        public final int meta;
        public final String family, suffix, id, label, tip;
        public final int rgb;
        Var(int meta, String family, String suffix, String label, String tip, int rgb) {
            this.meta = meta; this.family = family; this.suffix = suffix; this.label = label; this.tip = tip; this.rgb = rgb;
            this.id = "pf_" + snake(family) + (suffix.isEmpty() ? "" : "_" + snake(suffix));
        }
        public String ore() { return "pfPart" + family; }
        public String oreVariant() { return suffix.isEmpty() ? null : "pfPart" + family + suffix; }
    }

    public static final List<Var> VARS = new java.util.ArrayList<>();
    public static int LUMBER, BOARD, PLYWOOD, MDF, LEG, SPINDLE, TRIM, DRAWER, DOOR, FINISH, CUSHION, MATTRESS, FOAM, GLASS, TEMPERED, MIRROR;

    private static int add(String fam, String suf, String label, String tip, int rgb) { VARS.add(new Var(VARS.size(), fam, suf, label, tip, rgb)); return VARS.size() - 1; }

    static {
        LUMBER = VARS.size();
        for (int i = 0; i < WOODS.length; i++) add("Lumber", WOODS[i], spaced(WOODS[i]) + " Lumber", "Rough-sawn, edged lumber off the Sawmill headrig", WOOD_RGB[i]);
        BOARD = add("Board", "", "Planed Board", "Edged, planed four sides (S4S) on the Sawmill planer", 0xD2B07A);
        PLYWOOD = add("Plywood", "", "Plywood Sheet", "Cross-banded veneers glued and pressed, cut to size on the panel saw", 0xC9A86E);
        MDF = add("MDF", "", "MDF Panel", "Medium-density fibreboard: sawdust fibre + resin, hot-pressed and cut on the panel saw", 0xA88A62);
        LEG = add("Leg", "", "Turned Leg", "Turned on the wood lathe from a lumber blank", 0xB08A58);
        SPINDLE = add("Spindle", "", "Turned Spindle", "Thin turned spindle (chair backs, rails, balusters)", 0xC09A66);
        TRIM = add("CarvedTrim", "", "Carved Trim", "Profile moulding carved on the CNC router from a G-code program", 0xB89060);
        DRAWER = add("DrawerBox", "", "Drawer Box", "Four sides + bottom, dovetailed or dadoed on the CNC router", 0xC8A070);
        DOOR = add("DoorPanel", "", "Door Panel", "Raised or shaker door panel routed on the CNC", 0xB89468);
        FINISH = VARS.size();
        for (int i = 0; i < FINISHES.length; i++) add("Finish", FINISHES[i], spaced(FINISHES[i]) + " Finish (can)", "Stain / paint mixed by weight on the finishing line scale", FINISH_RGB[i]);
        CUSHION = VARS.size();
        for (int i = 0; i < FABRICS.length; i++) add("Cushion", FABRICS[i], spaced(FABRICS[i]) + " Cushion", "Foam core, cut and sewn cover, stuffed on the upholstery line", FABRIC_RGB[i]);
        MATTRESS = add("Mattress", "", "Mattress", "Bonnell coil spring unit, foam layers and a quilted cover", 0xE8E4EE);
        FOAM = add("Foam", "", "Foam Block", "Polyurethane foam poured, risen and cured on the foam line", 0xF2E6A8);
        GLASS = add("GlassPanel", "", "Glass Panel", "Cut and edge-ground annealed glass", 0xBFE4EC);
        TEMPERED = add("TemperedGlass", "", "Tempered Glass", "Toughened in the tempering furnace and air quench (safety glass)", 0x9FD4E4);
        MIRROR = add("Mirror", "", "Mirror", "Silvered, copper-coated and back-painted glass", 0xDCE6EE);
    }

    static String snake(String s) { return s.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT); }
    static String spaced(String s) { return s.replaceAll("([a-z])([A-Z])", "$1 $2"); }

    public ItemPfPart() {
        setRegistryName(RailMap.MODID, "pf_part");
        setTranslationKey(RailMap.MODID + ".pf_part");
        setHasSubtypes(true);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    public static Var of(ItemStack s) { return VARS.get(Math.max(0, Math.min(VARS.size() - 1, s.getMetadata()))); }
    public static boolean is(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemPfPart; }
    public static boolean fam(ItemStack s, String family) { return is(s) && of(s).family.equals(family); }

    /** a part of this meta, graded, stamped with the line that made it */
    public static ItemStack make(int meta, int n, String grade, String line) {
        if (F10aRegistry.part == null) return ItemStack.EMPTY;
        ItemStack s = new ItemStack(F10aRegistry.part, n, meta);
        NBTTagCompound t = new NBTTagCompound();
        t.setString("g", grade);
        t.setString("line", line);
        NBTTagCompound root = new NBTTagCompound();
        root.setTag("pf", t);
        s.setTagCompound(root);
        return s;
    }

    public static NBTTagCompound rec(ItemStack s) { return !s.isEmpty() && s.hasTagCompound() && s.getTagCompound().hasKey("pf") ? s.getTagCompound().getCompoundTag("pf") : null; }
    public static String grade(ItemStack s) { NBTTagCompound r = rec(s); return r == null ? "" : r.getString("g"); }
    public static String finish(ItemStack s) { NBTTagCompound r = rec(s); return r == null ? "" : r.getString("fin"); }

    /** wooden parts the finishing line takes */
    public static boolean wooden(ItemStack s) {
        if (!is(s)) return false;
        String f = of(s).family;
        return f.equals("Lumber") || f.equals("Board") || f.equals("Plywood") || f.equals("MDF") || f.equals("Leg") || f.equals("Spindle")
                || f.equals("CarvedTrim") || f.equals("DrawerBox") || f.equals("DoorPanel");
    }

    public static void registerOres() {
        if (F10aRegistry.part == null) return;
        for (Var v : VARS) {
            ItemStack s = new ItemStack(F10aRegistry.part, 1, v.meta);
            OreDictionary.registerOre(v.ore(), s);
            if (v.oreVariant() != null) OreDictionary.registerOre(v.oreVariant(), s);
        }
    }

    @Override public String getItemStackDisplayName(ItemStack s) {
        String g = grade(s), f = finish(s);
        return of(s).label + (f.isEmpty() ? "" : " (" + f + ")") + (g.isEmpty() ? "" : " [" + g + "]");
    }

    @Override public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> l) { if (isInCreativeTab(tab)) for (Var v : VARS) l.add(new ItemStack(this, 1, v.meta)); }

    @Override public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag fl) {
        Var v = of(s);
        t.add("§7" + v.tip);
        t.add("§8ore: " + v.ore() + (v.oreVariant() == null ? "" : ", " + v.oreVariant()));
        NBTTagCompound r = rec(s);
        if (r == null) return;
        if (!r.getString("g").isEmpty()) t.add((r.getString("g").equals("A") ? "§aGrade A" : "§eGrade B") + " §7- " + r.getString("line"));
        if (!r.getString("fin").isEmpty()) t.add("§bFinished: " + r.getString("fin") + " §7(" + r.getString("finq") + ")");
        if (!r.getString("note").isEmpty()) t.add("§8" + r.getString("note"));
    }
}
