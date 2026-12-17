package com.dogpound.railmap.body9;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 9 #6-7 - config/irextras_body9.cfg: the Boiler Shop and the Carbody Welding Hall. Safe for old worlds: nothing
 * here touches a world until one of these is placed, and the Locomotive Works only asks for their products when the two
 * switches at the bottom are turned on (default OFF).
 */
@Config(modid = RailMap.MODID, name = "irextras_body9", category = "body9")
public final class Body9Config {
    private Body9Config() {}

    @Config.Comment("Boiler shop: time compression of rolling, riveting, tube work and the hydrostatic test (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double boilerSpeedup = 10;

    @Config.Comment("Carbody hall: time compression of the jigs, the spot-weld robots and the water test (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double carbodySpeedup = 10;

    @Config.Comment("Workmanship defects happen (loose rivets, under-expanded tubes, expulsion spots, unsealed seams) and show up at the tests")
    public static boolean defects = true;

    @Config.Comment("A boiler shell stressed past yield at the hydrostatic test bulges and is condemned (scrapped). Off = it only fails the test")
    public static boolean bulgeCondemns = true;

    @Config.Comment("Locomotive Works: a steam locomotive needs a Certified Boiler from the Boiler Shop in the parts stores (default OFF)")
    public static boolean locoWorksNeedsBoiler = false;

    @Config.Comment("Locomotive Works: coaches, wagons and locomotive cabs need a Carbody Shell from the Carbody Welding Hall (default OFF)")
    public static boolean locoWorksNeedsShell = false;
}
