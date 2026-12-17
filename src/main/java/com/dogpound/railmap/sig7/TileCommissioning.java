package com.dogpound.railmap.sig7;

import cam72cam.immersiverailroading.library.SwitchState;
import cam72cam.mod.math.Vec3i;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Interlocking;
import com.dogpound.railmap.signal.TileSignalMast;
import com.dogpound.railmap.track.TrackHooks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Interlocking commissioning simulator (batch 7 #30): before a junction goes into service, its route table (up to six
 * entrance / exit signal pairs, wrench-linked to the ENTRY and EXIT buttons) is tested on the REAL interlocking under a
 * test POSSESSION (key): every route is set (auto.Interlocking.setRoute - the points really move), proved (entrance
 * signal off and showing it, every switch on the route detected where the route needs it), cancelled and seen back at
 * STOP; then the conflict matrix - with each route set, every other route that needs a switch the other way (or starts
 * from the same signal) must be REFUSED. While the junction is COMMISSIONING its signals are held at STOP (out of use);
 * it can only be switched IN SERVICE once a full run has passed with the table unchanged (changing a link voids the
 * certificate).
 */
public class TileCommissioning extends Sig7Tile {
    static final String[] PAGES = {"ROUTES", "TEST LOG", "RESULTS", "EVENTS"};
    static final int ROUTES = 6;
    // step kinds
    static final int SET = 0, PROVE = 1, CANCEL = 2, STOPPED = 3, SETI = 4, TRY = 5, CLEAN = 6;

    private final List<int[]> steps = new ArrayList<>();
    private int step = -1;
    private long stepAt;
    /** per route: 0 untested, 1 pass, 2 fail */
    private final int[] result = new int[ROUTES];
    private final List<Map<Vec3i, SwitchState>> needs = new ArrayList<>();
    private final LinkedList<String> tlog = new LinkedList<>();
    private int certHash, fails, warns, done;
    private boolean certified;

    public TileCommissioning() { super(ROUTES * 2); for (int i = 0; i < ROUTES; i++) needs.add(null); }

    @Override public String wiredName() { return "Commissioning simulator " + Sig7.xz(pos); }

    boolean possession() { return ctl.get("k_poss") == 1; }
    boolean inService() { return ctl.get("s_status") == 1; }
    boolean running() { return step >= 0; }
    BlockPos entry(int i) { return slot[i * 2] == 0 ? null : BlockPos.fromLong(slot[i * 2]); }
    BlockPos exit(int i) { return slot[i * 2 + 1] == 0 ? null : BlockPos.fromLong(slot[i * 2 + 1]); }
    boolean complete(int i) { return slot[i * 2] != 0 && slot[i * 2 + 1] != 0; }
    int hash() { return Arrays.hashCode(slot); }
    boolean certValid() { return certified && certHash == hash(); }

    /** routes i and j must not stand together: the same entrance, or a shared switch wanted the other way */
    static boolean conflict(BlockPos ei, BlockPos ej, Map<Vec3i, SwitchState> ni, Map<Vec3i, SwitchState> nj) {
        if (ei != null && ei.equals(ej)) return true;
        if (ni == null || nj == null) return false;
        for (Map.Entry<Vec3i, SwitchState> e : ni.entrySet()) { SwitchState o = nj.get(e.getKey()); if (o != null && o != e.getValue()) return true; }
        return false;
    }

    private void tlog(String s) { tlog.addFirst(s.toUpperCase(Locale.ROOT)); while (tlog.size() > 12) tlog.removeLast(); }

    @Override
    public void holds(Map<Long, String> hold, List<Object[]> zones) {
        if (!Sig7Config.holds || inService()) return;
        long exempt = running() && step < steps.size() ? slot[steps.get(step)[1] * 2] : 0;
        for (int i = 0; i < ROUTES; i++) {
            if (!complete(i)) continue;
            if (slot[i * 2] != exempt) hold.putIfAbsent(slot[i * 2], "junction not commissioned - out of use");
        }
    }

    @Override
    public String gearState() {
        return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS (" + mains.what + ")" : (inService() ? "IN SERVICE" : "COMMISSIONING - signals out of use")
                + " · " + (running() ? "testing " + (step + 1) + "/" + steps.size() : certValid() ? "certified" : "not certified");
    }

    @Override public int wiredLamp() { return !powered() ? 3 : fails > 0 || !inService() ? 2 : 1; }

    @Override
    protected void changedSlots() {
        if (certified && certHash != hash()) { certified = false; event("TABLE CHANGED - CERTIFICATE VOID"); if (inService()) { ctl.set("s_status", 0); event("JUNCTION BACK TO COMMISSIONING"); } }
        super.changedSlots();
    }

    // ---- the test run ---------------------------------------------------------------------------------------------------

    String start() {
        if (!on()) return "§cNo supply";
        if (!possession()) return "§7Take the test POSSESSION first (key) - the run moves real points";
        if (inService()) return "§7Switch the junction to COMMISSIONING first";
        steps.clear();
        List<Integer> rs = new ArrayList<>();
        for (int i = 0; i < ROUTES; i++) if (complete(i)) rs.add(i);
        if (rs.isEmpty()) return "§7Link at least one route: wrench a signal onto ENTRY 1, another onto EXIT 1";
        for (int i : rs) { steps.add(new int[]{SET, i, -1}); steps.add(new int[]{PROVE, i, -1}); steps.add(new int[]{CANCEL, i, -1}); steps.add(new int[]{STOPPED, i, -1}); }
        for (int i : rs) for (int j : rs) if (i != j) { steps.add(new int[]{SETI, i, j}); steps.add(new int[]{TRY, i, j}); steps.add(new int[]{CLEAN, i, j}); }
        Arrays.fill(result, 0);
        for (int i = 0; i < ROUTES; i++) needs.set(i, null);
        fails = warns = 0;
        certified = false;
        tlog.clear();
        step = 0;
        stepAt = world.getTotalWorldTime();
        event("TEST RUN STARTED " + steps.size() + " STEPS");
        return "§aCommissioning run started: " + rs.size() + " routes, " + steps.size() + " steps";
    }

    void abort(String why) {
        for (int i = 0; i < ROUTES; i++) if (entry(i) != null) Interlocking.cancelRoute(world, entry(i));
        step = -1;
        event("RUN ABORTED " + why);
        tlog("ABORTED " + why);
    }

    private void fail(int i, String what, boolean critical) {
        result[i] = 2;
        fails++;
        tlog("R" + (i + 1) + " FAIL " + what);
        event("R" + (i + 1) + " FAIL " + what);
        alarm("s7com:" + pos.toLong(), AlarmManager.Cat.SIGNAL, critical ? AlarmManager.Sev.CRITICAL : AlarmManager.Sev.MAJOR,
                "COMMISSIONING TEST FAILED at " + wiredName() + ": route " + (i + 1) + " " + what);
    }

    private void runStep(long now) {
        int[] s = steps.get(step);
        int i = s[1], j = s[2];
        long wait = now - stepAt;
        switch (s[0]) {
            case SET -> {
                String r = Interlocking.setRoute(world, entry(i), exit(i));
                if (!r.startsWith("Route set")) { fail(i, "NOT SET: " + Sig7.clean(r), false); skipRoute(i); return; }
                for (Interlocking.Route rt : Interlocking.routes(world)) if (rt.start.equals(entry(i))) needs.set(i, new HashMap<>(rt.path.switches));
                tlog("R" + (i + 1) + " SET " + needs.get(i).size() + " PTS");
            }
            case PROVE -> {
                if (wait < 50) return;                                  // the signal engine and the point machines need a moment
                TileSignalMast m = Sig7.mast(world, slot[i * 2]);
                Map<Vec3i, SwitchState> nd = needs.get(i);
                String bad = null;
                if (m == null) bad = "ENTRANCE NOT LOADED";
                else if (m.aspect().isStop()) bad = "ENTRANCE STAYED AT STOP" + (m.safetyHold().isEmpty() ? "" : " HELD");
                else if (m.shownAspect() != m.aspect()) bad = "ENTRANCE NOT SHOWING " + m.aspect().label.toUpperCase(Locale.ROOT);
                if (bad == null && nd != null) for (Map.Entry<Vec3i, SwitchState> e : nd.entrySet()) {
                    BlockPos b = new BlockPos(e.getKey().x, e.getKey().y, e.getKey().z);
                    int want = e.getValue() == SwitchState.TURN ? 2 : 1;
                    if (Sig7.proven(world, b) != want) {
                        if (wait < 200 && TrackHooks.detection(world, b) != null) return;   // a machine still stroking: wait up to 10 s
                        bad = "PTS " + Sig7.xz(b) + " NOT DETECTED " + Sig7.posName(want);
                        break;
                    }
                }
                if (bad != null) { fail(i, bad, false); return; }
                tlog("R" + (i + 1) + " PROVED " + Sig7.letter(m.aspect()));
            }
            case CANCEL -> {
                String r = Interlocking.cancelRoute(world, entry(i));
                if (!r.startsWith("Route cancelled")) fail(i, "CANCEL REFUSED", false);
            }
            case STOPPED -> {
                if (wait < 30) return;
                TileSignalMast m = Sig7.mast(world, slot[i * 2]);
                if (m == null || !m.aspect().isStop()) { fail(i, "ENTRANCE NOT BACK AT STOP", true); return; }
                if (result[i] == 0) result[i] = 1;
                tlog("R" + (i + 1) + " CANCELLED OK");
            }
            case SETI -> {
                if (needs.get(i) == null || needs.get(j) == null) { tlog("R" + (i + 1) + "/R" + (j + 1) + " SKIPPED"); step += 3; stepAt = now; return; }
                String r = Interlocking.setRoute(world, entry(i), exit(i));
                if (!r.startsWith("Route set")) { fail(i, "NOT SET FOR CONFLICT TEST", false); step += 3; stepAt = now; return; }
            }
            case TRY -> {
                boolean expect = conflict(entry(i), entry(j), needs.get(i), needs.get(j));
                String r = Interlocking.setRoute(world, entry(j), exit(j));
                boolean set = r.startsWith("Route set");
                if (set && expect) { fail(j, "CONFLICT WITH R" + (i + 1) + " NOT PROTECTED", true); fail(i, "CONFLICT WITH R" + (j + 1) + " NOT PROTECTED", true); }
                else if (!set && !expect) { warns++; tlog("R" + (j + 1) + " REFUSED WITH R" + (i + 1) + " - COMPATIBLE"); }
                else tlog("R" + (i + 1) + "+R" + (j + 1) + (expect ? " LOCKED OUT OK" : " BOTH SET OK"));
            }
            case CLEAN -> {
                Interlocking.cancelRoute(world, entry(j));
                Interlocking.cancelRoute(world, entry(i));
            }
            default -> { }
        }
        step++;
        stepAt = now;
        done++;
    }

    private void skipRoute(int i) {
        while (step + 1 < steps.size() && steps.get(step + 1)[1] == i && steps.get(step + 1)[0] <= STOPPED) step++;
        step++;
        stepAt = world.getTotalWorldTime();
    }

    private void finish() {
        step = -1;
        boolean all = true;
        for (int i = 0; i < ROUTES; i++) if (complete(i) && result[i] != 1) all = false;
        certified = all && fails == 0;
        certHash = hash();
        markDirty();
        event(certified ? "ALL TESTS PASSED - CERTIFIED" : "RUN ENDED " + fails + " FAILURES");
        tlog(certified ? "CERTIFIED - " + warns + " WARNINGS" : fails + " FAILURES - NOT CERTIFIED");
        if (certified) clearAlarm("s7com:" + pos.toLong());
    }

    @Override
    protected void serverTick() {
        if (age % 20 == 17) mainsTick(80);
        long now = world.getTotalWorldTime();
        if (running()) {
            if (!on() || !possession()) abort(!on() ? "NO SUPPLY" : "POSSESSION GIVEN UP");
            else if (now - stepAt >= 30) { runStep(now); if (step >= steps.size()) finish(); }
        }
        if (age % 10 != 0) return;
        boolean pw = powered();
        for (int i = 0; i < ROUTES; i++) {
            put("p" + (i + 1), pw && result[i] == 1);
            put("f" + (i + 1), pw && result[i] == 2);
        }
        put("l_pwr", pw);
        put("l_mains", pw && on());
        put("l_run", pw && running());
        put("l_cert", pw && certValid());
        put("l_oos", pw && !inService());
        put("l_poss", pw && possession());
        put("l_fail", pw && fails > 0);
        put("g_prog", running() && !steps.isEmpty() ? step * 100 / steps.size() : certValid() ? 100 : 0);
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                o[0] = (inService() ? "IN SERVICE" : "COMMISSIONING") + (certValid() ? " CERTIFIED" : "");
                for (int r = 0; r < 5; r++) o[r + 1] = (r + 1) + ":" + Sig7.xz(slot[r * 2]) + ">" + Sig7.xz(slot[r * 2 + 1]) + " " + new String[]{"", "PASS", "FAIL"}[result[r]] + (r == 4 && complete(5) ? " +6" : "");
                screen(o);
            }
            case 1 -> {
                String[] o = new String[6];
                o[0] = running() ? "STEP " + (step + 1) + "/" + steps.size() : "TEST LOG";
                for (int r = 1; r < 6; r++) o[r] = r - 1 < tlog.size() ? tlog.get(r - 1) : r == 1 ? "NOT RUN" : "";
                screen(o);
            }
            case 2 -> screen("RESULTS",
                    "ROUTES TESTED " + count(1) + "/" + countComplete() + "  FAILED " + count(2),
                    "FAILURES " + fails + "  WARNINGS " + warns,
                    "CERTIFICATE " + (certValid() ? "VALID" : certified ? "VOID - TABLE CHANGED" : "NONE"),
                    "POSSESSION " + (possession() ? "TAKEN" : "NOT TAKEN"),
                    inService() ? "SIGNALS IN USE" : "SIGNALS HELD OUT OF USE");
            default -> screen(logLines("EVENTS", 6));
        }
    }

    private int count(int v) { int n = 0; for (int i = 0; i < ROUTES; i++) if (complete(i) && result[i] == v) n++; return n; }
    private int countComplete() { int n = 0; for (int i = 0; i < ROUTES; i++) if (complete(i)) n++; return n; }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.length() != 2 || (control.charAt(0) != 'e' && control.charAt(0) != 'x') || !Character.isDigit(control.charAt(1))) return null;
        if (running()) return "§cNot during a test run";
        if (!(world.getTileEntity(pick) instanceof TileSignalMast m)) return "§7Pick a signal mast with the Signal Wrench, then click ENTRY / EXIT";
        int k = (control.charAt(1) - '1') * 2 + (control.charAt(0) == 'x' ? 1 : 0);
        if (k < 0 || k >= slot.length) return null;
        slot[k] = slot[k] == pick.toLong() ? 0 : pick.toLong();
        result[k / 2] = 0;
        changedSlots();
        event("R" + (k / 2 + 1) + (k % 2 == 0 ? " ENTRY " : " EXIT ") + (slot[k] == 0 ? "CLEARED" : Sig7.xz(pick)));
        return slot[k] == 0 ? "§eRoute " + (k / 2 + 1) + (k % 2 == 0 ? " entry" : " exit") + " cleared" : "§a" + m.wiredName() + " is route " + (k / 2 + 1) + (k % 2 == 0 ? " ENTRY" : " EXIT");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.equals("s_status")) {
            if (inService()) { ctl.set("s_status", 0); event("JUNCTION TAKEN OUT OF SERVICE"); return "§eJunction out of service - its signals are held at STOP"; }
            if (!certValid()) return "§cNot certified - run the full test with the table as it is now first";
            if (running()) return "§cTest run in progress";
            ctl.set("s_status", 1);
            event("JUNCTION COMMISSIONED IN SERVICE");
            return "§aJunction commissioned - in service";
        }
        if (id.startsWith("s_") || id.startsWith("k_") || id.startsWith("m_")) return null;
        if (!powered()) return "§cSimulator dark - no 12 V";
        if (id.length() == 2 && (id.charAt(0) == 'e' || id.charAt(0) == 'x')) {
            int k = (id.charAt(1) - '1') * 2 + (id.charAt(0) == 'x' ? 1 : 0);
            return k < 0 || k >= slot.length ? null : "§7Route " + (k / 2 + 1) + (k % 2 == 0 ? " entry " : " exit ") + (slot[k] == 0 ? "empty - pick a signal with the Signal Wrench and click here" : Sig7.xz(slot[k]));
        }
        switch (id) {
            case "run" -> { return running() ? "§7Already running" : start(); }
            case "abort" -> { if (!running()) return "§7No run in progress"; abort("BY " + who(p).toUpperCase(Locale.ROOT)); return "§eRun aborted - routes cancelled"; }
            case "ack" -> { clearAlarm("s7com:" + pos.toLong()); return "§7Commissioning alarm acknowledged"; }
            default -> { return null; }
        }
    }

    @Override
    protected void save7(NBTTagCompound t) {
        t.setIntArray("result", result);
        t.setInteger("certHash", certHash);
        t.setBoolean("cert", certified);
        t.setInteger("fails", fails);
        t.setInteger("warns", warns);
    }

    @Override
    protected void load7(NBTTagCompound t) {
        int[] r = t.getIntArray("result");
        for (int i = 0; i < ROUTES; i++) result[i] = i < r.length ? r[i] : 0;
        certHash = t.getInteger("certHash");
        certified = t.getBoolean("cert");
        fails = t.getInteger("fails");
        warns = t.getInteger("warns");
    }
}
