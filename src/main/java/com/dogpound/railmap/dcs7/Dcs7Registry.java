package com.dogpound.railmap.dcs7;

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
 * Batch 7 E (#101-106, factory automation) registers itself (no shared proxy lists touched): the DCS Operator Station,
 * PID Loop Tuning Panel, Industrial Recipe Controller, Batch Sequencer Cabinet, Machine Vision Inspection Station and the
 * Robot Teach Pendant - and its own network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Dcs7Registry {
    private Dcs7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemTeachPendant pendant;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        Dcs7Net.init();
        BLOCKS.add(new BlockWideDesk("dcs_station", Material.IRON, TileDcsStation::new,
                "DCS Operator Station: the factory control room console - 4 screens, process mimic, trends, alarm summary, faceplates, ESD",
                "Three blocks wide. 12 V + 120-240 V AC. Sees every factory plant within 48 blocks. SCREEN, ACK, SILENCE, ENGINEER key, ESD mushroom") {});
        BLOCKS.add(new SafetyBlock("pid_panel", TilePidPanel::new, new double[]{1, 0, 4, 15, 16, 13},
                "PID Loop Tuning Panel: GAIN / RESET / RATE knobs closed round a real furnace's temperature; bad tuning oscillates",
                "12 V + 120-240 V AC. NEXT LOOP picks a coke oven / blast furnace / refinery / smelter within 24 blocks, LOOP ENABLE key, AUTO-TUNE, APPLY. Sneak-click a knob turns it back"));
        BLOCKS.add(new SafetyBlock("recipe_controller", TileRecipeCtl::new, new double[]{2, 0, 3, 14, 16, 13},
                "Industrial Recipe Controller: 8 versioned recipes of plant settings, DOWNLOAD to every plant of that kind, VERIFY / ENFORCE",
                "12 V + 120-240 V AC. RECIPE selector, EDIT key, CHANGE (stopped only / on the fly), MONITOR / ENFORCE"));
        BLOCKS.add(new SafetyBlock("batch_sequencer", TileBatchSeq::new, null,
                "Batch Sequencer Cabinet: steps, timers and interlocks across the factory plants - START / PAUSE / RESUME / STEP / ABORT",
                "12 V + 120-240 V AC. Templates STEEL HEAT / RAIL RUN / SLEEPERS or edit the steps (EDIT key). Plants within 32 blocks"));
        BLOCKS.add(new SafetyBlock("vision_station", TileVision::new, new double[]{0, 0, 0, 16, 16, 16},
                "Machine Vision Inspection Station: camera + ring light over a factory conveyor, measures every part, rejects out-of-tolerance ones",
                "Place it beside / over a conveyor. 12 V + 120-240 V AC. RUN key, TOLERANCE, LIGHT, FOCUS, EXPOSURE, ON REJECT, CAL. Reject bin in the base"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileDcsStation.class, "dcs_station");
        reg(TilePidPanel.class, "pid_panel");
        reg(TileRecipeCtl.class, "recipe_controller");
        reg(TileBatchSeq.class, "batch_sequencer");
        reg(TileVision.class, "vision_station");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
        e.getRegistry().register(pendant = new ItemTeachPendant());
    }
}
