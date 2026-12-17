package com.dogpound.railmap.industry;

import com.dogpound.railmap.settings.ISettingsHolder;
import com.dogpound.railmap.settings.Setting;
import com.dogpound.railmap.settings.SettingsStore;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One industry: a stockpile (slots 0-8 take deliveries, 9-17 hold what it makes) plus a production
 * cycle. Loading Silos / Unloading Pits, hoppers and any mod's pipes reach the stockpile through the
 * normal item capability: they can only put in what the industry uses and only take out what it makes.
 */
@net.minecraftforge.fml.common.Optional.Interface(iface = "nl.melonstudios.create.tileentity.IDisplaySource", modid = "create")
public class TileIndustry extends TileEntity implements ITickable, ISettingsHolder, IndustryLink.Endpoint,
        com.dogpound.railmap.controls.IControlled, com.dogpound.railmap.wire.IWiredGear, com.dogpound.railmap.block.IFurniture, nl.melonstudios.create.tileentity.IDisplaySource {
    @Override public String displayText() { return com.dogpound.railmap.wire.IWiredMachine.display(this); }   // 12-12: Create Display Link
    private IndustryKind kind = IndustryKind.COAL_MINE;
    final SettingsStore cfg = new SettingsStore(this);
    final ItemStackHandler stock = new ItemStackHandler(18) {
        @Override protected void onContentsChanged(int slot) { markDirty(); }
    };
    long fe, produced, consumed, cycles, prosperity;
    private int progress;
    String status = "starting up";
    // ---- the full-size plant (phase 1): its desk's live controls, 12 V SigBus terminal and mains; unused while compact ----
    final com.dogpound.railmap.controls.ControlState ctl = new com.dogpound.railmap.controls.ControlState();
    final com.dogpound.railmap.wire.Terminal term = new com.dogpound.railmap.wire.Terminal();
    final com.dogpound.railmap.big.BigMains bigMains = new com.dogpound.railmap.big.BigMains();
    // ---- R3: a power station / HVDC converter with a grid terminal (null for every other industry) ----
    Station station;
    Hvdc hvdc;
    private boolean gridLive;
    private boolean aFeed, aFull, aFe;
    private int tick;

    public TileIndustry() { }
    public TileIndustry(IndustryKind k) { kind = k; unit(); }

    /** R3: make the station / converter engine this kind needs */
    private void unit() {
        if (kind.station() && station == null) station = new Station(this);
        if (kind == IndustryKind.HVDC_STATION && hvdc == null) hvdc = new Hvdc(this);
    }

    /** R3: for the SCADA hub */
    public Station station() { return station; }
    public Hvdc hvdc() { return hvdc; }
    public boolean gridLive() { return gridLive; }

    public IndustryKind kind() { return kind; }

    // ---- every loaded industry, per dimension (freight contracts pair producers with consumers) ----
    public static final java.util.Map<Integer, java.util.Set<Long>> LOADED = new java.util.concurrent.ConcurrentHashMap<>();
    @Override public void onLoad() { if (world != null && !world.isRemote) { LOADED.computeIfAbsent(world.provider.getDimension(), d -> java.util.concurrent.ConcurrentHashMap.newKeySet()).add(pos.toLong()); IndustryLink.register(this); } }
    @Override public void invalidate() {
        super.invalidate(); forget();
        if (world != null && !world.isRemote) for (String k : new String[]{"feed", "full", "fe"}) com.dogpound.railmap.alarm.AlarmManager.get(world).clear("industry:" + pos.toLong() + ":" + k);
    }
    @Override public void onChunkUnload() { forget(); }
    private void forget() { if (world != null && !world.isRemote && LOADED.containsKey(world.provider.getDimension())) LOADED.get(world.provider.getDimension()).remove(pos.toLong()); IndustryLink.forget(this); }

    // ---- the railway sees it as an endpoint (IndustryLink) ----------------------------------------------------------
    @Override public String endpointName() { return world == null ? kind.id : label(); }

    @Override
    public List<ItemStack> makes() {
        List<ItemStack> l = new ArrayList<>();
        for (String o : kind.out) { ItemStack s = spec(o); if (!s.isEmpty()) { s.setCount(Math.max(1, stockOf(s, true))); l.add(s); } }
        return l;
    }

    /** an input below 64 in the yard is a shortage (the town only while it is supplied at all) */
    @Override
    public List<ItemStack> wants() {
        List<ItemStack> l = new ArrayList<>();
        if (!cfg.bool("on")) return l;
        for (String in : kind.in) {
            ItemStack s = spec(in);
            if (s.isEmpty()) continue;
            int have = stockOf(s, false);
            if (have < 16) { s.setCount(64 - have); l.add(s); }
        }
        return l;
    }

    @Override public String endpointState() { return !cfg.bool("on") ? "OFF" : status.startsWith("waiting") ? "NO FEED" : status.startsWith("stockpile full") ? "YARD FULL" : status.startsWith("no power") ? "NO POWER" : "RUNNING"; }

    // ---- item specs "modid:item:meta:count" ------------------------------------------------------
    public static ItemStack spec(String s) {
        String[] p = s.split(":");
        Item it = Item.REGISTRY.getObject(new ResourceLocation(p[0], p[1]));
        return it == null ? ItemStack.EMPTY : new ItemStack(it, Integer.parseInt(p[3]), Integer.parseInt(p[2]));
    }

    public boolean accepts(ItemStack s) {
        for (String in : kind.in) { ItemStack w = spec(in); if (!w.isEmpty() && w.isItemEqual(s)) return true; }
        return false;
    }

    private int countOf(ItemStack w, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) if (stock.getStackInSlot(i).isItemEqual(w)) n += stock.getStackInSlot(i).getCount();
        return n;
    }

    private void take(ItemStack w, int n, int from, int to) {
        for (int i = from; i < to && n > 0; i++) {
            if (!stock.getStackInSlot(i).isItemEqual(w)) continue;
            n -= stock.extractItem(i, n, false).getCount();
        }
    }

    /** put into the output slots; false if it doesn't all fit (nothing is put then) */
    private boolean give(List<ItemStack> outs) {
        for (ItemStack o : outs) {
            ItemStack rest = o.copy();
            for (int i = 9; i < 18 && !rest.isEmpty(); i++) rest = stock.insertItem(i, rest, true);
            if (!rest.isEmpty()) return false;
        }
        for (ItemStack o : outs) {
            ItemStack rest = o.copy();
            for (int i = 9; i < 18 && !rest.isEmpty(); i++) rest = stock.insertItem(i, rest, false);
        }
        return true;
    }

    // ---- production -------------------------------------------------------------------------------
    @Override
    public void update() {
        if (world != null && !world.isRemote && world.getTotalWorldTime() % 200 == 0) onLoad();   // placed this session: make sure it is known (a set add is cheap)
        if (world == null || world.isRemote) return;
        if (kind.grid() && bigMains.formed(this)) {                    // R3: a station / converter on the grid: its own engine
            boolean ch = term.tick(world, pos, wiredName());
            ch |= bigMains.tick(this, term, wiredName(), 20);
            if ((world.getTotalWorldTime() + (pos.toLong() & 15)) % 20 == 0) {   // (not `tick`: the old path below counts it too)
                unit();
                gridLive = station != null ? station.second() : hvdc.second();
                if (gridLive) ch |= refreshGrid();
            }
            if (ch) controlsChanged();
            if (gridLive) return;
        }
        if (bigMains.formed(this)) {                                   // full size: 12 V + mains + E-stop gate the works
            boolean ch = term.tick(world, pos, wiredName());
            ch |= bigMains.tick(this, term, wiredName(), live() && cfg.bool("on") ? 20 : 0);
            if (++tick % 10 == 0) ch |= refresh();
            if (ch) controlsChanged();
            if (!term.powered()) { status = "no 12 V control supply"; return; }
            if (!bigMains.ok(this)) { status = "no mains - " + bigMains.what(this); return; }
            if (ctl.get("m_estop") == 1) { status = "E-STOP - release it to restart"; return; }
        }
        if (kind == IndustryKind.POWER_STATION && !gridLive) pushPower();
        if (!cfg.bool("on")) { status = "switched off"; return; }
        double speed = cfg.num("speed") / 100.0;
        if (kind == IndustryKind.FARM) speed *= world.isDaytime() ? 1.5 : 0.4;
        if (++progress < kind.cycle * 20 / Math.max(0.1, speed)) return;
        progress = 0;
        cycle();
        markDirty();
    }

    private void cycle() {
        int outCount = 0;
        for (int i = 9; i < 18; i++) outCount += stock.getStackInSlot(i).getCount();
        if (!kind.out.equals(new String[0]) && kind.out.length > 0 && outCount >= cfg.num("cap")) { status = "stockpile full - waiting for a train to collect"; return; }
        // inputs
        List<ItemStack> needs = new ArrayList<>();
        for (String s : kind.in) needs.add(spec(s));
        if (kind.anyInput()) {
            long value = 0;
            for (ItemStack w : needs) {
                int have = countOf(w, 0, 9);
                if (have < w.getCount()) continue;
                take(w, w.getCount(), 0, 9);
                consumed += w.getCount();
                value += w.getCount() * 3L;
            }
            if (value == 0) { prosperity = Math.max(0, prosperity - 1); status = "no goods delivered - the town is waiting"; return; }
            prosperity += value;
            cycles++;
            status = "supplied - town population " + population();
            return;
        }
        for (ItemStack w : needs) if (countOf(w, 0, 9) < w.getCount()) { status = "waiting for " + w.getCount() + " " + w.getDisplayName(); return; }
        if (kind.needsFE > 0 && cfg.bool("power") && fe < kind.needsFE) { status = "no power - wire it to the grid or any mod's cables (" + kind.needsFE + " FE per cycle)"; return; }
        List<ItemStack> outs = new ArrayList<>();
        for (String s : kind.out) outs.add(spec(s));
        if (!outs.isEmpty() && !give(outs)) { status = "stockpile full - waiting for a train to collect"; return; }
        for (ItemStack w : needs) { take(w, w.getCount(), 0, 9); consumed += w.getCount(); }
        if (kind.needsFE > 0 && cfg.bool("power")) fe -= kind.needsFE;
        if (kind.makesFE > 0) fe = Math.min(200_000, fe + kind.makesFE);
        for (ItemStack o : outs) produced += o.getCount();
        cycles++;
        status = kind.makesFE > 0 ? "burning coal - generating" : "working";
    }

    public long population() {
        long base = 100 + prosperity / 10;
        if (world == null || world.isRemote || kind != IndustryKind.TOWN_MARKET || !com.dogpound.railmap.biz.BizConfig.enabled) return base;
        return com.dogpound.railmap.biz.BizData.get(world).towns.marketPop(world, pos, base);   // #13: a market's town lives and grows
    }

    /** how many of an item the industry holds: its finished goods (output) or its deliveries (input) - markets read this */
    public int stockOf(ItemStack w, boolean output) { return countOf(w, output ? 9 : 0, output ? 18 : 9); }

    private void pushPower() {
        int rate = cfg.num("exportRate");
        for (EnumFacing f : EnumFacing.values()) {
            if (fe <= 0) return;
            TileEntity te = world.getTileEntity(pos.offset(f));
            if (te == null || !te.hasCapability(CapabilityEnergy.ENERGY, f.getOpposite())) continue;
            IEnergyStorage e = te.getCapability(CapabilityEnergy.ENERGY, f.getOpposite());
            if (e == null || !e.canReceive()) continue;
            fe -= e.receiveEnergy((int) Math.min(rate, fe), false);
        }
    }

    // ---- capabilities: the stockpile and the power connection ---------------------------------------
    private final IItemHandler face = new IItemHandler() {
        @Override public int getSlots() { return 18; }
        @Override public ItemStack getStackInSlot(int slot) { return stock.getStackInSlot(slot); }
        @Override public ItemStack insertItem(int slot, ItemStack s, boolean sim) {
            if (slot >= 9 || !accepts(s)) return s;
            return stock.insertItem(slot, s, sim);
        }
        @Override public ItemStack extractItem(int slot, int n, boolean sim) {
            if (slot < 9) return ItemStack.EMPTY;
            return stock.extractItem(slot, n, sim);
        }
        @Override public int getSlotLimit(int slot) { return 64; }
    };

    private final IEnergyStorage energy = new IEnergyStorage() {
        @Override public int receiveEnergy(int max, boolean sim) {
            if (!canReceive()) return 0;
            int in = (int) Math.max(0, Math.min(max, 100_000 - fe));
            if (!sim) fe += in;
            return in;
        }
        @Override public int extractEnergy(int max, boolean sim) {
            if (!canExtract()) return 0;
            int out = (int) Math.min(max, fe);
            if (!sim) fe -= out;
            return out;
        }
        @Override public int getEnergyStored() { return (int) Math.min(Integer.MAX_VALUE, fe); }
        @Override public int getMaxEnergyStored() { return kind.makesFE > 0 ? 200_000 : 100_000; }
        @Override public boolean canExtract() { return kind.makesFE > 0; }
        @Override public boolean canReceive() { return kind.needsFE > 0; }
    };

    @Override
    public boolean hasCapability(Capability<?> cap, EnumFacing f) {
        if (cap == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return true;
        if (cap == net.minecraftforge.fluids.capability.CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY && kind == IndustryKind.GAS_STATION) return true;
        if (cap == CapabilityEnergy.ENERGY && (kind.needsFE > 0 || kind.makesFE > 0)) return true;
        return super.hasCapability(cap, f);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getCapability(Capability<T> cap, EnumFacing f) {
        if (cap == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return (T) face;
        if (cap == net.minecraftforge.fluids.capability.CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY && kind == IndustryKind.GAS_STATION) { unit(); return (T) station.tank; }
        if (cap == CapabilityEnergy.ENERGY && (kind.needsFE > 0 || kind.makesFE > 0)) return (T) energy;
        return super.getCapability(cap, f);
    }

    public int comparator() {
        int n = 0;
        for (int i = 9; i < 18; i++) n += stock.getStackInSlot(i).getCount();
        return Math.min(15, n * 15 / Math.max(1, cfg.num("cap")));
    }

    public String statusLine() {
        return "§b" + label() + " §7· " + status + (kind.needsFE > 0 || kind.makesFE > 0 ? String.format(Locale.ROOT, " · %,d FE", fe) : "");
    }

    public String label() {
        return new ItemStack(world.getBlockState(pos).getBlock()).getDisplayName();
    }

    // ---- Settings Console ------------------------------------------------------------------------------
    @Override public String settingsTitle() { return world == null ? "Industry" : label(); }

    @Override
    public List<Setting> settingDefs() {
        List<Setting> l = new ArrayList<>();
        unit();
        if (station != null) station.settings(l);
        if (hvdc != null) hvdc.settings(l);
        l.add(Setting.bool("Production", "on", "Working", "", true));
        l.add(Setting.num("Production", "speed", "Production rate", "", 100, 10, 400, 10, "%"));
        if (kind.out.length > 0)
            l.add(Setting.num("Production", "cap", "Stop when the stockpile holds", "Keeps the yard from overflowing until a train collects", 384, 16, 576, 16, "items"));
        if (kind.needsFE > 0)
            l.add(Setting.bool("Production", "power", "Needs electricity", "Realistic: the works stop without " + kind.needsFE + " FE per cycle from the grid / any mod's cables", true));
        if (kind.makesFE > 0)
            l.add(Setting.num("Production", "exportRate", "Send out per tick", "Into the Grid Intake or any mod's cables touching it", 4000, 100, 100_000, 100, "FE/t"));
        if (world != null && !world.isRemote) {
            l.add(Setting.info("Status", "Now", status));
            l.add(Setting.info("Status", "Needs", kind.in.length == 0 ? "nothing - it's a primary producer" : String.join(", ", names(kind.in))));
            l.add(Setting.info("Status", "Makes", kind.makesFE > 0 ? kind.makesFE + " FE per coal" : kind.out.length == 0 ? "a bigger, happier town" : String.join(", ", names(kind.out))));
            for (Map.Entry<String, Integer> e : stockLines().entrySet()) l.add(Setting.info("Stockpile", e.getKey(), String.valueOf(e.getValue())));
            l.add(Setting.info("Totals", "Produced / consumed", produced + " / " + consumed));
            if (kind.needsFE > 0 || kind.makesFE > 0) l.add(Setting.info("Totals", "Energy stored", String.format(Locale.ROOT, "%,d FE", fe)));
            if (kind == IndustryKind.TOWN_MARKET) l.add(Setting.info("Totals", "Population", String.valueOf(population())));
        }
        return l;
    }

    private static List<String> names(String[] specs) {
        List<String> out = new ArrayList<>();
        for (String s : specs) { ItemStack w = spec(s); out.add(w.getCount() + " " + w.getDisplayName()); }
        return out;
    }

    private Map<String, Integer> stockLines() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < 18; i++) {
            ItemStack s = stock.getStackInSlot(i);
            if (!s.isEmpty()) m.merge(s.getDisplayName(), s.getCount(), Integer::sum);
        }
        if (m.isEmpty()) m.put("(empty)", 0);
        return m;
    }

    @Override public SettingsStore settings() { return cfg; }
    @Override public void onSettingsChanged(String key) { markDirty(); if (key.equals("on") || key.isEmpty()) { ctl.set("k_run", cfg.bool("on") ? 1 : 0); controlsChanged(); } }

    // ---- the full-size plant's controls (ids: tools/gen_big_p1 industry desks) ------------------------------------
    private boolean live() { return term.powered() && bigMains.ok(this); }

    /** R3: the desk of a station / converter */
    private boolean refreshGrid() {
        java.util.Map<String, Integer> was = new java.util.HashMap<>(ctl.vals);
        java.util.Map<String, String> wasT = new java.util.HashMap<>(ctl.texts);
        ctl.set("pwr", term.powered() ? 1 : 0); ctl.set("sup", bigMains.ok(this) ? 1 : 0);
        if (station != null) station.panel(); else hvdc.panel();
        ctl.set("k_run", cfg.bool("on") ? 1 : 0);
        if (ctl.get("lamptest") == 1 && world.getTotalWorldTime() - ctl.pressAt > 60) ctl.set("lamptest", 0);
        return !was.equals(ctl.vals) || !wasT.equals(ctl.texts);
    }

    /** lamps, displays and gauges; true when anything changed */
    private boolean refresh() {
        java.util.Map<String, Integer> was = new java.util.HashMap<>(ctl.vals);
        java.util.Map<String, String> wasT = new java.util.HashMap<>(ctl.texts);
        boolean on = cfg.bool("on"), run = endpointState().equals("RUNNING") && live() && ctl.get("m_estop") == 0;
        boolean feed = on && status.startsWith("waiting"), full = on && status.startsWith("stockpile full"), fes = on && status.startsWith("no power");
        ctl.set("k_run", on ? 1 : 0);
        ctl.set("pwr", term.powered() ? 1 : 0); ctl.set("sup", bigMains.ok(this) ? 1 : 0);
        ctl.set("runl", run ? 1 : 0); ctl.set("feedl", feed ? 1 : 0); ctl.set("fulll", full ? 1 : 0); ctl.set("fel", fes ? 1 : 0); ctl.set("offl", on ? 0 : 1);
        ctl.set("alarml", feed || full || fes || !bigMains.ok(this) || term.fail != null ? 1 : 0);
        int in = 0, out = 0;
        for (int i = 0; i < 9; i++) in += stock.getStackInSlot(i).getCount();
        for (int i = 9; i < 18; i++) out += stock.getStackInSlot(i).getCount();
        double speed = Math.max(0.1, cfg.num("speed") / 100.0);
        ctl.set("g_prog", (int) Math.min(100, progress * 100 / Math.max(1, kind.cycle * 20 / speed)));
        ctl.set("g_in", Math.min(100, in * 100 / 576)); ctl.set("g_out", Math.min(100, out * 100 / Math.max(1, cfg.num("cap"))));
        long feMax = kind.makesFE > 0 ? 200_000 : 100_000;
        ctl.set("g_fe", (int) Math.min(100, fe * 100 / feMax));
        String st = endpointState();
        if (term.fail != null && !term.burnt) st = term.failText(); else if (!live()) st = term.powered() ? (term.tripped ? "BREAKER OPEN" : "NO MAINS") : "NO 12 V"; else if (ctl.get("m_estop") == 1) st = "E-STOP";
        ctl.texts.put("d_state", st); ctl.texts.put("d_made", String.valueOf(produced)); ctl.texts.put("d_used", String.valueOf(consumed));
        ctl.texts.put("d_in", String.valueOf(in)); ctl.texts.put("d_out", String.valueOf(out)); ctl.texts.put("d_fe", String.valueOf(fe)); ctl.texts.put("d_cyc", String.valueOf(cycles));
        if (ctl.get("lamptest") == 1 && world.getTotalWorldTime() - ctl.pressAt > 60) ctl.set("lamptest", 0);
        alarm("feed", feed, aFeed, "waiting for deliveries (" + status + ")"); aFeed = feed;
        alarm("full", full, aFull, "yard full - send a train to collect"); aFull = full;
        alarm("fe", fes, aFe, "short of electricity (" + kind.needsFE + " FE a cycle)"); aFe = fes;
        return !was.equals(ctl.vals) || !wasT.equals(ctl.texts);
    }

    private void alarm(String k, boolean now, boolean before, String text) {
        String key = "industry:" + pos.toLong() + ":" + k;
        if (now && !before) com.dogpound.railmap.alarm.AlarmManager.get(world).raise(world, key, com.dogpound.railmap.alarm.AlarmManager.Cat.FREIGHT,
                com.dogpound.railmap.alarm.AlarmManager.Sev.MINOR, label() + ": " + text, pos, true);
        else if (!now && before) com.dogpound.railmap.alarm.AlarmManager.get(world).clear(key);
    }

    @Override public com.dogpound.railmap.controls.ControlState controls() { return ctl; }
    @Override public void controlsChanged() { markDirty(); if (world != null && !world.isRemote) { IBlockState s = world.getBlockState(pos); world.notifyBlockUpdate(pos, s, s, 3); } }
    @Override public com.dogpound.railmap.controls.Layout layout() { return com.dogpound.railmap.big.Big.layout(this); }

    private static boolean mechanical(String id) { return id.startsWith("k_") || id.startsWith("s_") || id.startsWith("m_") || id.equals("zin") || id.equals("zout"); }

    @Override
    public int controlValue(String id) {
        if (mechanical(id)) return ctl.get(id);
        if (!term.powered()) return 0;
        if (ctl.get("lamptest") == 1) return Math.max(1, ctl.get(id));
        return ctl.get(id);
    }

    @Override public String ptext(String key) { return term.powered() ? term.glitch(ctl.text(key), world) : ""; }

    @Override
    public String controlPress(String id, net.minecraft.entity.player.EntityPlayer who) {
        if (gridLive && (id.equals("start") || id.equals("stop"))) {   // R3: start / stop the unit (DEBLOCK / BLOCK a converter)
            boolean battery = station != null && station.type == Station.Type.HYDRO;   // a hydro's own station battery: works with the grid dead
            if (!battery && !term.powered()) return "§cDead - no control power (no 480 V auxiliaries and no 12 V on the Control Port)";
            String w = who == null ? "remote" : who.getName();
            return id.equals("start") ? (station != null ? station.start(w) : hvdc.start(w)) : (station != null ? station.stop(w) : hvdc.stop(w));
        }
        switch (id) {
            case "zin": case "zout": {
                if (who == null) return "§7That is opened by hand";
                who.openGui(com.dogpound.railmap.RailMap.instance, com.dogpound.railmap.RailMap.GUI_OFFICE_STORE + (id.equals("zin") ? 0 : 1), world, pos.getX(), pos.getY(), pos.getZ());
                return "";
            }
            case "k_run": {
                boolean on = !cfg.bool("on");
                cfg.set("on", String.valueOf(on)); ctl.set("k_run", on ? 1 : 0); markDirty();
                com.dogpound.railmap.alarm.Recorder.event(world, label() + (on ? " switched ON" : " switched OFF") + " at the desk");
                return on ? "§aWorks ON" : "§eWorks OFF";
            }
            case "m_estop": {
                boolean set = ctl.get("m_estop") == 0;
                com.dogpound.railmap.alarm.Recorder.event(world, label() + (set ? " E-STOP pressed" : " E-STOP released"));
                return null;                                            // the mushroom latches / releases itself
            }
            default:
        }
        if (mechanical(id)) return null;
        if (!term.powered()) return "§cDead - no 12 V";
        if (id.equals("test")) { ctl.set("lamptest", 1); ctl.pressAt = world.getTotalWorldTime(); return "§7Lamp test"; }
        if (!bigMains.ok(this)) return "§cNo mains (" + bigMains.what(this) + ")";
        switch (id) {
            case "start":
                if (ctl.get("m_estop") == 1) return "§cE-STOP is in - release it first";
                cfg.set("on", "true"); ctl.set("k_run", 1); markDirty();
                com.dogpound.railmap.alarm.Recorder.event(world, label() + " started");
                return "§aStarted";
            case "stop":
                cfg.set("on", "false"); ctl.set("k_run", 0); markDirty();
                com.dogpound.railmap.alarm.Recorder.event(world, label() + " stopped");
                return "§eStopped";
            case "ack": {
                String pre = "industry:" + pos.toLong() + ":";
                com.dogpound.railmap.alarm.AlarmManager am = com.dogpound.railmap.alarm.AlarmManager.get(world);
                for (com.dogpound.railmap.alarm.AlarmManager.Alarm a : am.all()) if (a.key.startsWith(pre) && !a.acked) am.ack(a.id, who == null ? "console" : who.getName());
                return "§7Alarms acknowledged";
            }
            case "screen":
                if (who instanceof net.minecraft.entity.player.EntityPlayerMP mp) com.dogpound.railmap.RailMap.NETWORK.sendTo(com.dogpound.railmap.network.PacketSettings.data(this), mp);
                return "";
            default: return null;
        }
    }

    // ---- 12 V SigBus terminal: the console's WIRED page, Control Buttons, instruments ----
    @Override public com.dogpound.railmap.wire.Terminal term() { return term; }
    @Override public void gearChanged() { controlsChanged(); }
    @Override public String gearState() { return endpointState(); }
    @Override public void gearInfo(Map<String, Object> m) { m.put("mains", bigMains.what(this)); m.put("status", status); }
    @Override public String wiredName() { return world == null ? kind.id : label(); }
    @Override public com.dogpound.railmap.grid.Panel wiredPanel() { return layout().all; }
    @Override public String wiredPress(String id, String who) { return com.dogpound.railmap.controls.IControlled.operate(this, id, null); }
    @Override public int wiredState(String id) { return controlValue(id); }

    // ---- the IN / OUT bays (zones zin / zout): the stockpile's two halves as chests ----
    @Override public net.minecraft.inventory.IInventory storage(int k) { return k == 0 ? new StockView(this, stock, 0, "Deliveries") : k == 1 ? new StockView(this, stock, 9, "Output") : null; }
    @Override public String storeName(int k) { return k == 0 ? "Deliveries" : "Output"; }
    @Override public int storeSize(int k) { return 9; }
    /** the stockpile was never dropped when an industry was broken: unchanged */
    @Override public void dropAll() {}

    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public net.minecraft.network.play.server.SPacketUpdateTileEntity getUpdatePacket() { return new net.minecraft.network.play.server.SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(net.minecraft.network.NetworkManager n, net.minecraft.network.play.server.SPacketUpdateTileEntity p) { readFromNBT(p.getNbtCompound()); }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        super.writeToNBT(t);
        t.setString("kind", kind.name());
        t.setTag("stock", stock.serializeNBT());
        t.setLong("fe", fe); t.setLong("produced", produced); t.setLong("consumed", consumed);
        t.setLong("cycles", cycles); t.setLong("prosperity", prosperity);
        t.setInteger("progress", progress); t.setString("status", status);
        cfg.write(t);
        ctl.write(t); term.write(t); bigMains.write(t);
        if (station != null) station.write(t);
        if (hvdc != null) hvdc.write(t);
        return t;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        super.readFromNBT(t);
        try { kind = IndustryKind.valueOf(t.getString("kind")); } catch (IllegalArgumentException ignored) { }
        stock.deserializeNBT(t.getCompoundTag("stock"));
        fe = t.getLong("fe"); produced = t.getLong("produced"); consumed = t.getLong("consumed");
        cycles = t.getLong("cycles"); prosperity = t.getLong("prosperity");
        progress = t.getInteger("progress"); status = t.getString("status");
        cfg.read(t);
        ctl.read(t); term.read(t); bigMains.read(t);
        unit();
        if (station != null) station.read(t);
        if (hvdc != null) hvdc.read(t);
    }
}
