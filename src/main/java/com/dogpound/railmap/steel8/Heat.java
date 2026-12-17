package com.dogpound.railmap.steel8;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Batch 8 A steelworks: one heat of liquid steel in a ladle - its mass, temperature and chemistry - and the steel grades
 * the shop makes. Lives in the Steel Ladle item's NBT ("heat"), so it travels with the ladle on the crane.
 * <p>
 * Mass: one game unit = 144 mB = one ingot = {@link #UNIT_T} tonnes on the screens (a full 24-unit ladle is a 99 t heat).
 * Chemistry in weight %, oxygen and nitrogen in ppm. Liquidus from the usual empirical formula; steel below its liquidus
 * freezes in the ladle (a skull).
 */
public final class Heat {
    private Heat() {}

    public static final double UNIT_T = 4.125;          // tonnes per unit of steel
    public static final int MB = 144;                   // mB per unit
    public static final int CAP_UNITS = 24;             // a full ladle: 24 units = 99 t
    public static final double CP = 0.82;               // kJ/kg K, liquid steel

    /** a steel grade: aim chemistry windows, the cast section it is made for */
    public static final class Grade {
        public final String id, name, use;
        public final double cMin, cMax, mnMin, mnMax, siMin, siMax, sMax, pMax, alMin, alMax;
        public final boolean billet;
        Grade(String id, String name, String use, boolean billet, double cMin, double cMax, double mnMin, double mnMax, double siMin, double siMax, double sMax, double pMax, double alMin, double alMax) {
            this.id = id; this.name = name; this.use = use; this.billet = billet;
            this.cMin = cMin; this.cMax = cMax; this.mnMin = mnMin; this.mnMax = mnMax; this.siMin = siMin; this.siMax = siMax; this.sMax = sMax; this.pMax = pMax; this.alMin = alMin; this.alMax = alMax;
        }
        public double cAim() { return (cMin + cMax) / 2; }
        public double mnAim() { return (mnMin + mnMax) / 2; }
        public double siAim() { return (siMin + siMax) / 2; }
        public double alAim() { return (alMin + alMax) / 2; }
        /** liquidus of the aim chemistry */
        public double liquidus() { return Heat.liquidus(cAim(), siAim(), mnAim(), pMax / 2, sMax / 2); }
        /** BOF blow-end aim: carbon a little under the grade's minimum (the LF recarburises), temperature for the route */
        public double blowEndC() { return Math.max(0.03, Math.min(0.10, cMin * 0.6)); }
        public double tapTemp() { return liquidus() + 110; }
    }

    public static final Grade[] GRADES = {
            new Grade("DC04", "DC04 DEEP DRAW", "car body sheet", false, 0.00, 0.06, 0.15, 0.35, 0.00, 0.03, 0.015, 0.020, 0.020, 0.060),
            new Grade("S235", "S235 STRUCTURAL", "plate, beams", false, 0.08, 0.17, 0.30, 0.80, 0.00, 0.30, 0.030, 0.030, 0.015, 0.060),
            new Grade("S355", "S355 HSLA", "bridges, wagons", false, 0.12, 0.20, 1.00, 1.60, 0.15, 0.50, 0.020, 0.025, 0.020, 0.050),
            new Grade("C45", "C45 ENGINEERING", "axles, shafts", true, 0.42, 0.50, 0.50, 0.80, 0.15, 0.40, 0.035, 0.030, 0.010, 0.040),
            new Grade("R260", "R260 RAIL", "rail (Si-killed)", true, 0.62, 0.80, 0.70, 1.20, 0.15, 0.58, 0.025, 0.025, 0.000, 0.004),
            new Grade("SAE1008", "SAE1008 WIRE ROD", "wire, mesh", true, 0.04, 0.10, 0.30, 0.50, 0.00, 0.10, 0.030, 0.030, 0.000, 0.010),
    };

    public static Grade grade(int i) { return GRADES[Math.floorMod(i, GRADES.length)]; }
    public static Grade grade(String id) { for (Grade g : GRADES) if (g.id.equals(id)) return g; return null; }

    /** liquidus °C (Fe-C-Si-Mn-P-S) */
    public static double liquidus(double c, double si, double mn, double p, double s) { return 1536 - (78 * c + 7.6 * si + 4.9 * mn + 34 * p + 30 * s); }

    /** the C-O equilibrium at steelmaking temperature: [C][O] ~ 0.0025 wt%² -> ppm O */
    public static double oxygenEq(double c) { return Math.min(1200, 25.0 / Math.max(0.02, c) * 1.0); }

    // ---- the ladle NBT ------------------------------------------------------------------------------------------
    public static NBTTagCompound of(ItemStack ladle) {
        if (ladle.isEmpty()) return new NBTTagCompound();
        NBTTagCompound t = ladle.getTagCompound();
        if (t == null) { t = new NBTTagCompound(); ladle.setTagCompound(t); }
        if (!t.hasKey("life")) t.setInteger("life", 60);
        return t;
    }

    public static int mb(ItemStack l) { return l.isEmpty() || !l.hasTagCompound() ? 0 : l.getTagCompound().getInteger("mb"); }
    public static double units(ItemStack l) { return mb(l) / (double) MB; }
    public static double tonnes(ItemStack l) { return units(l) * UNIT_T; }
    public static double temp(ItemStack l) { return l.isEmpty() || !l.hasTagCompound() ? 25 : l.getTagCompound().getDouble("t"); }
    public static boolean full(ItemStack l) { return mb(l) > 0; }
    public static boolean frozen(NBTTagCompound t) { return t.getBoolean("frozen"); }
    public static boolean frozen(ItemStack l) { return l.hasTagCompound() && l.getTagCompound().getBoolean("frozen"); }
    public static boolean hot(ItemStack l) { return full(l) || temp(l) > 400; }

    public static double liquidus(NBTTagCompound t) { return liquidus(t.getDouble("C"), t.getDouble("Si"), t.getDouble("Mn"), t.getDouble("P"), t.getDouble("S")); }

    /** a ladle loses heat standing (°C per real second, before any speed-up): covered with slag about 0.5 °C/min, bare much more */
    public static void cool(ItemStack l, double secs, boolean covered) { if (!l.isEmpty()) cool(of(l), secs, covered); }

    public static void cool(NBTTagCompound t, double secs, boolean covered) {
        double tt = t.getDouble("t");
        if (tt <= 25) return;
        if (t.getInteger("mb") <= 0) { t.setDouble("t", Math.max(25, tt - secs * 0.4)); return; }
        double tonnes = t.getInteger("mb") / (double) MB * UNIT_T;
        double rate = (covered ? 0.5 : 1.6) / 60.0 * (99 / Math.max(5, tonnes));   // small heats cool faster
        tt -= rate * secs;
        t.setDouble("t", tt);
        if (!t.getBoolean("frozen") && tt < liquidus(t) - 5) t.setBoolean("frozen", true);
    }

    /** add (or remove, negative) steel to a ladle; the new steel's chemistry / temperature mix in by mass */
    public static void pour(ItemStack l, int mb, NBTTagCompound src) {
        NBTTagCompound t = of(l);
        int have = t.getInteger("mb");
        int now = Math.max(0, have + mb);
        if (mb > 0 && src != null) {
            double a = have / (double) Math.max(1, now), b = 1 - a;
            for (String k : new String[]{"t", "C", "Mn", "Si", "S", "P", "Al", "O", "N"}) t.setDouble(k, t.getDouble(k) * a + src.getDouble(k) * b);
        }
        t.setInteger("mb", now);
        if (now == 0) { t.setBoolean("frozen", false); t.setBoolean("released", false); t.setString("grade", ""); }
    }

    /** what is out of the grade's windows (empty = in spec) */
    public static List<String> offSpec(NBTTagCompound t, Grade g) {
        List<String> l = new ArrayList<>();
        chk(l, "C", t.getDouble("C"), g.cMin, g.cMax);
        chk(l, "Mn", t.getDouble("Mn"), g.mnMin, g.mnMax);
        chk(l, "Si", t.getDouble("Si"), g.siMin, g.siMax);
        chk(l, "Al", t.getDouble("Al"), g.alMin, g.alMax);
        if (t.getDouble("S") > g.sMax) l.add(String.format(Locale.ROOT, "S %.3f > %.3f", t.getDouble("S"), g.sMax));
        if (t.getDouble("P") > g.pMax) l.add(String.format(Locale.ROOT, "P %.3f > %.3f", t.getDouble("P"), g.pMax));
        return l;
    }

    private static void chk(List<String> l, String el, double v, double lo, double hi) {
        if (v < lo - 1e-9) l.add(String.format(Locale.ROOT, "%s %.3f < %.3f", el, v, lo));
        else if (v > hi + 1e-9) l.add(String.format(Locale.ROOT, "%s %.3f > %.3f", el, v, hi));
    }

    /** the grade this chemistry actually meets (null = none): what the quality lab would certify it as */
    public static Grade classify(NBTTagCompound t) {
        for (Grade g : GRADES) if (offSpec(t, g).isEmpty()) return g;
        return null;
    }

    public static String chem(NBTTagCompound t) {
        return String.format(Locale.ROOT, "C %.3f Mn %.2f Si %.2f S %.3f P %.3f Al %.3f O %.0f N %.0f", t.getDouble("C"), t.getDouble("Mn"), t.getDouble("Si"), t.getDouble("S"), t.getDouble("P"), t.getDouble("Al"), t.getDouble("O"), t.getDouble("N"));
    }

    public static String brief(ItemStack l) {
        if (l.isEmpty()) return "no ladle";
        NBTTagCompound t = of(l);
        if (t.getInteger("mb") <= 0) return String.format(Locale.ROOT, "EMPTY ladle %.0f °C, lining %d heats", t.getDouble("t"), t.getInteger("life"));
        return String.format(Locale.ROOT, "%s %.0f t %.0f °C%s%s", t.getString("heat"), tonnes(l), t.getDouble("t"), t.getBoolean("frozen") ? " FROZEN" : "", t.getBoolean("released") ? " RELEASED " + t.getString("grade") : "");
    }

    /**
     * An addition to liquid steel (kg of material into a heat of tonnes t): FEMN / FESI / AL / COKE (recarburiser) /
     * LIME (slag only). Deoxidisers first take the dissolved oxygen (recovery falls in an undeoxidised heat), every
     * addition cools the bath a little. Returns what it did, for the log.
     */
    public static String alloy(NBTTagCompound h, String what, double kg) {
        double t = h.getInteger("mb") / (double) MB * UNIT_T;
        if (t <= 0.1) return "no steel";
        double o = h.getDouble("O"), kgt = kg / t;               // kg per tonne
        String r;
        switch (what) {
            case "AL": {
                double al = kg;                                      // 100 % Al; 1 kg Al takes 0.89 kg O
                double oKg = o * 1e-6 * t * 1000;
                double used = Math.min(al, oKg / 0.89);
                h.setDouble("O", Math.max(3, (oKg - used * 0.89) / (t * 1000) * 1e6));
                h.setDouble("Al", h.getDouble("Al") + (al - used) * 0.85 / (t * 10));
                r = String.format(Locale.ROOT, "Al %.0f kg: O %.0f -> %.0f ppm", kg, o, h.getDouble("O"));
                break;
            }
            case "FESI": {
                double rec = o > 60 ? 0.6 : 0.85;
                double si = kg * 0.75, oKg = o * 1e-6 * t * 1000, used = Math.min(si, oKg / 1.14) * (o > 60 ? 1 : 0.3);
                h.setDouble("O", Math.max(20, (oKg - used * 1.14) / (t * 1000) * 1e6));
                h.setDouble("Si", h.getDouble("Si") + (si - used) * rec / (t * 10));
                r = String.format(Locale.ROOT, "FeSi %.0f kg: Si %.2f %%", kg, h.getDouble("Si"));
                break;
            }
            case "FEMN": {
                double rec = o > 60 ? 0.75 : 0.92;
                h.setDouble("Mn", h.getDouble("Mn") + kg * 0.80 * rec / (t * 10));
                h.setDouble("C", h.getDouble("C") + kg * 0.065 * rec / (t * 10));    // high-carbon FeMn brings carbon
                r = String.format(Locale.ROOT, "FeMn %.0f kg: Mn %.2f %%", kg, h.getDouble("Mn"));
                break;
            }
            case "COKE": {
                double rec = 0.85;
                h.setDouble("C", h.getDouble("C") + kg * 0.88 * rec / (t * 10));
                h.setDouble("S", h.getDouble("S") + kg * 0.004 / (t * 10));          // coke brings some sulphur
                h.setDouble("O", Math.max(3, Math.min(h.getDouble("O"), oxygenEq(h.getDouble("C")))));
                r = String.format(Locale.ROOT, "recarburiser %.0f kg: C %.3f %%", kg, h.getDouble("C"));
                break;
            }
            default: {
                h.setDouble("lime", h.getDouble("lime") + kg);
                r = String.format(Locale.ROOT, "lime %.0f kg (slag CaO %.0f kg)", kg, h.getDouble("lime"));
            }
        }
        h.setDouble("t", h.getDouble("t") - kgt * (what.equals("LIME") ? 2.0 : what.equals("AL") ? 0.5 : 1.5));   // ~1.5 °C per kg/t (Al deoxidation gives some back)
        return r;
    }

    /** a fresh heat number */
    public static String heatNo(net.minecraft.world.World w) { return "H" + (w.getTotalWorldTime() / 20 % 100000); }
}
