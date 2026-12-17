package com.dogpound.railmap.room7;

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
 * Batch 7 B (#11 #12 #14 #15 #18 #20, the control room) registers itself - no shared proxy lists touched. Screens use
 * batch 6 E's device-screen channel (ops6 PacketOps6.Screen / Scr / GuiOps6Screen).
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Room7Registry {
    private Room7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new SafetyBlock("ops_wall", TileOpsWall::new, new double[]{0, 0, 11, 16, 16, 16},
                "Regional Operations Wall tile: wall screen; tiles side by side join into one video wall up to 6 x 4",
                "12 V + 120-240 V AC on the bottom-left tile. Regions = dispatcher territories: trains, line status, disruptions, power, alarms"));
        BLOCKS.add(new BlockWideDesk("regulation_desk", Material.IRON, TileRegDesk::new,
                "Train Regulation Desk: pick a driverless service, HOLD / REGULATE / SHORT-TURN / CANCEL it; headway, priority, overtaking and recovery knobs",
                "Three blocks wide. 12 V + 120-240 V AC. DESK key ON, PREV / NEXT to pick a train, SCREEN for the full train list") {});
        BLOCKS.add(new SafetyBlock("recovery_calculator", TileRecoveryCalc::new, new double[]{1, 0, 2, 15, 16, 15},
                "Timetable Recovery Calculator: forecasts booked / as running / revised departures after delays, blocks and missed connections",
                "12 V + 120-240 V AC. CALC, compare on the SCREEN, AUTHORISE key + APPLY puts the plan on the trains, PRINT the revised timetable"));
        BLOCKS.add(new BlockWideDesk("partition_controller", Material.IRON, TilePartition::new,
                "Network Partition Controller: splits the railway into dispatcher territories with their own dispatcher, permits and alarms",
                "Three blocks wide. 12 V + 120-240 V AC. ADMIN key, NEW (SIZE knob, a renamed Name Tag names it), CORNER A / B where you stand") {});
        BLOCKS.add(new SafetyBlock("priority_selector", TilePrioritySelector::new, new double[]{1, 1, 10, 15, 15, 16},
                "Traffic Priority Selector: emergency / passenger / mail / perishables / freight levels and the policy mode the dispatcher works to",
                "12 V. Turn the class knobs (staged), AUTHORISE key + APPLY puts the policy in force; needs OVERTAKING on at the regulation desk"));
        BLOCKS.add(new SafetyBlock("handover_terminal", TileHandover::new, new double[]{2, 0, 2, 14, 16, 14},
                "Dispatcher Handover Terminal: shift report (faults, held trains, permits, disabled gear, incidents); the incoming dispatcher must acknowledge",
                "12 V. TERR knob, OFFER (outgoing), read every SCREEN page, ACCEPT (incoming). SIGN OFF leaves the territory unstaffed"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileOpsWall.class, "ops_wall");
        reg(TileRegDesk.class, "regulation_desk");
        reg(TileRecoveryCalc.class, "recovery_calculator");
        reg(TilePartition.class, "partition_controller");
        reg(TilePrioritySelector.class, "priority_selector");
        reg(TileHandover.class, "handover_terminal");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
