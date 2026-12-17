package com.dogpound.railmap.shop7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.DepotTile;
import com.dogpound.railmap.depot.Stores;
import com.dogpound.railmap.grid.Thermal;
import com.dogpound.railmap.ops6.Alarms6;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.util.Constants;

import java.util.*;

/**
 * Automatic Parts Washer (batch 7 F #77): a heated spray cabinet with a turntable basket, a 400 L bath with heater,
 * detergent dosing, an oil skimmer, a rinse and a hot-air dryer. Parts go in the BASKET (nine slots); the door must be
 * CLOSED; START heats the bath to TEMP, then WASH (TIME at the PRESSURE), RINSE and DRY if they are on, and the clean
 * parts go to the DONE rack stamped with how clean they came out (Washer). The bath is real: water (bucket or the
 * WATER MAIN beside water), detergent (slime balls, 0.5 % each), and the oil it collects from dirty cores - SKIM
 * takes oil off slowly, DRAIN dumps the bath. Settings decide the result and the Remanufacturing Bench's grade.
 */
public class TilePartsWasher extends DepotTile implements PacketOps6.Screen {
    static final double TANK_L = 400;
    static final String[] PHASE = {"IDLE", "HEATING", "WASHING", "RINSING", "DRYING"};
    double waterL = 0, detPct = 0, oil = 0, bathC = 20, airC = 20;
    int phase, t, cycles;
    double lastClean = -1;
    final LinkedList<String> log = new LinkedList<>();

    public TilePartsWasher() {
        super(new String[]{"basket", "done"}, new String[]{"Washer basket (parts to wash)", "Clean parts rack"}, new int[]{9, 9});
    }

    @Override public String wiredName() { return "Automatic parts washer"; }
    @Override protected boolean usesMains() { return true; }
    @Override protected long load() { return phase == 1 || (phase == 0 && heaterOn()) ? 60 : phase == 2 ? 35 : phase == 4 ? 30 : phase == 3 ? 10 : ctl.get("s_skim") == 1 ? 2 : 1; }
    @Override public String gearState() {
        return !powered() ? "NO 12 V" : PHASE[phase] + String.format(Locale.ROOT, " · bath %.0f L %.0f C · detergent %.1f %% · oil %.0f %%", waterL, bathC, detPct, oil * 100) + (!mains.ok() ? " · " + mains.what : "");
    }
    @Override public void gearInfo(Map<String, Object> m) { super.gearInfo(m); m.put("phase", PHASE[phase]); m.put("waterL", Math.round(waterL)); m.put("bathC", Math.round(bathC)); m.put("oilPct", Math.round(oil * 100)); m.put("cycles", cycles); }

    int temp() { return Math.floorMod(ctl.get("s_temp"), 3); }
    int chem() { return Math.floorMod(ctl.get("s_chem"), 3); }
    int time() { return Math.floorMod(ctl.get("s_time"), 3); }
    boolean high() { return ctl.get("s_press") == 1; }
    boolean rinse() { return ctl.get("s_rinse") == 1; }
    boolean dry() { return ctl.get("s_dry") == 1; }
    boolean doorClosed() { return ctl.get("s_door") == 1; }
    boolean heaterOn() { return ctl.get("k_heat") == 1; }
    int washSeconds() { return (int) Math.round(new int[]{10, 20, 40}[time()] * Shop7Config.washTimeScale); }
    boolean partsIn() { for (int i = 0; i < 9; i++) if (!store(0).getStackInSlot(i).isEmpty()) return true; return false; }

    void note(String s) { log.addFirst(DepotClock.hhmm(world) + " " + s); while (log.size() > 24) log.removeLast(); }

    boolean waterBeside() {
        for (EnumFacing f : EnumFacing.values()) if (world.getBlockState(pos.offset(f)).getMaterial() == Material.WATER) return true;
        return false;
    }

    @Override
    protected String mechanical(String id, EntityPlayer who) {
        if (id.equals("m_estop")) {
            ctl.set(id, ctl.get(id) == 1 ? 0 : 1);
            if (ctl.get(id) == 1 && phase > 0) { phase = 0; note("E-STOP - cycle aborted"); Recorder.event(world, "Parts washer: E-STOP during a cycle"); }
            return ctl.get(id) == 1 ? "§cE-STOP - pump, heater and turntable stopped" : "§aE-stop released";
        }
        if (id.equals("s_door") && ctl.get("s_door") == 1 && phase > 0) {        // opening it mid-cycle: the interlock stops it
            phase = 0;
            note("DOOR OPENED - interlock stopped the cycle");
            return null;
        }
        return null;
    }

    @Override
    protected String press(String id, EntityPlayer who) {
        switch (id) {
            case "start" -> { return start(); }
            case "stop" -> { if (phase == 0) return "§7Not running"; phase = 0; note("STOPPED by " + who(who)); return "§6Cycle stopped - the parts stay in the basket"; }
            case "fill" -> { return fill(who); }
            case "drain" -> {
                if (phase > 0) return "§cNot during a cycle";
                if (waterL <= 0) return "§7The bath is empty";
                note(String.format(Locale.ROOT, "DRAINED %.0f L, oil %.0f %%", waterL, oil * 100));
                Recorder.event(world, String.format(Locale.ROOT, "Parts washer: bath drained to the interceptor (%.0f L, %.0f %% oil)", waterL, oil * 100));
                waterL = 0; detPct = 0; oil = 0; bathC = Thermal.ambient(world, pos);
                AlarmManager.get(world).clear("washer:" + pos.toLong() + ":oil");
                PackSounds.play(world, pos, "machine.pump", 0.6f, 0.8f);
                return "§aBath drained - fill with clean water and dose detergent";
            }
            case "ack" -> { AlarmManager.get(world).clear("washer:" + pos.toLong() + ":oil"); AlarmManager.get(world).clear("washer:" + pos.toLong() + ":dmg"); return "§7Alarms acknowledged"; }
            case "screen" -> { PacketOps6.open(who, this, 0); return ""; }
            default -> { return null; }
        }
    }

    String fill(EntityPlayer p) {
        if (p == null) return "§7Water and detergent are put in by hand (or the WATER MAIN)";
        ItemStack h = p.getHeldItemMainhand();
        if (h.getItem() == Items.WATER_BUCKET) {
            if (waterL > TANK_L - 50) return "§eThe bath is full";
            double was = waterL;
            waterL = Math.min(TANK_L, waterL + 50);
            detPct = detPct * was / waterL; oil = oil * was / waterL; bathC = (bathC * was + Thermal.ambient(world, pos) * (waterL - was)) / waterL;
            if (!p.isCreative()) p.setHeldItem(net.minecraft.util.EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            return String.format(Locale.ROOT, "§aBath %.0f / %.0f L", waterL, TANK_L);
        }
        if (h.getItem() == Items.SLIME_BALL) {
            if (waterL < 50) return "§cPut water in first";
            if (detPct >= 5) return "§eDetergent already at 5 % - more only foams";
            if (!p.isCreative()) h.shrink(1);
            detPct = Math.min(5, detPct + 0.5 * 200 / waterL);
            return String.format(Locale.ROOT, "§aDetergent %.1f %%", detPct);
        }
        return "§7Hold a water bucket or slime balls (detergent concentrate)";
    }

    String start() {
        if (phase > 0) return "§7Already running: " + PHASE[phase];
        if (ctl.get("m_estop") == 1) return "§cE-STOP is in";
        if (!doorClosed()) return "§cClose the DOOR - the spray won't start with it open";
        if (!mains.ok()) return "§cNo mains for the heater and pump (" + mains.what + ")";
        if (waterL < 100) return "§cBath too low (" + Math.round(waterL) + " L) - the pump would run dry; fill to 100 L or more";
        if (!partsIn()) return "§7The basket is empty";
        phase = 1; t = 0;
        PackSounds.play(world, pos, "machine.clunk", 0.5f, 1.0f);
        note("START " + Washer.TEMP[temp()] + "C " + Washer.CHEM[chem()] + " " + Washer.TIME[time()] + (high() ? " HIGH" : " LOW") + (rinse() ? " RINSE" : "") + (dry() ? " DRY" : ""));
        return "§aCycle started - heating to " + Washer.TEMP[temp()] + " C";
    }

    void finishCycle() {
        boolean dried = dry();
        double clean = Washer.clean(chem(), temp(), time(), high(), detPct, oil, rinse());
        int moved = 0;
        double dirt = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack s = store(0).getStackInSlot(i);
            if (s.isEmpty()) continue;
            dirt += Washer.dirt(s);
            String n = Washer.apply(s, clean, chem(), temp(), dried);
            if (!n.isEmpty()) {
                note(n);
                Alarms6.trip(world, "washer:" + pos.toLong() + ":dmg", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PARTS WASHER: " + n + " - check the chemistry for the parts", pos);
                Recorder.event(world, "Parts washer: " + n);
            }
            if (Stores.put(store(1), s)) { store(0).setInventorySlotContents(i, ItemStack.EMPTY); moved++; }
        }
        store(0).markDirty();
        oil = Math.min(1, oil + dirt / 100 * 200 / Math.max(50, waterL));
        detPct = Math.max(0, detPct - 0.15 - 0.1 * (high() ? 1 : 0));
        lastClean = clean;
        cycles++;
        phase = 0; t = 0;
        String line = String.format(Locale.ROOT, "DONE %d part stacks %.0f %% clean, bath oil %.0f %%", moved, clean * 100, oil * 100);
        note(line);
        Recorder.event(world, "Parts washer: " + line);
        PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1.0f);
        if (moved == 0 && partsIn()) note("CLEAN RACK FULL - parts left in the basket");
    }

    @Override
    protected void work() {
        if (age % 20 != 0) return;
        double amb = Thermal.ambient(world, pos);
        boolean live = powered() && mains.ok() && ctl.get("m_estop") == 0;
        boolean heat = live && waterL >= 50 && (phase >= 1 && phase <= 2 || (phase == 0 && heaterOn()));
        if (heat) bathC = Math.min(Washer.TEMP[temp()] + 0.5, bathC + 400.0 / Math.max(50, waterL) * 0.6);   // 12 kW into the bath
        else bathC += (amb - bathC) * 0.004;
        airC += ((phase == 4 && live ? 90 : amb) - airC) * 0.2;
        if (ctl.get("s_main") == 1 && waterL < TANK_L && waterBeside()) {
            double was = waterL; waterL = Math.min(TANK_L, waterL + 10);
            detPct = detPct * was / waterL; oil = oil * was / Math.max(1, waterL);
        }
        if (ctl.get("s_skim") == 1 && live && oil > 0) oil = Math.max(0, oil - 0.003);
        if (phase > 0) {
            if (!live) { if (age % 100 == 0) note("HOLD - " + (!powered() ? "no 12 V" : ctl.get("m_estop") == 1 ? "E-STOP" : "no mains")); }
            else {
                t++;
                switch (phase) {
                    case 1 -> { if (bathC >= Washer.TEMP[temp()] - 2) { phase = 2; t = 0; PackSounds.play(world, pos, "machine.pump", 0.6f, high() ? 1.2f : 1.0f); } }
                    case 2 -> {
                        if (t % 4 == 0) PackSounds.play(world, pos, "machine.pump", 0.4f, high() ? 1.2f : 1.0f);
                        if (waterL < 60) { phase = 0; note("PUMP DRY RUN - bath too low, cycle stopped"); Recorder.event(world, "Parts washer: pump ran dry"); }
                        else if (t >= washSeconds()) { phase = rinse() ? 3 : dry() ? 4 : 5; t = 0; }
                    }
                    case 3 -> { if (t == 1) waterL = Math.max(0, waterL - 10); if (t >= 6) { phase = dry() ? 4 : 5; t = 0; } }
                    case 4 -> { if (t >= 8) { phase = 5; t = 0; } }
                    default -> { }
                }
                if (phase == 5) finishCycle();
            }
        }
        String k = "washer:" + pos.toLong();
        Alarms6.set(world, k + ":oil", oil >= 0.6, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "PARTS WASHER BATH CONTAMINATED: %.0f %% oil - skim or drain it", oil * 100), pos);
        Alarms6.set(world, k + ":low", powered() && waterL < 100, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "PARTS WASHER BATH LOW: " + Math.round(waterL) + " L", pos);
        boolean on = powered();
        put("pwr", on); put("mains", mains.ok()); put("run", phase > 0);
        put("lheat", phase == 1); put("lwash", phase == 2); put("lrinse", phase == 3); put("ldry", phase == 4);
        put("heater", heat); put("door", !doorClosed()); put("low", waterL < 100); put("dirty", oil >= 0.6); put("nodet", waterL > 0 && detPct < 0.5);
        put("skim", on && ctl.get("s_skim") == 1 && mains.ok()); put("fillv", ctl.get("s_main") == 1 && waterBeside());
        put("g_bath", (int) Math.round(bathC)); put("g_level", (int) Math.round(waterL / TANK_L * 100)); put("g_oil", (int) Math.round(oil * 100));
        put("g_press", phase == 2 && live ? (high() ? 60 : 25) : 0);
        text("temp", String.format(Locale.ROOT, "%.0f", bathC));
        text("det", String.format(Locale.ROOT, "%.1f", detPct));
        text("cyc", String.valueOf(cycles));
        text("clean", lastClean < 0 ? "--" : String.format(Locale.ROOT, "%.0f", lastClean * 100));
        text("time", phase == 2 ? String.valueOf(Math.max(0, washSeconds() - t)) : String.valueOf(washSeconds()));
        text("line1", ctl.get("m_estop") == 1 ? "E-STOP IN" : !mains.ok() ? "NO MAINS" : phase == 0 ? (!doorClosed() ? "DOOR OPEN - LOAD BASKET" : partsIn() ? "READY - PRESS START" : "BASKET EMPTY")
                : PHASE[phase] + (phase == 1 ? String.format(Locale.ROOT, " %.0f/%dC", bathC, Washer.TEMP[temp()]) : ""));
        text("line2", Washer.TEMP[temp()] + "C " + Washer.CHEM[chem()] + " " + Washer.TIME[time()] + (high() ? " HI" : " LO") + (rinse() ? " R" : "") + (dry() ? " D" : ""));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Automatic Parts Washer " + pos.getX() + "," + pos.getZ(), !powered() ? "§cNO 12 V" : !mains.ok() ? "§cNO MAINS" : "§a" + PHASE[phase], page, "BATH", "PROGRAM", "LOG");
        switch (page) {
            case 1 -> {
                double pred = Washer.clean(chem(), temp(), time(), high(), detPct, oil, rinse());
                s.line(String.format(Locale.ROOT, "§7This program would clean to §f%.0f %%§7 with the bath as it is", pred * 100));
                s.line("§7Cores washed over 60 % clean inspect up to §f+" + String.format(Locale.ROOT, "%.0f", Math.max(0, (pred - 0.6) * 10)) + " %§7, measured ±" + Math.round(50 * pred) + " % tighter");
                s.line("§7Electronics: §fNEUTRAL§7 only, and DRY. Caustic etches light alloy. Undried steel flash-rusts");
                for (int k = 0; k < 3; k++) s.button("t" + k, Washer.TEMP[k] + " C", k == temp() ? Scr.RED : Scr.GREY);
                s.button("press", high() ? "PRESS HIGH" : "PRESS LOW", high() ? Scr.BLUE : Scr.GREY);
                for (int k = 0; k < 3; k++) s.button("c" + k, Washer.CHEM[k], k == chem() ? Scr.BLUE : Scr.GREY);
                s.button("rinse", rinse() ? "RINSE ON" : "RINSE OFF", rinse() ? Scr.GREEN : Scr.GREY);
                for (int k = 0; k < 3; k++) s.button("m" + k, Washer.TIME[k], k == time() ? Scr.BLUE : Scr.GREY);
                s.button("dry", dry() ? "DRY ON" : "DRY OFF", dry() ? Scr.GREEN : Scr.GREY);
            }
            case 2 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no cycles yet)"); }
            default -> {
                s.bar("BATH LEVEL", waterL, TANK_L, waterL < 100 ? Scr.RED : Scr.BLUE, String.format(Locale.ROOT, "%.0f / %.0f L", waterL, TANK_L));
                s.bar("BATH TEMP", bathC, 90, Scr.AMBER, String.format(Locale.ROOT, "%.1f C (set %d)", bathC, Washer.TEMP[temp()]));
                s.bar("DETERGENT", detPct, 5, detPct < 0.5 ? Scr.RED : Scr.GREEN, String.format(Locale.ROOT, "%.1f %%", detPct));
                s.bar("OIL IN BATH", oil * 100, 100, oil >= 0.6 ? Scr.RED : oil > 0.3 ? Scr.AMBER : Scr.GREEN, String.format(Locale.ROOT, "%.0f %%", oil * 100));
                s.line("§7Phase: §f" + PHASE[phase] + (phase == 2 ? "  " + Math.max(0, washSeconds() - t) + " s left" : "") + "  §7Door: " + (doorClosed() ? "§fclosed" : "§eOPEN"));
                s.line("§7Cycles: §f" + cycles + "  §7last result: §f" + (lastClean < 0 ? "-" : Math.round(lastClean * 100) + " % clean") + "  §7supply §f" + mains.what);
                s.button("start", "START", Scr.GREEN).button("stop", "STOP", Scr.AMBER).button("drain", "DRAIN", Scr.RED).button("skim", ctl.get("s_skim") == 1 ? "SKIM ON" : "SKIM OFF", ctl.get("s_skim") == 1 ? Scr.GREEN : Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        boolean lockedNow = phase > 0 && !a.equals("start") && !a.equals("stop") && !a.equals("skim") && !a.equals("drain");
        if (lockedNow) return "§7The program is locked while a cycle runs";
        switch (a) {
            case "press" -> { ctl.set("s_press", high() ? 0 : 1); controlsChanged(); return "§7Spray " + (high() ? "HIGH 6 bar" : "LOW 2.5 bar"); }
            case "rinse" -> { ctl.set("s_rinse", rinse() ? 0 : 1); controlsChanged(); return "§7Rinse " + (rinse() ? "ON" : "OFF"); }
            case "dry" -> { ctl.set("s_dry", dry() ? 0 : 1); controlsChanged(); return "§7Dry " + (dry() ? "ON" : "OFF"); }
            case "skim" -> { ctl.set("s_skim", ctl.get("s_skim") == 1 ? 0 : 1); controlsChanged(); return "§7Skimmer " + (ctl.get("s_skim") == 1 ? "ON" : "OFF"); }
            default -> { }
        }
        if (a.length() == 2 && Character.isDigit(a.charAt(1))) {
            int k = a.charAt(1) - '0';
            switch (a.charAt(0)) {
                case 't' -> { ctl.set("s_temp", k); controlsChanged(); return "§7Temperature " + Washer.TEMP[temp()] + " C"; }
                case 'c' -> { ctl.set("s_chem", k); controlsChanged(); return "§7Chemistry " + Washer.CHEM[chem()]; }
                case 'm' -> { ctl.set("s_time", k); controlsChanged(); return "§7Time " + Washer.TIME[time()]; }
                default -> { }
            }
        }
        return com.dogpound.railmap.controls.IControlled.operate(this, a, p);
    }

    @Override
    protected void saveExtra(NBTTagCompound tag) {
        tag.setDouble("water", waterL); tag.setDouble("det", detPct); tag.setDouble("oil", oil); tag.setDouble("bath", bathC);
        tag.setInteger("phase", phase); tag.setInteger("t", t); tag.setInteger("cycles", cycles); tag.setDouble("last", lastClean);
        NBTTagList l = new NBTTagList();
        for (String s : log) l.appendTag(new NBTTagString(s));
        tag.setTag("log", l);
    }

    @Override
    protected void loadExtra(NBTTagCompound tag) {
        waterL = tag.getDouble("water"); detPct = tag.getDouble("det"); oil = tag.getDouble("oil"); bathC = tag.hasKey("bath") ? tag.getDouble("bath") : 20;
        phase = tag.getInteger("phase"); t = tag.getInteger("t"); cycles = tag.getInteger("cycles"); lastClean = tag.hasKey("last") ? tag.getDouble("last") : -1;
        log.clear();
        NBTTagList l = tag.getTagList("log", Constants.NBT.TAG_STRING);
        for (int i = 0; i < l.tagCount(); i++) log.add(l.getStringTagAt(i));
    }
}
