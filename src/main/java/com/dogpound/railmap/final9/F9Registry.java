package com.dogpound.railmap.final9;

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
 * Batch 9 #10 (final assembly + test track) registers itself - no shared proxy lists touched. Screens are the batch 7 E
 * paged GUI (PacketDcs7 / GuiDcs7), so it needs no network channel of its own.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class F9Registry {
    private F9Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("final_assembly_hall", Material.IRON, TileFinalAssembly::new,
                "Final Assembly Hall: 100 t overhead crane lowers the body onto its bogies (centre pin laser), then piping, wiring and fit-out stations - every one a checklist with a QC stamp",
                "Three blocks wide. 12 V + 480 V 3φ. IR vehicles from the Locomotive Works in the incoming road, fit-out materials in the stores. HALL key, LOAD, BOGIES IN, crane the body, NEXT STEP at each station, QC STAMP, RELEASE TO TEST") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("static_test_bay", Material.IRON, TileStaticTest::new,
                "Static Test Bay: single-car brake test, megger insulation test, doors, lighting and HVAC function tests on a pit road with shop air and a 480 V shore supply",
                "Three blocks wide. 12 V + 480 V 3φ. Vehicles from the Final Assembly Hall. BAY key, LOAD, AIR ON, BRAKE TEST; SHORE OFF + MEGGER (isolate the electronics before 2500 V!); SHORE ON + DOORS / LIGHTS / HVAC; RECTIFY, SIGN OFF") {});
        BLOCKS.add(new BlockWideDesk("test_track_controller", Material.IRON, TileTestTrack::new,
                "Test Track Controller: drives the finished IR vehicle round the works test loop - acceleration, top speed, Sperling ride index, braking distance - then CERTIFIES and releases it",
                "Three blocks wide. 12 V + 120 / 240 V. Place it beside the test loop, put the vehicle on the loop with a locomotive, TEST key, BIND, AUTO (or each test), CERTIFY. Overrun guard brakes the train past the test radius") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileFinalAssembly.class, "final_assembly_hall");
        reg(TileStaticTest.class, "static_test_bay");
        reg(TileTestTrack.class, "test_track_controller");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
    }
}
