package com.dogpound.railmap.fac11.client;

import com.dogpound.railmap.fac11.TileTwinWall;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.*;

/**
 * The twin wall's picture: a dark screen WxH blocks over the wall, and in front of it the plant as a tilted 3D relief -
 * the real blocks as voxels (rebuilt every few seconds into a display list), machines tinted by state with a beacon,
 * fire flickering, AGVs and people moving (drawn every frame).
 */
public class TwinWallRenderer extends TileEntitySpecialRenderer<TileTwinWall> {
    static final double TILT = Math.toRadians(58), HSCALE = 0.8;
    static final int YDOWN = 6, YUP = 22;
    /** the screen plane (from the block centre along the facing: the wall behind) and its bottom edge (above the desk block) */
    public static final double FACE = -0.5 + 0.07, V0 = 0.5;

    /** the map plant-relative block coords (dx, dy, dz from the centre) -> block-local coords of the wall's block */
    public static double[] matrix(TileTwinWall te) {
        EnumFacing f = te.controlFacing(), r = f.rotateYCCW();
        int[] sz = te.size();
        int w = sz[0], h = sz[1], rg = te.range();
        double sin = Math.sin(TILT), cos = Math.cos(TILT);
        int rz = rz(te);
        double s = 0.94 * Math.min(w / (2.0 * rg + 1), h / ((2.0 * rz + 1) * sin + YUP * HSCALE * cos));
        int[][] A = {{1, 0, 0}, {0, 0, 1}, {-1, 0, 0}, {0, 0, -1}}, C = {{0, 0, -1}, {1, 0, 0}, {0, 0, 1}, {-1, 0, 0}};
        int[] a = A[te.rot & 3], c = C[te.rot & 3];
        double[] F = {f.getXOffset(), 0, f.getZOffset()}, R = {r.getXOffset(), 0, r.getZOffset()}, Y = {0, 1, 0};
        double vMid = V0 + 0.03 * h + rz * s * sin + YDOWN * HSCALE * s * cos;
        double[] m = new double[12];                     // columns ex, ey, ez, origin
        for (int k = 0; k < 3; k++) {
            // unit dx (k = 0), dz (k = 2): along a and c; dy (k = 1): height
            double ak = k == 1 ? 0 : a[k], ck = k == 1 ? 0 : c[k], bk = k == 1 ? HSCALE : 0;
            for (int i = 0; i < 3; i++)
                m[k * 3 + i] = R[i] * ak * s + Y[i] * (ck * s * sin + bk * s * cos) + F[i] * (-ck * s * cos + bk * s * sin);
        }
        double su = (w - 1) / 2.0;
        for (int i = 0; i < 3; i++) m[9 + i] = 0.5 + F[i] * (FACE + 0.03 + rz * s * cos) + R[i] * su + Y[i] * vMid;
        return m;
    }

    /** the depth half-range: the region is as deep as fits the screen's shape (a wide wall shows a wide strip) */
    public static int rz(TileTwinWall te) {
        int[] sz = te.size();
        double sin = Math.sin(TILT), cos = Math.cos(TILT), sw = 0.94 * sz[0] / (2.0 * te.range() + 1);
        return Math.max(5, Math.min(te.range(), (int) (((0.94 * sz[1] / sw) - YUP * HSCALE * cos) / sin - 1) / 2));
    }

    public static Vec3d apply(double[] m, double x, double y, double z) {
        return new Vec3d(m[0] * x + m[3] * y + m[6] * z + m[9], m[1] * x + m[4] * y + m[7] * z + m[10], m[2] * x + m[5] * y + m[8] * z + m[11]);
    }

    // ---- cached voxels per wall ------------------------------------------------------------------------------------
    static final class Cache { int list = -1; long builtAt; String key = ""; final List<int[]> fire = new ArrayList<>(); }
    static final Map<BlockPos, Cache> CACHE = new HashMap<>();

    @Override
    public void render(TileTwinWall te, double x, double y, double z, float pt, int destroyStage, float alpha) {
        EnumFacing f = te.controlFacing(), r = f.rotateYCCW();
        int[] sz = te.size();
        boolean on = te.lit();
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, z);
        GlStateManager.disableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        // the screen and its bezel
        Tessellator tes = Tessellator.getInstance();
        BufferBuilder b = tes.getBuffer();
        b.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        double fo = FACE + 0.004, a = V0, top = V0 + sz[1];
        panel(b, f, r, -0.5, a, sz[0] - 0.5, top, fo, on ? 0x0a1418 : 0x050607);
        double t = 0.06;
        panel(b, f, r, -0.5, a, sz[0] - 0.5, a + t, fo + 0.01, 0x2a2e34);
        panel(b, f, r, -0.5, top - t, sz[0] - 0.5, top, fo + 0.01, 0x2a2e34);
        panel(b, f, r, -0.5, a, -0.5 + t, top, fo + 0.01, 0x2a2e34);
        panel(b, f, r, sz[0] - 0.5 - t, a, sz[0] - 0.5, top, fo + 0.01, 0x2a2e34);
        if (on) panel(b, f, r, sz[0] - 0.5 - 0.3, a + 0.015, sz[0] - 0.5 - 0.2, a + 0.045, fo + 0.012, 0x30e060);
        tes.draw();
        if (on) {
            double[] m = matrix(te);
            Cache c = CACHE.computeIfAbsent(te.getPos(), k -> new Cache());
            World w = te.getWorld();
            String key = te.centrePos().toLong() + "|" + te.range() + "|" + te.size()[0] + "x" + te.size()[1] + "|" + te.twin.toString().hashCode();
            long now = w.getTotalWorldTime();
            if (c.list < 0 || !key.equals(c.key) || now - c.builtAt > (te.range() >= 32 ? 120 : 60)) build(te, c, key, now);
            GlStateManager.pushMatrix();
            FloatBuffer fb = GLAllocation.createDirectFloatBuffer(16);
            fb.put(new float[]{(float) m[0], (float) m[1], (float) m[2], 0, (float) m[3], (float) m[4], (float) m[5], 0, (float) m[6], (float) m[7], (float) m[8], 0, (float) m[9], (float) m[10], (float) m[11], 1});
            fb.flip();
            GlStateManager.multMatrix(fb);
            GlStateManager.callList(c.list);
            overlays(te, c, now, pt);
            GlStateManager.popMatrix();
        }
        GlStateManager.enableCull();
        GlStateManager.enableLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.popMatrix();
    }

    /** a flat quad on the wall's front plane: u right, v up from the block centre */
    static void panel(BufferBuilder b, EnumFacing f, EnumFacing r, double u0, double v0, double u1, double v1, double out, int rgb) {
        double[][] p = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
        int R = rgb >> 16 & 255, G = rgb >> 8 & 255, B = rgb & 255;
        for (double[] q : p)
            b.pos(0.5 + f.getXOffset() * out + r.getXOffset() * q[0], 0.5 + q[1], 0.5 + f.getZOffset() * out + r.getZOffset() * q[0]).color(R, G, B, 255).endVertex();
    }

    void build(TileTwinWall te, Cache c, String key, long now) {
        if (c.list < 0) c.list = GLAllocation.generateDisplayLists(1);
        c.key = key; c.builtAt = now; c.fire.clear();
        World w = te.getWorld();
        BlockPos cp = te.centrePos();
        int rg = te.range();
        List<int[]> boxes = new ArrayList<>();
        List<Integer> cols = new ArrayList<>();
        for (int i = 0; i < te.twin.tagCount(); i++) { NBTTagCompound t = te.twin.getCompoundTagAt(i); boxes.add(t.getIntArray("b")); cols.add(t.getInteger("c")); }
        GlStateManager.glNewList(c.list, GL11.GL_COMPILE);
        Tessellator tes = Tessellator.getInstance();
        BufferBuilder b = tes.getBuffer();
        b.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        // the floor plate under the plant
        box(b, -rg, -YDOWN - 0.3, -rz(te), rg + 1, -YDOWN, rz(te) + 1, 0x1a2a30, 0x3f);
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        int rzz = rz(te);
        for (int dx = -rg; dx <= rg; dx++)
            for (int dz = -rzz; dz <= rzz; dz++)
                for (int dy = -YDOWN; dy <= YUP; dy++) {
                    q.setPos(cp.getX() + dx, cp.getY() + dy, cp.getZ() + dz);
                    if (!w.isBlockLoaded(q)) continue;
                    IBlockState s = w.getBlockState(q);
                    Material mat = s.getMaterial();
                    if (mat == Material.AIR) continue;
                    if (mat == Material.FIRE) { c.fire.add(new int[]{dx, dy, dz}); continue; }
                    if (mat == Material.GLASS || mat == Material.PLANTS || mat == Material.VINE || mat == Material.SNOW || s.getBlock() == Blocks.TALLGRASS) continue;
                    int mask = 0;
                    for (EnumFacing e : EnumFacing.values()) {
                        int ny = dy + e.getYOffset();
                        if (ny < -YDOWN) continue;
                        BlockPos n = q.offset(e);
                        IBlockState ns = w.getBlockState(n);
                        if (!ns.isOpaqueCube() || ns.getMaterial() == Material.AIR || ns.getMaterial() == Material.GLASS || Math.abs(dx + e.getXOffset()) > rg || Math.abs(dz + e.getZOffset()) > rzz || ny > YUP) mask |= 1 << e.ordinal();
                    }
                    if (mask == 0) continue;
                    int col = s.getMapColor(w, q).colorValue;
                    if (col == 0) col = 0x8a8e94;
                    int x = q.getX(), y = q.getY(), z = q.getZ();
                    for (int k = 0; k < boxes.size(); k++) {
                        int[] bb = boxes.get(k);
                        if (x >= bb[0] && x <= bb[3] && y >= bb[1] && y <= bb[4] && z >= bb[2] && z <= bb[5]) { col = mix(col, cols.get(k), 0.6); break; }
                    }
                    faces(b, dx, dy, dz, dx + 1, dy + 1, dz + 1, col, mask);
                }
        tes.draw();
        GlStateManager.glEndList();
    }

    static int mix(int a, int b, double t) {
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t), g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t), bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }

    void overlays(TileTwinWall te, Cache c, long now, float pt) {
        Tessellator tes = Tessellator.getInstance();
        BufferBuilder b = tes.getBuffer();
        BlockPos cp = te.centrePos();
        int rg = te.range();
        float t = (now % 40 + pt) / 40f;
        b.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        // fire: flickering flame voxels
        for (int[] f : c.fire) {
            int col = mix(0xff3010, 0xffd020, 0.5 + 0.5 * Math.sin((now + pt) * 0.9 + f[0] * 3 + f[2]));
            double hgt = 0.6 + 0.5 * Math.abs(Math.sin((now + pt) * 0.5 + f[2]));
            box(b, f[0] + 0.1, f[1], f[2] + 0.1, f[0] + 0.9, f[1] + hgt, f[2] + 0.9, col, 0x3f);
        }
        // the machines: a beacon on each, pulsing red on an alarm, cyan ring round the selected one
        for (int i = 0; i < te.twin.tagCount(); i++) {
            NBTTagCompound m = te.twin.getCompoundTagAt(i);
            int[] bb = m.getIntArray("b");
            double mx = (bb[0] + bb[3] + 1) / 2.0 - cp.getX(), mz = (bb[2] + bb[5] + 1) / 2.0 - cp.getZ(), top = bb[4] + 1 - cp.getY();
            if (top > YUP) top = YUP;
            int col = m.getInteger("c") | 0x101010;
            boolean alm = m.getBoolean("a");
            double hh = 2.2 + (alm ? 0.6 * Math.sin(t * Math.PI * 2) : 0);
            if (Math.abs(mz) > rz(te) + 2) continue;
            box(b, mx - 0.35, top, mz - 0.35, mx + 0.35, top + hh, mz + 0.35, alm && t < 0.5 ? 0xff2020 : col, 0x3f);
            box(b, mx - 0.9, top + hh, mz - 0.9, mx + 0.9, top + hh + 1.4, mz + 0.9, alm && t < 0.5 ? 0xff4040 : col, 0x3f);
            if (m.getLong("p") == selFor(te)) {
                double x0 = bb[0] - cp.getX() - 0.2, x1 = bb[3] + 1 - cp.getX() + 0.2, z0 = bb[2] - cp.getZ() - 0.2, z1 = bb[5] + 1 - cp.getZ() + 0.2, y0 = Math.max(-YDOWN, bb[1] - cp.getY());
                int cy = 0x40f0ff;
                box(b, x0, y0, z0, x1, y0 + 0.3, z0 + 0.3, cy, 0x3f); box(b, x0, y0, z1 - 0.3, x1, y0 + 0.3, z1, cy, 0x3f);
                box(b, x0, y0, z0, x0 + 0.3, y0 + 0.3, z1, cy, 0x3f); box(b, x1 - 0.3, y0, z0, x1, y0 + 0.3, z1, cy, 0x3f);
            }
        }
        // AGVs and people
        World w = te.getWorld();
        for (Entity e : w.loadedEntityList) {
            double ex = e.lastTickPosX + (e.posX - e.lastTickPosX) * pt - cp.getX(), ey = e.lastTickPosY + (e.posY - e.lastTickPosY) * pt - cp.getY(), ez = e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * pt - cp.getZ();
            if (Math.abs(ex) > rg || Math.abs(ez) > rz(te) || ey < -YDOWN || ey > YUP) continue;
            if (e instanceof com.dogpound.railmap.stn7.EntityAgv)
                box(b, ex - 0.9, ey, ez - 0.9, ex + 0.9, ey + 0.9, ez + 0.9, ((com.dogpound.railmap.stn7.EntityAgv) e).beacon() == 4 ? 0xff3030 : 0xf0c020, 0x3f);
            else if (e instanceof EntityPlayer)
                box(b, ex - 0.5, ey, ez - 0.5, ex + 0.5, ey + 2.2, ez + 0.5, e == Minecraft.getMinecraft().player ? 0xf5a9b8 : 0x5bcefa, 0x3f);
        }
        tes.draw();
    }

    static long selFor(TileTwinWall te) { return te.selected(); }

    static void box(BufferBuilder b, double x0, double y0, double z0, double x1, double y1, double z1, int rgb, int mask) { faces(b, x0, y0, z0, x1, y1, z1, rgb, mask); }

    /** a box's faces (mask bit = EnumFacing ordinal), shaded per face */
    static void faces(BufferBuilder b, double x0, double y0, double z0, double x1, double y1, double z1, int rgb, int mask) {
        int R = rgb >> 16 & 255, G = rgb >> 8 & 255, B = rgb & 255;
        if ((mask & 2) != 0) { int[] c = sh(R, G, B, 1.0f); q(b, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, c); }
        if ((mask & 1) != 0) { int[] c = sh(R, G, B, 0.5f); q(b, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, c); }
        if ((mask & 4) != 0) { int[] c = sh(R, G, B, 0.8f); q(b, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, c); }
        if ((mask & 8) != 0) { int[] c = sh(R, G, B, 0.8f); q(b, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, c); }
        if ((mask & 16) != 0) { int[] c = sh(R, G, B, 0.65f); q(b, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, c); }
        if ((mask & 32) != 0) { int[] c = sh(R, G, B, 0.65f); q(b, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, c); }
    }

    static int[] sh(int r, int g, int b, float f) { return new int[]{Math.min(255, (int) (r * f)), Math.min(255, (int) (g * f)), Math.min(255, (int) (b * f))}; }

    static void q(BufferBuilder b, double ax, double ay, double az, double bx, double by, double bz, double cx, double cy, double cz, double dx, double dy, double dz, int[] c) {
        b.pos(ax, ay, az).color(c[0], c[1], c[2], 255).endVertex();
        b.pos(bx, by, bz).color(c[0], c[1], c[2], 255).endVertex();
        b.pos(cx, cy, cz).color(c[0], c[1], c[2], 255).endVertex();
        b.pos(dx, dy, dz).color(c[0], c[1], c[2], 255).endVertex();
    }

    @Override public boolean isGlobalRenderer(TileTwinWall te) { return true; }
}
