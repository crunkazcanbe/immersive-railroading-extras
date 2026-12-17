package com.dogpound.railmap.engine9.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.engine9.Engine9Registry;
import com.dogpound.railmap.engine9.ItemEngine9;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 9 #8-9 client: item models (the screens are batch 7 E's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Engine9Client {
    private Engine9Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Engine9Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (Engine9Registry.item != null)
            for (ItemEngine9.Fam f : ItemEngine9.Fam.values())
                ModelLoader.setCustomModelResourceLocation(Engine9Registry.item, f.ordinal(), new ModelResourceLocation(RailMap.MODID + ":" + f.id, "inventory"));
    }
}
