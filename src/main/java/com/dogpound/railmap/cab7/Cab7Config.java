package com.dogpound.railmap.cab7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 A cab equipment - config/irextras_cab7.cfg. All new blocks: nothing changes on a locomotive until a player
 * places one of them and links it.
 */
@Config(modid = RailMap.MODID, name = "irextras_cab7", category = "cab7")
public final class Cab7Config {
    private Cab7Config() {}

    @Config.Comment("Cab equipment needs its real supply from an IR Extras grid cable (desks 120/240 V AC, HV cabinet 480 V 3-phase aux). false = only the 12 V terminal is needed")
    public static boolean supplyRequired = true;

    @Config.Comment("How far (blocks) a cab block reaches to link to a locomotive (the nearest, or the one the player who works it is riding)")
    @Config.RangeInt(min = 4, max = 64)
    public static int reach = 16;

    @Config.Comment("A linked HV Traction Cabinet really gates the loco's traction: isolator open / earthed / line contactor out = no power whoever drives (keyboard too). false = it only displays")
    public static boolean hvGatesTraction = true;

    @Config.Comment("Shunting console deadman: seconds of no DEADMAN press while moving before the warning (then 5 s to the penalty brake)")
    @Config.RangeInt(min = 5, max = 120)
    public static int deadmanS = 20;

    @Config.Comment("Shunting console top speed, km/h")
    @Config.RangeInt(min = 3, max = 40)
    public static int shuntMaxKmh = 15;

    @Config.Comment("Injected faults may blow real fuses in the HV cabinet (the TM2 inverter fault). false = the module only trips")
    public static boolean faultsBlowFuses = true;
}
