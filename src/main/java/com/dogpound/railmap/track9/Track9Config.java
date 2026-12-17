package com.dogpound.railmap.track9;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 9 track works - config/irextras_track9.cfg: rail rolling mill, concrete sleeper plant, turnout shop. Safe for
 * old worlds: nothing here touches a world until one of these is placed. The harsh effects each have a switch; none of
 * them damages blocks.
 */
@Config(modid = RailMap.MODID, name = "irextras_track9", category = "track9")
public final class Track9Config {
    private Track9Config() {}

    @Config.Comment("Rail mill: time compression of reheating, rolling and the cooling bed (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double millSpeedup = 10;

    @Config.Comment("Rail mill: a stand overloaded by a cold bar trips and the bar cobbles (scrap, COBBLE CLEAR needed)")
    public static boolean cobbles = true;

    @Config.Comment("Sleeper plant: time compression of the steam cure (1 = real time: a cure takes many hours)")
    @Config.RangeDouble(min = 1, max = 2000)
    public static double cureSpeedup = 400;

    @Config.Comment("Sleeper plant: strands tensioned past 80 % of their breaking load can snap (lost strand, an alarm; nobody is hurt)")
    public static boolean strandSnaps = true;

    @Config.Comment("Turnout shop: time compression of melting, annealing and planing (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double shopSpeedup = 10;

    @Config.Comment("Turnout shop: a planer stroke past the tool's force limit breaks the insert (the blade is scrapped)")
    public static boolean toolBreakage = true;
}
