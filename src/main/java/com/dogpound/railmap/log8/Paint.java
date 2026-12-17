package com.dogpound.railmap.log8;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import java.util.Locale;

/**
 * Paint shop maths (batch 8 #20): pigment mixing by Kubelka-Munk (each pigment absorbs part of the spectrum, white
 * scatters - a thin real model of how mixed paint looks), film thickness, and what a coat of paint does to an item:
 * leather is dyed, IR Extras containers take the colour, wool / carpet / glass / clay / concrete take the nearest dye
 * colour, and everything painted carries its coat (colour, dry film thickness, wet or cured) in its NBT and lore.
 */
public final class Paint {
    private Paint() {}

    /** pigment tanks: cyan, magenta, yellow, black, white */
    public static final String[] PIG = {"CYAN", "MAGENTA", "YELLOW", "BLACK", "WHITE"};
    /** absorption per pigment in R, G, B (K) */
    static final double[][] ABS = {{3.0, 0.12, 0.05}, {0.06, 3.0, 0.30}, {0.02, 0.08, 3.0}, {4.0, 4.0, 4.0}, {0.01, 0.01, 0.02}};
    static final double[] SCAT = {1.0, 1.0, 1.0, 0.25, 3.0};

    /** the colour of a mix (parts of C, M, Y, K, W) as 0xRRGGBB; all zero = a clear coat (white-ish) */
    public static int mix(int[] parts) {
        double tot = 0;
        for (int p : parts) tot += Math.max(0, p);
        if (tot <= 0) return 0xF4F4F0;
        double[] rgb = new double[3];
        for (int ch = 0; ch < 3; ch++) {
            double k = 0, s = 0;
            for (int i = 0; i < 5; i++) { double c = Math.max(0, parts[i]) / tot; k += c * ABS[i][ch]; s += c * SCAT[i]; }
            double ks = k / Math.max(1e-6, s);
            double r = 1 + ks - Math.sqrt(ks * ks + 2 * ks);                 // reflectance of an opaque film (Kubelka-Munk)
            rgb[ch] = Math.pow(Math.max(0, Math.min(1, r)), 0.8);            // a little lift toward screen brightness
        }
        return ((int) Math.round(rgb[0] * 255) << 16) | ((int) Math.round(rgb[1] * 255) << 8) | (int) Math.round(rgb[2] * 255);
    }

    public static String hex(int rgb) { return String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF); }

    /** dry film thickness quality: 0 THIN (under 60 um), 1 OK, 2 RUNS / SAGS (over 150 um) */
    public static int quality(double dft) { return dft < 60 ? 0 : dft > 150 ? 2 : 1; }
    public static final String[] QUAL = {"THIN", "OK", "RUNS"};

    /** litres of pigment one dye item gives, per tank (index into PIG), or null if it is not a pigment */
    public static double[] pigment(ItemStack s) {
        if (s.isEmpty()) return null;
        double l = Log8Config.litresPerDye;
        if (s.getItem() == Items.DYE) {
            return switch (EnumDyeColor.byDyeDamage(s.getMetadata())) {
                case CYAN -> new double[]{l, 0, 0, 0, 0};
                case MAGENTA -> new double[]{0, l, 0, 0, 0};
                case YELLOW -> new double[]{0, 0, l, 0, 0};
                case BLACK -> new double[]{0, 0, 0, l, 0};
                case WHITE -> new double[]{0, 0, 0, 0, l};
                case RED -> new double[]{0, l / 2, l / 2, 0, 0};
                case BLUE -> new double[]{l / 2, l / 2, 0, 0, 0};
                case GREEN -> new double[]{l / 2, 0, l / 2, 0, 0};
                case ORANGE -> new double[]{0, l / 4, l * 3 / 4, 0, 0};
                case PURPLE -> new double[]{l / 4, l * 3 / 4, 0, 0, 0};
                case LIGHT_BLUE -> new double[]{l / 2, 0, 0, 0, l / 2};
                case PINK -> new double[]{0, l / 2, 0, 0, l / 2};
                case LIME -> new double[]{l / 4, 0, l / 4, 0, l / 2};
                case GRAY -> new double[]{0, 0, 0, l / 2, l / 2};
                case SILVER -> new double[]{0, 0, 0, l / 4, l * 3 / 4};
                case BROWN -> new double[]{0, l / 3, l / 3, l / 3, 0};
            };
        }
        if (s.getItem() == Items.REDSTONE) return new double[]{0, l / 2, l / 2, 0, 0};
        if (s.getItem() == Items.COAL) return new double[]{0, 0, 0, l, 0};
        if (s.getItem() == Items.QUARTZ) return new double[]{0, 0, 0, 0, l};
        return null;
    }

    /** the nearest dye colour to an rgb */
    public static EnumDyeColor nearestDye(int rgb) {
        EnumDyeColor best = EnumDyeColor.WHITE; double bd = Double.MAX_VALUE;
        for (EnumDyeColor d : EnumDyeColor.values()) {
            int c = d.getColorValue();
            double dr = ((c >> 16) & 255) - ((rgb >> 16) & 255), dg = ((c >> 8) & 255) - ((rgb >> 8) & 255), db = (c & 255) - (rgb & 255);
            double dist = dr * dr * 0.3 + dg * dg * 0.59 + db * db * 0.11;
            if (dist < bd) { bd = dist; best = d; }
        }
        return best;
    }

    static boolean dyedByMeta(Item i) {
        return i == Item.getItemFromBlock(Blocks.WOOL) || i == Item.getItemFromBlock(Blocks.CARPET) || i == Item.getItemFromBlock(Blocks.STAINED_GLASS)
                || i == Item.getItemFromBlock(Blocks.STAINED_GLASS_PANE) || i == Item.getItemFromBlock(Blocks.STAINED_HARDENED_CLAY)
                || i == Item.getItemFromBlock(Blocks.CONCRETE) || i == Item.getItemFromBlock(Blocks.CONCRETE_POWDER);
    }

    /** a coat of paint on a stack (a new stack; wet) */
    public static ItemStack coat(ItemStack in, int rgb, double dft) {
        ItemStack s = in.copy();
        Item i = s.getItem();
        if (i == Item.getItemFromBlock(Blocks.HARDENED_CLAY)) s = new ItemStack(Blocks.STAINED_HARDENED_CLAY, s.getCount(), 0);
        else if (i == Item.getItemFromBlock(Blocks.GLASS)) s = new ItemStack(Blocks.STAINED_GLASS, s.getCount(), 0);
        else if (i == Item.getItemFromBlock(Blocks.GLASS_PANE)) s = new ItemStack(Blocks.STAINED_GLASS_PANE, s.getCount(), 0);
        i = s.getItem();
        if (dyedByMeta(i)) s.setItemDamage(nearestDye(rgb).getMetadata());
        if (i instanceof ItemArmor a && a.getArmorMaterial() == ItemArmor.ArmorMaterial.LEATHER) a.setColor(s, rgb & 0xFFFFFF);
        if (com.dogpound.railmap.item.ItemContainer.is(s)) { if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound()); s.getTagCompound().setInteger("col", rgb & 0xFFFFFF); }
        NBTTagCompound t = s.hasTagCompound() ? s.getTagCompound() : new NBTTagCompound();
        NBTTagCompound p = new NBTTagCompound();
        p.setInteger("rgb", rgb & 0xFFFFFF); p.setDouble("dft", dft); p.setInteger("q", quality(dft)); p.setDouble("cure", 0); p.setBoolean("wet", true);
        t.setTag("irxPaint", p);
        s.setTagCompound(t);
        lore(s);
        return s;
    }

    public static NBTTagCompound coatOf(ItemStack s) { return !s.isEmpty() && s.hasTagCompound() && s.getTagCompound().hasKey("irxPaint") ? s.getTagCompound().getCompoundTag("irxPaint") : null; }
    public static boolean wet(ItemStack s) { NBTTagCompound p = coatOf(s); return p != null && p.getBoolean("wet"); }

    /** cure a wet coat for one second at temp (C): cure-equivalent seconds double every 10 C over 180 (Arrhenius-ish). true = changed */
    public static boolean cure(ItemStack s, double temp) {
        NBTTagCompound p = coatOf(s);
        if (p == null || temp < 120) return false;
        double rate = Math.pow(2, (temp - 180) / 10.0);
        double c = p.getDouble("cure") + rate;
        p.setDouble("cure", c);
        boolean was = p.getBoolean("wet");
        if (c >= Log8Config.cureSeconds) p.setBoolean("wet", false);
        if (Log8Config.overbake && (c >= Log8Config.cureSeconds * 3 || temp > 235) && !p.getBoolean("over")) {
            p.setBoolean("over", true);
            int rgb = p.getInteger("rgb");
            int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
            r = Math.min(255, (int) (r * 0.95 + 12)); g = (int) (g * 0.9 + 6); b = (int) (b * 0.7);                        // yellowed, browned
            rgb = (r << 16) | (g << 8) | b;
            p.setInteger("rgb", rgb);
            if (s.getItem() instanceof ItemArmor a && a.getArmorMaterial() == ItemArmor.ArmorMaterial.LEATHER) a.setColor(s, rgb);
            if (com.dogpound.railmap.item.ItemContainer.is(s)) s.getTagCompound().setInteger("col", rgb);
        }
        if (was != p.getBoolean("wet") || p.getBoolean("over")) lore(s);
        return true;
    }

    static void lore(ItemStack s) {
        NBTTagCompound p = coatOf(s);
        if (p == null) return;
        NBTTagCompound disp = s.getTagCompound().getCompoundTag("display");
        NBTTagList l = new NBTTagList();
        l.appendTag(new NBTTagString(String.format(Locale.ROOT, "§7Paint %s · %.0f µm DFT · %s", hex(p.getInteger("rgb")), p.getDouble("dft"), QUAL[Math.max(0, Math.min(2, p.getInteger("q")))])));
        l.appendTag(new NBTTagString(p.getBoolean("wet") ? "§eWET - cure it in a Curing Oven" : p.getBoolean("over") ? "§6Cured - OVERBAKED (yellowed)" : "§aCured"));
        disp.setTag("Lore", l);
        s.getTagCompound().setTag("display", disp);
    }
}
