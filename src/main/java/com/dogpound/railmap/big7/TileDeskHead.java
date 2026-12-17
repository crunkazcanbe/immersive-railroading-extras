package com.dogpound.railmap.big7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Control Desk Builder controller (batch 7 #115): the head section of a player-built desk. It carries the desk's 12 V
 * terminal (the desk bus feeds every module in its row), the MASTER key that enables the modules, a load meter (each
 * module draws from the bus), LAMP TEST across the whole desk, and the paged screen: every module with each binding,
 * whether its machine answers, and the operations log. A bound machine going out of reach raises a standing
 * "desk binding lost" alarm until it is back or rebound.
 */
public class TileDeskHead extends P7Tile {
    public TileDeskHead() { super(null); }

    public boolean master() { return ctl.get("k_master") == 1; }

    @Override public String wiredName() { return "Desk builder " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : modules().size() + " modules, MASTER " + (master() ? "ON" : "OFF"); }

    List<TileDeskModule> modules() {
        List<TileDeskModule> l = new ArrayList<>();
        EnumFacing f = controlFacing().rotateY();
        for (EnumFacing d : new EnumFacing[]{f.getOpposite(), f}) {
            BlockPos p = pos;
            for (int i = 0; i < Big7Config.deskRow; i++) {
                p = p.offset(d);
                TileEntity t = world.getTileEntity(p);
                if (!(t instanceof TileDeskModule m)) break;
                l.add(m);
            }
        }
        return l;
    }

    void log(String s) { event(s); }

    @Override
    protected void serverTick() {
        if (age % 10 != 4) return;
        List<TileDeskModule> mods = modules();
        int bound = 0, lost = 0;
        for (TileDeskModule m : mods) for (String s : m.bind.keySet()) { bound++; if (m.target(s) == null) lost++; }
        boolean on = powered();
        put("pwr", on); put("mst", on && master()); put("nmod", on ? mods.size() : 0); put("lost", on && lost > 0);
        put("g_load", on ? 3 + mods.size() * 4 + (master() ? 2 : 0) : 0);      // tenths of an amp at 12 V
        text("d_desk", on ? mods.size() + " MODULES " + bound + " BOUND" + (lost > 0 ? " " + lost + " LOST" : "") : "");
        if (standing("lost", on && lost > 0, AlarmManager.Cat.WIRED, AlarmManager.Sev.MINOR, "DESK " + at() + ": " + lost + " binding(s) lost (machine out of reach)"))
            PackSounds.play(world, pos, "ui.beep_error", 0.6f, 1f);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": {
                lampTest();
                for (TileDeskModule m : modules()) { m.controls().set("lamptest", 1); m.controls().pressAt = world.getTotalWorldTime(); m.controlsChanged(); }
                return "§7Lamp test - whole desk";
            }
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "k_master": {
                ctl.set("k_master", 1 - ctl.get("k_master"));
                event("MASTER " + (master() ? "ON" : "OFF") + " by " + who(p));
                return master() ? "§aDesk MASTER on - modules live" : "§eDesk MASTER off - modules locked";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Control Desk Builder " + at(), !powered() ? "§cNO 12 V" : master() ? "§aMASTER ON" : "§eMASTER OFF", page, "MODULES", "LOG", "HELP");
        switch (page) {
            case 1 -> logPage(s);
            case 2 -> {
                s.line("§fBuild: place module blocks in a straight row either side of this controller (up to " + Big7Config.deskRow + " each way).");
                s.line("§fBind: Signal Wrench a machine (right-click it), then wrench-click a control on a module.");
                s.line("§fWrench-click the same control again to step to the machine's next fitting control.");
                s.line("§7SCREEN shows state + displays · BUTTONS press · ENCODER steps selectors · KEY works keys");
                s.line("§7GAUGE reads meters (scaled to full scale) · JOYSTICK works levers / selectors + 2 thumb buttons");
                s.line("§7Every command goes through the machine's own controls: its keys, interlocks and 12 V still apply.");
            }
            default -> {
                List<TileDeskModule> mods = modules();
                if (mods.isEmpty()) s.line("§eNo modules: place module blocks in a row beside this controller");
                for (TileDeskModule m : mods) {
                    s.line("§b" + TileDeskModule.TYPES[m.type].toUpperCase(Locale.ROOT) + " §8@" + m.getPos().getX() + " " + m.getPos().getY() + " " + m.getPos().getZ());
                    for (String slot : TileDeskModule.SLOTS[m.type]) {
                        if (!m.bind.containsKey(slot)) { s.line("§8   " + slot.toUpperCase(Locale.ROOT) + "  unbound"); continue; }
                        BlockPos t = BlockPos.fromLong(m.bind.get(slot)[0]);
                        s.line((m.target(slot) == null ? "§c" : "§7") + "   " + slot.toUpperCase(Locale.ROOT) + "  " + m.reading(slot) + " §8@" + t.getX() + " " + t.getY() + " " + t.getZ());
                    }
                }
                s.button("k_master", master() ? "MASTER OFF" : "MASTER ON", master() ? Scr.AMBER : Scr.GREEN).button("test", "LAMP TEST", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) {}
    @Override protected void restore(NBTTagCompound t) {}
}
