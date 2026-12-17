package com.dogpound.railmap.compat.create;

import com.dogpound.railmap.api.Transport;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import nl.melonstudios.create.entity.EntityContraptionTrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 12-12 compat: Create Legacy+ trains (and Steam 'n' Rails / Loconautics, which drive the same entity) for the transport
 * API and the wayside: IR Extras signals, level crossings, track circuits, defect detectors and the station log see them.
 * Only loaded by reflection from {@link Transport} when Create is installed.
 * <p>
 * A Create train is ONE entity however long it is, so besides its nose it reports a point every 4 blocks back along the
 * path it is running on: a track circuit or a crossing island sees the whole train, not just the front.
 */
public final class CreateTrainAdapter implements Transport.Adapter {
    @Override public String id() { return "create"; }
    @Override public String modId() { return "create"; }
    @Override public String label() { return "Create trains"; }
    @Override public boolean wayside() { return true; }
    @Override public List<String> commands() { return Arrays.asList("stop"); }

    @Override
    public List<Transport.Vehicle> vehicles(World w) {
        List<Transport.Vehicle> out = new ArrayList<>();
        for (Entity e : new ArrayList<>(w.loadedEntityList)) {
            if (!(e instanceof EntityContraptionTrain t) || e.isDead || t.contraption == null) continue;
            Transport.Vehicle v = new Transport.Vehicle();
            v.adapter = "create"; v.entityId = e.getEntityId(); v.id = "create:" + e.getEntityId(); v.uuid = e.getUniqueID();
            v.kind = "train"; v.stock = t.hasControls() ? "LOCO_DIESEL" : "OTHER";
            v.name = "Create train";
            if (!t.schedule.isEmpty()) v.destination = EntityContraptionTrain.stopName(t.schedule.get(t.scheduleIndex % t.schedule.size()));
            Vec3d nose = t.pathPoint(0), ahead = t.pathPoint(1);
            v.x = nose.x; v.y = nose.y + 0.5; v.z = nose.z;
            v.speedKmh = t.speed * 20 * 3.6;
            double dx = ahead.x - nose.x, dz = ahead.z - nose.z;
            v.yaw = dx * dx + dz * dz > 1e-6 ? (float) Math.toDegrees(Math.atan2(dz, dx)) : Float.NaN;
            int len = length(t);
            for (int k = 4; k <= len; k += 4) { Vec3d p = t.pathPoint(-k); v.body.add(new double[]{p.x, p.y + 0.5, p.z}); }
            if (len % 4 != 0) { Vec3d p = t.pathPoint(-len); v.body.add(new double[]{p.x, p.y + 0.5, p.z}); }
            v.cars = 1;
            v.status = t.speed == 0 ? "stopped" : "moving";
            out.add(v);
        }
        return out;
    }

    /** blocks from nose to tail: the contraption's extent along its longest axis */
    private static int length(EntityContraptionTrain t) {
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos p : t.contraption.blocks.keySet()) { x0 = Math.min(x0, p.getX()); x1 = Math.max(x1, p.getX()); z0 = Math.min(z0, p.getZ()); z1 = Math.max(z1, p.getZ()); }
        return x0 > x1 ? 0 : Math.max(x1 - x0, z1 - z0);
    }

    @Override
    public String command(World w, Transport.Vehicle v, String cmd, String arg) {
        Entity e = w.getEntityByID(v.entityId);
        if (!(e instanceof EntityContraptionTrain t)) return "refused: train unloaded";
        if (!cmd.equals("stop")) return "refused: unknown command " + cmd;
        t.speed = 0;
        t.syncNow();
        return "ok: stopped";
    }
}
