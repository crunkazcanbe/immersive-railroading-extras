package com.dogpound.railmap.tech8;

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
 * Batch 8 D (factory 14-16, high-tech) registers itself (no shared proxy lists touched): the Battery Electrode Line +
 * Formation Charging Rack, the Fab Cleanroom Bay + Wafer Prober, the Textile Mill + Dye Vat, and the tech8 material
 * item they hand on to each other. Screens are dcs7's PacketDcs7 / GuiDcs7, so no new network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Tech8Registry {
    private Tech8Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemTech8 material;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("cell_electrode_line", Material.IRON, TileCellLine::new,
                "Battery Cell Factory - Electrode Line: slurry mixer, slot-die coater + drying oven, calender, jelly-roll winder, electrolyte fill in a dry room",
                "Three blocks wide. 12 V + 480 V 3φ. Raw store: iron, lapis, redstone, coal, copper, slime, paper -> 4 unformed cells a lot. RUN / VACUUM / CHILLER / NMP / DRY ROOM keys") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigUnit("formation_rack", Material.IRON, TileFormationRack::new, new double[]{1, 0, 2, 15, 16, 15}, false,
                "Battery Formation Charging Rack: 8 channels x 16 cells - CC / CV first charge, capacity test, ageing, grading A / B / C",
                "12 V + 480 V 3φ. Unformed cells in -> Battery Cells (part) out. RATE C/20..C/2, AGEING, FANS, REGEN keys. Grade C -> steel scrap"));
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("fab_cleanroom", Material.IRON, TileFabBay::new,
                "Semiconductor Fab Cleanroom Bay: particle count / ISO class, oxidation furnace, litho stepper, plasma etch, sputter deposition",
                "Three blocks wide. 12 V + 480 V 3φ. Raw store: quartz, sand, gold, glowstone, redstone -> 2 processed wafers a lot. FFU, AIR SHOWER, HVAC, ENDPOINT, CRYO keys") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigUnit("wafer_prober", Material.IRON, TileWaferProber::new, new double[]{1, 0, 1, 15, 16, 15}, false,
                "Wafer Prober + packaging: probes every die (BIN 1-4), packages 8 good dies + gold bond wire into Control Circuits / Control Cards",
                "12 V + 480 V 3φ. OVERDRIVE, TEST PROGRAM, CHUCK vacuum, CLEAN CARD, RETEST BIN 3. Wafer map on the screen"));
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("textile_mill", Material.IRON, TileTextileMill::new,
                "Textile Mill: 96-spindle ring spinning frame + two air-jet looms - weaves wool / string into greige bolts (PLAIN / TWILL / MOQUETTE)",
                "Three blocks wide. 12 V + 480 V 3φ. SPINDLE / TWIST / DRAFT, PICK RATE / WEAVE / TENSION, HUMIDIFIER + ROBOT PIECER keys, PIECE UP, MEND") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigUnit("dye_vat", Material.IRON, TileDyeVat::new, new double[]{1, 0, 1, 15, 16, 15}, false,
                "Dye Vat + Finishing: acid-dyes greige bolts (ramp, pH, hold, spectrophotometer shade check) and FR-finishes them into seat moquette",
                "12 V + 480 V 3φ. 1 dye a bolt, bone meal = FR finish. TOP TEMP, RAMP, LIQUOR, PUMP / FR keys, DOSE ACID, SPECTRO, ACCEPT / ADD"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileCellLine.class, "cell_electrode_line");
        reg(TileFormationRack.class, "formation_rack");
        reg(TileFabBay.class, "fab_cleanroom");
        reg(TileWaferProber.class, "wafer_prober");
        reg(TileTextileMill.class, "textile_mill");
        reg(TileDyeVat.class, "dye_vat");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(material = new ItemTech8());
    }
}
