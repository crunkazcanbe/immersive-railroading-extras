package com.dogpound.railmap.signal;

import com.dogpound.railmap.RailMapConfig;
import com.dogpound.railmap.graph.TrainNode;
import net.minecraft.block.BlockRailBase;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;

/**
 * 12-12 compat: an IR Extras signal standing by another mod's track (Traincraft, Create, Steam 'n' Rails, Railcraft or
 * vanilla rails) has no IR track piece to walk, so it works its blocks the simple absolute-block way: block 1 runs from
 * the signal to the next IR Extras signal down the line facing the same way, block 2 to the one after, and so on.
 * Any train (IR or not) standing in a block holds the signal behind it at Stop; the next one shows Approach, etc.
 * <p>
 * ponytail: the blocks are measured in a straight corridor along the signal's facing (2.5 blocks either side), so on a
 * sharp curve a block's far end can miss the track; follow the foreign track's own path (Create TrackPath) if layouts
 * with tight curves between signals need it.
 */
public final class ForeignBlocks {
    private ForeignBlocks() {}

    /** a section with no further signal after it runs this far */
    static final int OPEN_BLOCK = 64;
    static final double HALF_WIDTH = 2.5;

    /** another mod's track: any vanilla-style rail, or a Traincraft / Create / Railways / Railcraft track block */
    public static boolean isTrack(IBlockState s) {
        if (s.getBlock() instanceof BlockRailBase) return true;
        ResourceLocation id = s.getBlock().getRegistryName();
        if (id == null) return false;
        String ns = id.getNamespace(), p = id.getPath();
        if (!(ns.equals("tc") || ns.equals("create") || ns.equals("railways") || ns.equals("railcraft"))) return false;
        if (p.endsWith("observer") || p.endsWith("signal") || p.endsWith("station")) return false;
        return p.contains("track") || p.contains("rail");
    }

    /** the nearest foreign track cell beside the mast (null = none: the signal stays dark) */
    static BlockPos trackBeside(World w, BlockPos mast) {
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.getAllInBoxMutable(mast.add(-3, -2, -3), mast.add(3, 1, 3))) {
            if (!w.isBlockLoaded(p) || !isTrack(w.getBlockState(p))) continue;
            double d = p.distanceSq(mast);
            if (d < bd) { bd = d; best = p.toImmutable(); }
        }
        return best;
    }

    /** the aspect for a mast with no IR track, or null when it has no foreign track either */
    static SignalEngine.Result compute(World w, TileSignalMast mast, List<TrainNode> trains) {
        BlockPos rail = trackBeside(w, mast.getPos());
        if (rail == null) return null;
        EnumFacing f = mast.facing();
        double fx = f.getXOffset(), fz = f.getZOffset();
        double ox = rail.getX() + 0.5, oz = rail.getZ() + 0.5, oy = rail.getY();
        // block ends: the next masts down the line facing the same way, beside the same track
        List<Double> ends = new ArrayList<>();
        BlockPos mp = mast.getPos();
        double mLat = (mp.getX() + 0.5 - ox) * -fz + (mp.getZ() + 0.5 - oz) * fx;
        for (TileSignalMast o : SignalRegistry.masts(w.provider.getDimension())) {
            if (o == mast || o.isInvalid() || o.facing() != f) continue;
            BlockPos q = o.getPos();
            double along = (q.getX() + 0.5 - ox) * fx + (q.getZ() + 0.5 - oz) * fz;
            double lat = (q.getX() + 0.5 - ox) * -fz + (q.getZ() + 0.5 - oz) * fx;
            if (along > 2 && Math.abs(lat - mLat) <= 2 && Math.abs(q.getY() - mp.getY()) <= 6 && along < RailMapConfig.maxBlockLength) ends.add(along);
        }
        ends.sort(Double::compare);
        double[] b = new double[4];
        for (int i = 1; i < 4; i++) b[i] = i - 1 < ends.size() ? ends.get(i - 1) : b[i - 1] + OPEN_BLOCK;
        int clear = 3;
        for (int blk = 0; blk < 3 && clear == 3; blk++) if (occupied(w, trains, ox, oy, oz, fx, fz, blk == 0 ? 0 : b[blk], b[blk + 1])) clear = blk;
        return new SignalEngine.Result(Aspect.forClearBlocks(clear, RailMapConfig.threeBlockSignalling), clear, b[1]);
    }

    static boolean occupied(World w, List<TrainNode> trains, double ox, double oy, double oz, double fx, double fz, double from, double to) {
        for (TrainNode t : trains) {
            double along = (t.x - ox) * fx + (t.z - oz) * fz, lat = (t.x - ox) * -fz + (t.z - oz) * fx;
            if (along >= from && along < to && Math.abs(lat) <= HALF_WIDTH && Math.abs(t.y - oy) <= 4 && onTrack(w, t)) return true;
        }
        return false;
    }

    /** only trains standing on this kind of track count (an IR line crossing the corridor is not in the block) */
    static boolean onTrack(World w, TrainNode t) {
        BlockPos c = new BlockPos(Math.floor(t.x), Math.floor(t.y), Math.floor(t.z));
        for (BlockPos p : BlockPos.getAllInBoxMutable(c.add(-1, -2, -1), c.add(1, 1, 1)))
            if (w.isBlockLoaded(p) && isTrack(w.getBlockState(p))) return true;
        return false;
    }
}
