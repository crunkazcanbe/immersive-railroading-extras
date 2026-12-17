package com.dogpound.railmap.shop7;

import com.dogpound.railmap.depot.ItemSpare;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

/**
 * Parts washing chemistry (#77) and what it means for remanufacture. How clean a part comes out of the washer:
 * <pre>
 *   chemistry  NEUTRAL 0.55   ALKALINE 0.80   CAUSTIC 0.92
 *   x temp     40 C 0.75      60 C 0.90       80 C 1.00
 *   x time     SHORT 0.75     NORMAL 0.92     LONG 1.00
 *   x spray    LOW 0.88       HIGH 1.00
 *   x dosing   detergent % / 2 % (at most 1; a bath of plain water still does 0.4)
 *   x bath     1 - oil contamination / 2         x no rinse 0.9 (detergent film left on)
 * </pre>
 * Damage (config washerDamage): caustic destroys electronic cards and alkaline at 80 C costs them 10 %; caustic
 * etches light alloy (traction motor end shields, power-unit pistons) 8 %; a part not DRIED is wet - steel flash-rusts
 * (3 %) and a wet card fails its insulation test. At the Remanufacturing Bench a clean core is measured more precisely
 * (uncFactor) and a properly cleaned one shows its real, slightly better condition once the scale is off (condBonus).
 */
public final class Washer {
    private Washer() {}

    public static final String[] CHEM = {"NEUTRAL", "ALKALINE", "CAUSTIC"};
    public static final int[] TEMP = {40, 60, 80};
    public static final String[] TIME = {"SHORT", "NORMAL", "LONG"};

    public static double clean(int chem, int temp, int time, boolean highPress, double detPct, double oil, boolean rinse) {
        double c = new double[]{0.55, 0.80, 0.92}[chem] * new double[]{0.75, 0.90, 1.0}[temp] * new double[]{0.75, 0.92, 1.0}[time] * (highPress ? 1 : 0.88);
        c *= Math.max(0.4, Math.min(1, detPct / 2));
        c *= 1 - Math.max(0, Math.min(1, oil)) / 2;
        if (!rinse) c *= 0.9;
        return Math.max(0, Math.min(1, c));
    }

    static boolean electronic(ItemSpare.Spare s) { return s == ItemSpare.Spare.CONTROL_CARD || s == ItemSpare.Spare.SIGNAL_MODULE; }
    static boolean alloy(ItemSpare.Spare s) { return s == ItemSpare.Spare.TRACTION_MOTOR || s == ItemSpare.Spare.POWER_KIT; }
    /** how dirty it makes the bath (oil contamination % per part) */
    static double dirt(ItemStack s) {
        if (!(s.getItem() instanceof ItemSpare)) return 0.5 * s.getCount();
        ItemSpare.Spare p = ItemSpare.of(s);
        double k = ItemSpare.isCore(s) ? 2 : 0.3;
        if (p == ItemSpare.Spare.TRACTION_MOTOR || p == ItemSpare.Spare.POWER_KIT || p == ItemSpare.Spare.BOGIE_BAD || p == ItemSpare.Spare.WHEELSET || p == ItemSpare.Spare.AXLE_BEARING) k *= 2;
        return k * s.getCount();
    }

    /** wash one stack: stamps it, applies any damage; returns a note for the log ("" = nothing special) */
    static String apply(ItemStack s, double clean, int chem, int temp, boolean dried) {
        if (!(s.getItem() instanceof ItemSpare)) return "";
        ItemSpare.Spare p = ItemSpare.of(s);
        if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound());
        NBTTagCompound t = s.getTagCompound();
        t.setFloat("wash", (float) Math.max(clean, t.getFloat("wash")));
        t.setBoolean("wet", !dried);
        String note = "";
        float loss = 0;
        if (Shop7Config.washerDamage) {
            if (electronic(p) && chem == 2) { loss = 60; note = "CAUSTIC DESTROYED " + p.label.toUpperCase(java.util.Locale.ROOT); }
            else if (electronic(p) && chem == 1 && temp == 2) { loss = 10; note = "HOT ALKALINE HARMED " + p.label.toUpperCase(java.util.Locale.ROOT); }
            else if (alloy(p) && chem == 2) { loss = 8; note = "CAUSTIC ETCHED THE ALLOY OF " + p.label.toUpperCase(java.util.Locale.ROOT); }
            if (!dried && !electronic(p)) { loss += 3; if (note.isEmpty()) note = "NOT DRIED - FLASH RUST"; }
        }
        if (loss > 0) {
            if (t.hasKey("core")) t.setFloat("core", Math.max(0, t.getFloat("core") - loss));
            else if (electronic(p)) { if (loss >= 50) t.setBoolean("wdmg", true); else t.setFloat("wcond", Math.max(0, (t.hasKey("wcond") ? t.getFloat("wcond") : 100) - loss)); }
        }
        return note;
    }

    // ---- the Remanufacturing Bench (asset/TileReman) asks these about the core it inspects ----------------------------
    /** inspection uncertainty multiplier: a clean core is measured more precisely (down to half) */
    public static double uncFactor(ItemStack s) {
        if (!s.hasTagCompound() || !s.getTagCompound().hasKey("wash")) return 1;
        return 1 - 0.5 * s.getTagCompound().getFloat("wash");
    }

    /** condition the inspection finds over the dirty reading: scale and grime off (up to +4 %), wet steel rusted already counted */
    public static double condBonus(ItemStack s) {
        if (!s.hasTagCompound() || !s.getTagCompound().hasKey("wash")) return 0;
        double w = s.getTagCompound().getFloat("wash");
        return w > 0.6 ? (w - 0.6) * 10 : 0;
    }
}
