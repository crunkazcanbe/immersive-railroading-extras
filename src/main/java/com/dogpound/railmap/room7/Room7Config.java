package com.dogpound.railmap.room7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 B (#11 #12 #14 #15 #18 #20) - config/irextras_room7.cfg: the control room. Safe for old worlds: nothing here
 * acts on a train until a player presses something on one of the new desks (no territories, no policy, no holds exist
 * until they are made).
 */
@Config(modid = RailMap.MODID, name = "irextras_room7", category = "room7")
public final class Room7Config {
    private Room7Config() {}

    @Config.Comment("Territories enforce permissions: only the signed-on dispatcher (and players they permit) may regulate trains, apply plans or acknowledge alarms inside a staffed territory. Ops (level 2) can always override, and it is logged")
    public static boolean territoryPermissions = true;

    @Config.Comment("Raise an alarm when a territory that needs staff has driverless trains running in it and nobody is signed on")
    public static boolean unstaffedAlarm = true;

    @Config.Comment("Minutes a shift handover may wait for the incoming dispatcher's acknowledgement before it alarms")
    @Config.RangeInt(min = 1, max = 120)
    public static int handoverAlarmMin = 5;

    @Config.Comment("Shortest dwell (seconds) the regulator / recovery plan may cut a stop down to")
    @Config.RangeInt(min = 5, max = 60)
    public static int minDwellS = 10;

    @Config.Comment("Traffic priority: how far (metres along its route) a higher-priority train may be from a station for a lower-priority one to be held there for it")
    @Config.RangeInt(min = 100, max = 3000)
    public static int conflictRangeM = 600;

    @Config.Comment("Traffic priority: longest hold (seconds) for an overtake before the lower-priority train is let go anyway (stops deadlocks on single-platform stations)")
    @Config.RangeInt(min = 20, max = 600)
    public static int maxOvertakeHoldS = 90;

    @Config.Comment("Timetable recovery: shortest connection (seconds) a passenger needs between two trains at an interchange")
    @Config.RangeInt(min = 10, max = 300)
    public static int connectS = 40;

    @Config.Comment("Timetable recovery: minutes a blocked stretch (wreck / failure / incident hold) is assumed to stay shut when forecasting")
    @Config.RangeInt(min = 1, max = 120)
    public static int blockClearMin = 12;

    @Config.Comment("Timetable recovery: a train later than this (seconds) is a short-turn candidate")
    @Config.RangeInt(min = 60, max = 3600)
    public static int shortTurnS = 480;

    @Config.Comment("A train is 'late' on the operations wall / handover report beyond this many seconds")
    @Config.RangeInt(min = 10, max = 600)
    public static int lateS = 60;
}
