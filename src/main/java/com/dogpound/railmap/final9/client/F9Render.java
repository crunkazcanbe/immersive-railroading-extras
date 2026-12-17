package com.dogpound.railmap.final9.client;

import com.dogpound.railmap.client.render.Prims;
import com.dogpound.railmap.controls.ControlState;
import com.dogpound.railmap.final9.TileFinalAssembly;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * The Final Assembly Hall's moving parts, live, in model px (north-facing like the block model): the 100 t crane bridge
 * travelling the runway, its trolley, ropes, spreader beam and slings, the bogies on the pits (once BOGIES IN is done)
 * and the vehicle body - on its stand, in the air on the hook, or landed on the bogies - painted by vehicle kind.
 */
final class F9Render extends TileEntitySpecialRenderer<TileFinalAssembly> {
    private static final Map<TileFinalAssembly, double[]> EASE = new WeakHashMap<>();
    /** body colours by kind S D E P F: main, band */
    static final int[][] PAINT = {{0x1C1C1E, 0x8A2A1A}, {0xE0B016, 0x2E4A66}, {0xB02020, 0xD8D8D8}, {0x6A1E24, 0xE6D9B0}, {0x6A4A32, 0x3A2A1E}};
    static final double STAND_X = -6, PITS_X = 20, ROAD_Z = 24, SEAT_Y = 11, BODY_H = 9;

    static int turns(net.minecraft.util.EnumFacing f) { return f.getHorizontalIndex() == 2 ? 0 : f.getHorizontalIndex() == 3 ? 1 : f.getHorizontalIndex() == 0 ? 2 : 3; }

    @Override public boolean isGlobalRenderer(TileFinalAssembly te) { return true; }

    @Override
    public void render(TileFinalAssembly te, double x, double y, double z, float pt, int destroy, float alpha) {
        if (te.getWorld() == null || x * x + y * y + z * z > 128 * 128) return;
        ControlState c = te.controls();
        double[] e = EASE.get(te);
        double tH = c.get("hookp") / 100.0, tT = c.get("trolp") / 100.0;
        if (e == null) { e = new double[]{tH, tT}; EASE.put(te, e); }
        e[0] += (tH - e[0]) * 0.2; e[1] += (tT - e[1]) * 0.2;
        int l = te.getWorld().getCombinedLight(te.getPos().up(), 0);
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5, y, z + 0.5);
        GlStateManager.rotate(-90f * turns(te.controlFacing()), 0, 1, 0);
        GlStateManager.translate(-0.5, 0, -0.5);
        GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
        com.dogpound.railmap.big.client.BigRenderer.frame(te);                      // full size: the crane and the vehicle at the hall's scale
        GlStateManager.disableCull();
        GlStateManager.disableLighting();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
        Prims.begin();
        draw(c, e[0], e[1]);
        Prims.end();
        GlStateManager.enableLighting();
        GlStateManager.enableCull();
        GlStateManager.popMatrix();
    }

    static void draw(ControlState c, double hook, double trolley) {
        int kind = Math.max(0, Math.min(4, c.get("x_kind"))), body = c.get("x_body");
        boolean carry = c.get("x_carry") == 1;
        // bogies on the pits
        if (c.get("x_bog") == 1)
            for (double bx : new double[]{PITS_X - 7, PITS_X + 7}) {
                Prims.box(bx - 3.5, 5.2, ROAD_Z - 4, bx + 3.5, 8.6, ROAD_Z + 4, 0x2A2C30);                 // frame
                for (double wx : new double[]{bx - 2.2, bx + 2.2}) for (double wz : new double[]{ROAD_Z - 3.6, ROAD_Z + 3.2}) Prims.box(wx - 1.3, 4.0, wz, wx + 1.3, 6.6, wz + 0.4, 0x55585C);   // wheels
                Prims.box(bx - 1.2, 8.6, ROAD_Z - 3, bx + 1.2, SEAT_Y, ROAD_Z + 3, 0x3A3C40);              // bolster
                Prims.box(bx - 0.5, SEAT_Y - 0.4, ROAD_Z - 0.5, bx + 0.5, SEAT_Y + 0.8, ROAD_Z + 0.5, 0xC0C0C0);   // centre pin
            }
        // the crane: bridge on the runway, trolley, ropes, spreader
        double cx = STAND_X + trolley * (PITS_X - STAND_X);
        double spreader = 24 + hook * 4;                                                                // body bottom 11 (landed) .. 15 (lifted clear)
        Prims.box(cx - 1.4, 32.2, 13.2, cx + 1.4, 35.2, 32.8, 0xE0B016);                                // bridge girder on the runway rails
        for (double ez : new double[]{13.2, 30.6}) Prims.box(cx - 2.6, 31.6, ez, cx + 2.6, 33.2, ez + 2.2, 0xC09A14);   // end trucks
        Prims.box(cx - 2.6, 35.2, ROAD_Z - 2.5, cx + 2.6, 37.4, ROAD_Z + 2.5, 0x2E4A66);                // trolley + hoist
        Prims.box(cx - 2.2, 37.4, ROAD_Z - 1.8, cx + 0.6, 38.8, ROAD_Z + 1.8, 0x1A1D22);                // hoist motor
        for (double rz : new double[]{ROAD_Z - 0.8, ROAD_Z + 0.6}) Prims.box(cx - 0.12, spreader + 1, rz, cx + 0.12, 32.2, rz + 0.2, 0x8A8E92);   // wire ropes
        Prims.box(cx - 1.2, spreader + 0.4, ROAD_Z - 1.2, cx + 1.2, spreader + 1.6, ROAD_Z + 1.2, 0xE0B016); // hook block
        Prims.box(cx - 10, spreader, ROAD_Z - 0.5, cx + 10, spreader + 0.6, ROAD_Z + 0.5, 0xE0B016);      // spreader beam
        double bx;
        double by;
        if (body == 3 && carry) { bx = cx; by = spreader - 4 - BODY_H; }
        else if (body == 2) { bx = PITS_X; by = SEAT_Y; }
        else { bx = STAND_X; by = SEAT_Y; }
        if (carry) for (double sx : new double[]{-9, 9}) Prims.box(cx + sx - 0.1, spreader - 4, ROAD_Z - 0.1, cx + sx + 0.1, spreader, ROAD_Z + 0.1, 0xD0A020);   // slings
        if (body > 0) vehicle(kind, bx, Math.max(SEAT_Y, by));
    }

    /** the vehicle body, base centre at (x, y), ROAD_Z */
    static void vehicle(int kind, double x, double y) {
        int main = PAINT[kind][0], band = PAINT[kind][1];
        if (kind == 0) {                                                                              // steam: the boiler on its saddle
            Prims.box(x - 10, y, ROAD_Z - 2.6, x + 10, y + 1.2, ROAD_Z + 2.6, 0x2A2A2C);
            Prims.box(x - 9.5, y + 1.2, ROAD_Z - 3.2, x + 7, y + 7.6, ROAD_Z + 3.2, main);
            Prims.box(x - 9.5, y + 2, ROAD_Z - 3.6, x + 7, y + 6.8, ROAD_Z + 3.6, main);
            Prims.box(x + 7, y + 1, ROAD_Z - 3.8, x + 10, y + 8.2, ROAD_Z + 3.8, 0x2A2A2C);              // firebox
            Prims.box(x - 8, y + 7.6, ROAD_Z - 0.9, x - 6.4, y + 10.4, ROAD_Z + 0.9, main);             // chimney
            Prims.box(x - 1, y + 7.6, ROAD_Z - 1.2, x + 1.4, y + 9.4, ROAD_Z + 1.2, 0xB08A30);          // dome
            for (double bx : new double[]{-6, -2, 2, 6}) Prims.box(x + bx - 0.2, y + 1.1, ROAD_Z - 3.7, x + bx + 0.2, y + 7.7, ROAD_Z + 3.7, band);
            return;
        }
        Prims.box(x - 11, y, ROAD_Z - 3.8, x + 11, y + 1.2, ROAD_Z + 3.8, 0x2A2C30);                    // underframe
        Prims.box(x - 11, y + 1.2, ROAD_Z - 4, x + 11, y + BODY_H - 0.8, ROAD_Z + 4, main);
        Prims.box(x - 10.8, y + BODY_H - 0.8, ROAD_Z - 3.6, x + 10.8, y + BODY_H, ROAD_Z + 3.6, kind == 4 ? main : 0x505458);   // roof
        if (kind == 4) { for (double rx = -9; rx <= 9; rx += 3) Prims.box(x + rx - 0.25, y + 1.2, ROAD_Z - 4.15, x + rx + 0.25, y + BODY_H - 0.8, ROAD_Z + 4.15, band); return; }
        Prims.box(x - 11.05, y + 2.4, ROAD_Z - 4.1, x + 11.05, y + 3.2, ROAD_Z + 4.1, band);             // waist band
        for (double wx = -9; wx <= 8; wx += 3.4) Prims.box(x + wx, y + 4.4, ROAD_Z - 4.12, x + wx + 2.2, y + 6.8, ROAD_Z + 4.12, 0x1E2A34);   // windows
        if (kind == 1 || kind == 2) for (double ex : new double[]{-11.1, 10.1}) Prims.box(x + ex, y + 4.0, ROAD_Z - 3.2, x + ex + 1.0, y + 7.2, ROAD_Z + 3.2, 0x1E2A34);   // cab windscreens
        if (kind == 2) Prims.box(x - 4, y + BODY_H, ROAD_Z - 2, x + 4, y + BODY_H + 1.6, ROAD_Z + 2, 0x3A3C40);   // pantograph base
    }
}
