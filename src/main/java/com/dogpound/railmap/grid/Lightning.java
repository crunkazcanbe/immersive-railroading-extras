package com.dogpound.railmap.grid;

import com.dogpound.railmap.RailMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.EntityWeatherEffect;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * R4: real lightning strikes on the grid. Every bolt that lands in the world - vanilla thunderstorms, Weather2 storms
 * (its bolts are weather effects too: soft dependency, no API needed) or /summon - is checked against the grid: the
 * nearest grid node within {@link #REACH} blocks takes the strike. A network with a Surge Arrester clamps it (the
 * arresters' surge counters click; past {@link #ARRESTER_DUTY} strikes the arrester is due for replacement and a
 * predictive work order goes out); a network without one flashes over and every closed breaker on it trips. Both go
 * into the protection event log (SCADA hub PROTECTION page) with where it struck.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class Lightning {
    private Lightning() {}

    public static final int REACH = 12, ARRESTER_DUTY = 20;
    private static final Set<Integer> SEEN = new HashSet<>();

    @SubscribeEvent
    public static void tick(TickEvent.WorldTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.world.isRemote) return;
        World w = e.world;
        if (w.weatherEffects.isEmpty()) { SEEN.clear(); return; }
        Set<Integer> now = new HashSet<>();
        for (Entity b : w.weatherEffects) {
            if (!(b instanceof EntityWeatherEffect)) continue;
            now.add(b.getEntityId());
            if (SEEN.contains(b.getEntityId())) continue;
            try { strike(w, new BlockPos(b.posX, b.posY, b.posZ)); }
            catch (RuntimeException ex) { RailMap.LOG.debug("[irextras] lightning: {}", ex.toString()); }
        }
        SEEN.clear(); SEEN.addAll(now);
    }

    static void strike(World w, BlockPos at) {
        GridData d = GridData.get(w);
        long hit = Long.MIN_VALUE;
        double bd = (double) REACH * REACH;
        for (long p : d.nodes().keySet()) {
            BlockPos q = BlockPos.fromLong(p);
            double dd = (q.getX() - at.getX()) * (q.getX() - at.getX()) + (q.getZ() - at.getZ()) * (q.getZ() - at.getZ());
            if (dd < bd && Math.abs(q.getY() - at.getY()) < 24) { bd = dd; hit = p; }
        }
        if (hit == Long.MIN_VALUE) return;
        BlockPos hp = BlockPos.fromLong(hit);
        GridData.Node hn = d.nodes().get(hit);
        GridData.Net net = d.netOf(hp);
        String where = String.format(Locale.ROOT, "LIGHTNING STRIKE at %d,%d on %s %d,%d", at.getX(), at.getZ(), hn.kind.label, hp.getX(), hp.getZ());
        for (GridData.Net n2 : d.nets())                                   // a transformer sits in both its nets: either side's arrester clamps it
            if (n2.arrester && n2.nodes.contains(hit)) { net = n2; break; }
        if (net == null) return;
        if (net.arrester) {
            int worst = 0;
            for (long p : net.nodes) {
                GridData.Node nd = d.nodes().get(p);
                if (nd.kind != GridKind.ARRESTER && nd.kind != GridKind.INTAKE && nd.kind != GridKind.FEEDER) continue;
                nd.surges++;
                if (nd.kind == GridKind.ARRESTER) {
                    worst = Math.max(worst, nd.surges);
                    if (nd.surges >= ARRESTER_DUTY) {
                        BlockPos ap = BlockPos.fromLong(p);
                        com.dogpound.railmap.incident.IncidentLog.get(w).workOrder(w, ap, "Surge arrester " + ap.getX() + "," + ap.getZ(),
                                "PREDICTED: " + nd.surges + " lightning surges absorbed - replace the arrester before it fails short", "AUTO (lightning)", true);
                    }
                }
            }
            d.markDirty();
            Protection.event(w, where + " - clamped by the surge arrester (" + worst + " surges)");
            History.log(w, hp, "SURGE", where + " - arrester clamped it");
            GridTicker.alarm(w, hit, "§e⚡ " + where + " - the surge arrester took it");
        } else {
            int n = 0;
            StringBuilder where2 = new StringBuilder();
            for (long p : net.nodes) {
                GridData.Node nd = d.nodes().get(p);
                if (nd.kind != GridKind.BREAKER || nd.breaker != 0) continue;
                BlockPos bp = BlockPos.fromLong(p);
                if (w.isBlockLoaded(bp) && w.getTileEntity(bp) instanceof TileGrid t) t.setBreaker((byte) 2, "TRIPPED: lightning flashover (no surge arrester)");
                else { nd.breaker = 2; d.touch(); }
                if (n++ < 4) where2.append(n == 1 ? " (" : ", ").append(bp.getX()).append(',').append(bp.getY()).append(',').append(bp.getZ());
            }
            if (n > 0) where2.append(n > 4 ? ", ...)" : ")");
            Protection.event(w, where + " - FLASHOVER, no surge arrester: " + n + " breaker(s) tripped" + where2);
            History.log(w, hp, "SURGE", where + " - flashover, " + n + " breakers tripped");
            GridTicker.alarm(w, hit, "§c⚡ " + where + " - flashover! No Surge Arrester on this network, " + n + " breaker(s) tripped" + where2);
        }
    }
}
