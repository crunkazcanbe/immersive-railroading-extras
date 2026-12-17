package com.dogpound.railmap.trk7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.build6a.B6;
import com.dogpound.railmap.build6a.Diesel;
import com.dogpound.railmap.depot.DepotTile;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.track.Rails;
import com.dogpound.railmap.track.TrackData;
import com.dogpound.railmap.track.TrackData.Metric;
import com.dogpound.railmap.track.TrackData.Seg;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.*;
import java.util.function.Predicate;

/**
 * Ballast Regulator Control Desk (batch 7 K #43): a USP-style ballast regulator set down ON the track (its block on
 * top of the rail, facing along the line toward the operator), worked from its cab desk with four joysticks - LEFT
 * WING and RIGHT WING (the shoulder ploughs: raised / shoulder / slope / full), CENTRE PLOUGH (cast left / split /
 * cast right) and BRUSH (sweeper unit height) - plus the transverse conveyor selector (OFF / TO HOPPER / TO SHOULDERS).
 * <p>
 * It works the REAL track: SURVEY walks the line either way from the machine and reads each shoulder from the world
 * (an empty formation shoulder beside the outer rail block = missing ballast, a gravel block heaped at rail level =
 * surplus stone) plus the ballast fouling and line of every IR piece (track.TrackData). START drives along it at the
 * work speed: wings down place real gravel blocks from the hopper into empty shoulders, the brush with the conveyor
 * TO HOPPER sweeps heaped stone back into the hopper, and each piece it passes gets its ballast cleaned (fouling down)
 * and its line steadied by full shoulders (lateral resistance) - the same numbers trains wear and the recording car
 * reads. SURVEY again for the after figures. Stops for a train in the section. Diesel-hydraulic like the tamper.
 */
public class TileBallastRegulator extends DepotTile implements PacketOps6.Screen {
    static final int[] RANGE = {32, 16, 64, 128};
    static final double[] SPEED = {1.0, 0.5, 2.0, 3.0};
    static final String[] WING = {"RAISED", "SHOULDER", "SLOPE", "FULL"};
    static final String[] PLOUGH = {"CAST L", "CAST L", "SPLIT", "CAST R", "CAST R"};
    static final String[] CONV = {"OFF", "TO HOPPER", "TO SHOULDERS"};
    static final Predicate<ItemStack> GRAVEL = s -> !s.isEmpty() && s.getItem() == Item.getItemFromBlock(Blocks.GRAVEL);

    final Diesel diesel = new Diesel();
    int phase, progress, index;
    final List<BlockPos> line = new ArrayList<>();
    final Set<Long> treated = new HashSet<>();
    /** survey figures {shoulder fill %, missing shoulders, surplus heaps, fouling avg, line avg} */
    double[] before, after;
    int placed, recovered, pieces;
    String fault = "";
    final Deque<String> log = new ArrayDeque<>();

    public TileBallastRegulator() { super(new String[]{"hopper"}, new String[]{"Ballast hopper"}, new int[]{27}); }

    @Override public String wiredName() { return "Ballast regulator"; }
    @Override public String gearState() {
        return !powered() ? "NO 12 V" : String.format(Locale.ROOT, "%s · shoulders %s%% -> %s%% · placed %d recovered %d · hopper %d · diesel %d%%", phaseName(),
                before == null ? "-" : Math.round(before[0]), after == null ? "-" : Math.round(after[0]), placed, recovered, gravel(), diesel.fuelPct());
    }
    @Override public int wiredLamp() { return !powered() ? 3 : !fault.isEmpty() ? 2 : 1; }

    String phaseName() { return phase == 1 ? "SURVEYING" : phase == 2 ? "REGULATING" : phase == 3 ? "SURVEY AFTER" : fault.isEmpty() ? "ready" : fault; }
    int range() { return RANGE[Math.floorMod(ctl.get("s_range"), RANGE.length)]; }
    double speed() { return SPEED[Math.floorMod(ctl.get("s_speed"), SPEED.length)]; }
    int wing(int side) { return Math.max(0, Math.min(3, ctl.get(side < 0 ? "joyl" : "joyr"))); }
    int plough() { return Math.max(-2, Math.min(2, ctl.get("joyc"))); }
    int brush() { return Math.max(0, Math.min(3, ctl.get("joyb"))); }
    int conv() { return Math.floorMod(ctl.get("s_conv"), 3); }
    int gravel() { return B6.count(store(0), GRAVEL); }

    // ---- the real shoulder profile ----------------------------------------------------------------------------------
    /** the shoulder block beside a rail block on one side: the formation level one past the outer rail block */
    BlockPos shoulder(BlockPos rail, EnumFacing side) { return rail.offset(side, Trk7.edge(world, rail, side)).down(); }

    /** 0 full (gravel / natural ground), 1 missing (air over solid ground), 2 open (air over air - an embankment edge, nothing to fill) */
    int shoulderState(BlockPos sh) {
        IBlockState s = world.getBlockState(sh);
        if (s.getBlock() == Blocks.GRAVEL) return 0;
        if (!s.getBlock().isReplaceable(world, sh)) return 0;
        return world.getBlockState(sh.down()).getMaterial().blocksMovement() ? 1 : 2;
    }

    /** a heap of gravel standing at rail level beside the track (surplus stone) */
    boolean surplus(BlockPos rail, EnumFacing side) { return world.getBlockState(rail.offset(side, Trk7.edge(world, rail, side))).getBlock() == Blocks.GRAVEL; }

    /** {fill %, missing, surplus, fouling avg, line avg} over the line */
    double[] survey() {
        int full = 0, miss = 0, heap = 0, n = 0;
        EnumFacing lat = controlFacing().rotateY();
        for (BlockPos r : line) {
            for (EnumFacing side : new EnumFacing[]{lat, lat.getOpposite()}) {
                int st = shoulderState(shoulder(r, side));
                if (st == 0) full++; else if (st == 1) miss++;
                if (surplus(r, side)) heap++;
            }
        }
        double foul = 0, ln = 0;
        TrackData d = TrackData.get(world);
        List<BlockPos> ps = Trk7.pieces(world, line);
        for (BlockPos p : ps) { Seg s = d.seg(p); foul += s.get(Metric.FOULING); ln += s.get(Metric.LINE); n++; s.seen = s.v.clone(); s.inspectedAt = world.getTotalWorldTime(); s.inspectedBy = "Ballast regulator (profile survey)"; }
        d.markDirty();
        pieces = ps.size();
        return new double[]{full + miss == 0 ? 100 : full * 100.0 / (full + miss), miss, heap, n == 0 ? 0 : foul / n, n == 0 ? 0 : ln / n};
    }

    /** the regulator's effect on one piece of track: brushing cleans the ballast, full shoulders steady the line (static for the self-test) */
    static void regulate(Seg s, int brush, int conv, double shoulderFull, double k) {
        double clean = (brush / 3.0) * (conv == 1 ? 3.0 : 1.5) * k;
        s.set(Metric.FOULING, Math.max(Metric.FOULING.fresh, s.get(Metric.FOULING) - clean));
        double steady = 0.18 * shoulderFull * k;
        s.set(Metric.LINE, Metric.LINE.fresh + (s.get(Metric.LINE) - Metric.LINE.fresh) * (1 - steady));
        s.set(Metric.TWIST, Metric.TWIST.fresh + (s.get(Metric.TWIST) - Metric.TWIST.fresh) * (1 - steady * 0.3));
    }

    /** one metre of track regulated */
    void step(BlockPos rail) {
        EnumFacing lat = controlFacing().rotateY();
        int fullSides = 0;
        for (int sgn : new int[]{-1, 1}) {
            EnumFacing side = sgn < 0 ? lat.getOpposite() : lat;
            BlockPos sh = shoulder(rail, side);
            int st = shoulderState(sh);
            // a wing down ploughs stone into an empty shoulder (the conveyor TO SHOULDERS feeds it from the hopper)
            if (st == 1 && wing(sgn) >= 1 && Trk7Config.regulatorPlacesBlocks) {
                boolean feed = conv() == 2 || plough() * sgn > 0 || wing(sgn) >= 2;
                if (feed && B6.take(store(0), GRAVEL, 1) == 1) {
                    world.setBlockState(sh, Blocks.GRAVEL.getDefaultState(), 3);
                    placed++; st = 0;
                }
            }
            if (st == 0) fullSides++;
            // the brush throws heaped stone onto the cross conveyor - back into the hopper
            if (brush() >= 1 && conv() == 1 && Trk7Config.regulatorPlacesBlocks && surplus(rail, side)) {
                BlockPos h = rail.offset(side, Trk7.edge(world, rail, side));
                if (B6.free(store(0)) > 0 || gravel() % 64 != 0) {
                    world.setBlockToAir(h);
                    B6.put(store(0), new ItemStack(Blocks.GRAVEL));
                    recovered++;
                }
            }
        }
        treat(rail, fullSides / 2.0);
        if (brush() > 0 && world instanceof WorldServer ws)
            ws.spawnParticle(EnumParticleTypes.BLOCK_DUST, rail.getX() + 0.5, rail.getY() + 0.3, rail.getZ() + 0.5, 6, 0.6, 0.1, 0.6, 0.02, net.minecraft.block.Block.getStateId(Blocks.GRAVEL.getDefaultState()));
    }

    /** the IR piece under this metre gets its ballast cleaned and line steadied, once per pass */
    void treat(BlockPos rail, double shoulderFull) {
        cam72cam.immersiverailroading.tile.TileRail r = Rails.pieceAt(world, rail);
        if (r == null) return;
        BlockPos p = Rails.pos(r);
        if (!treated.add(p.toLong())) return;
        TrackData d = TrackData.get(world);
        Seg s = d.seg(p);
        regulate(s, brush(), conv(), shoulderFull, Trk7Config.regulatorEffect);
        s.workedAt = world.getTotalWorldTime();
        s.lastWork = "REGULATED (ballast regulator): wings " + WING[wing(-1)] + "/" + WING[wing(1)] + ", brush " + brush();
        d.markDirty();
    }

    @Override
    protected String press(String id, EntityPlayer who) {
        boolean back = who != null && who.isSneaking();
        switch (id) {
            case "screen" -> { if (who != null) PacketOps6.open(who, this, 0); return ""; }
            case "joyl", "joyr" -> { ctl.set(id, Math.max(0, Math.min(3, ctl.get(id) + (back ? -1 : 1)))); return "§e" + (id.equals("joyl") ? "LEFT" : "RIGHT") + " WING " + WING[ctl.get(id)] + (back ? "" : " §7(sneak-click to raise)"); }
            case "joyc" -> { ctl.set(id, Math.max(-2, Math.min(2, ctl.get(id) + (back ? -1 : 1)))); return "§eCENTRE PLOUGH " + PLOUGH[ctl.get(id) + 2] + (ctl.get(id) == 0 ? "" : " " + Math.abs(ctl.get(id))); }
            case "joyb" -> { ctl.set(id, Math.max(0, Math.min(3, ctl.get(id) + (back ? -1 : 1)))); return "§eBRUSH " + (ctl.get(id) == 0 ? "RAISED" : "DOWN " + ctl.get(id)); }
            case "survey" -> {
                if (phase != 0) return "§7Busy";
                if (!diesel.running) return "§cStart the engine first: " + diesel.why;
                line.clear(); line.addAll(Trk7.railLine(world, pos, controlFacing(), range()));
                if (line.isEmpty()) return "§cNo Immersive Railroading track under the machine - set it down on the track, facing along it";
                phase = 1; progress = 0; after = null;
                return "§aSurveying " + line.size() + " m of track, " + range() + " m either way";
            }
            case "start" -> {
                if (phase != 0) return "§7Busy";
                if (!diesel.running) return "§cStart the engine first: " + diesel.why;
                if (before == null || line.isEmpty()) return "§cSURVEY the section first";
                if (wing(-1) == 0 && wing(1) == 0 && brush() == 0) return "§cNothing lowered - put a wing or the brush down with the joysticks";
                String t = Trk7.stockNear(world, pos, range() + 4, false);
                if (t != null) { fail("TRAIN IN SECTION: " + t + " - get a possession"); return "§cTrain in the section: " + t; }
                fault = ""; AlarmManager.get(world).clear(akey());
                phase = 2; index = 0; progress = 0; treated.clear();
                event(String.format(Locale.ROOT, "WORK STARTED: wings %s/%s, plough %s, brush %d, conveyor %s, %.1f km/h", WING[wing(-1)], WING[wing(1)], PLOUGH[plough() + 2], brush(), CONV[conv()], speed()));
                return "§aRegulating " + line.size() + " m";
            }
            case "stop" -> { if (phase != 0) { event("STOPPED at " + index + "/" + line.size() + " m by " + who(who)); phase = 0; } return "§eStopped"; }
            case "reset" -> { fault = ""; AlarmManager.get(world).clear(akey()); return "§7Fault reset"; }
            case "horn" -> { com.dogpound.railmap.sound.PackSounds.play(world, pos, "cab.horn", 1.5f, 1.1f); return "§7Horn"; }
            default -> { return null; }
        }
    }

    @Override
    protected String mechanical(String id, EntityPlayer who) {
        if (id.equals("m_estop")) {
            ctl.set(id, ctl.get(id) == 1 ? 0 : 1);
            if (ctl.get(id) == 1) { if (phase != 0) event("E-STOP"); phase = 0; }
            return ctl.get(id) == 1 ? "§cE-STOP - ploughs and brush stopped, engine down" : "§aE-stop released";
        }
        if ((id.equals("s_range") || id.equals("s_speed")) && phase != 0) return "§cNot while working";
        return null;
    }

    void fail(String why) {
        fault = why; phase = 0;
        AlarmManager.get(world).raise(world, akey(), AlarmManager.Cat.MACHINE, why.startsWith("TRAIN") ? AlarmManager.Sev.MAJOR : AlarmManager.Sev.MINOR, "BALLAST REGULATOR " + pos.getX() + "," + pos.getZ() + ": " + why, pos, false);
        event("FAULT: " + why);
    }

    String akey() { return "trk7reg:" + pos.toLong(); }

    void event(String s) {
        log.addFirst(com.dogpound.railmap.depot.DepotClock.hhmm(world) + " " + s);
        while (log.size() > 30) log.removeLast();
        Recorder.event(world, "Ballast regulator " + pos.getX() + "," + pos.getZ() + ": " + s);
    }

    @Override
    protected void work() {
        if (age % 20 == 0) {
            diesel.tick(term, ctl.get("k_batt") == 1, ctl.get("k_engine") == 1, ctl.get("m_estop") == 1, phase == 2);
            if (phase != 0 && !diesel.running) fail("ENGINE STOPPED: " + diesel.why);
            if (phase == 2) { String t = Trk7.stockNear(world, pos, range() + 4, false); if (t != null) fail("TRAIN ENTERED THE SECTION: " + t + " - work stopped"); }
            if (phase == 2 && gravel() == 0 && (wing(-1) > 0 || wing(1) > 0) && conv() != 1 && age % 200 == 0) note("hopper EMPTY - shoulders can't be filled");
        }
        if (phase == 1 || phase == 3) {
            if (++progress >= 40 + line.size()) {
                double[] m = survey();
                if (phase == 1) { before = m; after = null; event(String.format(Locale.ROOT, "SURVEY: shoulders %.0f%% full, %d missing, %d heaps, fouling %.1f%%, line %.1f mm", m[0], (int) m[1], (int) m[2], m[3], m[4])); }
                else { after = m; event(String.format(Locale.ROOT, "AFTER: shoulders %.0f%% -> %.0f%%, fouling %.1f -> %.1f%%, line %.1f -> %.1f mm", before[0], m[0], before[3], m[3], before[4], m[4])); AlarmManager.get(world).clear(akey()); }
                phase = 0;
            }
        } else if (phase == 2) {
            int per = (int) Math.max(4, Math.round(72 / speed()));     // ticks per metre at the work speed (20 t/s / (km/h / 3.6))
            if (++progress >= per) {
                progress = 0;
                if (index < line.size()) step(line.get(index));
                index++;
                if (index % 6 == 0) world.playSound(null, pos, SoundEvents.BLOCK_GRAVEL_STEP, SoundCategory.BLOCKS, 0.9f, 0.6f);
                if (index >= line.size()) {
                    phase = 3; progress = 0;
                    event(String.format(Locale.ROOT, "PASS COMPLETE: %d m, %d shoulder blocks placed, %d recovered to the hopper", line.size(), placed, recovered));
                }
            }
        }
        if (age % 10 == 0) show();
    }

    void note(String s) { log.addFirst(com.dogpound.railmap.depot.DepotClock.hhmm(world) + " " + s); while (log.size() > 30) log.removeLast(); }

    void show() {
        put("pwr", powered()); put("eng", diesel.running); put("batl", diesel.battery < 25); put("fuell", diesel.fuelPct() < 10);
        put("surv", phase == 1 || phase == 3); put("work", phase == 2); put("done", phase == 0 && after != null && fault.isEmpty());
        put("train", age % 40 == 0 ? Trk7.stockNear(world, pos, range() + 4, false) != null : ctl.get("train") == 1);
        put("hopl", gravel() < 32); put("hopf", B6.free(store(0)) == 0); put("fault", !fault.isEmpty());
        put("wl", wing(-1) > 0); put("wr", wing(1) > 0); put("brl", brush() > 0); put("conv", conv() > 0 && diesel.running);
        put("pl", plough() < 0); put("pr", plough() > 0);
        put("fuelg", diesel.fuelPct()); put("batg", Math.round(diesel.battery)); put("rpmg", Math.round(diesel.rpm * 100 / 2200));
        put("hopg", Math.min(100, gravel() * 100 / (27 * 64)));
        put("progg", phase == 2 ? index * 100 / Math.max(1, line.size()) : phase == 1 || phase == 3 ? progress * 100 / Math.max(1, 40 + line.size()) : 0);
        put("shbg", before == null ? 0 : (int) Math.round(before[0])); put("shag", after == null ? 0 : (int) Math.round(after[0]));
        put("joylv", wing(-1)); put("joyrv", wing(1)); put("joycv", plough() + 2); put("joybv", brush());
        text("placed", String.valueOf(placed)); text("recov", String.valueOf(recovered)); text("metres", String.valueOf(line.size()));
        text("kmh", phase == 2 ? B6.f1(speed()) : "0.0");
        String[] l = new String[4];
        switch (Math.floorMod(ctl.get("page"), 4)) {
            case 0 -> {
                l[0] = phase == 2 ? String.format(Locale.ROOT, "REGULATING %d/%d M", Math.min(index + 1, line.size()), line.size()) : phaseName().toUpperCase(Locale.ROOT);
                l[1] = cut((fault.isEmpty() ? diesel.why : fault).toUpperCase(Locale.ROOT), 30);
                l[2] = String.format(Locale.ROOT, "WINGS %s/%s BR %d", WING[wing(-1)], WING[wing(1)], brush());
                l[3] = String.format(Locale.ROOT, "PLOUGH %s CONV %s", PLOUGH[plough() + 2], CONV[conv()]);
            }
            case 1 -> {
                if (before == null) { l[0] = "NOT SURVEYED"; l[1] = "PRESS SURVEY"; l[2] = ""; l[3] = ""; break; }
                l[0] = String.format(Locale.ROOT, "SHOULDER %3d%% -> %s", Math.round(before[0]), after == null ? "--" : Math.round(after[0]) + "%");
                l[1] = String.format(Locale.ROOT, "MISSING %d HEAPS %d", (int) before[1], (int) before[2]);
                l[2] = String.format(Locale.ROOT, "FOUL %s -> %s %%", B6.f1(before[3]), after == null ? "--" : B6.f1(after[3]));
                l[3] = String.format(Locale.ROOT, "LINE %s -> %s MM", B6.f1(before[4]), after == null ? "--" : B6.f1(after[4]));
            }
            case 2 -> {
                l[0] = String.format(Locale.ROOT, "PLACED %d RECOVERED %d", placed, recovered);
                l[1] = String.format(Locale.ROOT, "HOPPER %d STONE", gravel());
                l[2] = String.format(Locale.ROOT, "SECTION +-%dM %d PIECES", range(), pieces);
                l[3] = log.isEmpty() ? "" : cut(log.peekFirst().toUpperCase(Locale.ROOT), 30);
            }
            default -> {
                l[0] = String.format(Locale.ROOT, "DIESEL %d L", diesel.tank.getFluidAmount());
                l[1] = String.format(Locale.ROOT, "ENG %d RPM OIL %s BAR", Math.round(diesel.rpm), B6.f1(diesel.oilBar));
                l[2] = String.format(Locale.ROOT, "BATT %d%% COOL %dC", Math.round(diesel.battery), Math.round(diesel.coolC));
                l[3] = diesel.running ? "HYDRAULICS ON" : "HYDRAULICS OFF";
            }
        }
        for (int i = 0; i < 4; i++) text("line" + (i + 1), l[i]);
    }

    // ---- the paged device screen ------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Ballast Regulator " + pos.getX() + "," + pos.getZ(), !powered() ? "§cNO 12 V" : !diesel.running ? "§eENGINE OFF" : phase == 2 ? "§6WORKING" : "§aREADY", page, "LIVE", "PROFILE", "LOG");
        switch (page) {
            case 1 -> {
                if (before == null) s.line("§8Not surveyed - press SURVEY");
                else {
                    s.bar("SHOULDERS BEFORE", before[0], 100, 0xC09020, String.format(Locale.ROOT, "%.0f %% full, %d missing, %d heaps", before[0], (int) before[1], (int) before[2]));
                    if (after != null) s.bar("SHOULDERS AFTER", after[0], 100, 0x30A050, String.format(Locale.ROOT, "%.0f %% full, %d missing, %d heaps", after[0], (int) after[1], (int) after[2]));
                    s.line(String.format(Locale.ROOT, "§7Ballast fouling: §f%.1f %%%s   §7line: §f%.2f mm SD%s", before[3], after == null ? "" : " -> " + B6.f1(after[3]) + " %", before[4], after == null ? "" : " -> " + String.format(Locale.ROOT, "%.2f", after[4]) + " mm"));
                }
                TrackData d = TrackData.get(world);
                int n = 0;
                for (BlockPos q : Trk7.pieces(world, line)) {
                    Seg sg = d.peek(q);
                    if (sg == null) continue;
                    s.line(String.format(Locale.ROOT, "§f%d,%d  §7fouling §f%.1f %%  §7line §f%.2f  §7TQI §f%d  §8%s", q.getX(), q.getZ(), sg.get(Metric.FOULING), sg.get(Metric.LINE), sg.tqi(), sg.lastWork));
                    if (++n >= 8) break;
                }
                s.button("survey", "SURVEY", Scr.BLUE);
            }
            case 2 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.bar("PROGRESS", phase == 2 ? index : 0, Math.max(1, line.size()), 0x2050B0, phase == 2 ? index + " / " + line.size() + " m" : phaseName());
                s.bar("HOPPER", gravel(), 27 * 64, gravel() < 32 ? 0xC03020 : 0x909090, gravel() + " ballast");
                s.bar("DIESEL", diesel.fuelPct(), 100, 0xC09020, diesel.tank.getFluidAmount() + " mB");
                s.line(String.format(Locale.ROOT, "§7Left wing §f%s  §7right wing §f%s  §7centre plough §f%s  §7brush §f%s  §7conveyor §f%s",
                        WING[wing(-1)], WING[wing(1)], PLOUGH[plough() + 2], brush() == 0 ? "RAISED" : "DOWN " + brush(), CONV[conv()]));
                s.line(String.format(Locale.ROOT, "§7Work speed §f%.1f km/h  §7section §f±%d m  §7placed §f%d  §7recovered §f%d", speed(), range(), placed, recovered));
                s.line("§7Engine: §f" + diesel.why + (fault.isEmpty() ? "" : "  §cFAULT: " + fault));
                s.button("survey", "SURVEY", Scr.BLUE).button("start", "START", Scr.GREEN).button("stop", "STOP", Scr.RED).button("reset", "RESET", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return com.dogpound.railmap.controls.IControlled.operate(this, a, p); }

    @Override public boolean hasCapability(Capability<?> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @SuppressWarnings("unchecked")
    @Override public <T> T getCapability(Capability<T> c, EnumFacing f) {
        if (c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return (T) new InvWrapper(store(0));
        if (c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return (T) diesel.tank;
        return super.getCapability(c, f);
    }

    static int[] pack(double[] a) { if (a == null) return new int[0]; int[] r = new int[a.length]; for (int i = 0; i < a.length; i++) r[i] = (int) Math.round(a[i] * 100); return r; }
    static double[] unpack(int[] a) { if (a.length == 0) return null; double[] r = new double[a.length]; for (int i = 0; i < a.length; i++) r[i] = a[i] / 100.0; return r; }

    @Override
    protected void saveExtra(NBTTagCompound t) {
        diesel.write(t);
        t.setInteger("phase", phase); t.setInteger("prog", progress); t.setInteger("idx", index);
        t.setInteger("placed", placed); t.setInteger("recov", recovered); t.setInteger("pieces", pieces);
        long[] ls = new long[line.size()]; for (int i = 0; i < ls.length; i++) ls[i] = line.get(i).toLong();
        net.minecraft.nbt.NBTTagList l = new net.minecraft.nbt.NBTTagList(); for (long v : ls) l.appendTag(new net.minecraft.nbt.NBTTagLong(v));
        t.setTag("line", l);
        t.setIntArray("before", pack(before)); t.setIntArray("after", pack(after));
        t.setString("fault", fault); t.setString("log", String.join("\n", log));
    }

    @Override
    protected void loadExtra(NBTTagCompound t) {
        diesel.read(t);
        phase = t.getInteger("phase"); progress = t.getInteger("prog"); index = t.getInteger("idx");
        placed = t.getInteger("placed"); recovered = t.getInteger("recov"); pieces = t.getInteger("pieces");
        line.clear();
        net.minecraft.nbt.NBTTagList l = t.getTagList("line", net.minecraftforge.common.util.Constants.NBT.TAG_LONG);
        for (int i = 0; i < l.tagCount(); i++) line.add(BlockPos.fromLong(((net.minecraft.nbt.NBTTagLong) l.get(i)).getLong()));
        before = unpack(t.getIntArray("before")); after = unpack(t.getIntArray("after"));
        fault = t.getString("fault");
        log.clear(); for (String s : t.getString("log").split("\n")) if (!s.isEmpty()) log.addLast(s);
    }
}
