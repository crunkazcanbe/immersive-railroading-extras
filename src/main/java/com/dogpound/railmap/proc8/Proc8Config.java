package com.dogpound.railmap.proc8;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 8 C - config/irextras_proc8.cfg: glass float line, cement kiln, chemical reactor + column, paper mill,
 * plastics moulding shop. Nothing touches a world until one is placed; the harsh effects have switches.
 */
@Config(modid = RailMap.MODID, name = "irextras_proc8", category = "proc8")
public final class Proc8Config {
    private Proc8Config() {}

    @Config.Comment("Chemical reactor: a runaway lifts the relief valve and the reactor contents go to the flare (off = it only trips)")
    public static boolean reliefDumpsBatch = true;

    @Config.Comment("Cement kiln: an overheated shell (hot spot) damages the refractory and trips the kiln for a reline")
    public static boolean kilnRefractoryWear = true;

    @Config.Comment("Glass float line: with no hydrogen / nitrogen over the tin bath the tin oxidises and is used up")
    public static boolean tinOxidation = true;

    @Config.Comment("Production speed multiplier for all batch 8 C plants (1 = real-ish rates)")
    @Config.RangeDouble(min = 0.1, max = 10)
    public static double speed = 1.0;
}
