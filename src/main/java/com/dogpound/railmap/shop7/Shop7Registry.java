package com.dogpound.railmap.shop7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.depot.DepotBlock;
import net.minecraft.block.Block;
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
 * Batch 7 F workshop (#72 #75 #76 #77 #80) registers itself (no shared proxy lists touched): the Bogie Alignment
 * Rig, the Train Wiring Test Rack, the Automatic Parts Washer, the Fleet Reliability Dashboard, the Bearing Vibration
 * Analyzer - and its own network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Shop7Registry {
    private Shop7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemVibAnalyzer analyzer;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        PacketShop7.init();
        BLOCKS.add(new DepotBlock("bogie_align_rig", TileAlignRig::new, null,
                "Bogie Alignment Rig: pit fixture with hydraulic clamps, laser tracker mast, wheel load cells and drive rollers",
                "Beside the track (vehicle within 4 blocks). CLAMP, LASER key, MEASURE, adjust TRAM / YAW / SHIM, PRINT the certificate. Mains + 12 V"));
        BLOCKS.add(new DepotBlock("wiring_test_rack", TileWiringRack::new, new double[]{1, 0, 2, 15, 16, 14},
                "Train Wiring Test Rack: card bay, continuity / insulation (megger) / I-O / comms tester, quarantine bin, charger bay",
                "Put control cards or signal modules in the CARD BAY, pick SLOT + TEST, RUN. Charges vibration analyzers. Mains + 12 V"));
        BLOCKS.add(new DepotBlock("parts_washer", TilePartsWasher::new, new double[]{0, 0, 1, 16, 16, 15},
                "Automatic Parts Washer: heated spray cabinet, turntable basket, detergent dosing, oil skimmer, rinse and dryer",
                "Parts in the BASKET, set TEMP / CHEMISTRY / TIME / PRESSURE / RINSE / DRY, START. Water + detergent (slime). Mains + 12 V"));
        BLOCKS.add(new DepotBlock("reliability_dashboard", TileReliability::new, new double[]{0, 0, 3, 16, 16, 12.4},
                "Fleet Reliability Dashboard: wall of KPI screens over a console - MDBF, failure rate, availability, turnaround, component life",
                "Reads the depot's real records. PERIOD / FLEET / TARGET knobs, SCREEN for the full report, PRINT a book. 12 V"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileAlignRig.class, "bogie_align_rig");
        reg(TileWiringRack.class, "wiring_test_rack");
        reg(TilePartsWasher.class, "parts_washer");
        reg(TileReliability.class, "reliability_dashboard");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
        e.getRegistry().register(analyzer = new ItemVibAnalyzer());
    }
}
