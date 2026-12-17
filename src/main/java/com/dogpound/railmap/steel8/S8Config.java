package com.dogpound.railmap.steel8;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 8 A - config/irextras_steel8.cfg: Basic Oxygen Furnace, Ladle Furnace, Ladle Crane, Continuous Caster, Hot Strip
 * Mill. Safe for old worlds: nothing happens until one is placed. Every harsh effect has a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_steel8", category = "steel8")
public final class S8Config {
    private S8Config() {}

    @Config.Comment("Time compression of the steel processes (1 = real time: a 99 t BOF blow takes ~15 min, a ladle casts in ~40 min)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double speedup = 8;

    @Config.Comment("Scale of the electrical loads the plants put on the grid (1 = real: BOF 1.5 MW, ASU +3 MW, LF arc up to 18 MW, mill 8 MW)")
    @Config.RangeDouble(min = 0.01, max = 2)
    public static double powerScale = 0.25;

    @Config.Comment("A ladle spill / caster breakout sets fire to the floor and burns anyone within 3 blocks")
    public static boolean spillsBurn = true;

    @Config.Comment("Carrying a hot / full Steel Ladle in your inventory sets you on fire (use the Ladle Crane)")
    public static boolean hotLadleBurns = true;

    @Config.Comment("The ladle swings out of the crane hook (spill) above this sway angle in degrees with steel in it")
    @Config.RangeDouble(min = 5, max = 45)
    public static double spillSwayDeg = 12;

    @Config.Comment("The caster's torch cutter needs oxygen in the caster's oxygen tank (piped from the Electrolysis Plant)")
    public static boolean torchNeedsOxygen = true;

    @Config.Comment("Continuous caster: breakouts are possible (thin shell, sticker, liquid core). Off = the caster only warns")
    public static boolean breakouts = true;

    @Config.Comment("Hot strip mill: cobbles are possible (the strip wrecks in the stands)")
    public static boolean cobbles = true;
}
