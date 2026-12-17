package com.dogpound.railmap.big7.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.big7.Big7Registry;
import com.dogpound.railmap.big7.TileTwin;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 7 L client: item models + the digital twin's table renderer (the screens are the batch-6 device screen) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Big7Client {
    private Big7Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Big7Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        ClientRegistry.bindTileEntitySpecialRenderer(TileTwin.class, new TwinRenderer());
    }
}
