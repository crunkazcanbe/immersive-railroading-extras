package com.dogpound.railmap.wheel9;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.shape8.Shape8Tile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.Locale;

/**
 * Batch 9 B shared base (wheelset shop + bogie works): batch 8's Shape8Tile - so the same DCS screens, 12 V terminal on
 * the WIRED page, real mains Supply, chest-screen bins that conveyors and pipes feed, EJECT, and the DCS factory ESD -
 * plus the works' own bits: serial numbers, the test certificate stamped on the finished part (the depot's "p7cert",
 * which every spare's tooltip already shows) and the E-STOP / ESD handling all three machines share.
 */
public abstract class W9Tile extends Shape8Tile {
    protected int serialNo;

    protected W9Tile(Supply s, String[] names, int[] sizes, boolean[] input) { super(s, names, sizes, input); }

    protected boolean estop() { return ctl.get("m_estop") == 1; }
    protected int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }

    /** the next serial: PREFIX-XXZZ-NNNN (XXZZ from where the shop stands, so two shops never clash) */
    protected String nextSerial(String prefix) {
        serialNo++;
        return String.format(Locale.ROOT, "%s-%02d%02d-%04d", prefix, Math.floorMod(pos.getX(), 100), Math.floorMod(pos.getZ(), 100), serialNo);
    }

    protected String stamp() { return Recorder.clock(world, world.getTotalWorldTime()) + " · " + wiredName(); }

    /** the depot test certificate on a spare (ItemSpare's tooltip shows p7cert / p7certAt) */
    protected ItemStack certify(ItemStack s, String cert, NBTTagCompound data) {
        if (s.isEmpty()) return s;
        if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound());
        s.getTagCompound().setString("p7cert", cert);
        s.getTagCompound().setString("p7certAt", stamp());
        if (data != null) s.getTagCompound().setTag("w9", data);
        return s;
    }

    /** a certificate this works wrote (prefix "W9 ") */
    public static boolean certifiedHere(ItemStack s) { return !s.isEmpty() && s.hasTagCompound() && s.getTagCompound().getString("p7cert").startsWith("W9 "); }

    /** E-STOP mushroom: latches, works dead */
    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) {
            ctl.set(id, estop() ? 0 : 1);
            if (estop()) { stopAll("EMERGENCY STOP by " + who(p)); return "§cE-STOP - every drive stopped"; }
            return "§aE-stop released - RESET the alarms, then restart";
        }
        return null;
    }

    /** stop every moving thing (E-stop, ESD, power loss) */
    protected abstract void stopAll(String why);

    /** the common standing alarms */
    protected void commonAlarms(boolean on) {
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, wiredName() + " held by the DCS FACTORY ESD");
        alarm("estop", powered() && estop(), AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "E-STOP pressed at " + wiredName());
        outFullAlarm(on && outFree() == 0);
    }

    /** an annunciator tile: 0 off, 1 fast (fault), 2 steady (done), 3 slow (working) */
    protected static int tileOf(boolean done, boolean fault, boolean busy) { return fault ? 1 : busy ? 3 : done ? 2 : 0; }

    protected static String f2s(double v) { return String.format(Locale.ROOT, "%.2f", v); }
    protected static String fmt(String f, Object... a) { return String.format(Locale.ROOT, f, a); }

    protected void storeSerial(NBTTagCompound t) { t.setInteger("serialNo", serialNo); }
    protected void restoreSerial(NBTTagCompound t) { serialNo = t.getInteger("serialNo"); }
}
