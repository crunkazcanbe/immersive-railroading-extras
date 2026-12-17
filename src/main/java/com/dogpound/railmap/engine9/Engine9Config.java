package com.dogpound.railmap.engine9;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 9 #8-9 - config/irextras_engine9.cfg: the Diesel Engine Works (assembly line + test cell dynamometer) and the
 * Traction Motor Works (winding, VPI, balancing). Safe for old worlds: nothing here touches a world until one of these
 * is placed; the two Locomotive Works switches default OFF so existing production keeps its old bill of materials.
 */
@Config(modid = RailMap.MODID, name = "irextras_engine9", category = "engine9")
public final class Engine9Config {
    private Engine9Config() {}

    @Config.Comment("Engine works: time compression of block machining and the test-cell run-in (1 = real time; 10 = a 45 min run-in in ~4.5 min)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double cellSpeedup = 10;

    @Config.Comment("Engine works: the test cell burns real diesel from its day tank (any fluid called diesel, piped in)")
    public static boolean needFuel = true;

    @Config.Comment("Engine works: fraction of the real fuel burn actually drawn from the tank (1 = a 3 MW engine really drinks ~750 L/h)")
    @Config.RangeDouble(min = 0, max = 1)
    public static double fuelScale = 0.05;

    @Config.Comment("Engine works: the engine protection trips (low oil pressure, coolant overtemperature, oil-mist crankcase pressure, overspeed) shut the test engine down")
    public static boolean cellTrips = true;

    @Config.Comment("Motor works: time compression of the VPI cycle, the preheat and cure oven and resin ageing (1 = real time; 60 = a 4 h cure in 4 min). The winder runs in real time.")
    @Config.RangeDouble(min = 1, max = 120)
    public static double motorSpeedup = 60;

    @Config.Comment("Motor works: VPI resin left warm too long ages and finally GELS in the storage tank (it must then be dumped)")
    public static boolean resinGel = true;

    @Config.Comment("Locomotive Works: a diesel locomotive also needs one Certified Diesel Engine from the engine works test cell (default OFF)")
    public static boolean locoWorksNeedEngine = false;

    @Config.Comment("Locomotive Works: a diesel locomotive's Motor Cores are replaced by bench-certified Traction Motors (default OFF)")
    public static boolean locoWorksNeedMotors = false;
}
