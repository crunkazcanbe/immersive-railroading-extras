package com.dogpound.railmap.env7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.auto.Disruptions;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.weather.Weather;
import com.dogpound.railmap.weather.WeatherData;
import net.minecraft.block.material.Material;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;

/**
 * Slope Stability Monitoring Console (batch 7 #92): six instrumented cuttings / embankments, each a piezometer (pore
 * water pressure), an in-place inclinometer (soil movement), a rain gauge and - in rock - a rockfall fence sensor, read
 * by telemetry. Each site is a real place on the railway (Signal-Wrench a track block onto SITE): the console surveys the
 * ground around it - slope angle, cutting height, what it is made of (rock, sand / gravel, clay, soil) - and works out the
 * infinite-slope FACTOR OF SAFETY
 * <pre>  FoS = c' / (γ z sinβ cosβ) + (1 − m γw / γ) tanφ' / tanβ</pre>
 * as the rain (the weather cell) soaks in and raises the water table m. Under FoS 1.3 the slope creeps (the
 * inclinometer reads mm/h). The trigger-action plan: AMBER (moving, or FoS under 1.3) = an inspection is required; RED
 * (moving faster than the RED setting, or FoS under 1.1) = a temporary speed restriction over the site (AUTO); FAILED
 * (FoS under 1.0 for a minute) = a landslip: the line is closed until it is inspected with the AUTHORITY key. Rock sites
 * shed rocks in rain and freeze-thaw (and any real falling block near the site sets the fence off): line closed until a
 * patrol has walked it. DRAIN (16 gravel) puts counterfort drains in: the slope soaks up less and drains faster.
 */
public class TileSlopeConsole extends P7Tile {
    static final int SITES = 6;
    static final String[] SOIL = {"SOIL", "SAND/GRAVEL", "CLAY", "ROCK"};
    /** effective cohesion c' kPa (root-reinforced near the surface) and friction angle φ' degrees per ground type */
    static final double[] C = {12, 2, 8, 80}, PHI = {28, 34, 24, 42};
    static final double GAMMA = 19, GAMMA_W = 9.81, Z = 1.5, NAIL_KPA = 20;
    static final int[] TSR_KMH = {20, 40, 60}, RED_MMH = {5, 10, 20};
    static final String[] TARP = {"GREEN", "AMBER", "RED", "FAILED"};

    final long[] site = new long[SITES];
    final double[] beta = new double[SITES], height = new double[SITES], m = new double[SITES], disp = new double[SITES], vel = new double[SITES], fos = new double[SITES];
    final int[] soil = new int[SITES], state = new int[SITES], failT = new int[SITES], tsrId = new int[SITES], patrolT = new int[SITES], inspectT = new int[SITES];
    final boolean[] nailed = new boolean[SITES], drained = new boolean[SITES], rockfall = new boolean[SITES], slipped = new boolean[SITES], tsrAuto = new boolean[SITES];
    final long[] inspected = new long[SITES];
    final transient boolean[] holding = new boolean[SITES];
    int precip;

    public TileSlopeConsole() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); java.util.Arrays.fill(site, Long.MIN_VALUE); java.util.Arrays.fill(fos, 9.99); }

    @Override public String wiredName() { return "Slope console " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        int worst = 0, n = 0; for (int i = 0; i < SITES; i++) if (site[i] != Long.MIN_VALUE) { n++; worst = Math.max(worst, state[i]); }
        return n + " site(s) · worst " + TARP[worst] + (mains.ok ? "" : " · NO SUPPLY");
    }
    @Override public int wiredLamp() { int w = 0; for (int i = 0; i < SITES; i++) if (site[i] != Long.MIN_VALUE) w = Math.max(w, state[i]); return !powered() ? 3 : w >= 2 ? 3 : w == 1 ? 2 : 1; }

    int sel() { return Math.floorMod(ctl.get("s_site"), SITES); }
    boolean auto() { return ctl.get("s_auto") == 1; }
    boolean auth() { return ctl.get("k_auth") == 1; }
    int tsrKmh() { return TSR_KMH[Math.floorMod(ctl.get("s_tsr"), TSR_KMH.length)]; }
    int redMmh() { return RED_MMH[Math.floorMod(ctl.get("s_red"), RED_MMH.length)]; }

    /** the infinite-slope factor of safety */
    static double fos(double betaDeg, int soil, double m) { return fos(betaDeg, soil, m, false); }
    /** nailed = soil nails / rock bolts through the face: +20 kPa effective cohesion */
    static double fos(double betaDeg, int soil, double m, boolean nailed) {
        if (betaDeg < 5) return 9.99;
        double b = Math.toRadians(Math.min(70, betaDeg));
        double f = (C[soil] + (nailed ? NAIL_KPA : 0)) / (GAMMA * Z * Math.sin(b) * Math.cos(b)) + (1 - m * GAMMA_W / GAMMA) * Math.tan(Math.toRadians(PHI[soil])) / Math.tan(b);
        return Math.min(9.99, Math.max(0, f));
    }
    /** inclinometer creep, mm per game hour, at a factor of safety */
    static double creep(double fos) { return fos >= 1.3 ? 0 : 40 * Math.pow((1.3 - fos) / 0.3, 2); }
    /** water-table rise per 5 s for a precipitation level 0-3, drained or not */
    static double soak(int precip, double m, boolean drained) { return new double[]{0, 0.004, 0.012, 0.03}[Math.max(0, Math.min(3, precip))] * (drained ? 0.4 : 1) - 0.0005 - 0.006 * m * (drained ? 2 : 1); }
    static int tarp(double fos, double vel, int red, boolean slipped) { return slipped ? 3 : vel >= red || fos < 1.1 ? 2 : vel >= 1 || fos < 1.3 ? 1 : 0; }

    /** survey the ground round a site: steepest slope within 10 blocks, its height and what it is made of */
    void survey(int i) {
        BlockPos s = BlockPos.fromLong(site[i]);
        double best = 0, h = 0; int kind = 0;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int[] d : dirs) {
            double unit = Math.hypot(d[0], d[1]);
            for (int k = 2; k <= 10; k++) {
                BlockPos q = new BlockPos(s.getX() + d[0] * k, 0, s.getZ() + d[1] * k);
                if (!world.isBlockLoaded(q)) break;
                int top = world.getHeight(q).getY() - 1;
                double rise = Math.abs(top - s.getY());
                if (rise < 2) continue;
                double a = Math.toDegrees(Math.atan(rise / (k * unit)));
                if (a > best) {
                    best = a; h = Math.max(h, rise);
                    Material mt = world.getBlockState(new BlockPos(q.getX(), Math.min(top, s.getY()) + (top > s.getY() ? (int) (rise / 2) : 0), q.getZ())).getMaterial();
                    kind = mt == Material.ROCK ? 3 : mt == Material.SAND ? 1 : mt == Material.CLAY ? 2 : 0;
                }
            }
        }
        beta[i] = best; height[i] = h; soil[i] = kind;
    }

    @Override
    protected void serverTick() {
        if (age % 100 != 11) return;                                     // every 5 s
        boolean on = live();
        mainsTick(on ? 400 : 0);
        postLoad(on ? 400 : 0);
        long now = world.getTotalWorldTime();
        precip = 0;
        for (int i = 0; i < SITES; i++) {
            if (site[i] == Long.MIN_VALUE) { state[i] = 0; continue; }
            BlockPos s = BlockPos.fromLong(site[i]);
            if (!world.isBlockLoaded(s)) continue;
            if (age % 1200 == 11 || beta[i] == 0 && height[i] == 0) survey(i);
            WeatherData.Cell c = Weather.cell(world, s);
            int pr = Weather.on() ? c.precip : world.isThundering() ? 3 : world.isRaining() ? 2 : 0;
            precip = Math.max(precip, pr);
            m[i] = E7.clamp(m[i] + soak(pr, m[i], drained[i]) + (Weather.on() ? Math.min(0.01, c.water / 30000) : 0), 0, 1);
            fos[i] = fos(beta[i], soil[i], m[i], nailed[i]);
            vel[i] = creep(fos[i]);
            disp[i] += vel[i] * 0.1;                                       // 5 s = a tenth of a game hour
            failT[i] = fos[i] < 1.0 ? failT[i] + 5 : 0;
            if (failT[i] >= 60 && !slipped[i]) {
                slipped[i] = true; disp[i] += 500;
                trip("slip" + i, AlarmManager.Cat.INCIDENT, AlarmManager.Sev.CRITICAL, String.format(Locale.ROOT, "LANDSLIP at site %d (%d,%d): %s slope %.0f° failed (FoS %.2f)", i + 1, s.getX(), s.getZ(), SOIL[soil[i]], beta[i], fos[i]));
            }
            // rockfall: rain and freeze-thaw shed rocks from steep rock; a real falling block near the site trips the fence
            if (soil[i] == 3 && !rockfall[i]) {
                double air = Weather.on() ? c.air : 10;
                double chance = Env7Config.rockfall * 0.0008 * (pr >= 2 ? 3 : 1) * (Math.abs(air) < 2 ? 4 : 1) * (beta[i] > 50 ? 2 : 1);
                boolean real = !world.getEntitiesWithinAABB(EntityFallingBlock.class, new AxisAlignedBB(s).grow(8, 12, 8)).isEmpty();
                if (real || world.rand.nextDouble() < chance) {
                    rockfall[i] = true;
                    trip("rock" + i, AlarmManager.Cat.INCIDENT, AlarmManager.Sev.MAJOR, "ROCKFALL FENCE SENSOR at site " + (i + 1) + " (" + s.getX() + "," + s.getZ() + ")" + (real ? " - falling blocks seen" : ""));
                }
            }
            if (patrolT[i] > 0 && (patrolT[i] -= 5) <= 0) { rockfall[i] = false; event("PATROL: site " + (i + 1) + " walked - rocks cleared, fence reset"); }
            if (inspectT[i] > 0 && (inspectT[i] -= 5) <= 0) {
                inspected[i] = now + 24000;
                event(String.format(Locale.ROOT, "INSPECTION site %d: %s %.0f° %.0f m high, FoS %.2f, water table %.0f %%, moved %.0f mm (%.1f mm/h)%s",
                        i + 1, SOIL[soil[i]], beta[i], height[i], fos[i], m[i] * 100, disp[i], vel[i], slipped[i] && fos[i] >= 1.0 && auth() ? " - slip made safe, line may reopen" : ""));
                if (slipped[i] && fos[i] >= 1.0 && auth()) { slipped[i] = false; AlarmManager.get(world).clear("p7:" + pos.toLong() + ":slip" + i); }
            }
            int was = state[i];
            state[i] = tarp(fos[i], vel[i], redMmh(), slipped[i]);
            if (state[i] != was && powered()) event(String.format(Locale.ROOT, "SITE %d %s -> %s (FoS %.2f, %.1f mm/h)", i + 1, TARP[was], TARP[state[i]], fos[i], vel[i]));
            standing("amber" + i, powered() && state[i] == 1 && now > inspected[i], AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "SLOPE SITE " + (i + 1) + " AMBER - INSPECTION REQUIRED (" + s.getX() + "," + s.getZ() + ")");
            standing("red" + i, powered() && state[i] == 2, AlarmManager.Cat.GENERAL, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "SLOPE SITE %d RED: FoS %.2f, moving %.1f mm/h", i + 1, fos[i], vel[i]));
            if (on && auto()) {
                if (state[i] >= 2 && !E7.tsrLive(world, tsrId[i])) { tsrId[i] = E7.tsr(world, tsrId[i], "slope site " + (i + 1), s, 32, tsrKmh(), wiredName()); tsrAuto[i] = true; event("TSR " + tsrKmh() + " km/h over site " + (i + 1) + " (#" + tsrId[i] + ")"); }
                else if (state[i] <= 1 && tsrAuto[i] && E7.tsrLive(world, tsrId[i])) { tsrId[i] = E7.lift(world, tsrId[i], wiredName()); tsrAuto[i] = false; event("TSR over site " + (i + 1) + " lifted"); }
            }
            boolean hold = Env7Config.slipHolds && (slipped[i] || rockfall[i]);
            String key = "env7slope:" + pos.toLong() + ":" + i;
            if (hold && !holding[i]) { Disruptions.hold(world, key, slipped[i] ? "landslip" : "rockfall", s.getX() + 0.5, s.getY(), s.getZ() + 0.5, 24); event("LINE CLOSED at site " + (i + 1)); }
            if (!hold && holding[i]) { Disruptions.release(world, key, "slope safe"); event("LINE REOPENED at site " + (i + 1)); }
            holding[i] = hold;
        }
        lamps();
    }

    void lamps() {
        boolean p = powered();
        int i = sel();
        put("pwr", p); put("sup", p && mains.ok); put("auto", p && auto()); put("rain", p && precip >= 2);
        boolean hold = false, tsr = false, insp = false;
        for (int k = 0; k < SITES; k++) {
            boolean used = site[k] != Long.MIN_VALUE;
            String n = String.valueOf(k + 1);
            put("sg" + n, p && used && state[k] == 0); put("sa" + n, p && used && state[k] == 1); put("sr" + n, p && used && state[k] >= 2);
            put("rf" + n, p && rockfall[k]); put("sl" + n, p && k == i);
            hold |= holding[k]; tsr |= E7.tsrLive(world, tsrId[k]); insp |= used && state[k] == 1 && world.getTotalWorldTime() > inspected[k];
        }
        put("hold", p && hold); put("tsrl", p && tsr); put("insp", p && insp); put("drainl", p && drained[i]); put("nailed", p && nailed[i]);
        put("fosg", (int) Math.round(Math.min(2, fos[i]) * 100)); put("poreg", (int) Math.round(m[i] * 100)); put("velg", (int) Math.round(Math.min(40, vel[i]))); put("raing", precip * 33);
        boolean used = site[i] != Long.MIN_VALUE;
        text("site", used ? String.format(Locale.ROOT, "SITE %d %d %d", i + 1, BlockPos.fromLong(site[i]).getX(), BlockPos.fromLong(site[i]).getZ()) : "SITE " + (i + 1) + " FREE");
        text("fos", used ? String.format(Locale.ROOT, "FOS %.2f", fos[i]) : "");
        text("disp", used ? String.format(Locale.ROOT, "%.0f MM", disp[i]) : "");
        text("vel", used ? String.format(Locale.ROOT, "%.1f MM/H", vel[i]) : "");
        text("pore", used ? String.format(Locale.ROOT, "M %.0f%%", m[i] * 100) : "");
        text("angle", used ? String.format(Locale.ROOT, "%.0f DEG %.0fM", beta[i], height[i]) : "");
        text("soil", used ? SOIL[soil[i]] : "");
        text("rainx", new String[]{"DRY", "LIGHT RAIN", "RAIN", "STORM"}[Math.max(0, Math.min(3, precip))]);
        text("line", !p ? "" : !mains.ok ? "NO SUPPLY" : used ? TARP[state[i]] + (rockfall[i] ? " ROCKFALL" : "") + (patrolT[i] > 0 ? " PATROL OUT" : inspectT[i] > 0 ? " INSPECTOR OUT" : "") : "LINK A SITE");
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("siteln") && !control.startsWith("sl")) return null;
        int i = sel();
        site[i] = pick.toLong(); m[i] = 0; disp[i] = 0; vel[i] = 0; slipped[i] = false; rockfall[i] = false; drained[i] = false; nailed[i] = false;
        survey(i);
        fos[i] = fos(beta[i], soil[i], 0);
        event(String.format(Locale.ROOT, "SITE %d instrumented at %d,%d,%d: %s %.0f° %.0f m - dry FoS %.2f", i + 1, pick.getX(), pick.getY(), pick.getZ(), SOIL[soil[i]], beta[i], height[i], fos[i]));
        controlsChanged();
        return String.format(Locale.ROOT, "§aSite %d: %s slope %.0f°, %.0f m high, dry FoS %.2f", i + 1, SOIL[soil[i]], beta[i], height[i], fos[i]);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        int i = sel();
        boolean used = site[i] != Long.MIN_VALUE;
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "siteln": return "§7Hold a Signal Wrench: pick a track block in the cutting, then click SITE (slot = the SITE selector)";
            case "scan": { if (!used) return "§7Site " + (i + 1) + " not linked"; survey(i); return String.format(Locale.ROOT, "§aResurveyed: %s %.0f°, %.0f m", SOIL[soil[i]], beta[i], height[i]); }
            case "inspect": {
                String l = lockedOut(p); if (l != null) return l;
                if (!used) return "§7Site " + (i + 1) + " not linked";
                inspectT[i] = 60; event("INSPECTION of site " + (i + 1) + " ordered by " + who(p));
                return "§aGeotechnical inspector on the way - report in a minute" + (slipped[i] ? (auth() ? " (AUTHORITY: may reopen)" : " §e(turn the AUTHORITY key to reopen the line)") : "");
            }
            case "patrol": {
                String l = lockedOut(p); if (l != null) return l;
                if (!rockfall[i]) return "§7No rockfall at site " + (i + 1);
                patrolT[i] = 60; event("PATROL sent to site " + (i + 1) + " by " + who(p));
                return "§aPatrol walking the site - fence reset in a minute";
            }
            case "tsr": {
                String l = lockedOut(p); if (l != null) return l;
                if (!used) return "§7Site " + (i + 1) + " not linked";
                if (E7.tsrLive(world, tsrId[i])) { tsrId[i] = E7.lift(world, tsrId[i], who(p)); tsrAuto[i] = false; event("TSR site " + (i + 1) + " lifted by " + who(p)); return "§eTSR being taken out"; }
                tsrId[i] = E7.tsr(world, 0, "slope site " + (i + 1), BlockPos.fromLong(site[i]), 32, tsrKmh(), who(p) + " (slope console)"); tsrAuto[i] = false;
                event("TSR " + tsrKmh() + " km/h site " + (i + 1) + " by " + who(p));
                return "§6TSR " + tsrKmh() + " km/h requested (#" + tsrId[i] + ")";
            }
            case "drain": {
                if (!used) return "§7Site " + (i + 1) + " not linked";
                if (drained[i]) return "§7Site " + (i + 1) + " already has counterfort drains";
                Item g = Item.getItemFromBlock(Blocks.GRAVEL);
                if (!E7.take(p, st -> st.getItem() == g, 16)) return "§cBring 16 gravel for the counterfort drains";
                drained[i] = true; event("COUNTERFORT DRAINS installed at site " + (i + 1) + " by " + who(p));
                return "§aDrains in: the slope soaks up less and drains faster";
            }
            case "nail": {
                if (!used) return "§7Site " + (i + 1) + " not linked";
                if (nailed[i]) return "§7Site " + (i + 1) + " is already nailed";
                if (!E7.take(p, st -> st.getItem() == net.minecraft.init.Items.IRON_INGOT, 8)) return "§cBring 8 iron ingots for the soil nails / rock bolts";
                nailed[i] = true; event("SOIL NAILS / ROCK BOLTS installed at site " + (i + 1) + " by " + who(p) + " (+20 kPa)");
                return "§aNailed: +20 kPa - FoS now " + String.format(Locale.ROOT, "%.2f", fos(beta[i], soil[i], m[i], true));
            }
            case "ack": for (int k = 0; k < SITES; k++) AlarmManager.get(world).clear("p7:" + pos.toLong() + ":rock" + k); return "§7Acknowledged";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Slope Stability Monitoring Console " + at(), !powered() ? "§cNO 12 V" : "§f" + gearState(), page, "SITES", "SELECTED", "LOG");
        int i = sel();
        switch (page) {
            case 1 -> {
                if (site[i] == Long.MIN_VALUE) { s.line("§7Site " + (i + 1) + " is free - Signal-Wrench a track block onto SITE"); break; }
                s.bar("FACTOR OF SAFETY", fos[i], 2, fos[i] < 1.1 ? 0xC03020 : fos[i] < 1.3 ? 0xC09020 : 0x30A050, String.format(Locale.ROOT, "%.2f (amber < 1.3, red < 1.1, fails < 1.0)", fos[i]));
                s.bar("WATER TABLE", m[i], 1, 0x3070C0, String.format(Locale.ROOT, "m = %.0f %% of the failure depth%s%s", m[i] * 100, drained[i] ? " (drained)" : "", nailed[i] ? " (nailed)" : ""));
                s.bar("MOVEMENT", vel[i], 40, vel[i] >= redMmh() ? 0xC03020 : vel[i] >= 1 ? 0xC09020 : 0x30A050, String.format(Locale.ROOT, "%.1f mm/h, %.0f mm since installed", vel[i], disp[i]));
                s.line(String.format(Locale.ROOT, "§7Ground: §f%s §7c' %.0f kPa φ' %.0f°  §7slope §f%.0f° %.0f m high", SOIL[soil[i]], C[soil[i]], PHI[soil[i]], beta[i], height[i]));
                s.line("§7TARP: §f" + TARP[state[i]] + "  §7TSR: §f" + (E7.tsrLive(world, tsrId[i]) ? "#" + tsrId[i] : "none") + "  §7line: §f" + (holding[i] ? "§cCLOSED" : "open") + (rockfall[i] ? "  §cROCKFALL" : ""));
                s.button("inspect", "INSPECT", Scr.BLUE).button("patrol", "PATROL", Scr.GREEN).button("tsr", "TSR ON/OFF", Scr.AMBER).button("drain", "DRAINS (16 GRAVEL)", Scr.GREY).button("nail", "NAILS (8 IRON)", Scr.GREY);
            }
            case 2 -> logPage(s);
            default -> {
                for (int k = 0; k < SITES; k++) {
                    if (site[k] == Long.MIN_VALUE) { s.line("§8" + (k + 1) + "  - free"); continue; }
                    String col = new String[]{"§a", "§e", "§c", "§4"}[state[k]];
                    s.line(String.format(Locale.ROOT, "%s%d  %-6s §7%-11s %3.0f° FoS §f%.2f §7m %3.0f%% §f%5.1f mm/h %s%s", col, k + 1, TARP[state[k]], SOIL[soil[k]], beta[k], fos[k], m[k] * 100, vel[k],
                            rockfall[k] ? "§cROCK " : "", holding[k] ? "§cCLOSED" : ""));
                }
                s.line("§7Rain: §f" + new String[]{"dry", "light rain", "rain", "storm"}[Math.max(0, Math.min(3, precip))] + "  §7AUTO TSR: §f" + (auto() ? tsrKmh() + " km/h at RED" : "off") + "  §7RED at §f" + redMmh() + " mm/h");
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) {
        for (int i = 0; i < SITES; i++) {
            NBTTagCompound c = new NBTTagCompound();
            c.setLong("p", site[i]); c.setDouble("b", beta[i]); c.setDouble("h", height[i]); c.setDouble("m", m[i]); c.setDouble("d", disp[i]); c.setInteger("soil", soil[i]);
            c.setInteger("tsr", tsrId[i]); c.setBoolean("ta", tsrAuto[i]); c.setBoolean("dr", drained[i]); c.setBoolean("nl", nailed[i]); c.setBoolean("rf", rockfall[i]); c.setBoolean("sl", slipped[i]); c.setLong("ins", inspected[i]);
            t.setTag("site" + i, c);
        }
    }
    @Override protected void restore(NBTTagCompound t) {
        for (int i = 0; i < SITES; i++) {
            if (!t.hasKey("site" + i)) continue;
            NBTTagCompound c = t.getCompoundTag("site" + i);
            site[i] = c.getLong("p"); beta[i] = c.getDouble("b"); height[i] = c.getDouble("h"); m[i] = c.getDouble("m"); disp[i] = c.getDouble("d"); soil[i] = c.getInteger("soil");
            tsrId[i] = c.getInteger("tsr"); tsrAuto[i] = c.getBoolean("ta"); drained[i] = c.getBoolean("dr"); nailed[i] = c.getBoolean("nl"); rockfall[i] = c.getBoolean("rf"); slipped[i] = c.getBoolean("sl"); inspected[i] = c.getLong("ins");
            fos[i] = fos(beta[i], soil[i], m[i], nailed[i]);
        }
    }
}
