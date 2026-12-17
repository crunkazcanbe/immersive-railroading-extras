package com.dogpound.railmap.net7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.api.Audit;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.Locale;

/**
 * Fibre Network Patch Cabinet (batch 7 #81): the trackside comms cabinet where the field devices' fibres land. Twelve
 * FIELD ports (F1-F12: the fibre from a Field RTU, CCTV camera or radio mast - DISCOVER puts the nearest ones on them)
 * and twelve EQUIPMENT ports (E1-E12: through the cabinet's media converters to a Network Switch Console's ports 1-12
 * or 13-24, or - with no switch linked - to the cabinet's own VLAN plan printed on the door: E1-4 SCADA, E5-8 VIDEO,
 * E9-12 GSM-R). A patch cord joins a field port to an equipment port. DISCOVER patches everything correctly and writes
 * it down as the AS-BUILT record. Get it wrong and the comms really go: an RTU unpatched or on the wrong VLAN loses its
 * fibre link (it fails over to radio, or goes STALE), a camera shows VIDEO LOSS, a radio mast goes off air.
 * <p>
 * Optics like the real thing: 1000BASE-SX, transmit -6 dBm, receiver sensitivity -17 dBm; loss = fibre 0.4 dB/km +
 * splices + the cabinet bulkhead + the patch connector (0.3 dB clean, 12 dB dirty). Re-seating a cord without CLEANing
 * it may leave it dirty (Net7Config.dirtyPct) - the LIGHT METER finds it. The DOOR key must be open to patch (and a
 * door left open is reported to the SOC console).
 */
public class TilePatchCabinet extends P7Tile {
    public static final int F = 12;
    static final double TX = -6, SENS = -17, MARGINAL = -14, CLEAN = 0.3, DIRTY = 12, BULKHEAD = 0.5, SPLICES = 0.2;

    final long[] dev = new long[F];
    final int[] type = new int[F], patch = new int[F], asBuilt = new int[F];
    final boolean[] dirty = new boolean[F];
    long sw;
    // live
    final String[] why = new String[F];
    final double[] rx = new double[F];
    String meter = "";
    boolean doorWas;

    public TilePatchCabinet() {
        super(new Supply(Elec.Level.AC120, Elec.Level.AC240));
        for (int i = 0; i < F; i++) { patch[i] = -1; asBuilt[i] = -1; rx[i] = -99; }
    }

    @Override public String wiredName() { return "Fibre patch cabinet " + pos.getX() + "," + pos.getZ(); }
    @Override public int wiredLamp() { return !live() ? 3 : bad() > 0 ? 2 : 1; }
    @Override public String gearState() {
        return !powered() ? "dark - no 12 V (media converters off: every field link down)" : !live() ? "no supply: " + mains.what
                : String.format(Locale.ROOT, "%d devices · %d links up · %d down · %d off as-built%s", used(), used() - bad(), bad(), mismatches(), sw == 0 ? " · own VLAN plan" : " · to switch " + Net7.where(sw) + " P" + (bank() * 12 + 1) + "-" + (bank() * 12 + 12));
    }

    int selF() { return Math.floorMod(ctl.get("s_f"), F); }
    int selE() { return Math.floorMod(ctl.get("s_e"), F + 1) - 1; }
    int bank() { return Math.floorMod(ctl.get("s_bank"), 2); }
    boolean door() { return ctl.get("k_door") == 1; }
    boolean training() { return ctl.get("k_train") == 1; }
    int used() { int n = 0; for (int i = 0; i < F; i++) if (dev[i] != 0) n++; return n; }
    int bad() { int n = 0; for (int i = 0; i < F; i++) if (dev[i] != 0 && why[i] != null) n++; return n; }
    int mismatches() { int n = 0; for (int i = 0; i < F; i++) if (dev[i] != 0 && patch[i] != asBuilt[i]) n++; return n; }
    static int planVlan(int e) { return new int[]{10, 20, 30}[e / 4]; }

    TileNetSwitch sw() {
        if (sw == 0) return null;
        BlockPos b = BlockPos.fromLong(sw);
        return world.isBlockLoaded(b) && world.getTileEntity(b) instanceof TileNetSwitch t ? t : null;
    }

    Net7.Dev typeOf(int f) { return Net7.Dev.values()[Math.floorMod(type[f], Net7.Dev.values().length)]; }

    /** the device tile on field port f, or null if it is gone */
    TileEntity device(int f) {
        if (dev[f] == 0) return null;
        BlockPos b = BlockPos.fromLong(dev[f]);
        if (!world.isBlockLoaded(b)) return null;
        TileEntity t = world.getTileEntity(b);
        return Net7.Dev.of(t) == typeOf(f) ? t : null;
    }

    double fibreKm(int f) { return Math.sqrt(BlockPos.fromLong(dev[f]).distanceSq(pos)) / 1000.0; }
    double loss(int f) { return fibreKm(f) * 0.4 + SPLICES + BULKHEAD + (dirty[f] ? DIRTY : CLEAN); }

    /** the right equipment port for a device: a free one in its VLAN (the switch's or the door plan) */
    int rightE(Net7.Dev d, boolean[] taken) {
        TileNetSwitch s = sw();
        for (int e = 0; e < F; e++) {
            if (taken[e]) continue;
            int v = s != null ? s.portVlan(bank() * 12 + e) : planVlan(e);
            if (v == d.vlan) return e;
        }
        return -1;
    }

    public String discover(String who) {
        boolean[] taken = new boolean[F];
        for (int f = 0; f < F; f++) {
            if (dev[f] != 0 && device(f) == null && world.isBlockLoaded(BlockPos.fromLong(dev[f]))) { event("F" + (f + 1) + " device gone - port freed"); Net7.setCut(world, BlockPos.fromLong(dev[f]), key(), null); dev[f] = 0; patch[f] = -1; asBuilt[f] = -1; }
            if (dev[f] != 0 && patch[f] >= 0) taken[patch[f]] = true;
        }
        int added = 0;
        List<TileEntity> found = Net7.devices(world, pos, Net7Config.patchRadius);
        for (TileEntity t : found) {
            long p = t.getPos().toLong();
            boolean have = false;
            for (int f = 0; f < F; f++) if (dev[f] == p) have = true;
            if (have) continue;
            int f = -1;
            for (int i = 0; i < F; i++) if (dev[i] == 0) { f = i; break; }
            if (f < 0) break;
            Net7.Dev d = Net7.Dev.of(t);
            dev[f] = p; type[f] = d.ordinal(); dirty[f] = false;
            int e = rightE(d, taken);
            patch[f] = e; asBuilt[f] = e;
            if (e >= 0) taken[e] = true;
            added++;
            event("F" + (f + 1) + " = " + d.label + " " + Net7.where(p) + (e >= 0 ? " patched to E" + (e + 1) : " - NO FREE " + d.svc + " PORT, left unpatched"));
        }
        Audit.log(world, Audit.Src.PANEL, who, pos, "patch cabinet " + pos.getX() + "," + pos.getZ(), "discover", "", added + " added", "ok");
        controlsChanged();
        return "§a" + added + " new device(s) on field ports (" + used() + " of 12 used)";
    }

    String key() { return "pc:" + pos.toLong(); }

    @Override
    protected void serverTick() {
        if (age % 20 != 9) return;
        double share = mainsTick(live() ? 25 + 6 * used() : 0);
        boolean alive = live() && share > 0.5;
        TileNetSwitch s = sw();
        for (int f = 0; f < F; f++) {
            if (dev[f] == 0) { why[f] = null; continue; }
            TileEntity t = device(f);
            Net7.Dev d = typeOf(f);
            rx[f] = patch[f] < 0 ? -99 : TX - loss(f);
            String w;
            if (!alive) w = "patch cabinet " + at() + " media converters dead (" + (!powered() ? "no 12 V" : "no supply") + ")";
            else if (patch[f] < 0) w = "fibre F" + (f + 1) + " not patched at cabinet " + at();
            else if (rx[f] < SENS) w = String.format(Locale.ROOT, "LOS on F%d: %.1f dBm (sensitivity %.0f) - dirty connector?", f + 1, rx[f], SENS);
            else if (sw != 0 && s == null) w = "uplink switch at " + Net7.where(sw) + " missing / not loaded";
            else if (s != null) {
                int port = bank() * 12 + patch[f];
                s.attach(port, d, dev[f], d.label);
                w = s.portWhy(port);
            } else if (planVlan(patch[f]) != d.vlan) w = "wrong VLAN: F" + (f + 1) + " patched to E" + (patch[f] + 1) + " (" + Net7.vlanName(planVlan(patch[f])) + "), " + d.label + " needs " + d.svc;
            else w = null;
            if (t == null && world.isBlockLoaded(BlockPos.fromLong(dev[f]))) w = "device missing";
            String was = why[f];
            why[f] = w;
            if (t != null) Net7.setCut(world, t.getPos(), key(), w);
            if ((was == null) != (w == null)) event("F" + (f + 1) + " " + d.label + " " + Net7.where(dev[f]) + (w == null ? " LINK UP" : " LINK DOWN: " + w));
        }
        standing("down", alive && bad() > 0, AlarmManager.Cat.WIRED, AlarmManager.Sev.MAJOR, "PATCH CABINET " + at() + ": " + bad() + " FIELD LINK(S) DOWN");
        standing("dead", powered() && !alive && used() > 0, AlarmManager.Cat.WIRED, AlarmManager.Sev.MAJOR, "PATCH CABINET " + at() + " MEDIA CONVERTERS UNPOWERED");
        standing("door", door(), AlarmManager.Cat.WIRED, AlarmManager.Sev.INFO, "PATCH CABINET " + at() + " DOOR OPEN");
        if (door() && !doorWas) Net7Soc.post(world, 1, "DOOR", pos.toLong(), -1, "Comms cabinet " + at() + " door opened (physical access)");
        doorWas = door();
        boolean on = powered();
        boolean[] eUsed = new boolean[F];
        for (int f = 0; f < F; f++) if (dev[f] != 0 && patch[f] >= 0) eUsed[patch[f]] = true;
        boolean los = false;
        for (int f = 0; f < F; f++) {
            put("f" + (f + 1), on && alive && dev[f] != 0 && why[f] == null);
            put("r" + (f + 1), on && dev[f] != 0 && why[f] != null);
            put("e" + (f + 1), on && alive && eUsed[f]);
            los |= dev[f] != 0 && patch[f] >= 0 && rx[f] < SENS;
        }
        put("pwr", on); put("sup", on && mains.ok); put("alm", on && bad() > 0); put("los", on && los); put("mis", on && mismatches() > 0); put("swl", on && s != null); put("doorl", door());
        int f = selF();
        text("d_f", !on ? "" : dev[f] == 0 ? String.format(Locale.ROOT, "F%02d SPARE", f + 1) : String.format(Locale.ROOT, "F%02d %s %s", f + 1, typeOf(f).svc, patch[f] < 0 ? "UNPATCHED" : "E" + (patch[f] + 1)));
        text("d_rx", !on ? "" : meter);
        text("d_sel", !on ? "" : selE() < 0 ? "E -- " : String.format(Locale.ROOT, "E%02d %s", selE() + 1, Net7.vlanName(s != null ? s.portVlan(bank() * 12 + selE()) : planVlan(selE()))));
    }

    String needDoor(EntityPlayer p) {
        if (!door()) return "§eUnlock the cabinet DOOR key first";
        return null;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        String who = who(p);
        int f = selF(), e = selE();
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "discover": { String l = lockedOut(p); if (l != null) return l; return discover(who); }
            case "patch": {
                String l = needDoor(p); if (l != null) return l;
                if (dev[f] == 0) return "§eF" + (f + 1) + " is a spare port - no fibre on it";
                if (e < 0) return "§eTurn the EQUIP PORT knob to E1-E12";
                for (int i = 0; i < F; i++) if (i != f && dev[i] != 0 && patch[i] == e) return "§cE" + (e + 1) + " already has F" + (i + 1) + " in it - UNPATCH that first";
                int was = patch[f];
                patch[f] = e;
                if (world.rand.nextInt(100) < Net7Config.dirtyPct) dirty[f] = true;
                Audit.log(world, Audit.Src.PANEL, who, pos, "patch cabinet " + pos.getX() + "," + pos.getZ() + " F" + (f + 1), "patch", was < 0 ? "-" : "E" + (was + 1), "E" + (e + 1), "ok");
                event("F" + (f + 1) + " -> E" + (e + 1) + " by " + who + (e != asBuilt[f] ? " (NOT AS-BUILT: E" + (asBuilt[f] + 1) + ")" : ""));
                return "§aF" + (f + 1) + " patched to E" + (e + 1) + (e != asBuilt[f] ? " §6(as-built record says E" + (asBuilt[f] + 1) + ")" : "");
            }
            case "unpatch": {
                String l = needDoor(p); if (l != null) return l;
                if (patch[f] < 0) return "§7F" + (f + 1) + " has no cord in it";
                Audit.log(world, Audit.Src.PANEL, who, pos, "patch cabinet " + pos.getX() + "," + pos.getZ() + " F" + (f + 1), "unpatch", "E" + (patch[f] + 1), "-", "ok");
                event("F" + (f + 1) + " cord pulled from E" + (patch[f] + 1) + " by " + who);
                patch[f] = -1;
                return "§eF" + (f + 1) + " unpatched";
            }
            case "clean": {
                String l = needDoor(p); if (l != null) return l;
                boolean was = dirty[f];
                dirty[f] = false;
                note("F" + (f + 1) + " connector inspected + cleaned by " + who + (was ? " - WAS CONTAMINATED" : ""));
                return was ? "§aF" + (f + 1) + ": end face was contaminated - cleaned (one-click cleaner)" : "§7F" + (f + 1) + ": end face clean";
            }
            case "meter": {
                String l = lockedOut(p); if (l != null) return l;
                if (dev[f] == 0) { meter = "NO FIBRE"; return "§7F" + (f + 1) + " is spare"; }
                if (patch[f] < 0) { meter = "NO LIGHT"; return "§cF" + (f + 1) + ": no light - not patched"; }
                double r = rx[f];
                meter = String.format(Locale.ROOT, "RX %.1f DBM", r);
                note(String.format(Locale.ROOT, "LIGHT METER F%d: %.1f dBm (loss %.1f dB over %.2f km)", f + 1, r, loss(f), fibreKm(f)));
                return (r < SENS ? "§c" : r < MARGINAL ? "§6" : "§a") + String.format(Locale.ROOT, "F%d receive %.1f dBm - %s", f + 1, r, r < SENS ? "BELOW SENSITIVITY (LOS)" : r < MARGINAL ? "MARGINAL" : "GOOD");
            }
            case "asbuilt": {
                String l = needDoor(p); if (l != null) return l;
                int n = 0;
                for (int i = 0; i < F; i++) if (dev[i] != 0 && patch[i] != asBuilt[i]) { patch[i] = asBuilt[i]; n++; }
                Audit.log(world, Audit.Src.PANEL, who, pos, "patch cabinet " + pos.getX() + "," + pos.getZ(), "restore as-built", "", n + " cords", "ok");
                event("RESTORED AS-BUILT (" + n + " cords moved) by " + who);
                return n == 0 ? "§7Already as-built" : "§a" + n + " cord(s) back where the as-built record says";
            }
            case "record": {
                String l = needDoor(p); if (l != null) return l;
                for (int i = 0; i < F; i++) asBuilt[i] = patch[i];
                event("AS-BUILT RECORD UPDATED to the current patching by " + who);
                return "§aAs-built record updated";
            }
            case "scramble": {
                if (!training()) return "§eTRAINING key first - this miswires the cabinet on purpose";
                int a = -1, b = -1;
                for (int k = 0; k < 40 && (a < 0 || b < 0 || a == b); k++) { a = world.rand.nextInt(F); b = world.rand.nextInt(F); if (dev[a] == 0 || dev[b] == 0) a = -1; }
                if (a < 0 || a == b) return "§7Needs two devices on the cabinet";
                int t = patch[a]; patch[a] = patch[b]; patch[b] = t;
                dirty[world.rand.nextInt(F)] = true;
                event("TRAINING FAULT set by " + who + " (two cords swapped, a connector contaminated)");
                return "§6Training fault set - find it with the light meter, the screen and the as-built record";
            }
            case "s_bank": { String l = needDoor(p); return l; }
            case "uplink": return sw == 0 ? "§7UPLINK: sneak + Signal Wrench a Network Switch Console, then wrench this" : "§7Uplinked to the switch at " + Net7.where(sw);
            default: return null;
        }
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("uplink")) return null;
        if (!(world.getTileEntity(pick) instanceof TileNetSwitch)) return "§cThe UPLINK goes to a Network Switch Console (sneak + Signal Wrench on it to pick it)";
        sw = pick.toLong();
        event("UPLINKED to switch " + Net7.where(sw) + " by " + who(who));
        return "§aEquipment ports now go to the switch at " + Net7.where(sw) + " (bank " + (bank() == 0 ? "P1-12" : "P13-24") + ")";
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Fibre Patch Cabinet " + at(), !powered() ? "§cNO 12 V" : !mains.ok ? "§cNO SUPPLY" : bad() > 0 ? "§c" + bad() + " DOWN" : "§aALL UP", page, "PATCH MAP", "OPTICS", "AS-BUILT", "LOG");
        TileNetSwitch sw = sw();
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§71000BASE-SX: tx %.0f dBm, rx sensitivity %.0f dBm, marginal below %.0f. Connector %.1f dB clean / %.0f dB dirty.", TX, SENS, MARGINAL, CLEAN, DIRTY));
                for (int f = 0; f < F; f++) {
                    if (dev[f] == 0) { s.line(String.format(Locale.ROOT, "§8F%02d spare", f + 1)); continue; }
                    double r = rx[f];
                    s.line(String.format(Locale.ROOT, "%sF%02d §f%.2f km  loss %.1f dB  rx %s  §7%s", f == selF() ? "§e>" : " ", f + 1, fibreKm(f), loss(f),
                            patch[f] < 0 ? "§8no light" : (r < SENS ? "§c" : r < MARGINAL ? "§6" : "§a") + String.format(Locale.ROOT, "%.1f dBm", r), dirty[f] ? "§c(meter shows high loss)" : ""));
                }
                s.button("meter", "LIGHT METER", Scr.BLUE).button("clean", "CLEAN F", Scr.GREEN);
            }
            case 2 -> {
                s.line("§7The as-built record is what DISCOVER (or RECORD) wrote: the correct patching. Differences:");
                int n = 0;
                for (int f = 0; f < F; f++) if (dev[f] != 0 && patch[f] != asBuilt[f]) { n++; s.line(String.format(Locale.ROOT, "§6F%02d %s: is %s, record says %s", f + 1, typeOf(f).label, patch[f] < 0 ? "UNPATCHED" : "E" + (patch[f] + 1), asBuilt[f] < 0 ? "-" : "E" + (asBuilt[f] + 1))); }
                if (n == 0) s.line("§aPatching matches the as-built record");
                s.line("§7Door plan (no switch): E1-4 SCADA VLAN 10 · E5-8 VIDEO VLAN 20 · E9-12 GSM-R VLAN 30");
                s.line("§7Uplink: " + (this.sw == 0 ? "§fnone - door plan" : sw == null ? "§cswitch " + Net7.where(this.sw) + " missing" : "§fswitch " + Net7.where(this.sw) + " ports " + (bank() * 12 + 1) + "-" + (bank() * 12 + 12)));
                s.button("asbuilt", "RESTORE AS-BUILT", Scr.AMBER).button("record", "RECORD AS-BUILT", Scr.BLUE).button("discover", "DISCOVER", Scr.GREEN).button("scramble", "TRAINING FAULT", Scr.RED);
            }
            case 3 -> logPage(s);
            default -> {
                for (int f = 0; f < F; f++) {
                    if (dev[f] == 0) { s.line(String.format(Locale.ROOT, "%sF%02d §8spare", f == selF() ? "§e>" : " ", f + 1)); continue; }
                    String eTxt = patch[f] < 0 ? "§8 --  " : String.format(Locale.ROOT, "§fE%02d VL%d", patch[f] + 1, sw != null ? sw.portVlan(bank() * 12 + patch[f]) : planVlan(patch[f]));
                    s.line(String.format(Locale.ROOT, "%sF%02d §b%-5s §7%-13s %s  %s", f == selF() ? "§e>" : " ", f + 1, typeOf(f).svc, Net7.where(dev[f]), eTxt, why[f] == null ? "§aUP" : "§c" + why[f]));
                }
                s.button("patch", "PATCH F>E", Scr.GREEN).button("unpatch", "UNPATCH F", Scr.RED).button("discover", "DISCOVER", Scr.BLUE).button("meter", "LIGHT METER", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override public void invalidate() { super.invalidate(); if (world != null && !world.isRemote) for (int f = 0; f < F; f++) if (dev[f] != 0) Net7.setCut(world, BlockPos.fromLong(dev[f]), key(), null); }

    @Override protected void store(NBTTagCompound t) {
        t.setLong("pcSw", sw);
        int[] dl = new int[F * 2];
        for (int f = 0; f < F; f++) { dl[f * 2] = (int) (dev[f] >>> 32); dl[f * 2 + 1] = (int) dev[f]; }
        t.setIntArray("pcDev", dl); t.setIntArray("pcType", type); t.setIntArray("pcPatch", patch); t.setIntArray("pcBuilt", asBuilt);
        int d = 0; for (int f = 0; f < F; f++) if (dirty[f]) d |= 1 << f;
        t.setInteger("pcDirty", d); t.setString("pcMeter", meter);
    }
    @Override protected void restore(NBTTagCompound t) {
        if (!t.hasKey("pcDev")) return;
        sw = t.getLong("pcSw");
        int[] dl = t.getIntArray("pcDev"), ty = t.getIntArray("pcType"), pa = t.getIntArray("pcPatch"), ab = t.getIntArray("pcBuilt");
        int d = t.getInteger("pcDirty");
        for (int f = 0; f < F; f++) {
            dev[f] = dl.length > f * 2 + 1 ? ((long) dl[f * 2] << 32) | (dl[f * 2 + 1] & 0xFFFFFFFFL) : 0;
            type[f] = f < ty.length ? ty[f] : 0; patch[f] = f < pa.length ? pa[f] : -1; asBuilt[f] = f < ab.length ? ab[f] : -1;
            dirty[f] = (d & (1 << f)) != 0;
        }
        meter = t.getString("pcMeter");
    }
}
