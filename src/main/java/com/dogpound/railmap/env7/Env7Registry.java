package com.dogpound.railmap.env7;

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
import net.minecraftforge.fml.common.registry.GameRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 7 J (#91 #92 #93 #97 #99, environment) registers itself - no shared proxy lists touched. The desks reuse the
 * batch 7 D base (power7 P7Tile / P7Desk) and the batch-6 device screen (ops6 PacketOps6 / GuiOps6Screen).
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Env7Registry {
    private Env7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new P7Desk("flood_barrier_desk", TileFloodDesk::new,
                "Flood Barrier Control Desk: river stage, formation water, 8 flood gates, 3 drainage pumps, line closures",
                "Three blocks wide. 12 V + 240 / 480 V. FIND the Flood Gates (or Signal-Wrench one onto GATE); AUTO closes them at the CLOSE AT stage"));
        BLOCKS.add(new BlockFloodGate());
        BLOCKS.add(new P7Desk("slope_console", TileSlopeConsole::new,
                "Slope Stability Monitoring Console: piezometers, inclinometers, rain gauges, rockfall fences at 6 cuttings",
                "Three blocks wide. 12 V + 120 / 240 V. Signal-Wrench a track block in a cutting onto SITE; AUTO = TSR at RED, landslips close the line"));
        BLOCKS.add(new P7Desk("wind_park_desk", TileWindPark::new,
                "Wind Turbine Park Control Room: SCADA for 12 wind turbines - yaw, pitch, output, vibration, storm shutdown, curtailment",
                "Three blocks wide. 12 V + 120 / 240 V. FIND picks up the Wind Turbines within 512 blocks"));
        BLOCKS.add(new SafetyBlock("noise_station", TileNoiseStation::new, null,
                "Noise and Vibration Monitoring Station: Class 1 sound level meter on a mast + geophone + logger cabinet",
                "Place it beside the line near a town. 12 V + 120 / 240 V. LAeq / LAmax / PPV against day / night limits; RECOMMEND or IMPOSE slower trains"));
        BLOCKS.add(new P7Desk("water_plant_desk", TileWaterPlant::new,
                "Water Treatment Plant Desk: raw pump, coagulant + lime dosing, clarifier, 2 filters, UV, clear-water tank, high-lift pumps",
                "Three blocks wide, beside a pond or river. 12 V + 480 V. Supplies every Water Column and factory Water Inlet on the main"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileFloodDesk.class, "flood_barrier_desk");
        reg(TileSlopeConsole.class, "slope_console");
        reg(TileWindPark.class, "wind_park_desk");
        reg(TileNoiseStation.class, "noise_station");
        reg(TileWaterPlant.class, "water_plant_desk");
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
