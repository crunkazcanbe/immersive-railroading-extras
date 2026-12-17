package com.dogpound.railmap.qm8;

import com.dogpound.railmap.factory.ore.ItemMaterial;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.oredict.OreDictionary;

import java.util.*;

/**
 * Mill test certificates (batch 8 F #21): the quality lab writes an "irxCert" compound onto every item of a tested lot -
 * lot number, material family, grade (or REJECTED), the measured chemistry and mechanicals, the date and the lab. The
 * rest of the mod respects it: the Commodity Exchange pays a premium per grade step for certified stock and a scrap
 * price for rejected stock ({@link #factor}), the rolling mill and the welding cell refuse rejected stock
 * ({@link #rejected}), and every tooltip shows it.
 *
 * Also the metallurgy: the material families the lab can test, their grades (EN 10025 structural steel, EN 13674 rail
 * steel, pure iron, Cu-ETP, 6061 aluminium, commercial metal) and a lot's TRUE properties - fixed per lot (seeded by the
 * lot number), so re-testing a lot gives the same material with fresh instrument scatter.
 */
public final class Cert {
    private Cert() {}

    public static final String TAG = "irxCert";

    public enum Fam {
        STEEL("Structural steel", 205), RAIL("Rail steel", 210), IRON("Pure iron", 207), COPPER("Copper", 117), ALU("Aluminium alloy", 69), METAL("Commercial metal", 150);
        public final String label; public final double eGpa;
        Fam(String l, double e) { label = l; eGpa = e; }
    }

    /** a grade's limits (NaN = no limit) */
    public static final class Grade {
        public final String name; public final Fam fam; public final int rank;
        public final double ysMin, utsMin, utsMax, elMin, cMin, cMax, pMax, sMax, hbMin, hbMax;
        Grade(String n, Fam f, int rank, double ys, double utsMin, double utsMax, double el, double cMin, double cMax, double p, double s, double hbMin, double hbMax) {
            name = n; fam = f; this.rank = rank; ysMin = ys; this.utsMin = utsMin; this.utsMax = utsMax; elMin = el; this.cMin = cMin; this.cMax = cMax; pMax = p; sMax = s; this.hbMin = hbMin; this.hbMax = hbMax;
        }
        /** the first limit this lot breaks ("" = it meets the grade) */
        public String breach(Meas m) {
            if (!Double.isNaN(ysMin) && m.ys < ysMin) return String.format(Locale.ROOT, "YS %.0f < %.0f MPa", m.ys, ysMin);
            if (!Double.isNaN(utsMin) && m.uts < utsMin) return String.format(Locale.ROOT, "UTS %.0f < %.0f MPa", m.uts, utsMin);
            if (!Double.isNaN(utsMax) && m.uts > utsMax) return String.format(Locale.ROOT, "UTS %.0f > %.0f MPa", m.uts, utsMax);
            if (!Double.isNaN(elMin) && m.el < elMin) return String.format(Locale.ROOT, "A %.1f < %.0f %%", m.el, elMin);
            if (!Double.isNaN(cMin) && m.c < cMin) return String.format(Locale.ROOT, "C %.3f < %.2f %%", m.c, cMin);
            if (!Double.isNaN(cMax) && m.c > cMax) return String.format(Locale.ROOT, "C %.3f > %.2f %%", m.c, cMax);
            if (!Double.isNaN(pMax) && m.p > pMax) return String.format(Locale.ROOT, "P %.3f > %.3f %%", m.p, pMax);
            if (!Double.isNaN(sMax) && m.s > sMax) return String.format(Locale.ROOT, "S %.3f > %.3f %%", m.s, sMax);
            if (!Double.isNaN(hbMin) && m.hb < hbMin) return String.format(Locale.ROOT, "HBW %.0f < %.0f", m.hb, hbMin);
            if (!Double.isNaN(hbMax) && m.hb > hbMax) return String.format(Locale.ROOT, "HBW %.0f > %.0f", m.hb, hbMax);
            return "";
        }
    }

    static final double N = Double.NaN;
    public static final Grade[] GRADES = {
            new Grade("S235JR", Fam.STEEL, 1, 235, 360, 510, 26, N, 0.17, 0.035, 0.035, N, N),
            new Grade("S275JR", Fam.STEEL, 2, 275, 410, 560, 23, N, 0.21, 0.035, 0.035, N, N),
            new Grade("S355J2", Fam.STEEL, 3, 355, 470, 630, 22, N, 0.20, 0.025, 0.025, N, N),
            new Grade("R200", Fam.RAIL, 1, N, 680, N, 14, 0.40, 0.60, 0.035, 0.035, 200, 240),
            new Grade("R260", Fam.RAIL, 2, N, 880, N, 10, 0.62, 0.80, 0.025, 0.025, 260, 300),
            new Grade("R350HT", Fam.RAIL, 3, N, 1175, N, 9, 0.72, 0.82, 0.020, 0.025, 350, 390),
            new Grade("FE-P01", Fam.IRON, 1, 140, 270, 410, 28, N, 0.08, 0.030, 0.030, N, N),
            new Grade("CU-ETP", Fam.COPPER, 2, N, 200, 260, 30, N, N, 0.010, 0.010, N, N),
            new Grade("6061-T4", Fam.ALU, 1, 110, 180, N, 16, N, N, N, N, N, N),
            new Grade("6061-T6", Fam.ALU, 2, 240, 290, N, 8, N, N, N, N, N, N),
            new Grade("COMMERCIAL", Fam.METAL, 1, N, 200, N, 5, N, N, N, N, N, N),
    };

    /** the spec the lab works to: AUTO = the best grade the lot meets, else a named grade */
    public static final String[] SPECS = {"AUTO", "S235JR", "S275JR", "S355J2", "R260", "R350HT"};

    public static Grade grade(String name) { for (Grade g : GRADES) if (g.name.equals(name)) return g; return null; }

    /** the material family of a stack (null = the lab can't certify it) */
    public static Fam family(ItemStack s) {
        if (s.isEmpty()) return null;
        if (s.getItem() == com.dogpound.railmap.factory.proxy.CommonProxy.material) {
            ItemMaterial.M m = ItemMaterial.of(s);
            return m == ItemMaterial.M.STEEL || m == ItemMaterial.M.CLIPS ? Fam.STEEL : m == ItemMaterial.M.RAIL ? Fam.RAIL : null;
        }
        Fam f = null;
        for (int id : OreDictionary.getOreIDs(s)) {
            String n = OreDictionary.getOreName(id);
            if (!(n.startsWith("ingot") || n.startsWith("plate") || n.startsWith("block") || n.startsWith("rod") || n.startsWith("sheet") || n.startsWith("beam"))) continue;
            if (n.endsWith("Steel")) return Fam.STEEL;
            if (n.endsWith("Iron")) f = Fam.IRON;
            else if (n.endsWith("Copper")) f = Fam.COPPER;
            else if (n.endsWith("Aluminum") || n.endsWith("Aluminium")) f = Fam.ALU;
            else if (f == null && (n.startsWith("ingot") || n.startsWith("plate"))) f = Fam.METAL;
        }
        if (f == null && s.getItem() == net.minecraft.init.Items.IRON_INGOT) f = Fam.IRON;
        return f;
    }

    /** what the lab measured (or a lot's true values) */
    public static final class Meas {
        public double c, mn, si, p, s, cr, ni, cu, ys, uts, el, hb, ue;
        public boolean flaw;
    }

    /** a lot's TRUE material: fixed by the lot number and the world seed, ~10 % of lots off-spec somewhere */
    public static Meas truth(Fam f, int lot, long seed) {
        Random r = new Random(lot * 7919L + seed * 31 + f.ordinal());
        Meas m = new Meas();
        m.flaw = r.nextDouble() < 0.05;                                       // a lap / inclusion: the bar breaks early
        switch (f) {
            case STEEL -> {
                m.c = clamp(0.155 + r.nextGaussian() * 0.03, 0.05, 0.30); m.mn = clamp(1.25 + r.nextGaussian() * 0.18, 0.4, 1.7); m.si = 0.22 + r.nextGaussian() * 0.05;
                m.p = clamp(0.016 + r.nextGaussian() * 0.007, 0.004, 0.06); m.s = clamp(0.012 + r.nextGaussian() * 0.007, 0.003, 0.06);
                m.cr = 0.05 + Math.abs(r.nextGaussian()) * 0.03; m.ni = 0.04 + Math.abs(r.nextGaussian()) * 0.02; m.cu = 0.08 + Math.abs(r.nextGaussian()) * 0.06;
                m.ys = 150 + 520 * m.c + 85 * m.mn + r.nextGaussian() * 14; m.uts = m.ys * 1.38 + 25 + r.nextGaussian() * 12; m.el = 38 - 55 * m.c - 2.5 * m.mn + r.nextGaussian() * 1.5;
            }
            case RAIL -> {
                boolean ht = r.nextDouble() < 0.35;
                m.c = clamp((ht ? 0.765 : 0.70) + r.nextGaussian() * (ht ? 0.022 : 0.035), 0.45, 0.9); m.mn = 1.0 + r.nextGaussian() * 0.1; m.si = 0.35 + r.nextGaussian() * 0.06;
                m.p = clamp(0.014 + r.nextGaussian() * 0.005, 0.004, 0.05); m.s = clamp(0.014 + r.nextGaussian() * 0.006, 0.004, 0.05);
                m.cr = ht ? 0.15 : 0.05; m.ni = 0.03; m.cu = 0.05;
                m.uts = 390 + 760 * m.c + (ht ? 250 : 0) + r.nextGaussian() * 25; m.ys = m.uts * 0.62; m.el = 13.5 - (m.uts - 900) / 160 + r.nextGaussian() * 0.8;
            }
            case IRON -> { m.c = clamp(0.03 + r.nextGaussian() * 0.02, 0.003, 0.2); m.mn = 0.15; m.si = 0.02; m.p = clamp(0.012 + r.nextGaussian() * 0.006, 0.002, 0.05); m.s = clamp(0.012 + r.nextGaussian() * 0.006, 0.002, 0.05); m.cu = 0.02;
                m.ys = 150 + 300 * m.c + r.nextGaussian() * 12; m.uts = 285 + 300 * m.c + r.nextGaussian() * 12; m.el = 36 - 40 * m.c + r.nextGaussian() * 2; }
            case COPPER -> { m.p = clamp(0.004 + Math.abs(r.nextGaussian()) * 0.003, 0, 0.03); m.s = clamp(0.003 + Math.abs(r.nextGaussian()) * 0.003, 0, 0.03); m.cu = 99.95 - m.p - m.s;
                m.ys = 70 + r.nextGaussian() * 8; m.uts = 228 + r.nextGaussian() * 10; m.el = 40 + r.nextGaussian() * 3; }
            case ALU -> { boolean t6 = r.nextDouble() < 0.75; m.si = 0.6 + r.nextGaussian() * 0.08; m.mn = 0.1; m.cu = 0.28; m.cr = 0.2; m.p = 0; m.s = 0;
                m.ys = (t6 ? 272 : 140) + r.nextGaussian() * 14; m.uts = (t6 ? 308 : 220) + r.nextGaussian() * 12; m.el = (t6 ? 11 : 19) + r.nextGaussian() * 1.5; }
            default -> { m.ys = 210 + r.nextGaussian() * 30; m.uts = 330 + r.nextGaussian() * 30; m.el = 15 + r.nextGaussian() * 3; m.p = 0.02; m.s = 0.02; }
        }
        if (m.flaw) m.el *= 0.35;
        m.el = Math.max(1, m.el);
        m.ue = Math.max(0.5, m.el * 0.55);                                    // uniform elongation (onset of necking)
        m.hb = m.uts / (f == Fam.RAIL ? 3.3 : 3.45);
        return m;
    }

    /** the best grade a lot's results meet (spec = a named grade or AUTO), null = none */
    public static Grade judge(Fam f, Meas m, String spec) {
        if (!spec.equals("AUTO")) { Grade g = grade(spec); return g != null && g.fam == f && g.breach(m).isEmpty() ? g : null; }
        Grade best = null;
        for (Grade g : GRADES) if (g.fam == f && g.breach(m).isEmpty() && (best == null || g.rank > best.rank)) best = g;
        return best;
    }

    /** why a lot fails (the lowest grade of its family it is held to, or the chosen spec) */
    public static String why(Fam f, Meas m, String spec) {
        Grade g = spec.equals("AUTO") ? null : grade(spec);
        if (g != null && g.fam != f) return spec + " is a " + g.fam.label.toLowerCase(Locale.ROOT) + " grade, the lot is " + f.label.toLowerCase(Locale.ROOT);
        if (g == null) for (Grade x : GRADES) if (x.fam == f && (g == null || x.rank < g.rank)) g = x;
        return g == null ? "no grade for this material" : g.name + ": " + g.breach(m);
    }

    // ---- the certificate on the item -------------------------------------------------------------------------------
    public static NBTTagCompound get(ItemStack s) {
        return !s.isEmpty() && s.hasTagCompound() && s.getTagCompound().hasKey(TAG) ? s.getTagCompound().getCompoundTag(TAG) : null;
    }

    public static boolean certified(ItemStack s) { NBTTagCompound c = get(s); return c != null && c.getBoolean("pass"); }
    public static boolean rejected(ItemStack s) { NBTTagCompound c = get(s); return c != null && !c.getBoolean("pass"); }

    /** what the market makes of it: 1 uncertified, a premium per grade step, scrap price for a rejected lot */
    public static double factor(ItemStack s) {
        NBTTagCompound c = get(s);
        if (c == null) return 1;
        if (!c.getBoolean("pass")) return Qm8Config.rejectFactor;
        return 1 + Qm8Config.certPremium * Math.max(1, c.getInteger("rank"));
    }

    public static NBTTagCompound make(int lot, Fam f, Meas m, Grade g, String why, String date, String lab) {
        NBTTagCompound c = new NBTTagCompound();
        c.setString("lot", lotName(lot)); c.setString("fam", f.name()); c.setBoolean("pass", g != null);
        c.setString("grade", g == null ? "REJECTED" : g.name); c.setInteger("rank", g == null ? 0 : g.rank); c.setString("why", why == null ? "" : why);
        c.setFloat("ys", (float) m.ys); c.setFloat("uts", (float) m.uts); c.setFloat("el", (float) m.el); c.setFloat("hb", (float) m.hb);
        c.setFloat("c", (float) m.c); c.setFloat("mn", (float) m.mn); c.setFloat("p", (float) m.p); c.setFloat("s", (float) m.s);
        c.setString("date", date); c.setString("lab", lab);
        return c;
    }

    public static void stamp(ItemStack s, NBTTagCompound c) {
        if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound());
        s.getTagCompound().setTag(TAG, c.copy());
    }

    public static String lotName(int lot) { return String.format(Locale.ROOT, "Q8-%05d", lot); }

    public static void tooltip(ItemStack s, List<String> t) {
        NBTTagCompound c = get(s);
        if (c == null) return;
        if (c.getBoolean("pass")) t.add("§a✔ Certified " + c.getString("grade") + " §7- lot " + c.getString("lot"));
        else t.add("§c✖ REJECTED §7- lot " + c.getString("lot") + " (" + c.getString("why") + ")");
        t.add(String.format(Locale.ROOT, "§8 YS %.0f · UTS %.0f MPa · A %.1f %% · %.0f HBW", c.getFloat("ys"), c.getFloat("uts"), c.getFloat("el"), c.getFloat("hb")));
        if (c.getFloat("c") > 0) t.add(String.format(Locale.ROOT, "§8 C %.3f Mn %.2f P %.3f S %.3f %%", c.getFloat("c"), c.getFloat("mn"), c.getFloat("p"), c.getFloat("s")));
        t.add("§8 " + c.getString("lab") + " · " + c.getString("date"));
    }

    static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** the metallurgy without a world */
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        for (Fam f : Fam.values()) {
            int pass = 0;
            for (int lot = 1; lot <= 400; lot++) { Meas m = truth(f, lot, 1234); if (judge(f, m, "AUTO") != null) pass++; Meas again = truth(f, lot, 1234); if (again.uts != m.uts) bad.add(f + ": lot " + lot + " not repeatable"); }
            if (pass < 280 || pass > 396) bad.add(f + String.format(Locale.ROOT, ": first-pass yield %.0f %% (want ~75-98 %%)", pass / 4.0));
        }
        Meas m = truth(Fam.STEEL, 7, 1); Grade g = judge(Fam.STEEL, m, "AUTO");
        if (g != null && !judge(Fam.STEEL, m, g.name).name.equals(g.name)) bad.add("named spec disagrees with AUTO");
        if (judge(Fam.STEEL, m, "R260") != null) bad.add("a structural lot passed a rail grade");
        return bad;
    }
}
