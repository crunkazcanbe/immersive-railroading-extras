package com.dogpound.railmap.big7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.modelrail.ModelRailRegistry;
import com.dogpound.railmap.power7.P7Desk;
import com.dogpound.railmap.safety.SafetyBlock;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 7 L (#111 #112 #114 #115 #120, the big showpieces) registers itself - no shared proxy lists touched. Screens are
 * the batch-6 device screen (ops6 PacketOps6 / GuiOps6Screen); the twin's table clicks come in through the right-click
 * event below, so it needs no network channel of its own.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Big7Registry {
    private Big7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    static final double[] MODULE_BOX = {0, 0, 0, 16, 15, 16};

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new P7Desk("digital_twin", TileTwin::new,
                "3D Railway Digital Twin: a live 3D miniature of the whole network - track, moving trains, stations, substations by load, factories",
                "Three blocks wide; build 2x2 to 4x4 Model Railway Table sections behind it. 12 V + 120/240 V. ROTATE / ZOOM / PAN; right-click the table to pick an item"));
        BLOCKS.add(new P7Desk("scenario_desk", TileScenarioDesk::new,
                "Scenario Selector Desk: eight labelled challenge buttons - blackout, blocked tunnel, severe weather, freight disruption, comms, fire, fibre, PIS",
                "Three blocks wide. 12 V + 120/240 V. Wrench a Fault Lab (TEST MODE) onto LAB and a line block onto TGT; EXERCISE key ARMED; press a challenge"));
        BLOCKS.add(new P7Desk("master_console", TileMasterConsole::new,
                "Master Railway Systems Engineering Console: grid, railway, factories, alarms and maintenance on one desk - select, then operate",
                "Three blocks wide. 12 V + 120/240 V. SUBSYSTEM, PREV / NEXT, then the four command keys; AUTHORITY key for commands"));
        BLOCKS.add(new P7Desk("training_simulator", TileTrainer::new,
                "Operator Training Simulator Cabinet: graded lessons - signals, breakers, traction, dispatching - five levels with injected faults",
                "Three blocks wide. 12 V + 120/240 V. COURSE + LEVEL, START, answer with the six keys. INSTRUCTOR key: INJECT a fault, ABORT"));
        BLOCKS.add(new SafetyBlock("desk_controller", TileDeskHead::new, MODULE_BOX,
                "Control Desk Builder - controller: the head of a desk you build from modules; 12 V terminal, MASTER key, desk bus",
                "Place modules in a straight row either side. Bind module controls to any machine with the Signal Wrench"));
        String[] names = {"Screen", "Button Bank", "Rotary Encoders", "Key Switch", "Gauges", "Joystick"};
        for (int i = 0; i < TileDeskModule.TYPES.length; i++) {
            int t = i;
            BLOCKS.add(new SafetyBlock("desk_mod_" + TileDeskModule.TYPES[i], () -> module(t), MODULE_BOX,
                    "Control Desk Builder - " + names[i] + " module",
                    "Beside a Desk Controller (or another module). Signal Wrench a machine, then wrench-click a control here to bind it"));
        }
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileTwin.class, "digital_twin");
        reg(TileScenarioDesk.class, "scenario_desk");
        reg(TileMasterConsole.class, "master_console");
        reg(TileTrainer.class, "training_simulator");
        reg(TileDeskHead.class, "desk_controller");
        reg(TileDeskModule.Screen.class, "desk_mod_screen");
        reg(TileDeskModule.Buttons.class, "desk_mod_buttons");
        reg(TileDeskModule.Encoder.class, "desk_mod_encoder");
        reg(TileDeskModule.Key.class, "desk_mod_key");
        reg(TileDeskModule.Gauge.class, "desk_mod_gauge");
        reg(TileDeskModule.Joystick.class, "desk_mod_joystick");
    }

    static TileEntity module(int t) {
        return switch (t) {
            case 0 -> new TileDeskModule.Screen();
            case 1 -> new TileDeskModule.Buttons();
            case 2 -> new TileDeskModule.Encoder();
            case 3 -> new TileDeskModule.Key();
            case 4 -> new TileDeskModule.Gauge();
            default -> new TileDeskModule.Joystick();
        };
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }

    /** a right-click on a Model Railway Table that belongs to a digital twin picks the item under it (server side only) */
    @SubscribeEvent
    public static void tableClick(PlayerInteractEvent.RightClickBlock e) {
        if (e.getWorld().isRemote || e.getWorld().getBlockState(e.getPos()).getBlock() != ModelRailRegistry.table) return;
        BlockPos p = e.getPos();
        for (BlockPos q : BlockPos.getAllInBox(p.add(-5, 0, -5), p.add(5, 0, 5))) {
            if (!(e.getWorld().getTileEntity(q) instanceof TileTwin t) || !t.owns(p)) continue;
            String r = t.clickTable(e.getHitVec().x, e.getHitVec().z, e.getEntityPlayer());
            e.getEntityPlayer().sendStatusMessage(new TextComponentString(r), true);
            e.setCanceled(true);
            e.setCancellationResult(EnumActionResult.SUCCESS);
            return;
        }
    }
}
