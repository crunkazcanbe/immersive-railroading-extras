package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.grid.Panel;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 E commands (factory automation):
 * /irextras dcs [list|selftest]          DCS operator stations; /irextras dcs selftest runs every batch 7 E self-test
 * /irextras pid [list|selftest]          PID panels and their loops; PID + relay auto-tune against the furnace model
 * /irextras recipe [list|selftest]       recipe controllers; recipe settings exist on the plants' panels
 * /irextras batch [list|selftest]        batch sequencers; templates valid, step save / load
 * /irextras pendant [give|selftest]      a teach pendant; kinematics + seam coverage check
 * /irextras vision [list|selftest]       vision stations; camera noise + Cpk maths
 */
public final class Dcs7Command {
    private Dcs7Command() {}

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!Arrays.asList("dcs", "pid", "recipe", "batch", "pendant", "vision").contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (sub.equals("selftest")) {
                switch (c) {
                    case "pid" -> pass(s, "PID loop (step tests, relay auto-tune)", pidTest());
                    case "recipe" -> pass(s, "Recipe controller (default recipes vs plant panels)", recipeTest());
                    case "batch" -> pass(s, "Batch sequencer (templates, save / load)", batchTest());
                    case "pendant" -> pass(s, "Teach pendant (FK / IK, seam coverage, cycle time)", pendantTest());
                    case "vision" -> pass(s, "Vision station (camera noise, Cpk)", visionTest());
                    default -> {
                        pass(s, "DCS (stages, names)", dcsTest());
                        pass(s, "PID loop", pidTest()); pass(s, "Recipe controller", recipeTest()); pass(s, "Batch sequencer", batchTest());
                        pass(s, "Teach pendant", pendantTest()); pass(s, "Vision station", visionTest());
                    }
                }
                return true;
            }
            if (c.equals("pendant") && sub.equals("give") && s instanceof EntityPlayer p) { p.inventory.addItemStackToInventory(new ItemStack(Dcs7Registry.pendant)); say(s, "§aTeach pendant given - sneak + right-click a Robotic Welding Cell"); return true; }
            Class<? extends DcsTile> k = switch (c) { case "pid" -> TilePidPanel.class; case "recipe" -> TileRecipeCtl.class; case "batch" -> TileBatchSeq.class; case "vision" -> TileVision.class; default -> TileDcsStation.class; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if (k.isInstance(t) && !t.isInvalid()) { DcsTile d = (DcsTile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++; }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest]" + (c.equals("pendant") ? " | give" : ""));
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }

    static List<String> dcsTest() {
        List<String> bad = new ArrayList<>();
        if (TileDcsStation.STAGES.length != 8) bad.add("planner stages changed: " + TileDcsStation.STAGES.length);
        for (MachineType t : MachineType.values()) if (TileDcsStation.shortName(t).isEmpty()) bad.add("no short name for " + t);
        return bad;
    }

    static List<String> pidTest() {
        List<String> bad = new ArrayList<>();
        double[] good = Pid.test(2, 15, 0, 1650, 1500);
        if (good[1] - good[0] > 1 || Math.abs((good[0] + good[1]) / 2 - good[2]) > 1) bad.add(String.format(Locale.ROOT, "Kc 2 Ti 15 should settle on SP %.1f %%: last minute %.1f-%.1f", good[2], good[0], good[1]));
        double[] osc = Pid.test(20, 2, 0, 1650, 1500);
        if (osc[1] - osc[0] < 3) bad.add(String.format(Locale.ROOT, "Kc 20 Ti 2 should oscillate: swing only %.1f %%", osc[1] - osc[0]));
        double[] p = Pid.test(1, 0, 0, 1650, 1500);
        if (p[1] >= p[2] - 1) bad.add("P-only should droop below SP");
        Pid.Furnace f = new Pid.Furnace(1650, 1450);
        double sp = (1500 - 25) / 1625.0 * 100;
        for (int k = 0; k < 200; k++) f.step(sp);                                      // near steady state
        Pid.Relay r = new Pid.Relay(sp, 20);
        for (int k = 0; k < 1200 && !r.done; k++) f.step(r.step((f.meas - 25) / 1625 * 100, sp, 0.5));
        if (!r.done) bad.add("relay auto-tune found no limit cycle");
        else {
            if (r.ku < 3 || r.ku > 30) bad.add(String.format(Locale.ROOT, "relay Ku %.1f out of range", r.ku));
            double kc = TilePidPanel.KC[TilePidPanel.nearest(TilePidPanel.KC, r.kc())], ti = TilePidPanel.TI[TilePidPanel.nearest(TilePidPanel.TI, r.ti())];
            double[] t = Pid.test(kc, ti, 0, 1650, 1500);
            if (t[1] - t[0] > 2) bad.add(String.format(Locale.ROOT, "auto-tuned Kc %.2f Ti %.0f still swings %.1f %%", kc, ti, t[1] - t[0]));
        }
        return bad;
    }

    static List<String> recipeTest() {
        List<String> bad = new ArrayList<>();
        TileRecipeCtl rc = new TileRecipeCtl();
        for (TileRecipeCtl.Recipe r : rc.slots) {
            if (r.type == null) continue;
            for (Map.Entry<String, Integer> e : r.set.entrySet()) {
                Panel.C c = TileRecipeCtl.param(r.type, e.getKey());
                if (c == null) bad.add(r.name + ": " + r.type + " has no selector " + e.getKey());
                else if (e.getValue() >= c.positions.length) bad.add(r.name + ": " + e.getKey() + " value " + e.getValue() + " past " + c.positions.length + " positions");
            }
            TileRecipeCtl.Recipe back = TileRecipeCtl.Recipe.read(r.write());
            if (back.type != r.type || !back.set.equals(r.set) || back.version != r.version) bad.add(r.name + " does not save / load");
        }
        return bad;
    }

    static List<String> batchTest() {
        List<String> bad = new ArrayList<>();
        TileBatchSeq b = new TileBatchSeq();
        for (int i = 0; i < TileBatchSeq.TEMPLATES.length; i++) {
            b.template(i);
            if (b.prog.isEmpty() || b.prog.size() > 12) bad.add(TileBatchSeq.TEMPLATES[i] + " has " + b.prog.size() + " steps");
            for (TileBatchSeq.Step st : b.prog) {
                TileBatchSeq.Step back = TileBatchSeq.Step.dec(st.enc());
                if (back == null || back.k != st.k || back.t != st.t || back.a != st.a || !back.p.equals(st.p)) bad.add("step " + st.enc() + " does not save / load");
                if (st.k == TileBatchSeq.K.SET && TileRecipeCtl.param(st.t, st.p) == null) bad.add(TileBatchSeq.TEMPLATES[i] + ": " + st.t + " has no setting " + st.p);
                if (st.k != TileBatchSeq.K.WAIT && st.t == null) bad.add(TileBatchSeq.TEMPLATES[i] + ": a " + st.k + " step without a plant");
            }
        }
        return bad;
    }

    static List<String> pendantTest() {
        List<String> bad = new ArrayList<>();
        for (int prog = 0; prog < 3; prog++) {
            double[][] seam = Robot.seam(prog);
            List<Robot.Pt> good = new ArrayList<>(), off = new ArrayList<>();
            for (int i = 0; i < seam.length; i++) {
                double[] j = Robot.ik(seam[i], new double[6]);
                if (j == null) { bad.add(Robot.SEAMS[prog] + " vertex " + i + " out of reach"); continue; }
                double[] back = Robot.fk(j);
                if (Robot.len(back, seam[i]) > 0.01) bad.add(String.format(Locale.ROOT, "FK(IK) misses by %.3f mm", Robot.len(back, seam[i])));
                good.add(new Robot.Pt(j, i > 0));
                double[] q = seam[i].clone(); q[2] += 20;
                double[] jo = Robot.ik(q, new double[6]);
                if (jo != null) off.add(new Robot.Pt(jo, i > 0));
            }
            Robot.Eval e = Robot.eval(good, prog, 100), o = Robot.eval(off, prog, 100);
            if (e.coverage < 0.95 || e.mean > 0.5) bad.add(String.format(Locale.ROOT, "%s on-seam path: coverage %.2f stray %.2f", Robot.SEAMS[prog], e.coverage, e.mean));
            if (o.coverage > 0.5 || !o.verdict().startsWith("BAD")) bad.add(String.format(Locale.ROOT, "%s 20 mm-off path should fail: coverage %.2f", Robot.SEAMS[prog], o.coverage));
            if (e.ticks < 30 || e.ticks > 600) bad.add(Robot.SEAMS[prog] + " cycle " + e.ticks + " ticks");
        }
        return bad;
    }

    static List<String> visionTest() {
        List<String> bad = new ArrayList<>();
        double best = 0.04 + TileVision.LIGHT_N[3] + TileVision.EXPO_N[2];
        if (best > 0.1) bad.add("best camera noise " + best + " mm");
        if (TileVision.LIGHT_N[0] < 5) bad.add("light OFF must blind the camera");
        for (int i = 1; i < TileVision.TOL.length; i++) if (TileVision.TOL[i] <= TileVision.TOL[i - 1]) bad.add("tolerances not ascending");
        Random r = new Random(7);
        double s = 0, q = 0; int n = 2000;
        double[] v = new double[n];
        for (int i = 0; i < n; i++) { v[i] = r.nextGaussian() * 0.1; s += v[i]; }
        double mu = s / n; for (double x : v) q += (x - mu) * (x - mu);
        double sig = Math.sqrt(q / (n - 1)), cpk = (0.5 - Math.abs(mu)) / (3 * sig);
        if (Math.abs(cpk - 1.667) > 0.15) bad.add(String.format(Locale.ROOT, "Cpk of N(0, 0.1) at ±0.5 is %.2f, want 1.67", cpk));
        return bad;
    }
}
