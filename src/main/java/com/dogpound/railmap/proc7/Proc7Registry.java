package com.dogpound.railmap.proc7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.block.BlockWideDesk;
import com.dogpound.railmap.safety.SafetyBlock;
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
 * Batch 7 H (#107-110, #57, factory 2) registers itself (no shared proxy lists touched): Weigh-Feeder, Compressor
 * Sequencing Cabinet, Waste Heat Recovery Panel, Energy Optimization Console, Bulk Cargo Flow Control Room. Their screens
 * are batch 7 E's (dcs7 PacketDcs7 / GuiDcs7), so no new network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Proc7Registry {
    private Proc7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new SafetyBlock("weigh_feeder", TileWeighFeeder::new, new double[]{0, 0, 0, 16, 16, 16},
                "Industrial Weigh-Feeder: a belt feeder on load cells under a hopper - meters a TARGET MASS FLOW onto the factory conveyor below / beside it",
                "12 V + 480 V 3φ. HOPPER door, RUN key, MODE MAN / AUTO / BATCH, SETPOINT 0.5-12 t/h, GATE, VIBRATOR, ZERO, SPAN CAL, totalizer"));
        BLOCKS.add(new SafetyBlock("compressor_seq", TileCompressorSeq::new, null,
                "Compressor Sequencing Cabinet: 4 screw compressors loaded / unloaded by the header pressure, lead rotation by hours, trips, service",
                "12 V + 480 V 3φ. Feeds Maintenance Depot receivers and pneumatic plants within 48 blocks. HOA per compressor, SETPOINT, LEAD, LEAK TEST, ENGINEER key"));
        BLOCKS.add(new SafetyBlock("heat_recovery", TileHeatRecovery::new, new double[]{1, 0, 3, 15, 16, 13},
                "Waste Heat Recovery Control Panel: stack heat from the hot plants routed to grain dryers (coal saved), combustion-air preheat (less energy) or the dump",
                "12 V + 120-240 V AC. PUMP key, DRYERS / PREHEAT / DUMP valves, AUTO DUMP key, SOOT BLOW, RESET. Within 32 blocks"));
        BLOCKS.add(new SafetyBlock("energy_optimizer", TileEnergyOpt::new, new double[]{2, 0, 3, 14, 16, 13},
                "Factory Energy Optimization Console: moves energy-hungry plants onto off-peak / surplus power and still meets each job's deadline",
                "12 V + 120-240 V AC. STRATEGY, DEMAND LIMIT, BYPASS key, per-plant job: QTY, DEADLINE, FLEX / MUST RUN. Within 48 blocks"));
        BLOCKS.add(new BlockWideDesk("bulk_flow", Material.IRON, TileBulkFlow::new,
                "Bulk Cargo Flow Control Room: process-flow touchscreen over the grain bins, pits, legs, dryers, loadouts, conveyors and weigh-feeders",
                "Three blocks wide. 12 V + 120-240 V AC. Select a unit, START / STOP / OPEN / CLOSE / ROUTE / SPEED, LOAD TRAIN sequence, master E-STOP") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileWeighFeeder.class, "weigh_feeder");
        reg(TileCompressorSeq.class, "compressor_seq");
        reg(TileHeatRecovery.class, "heat_recovery");
        reg(TileEnergyOpt.class, "energy_optimizer");
        reg(TileBulkFlow.class, "bulk_flow");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
