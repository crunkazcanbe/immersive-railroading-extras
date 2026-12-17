package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.EntityCoupleableRollingStock;
import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.mod.math.Vec3d;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Shared base of the batch 7 A cab gear: InfraTile's working controls, 12 V terminal and real grid supply, plus the
 * link to one Immersive Railroading locomotive (the way the Locomotive Diagnostic Panel plugs in): the one the player
 * working it is riding, else the nearest within reach; SELECT steps through the others. Its screen is a real GUI with
 * pages (PacketOps6's device screen) as well as the lines on the model.
 */
public abstract class TileCab7 extends InfraTile implements PacketOps6.Screen {
    protected UUID linked;
    private String lastLoco = "";

    protected TileCab7(Supply s) { super(s); }

    // ---- the locomotive ----------------------------------------------------------------------------------------
    public static String name(EntityRollingStock l) { return com.dogpound.railmap.track.Rails.name(l); }

    protected List<Locomotive> inReach(double r) {
        List<Locomotive> out = new ArrayList<>();
        for (Locomotive l : cam72cam.mod.world.World.get(world).getEntities(Locomotive.class)) {
            Vec3d p = l.getPosition();
            if (!l.isDead() && pos.distanceSqToCenter(p.x, p.y, p.z) <= r * r) out.add(l);
        }
        out.sort(Comparator.comparingDouble(l -> pos.distanceSqToCenter(l.getPosition().x, l.getPosition().y, l.getPosition().z)));
        return out;
    }

    public Locomotive loco() {
        List<Locomotive> l = inReach(Cab7Config.reach);
        if (l.isEmpty()) return null;
        if (linked != null) for (Locomotive x : l) if (x.getUUID().equals(linked)) return x;
        linked = l.get(0).getUUID();
        onLink(l.get(0));
        markDirty();
        return l.get(0);
    }

    /** the loco whose train this player is riding, within twice the reach */
    protected Locomotive riding(EntityPlayer p) {
        if (p == null) return null;
        for (Locomotive l : inReach(Cab7Config.reach * 2.0)) {
            List<EntityCoupleableRollingStock> cars = new ArrayList<>(l.getTrain(false));
            if (cars.isEmpty()) cars.add(l);
            for (EntityCoupleableRollingStock s : cars)
                for (cam72cam.mod.entity.Entity e : s.getPassengers()) if (e.internal == p) return l;
        }
        return null;
    }

    public Cab7Data.Unit unit() {
        Locomotive l = loco();
        return l == null ? null : Cab7Data.get(world).of(l.getUUID());
    }

    /** a new loco linked (the HV cabinet registers itself as that loco's cabinet) */
    protected void onLink(Locomotive l) {}

    // ---- controls ------------------------------------------------------------------------------------------------
    @Override
    public final String controlPress(String id, EntityPlayer who) {
        Locomotive rode = riding(who);
        if (rode != null && !rode.getUUID().equals(linked)) { linked = rode.getUUID(); onLink(rode); markDirty(); }
        switch (id) {
            case "test": return lampTest();
            case "screen": if (who != null) PacketOps6.open(who, this, 0); return "";
            case "sel": {
                if (!powered()) return "§cNo 12 V";
                List<Locomotive> all = inReach(Cab7Config.reach);
                if (all.isEmpty()) return "§7No locomotive within " + Cab7Config.reach + " blocks";
                int i = 0;
                for (int k = 0; k < all.size(); k++) if (all.get(k).getUUID().equals(linked)) i = (k + 1) % all.size();
                linked = all.get(i).getUUID();
                onLink(all.get(i));
                markDirty();
                safeRefresh();
                return "§bLinked to " + name(all.get(i)) + " (" + (i + 1) + "/" + all.size() + ")";
            }
            default: {
                if (id.startsWith("k_") || id.startsWith("s_")) { String r = press(id, who); if (r != null) safeRefresh(); return r; }
                if (!powered()) return "§cNo 12 V - the " + wiredName() + " is dark";
                String r = press(id, who);
                safeRefresh();
                return r;
            }
        }
    }

    /** a control was worked (12 V checked already, except keys / selectors); null = default behaviour */
    protected abstract String press(String id, EntityPlayer who);

    // ---- tick ----------------------------------------------------------------------------------------------------
    @Override
    protected final void serverTick() {
        if (age % 20 == (int) (pos.toLong() & 15)) {
            if (Cab7Config.supplyRequired) mainsTick(watts());
            else { mains.ok = true; mains.what = "supply not required (config)"; }
        }
        if (age % 5 == (int) (pos.toLong() & 3)) safeRefresh();
    }

    private void safeRefresh() {
        try {
            Locomotive l = live() ? loco() : null;
            String n = l == null ? "" : name(l);
            if (!n.equals(lastLoco)) { lastLoco = n; markDirty(); }
            put("pwr", powered());
            put("sup", mains.ok);
            put("link", l != null);
            refresh(l, l == null ? null : Cab7Data.get(world).of(l.getUUID()));
        } catch (LinkageError | RuntimeException ex) { RailMap.LOG.warn("[IR Extras] {}: {}", wiredName(), ex.toString()); }
    }

    /** four times a second: readings, lamps and screen lines (l / u null = nothing linked or dead) */
    protected abstract void refresh(Locomotive l, Cab7Data.Unit u);

    /** watts drawn from the supply while live */
    protected abstract double watts();

    /** the screen lines d1..dN on the model */
    protected void lines(String... t) { for (int i = 0; i < t.length; i++) text("d" + (i + 1), t[i] == null ? "" : cut(t[i].toUpperCase(Locale.ROOT), 30)); }

    static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }

    // ---- GUI screen ----------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Locomotive l = live() ? loco() : null;
        Scr s = screenPage(p, page, l, l == null ? null : Cab7Data.get(world).of(l.getUUID()));
        if (!live()) s.line("§c" + (powered() ? "No supply: " + mains.what : "No 12 V - the unit is dark"));
        else if (l == null) s.line("§7No locomotive within " + Cab7Config.reach + " blocks - park one alongside, or ride it and work a control");
        return s.build();
    }

    protected abstract Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u);

    @Override
    public String screenAction(EntityPlayer p, int page, String a) { return com.dogpound.railmap.controls.IControlled.operate(this, a, p); }

    // ---- console -------------------------------------------------------------------------------------------------
    @Override
    public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        Locomotive l = loco();
        return l == null ? "no locomotive in reach" : name(l) + " · " + state(l, Cab7Data.get(world).of(l.getUUID()));
    }

    protected abstract String state(Locomotive l, Cab7Data.Unit u);

    @Override
    public int wiredLamp() {
        if (term.burnt || !powered()) return 3;
        if (!live()) return 2;
        Cab7Data.Unit u = linked == null ? null : Cab7Data.get(world).peek(linked);
        if (u != null && (u.lcTrip || u.tmTrip != 0 || u.penalty || u.emgByUs || u.inj != 0)) return 3;
        return lastLoco.isEmpty() ? 2 : 1;
    }

    @Override
    public void gearInfo(Map<String, Object> m) {
        m.put("loco", lastLoco);
        Cab7Data.Unit u = linked == null ? null : Cab7Data.get(world).peek(linked);
        if (u != null) { m.put("mode", Cab7Data.MODES[Math.floorMod(u.mode, 5)]); m.put("notch", Cab7Data.NOTCH[Math.max(0, Math.min(10, u.notch))]); m.put("faults", u.inj | u.latched); }
    }

    // ---- save ----------------------------------------------------------------------------------------------------
    @Override protected final void store(NBTTagCompound t) { if (linked != null) t.setUniqueId("linked", linked); t.setString("lastLoco", lastLoco); storeMore(t); }
    @Override protected final void restore(NBTTagCompound t) { linked = t.hasUniqueId("linked") ? t.getUniqueId("linked") : null; lastLoco = t.getString("lastLoco"); restoreMore(t); }
    protected void storeMore(NBTTagCompound t) {}
    protected void restoreMore(NBTTagCompound t) {}

    public UUID linkedId() { return linked; }
    public String lastLoco() { return lastLoco; }
}
