package com.dogpound.railmap.qm8;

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
 * Batch 8 F (#21-24, factory quality + management) registers itself (no shared proxy lists touched): the Quality Control
 * Lab, the MES / OEE Dashboard, the Food Bottling Line, the Factory Fire + Gas Safety Panel and its detector heads, and
 * the bottled drinks. Their screens are batch 7 E's (dcs7 PacketDcs7 / GuiDcs7), so no new network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Qm8Registry {
    private Qm8Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemBottledDrink drink;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new BlockWideDesk("quality_lab", Material.IRON, TileQualityLab::new,
                "Quality Control Lab: spark spectrometer, tensile tester (live stress-strain curve) and hardness tester - certifies metal lots with a grade",
                "Three blocks wide. 12 V + 120-240 V AC. SAMPLE IN drawer > LOG IN > SPARK, CUT + PULL, 3 INDENTS > QA key > CERTIFY. Certified stock sells higher, rejected stock is refused") {});
        BLOCKS.add(new BlockWideDesk("mes_dashboard", Material.IRON, TileMes::new,
                "MES / OEE Dashboard: work orders, downtime reason codes and OEE (availability x performance x quality) for every plant within 96 blocks",
                "Three blocks wide. 12 V + 120-240 V AC. PLANT < >, REASON CODE, QTY / DUE + NEW WO, RELEASE, FROM PLAN, SUPERVISOR key, SHIFT END") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("bottling_line", Material.IRON, TileBottling::new,
                "Food Bottling Line: washer, filler, capper + checkweigher, labeller, case packer - bottled drinks for station vending machines",
                "Three blocks wide. 12 V + 480 V 3φ. Bottles, water buckets, sugar / apples / cocoa / melon, iron nuggets (caps), paper (labels). RUN key, START, DELIVER") {});
        BLOCKS.add(new SafetyBlock("fg_panel", TileFgPanel::new, new double[]{1, 0, 4, 15, 16, 16},
                "Factory Fire + Gas Safety Panel: zone voting, plant trips, sprinkler / deluge / foam release, fire pumps, gas ESD - links the fire alarm panel",
                "12 V (batteries) + 480 V 3φ fire pump. Detectors within 48 blocks. AUTO key, AGENT, VOTE, ABORT, RELEASE, ENGINEER key, water buckets / coal / slime balls"));
        BLOCKS.add(new SafetyBlock("fg_detector", TileFgDetector::new, new double[]{3, 4, 9, 13, 14, 16},
                "Factory F+G Detector: flame (UV/IR), heat (68 °C + rate of rise) and gas (% LEL) heads over a plant - wall mounted",
                "12 V. Reports to the Fire + Gas panel within 48 blocks. INHIBIT key, TEST (inhibit first!)"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileQualityLab.class, "quality_lab");
        reg(TileMes.class, "mes_dashboard");
        reg(TileBottling.class, "bottling_line");
        reg(TileFgPanel.class, "fg_panel");
        reg(TileFgDetector.class, "fg_detector");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(drink = new ItemBottledDrink());
    }
}
