package com.dogpound.railmap.final9;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 9 #10 - config/irextras_final9.cfg: Final Assembly Hall, Static Test Bay, Test Track Controller, and the
 * Locomotive Works REALISTIC mode. Safe for old worlds: nothing changes until a hall / bay / controller is placed, and
 * REALISTIC mode is off.
 */
@Config(modid = RailMap.MODID, name = "irextras_final9", category = "final9")
public final class F9Config {
    private F9Config() {}

    @Config.Comment("REALISTIC mode of the Locomotive Works: a job takes the batch 9 major components (wheelsets, bogies, carbody / boiler, diesel engine, traction motors) instead of raw plates, frames and motor cores. A component type no batch 9 shop makes yet falls back to the raw parts")
    public static boolean realisticWorks = false;

    @Config.Comment("Time compression of the hall's fit-out steps and the static tests (1 = real minutes)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double speedup = 10;

    @Config.Comment("Fit-out steps use up their materials from the hall's fit-out stores (false = only time)")
    public static boolean stepsUseMaterials = true;

    @Config.Comment("The Test Track Controller only certifies a vehicle whose Final Assembly job passed the Static Test Bay (false = any IR vehicle that passes the dynamic tests)")
    public static boolean certNeedsStatic = true;

    @Config.Comment("Blocks from the Test Track Controller the test vehicle may run before the test is aborted and the brakes go in (an overrun)")
    @Config.RangeInt(min = 32, max = 4096)
    public static int testRadius = 256;

    @Config.Comment("Blocks from the controller the BIND search looks for a vehicle")
    @Config.RangeInt(min = 4, max = 64)
    public static int bindRadius = 24;

    @Config.Comment("Sperling ride index Wz limit a passenger vehicle must meet (locomotives +0.25, freight +0.5)")
    @Config.RangeDouble(min = 1.5, max = 5)
    public static double rideLimit = 3.0;

    @Config.Comment("Braking test: the least mean deceleration (m/s²) a locomotive or coach must reach from the test speed with a full service application; freight needs 60 % of it")
    @Config.RangeDouble(min = 0.1, max = 2)
    public static double minDecel = 0.5;

    @Config.Comment("Acceleration test: the least mean acceleration (m/s²) to the target speed")
    @Config.RangeDouble(min = 0.02, max = 2)
    public static double minAccel = 0.15;

    @Config.Comment("A certified vehicle gets its certificate number as its IR name tag (only when it has no name yet)")
    public static boolean tagCertified = true;
}
