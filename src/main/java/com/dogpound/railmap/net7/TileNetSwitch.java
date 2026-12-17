package com.dogpound.railmap.net7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.api.Audit;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.safety.IPickable;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.Locale;

/**
 * Network Switch Console (batch 7 #82): the railway's managed Ethernet access switch and its local console. 24 access
 * ports and two fibre uplinks (U1, U2). Patch cabinets land field devices on its ports; each port has a VLAN, a rate
 * policer, port security, and can be shut. The uplinks either bundle (LACP: both carry traffic, capacity adds), or run
 * spanning tree (one forwards, the other blocks; if the root uplink fails classic STP takes Net7Config.stpSeconds to
 * move to the other - every device is cut meanwhile; RSTP takes 2 s). Both uplinks seated with STP OFF and no LACP is
 * a loop: a broadcast storm takes the whole switch down. Demand over the uplink capacity congests it (QoS ON drops
 * video first, so SCADA and the radio backhaul survive). Changes go to the RUNNING config (CONFIG key = enable mode);
 * WRITE saves the STARTUP config; RELOAD reboots (20 s, all ports down) back to the startup config. Every change is
 * written to the audit log, which the SOC console watches.
 */
public class TileNetSwitch extends P7Tile implements IPickable {
    public static final int N = 24;
    static final int[] VLANS = {10, 20, 30, 99, 1};
    static final double[] RATE = {0, 10, 2, 0.5};
    static final String[] RATE_TXT = {"NONE", "10M", "2M", "0.5M"};
    static final double[] UPLINK = {1000, 10000, 100};

    final boolean[] en = new boolean[N], psec = new boolean[N], sEn = new boolean[N], sPsec = new boolean[N], errDis = new boolean[N], rogue = new boolean[N];
    final int[] vlan = new int[N], rate = new int[N], sVlan = new int[N], sRate = new int[N];
    boolean unsaved;
    long rebootUntil, convUntil;
    int root, sel;
    // live (not saved): what is attached, the computed state
    final Net7.Dev[] att = new Net7.Dev[N];
    final long[] attPos = new long[N], attUntil = new long[N];
    final String[] attName = new String[N], why = new String[N];
    boolean storm, fwd;
    double cap, demand;
    String upWhy = "";

    public TileNetSwitch() {
        super(new Supply(Elec.Level.AC120, Elec.Level.AC240));
        for (int i = 0; i < N; i++) { en[i] = sEn[i] = true; vlan[i] = sVlan[i] = defVlan(i); }
    }

    /** factory VLAN plan, matching the patch cabinet's label: 1-4 SCADA, 5-8 VIDEO, 9-12 GSM-R, again for 13-24 */
    static int defVlan(int i) { return new int[]{10, 20, 30}[(i % 12) / 4]; }

    @Override public String pickName() { return "Network switch console"; }
    @Override public String wiredName() { return "Network switch " + pos.getX() + "," + pos.getZ(); }
    @Override public int wiredLamp() { return !alive() ? 3 : storm || !fwd ? 3 : downCount() > 0 || unsaved ? 2 : 1; }
    @Override public String gearState() {
        return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : ctrl() != null ? "CONTROLLER LOST: " + ctrl() : rebooting() ? "RELOADING" : storm ? "BROADCAST STORM"
                : String.format(Locale.ROOT, "%d/%d ports up · uplink %s · %.0f of %.0f Mbps%s", upCount(), attCount(), upWhy, demand, cap, unsaved ? " · UNSAVED CONFIG" : "");
    }

    String ctrl() { return world == null ? null : Net7.ctrlDown(world, pos); }
    boolean rebooting() { return world != null && world.getTotalWorldTime() < rebootUntil; }
    boolean alive() { return live() && !rebooting() && ctrl() == null; }
    boolean cfgKey() { return ctl.get("k_cfg") == 1; }
    int stpMode() { return Math.floorMod(ctl.get("s_stp"), 3); }      // 0 RSTP, 1 STP, 2 OFF
    boolean lag() { return ctl.get("s_lag") == 1; }
    boolean qos() { return ctl.get("s_qos") == 0; }
    boolean u1() { return ctl.get("s_u1") == 0; }
    boolean u2() { return ctl.get("s_u2") == 0; }
    double upSpeed() { return UPLINK[Math.floorMod(ctl.get("s_upspd"), 3)]; }
    boolean attached(int i) { return att[i] != null && world != null && attUntil[i] >= world.getTotalWorldTime(); }
    int attCount() { int n = 0; for (int i = 0; i < N; i++) if (attached(i)) n++; return n; }
    int upCount() { int n = 0; for (int i = 0; i < N; i++) if (attached(i) && why[i] == null) n++; return n; }
    int downCount() { return attCount() - upCount(); }

    // ---- API for the patch cabinets and the SOC console ---------------------------------------------------------------
    /** a patch cabinet lands a device on port (0-based) - refreshed every second */
    public void attach(int port, Net7.Dev d, long devPos, String name) {
        if (port < 0 || port >= N) return;
        att[port] = d; attPos[port] = devPos; attName[port] = name; attUntil[port] = world.getTotalWorldTime() + 50;
    }
    /** null = the port forwards the device's traffic; else why not */
    public String portWhy(int port) { return port < 0 || port >= N ? "no such port" : why[port]; }
    public int portVlan(int port) { return port < 0 || port >= N ? 0 : vlan[port]; }
    public boolean isRogue(int port) { return port >= 0 && port < N && rogue[port]; }

    /** SOC drill: an unknown laptop plugged into a free port; -1 = no free port */
    public int plantRogue() {
        for (int i = N - 1; i >= 0; i--) if (!attached(i) && !rogue[i] && en[i]) {
            rogue[i] = true;
            event("UNKNOWN MAC 00:1A:2B:" + String.format(Locale.ROOT, "%02X", i) + ":7E:11 learned on P" + (i + 1));
            return i;
        }
        return -1;
    }

    /** SOC isolation: shut a port (running config) */
    public String shut(int i, String who) {
        if (i < 0 || i >= N) return "§cNo such port";
        boolean was = en[i];
        en[i] = false; rogue[i] = false; unsaved = true;
        audit(who, "P" + (i + 1), "shutdown", was ? "up" : "shut", "shut");
        event("P" + (i + 1) + " SHUT by " + who);
        controlsChanged();
        return "§aP" + (i + 1) + " shut down";
    }

    void audit(String who, String target, String action, String before, String after) {
        Audit.log(world, Audit.Src.PANEL, who, pos, "switch " + pos.getX() + "," + pos.getZ() + " " + target, action, before, after, "ok");
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 3) return;
        long now = world.getTotalWorldTime();
        double draw = mainsTick(alive() ? 180 + 4 * attCount() : live() ? 60 : 0);
        boolean alive = alive() && draw > 0.5;
        boolean a = u1(), b = u2();
        double spd = upSpeed();
        storm = false;
        if (!alive) { fwd = false; cap = 0; upWhy = !powered() ? "no 12 V" : !live() ? "no supply" : ctrl() != null ? "controller lost" : "reloading"; }
        else if (lag()) {
            int n = (a ? 1 : 0) + (b ? 1 : 0);
            cap = n * spd; fwd = n > 0; root = n > 0 ? (a ? 1 : 2) : 0;
            upWhy = n == 2 ? "LACP 2 links" : n == 1 ? "LACP 1 link (degraded)" : "LACP no links";
        } else if (a && b && stpMode() == 2) {
            storm = true; fwd = false; cap = 0; upWhy = "LOOP U1+U2, no STP";
        } else {
            int want = a ? 1 : b ? 2 : 0;
            if (want != root) {
                if (root != 0 && want != 0 && stpMode() != 2) {
                    convUntil = now + (stpMode() == 1 ? Net7Config.stpSeconds : 2) * 20L;
                    event((stpMode() == 1 ? "STP" : "RSTP") + " TOPOLOGY CHANGE: root port U" + root + " -> U" + want);
                } else if (want == 0) event("ALL UPLINKS DOWN");
                root = want;
            }
            fwd = root != 0 && now >= convUntil;
            cap = root != 0 ? spd : 0;
            upWhy = root == 0 ? "NO UPLINK" : now < convUntil ? String.format(Locale.ROOT, "U%d %s %ds", root, stpMode() == 1 ? "LISTENING/LEARNING" : "SYNC", (convUntil - now) / 20 + 1) : "U" + root + " root" + (a && b ? ", U" + (3 - root) + " blocking" : "");
        }
        // port security: a rogue device on a secured port err-disables it
        for (int i = 0; i < N; i++) if (rogue[i] && psec[i] && en[i] && !errDis[i]) {
            errDis[i] = true;
            trip("psec" + i, AlarmManager.Cat.WIRED, AlarmManager.Sev.MINOR, "SWITCH " + at() + " P" + (i + 1) + " PORT SECURITY VIOLATION - err-disabled");
            Net7Soc.post(world, 2, "PORT-SECURITY", pos.toLong(), i, "Port security violation on " + wiredName() + " P" + (i + 1) + " (unknown MAC) - port err-disabled");
        }
        // per port, then congestion
        demand = 0;
        for (int i = 0; i < N; i++) {
            String w;
            if (!alive) w = "switch " + upWhy;
            else if (storm) w = "BROADCAST STORM - loop on U1+U2";
            else if (!en[i]) w = "port P" + (i + 1) + " admin SHUT";
            else if (errDis[i]) w = "port P" + (i + 1) + " err-disabled (port security)";
            else if (!fwd) w = root == 0 ? "switch has no uplink" : "spanning tree reconverging";
            else if (attached(i) && vlan[i] != att[i].vlan) w = "wrong VLAN on P" + (i + 1) + " (" + vlan[i] + " " + Net7.vlanName(vlan[i]) + ", needs " + att[i].vlan + " " + att[i].svc + ")";
            else if (attached(i) && rate[i] > 0 && RATE[rate[i]] < att[i].mbps) w = String.format(Locale.ROOT, "policed on P%d at %s (needs %.1f Mbps)", i + 1, RATE_TXT[rate[i]], att[i].mbps);
            else w = null;
            why[i] = w;
            if (w == null && attached(i)) demand += att[i].mbps;
            if (alive && en[i] && !errDis[i] && rogue[i]) demand += 50;
        }
        if (alive && fwd && demand > cap * 0.95) {
            double d = demand;
            if (qos()) for (int i = 0; i < N && d > cap * 0.95; i++) if (why[i] == null && attached(i) && att[i] == Net7.Dev.CCTV) { why[i] = "uplink congested - QoS dropped video"; d -= att[i].mbps; }
            if (d > cap * 0.95) for (int i = 0; i < N; i++) if (why[i] == null && attached(i)) why[i] = String.format(Locale.ROOT, "uplink congested %.0f/%.0f Mbps", demand, cap);
        }
        standing("storm", storm, AlarmManager.Cat.WIRED, AlarmManager.Sev.CRITICAL, "SWITCH " + at() + " BROADCAST STORM - loop on U1+U2 with STP off");
        standing("noup", alive && root == 0 && !lag(), AlarmManager.Cat.WIRED, AlarmManager.Sev.MAJOR, "SWITCH " + at() + " ALL UPLINKS DOWN");
        standing("cong", alive && fwd && demand > cap * 0.95, AlarmManager.Cat.WIRED, AlarmManager.Sev.MINOR, "SWITCH " + at() + String.format(Locale.ROOT, " UPLINK CONGESTED %.0f/%.0f Mbps", demand, cap));
        standing("down", alive && downCount() > 0 && !storm, AlarmManager.Cat.WIRED, AlarmManager.Sev.MINOR, "SWITCH " + at() + " " + downCount() + " DEVICE PORT(S) NOT FORWARDING");
        lamps(alive, now);
    }

    void lamps(boolean alive, long now) {
        boolean on = powered();
        for (int i = 0; i < N; i++) {
            put("p" + (i + 1), on && alive && attached(i) && why[i] == null);
            put("a" + (i + 1), on && alive && (errDis[i] || rogue[i] && en[i] || attached(i) && why[i] != null));
        }
        put("pwr", on); put("sup", on && mains.ok); put("sys", on && alive); put("storm", on && storm);
        put("u1", on && alive && u1()); put("u2", on && alive && u2());
        put("u1b", on && alive && !lag() && u1() && u2() && root != 1 && !storm); put("u2b", on && alive && !lag() && u1() && u2() && root != 2 && !storm);
        put("stp", on && alive && now < convUntil); put("lagl", on && alive && lag()); put("cfg", on && unsaved); put("ena", on && cfgKey());
        double util = cap > 0 ? Math.min(150, demand / cap * 100) : 0;
        put("g_util", (int) Math.round(util));
        put("g_cpu", !alive ? 0 : storm ? 100 : (int) Math.round(6 + attCount() * 0.8 + (now < convUntil ? 30 : 0)));
        text("d_port", !alive ? "" : String.format(Locale.ROOT, "P%02d %s VL%d %s%s", sel + 1, !en[sel] ? "SHUT" : errDis[sel] ? "ERRDIS" : attached(sel) && why[sel] == null ? "UP" : attached(sel) ? "DOWN" : "NOLINK",
                vlan[sel], RATE_TXT[rate[sel]], psec[sel] ? " PSEC" : ""));
        text("d_dev", !alive ? "" : attached(sel) ? (att[sel].svc + " " + Net7.where(attPos[sel])) : rogue[sel] ? "UNKNOWN MAC" : "NO DEVICE");
        text("d_up", !on ? "" : upWhy.toUpperCase(Locale.ROOT).replace(",", ""));
        text("d_bw", !alive ? "" : String.format(Locale.ROOT, "%.0f/%.0f MBPS", demand, cap));
    }

    String needCfg(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (rebooting()) return "§eSwitch is reloading";
        if (!cfgKey()) return "§eTurn the CONFIG key (enable mode) to change the configuration";
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        String who = who(p);
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "pprev": sel = Math.floorMod(sel - 1, N); return "§7Port P" + (sel + 1);
            case "pnext": sel = Math.floorMod(sel + 1, N); return "§7Port P" + (sel + 1);
            case "shut": { String l = needCfg(p); if (l != null) return l; return shut(sel, who); }
            case "noshut": {
                String l = needCfg(p); if (l != null) return l;
                boolean was = en[sel], wasErr = errDis[sel];
                en[sel] = true; errDis[sel] = false; unsaved = true;
                audit(who, "P" + (sel + 1), "no shutdown", was ? (wasErr ? "err-disabled" : "up") : "shut", "up");
                event("P" + (sel + 1) + " NO SHUT by " + who);
                return "§aP" + (sel + 1) + " enabled" + (rogue[sel] && psec[sel] ? " §c(the unknown device is still there - it will err-disable again)" : "");
            }
            case "vlan": {
                String l = needCfg(p); if (l != null) return l;
                int k = 0; for (int i = 0; i < VLANS.length; i++) if (VLANS[i] == vlan[sel]) k = i;
                int was = vlan[sel];
                vlan[sel] = VLANS[(k + 1) % VLANS.length]; unsaved = true;
                audit(who, "P" + (sel + 1), "switchport access vlan", "" + was, "" + vlan[sel]);
                return "§eP" + (sel + 1) + " VLAN " + vlan[sel] + " " + Net7.vlanName(vlan[sel]);
            }
            case "rate": {
                String l = needCfg(p); if (l != null) return l;
                String was = RATE_TXT[rate[sel]];
                rate[sel] = (rate[sel] + 1) % RATE.length; unsaved = true;
                audit(who, "P" + (sel + 1), "rate-limit", was, RATE_TXT[rate[sel]]);
                return "§eP" + (sel + 1) + " policer " + RATE_TXT[rate[sel]];
            }
            case "psec": {
                String l = needCfg(p); if (l != null) return l;
                psec[sel] = !psec[sel]; unsaved = true;
                audit(who, "P" + (sel + 1), "port-security", psec[sel] ? "off" : "on", psec[sel] ? "on" : "off");
                return "§eP" + (sel + 1) + " port security " + (psec[sel] ? "ON (sticky MAC)" : "OFF");
            }
            case "clrerr": {
                String l = needCfg(p); if (l != null) return l;
                int n = 0; for (int i = 0; i < N; i++) if (errDis[i]) { errDis[i] = false; n++; }
                if (n > 0) { audit(who, "all ports", "errdisable recovery", n + " ports", "cleared"); event("ERR-DISABLE CLEARED on " + n + " port(s) by " + who); }
                return n == 0 ? "§7No err-disabled ports" : "§a" + n + " port(s) recovered";
            }
            case "write": {
                String l = needCfg(p); if (l != null) return l;
                System.arraycopy(en, 0, sEn, 0, N); System.arraycopy(psec, 0, sPsec, 0, N); System.arraycopy(vlan, 0, sVlan, 0, N); System.arraycopy(rate, 0, sRate, 0, N);
                unsaved = false;
                audit(who, "config", "write memory", "running", "startup");
                event("CONFIG SAVED (write memory) by " + who);
                return "§a[OK] Building configuration... startup-config saved";
            }
            case "reload": {
                String l = needCfg(p); if (l != null) return l;
                System.arraycopy(sEn, 0, en, 0, N); System.arraycopy(sPsec, 0, psec, 0, N); System.arraycopy(sVlan, 0, vlan, 0, N); System.arraycopy(sRate, 0, rate, 0, N);
                for (int i = 0; i < N; i++) errDis[i] = false;
                boolean lost = unsaved;
                unsaved = false;
                rebootUntil = world.getTotalWorldTime() + 20 * 20;
                audit(who, "switch", "reload", lost ? "unsaved changes" : "saved", "startup-config");
                event("RELOAD by " + who + (lost ? " - UNSAVED CHANGES LOST" : ""));
                PackSounds.play(world, pos, "grid.relay_clunk", 0.7f, 1.3f);
                return "§eReloading (20 s, every port down)" + (lost ? " §c- unsaved changes discarded" : "");
            }
            case "s_stp": case "s_lag": case "s_u1": case "s_u2": case "s_upspd": case "s_qos": {
                if (!id.equals("s_u1") && !id.equals("s_u2")) { String l = needCfg(p); if (l != null) return l; }
                int was = ctl.get(id);
                audit(who, id.substring(2).toUpperCase(Locale.ROOT), id.equals("s_u1") || id.equals("s_u2") ? "SFP " + (was == 0 ? "pulled" : "seated") : "set", "" + was, "" + (was + 1));
                event(id.substring(2).toUpperCase(Locale.ROOT) + " changed by " + who);
                if (!id.equals("s_u1") && !id.equals("s_u2")) unsaved = true;
                return null;    // the selector turns
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Network Switch Console " + at(), !powered() ? "§cNO 12 V" : !alive() ? "§c" + upWhy.toUpperCase(Locale.ROOT) : storm ? "§cSTORM" : unsaved ? "§6UNSAVED" : "§aOK",
                page, "PORTS 1-12", "PORTS 13-24", "UPLINKS", "VLANS", "LOG");
        switch (page) {
            case 0, 1 -> {
                for (int i = page * 12; i < page * 12 + 12; i++) {
                    String st = !en[i] ? "§8SHUT  " : errDis[i] ? "§cERRDIS" : attached(i) ? (why[i] == null ? "§aUP    " : "§cDOWN  ") : rogue[i] ? "§dROGUE " : "§7------";
                    s.line(String.format(Locale.ROOT, "%sP%02d %s §fVL%-3d %-5s %s §7%s", i == sel ? "§e>" : " ", i + 1, st, vlan[i], RATE_TXT[rate[i]], psec[i] ? "§bPS" : "  ",
                            attached(i) ? att[i].label + " " + Net7.where(attPos[i]) + (why[i] == null ? String.format(Locale.ROOT, " %.1f Mbps", att[i].mbps) : " §c" + why[i]) : rogue[i] ? "§dunknown MAC (not ours)" : ""));
                }
                s.button("pprev", "< PORT", Scr.GREY).button("pnext", "PORT >", Scr.GREY).button("shut", "SHUT", Scr.RED).button("noshut", "NO SHUT", Scr.GREEN);
                s.button("vlan", "VLAN", Scr.BLUE).button("rate", "POLICER", Scr.AMBER).button("psec", "PORT SEC", Scr.BLUE).button("write", "WRITE MEM", Scr.GREEN);
            }
            case 2 -> {
                s.bar("UPLINK LOAD", demand, Math.max(1, cap), demand > cap * 0.95 ? 0xC03020 : 0x30A050, String.format(Locale.ROOT, "%.1f of %.0f Mbps", demand, cap));
                s.line("§7Mode: §f" + (lag() ? "LACP bundle (active-active)" : new String[]{"RSTP 802.1w", "STP 802.1D", "NO SPANNING TREE"}[stpMode()]) + "  §7uplink optics: §f" + (int) upSpeed() + " Mbps each  §7QoS: §f" + (qos() ? "ON (SCADA > GSM-R > video)" : "OFF"));
                s.line("§7U1 SFP: " + (u1() ? "§aseated" : "§cPULLED") + "  §7U2 SFP: " + (u2() ? "§aseated" : "§cPULLED") + "  §7state: §f" + upWhy);
                if (storm) s.line("§c§lBROADCAST STORM: §cboth uplinks forward with no loop protection - frames circle forever. Pull one SFP, or turn STP / LACP on.");
                if (rebooting()) s.line(String.format(Locale.ROOT, "§eReloading: %d s", (rebootUntil - world.getTotalWorldTime()) / 20 + 1));
                if (ctrl() != null) s.line("§cSupervisor lost: " + ctrl());
                s.line("§7Running config: " + (unsaved ? "§6CHANGED - not saved (a reload or power cut loses it)" : "§asame as startup-config"));
                s.line("§7Devices: §f" + attCount() + " §7attached, §a" + upCount() + " §7forwarding, §c" + downCount() + " §7down");
                s.button("clrerr", "CLR ERRDIS", Scr.AMBER).button("write", "WRITE MEM", Scr.GREEN).button("reload", "RELOAD", Scr.RED);
            }
            case 3 -> {
                for (int v : VLANS) {
                    int n = 0, up = 0; double mb = 0;
                    StringBuilder ports = new StringBuilder();
                    for (int i = 0; i < N; i++) if (vlan[i] == v) { n++; ports.append(' ').append(i + 1); if (attached(i) && why[i] == null) { up++; mb += att[i].mbps; } }
                    s.line(String.format(Locale.ROOT, "§fVLAN %-3d §b%-7s §7%2d ports, §a%d up§7, %.1f Mbps §8%s", v, Net7.vlanName(v), n, up, mb, ports));
                }
                s.line("§7Devices must sit in their service VLAN: Field RTU 10 SCADA, CCTV 20 VIDEO, radio mast 30 GSM-R. 99 MGMT and 1 DEFAULT carry nothing of ours.");
            }
            default -> logPage(s);
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        int[] f = new int[N];
        for (int i = 0; i < N; i++) f[i] = (en[i] ? 1 : 0) | (psec[i] ? 2 : 0) | (sEn[i] ? 4 : 0) | (sPsec[i] ? 8 : 0) | (errDis[i] ? 16 : 0) | (rogue[i] ? 32 : 0);
        t.setIntArray("nsFlags", f); t.setIntArray("nsVlan", vlan); t.setIntArray("nsRate", rate); t.setIntArray("nsSVlan", sVlan); t.setIntArray("nsSRate", sRate);
        t.setBoolean("nsUnsaved", unsaved); t.setLong("nsReboot", rebootUntil); t.setInteger("nsSel", sel);
    }
    @Override protected void restore(NBTTagCompound t) {
        if (!t.hasKey("nsFlags")) return;
        int[] f = t.getIntArray("nsFlags");
        int[] v = t.getIntArray("nsVlan"), r = t.getIntArray("nsRate"), sv = t.getIntArray("nsSVlan"), sr = t.getIntArray("nsSRate");
        for (int i = 0; i < N && i < f.length; i++) {
            en[i] = (f[i] & 1) != 0; psec[i] = (f[i] & 2) != 0; sEn[i] = (f[i] & 4) != 0; sPsec[i] = (f[i] & 8) != 0; errDis[i] = (f[i] & 16) != 0; rogue[i] = (f[i] & 32) != 0;
            if (i < v.length) vlan[i] = v[i]; if (i < r.length) rate[i] = Math.floorMod(r[i], RATE.length); if (i < sv.length) sVlan[i] = sv[i]; if (i < sr.length) sRate[i] = Math.floorMod(sr[i], RATE.length);
        }
        unsaved = t.getBoolean("nsUnsaved"); rebootUntil = t.getLong("nsReboot"); sel = Math.floorMod(t.getInteger("nsSel"), N);
    }

}
