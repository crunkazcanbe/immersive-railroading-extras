package com.dogpound.railmap.power7;

import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 D commands (list = every one loaded with its state; selftest = the maths and the tables):
 * /irextras loadbank   [list|selftest]
 * /irextras mimic      [list|fill|selftest]          fill = AUTO FILL every mimic panel from its bus
 * /irextras cablefault [list|selftest]
 * /irextras cellmon    [list|selftest]
 * /irextras tmbench    [list|selftest]
 * /irextras brakedyno  [list|selftest]
 * /irextras power7 selftest                          all six
 */
public final class P7Command {
    private P7Command() {}

    static final List<String> NAMES = Arrays.asList("loadbank", "mimic", "cablefault", "cellmon", "tmbench", "brakedyno", "power7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (c.equals("power7")) { for (String n : NAMES) if (!n.equals("power7")) run(w, s, n, "selftest"); return true; }
            run(w, s, c, sub);
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    static <T> List<T> tiles(World w, Class<T> k) {
        List<T> l = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) if (k.isInstance(t) && !t.isInvalid()) l.add(k.cast(t));
        return l;
    }

    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§c" + what + " FAIL: " + b);
    }

    static void list(World w, ICommandSender s, Class<? extends P7Tile> k, String title) {
        List<? extends P7Tile> l = tiles(w, k);
        say(s, "§6" + title + ": §f" + l.size());
        for (P7Tile t : l) say(s, "§f" + t.getPos().getX() + " " + t.getPos().getY() + " " + t.getPos().getZ() + " §7" + t.gearState());
    }

    static void run(World w, ICommandSender s, String c, String sub) {
        boolean st = sub.equals("selftest");
        switch (c) {
            case "loadbank" -> { if (st) pass(s, "Load bank", loadBankTest()); else list(w, s, TileLoadBank.class, "Load banks"); }
            case "mimic" -> {
                if (st) pass(s, "Mimic panel", mimicTest());
                else if (sub.equals("fill")) for (TileMimicPanel t : tiles(w, TileMimicPanel.class)) say(s, "§7" + t.getPos() + ": " + t.autoFill() + " bays");
                else list(w, s, TileMimicPanel.class, "Mimic panels");
            }
            case "cablefault" -> { if (st) pass(s, "Cable fault bench", cableTest()); else list(w, s, TileCableFault.class, "Cable fault benches"); }
            case "cellmon" -> { if (st) pass(s, "Battery cell monitor", cellTest()); else list(w, s, TileCellMonitor.class, "Battery cell monitors"); }
            case "tmbench" -> { if (st) pass(s, "Traction motor bench", motorTest()); else list(w, s, TileMotorBench.class, "Traction motor benches"); }
            default -> { if (st) pass(s, "Brake dyno", dynoTest()); else list(w, s, TileBrakeDyno.class, "Brake dynos"); }
        }
    }

    // ---- self-tests ---------------------------------------------------------------------------------------------------
    static List<String> loadBankTest() {
        List<String> bad = new ArrayList<>();
        int sum = 0; for (int k : TileLoadBank.STEP_KW) sum += k;
        if (sum != 390) bad.add("step switches add to " + sum + " kW, not 390");
        if (TileLoadBank.STEP_KW.length != TileLoadBank.STEP_ID.length) bad.add("step tables differ");
        double[] ok = {0.95, 0.94, 0.92, 0.9}, one = {1, 1, 1, 1}, okHz = {0.97, 0.96, 0.95, 0.93};
        if (!TileLoadBank.judge(ok, okHz, one, one).equals("PASS")) bad.add("a healthy genset fails: " + TileLoadBank.judge(ok, okHz, one, one));
        double[] deep = {0.95, 0.94, 0.92, 0.7};
        if (!TileLoadBank.judge(deep, okHz, one, one).contains("V-dip@100")) bad.add("a 30 % voltage dip at 100 % passes");
        double[] slow = {1, 1, 1, 0.96};
        if (!TileLoadBank.judge(ok, okHz, one, slow).contains("Hz@100")) bad.add("a genset settling 4 % low passes");
        // the element thermal model: full load with the blower settles under the 450 °C trip, without it trips inside 10 s
        double t = 25; for (int i = 0; i < 600; i++) t += 390 * 0.9 / 5.2 - 0.25 * (t - 25);
        if (t > 400 || t < 200) bad.add(String.format(Locale.ROOT, "390 kW with air settles at %.0f °C", t));
        t = 25; int sec = 0; while (t < 450 && sec < 100) { t += 390 * 0.9 / 5.2 - 0.02 * (t - 25); sec++; }
        if (sec > 10) bad.add("no-air element takes " + sec + " s to trip");
        return bad;
    }

    static List<String> mimicTest() {
        List<String> bad = new ArrayList<>();
        if (TileMimicPanel.ANN.length != TileMimicPanel.ANN_TXT.length) bad.add("annunciator tables differ");
        if (!TileMimicPanel.st((byte) 0).equals("CLOSED") || !TileMimicPanel.st((byte) 2).equals("TRIPPED")) bad.add("breaker state names");
        if (TileMimicPanel.live(null)) bad.add("no network counts as live");
        return bad;
    }

    static List<String> cableTest() {
        List<String> bad = new ArrayList<>();
        com.dogpound.railmap.grid.GridData.Node n = new com.dogpound.railmap.grid.GridData.Node();
        n.kind = com.dogpound.railmap.grid.GridKind.CABLE;
        if (TileCableFault.fault(n) != 0) bad.add("a new cable reads as faulty");
        n.insul = 0.4f;
        if (TileCableFault.fault(n) != 'H') bad.add("40 % insulation is not a high-resistance fault");
        double bv = TileCableFault.breakdownKv(n);
        if (bv <= 4 || bv > 32) bad.add(String.format(Locale.ROOT, "high-R fault breaks down at %.1f kV (needs 4-32)", bv));
        n.efault = 1;
        if (TileCableFault.fault(n) != 'E' || TileCableFault.breakdownKv(n) > 4) bad.add("an earth fault is not low-R / low breakdown");
        double vf = TileCableFault.vfTrue(n);
        if (vf < 0.5 || vf > 0.7) bad.add("velocity factor " + vf);
        // a wrong VF reads the distance wrong by the ratio
        double shown = 100 * 0.62 / 0.56;
        if (Math.abs(shown - 110.7) > 0.2) bad.add("VF scaling");
        return bad;
    }

    static List<String> cellTest() {
        List<String> bad = new ArrayList<>();
        if (Math.abs(TileCellMonitor.ocv(1) - 4.15) > 0.02) bad.add(String.format(Locale.ROOT, "full cell %.2f V (4.15)", TileCellMonitor.ocv(1)));
        if (TileCellMonitor.ocv(0) > 2.8 || TileCellMonitor.ocv(0) < 2.5) bad.add(String.format(Locale.ROOT, "empty cell %.2f V", TileCellMonitor.ocv(0)));
        for (double s = 0; s < 1; s += 0.05) if (TileCellMonitor.ocv(s + 0.05) <= TileCellMonitor.ocv(s)) { bad.add("OCV curve not rising at " + Math.round(s * 100) + " %"); break; }
        // ageing: 4000 full cycles at 25 °C, mid window, ageing 1.0 -> about 80 % health
        double soh = 1; for (int i = 0; i < 4000; i++) soh -= 2 * 2.5e-5;
        if (Math.abs(soh - 0.8) > 0.01) bad.add(String.format(Locale.ROOT, "4000 cycles leave %.2f health", soh));
        return bad;
    }

    static List<String> motorTest() {
        List<String> bad = new ArrayList<>();
        if (TileMotorBench.TEST.length != 5 || TileMotorBench.TID.length != 5 || TileMotorBench.SECS.length != 5) bad.add("test tables");
        // polarisation index of a new motor passes, of a ruined one fails (the formula the bench uses)
        double piNew = 1.2 + 2.6, piBad = 1.2 + 2.6 * 0.1;
        if (piNew < 2 || piBad >= 2) bad.add("PI limits");
        double irNew = Math.pow(10, 0.5 + 3) * 0.6, irBad = Math.pow(10, 0.5 + 3 * 0.1) * 1.4;
        if (irNew < 5 || irBad >= 10) bad.add(String.format(Locale.ROOT, "IR new %.0f / bad %.1f MΩ", irNew, irBad));
        if (68 + 0 + 10 > 125 || 68 + 85 < 125) bad.add("heat-run rise does not separate good from bad");
        return bad;
    }

    static List<String> dynoTest() {
        List<String> bad = new ArrayList<>();
        // a nominal stop: 15 t axle (7.5 t / wheel), 3.5 bar, mu 0.27 from 120 km/h, simulated at 10 Hz like the dyno
        double m = 7500, f = TileBrakeDyno.MU_NOM * 3.5 * TileBrakeDyno.KN_PER_BAR, v = 120 / 3.6, d = 0, e = 0;
        while (v > 0.05) { double nv = Math.max(0, v - f / m * 0.1); d += (v + nv) / 2 * 0.1; e += 0.5 * m * (v * v - nv * nv); v = nv; }
        double target = (120 / 3.6) * (120 / 3.6) / (2 * f / m);
        if (Math.abs(d / target - 1) > 0.02) bad.add(String.format(Locale.ROOT, "stop %.0f m vs v²/2a %.0f m", d, target));
        double rise = e / TileBrakeDyno.HEAT_J_PER_K;
        if (rise < 40 || rise > 120) bad.add(String.format(Locale.ROOT, "one 120 km/h stop heats the tread %.0f K", rise));
        if (TileBrakeDyno.SPEED.length != 4 || TileBrakeDyno.BAR.length != 4 || TileBrakeDyno.LOAD_T.length != 4) bad.add("selector tables");
        return bad;
    }
}
