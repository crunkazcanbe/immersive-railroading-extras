package com.dogpound.railmap.engine9;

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
 * Batch 9 #8-9 (rolling stock works: power plants) registers itself (no shared proxy lists touched): the Diesel Engine
 * Works and the Traction Motor Works - both three blocks wide - and the engine item. Their screens are batch 7 E's
 * (dcs7 PacketDcs7 / GuiDcs7) through shape8.Shape8Tile, so no new network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Engine9Registry {
    private Engine9Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemEngine9 item;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("engine_works", Material.IRON, TileEngineWorks::new,
                "Diesel Engine Works: line-boring mill, crank / heads / turbo stations with DC nutrunners on a pallet line, and a soundproof test cell with a dynamometer",
                "Three blocks wide. 12 V + 480 V 3φ, diesel piped into the day tank. LOAD, BORE, FIT, RUN PASS (stage + pattern), TURN / END PLAY / PRIME, NEXT; cell: door, VENT, WATER, PRELUBE, START, DYNO, RUN-IN AUTO, CERTIFY") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("motor_works", Material.IRON, TileMotorWorks::new,
                "Traction Motor Works: coil winder, VPI resin plant + cure oven, rotor bay with a two-plane balancing machine, final assembly",
                "Three blocks wide. 12 V + 480 V 3φ. NEW STATOR, WINDER, SURGE CHECK, MOVE; VPI: LID, VAC PUMP, LEAK TEST, FILL, PRESSURE, VENT, DRAIN; OVEN + ROTATE; ROTOR, SPIN, CORRECT, ASSEMBLE - TO BENCH hands it to the Traction Motor Test Bench") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        GameRegistry.registerTileEntity(TileEngineWorks.class, new ResourceLocation(RailMap.MODID, "engine_works"));
        GameRegistry.registerTileEntity(TileMotorWorks.class, new ResourceLocation(RailMap.MODID, "motor_works"));
    }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(item = new ItemEngine9());
    }
}
