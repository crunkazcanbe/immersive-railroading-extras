package com.dogpound.railmap.big.client;

import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.grid.PanelHost;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.tileentity.TileEntity;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Every full-size machine's operator station (requested feature):
 * a concrete plinth under the console desk, and a big live screen on two posts behind it showing the machine's name,
 * RUN / STOP / FAULT, its status line, its 12 V and mains supply, every reading of its panel (displays and gauges) and
 * its lamps. It reads the same values the desk's own lamps, displays and gauges show (PanelHost), so it is always live;
 * the desk's buttons, keys and E-STOP below it stay the real controls.
 * Frame: the console's real px frame (BigRenderer.draw), front toward -z, the master block x 0..16.
 */
final class BigDashboard {
    private BigDashboard() {}

    // the screen board (px): x across the desk, bottom / top, z just behind the desk's back
    // over the desk's instrument hood (12-09: set behind the desk it sank into machines whose body or canopy comes right
    // up to the console - the sawmill's roof hid it); its posts stand in the hood
    private static final double X0 = -13.5, X1 = 29.5, Y0 = 22.0, Y1 = 44.0, Z = 8.0;
    // touch buttons along the bottom of the screen (px): the machine's own push buttons / E-STOP, pressed on the machine
    static final double BW = 6.2, BH = 3.4, BG = 0.7, BY = Y0 + 0.8;

    static void draw(TileEntity t, double d2, double[] camLocal) {
        if (!(t instanceof PanelHost h)) return;
        Minecraft mc = Minecraft.getMinecraft();
        GlStateManager.pushMatrix();
        GlStateManager.disableCull();
        plinth(mc, t);
        // an operator in front of the desk always sees the whole screen: where a machine's body or canopy comes up to
        // the console (coke ovens, washing plant, sawmill) it would hide it, so it is drawn over them from the front
        boolean front = camLocal != null && camLocal[2] < Z - 2 && d2 < 16 * 16;
        if (front) GlStateManager.disableDepth();
        board(buttons(panel(t)));
        if (d2 < 40 * 40) text(mc, t, h);
        if (front) GlStateManager.enableDepth();
        GlStateManager.enableCull();
        GlStateManager.popMatrix();
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        GlStateManager.enableTexture2D();
        GlStateManager.color(1, 1, 1, 1);
    }

    /** a 1 px concrete plinth under the desk, with an apron in front where the operator stands */
    private static void plinth(Minecraft mc, TileEntity t) {
        TextureAtlasSprite s = mc.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/concrete_silver");
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        GlStateManager.enableTexture2D();
        Tessellator tes = Tessellator.getInstance();
        BufferBuilder b = tes.getBuffer();
        b.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        double x0 = -17.5, x1 = 33.5, z0 = -6, z1 = 18.5, y = 1.2;
        tex(b, s, x0, y, z0, x1, y, z1, 1f, true);                                // top
        tex(b, s, x0, 0, z0, x1, y, z0, 0.8f, false);                             // front edge
        tex(b, s, x0, 0, z1, x1, y, z1, 0.8f, false);
        sideX(b, s, x0, z0, z1, y); sideX(b, s, x1, z0, z1, y);
        tes.draw();
    }

    private static void sideX(BufferBuilder b, TextureAtlasSprite s, double x, double z0, double z1, double y) {
        float c = 0.62f;
        double u0 = s.getMinU(), u1 = s.getInterpolatedU(Math.min(16, (z1 - z0) % 16 + 1)), v0 = s.getMinV(), v1 = s.getInterpolatedV(y);
        b.pos(x, 0, z0).tex(u0, v1).color(c, c, c, 1f).endVertex();
        b.pos(x, y, z0).tex(u0, v0).color(c, c, c, 1f).endVertex();
        b.pos(x, y, z1).tex(u1, v0).color(c, c, c, 1f).endVertex();
        b.pos(x, 0, z1).tex(u1, v1).color(c, c, c, 1f).endVertex();
    }

    /** a textured rectangle tiled in 16 px squares: horizontal (top) or vertical facing z */
    private static void tex(BufferBuilder b, TextureAtlasSprite s, double x0, double y0, double z0, double x1, double y1, double z1, float c, boolean top) {
        double a0 = x0, a1 = x1, c0 = top ? z0 : y0, c1 = top ? z1 : y1;
        for (double i = a0; i < a1; i += 16)
            for (double j = c0; j < c1; j += 16) {
                double i1 = Math.min(a1, i + 16), j1 = Math.min(c1, j + 16);
                double u0 = s.getMinU(), u1 = s.getInterpolatedU(i1 - i), v0 = s.getMinV(), v1 = s.getInterpolatedV(j1 - j);
                if (top) {
                    b.pos(i, y0, j).tex(u0, v0).color(c, c, c, 1f).endVertex();
                    b.pos(i, y0, j1).tex(u0, v1).color(c, c, c, 1f).endVertex();
                    b.pos(i1, y0, j1).tex(u1, v1).color(c, c, c, 1f).endVertex();
                    b.pos(i1, y0, j).tex(u1, v0).color(c, c, c, 1f).endVertex();
                } else {
                    b.pos(i, j, z0).tex(u0, v1).color(c, c, c, 1f).endVertex();
                    b.pos(i, j1, z0).tex(u0, v0).color(c, c, c, 1f).endVertex();
                    b.pos(i1, j1, z0).tex(u1, v0).color(c, c, c, 1f).endVertex();
                    b.pos(i1, j, z0).tex(u1, v1).color(c, c, c, 1f).endVertex();
                }
            }
    }

    /** the screen's steel frame on two posts, and the dark glass */
    /** the machine's push buttons and E-STOP shown as touch buttons on the screen (6 at most), left to right */
    static List<Panel.C> buttons(Panel p) {
        List<Panel.C> out = new ArrayList<>();
        if (p == null) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Panel.C c : p.cs) if (!c.id.isEmpty() && (c.t == Panel.T.PUSH || c.t == Panel.T.MUSHROOM) && seen.add(c.id) && out.size() < 6) out.add(c);
        return out;
    }

    /** button k's rectangle {x0, y0, x1, y1} in px (the viewer's left is +x) */
    static double[] button(int k) {
        double xr = X1 - 1.0 - k * (BW + BG);
        return new double[]{xr - BW, BY, xr, BY + BH};
    }

    /** a world-relative vector (from the machine's block corner) in the console's px frame (BigRenderer.draw) */
    static double[] local(double dx, double dy, double dz, net.minecraft.util.EnumFacing f) {
        double a = Math.toRadians(90.0 * com.dogpound.railmap.big.BigSpec.turns(f)), x = dx - 0.5, z = dz - 0.5;
        double lx = x * Math.cos(a) + z * Math.sin(a), lz = -x * Math.sin(a) + z * Math.cos(a);   // undo rotate(-90 * turns)
        return new double[]{(lx + 0.5) * 16, dy * 16, (lz + 0.5) * 16};
    }

    /** the player clicked: a touch button on the screen of a full-size machine in front of them? (client) */
    static boolean click(TileEntity t, net.minecraft.util.EnumFacing f, net.minecraft.util.math.Vec3d eye, net.minecraft.util.math.Vec3d look) {
        if (!(t instanceof PanelHost)) return false;
        List<Panel.C> btns = buttons(panel(t));
        if (btns.isEmpty()) return false;
        net.minecraft.util.math.BlockPos p = t.getPos();
        double[] o = local(eye.x - p.getX(), eye.y - p.getY(), eye.z - p.getZ(), f);
        double[] e = local(eye.x + look.x - p.getX(), eye.y + look.y - p.getY(), eye.z + look.z - p.getZ(), f);
        double dz = e[2] - o[2];
        if (o[2] >= Z || dz <= 1e-6) return false;                          // only from in front, looking at it
        double k = (Z - o[2]) / dz;
        if (k * 16 > 16 * 8) return false;                                    // within 8 blocks
        int i = hit(o[0] + (e[0] - o[0]) * k, o[1] + (e[1] - o[1]) * k, btns.size());
        if (i < 0) return false;
        com.dogpound.railmap.RailMap.NETWORK.sendToServer(com.dogpound.railmap.network.PacketWired.screen(p, btns.get(i).id));
        return true;
    }

    /** which touch button (index) the point (x, y) on the screen plane is on, -1 none */
    static int hit(double x, double y, int n) {
        for (int k = 0; k < n; k++) { double[] r = button(k); if (x >= r[0] && x <= r[2] && y >= r[1] && y <= r[3]) return k; }
        return -1;
    }

    private static void board(List<Panel.C> btns) {
        GlStateManager.disableTexture2D();
        Tessellator tes = Tessellator.getInstance();
        BufferBuilder b = tes.getBuffer();
        b.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        for (double px : new double[]{X0 + 2, X1 - 3}) box(b, px, 9.0, Z + 0.8, px + 1, Y0, Z + 1.8, 0x3A3E44);    // posts (their feet are in the hood)
        box(b, X0 - 0.6, Y0 - 0.6, Z, X1 + 0.6, Y1 + 0.6, Z + 0.8, 0x24272B);                                       // frame
        box(b, X0 - 0.8, Y1 + 0.6, Z - 1.2, X1 + 0.8, Y1 + 1.0, Z + 0.8, 0x1E2024);                                 // sun visor
        quad(b, X0, Y0, Z - 0.02, X1, Y1, 0x07100C);                                                                 // glass
        for (int k = 0; k < btns.size(); k++) {                                                                       // touch buttons
            double[] r = button(k);
            int col = btns.get(k).t == Panel.T.MUSHROOM ? 0xC01818 : btns.get(k).colour;
            quad(b, r[0] - 0.2, r[1] - 0.2, Z - 0.03, r[2] + 0.2, r[3] + 0.2, 0x2C3238);
            quad(b, r[0], r[1], Z - 0.045, r[2], r[3], col);
        }
        tes.draw();
    }

    private static void box(BufferBuilder b, double x0, double y0, double z0, double x1, double y1, double z1, int rgb) {
        float r = (rgb >> 16 & 255) / 255f, g = (rgb >> 8 & 255) / 255f, bl = (rgb & 255) / 255f;
        double[][] f = {
                {x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, 0.8}, {x0, y0, z1, x0, y1, z1, x1, y1, z1, x1, y0, z1, 0.8},
                {x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, 1.0}, {x0, y0, z0, x0, y0, z1, x1, y0, z1, x1, y0, z0, 0.5},
                {x0, y0, z0, x0, y1, z0, x0, y1, z1, x0, y0, z1, 0.62}, {x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, 0.62}};
        for (double[] q : f) {
            float s = (float) q[12];
            for (int i = 0; i < 12; i += 3) b.pos(q[i], q[i + 1], q[i + 2]).color(r * s, g * s, bl * s, 1f).endVertex();
        }
    }

    private static void quad(BufferBuilder b, double x0, double y0, double z, double x1, double y1, int rgb) {
        float r = (rgb >> 16 & 255) / 255f, g = (rgb >> 8 & 255) / 255f, bl = (rgb & 255) / 255f;
        b.pos(x0, y0, z).color(r, g, bl, 1f).endVertex();
        b.pos(x0, y1, z).color(r, g, bl, 1f).endVertex();
        b.pos(x1, y1, z).color(r, g, bl, 1f).endVertex();
        b.pos(x1, y0, z).color(r, g, bl, 1f).endVertex();
    }

    // ---- the live picture -----------------------------------------------------------------------------------------

    /** the machine's own panel: its controls with ids (a factory plant's Panel, or the console Layout's) */
    private static Panel panel(TileEntity t) {
        if (t instanceof com.dogpound.railmap.controls.IControlled c) { com.dogpound.railmap.controls.Layout l = c.layout(); if (!l.isEmpty()) return l.all; }
        if (t instanceof com.dogpound.railmap.wire.IWiredMachine m) return m.wiredPanel();
        return null;
    }

    private static String name(TileEntity t, Panel p) {
        if (t instanceof com.dogpound.railmap.wire.IWiredMachine m) return m.wiredName();
        return p != null && !p.title.isEmpty() ? p.title : t.getBlockType().getLocalizedName();
    }

    private static com.dogpound.railmap.wire.Terminal term(TileEntity t) {
        if (t instanceof com.dogpound.railmap.wire.IWiredGear g) return g.term();
        if (t instanceof com.dogpound.railmap.factory.machine.TileMachine m) return m.bigTerm();
        return null;
    }

    /** a display's text, exactly as the desk shows it (GridPanelRenderer) */
    static String digits(PanelHost h, Panel.C c) {
        if ("%s".equals(c.fmt)) return h.ptext(c.id);
        try {
            return c.fmt.contains("f") ? String.format(Locale.ROOT, c.fmt, h.pv(c.id) * c.scale) : String.format(Locale.ROOT, c.fmt, (int) Math.round(h.pv(c.id) * c.scale));
        } catch (java.util.IllegalFormatException bad) { return String.valueOf((int) Math.round(h.pv(c.id) * c.scale)); }
    }

    /** a label for a control with none of its own: its id without the prefix ("d_made" -> MADE) */
    private static String label(Panel.C c) {
        if (!c.label.isEmpty()) return c.label.replace('|', ' ');
        String s = c.id.replaceFirst("^(d_|g_|l_|m_|k_|s_)", "").replace('_', ' ');
        return s.toUpperCase(Locale.ROOT);
    }

    private static void text(Minecraft mc, TileEntity t, PanelHost h) {
        Panel p = panel(t);
        FontRenderer fr = mc.fontRenderer;
        String status = null, statusId = "";
        List<String[]> rows = new ArrayList<>();          // {label, value, colour}
        List<Panel.C> lamps = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (p != null) for (Panel.C c : p.cs) {
            if (c.id.isEmpty() || !seen.add(c.id)) continue;
            switch (c.t) {
                case DIGITS -> {
                    String v = digits(h, c);
                    if (v == null) v = "";
                    if (status == null && "%s".equals(c.fmt) && v.length() > 3) { status = v; statusId = c.id; }
                    else rows.add(new String[]{label(c), v, String.valueOf(c.colour == 0x202020 ? 0x7CF29A : c.colour)});
                }
                case GAUGE -> rows.add(new String[]{label(c), Math.round(h.pv(c.id) * c.scale) + (c.max == 100 ? " %" : " / " + c.max), "16777215"});
                case LAMP, FLAG -> lamps.add(c);
                default -> {}
            }
        }
        // a factory plant's terminal is not sent to the client: read its panel state instead (p12, lrun, lfault)
        boolean plant = t instanceof com.dogpound.railmap.factory.machine.TileMachine;
        com.dogpound.railmap.wire.Terminal tm = plant ? null : term(t);
        boolean run = plant ? h.pv("lrun") > 0 : has(p, "runl") ? h.pv("runl") > 0 : has(p, "run") && h.pv("run") > 0;
        String fault = plant ? (h.pv("lfault") > 0 ? "FAULT - see the desk" : null) : tm == null ? null : tm.fault();
        boolean dead = plant ? h.pv("p12") == 0 : tm != null && !tm.powered();
        String state = fault != null ? "FAULT" : dead ? "NO POWER" : run ? "RUNNING" : "STOPPED";
        int stateCol = fault != null || dead ? 0xFF4040 : run ? 0x40FF70 : 0xFFC030;

        GlStateManager.enableTexture2D();
        GlStateManager.disableLighting();
        int lx = OpenGlHelper.lastBrightnessX > 0 ? 240 : 240;
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lx, 240);
        GlStateManager.pushMatrix();
        GlStateManager.translate(X1 - 1.0, Y1 - 1.0, Z - 0.08);     // the viewer's top left (front faces -z: viewer's right is -x)
        double s = 1 / 7.0;                                         // 7 font px per px: line height ~1.3 px (8 cm)
        GlStateManager.scale(-s, -s, s);
        int W = (int) Math.round((X1 - X0 - 2.0) / s);
        String title = name(t, p).toUpperCase(Locale.ROOT);
        fr.drawString(trim(fr, title, W - fr.getStringWidth(state) - 12), 0, 0, 0xFFFFFF);
        fr.drawString(state, W - fr.getStringWidth(state), 0, stateCol);
        int y = 12;
        line(fr, 0, y, W, 0x2A6A4A); y += 4;
        if (status != null) { fr.drawString(trim(fr, status, W), 0, y, 0xFFB020); y += 11; }
        String pw;
        if (plant) pw = "12 V " + (h.pv("p12") > 0 ? "OK" : "DEAD");
        else if (tm == null) pw = has(p, "pwr") ? "12 V " + (h.pv("pwr") > 0 ? "OK" : "OFF") + (has(p, "sup") ? "   MAINS " + (h.pv("sup") > 0 ? "LIVE" : "OFF") : "") : "";
        else pw = "12 V " + (tm.supply == 1 ? "OK" : "DEAD") + "   MAINS " + (tm.mainsSt == 0 ? (has(p, "sup") ? (h.pv("sup") > 0 ? "LIVE" : "OFF") : "own supply") : tm.mainsSt == 1 ? (tm.mainsWhat.isEmpty() ? "LIVE" : tm.mainsWhat) : tm.mainsWhat);
        if (fault != null) pw = fault + "   " + pw;
        if (!pw.isEmpty()) { fr.drawString(trim(fr, pw, W), 0, y, dead || fault != null ? 0xFF6060 : 0x8AD4FF); y += 11; }
        line(fr, 0, y, W, 0x2A6A4A); y += 4;
        // readings: three columns, label grey, value in the display's colour
        int cols = 3, cw = W / cols, maxRows = 4;
        for (int i = 0; i < rows.size() && i < cols * maxRows; i++) {
            String[] r = rows.get(i);
            int cx = (i % cols) * cw, cy = y + (i / cols) * 11;
            String lab = trim(fr, r[0], cw / 2 - 2);
            fr.drawString(lab, cx, cy, 0x9AA4AC);
            String v = trim(fr, r[1].trim(), cw - fr.getStringWidth(lab) - 8);
            fr.drawString(v, cx + cw - 6 - fr.getStringWidth(v), cy, Integer.parseInt(r[2]));
        }
        // lamps along the bottom: lit ones in their colour
        int ly = (int) Math.round((Y1 - 1.0 - (BY + BH + 1.0)) / s) - 9, lxp = 0;
        for (Panel.C c : lamps) {
            String l = label(c);
            int w = fr.getStringWidth(l) + 10;
            if (lxp + w > W) break;
            boolean on = h.pv(c.id) > 0;
            int col = on ? (c.t == Panel.T.FLAG ? 0xFF4040 : c.colour) : 0x30363C;
            fr.drawString("●", lxp, ly, col);
            fr.drawString(l, lxp + 7, ly, on ? 0xE8E8E8 : 0x5A646C);
            lxp += w;
        }
        List<Panel.C> btns = buttons(p);
        for (int k = 0; k < btns.size(); k++) {
            double[] r = button(k);
            String l = trim(fr, label(btns.get(k)), (int) ((BW - 0.6) / s));
            int bx = (int) Math.round((X1 - 1.0 - (r[0] + r[2]) / 2) / s) - fr.getStringWidth(l) / 2;   // the text frame runs -x from X1-1
            int by = (int) Math.round((Y1 - 1.0 - (r[1] + r[3]) / 2) / s) - 4;
            fr.drawString(l, bx, by, 0xFFFFFF);
        }
        GlStateManager.popMatrix();
    }

    private static boolean has(Panel p, String id) {
        if (p == null) return false;
        for (Panel.C c : p.cs) if (c.id.equals(id)) return true;
        return false;
    }

    private static void line(FontRenderer fr, int x, int y, int w, int col) {
        net.minecraft.client.gui.Gui.drawRect(x, y, x + w, y + 1, 0xFF000000 | col);
        GlStateManager.enableTexture2D();
    }

    private static String trim(FontRenderer fr, String s, int w) {
        if (s == null) return "";
        s = s.replaceAll("§.", "");
        return fr.getStringWidth(s) <= w ? s : fr.trimStringToWidth(s, Math.max(0, w - fr.getStringWidth("…"))) + "…";
    }
}
