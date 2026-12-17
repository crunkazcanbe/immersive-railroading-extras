package com.dogpound.railmap.steel8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Ladle Furnace (batch 8 A #2): secondary metallurgy station - ladle car, water-cooled roof, three graphite electrodes on
 * their masts fed by an 18 MVA furnace transformer (13.8 kV 3φ, 9 taps), argon stirring through the ladle's porous plug,
 * alloy bunkers with a weigh hopper and an aluminium wire feeder, temperature / sample probe. 12 V control.
 * <p>
 * The crane sets the BOF's ladle on the car. Roof DOWN, electrodes DOWN, MAIN BREAKER CLOSE, ARC ON: the arc heats the
 * steel ~4 °C/min per 10 MW (less with a thin slag cover). Argon stirs: SOFT for inclusions, MEDIUM / HARD to dissolve
 * additions and desulphurise (needs a deoxidised heat under a lime slag above 1560 °C); HARD with the roof up opens a
 * slag eye - nitrogen and oxygen pick-up. Additions (FeMn, FeSi, coke recarburiser, lime, Al wire) dissolve at the rate
 * the stirring allows; SAMPLE reads the chemistry, TEMP the temperature. When every element is in the aim grade's window
 * and the superheat is 35-75 °C: RELEASE TO CASTER. A heat left too long freezes (a skull) - DESKULL it; worn ladles are
 * relined here (16 brick blocks), cold ladles PREHEATED.
 */
public class TileLadleFurnace extends S8Tile {
    static final String[] ARGON = {"OFF", "SOFT", "MEDIUM", "HARD"};
    static final double[] ARGON_MIX = {0.002, 0.012, 0.03, 0.06};    // fraction of a pending addition dissolved per plant second
    static final double[] KG = {400, 400, 100, 100, 1000};           // FeMn, FeSi, coke, Al wire, lime per item

    final InventoryBasic bunker = inv("LF alloy bunkers", 18, this), out = inv("LF skull / scrap bin", 9, this);
    double roof, elec, electrode = 100, mw, measT = -1, preheat;
    boolean vcb, arc, released, offgrade;
    int smpTimer, deskullT, relineT;
    NBTTagCompound sample, pend = new NBTTagCompound();
    final Trend tT = new Trend(240), tMw = new Trend(240), tS = new Trend(240), tAr = new Trend(240);

    public TileLadleFurnace() { super(new Supply(Elec.Level.MV13800), 1); }

    @Override public IInventory storage(int k) { return k == 0 ? bunker : k == 1 ? out : null; }
    @Override protected IInventory chargeInv() { return bunker; }
    @Override protected IInventory outInv() { return out; }
    @Override protected double[] spotPx(int i) { return new double[]{8, 1.5, 8}; }
    @Override public String spotName(int i) { return "LF LADLE CAR"; }
    @Override public String canTake(int i) { return roof > 0.05 || elec > 0.05 ? "roof / electrodes down - raise them" : null; }
    @Override public String canPut(int i, ItemStack l) { return !ladle[0].isEmpty() ? "car occupied" : roof > 0.05 ? "roof is down" : null; }

    @Override public void put(int i, ItemStack l) { super.put(i, l); released = false; offgrade = false; sample = null; measT = -1; pend = new NBTTagCompound(); }

    boolean keyOn() { return ctl.get("k_ctl") == 1; }
    boolean eng() { return ctl.get("k_eng") == 1; }
    int tap() { return Math.floorMod(ctl.get("s_tap"), 9) + 1; }
    int argon() { return Math.floorMod(ctl.get("s_argon"), ARGON.length); }
    ItemStack l() { return ladle[0]; }
    NBTTagCompound h() { return Heat.of(l()); }
    boolean steel() { return !l().isEmpty() && Heat.full(l()) && !Heat.frozen(l()); }

    Heat.Grade aim() {
        int g = Math.floorMod(ctl.get("s_grade"), Heat.GRADES.length + 1);
        if (g > 0) return Heat.GRADES[g - 1];
        Heat.Grade a = l().isEmpty() ? null : Heat.grade(h().getString("aim"));
        return a == null ? Heat.GRADES[1] : a;
    }

    double tonnes() { return Heat.tonnes(l()); }
    double superheat() { return steel() ? h().getDouble("t") - Heat.liquidus(h()) : 0; }

    @Override public String wiredName() { return "Ladle furnace " + tag(); }
    @Override protected double watts() { return (30_000 + (Math.abs(ctl.get("s_elec")) > 0 ? 90_000 : 0) + mw * 1e6) * S8Config.powerScale; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · %s · arc %.1f MW tap %d · argon %s%s", l().isEmpty() ? "no ladle" : Heat.brief(l()), aim().id, mw, tap(), ARGON[argon()], released ? " · RELEASED" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : !l().isEmpty() && Heat.frozen(l()) ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("ladle", Heat.brief(l())); m.put("aim", aim().id); m.put("arcMW", mw); m.put("argon", ARGON[argon()]); m.put("released", released); m.put("supply", mains.what); }

    @Override
    protected void fast() {
        if (world.isRemote) return;
        boolean ok = live() && keyOn() && !estop();
        double r0 = roof, e0 = elec;
        int want = ctl.get("s_roof");                      // 0 UP 1 DOWN
        if (ok) {
            if (want == 1 && roof < 1 && !l().isEmpty()) roof = Math.min(1, roof + 0.02);
            if (want == 0 && elec <= 0.01) roof = Math.max(0, roof - 0.02);
            int se = ctl.get("s_elec");                    // 0 STOP 1 LOWER 2 RAISE
            if (se == 1 && roof >= 1) elec = Math.min(1, elec + 0.01);
            if (se == 2) elec = Math.max(0, elec - 0.015);
        }
        if (age % 4 == 0 && (r0 != roof || e0 != elec)) { put("roofp", (int) Math.round(roof * 100)); put("elecp", (int) Math.round(elec * 100)); }
    }

    @Override
    protected void second() {
        double dt = dt();
        boolean ok = live() && keyOn() && !estop();
        if (arc && (!ok || !vcb || elec < 0.95 || roof < 1 || !steel())) arcOff(!ok ? (estop() ? "E-STOP" : "no control / supply") : !vcb ? "breaker open" : !steel() ? "no liquid steel" : "electrodes / roof not down");
        mw = arc ? tap() * 2.0 * (0.9 + world.rand.nextDouble() * 0.2) : 0;
        if (arc) {
            electrode -= mw * dt / 3600 * 6;
            if (electrode <= 5) { arcOff("ELECTRODES CONSUMED - add a graphite electrode"); electrode = 5; }
            if (age % 60 < 20) PackSounds.play(world, pos, "machine.arc_furnace", 0.5f, 1.1f);
        }
        if (!l().isEmpty()) {
            NBTTagCompound h = h();
            if (steel()) {
                double t = tonnes(), slag = h.getDouble("lime");
                double eff = slag >= 800 ? 0.6 : 0.38;
                h.setDouble("t", h.getDouble("t") + mw * 1000 * eff * dt / (t * 1000 * Heat.CP));
                // stirring: additions dissolve, the slag works
                int ar = argon();
                for (String el : new String[]{"FEMN", "FESI", "COKE", "AL", "LIME"}) {
                    double kg = pend.getDouble(el);
                    if (kg <= 0.5) continue;
                    double part = Math.max(Math.min(kg, 5), kg * ARGON_MIX[ar] * dt);
                    pend.setDouble(el, kg - Math.min(kg, part));
                    Heat.alloy(h, el, Math.min(kg, part));
                }
                if (ar >= 2 && h.getDouble("Al") > 0.015 && h.getDouble("lime") >= 1000 && h.getDouble("t") > 1560)
                    h.setDouble("S", h.getDouble("S") * Math.exp(-0.0012 * (ar == 3 ? 1.6 : 1) * dt));
                if (ar == 3 && roof < 1) {                     // an open slag eye under the open roof
                    h.setDouble("N", h.getDouble("N") + 0.4 * dt / 8);
                    h.setDouble("Al", Math.max(0, h.getDouble("Al") - 0.0004 * dt / 8));
                }
                if (ar > 0 && h.getDouble("O") > 8 && h.getDouble("Al") > 0.01) h.setDouble("O", h.getDouble("O") * Math.exp(-0.003 * dt));   // inclusions float out
            }
            Heat.cool(l(), dt * (ARGON_MIX[argon()] > 0.05 ? 1.5 : 1), roof >= 1 || h.getDouble("lime") > 500);
            if (preheat > 0 && !Heat.full(l())) { h.setDouble("t", Math.min(1100, h.getDouble("t") + 6 * dt)); if (--preheat <= 0 || h.getDouble("t") >= 1100) { preheat = 0; event("LADLE PREHEATED " + f0(h.getDouble("t")) + " °C"); } }
            if (released && steel() && (superheat() < 25 || !Heat.offSpec(h, aim()).isEmpty())) { released = false; h.setBoolean("released", false); event("RELEASE WITHDRAWN - heat no longer in spec / too cold"); }
        }
        if (smpTimer > 0 && --smpTimer == 0 && steel()) {
            sample = h().copy();
            for (String el : new String[]{"C", "Mn", "Si", "S", "P", "Al"}) sample.setDouble(el, Math.max(0, sample.getDouble(el) * (1 + world.rand.nextGaussian() * 0.01)));
            event("SAMPLE " + h().getString("heat") + ": " + Heat.chem(sample));
            PackSounds.play(world, pos, "ui.beep_ok", 1f, 1f);
        }
        if (deskullT > 0 && --deskullT == 0) deskull();
        if (relineT > 0 && --relineT == 0 && !l().isEmpty()) { h().setInteger("life", 60); event("LADLE RELINED - 60 heats"); }
        alarms();
        tT.add(steel() ? (float) h().getDouble("t") : Float.NaN);
        tMw.add((float) mw);
        tS.add(steel() ? (float) (h().getDouble("S") * 1000) : Float.NaN);
        tAr.add(argon() * 33);
        lamps();
    }

    void arcOff(String why) { if (arc) { arc = false; event("ARC OFF - " + why); } }

    void deskull() {
        if (l().isEmpty()) return;
        double u = Heat.units(l());
        int n = (int) Math.max(1, Math.round(u));
        for (int i = 0; i < n; i++) emit(ItemMaterial.make(ItemMaterial.M.SCRAP, 1));
        Heat.pour(l(), -Heat.mb(l()), null);
        NBTTagCompound h = h();
        h.setDouble("t", 400); h.setInteger("life", Math.max(0, h.getInteger("life") - 5));
        event("DESKULLED: " + n + " Steel Scrap to the bin");
    }

    void alarms() {
        boolean st = steel();
        alarm("frozen", !l().isEmpty() && Heat.frozen(l()), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "LF " + tag() + " ladle " + h().getString("heat") + " FROZEN (skull) - DESKULL");
        alarm("cold", st && superheat() < 25, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LF " + tag() + " heat cold: superheat " + f0(superheat()) + " °C - arc on");
        alarm("hot", st && superheat() > 110, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LF " + tag() + " heat over-hot: superheat " + f0(superheat()) + " °C");
        alarm("elec", electrode < 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LF " + tag() + " electrodes " + f0(electrode) + " % - add a graphite electrode");
        alarm("life", !l().isEmpty() && h().getInteger("life") <= 3, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LF " + tag() + " ladle lining " + h().getInteger("life") + " heats left - reline");
    }

    void lamps() {
        boolean on = live(), st = steel();
        NBTTagCompound h = l().isEmpty() ? new NBTTagCompound() : h();
        put("vcb", on && vcb); put("arc", on && arc); put("roof", on && roof >= 1); put("edn", on && elec >= 0.95); put("ar", on && argon() > 0 && !l().isEmpty());
        put("ldl", on && !l().isEmpty()); put("smp", on && smpTimer > 0); put("rel", on && released); put("off", on && offgrade); put("hot", on && st && superheat() > 110); put("cold", on && st && superheat() < 25);
        put("frz", on && !l().isEmpty() && Heat.frozen(l())); put("elow", on && electrode < 20); put("pre", on && preheat > 0); put("esd", estop());
        put("g_mw", (int) Math.round(mw)); put("g_t", (int) Math.round(st ? h.getDouble("t") : 0)); put("g_ar", argon() * 33); put("g_ka", (int) Math.round(arc ? mw * 1000 / (Math.sqrt(3) * 0.42 * 1000) : 0)); put("g_el", (int) Math.round(electrode));
        text("d_t", st ? (measT < 0 ? "----" : f0(measT)) : "----");
        text("d_sh", st && measT > 0 ? f0(measT - Heat.liquidus(h)) : "---");
        NBTTagCompound sm = sample;
        text("d_c", sm == null ? "-.---" : f3(sm.getDouble("C"))); text("d_mn", sm == null ? "-.--" : f2(sm.getDouble("Mn"))); text("d_si", sm == null ? "-.--" : f2(sm.getDouble("Si")));
        text("d_s", sm == null ? "-.---" : f3(sm.getDouble("S"))); text("d_al", sm == null ? "-.---" : f3(sm.getDouble("Al")));
        text("d_heat", l().isEmpty() ? "-----" : h.getString("heat")); text("d_grade", aim().id); text("d_mw", f1(mw));
        text("line", l().isEmpty() ? "NO LADLE" : !Heat.full(l()) ? "EMPTY LADLE " + f0(h.getDouble("t")) + "C" : Heat.frozen(l()) ? "FROZEN SKULL" : released ? "RELEASED " + aim().id : Heat.offSpec(h, aim()).isEmpty() ? "IN SPEC - CHECK TEMP" : "TRIM " + aim().id);
        put("lft", (int) Math.round(Heat.units(l()) * 10));
    }

    static boolean isFeMn(ItemStack s) { return ItemSteel.is(s, ItemSteel.M.FEMN) || ore(s, "dustManganese", "ingotManganese"); }
    static boolean isFeSi(ItemStack s) { return ItemSteel.is(s, ItemSteel.M.FESI) || ore(s, "itemSilicon", "dustSilicon"); }
    static boolean isAl(ItemStack s) { return ItemSteel.is(s, ItemSteel.M.ALWIRE) || ore(s, "ingotAluminum", "ingotAluminium"); }
    static boolean isCoke(ItemStack s) { return !s.isEmpty() && (s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.COKE || ore(s, "fuelCoke")); }
    static boolean isElectrode(ItemStack s) { return !s.isEmpty() && s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.ELECTRODE; }

    String add(String el, Predicate<ItemStack> what, double kg, String name, EntityPlayer p) {
        if (!steel()) return "§eNo liquid steel on the car";
        if (takeOne(bunker, what).isEmpty()) return "§eNo " + name + " in the bunkers";
        pend.setDouble(el, pend.getDouble(el) + kg);
        note(name + " " + f0(kg) + " kg weighed in (" + who(p) + ")");
        released = false; h().setBoolean("released", false);
        PackSounds.play(world, pos, "machine.clunk", 0.7f, 1.2f);
        return "§a" + name + " " + f0(kg) + " kg into the ladle - stir it in";
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (estop()) { arcOff("E-STOP"); vcb = false; event("E-STOP - breaker opened (" + who(p) + ")"); } return estop() ? "§c§lLF EMERGENCY STOP - breaker open" : "§aE-stop released"; }
        if (id.equals("s_roof") && ctl.get(id) == 1 && elec > 0.01) return "§cRaise the electrodes before the roof";
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (!keyOn() && !id.equals("ladle") && !id.equals("bunk") && !id.equals("bin")) return "§eTurn the CONTROL key ON";
        switch (id) {
            case "bunk": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "bin": if (p != null) p.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE + 1, world, pos.getX(), pos.getY(), pos.getZ()); return "";
            case "ladle": return roof > 0.05 ? "§cRoof is down" : handLadle(p);
            case "vcbclose": if (estop()) return "§cE-stop in"; if (!vcb) { vcb = true; event("MAIN BREAKER CLOSED (" + who(p) + ")"); PackSounds.play(world, pos, "grid.breaker_close", 1f, 1f); } return "§aFurnace transformer energised";
            case "vcbopen": arcOff("breaker opened"); if (vcb) { vcb = false; event("MAIN BREAKER OPEN (" + who(p) + ")"); PackSounds.play(world, pos, "grid.breaker_trip", 1f, 1f); } return "§7Breaker open";
            case "arcon": {
                if (!vcb) return "§cClose the main breaker";
                if (roof < 1) return "§cRoof not down";
                if (elec < 0.95) return "§cElectrodes not down";
                if (!steel()) return "§eNo liquid steel";
                if (electrode <= 5) return "§cElectrodes consumed";
                if (!arc) { arc = true; event("ARC ON tap " + tap() + " (" + who(p) + ")"); PackSounds.play(world, pos, "grid.arc_crack", 1f, 0.8f); }
                return "§6Arcing - " + f0(tap() * 2.0) + " MW";
            }
            case "arcoff": arcOff("by " + who(p)); return "§7Arc off";
            case "temp": if (!steel()) return "§eNo liquid steel"; measT = h().getDouble("t") + world.rand.nextGaussian() * 2; note("TEMP " + f0(measT) + " °C"); return "§aTemperature " + f0(measT) + " °C (liquidus " + f0(Heat.liquidus(h())) + ")";
            case "sample": if (!steel()) return "§eNo liquid steel"; if (smpTimer > 0) return "§eSample at the lab..."; smpTimer = 12; return "§aSample taken - lab result in 12 s";
            case "addmn": return add("FEMN", TileLadleFurnace::isFeMn, KG[0], "FeMn", p);
            case "addsi": return add("FESI", TileLadleFurnace::isFeSi, KG[1], "FeSi", p);
            case "addc": return add("COKE", TileLadleFurnace::isCoke, KG[2], "Coke recarburiser", p);
            case "addal": return add("AL", TileLadleFurnace::isAl, KG[3], "Al wire", p);
            case "addlime": return add("LIME", s -> TileBof.isLime(s), KG[4], "Lime", p);
            case "electrode": if (takeOne(bunker, TileLadleFurnace::isElectrode).isEmpty()) return "§eNo Graphite Electrode in the bunkers"; electrode = Math.min(100, electrode + 40); note("electrode column extended (" + who(p) + ")"); return "§aElectrode added - " + f0(electrode) + " %";
            case "release": {
                if (!steel()) return "§eNo liquid steel";
                NBTTagCompound h = h();
                List<String> off = Heat.offSpec(h, aim());
                if (sample == null) return "§cTake a SAMPLE first";
                if (measT < 0) return "§cTake a TEMP first";
                double sh = superheat();
                if (!off.isEmpty() && !eng()) return "§cOut of spec: " + String.join(", ", off) + " (ENGINEER key releases it OFF-GRADE)";
                if (sh < 35 || sh > 75) return "§cSuperheat " + f0(sh) + " °C - release window 35-75";
                released = true; offgrade = !off.isEmpty();
                h.setBoolean("released", true); h.setString("grade", offgrade ? "OFFGRADE" : aim().id);
                event("RELEASED TO CASTER " + h.getString("heat") + " " + h.getString("grade") + " " + f0(h.getDouble("t")) + " °C (" + who(p) + ")");
                PackSounds.play(world, pos, "station.chime_two_tone", 1f, 1f);
                return "§aReleased " + h.getString("grade");
            }
            case "deskull": if (l().isEmpty() || !Heat.frozen(l())) return "§7No skull"; deskullT = 20; return "§aDeskulling - 20 s";
            case "reline": {
                if (l().isEmpty() || Heat.full(l()) || Heat.temp(l()) > 400) return "§eReline an empty, cool ladle (< 400 °C)";
                if (count(bunker, TileBof::isBrick) < 16) return "§eNeeds 16 brick blocks in the bunkers";
                for (int i = 0; i < 16; i++) takeOne(bunker, TileBof::isBrick);
                relineT = 30; return "§aLadle relining - 30 s";
            }
            case "preheat": if (l().isEmpty() || Heat.full(l())) return "§eAn empty ladle on the car"; preheat = 60; note("LADLE PREHEAT burner on"); return "§aPreheat burner on";
            default:
                if (id.startsWith("grade")) { ctl.set("s_grade", Integer.parseInt(id.substring(5))); return "§eAim " + aim().name; }
                return null;
        }
    }

    // ---- the screen ------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Ladle Furnace " + tag(), (l().isEmpty() ? "NO LADLE" : h().getString("heat")) + " aim " + aim().id + (released ? " §aRELEASED" : ""), page, "PROCESS", "TRENDS", "CHEMISTRY", "LADLE", "LOG");
        Heat.Grade g = aim();
        switch (page) {
            case 1 -> {
                double tl = steel() ? Heat.liquidus(h()) : g.liquidus();
                s.pen("STEEL °C", 0xFF6040, 1500, 1700, tl + 55, tT.get()).pen("ARC MW", 0xFFE040, 0, 20, Double.NaN, tMw.get()).pen("S ppm/10", 0xC0C0FF, 0, 40, g.sMax * 1000, tS.get())
                        .pen("ARGON %", 0x50C0FF, 0, 100, Double.NaN, tAr.get()).span("last 4 min (x" + f0(dt()) + ")");
                s.line(String.format(Locale.ROOT, "§7Release window: §f%.0f - %.0f °C§7 (liquidus %.0f + 35..75)", tl + 35, tl + 75, tl));
                s.button("arcon", "ARC ON", Pg.AMBER).button("arcoff", "ARC OFF", Pg.GREY).button("temp", "TEMP", Pg.BLUE).button("sample", "SAMPLE", Pg.BLUE);
            }
            case 2 -> chemistry(s, g);
            case 3 -> {
                s.line("§7Ladle: §f" + Heat.brief(l()));
                if (!l().isEmpty()) {
                    NBTTagCompound h = h();
                    s.line(String.format(Locale.ROOT, "§7Lining §f%d heats§7 left · shell temperature §f%.0f °C§7 · slag CaO §f%.0f kg§7 · carried-over slag §f%.0f kg", h.getInteger("life"), h.getDouble("t"), h.getDouble("lime"), h.getDouble("slag")));
                    s.bar("LINING", h.getInteger("life"), 60, h.getInteger("life") <= 3 ? Pg.RED : Pg.GREEN, h.getInteger("life") + " heats");
                    s.bar("FILL", Heat.units(l()), Heat.CAP_UNITS, Pg.AMBER, f1(tonnes()) + " t");
                }
                s.bar("ELECTRODES", electrode, 100, electrode < 20 ? Pg.RED : Pg.GREY, f0(electrode) + " %");
                s.button("preheat", "PREHEAT", Pg.AMBER).button("deskull", "DESKULL", Pg.RED).button("reline", "RELINE", Pg.GREY).button("electrode", "ADD ELECTRODE", Pg.GREY).button("bunk", "BUNKERS", Pg.BLUE).button("bin", "SCRAP BIN", Pg.GREY);
            }
            case 4 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> mimic(s);
        }
        return s.build();
    }

    void chemistry(Pg s, Heat.Grade g) {
        s.line("§f§lAIM " + g.name + " §7(" + g.use + ")   §7lab sample: " + (sample == null ? "§8none" : "§f" + sample.getString("heat")));
        String[][] rows = {{"C", "cMin", "cMax"}, {"Mn", "mnMin", "mnMax"}, {"Si", "siMin", "siMax"}, {"Al", "alMin", "alMax"}};
        double[][] win = {{g.cMin, g.cMax}, {g.mnMin, g.mnMax}, {g.siMin, g.siMax}, {g.alMin, g.alMax}};
        for (int i = 0; i < rows.length; i++) {
            double v = sample == null ? Double.NaN : sample.getDouble(rows[i][0]);
            String st = Double.isNaN(v) ? "§8?" : v < win[i][0] ? "§eLOW" : v > win[i][1] ? "§cHIGH" : "§aOK";
            s.line(String.format(Locale.ROOT, "§7%-3s §f%6s §7window %.3f - %.3f  %s", rows[i][0], Double.isNaN(v) ? "-" : String.format(Locale.ROOT, "%.3f", v), win[i][0], win[i][1], st));
        }
        if (sample != null) {
            s.line(String.format(Locale.ROOT, "§7S   §f%.4f §7max %.3f %s   §7P §f%.4f §7max %.3f %s   §7O §f%.0f ppm  §7N §f%.0f ppm", sample.getDouble("S"), g.sMax, sample.getDouble("S") > g.sMax ? "§cHIGH" : "§aOK",
                    sample.getDouble("P"), g.pMax, sample.getDouble("P") > g.pMax ? "§cHIGH" : "§aOK", sample.getDouble("O"), sample.getDouble("N")));
            double t = Math.max(1, tonnes());
            int mn = (int) Math.ceil(Math.max(0, g.mnAim() - sample.getDouble("Mn")) * t * 10 / 0.8 / 0.92 / KG[0]);
            int si = (int) Math.ceil(Math.max(0, g.siAim() - sample.getDouble("Si")) * t * 10 / 0.75 / 0.85 / KG[1]);
            int c = (int) Math.ceil(Math.max(0, g.cAim() - sample.getDouble("C")) * t * 10 / 0.88 / 0.85 / KG[2]);
            double alNeed = sample.getDouble("O") * 1e-6 * t * 1000 / 0.89 + Math.max(0, g.alAim() - sample.getDouble("Al")) * t * 10 / 0.85;
            int al = g.alMax < 0.01 ? 0 : (int) Math.ceil(alNeed / KG[3]);
            s.line(String.format(Locale.ROOT, "§bTRIM ADVICE: §f%d FeMn  %d FeSi  %d coke  %d Al wire%s", mn, si, c, al, g.alMax < 0.01 ? " §7(Si-killed grade: no Al)" : ""));
        }
        s.line(String.format(Locale.ROOT, "§7Undissolved: §fFeMn %.0f  FeSi %.0f  C %.0f  Al %.0f  lime %.0f kg §7(argon %s)", pend.getDouble("FEMN"), pend.getDouble("FESI"), pend.getDouble("COKE"), pend.getDouble("AL"), pend.getDouble("LIME"), ARGON[argon()]));
        for (int i = 0; i <= Heat.GRADES.length; i++) s.button("grade" + i, i == 0 ? "LADLE AIM" : Heat.GRADES[i - 1].id, Math.floorMod(ctl.get("s_grade"), Heat.GRADES.length + 1) == i ? Pg.GREEN : Pg.GREY);
        s.button("addmn", "+FeMn", Pg.BLUE).button("addsi", "+FeSi", Pg.BLUE).button("addc", "+C", Pg.BLUE).button("addal", "+Al", Pg.BLUE).button("addlime", "+LIME", Pg.BLUE).button("release", "RELEASE", Pg.GREEN);
    }

    void mimic(Pg s) {
        boolean st = steel();
        NBTTagCompound h = l().isEmpty() ? new NBTTagCompound() : h();
        s.box(2, 2, 18, 8, vcb ? 0x1F8A3A : 0x505860, vcb ? "13.8KV VCB CLOSED" : "13.8KV VCB OPEN", "");
        s.box(2, 13, 18, 8, arc ? 0xC08010 : 0x404850, "XFMR TAP " + tap() + " " + f1(mw) + "MW", "");
        s.box(36, 2, 28, 6, roof >= 1 ? 0x2050B0 : 0x404850, "ROOF " + (roof >= 1 ? "DOWN" : roof <= 0 ? "UP" : "MOVING"), "");
        s.box(40, 10, 20, 6, arc ? 0xFFC040 : elec > 0.9 ? 0x806020 : 0x404850, "ELECTRODES " + f0(elec * 100) + "%", "");
        s.box(36, 18, 28, 20, l().isEmpty() ? 0x303840 : Heat.frozen(l()) ? 0x606060 : st ? (released ? 0x1F8A3A : 0xC06010) : 0x505860,
                l().isEmpty() ? "NO LADLE" : st ? String.format(Locale.ROOT, "%.0fT %.0fC SH%.0f", tonnes(), h.getDouble("t"), superheat()) : Heat.brief(l()), "");
        s.box(70, 2, 26, 22, 0x283040, "BUNKERS", "bunk");
        s.box(70, 28, 26, 8, argon() > 0 ? 0x20A0C0 : 0x404850, "ARGON " + ARGON[argon()], "");
        s.box(36, 41, 28, 7, 0x283040, "TO CASTER (CRANE)", "");
        s.pipe(20, 6, 20, 17, 0xFFE040, vcb);
        s.pipe(20, 17, 40, 13, 0xFFE040, arc);
        s.pipe(70, 12, 64, 26, 0xA0A0A0, false);
        s.pipe(70, 32, 64, 34, 0x50C0FF, argon() > 0 && !l().isEmpty());
        s.pipe(50, 38, 50, 41, 0xFF8A2E, released);
        s.bar("STEEL", st ? h.getDouble("t") : 0, 1700, superheat() < 25 ? Pg.BLUE : superheat() > 110 ? Pg.RED : Pg.AMBER, st ? f0(h.getDouble("t")) + " °C, superheat " + f0(superheat()) : "-");
        s.bar("ARC", mw, 20, Pg.AMBER, f1(mw) + " MW tap " + tap());
        s.bar("ELECTRODE", electrode, 100, electrode < 20 ? Pg.RED : Pg.GREY, f0(electrode) + " %");
        s.button("vcbclose", "VCB CLOSE", Pg.GREEN).button("vcbopen", "VCB OPEN", Pg.RED).button("arcon", "ARC ON", Pg.AMBER).button("arcoff", "ARC OFF", Pg.GREY).button("temp", "TEMP", Pg.BLUE).button("sample", "SAMPLE", Pg.BLUE).button("release", "RELEASE", Pg.GREEN);
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("grade") || a.equals("bunk") || a.equals("bin") || a.equals("preheat") || a.equals("deskull") || a.equals("reline") || a.equals("electrode") || a.startsWith("add") || a.equals("release")) {
            if (!live()) return "§cThe screen is dark";
            String r = push(a, p); controlsChanged(); return r;
        }
        return super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        saveBase(t);
        t.setDouble("roof", roof); t.setDouble("elec", elec); t.setDouble("electrode", electrode); t.setBoolean("rel", released); t.setBoolean("offg", offgrade);
        t.setTag("pend", pend); if (sample != null) t.setTag("sample", sample); t.setDouble("measT", measT);
    }
    @Override protected void restore(NBTTagCompound t) {
        loadBase(t);
        roof = t.getDouble("roof"); elec = t.getDouble("elec"); electrode = t.hasKey("electrode") ? t.getDouble("electrode") : 100; released = t.getBoolean("rel"); offgrade = t.getBoolean("offg");
        pend = t.getCompoundTag("pend"); sample = t.hasKey("sample") ? t.getCompoundTag("sample") : null; measT = t.hasKey("measT") ? t.getDouble("measT") : -1;
        vcb = false; arc = false;                                     // a reload opens the breaker (fail safe)
    }

    public static List<String> selftest() {
        List<String> bad = new java.util.ArrayList<>();
        // a BOF heat trimmed to R260 rail: recarburise, FeMn, FeSi, no Al
        NBTTagCompound h = new NBTTagCompound();
        h.setInteger("mb", 24 * Heat.MB); h.setDouble("t", 1600); h.setDouble("C", 0.06); h.setDouble("Mn", 0.15); h.setDouble("Si", 0.0); h.setDouble("P", 0.012); h.setDouble("S", 0.02); h.setDouble("O", 400);
        Heat.Grade g = Heat.grade("R260");
        Heat.alloy(h, "FESI", 800);
        Heat.alloy(h, "COKE", 100 * 7);
        Heat.alloy(h, "FEMN", 400 * 3);
        List<String> off = Heat.offSpec(h, g);
        if (!off.isEmpty()) bad.add("rail trim did not reach R260: " + off + " (" + Heat.chem(h) + ")");
        if (h.getDouble("t") > 1600 || h.getDouble("t") < 1500) bad.add("addition cooling unrealistic: " + h.getDouble("t"));
        // heating rate: 10 MW into 99 t at 0.6 efficiency ~ 4.4 °C/min
        double dT = 10 * 1000 * 0.6 * 60 / (99 * 1000 * Heat.CP);
        if (dT < 3 || dT > 6) bad.add("LF heating rate " + dT + " °C/min (real 3-6)");
        // a cold ladle freezes
        NBTTagCompound c = new NBTTagCompound(); c.setInteger("mb", 10 * Heat.MB); c.setDouble("t", 1530); c.setDouble("C", 0.1);
        Heat.cool(c, 3600, false);
        if (!Heat.frozen(c)) bad.add("a standing heat did not freeze");
        if (Heat.classify(h) == null) bad.add("classify found no grade for an in-spec rail heat");
        return bad;
    }
}
