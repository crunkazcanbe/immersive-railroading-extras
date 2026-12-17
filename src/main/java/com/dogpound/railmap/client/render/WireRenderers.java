package com.dogpound.railmap.client.render;

import com.dogpound.railmap.grid.BlockInstrument;
import com.dogpound.railmap.wire.*;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;

/** Instrument wiring: the thin wires side by side, bundled cable, Grid Taps, radios and the Gauge Panel. */
public final class WireRenderers {
    private WireRenderers() {}

    private static void light(World w, BlockPos p) {
        int l = w.getCombinedLight(p, 0);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
    }

    /**
     * A lead on the floor of this block (world-aligned pixels) from (sx, sz) to its edge toward d, arriving on the lane
     * the wire next door runs that colour in (o px off the centre line), so the two meet exactly.
     */
    public static void floorLead(EnumFacing d, double sx, double sz, double o, double hw, double h, int rgb) {
        if (d.getAxis() == EnumFacing.Axis.Z) {
            double lx = 8 + o, ez = d == EnumFacing.NORTH ? 0 : 16;
            Prims.box(Math.min(sx, lx) - hw, 0, sz - hw, Math.max(sx, lx) + hw, h, sz + hw, rgb);
            Prims.box(lx - hw, 0, Math.min(sz, ez), lx + hw, h, Math.max(sz, ez), rgb);
        } else {
            double lz = 8 + o, ex = d == EnumFacing.WEST ? 0 : 16;
            Prims.box(sx - hw, 0, Math.min(sz, lz) - hw, sx + hw, h, Math.max(sz, lz) + hw, rgb);
            Prims.box(Math.min(sx, ex), 0, lz - hw, Math.max(sx, ex), h, lz + hw, rgb);
        }
    }

    // ---- Instrument Wire / Bundled Cable ----------------------------------------------------------------------
    public static class Wire extends TileEntitySpecialRenderer<TileWire> {
        private static final EnumFacing[] H = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST};

        // 12-10 cable overhaul (requested feature): round jacketed
        // strands, nylon clips / galvanised saddle clamps screwed to the floor, a printed tracer band on the bundle, a
        // splice box where a bundle branches, and a gland at every end that lands on a port, terminal, tap or chase hole.
        static final int JACKET = 0x34373C, JACKET_HI = 0x43474D, GALV = 0xA9B0B6, GALV_DK = 0x7D858C, NYLON = 0x2A2B2E, BRASS = 0xC9A043;

        @Override
        public void render(TileWire te, double x, double y, double z, float pt, int ds, float a) {
            World w = te.getWorld();
            if (w == null || x * x + y * y + z * z > 64 * 64) return;
            if (te.breakout()) return;                                                   // the Breakout Box is its model; runs land on its plates
            boolean[] j = new boolean[4], port = new boolean[4];
            boolean any = false;
            int n = 0;
            for (int i = 0; i < 4; i++) {
                j[i] = WireNet.joins(w, te.getPos(), H[i], te); any |= j[i];
                if (j[i]) { n++; port[i] = !(w.getTileEntity(te.getPos().offset(H[i])) instanceof TileWire o) || o.breakout(); }
            }
            boolean straight = n == 2 && (j[0] && j[1] || j[2] && j[3]) || n == 1;
            // 12-11 her review ("the wire ends before touching the machine ... a piece keeps going past it"): a run that
            // lands on a device goes on into that block up to the device's real body (read from its model) and ends in a
            // gland on a port flange there; clips, clamps and tracer bands sit only on arms that really exist.
            double[] ext = new double[4];
            for (int i = 0; i < 4; i++) if (j[i] && port[i]) ext[i] = reach(w, te.getPos(), H[i], te.trunk() ? 2.4 : te.bundled() ? 1.6 : 1.2, te.trunk() ? 4.6 : te.bundled() ? 3.2 : 0.8);
            EnumFacing run = null;                                                       // the arm a clip / clamp goes on
            if (n == 1) { for (int i = 0; i < 4; i++) if (j[i]) run = H[i]; }
            else if (straight) run = j[0] || j[1] ? EnumFacing.SOUTH : EnumFacing.EAST;
            GlStateManager.pushMatrix();
            GlStateManager.translate(x, y, z);
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            GlStateManager.disableCull();
            light(w, te.getPos());
            Prims.begin();
            // 12-12 her review: every run lands square on ONE universal port plate, centred on the cable, on the face it
            // reaches (never on a bare side, never into wood or a body); the plate's insert matches what plugs in.
            for (int i = 0; i < 4; i++) if (j[i] && port[i]) endPort(w, te, H[i], ext[i]);
            if (te.trunk()) {
                // 12-12 trunk: one fat jacket - mains, the 12 V pair and the signal colours inside - printed with what it carries
                round(j, any, ext, 0, 2.4, 0.3, 4.6, 0x2E3136, 0x3B3F45);
                if (run != null && Math.floorMod(te.getPos().getX() + te.getPos().getZ(), 3) == 0) {
                    saddle(run, 3.5, 2.4, 4.6);
                    int[] tr = {0xD02020, 0xE8C020, WireNet.RGB[14], WireNet.RGB[4], WireNet.RGB[5], WireNet.RGB[11]};   // mains, 12 V, the colours
                    for (int k = 0; k < tr.length; k++) arm(run, 0, -2.6 + k * 0.7, -2.0 + k * 0.7, 0.25, 4.7, 2.52, tr[k]);
                } else if (n >= 3) {
                    Prims.box(4.8, 0, 4.8, 11.2, 5.4, 11.2, 0x5B6168);                    // a tee: splice box
                    Prims.box(4.6, 5.4, 4.6, 11.4, 5.9, 11.4, 0x6E757D);
                } else if (n == 2 && !straight) for (int i = 0; i < 4; i++) if (j[i]) saddle(H[i], 3.8, 2.4, 4.6);
                if (w.getTileEntity(te.getPos().up()) instanceof TileWire up && up.trunk())   // a drop into a floor duct: the riser up to the run above
                    Prims.box(5.6, 4.0, 5.6, 10.4, 16.0, 10.4, 0x2E3136);
                if (WireNet.joinsUp(w, te)) {                                              // up into the device above: riser + port on its underside
                    Prims.box(5.6, 4.0, 5.6, 10.4, 16 - 1.9, 10.4, 0x2E3136);
                    Prims.box(5.3, 16 - 1.9, 5.3, 10.7, 16 - 0.6, 10.7, 0x1E1F22);        // boot
                    Prims.box(4.4, 16 - 0.6, 4.4, 11.6, 16 - 0.25, 11.6, 0x2A2B2E);       // socket shell
                    Prims.box(3.4, 16 - 0.25, 3.4, 12.6, 16.0, 12.6, 0x6E757C);           // the plate on its underside
                }
            } else if (te.bundled()) {
                round(j, any, ext, 0, 1.6, 0.25, 3.15, JACKET, JACKET_HI);               // the round sheath
                if (run != null) {
                    saddle(run, 3.5, 1.6, 3.15);                                          // galvanised saddle clamp, screwed down
                    int[] tr = {14, 4, 5, 11};                                            // printed tracer: what's inside
                    for (int k = 0; k < 4; k++) arm(run, 0, 0.4 + k * 0.8, 1.1 + k * 0.8, 0.15, 3.3, 1.72, WireNet.RGB[tr[k]]);
                } else if (n >= 3) {                                                      // a tee / cross: splice box (a corner is just a bend)
                    Prims.box(5.6, 0, 5.6, 10.4, 4.2, 10.4, 0x5B6168);
                    Prims.box(5.4, 4.2, 5.4, 10.6, 4.7, 10.6, 0x6E757D);                  // lid
                    for (int k = 0; k < 4; k++) Prims.box(5.8 + (k % 2) * 3.8, 4.7, 5.8 + (k / 2) * 3.8, 6.4 + (k % 2) * 3.8, 4.85, 6.4 + (k / 2) * 3.8, GALV);
                    Prims.box(6.8, 4.7, 7.6, 9.2, 4.8, 8.4, 0xF2F0E6);                     // label
                } else if (n == 2) saddleBend(j);
            } else {
                List<Integer> cs = new ArrayList<>();
                for (int c = 0; c <= WireNet.POWER; c++) if (te.has(c)) cs.add(c);
                double span = WireNet.span(te), top = 0;
                for (int c : cs) {
                    double o = WireNet.laneOffset(te, c), y0 = WireNet.laneY(te, c);
                    top = Math.max(top, y0 + 0.74);
                    if (c == WireNet.POWER) {                                             // the 12 V pair: red + black twin flex, joined by a web
                        round(j, any, ext, o - 0.3, 0.27, 0.0, 0.62, WireNet.POWER_RGB, 0xE04040);
                        round(j, any, ext, o + 0.3, 0.27, 0.0, 0.62, 0x1A1A1A, 0x2C2C2C);
                        round(j, any, ext, o, 0.08, 0.1, 0.5, 0x1A1A1A, 0x1A1A1A);
                    } else round(j, any, ext, o, 0.36, y0, y0 + 0.74, WireNet.RGB[c], WireNet.RGB[c]);
                }
                boolean loom = cs.size() > 5;                                             // a loom of colours: cable ties, every third block
                BlockPos bp = te.getPos();
                if (run != null && !cs.isEmpty() && (!loom || Math.floorMod(bp.getX() + bp.getZ(), 3) == 0)) {
                    arm(run, 0, 3.0, 3.6, 0.0, top + 0.2, span + 0.25, NYLON);           // tie / clip over the whole run
                    if (!loom) arm(run, span + 0.55, 3.05, 3.55, 0.0, 0.35, 0.3, GALV);    // a lone clip is screwed down
                }
            }
            Prims.end();
            GlStateManager.enableCull();
            GlStateManager.popMatrix();
        }

        /** a box along the arm toward d: a0..a1 px out from the centre, o px across, y0..y1 high, hw half-width */
        static void arm(EnumFacing d, double o, double a0, double a1, double y0, double y1, double hw, int rgb) {
            double c = 8 + o;
            switch (d) {
                case NORTH: Prims.box(c - hw, y0, 8 - a1, c + hw, y1, 8 - a0, rgb); break;
                case SOUTH: Prims.box(c - hw, y0, 8 + a0, c + hw, y1, 8 + a1, rgb); break;
                case WEST: Prims.box(8 - a1, y0, c - hw, 8 - a0, y1, c + hw, rgb); break;
                default: Prims.box(8 + a0, y0, c - hw, 8 + a1, y1, c + hw, rgb); break;
            }
        }

        /** a round-looking strand: a wide low box and a narrow tall one (octagon-ish section), to every joined side (ext = px on into a device) */
        private static void round(boolean[] j, boolean any, double[] ext, double o, double hw, double y0, double y1, int rgb, int hi) {
            double bev = Math.min(hw * 0.3, (y1 - y0) * 0.22);
            for (int i = 0; i < 4; i++) {
                if (!j[i] && any) continue;
                if (!any && i > 1) continue;                                            // a loose end: a short north-south piece
                double a1 = any ? 8 + ext[i] : 4;
                arm(H[i], o, -hw, a1, y0 + bev, y1 - bev, hw, rgb);
                arm(H[i], o, -hw + bev, a1, y0, y1, hw - bev, hi);
            }
        }

        /**
         * How far past this block's edge toward d the run has to go to touch the device there: its body's face as its
         * model draws it where the lane (half-width hw, height h) meets it. 0 = flush with the block edge.
         */
        static double reach(World w, BlockPos p, EnumFacing d, double hw, double h) {
            BlockPos n = p.offset(d);
            net.minecraft.tileentity.TileEntity t = w.getTileEntity(n);
            if (t instanceof TileRadio) return 3;                                         // its cabinet is drawn 3..13
            if (t instanceof TileWireChase || t instanceof TileTap || t instanceof TileGaugePanel || t instanceof com.dogpound.railmap.grid.TileInstrument) return 0;   // they draw their own lead
            IBlockState s = w.getBlockState(n);
            double fb = 0;
            try {
                AxisAlignedBB b = s.getBoundingBox(w, n);
                fb = 16 * (d == EnumFacing.EAST ? b.minX : d == EnumFacing.WEST ? 1 - b.maxX : d == EnumFacing.SOUTH ? b.minZ : 1 - b.maxZ);
            } catch (RuntimeException ignored) { }
            try { s = s.getActualState(w, n); } catch (RuntimeException ignored) { }
            return TerminalSpots.depth(s, d.getOpposite(), 8 - hw, 8 + hw, 0, h, Math.max(0, Math.min(8, fb)));
        }

        /** a corner: one saddle clamp on each arm just off the bend, so the bend is held and nothing sticks out past it */
        private static void saddleBend(boolean[] j) {
            for (int i = 0; i < 4; i++) if (j[i]) saddle(H[i], 3.8, 1.6, 3.15);
        }

        /** a galvanised saddle clamp over a round bundle at a px along `run`, two feet screwed to the floor */
        private static void saddle(EnumFacing run, double a, double hw, double h) {
            arm(run, 0, a, a + 0.9, h, h + 0.3, hw + 0.25, GALV);                         // strap over the top
            for (int sgn = -1; sgn <= 1; sgn += 2) {
                arm(run, sgn * (hw + 0.12), a, a + 0.9, 0.0, h + 0.3, 0.13, GALV);       // legs
                arm(run, sgn * (hw + 0.75), a - 0.2, a + 1.1, 0.0, 0.22, 0.5, GALV_DK);   // feet
                arm(run, sgn * (hw + 0.8), a + 0.2, a + 0.7, 0.22, 0.42, 0.25, GALV);     // screw heads
            }
        }

        static final int P_POWER = 0, P_V12 = 1, P_DATA = 2, P_BUNDLE = 3, P_TRUNK = 4;

        /** what a run landing on the thing toward d plugs into: its plate's insert */
        private static void endPort(World w, TileWire te, EnumFacing d, double ext) {
            net.minecraft.tileentity.TileEntity t = w.getTileEntity(te.getPos().offset(d));
            if (t instanceof TileRadio) return;                                           // the radio draws its own entry gland
            int colours = te.bundled() ? 16 : te.count() - (te.has(WireNet.POWER) ? 1 : 0);
            int kind = te.trunk() ? P_TRUNK : te.bundled() || colours > 1 ? P_BUNDLE : colours == 1 || t instanceof com.dogpound.railmap.block.TileDataLink ? P_DATA : P_V12;
            double y0 = te.trunk() ? 0.3 : te.bundled() ? 0.25 : 0, y1 = te.trunk() ? 4.6 : te.bundled() ? 3.15 : WireNet.top(te);
            double hw = te.trunk() ? 2.4 : te.bundled() ? 1.6 : WireNet.span(te);
            int band = kind == P_V12 ? 0xE8C020 : kind == P_DATA ? 0x3060C0 : kind == P_TRUNK ? 0xD02020 : 0x6A7077;
            port(d, 8 + ext, -1, kind, y0, y1, hw, band);
        }

        /**
         * 12-12 her universal port: one bolted steel plate on a device face, only where a cable really lands, centred on
         * that cable, with the insert for what plugs in - a brass power gland, a 12 V socket, a blue data jack, or a
         * multi-way socket + strain-relief boot for a bundle / loom. Drawn in arm space: `face` = the body face along d,
         * dir = the way out of the body (+1 or -1 along d), y0..y1 / hw = the cable's section.
         */
        static void port(EnumFacing d, double face, int dir, int kind, double y0, double y1, double hw, int band) {
            double cy = (y0 + y1) / 2, hh = (y1 - y0) / 2;
            double phw = hw + 1.5, py0 = Math.max(0, cy - hh - 1.3), py1 = cy + hh + 1.6;
            seg(d, face, dir, 0, 0.3, py0, py1 + 0.3, phw + 0.3, 0x4A5056);               // rim
            seg(d, face, dir, 0.3, 0.6, py0, py1, phw, 0x6E757C);                         // the plate
            seg(d, face, dir, 0.6, 0.7, py1 - 0.9, py1 - 0.35, phw - 0.5, band);         // its band: what it carries
            switch (kind) {
                case P_POWER:
                    seg(d, face, dir, 0.6, 1.3, y0 - 0.35, y1 + 0.35, hw + 0.5, BRASS);  // gland nut
                    seg(d, face, dir, 1.3, 1.7, y0 - 0.15, y1 + 0.15, hw + 0.2, 0x26282B); // its seal
                    break;
                case P_V12:
                case P_DATA:
                    seg(d, face, dir, 0.6, 1.4, Math.max(0, y0 - 0.3), y1 + 0.5, hw + 0.45, kind == P_DATA ? 0x3060C0 : 0x2A2B2E);
                    seg(d, face, dir, 1.4, 1.9, Math.max(0, y0 - 0.1), y1 + 0.25, hw + 0.15, 0x1E1F22);   // boot
                    break;
                default:
                    seg(d, face, dir, 0.6, 1.6, Math.max(0, y0 - 0.35), y1 + 0.45, hw + 0.55, 0x2A2B2E);  // socket shell
                    seg(d, face, dir, 1.6, 2.0, Math.max(0, y0 - 0.25), y1 + 0.3, hw + 0.4, 0x8A9098);    // locking ring
                    seg(d, face, dir, 2.0, 3.0, Math.max(0, y0 - 0.15), y1 + 0.2, hw + 0.25, 0x1E1F22);   // strain-relief boot
                    seg(d, face, dir, 3.0, 3.6, Math.max(0, y0 - 0.05), y1 + 0.08, hw + 0.1, 0x1E1F22);   // its taper
                    break;
            }
        }

        /** a box t0..t1 px out of the face along d (dir = which way is out), centred on the lane */
        private static void seg(EnumFacing d, double face, int dir, double t0, double t1, double y0, double y1, double hw, int rgb) {
            double a = face + dir * t0, b = face + dir * t1;
            arm(d, 0, Math.min(a, b), Math.max(a, b), y0, y1, hw, rgb);
        }

    }

    // ---- Grid Tap ---------------------------------------------------------------------------------------------
    public static class Tap extends TileEntitySpecialRenderer<TileTap> {
        @Override
        public void render(TileTap te, double x, double y, double z, float pt, int ds, float a) {
            World w = te.getWorld();
            if (w == null || x * x + y * y + z * z > 64 * 64) return;
            IBlockState s = w.getBlockState(te.getPos());
            if (!(s.getBlock() instanceof BlockTap)) return;
            AxisAlignedBB b = s.getBoundingBox(w, te.getPos());
            GlStateManager.pushMatrix();
            GlStateManager.translate(x, y, z);
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            light(w, te.getPos());
            Prims.begin();
            double x0 = b.minX * 16, y0 = b.minY * 16, z0 = b.minZ * 16, x1 = b.maxX * 16, y1 = b.maxY * 16, z1 = b.maxZ * 16;
            Prims.box(x0, y0, z0, x1, y1, z1, 0x5C636B);                                   // the instrument transformer
            Prims.box(x0 - 0.15, y0 + (y1 - y0) * 0.35, z0 - 0.15, x1 + 0.15, y0 + (y1 - y0) * 0.65, z1 + 0.15, WireNet.RGB[te.channel]);   // its colour band
            Prims.box(x0 + 1, y0 + 1, z0 + 1, x1 - 1, y1 - 1, z1 - 1, 0xC9A043);           // brass terminal block showing at the ends
            double cx = (x0 + x1) / 2, cz = (z0 + z1) / 2;
            int col = WireNet.RGB[te.channel];
            for (EnumFacing d : EnumFacing.HORIZONTALS) {
                if (!(w.getTileEntity(te.getPos().offset(d)) instanceof TileWire tw) || !tw.has(te.channel)) continue;
                double o = WireNet.laneOffset(tw, te.channel);
                if (y0 > 0.01) Prims.box(cx - 0.42, 0, cz - 0.42, cx + 0.42, y0, cz + 0.42, col);   // down from the terminal
                Prims.box(cx - 0.9, Math.max(0, y0 - 0.6), cz - 0.9, cx + 0.9, y0 + 0.01, cz + 0.9, 0x1A1A1A);   // gland
                floorLead(d, cx, cz, o, 0.42, 0.7, col);
            }
            Prims.end();
            GlStateManager.popMatrix();
        }
    }

    // ---- Radio Transmitter / Receiver -------------------------------------------------------------------------
    public static class Radio extends TileEntitySpecialRenderer<TileRadio> {
        @Override
        public void render(TileRadio te, double x, double y, double z, float pt, int ds, float a) {
            World w = te.getWorld();
            if (w == null || x * x + y * y + z * z > 64 * 64) return;
            boolean rx = te.receiver();
            long now = w.getTotalWorldTime();
            GlStateManager.pushMatrix();
            GlStateManager.translate(x, y, z);
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            GlStateManager.disableCull();
            light(w, te.getPos());
            Prims.begin();
            // 12-11: cabinet, band, antenna mast and the 12 V terminal are its Blockbench model now (radio_transmitter / _receiver)
            for (EnumFacing d : EnumFacing.HORIZONTALS) {
                if (!(w.getTileEntity(te.getPos().offset(d)) instanceof TileWire tw)) continue;
                boolean along = d.getAxis() == EnumFacing.Axis.Z;
                double wall = d == EnumFacing.NORTH || d == EnumFacing.WEST ? 3 : 13;
                if (tw.bundled()) {                                                         // the bundle itself runs up to the cabinet (Wire.reach): its entry gland
                    Prims.box(along ? 6 : wall - 0.6, 0, along ? wall - 0.6 : 6, along ? 10 : wall + 0.6, 3.4, along ? wall + 0.6 : 10, 0x1A1A1A);
                } else for (int c = 0; c <= WireNet.POWER; c++) {
                    if (!tw.has(c)) continue;
                    double o = WireNet.laneOffset(tw, c);
                    Prims.box(along ? 8 + o - 0.8 : wall - 0.5, 0, along ? wall - 0.5 : 8 + o - 0.8, along ? 8 + o + 0.8 : wall + 0.5, 1.4, along ? wall + 0.5 : 8 + o + 0.8, 0x1A1A1A);
                }
            }
            if (te.burnt) {                                                                 // burnt out: sooty cabinet, scorched vents
                Prims.box(2.9, 3.5, 2.9, 13.1, 10.1, 13.1, 0x15100C, 0.7f);
                Prims.box(5, 9.9, 5, 11, 10.15, 11, 0x0A0A0A);
            }
            boolean lit = te.pw == 1 && ((now + te.getPos().hashCode()) / 10 & 1) == 0;   // the beacon only blinks with 12 V on it
            if (lit) Prims.emissive(true);
            Prims.box(7.2, 28, 7.2, 8.8, 29.6, 8.8, lit ? (rx ? 0x30FF50 : 0xFF3030) : 0x402020);
            Prims.end();
            GlStateManager.enableLighting();
            light(w, te.getPos());
            // channel number on all four sides
            FontRenderer fr = Minecraft.getMinecraft().fontRenderer;
            String s = te.pw == 2 ? "BURNT" : te.pw == 0 ? "NO 12V" : (rx ? "RX " : "TX ") + te.channel;
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
            GlStateManager.disableLighting();
            for (int i = 0; i < 4; i++) {
                GlStateManager.pushMatrix();
                GlStateManager.translate(8, 5, 8);
                GlStateManager.rotate(90f * i, 0, 1, 0);
                GlStateManager.translate(0, 0, 5.05);
                GlStateManager.scale(0.12f, -0.12f, 0.12f);
                fr.drawString(s, -fr.getStringWidth(s) / 2, -4, te.pw == 1 ? 0x50FF70 : 0xFF5040);
                GlStateManager.popMatrix();
            }
            GlStateManager.enableLighting();
            GlStateManager.enableCull();
            GlStateManager.popMatrix();
        }
    }

    // ---- Gauge Panel ------------------------------------------------------------------------------------------
    public static class Panel extends TileEntitySpecialRenderer<TileGaugePanel> {
        @Override
        public void render(TileGaugePanel te, double x, double y, double z, float pt, int ds, float a) {
            World w = te.getWorld();
            if (w == null || x * x + y * y + z * z > 64 * 64) return;
            IBlockState st = w.getBlockState(te.getPos());
            if (!(st.getBlock() instanceof BlockGaugePanel)) return;
            EnumFacing f = st.getValue(BlockGaugePanel.FACING);
            int turns = f.getHorizontalIndex() == 2 ? 0 : f.getHorizontalIndex() == 3 ? 1 : f.getHorizontalIndex() == 0 ? 2 : 3;
            int lightFront = w.getCombinedLight(te.getPos().offset(f), 0);
            long now = w.getTotalWorldTime();
            boolean close = x * x + y * y + z * z < 10 * 10;

            // the body: whatever block it was disguised as, else plain grey steel
            IBlockState camo = te.camoState();
            if (camo != null) {
                GlStateManager.pushMatrix();
                GlStateManager.translate(x, y, z + 1);                                   // renderBlockBrightness draws one block toward -z
                bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                RenderHelper.disableStandardItemLighting();
                int l = camoLight(w, te.getPos());
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
                Minecraft.getMinecraft().getBlockRendererDispatcher().renderBlockBrightness(camo, 1.0f);
                RenderHelper.enableStandardItemLighting();
                GlStateManager.popMatrix();
            }

            GlStateManager.pushMatrix();
            GlStateManager.translate(x + 0.5, y, z + 0.5);
            GlStateManager.rotate(-90f * turns, 0, 1, 0);
            GlStateManager.translate(-0.5, 0, -0.5);
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            GlStateManager.disableCull();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lightFront & 0xFFFF, lightFront >> 16);
            Prims.begin();
            if (camo == null) {
                Prims.box(0, 0, 0, 16, 16, 16, 0x4E555D);
                Prims.box(0.6, 0.6, -0.04, 15.4, 15.4, 0, 0x3A4047);                        // face plate
                Prims.box(7.85, 0.6, -0.07, 8.15, 15.4, -0.04, 0x30353B);                    // dividing seams between the holes
                Prims.box(0.6, 7.85, -0.07, 15.4, 8.15, -0.04, 0x30353B);
            }
            for (int i = 0; i < 4; i++) {
                double u0 = (i % 2) * 8, v0 = i < 2 ? 8 : 0, xc = 16 - (u0 + 4), vc = v0 + 4;
                Prims.box(xc - 2.6, vc - 2.6, -0.12, xc + 2.6, vc + 2.6, -0.06, 0x0A0A0A);   // the hole
                if (te.wire[i] >= 0 && !(w.getTileEntity(te.getPos().offset(f.getOpposite())) instanceof com.dogpound.railmap.wire.TileWireChase)) {
                    int col = WireNet.RGB[te.wire[i]];
                    if (te.inst[i] < 0) Prims.box(xc - 0.6, vc - 0.6, -0.5, xc + 0.6, vc + 0.6, -0.1, col);   // wire end poking through
                    Prims.box(xc - 1.3, vc - 1.3, 16, xc + 1.3, vc + 1.3, 16.35, 0x1A1A1A);  // grommet at the back
                    Prims.box(xc - 0.42, vc - 0.42, 16.05, xc + 0.42, vc + 0.42, 16.9, col);  // wire out of the back
                    Prims.box(xc - 0.42, 0, 16.5, xc + 0.42, vc + 0.42, 16.92, col);         // down the back
                    double xl = xc;                                                          // where the wire behind runs this colour
                    if (w.getTileEntity(te.getPos().offset(f.getOpposite())) instanceof TileWire tw && tw.has(te.wire[i]))
                        xl = 8 + (f == EnumFacing.NORTH || f == EnumFacing.EAST ? 1 : -1) * WireNet.laneOffset(tw, te.wire[i]);
                    Prims.box(Math.min(xc, xl) - 0.42, 0, 16.0, Math.max(xc, xl) + 0.42, 0.7, 16.92, col);   // along the foot of the back onto it
                }
            }
            if (w.getTileEntity(te.getPos().offset(f.getOpposite())) instanceof TileWire tp && tp.has(WireNet.POWER)) {
                double xl = 8 + (f == EnumFacing.NORTH || f == EnumFacing.EAST ? 1 : -1) * WireNet.laneOffset(tp, WireNet.POWER);
                Prims.box(6.4, 0, 16.0, 9.6, 2.4, 16.7, 0x4A4F55);                          // 12 V terminal box on the back
                Prims.box(6.7, 1.6, 16.7, 9.3, 2.0, 16.75, WireNet.POWER_RGB);              // its red "12 V" band
                for (int k = 0; k < 2; k++) {                                                // red + black down onto the pair
                    double xs = 7.6 + k * 0.8, xe = xl + (k == 0 ? -0.3 : 0.3);
                    Prims.box(Math.min(xs, xe) - 0.27, 0, 16.6, Math.max(xs, xe) + 0.27, 0.7, 16.92, k == 0 ? WireNet.POWER_RGB : 0x1A1A1A);
                }
            }
            Prims.end();
            for (int i = 0; i < 4; i++) {                                                    // the instruments over the holes
                if (te.inst[i] < 0) continue;
                double u0 = (i % 2) * 8, v0 = i < 2 ? 8 : 0;
                GlStateManager.pushMatrix();
                GlStateManager.translate(16 - u0 - 8, v0, -8);
                GlStateManager.scale(0.5, 0.5, 0.5);
                InstrumentRenderer.draw(BlockInstrument.Inst.values()[te.inst[i]], te.rd[i], now, pt, close, te.wire[i] >= 0, lightFront, now - te.pressedAt[i] < 6);
                GlStateManager.popMatrix();
            }
            GlStateManager.enableCull();
            GlStateManager.popMatrix();
        }
    }

    /** the light a disguised block should get: the brightest of its open sides (inside a wall the light is 0 = black) */
    static int camoLight(World w, BlockPos p) {
        int best = 0, bestSum = -1;
        for (EnumFacing d : EnumFacing.values()) {
            int l = w.getCombinedLight(p.offset(d), 0), sum = (l & 0xFFFF) + (l >> 16);
            if (sum > bestSum) { bestSum = sum; best = l; }
        }
        return best;
    }

    // ---- Wire Chase Wall ----------------------------------------------------------------------------------------------
    public static class Chase extends TileEntitySpecialRenderer<com.dogpound.railmap.wire.TileWireChase> {
        @Override
        public void render(com.dogpound.railmap.wire.TileWireChase te, double x, double y, double z, float pt, int ds, float a) {
            World w = te.getWorld();
            if (w == null || x * x + y * y + z * z > 64 * 64) return;
            IBlockState camo = te.camoState();
            if (camo != null) {                                                       // disguised: draw the chosen block
                GlStateManager.pushMatrix();
                GlStateManager.translate(x, y, z + 1);
                bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                RenderHelper.disableStandardItemLighting();
                int l = camoLight(w, te.getPos());
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
                Minecraft.getMinecraft().getBlockRendererDispatcher().renderBlockBrightness(camo, 1.0f);
                RenderHelper.enableStandardItemLighting();
                GlStateManager.popMatrix();
            }
            // the little holes drilled through it: a rubber grommet, at the floor where a wire comes up to it, else mid-face
            if (te.holes == 0) return;
            GlStateManager.pushMatrix();
            GlStateManager.translate(x, y, z);
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            GlStateManager.disableCull();
            light(w, te.getPos());
            Prims.begin();
            for (EnumFacing d : EnumFacing.values()) {
                if (!te.hole(d)) continue;
                net.minecraft.tileentity.TileEntity nb = w.getTileEntity(te.getPos().offset(d));
                boolean mains = te.hasPower() && nb instanceof com.dogpound.railmap.grid.TileGrid;   // a power cable comes out here
                boolean floor = nb instanceof TileWire || mains;
                if (mains && d.getAxis() != EnumFacing.Axis.Y) {                             // brass cable gland in the hole
                    WireRenderers.Wire.arm(d, 0, 8.0, 8.9, 0.0, 5.6, 3.0, 0xC9A043);
                    WireRenderers.Wire.arm(d, 0, 8.9, 9.1, 0.6, 5.0, 2.4, 0x26282B);
                }
                double y0 = floor ? 0.2 : 6.5, y1 = y0 + 3, c = 8;
                if (d == EnumFacing.UP || d == EnumFacing.DOWN) {
                    double yy = d == EnumFacing.UP ? 16 : -0.35;
                    Prims.box(6.3, yy, 6.3, 9.7, yy + 0.35, 9.7, 0x2A2A2A); Prims.box(7.0, d == EnumFacing.UP ? 16.35 : -0.37, 7.0, 9.0, d == EnumFacing.UP ? 16.37 : -0.35, 9.0, 0x050505);
                    continue;
                }
                boolean ns = d.getAxis() == EnumFacing.Axis.Z;
                double f0 = d == EnumFacing.NORTH || d == EnumFacing.WEST ? -0.35 : 16, f1 = f0 + 0.35;
                double out0 = d == EnumFacing.NORTH || d == EnumFacing.WEST ? f0 - 0.02 : f1, out1 = out0 + 0.02;
                if (ns) { Prims.box(c - 1.7, y0, f0, c + 1.7, y1, f1, 0x2A2A2A); Prims.box(c - 1.0, y0 + 0.6, out0, c + 1.0, y1 - 0.6, out1, 0x050505); }
                else { Prims.box(f0, y0, c - 1.7, f1, y1, c + 1.7, 0x2A2A2A); Prims.box(out0, y0 + 0.6, c - 1.0, out1, y1 - 0.6, c + 1.0, 0x050505); }
            }
            Prims.end();
            GlStateManager.enableCull();
            GlStateManager.popMatrix();
        }
    }
}
