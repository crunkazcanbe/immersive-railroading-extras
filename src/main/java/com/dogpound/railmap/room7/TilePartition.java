package com.dogpound.railmap.room7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Network Partition Controller (#15): the desk that splits the railway into dispatcher TERRITORIES (up to 8 on its
 * mimic). Each territory is a ground area with its own signed-on dispatcher (sign on / hand over at a Dispatcher
 * Handover Terminal), its own permit list (players allowed to work trains there besides the dispatcher) and its own
 * alarms (the ones raised inside it, acknowledged here by its dispatcher only). Inside a staffed territory the
 * regulation desk, recovery plans and priority policy only take orders from its dispatcher / permitted players.
 * ADMIN key: NEW (centred on the desk, SIZE knob; hold a renamed Name Tag to name it), CORNER A / CORNER B (where you
 * stand), DELETE, STAFF REQ (whether it alarms when unstaffed with trains running). 12 V + 120 / 240 V AC.
 */
public class TilePartition extends InfraTile implements PacketOps6.Screen {
    static final int[] SIZE = {32, 64, 128, 256, 512};

    public TilePartition() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Partition controller " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : Room7Data.get(world).territories.size() + " territories" + (sel() == null ? "" : " · " + sel().name); }
    @Override public int wiredLamp() { return !live() ? 3 : 1; }

    Room7Data.Territory sel() {
        List<Room7Data.Territory> l = Room7Data.get(world).territories;
        if (l.isEmpty()) return null;
        return l.get(Math.floorMod(ctl.get("s_terr"), Math.min(8, l.size())));
    }

    boolean admin() { return ctl.get("k_admin") == 1; }

    @Override
    protected void serverTick() {
        if (age % 20 != 3) return;
        mainsTick(live() ? 300 : 5);
        Room7Data d = Room7Data.get(world);
        boolean on = live();
        Map<Integer, List<com.dogpound.railmap.auto.RailwayData.AutoTrain>> by = Room7Ticker.byTerritory(world);
        for (int i = 0; i < 8; i++) {
            Room7Data.Territory t = i < d.territories.size() ? d.territories.get(i) : null;
            int v = 0;
            if (t != null && on) {
                boolean pend = d.pendingFor(t.id) != null, trains = !by.getOrDefault(t.id, Collections.emptyList()).isEmpty();
                v = pend ? 1 : t.dispatcher.isEmpty() ? (trains && t.needStaff ? 1 : 3) : 2;
            }
            put("t" + (i + 1), v);
        }
        put("pwr", powered()); put("sup", mains.ok); put("l_admin", powered() && admin());
        Room7Data.Territory t = sel();
        Room.Region r = t == null || !on ? null : Room.region(world, t);
        put("l_staffed", on && t != null && !t.dispatcher.isEmpty()); put("l_unst", on && t != null && t.dispatcher.isEmpty());
        put("l_alm", on && r != null && r.unacked > 0); put("l_pend", on && t != null && d.pendingFor(t.id) != null);
        text("d_name", t == null ? (on ? "NO TERRITORIES" : "") : t.name.toUpperCase(Locale.ROOT));
        text("d_disp", t == null ? "" : t.dispatcher.isEmpty() ? "UNSTAFFED" : "DISP " + t.dispatcher.toUpperCase(Locale.ROOT));
        text("d_bounds", t == null ? "" : t.bounds());
        text("d_stats", r == null ? "" : r.trains + " TRN " + r.alarms + " ALM " + t.permitted.size() + " PERM");
        text("d_size", SIZE[Math.floorMod(ctl.get("s_size"), SIZE.length)] + " M");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "k_admin": ctl.set("k_admin", admin() ? 0 : 1); return admin() ? "§eADMIN key in - territories can be changed" : "§7Admin key out";
            case "s_terr": return null;
            case "s_size": return null;
            default: break;
        }
        if (!powered()) return "§cNo 12 V";
        if (!live()) return "§cNo supply: " + mains.what;
        Room7Data d = Room7Data.get(world);
        Room7Data.Territory t = sel();
        switch (id) {
            case "ack_t": {
                if (t == null) return "§7No territory";
                if (p != null && !t.mayAct(p.getName()) && !p.canUseCommand(2, "irextras")) return "§cOnly " + t.name + "'s dispatcher (" + t.dispatcher + ") or permitted players acknowledge its alarms";
                int n = 0;
                for (AlarmManager.Alarm a : AlarmManager.get(world).all()) {
                    BlockPos q = BlockPos.fromLong(a.pos);
                    if (!a.acked && a.pos != 0 && t.contains(q.getX(), q.getZ())) { AlarmManager.get(world).ack(a.id, who(p)); n++; }
                }
                d.log(world, n + " alarms in " + t.name + " acknowledged by " + who(p), false);
                return "§7" + n + " alarms in " + t.name + " acknowledged";
            }
            default: break;
        }
        if (!admin()) return "§cInsert the ADMIN key first";
        int half = SIZE[Math.floorMod(ctl.get("s_size"), SIZE.length)] / 2;
        switch (id) {
            case "new": {
                if (d.territories.size() >= 8) return "§cThe mimic holds 8 territories - delete one first";
                String name = "TERRITORY " + (d.territories.size() + 1);
                if (p != null) { ItemStack h = p.getHeldItemMainhand(); if (h.getItem() == Items.NAME_TAG && h.hasDisplayName()) name = h.getDisplayName(); }
                Room7Data.Territory n = d.newTerritory(name, pos.getX() - half, pos.getZ() - half, pos.getX() + half, pos.getZ() + half);
                ctl.set("s_terr", d.territories.size() - 1);
                d.log(world, "Territory " + n.name + " created (" + n.bounds() + ") by " + who(p), true);
                return "§aTerritory " + n.name + " " + n.bounds() + " - set CORNER A / B where you stand to shape it";
            }
            case "corner_a": case "corner_b": {
                if (t == null || p == null) return "§7Select a territory and stand where the corner goes";
                if (id.equals("corner_a")) { t.x1 = (int) Math.floor(p.posX); t.z1 = (int) Math.floor(p.posZ); } else { t.x2 = (int) Math.floor(p.posX); t.z2 = (int) Math.floor(p.posZ); }
                d.markDirty();
                d.log(world, "Territory " + t.name + " reshaped to " + t.bounds() + " by " + who(p), true);
                return "§a" + t.name + ": " + t.bounds();
            }
            case "del": {
                if (t == null) return "§7No territory";
                if (!t.dispatcher.isEmpty() && p != null && !t.dispatcher.equalsIgnoreCase(p.getName()) && !p.canUseCommand(2, "irextras")) return "§c" + t.dispatcher + " is signed on there - they must sign off first";
                d.territories.remove(t);
                for (Room7Data.Report r : d.reports) if (r.terr == t.id && r.pending()) r.withdrawn = true;
                A7.set(world, "room7:terr:" + t.id + ":unstaffed", false, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR, "", pos);
                A7.set(world, "room7:terr:" + t.id + ":handover", false, AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MINOR, "", pos);
                d.markDirty();
                d.log(world, "Territory " + t.name + " deleted by " + who(p), true);
                ctl.set("s_terr", 0);
                return "§eTerritory " + t.name + " deleted";
            }
            case "staff": {
                if (t == null) return "§7No territory";
                t.needStaff = !t.needStaff; d.markDirty();
                return t.needStaff ? "§e" + t.name + " must be staffed while trains run (alarms otherwise)" : "§7" + t.name + " may run unstaffed";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Room7Data d = Room7Data.get(world);
        Room7Data.Territory t = sel();
        Scr s = new Scr("Network Partition Controller", admin() ? "§eADMIN" : "§7locked", page, "TERRITORIES", "DETAIL", "PERMISSIONS", "ALARMS");
        switch (page) {
            case 1 -> {
                if (t == null) { s.line("§7No territory selected"); break; }
                Room.Region r = Room.region(world, t);
                s.line("§f§l" + t.name + "   §7" + t.bounds() + "  (" + t.area() + " m²)");
                s.line("§7Dispatcher: §f" + (t.dispatcher.isEmpty() ? "§cnone - unstaffed" : t.dispatcher + " since " + com.dogpound.railmap.alarm.Recorder.clock(world, t.since)) + (r.pending ? "  §ehandover pending" : ""));
                s.line("§7Permitted: §f" + (t.permitted.isEmpty() ? "nobody else" : String.join(", ", t.permitted)) + "   §7staff required: §f" + (t.needStaff ? "yes" : "no"));
                s.line("§7Trains: §f" + r.trains + " (" + r.moving + " moving, " + r.held + " held, " + r.late + " late)   §7incidents: §f" + r.incidents + "   §7" + Room.power(r));
                for (Map.Entry<String, String> e : r.lines.entrySet()) s.line("  §f" + e.getKey() + "  " + Room.code(e.getValue()) + e.getValue());
                for (String n : r.notes) s.line("  §c" + n);
                s.button("corner_a", "CORNER A HERE", Scr.BLUE).button("corner_b", "CORNER B HERE", Scr.BLUE).button("staff", "STAFF REQ", Scr.GREY).button("del", "DELETE", Scr.RED);
            }
            case 2 -> {
                if (t == null) { s.line("§7No territory selected"); break; }
                s.line("§7" + t.name + " - dispatcher §f" + (t.dispatcher.isEmpty() ? "none" : t.dispatcher) + "§7; permitted: §f" + (t.permitted.isEmpty() ? "nobody" : String.join(", ", t.permitted)));
                s.line("§7Only the dispatcher (or an admin) may permit players. Online players near the desk:");
                int n = 0;
                for (EntityPlayer o : world.playerEntities) {
                    if (o.getDistanceSq(pos) > 48 * 48 || n >= 8) continue;
                    boolean has = t.permitted.contains(o.getName());
                    s.button((has ? "rev:" : "perm:") + o.getName(), (has ? "REVOKE " : "PERMIT ") + TileRegDesk.trim(o.getName(), 10), has ? Scr.RED : Scr.GREEN);
                    n++;
                }
            }
            case 3 -> {
                if (t == null) { s.line("§7No territory selected"); break; }
                int n = 0;
                for (AlarmManager.Alarm a : AlarmManager.get(world).all()) {
                    BlockPos q = BlockPos.fromLong(a.pos);
                    if (a.pos == 0 || !t.contains(q.getX(), q.getZ()) || !a.active && a.acked) continue;
                    s.line((a.acked ? "§7" : a.sev == AlarmManager.Sev.CRITICAL || a.sev == AlarmManager.Sev.MAJOR ? "§c" : "§e") + a.sev + " " + a.text + (a.acked ? " (acked " + a.ackBy + ")" : ""));
                    n++;
                }
                if (n == 0) s.line("§a" + t.name + ": no alarms");
                s.button("ack_t", "ACK " + TileRegDesk.trim(t.name, 10), Scr.AMBER);
            }
            default -> {
                Map<Integer, List<com.dogpound.railmap.auto.RailwayData.AutoTrain>> by = Room7Ticker.byTerritory(world);
                for (int i = 0; i < d.territories.size(); i++) {
                    Room7Data.Territory x = d.territories.get(i);
                    s.line(String.format(Locale.ROOT, "%sT%d %-16s §7%-24s §f%-12s §7%d trains", x == t ? "§b> " : "§f", i + 1, TileRegDesk.trim(x.name, 16), x.bounds(),
                            x.dispatcher.isEmpty() ? "§cUNSTAFFED" : x.dispatcher, by.getOrDefault(x.id, Collections.emptyList()).size()));
                }
                s.line("§7Outside every territory: §f" + by.getOrDefault(0, Collections.emptyList()).size() + " trains");
                if (d.territories.isEmpty()) s.line("§8No territories: insert the ADMIN key, pick a SIZE, press NEW");
                s.button("k_admin", admin() ? "ADMIN OUT" : "ADMIN IN", Scr.AMBER).button("new", "NEW", Scr.GREEN).button("s_terr", "SELECT NEXT", Scr.GREY).button("s_size", "SIZE", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("perm:") || a.startsWith("rev:")) {
            Room7Data.Territory t = sel();
            if (t == null || p == null) return null;
            if (!(t.dispatcher.isEmpty() ? admin() : t.dispatcher.equalsIgnoreCase(p.getName())) && !p.canUseCommand(2, "irextras")) return "§cOnly " + (t.dispatcher.isEmpty() ? "an admin (ADMIN key)" : t.dispatcher) + " may change " + t.name + "'s permits";
            String n = a.substring(a.indexOf(':') + 1);
            Room7Data d = Room7Data.get(world);
            if (a.startsWith("perm:")) t.permitted.add(n); else t.permitted.remove(n);
            d.markDirty();
            d.log(world, n + (a.startsWith("perm:") ? " PERMITTED in " : " permit REVOKED in ") + t.name + " by " + who(p), true);
            return "§a" + n + (a.startsWith("perm:") ? " permitted in " : " revoked from ") + t.name;
        }
        return IControlled.operate(this, a, p);
    }

    @Override protected void store(NBTTagCompound t) {}
    @Override protected void restore(NBTTagCompound t) {}
}
