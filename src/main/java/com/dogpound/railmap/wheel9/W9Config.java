package com.dogpound.railmap.wheel9;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 9 B - config/irextras_wheel9.cfg: the Wheelset Shop, the Bogie Frame Shop and the Bogie Assembly Line. Safe for
 * old worlds: nothing here touches a world until one of these is placed; no setting damages blocks.
 */
@Config(modid = RailMap.MODID, name = "irextras_wheel9", category = "wheel9")
public final class W9Config {
    private W9Config() {}

    @Config.Comment("Wheelset shop: time compression of boring, turning, the press stroke, heating, balancing and the UT scan (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double wheelSpeedup = 6;

    @Config.Comment("Wheelset shop: chance a wheel casting or axle forging hides an internal flaw the ultrasonic test must find (0 = never)")
    @Config.RangeDouble(min = 0, max = 0.5)
    public static double flawChance = 0.05;

    @Config.Comment("Wheelset shop: dry press-fits and rough bores can gall (a stick-slip force chart that fails the pass band)")
    public static boolean galling = true;

    @Config.Comment("Bogie frame shop: time compression of robot welding, repairs and the CMM (1 = real time)")
    @Config.RangeDouble(min = 1, max = 120)
    public static double weldSpeedup = 20;

    @Config.Comment("Bogie frame shop: time compression of the stress-relief furnace (1 = real time; a real cycle is ~10 hours)")
    @Config.RangeDouble(min = 1, max = 3600)
    public static double furnaceSpeedup = 240;

    @Config.Comment("Bogie frame shop: seams welded off the joint, out of the heat-input window or past the interpass limit come out defective and must be gouged and re-welded")
    public static boolean weldDefects = true;

    @Config.Comment("Bogie assembly: only wheelsets certified by a Wheelset Shop may go under a bogie (false = any serviceable wheelset)")
    public static boolean requireCertifiedWheelsets = true;

    @Config.Comment("Bogie assembly: only frames that passed the Bogie Frame Shop's CMM may be assembled (false = any bogie frame item)")
    public static boolean requireMeasuredFrames = true;

    @Config.Comment("Bogie assembly: time compression of the assembly stations and the load test rig (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double lineSpeedup = 6;
}
