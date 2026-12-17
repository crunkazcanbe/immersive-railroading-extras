package com.dogpound.railmap.shop7.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.shop7.Shop7Registry;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 7 F client: item models and the vibration analyzer's screen (the machines use GuiOps6Screen) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Shop7Client {
    private Shop7Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Shop7Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (Shop7Registry.analyzer != null) ModelLoader.setCustomModelResourceLocation(Shop7Registry.analyzer, 0, new ModelResourceLocation(RailMap.MODID + ":vibration_analyzer", "inventory"));
    }

    public static void receive(NBTTagCompound t) {
        Minecraft mc = Minecraft.getMinecraft();
        switch (t.getString("op")) {
            case "vibopen" -> mc.displayGuiScreen(new GuiVibration(t));
            case "vibres" -> { if (mc.currentScreen instanceof GuiVibration g && g.unit().equals(t.getString("unit"))) g.update(t); }
            default -> { }
        }
    }
}
