package com.dogpound.railmap.proc7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 H - config/irextras_proc7.cfg: weigh-feeder, compressor sequencing cabinet, waste heat recovery panel,
 * factory energy optimizer, bulk cargo flow control room. Nothing touches a world until one of these is placed; the
 * harsh effects have switches.
 */
@Config(modid = RailMap.MODID, name = "irextras_proc7", category = "proc7")
public final class Proc7Config {
    private Proc7Config() {}

    @Config.Comment("Compressor cabinet: pneumatic plants (welding cells, assembly lines) on its air header are held while the header is under 4 bar")
    public static boolean airStarvesPlants = true;

    @Config.Comment("Energy optimizer: it may hold flexible plants through the peak tariff (off = it only advises)")
    public static boolean optimizerHolds = true;

    @Config.Comment("Waste heat recovery: how much recovered heat is worth (1 = 100 kW saves a firing dryer about half its coal)")
    @Config.RangeDouble(min = 0, max = 5)
    public static double heatCredit = 1.0;
}
