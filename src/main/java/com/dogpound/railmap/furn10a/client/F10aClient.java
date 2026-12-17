package com.dogpound.railmap.furn10a.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.furn10a.F10aRegistry;
import com.dogpound.railmap.furn10a.ItemPfPart;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 10 A client: item models (the screens are batch 7 E's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class F10aClient {
    private F10aClient() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : F10aRegistry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (F10aRegistry.part != null)
            for (ItemPfPart.Var v : ItemPfPart.VARS)
                ModelLoader.setCustomModelResourceLocation(F10aRegistry.part, v.meta, new ModelResourceLocation(RailMap.MODID + ":" + v.id, "inventory"));
    }
}
