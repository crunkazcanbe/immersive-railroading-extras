package com.dogpound.railmap.irmb9;

import cam72cam.immersiverailroading.library.CraftingMachineMode;
import cam72cam.immersiverailroading.tile.TileMultiblock;
import cam72cam.mod.energy.IEnergy;
import cam72cam.mod.item.ItemStackHandler;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Batch 9 #11: the process-control panel of one of Immersive Railroading's own multiblocks (Steam Hammer, Plate Rolling
 * Machine, Rail Roller, Casting Basin, Boiler Roller). LINK takes over the nearest formed machine of its kind; from
 * then on the panel - not IR's bare GUI - decides when it may work:
 * <ul>
 *   <li>START / STOP and a RUN key: a stopped machine is held (IR's cycle frozen where it is; the casting basin's mode
 *   set to STOPPED), and the RF IR burns while held is given back;</li>
 *   <li>a furnace / heater loop (billet / slab / bloom reheat furnace, induction melt, plate preheat) with a setpoint
 *   selector, AUTO thermostat or MAN, and a second loop (steam pressure, roll force, stand load, pour rate, roll
 *   hydraulics) with a pump key - both real grid loads. Below the interlock minimum the machine is held;
 *   over the trip it trips and stays tripped until RESET;</li>
 *   <li>SPEED 50-150 % and the second loop change IR's cycle time (k = speed x sqrt(PV / nominal)); faster cycles draw
 *   more RF and cost quality;</li>
 *   <li>every finished part is graded from the cycle's average temperature, pressure and speed against the quality
 *   window: A / B / C (crop ends lost - scrap to the quarantine bin) / R (the part goes to the QUARANTINE bin);</li>
 *   <li>DRIVE FEED: the panel powers IR's machine from the grid (the RF billed as the machine's rated kW);</li>
 *   <li>REALISTIC PRODUCTION (config, default OFF): each cycle first takes its batch 8 / 9 parts from the FEED bin.</li>
 * </ul>
 * 12 V control + 480 V / 4.16 kV 3φ. Screen: MIMIC, TRENDS, SETTINGS, QUALITY, FEED, LOG.
 */
public abstract class TileIrPanel extends Shape8Tile {
    static final int[] SPD = {50, 75, 100, 125, 150};

    public final IrKind kind;
    // ---- saved ----------------------------------------------------------------------------------------------------------
    long origin = Long.MIN_VALUE;
    final Map<IrMb.Role, BlockPos> roles = new EnumMap<>(IrMb.Role.class);
    boolean run, tripped, paid, heldByUs;
    double T = 25, P, acc;
    int holdAt, lastProg, lastOut, cycles, nA, nB, nC, nR;
    double sumT, sumP, sumS;
    int n;
    final List<String> records = new ArrayList<>();
    // ---- live -----------------------------------------------------------------------------------------------------------
    final Trend tT = new Trend(240), tP = new Trend(240), tProg = new Trend(240), tRf = new Trend(240);
    String why = "NOT LINKED", msg = "", feedMsg = "";
    double heatW, pumpW, lastScore = -1;
    int rfTick, rfLast, lostT;
    char lastGrade = '-';

    protected TileIrPanel(IrKind k) {
        super(new com.dogpound.railmap.infra.Supply(k.supply), new String[]{"Feed bin (realistic production parts)", "QUARANTINE (rejects + crop scrap)"}, new int[]{18, 9}, new boolean[]{true});
        kind = k;
        for (String[] d : new String[][]{{"s_tsp", "2"}, {"s_psp", "2"}, {"s_spd", "2"}, {"s_cmode", "1"}}) ctl.set(d[0], Integer.parseInt(d[1]));
    }

    public static final class Hammer extends TileIrPanel { public Hammer() { super(IrKind.HAMMER); } }
    public static final class Plate extends TileIrPanel { public Plate() { super(IrKind.PLATE); } }
    public static final class Rail extends TileIrPanel { public Rail() { super(IrKind.RAIL); } }
    public static final class Casting extends TileIrPanel { public Casting() { super(IrKind.CASTING); } }
    public static final class Boiler extends TileIrPanel { public Boiler() { super(IrKind.BOILER); } }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0; }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    double tsp() { return kind.t.sp[ix("s_tsp", 5)]; }
    double psp() { return kind.p.sp[ix("s_psp", 5)]; }
    int spd() { return SPD[ix("s_spd", 5)]; }
    boolean man() { return ctl.get("s_hctl") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    boolean key(String k) { return ctl.get(k) == 1; }
    CraftingMachineMode cmode() { return ctl.get("s_cmode") == 0 ? CraftingMachineMode.SINGLE : CraftingMachineMode.REPEAT; }
    boolean linked() { return origin != Long.MIN_VALUE && roles.containsKey(IrMb.Role.CRAFTER); }
    TileMultiblock mb(IrMb.Role r) { BlockPos p = roles.get(r); return p == null ? null : IrMb.at(world, p); }

    /** cycle-time factor: speed x sqrt(second loop / nominal) */
    static double speedK(int spd, double pv, double pNom) { return Math.max(0.25, Math.min(2.5, spd / 100.0 * Math.sqrt(Math.max(0, pv) / pNom))); }

    /** quality score 0-100 of a cycle from its average temperature / pressure / speed */
    static double score(IrKind k, double t, double p, double spd, double noise) {
        double tw = k.t.qHi - k.t.qLo, pw = k.p.qHi - k.p.qLo;
        double tPen = t < k.t.qLo ? (k.t.qLo - t) / tw * 60 : t > k.t.qHi ? (t - k.t.qHi) / tw * 60 : 0;
        double pPen = p < k.p.qLo ? (k.p.qLo - p) / pw * 40 : p > k.p.qHi ? (p - k.p.qHi) / pw * 40 : 0;
        double sPen = Math.max(0, spd - 100) * 0.5;
        return Math.max(0, Math.min(100, 100 - tPen - pPen - sPen + noise));
    }

    static char grade(double s) { return s >= 85 ? 'A' : s >= 70 ? 'B' : s >= 50 ? 'C' : 'R'; }

    // ---- the reasons the machine may not work right now (null = it may) -------------------------------------------------
    String holdWhy(boolean active) {
        if (!linked()) return "NOT LINKED";
        if (estop()) return "E-STOP";
        if (dcsEsd) return "DCS ESD";
        if (!live()) return powered() ? "NO MAINS" : "NO 12 V";
        if (!key("k_run") || !run) return "STOPPED";
        if (tripped) return "TRIPPED - RESET";
        if (T < kind.t.min) return kind.t.name + " COLD";
        if (P < kind.p.min) return kind.p.name + " LOW";
        if (outFree() == 0) return "QUARANTINE FULL";
        if (Irmb9Config.realisticProduction && active && !paid) return "FEED MISSING";
        return null;
    }

    // ---- every tick: drive IR's machine -----------------------------------------------------------------------------------
    @Override
    protected void fast() {
        if (!linked()) return;
        TileMultiblock c = mb(IrMb.Role.CRAFTER);
        if (c == null) return;
        try { if (kind == IrKind.CASTING) castTick(c); else stampTick(c); driveFeed(); }
        catch (RuntimeException | LinkageError e) { why = "IR ERROR " + e.getClass().getSimpleName(); }
    }

    void stampTick(TileMultiblock c) {
        int p = c.getCraftProgress();
        if (p > lastProg + 5) started(c);
        boolean active = p > 0;
        if (active && !paid && Irmb9Config.realisticProduction) pay(c);
        why = holdWhy(active);
        if (why != null && active) {
            if (holdAt == 0) holdAt = Math.max(3, p);
            if (p < holdAt) { IEnergy e = IrMb.energy(mb(IrMb.Role.POWER)); if (e != null) e.receive(IrMb.powerRequired(), false); }   // IR burnt a tick of RF for nothing
            if (p != holdAt) c.setCraftProgress(holdAt);
            lastProg = holdAt;
        } else {
            holdAt = 0;
            if (active && p > 2) {
                double k = speedK(spd(), P, kind.pNom());
                acc += k - 1;
                if (acc >= 1) {
                    int d = (int) acc; acc -= d;
                    c.setCraftProgress(Math.max(2, p - d));
                    IEnergy e = IrMb.energy(mb(IrMb.Role.POWER));
                    if (e != null) e.extract(IrMb.powerRequired() * d, false);
                } else if (acc <= -1) { acc += 1; c.setCraftProgress(Math.min(100, p + 1)); }
            }
            if (active) stats();
            lastProg = c.getCraftProgress();
        }
        outCheck();
    }

    void castTick(TileMultiblock c) {
        int p = c.getCraftProgress();
        CraftingMachineMode mode = c.getCraftMode();
        if (p > 0 && lastProg == 0) started(c);
        boolean active = p > 0 && mode != CraftingMachineMode.STOPPED || heldByUs;
        if (p > 0 && !paid && Irmb9Config.realisticProduction) pay(c);
        why = holdWhy(p > 0);
        if (why != null) {
            if (mode != CraftingMachineMode.STOPPED) { c.setCraftMode(CraftingMachineMode.STOPPED); heldByUs = run; }
        } else if (heldByUs) { c.setCraftMode(cmode()); heldByUs = false; }
        else if (run && mode == CraftingMachineMode.STOPPED) { run = false; event("SINGLE CAST complete - basin stopped"); }
        if (why == null && mode != CraftingMachineMode.STOPPED) {
            TileMultiblock f = mb(IrMb.Role.FLUID);
            acc += (speedK(spd(), P, kind.pNom()) - 1) / 10;                                    // IR drains one unit every 10 ticks
            if (f != null && acc >= 1 && f.getCraftProgress() > 0) { acc -= 1; f.setCraftProgress(f.getCraftProgress() - 1); c.setCraftProgress(c.getCraftProgress() + 1); }
            else if (f != null && acc <= -1 && c.getCraftProgress() > 0) { acc += 1; f.setCraftProgress(f.getCraftProgress() + 1); c.setCraftProgress(c.getCraftProgress() - 1); }
            if (active) stats();
        }
        lastProg = c.getCraftProgress();
        outCheck();
    }

    void stats() { sumT += T; sumP += P; sumS += spd(); n++; }

    void started(TileMultiblock c) {
        paid = false; sumT = sumP = sumS = 0; n = 0; cycles++;
        T -= kind.t.chargeDrop;
        note("CYCLE " + cycles + " started" + (kind == IrKind.CASTING ? " - pouring" : ""));
    }

    /** realistic production: take this cycle's parts from the feed bin (all or nothing) */
    void pay(TileMultiblock c) {
        cam72cam.mod.item.ItemStack input;
        TileMultiblock in = kind == IrKind.CASTING ? c : mb(IrMb.Role.IN);
        input = kind == IrKind.CASTING ? c.getCraftItem() : in == null ? null : in.getContainer().get(kind.inSlot);
        List<RealProd.Req> need = RealProd.needs(kind, input);
        for (RealProd.Req r : need) if (count(0, r::matches) < r.n) { feedMsg = "NEED " + r; return; }
        StringBuilder b = new StringBuilder();
        for (RealProd.Req r : need) {
            ItemStack first = take(0, r::matches, r.n);
            b.append(b.length() == 0 ? "" : ", ").append(r.n).append(" ").append(first.isEmpty() ? r.label : first.getDisplayName());
            if (!first.isEmpty() && first.hasTagCompound() && !first.getTagCompound().getString("grade").isEmpty()) b.append(" [").append(first.getTagCompound().getString("grade")).append("]");
        }
        paid = true; feedMsg = "";
        note("FEED taken: " + b);
    }

    // ---- finished parts: grade, crop, quarantine ----------------------------------------------------------------------------
    ItemStackHandler outInv() { TileMultiblock o = mb(IrMb.Role.OUT); return o == null ? null : o.getContainer(); }

    int outCount() {
        ItemStackHandler h = outInv();
        if (h == null) return 0;
        int c = 0;
        for (int i = 0; i < h.getSlotCount(); i++) if (kind.outSlot < 0 || i == kind.outSlot) c += h.get(i).getCount();
        return c;
    }

    void outCheck() {
        int o = outCount();
        if (o > lastOut) finished();
        lastOut = outCount();
    }

    void finished() {
        double t = n > 0 ? sumT / n : T, p = n > 0 ? sumP / n : P, s = n > 0 ? sumS / n : spd();
        double sc = score(kind, t, p, s, world.rand.nextGaussian() * 3);
        char g = grade(sc);
        lastScore = sc; lastGrade = g;
        ItemStackHandler h = outInv();
        String what = "";
        if (h != null) for (int i = 0; i < h.getSlotCount(); i++) {
            if (kind.outSlot >= 0 && i != kind.outSlot) continue;
            ItemStack st = h.get(i).internal;
            if (st.isEmpty()) continue;
            what = st.getCount() + " x " + st.getDisplayName();
            if (g == 'R' && Irmb9Config.quarantineRejects && give(st.copy())) h.set(i, cam72cam.mod.item.ItemStack.EMPTY);
            else if ((g == 'B' || g == 'C') && Irmb9Config.cropLoss && st.getCount() > 1) {
                int cut = (int) Math.ceil(st.getCount() * (g == 'B' ? 0.10 : 0.25));
                ItemStack keep = st.copy(); keep.shrink(cut);
                h.set(i, new cam72cam.mod.item.ItemStack(keep));
                give(scrapOut(1));
                what += " (-" + cut + " crop)";
            }
        }
        switch (g) { case 'A' -> nA++; case 'B' -> nB++; case 'C' -> nC++; default -> nR++; }
        String r = String.format(Locale.ROOT, "%s%c %.0f §7%s · %s %.0f %s · %s %.1f %s · speed %.0f %%", g == 'A' ? "§a" : g == 'B' ? "§e" : g == 'C' ? "§6" : "§c", g, sc, what,
                kind.t.name, t, kind.t.unit, kind.p.name, p, kind.p.unit, s);
        records.add(0, r); while (records.size() > 14) records.remove(records.size() - 1);
        event(r.replaceAll("§.", ""));
        if (g == 'R') { AlarmManager.get(world).raise(world, akey("rej"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "REJECT at IR " + kind.label + " panel " + tag() + ": " + r.replaceAll("§.", "") + (Irmb9Config.quarantineRejects ? " - in QUARANTINE" : ""), pos, false); PackSounds.play(world, pos, "ui.beep_error", 0.8f, 1f); }
        paid = false; sumT = sumP = sumS = 0; n = 0;
    }

    // ---- DRIVE FEED: the panel powers IR's machine from the grid ----------------------------------------------------------
    void driveFeed() {
        if (!key("k_drive") || !live() || estop() || dcsEsd) return;
        IEnergy e = IrMb.energy(mb(IrMb.Role.POWER));
        if (e == null) return;
        int room = e.getMax() - e.getCurrent();
        if (room > 0) rfTick += e.receive(Math.min(room, IrMb.powerRequired() * 3), false);
    }

    @Override
    protected double watts() {
        if (!live()) return 0;
        return 800 + heatW + pumpW + rfLast / (IrMb.powerRequired() * 20.0) * kind.driveKw * 1000;
    }

    // ---- once a second: the loops, alarms, the panel ------------------------------------------------------------------
    @Override
    protected void second() {
        boolean on = live() && !estop();
        esdScan();
        on &= !dcsEsd;
        rfLast = rfTick; rfTick = 0;
        double hr = Irmb9Config.heatRate;
        // ---- furnace / heater ----
        heatW = 0;
        if (on && key("k_heat")) {
            if (man()) { T += (kind.t.manMax - T) * 0.02 * hr; heatW = kind.t.kw * 1000; }
            else if (T < tsp() - 3) { T = Math.min(tsp(), T + (tsp() - T) * 0.06 * hr + hr); heatW = kind.t.kw * 1000; }
            else { T += (tsp() - T) * 0.3; heatW = kind.t.kw * 200; }
        } else T += (25 - T) * 0.008 * hr;
        // ---- pump / press / pour loop ----
        pumpW = 0;
        if (on && key("k_pump")) { double was = P; P += (psp() - P) * 0.25; pumpW = kind.p.kw * 1000 * (Math.abs(psp() - was) > psp() * 0.02 ? 1 : 0.3); }
        else P *= 0.9;
        boolean active = lastProg > 0 && why == null;
        if (active) P = Math.max(0, P - kind.p.chargeDrop);
        // ---- trips ----
        if (!tripped && (T > kind.t.trip || P > kind.p.trip)) {
            tripped = true;
            String t = T > kind.t.trip ? String.format(Locale.ROOT, "%s OVERTEMPERATURE %.0f %s (trip %.0f)", kind.t.name, T, kind.t.unit, kind.t.trip) : String.format(Locale.ROOT, "%s OVERPRESSURE %.1f %s (trip %.1f)", kind.p.name, P, kind.p.unit, kind.p.trip);
            AlarmManager.get(world).raise(world, akey("trip"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "IR " + kind.label + " TRIPPED at " + tag() + ": " + t + " - heater off, RESET when cooled", pos, false);
            ctl.set("k_heat", 0);
            event("TRIP " + t);
        }
        // ---- the link ----
        if (origin != Long.MIN_VALUE) {
            BlockPos cp = roles.get(IrMb.Role.CRAFTER);
            boolean lost = cp == null || (world.isBlockLoaded(cp) && IrMb.at(world, cp) == null);
            if (lost && ++lostT % 5 == 1) relink(false);
            if (!lost) lostT = 0;
            alarm("lost", lost && lostT > 5, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "IR " + kind.label + " panel " + tag() + ": the machine is gone (broken / not formed) - LINK again");
            if (linked() && live()) RealProd.authorise(world, origin);
        }
        if (ctl.get("k_eject") == 1 && live()) eject();
        IEnergy e = IrMb.energy(mb(IrMb.Role.POWER));
        tT.add((float) T); tP.add((float) P); tProg.add((float) progressPct()); tRf.add(e == null ? Float.NaN : (float) e.getCurrent());
        alarms(e);
        panel(e);
    }

    double progressPct() {
        TileMultiblock c = linked() ? mb(IrMb.Role.CRAFTER) : null;
        if (c == null) return 0;
        int p = c.getCraftProgress();
        if (kind != IrKind.CASTING) return p <= 0 ? 0 : 100 - p;
        TileMultiblock f = mb(IrMb.Role.FLUID);
        return f == null ? 0 : Math.min(100, f.getCraftProgress() / IrMb.basinMax() * 100);   // casting: how full the basin is
    }

    int pouredUnits() { TileMultiblock c = linked() ? mb(IrMb.Role.CRAFTER) : null; return c == null ? 0 : c.getCraftProgress(); }

    void alarms(IEnergy e) {
        boolean on = live();
        boolean cold = on && run && linked() && T < kind.t.min, low = on && run && linked() && P < kind.p.min;
        alarm("cold", cold, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "IR %s HELD at %s: %s %.0f %s below %.0f - heating", kind.label, tag(), kind.t.name, T, kind.t.unit, kind.t.min));
        alarm("low", low, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "IR %s HELD at %s: %s %.1f %s below %.1f - start the %s", kind.label, tag(), kind.p.name, P, kind.p.unit, kind.p.min, kind == IrKind.CASTING ? "stopper" : "pumps"));
        alarm("rf", on && run && linked() && e != null && e.getCurrent() < IrMb.powerRequired() * 2, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "IR " + kind.label + " at " + tag() + " has no drive power (IR energy " + (e == null ? 0 : e.getCurrent()) + " RF) - DRIVE FEED on, or feed it RF");
        alarm("feed", on && "FEED MISSING".equals(why), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "IR " + kind.label + " at " + tag() + " HELD - realistic production: " + feedMsg);
        alarm("qfull", on && outFree() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "QUARANTINE FULL at IR " + kind.label + " panel " + tag() + " - empty it (or EJECT onto a conveyor)");
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "IR " + kind.label + " panel " + tag() + " held by the DCS FACTORY ESD");
    }

    void panel(IEnergy e) {
        boolean on = live();
        int req = IrMb.powerRequired();
        double k = speedK(spd(), P, kind.pNom());
        put("lnk", on && linked()); put("run", on && run && why == null); put("hold", on && run && why != null); put("heat", on && heatW > kind.t.kw * 500);
        put("att", on && Math.abs(T - tsp()) <= 10 && T >= kind.t.min); put("cold", on && T < kind.t.min); put("trip", on && tripped); put("plow", on && P < kind.p.min);
        put("rfl", on && linked() && (e == null || e.getCurrent() < req * 2)); put("feed", on && "FEED MISSING".equals(why)); put("rej", on && lastGrade == 'R'); put("qfull", on && outFree() == 0);
        put("esdl", powered() && dcsEsd); put("drvl", on && rfLast > 0); put("real", on && Irmb9Config.realisticProduction); put("man", on && man()); put("pmp", on && pumpW > 0);
        put("g_t", (int) Math.round(Math.max(0, Math.min(100, (T - kind.t.lo) / (kind.t.hi - kind.t.lo) * 100))));
        put("g_p", (int) Math.round(Math.max(0, Math.min(100, (P - kind.p.lo) / (kind.p.hi - kind.p.lo) * 100))));
        put("g_prog", (int) Math.round(progressPct()));
        put("g_rf", e == null ? 0 : (int) Math.round(e.getCurrent() * 100.0 / Math.max(1, e.getMax())));
        put("g_q", lastScore < 0 ? 0 : (int) Math.round(lastScore));
        TileMultiblock c = linked() ? mb(IrMb.Role.CRAFTER) : null;
        text("d_mach", !linked() ? "NOT LINKED" : (why == null ? "RUN " : "HOLD ") + (c == null ? "" : BlockPos.fromLong(origin).getX() + "," + BlockPos.fromLong(origin).getZ()));
        text("d_t", String.format(Locale.ROOT, "%s %.0f/%.0f%s", kind.t.name, T, tsp(), kind.t.unit));
        text("d_p", String.format(Locale.ROOT, "%s %.1f/%.0f %s", kind.p.name, P, psp(), kind.p.unit));
        text("d_spd", String.format(Locale.ROOT, "SPD %d%% K%.2f", spd(), k));
        text("d_prog", kind == IrKind.CASTING ? String.format(Locale.ROOT, "BASIN %.0f%% POUR %d", progressPct(), pouredUnits()) : String.format(Locale.ROOT, "CYCLE %.0f%% %.1fS", progressPct(), c == null || c.getCraftProgress() <= 0 ? 0 : c.getCraftProgress() / k / 20));
        text("d_rf", e == null ? "IR RF ---" : String.format(Locale.ROOT, "IR RF %d/%d", e.getCurrent(), e.getMax()));
        text("d_q", String.format(Locale.ROOT, "LAST %c A%d B%d C%d R%d", lastGrade, nA, nB, nC, nR));
        text("d_msg", !on ? "" : msg.isEmpty() ? (why == null ? (lastProg > 0 ? "WORKING" : "READY - WAITING FOR WORK") : why) : msg.replaceAll("§.", "").toUpperCase(Locale.ROOT));
        if (world.getTotalWorldTime() % 100 == 0) msg = "";
    }

    // ---- controls ---------------------------------------------------------------------------------------------------------
    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) event("E-STOP (" + who(p) + ")"); return estop() ? "§cE-STOP - IR " + kind.label + " held, heater + pumps off" : "§aE-stop released"; }
        if (id.equals("k_run") && key("k_run")) { run = false; }
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "zfeed": return openStore(p, 0);
            case "zquar": return openStore(p, 1);
            default: return super.controlPress(id, p);
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        String r;
        switch (id) {
            case "link": r = relink(true); break;
            case "unlink": {
                if (!linked()) { r = "§7Not linked"; break; }
                TileMultiblock c = mb(IrMb.Role.CRAFTER);
                if (c != null && kind == IrKind.CASTING && heldByUs) c.setCraftMode(cmode());
                if (c != null && holdAt > 0) c.setCraftProgress(holdAt);
                event("UNLINKED (" + who(p) + ") - IR's own controls again");
                origin = Long.MIN_VALUE; roles.clear(); run = false; heldByUs = false; holdAt = 0;
                r = "§eUnlinked - the IR machine runs on its own again";
                break;
            }
            case "start": {
                if (estop() || dcsEsd) { r = "§cE-STOP / ESD is in"; break; }
                if (!linked()) { r = "§cLINK the panel to its IR machine first"; break; }
                if (!key("k_run")) { r = "§cTurn the RUN key first"; break; }
                if (tripped) { r = "§cTripped - RESET first"; break; }
                run = true;
                if (kind == IrKind.CASTING) { TileMultiblock c = mb(IrMb.Role.CRAFTER); if (c != null) { c.setCraftMode(cmode()); heldByUs = false; } }
                event("START (" + who(p) + ")");
                PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1.2f);
                r = "§aSTART - " + (T < kind.t.min ? "held until the " + kind.t.name.toLowerCase(Locale.ROOT) + " is at temperature" : "running");
                break;
            }
            case "stop": {
                run = false;
                if (kind == IrKind.CASTING) { TileMultiblock c = mb(IrMb.Role.CRAFTER); if (c != null) c.setCraftMode(CraftingMachineMode.STOPPED); heldByUs = false; }
                event("STOP (" + who(p) + ")");
                r = "§eSTOP - the IR machine is held where it is";
                break;
            }
            case "reset": {
                if (!tripped) { r = "§7Nothing to reset"; break; }
                if (T > kind.t.trip - 20 || P > kind.p.trip) { r = "§cStill too hot / too high to reset"; break; }
                tripped = false; AlarmManager.get(world).clear(akey("trip")); event("TRIP RESET (" + who(p) + ")"); r = "§aTrip reset - heater key back ON to heat";
                break;
            }
            default: return null;
        }
        msg = r;
        return r;
    }

    /** find the machine: the nearest formed one of this kind (fresh = LINK pressed), or the same one again */
    String relink(boolean fresh) {
        long o = fresh ? IrMb.nearest(world, kind, pos, Irmb9Config.linkRange) : origin;
        if (o == Long.MIN_VALUE) return "§cNo formed IR " + kind.label + " within " + Irmb9Config.linkRange + " blocks";
        Map<IrMb.Role, BlockPos> r = IrMb.roles(world, kind, o);
        if (!r.containsKey(IrMb.Role.CRAFTER) || !r.containsKey(IrMb.Role.POWER)) return "§cThat " + kind.label + " is not fully loaded / formed";
        boolean was = origin == o && linked();
        origin = o; roles.clear(); roles.putAll(r);
        TileMultiblock c = mb(IrMb.Role.CRAFTER);
        lastProg = c == null ? 0 : c.getCraftProgress(); lastOut = outCount(); holdAt = 0;
        BlockPos b = BlockPos.fromLong(o);
        if (!was) event("LINKED to IR " + kind.label + " at " + b.getX() + "," + b.getY() + "," + b.getZ());
        markDirty();
        return "§aLinked to the IR " + kind.label + " at " + b.getX() + " " + b.getY() + " " + b.getZ() + " - RUN key, heater, pumps, START";
    }

    // ---- the screen ---------------------------------------------------------------------------------------------------------
    @Override
    public net.minecraft.nbt.NBTTagCompound screen(EntityPlayer p, int page) {
        IEnergy e = linked() ? IrMb.energy(mb(IrMb.Role.POWER)) : null;
        double k = speedK(spd(), P, kind.pNom());
        Pg s = new Pg("IR " + kind.label + " - Process Control " + tag(), (why == null ? "§aRUN " : "§e" + why + " ") + String.format(Locale.ROOT, "§7A%d B%d C%d R%d", nA, nB, nC, nR), page,
                "MIMIC", "TRENDS", "SETTINGS", "QUALITY", "FEED", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020, Gy = 0x505860;
        switch (page) {
            case 1 -> {
                s.pen(kind.t.name + " " + kind.t.unit, 0xFF8030, kind.t.lo, kind.t.hi, tsp(), tT.get()).pen(kind.p.name + " " + kind.p.unit, 0x60C0FF, kind.p.lo, kind.p.hi, psp(), tP.get())
                        .pen(kind == IrKind.CASTING ? "BASIN %" : "CYCLE %", 0x7CF29A, 0, 100, Double.NaN, tProg.get()).pen("IR RF", 0xD8A0FF, 0, e == null ? 1000 : e.getMax(), Double.NaN, tRf.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Quality window §f%s %.0f-%.0f %s §7· §f%s %.0f-%.0f %s §7· cycle factor §f%.2f", kind.t.name, kind.t.qLo, kind.t.qHi, kind.t.unit, kind.p.name, kind.p.qLo, kind.p.qHi, kind.p.unit, k));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7%s setpoint §f%.0f %s §7(interlock min %.0f, trip %.0f) · controller %s · heater %s §7%.0f kW", kind.t.name, tsp(), kind.t.unit, kind.t.min, kind.t.trip, man() ? "§cMAN (no thermostat!)" : "§aAUTO", key("k_heat") ? "§aON" : "§cOFF", heatW / 1000));
                s.line(String.format(Locale.ROOT, "§7%s setpoint §f%.0f %s §7(interlock min %.0f) · %s %s §7%.0f kW", kind.p.name, psp(), kind.p.unit, kind.p.min, kind == IrKind.CASTING ? "stopper" : "pumps", key("k_pump") ? "§aON" : "§cOFF", pumpW / 1000));
                s.line(String.format(Locale.ROOT, "§7Speed §f%d %% §7x sqrt(%s / %.0f) = cycle factor §f%.2f §7- IR's %s takes §f%.1f s", spd(), kind.p.name, kind.pNom(), k, kind == IrKind.CASTING ? "pour" : "cycle", kind == IrKind.CASTING ? 0 : 100 / k / 20));
                s.line(String.format(Locale.ROOT, "§7Drive feed %s §7· %d RF/s into IR · machine drive %.0f kW rated · supply %s", key("k_drive") ? "§aON" : "§7OFF", rfLast, kind.driveKw, mains.what));
                s.bar(kind.t.name, T - kind.t.lo, kind.t.hi - kind.t.lo, T < kind.t.min || T > kind.t.qHi ? A : G, f0(T) + " " + kind.t.unit + " / SP " + f0(tsp()));
                s.bar(kind.p.name, P - kind.p.lo, kind.p.hi - kind.p.lo, P < kind.p.min ? A : G, f1s(P) + " " + kind.p.unit + " / SP " + f0(psp()));
                s.button("s_tsp", kind.t.name + " SP " + f0(tsp()), Pg.PURPLE).button("s_psp", kind.p.name + " SP " + f0(psp()), Pg.PURPLE).button("s_spd", "SPEED " + spd() + "%", Pg.BLUE)
                        .button("s_hctl", man() ? "CTL MAN" : "CTL AUTO", man() ? Pg.RED : Pg.GREEN).button("k_heat", "HEATER", key("k_heat") ? Pg.GREEN : Pg.GREY).button("k_pump", kind == IrKind.CASTING ? "STOPPER" : "PUMPS", key("k_pump") ? Pg.GREEN : Pg.GREY)
                        .button("k_drive", "DRIVE FEED", key("k_drive") ? Pg.GREEN : Pg.GREY).button("reset", "RESET TRIP", Pg.AMBER);
                if (kind == IrKind.CASTING) s.button("s_cmode", ctl.get("s_cmode") == 0 ? "MODE SINGLE" : "MODE REPEAT", Pg.PURPLE);
            }
            case 3 -> {
                s.line(String.format(Locale.ROOT, "§7Cycles %d · §aA %d §eB %d §6C %d §cR %d §7· last score §f%s", cycles, nA, nB, nC, nR, lastScore < 0 ? "-" : f0(lastScore)));
                s.line("§7Grade from the cycle's average " + kind.t.name.toLowerCase(Locale.ROOT) + ", " + kind.p.name.toLowerCase(Locale.ROOT) + " and speed (over 100 % costs quality). B/C lose crop ends" + (Irmb9Config.cropLoss ? "" : " (off)") + ", R goes to QUARANTINE" + (Irmb9Config.quarantineRejects ? "" : " (off)"));
                for (String r : records) s.line(r);
                if (records.isEmpty()) s.line("§8(no parts yet)");
                s.bar("QUARANTINE", 9 - outFree(), 9, outFree() == 0 ? R : G, (9 - outFree()) + " / 9 slots");
                s.button("zquar", "QUARANTINE BIN", Pg.AMBER).button("k_eject", "EJECT", key("k_eject") ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 4 -> {
                s.line(Irmb9Config.realisticProduction ? "§6REALISTIC PRODUCTION ON §7- every cycle takes its parts from the feed bin first" : "§7Realistic production is OFF (config irextras_irmb9.cfg) - the feed bin is not used");
                TileMultiblock c = linked() ? mb(IrMb.Role.CRAFTER) : null, in = linked() ? mb(kind == IrKind.CASTING ? IrMb.Role.CRAFTER : IrMb.Role.IN) : null;
                cam72cam.mod.item.ItemStack input = c == null ? null : kind == IrKind.CASTING ? c.getCraftItem() : in == null ? null : in.getContainer().get(kind.inSlot);
                for (RealProd.Req r : RealProd.needs(kind, input)) s.line(String.format(Locale.ROOT, "%s%s §7- %d in the bin", count(0, r::matches) >= r.n ? "§a" : "§c", r, count(0, r::matches)));
                if (!feedMsg.isEmpty()) s.line("§c" + feedMsg);
                s.line("§7This cycle: " + (paid ? "§aparts taken" : "§7not yet paid"));
                s.button("zfeed", "FEED BIN", Pg.BLUE).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> logLines(s);
            default -> {
                boolean lk = linked();
                int tc = T < kind.t.min ? Gy : T > kind.t.qHi ? R : 0xD06020;
                s.box(2, 6, 16, 16, lk ? tc : Gy, kind.t.name + "/" + f0(T) + kind.t.unit, "k_heat");
                s.box(2, 28, 16, 14, lk ? (P < kind.p.min ? A : 0x3A6A9A) : Gy, kind.p.name + "/" + f1s(P), "k_pump");
                s.box(30, 4, 34, 24, !lk ? Gy : why == null ? 0x2A8A50 : 0xC08010, "IR " + kind.label + "/" + (lk ? (why == null ? "RUN" : why) : "NOT LINKED") + "/" + f0(progressPct()) + "%", lk ? "start" : "link");
                s.box(30, 32, 34, 12, e == null ? Gy : e.getCurrent() < IrMb.powerRequired() * 2 ? R : 0x6A4AA0, "IR ENERGY/" + (e == null ? "-" : e.getCurrent() + " RF"), "k_drive");
                s.box(76, 6, 20, 16, lastGrade == 'R' ? R : lastGrade == '-' ? Gy : 0x2A70D0, "QC/" + lastGrade + " " + (lastScore < 0 ? "" : f0(lastScore)), "");
                s.box(76, 28, 20, 14, outFree() == 0 ? R : 0x6A6A90, "QUARANTINE/" + (9 - outFree()), "zquar");
                s.pipe(18, 14, 30, 14, 0xFF8030, lk && T >= kind.t.min); s.pipe(18, 35, 30, 20, 0x60C0FF, lk && key("k_pump")); s.pipe(64, 14, 76, 14, 0x808080, why == null && lastProg > 0);
                s.pipe(64, 38, 47, 28, 0xD8A0FF, rfLast > 0); s.pipe(86, 22, 86, 28, 0xC03020, lastGrade == 'R');
                s.bar(kind == IrKind.CASTING ? "BASIN" : "CYCLE", progressPct(), 100, G, f0(progressPct()) + " %");
                s.bar("SPEED", k, 2.5, spd() > 100 ? A : G, String.format(Locale.ROOT, "%d %% x%.2f", spd(), k));
                s.bar("IR ENERGY", e == null ? 0 : e.getCurrent(), e == null ? 1 : e.getMax(), e != null && e.getCurrent() < IrMb.powerRequired() * 2 ? R : G, e == null ? "-" : e.getCurrent() + " RF");
                s.button("link", lk ? "RE-LINK" : "LINK", Pg.BLUE).button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("k_run", "RUN KEY", key("k_run") ? Pg.GREEN : Pg.GREY)
                        .button("k_heat", "HEATER", key("k_heat") ? Pg.GREEN : Pg.GREY).button("k_pump", kind == IrKind.CASTING ? "STOPPER" : "PUMPS", key("k_pump") ? Pg.GREEN : Pg.GREY)
                        .button("reset", "RESET", Pg.AMBER).button("ack", "ACK", Pg.AMBER).button("unlink", "UNLINK", Pg.GREY);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "IR " + kind.label.toLowerCase(Locale.ROOT) + " panel " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %s %.0f %s · %s %.1f %s · speed %d %% · A%d B%d C%d R%d", why == null ? "RUN" : why, kind.t.name, T, kind.t.unit, kind.p.name, P, kind.p.unit, spd(), nA, nB, nC, nR);
    }
    @Override public int wiredLamp() { return !live() ? 3 : tripped || why != null && run ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("machine", kind.ir); m.put("linked", linked()); m.put("state", why == null ? "RUN" : why); m.put("temp", T); m.put("press", P); m.put("A", nA); m.put("B", nB); m.put("C", nC); m.put("R", nR); m.put("supply", mains.what); }

    @Override
    protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setLong("origin", origin);
        for (Map.Entry<IrMb.Role, BlockPos> r : roles.entrySet()) t.setLong("r_" + r.getKey().name(), r.getValue().toLong());
        t.setIntArray("b", new int[]{run ? 1 : 0, tripped ? 1 : 0, paid ? 1 : 0, heldByUs ? 1 : 0});
        t.setDouble("T", T); t.setDouble("P", P); t.setDouble("sumT", sumT); t.setDouble("sumP", sumP); t.setDouble("sumS", sumS); t.setDouble("score", lastScore);
        t.setIntArray("n", new int[]{holdAt, lastProg, lastOut, cycles, nA, nB, nC, nR, n, lastGrade});
        t.setString("rec", String.join("\n", records));
    }

    @Override
    protected void restore(NBTTagCompound t) {
        restoreInv(t);
        origin = t.hasKey("origin") ? t.getLong("origin") : Long.MIN_VALUE;
        roles.clear();
        for (IrMb.Role r : IrMb.Role.values()) if (t.hasKey("r_" + r.name())) roles.put(r, BlockPos.fromLong(t.getLong("r_" + r.name())));
        int[] b = t.getIntArray("b");
        if (b.length >= 4) { run = b[0] == 1; tripped = b[1] == 1; paid = b[2] == 1; heldByUs = b[3] == 1; }
        if (t.hasKey("T")) { T = t.getDouble("T"); P = t.getDouble("P"); sumT = t.getDouble("sumT"); sumP = t.getDouble("sumP"); sumS = t.getDouble("sumS"); lastScore = t.getDouble("score"); }
        int[] n = t.getIntArray("n");
        if (n.length >= 10) { holdAt = n[0]; lastProg = n[1]; lastOut = n[2]; cycles = n[3]; nA = n[4]; nB = n[5]; nC = n[6]; nR = n[7]; this.n = n[8]; lastGrade = (char) n[9]; }
        records.clear(); for (String r : t.getString("rec").split("\n")) if (!r.isEmpty()) records.add(r);
    }

    // ---- self-test (no world needed) --------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        for (IrKind k : IrKind.values()) {
            double tm = (k.t.qLo + k.t.qHi) / 2, pm = k.pNom();
            if (grade(score(k, tm, pm, 100, 0)) != 'A') bad.add(k + ": centre of the window is not grade A");
            if (score(k, tm, pm, 150, 0) >= score(k, tm, pm, 100, 0)) bad.add(k + ": 150 % speed costs no quality");
            if (grade(score(k, k.t.min - (k.t.qHi - k.t.qLo), pm, 100, 0)) == 'A') bad.add(k + ": far too cold still grade A");
            if (Math.abs(speedK(100, pm, pm) - 1) > 1e-9) bad.add(k + ": nominal speed factor != 1");
            if (speedK(150, pm, pm) <= speedK(100, pm, pm) || speedK(100, k.p.min, pm) >= 1) bad.add(k + ": speed / pressure do not change the cycle");
            if (k.t.min >= k.t.qLo || k.t.trip <= k.t.qHi || k.p.min >= k.p.qLo || k.p.trip <= k.p.qHi) bad.add(k + ": interlock / trip inside the quality window");
            if (k.t.sp[4] >= k.t.trip) bad.add(k + ": top setpoint trips the furnace in AUTO");
            if (k.t.manMax <= k.t.trip && k.t.kw > 0) bad.add(k + ": MAN never reaches the trip (the lesson is missing)");
            for (int v : k.t.sp) if (v < k.t.min && v != k.t.sp[0]) bad.add(k + ": setpoint " + v + " below the interlock");
        }
        if (grade(84.9) != 'B' || grade(85) != 'A' || grade(49) != 'R') bad.add("grade bands");
        return bad;
    }
}
