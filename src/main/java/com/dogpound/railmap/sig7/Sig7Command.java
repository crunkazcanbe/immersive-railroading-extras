package com.dogpound.railmap.sig7;

import cam72cam.immersiverailroading.library.SwitchState;
import cam72cam.mod.math.Vec3i;
import com.dogpound.railmap.newrail6.NR6Tile;
import com.dogpound.railmap.signal.Aspect;
import net.minecraft.command.ICommandSender;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * /irextras sig7 [list|selftest] · sig7 proving|release|detect|relays|curve|logger|commission [list|selftest] ·
 * sig7 curve calc KMH RATE ADH GRADE T (stopping distance). The gear does everything with its own buttons (or
 * /irextras press x y z id); these are for testing and inspection.
 */
public final class Sig7Command {
    private Sig7Command() {}

    static final String[] KINDS = {"proving", "release", "detect", "relays", "curve", "logger", "commission"};
    static final Class<?>[] TILES = {TileProvingRack.class, TileReleaseCabinet.class, TileDetectionPanel.class, TileRelayRoom.class, TileCurveCalc.class, TileSignalLogger.class, TileCommissioning.class};

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0 || !a[0].equalsIgnoreCase("sig7")) return false;
        String what = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        int k = Arrays.asList(KINDS).indexOf(what);
        String sub = k >= 0 ? (a.length > 2 ? a[2].toLowerCase(Locale.ROOT) : "list") : what;
        if (sub.equals("selftest")) {
            List<String> out = new ArrayList<>();
            for (String kind : k >= 0 ? new String[]{KINDS[k]} : KINDS) out.addAll(selfTest(kind));
            int fails = 0;
            for (String l : out) if (l.startsWith("§cFAIL")) fails++;
            String name = (k >= 0 ? KINDS[k] : "sig7").toUpperCase(Locale.ROOT);
            say(s, fails == 0 ? "§a§l" + name + " SELF-TEST PASSED§r§a (" + out.size() + " checks)" : "§c§l" + name + " SELF-TEST: " + fails + " FAILED");
            for (String l : out) say(s, l);
            return true;
        }
        if (k == 4 && sub.equals("calc") && a.length >= 8) {
            try {
                double kmh = Double.parseDouble(a[3]), rate = Double.parseDouble(a[4]), adh = Double.parseDouble(a[5]), g = Double.parseDouble(a[6]), t = Double.parseDouble(a[7]);
                double dec = Sig7.decel(rate, adh, g);
                say(s, String.format(Locale.ROOT, "§b%.0f km/h: a %.2f m/s2, stops in %.0f m (%.0f m of it reacting)", kmh, dec, Sig7.stopDist(kmh, dec, t), kmh / 3.6 * t));
            } catch (NumberFormatException e) { say(s, "§c/irextras sig7 curve calc KMH RATE ADHESION GRADE% REACTION_S"); }
            return true;
        }
        for (int i = 0; i < KINDS.length; i++) {
            if (k >= 0 && i != k) continue;
            List<?> l = NR6Tile.live(w, TILES[i]);
            say(s, "§b" + KINDS[i] + ": " + l.size() + " loaded");
            for (Object o : l) {
                Sig7Tile t = (Sig7Tile) o;
                BlockPos p = t.getPos();
                say(s, "§7  " + p.getX() + " " + p.getY() + " " + p.getZ() + " · " + t.gearState());
            }
        }
        return true;
    }

    static void say(ICommandSender s, String t) { s.sendMessage(new TextComponentString(t)); }

    static void check(List<String> out, String what, boolean ok) { out.add((ok ? "§aPASS §7" : "§cFAIL §7") + what); }

    static boolean near(double a, double b, double tol) { return Math.abs(a - b) <= tol; }

    public static List<String> selfTest(String kind) {
        List<String> o = new ArrayList<>();
        switch (kind) {
            case "proving" -> {
                check(o, "proving: CLEAR shown as commanded is proved", TileProvingRack.proves(Aspect.CLEAR, Aspect.CLEAR, false));
                check(o, "proving: commanded CLEAR but DARK is not proved", !TileProvingRack.proves(Aspect.CLEAR, Aspect.DARK, false));
                check(o, "proving: a failed lamp is never proved", !TileProvingRack.proves(Aspect.STOP, Aspect.STOP, true));
                check(o, "proving: a lit STOP is proved", TileProvingRack.proves(Aspect.STOP, Aspect.STOP, false));
                check(o, "proving: commanded DARK proves nothing", !TileProvingRack.proves(Aspect.DARK, Aspect.DARK, false));
                check(o, "proving: one lit unit draws 0.45 A", near(Sig7.lampAmps(Aspect.CLEAR, 1), 0.45, 1e-9));
                check(o, "proving: a flashing unit averages half", near(Sig7.lampAmps(Aspect.ADVANCE_APPROACH, 1), 0.225, 1e-9));
                check(o, "proving: dark draws nothing", Sig7.lampAmps(Aspect.DARK, 3) == 0);
                check(o, "proving: approach medium lights yellow + green on a two-head mast", Sig7.lamps(Aspect.APPROACH_MEDIUM, 2)[1] == 1 && Sig7.lamps(Aspect.APPROACH_MEDIUM, 2)[2] == 1);
                check(o, "proving: a three-head CLEAR lights green + two reds (1.35 A)", near(Sig7.lampAmps(Aspect.CLEAR, 3), 1.35, 1e-9));
            }
            case "release" -> {
                check(o, "release: cancel delays rise 30..180 s", TileReleaseCabinet.DELAY[0] == 30 && TileReleaseCabinet.DELAY[3] == 180);
                TileReleaseCabinet c = new TileReleaseCabinet();
                NBTTagCompound t = new NBTTagCompound(), m = new NBTTagCompound();
                m.setLong(String.valueOf(new BlockPos(5, 64, 7).toLong()), 123456L);
                t.setTag("timers", m);
                t.setInteger("err", 3);
                c.load7(t);
                NBTTagCompound back = new NBTTagCompound();
                c.save7(back);
                check(o, "release: a running time release survives a save (absolute world tick)", back.getCompoundTag("timers").getLong(String.valueOf(new BlockPos(5, 64, 7).toLong())) == 123456L);
                check(o, "release: the sealed emergency counter survives a save", back.getInteger("err") == 3);
            }
            case "detect" -> {
                check(o, "detect: position 2 is the turn road", Sig7.state(2) == SwitchState.TURN && Sig7.state(1) == SwitchState.STRAIGHT);
                check(o, "detect: names", Sig7.posName(0).equals("NO DET") && Sig7.posName(1).equals("NORMAL") && Sig7.posName(2).equals("REVERSE"));
                check(o, "detect: stroke limits 3 / 6 / 10 s", Arrays.equals(TileDetectionPanel.LIMIT, new int[]{3, 6, 10}));
                TileDetectionPanel d = new TileDetectionPanel();
                NBTTagCompound t = new NBTTagCompound();
                t.setIntArray("cmd", new int[]{2, 0, 1, 0});
                d.load7(t);
                check(o, "detect: the panel's command overrides where IR lies until met", d.commanded(0, 1) == 2 && d.commanded(1, 1) == 1 && d.commanded(2, 2) == 1);
            }
            case "relays" -> {
                boolean[] dead = TileRelayRoom.drive(null, true);
                check(o, "relays: no signal = every relay down", !dead[0] && !dead[1] && !dead[2] && !dead[3]);
                TileRelayRoom r = new TileRelayRoom();
                r.setPos(new BlockPos(10, 64, 10));
                r.coil[0][1] = true; r.coil[1][1] = true;
                r.faultS = 1; r.faultK = 1;
                check(o, "relays: a healthy picked contact reads under 0.1 ohm", r.ohms(0, 1) >= 0 && r.ohms(0, 1) < 0.1);
                check(o, "relays: the faulty picked contact reads tens of ohms", r.ohms(1, 1) >= 30);
                check(o, "relays: a dropped relay's front contact reads OPEN", r.ohms(2, 1) < 0);
                check(o, "relays: the four relays are TPR HR DR ECR", String.join(",", TileRelayRoom.NAMES).equals("TPR,HR,DR,ECR"));
            }
            case "curve" -> {
                double a = Sig7.decel(1.0, 1.0, 0);
                check(o, "curve: 1.0 m/s2 dry flat", near(a, 1.0, 1e-9));
                check(o, "curve: 100 km/h at 1.0 m/s2 stops in 386 m", near(Sig7.stopDist(100, 1.0, 0), 385.8, 0.1));
                check(o, "curve: 3 s reaction at 100 km/h adds 83 m", near(Sig7.stopDist(100, 1.0, 3) - Sig7.stopDist(100, 1.0, 0), 83.3, 0.1));
                check(o, "curve: permitted speed is the inverse of the stopping distance", near(Sig7.permitted(Sig7.stopDist(87, 0.7, 2), 0.7, 2), 87, 1e-6));
                check(o, "curve: the folded deceleration stops in the same distance", near(Sig7.stopDist(120, Sig7.folded(120, 0.8, 3), 0), Sig7.stopDist(120, 0.8, 3), 1e-6));
                check(o, "curve: uphill helps, downhill hurts", Sig7.decel(0.8, 1, 2) > 0.8 && Sig7.decel(0.8, 1, -2) < 0.8);
                check(o, "curve: ice cuts the brake rate to 30 %", near(Sig7.decel(1.0, TileCurveCalc.ADH[5], 0), 0.3, 1e-9));
                check(o, "curve: never below 0.05 m/s2 (steep downhill on ice)", Sig7.decel(0.5, 0.3, -8) == 0.05);
            }
            case "logger" -> {
                byte g = (byte) Aspect.CLEAR.ordinal(), r = (byte) Aspect.STOP.ordinal(), dk = (byte) (Aspect.DARK.ordinal() | 0x20);
                check(o, "logger: CLEAR to STOP fires the TO STOP trigger", TileSignalLogger.fires(2, g, r));
                check(o, "logger: STOP to CLEAR does not", !TileSignalLogger.fires(2, r, g));
                check(o, "logger: ANY CHANGE fires on any change, not on none", TileSignalLogger.fires(1, g, r) && !TileSignalLogger.fires(1, g, g));
                check(o, "logger: a lamp failing fires LAMP FAIL", TileSignalLogger.fires(3, r, dk));
                check(o, "logger: an unlinked channel never fires", !TileSignalLogger.fires(1, TileSignalLogger.NONE, r));
                check(o, "logger: letters G / R / D / .", TileSignalLogger.letter(g) == 'G' && TileSignalLogger.letter(r) == 'R' && TileSignalLogger.letter(dk) == 'D' && TileSignalLogger.letter(TileSignalLogger.NONE) == '.');
                check(o, "logger: 60 s at 20 samples a second", TileSignalLogger.BUF == 1200);
            }
            case "commission" -> {
                Map<Vec3i, SwitchState> a = new HashMap<>(), b = new HashMap<>(), c = new HashMap<>();
                Vec3i s1 = new Vec3i(1, 64, 1), s2 = new Vec3i(9, 64, 1);
                a.put(s1, SwitchState.STRAIGHT); b.put(s1, SwitchState.TURN); c.put(s1, SwitchState.STRAIGHT); c.put(s2, SwitchState.TURN);
                BlockPos e1 = new BlockPos(0, 64, 0), e2 = new BlockPos(30, 64, 0);
                check(o, "commission: a shared switch wanted the other way conflicts", TileCommissioning.conflict(e1, e2, a, b));
                check(o, "commission: a shared switch wanted the same way does not", !TileCommissioning.conflict(e1, e2, a, c));
                check(o, "commission: two routes from one entrance conflict", TileCommissioning.conflict(e1, e1, a, c));
                check(o, "commission: no shared switches - no conflict", !TileCommissioning.conflict(e1, e2, new HashMap<>(), c));
            }
            default -> { }
        }
        return o;
    }
}
