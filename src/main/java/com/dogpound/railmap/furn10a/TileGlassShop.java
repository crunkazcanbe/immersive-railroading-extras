package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.proc8.ItemProc8;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Glass Shop (batch 10 #5), 480 V 3φ.
 * <ul>
 *   <li>CUT TABLE: score pressure LOW (the run wanders - hackled edge) / NORM / HIGH (shelling chips that start breaks
 *   in the quench); cutting-wheel wear. 4-10 mm. A glass block is one panel, a float glass sheet four.</li>
 *   <li>EDGE GRINDER: ARRISED / SEAMED / FLAT POLISH / PENCIL POLISH - the edge flaw sets the quench break chance.</li>
 *   <li>WASHER with deionised water (silver will not stick to dirty glass).</li>
 *   <li>TEMPER FURNACE 600-700 °C (heats up; 40 s per mm), AIR QUENCH: transfer delay 0.5-4 s (the glass cools
 *   40/t °C a second on the way), air LOW / MED / HIGH. Surface compression σ = 1.4·(Tq - 540)·h(air)·t/6 MPa - 90+
 *   is TEMPERED (EN 12150), 24-90 heat strengthened (fails). Thin glass needs a harder quench. Exit over 690 °C
 *   rolls in a wave. Break chance = (edge flaw + shelling)·σ/100 - the panel EXPLODES in the quench.</li>
 *   <li>HEAT SOAK (EN 14179, 290 °C 2 h): nickel-sulphide stones break here instead of in a customer's house.</li>
 *   <li>SILVERING (mirrors): tin sensitiser (iron nugget) + silver nitrate (gold / silver nuggets, more for a thicker
 *   coat) - reflectance R = 0.97·(1 - e^(-t/22 nm)); then copper + back paint (without, the edges go black).</li>
 *   <li>QC LIGHT TABLE: distortion, haze, stress pattern.</li>
 * </ul>
 */
public class TileGlassShop extends F10Tile {
    static final String[] RCP = {"GLASS PANEL", "TEMPERED", "MIRROR"};
    static final String[] ST = {"CUT TABLE", "EDGE GRINDER", "WASHER", "TEMPER FCE", "AIR QUENCH", "HEAT SOAK", "SILVERING", "QC TABLE"};
    static final int[] THK = {4, 5, 6, 8, 10};
    static final String[] SCORE = {"LOW", "NORM", "HIGH"};
    static final String[] EDGE = {"ARRISED", "SEAMED", "FLAT POLISH", "PENCIL"};
    static final double[] EDGE_FLAW = {0.25, 0.06, 0.02, 0.015};
    static final int[] EDGE_T = {10, 20, 35, 40};
    static final int[] FTEMP = {600, 620, 640, 660, 680, 700};
    static final double[] QDELAY = {0.5, 1, 2, 4};
    static final String[] QAIR = {"LOW", "MED", "HIGH"};
    static final double[] H_AIR = {0.6, 1.0, 1.5};
    static final int[] COAT = {40, 60, 80, 100, 120};

    // ---- saved ----
    double fceT = 20, stock, wheel, belts;
    boolean cullet;
    int panels, tempered, mirrors, explosions, nisCaught;
    // ---- live ----
    double lastSigma, lastTq, lastR;
    final Trend tFce = new Trend(240), tSig = new Trend(240);

    public TileGlassShop() {
        super(new Supply(Elec.Level.AC480), new String[]{"Glass (glass blocks, float glass sheets)", "Silvering chemicals (iron, gold, silver nuggets)", "Panels, tempered glass, mirrors"}, new int[]{18, 18, 27}, new boolean[]{true, true});
        for (String[] d : new String[][]{{"s_thk", "2"}, {"s_score", "1"}, {"s_edge", "2"}, {"s_ftemp", "2"}, {"s_qdelay", "0"}, {"s_qair", "1"}, {"s_coat", "2"}, {"k_wash", "1"}, {"k_paint", "1"}, {"s_qty", "2"}})
            ctl.set(d[0], Integer.parseInt(d[1]));
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? glass(s) || floatGlass(s) : k == 1 && (ironN(s) || goldN(s) || silverN(s)); }

    static boolean floatGlass(ItemStack s) { return ItemProc8.is(s, ItemProc8.P.FLOAT_GLASS); }
    static boolean glass(ItemStack s) { return ore(s, "blockGlass") && !floatGlass(s); }
    static boolean ironN(ItemStack s) { return s.getItem() == Items.IRON_NUGGET || ore(s, "nuggetIron", "nuggetTin"); }
    static boolean goldN(ItemStack s) { return s.getItem() == Items.GOLD_NUGGET || ore(s, "nuggetGold"); }
    static boolean silverN(ItemStack s) { return ore(s, "nuggetSilver"); }

    // ---- physics -------------------------------------------------------------------------------------------------------------
    static double quenchT(double exit, double delay, int thk) { return exit - delay * 40.0 / thk; }
    static double sigma(double tq, int air, int thk) { return Math.min(220, Math.max(0, 1.4 * (tq - 540)) * H_AIR[air] * thk / 6.0); }
    static String temperClass(double s) { return s >= 90 ? "TEMPERED" : s >= 24 ? "HEAT STRENGTHENED" : "ANNEALED"; }
    static double breakP(int edge, boolean shell, double sigma) { return clamp((EDGE_FLAW[edge] + (shell ? 0.15 : 0)) * sigma / 100, 0, 0.95); }
    static double reflect(int nm) { return 0.97 * (1 - Math.exp(-nm / 22.0)); }
    static int silverNeed(int nm) { return (int) Math.ceil(nm / 60.0); }

    @Override protected String[] recipes() { return RCP; }
    @Override protected String[] stations() { return ST; }
    @Override protected double speedup() { return F10aConfig.speedup; }
    @Override protected String title() { return "Glass Shop"; }
    @Override protected double maxKw() { return 450; }
    @Override protected String halted() { return cullet ? "QUENCH FULL OF CULLET - CLEAR CULLET" : ""; }
    int thk() { return THK[ix("s_thk", 5)]; }

    @Override protected String startCheck(int r) { return r == 1 && ctl.get("k_fce") != 1 ? "Tempering furnace off - FURNACE key ON and let it heat" : null; }

    @Override
    protected Piece load(int r) {
        if (stock < 1) {
            if (!take(0, TileGlassShop::floatGlass, 1).isEmpty()) stock += 4;
            else if (!take(0, TileGlassShop::glass, 1).isEmpty()) stock += 1;
            else { starve = "no glass (glass blocks or float glass sheets) on the rack"; return null; }
        }
        Piece p = new Piece();
        if (r == 2) {
            int need = silverNeed(COAT[ix("s_coat", 5)]);
            boolean ag = count(1, TileGlassShop::goldN) >= need || count(1, TileGlassShop::silverN) * 2 >= need;
            if (count(1, TileGlassShop::ironN) < 1 || !ag) { starve = "silvering needs 1 iron nugget (sensitiser) + " + need + " gold nugget(s) or silver"; return null; }
            take(1, TileGlassShop::ironN, 1);
            if (count(1, TileGlassShop::goldN) >= need) take(1, TileGlassShop::goldN, need); else take(1, TileGlassShop::silverN, (need + 1) / 2);
        }
        stock -= 1;
        p.v("q", 100); p.v("thk", thk());
        return p;
    }

    @Override
    protected double time(Piece p, int st) {
        int r = p.rcp, t = (int) p.v("thk");
        switch (st) {
            case 0: return 15;
            case 1: return EDGE_T[ix("s_edge", 4)];
            case 2: return 12;
            case 3: return r == 1 ? 40.0 * t : 0;
            case 4: return r == 1 ? 10 + 3.0 * t : 0;
            case 5: return r == 1 && ctl.get("k_hst") == 1 ? 7200 : 0;
            case 6: return r == 2 ? 60 : 0;
            case 7: return 8;
            default: return 0;
        }
    }

    @Override protected boolean ready(int st) { return st != 3 || at(3) == null || at(3).rcp != 1 || fceT >= FTEMP[ix("s_ftemp", 6)] - 10; }

    @Override
    protected void done(Piece p, int st) {
        int r = p.rcp, t = (int) p.v("thk");
        double q = p.v("q");
        switch (st) {
            case 0 -> {
                int sc = ix("s_score", 3);
                wheel += 0.006;
                boolean weak = sc == 0 || wheel > 0.8;
                if (weak && world.rand.nextDouble() < 0.35) { q -= 25; p.s("note", "the run wandered - hackled edge"); }
                if (sc == 2) { p.v("shell", 1); q -= 8; p.s("note", "shelling chips on the score"); }
                PackSounds.play(world, pos, "ui.click", 0.6f, 0.6f);
            }
            case 1 -> {
                int e = ix("s_edge", 4);
                p.v("edge", e);
                belts += 0.004 * (e + 1);
                if (belts > 0.8) { q -= 8; p.s("note", "burnt edge (glazed wheel)"); }
                PackSounds.play(world, pos, "machine.lathe", 0.5f, 1.7f);
            }
            case 2 -> {
                p.v("clean", ctl.get("k_wash") == 1 ? 1 : 0);
                if (ctl.get("k_wash") != 1) q -= 5;
                PackSounds.play(world, pos, "machine.wash", 0.5f, 1.1f);
            }
            case 3 -> {
                if (r != 1) return;
                p.v("exit", fceT - 10);
                if (fceT - 10 >= 690) { q -= 25; p.s("note", fmt("roller wave - exit %.0f °C", fceT - 10)); }
                PackSounds.play(world, pos, "machine.furnace", 0.5f, 1.0f);
            }
            case 4 -> {
                if (r != 1) return;
                double tq = quenchT(p.v("exit"), QDELAY[ix("s_qdelay", 4)], t);
                double sg = sigma(tq, ix("s_qair", 3), t) * (1 + world.rand.nextGaussian() * 0.04);
                lastTq = tq; lastSigma = sg;
                p.v("sigma", sg);
                PackSounds.play(world, pos, "machine.fan", 1.0f, 0.7f);
                double bp = breakP((int) p.v("edge"), p.v("shell") > 0, sg);
                if (world.rand.nextDouble() < bp) {
                    explosions++;
                    p.reject(fmt("EXPLODED in the quench (σ %.0f MPa, %s edge%s)", sg, EDGE[(int) p.v("edge")], p.v("shell") > 0 ? ", shelled score" : ""));
                    world.playSound(null, pos, SoundEvents.BLOCK_GLASS_BREAK, SoundCategory.BLOCKS, 1.0f, 0.7f);
                    if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 20, 0.6, 0.3, 0.4, 0.02);
                    if (F10aConfig.breakage) { cullet = true; event("TEMPERED PANEL EXPLODED in the quench - cullet on the rollers"); }
                    return;
                }
                if (sg < 90) p.reject(fmt("only %s (σ %.0f MPa, need 90) - quench at %.0f °C", temperClass(sg), sg, tq));
            }
            case 5 -> {
                if (r != 1 || ctl.get("k_hst") != 1) return;
                p.v("hst", 1);
                if (world.rand.nextDouble() < F10aConfig.nisChance) { nisCaught++; p.reject("nickel-sulphide stone - broke in the heat soak (caught before it left the shop)"); }
                PackSounds.play(world, pos, "machine.furnace", 0.3f, 0.8f);
            }
            case 6 -> {
                if (r != 2) return;
                int nm = COAT[ix("s_coat", 5)];
                double rf = reflect(nm);
                lastR = rf;
                p.v("R", rf);
                if (p.v("clean") < 1) { q -= 40; p.s("note", "silver peeling - glass not washed"); }
                if (ctl.get("k_paint") != 1) { q -= 25; p.s("note", "no copper + back paint - black edge corrosion"); }
                q -= rf >= 0.94 ? 0 : rf >= 0.88 ? 20 : 50;
                if (rf < 0.88) p.s("note", fmt("see-through - R %.0f %% (coat %d nm)", rf * 100, nm));
                PackSounds.play(world, pos, "machine.pump", 0.5f, 1.3f);
            }
            case 7 -> {
                q += world.rand.nextGaussian() * 2;
                if (!p.bad && q < 55) p.reject(p.s("note").isEmpty() ? fmt("light table: quality %.0f", q) : p.s("note"));
                PackSounds.play(world, pos, "ui.beep_ok", 0.3f, 1.4f);
            }
            default -> {}
        }
        p.v("q", q);
    }

    @Override
    protected boolean finish(Piece p) {
        String g = F10Tile.grade(p.v("q"));
        if (g.isEmpty()) g = "B";
        int meta = p.rcp == 0 ? ItemPfPart.GLASS : p.rcp == 1 ? ItemPfPart.TEMPERED : ItemPfPart.MIRROR;
        ItemStack out = ItemPfPart.make(meta, 1, g, wiredName());
        String note = (int) p.v("thk") + " mm " + EDGE[(int) p.v("edge")] + (p.rcp == 1 ? fmt(", σ %.0f MPa%s", p.v("sigma"), p.v("hst") > 0 ? ", heat soaked" : ", NOT heat soaked") : p.rcp == 2 ? fmt(", R %.0f %%", p.v("R") * 100) : "");
        NBTTagCompound rec = ItemPfPart.rec(out);
        if (rec != null) rec.setString("note", note);
        if (!room(out)) return false;
        give(out);
        if (p.rcp == 0) panels++; else if (p.rcp == 1) tempered++; else mirrors++;
        addResult(fmt("§a%s §7grade %s · %s%s", ItemPfPart.VARS.get(meta).label, g, note, p.s("note").isEmpty() ? "" : " · " + p.s("note")));
        return true;
    }

    @Override
    protected void process(double dt) {
        double set = ctl.get("k_fce") == 1 && live() ? FTEMP[ix("s_ftemp", 6)] : 20;
        fceT += (set - fceT) * (1 - Math.exp(-dt / (set > fceT ? 600.0 : 3600.0)));
        tFce.add((float) fceT);
        tSig.add((float) lastSigma);
    }

    @Override protected double watts() {
        if (!live()) return 0;
        double w = 4_000;
        if (ctl.get("k_fce") == 1) w += fceT < FTEMP[ix("s_ftemp", 6)] - 10 ? 300_000 : 60_000;
        if (running() && at(4) != null && at(4).rcp == 1) w += 75_000 * H_AIR[ix("s_qair", 3)];
        if (running() && at(5) != null && at(5).rcp == 1 && ctl.get("k_hst") == 1) w += 40_000;
        if (running() && at(1) != null) w += 11_000;
        if (running() && at(2) != null) w += 7_500;
        kwNow = w / 1000;
        return w;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zglass": return openStore(p, 0);
            case "zchem": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push2(String id, EntityPlayer p) {
        switch (id) {
            case "cullet": {
                if (!cullet) return "§7The quench rollers are clear";
                cullet = false;
                event("CULLET CLEARED from the quench (" + who(p) + ")");
                PackSounds.play(world, pos, "machine.clunk", 0.6f, 1.4f);
                return "§aCullet swept, rollers inspected";
            }
            case "wheelchg": wheel = 0; return "§aNew cutting wheel in the head";
            case "dress": belts = 0; PackSounds.play(world, pos, "machine.air_tool", 0.5f, 1.3f); return "§aGrinding wheels dressed";
            default: return null;
        }
    }

    @Override
    protected void panel2(boolean on) {
        for (int k = 0; k < ST.length; k++) { Piece x = at(k); put("st" + k, on && x != null && x.t > 0 && time(x, k) > 0); }
        put("fcel", on && ctl.get("k_fce") == 1); put("hotl", on && fceT >= FTEMP[ix("s_ftemp", 6)] - 10); put("hstl", on && ctl.get("k_hst") == 1);
        put("washl", on && ctl.get("k_wash") == 1); put("paintl", on && ctl.get("k_paint") == 1); put("culletl", powered() && cullet);
        put("wavel", on && fceT - 10 >= 690); put("weakl", on && lastSigma > 0 && lastSigma < 90); put("wheell", on && wheel > 0.8); put("beltl", on && belts > 0.8);
        put("g_fce", pct(fceT, 750)); put("g_sigma", pct(lastSigma, 200)); put("g_refl", pct(lastR * 100, 100)); put("g_wheel", pct(wheel, 1)); put("g_belt", pct(belts, 1));
        put("g_qair", pct(H_AIR[ix("s_qair", 3)], 1.5));
        int t = thk();
        double tq = quenchT(FTEMP[ix("s_ftemp", 6)] - 10, QDELAY[ix("s_qdelay", 4)], t), sg = sigma(tq, ix("s_qair", 3), t);
        text("d_thk", fmt("%dMM %s", t, EDGE[ix("s_edge", 4)]));
        text("d_fce", fmt("FCE %.0f/%dC", fceT, FTEMP[ix("s_ftemp", 6)]));
        text("d_q", fmt("QUENCH %.1fS %s", QDELAY[ix("s_qdelay", 4)], QAIR[ix("s_qair", 3)]));
        text("d_sig", fmt("PRED %.0f MPA %s", sg, sg >= 90 ? "OK" : "LOW"));
        text("d_last", lastSigma > 0 ? fmt("LAST %.0f MPA", lastSigma) : "LAST -");
        text("d_coat", fmt("SILVER %dNM R%.0f", COAT[ix("s_coat", 5)], reflect(COAT[ix("s_coat", 5)]) * 100));
        text("d_made", fmt("P%d T%d M%d X%d", panels, tempered, mirrors, explosions));
        text("d_msg", cullet ? "CULLET IN QUENCH" : !starve.isEmpty() && jobOn ? "STARVED" : results.isEmpty() ? "READY " + RCP[rcp()] : results.get(0).replaceAll("§.", "").split(" ·")[0]);
    }

    @Override
    protected void alarms2(boolean on) {
        fault("cullet", powered() && cullet, AlarmManager.Sev.MAJOR, "GLASS SHOP: PANEL EXPLODED IN THE QUENCH at " + tag() + " - CLEAR CULLET");
        alarm("wave", on && ctl.get("k_fce") == 1 && fceT - 10 >= 690, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, fmt("TEMPER FURNACE %.0f °C at %s - roller wave distortion", fceT, tag()));
        alarm("wheel", on && wheel > 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "GLASS CUTTING WHEEL WORN at " + tag());
    }

    @Override protected String[] tabs() { return new String[]{"OVERVIEW", "CUT + EDGE", "TEMPERING", "SILVERING"}; }

    @Override
    protected void page(Pg s, int page) {
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        int t = thk();
        switch (page) {
            case 1 -> {
                s.line(fmt("§7Thickness §f%d mm §7· score §f%s §7· cutting wheel §f%.0f %% §7· glass stock §f%.0f §7panels (+%d blocks, %d float sheets)", t, SCORE[ix("s_score", 3)], wheel * 100, stock, count(0, TileGlassShop::glass), count(0, TileGlassShop::floatGlass)));
                s.line(fmt("§7Edge §f%s §7(%d s) · wheel glaze §f%.0f %% §7· washer %s", EDGE[ix("s_edge", 4)], EDGE_T[ix("s_edge", 4)], belts * 100, ctl.get("k_wash") == 1 ? "§aDI water" : "§cOFF"));
                s.line("§7Edge finish → quench break chance at 120 MPa:");
                for (int e = 0; e < EDGE.length; e++) s.line(fmt("  §f%-12s §7%.1f %% (shelled score %.1f %%)", EDGE[e], breakP(e, false, 120) * 100, breakP(e, true, 120) * 100));
                s.bar("WHEEL", wheel, 1, wheel > 0.8 ? R : G, f0(wheel * 100) + " %");
                s.bar("GRINDER", belts, 1, belts > 0.8 ? R : G, f0(belts * 100) + " %");
                s.button("s_thk", t + " MM", Pg.PURPLE).button("s_score", "SCORE " + SCORE[ix("s_score", 3)], Pg.PURPLE).button("wheelchg", "WHEEL CHANGE", Pg.GREY).button("s_edge", EDGE[ix("s_edge", 4)], Pg.PURPLE)
                        .button("dress", "DRESS WHEELS", Pg.GREY).button("k_wash", "WASHER", ctl.get("k_wash") == 1 ? Pg.GREEN : Pg.GREY);
            }
            case 2 -> {
                s.pen("FURNACE °C", 0xFF8030, 0, 750, FTEMP[ix("s_ftemp", 6)], tFce.get()).pen("σ MPa", 0x60C0FF, 0, 200, 90, tSig.get()).span("last 4 min");
                double exit = FTEMP[ix("s_ftemp", 6)] - 10;
                s.line(fmt("§7Furnace set §f%d °C §7now §f%.0f °C §7· heat §f%d s §7for %d mm · exit ≈ %.0f °C%s", FTEMP[ix("s_ftemp", 6)], fceT, 40 * t, t, exit, exit >= 690 ? " §cROLLER WAVE" : ""));
                s.line(fmt("§7Quench: delay §f%.1f s §7air §f%s §7→ predicted σ by thickness:", QDELAY[ix("s_qdelay", 4)], QAIR[ix("s_qair", 3)]));
                for (int th : THK) {
                    double tq = quenchT(exit, QDELAY[ix("s_qdelay", 4)], th), sg = sigma(tq, ix("s_qair", 3), th);
                    s.line(fmt("  §f%2d mm §7Tq %.0f °C · σ %.0f MPa · %s", th, tq, sg, sg >= 90 ? "§aTEMPERED" : "§6" + temperClass(sg)));
                }
                s.line(fmt("§7Last panel: Tq %.0f °C, σ %.0f MPa · explosions §f%d §7· heat soak %s §7(NiS caught §f%d§7)", lastTq, lastSigma, explosions, ctl.get("k_hst") == 1 ? "§aON (2 h at 290 °C)" : "§7off", nisCaught));
                s.button("k_fce", "FURNACE", ctl.get("k_fce") == 1 ? Pg.GREEN : Pg.GREY).button("s_ftemp", FTEMP[ix("s_ftemp", 6)] + " °C", Pg.PURPLE).button("s_qdelay", "DELAY " + QDELAY[ix("s_qdelay", 4)], Pg.PURPLE)
                        .button("s_qair", "AIR " + QAIR[ix("s_qair", 3)], Pg.PURPLE).button("k_hst", "HEAT SOAK", ctl.get("k_hst") == 1 ? Pg.GREEN : Pg.GREY).button("cullet", "CLEAR CULLET", cullet ? Pg.RED : Pg.GREY);
            }
            case 3 -> {
                s.line("§7Silver coat → reflectance (A ≥ 94 %, B ≥ 88 %) and silver used:");
                for (int nm : COAT) s.line(fmt("  §f%3d nm §7R %.1f %% · %d gold nugget(s)", nm, reflect(nm) * 100, silverNeed(nm)));
                s.line(fmt("§7Copper + back paint %s §7· sensitiser %d · gold %d · silver %d · mirrors made §f%d", ctl.get("k_paint") == 1 ? "§aON" : "§cOFF", count(1, TileGlassShop::ironN), count(1, TileGlassShop::goldN), count(1, TileGlassShop::silverN), mirrors));
                for (String r : results) s.line(r);
                s.button("s_coat", COAT[ix("s_coat", 5)] + " NM", Pg.PURPLE).button("k_paint", "BACK PAINT", ctl.get("k_paint") == 1 ? Pg.GREEN : Pg.GREY).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            default -> {
                mimicLine(s, 6, new String[]{"CUT", "EDGE", "WASH", "FCE", "QUENCH", "SOAK", "SILVER", "QC"}, new String[]{"s_score", "s_edge", "k_wash", "k_fce", "cullet", "k_hst", "s_coat", "zout"},
                        new int[]{0x80B0C0, 0x6090A0, 0x4080C0, 0xC05020, 0x60A0E0, 0xA06030, 0xC0C0D0, 0x30A050});
                s.box(4, 28, 20, 10, 0x80B0C0, "GLASS/" + f0(stock) + "+" + count(0, x -> true), "zglass");
                s.box(28, 28, 20, 10, 0xC0A040, "CHEMICALS/" + count(1, x -> true), "zchem");
                s.box(52, 28, 20, 10, cullet ? 0xC03020 : fceT >= FTEMP[ix("s_ftemp", 6)] - 10 ? 0xC05020 : 0x505860, "FURNACE/" + f0(fceT) + " C", "k_fce");
                s.box(76, 28, 20, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "OUT/" + made, "zout");
                s.bar("FURNACE", fceT, 750, G, f0(fceT) + " / " + FTEMP[ix("s_ftemp", 6)] + " °C");
                s.bar("LAST σ", lastSigma, 200, lastSigma >= 90 ? G : A, f0(lastSigma) + " MPa");
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_rcp", RCP[rcp()], Pg.PURPLE).button("s_qty", "QTY " + QTY[ix("s_qty", QTY.length)], Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
        }
    }

    @Override
    protected void store2(NBTTagCompound t) {
        t.setDouble("fceT", fceT); t.setDouble("stock", stock); t.setDouble("wheel", wheel); t.setDouble("belts", belts); t.setBoolean("cullet", cullet);
        t.setInteger("panels", panels); t.setInteger("tempered", tempered); t.setInteger("mirrors", mirrors); t.setInteger("explosions", explosions); t.setInteger("nisCaught", nisCaught);
    }

    @Override
    protected void restore2(NBTTagCompound t) {
        fceT = t.hasKey("fceT") ? t.getDouble("fceT") : 20; stock = t.getDouble("stock"); wheel = t.getDouble("wheel"); belts = t.getDouble("belts"); cullet = t.getBoolean("cullet");
        panels = t.getInteger("panels"); tempered = t.getInteger("tempered"); mirrors = t.getInteger("mirrors"); explosions = t.getInteger("explosions"); nisCaught = t.getInteger("nisCaught");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // 6 mm, 640 °C set (exit 630), 0.5 s, MED air: tempered; 4 s delay: not; 4 mm needs HIGH air
        double s6 = sigma(quenchT(630, 0.5, 6), 1, 6);
        if (s6 < 90) bad.add(fmt("6 mm normal quench σ %.0f", s6));
        if (sigma(quenchT(630, 4, 6), 1, 6) >= 90) bad.add("a 4 s transfer should lose the temper");
        if (sigma(quenchT(630, 0.5, 4), 1, 4) >= 90 || sigma(quenchT(630, 0.5, 4), 2, 4) < 90) bad.add("4 mm needs HIGH air to temper");
        if (sigma(quenchT(600, 0.5, 6), 1, 6) >= 90) bad.add("a 610 °C furnace should not temper 6 mm");
        if (!temperClass(60).equals("HEAT STRENGTHENED") || !temperClass(10).equals("ANNEALED")) bad.add("temper classes");
        if (breakP(0, false, 120) < 0.25 || breakP(3, false, 120) > 0.03 || breakP(3, true, 120) <= breakP(3, false, 120)) bad.add("break chance vs edge / shelling");
        if (reflect(80) < 0.94 || reflect(40) >= 0.88) bad.add(fmt("reflectance 80 nm %.3f / 40 nm %.3f", reflect(80), reflect(40)));
        if (silverNeed(60) != 1 || silverNeed(80) != 2) bad.add("silver used");
        return bad;
    }
}
