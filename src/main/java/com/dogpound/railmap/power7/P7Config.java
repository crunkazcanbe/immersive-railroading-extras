package com.dogpound.railmap.power7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 D - config/irextras_power7.cfg: load bank, substation mimic panel, cable fault location bench, battery cell
 * monitoring cabinet, traction motor test bench, brake dynamometer. Safe for old worlds: nothing here touches a world
 * until one of these is placed, and the harsh effects (a BMS opening a battery string, live test leads wrecking the
 * fault-location set, surge tests ageing a cable) each have a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_power7", category = "power7")
public final class P7Config {
    private P7Config() {}

    @Config.Comment("Load bank auto test: seconds each step (25 / 50 / 75 / 100 %) is held")
    @Config.RangeInt(min = 5, max = 600)
    public static int loadStepS = 30;

    @Config.Comment("Load bank: dump the load when the supply frequency stays below this (per cent of nominal) for 3 s (real underfrequency guard)")
    @Config.RangeInt(min = 50, max = 99)
    public static int loadUfPct = 90;

    @Config.Comment("Battery cell monitor: the BMS opens the battery string (Battery Storage OFF) on a cell under-voltage or over-temperature")
    public static boolean bmsTrip = true;

    @Config.Comment("Battery cell monitor: how fast cells age (1 = about 4000 full cycles to 80 % health at 25 °C)")
    @Config.RangeDouble(min = 0, max = 50)
    public static double cellAgeing = 1.0;

    @Config.Comment("Cable fault bench: test leads put on a LIVE cable destroy the set (screwdriver repair)")
    public static boolean liveLeadsBurn = true;

    @Config.Comment("Cable fault bench: surge (thumper) shots above the cable's rating age its insulation a little")
    public static boolean thumpAges = true;

    @Config.Comment("Cable fault bench: the TRAINING key may inject faults into a dead feeder (they are cleared from the bench)")
    public static boolean allowInject = true;

    @Config.Comment("Test benches: time compression of the motor heat run and the dyno spin-up (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double benchSpeedup = 10;
}
