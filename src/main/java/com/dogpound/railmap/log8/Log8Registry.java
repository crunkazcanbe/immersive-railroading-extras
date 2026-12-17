package com.dogpound.railmap.log8;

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
 * Batch 8 E (factory logistics: #17 overhead bridge crane, #18 AS/RS high-bay warehouse, #19 factory AGV fleet, #20 paint
 * shop + curing oven) registers itself - no shared proxy lists touched; own network channel (PacketLog8). Screens are
 * the batch-6 device screen (ops6 PacketOps6 / GuiOps6Screen); the desks are the batch 7 D wrench-linkable desk.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Log8Registry {
    private Log8Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static Item remote;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        PacketLog8.init();
        BLOCKS.add(new SafetyBlock("bridge_crane", TileBridgeCrane::new, null,
                "Overhead Bridge Crane: main control panel + runway isolator of a double-girder EOT crane - bridge, crab and 4-fall hook block over the bay behind it",
                "12 V + 480 V. Signal-Wrench the far corner onto CORNER. MAIN key, START; inch from the panel or pair a Crane Radio Remote (sneak + right-click) and set CONTROL to RADIO"));
        BLOCKS.add(new P7Desk("asrs_controller", TileAsrs::new,
                "AS/RS Controller: warehouse control desk of an automated high-bay warehouse - stacker crane, rack map, stock, store / retrieve",
                "Three blocks wide. 12 V + 480 V. Signal-Wrench the P&D station onto IO and the aisle end onto END; rack modules along the aisle. SYSTEM key, AUTO stores what arrives"));
        BLOCKS.add(new SafetyBlock("asrs_bay", TileAsrsBay::new, null,
                "AS/RS High-Bay Rack Module: one bay of the high-bay rack - two tote locations of 9 slots (real storage), location label + lamp",
                "Stack them up both sides of the aisle, facing it. Click a tote to open it. The AS/RS controller finds them"));
        BLOCKS.add(new SafetyBlock("asrs_io", TileAsrsIo::new, new double[]{0, 0, 0, 16, 14, 16},
                "AS/RS P&D Conveyor Station: the aisle head's inbound + outbound conveyor lanes, light curtain, barcode reader",
                "Belts / hoppers / AGVs put goods in (inbound) and take retrievals out (outbound). Click a lane to open it. 12 V for the reader"));
        BLOCKS.add(new P7Desk("factory_agv_desk", TileFactoryAgv::new,
                "Factory AGV Fleet Desk: dispatches small tote AGVs carrying parts between machine hatches, belts and stores along taught routes",
                "Three blocks wide. 12 V + 120-240 V (chargers). Signal-Wrench stations onto P1-P6; FROM + TO, WAYPOINT to teach a route; DISPATCH or AUTO. FLEET key ON"));
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigUnit("paint_booth", net.minecraft.block.material.Material.IRON, TilePaintBooth::new, null, true,
                "Paint Booth: downdraft spray booth with two paint robots, paint kitchen (5 pigment tanks), colour mixing, film thickness, filter wall, LEL monitor",
                "Three blocks wide. 12 V + 480 V. Dyes in the kitchen, tint selectors, MIX; parts in the IN hatch come out WET. TRAIN: wrench the bay rail onto RAIL, PAINT TRAIN"));
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigUnit("curing_oven", net.minecraft.block.material.Material.IRON, TileCuringOven::new, null, false,
                "Paint Curing Oven: 18 kW electric convection oven - purge, setpoint, high-limit, solvent LEL, door interlock, chart recorder",
                "12 V + 480 V. EXHAUST fan ON, OVEN key, START (purge then heat). Wet painted parts cure in the rack"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileBridgeCrane.class, "bridge_crane");
        reg(TileAsrs.class, "asrs_controller");
        reg(TileAsrsBay.class, "asrs_bay");
        reg(TileAsrsIo.class, "asrs_io");
        reg(TileFactoryAgv.class, "factory_agv_desk");
        reg(TilePaintBooth.class, "paint_booth");
        reg(TileCuringOven.class, "curing_oven");
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(remote = new ItemCraneRemote());
    }

    @SubscribeEvent
    public static void entities(RegistryEvent.Register<EntityEntry> e) {
        e.getRegistry().register(EntityEntryBuilder.create().entity(EntityFactoryAgv.class).id(new ResourceLocation(RailMap.MODID, "factory_agv"), 7883)
                .name(RailMap.MODID + ".factory_agv").tracker(96, 1, false).build());
    }
}
