package com.dogpound.railmap.steel8.client;

import com.dogpound.railmap.client.render.Prims;
import com.dogpound.railmap.controls.ControlState;
import com.dogpound.railmap.steel8.*;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.item.ItemStack;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * The steelworks' moving parts, live, in model px (north-facing like the block models): the BOF vessel tilting on its
 * trunnions with the lance going in and the tap stream, the LF roof and electrodes with the arc, the ladle crane's
 * bridge / trolley / ropes / swinging ladle over the whole bay, the caster turret with its ladles, the glowing strand and
 * the torch car, the hot strip mill's slab / strip / growing coil. Every ladle is drawn from its real NBT (fill, frozen).
 */
final class S8Render extends TileEntitySpecialRenderer<S8Tile> {
    private static final Map<S8Tile, double[]> EASE = new WeakHashMap<>();

    static int turns(net.minecraft.util.EnumFacing f) { return f.getHorizontalIndex() == 2 ? 0 : f.getHorizontalIndex() == 3 ? 1 : f.getHorizontalIndex() == 0 ? 2 : 3; }

    static double v(ControlState c, String k, double def) { return c.vals.containsKey(k) ? c.get(k) : def; }

    /** ease a set of values toward their targets */
    static double[] ease(S8Tile te, double... target) {
        double[] e = EASE.get(te);
        if (e == null || e.length != target.length) { e = target.clone(); EASE.put(te, e); }
        for (int i = 0; i < e.length; i++) e[i] += (target[i] - e[i]) * 0.25;
        return e;
    }

    @Override
    public void render(S8Tile te, double x, double y, double z, float pt, int destroy, float alpha) {
        if (te.getWorld() == null || x * x + y * y + z * z > 160 * 160) return;
        int l = te.getWorld().getCombinedLight(te.getPos().up(), 0);
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5, y, z + 0.5);
        GlStateManager.rotate(-90f * turns(te.controlFacing()), 0, 1, 0);
        GlStateManager.translate(-0.5, 0, -0.5);
        GlStateManager.disableCull();
        GlStateManager.disableLighting();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
        Prims.begin();
        long t = te.getWorld().getTotalWorldTime();
        if (te instanceof TileLadleCrane c) crane(c, l, pt);
        else {
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            boolean big = com.dogpound.railmap.big.client.BigRenderer.frame(te);    // full size: vessel, ladles, strand and coil at the plant's scale
            if (te instanceof TileBof b) bof(b, t, l, big);
            else if (te instanceof TileLadleFurnace f) lf(f, t, l);
            else if (te instanceof TileCaster c) { if (big) runOut(); caster(c, t, l); }
            else if (te instanceof TileStripMill m) mill(m, t, l);
        }
        Prims.end();
        GlStateManager.enableLighting();
        GlStateManager.enableCull();
        GlStateManager.popMatrix();
    }

    static void light(int l) { GlStateManager.disableLighting(); OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16); }

    // ---- a teeming ladle, base centre at (cx, by, cz) px -----------------------------------------------------------------
    static void ladle(ItemStack s, double cx, double by, double cz, int l, long t) {
        if (s.isEmpty()) return;
        double fill = Heat.units(s) / Heat.CAP_UNITS;
        boolean frozen = Heat.frozen(s), hot = Heat.hot(s);
        int shell = 0x3A3C40, band = 0x2A2C30;
        Prims.box(cx - 6, by + 1, cz - 6, cx + 6, by + 22, cz + 6, shell);
        Prims.box(cx - 7, by + 3, cz - 4.5, cx + 7, by + 21, cz + 4.5, shell);
        Prims.box(cx - 4.5, by + 3, cz - 7, cx + 4.5, by + 21, cz + 7, shell);
        Prims.box(cx - 5, by, cz - 5, cx + 5, by + 1, cz + 5, band);                         // bottom + slide gate
        Prims.box(cx - 1.5, by - 1, cz + 1, cx + 1.5, by + 0.2, cz + 4, 0x6A6E72);
        for (double yy : new double[]{by + 6, by + 13, by + 20}) Prims.box(cx - 7.3, yy, cz - 4.8, cx + 7.3, yy + 1, cz + 4.8, band);
        Prims.box(cx - 6.3, by + 21.3, cz - 6.3, cx + 6.3, by + 22.4, cz + 6.3, 0x8A5A40);   // refractory lip
        for (int sx = -1; sx <= 1; sx += 2) {
            Prims.box(cx + sx * 7, by + 15, cz - 1.5, cx + sx * 9, by + 18, cz + 1.5, 0x55585C);                 // trunnions
            Prims.box(cx + sx * 9 - (sx > 0 ? 1.2 : 0), by + 15, cz - 0.8, cx + sx * 9 + (sx > 0 ? 0 : 1.2), by + 28, cz + 0.8, 0x2C2E31);   // bail
        }
        Prims.box(cx - 9, by + 27, cz - 0.8, cx + 9, by + 28.5, cz + 0.8, 0x2C2E31);
        if (fill > 0.001) {
            double top = by + 3 + 18 * fill;
            if (frozen) Prims.box(cx - 5.6, top - 0.5, cz - 5.6, cx + 5.6, top, cz + 5.6, 0x606060);
            else {
                Prims.emissive(true);
                float f = (float) (0.85 + 0.15 * Math.sin(t * 0.3 + cx));
                Prims.box(cx - 5.6, top - 0.5, cz - 5.6, cx + 5.6, top, cz + 5.6, Prims.shade(0xFF8A20, f));
                Prims.box(cx - 3, top, cz - 3, cx + 2, top + 0.15, cz + 1, 0x6A5A40);            // slag islands
                light(l);
            }
        } else if (hot) { Prims.emissive(true); Prims.box(cx - 5.6, by + 3, cz - 5.6, cx + 5.6, by + 3.3, cz + 5.6, 0xA04018); light(l); }
    }

    // ---- BOF ------------------------------------------------------------------------------------------------------------
    /** big: the full-size plant, whose model already has the hood, uptake, duct and lance tower (drawn here only for the
     *  compact one); the lance then runs in the tower's guide rails */
    static void bof(TileBof b, long t, int l, boolean big) {
        ControlState c = b.controls();
        double[] e = ease(b, v(c, "tilt", 0) / 10, v(c, "lnc", 1000) / 10);
        double tilt = e[0], lance = e[1];
        boolean blow = c.get("blow") == 1, tapping = c.get("tapping") == 1, bath = c.get("bathu") > 0;
        final double AX = 36;                                              // trunnion axis height, px
        for (double px : new double[]{-8.4, 17.8}) {                       // bearing blocks raising the trunnions above the pedestals
            Prims.box(px, 32, 4.5, px + 6.6, 34.4, 11.5, 0x50545A);
            Prims.box(px + 0.6, 34.4, 5.6, px + 6.0, 38.4, 10.4, 0x5A5E64);
        }
        GlStateManager.pushMatrix();
        GlStateManager.translate(8, AX, 8);
        GlStateManager.rotate((float) tilt, 1, 0, 0);
        // trunnion ring + pins + the bull gear of the tilt drive
        Prims.box(-11.5, -2, -11.5, 11.5, 2, -9.5, 0x50545A); Prims.box(-11.5, -2, 9.5, 11.5, 2, 11.5, 0x50545A);
        Prims.box(-11.5, -2, -11.5, -9.5, 2, 11.5, 0x50545A); Prims.box(9.5, -2, -11.5, 11.5, 2, 11.5, 0x50545A);
        Prims.box(-15, -1.8, -1.8, -11.5, 1.8, 1.8, 0x6A6E72); Prims.box(11.5, -1.8, -1.8, 15.5, 1.8, 1.8, 0x6A6E72);
        Prims.box(15.5, -7, -7, 17, 7, 7, 0x2E3034);
        for (int k = 0; k < 8; k++) { double a = k * Math.PI / 4; Prims.box(15.3, 7 * Math.cos(a) - 0.6, 7 * Math.sin(a) - 0.6, 17.2, 7 * Math.cos(a) + 0.6, 7 * Math.sin(a) + 0.6, 0x55585C); }
        // shell: bottom, barrel with stiffener bands, cone, mouth ring
        Prims.box(-7, -15, -7, 7, -13, 7, 0x3C3E42);
        Prims.box(-9, -13, -9, 9, 4, 9, 0x45484D);
        Prims.box(-9.6, -11, -6, 9.6, 3, 6, 0x45484D); Prims.box(-6, -11, -9.6, 6, 3, 9.6, 0x45484D);
        for (double yy : new double[]{-10, -4, 2}) { Prims.box(-9.8, yy, -6.2, 9.8, yy + 0.8, 6.2, 0x303236); Prims.box(-6.2, yy, -9.8, 6.2, yy + 0.8, 9.8, 0x303236); }
        Prims.box(-7.5, 4, -7.5, 7.5, 8, 7.5, 0x45484D);
        Prims.box(-5.8, 8, -5.8, 5.8, 10.5, 5.8, 0x404347);
        Prims.box(-5.8, 10.5, -5.8, 5.8, 11.2, -4.2, 0x2A2A2A); Prims.box(-5.8, 10.5, 4.2, 5.8, 11.2, 5.8, 0x2A2A2A);
        Prims.box(-5.8, 10.5, -4.2, -4.2, 11.2, 4.2, 0x2A2A2A); Prims.box(4.2, 10.5, -4.2, 5.8, 11.2, 4.2, 0x2A2A2A);
        Prims.box(-1.6, 5, 7.2, 1.6, 7.4, 9.2, 0x2A2A2A);                                     // tap hole, tap (+z) side of the cone
        if (bath || blow) {
            Prims.emissive(true);
            float f = (float) (blow ? 0.8 + 0.2 * Math.sin(t * 1.7) : 0.7);
            Prims.box(-4.2, 10.4, -4.2, 4.2, 10.6, 4.2, Prims.shade(blow ? 0xFFD060 : 0xFF7A20, f));
            light(l);
        }
        GlStateManager.popMatrix();
        // the tap stream: from the tap hole (rotated with the vessel) down into the ladle on the car
        if (tapping) {
            double a = Math.toRadians(tilt);
            double hy = AX + 6.2 * Math.cos(a) - 8.2 * Math.sin(a), hz = 8 + 6.2 * Math.sin(a) + 8.2 * Math.cos(a);
            Prims.emissive(true);
            for (int i = 0; i < 6; i++) {
                double f0 = i / 6.0, f1 = (i + 1) / 6.0;
                double y0 = hy + (22 - hy) * f0, y1 = hy + (22 - hy) * f1, z0 = hz + (24 - hz) * f0 * f0, z1 = hz + (24 - hz) * f1 * f1;
                Prims.box(7.2, Math.min(y0, y1), Math.min(z0, z1) - 0.7, 8.8, Math.max(y0, y1), Math.max(z0, z1) + 0.7, 0xFFA030);
            }
            light(l);
        }
        if (big) {                                                         // full size: the hood, its steelwork and the lance tower
            bofStructure();
            double tip = 28 + lance / 100 * 24;
            Prims.box(7.2, tip, 7.2, 8.8, tip + 38, 8.8, 0x9AA0A6);
            Prims.box(6.6, tip, 6.6, 9.4, tip + 1.2, 9.4, 0x8A6A4A);
            Prims.box(5.5, tip + 30, 6.5, 10.5, tip + 34, 9.5, 0xE8B818);                     // carriage between the guide rails
            Prims.box(7.5, tip + 34, 7.6, 8.5, 92, 8.4, 0x202020);                             // water + oxygen hoses up to the hoist
        } else {
        // off-gas hood + skirt + duct (fixed), the lance through it
        Prims.box(-3, 52, -3, 19, 54, 19, 0x50606A);
        Prims.box(-3, 49, -3, 1, 52, 19, 0x5A6A74); Prims.box(15, 49, -3, 19, 52, 19, 0x5A6A74);
        Prims.box(1, 49, -3, 15, 52, 1, 0x5A6A74); Prims.box(1, 49, 15, 15, 52, 19, 0x5A6A74);
        Prims.box(2, 54, 2, 14, 66, 14, 0x50606A);
        Prims.box(2, 60, 14, 14, 68, 44, 0x50606A);
        for (double dz = 18; dz < 44; dz += 4) Prims.box(1.6, 59.6, dz, 14.4, 68.4, dz + 0.6, 0x3A4650);
        double tip = 28 + lance / 100 * 40;
        Prims.box(7.2, tip, 7.2, 8.8, tip + 46, 8.8, 0x9AA0A6);
        Prims.box(6.6, tip, 6.6, 9.4, tip + 1.2, 9.4, 0x8A6A4A);                             // copper tip
        Prims.box(5.5, tip + 34, 5.5, 10.5, tip + 38, 10.5, 0xE8B818);                        // lance carriage
        Prims.box(7.5, tip + 38, 3, 8.5, tip + 39, 13, 0x202020);                              // water + oxygen hoses
        Prims.box(4.5, 54, 4.5, 5.5, 112, 5.5, 0x707478); Prims.box(10.5, 54, 10.5, 11.5, 112, 11.5, 0x707478);   // lance guide rails
        }
        if (blow) {
            Prims.emissive(true);
            for (int i = 0; i < 4; i++) {
                double h = AX + 12 + i * 2.5 + (t % 4) * 0.5;
                double w = 3.4 - i * 0.6 + Math.sin(t * 0.9 + i) * 0.5;
                Prims.box(8 - w, h, 8 - w, 8 + w, h + 2, 8 + w, Prims.shade(0xFFE090, 1f - i * 0.15f));
            }
            light(l);
        }
        ladle(b.ladle(0), 8, 1.6, 26, l, t);
    }

    /** the full-size converter's fixed superstructure (above the model's 32 px reach, so drawn here): off-gas hood and
     *  skirt just over the mouth, uptake, duct to the downcomer standing on the tilt drive, the hood girders on their
     *  columns, and the lance tower with its guide rails, braces, top platform and hoist */
    static void bofStructure() {
        int hood = 0x50606A, skirt = 0x5A6A74, steel = 0x5A5E64, dark = 0x3A4650;
        Prims.box(-3, 49, 3, 1, 52, 19, skirt); Prims.box(15, 49, 3, 19, 52, 19, skirt);
        Prims.box(1, 49, 3, 15, 52, 5, skirt); Prims.box(1, 49, 15, 15, 52, 19, skirt);
        Prims.box(-3, 52, 3, 19, 54, 19, hood);
        Prims.box(3, 54, 6, 13, 64, 13, hood);                                                // uptake
        Prims.box(13, 58, 6, 26, 64, 13, hood);                                               // duct
        for (double dx = 16; dx < 26; dx += 4) Prims.box(dx, 57.6, 5.6, dx + 0.6, 64.4, 13.4, dark);
        Prims.box(26, 32, 6, 31, 64, 13, hood);                                               // downcomer on the tilt drive
        Prims.box(25.6, 62, 5.6, 31.4, 64.6, 13.4, dark);
        for (double z : new double[]{3.2, 14.6}) {
            Prims.box(-10.2, 54, z, 26, 55.4, z + 1.2, steel);                                // hood girder
            Prims.box(-10.2, 0.6, z, -9.0, 54, z + 1.2, steel);                               // its column
            Prims.box(-10.8, 0.6, z - 0.4, -8.4, 1.0, z + 1.6, 0x3A3E44);
        }
        for (double x : new double[]{2.4, 12.6}) for (double z : new double[]{5.4, 12.6}) Prims.box(x, 64, z, x + 1, 92, z + 1, steel);   // tower posts
        for (double y : new double[]{72, 82}) { Prims.box(2.4, y, 5.4, 13.6, y + 0.6, 6.4, steel); Prims.box(2.4, y, 12.6, 13.6, y + 0.6, 13.6, steel); }
        Prims.box(1.8, 92, 4.8, 14.2, 92.8, 14.2, 0x6A6E72);                                 // top platform
        Prims.box(1.8, 92.8, 4.8, 14.2, 95.4, 5.0, 0xE8B818);                                 // its handrail
        Prims.box(6.0, 54, 7.7, 6.6, 92, 8.3, 0x707478); Prims.box(9.4, 54, 7.7, 10.0, 92, 8.3, 0x707478);   // lance guide rails
        Prims.box(5.4, 92.8, 7.0, 10.6, 94.0, 9.0, 0x2A2E34);                                 // lance hoist
    }

    // ---- ladle furnace -------------------------------------------------------------------------------------------------
    static void lf(TileLadleFurnace f, long t, int l) {
        ControlState c = f.controls();
        double[] e = ease(f, v(c, "roofp", 0) / 100.0, v(c, "elecp", 0) / 100.0);
        double roofY = 44 - e[0] * 14;                                    // up 44, down 30
        ladle(f.ladle(0), 8, 1.5, 8, l, t);
        Prims.box(-2, roofY, -2, 18, roofY + 3, 18, 0x3E5A6E);                                // water-cooled roof
        for (double rx : new double[]{-1.6, 16.4}) Prims.box(rx, 20, 15.0, rx + 1.2, roofY, 16.8, 0x3A4048);   // roof lift columns in the gantry
        Prims.box(1, roofY + 3, 1, 15, roofY + 5, 15, 0x46647A);
        Prims.box(10, roofY + 3, 2, 14, roofY + 7, 6, 0x50545A);                              // alloy chute
        for (int i = 0; i < 3; i++) {
            double ex = 5 + i * 3, bot = roofY - 4 + (1 - e[1]) * 16 - e[1] * 4;
            Prims.box(ex - 0.9, bot, 7.1, ex + 0.9, roofY + 30, 8.9, 0x2A2A2C);
            Prims.box(ex - 1.4, roofY + 18, 6.6, ex + 1.4, roofY + 21, 9.4, 0xB07830);       // clamp
            Prims.box(ex - 0.4, roofY + 21, 7.6, ex + 0.4, roofY + 26, 18, 0x8A6A3A);        // bus tube
            Prims.box(ex - 0.9, 20, 16.2, ex + 0.9, roofY + 26.5, 17.8, 0x3A4048);         // the electrode arm's mast: rides up and down in the gantry
            if (c.get("arc") == 1) {
                Prims.emissive(true);
                float fl = (float) (0.7 + 0.3 * Math.sin(t * 2.3 + i * 2));
                Prims.box(ex - 1.2, bot - 1.2, 6.8, ex + 1.2, bot, 9.2, Prims.shade(0xE0F0FF, fl));
                light(l);
            }
        }
        if (c.get("ar") == 1 && c.get("lft") > 0) {                                          // argon boil
            Prims.emissive(true);
            double top = 1.5 + 3 + 18 * Math.min(1, c.get("lft") / 10.0 / Heat.CAP_UNITS);
            Prims.box(6.5 + Math.sin(t * 0.7), top, 8.5, 9 + Math.sin(t * 0.7), top + 0.6 + 0.4 * Math.sin(t), 11, 0xFFC060);
            light(l);
        }
    }

    // ---- ladle crane (block units, crane-local frame) ----------------------------------------------------------------
    static void crane(TileLadleCrane cr, int l, float pt) {
        ControlState c = cr.controls();
        double[] e = ease(cr, v(c, "px", 0) / 100.0, v(c, "pz", 200) / 100.0, v(c, "hy", 900) / 100.0, v(c, "sx", 0) / 1000.0, v(c, "sz", 0) / 1000.0);
        double bx = e[0], tz = e[1], hy = e[2], sx = e[3], sz = e[4];
        int span = Math.max(12, c.get("span")), width = Math.max(6, c.get("width"));
        double H = TileLadleCrane.BRIDGE_H;
        GlStateManager.translate(0.5, 0, 0.5);
        int beam = 0xD8A814, dark = 0x3A3C40;
        // runway girders + columns
        for (double rz : new double[]{0.2, width + 0.8}) {
            Prims.box(-1, H - 0.7, rz - 0.25, span + 1, H - 0.1, rz + 0.25, 0x5A5E64);
            Prims.box(-1, H - 0.1, rz - 0.05, span + 1, H, rz + 0.05, 0x9A9EA4);                // crane rail
            for (double cx = -1; cx <= span + 1; cx += 8) Prims.box(cx - 0.2, 0, rz - 0.2, cx + 0.2, H - 0.7, rz + 0.2, 0x4A4E54);
        }
        // conductor bar along the front runway
        Prims.box(-1, H - 1.0, 0.0, span + 1, H - 0.95, 0.05, 0xC02020);
        // bridge: two box girders + end carriages
        for (double gx : new double[]{bx - 0.55, bx + 0.35}) Prims.box(gx, H + 0.1, 0, gx + 0.2, H + 1.0, width + 1, beam);
        for (double ez : new double[]{0.2, width + 0.8}) {
            Prims.box(bx - 0.9, H, ez - 0.35, bx + 0.9, H + 0.6, ez + 0.35, beam);
            for (double wx : new double[]{bx - 0.6, bx + 0.6}) Prims.box(wx - 0.15, H - 0.05, ez - 0.12, wx + 0.15, H + 0.25, ez + 0.12, dark);
        }
        Prims.box(bx - 0.6, H + 1.0, 0.4, bx + 0.6, H + 1.08, width + 0.6, 0x404448);       // walkway
        // trolley + hoist
        Prims.box(bx - 0.7, H + 1.0, tz - 0.7, bx + 0.7, H + 1.7, tz + 0.7, beam);
        Prims.box(bx - 0.45, H + 1.15, tz - 0.3, bx + 0.45, H + 1.55, tz + 0.3, dark);         // drum
        Prims.box(bx + 0.4, H + 1.1, tz + 0.35, bx + 0.7, H + 1.5, tz + 0.65, 0x2050B0);      // hoist motor
        // ropes to the hook (pendulum)
        double L = Math.max(1, H - hy), hx = bx + L * Math.sin(sx), hz = tz + L * Math.sin(sz);
        for (double ox : new double[]{-0.25, 0.25}) rope(bx + ox, H + 1.0, tz, hx + ox, hy + 0.35, hz, 0x9A9A9A);
        Prims.box(hx - 0.35, hy, hz - 0.3, hx + 0.35, hy + 0.45, hz + 0.3, beam);             // hook block
        Prims.box(hx - 0.1, hy - 0.15, hz - 0.1, hx + 0.1, hy, hz + 0.1, dark);
        if (c.get("ld") > 0) {
            GlStateManager.pushMatrix();
            GlStateManager.translate(hx, hy - TileLadleCrane.LADLE_H, hz);
            GlStateManager.rotate((float) -Math.toDegrees(sx), 0, 0, 1);
            GlStateManager.rotate((float) Math.toDegrees(sz), 1, 0, 0);
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            ladle(cr.load, 0, 0, 0, l, cr.getWorld().getTotalWorldTime());
            GlStateManager.popMatrix();
        }
        // a warning beacon on the bridge, lit while moving
        if (c.get("ltm") == 1 || c.get("ctm") == 1 || c.get("hsm") == 1) {
            Prims.emissive(true);
            if (cr.getWorld().getTotalWorldTime() / 6 % 2 == 0) Prims.box(bx - 0.1, H + 1.7, 0.3, bx + 0.1, H + 1.95, 0.5, 0xFFA000);
            light(l);
        }
    }

    /** a rope between two points as short boxes */
    static void rope(double x0, double y0, double z0, double x1, double y1, double z1, int col) {
        int n = 18;
        for (int i = 0; i < n; i++) {
            double a = (double) i / n, b = (double) (i + 1) / n;
            double xa = x0 + (x1 - x0) * a, ya = y0 + (y1 - y0) * a, za = z0 + (z1 - z0) * a, xb = x0 + (x1 - x0) * b, yb = y0 + (y1 - y0) * b, zb = z0 + (z1 - z0) * b;
            Prims.box(Math.min(xa, xb) - 0.03, Math.min(ya, yb), Math.min(za, zb) - 0.03, Math.max(xa, xb) + 0.03, Math.max(ya, yb), Math.max(za, zb) + 0.03, col);
        }
    }

    // ---- caster --------------------------------------------------------------------------------------------------------
    static void caster(TileCaster c, long t, int l) {
        ControlState s = c.controls();
        double[] e = ease(c, v(s, "tur", 0) / 10);
        double tur = e[0];
        // turret column, arms + the ladles on them
        Prims.box(5, 0, 27, 11, 18, 33, 0x45484D);
        GlStateManager.pushMatrix();
        GlStateManager.translate(8, 18, 30);
        GlStateManager.rotate((float) -tur, 0, 1, 0);
        Prims.box(-2.5, 0, -22, 2.5, 2.5, 22, 0xD8A814);
        Prims.box(-4, 2.5, -4, 4, 4, 4, 0x303236);
        GlStateManager.popMatrix();
        for (int i = 0; i < 2; i++) {
            double a = Math.toRadians(tur + 180 * i);
            ladle(c.ladle(i), 8 + 18 * Math.sin(a), 20, 30 - 18 * Math.cos(a), l, t);
        }
        boolean cast = s.get("castng") == 1, billet = s.get("bil") == 1;
        double tund = s.get("tundu") / 10.0;
        if (tund > 0) {                                                    // steel in the tundish
            Prims.emissive(true);
            Prims.box(1.5, 15.5 + Math.min(2, tund / 3.5), 4.5, 14.5, 15.8 + Math.min(2, tund / 3.5), 11.5, 0xFF8A20);
            light(l);
        }
        if (s.get("gate") == 1 && Math.abs(Math.cos(Math.toRadians(tur)) - 1) < 0.05 || s.get("gate") == 1 && Math.abs(Math.cos(Math.toRadians(tur + 180)) - 1) < 0.05) {
            Prims.emissive(true); Prims.box(7.3, 17, 11.3, 8.7, 20, 12.7, 0xFFA030); light(l);   // ladle shroud stream
        }
        if (!cast) return;
        // the strand: down out of the mould, bending onto the run-out toward +x
        double osc = Math.sin(t * 0.9) * 0.4;
        Prims.emissive(true);
        int n = billet ? 4 : 1;
        for (int k = 0; k < n; k++) {
            double z0 = billet ? 5 + k * 2.2 : 5, z1 = billet ? z0 + 1.2 : 11;
            Prims.box(7, 3 + osc, z0, 9, 12 + osc, z1, 0xFF9A40);                              // vertical in the mould / zone 1
            Prims.box(9, 2, z0, 26, 3.2, z1, 0xFF6A20);                                         // bent onto the run-out
            Prims.box(26, 2, z0, 44, 3.2, z1, 0xC04018);
        }
        light(l);
        double len = s.get("strand") / 10.0, cutL = 9;
        double tx = 26 + Math.min(18, len / Math.max(1, cutL) * 18);
        Prims.box(tx - 1.5, 3.2, 3, tx + 1.5, 7, 13, 0xE8B818);                               // torch car
        if (len > 8) { Prims.emissive(true); Prims.box(tx - 0.3, 3, 4, tx + 0.3, 3.4, 12, 0xFFFFFF); light(l); }
    }

    /** the full-size caster's run-out past the model's 32 px reach: table, rollers, torch-car rails, end stop and the
     *  billet transfer bed, under the live strand and torch car (which run out to x 44) */
    static void runOut() {
        Prims.box(31.6, 0.6, 1.6, 44, 1.8, 14.4, 0x3A3E44);
        for (double x = 32; x < 44; x += 2) Prims.box(x, 1.4, 2, x + 1, 2.2, 14, 0x8A8E92);
        Prims.box(31.6, 3.6, 1.8, 44, 4, 2.4, 0x5A5E64); Prims.box(31.6, 3.6, 13.6, 44, 4, 14.2, 0x5A5E64);
        for (double x = 33; x < 44; x += 5) { Prims.box(x, 0.6, 1.8, x + 0.6, 3.6, 2.4, 0x5A5E64); Prims.box(x, 0.6, 13.6, x + 0.6, 3.6, 14.2, 0x5A5E64); }
        Prims.box(44, 0.6, 2, 45.2, 5, 14, 0xC02020);                                         // end stop
        Prims.box(36, 0.6, 14.4, 44, 2.4, 22, 0x3A3E44);                                      // billet transfer bed
        for (double x = 37; x < 44; x += 3) Prims.box(x, 2.4, 14.4, x + 0.6, 2.8, 22, 0x5A5E64);
    }

    // ---- hot strip mill ------------------------------------------------------------------------------------------------
    static void mill(TileStripMill m, long t, int l) {
        ControlState s = m.controls();
        int ph = s.get("mph"), pt = s.get("mpt");
        if (s.get("furn") == 1) { Prims.emissive(true); for (double fx = -14; fx < -3; fx += 2.4) Prims.box(fx, 3, 6.9, fx + 1.4, 3.6, 7.05, 0xFF8A30); light(l); }
        if (ph == 0) return;
        Prims.emissive(true);
        if (ph == 1) {                                                   // slab rocking through R1
            double x = 2 + Math.sin(pt * 1.3 + t * 0.15) * 3;
            Prims.box(x - 5, 6, 8, x + 5, 8, 13, 0xFF7A28);
        } else if (ph == 2) {                                            // strip threading F1..F6 to the coiler
            double head = Math.min(30, 6 + (pt + t % 20 / 20.0) * 7);
            Prims.box(-1, 6.6, 8.5, head, 7.0, 12.5, 0xFF8A30);
        } else if (s.get("shr") == 0) {                                 // coiling
            Prims.box(6, 6.6, 8.5, 26, 6.9, 12.5, 0xD05020);
            double r = 1.5 + Math.min(3.5, pt * 0.9);
            Prims.box(29 - r, 7 - r, 8.5, 29 + r, 7 + r, 12.5, 0xC04018);
        } else {                                                         // shearing into plates
            Prims.box(14, 6.6, 8.5, 26, 6.9, 12.5, 0xA04018);
            if (t % 10 < 3) Prims.box(26.5, 6, 8, 27, 9, 13, 0xFFFFFF);
        }
        light(l);
    }

    @Override public boolean isGlobalRenderer(S8Tile te) { return true; }
}
