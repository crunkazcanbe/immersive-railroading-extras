package com.dogpound.railmap.steel8.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.steel8.*;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 8 A client: item models and the live moving parts (S8Render); the screens are the batch 7 E paged GUI */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class S8Client {
    private S8Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : S8Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (S8Registry.steel != null)
            for (ItemSteel.M m : ItemSteel.M.values()) ModelLoader.setCustomModelResourceLocation(S8Registry.steel, m.ordinal(), new ModelResourceLocation(RailMap.MODID + ":" + m.id, "inventory"));
        if (S8Registry.ladle != null) ModelLoader.setCustomModelResourceLocation(S8Registry.ladle, 0, new ModelResourceLocation(RailMap.MODID + ":steel_ladle", "inventory"));
        S8Render r = new S8Render();
        ClientRegistry.bindTileEntitySpecialRenderer(TileBof.class, r);
        ClientRegistry.bindTileEntitySpecialRenderer(TileLadleFurnace.class, r);
        ClientRegistry.bindTileEntitySpecialRenderer(TileLadleCrane.class, r);
        ClientRegistry.bindTileEntitySpecialRenderer(TileCaster.class, r);
        ClientRegistry.bindTileEntitySpecialRenderer(TileStripMill.class, r);
    }
}
