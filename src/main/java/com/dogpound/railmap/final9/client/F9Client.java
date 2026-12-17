package com.dogpound.railmap.final9.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.final9.F9Registry;
import com.dogpound.railmap.final9.TileFinalAssembly;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 9 #10 client: item models and the hall's live crane (F9Render); the screens are batch 7 E's GuiDcs7 */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class F9Client {
    private F9Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : F9Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        ClientRegistry.bindTileEntitySpecialRenderer(TileFinalAssembly.class, new F9Render());
    }
}
