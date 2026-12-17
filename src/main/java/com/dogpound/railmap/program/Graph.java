package com.dogpound.railmap.program;

import com.dogpound.railmap.api.Expr;
import com.dogpound.railmap.signal.Aspect;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * A Logic Controller's program as a node graph (her 12-10 ask: "control panels you build yourself and program by
 * drag-and-connect, more advanced than the rocket mod's menus"). Nodes have 0-3 numbered inputs and one output value;
 * links run from a node's output to another node's input. Numbers everywhere: 0 = off / false, anything else = on.
 * Inputs read the railway (channels, variables, machines, signals, track, trains, redstone, time); logic nodes combine
 * them; outputs drive the railway through the same actions the Control Desk's rule cards use (ProgramData.perform).
 * A loop in the wiring is allowed: the node on the loop reads the value from the previous pass (latches, oscillators).
 */
public final class Graph {
    public enum Cat { IN(0xFF2E9BD6), LOGIC(0xFF9B59D0), OUT(0xFFE0703A);
        public final int colour; Cat(int c) { colour = c; } }

    /** what a node's settings panel offers: P = block position (+ second for routes), T = text, N = number, C = channel, O = option list */
    public enum Type {
        CONST(Cat.IN, 0, "Constant", "N", null, "A fixed number"),
        CHANNEL(Cat.IN, 0, "Channel", "C", null, "1 when the channel is on"),
        VAR(Cat.IN, 0, "Variable", "T", null, "A program variable (shared with desks, panels, screens)"),
        EXPR(Cat.IN, 0, "Expression", "T", null, "Any expression: trains >= 3, @x,y,z.kw, ch5 && !ch6"),
        CLOCK(Cat.IN, 0, "Clock", "N", null, "On / off square wave, period in seconds"),
        HOUR(Cat.IN, 0, "Time of day", "", null, "The hour 0-23"),
        MACHINE(Cat.IN, 0, "Machine value", "PT", null, "A machine reading (telemetry key: kw, running, temp ...)"),
        CONTROL(Cat.IN, 0, "Machine control", "PT", null, "Where a machine's button / switch / lamp stands"),
        TRACK(Cat.IN, 0, "Track occupied", "P", null, "1 when the track circuit / rail is occupied"),
        TRAIN(Cat.IN, 0, "Train near", "PN", null, "1 when a train is within N blocks"),
        STOPPED(Cat.IN, 0, "Train stopped", "PN", null, "1 when a train stands within N blocks"),
        SIGNAL(Cat.IN, 0, "Signal aspect", "P", null, "0 stop, 1 restricting, 2 approach, 3 clear"),
        POINTS(Cat.IN, 0, "Points", "P", null, "1 when the switch lies Turn (reverse)"),
        REDSTONE(Cat.IN, 0, "Redstone in", "P", null, "Redstone strength at a block (0-15)"),
        EVENT(Cat.IN, 0, "Event", "T", null, "1 for a moment when it happens: arrive:Harbor, depart:*, alarm, channel:5:on, logic:* ..."),
        ALARMS(Cat.IN, 0, "Plant alarms", "TN", null, "Active alarms within N blocks (0 = all) whose text holds T (empty = any; FIRE / GAS / VIBRATION ...)"),
        HEALTH(Cat.IN, 0, "Machine health", "PO", new String[]{"health %", "vibration mm/s", "bearing °C", "lube %", "wear %", "run hours", "running"}, "Condition of a machine (factory plant or full-size)"),

        AND(Cat.LOGIC, 3, "AND", "", null, "On when every connected input is on"),
        OR(Cat.LOGIC, 3, "OR", "", null, "On when any input is on"),
        XOR(Cat.LOGIC, 2, "XOR", "", null, "On when exactly one input is on"),
        NOT(Cat.LOGIC, 1, "NOT", "", null, "Turns on into off"),
        COMPARE(Cat.LOGIC, 2, "Compare", "ON", new String[]{">", ">=", "=", "!=", "<", "<="}, "A against B (B unconnected = the number)"),
        MATH(Cat.LOGIC, 2, "Math", "ON", new String[]{"+", "-", "x", "/", "min", "max", "avg", "|A-B|"}, "A op B (B unconnected = the number)"),
        SELECT(Cat.LOGIC, 3, "Select", "", null, "Input 1 on: input 2, else input 3"),
        LATCH(Cat.LOGIC, 2, "SR latch", "", null, "Input 1 sets, input 2 resets (reset wins)"),
        TOGGLE(Cat.LOGIC, 1, "Toggle", "", null, "Flips every time the input turns on"),
        EDGE(Cat.LOGIC, 1, "Edge", "O", new String[]{"rising", "falling", "any"}, "A one-pass pulse when the input changes"),
        COUNTER(Cat.LOGIC, 2, "Counter", "N", null, "Counts input 1 rising edges, input 2 resets; N > 0 wraps at N"),
        TIMER(Cat.LOGIC, 1, "Timer", "ON", new String[]{"on-delay", "off-delay", "pulse", "flasher"}, "Seconds"),
        SCRIPT(Cat.LOGIC, 2, "Script", "T", null, "Code: a = in1 * 2; b = a + in2 - the last value is the output"),

        OUT_CHANNEL(Cat.OUT, 1, "Set channel", "C", null, "Channel follows the input"),
        OUT_VAR(Cat.OUT, 1, "Set variable", "T", null, "Variable = the input"),
        OUT_SIGNAL(Cat.OUT, 1, "Force signal", "PO", aspectNames(), "While on: signal shows this aspect; off: back to the track"),
        OUT_POINTS(Cat.OUT, 1, "Throw points", "P", null, "On: Turn, off: Straight (refused when locked)"),
        OUT_PRESS(Cat.OUT, 1, "Press control", "PT", null, "Presses a machine control when the input turns on"),
        OUT_SET(Cat.OUT, 1, "Set control", "PT", null, "Turns a machine selector / switch to the input's position"),
        OUT_ROUTE(Cat.OUT, 1, "Set route", "PP", null, "On: set route signal -> signal, off: cancel"),
        OUT_ALARM(Cat.OUT, 1, "Alarm", "T", null, "Raises the alarm when the input turns on"),
        OUT_SAY(Cat.OUT, 1, "Announce", "T", null, "Says it in chat when the input turns on"),
        OUT_EVENT(Cat.OUT, 1, "Send event", "T", null, "Posts an event for desks / other controllers"),
        OUT_REDSTONE(Cat.OUT, 1, "Redstone out", "", null, "The controller's sides give out redstone (input 0-15)"),
        OUT_ESD(Cat.OUT, 1, "Plant ESD", "N", null, "On: E-stop + trip every machine within N blocks of the controller (latched; off = reset them)");

        public final Cat cat; public final int inputs; public final String label, params, help; public final String[] ops;
        Type(Cat c, int in, String l, String p, String[] o, String h) { cat = c; inputs = in; label = l; params = p; ops = o; help = h; }
        public boolean hasPos() { return params.contains("P"); }
        public boolean hasPos2() { return params.indexOf('P') != params.lastIndexOf('P'); }
    }

    static String[] aspectNames() {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (Aspect a : Aspect.values()) if (a != Aspect.DARK) l.add(a.label);
        return l.toArray(new String[0]);
    }

    public static final class Node {
        public int id, x, y, ch = 1, op;
        public Type type;
        public String text = "";
        public double num;
        public long pos, pos2;
        // live state (server; the output is synced for the editor's wire colours)
        public double out, s1, s2;
        transient int stamp;
        transient boolean busy;

        public Node(int id, Type t, int x, int y) { this.id = id; type = t; this.x = x; this.y = y; if (t == Type.CLOCK || t == Type.TIMER) num = 1; if (t == Type.TRAIN || t == Type.STOPPED) num = 16; }

        public NBTTagCompound write(boolean live) {
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("id", id); t.setString("t", type.name()); t.setInteger("x", x); t.setInteger("y", y);
            if (ch != 1) t.setInteger("ch", ch);
            if (op != 0) t.setInteger("op", op);
            if (!text.isEmpty()) t.setString("tx", text);
            if (num != 0) t.setDouble("n", num);
            if (pos != 0) t.setLong("p", pos);
            if (pos2 != 0) t.setLong("p2", pos2);
            if (live) { t.setDouble("o", out); t.setDouble("s1", s1); t.setDouble("s2", s2); }
            return t;
        }

        static Node read(NBTTagCompound t) {
            Type ty;
            try { ty = Type.valueOf(t.getString("t")); } catch (RuntimeException e) { return null; }
            Node n = new Node(t.getInteger("id"), ty, t.getInteger("x"), t.getInteger("y"));
            n.ch = t.hasKey("ch") ? t.getInteger("ch") : 1; n.op = t.getInteger("op"); n.text = t.getString("tx"); n.num = t.getDouble("n");
            n.pos = t.getLong("p"); n.pos2 = t.getLong("p2"); n.out = t.getDouble("o"); n.s1 = t.getDouble("s1"); n.s2 = t.getDouble("s2");
            return n;
        }

        public String opName() { return type.ops == null ? "" : type.ops[Math.floorMod(op, type.ops.length)]; }

        /** one line for the code view / tooltips */
        public String describe() {
            StringBuilder b = new StringBuilder(type.label);
            String p = type.params;
            if (p.contains("C")) b.append(" ").append(ch);
            if (p.contains("O")) b.append(" ").append(opName());
            if (p.contains("N")) b.append(" ").append(Expr.fmt(num));
            if (p.contains("T") && !text.isEmpty()) b.append(" '").append(text).append("'");
            if (pos != 0) { BlockPos q = BlockPos.fromLong(pos); b.append(" @").append(q.getX()).append(",").append(q.getY()).append(",").append(q.getZ()); }
            if (pos2 != 0) { BlockPos q = BlockPos.fromLong(pos2); b.append(" -> ").append(q.getX()).append(",").append(q.getY()).append(",").append(q.getZ()); }
            return b.toString();
        }
    }

    /** a wire: output of `from` into input `port` (0-based) of `to` */
    public static final class Link {
        public final int from, to, port;
        public Link(int f, int t, int p) { from = f; to = t; port = p; }
    }

    public final List<Node> nodes = new ArrayList<>();
    public final List<Link> links = new ArrayList<>();
    public String name = "";
    public int nextId = 1;
    /** the last error a node hit (shown on the controller's screen and in the editor) */
    public String error = "";
    public int redstone;
    private int pass;

    public Node node(int id) { for (Node n : nodes) if (n.id == id) return n; return null; }

    public Node add(Type t, int x, int y) { Node n = new Node(nextId++, t, x, y); nodes.add(n); return n; }

    public void remove(int id) { nodes.removeIf(n -> n.id == id); links.removeIf(l -> l.from == id || l.to == id); }

    /** connect, replacing whatever fed that input; refuses a node into itself */
    public void connect(int from, int to, int port) {
        if (from == to || node(from) == null || node(to) == null || port >= node(to).type.inputs) return;
        links.removeIf(l -> l.to == to && l.port == port);
        links.add(new Link(from, to, port));
    }

    public Link feeding(int to, int port) { for (Link l : links) if (l.to == to && l.port == port) return l; return null; }

    // ---- save ---------------------------------------------------------------------------------------------------------
    public NBTTagCompound write(boolean live) {
        NBTTagCompound t = new NBTTagCompound();
        NBTTagList ns = new NBTTagList();
        for (Node n : nodes) ns.appendTag(n.write(live));
        t.setTag("nodes", ns);
        int[] ls = new int[links.size() * 3];
        for (int i = 0; i < links.size(); i++) { Link l = links.get(i); ls[i * 3] = l.from; ls[i * 3 + 1] = l.to; ls[i * 3 + 2] = l.port; }
        t.setIntArray("links", ls);
        t.setString("name", name);
        t.setInteger("next", nextId);
        if (live) { t.setString("err", error); t.setInteger("rs", redstone); }
        return t;
    }

    public static Graph read(NBTTagCompound t) {
        Graph g = new Graph();
        NBTTagList ns = t.getTagList("nodes", 10);
        for (int i = 0; i < ns.tagCount() && g.nodes.size() < MAX_NODES; i++) { Node n = Node.read(ns.getCompoundTagAt(i)); if (n != null && g.node(n.id) == null) g.nodes.add(n); }
        int[] ls = t.getIntArray("links");
        for (int i = 0; i + 2 < ls.length; i += 3) g.connect(ls[i], ls[i + 1], ls[i + 2]);
        g.name = t.getString("name");
        g.nextId = Math.max(t.getInteger("next"), 1);
        for (Node n : g.nodes) g.nextId = Math.max(g.nextId, n.id + 1);
        g.error = t.getString("err");
        g.redstone = t.getInteger("rs");
        return g;
    }

    public static final int MAX_NODES = 256;

    /** the whole graph as readable text (the editor's CODE view) */
    public String code() {
        StringBuilder b = new StringBuilder();
        List<Node> order = new ArrayList<>(nodes);
        order.sort(Comparator.comparingInt((Node n) -> n.type.cat.ordinal()).thenComparingInt(n -> n.id));
        for (Node n : order) {
            b.append('#').append(n.id).append(" = ").append(n.describe());
            if (n.type.inputs > 0) {
                b.append(" (");
                for (int p = 0; p < n.type.inputs; p++) { Link l = feeding(n.id, p); b.append(p == 0 ? "" : ", ").append(l == null ? "-" : "#" + l.from); }
                b.append(")");
            }
            b.append('\n');
        }
        return b.toString();
    }

    // ---- the engine: one pass every 2 ticks while the controller has 12 V ----------------------------------------------
    public static final double DT = 0.1;

    private BlockPos me = BlockPos.ORIGIN;

    public void run(World w, BlockPos me) {
        this.me = me;
        pass++;
        error = "";
        int rs = 0;
        for (Node n : nodes) n.busy = false;
        List<Node> outs = new ArrayList<>();
        for (Node n : nodes) {
            try {
                value(w, n);
                if (n.type.cat == Cat.OUT) outs.add(n);
            } catch (RuntimeException | LinkageError e) {
                error = "#" + n.id + " " + n.type.label + ": " + (e.getMessage() == null ? e.toString() : e.getMessage());
            }
        }
        // outputs going off act before outputs going on: two nodes handing one signal / channel over in the same pass
        // must end with the one that is on
        outs.sort(Comparator.comparingInt(n -> on(n.out) ? 1 : 0));
        for (Node n : outs) {
            try { rs = Math.max(rs, act(w, me, n, n.out)); }
            catch (RuntimeException | LinkageError e) { error = "#" + n.id + " " + n.type.label + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()); }
        }
        redstone = rs;
    }

    private double in(World w, Node n, int port, double dflt) {
        Link l = feeding(n.id, port);
        if (l == null) return dflt;
        Node f = node(l.from);
        return f == null ? dflt : value(w, f);
    }

    private boolean connected(Node n, int port) { return feeding(n.id, port) != null; }

    private static boolean on(double v) { return Math.abs(v) > 1e-9; }

    /** a node's output this pass (each node once per pass; a node already being worked out = a loop: last pass's value) */
    double value(World w, Node n) {
        if (n.stamp == pass) return n.out;
        if (n.busy) return n.out;
        n.busy = true;
        try {
            n.out = compute(w, n);
            n.stamp = pass;
            return n.out;
        } finally { n.busy = false; }
    }

    private double compute(World w, Node n) {
        BlockPos p = BlockPos.fromLong(n.pos);
        ProgramData pd = ProgramData.get(w);
        switch (n.type) {
            case CONST: return n.num;
            case CHANNEL: return pd.ch(n.ch) ? 1 : 0;
            case VAR: return pd.var(n.text.trim());
            case EXPR: { String[] err = new String[1]; double v = Expr.eval(w, n.text, err); if (err[0] != null) throw new IllegalArgumentException(err[0]); return v; }
            case CLOCK: { double per = Math.max(0.2, n.num); return (w.getTotalWorldTime() / 20.0) % per < per / 2 ? 1 : 0; }
            case HOUR: return ((w.getWorldTime() + 6000) % 24000) / 1000;
            case MACHINE: return n.pos == 0 ? 0 : com.dogpound.railmap.api.Telemetry.value(w, p.getX() + "," + p.getY() + "," + p.getZ() + "." + (n.text.isEmpty() ? "running" : n.text.trim()));
            case CONTROL: { TileEntity te = loaded(w, n.pos); return te instanceof com.dogpound.railmap.controls.IControlled c ? c.controlValue(n.text.trim()) : 0; }
            case TRACK: return n.pos != 0 && ProgramData.test(w, Rule.Cond.OCCUPIED, n.pos, 0, 0) ? 1 : 0;
            case TRAIN: return n.pos != 0 && ProgramData.trainNear(w, p, (int) Math.max(1, n.num), false) ? 1 : 0;
            case STOPPED: return n.pos != 0 && ProgramData.trainNear(w, p, (int) Math.max(1, n.num), true) ? 1 : 0;
            case SIGNAL: {
                TileSignalMast m = n.pos == 0 ? null : ProgramData.mast(w, p);
                if (m == null) return 0;
                Aspect a = m.shownAspect();
                if (a == Aspect.STOP || a == Aspect.DARK) return 0;
                if (a.isStop() || a.speedKmh <= 30) return 1;
                return a.speedKmh >= 999 ? 3 : 2;
            }
            case POINTS: return n.pos != 0 && ProgramData.test(w, Rule.Cond.SWITCH_TURN, n.pos, 0, 0) ? 1 : 0;
            case EVENT: return !n.text.trim().isEmpty() && pd.heard(n.text.trim()) ? 1 : 0;
            case REDSTONE: return n.pos == 0 || !w.isBlockLoaded(p) ? 0 : w.getRedstonePowerFromNeighbors(p);
            case ALARMS: {
                String f = n.text.trim().toLowerCase(java.util.Locale.ROOT);
                double r2 = n.num <= 0 ? Double.MAX_VALUE : n.num * n.num;
                int c = 0;
                for (com.dogpound.railmap.alarm.AlarmManager.Alarm a : com.dogpound.railmap.alarm.AlarmManager.get(w).all())
                    if (a.active && (f.isEmpty() || a.text.toLowerCase(java.util.Locale.ROOT).contains(f) || a.cat.name().equalsIgnoreCase(f)) && (n.num <= 0 || a.pos != 0 && BlockPos.fromLong(a.pos).distanceSq(me) <= r2)) c++;
                return c;
            }
            case HEALTH: {
                com.dogpound.railmap.fac11.Plant x = n.pos == 0 ? null : com.dogpound.railmap.fac11.Plant.at(w, p);
                if (x == null) return 0;
                switch (n.opName()) {
                    case "vibration mm/s": return Math.round(x.vibration(w.rand) * 100) / 100.0;
                    case "bearing °C": return Math.round(x.bearingTemp());
                    case "lube %": return x.lube();
                    case "wear %": return Math.round(x.wear() * 100);
                    case "run hours": return Math.round(x.hours() * 10) / 10.0;
                    case "running": return x.running() ? 1 : 0;
                    default: return x.health();
                }
            }

            case AND: { boolean any = false; for (int i = 0; i < 3; i++) if (connected(n, i)) { any = true; if (!on(in(w, n, i, 0))) return 0; } return any ? 1 : 0; }
            case OR: { for (int i = 0; i < 3; i++) if (on(in(w, n, i, 0))) return 1; return 0; }
            case XOR: return on(in(w, n, 0, 0)) ^ on(in(w, n, 1, 0)) ? 1 : 0;
            case NOT: return on(in(w, n, 0, 0)) ? 0 : 1;
            case COMPARE: {
                double a = in(w, n, 0, 0), b = in(w, n, 1, n.num);
                switch (n.opName()) {
                    case ">": return a > b ? 1 : 0;
                    case ">=": return a >= b - 1e-9 ? 1 : 0;
                    case "=": return Math.abs(a - b) <= 1e-9 ? 1 : 0;
                    case "!=": return Math.abs(a - b) > 1e-9 ? 1 : 0;
                    case "<": return a < b ? 1 : 0;
                    default: return a <= b + 1e-9 ? 1 : 0;
                }
            }
            case MATH: {
                double a = in(w, n, 0, 0), b = in(w, n, 1, n.num);
                switch (n.opName()) {
                    case "+": return a + b;
                    case "-": return a - b;
                    case "x": return a * b;
                    case "/": return Math.abs(b) < 1e-12 ? 0 : a / b;
                    case "min": return Math.min(a, b);
                    case "max": return Math.max(a, b);
                    case "avg": return (a + b) / 2;
                    default: return Math.abs(a - b);
                }
            }
            case SELECT: return on(in(w, n, 0, 0)) ? in(w, n, 1, 0) : in(w, n, 2, 0);
            case LATCH: {
                if (on(in(w, n, 1, 0))) n.s1 = 0;
                else if (on(in(w, n, 0, 0))) n.s1 = 1;
                return n.s1;
            }
            case TOGGLE: {
                boolean now = on(in(w, n, 0, 0));
                if (now && n.s2 == 0) n.s1 = n.s1 == 0 ? 1 : 0;
                n.s2 = now ? 1 : 0;
                return n.s1;
            }
            case EDGE: {
                boolean now = on(in(w, n, 0, 0)), was = n.s2 != 0;
                n.s2 = now ? 1 : 0;
                switch (n.opName()) {
                    case "rising": return now && !was ? 1 : 0;
                    case "falling": return !now && was ? 1 : 0;
                    default: return now != was ? 1 : 0;
                }
            }
            case COUNTER: {
                if (on(in(w, n, 1, 0))) { n.s1 = 0; n.s2 = 1; return 0; }
                boolean now = on(in(w, n, 0, 0));
                if (now && n.s2 == 0) { n.s1++; if (n.num > 0 && n.s1 >= n.num) n.s1 = 0; }
                n.s2 = now ? 1 : 0;
                return n.s1;
            }
            case TIMER: {
                boolean now = on(in(w, n, 0, 0));
                double secs = Math.max(0.1, n.num);
                switch (n.opName()) {
                    case "on-delay": n.s1 = now ? Math.min(secs, n.s1 + DT) : 0; return now && n.s1 >= secs - 1e-9 ? 1 : 0;
                    case "off-delay": if (now) { n.s1 = secs; return 1; } n.s1 = Math.max(0, n.s1 - DT); return n.s1 > 1e-9 ? 1 : 0;
                    case "pulse": {                                                 // a fixed-length pulse from each rising edge
                        if (now && n.s2 == 0) n.s1 = secs;
                        n.s2 = now ? 1 : 0;
                        boolean o = n.s1 > 1e-9;
                        n.s1 = Math.max(0, n.s1 - DT);
                        return o ? 1 : 0;
                    }
                    default: {                                                     // flasher: on/off every `secs` while the input is on
                        if (!now) { n.s1 = 0; return 0; }
                        n.s1 += DT;
                        return (n.s1 % (2 * secs)) < secs ? 1 : 0;
                    }
                }
            }
            case SCRIPT: return script(w, n.text, in(w, n, 0, 0), in(w, n, 1, 0));
            default: return in(w, n, 0, 0);                                        // outputs pass their input through
        }
    }

    /** code mode: statements split by ';' or new lines, "name = expr" sets a variable, a bare expression is the result */
    static double script(World w, String code, double in1, double in2) {
        double last = 0;
        String a = Expr.fmt(in1), b = Expr.fmt(in2);
        int n = 0;
        for (String st : code.split("[;\\n]")) {
            String s = st.trim();
            if (s.isEmpty() || s.startsWith("//")) continue;
            if (++n > 32) throw new IllegalArgumentException("script longer than 32 statements");
            s = s.replaceAll("\\bin1\\b", a).replaceAll("\\bin2\\b", b);
            int eq = s.indexOf('=');
            boolean assign = eq > 0 && s.charAt(eq - 1) != '<' && s.charAt(eq - 1) != '>' && s.charAt(eq - 1) != '!' && (eq + 1 >= s.length() || s.charAt(eq + 1) != '=')
                    && s.substring(0, eq).trim().matches("[A-Za-z_][A-Za-z0-9_.]*");
            if (assign) last = Expr.assign(w, s);
            else {
                String[] err = new String[1];
                last = Expr.eval(w, s, err);
                if (err[0] != null) throw new IllegalArgumentException(err[0]);
            }
        }
        return last;
    }

    private static TileEntity loaded(World w, long lp) {
        if (lp == 0) return null;
        BlockPos p = BlockPos.fromLong(lp);
        return w.isBlockLoaded(p) ? w.getTileEntity(p) : null;
    }

    /** an output node: do its thing on a change (signals re-assert every second); returns its redstone strength */
    private int act(World w, BlockPos me, Node n, double v) {
        boolean now = on(v), was = n.s2 != 0, edge = now != was;
        n.s2 = now ? 1 : 0;
        ProgramData pd = ProgramData.get(w);
        String owner = "controller " + me.getX() + "," + me.getY() + "," + me.getZ() + (name.isEmpty() ? "" : " " + name);
        switch (n.type) {
            case OUT_CHANNEL: if (pd.ch(n.ch) != now) pd.setChannel(n.ch, now); return 0;
            case OUT_VAR: { String k = n.text.trim(); if (!k.isEmpty() && pd.var(k) != v) pd.setVar(k, v); return 0; }
            case OUT_SIGNAL:
                if (n.pos == 0) return 0;
                if (edge || now && w.getTotalWorldTime() % 20 == 0) {
                    TileSignalMast m = ProgramData.mast(w, BlockPos.fromLong(n.pos));
                    if (m == null) return 0;
                    Aspect want = null;
                    for (Aspect x : Aspect.values()) if (x.label.equals(n.opName())) want = x;
                    if (!now) m.setRelayControl(false, null);
                    else if (want == null || want == Aspect.STOP) m.setRelayControl(true, null);
                    else m.setRelayControl(false, want);
                }
                return 0;
            case OUT_POINTS: if (edge && n.pos != 0) pd.perform(w, owner, now ? Rule.Act.SWITCH_TURN : Rule.Act.SWITCH_STRAIGHT, n.pos, 0, 0, ""); return 0;
            case OUT_PRESS: if (edge && now && n.pos != 0) pd.perform(w, owner, Rule.Act.PRESS, n.pos, 0, 0, n.text.trim()); return 0;
            case OUT_SET: {
                TileEntity te = loaded(w, n.pos);
                if (te instanceof com.dogpound.railmap.controls.IControlled c && c.layout().control(n.text.trim()) != null) {
                    int want = (int) Math.round(v);
                    for (int i = 0; i < 8 && c.controlValue(n.text.trim()) != want; i++) com.dogpound.railmap.controls.IControlled.operate(c, n.text.trim(), null);
                }
                return 0;
            }
            case OUT_ROUTE: if (edge && n.pos != 0) pd.perform(w, owner, now ? Rule.Act.ROUTE : Rule.Act.CANCEL_ROUTE, n.pos, n.pos2, 0, ""); return 0;
            case OUT_ALARM: if (edge && now) pd.alarm(w, n.text.isEmpty() ? owner : n.text, me); return 0;
            case OUT_SAY: if (edge && now) pd.perform(w, owner, Rule.Act.ANNOUNCE, me.toLong(), 0, 0, n.text); return 0;
            case OUT_EVENT: if (edge && now && !n.text.trim().isEmpty()) pd.post(n.text.trim()); return 0;
            case OUT_REDSTONE: return (int) Math.max(0, Math.min(15, Math.round(v == 1 ? 15 : v)));
            case OUT_ESD: {
                if (!edge && !(now && w.getTotalWorldTime() % 20 < 2)) return 0;              // the graph runs every 2nd tick: re-assert about once a second
                for (com.dogpound.railmap.fac11.Plant x : com.dogpound.railmap.fac11.Plant.scan(w, me, (int) Math.max(1, n.num <= 0 ? 32 : n.num)))
                    if (now) x.esd("Logic Controller " + me.getX() + "," + me.getY() + "," + me.getZ()); else if (edge) x.resetEsd();
                if (edge && now) pd.alarm(w, "PLANT ESD by " + owner, me);
                return 0;
            }
            default: return 0;
        }
    }

    // ---- /irextras plc selftest | info x y z ----------------------------------------------------------------------------
    public static String command(World w, net.minecraft.command.ICommandSender s, String[] a) {
        if (a.length > 1 && a[1].equalsIgnoreCase("info") && a.length > 4) {
            try {
                TileEntity t = w.getTileEntity(new BlockPos(Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4])));
                if (!(t instanceof TileLogicController c)) return "§cNo Logic Controller there";
                return "§b" + c.wiredName() + " §7" + c.gearState() + (c.graph.error.isEmpty() ? "" : " §c" + c.graph.error) + "\n§f" + c.graph.code();
            } catch (NumberFormatException e) { return "§cplc info x y z"; }
        }
        if (a.length > 1 && a[1].equalsIgnoreCase("selftest")) return selfTest(w);
        return "§7/irextras plc selftest | info x y z";
    }

    /** the engine's own check: gates, latch, toggle, counter, timers, math, select, script, loops (no blocks needed) */
    static String selfTest(World w) {
        List<String> fail = new ArrayList<>();
        Graph g = new Graph();
        Node one = g.add(Type.CONST, 0, 0); one.num = 1;
        Node zero = g.add(Type.CONST, 0, 0);
        Node five = g.add(Type.CONST, 0, 0); five.num = 5;
        Node and = g.add(Type.AND, 0, 0); g.connect(one.id, and.id, 0); g.connect(zero.id, and.id, 1);
        Node or = g.add(Type.OR, 0, 0); g.connect(one.id, or.id, 0); g.connect(zero.id, or.id, 1);
        Node not = g.add(Type.NOT, 0, 0); g.connect(zero.id, not.id, 0);
        Node math = g.add(Type.MATH, 0, 0); math.op = 2; g.connect(five.id, math.id, 0); math.num = 3;   // 5 x 3
        Node cmp = g.add(Type.COMPARE, 0, 0); g.connect(math.id, cmp.id, 0); cmp.num = 14;            // 15 > 14
        Node sel = g.add(Type.SELECT, 0, 0); g.connect(zero.id, sel.id, 0); g.connect(one.id, sel.id, 1); g.connect(five.id, sel.id, 2);
        Node clk = g.add(Type.VAR, 0, 0); clk.text = "plc_selftest_in";
        Node latch = g.add(Type.LATCH, 0, 0); g.connect(clk.id, latch.id, 0);
        Node tog = g.add(Type.TOGGLE, 0, 0); g.connect(clk.id, tog.id, 0);
        Node cnt = g.add(Type.COUNTER, 0, 0); g.connect(clk.id, cnt.id, 0);
        Node ond = g.add(Type.TIMER, 0, 0); ond.num = 0.3; g.connect(clk.id, ond.id, 0);
        Node osc = g.add(Type.NOT, 0, 0); Node buf = g.add(Type.OR, 0, 0);                              // a loop NOT -> OR -> NOT: flips every pass
        g.connect(osc.id, buf.id, 0); g.connect(buf.id, osc.id, 0);
        Node scr = g.add(Type.SCRIPT, 0, 0); scr.text = "plc_selftest_tmp = in1 * 2; plc_selftest_tmp + 1"; g.connect(five.id, scr.id, 0);
        ProgramData pd = ProgramData.get(w);
        BlockPos me = BlockPos.ORIGIN;
        double oscA, oscB;
        pd.setVar("plc_selftest_in", 0); g.run(w, me);
        oscA = osc.out;
        pd.setVar("plc_selftest_in", 1); g.run(w, me);                 // rising edge 1
        oscB = osc.out;
        pd.setVar("plc_selftest_in", 0); g.run(w, me);
        pd.setVar("plc_selftest_in", 1); g.run(w, me);                 // rising edge 2
        for (int i = 0; i < 4; i++) g.run(w, me);                      // 0.4 s held
        check(fail, "AND", and.out, 0); check(fail, "OR", or.out, 1); check(fail, "NOT", not.out, 1);
        check(fail, "MATH 5x3", math.out, 15); check(fail, "COMPARE 15>14", cmp.out, 1); check(fail, "SELECT else", sel.out, 5);
        check(fail, "LATCH", latch.out, 1); check(fail, "TOGGLE 2 edges", tog.out, 0); check(fail, "COUNTER", cnt.out, 2);
        check(fail, "ON-DELAY 0.3 s", ond.out, 1); check(fail, "SCRIPT", scr.out, 11);
        if (oscA == oscB) fail.add("loop node did not flip");
        if (!g.error.isEmpty()) fail.add("error: " + g.error);
        pd.vars.remove("plc_selftest_in"); pd.vars.remove("plc_selftest_tmp");
        return fail.isEmpty() ? "§aplc selftest: 12/12 PASS" : "§cplc selftest FAIL: " + String.join("; ", fail);
    }

    private static void check(List<String> fail, String what, double got, double want) { if (Math.abs(got - want) > 1e-6) fail.add(what + " = " + Expr.fmt(got) + " (want " + Expr.fmt(want) + ")"); }
}
