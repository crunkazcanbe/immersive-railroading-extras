package com.dogpound.railmap.big7.client;

import com.dogpound.railmap.big7.TileTwin;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Draws the digital twin on its table: the real track (ballast + rail, piers down to the table where it runs high),
 * stations (platform + canopy), substations (a box glowing green -> amber -> red with load, a load bar on top),
 * factories (a shed with a chimney, taller the more kW), then the trains every frame in their line colours, and a
 * beacon over the selected item. Track + buildings are baked into a display list, rebuilt only when the data or the
 * view changes; the per-frame part is at most ~100 small boxes.
 */
public class TwinRenderer extends TileEntitySpecialRenderer<TileTwin> {
    private static final class Lists { int id = -1, hash; }
    private static final Map<TileTwin, Lists> LISTS = new WeakHashMap<>();
    private static int frames;

    @Override public boolean isGlobalRenderer(TileTwin te) { return true; }

    @Override
    public void render(TileTwin te, double x, double y, double z, float pt, int destroyStage, float alpha) {
        if (!te.tableOk || te.controlValue("sup") == 0 || te.trk.length == 0 && te.objs.length == 0) return;
        double[] r = te.tableRect();
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + r[0] - te.getPos().getX(), y + 13 / 16.0 + 0.003, z + r[1] - te.getPos().getZ());
        GlStateManager.disableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        float bx = OpenGlHelper.lastBrightnessX, by = OpenGlHelper.lastBrightnessY;
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);

        if (++frames % 400 == 0) LISTS.entrySet().removeIf(e -> { if (!e.getKey().isInvalid()) return false; if (e.getValue().id >= 0) GLAllocation.deleteDisplayLists(e.getValue().id); return true; });
        Lists l = LISTS.computeIfAbsent(te, k -> new Lists());
        int hash = Arrays.hashCode(te.trk) * 31 + Arrays.hashCode(te.objs);
        hash = hash * 31 + Double.hashCode(te.cx) * 17 + Double.hashCode(te.cz) + te.rot() * 7 + te.zoom() * 131 + te.hgt() * 1031 + te.tw * 3 + te.td * 5;
        for (int i = 0; i < 5; i++) hash = hash * 2 + (te.layer("s_l" + i) ? 1 : 0);
        if (l.id < 0 || l.hash != hash) {
            if (l.id < 0) l.id = GLAllocation.generateDisplayLists(1);
            l.hash = hash;
            GlStateManager.glNewList(l.id, GL11.GL_COMPILE);
            B.begin();
            if (te.layer("s_l0")) track(te, r);
            statics(te, r);
            B.end();
            GlStateManager.glEndList();
        }
        GlStateManager.callList(l.id);
        B.begin();
        trains(te, r);
        selected(te, r, pt);
        B.end();

        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, bx, by);
        GlStateManager.enableCull();
        GlStateManager.enableLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.popMatrix();
    }

    private static boolean in(double[] t, double[] r) { return Math.abs(t[0]) <= r[2] && Math.abs(t[1]) <= r[3]; }

    private static void track(TileTwin te, double[] r) {
        int[] b = te.bounds;
        double[] prev = null; double ph = 0;
        double w = Math.max(0.012, Math.min(0.06, 2.5 * te.scale()));
        for (int i = 0; i < te.trk.length; i++) {
            int v = te.trk[i];
            if (v == -1) { prev = null; continue; }
            double wx = b[0] + (v >>> 16) + 0.5, wz = b[2] + (v & 0xFFFF) + 0.5;
            double[] t = te.toTable(wx, wz);
            double h = te.toHeight(b[1] + (te.trkY[i] & 255));
            if (prev != null && in(t, r) && in(prev, r)) {
                double mx = (t[0] + prev[0]) / 2, mz = (t[1] + prev[1]) / 2, hh = (h + ph) / 2;
                double ang = Math.atan2(t[1] - prev[1], t[0] - prev[0]), len = Math.hypot(t[0] - prev[0], t[1] - prev[1]) / 2 + 0.002;
                B.obox(mx, mz, ang, len, w, hh, hh + 0.012, 0x6a645a);
                B.obox(mx, mz, ang, len, w * 0.45, hh + 0.012, hh + 0.02, 0xb8bcc4);
                if (hh > 0.04 && (i & 3) == 0) B.obox(mx, mz, ang, w * 0.4, w * 0.4, 0, hh, 0x8a8a8a);     // a pier down to the table
            }
            prev = t; ph = h;
        }
    }

    private static void statics(TileTwin te, double[] r) {
        int[] o = te.objs;
        double s = Math.max(0.04, Math.min(0.12, 6 * te.scale()));
        for (int i = 0; i + 5 < o.length; i += 6) {
            int k = o[i];
            if (k == 3) continue;
            if (!te.layer("s_l" + (k == 0 ? 2 : k == 1 ? 3 : 4))) continue;
            double[] t = te.toTable(o[i + 1] + 0.5, o[i + 3] + 0.5);
            if (!in(t, r)) continue;
            double h = te.toHeight(o[i + 2]);
            switch (k) {
                case 0 -> {
                    B.obox(t[0], t[1], 0, s * 1.6, s * 0.5, h, h + s * 0.25, 0xc8c4b8);
                    B.obox(t[0], t[1], 0, s * 1.5, s * 0.45, h + s * 0.7, h + s * 0.8, 0x2a5a9a);
                    for (int p = -1; p <= 1; p += 2) B.obox(t[0] + p * s, t[1], 0, s * 0.05, s * 0.05, h + s * 0.25, h + s * 0.7, 0x606060);
                }
                case 1 -> {
                    int pct = o[i + 4];
                    int col = pct > 100 ? 0xff2a1a : pct > 75 ? 0xffb020 : pct > 5 ? 0x30e060 : 0x507060;
                    B.obox(t[0], t[1], 0, s * 0.6, s * 0.6, h, h + s * 0.9, 0x3a3f44);
                    B.obox(t[0], t[1], 0, s * 0.62, s * 0.62, h + s * 0.9, h + s * 1.0, col);
                    B.obox(t[0] - s * 0.7, t[1], 0, s * 0.06, s * 0.06, h, h + s * Math.min(2.5, 0.2 + pct / 50.0), col);
                }
                default -> {
                    double tall = Math.min(3, 0.6 + Math.log10(Math.max(1, o[i + 4])) * 0.7);
                    B.obox(t[0], t[1], 0, s * 0.9, s * 0.6, h, h + s * 0.7, 0x9a7a54);
                    B.obox(t[0] + s * 0.5, t[1] + s * 0.2, 0, s * 0.12, s * 0.12, h + s * 0.7, h + s * (0.7 + tall), 0x6a3a2a);
                }
            }
        }
    }

    private static void trains(TileTwin te, double[] r) {
        if (!te.layer("s_l1")) return;
        int[] o = te.objs;
        double s = Math.max(0.03, Math.min(0.08, 5 * te.scale()));
        for (int i = 0; i + 5 < o.length; i += 6) {
            if (o[i] != 3) continue;
            double[] t = te.toTable(o[i + 1] + 0.5, o[i + 3] + 0.5);
            if (!in(t, r)) continue;
            double h = te.toHeight(o[i + 2]) + 0.02;
            int col = o[i + 5] & 0xFFFFFF;
            B.obox(t[0], t[1], 0, s, s, h, h + s * 1.4, col);
            B.obox(t[0], t[1], 0, s * 1.05, s * 1.05, h + s * 1.4, h + s * 1.6, 0x202020);
            if (o[i + 4] > 1) B.obox(t[0], t[1], 0, s * 0.3, s * 0.3, h + s * 1.6, h + s * 1.9, 0xfff2c0);   // moving: lit roof lamp
        }
    }

    private static void selected(TileTwin te, double[] r, float pt) {
        int i = te.selIdx * 6;
        if (te.selIdx < 0 || i + 5 >= te.objs.length) return;
        double[] t = te.toTable(te.objs[i + 1] + 0.5, te.objs[i + 3] + 0.5);
        if (!in(t, r)) return;
        double h = te.toHeight(te.objs[i + 2]);
        double bob = Math.sin((te.getWorld().getTotalWorldTime() + pt) * 0.2) * 0.03;
        B.obox(t[0], t[1], 0, 0.008, 0.008, h, h + 0.5, 0x40f0ff);
        B.obox(t[0], t[1], Math.PI / 4, 0.04, 0.04, h + 0.5 + bob, h + 0.56 + bob, 0x40f0ff);
    }

    /** batched oriented boxes, position + colour, one draw */
    static final class B {
        private static BufferBuilder b;

        static void begin() { b = Tessellator.getInstance().getBuffer(); b.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR); }
        static void end() { Tessellator.getInstance().draw(); b = null; }

        static void obox(double x, double z, double h, double hl, double hw, double y0, double y1, int rgb) {
            double c = Math.cos(h), s = Math.sin(h);
            double[][] k = {{-hl, -hw}, {hl, -hw}, {hl, hw}, {-hl, hw}};
            for (double[] p : k) { double px = x + p[0] * c - p[1] * s, pz = z + p[0] * s + p[1] * c; p[0] = px; p[1] = pz; }
            q(k[0], y1, k[3], y1, k[2], y1, k[1], y1, shade(rgb, 1.1f));
            for (int i = 0; i < 4; i++) { double[] a = k[i], n = k[(i + 1) & 3]; q(a, y0, n, y0, n, y1, a, y1, shade(rgb, (i & 1) == 0 ? 0.85f : 0.72f)); }
        }

        private static void q(double[] a, double ya, double[] p, double yb, double[] c, double yc, double[] d, double yd, int rgb) {
            int r = rgb >> 16 & 255, g = rgb >> 8 & 255, bl = rgb & 255;
            b.pos(a[0], ya, a[1]).color(r, g, bl, 255).endVertex();
            b.pos(p[0], yb, p[1]).color(r, g, bl, 255).endVertex();
            b.pos(c[0], yc, c[1]).color(r, g, bl, 255).endVertex();
            b.pos(d[0], yd, d[1]).color(r, g, bl, 255).endVertex();
        }

        static int shade(int rgb, float f) {
            return Math.min(255, (int) ((rgb >> 16 & 255) * f)) << 16 | Math.min(255, (int) ((rgb >> 8 & 255) * f)) << 8 | Math.min(255, (int) ((rgb & 255) * f));
        }
    }
}
