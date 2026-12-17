package com.dogpound.railmap.body9.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.body9.Body9Registry;
import com.dogpound.railmap.body9.ItemBody9;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 9 #6-7 client: item models (the screens are batch 7 E's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Body9Client {
    private Body9Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Body9Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (Body9Registry.item != null)
            for (ItemBody9.Prod p : ItemBody9.Prod.values())
                ModelLoader.setCustomModelResourceLocation(Body9Registry.item, p.ordinal(), new ModelResourceLocation(RailMap.MODID + ":" + p.id, "inventory"));
    }
}
