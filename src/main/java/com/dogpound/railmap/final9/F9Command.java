package com.dogpound.railmap.final9;

import net.minecraft.command.ICommandSender;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 9 #10 commands (final assembly + test track):
 * /irextras assembly [list|selftest]     Final Assembly Halls (checklists, defect odds, crane landing speeds)
 * /irextras testbay [list|selftest]      Static Test Bays (UIC brake numbers, megger, HVAC)
 * /irextras testtrack [list|selftest]    Test Track Controllers (Sperling bands, braking limit, acceleration)
 * /irextras final9 selftest              all three;  jobs = the build jobs;  certs = the certificate register;
 *                                        components = which batch 9 major components this game makes (REALISTIC mode)
 */
public final class F9Command {
    private F9Command() {}

    static final List<String> CMDS = Arrays.asList("assembly", "testbay", "testtrack", "final9");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        boolean all = c.equals("final9");
        try {
            if (sub.equals("selftest")) {
                if (all || c.equals("assembly")) pass(s, "Final assembly hall (checklists, crimp dies, defect odds, crane)", TileFinalAssembly.selftest());
                if (all || c.equals("testbay")) pass(s, "Static test bay (UIC brake, leak, megger, HVAC)", TileStaticTest.selftest());
                if (all || c.equals("testtrack")) pass(s, "Test track (Sperling Wz, braking limit, acceleration)", TileTestTrack.selftest());
                return true;
            }
            if (all && sub.equals("jobs")) {
                List<NBTTagCompound> j = F9Data.get(w).jobs;
                for (NBTTagCompound x : j.subList(Math.max(0, j.size() - 15), j.size())) {
                    int open = 0, found = 0;
                    for (NBTTagCompound d : F9Data.defects(x)) { if (d.getBoolean("found")) found++; else open++; }
                    say(s, "§f" + F9Data.brief(x) + " §7defects found " + found + " / hidden " + open + (x.hasKey("cert") ? " §a" + x.getString("cert") : ""));
                }
                say(s, "§6" + j.size() + " jobs");
                return true;
            }
            if (all && sub.equals("certs")) {
                for (NBTTagCompound x : F9Data.get(w).certs) say(s, "§a" + x.getString("no") + " §f" + x.getString("vehicle") + " §7by " + x.getString("by") + (x.hasKey("job") ? " J" + x.getInteger("job") : ""));
                say(s, "§6" + F9Data.get(w).certs.size() + " certificates");
                return true;
            }
            if (all && sub.equals("components")) {
                for (Components.Kind k : Components.Kind.values()) say(s, "§f" + k.label + " §7(or ore name " + k.ore + ")");
                say(s, "§7REALISTIC Locomotive Works: " + (F9Config.realisticWorks ? "§aON" : "§8off") + " §7(config irextras_final9)");
                return true;
            }
            Class<?> k = switch (c) { case "assembly" -> TileFinalAssembly.class; case "testbay" -> TileStaticTest.class; case "testtrack" -> TileTestTrack.class; default -> null; };
            int n = 0;
            for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
                if ((k == null ? t instanceof TileFinalAssembly || t instanceof TileStaticTest || t instanceof TileTestTrack : k.isInstance(t)) && !t.isInvalid()) {
                    com.dogpound.railmap.dcs7.DcsTile d = (com.dogpound.railmap.dcs7.DcsTile) t; say(s, "§f" + d.wiredName() + " §7" + d.gearState()); n++;
                }
            say(s, "§6" + n + " loaded. §7" + c + " [list|selftest" + (all ? "|jobs|certs|components" : "") + "]");
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }
    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§cFAIL " + what + ": " + b);
    }
}
