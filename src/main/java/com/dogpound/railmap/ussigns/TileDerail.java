package com.dogpound.railmap.ussigns;

import com.dogpound.railmap.settings.Setting;
import com.dogpound.railmap.settings.SettingsStore;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ITickable;
import net.minecraft.util.SoundCategory;
import net.minecraft.world.World;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.Loader;

import java.util.*;

/**
 * A working hand-thrown derail (requested feature). Lever ON = the derail block lies on the rail: any Immersive Railroading
 * car or locomotive that rolls over it is put on the ground through IR's own wreck system (derailed at walking pace,
 * tipped when it hits it fast). Lever OFF = swung clear, trains pass. Redstone: a rising signal lifts it clear, a
 * falling one puts it back on (so a dispatcher or a switch machine can work it); the hand lever works between.
 * PTC knows a derail that is ON (auto/Wayside): protected locomotives stop short of it - the cars it catches are the
 * ones rolling away on their own, which is what real derails are for.
 */
public class TileDerail extends TileEntity implements ITickable, com.dogpound.railmap.settings.ISettingsHolder {
    public static final Map<Integer, Set<TileDerail>> ALL = new HashMap<>();
    private static final boolean IR = Loader.isModLoaded("immersiverailroading");

    private final SettingsStore cfg = new SettingsStore(this);
    private int caught;
    boolean powered;
    private boolean warned;
    private static boolean whitelisted;

    /** IR stock smashes any block it touches unless it is on IR's TrainsIgnoreBlocks list: put the derail on it (once) */
    private static void whitelist() {
        whitelisted = true;
        try {
            String id = "irextras:derail_device";
            String[] l = cam72cam.immersiverailroading.Config.ConfigDamage.TrainsIgnoreBlocks;
            if (java.util.Arrays.asList(l).contains(id)) return;
            String[] n = java.util.Arrays.copyOf(l, l.length + 1);
            n[l.length] = id;
            cam72cam.immersiverailroading.Config.ConfigDamage.TrainsIgnoreBlocks = n;
            java.lang.reflect.Field f = cam72cam.immersiverailroading.util.BlockUtil.class.getDeclaredField("whitelist");
            f.setAccessible(true);
            f.set(null, null);   // IR rebuilds its cached list on next use
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            com.dogpound.railmap.RailMap.LOG.warn("[irextras] could not add the derail to IR's TrainsIgnoreBlocks: {}", e.toString());
        }
    }   // last redstone level seen (edges work the derail)
    private String last = "";

    public boolean onRail() { IBlockState s = world.getBlockState(pos); return s.getBlock() instanceof BlockDerail && s.getValue(BlockDerail.ON); }
    public boolean reportsToPtc() { return cfg.bool("ptc"); }

    @Override public String settingsTitle() { return "Derail"; }
    @Override public SettingsStore settings() { return cfg; }

    @Override
    public List<Setting> settingDefs() {
        List<Setting> l = new ArrayList<>();
        l.add(Setting.num("Derail", "reach", "Reach", "How close to the derail a car's centre must pass (the derail sits beside the track)", 3, 2, 5, 1, "blocks"));
        l.add(Setting.num("Derail", "tip", "Tips over above", "Faster than this the car goes over on its side", 25, 5, 120, 5, "km/h"));
        l.add(Setting.bool("Derail", "ptc", "Reported to PTC", "A wayside unit tells PTC when it is ON: protected trains stop short", true));
        l.add(Setting.info("Status", "Position", world != null && onRail() ? "ON the rail (derailing)" : "OFF (clear)"));
        l.add(Setting.info("Status", "Cars caught", String.valueOf(caught)));
        l.add(Setting.info("Status", "Last", last.isEmpty() ? "-" : last));
        return l;
    }

    @Override
    public void update() {
        if (world.isRemote || !IR) return;
        if (!whitelisted) whitelist();
        if (!onRail()) return;
        try { catchCars(); } catch (LinkageError | RuntimeException e) { if (!warned) { warned = true; com.dogpound.railmap.RailMap.LOG.warn("[irextras] derail at {} failed: {}", pos, e.toString()); } }
    }

    private void catchCars() {
        double cx = pos.getX() + 0.5, cz = pos.getZ() + 0.5, reach = Math.max(1, cfg.num("reach"));
        cam72cam.mod.world.World w = cam72cam.mod.world.World.get(world);
        for (cam72cam.immersiverailroading.entity.EntityMoveableRollingStock s : w.getEntities(cam72cam.immersiverailroading.entity.EntityMoveableRollingStock.class)) {
            if (s.wreck != 0) continue;
            cam72cam.mod.math.Vec3d p = s.getPosition();
            double d2 = (p.x - cx) * (p.x - cx) + (p.z - cz) * (p.z - cz);
            double kmh = Math.abs(s.getCurrentSpeed().metric());
            double half;   // the car's head end reaches the derail long before its middle does (IR also smashes blocks it hits)
            try { half = s.getDefinition().getLength(s.gauge) / 2; } catch (RuntimeException e) { half = 6; }
            cam72cam.mod.math.Vec3d v = s.getVelocity();
            double vl = Math.sqrt(v.x * v.x + v.z * v.z);
            if (Math.abs(p.y - pos.getY()) > 3 || vl < 1e-4) continue;
            double ox = cx - p.x, oz = cz - p.z, along = (ox * v.x + oz * v.z) / vl, side = Math.abs(ox * v.z - oz * v.x) / vl;
            if (side > reach || along < -half || along > half + 1) continue;   // beside this car's track, its head end at or past the derail
            if (kmh < 0.3) continue;                       // a car standing on it stays put until it moves
            int sev = kmh >= cfg.num("tip") ? 2 : 1;      // 1 derailed (wheels on the ground), 2 tipped
            String name = s.getDefinition().name();
            cam72cam.immersiverailroading.wreck.Wrecks.forceWreck(s, sev, "ran over a derail at " + Math.round(kmh) + " km/h");
            caught++;
            last = name + " at " + Math.round(kmh) + " km/h";
            world.playSound(null, pos, PackSounds.ev("machine.clunk"), SoundCategory.BLOCKS, 1.2f, 0.6f);
            com.dogpound.railmap.alarm.Recorder.event(world, "DERAIL at " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " put " + last + " on the ground");
            markDirty();
        }
    }

    /** the hand lever */
    public String toggle() {
        set(!onRail());
        return onRail() ? "§eDerail ON the rail - cars that roll here go on the ground" : "§aDerail OFF - clear for trains";
    }

    void set(boolean on) {
        IBlockState s = world.getBlockState(pos);
        if (!(s.getBlock() instanceof BlockDerail) || s.getValue(BlockDerail.ON) == on) return;
        world.setBlockState(pos, s.withProperty(BlockDerail.ON, on), 3);
        world.playSound(null, pos, PackSounds.ev("lever_clack"), SoundCategory.BLOCKS, 1f, on ? 0.8f : 1f);
    }

    @Override public boolean shouldRefresh(World w, BlockPos p, IBlockState o, IBlockState n) { return o.getBlock() != n.getBlock(); }

    @Override public void onLoad() { if (world != null && !world.isRemote) ALL.computeIfAbsent(world.provider.getDimension(), d -> new HashSet<>()).add(this); }
    @Override public void invalidate() { super.invalidate(); drop(); }
    @Override public void onChunkUnload() { super.onChunkUnload(); drop(); }
    private void drop() { if (world != null && !world.isRemote) { Set<TileDerail> s = ALL.get(world.provider.getDimension()); if (s != null) s.remove(this); } }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound t) { super.writeToNBT(t); cfg.write(t); t.setInteger("caught", caught); t.setString("last", last); t.setBoolean("pw", powered); return t; }
    @Override public void readFromNBT(NBTTagCompound t) { super.readFromNBT(t); cfg.read(t); caught = t.getInteger("caught"); last = t.getString("last"); powered = t.getBoolean("pw"); }

}
