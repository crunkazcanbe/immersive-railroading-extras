package com.dogpound.railmap.net7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.api.Audit;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.safety.TileRadioMast;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.wire.TileRtu;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

/**
 * Redundant Controller Changeover Panel (batch 7 #85): the duplicated controller rack for a vital system - a Field RTU,
 * a Network Switch Console or a radio mast (Signal-Wrench it onto TARGET, or BIND RTU takes the nearest Field RTU).
 * Two controller modules, A and B. HOT STANDBY: one runs, the other follows it over the sync link; if the active one
 * dies and the standby is in sync the AUTO changeover is bumpless (150-350 ms, nothing notices); if the standby was not
 * in sync it must cold-start (the target is down 10 s and its data is lost); with MANUAL selected nothing changes over.
 * ACTIVE-ACTIVE: both carry half the load, a failure moves all of it onto the survivor at once; a lost sync link fences
 * B (split-brain protection). Both modules down = the target's controller is gone (an RTU's CPU fails, a switch goes
 * dark, a mast goes off air). Faults (CPU / PSU / SYNC LINK) are injected with the TRAINING key; RESTORE reboots a
 * module (15 s) and it resyncs (10 %/s). TEST (MAINT key) does a real failover test and records the switch-over time.
 */
public class TileChangeover extends P7Tile {
    static final String[] FAULT = {"CPU WATCHDOG", "PSU FAIL", "SYNC LINK"};
    static final int OFF = 0, ACTIVE = 1, STANDBY = 2;

    final String[] fault = {"", ""};
    final long[] bootUntil = new long[2];
    final double[] sync = {1, 1};
    final int[] role = {ACTIVE, STANDBY};
    long target, coldUntil;
    int changeovers, lastMs;
    String lastWhy = "";
    final Deque<String> tests = new ArrayDeque<>();
    boolean lostWas;

    public TileChangeover() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Controller changeover " + pos.getX() + "," + pos.getZ(); }
    @Override public int wiredLamp() { return !live() || lost() ? 3 : !redundant() ? 2 : 1; }
    @Override public String gearState() {
        return !powered() ? "dark - no 12 V (BOTH CONTROLLERS DOWN)" : !live() ? "no supply: " + mains.what
                : String.format(Locale.ROOT, "%s · A %s · B %s · target %s%s", aa() ? "ACTIVE-ACTIVE" : "HOT STANDBY", roleTxt(0), roleTxt(1), targetName(), lost() ? " · TARGET CONTROLLER LOST" : "");
    }

    boolean aa() { return ctl.get("s_mode") == 1; }
    boolean auto() { return ctl.get("s_auto") == 0; }
    int prefer() { return Math.floorMod(ctl.get("s_pref"), 2); }
    boolean maint() { return ctl.get("k_maint") == 1; }
    boolean training() { return ctl.get("k_train") == 1; }
    int faultSel() { return Math.floorMod(ctl.get("s_fault"), FAULT.length); }

    boolean healthy(int i) { return live() && fault[i].isEmpty() && world.getTotalWorldTime() >= bootUntil[i]; }
    boolean linkOk() { return !fault[0].equals("SYNC LINK") && !fault[1].equals("SYNC LINK"); }
    boolean upFor(int i) { return healthy(i) || fault[i].equals("SYNC LINK") && live() && world.getTotalWorldTime() >= bootUntil[i]; }   // a sync-link fault leaves the CPU running
    int active() { return role[0] == ACTIVE ? 0 : role[1] == ACTIVE ? 1 : -1; }
    boolean lost() { return world != null && (active() < 0 || world.getTotalWorldTime() < coldUntil); }
    boolean redundant() { int a = active(); return a >= 0 && (aa() ? role[1 - a] == ACTIVE : role[1 - a] == STANDBY && sync[1 - a] >= 1); }
    String roleTxt(int i) { return !upFor(i) ? (world != null && world.getTotalWorldTime() < bootUntil[i] ? "BOOTING" : "FAILED " + fault[i]) : role[i] == ACTIVE ? "ACTIVE" : role[i] == STANDBY ? (sync[i] >= 1 ? "STANDBY READY" : String.format(Locale.ROOT, "SYNCING %.0f%%", sync[i] * 100)) : "OFFLINE"; }

    TileEntity targetTile() {
        if (target == 0) return null;
        BlockPos b = BlockPos.fromLong(target);
        return world.isBlockLoaded(b) ? world.getTileEntity(b) : null;
    }
    String targetName() {
        TileEntity t = targetTile();
        return target == 0 ? "NONE" : t instanceof TileRtu r ? "Field RTU " + r.id() : t instanceof TileNetSwitch ? "switch " + Net7.where(target) : t instanceof TileRadioMast m ? "radio mast " + m.cell() : "missing " + Net7.where(target);
    }
    double baseLoad() { TileEntity t = targetTile(); return t instanceof TileRtu ? 42 : t instanceof TileNetSwitch ? 30 : t instanceof TileRadioMast ? 36 : 12; }
    double cpu(int i) { if (!upFor(i) || role[i] == OFF) return 0; if (role[i] == STANDBY) return 9; return aa() && role[1 - i] == ACTIVE ? baseLoad() / 2 + 8 : baseLoad() + 8; }

    /** active-active never bumps (the survivor already runs); hot standby is bumpless only from a fully synced standby */
    static boolean bumpless(boolean activeActive, double standbySync) { return activeActive || standbySync >= 1; }

    /** a switch-over from module a to b; true = bumpless */
    boolean changeover(int a, int b, String why) {
        boolean synced = bumpless(aa(), sync[b]);
        role[b] = ACTIVE; if (a >= 0) role[a] = upFor(a) ? STANDBY : OFF;
        changeovers++;
        lastWhy = why;
        if (synced) {
            lastMs = 150 + world.rand.nextInt(200);
            event(String.format(Locale.ROOT, "CHANGEOVER %s -> %s in %d ms, bumpless (%s)", a < 0 ? "-" : "AB".charAt(a) + "", "AB".charAt(b), lastMs, why));
        } else {
            lastMs = 10000;
            coldUntil = world.getTotalWorldTime() + 200;
            event(String.format(Locale.ROOT, "CHANGEOVER %s -> %s: STANDBY NOT IN SYNC (%.0f%%) - COLD START 10 s, target data lost (%s)", a < 0 ? "-" : "AB".charAt(a) + "", "AB".charAt(b), sync[b] * 100, why));
        }
        trip("co", AlarmManager.Cat.AUTO, synced ? AlarmManager.Sev.MINOR : AlarmManager.Sev.MAJOR, "CONTROLLER CHANGEOVER at " + at() + " (" + targetName() + "): " + why + (synced ? "" : " - COLD START"));
        PackSounds.play(world, pos, "grid.relay_clunk", 0.8f, 1.4f);
        return synced;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 11) return;
        mainsTick(live() ? 120 : 0);
        for (int i = 0; i < 2; i++) {
            if (!upFor(i)) { if (role[i] != OFF) { boolean wasActive = role[i] == ACTIVE; role[i] = OFF; sync[i] = 0; if (wasActive) note("MODULE " + "AB".charAt(i) + " LOST: " + (!live() ? "no power" : fault[i])); } continue; }
            if (role[i] == OFF) { role[i] = active() < 0 ? ACTIVE : aa() ? ACTIVE : STANDBY; sync[i] = role[i] == ACTIVE ? 1 : 0; event("MODULE " + "AB".charAt(i) + " ON LINE as " + (role[i] == ACTIVE ? "ACTIVE" : "STANDBY")); }
        }
        // a lost active: changeover
        if (active() < 0) {
            int b = upFor(0) ? 0 : upFor(1) ? 1 : -1;
            if (b >= 0 && (auto() || role[b] == OFF)) { if (role[b] != ACTIVE) changeover(-1, b, "no active controller"); }
        }
        // mode rules
        if (aa()) {
            if (!linkOk() && role[0] == ACTIVE && role[1] == ACTIVE) { role[1] = STANDBY; sync[1] = 0; event("SYNC LINK LOST in ACTIVE-ACTIVE: B FENCED (split-brain protection)"); }
            for (int i = 0; i < 2; i++) if (upFor(i) && role[i] == STANDBY && linkOk() && sync[i] >= 1) { role[i] = ACTIVE; event("MODULE " + "AB".charAt(i) + " joins ACTIVE-ACTIVE"); }
        } else if (role[0] == ACTIVE && role[1] == ACTIVE) { int keep = prefer(); role[1 - keep] = STANDBY; note("HOT STANDBY: " + "AB".charAt(1 - keep) + " to standby"); }
        for (int i = 0; i < 2; i++) {
            if (role[i] == STANDBY) sync[i] = linkOk() && healthy(i) ? Math.min(1, sync[i] + 0.1) : 0;
            else if (role[i] == ACTIVE) sync[i] = 1;
        }
        boolean lost = lost();
        if (target != 0) {
            TileEntity t = targetTile();
            String w = !lost ? null : active() < 0 ? (!live() ? "changeover panel " + at() + " has no power - both controllers down" : "both redundant controllers failed (" + fault[0] + " / " + fault[1] + ")") : "controller cold-starting after an unsynced changeover";
            if (t != null) Net7.setCtrl(world, t.getPos(), "co:" + pos.toLong(), w);
        }
        if (lost && !lostWas) com.dogpound.railmap.alarm.Recorder.event(world, wiredName() + ": TARGET " + targetName() + " LOST ITS CONTROLLER");
        lostWas = lost;
        standing("lost", target != 0 && active() < 0, AlarmManager.Cat.AUTO, AlarmManager.Sev.CRITICAL, "BOTH CONTROLLERS DOWN at " + at() + " - " + targetName() + " has no controller");
        standing("single", target != 0 && active() >= 0 && !redundant(), AlarmManager.Cat.AUTO, AlarmManager.Sev.MINOR, "CONTROLLER " + at() + " (" + targetName() + ") RUNNING WITHOUT REDUNDANCY");
        lamps();
    }

    void lamps() {
        boolean on = powered();
        long now = world.getTotalWorldTime();
        for (int i = 0; i < 2; i++) {
            String m = i == 0 ? "a" : "b";
            put(m + "_run", on && upFor(i)); put(m + "_act", on && role[i] == ACTIVE); put(m + "_stby", on && role[i] == STANDBY);
            put(m + "_flt", on && !fault[i].isEmpty()); put(m + "_sync", on && role[i] == STANDBY && sync[i] < 1); put(m + "_psu", on && !fault[i].equals("PSU FAIL"));
            put(m + "_cpu", (int) Math.round(cpu(i)));
            text(m + "_d", !on ? "" : String.format(Locale.ROOT, "%s %s", "AB".charAt(i), roleTxt(i).replace("%", " PC")));
        }
        put("pwr", on); put("sup", on && mains.ok); put("red", on && redundant()); put("lostl", on && lost()); put("autol", on && auto()); put("aal", on && aa()); put("cold", on && now < coldUntil);
        text("d_tgt", !on ? "" : "TGT " + targetName().toUpperCase(Locale.ROOT));
        text("d_co", !on ? "" : String.format(Locale.ROOT, "C/O %d LAST %d MS", changeovers, lastMs));
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        String who = who(p);
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "target": return "§7TARGET: " + targetName() + " - sneak + Signal Wrench a switch console / radio mast, then wrench this (or BIND RTU)";
            case "bind": {
                TileRtu best = null; double bd = 16 * 16;
                for (TileEntity t : Net7.devices(world, pos, 16)) if (t instanceof TileRtu r && r.getPos().distanceSq(pos) <= bd) { best = r; bd = r.getPos().distanceSq(pos); }
                if (best == null) return "§eNo Field RTU within 16 blocks (Signal-Wrench a switch console or a radio mast onto TARGET instead)";
                setTarget(best.getPos().toLong(), who);
                return "§aControlling Field RTU " + best.id();
            }
            case "unbind": { if (target == 0) return "§7No target"; BlockPos b = BlockPos.fromLong(target); Net7.setCtrl(world, b, "co:" + pos.toLong(), null); event("TARGET RELEASED by " + who); target = 0; return "§7Target released"; }
            case "inja": case "injb": {
                if (!training()) return "§eTRAINING key first - this fails a controller on purpose";
                int i = id.equals("inja") ? 0 : 1;
                fault[i] = FAULT[faultSel()];
                Audit.log(world, Audit.Src.PANEL, who, pos, wiredName() + " module " + "AB".charAt(i), "inject fault", "", fault[i], "ok");
                event("FAULT INJECTED module " + "AB".charAt(i) + ": " + fault[i] + " by " + who);
                return "§6Module " + "AB".charAt(i) + ": " + fault[i];
            }
            case "resa": case "resb": {
                int i = id.equals("resa") ? 0 : 1;
                if (fault[i].isEmpty() && upFor(i)) return "§7Module " + "AB".charAt(i) + " is healthy";
                fault[i] = "";
                bootUntil[i] = world.getTotalWorldTime() + 15 * 20;
                event("MODULE " + "AB".charAt(i) + " RESTORED - rebooting 15 s, then resync, by " + who);
                return "§aModule " + "AB".charAt(i) + " rebooting (15 s) then resync";
            }
            case "chg": {
                String l = lockedOut(p); if (l != null) return l;
                if (!maint()) return "§eMAINT key first";
                if (aa()) return "§7ACTIVE-ACTIVE: both already carry the load";
                int a = active(), b = a < 0 ? (upFor(0) ? 0 : upFor(1) ? 1 : -1) : 1 - a;
                if (b < 0 || !upFor(b)) return "§cNo other module available";
                changeover(a, b, "manual by " + who);
                return "§aChanged over to " + "AB".charAt(b);
            }
            case "fallback": {
                String l = lockedOut(p); if (l != null) return l;
                int a = active(), pr = prefer();
                if (aa() || a == pr) return "§7Already on the preferred module";
                if (!upFor(pr)) return "§cPreferred module " + "AB".charAt(pr) + " not available";
                if (sync[pr] < 1) return String.format(Locale.ROOT, "§eModule %s still syncing (%.0f%%) - fallback now would cold-start", "AB".charAt(pr), sync[pr] * 100);
                changeover(a, pr, "fallback to preferred by " + who);
                return "§aBack on " + "AB".charAt(pr);
            }
            case "ftest": {
                String l = lockedOut(p); if (l != null) return l;
                if (!maint()) return "§eMAINT key first";
                String r;
                if (aa()) {
                    boolean both = role[0] == ACTIVE && role[1] == ACTIVE;
                    double load = baseLoad() + 8;
                    r = !both ? "FAIL - only one module active" : load > 90 ? String.format(Locale.ROOT, "FAIL - survivor would run at %.0f%%", load) : String.format(Locale.ROOT, "PASS - survivor takes the load at %.0f%% CPU, 0 ms", load);
                } else {
                    int a = active();
                    if (a < 0 || !upFor(1 - a)) r = "FAIL - no standby available";
                    else { boolean ok = changeover(a, 1 - a, "FAILOVER TEST by " + who); r = ok ? "PASS - bumpless in " + lastMs + " ms" : "FAIL - standby not in sync, cold start"; }
                }
                tests.addFirst(com.dogpound.railmap.depot.DepotClock.hhmm(world) + " " + r);
                while (tests.size() > 10) tests.removeLast();
                event("FAILOVER TEST: " + r);
                Audit.log(world, Audit.Src.PANEL, who, pos, wiredName(), "failover test", "", r, "ok");
                return (r.startsWith("PASS") ? "§a" : "§c") + "Failover test: " + r;
            }
            default: return null;
        }
    }

    void setTarget(long t, String who) {
        if (target != 0 && target != t) Net7.setCtrl(world, BlockPos.fromLong(target), "co:" + pos.toLong(), null);
        target = t;
        event("TARGET = " + targetName() + " by " + who);
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("target")) return null;
        TileEntity t = world.getTileEntity(pick);
        if (!(t instanceof TileNetSwitch) && !(t instanceof TileRadioMast) && !(t instanceof TileRtu)) return "§cTARGET takes a Network Switch Console or a radio mast (or press BIND RTU for the nearest Field RTU)";
        setTarget(pick.toLong(), who(who));
        return "§aRedundant controllers now run " + targetName();
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Redundant Controller Changeover " + at(), !powered() ? "§cNO 12 V" : lost() ? "§cTARGET LOST" : redundant() ? "§aREDUNDANT" : "§6SINGLE", page, "STATUS", "TESTS", "LOG");
        switch (page) {
            case 1 -> {
                s.line("§7Failover tests (MAINT key, TEST): the active module is failed for real and the switch-over timed.");
                for (String t : tests) s.line((t.contains("PASS") ? "§a" : "§c") + t);
                if (tests.isEmpty()) s.line("§8No tests yet");
                s.button("ftest", "FAILOVER TEST", Scr.BLUE).button("fallback", "FALLBACK", Scr.GREEN).button("chg", "CHANGEOVER", Scr.AMBER);
            }
            case 2 -> logPage(s);
            default -> {
                for (int i = 0; i < 2; i++) {
                    s.bar("MODULE " + "AB".charAt(i) + " CPU", cpu(i), 100, cpu(i) > 90 ? 0xC03020 : role[i] == ACTIVE ? 0x30A050 : 0x505860, String.format(Locale.ROOT, "%.0f %% · %s", cpu(i), roleTxt(i)));
                    s.bar("MODULE " + "AB".charAt(i) + " SYNC", sync[i], 1, sync[i] >= 1 ? 0x3070C0 : 0xC09020, String.format(Locale.ROOT, "%.0f %%%s", sync[i] * 100, fault[i].isEmpty() ? "" : " · FAULT " + fault[i]));
                }
                s.line("§7Mode: §f" + (aa() ? "ACTIVE-ACTIVE (load shared)" : "HOT STANDBY") + "  §7changeover: §f" + (auto() ? "AUTO" : "MANUAL") + "  §7preferred: §f" + "AB".charAt(prefer()));
                s.line("§7Target: §f" + targetName() + (lost() ? "  §cCONTROLLER LOST" : "  §aunder control"));
                s.line(String.format(Locale.ROOT, "§7Changeovers: §f%d  §7last: §f%d ms §7(%s)", changeovers, lastMs, lastWhy.isEmpty() ? "-" : lastWhy));
                s.line("§7Sync link: " + (linkOk() ? "§aOK" : "§cLOST"));
                s.button("bind", "BIND RTU", Scr.BLUE).button("resa", "RESTORE A", Scr.GREEN).button("resb", "RESTORE B", Scr.GREEN).button("ftest", "FAILOVER TEST", Scr.AMBER);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override public void invalidate() { super.invalidate(); if (world != null && !world.isRemote && target != 0) Net7.setCtrl(world, BlockPos.fromLong(target), "co:" + pos.toLong(), null); }

    @Override protected void store(NBTTagCompound t) {
        t.setLong("coTgt", target); t.setString("coFa", fault[0]); t.setString("coFb", fault[1]); t.setLong("coBa", bootUntil[0]); t.setLong("coBb", bootUntil[1]);
        t.setDouble("coSa", sync[0]); t.setDouble("coSb", sync[1]); t.setInteger("coRa", role[0]); t.setInteger("coRb", role[1]); t.setInteger("coN", changeovers); t.setInteger("coMs", lastMs);
        t.setString("coWhy", lastWhy); t.setString("coTests", String.join("\n", tests)); t.setBoolean("coSet", true);
    }
    @Override protected void restore(NBTTagCompound t) {
        if (!t.getBoolean("coSet")) return;
        target = t.getLong("coTgt"); fault[0] = t.getString("coFa"); fault[1] = t.getString("coFb"); bootUntil[0] = t.getLong("coBa"); bootUntil[1] = t.getLong("coBb");
        sync[0] = t.getDouble("coSa"); sync[1] = t.getDouble("coSb"); role[0] = t.getInteger("coRa"); role[1] = t.getInteger("coRb"); changeovers = t.getInteger("coN"); lastMs = t.getInteger("coMs");
        lastWhy = t.getString("coWhy");
        tests.clear(); for (String s : t.getString("coTests").split("\n")) if (!s.isEmpty()) tests.addLast(s);
    }
}
