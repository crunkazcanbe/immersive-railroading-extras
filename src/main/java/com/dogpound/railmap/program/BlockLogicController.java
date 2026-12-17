package com.dogpound.railmap.program;

import com.dogpound.railmap.safety.SafetyBlock;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/** The Logic Controller cabinet: a SafetyBlock (12 V terminal, live controls) that also gives out its graph's redstone. */
public class BlockLogicController extends SafetyBlock {
    public BlockLogicController() {
        super("logic_controller", TileLogicController::new, new double[]{1, 0, 2.6, 15, 16, 16},
                "Logic Controller (PLC): program it by drag-and-connect - right-click to open the node editor",
                "Inputs: channels, variables, machines, signals, track, trains, panels, screens. Outputs: machines, signals, points, routes, lamps. 12 V control supply");
    }

    @Override public boolean canProvidePower(IBlockState state) { return true; }

    @Override
    public int getWeakPower(IBlockState state, IBlockAccess w, BlockPos pos, EnumFacing side) {
        TileEntity t = w.getTileEntity(pos);
        return t instanceof TileLogicController c ? c.graph.redstone : 0;
    }
}
