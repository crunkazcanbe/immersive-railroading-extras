package com.dogpound.railmap.guide.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.big.BigRegistry;
import com.dogpound.railmap.big.BigSpec;
import com.dogpound.railmap.big.BlockBigPort;
import com.dogpound.railmap.big.client.BigRenderer;
import com.dogpound.railmap.factory.block.BlockPort;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.guide.GuideBook;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.nio.DoubleBuffer;
import java.util.*;

/**
 * One machine in the handbook: the hand-built pattern (factory plants: every casing and hatch, layer by layer) or the
 * full-size machine (its real model, cut into block layers by two clip planes), turned with the mouse, layers shown one
 * at a time or all, each toggled on/off; and the bill of materials. The same blocks feed the in-world hologram.
 */
public final class GuideViewer {
    /** one block of a hand-built pattern: north frame offset from the controller (dx right = -x world ...) and its char */
    public static final class PB {
        final int dx, dy, dz; final char ch;
        PB(int dx, int dy, int dz, char ch) { this.dx = dx; this.dy = dy; this.dz = dz; this.ch = ch; }
        public int dx() { return dx; } public int dy() { return dy; } public int dz() { return dz; } public char ch() { return ch; }
    }

    public final String spec;
    public final BigSpec sp;
    /** the factory plant (null: a machine placed whole from its item) */
    public final MachineType mt;
    public final List<PB> pattern = new ArrayList<>();
    /** show the hand-built pattern (false: the full-size machine) */
    public boolean showPattern;
    /** -1: all (visible) layers, else just this one */
    public int layer = -1;
    public boolean[] hidden = new boolean[0];
    public float yaw = 225, pitch = 28, zoom = 1;

    private static final Map<String, GuideViewer> CACHE = new HashMap<>();

    public static GuideViewer of(String spec) { return CACHE.computeIfAbsent(spec, GuideViewer::new); }

    private GuideViewer(String spec) {
        this.spec = spec;
        sp = BigSpec.of(spec);
        MachineType m = null;
        if (spec.startsWith("factory_"))
            for (MachineType t : MachineType.values()) if (t.id.equals(spec.substring(8))) m = t;
        mt = m;
        if (mt != null) {
            int[] c = mt.controller();
            for (int y = 0; y < mt.height(); y++)
                for (int z = 0; z < mt.depth(); z++)
                    for (int x = 0; x < mt.width(); x++) {
                        char ch = mt.pattern[y][z].charAt(x);
                        if (ch != ' ' && ch != 'T') pattern.add(new PB(-(x - c[0]), y - c[1], z - c[2], ch));
                    }
        }
        showPattern = mt != null;
        hidden = new boolean[Math.max(layers(), 1)];
    }

    public boolean valid() { return sp != null || mt != null; }

    public int layers() {
        if (showPattern && mt != null) return mt.height();
        return sp == null ? 1 : sp.h;
    }

    /** the lowest dy (a pattern can reach below its controller) */
    public int baseY() {
        if (showPattern && mt != null) return -mt.controller()[1];
        return 0;
    }

    public void toggleMode() {
        if (mt == null || sp == null) return;
        showPattern = !showPattern;
        layer = -1;
        hidden = new boolean[layers()];
    }

    public boolean visible(int l) { return (layer < 0 || layer == l) && (l >= hidden.length || !hidden[l]); }

    // ---- states -----------------------------------------------------------------------------------------------------
    public static IBlockState stateFor(MachineType mt, char ch, EnumFacing front) {
        Block b = switch (ch) {
            case 'C' -> com.dogpound.railmap.factory.proxy.CommonProxy.controllers.get(mt);
            case '#' -> com.dogpound.railmap.factory.proxy.CommonProxy.casing;
            default -> {
                BlockPort.Kind k = kind(ch);
                yield k == null ? null : Block.REGISTRY.getObject(new ResourceLocation(RailMap.MODID, k.id));
            }
        };
        if (b == null) return null;
        IBlockState s = b.getDefaultState();
        if (ch == 'C') s = s.withProperty(com.dogpound.railmap.factory.block.BlockController.FACING, front);
        return s;
    }

    public static BlockPort.Kind kind(char ch) {
        return switch (ch) {
            case 'I' -> BlockPort.Kind.ITEM_IN; case 'O' -> BlockPort.Kind.ITEM_OUT; case 'W' -> BlockPort.Kind.FLUID_IN;
            case 'F' -> BlockPort.Kind.FLUID_OUT; case 'D' -> BlockPort.Kind.DRIVE; case 'P' -> BlockPort.Kind.POWER;
            default -> null;
        };
    }

    public static String charName(char ch) {
        if (ch == 'C') return "Controller";
        if (ch == '#') return "Machine Casing";
        BlockPort.Kind k = kind(ch);
        return k == null ? "?" : k.label;
    }

    public static String charItem(MachineType mt, char ch) {
        if (ch == 'C') return RailMap.MODID + ":" + mt.id;
        if (ch == '#') return RailMap.MODID + ":machine_casing";
        BlockPort.Kind k = kind(ch);
        return k == null ? "" : RailMap.MODID + ":" + k.id;
    }

    public IBlockState portState(BigSpec.Port p, EnumFacing f) {
        BlockBigPort b = p.kind.equals("ctl") ? BigRegistry.portCtl : BigRegistry.portPwr;
        return b.getDefaultState().withProperty(BlockBigPort.FACING, BigSpec.turn(p.face, f))
                .withProperty(BlockBigPort.LEVEL, p.kind.equals("ctl") ? BlockBigPort.Lv.lv12 : BlockBigPort.Lv.of(sp.level));
    }

    // ---- the picture ------------------------------------------------------------------------------------------------
    /** draw into the GUI box (x, y, w, h); the caller has set the scissor */
    public void render(int x, int y, int w, int h) {
        Minecraft mc = Minecraft.getMinecraft();
        double[] bb = bounds();
        double sx = bb[3] - bb[0], sy = bb[4] - bb[1], sz = bb[5] - bb[2];
        double diag = Math.sqrt(sx * sx + sy * sy + sz * sz);
        float fit = (float) (Math.min(w, h) / Math.max(diag, 1) * 0.95) * zoom;
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + w / 2f, y + h / 2f, 400);
        GlStateManager.scale(fit, -fit, -fit);
        GlStateManager.rotate(-pitch, 1, 0, 0);
        GlStateManager.rotate(yaw, 0, 1, 0);
        GlStateManager.translate(-(bb[0] + bb[3]) / 2, -(bb[1] + bb[4]) / 2, -(bb[2] + bb[5]) / 2);
        GlStateManager.enableDepth();
        GlStateManager.disableCull();
        GlStateManager.disableLighting();
        RenderHelper.disableStandardItemLighting();
        GlStateManager.enableRescaleNormal();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.1f);
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
        drawBlocks(EnumFacing.NORTH, null);
        GlStateManager.enableCull();
        GlStateManager.disableDepth();
        GlStateManager.popMatrix();
    }

    /**
     * the visible layers in block units, the controller / master block at 0..1 (north frame turned to `front`);
     * `ghost` != null: only that layer (the hologram)
     */
    public void drawBlocks(EnumFacing front, Integer ghost) {
        Minecraft mc = Minecraft.getMinecraft();
        net.minecraft.client.renderer.BlockRendererDispatcher brd = mc.getBlockRendererDispatcher();
        int base = baseY();
        GlStateManager.pushMatrix();
        GlStateManager.translate(0.5, 0, 0.5);
        GlStateManager.rotate(-90f * BigSpec.turns(front), 0, 1, 0);
        GlStateManager.translate(-0.5, 0, -0.5);
        if (showPattern && mt != null) {
            for (PB b : pattern) {
                int l = b.dy - base;
                if (ghost != null ? l != ghost : !visible(l)) continue;
                IBlockState s = stateFor(mt, b.ch, EnumFacing.NORTH);
                if (s == null) continue;
                block(brd, s, b.dx, b.dy, b.dz);
            }
        } else if (sp != null) {
            for (BigSpec.Port p : sp.ports) {
                if (ghost != null ? p.dy != ghost : !visible(p.dy)) continue;
                block(brd, portState(p, EnumFacing.NORTH), p.dx, p.dy, p.dz);
            }
            Block master = Block.REGISTRY.getObject(new ResourceLocation(GuideBook.machineItem(spec)));
            if (master != null && master != net.minecraft.init.Blocks.AIR && (ghost != null ? ghost == 0 : visible(0)) && mt == null) {
                IBlockState s = master.getDefaultState();
                try { s = s.withProperty(com.dogpound.railmap.big.BlockBigMachine.FORMED, true); } catch (Exception ignored) { }
                block(brd, s, 0, 0, 0);
            } else if (mt != null && (ghost != null ? ghost == 0 : visible(0))) {
                block(brd, stateFor(mt, 'C', EnumFacing.NORTH), 0, 0, 0);
            }
            mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            GlStateManager.pushMatrix();
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            int n = layers();
            int run = -1;
            for (int l = 0; l <= n; l++) {                                    // runs of visible layers: one clipped draw each
                boolean on = l < n && (ghost != null ? l == ghost : visible(l));
                if (on && run < 0) run = l;
                if (!on && run >= 0) { clipped(run * 16.0 - 0.01, l * 16.0 + 0.01, l == n); run = -1; }
            }
            GlStateManager.popMatrix();
        }
        GlStateManager.popMatrix();
    }

    private void clipped(double lo, double hi, boolean top) {
        DoubleBuffer a = org.lwjgl.BufferUtils.createDoubleBuffer(4), b = org.lwjgl.BufferUtils.createDoubleBuffer(4);
        a.put(new double[]{0, 1, 0, -lo}).flip();                             // keep y >= lo
        b.put(new double[]{0, -1, 0, hi}).flip();                             // keep y <= hi
        GL11.glClipPlane(GL11.GL_CLIP_PLANE1, a);
        GL11.glEnable(GL11.GL_CLIP_PLANE1);
        if (!top) { GL11.glClipPlane(GL11.GL_CLIP_PLANE2, b); GL11.glEnable(GL11.GL_CLIP_PLANE2); }
        BigRenderer.drawStill(sp);
        GL11.glDisable(GL11.GL_CLIP_PLANE1);
        GL11.glDisable(GL11.GL_CLIP_PLANE2);
    }

    private static void block(net.minecraft.client.renderer.BlockRendererDispatcher brd, IBlockState s, int x, int y, int z) {
        if (s == null) return;
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, z);
        try { brd.renderBlockBrightness(s, 1.0f); } catch (Exception ignored) { }
        GlStateManager.popMatrix();
        Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
    }

    /** the box to fit: x0 y0 z0 x1 y1 z1 in blocks */
    private double[] bounds() {
        if (showPattern && mt != null) {
            double[] r = {1e9, 1e9, 1e9, -1e9, -1e9, -1e9};
            for (PB b : pattern) {
                r[0] = Math.min(r[0], b.dx); r[1] = Math.min(r[1], b.dy); r[2] = Math.min(r[2], b.dz);
                r[3] = Math.max(r[3], b.dx + 1); r[4] = Math.max(r[4], b.dy + 1); r[5] = Math.max(r[5], b.dz + 1);
            }
            return r;
        }
        double[] f = sp.foot;
        double x0 = f[0], z0 = f[2], x1 = f[3], z1 = f[5];
        for (BigSpec.Port p : sp.ports) { x0 = Math.min(x0, p.dx * 16); x1 = Math.max(x1, p.dx * 16 + 16); z0 = Math.min(z0, p.dz * 16); z1 = Math.max(z1, p.dz * 16 + 16); }
        return new double[]{x0 / 16, f[1] / 16, z0 / 16, x1 / 16, Math.max(f[4], sp.h * 16) / 16, z1 / 16};
    }

    // ---- bill of materials ------------------------------------------------------------------------------------------
    /** what the layer holds: char -> count (pattern) or cells (full size) */
    public Map<String, Integer> layerCount(int l) {
        Map<String, Integer> m = new LinkedHashMap<>();
        if (showPattern && mt != null) {
            for (PB b : pattern) if (b.dy - baseY() == l) m.merge(charName(b.ch), 1, Integer::sum);
        } else if (sp != null) {
            int n = 0;
            for (BigSpec.Cell c : sp.cells) if (c.dy == l) n++;
            m.put("machine space", n);
            for (BigSpec.Port p : sp.ports) if (p.dy == l) m.merge(p.kind.equals("ctl") ? "12 V Control Port" : "Power Inlet", 1, Integer::sum);
        }
        return m;
    }

    /** the generated pages after a machine's viewer page: what to build, layer by layer */
    public List<GuideBook.Block> bom() {
        List<GuideBook.Block> l = new ArrayList<>();
        if (mt != null) {
            Map<Character, Integer> tot = new LinkedHashMap<>();
            for (PB b : pattern) tot.merge(b.ch, 1, Integer::sum);
            l.add(para("**Bill of materials** (hand-built " + mt.label + ", " + mt.width() + " wide x " + mt.depth() + " deep x " + mt.height() + " high):"));
            l.add(new GuideBook.Block(GuideBook.Kind.TABLE, "", "Block", "Count"));
            List<String> items = new ArrayList<>();
            for (Map.Entry<Character, Integer> e : tot.entrySet()) {
                l.add(new GuideBook.Block(GuideBook.Kind.TABLE, "", charName(e.getKey()), "" + e.getValue()));
                items.add(charItem(mt, e.getKey()));
            }
            l.add(new GuideBook.Block(GuideBook.Kind.ITEMS, "", items.toArray(new String[0])));
            l.add(para("**Layer by layer**, from the ground up (stand in front of the controller's panel; rows run from the panel to the back, left to right):"));
            int[] c = mt.controller();
            for (int y = 0; y < mt.height(); y++) {
                StringBuilder s = new StringBuilder("**Layer " + (y + 1) + "**: ");
                Map<String, Integer> cnt = new LinkedHashMap<>();
                for (PB b : pattern) if (b.dy + c[1] == y) cnt.merge(charName(b.ch), 1, Integer::sum);
                s.append(join(cnt)).append(". Rows: ");
                for (int z = 0; z < mt.depth(); z++) s.append(z == 0 ? "" : " / ").append('`').append(mt.pattern[y][z].replace(' ', '.')).append('`');
                l.add(para(s.toString()));
            }
            l.add(para("Key: `C` controller, `#` Machine Casing, `I` Item Input Hatch, `O` Item Output Hatch, `W` Water Inlet, `F` Fluid Output Hatch, `D` Drive Coupling, `P` Power Inlet, `T` keep open (the track runs through), `.` anything."));
            l.add(new GuideBook.Block(GuideBook.Kind.TIP, "Built every block? Right-click the controller with the Electrician's Screwdriver to commission it. Or skip the casing: on clear ground, sneak + right-click the bare controller with an empty hand and it builds itself full size."));
        }
        if (sp != null) {
            l.add(para("**Full size**: " + sp.w + " wide x " + sp.d + " deep x " + sp.h + " high, console at the front, the machine behind it."
                    + (mt == null ? " It is placed whole from its item: put the console down facing you and the machine unfolds behind it if all of that space is clear (the message names the first block in the way)." : "")));
            l.add(new GuideBook.Block(GuideBook.Kind.TABLE, "", "Layer", "Spaces", "Ports"));
            for (int y = 0; y < sp.h; y++) {
                int n = 0, p = 0;
                for (BigSpec.Cell c : sp.cells) if (c.dy == y) n++;
                for (BigSpec.Port q : sp.ports) if (q.dy == y) p++;
                l.add(new GuideBook.Block(GuideBook.Kind.TABLE, "", "" + (y + 1), "" + n, p == 0 ? "-" : "" + p));
            }
            BigSpec.Port pw = sp.port("pwr"), ct = sp.port("ctl");
            if (pw != null) {
                l.add(para("**Power Inlet**: " + where(pw) + ", marked `" + level(sp.level) + "`. Bring the mains here. **12 V Control Port**: "
                        + (ct == null ? "none." : where(ct) + " - optional: wire 12 V here for external screens, Control Buttons and remote / redstone control.")
                        + " See [[pw_inlet_ports]] and [[pw_wiring_tutorial]]."));
            }
            if (sp.heater) l.add(new GuideBook.Block(GuideBook.Kind.WARN, "Electrically heated: too high a voltage on its inlet burns the heater element (fault E55, fix with a Heating Coil)."));
        }
        return l;
    }

    private static String where(BigSpec.Port p) {
        String side = p.dx > 0 ? "on the right" : p.dx < 0 ? "on the left" : "in line with the console";
        return "the block " + Math.abs(p.dx) + " " + (p.dx >= 0 ? "right" : "left") + " and " + p.dz + " back from the console (" + side + ", "
                + (p.dy == 0 ? "on the ground" : p.dy + " up") + ", plug face " + p.face.getName() + " when the console faces north)";
    }

    public static String level(String lv) {
        return switch (lv) {
            case "AC120" -> "120 V 1~"; case "AC240" -> "240 V 1~"; case "AC208" -> "208 V 3~"; case "AC480" -> "480 V 3~";
            case "MV4160" -> "4.16 kV"; case "MV13800" -> "13.8 kV"; case "HV69000" -> "69 kV"; case "DC750" -> "750 V DC";
            default -> lv;
        };
    }

    private static String join(Map<String, Integer> m) {
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, Integer> e : m.entrySet()) s.append(s.length() == 0 ? "" : ", ").append(e.getValue()).append(" ").append(e.getKey());
        return s.toString();
    }

    private static GuideBook.Block para(String t) { return new GuideBook.Block(GuideBook.Kind.PARA, t); }
}
