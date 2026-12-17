package com.dogpound.railmap.sig7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 C signalling test gear (config/irextras_sig7.cfg). Nothing changes in an old world until these blocks are
 * placed, linked and switched in.
 */
@Config(modid = RailMap.MODID, name = "irextras_sig7", category = "sig7")
public final class Sig7Config {
    private Sig7Config() {}

    @Config.Comment("The gear may hold real signals at STOP: proving rack HOLD REAR, relay room supply lost / faulty contacts, an uncommissioned junction, a route under time release. Off = they only alarm")
    public static boolean holds = true;
    @Config.Comment("An ISSUED braking curve (Braking Curve Calculator) sets train protection's deceleration for trains it covers. Off = protection keeps its own fixed curve")
    public static boolean curveFeedsProtection = true;
    @Config.Comment("Route release cabinets release the switches behind a train section by section as it clears them (when their SECTIONAL switch is ON)")
    public static boolean sectionalRelease = true;
}
