package com.dogpound.railmap.tech8.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.tech8.ItemTech8;
import com.dogpound.railmap.tech8.Tech8Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 8 D client: item models (the screens are dcs7's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Tech8Client {
    private Tech8Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Tech8Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        for (ItemTech8.M m : ItemTech8.M.values())
            ModelLoader.setCustomModelResourceLocation(Tech8Registry.material, m.ordinal(), new ModelResourceLocation(RailMap.MODID + ":tech8_" + m.id, "inventory"));
    }
}
