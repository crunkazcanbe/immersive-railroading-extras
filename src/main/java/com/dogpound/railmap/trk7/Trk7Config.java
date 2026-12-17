package com.dogpound.railmap.trk7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 K - config/irextras_trk7.cfg: ballast regulator, rail renewal train, bridge inspection winch, controlled
 * restart panel, blackout and recovery scenario generator. Safe for old worlds: nothing here touches a world until one
 * of these machines is placed and worked, and each harsh effect has a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_trk7", category = "trk7")
public final class Trk7Config {
    private Trk7Config() {}

    @Config.Comment("Ballast regulator: the shoulder ploughs place real gravel blocks into empty shoulders beside the track (and the brush picks heaped stone up)")
    public static boolean regulatorPlacesBlocks = true;

    @Config.Comment("Ballast regulator: how much one pass cleans the ballast and steadies the line (1 = normal)")
    @Config.RangeDouble(min = 0, max = 5)
    public static double regulatorEffect = 1.0;

    @Config.Comment("Rail renewal train: new rails (irRail) used per metre of track renewed")
    @Config.RangeDouble(min = 0.05, max = 4)
    public static double railsPerM = 0.3;

    @Config.Comment("Rail renewal train: new sleepers (irTie) used per metre of track renewed")
    @Config.RangeDouble(min = 0.05, max = 4)
    public static double tiesPerM = 0.6;

    @Config.Comment("Rail renewal train: renewed track is left unconsolidated (top geometry at the alert limit) until it is tamped, so a TSR applies")
    public static boolean renewNeedsTamping = true;

    @Config.Comment("Bridge inspection winch: per cent of the span the platform must see from under the deck for the inspection to count as the structure's examination")
    @Config.RangeInt(min = 10, max = 100)
    public static int inspectCoverPct = 80;

    @Config.Comment("Controlled restart panel: while a restart is in progress every signal in its region is held at STOP until service is authorised")
    public static boolean restartHoldsSignals = true;

    @Config.Comment("Blackout scenario generator: allow it to inject faults at all")
    public static boolean scenarioAllowed = true;

    @Config.Comment("Blackout scenario generator: a FAILED TRANSFORMER really burns out the transformer (screwdriver repair). Off = that fault is never picked")
    public static boolean scenarioBurnsTransformer = true;

    @Config.Comment("Blackout scenario generator: minutes the operator has before the exercise is graded")
    @Config.RangeInt(min = 3, max = 120)
    public static int scenarioMinutes = 20;
}
