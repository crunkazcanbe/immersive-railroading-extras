package com.dogpound.railmap.proc8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.block.BlockWideDesk;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 8 C (factory process plants) registers itself: Glass Float Line, Cement Kiln, Chemical Reactor + Column, Paper
 * Mill, Plastics Moulding Shop (all three blocks wide), their products (one meta item) and two new fluids (naphtha,
 * glycerol). Screens are dcs7's GuiDcs7 (no new network channel), stores open as chest screens (IFurniture).
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Proc8Registry {
    private Proc8Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();
    public static Item product;
    public static Fluid NAPHTHA, GLYCEROL;

    static void fluids() {
        if (NAPHTHA != null) return;
        NAPHTHA = fluid("pi_naphtha", "naphtha", 0xE8D890, 700, 600);
        GLYCEROL = fluid("pi_glycerol", "glycerol", 0xF0EAD0, 1260, 9000);
    }

    private static Fluid fluid(String ours, String common, int rgb, int density, int viscosity) {
        Fluid f = FluidRegistry.getFluid(common);
        if (f != null) return f;                                                      // another mod's: works in their machines too
        f = new Fluid(ours, new ResourceLocation(RailMap.MODID, "blocks/fluids/froth_still"), new ResourceLocation(RailMap.MODID, "blocks/fluids/froth_flow"))
                .setColor(0xFF000000 | rgb).setDensity(density).setViscosity(viscosity);
        FluidRegistry.registerFluid(f);
        FluidRegistry.addBucketForFluid(f);
        return f;
    }

    static Block plant(String id, java.util.function.Supplier<net.minecraft.tileentity.TileEntity> te, String tip, String controls) {
        return new com.dogpound.railmap.big.BlockBigMachine(id, Material.IRON, te, tip, controls) {};   // full size (big/)
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void blocks(RegistryEvent.Register<Block> e) {
        fluids();
        BLOCKS.add(plant("glass_float_line", TileGlassLine::new,
                "Glass Float Line: batch house + melting furnace, molten tin bath, annealing lehr and cutter -> Float Glass Sheets, panes or glass blocks (sand + cullet in, hydrogen over the tin)",
                "Three blocks wide. 12 V + 480 V 3φ or 4.16 kV. BURNERS, FURNACE SP, CHARGER, BATH HEAT, SPEED, THICKNESS, LEHR, CUT MODE, H2 + CUTTER keys, SKIM, TIN"));
        BLOCKS.add(plant("cement_kiln", TileCementKiln::new,
                "Cement Kiln: cyclone preheater tower + precalciner, a rotary kiln that turns, grate cooler and cement mill -> clinker, Portland Cement, concrete powder",
                "Three blocks wide. 12 V + 480 V 3φ or 4.16 kV. Blend raw meal to LSF 92-98. BURNER, AUX DRIVE, COOLER FANS keys, FEED, RPM, BZ SP, ID FAN, CALCINER, FUEL, GRATE, MILL, SEPARATOR, RELINE"));
        BLOCKS.add(plant("chem_reactor", TileChemPlant::new,
                "Chemical Reactor + Distillation Column: jacketed agitated reactor, 12-tray column with reboiler and reflux -> biodiesel + glycerol, naphtha + gas oil + hydrogen, or Plastic Pellets",
                "Three blocks wide. 12 V + 480 V 3φ. RECIPE, FEED PUMP, AGITATOR, TIC AUTO key + SP, JACKET, REBOILER, REFLUX, OFF-SPEC ROUTE, DRAIN"));
        BLOCKS.add(plant("paper_mill", TilePaperMill::new,
                "Paper Mill: pulper, headbox, fourdrinier wire, press, steam dryer cans, calender, reel -> Paper Rolls or paper (wood / sawdust / cane / waste paper + water)",
                "Three blocks wide. 12 V + 480 V 3φ or 4.16 kV. SPEED, JET/WIRE, NIP, STEAM, REFINER, GSM SP + QCS key, AUTO TURN-UP key, SHEETER, THREAD"));
        BLOCKS.add(plant("plastic_moulding", TileMoulding::new,
                "Plastics Moulding Shop: 300 t injection moulding machine + 110 mm pipe extrusion line on one barrel -> moulded housings, gears and plastic pipe (Plastic Pellets in)",
                "Three blocks wide. 12 V + 480 V 3φ. MODE, HEATERS + DRYER keys, BARREL SP, SCREW RPM, INJ PRESS, HOLD, COOL, CLAMP, MOULD, HAUL-OFF, SDR, PURGE"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TileGlassLine.class, "glass_float_line");
        reg(TileCementKiln.class, "cement_kiln");
        reg(TileChemPlant.class, "chem_reactor");
        reg(TilePaperMill.class, "paper_mill");
        reg(TileMoulding.class, "plastic_moulding");
    }

    private static void reg(Class<? extends net.minecraft.tileentity.TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(com.dogpound.railmap.big.Big.item(b));   // full-size machines place only where they fit
        product = new ItemProc8();
        e.getRegistry().register(product);
    }
}
