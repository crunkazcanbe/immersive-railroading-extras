package com.dogpound.railmap.api;

import net.minecraft.entity.Entity;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import train.common.api.AbstractTrains;
import train.common.api.Locomotive;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Traincraft (her 1.12.2 fork, modid "tc") for the transport adapter API (#96). Only loaded by reflection from
 * {@link Transport} when Traincraft is installed, so the train.* classes are never touched without it.
 */
public final class TraincraftAdapter implements Transport.Adapter {
    @Override public String id() { return "tc"; }
    @Override public String modId() { return "tc"; }
    @Override public String label() { return "Traincraft"; }
    @Override public List<String> commands() { return Arrays.asList("destination <name>", "stop"); }
    @Override public boolean wayside() { return true; }

    @Override
    public List<Transport.Vehicle> vehicles(World w) {
        List<Transport.Vehicle> out = new ArrayList<>();
        for (Entity e : new ArrayList<>(w.loadedEntityList)) {
            if (!(e instanceof AbstractTrains t) || e.isDead) continue;
            Transport.Vehicle v = new Transport.Vehicle();
            v.adapter = "tc"; v.entityId = e.getEntityId(); v.id = "tc:" + e.getEntityId(); v.uuid = e.getUniqueID();
            v.kind = t instanceof Locomotive ? "train" : "car";
            v.name = t.trainName == null || t.trainName.isEmpty() ? (t.trainType == null ? "Traincraft" : t.trainType) : t.trainName;
            v.destination = t.getDestination();
            v.x = e.posX; v.y = e.posY; v.z = e.posZ;
            v.speedKmh = Math.sqrt(e.motionX * e.motionX + e.motionZ * e.motionZ) * 20 * 3.6;
            if (e instanceof IInventory inv && !(t instanceof Locomotive)) {
                int used = 0, cap = 0;
                for (int i = 0; i < inv.getSizeInventory(); i++) {
                    ItemStack s = inv.getStackInSlot(i);
                    cap += s.isEmpty() ? inv.getInventoryStackLimit() : s.getMaxStackSize();
                    if (s.isEmpty()) continue;
                    used += s.getCount();
                    if (s.getItem().getRegistryName() != null) v.cargoTypes.add(s.getItem().getRegistryName().toString());
                }
                v.cargo = used;
                v.fillPct = cap == 0 ? -1 : used * 100 / cap;
            } else Transport.cargoOf(e, v);
            v.status = v.speedKmh < 0.5 ? "stopped" : "moving";
            // 12-12 compat: heading, what it is and its wreck state for the wayside (signals, crossings, circuits, incidents)
            double mx = e.motionX, mz = e.motionZ;
            if (mx * mx + mz * mz > 1e-5) v.yaw = (float) Math.toDegrees(Math.atan2(mz, mx));
            else { double r = Math.toRadians(e.rotationYaw); v.yaw = (float) Math.toDegrees(Math.atan2(Math.cos(r), -Math.sin(r))); }
            v.stock = t instanceof train.common.api.SteamTrain ? "LOCO_STEAM" : t instanceof Locomotive ? "LOCO_DIESEL" : t instanceof train.common.api.Tender ? "TENDER"
                    : t instanceof train.common.api.LiquidTank ? "TANK" : t instanceof train.common.api.Freight ? "FREIGHT" : t instanceof train.common.api.IPassenger ? "PASSENGER" : "OTHER";
            if (t instanceof train.common.api.EntityRollingStock rs) {
                v.wreck = train.common.wreck.Wreck.state(rs);
                if (v.wreck != 0) v.status = v.wreck >= 3 ? "wrecked" : v.wreck == 2 ? "on its side" : "derailed";
            }
            out.add(v);
        }
        return out;
    }

    @Override
    public String command(World w, Transport.Vehicle v, String cmd, String arg) {
        Entity e = w.getEntityByID(v.entityId);
        if (!(e instanceof AbstractTrains t)) return "refused: train unloaded";
        switch (cmd) {
            case "destination": t.destination = arg; return "ok: destination = " + (arg.isEmpty() ? "(none)" : arg);
            case "stop": e.motionX = 0; e.motionZ = 0; return "ok: stopped";
            default: return "refused: unknown command " + cmd;
        }
    }

    /**
     * 12-12: IR Extras' recovery crew (auto.Disruptions) on a Traincraft wreck, one step at a time like IR's Wrecks.crewStep:
     * stand it up, rerail it (Traincraft's own rerailer logic), or cut a write-off up for scrap.
     */
    @Override
    public String crewStep(World w, Transport.Vehicle v) {
        Entity e = w.getEntityByID(v.entityId);
        if (!(e instanceof train.common.api.EntityRollingStock c)) return "";
        train.common.wreck.Wreck.State s = c.wreck;
        try {
            switch (s.state) {
                case train.common.wreck.Wreck.TIPPED:
                    s.state = train.common.wreck.Wreck.DERAILED; s.roll = 0;
                    call("sync", c);
                    return "stood back up";
                case train.common.wreck.Wreck.DERAILED:
                    if (Boolean.TRUE.equals(call("rerail", c))) return "is back on the rails";
                    s.state = train.common.wreck.Wreck.TOTALED;                   // nowhere to put it back: a write-off, like IR's crew
                    call("sync", c);
                    return "written off - nowhere to rerail it";
                case train.common.wreck.Wreck.TOTALED:
                    for (ItemStack st : train.common.wreck.Wreck.scrap(c)) e.entityDropItem(st, 0.5f);
                    e.setDead();
                    return "cut up for scrap";
                default: return "";
            }
        } catch (ReflectiveOperationException ex) { return ""; }
    }

    /** Wreck.sync / Wreck.rerail are package-private in Traincraft: reach them once by reflection */
    private static Object call(String name, train.common.api.EntityRollingStock c) throws ReflectiveOperationException {
        java.lang.reflect.Method m = train.common.wreck.Wreck.class.getDeclaredMethod(name, train.common.api.EntityRollingStock.class);
        m.setAccessible(true);
        return m.invoke(null, c);
    }
}
