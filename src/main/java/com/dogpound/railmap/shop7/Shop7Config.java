package com.dogpound.railmap.shop7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 F workshop (#72 #75 #76 #77 #80) - config/irextras_shop7.cfg. Safe for old worlds: a vehicle is taken as
 * freshly aligned the first time it is seen, and the reliability figures start from what FleetData already holds.
 */
@Config(modid = RailMap.MODID, name = "irextras_shop7", category = "shop7")
public final class Shop7Config {
    private Shop7Config() {}

    @Config.Comment("Bogies slowly go out of square with km run, and an out-of-tolerance bogie wears its wheels and bearings faster (off = alignment is only measured, never matters)")
    public static boolean alignmentWear = true;

    @Config.Comment("How fast bogies drift out of alignment: mm of tram (diagonal) per 1000 km at 1.0")
    @Config.RangeDouble(min = 0, max = 10)
    public static double alignDriftPer1000km = 0.6;

    @Config.Comment("Most extra wheel wear an out-of-square bogie can cause (1.6 = 60 % faster at the worst)")
    @Config.RangeDouble(min = 1, max = 3)
    public static double alignWearMax = 1.6;

    @Config.Comment("Tram (wheelbase diagonal difference) tolerance, mm")
    @Config.RangeDouble(min = 0.5, max = 10)
    public static double tramTolMm = 2.0;

    @Config.Comment("Axle parallelism (yaw) tolerance, mrad")
    @Config.RangeDouble(min = 0.1, max = 5)
    public static double yawTolMrad = 1.0;

    @Config.Comment("Wheel-load imbalance tolerance (diagonal dQ/Q), percent (EN 14363 practice: about 4-5 %)")
    @Config.RangeDouble(min = 1, max = 15)
    public static double loadTolPct = 4.0;

    @Config.Comment("Ride height tolerance per corner, mm")
    @Config.RangeDouble(min = 0.5, max = 10)
    public static double rideTolMm = 3.0;

    @Config.Comment("Vibration analyzer: battery used per measurement, percent (recharge it in the Train Wiring Test Rack's charger)")
    @Config.RangeInt(min = 0, max = 50)
    public static int vibBatteryPerTest = 2;

    @Config.Comment("A 1000 V insulation test damages electronic cards (real rule: never megger electronics at full voltage). Off = it just fails the test")
    public static boolean meggerDamagesCards = true;

    @Config.Comment("Parts washer: caustic wash on electronic cards and hot alkaline on light alloy damage them; undried steel parts flash-rust")
    public static boolean washerDamage = true;

    @Config.Comment("Parts washer cycle length (seconds) for the SHORT / NORMAL / LONG selector positions are 10 / 20 / 40 x this")
    @Config.RangeDouble(min = 0.1, max = 10)
    public static double washTimeScale = 1.0;

    @Config.Comment("Reliability dashboard: the MDBF target (km per failure) that lights TARGET MISSED and raises the alarm, unless the desk's own TARGET knob sets one")
    @Config.RangeInt(min = 10, max = 10000000)
    public static int mdbfTargetKm = 2000;
}
