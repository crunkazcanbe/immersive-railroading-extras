package com.dogpound.railmap.sig7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.signal.Aspect;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;

import java.util.Locale;

/**
 * Signal data logger (batch 7 #29): eight channels wrench-linked to signal masts, sampled EVERY TICK into a 60 s ring
 * buffer (the aspect shown, whether a safety hold or a lamp failure is on it). The screen scrolls through it tick by tick
 * (BACK / FWD, ZOOM 1 / 5 / 20 ticks a row, LIVE back to now), one letter per channel (G clear, F advance approach,
 * Y approach, M / N / H medium, L restricting, P stop and proceed, R stop, D dark, . unlinked). Like a real logic
 * analyser it TRIGGERS (any change / a signal going to STOP / a lamp failing) and freezes 30 s later, so the moment is
 * kept from both sides; the trigger row is marked >. DUMP prints the window to chat and the recorder.
 */
public class TileSignalLogger extends Sig7Tile {
    static final String[] PAGES = {"TIMELINE", "CHANNELS", "EVENTS"};
    static final int BUF = 1200, CH = 8, POST = 600;
    static final int[] ZOOM = {1, 5, 20};
    static final byte NONE = 0x7F;
    /** BUF samples x CH channels; sample k lives at (k % BUF) * CH */
    private byte[] buf = new byte[BUF * CH];
    private long n, trigN = -1, view;
    private int post = -1;
    private final long[] lastChange = new long[CH];

    public TileSignalLogger() { super(CH); }

    @Override public String wiredName() { return "Signal data logger " + Sig7.xz(pos); }

    boolean running() { return on() && ctl.get("k_run") == 0; }
    int zoom() { return ZOOM[Math.floorMod(ctl.get("s_zoom"), ZOOM.length)]; }
    int trig() { return Math.floorMod(ctl.get("s_trig"), 4); }

    static byte code(TileSignalMast m) {
        if (m == null) return NONE;
        Aspect a = m.shownAspect();
        return (byte) (a.legacyCode() | (m.safetyHold().isEmpty() ? 0 : 0x10) | (m.lampFailed() ? 0x20 : 0));
    }

    static char letter(byte c) { return c == NONE ? '.' : Sig7.letter(Aspect.byCode(c & 0x0F)); }

    /** does the new sample fire the trigger? (prev / cur = one channel's codes) */
    static boolean fires(int trig, byte prev, byte cur) {
        if (prev == NONE || cur == NONE || prev == cur) return false;
        return switch (trig) {
            case 1 -> true;
            case 2 -> Aspect.byCode(cur & 0x0F).isStop() && !Aspect.byCode(prev & 0x0F).isStop();
            case 3 -> (cur & 0x20) != 0 && (prev & 0x20) == 0;
            default -> false;
        };
    }

    byte at(long k, int ch) { return k < 0 || k >= n || n - k > BUF ? NONE : buf[(int) (k % BUF) * CH + ch]; }

    private void sample() {
        long now = world.getTotalWorldTime();
        int base = (int) (n % BUF) * CH;
        boolean fired = false;
        String why = null;
        for (int c = 0; c < CH; c++) {
            byte cur = code(Sig7.mast(world, slot[c])), prev = n == 0 ? NONE : buf[(int) ((n - 1) % BUF) * CH + c];
            buf[base + c] = cur;
            if (prev != cur && prev != NONE) lastChange[c] = now;
            if (post < 0 && trigN < 0 && trig() != 0 && fires(trig(), prev, cur)) { fired = true; why = "CH" + (c + 1) + " " + letter(prev) + ">" + letter(cur); }
        }
        if (fired) {
            trigN = n;
            post = POST;
            event("TRIGGERED " + why);
            AlarmManager.get(world).raise(world, "s7log:" + pos.toLong(), AlarmManager.Cat.SIGNAL, AlarmManager.Sev.INFO, wiredName() + " triggered: " + why + " - freezing in 30 s", pos, false);
        }
        n++;
        if (post > 0 && --post == 0) { ctl.set("k_run", 1); view = n - 1 - trigN; event("FROZEN AROUND TRIGGER"); post = -1; }
    }

    @Override
    public String gearState() { return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS (" + mains.what + ") - not logging" : (running() ? "logging " : "frozen · ") + linked() + " channels · " + Math.min(n, BUF) / 20 + " s held" + (trigN >= 0 ? " · triggered" : ""); }

    @Override public int wiredLamp() { return !powered() ? 3 : !on() ? 2 : 1; }

    @Override
    protected void serverTick() {
        if (age % 20 == 1) mainsTick(30);
        if (running()) sample();
        if (age % 5 != 0) return;
        long now = world.getTotalWorldTime();
        boolean pw = powered();
        for (int c = 0; c < CH; c++) put("c" + (c + 1), pw && slot[c] != 0 && now - lastChange[c] < 20);
        put("l_pwr", pw);
        put("l_mains", pw && on());
        put("l_rec", pw && running() && age / 10 % 2 == 0);
        put("l_trig", pw && trigN >= 0);
        put("l_arm", pw && trig() != 0 && trigN < 0);
        put("g_fill", pw ? (int) (Math.min(n, BUF) * 100 / BUF) : 0);
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                int z = zoom();
                if (running()) view = 0;
                o[0] = "T-TICK 12345678 Z" + z + (running() ? " LIVE" : " HOLD");
                long newest = n - 1 - view;
                for (int r = 0; r < 5; r++) {
                    long k = newest - (long) (4 - r) * z;
                    StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "T-%04d", Math.max(0, n - 1 - k)));
                    b.append(trigN >= 0 && trigN <= k && trigN > k - z ? '>' : ' ');
                    for (int c = 0; c < CH; c++) b.append(letter(at(k, c)));
                    o[r + 1] = k < 0 || k < n - BUF ? "T-" + "----" : b.toString();
                }
                screen(o);
            }
            case 1 -> {
                String[] o = new String[6];
                o[0] = "CHANNELS " + linked() + "  TRIG " + new String[]{"OFF", "ANY", "TO STOP", "LAMP"}[trig()];
                for (int r = 0; r < 4; r++) {
                    int a = r * 2, b = a + 1;
                    o[r + 1] = ch(a) + "  " + ch(b);
                }
                o[5] = "BUFFER " + Math.min(n, BUF) / 20 + " S" + (trigN >= 0 ? " TRIG T-" + (n - 1 - trigN) : "");
                screen(o);
            }
            default -> screen(logLines("EVENTS", 6));
        }
    }

    private String ch(int c) {
        if (slot[c] == 0) return (c + 1) + ":----";
        TileSignalMast m = Sig7.mast(world, slot[c]);
        return (c + 1) + ":" + Sig7.xz(slot[c]) + " " + (m == null ? "?" : String.valueOf(Sig7.letter(m.shownAspect())) + (m.safetyHold().isEmpty() ? "" : "H"));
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
        if (!powered()) return "§cLogger dark - no 12 V";
        if (id.length() == 3 && id.startsWith("sl")) { sel = id.charAt(2) - '1'; ctl.set("s_page", 1); return "§7Channel " + (sel + 1) + (slot[sel] == 0 ? " - empty: link a signal with the Signal Wrench" : " - " + Sig7.xz(slot[sel])); }
        long held = Math.min(n, BUF);
        switch (id) {
            case "back", "fwd" -> {
                if (running()) { ctl.set("k_run", 1); view = 0; }           // scrolling freezes the display, like a real logger
                view = Math.max(0, Math.min(Math.max(0, held - 5L * zoom()), view + (id.equals("back") ? zoom() : -zoom())));
                ctl.set("s_page", 0);
                return "§7T-" + view + (id.equals("back") ? " (older)" : " (newer)");
            }
            case "live" -> { view = 0; ctl.set("k_run", 0); post = -1; return "§aLive - logging"; }
            case "arm" -> { trigN = -1; post = -1; AlarmManager.get(world).clear("s7log:" + pos.toLong()); event("TRIGGER ARMED"); return "§aTrigger re-armed"; }
            case "dump" -> {
                StringBuilder sb = new StringBuilder();
                long newest = n - 1 - view;
                for (int r = 9; r >= 0; r--) {
                    long k = newest - (long) r * zoom();
                    if (k < 0 || k < n - BUF) continue;
                    StringBuilder row = new StringBuilder("T-" + (n - 1 - k) + " ");
                    for (int c = 0; c < CH; c++) row.append(letter(at(k, c)));
                    if (p != null) p.sendMessage(new TextComponentString("§7" + row));
                    sb.append(row).append(r == 0 ? "" : " | ");
                }
                com.dogpound.railmap.alarm.Recorder.event(world, wiredName() + " dump: " + sb);
                return "§7Window dumped to chat and the recorder";
            }
            case "ack" -> { AlarmManager.get(world).clear("s7log:" + pos.toLong()); return "§7Trigger alarm acknowledged"; }
            default -> { return null; }
        }
    }

    @Override public NBTTagCompound getUpdateTag() { NBTTagCompound t = super.getUpdateTag(); t.removeTag("buf"); return t; }   // the buffer stays on the server

    @Override
    protected void save7(NBTTagCompound t) {
        t.setByteArray("buf", buf);
        t.setLong("n", n);
        t.setLong("trigN", trigN);
        t.setLong("view", view);
    }

    @Override
    protected void load7(NBTTagCompound t) {
        if (t.hasKey("buf")) { byte[] b = t.getByteArray("buf"); if (b.length == BUF * CH) buf = b; }
        if (t.hasKey("n")) { n = t.getLong("n"); trigN = t.getLong("trigN"); view = t.getLong("view"); }
    }
}
