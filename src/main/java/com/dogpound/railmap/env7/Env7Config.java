package com.dogpound.railmap.env7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 J - config/irextras_env7.cfg: flood barrier desk, slope stability console, wind park control room, noise and
 * vibration monitoring station, water treatment plant desk. Safe for old worlds: nothing here touches a world until one
 * of these is placed; the harsh effects each have a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_env7", category = "env7")
public final class Env7Config {
    private Env7Config() {}

    @Config.Comment("Flood barrier: river water over the sill comes in through OPEN gates and floods the protected cell's track formation")
    public static boolean floodInflow = true;

    @Config.Comment("Flood barrier: closed gates and a flooded formation close the line (a real incident hold the driverless trains obey)")
    public static boolean floodHolds = true;

    @Config.Comment("Slope console: a slope that fails (factor of safety under 1.0 for a minute) closes the line until inspected")
    public static boolean slipHolds = true;

    @Config.Comment("Slope console: rockfall chance multiplier (0 = only real falling blocks set the fence sensor off)")
    @Config.RangeDouble(min = 0, max = 10)
    public static double rockfall = 1.0;

    @Config.Comment("Wind park: vibration trips stop the turbine (ISO 10816-21 style 7.1 mm/s)")
    public static boolean vibTrips = true;

    @Config.Comment("Noise station: the microphone drifts out of calibration (dB per game day) until it is calibrated")
    @Config.RangeDouble(min = 0, max = 3)
    public static double micDrift = 0.4;

    @Config.Comment("Water treatment: how far (blocks) the treated-water main reaches to water columns and water inlets")
    @Config.RangeInt(min = 8, max = 512)
    public static int mainRange = 128;
}
