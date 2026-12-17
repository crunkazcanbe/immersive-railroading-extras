package com.dogpound.railmap.trk7.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.trk7.Trk7Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 7 K client: item models (the screens are the batch-6 device screen, the controls come from the layouts) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Trk7Client {
    private Trk7Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Trk7Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
    }
}
