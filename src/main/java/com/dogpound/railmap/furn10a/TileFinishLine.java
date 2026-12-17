package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Furniture Finishing Line (batch 10 #3), 240 V.
 * <ul>
 *   <li>MIX SCALE makes pfPartFinish cans: two dyes weighed to the colour's ratio on a 1 g lab / 10 g / 50 g bulk scale -
 *   the weighing error σ = resolution / 2 per component sets the colour error ΔE ≈ 120 · |ratio error| (≤ 1 A, ≤ 2.5 B).
 *   A can holds 4 coats.</li>
 *   <li>SANDER: progressive grits to 80-320; surface roughness Ra ≈ 400 / grit µm. Paints want Ra ≤ 2.5; stains want
 *   1.5-3.5 (320 burnishes the grain and the stain goes blotchy). Without dust extraction the booth fills with dust.</li>
 *   <li>SPRAY BOOTH (HVLP): gun 1.0-3.5 bar (2.0-2.5 ideal: under = orange peel, over = dry spray and lost transfer
 *   efficiency TE = 0.75 - 0.12·(p - 2)), booth face velocity 0.25-1.0 m/s (0.5 ideal), coats 1-3 (3 coats in a slow
 *   booth run), dust nibs from the booth's dust level.</li>
 *   <li>FLASH-OFF 2 / 5 / 10 min, then the CURE OVEN 40-80 °C (heats up; it must be at temperature): cure
 *   1 - e^(-k·t), k doubles every 10 °C (95 % at 50 °C / 30 min). Hot oven after a short flash = solvent pop.</li>
 * </ul>
 * The part comes out the same part with its finish (NBT pf.fin) - Pride Furniture can ask for a finished part by colour.
 */
public class TileFinishLine extends F10Tile {
    static final String[] RCP = {"MIX FINISH", "FINISH PARTS"};
    static final String[] ST = {"MIX SCALE", "SANDER", "SPRAY BOOTH", "FLASH-OFF", "CURE OVEN"};
    static final int[] GRIT = {80, 120, 150, 180, 220, 320};
    static final double[] GUN = {1.0, 1.5, 2.0, 2.5, 3.0, 3.5};
    static final double[] AIR = {0.25, 0.5, 0.75, 1.0};
    static final int[] COATS = {1, 2, 3}, FLASH = {2, 5, 10}, OVEN = {40, 50, 60, 70, 80}, DWELL = {10, 20, 30, 45};
    static final String[] SCALE = {"1G LAB", "10G", "50G BULK"};
    static final double[] SCALE_RES = {1, 10, 50};
    static final int[] SCALE_T = {60, 25, 12};
    /** per finish: dye A, dye B (null = single), fraction of A; paint (opaque) or stain */
    static final String[][] DYES = {{"dyeBrown", "dyeYellow"}, {"dyeBrown", "dyeBlack"}, {"dyeWhite", null}, {"dyeBlue", "dyeBlack"}, {"dyeGreen", "dyeWhite"},
            {"dyeBlack", null}, {"dyeRed", "dyeBrown"}, {"dyeWhite", "dyeLightGray"}};
    static final double[] FRAC = {0.70, 0.80, 1.0, 0.85, 0.40, 1.0, 0.60, 0.75};
    static final boolean[] PAINT = {false, false, true, true, true, true, false, true};

    // ---- saved ----
    double ovenT = 20, dust, used;
    int potCol = -1, potCoats, cans, finished;
    // ---- live ----
    double lastRa, lastDe;
    final Trend tOven = new Trend(240), tDust = new Trend(240);

    public TileFinishLine() {
        super(new Supply(Elec.Level.AC240), new String[]{"Parts to finish (wooden furniture parts)", "Dyes + finish cans", "Finished parts + cans"}, new int[]{18, 18, 27}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_grit", "3"}, {"s_gun", "2"}, {"s_air", "1"}, {"s_coats", "1"}, {"s_flash", "1"}, {"s_oven", "1"}, {"s_dwell", "2"}, {"s_scale", "1"}, {"k_dext", "1"}, {"s_qty", "2"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? ItemPfPart.wooden(s) : k == 1 && (ItemPfPart.fam(s, "Finish") || dye(s)); }

    static boolean dye(ItemStack s) { for (String[] d : DYES) for (String n : d) if (n != null && ore(s, n)) return true; return false; }
    static boolean can(ItemStack s, int col) { return ItemPfPart.fam(s, "Finish") && ItemPfPart.of(s).meta == ItemPfPart.FINISH + col; }

    // ---- physics -----------------------------------------------------------------------------------------------------------
    static double ra(int grit) { return 400.0 / grit; }
    /** colour error from weighing two components of a 1000 g batch on a scale of resolution res g (deterministic worst-ish case: 1 σ) */
    static double deltaE(double frac, double res, double gaussA, double gaussB) {
        if (frac >= 1) return Math.abs(gaussA) * res / 2 / 1000 * 30;                  // a single colour: only tint strength
        double a = 1000 * frac + gaussA * res / 2, b = 1000 * (1 - frac) + gaussB * res / 2;
        return 120 * Math.abs(a / (a + b) - frac);
    }
    static double te(double bar) { return bar <= 2.0 ? 0.75 : 0.75 - 0.12 * (bar - 2.0); }
    static double cure(double T, double min) { double k = Math.log(20) / 30 * Math.pow(2, (T - 50) / 10); return 1 - Math.exp(-k * min); }
    /** surface penalty for a finish type at this roughness */
    static double sandPenalty(boolean paint, double ra) {
        if (paint) return ra > 2.5 ? (ra - 2.5) * 12 : 0;
        return ra > 3.5 ? (ra - 3.5) * 12 : ra < 1.5 ? 15 : 0;
    }
    static double sprayPenalty(double bar, double air, int coats, double dust) {
        double q = 0;
        if (bar < 2.0) q += (2.0 - bar) * 14;                         // orange peel
        if (bar > 2.5) q += (bar - 2.5) * 10;                         // dry spray
        if (air < 0.4) q += 10; else if (air > 0.8) q += 5;
        if (coats == 1) q += 10;
        if (coats == 3 && air < 0.4) q += 15;                         // runs and sags
        if (dust > 30) q += (dust - 30) / 2;                          // nibs
        return q;
    }

    @Override protected String[] recipes() { return RCP; }
    @Override protected String[] stations() { return ST; }
    @Override protected double speedup() { return F10aConfig.speedup; }
    @Override protected String title() { return "Finishing Line"; }
    @Override protected double maxKw() { return 25; }
    int col() { return ix("s_col", ItemPfPart.FINISHES.length); }

    @Override protected String startCheck(int r) { return r == 1 && ctl.get("k_oven") != 1 ? "Cure oven off - OVEN key ON first" : r == 1 && ctl.get("k_booth") != 1 ? "Spray booth fans off - BOOTH key ON first" : null; }

    @Override
    protected Piece load(int r) {
        Piece p = new Piece();
        p.v("q", 100);
        int c = col();
        p.v("col", c);
        if (r == 0) {
            String a = DYES[c][0], b = DYES[c][1];
            if (count(1, s -> ore(s, a)) < 1 || b != null && count(1, s -> ore(s, b)) < 1) { starve = ItemPfPart.FINISHES[c] + " finish needs " + a + (b == null ? "" : " + " + b); return null; }
            take(1, s -> ore(s, a), 1);
            if (b != null) take(1, s -> ore(s, b), 1);
            return p;
        }
        if (potCol != c || potCoats < COATS[ix("s_coats", 3)]) {
            ItemStack cn = take(1, s -> can(s, c), 1);
            if (cn.isEmpty()) { starve = "no " + ItemPfPart.FINISHES[c] + " finish can for the gun pot (MIX FINISH first)"; return null; }
            if (potCol != c && potCol >= 0) note("GUN FLUSHED: " + ItemPfPart.FINISHES[potCol] + " -> " + ItemPfPart.FINISHES[c] + " (" + potCoats + " coats wasted)");
            potCol = c; potCoats = 4;
            String g = ItemPfPart.grade(cn);
            p.v("can", "B".equals(g) ? 8 : 0);
        }
        ItemStack part = take(0, ItemPfPart::wooden, 1);
        if (part.isEmpty()) { starve = "no wooden parts in the parts rack"; return null; }
        p.d.setTag("item", part.writeToNBT(new NBTTagCompound()));
        return p;
    }

    @Override
    protected double time(Piece p, int st) {
        boolean mix = p.rcp == 0;
        switch (st) {
            case 0: return mix ? SCALE_T[ix("s_scale", 3)] : 0;
            case 1: return mix ? 0 : 8 * (ix("s_grit", 6) + 1);
            case 2: return mix ? 0 : 20 * COATS[ix("s_coats", 3)];
            case 3: return mix ? 0 : FLASH[ix("s_flash", 3)] * 60;
            case 4: return mix ? 0 : DWELL[ix("s_dwell", 4)] * 60;
            default: return 0;
        }
    }

    @Override protected boolean ready(int st) { return st != 4 || at(4) == null || at(4).rcp == 0 || ovenT >= OVEN[ix("s_oven", 5)] - 3; }

    @Override
    protected void done(Piece p, int st) {
        int c = (int) p.v("col");
        if (p.rcp == 0) {
            if (st != 0) return;
            double res = SCALE_RES[ix("s_scale", 3)];
            double de = deltaE(FRAC[c], res, world.rand.nextGaussian(), world.rand.nextGaussian());
            lastDe = de;
            p.v("de", de);
            p.v("q", de <= 1 ? 95 : de <= 2.5 ? 70 : 40);
            if (de > 2.5) p.reject(fmt("colour off - ΔE %.1f (weigh on a finer scale)", de));
            PackSounds.play(world, pos, "machine.bubbles", 0.5f, 1.2f);
            return;
        }
        double q = p.v("q");
        switch (st) {
            case 1 -> {
                double ra = ra(GRIT[ix("s_grit", 6)]);
                lastRa = ra;
                q -= sandPenalty(PAINT[c], ra);
                if (PAINT[c] && ra > 2.5) p.s("note", fmt("sanding scratches show through the paint (Ra %.1f)", ra));
                if (!PAINT[c] && ra < 1.5) p.s("note", "burnished - blotchy stain (sanded too fine)");
                dust += ctl.get("k_dext") == 1 ? 2 : 14;
                PackSounds.play(world, pos, "machine.air_tool", 0.5f, 1.4f);
            }
            case 2 -> {
                double bar = GUN[ix("s_gun", 6)], air = AIR[ix("s_air", 4)];
                int coats = COATS[ix("s_coats", 3)];
                q -= sprayPenalty(bar, air, coats, dust) + p.v("can");
                potCoats -= coats;
                used += coats / te(bar);
                if (bar < 2.0) p.s("note", "orange peel (gun pressure low)");
                else if (bar > 2.5) p.s("note", "dry spray (gun pressure high)");
                if (dust > 30) p.s("note", fmt("dust nibs (booth dust %.0f)", dust));
                if (coats == 3 && air < 0.4) p.s("note", "runs + sags (3 coats, slow booth)");
                PackSounds.play(world, pos, "machine.fan", 0.6f, 1.3f);
            }
            case 3 -> PackSounds.play(world, pos, "machine.fan", 0.3f, 0.9f);
            case 4 -> {
                double cu = cure(ovenT, DWELL[ix("s_dwell", 4)]);
                p.v("cure", cu);
                if (cu < 0.8) p.reject(fmt("soft film - cure %.0f %% (hotter or longer)", cu * 100));
                else if (cu < 0.95) { q -= 20; p.s("note", fmt("under-cured %.0f %% - blocks when stacked", cu * 100)); }
                if (ovenT > 60 && FLASH[ix("s_flash", 3)] < 5) { q -= 25; p.s("note", "solvent pop - oven too hot after a short flash-off"); }
                PackSounds.play(world, pos, "machine.furnace", 0.4f, 1.2f);
            }
            default -> {}
        }
        p.v("q", q);
        if (st == 4 && !p.bad && q < 55) p.reject(p.s("note").isEmpty() ? fmt("finish quality %.0f", q) : p.s("note"));
    }

    @Override
    protected boolean finish(Piece p) {
        int c = (int) p.v("col");
        String g = F10Tile.grade(p.v("q"));
        if (g.isEmpty()) g = "B";
        ItemStack out;
        if (p.rcp == 0) {
            out = ItemPfPart.make(ItemPfPart.FINISH + c, 1, g, wiredName());
            NBTTagCompound r = ItemPfPart.rec(out);
            if (r != null) r.setString("note", fmt("ΔE %.1f", p.v("de")));
            if (!room(out)) return false;
            give(out);
            cans++;
            addResult(fmt("§a%s finish can §7grade %s · ΔE %.1f", ItemPfPart.FINISHES[c], g, p.v("de")));
            return true;
        }
        out = new ItemStack(p.d.getCompoundTag("item"));
        if (out.isEmpty()) return true;
        if (!out.hasTagCompound()) out.setTagCompound(new NBTTagCompound());
        NBTTagCompound root = out.getTagCompound();
        NBTTagCompound r = root.getCompoundTag("pf");
        r.setString("fin", ItemPfPart.FINISHES[c]);
        r.setString("finq", g + " " + Math.round(p.v("q")));
        if (r.getString("g").isEmpty()) r.setString("g", g);
        root.setTag("pf", r);
        if (!room(out)) return false;
        give(out);
        finished++;
        addResult(fmt("§a%s finished %s §7grade %s · q %.0f%s", out.getDisplayName(), ItemPfPart.FINISHES[c], g, p.v("q"), p.s("note").isEmpty() ? "" : " · " + p.s("note")));
        return true;
    }

    @Override protected void scrap(Piece p) {
        if (p.rcp == 1 && p.d.hasKey("item")) {                       // a bad finish is stripped and the part goes back to the rack
            ItemStack part = new ItemStack(p.d.getCompoundTag("item"));
            if (!part.isEmpty()) spill(part);
        }
    }

    @Override
    protected void process(double dt) {
        double set = ctl.get("k_oven") == 1 && live() ? OVEN[ix("s_oven", 5)] : 20;
        ovenT += (set - ovenT) * (1 - Math.exp(-dt / (set > ovenT ? 300.0 : 1200.0)));
        double air = ctl.get("k_booth") == 1 && live() ? AIR[ix("s_air", 4)] : 0.02;
        dust *= Math.exp(-dt * air / 60);
        tOven.add((float) ovenT); tDust.add((float) dust);
    }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 1_000 + (ctl.get("k_booth") == 1 ? 3_700 * (AIR[ix("s_air", 4)] / 0.5) : 0) + (ctl.get("k_dext") == 1 ? 2_200 : 0);
        if (ctl.get("k_oven") == 1) w += ovenT < OVEN[ix("s_oven", 5)] - 2 ? 12_000 : 3_000;
        if (running() && at(2) != null && at(2).rcp == 1) w += 1_500;                   // compressor for the gun
        kwNow = w / 1000;
        return w;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zparts": return openStore(p, 0);
            case "zdye": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push2(String id, EntityPlayer p) {
        switch (id) {
            case "flush": {
                if (running()) return "§cSTOP before flushing the gun";
                if (potCol < 0) return "§7The gun pot is empty";
                note("GUN FLUSHED by " + who(p) + " (" + potCoats + " coats of " + ItemPfPart.FINISHES[potCol] + " wasted)");
                potCol = -1; potCoats = 0;
                PackSounds.play(world, pos, "machine.wash", 0.5f, 1.2f);
                return "§aGun flushed with solvent";
            }
            case "purge": {
                if (ctl.get("k_booth") != 1) return "§cBooth fans off";
                dust *= 0.3;
                PackSounds.play(world, pos, "machine.fan", 0.8f, 0.8f);
                return "§aBooth purged at full air";
            }
            default: return null;
        }
    }

    @Override
    protected void panel2(boolean on) {
        put("mixl", on && at(0) != null && at(0).rcp == 0); put("sandl", on && at(1) != null && at(1).rcp == 1); put("sprayl", on && at(2) != null && at(2).rcp == 1);
        put("flashl", on && at(3) != null && at(3).rcp == 1); put("curel", on && at(4) != null && at(4).rcp == 1);
        put("ovenl", on && ctl.get("k_oven") == 1); put("hotl", on && ovenT >= OVEN[ix("s_oven", 5)] - 3); put("boothl", on && ctl.get("k_booth") == 1); put("dextl", on && ctl.get("k_dext") == 1);
        put("dustl", on && dust > 30); put("potl", on && potCol >= 0); put("lowl", on && potCol >= 0 && potCoats < COATS[ix("s_coats", 3)]);
        for (int i = 0; i < ItemPfPart.FINISHES.length; i++) put("c" + i, on && col() == i ? 2 : on && potCol == i ? 3 : 0);
        put("g_oven", pct(ovenT, 100)); put("g_dust", pct(dust, 60)); put("g_gun", pct(GUN[ix("s_gun", 6)], 4)); put("g_air", pct(AIR[ix("s_air", 4)], 1.2)); put("g_pot", pct(potCoats, 4));
        put("g_scale", pct(lastDe, 4));
        int c = col();
        text("d_col", ItemPfPart.FINISHES[c].toUpperCase(Locale.ROOT) + (PAINT[c] ? " PAINT" : " STAIN"));
        text("d_mix", DYES[c][1] == null ? fmt("%s 100%%", DYES[c][0].substring(3).toUpperCase(Locale.ROOT)) : fmt("%s %.0f/%.0f", SCALE[ix("s_scale", 3)], FRAC[c] * 1000, (1 - FRAC[c]) * 1000));
        text("d_sand", fmt("GRIT %d RA %.1f", GRIT[ix("s_grit", 6)], ra(GRIT[ix("s_grit", 6)])));
        text("d_gun", fmt("GUN %.1fBAR TE %.0f%%", GUN[ix("s_gun", 6)], te(GUN[ix("s_gun", 6)]) * 100));
        text("d_booth", fmt("AIR %.2fM/S DUST %.0f", AIR[ix("s_air", 4)], dust));
        text("d_oven", fmt("OVEN %.0f/%dC %dMIN", ovenT, OVEN[ix("s_oven", 5)], DWELL[ix("s_dwell", 4)]));
        text("d_pot", potCol < 0 ? "POT EMPTY" : fmt("POT %s %d", ItemPfPart.FINISHES[potCol].toUpperCase(Locale.ROOT), potCoats));
        text("d_msg", !starve.isEmpty() && jobOn ? "STARVED" : results.isEmpty() ? "READY " + RCP[rcp()] : results.get(0).replaceAll("§.", "").split(" ·")[0]);
    }

    @Override
    protected void alarms2(boolean on) {
        alarm("dust", on && dust > 30, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, fmt("FINISHING BOOTH DUSTY (%.0f) at %s - dust extraction on, PURGE", dust, tag()));
        fault("cold", on && jobOn && rcp() == 1 && at(4) != null && !ready(4) && ovenT < OVEN[ix("s_oven", 5)] - 15, AlarmManager.Sev.MINOR, "CURE OVEN BELOW SETPOINT at " + tag() + " - parts waiting");
        alarm("noair", on && jobOn && ctl.get("k_booth") != 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "SPRAY BOOTH FANS OFF while running at " + tag() + " - solvent vapour");
    }

    @Override protected String[] tabs() { return new String[]{"OVERVIEW", "MIX + SAND", "BOOTH + OVEN", "QUALITY"}; }

    @Override
    protected void page(Pg s, int page) {
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        int c = col();
        switch (page) {
            case 1 -> {
                s.line(fmt("§7Colour §f%s §7(%s) · formula §f%s%s §7· scale §f%s §7(σ %.1f g per component)", ItemPfPart.FINISHES[c], PAINT[c] ? "paint" : "stain", DYES[c][0], DYES[c][1] == null ? "" : fmt(" %.0f %% + %s %.0f %%", FRAC[c] * 100, DYES[c][1], (1 - FRAC[c]) * 100), SCALE[ix("s_scale", 3)], SCALE_RES[ix("s_scale", 3)] / 2));
                s.line(fmt("§7Typical ΔE on this scale: §f%.2f §7(A ≤ 1.0, B ≤ 2.5) · last batch ΔE §f%.2f §7· cans made §f%d", deltaE(FRAC[c], SCALE_RES[ix("s_scale", 3)], 1, -1), lastDe, cans));
                s.line("§7Sanding (Ra ≈ 400 / grit µm):");
                for (int g : GRIT) s.line(fmt("  §f%3d grit §7Ra %.1f µm · paint %s §7· stain %s", g, ra(g), sandPenalty(true, ra(g)) == 0 ? "§aok" : "§6scratches", sandPenalty(false, ra(g)) == 0 ? "§aok" : ra(g) < 1.5 ? "§6burnished" : "§6scratches"));
                s.bar("ΔE", lastDe, 4, lastDe > 2.5 ? R : lastDe > 1 ? A : G, f2(lastDe));
                s.button("s_col", ItemPfPart.FINISHES[c].toUpperCase(Locale.ROOT), Pg.PURPLE).button("s_scale", SCALE[ix("s_scale", 3)], Pg.PURPLE).button("s_grit", GRIT[ix("s_grit", 6)] + " GRIT", Pg.PURPLE)
                        .button("k_dext", "DUST EXTRACT", ctl.get("k_dext") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 2 -> {
                s.pen("OVEN °C", 0xFF8030, 0, 100, OVEN[ix("s_oven", 5)], tOven.get()).pen("DUST", 0xC0C0C0, 0, 60, 30, tDust.get()).span("last 4 min");
                double bar = GUN[ix("s_gun", 6)], air = AIR[ix("s_air", 4)];
                s.line(fmt("§7Gun §f%.1f bar §7(TE %.0f %%) · booth §f%.2f m/s %s §7· coats §f%d §7· pot §f%s", bar, te(bar) * 100, air, ctl.get("k_booth") == 1 ? "§aFANS ON" : "§cFANS OFF", COATS[ix("s_coats", 3)], potCol < 0 ? "empty" : ItemPfPart.FINISHES[potCol] + " " + potCoats + " coats"));
                s.line(fmt("§7Spray penalty now: §f%.0f §7points (dust %.0f) · finish used %.1f coats-equivalent", sprayPenalty(bar, air, COATS[ix("s_coats", 3)], dust), dust, used));
                double T = OVEN[ix("s_oven", 5)];
                s.line(fmt("§7Oven set §f%.0f °C §7now §f%.0f °C §7· flash-off §f%d min §7· dwell §f%d min §7→ cure §f%.0f %%%s", T, ovenT, FLASH[ix("s_flash", 3)], DWELL[ix("s_dwell", 4)], cure(T, DWELL[ix("s_dwell", 4)]) * 100,
                        T > 60 && FLASH[ix("s_flash", 3)] < 5 ? " §cSOLVENT POP RISK" : ""));
                s.bar("OVEN", ovenT, 100, ovenT >= T - 3 ? G : A, f0(ovenT) + " °C");
                s.bar("DUST", dust, 60, dust > 30 ? R : G, f0(dust));
                s.button("k_booth", "BOOTH FANS", ctl.get("k_booth") == 1 ? Pg.GREEN : Pg.GREY).button("s_gun", bar + " BAR", Pg.PURPLE).button("s_air", air + " M/S", Pg.PURPLE).button("s_coats", COATS[ix("s_coats", 3)] + " COATS", Pg.PURPLE)
                        .button("purge", "PURGE", Pg.BLUE).button("flush", "GUN FLUSH", Pg.GREY).button("k_oven", "OVEN", ctl.get("k_oven") == 1 ? Pg.GREEN : Pg.GREY).button("s_oven", OVEN[ix("s_oven", 5)] + " °C", Pg.PURPLE)
                        .button("s_flash", "FLASH " + FLASH[ix("s_flash", 3)], Pg.PURPLE).button("s_dwell", "DWELL " + DWELL[ix("s_dwell", 4)], Pg.PURPLE);
            }
            case 3 -> {
                s.line(fmt("§7Cans mixed §f%d §7· parts finished §f%d §7· good §a%d §7· rejected §c%d", cans, finished, made, rejected));
                for (String r : results) s.line(r);
                s.button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            default -> {
                mimicLine(s, 6, new String[]{"MIX", "SANDER", "BOOTH", "FLASH", "OVEN"}, new String[]{"s_scale", "s_grit", "purge", "s_flash", "k_oven"}, new int[]{0x8050A0, 0xC0A060, 0x4080C0, 0x60A0A0, 0xC05020});
                s.box(4, 28, 20, 10, 0x8A6A30, "PARTS/" + count(0, x -> true), "zparts");
                s.box(28, 28, 20, 10, ItemPfPart.FINISH_RGB[c] & 0xFFFFFF, "DYES+CANS/" + count(1, x -> true), "zdye");
                s.box(52, 28, 20, 10, potCol < 0 ? 0x505860 : ItemPfPart.FINISH_RGB[potCol], "GUN POT/" + potCoats, "flush");
                s.box(76, 28, 20, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "zout");
                s.bar("OVEN", ovenT, 100, G, f0(ovenT) + " / " + OVEN[ix("s_oven", 5)] + " °C");
                s.bar("BOOTH DUST", dust, 60, dust > 30 ? R : G, f0(dust));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_rcp", RCP[rcp()], Pg.PURPLE).button("s_col", ItemPfPart.FINISHES[c].toUpperCase(Locale.ROOT), Pg.PURPLE)
                        .button("s_qty", "QTY " + QTY[ix("s_qty", QTY.length)], Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
    }

    @Override
    protected void store2(NBTTagCompound t) {
        t.setDouble("ovenT", ovenT); t.setDouble("dust", dust); t.setDouble("used", used);
        t.setInteger("potCol", potCol); t.setInteger("potCoats", potCoats); t.setInteger("cans", cans); t.setInteger("finished", finished);
    }

    @Override
    protected void restore2(NBTTagCompound t) {
        ovenT = t.hasKey("ovenT") ? t.getDouble("ovenT") : 20; dust = t.getDouble("dust"); used = t.getDouble("used");
        potCol = t.hasKey("potCol") ? t.getInteger("potCol") : -1; potCoats = t.getInteger("potCoats"); cans = t.getInteger("cans"); finished = t.getInteger("finished");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (Math.abs(ra(180) - 2.22) > 0.01) bad.add(fmt("Ra(180) = %.2f", ra(180)));
        if (sandPenalty(true, ra(220)) != 0 || sandPenalty(true, ra(120)) == 0) bad.add("paint sanding window");
        if (sandPenalty(false, ra(320)) == 0 || sandPenalty(false, ra(150)) != 0) bad.add("stain sanding window (320 burnishes, 150 fine)");
        // 1 σ weighing: walnut on the 10 g scale ≤ 1 (A), on the 50 g bulk scale > 1
        double d10 = deltaE(FRAC[1], 10, 1, -1), d50 = deltaE(FRAC[1], 50, 1, -1);
        if (d10 > 1 || d50 <= 1) bad.add(fmt("ΔE walnut 10 g %.2f / 50 g %.2f", d10, d50));
        if (deltaE(0.7, 1, 0, 0) != 0) bad.add("exact weighing should give ΔE 0");
        if (Math.abs(te(3.0) - 0.63) > 1e-9 || te(2.0) != 0.75) bad.add("transfer efficiency");
        if (Math.abs(cure(50, 30) - 0.95) > 0.001) bad.add(fmt("cure 50 °C 30 min = %.3f", cure(50, 30)));
        if (cure(40, 10) >= 0.8) bad.add("40 °C 10 min should be soft");
        if (sprayPenalty(2.25, 0.5, 2, 0) != 0) bad.add("ideal spray should cost nothing");
        if (sprayPenalty(1.0, 0.25, 3, 50) < 45) bad.add("terrible spray should reject");
        for (int i = 0; i < DYES.length; i++) if ((DYES[i][1] == null) != (FRAC[i] >= 1)) bad.add("formula " + ItemPfPart.FINISHES[i]);
        return bad;
    }
}
