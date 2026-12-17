package com.dogpound.railmap.sig7;

import cam72cam.immersiverailroading.library.SwitchState;
import cam72cam.immersiverailroading.tile.TileRail;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Interlocking;
import com.dogpound.railmap.safety.FaultLab;
import com.dogpound.railmap.track.Rails;
import com.dogpound.railmap.track.TrackHooks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Points detection test panel (batch 7 #23): four switches wrench-linked, each showing what the points are COMMANDED to
 * (this panel's last throw, or the interlocking's / lever frame's when they move the switch) against where they are
 * PROVEN (the point machine's blade detection - none while stroking, failed, cranked, jammed or unpowered). The time
 * from command to detection is the stroke time, timed to 1/4 s and judged against the STROKE LIMIT (3 / 6 / 10 s); points
 * that stay OUT OF CORRESPONDENCE past the limit raise a MAJOR alarm. THROW N / THROW R (with the TEST ENABLE key) move
 * the points through the real path: refused when a route has them locked or a train is over them, a point machine in
 * LOCAL or failed refuses, jammed points take the command and don't move. SWING TEST throws the selected points over and
 * back, timing both strokes.
 */
public class TileDetectionPanel extends Sig7Tile {
    static final String[] PAGES = {"OVERVIEW", "SLOT", "EVENTS"};
    static final int[] LIMIT = {3, 6, 10};
    private final int[] cmd = new int[4], lastIr = new int[4], ooc = new int[4];
    private final long[] cmdAt = new long[4];
    private final boolean[] open = new boolean[4];
    private final double[] stroke = new double[4];
    private int swing, swingSlot, swingBack;
    private long swingAt;
    private final double[] swingT = new double[2];
    private String swingResult = "";

    public TileDetectionPanel() { super(4); }

    @Override public String wiredName() { return "Points detection panel " + Sig7.xz(pos); }

    int limit() { return LIMIT[Math.floorMod(ctl.get("s_lim"), LIMIT.length)]; }
    boolean testEnabled() { return on() && ctl.get("k_en") == 1; }

    int commanded(int i, int ir) { return cmd[i] != 0 ? cmd[i] : ir; }

    int oocCount() { int n = 0; for (int i = 0; i < 4; i++) if (slot[i] != 0 && ooc[i] > limit() * 20) n++; return n; }

    @Override
    public String gearState() { return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS - detection supply off (" + mains.what + ")" : linked() + " points · " + oocCount() + " out of correspondence" + (swing > 0 ? " · swing test" : ""); }

    @Override public int wiredLamp() { return !powered() ? 3 : oocCount() > 0 || !on() ? 2 : 1; }

    @Override
    protected void changedSlots() {
        for (int i = 0; i < 4; i++) if (slot[i] == 0) { cmd[i] = 0; open[i] = false; ooc[i] = 0; clearAlarm("s7det:" + pos.toLong() + ":" + i); }
        super.changedSlots();
    }

    @Override
    protected void serverTick() {
        if (age % 20 == 9) mainsTick(80);
        if (age % 5 != 0) return;
        long now = world.getTotalWorldTime();
        boolean pw = powered(), run = on();
        for (int i = 0; i < 4; i++) {
            String n = String.valueOf(i + 1);
            if (slot[i] == 0 || !run) {
                for (String c : new String[]{"cn", "cr", "dn", "dr", "nd", "oc"}) put(c + n, false);
                continue;
            }
            BlockPos sp = BlockPos.fromLong(slot[i]);
            int ir = Sig7.lies(world, sp), det = Sig7.proven(world, sp);
            if (ir != lastIr[i]) {                                         // moved by someone else (route, lever frame, console)
                if (ir != 0 && ir != cmd[i] && lastIr[i] != 0) { cmd[i] = ir; cmdAt[i] = now; open[i] = true; event("PTS " + n + " CALLED " + Sig7.posName(ir) + " EXTERNALLY"); }
                lastIr[i] = ir;
            }
            int com = commanded(i, ir);
            if (open[i] && det != 0 && det == com) {
                open[i] = false;
                stroke[i] = (now - cmdAt[i]) / 20.0;
                boolean ok = stroke[i] <= limit();
                event("PTS " + n + " " + Sig7.posName(det) + " DETECTED " + Sig7.f1(stroke[i]) + " S " + (ok ? "PASS" : "SLOW"));
                if (!ok) alarm("s7slow:" + pos.toLong() + ":" + i, AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MINOR,
                        "Points " + Sig7.xz(sp) + " slow to detect: " + Sig7.f1(stroke[i]) + " s (limit " + limit() + " s) - check the machine / lubrication");
                else clearAlarm("s7slow:" + pos.toLong() + ":" + i);
            }
            if (com != det) ooc[i] += 5; else ooc[i] = 0;
            String k = "s7det:" + pos.toLong() + ":" + i;
            if (ooc[i] > limit() * 20) {
                if (ooc[i] <= limit() * 20 + 5) event("PTS " + n + " OUT OF CORRESPONDENCE");
                String why = Sig7.noDetection(world, sp);
                alarm(k, AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MAJOR, "POINTS OUT OF CORRESPONDENCE " + Sig7.xz(sp) + ": commanded " + Sig7.posName(com) + ", proven " + Sig7.posName(det) + (why == null ? "" : " (" + why + ")"));
            } else if (ooc[i] == 0) clearAlarm(k);
            put("cn" + n, pw && com == 1);
            put("cr" + n, pw && com == 2);
            put("dn" + n, pw && det == 1);
            put("dr" + n, pw && det == 2);
            put("nd" + n, pw && det == 0);
            put("oc" + n, pw && ooc[i] > limit() * 20);
        }
        swingTick(now);
        put("l_pwr", pw);
        put("l_mains", pw && run);
        put("l_ooc", pw && oocCount() > 0);
        put("l_swing", pw && swing > 0);
        put("l_en", pw && testEnabled());
        put("g_stroke", (int) Math.min(100, stroke[sel] / (limit() * 1.5) * 100));
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                o[0] = "DETECTION " + (run ? "LIVE" : "NO MAINS") + "  LIMIT " + limit() + " S";
                for (int i = 0; i < 4; i++) o[i + 1] = row(i);
                o[5] = swing > 0 ? "SWING TEST PTS " + (swingSlot + 1) + " RUNNING" : swingResult;
                screen(o);
            }
            case 1 -> {
                BlockPos sp = slot[sel] == 0 ? null : BlockPos.fromLong(slot[sel]);
                int ir = sp == null ? 0 : Sig7.lies(world, sp);
                String why = sp == null ? null : Sig7.noDetection(world, sp);
                screen("PTS " + (sel + 1) + " " + Sig7.xz(slot[sel]),
                        sp == null ? "NOT LINKED" : "COMMAND " + Sig7.posName(commanded(sel, ir)) + "  LIES " + Sig7.posName(ir),
                        sp == null ? "" : "PROVEN  " + Sig7.posName(Sig7.proven(world, sp)),
                        sp == null ? "" : why == null ? "DETECTION OK" : "NO DET: " + Sig7.clean(why),
                        sp == null ? "" : "LAST STROKE " + (stroke[sel] == 0 ? "-" : Sig7.f1(stroke[sel]) + " S"),
                        sp == null ? "" : Interlocking.isLocked(world, sp) ? "LOCKED BY A ROUTE" : "FREE");
            }
            default -> screen(logLines("EVENTS", 6));
        }
    }

    private String row(int i) {
        if (slot[i] == 0) return (i + 1) + ": ----";
        BlockPos sp = BlockPos.fromLong(slot[i]);
        int ir = Sig7.lies(world, sp), det = Sig7.proven(world, sp);
        return (i + 1) + ":" + Sig7.xz(sp) + " C" + "-NR".charAt(commanded(i, ir)) + " D" + "-NR".charAt(det) + (ooc[i] > limit() * 20 ? " OOC" : "") + (stroke[i] > 0 ? " " + Sig7.f1(stroke[i]) + "S" : "");
    }

    /** command the points of slot i to 1 normal / 2 reverse through the real path */
    String throwTo(int i, int want, String who) {
        if (slot[i] == 0) return "§7Slot " + (i + 1) + " is empty - link a switch with the Signal Wrench";
        BlockPos sp = BlockPos.fromLong(slot[i]);
        if (!world.isBlockLoaded(sp)) return "§cThose points are not loaded";
        TileRail sw = Rails.switchOf(world, sp);
        if (sw == null) return "§cThe switch is gone";
        SwitchState st = Sig7.state(want);
        String lock = Interlocking.lockedAgainst(world, Sig7.vec(sp), st);
        if (lock != null) return "§cLocked by " + lock + " - points can't be called against a route";
        if (Sig7.trainNear(world, sp, 4)) return "§cA train is over the points - not thrown";
        cmd[i] = want;
        cmdAt[i] = world.getTotalWorldTime();
        open[i] = Sig7.proven(world, sp) != want;
        markDirty();
        event("PTS " + (i + 1) + " CALLED " + Sig7.posName(want) + " BY " + who);
        if (FaultLab.stuck(world, sp)) return "§6Called " + Sig7.posName(want) + " - the points are not moving";
        String veto = TrackHooks.throwVeto(world, sp, st, true);
        if (veto != null) return "§6Called " + Sig7.posName(want) + " - " + veto;
        if (Sig7.lies(world, sp) != want) { sw.setSwitchForced(st); sw.markDirty(); }
        return "§aPoints " + (i + 1) + " called " + Sig7.posName(want);
    }

    private void swingTick(long now) {
        if (swing == 0) return;
        int i = swingSlot;
        if (slot[i] == 0 || !testEnabled()) { swing = 0; swingResult = "SWING TEST ABORTED"; event(swingResult); return; }
        BlockPos sp = BlockPos.fromLong(slot[i]);
        int det = Sig7.proven(world, sp), want = swing == 1 ? 3 - swingBack : swingBack;
        double t = (now - swingAt) / 20.0;
        boolean done = det == want, timeout = t > limit() * 2;
        if (!done && !timeout) return;
        swingT[swing - 1] = done ? t : -1;
        if (swing == 1 && done) {
            swing = 2;
            swingAt = now;
            throwTo(i, swingBack, "SWING");
            return;
        }
        boolean pass = swingT[0] > 0 && swingT[0] <= limit() && swing == 2 && swingT[1] > 0 && swingT[1] <= limit();
        swingResult = "SWING " + (i + 1) + " " + (swingT[0] < 0 ? "NO DET" : Sig7.f1(swingT[0]) + "S") + "/" + (swing < 2 || swingT[1] < 0 ? "NO DET" : Sig7.f1(swingT[1]) + "S") + " " + (pass ? "PASS" : "FAIL");
        event(swingResult);
        if (!pass) alarm("s7swing:" + pos.toLong(), AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MINOR, "Points swing test FAILED at " + Sig7.xz(sp) + ": " + swingResult);
        else clearAlarm("s7swing:" + pos.toLong());
        swing = 0;
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.length() == 3 && control.startsWith("sl")) return linkSwitch(control.charAt(2) - '1', pick);
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.startsWith("s_") || id.startsWith("k_") || id.startsWith("m_")) return null;
        if (!powered()) return "§cPanel dark - no 12 V";
        if (id.length() == 3 && id.startsWith("sl")) {
            sel = id.charAt(2) - '1';
            ctl.set("s_page", 1);
            return "§7Points " + (sel + 1) + (slot[sel] == 0 ? " - empty: link a switch with the Signal Wrench" : " selected - " + Sig7.xz(slot[sel]));
        }
        if (id.length() == 2 && (id.charAt(0) == 'n' || id.charAt(0) == 'r') && Character.isDigit(id.charAt(1))) {
            if (!testEnabled()) return "§7Turn the TEST ENABLE key first (and the panel needs its mains supply)";
            if (swing > 0) return "§7Swing test running";
            return throwTo(id.charAt(1) - '1', id.charAt(0) == 'n' ? 1 : 2, who(p).toUpperCase(Locale.ROOT));
        }
        switch (id) {
            case "swing" -> {
                if (!testEnabled()) return "§7Turn the TEST ENABLE key first";
                if (slot[sel] == 0) return "§7Select linked points first (press its slot button)";
                BlockPos sp = BlockPos.fromLong(slot[sel]);
                int det = Sig7.proven(world, sp);
                if (det == 0) return "§cPoints not detected - fix detection before a swing test";
                swingSlot = sel; swingBack = det; swing = 1; swingAt = world.getTotalWorldTime();
                String r = throwTo(sel, 3 - det, "SWING");
                if (!r.startsWith("§a")) { swing = 0; return r; }
                event("SWING TEST PTS " + (sel + 1) + " STARTED");
                return "§aSwing test: " + Sig7.posName(3 - det) + " and back, timing both strokes";
            }
            case "ack" -> {
                for (int i = 0; i < 4; i++) { if (ooc[i] == 0) clearAlarm("s7det:" + pos.toLong() + ":" + i); clearAlarm("s7slow:" + pos.toLong() + ":" + i); }
                clearAlarm("s7swing:" + pos.toLong());
                return "§7Detection alarms acknowledged";
            }
            default -> { return null; }
        }
    }

    @Override
    protected void save7(NBTTagCompound t) {
        t.setIntArray("cmd", cmd);
        t.setIntArray("lastIr", lastIr);
        for (int i = 0; i < 4; i++) t.setDouble("stroke" + i, stroke[i]);
        t.setString("swingRes", swingResult);
    }

    @Override
    protected void load7(NBTTagCompound t) {
        int[] c = t.getIntArray("cmd"), l = t.getIntArray("lastIr");
        for (int i = 0; i < 4; i++) { cmd[i] = i < c.length ? c[i] : 0; lastIr[i] = i < l.length ? l[i] : 0; stroke[i] = t.getDouble("stroke" + i); }
        swingResult = t.getString("swingRes");
    }
}
