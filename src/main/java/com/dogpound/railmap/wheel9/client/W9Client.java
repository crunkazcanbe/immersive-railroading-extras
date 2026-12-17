package com.dogpound.railmap.wheel9.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.wheel9.ItemWheel9;
import com.dogpound.railmap.wheel9.W9Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 9 B client: item models (the screens are batch 7 E's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class W9Client {
    private W9Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : W9Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (W9Registry.item != null)
            for (ItemWheel9.Prod p : ItemWheel9.Prod.values())
                ModelLoader.setCustomModelResourceLocation(W9Registry.item, p.ordinal(), new ModelResourceLocation(RailMap.MODID + ":" + p.id, "inventory"));
    }
}
