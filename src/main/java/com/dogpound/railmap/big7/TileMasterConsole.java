package com.dogpound.railmap.big7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.api.Transport;
import com.dogpound.railmap.auto.Disruptions;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.grid.TileGrid;
import com.dogpound.railmap.industry.IndustryLink;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.wire.IWiredGear;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Master Railway Systems Engineering Console (batch 7 #120): the big desk that sees and works everything. SUBSYSTEM
 * picks GRID / RAIL / FACTORY / ALARMS / MAINTENANCE; PREV / NEXT steps through that subsystem's real items; the four
 * command keys under the legend displays then operate the selected item through its OWN controls:
 * <ul>
 *   <li>GRID - every circuit breaker: CLOSE / OPEN / RESET through the breaker's SCADA path (LOCAL/REMOTE key,
 *       relays, earths, interlocks, permits and padlocks all still apply);</li>
 *   <li>RAIL - every train and every line closure: HOLD a train (incident control closes 30 m round it) / RELEASE,
 *       CLEAR a closure;</li>
 *   <li>FACTORY - every factory reporting to the grid: step through its machine controls and OPERATE one;</li>
 *   <li>ALARMS - every standing alarm: ACK, SHELVE 30 min, ACK ALL;</li>
 *   <li>MAINTENANCE - every faulty wired gear (no 12 V, burnt out): step through its controls and OPERATE.</li>
 * </ul>
 * LOCATE (command key 4) gives the item's coordinates. Commands other than alarm handling need the AUTHORITY key.
 * The overview strip keeps all five live at once: grid MW, trains moving, factory kW, alarms, faults - each with lamps.
 */
public class TileMasterConsole extends P7Tile {
    static final String[] SUB = {"GRID", "RAIL", "FACTORY", "ALARMS", "MAINT"};
    static final String[][] CMD = {{"CLOSE", "OPEN", "RESET", "LOCATE"}, {"HOLD", "RELEASE", "CLEAR", "LOCATE"}, {"< CTRL", "CTRL >", "OPERATE", "LOCATE"},
            {"ACK", "SHELVE", "ACK ALL", "LOCATE"}, {"< CTRL", "CTRL >", "OPERATE", "LOCATE"}};

    static final class Item { String key, name, state; BlockPos at; int alarmId = -1, incident = -1; }

    final List<Item> items = new ArrayList<>();
    int sel;
    String selKey = "", ctlId = "";

    public TileMasterConsole() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Master console " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "supply: " + mains.what : SUB[sub()] + " · " + items.size() + " items"; }

    int sub() { return Math.min(4, ctl.get("s_sub")); }
    boolean auth() { return ctl.get("k_auth") == 1; }
    Item cur() { return sel >= 0 && sel < items.size() ? items.get(sel) : null; }

    // ---- the items of each subsystem ---------------------------------------------------------------------------------------
    void refresh() {
        List<Item> l = new ArrayList<>();
        switch (sub()) {
            case 0 -> {
                GridData d = GridData.get(world);
                List<Map.Entry<Long, GridData.Node>> es = new ArrayList<>(d.nodes().entrySet());
                es.sort(Comparator.comparingLong(Map.Entry::getKey));
                for (Map.Entry<Long, GridData.Node> e : es) {
                    GridData.Node n = e.getValue();
                    if (n.kind != GridKind.BREAKER) continue;
                    BlockPos p = BlockPos.fromLong(e.getKey());
                    GridData.Net net = d.netOf(p);
                    l.add(item("B" + e.getKey(), "BREAKER " + p.getX() + "," + p.getZ(), p,
                            String.format(Locale.ROOT, "%s %.0f A%s%s", n.breaker == 0 ? "CLOSED" : n.breaker == 1 ? "OPEN" : "TRIPPED", n.amps, net != null && net.level != null ? " " + net.level.label : "", n.breaker == 2 && !n.lastTrip.isEmpty() ? " " + n.lastTrip : "")));
                }
            }
            case 1 -> {
                for (Transport.Vehicle v : Transport.vehicles(world)) {
                    Item it = item("T" + v.id, "TRAIN " + (v.name.isEmpty() ? v.id : v.name), new BlockPos(v.x, v.y, v.z),
                            String.format(Locale.ROOT, "%.0f KM/H %s%s", v.speedKmh, v.line, Disruptions.isHeld(world.provider.getDimension(), v.uuid == null ? new UUID(0, 0) : v.uuid) ? " HELD" : ""));
                    l.add(it);
                }
                for (Disruptions.Incident in : Disruptions.incidents(world.provider.getDimension())) {
                    if (!in.blocking()) continue;
                    Item it = item("I" + in.id, "CLOSURE #" + in.id, new BlockPos(in.x, in.y, in.z), in.what + " " + in.phase.label + " " + in.held.size() + " HELD");
                    it.incident = in.id;
                    l.add(it);
                }
            }
            case 2 -> {
                for (IndustryLink.Load ld : IndustryLink.loads(world)) l.add(item("F" + ld.pos.toLong(), ld.name, ld.pos, String.format(Locale.ROOT, "%.0f KW %s %s", ld.kw, ld.state, ld.supply)));
            }
            case 3 -> {
                for (AlarmManager.Alarm a : AlarmManager.get(world).all()) {
                    if (!a.active && a.acked) continue;
                    Item it = item("A" + a.id, a.sev + " " + a.cat.name(), BlockPos.fromLong(a.pos), (a.acked ? "ACKED " : "NEW ") + a.text);
                    it.alarmId = a.id;
                    l.add(it);
                }
            }
            default -> {
                for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) {
                    if (!(t instanceof IWiredGear g) || t.isInvalid() || t == this) continue;
                    if (g.wiredLamp() != 3 && !g.term().burnt) continue;
                    l.add(item("M" + t.getPos().toLong(), g.wiredName(), t.getPos(), g.term().burnt ? "BURNT OUT - screwdriver" : g.gearState()));
                    if (l.size() >= 64) break;
                }
            }
        }
        items.clear(); items.addAll(l);
        sel = -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i).key.equals(selKey)) sel = i;
        if (sel < 0 && !items.isEmpty()) { sel = 0; selKey = items.get(0).key; ctlId = ""; }
    }

    static Item item(String key, String name, BlockPos at, String state) { Item i = new Item(); i.key = key; i.name = name.toUpperCase(Locale.ROOT); i.at = at; i.state = state.toUpperCase(Locale.ROOT); return i; }

    /** a machine's clickable controls (factory / maintenance subsystems) */
    IControlled machine(Item it) { return it != null && world.isBlockLoaded(it.at) && world.getTileEntity(it.at) instanceof IControlled m ? m : null; }

    List<Panel.C> clickable(IControlled m) { List<Panel.C> l = new ArrayList<>(); for (Panel.C c : m.layout().all.cs) if (!c.id.isEmpty() && c.clickable()) l.add(c); return l; }

    String stepCtl(int dir) {
        IControlled m = machine(cur());
        if (m == null) return "§7That machine has no working controls the console can reach";
        List<Panel.C> l = clickable(m);
        if (l.isEmpty()) return "§7No operable controls";
        int i = 0;
        for (int k = 0; k < l.size(); k++) if (l.get(k).id.equals(ctlId)) i = k + dir;
        ctlId = l.get(Math.floorMod(i, l.size())).id;
        return "§bControl: " + TileDeskModule.lbl(l.get(Math.floorMod(i, l.size())));
    }

    // ---- commands ----------------------------------------------------------------------------------------------------------
    String command(int k, EntityPlayer p) {
        String lo = lockedOut(p); if (lo != null) return lo;
        Item it = cur();
        if (k == 3) return it == null ? "§7Nothing selected" : "§b" + it.name + " §7at " + it.at.getX() + " " + it.at.getY() + " " + it.at.getZ();
        int s = sub();
        boolean stepOnly = (s == 2 || s == 4) && k < 2;
        if (s != 3 && !stepOnly && !auth()) return "§eAUTHORITY key is OFF";
        if (s == 3 && k == 2) { AlarmManager.get(world).ack(-1, who(p)); event("ALARMS: ACK ALL by " + who(p)); return "§aAll alarms acknowledged"; }
        if (it == null) return "§7Nothing selected - PREV / NEXT";
        String r;
        switch (s) {
            case 0 -> {
                if (k > 2) return null;
                if (!world.isBlockLoaded(it.at) || !(world.getTileEntity(it.at) instanceof TileGrid g)) return "§c" + it.name + ": out of reach - COMMS FAIL";
                String what = new String[]{"close", "open", "reset"}[k];
                r = g.remote(what, "master console " + at() + " / " + who(p));
                r = "ok".equals(r) ? "§a" + it.name + " " + what.toUpperCase(Locale.ROOT) + " executed" : "§c" + it.name + " " + what + " refused: " + r;
            }
            case 1 -> {
                if (k == 2) {
                    if (it.incident < 0) return "§7CLEAR works on a CLOSURE item";
                    r = Disruptions.forceClear(world, it.incident) ? "§a" + it.name + " cleared" : "§7Already clear";
                } else {
                    if (!it.key.startsWith("T")) return "§7HOLD / RELEASE work on a TRAIN item";
                    String key = "b7m:" + it.key;
                    if (k == 0) r = Disruptions.hold(world, key, "CONSOLE HOLD " + it.name, it.at.getX() + 0.5, it.at.getY(), it.at.getZ() + 0.5, 30) == null ? "§cIncident control is switched off" : "§6" + it.name + " held (line closed 30 m round it)";
                    else { Disruptions.release(world, key, "released by the master console"); r = "§a" + it.name + " released"; }
                }
            }
            case 3 -> {
                if (k == 0) { AlarmManager.get(world).ack(it.alarmId, who(p)); r = "§aAcknowledged"; }
                else { AlarmManager.get(world).shelve(it.alarmId, world.getTotalWorldTime() + 36000); r = "§eShelved 30 min"; }
            }
            default -> {
                if (k == 0) return stepCtl(-1);
                if (k == 1) return stepCtl(1);
                IControlled m = machine(it);
                if (m == null) return "§c" + it.name + ": no reachable controls";
                if (ctlId.isEmpty()) stepCtl(1);
                if (ctlId.isEmpty()) return "§7No operable controls";
                r = IControlled.operate(m, ctlId, p);
            }
        }
        event(SUB[s] + " " + CMD[s][k] + " " + it.name + " by " + who(p) + ": " + r.replaceAll("§.", ""));
        PackSounds.play(world, pos, r.startsWith("§c") ? "ui.beep_error" : "grid.relay_click", 0.7f, 1f);
        refresh();
        return r;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, sub()); return "";
            case "s_sub": ctl.set("s_sub", (ctl.get("s_sub") + 1) % SUB.length); selKey = ""; ctlId = ""; refresh(); return "§eSubsystem " + SUB[sub()];
            case "prev", "next", "first": {
                if (!live()) return "§cConsole dead";
                refresh();
                if (items.isEmpty()) return "§7No " + SUB[sub()] + " items";
                sel = id.equals("first") ? 0 : Math.floorMod(sel + (id.equals("next") ? 1 : -1), items.size());
                selKey = items.get(sel).key; ctlId = "";
                Item it = items.get(sel);
                return "§b" + it.name + " §7" + it.state;
            }
            case "c1", "c2", "c3", "c4": return command(id.charAt(1) - '1', p);
            default: return null;
        }
    }

    @Override
    protected void serverTick() {
        if (age % 20 == 8) mainsTick(live() ? 400 : 0);
        boolean on = live();
        if (on && age % (sub() == 4 ? 100 : 20) == 12) refresh();
        if (age % 10 != 2) return;
        Item it = cur();
        int s = sub();
        text("d_sub", on ? SUB[s] + " " + (items.isEmpty() ? "0" : sel + 1 + "/" + items.size()) : "");
        text("d_item", on ? it == null ? "NOTHING SELECTED" : it.name : "");
        text("d_state", on && it != null ? it.state : "");
        IControlled m = (s == 2 || s == 4) && on ? machine(it) : null;
        Panel.C c = m == null || ctlId.isEmpty() ? null : m.layout().control(ctlId);
        text("d_ctl", on && (s == 2 || s == 4) ? c == null ? "NO CONTROL PICKED" : TileDeskModule.lbl(c) + " = " + (c.positions.length > 0 ? IControlled.pos(c, m.controlValue(c.id)) : String.valueOf(m.controlValue(c.id))) : "");
        for (int k = 0; k < 4; k++) text("d_c" + (k + 1), on ? CMD[s][k] : "");
        for (int k = 0; k < 5; k++) put("ls" + k, on && s == k);
        // the overview strip: all five subsystems live at once
        if (age % 20 == 2) overview(on);
        put("pwr", powered()); put("sup", on); put("auth", on && auth());
    }

    private void overview(boolean on) {
        GridData d = GridData.get(world);
        double mw = 0; int trips = 0;
        for (GridData.Node n : d.nodes().values()) if (n.kind == GridKind.BREAKER && n.breaker == 2) trips++;
        for (GridData.Net net : d.nets()) mw += Math.max(0, net.pW) / 1e6;
        int moving = 0, held = 0;
        for (Transport.Vehicle v : Transport.vehicles(world)) if (v.speedKmh > 1) moving++;
        for (Disruptions.Incident in : Disruptions.incidents(world.provider.getDimension())) if (in.blocking()) held++;
        double kw = IndustryLink.industryKw(world);
        int alarms = 0, unacked = 0;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all()) if (a.active) { alarms++; if (!a.acked) unacked++; }
        int faults = 0;
        if (age % 100 == 2) { for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) if (t instanceof IWiredGear g && !t.isInvalid() && (g.wiredLamp() == 3 || g.term().burnt)) faults++; lastFaults = faults; }
        faults = lastFaults;
        put("g_mw", on ? (int) Math.round(Math.min(100, mw)) : 0); put("g_trn", on ? moving : 0); put("g_kw", on ? (int) Math.round(Math.min(1000, kw)) : 0);
        put("g_alm", on ? alarms : 0); put("g_flt", on ? faults : 0);
        put("o_grid", on && trips == 0); put("o_trip", on && trips > 0); put("o_hold", on && held > 0); put("o_rail", on && held == 0);
        put("o_fac", on && kw > 0); put("o_alm", on && unacked > 0); put("o_flt", on && faults > 0);
        text("d_ov0", on ? String.format(Locale.ROOT, "%.2f MW %d TRIP", mw, trips) : "");
        text("d_ov1", on ? moving + " MOVING " + held + " CLOSED" : "");
        text("d_ov2", on ? String.format(Locale.ROOT, "%.0f KW %d SITES", kw, IndustryLink.loads(world).size()) : "");
        text("d_ov3", on ? alarms + " ACTIVE " + unacked + " NEW" : "");
        text("d_ov4", on ? faults + " FAULTS" : "");
        if (on && unacked > 0 && age % 80 == 2) PackSounds.play(world, pos, "alarm.annunciator", 0.4f, 1.1f);
    }

    int lastFaults;

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        if (page != sub() && page >= 0 && page < SUB.length) { ctl.set("s_sub", page); selKey = ""; ctlId = ""; refresh(); controlsChanged(); }
        else if (page == SUB.length) { /* log */ }
        else refresh();
        Scr s = new Scr("Master Railway Systems Engineering Console " + at(), !live() ? "§cDEAD" : auth() ? "§aAUTHORITY" : "§eVIEW ONLY", page, "GRID", "RAIL", "FACTORY", "ALARMS", "MAINT", "LOG");
        if (page == SUB.length) { logPage(s); return s.build(); }
        int from = Math.max(0, Math.min(sel - 6, items.size() - 14));
        for (int i = from; i < Math.min(items.size(), from + 14); i++) {
            Item it = items.get(i);
            s.line((i == sel ? "§b> " : "§7  ") + it.name + "  §f" + it.state + " §8@" + it.at.getX() + " " + it.at.getZ());
        }
        if (items.isEmpty()) s.line("§8No " + SUB[sub()] + " items");
        if (page == 2 || page == 4) {
            IControlled m = machine(cur());
            if (m != null) { Panel.C c = m.layout().control(ctlId); s.line("§7Control: " + (c == null ? "none picked (< CTRL / CTRL >)" : TileDeskModule.lbl(c))); }
        }
        s.button("prev", "< PREV", Scr.GREY).button("next", "NEXT >", Scr.GREY);
        int[] col = {Scr.RED, Scr.GREEN, Scr.AMBER, Scr.BLUE};
        for (int k = 0; k < 4; k++) s.button("c" + (k + 1), CMD[sub()][k], col[k]);
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) { t.setString("sel", selKey); t.setString("ctl", ctlId); }
    @Override protected void restore(NBTTagCompound t) { selKey = t.getString("sel"); ctlId = t.getString("ctl"); }
}
