package com.dogpound.railmap.log8.client;

import com.dogpound.railmap.client.render.Prims;
import com.dogpound.railmap.log8.*;
import com.dogpound.railmap.stn7.EntityAgv;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;

/**
 * Batch 8 E's live parts: the overhead crane (runway, bridge girders, end trucks, the Blockbench crab and hook block,
 * ropes, the load), the AS/RS stacker crane (Blockbench base + lift carriage, mast, forks, the tote), the totes in the
 * rack modules and on the P&amp;D lanes, the paint robots on their turntable, and the factory tote AGVs.
 */
final class Log8Render {
    private Log8Render() {}

    static final int YELLOW = 0xE8B818, STEEL = 0x6A7078, DARK = 0x2A2C30, TOTE = 0x2856A8;

    static int turns(EnumFacing f) { return f.getHorizontalIndex() == 2 ? 0 : f.getHorizontalIndex() == 3 ? 1 : f.getHorizontalIndex() == 0 ? 2 : 3; }

    static void light(TileEntity te, BlockPos at) {
        int l = te.getWorld().getCombinedLight(at, 0);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
    }

    /** a Blockbench model (block units, 0..1 = the model's 0..16) with its centre (8, 0, 8) at the current origin */
    static void model(String name) {
        Minecraft mc = Minecraft.getMinecraft();
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        GlStateManager.enableTexture2D();
        GlStateManager.pushMatrix();
        GlStateManager.translate(-0.5, 0, -0.5);
        BlockModelRenderer r = mc.getBlockRendererDispatcher().getBlockModelRenderer();
        r.renderModelBrightnessColor(Log8Client.baked(name), 1f, 1f, 1f, 1f);
        GlStateManager.popMatrix();
    }

    static void item(ItemStack s, double px, double py, double pz, double scale) {
        if (s.isEmpty()) return;
        GlStateManager.pushMatrix();
        GlStateManager.translate(px, py, pz);
        GlStateManager.scale(scale, scale, scale);
        GlStateManager.enableTexture2D();
        RenderHelper.enableStandardItemLighting();
        Minecraft.getMinecraft().getRenderItem().renderItem(s, ItemCameraTransforms.TransformType.FIXED);
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableLighting();
        GlStateManager.popMatrix();
    }

    /** a blue plastic tote (block units) centred at (cx, y0, cz), w x h x d, with what is in it on top */
    static void tote(double cx, double y0, double cz, double w, double h, double d, ItemStack s) {
        Prims.begin();
        Prims.box(cx - w / 2, y0, cz - d / 2, cx + w / 2, y0 + h, cz + d / 2, TOTE);
        Prims.box(cx - w / 2 - 0.01, y0 + h - 0.05, cz - d / 2 - 0.01, cx + w / 2 + 0.01, y0 + h, cz + d / 2 + 0.01, Prims.shade(TOTE, 0.8f));
        Prims.box(cx - 0.08, y0 + h * 0.5, cz - d / 2 - 0.012, cx + 0.08, y0 + h * 0.8, cz - d / 2, 0xF0F0F0);      // barcode label
        Prims.end();
        if (!s.isEmpty()) item(s, cx, y0 + h + 0.12, cz, Math.min(w, d) * 0.55);
    }

    // ================================================================================================ overhead crane
    static final class Crane extends TileEntitySpecialRenderer<TileBridgeCrane> {
        @Override
        public void render(TileBridgeCrane te, double x, double y, double z, float pt, int destroy, float alpha) {
            if (te.getWorld() == null) return;
            if (Double.isNaN(te.drawB)) { te.drawB = te.b; te.drawT = te.t; te.drawRope = te.rope; }
            te.drawB += (te.b - te.drawB) * 0.25; te.drawT += (te.t - te.drawT) * 0.25; te.drawRope += (te.rope - te.drawRope) * 0.25;
            te.drawSB += (te.swayB - te.drawSB) * 0.3; te.drawST += (te.swayT - te.drawST) * 0.3;
            int len = te.len, span = te.span, rail = te.railY;
            double gy = rail + 1.2;                                                          // girder top (rope datum)
            GlStateManager.pushMatrix();
            GlStateManager.translate(x + 0.5, y, z + 0.5);
            GlStateManager.rotate(-90f * turns(te.controlFacing()), 0, 1, 0);
            GlStateManager.disableCull();
            GlStateManager.disableLighting();
            light(te, te.getPos().up(rail));
            Prims.begin();
            // runway: two I-beams on columns, crane rail on top, end stops
            for (double lx : new double[]{0, -span}) {
                Prims.box(lx - 0.25, rail, 0.4, lx + 0.25, rail + 0.08, len + 1.6, STEEL);                  // bottom flange
                Prims.box(lx - 0.04, rail + 0.08, 0.4, lx + 0.04, rail + 0.62, len + 1.6, STEEL);           // web
                Prims.box(lx - 0.25, rail + 0.62, 0.4, lx + 0.25, rail + 0.7, len + 1.6, STEEL);            // top flange
                Prims.box(lx - 0.06, rail + 0.7, 0.4, lx + 0.06, rail + 0.8, len + 1.6, 0x8A9098);           // crane rail
                for (double lz : new double[]{0.4, len + 1.4}) Prims.box(lx - 0.2, rail + 0.7, lz, lx + 0.2, rail + 1.0, lz + 0.2, 0xD02020);   // end stops
                for (int c = 0; c <= len + 1; c += 6) {
                    double cz = Math.min(len + 1.0, c + 1.0);
                    Prims.box(lx - 0.2, 0, cz - 0.2, lx + 0.2, rail, cz + 0.2, 0x5A6068);                    // column
                    Prims.box(lx - 0.35, 0, cz - 0.35, lx + 0.35, 0.05, cz + 0.35, 0x8A8A8A);                // base plate
                    Prims.box(lx - 0.3, rail - 0.4, cz - 0.15, lx + 0.3, rail, cz + 0.15, 0x5A6068);          // bracket
                }
                Prims.box(lx + (lx == 0 ? 0.3 : -0.4), rail + 0.3, 0.4, lx + (lx == 0 ? 0.4 : -0.3), rail + 0.36, len + 1.6, 0xC07818);   // conductor bar
            }
            // the bridge: two box girders, end trucks with wheels and drives, walkway with handrail, festoon
            double bz = 1 + te.drawB;
            for (double gz : new double[]{bz - 0.75, bz + 0.45}) {
                Prims.box(0.5, rail + 0.8, gz, -span - 0.5, gy + 0.2, gz + 0.3, YELLOW);
                for (double sx = -0.5; sx > -span; sx -= 2) Prims.box(sx - 0.05, rail + 0.82, gz - 0.01, sx + 0.05, gy + 0.18, gz, Prims.shade(YELLOW, 0.8f));   // diaphragm lines
            }
            for (double lx : new double[]{0, -span}) {
                Prims.box(lx - 0.35, rail + 0.75, bz - 1.4, lx + 0.35, rail + 1.25, bz + 1.4, Prims.shade(YELLOW, 0.9f));   // end truck
                for (double wz : new double[]{bz - 1.0, bz + 1.0}) Prims.box(lx - 0.12, rail + 0.72, wz - 0.25, lx + 0.12, rail + 1.0, wz + 0.25, 0x303030);   // wheels
                Prims.box(lx + (lx == 0 ? 0.35 : -0.75), rail + 0.9, bz - 1.2, lx + (lx == 0 ? 0.75 : -0.35), rail + 1.25, bz - 0.6, 0x3A6EA8);   // travel drive motor
                Prims.box(lx - 0.36, rail + 0.76, bz - 1.42, lx + 0.36, rail + 0.9, bz - 1.38, 0xF0D020);       // buffer
            }
            Prims.box(0.4, gy + 0.2, bz + 0.75, -span - 0.4, gy + 0.26, bz + 1.35, 0x6A6A6A);                  // walkway grating
            Prims.box(0.4, gy + 1.15, bz + 1.3, -span - 0.4, gy + 1.2, bz + 1.36, YELLOW);                    // handrail
            for (double sx = 0.3; sx > -span - 0.4; sx -= 1.5) Prims.box(sx - 0.03, gy + 0.26, bz + 1.3, sx + 0.03, gy + 1.15, bz + 1.36, YELLOW);
            Prims.box(0.6, gy - 0.5, bz - 0.2, 1.0, gy + 0.1, bz + 0.2, 0x404448);                             // panel box on the bridge
            boolean mov = te.vb != 0 || te.vt != 0 || te.vh != 0;
            Prims.emissive(true);
            boolean blink = (System.currentTimeMillis() / 400) % 2 == 0;
            Prims.box(0.65, gy + 0.1, bz - 0.1, 0.85, gy + 0.3, bz + 0.1, mov && blink ? 0xFFB020 : 0x604010);   // travel warning beacon
            Prims.box(-span - 0.85, gy + 0.1, bz - 0.1, -span - 0.65, gy + 0.3, bz + 0.1, mov && blink ? 0xFFB020 : 0x604010);
            light(te, te.getPos().up(rail));
            // festoon cable along the span
            double tx = -te.drawT;
            for (double fx = 0; fx > tx; fx -= 1.0) Prims.box(fx - 0.5, gy + 0.05 - 0.12 * Math.abs(Math.sin(fx * 3)), bz + 0.6, fx, gy + 0.1 - 0.12 * Math.abs(Math.sin(fx * 3)), bz + 0.66, 0x202020);
            // ropes from the drum down to the hook block (they follow the swing at the bottom)
            double hx = -(te.drawT + te.drawST), hz = bz + te.drawSB, hy = gy - te.drawRope;
            for (double ox : new double[]{-0.12, 0.12}) for (double oz : new double[]{-0.12, 0.12}) {
                double topX = tx + ox, topZ = bz + oz, botX = hx + ox, botZ = hz + oz;
                int segs = 6;
                for (int k = 0; k < segs; k++) {
                    double f0 = k / (double) segs, f1 = (k + 1) / (double) segs;
                    double y0 = gy + 0.5 - (gy + 0.5 - hy) * f1, y1 = gy + 0.5 - (gy + 0.5 - hy) * f0;
                    double cx = topX + (botX - topX) * (f0 + f1) / 2, cz = topZ + (botZ - topZ) * (f0 + f1) / 2;
                    Prims.box(cx - 0.02, y0, cz - 0.02, cx + 0.02, y1, cz + 0.02, 0x8A8A8A);
                }
            }
            Prims.end();
            // the crab on its rails across the girders
            GlStateManager.pushMatrix();
            GlStateManager.translate(tx, gy + 0.2, bz);
            model("crane_trolley");
            GlStateManager.popMatrix();
            // the hook block and the load
            light(te, new BlockPos(te.getPos().getX(), te.getPos().getY() + (int) hy, te.getPos().getZ()));
            GlStateManager.pushMatrix();
            GlStateManager.translate(hx, hy - 0.9, hz);
            model("crane_hook");
            GlStateManager.popMatrix();
            if (te.loadKind == TileBridgeCrane.BLOCK && te.loadState != null) {
                Prims.begin();
                for (double sx : new double[]{-0.45, 0.45}) Prims.box(hx + sx * 0.6 - 0.02, hy - 1.0, hz - 0.02, hx + sx * 0.6 + 0.02, hy - 0.85, hz + 0.02, 0x404040);   // chain sling
                Prims.end();
                GlStateManager.pushMatrix();
                GlStateManager.translate(hx - 0.5, hy - 1.9, hz - 0.5);
                GlStateManager.enableTexture2D();
                Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                try { Minecraft.getMinecraft().getBlockRendererDispatcher().renderBlockBrightness(te.loadState, 1f); } catch (RuntimeException ignored) { }
                GlStateManager.popMatrix();
            } else if (te.loadKind == TileBridgeCrane.ITEMS) {
                tote(hx, hy - 1.5, hz, 0.8, 0.5, 0.6, te.loadItems);
            }
            GlStateManager.enableTexture2D();
            GlStateManager.enableLighting();
            GlStateManager.enableCull();
            GlStateManager.popMatrix();
        }
        @Override public boolean isGlobalRenderer(TileBridgeCrane te) { return true; }
    }

    // ================================================================================================ AS/RS stacker crane
    static final class Stacker extends TileEntitySpecialRenderer<TileAsrs> {
        @Override
        public void render(TileAsrs te, double x, double y, double z, float pt, int destroy, float alpha) {
            if (te.getWorld() == null) return;
            EnumFacing d = te.dir();
            BlockPos io = te.ioPos();
            if (d == null || io == null) return;
            if (Double.isNaN(te.drawS)) { te.drawS = te.cs; te.drawZ = te.cz; te.drawF = te.fork; }
            te.drawS += (te.cs - te.drawS) * 0.25; te.drawZ += (te.cz - te.drawZ) * 0.25; te.drawF += (te.fork - te.drawF) * 0.3;
            int len = te.len(), h = te.rhSync;
            BlockPos p = te.getPos();
            // the aisle frame: origin = the aisle's first position, model -z runs down the aisle
            double ox = x + (io.getX() - p.getX()) + 0.5 + d.getXOffset(), oy = y + (io.getY() - p.getY()), oz = z + (io.getZ() - p.getZ()) + 0.5 + d.getZOffset();
            GlStateManager.pushMatrix();
            GlStateManager.translate(ox, oy, oz);
            GlStateManager.rotate(-90f * turns(d), 0, 1, 0);
            GlStateManager.disableCull();
            GlStateManager.disableLighting();
            light(te, io.offset(d).up());
            Prims.begin();
            Prims.box(-0.08, 0, 0.5, 0.08, 0.12, -(len - 0.5), 0x8A9098);                                     // floor rail
            Prims.box(-0.25, 0, 0.5, 0.25, 0.02, -(len - 0.5), 0x505860);
            Prims.box(-0.06, h + 0.3, 0.5, 0.06, h + 0.45, -(len - 0.5), 0x8A9098);                          // top guide rail
            Prims.box(-0.2, h + 0.45, 0.5, 0.2, h + 0.55, -(len - 0.5), STEEL);
            for (double lz = 0; lz > -len; lz -= 3) Prims.box(-0.6, h + 0.45, lz - 0.05, 0.6, h + 0.55, lz + 0.05, STEEL);   // guide rail hangers (to the rack tops)
            Prims.box(-0.2, 0.1, -(len - 0.5), 0.2, 0.6, -(len - 0.3), 0xD02020);                            // end buffer
            Prims.end();
            double s = te.drawS, cz = te.drawZ;
            GlStateManager.pushMatrix();
            GlStateManager.translate(0, 0, -s);
            model("stacker_base");
            Prims.begin();
            for (double mz : new double[]{-0.42, 0.32}) {                                                    // twin mast
                Prims.box(-0.12, 0.7, mz, 0.12, h + 0.3, mz + 0.1, 0xE0A818);
                for (double my = 1; my < h; my += 1) Prims.box(-0.13, my, mz - 0.01, 0.13, my + 0.06, mz + 0.11, 0xC08810);
            }
            Prims.box(-0.25, h + 0.25, -0.5, 0.25, h + 0.4, 0.45, 0xE0A818);                                // top carriage
            for (double gz : new double[]{-0.45, 0.35}) Prims.box(-0.1, h + 0.4, gz, 0.1, h + 0.5, gz + 0.1, 0x303030);   // guide rollers
            Prims.box(0.13, 0.7, -0.05, 0.16, cz + 0.3, 0.05, 0x202020);                                    // hoist rope / chain
            Prims.end();
            GlStateManager.pushMatrix();
            GlStateManager.translate(0, cz, 0);
            model("stacker_carriage");
            // telescopic forks: sideways into the rack (-x left, +x right) or back into the P&D station (+z)
            int side = te.forkSide;
            double f = te.drawF;
            Prims.begin();
            for (double off : new double[]{-0.22, 0.18}) {
                if (side == 0) { Prims.box(off, 0.08, -0.35, off + 0.06, 0.12, -0.35 + 0.7 + f * 1.0, 0x9AA0A8); Prims.box(off, 0.05, -0.35, off + 0.06, 0.08, 0.35 + f * 0.5, 0x6A7078); }
                else { double reach = f * 1.0 * side; Prims.box(Math.min(-0.35, -0.35 + reach), 0.08, off, Math.max(0.35, 0.35 + reach), 0.12, off + 0.06, 0x9AA0A8); Prims.box(Math.min(-0.35, -0.35 + reach * 0.5), 0.05, off, Math.max(0.35, 0.35 + reach * 0.5), 0.08, off + 0.06, 0x6A7078); }
            }
            Prims.end();
            if (!te.carry.isEmpty()) {
                double tx = side == 0 ? 0 : f * side, tz = side == 0 ? f * 1.0 : 0;
                tote(tx, 0.12, tz, 0.6, 0.32, 0.45, te.carry);
            }
            GlStateManager.popMatrix();
            GlStateManager.popMatrix();
            GlStateManager.enableTexture2D();
            GlStateManager.enableLighting();
            GlStateManager.enableCull();
            GlStateManager.popMatrix();
        }
        @Override public boolean isGlobalRenderer(TileAsrs te) { return true; }
    }

    // ================================================================================================ rack totes / P&D lanes
    static void begin(TileEntity te, double x, double y, double z, EnumFacing f) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5, y, z + 0.5);
        GlStateManager.rotate(-90f * turns(f), 0, 1, 0);
        GlStateManager.disableCull();
        GlStateManager.disableLighting();
        light(te, te.getPos().offset(f));
    }

    static void end() { GlStateManager.enableTexture2D(); GlStateManager.enableLighting(); GlStateManager.enableCull(); GlStateManager.popMatrix(); }

    static final class Bay extends TileEntitySpecialRenderer<TileAsrsBay> {
        @Override
        public void render(TileAsrsBay te, double x, double y, double z, float pt, int destroy, float alpha) {
            if (te.getWorld() == null || x * x + y * y + z * z > 48 * 48) return;
            begin(te, x, y, z, te.controlFacing());
            for (int k = 0; k < 2; k++) {
                if (te.used(k) == 0) continue;
                double fill = Math.min(1, te.used(k) / 9.0);
                tote(0, 0.06 + k * 0.5, 0.0, 0.7, 0.18 + 0.14 * fill, 0.75, te.first(k));
            }
            end();
        }
    }

    static final class Io extends TileEntitySpecialRenderer<TileAsrsIo> {
        @Override
        public void render(TileAsrsIo te, double x, double y, double z, float pt, int destroy, float alpha) {
            if (te.getWorld() == null || x * x + y * y + z * z > 48 * 48) return;
            begin(te, x, y, z, te.controlFacing());
            if (te.used(0) > 0) tote(0.24, 0.78, 0.05, 0.38, 0.22, 0.55, te.first(0));
            if (te.used(1) > 0) tote(-0.24, 0.78, 0.05, 0.38, 0.22, 0.55, te.first(1));
            if (te.scanFlash > 0) { Prims.begin(); Prims.emissive(true); Prims.box(-0.45, 0.82, -0.47, 0.45, 0.83, -0.46, 0xFF2020); Prims.end(); }
            end();
        }
    }

    // ================================================================================================ paint robots
    static final class Booth extends TileEntitySpecialRenderer<TilePaintBooth> {
        @Override
        public void render(TilePaintBooth te, double x, double y, double z, float pt, int destroy, float alpha) {
            if (te.getWorld() == null || x * x + y * y + z * z > 64 * 64) return;
            begin(te, x, y, z, te.controlFacing());
            double t = (te.getWorld().getTotalWorldTime() + pt) * (te.spraying ? 0.12 : 0.0);
            // the turntable in the booth (model px: booth floor y 2, centre x 8 z 8) with the part on its fixture
            Prims.begin();
            GlStateManager.pushMatrix();
            GlStateManager.translate(0, 0.14, 0);
            GlStateManager.rotate((float) (t * 20), 0, 1, 0);
            Prims.box(-0.35, 0, -0.35, 0.35, 0.05, 0.35, 0x505860);
            Prims.box(-0.04, 0.05, -0.04, 0.04, 0.35, 0.04, 0x707880);
            Prims.end();
            if (!te.work.isEmpty()) item(te.work, 0, 0.6, 0, 0.5);
            GlStateManager.popMatrix();
            // two six-axis robots either side, waving their guns over the part
            for (int side = -1; side <= 1; side += 2) {
                GlStateManager.pushMatrix();
                GlStateManager.translate(side * 0.75, 0.12, 0.15);
                robot(t + side * 1.3, side, te.spraying, te.potRgb);
                GlStateManager.popMatrix();
            }
            end();
        }

        static void robot(double t, int side, boolean spray, int rgb) {
            Prims.begin();
            Prims.box(-0.14, 0, -0.14, 0.14, 0.12, 0.14, 0xE8E8E8);                                           // base
            GlStateManager.pushMatrix();
            GlStateManager.rotate((float) (side * 90 + Math.sin(t) * 35), 0, 1, 0);                           // axis 1
            Prims.box(-0.1, 0.12, -0.1, 0.1, 0.28, 0.1, 0xF0F0F0);
            GlStateManager.translate(0, 0.25, 0);
            GlStateManager.rotate((float) (-30 + Math.sin(t * 0.7) * 20), 1, 0, 0);                           // axis 2 shoulder
            Prims.box(-0.06, 0, -0.06, 0.06, 0.5, 0.06, 0xF0F0F0);                                            // upper arm
            GlStateManager.translate(0, 0.5, 0);
            GlStateManager.rotate((float) (100 + Math.sin(t * 1.3) * 25), 1, 0, 0);                          // axis 3 elbow
            Prims.box(-0.05, 0, -0.05, 0.05, 0.42, 0.05, 0xF0F0F0);                                           // forearm
            Prims.box(-0.045, 0.1, 0.05, 0.045, 0.35, 0.07, 0x303030);                                        // paint hoses
            GlStateManager.translate(0, 0.42, 0);
            GlStateManager.rotate((float) (Math.sin(t * 2.1) * 40), 0, 1, 0);                                 // axes 4-6 wrist
            Prims.box(-0.05, 0, -0.05, 0.05, 0.08, 0.05, 0x3A3C40);
            Prims.box(-0.035, 0.08, -0.035, 0.035, 0.18, 0.035, 0x8A9098);                                   // bell cup atomiser
            if (spray) { Prims.emissive(true); Prims.box(-0.08, 0.18, -0.08, 0.08, 0.38, 0.08, rgb, 0.35f); }
            GlStateManager.popMatrix();
            Prims.end();
        }
    }

    // ================================================================================================ factory tote AGV
    static final class Agv extends Render<EntityAgv> {
        static final int[] BEACON = {0x606870, 0x30E060, 0xFFB020, 0x4090FF, 0xFF2020};
        Agv(RenderManager rm) { super(rm); shadowSize = 0.6f; }
        @Override protected ResourceLocation getEntityTexture(EntityAgv e) { return TextureMap.LOCATION_BLOCKS_TEXTURE; }

        @Override
        public void doRender(EntityAgv e, double x, double y, double z, float yawIn, float pt) {
            int light = e.getBrightnessForRender();
            float yaw = e.prevRotationYaw + (e.rotationYaw - e.prevRotationYaw) * pt;
            float dk = e.prevDeck + (e.deck - e.prevDeck) * pt;
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light % 65536, light / 65536f);
            GlStateManager.disableLighting();
            GlStateManager.color(1, 1, 1, 1);
            GlStateManager.pushMatrix();
            GlStateManager.translate(x, y, z);
            GlStateManager.rotate(180f - yaw, 0, 1, 0);
            model("factory_agv");
            double deck = 0.42 + dk * 0.3;
            Prims.begin();
            Prims.box(-0.42, 0.40, -0.55, 0.42, deck, 0.55, 0x3A3E44);                                       // lift deck
            for (double rz = -0.45; rz <= 0.46; rz += 0.15) Prims.box(-0.4, deck, rz - 0.04, 0.4, deck + 0.04, rz + 0.04, 0x9AA0A8);   // rollers
            Prims.emissive(true);
            int b = BEACON[Math.max(0, Math.min(4, e.beacon()))];
            Prims.box(0.3, 0.42, 0.5, 0.4, 0.62, 0.6, b);
            Prims.end();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light % 65536, light / 65536f);
            if (!e.load().isEmpty()) tote(0, deck + 0.04, 0, 0.7, 0.32, 0.9, e.load());
            GlStateManager.enableTexture2D();
            GlStateManager.popMatrix();
            GlStateManager.enableLighting();
            super.doRender(e, x, y, z, yawIn, pt);
        }
    }
}
