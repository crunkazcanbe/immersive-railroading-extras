package com.dogpound.railmap.room7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.RailwayData;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import java.util.*;

/**
 * Regional Operations Wall (#11): 1 x 1 wall screen tiles; tiles side by side facing the same way join into one video
 * wall up to 6 wide x 4 high. The bottom-left tile (as you face it) is the wall controller: it needs 12 V and mains,
 * and feeds the others over the wall's own bus. One picture across the whole wall, four modes (MODE on any tile):
 * <ul>
 *   <li>OVERVIEW - one panel per tile per region (each dispatcher territory, or the whole network): dispatcher, live
 *   trains (moving / held / late), each line's status (GOOD SERVICE ... SUSPENDED), disruptions, power, alarms;</li>
 *   <li>LINES - every line's status board; ALARMS - the live alarm list; REGION - one region in detail with its trains
 *   (PREV / NEXT pick it).</li>
 * </ul>
 * Its own alarm lamp flashes for unacknowledged alarms (ACK on the wall acks the control room's). SCREEN opens the
 * full pages on a hand terminal.
 */
public class TileOpsWall extends InfraTile implements PacketOps6.Screen {
    static final String[] MODES = {"OVERVIEW", "LINES", "ALARMS", "REGION"};
    public static final int MAX_W = 6, MAX_H = 4;

    public TileOpsWall() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    public EnumFacing facing() { return controlFacing(); }

    // ---- the wall ---------------------------------------------------------------------------------------------------
    /** {masterX, masterY, masterZ, cols, rows, myCol, myRow} - a lone tile is its own 1 x 1 wall */
    public static int[] wall(IBlockAccess w, BlockPos p) {
        TileEntity me = w.getTileEntity(p);
        int[] lone = {p.getX(), p.getY(), p.getZ(), 1, 1, 0, 0};
        if (!(me instanceof TileOpsWall m) || m.getWorld() == null) return lone;
        EnumFacing f = m.facing(), right = f.rotateYCCW();
        int left = 0, down = 0;
        while (left < MAX_W - 1 && same(w, p.offset(right.getOpposite(), left + 1), f)) left++;
        while (down < MAX_H - 1 && same(w, p.offset(right.getOpposite(), left).down(down + 1), f)) down++;
        BlockPos o = p.offset(right.getOpposite(), left).down(down);
        int cols = 1, rows = 1;
        while (cols < MAX_W && same(w, o.offset(right, cols), f)) cols++;
        while (rows < MAX_H && same(w, o.up(rows), f)) rows++;
        for (int c = 0; c < cols; c++) for (int r = 0; r < rows; r++) if (!same(w, o.offset(right, c).up(r), f)) return lone;
        if (left >= cols || down >= rows) return lone;
        return new int[]{o.getX(), o.getY(), o.getZ(), cols, rows, left, down};
    }

    private static boolean same(IBlockAccess w, BlockPos q, EnumFacing f) { return w.getTileEntity(q) instanceof TileOpsWall o && o.facing() == f; }

    public TileOpsWall master() {
        int[] wl = wall(world, pos);
        return world.getTileEntity(new BlockPos(wl[0], wl[1], wl[2])) instanceof TileOpsWall m ? m : this;
    }

    public boolean isMaster() { return master() == this; }

    /** the tiles take their 12 V and mains from the controller tile over the wall bus */
    @Override public boolean powered() { TileOpsWall m = world == null ? this : master(); return m == this ? term.powered() : m.powered(); }
    @Override public boolean live() { TileOpsWall m = world == null ? this : master(); return m == this ? super.live() : m.live(); }

    @Override public String wiredName() { return "Operations wall " + pos.getX() + "," + pos.getY() + "," + pos.getZ(); }
    @Override public String gearState() {
        if (!isMaster()) { BlockPos m = master().getPos(); return "wall tile - fed by the controller at " + m.getX() + "," + m.getY() + "," + m.getZ(); }
        int[] wl = wall(world, pos);
        return !powered() ? "dark - no 12 V" : !live() ? "dark - " + mains.what : wl[3] + " x " + wl[4] + " wall · " + MODES[mode()];
    }
    @Override public int wiredLamp() { return isMaster() && !live() ? 3 : 1; }

    int mode() { return Math.floorMod(ctl.get("mode"), MODES.length); }

    @Override
    public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(pos.add(-MAX_W, -1, -MAX_W), pos.add(MAX_W + 1, MAX_H + 1, MAX_W + 1)); }

    // ---- server -----------------------------------------------------------------------------------------------------
    @Override
    protected void serverTick() {
        if (age % 20 != 1) return;
        if (!isMaster()) { put("pwr", powered()); put("alm", master().ctl.get("alm") == 1); return; }
        int[] wl = wall(world, pos);
        mainsTick(live() ? 90 * wl[3] * wl[4] : 3);
        boolean on = live();
        int unacked = 0;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all()) if (a.active && !a.acked) unacked++;
        put("pwr", powered());
        put("alm", on && unacked > 0 && world.getTotalWorldTime() / 20 % 2 == 0);
        put("cols", wl[3]); put("rows", wl[4]);
        if (age % 40 != 1 && ctl.vals.containsKey("built")) return;
        put("built", 1);
        List<List<String>> bands = on ? build(wl[3], wl[4]) : new ArrayList<>();
        for (int r = 0; r < MAX_H; r++) text("b" + r, r < bands.size() ? String.join("\n", bands.get(r)) : "");
    }

    @Override protected boolean keepTextUnpowered() { return false; }

    List<Room.Region> regions() {
        Room7Data d = Room7Data.get(world);
        List<Room.Region> l = new ArrayList<>();
        for (Room7Data.Territory t : d.territories) l.add(Room.region(world, t));
        if (l.isEmpty()) l.add(Room.region(world, null));
        else { Room.Region net = Room.region(world, null); net.name = "WHOLE NETWORK"; l.add(net); }
        return l;
    }

    static String hex(int c) { return String.format(Locale.ROOT, "%06X", c & 0xFFFFFF); }

    /** the wall's picture: per band (tile row, top first) its text lines; '#' = header bar, TAB splits tile cells, '^RRGGBB' = cell colour stripe */
    List<List<String>> build(int cols, int rows) {
        List<List<String>> bands = new ArrayList<>();
        for (int r = 0; r < rows; r++) bands.add(new ArrayList<>());
        int trains = RailwayData.get(world).trains().size(), alarms = 0;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all()) if (a.active) alarms++;
        bands.get(0).add("#REGIONAL OPERATIONS  " + MODES[mode()] + "  " + Recorder.clock(world, world.getTotalWorldTime()) + "  " + trains + " TRAINS  " + alarms + " ALARMS");
        List<Room.Region> regs = regions();
        int per = 9;                                                                          // text lines a band holds
        switch (mode()) {
            case 1, 2, 3 -> {
                List<String> rowsTxt = new ArrayList<>();
                if (mode() == 1) {
                    Map<String, String> all = new TreeMap<>();
                    for (Room.Region g : regs) for (Map.Entry<String, String> e : g.lines.entrySet()) {
                        String had = all.get(e.getKey());
                        if (had == null || severity(e.getValue()) > severity(had)) all.put(e.getKey(), e.getValue());
                    }
                    for (Map.Entry<String, String> e : all.entrySet()) rowsTxt.add("§f" + pad(e.getKey().toUpperCase(Locale.ROOT), 18) + Room.code(e.getValue()) + e.getValue());
                    if (all.isEmpty()) rowsTxt.add("§7NO LINES SET UP");
                } else if (mode() == 2) {
                    for (AlarmManager.Alarm a : AlarmManager.get(world).all()) {
                        if (!a.active && a.acked) continue;
                        String c = a.acked ? "§7" : a.sev == AlarmManager.Sev.CRITICAL || a.sev == AlarmManager.Sev.MAJOR ? "§c" : "§e";
                        rowsTxt.add(c + Recorder.clock(world, a.last) + " " + a.sev + " " + a.text.toUpperCase(Locale.ROOT));
                    }
                    if (rowsTxt.isEmpty()) rowsTxt.add("§aNO ALARMS");
                } else {
                    Room.Region g = regs.get(Math.floorMod(ctl.get("reg"), regs.size()));
                    Room7Data d = Room7Data.get(world);
                    rowsTxt.add("^" + hex(g.colour) + "§f§l" + g.name.toUpperCase(Locale.ROOT) + "  §7" + (g.dispatcher.isEmpty() ? "§cUNSTAFFED" : "DISP §f" + g.dispatcher.toUpperCase(Locale.ROOT)) + (g.pending ? "  §eHANDOVER PENDING" : ""));
                    rowsTxt.add("§7TRAINS §f" + g.trains + " §7MOVING §f" + g.moving + " §7HELD §e" + g.held + " §7LATE §c" + g.late + "  §7INCIDENTS §c" + g.incidents + "  §7" + Room.power(g) + "  §7ALARMS §f" + g.alarms);
                    for (Map.Entry<String, String> e : g.lines.entrySet()) rowsTxt.add("§f" + pad(e.getKey().toUpperCase(Locale.ROOT), 18) + Room.code(e.getValue()) + e.getValue());
                    for (String n : g.notes) rowsTxt.add("§c" + n.toUpperCase(Locale.ROOT));
                    Room7Data.Territory t = null;
                    for (Room7Data.Territory x : d.territories) if (x.name.equals(g.name)) t = x;
                    for (RailwayData.AutoTrain a : RailwayData.get(world).trains().values()) {
                        Locomotive l = Autopilot.find(world, a.loco);
                        if (l == null || t != null && !t.contains(l.getPosition().x, l.getPosition().z)) continue;
                        Autopilot.Run r = Autopilot.run(a.loco);
                        int late = Regulation.late(world, a.loco);
                        rowsTxt.add("§b" + pad(Regulation.label(a).toUpperCase(Locale.ROOT), 14) + "§f" + pad(a.line.toUpperCase(Locale.ROOT), 10) + (late > Room7Config.lateS ? "§c+" + late + "S " : "§a OK  ") + "§7" + (r == null ? "" : r.status.toUpperCase(Locale.ROOT)));
                    }
                }
                int i = 0;
                for (int r = 0; r < rows; r++) {
                    int cap = r == 0 ? per - 1 : per;
                    for (int k = 0; k < cap && i < rowsTxt.size(); k++) bands.get(r).add(rowsTxt.get(i++));
                }
                if (i < rowsTxt.size()) { List<String> last = bands.get(rows - 1); if (!last.isEmpty()) last.set(last.size() - 1, "§7... " + (rowsTxt.size() - i + 1) + " MORE (SCREEN)"); }
            }
            default -> {
                for (int r = 0; r < rows; r++) {
                    List<List<String>> cells = new ArrayList<>();
                    for (int c = 0; c < cols; c++) {
                        int idx = r * cols + c;
                        List<String> cell = new ArrayList<>();
                        if (idx < regs.size()) {
                            Room.Region g = regs.get(idx);
                            if (idx == cols * rows - 1 && regs.size() > cols * rows) { cell.add("§7+" + (regs.size() - idx) + " MORE REGIONS"); cell.add("§7MODE: REGION"); }
                            else {
                                cell.add("^" + hex(g.colour) + "§f§l" + g.name.toUpperCase(Locale.ROOT));
                                cell.add(g.dispatcher.isEmpty() ? (g.name.contains("NETWORK") ? "§7" + regs.size() + " REGIONS" : "§cUNSTAFFED") : "§7DISP §f" + g.dispatcher.toUpperCase(Locale.ROOT) + (g.pending ? " §eHO" : ""));
                                cell.add("§7TRN §f" + g.trains + " §7MOV §f" + g.moving + " §eH" + g.held + " §cL" + g.late);
                                int n = 0;
                                for (Map.Entry<String, String> e : g.lines.entrySet()) {
                                    if (n++ >= 3) { cell.add("§7+" + (g.lines.size() - 3) + " LINES"); break; }
                                    cell.add(Room.code(e.getValue()) + "■ §f" + e.getKey().toUpperCase(Locale.ROOT) + " " + Room.code(e.getValue()) + shortStatus(e.getValue()));
                                }
                                cell.add(g.incidents > 0 ? "§c" + g.incidents + " DISRUPTIONS" : "§aNO DISRUPTIONS");
                                cell.add((g.powerFaults > 0 ? "§c" : g.gridNodes == 0 ? "§7" : "§a") + Room.power(g));
                                cell.add(g.unacked > 0 ? "§c" + g.alarms + " ALARMS " + g.unacked + " NEW" : g.alarms > 0 ? "§e" + g.alarms + " ALARMS" : "§aNO ALARMS");
                            }
                        }
                        cells.add(cell);
                    }
                    int h = 0;
                    for (List<String> c : cells) h = Math.max(h, c.size());
                    for (int k = 0; k < h && k < (r == 0 ? per - 1 : per); k++) {
                        StringBuilder b = new StringBuilder();
                        for (int c = 0; c < cols; c++) { if (c > 0) b.append('\t'); b.append(k < cells.get(c).size() ? cells.get(c).get(k) : ""); }
                        bands.get(r).add(b.toString());
                    }
                }
            }
        }
        return bands;
    }

    static int severity(String s) { return switch (s) { case "GOOD SERVICE" -> 0; case "NO SERVICE" -> 1; case "MINOR DELAYS" -> 2; case "SEVERE DELAYS" -> 3; case "PART SUSPENDED" -> 4; default -> 5; }; }
    static String shortStatus(String s) { return switch (s) { case "GOOD SERVICE" -> "GOOD"; case "MINOR DELAYS" -> "MINOR"; case "SEVERE DELAYS" -> "SEVERE"; case "PART SUSPENDED" -> "PART SUSP"; case "NO SERVICE" -> "NO SVC"; default -> "SUSP"; }; }
    static String pad(String s, int n) { StringBuilder b = new StringBuilder(s.length() > n - 1 ? s.substring(0, n - 1) : s); while (b.length() < n) b.append(' '); return b.toString(); }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        TileOpsWall m = master();
        if (m != this) { String r = IControlled.operate(m, id, p); return r == null ? "" : r; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "ack": {                                                                 // a staffed territory's alarms are its dispatcher's to acknowledge
                Room7Data d = Room7Data.get(world);
                int n = 0, skipped = 0;
                for (AlarmManager.Alarm a : AlarmManager.get(world).all()) {
                    if (a.acked) continue;
                    BlockPos q = BlockPos.fromLong(a.pos);
                    Room7Data.Territory t = a.pos == 0 ? null : d.territoryAt(q.getX(), q.getZ());
                    if (Room7Config.territoryPermissions && t != null && p != null && !t.mayAct(p.getName())) { skipped++; continue; }
                    AlarmManager.get(world).ack(a.id, who(p));
                    n++;
                }
                return "§7" + n + " alarms acknowledged at the wall" + (skipped > 0 ? " §e(" + skipped + " belong to other dispatchers' territories)" : "");
            }
            default: break;
        }
        if (!live()) return !powered() ? "§cWall dark - no 12 V at the controller tile" : "§cWall dark - " + mains.what;
        switch (id) {
            case "mode": ctl.set("mode", (mode() + 1) % MODES.length); ctl.vals.remove("built"); return "§eWall: " + MODES[mode()];
            case "prev": case "next": {
                List<Room.Region> regs = regions();
                ctl.set("reg", Math.floorMod(ctl.get("reg") + (id.equals("next") ? 1 : -1), regs.size()));
                ctl.set("mode", 3); ctl.vals.remove("built");
                return "§eRegion: " + regs.get(ctl.get("reg")).name;
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        TileOpsWall m = master();
        List<Room.Region> regs = m.regions();
        Scr s = new Scr("Regional Operations Wall", m.live() ? "§a" + MODES[m.mode()] : "§cDARK", page, "REGIONS", "LINES", "ALARMS");
        switch (page) {
            case 1 -> {
                for (Room.Region g : regs) {
                    s.line("§b" + g.name);
                    for (Map.Entry<String, String> e : g.lines.entrySet()) s.line("   §f" + e.getKey() + "  " + Room.code(e.getValue()) + e.getValue());
                }
            }
            case 2 -> {
                for (AlarmManager.Alarm a : AlarmManager.get(world).all()) if (a.active || !a.acked) s.line((a.acked ? "§7" : "§c") + Recorder.clock(world, a.last) + " " + a.sev + " " + a.text);
                s.button("ack", "ACK ALL", Scr.AMBER);
            }
            default -> {
                for (Room.Region g : regs) s.line(String.format(Locale.ROOT, "§f%-16s §7%-12s §ftrains %d (held %d, late %d)  §7incidents %d  %s  §7alarms %d",
                        TileRegDesk.trim(g.name, 16), g.dispatcher.isEmpty() ? "unstaffed" : g.dispatcher, g.trains, g.held, g.late, g.incidents, Room.power(g), g.alarms));
                s.button("mode", "WALL MODE", Scr.BLUE).button("prev", "< REGION", Scr.GREY).button("next", "REGION >", Scr.GREY).button("ack", "ACK ALL", Scr.AMBER);
            }
        }
        return s.build();
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return IControlled.operate(this, a, p); }
    @Override protected void store(NBTTagCompound t) {}
    @Override protected void restore(NBTTagCompound t) {}
}
