package com.dogpound.railmap.net7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.api.Audit;
import com.dogpound.railmap.cctv.TileCamera;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.wire.Comms;
import com.dogpound.railmap.wire.TileRtu;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Cybersecurity Operations Console (batch 7 #90): the railway SOC desk. It watches three real feeds - the server's
 * AUDIT LOG (every refused action is an unauthorised attempt; three by one account inside 5 minutes is a credential
 * attack), the network gear's security events (switch port-security violations, unknown MACs, comms-cabinet doors
 * opened) and its own simulated threat scenarios (DRILL with the TRAINING key, or on their own when
 * Net7Config.cyberAttacks is on): a brute-force login burst, a compromised Field RTU sending unauthorised commands, a
 * rogue laptop on a switch port, a CCTV camera beaconing to the internet - always against REAL devices on this railway.
 * <p>
 * The analyst (SOC key) works the incident queue: ACK, ISOLATE (a device's fibre and radio are really cut - an
 * isolated RTU's gear goes STALE; a rogue port is shut on its switch; an attacking IP is blocked), LOCK ACCOUNT,
 * REIMAGE (60 s, only once isolated), RESTORE, RESOLVE. A compromised device left connected past
 * Net7Config.graceSeconds is damaged for real: an RTU's controller is wiped (CPU FAILED), a camera is hijacked (video
 * lost) - until it is reimaged. EMERGENCY ISOLATE isolates every compromised device at once.
 */
public class TileSoc extends P7Tile {
    static final String[] SEV = {"INFO", "LOW", "MED", "HIGH", "CRIT"};
    static final String[] ST = {"NEW", "ACK", "CONTAINED", "CLEANED", "RESOLVED"};
    static final int NEW = 0, ACK = 1, CONTAINED = 2, CLEANED = 3, RESOLVED = 4;

    static final class Inc {
        int id, sev, status, port = -1;
        String type = "", text = "", user = "";
        long dev, sw, created, deadline, reimageUntil;
        boolean compromised, damaged, isolated;
    }

    final List<Inc> incs = new ArrayList<>();
    final Set<String> locked = new LinkedHashSet<>();
    final Map<String, Deque<Long>> refusals = new HashMap<>();
    int nextId = 1, sel, lastAuditVer = -1;
    long lastSeq, nextAttack;
    int auditSeen, feedSeen;

    public TileSoc() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "SOC console " + pos.getX() + "," + pos.getZ(); }
    @Override public int wiredLamp() { return !live() ? 3 : open(3) > 0 ? 2 : 1; }
    @Override public String gearState() {
        return !powered() ? "dark - no 12 V (the railway is unmonitored)" : !live() ? "no supply: " + mains.what
                : String.format(Locale.ROOT, "threat %d · %d open incident(s), %d high · %d isolated", threat(), open(0), open(3), isolatedCount());
    }

    boolean soc() { return ctl.get("k_soc") == 1; }
    boolean training() { return ctl.get("k_train") == 1; }
    int open(int minSev) { int n = 0; for (Inc i : incs) if (i.status < RESOLVED && i.sev >= minSev) n++; return n; }
    int isolatedCount() { int n = 0; for (Inc i : incs) if (i.isolated) n++; return n; }
    int threat() { return threat(incs); }
    /** the threat gauge: uncontained incidents weighted by severity (+20 where the attacker already did damage), max 100 */
    static int threat(List<Inc> l) { int t = 0; for (Inc i : l) if (i.status < CONTAINED) t += new int[]{1, 4, 10, 25, 40}[i.sev] + (i.damaged ? 20 : 0); return Math.min(100, t); }
    Inc selInc() { List<Inc> l = visible(); return l.isEmpty() ? null : l.get(Math.floorMod(sel, l.size())); }
    List<Inc> visible() { List<Inc> l = new ArrayList<>(); for (Inc i : incs) if (i.status < RESOLVED) l.add(i); for (Inc i : incs) if (i.status == RESOLVED) l.add(i); return l; }

    Inc raise(int sev, String type, String text, long dev) {
        Inc i = new Inc();
        i.id = nextId++; i.sev = sev; i.type = type; i.text = text; i.dev = dev; i.created = world.getTotalWorldTime();
        incs.add(0, i);
        while (incs.size() > 40) incs.remove(incs.size() - 1);
        event("INC #" + i.id + " " + SEV[sev] + " " + type + ": " + text);
        if (sev >= 3) {
            AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":inc" + i.id, AlarmManager.Cat.CONSOLE, sev >= 4 ? AlarmManager.Sev.CRITICAL : AlarmManager.Sev.MAJOR, "SOC INCIDENT #" + i.id + " " + type + ": " + text, pos, false);
            PackSounds.play(world, pos, "alarm.recorder", 1f, 0.7f);
        }
        return i;
    }

    // ---- the real feeds ------------------------------------------------------------------------------------------------
    void readAudit() {
        Audit a = Audit.get(world);
        if (lastAuditVer < 0) { lastAuditVer = a.version; return; }
        int fresh = Math.min(a.entries.size(), a.version - lastAuditVer);
        lastAuditVer = a.version;
        long now = world.getTotalWorldTime();
        for (int k = fresh - 1; k >= 0; k--) {
            Audit.Entry e = a.entries.get(k);
            auditSeen++;
            if (!e.refused()) continue;
            Deque<Long> d = refusals.computeIfAbsent(e.who, x -> new ArrayDeque<>());
            d.addLast(now);
            while (!d.isEmpty() && d.peekFirst() < now - 6000) d.removeFirst();
            if (d.size() == 3) { Inc i = raise(3, "CREDENTIAL ATTACK", "3 refused actions by " + e.who + " in 5 min (last: " + e.action + " on " + e.target + ")", e.pos); i.user = e.who; }
            else if (d.size() < 3) { Inc i = raise(1, "UNAUTHORISED ATTEMPT", e.who + " refused: " + e.action + " on " + e.target + " (" + e.result + ")", e.pos); i.user = e.who; }
        }
    }

    void readFeed() {
        for (Net7Soc.Ev e : Net7Soc.since(world, lastSeq)) {
            lastSeq = Math.max(lastSeq, e.seq);
            feedSeen++;
            Inc i = raise(e.sev, e.type, e.text, e.dev);
            i.port = e.port;
            if (e.type.equals("PORT-SECURITY")) { i.status = CONTAINED; i.sw = e.dev; note("INC #" + i.id + " auto-contained by the switch (err-disable)"); }
        }
    }

    // ---- simulated scenarios against real devices -----------------------------------------------------------------------
    <T> List<T> tiles(Class<T> k) {
        List<T> l = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) if (k.isInstance(t) && !t.isInvalid()) l.add(k.cast(t));
        return l;
    }

    String attack(int kind, String why) {
        Random r = world.rand;
        long now = world.getTotalWorldTime();
        switch (kind) {
            case 1 -> {
                List<TileRtu> l = tiles(TileRtu.class);
                if (!l.isEmpty()) {
                    TileRtu t = l.get(r.nextInt(l.size()));
                    Inc i = raise(4, "COMPROMISED RTU", "Field RTU " + t.id() + " at " + Net7.where(t.getPos().toLong()) + " sending unauthorised OPEN/CLOSE commands (Modbus writes from an unknown master)", t.getPos().toLong());
                    i.compromised = true; i.deadline = now + Net7Config.graceSeconds * 20L;
                    return "RTU " + t.id();
                }
            }
            case 2 -> {
                List<TileNetSwitch> l = tiles(TileNetSwitch.class);
                if (!l.isEmpty()) {
                    TileNetSwitch s = l.get(r.nextInt(l.size()));
                    int port = s.plantRogue();
                    if (port >= 0) {
                        if (!s.psec[port]) {
                            Inc i = raise(2, "ROGUE DEVICE", "Unknown laptop on " + s.wiredName() + " P" + (port + 1) + " - ARP scanning VLAN " + s.portVlan(port), s.getPos().toLong());
                            i.sw = s.getPos().toLong(); i.port = port; i.compromised = true; i.deadline = now + Net7Config.graceSeconds * 20L;
                        }
                        return "rogue on switch P" + (port + 1);
                    }
                }
            }
            case 3 -> {
                List<TileCamera> l = tiles(TileCamera.class);
                if (!l.isEmpty()) {
                    TileCamera c = l.get(r.nextInt(l.size()));
                    Inc i = raise(3, "CAMERA BEACONING", c.wiredName() + " at " + Net7.where(c.getPos().toLong()) + " beaconing to 198.51.100." + (10 + r.nextInt(200)) + ":443 every 60 s (botnet)", c.getPos().toLong());
                    i.compromised = true; i.deadline = now + Net7Config.graceSeconds * 20L;
                    return "camera " + c.wiredName();
                }
            }
            default -> { }
        }
        String user = new String[]{"admin", "svc_scada", "operator1", "maint", "root"}[r.nextInt(5)];
        Inc i = raise(3, "BRUTE FORCE", "47 failed logins for '" + user + "' from 203.0.113." + (2 + r.nextInt(250)) + " on the remote-access gateway", 0);
        i.user = user; i.compromised = true; i.deadline = now + Net7Config.graceSeconds * 20L;
        return "brute force on " + user + (why.isEmpty() ? "" : " (" + why + ")");
    }

    void escalate(Inc i) {
        i.damaged = true;
        i.sev = 4;
        switch (i.type) {
            case "BRUTE FORCE" -> { i.text += " - ACCOUNT TAKEN OVER"; event("INC #" + i.id + " NOT CONTAINED: attacker logged in as " + i.user + " - moving to the field"); attack(1, "follow-on from #" + i.id); }
            case "ROGUE DEVICE" -> { i.text += " - LATERAL MOVEMENT"; event("INC #" + i.id + " NOT CONTAINED: attacker pivoting from the rogue laptop"); attack(3, "follow-on from #" + i.id); }
            default -> event("INC #" + i.id + " NOT CONTAINED IN TIME: " + (i.type.startsWith("COMPROMISED") ? "attacker WIPED the controller" : "attacker HIJACKED the device") + (Net7Config.attacksDamage ? "" : " (damage off in config)"));
        }
        AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":dmg" + i.id, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.CRITICAL, "CYBER ATTACK SUCCEEDED (SOC #" + i.id + "): " + i.text, i.dev == 0 ? pos : BlockPos.fromLong(i.dev), false);
        Recorder.event(world, "CYBER: attack succeeded - " + i.text);
    }

    /** hold the real effects every second: isolation cuts (fibre + radio path), damage */
    void effects() {
        long now = world.getTotalWorldTime();
        Set<String> cuts = Comms.cuts(world);
        for (Inc i : incs) {
            if (i.dev == 0 || i.sw != 0) continue;
            BlockPos b = BlockPos.fromLong(i.dev);
            String k = "soc:" + i.id;
            boolean iso = i.isolated;      // isolation lives in the switches / firewall, not in this desk: it holds without power
            Net7.setCut(world, b, k, iso ? "isolated by the SOC (incident #" + i.id + ")" : null);
            if (iso) cuts.add("B:" + i.dev); else cuts.remove("B:" + i.dev);
            boolean dmg = i.damaged && Net7Config.attacksDamage && i.status < CLEANED;
            if (i.type.equals("COMPROMISED RTU")) Net7.setCtrl(world, b, k, dmg ? "controller wiped by an attacker - REIMAGE it at the SOC (#" + i.id + ")" : null);
            else Net7.setCut(world, b, k + "d", dmg ? "device hijacked by an attacker (SOC #" + i.id + ")" : null);
            if (i.reimageUntil > 0 && now >= i.reimageUntil) { i.reimageUntil = 0; i.compromised = false; i.damaged = false; i.status = CLEANED; event("INC #" + i.id + " REIMAGED - clean firmware, keys rotated. RESTORE to reconnect"); }
            if (i.compromised && !i.isolated && i.status < CONTAINED && !i.damaged && i.deadline > 0 && now >= i.deadline) escalate(i);
        }
        for (Inc i : incs)   // brute force / rogue past the deadline
            if (i.dev == 0 || i.sw != 0) if (i.compromised && i.status < CONTAINED && !i.damaged && i.deadline > 0 && now >= i.deadline) escalate(i);
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 15) return;
        double share = mainsTick(live() ? 450 : 0);
        boolean alive = live() && share > 0.5;
        long now = world.getTotalWorldTime();
        if (alive) {
            readAudit();
            readFeed();
            if (Net7Config.cyberAttacks) {
                if (nextAttack == 0) nextAttack = now + Net7Config.attackMinutes * 1200L;
                if (now >= nextAttack) { nextAttack = now + Net7Config.attackMinutes * 1200L * (5 + world.rand.nextInt(10)) / 10; attack(world.rand.nextInt(4), "scheduled"); }
            }
        }
        effects();
        boolean on = powered();
        standing("high", alive && open(3) > 0, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MAJOR, "SOC " + at() + ": " + open(3) + " HIGH/CRITICAL INCIDENT(S) OPEN");
        standing("blind", powered() && !alive, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR, "SOC CONSOLE " + at() + " OFF LINE - security monitoring lost");
        int[] n = new int[5];
        boolean dmg = false, unack = false;
        for (Inc i : incs) if (i.status < RESOLVED) { n[i.sev]++; dmg |= i.damaged && i.status < CLEANED; unack |= i.status == NEW && i.sev >= 2; }
        put("pwr", on); put("sup", on && mains.ok); put("crit", on && n[4] > 0); put("high", on && n[3] > 0); put("med", on && n[2] > 0); put("low", on && n[1] + n[0] > 0);
        put("klax", on && unack); put("dmg", on && dmg); put("isol", on && isolatedCount() > 0); put("feed", on && alive && age % 40 < 20); put("socl", soc()); put("trainl", training());
        put("g_thr", alive ? threat() : 0);
        Inc s = selInc();
        text("d_inc", !on ? "" : s == null ? "NO INCIDENTS" : String.format(Locale.ROOT, "#%d %s %s", s.id, SEV[s.sev], s.type));
        text("d_st", !on || s == null ? "" : ST[s.status] + (s.isolated ? " ISOLATED" : "") + (s.reimageUntil > now ? " REIMAGING " + (s.reimageUntil - now) / 20 + "S" : "") + (s.compromised && s.deadline > now && s.status < CONTAINED ? " T-" + (s.deadline - now) / 20 + "S" : ""));
        text("d_thr", !on ? "" : "THREAT " + threat());
        text("d_cnt", !on ? "" : String.format(Locale.ROOT, "OPEN %d ISO %d", open(0), isolatedCount()));
    }

    String needSoc(EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (!soc()) return "§eTurn the SOC analyst key first";
        return null;
    }

    String isolate(Inc i, String who) {
        if (i.status >= CONTAINED && i.isolated) return "§7Already contained";
        switch (i.type) {
            case "ROGUE DEVICE" -> {
                if (world.getTileEntity(BlockPos.fromLong(i.sw)) instanceof TileNetSwitch s) { s.shut(i.port, "SOC " + who); i.status = CONTAINED; event("INC #" + i.id + " CONTAINED: switch port P" + (i.port + 1) + " shut by " + who); return "§aRogue port P" + (i.port + 1) + " shut"; }
                return "§cThat switch is not reachable - go and pull the cable";
            }
            case "BRUTE FORCE", "CREDENTIAL ATTACK" -> { i.status = CONTAINED; event("INC #" + i.id + " CONTAINED: source blocked at the firewall by " + who); return "§aSource address blocked at the firewall"; }
            default -> {
                if (i.dev == 0) { i.status = CONTAINED; return "§aContained"; }
                i.isolated = true; i.status = CONTAINED;
                Audit.log(world, Audit.Src.CONSOLE, who, BlockPos.fromLong(i.dev), "SOC isolate " + Net7.where(i.dev), "isolate", "connected", "isolated", "ok");
                event("INC #" + i.id + " CONTAINED: device " + Net7.where(i.dev) + " ISOLATED (fibre + radio) by " + who);
                return "§aDevice isolated - it is off the network until RESTORE";
            }
        }
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        String who = who(p);
        Inc i = selInc();
        long now = world.getTotalWorldTime();
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "iprev": sel--; return "";
            case "inext": sel++; return "";
            case "drill": {
                String l = lockedOut(p); if (l != null) return l;
                if (!training()) return "§eTRAINING key first - a drill attacks real devices (harmlessly, if you contain it in time)";
                String what = attack(world.rand.nextInt(4), "drill by " + who);
                return "§6Drill started: " + what;
            }
            case "m_kill": {
                if (ctl.get("m_kill") == 1) return null;
                String l = needSoc(p); if (l != null) return l;
                int n = 0;
                for (Inc x : incs) if (x.compromised && x.status < CONTAINED) { isolate(x, who); n++; }
                ctl.set("m_kill", 1);
                event("EMERGENCY ISOLATE by " + who + ": " + n + " incident(s) contained");
                return "§c" + n + " compromised device(s) isolated";
            }
            default: break;
        }
        if (!(id.equals("ack") || id.equals("isolate") || id.equals("lock") || id.equals("reimage") || id.equals("restore") || id.equals("resolve"))) return null;
        String l = needSoc(p); if (l != null) return l;
        if (i == null) return "§7No incident selected";
        switch (id) {
            case "ack" -> { if (i.status == NEW) { i.status = ACK; note("INC #" + i.id + " acknowledged by " + who); } return "§7#" + i.id + " acknowledged"; }
            case "isolate" -> { return isolate(i, who); }
            case "lock" -> {
                if (i.user.isEmpty()) return "§7No account on this incident";
                locked.add(i.user);
                if (i.type.equals("BRUTE FORCE") || i.type.equals("CREDENTIAL ATTACK")) i.status = Math.max(i.status, CONTAINED);
                event("ACCOUNT '" + i.user + "' LOCKED by " + who + " (#" + i.id + ")");
                return "§aAccount '" + i.user + "' locked, sessions killed";
            }
            case "reimage" -> {
                if (i.dev == 0 || i.sw != 0) return "§7Nothing to reimage on this incident";
                if (!i.isolated) return "§cIsolate the device first - reimaging it on the network lets the attacker straight back in";
                if (i.reimageUntil > now) return "§7Reimaging...";
                i.reimageUntil = now + 60 * 20;
                event("INC #" + i.id + " REIMAGE started by " + who);
                return "§eReimaging " + Net7.where(i.dev) + " (60 s)";
            }
            case "restore" -> {
                if (!i.isolated) return "§7Not isolated";
                if (i.compromised || i.damaged) return "§cStill compromised - REIMAGE it first";
                i.isolated = false; i.status = RESOLVED;
                Audit.log(world, Audit.Src.CONSOLE, who, BlockPos.fromLong(i.dev), "SOC restore " + Net7.where(i.dev), "restore", "isolated", "connected", "ok");
                event("INC #" + i.id + " RESTORED to service by " + who);
                return "§aDevice back on the network";
            }
            default -> {
                if (i.compromised && i.status < CONTAINED) return "§cContain it first";
                if (i.isolated) return "§eStill isolated - RESTORE (after a reimage) closes it";
                i.status = RESOLVED;
                note("INC #" + i.id + " resolved by " + who);
                return "§a#" + i.id + " resolved";
            }
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Cybersecurity Operations Console " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : "§fTHREAT " + threat(), page, "INCIDENTS", "DETAIL", "AUDIT FEED", "DEVICES", "LOG");
        long now = world.getTotalWorldTime();
        Inc cur = selInc();
        switch (page) {
            case 1 -> {
                if (cur == null) s.line("§8No incident selected");
                else {
                    s.line("§f#" + cur.id + " " + SEV[cur.sev] + " " + cur.type + "  §7" + ST[cur.status] + (cur.isolated ? " §bISOLATED" : "") + (cur.damaged ? " §cDAMAGE DONE" : ""));
                    s.line("§7" + cur.text);
                    if (cur.dev != 0) s.line("§7Device: §f" + Net7.where(cur.dev) + (cur.sw != 0 && cur.port >= 0 ? " port P" + (cur.port + 1) : ""));
                    if (!cur.user.isEmpty()) s.line("§7Account: §f" + cur.user + (locked.contains(cur.user) ? " §a(locked)" : ""));
                    s.line(String.format(Locale.ROOT, "§7Opened %d s ago", (now - cur.created) / 20));
                    if (cur.compromised && cur.status < CONTAINED && cur.deadline > now) s.line(String.format(Locale.ROOT, "§cAttacker acts in %d s unless contained", (cur.deadline - now) / 20));
                    if (cur.reimageUntil > now) s.line(String.format(Locale.ROOT, "§eReimaging: %d s", (cur.reimageUntil - now) / 20));
                    s.line("§8Playbook: ACK > ISOLATE (or LOCK the account) > REIMAGE > RESTORE > RESOLVE");
                }
                s.button("ack", "ACK", Scr.GREY).button("isolate", "ISOLATE", Scr.RED).button("lock", "LOCK ACCOUNT", Scr.AMBER).button("reimage", "REIMAGE", Scr.BLUE);
                s.button("restore", "RESTORE", Scr.GREEN).button("resolve", "RESOLVE", Scr.GREY).button("iprev", "< INC", Scr.GREY).button("inext", "INC >", Scr.GREY);
            }
            case 2 -> {
                s.line("§7Last audit entries (refused = red, remote sources flagged):");
                int k = 0;
                for (Audit.Entry e : Audit.get(world).entries) {
                    if (k++ >= 16) break;
                    boolean remote = e.src == Audit.Src.WEB || e.src == Audit.Src.API || e.src == Audit.Src.COMPUTER;
                    s.line((e.refused() ? "§c" : remote ? "§d" : "§7") + e.line());
                }
                s.line(String.format(Locale.ROOT, "§8Seen: %d audit lines, %d network security events", auditSeen, feedSeen));
            }
            case 3 -> {
                int k = 0;
                for (TilePatchCabinet c : tiles(TilePatchCabinet.class))
                    for (int f = 0; f < TilePatchCabinet.F && k < 18; f++) if (c.dev[f] != 0) {
                        k++;
                        boolean comp = false, iso = false;
                        for (Inc i : incs) if (i.dev == c.dev[f] && i.status < RESOLVED) { comp |= i.compromised; iso |= i.isolated; }
                        s.line(String.format(Locale.ROOT, "§f%-12s §7%-13s %s %s", c.typeOf(f).label, Net7.where(c.dev[f]), c.why[f] == null ? "§aONLINE" : "§cDOWN", iso ? "§bISOLATED" : comp ? "§cCOMPROMISED" : ""));
                    }
                if (k == 0) s.line("§8No devices on any patch cabinet (DISCOVER at a cabinet)");
                s.line("§7Locked accounts: §f" + (locked.isEmpty() ? "none" : String.join(", ", locked)));
            }
            case 4 -> logPage(s);
            default -> {
                List<Inc> l = visible();
                int k = 0, si = l.isEmpty() ? -1 : Math.floorMod(sel, l.size());
                for (Inc i : l) {
                    if (k >= 16) break;
                    s.line(String.format(Locale.ROOT, "%s%s#%-3d %-4s %-20s §7%s", k == si ? "§e>" : " ", new String[]{"§7", "§f", "§e", "§6", "§c"}[i.sev], i.id, SEV[i.sev], i.type, ST[i.status] + (i.isolated ? " ISO" : "") + (i.damaged ? " §cDAMAGED" : "")));
                    k++;
                }
                if (l.isEmpty()) s.line("§aNo incidents");
                s.button("iprev", "< INC", Scr.GREY).button("inext", "INC >", Scr.GREY).button("ack", "ACK", Scr.GREY).button("isolate", "ISOLATE", Scr.RED);
                s.button("drill", "DRILL", Scr.AMBER).button("resolve", "RESOLVE", Scr.GREEN);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override public void invalidate() {
        super.invalidate();
        if (world == null || world.isRemote) return;
        for (Inc i : incs) if (i.dev != 0 && i.sw == 0) {
            BlockPos b = BlockPos.fromLong(i.dev);
            Net7.setCut(world, b, "soc:" + i.id, null); Net7.setCut(world, b, "soc:" + i.id + "d", null); Net7.setCtrl(world, b, "soc:" + i.id, null);
            if (i.isolated) Comms.cuts(world).remove("B:" + i.dev);
        }
    }

    @Override protected void store(NBTTagCompound t) {
        NBTTagList l = new NBTTagList();
        for (Inc i : incs) {
            NBTTagCompound c = new NBTTagCompound();
            c.setInteger("id", i.id); c.setInteger("sev", i.sev); c.setInteger("st", i.status); c.setInteger("port", i.port);
            c.setString("type", i.type); c.setString("text", i.text); c.setString("user", i.user);
            c.setLong("dev", i.dev); c.setLong("sw", i.sw); c.setLong("cr", i.created); c.setLong("dl", i.deadline); c.setLong("ri", i.reimageUntil);
            c.setBoolean("comp", i.compromised); c.setBoolean("dmg", i.damaged); c.setBoolean("iso", i.isolated);
            l.appendTag(c);
        }
        t.setTag("socInc", l);
        t.setInteger("socNext", nextId); t.setInteger("socSel", sel); t.setLong("socAttack", nextAttack);
        t.setString("socLocked", String.join(",", locked));
    }
    @Override protected void restore(NBTTagCompound t) {
        incs.clear();
        NBTTagList l = t.getTagList("socInc", 10);
        for (int k = 0; k < l.tagCount(); k++) {
            NBTTagCompound c = l.getCompoundTagAt(k);
            Inc i = new Inc();
            i.id = c.getInteger("id"); i.sev = Math.max(0, Math.min(4, c.getInteger("sev"))); i.status = c.getInteger("st"); i.port = c.getInteger("port");
            i.type = c.getString("type"); i.text = c.getString("text"); i.user = c.getString("user");
            i.dev = c.getLong("dev"); i.sw = c.getLong("sw"); i.created = c.getLong("cr"); i.deadline = c.getLong("dl"); i.reimageUntil = c.getLong("ri");
            i.compromised = c.getBoolean("comp"); i.damaged = c.getBoolean("dmg"); i.isolated = c.getBoolean("iso");
            incs.add(i);
        }
        nextId = Math.max(1, t.getInteger("socNext")); sel = t.getInteger("socSel"); nextAttack = t.getLong("socAttack");
        locked.clear(); for (String s : t.getString("socLocked").split(",")) if (!s.isEmpty()) locked.add(s);
    }
}
