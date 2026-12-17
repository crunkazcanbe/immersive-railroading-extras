package com.dogpound.railmap.room7;

import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.infra.InfraTile;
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
 * Dispatcher Handover Terminal (#20). The outgoing dispatcher of a territory (TERR knob) presses OFFER: the terminal
 * freezes a shift report - live FAULTS (alarms), HELD TRAINS, PERMITS to work, DISABLED GEAR (dead 12 V gear, burnt /
 * tripped grid machines) and INCIDENTS (+ the control room log). The incoming dispatcher must page through all five
 * sections on the screen before ACCEPT takes; then the territory is theirs (Partition Controller permissions follow).
 * An unacknowledged handover alarms after Room7Config.handoverAlarmMin minutes; the outgoing can WITHDRAW. An unstaffed
 * territory is taken the same way (OFFER from nobody, read, ACCEPT). SIGN OFF leaves it unstaffed. PRINT gives the
 * report as a book. 12 V instrument.
 */
public class TileHandover extends InfraTile implements PacketOps6.Screen {
    public TileHandover() { super(null); }

    @Override public String wiredName() { return "Handover terminal " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { Room7Data.Territory t = terr(); return !powered() ? "dark - no 12 V" : t == null ? "no territories" : t.name + " · " + (t.dispatcher.isEmpty() ? "unstaffed" : t.dispatcher) + (Room7Data.get(world).pendingFor(t.id) != null ? " · HANDOVER PENDING" : ""); }
    @Override public int wiredLamp() { Room7Data.Territory t = terr(); return !powered() ? 3 : t != null && Room7Data.get(world).pendingFor(t.id) != null ? 2 : 1; }

    Room7Data.Territory terr() {
        List<Room7Data.Territory> l = Room7Data.get(world).territories;
        return l.isEmpty() ? null : l.get(Math.floorMod(ctl.get("s_terr"), Math.min(8, l.size())));
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 15) return;
        Room7Data d = Room7Data.get(world);
        Room7Data.Territory t = terr();
        boolean on = powered(), blink = world.getTotalWorldTime() / 20 % 2 == 0;
        Room7Data.Report r = t == null ? null : d.pendingFor(t.id);
        Room7Data.Report done = null;
        if (t != null) for (Room7Data.Report x : d.reports) if (x.terr == t.id && !x.accepted.isEmpty() && (done == null || x.acceptedAt > done.acceptedAt)) done = x;
        put("pwr", on);
        put("l_pend", on && r != null && blink);
        put("l_acc", on && r == null && done != null && world.getTotalWorldTime() - done.acceptedAt < 1200);
        put("l_staffed", on && t != null && !t.dispatcher.isEmpty()); put("l_unst", on && t != null && t.dispatcher.isEmpty());
        put("l_late", on && r != null && world.getTotalWorldTime() - r.at > Room7Config.handoverAlarmMin * 1200L);
        text("d_terr", t == null ? (on ? "NO TERRITORIES" : "") : t.name.toUpperCase(Locale.ROOT));
        text("d_disp", t == null ? "" : t.dispatcher.isEmpty() ? "UNSTAFFED" : "ON DUTY " + t.dispatcher.toUpperCase(Locale.ROOT));
        text("d_rep", r == null ? "NO HANDOVER" : "REPORT " + r.id + " FROM " + (r.from.isEmpty() ? "NOBODY" : r.from.toUpperCase(Locale.ROOT)));
        if (r != null) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < Room7Data.SECTIONS.length; i++) b.append(Room7Data.SECTIONS[i].charAt(0)).append(r.sections.get(i).size()).append(' ');
            text("d_counts", b.toString().trim());
        } else text("d_counts", "");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "s_terr": return null;
            case "ack": return "§7" + A7.ack(world, "room7:terr:", who(p)) + " territory alarms acknowledged";
            default: break;
        }
        if (!powered()) return "§cNo 12 V";
        Room7Data d = Room7Data.get(world);
        Room7Data.Territory t = terr();
        if (t == null) return "§7No territories - set them up at the Network Partition Controller";
        Room7Data.Report r = d.pendingFor(t.id);
        String me = who(p);
        switch (id) {
            case "offer": {
                if (r != null) return "§eA handover of " + t.name + " is already waiting (report " + r.id + ")";
                if (!t.dispatcher.isEmpty() && !t.dispatcher.equalsIgnoreCase(me) && (p == null || !p.canUseCommand(2, "irextras"))) return "§cOnly " + t.dispatcher + " can hand " + t.name + " over";
                Room7Data.Report n = new Room7Data.Report();
                n.id = d.nextReport++; n.terr = t.id; n.from = t.dispatcher; n.at = world.getTotalWorldTime();
                n.sections.addAll(Room.shiftReport(world, t));
                d.reports.add(n);
                while (d.reports.size() > 30) d.reports.remove(0);
                d.log(world, "HANDOVER of " + t.name + " offered by " + (t.dispatcher.isEmpty() ? me + " (unstaffed)" : me) + " - report " + n.id, true);
                PackSounds.play(world, pos, "ui.paper", 0.6f, 1f);
                return "§aShift report " + n.id + " written - the incoming dispatcher must read every page, then ACCEPT";
            }
            case "accept": {
                if (r == null) return "§7No handover waiting for " + t.name;
                if (!r.from.isEmpty() && r.from.equalsIgnoreCase(me)) return "§cYou can't accept your own handover";
                if (!r.readAll(me)) {
                    List<String> left = new ArrayList<>();
                    int v = r.viewed.getOrDefault(me.toLowerCase(Locale.ROOT), 0);
                    for (int i = 0; i < Room7Data.SECTIONS.length; i++) if ((v & 1 << i) == 0) left.add(Room7Data.SECTIONS[i]);
                    return "§cRead the whole report first (SCREEN) - still unread: " + String.join(", ", left);
                }
                r.accepted = me; r.acceptedAt = world.getTotalWorldTime();
                t.dispatcher = me; t.since = world.getTotalWorldTime();
                d.markDirty();
                d.log(world, "HANDOVER of " + t.name + " ACCEPTED by " + me + " from " + (r.from.isEmpty() ? "(unstaffed)" : r.from) + " - report " + r.id, true);
                PackSounds.play(world, pos, "ui.stamp", 0.8f, 1f);
                return "§a" + t.name + " is yours - you are the dispatcher on duty";
            }
            case "withdraw": {
                if (r == null) return "§7Nothing to withdraw";
                if (!r.from.isEmpty() && !r.from.equalsIgnoreCase(me) && (p == null || !p.canUseCommand(2, "irextras"))) return "§cOnly " + r.from + " can withdraw it";
                r.withdrawn = true; d.markDirty();
                d.log(world, "Handover " + r.id + " of " + t.name + " withdrawn by " + me, true);
                return "§eHandover withdrawn";
            }
            case "signoff": {
                if (t.dispatcher.isEmpty()) return "§7" + t.name + " is already unstaffed";
                if (!t.dispatcher.equalsIgnoreCase(me) && (p == null || !p.canUseCommand(2, "irextras"))) return "§cOnly " + t.dispatcher + " can sign off";
                d.log(world, t.dispatcher + " SIGNED OFF " + t.name + " - territory unstaffed", true);
                t.dispatcher = ""; t.since = world.getTotalWorldTime(); d.markDirty();
                return "§e" + t.name + " unstaffed" + (t.needStaff ? " - it will alarm while trains run" : "");
            }
            case "print": {
                Room7Data.Report x = r;
                if (x == null) for (Room7Data.Report y : d.reports) if (y.terr == t.id) x = y;
                if (x == null || p == null) return "§7No report to print";
                p.inventory.addItemStackToInventory(book(t, x));
                PackSounds.play(world, pos, "ui.paper", 0.6f, 1f);
                return "§aShift report " + x.id + " printed";
            }
            default: return null;
        }
    }

    ItemStack book(Room7Data.Territory t, Room7Data.Report r) {
        ItemStack b = new ItemStack(Items.WRITTEN_BOOK);
        NBTTagCompound n = new NBTTagCompound();
        n.setString("title", "Shift Report " + r.id);
        n.setString("author", r.from.isEmpty() ? "Control" : r.from);
        NBTTagList l = new NBTTagList();
        l.appendTag(new NBTTagString(json("SHIFT REPORT " + r.id + "\n" + t.name + "\n" + Recorder.clock(world, r.at) + "\nfrom " + (r.from.isEmpty() ? "(unstaffed)" : r.from) + (r.accepted.isEmpty() ? "" : "\naccepted " + r.accepted))));
        for (int i = 0; i < Room7Data.SECTIONS.length; i++) {
            StringBuilder pg = new StringBuilder(Room7Data.SECTIONS[i] + "\n");
            for (String s : r.sections.get(i)) {
                if (pg.length() + s.length() > 240) { l.appendTag(new NBTTagString(json(pg.toString()))); pg = new StringBuilder(Room7Data.SECTIONS[i] + " (cont)\n"); }
                pg.append("- ").append(s.length() > 120 ? s.substring(0, 120) : s).append('\n');
            }
            if (r.sections.get(i).isEmpty()) pg.append("none");
            l.appendTag(new NBTTagString(json(pg.toString())));
        }
        n.setTag("pages", l);
        b.setTagCompound(n);
        return b;
    }

    static String json(String s) { return ITextComponent.Serializer.componentToJson(new TextComponentString(s)); }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Room7Data d = Room7Data.get(world);
        Room7Data.Territory t = terr();
        Room7Data.Report r = t == null ? null : d.pendingFor(t.id);
        Scr s = new Scr("Dispatcher Handover Terminal" + (t == null ? "" : " - " + t.name), r == null ? "§7no handover" : "§eREPORT " + r.id, page, "HANDOVER", "FAULTS", "HELD", "PERMITS", "GEAR", "INCIDENTS");
        if (page >= 1 && page <= 5) {
            int sec = page - 1;
            List<String> rows = r != null ? r.sections.get(sec) : t == null ? Collections.emptyList() : Room.shiftReport(world, t).get(sec);
            s.line(r != null ? "§7From report " + r.id + " (frozen at " + Recorder.clock(world, r.at) + "):" : "§7Live (no handover pending):");
            for (String x : rows) s.line("§f" + x);
            if (rows.isEmpty()) s.line("§a(none)");
            if (r != null && p != null) { r.read(p.getName(), sec); d.markDirty(); }
            if (r != null) s.button("accept", "ACCEPT", Scr.GREEN);
            return s.build();
        }
        if (t == null) { s.line("§7No territories - set them up at the Network Partition Controller"); return s.build(); }
        s.line("§f§l" + t.name + "   §7dispatcher: " + (t.dispatcher.isEmpty() ? "§cnone (unstaffed)" : "§f" + t.dispatcher + " §7since " + Recorder.clock(world, t.since)));
        if (r != null) {
            s.line("§eHandover waiting: report " + r.id + " from " + (r.from.isEmpty() ? "(unstaffed)" : r.from) + " at " + Recorder.clock(world, r.at));
            for (int i = 0; i < Room7Data.SECTIONS.length; i++) s.line("  §7" + Room7Data.SECTIONS[i] + ": §f" + r.sections.get(i).size());
            if (p != null) {
                int v = r.viewed.getOrDefault(p.getName().toLowerCase(Locale.ROOT), 0);
                s.bar("YOU HAVE READ", Integer.bitCount(v), Room7Data.SECTIONS.length, Integer.bitCount(v) >= 5 ? 0x30A050 : 0xC09020, Integer.bitCount(v) + " / 5 sections");
            }
            s.button("accept", "ACCEPT", Scr.GREEN).button("withdraw", "WITHDRAW", Scr.RED).button("print", "PRINT", Scr.GREY).button("s_terr", "NEXT TERR", Scr.GREY);
        } else {
            s.line("§7No handover pending. OFFER writes a shift report for the incoming dispatcher.");
            int k = 0;
            for (int i = d.reports.size() - 1; i >= 0 && k < 6; i--) {
                Room7Data.Report x = d.reports.get(i);
                if (x.terr != t.id) continue;
                k++;
                s.line("§7  #" + x.id + " " + Recorder.clock(world, x.at) + " " + (x.from.isEmpty() ? "(unstaffed)" : x.from) + " -> " + (x.withdrawn ? "withdrawn" : x.accepted.isEmpty() ? "?" : x.accepted));
            }
            s.button("offer", "OFFER", Scr.GREEN).button("signoff", "SIGN OFF", Scr.RED).button("print", "PRINT LAST", Scr.GREY).button("s_terr", "NEXT TERR", Scr.GREY);
        }
        return s.build();
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return IControlled.operate(this, a, p); }
    @Override protected void store(NBTTagCompound t) {}
    @Override protected void restore(NBTTagCompound t) {}
}
