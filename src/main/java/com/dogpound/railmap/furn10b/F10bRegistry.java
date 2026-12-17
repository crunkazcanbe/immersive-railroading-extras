package com.dogpound.railmap.furn10b;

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
import net.minecraftforge.oredict.OreDictionary;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 10 B (furniture factory: metal, stone, porcelain, electronics, final assembly) registers itself - no shared
 * proxy lists touched. Screens are batch 7 E's GuiDcs7 (no new network channel). The parts item registers every part
 * under its pfPart* ore names.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class F10bRegistry {
    private F10bRegistry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemFurnPart part;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("sheet_metal_shop", Material.IRON, TileSheetMetal::new,
                "Sheet Metal Shop: guillotine shear, CNC turret punch, 100 t press brake, spot welder, roll former, zinc die-cast cell and plating line - appliance shells, hinges, drawer slides, knobs",
                "Three blocks wide. 12 V + 480 V 3φ. Iron (MILD) or steel (STAINLESS) ingots in the stock bin, nuggets + plating salts in the cast bin. PRODUCT, START, NEXT STEP or AUTO; clearance, V-die, overbend, kA, cycles, plating A/dm² + minutes") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("stone_fab_shop", Material.ROCK, TileStoneFab::new,
                "Stone Fabrication Shop: water-cooled bridge saw, CNC edge profiler (ogee / bevel / bullnose / eased), 7-head line polisher and a 60° gloss meter - countertops",
                "Three blocks wide. 12 V + 480 V 3φ. Granite / diorite (marble) / quartz / obsidian / concrete / planks (butcher block) in the slab rack. WATER on, START; blade rpm, feed, profile, grit sequence, finish") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("porcelain_works", Material.ROCK, TilePorcelain::new,
                "Porcelain Works: slip blunger, plaster mould casting bench (toilet / sink / tub), tile press, drying room, glaze spray booth and a tunnel kiln with a programmed firing curve",
                "Three blocks wide. 12 V + 240 V. Clay + sand (feldspar) in the body bin, bone meal / dye in the glaze bin. MIX SLIP, CAST, DEMOULD, DRY, GLAZE, LOAD CAR, FIRE. Ramp too fast through 573 °C and it cracks") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("appliance_electronics", Material.IRON, TileElectronics::new,
                "Appliance Electronics Line: SMT pick-and-place, 5-zone reflow oven, LCD bonder, motor winder, element coiler, compressor assembly cell and a functional test station",
                "Three blocks wide. 12 V + 120 V (benches) / 240 V (reflow oven needs 240). Redstone, gold, quartz, glass, glowstone, iron, copper in the parts bins. PRODUCT, START; zone temperatures + belt speed, turns, coil pitch, charge") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("furniture_assembly_line", Material.IRON, TileAssemblyLine::new,
                "Furniture Final Assembly Line: a pallet conveyor through FRAME, DRAWERS + DOORS, HARDWARE, UPHOLSTERY + GLASS and QC + WRAP stations - builds any piece of the Pride Furniture catalog from furniture parts",
                "Three blocks wide. 12 V + 480 V 3φ. Needs Pride Furniture. Furniture parts (pfPart*) in the kitting bins. Pick a piece (CATEGORY, PREV / NEXT), ORDER, RUN. Takes orders from the 12 V Order Entry Terminal and the bus") {});
        BLOCKS.add(new SafetyBlock("furniture_order_terminal", TileOrderTerminal::new, new double[]{2, 0, 3, 14, 16, 13},
                "Furniture Order Entry Terminal: a 12 V order desk - browse the whole Pride Furniture catalog, set the quantity and SEND the order down the control wire to the Final Assembly Line",
                "12 V only. Land the same control-wire colour on it and on the assembly line. CATEGORY, PREV / NEXT, QTY, SEND ORDER; the line's state shows on its displays"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileSheetMetal.class, "sheet_metal_shop");
        reg(TileStoneFab.class, "stone_fab_shop");
        reg(TilePorcelain.class, "porcelain_works");
        reg(TileElectronics.class, "appliance_electronics");
        reg(TileAssemblyLine.class, "furniture_assembly_line");
        reg(TileOrderTerminal.class, "furniture_order_terminal");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(part = new ItemFurnPart());
        for (ItemFurnPart.Part p : ItemFurnPart.Part.values()) for (String o : p.ores) OreDictionary.registerOre(o, ItemFurnPart.make(p, 1));
    }
}
