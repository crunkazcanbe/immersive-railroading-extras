package com.dogpound.railmap.irmb9;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 9 #11-12 - config/irextras_irmb9.cfg: process-control panels for Immersive Railroading's own multiblocks and the
 * optional "realistic production" rule. Safe for old worlds: an IR machine only changes once a panel is placed AND
 * linked to it, and realistic production is OFF by default (OFF = nothing anywhere is touched).
 */
@Config(modid = RailMap.MODID, name = "irextras_irmb9", category = "irmb9")
public final class Irmb9Config {
    private Irmb9Config() {}

    @Config.Comment("REALISTIC PRODUCTION (default OFF = IR's machines work exactly as before). ON: IR's Steam Hammer, Plate Rolling Machine, Rail Roller, Casting Basin and Boiler Roller only work under a powered, linked IR Extras control panel, and every cycle takes its batch 8/9 parts from that panel's feed bin (graded steel billets / slabs / hot coil, forgings, rolled rails, wheelsets, bogies - with a fallback to plain steel when a part's mod package is not in the game). Machines without a panel are held.")
    public static boolean realisticProduction = false;

    @Config.Comment("How far (blocks) a panel looks for its IR machine when LINK is pressed")
    @Config.RangeInt(min = 4, max = 64)
    public static int linkRange = 24;

    @Config.Comment("Furnace / heater time compression (1 = ~1 minute from cold to the setpoint)")
    @Config.RangeDouble(min = 0.2, max = 20)
    public static double heatRate = 1;

    @Config.Comment("Grade C and B parts lose crop ends (rails / plates come out 10-25 % short; the crops go to the quarantine bin as scrap)")
    public static boolean cropLoss = true;

    @Config.Comment("Rejected (grade R) parts are taken out of the IR machine into the panel's QUARANTINE bin (nothing is destroyed - take them out to accept them on concession)")
    public static boolean quarantineRejects = true;

    @Config.Comment("Joules billed on the grid for each RF the panel's DRIVE FEED pushes into the IR machine")
    @Config.RangeDouble(min = 1, max = 10000)
    public static double joulesPerRf = 250;
}
