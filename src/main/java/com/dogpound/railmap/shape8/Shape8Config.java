package com.dogpound.railmap.shape8;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 8 B - config/irextras_shape8.cfg: cold rolling + galvanizing line, foundry, forging press + drop hammer, CNC
 * machining center. Safe for old worlds: nothing here touches a world until one of these is placed. The harsh effects
 * (strip breaks, furnace run-outs, broken tools, cracked dies) each have a switch; none of them damages blocks.
 */
@Config(modid = RailMap.MODID, name = "irextras_shape8", category = "shape8")
public final class Shape8Config {
    private Shape8Config() {}

    @Config.Comment("Cold line: time compression of the strip (1 = real line speed; 4 = a sheet every ~20 s at 120 m/min)")
    @Config.RangeDouble(min = 1, max = 30)
    public static double lineSpeedup = 4;

    @Config.Comment("Cold line: the strip can break (thin gauge + high tension + hot rolls, or a stand overload) and must be re-threaded")
    public static boolean stripBreaks = true;

    @Config.Comment("Foundry: time compression of melting, cooling and the induction furnace (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double foundrySpeedup = 10;

    @Config.Comment("Foundry: a worn-out induction furnace lining can run out (the heat is lost, a fire alarm; no blocks are harmed)")
    public static boolean runOuts = true;

    @Config.Comment("Forge: time compression of the billet heater and the hydraulic pumps (1 = real time)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double forgeSpeedup = 8;

    @Config.Comment("Forge: cold dies crack under the hammer and forgings worked too cold crack")
    public static boolean dieCracks = true;

    @Config.Comment("CNC: time compression of the cutting (1 = real cycle times)")
    @Config.RangeDouble(min = 1, max = 60)
    public static double cncSpeedup = 10;

    @Config.Comment("CNC: a spindle overload past 140 % breaks the tool insert (and scraps the part); a wrong tool for the operation crashes")
    public static boolean toolBreakage = true;
}
