package com.dogpound.railmap.qm8;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 8 F - config/irextras_qm8.cfg: quality lab, MES / OEE dashboard, food bottling line, factory fire + gas
 * safety system. Nothing touches a world until one of these is placed; the harsh effects have switches.
 */
@Config(modid = RailMap.MODID, name = "irextras_qm8", category = "qm8")
public final class Qm8Config {
    private Qm8Config() {}

    @Config.Comment("Quality lab: what a certified lot is worth at the Commodity Exchange per grade step (0.05 = +5 % for the lowest grade, +15 % for the top one)")
    @Config.RangeDouble(min = 0, max = 0.5)
    public static double certPremium = 0.05;

    @Config.Comment("Quality lab: what a REJECTED (quarantined) lot fetches at the Exchange, as a fraction of the bid (it sells as scrap)")
    @Config.RangeDouble(min = 0, max = 1)
    public static double rejectFactor = 0.6;

    @Config.Comment("Quality lab: the rolling mill and the welding cell refuse stock whose certificate says REJECTED")
    public static boolean plantsRefuseRejects = true;

    @Config.Comment("Fire + gas: gas plants (refinery, coke oven, electrolyser, tank car stations, oil press) can spring leaks while running")
    public static boolean gasLeaks = true;

    @Config.Comment("Fire + gas: a gas cloud over 100 % LEL next to a hot running plant ignites (places real fire). Off by default")
    public static boolean gasIgnites = false;

    @Config.Comment("Fire + gas: a confirmed fire / high gas trips (holds) the plants in that zone until RESET")
    public static boolean tripsPlants = true;

    @Config.Comment("Bottling line: deliver bottles straight into station vending machines within this many blocks (DELIVER button / AUTO DELIVER key)")
    @Config.RangeInt(min = 0, max = 256)
    public static int deliverRange = 64;
}
