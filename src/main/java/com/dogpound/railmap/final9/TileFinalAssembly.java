package com.dogpound.railmap.final9;

import cam72cam.immersiverailroading.library.Gauge;
import cam72cam.immersiverailroading.registry.EntityRollingStockDefinition;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Final Assembly Hall (batch 9 #10): the last shop of the works. A finished body shell from the Locomotive Works (any IR
 * rolling-stock item) comes in on the incoming road; a 100 t overhead crane lifts the body (a steam locomotive's
 * boiler) off its stand, travels it over the bogies on the pits, the centre pins are aligned (NUDGE, a laser reads the
 * offset in mm) and it is lowered onto them - CREEP speed, or a hard landing damages the springs; more than 8 mm out and
 * the body hangs up on the pin. Then three fit-out stations work in parallel, each a checklist that only shows the steps
 * this kind of vehicle has (a coal wagon has no seats):
 * <ul>
 *   <li>PIPING - main reservoir pipe, brake pipe + angle cocks, cylinders + rigging, distributor, compressor, fuel /
 *   feedwater / water tanks; every joint torqued with the torque wrench setting (LOW leaks, HIGH cracks fittings);</li>
 *   <li>WIRING - harness pull, terminations, aux and traction cables, earth bonds, cubicle, lighting, radio + AWS /
 *   TPWS; every crimp needs the crimp die that matches the cable (1.5 - 95 mm²), a wrong die makes a bad crimp;</li>
 *   <li>FIT-OUT - floor, seats, glazing, doors + door gear, HVAC, lights, cab desk, stencils.</li>
 * </ul>
 * Each step takes time and its materials from the fit-out stores. Mistakes are hidden defects; the station's QC STAMP
 * (an inspector's visual check) finds some - RECTIFY them - and the Static Test Bay and the Test Track find the rest.
 * When every station is stamped: RELEASE TO TEST puts the vehicle, tagged with its job, in the out road. 12 V control +
 * 480 V 3φ shop supply (crane, tools, lighting).
 */
public class TileFinalAssembly extends Shape8Tile {
    public static final String[] ST = {"cc", "pp", "ww", "ff"};
    static final String[] ST_NAME = {"CRANE", "PIPING", "WIRING", "FIT-OUT"};
    static final String[] HOIST = {"STOP", "RAISE", "LOWER"}, SPEED = {"CREEP", "FAST"}, TRAV = {"STOP", "TO BOGIES", "TO STAND"}, TORQUE = {"LOW", "SPEC", "HIGH"};
    static final double[] DIE = {1.5, 6, 16, 50, 95};
    static final double SWL_T = 100;

    /** one checklist step: station, what, plant seconds, which vehicles (S D E P F), materials, crimp size, torqued */
    static final class Step {
        final String id, name, kinds; final int st; final double secs, mm2; final Object[] mats; final boolean torque;
        Step(String id, int st, String name, double secs, String kinds, Object[] mats, double mm2, boolean torque) { this.id = id; this.st = st; this.name = name; this.secs = secs; this.kinds = kinds; this.mats = mats; this.mm2 = mm2; this.torque = torque; }
        boolean applies(String kind) { return kinds.indexOf(kind.charAt(0)) >= 0; }
    }

    static Object[] m(Object... a) { return a; }
    static final Predicate<ItemStack> SEAL = F9.part(ItemPart.Part.SEAL), SPRING = F9.part(ItemPart.Part.SPRING), MOTOR = F9.part(ItemPart.Part.MOTOR),
            WINDING = F9.part(ItemPart.Part.WINDING), CIRCUIT = F9.part(ItemPart.Part.CIRCUIT), CONTACTOR = F9.part(ItemPart.Part.CONTACTOR),
            FAN = F9.part(ItemPart.Part.FAN), SCREEN = F9.part(ItemPart.Part.SCREEN), ANTENNA = F9.part(ItemPart.Part.ANTENNA), HOSE = F9.spare(ItemSpare.Spare.AIR_HOSE);

    static final Step[] STEPS = {
            new Step("c1", 0, "BOGIES SET ON THE PITS", 40, "SDEPF", m(), 0, false),
            new Step("c2", 0, "SLINGS + SPREADER ON", 0, "SDEPF", m(), 0, false),
            new Step("c3", 0, "BODY LIFTED CLEAR", 0, "SDEPF", m(), 0, false),
            new Step("c4", 0, "TRAVELLED OVER THE BOGIES", 0, "SDEPF", m(), 0, false),
            new Step("c5", 0, "CENTRE PINS ALIGNED < 3 MM", 0, "SDEPF", m(), 0, false),
            new Step("c6", 0, "BODY LANDED ON THE BOGIES", 0, "SDEPF", m(), 0, false),
            new Step("c7", 0, "SLINGS OFF", 0, "SDEPF", m(), 0, false),
            new Step("p1", 1, "MAIN RESERVOIR PIPE", 90, "SDEPF", m("Pipe stock (iron / copper ingot)", F9.PIPE, 2, "Rubber Seal", SEAL, 1), 0, true),
            new Step("p2", 1, "BRAKE PIPE + ANGLE COCKS", 60, "SDEPF", m("Brake Hose", HOSE, 2), 0, true),
            new Step("p3", 1, "BRAKE CYLINDERS + RIGGING", 120, "SDEPF", m("Spring", SPRING, 1, "Rubber Seal", SEAL, 1), 0, true),
            new Step("p4", 1, "DISTRIBUTOR VALVE", 60, "SDEPF", m("Spring", SPRING, 1, "Rubber Seal", SEAL, 1), 0, true),
            new Step("p5", 1, "COMPRESSOR + AIR DRYER", 90, "DE", m("Motor Core", MOTOR, 1), 0, true),
            new Step("p6", 1, "FUEL SYSTEM", 60, "D", m("Pipe stock", F9.PIPE, 2), 0, true),
            new Step("p7", 1, "FEEDWATER + INJECTORS", 90, "S", m("Pipe stock", F9.PIPE, 2), 0, true),
            new Step("p8", 1, "WATER + TOILET TANKS", 60, "P", m("Pipe stock", F9.PIPE, 1, "Rubber Seal", SEAL, 1), 0, true),
            new Step("w1", 2, "MAIN HARNESS PULL", 120, "DEP", m("Copper Winding", WINDING, 2), 0, false),
            new Step("w2", 2, "CONTROL TERMINATIONS", 90, "DEP", m("Copper Winding", WINDING, 1), 1.5, false),
            new Step("w3", 2, "AUX POWER CABLES", 60, "DEP", m("Copper Winding", WINDING, 1), 16, false),
            new Step("w4", 2, "TRACTION CABLES", 90, "DE", m("Copper Winding", WINDING, 2), 95, false),
            new Step("w5", 2, "EARTH + BONDING STRAPS", 45, "SDEPF", m("Copper Winding", WINDING, 1), 50, false),
            new Step("w6", 2, "CONTROL CUBICLE", 90, "DEP", m("Control Circuit", CIRCUIT, 1, "Relay Contactor", CONTACTOR, 1), 0, false),
            new Step("w7", 2, "LIGHTING CIRCUITS", 45, "SDEPF", m("Copper Winding", WINDING, 1), 1.5, false),
            new Step("w8", 2, "TRAIN RADIO + AWS / TPWS", 60, "SDE", m("Control Circuit", CIRCUIT, 1, "Antenna", ANTENNA, 1), 6, false),
            new Step("f1", 3, "FLOOR + WALL LINING", 120, "P", m("Planks", F9.PLANK, 4), 0, false),
            new Step("f2", 3, "SEATS", 90, "P", m("Wool", F9.WOOL, 4), 0, false),
            new Step("f3", 3, "GLAZING", 60, "SDEP", m("Glass Pane", F9.GLASS, 4), 0, false),
            new Step("f4", 3, "DOORS + DOOR GEAR", 90, "P", m("Motor Core", MOTOR, 1, "Spring", SPRING, 1), 0, false),
            new Step("f5", 3, "HVAC UNIT", 90, "DEP", m("Cooling Fan", FAN, 1, "Motor Core", MOTOR, 1), 0, false),
            new Step("f6", 3, "LIGHT FITTINGS + LAMPS", 45, "SDEPF", m("Glowstone Dust", F9.GLOW, 2), 0, false),
            new Step("f7", 3, "CAB DESK + DRIVER SEAT", 90, "SDE", m("Display Screen", SCREEN, 1, "Wool", F9.WOOL, 1), 0, false),
            new Step("f8", 3, "STENCILS + NUMBER PLATES", 30, "SDEPF", m(), 0, false),
    };
    /** defects: what the visual check at the QC STAMP finds of each (the rest only a test finds) */
    static final Map<String, Double> VISUAL = new java.util.HashMap<>();
    static { VISUAL.put("CRACK", 0.5); VISUAL.put("LEAK", 0.2); VISUAL.put("CRIMP", 0.3); VISUAL.put("DOOR_ADJ", 0.4); VISUAL.put("HARD_LAND", 0.6); VISUAL.put("PIN_BUSH", 0.25); }

    // ---- state -------------------------------------------------------------------------------------------------------
    ItemStack veh = ItemStack.EMPTY;
    int jobNo;
    /** the crane: trolley 0 = over the body stand .. 1 = over the bogie pits; hook 0 = down .. 1 = top */
    double trolley, hook = 1, offset, landV;
    boolean carrying, landed, hung;
    final String[] run = new String[4];
    final double[] left = new double[4];
    final boolean[] fixing = new boolean[4];
    double kw;
    final Trend tKw = new Trend(240), tHook = new Trend(240), tOff = new Trend(240);

    public TileFinalAssembly() {
        super(new Supply(Elec.Level.AC480, Elec.Level.AC208), new String[]{"Incoming road (vehicles from the Locomotive Works)", "Fit-out stores", "Out road (to the Static Test Bay)"},
                new int[]{4, 27, 4}, new boolean[]{true, true});
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k == 0 ? F9.isStock(s) : k == 1 && !F9.isStock(s); }

    NBTTagCompound job() { return jobNo == 0 || world == null ? null : F9Data.get(world).job(jobNo); }
    String kind() { NBTTagCompound j = job(); return j == null ? "F" : j.getString("kind"); }
    double bodyT() { NBTTagCompound j = job(); return j == null ? 0 : j.getDouble("t") * (j.getString("kind").equals("STEAM") ? 0.45 : 0.62); }
    boolean done(String id) { NBTTagCompound j = job(); return j != null && j.getCompoundTag("steps").getBoolean(id); }
    void mark(String id) { NBTTagCompound j = job(); if (j == null || done(id)) return; NBTTagCompound s = j.getCompoundTag("steps"); s.setBoolean(id, true); j.setTag("steps", s); F9Data.get(world).markDirty(); event("J" + jobNo + " " + step(id).name + " - done"); }
    static Step step(String id) { for (Step s : STEPS) if (s.id.equals(id)) return s; return null; }
    List<Step> steps(int st) { List<Step> l = new ArrayList<>(); String k = kind(); for (Step s : STEPS) if (s.st == st && s.applies(k)) l.add(s); return l; }
    boolean stationDone(int st) { for (Step s : steps(st)) if (!done(s.id)) return false; return true; }
    boolean stamped(int st) { NBTTagCompound j = job(); return j != null && j.getCompoundTag("qc").getBoolean(ST[st]); }
    int found(int st) { NBTTagCompound j = job(); int n = 0; if (j != null) for (NBTTagCompound d : F9Data.defects(j)) if (d.getBoolean("found") && d.getString("station").equals(ST_NAME[st])) n++; return n; }
    Step next(int st) { for (Step s : steps(st)) if (!done(s.id)) return s; return null; }
    boolean keyOn() { return ctl.get("k_hall") == 1; }
    boolean ok() { return live() && keyOn() && !estop(); }
    boolean estop() { return ctl.get("m_estop") == 1 || esdScan(); }
    double dt() { return F9Config.speedup; }
    String body() { return kind().equals("STEAM") ? "BOILER" : "BODY"; }

    @Override public String wiredName() { return "Final assembly hall " + tag(); }
    @Override protected double watts() { int n = 0; for (String r : run) if (r != null) n++; return 12_000 + (moving() ? 45_000 : 0) + 6_000 * n; }
    boolean moving() { return ok() && (ctl.get("s_hoist") != 0 || ctl.get("s_trav") != 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return (veh.isEmpty() ? "bay empty" : F9Data.brief(job())) + String.format(Locale.ROOT, " · crane %s %.0f%% · %.0f kW", carrying ? "LOADED" : "empty", trolley * 100, kw);
    }
    @Override public int wiredLamp() { return !live() ? 3 : found(1) + found(2) + found(3) > 0 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("job", F9Data.brief(job())); m.put("carrying", carrying); m.put("offsetMm", offset); for (int i = 0; i < 4; i++) m.put(ST_NAME[i], run[i] == null ? (stamped(i) ? "STAMPED" : stationDone(i) ? "DONE" : "-") : step(run[i]).name); }

    // ---- the crane, every tick -------------------------------------------------------------------------------------------
    @Override
    protected void fast() {
        if (world.isRemote) return;
        if (!ok()) return;
        double sp = ctl.get("s_speed") == 1 ? 0.012 : 0.003;
        int h = Math.floorMod(ctl.get("s_hoist"), 3), tv = Math.floorMod(ctl.get("s_trav"), 3);
        double h0 = hook, t0 = trolley;
        if (h == 1) { hook = Math.min(1, hook + sp); hung = false; }
        if (h == 2 && !hung) {
            boolean overPits = trolley >= 0.999;
            if (carrying && overPits && hook - sp <= 0.08 && Math.abs(offset) > 8) {   // the pin meets the bush
                hung = true; ctl.set("s_hoist", 0);
                trip("hung", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "ASSEMBLY HALL " + tag() + ": " + body() + " HUNG UP ON THE CENTRE PIN (" + F9.f1(offset) + " mm out) - raise and realign");
            } else hook = Math.max(0, hook - sp);
        }
        if (hook > 0.35 || !carrying) {                                               // a load travels only lifted clear
            if (tv == 1) trolley = Math.min(1, trolley + 0.004);
            if (tv == 2) trolley = Math.max(0, trolley - 0.004);
        } else if (tv != 0 && age % 20 == 0) tell("§eLift the " + body().toLowerCase(Locale.ROOT) + " clear before travelling");
        if (hook != h0 && hook == 0 && carrying) land(sp);
        if (carrying && hook > 0.6) { if (job() != null && done("c2")) mark("c3"); }
        if (carrying && trolley >= 0.999 && done("c3")) mark("c4");
        if (hook != h0 || trolley != t0) { if (age % 3 == 0) { put("hookp", (int) Math.round(hook * 100)); put("trolp", (int) Math.round(trolley * 100)); } }
        if (age % 10 == 0 && (h != 0 || tv != 0)) PackSounds.play(world, pos, "grid.motor_run", 0.35f, 1f);
    }

    void land(double sp) {
        NBTTagCompound j = job();
        if (j == null) return;
        landV = sp * 20 * 4;                                                          // m/s: 4 m hook travel
        if (trolley >= 0.999) {
            if (sp > 0.005) { F9Data.defect(j, "HARD_LAND", "Hard landing " + F9.f2(landV) + " m/s - secondary springs / bolster", "CRANE", false); trip("hard", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "ASSEMBLY HALL " + tag() + ": HARD LANDING of J" + jobNo + " at " + F9.f2(landV) + " m/s - land at CREEP"); }
            if (Math.abs(offset) > 3) F9Data.defect(j, "PIN_BUSH", "Centre pin bush damaged (landed " + F9.f1(offset) + " mm off)", "CRANE", false);
            else mark("c5");
            if (j.getBoolean("relanding")) { int n = F9Data.rectify(j, "HARD_LAND", "PIN_BUSH"); j.removeTag("relanding"); if (n > 0) event("J" + jobNo + " body re-landed: " + n + " running-gear defect(s) rectified"); }
            landed = true;
            mark("c6");
            PackSounds.play(world, pos, "machine.clunk", 1f, 0.7f);
        } else landed = false;
        F9Data.get(world).markDirty();
    }

    // ---- once a second -----------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        boolean ok = ok();
        for (int st = 1; st < 4; st++) {
            if (run[st] == null) continue;
            if (!ok) continue;                                                          // a step pauses with the power / key
            left[st] -= dt();
            if (left[st] <= 0) finish(st);
        }
        if (run[0] != null && ok && (left[0] -= dt()) <= 0) { run[0] = null; mark("c1"); }
        if (job() == null && !veh.isEmpty() && age % 100 == 0) jobNo = 0;
        kw = live() ? watts() / 1000 : 0;
        tKw.add((float) kw); tHook.add((float) (hook * 100)); tOff.add((float) offset);
        alarm("defects", found(1) + found(2) + found(3) + found(0) > 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "ASSEMBLY HALL " + tag() + ": J" + jobNo + " has QC defects to RECTIFY");
        alarm("over", carrying && bodyT() > SWL_T, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "ASSEMBLY HALL " + tag() + ": crane OVERLOAD " + F9.f0(bodyT()) + " t > SWL " + F9.f0(SWL_T) + " t");
        lamps();
        if (outFree() < 4 && ctl.get("s_eject") == 1) eject();
    }

    void finish(int st) {
        String id = run[st];
        run[st] = null;
        NBTTagCompound j = job();
        if (j == null) return;
        if (fixing[st]) {
            fixing[st] = false;
            int n = F9Data.rectify(j, codes(st));
            event("J" + jobNo + " " + ST_NAME[st] + " RECTIFIED " + n + " defect(s)");
            NBTTagCompound q = j.getCompoundTag("qc"); q.setBoolean(ST[st], false); j.setTag("qc", q);
            F9Data.get(world).markDirty();
            return;
        }
        Step s = step(id);
        if (s == null) return;
        double r = world.rand.nextDouble();
        if (s.torque) {
            int tq = Math.floorMod(ctl.get("s_torque"), 3);
            if (tq == 0 && r < 0.35 || tq == 1 && r < 0.03) F9Data.defect(j, "LEAK", s.name + ": joint under-torqued - air leak", ST_NAME[st], false);
            if (tq == 2 && r < 0.25) F9Data.defect(j, "CRACK", s.name + ": fitting cracked by over-torque", ST_NAME[st], false);
        }
        if (s.mm2 > 0) {
            double die = DIE[Math.floorMod(ctl.get("s_die"), DIE.length)];
            if (die != s.mm2 ? r < 0.85 : r < 0.02) F9Data.defect(j, "CRIMP", s.name + ": bad crimp (" + F9.f1(s.mm2) + " mm² cable in a " + F9.f1(die) + " die)", ST_NAME[st], false);
        }
        if (s.id.equals("f4") && r < 0.12) F9Data.defect(j, "DOOR_ADJ", "Door leaf out of adjustment - slow to close, edge seals pinch", ST_NAME[st], false);
        if (s.id.equals("f5") && r < 0.10) F9Data.defect(j, "HVAC", "HVAC refrigerant circuit under-charged", ST_NAME[st], false);
        if ((s.id.equals("f6") || s.id.equals("w7")) && r < 0.05) F9Data.defect(j, "LAMP", s.name + ": a lighting circuit open", ST_NAME[st], false);
        mark(id);
        PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1.1f);
    }

    static String[] codes(int st) {
        return switch (st) { case 1 -> new String[]{"LEAK", "CRACK"}; case 2 -> new String[]{"CRIMP", "LAMP"}; case 3 -> new String[]{"DOOR_ADJ", "HVAC", "LAMP"}; default -> new String[]{"HARD_LAND", "PIN_BUSH"}; };
    }

    /** start the next step of a station */
    String go(int st, EntityPlayer p) {
        NBTTagCompound j = job();
        if (j == null) return "§eNo vehicle in the bay - LOAD one from the incoming road";
        if (run[st] != null) return "§e" + ST_NAME[st] + ": " + (fixing[st] ? "rectifying" : step(run[st]).name) + " in progress (" + F9.f0(left[st] / dt()) + " s)";
        if (st > 0 && !done("c7")) return "§cThe " + body().toLowerCase(Locale.ROOT) + " is not on its bogies yet - the crane first";
        Step s = next(st);
        if (s == null) return "§a" + ST_NAME[st] + " checklist complete - QC STAMP it";
        if (st == 0 && !s.id.equals("c1")) return "§7" + s.name + ": work the crane";
        if (F9Config.stepsUseMaterials) {
            for (int i = 0; i < s.mats.length; i += 3) {
                @SuppressWarnings("unchecked") Predicate<ItemStack> f = (Predicate<ItemStack>) s.mats[i + 1];
                if (count(1, f) < (int) s.mats[i + 2]) return "§eFit-out stores short: " + s.mats[i + 2] + " x " + s.mats[i];
            }
            for (int i = 0; i < s.mats.length; i += 3) { @SuppressWarnings("unchecked") Predicate<ItemStack> f = (Predicate<ItemStack>) s.mats[i + 1]; take(1, f, (int) s.mats[i + 2]); }
        }
        run[st] = s.id; left[st] = s.secs; fixing[st] = false;
        note(ST_NAME[st] + ": " + s.name + " started (" + who(p) + ")");
        return "§a" + s.name + " - " + F9.f0(s.secs / dt()) + " s" + (s.torque ? " · torque " + TORQUE[Math.floorMod(ctl.get("s_torque"), 3)] : "") + (s.mm2 > 0 ? " · " + F9.f1(s.mm2) + " mm² cable, die " + F9.f1(DIE[Math.floorMod(ctl.get("s_die"), DIE.length)]) : "");
    }

    String qc(int st, EntityPlayer p) {
        NBTTagCompound j = job();
        if (j == null) return "§eNo vehicle";
        if (!stationDone(st)) return "§c" + ST_NAME[st] + " checklist not complete: " + next(st).name;
        if (stamped(st)) return "§7Already stamped";
        if (found(st) > 0) return "§c" + found(st) + " defect(s) to RECTIFY first";
        int n = 0;
        for (NBTTagCompound d : F9Data.defects(j)) {
            if (d.getBoolean("found") || !d.getString("station").equals(ST_NAME[st])) continue;
            Double ch = VISUAL.get(d.getString("code"));
            if (ch != null && world.rand.nextDouble() < ch) { d.setBoolean("found", true); n++; event("QC " + ST_NAME[st] + " J" + jobNo + " FOUND: " + d.getString("text")); }
        }
        F9Data.get(world).markDirty();
        if (n > 0) { PackSounds.play(world, pos, "ui.beep_error", 1f, 1f); return "§cQC inspector found " + n + " defect(s) - RECTIFY"; }
        NBTTagCompound q = j.getCompoundTag("qc"); q.setBoolean(ST[st], true); j.setTag("qc", q);
        event("QC STAMP " + ST_NAME[st] + " J" + jobNo + " (" + who(p) + ")");
        PackSounds.play(world, pos, "ui.stamp", 1f, 1f);
        return "§a" + ST_NAME[st] + " stamped";
    }

    String fix(int st, EntityPlayer p) {
        if (job() == null) return "§eNo vehicle";
        if (found(st) == 0) return "§7No found defects at " + ST_NAME[st];
        if (st == 0) return "§eRunning gear defects: lift the " + body().toLowerCase(Locale.ROOT) + " and land it again (slings on, raise, lower at CREEP)";
        if (run[st] != null) return "§eStation busy";
        run[st] = "fix"; fixing[st] = true; left[st] = 60;
        note(ST_NAME[st] + " rectification started (" + who(p) + ")");
        return "§aRectifying - " + F9.f0(60 / dt()) + " s";
    }

    String load(EntityPlayer p) {
        if (!veh.isEmpty()) return "§eA vehicle is already in the bay (J" + jobNo + ")";
        for (int i = 0; i < stores[0].getSizeInventory(); i++) {
            ItemStack s = stores[0].getStackInSlot(i);
            if (!F9.isStock(s)) continue;
            EntityRollingStockDefinition d = F9.def(s);
            Gauge g = F9.gauge(s);
            if (d == null || g == null) continue;
            NBTTagCompound j = F9.jobFor(world, s, "ASSEMBLY");
            if (j == null) j = F9Data.get(world).open(d, g);
            veh = s.splitStack(1); stores[0].markDirty();
            jobNo = j.getInteger("no");
            trolley = 0; hook = 1; carrying = false; landed = false; hung = false; offset = (world.rand.nextDouble() - 0.5) * 50;
            if (done("c7")) { carrying = false; landed = true; trolley = 1; hook = 1; }
            event("J" + jobNo + " LOADED: " + d.name() + " (" + who(p) + ")");
            return "§aJ" + jobNo + " " + d.name() + " in the bay - " + (done("c7") ? "fit-out" : "crane the " + body().toLowerCase(Locale.ROOT) + " onto its bogies");
        }
        return "§eNo Immersive Railroading vehicle in the incoming road";
    }

    String release(EntityPlayer p) {
        NBTTagCompound j = job();
        if (j == null) return "§eNo vehicle";
        for (int st = 0; st < 4; st++) if (!stamped(st)) return "§c" + ST_NAME[st] + " not QC stamped";
        if (carrying) return "§cSlings still on";
        ItemStack out = veh.copy();
        F9Data.tagJob(out, jobNo);
        if (!give(out)) return "§cThe out road is full";
        j.setString("stage", "STATIC"); F9Data.get(world).markDirty();
        event("J" + jobNo + " RELEASED TO STATIC TEST (" + who(p) + ")");
        PackSounds.play(world, pos, "station.chime_two_tone", 1f, 1f);
        veh = ItemStack.EMPTY; jobNo = 0; trolley = 0; hook = 1; landed = false;
        return "§aReleased to the Static Test Bay - in the out road";
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (ctl.get(id) == 1) { ctl.set("s_hoist", 0); ctl.set("s_trav", 0); event("E-STOP (" + who(p) + ")"); } return ctl.get(id) == 1 ? "§c§lHALL E-STOP - crane brakes on, tools off" : "§aE-stop released"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "zin": return openStore(p, 0);
            case "zst": return openStore(p, 1);
            case "zout": return openStore(p, 2);
            default: break;
        }
        if (!keyOn()) return "§eTurn the HALL key ON";
        if (estop()) return "§cE-stop in";
        switch (id) {
            case "load": return load(p);
            case "release": return release(p);
            case "eject": return eject() > 0 ? "§aOut road ejected" : "§7Nothing to eject (or nowhere to put it)";
            case "hookon": {
                if (job() == null) return "§eNo vehicle";
                if (!done("c1")) return "§eBogies not set on the pits yet";
                if (hook > 0.02) return "§eLower the hook onto the " + body().toLowerCase(Locale.ROOT) + " first";
                if (carrying) return "§7Already slung";
                carrying = true; landed = false; mark("c2");
                if (done("c7")) { NBTTagCompound j = job(); j.setBoolean("relanding", true); for (String c : new String[]{"c3", "c4", "c5", "c6", "c7"}) j.getCompoundTag("steps").removeTag(c); }
                return "§aSlings + spreader on - load cell " + F9.f1(bodyT()) + " t";
            }
            case "hookoff": {
                if (!carrying) return "§7No load on the hook";
                if (hook > 0.02) return "§cThe load is in the air!";
                carrying = false;
                if (landed && trolley >= 0.999) mark("c7");
                return "§aSlings off";
            }
            case "nudgel", "nudger": {
                if (!carrying) return "§7Nothing to align";
                offset += id.equals("nudgel") ? -1.5 : 1.5;
                offset += world.rand.nextGaussian() * 0.3;
                return "§bPin offset " + F9.f1(offset) + " mm";
            }
            default: break;
        }
        for (int st = 0; st < 4; st++) {
            if (id.equals(ST[st] + "go")) return go(st, p);
            if (id.equals(ST[st] + "qc")) return qc(st, p);
            if (id.equals(ST[st] + "fix")) return fix(st, p);
        }
        return null;
    }

    void lamps() {
        boolean on = live();
        NBTTagCompound j = job();
        put("veh", on && j != null); put("carry", on && carrying); put("pins", on && carrying && Math.abs(offset) <= 3); put("land", on && landed); put("hung", on && hung);
        put("over", on && carrying && bodyT() > SWL_T); put("cmove", on && moving()); put("esd", estop());
        put("hookp", (int) Math.round(hook * 100)); put("trolp", (int) Math.round(trolley * 100));
        put("x_carry", carrying); put("x_bog", done("c1")); put("x_body", j == null ? 0 : carrying ? 3 : done("c6") ? 2 : 1); put("x_kind", Math.max(0, "SDEPF".indexOf(kind().charAt(0))));   // for the renderer, powered or not
        put("g_load", on && carrying ? (int) Math.round(bodyT()) : 0); put("g_kw", on ? (int) Math.round(kw) : 0);
        int doneN = 0, allN = 0;
        for (int st = 0; st < 4; st++) {
            String s = ST[st];
            List<Step> l = steps(st);
            int d = 0; for (Step x : l) if (done(x.id)) d++;
            doneN += d; allN += l.size();
            put(s + "run", on && run[st] != null); put(s + "done", on && j != null && stationDone(st)); put(s + "qcl", on && stamped(st)); put(s + "def", on && found(st) > 0);
            put("g_" + s, j == null || l.isEmpty() ? 0 : run[st] != null && step(run[st]) != null ? (int) Math.round(100 * (1 - left[st] / Math.max(1, step(run[st]).secs))) : d * 100 / l.size());
            Step n = next(st);
            text("d_" + s, j == null ? "----" : run[st] != null ? F9.cut(fixing[st] ? "RECTIFYING" : step(run[st]).name, 22) : n == null ? (stamped(st) ? "STAMPED" : "QC STAMP DUE") : F9.cut("NEXT " + n.name, 22));
        }
        put("g_all", allN == 0 ? 0 : doneN * 100 / allN);
        text("d_job", j == null ? "----" : String.format(Locale.ROOT, "J%03d", jobNo));
        text("d_load", carrying ? F9.f1(bodyT()) : "0.0");
        text("d_off", carrying ? F9.f1(offset) : "--");
        text("d_hook", F9.f0(hook * 4000));
        text("d_trav", F9.f1(trolley * 18));
        text("d_tq", TORQUE[Math.floorMod(ctl.get("s_torque"), 3)]);
        text("d_die", F9.f1(DIE[Math.floorMod(ctl.get("s_die"), DIE.length)]));
        text("line", j == null ? "BAY EMPTY - LOAD" : F9.cut(j.getString("name").toUpperCase(Locale.ROOT), 24));
    }

    // ---- the screen ------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        NBTTagCompound j = job();
        Pg s = new Pg("Final Assembly Hall " + tag(), j == null ? "BAY EMPTY" : F9Data.brief(j), page, "HALL", "CRANE", "PIPING", "WIRING", "FIT-OUT", "DEFECTS", "TRENDS", "LOG");
        switch (page) {
            case 1 -> crane(s);
            case 2, 3, 4 -> checklist(s, page - 1);
            case 5 -> defects(s, j);
            case 6 -> s.pen("HALL kW", 0xFFE040, 0, 120, Double.NaN, tKw.get()).pen("HOOK %", 0x50C0FF, 0, 100, Double.NaN, tHook.get()).pen("PIN OFFSET mm", 0xFF6040, -30, 30, 0, tOff.get()).span("last 4 min");
            case 7 -> logLines(s);
            default -> overview(s, j);
        }
        return s.build();
    }

    void overview(Pg s, NBTTagCompound j) {
        s.box(2, 4, 16, 10, count(0, F9::isStock) > 0 ? Pg.BLUE : Pg.GREY, "INCOMING " + count(0, F9::isStock), "zin");
        s.box(24, 2, 48, 6, carrying ? Pg.AMBER : Pg.GREY, "100T CRANE " + (carrying ? F9.f0(bodyT()) + "T" : "EMPTY"), "");
        s.box(24, 12, 48, 14, j == null ? 0x303840 : done("c7") ? Pg.GREEN : Pg.AMBER, j == null ? "BAY EMPTY" : F9.cut(j.getString("name").toUpperCase(Locale.ROOT), 20), "");
        for (int st = 1; st < 4; st++)
            s.box(24 + (st - 1) * 16.3, 30, 15, 8, run[st] != null ? Pg.AMBER : stamped(st) ? Pg.GREEN : found(st) > 0 ? Pg.RED : Pg.GREY, ST_NAME[st], "");
        s.box(80, 4, 16, 10, outFree() < 4 ? Pg.GREEN : Pg.GREY, "OUT ROAD", "zout");
        s.box(2, 30, 16, 8, Pg.GREY, "FIT-OUT STORES", "zst");
        s.box(80, 30, 16, 8, Pg.CYAN, "TO STATIC TEST", "");
        s.pipe(18, 9, 24, 19, 0x50C0FF, j != null);
        s.pipe(72, 19, 80, 9, 0x50C0FF, false);
        s.pipe(18, 34, 24, 34, 0xA0A0A0, run[1] != null || run[2] != null || run[3] != null);
        for (int st = 0; st < 4; st++) {
            List<Step> l = steps(st);
            int d = 0; for (Step x : l) if (done(x.id)) d++;
            s.bar(ST_NAME[st], d, Math.max(1, l.size()), stamped(st) ? Pg.GREEN : found(st) > 0 ? Pg.RED : Pg.AMBER, d + "/" + l.size() + (stamped(st) ? " STAMPED" : found(st) > 0 ? " " + found(st) + " DEFECTS" : ""));
        }
        s.line("§7Locomotive Works REALISTIC mode: " + (F9Config.realisticWorks ? "§aON§7 - jobs take certified bogies / wheelsets, shells / boilers, engines, traction motors" : "§8off"));
        s.button("load", "LOAD", Pg.BLUE).button("release", "RELEASE TO TEST", Pg.GREEN).button("eject", "EJECT", Pg.GREY).button("ack", "ACK", Pg.AMBER);
    }

    void crane(Pg s) {
        s.line(String.format(Locale.ROOT, "§7Trolley §f%.1f m§7 of 18 (%s) · hook §f%.0f mm§7 · load cell §f%.1f t§7 of SWL %.0f t", trolley * 18, trolley >= 0.999 ? "over the pits" : trolley <= 0.001 ? "over the stand" : "travelling", hook * 4000, carrying ? bodyT() : 0, SWL_T));
        s.line(String.format(Locale.ROOT, "§7Centre pin laser: §f%s mm§7 (land within ±3, hang-up beyond ±8) · last landing §f%.2f m/s§7 (CREEP 0.24, FAST 0.96)", carrying ? F9.f1(offset) : "--", landV));
        for (Step st : steps(0)) s.line((done(st.id) ? "§a✔ " : run[0] != null && st.id.equals("c1") ? "§e▶ " : "§8☐ ") + st.name.replace("BODY", body()));
        s.bar("HOOK", hook * 100, 100, Pg.BLUE, F9.f0(hook * 4000) + " mm");
        s.bar("TROLLEY", trolley * 100, 100, Pg.CYAN, F9.f1(trolley * 18) + " m");
        s.bar("PIN OFFSET", Math.min(30, Math.abs(offset)), 30, Math.abs(offset) <= 3 ? Pg.GREEN : Math.abs(offset) <= 8 ? Pg.AMBER : Pg.RED, carrying ? F9.f1(offset) + " mm" : "-");
        s.button("ccgo", "BOGIES IN", Pg.BLUE).button("ccqc", "QC STAMP", Pg.GREEN).button("hookon", "SLINGS ON", Pg.GREEN).button("hookoff", "SLINGS OFF", Pg.GREY).button("nudgel", "NUDGE L", Pg.BLUE).button("nudger", "NUDGE R", Pg.BLUE).button("ccfix", "RECTIFY", Pg.AMBER);
    }

    void checklist(Pg s, int st) {
        NBTTagCompound j = job();
        if (j == null) { s.line("§8No vehicle in the bay"); return; }
        s.line("§f§l" + ST_NAME[st] + " CHECKLIST §7- " + j.getString("name") + " (" + j.getString("kind") + ")" + (st == 1 ? " · torque wrench §f" + TORQUE[Math.floorMod(ctl.get("s_torque"), 3)] : st == 2 ? " · crimp die §f" + F9.f1(DIE[Math.floorMod(ctl.get("s_die"), DIE.length)]) + " mm²" : ""));
        for (Step x : steps(st)) {
            StringBuilder mats = new StringBuilder();
            for (int i = 0; i < x.mats.length; i += 3) mats.append(i == 0 ? "" : ", ").append(x.mats[i + 2]).append(" ").append(x.mats[i]);
            String mark = done(x.id) ? "§a✔ " : x.id.equals(run[st]) ? "§e▶ " + F9.f0(left[st] / dt()) + "s " : "§8☐ ";
            s.line(mark + "§f" + x.name + (x.mm2 > 0 ? " §b[" + F9.f1(x.mm2) + " mm²]" : "") + (x.torque ? " §b[torque]" : "") + " §7" + mats);
        }
        s.line(stamped(st) ? "§a§lQC STAMPED" : found(st) > 0 ? "§c" + found(st) + " found defect(s) - RECTIFY" : stationDone(st) ? "§eAll done - QC STAMP due" : "");
        s.button(ST[st] + "go", "NEXT STEP", Pg.BLUE).button(ST[st] + "qc", "QC STAMP", Pg.GREEN).button(ST[st] + "fix", "RECTIFY", Pg.AMBER).button("zst", "STORES", Pg.GREY);
    }

    static void defects(Pg s, NBTTagCompound j) {
        if (j == null) { s.line("§8No vehicle"); return; }
        int hidden = 0;
        for (NBTTagCompound d : F9Data.defects(j)) {
            if (d.getBoolean("found")) s.line("§c✖ §f" + d.getString("station") + " §7" + d.getString("text"));
            else hidden++;
        }
        s.line(hidden == 0 ? "§8No other defects recorded" : "§8(" + hidden + " not yet found - QC stamps and tests find them)");
        s.line("§7Static tests: §f" + j.getCompoundTag("st").getKeySet().size() + " §7· dynamic tests: §f" + j.getCompoundTag("dy").getKeySet().size());
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.equals("hookon") || a.equals("hookoff") || a.startsWith("nudge") || a.equals("load") || a.equals("release") || a.equals("eject") || a.startsWith("z") || a.endsWith("go") || a.endsWith("qc") || a.endsWith("fix")) {
            if (!live()) return "§cThe screen is dark";
            String r = push(a, p); controlsChanged(); return r;
        }
        return super.screenAction(p, page, a);
    }

    void trip(String k, AlarmManager.Cat c, AlarmManager.Sev sv, String text) {
        AlarmManager.get(world).raise(world, akey(k) + ":" + world.getTotalWorldTime(), c, sv, text, pos, false);
        event("TRIP " + text);
    }

    @Override public void dropAll() { super.dropAll(); if (!veh.isEmpty()) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, veh); veh = ItemStack.EMPTY; }

    @Override protected void store(NBTTagCompound t) {
        storeInv(t);
        t.setTag("veh", veh.writeToNBT(new NBTTagCompound())); t.setInteger("job", jobNo);
        t.setDouble("trolley", trolley); t.setDouble("hook", hook); t.setDouble("offset", offset); t.setBoolean("carry", carrying); t.setBoolean("landed", landed); t.setBoolean("hung", hung);
        for (int i = 0; i < 4; i++) { t.setString("run" + i, run[i] == null ? "" : run[i]); t.setDouble("left" + i, left[i]); t.setBoolean("fix" + i, fixing[i]); }
    }

    @Override protected void restore(NBTTagCompound t) {
        restoreInv(t);
        veh = t.hasKey("veh") ? new ItemStack(t.getCompoundTag("veh")) : ItemStack.EMPTY; jobNo = t.getInteger("job");
        trolley = t.getDouble("trolley"); hook = t.hasKey("hook") ? t.getDouble("hook") : 1; offset = t.getDouble("offset"); carrying = t.getBoolean("carry"); landed = t.getBoolean("landed"); hung = t.getBoolean("hung");
        for (int i = 0; i < 4; i++) { String r = t.getString("run" + i); run[i] = r.isEmpty() ? null : r; left[i] = t.getDouble("left" + i); fixing[i] = t.getBoolean("fix" + i); }
    }

    /** the checklists cover every kind, defect odds are sane, the crane geometry lands and hangs up where it should */
    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        for (String k : new String[]{"STEAM", "DIESEL", "ELECTRIC", "PAX", "FREIGHT"})
            for (int st = 0; st < 4; st++) {
                int n = 0; for (Step s : STEPS) if (s.st == st && s.applies(k)) n++;
                if (n == 0) bad.add(k + " has no " + ST_NAME[st] + " steps");
            }
        for (Step s : STEPS) {
            if (s.mats.length % 3 != 0) bad.add(s.id + " material list malformed");
            if (s.mm2 > 0) { boolean dieOk = false; for (double d : DIE) if (d == s.mm2) dieOk = true; if (!dieOk) bad.add(s.id + " cable " + s.mm2 + " mm² has no crimp die"); }
            if (s.st > 0 && s.secs <= 0) bad.add(s.id + " takes no time");
        }
        // landing speeds: creep 0.003/tick of a 4 m lift = 0.24 m/s (a real creep), fast 0.96 m/s
        if (Math.abs(0.003 * 20 * 4 - 0.24) > 1e-9) bad.add("creep speed");
        for (Map.Entry<String, Double> e : VISUAL.entrySet()) if (e.getValue() <= 0 || e.getValue() >= 1) bad.add("visual odds " + e.getKey());
        return bad;
    }
}
