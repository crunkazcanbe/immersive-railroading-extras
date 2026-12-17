package com.dogpound.railmap.qm8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.PacketDcs7;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.incident.TileFirePanel;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.track.TileSmokeDetector;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import java.util.*;

/**
 * Factory Fire + Gas Safety Panel (batch 8 F #24): the F+G control cabinet of a factory - zone mimic, voting logic,
 * executive actions and the fire water system.
 * <ul>
 *   <li>ZONES: every F+G detector within 48 blocks belongs to the plant it watches; tunnel smoke detectors in reach
 *   count as smoke heads. VOTE 1ooN / 2ooN: one head in alarm = PRE-ALARM (2ooN), the vote met = FIRE CONFIRMED.</li>
 *   <li>FIRE: (AUTO key) the zone's plants TRIP (stopped and held until RESET), the nearby Fire Alarm & Suppression
 *   Panel goes to FIRE (its incident, feeder isolation and evacuation follow), then after a 10 s pre-discharge (ABORT
 *   switch holds it, RELEASE mushroom fires it by hand) the zone's agent discharges: SPRINKLER (6 blocks round each
 *   detector in alarm), DELUGE (12 blocks round every detector of the zone) or FOAM (deluge reach, smothers the gas
 *   leaks too, takes a slime ball of foam concentrate). It really puts out fire blocks and burning things - as long as
 *   there is water in the tank (water buckets) and pressure on the fire main: the electric fire pump on the 480 V
 *   supply, or the DIESEL fire pump (coal / charcoal in its day tank) when the mains is down.</li>
 *   <li>GAS: running gas plants (refinery, coke oven, electrolyser, tank car stations, oil press) spring leaks now and
 *   then (config). LOW 20 % LEL = alarm + extract fans; HIGH 40 % LEL = ESD: the zone's gas plants trip, which
 *   isolates the leak. DRILL (engineer key) starts a simulated leak at the selected zone's plant.</li>
 * </ul>
 * The panel runs on its 12 V supply (it has batteries); the mains only drives the electric fire pump and fans.
 * Alarms: FIRE (critical), GAS HIGH / LOW, PRE-ALARM, DETECTOR FAULT / INHIBITED, LOW WATER, NO FIRE MAIN PRESSURE.
 */
public class TileFgPanel extends DcsTile implements IFurniture {
    static final String[] STORES = {"Fire water tank (water buckets)", "Diesel fire pump day tank (coal / charcoal)", "Foam concentrate (slime balls)"};
    static final int[] SIZES = {18, 9, 9};
    static final String[] AGENT = {"SPRINKLER", "DELUGE", "FOAM"};
    static final String[] ZST = {"NORMAL", "PRE-ALARM", "FIRE", "PRE-DISCHARGE", "DISCHARGING", "GAS LOW", "GAS HIGH", "FAULT"};
    static final int RANGE = 48;

    static final class Zone {
        long key; String name = ""; int state, countdown, dischSecs; boolean tripped, latched, extNotified;
        int flame, heat, smoke, gasLo, gasHi, heads, faults; double maxLel, maxHeat;
        final List<TileFgDetector> dets = new ArrayList<>();
        final List<BlockPos> smokes = new ArrayList<>();
    }

    static final class Leak { long plant; double rate; boolean isolated, drill; }

    final InventoryBasic[] inv = new InventoryBasic[3];
    final Map<Long, Zone> zones = new LinkedHashMap<>();
    final List<Leak> leaks = new ArrayList<>();
    final Set<Long> latchedZones = new HashSet<>(), trippedPlants = new HashSet<>(), bigTripped = new HashSet<>();
    int sel, water = 60, fuel, burnSecs;
    double mainBar = 8;
    /** 12-11: can a sprinkler head on this panel's fire main flow? (draws the tank down) */
    public boolean feedSprinkler() { if (mainBar < 3 || water <= 0) return false; if (world.rand.nextInt(4) == 0) water--; return true; }
    boolean vent, silenced, dieselRun, pumpRun;
    final Trend tLel = new Trend(240), tHeat = new Trend(240), tMain = new Trend(240);

    public TileFgPanel() { super(new Supply(Elec.Level.AC480)); for (int i = 0; i < 3; i++) { inv[i] = new InventoryBasic(STORES[i], true, SIZES[i]); inv[i].addInventoryChangeListener(x -> markDirty()); } }

    @Override public IInventory storage(int k) { return k >= 0 && k < 3 ? inv[k] : null; }
    @Override public String storeName(int k) { return STORES[k]; }
    @Override public int storeSize(int k) { return SIZES[k]; }
    @Override public void dropAll() { for (InventoryBasic i : inv) InventoryHelper.dropInventoryItems(world, pos, i); }

    boolean auto() { return ctl.get("k_auto") == 0; }                 // key positions AUTO / MAN: a new panel starts in AUTO
    boolean eng() { return ctl.get("k_eng") == 1; }
    boolean abort() { return ctl.get("s_abort") == 1; }
    int agent() { return Math.floorMod(ctl.get("s_agent"), AGENT.length); }
    int vote() { return ctl.get("s_vote") == 0 ? 2 : 1; }            // positions 2ooN / 1ooN
    List<Zone> zl() { return new ArrayList<>(zones.values()); }
    Zone selZone() { List<Zone> l = zl(); return l.isEmpty() ? null : l.get(Math.floorMod(sel, l.size())); }

    /** the nearest panel within 48 blocks */
    public static TileFgPanel of(World w, BlockPos p) {
        TileFgPanel best = null; double d = (double) RANGE * RANGE;
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) if (t instanceof TileFgPanel f && !t.isInvalid() && t.getPos().distanceSq(p) <= d) { best = f; d = t.getPos().distanceSq(p); }
        return best;
    }

    /** % LEL at a point from the tracked leaks (the extract fans dilute it) */
    public double lelAt(BlockPos p) {
        double v = 0;
        for (Leak l : leaks) { BlockPos s = BlockPos.fromLong(l.plant); v += l.rate * 160 / (1 + s.distanceSq(p) / 16.0); }
        return v * (vent && live() ? 0.35 : 1);
    }

    static boolean gasPlant(MachineType t) {
        return t == MachineType.REFINERY || t == MachineType.COKE_OVEN || t == MachineType.ELECTROLYSER || t == MachineType.TANK_LOADER || t == MachineType.TANK_UNLOADER || t == MachineType.OIL_PRESS;
    }

    @Override public String wiredName() { return "Fire + gas panel " + tag(); }
    @Override protected double watts() { return 400 + (pumpRun ? 30000 : 0) + (vent ? 7500 : 0); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V: FIRE + GAS DETECTION OUT OF SERVICE";
        int fire = 0, gas = 0; for (Zone z : zones.values()) { if (z.state >= 2 && z.state <= 4) fire++; if (z.state == 6) gas++; }
        return String.format(Locale.ROOT, "%d zones · %s%s · water %d %% · main %.1f bar · %s", zones.size(), fire > 0 ? "§c" + fire + " IN FIRE§r " : "", gas > 0 ? gas + " gas high " : "normal", water, mainBar, live() ? "pump on mains" : "mains " + mains.what + " - diesel pump");
    }
    @Override public int wiredLamp() { return !powered() || zones.values().stream().anyMatch(z -> z.state >= 2 && z.state <= 6 && z.state != 5) ? 3 : zones.values().stream().anyMatch(z -> z.state == 1 || z.state == 5 || z.faults > 0) ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("zones", zones.size()); m.put("water", water); m.put("mainBar", Math.round(mainBar * 10) / 10.0); m.put("leaks", leaks.size()); m.put("vent", vent); }

    // the panel works on its 12 V (batteries) - only the electric fire pump and the fans need the mains
    @Override
    public String controlPress(String id, EntityPlayer p) {
        int z = switch (id) { case "zwat" -> 0; case "zfuel" -> 1; case "zfoam" -> 2; default -> -1; };
        if (z >= 0) { if (p == null) return "§7Stores are filled by hand"; p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + z, world, pos.getX(), pos.getY(), pos.getZ()); return ""; }
        if (id.equals("test")) return lampTest();
        if (id.startsWith("k_") || id.startsWith("s_") || id.startsWith("m_")) return mechanical(id, p);
        if (!powered()) return "§cDead - no 12 V";
        if (id.equals("screen")) { PacketDcs7.open(p, this, 0); return ""; }
        if (id.equals("ack")) { ackAll(p); return "§7Alarms acknowledged"; }
        return push(id, p);
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (!powered()) return "§cThe screen is dark (no 12 V)";
        if (a.startsWith("alt:")) a = a.substring(4);
        if (layout().control(a) != null) return com.dogpound.railmap.controls.IControlled.operate(this, a, p);
        String r = controlPress(a, p);
        controlsChanged();
        return r;
    }

    @Override public int controlValue(String id) { if (id.equals("pwr")) return powered() ? 1 : 0; if (id.equals("sup")) return live() ? 1 : 0; if (id.startsWith("k_") || id.startsWith("s_") || id.startsWith("m_")) return ctl.get(id); return powered() ? ctl.get(id) : 0; }
    @Override public String ptext(String key) { return powered() ? ctl.text(key) : ""; }

    // ---- once a second -----------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        if (!powered()) { alarm("dead", true, AlarmManager.Cat.WIRED, AlarmManager.Sev.MAJOR, "FIRE + GAS PANEL " + tag() + " has no 12 V - detection OUT OF SERVICE"); return; }
        alarm("dead", false, AlarmManager.Cat.WIRED, AlarmManager.Sev.MAJOR, "");
        long now = world.getTotalWorldTime();
        leaksTick();
        // build the zones from the detectors in reach
        Map<Long, Zone> old = new HashMap<>(zones);
        zones.clear();
        for (TileFgDetector d : TileFgDetector.near(world, pos, RANGE)) {
            Zone z = zones.computeIfAbsent(d.zoneKey == 0 ? d.getPos().toLong() : d.zoneKey, k -> { Zone o = old.get(k); Zone n = new Zone(); if (o != null) { n.state = o.state; n.countdown = o.countdown; n.dischSecs = o.dischSecs; n.tripped = o.tripped; n.extNotified = o.extNotified; } n.key = k; return n; });
            z.name = d.zoneName; z.dets.add(d); z.heads++;
            if (!d.healthy()) { z.faults++; continue; }
            if (d.flameA) z.flame++; if (d.heatA) z.heat++; if (d.gasLo) z.gasLo++; if (d.gasHi) z.gasHi++;
            z.maxLel = Math.max(z.maxLel, d.lel); z.maxHeat = Math.max(z.maxHeat, d.heat);
        }
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList))
            if (t instanceof TileSmokeDetector s && !t.isInvalid() && t.getPos().distanceSq(pos) <= (double) RANGE * RANGE) {
                Zone best = null; double bd = 144;
                for (Zone z : zones.values()) for (TileFgDetector d : z.dets) if (d.getPos().distanceSq(t.getPos()) < bd) { best = z; bd = d.getPos().distanceSq(t.getPos()); }
                if (best != null) { best.smokes.add(t.getPos()); if (s.alarm() && !s.isolated()) best.smoke++; }
            }
        for (Zone z : zones.values()) zoneTick(z, now);
        firePump();
        // trips held while latched
        for (long k : trippedPlants) if (world.isBlockLoaded(BlockPos.fromLong(k)) && world.getTileEntity(BlockPos.fromLong(k)) instanceof TileMachine m) { m.procHold = "HOLD: F+G TRIP - panel " + tag(); m.procHoldUntil = now + 40; }
        boolean anyFire = false, anyPre = false, anyLo = false, anyHi = false, anyDis = false, anyPd = false, anyFault = false;
        double maxLel = 0, maxHeat = 20;
        for (Zone z : zones.values()) {
            anyFire |= z.state >= 2 && z.state <= 4; anyPre |= z.state == 1; anyLo |= z.gasLo > 0; anyHi |= z.state == 6; anyDis |= z.state == 4; anyPd |= z.state == 3; anyFault |= z.faults > 0;
            maxLel = Math.max(maxLel, z.maxLel); maxHeat = Math.max(maxHeat, z.maxHeat);
        }
        boolean wantVent = anyLo || ctl.get("ventman") == 1;
        if (wantVent != vent) { vent = wantVent; note("EXTRACT FANS " + (vent ? "ON" : "off")); }
        alarm("fault", anyFault, AlarmManager.Cat.FIRE, AlarmManager.Sev.MINOR, "F+G DETECTOR FAULT / INHIBITED on panel " + tag() + " - a zone is not fully covered");
        alarm("water", water < 20, AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "FIRE WATER TANK LOW on panel " + tag() + " (" + water + " %) - water buckets into the tank");
        alarm("main", anyFire && mainBar < 3, AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, "NO FIRE MAIN PRESSURE at panel " + tag() + " - fire pump not running (no mains and no diesel fuel?)");
        if ((anyFire || anyHi) && !silenced && age % 40 < 20) world.playSound(null, pos, com.dogpound.railmap.ModSounds.FIRE_BELL, SoundCategory.BLOCKS, 1.0f, anyHi && !anyFire ? 0.7f : 1.2f);
        if (anyPd) world.playSound(null, pos, com.dogpound.railmap.ModSounds.KLAXON, SoundCategory.BLOCKS, 0.9f, 1.0f);
        if (age % 300 < 20) { tLel.add((float) maxLel); tHeat.add((float) maxHeat); tMain.add((float) mainBar); }
        // panel lamps
        put("fire", anyFire); put("pre", anyPre); put("glo", anyLo && !anyHi); put("ghi", anyHi); put("disch", anyDis); put("predis", anyPd); put("trip", !trippedPlants.isEmpty());
        put("fltl", anyFault); put("pump", pumpRun); put("dsl", dieselRun); put("ventl", vent); put("link", fp() != null); put("sil", silenced); put("autol", auto()); put("abl", abort() && anyPd); put("lowl", water < 20);
        List<Zone> l = zl();
        for (int i = 0; i < 6; i++) {
            Zone z = i < l.size() ? l.get(i) : null;
            put("z" + (i + 1), z == null ? 0 : z.state >= 2 && z.state <= 4 || z.state == 6 ? 1 : z.state == 1 || z.state == 5 ? 3 : z.faults > 0 ? 3 : 2);
        }
        put("g_tank", water); put("g_main", (int) Math.round(mainBar / 12 * 100)); put("g_lel", (int) Math.min(100, Math.round(maxLel))); put("g_heat", (int) Math.min(100, Math.round(maxHeat / 2)));
        Zone s = selZone();
        text("zone", s == null ? "NO DETECTORS" : cut(s.name, 14) + " " + ZST[s.state]);
        text("cnt", anyPd ? "DISCH IN " + l.stream().filter(z -> z.state == 3).mapToInt(z -> z.countdown).min().orElse(0) + "S" : AGENT[agent()]);
        text("tank", "WATER " + water + "% " + String.format(Locale.ROOT, "%.1fBAR", mainBar));
        text("lel", String.format(Locale.ROOT, "MAX %.0f%%LEL %.0fC", maxLel, maxHeat));
        text("stat", anyFire ? "FIRE" : anyHi ? "GAS HIGH" : anyLo ? "GAS LOW" : anyPre ? "PRE-ALARM" : anyFault ? "FAULT" : "NORMAL");
    }

    void zoneTick(Zone z, long now) {
        int fireHeads = z.flame + z.heat + z.smoke;
        boolean confirmed = fireHeads >= Math.min(vote(), Math.max(1, z.heads - z.faults + z.smokes.size())) && fireHeads > 0;
        boolean latched = latchedZones.contains(z.key);
        int was = z.state;
        if (confirmed || latched && z.state >= 2 && z.state <= 4) {
            if (z.state < 2 || z.state >= 5) {
                z.state = 2; latchedZones.add(z.key); silenced = false;
                raise(z, "fire", AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, String.format(Locale.ROOT, "FIRE CONFIRMED in %s (F+G panel %s): %d flame, %d heat, %d smoke head(s)", z.name, tag(), z.flame, z.heat, z.smoke));
                event("FIRE CONFIRMED " + z.name + " - " + z.flame + " flame / " + z.heat + " heat / " + z.smoke + " smoke");
                if (auto() && Qm8Config.tripsPlants) trip(z, "fire");
                TileFirePanel fp = fp();
                if (fp != null && !z.extNotified) { z.extNotified = true; note("FIRE ALARM PANEL linked: " + fp.externalFire("factory fire in " + z.name + " (F+G " + tag() + ")")); }
                if (auto()) { z.state = 3; z.countdown = 10; }
            }
            if (z.state == 3 && !abort() && --z.countdown <= 0) discharge(z, "automatic");
            if (z.state == 4) { if (--z.dischSecs <= 0) z.state = 2; else spray(z); }
        } else if (z.gasHi > 0) {
            if (z.state != 6) { z.state = 6; latchedZones.add(z.key); raise(z, "gashi", AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, String.format(Locale.ROOT, "GAS HIGH %.0f %% LEL in %s (F+G panel %s) - ESD", z.maxLel, z.name, tag())); event(String.format(Locale.ROOT, "GAS HIGH %.0f %% LEL %s - ESD", z.maxLel, z.name)); if (Qm8Config.tripsPlants) trip(z, "gas"); }
        } else if (z.gasLo > 0) {
            if (z.state != 5 && z.state != 6) { z.state = 5; raise(z, "gaslo", AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "GAS LOW %.0f %% LEL in %s (F+G panel %s) - extract fans on", z.maxLel, z.name, tag())); event("GAS LOW " + z.name); }
        } else if (fireHeads > 0) {
            if (z.state != 1) { z.state = 1; raise(z, "pre", AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "F+G PRE-ALARM in " + z.name + " (panel " + tag() + "): one head in alarm, waiting for the vote"); event("PRE-ALARM " + z.name); }
        } else if (!latched) {
            if (z.state != 0) { z.state = 0; clearZone(z, "pre"); clearZone(z, "gaslo"); }
        }
        if (z.state == 0 && z.faults > 0 && z.faults >= z.heads) z.state = 7;
        else if (z.state == 7 && z.faults < z.heads) z.state = 0;
        if (was != z.state) controlsChanged();
    }

    void raise(Zone z, String k, AlarmManager.Cat c, AlarmManager.Sev s, String text) { alarm(k + z.key, true, c, s, text); }
    void clearZone(Zone z, String k) { alarm(k + z.key, false, AlarmManager.Cat.FIRE, AlarmManager.Sev.INFO, ""); }

    /** the plants of a zone: within 12 blocks of its detectors (gas = only the gas plants) */
    List<TileMachine> zonePlants(Zone z, boolean gasOnly) {
        Set<TileMachine> s = new LinkedHashSet<>();
        for (TileFgDetector d : z.dets) for (TileMachine m : DcsTile.plants(world, d.getPos(), 12)) if (!gasOnly || gasPlant(m.type())) s.add(m);
        return new ArrayList<>(s);
    }

    void trip(Zone z, String why) {
        int n = 0;
        for (TileMachine m : zonePlants(z, why.equals("gas"))) {
            if (m.planRunning()) m.press("stop", null);
            trippedPlants.add(m.getPos().toLong()); n++;
            for (Leak l : leaks) if (l.plant == m.getPos().toLong() && !l.isolated) { l.isolated = true; note("LEAK ISOLATED by the trip: " + DcsTile.name(m)); }
        }
        for (TileFgDetector d : z.dets)                                            // 12-11: full-size machines in the zone get an ESD too
            for (com.dogpound.railmap.fac11.Plant x : com.dogpound.railmap.fac11.Plant.scan(world, d.getPos(), 24))
                if (x.tm == null && bigTripped.add(x.pos.toLong())) { x.esd("F+G " + why + " in " + z.name); n++; }
        z.tripped = n > 0;
        if (n > 0) event("PLANT TRIP (" + why + "): " + n + " plant(s) in " + z.name + " stopped and held until RESET");
    }

    void discharge(Zone z, String how) {
        if (z.state == 4) return;
        int need = agent() == 0 ? 10 : agent() == 1 ? 30 : 15;
        if (agent() == 2 && !takeFoam()) { event("FOAM RELEASE FAILED in " + z.name + " - no foam concentrate (slime balls)"); return; }
        if (water < need / 3) { event("DISCHARGE FAILED in " + z.name + " - fire water tank empty"); return; }
        z.state = 4; z.dischSecs = 30; ctl.set("m_rel", 0);
        water = Math.max(0, water - need);
        event(AGENT[agent()] + " RELEASED in " + z.name + " (" + how + ")");
        world.playSound(null, pos, PackSounds.ev("alarm.gas_release"), SoundCategory.BLOCKS, 1.5f, agent() == 2 ? 0.7f : 1.1f);
        if (agent() == 2) for (Leak l : leaks) for (TileFgDetector d : z.dets) if (BlockPos.fromLong(l.plant).distanceSq(d.getPos()) < 144) { l.isolated = true; l.rate *= 0.3; }
        spray(z);
    }

    /** the water (or foam) on the zone: fire blocks out, burning things out - only with pressure on the main */
    void spray(Zone z) {
        if (mainBar < 3) return;
        int out = 0;
        for (TileFgDetector d : z.dets) {
            if (agent() == 0 && !d.fireAlarm()) continue;
            int r = agent() == 0 ? 6 : 12;
            BlockPos c = d.getPos();
            for (BlockPos p : BlockPos.getAllInBox(c.add(-r, -6, -r), c.add(r, 3, r)))
                if (world.getBlockState(p).getMaterial() == Material.FIRE) { world.setBlockToAir(p); out++; }
            for (Entity e : world.getEntitiesWithinAABB(Entity.class, new AxisAlignedBB(c).grow(r, 6, r))) if (e.isBurning()) { e.extinguish(); out++; }
            out += com.dogpound.railmap.fac11.TileSprinkler.panelSpray(world, c, r + 4);
            if (world instanceof WorldServer ws) ws.spawnParticle(agent() == 2 ? EnumParticleTypes.CLOUD : EnumParticleTypes.WATER_SPLASH, c.getX() + 0.5, c.getY() - 0.5, c.getZ() + 0.5, 60, r / 3.0, 1.0, r / 3.0, 0.1);
        }
        if (out > 0) note(out + " seat(s) of fire knocked down in " + z.name);
    }

    boolean takeFoam() { return take(2, Items.SLIME_BALL); }
    boolean take(int k, Item it) {
        for (int i = 0; i < inv[k].getSizeInventory(); i++) { ItemStack s = inv[k].getStackInSlot(i); if (s.getItem() == it) { s.shrink(1); if (s.isEmpty()) inv[k].setInventorySlotContents(i, ItemStack.EMPTY); inv[k].markDirty(); return true; } }
        return false;
    }

    /** the fire water system: tank top-up from buckets, the jockey / electric fire pump, the diesel pump */
    void firePump() {
        if (water < 100 && age % 40 < 20)
            for (int i = 0; i < inv[0].getSizeInventory() && water < 100; i++) if (inv[0].getStackInSlot(i).getItem() == Items.WATER_BUCKET) { inv[0].setInventorySlotContents(i, new ItemStack(Items.BUCKET)); water = Math.min(100, water + 5); }
        boolean demand = zones.values().stream().anyMatch(z -> z.state == 4) || mainBar < 7;
        boolean elec = live() && demand;
        if (!elec && demand && burnSecs <= 0) {
            for (int i = 0; i < inv[1].getSizeInventory(); i++) { ItemStack s = inv[1].getStackInSlot(i); if (s.getItem() == Items.COAL) { s.shrink(1); if (s.isEmpty()) inv[1].setInventorySlotContents(i, ItemStack.EMPTY); burnSecs = 80; break; } }
        }
        dieselRun = !elec && demand && burnSecs > 0;
        if (dieselRun) burnSecs--;
        pumpRun = elec;
        boolean pumping = (elec || dieselRun) && water > 0;
        boolean flowing = zones.values().stream().anyMatch(z -> z.state == 4);
        double target = pumping ? (flowing ? 7.5 : 10) : (flowing ? 0 : mainBar);
        mainBar += (target - mainBar) * 0.4;
        if (!pumping && !flowing && live()) mainBar += (8 - mainBar) * 0.2;                       // the jockey pump holds the main
        if (flowing && pumping && age % 100 < 20) water = Math.max(0, water - 1);
    }

    /** gas plants spring leaks (config); leaks grow until the plant is tripped / isolated, then the cloud blows away */
    void leaksTick() {
        if (Qm8Config.gasLeaks && world.rand.nextInt(3600) == 0) {
            List<TileMachine> gp = new ArrayList<>();
            for (TileMachine m : DcsTile.plants(world, pos, RANGE)) if (gasPlant(m.type()) && m.planRunning()) gp.add(m);
            if (!gp.isEmpty()) { TileMachine m = gp.get(world.rand.nextInt(gp.size())); Leak l = new Leak(); l.plant = m.getPos().toLong(); l.rate = 0.05; leaks.add(l); note("(leak starting at " + DcsTile.name(m) + ")"); }
        }
        for (Iterator<Leak> it = leaks.iterator(); it.hasNext(); ) {
            Leak l = it.next();
            if (!l.isolated && world.getTileEntity(BlockPos.fromLong(l.plant)) instanceof TileMachine m && !m.planRunning() && !l.drill) l.isolated = true;
            l.rate = l.isolated ? l.rate * 0.85 : Math.min(1, l.rate * 1.08 + 0.01);
            if (l.isolated && l.rate < 0.005) { it.remove(); note("gas cloud dispersed"); continue; }
            if (Qm8Config.gasIgnites && !l.drill && lelAt(BlockPos.fromLong(l.plant)) >= 100) ignite(BlockPos.fromLong(l.plant));
        }
    }

    void ignite(BlockPos p) {
        boolean hot = false;
        for (TileMachine m : DcsTile.plants(world, p, 6)) if (m.planRunning() && m.dcsHeated()) hot = true;
        if (!hot || world.rand.nextInt(10) != 0) return;
        int n = 0;
        for (int i = 0; i < 12 && n < 4; i++) {
            BlockPos q = p.add(world.rand.nextInt(7) - 3, world.rand.nextInt(3), world.rand.nextInt(7) - 3);
            if (world.isAirBlock(q) && world.getBlockState(q.down()).isSideSolid(world, q.down(), net.minecraft.util.EnumFacing.UP)) { world.setBlockState(q, Blocks.FIRE.getDefaultState()); n++; }
        }
        if (n > 0) event("GAS CLOUD IGNITED at " + p.getX() + "," + p.getZ());
    }

    TileFirePanel fp() {
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) if (t instanceof TileFirePanel f && !t.isInvalid() && t.getPos().distanceSq(pos) <= 64 * 64) return f;
        return null;
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_rel")) {                                                  // the manual release works without power (it is a pull station)
            Zone z = selZone();
            if (z == null) return "§7No zone selected";
            latchedZones.add(z.key);
            if (z.state < 2 || z.state >= 5) z.state = 2;
            discharge(z, "manual RELEASE by " + who(p));
            return z.state == 4 ? "§c" + AGENT[agent()] + " RELEASED in " + z.name : "§cRelease failed - see the log (water / foam)";
        }
        if (id.equals("k_eng")) { ctl.set(id, eng() ? 0 : 1); note("ENGINEER KEY " + (eng() ? "ON" : "off") + " (" + who(p) + ")"); return eng() ? "§eEngineer access - INHIBIT / DRILL / TRIP enabled" : "§7Engineer key off"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        Zone z = selZone();
        if (id.startsWith("pz:")) { try { sel = Integer.parseInt(id.substring(3)); } catch (NumberFormatException e) { return null; } z = selZone(); return z == null ? "" : "§7Zone " + z.name; }
        switch (id) {
            case "prv": case "nxt": if (zones.isEmpty()) return "§cNo F+G detectors within " + RANGE + " blocks"; sel = Math.floorMod(sel + (id.equals("nxt") ? 1 : -1), zones.size()); z = selZone(); return "§7Zone " + z.name + " - " + ZST[z.state];
            case "silence": silenced = true; return "§eSounders silenced";
            case "reset": {
                for (Zone x : zones.values()) if (x.flame + x.heat + x.smoke > 0 || x.gasHi > 0) return "§cCan't reset - " + x.name + " still has heads in alarm";
                latchedZones.clear(); trippedPlants.clear(); silenced = false; ctl.set("m_rel", 0);
                for (long k : bigTripped) { com.dogpound.railmap.fac11.Plant x = com.dogpound.railmap.fac11.Plant.at(world, BlockPos.fromLong(k)); if (x != null) x.resetEsd(); }
                bigTripped.clear();
                for (Zone x : zones.values()) { x.state = 0; x.extNotified = false; x.tripped = false; for (String k : new String[]{"fire", "gashi", "gaslo", "pre"}) clearZone(x, k); }
                event("PANEL RESET (" + who(p) + ") - trips released, plants may restart");
                return "§aF+G panel reset - plants released";
            }
            case "vent": ctl.set("ventman", ctl.get("ventman") == 1 ? 0 : 1); return ctl.get("ventman") == 1 ? "§eExtract fans ON (manual)" + (live() ? "" : " §c- no mains, they won't run") : "§7Extract fans to AUTO";
            case "inhibit": {
                if (!eng()) return "§cInhibit needs the engineer key";
                if (z == null) return "§7No zone";
                boolean to = z.dets.stream().noneMatch(TileFgDetector::inhibited);
                for (TileFgDetector d : z.dets) { d.controls().set("s_inh", to ? 1 : 0); d.controlsChanged(); }
                event("ZONE " + z.name + " " + (to ? "INHIBITED" : "returned to service") + " (" + who(p) + ")");
                return to ? "§eZone " + z.name + " INHIBITED (" + z.dets.size() + " heads)" : "§aZone " + z.name + " back in service";
            }
            case "zonetest": if (z == null) return "§7No zone"; for (TileFgDetector d : z.dets) d.controlPress("test", p); return "§cTest gas + heat into every head of " + z.name + (z.dets.stream().allMatch(TileFgDetector::inhibited) ? " (inhibited)" : " - NOT inhibited, it will act!");
            case "drill": {
                if (!eng()) return "§cA gas drill needs the engineer key";
                if (z == null) return "§7No zone";
                BlockPos at = BlockPos.fromLong(z.key);
                Leak l = new Leak(); l.plant = at.toLong(); l.rate = 0.15; l.drill = true; leaks.add(l);
                event("GAS DRILL started at " + z.name + " (" + who(p) + ") - simulated leak, no ignition");
                return "§eSimulated leak at " + z.name + " - watch the gas readings";
            }
            case "stopdrill": { int n = 0; for (Leak l : leaks) if (l.drill && !l.isolated) { l.isolated = true; n++; } return n == 0 ? "§7No drill running" : "§aDrill leak isolated"; }
            case "tripz": if (!eng()) return "§cA manual trip needs the engineer key"; if (z == null) return "§7No zone"; latchedZones.add(z.key); trip(z, "manual " + who(p)); return "§cZone " + z.name + " tripped";
            default: return null;
        }
    }

    // ---- screen ---------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        List<Zone> l = zl();
        Zone sz = selZone();
        Pg s = new Pg("Fire + Gas Safety " + tag(), ctl.text("stat").isEmpty() ? "" : (ctl.text("stat").equals("NORMAL") ? "§a" : "§c") + ctl.text("stat"), page, "ZONES", "ZONE", "GAS", "FIRE WATER", "LOG");
        switch (page) {
            case 1 -> {
                if (sz == null) { s.line("§8No F+G detectors within " + RANGE + " blocks"); break; }
                s.line("§f" + sz.name + " §7- " + ZST[sz.state] + (sz.state == 3 ? " §c" + sz.countdown + " s" : "") + " · agent §f" + AGENT[agent()] + " §7· vote §f" + vote() + "ooN" + (sz.tripped ? " · §cPLANTS TRIPPED" : ""));
                for (TileFgDetector d : sz.dets) s.bar(d.id(), d.heat, 120, d.fireAlarm() ? Pg.RED : d.gasLo ? Pg.AMBER : !d.healthy() ? Pg.GREY : Pg.GREEN,
                        (d.inhibited() ? "INHIBITED " : !d.powered() ? "FAULT " : "") + (d.flameA ? "FLAME " : "") + String.format(Locale.ROOT, "%.0f °C %.0f %% LEL", d.heat, d.lel));
                for (BlockPos b : sz.smokes) s.line("§7 + tunnel smoke detector at " + b.getX() + "," + b.getZ());
                for (TileMachine m : zonePlants(sz, false)) s.line("§7 plant §f" + DcsTile.name(m) + " §7" + DcsTile.state(m) + (trippedPlants.contains(m.getPos().toLong()) ? " §cTRIPPED" : "") + (gasPlant(m.type()) ? " §e(gas)" : ""));
                s.button("prv", "< ZONE", Pg.GREY).button("nxt", "ZONE >", Pg.GREY).button("zonetest", "TEST ZONE", Pg.AMBER).button("inhibit", "INHIBIT", Pg.PURPLE).button("tripz", "TRIP ZONE", Pg.RED)
                        .button("s_agent", "AGENT", Pg.BLUE).button("s_vote", "VOTE", Pg.BLUE);
            }
            case 2 -> {
                s.pen("MAX % LEL", 0xFFB020, 0, 100, 40, tLel.get()).pen("MAX °C", 0xFF6060, 0, 200, 68, tHeat.get()).span("15 s samples");
                s.line("§7Leaks tracked §f" + leaks.size() + " §7· extract fans §f" + (vent ? "ON" : "auto/off") + (vent && !live() ? " §c(no mains!)" : ""));
                for (Leak k : leaks) { BlockPos b = BlockPos.fromLong(k.plant); s.bar(b.getX() + "," + b.getZ(), k.rate, 1, k.isolated ? Pg.GREEN : Pg.RED, (k.drill ? "DRILL " : "") + (k.isolated ? "ISOLATED, dispersing" : "LEAKING") + String.format(Locale.ROOT, " %.0f %% LEL at source", lelAt(b))); }
                s.button("vent", "FANS", Pg.CYAN).button("drill", "GAS DRILL", Pg.AMBER).button("stopdrill", "END DRILL", Pg.GREEN).button("reset", "RESET", Pg.BLUE);
            }
            case 3 -> {
                s.pen("FIRE MAIN bar", 0x60A0FF, 0, 12, 7, tMain.get()).span("15 s samples");
                s.bar("TANK", water, 100, water < 20 ? Pg.RED : Pg.BLUE, water + " % (a water bucket = 5 %)");
                s.bar("MAIN", mainBar, 12, mainBar < 3 ? Pg.RED : Pg.CYAN, String.format(Locale.ROOT, "%.1f bar", mainBar));
                int coal = 0; for (int i = 0; i < inv[1].getSizeInventory(); i++) if (inv[1].getStackInSlot(i).getItem() == Items.COAL) coal += inv[1].getStackInSlot(i).getCount();
                int foam = 0; for (int i = 0; i < inv[2].getSizeInventory(); i++) if (inv[2].getStackInSlot(i).getItem() == Items.SLIME_BALL) foam += inv[2].getStackInSlot(i).getCount();
                s.bar("DIESEL", coal, 64, coal == 0 ? Pg.AMBER : Pg.GREY, coal + " coal (80 s each)" + (dieselRun ? " · RUNNING" : ""));
                s.bar("FOAM", foam, 16, foam == 0 ? Pg.AMBER : Pg.PURPLE, foam + " slime balls (1 per foam release)");
                s.line("§7Electric fire pump §f" + (pumpRun ? "RUNNING" : "standby") + " §7on " + mains.status() + " §7· diesel pump §f" + (dieselRun ? "RUNNING" : "standby"));
                TileFirePanel fp = fp();
                s.line(fp == null ? "§8No Fire Alarm & Suppression Panel within 64 blocks to link to" : "§7Linked fire alarm panel at " + fp.getPos().getX() + "," + fp.getPos().getZ() + ": §f" + fp.fireStateName());
                s.button("s_agent", "AGENT", Pg.BLUE).button("m_rel", "RELEASE", Pg.RED).button("s_abort", "ABORT", Pg.AMBER);
            }
            case 4 -> { for (String x : log) s.line("§7" + x); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                for (int i = 0; i < Math.min(12, l.size()); i++) {
                    Zone z = l.get(i);
                    int col = z.state >= 2 && z.state <= 4 || z.state == 6 ? Pg.RED : z.state == 1 || z.state == 5 ? Pg.AMBER : z.state == 7 || z.faults > 0 ? Pg.GREY : Pg.GREEN;
                    s.box(2 + (i % 4) * 24.5, 2 + (i / 4) * 16, 22.5, 14, col, cut(z.name, 18) + "/" + ZST[z.state] + (z.state == 3 ? " " + z.countdown + "S" : "") + "/" + z.heads + " heads " + String.format(Locale.ROOT, "%.0f%%LEL", z.maxLel), "pz:" + i);
                }
                if (l.isEmpty()) s.line("§8No F+G detectors within " + RANGE + " blocks - place Factory F+G Detectors over the plants");
                s.line(String.format(Locale.ROOT, "§7%d zones · water §f%d %% §7· main §f%.1f bar §7· %s · AUTO %s · vote %dooN", l.size(), water, mainBar, AGENT[agent()], auto() ? "§aON" : "§cOFF", vote()));
                s.button("ack", "ACK", Pg.AMBER).button("silence", "SILENCE", Pg.GREY).button("reset", "RESET", Pg.BLUE).button("k_auto", "AUTO", Pg.GREEN).button("s_abort", "ABORT", Pg.AMBER);
            }
        }
        return s.build();
    }

    static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }

    @Override
    protected void store(NBTTagCompound t) {
        for (int i = 0; i < 3; i++) t.setTag("inv" + i, TileFurniture.save(inv[i]));
        t.setInteger("water", water); t.setDouble("main", mainBar); t.setInteger("burn", burnSecs); t.setInteger("sel", sel); t.setBoolean("sil", silenced);
        long[] lz = latchedZones.stream().mapToLong(Long::longValue).toArray(), tp = trippedPlants.stream().mapToLong(Long::longValue).toArray();
        NBTTagCompound c = new NBTTagCompound();
        int[] a = new int[lz.length * 2]; for (int i = 0; i < lz.length; i++) { a[2 * i] = (int) (lz[i] >> 32); a[2 * i + 1] = (int) lz[i]; } c.setIntArray("lz", a);
        int[] b = new int[tp.length * 2]; for (int i = 0; i < tp.length; i++) { b[2 * i] = (int) (tp[i] >> 32); b[2 * i + 1] = (int) tp[i]; } c.setIntArray("tp", b);
        t.setTag("latch", c);
        NBTTagList lk = new NBTTagList();
        for (Leak l : leaks) { NBTTagCompound x = new NBTTagCompound(); x.setLong("p", l.plant); x.setDouble("r", l.rate); x.setBoolean("i", l.isolated); x.setBoolean("d", l.drill); lk.appendTag(x); }
        t.setTag("leaks", lk);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        for (int i = 0; i < 3; i++) TileFurniture.load(inv[i], t.getCompoundTag("inv" + i));
        water = t.hasKey("water") ? t.getInteger("water") : 60; mainBar = t.hasKey("main") ? t.getDouble("main") : 8; burnSecs = t.getInteger("burn"); sel = t.getInteger("sel"); silenced = t.getBoolean("sil");
        latchedZones.clear(); trippedPlants.clear();
        NBTTagCompound c = t.getCompoundTag("latch");
        int[] a = c.getIntArray("lz"); for (int i = 0; i + 1 < a.length; i += 2) latchedZones.add(((long) a[i] << 32) | (a[i + 1] & 0xFFFFFFFFL));
        int[] b = c.getIntArray("tp"); for (int i = 0; i + 1 < b.length; i += 2) trippedPlants.add(((long) b[i] << 32) | (b[i + 1] & 0xFFFFFFFFL));
        leaks.clear();
        NBTTagList lk = t.getTagList("leaks", 10);
        for (int i = 0; i < lk.tagCount(); i++) { NBTTagCompound x = lk.getCompoundTagAt(i); Leak l = new Leak(); l.plant = x.getLong("p"); l.rate = x.getDouble("r"); l.isolated = x.getBoolean("i"); l.drill = x.getBoolean("d"); leaks.add(l); }
    }

    /** the gas + voting arithmetic without a world */
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        TileFgPanel p = new TileFgPanel();
        Leak l = new Leak(); l.plant = BlockPos.ORIGIN.toLong(); l.rate = 0.5; p.leaks.add(l);
        double at0 = p.lelAt(BlockPos.ORIGIN), at8 = p.lelAt(new BlockPos(8, 0, 0)), at30 = p.lelAt(new BlockPos(30, 0, 0));
        if (!(at0 > at8 && at8 > at30)) bad.add("LEL doesn't fall off with distance");
        if (at0 < 40) bad.add(String.format(Locale.ROOT, "a half-open leak reads only %.0f %% LEL at the source", at0));
        if (at30 > 20) bad.add("a leak alarms a detector 30 blocks away");
        // a leak grows until isolated, then disperses
        double r = 0.05; int s = 0; while (r < 1 && s < 200) { r = Math.min(1, r * 1.08 + 0.01); s++; }
        if (s > 60) bad.add("an unattended leak takes " + s + " s to grow full");
        int d = 0; while (r >= 0.005 && d < 200) { r *= 0.85; d++; }
        if (d > 60) bad.add("an isolated cloud takes " + d + " s to disperse");
        return bad;
    }
}
