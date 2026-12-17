package com.dogpound.railmap.dcs7;

import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * Batch 7 E's one packet, both ways, an NBT tag with an "op":
 * client -> server: poll / act (a screen page or button; "pend" = the teach pendant in the player's hand);
 * server -> client: open / screen.
 */
public class PacketDcs7 implements IMessage {
    public NBTTagCompound tag = new NBTTagCompound();

    public PacketDcs7() {}
    public PacketDcs7(NBTTagCompound t) { tag = t; }

    public static PacketDcs7 of(String op) { NBTTagCompound t = new NBTTagCompound(); t.setString("op", op); return new PacketDcs7(t); }
    public PacketDcs7 pos(BlockPos p) { tag.setLong("pos", p.toLong()); return this; }
    public PacketDcs7 str(String k, String v) { tag.setString(k, v); return this; }
    public PacketDcs7 num(String k, int v) { tag.setInteger(k, v); return this; }
    public PacketDcs7 data(NBTTagCompound d) { tag.setTag("d", d); return this; }

    @Override public void toBytes(ByteBuf buf) { ByteBufUtils.writeTag(buf, tag); }
    @Override public void fromBytes(ByteBuf buf) { tag = ByteBufUtils.readTag(buf); if (tag == null) tag = new NBTTagCompound(); }

    public static class Handler implements IMessageHandler<PacketDcs7, IMessage> {
        @Override
        public IMessage onMessage(PacketDcs7 m, MessageContext ctx) {
            if (ctx.side == Side.CLIENT) client(m);
            else { EntityPlayerMP p = ctx.getServerHandler().player; p.getServerWorld().addScheduledTask(() -> server(p, m.tag)); }
            return null;
        }

        @SideOnly(Side.CLIENT)
        private static void client(PacketDcs7 m) { net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> com.dogpound.railmap.dcs7.client.Dcs7Client.receive(m.tag)); }
    }

    /** a device whose screen is a paged GUI */
    public interface Screen {
        NBTTagCompound screen(EntityPlayer p, int page);
        /** a screen button: the message to show (null = none) */
        String screenAction(EntityPlayer p, int page, String action);
    }

    static void server(EntityPlayerMP p, NBTTagCompound t) {
        String op = t.getString("op");
        if (!op.equals("poll") && !op.equals("act")) return;
        int page = t.getInteger("page");
        Screen s;
        BlockPos pos = BlockPos.fromLong(t.getLong("pos"));
        if (t.getBoolean("pend")) s = ItemTeachPendant.screenFor(p);
        else {
            if (p.getDistanceSq(pos) > 16 * 16 || !p.world.isBlockLoaded(pos)) return;
            TileEntity te = p.world.getTileEntity(pos);
            s = te instanceof Screen x ? x : null;
        }
        if (s == null) return;
        if (op.equals("act")) {
            String r = s.screenAction(p, page, t.getString("a"));
            if (r != null && !r.isEmpty()) p.sendStatusMessage(new TextComponentString(r), true);
        }
        PacketDcs7 back = of("screen").pos(pos).data(s.screen(p, page));
        if (t.getBoolean("pend")) back.tag.setBoolean("pend", true);
        Dcs7Net.NET.sendTo(back, p);
    }

    /** server: open a device screen for this player */
    public static void open(EntityPlayer p, TileEntity te, int page) {
        if (p instanceof EntityPlayerMP mp && te instanceof Screen s) Dcs7Net.NET.sendTo(of("open").pos(te.getPos()).data(s.screen(p, page)), mp);
    }

    /** server: open the teach pendant screen (pos = its cell) */
    static void openPendant(EntityPlayerMP p, BlockPos cell, Screen s) {
        PacketDcs7 m = of("open").pos(cell).data(s.screen(p, 0));
        m.tag.setBoolean("pend", true);
        Dcs7Net.NET.sendTo(m, p);
    }
}
