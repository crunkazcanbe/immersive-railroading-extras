package com.dogpound.railmap.program;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.safety.TilePanelElement;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * 12-10 overhaul clicks: right-click a Logic Controller = node editor; sneak + empty hand on a panel part = its
 * settings, on a touch screen = its layout editor; a node waiting for a world link takes the next block clicked; a click
 * on the wall behind a big touch screen's overhang works the touch button there.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class PlcEvents {
    private PlcEvents() {}

    /** client: a link was armed from the editor, the next click is the pick (the server does the work) */
    public static boolean clientArmed;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void click(PlayerInteractEvent.RightClickBlock e) {
        if (e.getHand() != EnumHand.MAIN_HAND) return;
        World w = e.getWorld();
        EntityPlayer p = e.getEntityPlayer();
        BlockPos pos = e.getPos();
        // 1. a waiting world link
        if (w.isRemote ? clientArmed : PacketPlc.ARMED.containsKey(p.getUniqueID())) {
            cancel(e);
            if (w.isRemote) { clientArmed = false; return; }
            long[] a = PacketPlc.ARMED.remove(p.getUniqueID());
            BlockPos cp = BlockPos.fromLong(a[0]);
            TileEntity ct = w.isBlockLoaded(cp) ? w.getTileEntity(cp) : null;
            if (!(ct instanceof TileLogicController c)) return;
            Graph.Node n = c.graph.node((int) a[1]);
            if (n == null) return;
            String extra = "";
            if (a[2] == 2) n.pos2 = pos.toLong();
            else {
                BlockPos at = pos;
                TileEntity t = w.getTileEntity(pos);
                if (t instanceof com.dogpound.railmap.big.TileBigPart bp && bp.master() != null) { at = bp.master(); t = w.getTileEntity(at); }   // a full-size machine: its master
                n.pos = at.toLong();
                if ((n.type == Graph.Type.CONTROL || n.type == Graph.Type.OUT_PRESS || n.type == Graph.Type.OUT_SET) && t instanceof IControlled m) {
                    Panel.C k = IControlled.aimed(m, p);
                    if (k == null && !m.layout().all.cs.isEmpty()) k = m.layout().all.cs.get(0);
                    if (k != null) { n.text = k.id; extra = " control '" + k.id + "'" + (k.label.isEmpty() ? "" : " (" + k.label.replace("|", " ") + ")"); }
                } else if (n.type == Graph.Type.MACHINE && t != null) {
                    java.util.Map<String, Object> tel = com.dogpound.railmap.api.Telemetry.read(t);
                    if (tel != null && !tel.isEmpty()) {
                        if (n.text.isEmpty() || !tel.containsKey(n.text)) n.text = tel.containsKey("running") ? "running" : tel.containsKey("kw") ? "kw" : tel.keySet().iterator().next();
                        StringBuilder b = new StringBuilder();
                        for (String k : tel.keySet()) if (tel.get(k) instanceof Number || tel.get(k) instanceof Boolean) b.append(b.length() == 0 ? "" : ", ").append(k);
                        p.sendMessage(new TextComponentString("§7Readings there: §f" + b));
                        extra = " reading '" + n.text + "'";
                    }
                }
            }
            c.controlsChanged();
            p.sendStatusMessage(new TextComponentString("§aNode #" + n.id + " " + n.type.label + " -> " + w.getBlockState(pos).getBlock().getLocalizedName() + extra), true);
            NBTTagCompound d = new NBTTagCompound();
            d.setInteger("kind", 0);
            d.setTag("graph", c.graph.write(true));
            RailMap.NETWORK.sendTo(PacketPlc.of(PacketPlc.OPEN, cp, d), (EntityPlayerMP) p);
            return;
        }
        TileEntity t = w.getTileEntity(pos);
        boolean empty = p.getHeldItemMainhand().isEmpty();
        // 2. the editors
        if (t instanceof TileLogicController c && !p.isSneaking() && IControlled.aimed(c, p) == null) {
            cancel(e);
            if (w.isRemote) RailMap.proxy.openPlcGui(0, pos);
            return;
        }
        if (p.isSneaking() && empty && (t instanceof TilePanelElement || t instanceof TileTouchScreen)) {
            cancel(e);
            if (w.isRemote) RailMap.proxy.openPlcGui(t instanceof TilePanelElement ? 1 : 2, pos);
            return;
        }
        // 3. the overhang of a big touch screen (the ray hit the wall behind it)
        if (!(t instanceof IControlled) && !p.isSneaking()) {
            for (BlockPos q : BlockPos.getAllInBox(pos.add(-4, -3, -4), pos.add(4, 3, 4))) {
                TileEntity s = w.isBlockLoaded(q) ? w.getTileEntity(q) : null;
                if (!(s instanceof TileTouchScreen ts) || ts.sw * ts.sh == 1) continue;
                Panel.C k = IControlled.aimed(ts, p);
                if (k == null || !k.clickable()) continue;
                cancel(e);
                if (!w.isRemote) { String r = IControlled.operate(ts, k.id, p); if (r != null && !r.isEmpty()) p.sendStatusMessage(new TextComponentString(r), true); }
                return;
            }
        }
    }

    private static void cancel(PlayerInteractEvent.RightClickBlock e) { e.setCanceled(true); e.setCancellationResult(EnumActionResult.SUCCESS); }
}
