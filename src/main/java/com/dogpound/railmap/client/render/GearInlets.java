package com.dogpound.railmap.client.render;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.grid.BlockGrid;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.infra.MainsGear;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/**
 * 12-11 her review ("I see the wire end before touching the machine ... make a dedicated port and make it touch"): where
 * a Power Cable runs into a single-block device that takes its mains from it, the device gets its mains inlet on that
 * face - a grey terminal enclosure with a voltage band, bolted on the device's real body (read from its model) - and the
 * cable goes the last few px in flexible conduit into the brass gland on it. Power cables have no tile entity, so one
 * pass over the loaded devices within 40 blocks draws them all.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class GearInlets {
    private GearInlets() {}

    private static final double[][] GAUGE = {{1.5, 3.0}, {1.0, 2.0}, {2.5, 5.0}};   // MED, THIN, THICK: half-width, height (gen_cable_kit.py)
    private static final double[] BASE = {0.9, 0.2, 1.8, 1.0, 0.9};                     // MV, LV, HV, SC, BUS: bottom above the floor
    private static final int[] BAND = {0xE0A020, 0x3A3A3A, 0xD02020, 0x3070D0, 0xE0A020};   // MV amber, LV black, HV red, SC blue, BUS amber

    @SubscribeEvent
    public static void render(RenderWorldLastEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
        World w = mc.world;
        Entity v = mc.getRenderViewEntity();
        if (w == null || v == null) return;
        float pt = e.getPartialTicks();
        double cx = v.lastTickPosX + (v.posX - v.lastTickPosX) * pt, cy = v.lastTickPosY + (v.posY - v.lastTickPosY) * pt, cz = v.lastTickPosZ + (v.posZ - v.lastTickPosZ) * pt;
        boolean began = false;
        for (TileEntity t : w.loadedTileEntityList) {
            if (t.isInvalid()) continue;
            BlockPos p = t.getPos();
            double x = p.getX() - cx, y = p.getY() - cy, z = p.getZ() - cz;
            if (x * x + y * y + z * z > 40 * 40) continue;
            for (EnumFacing d : EnumFacing.HORIZONTALS) {
                IBlockState cs = w.getBlockState(p.offset(d));
                if (!(cs.getBlock() instanceof BlockGrid g) || g.kind != GridKind.CABLE || !cs.getPropertyKeys().contains(BlockGrid.GAUGE)) continue;
                if (!MainsGear.takes(w, p)) break;
                if (com.dogpound.railmap.wire.WireNet.intoFront(w, p, d)) continue;       // 12-12b: no inlet on its front
                if (!began) { Prims.begin(); GlStateManager.disableCull(); began = true; }
                inlet(w, p, d, cs, x, y, z);
            }
            IBlockState below = w.getBlockState(p.down());                                // 12-12: a cable in a floor duct, up into its bottom port
            if (below.getBlock() instanceof BlockGrid g && g.kind == GridKind.CABLE && MainsGear.takes(w, p)) {
                if (!began) { Prims.begin(); GlStateManager.disableCull(); began = true; }
                GlStateManager.pushMatrix();
                GlStateManager.translate(x, y, z);
                GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
                Prims.box(4.6, -0.6, 4.6, 11.4, 0, 11.4, 0x6E757C);                        // the plate on its underside
                Prims.box(5.6, -1.2, 5.6, 10.4, -0.6, 10.4, 0xC9A043);                     // gland nut
                GlStateManager.popMatrix();
            }
        }
        if (began) { GlStateManager.enableCull(); Prims.end(); }
    }

    /** the inlet on device p's face toward d (where the cable is), drawn in the device's block space */
    private static void inlet(World w, BlockPos p, EnumFacing d, IBlockState cable, double x, double y, double z) {
        double hw = GAUGE[cable.getValue(BlockGrid.GAUGE).ordinal()][0], h = GAUGE[cable.getValue(BlockGrid.GAUGE).ordinal()][1];
        int look = cable.getValue(BlockGrid.LOOK).ordinal();
        double b = BASE[look], top = b + h;
        IBlockState s = w.getBlockState(p);
        try { s = s.getActualState(w, p); } catch (RuntimeException ignored) { }
        double fb = 0;
        try {
            net.minecraft.util.math.AxisAlignedBB bb = s.getBoundingBox(w, p);
            fb = 16 * (d == EnumFacing.WEST ? bb.minX : d == EnumFacing.EAST ? 1 - bb.maxX : d == EnumFacing.NORTH ? bb.minZ : 1 - bb.maxZ);
        } catch (RuntimeException ignored) { }
        double dep = TerminalSpots.depth(s, d, 8 - hw - 1.5, 8 + hw + 1.5, 0, top + 2, Math.max(0, Math.min(8, fb)));
        double f = 8 - dep;                                                                // the body's face, px from the centre toward d
        GlStateManager.pushMatrix();
        GlStateManager.translate(x, y, z);
        GlStateManager.scale(1 / 16.0, 1 / 16.0, 1 / 16.0);
        int l = w.getCombinedLight(p.offset(d), 0);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, l & 0xFFFF, l >> 16);
        // 12-12: the universal port plate (power gland, voltage band) square on the body, centred on the cable
        WireRenderers.Wire.port(d, f, 1, WireRenderers.Wire.P_POWER, b, top, hw, BAND[look]);
        if (f + 1.7 < 8) WireRenderers.Wire.arm(d, 0, f + 1.7, 8.0, b, top, hw, 0x34373C);   // the cable itself on into the gland
        if (b > 0.3) WireRenderers.Wire.arm(d, 0, f + 0.6, 8.0, 0, b - 0.15, hw * 0.6, 0x7D858C);   // never floats: a cleat under it
        GlStateManager.popMatrix();
    }
}
