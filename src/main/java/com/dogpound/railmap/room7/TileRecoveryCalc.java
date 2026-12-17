package com.dogpound.railmap.room7;

import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;

import java.util.*;

/**
 * Timetable Recovery Calculator (#14): the planner's console with a strip printer. Knobs: MARGIN (recovery allowance
 * the revised plan may use), CONN HOLD (longest a connecting train may wait for its feeder), SHORT-TURN (OFF / SUGGEST /
 * APPLY for trains later than the limit) and HORIZON (stops ahead). CALC forecasts every driverless line train
 * three ways (booked / as running / revised - see Recovery); the screen COMPAREs them (late trains, total and worst
 * delay, connections kept) and lists the revised departures. AUTHORISE key + APPLY puts the plan on the trains; CLEAR
 * withdraws it; PRINT gives you the revised timetable as a book. A forecast older than a minute is STALE. 12 V + 120/240 V.
 */
public class TileRecoveryCalc extends InfraTile implements PacketOps6.Screen {
    static final int[] MARGIN = {0, 3, 5, 8, 10, 15, 20}, CONN = {0, 60, 120, 180, 300}, HOR = {3, 5, 8};
    static final String[] ST = {"OFF", "SUGGEST", "APPLY"};
    transient Recovery.Result last;

    public TileRecoveryCalc() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Recovery calculator " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : last == null ? "idle" : (fresh() ? "forecast " : "STALE forecast ") + last.trains.size() + " trains" + (Room7Data.get(world).planLive(world.getTotalWorldTime()) ? " · PLAN IN FORCE" : ""); }
    @Override public int wiredLamp() { return !live() ? 3 : last != null && !fresh() ? 2 : 1; }

    int margin() { return MARGIN[Math.floorMod(ctl.get("s_margin"), MARGIN.length)]; }
    int conn() { return CONN[Math.floorMod(ctl.get("s_conn"), CONN.length)]; }
    int st() { return Math.floorMod(ctl.get("s_st"), ST.length); }
    int hor() { return HOR[Math.floorMod(ctl.get("s_hor"), HOR.length)]; }
    boolean fresh() { return last != null && world.getTotalWorldTime() - last.at < 1200; }

    @Override
    protected void serverTick() {
        if (age % 20 != 11) return;
        mainsTick(live() ? 160 : 4);
        Room7Data d = Room7Data.get(world);
        boolean on = powered(), plan = d.planLive(world.getTotalWorldTime());
        put("pwr", on); put("sup", mains.ok);
        put("l_ok", on && fresh()); put("l_stale", on && last != null && !fresh()); put("l_applied", on && plan); put("l_auth", on && ctl.get("k_auth") == 1);
        put("l_conn", on && last != null && last.keptAsRun < last.conns.size()); put("l_block", on && last != null && last.blocks > 0);
        if (last == null || !live()) {
            text("d_late", live() ? "PRESS CALC" : ""); text("d_delay", ""); text("d_conn", ""); put("g_rec", 0);
        } else {
            text("d_late", "LATE " + last.lateAsRun + " > " + last.lateRev);
            text("d_delay", String.format(Locale.ROOT, "DELAY %.1f > %.1f MIN", last.sumAsRun / 60, last.sumRev / 60));
            text("d_conn", "CONN " + last.keptAsRun + "/" + last.conns.size() + " > " + last.keptRev + "/" + last.conns.size());
            put("g_rec", last.sumAsRun <= 0 ? 100 : (int) Math.round(100 * (1 - last.sumRev / last.sumAsRun)));
        }
        text("d_plan", plan ? "PLAN " + d.recovering.size() + " TRN " + d.conn.size() + " CONN" : "NO PLAN");
        text("d_set", margin() + "% " + conn() + "S " + ST[st()] + " " + hor());
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "k_auth": ctl.set("k_auth", ctl.get("k_auth") == 1 ? 0 : 1); return ctl.get("k_auth") == 1 ? "§eAUTHORISE - APPLY is live" : "§7Authorise key off";
            case "ack": return "§7" + A7.ack(world, "room7:", who(p)) + " control room alarms acknowledged";
            default: break;
        }
        if (!powered()) return "§cNo 12 V";
        if (!live()) return "§cNo supply: " + mains.what;
        switch (id) {
            case "calc": {
                last = Recovery.compute(world, margin(), conn(), st(), hor());
                PackSounds.play(world, pos, "ui.beep_ok", 0.5f, 1.1f);
                return "§aForecast: " + last.trains.size() + " trains, " + last.conns.size() + " connections, " + last.blocks + " blocked stretches - late " + last.lateAsRun + " -> " + last.lateRev;
            }
            case "apply": {
                if (ctl.get("k_auth") != 1) return "§cTurn the AUTHORISE key first";
                if (!fresh()) return "§cForecast missing or STALE - press CALC first";
                String no = Regulation.denied(world, p, pos.getX(), pos.getZ(), "recovery plan");
                if (no != null) return no;
                ctl.set("k_auth", 0);
                PackSounds.play(world, pos, "grid.relay_click", 0.8f, 1f);
                return "§a" + Recovery.apply(world, last, who(p));
            }
            case "clear": {
                String no = Regulation.denied(world, p, pos.getX(), pos.getZ(), "recovery plan withdrawal");
                return no != null ? no : Recovery.clear(world, who(p));
            }
            case "print": {
                if (p == null) return "§7Print at the calculator";
                if (!fresh()) return "§cNothing to print - CALC first";
                p.inventory.addItemStackToInventory(book());
                PackSounds.play(world, pos, "ui.paper", 0.6f, 1f);
                Recorder.event(world, "Revised timetable printed at " + pos.getX() + "," + pos.getZ() + " by " + who(p));
                return "§aRevised timetable printed";
            }
            default: return null;
        }
    }

    ItemStack book() {
        List<String> pages = new ArrayList<>();
        StringBuilder pg = new StringBuilder("REVISED TIMETABLE\n" + Recorder.clock(world, last.at) + "\nmargin " + last.margin + "%, hold " + last.connHoldMax + " s\n\nlate " + last.lateAsRun + " -> " + last.lateRev + "\nconn " + last.keptAsRun + " -> " + last.keptRev + " of " + last.conns.size());
        pages.add(pg.toString());
        for (Recovery.Train t : last.trains) {
            pg = new StringBuilder(t.label + " (" + t.line + ")\n" + t.late + " s late" + (t.shortTurn ? " SHORT-TURN" : "") + "\n");
            int n = 0;
            for (Recovery.Stop s : t.stops) {
                if (n++ >= 10) break;
                pg.append(TileRegDesk.trim(s.name, 9)).append(' ').append(Recorder.clock(world, last.at + (long) (s.revised * 20))).append(String.format(Locale.ROOT, " %+d\n", Math.round(s.revised - s.booked)));
            }
            pages.add(pg.toString());
        }
        ItemStack b = new ItemStack(Items.WRITTEN_BOOK);
        NBTTagCompound t = new NBTTagCompound();
        t.setString("title", "Revised Timetable");
        t.setString("author", "Recovery Calc");
        NBTTagList l = new NBTTagList();
        for (String s : pages) l.appendTag(new NBTTagString(ITextComponent.Serializer.componentToJson(new TextComponentString(s))));
        t.setTag("pages", l);
        b.setTagCompound(t);
        return b;
    }

    String clk(double secsFromCalc) { return Recorder.clock(world, last.at + (long) (secsFromCalc * 20)); }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Room7Data d = Room7Data.get(world);
        Scr s = new Scr("Timetable Recovery Calculator", last == null ? "§7no forecast" : fresh() ? "§aFRESH " + Recorder.clock(world, last.at) : "§eSTALE", page, "COMPARE", "REVISED", "CONNECTIONS", "PLAN");
        if (last == null && page < 3) {
            s.line("§7Set the knobs (margin " + margin() + " %, connection hold " + conn() + " s, short-turn " + ST[st()] + ", " + hor() + " stops) and press CALC.");
            s.button("calc", "CALC", Scr.GREEN);
            return s.build();
        }
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§7%-12s %-10s %8s %8s %8s", "TRAIN / STOP", "", "BOOKED", "AS RUN", "REVISED"));
                for (Recovery.Train t : last.trains) {
                    s.line("§b" + t.label + " §7(" + t.line + ", " + t.cls.shortName + ") " + t.late + " s late" + (t.shortTurn ? " §6SHORT-TURN" : "") + (t.hold > 0 ? " §e+" + Math.round(t.hold) + " s conn hold" : ""));
                    for (Recovery.Stop sp : t.stops)
                        s.line(String.format(Locale.ROOT, "  §f%-20s §7%8s %s%8s %s%8s%s", TileRegDesk.trim(sp.name, 20), clk(sp.booked), sp.asRun - sp.booked > 60 ? "§c" : "§a", clk(sp.asRun),
                                sp.revised - sp.booked > 60 ? "§e" : "§a", clk(sp.revised), (sp.blocked ? " §cBLOCKED" : "") + (sp.turned ? " §6TURN" : "")));
                }
                s.button("calc", "RECALC", Scr.GREEN).button("print", "PRINT", Scr.GREY);
            }
            case 2 -> {
                for (Recovery.Conn c : last.conns)
                    s.line(String.format(Locale.ROOT, "§f%-14s §7%s -> %s  as run %s  revised %s", TileRegDesk.trim(c.name, 14), c.feeder.label, c.onward.label, c.keptAsRun ? "§akept" : "§cMISSED",
                            c.keptRev ? (c.byHold ? "§ekept (hold " + Math.round(c.hold) + " s)" : "§akept") : "§cMISSED"));
                if (last.conns.isEmpty()) s.line("§8No interchanges in the horizon (two lines must share a stop, booked 40 s - 10 min apart)");
            }
            case 3 -> {
                long now = world.getTotalWorldTime();
                s.line("§7Plan in force: " + (d.planLive(now) ? "§aYES §7by " + d.planBy + " at " + Recorder.clock(world, d.planAt) + ", lapses " + Recorder.clock(world, d.planUntil) : "§fno"));
                s.line("§7Recovering trains: §f" + d.recovering.size() + "   §7connection holds: §f" + d.conn.size() + "   §7kept §a" + d.planKept + " §7missed §c" + d.planMissed);
                for (Room7Data.ConnHold h : d.conn) s.line("§7  hold at " + com.dogpound.railmap.auto.Autopilot.nameOf(com.dogpound.railmap.server.StationData.get(world), h.station) + " until " + Recorder.clock(world, h.until));
                s.button("k_auth", ctl.get("k_auth") == 1 ? "KEY OFF" : "AUTHORISE", Scr.AMBER).button("apply", "APPLY", Scr.GREEN).button("clear", "CLEAR PLAN", Scr.RED);
            }
            default -> {
                s.line("§7Forecast at §f" + Recorder.clock(world, last.at) + "§7: " + last.trains.size() + " trains, " + last.horizon + " stops ahead, " + last.blocks + " blocked stretches");
                s.line(String.format(Locale.ROOT, "§7%-26s §f%10s %10s", "", "AS RUNNING", "REVISED"));
                s.line(String.format(Locale.ROOT, "§7%-26s §c%10d §a%10d", "trains late (> " + Room7Config.lateS + " s)", last.lateAsRun, last.lateRev));
                s.line(String.format(Locale.ROOT, "§7%-26s §c%10.1f §a%10.1f", "total delay, min", last.sumAsRun / 60, last.sumRev / 60));
                s.line(String.format(Locale.ROOT, "§7%-26s §c%10.0f §a%10.0f", "worst delay, s", last.maxAsRun, last.maxRev));
                s.line(String.format(Locale.ROOT, "§7%-26s §c%10s §a%10s", "connections kept", last.keptAsRun + "/" + last.conns.size(), last.keptRev + "/" + last.conns.size()));
                int sts = 0;
                for (Recovery.Train t : last.trains) if (t.shortTurn) sts++;
                s.line("§7Short-turns " + (last.stMode == 2 ? "to apply" : "suggested") + ": §f" + sts + "   §7margin §f" + last.margin + " %   §7conn hold §f" + last.connHoldMax + " s");
                s.bar("RECOVERED", last.sumAsRun <= 0 ? 1 : Math.max(0, 1 - last.sumRev / last.sumAsRun), 1, 0x30A050, last.sumAsRun <= 0 ? "nothing late" : Math.round(100 * (1 - last.sumRev / last.sumAsRun)) + " % of the delay");
                s.button("calc", "RECALC", Scr.GREEN).button("k_auth", ctl.get("k_auth") == 1 ? "KEY OFF" : "AUTHORISE", Scr.AMBER).button("apply", "APPLY", Scr.GREEN).button("print", "PRINT", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return IControlled.operate(this, a, p); }
    @Override protected void store(NBTTagCompound t) {}
    @Override protected void restore(NBTTagCompound t) {}
}
