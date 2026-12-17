package com.dogpound.railmap.stn7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 I - config/irextras_stn7.cfg: AGV dispatcher, dangerous goods panel, station HVAC, fare inspection console,
 * station energy desk, accessibility test panel. Safe for old worlds: nothing here touches a world until one of these is
 * placed; the energy desk switches nothing until its selectors are moved off ON (the default), and the harsh effects
 * each have a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_stn7", category = "stn7")
public final class Stn7Config {
    private Stn7Config() {}

    @Config.Comment("AGV dispatcher: number of automated guided vehicles in the fleet")
    @Config.RangeInt(min = 1, max = 6)
    public static int agvCount = 4;

    @Config.Comment("AGV dispatcher: AGV speed at NORM, blocks per second (SLOW is half, FAST is 1.5x; loaded AGVs run at 75 %)")
    @Config.RangeDouble(min = 0.5, max = 8)
    public static double agvSpeed = 3.0;

    @Config.Comment("AGV dispatcher: how far from the dispatcher a transfer point may be linked, blocks")
    @Config.RangeInt(min = 16, max = 256)
    public static int agvReach = 96;

    @Config.Comment("AGV dispatcher: a flat AGV battery strands it where it stands (alarm; RESET + recall tows it home). Off = it limps home at 0 %")
    public static boolean agvStrand = true;

    @Config.Comment("Dangerous goods panel: players walking into an active isolation zone are warned on screen")
    public static boolean dgWarnPlayers = true;

    @Config.Comment("Station HVAC: filter loading rate (Pa per m3/s of air per second); 0.002 = a clean filter is dirty after about 3 h of full flow")
    @Config.RangeDouble(min = 0, max = 0.1)
    public static double filterLoad = 0.002;

    @Config.Comment("Station HVAC: a fire alarm within this many blocks puts the plant into smoke-control mode")
    @Config.RangeInt(min = 8, max = 128)
    public static int hvacFireReach = 48;

    @Config.Comment("Fare console: radius in which it finds and drives fare gates and Pride Card readers")
    @Config.RangeInt(min = 4, max = 64)
    public static int fareRadius = 24;

    @Config.Comment("Fare console: PENALTY really charges the inspected passenger's bank account")
    public static boolean penaltyFares = true;

    @Config.Comment("Fare console: penalty fare, cents")
    @Config.RangeInt(min = 0, max = 100000)
    public static int penaltyCents = 2000;

    @Config.Comment("Energy desk: radius in which it meters and switches station loads (lamps, heaters, lifts, kiosks, chargers)")
    @Config.RangeInt(min = 8, max = 128)
    public static int energyRadius = 48;

    @Config.Comment("Energy desk: master switch - false = it only meters, never switches anything off")
    public static boolean energySwitching = true;

    @Config.Comment("Energy desk: tariff, cents per kWh (peak 07-10 and 16-19 / off-peak)")
    @Config.RangeInt(min = 0, max = 1000)
    public static int peakCents = 30;
    @Config.RangeInt(min = 0, max = 1000)
    public static int offPeakCents = 12;

    @Config.Comment("Accessibility panel: the widest acceptable horizontal platform gap, blocks (0 = the platform must touch the track bed)")
    @Config.RangeInt(min = 0, max = 3)
    public static int maxGapBlocks = 0;

    @Config.Comment("Accessibility panel: platform step height window (platform top above the rail block), blocks")
    @Config.RangeDouble(min = 0, max = 2)
    public static double stepMin = 0.5;
    @Config.RangeDouble(min = 0, max = 2)
    public static double stepMax = 1.25;

    @Config.Comment("Accessibility panel: route search limit (cells) for the step-free route test")
    @Config.RangeInt(min = 1000, max = 200000)
    public static int routeCells = 30000;
}
