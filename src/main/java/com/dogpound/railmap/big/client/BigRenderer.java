package com.dogpound.railmap.big.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.big.BigSpec;
import com.dogpound.railmap.big.BlockBigMachine;
import com.dogpound.railmap.controls.IControlled;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.client.model.ModelLoaderRegistry;
import net.minecraftforge.client.model.pipeline.LightUtil;
import net.minecraftforge.common.model.TRSRTransformation;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.oredict.OreDictionary;
import org.lwjgl.opengl.GL11;

import java.util.*;

/**
 * Draws the full-size machines (requested feature): the machine
 * itself k times its model size behind the console, its moving parts (blades and rolls spin, presses stroke, gantries
 * and carriages travel, kilns glow) while their stations work, the work travelling station to station, and the
 * sawdust / sparks / steam. One pass for every formed machine in view; each model is a display list, built once.
 * The live controls (console and the local panels on the machine) are drawn by ControlsRenderer as for any machine.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class BigRenderer {
    private BigRenderer() {}

    private static final Map<String, IModel> RAW = new HashMap<>();
    private static final Map<String, IBakedModel> BAKED = new HashMap<>();
    private static final Map<String, Integer> LISTS = new HashMap<>();
    private static final Map<String, ItemStack> ITEMS = new HashMap<>();

    /** the incoming-section cabinet every ported machine's ports sit against (Blockbench: blockbench/models/big_incoming) */
    private static final String INCOMING = "big_incoming";

    private static Set<String> modelNames() {
        Set<String> s = new LinkedHashSet<>();
        for (BlockBigMachine b : BlockBigMachine.ALL) {
            BigSpec sp = b.spec();
            if (sp == null) continue;
            s.add(sp.model);
            for (BigSpec.Part p : sp.parts) s.add(p.model);
        }
        for (com.dogpound.railmap.factory.machine.MachineType mt : com.dogpound.railmap.factory.machine.MachineType.values()) {   // full-size factory plants
            BigSpec sp = BigSpec.of("factory_" + mt.id);
            if (sp == null) continue;
            s.add(sp.model);
            for (BigSpec.Part p : sp.parts) s.add(p.model);
        }
        s.add(INCOMING);
        return s;
    }

    @SubscribeEvent
    public static void stitch(TextureStitchEvent.Pre e) {
        RAW.clear();
        for (String n : modelNames()) {
            try {
                IModel m = ModelLoaderRegistry.getModel(new ResourceLocation(RailMap.MODID, "block/" + n));
                RAW.put(n, m);
                for (ResourceLocation tex : m.getTextures()) e.getMap().registerSprite(tex);
            } catch (Exception ex) { RailMap.LOG.warn("[IR Extras] no full-size model {} ({})", n, ex.toString()); }
        }
    }

    @SubscribeEvent
    public static void bake(ModelBakeEvent e) {
        BAKED.clear();
        for (int l : LISTS.values()) GLAllocation.deleteDisplayLists(l);
        LISTS.clear();
        ITEMS.clear();
        for (Map.Entry<String, IModel> m : RAW.entrySet())
            BAKED.put(m.getKey(), m.getValue().bake(TRSRTransformation.identity(), DefaultVertexFormats.ITEM,
                    loc -> Minecraft.getMinecraft().getTextureMapBlocks().getAtlasSprite(loc.toString())));
    }

    /** one model as a display list, faces shaded like placed blocks (top bright, sides darker) */
    private static void call(String name) {
        Integer l = LISTS.get(name);
        if (l == null) {
            IBakedModel m = BAKED.get(name);
            if (m == null) return;
            l = GLAllocation.generateDisplayLists(1);
            GlStateManager.glNewList(l, GL11.GL_COMPILE);
            Tessellator tes = Tessellator.getInstance();
            BufferBuilder bb = tes.getBuffer();
            bb.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
            List<BakedQuad> qs = new ArrayList<>(m.getQuads(null, null, 0));
            for (EnumFacing f : EnumFacing.values()) qs.addAll(m.getQuads(null, f, 0));
            for (BakedQuad q : qs) {
                float sh = switch (q.getFace()) { case UP -> 1f; case DOWN -> 0.5f; case NORTH, SOUTH -> 0.8f; default -> 0.62f; };
                int c = (int) (255 * sh);
                LightUtil.renderQuadColor(bb, q, 0xFF000000 | c << 16 | c << 8 | c);
            }
            tes.draw();
            GlStateManager.glEndList();
            LISTS.put(name, l);
        }
        GlStateManager.callList(l);
    }

    /**
     * The handbook's still picture of a machine (guide/client/GuideViewer, GuideHologram): its body, incoming section
     * and moving parts at rest, in the real px frame (the caller has set it up and bound the block atlas).
     */
    public static void drawStill(BigSpec sp) {
        if (BAKED.isEmpty()) return;
        if (sp.inc != null) {
            GlStateManager.pushMatrix();
            GlStateManager.translate(sp.inc[0], 0, sp.inc[1]);
            GlStateManager.scale((sp.inc[2] - sp.inc[0]) / 16.0, 1, 1);
            GlStateManager.scale(16, 16, 16);
            call(INCOMING);
            GlStateManager.popMatrix();
        }
        GlStateManager.pushMatrix();
        GlStateManager.translate(sp.t[0], sp.t[1], sp.t[2]);
        GlStateManager.scale(sp.k, sp.k, sp.k);
        GlStateManager.translate(-sp.a[0], -sp.a[1], -sp.a[2]);
        GlStateManager.pushMatrix();
        GlStateManager.scale(16, 16, 16);
        call(sp.model);
        GlStateManager.popMatrix();
        for (BigSpec.Part p : sp.parts) {
            if (p.kind.equals("show")) continue;
            GlStateManager.pushMatrix();
            if (p.centred && p.kind.equals("spin")) GlStateManager.translate(p.pivot[0], p.pivot[1], p.pivot[2]);
            GlStateManager.scale(16, 16, 16);
            call(p.model);
            GlStateManager.popMatrix();
        }
        GlStateManager.popMatrix();
    }

    /** right-click on an operator screen's touch button (full-size machines within 8 blocks) */
    @SubscribeEvent
    public static void useBlock(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock e) {
        if (e.getWorld().isRemote && e.getHand() == net.minecraft.util.EnumHand.MAIN_HAND && screenClick()) { e.setCanceled(true); e.setCancellationResult(net.minecraft.util.EnumActionResult.SUCCESS); }
    }

    @SubscribeEvent
    public static void useEmpty(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickEmpty e) {
        if (e.getHand() == net.minecraft.util.EnumHand.MAIN_HAND) screenClick();
    }

    private static boolean screenClick() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.player == null) return false;
        net.minecraft.util.math.Vec3d eye = mc.player.getPositionEyes(1f), look = mc.player.getLook(1f);
        for (TileEntity t : mc.world.loadedTileEntityList) {
            if (t.isInvalid() || t.getDistanceSq(eye.x, eye.y, eye.z) > 12 * 12 || spec(t) == null) continue;
            if (BigDashboard.click(t, facing(t), eye, look)) return true;
        }
        return false;
    }

    // ---- the pass ---------------------------------------------------------------------------------------------------
    @SubscribeEvent
    public static void render(RenderWorldLastEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.getRenderViewEntity() == null || BAKED.isEmpty()) return;
        Entity v = mc.getRenderViewEntity();
        float pt = e.getPartialTicks();
        double cx = v.lastTickPosX + (v.posX - v.lastTickPosX) * pt, cy = v.lastTickPosY + (v.posY - v.lastTickPosY) * pt, cz = v.lastTickPosZ + (v.posZ - v.lastTickPosZ) * pt;
        Frustum fr = new Frustum();
        fr.setPosition(cx, cy, cz);
        double far = Math.max(64, mc.gameSettings.renderDistanceChunks * 16);
        boolean any = false;
        for (TileEntity t : mc.world.loadedTileEntityList) {
            if (t.isInvalid()) continue;
            BigSpec sp = spec(t);
            if (sp == null) continue;
            BlockPos p = t.getPos();
            EnumFacing f = facing(t);
            if (t.getDistanceSq(cx, cy, cz) > far * far || !fr.isBoundingBoxInFrustum(sp.worldBox(p, f))) continue;
            if (!any) { any = true; begin(mc); }
            draw(mc, t, sp, f, p.getX() - cx, p.getY() - cy, p.getZ() - cz, pt);
        }
        if (any) end(mc);
    }

    /** was the lightmap on when the pass started (put it back as it was for the next renderer) */
    private static boolean lightmapWas;

    private static void begin(Minecraft mc) {
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        lightmapWas = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        mc.entityRenderer.enableLightmap();
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        RenderHelper.disableStandardItemLighting();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.1f);
        GlStateManager.enableCull();
        GlStateManager.disableBlend();
        GlStateManager.color(1, 1, 1, 1);
    }

    private static void end(Minecraft mc) {
        GlStateManager.color(1, 1, 1, 1);
        if (!lightmapWas) mc.entityRenderer.disableLightmap();
        RenderHelper.disableStandardItemLighting();
    }

    /** a full-size machine's spec: a formed BlockBigMachine's, or an expanded factory plant's (null for anything else) */
    private static BigSpec spec(TileEntity t) {
        if (t instanceof com.dogpound.railmap.factory.machine.TileMachine m) return m.bigExpanded() && m.formed() ? m.bigSpec() : null;
        if (!(t.getBlockType() instanceof BlockBigMachine b) || !BlockBigMachine.formed(t.getWorld().getBlockState(t.getPos()))) return null;
        return b.spec();
    }

    private static EnumFacing facing(TileEntity t) {
        IBlockState s = t.getWorld().getBlockState(t.getPos());
        if (s.getPropertyKeys().contains(BlockBigMachine.FACING)) return s.getValue(BlockBigMachine.FACING);
        if (s.getPropertyKeys().contains(com.dogpound.railmap.factory.block.BlockController.FACING)) return s.getValue(com.dogpound.railmap.factory.block.BlockController.FACING);
        return EnumFacing.NORTH;
    }

    /** its controls by id (null: none) */
    private static java.util.function.ToIntFunction<String> values(TileEntity t) {
        if (t instanceof IControlled c) return c::controlValue;
        if (t instanceof com.dogpound.railmap.grid.PanelHost h) return h::pv;
        return null;
    }

    private static boolean lit(java.util.function.ToIntFunction<String> v, String when) { return v != null && BigSpec.lit(v, when); }

    private static void draw(Minecraft mc, TileEntity t, BigSpec sp, EnumFacing f, double x, double y, double z, float pt) {
        IControlled c = t instanceof IControlled k ? k : null;
        java.util.function.ToIntFunction<String> v = values(t);
        World w = t.getWorld();
        int light = w.getCombinedLight(t.getPos().up(), 0);
        float lu = light & 0xFFFF, lv = light >> 16 & 0xFFFF;
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lu, lv);
        double time = w.getTotalWorldTime() + pt;

        GlStateManager.pushMatrix();
        GlStateManager.translate(x + 0.5, y, z + 0.5);
        GlStateManager.rotate(-90f * BigSpec.turns(f), 0, 1, 0);
        GlStateManager.translate(-0.5, 0, -0.5);
        GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);                      // real px (the controls' frame)

        if (sp.inc != null) {                                                     // the incoming section: stretched to close the gap body -> ports
            GlStateManager.pushMatrix();
            GlStateManager.translate(sp.inc[0], 0, sp.inc[1]);
            GlStateManager.scale((sp.inc[2] - sp.inc[0]) / 16.0, 1, 1);
            GlStateManager.scale(16, 16, 16);
            call(INCOMING);
            GlStateManager.popMatrix();
        }
        GlStateManager.pushMatrix();
        // (no body shake any more: a whole steel frame trembling
        //  read as a rendering fault; the moving parts, smoke and sparks already show it running)
        GlStateManager.translate(sp.t[0], sp.t[1], sp.t[2]);
        GlStateManager.scale(sp.k, sp.k, sp.k);
        GlStateManager.translate(-sp.a[0], -sp.a[1], -sp.a[2]);                  // dio px (the model's frame)
        boolean clip = BigFx.beginBody(t, sp, time);                             // being built: it rises behind the welding line
        GlStateManager.pushMatrix();
        GlStateManager.scale(16, 16, 16);
        call(sp.model);
        GlStateManager.popMatrix();
        Map<String, float[]> anim = c != null ? c.anim() : t instanceof com.dogpound.railmap.grid.PanelHost h ? h.anim() : new HashMap<>();
        for (int i = 0; i < sp.parts.size(); i++) {
            BigSpec.Part p = sp.parts.get(i);
            boolean on = lit(v, p.when);
            float now = (float) (time % 100000.0);                                // floats: keep the clock small or it steps in whole ticks
            float[] st = anim.computeIfAbsent("big" + i, k -> new float[]{0, now});
            double dt = Math.max(0, Math.min(5, ((now - st[1]) % 100000f + 100000f) % 100000f));
            st[1] = now;
            if (on) st[0] = (float) ((st[0] + dt * p.speed) % 36000.0);
            GlStateManager.pushMatrix();
            BigFx.shake(on && !p.kind.equals("show"), time);                      // moving parts only (config bigRunningVibration)
            double[] q = p.pivot;
            float ax = p.axis == 0 ? 1 : 0, ay = p.axis == 1 ? 1 : 0, az = p.axis == 2 ? 1 : 0;
            switch (p.kind) {
                case "spin" -> { GlStateManager.translate(q[0], q[1], q[2]); GlStateManager.rotate(st[0], ax, ay, az); if (!p.centred) GlStateManager.translate(-q[0], -q[1], -q[2]); }
                case "swing" -> {
                    float a = (float) (Math.sin(Math.toRadians(st[0])) * p.amp);
                    GlStateManager.translate(q[0], q[1], q[2]); GlStateManager.rotate(a, ax, ay, az); GlStateManager.translate(-q[0], -q[1], -q[2]);
                }
                case "travel" -> {                                               // there and back (carriages, gantries, shuttles)
                    double d = p.amp * (0.5 - 0.5 * Math.cos(Math.toRadians(st[0])));
                    GlStateManager.translate(ax * d, ay * d, az * d);
                }
                case "reach", "brush" -> {                                       // train wash brushes: in to the car while lit, back out when not
                    float[] r = anim.computeIfAbsent("bigr" + i, k -> new float[]{0});
                    r[0] = (float) Math.max(0, Math.min(1, r[0] + (on ? 1 : -1) * dt * 0.05));   // ~1 s in or out
                    double d = p.amp * (0.5 - 0.5 * Math.cos(Math.PI * r[0]));
                    GlStateManager.translate(ax * d, ay * d, az * d);
                    if (p.kind.equals("brush")) { GlStateManager.translate(q[0], q[1], q[2]); GlStateManager.rotate(st[0], 0, 1, 0); GlStateManager.translate(-q[0], -q[1], -q[2]); }
                }
                case "stroke" -> {                                               // presses: down hard, up slow
                    double ph = (st[0] % 360) / 360.0;
                    double d = p.amp * (ph < 0.25 ? Math.sin(ph / 0.25 * Math.PI / 2) : 1 - (ph - 0.25) / 0.75);
                    GlStateManager.translate(ax * d, ay * d, az * d);
                }
                default -> { }
            }
            if (p.kind.equals("show") && !on) { GlStateManager.popMatrix(); continue; }   // work pieces: only while one is there
            boolean glow = p.kind.equals("glow") && on;
            if (glow) OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240f, 240f);
            GlStateManager.scale(16, 16, 16);
            call(p.model);
            if (glow) OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lu, lv);
            GlStateManager.popMatrix();
        }
        if (clip) BigFx.endBody();
        GlStateManager.popMatrix();                                              // back to real px
        BigFx.render(t, sp, time);

        if (v != null && !sp.shows.isEmpty()) {
            RenderHelper.enableStandardItemLighting();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lu, lv);
            for (BigSpec.Show s : sp.shows) {
                if (!lit(v, s.when)) continue;
                ItemStack it = item(s.item);
                if (it.isEmpty()) continue;
                double[] r = sp.real(s.at);
                GlStateManager.pushMatrix();
                GlStateManager.translate(r[0], r[1], r[2]);
                GlStateManager.scale(16 * s.size, 16 * s.size, 16 * s.size);
                GlStateManager.rotate((float) (time * 2 % 360), 0, 1, 0);         // turns slowly on the bed: you can see what it is
                mc.getRenderItem().renderItem(it, ItemCameraTransforms.TransformType.FIXED);
                GlStateManager.popMatrix();
            }
            mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            RenderHelper.disableStandardItemLighting();
            GlStateManager.enableAlpha();
            GlStateManager.disableBlend();
            GlStateManager.color(1, 1, 1, 1);
        }
        BigDashboard.draw(t, x * x + y * y + z * z, BigDashboard.local(-x, -y, -z, f));                         // the concrete plinth + the big live operator screen
        GlStateManager.popMatrix();
    }

    /**
     * For a machine's own live renderer (S8Render, F9Render ...) that draws in the old model's px: when the machine is
     * full size, turn that frame into the full-size one so its cranes, ladles and vehicles are drawn at the same scale
     * and place as the big model. Call right after the renderer's scale(1/16). True if it did.
     */
    public static boolean frame(TileEntity t) {
        if (t.getWorld() == null) return false;
        IBlockState s = t.getWorld().getBlockState(t.getPos());
        if (!BlockBigMachine.formed(s)) return false;
        BigSpec sp = ((BlockBigMachine) s.getBlock()).spec();
        if (sp == null) return false;
        GlStateManager.translate(sp.t[0], sp.t[1], sp.t[2]);
        GlStateManager.scale(sp.k, sp.k, sp.k);
        GlStateManager.translate(-sp.a[0], -sp.a[1], -sp.a[2]);
        return true;
    }

    /** "minecraft:log", "minecraft:planks@2" or "ore:pfPartPlywood" */
    static ItemStack item(String id) {
        return ITEMS.computeIfAbsent(id, k -> {
            if (k.startsWith("ore:")) {
                List<ItemStack> l = OreDictionary.getOres(k.substring(4));
                return l.isEmpty() ? ItemStack.EMPTY : l.get(0).copy();
            }
            int at = k.indexOf('@');
            Item i = Item.getByNameOrId(at < 0 ? k : k.substring(0, at));
            return i == null ? ItemStack.EMPTY : new ItemStack(i, 1, at < 0 ? 0 : Integer.parseInt(k.substring(at + 1)));
        });
    }

    // ---- particles --------------------------------------------------------------------------------------------------
    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
        if (e.phase != TickEvent.Phase.END || mc.world == null || mc.player == null || mc.isGamePaused()) return;
        World w = mc.world;
        if ((w.getTotalWorldTime() & 1) != 0) return;
        Random rnd = w.rand;
        for (TileEntity t : w.loadedTileEntityList) {
            if (t.isInvalid() || t.getDistanceSq(mc.player.posX, mc.player.posY, mc.player.posZ) > 48 * 48) continue;
            BigSpec sp = spec(t);
            java.util.function.ToIntFunction<String> v = sp == null ? null : values(t);
            if (v == null) continue;
            EnumFacing f = facing(t);
            BigFx.tick(w, rnd, t, sp, f, lit(v, sp.run));
            for (BigSpec.Fx x : sp.fx) {
                if (!lit(v, x.when)) continue;
                double[] r = sp.real(x.at);
                double sx = x.spread * sp.k;
                Vec3d at = BigSpec.world(t.getPos(), f, new double[]{r[0] + (rnd.nextDouble() - 0.5) * sx, r[1] + (rnd.nextDouble() - 0.5) * sx * 0.5, r[2] + (rnd.nextDouble() - 0.5) * sx});
                spawn(w, rnd, x.kind, at);
            }
        }
    }

    private static void spawn(World w, Random r, String kind, Vec3d p) {
        double vx = (r.nextDouble() - 0.5) * 0.08, vz = (r.nextDouble() - 0.5) * 0.08;
        switch (kind) {
            case "sawdust" -> { for (int i = 0; i < 3; i++) w.spawnParticle(EnumParticleTypes.BLOCK_DUST, p.x, p.y, p.z, vx * 2, 0.06, vz * 2, net.minecraft.block.Block.getStateId(Blocks.PLANKS.getDefaultState())); }
            case "dust" -> { for (int i = 0; i < 2; i++) w.spawnParticle(EnumParticleTypes.BLOCK_DUST, p.x, p.y, p.z, vx, 0.04, vz, net.minecraft.block.Block.getStateId(Blocks.STONE.getDefaultState())); }
            case "sparks" -> { for (int i = 0; i < 3; i++) w.spawnParticle(EnumParticleTypes.FIREWORKS_SPARK, p.x, p.y, p.z, vx * 3, 0.05 + r.nextDouble() * 0.08, vz * 3); }
            case "steam" -> w.spawnParticle(EnumParticleTypes.CLOUD, p.x, p.y, p.z, vx * 0.3, 0.05, vz * 0.3);
            case "smoke" -> w.spawnParticle(EnumParticleTypes.SMOKE_NORMAL, p.x, p.y, p.z, vx * 0.2, 0.04, vz * 0.2);
            case "flame" -> { if (r.nextInt(3) == 0) w.spawnParticle(EnumParticleTypes.FLAME, p.x, p.y, p.z, 0, 0.01, 0); }
            case "spray" -> { for (int i = 0; i < 3; i++) w.spawnParticle(EnumParticleTypes.SPELL_MOB_AMBIENT, p.x, p.y, p.z, 0.75, 0.6, 0.4); }
            case "drip" -> w.spawnParticle(EnumParticleTypes.DRIP_WATER, p.x, p.y, p.z, 0, 0, 0);
            case "splash" -> { for (int i = 0; i < 3; i++) w.spawnParticle(EnumParticleTypes.WATER_SPLASH, p.x, p.y, p.z, vx, 0.1, vz); }
            case "lava" -> { if (r.nextInt(4) == 0) w.spawnParticle(EnumParticleTypes.LAVA, p.x, p.y, p.z, 0, 0, 0); }
            default -> w.spawnParticle(EnumParticleTypes.CRIT, p.x, p.y, p.z, vx, 0.05, vz);
        }
    }
}
