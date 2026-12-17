package com.dogpound.railmap.factory.client;

import com.dogpound.railmap.factory.conveyor.TileBeltTunnel;
import com.dogpound.railmap.factory.conveyor.TileConveyor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

/**
 * Belt Tunnel: the rubber flap curtains (they lift as a load pushes through), shutters over unused side openings, and
 * the roof plate - filter items, OUT / IN / OFF, the counters, the sorting mode and a status lamp.
 * Local frame: the belt runs towards -z, x = 0 is its left side, y = 0 is the tunnel block's floor (16 px above the belt block's).
 */
public class TunnelRenderer extends TileEntitySpecialRenderer<TileBeltTunnel> {
    private static final double U = 1 / 16.0, HINGE = 2 * U, LEN = 11.6 * U;

    private static TextureAtlasSprite sprite(String n) { return Minecraft.getMinecraft().getTextureMapBlocks().getAtlasSprite("irextras:blocks/" + n); }

    @Override
    public void render(TileBeltTunnel te, double x, double y, double z, float pt, int destroy, float alpha) {
        TileConveyor belt = te.getWorld() == null ? null : te.belt();
        if (belt == null) return;
        EnumFacing f = belt.facing(), left = f.rotateYCCW(), right = f.rotateY();
        int light = te.getWorld().getCombinedLight(te.getPos(), 0);
        long now = te.getWorld().getTotalWorldTime();

        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5, y, z + 0.5);
        GlStateManager.rotate(f == EnumFacing.NORTH ? 0 : f == EnumFacing.WEST ? 90 : f == EnumFacing.SOUTH ? 180 : 270, 0, 1, 0);
        GlStateManager.translate(-0.5, 0, -0.5);

        // end curtains: lifted by whatever is passing under them
        double in = 0, out = 0;
        for (TileConveyor.Load l : belt.loads) {
            double p = l.prev + (l.pos - l.prev) * pt;
            in = Math.max(in, 1 - Math.abs(p - 0.07) / 0.25);
            out = Math.max(out, 1 - Math.abs(p - 0.93) / 0.25);
        }
        TextureAtlasSprite rubber = sprite("psd_rubber"), steel = sprite("ind_steel");
        curtain(rubber, light, 15.4 * U, false, 62 * in, 2, 14);
        curtain(rubber, light, 0.6 * U, false, 62 * out, 2, 14);
        for (int k = 0; k < 2; k++) {                                        // side openings: flaps when in use, a shutter when not
            EnumFacing d = k == 0 ? left : right;
            int i = d.getHorizontalIndex();
            double sx = k == 0 ? 0.75 * U : 15.25 * U;
            if (te.role[i] != 2 && te.connected(belt, d)) {
                double a = 50 * Math.max(0, 1 - (now + pt - te.swing[i]) / 12.0) * (te.role[i] == 0 ? 1 : -1) * (k == 0 ? -1 : 1);
                curtain(rubber, light, sx, true, a, 4.2, 11.8);
            } else {
                BufferBuilder bb = BeltDraw.begin(light);
                BeltDraw.box(bb, steel, sx - 0.35 * U, -10 * U, 4 * U, sx + 0.35 * U, HINGE, 12 * U, 150, 156, 164);
                BeltDraw.box(bb, steel, sx - 0.6 * U, -4.6 * U, 4 * U, sx + 0.6 * U, -3.8 * U, 12 * U, 90, 94, 100);
                BeltDraw.end();
            }
        }
        // status lamp on the roof
        BufferBuilder bb = BeltDraw.begin(0xF000F0);
        int[] c = te.held ? new int[]{255, 50, 40} : belt.moving ? new int[]{60, 240, 90} : new int[]{255, 180, 30};
        BeltDraw.box(bb, steel, 7.3 * U, 8.2 * U, 7.6 * U, 8.7 * U, 9.1 * U, 9.0 * U, c[0], c[1], c[2]);
        BeltDraw.end();

        // roof plate: filters, roles, counters, mode
        FontRenderer fr = Minecraft.getMinecraft().fontRenderer;
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
        GlStateManager.disableLighting();
        text(fr, TileBeltTunnel.MODES[te.mode], 8, 12.2, te.held ? 0xFF5040 : 0x50E0FF);
        text(fr, String.valueOf(te.count[f.getHorizontalIndex()]), 8, 5.0, 0xE0E0E0);
        for (int k = 0; k < 2; k++) {
            int i = (k == 0 ? left : right).getHorizontalIndex();
            double cx = k == 0 ? 3.3 : 12.7;
            text(fr, TileBeltTunnel.ROLES[te.role[i]], cx, 8.4, te.role[i] == 0 ? 0x60FF80 : te.role[i] == 1 ? 0xFFD040 : 0x909090);
            text(fr, String.valueOf(te.count[i]), cx, 9.8, 0xE0E0E0);
        }
        GlStateManager.enableLighting();
        RenderHelper.enableStandardItemLighting();
        item(te.filter[f.getHorizontalIndex()], 8, 3.2);
        item(te.filter[left.getHorizontalIndex()], 3.3, 6.4);
        item(te.filter[right.getHorizontalIndex()], 12.7, 6.4);
        RenderHelper.disableStandardItemLighting();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light & 0xFFFF, light >> 16 & 0xFFFF);
        GlStateManager.popMatrix();
    }

    /** four rubber strips hanging from the lintel; across x (end openings) or across z (side openings), swung by `deg` */
    private static void curtain(TextureAtlasSprite sp, int light, double at, boolean side, double deg, double from, double to) {
        GlStateManager.pushMatrix();
        if (side) { GlStateManager.translate(at, HINGE, 0); GlStateManager.rotate((float) deg, 0, 0, 1); }
        else { GlStateManager.translate(0, HINGE, at); GlStateManager.rotate((float) deg, 1, 0, 0); }
        BufferBuilder bb = BeltDraw.begin(light);
        double w = (to - from) / 4;
        for (int s = 0; s < 4; s++) {
            double a = (from + s * w + 0.3) * U, b = (from + (s + 1) * w - 0.3) * U;
            int g = 150 + (s & 1) * 70;       // tints the near-black rubber texture: alternate strips read apart
            if (side) BeltDraw.box(bb, sp, -0.2 * U, -LEN, a, 0.2 * U, 0, b, g, g, g + 3);
            else BeltDraw.box(bb, sp, a, -LEN, -0.2 * U, b, 0, 0.2 * U, g, g, g + 3);
        }
        BeltDraw.end();
        GlStateManager.popMatrix();
    }

    private static void text(FontRenderer fr, String s, double px, double pz, int colour) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(px * U, 8.26 * U, pz * U);
        GlStateManager.rotate(90, 1, 0, 0);
        float k = 1 / 128f;
        GlStateManager.scale(k, k, k);
        fr.drawString(s, -fr.getStringWidth(s) / 2, -4, colour);
        GlStateManager.popMatrix();
    }

    private static void item(ItemStack s, double px, double pz) {
        if (s.isEmpty()) return;
        GlStateManager.pushMatrix();
        GlStateManager.translate(px * U, 8.4 * U, pz * U);
        GlStateManager.rotate(-90, 1, 0, 0);
        GlStateManager.scale(0.17f, 0.17f, 0.17f);
        Minecraft.getMinecraft().getRenderItem().renderItem(s, ItemCameraTransforms.TransformType.FIXED);
        GlStateManager.popMatrix();
    }
}
