package com.dogpound.railmap.sig7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.safety.SafetyHolds;
import com.dogpound.railmap.signal.Aspect;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Signal aspect proving rack (batch 7 #21): six slots, each wrench-linked to a signal mast. Twice a second every slot
 * compares the aspect the signalling COMMANDS (the engine / interlocking's aspect) with the aspect the head really SHOWS
 * (lamp failed = dark, no 12 V = dark or battery red) - the lamp-proving (ECR) check of a real relay room. Per slot: the
 * lit lamps (red / yellow / green / lunar), PROVED and FAIL lamps; ENABLE key, PROVING ACTION (ALARM / HOLD REAR - a
 * signal that isn't proved holds the signal in rear of it at STOP, so no train is cleared up to a dark signal), the
 * selected slot's lamp current on the ammeter (0.45 A per lit LED unit), ACK, LAMP TEST and a three-page screen.
 */
public class TileProvingRack extends Sig7Tile {
    static final String[] PAGES = {"OVERVIEW", "SLOT", "EVENTS"};
    private final int[] failSecs = new int[6], changes = new int[6];
    private final Aspect[] last = new Aspect[6];
    private final long[] changedAt = new long[6];
    private final boolean[] proved = new boolean[6];

    public TileProvingRack() { super(6); }

    @Override public String wiredName() { return "Aspect proving rack " + Sig7.xz(pos); }

    boolean enabled() { return on() && ctl.get("k_en") == 1; }
    boolean holding() { return ctl.get("s_act") == 1; }

    /** the slot proved: shows exactly what it is commanded to, and the command is a lit aspect */
    static boolean proves(Aspect commanded, Aspect shown, boolean lampFailed) {
        return !lampFailed && commanded != null && commanded != Aspect.DARK && commanded == shown;
    }

    int failing() { int n = 0; for (int i = 0; i < 6; i++) if (slot[i] != 0 && failSecs[i] >= 2) n++; return n; }

    @Override
    public String gearState() { return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS - proving stopped (" + mains.what + ")" : (enabled() ? "proving " : "key OFF · ") + linked() + " signals · " + failing() + " not proved"; }

    @Override public int wiredLamp() { return !powered() ? 3 : failing() > 0 || !on() ? 2 : 1; }

    @Override
    public void holds(Map<Long, String> hold, List<Object[]> zones) {
        if (!Sig7Config.holds || !enabled() || !holding()) return;
        for (int i = 0; i < 6; i++) {
            if (slot[i] == 0 || failSecs[i] < 2) continue;
            BlockPos rear = SafetyHolds.rearOf(world, BlockPos.fromLong(slot[i]));
            if (rear != null) hold.putIfAbsent(rear.toLong(), "aspect proving: signal at " + Sig7.xz(slot[i]) + " not proved");
        }
    }

    @Override
    protected void serverTick() {
        if (age % 20 == 3) mainsTick(60);
        if (age % 10 != 0) return;
        boolean pw = powered(), run = enabled();
        long now = world.getTotalWorldTime();
        String key = "s7prove:" + pos.toLong();
        for (int i = 0; i < 6; i++) {
            String n = String.valueOf(i + 1);
            TileSignalMast m = Sig7.mast(world, slot[i]);
            Aspect cmd = m == null ? null : m.aspect(), shown = m == null ? null : m.shownAspect();
            boolean lf = m != null && m.lampFailed();
            double[] l = Sig7.lamps(shown, m == null ? 1 : m.heads());
            put("r" + n, pw && l[0] > 0);
            put("y" + n, pw && l[1] > 0);
            put("g" + n, pw && l[2] > 0);
            put("w" + n, pw && l[3] > 0);
            if (m != null && shown != last[i]) { if (last[i] != null) { changes[i]++; changedAt[i] = now; } last[i] = shown; }
            proved[i] = m != null && proves(cmd, shown, lf);
            boolean bad = run && slot[i] != 0 && !proved[i];
            if (bad) { if (age % 20 == 0) failSecs[i]++; } else failSecs[i] = 0;
            if (failSecs[i] == 2) {
                String why = m == null ? "signal not loaded / gone" : "commanded " + cmd.label.toUpperCase(Locale.ROOT) + " showing " + (shown == null ? "NOTHING" : shown.label.toUpperCase(Locale.ROOT)) + (lf ? " LAMP FAILED" : "");
                event("SLOT " + n + " NOT PROVED " + Sig7.xz(slot[i]));
                alarm(key + ":" + i, AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MAJOR, "ASPECT NOT PROVED: signal " + Sig7.xz(slot[i]) + " " + why + (holding() ? " - signal in rear held" : ""));
            }
            if (failSecs[i] == 0) clearAlarm(key + ":" + i);
            put("p" + n, pw && run && proved[i]);
            put("f" + n, pw && failSecs[i] >= 2);
        }
        int f = failing();
        put("l_pwr", pw);
        put("l_mains", pw && on());
        put("l_fail", pw && f > 0);
        put("l_hold", pw && f > 0 && holding() && enabled());
        TileSignalMast s = Sig7.mast(world, slot[sel]);
        put("g_amp", s == null || !pw ? 0 : (int) Math.round(Sig7.lampAmps(s.shownAspect(), s.heads()) / 2.0 * 100));
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                o[0] = "PROVING " + (enabled() ? "ON" : on() ? "KEY OFF" : "NO MAINS") + " " + (holding() ? "HOLD REAR" : "ALARM");
                for (int i = 0; i < 5; i++) o[i + 1] = row(i) + (i == 4 && slot[5] != 0 ? "  6:" + status(5) : "");
                screen(o);
            }
            case 1 -> {
                TileSignalMast m = Sig7.mast(world, slot[sel]);
                screen("SLOT " + (sel + 1) + " " + Sig7.xz(slot[sel]),
                        m == null ? "NOT LINKED / NOT LOADED" : "CMD  " + m.aspect().label.toUpperCase(Locale.ROOT),
                        m == null ? "" : "SHOW " + m.shownAspect().label.toUpperCase(Locale.ROOT),
                        m == null ? "" : "LAMP " + Sig7.f2(Sig7.lampAmps(m.shownAspect(), m.heads())) + " A " + (m.lampFailed() ? "FAILED" : "OK"),
                        m == null ? "" : (proved[sel] ? "PROVED" : "NOT PROVED") + " CHANGES " + changes[sel],
                        m == null ? "" : "LAST CHANGE " + (changedAt[sel] == 0 ? "-" : (now - changedAt[sel]) / 20 + " S AGO"));
            }
            default -> screen(logLines("EVENTS", 6));
        }
    }

    private String status(int i) { return slot[i] == 0 ? "-" : failSecs[i] >= 2 ? "FAIL" : proved[i] ? "OK" : "--"; }

    private String row(int i) {
        if (slot[i] == 0) return (i + 1) + ": ----";
        TileSignalMast m = Sig7.mast(world, slot[i]);
        return (i + 1) + ":" + Sig7.xz(slot[i]) + " " + (m == null ? "?" : Sig7.letter(m.aspect()) + ">" + Sig7.letter(m.shownAspect())) + " " + status(i);
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.length() == 3 && control.startsWith("sl")) return linkSignal(control.charAt(2) - '1', pick);
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.startsWith("s_") || id.startsWith("k_") || id.startsWith("m_")) return null;
        if (id.length() == 3 && id.startsWith("sl")) {
            sel = id.charAt(2) - '1';
            ctl.set("s_page", 1);
            return "§7Slot " + (sel + 1) + (slot[sel] == 0 ? " - empty: link a signal with the Signal Wrench" : " selected - " + Sig7.xz(slot[sel]));
        }
        if (id.equals("ack")) {
            for (int i = 0; i < 6; i++) if (failSecs[i] == 0) clearAlarm("s7prove:" + pos.toLong() + ":" + i);
            return "§7Proving alarms acknowledged (a slot still failing stays up)";
        }
        return null;
    }
}
