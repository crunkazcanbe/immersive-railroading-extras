package com.dogpound.railmap.cab7.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.cab7.Cab7Registry;
import com.dogpound.railmap.cab7.TileAirBrakeConsole;
import com.dogpound.railmap.cab7.TileCab7;
import com.dogpound.railmap.cab7.TileMasterController;
import com.dogpound.railmap.cab7.TileShuntConsole;
import com.dogpound.railmap.client.render.Prims;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Batch 7 A client: item models, and the cab handles drawn moving - the master controller's power handle swinging
 * through its notches, the two brake valve handles turning between their positions, the shunting joystick tilting.
 * Pivots (model px, north-facing) match tools/gen_bb_batch7a.py.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Cab7Client {
    private Cab7Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Cab7Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        Handles h = new Handles();
        ClientRegistry.bindTileEntitySpecialRenderer(TileMasterController.class, h);
        ClientRegistry.bindTileEntitySpecialRenderer(TileAirBrakeConsole.class, h);
        ClientRegistry.bindTileEntitySpecialRenderer(TileShuntConsole.class, h);
    }

    static final class Handles extends TileEntitySpecialRenderer<TileCab7> {
        private static final Map<TileCab7, float[]> EASE = new WeakHashMap<>();

        static int turns(net.minecraft.util.EnumFacing f) { return f.getHorizontalIndex() == 2 ? 0 : f.getHorizontalIndex() == 3 ? 1 : f.getHorizontalIndex() == 0 ? 2 : 3; }

        @Override
        public void render(TileCab7 te, double x, double y, double z, float pt, int destroy, float alpha) {
            if (te.getWorld() == null || x * x + y * y + z * z > 48 * 48) return;
            float[] t = new float[3];
            if (te instanceof TileMasterController) t[0] = -40f + 8.5f * clamp(te.controls().get("notch"), 0, 10);
            else if (te instanceof TileAirBrakeConsole) { t[0] = -48f + 24f * clamp(te.controls().get("autoh"), 0, 4); t[1] = -48f + 24f * clamp(te.controls().get("indh"), 0, 4); }
            else if (te instanceof TileShuntConsole) t[0] = 12f * (clamp(te.controls().get("joyv"), 0, 6) - 3);
            float[] e = EASE.computeIfAbsent(te, k -> t.clone());
            for (int i = 0; i < 3; i++) e[i] += (t[i] - e[i]) * 0.25f;
            int l = te.getWorld().getCombinedLight(te.getPos().up(), 0);
            GlStateManager.pushMatrix();
            GlStateManager.translate(x + 0.5, y, z + 0.5);
            GlStateManager.rotate(-90f * turns(te.controlFacing()), 0, 1, 0);
            GlStateManager.translate(-0.5, 0, -0.5);
            GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
            GlStateManager.disableCull();
            GlStateManager.disableLighting();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
            Prims.begin();
            if (te instanceof TileMasterController) powerHandle(e[0]);
            else if (te instanceof TileAirBrakeConsole) { brakeHandle(4.6, e[0], 0xB02020); brakeHandle(11.4, e[1], 0x303030); }
            else if (te instanceof TileShuntConsole) joystick(e[0]);
            Prims.end();
            GlStateManager.enableLighting();
            GlStateManager.enableCull();
            GlStateManager.popMatrix();
        }

        static float clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

        /** master controller: pivot (11.25, 12.75, 8.0), swings about x; + = forward (away from the driver) */
        private static void powerHandle(float ang) {
            GlStateManager.pushMatrix();
            GlStateManager.translate(11.25, 12.75, 8.0);
            GlStateManager.rotate(ang, 1, 0, 0);
            Prims.box(-0.6, -0.4, -0.6, 0.6, 0.6, 0.6, 0x2A2C30);                 // hub
            Prims.box(-0.28, 0.6, -0.28, 0.28, 4.6, 0.28, 0x8A9096);                 // shaft
            Prims.box(-1.3, 4.6, -0.75, 1.3, 5.7, 0.75, 0x141414);                   // T-grip
            Prims.box(-0.35, 5.7, -0.35, 0.35, 5.9, 0.35, 0xD02020);                 // grip cap
            Prims.box(-0.12, 0.2, -0.65, 0.12, 0.5, -0.6, 0xF0F0F0);                 // notch pointer
            GlStateManager.popMatrix();
        }

        /** brake valve: pivot (cx, 12.4, 7.0), turns about y; the arm points at the driver (-z), + = to the driver's right */
        private static void brakeHandle(double cx, float ang, int knob) {
            GlStateManager.pushMatrix();
            GlStateManager.translate(cx, 12.4, 7.0);
            GlStateManager.rotate(ang, 0, 1, 0);
            Prims.box(-0.55, 0, -0.55, 0.55, 0.7, 0.55, 0x8A9096);                    // boss + nut
            Prims.box(-0.3, 0.35, -3.6, 0.3, 0.7, 0, 0x6A7076);                       // arm
            Prims.box(-0.55, 0.3, -4.4, 0.55, 1.6, -3.4, knob);                       // knob
            Prims.box(-0.35, 1.6, -4.2, 0.35, 1.75, -3.6, Prims.shade(knob, 1.3f));
            GlStateManager.popMatrix();
        }

        /** shunting joystick: pivot (11, 11.4, 7.0), tilts about x by 12 degrees a step */
        private static void joystick(float ang) {
            GlStateManager.pushMatrix();
            GlStateManager.translate(11.0, 11.4, 7.0);
            GlStateManager.rotate(ang, 1, 0, 0);
            Prims.box(-0.22, 0, -0.22, 0.22, 3.0, 0.22, 0x8A9096);                     // shaft
            Prims.box(-0.6, 3.0, -0.7, 0.6, 5.4, 0.7, 0x1A1A1C);                       // grip
            Prims.box(-0.35, 5.4, -0.35, 0.35, 5.65, 0.35, 0xF0D020);                  // top button
            Prims.box(-0.15, 4.0, -0.78, 0.15, 4.6, -0.7, 0xD02020);                   // trigger
            GlStateManager.popMatrix();
        }
    }
}
