package com.dogpound.railmap.shape8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.block.BlockWideDesk;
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
 * Batch 8 B (#5-8, metal shaping) registers itself (no shared proxy lists touched): Cold Rolling + Galvanizing Line,
 * Railway Foundry, Forge Shop (5000 t press + drop hammer), CNC Turn-Mill Machining Center - all three blocks wide - and
 * the products item. Their screens are batch 7 E's (dcs7 PacketDcs7 / GuiDcs7), so no new network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Shape8Registry {
    private Shape8Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemShape8 item;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("cold_galv_line", Material.IRON, TileColdLine::new,
                "Cold Rolling + Galvanizing Line: entry welder + accumulator, HCl pickling, 4-stand tandem cold mill with AGC, annealing furnace, zinc pot + air knives, leveller, recoiler",
                "Three blocks wide. 12 V + 4.16 kV 3φ. Hot-rolled plate in the entry bay, zinc (or tin) ingots in the pot bin. RUN key, WELD, START; gauge, schedule, tension, coating class, knives, CWC, AGC") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("foundry", Material.IRON, TileFoundry::new,
                "Railway Foundry: green-sand plant, jolt-squeeze moulding line, cupola, induction furnace, ladle + pouring station, cooling line, shakeout, fettling + MPI",
                "Three blocks wide. 12 V + 480 V 3φ. Coke + iron + steel scrap in the charge bin, sand + clay in the sand bin. Casts brake blocks, coupler knuckles and wheel castings") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("forge_press", Material.IRON, TileForge::new,
                "Forge Shop: 5000 t open-die hydraulic press + rail manipulator, 5 t drop hammer + trim press, induction billet heater, hydraulic accumulators",
                "Three blocks wide. 12 V + 4.16 kV 3φ. Steel ingots in the billet rack. LOAD, TRANSFER, GRIP, two-hand L + R (or AUTO), ROTATE; hammer BLOW, TRIM. Forges axles, crankshafts, gear blanks, con rods") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("cnc_center", Material.IRON, TileCnc::new,
                "CNC Turn-Mill Machining Center: 8-pocket tool changer, 37 kW spindle, flood coolant, chip conveyor and a Fanuc-style control with a G-code program editor",
                "Three blocks wide. 12 V + 480 V 3φ. EDIT the program (or TEMPLATE), MEM, REF, close the door, CYCLE START. Turns castings + forgings into wheelsets, power kits, gearboxes, shafts, bearings, cylinders") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileColdLine.class, "cold_galv_line");
        reg(TileFoundry.class, "foundry");
        reg(TileForge.class, "forge_press");
        reg(TileCnc.class, "cnc_center");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(item = new ItemShape8());
        for (ItemShape8.Prod p : ItemShape8.Prod.values()) if (p.ore != null) OreDictionary.registerOre(p.ore, ItemShape8.make(p, 1));
        OreDictionary.registerOre("plateSteel", ItemShape8.make(ItemShape8.Prod.CR_SHEET, 1));
    }
}
