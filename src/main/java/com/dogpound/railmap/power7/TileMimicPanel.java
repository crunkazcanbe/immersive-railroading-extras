package com.dogpound.railmap.power7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.Permits;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Substation Mimic Panel (batch 7 #35): a wall-standing one-line diagram of a REAL network. The busbar strip lights when
 * the linked bus is live; eight breaker bays each show CLOSED (red) / OPEN (green) / TRIPPED (amber flashing), the
 * feeder line below lights when its side is energised, a white PTW lamp shows a permit-to-work or padlock holding it,
 * and a display shows the current through it.
 * <p>
 * Link it with the Signal Wrench: pick any grid block on the bus and click the BUS strip (or let AUTO FILL pick the
 * breakers on that bus), or pick a breaker and click a bay button. Operating is select-before-operate like real SCADA:
 * press the bay button (its SELECT lamp flashes for 15 s), then CLOSE / OPEN / RESET. Every command goes through the
 * breaker's own remote path - LOCAL / REMOTE key, padlocks, permits to work, earthing, relays and interlocks - so the
 * panel can never do what the switchgear would refuse. The operator AUTHORITY key must be ON. An annunciator (trip /
 * earth fault / overload / bus dead / permit) flashes until ACK, with the buzzer.
 */
public class TileMimicPanel extends P7Tile {
    static final int BAYS = 8;
    static final String[] ANN = {"an_trip", "an_ef", "an_ovl", "an_dead", "an_ptw", "an_comm"};
    static final String[] ANN_TXT = {"BREAKER TRIPPED", "EARTH FAULT", "OVERLOAD", "BUS DEAD", "PERMIT ISSUED", "BAY NOT LOADED"};
    final long[] bay = new long[BAYS];
    long bus = Long.MIN_VALUE;
    int sel = -1, selT;
    final boolean[] annOn = new boolean[ANN.length], annAck = new boolean[ANN.length];
    final byte[] lastState = new byte[BAYS];

    public TileMimicPanel() { super(new Supply(Elec.Level.DC48, Elec.Level.AC120, Elec.Level.AC240)); Arrays.fill(bay, Long.MIN_VALUE); Arrays.fill(lastState, (byte) -1); }

    @Override public String wiredName() { return "Mimic panel " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "panel supply: " + mains.what : bus == Long.MIN_VALUE ? "not linked to a bus" : "bus " + busText() + " · " + linked() + " bays"; }
    @Override public int wiredLamp() { if (!live()) return 3; for (int i = 0; i < ANN.length; i++) if (annOn[i] && !annAck[i]) return 2; return 1; }

    boolean auth() { return ctl.get("k_auth") == 1; }
    int linked() { int n = 0; for (long b : bay) if (b != Long.MIN_VALUE) n++; return n; }

    GridData.Net busNet(GridData d) {
        if (bus == Long.MIN_VALUE) { TileGrid g = touching(null); if (g == null) return null; return d.netOf(g.getPos()); }
        return d.netOf(BlockPos.fromLong(bus));
    }

    static boolean live(GridData.Net n) { return n != null && n.level != null && n.problem.isEmpty(); }

    String busText() {
        GridData.Net n = busNet(GridData.get(world));
        if (n == null) return "-";
        return (n.level == null ? "legacy" : n.level.label) + (live(n) ? " LIVE" : " DEAD");
    }

    /** the network on the far side of a breaker from the bus (the bus itself when it is closed) */
    static GridData.Net feederNet(GridData d, long b, GridData.Net busN) {
        BlockPos p = BlockPos.fromLong(b);
        GridData.Net any = null;
        for (EnumFacing f : EnumFacing.values()) {
            GridData.Net n = d.netOf(p.offset(f));
            if (n == null) continue;
            if (busN == null || n.id != busN.id) return n;
            any = n;
        }
        return any;
    }

    /** breakers on (or bounding) the bus network, nearest-first by position: what AUTO FILL puts in the bays */
    static List<Long> breakersOn(GridData d, GridData.Net busN) {
        List<Long> out = new ArrayList<>();
        if (busN == null) return out;
        for (Map.Entry<Long, GridData.Node> e : d.nodes().entrySet()) {
            if (e.getValue().kind != GridKind.BREAKER) continue;
            boolean on = e.getValue().net == busN.id;
            BlockPos p = BlockPos.fromLong(e.getKey());
            for (EnumFacing f : EnumFacing.values()) { if (on) break; GridData.Net n = d.netOf(p.offset(f)); on = n != null && n.id == busN.id; }
            if (on) out.add(e.getKey());
        }
        out.sort(Comparator.comparingLong((Long l) -> BlockPos.fromLong(l).getX()).thenComparingLong(l -> BlockPos.fromLong(l).getZ()));
        return out;
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        GridData d = GridData.get(world);
        GridData.Node n = d.node(pick);
        if (n == null) return "§cThat is not part of a grid network";
        if (control.equals("bus") || control.equals("buslink")) { bus = pick.toLong(); event("BUS linked to " + n.kind.label + " at " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who)); controlsChanged(); return "§aBus linked: " + busText(); }
        if (control.length() == 2 && control.charAt(0) == 'b' && Character.isDigit(control.charAt(1))) {
            int i = control.charAt(1) - '1';
            if (i < 0 || i >= BAYS) return null;
            if (n.kind != GridKind.BREAKER) return "§cA bay shows a Circuit Breaker - that is a " + n.kind.label;
            bay[i] = pick.toLong(); lastState[i] = n.breaker;
            event("BAY " + (i + 1) + " linked to breaker " + pick.getX() + "," + pick.getY() + "," + pick.getZ());
            controlsChanged();
            return "§aBay " + (i + 1) + " = breaker at " + pick.getX() + " " + pick.getY() + " " + pick.getZ();
        }
        return null;
    }

    int autoFill() {
        GridData d = GridData.get(world);
        List<Long> l = breakersOn(d, busNet(d));
        Arrays.fill(bay, Long.MIN_VALUE);
        for (int i = 0; i < Math.min(BAYS, l.size()); i++) { bay[i] = l.get(i); GridData.Node n = d.nodes().get(l.get(i)); lastState[i] = n == null ? -1 : n.breaker; }
        return Math.min(BAYS, l.size());
    }

    @Override
    protected void serverTick() {
        if (selT > 0 && --selT == 0) sel = -1;
        if (age % 10 != 4) return;
        if (age % 20 == 4) mainsTick(live() ? 180 : 0);
        boolean on = live();
        GridData d = GridData.get(world);
        GridData.Net busN = busNet(d);
        boolean busLive = live(busN);
        boolean[] cond = new boolean[ANN.length];
        double mw = 0;
        for (int i = 0; i < BAYS; i++) {
            String k = String.valueOf(i + 1);
            if (bay[i] == Long.MIN_VALUE) { put("c" + k, false); put("o" + k, false); put("t" + k, 0); put("f" + k, false); put("w" + k, false); put("sel" + k, false); text("a" + k, ""); continue; }
            GridData.Node n = d.nodes().get(bay[i]);
            BlockPos bp = BlockPos.fromLong(bay[i]);
            if (n == null || n.kind != GridKind.BREAKER) { bay[i] = Long.MIN_VALUE; event("BAY " + k + " breaker removed - bay cleared"); continue; }
            GridData.Net fn = feederNet(d, bay[i], busN);
            boolean fLive = live(fn);
            boolean loaded = world.isBlockLoaded(bp);
            TileGrid g = loaded && world.getTileEntity(bp) instanceof TileGrid tg ? tg : null;
            boolean held = !Permits.closeBlocked(world, bp).isEmpty() || g != null && !g.loto().isEmpty();
            if (n.breaker != lastState[i] && lastState[i] >= 0)
                event(String.format(Locale.ROOT, "BAY %s %s -> %s%s", k, st(lastState[i]), st(n.breaker), n.breaker == 2 && !n.lastTrip.isEmpty() ? " (" + n.lastTrip + ")" : ""));
            lastState[i] = n.breaker;
            cond[0] |= n.breaker == 2;
            cond[4] |= held;
            cond[5] |= !loaded;
            if (fn != null) { cond[1] |= fn.efAmps != 0; cond[2] |= fn.lastSecond > 0 && n.amps > 0 && n.rating > 0 && fn.lastSecond / 20.0 > n.rating * 0.9; }
            put("c" + k, on && n.breaker == 0); put("o" + k, on && n.breaker == 1); put("t" + k, on && n.breaker == 2 ? 1 : 0);
            put("f" + k, on && fLive); put("w" + k, on && held); put("sel" + k, on && sel == i);
            text("a" + k, on ? String.format(Locale.ROOT, "%.0f", n.amps) : "");
            if (n.breaker == 0 && fn != null && busN != null && fn.id != busN.id) mw += fn.pW;
        }
        if (busN != null) { cond[3] = !busLive; cond[1] |= busN.efAmps != 0; }
        boolean newAlarm = false;
        for (int i = 0; i < ANN.length; i++) {
            if (cond[i] && !annOn[i]) { annAck[i] = false; newAlarm = true; }
            annOn[i] = cond[i];
            put(ANN[i], !on ? 0 : cond[i] ? annAck[i] ? 2 : 1 : 0);
        }
        if (newAlarm && on) for (int i = 0; i < ANN.length; i++) if (annOn[i] && !annAck[i]) note("ANNUNCIATOR " + ANN_TXT[i]);
        boolean unacked = false;
        for (int i = 0; i < ANN.length; i++) unacked |= annOn[i] && !annAck[i];
        if (on && unacked && age % 80 == 4) PackSounds.play(world, pos, "alarm.annunciator", 0.6f, 1f);
        standing("trip", on && annOn[0] && !annAck[0], AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, "MIMIC " + at() + ": BREAKER TRIPPED on the bus " + busText());
        put("pwr", powered()); put("sup", on); put("bus", on && busLive); put("auth", on && auth());
        boolean src = false, tx = false, earth = false;
        if (busN != null) for (long p : busN.nodes) { GridData.Node n = d.nodes().get(p); if (n == null) continue; src |= n.kind.source() && n.feeding(); tx |= n.kind.converter(); earth |= n.kind == GridKind.EARTHING && n.earthOn; }
        if (busN != null) { src |= !busN.ins.isEmpty() && busLive; }
        put("src", on && src && busLive); put("tx", on && tx); put("earth", on && earth); put("buz", on && unacked);
        text("bkv", on && busN != null && busN.level != null ? String.format(Locale.ROOT, "%.2f", busN.level.volts * busN.puSource * busN.volt / 1000) : "");
        text("bmw", on && busN != null ? String.format(Locale.ROOT, "%.2f", Math.max(mw, busN.pW) / 1e6) : "");
        text("bhz", on && busN != null && busN.level != null && busN.level.ac ? String.format(Locale.ROOT, "%.2f", busN.level.hz * busN.hzPu) : "");
    }

    static String st(byte b) { return b == 0 ? "CLOSED" : b == 1 ? "OPEN" : b == 2 ? "TRIPPED" : "?"; }

    String operate(String what, EntityPlayer p) {
        String l = lockedOut(p); if (l != null) return l;
        if (!auth()) return "§eOperator AUTHORITY key is OFF";
        if (sel < 0) return "§eSELECT a bay first (press its bay button), then " + what.toUpperCase(Locale.ROOT) + " within 15 s";
        int i = sel;
        if (bay[i] == Long.MIN_VALUE) return "§cBay " + (i + 1) + " is not linked";
        BlockPos bp = BlockPos.fromLong(bay[i]);
        if (!world.isBlockLoaded(bp) || !(world.getTileEntity(bp) instanceof TileGrid g)) return "§cBay " + (i + 1) + ": breaker out of reach (chunk not loaded) - COMMS FAIL";
        String r = g.remote(what, "mimic panel " + at() + (p == null ? "" : " / " + p.getName()));
        sel = -1; selT = 0;
        if ("ok".equals(r)) {
            event("BAY " + (i + 1) + " " + what.toUpperCase(Locale.ROOT) + " by " + who(p) + " - executed");
            PackSounds.play(world, pos, "grid.relay_click", 0.8f, 1f);
            return "§aBay " + (i + 1) + ": " + what.toUpperCase(Locale.ROOT) + " executed";
        }
        note("BAY " + (i + 1) + " " + what.toUpperCase(Locale.ROOT) + " REFUSED: " + r);
        PackSounds.play(world, pos, "ui.beep_error", 0.6f, 1f);
        return "§cBay " + (i + 1) + " " + what + " refused: " + r;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.length() == 2 && id.charAt(0) == 'b' && Character.isDigit(id.charAt(1))) {
            int i = id.charAt(1) - '1';
            if (i < 0 || i >= BAYS) return null;
            if (bay[i] == Long.MIN_VALUE) return "§7Bay " + (i + 1) + " is not linked - pick a breaker with the Signal Wrench and click this bay, or AUTO FILL";
            if (!live()) return "§cPanel dead";
            sel = sel == i ? -1 : i; selT = sel < 0 ? 0 : 300;
            GridData.Node n = GridData.get(world).nodes().get(bay[i]);
            return sel < 0 ? "§7Selection cancelled" : "§bBay " + (i + 1) + " SELECTED (" + st(n == null ? -1 : n.breaker) + ") - CLOSE / OPEN / RESET within 15 s";
        }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "close": return operate("close", p);
            case "open": return operate("open", p);
            case "reset": return operate("reset", p);
            case "ack": { int n = 0; for (int i = 0; i < ANN.length; i++) if (annOn[i] && !annAck[i]) { annAck[i] = true; n++; } if (n > 0) note("ALARMS ACKNOWLEDGED by " + who(p)); return n == 0 ? "§7Nothing to acknowledge" : "§aAcknowledged " + n; }
            case "fill": {
                if (!powered()) return "§cNo 12 V";
                int n = autoFill();
                event("AUTO FILL: " + n + " breakers on " + busText() + " by " + who(p));
                return n == 0 ? "§eNo breakers found on the bus - link the BUS strip with the Signal Wrench first" : "§aAuto fill: " + n + " bays";
            }
            case "bus", "buslink": return "§7The busbar strip: pick any grid block on the bus with the Signal Wrench and click here to link it";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Substation Mimic Panel " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : "§a" + busText(), page, "ONE-LINE", "ANNUNCIATOR", "LOG");
        GridData d = GridData.get(world);
        GridData.Net busN = busNet(d);
        switch (page) {
            case 1 -> {
                for (int i = 0; i < ANN.length; i++) s.line((annOn[i] ? annAck[i] ? "§6■ " : "§c■ " : "§8□ ") + ANN_TXT[i] + (annOn[i] && !annAck[i] ? "  §c(unacknowledged)" : ""));
                s.button("ack", "ACKNOWLEDGE", Scr.AMBER);
            }
            case 2 -> logPage(s);
            default -> {
                if (busN == null) s.line("§eNot linked: Signal Wrench a block of the bus, click the BUS strip on the panel (or place it touching the switchgear)");
                else {
                    s.line(String.format(Locale.ROOT, "§%s━━━━━ BUS %s  %s  %.2f MW  %s ━━━━━", live(busN) ? "c" : "8", busN.level == null ? "legacy" : busN.level.label,
                            live(busN) ? "LIVE" : "DEAD " + busN.problem, busN.pW / 1e6, busN.utility ? "(utility)" : "(island)"));
                    for (int i = 0; i < BAYS; i++) {
                        if (bay[i] == Long.MIN_VALUE) { s.line("§8  ┃ bay " + (i + 1) + "  (spare)"); continue; }
                        GridData.Node n = d.nodes().get(bay[i]);
                        if (n == null) continue;
                        GridData.Net fn = feederNet(d, bay[i], busN);
                        BlockPos bp = BlockPos.fromLong(bay[i]);
                        String c = n.breaker == 0 ? "§c" : n.breaker == 1 ? "§a" : "§6";
                        String held = Permits.closeBlocked(world, bp);
                        s.line(String.format(Locale.ROOT, "%s  ┣[%s]%s bay %d  %-7s §7%5.0f A  feeder %s%s  §8@%d %d %d%s", sel == i ? "§b" : "§7", n.breaker == 0 ? "■" : "□", c, i + 1, st(n.breaker),
                                n.amps, live(fn) ? "§eLIVE" : "§8dead", fn != null && fn.level != null ? " " + fn.level.label : "", bp.getX(), bp.getY(), bp.getZ(),
                                held.isEmpty() ? "" : " §f[PTW]") + (n.breaker == 2 && !n.lastTrip.isEmpty() ? " §6" + n.lastTrip : ""));
                    }
                }
                for (int i = 0; i < BAYS; i++) if (bay[i] != Long.MIN_VALUE) s.button("b" + (i + 1), (sel == i ? "> " : "") + "BAY " + (i + 1), sel == i ? Scr.BLUE : Scr.GREY);
                s.button("close", "CLOSE", Scr.RED).button("open", "OPEN", Scr.GREEN).button("reset", "RESET", Scr.AMBER).button("fill", "AUTO FILL", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) { t.setLong("bus", bus); for (int i = 0; i < BAYS; i++) t.setLong("bay" + i, bay[i]); }
    @Override protected void restore(NBTTagCompound t) { bus = t.hasKey("bus") ? t.getLong("bus") : Long.MIN_VALUE; for (int i = 0; i < BAYS; i++) bay[i] = t.hasKey("bay" + i) ? t.getLong("bay" + i) : Long.MIN_VALUE; }
}
