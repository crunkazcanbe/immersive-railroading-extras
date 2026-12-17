package com.dogpound.railmap.fac11;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.PacketDcs7;
import com.dogpound.railmap.dcs7.Pg;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Factory Digital Twin Wall (her ChatGPT factory list #26, 12-11): a wall screen 2x1 .. 6x3 blocks that shows a live
 * 3D miniature of the plant round its CENTRE (16 .. 48 blocks each way): the real blocks as voxels, every machine tinted
 * by its state (green RUN, grey STOP, amber FAULT, red E-STOP / TRIP / BURNT) with a status beacon, fire as flickering
 * flame voxels, the AGVs driving and the people walking. Right-click a machine on the wall: its faceplate opens -
 * what it is, its internals (process temperature, progress, bins, telemetry), power, bearing temperature, vibration,
 * wear, lube, run hours, alarms, START / STOP / RESET / E-STOP (START / STOP need the ENGINEER key).
 * Desk: SIZE, RANGE, ROTATE, CENTRE (Signal Wrench: pick the plant's middle, then click CENTRE), ENGINEER key, SCREEN.
 * 12 V + 120 / 240 V AC; no mains = a dark wall.
 */
public class TileTwinWall extends DcsTile {
    public static final int[][] SIZES = {{2, 1}, {3, 2}, {4, 2}, {4, 3}, {6, 3}};
    public static final int[] RANGES = {16, 24, 32, 48};
    public long centre;
    public int rot;
    long sel;
    /** what the client draws: pos, bounds, colour, state, alarm (synced) */
    public NBTTagList twin = new NBTTagList();
    private int twinHash;

    @Override public String wiredName() { return "Digital twin wall " + tag(); }
    @Override protected double watts() { int[] s = size(); return 60 + 45 * s[0] * s[1]; }
    public int[] size() { return SIZES[Math.floorMod(ctl.get("s_size"), SIZES.length)]; }
    public int range() { return RANGES[Math.floorMod(ctl.get("s_range"), RANGES.length)]; }
    public BlockPos centrePos() { return centre == 0 ? pos : BlockPos.fromLong(centre); }
    boolean engineer() { return ctl.get("k_eng") == 1; }
    public long selected() { return sel; }
    /** lit on both sides: the client knows only the synced lamps */
    public boolean lit() { return world != null && world.isRemote ? ctl.get("pwr") == 1 && ctl.get("sup") == 1 : live(); }

    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : twin.tagCount() + " machines on the wall · " + size()[0] + "x" + size()[1] + " · ±" + range() + " blocks"; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("machines", twin.tagCount()); m.put("range", range()); m.put("sel", sel); }

    @Override
    protected void second() {
        if (age % 40 >= 20) return;                                                    // every 2 s
        NBTTagList l = new NBTTagList();
        if (live()) {
            BlockPos c = centrePos();
            int r = range();
            AlarmManager am = AlarmManager.get(world);
            for (Plant p : Plant.scan(world, c, (int) (r * 1.5))) {
                if (Math.abs(p.pos.getX() - c.getX()) > r || Math.abs(p.pos.getZ() - c.getZ()) > r) continue;
                int[] b = p.bounds();
                boolean alm = false;
                AxisAlignedBB box = new AxisAlignedBB(b[0] - 2, b[1] - 2, b[2] - 2, b[3] + 3, b[4] + 3, b[5] + 3);
                for (AlarmManager.Alarm a : am.all()) if (a.active && a.pos != 0) { BlockPos q = BlockPos.fromLong(a.pos); if (box.contains(new net.minecraft.util.math.Vec3d(q.getX() + 0.5, q.getY() + 0.5, q.getZ() + 0.5))) { alm = true; break; } }
                NBTTagCompound t = new NBTTagCompound();
                t.setLong("p", p.pos.toLong()); t.setIntArray("b", b); t.setInteger("c", p.colour()); t.setString("s", p.state()); t.setBoolean("a", alm);
                t.setString("n", p.name());
                l.appendTag(t);
            }
        }
        int h = l.toString().hashCode();
        put("selL", sel != 0);
        text("d_info", live() ? twin.tagCount() + " MCH R" + range() : "");
        if (h != twinHash) { twinHash = h; twin = l; controlsChanged(); }
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("centre")) return null;
        if (pick.distanceSq(pos) > 256 * 256) return "§cToo far (256 blocks)";
        centre = pick.toLong();
        twinHash = 0;
        event("CENTRE = " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who));
        controlsChanged();
        return "§aTwin wall centred on " + pick.getX() + " " + pick.getY() + " " + pick.getZ();
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        int n = switch (id) { case "s_size" -> SIZES.length; case "s_range" -> RANGES.length; default -> 0; };
        if (n == 0) return null;
        ctl.set(id, Math.floorMod(ctl.get(id) + (p != null && p.isSneaking() ? -1 : 1), n));
        twinHash = 0;
        controlsChanged();
        return id.equals("s_size") ? "§eWall " + size()[0] + " x " + size()[1] + " blocks" : "§eShows ±" + range() + " blocks round the centre";
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "rot": rot = (rot + 1) & 3; controlsChanged(); return "§eView from the " + new String[]{"south", "west", "north", "east"}[rot];
            case "centre": return centre == 0 ? "§7Centred on itself - Signal Wrench: pick the plant's middle, then click CENTRE" : "§7Centre " + centrePos().getX() + " " + centrePos().getY() + " " + centrePos().getZ();
            default:
                if (id.startsWith("pick:")) {
                    sel = Long.parseLong(id.substring(5));
                    Plant x = Plant.at(world, BlockPos.fromLong(sel));
                    if (p != null) PacketDcs7.open(p, this, 1);
                    return x == null ? "§7Nothing there" : "§b" + x.fullName();
                }
                if (id.startsWith("fp:")) {
                    Plant x = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
                    if (x == null) return "§cPick a machine on the wall first";
                    String c = id.substring(3);
                    if ((c.equals("start") || c.equals("stop")) && !engineer()) return "§cRemote START / STOP needs the ENGINEER key";
                    event(x.name() + " " + c.toUpperCase(Locale.ROOT) + " from the twin (" + who(p) + ")");
                    return x.command(c, p);
                }
                if (id.startsWith("sel:")) { sel = Long.parseLong(id.substring(4)); jump = true; return ""; }
                return null;
        }
    }

    boolean jump;

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        if (jump) { jump = false; page = 1; }
        Pg s = new Pg("Digital Twin Wall " + tag(), Recorder.clock(world, world.getTotalWorldTime()), page, "PLANT", "FACEPLATE", "EVENTS");
        Plant x = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
        switch (page) {
            case 1 -> { if (x == null) s.line("§7Right-click a machine on the wall, or pick one on PLANT"); else x.faceplate(s, world); }
            case 2 -> { for (String e : log) s.line("§7" + e); }
            default -> {
                BlockPos c = centrePos();
                s.line("§7Centre §f" + c.getX() + " " + c.getY() + " " + c.getZ() + "§7 · ±" + range() + " blocks · " + twin.tagCount() + " machines - click one");
                for (int i = 0; i < twin.tagCount() && i < 36; i++) {
                    NBTTagCompound t = twin.getCompoundTagAt(i);
                    s.box(1 + (i % 6) * 16.5, 2 + (i / 6) * 8, 15.5, 7, t.getInteger("c"), t.getString("n").replaceAll(" -?\\d+,-?\\d+$", "") + "/" + t.getString("s") + (t.getBoolean("a") ? " ALM" : ""), "sel:" + t.getLong("p"));
                }
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) { t.setLong("centre", centre); t.setInteger("rot", rot); t.setLong("sel", sel); t.setTag("twin", twin); }

    @Override
    protected void restore(NBTTagCompound t) { centre = t.getLong("centre"); rot = t.getInteger("rot"); sel = t.getLong("sel"); twin = t.getTagList("twin", 10); }

    @Override
    public AxisAlignedBB getRenderBoundingBox() { return INFINITE_EXTENT_AABB; }
}
