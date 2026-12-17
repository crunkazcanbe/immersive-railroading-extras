package com.dogpound.railmap.big;

import com.dogpound.railmap.RailMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * One full-size machine (requested feature), written by
 * tools/bigmach.py next to its models as assets/irextras/big/&lt;name&gt;.json and read on both sides.
 * <p>
 * Frames (all north-facing, like every model here): <b>real</b> px have the master block at 0..16 on every axis, the
 * operator in front (-z), the machine behind (+z). The machine's model is authored small (<b>dio</b> px, the old
 * diorama) and drawn k times bigger: real = t + k * (dio - a).
 */
public final class BigSpec {
    public final String name, model, run;
    public final double k;
    public final double[] a, t, foot, console;
    public final List<Cell> cells = new ArrayList<>();
    public final List<Part> parts = new ArrayList<>();
    public final List<Show> shows = new ArrayList<>();
    public final List<Fx> fx = new ArrayList<>();
    /** the machine's dedicated port blocks (requested feature): "ctl" = 12 V Control Port, "pwr" = Power Inlet */
    public final List<Port> ports = new ArrayList<>();
    /** the mains level its Power Inlet is marked for (AC120 / AC240 / AC480 / MV4160 / MV13800 / DC750) */
    public final String level;
    /** per-machine default for RailMapConfig.bigNeeds12V (false: this machine always runs on mains alone) */
    public final boolean need12;
    /** an electrically heated machine (furnace, oven, kiln): a mains burn-up takes its heater element (E55), not a winding */
    public final boolean heater;
    /** the incoming section (MCC incoming cabinet, model big_incoming) the ports sit against, real px: x0 (body side),
     *  z0, x1 (= the ports' west face); 2 blocks along z, 2 high. null = the body model has its own */
    public final double[] inc;
    /** where a burnt part shows (dio px: the main drive motor), null = the first moving part */
    public final double[] hot;
    /** size in blocks (wide, high, deep) for messages */
    public final int w, h, d;
    /** a factory plant's full-size form (factory_<type>.json): its real pattern blocks {dx, dy, dz, kind char}, the open
     *  track clearance {dx, dy, dz}, and where its live panel is drawn (px: up, out toward the operator = -z) */
    public final List<int[]> members = new ArrayList<>(), clear = new ArrayList<>();
    public final double panelLift, panelDz;

    /** one block of the footprint: its offset from the master and what in it you bump into (cell px) */
    public static final class Cell {
        public final int dx, dy, dz;
        public final double[][] boxes;
        Cell(int dx, int dy, int dz, double[][] boxes) { this.dx = dx; this.dy = dy; this.dz = dz; this.boxes = boxes; }
    }

    /** a moving part: its own model, how it moves (spin / travel / stroke / swing / glow), while control `when` is lit */
    public static final class Part {
        public final String model, kind, when;
        public final int axis;
        public final double[] pivot;
        public final double amp, speed;
        /** the model is drawn about its own centre (shared by identical rollers / wheels): put it at the pivot */
        public final boolean centred;
        Part(JsonObject o) {
            centred = o.has("c");
            model = o.get("m").getAsString(); kind = o.get("k").getAsString(); when = str(o, "w", "runl");
            axis = o.has("ax") ? o.get("ax").getAsInt() : 1; pivot = vec(o, "p"); amp = num(o, "amp", 0); speed = num(o, "s", 1);
        }
    }

    /** the work in the machine: an item shown at a station while its lamp is lit */
    public static final class Show {
        public final String when, item;
        public final double[] at;
        public final double size;
        Show(JsonObject o) { when = o.get("w").getAsString(); item = o.get("i").getAsString(); at = vec(o, "at"); size = num(o, "sz", 0.5); }
    }

    /** a port block in the footprint: where (cell offset), which way its plug face looks (north frame), what it is */
    public static final class Port {
        public final String kind;
        /** R3: the voltage class this port is marked with ("" = the machine's level; gen / dc terminals carry their own) */
        public final String lv;
        public final int dx, dy, dz;
        public final EnumFacing face;
        Port(JsonObject o) {
            kind = o.get("k").getAsString();
            lv = str(o, "lv", "");
            JsonArray a = o.getAsJsonArray("at");
            dx = a.get(0).getAsInt(); dy = a.get(1).getAsInt(); dz = a.get(2).getAsInt();
            face = EnumFacing.byName(str(o, "f", "east"));
        }
    }

    /** dead until its 12 V Control Port is wired (config switch + this machine's default) */
    public boolean ctlRequired() { return port("ctl") != null && need12 && com.dogpound.railmap.RailMapConfig.bigNeeds12V; }

    public Port port(String kind) { for (Port p : ports) if (p.kind.equals(kind)) return p; return null; }

    /** a north-frame direction turned to a master facing f */
    public static EnumFacing turn(EnumFacing d, EnumFacing f) {
        if (d.getAxis() == EnumFacing.Axis.Y) return d;
        for (int i = 0; i < turns(f); i++) d = d.rotateY();
        return d;
    }

    /** particles while a control is lit: sawdust, sparks, steam, smoke, flame, spray, drip, dust */
    public static final class Fx {
        public final String kind, when;
        public final double[] at;
        public final double spread;
        Fx(JsonObject o) { kind = o.get("k").getAsString(); when = str(o, "w", "runl"); at = vec(o, "at"); spread = num(o, "sp", 1); }
    }

    private BigSpec(String name, JsonObject o) {
        this.name = name;
        model = str(o, "model", name + "_big");
        run = str(o, "run", "runl");
        k = num(o, "k", 3);
        a = vec(o, "a"); t = vec(o, "t"); foot = o.has("foot") ? arr(o.getAsJsonArray("foot")) : new double[]{-16, 0, 0, 32, 16, 16};
        console = o.has("console") ? arr(o.getAsJsonArray("console")) : new double[]{0, 0, 0, 16, 14, 6};   // what of the console is in the master block (px)
        for (JsonElement e : o.getAsJsonArray("cells")) {
            JsonArray c = e.getAsJsonArray();
            double[][] b = new double[c.size() - 3][];
            for (int i = 3; i < c.size(); i++) b[i - 3] = arr(c.get(i).getAsJsonArray());
            cells.add(new Cell(c.get(0).getAsInt(), c.get(1).getAsInt(), c.get(2).getAsInt(), b));
        }
        if (o.has("parts")) for (JsonElement e : o.getAsJsonArray("parts")) parts.add(new Part(e.getAsJsonObject()));
        if (o.has("items")) for (JsonElement e : o.getAsJsonArray("items")) shows.add(new Show(e.getAsJsonObject()));
        if (o.has("fx")) for (JsonElement e : o.getAsJsonArray("fx")) fx.add(new Fx(e.getAsJsonObject()));
        if (o.has("ports")) for (JsonElement e : o.getAsJsonArray("ports")) ports.add(new Port(e.getAsJsonObject()));
        level = str(o, "level", "AC480");
        inc = o.has("inc") ? arr(o.getAsJsonArray("inc")) : null;
        heater = o.has("heater") && o.get("heater").getAsBoolean();
        need12 = !o.has("need12") || o.get("need12").getAsBoolean();
        hot = o.has("hot") ? arr(o.getAsJsonArray("hot")) : null;
        if (o.has("members")) for (JsonElement e : o.getAsJsonArray("members")) {
            JsonArray c = e.getAsJsonArray();
            members.add(new int[]{c.get(0).getAsInt(), c.get(1).getAsInt(), c.get(2).getAsInt(), c.get(3).getAsString().charAt(0)});
        }
        if (o.has("clear")) for (JsonElement e : o.getAsJsonArray("clear")) {
            JsonArray c = e.getAsJsonArray();
            clear.add(new int[]{c.get(0).getAsInt(), c.get(1).getAsInt(), c.get(2).getAsInt()});
        }
        JsonObject pn = o.has("panel") ? o.getAsJsonObject("panel") : new JsonObject();
        panelLift = num(pn, "lift", 0); panelDz = num(pn, "dz", 0);
        int x0 = 0, x1 = 0, y1 = 0, z1 = 0;
        for (Cell c : cells) { x0 = Math.min(x0, c.dx); x1 = Math.max(x1, c.dx); y1 = Math.max(y1, c.dy); z1 = Math.max(z1, c.dz); }
        w = x1 - x0 + 1; h = y1 + 1; d = z1 + 1;
    }

    private static final Map<String, Optional<BigSpec>> CACHE = new HashMap<>();

    /** the spec of a machine, or null if it has none (then it is an ordinary one-block machine) */
    public static synchronized BigSpec of(String name) {
        return CACHE.computeIfAbsent(name, BigSpec::load).orElse(null);
    }

    private static Optional<BigSpec> load(String name) {
        try (InputStream in = BigSpec.class.getResourceAsStream("/assets/" + RailMap.MODID + "/big/" + name + ".json")) {
            if (in == null) return Optional.empty();
            return Optional.of(new BigSpec(name, new JsonParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject()));
        } catch (Exception ex) {
            RailMap.LOG.warn("[IR Extras] bad big machine spec {}: {}", name, ex.toString());
            return Optional.empty();
        }
    }

    /** is `when` lit: "headl", "rampl|soakl" (any), "st0=1" (that value) */
    public static boolean lit(com.dogpound.railmap.controls.IControlled c, String when) {
        return c != null && lit(c::controlValue, when);
    }

    /** the same for any machine that reads its controls by id (a factory plant's panel) */
    public static boolean lit(java.util.function.ToIntFunction<String> v, String when) {
        for (String w : when.split("\\|")) {
            int e = w.indexOf('=');
            if (e < 0 ? v.applyAsInt(w) > 0 : v.applyAsInt(w.substring(0, e)) == Integer.parseInt(w.substring(e + 1))) return true;
        }
        return false;
    }

    // ---- frames ---------------------------------------------------------------------------------------------------
    /** dio px -> real px */
    public double[] real(double[] d) { return new double[]{t[0] + k * (d[0] - a[0]), t[1] + k * (d[1] - a[1]), t[2] + k * (d[2] - a[2])}; }

    /** quarter turns from north (the same as ControlsRenderer / BlockOfficePart) */
    public static int turns(EnumFacing f) { return f.getHorizontalIndex() == 2 ? 0 : f.getHorizontalIndex() == 3 ? 1 : f.getHorizontalIndex() == 0 ? 2 : 3; }

    /** the world block of footprint cell (dx, dy, dz) of a master facing f */
    public static BlockPos cell(BlockPos m, EnumFacing f, int dx, int dy, int dz) {
        switch (turns(f)) {
            case 1: return m.add(-dz, dy, dx);
            case 2: return m.add(-dx, dy, -dz);
            case 3: return m.add(dz, dy, -dx);
            default: return m.add(dx, dy, dz);
        }
    }

    /** a north-frame box (cell px) turned to facing f, in block units (BlockStationDevice.rotated) */
    public static AxisAlignedBB box(EnumFacing f, double[] b) {
        double a0 = b[0] / 16, b0 = b[2] / 16, a1 = b[3] / 16, b1 = b[5] / 16, y0 = b[1] / 16, y1 = b[4] / 16;
        switch (f) {
            case SOUTH: return new AxisAlignedBB(1 - a1, y0, 1 - b1, 1 - a0, y1, 1 - b0);
            case WEST: return new AxisAlignedBB(b0, y0, 1 - a1, b1, y1, 1 - a0);
            case EAST: return new AxisAlignedBB(1 - b1, y0, a0, 1 - b0, y1, a1);
            default: return new AxisAlignedBB(a0, y0, b0, a1, y1, b1);
        }
    }

    /** a real px point (north frame) in world coordinates */
    public static Vec3d world(BlockPos m, EnumFacing f, double[] p) {
        double x = p[0] - 8, z = p[2] - 8;
        for (int i = 0; i < turns(f); i++) { double nx = -z, nz = x; x = nx; z = nz; }
        return new Vec3d(m.getX() + 0.5 + x / 16, m.getY() + p[1] / 16, m.getZ() + 0.5 + z / 16);
    }

    /** the whole machine in the world (culling) */
    public AxisAlignedBB worldBox(BlockPos m, EnumFacing f) {
        Vec3d p = world(m, f, new double[]{foot[0], foot[1], foot[2]}), q = world(m, f, new double[]{foot[3], foot[4], foot[5]});
        return new AxisAlignedBB(p, q);
    }

    // ---- json -----------------------------------------------------------------------------------------------------
    private static String str(JsonObject o, String key, String d) { return o.has(key) ? o.get(key).getAsString() : d; }
    private static double num(JsonObject o, String key, double d) { return o.has(key) ? o.get(key).getAsDouble() : d; }
    private static double[] vec(JsonObject o, String key) { return o.has(key) ? arr(o.getAsJsonArray(key)) : new double[3]; }
    private static double[] arr(JsonArray a) { double[] r = new double[a.size()]; for (int i = 0; i < r.length; i++) r[i] = a.get(i).getAsDouble(); return r; }
}
