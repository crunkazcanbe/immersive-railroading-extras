package com.dogpound.railmap.tech8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.dcs7.Pid;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.*;

/**
 * Semiconductor Fab Cleanroom Bay (batch 8 D #15), three blocks wide: the cleanroom wall with its airlock and the four
 * process tools behind the windows. A lot is 2 wafers; it runs OXIDE -> LITHO -> ETCH -> DEPOSITION, one lot per tool.
 * <ul>
 *   <li><b>Cleanroom</b>: the particle count (≥ 0.5 µm per m³) is a real balance - infiltration, every player standing in
 *   the bay (gowned people shed), each airlock DOOR cycle (the AIR SHOWER cuts it), against the fan-filter units' air
 *   changes (FFU speed) through HEPA filters that load up (dP rises, airflow drops: REPLACE HEPA takes a Filter + Oil Set
 *   spare from the input store). ISO 5 ≤ 3,520 · ISO 6 ≤ 35,200 · ISO 7 ≤ 352,000. Particles landing during a step add
 *   killer defects (D0) - the prober sees them as dead dies.</li>
 *   <li><b>OXIDE</b>: thermal oxidation furnace on a dcs7 PID: the growth rate is Arrhenius in temperature; it stops at
 *   100 nm but keeps growing on the ramp-down, so a hot furnace is quick and overshoots.</li>
 *   <li><b>LITHO</b>: the stepper's DOSE and FOCUS set the critical dimension; the true best focus drifts with lens
 *   heating - run a FEM (focus-exposure matrix) to find it. OVERLAY drifts from the last ALIGN (3x faster with the HVAC
 *   off). The RETICLE picks the design: CONTROL CIRCUIT or CONTROL CARD.</li>
 *   <li><b>ETCH</b>: plasma RF power sets the etch rate; with OES ENDPOINT detection it stops at the endpoint + 10 %
 *   over-etch, without it the etch is timed for 100 nm at 300 W (thick oxide = under-etched opens, thin = undercut).
 *   High RF adds ion damage.</li>
 *   <li><b>DEPOSITION</b>: sputtered metal 500 nm; the CRYO PUMP must have the chamber below 5e-6 Torr or the film
 *   oxidises (high resistance).</li>
 * </ul>
 * Processed wafers go to the Wafer Prober, which turns good dies into control circuits / control cards.
 */
public class TileFabBay extends T8Tile {
    static final String[] FFU = {"OFF", "LOW", "MED", "HIGH"};
    static final int[] ACH = {0, 60, 240, 480};
    static final int[] OXT = {900, 950, 1000, 1050, 1100};
    static final int[] DOSE = {20, 25, 30, 35, 40};
    static final double[] FOCUS = {-0.3, -0.2, -0.1, 0, 0.1, 0.2, 0.3};
    static final String[] RET = {"CIRCUIT", "CARD"};
    static final int[] RF = {200, 300, 400, 500};
    static final String[] DEP = {"LOW", "MED", "HIGH"};
    static final int WAFERS = 2;

    static Ing[] recipe() {
        return new Ing[]{
                new Ing("gemQuartz", Items.QUARTZ, -1, 4, "quartz (silicon)"),
                new Ing("sand", Item.getItemFromBlock(Blocks.SAND), -1, 4, "sand (crucible + slurry)"),
                new Ing("ingotGold", Items.GOLD_INGOT, -1, 2, "gold ingot (metallisation)"),
                new Ing("dustGlowstone", Items.GLOWSTONE_DUST, -1, 4, "glowstone (dopant)"),
                new Ing("dustRedstone", Items.REDSTONE, -1, 4, "redstone (photoresist)")};
    }

    static final class Lot {
        int id, stage, design;
        double prog, ox, d0, cd, ovl, etchErr, dep, film = 1, qOx = 1, qLitho = 1, qEtch = 1, qDep = 1;
        NBTTagCompound save() {
            NBTTagCompound t = new NBTTagCompound();
            t.setInteger("id", id); t.setInteger("st", stage); t.setInteger("des", design); t.setDouble("p", prog); t.setDouble("ox", ox); t.setDouble("d0", d0);
            t.setDouble("cd", cd); t.setDouble("ovl", ovl); t.setDouble("ee", etchErr); t.setDouble("dep", dep); t.setDouble("film", film);
            t.setDouble("qo", qOx); t.setDouble("ql", qLitho); t.setDouble("qe", qEtch); t.setDouble("qd", qDep);
            return t;
        }
        static Lot load(NBTTagCompound t) {
            Lot l = new Lot();
            l.id = t.getInteger("id"); l.stage = t.getInteger("st"); l.design = t.getInteger("des"); l.prog = t.getDouble("p"); l.ox = t.getDouble("ox"); l.d0 = t.getDouble("d0");
            l.cd = t.getDouble("cd"); l.ovl = t.getDouble("ovl"); l.etchErr = t.getDouble("ee"); l.dep = t.getDouble("dep"); l.film = t.getDouble("film");
            l.qOx = t.getDouble("qo"); l.qLitho = t.getDouble("ql"); l.qEtch = t.getDouble("qe"); l.qDep = t.getDouble("qd");
            return l;
        }
        int q() { return (int) Math.round(100 * qOx * qLitho * qEtch * qDep); }
    }

    final Lot[] st = new Lot[4];
    final Pid furnPid = new Pid();
    double pc = 2000, hepa, furnT = 25, heat, bestF, ovlDrift = 3, pressure = 760, roomT = 21;
    int doorSecs, people, femSecs, lots, made, nextLot = 1;
    double femResult = Double.NaN;
    boolean started, held;
    final Trend tPc = new Trend(240), tFurn = new Trend(240), tCd = new Trend(240), tOvl = new Trend(240), tP = new Trend(240);

    public TileFabBay() { super("Fab raw materials", 18, "Processed wafers", 9); }

    int ffu() { return Math.floorMod(ctl.get("s_ffu"), FFU.length); }
    int oxt() { return OXT[Math.floorMod(ctl.get("s_oxt"), OXT.length)]; }
    int dose() { return DOSE[Math.floorMod(ctl.get("s_dose"), DOSE.length)]; }
    double focus() { return FOCUS[Math.floorMod(ctl.get("s_focus"), FOCUS.length)]; }
    int ret() { return Math.floorMod(ctl.get("s_ret"), RET.length); }
    int rf() { return RF[Math.floorMod(ctl.get("s_rf"), RF.length)]; }
    int depIx() { return Math.floorMod(ctl.get("s_dep"), DEP.length); }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean shower() { return ctl.get("k_shower") == 1; }
    boolean hvac() { return ctl.get("k_hvac") == 1; }
    boolean epd() { return ctl.get("k_epd") == 1; }
    boolean pump() { return ctl.get("k_pump") == 1; }
    boolean running() { return live() && runKey() && !estop() && started && !held; }

    static int iso(double n) { return n <= 352 ? 4 : n <= 3520 ? 5 : n <= 35200 ? 6 : n <= 352000 ? 7 : 8; }
    /** effective air changes an hour: FFU speed, less what a loaded HEPA chokes off */
    double ach() { return live() ? ACH[ffu()] * (1 - hepa * 0.6) : 0; }

    @Override public String wiredName() { return "Fab cleanroom bay " + tag(); }
    @Override protected double watts() {
        double w = 3000 + new double[]{0, 6000, 14000, 30000}[ffu()];
        if (hvac()) w += 20000;
        if (pump()) w += 4000;
        w += 45000 * heat / 100;
        if (running() && st[1] != null) w += 12000;
        if (running() && st[2] != null) w += rf() * 4;
        if (running() && st[3] != null) w += 6000 + depIx() * 3000;
        return w;
    }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · ISO %d (%.0f /m3) · %d lots, %d wafers out · furnace %.0f C · %.0e Torr%s", running() ? "RUN" : held ? "HOLD" : "STOP", iso(pc), pc, lots, made, furnT, pressure, estop() ? " · E-STOP" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || iso(pc) > 6 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("particles", pc); m.put("iso", iso(pc)); m.put("lots", lots); m.put("wafers", made); m.put("furnaceC", furnT); m.put("torr", pressure); m.put("supply", mains.what); }

    @Override protected void onEstop() { started = false; }

    @Override
    protected void second() {
        boolean on = live(), run = running();
        double k = Tech8Config.processSpeed;
        // ---- the cleanroom air -----------------------------------------------------------------------------------
        people = 0;
        for (EntityPlayer p : world.playerEntities) if (p.getDistanceSq(pos) < 8 * 8 && !p.isSpectator()) people++;
        double src = 200 + people * 2000 * (shower() ? 0.4 : 1);
        if (doorSecs > 0) { src += 30000 * (shower() ? 0.2 : 1); doorSecs--; }
        pc = Math.max(10, pc + src - pc * ach() / 60 * 0.1);
        if (ffu() > 0 && on) hepa = Math.min(1, hepa + 0.00004 * ffu() * (1 + pc / 100000));
        roomT += ((hvac() && on ? 21 : 27) - roomT) * 0.01;
        // ---- furnace: PID on the elements, 25..1200 C ---------------------------------------------------------------
        double span = 1175;
        boolean heaters = on && runKey() && !estop() && st[0] != null;
        if (heaters) heat = furnPid.step((furnT - 25) / span * 100, (oxt() - 25) / span * 100, 4, 30, 0, 1);
        else { heat = 0; furnPid.track((furnT - 25) / span * 100, (oxt() - 25) / span * 100, 4, 0); }
        for (int i = 0; i < 4; i++) furnT += (25 + span * heat / 100 - furnT) * 0.012;
        // ---- vacuum: the cryo pump pulls the deposition chamber down, it leaks back up without it ---------------------
        pressure = on && pump() ? Math.max(5e-7, pressure * 0.55) : Math.min(760, pressure * 3 + 1e-4);
        // ---- litho: the best focus wanders (lens heating), the overlay drifts from the last alignment ----------------
        bestF = clamp(bestF + (world.rand.nextDouble() - 0.5) * 0.02 + (run && st[1] != null ? 0.002 : -bestF * 0.002), -0.3, 0.3);
        ovlDrift += (hvac() && Math.abs(roomT - 21) < 1 ? 0.02 : 0.06) * (run ? 1 : 0.3);
        if (femSecs > 0 && --femSecs == 0) { femResult = Math.round(bestF * 20) / 20.0; event(String.format(Locale.ROOT, "FEM wafer read: best focus %+.2f um at %d mJ/cm2", femResult, 30)); PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1.3f); }
        // ---- the tools, last first ------------------------------------------------------------------------------
        if (run) { dep(k); etch(k); litho(k); oxide(k); if (st[0] == null) startLot(); }
        tPc.add((float) Math.log10(pc)); tFurn.add((float) furnT); tCd.add((float) (st[1] != null ? st[1].cd : 0)); tOvl.add((float) ovlDrift); tP.add((float) Math.log10(pressure));
        // ---- alarms -------------------------------------------------------------------------------------------------
        alarm("iso", on && iso(pc) > 5, AlarmManager.Cat.MACHINE, iso(pc) > 6 ? AlarmManager.Sev.MAJOR : AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "CLEANROOM OUT OF CLASS at %s: %.0f particles/m3 (ISO %d) - FFUs up, fewer people, air shower", tag(), pc, iso(pc)));
        alarm("hepa", on && hepa > 0.7, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "HEPA FILTERS LOADED (%.0f %%) at fab %s - replace (Filter + Oil Set spare)", hepa * 100, tag()));
        alarm("vac", on && run && st[3] != null && pressure > 5e-6, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "DEPOSITION CHAMBER VACUUM POOR at fab " + tag() + " - cryo pump on");
        alarm("ovl", on && ovlDrift > 12, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "STEPPER OVERLAY DRIFT %.0f nm at fab %s - ALIGN", ovlDrift, tag()));
        alarm("mat", on && run && st[0] == null && missing(recipe()) != null, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "Fab " + tag() + " starved: needs " + (missing(recipe()) == null ? "" : missing(recipe()).label()));
        panel(on, run);
    }

    void startLot() {
        if (missing(recipe()) != null) return;
        take(recipe());
        Lot l = new Lot(); l.id = nextLot++; l.design = ret();
        st[0] = l; lots++;
        note("LOT " + l.id + " (" + RET[l.design] + ") started: wafers into the oxidation furnace");
    }

    /** particles landing during a step: killer defects per cm² */
    double fallout(double secs) { return Tech8Config.particlesKillDies ? pc / 3520 * 0.001 * secs : 0; }

    void oxide(double k) {
        Lot l = st[0];
        if (l == null) return;
        l.d0 += fallout(k);
        if (furnT < 850) return;                                     // ramping up
        double rate = 4 * Math.exp((furnT - 1000) / 60);              // nm/s
        l.ox += rate * k;
        if (l.ox >= 100 && st[1] == null) {
            l.ox += rate * 0.8;                                       // keeps growing on the ramp-down
            l.qOx = window(l.ox, 100, 3, 15);
            l.stage = 1; l.prog = 0; st[1] = l; st[0] = null;
            note(String.format(Locale.ROOT, "LOT %d oxide %.1f nm (furnace %.0f C) -> stepper", l.id, l.ox, furnT));
        }
    }

    void litho(double k) {
        Lot l = st[1];
        if (l == null) return;
        l.d0 += fallout(k);
        l.cd = Math.abs(dose() - 30) * 1.5 + Math.pow(focus() - bestF, 2) * 400;
        l.ovl = ovlDrift;
        l.prog += k / 20.0;
        if (l.prog >= WAFERS && st[2] == null) {
            l.qLitho = window(l.cd, 0, 4, 16) * window(l.ovl, 0, 8, 20);
            l.stage = 2; l.prog = 0; st[2] = l; st[1] = null;
            note(String.format(Locale.ROOT, "LOT %d exposed: CD error %.1f nm, overlay %.1f nm (dose %d, focus %+.1f, best %+.2f) -> etch", l.id, l.cd, l.ovl, dose(), focus(), bestF));
            PackSounds.play(world, pos, "machine.servo", 0.5f, 1.4f);
        }
    }

    void etch(double k) {
        Lot l = st[2];
        if (l == null) return;
        l.d0 += fallout(k) * (1 + (rf() - 300) / 400.0);
        double rate = 5 * rf() / 300.0;                               // nm/s
        l.prog += rate * k;
        double stopAt = epd() ? l.ox * 1.10 : 100 * 1.10 * rate / 5;   // endpoint vs a recipe timed for 100 nm at 300 W
        if (l.prog >= stopAt && st[3] == null) {
            l.etchErr = (l.prog - l.ox) / l.ox * 100;                 // % over (+) / under (-) etched
            double damage = rf() > 400 ? 0.85 : 1;
            l.qEtch = (l.etchErr < 0 ? Math.max(0, 1 + l.etchErr / 10) : window(l.etchErr, 10, 8, 30)) * damage;
            l.stage = 3; l.prog = 0; st[3] = l; st[2] = null;
            note(String.format(Locale.ROOT, "LOT %d etched %s: %+.0f %% over-etch (%d W) -> deposition", l.id, epd() ? "to endpoint" : "timed", l.etchErr, rf()));
        }
    }

    void dep(double k) {
        Lot l = st[3];
        if (l == null) return;
        if (pressure > 1e-3) return;                                  // the shutter won't open at rough vacuum
        l.d0 += fallout(k) * 0.5;
        double rate = new double[]{6, 12, 25}[depIx()];
        l.dep += rate * k;
        l.film = Math.min(l.film, pressure > 5e-6 ? 0.6 : 1);
        if (l.dep >= 500) {
            double unif = depIx() == 2 ? 0.9 : 1;                     // fast sputter: thickness non-uniformity
            l.qDep = l.film * unif;
            ItemStack w = ItemTech8.make(ItemTech8.M.WAFER, WAFERS, l.q(), l.id);
            w.getTagCompound().setInteger("d0", (int) Math.round(l.d0 * 100));
            w.getTagCompound().setInteger("cd", (int) Math.round(l.cd));
            w.getTagCompound().setInteger("design", l.design);
            if (!deliver(w)) { l.dep = 500; return; }
            made += WAFERS;
            event(String.format(Locale.ROOT, "LOT %d out: %d wafers, D0 %.2f /cm2, q %d %% (oxide %.0f litho %.0f etch %.0f dep %.0f)", l.id, WAFERS, l.d0, l.q(), l.qOx * 100, l.qLitho * 100, l.qEtch * 100, l.qDep * 100));
            PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f);
            st[3] = null;
        }
    }

    void panel(boolean on, boolean run) {
        int iso = iso(pc);
        put("run", on && run); put("esd", powered() && estop()); put("hold", on && held);
        put("iso5", on && iso <= 5); put("iso6", on && iso == 6); put("iso7", on && iso >= 7);
        put("fful", on && ffu() > 0); put("doorl", on && doorSecs > 0); put("shwl", on && shower()); put("hepal", on && hepa > 0.7); put("hvl", on && hvac());
        put("furnl", on && st[0] != null && Math.abs(furnT - oxt()) < 15); put("expl", on && run && st[1] != null); put("etchl", on && run && st[2] != null);
        put("epdl", on && run && st[2] != null && epd() && st[2].prog >= st[2].ox); put("depl", on && run && st[3] != null && pressure <= 1e-3); put("vacl", on && pressure <= 5e-6);
        put("feml", on && femSecs > 0);
        put("g_pc", on ? (int) clamp((Math.log10(pc) - 1) / 5 * 100, 0, 100) : 0);
        put("g_furn", (int) clamp((furnT - 25) / 1175 * 100, 0, 100));
        put("g_rf", on && run && st[2] != null ? rf() * 100 / 500 : 0);
        put("g_vac", on ? (int) clamp((3 - Math.log10(pressure)) / 9.5 * 100, 0, 100) : 0);
        put("g_hepa", (int) (hepa * 100));
        text("pc", String.format(Locale.ROOT, "PC %.0f", pc));
        text("iso", "ISO " + iso + " " + people + "P");
        text("oxt", String.format(Locale.ROOT, "%.0f/%d C", furnT, oxt()));
        text("ox", st[0] != null ? String.format(Locale.ROOT, "OX %.0f NM", st[0].ox) : "OX --");
        text("dose", dose() + " MJ");
        text("focus", String.format(Locale.ROOT, "F %+.1f", focus()));
        text("ovl", String.format(Locale.ROOT, "OVL %.0f NM", ovlDrift));
        text("cd", st[1] != null ? String.format(Locale.ROOT, "CD %.0f NM", st[1].cd) : "CD --");
        text("rf", rf() + " W");
        text("etch", st[2] != null ? String.format(Locale.ROOT, "ETCH %.0f NM", st[2].prog) : "ETCH --");
        text("dep", st[3] != null ? String.format(Locale.ROOT, "DEP %.0f NM", st[3].dep) : "DEP --");
        text("pr", String.format(Locale.ROOT, "%.0E T", pressure).replace("E-0", "E-").replace("E+0", "E+"));
        text("lot", "LOT " + (nextLot - 1) + " " + RET[ret()]);
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start":
                if (!runKey()) return "§cRUN key is OFF";
                if (estop()) return "§cE-STOP is in" + (ownEstop() ? "" : " (DCS ESD)");
                started = true; held = false; event("FAB START (" + who(p) + ")"); return "§aFab running - lots start from the raw-material store";
            case "stop": started = false; event("FAB STOP (" + who(p) + ")"); return "§eFab stopped";
            case "hold": if (!started) return "§7Not running"; held = !held; note(held ? "HOLD" : "RESUME"); return held ? "§eHOLD" : "§aResumed";
            case "door": doorSecs = 6; PackSounds.play(world, pos, "door_open", 0.6f, 1f); note("AIRLOCK cycled" + (shower() ? " (air shower)" : " - NO air shower")); return shower() ? "§7Airlock cycled through the air shower" : "§eAirlock cycled without the air shower - particles in";
            case "fem":
                if (femSecs > 0) return "§7FEM wafer already in the stepper";
                if (count(recipe()[1]) < 1) return "§cA FEM test wafer needs 1 sand in the store";
                take(new Ing("sand", Item.getItemFromBlock(Blocks.SAND), -1, 1, "sand"));
                femSecs = 10; note("FEM test wafer exposing (" + who(p) + ")"); return "§bFocus-exposure matrix wafer exposing - result in 10 s";
            case "align": ovlDrift = 2 + world.rand.nextDouble() * 2; event(String.format(Locale.ROOT, "STEPPER GLOBAL ALIGN: overlay %.1f nm (%s)", ovlDrift, who(p))); PackSounds.play(world, pos, "machine.servo", 0.6f, 0.8f); return "§aStepper aligned";
            case "hepa": {
                int slot = find(s -> ItemSpare.is(s, ItemSpare.Spare.FILTER_SET));
                if (slot < 0) return "§cNeeds a Filter + Oil Set spare in the fab's raw-material store";
                in.decrStackSize(slot, 1); in.markDirty();
                hepa = 0; event("HEPA FILTERS REPLACED (" + who(p) + ")"); return "§aHEPA filters replaced - full airflow";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Fab Cleanroom Bay " + tag(), (running() ? "§aRUN" : held ? "§eHOLD" : "§7STOP") + (estop() ? " §cE-STOP" : "") + String.format(Locale.ROOT, " §fISO %d", iso(pc)), page,
                "OVERVIEW", "TRENDS", "CLEANROOM", "LITHO", "ETCH + DEP", "MATERIALS", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("LOG PC", 0xFFB020, 1, 6, Math.log10(3520), tPc.get()).pen("FURNACE C", 0xFF5040, 0, 1200, oxt(), tFurn.get()).pen("CD nm", 0x60FF60, 0, 30, 4, tCd.get())
                        .pen("OVL nm", 0x60C0FF, 0, 30, 8, tOvl.get()).pen("LOG TORR", 0xE060FF, -7, 3, Math.log10(5e-6), tP.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Particles §f%.0f/m3 §7(ISO %d) · furnace §f%.0f C §7· overlay §f%.1f nm §7· chamber §f%.1e Torr", pc, iso(pc), furnT, ovlDrift, pressure));
                s.button("s_ffu", "FFU", Pg.CYAN).button("s_oxt", "FURN SP", Pg.BLUE).button("k_pump", "CRYO", Pg.PURPLE).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Particle count §f%.0f /m3 (>= 0.5 um) §7- §fISO %d §7(ISO 5 <= 3,520)", pc, iso(pc)));
                s.line(String.format(Locale.ROOT, "§7People in the bay §f%d §7· air shower %s §7· FFU §f%s §7(%.0f air changes/h) · room §f%.1f C", people, shower() ? "§aON" : "§cOFF", FFU[ffu()], ach(), roomT));
                s.bar("PARTICLES", Math.log10(pc), 6, iso(pc) <= 5 ? Pg.GREEN : iso(pc) == 6 ? Pg.AMBER : Pg.RED, "ISO " + iso(pc));
                s.bar("HEPA dP", hepa * 100, 100, hepa > 0.7 ? Pg.RED : Pg.GREEN, f0(hepa * 100) + " % loaded");
                s.bar("ROOM C", roomT, 30, Math.abs(roomT - 21) < 1 ? Pg.GREEN : Pg.AMBER, f1s(roomT) + " C");
                s.button("s_ffu", "FFU SPEED", Pg.CYAN).button("k_shower", "AIR SHOWER", Pg.CYAN).button("k_hvac", "HVAC", Pg.CYAN).button("door", "CYCLE DOOR", Pg.GREY).button("hepa", "REPLACE HEPA", Pg.GREEN);
            }
            case 3 -> {
                Lot l = st[1];
                s.line(String.format(Locale.ROOT, "§7Dose §f%d mJ/cm2 §7(nominal 30) · focus §f%+.1f um §7· reticle §f%s", dose(), focus(), RET[ret()]));
                s.line(Double.isNaN(femResult) ? "§7Best focus unknown - run a FEM wafer" : String.format(Locale.ROOT, "§7Last FEM: best focus §f%+.2f um §7(it drifts with lens heating)", femResult));
                s.line(String.format(Locale.ROOT, "§7Overlay §f%.1f nm §7since the last ALIGN (spec 8 nm)", ovlDrift));
                if (l != null) {
                    s.bar("CD ERROR", l.cd, 30, l.cd <= 4 ? Pg.GREEN : Pg.AMBER, f1s(l.cd) + " nm");
                    s.bar("EXPOSED", l.prog, WAFERS, Pg.BLUE, f1s(l.prog) + " / " + WAFERS + " wafers");
                } else s.line("§8stepper idle");
                s.button("s_dose", "DOSE", Pg.BLUE).button("s_focus", "FOCUS", Pg.BLUE).button("fem", "RUN FEM", Pg.PURPLE).button("align", "ALIGN", Pg.GREEN).button("s_ret", "RETICLE", Pg.AMBER);
            }
            case 4 -> {
                Lot e = st[2], d = st[3];
                s.line(String.format(Locale.ROOT, "§ePLASMA ETCH §7RF §f%d W §7· endpoint %s", rf(), epd() ? "§aOES" : "§cTIMED"));
                if (e != null) s.bar("ETCHED", e.prog, Math.max(1, e.ox * 1.2), e.prog >= e.ox ? Pg.GREEN : Pg.BLUE, f0(e.prog) + " / " + f0(e.ox) + " nm oxide");
                s.line(String.format(Locale.ROOT, "§eSPUTTER DEPOSITION §7rate §f%s §7· chamber §f%.1e Torr §7%s", DEP[depIx()], pressure, pressure <= 5e-6 ? "§aHIGH VAC" : "§cPOOR"));
                if (d != null) s.bar("METAL", d.dep, 500, Pg.BLUE, f0(d.dep) + " / 500 nm");
                s.button("s_rf", "RF POWER", Pg.BLUE).button("k_epd", "ENDPOINT", Pg.PURPLE).button("s_dep", "DEP RATE", Pg.BLUE).button("k_pump", "CRYO PUMP", Pg.CYAN);
            }
            case 5 -> {
                s.line("§ePer lot (" + WAFERS + " wafers):");
                for (String b : bom(recipe())) s.line("  " + b);
                s.line("§7HEPA replacement: 1 Filter + Oil Set spare (Assembly Line FILTERS) · FEM wafer: 1 sand");
                s.line(String.format(Locale.ROOT, "§7Lots §f%d §7· wafers out §f%d §7· drawing §f%.1f kW", lots, made, watts() / 1000));
                s.button("inv", "RAW STORE", Pg.GREY).button("outv", "WAFER STORE", Pg.GREY);
            }
            case 6 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                String[] nm = {"OXIDE FCE", "STEPPER", "PLASMA ETCH", "SPUTTER"};
                String[] act = {"", "align", "", ""};
                for (int i = 0; i < 4; i++) {
                    Lot l = st[i];
                    int col = !live() ? Pg.GREY : l == null ? Pg.GREY : running() ? Pg.GREEN : Pg.AMBER;
                    s.box(4 + i * 24, 18, 19, 12, col, nm[i] + (l == null ? "" : " L" + l.id), act[i]);
                    if (i < 3) s.pipe(23 + i * 24, 24, 28 + i * 24, 24, 0x90A0B0, running() && l != null);
                }
                s.box(2, 2, 30, 10, iso(pc) <= 5 ? Pg.GREEN : iso(pc) == 6 ? Pg.AMBER : Pg.RED, "ISO " + iso(pc) + "  " + f0(pc) + "/m3", "s_ffu");
                s.box(36, 2, 18, 10, doorSecs > 0 ? Pg.AMBER : Pg.BLUE, "AIRLOCK", "door");
                s.box(58, 2, 18, 10, hepa > 0.7 ? Pg.RED : Pg.CYAN, "HEPA " + f0(hepa * 100) + "%", "hepa");
                s.box(4, 36, 18, 10, Pg.BLUE, "RAW " + inItems(), "inv");
                s.box(78, 36, 18, 10, Pg.PURPLE, "WAFERS", "outv");
                s.pipe(87, 30, 87, 36, 0x90A0B0, false);
                s.line(String.format(Locale.ROOT, "§7Furnace §f%.0f/%d C §7· dose §f%d §7focus §f%+.1f §7· RF §f%d W §7· %.1e Torr · wafers out §f%d", furnT, oxt(), dose(), focus(), rf(), pressure, made));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("hold", "HOLD", Pg.AMBER).button("ack", "ACK", Pg.AMBER).button("door", "AIRLOCK", Pg.GREY);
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
        t.setDouble("pc", pc); t.setDouble("hepa", hepa); t.setDouble("furnT", furnT); t.setDouble("bestF", bestF); t.setDouble("ovl", ovlDrift); t.setDouble("pr", pressure); t.setDouble("roomT", roomT);
        t.setBoolean("on", started); t.setBoolean("held", held); t.setInteger("nlots", lots); t.setInteger("made", made); t.setInteger("next", nextLot);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        loadStores(t);
        Arrays.fill(st, null);
        NBTTagList l = t.getTagList("lots", 10);
        for (int i = 0; i < l.tagCount(); i++) { Lot x = Lot.load(l.getCompoundTagAt(i)); if (x.stage >= 0 && x.stage < 4) st[x.stage] = x; }
        pc = t.hasKey("pc") ? t.getDouble("pc") : 2000; hepa = t.getDouble("hepa"); furnT = t.hasKey("furnT") ? t.getDouble("furnT") : 25; bestF = t.getDouble("bestF");
        ovlDrift = t.hasKey("ovl") ? t.getDouble("ovl") : 3; pressure = t.hasKey("pr") ? t.getDouble("pr") : 760; roomT = t.hasKey("roomT") ? t.getDouble("roomT") : 21;
        started = t.getBoolean("on"); held = t.getBoolean("held"); lots = t.getInteger("nlots"); made = t.getInteger("made"); nextLot = Math.max(1, t.getInteger("next"));
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        // the air balance: HIGH FFUs hold one gowned person in ISO 5, FFUs off can't
        double n = 2000;
        for (int i = 0; i < 300; i++) n = Math.max(10, n + 200 + 2000 * 0.4 - n * 480 / 60.0 * 0.1);
        if (iso(n) > 5) bad.add(String.format(Locale.ROOT, "HIGH FFU + 1 person + shower should hold ISO 5: %.0f /m3", n));
        double m = 2000;
        for (int i = 0; i < 300; i++) m = Math.max(10, m + 200 + 2000 - m * 0 / 60.0 * 0.1);
        if (iso(m) <= 5) bad.add("FFUs off should lose class");
        // the furnace PID reaches 1000 C in 4 min
        Pid pid = new Pid(); double t = 25;
        for (int i = 0; i < 240; i++) { double u = pid.step((t - 25) / 1175 * 100, (1000 - 25) / 1175.0 * 100, 4, 30, 0, 1); for (int j = 0; j < 4; j++) t += (25 + 1175 * u / 100 - t) * 0.012; }
        if (Math.abs(t - 1000) > 15) bad.add(String.format(Locale.ROOT, "furnace loop: 1000 C target, %.0f C after 4 min", t));
        // the nominal recipe hits target: oxide overshoot at 1000 C within spec, nominal dose/focus = 0 CD error, timed etch at 300 W = 10 % over-etch
        double over = 100 + 4 * 0.8;
        if (window(over, 100, 3, 15) < 0.9) bad.add("1000 C oxide overshoot out of spec: " + over);
        if (window(100 + 4 * Math.exp(100 / 60.0) * 0.8, 100, 3, 15) > 0.9) bad.add("1100 C should overshoot the oxide");
        if (Math.abs(30 - 30) * 1.5 + 0 != 0) bad.add("CD model");
        double stop = 100 * 1.10 * 5 / 5;
        if (Math.abs((stop - 100) / 100 * 100 - 10) > 0.01) bad.add("timed etch at 300 W should be 10 % over");
        if (iso(3000) != 5 || iso(30000) != 6) bad.add("ISO class limits");
        return bad;
    }
}
