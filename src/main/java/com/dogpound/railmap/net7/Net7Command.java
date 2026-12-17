package com.dogpound.railmap.net7;

import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.safety.TileRadioMast;
import net.minecraft.command.ICommandSender;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 G commands (list = every one loaded with its state; selftest = the maths and the tables):
 * /irextras patchcab   [list|discover|selftest]     discover = DISCOVER on every loaded cabinet
 * /irextras netswitch  [list|selftest]
 * /irextras spectrum   [list|plan|selftest]         plan = every mast's GSM-R channel
 * /irextras changeover [list|selftest]
 * /irextras soc        [list|drill|selftest]        drill = a simulated attack on every loaded SOC console
 * /irextras net7 selftest                           all five
 */
public final class Net7Command {
    private Net7Command() {}

    static final List<String> NAMES = Arrays.asList("patchcab", "netswitch", "spectrum", "changeover", "soc", "net7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            if (c.equals("net7")) { for (String n : NAMES) if (!n.equals("net7")) run(w, s, n, "selftest"); return true; }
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
            case "patchcab" -> {
                if (st) pass(s, "Fibre patch cabinet", patchTest());
                else if (sub.equals("discover")) for (TilePatchCabinet t : tiles(w, TilePatchCabinet.class)) say(s, "§7" + t.getPos() + ": " + t.discover("console"));
                else list(w, s, TilePatchCabinet.class, "Fibre patch cabinets");
            }
            case "netswitch" -> { if (st) pass(s, "Network switch", switchTest()); else list(w, s, TileNetSwitch.class, "Network switch consoles"); }
            case "spectrum" -> {
                if (st) pass(s, "Spectrum analyzer", spectrumTest());
                else if (sub.equals("plan")) for (TileRadioMast m : com.dogpound.railmap.safety.SafetyTicker.radioMasts(w))
                    say(s, String.format(Locale.ROOT, "§f%s §7%s ARFCN %d %.1f MHz%s", m.cell(), Net7.where(m.getPos().toLong()), Net7.channel(w, m), Net7.mhz(Net7.channel(w, m)), Net7Data.get(w).freq.containsKey(m.getPos().toLong()) ? " (retuned)" : " (auto)"));
                else list(w, s, TileSpectrum.class, "Spectrum analyzers");
            }
            case "changeover" -> { if (st) pass(s, "Changeover panel", changeoverTest()); else list(w, s, TileChangeover.class, "Changeover panels"); }
            default -> {
                if (st) pass(s, "SOC console", socTest());
                else if (sub.equals("drill")) for (TileSoc t : tiles(w, TileSoc.class)) say(s, "§6" + t.getPos() + ": drill " + t.attack(w.rand.nextInt(4), "command"));
                else list(w, s, TileSoc.class, "SOC consoles");
            }
        }
    }

    // ---- self-tests ---------------------------------------------------------------------------------------------------
    static List<String> patchTest() {
        List<String> bad = new ArrayList<>();
        double clean = TilePatchCabinet.TX - (1.0 * 0.4 + TilePatchCabinet.SPLICES + TilePatchCabinet.BULKHEAD + TilePatchCabinet.CLEAN);
        double dirty = TilePatchCabinet.TX - (1.0 * 0.4 + TilePatchCabinet.SPLICES + TilePatchCabinet.BULKHEAD + TilePatchCabinet.DIRTY);
        if (clean < TilePatchCabinet.MARGINAL) bad.add(String.format(Locale.ROOT, "a clean 1 km link reads %.1f dBm (marginal)", clean));
        if (dirty >= TilePatchCabinet.SENS) bad.add(String.format(Locale.ROOT, "a dirty connector still gives %.1f dBm (no LOS)", dirty));
        for (Net7.Dev d : Net7.Dev.values()) {
            int n = 0;
            for (int e = 0; e < TilePatchCabinet.F; e++) if (TilePatchCabinet.planVlan(e) == d.vlan) n++;
            if (n != 4) bad.add("door plan has " + n + " " + d.svc + " ports (4)");
        }
        for (int i = 0; i < TileNetSwitch.N; i++) if (TileNetSwitch.defVlan(i) != TilePatchCabinet.planVlan(i % 12)) { bad.add("switch factory VLAN of P" + (i + 1) + " differs from the cabinet door plan"); break; }
        return bad;
    }

    static List<String> switchTest() {
        List<String> bad = new ArrayList<>();
        if (TileNetSwitch.RATE.length != TileNetSwitch.RATE_TXT.length) bad.add("policer tables differ");
        if (!(TileNetSwitch.RATE[2] < Net7.Dev.CCTV.mbps)) bad.add("a 2M policer does not starve a camera");
        if (!(TileNetSwitch.RATE[3] >= Net7.Dev.RTU.mbps)) bad.add("a 0.5M policer starves an RTU");
        // 17 cameras saturate a 100 Mbps uplink, not a 1 Gbps one
        double d = 17 * Net7.Dev.CCTV.mbps;
        if (d <= TileNetSwitch.UPLINK[2] * 0.95 || d > TileNetSwitch.UPLINK[0] * 0.95) bad.add("uplink congestion thresholds");
        boolean seen10 = false, seen20 = false, seen30 = false;
        for (int v : TileNetSwitch.VLANS) { seen10 |= v == 10; seen20 |= v == 20; seen30 |= v == 30; }
        if (!seen10 || !seen20 || !seen30) bad.add("the VLAN button cannot reach every service VLAN");
        if (Net7Config.stpSeconds < 2) bad.add("STP reconvergence faster than RSTP");
        return bad;
    }

    static List<String> spectrumTest() {
        List<String> bad = new ArrayList<>();
        if (Math.abs(Net7.mhz(Net7.ARFCN_LO) - 921.2) > 1e-6 || Math.abs(Net7.mhz(Net7.ARFCN_HI) - 925.0) > 1e-6) bad.add("ARFCN 955-974 is not 921.2-925.0 MHz");
        double nf = Net7.noiseFloor(null, 30e3, 24);
        if (Math.abs(nf - (-105.2)) > 0.2) bad.add(String.format(Locale.ROOT, "kTB+NF at 30 kHz / 24 dB = %.1f dBm (-105.2)", nf));
        if (Net7.noiseFloor(null, 3e3, 24) >= nf) bad.add("narrower RBW does not lower the floor");
        double on = TileSpectrum.shown(-60, 0, 200e3), adj = TileSpectrum.shown(-60, 0.2, 200e3);
        if (Math.abs(on + 60) > 0.01 || on - adj < 35 || on - adj > 45) bad.add(String.format(Locale.ROOT, "adjacent channel rejection %.0f dB (35-45)", on - adj));
        if (Math.abs(TileSpectrum.sum(-60, -60) + 56.99) > 0.05) bad.add("power sum of two equal carriers is not +3 dB");
        List<TileSpectrum.Rx> h = new ArrayList<>();
        h.add(rx(960, -80)); h.add(rx(960, -84)); h.add(rx(961, -70));
        if (TileSpectrum.clashes(h, -110, null).isEmpty()) bad.add("4 dB C/I on one channel not flagged");
        h.set(1, rx(960, -95));
        if (!TileSpectrum.clashes(h, -110, null).isEmpty()) bad.add("15 dB C/I flagged as interference");
        return bad;
    }

    static TileSpectrum.Rx rx(int ch, double dbm) {
        TileSpectrum.Rx r = new TileSpectrum.Rx();
        r.m = new TileRadioMast(); r.ch = ch; r.mhz = Net7.mhz(ch); r.dbm = dbm;
        return r;
    }

    static List<String> changeoverTest() {
        List<String> bad = new ArrayList<>();
        if (!TileChangeover.bumpless(false, 1.0)) bad.add("a synced hot standby does not change over bumplessly");
        if (TileChangeover.bumpless(false, 0.6)) bad.add("a 60 % synced standby changes over bumplessly");
        if (!TileChangeover.bumpless(true, 0)) bad.add("active-active survivor bumps");
        if (TileChangeover.FAULT.length != 3) bad.add("fault table");
        return bad;
    }

    static List<String> socTest() {
        List<String> bad = new ArrayList<>();
        List<TileSoc.Inc> l = new ArrayList<>();
        TileSoc.Inc i = new TileSoc.Inc(); i.sev = 4; l.add(i);
        if (TileSoc.threat(l) != 40) bad.add("one new critical incident = " + TileSoc.threat(l) + " threat (40)");
        i.damaged = true;
        if (TileSoc.threat(l) != 60) bad.add("damage does not add 20");
        i.status = TileSoc.CONTAINED;
        if (TileSoc.threat(l) != 0) bad.add("a contained incident still counts");
        for (int k = 0; k < 5; k++) { TileSoc.Inc x = new TileSoc.Inc(); x.sev = 4; l.add(x); }
        if (TileSoc.threat(l) != 100) bad.add("threat not capped at 100");
        if (TileSoc.SEV.length != 5 || TileSoc.ST.length != 5) bad.add("tables");
        return bad;
    }
}
