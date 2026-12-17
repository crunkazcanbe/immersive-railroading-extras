package com.dogpound.railmap.log8;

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
 * Batch 8 E's own channel ("irextras_log8", no shared packet ids) and its one packet, an NBT tag with an "op":
 * client -> server "joy" (the crane remote's joysticks + buttons, sent every 2 ticks while its face is open);
 * server -> client "crane" (the remote's display).
 */
public class PacketLog8 implements IMessage {
    public static SimpleNetworkWrapper NET;
    public NBTTagCompound tag = new NBTTagCompound();

    public PacketLog8() {}
    public PacketLog8(NBTTagCompound t) { tag = t; }

    static void init() {
        if (NET != null) return;
        NET = NetworkRegistry.INSTANCE.newSimpleChannel("irextras_log8");
        NET.registerMessage(Handler.class, PacketLog8.class, 0, Side.CLIENT);
        NET.registerMessage(Handler.class, PacketLog8.class, 1, Side.SERVER);
    }

    @Override public void toBytes(ByteBuf buf) { ByteBufUtils.writeTag(buf, tag); }
    @Override public void fromBytes(ByteBuf buf) { tag = ByteBufUtils.readTag(buf); if (tag == null) tag = new NBTTagCompound(); }

    public static class Handler implements IMessageHandler<PacketLog8, IMessage> {
        @Override
        public IMessage onMessage(PacketLog8 m, MessageContext ctx) {
            if (ctx.side == Side.CLIENT) client(m);
            else { EntityPlayerMP p = ctx.getServerHandler().player; p.getServerWorld().addScheduledTask(() -> ItemCraneRemote.server(p, m.tag)); }
            return null;
        }

        @SideOnly(Side.CLIENT)
        private static void client(PacketLog8 m) { net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> com.dogpound.railmap.log8.client.GuiCraneRemote.receive(m.tag)); }
    }
}
