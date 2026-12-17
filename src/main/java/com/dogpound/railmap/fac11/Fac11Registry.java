package com.dogpound.railmap.fac11;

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
 * Factory systems (12-11, her ChatGPT factory list #8 / 26 / 27 / 28 / 29 / 30): Plant SCADA Hub, Digital Twin Wall,
 * Condition Monitoring + Auto-Lube, Production Cell Controller, Optical Sorter, Sprinkler Head, Fire Door. The AGV
 * fleets (stn7 / log8), the QC lab + vision station (qm8 / dcs7) and the F+G panel (qm8) already existed and are tied in.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Fac11Registry {
    private Fac11Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new BlockWideDesk("scada_hub", Material.IRON, TileScadaHub::new,
                "Plant SCADA Hub: every machine of the plant within 128 blocks - overview, plant-wide alarms, historian graphs, remote control, PLANT ESD",
                "Three blocks wide. 12 V + 120-240 V AC. SCREEN, ACK, SILENCE, RESET ALL, ENGINEER key (remote START / STOP), PLANT ESD mushroom") {});
        BLOCKS.add(new SafetyBlock("twin_wall", TileTwinWall::new, new double[]{0, 0, 12, 16, 16, 16},
                "Factory Digital Twin Wall: a live 3D miniature of the plant on the wall - machines by state, fire, AGVs, people; right-click a machine for its faceplate",
                "Wall-mounted, screen 2x1 .. 6x3 to the right and up. 12 V + 120-240 V AC. SIZE, RANGE, ROTATE, CENTRE (Signal Wrench), ENGINEER key"));
        BLOCKS.add(new SafetyBlock("cond_monitor", TileCondMon::new, new double[]{1, 0, 6, 15, 16, 16},
                "Condition Monitoring + Auto-Lube: vibration (ISO 10816), bearing temperature, wear, lube, run hours and remaining life of every machine within 32 blocks",
                "12 V + 120-240 V AC. LUBE key (AUTO), GREASE NOW, PM SERVICE (spares drawer), PREV / NEXT. Grease = slime balls"));
        BLOCKS.add(new SafetyBlock("cell_controller", TileCellCtl::new, new double[]{3, 0, 3, 13, 16, 13},
                "Production Cell Controller: the machines round it become one cell - sequenced CYCLE START / STOP, area guarding, LOCKOUT, run permit channel, andon light",
                "12 V + 120-240 V AC. MODE AUTO / MANUAL / MAINT, CELL SIZE, PERMIT CH, OUT CH, GUARD MUTE key, E-STOP"));
        BLOCKS.add(new SafetyBlock("optical_sorter", TileOpticalSorter::new, null,
                "Optical Sorter: line-scan camera + air jets over a factory conveyor - sorts parts into lanes by item, ore name, colour or QC certificate",
                "Over / beside a conveyor; lane A / B = inventories left / right of the belt, lane C = its reject bin. 12 V + 120-240 V AC"));
        BLOCKS.add(new TileSprinkler.BlockSprinkler());
        BLOCKS.add(new TileFireDoor.BlockFireDoor());
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileScadaHub.class, "scada_hub");
        reg(TileTwinWall.class, "twin_wall");
        reg(TileCondMon.class, "cond_monitor");
        reg(TileCellCtl.class, "cell_controller");
        reg(TileOpticalSorter.class, "optical_sorter");
        reg(TileSprinkler.class, "sprinkler_head");
        reg(TileFireDoor.class, "fire_door");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
