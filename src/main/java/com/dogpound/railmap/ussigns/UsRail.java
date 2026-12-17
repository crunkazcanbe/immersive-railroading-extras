package com.dogpound.railmap.ussigns;

import com.dogpound.railmap.RailMap;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.relauncher.Side;

import java.util.ArrayList;
import java.util.List;

/** US railroad signs + devices (12-06): the five sign posts, the derail, the signal-call radio; CommonProxy registers them. */
public final class UsRail {
    private UsRail() {}
    private static SimpleNetworkWrapper net;

    public static List<Block> create() {
        List<Block> l = new ArrayList<>();
        for (UsSign.Cat c : UsSign.Cat.values()) l.add(new BlockUsSign(c));
        l.add(new BlockDerail());
        l.add(new BlockSignalRadio());
        return l;
    }

    public static void registerTiles() {
        GameRegistry.registerTileEntity(TileUsSign.class, new ResourceLocation(RailMap.MODID, "us_sign"));
        GameRegistry.registerTileEntity(TileDerail.class, new ResourceLocation(RailMap.MODID, "derail_device"));
        GameRegistry.registerTileEntity(TileSignalRadio.class, new ResourceLocation(RailMap.MODID, "signal_radio"));
        if (net == null) {
            net = NetworkRegistry.INSTANCE.newSimpleChannel("irextras_usrail");
            net.registerMessage(PacketRadio.Handler.class, PacketRadio.class, 0, Side.CLIENT);
        }
    }

    /**
     * Key up the radio: the transmission goes to every player within range as chat (and, spoken, through their own
     * radio in the American voice). chat = the text shown, spoken = what the voice says (numbers as words etc.).
     */
    public static void radio(World world, BlockPos from, String chat, String spoken, double range, TextFormatting colour, boolean voice) {
        TextComponentString msg = new TextComponentString("[RADIO] " + chat);
        msg.getStyle().setColor(colour);
        for (EntityPlayer p : world.playerEntities) {
            if (p.getDistanceSq(from) > range * range) continue;
            p.sendMessage(msg);
            if (voice && net != null && p instanceof EntityPlayerMP mp) net.sendTo(new PacketRadio(spoken), mp);
        }
    }

    /** voice only (the caller already sent the chat line) */
    public static void speak(World world, BlockPos from, String spoken, double range) {
        if (net == null) return;
        for (EntityPlayer p : world.playerEntities)
            if (p.getDistanceSq(from) <= range * range && p instanceof EntityPlayerMP mp) net.sendTo(new PacketRadio(spoken), mp);
    }

    /** "52.3" -> "fifty two point three"-ready text: the voice reads digits, so split decimals into "point" */
    public static String speakable(String s) {
        return s.replaceAll("(\\d)\\.(\\d)", "$1 point $2").replace("-", " ");
    }
}
