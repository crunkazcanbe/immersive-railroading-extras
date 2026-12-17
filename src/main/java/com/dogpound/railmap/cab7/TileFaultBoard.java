package com.dogpound.railmap.cab7;

import cam72cam.immersiverailroading.entity.Locomotive;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cab Fault-Injection Switchboard (batch 7 A #10): the instructor's board. Eight NORMAL / FAULT switches (speed sensor,
 * TM temperature sensor, TM blower, TM2 inverter, line contactor, earth fault, brake-pipe leak, compressor) behind an
 * INSTRUCTOR key put real faults into the linked locomotive (Cab7Sim does what each one does). An annunciator window per
 * fault: fast flash = just injected, steady = acknowledged, slow flash = switched back to NORMAL but its effect still
 * latched until the driver works the procedure. The screen shows the selected fault's symptoms and the clearing
 * procedure. 12 V + 120 / 240 V AC.
 */
public class TileFaultBoard extends TileCab7 {
    private int ackMask, info;

    public TileFaultBoard() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Fault injection board " + pos.getX() + "," + pos.getZ(); }
    @Override protected double watts() { return 50; }

    boolean inst() { return ctl.get("k_inst") == 1; }

    @Override
    protected String press(String id, EntityPlayer who) {
        Locomotive l = loco();
        Cab7Data.Unit u = l == null ? null : Cab7Data.get(world).of(l.getUUID());
        if (id.startsWith("s_f") && id.length() == 4) {
            int i = id.charAt(3) - '1';
            Faults.F f = Faults.of(i);
            if (f == null) return null;
            if (!live()) return "§cNo 12 V / supply - the board is dead";
            if (!inst()) return "§eTurn the INSTRUCTOR key first";
            if (u == null) return "§7No locomotive linked";
            return inject(l, u, f, !u.injected(f), who(who));
        }
        switch (id) {
            case "k_inst": {
                ctl.set("k_inst", inst() ? 0 : 1);
                return inst() ? "§aInstructor key ON - faults can be injected" : "§7Instructor key OFF - switches locked (injected faults stay in)";
            }
            case "ack": ackMask = u == null ? 0 : u.inj; PackSounds.play(world, pos, "ack_beep", 0.5f, 1f); return "§7Board acknowledged";
            case "info": info = (info + 1) % 8; return "§7Info: " + Faults.of(info).sw + " " + Faults.of(info).name;
            case "clear": {
                if (!inst()) return "§eTurn the INSTRUCTOR key first";
                if (u == null) return "§7No locomotive linked";
                int n = 0;
                for (Faults.F f : Faults.F.values()) if (u.injected(f)) { inject(l, u, f, false, who(who)); n++; }
                return "§a" + n + " fault(s) switched back to NORMAL" + (u.latched != 0 ? " §e- latched effects need the driver's procedure" : "");
            }
            default: return null;
        }
    }

    String inject(Locomotive l, Cab7Data.Unit u, Faults.F f, boolean in, String who) {
        if (in) { u.inj |= f.bit(); u.acked.remove(f.code); }
        else { u.inj &= ~f.bit(); if (!f.latching) u.latched &= ~f.bit(); }
        ctl.set("s_f" + (f.ordinal() + 1), in ? 1 : 0);
        info = f.ordinal();
        Recorder.event(world, name(l) + ": INSTRUCTOR " + (in ? "INJECTED" : "cleared") + " fault " + f.code + " " + f.name + " (" + who + ")");
        u.note(world, (in ? "INJECTED " : "CLEARED ") + f.code + " " + f.name);
        Cab7Data.get(world).markDirty();
        return in ? "§c" + f.sw + " " + f.name + " INJECTED §7- " + f.symptom : "§a" + f.sw + " " + f.name + " back to NORMAL" + (f.latching && (u.latched & f.bit()) != 0 ? " §e(latched - driver must clear it)" : "");
    }

    @Override
    protected void refresh(Locomotive l, Cab7Data.Unit u) {
        put("inst", inst());
        long now = world.getTotalWorldTime();
        for (Faults.F f : Faults.F.values()) {
            int n = f.ordinal() + 1;
            boolean inj = u != null && u.injected(f), lat = u != null && (u.latched & f.bit()) != 0;
            put("s_f" + n, inj ? 1 : 0);
            put("t" + n, inj ? ((ackMask & f.bit()) != 0 ? 2 : 1) : lat ? 3 : 0);
        }
        if (u != null) ackMask &= u.inj;
        Faults.F f = Faults.of(info);
        if (l == null || u == null) { lines("NO LOCOMOTIVE", "WITHIN " + Cab7Config.reach + " BLOCKS", "", "", "", ""); return; }
        List<String> sym = wrap(f.symptom, 30), proc = wrap(f.procedure, 30);
        String st = u.injected(f) ? "INJECTED" : (u.latched & f.bit()) != 0 ? "LATCHED" : "NORMAL";
        lines(f.sw + " " + f.code + " " + f.name, "STATE " + st + " - " + cut(name(l), 12),
                sym.size() > 0 ? sym.get(0) : "", sym.size() > 1 ? sym.get(1) : "",
                "DO: " + (proc.size() > 0 ? proc.get(0) : ""), proc.size() > 1 ? proc.get(1) : "");
    }

    static List<String> wrap(String s, int w) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (String word : s.toUpperCase(Locale.ROOT).split(" ")) {
            if (b.length() + word.length() + 1 > w && b.length() > 0) { out.add(b.toString()); b.setLength(0); }
            if (b.length() > 0) b.append(' ');
            b.append(word);
        }
        if (b.length() > 0) out.add(b.toString());
        return out;
    }

    @Override
    protected String state(Locomotive l, Cab7Data.Unit u) {
        int n = Integer.bitCount(u.inj), m = Integer.bitCount(u.latched & ~u.inj);
        return (inst() ? "instructor key ON" : "key off") + " · " + n + " injected" + (m > 0 ? " · " + m + " latched" : "");
    }

    @Override
    protected Scr screenPage(EntityPlayer p, int page, Locomotive l, Cab7Data.Unit u) {
        Scr s = new Scr("Cab Fault-Injection Switchboard", l == null ? "§7not linked" : "§f" + name(l), page, "FAULTS", "SYMPTOMS", "PROCEDURES", "LOG");
        if (l == null || u == null) return s;
        switch (page) {
            case 1 -> { for (Faults.F f : Faults.F.values()) { s.line((u.active(f) ? "§c" : "§7") + f.sw + " " + f.name + " (" + f.code + ")"); s.line("§8   " + f.symptom); } }
            case 2 -> { for (Faults.F f : Faults.F.values()) { s.line((u.active(f) ? "§e" : "§7") + f.sw + " " + f.name); s.line("§f   " + f.procedure); } }
            case 3 -> { for (String x : u.log) s.line("§7" + x); if (u.log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.line("§7Instructor key: " + (inst() ? "§aON" : "§7off") + "   §7linked loco: §f" + name(l));
                for (Faults.F f : Faults.F.values()) {
                    String st = u.injected(f) ? "§cINJECTED" : (u.latched & f.bit()) != 0 ? "§eLATCHED - waiting for the driver's procedure" : "§anormal";
                    s.line("§f" + f.sw + " " + f.name + " §8" + f.code + "  " + st);
                }
                for (Faults.F f : Faults.F.values()) s.button("s_f" + (f.ordinal() + 1), f.sw + (u.injected(f) ? " NORMAL" : " FAULT"), u.injected(f) ? Scr.RED : Scr.GREY);
                s.button("clear", "CLEAR ALL", Scr.GREEN).button("ack", "ACK", Scr.AMBER);
            }
        }
        return s;
    }

    @Override protected void storeMore(NBTTagCompound t) { t.setInteger("ackMask", ackMask); t.setInteger("info", info); }
    @Override protected void restoreMore(NBTTagCompound t) { ackMask = t.getInteger("ackMask"); info = t.getInteger("info"); }
}
