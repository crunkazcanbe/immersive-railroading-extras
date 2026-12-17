package com.dogpound.railmap.stn7.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.client.render.Prims;
import com.dogpound.railmap.item.ItemContainer;
import com.dogpound.railmap.stn7.EntityAgv;
import com.dogpound.railmap.stn7.Stn7Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.RenderingRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 7 I client: item models (the screens are the batch-6 device screen) and the AGVs */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Stn7Client {
    private Stn7Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Stn7Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        RenderingRegistry.registerEntityRenderingHandler(EntityAgv.class, Agv::new);
    }

    /** a container AGV: low yellow chassis, eight wheels, lidar heads both ends, lift deck, status beacon, the box */
    static final class Agv extends Render<EntityAgv> {
        static final int[] BEACON = {0x606870, 0x30E060, 0xFFB020, 0x4090FF, 0xFF2020};

        Agv(RenderManager rm) { super(rm); shadowSize = 1.2f; }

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
            GlStateManager.rotate(-yaw, 0, 1, 0);
            Prims.begin();
            // chassis: 2.4 wide, 5.6 long
            Prims.box(-1.2, 0.25, -2.8, 1.2, 0.85, 2.8, 0xE0B020);
            Prims.box(-1.22, 0.3, -2.82, 1.22, 0.4, 2.82, 0x202226);                         // rubber bump strip
            for (double zz : new double[]{-2.82, 2.82}) Prims.box(-1.1, 0.42, zz - 0.02, 1.1, 0.6, zz + 0.02, 0xD02020);   // end bumpers
            for (double zz : new double[]{-2.2, -0.8, 0.8, 2.2})
                for (double xx : new double[]{-1.25, 0.95}) Prims.box(xx, 0, zz - 0.3, xx + 0.3, 0.5, zz + 0.3, 0x18181A);   // wheels
            for (double zz : new double[]{-2.85, 2.65}) Prims.box(-0.25, 0.55, zz, 0.25, 0.8, zz + 0.2, 0x303438);       // lidar heads
            Prims.box(-0.9, 0.86, -2.6, -0.5, 1.0, -2.2, 0x404448);                         // control box
            // lift deck + twist-lock cones
            double deck = 0.85 + dk * 0.5;
            Prims.box(-1.1, 0.85, -2.4, 1.1, deck + 0.12, 2.4, 0x3A3E44);
            for (double zz : new double[]{-2.3, 2.1}) for (double xx : new double[]{-1.05, 0.85}) Prims.box(xx, deck + 0.12, zz, xx + 0.2, deck + 0.24, zz + 0.2, 0xC0C4C8);
            // status beacon (full bright)
            int b = BEACON[Math.max(0, Math.min(4, e.beacon()))];
            Prims.emissive(true);
            Prims.box(0.75, 0.86, 2.2, 0.95, 1.25, 2.4, b);
            Prims.box(-0.95, 0.86, -2.4, -0.75, 1.25, -2.2, b);
            ItemStack s = e.load();
            if (!s.isEmpty()) {                                                                // a 20 ft box: corrugated sides, end doors, corner castings
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light % 65536, light / 65536f);
                int c = ItemContainer.colour(s);
                double y0 = deck + 0.24, y1 = y0 + 2.6;
                Prims.box(-1.2, y0, -3.0, 1.2, y1, 3.0, c);
                for (int k = 0; k < 14; k++) { double zz = -2.8 + k * 0.4; Prims.box(-1.23, y0 + 0.15, zz, 1.23, y1 - 0.15, zz + 0.18, Prims.shade(c, 0.85f)); }
                Prims.box(-1.1, y0 + 0.1, 3.0, 1.1, y1 - 0.1, 3.03, Prims.shade(c, 0.75f));
                for (double xx : new double[]{-0.4, 0.4}) Prims.box(xx - 0.04, y0 + 0.2, 3.03, xx + 0.04, y1 - 0.2, 3.07, 0x909498);   // locking bars
                for (double xx : new double[]{-1.24, 1.0}) for (double zz : new double[]{-3.02, 2.82}) for (double yy : new double[]{y0, y1 - 0.2})
                    Prims.box(xx, yy, zz, xx + 0.24, yy + 0.2, zz + 0.2, 0x404040);
            }
            Prims.end();
            GlStateManager.popMatrix();
            GlStateManager.enableLighting();
            super.doRender(e, x, y, z, yawIn, pt);
        }
    }
}
