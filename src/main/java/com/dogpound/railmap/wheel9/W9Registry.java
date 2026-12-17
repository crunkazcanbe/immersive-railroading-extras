package com.dogpound.railmap.wheel9;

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
import com.dogpound.railmap.depot.ItemSpare;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 9 B (#4-5, wheelsets + bogies) registers itself (no shared proxy lists touched): the Wheelset Shop, the Bogie
 * Frame Shop and the Bogie Assembly Line - three blocks wide each - and the bogie-frame item. Screens are batch 7 E's
 * GuiDcs7 (PacketDcs7), so no new network channel.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class W9Registry {
    private W9Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemWheel9 item;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("wheelset_shop", Material.IRON, TileWheelsetShop::new,
                "Wheelset Shop: wheel boring mill, axle journal lathe, 300 t wheel press with a live force-distance chart, induction bearing heater, dynamic balancer, ultrasonic test",
                "Three blocks wide. 12 V + 480 V 3φ. Wheel castings (Foundry) + axle blanks (Forge Shop) + axle bearings in. BORE, TURN, RAM ADVANCE (L, R), HEAT + FIT, SPIN, UT CAL + SCAN, CERTIFY") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("bogie_frame_shop", Material.IRON, TileBogieFrame::new,
                "Bogie Frame Shop: welding jig with two seam-tracking welding robots, stress-relief furnace, CMM measuring the frame",
                "Three blocks wide. 12 V + 480 V 3φ. 8 steel plates + welding wire (steel ingots) in. LOAD, CLAMP, TACK, ROBOTS START; furnace program; CMM; RELEASE") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("bogie_assembly", Material.IRON, TileBogieAssembly::new,
                "Bogie Assembly Line: five-station pulse line (frame + brakes, springs + dampers, wheelsets, load test rig, inspection) with andon and AUTO",
                "Three blocks wide. 12 V + 480 V 3φ. Measured frames, certified wheelsets, springs, dampers, brake block sets + steel in. Station buttons, INDEX, rig LOAD / TWIST / BRAKE tests, SHIM, RELEASE") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileWheelsetShop.class, "wheelset_shop");
        reg(TileBogieFrame.class, "bogie_frame_shop");
        reg(TileBogieAssembly.class, "bogie_assembly");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(item = new ItemWheel9());
    }

    /** after every item exists: the batch 9 component contract (final9.Components) - the depot's Wheelset and Bogie
     *  spares answer to irxWheelset / irxBogie, the frame to irxBogieFrame */
    @SubscribeEvent
    public static void ores(RegistryEvent.Register<net.minecraft.item.crafting.IRecipe> e) {
        if (com.dogpound.railmap.proxy.CommonProxy.spare != null) {
            OreDictionary.registerOre("irxWheelset", ItemSpare.stack(ItemSpare.Spare.WHEELSET, 1));
            OreDictionary.registerOre("irxBogie", ItemSpare.stack(ItemSpare.Spare.BOGIE, 1));
        }
        if (item != null) OreDictionary.registerOre("irxBogieFrame", ItemWheel9.make(ItemWheel9.Prod.BOGIE_FRAME));
    }
}
