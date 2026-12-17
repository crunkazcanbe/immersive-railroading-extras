package com.dogpound.railmap.wire;

import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import java.util.List;
import java.util.Random;

/**
 * 12-12 Requested: one all-in-one Trunk Cable - the 12 V pair, a 3-phase mains cable and all 16 signal colours (Data Links
 * ride the colours) in one jacket - that plugs into a device through ONE port, behind it or from underneath. A plain
 * trunk only joins other trunk, devices, and Wire Chase holes (it runs inside chase walls like every other cable); the
 * Breakout Box splits it back into a Power Cable, the 12 V pair, bundled cable and colour wires on its other faces.
 * Mains side = a grid cable node at this block (same trick as a chase with a cable pulled through), LV 1 kV, 150 mm2.
 */
public class BlockTrunk extends BlockWire {
    public static final String SPEC = "COPPER:150.0:THREE_N_PE:LV";   // a heavy trunk: 389 A, a line of 480 V plant (16 mm² burnt out at 680 A in the showcase)
    public final boolean breakout;
    private static final AxisAlignedBB RUN = new AxisAlignedBB(0.2, 0, 0.2, 0.8, 5 / 16.0, 0.8), BOX = new AxisAlignedBB(0.125, 0, 0.125, 0.875, 0.75, 0.875);

    public BlockTrunk(boolean breakout) {
        super(true, breakout ? "trunk_breakout" : "trunk_cable");
        this.breakout = breakout;
        setCreativeTab(com.dogpound.railmap.RailMapTab.INSTANCE);
        if (breakout) setSoundType(net.minecraft.block.SoundType.METAL);
    }

    @Override public EnumBlockRenderType getRenderType(IBlockState s) { return breakout ? EnumBlockRenderType.MODEL : EnumBlockRenderType.INVISIBLE; }
    @Override @SuppressWarnings("deprecation") public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return breakout ? BOX : RUN; }
    @Override @SuppressWarnings("deprecation") public AxisAlignedBB getCollisionBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return breakout ? BOX : NULL_AABB; }
    @Override public int quantityDropped(Random r) { return 1; }

    @Override public void onBlockAdded(World w, BlockPos p, IBlockState s) { super.onBlockAdded(w, p, s); gridSync(w, p); syncAround(w, p); }

    @Override @SuppressWarnings("deprecation")
    public void neighborChanged(IBlockState s, World w, BlockPos p, Block b, BlockPos from) {
        if (!w.isRemote && !w.isSideSolid(p.down(), EnumFacing.UP) && !(w.getBlockState(p.down()).getBlock() instanceof BlockTrunk)) { w.destroyBlock(p, true); return; }
        if (w.getTileEntity(p) instanceof TileWire t) t.sync();
        gridSync(w, p);
    }

    @Override public boolean canPlaceBlockAt(World w, BlockPos p) { return w.getBlockState(p).getBlock().isReplaceable(w, p) && (w.isSideSolid(p.down(), EnumFacing.UP) || w.getBlockState(p.down()).getBlock() instanceof BlockTrunk); }

    @Override
    public void breakBlock(World w, BlockPos p, IBlockState s) {
        if (!w.isRemote) { GridData d = GridData.get(w); if (d.node(p) != null) d.remove(p); }
        super.breakBlock(w, p, s);
        syncAround(w, p);
    }

    private static void syncAround(World w, BlockPos p) {
        for (EnumFacing f : EnumFacing.values()) if (w.getBlockState(p.offset(f)).getBlock() instanceof BlockTrunk) gridSync(w, p.offset(f));
    }

    /** server: the mains conductor as a grid cable node, joining only where its jacket really lands */
    public static void gridSync(World w, BlockPos p) {
        if (w.isRemote || !(w.getBlockState(p).getBlock() instanceof BlockTrunk t)) return;
        GridData d = GridData.get(w);
        GridData.Node n = d.node(p);
        if (n == null) { d.add(p, GridKind.CABLE); n = d.node(p); n.temp = 20; }
        n.spec = SPEC;
        n.sides = sides(w, p, t.breakout);
        d.touch();
    }

    /** a plain trunk's mains reaches: other trunk / a breakout box, a chase hole with power in it, a device that takes mains, a Power Inlet;
     *  a breakout box's: trunk, chase holes and plain Power Cables only (a UPS beside it feeds its 12 V side, not its mains) */
    static int sides(IBlockAccess w, BlockPos p, boolean breakout) {
        int m = 0;
        for (EnumFacing f : EnumFacing.values()) {
            BlockPos q = p.offset(f);
            TileEntity t = w.getTileEntity(q);
            boolean ok = t instanceof TileWire o && o.trunk()
                    || t instanceof TileWireChase c && c.hasPower() && c.hole(f.getOpposite())
                    || !breakout && w.getBlockState(q).getBlock() instanceof com.dogpound.railmap.big.BlockBigPort bp && !bp.control
                    || (breakout ? w.getBlockState(q).getBlock() instanceof com.dogpound.railmap.grid.BlockGrid g && g.kind == GridKind.CABLE
                                 : com.dogpound.railmap.infra.MainsGear.takes(w, q) && !WireNet.intoFront(w, q, f.getOpposite()));
            if (ok) m |= 1 << f.getIndex();
        }
        return m;
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        if (breakout) {
            t.add("§7Splits a Trunk Cable back out: Power Cable, 12 V pair,");
            t.add("§7Bundled Cable and colour wires on its other faces");
        } else {
            t.add("§712 V pair + 3-phase mains (LV, 150 mm²) + all 16 signal colours");
            t.add("§7One port into a device, from behind or underneath");
            t.add("§7Runs inside Wire Chase walls; a Breakout Box splits it");
        }
    }
}
