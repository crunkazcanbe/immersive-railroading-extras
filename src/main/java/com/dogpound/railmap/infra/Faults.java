package com.dogpound.railmap.infra;

import com.dogpound.railmap.ModSounds;
import com.dogpound.railmap.RailMapConfig;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

/**
 * What an electrical fault does, by the size of the plant (her rule 2026-10-26: "wrong voltage / overload / miswire
 * trip, spark, burn, fire, and for heavy plant a real explosion"). A breaker trip is sparks + a clunk; small gear
 * smokes and burns out (the 12 V terminal's screwdriver repair, as everywhere); 480 V plant on a badly wrong voltage or
 * a dead short catches fire; the biggest plant blows up like the factory's TileMachine.explode (config: power, terrain).
 */
public final class Faults {
    private Faults() {}

    /** SMALL = desks, signals, electronics; HEAVY = 480 V motors / heaters; BIG = MV plant, hydrogen and fuel stores */
    public enum Size { SMALL, HEAVY, BIG }

    /** a breaker / MCB opens on overload: a flash of sparks and the clunk */
    public static void trip(World w, BlockPos p, String name, String why) {
        w.playSound(null, p, ModSounds.BREAKER_TRIP, SoundCategory.BLOCKS, 1f, 1f);
        if (w instanceof WorldServer ws) {
            ws.spawnParticle(EnumParticleTypes.FIREWORKS_SPARK, p.getX() + 0.5, p.getY() + 0.8, p.getZ() + 0.5, 14, 0.2, 0.2, 0.2, 0.08);
            ws.spawnParticle(EnumParticleTypes.SMOKE_NORMAL, p.getX() + 0.5, p.getY() + 0.8, p.getZ() + 0.5, 6, 0.2, 0.2, 0.2, 0.01);
        }
        Recorder.event(w, name + " supply TRIPPED: " + why);
    }

    /**
     * a badly wrong voltage (2x or more) or a dead short on heavy plant: on top of its own burn-out (smoke, the 12 V
     * terminal BURNT - the owner's burn callback) 480 V plant catches fire and the biggest plant explodes. Small gear
     * (12-11) smokes and its cabinet top catches fire; repair is the same screwdriver + part.
     */
    public static void severe(World w, BlockPos p, String name, Size size, String why) {
        w.playSound(null, p, ModSounds.ARC_FLASH, SoundCategory.BLOCKS, size == Size.SMALL ? 0.6f : 1f, size == Size.SMALL ? 1.3f : 0.9f);
        String how = "BURNT OUT";
        if (size == Size.SMALL) {                                                // 12-11 Requested: single-block gear burns like the big plant - its cabinet catches
            if (w instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.SMOKE_LARGE, p.getX() + 0.5, p.getY() + 0.9, p.getZ() + 0.5, 30, 0.25, 0.3, 0.25, 0.02);
            if (RailMapConfig.faultFires)                                        // on its top if fire can sit there, else round its foot (a cabinet top is rarely solid)
                for (BlockPos q : new BlockPos[]{p.up(), p.north(), p.south(), p.east(), p.west()})
                    if (w.isAirBlock(q) && Blocks.FIRE.canPlaceBlockAt(w, q)) { w.setBlockState(q, Blocks.FIRE.getDefaultState(), 11); how = "ON FIRE"; }
        } else if (RailMapConfig.faultFires) { fire(w, p); how = "ON FIRE"; }
        if (size == Size.BIG && RailMapConfig.faultExplosions) {
            w.newExplosion(null, p.getX() + 0.5, p.getY() + 1, p.getZ() + 0.5, (float) RailMapConfig.faultExplosionPower, RailMapConfig.faultFires, RailMapConfig.faultExplosionTerrain);
            how = "EXPLODED";
        }
        String msg = name + " " + how + ": " + why + " - screwdriver to repair once the supply is right";
        AlarmManager.get(w).raise(w, "gearfire:" + p.toLong(), AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, msg, p, true);
        Recorder.event(w, msg);
    }

    /** sets the air round it alight (flammable or not, like an electrical fire spreading from the cabinet) */
    private static void fire(World w, BlockPos p) {
        if (w instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.FLAME, p.getX() + 0.5, p.getY() + 0.8, p.getZ() + 0.5, 40, 0.5, 0.5, 0.5, 0.03);
        for (BlockPos q : BlockPos.getAllInBox(p.add(-1, 0, -1), p.add(1, 1, 1)))
            if (w.isAirBlock(q) && Blocks.FIRE.canPlaceBlockAt(w, q)) w.setBlockState(q, Blocks.FIRE.getDefaultState(), 11);
    }

    /** a screwdriver repaired it: the standing fire alarm goes */
    public static void repaired(World w, BlockPos p) { AlarmManager.get(w).clear("gearfire:" + p.toLong()); }
}
