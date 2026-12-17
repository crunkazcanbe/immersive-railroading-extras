package com.dogpound.railmap.ussigns;

import com.dogpound.railmap.settings.Setting;
import com.dogpound.railmap.settings.SettingsStore;
import com.dogpound.railmap.signal.Aspect;
import com.dogpound.railmap.signal.SignalRegistry;
import com.dogpound.railmap.signal.TileSignalMast;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fml.common.Loader;

import java.util.*;

/**
 * Signal-call radio (requested feature)"). On US railroads the crew calls every
 * signal over the radio: "Pride 4512 east, approach, milepost 52.3". Place this beside the track near a signal: each
 * Immersive Railroading locomotive that passes is called once, with the aspect of the signal facing it, its direction
 * and the milepost - in chat and spoken in everyone's radio (American voice). Stop and Restricting are called too, so a
 * dispatcher hears a train that is about to stand. Redstone out: 15 while the last call was Stop.
 */
public class TileSignalRadio extends TileEntity implements ITickable, com.dogpound.railmap.settings.ISettingsHolder {
    private static final boolean IR = Loader.isModLoaded("immersiverailroading");
    private final SettingsStore cfg = new SettingsStore(this);
    private final Map<UUID, Long> called = new HashMap<>();
    private String last = "";
    int output;

    @Override public String settingsTitle() { return "Signal Call Radio"; }
    @Override public SettingsStore settings() { return cfg; }

    @Override
    public List<Setting> settingDefs() {
        List<Setting> l = new ArrayList<>();
        l.add(Setting.text("Radio", "road", "Railroad (call sign)", "Said before the engine number", "PRIDE", 16));
        l.add(Setting.text("Radio", "mp", "Milepost", "Blank = worked out from the distance to the world centre", "", 10));
        l.add(Setting.num("Radio", "range", "Radio range", "Players this close hear the call", 256, 16, 4096, 16, "blocks"));
        l.add(Setting.bool("Radio", "voice", "Spoken", "The call is spoken in each player's radio", true));
        l.add(Setting.num("Detect", "near", "Trigger distance", "A locomotive this close to the radio is called", 6, 2, 16, 1, "blocks"));
        l.add(Setting.num("Detect", "look", "Signal search", "Signals this close count", 48, 8, 128, 8, "blocks"));
        l.add(Setting.info("Status", "Last call", last.isEmpty() ? "-" : last));
        return l;
    }

    String milepost() {
        String m = cfg.text("mp").trim();
        return m.isEmpty() ? String.format(Locale.ROOT, "%.1f", Math.sqrt((double) pos.getX() * pos.getX() + (double) pos.getZ() * pos.getZ()) / 1609.344) : m;
    }

    @Override
    public void update() {
        if (world.isRemote || !IR || world.getTotalWorldTime() % 10 != 3) return;
        try { look(); } catch (LinkageError | RuntimeException ignored) { }
    }

    private void look() {
        long now = world.getTotalWorldTime();
        called.values().removeIf(t -> now - t > 20 * 60);
        double cx = pos.getX() + 0.5, cz = pos.getZ() + 0.5, near = cfg.num("near");
        cam72cam.mod.world.World w = cam72cam.mod.world.World.get(world);
        for (cam72cam.immersiverailroading.entity.Locomotive loco : w.getEntities(cam72cam.immersiverailroading.entity.Locomotive.class)) {
            cam72cam.mod.math.Vec3d p = loco.getPosition();
            if (Math.abs(p.y - pos.getY()) > 4 || (p.x - cx) * (p.x - cx) + (p.z - cz) * (p.z - cz) > near * near) continue;
            cam72cam.mod.math.Vec3d v = loco.getVelocity();
            double vl = Math.sqrt(v.x * v.x + v.z * v.z);
            if (vl < 1e-3 || called.containsKey(loco.getUUID())) continue;
            called.put(loco.getUUID(), now);
            call(loco, v.x / vl, v.z / vl);
        }
    }

    private void call(cam72cam.immersiverailroading.entity.Locomotive loco, double dx, double dz) {
        TileSignalMast best = null;
        double bd = Double.MAX_VALUE, look = cfg.num("look");
        for (TileSignalMast m : SignalRegistry.masts(world.provider.getDimension())) {
            if (m.isInvalid()) continue;
            double ox = m.getPos().getX() + 0.5 - pos.getX() - 0.5, oz = m.getPos().getZ() + 0.5 - pos.getZ() - 0.5;
            double ahead = ox * dx + oz * dz, d2 = ox * ox + oz * oz;
            EnumFacing f = m.facing();
            if (d2 > look * look || ahead < -4 || f.getXOffset() * dx + f.getZOffset() * dz > -0.3) continue;   // ahead of the train, facing it
            if (d2 < bd) { bd = d2; best = m; }
        }
        String dir = Math.abs(dx) > Math.abs(dz) ? dx > 0 ? "east" : "west" : dz > 0 ? "south" : "north";
        String num = loco.getDefinition().name().replaceAll(".*?(\\d+)\\D*$", "$1");
        if (!num.matches("\\d+")) num = String.valueOf(Math.abs(loco.getUUID().hashCode()) % 9000 + 1000);
        String road = cfg.text("road").trim();
        Aspect a = best == null ? null : best.shownAspect();
        String aspect = a == null ? "no signal" : a == Aspect.DARK ? "dark signal" : a.label.toLowerCase(Locale.ROOT);
        String plate = best == null ? "" : best.settings().text("plate").trim();
        String chat = road + " " + num + " " + dir + ", " + aspect + (plate.isEmpty() ? "" : " at signal " + plate) + ", milepost " + milepost() + ".";
        last = chat;
        boolean stop = a != null && (a.isStop() || a == Aspect.DARK);
        TextFormatting col = stop ? TextFormatting.RED : a == Aspect.CLEAR ? TextFormatting.GREEN : TextFormatting.YELLOW;
        UsRail.radio(world, pos, chat, UsRail.speakable(road.toLowerCase(Locale.ROOT) + " " + spellNumber(num) + " " + dir + "bound, " + aspect + ", milepost " + milepost()), cfg.num("range"), col, cfg.bool("voice"));
        int o = stop ? 15 : 0;
        if (o != output) { output = o; world.notifyNeighborsOfStateChange(pos, getBlockType(), false); }
        markDirty();
    }

    /** "4512" -> "45 12" the way crews read engine numbers */
    static String spellNumber(String n) { return n.length() == 4 ? n.substring(0, 2) + " " + n.substring(2) : n; }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound t) { super.writeToNBT(t); cfg.write(t); t.setString("last", last); t.setByte("out", (byte) output); return t; }
    @Override public void readFromNBT(NBTTagCompound t) { super.readFromNBT(t); cfg.read(t); last = t.getString("last"); output = t.getByte("out"); }
}
