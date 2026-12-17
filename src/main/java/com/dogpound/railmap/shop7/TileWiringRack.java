package com.dogpound.railmap.shop7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.DepotTile;
import com.dogpound.railmap.depot.Diagnostics;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.depot.Stores;
import com.dogpound.railmap.ops6.Alarms6;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraftforge.common.util.Constants;

import java.util.*;

/**
 * Train Wiring Test Rack (batch 7 F #76): a 19-inch rack with a card bay (nine edge-connector slots for Control
 * Electronics Cards and Signal LED Modules - new spares, remanufactured ones or used cores), a test set and a
 * quarantine bin. Pick SLOT and TEST, then RUN:
 * <ul>
 *   <li>CONTINUITY - 24 circuits through the card's harness: open circuits and high-resistance joints;</li>
 *   <li>INSULATION - a megger at 250 / 500 / 1000 V (HV key on): insulation resistance, pass at 20 MOhm or more.
 *       Electronics are tested at 250 V; 1000 V on a card damages it (config);</li>
 *   <li>I/O - all 16 inputs / outputs driven and read back;</li>
 *   <li>COMMS - the train bus frame error rate (BUS must match the card: control cards MVB, signal modules CAN);</li>
 *   <li>AUTO - all four in turn.</li>
 * </ul>
 * The results follow the card's real condition (a core's %, a remanufactured grade, damage) and are stamped on it.
 * QUARANTINE moves the slot's card to the bin; a failed spare becomes a core for the Remanufacturing Bench. The
 * CHARGER bay recharges Vibration Analyzers.
 */
public class TileWiringRack extends DepotTile implements PacketOps6.Screen {
    static final String[] TEST = {"CONTINUITY", "INSULATION", "I/O", "COMMS", "AUTO"};
    static final int[] MEGGER_V = {250, 500, 1000};
    static final String[] BUS = {"MVB", "CAN", "RS485"};
    int phase, step, t, slot = -1;            // phase 0 idle, 1 running; step = test running
    boolean pass = true, damaged;
    String resultLine = "";
    double ohm, mohm, err;
    int opens, ioBad, hiR;
    final List<String> details = new ArrayList<>();
    final LinkedList<String> log = new LinkedList<>();
    int tested, failed;

    public TileWiringRack() {
        super(new String[]{"bay", "quar", "charger"}, new String[]{"Card bay (control cards, signal modules)", "Quarantine bin (failed cards)", "Charger bay (vibration analyzers)"}, new int[]{9, 9, 4});
    }

    @Override public String wiredName() { return "Train wiring test rack"; }
    @Override protected boolean usesMains() { return true; }
    @Override protected long load() { return (phase == 1 ? 3 : 1) + charging(); }
    @Override public String gearState() { return !powered() ? "NO 12 V" : (phase == 1 ? "testing slot " + (slot + 1) + " " + TEST[step] : "idle") + " · " + tested + " tested, " + failed + " failed" + (!mains.ok() ? " · " + mains.what : ""); }
    @Override public void gearInfo(Map<String, Object> m) { super.gearInfo(m); m.put("tested", tested); m.put("failed", failed); m.put("running", phase == 1); }

    int selSlot() { return Math.floorMod(ctl.get("s_slot"), 9); }
    int selTest() { return Math.floorMod(ctl.get("s_test"), 5); }
    int megger() { return MEGGER_V[Math.floorMod(ctl.get("s_megger"), 3)]; }
    int bus() { return Math.floorMod(ctl.get("s_bus"), 3); }

    static boolean testable(ItemStack s) {
        if (s.isEmpty() || !(s.getItem() instanceof ItemSpare)) return false;
        ItemSpare.Spare p = ItemSpare.of(s);
        return p == ItemSpare.Spare.CONTROL_CARD || p == ItemSpare.Spare.SIGNAL_MODULE;
    }

    /** the card's real condition %: a core's, a reman grade's, a damaged one's, else new */
    public static float cond(ItemStack s) {
        if (!s.hasTagCompound()) return 100;
        NBTTagCompound t = s.getTagCompound();
        float c = t.hasKey("core") ? t.getFloat("core") : t.getBoolean("wdmg") ? 35 : t.hasKey("grade") ? (t.getString("grade").equals("A") ? 92 : 74) : t.hasKey("wcond") ? t.getFloat("wcond") : 100;
        return c;
    }

    /** insulation resistance of a card in this condition, MOhm (new about 2000, pass at 20) */
    static double irMohm(float cond) { return 2000 * Math.exp(-(100 - cond) / 14.0); }

    static long seed(ItemStack s, java.util.Random r) {
        if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound());
        if (!s.getTagCompound().hasKey("wseed")) s.getTagCompound().setLong("wseed", r.nextLong());
        return s.getTagCompound().getLong("wseed");
    }

    int charging() {
        int n = 0;
        IInventory c = store(2);
        for (int i = 0; i < c.getSizeInventory(); i++) if (c.getStackInSlot(i).getItem() instanceof ItemVibAnalyzer && ItemVibAnalyzer.battery(c.getStackInSlot(i)) < 100) n++;
        return n;
    }

    void note(String s) { log.addFirst(DepotClock.hhmm(world) + " " + s); while (log.size() > 24) log.removeLast(); }

    @Override
    protected String mechanical(String id, EntityPlayer who) {
        if (id.equals("m_estop")) {
            ctl.set(id, ctl.get(id) == 1 ? 0 : 1);
            if (ctl.get(id) == 1 && phase == 1) { phase = 0; note("E-STOP during " + TEST[step]); }
            return ctl.get(id) == 1 ? "§cE-STOP - test set isolated, HV discharged" : "§aE-stop released";
        }
        if (id.equals("k_hv") && phase == 1 && step == 1 && ctl.get("k_hv") == 1) { phase = 0; note("HV key off - insulation test aborted"); return null; }
        return null;
    }

    @Override
    protected String press(String id, EntityPlayer who) {
        switch (id) {
            case "run" -> { return run(); }
            case "stop" -> { if (phase == 0) return "§7Nothing running"; phase = 0; note("STOPPED"); return "§6Test stopped"; }
            case "quar" -> { return quarantine(); }
            case "print" -> { return print(who); }
            case "ack" -> { AlarmManager.get(world).clear("wtest:" + pos.toLong()); return "§7Alarm acknowledged"; }
            case "screen" -> { PacketOps6.open(who, this, 0); return ""; }
            default -> { return null; }
        }
    }

    String run() {
        if (phase == 1) return "§7A test is running";
        if (ctl.get("m_estop") == 1) return "§cE-STOP is in";
        if (!mains.ok()) return "§cNo mains for the test set (" + mains.what + ")";
        int s = selSlot();
        ItemStack c = store(0).getStackInSlot(s);
        if (c.isEmpty()) return "§cSlot " + (s + 1) + " is empty - put a card in the CARD BAY";
        if (!testable(c)) return "§c" + c.getDisplayName() + " is not a wiring item (control cards and signal modules)";
        int test = selTest();
        if ((test == 1 || test == 4) && ctl.get("k_hv") == 0) return "§cInsulation test needs the HV key ON";
        slot = s; step = test == 4 ? 0 : test; t = 0; phase = 1; pass = true; damaged = false;
        details.clear(); opens = 0; ioBad = 0; hiR = 0; ohm = 0; mohm = 0; err = 0;
        PackSounds.play(world, pos, "machine.clunk", 0.4f, 1.6f);
        return "§aTesting slot " + (s + 1) + ": " + TEST[test];
    }

    /** one test on the card in the slot; returns false if it failed */
    boolean doTest(int k) {
        ItemStack c = store(0).getStackInSlot(slot);
        if (!testable(c)) { details.add("CARD REMOVED"); return false; }
        float cond = cond(c);
        Random r = new Random(seed(c, world.rand) + k * 7919L);
        ItemSpare.Spare sp = ItemSpare.of(c);
        switch (k) {
            case 0 -> {
                opens = cond < 30 ? 1 + (int) ((30 - cond) / 10) : cond < 50 && r.nextInt(3) == 0 ? 1 : 0;
                hiR = cond < 55 ? 1 + r.nextInt(2) : 0;
                ohm = 0.05 + (100 - cond) * 0.004 + (hiR > 0 ? 1.2 + r.nextDouble() * 2 : 0);
                for (int i = 0; i < opens; i++) details.add("OPEN CIRCUIT: pin " + (1 + r.nextInt(48)) + " - " + (1 + r.nextInt(48)));
                for (int i = 0; i < hiR; i++) details.add(String.format(Locale.ROOT, "HIGH RESISTANCE JOINT: circuit %d %.1f ohm", 1 + r.nextInt(24), 1.2 + r.nextDouble() * 2));
                details.add(String.format(Locale.ROOT, "Continuity: 24 circuits, worst %.2f ohm, %d open", ohm, opens));
                return opens == 0 && hiR == 0;
            }
            case 1 -> {
                int v = megger();
                boolean wet = c.hasTagCompound() && c.getTagCompound().getBoolean("wet");     // straight out of the parts washer, not dried (#77)
                mohm = irMohm(wet ? Math.max(0, cond - 45) : cond) * (0.85 + r.nextDouble() * 0.3);
                if (wet) details.add("Moisture on the card - dry it (washer DRY ON) and retest");
                if (v == 1000) {
                    details.add("WARNING: 1000 V applied to electronics");
                    if (Shop7Config.meggerDamagesCards) {
                        damaged = true;
                        if (!c.hasTagCompound()) c.setTagCompound(new NBTTagCompound());
                        if (c.getTagCompound().hasKey("core")) c.getTagCompound().setFloat("core", Math.min(c.getTagCompound().getFloat("core"), 30));
                        else c.getTagCompound().setBoolean("wdmg", true);
                        store(0).markDirty();
                        mohm = Math.min(mohm, 0.4 + r.nextDouble());
                        details.add("BREAKDOWN: input protection punctured - card damaged");
                        Alarms6.trip(world, "wtest:" + pos.toLong(), AlarmManager.Cat.WIRED, AlarmManager.Sev.MINOR, "WIRING TEST RACK: " + sp.label + " damaged by a 1000 V insulation test - use 250 V on electronics", pos);
                        Recorder.event(world, "Wiring test rack: " + sp.label + " damaged by a 1000 V megger test");
                    }
                } else if (v == 500) mohm *= 0.9;
                details.add(String.format(Locale.ROOT, "Insulation at %d V: %s (pass >= 20 MOhm)", v, mohm >= 999 ? ">999 MOhm" : String.format(Locale.ROOT, "%.1f MOhm", mohm)));
                return mohm >= 20;
            }
            case 2 -> {
                ioBad = cond < 60 ? (int) Math.round((60 - cond) / 8) : 0;
                Set<Integer> bad = new TreeSet<>();
                while (bad.size() < Math.min(16, ioBad)) bad.add(r.nextInt(16));
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < 16; i++) b.append(bad.contains(i) ? 'X' : '.');
                details.add("I/O map 1..16: " + b + "  (" + (16 - bad.size()) + "/16 ok)");
                for (int i : bad) details.add((i < 8 ? "INPUT " + (i + 1) : "OUTPUT " + (i - 7)) + " - no readback");
                return bad.isEmpty();
            }
            default -> {
                int want = sp == ItemSpare.Spare.CONTROL_CARD ? 0 : 1;
                if (bus() != want) { err = 100; details.add("COMMS: no response on " + BUS[bus()] + " - this card talks " + BUS[want] + " (set BUS)"); return false; }
                err = cond > 70 ? 0.01 : (70 - cond) * 0.3 + r.nextDouble() * 0.2;
                details.add(String.format(Locale.ROOT, "COMMS %s: %.2f %% frame errors (pass < 1 %%)", BUS[want], err));
                return err < 1;
            }
        }
    }

    void finish() {
        ItemStack c = store(0).getStackInSlot(slot);
        phase = 0;
        tested++;
        if (!pass) failed++;
        String name = c.isEmpty() ? "card" : c.getDisplayName();
        resultLine = (pass ? "PASS " : "FAIL ") + name;
        if (!c.isEmpty()) {
            if (!c.hasTagCompound()) c.setTagCompound(new NBTTagCompound());
            c.getTagCompound().setString("wtest", (pass ? "PASS " : "FAIL ") + TEST[selTest()] + " D" + DepotClock.day(world));
            store(0).markDirty();
        }
        note("SLOT " + (slot + 1) + " " + resultLine);
        Recorder.event(world, "Wiring test rack: " + name + " " + TEST[selTest()] + (pass ? " PASS" : " FAIL"));
        if (!pass && !damaged) Alarms6.trip(world, "wtest:" + pos.toLong(), AlarmManager.Cat.WIRED, AlarmManager.Sev.INFO, "WIRING TEST FAIL: " + name + " slot " + (slot + 1) + " - quarantine it", pos);
        PackSounds.play(world, pos, pass ? "ui.beep_ok" : "ui.beep_error", 0.6f, 1.0f);
    }

    String quarantine() {
        int s = selSlot();
        ItemStack c = store(0).getStackInSlot(s);
        if (c.isEmpty()) return "§7Slot " + (s + 1) + " is empty";
        if (phase == 1 && slot == s) return "§cStop the test first";
        ItemStack out = c;
        boolean failedTag = c.hasTagCompound() && c.getTagCompound().getString("wtest").startsWith("FAIL");
        if (failedTag && testable(c) && !ItemSpare.isCore(c)) {                // a failed spare is a core for remanufacture now
            out = ItemSpare.core(ItemSpare.of(c), cond(c) * 0.8f, "failed wiring test");
            out.setCount(c.getCount());
        }
        if (!Stores.put(store(1), out)) return "§cThe quarantine bin is full";
        store(0).setInventorySlotContents(s, ItemStack.EMPTY);
        note("QUARANTINED slot " + (s + 1));
        Recorder.event(world, "Wiring test rack: " + out.getDisplayName() + " quarantined");
        PackSounds.play(world, pos, "ui.drawer_open", 0.6f, 1.0f);
        return "§6Slot " + (s + 1) + " -> quarantine bin" + (out != c ? " (now a core for the Remanufacturing Bench)" : "");
    }

    String print(EntityPlayer who) {
        List<String> l = new ArrayList<>();
        l.add("WIRING TEST REPORT");
        l.add(DepotClock.stamp(world) + " rack " + pos.getX() + "," + pos.getZ());
        l.add(tested + " tests, " + failed + " failed");
        l.add("-- LAST: " + resultLine);
        l.addAll(details);
        l.add("-- CARD BAY --");
        for (int i = 0; i < 9; i++) {
            ItemStack c = store(0).getStackInSlot(i);
            if (c.isEmpty()) continue;
            l.add((i + 1) + ": " + c.getDisplayName() + (c.hasTagCompound() && c.getTagCompound().hasKey("wtest") ? " " + c.getTagCompound().getString("wtest") : " untested"));
        }
        l.add("-- LOG --");
        l.addAll(log);
        ItemStack b = Diagnostics.book("Wiring test " + DepotClock.stamp(world), "Wiring rack", l);
        world.spawnEntity(new EntityItem(world, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, b));
        return "§7Report printed";
    }

    @Override
    protected void work() {
        if (age % 10 != 0) return;
        if (phase == 1) {
            if (!powered() || !mains.ok() || ctl.get("m_estop") == 1) { phase = 0; note("ABORTED - supply lost"); }
            else {
                t += 10;
                int dur = step == 1 ? 80 : 50;
                if (t % 20 == 0 && step == 1) PackSounds.play(world, pos, "ui.beep_ok", 0.15f, 0.6f);
                if (t >= dur) {
                    boolean ok = doTest(step);
                    pass &= ok;
                    t = 0;
                    if (selTest() == 4 && step < 3 && !damaged) {
                        step++;
                        if (step == 1 && ctl.get("k_hv") == 0) { details.add("INSULATION skipped: HV key off"); pass = false; step = 2; }
                    } else finish();
                }
            }
        }
        if (age % 20 != 0) return;
        if (powered() && mains.ok()) {                                      // the charger bay
            IInventory c = store(2);
            for (int i = 0; i < c.getSizeInventory(); i++) {
                ItemStack s = c.getStackInSlot(i);
                if (s.getItem() instanceof ItemVibAnalyzer && ItemVibAnalyzer.battery(s) < 100) { ItemVibAnalyzer.setBattery(s, ItemVibAnalyzer.battery(s) + 2); c.markDirty(); }
            }
        }
        boolean on = powered();
        int s = selSlot();
        ItemStack card = store(0).getStackInSlot(s);
        put("pwr", on); put("mains", mains.ok()); put("run", phase == 1); put("hv", phase == 1 && step == 1);
        put("pass", phase == 0 && tested > 0 && pass && !resultLine.isEmpty()); put("fail", phase == 0 && !pass);
        put("card", !card.isEmpty()); put("cardok", testable(card)); put("chg", on && mains.ok() && charging() > 0); put("dmg", damaged);
        put("hvkey", ctl.get("k_hv") == 1);
        put("g_mohm", mohm <= 0 ? 0 : (int) Math.round(Math.min(100, Math.log10(Math.max(1, mohm)) / 3 * 100)));
        put("g_volt", phase == 1 && step == 1 ? megger() / 10 : 0);
        for (int i = 0; i < 9; i++) {
            ItemStack c = store(0).getStackInSlot(i);
            String tag = c.hasTagCompound() ? c.getTagCompound().getString("wtest") : "";
            put("sl" + (i + 1), c.isEmpty() ? 0 : tag.startsWith("PASS") ? 2 : tag.startsWith("FAIL") ? 1 : 3);   // annunciator tile: steady pass, fast fail, slow untested
        }
        text("ohm", ohm > 0 ? String.format(Locale.ROOT, "%.2f", ohm) : "--");
        text("mohm", mohm <= 0 ? "--" : mohm >= 999 ? ">999" : String.format(Locale.ROOT, "%.1f", mohm));
        text("io", ioBad > 0 || tested > 0 ? (16 - ioBad) + "/16" : "--");
        text("err", err > 0 ? String.format(Locale.ROOT, "%.2f", Math.min(100, err)) : "--");
        text("volt", String.valueOf(megger()));
        int best = -1;
        for (int i = 0; i < store(2).getSizeInventory(); i++) if (store(2).getStackInSlot(i).getItem() instanceof ItemVibAnalyzer) { best = Math.round(ItemVibAnalyzer.battery(store(2).getStackInSlot(i))); break; }
        text("batt", best < 0 ? "--" : String.valueOf(best));
        text("line1", ctl.get("m_estop") == 1 ? "E-STOP IN" : !mains.ok() ? "NO MAINS" : phase == 1 ? "SLOT " + (slot + 1) + " " + TEST[step] + " " + Math.min(99, t * 100 / (step == 1 ? 80 : 50)) + "%" : resultLine.isEmpty() ? "READY - SLOT + TEST + RUN" : resultLine.toUpperCase(Locale.ROOT));
        text("line2", "SLOT " + (s + 1) + " " + (card.isEmpty() ? "EMPTY" : cut(card.getDisplayName().toUpperCase(Locale.ROOT), 20)) + "  " + TEST[selTest()] + " " + BUS[bus()] + " " + megger() + "V");
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Train Wiring Test Rack " + pos.getX() + "," + pos.getZ(), !powered() ? "§cNO 12 V" : !mains.ok() ? "§cNO MAINS" : phase == 1 ? "§eTESTING" : "§aREADY", page,
                "RESULT", "CARD BAY", "SETTINGS", "LOG");
        switch (page) {
            case 1 -> {
                for (int i = 0; i < 9; i++) {
                    ItemStack c = store(0).getStackInSlot(i);
                    String tag = c.hasTagCompound() ? c.getTagCompound().getString("wtest") : "";
                    s.line((i == selSlot() ? "§e> " : "§7  ") + (i + 1) + ": " + (c.isEmpty() ? "§8empty" : "§f" + c.getDisplayName() + (testable(c) ? "" : " §c(not testable)") + "  " + (tag.isEmpty() ? "§7untested" : tag.startsWith("PASS") ? "§a" + tag : "§c" + tag)));
                }
                for (int i = 0; i < 9; i++) s.button("slot" + i, "SLOT " + (i + 1), i == selSlot() ? Scr.GREEN : Scr.GREY);
                s.button("quar", "QUARANTINE", Scr.RED);
            }
            case 2 -> {
                s.line("§7Test: §f" + TEST[selTest()] + "  §7Megger: §f" + megger() + " V  §7Bus: §f" + BUS[bus()] + "  §7HV key: " + (ctl.get("k_hv") == 1 ? "§cON" : "§7off"));
                s.line("§7Electronics: insulation-test at §f250 V§7. 1000 V on a card damages it" + (Shop7Config.meggerDamagesCards ? "" : " §8(off in config)"));
                s.line("§7Control cards talk §fMVB§7, signal modules §fCAN");
                for (int k = 0; k < 5; k++) s.button("test" + k, TEST[k], k == selTest() ? Scr.BLUE : Scr.GREY);
                for (int k = 0; k < 3; k++) s.button("meg" + k, MEGGER_V[k] + " V", MEGGER_V[k] == megger() ? (k == 2 ? Scr.RED : Scr.BLUE) : Scr.GREY);
                for (int k = 0; k < 3; k++) s.button("bus" + k, BUS[k], k == bus() ? Scr.BLUE : Scr.GREY);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no tests yet)"); }
            default -> {
                s.bar("INSULATION", mohm <= 0 ? 0 : Math.min(3, Math.log10(Math.max(1, mohm))), 3, mohm >= 20 ? Scr.GREEN : Scr.RED, mohm <= 0 ? "--" : mohm >= 999 ? ">999 MOhm" : String.format(Locale.ROOT, "%.1f MOhm", mohm));
                s.bar("I/O", 16 - ioBad, 16, ioBad == 0 ? Scr.GREEN : Scr.RED, (16 - ioBad) + " / 16");
                s.bar("PROGRESS", phase == 1 ? t : 0, step == 1 ? 80 : 50, Scr.BLUE, phase == 1 ? TEST[step] : "idle");
                s.line((resultLine.startsWith("PASS") ? "§a" : resultLine.isEmpty() ? "§7" : "§c") + (resultLine.isEmpty() ? "No result yet" : resultLine));
                for (String d : details) s.line("§7" + d);
                s.button("run", "RUN", Scr.GREEN).button("stop", "STOP", Scr.AMBER).button("quar", "QUARANTINE", Scr.RED).button("print", "PRINT", Scr.BLUE);
                s.button("hv", ctl.get("k_hv") == 1 ? "HV KEY -> OFF" : "HV KEY -> ON", ctl.get("k_hv") == 1 ? Scr.RED : Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (phase == 1 && (a.startsWith("slot") || a.startsWith("test") || a.startsWith("meg") || a.startsWith("bus"))) return "§7Not while a test runs";
        if (a.startsWith("slot")) { ctl.set("s_slot", a.charAt(4) - '0'); controlsChanged(); return "§7Slot " + (selSlot() + 1); }
        if (a.startsWith("test")) { ctl.set("s_test", a.charAt(4) - '0'); controlsChanged(); return "§7Test " + TEST[selTest()]; }
        if (a.startsWith("meg")) { ctl.set("s_megger", a.charAt(3) - '0'); controlsChanged(); return (megger() == 1000 ? "§c" : "§7") + "Megger " + megger() + " V"; }
        if (a.startsWith("bus")) { ctl.set("s_bus", a.charAt(3) - '0'); controlsChanged(); return "§7Bus " + BUS[bus()]; }
        if (a.equals("hv")) { ctl.set("k_hv", ctl.get("k_hv") == 1 ? 0 : 1); controlsChanged(); return ctl.get("k_hv") == 1 ? "§cHV key ON" : "§7HV key off"; }
        return com.dogpound.railmap.controls.IControlled.operate(this, a, p);
    }

    @Override
    protected void saveExtra(NBTTagCompound tag) {
        tag.setInteger("tested", tested); tag.setInteger("failed", failed); tag.setString("res", resultLine); tag.setBoolean("pass", pass);
        tag.setDouble("ohm", ohm); tag.setDouble("mohm", mohm); tag.setDouble("err", err); tag.setInteger("io", ioBad);
        NBTTagList l = new NBTTagList(), dl = new NBTTagList();
        for (String s : log) l.appendTag(new NBTTagString(s));
        for (String s : details) dl.appendTag(new NBTTagString(s));
        tag.setTag("log", l); tag.setTag("det", dl);
    }

    @Override
    protected void loadExtra(NBTTagCompound tag) {
        tested = tag.getInteger("tested"); failed = tag.getInteger("failed"); resultLine = tag.getString("res"); pass = !tag.hasKey("pass") || tag.getBoolean("pass");
        ohm = tag.getDouble("ohm"); mohm = tag.getDouble("mohm"); err = tag.getDouble("err"); ioBad = tag.getInteger("io");
        log.clear(); details.clear();
        NBTTagList l = tag.getTagList("log", Constants.NBT.TAG_STRING), dl = tag.getTagList("det", Constants.NBT.TAG_STRING);
        for (int i = 0; i < l.tagCount(); i++) log.add(l.getStringTagAt(i));
        for (int i = 0; i < dl.tagCount(); i++) details.add(dl.getStringTagAt(i));
        phase = 0;
    }
}
