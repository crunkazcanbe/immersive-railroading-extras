package com.dogpound.railmap.furn10b.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.furn10b.F10bRegistry;
import com.dogpound.railmap.furn10b.ItemFurnPart;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 10 B client: item models (the screens are batch 7 E's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class F10bClient {
    private F10bClient() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : F10bRegistry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (F10bRegistry.part != null)
            for (ItemFurnPart.Part p : ItemFurnPart.Part.values())
                ModelLoader.setCustomModelResourceLocation(F10bRegistry.part, p.ordinal(), new ModelResourceLocation(RailMap.MODID + ":" + p.id, "inventory"));
    }
}
