package com.dogpound.railmap.log8.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.log8.*;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.client.registry.RenderingRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.util.HashMap;
import java.util.Map;

/** batch 8 E client: item models, the Blockbench part models the renderers draw, the renderers */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Log8Client {
    private Log8Client() {}

    /** Blockbench models drawn live (registered as variants of the remote so they are baked) */
    static final String[] PARTS = {"crane_trolley", "crane_hook", "stacker_base", "stacker_carriage", "factory_agv"};
    private static final Map<String, IBakedModel> BAKED = new HashMap<>();

    static IBakedModel baked(String name) {
        return BAKED.computeIfAbsent(name, n -> Minecraft.getMinecraft().getRenderItem().getItemModelMesher().getModelManager()
                .getModel(new ModelResourceLocation(RailMap.MODID + ":" + n, "inventory")));
    }

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Log8Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (Log8Registry.remote != null) {
            ModelLoader.setCustomModelResourceLocation(Log8Registry.remote, 0, new ModelResourceLocation(RailMap.MODID + ":crane_remote", "inventory"));
            ResourceLocation[] rl = new ResourceLocation[PARTS.length + 1];
            rl[0] = new ResourceLocation(RailMap.MODID, "crane_remote");
            for (int i = 0; i < PARTS.length; i++) rl[i + 1] = new ResourceLocation(RailMap.MODID, PARTS[i]);
            ModelBakery.registerItemVariants(Log8Registry.remote, rl);
        }
        BAKED.clear();
        RenderingRegistry.registerEntityRenderingHandler(EntityFactoryAgv.class, Log8Render.Agv::new);
        ClientRegistry.bindTileEntitySpecialRenderer(TileBridgeCrane.class, new Log8Render.Crane());
        ClientRegistry.bindTileEntitySpecialRenderer(TileAsrs.class, new Log8Render.Stacker());
        ClientRegistry.bindTileEntitySpecialRenderer(TileAsrsBay.class, new Log8Render.Bay());
        ClientRegistry.bindTileEntitySpecialRenderer(TileAsrsIo.class, new Log8Render.Io());
        ClientRegistry.bindTileEntitySpecialRenderer(TilePaintBooth.class, new Log8Render.Booth());
    }
}
