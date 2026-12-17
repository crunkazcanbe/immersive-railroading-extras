package com.dogpound.railmap.shop7;

import cam72cam.immersiverailroading.entity.EntityRollingStock;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.DepotTile;
import com.dogpound.railmap.depot.Diagnostics;
import com.dogpound.railmap.depot.FleetData;
import com.dogpound.railmap.ops6.Alarms6;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.server.WearData;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.track.Rails;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraftforge.common.util.Constants;

import java.util.*;

/**
 * Bogie Alignment Rig (batch 7 F #72): a pit-side fixture with hydraulic clamps, a laser tracker on a mast, load cells
 * under each wheel and drive rollers. Park a vehicle over it, CLAMP (mains for the hydraulics), LASER key on, MEASURE:
 * tram (diagonal difference) and axle parallelism of both bogies, the four ride heights and wheel loads, the diagonal
 * load imbalance. Then pick BOGIE / CORNER / ADJUST (TRAM / YAW / SHIM) and work ADJ + / ADJ -: the axle-guide liners
 * move the axles, a shim (an iron nugget from the SHIMS drawer) lifts a corner 1 mm. Re-MEASURE, then PRINT the
 * alignment certificate (a book, into the TRAY): a pass re-baselines the vehicle. ROTATE spins the wheelsets on the
 * rollers (30 km/h) so the Vibration Analyzer can read the bearings with the vehicle standing.
 */
public class TileAlignRig extends DepotTile implements PacketOps6.Screen {
    static final String[] ADJ = {"TRAM", "YAW", "SHIM"};
    UUID unit;
    String unitName = "";
    int phase;                // 0 free, 1 clamped, 2 measuring, 3 measured
    int t;
    double hyd;               // clamp hydraulic pressure, bar
    final double[] tram = new double[2], yaw = new double[2], twist = new double[2];
    final double[][] ride = new double[2][4], load = new double[2][4];
    int certs, adjusts;
    private final LinkedList<String> log = new LinkedList<>();

    public TileAlignRig() {
        super(new String[]{"shims", "tray"}, new String[]{"Shim drawer (iron nuggets = 1 mm shim packs)", "Report tray (alignment certificates)"}, new int[]{9, 9});
    }

    @Override public String wiredName() { return "Bogie alignment rig"; }
    @Override protected boolean usesMains() { return true; }
    @Override protected long load() { return rotating() ? 40 : phase == 2 ? 8 : phase > 0 ? 3 : 1; }
    @Override public String gearState() {
        return !powered() ? "NO 12 V" : new String[]{"free", "clamped", "measuring", "measured"}[phase] + (unit == null ? "" : " · " + unitName) + (phase == 3 ? (inTol() ? " · IN TOLERANCE" : " · OUT OF TOLERANCE") : "")
                + (!mains.ok() ? " · " + mains.what : "");
    }
    @Override public void gearInfo(Map<String, Object> m) { super.gearInfo(m); m.put("phase", phase); m.put("certs", certs); if (phase == 3) for (int b = 0; b < 2; b++) { m.put("tram" + b, tram[b]); m.put("yaw" + b, yaw[b]); m.put("twist" + b, twist[b]); } }

    int bogie() { return Math.floorMod(ctl.get("s_bogie"), 2); }
    int corner() { return Math.floorMod(ctl.get("s_corner"), 4); }
    int adj() { return Math.floorMod(ctl.get("s_adj"), 3); }
    boolean rotating() { return phase >= 1 && ctl.get("s_rot") == 1 && mains.ok() && ctl.get("m_estop") == 0 && powered(); }

    boolean inTol(int b) {
        if (Math.abs(tram[b]) > Shop7Config.tramTolMm || Math.abs(yaw[b]) > Shop7Config.yawTolMrad || Math.abs(twist[b]) > Shop7Config.loadTolPct) return false;
        for (int c = 0; c < 4; c++) if (Math.abs(ride[b][c]) > Shop7Config.rideTolMm) return false;
        return true;
    }
    boolean inTol() { return inTol(0) && inTol(1); }

    EntityRollingStock vehicle() {
        if (unit == null) return null;
        try {
            for (EntityRollingStock s : cam72cam.mod.world.World.get(world).getEntities(EntityRollingStock.class))
                if (s.getUUID().equals(unit) && !s.isDead() && pos.distanceSqToCenter(s.getPosition().x, pos.getY() + 0.5, s.getPosition().z) < 36) return s;
        } catch (LinkageError | RuntimeException ignored) { }
        return null;
    }

    void note(String s) { log.addFirst(DepotClock.stamp(world) + " " + s); while (log.size() > 20) log.removeLast(); }

    @Override
    protected String mechanical(String id, EntityPlayer who) {
        if (id.equals("m_estop")) {
            ctl.set(id, ctl.get(id) == 1 ? 0 : 1);
            if (ctl.get(id) == 1) { if (phase == 2) phase = 1; Recorder.event(world, "Bogie alignment rig: E-STOP" + (unit == null ? "" : " with " + unitName + " clamped")); }
            return ctl.get(id) == 1 ? "§cE-STOP - rollers and laser stopped" : "§aE-stop released";
        }
        return null;
    }

    @Override
    protected String press(String id, EntityPlayer who) {
        switch (id) {
            case "clamp" -> {
                if (phase != 0) return "§7Already clamped: " + unitName;
                if (ctl.get("m_estop") == 1) return "§cE-STOP is in";
                EntityRollingStock s = Alignment.near(world, pos, 4, true);
                if (s == null) return "§cNo vehicle standing over the rig";
                if (!mains.ok()) return "§cNo mains - the clamps are hydraulic (" + mains.what + ")";
                unit = s.getUUID(); unitName = Alignment.name(world, s); phase = 1; t = 0;
                PackSounds.play(world, pos, "machine.jack", 0.8f, 1.0f);
                note("CLAMPED " + unitName);
                return "§aClamped " + unitName + " - load cells under every wheel";
            }
            case "unclamp" -> { return unclamp(who == null ? "console" : who.getName()); }
            case "measure" -> {
                if (phase == 0) return "§cCLAMP a vehicle first";
                if (phase == 2) return "§7Measuring...";
                if (ctl.get("k_laser") == 0) return "§cLaser key OFF - turn LASER on to measure";
                if (rotating()) return "§cStop the rollers (ROTATE OFF) - it measures a standing vehicle";
                phase = 2; t = 0;
                PackSounds.play(world, pos, "ui.beep_ok", 0.5f, 1.4f);
                return "§aLaser tracker sweeping both bogies...";
            }
            case "adjp", "adjm" -> { return adjust(id.equals("adjp") ? 1 : -1, who); }
            case "print" -> { return print(who); }
            case "ack" -> { AlarmManager.get(world).clear("align:" + pos.toLong()); return "§7Alarm acknowledged"; }
            case "screen" -> { PacketOps6.open(who, this, 0); return ""; }
            default -> { return null; }
        }
    }

    String unclamp(String who) {
        if (phase == 0) return "§7Nothing clamped";
        if (rotating()) return "§cStop the rollers first (ROTATE OFF)";
        note("UNCLAMPED " + unitName + " (" + who + ")");
        if (unit != null) Alignment.ROT.remove(unit);
        unit = null; phase = 0;
        Alarms6.set(world, "align:" + pos.toLong(), false, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "", pos);
        PackSounds.play(world, pos, "machine.jack", 0.8f, 0.85f);
        return "§aUnclamped - the vehicle can move";
    }

    String adjust(int dir, EntityPlayer who) {
        if (phase < 1 || unit == null) return "§cCLAMP a vehicle first";
        if (phase == 2) return "§7Wait for the measurement";
        if (rotating()) return "§cNot with the rollers turning";
        if (ctl.get("m_estop") == 1) return "§cE-STOP is in";
        WearData.Record r = WearData.get(world).of(unit);
        Shop7Data.Align a = Alignment.of(world, unit, r.km);
        int b = bogie(), c = corner();
        String what;
        switch (adj()) {
            case 0 -> { a.tram[b] += dir * 0.5f; what = String.format(Locale.ROOT, "bogie %s tram %s0.5 mm (axle-guide liner)", "AB".charAt(b), dir > 0 ? "+" : "-"); }
            case 1 -> { a.yaw[b] += dir * 0.2f; what = String.format(Locale.ROOT, "bogie %s axle yaw %s0.2 mrad", "AB".charAt(b), dir > 0 ? "+" : "-"); }
            default -> {
                if (dir > 0) {
                    if (a.shims[b][c] >= 10) return "§cCorner " + (c + 1) + " already has 10 mm of shims - the spring set is tired: change it";
                    if (takeNugget() == 0) return "§cNo shim packs in the SHIMS drawer (iron nuggets)";
                    a.shims[b][c]++; a.h[b][c] += 1;
                } else {
                    if (a.shims[b][c] <= 0) return "§7No shims under corner " + (c + 1);
                    a.shims[b][c]--; a.h[b][c] -= 1;
                    if (!com.dogpound.railmap.depot.Stores.put(store(0), new ItemStack(Items.IRON_NUGGET))) world.spawnEntity(new EntityItem(world, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, new ItemStack(Items.IRON_NUGGET)));
                }
                what = String.format(Locale.ROOT, "bogie %s corner %d shim %s1 mm (%d mm now)", "AB".charAt(b), c + 1, dir > 0 ? "+" : "-", a.shims[b][c]);
            }
        }
        a.adjustments++;
        adjusts++;
        Shop7Data.get(world).markDirty();
        if (phase == 3) phase = 1;                                           // the readings are stale now
        PackSounds.play(world, pos, "machine.clunk", 0.5f, 1.2f);
        note("ADJ " + what);
        return "§a" + what + " - MEASURE again";
    }

    /** one iron nugget out of the shim drawer (count taken) */
    private int takeNugget() {
        for (int i = 0; i < store(0).getSizeInventory(); i++) {
            ItemStack s = store(0).getStackInSlot(i);
            if (s.getItem() == Items.IRON_NUGGET) { s.shrink(1); if (s.isEmpty()) store(0).setInventorySlotContents(i, ItemStack.EMPTY); store(0).markDirty(); return 1; }
        }
        return 0;
    }

    int shimsInDrawer() { int n = 0; for (int i = 0; i < store(0).getSizeInventory(); i++) if (store(0).getStackInSlot(i).getItem() == Items.IRON_NUGGET) n += store(0).getStackInSlot(i).getCount(); return n; }

    void measureNow() {
        WearData.Record r = WearData.get(world).of(unit);
        Shop7Data.Align a = Alignment.of(world, unit, r.km);
        EntityRollingStock s = vehicle();
        double tonnes = s == null ? 40 : Rails.tonnes(s);
        int axles = s == null ? 4 : Rails.axles(s);
        float ww = r.wear[WearData.Part.WHEELS.ordinal()], bw = r.wear[WearData.Part.BEARINGS.ordinal()];
        for (int b = 0; b < 2; b++) {
            tram[b] = Alignment.tram(unit, a, b, r.km, ww) + world.rand.nextGaussian() * 0.05;      // laser tracker: +-0.05 mm
            yaw[b] = Alignment.yaw(unit, a, b, r.km) + world.rand.nextGaussian() * 0.02;
            twist[b] = Alignment.twist(unit, a, b, r.km, bw);
            for (int c = 0; c < 4; c++) {
                ride[b][c] = Alignment.ride(unit, a, b, c, r.km, bw) + world.rand.nextGaussian() * 0.1;
                load[b][c] = Alignment.wheelLoad(twist[b], c, tonnes, axles) * (1 + world.rand.nextGaussian() * 0.003);
            }
        }
        phase = 3;
        boolean ok = inTol();
        note(String.format(Locale.ROOT, "MEASURED %s: A %.1f mm/%.2f mrad/%.1f%%  B %.1f mm/%.2f mrad/%.1f%% %s", unitName, tram[0], yaw[0], twist[0], tram[1], yaw[1], twist[1], ok ? "IN TOL" : "OUT"));
        if (Alarms6.set(world, "align:" + pos.toLong(), !ok, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BOGIE ALIGNMENT OUT OF TOLERANCE: " + unitName + " at the rig " + pos.getX() + "," + pos.getZ() + " - adjust before release", pos))
            Recorder.event(world, "Bogie alignment rig: " + unitName + " out of tolerance");
        PackSounds.play(world, pos, ok ? "ui.beep_ok" : "ui.beep_error", 0.6f, 1.0f);
    }

    String print(EntityPlayer who) {
        if (phase != 3 || unit == null) return "§cMEASURE first (after any adjustment too)";
        WearData.Record r = WearData.get(world).of(unit);
        Shop7Data.Align a = Alignment.of(world, unit, r.km);
        boolean ok = inTol();
        FleetData f = FleetData.get(world);
        FleetData.Comp ws = f.comp(f.unit(unit), FleetData.Kind.WHEELS, world.getTotalWorldTime());
        List<String> l = new ArrayList<>();
        l.add("BOGIE ALIGNMENT CERTIFICATE");
        l.add(DepotClock.stamp(world) + " rig " + pos.getX() + "," + pos.getZ());
        l.add("Vehicle: " + unitName);
        l.add(String.format(Locale.ROOT, "Odometer %.1f km, wheels %.0f mm", r.km, ws.diameter <= 0 ? 920 : ws.diameter));
        for (int b = 0; b < 2; b++) {
            l.add("-- BOGIE " + "AB".charAt(b) + (inTol(b) ? " PASS" : " FAIL") + " --");
            l.add(String.format(Locale.ROOT, "Tram %.2f mm (tol %.1f)", tram[b], Shop7Config.tramTolMm));
            l.add(String.format(Locale.ROOT, "Axle yaw %.2f mrad (tol %.1f)", yaw[b], Shop7Config.yawTolMrad));
            l.add(String.format(Locale.ROOT, "dQ/Q %.1f %% (tol %.0f)", twist[b], Shop7Config.loadTolPct));
            for (int c = 0; c < 4; c++) l.add(String.format(Locale.ROOT, " C%d ride %+.1f mm Q %.1f kN shims %d", c + 1, ride[b][c], load[b][c], a.shims[b][c]));
        }
        l.add(ok ? "RESULT: PASS - fit for service" : "RESULT: FAIL - adjust and re-measure");
        l.add("Inspector: " + (who == null ? "console" : who.getName()));
        ItemStack book = Diagnostics.book("Alignment " + unitName, "Alignment rig", l);
        if (!com.dogpound.railmap.depot.Stores.put(store(1), book)) world.spawnEntity(new EntityItem(world, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, book));
        if (ok) {                                                            // a pass: the measured state is the new baseline
            for (int b = 0; b < 2; b++) {
                a.tram[b] = (float) tram[b]; a.yaw[b] = (float) yaw[b];
                for (int c = 0; c < 4; c++) a.h[b][c] = (float) ride[b][c];
            }
            a.kmAt = r.km;
            a.certTick = world.getTotalWorldTime();
        }
        a.certPass = ok;
        Shop7Data.get(world).markDirty();
        certs++;
        f.unit(unit).note(world, "bogie alignment " + (ok ? "PASSED" : "FAILED") + " at the rig");
        Recorder.event(world, "Bogie alignment certificate: " + unitName + (ok ? " PASS" : " FAIL"));
        note("CERT " + (ok ? "PASS " : "FAIL ") + unitName);
        return ok ? "§aCertificate printed: PASS - in the report tray" : "§6Certificate printed: FAIL - adjust, re-measure, print again";
    }

    @Override
    protected void work() {
        if (age % 10 != 0) return;
        if (phase > 0 && vehicle() == null && age % 20 == 0) {               // it was taken away (or moved) while clamped
            Recorder.event(world, "Bogie alignment rig: " + unitName + " gone while clamped");
            if (unit != null) Alignment.ROT.remove(unit);
            unit = null; phase = 0;
        }
        hyd += ((phase > 0 && mains.ok() ? 160 : 0) - hyd) * 0.3;
        if (phase == 2 && powered() && ctl.get("m_estop") == 0) {
            t += 10;
            if (t % 20 == 0) PackSounds.play(world, pos, "ui.beep_ok", 0.25f, 1.8f);
            if (t >= 60) measureNow();
        }
        if (rotating() && unit != null) Alignment.ROT.put(unit, world.getTotalWorldTime() + 30);
        if (age % 20 != 0) return;
        boolean on = powered();
        put("pwr", on); put("mains", mains.ok()); put("clamp", phase > 0); put("laser", on && ctl.get("k_laser") == 1); put("rot", rotating());
        put("meas", phase == 2); put("done", phase == 3);
        boolean m = phase == 3;
        put("okA", m && inTol(0)); put("okB", m && inTol(1)); put("out", m && !inTol());
        int b = bogie();
        for (int c = 0; c < 4; c++) put("c" + (c + 1), m && Math.abs(ride[b][c]) <= Shop7Config.rideTolMm ? 1 : 0);
        put("g_hyd", (int) Math.round(hyd));
        put("g_twist", m ? (int) Math.round(Math.abs(twist[b]) * 10) : 0);
        put("g_tram", m ? (int) Math.round(Math.abs(tram[b]) * 10) : 0);
        text("tramA", m ? String.format(Locale.ROOT, "%+.2f", tram[0]) : "--");
        text("tramB", m ? String.format(Locale.ROOT, "%+.2f", tram[1]) : "--");
        text("yawA", m ? String.format(Locale.ROOT, "%+.2f", yaw[0]) : "--");
        text("yawB", m ? String.format(Locale.ROOT, "%+.2f", yaw[1]) : "--");
        text("twist", m ? String.format(Locale.ROOT, "%+.1f", twist[b]) : "--");
        for (int c = 0; c < 4; c++) {
            text("q" + (c + 1), m ? String.format(Locale.ROOT, "%.1f", load[b][c]) : "--");
            text("h" + (c + 1), m ? String.format(Locale.ROOT, "%+.1f", ride[b][c]) : "--");
        }
        Shop7Data.Align a = unit == null ? null : Shop7Data.get(world).align.get(unit);
        text("sh", a == null ? "-" : String.valueOf(a.shims[b][corner()]));
        text("drawer", String.valueOf(shimsInDrawer()));
        text("line1", ctl.get("m_estop") == 1 ? "E-STOP IN" : !mains.ok() ? "NO MAINS" : phase == 0 ? "READY - PARK + CLAMP" : phase == 2 ? "MEASURING " + Math.min(100, t * 100 / 60) + "%"
                : phase == 1 ? (rotating() ? "ROLLERS 30 KM/H" : "CLAMPED - MEASURE") : inTol() ? "IN TOLERANCE - PRINT" : "OUT OF TOLERANCE - ADJUST");
        text("line2", unit == null ? "" : cut(unitName.toUpperCase(Locale.ROOT), 22) + "  BOGIE " + "AB".charAt(b) + " " + ADJ[adj()] + " C" + (corner() + 1));
    }

    // ---- screen ------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Bogie Alignment Rig " + pos.getX() + "," + pos.getZ(), !powered() ? "§cNO 12 V" : !mains.ok() ? "§cNO MAINS" : phase == 0 ? "§7FREE" : "§a" + unitName, page,
                "GEOMETRY", "WHEEL LOADS", "ADJUST", "LOG", "LIMITS");
        boolean m = phase == 3;
        switch (page) {
            case 1 -> {
                for (int b = 0; b < 2; b++) for (int c = 0; c < 4; c++) {
                    double q = m ? load[b][c] : 0, q0 = m ? (load[b][0] + load[b][1] + load[b][2] + load[b][3]) / 4 : 1;
                    double dev = m ? (q / q0 - 1) * 100 : 0;
                    s.bar("BOGIE " + "AB".charAt(b) + " WHEEL " + (c + 1), Math.min(2, q / Math.max(1e-6, q0)), 2, Math.abs(dev) > Shop7Config.loadTolPct / 2 ? Scr.RED : Scr.GREEN,
                            m ? String.format(Locale.ROOT, "%.1f kN  (%+.1f %%)", q, dev) : "not measured");
                }
                if (m) s.line(String.format(Locale.ROOT, "§7Diagonal dQ/Q: A §f%+.1f %%§7, B §f%+.1f %%§7 (limit %.0f %%)", twist[0], twist[1], Shop7Config.loadTolPct));
            }
            case 2 -> {
                Shop7Data.Align a = unit == null ? null : Shop7Data.get(world).align.get(unit);
                s.line("§7Selected: §fbogie " + "AB".charAt(bogie()) + "  corner " + (corner() + 1) + "  adjust " + ADJ[adj()]);
                s.line("§7Shim packs in the drawer: §f" + shimsInDrawer() + (a == null ? "" : "  §7under this corner: §f" + a.shims[bogie()][corner()] + " mm"));
                s.line("§7TRAM moves the axle-guide liners 0.5 mm, YAW turns an axle 0.2 mrad, SHIM lifts a corner 1 mm");
                s.line(phase == 3 ? "§aReadings are fresh" : phase == 1 ? "§eReadings stale - MEASURE again" : "§7Clamp a vehicle");
                for (int b = 0; b < 2; b++) s.button("bog" + b, "BOGIE " + "AB".charAt(b), b == bogie() ? Scr.GREEN : Scr.GREY);
                for (int c = 0; c < 4; c++) s.button("cor" + c, "CORNER " + (c + 1), c == corner() ? Scr.GREEN : Scr.GREY);
                for (int k = 0; k < 3; k++) s.button("adj" + k, ADJ[k], k == adj() ? Scr.BLUE : Scr.GREY);
                s.button("adjp", "ADJ +", Scr.AMBER).button("adjm", "ADJ -", Scr.AMBER).button("measure", "MEASURE", Scr.GREEN).button("print", "PRINT CERT", Scr.BLUE);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(nothing yet)"); }
            case 4 -> {
                s.line(String.format(Locale.ROOT, "§7Tram (diagonal difference): §f±%.1f mm", Shop7Config.tramTolMm));
                s.line(String.format(Locale.ROOT, "§7Axle parallelism: §f±%.1f mrad", Shop7Config.yawTolMrad));
                s.line(String.format(Locale.ROOT, "§7Diagonal wheel-load imbalance dQ/Q: §f±%.0f %%", Shop7Config.loadTolPct));
                s.line(String.format(Locale.ROOT, "§7Ride height per corner: §f±%.1f mm", Shop7Config.rideTolMm));
                s.line("§7Out of square: wheel wear up to §fx" + Shop7Config.alignWearMax + (Shop7Config.alignmentWear ? "" : " §8(off in config)"));
                s.line("§7Supply: §f" + mains.what + "  §7certificates printed: §f" + certs + "  §7adjustments: §f" + adjusts);
            }
            default -> {
                s.bar("CLAMP HYDRAULICS", hyd, 200, hyd > 120 ? Scr.GREEN : Scr.AMBER, Math.round(hyd) + " bar");
                for (int b = 0; b < 2; b++) {
                    s.bar("TRAM BOGIE " + "AB".charAt(b), m ? Math.min(3, Math.abs(tram[b]) / Shop7Config.tramTolMm) : 0, 3, m && Math.abs(tram[b]) > Shop7Config.tramTolMm ? Scr.RED : Scr.GREEN,
                            m ? String.format(Locale.ROOT, "%+.2f mm", tram[b]) : "--");
                    s.bar("YAW BOGIE " + "AB".charAt(b), m ? Math.min(3, Math.abs(yaw[b]) / Shop7Config.yawTolMrad) : 0, 3, m && Math.abs(yaw[b]) > Shop7Config.yawTolMrad ? Scr.RED : Scr.GREEN,
                            m ? String.format(Locale.ROOT, "%+.2f mrad", yaw[b]) : "--");
                }
                if (m) for (int b = 0; b < 2; b++)
                    s.line(String.format(Locale.ROOT, "§7Bogie %s ride: §f%+.1f %+.1f %+.1f %+.1f mm  %s", "AB".charAt(b), ride[b][0], ride[b][1], ride[b][2], ride[b][3], inTol(b) ? "§aPASS" : "§cFAIL"));
                else s.line(phase == 0 ? "§7Park a vehicle over the rig and CLAMP" : "§7MEASURE (LASER key on)");
                s.button("clamp", "CLAMP", Scr.GREEN).button("measure", "MEASURE", Scr.BLUE).button("print", "PRINT CERT", Scr.BLUE).button("unclamp", "UNCLAMP", Scr.GREY);
                s.button("rot", ctl.get("s_rot") == 1 ? "ROTATE -> OFF" : "ROTATE -> ON", ctl.get("s_rot") == 1 ? Scr.AMBER : Scr.GREY);
                s.button("laser", ctl.get("k_laser") == 1 ? "LASER -> OFF" : "LASER -> ON", ctl.get("k_laser") == 1 ? Scr.RED : Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("bog")) { ctl.set("s_bogie", a.charAt(3) - '0'); controlsChanged(); return "§7Bogie " + "AB".charAt(bogie()); }
        if (a.startsWith("cor")) { ctl.set("s_corner", a.charAt(3) - '0'); controlsChanged(); return "§7Corner " + (corner() + 1); }
        if (a.startsWith("adj") && a.length() == 4 && Character.isDigit(a.charAt(3))) { ctl.set("s_adj", a.charAt(3) - '0'); controlsChanged(); return "§7Adjust " + ADJ[adj()]; }
        if (a.equals("rot")) { ctl.set("s_rot", ctl.get("s_rot") == 1 ? 0 : 1); controlsChanged(); return ctl.get("s_rot") == 1 ? "§eROTATE ON" : "§7ROTATE OFF"; }
        if (a.equals("laser")) { ctl.set("k_laser", ctl.get("k_laser") == 1 ? 0 : 1); controlsChanged(); return ctl.get("k_laser") == 1 ? "§cLASER ON - class 2, don't stare into it" : "§7LASER OFF"; }
        return com.dogpound.railmap.controls.IControlled.operate(this, a, p);
    }

    @Override public void invalidate() { super.invalidate(); if (unit != null) Alignment.ROT.remove(unit); }

    @Override
    protected void saveExtra(NBTTagCompound tag) {
        if (unit != null) tag.setString("unit", unit.toString());
        tag.setString("uname", unitName); tag.setInteger("phase", phase == 2 ? 1 : phase); tag.setInteger("certs", certs); tag.setInteger("adjs", adjusts);
        NBTTagList l = new NBTTagList();
        for (String s : log) l.appendTag(new NBTTagString(s));
        tag.setTag("log", l);
        if (phase == 3) {
            int[] v = new int[2 * 3 + 16];
            for (int b = 0; b < 2; b++) {
                v[b * 3] = (int) Math.round(tram[b] * 1000); v[b * 3 + 1] = (int) Math.round(yaw[b] * 1000); v[b * 3 + 2] = (int) Math.round(twist[b] * 1000);
                for (int c = 0; c < 4; c++) { v[6 + b * 8 + c] = (int) Math.round(ride[b][c] * 1000); v[6 + b * 8 + 4 + c] = (int) Math.round(load[b][c] * 1000); }
            }
            tag.setIntArray("meas", v);
        }
    }

    @Override
    protected void loadExtra(NBTTagCompound tag) {
        try { unit = tag.hasKey("unit") ? UUID.fromString(tag.getString("unit")) : null; } catch (IllegalArgumentException e) { unit = null; }
        unitName = tag.getString("uname"); phase = tag.getInteger("phase"); certs = tag.getInteger("certs"); adjusts = tag.getInteger("adjs");
        log.clear();
        NBTTagList l = tag.getTagList("log", Constants.NBT.TAG_STRING);
        for (int i = 0; i < l.tagCount(); i++) log.add(l.getStringTagAt(i));
        int[] v = tag.getIntArray("meas");
        if (v.length == 22) for (int b = 0; b < 2; b++) {
            tram[b] = v[b * 3] / 1000.0; yaw[b] = v[b * 3 + 1] / 1000.0; twist[b] = v[b * 3 + 2] / 1000.0;
            for (int c = 0; c < 4; c++) { ride[b][c] = v[6 + b * 8 + c] / 1000.0; load[b][c] = v[6 + b * 8 + 4 + c] / 1000.0; }
        }
        if (phase == 3 && v.length != 22) phase = 1;
    }
}
