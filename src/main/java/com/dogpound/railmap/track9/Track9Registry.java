package com.dogpound.railmap.track9;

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
 * Batch 9 track works registers itself (no shared proxy lists touched): Rail Rolling Mill, Concrete Sleeper Plant,
 * Turnout Shop - all three blocks wide on the batch 8 B Shape8Tile / dcs7 base, screens are dcs7 GuiDcs7 - and the
 * products item.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Track9Registry {
    private Track9Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static ItemTrack9 item;

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("rail_mill", Material.IRON, TileRailMill::new,
                "Rail Rolling Mill: walking-beam reheat furnace, descaler, reversing breakdown stand, universal tandem (UR-E-UF), hot saw, head hardening, cooling bed, roller straightener, ultrasonic + eddy-current inspection, cut-to-length",
                "Three blocks wide. 12 V + 4.16 kV 3φ. Steel billets (rail grade R260 from the caster is best) in the billet rack. Rolls irRail sections or 18 m rail lengths with a mill certificate") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("sleeper_plant", Material.IRON, TileSleeperPlant::new,
                "Concrete Sleeper Plant: two 100 m long-line casting beds, strand pay-off, prestressing jack, concrete batcher + paver with vibrators, steam curing hoods, detensioning, diamond saw",
                "Three blocks wide. 12 V + 480 V 3φ. Sand + gravel, cement (or concrete powder), steel for strand, rail clips for the shoulders. Makes prestressed concrete sleepers (irTie)") {});
        BLOCKS.add(new com.dogpound.railmap.big.BlockBigMachine("turnout_shop", Material.IRON, TileTurnoutShop::new,
                "Turnout Shop: manganese frog foundry (induction melt, mould, solution anneal + water quench, explosive hardening), switch blade planer, layout bed with gauge / flangeway / toe-gap measuring and a throw test",
                "Three blocks wide. 12 V + 480 V 3φ. Steel + ferro-manganese + coke for frogs, certified rail for blades and stock rails, sleepers for bearers, rail clips. Makes turnout panels") {});
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileRailMill.class, "rail_mill");
        reg(TileSleeperPlant.class, "sleeper_plant");
        reg(TileTurnoutShop.class, "turnout_shop");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        e.getRegistry().register(item = new ItemTrack9());
        for (ItemTrack9.Prod p : ItemTrack9.Prod.values()) OreDictionary.registerOre(p.ore, ItemTrack9.make(p, 1));
        OreDictionary.registerOre("sleeperConcrete", ItemTrack9.make(ItemTrack9.Prod.CONCRETE_SLEEPER, 1));
    }
}
