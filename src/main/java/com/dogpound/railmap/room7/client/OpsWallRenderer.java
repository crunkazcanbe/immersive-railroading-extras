package com.dogpound.railmap.room7.client;

import com.dogpound.railmap.room7.TileOpsWall;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.util.EnumFacing;

/**
 * The operations wall's picture, drawn once by the controller (bottom-left) tile across the whole wall: one band per
 * tile row (the tiles' control strips run between them), the server's text lines in each - '#' a header bar, TABs
 * split a band into one cell per tile column, '^RRGGBB' gives a cell its region's colour stripe.
 */
public class OpsWallRenderer extends TileEntitySpecialRenderer<TileOpsWall> {
    private static final int PX = 128;
    private static final double FACE_Z = (10.94 - 8) / 16.0, SIDE = 0.5 / 16.0, TOP_BEZEL = 1.0 / 16.0, STRIP = 2.4 / 16.0;
    private static final int BG = 0xFF060A10, GRID = 0xFF1C2633, HEAD = 0xFF0B3570;

    @Override
    public void render(TileOpsWall te, double x, double y, double z, float pt, int destroy, float alpha) {
        if (te.getWorld() == null || x * x + y * y + z * z > 64 * 64) return;
        int[] wl = TileOpsWall.wall(te.getWorld(), te.getPos());
        if (wl[5] != 0 || wl[6] != 0) return;                                  // only the controller tile draws
        if (te.controls().get("pwr") == 0 || te.controls().text("b0").isEmpty()) return;   // dark: no 12 V / no mains
        int cols = wl[3], rows = wl[4];
        EnumFacing f = te.facing(), r = f.rotateYCCW();
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5, y, z + 0.5);
        GlStateManager.translate(-f.getXOffset() * FACE_Z, 0, -f.getZOffset() * FACE_Z);
        GlStateManager.translate(-r.getXOffset() * (0.5 - SIDE), rows - TOP_BEZEL, -r.getZOffset() * (0.5 - SIDE));
        GlStateManager.rotate(-f.getHorizontalIndex() * 90f, 0, 1, 0);
        GlStateManager.scale(1, -1, 1);
        double s = 1.0 / PX;
        GlStateManager.scale(s, s, s);
        GlStateManager.disableLighting();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
        GlStateManager.disableCull();
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        int w = (int) Math.round((cols - 2 * SIDE) * PX), bandH = (int) Math.round((1 - TOP_BEZEL - STRIP) * PX);
        for (int band = 0; band < rows; band++) {
            int by = band * PX;
            Gui.drawRect(0, by, w, by + bandH, BG);
            String txt = te.controls().text("b" + band);
            if (txt.isEmpty()) continue;
            int ly = by + 2;
            for (String line : txt.split("\n")) {
                if (ly + 9 > by + bandH) break;
                if (line.startsWith("#")) {
                    Gui.drawRect(0, ly - 2, w, ly + 9, HEAD);
                    draw(font, fit(font, line.substring(1), w - 6), 3, ly, 0xFFFFFF);
                    ly += 12;
                    continue;
                }
                String[] cells = line.split("\t", -1);
                int cw = cells.length > 1 ? w / cols : w;
                for (int c = 0; c < cells.length; c++) {
                    String cell = cells[c];
                    int cx = c * cw;
                    if (cells.length > 1 && c > 0) Gui.drawRect(cx - 1, ly - 1, cx, ly + 10, GRID);
                    if (cell.startsWith("^") && cell.length() >= 7) {
                        int col;
                        try { col = Integer.parseInt(cell.substring(1, 7), 16); } catch (NumberFormatException e) { col = 0x808080; }
                        Gui.drawRect(cx + 1, ly - 1, cx + 4, ly + 9, 0xFF000000 | col);
                        cell = cell.substring(7);
                        cx += 4;
                    }
                    draw(font, fit(font, cell, cw - 6), cx + 3, ly, 0xFFFFFF);
                }
                ly += 10;
            }
        }
        GlStateManager.enableCull();
        GlStateManager.enableLighting();
        GlStateManager.popMatrix();
    }

    @Override public boolean isGlobalRenderer(TileOpsWall te) { return true; }

    private static void draw(FontRenderer font, String s, int x, int y, int c) { GlStateManager.enableTexture2D(); font.drawString(s, x, y, c); }

    private static String fit(FontRenderer font, String s, int width) {
        if (font.getStringWidth(s) <= width) return s;
        return font.trimStringToWidth(s, Math.max(0, width - font.getStringWidth("..."))) + "...";
    }
}
