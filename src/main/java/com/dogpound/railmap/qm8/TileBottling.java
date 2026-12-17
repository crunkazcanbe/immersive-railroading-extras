package com.dogpound.railmap.qm8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.station.TileVending;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import java.util.*;

/**
 * Food Bottling Line (batch 8 F #23): a 3-wide packaging line - bottle WASHER, rotary FILLER, crown CAPPER with an
 * inline checkweigher, LABELLER and CASE PACKER - and its line control panel. Real inventories feed it: empty glass
 * bottles, ingredients (sugar, apples, cocoa beans, melon slices), water buckets (the buckets come back empty), caps
 * (an iron nugget = 4 crown caps) + labels (a paper = 8), a CO2 cylinder (iron-ingot deposit) for the sodas. Out come
 * shrink-wrapped cases of six bottled drinks - and a reject bin.
 * <ul>
 *   <li>WASHER: the rinse heater (HEAT key) brings it to 60 °C; dirty bottles below 55 °C are caught by the empty-bottle
 *   inspector.</li>
 *   <li>FILLER: fill level setpoint 320 / 330 / 340 mL with valve scatter; carbonated products (CO2 setpoint) foam when
 *   warm - run the product CHILLER (CHILL key) or they underfill. The checkweigher rejects under 325 / over 347 mL;
 *   a 340 setpoint passes but gives product away.</li>
 *   <li>CAPPER: torque LOW leaks, HIGH cracks caps. LABELLER: the label web breaks now and then (RESET LABELLER). The
 *   filler star-wheel jams now and then (CLEAR JAM).</li>
 *   <li>Changing product needs a CIP (clean in place, 30 s, two water buckets) - the MES books it as CHANGEOVER.</li>
 *   <li>DELIVER (or the AUTO DELIVER key) stocks station vending machines within deliverRange blocks with the bottles -
 *   the vending machine sells them to passengers and players.</li>
 * </ul>
 * Alarms: JAM, LABEL WEB BREAK, STARVED (what is missing), OUTPUT FULL, CO2 LOW, HIGH REJECTS. 12 V + 480 V 3φ.
 */
public class TileBottling extends DcsTile implements IFurniture {
    static final String[] STORES = {"Empty bottles (glass bottles)", "Ingredients (sugar, apples, cocoa beans, melon slices)", "Water (water buckets)", "Caps + labels (iron nuggets, paper)", "Cases out", "Reject bin"};
    static final int[] SIZES = {18, 9, 9, 9, 27, 9};
    static final int[] BPM = {30, 60, 90, 120};
    static final int[] FILL = {320, 330, 340};
    static final double[] CO2 = {2.5, 3.0, 3.5, 4.0};
    static final String[] TORQUE = {"LOW", "STD", "HIGH"};
    static final boolean[] FIZZY = {false, true, true, false, true};
    static final String[] ST = {"WASHER", "FILLER", "CAPPER", "LABELLER", "PACKER"};
    static final String[] REJ = {"DIRTY", "UNDERFILL", "OVERFILL", "LEAKER", "CAP CRACK"};

    final InventoryBasic[] inv = new InventoryBasic[6];
    boolean started, jam, web, cip;
    int cipSecs, product = -1, inCase, good, rejects, cases, caps, labels, starvedSecs, lastBpm;
    String starved = "";
    double acc, washT = 20, prodT = 18, waterMl, co2 = 100, accSugar, accFlav, giveaway, fillSum, fillN;
    final int[] rejBy = new int[REJ.length];
    final int[] stState = new int[5];                 // 0 off, 1 run, 2 starved / blocked, 3 fault
    int delivered;
    final Trend tBpm = new Trend(240), tFill = new Trend(240), tRej = new Trend(240);
    final double[] seen = {-1};

    public TileBottling() { super(new Supply(Elec.Level.AC480)); for (int i = 0; i < 6; i++) { inv[i] = new InventoryBasic(STORES[i], true, SIZES[i]); inv[i].addInventoryChangeListener(x -> markDirty()); } }

    @Override public IInventory storage(int k) { return k >= 0 && k < 6 ? inv[k] : null; }
    @Override public String storeName(int k) { return STORES[k]; }
    @Override public int storeSize(int k) { return SIZES[k]; }
    @Override public void dropAll() { for (InventoryBasic i : inv) InventoryHelper.dropInventoryItems(world, pos, i); }

    int bpm() { return BPM[Math.floorMod(ctl.get("s_speed"), BPM.length)]; }
    int prod() { return Math.floorMod(ctl.get("s_prod"), ItemBottledDrink.NAMES.length); }
    int fillSp() { return FILL[Math.floorMod(ctl.get("s_fill"), FILL.length)]; }
    double co2Sp() { return CO2[Math.floorMod(ctl.get("s_co2"), CO2.length)]; }
    int torque() { return Math.floorMod(ctl.get("s_torque"), TORQUE.length); }
    boolean runKey() { return ctl.get("k_run") == 1; }
    boolean heat() { return ctl.get("k_heat") == 1; }
    boolean chill() { return ctl.get("k_chill") == 1; }
    boolean autoDeliver() { return ctl.get("k_deliv") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    boolean running() { return live() && runKey() && !estop() && started && !jam && !web && !cip; }

    /** MES reason code (TileMes.CODE) */
    int mesCode() {
        if (estop()) return 2;
        if (!live()) return 3;
        if (cip) return 9;
        if (jam || web) return 1;
        if (running()) return starvedSecs > 2 ? (starved.equals("OUTPUT FULL") ? 5 : 4) : 0;
        return 8;
    }

    @Override public String wiredName() { return "Bottling line " + tag(); }
    @Override protected double watts() { return 1500 + (running() ? 9000 * bpm() / 120.0 : 0) + (heat() ? 12000 : 0) + (chill() ? 6000 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s %s · %s · %d bpm · %d good, %d rejects · %d cases%s", running() ? "RUN" : "STOP", ItemBottledDrink.LABELS[prod()], cip ? "CIP" : jam ? "JAM" : web ? "WEB BREAK" : starved.isEmpty() ? "ok" : starved, lastBpm, good, rejects, cases, delivered > 0 ? " · " + delivered + " delivered" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : jam || web || starvedSecs > 10 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("product", ItemBottledDrink.NAMES[prod()]); m.put("bpm", lastBpm); m.put("good", good); m.put("rejects", rejects); m.put("cases", cases); m.put("starved", starved); }

    // ---- inventory helpers -------------------------------------------------------------------------------------------
    int count(int k, Item it, int meta) { int n = 0; for (int i = 0; i < inv[k].getSizeInventory(); i++) { ItemStack s = inv[k].getStackInSlot(i); if (s.getItem() == it && (meta < 0 || s.getMetadata() == meta)) n += s.getCount(); } return n; }
    boolean take(int k, Item it, int meta) {
        for (int i = 0; i < inv[k].getSizeInventory(); i++) { ItemStack s = inv[k].getStackInSlot(i); if (s.getItem() == it && (meta < 0 || s.getMetadata() == meta)) { s.shrink(1); if (s.isEmpty()) inv[k].setInventorySlotContents(i, ItemStack.EMPTY); inv[k].markDirty(); return true; } }
        return false;
    }
    /** a water bucket into the tank, the empty bucket back in its slot */
    boolean bucket() {
        for (int i = 0; i < inv[2].getSizeInventory(); i++) if (inv[2].getStackInSlot(i).getItem() == Items.WATER_BUCKET) { inv[2].setInventorySlotContents(i, new ItemStack(Items.BUCKET)); waterMl += 1000; return true; }
        return false;
    }
    /** ingredient items per bottle: sugar, flavour (item, meta) */
    static double sugarPer(int p) { return p == 0 ? 0 : p == 3 ? 0 : 0.25; }
    static double flavPer(int p) { return p == 2 ? 0.125 : p == 3 || p == 4 ? 0.5 : 0; }
    static Item flavItem(int p) { return p == 2 ? Items.DYE : p == 3 ? Items.APPLE : p == 4 ? Items.MELON : null; }
    static int flavMeta(int p) { return p == 2 ? 3 : -1; }
    static String flavName(int p) { return p == 2 ? "cocoa beans" : p == 3 ? "apples" : p == 4 ? "melon slices" : ""; }

    String missing(int p) {
        if (count(0, Items.GLASS_BOTTLE, -1) == 0) return "NO BOTTLES";
        if (waterMl < 400 && count(2, Items.WATER_BUCKET, -1) == 0) return "NO WATER";
        if (sugarPer(p) > 0 && accSugar + sugarPer(p) >= 1 && count(1, Items.SUGAR, -1) == 0) return "NO SUGAR";
        if (flavItem(p) != null && accFlav + flavPer(p) >= 1 && count(1, flavItem(p), flavMeta(p)) == 0) return "NO " + flavName(p).toUpperCase(Locale.ROOT);
        if (caps == 0 && count(3, Items.IRON_NUGGET, -1) == 0) return "NO CAPS";
        if (labels == 0 && count(3, Items.PAPER, -1) == 0) return "NO LABELS";
        if (FIZZY[p] && co2 < 1) return "NO CO2";
        return "";
    }

    static ItemStack insert(InventoryBasic inv, ItemStack s, boolean sim) {
        s = s.copy();
        for (int i = 0; i < inv.getSizeInventory() && !s.isEmpty(); i++) {
            ItemStack t = inv.getStackInSlot(i);
            if (t.isEmpty()) { if (!sim) inv.setInventorySlotContents(i, s); return ItemStack.EMPTY; }
            if (ItemStack.areItemsEqual(t, s) && ItemStack.areItemStackTagsEqual(t, s)) { int n = Math.min(s.getCount(), t.getMaxStackSize() - t.getCount()); if (n > 0) { if (!sim) t.grow(n); s.shrink(n); } }
        }
        if (!sim) inv.markDirty();
        return s;
    }

    // ---- once a second -------------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        boolean on = live();
        washT += ((on && heat() ? 62 : 20) - washT) * 0.04;
        prodT += ((on && chill() ? 4 : 18) - prodT) * 0.05;
        if (cip && on && --cipSecs <= 0) { cip = false; product = prod(); event("CIP complete - line clean for " + ItemBottledDrink.LABELS[prod()]); PackSounds.play(world, pos, "ui.beep_ok", 0.7f, 1f); }
        int made = 0, rej0 = rejects;
        String miss = "";
        Arrays.fill(stState, on && started && runKey() && !estop() ? 1 : 0);
        if (jam) stState[1] = 3;
        if (web) stState[3] = 3;
        if (running()) {
            int p = prod();
            acc += bpm() / 60.0;
            Random r = world.rand;
            while (acc >= 1) {
                miss = missing(p);
                if (miss.isEmpty() && inCase + 1 >= ItemBottledDrink.PER_CASE && !insert(inv[4], ItemBottledDrink.ofCase(p, 1), true).isEmpty()) miss = "OUTPUT FULL";
                if (!miss.isEmpty()) { acc = 0; break; }
                acc--;
                take(0, Items.GLASS_BOTTLE, -1);
                if (waterMl < 400) bucket();
                accSugar += sugarPer(p); while (accSugar >= 1 && take(1, Items.SUGAR, -1)) accSugar--;
                if (flavItem(p) != null) { accFlav += flavPer(p); while (accFlav >= 1 && take(1, flavItem(p), flavMeta(p))) accFlav--; }
                if (caps == 0 && take(3, Items.IRON_NUGGET, -1)) caps += 4;
                if (labels == 0 && take(3, Items.PAPER, -1)) labels += 8;
                // washer + empty-bottle inspector
                if (washT < 55 && r.nextDouble() < (55 - washT) / 40) { reject(0); continue; }
                // filler
                double foam = FIZZY[p] ? Math.max(0, (prodT - 6) * (co2Sp() - 2.0) * 1.6) : 0;
                double level = fillSp() + r.nextGaussian() * 2.2 - foam * (0.5 + r.nextDouble());
                waterMl -= level;
                if (FIZZY[p]) co2 = Math.max(0, co2 - 0.04 * co2Sp());
                fillSum += level; fillN++;
                if (r.nextInt(3000) == 0) { jam = true; event("FILLER STAR-WHEEL JAM - CLEAR JAM"); PackSounds.play(world, pos, "machine.clunk", 1f, 0.7f); break; }
                if (level < 325) { reject(1); continue; }
                if (level > 347) { reject(2); continue; }
                giveaway += Math.max(0, level - 330);
                // capper + checkweigher
                caps--;
                if (torque() == 0 && r.nextDouble() < 0.08 || torque() == 1 && r.nextDouble() < 0.004) { reject(3); continue; }
                if (torque() == 2 && r.nextDouble() < 0.03) { reject(4); continue; }
                // labeller
                labels--;
                if (r.nextInt(2000) == 0) { web = true; event("LABEL WEB BREAK at the labeller - RESET LABELLER"); }
                good++; made++; inCase++;
                if (inCase >= ItemBottledDrink.PER_CASE) {
                    inCase = 0; cases++;
                    ItemStack c = ItemBottledDrink.ofCase(p, 1);
                    NBTTagCompound t = new NBTTagCompound(); t.setString("irxFill", Recorder.clock(world, world.getTotalWorldTime()) + " line " + tag()); c.setTagCompound(t);
                    insert(inv[4], c, false);
                    PackSounds.play(world, pos, "machine.servo", 0.4f, 1.3f);
                }
            }
            if (made > 0 && age % 40 < 20) PackSounds.play(world, pos, "grid.relay_click", 0.25f, 1.8f);
        } else acc = 0;
        starved = miss;
        starvedSecs = miss.isEmpty() || !running() ? 0 : starvedSecs + 1;
        if (!miss.isEmpty()) { int k = miss.equals("OUTPUT FULL") ? 4 : miss.equals("NO LABELS") ? 3 : miss.equals("NO CAPS") ? 2 : miss.equals("NO BOTTLES") ? 0 : 1; stState[k] = 2; }
        lastBpm = made * 60;
        tBpm.add(made * 60f); tFill.add(fillN > 0 ? (float) (fillSum / fillN) : Float.NaN); tRej.add((float) (rejects - rej0) * 60);
        fillSum = 0; fillN = 0;
        if (autoDeliver() && on && age % 600 < 20) deliver(null);
        // alarms
        alarm("jam", on && jam, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "FILLER JAM on bottling line " + tag() + " - CLEAR JAM");
        alarm("web", on && web, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LABEL WEB BREAK on bottling line " + tag() + " - RESET LABELLER");
        alarm("starve", on && starvedSecs > 10 && !miss.equals("OUTPUT FULL"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BOTTLING LINE STARVED " + tag() + ": " + miss);
        alarm("full", on && starvedSecs > 10 && miss.equals("OUTPUT FULL"), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BOTTLING LINE OUTPUT FULL " + tag() + " - empty the case conveyor or DELIVER");
        alarm("co2", on && FIZZY[prod()] && co2 < 10, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "CO2 LOW on bottling line " + tag() + " (" + f0(co2) + " %) - CHANGE CO2 (iron ingot deposit)");
        boolean hiRej = good + rejects > 50 && rejectRate(rej0) > 0.15;
        alarm("rej", on && hiRej, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HIGH REJECTS on bottling line " + tag() + " - check washer temperature, fill setpoint, chiller, capper torque");
        // panel
        String[] tid = {"t_wash", "t_fill", "t_cap", "t_lab", "t_pack"};
        for (int i = 0; i < 5; i++) put(tid[i], !on ? 0 : stState[i] == 3 ? 1 : stState[i] == 2 ? 3 : stState[i] == 1 ? 2 : 0);
        put("run", running()); put("cipl", on && cip); put("jaml", on && jam); put("webl", on && web); put("co2l", on && co2 < 10); put("heatok", on && washT >= 55); put("chillok", on && prodT <= 6);
        put("deliv", on && autoDeliver()); put("full", on && miss.equals("OUTPUT FULL")); put("starv", on && starvedSecs > 2 && !miss.equals("OUTPUT FULL")); put("rejl", on && hiRej); put("estl", estop());
        put("g_temp", (int) Math.round(washT)); put("g_bowl", (int) Math.min(100, (waterMl + 1000 * count(2, Items.WATER_BUCKET, -1)) / 90)); put("g_co2", (int) Math.round(co2)); put("g_speed", Math.min(100, lastBpm * 100 / 120));
        text("bpm", lastBpm + " BPM");
        text("prod", ItemBottledDrink.LABELS[prod()].toUpperCase(Locale.ROOT).replace("PRIDE ", ""));
        text("fill", !Float.isNaN(tFill.last()) ? String.format(Locale.ROOT, "%.1f ML", tFill.last()) : "--- ML");
        text("good", "GOOD " + good);
        text("rejd", String.format(Locale.ROOT, "REJ %d %.1f%%", rejects, good + rejects == 0 ? 0 : rejects * 100.0 / (good + rejects)));
        text("cases", "CASES " + cases);
        text("stat", cip ? "CIP " + cipSecs + "S" : jam ? "JAM" : web ? "WEB BREAK" : !miss.isEmpty() ? miss : running() ? "RUNNING" : "STOPPED");
        text("temps", String.format(Locale.ROOT, "W %.0fC P %.0fC", washT, prodT));
    }

    double rejectRate(int rej0) { return rejects / (double) Math.max(1, good + rejects); }

    void reject(int why) {
        rejects++; rejBy[why]++;
        insert(inv[5], new ItemStack(Items.GLASS_BOTTLE), false);              // the bottle goes back for recycling
    }

    /** the cases into station vending machines within range, unpacked; returns bottles delivered */
    int deliver(EntityPlayer p) {
        int r = Qm8Config.deliverRange, n = 0;
        List<TileVending> vs = vendings(r);
        if (vs.isEmpty()) return -1;
        for (TileVending v : vs) {
            IInventory st = v.storage(0);
            for (int i = 0; i < inv[4].getSizeInventory(); i++) {
                ItemStack c = inv[4].getStackInSlot(i);
                while (!c.isEmpty() && ItemBottledDrink.isCase(c)) {
                    ItemStack b = ItemBottledDrink.bottle(ItemBottledDrink.kind(c), ItemBottledDrink.PER_CASE);
                    if (c.hasTagCompound()) b.setTagCompound(c.getTagCompound().copy());
                    if (!fits(st, b)) break;
                    stock(st, b); c.shrink(1); n += ItemBottledDrink.PER_CASE;
                }
                if (c.isEmpty()) inv[4].setInventorySlotContents(i, ItemStack.EMPTY);
            }
            v.markDirty();
        }
        inv[4].markDirty();
        delivered += n;
        if (n > 0) event(n + " bottles delivered to " + vs.size() + " vending machine(s)" + (p == null ? " (auto)" : " (" + who(p) + ")"));
        return n;
    }

    List<TileVending> vendings(int r) {
        List<TileVending> vs = new ArrayList<>();
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) if (t instanceof TileVending v && !t.isInvalid() && t.getPos().distanceSq(pos) <= (double) r * r) vs.add(v);
        vs.sort(Comparator.comparingDouble(v -> v.getPos().distanceSq(pos)));
        return vs;
    }

    static boolean fits(IInventory inv, ItemStack s) {
        int room = 0;
        for (int i = 0; i < inv.getSizeInventory(); i++) { ItemStack t = inv.getStackInSlot(i); if (t.isEmpty()) room += s.getMaxStackSize(); else if (ItemStack.areItemsEqual(t, s) && ItemStack.areItemStackTagsEqual(t, s)) room += t.getMaxStackSize() - t.getCount(); }
        return room >= s.getCount();
    }

    static void stock(IInventory inv, ItemStack s) {
        for (int i = 0; i < inv.getSizeInventory() && !s.isEmpty(); i++) {
            ItemStack t = inv.getStackInSlot(i);
            if (t.isEmpty()) { inv.setInventorySlotContents(i, s.copy()); s.setCount(0); }
            else if (ItemStack.areItemsEqual(t, s) && ItemStack.areItemStackTagsEqual(t, s)) { int n = Math.min(s.getCount(), t.getMaxStackSize() - t.getCount()); t.grow(n); s.shrink(n); }
        }
        inv.markDirty();
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    @Override
    public String controlPress(String id, EntityPlayer p) {
        int z = switch (id) { case "zbot" -> 0; case "zing" -> 1; case "zwat" -> 2; case "zcap" -> 3; case "zout" -> 4; case "zrej" -> 5; default -> -1; };
        if (z >= 0) { if (p == null) return "§7Stores are opened by hand"; p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + z, world, pos.getX(), pos.getY(), pos.getZ()); return ""; }
        return super.controlPress(id, p);
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, estop() ? 0 : 1); if (estop()) { started = false; event("E-STOP (" + who(p) + ")"); } return estop() ? "§cLINE E-STOP" : "§aE-stop released - press START"; }
        if (id.equals("s_prod")) {
            if (running()) return "§cStop the line before changing product";
            ctl.set(id, Math.floorMod(ctl.get(id) + 1, ItemBottledDrink.NAMES.length));
            return "§eProduct " + ItemBottledDrink.LABELS[prod()] + (product >= 0 && product != prod() ? " §c- CIP needed before it runs" : "");
        }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "start":
                if (!runKey()) return "§cRUN key is OFF";
                if (estop()) return "§cE-STOP is in";
                if (cip) return "§7CIP in progress";
                if (product >= 0 && product != prod()) return "§cProduct changed - run CIP first";
                if (jam) return "§cCLEAR JAM first"; if (web) return "§cRESET LABELLER first";
                product = prod(); started = true; event("LINE START " + ItemBottledDrink.LABELS[prod()] + " at " + bpm() + " bpm (" + who(p) + ")"); return "§aLine started";
            case "stop": started = false; event("LINE STOP (" + who(p) + ")"); return "§eLine stopped";
            case "cip": {
                if (running()) return "§cStop the line for CIP";
                if (count(2, Items.WATER_BUCKET, -1) < 2) return "§cCIP needs two water buckets in the water store";
                bucket(); bucket(); waterMl = 0; accSugar = 0; accFlav = 0; inCase = 0; cip = true; cipSecs = 30;
                event("CIP started - caustic + rinse (" + who(p) + ")"); PackSounds.play(world, pos, "machine.pump", 0.8f, 1f); return "§eClean-in-place: 30 s";
            }
            case "clrjam": if (!jam) return "§7No jam"; jam = false; event("JAM CLEARED (" + who(p) + ")"); return "§aStar-wheel cleared - START";
            case "rstlbl": if (!web) return "§7Label web is fine"; if (!take(3, Items.PAPER, -1)) return "§cRe-threading needs a paper (label reel)"; web = false; event("LABELLER re-threaded (" + who(p) + ")"); return "§aLabel web re-threaded";
            case "co2cyl": if (!take(3, Items.IRON_INGOT, -1)) return "§cA CO2 cylinder costs an iron ingot (deposit) in the caps + labels store"; co2 = 100; event("CO2 CYLINDER changed (" + who(p) + ")"); return "§aNew CO2 cylinder";
            case "deliver": { int n = deliver(p); return n < 0 ? "§cNo station vending machine within " + Qm8Config.deliverRange + " blocks" : n == 0 ? "§7Nothing delivered (no cases, or the machines are full)" : "§a" + n + " bottles delivered"; }
            case "rcount": good = 0; rejects = 0; cases = 0; giveaway = 0; Arrays.fill(rejBy, 0); delivered = 0; return "§7Counters reset";
            default: return null;
        }
    }

    // ---- screen -------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Food Bottling Line " + tag(), (running() ? "§aRUN " : "§7STOP ") + "§f" + ItemBottledDrink.LABELS[prod()] + " §7" + lastBpm + " bpm", page, "LINE", "FILLER", "QUALITY", "SUPPLIES", "DELIVERY", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("FILL mL", 0x60D0FF, 300, 360, fillSp(), tFill.get()).pen("BPM", 0xFFB020, 0, 140, Double.NaN, tBpm.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Setpoint §f%d mL §7· legal 325-347 mL · product §f%.1f °C §7· CO2 §f%.1f vol%s", fillSp(), prodT, co2Sp(), FIZZY[prod()] && prodT > 6 ? " §c- warm product foams: CHILL" : ""));
                s.line(String.format(Locale.ROOT, "§7Product giveaway (overfill) §f%.1f L §7· water tank §f%.0f mL §7· capper torque §f%s", giveaway / 1000, waterMl, TORQUE[torque()]));
                s.bar("CO2 CYL", co2, 100, co2 < 10 ? Pg.RED : Pg.CYAN, f0(co2) + " %");
                s.button("s_fill", "FILL SP", Pg.BLUE).button("s_co2", "CO2 SP", Pg.CYAN).button("s_torque", "TORQUE", Pg.PURPLE).button("k_chill", "CHILLER", Pg.BLUE).button("co2cyl", "CHANGE CO2", Pg.GREY);
            }
            case 2 -> {
                s.pen("REJECTS /min", 0xFF6060, 0, 60, Double.NaN, tRej.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7Good §f%d §7· rejects §f%d §7(%.1f %%) · cases §f%d", good, rejects, good + rejects == 0 ? 0 : rejects * 100.0 / (good + rejects), cases));
                int mx = 1; for (int v : rejBy) mx = Math.max(mx, v);
                for (int i = 0; i < REJ.length; i++) s.bar(REJ[i], rejBy[i], mx, Pg.RED, rejBy[i] + (i == 0 ? " (washer under 55 °C)" : i == 1 ? " (foaming / low SP)" : i == 3 ? " (torque LOW)" : i == 4 ? " (torque HIGH)" : ""));
                s.button("k_heat", "WASH HEAT", Pg.AMBER).button("s_fill", "FILL SP", Pg.BLUE).button("s_torque", "TORQUE", Pg.PURPLE).button("rcount", "RESET COUNT", Pg.GREY);
            }
            case 3 -> {
                int pr = prod();
                s.bar("BOTTLES", count(0, Items.GLASS_BOTTLE, -1), 18 * 64, Pg.CYAN, count(0, Items.GLASS_BOTTLE, -1) + " empty glass bottles");
                s.bar("WATER", count(2, Items.WATER_BUCKET, -1), 9, Pg.BLUE, count(2, Items.WATER_BUCKET, -1) + " buckets + " + f0(waterMl) + " mL in the tank");
                s.bar("SUGAR", count(1, Items.SUGAR, -1), 64, Pg.WHITE, count(1, Items.SUGAR, -1) + " (" + sugarPer(pr) + " per bottle)");
                if (flavItem(pr) != null) s.bar("FLAVOUR", count(1, flavItem(pr), flavMeta(pr)), 64, Pg.AMBER, count(1, flavItem(pr), flavMeta(pr)) + " " + flavName(pr) + " (" + flavPer(pr) + " per bottle)");
                s.bar("CAPS", caps + 4 * count(3, Items.IRON_NUGGET, -1), 256, Pg.GREY, caps + " in the chute + " + count(3, Items.IRON_NUGGET, -1) + " nuggets");
                s.bar("LABELS", labels + 8 * count(3, Items.PAPER, -1), 256, Pg.GREEN, labels + " on the reel + " + count(3, Items.PAPER, -1) + " paper");
                s.line(starved.isEmpty() ? "§aAll supplies present" : "§c" + starved);
                s.button("s_prod", "PRODUCT", Pg.PURPLE).button("cip", "CIP", Pg.BLUE).button("s_speed", "SPEED", Pg.GREY);
            }
            case 4 -> {
                List<TileVending> vs = vendings(Qm8Config.deliverRange);
                s.line("§7Station vending machines within " + Qm8Config.deliverRange + " blocks: §f" + vs.size() + " §7· delivered §f" + delivered + " bottles" + (autoDeliver() ? " §a(AUTO DELIVER on)" : ""));
                for (TileVending v : vs) {
                    int n = 0, ours = 0; IInventory st = v.storage(0);
                    for (int i = 0; i < st.getSizeInventory(); i++) { ItemStack x = st.getStackInSlot(i); n += x.getCount(); if (x.getItem() == Qm8Registry.drink) ours += x.getCount(); }
                    s.bar(v.getPos().getX() + "," + v.getPos().getZ(), n, 27 * 64, Pg.CYAN, n + " in stock (" + ours + " our drinks) · " + v.gearState());
                }
                s.button("deliver", "DELIVER NOW", Pg.GREEN).button("k_deliv", "AUTO DELIVER", Pg.BLUE);
            }
            case 5 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                int[] col = {Pg.GREY, Pg.GREEN, Pg.AMBER, Pg.RED};
                for (int i = 0; i < 5; i++) {
                    String sub = i == 0 ? f0(washT) + " C" : i == 1 ? (!Float.isNaN(tFill.last()) ? f0(tFill.last()) + " mL" : "-") : i == 2 ? TORQUE[torque()] : i == 3 ? labels + " lbl" : inCase + "/6";
                    s.box(2 + i * 19.6, 14, 16, 16, col[stState[i]], ST[i] + "/" + sub, "");
                    if (i < 4) s.pipe(18 + i * 19.6, 22, 21.6 + i * 19.6, 22, 0x9090A0, running() && stState[i] == 1);
                }
                s.box(2, 36, 30, 10, Pg.BLUE, "IN: " + count(0, Items.GLASS_BOTTLE, -1) + " BOTTLES", "zbot");
                s.box(68, 36, 30, 10, Pg.PURPLE, "OUT: " + cases + " CASES", "zout");
                s.box(35, 36, 30, 10, starved.isEmpty() ? Pg.GREEN : Pg.RED, starved.isEmpty() ? (running() ? "RUNNING" : "STOPPED") : starved, "");
                s.pen("BPM", 0xFFB020, 0, 140, bpm(), tBpm.get()).span("last 4 min");
                s.line(String.format(Locale.ROOT, "§7%s · SP %d bpm · actual §f%d §7· good §f%d §7· rejects §f%d §7· washer §f%.0f °C §7· product §f%.0f °C", ItemBottledDrink.LABELS[prod()], bpm(), lastBpm, good, rejects, washT, prodT));
                s.button("start", "START", Pg.GREEN).button("stop", "STOP", Pg.RED).button("s_speed", "SPEED", Pg.BLUE).button("clrjam", "CLEAR JAM", Pg.AMBER).button("rstlbl", "RESET LABEL", Pg.AMBER)
                        .button("cip", "CIP", Pg.CYAN).button("s_prod", "PRODUCT", Pg.PURPLE).button("deliver", "DELIVER", Pg.GREEN).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        for (int i = 0; i < 6; i++) t.setTag("inv" + i, TileFurniture.save(inv[i]));
        t.setBoolean("on", started); t.setBoolean("jam", jam); t.setBoolean("web", web); t.setBoolean("cip", cip); t.setInteger("cipS", cipSecs); t.setInteger("prod", product);
        t.setInteger("inCase", inCase); t.setInteger("good", good); t.setInteger("rej", rejects); t.setInteger("cases", cases); t.setInteger("caps", caps); t.setInteger("labels", labels);
        t.setDouble("washT", washT); t.setDouble("prodT", prodT); t.setDouble("water", waterMl); t.setDouble("co2", co2); t.setDouble("aS", accSugar); t.setDouble("aF", accFlav); t.setDouble("give", giveaway);
        t.setIntArray("rejBy", rejBy); t.setInteger("deliv", delivered);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        for (int i = 0; i < 6; i++) TileFurniture.load(inv[i], t.getCompoundTag("inv" + i));
        started = t.getBoolean("on"); jam = t.getBoolean("jam"); web = t.getBoolean("web"); cip = t.getBoolean("cip"); cipSecs = t.getInteger("cipS"); product = t.hasKey("prod") ? t.getInteger("prod") : -1;
        inCase = t.getInteger("inCase"); good = t.getInteger("good"); rejects = t.getInteger("rej"); cases = t.getInteger("cases"); caps = t.getInteger("caps"); labels = t.getInteger("labels");
        washT = t.hasKey("washT") ? t.getDouble("washT") : 20; prodT = t.hasKey("prodT") ? t.getDouble("prodT") : 18; waterMl = t.getDouble("water"); co2 = t.hasKey("co2") ? t.getDouble("co2") : 100;
        accSugar = t.getDouble("aS"); accFlav = t.getDouble("aF"); giveaway = t.getDouble("give");
        int[] r = t.getIntArray("rejBy"); if (r.length == REJ.length) System.arraycopy(r, 0, rejBy, 0, r.length); delivered = t.getInteger("deliv");
    }

    /** the filler maths without a world */
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        Random r = new Random(5);
        int under = 0, over = 0, n = 20000;
        for (int i = 0; i < n; i++) { double l = 330 + r.nextGaussian() * 2.2; if (l < 325) under++; if (l > 347) over++; }
        if (under > n * 0.03) bad.add("330 mL setpoint underfills " + under * 100 / n + " % (want < 3 %)");
        if (over > 0) bad.add("330 mL setpoint overfills past 347");
        double foamCold = Math.max(0, (4 - 6) * (3.0 - 2.0) * 1.6), foamWarm = Math.max(0, (18 - 6) * (4.0 - 2.0) * 1.6);
        if (foamCold != 0 || foamWarm < 20) bad.add("foaming: chilled product should not foam, warm 4-vol soda should");
        if (sugarPer(0) != 0 || flavItem(3) != Items.APPLE) bad.add("recipe table");
        return bad;
    }
}
