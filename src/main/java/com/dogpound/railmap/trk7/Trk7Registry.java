package com.dogpound.railmap.trk7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.depot.DepotBlock;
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
 * Batch 7 K (#43 #44 #45 #16 #118, track works + recovery) registers itself - no shared proxy lists touched. Screens use
 * the batch-6 device screen (ops6 PacketOps6 / GuiOps6Screen); the controls are drawn from the generated layouts.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Trk7Registry {
    private Trk7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new DepotBlock("ballast_regulator", TileBallastRegulator::new, new double[]{0, 0, 0, 16, 16, 16},
                "Ballast Regulator: shoulder ploughs, centre plough, sweeper brush and cross conveyor, worked by four joysticks",
                "Set it down ON the track facing you along the line. Battery ON, engine RUN, gravel in the hopper. SURVEY, joysticks: wings / plough / brush, START. Fills real shoulders"));
        BLOCKS.add(new DepotBlock("rail_renewal_train", TileRailRenewal::new, new double[]{0, 0, 0, 16, 16, 16},
                "Rail Renewal Train Console: unclip, lift old rail, remove + insert sleepers, thread new rail, clip up",
                "Set it down ON the track facing along it. New rails (irRail), sleepers (irTie), clips in the wagons. SURVEY, then the six stage buttons in order or AUTO"));
        BLOCKS.add(new SafetyBlock("bridge_inspection_winch", TileBridgeWinch::new, null,
                "Bridge Inspection Winch Controller: under-bridge platform on a slewing boom and winch, camera + floodlight",
                "Park it on a bridge with a Structure Asset Board (ends set). 12 V + 240 / 480 V. FIND, outriggers DOWN, boom key, SLEW, joysticks: winch / reach / traverse; RECORD defects, COMPLETE"));
        BLOCKS.add(new P7Desk("controlled_restart_panel", TileRestartPanel::new,
                "Controlled Restart Panel: restart a failed region in stages - track clear, energise, comms, signals, authorise",
                "Three blocks wide. 12 V + 48 V DC / 120-240 V AC. CONTROL key, BEGIN (signals held), CHECK each stage, ENERGISE closes breakers, AUTHORITY key + AUTHORISE"));
        BLOCKS.add(new P7Desk("blackout_scenario_gen", TileBlackoutGen::new,
                "Blackout and Recovery Scenario Generator: random failed transformer / dead signal battery / broken radio / overloaded feeder, graded",
                "Three blocks wide. 12 V + 120 / 240 V. Set zone + difficulty, GENERATE, EXERCISE key, START. Recover the railway; graded A-F. ABORT restores everything"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileBallastRegulator.class, "ballast_regulator");
        reg(TileRailRenewal.class, "rail_renewal_train");
        reg(TileBridgeWinch.class, "bridge_inspection_winch");
        reg(TileRestartPanel.class, "controlled_restart_panel");
        reg(TileBlackoutGen.class, "blackout_scenario_gen");
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
