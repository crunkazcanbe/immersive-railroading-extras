package com.dogpound.railmap.big.client;

import com.dogpound.railmap.RailMapConfig;
import com.dogpound.railmap.big.BigSpec;
import com.dogpound.railmap.wire.IWiredGear;
import com.dogpound.railmap.wire.Terminal;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;

import java.util.Random;

/**
 * The full-size machines' effects (requested feature):
 * <ul>
 *   <li><b>breakdown</b>: a surge flash, then while the burnt part is in: electric arcs crackling off it, a red-hot glow
 *   on it, spark bursts, a thick smoke plume, small flames on a burnt winding / heater, scorch marks that stay until a
 *   new part is fitted (the screen glitch is Terminal.glitch);</li>
 *   <li><b>assembly</b>: the machine rises out of the ground behind a bright welding line with sparks and steam, then
 *   powers on with a puff and the breaker clunk (client config bigAssemblyFx);</li>
 *   <li><b>running</b>: a slight vibration of the body and heat haze over glowing parts.</li>
 * </ul>
 * Everything is drawn in BigRenderer's frames; nothing is sent from the server beyond the machine's Terminal.
 */
final class BigFx {
    private BigFx() {}

    static final int BUILD = 70, POWER_ON = 90;

    static Terminal term(TileEntity t) {
        if (t instanceof IWiredGear g) return g.term();
        return t instanceof com.dogpound.railmap.factory.machine.TileMachine m && m.bigExpanded() ? m.bigTerm() : null;
    }

    /** the failed part's spot (real px): the spec's "hot" point (its drive motor), else its first moving part, else its middle */
    static double[] hotSpot(BigSpec sp) {
        if (sp.hot != null) return sp.real(sp.hot);
        if (!sp.parts.isEmpty()) return sp.real(sp.parts.get(0).pivot);
        return new double[]{(sp.foot[0] + sp.foot[3]) / 2, Math.min(40, (sp.foot[4] - sp.foot[1]) * 0.4), (sp.foot[2] + sp.foot[5]) / 2};
    }

    /** ticks since it was built (large = long ago / unknown) */
    static double builtAge(Terminal tm, double time) { return tm == null || tm.builtAt <= 0 ? 1e9 : time - tm.builtAt; }

    /** before the body is drawn (dio frame): the assembly's clip plane; returns true if it must be switched off after */
    static boolean beginBody(TileEntity t, BigSpec sp, double time) {
        Terminal tm = term(t);
        double age = builtAge(tm, time);
        if (!RailMapConfig.bigAssemblyFx || age < 0 || age >= BUILD) return false;
        double top = (sp.foot[4] - sp.t[1]) / sp.k + sp.a[1] + 1;            // the model's top in dio px
        double level = top * ease(age / BUILD);
        java.nio.DoubleBuffer eq = org.lwjgl.BufferUtils.createDoubleBuffer(4);
        eq.put(new double[]{0, -1, 0, level}).flip();                         // keep y <= level
        GL11.glClipPlane(GL11.GL_CLIP_PLANE0, eq);
        GL11.glEnable(GL11.GL_CLIP_PLANE0);
        return true;
    }

    static void endBody() { GL11.glDisable(GL11.GL_CLIP_PLANE0); }

    private static double ease(double x) { x = Math.max(0, Math.min(1, x)); return x * x * (3 - 2 * x); }

    /** the running vibration (real px), applied before the body */
    /** a moving part's running vibration (model px): sub-pixel by default, never on the machine's structure */
    static void shake(boolean running, double time) {
        int lvl = RailMapConfig.bigRunningVibration;
        if (!running || !RailMapConfig.bigMachineFx || lvl <= 0) return;
        double a = lvl == 1 ? 0.01 : 0.05;
        GlStateManager.translate(Math.sin(time * 2.7) * a, Math.abs(Math.sin(time * 3.9)) * a * 0.6, Math.cos(time * 3.1) * a);
    }

    /** the effects drawn in the real px frame, after the machine */
    static void render(TileEntity t, BigSpec sp, double time) {
        Terminal tm = term(t);
        if (tm == null) return;
        double age = builtAge(tm, time);
        boolean build = RailMapConfig.bigAssemblyFx && age >= 0 && age < BUILD;
        boolean fail = RailMapConfig.bigMachineFx && tm.fail != null;
        if (!build && !fail) return;
        GlStateManager.pushMatrix();
        GlStateManager.disableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.enableBlend();
        GlStateManager.depthMask(false);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
        if (build) weldLine(sp, age);
        if (fail) failure(tm, sp, time);
        GlStateManager.depthMask(true);
        GlStateManager.disableBlend();
        GlStateManager.enableTexture2D();
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.popMatrix();
    }

    /** a bright welding seam sweeping up the machine while it is built */
    private static void weldLine(BigSpec sp, double age) {
        double y = sp.t[1] + (sp.foot[4] - sp.t[1] + sp.k) * ease(age / BUILD);
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        float flick = 0.75f + 0.25f * (float) Math.sin(age * 5.1);
        box(sp.foot[0] - 1, y - 0.5, sp.foot[2] - 1, sp.foot[3] + 1, y + 0.5, sp.foot[5] + 1, 1f, 0.85f, 0.55f, 0.55f * flick);
        box(sp.foot[0] - 2, y - 2.5, sp.foot[2] - 2, sp.foot[3] + 2, y + 2.5, sp.foot[5] + 2, 1f, 0.55f, 0.2f, 0.12f * flick);
    }

    private static void failure(Terminal tm, BigSpec sp, double time) {
        double[] h = hotSpot(sp);
        double age = time - tm.failAt;
        long seed = (long) h[0] * 31 + (long) h[2];
        // scorch marks: soot on and round the burnt part, there until a new part is fitted
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        Random r = new Random(seed);
        for (int i = 0; i < 5; i++) {
            double sx = 4 + r.nextDouble() * 8, sy = 3 + r.nextDouble() * 6, ox = (r.nextDouble() - 0.5) * 12, oz = (r.nextDouble() - 0.5) * 12, oy = (r.nextDouble() - 0.3) * 6;
            box(h[0] + ox - sx / 2, h[1] + oy - sy / 2, h[2] + oz - sx / 2, h[0] + ox + sx / 2, h[1] + oy + sy / 2, h[2] + oz + sx / 2, 0.08f, 0.06f, 0.05f, 0.42f);
        }
        if (tm.failOut) return;                                               // the burnt part is out: only the soot is left
        GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        // the surge: a white flash that blows out and fades in half a second
        if (age >= 0 && age < 24) {
            float a = (float) (1 - age / 24);
            double s = 8 + age * 3;
            box(h[0] - s, h[1] - s, h[2] - s, h[0] + s, h[1] + s, h[2] + s, 1f, 0.95f, 0.85f, 0.55f * a);
        }
        // red-hot: the burnt part glows, pulsing as it cools
        boolean hot = tm.fail != Terminal.Fail.BELT;
        if (hot) {
            float cool = (float) Math.max(0.25, 1 - Math.max(0, age) / 2400.0);
            float pulse = (0.65f + 0.35f * (float) Math.sin(time * 0.35)) * cool;
            box(h[0] - 7, h[1] - 6, h[2] - 7, h[0] + 7, h[1] + 7, h[2] + 7, 1f, 0.28f, 0.05f, 0.45f * pulse);
            box(h[0] - 10, h[1] - 8, h[2] - 10, h[0] + 10, h[1] + 10, h[2] + 10, 1f, 0.35f, 0.08f, 0.16f * pulse);
        }
        // electric arcs: jagged blue-white bolts crackling off the part, a new shape every other tick
        boolean electrical = tm.fail == Terminal.Fail.WINDING || tm.fail == Terminal.Fail.CONTACTOR || tm.fail == Terminal.Fail.PCB || tm.fail == Terminal.Fail.HEATER;
        long tick = (long) (time / 2);
        Random ar = new Random(tick * 7919 + seed);
        if (electrical && (age < 200 || ar.nextInt(4) == 0)) {
            GL11.glLineWidth(4f);
            int bolts = 1 + ar.nextInt(3);
            for (int b = 0; b < bolts; b++) {
                double ex = h[0] + (ar.nextDouble() - 0.5) * 40, ey = h[1] + 6 + ar.nextDouble() * 20, ez = h[2] + (ar.nextDouble() - 0.5) * 40;
                bolt(ar, h[0], h[1], h[2], ex, ey, ez, 0.75f, 0.85f, 1f, 0.95f);
                GL11.glLineWidth(10f);
                bolt(new Random(tick * 31 + b), h[0], h[1], h[2], ex, ey, ez, 0.35f, 0.5f, 1f, 0.25f);
                GL11.glLineWidth(4f);
            }
            GL11.glLineWidth(1f);
        }
    }

    private static void bolt(Random r, double x0, double y0, double z0, double x1, double y1, double z1, float cr, float cg, float cb, float ca) {
        Tessellator tes = Tessellator.getInstance();
        BufferBuilder bb = tes.getBuffer();
        bb.begin(GL11.GL_LINE_STRIP, DefaultVertexFormats.POSITION_COLOR);
        int n = 7;
        for (int i = 0; i <= n; i++) {
            double f = i / (double) n, j = (i == 0 || i == n) ? 0 : 2.2;
            bb.pos(x0 + (x1 - x0) * f + (r.nextDouble() - 0.5) * j, y0 + (y1 - y0) * f + (r.nextDouble() - 0.5) * j, z0 + (z1 - z0) * f + (r.nextDouble() - 0.5) * j)
                    .color(cr, cg, cb, ca).endVertex();
        }
        tes.draw();
    }

    private static void box(double x0, double y0, double z0, double x1, double y1, double z1, float r, float g, float b, float a) {
        Tessellator tes = Tessellator.getInstance();
        BufferBuilder bb = tes.getBuffer();
        bb.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        double[][] f = {
                {x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0}, {x0, y0, z1, x0, y1, z1, x1, y1, z1, x1, y0, z1},
                {x0, y0, z0, x0, y1, z0, x0, y1, z1, x0, y0, z1}, {x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0},
                {x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1}, {x0, y0, z0, x0, y0, z1, x1, y0, z1, x1, y0, z0}};
        for (double[] q : f) for (int i = 0; i < 12; i += 3) bb.pos(q[i], q[i + 1], q[i + 2]).color(r, g, b, a).endVertex();
        tes.draw();
    }

    // ---- particles + sounds (client tick, every other tick) ----------------------------------------------------------
    static void tick(World w, Random rnd, TileEntity t, BigSpec sp, EnumFacing f, boolean running) {
        Terminal tm = term(t);
        if (tm == null) return;
        double time = w.getTotalWorldTime(), age = builtAge(tm, time);
        if (RailMapConfig.bigAssemblyFx && age >= 0 && age < POWER_ON) assembly(w, rnd, t, sp, f, age);
        if (!RailMapConfig.bigMachineFx) return;
        if (tm.fail != null) failing(w, rnd, t, sp, f, tm, time - tm.failAt);
        if (running) for (BigSpec.Part p : sp.parts)                          // heat haze over anything glowing hot
            if (p.kind.equals("glow") && rnd.nextInt(3) == 0) {
                double[] r = sp.real(p.pivot);
                Vec3d at = BigSpec.world(t.getPos(), f, new double[]{r[0] + (rnd.nextDouble() - 0.5) * 10, r[1] + 6, r[2] + (rnd.nextDouble() - 0.5) * 10});
                w.spawnParticle(EnumParticleTypes.SMOKE_NORMAL, at.x, at.y, at.z, 0, 0.015, 0);
            }
    }

    private static void assembly(World w, Random rnd, TileEntity t, BigSpec sp, EnumFacing f, double age) {
        if (age < BUILD) {
            double y = sp.t[1] + (sp.foot[4] - sp.t[1]) * ease(age / BUILD);
            for (int i = 0; i < 4; i++) {
                double[] p = {sp.foot[0] + rnd.nextDouble() * (sp.foot[3] - sp.foot[0]), y, sp.foot[2] + rnd.nextDouble() * (sp.foot[5] - sp.foot[2])};
                Vec3d at = BigSpec.world(t.getPos(), f, p);
                w.spawnParticle(EnumParticleTypes.FIREWORKS_SPARK, at.x, at.y, at.z, (rnd.nextDouble() - 0.5) * 0.15, 0.05 + rnd.nextDouble() * 0.1, (rnd.nextDouble() - 0.5) * 0.15);
            }
            if (rnd.nextInt(3) == 0) {
                double[] p = {sp.foot[0] + rnd.nextDouble() * (sp.foot[3] - sp.foot[0]), sp.t[1] + 2, sp.foot[2] + rnd.nextDouble() * (sp.foot[5] - sp.foot[2])};
                Vec3d at = BigSpec.world(t.getPos(), f, p);
                w.spawnParticle(EnumParticleTypes.CLOUD, at.x, at.y, at.z, 0, 0.03, 0);
            }
            if ((long) age % 10 == 0) w.playSound(t.getPos().getX() + 0.5, t.getPos().getY() + 1, t.getPos().getZ() + 0.5, com.dogpound.railmap.ModSounds.ARC_BUZZ, SoundCategory.BLOCKS, 0.35f, 1.6f, false);
        } else if (age < BUILD + 2) {                                          // power on: a breath of steam all along it and the clunk
            for (int i = 0; i < 24; i++) {
                double[] p = {sp.foot[0] + rnd.nextDouble() * (sp.foot[3] - sp.foot[0]), sp.t[1] + 4 + rnd.nextDouble() * 20, sp.foot[2] + rnd.nextDouble() * (sp.foot[5] - sp.foot[2])};
                Vec3d at = BigSpec.world(t.getPos(), f, p);
                w.spawnParticle(EnumParticleTypes.CLOUD, at.x, at.y, at.z, 0, 0.02, 0);
            }
            w.playSound(t.getPos().getX() + 0.5, t.getPos().getY() + 1, t.getPos().getZ() + 0.5, com.dogpound.railmap.ModSounds.BREAKER_CLOSE, SoundCategory.BLOCKS, 1f, 0.9f, false);
        }
    }

    private static void failing(World w, Random rnd, TileEntity t, BigSpec sp, EnumFacing f, Terminal tm, double age) {
        Vec3d at = BigSpec.world(t.getPos(), f, hotSpot(sp));
        if (tm.failOut) {                                                     // the part is out: a last wisp now and then
            if (rnd.nextInt(6) == 0) w.spawnParticle(EnumParticleTypes.SMOKE_NORMAL, at.x, at.y + 0.3, at.z, 0, 0.03, 0);
            return;
        }
        double heavy = Math.max(0.3, 1 - age / 3000.0);
        for (int i = 0; i < 1 + (int) (2 * heavy); i++)                      // the plume: thick, dark, rising and spreading
            w.spawnParticle(EnumParticleTypes.SMOKE_LARGE, at.x + (rnd.nextDouble() - 0.5) * 0.8, at.y + 0.3, at.z + (rnd.nextDouble() - 0.5) * 0.8,
                    (rnd.nextDouble() - 0.5) * 0.03, 0.06 + rnd.nextDouble() * 0.05, (rnd.nextDouble() - 0.5) * 0.03);
        if ((tm.fail == Terminal.Fail.WINDING || tm.fail == Terminal.Fail.HEATER) && age < 1200 && rnd.nextInt(2) == 0)
            w.spawnParticle(EnumParticleTypes.FLAME, at.x + (rnd.nextDouble() - 0.5) * 0.5, at.y + rnd.nextDouble() * 0.3, at.z + (rnd.nextDouble() - 0.5) * 0.5, 0, 0.01, 0);
        boolean burst = age < 40 || rnd.nextInt(Math.max(4, (int) (age / 60))) == 0;
        if (burst && tm.fail != Terminal.Fail.BELT) {                         // spark bursts and molten drips
            for (int i = 0; i < (age < 20 ? 24 : 10); i++)
                w.spawnParticle(EnumParticleTypes.FIREWORKS_SPARK, at.x, at.y, at.z, (rnd.nextDouble() - 0.5) * 0.35, rnd.nextDouble() * 0.3, (rnd.nextDouble() - 0.5) * 0.35);
            if (rnd.nextInt(3) == 0) w.spawnParticle(EnumParticleTypes.LAVA, at.x, at.y, at.z, 0, 0, 0);
            w.playSound(at.x, at.y, at.z, com.dogpound.railmap.ModSounds.ARC_BUZZ, SoundCategory.BLOCKS, 0.6f, 0.8f + rnd.nextFloat() * 0.5f, false);
        }
    }
}
