package com.dogpound.railmap.big7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.api.Transport;
import com.dogpound.railmap.auto.RailwayData;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.industry.IndustryLink;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.modelrail.ModelRailRegistry;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.server.StationData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * 3D Railway Digital Twin (batch 7 #111): a three-wide control desk at the front edge of a 2x2 .. 4x4 block of Model
 * Railway Table sections (the multiblock). The table shows a live 3D miniature of the REAL network: every track chain at
 * its true height (exaggerated with HEIGHT), the moving trains in their line colours, stations, substations / converters
 * coloured green -> amber -> red by their real load, and every factory that reports to the grid. ROTATE (45° steps),
 * ZOOM (1-16x), PAN, HOME, CENTRE on the selected item, FOLLOW a selected train. Right-click the table to pick the
 * nearest item; PREV / NEXT step through them. The desk displays and the paged screen show what it is: a train's line,
 * destination, speed and cargo, a substation's load, kVA and level, a factory's kW and supply, a station's trains.
 * A substation over 100 % raises a standing POWER alarm. 12 V control + 120 / 240 V mains (the projector and the
 * table lighting); no 12 V = dark desk, no mains = the table goes dark.
 */
public class TileTwin extends P7Tile {
    public static final String[] KIND = {"STATION", "SUBSTATION", "FACTORY", "TRAIN"};
    public static final int[] ZOOM = {1, 2, 4, 8, 16};

    public int tw, td, tl;
    public boolean tableOk;
    /** synced: minX minY minZ maxX maxY maxZ of the railway */
    public int[] bounds = new int[6];
    /** synced: track points (x - minX) << 16 | (z - minZ), -1 = new chain; heights in trkY (y - minY, 0..255) */
    public int[] trk = new int[0];
    public byte[] trkY = new byte[0];
    /** synced: kind, x, y, z, value (load % / kW / km/h), colour per item (6 ints) */
    public int[] objs = new int[0];
    public int selIdx = -1;
    public double cx, cz;
    public boolean viewSet;

    private final List<Obj> list = new ArrayList<>();
    private String selKey = "";
    private int trkHash;

    static final class Obj { int kind, x, y, z, val, col; String key, name, info; }

    public TileTwin() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Digital twin " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "projector supply: " + mains.what : !tableOk ? "no table (2x2-4x4 Model Railway Table behind)" : list.size() + " items, " + chains() + " track chains"; }

    int chains() { int n = 0; for (int v : trk) if (v == -1) n++; return n; }
    public boolean shows() { return live() && tableOk; }
    public int rot() { return ctl.get("s_rot"); }
    public int zoom() { return ZOOM[Math.min(ZOOM.length - 1, ctl.get("s_zoom"))]; }
    public int hgt() { return new int[]{1, 2, 4, 8}[Math.min(3, ctl.get("s_hgt"))]; }
    /** layer switches: position 0 = ON (the default) */
    public boolean layer(String id) { return ctl.get(id) == 0; }

    // ---- the table (same rules as the model railway desk: sections behind the desk) ------------------------------------
    public EnumFacing back() { return controlFacing().getOpposite(); }
    public EnumFacing right() { return back().rotateY(); }
    public BlockPos tableBlock(int i, int j) { return pos.offset(back(), 1 + j).offset(right(), i - tl); }
    static boolean isTable(World w, BlockPos p) { return w.getBlockState(p).getBlock() == ModelRailRegistry.table; }

    void detectTable() {
        BlockPos s = pos.offset(back());
        if (!isTable(world, s)) { setTable(false, 0, 0, 0); return; }
        int l = 0, r = 0;
        while (l < 3 && isTable(world, s.offset(right().getOpposite(), l + 1))) l++;
        while (r < 3 && isTable(world, s.offset(right(), r + 1))) r++;
        int ntl = Math.min(l, 3), ntw = Math.min(4, ntl + r + 1), ntd = 0;
        outer:
        for (int j = 0; j < 4; j++) {
            for (int i = 0; i < ntw; i++) if (!isTable(world, s.offset(back(), j).offset(right(), i - ntl))) break outer;
            ntd = j + 1;
        }
        setTable(ntw >= 2 && ntd >= 2, ntw, ntd, ntl);
    }

    private void setTable(boolean ok, int w, int d, int l) {
        if (ok == tableOk && (!ok || w == tw && d == td && l == tl)) return;
        tableOk = ok; tw = w; td = d; tl = l;
        event(ok ? "TABLE " + w + "x" + d + " sections found" : "TABLE lost - twin dark");
        controlsChanged();
    }

    public boolean owns(BlockPos p) {
        if (!tableOk) return false;
        for (int j = 0; j < td; j++) for (int i = 0; i < tw; i++) if (tableBlock(i, j).equals(p)) return true;
        return false;
    }

    /** world-space centre and half sizes of the table top */
    public double[] tableRect() {
        BlockPos a = tableBlock(0, 0), b = tableBlock(tw - 1, td - 1);
        double x0 = Math.min(a.getX(), b.getX()), x1 = Math.max(a.getX(), b.getX()) + 1, z0 = Math.min(a.getZ(), b.getZ()), z1 = Math.max(a.getZ(), b.getZ()) + 1;
        return new double[]{(x0 + x1) / 2, (z0 + z1) / 2, (x1 - x0) / 2 - 0.06, (z1 - z0) / 2 - 0.06};
    }

    // ---- the view: real world <-> table ---------------------------------------------------------------------------------------
    /** blocks of table per block of railway */
    public double scale() {
        double span = Math.max(16, Math.max(bounds[3] - bounds[0], bounds[5] - bounds[2]));
        return Math.min(tw, td) * 0.9 / span * zoom();
    }

    /** the view angle: world north toward the far edge of the table, then ROTATE */
    public double angle() {
        EnumFacing b = back();
        return Math.atan2(b.getXOffset(), -b.getZOffset()) + rot() * Math.PI / 4;
    }

    /** real world x,z -> offset from the table centre (blocks) */
    public double[] toTable(double x, double z) {
        double s = scale(), a = angle(), dx = (x - cx) * s, dz = (z - cz) * s;
        return new double[]{dx * Math.cos(a) - dz * Math.sin(a), dx * Math.sin(a) + dz * Math.cos(a)};
    }

    /** offset from the table centre -> real world x,z */
    public double[] toWorld(double tx, double tz) {
        double s = scale(), a = -angle();
        return new double[]{(tx * Math.cos(a) - tz * Math.sin(a)) / s + cx, (tx * Math.sin(a) + tz * Math.cos(a)) / s + cz};
    }

    /** height above the table top for a real y */
    public double toHeight(double y) { return Math.min(1.4, Math.max(0, (y - bounds[1]) * scale() * hgt())); }

    // ---- data -------------------------------------------------------------------------------------------------------------------
    @Override
    protected void serverTick() {
        if (age % 40 == 3) detectTable();
        if (age % 20 == 5) mainsTick(shows() ? 450 : live() ? 60 : 0);
        boolean on = shows();
        if (on && age % 200 == 7) track();
        if (on && age % 20 == 9) { items(); follow(); }
        if (age % 10 != 2) return;
        Obj s = sel();
        double maxLoad = 0; int moving = 0, overloads = 0;
        for (Obj o : list) {
            if (o.kind == 1) { maxLoad = Math.max(maxLoad, o.val); if (o.val > 100) overloads++; }
            if (o.kind == 3 && o.val > 1) moving++;
        }
        put("pwr", powered()); put("sup", live()); put("tbl", powered() && tableOk); put("live", on && trk.length > 0);
        put("ovl", on && overloads > 0); put("fol", on && ctl.get("k_follow") == 1 && s != null && s.kind == 3);
        for (int i = 0; i < 5; i++) put("ly" + i, on && layer("s_l" + i));
        put("g_load", on ? (int) Math.min(150, maxLoad) : 0); put("g_trn", on ? moving : 0);
        text("d_sel", on ? s == null ? "NO SELECTION" : KIND[s.kind] + " " + s.name : "");
        text("d_info", on && s != null ? s.info : "");
        text("d_view", on ? String.format(Locale.ROOT, "ROT %d ZOOM %dX HGT %dX", rot() * 45, zoom(), hgt()) : "");
        text("d_cnt", on ? count(3) + " TRAINS " + count(0) + " STNS " + count(1) + " SUBS " + count(2) + " FACT" : "");
        standing("ovl", on && overloads > 0, AlarmManager.Cat.POWER, AlarmManager.Sev.MINOR, "TWIN " + at() + ": " + overloads + " substation(s) over 100 % load");
    }

    int count(int k) { int n = 0; for (Obj o : list) if (o.kind == k) n++; return n; }

    Obj sel() { return selIdx >= 0 && selIdx < list.size() ? list.get(selIdx) : null; }

    private void track() {
        List<float[]> chains = new ArrayList<>();
        for (com.dogpound.railmap.graph.RailNetwork n : com.dogpound.railmap.web.TrainMapFeed.networks(world)) chains.addAll(com.dogpound.railmap.graph.Chains.build(n));
        int pts = 0;
        float nx = Float.MAX_VALUE, ny = Float.MAX_VALUE, nz = Float.MAX_VALUE, xx = -Float.MAX_VALUE, xy = -Float.MAX_VALUE, xz = -Float.MAX_VALUE;
        for (float[] c : chains) for (int i = 0; i + 2 < c.length; i += 3) {
            pts++; nx = Math.min(nx, c[i]); ny = Math.min(ny, c[i + 1]); nz = Math.min(nz, c[i + 2]); xx = Math.max(xx, c[i]); xy = Math.max(xy, c[i + 1]); xz = Math.max(xz, c[i + 2]);
        }
        int[] nb = chains.isEmpty() ? new int[6] : new int[]{(int) Math.floor(nx), (int) Math.floor(ny), (int) Math.floor(nz), (int) Math.ceil(xx), (int) Math.ceil(xy), (int) Math.ceil(xz)};
        int stride = Math.max(1, pts / Math.max(200, Big7Config.twinPoints));   // ponytail: plain decimation, raise twinPoints for detail
        List<Integer> out = new ArrayList<>();
        List<Byte> ys = new ArrayList<>();
        for (float[] c : chains) {
            if (c.length < 6) continue;
            out.add(-1); ys.add((byte) 0);
            for (int i = 0; i + 2 < c.length; i += 3 * stride) { out.add(pack(c[i], c[i + 2], nb)); ys.add((byte) Math.min(255, Math.max(0, Math.round(c[i + 1] - nb[1])))); }
            int e = c.length - 3;
            out.add(pack(c[e], c[e + 2], nb)); ys.add((byte) Math.min(255, Math.max(0, Math.round(c[e + 1] - nb[1]))));
        }
        int[] nt = out.stream().mapToInt(Integer::intValue).toArray();
        byte[] ny2 = new byte[ys.size()];
        for (int i = 0; i < ny2.length; i++) ny2[i] = ys.get(i);
        int h = Arrays.hashCode(nt) * 31 + Arrays.hashCode(ny2) + Arrays.hashCode(nb);
        if (!viewSet && !chains.isEmpty()) { cx = (nb[0] + nb[3]) / 2.0; cz = (nb[2] + nb[5]) / 2.0; viewSet = true; }
        if (h == trkHash) return;
        trkHash = h; bounds = nb; trk = nt; trkY = ny2;
        note("TRACK refreshed: " + chains.size() + " chains, " + nt.length + " points shown");
        controlsChanged();
    }

    static int pack(double x, double z, int[] b) {
        int px = (int) Math.round(Math.max(0, Math.min(65534, x - b[0]))), pz = (int) Math.round(Math.max(0, Math.min(65535, z - b[2])));
        return px << 16 | pz;
    }

    private void items() {
        List<Obj> out = new ArrayList<>();
        for (Map.Entry<Long, String> e : StationData.get(world).names().entrySet()) {
            BlockPos p = BlockPos.fromLong(e.getKey());
            Obj o = obj(0, "S" + e.getKey(), e.getValue(), p.getX(), p.getY(), p.getZ(), 0, 0x8ad4ff);
            int near = 0;
            for (Transport.Vehicle v : Transport.vehicles(world)) if (p.distanceSq(v.x, v.y, v.z) < 60 * 60) near++;
            o.val = near; o.info = near + " TRAINS WITHIN 60 M";
            out.add(o);
        }
        GridData d = GridData.get(world);
        for (Map.Entry<Long, GridData.Node> e : d.nodes().entrySet()) {
            GridData.Node n = e.getValue();
            if (n.kind != GridKind.TRANSFORMER && n.kind != GridKind.RECTIFIER && n.kind != GridKind.TRACTION && n.kind != GridKind.INVERTER) continue;
            BlockPos p = BlockPos.fromLong(e.getKey());
            GridData.Net net = d.netOf(p);
            int pct = net == null || n.kva <= 0 ? 0 : (int) Math.round(net.sVA / (n.kva * 1000.0) * 100);
            Obj o = obj(1, "G" + e.getKey(), n.kind.label, p.getX(), p.getY(), p.getZ(), pct, 0);
            o.info = String.format(Locale.ROOT, "LOAD %d%% OF %d KVA %s%s", pct, n.kva, n.level.isEmpty() ? "" : n.level, n.burnt ? " BURNT" : n.hot ? " HOT" : "");
            out.add(o);
            if (out.size() > 400) break;
        }
        for (IndustryLink.Load l : IndustryLink.loads(world)) {
            Obj o = obj(2, "F" + l.pos.toLong(), l.name, l.pos.getX(), l.pos.getY(), l.pos.getZ(), (int) Math.round(l.kw), 0xd0a060);
            o.info = String.format(Locale.ROOT, "%.0f KW %s %s", l.kw, l.state, l.supply);
            out.add(o);
        }
        Map<String, Integer> col = new HashMap<>();
        for (RailwayData.Line ln : RailwayData.get(world).lines().values()) col.put(ln.name, ln.color);
        int trains = 0;
        for (Transport.Vehicle v : Transport.vehicles(world)) {
            Obj o = obj(3, "T" + v.id, v.name.isEmpty() ? v.id : v.name, (int) Math.floor(v.x), (int) Math.floor(v.y), (int) Math.floor(v.z), (int) Math.round(v.speedKmh), col.getOrDefault(v.line, v.speedKmh > 1 ? 0xFF7AC6 : 0xC0C0C0));
            o.info = String.format(Locale.ROOT, "%s%.0f KM/H %s%s", v.line.isEmpty() ? "" : v.line + " ", v.speedKmh, v.destination.isEmpty() ? "" : "TO " + v.destination + " ", v.fillPct >= 0 ? v.fillPct + "% LOADED" : v.status);
            out.add(o);
            if (++trains >= 96) break;
        }
        list.clear(); list.addAll(out);
        selIdx = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).key.equals(selKey)) selIdx = i;
        int[] no = new int[list.size() * 6];
        for (int i = 0; i < list.size(); i++) { Obj o = list.get(i); System.arraycopy(new int[]{o.kind, o.x, o.y, o.z, o.val, o.col}, 0, no, i * 6, 6); }
        if (!Arrays.equals(no, objs)) { objs = no; controlsChanged(); }
    }

    private static Obj obj(int kind, String key, String name, int x, int y, int z, int val, int col) {
        Obj o = new Obj(); o.kind = kind; o.key = key; o.name = name.toUpperCase(Locale.ROOT); o.x = x; o.y = y; o.z = z; o.val = val; o.col = col; o.info = ""; return o;
    }

    private void follow() {
        Obj s = sel();
        if (ctl.get("k_follow") != 1 || s == null || s.kind != 3) return;
        if (Math.abs(cx - s.x) + Math.abs(cz - s.z) > 1) { cx = s.x; cz = s.z; controlsChanged(); }
    }

    void select(int i, String how) {
        if (list.isEmpty()) return;
        selIdx = Math.floorMod(i, list.size());
        Obj o = list.get(selIdx);
        selKey = o.key;
        note("SELECT " + KIND[o.kind] + " " + o.name + " (" + how + ")");
        controlsChanged();
    }

    /** a right-click on one of my table sections: pick the nearest item to that spot */
    public String clickTable(double hx, double hz, EntityPlayer p) {
        if (!shows()) return "§7The twin is dark (" + gearState() + ")";
        double[] r = tableRect();
        double tx = hx - r[0], tz = hz - r[1];
        int best = -1; double bd = 0.5 * 0.5;
        for (int i = 0; i < list.size(); i++) {
            Obj o = list.get(i);
            if (!layer("s_l" + (o.kind == 3 ? 1 : o.kind == 0 ? 2 : o.kind == 1 ? 3 : 4))) continue;
            double[] t = toTable(o.x + 0.5, o.z + 0.5);
            double d = (t[0] - tx) * (t[0] - tx) + (t[1] - tz) * (t[1] - tz);
            if (d < bd) { bd = d; best = i; }
        }
        if (best < 0) {
            double[] w = toWorld(tx, tz);
            return String.format(Locale.ROOT, "§7Nothing there - that spot is the real railway near %.0f, %.0f", w[0], w[1]);
        }
        select(best, "picked on the table by " + who(p));
        Obj o = list.get(best);
        return "§b" + KIND[o.kind] + " " + o.name + " §7" + o.info;
    }

    // ---- controls -----------------------------------------------------------------------------------------------------------
    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "s_rot": case "s_zoom": case "s_hgt": case "s_l0": case "s_l1": case "s_l2": case "s_l3": case "s_l4": case "k_follow": return null;   // knobs turn by themselves; the client redraws
        }
        if (!powered()) return "§cNo 12 V - desk dark";
        double step = Math.max(4, Math.max(bounds[3] - bounds[0], bounds[5] - bounds[2]) / 4.0 / zoom());
        double a = angle();
        switch (id) {
            case "prev": select(selIdx - 1, "PREV"); return selMsg();
            case "next": select(selIdx + 1, "NEXT"); return selMsg();
            case "ctr": { Obj s = sel(); if (s == null) return "§7Select something first"; cx = s.x; cz = s.z; controlsChanged(); return "§7Centred on " + s.name; }
            case "home": cx = (bounds[0] + bounds[3]) / 2.0; cz = (bounds[2] + bounds[5]) / 2.0; ctl.set("s_zoom", 0); ctl.set("s_rot", 0); controlsChanged(); return "§7Whole network";
            case "pn", "ps", "pe", "pw": {
                // pan in the operator's view: "far" = up the table
                double vx = id.equals("pe") ? 1 : id.equals("pw") ? -1 : 0, vz = id.equals("pn") ? -1 : id.equals("ps") ? 1 : 0;
                double[] o = toWorld(0, 0);
                EnumFacing b = back();
                // table "far" direction is back(); "right" is right(); turn the operator vector into table space then world space
                double tx = -vz * b.getXOffset() + vx * right().getXOffset(), tz = -vz * b.getZOffset() + vx * right().getZOffset();
                double[] w = toWorld(tx, tz);
                cx += (w[0] - o[0]) / Math.hypot(w[0] - o[0], w[1] - o[1] + 1e-9) * step; cz += (w[1] - o[1]) / Math.hypot(w[0] - o[0], w[1] - o[1] + 1e-9) * step;
                controlsChanged();
                return null;
            }
            default: return null;
        }
    }

    String selMsg() { Obj s = sel(); return s == null ? "§7Nothing on the twin yet" : "§b" + KIND[s.kind] + " " + s.name + " §7" + s.info; }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("3D Railway Digital Twin " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO MAINS" : !tableOk ? "§eNO TABLE" : "§aLIVE", page, "SELECTED", "SUBSTATIONS", "TRAINS", "LOG");
        switch (page) {
            case 1 -> {
                List<Obj> subs = new ArrayList<>();
                for (Obj o : list) if (o.kind == 1) subs.add(o);
                subs.sort((x, y) -> y.val - x.val);
                for (Obj o : subs.subList(0, Math.min(12, subs.size()))) s.bar(o.name + " @" + o.x + "," + o.z, Math.min(150, o.val), 150, o.val > 100 ? 0xD02020 : o.val > 75 ? 0xE0A020 : 0x30C060, o.val + " %");
                if (subs.isEmpty()) s.line("§8No transformers / rectifiers on the grid");
            }
            case 2 -> {
                int n = 0;
                for (Obj o : list) if (o.kind == 3 && n++ < 16) s.line(String.format(Locale.ROOT, "§f%-18s §7%s  §8@%d %d %d", o.name, o.info, o.x, o.y, o.z));
                if (n == 0) s.line("§8No trains");
            }
            case 3 -> logPage(s);
            default -> {
                Obj o = sel();
                if (o == null) s.line("§7Right-click the table to pick an item, or PREV / NEXT on the desk");
                else {
                    s.line("§b" + KIND[o.kind] + "  §f" + o.name);
                    s.line("§7" + o.info);
                    s.line(String.format(Locale.ROOT, "§8at %d %d %d", o.x, o.y, o.z));
                }
                s.line(String.format(Locale.ROOT, "§7View: rotate %d°, zoom %dx, height %dx, centre %.0f %.0f", rot() * 45, zoom(), hgt(), cx, cz));
                s.line("§7Network: " + chains() + " track chains, " + count(3) + " trains, " + count(0) + " stations, " + count(1) + " substations, " + count(2) + " factories");
                s.button("prev", "< PREV", Scr.GREY).button("next", "NEXT >", Scr.GREY).button("ctr", "CENTRE", Scr.BLUE).button("home", "HOME", Scr.GREY);
            }
        }
        return s.build();
    }

    // ---- save / sync ---------------------------------------------------------------------------------------------------------
    @Override protected void store(NBTTagCompound t) { t.setDouble("cx", cx); t.setDouble("cz", cz); t.setBoolean("vset", viewSet); t.setString("sel", selKey); }
    @Override protected void restore(NBTTagCompound t) {
        cx = t.getDouble("cx"); cz = t.getDouble("cz"); viewSet = t.getBoolean("vset"); selKey = t.getString("sel");
        if (t.hasKey("tw")) { tw = t.getInteger("tw"); td = t.getInteger("td"); tl = t.getInteger("tl"); tableOk = t.getBoolean("tok"); }
        if (t.hasKey("trk")) { trk = t.getIntArray("trk"); trkY = t.getByteArray("trkY"); bounds = t.getIntArray("bnd"); objs = t.getIntArray("objs"); selIdx = t.getInteger("si"); }
        if (bounds.length != 6) bounds = new int[6];
    }

    /** the client gets the picture (never saved to disk: it is rebuilt from the live railway) */
    @Override
    public NBTTagCompound getUpdateTag() {
        NBTTagCompound t = super.getUpdateTag();
        t.setInteger("tw", tw); t.setInteger("td", td); t.setInteger("tl", tl); t.setBoolean("tok", tableOk);
        t.setIntArray("trk", trk); t.setByteArray("trkY", trkY); t.setIntArray("bnd", bounds); t.setIntArray("objs", objs); t.setInteger("si", selIdx);
        return t;
    }

    @Override public net.minecraft.util.math.AxisAlignedBB getRenderBoundingBox() { return INFINITE_EXTENT_AABB; }
}
