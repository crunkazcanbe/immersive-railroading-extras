package com.dogpound.railmap.ussigns;

import io.netty.buffer.ByteBuf;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** server -> client: speak a radio transmission in the listener's own radio (the American "lj" voice library) */
public class PacketRadio implements IMessage {
    String text = "";

    public PacketRadio() {}
    PacketRadio(String text) { this.text = text; }

    @Override public void toBytes(ByteBuf b) { ByteBufUtils.writeUTF8String(b, text); }
    @Override public void fromBytes(ByteBuf b) { text = ByteBufUtils.readUTF8String(b); }

    public static class Handler implements IMessageHandler<PacketRadio, IMessage> {
        @Override
        public IMessage onMessage(PacketRadio m, MessageContext ctx) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
            mc.addScheduledTask(() -> {
                if (mc.player == null) return;
                mc.player.playSound(com.dogpound.railmap.sound.PackSounds.ev("cab.radio"), 0.6f, 1f);   // the squelch first
                com.dogpound.railmap.sound.client.Voice.speak(mc.player.getPosition(), m.text, 450, 1f, "lj", 9999);
            });
            return null;
        }
    }
}
