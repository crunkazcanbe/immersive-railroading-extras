package com.dogpound.railmap.shape8.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.shape8.ItemShape8;
import com.dogpound.railmap.shape8.Shape8Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 8 B client: item models (the screens are batch 7 E's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Shape8Client {
    private Shape8Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Shape8Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (Shape8Registry.item != null)
            for (ItemShape8.Prod p : ItemShape8.Prod.values())
                ModelLoader.setCustomModelResourceLocation(Shape8Registry.item, p.ordinal(), new ModelResourceLocation(RailMap.MODID + ":" + p.id, "inventory"));
    }
}
