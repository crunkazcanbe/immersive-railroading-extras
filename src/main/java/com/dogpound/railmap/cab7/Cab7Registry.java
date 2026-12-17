package com.dogpound.railmap.cab7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.safety.SafetyBlock;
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
 * Batch 7 A cab equipment registers itself (no shared proxy lists touched): master traction controller, dual air-brake
 * console, HV traction cabinet, multifunction driver display, traction mode selector, shunting joystick console and
 * the cab fault-injection switchboard. Their screens use batch 6 E's device-screen packet (ops6.PacketOps6).
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Cab7Registry {
    private Cab7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new SafetyBlock("cab_master_controller", TileMasterController::new, new double[]{1, 0, 1, 15, 16, 15},
                "Master Traction Controller: notched power handle OFF / SHUNT / 1-8 / FULL, reverser, control key, TE / power / speed / motor-temp gauges",
                "Place it by the track (or ride the loco and click). 12 V + 120/240 V. CONTROL key ON, reverser, then click the handle to notch up (sneak-click to notch back)"));
        BLOCKS.add(new SafetyBlock("cab_air_brake_console", TileAirBrakeConsole::new, new double[]{1, 0, 1, 15, 16, 15},
                "Dual Air-Brake Console: automatic brake valve RELEASE / RUNNING / LAP / SERVICE / EMERGENCY, independent brake, MR / ER / BP / BC gauges",
                "12 V + 120/240 V. CUT-IN key, then click a handle to move it toward EMERGENCY / FULL (sneak-click back toward RELEASE)"));
        BLOCKS.add(new SafetyBlock("cab_hv_cabinet", TileHvCabinet::new, null,
                "HV Traction Cabinet: main isolator, earth switch, line contactor, 4 traction inverter modules with MCBs + HV fuses behind opening doors",
                "12 V + 480 V 3-phase aux. Links to the nearest loco and really gates its traction. Isolate + EARTH before opening the doors; FAULT RESET after a trip"));
        BLOCKS.add(new SafetyBlock("cab_driver_display", TileDriverDisplay::new, new double[]{1, 0, 2, 15, 16, 14},
                "Multifunction Driver Display: 7 pages (speed, traction, brakes, route profile, power, faults, restrictions) with PAGE / ENTER / ESC / arrow keys",
                "12 V + 120/240 V. PAGE or the arrows change page, UP / DOWN pick a line, ENTER acts (acknowledge a fault, change range). SCREEN opens it full size"));
        BLOCKS.add(new SafetyBlock("cab_mode_selector", TileModeSelector::new, new double[]{2, 0, 3, 14, 16, 13},
                "Traction Mode Selector: FREIGHT / PASSENGER / HEAVY HAUL / LOW ADHESION / ECONOMY - changes power ramp, power cap and brake rate",
                "12 V + 120/240 V. Turn the selector, then CONFIRM (only at a stand or with the power handle OFF)"));
        BLOCKS.add(new SafetyBlock("cab_shunt_console", TileShuntConsole::new, new double[]{1, 0, 1, 15, 16, 15},
                "Shunting Joystick Console: creep / coupling control, target coupling speed, live distance to the next vehicle, deadman and E-stop",
                "12 V + 120/240 V. SHUNT CONTROL key ON, push the joystick (sneak-click pulls back), COUPLING AUTO slows for the coupling. Press DEADMAN while moving"));
        BLOCKS.add(new SafetyBlock("cab_fault_board", TileFaultBoard::new, new double[]{0, 0, 10, 16, 16, 16},
                "Cab Fault-Injection Switchboard: 8 instructor faults (sensors, blower, inverter, line contactor, earth fault, BP leak, compressor) with symptoms + procedures",
                "12 V + 120/240 V. INSTRUCTOR key ON, flip a switch to FAULT: the linked loco really gets it. INFO steps through the procedures"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileMasterController.class, "cab_master_controller");
        reg(TileAirBrakeConsole.class, "cab_air_brake_console");
        reg(TileHvCabinet.class, "cab_hv_cabinet");
        reg(TileDriverDisplay.class, "cab_driver_display");
        reg(TileModeSelector.class, "cab_mode_selector");
        reg(TileShuntConsole.class, "cab_shunt_console");
        reg(TileFaultBoard.class, "cab_fault_board");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
