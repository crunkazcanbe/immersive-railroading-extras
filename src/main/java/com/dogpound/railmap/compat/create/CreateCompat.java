package com.dogpound.railmap.compat.create;

import com.dogpound.railmap.RailMap;
import net.minecraft.block.Block;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.GameRegistry;

/** 12-12 compat: Create Legacy+ content. Only touched behind Loader.isModLoaded("create"). */
public final class CreateCompat {
    private CreateCompat() {}

    public static Block motorGenerator;

    public static Block[] blocks() {
        motorGenerator = new BlockMotorGenerator();
        return new Block[]{motorGenerator};
    }

    public static void tiles() {
        GameRegistry.registerTileEntity(TileMotorGenerator.class, new ResourceLocation(RailMap.MODID, "motor_generator"));
    }
}
