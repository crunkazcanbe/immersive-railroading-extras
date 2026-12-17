package com.dogpound.railmap.guide.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.big.BigSpec;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/**
 * The handbook's hologram projector (like IE's / Patchouli's): one layer of a machine drawn as a see-through ghost where
 * you will build it. Hand-built plants: blocks already right vanish, wrong ones get a red box, and a finished layer moves
 * on to the next by itself. Full-size machines: the ghost of that slice of the machine, with every blocked space boxed red.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class GuideHologram {
    private GuideHologram() {}

    private static GuideViewer v;
    private static boolean pattern;
    private static int layer;
    private static BlockPos at;
    private static EnumFacing front;

    public static boolean active() { return v != null; }

    /** project layer `l` of the viewer's current mode where the player is looking (or standing) */
    public static void project(GuideViewer viewer, int l) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.player == null) return;
        RayTraceResult r = mc.objectMouseOver;
        at = r != null && r.typeOfHit == RayTraceResult.Type.BLOCK ? r.getBlockPos().offset(r.sideHit) : new BlockPos(mc.player);
        front = mc.player.getHorizontalFacing().getOpposite();
        v = viewer; pattern = viewer.showPattern && viewer.mt != null; layer = Math.max(0, l);
        say("§bHologram: " + name() + " layer " + (layer + 1) + "/" + layers() + " at " + at.getX() + " " + at.getY() + " " + at.getZ()
                + " §7(" + (pattern ? "the controller goes in the marked block, panel toward you; layers advance as you finish them" : "the console / controller goes here, facing you")
                + "). Sneak + G clears it.");
    }

    public static void clear(boolean tell) {
        if (tell && v != null) say("§7Hologram cleared.");
        v = null;
    }

    public static void step(int d) {
        if (v == null) return;
        layer = Math.max(0, Math.min(layers() - 1, layer + d));
    }

    private static String name() {
        String id = com.dogpound.railmap.guide.GuideBook.machineItem(v.spec);
        net.minecraft.item.Item i = net.minecraft.item.Item.getByNameOrId(id);
        return i == null ? v.spec : new net.minecraft.item.ItemStack(i).getDisplayName();
    }

    private static int layers() { return pattern ? v.mt.height() : v.sp.h; }

    private static void say(String s) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.player != null) mc.player.sendMessage(new TextComponentString(s));
    }

    private static BlockPos world(int dx, int dy, int dz) { return BigSpec.cell(at, front, dx, dy, dz); }

    private static boolean right(IBlockState have, IBlockState want) { return want != null && have.getBlock() == want.getBlock(); }

    /** auto-advance a hand-built plant's layer once every block of it is in */
    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
        if (e.phase != TickEvent.Phase.END || v == null || mc.world == null) { if (mc.world == null) v = null; return; }
        if (mc.world.getTotalWorldTime() % 10 != 0) return;
        if (!pattern) {                                                         // placed: the machine stands where the ghost was
            if (com.dogpound.railmap.big.Big.specAt(mc.world, at) != null) { say("\u00a7aThe " + name() + " is in place - hologram off."); v = null; }
            return;
        }
        int base = v.baseY();
        boolean any = false;
        for (GuideViewer.PB b : v.pattern) {
            if (b.dy() - base != layer) continue;
            any = true;
            if (!right(mc.world.getBlockState(world(b.dx(), b.dy(), b.dz())), GuideViewer.stateFor(v.mt, b.ch(), front))) return;
        }
        if (!any) return;
        if (layer + 1 >= layers()) {
            say("§aEvery layer of the " + name() + " is built. Commission it: right-click the controller with the Electrician's Screwdriver.");
            v = null;
        } else {
            layer++;
            say("§aLayer " + layer + " done - showing layer " + (layer + 1) + "/" + layers() + ".");
        }
    }

    @SubscribeEvent
    public static void render(RenderWorldLastEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
        if (v == null || mc.world == null || mc.getRenderViewEntity() == null) return;
        Entity c = mc.getRenderViewEntity();
        float pt = e.getPartialTicks();
        double cx = c.lastTickPosX + (c.posX - c.lastTickPosX) * pt, cy = c.lastTickPosY + (c.posY - c.lastTickPosY) * pt, cz = c.lastTickPosZ + (c.posZ - c.lastTickPosZ) * pt;
        GlStateManager.pushMatrix();
        GlStateManager.translate(-cx, -cy, -cz);
        // red boxes: what is in the way (wrong block / not free)
        GlStateManager.disableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.glLineWidth(2f);
        int base = pattern ? v.baseY() : 0;
        if (pattern) {
            for (GuideViewer.PB b : v.pattern) {
                if (b.dy() - base != layer) continue;
                BlockPos p = world(b.dx(), b.dy(), b.dz());
                IBlockState s = mc.world.getBlockState(p);
                if (!s.getBlock().isReplaceable(mc.world, p) && !right(s, GuideViewer.stateFor(v.mt, b.ch(), front)))
                    RenderGlobal.drawSelectionBoundingBox(new AxisAlignedBB(p).grow(0.01), 1f, 0.2f, 0.2f, 1f);
            }
        } else {
            for (BigSpec.Cell cl : v.sp.cells) {
                if (cl.dy != layer) continue;
                BlockPos p = world(cl.dx, cl.dy, cl.dz);
                net.minecraft.block.Block bk = mc.world.getBlockState(p).getBlock();
                if (!bk.isReplaceable(mc.world, p) && !(bk instanceof com.dogpound.railmap.big.BlockBigPart) && !(bk instanceof com.dogpound.railmap.big.BlockBigPort))
                    RenderGlobal.drawSelectionBoundingBox(new AxisAlignedBB(p).grow(0.01), 1f, 0.2f, 0.2f, 1f);
            }
            if (layer == 0) RenderGlobal.drawSelectionBoundingBox(new AxisAlignedBB(at).grow(0.02), 0.3f, 0.8f, 1f, 1f);
        }
        GlStateManager.enableTexture2D();
        // the ghost
        GlStateManager.translate(at.getX(), at.getY(), at.getZ());
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_CONSTANT_ALPHA, GL11.GL_ONE_MINUS_CONSTANT_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GL14.glBlendColor(1f, 1f, 1f, 0.45f + 0.1f * (float) Math.sin(mc.world.getTotalWorldTime() / 6.0));
        GlStateManager.depthMask(false);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
        boolean was = v.showPattern;
        v.showPattern = pattern;
        if (pattern) {                                                          // only the blocks still missing
            net.minecraft.client.renderer.BlockRendererDispatcher brd = mc.getBlockRendererDispatcher();
            for (GuideViewer.PB b : v.pattern) {
                if (b.dy() - base != layer) continue;
                BlockPos p = world(b.dx(), b.dy(), b.dz());
                IBlockState want = GuideViewer.stateFor(v.mt, b.ch(), front);
                if (want == null || right(mc.world.getBlockState(p), want)) continue;
                GlStateManager.pushMatrix();
                GlStateManager.translate(p.getX() - at.getX(), p.getY() - at.getY(), p.getZ() - at.getZ());
                GlStateManager.translate(0.02, 0.02, 0.02);
                GlStateManager.scale(0.96, 0.96, 0.96);
                try { brd.renderBlockBrightness(want, 1.0f); } catch (Exception ignored) { }
                GlStateManager.popMatrix();
            }
        } else {
            v.drawBlocks(front, layer);
        }
        v.showPattern = was;
        GlStateManager.depthMask(true);
        GL14.glBlendColor(1f, 1f, 1f, 1f);
        GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GlStateManager.disableBlend();
        GlStateManager.popMatrix();
    }
}
