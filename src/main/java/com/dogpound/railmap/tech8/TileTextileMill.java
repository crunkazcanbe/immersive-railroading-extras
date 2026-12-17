package com.dogpound.railmap.tech8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Textile Mill (batch 8 D #16), three blocks wide: a 96-spindle ring spinning frame feeding a yarn creel, and two air-jet
 * looms weaving it into 5 m bolts of greige cloth for the Dye Vat (then seat moquette for the train interiors).
 * <ul>
 *   <li><b>Spinning</b>: the DRAFT sets the yarn count (tex = 600 / draft); TWIST (turns per metre) gives the strength -
 *   the best twist for a count is about 3000 / √tex; under-twisted yarn is weak, over-twisted is slow and harsh. Each
 *   spindle delivers rpm / TPM metres a minute. ENDS DOWN (broken yarns) rise with the cube of the spindle speed, with
 *   weak yarn and with dry air - the HUMIDIFIER holds the room at 60 % RH. A broken end stops its spindle until it is
 *   PIECED up (by hand, 8 a push) or the ROBOT PIECER walks the frame (one end every 4 s).</li>
 *   <li><b>Weaving</b>: two looms at the PICK RATE (picks a minute); the WEAVE sets picks per cm and the yarn a metre
 *   (PLAIN 20/cm 250 g, TWILL 28/cm 320 g, MOQUETTE pile 40/cm 650 g - the seat cloth). Warp breaks stop a loom (MEND
 *   it) and leave a mark in the cloth; high WARP TENSION and fast picks break more, slack tension weaves loose cloth.</li>
 * </ul>
 * Raw material: wool (any colour) or string (4 string ≈ 1 wool) in the input store. Time is compressed (x20).
 */
public class TileTextileMill extends T8Tile {
    static final int[] SPIN = {8000, 10000, 12000, 14000, 16000, 18000};
    static final int[] TWIST = {500, 600, 700, 800, 900, 1000};
    static final int[] DRAFT = {20, 25, 30, 35, 40};
    static final int[] PICK = {400, 500, 600, 700, 800};
    static final String[] WEAVE = {"PLAIN", "TWILL", "MOQUETTE"};
    static final int[] PPCM = {20, 28, 40};
    static final int[] GPM = {250, 320, 650};
    static final String[] WARP = {"SLACK", "NORMAL", "TIGHT"};
    static final int SPINDLES = 96;
    static final double SIM = 20, BOLT_M = 5, WOOL_G = 250, STRING_G = 60;

    double fibre, yarn, yarnQ = 80, rh = 45, robotAcc;
    int endsDown, bolts, breaksTotal;
    final double[] loomM = new double[2], loomQ = {100, 100};
    final boolean[] loomStop = new boolean[2];
    final int[] loomBreaks = new int[2];
    boolean started;
    double gpsNow;
    final Trend tRh = new Trend(240), tEnds = new Trend(240), tYarn = new Trend(240), tL1 = new Trend(240), tL2 = new Trend(240);

    public TileTextileMill() { super("Wool + string", 18, "Greige bolts", 9); }

    int spin() { return SPIN[Math.floorMod(ctl.get("s_spin"), SPIN.length)]; }
    int twist() { return TWIST[Math.floorMod(ctl.get("s_twist"), TWIST.length)]; }
    int draft() { return DRAFT[Math.floorMod(ctl.get("s_draft"), DRAFT.length)]; }
    int pick() { return PICK[Math.floorMod(ctl.get("s_pick"), PICK.length)]; }
    int weave() { return Math.floorMod(ctl.get("s_weave"), WEAVE.length); }
    int warp() { return Math.floorMod(ctl.get("s_warp"), WARP.length); }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean hum() { return ctl.get("k_hum") == 1; }
    boolean robot() { return ctl.get("k_robot") == 1; }
    boolean running() { return live() && runKey() && !estop() && started; }

    double tex() { return 600.0 / draft(); }
    static double bestTwist(double tex) { return 3000 / Math.sqrt(tex); }
    /** yarn strength 0..1: best at the optimum twist, weak under it, a little harsh over it */
    static double strength(double tpm, double tex) { double r = tpm / bestTwist(tex); return r < 1 ? Math.max(0.2, 1 - (1 - r) * 1.6) : Math.max(0.5, 1 - (r - 1) * 0.5); }
    /** expected ends down per second on the whole frame */
    static double endsRate(int rpm, double str, double rh) {
        double dry = rh >= 55 && rh <= 65 ? 1 : 1 + Math.abs(rh - 60) / 8;
        return 0.05 * Math.pow(rpm / 12000.0, 3) * dry / (str * str);
    }

    @Override public String wiredName() { return "Textile mill " + tag(); }
    @Override protected double watts() {
        boolean r = running();
        double w = 1200 + (hum() ? 3000 : 0) + (robot() ? 400 : 0);
        if (r) w += 22000 * (SPINDLES - endsDown) / (double) SPINDLES * Math.pow(spin() / 12000.0, 2);
        for (int l = 0; l < 2; l++) if (r && !loomStop[l]) w += 7500 * pick() / 600.0 + 4000;    // air-jet looms burn compressed air
        return w;
    }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %d/%d spindles up · yarn %.0f g · looms %s/%s · %d bolts · RH %.0f %%%s", running() ? "RUN" : "STOP", SPINDLES - endsDown, SPINDLES, yarn,
                loomStop[0] ? "STOP" : "RUN", loomStop[1] ? "STOP" : "RUN", bolts, rh, estop() ? " · E-STOP" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || loomStop[0] || loomStop[1] || endsDown > 20 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("endsDown", endsDown); m.put("yarnG", yarn); m.put("bolts", bolts); m.put("rh", rh); m.put("supply", mains.what); }

    @Override protected void onEstop() { started = false; }

    @Override
    protected void second() {
        boolean on = live(), run = running();
        double k = Tech8Config.processSpeed;
        rh += ((on && hum() ? 60 : 42) - rh) * 0.03;
        // ---- feed: sliver from wool / string into the drafting ---------------------------------------------------
        if (run && fibre < 100) {
            int w = find(s -> !s.isEmpty() && s.getItem() == Item.getItemFromBlock(Blocks.WOOL));
            if (w >= 0) { in.decrStackSize(w, 1); in.markDirty(); fibre += WOOL_G; }
            else { int st = find(s -> !s.isEmpty() && s.getItem() == Items.STRING); if (st >= 0) { in.decrStackSize(st, 1); in.markDirty(); fibre += STRING_G; } }
        }
        // ---- spinning frame -----------------------------------------------------------------------------------------
        double str = strength(twist(), tex());
        gpsNow = 0;
        if (run && fibre > 0 && yarn < 3000) {
            int up = SPINDLES - endsDown;
            double mps = up * spin() / (double) twist() / 60.0 * SIM * k;                 // metres a second, whole frame
            double g = Math.min(fibre, mps * tex() / 1000);
            fibre -= g; yarn += g; gpsNow = g;
            yarnQ += (100 * str * (twist() > bestTwist(tex()) * 1.25 ? 0.85 : 1) - yarnQ) * 0.05;
            double lam = endsRate(spin(), str, rh) * k;
            int nb = poisson(lam);
            if (nb > 0 && up > 0) { endsDown = Math.min(SPINDLES, endsDown + nb); breaksTotal += nb; if (world.rand.nextInt(3) == 0) PackSounds.play(world, pos, "grid.relay_click", 0.3f, 1.6f); }
        }
        if (robot() && on && endsDown > 0 && (robotAcc += k) >= 4) { robotAcc = 0; endsDown--; }
        // ---- looms --------------------------------------------------------------------------------------------------
        int wv = weave();
        for (int l = 0; l < 2; l++) {
            if (!run || loomStop[l]) continue;
            double mps = pick() / (PPCM[wv] * 100.0) / 60.0 * SIM * k;                  // fabric metres a second
            double need = mps * GPM[wv];
            if (yarn < need) continue;                                               // creel empty: the loom waits
            yarn -= need; loomM[l] += mps;
            double brk = 0.004 * Math.pow(pick() / 600.0, 2) * (warp() == 2 ? 2.5 : warp() == 0 ? 0.6 : 1) * (1.6 - str * 0.6) * (wv == 2 ? 1.4 : 1) * k;
            if (world.rand.nextDouble() < brk) {
                loomStop[l] = true; loomBreaks[l]++; loomQ[l] -= 3; breaksTotal++;
                note("LOOM " + (l + 1) + " WARP BREAK at " + f1s(loomM[l]) + " m - MEND");
                PackSounds.play(world, pos, "machine.clunk", 0.6f, 1.5f);
            }
            if (loomM[l] >= BOLT_M) doff(l, wv, str);
        }
        tRh.add((float) rh); tEnds.add(endsDown); tYarn.add((float) yarn); tL1.add((float) loomM[0]); tL2.add((float) loomM[1]);
        // ---- alarms -------------------------------------------------------------------------------------------------
        alarm("ends", on && run && endsDown > SPINDLES / 5, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "SPINNING FRAME at %s: %d ends down - piece up (robot piecer), slow the spindles, humidify", tag(), endsDown));
        alarm("loom", on && run && (loomStop[0] || loomStop[1]), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "LOOM STOPPED (warp break) at textile mill " + tag() + " - MEND");
        alarm("rh", on && run && (rh < 50 || rh > 70), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "MILL HUMIDITY %.0f %% at %s - yarn breaks in dry air: humidifier on", rh, tag()));
        alarm("feed", on && run && fibre <= 0 && find(s -> !s.isEmpty() && (s.getItem() == Item.getItemFromBlock(Blocks.WOOL) || s.getItem() == Items.STRING)) < 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "Textile mill " + tag() + " out of fibre - wool or string into the input store");
        alarm("full", on && outFreeSlots() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "Textile mill " + tag() + " output store full");
        // ---- panel --------------------------------------------------------------------------------------------------
        put("run", on && run); put("esd", powered() && estop()); put("spinl", on && run && gpsNow > 0); put("huml", on && rh >= 55 && rh <= 65); put("endsl", on && endsDown > 0);
        put("robl", on && robot()); put("l1l", on && run && !loomStop[0] && yarn > 0); put("l2l", on && run && !loomStop[1] && yarn > 0); put("brk1", on && loomStop[0]); put("brk2", on && loomStop[1]);
        put("creell", on && yarn < 200);
        put("g_spin", on && run ? spin() * 100 / 18000 : 0); put("g_rh", (int) clamp(rh, 0, 100)); put("g_creel", (int) clamp(yarn / 30, 0, 100));
        put("g_l1", (int) (loomM[0] / BOLT_M * 100)); put("g_l2", (int) (loomM[1] / BOLT_M * 100));
        text("rh", String.format(Locale.ROOT, "RH %.0f%%", rh));
        text("ends", String.format(Locale.ROOT, "DOWN %d/%d", endsDown, SPINDLES));
        text("yarn", String.format(Locale.ROOT, "YARN %.0f G", yarn));
        text("tex", String.format(Locale.ROOT, "%.0f TEX %d", tex(), twist()));
        text("l1", String.format(Locale.ROOT, "L1 %.1f/%.0f M", loomM[0], BOLT_M));
        text("l2", String.format(Locale.ROOT, "L2 %.1f/%.0f M", loomM[1], BOLT_M));
        text("pick", pick() + " PPM " + WEAVE[wv]);
        text("made", "BOLTS " + bolts);
    }

    void doff(int l, int wv, double str) {
        int q = (int) Math.round(clamp(loomQ[l] * (yarnQ / 100) * (warp() == 0 ? 0.85 : 1), 0, 100));
        ItemStack b = ItemTech8.make(ItemTech8.M.GREIGE, 1, q, bolts + 1);
        b.getTagCompound().setInteger("weave", wv);
        if (!deliver(b)) { loomM[l] = BOLT_M; loomStop[l] = true; return; }
        bolts++;
        event(String.format(Locale.ROOT, "LOOM %d doffed a %s bolt: %.0f m, %d warp breaks, quality %d %%", l + 1, WEAVE[wv], BOLT_M, loomBreaks[l], q));
        loomM[l] = 0; loomQ[l] = 100; loomBreaks[l] = 0;
        PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1f);
    }

    int poisson(double lam) {
        if (lam <= 0) return 0;
        double l = Math.exp(-Math.min(lam, 30)), p = 1; int n = 0;
        do { n++; p *= world.rand.nextDouble(); } while (p > l && n < 60);
        return n - 1;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start":
                if (!runKey()) return "§cRUN key is OFF";
                if (estop()) return "§cE-STOP is in" + (ownEstop() ? "" : " (DCS ESD)");
                started = true; event("MILL START (" + who(p) + ")"); PackSounds.play(world, pos, "grid.motor_start", 0.7f, 1f); return "§aSpinning frame + looms running";
            case "stop": started = false; event("MILL STOP (" + who(p) + ")"); return "§eMill stopped";
            case "piece": { int n = Math.min(8, endsDown); endsDown -= n; return n == 0 ? "§7No ends down" : "§a" + n + " ends pieced up - " + endsDown + " still down"; }
            case "mend1": case "mend2": {
                int l = id.equals("mend1") ? 0 : 1;
                if (!loomStop[l]) return "§7Loom " + (l + 1) + " is running";
                loomStop[l] = false; note("LOOM " + (l + 1) + " mended + restarted (" + who(p) + ")"); return "§aLoom " + (l + 1) + " mended - the knot leaves a mark in the cloth";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Textile Mill " + tag(), (running() ? "§aRUN" : "§7STOP") + (estop() ? " §cE-STOP" : "") + " §f" + bolts + " bolts", page, "OVERVIEW", "TRENDS", "SPINNING", "WEAVING", "MATERIALS", "LOG");
        int wv = weave();
        double str = strength(twist(), tex());
        switch (page) {
            case 1 -> {
                s.pen("RH %", 0x60C0FF, 30, 80, 60, tRh.get()).pen("ENDS DOWN", 0xFF5040, 0, SPINDLES, SPINDLES / 5.0, tEnds.get()).pen("YARN g", 0x60FF60, 0, 3000, Double.NaN, tYarn.get())
                        .pen("LOOM1 m", 0xFFB020, 0, BOLT_M, Double.NaN, tL1.get()).pen("LOOM2 m", 0xE060FF, 0, BOLT_M, Double.NaN, tL2.get()).span("last 4 min");
                s.button("k_hum", "HUMIDIFIER", Pg.CYAN).button("k_robot", "ROBOT", Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Count §f%.0f tex §7(draft %d) · twist §f%d TPM §7(best ~%.0f) · spindles §f%d rpm", tex(), draft(), twist(), bestTwist(tex()), spin()));
                s.line(String.format(Locale.ROOT, "§7Delivery §f%.1f m/min §7a spindle · frame §f%.1f g/s §7· expected ends down §f%.2f /min", spin() / (double) twist(), gpsNow, endsRate(spin(), str, rh) * 60));
                s.bar("STRENGTH", str * 100, 100, str > 0.85 ? Pg.GREEN : Pg.AMBER, f0(str * 100) + " %");
                s.bar("SPINDLES UP", SPINDLES - endsDown, SPINDLES, endsDown > SPINDLES / 5 ? Pg.RED : Pg.GREEN, (SPINDLES - endsDown) + " / " + SPINDLES);
                s.bar("HUMIDITY", rh, 100, rh >= 55 && rh <= 65 ? Pg.GREEN : Pg.AMBER, f0(rh) + " % RH");
                s.bar("FIBRE", fibre, WOOL_G, Pg.BLUE, f0(fibre) + " g in the drafting");
                s.button("s_spin", "SPINDLE", Pg.BLUE).button("s_twist", "TWIST", Pg.BLUE).button("s_draft", "DRAFT", Pg.BLUE).button("piece", "PIECE UP", Pg.GREEN).button("k_robot", "ROBOT", Pg.PURPLE).button("k_hum", "HUMID", Pg.CYAN);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Weave §f%s §7(%d picks/cm, %d g/m) · pick rate §f%d ppm §7· warp tension §f%s", WEAVE[wv], PPCM[wv], GPM[wv], pick(), WARP[warp()]));
                for (int l = 0; l < 2; l++) s.bar("LOOM " + (l + 1), loomM[l], BOLT_M, loomStop[l] ? Pg.RED : Pg.GREEN, String.format(Locale.ROOT, "%.2f m %s · %d breaks · q %.0f", loomM[l], loomStop[l] ? "STOPPED" : "", loomBreaks[l], loomQ[l]));
                s.bar("CREEL", yarn, 3000, yarn < 200 ? Pg.RED : Pg.BLUE, f0(yarn) + " g yarn");
                s.line("§7Moquette (pile) is the railway seat cloth: dye + FR-finish it in the Dye Vat.");
                s.button("s_pick", "PICK RATE", Pg.BLUE).button("s_weave", "WEAVE", Pg.PURPLE).button("s_warp", "TENSION", Pg.BLUE).button("mend1", "MEND 1", Pg.GREEN).button("mend2", "MEND 2", Pg.GREEN);
            }
            case 4 -> {
                int wool = 0, string = 0;
                for (int i = 0; i < in.getSizeInventory(); i++) { ItemStack x = in.getStackInSlot(i); if (x.getItem() == Item.getItemFromBlock(Blocks.WOOL)) wool += x.getCount(); else if (x.getItem() == Items.STRING) string += x.getCount(); }
                s.line(String.format(Locale.ROOT, "§7Store: §f%d §7wool (%.0f g each) · §f%d §7string (%.0f g each)", wool, WOOL_G, string, STRING_G));
                s.line(String.format(Locale.ROOT, "§7A %s bolt (%.0f m) takes §f%.0f g §7of yarn ≈ %.1f wool", WEAVE[wv], BOLT_M, BOLT_M * GPM[wv], BOLT_M * GPM[wv] / WOOL_G));
                s.line(String.format(Locale.ROOT, "§7Bolts §f%d §7· breaks (ends + warp) §f%d §7· drawing §f%.1f kW", bolts, breaksTotal, watts() / 1000));
                s.button("inv", "FIBRE STORE", Pg.GREY).button("outv", "BOLT STORE", Pg.GREY);
            }
            case 5 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.box(2, 4, 14, 12, Pg.BLUE, "FIBRE", "inv");
                s.pipe(16, 10, 20, 10, 0x90A0B0, running() && fibre > 0);
                s.box(20, 2, 26, 16, !running() ? Pg.GREY : endsDown > SPINDLES / 5 ? Pg.AMBER : Pg.GREEN, "RING FRAME " + (SPINDLES - endsDown) + "/" + SPINDLES, "piece");
                s.pipe(46, 10, 52, 10, 0x90A0B0, gpsNow > 0);
                s.box(52, 2, 16, 16, yarn < 200 ? Pg.AMBER : Pg.CYAN, "CREEL " + f0(yarn) + "G", "");
                for (int l = 0; l < 2; l++) {
                    s.pipe(60, 18, 34 + l * 34, 26, 0x90A0B0, running() && !loomStop[l]);
                    s.box(22 + l * 34, 26, 26, 14, loomStop[l] ? Pg.RED : running() ? Pg.GREEN : Pg.GREY, "LOOM " + (l + 1) + " " + f1s(loomM[l]) + "M", "mend" + (l + 1));
                }
                s.box(84, 30, 14, 12, Pg.PURPLE, "BOLTS " + bolts, "outv");
                s.line(String.format(Locale.ROOT, "§7%.0f tex @ %d TPM · %d rpm · RH %.0f %% · %s %d ppm · ends down §f%d", tex(), twist(), spin(), rh, WEAVE[wv], pick(), endsDown));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("piece", "PIECE", Pg.BLUE).button("mend1", "MEND 1", Pg.GREEN).button("mend2", "MEND 2", Pg.GREEN).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        saveStores(t);
        t.setDouble("fibre", fibre); t.setDouble("yarn", yarn); t.setDouble("yq", yarnQ); t.setDouble("rh", rh); t.setInteger("ends", endsDown); t.setInteger("bolts", bolts); t.setInteger("brk", breaksTotal);
        for (int l = 0; l < 2; l++) { t.setDouble("lm" + l, loomM[l]); t.setDouble("lq" + l, loomQ[l]); t.setBoolean("ls" + l, loomStop[l]); t.setInteger("lb" + l, loomBreaks[l]); }
        t.setBoolean("on", started);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        loadStores(t);
        fibre = t.getDouble("fibre"); yarn = t.getDouble("yarn"); yarnQ = t.hasKey("yq") ? t.getDouble("yq") : 80; rh = t.hasKey("rh") ? t.getDouble("rh") : 45;
        endsDown = t.getInteger("ends"); bolts = t.getInteger("bolts"); breaksTotal = t.getInteger("brk");
        for (int l = 0; l < 2; l++) { loomM[l] = t.getDouble("lm" + l); loomQ[l] = t.hasKey("lq" + l) ? t.getDouble("lq" + l) : 100; loomStop[l] = t.getBoolean("ls" + l); loomBreaks[l] = t.getInteger("lb" + l); }
        started = t.getBoolean("on");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double tex = 600.0 / 30;
        if (Math.abs(bestTwist(tex) - 671) > 2) bad.add("best twist for 20 tex: " + bestTwist(tex));
        if (strength(700, tex) < 0.9) bad.add("700 TPM on 20 tex should be strong");
        if (strength(500, tex) > 0.7) bad.add("500 TPM on 20 tex should be weak");
        // a humid frame at 12,000 rpm with good twist drops few ends; dry + 18,000 rpm + weak yarn drops many
        double good = endsRate(12000, strength(700, tex), 60), badR = endsRate(18000, strength(500, tex), 40);
        if (good * 60 > 4) bad.add(String.format(Locale.ROOT, "good settings drop %.1f ends a minute", good * 60));
        if (badR < good * 10) bad.add("bad settings should drop 10x the ends");
        // a moquette bolt takes ~3,250 g of yarn = 13 wool; the frame makes it in a few minutes
        double gps = 96 * 12000 / 700.0 / 60 * SIM * tex / 1000;
        if (BOLT_M * GPM[2] / gps > 600) bad.add("a moquette bolt takes " + (BOLT_M * GPM[2] / gps) + " s of spinning");
        return bad;
    }
}
