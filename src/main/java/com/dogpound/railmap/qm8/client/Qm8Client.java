package com.dogpound.railmap.qm8.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.qm8.Cert;
import com.dogpound.railmap.qm8.ItemBottledDrink;
import com.dogpound.railmap.qm8.Qm8Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 8 F client: item models + the mill test certificate on every certified item's tooltip (screens are dcs7's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Qm8Client {
    private Qm8Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Qm8Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        for (int i = 0; i < ItemBottledDrink.NAMES.length; i++) {
            ModelLoader.setCustomModelResourceLocation(Qm8Registry.drink, i, new ModelResourceLocation(RailMap.MODID + ":qm8_drink_" + ItemBottledDrink.NAMES[i], "inventory"));
            ModelLoader.setCustomModelResourceLocation(Qm8Registry.drink, ItemBottledDrink.CASE | i, new ModelResourceLocation(RailMap.MODID + ":qm8_case_" + ItemBottledDrink.NAMES[i], "inventory"));
        }
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent e) { Cert.tooltip(e.getItemStack(), e.getToolTip()); }
}
