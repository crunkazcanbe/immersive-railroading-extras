package com.dogpound.railmap.block;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

/**
 * The two ends of a freight operation: the silo that fills cars and the pit that empties them.
 * Both sit beside the track with a chest, barrel or hopper against them as the stockpile.
 */
public class BlockFreightTerminal extends BlockStationDevice {

    private final boolean loader;

    public BlockFreightTerminal(boolean loader) {
        super(loader ? "loading_silo" : "unloading_pit", Material.IRON,
                loader ? "Overhead loadout: straddles the track and fills the car underneath."
                        : "Bottom-dump pit: empties the car standing over it.",
                loader ? "Place 6 BLOCKS ABOVE the rail (clear of the loading gauge) · chest or hopper against the bin or a leg"
                        : "Place UNDER the rail · chest or hopper against it",
                "Works on a creeping train · comparator reads the car's fill level");
        this.loader = loader;
    }

    /** True while a gantry is tearing its own legs down, so the legs don't recurse back. */
    private static boolean demolishing = false;

    /** Rail block to the underside of the bin, blocks: the head 6 up keeps every part of the model
     *  above AAR Plate F (4.72 m over the rail top), so a box car or a hi-cube passes under it. */
    public static final int HEAD_ABOVE_RAIL = 6;
    /** Legs stand this many blocks either side of the track centre: their inner face is 1.8 m out,
     *  outside the 1.63 m half-width of the loading gauge (the old legs at 1 block stood on the rails). */
    public static final int LEG_OFFSET = 2;

    /**
     * A loadout gantry straddles the track: placing the bin builds a walkway beam out to each side
     * and a leg column down to the ground, clear of the loading gauge.
     */
    @Override
    public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state,
                                net.minecraft.entity.EntityLivingBase placer,
                                net.minecraft.item.ItemStack stack) {
        super.onBlockPlacedBy(world, pos, state, placer, stack);
        if (world.isRemote || !loader) {
            return;
        }
        EnumFacing f = state.getValue(FACING);
        for (EnumFacing side : new EnumFacing[]{f.rotateY(), f.rotateYCCW()}) {
            for (int i = 1; i < LEG_OFFSET; i++) {
                BlockPos beam = pos.offset(side, i);
                if (world.isAirBlock(beam) || world.getBlockState(beam).getBlock().isReplaceable(world, beam)) {
                    world.setBlockState(beam, com.dogpound.railmap.proxy.CommonProxy.gantryDeck.getDefaultState(), 3);
                }
            }
            BlockPos leg = pos.offset(side, LEG_OFFSET);
            for (int drop = 0; drop < 12; drop++) {
                if (!world.isAirBlock(leg) && !world.getBlockState(leg).getBlock().isReplaceable(world, leg)) {
                    break;
                }
                world.setBlockState(leg, com.dogpound.railmap.proxy.CommonProxy.gantryLeg.getDefaultState(), 3);
                leg = leg.down();
            }
        }
        int railBelow = railBelow(world, pos);
        if (railBelow > 0 && railBelow < HEAD_ABOVE_RAIL && placer instanceof EntityPlayer p) {
            p.sendStatusMessage(new TextComponentString("\u00a7eToo low: cars will run through the bin. Put it "
                    + HEAD_ABOVE_RAIL + " blocks above the rail (it is " + railBelow + ")"), false);
        }
    }

    /** Blocks down to the first Immersive Railroading rail under the bin, 0 = none within 8. */
    static int railBelow(World world, BlockPos pos) {
        for (int d = 1; d <= 8; d++) {
            net.minecraft.util.ResourceLocation id = world.getBlockState(pos.down(d)).getBlock().getRegistryName();
            if (id != null && id.getNamespace().equals("immersiverailroading")) return d;
            if (world.getBlockState(pos.down(d)).isFullCube()) return 0;   // a floor in between: not over the track
        }
        return 0;
    }

    /** Taking the gantry down takes its beams and legs with it (legs 1 out on gantries built before 0.5.2). */
    @Override
    public void breakBlock(World world, BlockPos pos, IBlockState state) {
        if (loader && !demolishing) {
            demolishing = true;
            EnumFacing f = state.getValue(FACING);
            for (EnumFacing side : new EnumFacing[]{f.rotateY(), f.rotateYCCW()}) {
                for (int i = 1; i <= LEG_OFFSET; i++) {
                    BlockPos b = pos.offset(side, i);
                    if (world.getBlockState(b).getBlock() == com.dogpound.railmap.proxy.CommonProxy.gantryDeck) {
                        world.setBlockToAir(b);
                    }
                    for (int drop = 0; drop < 12; drop++) {
                        if (world.getBlockState(b).getBlock() != com.dogpound.railmap.proxy.CommonProxy.gantryLeg) {
                            break;
                        }
                        world.setBlockToAir(b);
                        b = b.down();
                    }
                }
            }
            demolishing = false;
        }
        super.breakBlock(world, pos, state);
    }

    @Override
    protected net.minecraft.block.state.BlockStateContainer createBlockState() {
        return new net.minecraft.block.state.BlockStateContainer(this, FACING, SCALED);
    }

    @Override
    public IBlockState getActualState(IBlockState state, IBlockAccess world, BlockPos pos) {
        TileEntity te = world.getTileEntity(pos);
        return state.withProperty(SCALED, te instanceof TileFreightTerminal t && t.scale() != 1f);
    }

    public static final net.minecraft.block.properties.PropertyBool SCALED =
            net.minecraft.block.properties.PropertyBool.create("scaled");

    @Override
    public boolean hasTileEntity(IBlockState state) {
        return true;
    }

    @Override
    public TileEntity createTileEntity(World world, IBlockState state) {
        return loader ? new TileFreightTerminal.Loader() : new TileFreightTerminal.Unloader();
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player,
                                    EnumHand hand, EnumFacing facing, float hitX, float hitY, float hitZ) {
        if (!world.isRemote && world.getTileEntity(pos) instanceof TileFreightTerminal t) {
            player.sendStatusMessage(new TextComponentString(t.statusLine()), true);
        }
        return true;
    }

    /** The gantry hangs over the track, so nothing about it is solid — trains run under it
     *  and you can walk between its legs. */
    @Override
    @SuppressWarnings("deprecation")
    public net.minecraft.util.math.AxisAlignedBB getCollisionBoundingBox(IBlockState state,
            IBlockAccess world, BlockPos pos) {
        return loader ? NULL_AABB : FULL_BLOCK_AABB;
    }

    @Override
    public boolean hasComparatorInputOverride(IBlockState state) {
        return true;
    }

    @Override
    public int getComparatorInputOverride(IBlockState state, World world, BlockPos pos) {
        return world.getTileEntity(pos) instanceof TileFreightTerminal t ? t.redstoneOutput() : 0;
    }

    @Override
    public boolean canProvidePower(IBlockState state) {
        return true;
    }

    @Override
    public int getWeakPower(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing side) {
        return world.getTileEntity(pos) instanceof TileFreightTerminal t ? t.redstoneOutput() : 0;
    }
}
