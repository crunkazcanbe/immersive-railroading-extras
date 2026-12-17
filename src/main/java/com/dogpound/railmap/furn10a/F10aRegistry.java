package com.dogpound.railmap.furn10a;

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

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 10 A (furniture factory #1-5) registers itself (no shared proxy lists touched): five 3-wide machines and the
 * furniture parts item (ore names pfPart*). Screens are batch 7 E's GuiDcs7 (PacketDcs7) - no new network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class F10aRegistry {
    private F10aRegistry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemPfPart part;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("pf_sawmill", Material.IRON, TileSawmill::new,
                "Sawmill + Panel Saw Line: log carriage + headrig band saw, board edger, four-side planer, panel saw / press for plywood and MDF",
                "Three blocks wide. 12 V control + 480 V 3φ. Logs, glue (slime) in; lumber by species, boards, plywood, MDF + sawdust out. 12 V bus: START/STOP/E-STOP/RECIPE/JOB DONE/FAULT") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("pf_lathe_cnc", Material.IRON, TileLatheCnc::new,
                "Wood Lathe + CNC Router: turns legs and spindles, routes trim, drawer boxes (dovetail / dado) and door panels from G-code programs, 6-tool carousel",
                "Three blocks wide. 12 V control + 240 V. Lumber, boards, plywood, MDF in. 12 V bus: START/STOP/E-STOP/RECIPE/JOB DONE/FAULT") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("pf_finish_line", Material.IRON, TileFinishLine::new,
                "Furniture Finishing Line: sanding station (grit), finish mixing scale, HVLP spray booth (gun pressure, airflow), curing oven",
                "Three blocks wide. 12 V control + 240 V. Dyes in for finish cans; wooden parts + cans in for finishing. 12 V bus: START/STOP/E-STOP/RECIPE/JOB DONE/FAULT") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("pf_upholstery", Material.IRON, TileUpholstery::new,
                "Upholstery + Foam Shop: foam pour (mix index, cure), fabric cutting table, sewing station, cushion stuffing, mattress coil + quilting line",
                "Three blocks wide. 12 V control + 240 V. Slime + gunpowder (foam), wool / leather, string, iron in. 12 V bus: START/STOP/E-STOP/RECIPE/JOB DONE/FAULT") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("pf_glass_shop", Material.IRON, TileGlassShop::new,
                "Glass Shop: cutting table, edge grinder, tempering furnace + air quench, heat-soak oven, mirror silvering line",
                "Three blocks wide. 12 V control + 480 V 3φ. Glass / float glass, nuggets in; glass panels, tempered glass, mirrors out. 12 V bus: START/STOP/E-STOP/RECIPE/JOB DONE/FAULT") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileSawmill.class, "pf_sawmill");
        reg(TileLatheCnc.class, "pf_lathe_cnc");
        reg(TileFinishLine.class, "pf_finish_line");
        reg(TileUpholstery.class, "pf_upholstery");
        reg(TileGlassShop.class, "pf_glass_shop");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(part = new ItemPfPart());
    }

    /** after every item exists: the pfPart* ore names Pride Furniture's workbench matches */
    @SubscribeEvent
    public static void ores(RegistryEvent.Register<net.minecraft.item.crafting.IRecipe> e) { ItemPfPart.registerOres(); }
}
