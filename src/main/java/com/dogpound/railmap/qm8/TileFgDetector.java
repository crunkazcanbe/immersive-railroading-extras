package com.dogpound.railmap.qm8;

import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.infra.InfraTile;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Factory fire + gas detector head (batch 8 F #24): one stainless housing with three sensors, mounted over a plant -
 * <ul>
 *   <li>FLAME (UV / IR): open fire, lava or anything burning within 8 blocks;</li>
 *   <li>HEAT: a 68 °C fixed-temperature element plus rate-of-rise - fire close by, an overheating heated plant (over 95 %
 *   of its maximum temperature), a burnt-out plant;</li>
 *   <li>GAS (catalytic bead, % LEL): the gas clouds the Fire + Gas panel tracks from leaking gas plants (refinery, coke
 *   oven, electrolyser, tank car stations, oil press). LOW 20 %, HIGH 40 % LEL.</li>
 * </ul>
 * Its zone is the plant it watches (the nearest commissioned plant within 12 blocks). It reports to the nearest Fire +
 * Gas panel within 48 blocks, which votes the zone and acts. INHIBIT (maintenance key) takes it out of the voting; TEST
 * injects test gas + heat for 15 s (inhibit it first or it really trips the zone!). No 12 V = FAULT, not detecting.
 */
public class TileFgDetector extends InfraTile {
    double heat = 20, ror, lel, lastHeat = 20;
    int flame, testSecs;
    boolean flameA, heatA, gasLo, gasHi;
    long zoneKey;
    String zoneName = "";

    public TileFgDetector() { super(null); }

    public String id() { return "FG" + Math.floorMod(pos.getX() * 7 + pos.getZ() * 13 + pos.getY() * 3, 1000); }
    public boolean inhibited() { return ctl.get("s_inh") == 1; }
    public boolean healthy() { return powered() && !inhibited(); }
    public boolean fireAlarm() { return healthy() && (flameA || heatA); }

    @Override public String wiredName() { return "F+G detector " + id(); }
    @Override public String gearState() {
        if (!powered()) return "FAULT - no 12 V, not detecting";
        return String.format(Locale.ROOT, "%s%s · flame %d · %.0f °C (%+.0f °C/min) · %.0f %% LEL · zone %s", flameA ? "FLAME " : "", heatA ? "HEAT " : "", flame, heat, ror, lel, zoneName.isEmpty() ? "-" : zoneName) + (inhibited() ? " · INHIBITED" : "") + (gasHi ? " · GAS HIGH" : gasLo ? " · GAS LOW" : "");
    }
    @Override public int wiredLamp() { return !powered() || fireAlarm() || gasHi ? 3 : inhibited() || gasLo ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("flame", flameA); m.put("heatC", Math.round(heat)); m.put("lel", Math.round(lel)); m.put("zone", zoneName); m.put("inhibited", inhibited()); }

    @Override
    protected void serverTick() {
        if (age % 20 != (int) (pos.toLong() & 15)) return;
        TileMachine z = nearestPlant();
        zoneKey = z == null ? pos.toLong() : z.getPos().toLong();
        zoneName = z == null ? "AREA " + pos.getX() + "," + pos.getZ() : com.dogpound.railmap.dcs7.DcsTile.name(z);
        if (!powered()) { flameA = heatA = gasLo = gasHi = false; lamps(); return; }
        // flame: what a UV / IR head sees
        flame = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        double near = 99;
        for (int dx = -8; dx <= 8; dx++) for (int dy = -6; dy <= 3; dy++) for (int dz = -8; dz <= 8; dz++) {
            m.setPos(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz);
            Material mt = world.getBlockState(m).getMaterial();
            if (mt == Material.FIRE || mt == Material.LAVA) { flame++; near = Math.min(near, Math.sqrt(dx * dx + dy * dy + dz * dz)); }
        }
        for (Entity e : world.getEntitiesWithinAABB(Entity.class, new AxisAlignedBB(pos).grow(8, 6, 8))) if (e.isBurning()) { flame++; near = Math.min(near, Math.sqrt(e.getDistanceSq(pos))); }
        // heat: a fire close by, an overheating plant
        double target = 20 + (near < 99 ? Math.min(400, 60 * Math.min(flame, 6) / Math.max(1, near * 0.5)) : 0);
        for (TileMachine t : plants(6)) {
            if (t.burnt) target = Math.max(target, 90);
            else if (t.dcsHeated() && t.dcsTemp() > t.dcsMaxTemp() * 0.95) target = Math.max(target, 75);
        }
        if (testSecs > 0) { testSecs--; target = Math.max(target, 80); }
        heat += (target - heat) * 0.25;
        ror = (heat - lastHeat) * 60; lastHeat = heat;
        // gas: the panel's clouds
        TileFgPanel p = TileFgPanel.of(world, pos);
        lel = (p == null ? 0 : p.lelAt(pos)) + (testSecs > 0 ? 50 : 0);
        boolean was = flameA || heatA || gasHi;
        flameA = flame > 0 || testSecs > 0;
        heatA = heat >= 68 || ror > 8 && heat > 40;
        gasLo = lel >= 20; gasHi = lel >= 40;
        if (!was && (flameA || heatA || gasHi)) Recorder.event(world, "F+G DETECTOR " + id() + " (" + zoneName + "): " + (flameA ? "FLAME " : "") + (heatA ? String.format(Locale.ROOT, "HEAT %.0f °C ", heat) : "") + (gasHi ? String.format(Locale.ROOT, "GAS %.0f %% LEL", lel) : "") + (testSecs > 0 ? " (TEST)" : "") + (inhibited() ? " - inhibited" : ""));
        lamps();
    }

    void lamps() {
        boolean on = powered();
        put("pwr", on); put("flm", on && flameA); put("hot", on && heatA); put("glo", on && gasLo && !gasHi); put("ghi", on && gasHi); put("inh", inhibited()); put("flt", !on);
        put("g_lel", (int) Math.min(100, Math.round(on ? lel : 0)));
        text("lel", on ? String.format(Locale.ROOT, "%.0f %%LEL", lel) : "");
        text("temp", on ? String.format(Locale.ROOT, "%.0f C", heat) : "");
        text("id", id());
    }

    TileMachine nearestPlant() { List<TileMachine> l = plants(12); return l.isEmpty() ? null : l.get(0); }
    List<TileMachine> plants(int r) { return com.dogpound.railmap.dcs7.DcsTile.plants(world, pos, r); }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) { testSecs = 15; return inhibited() ? "§eTest gas + heat in (INHIBITED - the panel won't act)" : "§cTest gas + heat in - NOT inhibited: the zone WILL trip!"; }
        if (id.equals("lamp")) return lampTest();
        return null;
    }

    @Override protected void store(NBTTagCompound t) { t.setDouble("heat", heat); }
    @Override protected void restore(NBTTagCompound t) { heat = t.hasKey("heat") ? t.getDouble("heat") : 20; lastHeat = heat; }

    /** detectors within r blocks of p */
    static List<TileFgDetector> near(net.minecraft.world.World w, BlockPos p, int r) {
        List<TileFgDetector> l = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) if (t instanceof TileFgDetector d && !t.isInvalid() && t.getPos().distanceSq(p) <= (double) r * r) l.add(d);
        return l;
    }
}
