package com.dogpound.railmap.power7;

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

/**
 * Batch 7 D (#32 #35 #37 #38 #73 #74, power + test) registers itself - no shared proxy lists touched. Its screens use
 * the batch-6 device screen (ops6 PacketOps6 / GuiOps6Screen), so it needs no network channel of its own.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class P7Registry {
    private P7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new SafetyBlock("load_bank", TileLoadBank::new, null,
                "Load Bank Test Cabinet: 390 kW resistive load bank - six load step switches, blower, air-flow switch, meters",
                "Place it touching a 208 / 240 / 480 V grid block. 12 V + supply. BLOWER START, switch steps in, APPLY - a real load the grid feels. AUTO = genset test"));
        BLOCKS.add(new P7Desk("mimic_panel", TileMimicPanel::new,
                "Substation Mimic Panel: lit one-line diagram of a real bus - 8 breaker bays, feeder lines, PTW lamps, annunciator",
                "Three blocks wide. 12 V + 48 V DC / 120-240 V AC. Signal-Wrench a bus block onto BUS, AUTO FILL; select a bay, then CLOSE / OPEN (AUTHORITY key)"));
        BLOCKS.add(new P7Desk("cable_fault_bench", TileCableFault::new,
                "Cable Fault Location Bench: insulation tester, TDR, Murray bridge and a surge generator (thumper)",
                "Three blocks wide. 12 V + 120 / 240 V. Signal-Wrench a DEAD cable onto the LEAD clamp, pick a mode, TEST. SURGE needs the HV key"));
        BLOCKS.add(new SafetyBlock("battery_cell_monitor", TileCellMonitor::new, null,
                "Battery Cell Monitoring Cabinet: BMS for a Battery Storage - 24 modules, voltage / temperature / health each, balancing",
                "Place it touching a Battery Storage (or Signal-Wrench it onto BAT). 12 V + 48 V DC / 120-240 V AC. Replace weak modules with 2 Battery Cells"));
        BLOCKS.add(new P7Desk("motor_test_bench", TileMotorBench::new,
                "Traction Motor Test Bench: test bed, load machine, surge tester and the test-room console",
                "Three blocks wide. 12 V + 480 V. Hold a Traction Motor spare and LOAD; IR, RES, SURGE, RUN, LOAD tests; CERTIFY or REJECT to a core"));
        BLOCKS.add(new P7Desk("brake_dyno", TileBrakeDyno::new,
                "Brake Dynamometer: flywheel inertia dyno, 150 kW drive, brake rigging on a wheel tread, console",
                "Three blocks wide. 12 V + 480 V. Hold a Brake Block Set and LOAD; close the guard, AUTO 3 STOPS; CERTIFY or REJECT"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileLoadBank.class, "load_bank");
        reg(TileMimicPanel.class, "mimic_panel");
        reg(TileCableFault.class, "cable_fault_bench");
        reg(TileCellMonitor.class, "battery_cell_monitor");
        reg(TileMotorBench.class, "motor_test_bench");
        reg(TileBrakeDyno.class, "brake_dyno");
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
