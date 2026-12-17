package com.dogpound.railmap.steel8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.block.BlockWideDesk;
import com.dogpound.railmap.safety.SafetyBlock;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.oredict.OreDictionary;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Batch 8 A (the steelworks: BOF, Ladle Furnace, Ladle Crane, Continuous Caster, Hot Strip Mill) registers itself - no
 * shared proxy lists touched. Screens are the batch 7 E paged GUI (dcs7 PacketDcs7 / GuiDcs7: mimic + trends), so it
 * needs no network channel of its own.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class S8Registry {
    private S8Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemSteel steel;
    public static ItemLadle ladle;

    static Block wide(String id, Supplier<TileEntity> t, String... tips) { return new com.dogpound.railmap.big.BlockBigMachine(id, Material.IRON, t, tips) {}; }   // full size (big/)

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(wide("bof", TileBof::new,
                "Basic Oxygen Furnace: 99 t tilting converter, water-cooled O2 lance, off-gas hood + ID fan, operator pulpit",
                "Three blocks wide. 12 V + 4.16 / 13.8 kV. Pipe in molten iron (smelter) + oxygen (electrolyser) or run the ASU. Scrap / lime / alloys in the charge bay. Ladle car behind it"));
        BLOCKS.add(wide("ladle_furnace", TileLadleFurnace::new,
                "Ladle Furnace: 18 MVA arc reheating, argon stirring, alloy bunkers + Al wire feeder, sample / temp probe",
                "Three blocks wide. 12 V + 13.8 kV. The crane sets the ladle on its car; trim the heat to the aim grade, RELEASE TO CASTER. Also deskulls, relines and preheats ladles"));
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigUnit("ladle_crane", Material.IRON, TileLadleCrane::new, null, false,
                "220 t Ladle Crane: foundry overhead crane on a runway - bridge, trolley, main hoist, anti-sway, ground control station",
                "12 V + 480 V. The runway runs to your left as you face the panel (SPAN), the bay behind the station (WIDTH), bridge 12 m up. DEST + GO, HOOK ON, SET DOWN. Spill = molten steel on the floor"));
        BLOCKS.add(wide("continuous_caster", TileCaster::new,
                "Continuous Caster: ladle turret, tundish, oscillating mould, spray zones, torch cut - slabs or 4-strand billets",
                "Three blocks wide. 12 V + 480 V / 4.16 kV. Crane the ladle onto the turret's standby arm (behind), rotate, dummy bar, preheat, gate, CAST START. Pipe O2 in for the torch"));
        BLOCKS.add(wide("hot_strip_mill", TileStripMill::new,
                "Hot Strip Mill: reheating furnace, descaler, roughing R1, finishing F1-F6 with AGC + loopers, laminar cooling, coiler / shear",
                "Three blocks wide. 12 V + 13.8 kV. Slabs in the slab yard; H2 / gas or induction reheat; COIL or SHEAR to Reinforced Steel Plates. Pipe water in"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileBof.class, "bof");
        reg(TileLadleFurnace.class, "ladle_furnace");
        reg(TileLadleCrane.class, "ladle_crane");
        reg(TileCaster.class, "continuous_caster");
        reg(TileStripMill.class, "hot_strip_mill");
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(steel = new ItemSteel());
        e.getRegistry().register(ladle = new ItemLadle());
    }

    /** ore names (billets are steel ingots for every mod) and the smelting recipes (lime is burnt from bone or limestone) */
    @SubscribeEvent
    public static void recipes(RegistryEvent.Register<IRecipe> e) {
        OreDictionary.registerOre("ingotSteel", ItemSteel.make(ItemSteel.M.BILLET, 1));
        OreDictionary.registerOre("dustQuicklime", ItemSteel.make(ItemSteel.M.LIME, 1));
        GameRegistry.addSmelting(new ItemStack(Items.BONE), ItemSteel.make(ItemSteel.M.LIME, 1), 0.1f);
        for (String n : new String[]{"limestone", "stoneLimestone", "blockLimestone", "dustLimestone"})
            for (ItemStack s : OreDictionary.getOres(n, false)) GameRegistry.addSmelting(s.copy(), ItemSteel.make(ItemSteel.M.LIME, 1), 0.1f);
    }
}
