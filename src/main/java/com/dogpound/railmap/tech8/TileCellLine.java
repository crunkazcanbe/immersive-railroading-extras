package com.dogpound.railmap.tech8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.dcs7.Pid;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.*;

/**
 * Battery Cell Factory - Electrode + Assembly Line (batch 8 D #14), three blocks wide. Raw materials from the INPUT
 * store go through five real stations, one lot (4 cells) per station at a time, pipelined:
 * <ol>
 *   <li><b>MIX</b> - planetary slurry mixer: dispersion grows with the rpm, the friction heat with rpm²; the CHILLER
 *   jacket holds it under 40 °C (above it the binder gels - the lot is lost); without VACUUM degassing air bubbles
 *   stay in (pinholes). Viscosity is read live; it should land at 5 ±1 Pa·s.</li>
 *   <li><b>COAT</b> - slot-die coater + 3-zone drying oven: COAT WEIGHT = shim gap x solids (target 20 mg/cm² ±5 %);
 *   the oven temperature is a dcs7 PID loop on the heaters; residual NMP solvent falls with temperature and rises with
 *   line speed (spec under 0.5 %), too hot cracks the coat. Without NMP RECOVERY the solvent vapour climbs toward the
 *   LEL: 25 % alarms, 40 % trips the oven (PURGE). Die-lip build-up streaks the coat - CLEAN it between lots.</li>
 *   <li><b>CALENDER</b> - the roll gap presses the dried coat to its porosity (target 30-35 %); too tight wrinkles foil.</li>
 *   <li><b>WIND</b> - jelly-roll winder: low tension telescopes the roll, high tension stretches the separator. Every
 *   cell gets a HI-POT test: shorts (tension, coat defects, burrs) are rejected.</li>
 *   <li><b>FILL</b> - electrolyte fill under vacuum in the DRY ROOM: the dehumidifier pulls the dew point down; above
 *   -35 °C the fill waits (moisture makes HF in the cell).</li>
 * </ol>
 * Good cells leave as Unformed Cells (with their measured quality) for the Formation Charging Rack, which makes the mod's
 * Battery Cells (part) that grid batteries, UPSs and battery trains are built from.
 */
public class TileCellLine extends T8Tile {
    static final int[] RPM = {400, 800, 1200, 1600};
    static final int[] GAP = {150, 170, 190, 200, 210, 230, 250};
    static final int[] LSPD = {2, 4, 6, 8, 10};
    static final int[] OVEN = {90, 100, 110, 120, 130, 140};
    static final int[] CAL = {80, 90, 100, 110, 120};
    static final int[] TEN = {5, 10, 15, 20, 25};
    static final String[] STAGE = {"MIX", "COAT", "CALENDER", "WIND", "FILL"};
    static final double COAT_M = 12;                       // electrode metres per lot (cathode + anode)
    static final int CELLS = 4;

    static Ing[] recipe() {
        return new Ing[]{
                new Ing("ingotIron", Items.IRON_INGOT, -1, 4, "iron ingot (cathode LFP)"),
                new Ing("gemLapis", Items.DYE, 4, 2, "lapis (lithium salt)"),
                new Ing("dustRedstone", Items.REDSTONE, -1, 4, "redstone (electrolyte)"),
                new Ing(null, Items.COAL, -1, 2, "coal / charcoal (graphite anode)"),
                new Ing("ingotCopper", Items.GOLD_INGOT, -1, 1, "copper ingot (foil) / gold"),
                new Ing("slimeball", Items.SLIME_BALL, -1, 1, "slimeball (PVDF binder)"),
                new Ing(null, Items.PAPER, -1, 1, "paper (separator)")};
    }

    /** one lot of electrode / cells on its way down the line */
    static final class Lot {
        int id, stage;
        double prog, disp, gel, bub, mtemp = 22, visc = 12, cw, res, crack = 1, lip, por, qMix = 1, qCoat = 1, qCal = 1, qWind = 1, qFill = 1;
        int good, bad, wound;
        NBTTagCompound save() {
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("id", id); t.setInteger("st", stage); t.setDouble("p", prog); t.setDouble("disp", disp); t.setDouble("gel", gel); t.setDouble("bub", bub);
            t.setDouble("mt", mtemp); t.setDouble("visc", visc); t.setDouble("cw", cw); t.setDouble("res", res); t.setDouble("crk", crack); t.setDouble("lip", lip); t.setDouble("por", por);
            t.setDouble("qm", qMix); t.setDouble("qc", qCoat); t.setDouble("ql", qCal); t.setDouble("qw", qWind); t.setDouble("qf", qFill);
            t.setInteger("good", good); t.setInteger("bad", bad); t.setInteger("wound", wound);
            return t;
        }
        static Lot load(NBTTagCompound t) {
            Lot l = new Lot();
            l.id = t.getInteger("id"); l.stage = t.getInteger("st"); l.prog = t.getDouble("p"); l.disp = t.getDouble("disp"); l.gel = t.getDouble("gel"); l.bub = t.getDouble("bub");
            l.mtemp = t.getDouble("mt"); l.visc = t.getDouble("visc"); l.cw = t.getDouble("cw"); l.res = t.getDouble("res"); l.crack = t.getDouble("crk"); l.lip = t.getDouble("lip"); l.por = t.getDouble("por");
            l.qMix = t.getDouble("qm"); l.qCoat = t.getDouble("qc"); l.qCal = t.getDouble("ql"); l.qWind = t.getDouble("qw"); l.qFill = t.getDouble("qf");
            l.good = t.getInteger("good"); l.bad = t.getInteger("bad"); l.wound = t.getInteger("wound");
            return l;
        }
        int q() { return (int) Math.round(100 * qMix * qCoat * qCal * qWind * qFill); }
    }

    final Lot[] st = new Lot[5];
    final Pid ovenPid = new Pid();
    double ovenT = 25, heat, lel, dew = -10, lip, mixT = 22;
    boolean started, held, ovenTrip;
    int lots, made, scrapped, nextLot = 1;
    long lastSample;
    final Trend tOvn = new Trend(240), tCw = new Trend(240), tLel = new Trend(240), tDew = new Trend(240), tVisc = new Trend(240);

    public TileCellLine() { super("Raw materials", 18, "Unformed cells", 9); }

    int rpm() { return RPM[Math.floorMod(ctl.get("s_rpm"), RPM.length)]; }
    int gap() { return GAP[Math.floorMod(ctl.get("s_gap"), GAP.length)]; }
    int lspd() { return LSPD[Math.floorMod(ctl.get("s_lspd"), LSPD.length)]; }
    int ovenSp() { return OVEN[Math.floorMod(ctl.get("s_oven"), OVEN.length)]; }
    int calGap() { return CAL[Math.floorMod(ctl.get("s_cal"), CAL.length)]; }
    int ten() { return TEN[Math.floorMod(ctl.get("s_ten"), TEN.length)]; }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean vac() { return ctl.get("k_vac") == 1; }
    boolean chill() { return ctl.get("k_chill") == 1; }
    boolean nmp() { return ctl.get("k_nmp") == 1; }
    boolean dry() { return ctl.get("k_dry") == 1; }
    boolean running() { return live() && runKey() && !estop() && started && !held; }

    @Override public String wiredName() { return "Battery electrode line " + tag(); }
    @Override protected double watts() {
        boolean r = running();
        double w = 2500;
        if (dry()) w += 15000;
        if (vac()) w += 2200;
        if (chill()) w += 5000;
        if (nmp()) w += 8000;
        if (r && st[0] != null) w += 7500 * Math.pow(rpm() / 1600.0, 3);
        w += 60000 * heat / 100;
        if (r && st[1] != null) w += 3000;
        if (r && st[2] != null) w += 11000;
        if (r && st[3] != null) w += 2500;
        return w;
    }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · lots %d · %d cells made, %d scrapped · oven %.0f/%d C · LEL %.0f %% · dew %.0f C%s", running() ? "RUN" : held ? "HOLD" : "STOP", lots, made, scrapped, ovenT, ovenSp(), lel, dew, estop() ? " · E-STOP" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || ovenTrip || lel > 25 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("lots", lots); m.put("made", made); m.put("scrapped", scrapped); m.put("ovenC", ovenT); m.put("lelPct", lel); m.put("dewC", dew); m.put("supply", mains.what); }

    @Override protected void onEstop() { started = false; }

    // ---- the line, once a second ----------------------------------------------------------------------------------
    @Override
    protected void second() {
        double k = Tech8Config.processSpeed;
        boolean on = live(), run = running();
        // dry room dehumidifier: desiccant wheel pulls the dew point to -50 C, the room drifts back to -10 C without it
        dew += ((on && dry() ? -52 : -10) - dew) * 0.02;
        // oven: PID on the heaters (% of a 25..200 C span), first-order oven body; tripped / dead = heaters off
        double span = 175;
        boolean heaters = on && runKey() && !estop() && !ovenTrip;
        if (heaters) heat = ovenPid.step((ovenT - 25) / span * 100, (ovenSp() - 25) / span * 100, 3.0, 40, 0, 1);
        else { heat = 0; ovenPid.track((ovenT - 25) / span * 100, (ovenSp() - 25) / span * 100, 3.0, 0); }
        for (int i = 0; i < 4; i++) ovenT += (25 + span * heat / 100 - ovenT) * 0.02;
        // NMP vapour in the oven exhaust: evaporation scales with line speed x coat weight while coating
        double evap = run && st[1] != null && !ovenTrip ? lspd() * Math.max(0.5, st[1].cw / 20) : 0;
        lel += (nmp() && on ? evap * 0.8 : evap * 6.5) - lel * (nmp() && on ? 0.25 : 0.08);
        lel = clamp(lel, 0, 100);
        if (lel > 40 && !ovenTrip) { ovenTrip = true; event(String.format(Locale.ROOT, "OVEN TRIP: solvent vapour %.0f %% LEL - heaters off, coater stopped. Recovery ON, then PURGE", lel)); PackSounds.play(world, pos, "alarm.klaxon", 1f, 1f); }

        // the stations, last first so a lot can move up
        if (run) {
            fill(k); wind(k); calender(k); coat(k); mix(k);
            if (st[0] == null) startLot();
        } else if (st[0] != null) {                                 // a stopped mixer still cools / gels
            mixT += (22 - mixT) * 0.05; st[0].mtemp = mixT;
        }
        // trends + panel
        Lot m = st[0], c = st[1];
        tOvn.add((float) ovenT); tCw.add((float) (c != null ? c.cw : 0)); tLel.add((float) lel); tDew.add((float) dew); tVisc.add((float) (m != null ? m.visc : 0));
        alarm("lel", on && lel > 25, AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "SOLVENT VAPOUR %.0f %% LEL in the coater oven at %s - switch NMP RECOVERY on", lel, tag()));
        alarm("trip", on && ovenTrip, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "COATER OVEN TRIPPED at " + tag() + " - PURGE before restart");
        alarm("dew", on && runKey() && dew > -35, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "DRY ROOM WET (dew point %.0f C) at %s - electrolyte fill waiting, dehumidifier on", dew, tag()));
        alarm("hot", on && m != null && m.mtemp > 38, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "SLURRY HOT %.0f C at %s - binder gels over 40 C: chiller on / lower rpm", m == null ? 0 : m.mtemp, tag()));
        alarm("lip", on && lip > 0.35, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "DIE LIP BUILD-UP streaking the coat at " + tag() + " - CLEAN between lots");
        alarm("mat", on && run && st[0] == null && missing(recipe()) != null, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "Battery line " + tag() + " starved: needs " + (missing(recipe()) == null ? "" : missing(recipe()).label()));
        alarm("full", on && run && st[4] != null && !fits(new ItemStack(Tech8Registry.material, CELLS, 0)), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "Battery line " + tag() + " output store FULL - empty the unformed cells");
        panel(on, run);
    }

    void startLot() {
        Ing[] r = recipe();
        if (missing(r) != null) return;
        take(r);
        Lot l = new Lot();
        l.id = nextLot++; l.mtemp = mixT;
        st[0] = l; lots++;
        note("LOT " + l.id + " charged into the mixer");
    }

    void mix(double k) {
        Lot l = st[0];
        if (l == null) return;
        double r = rpm() / 1600.0;
        l.disp = Math.min(100, l.disp + 3.2 * r * k);
        double teq = 22 + (chill() ? 9 : 34) * r * r;
        l.mtemp += (teq - l.mtemp) * 0.06 * k;
        mixT = l.mtemp;
        if (l.mtemp > 40) l.gel += (l.mtemp - 40) * 0.6 * k;
        if (!vac()) l.bub = Math.min(30, l.bub + 0.8 * k); else l.bub = Math.max(0, l.bub - 1.5 * k);
        l.visc = 12 - 7.4 * l.disp / 100 + l.gel * 0.25 + (l.mtemp - 25) * -0.04;
        if (l.gel >= 20) {
            event("LOT " + l.id + " SLURRY GELLED (" + f0(l.mtemp) + " C) - batch dumped, materials lost");
            AlarmManager.get(world).raise(world, akey("gel" + l.id), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "Lot " + l.id + " slurry gelled in the mixer at " + tag(), pos, false);
            scrapped += CELLS; st[0] = null; return;
        }
        if (l.disp >= 95 && st[1] == null && !ovenTrip) {
            l.qMix = window(l.visc, 5, 1, 3) * (1 - l.bub / 100) * (1 - l.gel / 100);
            l.stage = 1; l.prog = 0; st[1] = l; st[0] = null;
            note(String.format(Locale.ROOT, "LOT %d slurry: %.1f Pa.s, %.0f %% bubbles -> coater (q %.0f %%)", l.id, l.visc, l.bub, l.qMix * 100));
        }
    }

    void coat(double k) {
        Lot l = st[1];
        if (l == null || ovenTrip) return;
        double solids = 1 - (l.visc - 5) * 0.03;
        l.cw = gap() * 0.1 * solids;
        l.res = 2.0 * Math.exp(-(ovenT - 60) / 30) * (lspd() / 6.0);
        l.crack = window(ovenT, 115, 20, 15);
        lip = Math.min(1, lip + 0.0025 * k);
        l.lip = Math.max(l.lip, lip);
        l.prog += lspd() / 60.0 * k;
        if (l.prog >= COAT_M && st[2] == null) {
            l.qCoat = window(l.cw, 20, 1, 4) * window(l.res, 0, 0.5, 0.8) * l.crack * (1 - l.lip * 0.6);
            l.stage = 2; l.prog = 0; st[2] = l; st[1] = null;
            note(String.format(Locale.ROOT, "LOT %d coated: %.1f mg/cm2, NMP %.2f %%, streaks %.0f %% -> calender (q %.0f %%)", l.id, l.cw, l.res, l.lip * 100, l.qCoat * 100));
            PackSounds.play(world, pos, "machine.clunk", 0.6f, 1.1f);
        }
    }

    void calender(double k) {
        Lot l = st[2];
        if (l == null) return;
        double solid = l.cw * 3.4;                                   // µm of solid material
        l.por = clamp(100 * (1 - solid / calGap()), 0, 80);
        double wrinkle = calGap() < solid * 1.25 ? 0.5 : 1;
        l.prog += 1 / 30.0 * k * lspd() / 6.0;
        if (l.prog >= 1 && st[3] == null) {
            l.qCal = window(l.por, 32.5, 2.5, 10) * wrinkle;
            l.stage = 3; l.prog = 0; st[3] = l; st[2] = null;
            note(String.format(Locale.ROOT, "LOT %d calendered to %.0f %% porosity%s -> winder", l.id, l.por, wrinkle < 1 ? " - FOIL WRINKLED" : ""));
        }
    }

    void wind(double k) {
        Lot l = st[3];
        if (l == null) return;
        l.prog += 1 / 8.0 * k;
        if (l.prog >= 1 && l.wound < CELLS) {
            l.prog = 0;
            int t = ten();
            double shortP = (t > 20 ? (t - 20) * 0.04 : 0) + (1 - l.qCoat) * 0.25 + (1 - l.qCal) * 0.15 + l.bub / 100 * 0.3;
            double qw = t < 8 ? 0.7 : window(t, 15, 5, 15);
            l.wound++;
            if (world.rand.nextDouble() < shortP) { l.bad++; scrapped++; note("LOT " + l.id + " cell " + l.wound + " HI-POT FAIL (short) - rejected"); PackSounds.play(world, pos, "ui.beep_error", 0.5f, 1f); }
            else { l.good++; l.qWind = Math.min(l.qWind, qw); }
        }
        if (l.wound >= CELLS && st[4] == null) {
            l.stage = 4; l.prog = 0; st[4] = l; st[3] = null;
            note("LOT " + l.id + " wound: " + l.good + " pass hi-pot, " + l.bad + " rejected -> fill");
            if (l.good == 0) { st[4] = null; event("LOT " + l.id + " - every cell failed hi-pot"); }
        }
    }

    void fill(double k) {
        Lot l = st[4];
        if (l == null) return;
        if (dew > -35 || !vac()) return;                             // waits for a dry room and the vacuum
        l.prog += 1 / (6.0 * l.good) * k;
        if (l.prog >= 1) {
            l.qFill = window(dew, -60, 20, 30);
            ItemStack cells = ItemTech8.make(ItemTech8.M.UNFORMED_CELL, l.good, l.q() - world.rand.nextInt(4), l.id);
            if (!deliver(cells)) { l.prog = 1; return; }
            made += l.good;
            event(String.format(Locale.ROOT, "LOT %d complete: %d cells, quality %d %% (mix %.0f coat %.0f cal %.0f wind %.0f fill %.0f)", l.id, l.good, l.q(), l.qMix * 100, l.qCoat * 100, l.qCal * 100, l.qWind * 100, l.qFill * 100));
            PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f);
            st[4] = null;
        }
    }

    void panel(boolean on, boolean run) {
        Lot m = st[0], c = st[1];
        put("run", on && run); put("esd", powered() && estop()); put("hold", on && held);
        put("mixl", on && run && m != null); put("vacl", on && vac()); put("chl", on && chill());
        put("coatl", on && run && c != null && !ovenTrip); put("ovenl", on && Math.abs(ovenT - ovenSp()) < 5); put("lell", on && lel > 25); put("tripl", on && ovenTrip);
        put("call", on && run && st[2] != null); put("wndl", on && run && st[3] != null); put("filll", on && run && st[4] != null && dew <= -35 && vac());
        put("dryl", on && dew <= -35); put("nmpl", on && nmp()); put("lipl", on && lip > 0.35);
        put("g_rpm", m != null && run ? rpm() * 100 / 1600 : 0); put("g_ovn", (int) clamp((ovenT - 25) / 175 * 100, 0, 100)); put("g_lel", (int) clamp(lel * 2, 0, 100));
        put("g_dew", (int) clamp((-dew - 10) / 50 * 100, 0, 100)); put("g_heat", (int) heat);
        text("visc", m != null ? String.format(Locale.ROOT, "%.1f PA.S", m.visc) : "---");
        text("mtemp", m != null ? String.format(Locale.ROOT, "%.0f C %.0f%%", m.mtemp, m.disp) : "--");
        text("cw", c != null ? String.format(Locale.ROOT, "%.1f MG", c.cw) : "--.-");
        text("ovt", String.format(Locale.ROOT, "%.0f/%d C", ovenT, ovenSp()));
        text("lel", String.format(Locale.ROOT, "LEL %.0f%%", lel));
        text("por", st[2] != null ? String.format(Locale.ROOT, "POR %.0f%%", st[2].por) : "POR --");
        text("ten", String.format(Locale.ROOT, "%d N %d/%d", ten(), st[3] == null ? 0 : st[3].wound, CELLS));
        text("dew", String.format(Locale.ROOT, "DP %.0f C", dew));
        text("made", String.format(Locale.ROOT, "MADE %d", made));
        text("lot", String.format(Locale.ROOT, "LOT %d", nextLot - 1));
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start":
                if (!runKey()) return "§cRUN key is OFF";
                if (estop()) return "§cE-STOP is in" + (ownEstop() ? "" : " (DCS ESD)");
                if (ovenTrip) return "§cOven tripped - PURGE first";
                started = true; held = false; event("LINE START (" + who(p) + ")"); return "§aLine started - lots are charged from the raw-material store";
            case "stop": started = false; event("LINE STOP (" + who(p) + ")"); return "§eLine stopped - lots stay where they are";
            case "hold": if (!started) return "§7Not running"; held = !held; note(held ? "HOLD" : "RESUME"); return held ? "§eHOLD - every station paused" : "§aResumed";
            case "purge":
                if (!ovenTrip) return "§7Oven not tripped";
                if (!nmp()) return "§cSwitch NMP RECOVERY on before purging";
                if (lel > 10) { lel *= 0.5; return String.format(Locale.ROOT, "§eOven purging with fresh air - %.0f %% LEL, purge again under 10 %%", lel); }
                ovenTrip = false; event("OVEN PURGED + RESET (" + who(p) + ")"); return "§aOven purged - heaters may restart";
            case "clean":
                if (running() && st[1] != null) return "§cStop the coater (between lots, or STOP / HOLD) to clean the die lip";
                lip = 0; if (st[1] != null) st[1].lip = 0; event("DIE LIP CLEANED (" + who(p) + ")"); PackSounds.play(world, pos, "machine.wash", 0.6f, 1.2f); return "§aDie lip wiped clean";
            case "sample": {
                Lot m = st[0];
                if (m == null) return "§7Mixer empty - no slurry to sample";
                lastSample = world.getTotalWorldTime();
                String r = String.format(Locale.ROOT, "SLURRY SAMPLE lot %d: viscosity %.2f Pa.s, %.1f C, dispersion %.0f %%, bubbles %.0f %%, gel %.1f %%", m.id, m.visc, m.mtemp, m.disp, m.bub, m.gel);
                note(r); return "§b" + r;
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Battery Electrode Line " + tag(), (running() ? "§aRUN" : held ? "§eHOLD" : "§7STOP") + (estop() ? " §cE-STOP" : "") + " §f" + made + " cells", page,
                "OVERVIEW", "TRENDS", "MIX + COAT", "CAL WIND FILL", "MATERIALS", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("OVEN C", 0xFF6040, 25, 200, ovenSp(), tOvn.get()).pen("COAT mg", 0x60FF60, 0, 40, 20, tCw.get()).pen("LEL %", 0xFFB020, 0, 100, 25, tLel.get())
                        .pen("DEW C", 0x60C0FF, -60, 0, -35, tDew.get()).pen("VISC Pa.s", 0xE060FF, 0, 15, 5, tVisc.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Oven §f%.1f C §7SP §f%d C §7heaters §f%.0f %%  §7LEL §f%.0f %%  §7dew point §f%.0f C", ovenT, ovenSp(), heat, lel, dew));
                s.button("s_oven", "OVEN SP", Pg.BLUE).button("k_nmp", "NMP REC", Pg.PURPLE).button("k_dry", "DRY ROOM", Pg.CYAN).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                Lot m = st[0], c = st[1];
                s.line("§eSLURRY MIXER §7(planetary, " + rpm() + " rpm, chiller " + (chill() ? "§aON" : "§cOFF") + "§7, vacuum " + (vac() ? "§aON" : "§cOFF") + "§7)");
                if (m != null) {
                    s.bar("DISPERSION", m.disp, 100, m.disp >= 95 ? Pg.GREEN : Pg.BLUE, f0(m.disp) + " %");
                    s.bar("SLURRY C", m.mtemp, 50, m.mtemp > 38 ? Pg.RED : Pg.GREEN, f1s(m.mtemp) + " C");
                    s.bar("VISCOSITY", m.visc, 15, Math.abs(m.visc - 5) <= 1 ? Pg.GREEN : Pg.AMBER, f1s(m.visc) + " Pa.s");
                    s.line(String.format(Locale.ROOT, "§7lot %d · bubbles §f%.0f %% §7· gel §f%.1f %%", m.id, m.bub, m.gel));
                } else s.line("§8mixer empty");
                s.line("§eSLOT-DIE COATER + OVEN §7(gap " + gap() + " um, " + lspd() + " m/min, oven SP " + ovenSp() + " C)");
                if (c != null) {
                    s.bar("COAT WT", c.cw, 40, Math.abs(c.cw - 20) <= 1 ? Pg.GREEN : Pg.AMBER, f1s(c.cw) + " mg/cm2");
                    s.bar("NMP RESID", c.res, 2, c.res < 0.5 ? Pg.GREEN : Pg.RED, f2(c.res) + " %");
                    s.bar("LENGTH", c.prog, COAT_M, Pg.BLUE, f1s(c.prog) + " / " + f0(COAT_M) + " m");
                } else s.line("§8coater idle");
                s.bar("DIE LIP", lip * 100, 100, lip > 0.35 ? Pg.RED : Pg.GREEN, f0(lip * 100) + " % build-up");
                s.button("s_rpm", "RPM", Pg.BLUE).button("k_chill", "CHILLER", Pg.CYAN).button("k_vac", "VACUUM", Pg.CYAN).button("sample", "SAMPLE", Pg.PURPLE)
                        .button("s_gap", "GAP", Pg.BLUE).button("s_lspd", "SPEED", Pg.BLUE).button("clean", "CLEAN LIP", Pg.GREEN).button("purge", "PURGE", Pg.AMBER);
            }
            case 3 -> {
                Lot l = st[2], w = st[3], f = st[4];
                s.line("§eCALENDER §7roll gap §f" + calGap() + " um" + (l != null ? String.format(Locale.ROOT, " §7lot %d porosity §f%.0f %%", l.id, l.por) : " §8idle"));
                if (l != null) s.bar("POROSITY", l.por, 60, l.por >= 30 && l.por <= 35 ? Pg.GREEN : Pg.AMBER, f0(l.por) + " %  (30-35)");
                s.line("§eWINDER §7tension §f" + ten() + " N" + (w != null ? String.format(Locale.ROOT, " §7lot %d wound %d/%d, hi-pot pass %d fail %d", w.id, w.wound, CELLS, w.good, w.bad) : " §8idle"));
                s.line("§eELECTROLYTE FILL §7dry room dew point §f" + f0(dew) + " C " + (dew <= -35 ? "§aDRY" : "§cWET - fill waits") + (f != null ? String.format(Locale.ROOT, " §7lot %d %.0f %%", f.id, f.prog * 100) : ""));
                s.bar("DEW POINT", -dew, 60, dew <= -35 ? Pg.GREEN : Pg.RED, f0(dew) + " C");
                s.button("s_cal", "ROLL GAP", Pg.BLUE).button("s_ten", "TENSION", Pg.BLUE).button("k_dry", "DEHUMID", Pg.CYAN).button("k_vac", "VACUUM", Pg.CYAN);
            }
            case 4 -> {
                s.line("§ePer lot (" + CELLS + " cells):");
                for (String b : bom(recipe())) s.line("  " + b);
                s.line(String.format(Locale.ROOT, "§7Lots §f%d §7· cells made §f%d §7· scrapped §f%d §7· yield §f%.0f %%", lots, made, scrapped, made + scrapped > 0 ? made * 100.0 / (made + scrapped) : 0));
                s.line(String.format(Locale.ROOT, "§7Drawing §f%.1f kW §7from %s", watts() / 1000, mains.what));
                s.button("inv", "RAW STORE", Pg.GREY).button("outv", "CELL STORE", Pg.GREY);
            }
            case 5 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                String[] nm = {"MIXER", "COATER+OVEN", "CALENDER", "WINDER", "FILL"};
                String[] act = {"sample", "clean", "", "", ""};
                for (int i = 0; i < 5; i++) {
                    Lot l = st[i];
                    int col = !live() ? Pg.GREY : i == 1 && ovenTrip ? Pg.RED : l == null ? Pg.GREY : running() ? Pg.GREEN : Pg.AMBER;
                    s.box(2 + i * 19.5, 14, 16, 14, col, nm[i] + (l == null ? "" : " L" + l.id), act[i]);
                    if (i < 4) s.pipe(18 + i * 19.5, 21, 21.5 + i * 19.5, 21, 0x90A0B0, running() && st[i] != null);
                }
                s.box(2, 2, 16, 8, Pg.BLUE, "RAW " + inItems(), "inv");
                s.pipe(10, 10, 10, 14, 0x90A0B0, false);
                s.box(82, 34, 16, 10, Pg.PURPLE, "CELLS OUT", "outv");
                s.pipe(90, 28, 90, 34, 0x90A0B0, false);
                s.box(30, 34, 22, 10, ovenTrip ? Pg.RED : lel > 25 ? Pg.AMBER : Pg.GREEN, "LEL " + f0(lel) + "%", "purge");
                s.box(56, 34, 22, 10, dew <= -35 ? Pg.GREEN : Pg.RED, "DEW " + f0(dew) + "C", "");
                s.line(String.format(Locale.ROOT, "§7Oven §f%.0f / %d C §7· LEL §f%.0f %% §7· dew §f%.0f C §7· die lip §f%.0f %% §7· made §f%d §7scrap §f%d", ovenT, ovenSp(), lel, dew, lip * 100, made, scrapped));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("hold", "HOLD", Pg.AMBER).button("ack", "ACK", Pg.AMBER).button("inv", "RAW", Pg.GREY).button("outv", "OUT", Pg.GREY);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        saveStores(t);
        NBTTagList l = new NBTTagList();
        for (Lot x : st) if (x != null) l.appendTag(x.save());
        t.setTag("lots", l);
        t.setDouble("ovenT", ovenT); t.setDouble("lel", lel); t.setDouble("dew", dew); t.setDouble("lip", lip); t.setDouble("mixT", mixT);
        t.setBoolean("on", started); t.setBoolean("held", held); t.setBoolean("trip", ovenTrip);
        t.setInteger("nlots", lots); t.setInteger("made", made); t.setInteger("scrap", scrapped); t.setInteger("next", nextLot);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        loadStores(t);
        Arrays.fill(st, null);
        NBTTagList l = t.getTagList("lots", 10);
        for (int i = 0; i < l.tagCount(); i++) { Lot x = Lot.load(l.getCompoundTagAt(i)); if (x.stage >= 0 && x.stage < 5) st[x.stage] = x; }
        ovenT = t.hasKey("ovenT") ? t.getDouble("ovenT") : 25; lel = t.getDouble("lel"); dew = t.hasKey("dew") ? t.getDouble("dew") : -10; lip = t.getDouble("lip"); mixT = t.hasKey("mixT") ? t.getDouble("mixT") : 22;
        started = t.getBoolean("on"); held = t.getBoolean("held"); ovenTrip = t.getBoolean("trip");
        lots = t.getInteger("nlots"); made = t.getInteger("made"); scrapped = t.getInteger("scrap"); nextLot = Math.max(1, t.getInteger("next"));
    }

    // ---- self-test: the process maths without a world ----------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // the textbook settings give a good cell: gap 200 um -> 20 mg/cm2, 120 C at 6 m/min -> under 0.5 % NMP, gap 100 -> 32 % porosity
        double visc = 12 - 7.4 * 0.95 - 0.04 * 3;
        double cw = 200 * 0.1 * (1 - (visc - 5) * 0.03);
        if (Math.abs(cw - 20) > 1) bad.add(String.format(Locale.ROOT, "coat weight at gap 200: %.2f mg/cm2", cw));
        double res = 2.0 * Math.exp(-(120 - 60) / 30.0);
        if (res >= 0.5) bad.add("120 C does not dry 6 m/min: " + res);
        if (2.0 * Math.exp(-(90 - 60) / 30.0) * (10 / 6.0) < 0.5) bad.add("90 C at 10 m/min should leave the coat wet");
        double por = 100 * (1 - cw * 3.4 / 100);
        if (por < 30 || por > 35) bad.add(String.format(Locale.ROOT, "porosity at gap 100: %.1f %%", por));
        // the oven loop reaches 120 C within 3 minutes and holds it
        Pid pid = new Pid();
        double t = 25;
        for (int i = 0; i < 180; i++) { double u = pid.step((t - 25) / 175 * 100, (120 - 25) / 175.0 * 100, 3.0, 40, 0, 1); for (int j = 0; j < 4; j++) t += (25 + 175 * u / 100 - t) * 0.02; }
        if (Math.abs(t - 120) > 3) bad.add(String.format(Locale.ROOT, "oven loop: 120 C target, %.1f C after 3 min", t));
        // the chiller keeps a 1200 rpm mix under 40 C, without it 1600 rpm gels
        if (22 + 9 * Math.pow(1200 / 1600.0, 2) >= 40) bad.add("chilled 1200 rpm runs hot");
        if (22 + 34 * 1.0 <= 40) bad.add("unchilled 1600 rpm should run hot");
        if (window(5, 5, 1, 3) != 1 || window(10, 5, 1, 3) != 0) bad.add("quality window");
        return bad;
    }
}
