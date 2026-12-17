package com.dogpound.railmap.sig7;

import com.dogpound.railmap.RailMap;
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

/** Registers batch 7 C (signalling test gear #21-30) on its own: no shared proxy lists touched. */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Sig7Registry {
    private Sig7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        add("aspect_proving_rack", TileProvingRack.class, TileProvingRack::new, new double[]{1, 0, 3, 15, 16, 13},
                "Signal aspect proving rack: proves six signals show the aspect they are commanded to (lamp proving / ECR)",
                "Wrench a signal onto a SLOT button. HOLD REAR holds the signal in rear of one not proved. 12 V + 120 / 240 V AC");
        add("route_release_cabinet", TileReleaseCabinet.class, TileReleaseCabinet::new, new double[]{1, 0, 3, 15, 16, 13},
                "Route release timer cabinet: approach locking, time release of cancelled routes, sectional release",
                "Works the dispatcher routes whose entrance signal is within 128 blocks. 12 V + 120 / 240 V AC");
        add("points_detection_panel", TileDetectionPanel.class, TileDetectionPanel::new, new double[]{0, 0, 2, 16, 14, 14},
                "Points detection test panel: four switches, commanded against proven, stroke times, swing test",
                "Wrench a switch's track onto a slot button. THROW needs the TEST ENABLE key. 12 V + 120 / 240 V AC");
        add("signal_relay_room", TileRelayRoom.class, TileRelayRoom::new, new double[]{0, 0, 1, 16, 16, 15},
                "Signal relay room rack: TPR / HR / DR / ECR relays for four signals, clicking with the real signals",
                "IN CIRCUIT a dead supply holds its signals at STOP. INSTRUCTOR FAULT + the meter = fault finding. 12 V + 120 / 240 V AC");
        add("braking_curve_calc", TileCurveCalc.class, TileCurveCalc::new, new double[]{0, 0, 1, 16, 14, 15},
                "Overspeed / braking curve calculator: brake rate, adhesion, gradient, reaction time -> stopping distances",
                "ISSUE key = train protection brakes covered trains to this curve. 12 V + 120 / 240 V AC");
        add("signal_data_logger", TileSignalLogger.class, TileSignalLogger::new, new double[]{1, 0, 3, 15, 16, 13},
                "Signal data logger: eight signals sampled every tick, 60 s buffer, trigger + freeze, tick-by-tick scroll",
                "Wrench signals onto the channel buttons. 12 V + 120 / 240 V AC");
        add("commissioning_desk", TileCommissioning.class, TileCommissioning::new, new double[]{0, 0, 0, 16, 14, 16},
                "Interlocking commissioning simulator: tests a junction's route table on the real interlocking",
                "Wrench signals onto ENTRY / EXIT, take the POSSESSION key, RUN. Signals stay out of use until certified. 12 V + 120 / 240 V AC");
        add("ctc_desk", TileCtcDesk.class, TileCtcDesk::new, new double[]{0, 0, 0, 16, 14, 16},
                "CTC dispatcher desk: automatic route setting (ARS), routes, flank protection, train describer",
                "ARS key ON = ARS rules within 256 blocks run. Set rules on the Signal Box map (ARS button). 12 V + 120 / 240 V AC");
        add("cab_code_rack", TileCabCodeRack.class, TileCabCodeRack::new, new double[]{1, 0, 3, 15, 16, 13},
                "Cab signal code rack: pulse codes 180 / 120 / 75 / 0 in the rails, ATC speed enforcement within 512 blocks",
                "IN SERVICE key = coded territory. Over the code speed: overspeed alarm, then penalty brake. 12 V + 120 / 240 V AC");
        for (Block b : BLOCKS) e.getRegistry().register(b);
    }

    private static void add(String id, Class<? extends TileEntity> c, java.util.function.Supplier<TileEntity> f, double[] box, String... tips) {
        BLOCKS.add(new SafetyBlock(id, f, box, tips));
        GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id));
    }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
