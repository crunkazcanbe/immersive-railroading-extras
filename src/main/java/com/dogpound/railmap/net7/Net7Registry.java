package com.dogpound.railmap.net7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.power7.P7Desk;
import com.dogpound.railmap.safety.SafetyBlock;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 7 G (#81 #82 #83 #85 #90, railway networks) registers itself - no shared proxy lists touched. Its screens are
 * the batch-6 device screen (ops6 PacketOps6 / GuiOps6Screen), so it needs no network channel of its own.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Net7Registry {
    private Net7Registry() {}

    public static final List<Block> BLOCKS = new ArrayList<>();

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> e) {
        BLOCKS.add(new SafetyBlock("fiber_patch_cabinet", TilePatchCabinet::new, null,
                "Fibre Network Patch Cabinet: 12 field fibres (RTUs, CCTV, radio masts) patched to 12 switch ports - wrong patching really cuts their comms",
                "12 V + 120/240 V. DOOR key, DISCOVER, then FIELD / EQUIP knobs + PATCH. LIGHT METER, CLEAN, AS-BUILT. Sneak-wrench a switch console, then wrench UPLINK"));
        BLOCKS.add(new P7Desk("network_switch_console", TileNetSwitch::new,
                "Network Switch Console: 24-port managed switch - VLANs, policers, port security, LACP / STP uplinks, running vs startup config",
                "Three blocks wide. 12 V + 120/240 V. CONFIG key = enable mode. Pull an uplink SFP with STP OFF and no LACP and watch the storm. WRITE MEM or lose it on RELOAD"));
        BLOCKS.add(new SafetyBlock("radio_spectrum_analyzer", TileSpectrum::new, null,
                "Radio Spectrum Analyzer: GSM-R band sweep of the real radio masts - noise floor, markers, co-channel interference, coverage map",
                "12 V + 120/240 V. PEAK / NEXT PEAK, SURVEY, COVERAGE. AUTH key + RETUNE moves the marked mast to another channel"));
        BLOCKS.add(new SafetyBlock("controller_changeover_panel", TileChangeover::new, null,
                "Redundant Controller Changeover Panel: two controller modules, hot standby or active-active, for an RTU, switch or radio mast",
                "12 V + 120/240 V. BIND RTU or wrench TARGET. TRAINING key + INJECT fails a module; MAINT key + FAILOVER TEST times the switch-over"));
        BLOCKS.add(new P7Desk("cyber_soc_console", TileSoc::new,
                "Cybersecurity Operations Console: incident queue from the audit log, the network gear and simulated attacks on real devices",
                "Three blocks wide. 12 V + 120/240 V. SOC key: ACK, ISOLATE, LOCK, REIMAGE, RESTORE. TRAINING key + DRILL starts an attack"));
        for (Block b : BLOCKS) e.getRegistry().register(b);
        reg(TilePatchCabinet.class, "fiber_patch_cabinet");
        reg(TileNetSwitch.class, "network_switch_console");
        reg(TileSpectrum.class, "radio_spectrum_analyzer");
        reg(TileChangeover.class, "controller_changeover_panel");
        reg(TileSoc.class, "cyber_soc_console");
    }

    private static void reg(Class<? extends TileEntity> c, String id) { GameRegistry.registerTileEntity(c, new ResourceLocation(RailMap.MODID, id)); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        for (Block b : BLOCKS) e.getRegistry().register(new ItemBlock(b).setRegistryName(b.getRegistryName()));
    }
}
