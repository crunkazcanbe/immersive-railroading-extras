package com.dogpound.railmap.program;

import com.dogpound.railmap.RailMap;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 12-10 overhaul traffic. Client -> server: SAVE_GRAPH (a Logic Controller's new program), LINK (arm "click a block in
 * the world" for one node's position), PART (panel part settings), SCREEN (touch screen layout).
 * Server -> client: OPEN (re-open an editor after a world link).
 */
public class PacketPlc implements IMessage {
    public static final byte SAVE_GRAPH = 0, LINK = 1, PART = 2, SCREEN = 3, OPEN = 4;

    public byte op;
    public NBTTagCompound data = new NBTTagCompound();

    public PacketPlc() {}

    public static PacketPlc of(byte op, BlockPos pos, NBTTagCompound data) {
        PacketPlc p = new PacketPlc();
        p.op = op;
        p.data = data == null ? new NBTTagCompound() : data;
        p.data.setLong("pos", pos.toLong());
        return p;
    }

    @Override public void toBytes(ByteBuf buf) { buf.writeByte(op); ByteBufUtils.writeTag(buf, data); }
    @Override public void fromBytes(ByteBuf buf) { op = buf.readByte(); data = ByteBufUtils.readTag(buf); }

    /** client: the program the server sent with OPEN (newer than the tile until its update packet lands) */
    public static NBTTagCompound clientGraph;
    public static long clientGraphPos;

    /** server: players with a node waiting for "click the block in the world": {controller pos, node id, 1 or 2} */
    public static final Map<UUID, long[]> ARMED = new HashMap<>();

    public static class Handler implements IMessageHandler<PacketPlc, IMessage> {
        @Override
        public IMessage onMessage(PacketPlc msg, MessageContext ctx) {
            BlockPos pos = BlockPos.fromLong(msg.data.getLong("pos"));
            if (ctx.side.isClient()) {
                if (msg.op == OPEN && msg.data.hasKey("graph")) { clientGraph = msg.data.getCompoundTag("graph"); clientGraphPos = pos.toLong(); }
                if (msg.op == OPEN) net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> RailMap.proxy.openPlcGui(msg.data.getInteger("kind"), pos));
                return null;
            }
            EntityPlayerMP pl = ctx.getServerHandler().player;
            pl.getServerWorld().addScheduledTask(() -> {
                if (!pl.world.isBlockLoaded(pos) || pl.getDistanceSq(pos) > 12 * 12) return;
                TileEntity t = pl.world.getTileEntity(pos);
                switch (msg.op) {
                    case SAVE_GRAPH:
                        if (t instanceof TileLogicController c) {
                            Graph g = Graph.read(msg.data.getCompoundTag("graph"));
                            c.setGraph(g);
                            com.dogpound.railmap.api.Audit.log(pl.world, com.dogpound.railmap.api.Audit.Src.PROGRAM, pl.getName(), pos, "logic controller", "program saved", "", g.nodes.size() + " nodes", "ok");
                            pl.sendStatusMessage(new TextComponentString("§aLogic Controller: program saved (" + g.nodes.size() + " nodes, " + g.links.size() + " wires)"), true);
                        }
                        break;
                    case LINK:
                        if (t instanceof TileLogicController) {
                            ARMED.put(pl.getUniqueID(), new long[]{pos.toLong(), msg.data.getInteger("node"), msg.data.getInteger("which")});
                            pl.sendStatusMessage(new TextComponentString("§bNow right-click the block (or the exact button / lamp on a machine) this node should use"), true);
                        }
                        break;
                    case PART:
                        if (t instanceof com.dogpound.railmap.safety.TilePanelElement e) pl.sendStatusMessage(new TextComponentString(e.applySettings(msg.data)), true);
                        break;
                    case SCREEN:
                        if (t instanceof TileTouchScreen s) { s.applyConfig(msg.data.getCompoundTag("cfg")); pl.sendStatusMessage(new TextComponentString("§aTouch screen saved"), true); }
                        break;
                    default:
                }
            });
            return null;
        }
    }
}
