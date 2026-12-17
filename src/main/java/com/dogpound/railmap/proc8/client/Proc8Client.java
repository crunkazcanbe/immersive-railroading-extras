package com.dogpound.railmap.proc8.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.proc8.ItemProc8;
import com.dogpound.railmap.proc8.Proc8Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 8 C client: item models (the screens are dcs7's GuiDcs7, the stores vanilla chest screens) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Proc8Client {
    private Proc8Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Proc8Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        for (ItemProc8.P p : ItemProc8.P.values())
            ModelLoader.setCustomModelResourceLocation(Proc8Registry.product, p.ordinal(), new ModelResourceLocation(RailMap.MODID + ":proc8_" + p.id, "inventory"));
    }
}
