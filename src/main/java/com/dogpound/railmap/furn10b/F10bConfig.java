package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 10 B - config/irextras_furn10b.cfg: the furniture factory's metal, stone, porcelain, electronics shops and the
 * final assembly line. Safe for old worlds: nothing happens until one is placed.
 */
@Config(modid = RailMap.MODID, name = "irextras_furn10b", category = "furn10b")
public final class F10bConfig {
    private F10bConfig() {}

    @Config.Comment("Time compression of the shops' process steps (1 = real time; the kiln and the dryer are hours long in real life)")
    @Config.RangeDouble(min = 1, max = 120)
    public static double speedup = 20;

    @Config.Comment("An E-STOP raised on the 12 V control bus latches the E-STOP of every batch 10 machine on that bus (the line E-stop chain)")
    public static boolean busEstop = true;

    @Config.Comment("Kiln cracks, weld expulsions, cold solder joints and the like scrap the part (false = they only lower it to grade B)")
    public static boolean realisticScrap = true;

    @Config.Comment("The Final Assembly Line needs the furniture parts (false = it builds from nothing, for testing / creative)")
    public static boolean assemblyNeedsParts = true;

    @Config.Comment("Most orders the assembly line queue holds")
    @Config.RangeInt(min = 4, max = 200)
    public static int maxQueue = 40;
}
