package com.dogpound.railmap.client.render;

import com.dogpound.railmap.ussigns.TileUsSign;
import com.dogpound.railmap.ussigns.UsSign;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;

/**
 * Draws the US railroad signs in code: real MUTCD shapes (crossbuck blades, the round RXR disc, diamonds, the octagon,
 * the yield triangle), GCOR boards, flags on staffs, a galvanized back. Units are blocks; the sign plane faces +Z.
 */
public class UsSignRenderer extends TileEntitySpecialRenderer<TileUsSign> {
    private static final int GALV = 0x8E949A;
    private static final double Z = 0.07;          // sign plane, in front of the post
    private boolean back;                          // drawing the galvanized back pass

    @Override
    public void render(TileUsSign te, double x, double y, double z, float partial, int stage, float alpha) {
        if (te.getWorld() == null) return;
        int yRot = switch (te.facing()) { case EAST -> 270; case NORTH -> 180; case WEST -> 90; default -> 0; };   // the face points the way FACING does (towards the train, like Wayside reads it)
        float s = te.scale();
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5, y, z + 0.5);
        GlStateManager.scale(s, s, s);
        GlStateManager.rotate(-yRot, 0, 1, 0);
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        if (te.glows()) OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
        UsSign f = te.face();
        double top = drawSign(te, f, te.lift());
        // the post, ground to just under the top of the sign
        int pc = te.postColour();
        boolean flag = f.shape == UsSign.Shape.FLAG || f.shape == UsSign.Shape.FLAG_SPLIT;
        double pw = flag ? 0.02 : 0.045;
        box(-pw, 0, -pw, pw, top, pw, flag ? 0x6B4A2B : pc);
        if (te.twoSided()) {
            GlStateManager.rotate(180, 0, 1, 0);
            drawSign(te, f, te.lift());
        }
        GlStateManager.enableTexture2D();
        GlStateManager.enableCull();
        GlStateManager.enableLighting();
        GlStateManager.popMatrix();
    }

    /** draws the face (and, unless two-sided, its galvanized back); returns the height the post must reach */
    private double drawSign(TileUsSign te, UsSign f, double lift) {
        String[] L = te.legend();
        GlStateManager.pushMatrix();
        GlStateManager.translate(0, 0, Z);
        if (!te.twoSided()) {
            back = true;
            GlStateManager.pushMatrix();
            GlStateManager.translate(0, 0, -0.006);
            shape(te, f, L, lift);
            GlStateManager.popMatrix();
        }
        back = false;
        double top = shape(te, f, L, lift);
        GlStateManager.popMatrix();
        return top;
    }

    private double shape(TileUsSign te, UsSign f, String[] L, double lift) {
        int bg = f.bg, fg = f.fg, bd = f.border;
        switch (f.shape) {
            case CROSSBUCK, CROSSBUCK_YIELD, CROSSBUCK_STOP -> {
                double cy = 1.7 + lift, len = 0.62, hw = 0.11;
                double low = cy - 0.55;
                for (int k = 0; k < 2; k++) {
                    double a = Math.toRadians(k == 0 ? 45 : -45);
                    blade(0, cy, a, len + 0.02, hw + 0.02, bd, 0);
                    blade(0, cy, a, len, hw, bg, 1);
                    text(L.length > k ? L[k] : "", 0, cy, 0.1, k == 0 ? 45 : -45, fg, 1.05);
                }
                if (te.tracksPlate() > 1) { plate(0, low, te.tracksPlate() + " TRACKS", bg, fg, bd, 0.08); low -= 0.2; }
                if (te.exemptPlate()) { plate(0, low, "EXEMPT", bg, fg, bd, 0.08); low -= 0.2; }
                if (f.shape == UsSign.Shape.CROSSBUCK_YIELD) yieldSign(0, low - 0.22, 0.32);
                if (f.shape == UsSign.Shape.CROSSBUCK_STOP) stop(0, low - 0.25, 0.25);
                return cy;
            }
            case ROUND_RXR, ROUND_RXR_PLATE -> {
                double cy = 1.35 + lift, r = 0.38;
                if (f.shape == UsSign.Shape.ROUND_RXR_PLATE) { plateLines(0, cy - r - 0.2, L, bg, fg, bd, 0.075); }
                disc(0, cy, r, bd, 0);
                disc(0, cy, r - 0.025, bg, 1);
                blade(0, cy, Math.toRadians(45), r - 0.03, 0.03, fg, 2);
                blade(0, cy, Math.toRadians(-45), r - 0.03, 0.03, fg, 2);
                text("R", -0.2, cy, 0.17, 0, fg, 3);
                text("R", 0.2, cy, 0.17, 0, fg, 3);
                return cy;
            }
            case DIAMOND, DIAMOND_SIDEROAD, DIAMOND_SKEW, FLANGER -> {
                double cy = 1.3 + lift, r = 0.4;
                if (f.shape == UsSign.Shape.FLANGER) {   // square board with a diagonal band, letter + arrow
                    rect(-0.27, cy - 0.27, 0.27, cy + 0.27, bd, 0);
                    rect(-0.25, cy - 0.25, 0.25, cy + 0.25, bg, 1);
                    blade(0, cy, Math.toRadians(45), 0.33, 0.035, fg, 2);
                    text(L[0], -0.1, cy + 0.08, 0.16, 0, fg, 3);
                    text(L.length > 1 ? L[1] : "", 0.11, cy - 0.11, 0.16, 0, fg, 3);
                    return cy;
                }
                ngon(0, cy, r, 4, 0, bd, 0);
                ngon(0, cy, r - 0.025, 4, 0, bg, 1);
                if (f.shape == UsSign.Shape.DIAMOND_SIDEROAD) {
                    rect(-0.035, cy - 0.28, 0.035, cy + 0.28, fg, 2);   // the highway
                    rect(0, cy - 0.03, 0.24, cy + 0.03, fg, 2);         // the side road
                    track(0.15, cy, 0.18, true, fg);                    // the railroad across the side road
                } else if (f.shape == UsSign.Shape.DIAMOND_SKEW) {
                    rect(-0.035, cy - 0.28, 0.035, cy + 0.28, fg, 2);
                    GlStateManager.pushMatrix();
                    GlStateManager.translate(0, cy, 0);
                    GlStateManager.rotate(35, 0, 0, 1);
                    track(0, 0, 0.42, false, fg);
                    GlStateManager.popMatrix();
                } else lines(L, 0, cy, 0.075, 0.42, fg);
                return cy;
            }
            case OCTAGON -> { double cy = 1.3 + lift; stop(0, cy, 0.34); return cy; }
            case TRIANGLE_DOWN -> { double cy = 1.3 + lift; yieldSign(0, cy, 0.48); return cy; }
            case LOOK -> {
                double cy = 1.05 + lift;
                rect(-0.42, cy - 0.14, 0.42, cy + 0.14, bd, 0);
                rect(-0.40, cy - 0.12, 0.40, cy + 0.12, bg, 1);
                text("LOOK", 0, cy, 0.13, 0, fg, 2);
                for (int k = -1; k <= 1; k += 2) { disc(k * 0.31, cy, 0.065, fg, 2); disc(k * 0.31, cy, 0.05, bg, 3); disc(k * 0.31 + k * 0.02, cy, 0.025, fg, 4); }
                return cy;
            }
            case FLAG, FLAG_SPLIT -> {
                double top = 1.25 + lift, w = 0.36, h = 0.26;
                double x0 = 0.02, y0 = top - h;
                if (f.shape == UsSign.Shape.FLAG_SPLIT) {
                    poly(new double[]{x0, top, x0 + w, top, x0, y0}, UsSign.Y_COLOUR, 1);
                    poly(new double[]{x0 + w, top, x0 + w, y0, x0, y0}, UsSign.R_COLOUR, 1);
                } else rect(x0, y0, x0 + w, top, bg, 1);
                if (L.length > 0 && !L[0].isEmpty()) text(L[0], x0 + w / 2, y0 + h / 2, 0.12, 0, fg, 2);
                return top + 0.03;
            }
            case LOWPOST -> {
                double cy = 0.42 + lift;
                rect(-0.2, cy - 0.11, 0.2, cy + 0.11, bd, 0);
                rect(-0.185, cy - 0.095, 0.185, cy + 0.095, bg, 1);
                lines(L, 0, cy, 0.05, 0.34, fg);
                return cy;
            }
            case STRIPES -> {
                double y0 = 0.25 + lift, y1 = y0 + 0.5;
                rect(-0.12, y0, 0.12, y1, bg, 1);
                for (double v = y0 - 0.12; v < y1; v += 0.12) {   // black diagonal stripes, clipped to the board
                    double a0 = Math.max(y0, v), a1 = Math.min(y1, v + 0.24);
                    if (a1 > a0) poly(new double[]{-0.12, Math.max(y0, Math.min(y1, v)), 0.12, Math.max(y0, Math.min(y1, v + 0.24)), 0.12, Math.max(y0, Math.min(y1, v + 0.3)), -0.12, Math.max(y0, Math.min(y1, v + 0.06))}, fgStripe(v, y0), 2);
                }
                return y1;
            }
            default -> {   // boards: RECT SQUARE TALL SPEED_BOARD ENS ANSI_DANGER KEYSTONE
                return board(f, L, lift);
            }
        }
    }

    private int fgStripe(double v, double y0) { return (int) Math.round((v - y0) / 0.12) % 2 == 0 ? 0x111111 : UsSign.Y_COLOUR; }

    private double board(UsSign f, String[] L, double lift) {
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        double th, lh, hw, hh;
        switch (f.shape) {
            case SQUARE -> { th = L.length <= 1 ? 0.3 : 0.17; lh = th * 1.25; hw = 0.26; hh = 0.26; }
            case TALL -> { th = 0.15; lh = 0.19; hw = 0.17; hh = Math.max(0.3, L.length * lh / 2 + 0.06); }
            case SPEED_BOARD -> { th = L.length <= 1 ? 0.26 : 0.2; lh = th * 1.25; hw = 0.24; hh = Math.max(0.2, L.length * lh / 2 + 0.05); }
            case ENS -> { th = 0.062; lh = 0.085; hw = 0.42; hh = L.length * lh / 2 + 0.05; }
            default -> {
                th = L.length > 3 ? 0.075 : 0.095; lh = th * 1.28;
                int max = 8; for (String l : L) max = Math.max(max, font.getStringWidth(l));
                hw = Math.min(0.62, max * th / 8 / 2 + 0.07); hh = L.length * lh / 2 + 0.05;
            }
        }
        double head = f.shape == UsSign.Shape.ANSI_DANGER ? 0.13 : 0;
        double y0 = 0.85 + lift, cy = y0 + hh, y1 = cy + hh + head;
        if (f.shape == UsSign.Shape.KEYSTONE) {
            double w = hw + 0.08;
            double[] k = {-w, y1, w, y1, w - 0.06, y1 - 0.08, w - 0.02, cy, w - 0.12, y0, -w + 0.12, y0, -w + 0.02, cy, -w + 0.06, y1 - 0.08};
            poly(k, f.border, 0);
            double[] in = new double[k.length];
            for (int i = 0; i < k.length; i += 2) { in[i] = k[i] * 0.94; in[i + 1] = cy + (k[i + 1] - cy) * 0.9; }
            poly(in, f.bg, 1);
        } else {
            rect(-hw - 0.022, y0 - 0.022, hw + 0.022, y1 + 0.022, f.border, 0);
            rect(-hw, y0, hw, y1, f.bg, 1);
            if (f.shape == UsSign.Shape.ENS) rect(-hw + 0.015, y0 + 0.015, hw - 0.015, y1 - 0.015, f.bg, 1);
        }
        if (head > 0) {   // ANSI DANGER header: black band, red oval, white word
            rect(-hw, y1 - head, hw, y1, 0x111111, 2);
            ngonStretch(0, y1 - head / 2, hw * 0.72, head * 0.38, UsSign.R_COLOUR, 3);
            text("DANGER", 0, y1 - head / 2, 0.075, 0, 0xFFFFFF, 4);
        }
        lines(L, 0, cy, th, hw * 2 - 0.06, f.shape == UsSign.Shape.KEYSTONE ? f.fg : f.fg);
        return y1;
    }

    // ---- MUTCD parts ----------------------------------------------------------------------------
    private void stop(double cx, double cy, double r) {
        ngon(cx, cy, r, 8, Math.PI / 8, 0xFFFFFF, 0);
        ngon(cx, cy, r - 0.022, 8, Math.PI / 8, UsSign.R_COLOUR, 1);
        text("STOP", cx, cy, r * 0.42, 0, 0xFFFFFF, 2);
    }

    private void yieldSign(double cx, double cy, double side) {
        double h = side * 0.866;
        poly(new double[]{cx - side / 2, cy + h / 2, cx + side / 2, cy + h / 2, cx, cy - h / 2}, UsSign.R_COLOUR, 0);
        double s2 = side * 0.55, h2 = s2 * 0.866, c2 = cy + h / 2 - side * 0.17 - h2 / 2;
        poly(new double[]{cx - s2 / 2, c2 + h2 / 2, cx + s2 / 2, c2 + h2 / 2, cx, c2 - h2 / 2}, 0xFFFFFF, 1);
        text("YIELD", cx, c2 + h2 * 0.18, side * 0.09, 0, UsSign.R_COLOUR, 2);
    }

    private void plate(double cx, double cy, String t, int bg, int fg, int bd, double th) { plateLines(cx, cy, new String[]{t}, bg, fg, bd, th); }

    private void plateLines(double cx, double cy, String[] L, int bg, int fg, int bd, double th) {
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        int max = 8; for (String l : L) max = Math.max(max, font.getStringWidth(l));
        double hw = max * th / 8 / 2 + 0.05, hh = L.length * th * 1.25 / 2 + 0.035;
        rect(cx - hw - 0.018, cy - hh - 0.018, cx + hw + 0.018, cy + hh + 0.018, bd, 0);
        rect(cx - hw, cy - hh, cx + hw, cy + hh, bg, 1);
        lines(L, cx, cy, th, hw * 2, fg);
    }

    /** a railroad symbol: two rails with ties, across (vertical) or along (horizontal) */
    private void track(double cx, double cy, double len, boolean vertical, int c) {
        for (int k = -1; k <= 1; k += 2) {
            if (vertical) rect(cx + k * 0.03 - 0.008, cy - len / 2, cx + k * 0.03 + 0.008, cy + len / 2, c, 2);
            else rect(cx - len / 2, cy + k * 0.03 - 0.008, cx + len / 2, cy + k * 0.03 + 0.008, c, 2);
        }
        for (double t = -len / 2 + 0.03; t < len / 2; t += 0.06) {
            if (vertical) rect(cx - 0.055, cy + t - 0.008, cx + 0.055, cy + t + 0.008, c, 2);
            else rect(cx + t - 0.008, cy - 0.055, cx + t + 0.008, cy + 0.055, c, 2);
        }
    }

    // ---- primitives (all in the sign plane, depth layer = draw order) ---------------------------
    private void lines(String[] L, double cx, double cy, double th, double maxW, int c) {
        int n = L.length;
        double lh = th * 1.28;
        for (int i = 0; i < n; i++) text(L[i], cx, cy + (n - 1) * lh / 2 - i * lh, th, 0, c, 2, maxW);
    }

    private void text(String s, double cx, double cy, double th, double deg, int c, double layer) { text(s, cx, cy, th, deg, c, layer, 99); }

    private void text(String s, double cx, double cy, double th, double deg, int c, double layer, double maxW) {
        if (back || s == null || s.isEmpty()) return;
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        int w = font.getStringWidth(s);
        double px = th / 8.0;
        if (w * px > maxW) px = maxW / w;
        GlStateManager.enableTexture2D();
        GlStateManager.pushMatrix();
        GlStateManager.translate(cx, cy, 0.0008 * (layer + 1));
        GlStateManager.rotate((float) deg, 0, 0, 1);
        GlStateManager.scale(px, -px, px);
        font.drawString(s, -w / 2, -4, c & 0xFFFFFF);
        GlStateManager.popMatrix();
        GlStateManager.disableTexture2D();
    }

    private void blade(double cx, double cy, double a, double halfLen, double halfW, int c, double layer) {
        double ux = Math.cos(a), uy = Math.sin(a), vx = -uy, vy = ux;
        poly(new double[]{cx - ux * halfLen - vx * halfW, cy - uy * halfLen - vy * halfW, cx + ux * halfLen - vx * halfW, cy + uy * halfLen - vy * halfW,
                cx + ux * halfLen + vx * halfW, cy + uy * halfLen + vy * halfW, cx - ux * halfLen + vx * halfW, cy - uy * halfLen + vy * halfW}, c, layer);
    }

    private void rect(double x0, double y0, double x1, double y1, int c, double layer) { poly(new double[]{x0, y0, x1, y0, x1, y1, x0, y1}, c, layer); }
    private void disc(double cx, double cy, double r, int c, double layer) { ngon(cx, cy, r, 32, 0, c, layer); }

    private void ngon(double cx, double cy, double r, int n, double rot, int c, double layer) {
        double[] p = new double[n * 2];
        for (int i = 0; i < n; i++) { double a = rot + Math.PI * 2 * i / n + Math.PI / 2; p[i * 2] = cx + Math.cos(a) * r; p[i * 2 + 1] = cy + Math.sin(a) * r; }
        poly(p, c, layer);
    }

    private void ngonStretch(double cx, double cy, double rx, double ry, int c, double layer) {
        double[] p = new double[48];
        for (int i = 0; i < 24; i++) { double a = Math.PI * 2 * i / 24; p[i * 2] = cx + Math.cos(a) * rx; p[i * 2 + 1] = cy + Math.sin(a) * ry; }
        poly(p, c, layer);
    }

    /** convex polygon (u,v pairs), double-sided; the back pass paints it galvanized grey */
    private void poly(double[] p, int rgb, double layer) {
        if (back) { if (layer > 0) return; rgb = GALV; }
        float r = ((rgb >> 16) & 0xFF) / 255f, g = ((rgb >> 8) & 0xFF) / 255f, b = (rgb & 0xFF) / 255f;
        double z = 0.0008 * layer;
        GlStateManager.disableTexture2D();
        Tessellator t = Tessellator.getInstance();
        BufferBuilder buf = t.getBuffer();
        buf.begin(GL11.GL_TRIANGLES, DefaultVertexFormats.POSITION_COLOR);
        int n = p.length / 2;
        for (int i = 1; i < n - 1; i++) {
            buf.pos(p[0], p[1], z).color(r, g, b, 1f).endVertex();
            buf.pos(p[i * 2], p[i * 2 + 1], z).color(r, g, b, 1f).endVertex();
            buf.pos(p[i * 2 + 2], p[i * 2 + 3], z).color(r, g, b, 1f).endVertex();
        }
        t.draw();
    }

    private static void box(double x0, double y0, double z0, double x1, double y1, double z1, int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255f, g = ((rgb >> 8) & 0xFF) / 255f, b = (rgb & 0xFF) / 255f;
        GlStateManager.disableTexture2D();
        Tessellator t = Tessellator.getInstance();
        BufferBuilder buf = t.getBuffer();
        buf.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        double[][] q = {{x0, y0, z1, x1, y1, z1}, {x1, y0, z0, x0, y1, z0}, {x0, y0, z0, x0, y1, z1}, {x1, y0, z1, x1, y1, z0}};
        for (double[] f : q) {
            float sh = f[2] == f[5] ? 1f : 0.8f;
            buf.pos(f[0], f[1], f[2]).color(r * sh, g * sh, b * sh, 1f).endVertex();
            buf.pos(f[3], f[1], f[5]).color(r * sh, g * sh, b * sh, 1f).endVertex();
            buf.pos(f[3], f[4], f[5]).color(r * sh, g * sh, b * sh, 1f).endVertex();
            buf.pos(f[0], f[4], f[2]).color(r * sh, g * sh, b * sh, 1f).endVertex();
        }
        buf.pos(x0, y1, z0).color(r, g, b, 1f).endVertex();
        buf.pos(x1, y1, z0).color(r, g, b, 1f).endVertex();
        buf.pos(x1, y1, z1).color(r, g, b, 1f).endVertex();
        buf.pos(x0, y1, z1).color(r, g, b, 1f).endVertex();
        t.draw();
    }

}
