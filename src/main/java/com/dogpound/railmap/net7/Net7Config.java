package com.dogpound.railmap.net7;

import com.dogpound.railmap.RailMap;
import net.minecraftforge.common.config.Config;

/**
 * Batch 7 G - config/irextras_net7.cfg: fibre patch cabinet, network switch console, radio spectrum analyzer,
 * redundant controller changeover panel, cybersecurity operations console. Safe for old worlds: nothing touches field
 * gear until one of these is placed and set up, the patch cabinet's first discovery patches everything correctly, and
 * the automatic frequency plan gives neighbouring masts different channels. The harsh parts each have a switch.
 */
@Config(modid = RailMap.MODID, name = "irextras_net7", category = "net7")
public final class Net7Config {
    private Net7Config() {}

    @Config.Comment("Patch cabinet: how far (blocks) DISCOVER looks for Field RTUs, CCTV cameras and radio masts to put on its field ports")
    @Config.RangeInt(min = 8, max = 256)
    public static int patchRadius = 96;

    @Config.Comment("Patch cabinet: chance (per cent) that re-seating a patch cord without CLEANing the connector leaves it dirty (high loss, link down)")
    @Config.RangeInt(min = 0, max = 100)
    public static int dirtyPct = 30;

    @Config.Comment("Radio: masts on the same GSM-R channel interfere - a train whose best mast's C/I is under 9 dB loses its radio link")
    public static boolean coChannel = true;

    @Config.Comment("Switch console: seconds classic STP takes to reconverge after the root uplink fails (RSTP takes 2)")
    @Config.RangeInt(min = 2, max = 60)
    public static int stpSeconds = 30;

    @Config.Comment("SOC console: simulated attacks also happen on their own (not only from the DRILL button)")
    public static boolean cyberAttacks = false;

    @Config.Comment("SOC console: minutes between self-started simulated attacks when cyberAttacks is on")
    @Config.RangeInt(min = 5, max = 1440)
    public static int attackMinutes = 90;

    @Config.Comment("SOC console: seconds a compromised device may stay connected before the attacker does damage (RTU controller wiped / camera hijacked)")
    @Config.RangeInt(min = 30, max = 3600)
    public static int graceSeconds = 180;

    @Config.Comment("SOC console: a compromised device that is not isolated in time is really disabled (false = alarm only)")
    public static boolean attacksDamage = true;
}
