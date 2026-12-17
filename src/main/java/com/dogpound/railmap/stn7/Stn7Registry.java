package com.dogpound.railmap.stn7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.power7.P7Desk;
import com.dogpound.railmap.safety.SafetyBlock;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.EntityEntryBuilder;
import net.minecraftforge.fml.common.registry.GameRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 7 I (#53 #58 #64 #66 #67 #69, freight + stations) registers itself - no shared proxy lists touched. The screens
 * are the batch-6 device screen (ops6 PacketOps6 / GuiOps6Screen); the desks are the batch 7 D wrench-linkable desk.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Stn7Registry {
    private Stn7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new P7Desk("agv_dispatcher", TileAgvDispatcher::new,
                "AGV Dispatcher: control desk of a fleet of automated guided vehicles moving containers between cranes, rail lanes and truck gates",
                "Three blocks wide. 12 V + 120-240 V (chargers). Signal-Wrench a Container Terminal / rail / chest onto P1-P6, FROM + TO, DISPATCH or AUTO. FLEET key ON"));
        BLOCKS.add(new P7Desk("dg_panel", TileDgPanel::new,
                "Dangerous Goods Monitoring Panel: hazard classes of the real tank cars, wagons and containers in reach, segregation, leaks, gas detection, ventilation, isolation zones",
                "Three blocks wide. 12 V + 120-480 V (fans). PREV / NEXT a load, PROCEDURE, ISOLATE (AUTHORITY key), EVACUATE mushroom; TRANSFER key"));
        BLOCKS.add(new SafetyBlock("station_hvac", TileStationHvac::new, null,
                "Station HVAC Control Cabinet: air handler, heat-pump coil and filter feeding four zones - temperature, fans, fresh-air dampers, CO2, energy",
                "12 V + 208 / 240 / 480 V. Signal-Wrench a block onto Z1-Z4 (room sensors), CONTROL key ON. FILTER needs 4 paper (hand or cupboard)"));
        BLOCKS.add(new SafetyBlock("fare_console", TileFareConsole::new, null,
                "Fare Inspection Gate Console: drives the fare gates + Pride Card readers within reach - rules, accessible mode, free flow, emergency, counts, inspection",
                "12 V + 120 / 240 V. FARE RULE / READERS / PUNCH selectors, ACCESSIBLE + FREE FLOW keys, EMERGENCY mushroom; INSPECT the passenger at the console"));
        BLOCKS.add(new P7Desk("energy_desk", TileEnergyDesk::new,
                "Station Energy Management Desk: meters and switches the station's lighting, HVAC, lifts, shops and chargers - schedules, demand limit",
                "Three blocks wide. 12 V + 120 / 240 V. Each group ON / AUTO / OFF (AUTHORITY key), service hours, DEMAND LIMIT. Life-safety loads are never switched"));
        BLOCKS.add(new SafetyBlock("access_test_panel", TileAccessTest::new, null,
                "Station Accessibility Test Panel: tests lifts, tactile paving, PA, PIS, platform gaps, step-free route, help points and toilets of the real station",
                "12 V + 120 / 240 V. Signal-Wrench the street ENTRANCE + PLATFORM floor blocks, then RUN ALL. REPORT prints the result"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileAgvDispatcher.class, "agv_dispatcher");
        reg(TileDgPanel.class, "dg_panel");
        reg(TileStationHvac.class, "station_hvac");
        reg(TileFareConsole.class, "fare_console");
        reg(TileEnergyDesk.class, "energy_desk");
        reg(TileAccessTest.class, "access_test_panel");
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }

    @SubscribeEvent
    public static void entities(RegistryEvent.Register<EntityEntry> e) {
        e.getRegistry().register(EntityEntryBuilder.create().entity(EntityAgv.class).id(new ResourceLocation(RailMap.MODID, "agv"), 7871)
                .name(RailMap.MODID + ".agv").tracker(128, 1, false).build());
    }
}
