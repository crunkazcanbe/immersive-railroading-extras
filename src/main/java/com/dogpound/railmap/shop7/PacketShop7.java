package com.dogpound.railmap.shop7;

import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * Batch 7 F's own channel and its one packet (an NBT tag with an "op"), for the Vibration Analyzer (the machines'
 * screens ride on batch 6 E's PacketOps6.Screen): client -> server "vib" (measure / save / job / box), server ->
 * client "vibres" (the reading to show).
 */
public class PacketShop7 implements IMessage {
    public static SimpleNetworkWrapper NET;

    static void init() {
        if (NET != null) return;
        NET = NetworkRegistry.INSTANCE.newSimpleChannel("irextras_shop7");
        NET.registerMessage(Handler.class, PacketShop7.class, 0, Side.CLIENT);
        NET.registerMessage(Handler.class, PacketShop7.class, 1, Side.SERVER);
    }

    public NBTTagCompound tag = new NBTTagCompound();

    public PacketShop7() {}
    public PacketShop7(NBTTagCompound t) { tag = t; }

    @Override public void toBytes(ByteBuf buf) { ByteBufUtils.writeTag(buf, tag); }
    @Override public void fromBytes(ByteBuf buf) { tag = ByteBufUtils.readTag(buf); if (tag == null) tag = new NBTTagCompound(); }

    public static class Handler implements IMessageHandler<PacketShop7, IMessage> {
        @Override
        public IMessage onMessage(PacketShop7 m, MessageContext ctx) {
            if (ctx.side == Side.CLIENT) client(m);
            else { EntityPlayerMP p = ctx.getServerHandler().player; p.getServerWorld().addScheduledTask(() -> ItemVibAnalyzer.request(p, m.tag)); }
            return null;
        }

        @SideOnly(Side.CLIENT)
        private static void client(PacketShop7 m) { net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> com.dogpound.railmap.shop7.client.Shop7Client.receive(m.tag)); }
    }
}
