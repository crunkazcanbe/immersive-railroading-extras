package com.dogpound.railmap.sig7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.CabCodes;
import net.minecraft.entity.player.EntityPlayer;

import java.util.List;
import java.util.Locale;

/**
 * R1 Cab Signal Code Rack: the coded track circuit transmitters for a stretch of line. With 12 V, mains and the IN
 * SERVICE key, the track within {@link CabCodes#REACH} blocks carries pulse codes (180 / 120 / 75 / 0) taken from the
 * signals, and every protected train there runs under ATC speed enforcement (CabCodes). The code lamps light for the
 * codes trains in reach are reading; the PENALTY lamp and a MINOR alarm show an ATC penalty application. A dead rack
 * = dark territory: no codes, no ATC (signals + PTC still protect).
 */
public class TileCabCodeRack extends Sig7Tile {
    static final String[] PAGES = {"TRAINS", "CODES", "EVENTS"};
    private int penalties;
    private boolean wasPen;

    public TileCabCodeRack() { super(0); }

    @Override public String wiredName() { return "Cab code rack " + Sig7.xz(pos); }

    boolean inService() { return on() && ctl.get("k_en") == 1; }

    @Override
    public String gearState() { return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS - no codes (dark territory)" : inService() ? "CODING " + CabCodes.REACH + " blocks" : "key OFF - no codes"; }

    @Override public int wiredLamp() { return !powered() ? 3 : !inService() ? 2 : 1; }

    @Override
    protected void serverTick() {
        if (age % 20 == 5) mainsTick(40);
        if (age % 10 != 0) return;
        boolean pw = powered(), live = inService();
        CabCodes.rackLive(world, pos, live);
        List<Object[]> tr = live ? CabCodes.near(world, pos, CabCodes.REACH) : java.util.Collections.emptyList();
        boolean[] lit = new boolean[4];
        boolean pen = false;
        for (Object[] o : tr) { lit[(Integer) o[1]] = true; pen |= "PENALTY".equals(o[3]); }
        if (pen && !wasPen) {
            penalties++;
            markDirty();
            event("ATC PENALTY APPLICATION");
            alarm("atc:" + pos.toLong(), AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MINOR, "ATC penalty brake application in the territory of " + wiredName());
        } else if (!pen && wasPen) clearAlarm("atc:" + pos.toLong());
        wasPen = pen;
        put("l_pwr", pw);
        put("l_mains", pw && on());
        put("l_live", pw && live);
        put("l_c180", pw && lit[0]);
        put("l_c120", pw && lit[1]);
        put("l_c75", pw && lit[2]);
        put("l_c0", pw && lit[3]);
        put("l_pen", pw && pen);
        text("ctr", String.format(Locale.ROOT, "%03d", penalties));
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                o[0] = live ? "CODING  TRAINS " + tr.size() : "NO CODES - DARK TERRITORY";
                for (int i = 0; i < 5; i++) {
                    if (i >= tr.size()) { o[i + 1] = i == 0 && live ? "NO TRAINS IN TERRITORY" : ""; continue; }
                    Object[] t = tr.get(i);
                    int c = (Integer) t[1];
                    String n = (String) t[0];
                    o[i + 1] = (n.length() > 10 ? n.substring(0, 10) : n) + " " + CabCodes.CODES[c] + " " + Math.round((Double) t[2]) + "KMH " + t[3];
                }
                screen(o);
            }
            case 1 -> screen("PULSE CODES  100 HZ", "180 CLEAR      LINE SPEED", "120 APPR MED   72 KMH", " 75 APPROACH   48 KMH", "  0 RESTRICT   32 KMH", "PENALTIES " + penalties);
            default -> screen(logLines("EVENTS", 6));
        }
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.equals("ack")) { clearAlarm("atc:" + pos.toLong()); return "§7ATC alarm acknowledged"; }
        return null;
    }

    @Override protected void save7(net.minecraft.nbt.NBTTagCompound t) { t.setInteger("pen", penalties); }
    @Override protected void load7(net.minecraft.nbt.NBTTagCompound t) { penalties = t.getInteger("pen"); }
}
