package com.dogpound.railmap.track9.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.track9.ItemTrack9;
import com.dogpound.railmap.track9.Track9Registry;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 9 track works client: item models + the mill record on rails (the screens are batch 7 E's GuiDcs7) */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Track9Client {
    private Track9Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Track9Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (Track9Registry.item != null)
            for (ItemTrack9.Prod p : ItemTrack9.Prod.values())
                ModelLoader.setCustomModelResourceLocation(Track9Registry.item, p.ordinal(), new ModelResourceLocation(RailMap.MODID + ":" + p.id, "inventory"));
    }

    /** rails and rail lengths from the rail mill carry its record (profile, length, FRT, straightness) */
    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent e) {
        ItemStack s = e.getItemStack();
        if (s.isEmpty() || s.getItem() instanceof ItemTrack9 || !s.hasTagCompound() || !s.getTagCompound().hasKey("t9rec")) return;
        for (String l : s.getTagCompound().getString("t9rec").split("\n")) e.getToolTip().add("§b" + l);
    }
}
