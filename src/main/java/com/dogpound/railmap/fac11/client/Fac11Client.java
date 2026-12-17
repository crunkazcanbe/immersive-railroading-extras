package com.dogpound.railmap.fac11.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.dcs7.Dcs7Net;
import com.dogpound.railmap.dcs7.PacketDcs7;
import com.dogpound.railmap.fac11.Fac11Registry;
import com.dogpound.railmap.fac11.TileTwinWall;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.Vec3d;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** factory systems client: item models, the twin wall renderer and its right-click picking */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Fac11Client {
    private Fac11Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Fac11Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        ClientRegistry.bindTileEntitySpecialRenderer(TileTwinWall.class, new TwinWallRenderer());
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void click(PlayerInteractEvent.RightClickBlock e) { if (e.getWorld().isRemote && pick(e.getEntityPlayer())) e.setCanceled(true); }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void clickAir(PlayerInteractEvent.RightClickEmpty e) { if (e.getWorld().isRemote) pick(e.getEntityPlayer()); }

    /** a right-click looking at a twin wall: pick the machine nearest the look ray (true = handled) */
    static boolean pick(EntityPlayer p) {
        if (p != Minecraft.getMinecraft().player || p.isSneaking()) return false;
        Vec3d eye = p.getPositionEyes(1), look = p.getLook(1);
        TileTwinWall best = null; long bestP = 0; double bd = Double.MAX_VALUE;
        boolean onScreen = false; TileTwinWall screen = null;
        for (TileEntity t : p.world.loadedTileEntityList) {
            if (!(t instanceof TileTwinWall w) || t.getPos().distanceSq(p.getPosition()) > 14 * 14 || !w.lit()) continue;
            double[] m = TwinWallRenderer.matrix(w);
            int[] sz = w.size();
            // is the ray on the screen rectangle (the front plane)?
            net.minecraft.util.EnumFacing f = w.controlFacing(), r = f.rotateYCCW();
            Vec3d c = new Vec3d(t.getPos()).add(0.5 + f.getXOffset() * TwinWallRenderer.FACE, 0.5, 0.5 + f.getZOffset() * TwinWallRenderer.FACE);
            Vec3d n = new Vec3d(f.getXOffset(), 0, f.getZOffset());
            double den = look.dotProduct(n);
            if (den >= -1e-6) continue;
            double tt = c.subtract(eye).dotProduct(n) / den;
            if (tt < 0 || tt > 14) continue;
            Vec3d hit = eye.add(look.scale(tt)).subtract(c);
            double u = hit.x * r.getXOffset() + hit.z * r.getZOffset(), v = hit.y;
            if (u < -0.5 || u > sz[0] - 0.5 || v < TwinWallRenderer.V0 || v > TwinWallRenderer.V0 + sz[1]) continue;
            onScreen = true; screen = w;
            net.minecraft.util.math.BlockPos cp = w.centrePos();
            for (int i = 0; i < w.twin.tagCount(); i++) {
                NBTTagCompound o = w.twin.getCompoundTagAt(i);
                int[] b = o.getIntArray("b");
                double hx = (b[0] + b[3] + 1) / 2.0 - cp.getX(), hz = (b[2] + b[5] + 1) / 2.0 - cp.getZ();
                for (double hy : new double[]{Math.min(22, b[4] + 1 - cp.getY()) + 2.5, (b[1] + b[4] + 1) / 2.0 - cp.getY()}) {
                    Vec3d q = TwinWallRenderer.apply(m, hx, hy, hz).add(new Vec3d(t.getPos()));
                    Vec3d d = q.subtract(eye);
                    double along = d.dotProduct(look);
                    if (along <= 0) continue;
                    double dist = d.subtract(look.scale(along)).length();
                    if (dist < bd) { bd = dist; best = w; bestP = o.getLong("p"); }
                }
            }
        }
        if (!onScreen) return false;
        if (best != null && bd < 0.3) {
            PacketDcs7 msg = PacketDcs7.of("act").pos(best.getPos()).num("page", 1).str("a", "pick:" + bestP);
            if (Dcs7Net.NET != null) Dcs7Net.NET.sendToServer(msg);
        } else if (Dcs7Net.NET != null) Dcs7Net.NET.sendToServer(PacketDcs7.of("act").pos(screen.getPos()).num("page", 0).str("a", "screen"));
        return true;
    }
}
