package com.dogpound.railmap.room7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.RailwayData;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.server.StationData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Train Regulation Desk (#12): a three-bay regulator's desk. Pick a driverless service with PREV / NEXT (its name, line,
 * class, next stop, lateness and orders on the desk displays and the delay gauge), then HOLD / REGULATE / SHORT-TURN /
 * CANCEL / RELEASE it - real orders the trains obey (Regulation). Knobs: PRIORITY (the selected train's traffic class,
 * AUTO = worked out), HEADWAY (the even gap REGULATE keeps), OVERTAKING (lets the priority policy hold slow trains for
 * faster ones) and RECOVERY MARGIN (how hard late regulated trains have their dwells cut). The REGULATOR STOP mushroom
 * holds every train in the desk's territory at its next stop; pull it out to let them go. Orders inside a staffed
 * territory need its dispatcher (or a permit) - see the Partition Controller. 12 V + 120 / 240 V AC; key DESK ON.
 */
public class TileRegDesk extends InfraTile implements PacketOps6.Screen {
    static final String[] PRIO = {"AUTO", "EMERG", "PASS", "MAIL", "PERISH", "FREIGHT"};
    static final int[] HW = {60, 90, 120, 180, 240, 300, 420, 600}, MARGIN = {0, 3, 5, 8, 10, 15, 20};
    UUID sel;
    /** trains the REGULATOR STOP mushroom held (released when it is pulled out) */
    final Set<UUID> stopHeld = new HashSet<>();

    public TileRegDesk() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Regulation desk " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : !on() ? "desk key OFF" : "on · " + trains().size() + " services" + (ctl.get("m_stop") == 1 ? " · REGULATOR STOP" : ""); }
    @Override public int wiredLamp() { return !live() ? 3 : ctl.get("m_stop") == 1 ? 2 : 1; }

    boolean on() { return live() && ctl.get("k_desk") == 1; }

    List<RailwayData.AutoTrain> trains() {
        List<RailwayData.AutoTrain> l = new ArrayList<>(RailwayData.get(world).trains().values());
        l.sort(Comparator.comparing(Regulation::label, String.CASE_INSENSITIVE_ORDER));
        return l;
    }

    RailwayData.AutoTrain selected() {
        List<RailwayData.AutoTrain> l = trains();
        if (l.isEmpty()) return null;
        for (RailwayData.AutoTrain a : l) if (a.loco.equals(sel)) return a;
        sel = l.get(0).loco;
        return l.get(0);
    }

    void step(int dir) {
        List<RailwayData.AutoTrain> l = trains();
        if (l.isEmpty()) return;
        int i = 0;
        for (int k = 0; k < l.size(); k++) if (l.get(k).loco.equals(sel)) i = k;
        sel = l.get(Math.floorMod(i + dir, l.size())).loco;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 7) return;
        mainsTick(live() ? (on() ? 420 : 60) : 5);
        Room7Data d = Room7Data.get(world);
        boolean on = powered();
        RailwayData.AutoTrain a = selected();
        put("pwr", on); put("sup", mains.ok); put("deskl", on());
        put("s_hw", Math.max(0, idx(HW, d.headwayS))); put("s_margin", Math.max(0, idx(MARGIN, d.marginPct))); put("s_ovt", d.overtake ? 1 : 0);
        Integer co = a == null ? null : d.classOverride.get(a.loco);
        put("s_prio", co == null ? 0 : co + 1);
        if (a == null || !on()) {
            for (String id : new String[]{"l_hold", "l_reg", "l_st", "l_canc", "l_late", "l_prio"}) put(id, false);
            put("g_delay", 0); put("g_hw", 0);
            text("d_train", on() ? "NO DRIVERLESS TRAINS" : ""); text("d_line", ""); text("d_next", ""); text("d_delay", ""); text("d_state", ""); text("d_orders", ""); text("d_cls", "");
        } else {
            Autopilot.Run r = Autopilot.run(a.loco);
            Locomotive l = Autopilot.find(world, a.loco);
            int late = Regulation.late(world, a.loco);
            Regulation.TClass c = Regulation.classOf(world, RailwayData.get(world), a, l);
            String st = r == null ? "NOT RUNNING" : r.status == null ? "" : r.status.toUpperCase(Locale.ROOT);
            put("l_hold", d.held.containsKey(a.loco)); put("l_reg", d.regulated.containsKey(a.loco)); put("l_st", d.shortTurn.containsKey(a.loco));
            put("l_canc", d.cancelled.containsKey(a.loco)); put("l_late", late > Room7Config.lateS); put("l_prio", st.contains("PRIORITY"));
            put("g_delay", Math.min(600, late));
            Long last = r == null ? null : Regulation.LAST_DEP.get(a.line + "|" + r.dwellStation + "|" + a.direction);
            put("g_hw", last == null ? 0 : (int) Math.min(600, (world.getTotalWorldTime() - last) / 20));
            text("d_train", Regulation.label(a).toUpperCase(Locale.ROOT));
            text("d_line", (a.line.isEmpty() ? a.mode.name() : a.line).toUpperCase(Locale.ROOT));
            text("d_next", r == null ? "" : ("NEXT " + r.nextStopName).toUpperCase(Locale.ROOT));
            text("d_delay", late > 0 ? "+" + late / 60 + ":" + String.format(Locale.ROOT, "%02d", late % 60) : "ON TIME");
            text("d_state", st.length() > 34 ? st.substring(0, 34) : st);
            String f = Regulation.flags(d, a.loco);
            text("d_orders", f.isEmpty() ? "NO ORDERS" : f);
            text("d_cls", c.shortName + (co == null ? " AUTO" : ""));
        }
        int unacked = 0;
        for (AlarmManager.Alarm al : AlarmManager.get(world).all()) if (al.key.startsWith("room7:") && !al.acked) unacked++;
        put("l_alm", on && unacked > 0);
        text("d_hw", d.headwayS + " S");
        // the REGULATOR STOP mushroom: keep every train in the desk's territory held
        if (ctl.get("m_stop") == 1 && on()) {
            Room7Data.Territory t = d.territoryAt(pos.getX(), pos.getZ());
            for (RailwayData.AutoTrain x : RailwayData.get(world).trains().values()) {
                Locomotive l = Autopilot.find(world, x.loco);
                if (l == null || t != null && !t.contains(l.getPosition().x, l.getPosition().z) || d.held.containsKey(x.loco)) continue;
                if (Regulation.classOf(world, RailwayData.get(world), x, l) == Regulation.TClass.EMERGENCY) continue;
                d.held.put(x.loco, "REGULATOR STOP " + pos.getX() + "," + pos.getZ());
                stopHeld.add(x.loco);
                d.markDirty();
            }
        }
        A7.set(world, "room7:regstop:" + pos.toLong(), ctl.get("m_stop") == 1 && on(), AlarmManager.Cat.CONSOLE, AlarmManager.Sev.MAJOR,
                "REGULATOR STOP at desk " + pos.getX() + "," + pos.getZ() + " - " + stopHeld.size() + " trains held at their next stops", pos);
    }

    static int idx(int[] a, int v) { for (int i = 0; i < a.length; i++) if (a[i] == v) return i; return -1; }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "k_desk": {
                ctl.set("k_desk", ctl.get("k_desk") == 1 ? 0 : 1);
                Room7Data.get(world).log(world, "Regulation desk " + pos.getX() + "," + pos.getZ() + " " + (ctl.get("k_desk") == 1 ? "ON" : "OFF") + " by " + who(p), true);
                return ctl.get("k_desk") == 1 ? "§aDesk ON" : "§7Desk OFF";
            }
            case "ack": return "§7" + A7.ack(world, "room7:", who(p)) + " control room alarms acknowledged";
            default: break;
        }
        if (!on()) return !powered() ? "§cNo 12 V" : !live() ? "§cNo supply: " + mains.what : "§7Turn the DESK key ON first";
        Room7Data d = Room7Data.get(world);
        RailwayData.AutoTrain a = selected();
        switch (id) {
            case "prev": step(-1); return a == null ? "§7No trains" : "§e" + Regulation.label(selected());
            case "next": step(1); return a == null ? "§7No trains" : "§e" + Regulation.label(selected());
            case "s_hw": {
                String no = Regulation.denied(world, p, pos.getX(), pos.getZ(), "headway change");
                if (no != null) return no;
                d.headwayS = HW[(Math.max(0, idx(HW, d.headwayS)) + 1) % HW.length]; d.markDirty(); ctl.set(id, idx(HW, d.headwayS));
                d.log(world, "Headway set to " + d.headwayS + " s by " + who(p), true);
                return "§eRegulation headway " + d.headwayS + " s";
            }
            case "s_margin": {
                String no = Regulation.denied(world, p, pos.getX(), pos.getZ(), "recovery margin change");
                if (no != null) return no;
                d.marginPct = MARGIN[(Math.max(0, idx(MARGIN, d.marginPct)) + 1) % MARGIN.length]; d.markDirty(); ctl.set(id, idx(MARGIN, d.marginPct));
                d.log(world, "Recovery margin set to " + d.marginPct + " % by " + who(p), true);
                return "§eRecovery margin " + d.marginPct + " %";
            }
            case "s_ovt": {
                String no = Regulation.denied(world, p, pos.getX(), pos.getZ(), "overtaking change");
                if (no != null) return no;
                d.overtake = !d.overtake; d.markDirty(); ctl.set(id, d.overtake ? 1 : 0);
                d.log(world, "Overtaking " + (d.overtake ? "ALLOWED" : "OFF") + " by " + who(p), true);
                return d.overtake ? "§aOvertaking allowed: priority policy may hold trains for faster ones" : "§7Overtaking OFF";
            }
            case "s_prio": {
                if (a == null) return "§7No train selected";
                Locomotive l = Autopilot.find(world, a.loco);
                if (l != null) { String no = Regulation.denied(world, p, l.getPosition().x, l.getPosition().z, "class change"); if (no != null) return no; }
                Integer co = d.classOverride.get(a.loco);
                int v = (co == null ? 0 : co + 1) + 1;
                if (v >= PRIO.length) d.classOverride.remove(a.loco); else d.classOverride.put(a.loco, v - 1);
                d.markDirty();
                ctl.set(id, v % PRIO.length);
                d.log(world, Regulation.label(a) + " class -> " + PRIO[v % PRIO.length] + " by " + who(p), true);
                return "§e" + Regulation.label(a) + " priority class " + PRIO[v % PRIO.length];
            }
            case "hold": return a == null ? "§7No train selected" : Regulation.order(world, p, a.loco, "HOLD");
            case "reg": return a == null ? "§7No train selected" : Regulation.order(world, p, a.loco, "REGULATE");
            case "sturn": return a == null ? "§7No train selected" : Regulation.order(world, p, a.loco, "SHORT");
            case "canc": return a == null ? "§7No train selected" : Regulation.order(world, p, a.loco, "CANCEL");
            case "rel": return a == null ? "§7No train selected" : Regulation.order(world, p, a.loco, "RELEASE");
            case "m_stop": {
                String no = Regulation.denied(world, p, pos.getX(), pos.getZ(), "REGULATOR STOP");
                if (no != null) return no;
                boolean in = ctl.get("m_stop") == 0;
                ctl.set("m_stop", in ? 1 : 0);
                if (!in) {
                    for (UUID u : stopHeld) if (d.held.getOrDefault(u, "").startsWith("REGULATOR STOP")) d.held.remove(u);
                    d.log(world, "REGULATOR STOP released at " + pos.getX() + "," + pos.getZ() + " by " + who(p) + " (" + stopHeld.size() + " trains)", true);
                    stopHeld.clear();
                    d.markDirty();
                    return "§aRegulator stop released";
                }
                d.log(world, "REGULATOR STOP pressed at " + pos.getX() + "," + pos.getZ() + " by " + who(p), true);
                return "§cREGULATOR STOP - every train in this territory will be held at its next stop";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Room7Data d = Room7Data.get(world);
        RailwayData data = RailwayData.get(world);
        StationData sd = StationData.get(world);
        RailwayData.AutoTrain a = selected();
        Scr s = new Scr("Train Regulation Desk " + pos.getX() + "," + pos.getZ(), on() ? "§aON" : "§cOFF", page, "TRAINS", "SELECTED", "REGULATION", "LOG");
        switch (page) {
            case 1 -> {
                if (a == null) { s.line("§7No driverless trains"); break; }
                Autopilot.Run r = Autopilot.run(a.loco);
                Locomotive l = Autopilot.find(world, a.loco);
                int late = Regulation.late(world, a.loco);
                s.line("§f§l" + Regulation.label(a) + "   §7line §f" + (a.line.isEmpty() ? a.mode.name() : a.line) + "   §7class §f" + Regulation.classOf(world, data, a, l).name());
                s.line("§7Status: §f" + (r == null ? "not running" : r.status));
                s.line("§7Next stop: §f" + (r == null ? "?" : r.nextStopName) + (r != null && r.metresToStop >= 0 ? "  §7(" + Math.round(r.metresToStop) + " m)" : "") + "   §7speed §f" + (r == null ? 0 : Math.round(r.speedKmh)) + " km/h");
                s.line("§7Lateness: " + (late > Room7Config.lateS ? "§c" : "§a") + late + " s   §7orders: §f" + (Regulation.flags(d, a.loco).isEmpty() ? "none" : Regulation.flags(d, a.loco)));
                Room7Data.Territory t = l == null ? null : d.territoryAt(l.getPosition().x, l.getPosition().z);
                s.line("§7Territory: §f" + (t == null ? "none" : t.name + " (" + (t.dispatcher.isEmpty() ? "unstaffed" : t.dispatcher) + ")"));
                s.bar("LATE", Math.min(600, late), 600, late > 300 ? 0xC03020 : late > 60 ? 0xC09020 : 0x30A050, late + " s");
                s.button("prev", "< PREV", Scr.GREY).button("next", "NEXT >", Scr.GREY).button("hold", d.held.containsKey(a.loco) ? "UNHOLD" : "HOLD", Scr.AMBER).button("reg", "REGULATE", Scr.BLUE)
                        .button("sturn", "SHORT-TURN", Scr.BLUE).button("canc", "CANCEL", Scr.RED).button("rel", "RELEASE", Scr.GREEN).button("s_prio", "CLASS", Scr.GREY);
            }
            case 2 -> {
                s.line("§7Headway (REGULATE): §f" + d.headwayS + " s   §7recovery margin: §f" + d.marginPct + " %   §7overtaking: §f" + (d.overtake ? "ALLOWED" : "OFF"));
                s.line("§7Traffic priority policy: §f" + Regulation.MODES[d.activeMode] + (d.activeMode == 0 ? " (set it at the Traffic Priority Selector)" : "  " + policy(d.active)));
                s.line("§7Priority holds so far: §f" + d.priorityHolds);
                s.line("§7Held " + d.held.size() + "  regulated " + d.regulated.size() + "  short-turns " + d.shortTurn.size() + "  cancelled " + d.cancelled.size());
                s.line("§7Recovery plan: §f" + (d.planLive(world.getTotalWorldTime()) ? d.recovering.size() + " trains, " + d.conn.size() + " connection holds, by " + d.planBy : "none"));
                s.line("§7Regulator stop: " + (ctl.get("m_stop") == 1 ? "§cIN - " + stopHeld.size() + " trains held" : "§aout"));
                s.button("s_hw", "HEADWAY", Scr.BLUE).button("s_margin", "MARGIN", Scr.BLUE).button("s_ovt", "OVERTAKE", Scr.BLUE).button("ack", "ACK ALARMS", Scr.AMBER);
            }
            case 3 -> { for (String x : d.log) s.line("§7" + x); if (d.log.isEmpty()) s.line("§8(nothing yet)"); }
            default -> {
                s.line(String.format(Locale.ROOT, "§7%-14s %-10s %-6s %6s  %-14s %s", "TRAIN", "LINE", "CLASS", "LATE", "ORDERS", "STATUS"));
                for (RailwayData.AutoTrain x : trains()) {
                    Autopilot.Run r = Autopilot.run(x.loco);
                    int late = Regulation.late(world, x.loco);
                    s.line(String.format(Locale.ROOT, "%s%-14s §f%-10s %-6s %s%5ds  §e%-14s §7%s", x.loco.equals(sel) ? "§b> " : "§f", trim(Regulation.label(x), 14), trim(x.line, 10),
                            Regulation.classOf(world, data, x, Autopilot.find(world, x.loco)).shortName, late > Room7Config.lateS ? "§c" : "§a", late, trim(Regulation.flags(d, x.loco), 14), r == null ? "" : r.status));
                }
                if (data.trains().isEmpty()) s.line("§8No driverless trains (give a loco a line at the Control Center)");
                s.button("prev", "< PREV", Scr.GREY).button("next", "NEXT >", Scr.GREY).button("hold", "HOLD", Scr.AMBER).button("reg", "REGULATE", Scr.BLUE)
                        .button("sturn", "SHORT-TURN", Scr.BLUE).button("canc", "CANCEL", Scr.RED).button("rel", "RELEASE", Scr.GREEN).button("ack", "ACK", Scr.AMBER);
            }
        }
        return s.build();
    }

    static String trim(String s, int n) { return s == null ? "" : s.length() > n ? s.substring(0, n) : s; }

    static String policy(int[] lv) {
        Integer[] o = {0, 1, 2, 3, 4};
        Arrays.sort(o, (x, y) -> lv[y] - lv[x]);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 5; i++) { if (i > 0) b.append(lv[o[i]] == lv[o[i - 1]] ? "=" : ">"); b.append(Regulation.TClass.values()[o[i]].letter); }
        return b.toString();
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return IControlled.operate(this, a, p); }

    @Override protected void store(NBTTagCompound t) {
        if (sel != null) t.setString("sel", sel.toString());
        StringBuilder b = new StringBuilder();
        for (UUID u : stopHeld) b.append(u).append(',');
        t.setString("stopHeld", b.toString());
    }

    @Override protected void restore(NBTTagCompound t) {
        try { sel = t.hasKey("sel") ? UUID.fromString(t.getString("sel")) : null; } catch (IllegalArgumentException e) { sel = null; }
        stopHeld.clear();
        for (String s : t.getString("stopHeld").split(",")) if (!s.isEmpty()) try { stopHeld.add(UUID.fromString(s)); } catch (IllegalArgumentException ignored) {}
    }
}
