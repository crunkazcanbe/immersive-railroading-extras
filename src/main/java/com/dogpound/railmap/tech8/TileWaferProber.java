package com.dogpound.railmap.tech8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.item.ItemPart;
import com.dogpound.railmap.proxy.CommonProxy;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Wafer Prober + die packaging cell (batch 8 D #15): a processed wafer from the fab bay goes on the chuck, the probe card
 * touches down on every die of the 52-die map, and each die is binned:
 * <ul>
 *   <li>BIN 1 good · BIN 2 parametric fail (the litho CD error, worse at the wafer edge) · BIN 3 open / short (a bad
 *   CONTACT: too little OVERDRIVE or a worn / dirty probe card - false fails, RETEST BIN 3 re-probes them) · BIN 4
 *   functional fail (a killer defect: Poisson yield Y = e^(-D0·A) from the cleanroom's particles).</li>
 *   <li>The FAST test program skips the parametric tests: twice as quick, but parametric fails escape into packages and
 *   the final test after packaging rejects the whole package.</li>
 *   <li>Packaging: 8 good dies + 1 gold nugget (bond wire) = a Control Circuit (the mod's part every control panel is
 *   built from); a CARD-reticle wafer's dies + 1 redstone more = a Control Electronics Card (the depot spare that fixes
 *   ELECTRICS faults on trains).</li>
 * </ul>
 * Probe card needles wear with every touchdown (more with high overdrive): CLEAN CARD scrubs them on the abrasive pad.
 */
public class TileWaferProber extends T8Tile {
    static final int[] OD = {25, 50, 75, 100};
    static final String[] PROG = {"FULL", "FAST"};
    static final double DIE_CM2 = 0.8;
    static final int DIES_PER_PKG = 8;
    static final boolean[] ON_WAFER = new boolean[64];
    static {
        for (int i = 0; i < 64; i++) { double x = i % 8 - 3.5, y = i / 8 - 3.5; ON_WAFER[i] = x * x + y * y <= 15.5; }
    }
    static int diesOnWafer() { int n = 0; for (boolean b : ON_WAFER) if (b) n++; return n; }

    // the wafer on the chuck: hidden truth per die and what the probe has found so far
    final int[] truth = new int[64], bin = new int[64];
    boolean loaded;
    int wLot, wDesign, wQ, cursor;
    double wD0, wCd, probeAcc;
    // probe card + counters
    int touchdowns, sinceClean;
    int[] bins = new int[5];
    int bankCircuit, bankCard, bankEscCircuit, bankEscCard, circuits, cards, ftRejects, wafers;
    boolean started;
    final Trend tYld = new Trend(120);

    public TileWaferProber() { super("Wafer + bonding store", 9, "Circuits + cards", 9); }

    int od() { return OD[Math.floorMod(ctl.get("s_od"), OD.length)]; }
    boolean quick() { return Math.floorMod(ctl.get("s_prog"), PROG.length) == 1; }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean chuck() { return ctl.get("k_chuck") == 1; }
    boolean probing() { return live() && runKey() && !estop() && started && loaded && chuck(); }
    double wear() { return Math.min(1, sinceClean / 1500.0); }

    @Override public String wiredName() { return "Wafer prober " + tag(); }
    @Override protected double watts() { return 1500 + (probing() ? 2500 : 0) + (chuck() ? 400 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · wafer %s · yield %.0f %% · circuits %d cards %d · card wear %.0f %%%s", probing() ? "PROBING" : "IDLE", loaded ? "lot " + wLot + " die " + cursor + "/64" : "none", lastYield(), circuits, cards, wear() * 100, estop() ? " · E-STOP" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : estop() || wear() > 0.8 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("wafers", wafers); m.put("circuits", circuits); m.put("cards", cards); m.put("yieldPct", lastYield()); m.put("cardWearPct", wear() * 100); m.put("supply", mains.what); }

    double lastYield() { int t = bins[1] + bins[2] + bins[3] + bins[4]; return t == 0 ? 0 : bins[1] * 100.0 / t; }

    @Override protected void onEstop() { started = false; }

    /** a wafer from the store onto the chuck: the hidden die truth is rolled from its lot's D0 and CD */
    boolean loadWafer() {
        int slot = find(s -> ItemTech8.is(s, ItemTech8.M.WAFER));
        if (slot < 0) return false;
        ItemStack w = in.getStackInSlot(slot);
        wLot = ItemTech8.tag(w, "lot", 0); wQ = ItemTech8.q(w); wDesign = ItemTech8.tag(w, "design", 0);
        wD0 = ItemTech8.tag(w, "d0", 30) / 100.0; wCd = ItemTech8.tag(w, "cd", 2);
        in.decrStackSize(slot, 1); in.markDirty();
        Random r = world.rand;
        for (int i = 0; i < 64; i++) {
            bin[i] = 0;
            if (!ON_WAFER[i]) { truth[i] = -1; continue; }
            double x = i % 8 - 3.5, y = i / 8 - 3.5, edge = Math.sqrt(x * x + y * y) / 4.0;
            double pKill = 1 - Math.exp(-wD0 * DIE_CM2) + (100 - wQ) / 400.0;              // killer defects + the lot's weak steps
            double pParam = clamp((wCd - 4) / 20.0, 0, 1) * (0.5 + edge);
            truth[i] = r.nextDouble() < pKill ? 4 : r.nextDouble() < pParam ? 2 : 1;
        }
        loaded = true; cursor = 0; probeAcc = 0;
        note("WAFER lot " + wLot + (wDesign == 1 ? " (CARD)" : "") + String.format(Locale.ROOT, " on the chuck: D0 %.2f, CD %.0f nm", wD0, wCd));
        return true;
    }

    /** one touchdown on die i */
    int probe(int i) {
        touchdowns++; sinceClean += od() >= 100 ? 2 : 1;
        double pOpen = (od() <= 25 ? 0.3 : 0.01) + wear() * wear() * 0.35;
        if (world.rand.nextDouble() < pOpen) return 3;
        int t = truth[i];
        if (t == 2 && quick()) return 1;                               // FAST skips the parametric tests - an escape
        return t;
    }

    @Override
    protected void second() {
        boolean on = live(), run = probing();
        if (run) {
            probeAcc += (quick() ? 2.0 : 1.0) * Tech8Config.processSpeed;
            while (probeAcc >= 1 && cursor < 64) {
                if (truth[cursor] >= 0) {
                    int b = probe(cursor);
                    bin[cursor] = b; bins[b]++;
                    if (b == 1) { boolean esc = truth[cursor] == 2; if (wDesign == 1) { bankCard++; if (esc) bankEscCard++; } else { bankCircuit++; if (esc) bankEscCircuit++; } }
                    put("b1", b == 1); put("b2", b == 2); put("b3", b == 3); put("b4", b == 4);
                    probeAcc -= 1;
                }
                cursor++;
            }
            if (cursor >= 64) {
                wafers++;
                int good = 0, tot = 0; for (int i = 0; i < 64; i++) if (truth[i] >= 0) { tot++; if (bin[i] == 1) good++; }
                tYld.add(good * 100f / tot);
                event(String.format(Locale.ROOT, "WAFER lot %d probed: %d/%d good (%.0f %%), opens %d - %s", wLot, good, tot, good * 100.0 / tot, count3(), count3() > 3 ? "RETEST BIN 3?" : "next wafer"));
                PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1.2f);
                if (count3() == 0) { loaded = false; loadWafer(); }
                else started = false;                              // hold for a retest decision
            }
            if (cursor % 4 == 0) PackSounds.play(world, pos, "machine.servo", 0.25f, 1.8f);
        }
        packageDies();
        alarm("wear", on && wear() > 0.8, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, String.format(Locale.ROOT, "PROBE CARD WORN (%.0f %%) at prober %s - CLEAN CARD", wear() * 100, tag()));
        alarm("bond", on && (bankCircuit >= DIES_PER_PKG || bankCard >= DIES_PER_PKG) && count(nugget()) < 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "Prober " + tag() + " die bank waiting for gold nuggets (bond wire)");
        alarm("full", on && outFreeSlots() == 0, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "Prober " + tag() + " output store full");
        put("run", on && run); put("esd", powered() && estop()); put("chl", on && chuck()); put("wafl", on && loaded); put("cardl", on && wear() > 0.8); put("fastl", on && quick());
        put("pkgl", on && (bankCircuit >= DIES_PER_PKG || bankCard >= DIES_PER_PKG));
        put("g_prog", loaded ? cursor * 100 / 64 : 0); put("g_yld", (int) lastYield()); put("g_wear", (int) (wear() * 100));
        text("waf", loaded ? String.format(Locale.ROOT, "L%d D%d/64", wLot, cursor) : "NO WAFER");
        text("yld", String.format(Locale.ROOT, "YLD %.0f%%", lastYield()));
        text("bins", String.format(Locale.ROOT, "%d/%d/%d/%d", bins[1], bins[2], bins[3], bins[4]));
        text("td", "TD " + touchdowns);
        text("bank", String.format(Locale.ROOT, "DIE %d+%d", bankCircuit, bankCard));
        text("outp", String.format(Locale.ROOT, "C%d K%d", circuits, cards));
        text("od", od() + " UM " + PROG[quick() ? 1 : 0]);
    }

    int count3() { int n = 0; for (int i = 0; i < 64; i++) if (truth[i] >= 0 && bin[i] == 3) n++; return n; }

    static Ing nugget() { return new Ing("nuggetGold", Items.GOLD_NUGGET, -1, 1, "gold nugget (bond wire)"); }
    static Ing redstone() { return new Ing("dustRedstone", Items.REDSTONE, -1, 1, "redstone"); }

    /** 8 dies + bond wire -> one package; the final test rejects a package holding an escape */
    void packageDies() {
        if (!live() || estop()) return;
        if (bankCircuit >= DIES_PER_PKG && count(nugget()) >= 1) {
            ItemStack o = new ItemStack(CommonProxy.part, 1, ItemPart.Part.CIRCUIT.ordinal());
            if (!fits(o)) return;
            take(nugget());
            boolean esc = bankEscCircuit > 0;
            bankCircuit -= DIES_PER_PKG; bankEscCircuit = Math.max(0, bankEscCircuit - DIES_PER_PKG);
            if (esc) { ftRejects++; note("FINAL TEST REJECT: control circuit package (parametric escape)"); }
            else { deliver(o); circuits++; }
        }
        if (bankCard >= DIES_PER_PKG && count(nugget()) >= 1 && count(redstone()) >= 1) {
            ItemStack o = new ItemStack(CommonProxy.spare, 1, ItemSpare.Spare.CONTROL_CARD.ordinal());
            if (!fits(o)) return;
            take(nugget(), redstone());
            boolean esc = bankEscCard > 0;
            bankCard -= DIES_PER_PKG; bankEscCard = Math.max(0, bankEscCard - DIES_PER_PKG);
            if (esc) { ftRejects++; note("FINAL TEST REJECT: control card (parametric escape)"); }
            else { deliver(o); cards++; event("CONTROL CARD packaged + final-tested OK"); }
        }
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "load":
                if (loaded && cursor < 64) return "§7A wafer is still on the chuck";
                loaded = false;
                if (!loadWafer()) return "§cNo processed wafer in the store";
                PackSounds.play(world, pos, "machine.servo", 0.6f, 1f); return "§aWafer lot " + wLot + " loaded - chuck vacuum ON, then START";
            case "start":
                if (!runKey()) return "§cRUN key is OFF";
                if (estop()) return "§cE-STOP is in";
                if (!chuck()) return "§cChuck vacuum is OFF - the wafer would slide";
                if (loaded && cursor >= 64) loaded = false;                // the last wafer is finished: take the next
                if (!loaded && !loadWafer()) return "§cNo processed wafer in the store";
                started = true; note("PROBING start " + PROG[quick() ? 1 : 0] + " overdrive " + od() + " um (" + who(p) + ")"); return "§aProbing";
            case "stop": started = false; return "§eProber paused";
            case "retest": {
                if (!loaded) return "§7No wafer on the chuck";
                int n = 0;
                for (int i = 0; i < 64; i++) if (truth[i] >= 0 && bin[i] == 3) {
                    bins[3]--;
                    int b = probe(i); bin[i] = b; bins[b]++; n++;
                    if (b == 1) { boolean esc = truth[i] == 2; if (wDesign == 1) { bankCard++; if (esc) bankEscCard++; } else { bankCircuit++; if (esc) bankEscCircuit++; } }
                }
                event("RETEST BIN 3: " + n + " dies re-probed, " + count3() + " still open (" + who(p) + ")");
                if (cursor >= 64 && count3() == 0) { loaded = false; if (loadWafer()) started = true; }
                return "§a" + n + " dies re-probed";
            }
            case "skip": if (!loaded) return "§7No wafer"; loaded = false; started = true; if (!loadWafer()) started = false; return "§7Wafer unloaded (open dies left as fails)";
            case "clean": sinceClean = Math.max(0, sinceClean - 1200); event("PROBE CARD cleaned on the abrasive pad (" + who(p) + ")"); PackSounds.play(world, pos, "machine.wash", 0.4f, 1.6f); return String.format(Locale.ROOT, "§aProbe card cleaned - wear %.0f %%", wear() * 100);
            case "rbin": bins = new int[5]; return "§7Bin counters reset";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Wafer Prober " + tag(), (probing() ? "§aPROBING" : "§7IDLE") + (estop() ? " §cE-STOP" : "") + String.format(Locale.ROOT, " §fyield %.0f %%", lastYield()), page, "WAFER MAP", "BINS + YIELD", "PACKAGING", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("YIELD %", 0x60FF60, 0, 100, Double.NaN, tYld.get()).span("last wafers");
                int t = bins[1] + bins[2] + bins[3] + bins[4];
                s.bar("BIN1 GOOD", bins[1], Math.max(1, t), Pg.GREEN, bins[1] + "");
                s.bar("BIN2 PARAM", bins[2], Math.max(1, t), Pg.AMBER, bins[2] + "");
                s.bar("BIN3 OPEN", bins[3], Math.max(1, t), Pg.PURPLE, bins[3] + "");
                s.bar("BIN4 FUNC", bins[4], Math.max(1, t), Pg.RED, bins[4] + "");
                s.line(String.format(Locale.ROOT, "§7Wafers §f%d §7· touchdowns §f%d §7· probe card wear §f%.0f %% §7· overdrive §f%d um §7· program §f%s", wafers, touchdowns, wear() * 100, od(), PROG[quick() ? 1 : 0]));
                s.button("s_od", "OVERDRIVE", Pg.BLUE).button("s_prog", "PROGRAM", Pg.PURPLE).button("clean", "CLEAN CARD", Pg.GREEN).button("rbin", "RESET BINS", Pg.GREY);
            }
            case 2 -> {
                s.line(String.format(Locale.ROOT, "§7Die bank: §f%d §7circuit dies (%d escapes) · §f%d §7card dies (%d escapes)", bankCircuit, bankEscCircuit, bankCard, bankEscCard));
                s.line("§7Package = " + DIES_PER_PKG + " good dies + 1 gold nugget (bond wire); a card needs 1 redstone more");
                for (String b : bom(nugget(), redstone())) s.line("  " + b);
                s.line(String.format(Locale.ROOT, "§7Made §f%d §7control circuits · §f%d §7control cards · final-test rejects §f%d", circuits, cards, ftRejects));
                s.bar("CIRCUIT BANK", bankCircuit % DIES_PER_PKG, DIES_PER_PKG, Pg.BLUE, bankCircuit + " dies");
                s.bar("CARD BANK", bankCard % DIES_PER_PKG, DIES_PER_PKG, Pg.PURPLE, bankCard + " dies");
                s.button("inv", "STORE", Pg.GREY).button("outv", "OUTPUT", Pg.GREY);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                int[] col = {Pg.GREY, Pg.GREEN, Pg.AMBER, Pg.PURPLE, Pg.RED};
                for (int i = 0; i < 64; i++) {
                    if (!ON_WAFER[i]) continue;
                    int c = !loaded ? 0x303438 : bin[i] == 0 ? (i == cursor && probing() ? Pg.WHITE : Pg.GREY) : col[bin[i]];
                    s.box(30 + (i % 8) * 5, 2 + (i / 8) * 5.6, 4.6, 5.2, c, "", "");
                }
                s.box(2, 2, 24, 10, loaded ? Pg.BLUE : Pg.GREY, loaded ? "LOT " + wLot + (wDesign == 1 ? " CARD" : " CIRC") : "NO WAFER", "load");
                s.box(2, 16, 24, 10, wear() > 0.8 ? Pg.RED : Pg.CYAN, "CARD " + f0(wear() * 100) + "%", "clean");
                s.box(74, 2, 24, 10, count3() > 0 ? Pg.PURPLE : Pg.GREY, "RETEST B3 " + count3(), "retest");
                s.box(74, 16, 24, 10, Pg.GREEN, "PKG " + circuits + "/" + cards, "outv");
                s.line(String.format(Locale.ROOT, "§7Lot §f%d §7D0 §f%.2f/cm2 §7CD §f%.0f nm §7· §aBIN1 good §6BIN2 param §5BIN3 open §cBIN4 func", wLot, wD0, wCd));
                s.button("load", "LOAD", Pg.BLUE).button("start", "START", Pg.GREEN).button("stop", "PAUSE", Pg.AMBER).button("retest", "RETEST B3", Pg.PURPLE).button("skip", "NEXT WAFER", Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        saveStores(t);
        t.setIntArray("truth", truth); t.setIntArray("bin", bin); t.setIntArray("bins", bins);
        t.setBoolean("loaded", loaded); t.setInteger("wLot", wLot); t.setInteger("wDes", wDesign); t.setInteger("wQ", wQ); t.setInteger("cur", cursor);
        t.setDouble("wD0", wD0); t.setDouble("wCd", wCd); t.setInteger("td", touchdowns); t.setInteger("sc", sinceClean);
        t.setInteger("bC", bankCircuit); t.setInteger("bK", bankCard); t.setInteger("eC", bankEscCircuit); t.setInteger("eK", bankEscCard);
        t.setInteger("circ", circuits); t.setInteger("cards", cards); t.setInteger("ft", ftRejects); t.setInteger("waf", wafers); t.setBoolean("on", started);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        loadStores(t);
        int[] a = t.getIntArray("truth"), b = t.getIntArray("bin"), c = t.getIntArray("bins");
        if (a.length == 64) System.arraycopy(a, 0, truth, 0, 64);
        if (b.length == 64) System.arraycopy(b, 0, bin, 0, 64);
        if (c.length == 5) bins = c.clone();
        loaded = t.getBoolean("loaded"); wLot = t.getInteger("wLot"); wDesign = t.getInteger("wDes"); wQ = t.getInteger("wQ"); cursor = t.getInteger("cur");
        wD0 = t.getDouble("wD0"); wCd = t.getDouble("wCd"); touchdowns = t.getInteger("td"); sinceClean = t.getInteger("sc");
        bankCircuit = t.getInteger("bC"); bankCard = t.getInteger("bK"); bankEscCircuit = t.getInteger("eC"); bankEscCard = t.getInteger("eK");
        circuits = t.getInteger("circ"); cards = t.getInteger("cards"); ftRejects = t.getInteger("ft"); wafers = t.getInteger("waf"); started = t.getBoolean("on");
    }

    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        int n = diesOnWafer();
        if (n < 48 || n > 56) bad.add("die map has " + n + " dies on the wafer");
        // Poisson yield: an ISO 5 lot (D0 ~0.2) yields well, an ISO 7 lot (D0 ~3) hardly at all
        if (Math.exp(-0.2 * DIE_CM2) < 0.8) bad.add("ISO 5 yield");
        if (Math.exp(-3 * DIE_CM2) > 0.15) bad.add("ISO 7 yield");
        // a 52-die wafer at 85 % makes 5 circuits
        if ((int) (n * 0.85) / DIES_PER_PKG < 5) bad.add("a good wafer makes fewer than 5 packages");
        if (OD[0] != 25 || OD[1] != 50) bad.add("overdrive table");
        return bad;
    }
}
