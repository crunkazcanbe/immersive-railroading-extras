package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.factory.conveyor.TileConveyor;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.*;

/**
 * Machine Vision Inspection Station (batch 7 E #106): a camera on a gantry arm over a factory conveyor (in front of it,
 * beside it or under it), with a ring light, that measures every part as it passes the camera line.
 * <ul>
 *   <li>a part's real error: parts welded on a TAUGHT path carry their weld error (Robot Teach Pendant), everything
 *   else the normal process spread (±0.35 mm for IR Extras parts, ±0.5 mm otherwise);</li>
 *   <li>the measurement adds the camera's own noise: FOCUS (one position is sharp), LIGHT (off = no image, too much =
 *   glare), EXPOSURE - and the optics drift as they warm up (CAL against the master gauge zeroes it);</li>
 *   <li>TOLERANCE ±0.25 .. ±2.0 mm: outside it the part is rejected - DIVERT (pushed off into the reject bin), COUNT ONLY,
 *   or STOP LINE (the conveyor stops); a part that passes has its weld record cleared (it stacks again);</li>
 *   <li>statistics: pass / fail, reject %, mean, sigma, Cp / Cpk, the last 120 measurements as a control chart.</li>
 * </ul>
 * Alarms: HIGH REJECT RATE (over 20 % of the last 50), REJECT BIN FULL, NO IMAGE, CALIBRATION DUE. 12 V + 120 / 240 V AC.
 */
public class TileVision extends DcsTile implements IFurniture {
    public static final double[] TOL = {0.25, 0.5, 0.75, 1.0, 1.5, 2.0};
    static final String[] LIGHT = {"OFF", "25%", "50%", "75%", "100%"}, EXPO = {"1/30", "1/60", "1/125", "1/250", "1/500"}, REJ = {"DIVERT", "COUNT ONLY", "STOP LINE"};
    static final double[] LIGHT_N = {9, 0.25, 0.08, 0.02, 0.15}, EXPO_N = {0.2, 0.06, 0, 0.06, 0.2};

    final InventoryBasic bin = new InventoryBasic("Reject bin", true, 27);
    int pass, fail, flashP, flashF;
    long calAt;
    double last = Double.NaN;
    final Trend meas = new Trend(120);
    private final Deque<Boolean> recent = new ArrayDeque<>();
    private final Set<TileConveyor.Load> seenLoads = Collections.newSetFromMap(new WeakHashMap<>());
    private String lastItem = "";

    public TileVision() { bin.addInventoryChangeListener(i -> markDirty()); }

    @Override public IInventory storage(int k) { return k == 0 ? bin : null; }
    @Override public String storeName(int k) { return "Reject bin"; }
    @Override public int storeSize(int k) { return 27; }
    @Override public void dropAll() { InventoryHelper.dropInventoryItems(world, pos, bin); }

    double tol() { return TOL[Math.floorMod(ctl.get("s_tol"), TOL.length)]; }
    int light() { return Math.floorMod(ctl.get("s_light"), LIGHT.length); }
    int focus() { return Math.floorMod(ctl.get("s_focus"), 7); }
    int expo() { return Math.floorMod(ctl.get("s_exp"), EXPO.length); }
    int rej() { return Math.floorMod(ctl.get("s_rej"), REJ.length); }
    boolean running() { return ctl.get("k_run") == 1; }
    /** the camera's own measurement noise (mm, one sigma) */
    double noise() { return 0.04 + 0.12 * Math.abs(focus() - 3) + LIGHT_N[light()] + EXPO_N[expo()]; }
    double drift() { return Math.min(0.8, (world.getTotalWorldTime() - calAt) / 1200.0 * 0.01); }
    boolean image() { return light() > 0; }

    @Override public String wiredName() { return "Vision inspection " + tag(); }
    @Override protected double watts() { return 60 + 40 * light(); }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : (running() ? "INSPECTING" : "stopped") + " · pass " + pass + " fail " + fail + " · tol ±" + tol() + " mm · " + (conveyor() == null ? "NO CONVEYOR" : "on belt"); }
    @Override public int wiredLamp() { return !live() ? 3 : rejectPct() > 20 || binFull() ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("pass", pass); m.put("fail", fail); m.put("tolMm", tol()); m.put("cpk", cpk()); m.put("supply", mains.what); }

    TileConveyor conveyor() {
        EnumFacing f = controlFacing();
        List<EnumFacing> look = new ArrayList<>(Arrays.asList(f, EnumFacing.DOWN, f.rotateY(), f.rotateYCCW(), f.getOpposite()));
        for (EnumFacing d : look) if (world.getTileEntity(pos.offset(d)) instanceof TileConveyor c) return c;
        return null;
    }

    boolean binFull() { for (int i = 0; i < bin.getSizeInventory(); i++) if (bin.getStackInSlot(i).isEmpty()) return false; return true; }
    int rejectPct() { if (recent.size() < 10) return 0; int f = 0; for (boolean b : recent) if (!b) f++; return f * 100 / recent.size(); }

    double[] stats() {
        float[] a = meas.get();
        if (a.length < 2) return new double[]{0, 0};
        double s = 0, q = 0;
        for (float v : a) s += v;
        double mu = s / a.length;
        for (float v : a) q += (v - mu) * (v - mu);
        return new double[]{mu, Math.sqrt(q / (a.length - 1))};
    }
    double cpk() { double[] st = stats(); return st[1] <= 1e-6 ? 0 : (tol() - Math.abs(st[0])) / (3 * st[1]); }
    double cp() { double[] st = stats(); return st[1] <= 1e-6 ? 0 : 2 * tol() / (6 * st[1]); }

    /** the part's true error, mm */
    double trueError(ItemStack s) {
        if (s.hasTagCompound() && s.getTagCompound().hasKey("irxDev")) return s.getTagCompound().getFloat("irxDev");
        double sig = s.getItem() == com.dogpound.railmap.proxy.CommonProxy.part ? 0.35 : 0.5;
        return world.rand.nextGaussian() * sig / 3;              // the process holds ±sig at 3 sigma
    }

    /** measure one part: the reading (mm) */
    double measure(ItemStack s) { return trueError(s) + drift() + world.rand.nextGaussian() * noise(); }

    @Override
    protected void fast() {
        if (flashP > 0) flashP--;
        if (flashF > 0) flashF--;
        if (!live() || !running()) return;
        TileConveyor c = conveyor();
        if (c == null) return;
        boolean changed = false;
        for (Iterator<TileConveyor.Load> it = c.loads.iterator(); it.hasNext(); ) {
            TileConveyor.Load l = it.next();
            if (!(l.prev < 0.5f && l.pos >= 0.5f) || seenLoads.contains(l)) continue;
            seenLoads.add(l);
            lastItem = l.stack.getDisplayName();
            if (!image()) { fail++; recent.addLast(false); flashF = 10; last = Double.NaN; if (rej() == 0 && divert(l.stack)) { it.remove(); changed = true; } continue; }
            double m = measure(l.stack);
            last = m;
            meas.add((float) m);
            boolean ok = Math.abs(m) <= tol();
            recent.addLast(ok);
            while (recent.size() > 50) recent.removeFirst();
            if (ok) {
                pass++; flashP = 10;
                if (l.stack.hasTagCompound() && l.stack.getTagCompound().hasKey("irxDev")) {   // inspected OK: the weld record is cleared
                    l.stack.getTagCompound().removeTag("irxDev");
                    if (l.stack.getTagCompound().isEmpty()) l.stack.setTagCompound(null);
                    changed = true;
                }
                PackSounds.play(world, pos, "ui.beep_ok", 0.3f, 1.6f);
            } else {
                fail++; flashF = 10;
                note(String.format(Locale.ROOT, "REJECT %s %+.2f mm (tol ±%.2f)", lastItem, m, tol()));
                if (rej() == 0) {
                    if (divert(l.stack)) { it.remove(); changed = true; PackSounds.play(world, pos, "machine.clunk", 0.6f, 1.5f); }
                    else { c.run = false; note("BIN FULL - line stopped"); changed = true; }
                } else if (rej() == 2) { c.run = false; changed = true; note("LINE STOPPED on reject"); }
            }
        }
        if (changed) { c.markDirty(); IBlockState s = world.getBlockState(c.getPos()); world.notifyBlockUpdate(c.getPos(), s, s, 2); }
    }

    boolean divert(ItemStack s) {
        ItemStack left = ItemHandlerHelper.insertItemStacked(new InvWrapper(bin), s.copy(), false);
        return left.isEmpty();
    }

    @Override
    protected void second() {
        if (calAt == 0) calAt = world.getTotalWorldTime();                           // new station: calibrated at the factory
        boolean on = live();
        TileConveyor c = conveyor();
        alarm("rej", on && running() && rejectPct() > 20, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "HIGH REJECT RATE " + rejectPct() + " % at vision station " + tag() + " - check the parts (taught weld path?) or the camera FOCUS / LIGHT");
        alarm("bin", on && binFull(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "REJECT BIN FULL at vision station " + tag() + " - empty it");
        alarm("img", on && running() && !image(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "NO IMAGE at vision station " + tag() + " - ring light OFF, every part fails");
        alarm("cal", on && running() && drift() > 0.3, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "CALIBRATION DUE at vision station " + tag() + String.format(Locale.ROOT, " - optics drifted %.2f mm, CAL with the master", drift()));
        double[] st = stats();
        put("run", on && running()); put("okL", on && flashP > 0); put("ngL", on && flashF > 0); put("binL", on && binFull()); put("calL", on && drift() > 0.3); put("img", on && image() && c != null);
        put("beltL", on && c != null);
        put("g_rej", rejectPct());
        put("g_meas", Double.isNaN(last) ? 50 : (int) Math.round(Math.max(0, Math.min(100, 50 + last / Math.max(0.1, tol()) * 25))));
        text("cnt", "P " + pass + " F " + fail);
        text("last", Double.isNaN(last) ? (running() && !image() ? "NO IMAGE" : "--") : String.format(Locale.ROOT, "%+.2f MM %s", last, Math.abs(last) <= tol() ? "OK" : "NG"));
        text("cpk", String.format(Locale.ROOT, "CPK %.2f S %.2f", cpk(), st[1]));
        text("tol", String.format(Locale.ROOT, "TOL %.2f %s", tol(), REJ[rej()].split(" ")[0]));
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        int n = switch (id) { case "s_tol" -> TOL.length; case "s_light" -> LIGHT.length; case "s_focus" -> 7; case "s_exp" -> EXPO.length; case "s_rej" -> REJ.length; default -> 0; };
        if (n == 0) return null;
        ctl.set(id, Math.floorMod(ctl.get(id) + (p != null && p.isSneaking() ? -1 : 1), n));
        String what = switch (id) { case "s_tol" -> "TOLERANCE ±" + tol() + " mm"; case "s_light" -> "RING LIGHT " + LIGHT[light()]; case "s_focus" -> "FOCUS " + (focus() + 1) + (focus() == 3 ? " (sharp)" : ""); case "s_exp" -> "EXPOSURE " + EXPO[expo()]; default -> "ON REJECT: " + REJ[rej()]; };
        note(what);
        return "§e" + what + String.format(Locale.ROOT, " §7(camera noise ±%.2f mm)", noise());
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("bin")) {                                                       // the reject bin door works dead too
            if (p == null) return "§7That is opened by hand";
            p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE, world, pos.getX(), pos.getY(), pos.getZ());
            return "";
        }
        return super.controlPress(id, p);
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "cal": calAt = world.getTotalWorldTime(); event("CALIBRATED against the master gauge (" + who(p) + ")"); PackSounds.play(world, pos, "ui.beep_ok", 0.6f, 1f); return "§aCalibrated - drift zeroed";
            case "rst": pass = 0; fail = 0; recent.clear(); meas.clear(); last = Double.NaN; event("counters reset (" + who(p) + ")"); return "§7Counters reset";
            case "restart": { TileConveyor c = conveyor(); if (c == null) return "§cNo conveyor"; c.run = true; c.markDirty(); return "§aLine restarted"; }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Vision Inspection " + tag(), (running() ? "§aINSPECTING" : "§7STOPPED") + " §f" + pass + "/" + fail, page, "CONTROL CHART", "CAMERA", "LOG");
        double[] st = stats();
        switch (page) {
            case 1 -> {
                s.line("§7Conveyor: §f" + (conveyor() == null ? "§cnone - put the station beside / over a factory conveyor" : "found, camera line at mid-belt"));
                s.line(String.format(Locale.ROOT, "§7Ring light §f%s  §7focus §f%d/7%s  §7exposure §f%s", LIGHT[light()], focus() + 1, focus() == 3 ? " (sharp)" : "", EXPO[expo()]));
                s.line(String.format(Locale.ROOT, "§7Camera noise §f±%.2f mm §7(1 sigma)   optics drift §f%+.2f mm §7since CAL", noise(), drift()));
                s.line("§7Gauge R&R: the camera's noise should be under a tenth of the tolerance - now §f" + String.format(Locale.ROOT, "%.0f %%", noise() * 6 / (2 * tol()) * 100));
                s.bar("NOISE", noise(), 1, noise() < 0.1 ? Pg.GREEN : Pg.RED, String.format(Locale.ROOT, "±%.2f mm", noise()));
                s.bar("DRIFT", drift(), 0.8, drift() < 0.3 ? Pg.GREEN : Pg.AMBER, String.format(Locale.ROOT, "%.2f mm", drift()));
                s.button("s_light", "LIGHT", Pg.AMBER).button("s_focus", "FOCUS", Pg.BLUE).button("s_exp", "EXPOSURE", Pg.CYAN).button("cal", "CALIBRATE", Pg.GREEN).button("s_rej", "ON REJECT", Pg.PURPLE);
            }
            case 2 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no rejects yet)"); }
            default -> {
                s.pen("MEAS mm", 0x60FF60, -2 * tol(), 2 * tol(), 0, meas.get()).pen("+TOL", 0xFF4040, -2 * tol(), 2 * tol(), tol(), new float[0]).pen("-TOL", 0xFF4040, -2 * tol(), 2 * tol(), -tol(), new float[0]).span("last 120 parts");
                s.line(String.format(Locale.ROOT, "§7Pass §a%d §7Fail §c%d §7reject §f%d %% §7(last 50)   §7last §f%s %s", pass, fail, rejectPct(), Double.isNaN(last) ? "--" : String.format(Locale.ROOT, "%+.2f mm", last), lastItem));
                s.line(String.format(Locale.ROOT, "§7Mean §f%+.3f mm  §7sigma §f%.3f mm  §7Cp §f%.2f  §7Cpk %s%.2f §7(1.33 = capable)  §7tol ±%.2f mm", st[0], st[1], cp(), cpk() >= 1.33 ? "§a" : cpk() >= 1 ? "§e" : "§c", cpk(), tol()));
                s.bar("REJECTS", rejectPct(), 100, rejectPct() > 20 ? Pg.RED : Pg.GREEN, rejectPct() + " %");
                s.bar("BIN", binCount(), 27 * 64, binFull() ? Pg.RED : Pg.GREY, binCount() + " items");
                s.button("s_tol", "TOLERANCE", Pg.PURPLE).button("cal", "CALIBRATE", Pg.GREEN).button("rst", "RESET COUNT", Pg.GREY).button("restart", "RESTART LINE", Pg.GREEN).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    int binCount() { int n = 0; for (int i = 0; i < bin.getSizeInventory(); i++) n += bin.getStackInSlot(i).getCount(); return n; }

    @Override
    protected void store(NBTTagCompound t) { t.setTag("bin", TileFurniture.save(bin)); t.setInteger("pass", pass); t.setInteger("fail", fail); t.setLong("calAt", calAt); }
    @Override
    protected void restore(NBTTagCompound t) { TileFurniture.load(bin, t.getCompoundTag("bin")); pass = t.getInteger("pass"); fail = t.getInteger("fail"); calAt = t.getLong("calAt"); }
}
