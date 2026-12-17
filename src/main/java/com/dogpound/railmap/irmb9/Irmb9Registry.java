package com.dogpound.railmap.irmb9;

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
import java.util.function.Supplier;

/**
 * Batch 9 #11-12 registers itself (no shared proxy lists touched): one process-control panel per Immersive Railroading
 * multiblock. Screens are batch 7 E's GuiDcs7 (no new network channel).
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Irmb9Registry {
    private Irmb9Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    static final String USE = "12 V + %s. LINK (nearest formed IR %s within 24 blocks), RUN key, HEATER + %s keys, setpoints, SPEED, START. Grades every part A/B/C/R; rejects to the QUARANTINE drawer. DRIVE FEED powers the IR machine from the grid";

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        add(IrKind.HAMMER, TileIrPanel.Hammer::new, "Steam Hammer Control Panel: billet reheat furnace + steam pressure loop, blow rate, forging-temperature interlock and QC for IR's Steam Hammer");
        add(IrKind.PLATE, TileIrPanel.Plate::new, "Plate Mill Control Panel: slab reheat furnace + AGC roll-force loop, mill speed and QC for IR's Plate Rolling Machine");
        add(IrKind.RAIL, TileIrPanel.Rail::new, "Rail Mill Control Panel: bloom reheat furnace + stand-load loop, mill speed, crop shear and QC for IR's Rail Roller");
        add(IrKind.CASTING, TileIrPanel.Casting::new, "Casting Basin Control Panel: induction melt temperature + stopper-rod pour rate, SINGLE / REPEAT casts and QC for IR's Casting Basin");
        add(IrKind.BOILER, TileIrPanel.Boiler::new, "Boiler Rolls Control Panel: plate preheat + roll hydraulic pressure, roll speed and QC for IR's Boiler Roller");
        for (Block b : BLOCKS) e.getRegistry().register(b);
        GameRegistry.registerTileEntity(TileIrPanel.Hammer.class, new ResourceLocation(RailMap.MODID, IrKind.HAMMER.id));
        GameRegistry.registerTileEntity(TileIrPanel.Plate.class, new ResourceLocation(RailMap.MODID, IrKind.PLATE.id));
        GameRegistry.registerTileEntity(TileIrPanel.Rail.class, new ResourceLocation(RailMap.MODID, IrKind.RAIL.id));
        GameRegistry.registerTileEntity(TileIrPanel.Casting.class, new ResourceLocation(RailMap.MODID, IrKind.CASTING.id));
        GameRegistry.registerTileEntity(TileIrPanel.Boiler.class, new ResourceLocation(RailMap.MODID, IrKind.BOILER.id));
    }

    private static void add(IrKind k, Supplier<net.minecraft.tileentity.TileEntity> t, String tip) {
        BLOCKS.add(new SafetyBlock(k.id, t, new double[]{0.5, 0, 0.5, 15.5, 16, 15.5}, tip,
                String.format(USE, k.supply.label, k.label.toLowerCase(java.util.Locale.ROOT), k == IrKind.CASTING ? "STOPPER" : "PUMP")));
    }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
