package com.dogpound.railmap.final9;

import cam72cam.immersiverailroading.entity.EntityCoupleableRollingStock;
import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.immersiverailroading.entity.Locomotive;
import cam72cam.immersiverailroading.entity.LocomotiveDiesel;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Test Track Controller (batch 9 #10): the control desk beside the works' test loop. BIND takes the nearest Immersive
 * Railroading vehicle (one with a job awaiting its dynamic tests first); the controller then DRIVES the consist's
 * locomotive through the real IR controls (throttle, reverser, train brake - the same inputs as the cab levers, so
 * physics, adhesion, Pride forces and wrecks all still apply) and MEASURES the real vehicle:
 * <ul>
 *   <li>ACCEL - from a stand, full power, time to the target speed: mean acceleration >= minAccel;</li>
 *   <li>TOP SPEED - full power until the rated speed (capped by the track limit) or the speed stops rising: >= 95 %;</li>
 *   <li>RIDE - holds the ride speed for 30 s and samples the body accelerations from the vehicle's own velocity,
 *   high-passed (curves taken out), into a Sperling ride index Wz: <= 3.0 coaches, 3.25 locomotives, 3.5 wagons; a
 *   damaged centre pin bush or a hard-landed bolster from the hall shows here;</li>
 *   <li>BRAKE - accelerates to the brake test speed, full service: the stopping distance must be <= v²/(2·a) for
 *   the configured deceleration.</li>
 * </ul>
 * AUTO runs all four. Overrun guard: past the test radius, a lost vehicle (derailed, removed) or the E-STOP = throttle off,
 * full brake, test aborted, alarm. When every test passes (and the job passed the Static Test Bay): CERTIFY - a
 * certificate of fitness C9-nnnn in the works register, the vehicle released (its IR name tag = the certificate number).
 * REJECT sends the job back to the Final Assembly Hall to lift the body. 12 V control + 120/240 V desk supply.
 */
public class TileTestTrack extends DcsTile {
    public static final String[] TESTS = {"ACCEL", "TOPSPEED", "RIDE", "BRAKE"};
    static final int[] VACC = {20, 40, 60}, VLIM = {40, 60, 80, 100, 120, 160}, VBRK = {30, 60, 90}, VRIDE = {30, 60, 90};

    UUID uuid;
    int jobNo;
    String vname = "";
    NBTTagCompound local = new NBTTagCompound();          // results of a vehicle with no job
    int cur = -1;
    boolean auto;
    long t0;                                              // world tick the phase started
    int phase;
    double kmh, dist, v0, vmax, lastRise, accel, wz, sumSq, x0, z0;
    int samples;
    double emaLat, emaVert;
    cam72cam.mod.math.Vec3d vPrev, pPrev;
    String lastCert = "";
    final Trend tV = new Trend(240), tA = new Trend(240), tW = new Trend(240);
    private transient EntityRollingStock ent;

    public TileTestTrack() { super(new Supply(Elec.Level.AC240, Elec.Level.AC120)); }

    NBTTagCompound job() { return jobNo == 0 || world == null ? null : F9Data.get(world).job(jobNo); }
    NBTTagCompound results() { NBTTagCompound j = job(); return j != null ? j.getCompoundTag("dy") : local; }
    void saveResults(NBTTagCompound r) { NBTTagCompound j = job(); if (j != null) { j.setTag("dy", r); F9Data.get(world).markDirty(); } else local = r; }
    String result(int i) { return results().getString(TESTS[i]); }
    boolean pass(int i) { return result(i).startsWith("PASS"); }
    String kind() { NBTTagCompound j = job(); if (j != null) return j.getString("kind"); EntityRollingStock e = ent(); return e == null || e.getDefinition() == null ? "FREIGHT" : F9Data.kind(e.getDefinition()); }
    boolean keyOn() { return ctl.get("k_test") == 1; }
    boolean estop() { return ctl.get("m_estop") == 1; }
    int vAcc() { return Math.min(vLim(), VACC[Math.floorMod(ctl.get("s_vacc"), VACC.length)]); }
    int vLim() { return VLIM[Math.floorMod(ctl.get("s_vlim"), VLIM.length)]; }
    int vBrk() { return Math.min(vLim(), VBRK[Math.floorMod(ctl.get("s_vbrk"), VBRK.length)]); }
    int vRide() { return Math.min(vLim(), VRIDE[Math.floorMod(ctl.get("s_vride"), VRIDE.length)]); }
    double rideLimit() { String k = kind(); return F9Config.rideLimit + (F9Data.loco(k) ? 0.25 : k.equals("FREIGHT") ? 0.5 : 0); }
    double decelMin() { return F9Config.minDecel * (kind().equals("FREIGHT") ? 0.6 : 1); }

    EntityRollingStock ent() {
        if (uuid == null || world == null) return null;
        if (ent != null && !ent.isDead() && uuid.equals(ent.getUUID())) return ent;
        try { ent = cam72cam.mod.world.World.get(world).getEntity(uuid, EntityRollingStock.class); } catch (LinkageError | RuntimeException e) { ent = null; }
        return ent;
    }

    Locomotive loco() {
        EntityRollingStock s = ent();
        if (s instanceof Locomotive l) return l;
        if (s instanceof EntityCoupleableRollingStock c) for (EntityCoupleableRollingStock x : c.getTrain()) if (x instanceof Locomotive l) return l;
        return null;
    }

    double rated() {
        Locomotive l = loco();
        try { if (l != null && l.getDefinition() != null) return l.getDefinition().getMaxSpeed(l.gauge).metric(); } catch (LinkageError | RuntimeException ignored) { }
        return vLim();
    }

    void drive(float throttle, float brake) {
        Locomotive l = loco();
        if (l == null) return;
        try { l.setReverser(1f); l.setThrottle(throttle); l.setTrainBrake(brake); } catch (LinkageError | RuntimeException ignored) { }
    }

    @Override public String wiredName() { return "Test track controller " + tag(); }
    @Override protected double watts() { return 1_200; }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return (uuid == null ? "no vehicle bound" : vname + (jobNo > 0 ? " J" + jobNo : " (no job)")) + (cur >= 0 ? " · " + TESTS[cur] + " " + F9.f0(kmh) + " km/h" : "") + (lastCert.isEmpty() ? "" : " · last cert " + lastCert);
    }
    @Override public int wiredLamp() { if (!live()) return 3; for (int i = 0; i < 4; i++) if (result(i).startsWith("FAIL")) return 2; return 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("vehicle", vname); m.put("job", jobNo); m.put("kmh", kmh); for (int i = 0; i < 4; i++) m.put(TESTS[i], result(i)); m.put("lastCert", lastCert); }

    // ---- every tick: drive + measure --------------------------------------------------------------------------------------
    @Override
    protected void fast() {
        if (world.isRemote || cur < 0) return;
        EntityRollingStock e = ent();
        if (e == null || e.isDead()) { trip("lost", AlarmManager.Sev.MAJOR, "TEST TRACK " + tag() + ": TEST VEHICLE LOST (" + vname + ") - derailed, removed or out of loaded chunks"); stop("vehicle lost"); return; }
        if (!live() || !keyOn() || estop()) { stop(estop() ? "E-STOP" : "control power / key lost"); return; }
        if (loco() == null) { stop("no locomotive in the consist"); return; }
        kmh = e instanceof EntityMoveableRollingStock m && m.getCurrentSpeed() != null ? Math.abs(m.getCurrentSpeed().metric()) : 0;
        dist += kmh / 3.6 / 20;
        cam72cam.mod.math.Vec3d p = e.getPosition();
        double r = Math.hypot(p.x - pos.getX(), p.z - pos.getZ());
        if (r > F9Config.testRadius) { trip("overrun", AlarmManager.Sev.CRITICAL, "TEST TRACK " + tag() + ": OVERRUN - " + vname + " " + F9.f0(r) + " m out (limit " + F9Config.testRadius + ") - emergency brake"); stop("overrun"); return; }
        double secs = (world.getTotalWorldTime() - t0) / 20.0;
        switch (cur) {
            case 0 -> {
                if (phase == 0) { drive(0f, 1f); if (kmh < 0.5) { phase = 1; t0 = world.getTotalWorldTime(); } else if (secs > 120) finish(0, false, "could not stand the vehicle"); }
                else {
                    drive(1f, 0f);
                    if (kmh >= vAcc()) { accel = vAcc() / 3.6 / Math.max(0.05, secs); finish(0, accel >= F9Config.minAccel, String.format(Locale.ROOT, "0-%d km/h in %.1f s = %.2f m/s² (min %.2f)", vAcc(), secs, accel, F9Config.minAccel)); }
                    else if (secs > 240) finish(0, false, String.format(Locale.ROOT, "only %.0f km/h after 240 s - no tractive effort?", kmh));
                }
            }
            case 1 -> {
                double target = Math.min(rated(), vLim());
                drive(kmh < target - 1 ? 1f : 0.3f, 0f);
                if (kmh > vmax + 0.5) { vmax = kmh; lastRise = secs; }
                if (kmh >= target - 1) finish(1, true, String.format(Locale.ROOT, "%.0f km/h reached (target %.0f, rated %.0f)", kmh, target, rated()));
                else if (secs - lastRise > 30 || secs > 400) finish(1, vmax >= 0.95 * target, String.format(Locale.ROOT, "balancing speed %.0f km/h (target %.0f)", vmax, target));
            }
            case 2 -> {
                double set = vRide();
                float thr = (float) Math.max(0, Math.min(1, (set - kmh) * 0.08 + 0.15));
                drive(kmh > set + 2 ? 0f : thr, kmh > set + 4 ? 0.2f : 0f);
                if (phase == 0) { if (Math.abs(kmh - set) < 3) { phase = 1; t0 = world.getTotalWorldTime(); sumSq = 0; samples = 0; vPrev = null; pPrev = null; } else if (secs > 300) finish(2, false, "could not hold " + F9.f0(set) + " km/h"); }
                else {
                    sample(e);
                    if (secs >= 30) {
                        double rms = Math.sqrt(sumSq / Math.max(1, samples));
                        wz = sperling(rms);
                        finish(2, wz <= rideLimit(), String.format(Locale.ROOT, "Wz %.2f at %.0f km/h (a rms %.2f m/s², limit %.2f)", wz, set, rms, rideLimit()));
                    }
                }
            }
            case 3 -> {
                if (phase == 0) { drive(1f, 0f); if (kmh >= vBrk()) { phase = 1; v0 = kmh; dist = 0; t0 = world.getTotalWorldTime(); PackSounds.play(world, pos, "cab.brake_apply", 1f, 1f); } else if (secs > 300) finish(3, false, "could not reach " + vBrk() + " km/h"); }
                else {
                    drive(0f, 1f);
                    if (kmh < 0.5) {
                        double v = v0 / 3.6, limit = v * v / (2 * decelMin()), dec = v * v / (2 * Math.max(0.1, dist));
                        finish(3, dist <= limit, String.format(Locale.ROOT, "from %.0f km/h: %.0f m (limit %.0f m), mean %.2f m/s²", v0, dist, limit, dec));
                    } else if (secs > 180) finish(3, false, "still moving after 180 s");
                }
            }
            default -> cur = -1;
        }
        if (cur >= 0 && cur != 3 && kmh > vLim() + 5) drive(0f, 0.4f);              // the track speed limit guard
        if (world.getTotalWorldTime() % 5 == 0) { text("d_kmh", F9.f0(kmh)); put("g_kmh", (int) Math.round(kmh)); text("d_dist", F9.f0(dist)); }
    }

    /** the body acceleration from the vehicle's own velocity, high-passed so a steady curve is not "rough riding" */
    void sample(EntityRollingStock e) {
        cam72cam.mod.math.Vec3d p = e.getPosition();                                                     // velocity from the real position (blocks/tick)
        cam72cam.mod.math.Vec3d v = pPrev == null ? null : new cam72cam.mod.math.Vec3d(p.x - pPrev.x, p.y - pPrev.y, p.z - pPrev.z);
        pPrev = p;
        if (v == null) return;
        if (vPrev != null) {
            double ax = (v.x - vPrev.x) * 400, ay = (v.y - vPrev.y) * 400, az = (v.z - vPrev.z) * 400;    // blocks/tick per tick -> m/s²
            double h = Math.hypot(v.x, v.z);
            double lat = h < 1e-6 ? 0 : (ax * -v.z + az * v.x) / h;                                     // across the track
            emaLat += 0.1 * (lat - emaLat); emaVert += 0.1 * (ay - emaVert);
            double rl = Math.max(-3, Math.min(3, lat - emaLat)), rv = Math.max(-3, Math.min(3, ay - emaVert));   // ±3 m/s² accelerometer range (a skipped server tick is not a rough ride)
            NBTTagCompound j = job();
            double extraL = j != null && F9Data.has(j, "PIN_BUSH") ? 1.3 : 0, extraV = j != null && F9Data.has(j, "HARD_LAND") ? 1.0 : 0;   // what the accelerometers pick up of the hall's defects
            rl += extraL * world.rand.nextGaussian(); rv += extraV * world.rand.nextGaussian();
            rl += 0.04 * world.rand.nextGaussian(); rv += 0.04 * world.rand.nextGaussian();             // sensor noise floor
            sumSq += rl * rl + rv * rv; samples++;
        }
        vPrev = v;
    }

    /** Sperling ride index from an RMS acceleration in m/s² at the 1.5 Hz body mode: Wz = 0.896 (a³/f F(f))^0.1, F = 0.325 f² */
    static double sperling(double rms) {
        double a = Math.max(1e-3, rms * 100), f = 1.5;                                                  // cm/s²
        return 0.896 * Math.pow(a * a * a / f * 0.325 * f * f, 0.1);
    }

    void finish(int i, boolean ok, String text) {
        NBTTagCompound r = results().copy();
        r.setString(TESTS[i], (ok ? "PASS|" : "FAIL|") + text);
        saveResults(r);
        event((jobNo > 0 ? "J" + jobNo + " " : "") + vname + " " + TESTS[i] + " " + (ok ? "PASS" : "FAIL") + " - " + text);
        PackSounds.play(world, pos, ok ? "ui.beep_ok" : "ui.beep_error", 1f, 1f);
        if (!ok) { NBTTagCompound j = job(); if (j != null && i == 2) { F9Data.find(j, "PIN_BUSH"); F9Data.find(j, "HARD_LAND"); F9Data.get(world).markDirty(); } }
        int next = auto && ok && i < 3 ? i + 1 : -1;
        if (next >= 0) begin(next);
        else { cur = -1; auto = false; drive(0f, i == 3 || !ok ? 1f : 0.5f); }
        controlsChanged();
    }

    void begin(int i) { cur = i; phase = 0; t0 = world.getTotalWorldTime(); vmax = 0; lastRise = 0; dist = 0; emaLat = 0; emaVert = 0; vPrev = null; pPrev = null; }

    void stop(String why) {
        if (cur >= 0) event("TEST " + TESTS[cur] + " ABORTED - " + why + " (throttle off, full brake)");
        cur = -1; auto = false;
        drive(0f, 1f);
        PackSounds.play(world, pos, "cab.brake_emergency", 1f, 1f);
        controlsChanged();
    }

    void trip(String k, AlarmManager.Sev sv, String text) {
        AlarmManager.get(world).raise(world, akey(k) + ":" + world.getTotalWorldTime(), AlarmManager.Cat.MACHINE, sv, text, pos, false);
        event("TRIP " + text);
    }

    // ---- once a second ------------------------------------------------------------------------------------------------
    @Override
    protected void second() {
        EntityRollingStock e = ent();
        if (cur < 0) kmh = e instanceof EntityMoveableRollingStock m && m.getCurrentSpeed() != null ? Math.abs(m.getCurrentSpeed().metric()) : 0;
        Locomotive l = loco();
        tV.add((float) kmh); tA.add(l == null ? 0 : l.getThrottle() * 100f); tW.add((float) wz);
        boolean on = live();
        put("bound", on && e != null); put("loco", on && l != null); put("run", on && cur >= 0); put("autol", on && auto); put("esd", estop()); put("job", on && jobNo > 0);
        put("cert", on && !lastCert.isEmpty() && jobNo > 0 && job() != null && job().getString("stage").equals("CERTIFIED"));
        put("lostl", on && uuid != null && e == null);
        String[] k = {"acc", "top", "ride", "brk"};
        for (int i = 0; i < 4; i++) { put("p_" + k[i], on && pass(i)); put("f_" + k[i], on && result(i).startsWith("FAIL")); put("r_" + k[i], on && cur == i); }
        put("g_kmh", on ? (int) Math.round(kmh) : 0);
        put("g_thr", on && l != null ? Math.round(l.getThrottle() * 100) : 0);
        put("g_brk", on && l != null ? Math.round(l.getTrainBrakePos() * 100) : 0);
        put("g_wz", on ? (int) Math.round(wz * 20) : 0);
        text("d_kmh", F9.f0(kmh)); text("d_dist", F9.f0(dist)); text("d_wz", F9.f2(wz)); text("d_acc", F9.f2(accel));
        text("d_job", jobNo > 0 ? String.format(Locale.ROOT, "J%03d", jobNo) : "----");
        text("d_cert", lastCert.isEmpty() ? "------" : lastCert);
        text("d_lim", String.valueOf(vLim()));
        text("line", uuid == null ? "NO VEHICLE - BIND" : cur >= 0 ? TESTS[cur] + " " + F9.f0(kmh) + " KMH" : F9.cut(vname.toUpperCase(Locale.ROOT), 24));
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    String bind(EntityPlayer p) {
        if (cur >= 0) return "§eTest running";
        List<EntityRollingStock> all;
        try { all = cam72cam.mod.world.World.get(world).getEntities(EntityRollingStock.class); } catch (LinkageError | RuntimeException ex) { return "§cImmersive Railroading not answering"; }
        EntityRollingStock best = null; boolean bestJob = false; double bd = 1e18;
        F9Data d = F9Data.get(world);
        for (EntityRollingStock s : all) {
            if (s.isDead()) continue;
            cam72cam.mod.math.Vec3d q = s.getPosition();
            double dd = (q.x - pos.getX() - 0.5) * (q.x - pos.getX() - 0.5) + (q.z - pos.getZ() - 0.5) * (q.z - pos.getZ() - 0.5) + (q.y - pos.getY()) * (q.y - pos.getY());
            if (dd > (double) F9Config.bindRadius * F9Config.bindRadius) continue;
            boolean hasJob = d.waiting("DYNAMIC", s.getDefinitionID()) != null;
            if (hasJob && !bestJob || hasJob == bestJob && dd < bd) { best = s; bestJob = hasJob; bd = dd; }
        }
        if (best == null) return "§eNo Immersive Railroading vehicle within " + F9Config.bindRadius + " blocks";
        uuid = best.getUUID(); ent = best;
        vname = best.getDefinition() == null ? best.getDefinitionID() : best.getDefinition().name();
        NBTTagCompound j = d.waiting("DYNAMIC", best.getDefinitionID());
        jobNo = j == null ? 0 : j.getInteger("no");
        local = new NBTTagCompound(); wz = 0; accel = 0;
        if (j != null) j.setString("uuid", uuid.toString());
        event("BOUND " + vname + (j == null ? " (no job - test only)" : " to J" + jobNo) + " (" + who(p) + ")");
        return "§aBound " + vname + (j == null ? " §e- no Final Assembly job: test only" + (F9Config.certNeedsStatic ? ", cannot be certified" : "") : " §a- J" + jobNo) + (loco() == null ? " §c(no locomotive coupled - couple one to test it)" : "");
    }

    String start(int i, EntityPlayer p) {
        if (uuid == null || ent() == null) return "§eBIND a vehicle first";
        if (cur >= 0) return "§e" + TESTS[cur] + " running - ABORT first";
        Locomotive l = loco();
        if (l == null) return "§cNo locomotive in the consist";
        try { if (l instanceof LocomotiveDiesel dz && !dz.isTurnedOn()) { dz.setTurnedOn(true); note("diesel engine started for the test"); } } catch (LinkageError | RuntimeException ignored) { }
        begin(i);
        note(TESTS[i] + " started (" + who(p) + ")");
        PackSounds.play(world, pos, "cab.horn", 0.8f, 1f);
        return "§a" + TESTS[i] + " test - stand clear of the test loop";
    }

    String certify(EntityPlayer p) {
        if (uuid == null || ent() == null) return "§eNo vehicle bound";
        if (cur >= 0) return "§eTest running";
        for (int i = 0; i < 4; i++) if (!pass(i)) return "§c" + TESTS[i] + " not passed";
        NBTTagCompound j = job();
        if (j == null && F9Config.certNeedsStatic) return "§cNo Final Assembly job passed static test for this vehicle - cannot certify";
        if (j != null) for (int i = 0; i < 5; i++) {
            String r = j.getCompoundTag("st").getString(TileStaticTest.TESTS[i]);
            if (r.startsWith("FAIL")) return "§cStatic " + TileStaticTest.TESTS[i] + " failed";
        }
        EntityRollingStock e = ent();
        String no = F9Data.get(world).certify(j, vname, uuid.toString(), who(p), world.getTotalWorldTime());
        lastCert = no;
        if (F9Config.tagCertified && (e.tag == null || e.tag.isEmpty())) { try { e.setEntityTag(no); } catch (LinkageError | RuntimeException ignored) { } }
        event("CERTIFIED " + vname + " - certificate of fitness " + no + (j != null ? " (J" + jobNo + ")" : "") + " - RELEASED TO TRAFFIC (" + who(p) + ")");
        PackSounds.play(world, pos, "station.chime_two_tone", 1f, 1f);
        PackSounds.play(world, pos, "ui.stamp", 1f, 1f);
        return "§a§lCERTIFIED " + no + " §r§a- " + vname + " released to traffic";
    }

    String reject(EntityPlayer p) {
        NBTTagCompound j = job();
        if (j == null) return "§7No job to send back";
        if (cur >= 0) return "§eTest running";
        j.setString("stage", "ASSEMBLY");
        NBTTagCompound s = j.getCompoundTag("steps");
        for (String c : new String[]{"c2", "c3", "c4", "c5", "c6", "c7"}) s.removeTag(c);
        j.setTag("steps", s);
        j.setTag("qc", new NBTTagCompound());
        j.setBoolean("relanding", true);
        j.setTag("dy", new NBTTagCompound());
        F9Data.get(world).markDirty();
        event("J" + jobNo + " REJECTED - back to the Final Assembly Hall to lift the body (" + who(p) + ")");
        jobNo = 0;
        return "§eJ" + j.getInteger("no") + " rejected - pick the vehicle up and LOAD it in the Final Assembly Hall";
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) { ctl.set(id, ctl.get(id) == 1 ? 0 : 1); if (ctl.get(id) == 1) stop("E-STOP by " + who(p)); return ctl.get(id) == 1 ? "§c§lTEST TRACK E-STOP - throttle off, full brake" : "§aE-stop released"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (!keyOn()) return "§eTurn the TEST key ON";
        if (estop()) return "§cE-stop in";
        switch (id) {
            case "bind": return bind(p);
            case "unbind": if (cur >= 0) return "§eTest running"; uuid = null; ent = null; jobNo = 0; vname = ""; return "§7Vehicle released from the controller";
            case "auto": { String r = start(0, p); if (cur == 0) auto = true; return r.startsWith("§a") ? "§aAUTO test sequence: ACCEL, TOP SPEED, RIDE, BRAKE" : r; }
            case "abort": stop("by " + who(p)); return "§7Aborted - full brake";
            case "certify": return certify(p);
            case "reject": return reject(p);
            case "horn": { Locomotive l = loco(); if (l == null) return "§7No locomotive"; try { l.setHorn(40, 1f); } catch (LinkageError | RuntimeException ignored) { } return "§7Horn"; }
            case "tacc": return start(0, p);
            case "ttop": return start(1, p);
            case "tride": return start(2, p);
            case "tbrk": return start(3, p);
            case "clear": if (cur >= 0) return "§eTest running"; saveResults(new NBTTagCompound()); return "§7Results cleared";
            default: return null;
        }
    }

    // ---- the screen ------------------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Test Track " + tag(), uuid == null ? "NO VEHICLE" : vname + (jobNo > 0 ? " J" + jobNo : " (test only)"), page, "TESTS", "TRENDS", "CERTIFICATES", "LOG");
        switch (page) {
            case 1 -> s.pen("SPEED km/h", 0xFFE040, 0, Math.max(60, vLim() + 10), vLim(), tV.get()).pen("THROTTLE %", 0x50C0FF, 0, 100, Double.NaN, tA.get()).pen("RIDE Wz", 0xFF6040, 0, 5, rideLimit(), tW.get()).span("last 4 min (real time)");
            case 2 -> {
                List<NBTTagCompound> c = F9Data.get(world).certs;
                if (c.isEmpty()) s.line("§8No certificates issued yet");
                for (NBTTagCompound x : c.subList(0, Math.min(14, c.size())))
                    s.line("§a" + x.getString("no") + " §f" + x.getString("vehicle") + " §7" + (x.hasKey("job") ? "J" + x.getInteger("job") + " " : "") + "by " + x.getString("by") + " §8" + com.dogpound.railmap.alarm.Recorder.clock(world, x.getLong("time")));
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.line(String.format(Locale.ROOT, "§7Speed §f%.0f km/h§7 · distance §f%.0f m§7 · track limit §f%d§7 · rated §f%.0f km/h§7 · loco %s", kmh, dist, vLim(), rated(), loco() == null ? "§cnone" : "§a" + loco().getDefinition().name()));
                s.line(String.format(Locale.ROOT, "§7Settings: ACCEL to §f%d§7 · BRAKE from §f%d§7 · RIDE at §f%d km/h§7 · ride limit Wz §f%.2f§7 · min decel §f%.2f m/s²", vAcc(), vBrk(), vRide(), rideLimit(), decelMin()));
                for (int i = 0; i < 4; i++) {
                    String r = result(i);
                    s.bar(TESTS[i], pass(i) ? 1 : cur == i ? 0.5 : 0, 1, pass(i) ? Pg.GREEN : r.startsWith("FAIL") ? Pg.RED : cur == i ? Pg.AMBER : Pg.GREY, cur == i ? "RUNNING" : r.isEmpty() ? "not run" : r.replace("|", " "));
                }
                NBTTagCompound j = job();
                if (j != null) {
                    StringBuilder b = new StringBuilder("§7Static: ");
                    for (String t : TileStaticTest.TESTS) { String r = j.getCompoundTag("st").getString(t); b.append(r.isEmpty() ? "§8" : r.startsWith("PASS") ? "§a" : "§c").append(t).append(" "); }
                    s.line(b.toString());
                } else s.line(uuid == null ? "§8BIND the vehicle on the loop" : "§eNo Final Assembly job - test only" + (F9Config.certNeedsStatic ? " (cannot certify)" : ""));
                s.button("bind", "BIND", Pg.BLUE).button("auto", "AUTO", Pg.GREEN).button("tacc", "ACCEL", Pg.BLUE).button("ttop", "TOP SPEED", Pg.BLUE).button("tride", "RIDE", Pg.BLUE).button("tbrk", "BRAKE", Pg.BLUE)
                        .button("abort", "ABORT", Pg.RED).button("certify", "CERTIFY", Pg.GREEN).button("reject", "REJECT", Pg.AMBER).button("unbind", "UNBIND", Pg.GREY);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.equals("bind") || a.equals("unbind") || a.equals("auto") || a.equals("abort") || a.equals("certify") || a.equals("reject") || a.equals("clear") || a.equals("horn") || a.startsWith("t") && !a.equals("test")) {
            if (!live()) return "§cThe screen is dark";
            String r = push(a, p); controlsChanged(); return r;
        }
        return super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        if (uuid != null) t.setString("uuid", uuid.toString());
        t.setInteger("job", jobNo); t.setString("vname", vname); t.setTag("local", local); t.setString("lastCert", lastCert); t.setDouble("wz", wz); t.setDouble("accel", accel);
    }

    @Override protected void restore(NBTTagCompound t) {
        try { uuid = t.hasKey("uuid") ? UUID.fromString(t.getString("uuid")) : null; } catch (IllegalArgumentException e) { uuid = null; }
        jobNo = t.getInteger("job"); vname = t.getString("vname"); local = t.getCompoundTag("local"); lastCert = t.getString("lastCert"); wz = t.getDouble("wz"); accel = t.getDouble("accel");
        cur = -1; auto = false;                                                        // a reload never resumes driving
    }

    /** Sperling bands, the braking limit and the acceleration arithmetic */
    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        double smooth = sperling(0.06), ok = sperling(0.35), rough = sperling(1.2);
        if (smooth > 2.0) bad.add("a glass-smooth ride gives Wz " + smooth);
        if (ok < 2.0 || ok > 3.0) bad.add("0.35 m/s² rms gives Wz " + ok + " (expect 2-3, 'good')");
        if (rough < 3.0) bad.add("1.2 m/s² rms gives Wz " + rough + " (expect > 3)");
        if (sperling(1.3) <= 3.5) bad.add("a damaged pin bush (1.3 m/s²) passes even a wagon: Wz " + sperling(1.3));
        if (sperling(1.0) <= 3.25) bad.add("a hard-landed bolster (1.0 m/s²) passes a locomotive: Wz " + sperling(1.0));
        double v = 60 / 3.6, lim = v * v / (2 * 0.5);
        if (Math.abs(lim - 277.8) > 1) bad.add("braking limit from 60 km/h at 0.5 m/s² = " + lim + " m");
        double a = 40 / 3.6 / 60;
        if (Math.abs(a - 0.185) > 0.01) bad.add("0-40 km/h in 60 s = " + a);
        return bad;
    }
}
