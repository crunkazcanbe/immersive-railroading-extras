package com.dogpound.railmap.qm8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Quality Control Lab bench (batch 8 F #21): three instruments on one 3-wide lab bench, worked like a real mill lab.
 * <ol>
 *   <li>LOG IN the first uncertified metal lot in the SAMPLE IN drawer (steel ingots / plates / rails / clips, iron,
 *   copper, aluminium, any ingot): it gets a lot number. Its TRUE chemistry and mechanicals are fixed per lot.</li>
 *   <li>SPARK SPECTROMETER: three argon-shielded burns (2 % of the argon cylinder each) read C, Mn, Si, P, S, Cr, Ni,
 *   Cu. The carbon channel drifts ~0.01 % a day - STANDARDISE on the reference block or every reading is biased.</li>
 *   <li>TENSILE TESTER: CUT SPECIMEN machines a test bar out of ONE item of the lot (it is destroyed), START pulls it at
 *   the crosshead RATE: the live stress-strain curve draws on the screen - elastic line, yield (a Lüders plateau on
 *   low-carbon steel), strain hardening to UTS, necking and fracture. FAST rate is outside ISO 6892: the result is
 *   flagged and can't be certified. The E-STOP aborts the pull.</li>
 *   <li>HARDNESS TESTER: three indents (HBW / HRB / HRC scale shown); the diamond indenter wears and reads high after
 *   ~150 indents - CHANGE INDENTER takes a diamond from the consumables drawer.</li>
 *   <li>With all three done the bench grades the lot against the SPEC (AUTO = the best grade it meets). With the QA key
 *   ON, CERTIFY stamps a mill test certificate on every matching item in SAMPLE IN and moves them to CERTIFIED OUT
 *   (or QUARANTINE if rejected), prints a paper certificate if there is paper, and logs it in the lab register.</li>
 * </ol>
 * Certificates are respected elsewhere: the Exchange pays a premium / scrap price, the rolling mill and welding cell
 * refuse rejected stock, and the MES uses the lab's first-pass yield as each plant's quality factor.
 * Alarms: ARGON LOW, STANDARDISE, INDENTER WORN, LOT REJECTED. 12 V + 120-240 V AC.
 */
public class TileQualityLab extends DcsTile implements IFurniture {
    static final String[] STORES = {"Sample In (lots to test)", "Certified Out", "Quarantine (rejected)", "Consumables (iron ingot = argon cylinder, diamond = indenter, paper)"};
    static final int[] SIZES = {9, 18, 9, 9};
    static final String[] RATE = {"SLOW", "STD", "FAST"};
    static final double[] RATE_PCT = {0.05, 0.10, 0.30};          // % strain per tick
    static final String[] SCALE = {"HBW", "HRB", "HRC"};
    static final int TS_IDLE = 0, TS_LOADED = 1, TS_RUN = 2, TS_BROKE = 3, TS_ABORT = 4;
    static final String[] TSTATE = {"IDLE", "SPECIMEN IN", "PULLING", "BROKEN", "ABORTED"};

    final InventoryBasic[] inv = new InventoryBasic[4];
    int lot, sparkLeft, sparks, indents, tstate, wear;
    String fam = "", lotItem = "";
    double argon = 100, strain, peak, stress;
    long stdAt;
    boolean tFast;
    final double[] chem = new double[8];                 // summed over the burns: C Mn Si P S Cr Ni Cu
    final double[] hb = new double[3];
    double ysM, utsM, elM;
    final List<Float> curve = new ArrayList<>();
    String result = "";

    public TileQualityLab() {
        for (int i = 0; i < 4; i++) { inv[i] = new InventoryBasic(STORES[i], true, SIZES[i]); inv[i].addInventoryChangeListener(x -> markDirty()); }
    }

    @Override public IInventory storage(int k) { return k >= 0 && k < 4 ? inv[k] : null; }
    @Override public String storeName(int k) { return STORES[k]; }
    @Override public int storeSize(int k) { return SIZES[k]; }
    @Override public void dropAll() { for (InventoryBasic i : inv) InventoryHelper.dropInventoryItems(world, pos, i); }

    String spec() { return Cert.SPECS[Math.floorMod(ctl.get("s_spec"), Cert.SPECS.length)]; }
    int rate() { return Math.floorMod(ctl.get("s_rate"), RATE.length); }
    int scale() { return Math.floorMod(ctl.get("s_scale"), SCALE.length); }
    boolean qa() { return ctl.get("k_qa") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    Cert.Fam famE() { try { return fam.isEmpty() ? null : Cert.Fam.valueOf(fam); } catch (IllegalArgumentException e) { return null; } }
    Cert.Meas truth() { Cert.Fam f = famE(); return f == null ? null : Cert.truth(f, lot, world.getSeed()); }
    double drift() { return Math.min(0.08, (world.getTotalWorldTime() - stdAt) / 24000.0 * 0.01); }
    boolean sparkDone() { return sparks >= 3; }
    boolean tensileDone() { return tstate == TS_BROKE; }
    boolean hardDone() { return indents >= 3; }
    boolean allDone() { return lot > 0 && sparkDone() && tensileDone() && hardDone(); }
    boolean worn() { return wear >= 150; }

    Cert.Meas measured() {
        Cert.Meas m = new Cert.Meas();
        if (sparks > 0) { m.c = chem[0] / sparks; m.mn = chem[1] / sparks; m.si = chem[2] / sparks; m.p = chem[3] / sparks; m.s = chem[4] / sparks; m.cr = chem[5] / sparks; m.ni = chem[6] / sparks; m.cu = chem[7] / sparks; }
        m.ys = ysM; m.uts = utsM; m.el = elM;
        int n = Math.min(3, indents); double sum = 0; for (int i = 0; i < n; i++) sum += hb[i]; m.hb = n == 0 ? 0 : sum / n;
        return m;
    }

    Cert.Grade grade() { Cert.Fam f = famE(); return f == null || !allDone() ? null : Cert.judge(f, measured(), spec()); }

    @Override public String wiredName() { return "Quality lab " + tag(); }
    @Override protected double watts() { return 600 + (sparkLeft > 0 ? 2500 : 0) + (tstate == TS_RUN ? 4000 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return lot == 0 ? "no lot logged in · argon " + f0(argon) + " %" : Cert.lotName(lot) + " " + lotItem + " · spark " + sparks + "/3 · tensile " + TSTATE[tstate] + " · hardness " + indents + "/3" + (allDone() ? " · " + (grade() == null ? "REJECT" : grade().name) : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : argon < 10 || drift() > 0.02 || worn() ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("lot", lot == 0 ? "" : Cert.lotName(lot)); m.put("argon", Math.round(argon)); m.put("tensile", TSTATE[tstate]); m.put("indents", indents); m.put("grade", allDone() ? (grade() == null ? "REJECTED" : grade().name) : ""); }

    // ---- the tensile frame: a tick at a time ------------------------------------------------------------------------
    @Override
    protected void fast() {
        if (tstate != TS_RUN) return;
        if (!live() || estop()) { tstate = TS_ABORT; event("TENSILE ABORTED at " + f2(strain) + " % (" + (estop() ? "E-STOP" : "power lost") + ") - specimen scrapped"); return; }
        Cert.Meas t = truth();
        if (t == null) { tstate = TS_ABORT; return; }
        double rateErr = rate() == 2 ? 1.04 : rate() == 0 ? 0.99 : 1.0;               // strain-rate sensitivity of the flow stress
        strain += RATE_PCT[rate()];
        stress = flow(t, strain, rateErr, Cert.Fam.valueOf(fam));
        peak = Math.max(peak, stress);
        if (age % 2 == 0) curve.add((float) stress);
        if (strain >= t.el) {
            tstate = TS_BROKE;
            Random r = new Random(lot * 31L + age);
            ysM = t.ys * rateErr * (1 + r.nextGaussian() * 0.01); utsM = peak * (1 + r.nextGaussian() * 0.005); elM = t.el + r.nextGaussian() * 0.3;
            tFast = rate() == 2;
            curve.add(0f);
            PackSounds.play(world, pos, "machine.clunk", 1.0f, 1.6f);
            if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.CRIT, pos.getX() + 0.5, pos.getY() + 1.4, pos.getZ() + 0.5, 12, 0.1, 0.2, 0.1, 0.05);
            event(String.format(Locale.ROOT, "TENSILE %s: YS %.0f UTS %.0f MPa A %.1f %%%s", Cert.lotName(lot), ysM, utsM, elM, tFast ? " - RATE NON-CONFORMING" : ""));
            checkDone();
        }
    }

    /** engineering stress (MPa) at engineering strain e (%) of a lot */
    static double flow(Cert.Meas t, double e, double k, Cert.Fam f) {
        double E = f.eGpa * 1000, ey = t.ys * k / E * 100;                          // % strain at yield
        if (e <= ey) return E * e / 100;
        boolean luders = (f == Cert.Fam.STEEL || f == Cert.Fam.IRON) && t.c < 0.25;
        double plateau = luders ? 1.4 : 0;
        if (e <= ey + plateau) return t.ys * k * (1 + 0.004 * Math.sin(e * 23));       // the Lüders band running along the bar
        double e0 = ey + plateau, eu = Math.max(e0 + 0.1, t.ue);
        if (e <= eu) { double x = (e - e0) / (eu - e0); return t.ys * k + (t.uts * k - t.ys * k) * (1 - Math.pow(1 - x, 2.2)); }
        double x = (e - eu) / Math.max(0.1, t.el - eu);
        return t.uts * k * (1 - 0.35 * x * x);                                           // necking
    }

    // ---- once a second -----------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        if (stdAt == 0) stdAt = world.getTotalWorldTime();
        boolean on = live();
        Cert.Meas t = truth();
        if (sparkLeft > 0 && on && t != null) {
            if (argon < 2) { sparkLeft = 0; event("SPARK aborted - argon cylinder empty"); }
            else {
                argon -= 2; sparkLeft--; sparks++;
                Random r = world.rand; double d = drift();
                double[] v = {t.c + d, t.mn, t.si, t.p, t.s, t.cr, t.ni, t.cu};
                double[] sd = {0.004, 0.01, 0.006, 0.0015, 0.0012, 0.004, 0.003, 0.004};
                for (int i = 0; i < 8; i++) chem[i] += Math.max(0, v[i] + r.nextGaussian() * sd[i]);
                PackSounds.play(world, pos, "grid.relay_click", 0.8f, 2.0f);
                if (world instanceof WorldServer ws) ws.spawnParticle(EnumParticleTypes.FIREWORKS_SPARK, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 6, 0.05, 0.05, 0.05, 0.02);
                if (sparkDone()) { event(String.format(Locale.ROOT, "SPARK %s: C %.3f Mn %.2f P %.3f S %.3f%s", Cert.lotName(lot), chem[0] / sparks, chem[1] / sparks, chem[3] / sparks, chem[4] / sparks, drift() > 0.02 ? " (NOT STANDARDISED)" : "")); checkDone(); }
            }
        }
        alarm("argon", on && argon < 10, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "ARGON LOW at quality lab " + tag() + " (" + f0(argon) + " %) - CHANGE CYLINDER (iron ingot deposit in the consumables drawer)");
        alarm("std", on && drift() > 0.02, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, String.format(Locale.ROOT, "SPECTROMETER NEEDS STANDARDISING at quality lab %s - carbon reads %+.3f %% high", tag(), drift()));
        alarm("wear", on && worn(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HARDNESS INDENTER WORN at quality lab " + tag() + " - readings high, CHANGE INDENTER (diamond)");
        Cert.Grade g = grade();
        Cert.Meas m = measured();
        put("lotl", on && lot > 0); put("argl", on && argon < 10); put("stdl", on && drift() > 0.02); put("sprk", on && sparkLeft > 0); put("tens", on && tstate == TS_RUN);
        put("brk", on && tstate == TS_BROKE); put("hardl", on && hardDone()); put("wearl", on && worn()); put("pass", on && allDone() && g != null && !tFast);
        put("fail", on && allDone() && (g == null || tFast)); put("qal", on && qa()); put("estl", estop());
        put("g_ar", (int) Math.round(argon)); put("g_load", (int) Math.min(100, stress * 78.5 / 1000 / 150 * 100)); put("g_ext", (int) Math.min(100, strain / 40 * 100));
        text("lotd", lot == 0 ? "NO LOT" : Cert.lotName(lot) + " " + cut(lotItem.toUpperCase(Locale.ROOT), 10));
        text("chem", sparks == 0 ? "C --- MN ---" : String.format(Locale.ROOT, "C %.3f MN %.2f", m.c, m.mn));
        text("chem2", sparks == 0 ? "P --- S ---" : String.format(Locale.ROOT, "P %.3f S %.3f", m.p, m.s));
        text("ys", tstate == TS_RUN ? String.format(Locale.ROOT, "%.0f MPA", stress) : tensileDone() ? String.format(Locale.ROOT, "YS %.0f", ysM) : "YS ---");
        text("uts", tensileDone() ? String.format(Locale.ROOT, "UTS %.0f", utsM) : tstate == TS_RUN ? String.format(Locale.ROOT, "%.1f %%", strain) : "UTS ---");
        text("el", tensileDone() ? String.format(Locale.ROOT, "A %.1f %%", elM) : TSTATE[tstate]);
        text("hbd", indents == 0 ? SCALE[scale()] + " ---" : SCALE[scale()] + " " + hardness(m.hb, scale()) + " (" + Math.min(3, indents) + "/3)");
        text("grade", !allDone() ? (lot == 0 ? "LOG IN A LOT" : "TESTING") : tFast ? "RATE NON-CONF" : g == null ? "REJECT" : g.name);
        text("spec", "SPEC " + spec());
    }

    static String hardness(double hbw, int scale) {
        if (scale == 0) return f0(hbw);
        if (scale == 1) return hbw > 240 ? ">100" : f0(Math.max(0, 130 - 7300 / Math.max(60, hbw)));   // HRB (soft steels, copper, aluminium)
        return hbw < 200 ? "<20" : f0(Math.max(20, 0.1 * hbw + 2));                                         // HRC (rail, hardened)
    }

    void checkDone() {
        if (!allDone()) return;
        Cert.Grade g = grade();
        result = tFast ? "RATE NON-CONFORMING - re-test at SLOW / STD" : g == null ? "REJECT: " + Cert.why(famE(), measured(), spec()) : "MEETS " + g.name;
        PackSounds.play(world, pos, g != null && !tFast ? "ui.beep_ok" : "ui.beep_error", 0.7f, 1f);
        note("RESULT " + Cert.lotName(lot) + ": " + result);
    }

    static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }

    // ---- the buttons -------------------------------------------------------------------------------------------------
    @Override
    public String controlPress(String id, EntityPlayer p) {
        int z = switch (id) { case "zin" -> 0; case "zout" -> 1; case "zrej" -> 2; case "zcon" -> 3; default -> -1; };
        if (z >= 0) { if (p == null) return "§7Drawers are opened by hand"; p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + z, world, pos.getX(), pos.getY(), pos.getZ()); return ""; }
        return super.controlPress(id, p);
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop() && tstate == TS_RUN) fast(); return estop() ? "§cTensile frame E-STOP" : "§aE-stop released"; }
        if (id.equals("k_qa")) { ctl.set(id, qa() ? 0 : 1); note("QA KEY " + (qa() ? "ON" : "off") + " (" + who(p) + ")"); return qa() ? "§aQA signatory key ON - CERTIFY enabled" : "§7QA key off"; }
        if (id.equals("s_rate") && tstate == TS_RUN) return "§cCan't change the rate mid-pull";
        return null;
    }

    int lotSlot() {
        for (int i = 0; i < inv[0].getSizeInventory(); i++) { ItemStack s = inv[0].getStackInSlot(i); if (Cert.family(s) != null && Cert.get(s) == null) return i; }
        return -1;
    }

    boolean sameLot(ItemStack s) {
        if (s.isEmpty() || Cert.get(s) != null || Cert.family(s) == null) return false;
        return s.getItem().getRegistryName().toString().concat(":" + s.getMetadata()).equals(lotKey);
    }
    String lotKey = "";

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "login": {
                if (lot > 0 && !allDone()) return "§c" + Cert.lotName(lot) + " is still being tested - CERTIFY it or CANCEL";
                int sl = lotSlot();
                if (sl < 0) return "§cNo uncertified metal in the SAMPLE IN drawer (steel, rail, iron, copper, aluminium, ingots)";
                ItemStack s = inv[0].getStackInSlot(sl);
                resetTests();
                lot = QmData.get(world).nextLot(); fam = Cert.family(s).name(); lotItem = s.getDisplayName();
                lotKey = s.getItem().getRegistryName() + ":" + s.getMetadata();
                event("LOT " + Cert.lotName(lot) + " logged in: " + lotItem + " (" + Cert.family(s).label + ") by " + who(p));
                return "§aLot " + Cert.lotName(lot) + " - " + lotItem;
            }
            case "cancel": if (lot == 0) return "§7No lot"; event("LOT " + Cert.lotName(lot) + " cancelled (" + who(p) + ")"); lot = 0; resetTests(); return "§eLot cancelled";
            case "spark":
                if (lot == 0) return "§cLOG IN a lot first";
                if (sparkLeft > 0) return "§7Already sparking";
                if (argon < 6) return "§cArgon too low for 3 burns - CHANGE CYLINDER";
                sparks = 0; Arrays.fill(chem, 0); sparkLeft = 3;
                return "§eSpark stand: argon flush, 3 burns" + (drift() > 0.02 ? " §c(spectrometer not standardised!)" : "");
            case "std":
                if (argon < 2) return "§cNo argon";
                argon -= 2; stdAt = world.getTotalWorldTime(); event("SPECTROMETER STANDARDISED on the reference block (" + who(p) + ")");
                PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1f); return "§aStandardised - carbon drift zeroed";
            case "cyl": {
                if (!take(Items.IRON_INGOT)) return "§cThe consumables drawer needs an iron ingot (cylinder deposit)";
                argon = 100; event("ARGON CYLINDER changed (" + who(p) + ")"); PackSounds.play(world, pos, "machine.clunk", 0.6f, 1.2f); return "§aNew argon cylinder - 200 bar";
            }
            case "cut": {
                if (lot == 0) return "§cLOG IN a lot first";
                if (tstate == TS_RUN) return "§cThe frame is pulling";
                if (tstate == TS_LOADED) return "§7A specimen is already in the grips";
                for (int i = 0; i < inv[0].getSizeInventory(); i++) {
                    ItemStack s = inv[0].getStackInSlot(i);
                    if (sameLot(s)) { s.shrink(1); if (s.isEmpty()) inv[0].setInventorySlotContents(i, ItemStack.EMPTY); inv[0].markDirty(); tstate = TS_LOADED; strain = 0; stress = 0; peak = 0; curve.clear(); PackSounds.play(world, pos, "machine.servo", 0.8f, 1.4f); return "§aTest bar machined from one " + lotItem + " (destroyed) - in the grips"; }
                }
                return "§cNo item of the lot left in SAMPLE IN to machine a specimen from";
            }
            case "tstart":
                if (tstate != TS_LOADED) return tstate == TS_RUN ? "§7Already pulling" : "§cCUT SPECIMEN first";
                if (estop()) return "§cE-STOP is in";
                tstate = TS_RUN; strain = 0; curve.clear(); event("TENSILE START " + Cert.lotName(lot) + " at " + RATE[rate()] + " (" + who(p) + ")");
                return "§eCrosshead moving - " + RATE[rate()] + (rate() == 2 ? " §c(outside ISO 6892 - result can't be certified)" : "");
            case "tstop": if (tstate != TS_RUN) return "§7Not pulling"; tstate = TS_ABORT; event("TENSILE STOPPED by " + who(p) + " - specimen scrapped"); return "§eStopped - specimen scrapped, CUT another";
            case "hard": {
                if (lot == 0) return "§cLOG IN a lot first";
                if (indents >= 3) return "§7Three indents done";
                Cert.Meas t = truth();
                double v = t.hb * (worn() ? 1.08 : 1.0) * (1 + world.rand.nextGaussian() * 0.012);
                hb[indents++] = v; wear++;
                PackSounds.play(world, pos, "machine.servo", 0.6f, 0.8f);
                if (hardDone()) { event(String.format(Locale.ROOT, "HARDNESS %s: %.0f HBW (3 indents)", Cert.lotName(lot), measured().hb)); checkDone(); }
                return String.format(Locale.ROOT, "§7Indent %d: %s %s", indents, SCALE[scale()], hardness(v, scale()));
            }
            case "indenter": if (!take(Items.DIAMOND)) return "§cThe consumables drawer needs a diamond"; wear = 0; event("HARDNESS INDENTER changed (" + who(p) + ")"); return "§aNew diamond indenter";
            case "certify": return certify(p);
            case "retest": if (lot == 0) return "§7No lot"; resetTests(); return "§eResults cleared - re-test " + Cert.lotName(lot);
            default: return null;
        }
    }

    void resetTests() { sparkLeft = 0; sparks = 0; Arrays.fill(chem, 0); indents = 0; Arrays.fill(hb, 0); tstate = TS_IDLE; strain = 0; stress = 0; peak = 0; curve.clear(); ysM = utsM = elM = 0; tFast = false; result = ""; }

    boolean take(net.minecraft.item.Item it) {
        for (int i = 0; i < inv[3].getSizeInventory(); i++) { ItemStack s = inv[3].getStackInSlot(i); if (s.getItem() == it) { s.shrink(1); if (s.isEmpty()) inv[3].setInventorySlotContents(i, ItemStack.EMPTY); inv[3].markDirty(); return true; } }
        return false;
    }

    String certify(EntityPlayer p) {
        if (lot == 0) return "§cNo lot";
        if (!allDone()) return "§cFinish the tests first (spark " + sparks + "/3, tensile " + TSTATE[tstate] + ", hardness " + indents + "/3)";
        if (!qa()) return "§cTurn the QA signatory key";
        if (tFast) return "§cThe tensile result was pulled too FAST - re-test at SLOW / STD";
        Cert.Fam f = famE();
        Cert.Meas m = measured();
        Cert.Grade g = Cert.judge(f, m, spec());
        String why = g == null ? Cert.why(f, m, spec()) : "";
        NBTTagCompound c = Cert.make(lot, f, m, g, why, Recorder.clock(world, world.getTotalWorldTime()), "Lab " + tag());
        int moved = 0, stamped = 0;
        InventoryBasic dest = g != null ? inv[1] : inv[2];
        for (int i = 0; i < inv[0].getSizeInventory(); i++) {
            ItemStack s = inv[0].getStackInSlot(i);
            if (!sameLot(s)) continue;
            Cert.stamp(s, c); stamped += s.getCount();
            ItemStack left = insert(dest, s.copy());
            moved += s.getCount() - left.getCount();
            inv[0].setInventorySlotContents(i, left);
        }
        if (stamped == 0) return "§cNothing of the lot left to certify";
        boolean printed = false;
        if (take(Items.PAPER)) {
            ItemStack paper = new ItemStack(Items.PAPER);
            paper.setStackDisplayName("§fMill Test Certificate " + Cert.lotName(lot));
            NBTTagList lore = new NBTTagList();
            List<String> t = new ArrayList<>(); t.add("§7" + lotItem + " x" + stamped); ItemStack probe = new ItemStack(Items.PAPER); Cert.stamp(probe, c); Cert.tooltip(probe, t);
            for (String l : t) lore.appendTag(new NBTTagString(l));
            paper.getTagCompound().getCompoundTag("display").setTag("Lore", lore);
            Cert.stamp(paper, c);
            printed = insert(dest, paper).isEmpty();
        }
        String line = Cert.lotName(lot) + " " + lotItem + " x" + stamped + " -> " + (g == null ? "REJECTED (" + why + ")" : g.name);
        QmData.get(world).result(f.name(), g != null, Recorder.clock(world, world.getTotalWorldTime()) + " " + line);
        event("CERTIFIED " + line + " by " + who(p));
        alarm("rej", g == null, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "LOT REJECTED at quality lab " + tag() + ": " + line + " - in QUARANTINE");
        PackSounds.play(world, pos, g != null ? "ui.beep_ok" : "ui.beep_error", 0.8f, 1f);
        lot = 0; resetTests();
        return (g != null ? "§aCertified " + g.name : "§cREJECTED - quarantined") + " §7(" + stamped + " stamped, " + moved + " moved" + (printed ? ", certificate printed" : "") + ")";
    }

    static ItemStack insert(InventoryBasic inv, ItemStack s) {
        for (int i = 0; i < inv.getSizeInventory() && !s.isEmpty(); i++) {
            ItemStack t = inv.getStackInSlot(i);
            if (t.isEmpty()) { inv.setInventorySlotContents(i, s); return ItemStack.EMPTY; }
            if (ItemStack.areItemsEqual(t, s) && ItemStack.areItemStackTagsEqual(t, s)) { int n = Math.min(s.getCount(), t.getMaxStackSize() - t.getCount()); if (n > 0) { t.grow(n); s.shrink(n); } }
        }
        inv.markDirty();
        return s;
    }

    // ---- the screen ----------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Cert.Grade g = grade();
        Pg s = new Pg("Quality Control Lab " + tag(), lot == 0 ? "§7no lot" : "§f" + Cert.lotName(lot) + " " + (allDone() ? (g != null && !tFast ? "§a" + g.name : "§cREJECT") : "§etesting"), page, "TENSILE", "CHEMISTRY", "HARDNESS", "CERTIFICATE", "REGISTER", "LOG");
        Cert.Meas m = measured();
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§7Spark stand · argon §f%.0f %% §7· burns §f%d/3 §7· carbon drift §f%+.3f %%%s", argon, sparks, drift(), drift() > 0.02 ? " §c- STANDARDISE" : " §a(ok)"));
                Cert.Grade lim = limitGrade();
                String[] el = {"C", "Mn", "Si", "P", "S", "Cr", "Ni", "Cu"};
                double[] v = {m.c, m.mn, m.si, m.p, m.s, m.cr, m.ni, m.cu};
                double[] max = {lim != null && !Double.isNaN(lim.cMax) ? lim.cMax : 1.0, 2.0, 1.0, lim != null && !Double.isNaN(lim.pMax) ? lim.pMax : 0.05, lim != null && !Double.isNaN(lim.sMax) ? lim.sMax : 0.05, 0.5, 0.5, 0.6};
                for (int i = 0; i < 8; i++) s.bar(el[i] + " %", v[i], max[i] * (i == 0 || i == 3 || i == 4 ? 1.25 : 1), sparks == 0 ? Pg.GREY : v[i] > max[i] && (i == 0 || i == 3 || i == 4) ? Pg.RED : Pg.CYAN, sparks == 0 ? "---" : String.format(Locale.ROOT, i == 0 || i == 3 || i == 4 ? "%.3f" : "%.2f", v[i]) + (i == 0 || i == 3 || i == 4 ? " / max " + max[i] : ""));
                s.button("spark", "SPARK x3", Pg.AMBER).button("std", "STANDARDISE", Pg.BLUE).button("cyl", "CHANGE CYL", Pg.GREY).button("login", "LOG IN LOT", Pg.GREEN).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Brinell / Rockwell tester · indents §f%d/3 §7· indenter wear §f%d§7/150%s", indents, wear, worn() ? " §c- WORN, reads high" : ""));
                for (int i = 0; i < 3; i++) s.bar("INDENT " + (i + 1), i < indents ? hb[i] : 0, 450, i < indents ? Pg.PURPLE : Pg.GREY, i < indents ? f0(hb[i]) + " HBW · " + SCALE[scale()] + " " + hardness(hb[i], scale()) : "---");
                Cert.Grade lim = limitGrade();
                if (lim != null && !Double.isNaN(lim.hbMin)) s.line("§7" + lim.name + " band: §f" + f0(lim.hbMin) + " - " + f0(lim.hbMax) + " HBW");
                if (indents > 0) s.line(String.format(Locale.ROOT, "§7Mean §f%.0f HBW §7(≈ UTS %.0f MPa)", m.hb, m.hb * 3.45));
                s.button("hard", "INDENT", Pg.PURPLE).button("s_scale", "SCALE", Pg.BLUE).button("indenter", "NEW INDENTER", Pg.GREY);
            }
            case 3 -> {
                if (lot == 0) s.line("§8No lot logged in. Put metal in SAMPLE IN, press LOG IN LOT.");
                else {
                    s.line("§f" + Cert.lotName(lot) + " §7" + lotItem + " · " + famE().label + " · spec §f" + spec());
                    s.line(String.format(Locale.ROOT, "§7Chem %s · Tensile %s · Hardness %s", sparkDone() ? "§aOK" : "§e" + sparks + "/3", tensileDone() ? (tFast ? "§cFAST" : "§aOK") : "§e" + TSTATE[tstate], hardDone() ? "§aOK" : "§e" + indents + "/3"));
                    for (Cert.Grade x : Cert.GRADES) if (x.fam == famE()) { String b = allDone() ? x.breach(m) : "-"; s.line("  §f" + x.name + "  " + (!allDone() ? "§8pending" : b.isEmpty() ? "§aMEETS" : "§c" + b)); }
                    if (!result.isEmpty()) s.line((result.startsWith("MEETS") ? "§a" : "§c") + result);
                }
                s.line(qa() ? "§aQA key ON" : "§7QA key off - turn it to CERTIFY");
                s.button("certify", "CERTIFY", Pg.GREEN).button("s_spec", "SPEC", Pg.PURPLE).button("retest", "RE-TEST", Pg.AMBER).button("cancel", "CANCEL LOT", Pg.RED).button("login", "LOG IN LOT", Pg.BLUE);
            }
            case 4 -> {
                QmData d = QmData.get(world);
                for (Map.Entry<String, int[]> e : d.stats.entrySet()) s.bar(e.getKey(), e.getValue()[1], Math.max(1, e.getValue()[0]), e.getValue()[1] >= e.getValue()[0] * 0.9 ? Pg.GREEN : Pg.AMBER, e.getValue()[1] + "/" + e.getValue()[0] + " passed");
                for (String l : d.register) s.line("§7" + l);
                if (d.register.isEmpty()) s.line("§8(no certificates issued yet)");
            }
            case 5 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                float[] c = new float[curve.size()]; for (int i = 0; i < c.length; i++) c[i] = curve.get(i);
                double hi = Math.max(400, Math.ceil(peak / 100 + 1) * 100);
                s.pen("STRESS MPa", 0x60FF60, 0, hi, ysM > 0 ? ysM : Double.NaN, c).span(String.format(Locale.ROOT, "strain 0 - %.1f %%", strain));
                s.line(String.format(Locale.ROOT, "§7Frame §f%s §7· rate §f%s §7· strain §f%.2f %% §7· stress §f%.0f MPa §7· load §f%.1f kN", TSTATE[tstate], RATE[rate()], strain, stress, stress * 78.5 / 1000));
                if (tensileDone()) s.line(String.format(Locale.ROOT, "§7Rp0.2 §f%.0f MPa §7Rm §f%.0f MPa §7A §f%.1f %%  §7Rp/Rm §f%.2f%s", ysM, utsM, elM, ysM / Math.max(1, utsM), tFast ? "  §cRATE NON-CONFORMING" : ""));
                s.button("cut", "CUT SPECIMEN", Pg.BLUE).button("tstart", "START PULL", Pg.GREEN).button("tstop", "STOP", Pg.RED).button("s_rate", "RATE", Pg.PURPLE).button("login", "LOG IN LOT", Pg.GREY);
            }
        }
        return s.build();
    }

    Cert.Grade limitGrade() {
        Cert.Fam f = famE();
        if (f == null) return null;
        Cert.Grade g = Cert.grade(spec());
        if (g != null && g.fam == f) return g;
        for (Cert.Grade x : Cert.GRADES) if (x.fam == f) g = x;
        return g;
    }

    @Override
    protected void store(NBTTagCompound t) {
        for (int i = 0; i < 4; i++) t.setTag("inv" + i, TileFurniture.save(inv[i]));
        t.setInteger("lot", lot); t.setString("fam", fam); t.setString("item", lotItem); t.setString("key", lotKey); t.setDouble("argon", argon); t.setLong("stdAt", stdAt); t.setInteger("wear", wear);
        t.setInteger("sparks", sparks); for (int i = 0; i < 8; i++) t.setDouble("ch" + i, chem[i]);
        t.setInteger("ind", indents); for (int i = 0; i < 3; i++) t.setDouble("hb" + i, hb[i]);
        t.setInteger("ts", tstate == TS_RUN ? TS_ABORT : tstate); t.setDouble("ys", ysM); t.setDouble("uts", utsM); t.setDouble("el", elM); t.setBoolean("fast", tFast); t.setString("res", result);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        for (int i = 0; i < 4; i++) TileFurniture.load(inv[i], t.getCompoundTag("inv" + i));
        lot = t.getInteger("lot"); fam = t.getString("fam"); lotItem = t.getString("item"); lotKey = t.getString("key"); argon = t.hasKey("argon") ? t.getDouble("argon") : 100; stdAt = t.getLong("stdAt"); wear = t.getInteger("wear");
        sparks = t.getInteger("sparks"); for (int i = 0; i < 8; i++) chem[i] = t.getDouble("ch" + i);
        indents = t.getInteger("ind"); for (int i = 0; i < 3; i++) hb[i] = t.getDouble("hb" + i);
        tstate = t.getInteger("ts"); ysM = t.getDouble("ys"); utsM = t.getDouble("uts"); elM = t.getDouble("el"); tFast = t.getBoolean("fast"); result = t.getString("res");
    }

    /** the stress-strain curve without a world */
    static List<String> selftest() {
        List<String> bad = new ArrayList<>(Cert.selftest());
        for (Cert.Fam f : Cert.Fam.values()) {
            Cert.Meas t = Cert.truth(f, 42, 9);
            double peak = 0, last = 0;
            for (double e = 0; e <= t.el; e += 0.05) { last = flow(t, e, 1, f); peak = Math.max(peak, last); }
            if (Math.abs(peak - t.uts) > t.uts * 0.02) bad.add(String.format(Locale.ROOT, "%s: curve peak %.0f vs UTS %.0f", f, peak, t.uts));
            if (last >= peak) bad.add(f + ": no necking before fracture");
            if (Math.abs(flow(t, t.ys / (f.eGpa * 1000) * 100 * 0.5, 1, f) - t.ys * 0.5) > 1) bad.add(f + ": elastic line not E");
        }
        return bad;
    }
}
