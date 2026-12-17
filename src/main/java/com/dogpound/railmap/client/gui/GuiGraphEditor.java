package com.dogpound.railmap.client.gui;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.api.Expr;
import com.dogpound.railmap.program.Graph;
import com.dogpound.railmap.program.PacketPlc;
import com.dogpound.railmap.program.PlcEvents;
import com.dogpound.railmap.program.TileLogicController;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * The Logic Controller's node editor (her 12-10 ask: "program by drag-and-connect ... more advanced than the rocket
 * mod's menus, optional code mode"). Drag a part from the palette onto the board, drag from a node's output (right dot)
 * to another node's input (left dot) to wire them, click a node to set it up on the right. Wires glow green while they
 * carry an "on" value - the controller's live values, updated twice a second. Right-click a node to delete it.
 * Wheel = zoom, drag the empty board = pan, Ctrl+Z undo, Ctrl+C / Ctrl+V copy / paste (node or whole program, through
 * the system clipboard, so programs can be shared as text), Ctrl+S save to the controller. FILES keeps programs on disk.
 */
public class GuiGraphEditor extends GuiScreen {
    private static final int NW = 100, BAR_H = 26;
    private int PAL_W = 108, INS_W = 160;
    private static final Map<Long, double[]> VIEW = new HashMap<>();   // pan + zoom per controller, kept between openings

    private final TileLogicController tile;
    private final BlockPos pos;
    private Graph g;
    private final Deque<NBTTagCompound> undo = new ArrayDeque<>();
    private boolean dirty;
    private PrideFrame f;
    private int canX, canY, canW, canH;
    private double panX = 40, panY = 30, zoom = 1;
    private int sel = -1, palScroll, codeScroll;
    private int mode;                                     // 0 graph, 1 code, 2 files
    private enum Drag { NONE, MOVE, PAN, WIRE, PALETTE }
    private Drag drag = Drag.NONE;
    private int dragNode;
    private Graph.Type dragType, armedType;
    private int armedWire = -1;                              // click-click wiring / placing (no drag needed)
    private double grabX, grabY;
    private GuiTextField nameField, textField, numField;
    private int selFieldsFor = -2;
    private String flash = "";
    private long flashUntil;
    private final List<Graph.Type> palette = new ArrayList<>();

    public GuiGraphEditor(TileLogicController tile) {
        this.tile = tile;
        pos = tile.getPos();
        NBTTagCompound fresh = PacketPlc.clientGraph != null && PacketPlc.clientGraphPos == pos.toLong() ? PacketPlc.clientGraph : null;
        PacketPlc.clientGraph = null;
        g = Graph.read(fresh != null ? fresh : tile.graph.write(false));
        double[] v = VIEW.get(pos.toLong());
        if (v != null) { panX = v[0]; panY = v[1]; zoom = v[2]; sel = (int) v[3]; }
        for (Graph.Cat c : Graph.Cat.values()) for (Graph.Type t : Graph.Type.values()) if (t.cat == c) palette.add(t);
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        f = PrideFrame.fit(width, height);
        PAL_W = Math.max(78, Math.min(108, f.cw / 6));
        INS_W = Math.max(118, Math.min(170, f.cw / 4));
        bar = shortBar() ? BAR_SHORT : BAR_LONG;
        canX = f.cx + PAL_W + 6; canY = f.cy; canW = f.cw - PAL_W - INS_W - 12; canH = f.ch - BAR_H - 4;
        int ix = f.x + f.w - 10 - INS_W;
        nameField = new GuiTextField(1, fontRenderer, ix + 4, f.cy + 18, INS_W - 8, 14);
        nameField.setMaxStringLength(32);
        nameField.setText(g.name);
        textField = new GuiTextField(2, fontRenderer, ix + 4, 0, INS_W - 8, 14);
        textField.setMaxStringLength(400);
        numField = new GuiTextField(3, fontRenderer, ix + 4, 0, INS_W - 8, 14);
        numField.setMaxStringLength(16);
        selFieldsFor = -2;
        if (!VIEW.containsKey(pos.toLong())) fit();
    }

    /** zoom and pan so the whole program is on the board */
    private void fit() {
        if (g.nodes.isEmpty()) { zoom = 1; panX = 20; panY = 20; return; }
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
        for (Graph.Node n : g.nodes) { x0 = Math.min(x0, n.x); y0 = Math.min(y0, n.y); x1 = Math.max(x1, n.x + NW); y1 = Math.max(y1, n.y + nodeH(n)); }
        double bw = x1 - x0 + 30, bh = y1 - y0 + 30;
        zoom = Math.max(0.4, Math.min(1.2, Math.min(canW / bw, canH / bh)));
        panX = (canW / zoom - (x1 - x0)) / 2 - x0;
        panY = (canH / zoom - (y1 - y0)) / 2 - y0;
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        VIEW.put(pos.toLong(), new double[]{panX, panY, zoom, sel});
    }

    @Override public boolean doesGuiPauseGame() { return false; }

    // ---- helpers -----------------------------------------------------------------------------------------------------
    private void snapshot() { undo.push(g.write(false)); while (undo.size() > 40) undo.removeLast(); dirty = true; }
    private void say(String s) { flash = s; flashUntil = System.currentTimeMillis() + 3500; }
    private double cx(int mx) { return (mx - canX) / zoom - panX; }
    private double cy(int my) { return (my - canY) / zoom - panY; }
    private boolean inCanvas(int mx, int my) { return mx >= canX && my >= canY && mx < canX + canW && my < canY + canH; }
    private static boolean in(int mx, int my, int x, int y, int w, int h) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    private static int nodeH(Graph.Node n) { return 34 + Math.max(1, n.type.inputs) * 11; }
    private static double inPortY(Graph.Node n, int i) { return n.y + 20 + i * 11; }
    private static double outPortY(Graph.Node n) { return n.y + 20; }

    private Graph.Node live(Graph.Node n) {
        Graph.Node l = tile.graph.node(n.id);
        return l != null && l.type == n.type ? l : null;
    }

    private Graph.Node nodeAt(double x, double y) {
        for (int i = g.nodes.size() - 1; i >= 0; i--) {
            Graph.Node n = g.nodes.get(i);
            if (x >= n.x - 4 && x <= n.x + NW + 4 && y >= n.y && y <= n.y + nodeH(n)) return n;
        }
        return null;
    }

    /** an input port under the point: {node id, port} */
    private int[] inPortAt(double x, double y) {
        for (Graph.Node n : g.nodes)
            for (int i = 0; i < n.type.inputs; i++)
                if (Math.abs(x - n.x) <= 5 && Math.abs(y - inPortY(n, i)) <= 5) return new int[]{n.id, i};
        return null;
    }

    private Graph.Node outPortAt(double x, double y) {
        for (Graph.Node n : g.nodes)
            if (n.type.cat != Graph.Cat.OUT || n.type == Graph.Type.OUT_REDSTONE)
                if (Math.abs(x - (n.x + NW)) <= 5 && Math.abs(y - outPortY(n)) <= 5) return n;
        return null;
    }

    // ---- drawing -----------------------------------------------------------------------------------------------------
    @Override
    public void drawScreen(int mx, int my, float pt) {
        String state = !tile.powered() ? "§cNO 12 V - stopped" : tile.running() ? "§aRUN" : "§eSTOP (key)";
        f.draw(this, "LOGIC CONTROLLER" + (g.name.isEmpty() ? "" : " - " + g.name) + (dirty ? " §e(unsaved)" : ""), state + "  §7" + pos.getX() + "," + pos.getY() + "," + pos.getZ());
        drawPalette(mx, my);
        if (mode == 0) drawCanvas(mx, my);
        else if (mode == 1) drawCode();
        else drawFiles(mx, my);
        drawInspector(mx, my);
        drawBar(mx, my);
        if (drag == Drag.PALETTE && dragType != null) {
            PrideFrame.tile(mx - 40, my - 6, 80, 14, dragType.cat.colour, true, false);
            fontRenderer.drawStringWithShadow(dragType.label, mx - 36, my - 3, 0xFFFFFF);
        }
        super.drawScreen(mx, my, pt);
    }

    private void drawPalette(int mx, int my) {
        int x = f.cx, y = f.cy, h = f.ch - BAR_H - 4;
        PrideFrame.card(x, y, PAL_W, h, PrideFrame.PINK);
        PrideFrame.clip(x, y + 1, PAL_W, h - 1);
        int yy = y + 4 - palScroll;
        Graph.Cat last = null;
        for (Graph.Type t : palette) {
            if (t.cat != last) {
                last = t.cat;
                fontRenderer.drawStringWithShadow("§l" + (t.cat == Graph.Cat.IN ? "INPUTS" : t.cat == Graph.Cat.LOGIC ? "LOGIC" : "OUTPUTS"), x + 4, yy + 2, t.cat.colour);
                yy += 13;
            }
            boolean over = in(mx, my, x + 2, yy, PAL_W - 4, 12) && my > y && my < y + h;
            PrideFrame.tile(x + 2, yy, PAL_W - 4, 12, t.cat.colour, over, false);
            fontRenderer.drawString(t.label, x + 6, yy + 3, 0xFFFFFF);
            if (over) hoverHelp = t.help;
            yy += 13;
        }
        palTotal = yy + palScroll - y;
        PrideFrame.unclip();
        PrideFrame.scrollbar(x + PAL_W - 4, y + 2, h - 4, palScroll, h, palTotal);
    }

    private int palTotal;
    private String hoverHelp;

    private void drawCanvas(int mx, int my) {
        Gui.drawRect(canX, canY, canX + canW, canY + canH, 0xC0060410);
        PrideFrame.clip(canX, canY, canW, canH);
        GlStateManager.pushMatrix();
        GlStateManager.translate(canX, canY, 0);
        GlStateManager.scale(zoom, zoom, 1);
        GlStateManager.translate(panX, panY, 0);
        // grid
        int step = 20;
        double gx0 = Math.floor(-panX / step) * step, gy0 = Math.floor(-panY / step) * step;
        for (double gx = gx0; gx < -panX + canW / zoom; gx += step) Gui.drawRect((int) gx, (int) -panY, (int) gx + 1, (int) (-panY + canH / zoom), 0x14FFFFFF);
        for (double gy = gy0; gy < -panY + canH / zoom; gy += step) Gui.drawRect((int) -panX, (int) gy, (int) (-panX + canW / zoom), (int) gy + 1, 0x14FFFFFF);
        // wires
        for (Graph.Link l : g.links) {
            Graph.Node a = g.node(l.from), b = g.node(l.to);
            if (a == null || b == null) continue;
            Graph.Node la = live(a);
            boolean on = la != null && Math.abs(la.out) > 1e-9;
            wire(a.x + NW, outPortY(a), b.x, inPortY(b, l.port), on ? 0xFF5BE37D : 0xFF7A7488);
        }
        if (armedWire >= 0 && g.node(armedWire) != null) { Graph.Node a = g.node(armedWire); wire(a.x + NW, outPortY(a), cx(mx), cy(my), PrideFrame.BLUE); }
        if (drag == Drag.WIRE) {
            Graph.Node a = g.node(dragNode);
            if (a != null) wire(a.x + NW, outPortY(a), cx(mx), cy(my), PrideFrame.PINK);
        }
        for (Graph.Node n : g.nodes) drawNode(n, mx, my);
        GlStateManager.popMatrix();
        PrideFrame.unclip();
        if (g.nodes.isEmpty()) {
            String[] tip = {"Drag parts from the left onto this board.", "Drag from a node's right dot to another node's left dot to wire them.",
                    "Click a node to set it up on the right; right-click deletes it.", "Then SAVE TO CONTROLLER (Ctrl+S)."};
            int ty = canY + 8;
            for (String t1 : tip) for (String t2 : fontRenderer.listFormattedStringToWidth("§7" + t1, canW - 12)) { fontRenderer.drawString(t2, canX + 6, ty, 0xFFFFFF); ty += 10; }
        }
        fontRenderer.drawString("§8" + Math.round(zoom * 100) + "%", canX + canW - 30, canY + canH - 10, 0xFFFFFF);
    }

    private void drawNode(Graph.Node n, int mx, int my) {
        int h = nodeH(n);
        boolean selected = n.id == sel;
        Gui.drawRect(n.x - 1, n.y - 1, n.x + NW + 1, n.y + h + 1, selected ? PrideFrame.PINK : 0xFF000000);
        Gui.drawRect(n.x, n.y, n.x + NW, n.y + h, PrideFrame.TILE);
        Gui.drawRect(n.x, n.y, n.x + NW, n.y + 12, n.type.cat.colour);
        fontRenderer.drawStringWithShadow(n.type.label, n.x + 3, n.y + 2, 0xFFFFFF);
        fontRenderer.drawString("§8#" + n.id, n.x + NW - 3 - fontRenderer.getStringWidth("#" + n.id), n.y + 2, 0xFFFFFF);
        for (int i = 0; i < n.type.inputs; i++) {
            int py = (int) inPortY(n, i);
            Gui.drawRect(n.x - 3, py - 3, n.x + 3, py + 3, g.feeding(n.id, i) != null ? 0xFFF0F0F0 : 0xFF55505F);
            String pl = n.type == Graph.Type.SELECT ? new String[]{"if", "then", "else"}[i] : n.type == Graph.Type.LATCH ? new String[]{"set", "reset"}[i]
                    : n.type == Graph.Type.COUNTER ? new String[]{"count", "reset"}[i] : n.type.inputs > 1 ? String.valueOf((char) ('A' + i)) : "in";
            fontRenderer.drawString("§7" + pl, n.x + 5, py - 4, 0xFFFFFF);
        }
        if (n.type.cat != Graph.Cat.OUT || n.type == Graph.Type.OUT_REDSTONE) {
            int py = (int) outPortY(n);
            Gui.drawRect(n.x + NW - 3, py - 3, n.x + NW + 3, py + 3, 0xFFF5A9B8);
        }
        Graph.Node l = live(n);
        String val = l == null ? "§8new" : (Math.abs(l.out) > 1e-9 ? "§a" : "§7") + Expr.fmt(l.out);
        fontRenderer.drawString(val, n.x + NW - 6 - fontRenderer.getStringWidth(val), (int) outPortY(n) - 4, 0xFFFFFF);
        String d = n.describe().substring(n.type.label.length()).trim();
        if (!d.isEmpty()) fontRenderer.drawString("§7" + fontRenderer.trimStringToWidth(d, NW - 6), n.x + 3, n.y + h - 10, 0xFFFFFF);
    }

    private void wire(double x0, double y0, double x1, double y1, int col) {
        double dx = Math.max(30, Math.abs(x1 - x0) * 0.5);
        GlStateManager.disableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.glLineWidth((float) Math.max(1.5, 2.5 * zoom));
        Tessellator t = Tessellator.getInstance();
        BufferBuilder b = t.getBuffer();
        b.begin(GL11.GL_LINE_STRIP, DefaultVertexFormats.POSITION_COLOR);
        float r = (col >> 16 & 255) / 255f, gg = (col >> 8 & 255) / 255f, bl = (col & 255) / 255f;
        for (int i = 0; i <= 24; i++) {
            double s = i / 24.0, u = 1 - s;
            double x = u * u * u * x0 + 3 * u * u * s * (x0 + dx) + 3 * u * s * s * (x1 - dx) + s * s * s * x1;
            double y = u * u * u * y0 + 3 * u * u * s * y0 + 3 * u * s * s * y1 + s * s * s * y1;
            b.pos(x, y, 0).color(r, gg, bl, 1f).endVertex();
        }
        t.draw();
        GlStateManager.glLineWidth(1f);
        GlStateManager.enableTexture2D();
    }

    private void drawCode() {
        Gui.drawRect(canX, canY, canX + canW, canY + canH, 0xC0060410);
        List<String> lines = new ArrayList<>(Arrays.asList(("// the program as text - every node, its settings and what feeds it (#n = node n)\n"
                + "// code mode: put a SCRIPT node in - statements like  speed = in1 * 2; speed > 40\n" + g.code()).split("\n")));
        PrideFrame.clip(canX, canY, canW, canH);
        int y = canY + 4 - codeScroll * 10;
        for (String s : lines) {
            fontRenderer.drawString(s.startsWith("//") ? "§7" + s : "§f" + s, canX + 6, y, 0xFFFFFF);
            y += 10;
        }
        PrideFrame.unclip();
        PrideFrame.scrollbar(canX + canW - 4, canY + 2, canH - 4, codeScroll * 10, canH, lines.size() * 10 + 8);
    }

    private List<String> files = new ArrayList<>();

    private static File dir() { File d = new File(net.minecraft.client.Minecraft.getMinecraft().gameDir, "irextras/graphs"); d.mkdirs(); return d; }

    private void drawFiles(int mx, int my) {
        Gui.drawRect(canX, canY, canX + canW, canY + canH, 0xC0060410);
        fontRenderer.drawStringWithShadow("§lSaved programs §7(" + dir().getPath() + ")", canX + 6, canY + 4, 0xFFFFFF);
        int y = canY + 18;
        if (files.isEmpty()) fontRenderer.drawString("§7Nothing saved yet - SAVE FILE writes this program here (name = the program's name).", canX + 6, y, 0xFFFFFF);
        for (String s : files) {
            if (y > canY + canH - 16) break;
            PrideFrame.button(canX + 6, y, Math.min(260, canW - 12), 14, s, PrideFrame.BUTTON, mx, my);
            y += 16;
        }
    }

    private void drawInspector(int mx, int my) {
        int x = f.x + f.w - 10 - INS_W, y = f.cy, h = f.ch - BAR_H - 4;
        PrideFrame.card(x, y, INS_W, h, PrideFrame.BLUE);
        fontRenderer.drawString("§7Program name", x + 4, y + 6, 0xFFFFFF);
        nameField.drawTextBox();
        Graph.Node n = g.node(sel);
        int yy = y + 40;
        if (n == null) {
            selFieldsFor = -2;
            String err = tile.graph.error;
            List<String> help = new ArrayList<>(Arrays.asList("§fHow it works", "§7Inputs read the railway, logic combines them, outputs drive it.", "",
                    "§70 = off, anything else = on. Wires glow §agreen§7 when on.", "", "§7Panel parts, screens and desks share §fvariables§7 and §fchannels§7 with this.",
                    "", "§7Wheel or +/- zoom, F fits all, drag the board or arrows to pan. Ctrl+Z undo, Ctrl+C/V copy.", "", "§7Redstone out: §f" + tile.graph.redstone));
            if (!err.isEmpty()) { help.add(""); help.add("§c§lERROR"); help.addAll(fontRenderer.listFormattedStringToWidth("§c" + err, INS_W - 8)); }
            if (hoverHelp != null) { help.add(""); help.addAll(fontRenderer.listFormattedStringToWidth("§b" + hoverHelp, INS_W - 8)); }
            for (String s0 : help) for (String s : s0.isEmpty() ? Collections.singletonList("") : fontRenderer.listFormattedStringToWidth(s0, INS_W - 8)) { if (yy > y + h - 10) break; fontRenderer.drawString(s, x + 4, yy, 0xFFFFFF); yy += 10; }
            hoverHelp = null;
            return;
        }
        hoverHelp = null;
        if (selFieldsFor != n.id) {
            selFieldsFor = n.id;
            textField.setText(n.text);
            numField.setText(Expr.fmt(n.num));
        }
        fontRenderer.drawStringWithShadow("§l#" + n.id + " " + n.type.label, x + 4, yy, n.type.cat.colour);
        yy += 11;
        for (String s : fontRenderer.listFormattedStringToWidth("§7" + n.type.help, INS_W - 8)) { fontRenderer.drawString(s, x + 4, yy, 0xFFFFFF); yy += 9; }
        yy += 4;
        String p = n.type.params;
        if (p.contains("C")) {
            fontRenderer.drawString("§7Channel", x + 4, yy + 3, 0xFFFFFF);
            PrideFrame.button(x + 60, yy, 16, 14, "-", PrideFrame.BUTTON, mx, my);
            fontRenderer.drawStringWithShadow("§f" + n.ch + " " + chName(n.ch), x + 80, yy + 3, 0xFFFFFF);
            PrideFrame.button(x + INS_W - 20, yy, 16, 14, "+", PrideFrame.BUTTON, mx, my);
            yy += 18;
        }
        if (p.contains("O")) {
            fontRenderer.drawString("§7Mode", x + 4, yy + 3, 0xFFFFFF);
            PrideFrame.button(x + 60, yy, INS_W - 64, 14, n.opName(), PrideFrame.TILE_ON, mx, my);
            yy += 18;
        }
        if (p.contains("N")) {
            fontRenderer.drawString("§7" + (n.type == Graph.Type.TIMER || n.type == Graph.Type.CLOCK ? "Seconds" : n.type == Graph.Type.TRAIN || n.type == Graph.Type.STOPPED ? "Radius (blocks)" : n.type == Graph.Type.COUNTER ? "Wrap at (0 = never)" : n.type == Graph.Type.COMPARE || n.type == Graph.Type.MATH ? "B when not wired" : "Number"), x + 4, yy, 0xFFFFFF);
            numField.y = yy + 10;
            numField.drawTextBox();
            yy += 28;
        }
        if (p.contains("T")) {
            String lab = n.type == Graph.Type.MACHINE ? "Reading (key)" : n.type == Graph.Type.CONTROL || n.type == Graph.Type.OUT_PRESS || n.type == Graph.Type.OUT_SET ? "Control id"
                    : n.type == Graph.Type.SCRIPT ? "Code (; between lines)" : n.type == Graph.Type.EVENT ? "Event (* = any)" : n.type == Graph.Type.EXPR ? "Expression" : n.type.cat == Graph.Cat.OUT && n.type != Graph.Type.OUT_VAR ? "Text" : "Variable name";
            fontRenderer.drawString("§7" + lab, x + 4, yy, 0xFFFFFF);
            textField.y = yy + 10;
            textField.drawTextBox();
            yy += 28;
        }
        if (n.type.hasPos()) {
            yy = pickRow(n, 1, n.pos, x, yy, mx, my, n.type == Graph.Type.OUT_ROUTE ? "From signal" : "Block");
            if (n.type.hasPos2()) yy = pickRow(n, 2, n.pos2, x, yy, mx, my, "To signal");
        }
        Graph.Node l = live(n);
        fontRenderer.drawString("§7Live value: " + (l == null ? "§8(save first)" : "§f" + Expr.fmt(l.out)), x + 4, yy + 2, 0xFFFFFF);
        yy += 14;
        PrideFrame.button(x + 4, yy, INS_W - 8, 14, "§cDELETE NODE", 0xFF4A1820, mx, my);
    }

    private int pickRow(Graph.Node n, int which, long lp, int x, int yy, int mx, int my, String lab) {
        BlockPos q = BlockPos.fromLong(lp);
        fontRenderer.drawString("§7" + lab + ": " + (lp == 0 ? "§cnot set" : "§f" + q.getX() + ", " + q.getY() + ", " + q.getZ()), x + 4, yy, 0xFFFFFF);
        PrideFrame.button(x + 4, yy + 10, INS_W - 8, 14, "PICK IN WORLD" + (which == 2 ? " (2)" : ""), 0xFF24408E, mx, my);
        return yy + 28;
    }

    private String chName(int ch) {
        try { String s = com.dogpound.railmap.program.PacketProgram.client.channelName[ch]; return s == null || s.isEmpty() ? "" : "§7" + s; }
        catch (RuntimeException e) { return ""; }
    }

    private static final String[] BAR_LONG = {"SAVE TO CONTROLLER", "UNDO", "COPY", "PASTE", "CODE", "FILES", "SAVE FILE", "CLEAR", "CLOSE"};
    private static final String[] BAR_SHORT = {"SAVE", "UNDO", "COPY", "PASTE", "CODE", "FILES", "EXPORT", "CLEAR", "CLOSE"};
    private String[] bar = BAR_LONG;

    private boolean shortBar() {
        int w = 0;
        for (String b : BAR_LONG) w += fontRenderer.getStringWidth(b) + 14;
        return w > f.cw - 60;
    }

    private int barX(int i) {
        int x = f.cx;
        for (int k = 0; k < i; k++) x += fontRenderer.getStringWidth(bar[k]) + 14;
        return x;
    }

    private void drawBar(int mx, int my) {
        int y = f.y + f.h - BAR_H;
        for (int i = 0; i < bar.length; i++) {
            String s = i == 4 && mode == 1 ? "GRAPH" : i == 5 && mode == 2 ? "GRAPH" : bar[i];
            int col = i == 0 ? (dirty ? 0xFF2E8B57 : 0xFF2A5A40) : i == 7 ? 0xFF4A1820 : (i == 4 && mode == 1) || (i == 5 && mode == 2) ? PrideFrame.TILE_ON : PrideFrame.BUTTON;
            PrideFrame.button(barX(i), y, fontRenderer.getStringWidth(bar[i]) + 10, 18, s, col, mx, my);
        }
        if (System.currentTimeMillis() < flashUntil) { int fw = fontRenderer.getStringWidth(flash); Gui.drawRect(canX, canY + canH - 14, canX + Math.min(canW, fw + 8), canY + canH, 0xE0000000); fontRenderer.drawStringWithShadow(flash, canX + 4, canY + canH - 11, 0xFFFFFF); }
    }

    // ---- input -------------------------------------------------------------------------------------------------------
    @Override
    protected void mouseClicked(int mx, int my, int button) throws IOException {
        int ix = f.x + f.w - 10 - INS_W;
        nameField.mouseClicked(mx, my, button);
        Graph.Node n = g.node(sel);
        if (n != null) { if (n.type.params.contains("T")) textField.mouseClicked(mx, my, button); if (n.type.params.contains("N")) numField.mouseClicked(mx, my, button); }
        // bottom bar
        int by = f.y + f.h - BAR_H;
        for (int i = 0; i < bar.length; i++) if (in(mx, my, barX(i), by, fontRenderer.getStringWidth(bar[i]) + 10, 18)) { commitFields(); bar(i); return; }
        // inspector
        if (mx >= ix) { if (n != null && button == 0) inspectorClick(n, mx, my, ix); return; }
        // palette
        if (mx < f.cx + PAL_W && my >= f.cy && my < f.cy + f.ch - BAR_H - 4) {
            int yy = f.cy + 4 - palScroll;
            Graph.Cat last = null;
            for (Graph.Type t : palette) {
                if (t.cat != last) { last = t.cat; yy += 13; }
                if (in(mx, my, f.cx + 2, yy, PAL_W - 4, 12)) { drag = Drag.PALETTE; dragType = t; return; }
                yy += 13;
            }
            return;
        }
        if (mode == 2 && inCanvas(mx, my)) { filesClick(mx, my); return; }
        if (mode != 0 || !inCanvas(mx, my)) return;
        commitFields();
        double x = cx(mx), y = cy(my);
        if (armedType != null && button == 0) {
            if (g.nodes.size() < Graph.MAX_NODES) { snapshot(); sel = g.add(armedType, (int) Math.round((x - NW / 2.0) / 4) * 4, (int) Math.round((y - 6) / 4) * 4).id; }
            armedType = null;
            return;
        }
        if (armedWire >= 0 && button == 0) {
            int[] ip = inPortAt(x, y);
            if (ip != null && ip[0] != armedWire) { snapshot(); g.connect(armedWire, ip[0], ip[1]); say("§aWired"); }
            armedWire = -1;
            if (ip != null) return;
        }
        if (button == 1) {
            Graph.Node hit = nodeAt(x, y);
            if (hit != null) { snapshot(); g.remove(hit.id); if (sel == hit.id) sel = -1; }
            return;
        }
        Graph.Node out = outPortAt(x, y);
        if (out != null) { drag = Drag.WIRE; dragNode = out.id; return; }
        int[] ip = inPortAt(x, y);
        if (ip != null) {
            Graph.Link l = g.feeding(ip[0], ip[1]);
            if (l != null) { snapshot(); g.links.remove(l); drag = Drag.WIRE; dragNode = l.from; }
            return;
        }
        Graph.Node hit = nodeAt(x, y);
        if (hit != null) {
            sel = hit.id;
            g.nodes.remove(hit);
            g.nodes.add(hit);                                                      // on top
            snapshot();
            drag = Drag.MOVE; dragNode = hit.id; grabX = x - hit.x; grabY = y - hit.y;
            return;
        }
        sel = -1;
        drag = Drag.PAN; grabX = mx; grabY = my;
    }

    @Override
    protected void mouseClickMove(int mx, int my, int button, long time) {
        if (drag == Drag.MOVE) {
            Graph.Node n = g.node(dragNode);
            if (n != null) { n.x = (int) Math.round((cx(mx) - grabX) / 4) * 4; n.y = (int) Math.round((cy(my) - grabY) / 4) * 4; }
        } else if (drag == Drag.PAN) {
            panX += (mx - grabX) / zoom; panY += (my - grabY) / zoom; grabX = mx; grabY = my;
        }
    }

    @Override
    protected void mouseReleased(int mx, int my, int state) {
        if (drag == Drag.WIRE && inCanvas(mx, my)) {
            int[] ip = inPortAt(cx(mx), cy(my));
            if (ip != null && ip[0] != dragNode) { snapshot(); g.connect(dragNode, ip[0], ip[1]); }
            else if (outPortAt(cx(mx), cy(my)) != null && outPortAt(cx(mx), cy(my)).id == dragNode) { armedWire = dragNode; say("§bNow click an input (left dot)"); }
        } else if (drag == Drag.PALETTE && dragType != null && mx < f.cx + PAL_W) {
            armedType = dragType; say("§bClick the board to place " + dragType.label);
        } else if (drag == Drag.PALETTE && dragType != null && mode == 0 && inCanvas(mx, my)) {
            if (g.nodes.size() >= Graph.MAX_NODES) say("§cA controller holds " + Graph.MAX_NODES + " nodes");
            else { snapshot(); Graph.Node n = g.add(dragType, (int) Math.round((cx(mx) - NW / 2.0) / 4) * 4, (int) Math.round((cy(my) - 6) / 4) * 4); sel = n.id; }
        }
        drag = Drag.NONE;
        dragType = null;
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel == 0) return;
        int mx = Mouse.getEventX() * width / mc.displayWidth, my = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        if (mx < f.cx + PAL_W) { palScroll = Math.max(0, Math.min(Math.max(0, palTotal - (f.ch - BAR_H - 4)), palScroll - Integer.signum(wheel) * 26)); return; }
        if (mode == 1) { codeScroll = Math.max(0, codeScroll - Integer.signum(wheel) * 3); return; }
        if (!inCanvas(mx, my)) return;
        double bx = cx(mx), by = cy(my);
        zoom = Math.max(0.4, Math.min(1.8, zoom * (wheel > 0 ? 1.12 : 1 / 1.12)));
        panX = (mx - canX) / zoom - bx; panY = (my - canY) / zoom - by;           // keep the point under the mouse still
    }

    private void inspectorClick(Graph.Node n, int mx, int my, int x) {
        int yy = f.cy + 40 + 11;
        yy += fontRenderer.listFormattedStringToWidth("§7" + n.type.help, INS_W - 8).size() * 9 + 4;
        String p = n.type.params;
        if (p.contains("C")) {
            if (in(mx, my, x + 60, yy, 16, 14)) { snapshot(); n.ch = n.ch <= 1 ? 64 : n.ch - 1; }
            if (in(mx, my, x + INS_W - 20, yy, 16, 14)) { snapshot(); n.ch = n.ch >= 64 ? 1 : n.ch + 1; }
            yy += 18;
        }
        if (p.contains("O")) { if (in(mx, my, x + 60, yy, INS_W - 64, 14)) { snapshot(); n.op = (n.op + 1) % n.type.ops.length; } yy += 18; }
        if (p.contains("N")) yy += 28;
        if (p.contains("T")) yy += 28;
        if (n.type.hasPos()) {
            if (in(mx, my, x + 4, yy + 10, INS_W - 8, 14)) { pick(n, 1); return; }
            yy += 28;
            if (n.type.hasPos2()) { if (in(mx, my, x + 4, yy + 10, INS_W - 8, 14)) { pick(n, 2); return; } yy += 28; }
        }
        yy += 14;
        if (in(mx, my, x + 4, yy, INS_W - 8, 14)) { snapshot(); g.remove(n.id); sel = -1; }
    }

    /** save, then let the next world click set this node's block (the server re-opens the editor) */
    private void pick(Graph.Node n, int which) {
        commitFields();
        save();
        NBTTagCompound d = new NBTTagCompound();
        d.setInteger("node", n.id);
        d.setInteger("which", which);
        RailMap.NETWORK.sendToServer(PacketPlc.of(PacketPlc.LINK, pos, d));
        PlcEvents.clientArmed = true;
        mc.displayGuiScreen(null);
    }

    private void commitFields() {
        Graph.Node n = g.node(selFieldsFor);
        g.name = nameField.getText().trim();
        if (n == null) return;
        if (n.type.params.contains("T") && !textField.getText().equals(n.text)) { snapshot(); n.text = textField.getText(); }
        if (n.type.params.contains("N")) {
            try { double v = Double.parseDouble(numField.getText().trim()); if (v != n.num) { snapshot(); n.num = v; } }
            catch (NumberFormatException ignored) { numField.setText(Expr.fmt(n.num)); }
        }
    }

    private void bar(int i) {
        switch (i) {
            case 0: save(); say("§aSaved to the controller"); break;
            case 1: if (!undo.isEmpty()) { g = Graph.read(undo.pop()); selFieldsFor = -2; dirty = true; say("§eUndone"); } break;
            case 2: copyText(g.write(false).toString()); say("§aWhole program copied to the clipboard (paste it into another controller)"); break;
            case 3: paste(); break;
            case 4: mode = mode == 1 ? 0 : 1; codeScroll = 0; break;
            case 5: mode = mode == 2 ? 0 : 2; listFiles(); break;
            case 6: saveFile(); break;
            case 7: snapshot(); g.nodes.clear(); g.links.clear(); sel = -1; say("§eCleared (Undo brings it back)"); break;
            default: if (dirty) save(); mc.displayGuiScreen(null);
        }
    }

    /** copy: the system clipboard when there is one, and always irextras/graphs/clipboard.snbt (works headless too) */
    private void copyText(String t) {
        setClipboardString(t);
        try { java.nio.file.Files.write(new File(dir(), "clipboard.snbt").toPath(), t.getBytes(java.nio.charset.StandardCharsets.UTF_8)); } catch (IOException ignored) { }
    }

    private static Graph parse(String t) {
        try { Graph in = Graph.read(JsonToNBT.getTagFromJson(t.trim())); return in.nodes.isEmpty() ? null : in; } catch (Exception e) { return null; }
    }

    private Graph clip() {
        Graph in = parse(getClipboardString());
        if (in != null) return in;
        try { return parse(new String(java.nio.file.Files.readAllBytes(new File(dir(), "clipboard.snbt").toPath()), java.nio.charset.StandardCharsets.UTF_8)); }
        catch (IOException e) { return null; }
    }

    private void save() {
        g.name = nameField.getText().trim();
        NBTTagCompound d = new NBTTagCompound();
        d.setTag("graph", g.write(false));
        RailMap.NETWORK.sendToServer(PacketPlc.of(PacketPlc.SAVE_GRAPH, pos, d));
        dirty = false;
    }

    /** paste a node / program from the clipboard next to what is there (new ids, wires kept inside the pasted part) */
    private void paste() {
        Graph in = clip();
        if (in == null) { say("§cThe clipboard holds no Logic Controller program"); return; }
        if (g.nodes.size() + in.nodes.size() > Graph.MAX_NODES) { say("§cToo many nodes for one controller"); return; }
        snapshot();
        Map<Integer, Integer> ids = new HashMap<>();
        int dx = 24, dy = 24;
        for (Graph.Node n : in.nodes) {
            Graph.Node c = g.add(n.type, n.x + dx, n.y + dy);
            c.ch = n.ch; c.op = n.op; c.text = n.text; c.num = n.num; c.pos = n.pos; c.pos2 = n.pos2;
            ids.put(n.id, c.id);
        }
        for (Graph.Link l : in.links) if (ids.containsKey(l.from) && ids.containsKey(l.to)) g.connect(ids.get(l.from), ids.get(l.to), l.port);
        if (g.name.isEmpty()) { g.name = in.name; nameField.setText(g.name); }
        say("§aPasted " + in.nodes.size() + " nodes");
        fit();
    }

    private void listFiles() {
        files.clear();
        String[] l = dir().list((d, n) -> n.endsWith(".snbt") && !n.equals("clipboard.snbt"));
        if (l != null) { Arrays.sort(l); for (String s : l) files.add(s.substring(0, s.length() - 5)); }
    }

    private void saveFile() {
        g.name = nameField.getText().trim();
        String nm = (g.name.isEmpty() ? "program" : g.name).replaceAll("[^A-Za-z0-9_ -]", "_");
        try { java.nio.file.Files.write(new File(dir(), nm + ".snbt").toPath(), g.write(false).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); say("§aSaved file " + nm); listFiles(); }
        catch (IOException e) { say("§cCould not write: " + e.getMessage()); }
    }

    private void filesClick(int mx, int my) {
        int y = canY + 18;
        for (String s : files) {
            if (y > canY + canH - 16) break;
            if (in(mx, my, canX + 6, y, Math.min(260, canW - 12), 14)) {
                try {
                    Graph in = parse(new String(java.nio.file.Files.readAllBytes(new File(dir(), s + ".snbt").toPath()), java.nio.charset.StandardCharsets.UTF_8));
                    if (in == null) throw new IOException("not a program");
                    snapshot();
                    g = in;
                    nameField.setText(g.name);
                    sel = -1;
                    mode = 0;
                    say("§aLoaded " + s + " - SAVE TO CONTROLLER to run it");
                    fit();
                } catch (IOException e) { say("§cCould not read " + s); }
                return;
            }
            y += 16;
        }
    }

    @Override
    protected void keyTyped(char c, int key) throws IOException {
        boolean ctrl = isCtrlKeyDown();
        if (ctrl && key == Keyboard.KEY_S) { commitFields(); save(); say("§aSaved to the controller"); return; }
        if (ctrl && key == Keyboard.KEY_Z && !textField.isFocused() && !numField.isFocused() && !nameField.isFocused()) { bar(1); return; }
        if (nameField.textboxKeyTyped(c, key)) { dirty = true; return; }
        if (textField.isFocused() && textField.textboxKeyTyped(c, key)) { if (key == Keyboard.KEY_RETURN) commitFields(); return; }
        if (numField.isFocused() && numField.textboxKeyTyped(c, key)) { if (key == Keyboard.KEY_RETURN) commitFields(); return; }
        Graph.Node n = g.node(sel);
        if (ctrl && key == Keyboard.KEY_C) {
            if (n != null) {
                Graph one = new Graph();
                Graph.Node c1 = one.add(n.type, n.x, n.y);
                c1.ch = n.ch; c1.op = n.op; c1.text = n.text; c1.num = n.num; c1.pos = n.pos; c1.pos2 = n.pos2;
                copyText(one.write(false).toString());
                say("§aNode copied");
            } else bar(2);
            return;
        }
        if (ctrl && key == Keyboard.KEY_V) { paste(); return; }
        if (key == Keyboard.KEY_DELETE && n != null) { snapshot(); g.remove(n.id); sel = -1; return; }
        // keyboard view control (trackpads, small screens): + / - zoom, arrows pan, Page Up / Down scroll the palette
        if (c == 'f' || c == 'F') { fit(); return; }
        if (c == '+' || c == '=') { zoom = Math.min(1.8, zoom * 1.12); return; }
        if (c == '-') { zoom = Math.max(0.4, zoom / 1.12); return; }
        if (key == Keyboard.KEY_EQUALS || key == Keyboard.KEY_ADD) { zoom = Math.min(1.8, zoom * 1.12); return; }
        if (key == Keyboard.KEY_MINUS || key == Keyboard.KEY_SUBTRACT) { zoom = Math.max(0.4, zoom / 1.12); return; }
        if (key == Keyboard.KEY_LEFT) { panX += 30 / zoom; return; }
        if (key == Keyboard.KEY_RIGHT) { panX -= 30 / zoom; return; }
        if (key == Keyboard.KEY_UP) { panY += 30 / zoom; return; }
        if (key == Keyboard.KEY_DOWN) { panY -= 30 / zoom; return; }
        if (key == Keyboard.KEY_NEXT) { palScroll = Math.min(Math.max(0, palTotal - (f.ch - BAR_H - 4)), palScroll + 78); return; }
        if (key == Keyboard.KEY_PRIOR) { palScroll = Math.max(0, palScroll - 78); return; }
        if (key == Keyboard.KEY_ESCAPE) { commitFields(); if (dirty) save(); }   // closing keeps your work
        super.keyTyped(c, key);
    }
}
