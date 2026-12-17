package com.dogpound.railmap.tech8;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 8 D - config/irextras_tech8.cfg: battery cell factory, cleanroom fab, textile mill. Nothing touches a world
 * until one of these is placed; the harsh effects have switches.
 */
@Config(modid = RailMap.MODID, name = "irextras_tech8", category = "tech8")
public final class Tech8Config {
    private Tech8Config() {}

    @Config.Comment("Formation rack: a bad cell pushed too hard can go into thermal runaway (smoke, FIRE alarm, the channel's cells are scrapped). Never sets blocks on fire")
    public static boolean thermalRunaway = true;

    @Config.Comment("How fast the high-tech lines run (2 = twice as fast; the process maths stays the same)")
    @Config.RangeDouble(min = 0.25, max = 8)
    public static double processSpeed = 1.0;

    @Config.Comment("Cleanroom: particles really kill dies (off = the particle count is only shown)")
    public static boolean particlesKillDies = true;
}
