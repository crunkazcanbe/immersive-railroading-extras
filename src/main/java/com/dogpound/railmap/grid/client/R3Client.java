package com.dogpound.railmap.grid.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.grid.R3Registry;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** R3 client: the arc flash suit's item models */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class R3Client {
    private R3Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Item i : R3Registry.SUIT) if (i != null) ModelLoader.setCustomModelResourceLocation(i, 0, new ModelResourceLocation(i.getRegistryName(), "inventory"));
    }
}
