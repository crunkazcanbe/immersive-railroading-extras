package com.dogpound.railmap.compat.create;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import nl.melonstudios.create.tesr.TESRKineticBase;

/** 12-12 compat: the Motor-Generator's shaft end turns (Create's half shaft, like Create: New Age's motor). */
public final class CreateCompatClient {
    private CreateCompatClient() {}

    public static void init() {
        ClientRegistry.bindTileEntitySpecialRenderer(TileMotorGenerator.class, new Shaft());
    }

    static final class Shaft extends TESRKineticBase<TileMotorGenerator> {
        @Override
        protected void render(TileMotorGenerator te, float pt, float alpha) {
            IBlockState s = te.getWorld().getBlockState(te.getPos());
            if (!(s.getBlock() instanceof BlockMotorGenerator)) return;
            EnumFacing f = s.getValue(BlockMotorGenerator.FACING);
            this.spinHalfShaft(te, te.getSpeed(), f, pt);
        }
    }
}
