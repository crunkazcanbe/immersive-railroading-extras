package com.dogpound.railmap.auto;

import com.dogpound.railmap.server.StationData;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Command twins of the map's Lines / Driverless buttons (command blocks, showcase builds, tests):
 *  /irextras autoline <line> <station|station|...>  ·  /irextras autoline list
 *  /irextras auto <line|shuttle|off> [line] [maxKmh] [dwellSeconds]  (nearest loco within 64 blocks) */
public final class AutoCommand {
    private AutoCommand() {}

    private static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    private static Long station(World w, String name) {
        for (Map.Entry<Long, String> e : StationData.get(w).names().entrySet())
            if (e.getValue().equalsIgnoreCase(name.trim().replace('_', ' '))) return e.getKey();
        return null;
    }

    /** true = handled */
    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length < 2) return false;
        if (a[0].equalsIgnoreCase("autoline")) {
            RailwayData d = RailwayData.get(w);
            if (a[1].equalsIgnoreCase("list")) {
                if (d.lines().isEmpty()) say(s, "§7No lines yet");
                for (RailwayData.Line l : d.lines().values()) say(s, "§b" + l.name + "§7: " + l.stations.size() + " stops");
                say(s, "§7Stations: " + String.join(", ", StationData.get(w).names().values()));
                return true;
            }
            if (!s.canUseCommand(2, "irextras")) { say(s, "§cNeeds op."); return true; }
            if (a.length < 3) { say(s, "§cUsage: /irextras autoline <line> <station|station|...> (use _ for spaces)"); return true; }
            List<Long> st = new ArrayList<>();
            for (String n : String.join(" ", java.util.Arrays.copyOfRange(a, 2, a.length)).split("\\|")) {
                Long p = station(w, n);
                if (p == null) { say(s, "§cNo station called '" + n.trim() + "'"); return true; }
                st.add(p);
            }
            d.saveLine(a[1].replace('_', ' '), st);
            say(s, "§aLine " + a[1].replace('_', ' ') + " saved with " + st.size() + " stops");
            return true;
        }
        if (!a[0].equalsIgnoreCase("auto")) return false;
        if (!s.canUseCommand(2, "irextras")) { say(s, "§cNeeds op."); return true; }
        cam72cam.mod.world.World cw = cam72cam.mod.world.World.get(w);
        net.minecraft.util.math.Vec3d at = s.getPositionVector();
        cam72cam.immersiverailroading.entity.Locomotive best = null;
        double bd = 64 * 64;
        for (cam72cam.immersiverailroading.entity.Locomotive l : cw.getEntities(cam72cam.immersiverailroading.entity.Locomotive.class)) {
            double dd = l.getPosition().distanceToSquared(new cam72cam.mod.math.Vec3d(at.x, at.y, at.z));
            if (dd < bd) { bd = dd; best = l; }
        }
        if (best == null) { say(s, "§cNo loco within 64 blocks."); return true; }
        RailwayData d = RailwayData.get(w);
        String mode = a[1].toLowerCase();
        if (mode.equals("off")) { Autopilot.release(w, best.getUUID()); d.removeTrain(best.getUUID()); say(s, best.getDefinition().name() + " back to manual."); return true; }
        if (best instanceof cam72cam.immersiverailroading.entity.LocomotiveDiesel ld) ld.setTurnedOn(true);
        RailwayData.AutoTrain t = d.setTrain(best.getUUID());
        t.mode = mode.startsWith("s") ? RailwayData.Mode.SHUTTLE : mode.startsWith("o") ? RailwayData.Mode.ON_CALL : RailwayData.Mode.LINE;
        if (a.length > 2) t.line = a[2].replace('_', ' ');
        if (a.length > 3) t.maxKmh = Math.max(5, Math.min(200, Integer.parseInt(a[3])));
        if (a.length > 4) t.dwellSeconds = Math.max(5, Math.min(600, Integer.parseInt(a[4])));
        t.index = 0;
        if (t.label.isEmpty()) t.label = Autopilot.label(t, best);
        d.markDirty();
        say(s, "§a" + t.label + " (" + best.getDefinition().name() + "): " + t.mode.label + (t.line.isEmpty() ? "" : " on " + t.line) + ", max " + t.maxKmh + " km/h");
        return true;
    }
}
