package com.dogpound.railmap.big;

import com.dogpound.railmap.RailMap;
import net.minecraft.block.Block;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

/** the invisible part block every full-size machine shares (registers itself; no shared proxy lists touched) */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class BigRegistry {
    private BigRegistry() {}

    public static BlockBigPart part;
    public static BlockBigPort portCtl, portPwr;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        e.getRegistry().register(part = new BlockBigPart());
        GameRegistry.registerTileEntity(TileBigPart.class, new ResourceLocation(RailMap.MODID, "big_part"));
        e.getRegistry().registerAll(portCtl = new BlockBigPort(true), portPwr = new BlockBigPort(false));
        GameRegistry.registerTileEntity(TileBigPort.class, new ResourceLocation(RailMap.MODID, "big_port"));
    }
}
