package com.dogpound.railmap.wheel9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.*;
import java.util.function.Predicate;

/**
 * Bogie Assembly Line + Load Test Rig (batch 9 #5, second half): a five-station pulse line, one bogie per station.
 * <ol>
 *   <li>S1 FRAME + BRAKE RIGGING - a measured frame from the Bogie Frame Shop, brake cylinders, levers and blocks.</li>
 *   <li>S2 SPRINGS + DAMPERS - four primary spring nests and two vertical dampers; SPRING SORTING picks matched free
 *   heights (σ 0.6 instead of 2 mm, slower).</li>
 *   <li>S3 WHEELSETS - two certified wheelsets from the Wheelset Shop dropped into the axle-box guides, the axle-box
 *   bolts torqued (a short-torqued bolt shows and must be RE-TORQUEd).</li>
 *   <li>S4 LOAD TEST RIG - four load cells: the corner height errors (spring heights + shims + the frame's measured twist)
 *   make the twist mode τ = (e1 - e2 + e3 - e4)/4 and the wheel loads Q = W/4 ± k·τ; ΔQ/Q ≤ 5 % at TARE and LADEN
 *   (SHIM the corners, 0.5 mm packers), the TRACK TWIST test lifts one corner 7.5 mm (3 ‰) - ΔQ/Q ≤ 20 %, and the BRAKE
 *   TEST: 3.8 bar, piston stroke 60-80 mm (slack adjuster ±), block force.</li>
 *   <li>S5 FINAL INSPECTION - RELEASE: a serviceable Bogie (the depot's own) with its test certificate.</li>
 * </ol>
 * INDEX moves every finished bogie one station on; AUTO runs the stations, the rig and the index by itself; the ANDON
 * stops the line. 12 V control + 480 V 3φ.
 */
public class TileBogieAssembly extends W9Tile {
    static final String[] STN = {"FRAME + BRAKE", "SPRINGS", "WHEELSETS", "LOAD TEST", "INSPECTION"};
    static final double K = 1.2, W_TARE = 60, W_LADEN = 180, LIM = 0.05, TWIST_D = 7.5, TWIST_LIM = 0.20, CYL_BAR = 3.8, CYL_D = 254, LEVER = 2.4;
    static final double[] OP_T = {40, 40, 50, 10};

    static final class Job {
        String frame = "", ws = "";
        double frameTwist, stroke;
        final boolean[] done = new boolean[3];
        final double[] h = new double[4], shim = new double[4];
        boolean sorted, wsCert, torqueOk, tare, laden, twistOk, brakeOk, tested;
        double dqqT, dqqL, dqqTw, blockF;
        String fail = "";

        NBTTagCompound write() {
            NBTTagCompound t = new NBTTagCompound();
            t.setString("frame", frame); t.setString("ws", ws); t.setDouble("ft", frameTwist); t.setDouble("stroke", stroke); t.setString("fail", fail);
            t.setIntArray("b", new int[]{done[0] ? 1 : 0, done[1] ? 1 : 0, done[2] ? 1 : 0, sorted ? 1 : 0, wsCert ? 1 : 0, torqueOk ? 1 : 0, tare ? 1 : 0, laden ? 1 : 0, twistOk ? 1 : 0, brakeOk ? 1 : 0, tested ? 1 : 0});
            for (int i = 0; i < 4; i++) { t.setDouble("h" + i, h[i]); t.setDouble("s" + i, shim[i]); }
            t.setDouble("dT", dqqT); t.setDouble("dL", dqqL); t.setDouble("dW", dqqTw); t.setDouble("bf", blockF);
            return t;
        }
        static Job read(NBTTagCompound t) {
            Job j = new Job();
            j.frame = t.getString("frame"); j.ws = t.getString("ws"); j.frameTwist = t.getDouble("ft"); j.stroke = t.getDouble("stroke"); j.fail = t.getString("fail");
            int[] b = t.getIntArray("b");
            if (b.length >= 11) { j.done[0] = b[0] == 1; j.done[1] = b[1] == 1; j.done[2] = b[2] == 1; j.sorted = b[3] == 1; j.wsCert = b[4] == 1; j.torqueOk = b[5] == 1; j.tare = b[6] == 1; j.laden = b[7] == 1; j.twistOk = b[8] == 1; j.brakeOk = b[9] == 1; j.tested = b[10] == 1; }
            for (int i = 0; i < 4; i++) { j.h[i] = t.getDouble("h" + i); j.shim[i] = t.getDouble("s" + i); }
            j.dqqT = t.getDouble("dT"); j.dqqL = t.getDouble("dL"); j.dqqTw = t.getDouble("dW"); j.blockF = t.getDouble("bf");
            return j;
        }
        /** corner height errors: spring free height + shim + the frame's twist on corners 1 and 3 */
        double tau() {
            double[] e = new double[4];
            for (int i = 0; i < 4; i++) e[i] = h[i] + shim[i] + (i % 2 == 0 ? frameTwist / 2 : 0);
            return (e[0] - e[1] + e[2] - e[3]) / 4;
        }
        boolean passed() { return tare && laden && twistOk && brakeOk; }
    }

    // ---- saved -----------------------------------------------------------------------------------------------------------------
    final Job[] slot = new Job[5];
    final double[] stT = new double[4];
    int rigTest = -1;                 // 0 tare, 1 laden, 2 twist, 3 brake
    boolean andon;
    int made, scrapped;
    final List<String> results = new ArrayList<>();
    // ---- live ------------------------------------------------------------------------------------------------------------------
    final double[] q = new double[4];
    double rigLoad;
    final Trend tQ = new Trend(120), tLoad = new Trend(120);

    public TileBogieAssembly() {
        super(new Supply(Elec.Level.AC480), new String[]{"Bogie frames (frame shop)", "Wheelsets (wheelset shop)", "Springs + dampers", "Brake gear (block sets + steel)", "Finished bogies"},
                new int[]{9, 9, 18, 18, 9}, new boolean[]{true, true, true, true});
        ctl.set("k_sort", 1);
    }

    static boolean frameOk(ItemStack s) { if (!ItemWheel9.is(s, ItemWheel9.Prod.BOGIE_FRAME)) return false; NBTTagCompound r = ItemWheel9.rec(s); return !W9Config.requireMeasuredFrames || r != null && r.getBoolean("pass"); }
    static boolean wheelsetOk(ItemStack s) { return ItemSpare.is(s, ItemSpare.Spare.WHEELSET) && (!W9Config.requireCertifiedWheelsets || certifiedHere(s)); }
    static boolean spring(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == ItemPart.Part.SPRING; }
    static boolean damper(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemPart && ItemPart.part(s) == ItemPart.Part.HYDRAULIC; }
    static boolean blocks(ItemStack s) { return ItemSpare.is(s, ItemSpare.Spare.BRAKE_BLOCKS); }

    @Override protected boolean accepts(int k, ItemStack s) {
        switch (k) {
            case 0: return ItemWheel9.is(s, ItemWheel9.Prod.BOGIE_FRAME);
            case 1: return ItemSpare.is(s, ItemSpare.Spare.WHEELSET);
            case 2: return spring(s) || damper(s);
            case 3: return blocks(s) || Shape8Tile.steel(s);
            default: return false;
        }
    }

    // ---- the maths -------------------------------------------------------------------------------------------------------------
    /** ΔQ/Q of a twist mode τ (mm) under a bogie load W (kN) */
    static double dqq(double tau, double w) { return K * Math.abs(tau) / (w / 4); }
    /** ΔQ/Q on the 3 ‰ twist (one corner lifted 7.5 mm), worst direction, at tare */
    static double dqqTwist(double tau) { return Math.max(dqq(tau + TWIST_D / 4, W_TARE), dqq(tau - TWIST_D / 4, W_TARE)); }
    /** block force (kN) at the brake cylinder pressure for a piston stroke (mm) */
    static double blockForce(double stroke) {
        double f = CYL_BAR / 10 * Math.PI * CYL_D * CYL_D / 4 / 1000 * LEVER;
        return f * (stroke > 95 ? 0 : stroke > 80 ? 0.6 : stroke < 45 ? 0.5 : 0.88);   // bottomed out / binding blocks / normal
    }
    static boolean strokeOk(double s) { return s >= 60 && s <= 80; }

    double sp() { return W9Config.lineSpeedup; }
    boolean auto() { return ctl.get("k_auto") == 1; }
    boolean laden() { return ctl.get("s_load") == 1; }
    boolean running() { for (double t : stT) if (t > 0) return true; return false; }

    // ---- ticking ---------------------------------------------------------------------------------------------------------------
    @Override protected double watts() { if (!live()) return 0; double w = 3000; for (double t : stT) if (t > 0) w += 6000; return w + (rigTest >= 0 ? 15000 : 0); }

    @Override
    protected void second() {
        boolean on = live();
        esdScan();
        if (running() && (!on || estop() || dcsEsd)) stopAll(!on ? "power lost" : estop() ? "EMERGENCY STOP" : "DCS factory ESD");
        boolean go = on && !andon && !estop() && !dcsEsd;
        if (go) for (int i = 0; i < 4; i++) if (stT[i] > 0 && (stT[i] -= sp()) <= 0) { stT[i] = 0; finish(i); }
        if (go && auto()) autoStep();
        rigLoad = rigTest == 1 ? W_LADEN : rigTest >= 0 ? W_TARE : rigLoad * 0.5;
        tQ.add((float) (slot[3] != null && rigTest >= 0 ? Math.abs(q[0] - q[1]) : Float.NaN)); tLoad.add((float) rigLoad);
        if (ctl.get("k_eject") == 1 && on) eject();
        alarms(on);
        panel(on);
        if (on && running() && world.getTotalWorldTime() % 60 < 20) PackSounds.play(world, pos, "machine.air_tool", 0.5f, 1f);
    }

    void finish(int st) {
        Job j = slot[st];
        if (j == null) return;
        Random r = world.rand;
        switch (st) {
            case 0 -> { j.done[0] = true; j.stroke = 50 + r.nextDouble() * 60; note(fmt("S1 frame %s: brake rigging fitted, piston stroke %.0f mm (unset)", j.frame, j.stroke)); }
            case 1 -> { j.done[1] = true; for (int i = 0; i < 4; i++) j.h[i] = r.nextGaussian() * (j.sorted ? 0.6 : 2.0); note(fmt("S2 springs + dampers fitted (%s): free-height errors %+.1f %+.1f %+.1f %+.1f mm", j.sorted ? "sorted" : "unsorted", j.h[0], j.h[1], j.h[2], j.h[3])); }
            case 2 -> {
                if (!j.done[2]) { j.done[2] = true; j.torqueOk = r.nextDouble() > 0.12; note("S3 wheelsets " + j.ws + " dropped in" + (j.torqueOk ? ", axle-box bolts torqued" : " - §cBOLT SHORT OF TORQUE on axle box " + (1 + r.nextInt(4)))); }
                else { j.torqueOk = true; note("S3 axle-box bolts re-torqued (380 N·m)"); }
            }
            case 3 -> rigFinish(j);
            default -> {}
        }
        PackSounds.play(world, pos, "ui.beep_ok", 0.5f, 1.2f);
    }

    void rigFinish(Job j) {
        double tau = j.tau();
        int t = rigTest;
        rigTest = -1;
        switch (t) {
            case 0, 1 -> {
                double w = t == 1 ? W_LADEN : W_TARE, d = dqq(tau, w);
                for (int i = 0; i < 4; i++) q[i] = w / 4 + (i % 2 == 0 ? 1 : -1) * K * tau + world.rand.nextGaussian() * 0.05;
                if (t == 0) { j.dqqT = d; j.tare = d <= LIM; } else { j.dqqL = d; j.laden = d <= LIM; }
                event(fmt("RIG %s %.0f kN: Q %.1f / %.1f / %.1f / %.1f kN, ΔQ/Q %.1f %% %s", t == 1 ? "LADEN" : "TARE", w, q[0], q[1], q[2], q[3], d * 100, d <= LIM ? "PASS" : "FAIL - shim the light corners"));
            }
            case 2 -> { j.dqqTw = dqqTwist(tau); j.twistOk = j.dqqTw <= TWIST_LIM; event(fmt("RIG TWIST 3 ‰: ΔQ/Q %.1f %% %s", j.dqqTw * 100, j.twistOk ? "PASS" : "FAIL")); }
            case 3 -> { j.blockF = Math.max(0.01, blockForce(j.stroke)); j.brakeOk = strokeOk(j.stroke); event(fmt("RIG BRAKE %.1f bar: stroke %.0f mm, block force %.1f kN %s", CYL_BAR, j.stroke, j.blockF, j.brakeOk ? "PASS" : "FAIL - set the slack adjuster to 60-80 mm")); }
            default -> {}
        }
        j.tested = true;
        if (!j.passed() && t >= 0) AlarmManager.get(world).raise(world, akey("rig"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "LOAD TEST RIG at " + wiredName() + ": the bogie needs adjusting", pos, false);
        else if (j.passed()) AlarmManager.get(world).clear(akey("rig"));
    }

    /** AUTO: start each station's work when its stock is there, run the rig's four tests, index, release */
    void autoStep() {
        if (running()) return;
        Job r = slot[3];
        if (r != null && !r.passed() && r.done[2] && r.torqueOk) {
            int next = !r.tare && r.dqqT == 0 ? 0 : !r.laden && r.dqqL == 0 ? 1 : !r.twistOk && r.dqqTw == 0 ? 2 : !r.brakeOk && r.blockF == 0 ? 3 : -1;
            if (next >= 0) { startRig(next); return; }
        }
        if (slot[4] != null && room(ItemSpare.bogie(true, "", 0))) { release(null); return; }
        if (index(null).startsWith("§a")) return;
        if (slot[2] != null && slot[2].done[2] && !slot[2].torqueOk) { push("retorque", null); return; }
        for (String id : new String[]{"frame", "springs", "wheels"}) { String m = push(id, null); if (m != null && m.startsWith("§a")) return; }
    }

    String startRig(int t) {
        Job j = slot[3];
        if (j == null) return "§cNo bogie on the rig";
        if (stT[3] > 0) return "§7The rig is running";
        rigTest = t; stT[3] = OP_T[3];
        PackSounds.play(world, pos, "machine.jack", 0.7f, 0.8f);
        return "§aRig: " + new String[]{"TARE load test", "LADEN load test", "3 ‰ TWIST test", "BRAKE test"}[t];
    }

    String index(EntityPlayer p) {
        if (andon) return "§cANDON - the line is stopped";
        if (running()) return "§cA station is still working";
        int moved = 0;
        if (slot[4] == null && slot[3] != null && slot[3].passed()) { slot[4] = slot[3]; slot[3] = null; moved++; }
        if (slot[3] == null && slot[2] != null && slot[2].done[2] && slot[2].torqueOk) { slot[3] = slot[2]; slot[2] = null; moved++; }
        if (slot[2] == null && slot[1] != null && slot[1].done[1]) { slot[2] = slot[1]; slot[1] = null; moved++; }
        if (slot[1] == null && slot[0] != null && slot[0].done[0]) { slot[1] = slot[0]; slot[0] = null; moved++; }
        if (moved == 0) return "§7Nothing can move (a station isn't finished or the next one is full)";
        PackSounds.play(world, pos, "machine.conveyor", 0.7f, 1f);
        note("LINE INDEXED (" + moved + " bogies moved)" + (p == null ? "" : " by " + who(p)));
        return "§aLine indexed - " + moved + " moved";
    }

    String release(EntityPlayer p) {
        Job j = slot[4];
        if (j == null) return "§7No bogie at final inspection";
        String serial = nextSerial("BG");
        ItemStack b = ItemSpare.bogie(true, serial, 0);
        NBTTagCompound d = new NBTTagCompound();
        d.setString("serial", serial); d.setString("frame", j.frame); d.setString("ws", j.ws); d.setFloat("dqqT", (float) j.dqqT); d.setFloat("dqqL", (float) j.dqqL); d.setFloat("dqqTw", (float) j.dqqTw);
        d.setFloat("stroke", (float) j.stroke); d.setFloat("blockF", (float) j.blockF);
        double sh = 0; for (double x : j.shim) sh += x;
        String c = fmt("W9 %s · frame %s · wheelsets %s · ΔQ/Q %.1f/%.1f %% · twist %.0f %% · brake %.0f mm %.0f kN%s", serial, j.frame, j.ws.isEmpty() ? "-" : j.ws, j.dqqT * 100, j.dqqL * 100, j.dqqTw * 100, j.stroke, j.blockF, sh > 0 ? fmt(" · shims %.1f mm", sh) : "");
        certify(b, c, d);
        if (!give(b)) { serialNo--; return "§cThe bogie bay is full"; }
        slot[4] = null;
        made++;
        results.add(0, "§a" + c); while (results.size() > 14) results.remove(results.size() - 1);
        event("RELEASED bogie " + serial + (p == null ? "" : " (" + who(p) + ")"));
        PackSounds.play(world, pos, "ui.stamp", 1f, 1f);
        return "§aBogie " + serial + " released";
    }

    @Override
    protected void stopAll(String why) {
        boolean any = running();
        Arrays.fill(stT, 0);
        rigTest = -1;
        if (any) event("LINE STOPPED: " + why + " (restart the stations)");
    }

    void alarms(boolean on) {
        commonAlarms(on);
        alarm("andon", on && andon, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "ANDON pulled on the bogie line at " + wiredName());
        alarm("torque", on && slot[2] != null && slot[2].done[2] && !slot[2].torqueOk, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "AXLE-BOX BOLT SHORT OF TORQUE at " + wiredName() + " S3 - RE-TORQUE");
    }

    int stTile(int i) {
        Job j = slot[i];
        if (j == null) return 0;
        if (i < 3 && stT[i] > 0 || i == 3 && rigTest >= 0) return 3;
        boolean done = i < 3 ? j.done[i] && (i != 2 || j.torqueOk) : i == 3 ? j.passed() : true;
        boolean fault = i == 2 && j.done[2] && !j.torqueOk || i == 3 && j.tested && !j.passed();
        return tileOf(done, fault, false);
    }

    void panel(boolean on) {
        put("l_auto", on && auto()); put("l_andon", on && andon); put("l_sort", on && ctl.get("k_sort") == 1); put("l_rig", on && rigTest >= 0);
        put("l_tq", on && slot[2] != null && slot[2].done[2] && !slot[2].torqueOk); put("l_pass", on && slot[3] != null && slot[3].passed()); put("l_fail", on && slot[3] != null && slot[3].tested && !slot[3].passed());
        put("l_esd", powered() && (dcsEsd || estop())); put("l_full", on && outFree() == 0); put("l_laden", on && laden());
        for (int i = 0; i < 4; i++) put("l_s" + i, on && stT[i] > 0);
        for (int i = 0; i < 5; i++) put("t" + i, on ? stTile(i) : 0);
        Job j = slot[3];
        put("r0", on && j != null ? tileOf(j.tare, j.dqqT > 0 && !j.tare, rigTest == 0) : 0);
        put("r1", on && j != null ? tileOf(j.laden, j.dqqL > 0 && !j.laden, rigTest == 1) : 0);
        put("r2", on && j != null ? tileOf(j.twistOk, j.dqqTw > 0 && !j.twistOk, rigTest == 2) : 0);
        put("r3", on && j != null ? tileOf(j.brakeOk, j.blockF > 0 && !j.brakeOk, rigTest == 3) : 0);
        put("g_load", (int) Math.round(rigLoad / 2));
        put("g_dqq", j == null ? 0 : (int) Math.round(Math.min(100, dqq(j.tau(), laden() ? W_LADEN : W_TARE) * 1000)));
        put("g_stroke", j == null ? 0 : (int) Math.round(Math.min(100, j.stroke)));
        text("d_q", j != null && j.tested ? fmt("Q %.1f %.1f %.1f %.1f", q[0], q[1], q[2], q[3]) : "Q - - - -");
        text("d_dqq", j == null ? "DQ/Q -" : fmt("DQ/Q T%.1f L%.1f %%", j.dqqT * 100, j.dqqL * 100));
        text("d_twist", j == null ? "TWIST -" : fmt("TWIST %.0f %%", j.dqqTw * 100));
        text("d_brake", j == null ? "BRAKE -" : fmt("STROKE %.0f MM", j.stroke));
        text("d_shim", j == null ? "SHIM -" : fmt("SH %.1f %.1f %.1f %.1f", j.shim[0], j.shim[1], j.shim[2], j.shim[3]));
        text("d_line", fmt("BOGIES %d", made));
        text("d_msg", msg());
    }

    String msg() {
        if (estop()) return "E-STOP";
        if (dcsEsd) return "DCS ESD";
        if (andon) return "ANDON";
        if (slot[4] != null) return "RELEASE BOGIE";
        Job r = slot[3];
        if (r != null) {
            if (rigTest >= 0) return "RIG TESTING";
            if (r.passed()) return "INDEX";
            if (r.dqqT == 0) return "TARE TEST";
            if (!r.tare || !r.laden && r.dqqL > 0) return "SHIM CORNERS";
            if (r.dqqL == 0) return "LADEN TEST";
            if (!r.twistOk) return r.dqqTw == 0 ? "TWIST TEST" : "TWIST FAIL";
            if (!r.brakeOk) return r.blockF == 0 ? "BRAKE TEST" : "ADJUST SLACK";
        }
        if (slot[2] != null && slot[2].done[2] && !slot[2].torqueOk) return "RE-TORQUE S3";
        if (slot[0] == null) return "LOAD FRAME S1";
        return running() ? "STATIONS WORKING" : "INDEX / WORK";
    }

    // ---- buttons ---------------------------------------------------------------------------------------------------------------
    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zframe": return openStore(p, 0);
            case "zws": return openStore(p, 1);
            case "zspr": return openStore(p, 2);
            case "zbrk": return openStore(p, 3);
            case "zout": return openStore(p, 4);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (id.equals("andon")) {
            andon = !andon;
            if (andon) { Arrays.fill(stT, 0); rigTest = -1; event("ANDON PULLED" + (p == null ? "" : " by " + who(p))); PackSounds.play(world, pos, "alarm.annunciator", 0.8f, 1.2f); return "§cANDON - the line stops"; }
            note("Andon reset" + (p == null ? "" : " by " + who(p)));
            return "§aAndon reset - line may run";
        }
        if (estop()) return "§cE-STOP is in";
        if (dcsEsd) return "§cDCS factory ESD active";
        if (andon && !id.equals("reset")) return "§cANDON - reset it first";
        switch (id) {
            case "frame": {
                if (slot[0] != null) return slot[0].done[0] ? "§7S1 done - INDEX" : stT[0] > 0 ? "§7S1 working" : "§7S1 busy";
                if (count(0, TileBogieAssembly::frameOk) < 1) return "§cNo " + (W9Config.requireMeasuredFrames ? "CMM-passed " : "") + "bogie frame in the frame rack";
                if (count(3, TileBogieAssembly::blocks) < 1 || count(3, Shape8Tile::steel) < 1) return "§cS1 needs a Brake Block Set and a steel ingot (levers) in the brake-gear bin";
                ItemStack f = take(0, TileBogieAssembly::frameOk, 1);
                take(3, TileBogieAssembly::blocks, 1); take(3, Shape8Tile::steel, 1);
                Job j = new Job();
                NBTTagCompound r = ItemWheel9.rec(f);
                j.frame = r == null ? "unmeasured" : r.getString("serial");
                j.frameTwist = r == null ? world.rand.nextGaussian() * 1.5 : r.getFloat("twist");
                slot[0] = j; stT[0] = OP_T[0];
                return "§aS1: frame " + j.frame + " on the turnover stand - fitting brake rigging";
            }
            case "springs": {
                Job j = slot[1];
                if (j == null) return "§7No bogie at S2";
                if (j.done[1] || stT[1] > 0) return "§7S2 " + (j.done[1] ? "done" : "working");
                if (count(2, TileBogieAssembly::spring) < 4 || count(2, TileBogieAssembly::damper) < 2) return "§cS2 needs 4 springs + 2 hydraulic cylinders (dampers)";
                take(2, TileBogieAssembly::spring, 4); take(2, TileBogieAssembly::damper, 2);
                j.sorted = ctl.get("k_sort") == 1;
                stT[1] = OP_T[1] * (j.sorted ? 1.5 : 1);
                return "§aS2: springs " + (j.sorted ? "(sorted sets) " : "") + "+ dampers going in";
            }
            case "wheels": {
                Job j = slot[2];
                if (j == null) return "§7No bogie at S3";
                if (j.done[2] || stT[2] > 0) return "§7S3 " + (j.done[2] ? "done" : "working");
                if (count(1, TileBogieAssembly::wheelsetOk) < 2) return "§cS3 needs 2 " + (W9Config.requireCertifiedWheelsets ? "CERTIFIED (Wheelset Shop) " : "") + "wheelsets";
                StringBuilder ws = new StringBuilder();
                for (int k = 0; k < 2; k++) {
                    ItemStack w = take(1, TileBogieAssembly::wheelsetOk, 1);
                    NBTTagCompound d = w.hasTagCompound() ? w.getTagCompound().getCompoundTag("w9") : new NBTTagCompound();
                    ws.append(k == 0 ? "" : "/").append(d.getString("serial").isEmpty() ? "uncert." : d.getString("serial"));
                }
                j.ws = ws.toString(); j.wsCert = !j.ws.contains("uncert");
                stT[2] = OP_T[2];
                return "§aS3: dropping the frame onto wheelsets " + j.ws;
            }
            case "retorque": { Job j = slot[2]; if (j == null || !j.done[2]) return "§7Nothing to torque"; if (j.torqueOk) return "§7All bolts at torque"; stT[2] = 10; return "§aRe-torquing the axle-box bolts"; }
            case "ltest": { Job j = slot[3]; if (j == null) return "§cNo bogie on the rig"; return startRig(laden() ? 1 : 0); }
            case "twist": return slot[3] == null ? "§cNo bogie on the rig" : startRig(2);
            case "btest": return slot[3] == null ? "§cNo bogie on the rig" : startRig(3);
            case "adjm": case "adjp": {
                Job j = slot[3];
                if (j == null) return "§cNo bogie on the rig";
                j.stroke = Math.max(30, Math.min(120, j.stroke + (id.equals("adjp") ? 5 : -5)));
                j.brakeOk = false; j.blockF = 0;
                return fmt("§eSlack adjuster: stroke now %.0f mm §7(60-80) - BRAKE TEST again", j.stroke);
            }
            case "shim0": case "shim1": case "shim2": case "shim3": {
                Job j = slot[3];
                if (j == null) return "§cNo bogie on the rig";
                if (rigTest >= 0) return "§cRig running";
                int c = id.charAt(4) - '0';
                if (j.shim[c] >= 3) return "§cCorner " + (c + 1) + " already has 3 mm of packers";
                j.shim[c] += 0.5;
                j.tare = false; j.laden = false; j.twistOk = false; j.dqqT = 0; j.dqqL = 0; j.dqqTw = 0;
                return fmt("§e0.5 mm packer under spring nest %d (now %.1f mm) - test again", c + 1, j.shim[c]);
            }
            case "shimclr": { Job j = slot[3]; if (j == null) return "§cNo bogie on the rig"; Arrays.fill(j.shim, 0); j.tare = false; j.laden = false; j.twistOk = false; j.dqqT = 0; j.dqqL = 0; j.dqqTw = 0; return "§7All packers out"; }
            case "index": return index(p);
            case "release": return release(p);
            case "scrapjob": {
                int st = slot[3] != null ? 3 : -1;
                if (st < 0) return "§7Only a bogie on the rig can be stripped";
                if (stT[3] > 0) return "§cRig running";
                slot[3] = null; scrapped++;
                give(scrapOut(4));
                results.add(0, "§cSTRIPPED a bogie that would not pass the rig"); while (results.size() > 14) results.remove(results.size() - 1);
                event("BOGIE STRIPPED off the rig by " + who(p));
                return "§eBogie stripped - 4 Steel Scrap (the wheelsets and frame are lost)";
            }
            case "reset": AlarmManager.get(world).clear(akey("rig")); return "§7Reset";
            default: return null;
        }
    }

    // ---- screens ---------------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Bogie Assembly Line " + tag(), "§f" + msg() + fmt(" §7· bogies %d · stripped %d%s", made, scrapped, auto() ? " · §aAUTO" : ""), page, "LINE", "STATIONS", "LOAD RIG", "BRAKES", "BOGIES", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        switch (page) {
            case 1 -> {
                for (int i = 0; i < 5; i++) {
                    Job j = slot[i];
                    s.line(fmt("§bS%d %-13s §7%s", i + 1, STN[i], j == null ? "§8empty" : fmt("frame §f%s §7%s", j.frame, i < 4 && stT[Math.min(3, i)] > 0 ? fmt("§eworking %.0f s", stT[Math.min(3, i)] / sp()) : stTile(i) == 2 ? "§adone" : stTile(i) == 1 ? "§cneeds attention" : "§7waiting")));
                }
                s.line(fmt("§7Stock: frames §f%d §7· wheelsets §f%d §7· springs §f%d §7· dampers §f%d §7· block sets §f%d §7· steel §f%d", count(0, TileBogieAssembly::frameOk), count(1, TileBogieAssembly::wheelsetOk), count(2, TileBogieAssembly::spring), count(2, TileBogieAssembly::damper), count(3, TileBogieAssembly::blocks), count(3, Shape8Tile::steel)));
                s.button("frame", "S1 FRAME", Pg.GREEN).button("springs", "S2 SPRINGS", Pg.GREEN).button("k_sort", "SORT SPRINGS", ctl.get("k_sort") == 1 ? Pg.GREEN : Pg.GREY).button("wheels", "S3 WHEELSETS", Pg.GREEN).button("retorque", "RE-TORQUE", Pg.AMBER)
                        .button("index", "INDEX", Pg.BLUE).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("andon", andon ? "ANDON RESET" : "ANDON", Pg.RED);
            }
            case 2 -> {
                Job j = slot[3];
                s.pen("RIG LOAD kN", 0x60C0FF, 0, 200, Double.NaN, tLoad.get()).pen("Q1-Q2 kN", 0xFF8040, 0, 10, Double.NaN, tQ.get()).span("last 2 min");
                if (j == null) s.line("§8No bogie on the rig - INDEX one in");
                else {
                    double tau = j.tau();
                    s.line(fmt("§7Frame §f%s §7(twist %+.2f mm) · wheelsets §f%s §7· springs %s", j.frame, j.frameTwist, j.ws, j.sorted ? "§asorted" : "§eunsorted"));
                    s.line(fmt("§7Wheel loads §f%.1f / %.1f / %.1f / %.1f kN §7· twist mode τ §f%+.2f mm", q[0], q[1], q[2], q[3], tau));
                    s.line(fmt("§7TARE ΔQ/Q %s §7· LADEN %s §7· TWIST 3 ‰ %s §7(limits 5 %% / 5 %% / 20 %%)", res(j.dqqT, j.tare), res(j.dqqL, j.laden), res(j.dqqTw, j.twistOk)));
                    s.line(fmt("§7Packers: §f%.1f / %.1f / %.1f / %.1f mm §7(a packer raises its corner: shim the LIGHT corners)", j.shim[0], j.shim[1], j.shim[2], j.shim[3]));
                    for (int i = 0; i < 4; i++) s.bar("Q" + (i + 1), q[i], (laden() ? W_LADEN : W_TARE) / 2, Math.abs(q[i] - (laden() ? W_LADEN : W_TARE) / 4) / ((laden() ? W_LADEN : W_TARE) / 4) > LIM ? A : G, f1s(q[i]) + " kN");
                }
                s.button("s_load", laden() ? "LADEN 180 kN" : "TARE 60 kN", Pg.PURPLE).button("ltest", "LOAD TEST", Pg.GREEN).button("twist", "TWIST TEST", Pg.GREEN)
                        .button("shim0", "SHIM 1", Pg.BLUE).button("shim1", "SHIM 2", Pg.BLUE).button("shim2", "SHIM 3", Pg.BLUE).button("shim3", "SHIM 4", Pg.BLUE).button("shimclr", "PACKERS OUT", Pg.GREY);
            }
            case 3 -> {
                Job j = slot[3];
                if (j == null) s.line("§8No bogie on the rig");
                else {
                    s.line(fmt("§7Brake cylinder §f%.1f bar §7Ø%.0f mm · lever ratio %.1f · piston stroke §f%.0f mm §7(60-80) %s", CYL_BAR, CYL_D, LEVER, j.stroke, strokeOk(j.stroke) ? "§aOK" : "§cOUT"));
                    s.line(fmt("§7Last brake test: %s", j.blockF == 0 ? "§8none" : fmt("§f%.1f kN §7per block pair %s", j.blockF, j.brakeOk ? "§aPASS" : "§cFAIL")));
                    s.bar("STROKE", j.stroke, 120, strokeOk(j.stroke) ? G : R, f0(j.stroke) + " mm");
                    s.bar("FORCE", blockForce(j.stroke), 50, strokeOk(j.stroke) ? G : A, f1s(blockForce(j.stroke)) + " kN");
                }
                s.button("adjm", "SLACK -5", Pg.BLUE).button("adjp", "SLACK +5", Pg.BLUE).button("btest", "BRAKE TEST", Pg.GREEN).button("scrapjob", "STRIP BOGIE", Pg.RED);
            }
            case 4 -> {
                s.line(fmt("§7Bogies released §a%d §7· stripped §c%d §7· bay %d free", made, scrapped, outFree()));
                for (String r : results) s.line(r);
                if (results.isEmpty()) s.line("§8(no bogies yet)");
                s.button("release", "RELEASE", slot[4] != null ? Pg.GREEN : Pg.GREY).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("zout", "BAY", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> logLines(s);
            default -> {
                String[] ids = {"frame", "springs", "wheels", "ltest", "release"};
                for (int i = 0; i < 5; i++) {
                    int t = stTile(i);
                    s.box(2 + i * 19.5, 10, 17, 14, t == 2 ? 0x2A8A50 : t == 1 ? 0xC03020 : t == 3 ? 0xC08010 : slot[i] != null ? 0x2A70D0 : 0x405870, "S" + (i + 1) + " " + STN[i] + "/" + (slot[i] == null ? "empty" : slot[i].frame), ids[i]);
                    if (i < 4) s.pipe(19 + i * 19.5, 17, 21.5 + i * 19.5, 17, 0x808890, false);
                }
                s.box(2, 34, 12, 8, 0x5A5A5A, "FRAMES/" + count(0, TileBogieAssembly::frameOk), "zframe"); s.box(16, 34, 12, 8, 0x5A5A5A, "WHEELSETS/" + count(1, TileBogieAssembly::wheelsetOk), "zws");
                s.box(30, 34, 12, 8, 0x5A5A5A, "SPRINGS/" + count(2, TileBogieAssembly::spring), "zspr"); s.box(44, 34, 12, 8, 0x5A5A5A, "BRAKES/" + count(3, TileBogieAssembly::blocks), "zbrk");
                s.box(80, 34, 16, 8, outFree() == 0 ? 0xC03020 : 0x2A70D0, "BOGIES/" + made, "zout");
                s.box(60, 34, 16, 8, andon ? 0xC03020 : 0x505860, andon ? "ANDON/ON" : "ANDON/off", "andon");
                s.line("§7Next: §f" + msg());
                s.button("index", "INDEX", Pg.BLUE).button("k_auto", "AUTO", auto() ? Pg.GREEN : Pg.GREY).button("andon", andon ? "ANDON RESET" : "ANDON", Pg.RED).button("release", "RELEASE", slot[4] != null ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    static String res(double d, boolean ok) { return d == 0 && !ok ? "§8-" : (ok ? "§a" : "§c") + fmt("%.1f %%", d * 100); }

    @Override public String wiredName() { return "Bogie assembly line " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        int n = 0; for (Job j : slot) if (j != null) n++;
        return fmt("%s · %d on the line · bogies %d%s", msg(), n, made, auto() ? " · AUTO" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || dcsEsd || andon ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("step", msg()); m.put("made", made); m.put("andon", andon); m.put("auto", auto()); m.put("supply", mains.what); }

    // ---- NBT ---------------------------------------------------------------------------------------------------------------------
    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t); storeSerial(t);
        NBTTagList l = new NBTTagList();
        for (int i = 0; i < 5; i++) { NBTTagCompound c = slot[i] == null ? new NBTTagCompound() : slot[i].write(); c.setBoolean("has", slot[i] != null); l.appendTag(c); }
        t.setTag("slots", l);
        for (int i = 0; i < 4; i++) t.setDouble("stT" + i, stT[i]);
        t.setIntArray("n", new int[]{rigTest, andon ? 1 : 0, made, scrapped});
        for (int i = 0; i < 4; i++) t.setDouble("q" + i, q[i]);
        t.setString("res", String.join("\n", results));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t); restoreSerial(t);
        NBTTagList l = t.getTagList("slots", 10);
        for (int i = 0; i < 5; i++) { NBTTagCompound c = i < l.tagCount() ? l.getCompoundTagAt(i) : null; slot[i] = c != null && c.getBoolean("has") ? Job.read(c) : null; }
        for (int i = 0; i < 4; i++) stT[i] = t.getDouble("stT" + i);
        int[] n = t.getIntArray("n");
        if (n.length >= 4) { rigTest = n[0]; andon = n[1] == 1; made = n[2]; scrapped = n[3]; }
        for (int i = 0; i < 4; i++) q[i] = t.getDouble("q" + i);
        results.clear(); for (String r : t.getString("res").split("\n")) if (!r.isEmpty()) results.add(r);
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = list();
        // ΔQ/Q = k|τ|/(W/4): τ 0.5 mm at tare = 1.2·0.5/15 = 4 % (pass), τ 1 mm = 8 % (fail); laden is more forgiving
        if (Math.abs(dqq(0.5, W_TARE) - 0.04) > 1e-9) bad.add("ΔQ/Q formula");
        if (dqq(1.0, W_TARE) <= LIM || dqq(1.0, W_LADEN) > LIM) bad.add("tare / laden limits");
        // a flat bogie passes twist; a 2 mm twist mode fails it
        if (dqqTwist(0) > TWIST_LIM || dqqTwist(2) <= TWIST_LIM) bad.add("twist test " + dqqTwist(0) + " / " + dqqTwist(2));
        // shimming the light corner cures it: e = {+1, 0, 0, 0} → τ 0.25; packers 0.5 on corners 2 + 4 → τ 0
        Job j = new Job(); j.h[0] = 1;
        if (Math.abs(j.tau() - 0.25) > 1e-9) bad.add("τ " + j.tau());
        j.shim[1] = 0.5; j.shim[3] = 0.5;
        if (Math.abs(j.tau()) > 1e-9) bad.add("shims do not cancel the twist mode");
        // the frame's measured twist feeds in
        Job f = new Job(); f.frameTwist = 2; if (Math.abs(f.tau() - 0.5) > 1e-9) bad.add("frame twist τ " + f.tau());
        // brake: 3.8 bar on Ø254 mm × 2.4 ≈ 46 kN, × 0.88 in the stroke window
        if (Math.abs(blockForce(70) - 0.38 * Math.PI * 254 * 254 / 4 / 1000 * 2.4 * 0.88) > 1e-6) bad.add("block force");
        if (blockForce(100) != 0 || strokeOk(85) || !strokeOk(70)) bad.add("stroke limits");
        // NBT round trip of a job
        Job a = new Job(); a.frame = "FS-1"; a.done[1] = true; a.shim[2] = 1.5; a.dqqT = 0.03; a.tare = true;
        Job b = Job.read(a.write());
        if (!b.frame.equals("FS-1") || !b.done[1] || b.shim[2] != 1.5 || !b.tare || b.dqqT != 0.03) bad.add("job NBT round trip");
        return bad;
    }
}
