package com.dogpound.railmap.furn10a;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 10 A - config/irextras_furn10a.cfg: sawmill, wood lathe + CNC router, finishing line, upholstery + foam shop,
 * glass shop. Safe for old worlds: nothing here touches a world until one of these machines is placed.
 */
@Config(modid = RailMap.MODID, name = "irextras_furn10a", category = "furn10a")
public final class F10aConfig {
    private F10aConfig() {}

    @Config.Comment("Time compression of every furniture-factory station (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double speedup = 6;

    @Config.Comment("The 12 V signal bus: machines send and obey START / STOP / E-STOP / RECIPE / JOB DONE / FAULT on their control wire (false = local controls only)")
    public static boolean busSignals = true;

    @Config.Comment("Harsh breakage: band saws snap when abused, lathe blanks catch and fly, tempered glass explodes in the quench (false = the piece is only rejected)")
    public static boolean breakage = true;

    @Config.Comment("Glass shop: chance per panel of a nickel-sulphide inclusion (spontaneous breakage; the heat-soak test finds it)")
    @Config.RangeDouble(min = 0, max = 0.2)
    public static double nisChance = 0.02;
}
