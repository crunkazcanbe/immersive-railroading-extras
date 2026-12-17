package com.dogpound.railmap.steel8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 220 t Ladle Crane (batch 8 A #2): a four-girder foundry overhead travelling crane on a building runway, worked from its
 * ground control station (12 V + 480 V 3φ off the runway conductor bars). The bridge (long travel) runs along the runway
 * to your left as you face the panel (AWAY), up to SPAN blocks; the trolley (cross travel) runs out over the bay behind the station up to
 * WIDTH blocks; the main hoist carries the ladle. The bridge is 12 m up; it and the hook, ropes and ladle are drawn live.
 * <p>
 * The ladle is a real pendulum on the ropes (length = bridge height - hook height): accelerating the bridge or trolley
 * swings it, an end stop jerks it. ANTI-SWAY (key) feeds the swing back into the drive acceleration (critically damped
 * by the rope length) the way crane anti-sway controllers do; without it you have to "catch" the swing by hand. Over
 * S8Config.spillSwayDeg with steel in the ladle it slops over - a MOLTEN STEEL SPILL; hitting a building with the ladle
 * stops the crane and spills it too.
 * <p>
 * The crane finds every ladle spot (BOF ladle car, LF car, caster turret arms) under its runway. DEST picks one, GO
 * raises to travel height, travels (shaping the motion) and lowers to the set-down height; HOOK ON lifts the ladle off
 * a spot, SET DOWN puts it on one. Manual LT / CT / HOIST selectors with CREEP / SLOW / FAST speed.
 */
public class TileLadleCrane extends S8Tile {
    public static final double BRIDGE_H = 12, LADLE_H = 1.75, SWL = 220, LADLE_TARE = 55, HOOK_T = 12;
    static final int[] SPAN = {12, 16, 24, 32}, WIDTH = {6, 8, 10, 12};
    static final double[] SPEED = {0.1, 0.4, 1.0};
    static final double LT_V = 1.6, CT_V = 0.8, H_V = 0.25, ACC = 0.4, G = 9.81, DT = 0.05;

    public double x, z = 2, hy = 9, vx, vz, vy, thx, thz, wx, wz;
    public ItemStack load = ItemStack.EMPTY;
    boolean mc;
    int auto, spillCd, hitCd;
    double tx, tz, ty;
    final List<Object[]> dests = new ArrayList<>();       // {tile, spot index, label}
    final Trend tSx = new Trend(240), tSz = new Trend(240), tV = new Trend(240), tH = new Trend(240);
    double maxSway;

    public TileLadleCrane() { super(new Supply(Elec.Level.AC480), 0); }

    @Override public IInventory storage(int k) { return null; }
    @Override protected double[] spotPx(int i) { return new double[]{8, 0, 8}; }

    boolean keyOn() { return ctl.get("k_ctl") == 1; }
    boolean antiSway() { return ctl.get("k_as") == 1; }
    int span() { return SPAN[Math.floorMod(ctl.get("s_span"), SPAN.length)]; }
    int width() { return WIDTH[Math.floorMod(ctl.get("s_width"), WIDTH.length)]; }
    double speed() { return SPEED[Math.floorMod(ctl.get("s_speed"), SPEED.length)]; }
    double rope() { return Math.max(1, BRIDGE_H - hy); }
    double loadT() { return HOOK_T + (load.isEmpty() ? 0 : LADLE_TARE + Heat.tonnes(load)); }
    public double swayDeg() { return Math.toDegrees(Math.sqrt(thx * thx + thz * thz)); }

    /** crane-local (blocks: x along the runway, y up, z out over the bay) -> world */
    Vec3d world(double lx, double ly, double lz) {
        EnumFacing f = controlFacing(), r = f.rotateY();
        return new Vec3d(pos.getX() + 0.5 + r.getXOffset() * lx - f.getXOffset() * lz, pos.getY() + ly, pos.getZ() + 0.5 + r.getZOffset() * lx - f.getZOffset() * lz);
    }
    double[] localOf(Vec3d w) {
        EnumFacing f = controlFacing(), r = f.rotateY();
        double dx = w.x - (pos.getX() + 0.5), dz = w.z - (pos.getZ() + 0.5);
        return new double[]{dx * r.getXOffset() + dz * r.getZOffset(), w.y - pos.getY(), -(dx * f.getXOffset() + dz * f.getZOffset())};
    }
    /** where the hook block hangs (with the sway) */
    public Vec3d hookWorld() { double L = rope(); return world(x + L * Math.sin(thx), hy, z + L * Math.sin(thz)); }

    @Override public String wiredName() { return "Ladle crane " + tag(); }
    @Override protected double watts() { return (8_000 + (mc ? 15_000 : 0) + (Math.abs(vx) > 0.01 ? 2 * 45_000 : 0) + (Math.abs(vz) > 0.01 ? 22_000 : 0) + (Math.abs(vy) > 0.01 ? loadT() * 1000 * 9.81 * H_V / 0.85 : 0)) * S8Config.powerScale; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return String.format(Locale.ROOT, "%s · LT %.1f m CT %.1f m hook %.1f m · load %.0f t · sway %.1f°%s", mc ? "MAIN ON" : "main off", x, z, hy, loadT(), swayDeg(), auto > 0 ? " · AUTO" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : swayDeg() > 6 ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("x", x); m.put("z", z); m.put("hook", hy); m.put("loadT", loadT()); m.put("sway", swayDeg()); m.put("ladle", Heat.brief(load)); m.put("supply", mains.what); }

    // ---- the motion, every tick ----------------------------------------------------------------------------------
    @Override
    protected void fast() {
        if (world.isRemote) return;
        boolean ok = live() && keyOn() && mc && !estop();
        double vxT = 0, vzT = 0, vyT = 0;
        if (ok && auto == 0) {
            double sp = speed();
            int lt = ctl.get("s_lt"), ct = ctl.get("s_ct"), ho = ctl.get("s_hoist");
            vxT = lt == 1 ? LT_V * sp : lt == 2 ? -LT_V * sp : 0;
            vzT = ct == 1 ? CT_V * sp : ct == 2 ? -CT_V * sp : 0;
            vyT = ho == 1 ? H_V * Math.max(0.3, sp) : ho == 2 ? -H_V * Math.max(0.3, sp) : 0;
        } else if (ok) {
            if (auto == 1) { vyT = profile(ty - hy, H_V); if (Math.abs(ty - hy) < 0.02) { hy = ty; auto = 2; } }
            else if (auto == 2) {
                vxT = profile(tx - x, LT_V); vzT = profile(tz - z, CT_V);
                if (Math.abs(tx - x) < 0.03 && Math.abs(tz - z) < 0.03 && Math.abs(vx) < 0.02 && Math.abs(vz) < 0.02 && swayDeg() < (antiSway() ? 1.0 : 2.5)) { auto = 3; ty = setDownY(); }
            } else if (auto == 3) { vyT = profile(ty - hy, H_V * 0.5); if (Math.abs(ty - hy) < 0.02) { hy = ty; auto = 0; event("AUTO: in position over " + destName() + " - HOOK ON / SET DOWN"); } }
        } else auto = 0;
        if (!ok) { vxT = 0; vzT = 0; vyT = 0; }
        double L = rope(), w0 = Math.sqrt(G / L), kd = 2 * 0.7 * w0;
        // drives: rate-limited toward the wanted speed; anti-sway adds L·kd·θ' (damps the pendulum through the drive)
        // anti-sway: the speed reference follows the swing (v = v_target + 2ζω·L·θ), so the drive's acceleration is a
        // damping force on the pendulum: θ'' = -(g/L)θ - 2ζω·θ'
        if (antiSway() && ok) { vxT += kd * L * thx; vzT += kd * L * thz; }
        double am = antiSway() && ok ? ACC * 1.5 : ACC;
        double ax = clamp((vxT - vx) / DT, -am, am), az = clamp((vzT - vz) / DT, -am, am);
        if (!ok) { ax = clamp(-vx / DT, -ACC * 3, ACC * 3); az = clamp(-vz / DT, -ACC * 3, ACC * 3); }   // brakes set
        vx += ax * DT; vz += az * DT;
        double nx = x + vx * DT, nz = z + vz * DT;
        // end stops: the buffers stop the bridge / trolley dead
        if (nx < 0 || nx > span()) { ax = -vx / DT; vx = 0; nx = clamp(nx, 0, span()); if (Math.abs(ax) > 2) endStop("LONG TRAVEL END STOP"); }
        if (nz < 1 || nz > width()) { az = -vz / DT; vz = 0; nz = clamp(nz, 1, width()); if (Math.abs(az) > 2) endStop("CROSS TRAVEL END STOP"); }
        x = nx; z = nz;
        vy = vyT;
        if (ok) hy = clamp(hy + vy * DT, 0.5, BRIDGE_H - 1.2);
        // the pendulum: θ'' = -(g/L) sinθ - (a/L) cosθ - c θ'
        wx += (-(G / L) * Math.sin(thx) - ax / L * Math.cos(thx) - 0.03 * wx) * DT; thx += wx * DT;
        wz += (-(G / L) * Math.sin(thz) - az / L * Math.cos(thz) - 0.03 * wz) * DT; thz += wz * DT;
        maxSway = Math.max(maxSway * 0.999, swayDeg());
        // the ladle in the building / slopping over
        if (!load.isEmpty()) {
            if (hitCd > 0) hitCd--; else collide();
            if (spillCd > 0) spillCd--;
            else if (Heat.full(load) && swayDeg() > S8Config.spillSwayDeg) {
                double u = Heat.units(load) * 0.15;
                Heat.pour(load, -(int) Math.round(u * Heat.MB), null);
                spill(hookWorld().add(0, -LADLE_H, 0), u, String.format(Locale.ROOT, "ladle slopped over at %.0f° sway (crane %s)", swayDeg(), tag()));
                spillCd = 40;
            }
        }
        if (age % 3 == 0) {
            put("px", (int) Math.round(x * 100)); put("pz", (int) Math.round(z * 100)); put("hy", (int) Math.round(hy * 100));
            put("sx", (int) Math.round(thx * 1000)); put("sz", (int) Math.round(thz * 1000));
            put("ld", load.isEmpty() ? 0 : Heat.full(load) ? 2 : 1); put("lf", (int) Math.round(Heat.units(load) * 10));
            put("span", span()); put("width", width());
        }
    }

    static double profile(double dist, double vmax) { double v = Math.min(vmax, Math.sqrt(2 * ACC * 0.8 * Math.abs(dist))); return Math.abs(dist) < 0.005 ? 0 : Math.copySign(v, dist); }

    void endStop(String what) {
        PackSounds.play(world, new BlockPos(world(x, BRIDGE_H, z)), "machine.clunk", 1.2f, 0.6f);
        trip("end", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LADLE CRANE " + tag() + " hit the " + what + " buffers");
    }

    void collide() {
        Vec3d h = hookWorld();
        for (double dy : new double[]{-LADLE_H + 0.15, -LADLE_H * 0.5}) {
            BlockPos b = new BlockPos(h.x, h.y + dy, h.z);
            if (!world.isBlockLoaded(b)) continue;
            IBlockState s = world.getBlockState(b);
            TileEntity te = world.getTileEntity(b);
            if (te instanceof S8Tile || s.getBlock() instanceof com.dogpound.railmap.block.BlockOfficePart || s.getCollisionBoundingBox(world, b) == null) continue;
            if (!s.isFullCube()) continue;
            vx = 0; vz = 0; wx = -wx * 0.5 + 0.3; wz = -wz * 0.5; auto = 0; hitCd = 40;
            PackSounds.play(world, b, "machine.mill_bang", 1.2f, 0.6f);
            if (Heat.full(load)) {
                double u = Heat.units(load) * 0.2;
                Heat.pour(load, -(int) Math.round(u * Heat.MB), null);
                spill(new Vec3d(h.x, h.y - LADLE_H, h.z), u, "the ladle on crane " + tag() + " hit " + s.getBlock().getLocalizedName());
            } else trip("hit", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LADLE CRANE " + tag() + " ladle hit " + s.getBlock().getLocalizedName() + " at " + b.getX() + "," + b.getY() + "," + b.getZ());
            return;
        }
    }

    // ---- once a second -------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        if (!live() && mc) { mc = false; event("MAIN CONTACTOR dropped - no control / supply"); }
        if (estop() && mc) { mc = false; auto = 0; event("E-STOP - main contactor open, brakes set"); }
        findDests();
        if (!load.isEmpty()) Heat.cool(load, dt(), true);
        double ovl = loadT() / SWL;
        alarm("sway", swayDeg() > S8Config.spillSwayDeg * 0.6 && Heat.full(load), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "LADLE CRANE " + tag() + " full ladle swinging " + f1(swayDeg()) + "° - slow down / ANTI-SWAY");
        alarm("ovl", ovl > 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "LADLE CRANE " + tag() + " OVERLOAD " + f0(loadT()) + " t");
        alarm("frozen", !load.isEmpty() && Heat.frozen(load), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "LADLE CRANE " + tag() + " the ladle on the hook has frozen - take it to the LF to deskull");
        tSx.add((float) Math.toDegrees(thx)); tSz.add((float) Math.toDegrees(thz)); tV.add((float) Math.hypot(vx, vz)); tH.add((float) hy);
        boolean on = live();
        put("mc", on && mc); put("as", on && antiSway()); put("ldl", on && !load.isEmpty()); put("hot", on && Heat.hot(load)); put("ltm", on && Math.abs(vx) > 0.02); put("ctm", on && Math.abs(vz) > 0.02);
        put("hsm", on && Math.abs(vy) > 0.01); put("swy", on && swayDeg() > 3); put("ovl", on && ovl > 0.9); put("auto", on && auto > 0); put("esd", estop());
        put("g_load", (int) Math.round(loadT())); put("g_sway", (int) Math.round(swayDeg() * 10)); put("g_spd", (int) Math.round(Math.hypot(vx / LT_V, vz / CT_V) * 100)); put("g_hook", (int) Math.round(hy * 10));
        text("d_x", f1(x)); text("d_z", f1(z)); text("d_h", f1(hy)); text("d_load", f0(loadT())); text("d_sway", f1(swayDeg())); text("d_dest", destName());
        text("line", load.isEmpty() ? "HOOK EMPTY" : Heat.brief(load).toUpperCase(Locale.ROOT));
    }

    void findDests() {
        dests.clear();
        int sp = span(), wd = width();
        for (TileEntity t : world.loadedTileEntityList) {
            if (!(t instanceof S8Tile s) || t == this || t.isInvalid() || t.getPos().distanceSq(pos) > (sp + wd + 4) * (sp + wd + 4)) continue;
            for (int i = 0; i < s.spots(); i++) {
                double[] l = localOf(s.spot(i));
                if (l[0] >= -0.3 && l[0] <= sp + 0.3 && l[2] >= 0.7 && l[2] <= wd + 0.3) dests.add(new Object[]{s, i, s.spotName(i) + " " + t.getPos().getX() + "," + t.getPos().getZ()});
            }
        }
        dests.sort((a, b) -> Double.compare(localOf(((S8Tile) a[0]).spot((Integer) a[1]))[0], localOf(((S8Tile) b[0]).spot((Integer) b[1]))[0]));
    }

    int destIdx() { return Math.floorMod(ctl.get("s_dest"), dests.size() + 1); }
    String destName() { int d = destIdx(); return d == 0 ? "PARK" : ((String) dests.get(d - 1)[2]).replace("TAP-SIDE LADLE CAR", "BOF CAR").replace("LF LADLE CAR", "LF").replace("TURRET ARM", "CASTER ARM"); }
    double setDownY() {
        int d = destIdx();
        if (d == 0) return BRIDGE_H - 4;
        S8Tile s = (S8Tile) dests.get(d - 1)[0];
        return localOf(s.spot((Integer) dests.get(d - 1)[1]))[1] + LADLE_H;
    }

    /** the spot right under the hook (null = none): {tile, index} */
    Object[] under() {
        Vec3d h = hookWorld();
        for (Object[] d : dests) {
            S8Tile s = (S8Tile) d[0]; int i = (Integer) d[1];
            Vec3d p = s.spot(i);
            if (Math.hypot(p.x - h.x, p.z - h.z) < 0.6 && Math.abs(h.y - LADLE_H - p.y) < 0.45) return d;
        }
        return null;
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (estop()) { mc = false; auto = 0; event("E-STOP (" + who(p) + ")"); } return estop() ? "§c§lCRANE E-STOP - brakes set" : "§aE-stop released - MAIN ON to run"; }
        if ((id.equals("s_span") || id.equals("s_width")) && mc) return "§eSet the runway size with the main contactor off";
        if (id.startsWith("s_lt") || id.startsWith("s_ct") || id.startsWith("s_hoist")) auto = 0;
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "mcon": if (!keyOn()) return "§eCONTROL key"; if (estop()) return "§cE-stop in"; if (!mc) { mc = true; event("MAIN CONTACTOR ON (" + who(p) + ")"); PackSounds.play(world, pos, "grid.contactor_close", 1f, 1f); } return "§aMain on - brakes released on demand";
            case "mcoff": mc = false; auto = 0; return "§7Main off - brakes set";
            case "horn": PackSounds.play(world, new BlockPos(world(x, BRIDGE_H, z)), "alarm.klaxon", 1.5f, 1.1f); return "";
            case "go": {
                if (!mc) return "§cMAIN ON first";
                int d = destIdx();
                if (d == 0) { tx = 0; tz = 1.5; }
                else { double[] l = localOf(((S8Tile) dests.get(d - 1)[0]).spot((Integer) dests.get(d - 1)[1])); tx = clamp(l[0], 0, span()); tz = clamp(l[2], 1, width()); }
                ty = BRIDGE_H - 1.5; auto = 1;
                event("AUTO to " + destName() + (antiSway() ? " (anti-sway)" : "") + " (" + who(p) + ")");
                return "§aTravelling to " + destName();
            }
            case "stop": auto = 0; ctl.set("s_lt", 0); ctl.set("s_ct", 0); ctl.set("s_hoist", 0); return "§7Stopped";
            case "hook": {
                if (!load.isEmpty()) return "§eA ladle is already on the hook";
                Object[] u = under();
                if (u == null) return "§cNo ladle spot under the hook (align over it, hook at its bail height)";
                S8Tile s = (S8Tile) u[0]; int i = (Integer) u[1];
                if (s.ladle(i).isEmpty()) return "§eNo ladle on " + s.spotName(i);
                if (swayDeg() > 2) return "§cHook swinging " + f1(swayDeg()) + "° - steady it";
                String why = s.canTake(i); if (why != null) return "§c" + why;
                load = s.take(i);
                event("HOOKED ON " + Heat.brief(load) + " at " + s.spotName(i) + " (" + who(p) + ")");
                PackSounds.play(world, new BlockPos(hookWorld()), "machine.clunk", 1f, 0.8f);
                return "§aLadle on the hook - " + f0(loadT()) + " t";
            }
            case "setdown": {
                if (load.isEmpty()) return "§7Nothing on the hook";
                Object[] u = under();
                if (u == null) return "§cNot over a ladle spot at set-down height";
                S8Tile s = (S8Tile) u[0]; int i = (Integer) u[1];
                String why = s.canPut(i, load); if (why != null) return "§c" + why;
                if (swayDeg() > 3 && Heat.full(load)) {
                    double un = Heat.units(load) * 0.1;
                    Heat.pour(load, -(int) Math.round(un * Heat.MB), null);
                    spill(s.spot(i), un, "ladle slammed down swinging " + f1(swayDeg()) + "°");
                }
                s.put(i, load); load = ItemStack.EMPTY;
                PackSounds.play(world, new BlockPos(s.spot(i)), "machine.clunk", 1f, 0.6f);
                return "§aLadle set down on " + s.spotName(i);
            }
            default: return null;
        }
    }

    // ---- the screen --------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("220 t Ladle Crane " + tag(), (mc ? "§aMAIN ON" : "§7MAIN OFF") + (auto > 0 ? " §bAUTO" : "") + (antiSway() ? " AS" : ""), page, "BAY", "SWAY", "LOG");
        switch (page) {
            case 1 -> {
                s.pen("SWAY LT °", 0xFF6040, -15, 15, 0, tSx.get()).pen("SWAY CT °", 0x60FF60, -15, 15, Double.NaN, tSz.get()).pen("SPEED m/s", 0x50C0FF, 0, 2, Double.NaN, tV.get()).pen("HOOK m", 0xE0E0E0, 0, 12, Double.NaN, tH.get()).span("last 4 min");
                double L = rope();
                s.line(String.format(Locale.ROOT, "§7Rope %.1f m · pendulum period §f%.1f s§7 · anti-sway %s · spill limit §f%.0f°§7 · peak sway %.1f°", L, 2 * Math.PI * Math.sqrt(L / G), antiSway() ? "§aON§7 (ζ 0.7)" : "§cOFF", S8Config.spillSwayDeg, maxSway));
            }
            case 2 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                int sp = span(), wd = width();
                double kx = 96.0 / sp, kz = 40.0 / wd;
                s.box(1, 2, 98, 2, 0x404850, "RUNWAY " + sp + " M", "");
                for (Object[] d : dests) {
                    S8Tile st = (S8Tile) d[0]; int i = (Integer) d[1];
                    double[] l = localOf(st.spot(i));
                    ItemStack ld = st.ladle(i);
                    s.box(2 + l[0] * kx - 5, 6 + l[2] * kz - 3, 10, 6, ld.isEmpty() ? 0x303840 : Heat.full(ld) ? 0xC06010 : 0x505860, ((String) d[2]).split(" ")[0] + (ld.isEmpty() ? "" : " " + f0(Heat.tonnes(ld)) + "T"), "");
                }
                s.box(2 + x * kx - 1, 4, 2, 44, 0xE8B818, "", "");
                s.box(2 + x * kx - 3, 6 + z * kz - 2, 6, 4, load.isEmpty() ? 0x2050B0 : Heat.full(load) ? 0xFF8A2E : 0x808080, load.isEmpty() ? "HOOK" : "LADLE", "");
                s.bar("LOAD", loadT(), SWL, loadT() > SWL * 0.9 ? Pg.RED : Pg.GREEN, f0(loadT()) + " t of " + f0(SWL) + " t SWL");
                s.bar("SWAY", swayDeg(), S8Config.spillSwayDeg, swayDeg() > S8Config.spillSwayDeg * 0.6 ? Pg.RED : Pg.CYAN, f1(swayDeg()) + "° (spill " + f0(S8Config.spillSwayDeg) + "°)");
                s.bar("HOOK", hy, BRIDGE_H, Pg.GREY, f1(hy) + " m");
                s.line(String.format(Locale.ROOT, "§7Bridge §f%.1f m§7 trolley §f%.1f m§7 · DEST §f%s §7· %d ladle spots under the runway", x, z, destName(), dests.size()));
                s.line("§7Hook: §f" + Heat.brief(load));
                s.button("mcon", "MAIN ON", Pg.GREEN).button("mcoff", "MAIN OFF", Pg.GREY).button("go", "GO", Pg.BLUE).button("stop", "STOP", Pg.RED).button("hook", "HOOK ON", Pg.AMBER).button("setdown", "SET DOWN", Pg.AMBER);
                for (int i = 0; i <= Math.min(7, dests.size()); i++) s.button("dest" + i, i == 0 ? "PARK" : ((String) dests.get(i - 1)[2]).split(" ")[0] + i, destIdx() == i ? Pg.GREEN : Pg.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.startsWith("dest")) { ctl.set("s_dest", Integer.parseInt(a.substring(4))); controlsChanged(); return "§eDEST " + destName(); }
        return super.screenAction(p, page, a);
    }

    @Override public void dropAll() {
        super.dropAll();
        if (!load.isEmpty()) {
            if (Heat.full(load)) spill(hookWorld(), Heat.units(load), "crane broken up with a full ladle on the hook");
            net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, load);
            load = ItemStack.EMPTY;
        }
    }

    @Override protected void store(NBTTagCompound t) {
        t.setDouble("x", x); t.setDouble("z", z); t.setDouble("hy", hy); t.setTag("load", load.writeToNBT(new NBTTagCompound()));
    }
    @Override protected void restore(NBTTagCompound t) {
        x = t.getDouble("x"); z = t.hasKey("z") ? t.getDouble("z") : 2; hy = t.hasKey("hy") ? t.getDouble("hy") : 9;
        load = t.hasKey("load") ? new ItemStack(t.getCompoundTag("load")) : ItemStack.EMPTY;
        mc = false; auto = 0;                                   // a reload drops the main contactor (fail safe)
    }

    // ---- self-test: the pendulum and the anti-sway controller --------------------------------------------------------
    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double[] off = run(false), on = run(true);
        if (off[0] < 2) bad.add("a hard start at 1.6 m/s should swing the ladle (got " + off[0] + "°)");
        if (on[1] > off[1] * 0.3) bad.add("anti-sway should kill the residual sway (on " + on[1] + "° vs off " + off[1] + "°)");
        if (on[0] > off[0]) bad.add("anti-sway peak sway larger than without");
        double T = 2 * Math.PI * Math.sqrt(8 / G);
        if (T < 5.5 || T > 5.8) bad.add("8 m pendulum period " + T + " s");
        return bad;
    }

    /** accelerate to full speed, cruise, stop; {peak sway, residual sway 10 s after stopping} in degrees */
    static double[] run(boolean as) {
        double L = 8, w0 = Math.sqrt(G / L), kd = 2 * 0.7 * w0, v = 0, th = 0, w = 0, peak = 0, res = 0;
        for (int i = 0; i < 20 * 40; i++) {
            double vT = i < 20 * 15 ? LT_V : 0;
            if (as) vT += kd * L * th;
            double a = clamp((vT - v) / DT, -(as ? ACC * 1.5 : ACC), as ? ACC * 1.5 : ACC);
            v += a * DT;
            w += (-(G / L) * Math.sin(th) - a / L * Math.cos(th) - 0.03 * w) * DT; th += w * DT;
            peak = Math.max(peak, Math.abs(Math.toDegrees(th)));
            if (i > 20 * 30) res = Math.max(res, Math.abs(Math.toDegrees(th)));
        }
        return new double[]{peak, res};
    }
}
