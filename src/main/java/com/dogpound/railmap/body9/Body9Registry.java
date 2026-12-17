package com.dogpound.railmap.body9;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.block.BlockWideDesk;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 9 #6-7 (rolling stock works: boiler shop + carbody welding hall) registers itself (no shared proxy lists
 * touched). Both are three blocks wide; their screens are batch 7 E's (dcs7 PacketDcs7 / GuiDcs7), so no new network
 * channel, and they share batch 8 B's Shape8Tile (inventories as item handlers, EJECT, the factory ESD).
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Body9Registry {
    private Body9Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemBody9 item;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("boiler_shop", Material.IRON, TileBoilerShop::new,
                "Boiler Shop: 3-roll plate bending rolls, firebox + staybolt bay, rivet forge + 450 kN hydraulic riveter, tube expander, hydrostatic test pump with chart recorder",
                "Three blocks wide. 12 V + 480 V 3φ. Plates in the plate rack, steel / iron ingots (rivets, tubes, stays) + copper in the stock bin. NEW JOB, PASS / AUTO, ACCEPT, DRIVE, INSERT + EXPAND, FILL, PUMP, HOLD, WALKDOWN, rework, CERTIFY") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("carbody_hall", Material.IRON, TileCarbodyHall::new,
                "Carbody Welding Hall: underframe jig, sidewall / roof / end-wall jigs with 4 spot-weld robots, body-in-white framing jig, CMM dimensional check, monsoon water-tightness booth",
                "Three blocks wide. 12 V + 480 V 3φ. Plates in the steel rack, sheet in the sheet rack, rubber seals (sealant) + copper (electrode caps) in the consumables bin. NEW BODY, WELD, FRAME, MEASURE, STRAIGHTEN, SPRAY, INSPECT, SEAL, RELEASE") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        GameRegistry.registerTileEntity(TileBoilerShop.class, new ResourceLocation(RailMap.MODID, "boiler_shop"));
        GameRegistry.registerTileEntity(TileCarbodyHall.class, new ResourceLocation(RailMap.MODID, "carbody_hall"));
    }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(item = new ItemBody9());
    }
}
