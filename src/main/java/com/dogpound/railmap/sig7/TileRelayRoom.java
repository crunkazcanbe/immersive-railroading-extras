package com.dogpound.railmap.sig7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Signal relay room rack (batch 7 #24): four signals wrench-linked, each with its four plug-in relays driven by that
 * signal's real state - TPR (track repeat: its first block clear), HR (home: off the STOP aspect), DR (distant: a
 * proceed-with-next-clear aspect) and ECR (lamp proving: lamp healthy and fed). The relay flags flip and the rack clicks
 * as trains run. IN CIRCUIT, the room is part of the signalling: lose its 12 V or its 110 / 240 V relay supply and every
 * relay drops - its signals are held at STOP (fail safe).
 * <p>
 * Fault puzzle: the INSTRUCTOR FAULT key puts a high-resistance front contact on one TPR / HR / ECR. The relay still
 * picks (its flag says ON) but its circuit is broken, so that signal sticks at STOP. Find it with the test meter (the
 * METER selector, contact resistance on the gauge and readout: a healthy picked contact reads a few hundredths of an ohm,
 * a dropped relay OPEN) and REPLACE RELAY - it is out for 2 s while it is changed. Wrong relays are counted.
 */
public class TileRelayRoom extends Sig7Tile {
    static final String[] PAGES = {"RELAYS", "SIGNALS", "PUZZLE", "EVENTS"};
    static final String KINDS = "THDE";
    static final String[] NAMES = {"TPR", "HR", "DR", "ECR"};

    /** coil state [signal][relay] as the rack shows it */
    final boolean[][] coil = new boolean[4][4];
    int faultS = -1, faultK = -1, wrong, found, bestSecs;
    private long faultAt, outUntil;
    private int outIdx = -1;
    private final Random rnd = new Random();

    public TileRelayRoom() { super(4); }

    @Override public String wiredName() { return "Signal relay room " + Sig7.xz(pos); }

    boolean inCircuit() { return ctl.get("k_en") == 1; }
    int meter() { return Math.floorMod(ctl.get("s_meter"), 16); }

    /**
     * what each relay's coil is driven to (null mast = all down): TPR from the track ahead, HR / DR from the interlocking's
     * clear request (track clear and - on a CTC signal - a route set; two blocks clear for DR), ECR from lamp proving. The
     * coils are fed by the request, not the aspect, so a broken contact downstream doesn't drop its own coil.
     */
    static boolean[] drive(TileSignalMast m, boolean supply) {
        boolean[] o = new boolean[4];
        if (m == null || !supply) return o;
        TileSignalMast.Mode md = m.mode();
        boolean engine = md == TileSignalMast.Mode.AUTO || md == TileSignalMast.Mode.CTC;
        o[0] = m.clearBlocks() > 0;
        o[1] = engine ? o[0] && (md == TileSignalMast.Mode.AUTO || m.routeSet()) : m.aspect() != null && !m.aspect().isStop();
        o[2] = engine ? o[1] && m.clearBlocks() >= 2 : Sig7.green(m.aspect());
        o[3] = !m.lampFailed() && m.term().powered();
        return o;
    }

    /** contact resistance the meter reads, ohms (-1 = open: the relay is down) */
    double ohms(int s, int k) {
        if (!coil[s][k]) return -1;
        if (s == faultS && k == faultK) return 30 + (Math.floorMod(pos.toLong() * 31 + s * 7 + k, 170)) / 10.0;
        return 0.02 + Math.floorMod(pos.toLong() + s * 13 + k * 5, 5) / 100.0;
    }

    @Override
    public void holds(Map<Long, String> hold, List<Object[]> zones) {
        if (!Sig7Config.holds || !inCircuit()) return;
        for (int s = 0; s < 4; s++) {
            if (slot[s] == 0) continue;
            if (!on()) hold.putIfAbsent(slot[s], "relay room supply lost - relays down");
            else if (s == faultS && coil[s][faultK]) hold.putIfAbsent(slot[s], "relay room: " + (s + 1) + NAMES[faultK] + " front contact high resistance");
            else if (outIdx >= 0 && outIdx / 4 == s && world.getTotalWorldTime() < outUntil) hold.putIfAbsent(slot[s], "relay room: " + (s + 1) + NAMES[outIdx % 4] + " out for replacement");
        }
    }

    @Override
    public String gearState() {
        return !powered() ? "dark - no 12 V" + (inCircuit() ? ", relays down, signals at STOP" : "") : !on() ? "NO RELAY SUPPLY (" + mains.what + ")" + (inCircuit() ? " - signals held" : "")
                : (inCircuit() ? "in circuit" : "out of circuit") + " · " + linked() + " signals" + (faultS >= 0 ? " · FAULT SET" : "");
    }

    @Override public int wiredLamp() { return !powered() ? 3 : !on() || faultS >= 0 ? 2 : 1; }

    @Override
    protected void serverTick() {
        if (age % 20 == 11) mainsTick(120);
        if (age % 5 != 0) return;
        long now = world.getTotalWorldTime();
        boolean pw = powered(), sup = on();
        boolean clicked = false;
        for (int s = 0; s < 4; s++) {
            boolean[] d = drive(Sig7.mast(world, slot[s]), sup && slot[s] != 0);
            if (outIdx >= 0 && outIdx / 4 == s && now < outUntil) d[outIdx % 4] = false;   // being replaced
            for (int k = 0; k < 4; k++) {
                if (coil[s][k] != d[k]) { coil[s][k] = d[k]; clicked = true; }
                put("f" + (s + 1) + KINDS.charAt(k), coil[s][k]);
            }
        }
        if (now >= outUntil) outIdx = -1;
        if (clicked) world.playSound(null, pos, com.dogpound.railmap.sound.PackSounds.ev("grid.relay_click"), SoundCategory.BLOCKS, 0.7f, 0.9f + rnd.nextFloat() * 0.2f);
        if (faultS >= 0 && slot[faultS] == 0) clearFault("signal unlinked");
        boolean down = inCircuit() && !sup && linked() > 0;
        if (down) alarm("s7rr:" + pos.toLong(), AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MAJOR, wiredName() + ": relay supply lost - " + linked() + " signals held at STOP (" + (pw ? mains.what : "no 12 V") + ")");
        else clearAlarm("s7rr:" + pos.toLong());
        int m = meter();
        double r = ohms(m / 4, m % 4);
        put("l_pwr", pw);
        put("l_mains", pw && sup);
        put("l_in", pw && inCircuit());
        put("l_fault", pw && (faultS >= 0 && coil[faultS][faultK] || down));
        put("g_ohm", !pw ? 0 : r < 0 ? 100 : (int) Math.min(99, Math.max(1, r * 2)));
        text("meter", (m / 4 + 1) + NAMES[m % 4] + " " + (r < 0 ? "OPEN" : Sig7.f2(r) + " OHM"));
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                o[0] = "RELAYS " + (sup ? "SUPPLY OK" : "SUPPLY OFF") + (inCircuit() ? " IN" : " OUT");
                for (int s = 0; s < 4; s++) {
                    StringBuilder b = new StringBuilder().append(s + 1).append(':');
                    if (slot[s] == 0) b.append(" ----");
                    else for (int k = 0; k < 4; k++) b.append(' ').append(NAMES[k]).append(coil[s][k] ? "+" : "-");
                    o[s + 1] = b.toString();
                }
                o[5] = "METER " + (m / 4 + 1) + NAMES[m % 4] + " " + (r < 0 ? "OPEN" : Sig7.f2(r) + " OHM");
                screen(o);
            }
            case 1 -> {
                String[] o = new String[6];
                o[0] = "SIGNALS ON THIS RACK";
                for (int s = 0; s < 4; s++) {
                    TileSignalMast ms = Sig7.mast(world, slot[s]);
                    o[s + 1] = (s + 1) + ": " + (slot[s] == 0 ? "----" : Sig7.xz(slot[s]) + " " + (ms == null ? "NOT LOADED" : ms.shownAspect().label.toUpperCase(Locale.ROOT)));
                }
                o[5] = "SIGNALS HELD " + (int) heldCount();
                screen(o);
            }
            case 2 -> screen("FAULT FINDING",
                    faultS >= 0 ? "FAULT SET " + (now - faultAt) / 20 + " S AGO" : "NO FAULT SET",
                    "FOUND " + found + "  WRONG RELAYS " + wrong,
                    "BEST " + (bestSecs == 0 ? "-" : bestSecs + " S"),
                    "METER " + (m / 4 + 1) + NAMES[m % 4] + " " + (r < 0 ? "OPEN" : Sig7.f2(r) + " OHM"),
                    "PICKED + HIGH OHMS = BAD CONTACT");
            default -> screen(logLines("EVENTS", 6));
        }
    }

    private long heldCount() {
        Map<Long, String> h = new HashMap<>();
        holds(h, new ArrayList<>());
        return h.size();
    }

    private void clearFault(String why) {
        if (faultS < 0) return;
        event("FAULT CLEARED " + why.toUpperCase(Locale.ROOT));
        faultS = faultK = -1;
        ctl.set("k_fault", 0);
        markDirty();
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.length() == 3 && control.startsWith("sl")) return linkSignal(control.charAt(2) - '1', pick);
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.equals("k_fault")) {
            if (faultS >= 0) { clearFault("by instructor"); return "§7Instructor fault removed"; }
            List<Integer> can = new ArrayList<>();
            for (int s = 0; s < 4; s++) if (slot[s] != 0) can.add(s);
            if (can.isEmpty()) return "§7Link at least one signal first";
            faultS = can.get(rnd.nextInt(can.size()));
            faultK = new int[]{0, 1, 3}[rnd.nextInt(3)];
            faultAt = world.getTotalWorldTime();
            ctl.set("k_fault", 1);
            markDirty();
            event("INSTRUCTOR FAULT SET");
            return "§6A faulty contact is somewhere on the rack - find it with the meter";
        }
        if (id.startsWith("s_") || id.startsWith("k_") || id.startsWith("m_")) return null;
        if (id.length() == 3 && id.startsWith("sl")) {
            sel = id.charAt(2) - '1';
            ctl.set("s_meter", sel * 4);
            return "§7Signal " + (sel + 1) + (slot[sel] == 0 ? " - empty: link a signal with the Signal Wrench" : " - meter on its TPR");
        }
        if (!powered()) return "§cRack dark - no 12 V";
        switch (id) {
            case "replace" -> {
                int m = meter(), s = m / 4, k = m % 4;
                if (slot[s] == 0) return "§7No signal on that row";
                outIdx = m;
                outUntil = world.getTotalWorldTime() + 40;
                if (s == faultS && k == faultK) {
                    int secs = (int) ((world.getTotalWorldTime() - faultAt) / 20);
                    found++;
                    if (bestSecs == 0 || secs < bestSecs) bestSecs = secs;
                    faultS = faultK = -1;
                    ctl.set("k_fault", 0);
                    markDirty();
                    event("FAULT FOUND " + (s + 1) + NAMES[k] + " IN " + secs + " S");
                    return "§aFaulty " + (s + 1) + NAMES[k] + " replaced in " + secs + " s - signal back in 2 s";
                }
                wrong++;
                markDirty();
                event("HEALTHY " + (s + 1) + NAMES[k] + " REPLACED");
                return "§e" + (s + 1) + NAMES[k] + " was healthy (" + wrong + " wrong) - and its signal is out while you swap it";
            }
            case "ack" -> { clearAlarm("s7rr:" + pos.toLong()); return "§7Relay room alarm acknowledged"; }
            default -> { return null; }
        }
    }

    @Override
    protected void save7(NBTTagCompound t) {
        t.setInteger("faultS", faultS); t.setInteger("faultK", faultK); t.setLong("faultAt", faultAt);
        t.setInteger("wrong", wrong); t.setInteger("found", found); t.setInteger("best", bestSecs);
    }

    @Override
    protected void load7(NBTTagCompound t) {
        faultS = t.hasKey("faultS") ? t.getInteger("faultS") : -1; faultK = t.hasKey("faultK") ? t.getInteger("faultK") : -1; faultAt = t.getLong("faultAt");
        wrong = t.getInteger("wrong"); found = t.getInteger("found"); bestSecs = t.getInteger("best");
    }
}
