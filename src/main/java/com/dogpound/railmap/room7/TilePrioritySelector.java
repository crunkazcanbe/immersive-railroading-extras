package com.dogpound.railmap.room7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.auto.Autopilot;
import com.dogpound.railmap.auto.RailwayData;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.infra.InfraTile;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Traffic Priority Selector (#18): a wall cabinet with one five-way level knob per traffic class (EMERGENCY,
 * PASSENGER, MAIL, PERISHABLES, FREIGHT) and a policy MODE knob (OFF / STRICT / WEIGHTED - late trains climb / TIME OF
 * DAY - passenger first in the peaks, freight first at night). Turning knobs only STAGES a policy (amber STAGED lamp);
 * the AUTHORISE key + APPLY puts it in force for the whole railway (REVERT drops the staged one). The dispatcher
 * (Regulation) then holds a lower-ranked driverless train at its stop while a higher-ranked one closes on that stop,
 * when the regulation desk allows OVERTAKING. Class lamps: lit = a train of that class is running; flashing = it ranks
 * top right now. 12 V instrument (no mains).
 */
public class TilePrioritySelector extends InfraTile implements PacketOps6.Screen {
    static final String[] CLS = {"s_e", "s_p", "s_m", "s_r", "s_f"}, LAMP = {"l_e", "l_p", "l_m", "l_r", "l_f"};

    public TilePrioritySelector() { super(null); }

    @Override public String wiredName() { return "Traffic priority selector " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { Room7Data d = Room7Data.get(world); return !powered() ? "dark - no 12 V" : Regulation.MODES[d.activeMode] + " " + TileRegDesk.policy(d.active) + (staged(d) ? " · STAGED change waiting" : ""); }
    @Override public int wiredLamp() { return !powered() ? 3 : staged(Room7Data.get(world)) ? 2 : 1; }

    static boolean staged(Room7Data d) { return d.stagedMode != d.activeMode || !Arrays.equals(d.staged, d.active); }

    @Override
    protected void serverTick() {
        if (age % 20 != 9) return;
        Room7Data d = Room7Data.get(world);
        boolean on = powered(), blink = world.getTotalWorldTime() / 20 % 2 == 0;
        for (int i = 0; i < 5; i++) put(CLS[i], d.staged[i] - 1);
        put("s_mode", d.stagedMode);
        RailwayData data = RailwayData.get(world);
        boolean[] running = new boolean[5];
        for (RailwayData.AutoTrain a : data.trains().values()) {
            Locomotive l = Autopilot.find(world, a.loco);
            if (l != null) running[Regulation.classOf(world, data, a, l).ordinal()] = true;
        }
        double top = -1;
        int topC = -1;
        for (int i = 0; i < 5; i++) { double r = Regulation.rank(world, d, Regulation.TClass.values()[i], 0); if (running[i] && r > top) { top = r; topC = i; } }
        for (int i = 0; i < 5; i++) put(LAMP[i], on && running[i] && (i != topC || d.activeMode == 0 || blink));
        put("pwr", on); put("l_staged", on && staged(d) && blink); put("l_active", on && d.activeMode != 0); put("l_auth", on && ctl.get("k_auth") == 1);
        text("d_active", Regulation.MODES[d.activeMode] + " " + TileRegDesk.policy(d.active));
        text("d_staged", staged(d) ? "STAGED " + Regulation.MODES[d.stagedMode] + " " + TileRegDesk.policy(d.staged) : "NO CHANGE");
        text("d_holds", "HOLDS " + d.priorityHolds);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        Room7Data d = Room7Data.get(world);
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "k_auth": ctl.set("k_auth", ctl.get("k_auth") == 1 ? 0 : 1); return ctl.get("k_auth") == 1 ? "§eAUTHORISE - APPLY is live" : "§7Authorise key off";
            case "ack": return "§7" + A7.ack(world, "room7:", who(p)) + " control room alarms acknowledged";
            default: break;
        }
        if (!powered()) return "§cNo 12 V";
        for (int i = 0; i < 5; i++) if (id.equals(CLS[i])) {
            d.staged[i] = d.staged[i] % 5 + 1; d.markDirty(); ctl.set(id, d.staged[i] - 1);
            return "§e" + Regulation.TClass.values()[i].name() + " level " + d.staged[i] + " (staged - APPLY to put in force)";
        }
        switch (id) {
            case "s_mode": d.stagedMode = (d.stagedMode + 1) % 4; d.markDirty(); ctl.set(id, d.stagedMode); return "§ePolicy mode " + Regulation.MODES[d.stagedMode] + " (staged)";
            case "revert": System.arraycopy(d.active, 0, d.staged, 0, 5); d.stagedMode = d.activeMode; d.markDirty(); return "§7Staged changes dropped";
            case "apply": {
                if (ctl.get("k_auth") != 1) return "§cTurn the AUTHORISE key first";
                if (!staged(d)) return "§7Nothing staged";
                String no = Regulation.denied(world, p, pos.getX(), pos.getZ(), "priority policy change");
                if (no != null) return no;
                System.arraycopy(d.staged, 0, d.active, 0, 5); d.activeMode = d.stagedMode; d.policyBy = who(p); d.policyAt = world.getTotalWorldTime(); d.markDirty();
                ctl.set("k_auth", 0);
                PackSounds.play(world, pos, "grid.relay_click", 0.8f, 1f);
                d.log(world, "TRAFFIC PRIORITY policy " + Regulation.MODES[d.activeMode] + " " + TileRegDesk.policy(d.active) + " put in force by " + who(p), true);
                return "§aPolicy in force: " + Regulation.MODES[d.activeMode] + " " + TileRegDesk.policy(d.active);
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Room7Data d = Room7Data.get(world);
        Scr s = new Scr("Traffic Priority Selector", (d.activeMode == 0 ? "§7" : "§a") + Regulation.MODES[d.activeMode], page, "POLICY", "TRAINS", "LOG");
        switch (page) {
            case 1 -> {
                RailwayData data = RailwayData.get(world);
                List<Object[]> l = new ArrayList<>();
                for (RailwayData.AutoTrain a : data.trains().values()) {
                    Locomotive lo = Autopilot.find(world, a.loco);
                    Regulation.TClass c = Regulation.classOf(world, data, a, lo);
                    int late = Regulation.late(world, a.loco);
                    l.add(new Object[]{Regulation.rank(world, d, c, late), Regulation.label(a), c, late, Autopilot.run(a.loco)});
                }
                l.sort((x, y) -> Double.compare((double) y[0], (double) x[0]));
                s.line("§7Precedence order now (highest first):");
                for (Object[] o : l) s.line(String.format(Locale.ROOT, "§f%5.1f  §b%-16s §f%-12s §7%4d s late  %s", (double) o[0], o[1], ((Regulation.TClass) o[2]).name(), (int) o[3], o[4] == null ? "" : ((Autopilot.Run) o[4]).status));
                if (l.isEmpty()) s.line("§8No driverless trains");
            }
            case 2 -> { for (String x : d.log) if (x.contains("PRIORITY")) s.line("§7" + x); s.line("§8(priority holds and policy changes)"); }
            default -> {
                s.line("§7In force: §f" + Regulation.MODES[d.activeMode] + "  " + TileRegDesk.policy(d.active) + (d.policyBy.isEmpty() ? "" : "  §7by " + d.policyBy));
                s.line("§7Staged:   §f" + Regulation.MODES[d.stagedMode] + "  " + TileRegDesk.policy(d.staged) + (staged(d) ? "  §e(APPLY with the key to put in force)" : ""));
                s.line("§7Overtaking at the regulation desk: " + (d.overtake ? "§aALLOWED" : "§cOFF - the policy only ranks, it holds nothing"));
                s.line("§7Priority holds so far: §f" + d.priorityHolds + "   §7conflict range §f" + Room7Config.conflictRangeM + " m, §7longest hold §f" + Room7Config.maxOvertakeHoldS + " s");
                for (int i = 0; i < 5; i++) s.bar(Regulation.TClass.values()[i].name(), d.staged[i], 5, d.staged[i] == d.active[i] ? 0x3070C0 : 0xC09020, "level " + d.staged[i] + (d.staged[i] == d.active[i] ? "" : " (in force " + d.active[i] + ")"));
                for (int i = 0; i < 5; i++) s.button(CLS[i], Regulation.TClass.values()[i].shortName + " +1", Scr.BLUE);
                s.button("s_mode", "MODE", Scr.BLUE).button("k_auth", ctl.get("k_auth") == 1 ? "KEY OFF" : "AUTHORISE", Scr.AMBER).button("apply", "APPLY", Scr.GREEN).button("revert", "REVERT", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return IControlled.operate(this, a, p); }
    @Override protected void store(NBTTagCompound t) {}
    @Override protected void restore(NBTTagCompound t) {}
}
