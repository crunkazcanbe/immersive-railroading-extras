package com.dogpound.railmap.server;

import cam72cam.immersiverailroading.entity.CarPassenger;
import cam72cam.immersiverailroading.entity.CarTank;
import cam72cam.immersiverailroading.entity.EntityCoupleableRollingStock;
import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.immersiverailroading.entity.Freight;
import cam72cam.immersiverailroading.entity.FreightTank;
import cam72cam.immersiverailroading.entity.HandCar;
import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.immersiverailroading.entity.LocomotiveDiesel;
import cam72cam.immersiverailroading.entity.LocomotiveSteam;
import cam72cam.immersiverailroading.entity.Tender;
import cam72cam.immersiverailroading.registry.EntityRollingStockDefinition;
import cam72cam.mod.math.Vec3d;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.graph.LogEntry;
import com.dogpound.railmap.graph.TrainNode;
import com.dogpound.railmap.network.PacketTrains;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Server tick: every {@link #PERIOD} ticks, snapshot every loaded IR rolling stock into
 * {@link TrainNode}s, push them to whoever is watching a board, and keep the station
 * timetable (arrive/depart edges per train, judged by its lead locomotive).
 * <p>
 * IR classes are only touched inside {@link #snapshot}, which is skipped when IR is absent.
 */
public final class TrainTracker {
    private static final int PERIOD = 10;
    /** A loco within this many blocks of a named station "is at" it. */
    private static final double STATION_RADIUS = 6;
    private static final boolean IR = Loader.isModLoaded("immersiverailroading");

    /** Latest snapshot per dimension, for Dynmap and the station log. */
    private static final Map<Integer, List<TrainNode>> latest = new HashMap<>();
    /** Lead-loco entity id → station key it is currently at (edge detection). */
    private static final Map<Integer, Long> atStation = new HashMap<>();
    /** World time each dimension's snapshot was last asked for by a wayside device (detector, circuit, signal). */
    private static final Map<Integer, Long> demandedAt = new HashMap<>();

    @SubscribeEvent
    public void onWorldTick(TickEvent.WorldTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.side.isClient() || !IR) return;
        World world = e.world;
        if (world.getTotalWorldTime() % PERIOD != 0) return;
        List<EntityPlayerMP> viewers = Viewers.active(world);
        StationData stations = StationData.get(world);
        boolean anyStations = !stations.names().isEmpty();
        boolean dynmap = RailMap.dynmap != null && RailMap.dynmap.wantsTrains();
        // Defect detectors, track circuits and signals read latest() on their own; without this
        // they saw no trains at all on a layout with no named station and nobody at a board.
        Long asked = demandedAt.get(world.provider.getDimension());
        boolean demanded = asked != null && world.getTotalWorldTime() - asked < 100;
        if (viewers.isEmpty() && !anyStations && !dynmap && !demanded) return;

        List<TrainNode> trains;
        try {
            trains = snapshot(world, stations);
        } catch (LinkageError | RuntimeException ex) {
            RailMap.LOG.warn("[RailMap] train snapshot failed: {}", ex.toString());
            return;
        }
        latest.put(world.provider.getDimension(), trains);
        if (!viewers.isEmpty()) {
            PacketTrains pkt = new PacketTrains(world.provider.getDimension(), trains);
            for (EntityPlayerMP p : viewers) RailMap.NETWORK.sendTo(pkt, p);
        }
        if (dynmap && world.getTotalWorldTime() % 40 == 0) RailMap.dynmap.trains(world, trains);
    }

    public static List<TrainNode> latest(World world) {
        demandedAt.put(world.provider.getDimension(), world.getTotalWorldTime());
        List<TrainNode> l = latest.get(world.provider.getDimension());
        return l == null ? Collections.<TrainNode>emptyList() : l;
    }

    public static void clear() {
        latest.clear();
        atStation.clear();
        demandedAt.clear();
    }

    // ---- IR access below this line ------------------------------------------------------

    private List<TrainNode> snapshot(World mcWorld, StationData stations) {
        cam72cam.mod.world.World world = cam72cam.mod.world.World.get(mcWorld);
        List<EntityRollingStock> all = world.getEntities(EntityRollingStock.class);
        List<TrainNode> out = new ArrayList<>(all.size());
        // Station positions once, as doubles, for the heading guess and the timetable.
        List<long[]> stationKeys = new ArrayList<>();
        for (Long k : stations.names().keySet()) stationKeys.add(new long[]{k});
        long now = mcWorld.getTotalWorldTime();

        for (EntityRollingStock stock : all) {
            if (stock.isDead()) continue;
            EntityRollingStockDefinition def = stock.getDefinition();
            String name = def == null ? stock.getDefinitionID() : def.name();
            Vec3d p = stock.getPosition();
            Vec3d v = stock.getVelocity();

            float speed = 0;
            if (stock instanceof EntityMoveableRollingStock m && m.getCurrentSpeed() != null) {
                speed = (float) m.getCurrentSpeed().metric();
            }
            // Map-space heading: angle of the motion vector, else the entity's facing.
            // MC yaw 0 = +Z, 90 = -X, so facing = (-sin, cos).
            double dx, dz;
            if (v.x * v.x + v.z * v.z > 1e-4) {
                dx = v.x; dz = v.z;
            } else {
                double yaw = Math.toRadians(stock.getRotationYaw());
                dx = -Math.sin(yaw); dz = Math.cos(yaw);
                if (speed < 0) { dx = -dx; dz = -dz; }
            }
            float mapYaw = (float) Math.toDegrees(Math.atan2(dz, dx));

            TrainNode.Kind kind = kindOf(stock);
            int cargo = -1;
            if (stock instanceof FreightTank ft) cargo = ft.getPercentLiquidFull();
            else if (stock instanceof Freight f) cargo = f.getPercentCargoFull();
            int pax = stock.getPassengerCount();

            int consist = 1;
            boolean lead = true;
            if (stock instanceof EntityCoupleableRollingStock c && c.isCoupled()) {
                List<EntityCoupleableRollingStock> train = c.getTrain();
                consist = train.size();
                lead = leadOf(train) == stock;
            }

            float th = 0, rv = 0, br = 0;
            if (stock instanceof Locomotive loco) {
                th = loco.getThrottle();
                rv = loco.getReverser();
                br = loco.getTrainBrakePos();
            }

            String heading = "";
            boolean moving = Math.abs(speed) > 0.5;
            if (moving && !stationKeys.isEmpty()) heading = headingGuess(p, dx, dz, stations);

            TrainNode node = new TrainNode(stock.getId(), (float) p.x, (float) p.y, (float) p.z, mapYaw, speed, kind,
                    name, stock.tag, cargo, pax, consist, lead, th, rv, br, heading);
            node.wear = Wear.worst(mcWorld, stock.getUUID());
            if (stock instanceof LocomotiveDiesel) node.power = Electric.status(mcWorld, stock);
            if (stock instanceof EntityMoveableRollingStock ms) {          // engine management, slip / slide, flats, knuckles
                String sim = com.dogpound.railmap.sim.TrainSim.status(mcWorld, ms);
                if (!sim.isEmpty()) node.power = node.power.isEmpty() ? sim : node.power + " · " + sim;
            }
            out.add(node);

            // Timetable: judged once per train, by its lead loco (a handcar counts).
            if (lead && kind.isLoco() && !stationKeys.isEmpty()) {
                timetable(stations, stock.getId(), stock.tag == null || stock.tag.isEmpty() ? name : stock.tag, p, moving, now, stock);
            }
        }
        try { foreign(mcWorld, stations, !stationKeys.isEmpty(), now, out); }
        catch (RuntimeException | LinkageError ex) { RailMap.LOG.debug("[IR Extras] other mods' trains: {}", ex.toString()); }
        return out;
    }

    /**
     * 12-12 compat: Traincraft and Create trains join the snapshot, so every signal, crossing, track circuit, detector and
     * station that reads {@link #latest} reacts to them like to IR stock. A long Create train adds a blip every 4 blocks
     * of its body (negative ids, never an entity). Their locos write the station log too.
     */
    private static void foreign(World mcWorld, StationData stations, boolean timetable, long now, List<TrainNode> out) {
        for (com.dogpound.railmap.api.Transport.Vehicle v : com.dogpound.railmap.api.Transport.wayside(mcWorld)) {
            TrainNode.Kind kind;
            try { kind = TrainNode.Kind.valueOf(v.stock); } catch (IllegalArgumentException e) { kind = TrainNode.Kind.OTHER; }
            float yaw = Float.isNaN(v.yaw) ? 0 : v.yaw;
            boolean moving = v.speedKmh > 0.5;
            String heading = moving && timetable ? headingGuess(new Vec3d(v.x, v.y, v.z), Math.cos(Math.toRadians(yaw)), Math.sin(Math.toRadians(yaw)), stations) : "";
            TrainNode n = new TrainNode(v.entityId, (float) v.x, (float) v.y, (float) v.z, yaw, (float) v.speedKmh, kind, v.name, "",
                    v.fillPct, 0, Math.max(1, v.cars), true, 0, 0, 0, heading.isEmpty() ? v.destination : heading);
            n.foreign = true;
            n.power = v.adapter.equals("tc") ? "Traincraft" : "Create";
            if (v.wreck != 0) n.power += " · " + v.status;
            out.add(n);
            int k = 0;
            for (double[] b : v.body) {
                TrainNode c = new TrainNode(-(v.entityId * 64 + ++k), (float) b[0], (float) b[1], (float) b[2], yaw, (float) v.speedKmh, TrainNode.Kind.OTHER,
                        v.name, "", -1, 0, 1, false, 0, 0, 0, "");
                c.foreign = true;
                out.add(c);
                if (k >= 63) break;
            }
            if (timetable && kind.isLoco()) timetable(stations, v.entityId, v.name, new Vec3d(v.x, v.y, v.z), moving, now, null);
        }
    }

    /** The unit that names the train: the lowest-id locomotive, else the lowest-id car. */
    private static EntityCoupleableRollingStock leadOf(List<EntityCoupleableRollingStock> train) {
        EntityCoupleableRollingStock best = null;
        for (EntityCoupleableRollingStock s : train) {
            boolean loco = s instanceof Locomotive;
            boolean bestLoco = best instanceof Locomotive;
            if (best == null || (loco && !bestLoco) || (loco == bestLoco && s.getId() < best.getId())) best = s;
        }
        return best;
    }

    /**
     * Nearest named station that lies roughly ahead (within 50° of the motion vector). It is a
     * guess, not a route: IR has no schedules, and the real answer depends on switches ahead.
     * ponytail: cone heuristic; walk the graph through switch states if this misleads anyone.
     */
    private static String headingGuess(Vec3d p, double dx, double dz, StationData stations) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-6) return "";
        dx /= len; dz /= len;
        String best = "";
        double bestD = 400 * 400;
        for (Map.Entry<Long, String> e : stations.names().entrySet()) {
            BlockPos s = BlockPos.fromLong(e.getKey());
            double sx = s.getX() + 0.5 - p.x, sz = s.getZ() + 0.5 - p.z;
            double d = sx * sx + sz * sz;
            if (d < 9 || d > bestD) continue; // already there / too far
            double dist = Math.sqrt(d);
            double cos = (sx * dx + sz * dz) / dist;
            if (cos < 0.64) continue; // > ~50° off the nose
            bestD = d;
            best = e.getValue();
        }
        return best;
    }

    private static void timetable(StationData stations, int id, String label, Vec3d p, boolean moving, long now,
                                  @javax.annotation.Nullable EntityRollingStock loco) {
        Long here = null;
        String hereName = null;
        double bd = STATION_RADIUS * STATION_RADIUS;
        for (Map.Entry<Long, String> e : stations.names().entrySet()) {
            BlockPos s = BlockPos.fromLong(e.getKey());
            double dx = s.getX() + 0.5 - p.x, dy = s.getY() - p.y, dz = s.getZ() + 0.5 - p.z;
            if (Math.abs(dy) > 4) continue;
            double d = dx * dx + dz * dz;
            if (d < bd) { bd = d; here = e.getKey(); hereName = e.getValue(); }
        }
        Long was = atStation.get(id);
        if (here != null && !moving && (was == null || !was.equals(here))) {
            atStation.put(id, here);
            stations.addLog(new LogEntry(now, label, hereName, true));
            if (loco != null && com.dogpound.railmap.api.QuestEvents.active()) questStop(loco, here, hereName, Math.sqrt(bd));
        } else if (was != null && (here == null || !was.equals(here)) && moving) {
            String from = stations.names().get(was);
            atStation.remove(id);
            if (from != null) stations.addLog(new LogEntry(now, label, from, false));
        }
    }

    /** quest hook: a train came to a stand at a named station; dist = loco to the station marker, metres */
    private static void questStop(EntityRollingStock loco, long station, String name, double dist) {
        try {
            World mc = loco.getWorld().internal;
            net.minecraft.entity.player.EntityPlayer driver = null;
            for (cam72cam.mod.entity.Entity e : loco.getPassengers()) if (e.internal instanceof net.minecraft.entity.player.EntityPlayer pl) { driver = pl; break; }
            boolean auto = com.dogpound.railmap.auto.RailwayData.get(mc).train(loco.getUUID()) != null;
            com.dogpound.railmap.api.QuestEvents.fire(mc, driver, BlockPos.fromLong(station), "station_stop", "station", name,
                    "dist", Math.round(dist * 10) / 10.0, "auto", auto ? 1 : 0, "driven", driver != null ? 1 : 0);
        } catch (RuntimeException | LinkageError ex) { RailMap.LOG.debug("[IR Extras] station quest hook: {}", ex.toString()); }
    }

    private static TrainNode.Kind kindOf(EntityRollingStock s) {
        if (s instanceof LocomotiveSteam) return TrainNode.Kind.LOCO_STEAM;
        if (s instanceof LocomotiveDiesel) return TrainNode.Kind.LOCO_DIESEL;
        if (s instanceof HandCar) return TrainNode.Kind.HANDCAR;
        if (s instanceof Tender) return TrainNode.Kind.TENDER;
        if (s instanceof CarPassenger) return TrainNode.Kind.PASSENGER;
        if (s instanceof CarTank) return TrainNode.Kind.TANK;
        if (s instanceof Freight) return TrainNode.Kind.FREIGHT;
        return TrainNode.Kind.OTHER;
    }
}
