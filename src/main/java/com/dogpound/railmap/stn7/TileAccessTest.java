package com.dogpound.railmap.stn7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.incident.Announcer;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.scan.SwitchControl;
import com.dogpound.railmap.server.StationData;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.station.BlockTactile;
import com.dogpound.railmap.station.Pis;
import com.dogpound.railmap.station.StationFacilities;
import com.dogpound.railmap.station.TileStationLift;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Station Accessibility Test Panel (batch 7 #69): the access auditor's test set. It tests the REAL station around it
 * (the nearest named stop within 48 blocks) - eight tests, one at a time with RUN, or all of them with RUN ALL:
 * <ol>
 *   <li>LIFTS - every Station Lift working (12 V, mains, not keyed out of service), or LEVEL ACCESS declared;</li>
 *   <li>TACTILE - the platform edges found by the GAP test have tactile paving on the edge or one block in;</li>
 *   <li>PA - a real test announcement through the station's PA speakers (how many spoke);</li>
 *   <li>PIS - a working PIS server reaches the station (visual information);</li>
 *   <li>GAPS - every platform edge along the station's track: the horizontal gap to the track bed and the step height;</li>
 *   <li>ROUTE - a step-free walk from the ENTRANCE point to the PLATFORM point (link both with the Signal Wrench):
 *       no stairs, no step over half a block, lifts in service carry you between their landings;</li>
 *   <li>HELP - a working help point, with the platform-gap warning set;</li>
 *   <li>TOILET - an accessible toilet working.</li>
 * </ol>
 * Score 0-100 (each test 12.5), PASS / FAIL lamps per test, the report on the screen (and REPORT to chat), a recorder
 * line, and a standing alarm while a run has failures.
 */
public class TileAccessTest extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final com.dogpound.railmap.ctl.Drawers drawers = new com.dogpound.railmap.ctl.Drawers(this, new String[]{"dr1"}, new String[]{"Test kit drawer"}, new int[]{9});
    @Override public net.minecraft.inventory.IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); }

    public static final String[] TEST = {"LIFTS", "TACTILE", "PA", "PIS", "GAPS", "ROUTE", "HELP", "TOILET"};
    static final String[] TID = {"lift", "tact", "pa", "pis", "gap", "route", "help", "wc"};
    static final int STEP_TICKS = 30;

    long entrance = Long.MIN_VALUE, platform = Long.MIN_VALUE;
    final int[] res = new int[TEST.length];             // 0 not run, 1 pass, 2 fail
    final String[] why = new String[TEST.length];
    int running = -1, runT, score = -1;
    boolean all;
    long lastRun;
    // test detail kept for the screen
    final List<String> gapRows = new ArrayList<>();
    final List<BlockPos> edges = new ArrayList<>();
    int routeLen;
    BlockPos routeStop;

    public TileAccessTest() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); Arrays.fill(why, ""); }

    @Override public String wiredName() { return "Access test panel " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V" : running >= 0 ? "TESTING " + TEST[running] : score < 0 ? "not run" : "score " + score + " · " + fails() + " fail(s)"; }
    @Override public int wiredLamp() { return !live() ? 3 : fails() > 0 ? 2 : 1; }

    int fails() { int n = 0; for (int r : res) if (r == 2) n++; return n; }
    int pick() { return Math.floorMod(ctl.get("s_test"), TEST.length); }
    Long station() { return StationFacilities.stationOf(world, pos); }
    String stationName(Long st) { return st == null ? "" : StationData.get(world).names().getOrDefault(st, "?"); }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (control.equals("ent")) { entrance = pick.toLong(); event("ENTRANCE point " + pick.getX() + "," + pick.getY() + "," + pick.getZ()); controlsChanged(); return "§aStreet ENTRANCE = " + pick.getX() + " " + pick.getY() + " " + pick.getZ() + " (pick the floor block)"; }
        if (control.equals("plat")) { platform = pick.toLong(); event("PLATFORM point " + pick.getX() + "," + pick.getY() + "," + pick.getZ()); controlsChanged(); return "§aPLATFORM = " + pick.getX() + " " + pick.getY() + " " + pick.getZ() + " (pick the floor block)"; }
        return null;
    }

    // ---- the tests -----------------------------------------------------------------------------------------------------
    void run(int t) {
        Long st = station();
        String name = stationName(st);
        if (st == null && t != 5) { res[t] = 2; why[t] = "no named station within 48 blocks"; return; }
        StationFacilities.Audit a = st == null ? null : StationFacilities.audit(world, st);
        switch (t) {
            case 0 -> {
                if (a.lifts == 0) { boolean lvl = a.declaredLevel; res[t] = lvl ? 1 : 2; why[t] = lvl ? "no lifts - LEVEL ACCESS declared" : "no lifts and no LEVEL ACCESS declared"; }
                else { res[t] = a.liftsOk == a.lifts ? 1 : 2; why[t] = a.liftsOk + " of " + a.lifts + " lifts in service"; }
            }
            case 1 -> {
                if (edges.isEmpty()) gaps(st);
                if (edges.isEmpty()) { res[t] = a.tactile >= 12 ? 1 : 2; why[t] = "no platform edges found; " + a.tactile + " tactile blocks near the stop (12 needed)"; break; }
                int ok = 0;
                for (BlockPos e : edges) if (tactileAt(e)) ok++;
                int pct = ok * 100 / edges.size();
                res[t] = pct >= 90 ? 1 : 2; why[t] = pct + " % of " + edges.size() + " platform-edge blocks have tactile paving";
            }
            case 2 -> {
                int n = Announcer.say(world, st, name, "PLATFORM", "This is a test of the public address system at " + name + ". No action is required.");
                res[t] = n > 0 ? 1 : 2; why[t] = n > 0 ? n + " PA speaker(s) spoke" : "no PA speaker answered (none linked, or no 12 V)";
            }
            case 3 -> { boolean ok = Pis.reachable(world, BlockPos.fromLong(st)); res[t] = ok ? 1 : 2; why[t] = ok ? "a PIS server reaches the station" : "no working PIS server reaches the station"; }
            case 4 -> {
                gaps(st);
                int bad = 0; for (String r : gapRows) if (r.startsWith("§c")) bad++;
                if (edges.isEmpty()) { res[t] = 2; why[t] = "no platform edge found beside the station's track (24 blocks)"; }
                else { res[t] = bad == 0 ? 1 : 2; why[t] = bad == 0 ? edges.size() + " edge blocks within the gap / step limits" : bad + " of " + edges.size() + " edge blocks out of limits"; }
            }
            case 5 -> {
                if (entrance == Long.MIN_VALUE || platform == Long.MIN_VALUE) { res[t] = 2; why[t] = "link ENTRANCE and PLATFORM with the Signal Wrench first"; break; }
                int len = route(BlockPos.fromLong(entrance).up(), BlockPos.fromLong(platform).up());
                routeLen = len;
                res[t] = len > 0 ? 1 : 2;
                why[t] = len > 0 ? "step-free route " + len + " blocks" : "no step-free route" + (routeStop == null ? "" : " - it stops near " + routeStop.getX() + " " + routeStop.getY() + " " + routeStop.getZ());
            }
            case 6 -> { res[t] = a.helpOk > 0 && a.gap > 0 ? 1 : 2; why[t] = a.helpOk + " help point(s) working, " + a.gap + " with the gap warning"; }
            default -> { res[t] = a.toiletsOk > 0 ? 1 : 2; why[t] = a.toiletsOk + " of " + a.toilets + " accessible toilets working"; }
        }
    }

    boolean tactileAt(BlockPos e) {
        for (EnumFacing f : EnumFacing.Plane.HORIZONTAL) {
            if (world.getBlockState(e).getBlock() instanceof BlockTactile) return true;
            BlockPos in = e.offset(f);
            if (world.getBlockState(in).getBlock() instanceof BlockTactile) return true;
        }
        return world.getBlockState(e.up()).getBlock() instanceof BlockTactile;
    }

    static double top(World w, BlockPos p) {
        IBlockState s = w.getBlockState(p);
        AxisAlignedBB b = s.getCollisionBoundingBox(w, p);
        return b == null || b == net.minecraft.block.Block.NULL_AABB ? -1 : b.maxY;
    }

    /** platform edges beside the station's track: for each rail block whose side is not rail, the platform out to 3 blocks */
    void gaps(Long st) {
        gapRows.clear(); edges.clear();
        if (st == null) return;
        BlockPos c = BlockPos.fromLong(st);
        Set<Long> seen = new HashSet<>();
        for (BlockPos.MutableBlockPos q : BlockPos.getAllInBoxMutable(c.add(-24, -4, -24), c.add(24, 4, 24))) {
            if (!world.isBlockLoaded(q) || !SwitchControl.isRail(world, q)) continue;
            BlockPos r = q.toImmutable();
            for (EnumFacing f : EnumFacing.Plane.HORIZONTAL) {
                if (SwitchControl.isRail(world, r.offset(f))) continue;
                for (int d = 1; d <= 3; d++) {
                    BlockPos e = r.offset(f, d);
                    double h0 = top(world, e), h1 = top(world, e.up());
                    double top = h1 > 0 ? 1 + h1 : h0 > 0 ? h0 : -1;          // the platform surface above the rail block's floor
                    if (top < 0.5) continue;                                     // nothing standing here yet: the gap goes on
                    BlockPos edge = h1 > 0 ? e.up() : e;
                    if (!seen.add(edge.toLong())) break;
                    int gap = d - 1;
                    boolean ok = gap <= Stn7Config.maxGapBlocks && top >= Stn7Config.stepMin && top <= Stn7Config.stepMax;
                    edges.add(edge);
                    if (gapRows.size() < 40 || !ok)
                        gapRows.add(String.format(Locale.ROOT, "%sedge @%d %d %d  gap %d blk  step %.2f blk%s", ok ? "§a" : "§c", edge.getX(), edge.getY(), edge.getZ(), gap, top, ok ? "" : gap > Stn7Config.maxGapBlocks ? "  GAP TOO WIDE" : top > Stn7Config.stepMax ? "  STEP TOO HIGH" : "  STEP TOO LOW"));
                    break;
                }
            }
        }
    }

    // ---- step-free route: breadth-first over standing cells ----------------------------------------------------------
    /** feet height of a standing cell (block y + floor), or NaN when nobody can stand there */
    double stand(BlockPos c) {
        if (!world.isBlockLoaded(c)) return Double.NaN;
        IBlockState s = world.getBlockState(c);
        if (s.getBlock() instanceof BlockStairs || world.getBlockState(c.down()).getBlock() instanceof BlockStairs) return Double.NaN;
        double here = top(world, c);
        if (here > 0.55) return Double.NaN;                               // a block (not a slab / carpet) fills the cell
        if (top(world, c.up()) > 0) return Double.NaN;                   // no headroom
        if (here > 0) return c.getY() + here;
        double below = top(world, c.down());
        if (below < 0.9) return Double.NaN;                               // nothing solid underfoot (or a slab - that cell is its own)
        return c.getY();
    }

    int route(BlockPos from, BlockPos to) {
        routeStop = null;
        Map<Long, List<BlockPos>> lifts = new HashMap<>();             // column -> working landings
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList))
            if (t instanceof TileStationLift l && !t.isInvalid() && l.facilityWorking() && t.getPos().distanceSq(pos) < 96 * 96)
                lifts.computeIfAbsent(((long) t.getPos().getX() << 32) ^ (t.getPos().getZ() & 0xffffffffL), k -> new ArrayList<>()).add(t.getPos());
        from = settle(from); to = settle(to);
        if (from == null || to == null) { routeStop = from == null ? null : from; return 0; }
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        Map<Long, Integer> dist = new HashMap<>();
        q.add(from); dist.put(from.toLong(), 0);
        double best = Double.MAX_VALUE;
        int limit = Stn7Config.routeCells;
        while (!q.isEmpty() && dist.size() < limit) {
            BlockPos c = q.poll();
            int d = dist.get(c.toLong());
            if (c.equals(to) || c.distanceSq(to) <= 2.1 && Math.abs(c.getY() - to.getY()) == 0) return d + 1;
            double dd = c.distanceSq(to);
            if (dd < best) { best = dd; routeStop = c; }
            double fh = stand(c);
            List<BlockPos> next = new ArrayList<>();
            for (EnumFacing f : EnumFacing.Plane.HORIZONTAL)
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos n = c.offset(f).up(dy);
                    double nh = stand(n);
                    if (!Double.isNaN(nh) && Math.abs(nh - fh) <= 0.51) next.add(n);
                }
            for (EnumFacing f : EnumFacing.Plane.HORIZONTAL) {                  // a lift landing beside: ride to the others
                BlockPos l = c.offset(f);
                List<BlockPos> col = lifts.get(((long) l.getX() << 32) ^ (l.getZ() & 0xffffffffL));
                if (col == null || !col.contains(l)) continue;
                for (BlockPos o : col) for (EnumFacing g : EnumFacing.Plane.HORIZONTAL) { BlockPos n = o.offset(g); if (!Double.isNaN(stand(n))) next.add(n); }
            }
            for (BlockPos n : next) {
                if (n.distanceSq(pos) > 128 * 128 || dist.containsKey(n.toLong())) continue;
                dist.put(n.toLong(), d + 1);
                q.add(n);
            }
        }
        return 0;
    }

    /** the standing cell at or just above / below a picked point */
    BlockPos settle(BlockPos p) {
        for (int dy : new int[]{0, 1, -1, 2}) { BlockPos c = p.up(dy); if (!Double.isNaN(stand(c))) return c; }
        return null;
    }

    // ---- tick ----------------------------------------------------------------------------------------------------------
    @Override
    protected void serverTick() {
        boolean on = live();
        if (running >= 0) {
            if (!on) { running = -1; note("TEST ABORTED - power lost"); }
            else if (++runT >= STEP_TICKS) {
                runT = 0;
                try { run(running); } catch (RuntimeException e) { res[running] = 2; why[running] = "test error: " + e; }
                note(TEST[running] + ": " + (res[running] == 1 ? "PASS" : "FAIL") + " - " + why[running]);
                PackSounds.play(world, pos, res[running] == 1 ? "ui.beep_ok" : "ui.beep_error", 0.6f, 1f);
                running = all && running + 1 < TEST.length ? running + 1 : -1;
                if (running < 0) finish();
            }
        }
        if (age % 20 != 3) return;
        mainsTick(on ? 120 : 0);
        for (int i = 0; i < TEST.length; i++) {
            put("p_" + TID[i], on && res[i] == 1); put("f_" + TID[i], on && res[i] == 2); put("r_" + TID[i], on && running == i);
        }
        put("pwr", powered()); put("sup", on); put("busy", on && running >= 0); put("allok", on && score == 100); put("anyf", on && fails() > 0);
        put("ent", on && entrance != Long.MIN_VALUE); put("plat", on && platform != Long.MIN_VALUE);
        put("g_score", on && score >= 0 ? score : 0);
        Long st = station();
        text("stn", on ? (st == null ? "NO STATION" : stationName(st).toUpperCase(Locale.ROOT)) : "");
        text("score", on && score >= 0 ? String.valueOf(score) : "");
        text("grade", on && score >= 0 ? score >= 85 ? "A" : score >= 70 ? "B" : score >= 50 ? "C" : score >= 30 ? "D" : "E" : "");
        text("route", on && routeLen > 0 ? routeLen + " BLK" : "");
        text("sel", on ? TEST[pick()] : "");
        text("line", on ? running >= 0 ? "TESTING " + TEST[running] : score < 0 ? "READY" : fails() == 0 ? "ALL PASS" : fails() + " FAIL" : "");
        standing("fail", on && fails() > 0 && score >= 0, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "ACCESSIBILITY " + stationName(st) + ": " + fails() + " test(s) failed - " + firstFail());
    }

    String firstFail() { for (int i = 0; i < TEST.length; i++) if (res[i] == 2) return TEST[i] + " " + why[i]; return ""; }

    void finish() {
        int s = 0, n = 0;
        for (int r : res) { if (r == 1) s++; if (r != 0) n++; }
        score = n == 0 ? -1 : Math.round(s * 100f / TEST.length);
        lastRun = world.getTotalWorldTime();
        if (all) event("ACCESSIBILITY TEST " + stationName(station()) + ": score " + score + ", " + fails() + " fail(s)" + (fails() > 0 ? " - " + firstFail() : ""));
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "runall": case "run": {
                if (!live()) return "§cThe test set is dead";
                if (running >= 0) return "§eA test is running";
                all = id.equals("runall");
                if (all) Arrays.fill(res, 0);
                running = all ? 0 : pick(); runT = 0;
                event((all ? "RUN ALL" : "RUN " + TEST[running]) + " by " + who(p));
                return "§bTesting " + (all ? "everything" : TEST[running]) + " ...";
            }
            case "stop": if (running >= 0) { note("TEST STOPPED by " + who(p)); running = -1; finish(); } return "§7Stopped";
            case "report": {
                if (p == null) return "§7REPORT prints to whoever pressed it";
                p.sendMessage(new TextComponentString("§6━━ ACCESSIBILITY REPORT " + stationName(station()) + " ━━ score " + (score < 0 ? "-" : score)));
                for (int i = 0; i < TEST.length; i++) p.sendMessage(new TextComponentString((res[i] == 1 ? "§aPASS " : res[i] == 2 ? "§cFAIL " : "§8---- ") + TEST[i] + " §7" + why[i]));
                return "§7Report printed";
            }
            case "ent": case "plat": return "§7Pick the " + (id.equals("ent") ? "street entrance" : "platform") + " floor block with the Signal Wrench, then click here";
            case "ack": return "§7" + gearState();
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Long st = station();
        Scr s = new Scr("Station Accessibility Test Panel " + at(), !powered() ? "§cNO 12 V" : running >= 0 ? "§bTESTING" : score < 0 ? "§7NOT RUN" : (fails() == 0 ? "§a" : "§c") + "SCORE " + score, page, "RESULTS", "GAPS", "ROUTE", "LOG");
        switch (page) {
            case 1 -> { if (gapRows.isEmpty()) s.line("§7Run the GAPS test"); for (String r : gapRows) s.line(r); s.line(String.format(Locale.ROOT, "§7Limits: gap <= %d blk, step %.2f - %.2f blk (config)", Stn7Config.maxGapBlocks, Stn7Config.stepMin, Stn7Config.stepMax)); }
            case 2 -> {
                s.line("§fENTRANCE " + (entrance == Long.MIN_VALUE ? "§cnot linked" : "§a" + BlockPos.fromLong(entrance)) + "§f  PLATFORM " + (platform == Long.MIN_VALUE ? "§cnot linked" : "§a" + BlockPos.fromLong(platform)));
                s.line(res[5] == 0 ? "§7Run the ROUTE test" : (res[5] == 1 ? "§a" : "§c") + why[5]);
                s.line("§7Rules: no stairs, a step of at most half a block (slab ramps are fine), 2 blocks headroom; working lifts join their landings.");
            }
            case 3 -> logPage(s);
            default -> {
                s.line("§fStation: §e" + (st == null ? "none within 48 blocks" : stationName(st)));
                for (int i = 0; i < TEST.length; i++) s.line((res[i] == 1 ? "§a■ PASS " : res[i] == 2 ? "§c■ FAIL " : running == i ? "§b■ .... " : "§8□ ---- ") + String.format(Locale.ROOT, "%-8s", TEST[i]) + " §7" + why[i]);
                if (score >= 0) s.bar("SCORE", score, 100, score >= 70 ? 0x30C060 : score >= 50 ? 0xC08010 : 0xC02020, score + " / 100");
                s.button("runall", "RUN ALL", Scr.BLUE).button("stop", "STOP", Scr.GREY).button("report", "REPORT", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) { drawers.write(t);
        t.setLong("ent", entrance); t.setLong("plat", platform); t.setInteger("score", score); t.setInteger("rlen", routeLen);
        for (int i = 0; i < TEST.length; i++) { t.setByte("r" + i, (byte) res[i]); t.setString("w" + i, why[i]); }
    }

    @Override
    protected void restore(NBTTagCompound t) { drawers.read(t);
        entrance = t.hasKey("ent") ? t.getLong("ent") : Long.MIN_VALUE; platform = t.hasKey("plat") ? t.getLong("plat") : Long.MIN_VALUE;
        score = t.hasKey("score") ? t.getInteger("score") : -1; routeLen = t.getInteger("rlen");
        for (int i = 0; i < TEST.length; i++) { res[i] = t.getByte("r" + i); why[i] = t.getString("w" + i); }
    }
}
