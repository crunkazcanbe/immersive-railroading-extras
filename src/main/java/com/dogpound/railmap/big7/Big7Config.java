package com.dogpound.railmap.big7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 L (the big showpieces) - config/irextras_big7.cfg: digital twin, scenario selector desk, control desk builder,
 * master engineering console, training simulator. Safe for old worlds: nothing here acts until one is placed, and the
 * one harsh exercise (a real thunderstorm) has a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_big7", category = "big7")
public final class Big7Config {
    private Big7Config() {}

    @Config.Comment("Digital twin: most track points sent to the table (more = finer curves, bigger sync packets)")
    @Config.RangeInt(min = 200, max = 6000)
    public static int twinPoints = 1200;

    @Config.Comment("Scenario desk: the SEVERE WEATHER button may start a real thunderstorm (lightning trips unprotected grid lines)")
    public static boolean weatherExercise = true;

    @Config.Comment("Control desk builder: how many modules a row may run each way from the controller")
    @Config.RangeInt(min = 1, max = 16)
    public static int deskRow = 8;

    @Config.Comment("Control desk builder: the farthest a module may be bound to a machine (blocks)")
    @Config.RangeInt(min = 8, max = 1024)
    public static int bindRange = 128;
}
