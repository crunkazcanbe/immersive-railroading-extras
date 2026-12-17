package com.dogpound.railmap.ussigns;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.network.PacketSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** Sneak + mouse wheel while looking at a US sign flips its face through the block's category. */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class UsSignScroll {
    private UsSignScroll() {}

    @SubscribeEvent
    public static void wheel(MouseEvent e) {
        if (e.getDwheel() == 0) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.player == null || mc.currentScreen != null || !mc.player.isSneaking()) return;
        RayTraceResult hit = mc.objectMouseOver;
        if (hit == null || hit.typeOfHit != RayTraceResult.Type.BLOCK || !(mc.world.getTileEntity(hit.getBlockPos()) instanceof TileUsSign te)) return;
        String next = te.nextFaceLabel(e.getDwheel() < 0);
        te.settings().put("face", next);   // show it straight away; the server's copy follows
        RailMap.NETWORK.sendToServer(PacketSettings.set(hit.getBlockPos(), "face", next));
        mc.player.sendStatusMessage(new TextComponentString("§e" + next), true);
        e.setCanceled(true);
    }
}
