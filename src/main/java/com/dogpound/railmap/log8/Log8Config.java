package com.dogpound.railmap.log8;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 8 E (factory logistics) - config/irextras_log8.cfg: overhead bridge crane, AS/RS high-bay warehouse, factory AGV
 * fleet, paint shop + curing oven. Safe for old worlds: nothing happens until one of these is placed. The harsh bits
 * (a crane dropping its load on a power loss, paint fumes hurting players, overbake discolouring) each have a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_log8", category = "log8")
public final class Log8Config {
    private Log8Config() {}

    // ---- #17 overhead bridge crane
    @Config.Comment("Bridge crane: rated load (safe working load), tonnes")
    @Config.RangeDouble(min = 1, max = 200)
    public static double craneSwl = 20;

    @Config.Comment("Bridge crane: fast speeds, blocks per second (bridge, trolley, hoist). The slow step of the joysticks is a quarter")
    @Config.RangeDouble(min = 0.2, max = 6)
    public static double bridgeSpeed = 1.6;
    @Config.RangeDouble(min = 0.2, max = 6)
    public static double trolleySpeed = 1.2;
    @Config.RangeDouble(min = 0.1, max = 4)
    public static double hoistSpeed = 0.8;

    @Config.Comment("Bridge crane: radio range of the belly-box remote, blocks (out of range = the crane stops)")
    @Config.RangeInt(min = 8, max = 256)
    public static int remoteRange = 64;

    @Config.Comment("Bridge crane: the hook may lift whole blocks (and tile entities, with their contents) - false = items only")
    public static boolean liftBlocks = true;

    @Config.Comment("Bridge crane: blocks it may never lift (registry names)")
    public static String[] neverLift = {"minecraft:bedrock", "minecraft:end_portal_frame", "minecraft:barrier", "minecraft:command_block", "minecraft:structure_block"};

    // ---- #18 AS/RS
    @Config.Comment("AS/RS: stacker crane travel speed (blocks/s) and hoist speed (blocks/s)")
    @Config.RangeDouble(min = 0.5, max = 10)
    public static double stackerTravel = 4.0;
    @Config.RangeDouble(min = 0.2, max = 6)
    public static double stackerHoist = 1.5;

    @Config.Comment("AS/RS: longest aisle, blocks")
    @Config.RangeInt(min = 4, max = 96)
    public static int aisleMax = 48;

    @Config.Comment("AS/RS: highest rack, bays (blocks)")
    @Config.RangeInt(min = 2, max = 32)
    public static int rackMax = 16;

    @Config.Comment("AS/RS: a player walking into the aisle stops the stacker crane (light curtain + aisle door interlock)")
    public static boolean aisleInterlock = true;

    // ---- #19 factory AGVs
    @Config.Comment("Factory AGVs: number in the fleet")
    @Config.RangeInt(min = 1, max = 6)
    public static int fagvCount = 3;

    @Config.Comment("Factory AGVs: speed at NORM, blocks per second")
    @Config.RangeDouble(min = 0.3, max = 6)
    public static double fagvSpeed = 1.8;

    @Config.Comment("Factory AGVs: how far a hatch or a route waypoint may be from the desk, blocks")
    @Config.RangeInt(min = 16, max = 256)
    public static int fagvReach = 80;

    @Config.Comment("Factory AGVs: most items one AGV carries (one tote)")
    @Config.RangeInt(min = 1, max = 64)
    public static int fagvLoad = 64;

    // ---- #20 paint shop
    @Config.Comment("Paint booth: litres of pigment one dye item gives")
    @Config.RangeDouble(min = 0.05, max = 10)
    public static double litresPerDye = 0.5;

    @Config.Comment("Paint booth: litres of paint for one rolling stock vehicle (a part takes 0.05 L per 20 um)")
    @Config.RangeDouble(min = 0, max = 50)
    public static double litresPerCar = 4;

    @Config.Comment("Paint booth: a player standing in the booth while it sprays with the extract fan off gets nausea (solvent)")
    public static boolean fumesHurt = true;

    @Config.Comment("Curing oven: a part left far too long or too hot yellows (overbake)")
    public static boolean overbake = true;

    @Config.Comment("Curing oven: seconds a part must spend at (or above) its cure temperature (a real 20-minute bake, sped up)")
    @Config.RangeInt(min = 2, max = 600)
    public static int cureSeconds = 30;
}
