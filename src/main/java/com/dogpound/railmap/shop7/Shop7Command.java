package com.dogpound.railmap.shop7;

import cam72cam.immersiverailroading.entity.EntityRollingStock;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.safety.SafetyTile;
import com.dogpound.railmap.server.WearData;
import net.minecraft.command.ICommandSender;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 7 F commands:
 * /irextras alignrig [list|vehicle|drift <km>|selftest]      rigs, the alignment of the vehicle nearest you, age it by km (test), geometry check
 * /irextras vibration [box N|selftest]                       a reading of the nearest vehicle's axlebox N, spectrum maths check
 * /irextras wiringrack [list|selftest]                       racks, card test maths
 * /irextras partswasher [list|selftest]                      washers, washing chemistry + reman effect
 * /irextras reliability [list|report [1d|7d|30d|all]|selftest]  dashboards, the report, figure check
 * /irextras shop7 selftest                                   all five
 */
public final class Shop7Command {
    private Shop7Command() {}

    static final List<String> CMDS = Arrays.asList("alignrig", "vibration", "wiringrack", "partswasher", "reliability", "shop7");

    public static boolean command(World w, ICommandSender s, String[] a) {
        if (a.length == 0) return false;
        String c = a[0].toLowerCase(Locale.ROOT);
        if (!CMDS.contains(c)) return false;
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "list";
        try {
            switch (c) {
                case "alignrig" -> align(w, s, sub, a);
                case "vibration" -> vib(w, s, sub, a);
                case "wiringrack" -> { if (sub.equals("selftest")) pass(s, "Wiring test rack", rackTest()); else list(w, s, TileWiringRack.class); }
                case "partswasher" -> { if (sub.equals("selftest")) pass(s, "Parts washer", washTest()); else list(w, s, TilePartsWasher.class); }
                case "reliability" -> rel(w, s, sub, a);
                default -> {
                    pass(s, "Bogie alignment", alignTest());
                    pass(s, "Vibration analyzer", vibTest());
                    pass(s, "Wiring test rack", rackTest());
                    pass(s, "Parts washer", washTest());
                    pass(s, "Reliability", relTest(w));
                }
            }
        } catch (RuntimeException | LinkageError e) { say(s, "§c" + e); }
        return true;
    }

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    static void pass(ICommandSender s, String what, List<String> bad) {
        if (bad.isEmpty()) say(s, "§a" + what + " self-test PASSED");
        else for (String b : bad) say(s, "§c" + what + " FAIL: " + b);
    }

    static <T extends SafetyTile> void list(World w, ICommandSender s, Class<T> k) {
        int n = 0;
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList))
            if (k.isInstance(t) && !t.isInvalid()) { SafetyTile g = (SafetyTile) t; say(s, "§7" + t.getPos().getX() + " " + t.getPos().getY() + " " + t.getPos().getZ() + " §f" + g.wiredName() + " §7- " + g.gearState()); n++; }
        if (n == 0) say(s, "§7None loaded");
    }

    static EntityRollingStock nearest(World w, ICommandSender s) {
        BlockPos p = s.getPosition();
        EntityRollingStock v = Alignment.near(w, p, 12, false);
        if (v == null) say(s, "§cNo vehicle within 12 blocks");
        return v;
    }

    // ---- #72 ------------------------------------------------------------------------------------------------------------
    static void align(World w, ICommandSender s, String sub, String[] a) {
        switch (sub) {
            case "selftest" -> pass(s, "Bogie alignment", alignTest());
            case "vehicle", "drift" -> {
                EntityRollingStock v = nearest(w, s);
                if (v == null) return;
                WearData.Record r = WearData.get(w).of(v.getUUID());
                Shop7Data.Align al = Alignment.of(w, v.getUUID(), r.km);
                if (sub.equals("drift")) {
                    double km = a.length > 2 ? Double.parseDouble(a[2]) : 5000;
                    al.kmAt -= km;
                    Shop7Data.get(w).markDirty();
                    say(s, "§e" + Alignment.name(w, v) + " aged " + km + " km of bogie drift (test)");
                }
                float ww = r.wear[WearData.Part.WHEELS.ordinal()], bw = r.wear[WearData.Part.BEARINGS.ordinal()];
                for (int b = 0; b < 2; b++)
                    say(s, String.format(Locale.ROOT, "§7Bogie %s: tram §f%+.2f mm§7, yaw §f%+.2f mrad§7, dQ/Q §f%+.1f %%§7, ride §f%+.1f %+.1f %+.1f %+.1f mm", "AB".charAt(b),
                            Alignment.tram(v.getUUID(), al, b, r.km, ww), Alignment.yaw(v.getUUID(), al, b, r.km), Alignment.twist(v.getUUID(), al, b, r.km, bw),
                            Alignment.ride(v.getUUID(), al, b, 0, r.km, bw), Alignment.ride(v.getUUID(), al, b, 1, r.km, bw), Alignment.ride(v.getUUID(), al, b, 2, r.km, bw), Alignment.ride(v.getUUID(), al, b, 3, r.km, bw)));
                say(s, String.format(Locale.ROOT, "§7Wear factors: wheels §fx%.2f§7, bearings §fx%.2f§7 · %.0f km since baseline", Alignment.wheelFactor(w, v.getUUID(), r.km, ww), Alignment.bearingFactor(w, v.getUUID(), r.km, bw), r.km - al.kmAt));
            }
            default -> list(w, s, TileAlignRig.class);
        }
    }

    static List<String> alignTest() {
        List<String> bad = new ArrayList<>();
        UUID u = new UUID(0x1234L, 0x5678L);
        Shop7Data.Align a = new Shop7Data.Align();
        a.kmAt = 1000;
        double t0 = Math.abs(Alignment.tram(u, a, 0, 1000, 0)), t1 = Math.abs(Alignment.tram(u, a, 0, 21000, 0));
        if (t0 > 1e-6) bad.add("fresh baseline is not square");
        if (!(t1 > t0 + 0.5)) bad.add("tram does not drift with km (" + t1 + ")");
        double h0 = Alignment.ride(u, a, 1, 2, 5000, 0);
        a.h[1][2] += 1;
        if (Math.abs(Alignment.ride(u, a, 1, 2, 5000, 0) - h0 - 1) > 1e-6) bad.add("a shim does not lift its corner 1 mm");
        a.h[1][2] -= 1;
        double tw = Alignment.twist(u, a, 0, 1000, 0);
        a.h[0][0] += 2;
        if (!(Alignment.twist(u, a, 0, 1000, 0) > tw + 1.0)) bad.add("raising corner 1 does not load diagonal 1-3");
        double sum = 0;
        for (int c = 0; c < 4; c++) sum += Alignment.wheelLoad(3.0, c, 80, 4);
        if (Math.abs(sum - 80 * 9.81 / 8 * 4) > 1e-6) bad.add("wheel loads don't add up to the bogie's share");
        if (Math.abs(Alignment.ramp(0.8, 1.6) - 1) > 1e-9 || Math.abs(Alignment.ramp(5, 1.6) - 1.6) > 1e-9) bad.add("wear factor ramp");
        if (Math.abs(Alignment.seed(u, 3)) > 1) bad.add("seed out of range");
        return bad;
    }

    // ---- #75 ------------------------------------------------------------------------------------------------------------
    static void vib(World w, ICommandSender s, String sub, String[] a) {
        if (sub.equals("selftest")) { pass(s, "Vibration analyzer", vibTest()); return; }
        EntityRollingStock v = nearest(w, s);
        if (v == null) return;
        int box = sub.equals("box") && a.length > 2 ? Integer.parseInt(a[2]) - 1 : 0;
        NBTTagCompound r = Vibration.measure(w, v, box, w.rand);
        if (r.getBoolean("still")) { say(s, "§e" + r.getString("diag")); return; }
        say(s, String.format(Locale.ROOT, "§6%s axlebox %d/%d §7at %.0f km/h: §f%.2f mm/s §7zone §f%s§7, §f%.2f gE", Alignment.name(w, v), r.getInteger("box") + 1, r.getInteger("boxes"),
                r.getDouble("kmh"), r.getDouble("rms"), Vibration.ZONE[r.getInteger("zone")], r.getDouble("ge")));
        for (String d : r.getString("diag").split(";")) say(s, "§7  " + d);
    }

    static List<String> vibTest() {
        List<String> bad = new ArrayList<>();
        UUID u = new UUID(42, 4242);
        double fr = 60 / 3.6 / (Math.PI * 0.92);
        double[] d = Vibration.defects(fr);
        if (!(d[3] < fr && d[0] < d[1] && d[2] > fr)) bad.add("defect frequency order FTF < 1X < BSF, BPFO < BPFI");
        if (Math.abs(d[0] + d[1] - Vibration.NB * fr) > 1e-9) bad.add("BPFO + BPFI != Nb x 1X");
        float[] healthy = new float[5], worn = new float[5];
        worn[WearData.Part.BEARINGS.ordinal()] = 95;
        int boxes = 8, badBox = Vibration.badBox(u, boxes);
        NBTTagCompound h = Vibration.build(u, badBox, boxes, 60, 920, healthy, 0, 0, false, 0, 0, false, new Random(1));
        NBTTagCompound b = Vibration.build(u, badBox, boxes, 60, 920, worn, 0, 0, false, 0, 0, false, new Random(1));
        NBTTagCompound o = Vibration.build(u, (badBox + 1) % boxes, boxes, 60, 920, worn, 0, 0, false, 0, 0, false, new Random(1));
        if (h.getInteger("zone") != 0) bad.add("a healthy vehicle is not zone A (" + h.getDouble("rms") + ")");
        if (!h.getString("diag").startsWith("NO DEFECT")) bad.add("healthy diagnosis: " + h.getString("diag"));
        if (!b.getString("diag").contains("DEFECT")) bad.add("a 95 % bearing is not found: " + b.getString("diag"));
        if (!(b.getDouble("rms") > h.getDouble("rms") * 2)) bad.add("worn bearing does not raise the overall level");
        if (!(o.getDouble("ge") < b.getDouble("ge"))) bad.add("the bad axlebox does not stand out from its neighbour");
        NBTTagCompound f = Vibration.build(u, 0, 2, 60, 920, healthy, 40, 0, false, 0, 0, false, new Random(1));
        NBTTagCompound f2 = Vibration.build(u, 1, 2, 60, 920, healthy, 40, 0, false, 0, 0, false, new Random(1));
        if (!f.getString("diag").contains("FLAT") && !f2.getString("diag").contains("FLAT")) bad.add("a 40 mm wheel flat is not found");
        NBTTagCompound m = Vibration.build(u, 0, 8, 60, 920, healthy, 0, 2.0, false, 0, 0, false, new Random(1));
        if (!m.getString("diag").contains("2X")) bad.add("misalignment does not show as 2X: " + m.getString("diag"));
        if (!Vibration.build(u, 0, 8, 0, 920, worn, 0, 0, false, 0, 0, false, new Random(1)).getBoolean("still")) bad.add("reads a standing shaft");
        return bad;
    }

    // ---- #76 ------------------------------------------------------------------------------------------------------------
    static List<String> rackTest() {
        List<String> bad = new ArrayList<>();
        if (TileWiringRack.irMohm(100) < 999) bad.add("a new card's insulation is under 999 MOhm");
        if (TileWiringRack.irMohm(30) >= 20) bad.add("a 30 % core passes insulation");
        if (TileWiringRack.irMohm(70) < 20) bad.add("a 70 % card fails insulation");
        try {
            ItemStack core = ItemSpare.core(ItemSpare.Spare.CONTROL_CARD, 40, "test");
            if (Math.abs(TileWiringRack.cond(core) - 40) > 1e-3) bad.add("a core's condition is not read");
            if (!TileWiringRack.testable(core)) bad.add("control card cores are not testable");
            if (TileWiringRack.testable(ItemSpare.stack(ItemSpare.Spare.WHEELSET, 1))) bad.add("a wheelset counts as a wiring item");
            ItemStack fresh = ItemSpare.stack(ItemSpare.Spare.SIGNAL_MODULE, 1);
            if (TileWiringRack.cond(fresh) != 100) bad.add("a new module is not 100 %");
        } catch (RuntimeException e) { bad.add("spare items: " + e); }
        return bad;
    }

    // ---- #77 ------------------------------------------------------------------------------------------------------------
    static List<String> washTest() {
        List<String> bad = new ArrayList<>();
        double best = Washer.clean(2, 2, 2, true, 2, 0, true), neutral = Washer.clean(0, 2, 2, true, 2, 0, true), cold = Washer.clean(2, 0, 2, true, 2, 0, true);
        if (!(best > neutral && best > cold)) bad.add("caustic / hot is not the strongest");
        if (!(Washer.clean(1, 1, 1, true, 2, 0.8, true) < Washer.clean(1, 1, 1, true, 2, 0, true))) bad.add("an oily bath cleans as well as a fresh one");
        if (!(Washer.clean(1, 1, 1, true, 0, 0, true) < Washer.clean(1, 1, 1, true, 2, 0, true))) bad.add("plain water cleans as well as detergent");
        if (Math.abs(best - 0.92) > 1e-9) bad.add("best case is not 92 %");
        try {
            ItemStack card = ItemSpare.stack(ItemSpare.Spare.CONTROL_CARD, 1);
            boolean was = Shop7Config.washerDamage;
            Shop7Config.washerDamage = true;
            Washer.apply(card, 0.9, 2, 1, true);
            if (!card.getTagCompound().getBoolean("wdmg")) bad.add("caustic does not destroy a control card");
            ItemStack core = ItemSpare.core(ItemSpare.Spare.TRACTION_MOTOR, 60, "test");
            Washer.apply(core, 0.85, 1, 1, false);
            if (Math.abs(core.getTagCompound().getFloat("core") - 57) > 1e-3) bad.add("undried steel does not flash-rust 3 %");
            if (Math.abs(Washer.uncFactor(core) - (1 - 0.5 * 0.85)) > 1e-3) bad.add("reman uncertainty does not tighten");
            if (Math.abs(Washer.condBonus(core) - 2.5) > 1e-3) bad.add("reman condition bonus");
            Shop7Config.washerDamage = was;
        } catch (RuntimeException e) { bad.add("spare items: " + e); }
        return bad;
    }

    // ---- #80 ------------------------------------------------------------------------------------------------------------
    static void rel(World w, ICommandSender s, String sub, String[] a) {
        switch (sub) {
            case "selftest" -> pass(s, "Reliability", relTest(w));
            case "report" -> {
                int p = 3;
                if (a.length > 2) p = Math.max(0, Arrays.asList("1d", "7d", "30d", "all").indexOf(a[2].toLowerCase(Locale.ROOT)));
                Reliability.Stats st = Reliability.compute(w, p, null);
                TileReliability dummy = new TileReliability();
                for (String l : dummy.report(st)) say(s, "§7" + l);
            }
            default -> list(w, s, TileReliability.class);
        }
    }

    static List<String> relTest(World w) {
        List<String> bad = new ArrayList<>();
        for (int p = 0; p < 4; p++) {
            Reliability.Stats s = Reliability.compute(w, p, null);
            if (s.failures > 0 && Math.abs(s.mdbf - s.km / s.failures) > 1e-6) bad.add("MDBF != km / failures");
            if (s.availability < 0 || s.availability > 100) bad.add("availability out of range");
            if (s.inService > s.units) bad.add("more in service than units");
        }
        if (!Reliability.shortDef("rolling_stock/locomotives/a1_peppercorn.json").equals("a1_peppercorn")) bad.add("fleet names");
        return bad;
    }
}
