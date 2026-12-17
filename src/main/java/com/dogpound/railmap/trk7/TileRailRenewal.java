package com.dogpound.railmap.trk7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.build6a.B6;
import com.dogpound.railmap.build6a.Diesel;
import com.dogpound.railmap.depot.DepotTile;
import com.dogpound.railmap.factory.ore.ItemMaterial;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.track.Rails;
import com.dogpound.railmap.track.TrackData;
import com.dogpound.railmap.track.TrackData.Metric;
import com.dogpound.railmap.track.TrackData.Seg;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

import java.util.*;
import java.util.function.Predicate;

/**
 * Rail Renewal Train Console (batch 7 K #44): the control car of a track renewal train (a P95-style relaying train),
 * set down ON the track at the worksite, facing along it. SURVEY lists the real IR track pieces either way from it with
 * their rail wear, surface damage, failed sleepers and gauge spread (track.TrackData) and marks which need renewal.
 * Each piece is renewed in six stages the console coordinates - UNCLIP (fastenings off), LIFT RAIL (old rail lifted out
 * to the scrap wagon, the gantry down), REMOVE SLEEPERS, INSERT SLEEPERS (new ones from the sleeper wagons, spaced by
 * the chain), THREAD RAIL (new rail threaded in by the gantry) and CLIP UP - in order, by hand (the stage buttons) or
 * in AUTO. SCOPE picks rail only / sleepers only / both. Each piece takes real material from the stores: new rails
 * (irRail), new sleepers (irTie) and clips, and old rail comes back as scrap steel. Renewed track has new rail and
 * sleepers (rail wear, surface, sleepers, gauge back to new) but is left unconsolidated (Trk7Config.renewNeedsTamping):
 * its top is at the alert limit, so a TSR applies until the ballast tamper has been over it. Stops for a train.
 */
public class TileRailRenewal extends DepotTile implements PacketOps6.Screen {
    static final String[] STAGE = {"UNCLIP", "LIFT RAIL", "REMOVE SLEEPERS", "INSERT SLEEPERS", "THREAD RAIL", "CLIP UP"};
    static final String[] SID = {"st_unclip", "st_lift", "st_remove", "st_insert", "st_thread", "st_clip"};
    static final String[] SCOPE = {"RAIL+SLEEPERS", "RAIL ONLY", "SLEEPERS ONLY"};
    static final int[] RANGE = {32, 16, 64, 128};
    /** stage seconds per 10 m of track */
    static final int[] SECS = {6, 8, 10, 10, 8, 6};

    static final Predicate<ItemStack> RAIL = s -> B6.ore(s, "irRail");
    static final Predicate<ItemStack> TIE = s -> B6.ore(s, "irTie");
    static final Predicate<ItemStack> CLIP = s -> !s.isEmpty() && s.getItem() instanceof ItemMaterial && ItemMaterial.of(s) == ItemMaterial.M.CLIPS;

    final Diesel diesel = new Diesel();
    final List<BlockPos> pieces = new ArrayList<>();
    /** per piece: the next stage to do (0..6, 6 = renewed), -1 = not selected */
    final List<Integer> stage = new ArrayList<>();
    int cur = -1, running = -1, progress, need, renewedM, scrap;
    boolean auto;
    String fault = "";
    final Deque<String> log = new ArrayDeque<>();

    public TileRailRenewal() {
        super(new String[]{"rails", "ties", "clips", "scrap"}, new String[]{"New rail wagon", "Sleeper wagons", "Clip bins", "Scrap wagon"}, new int[]{27, 27, 9, 27});
    }

    @Override public String wiredName() { return "Rail renewal train"; }
    @Override public String gearState() {
        return !powered() ? "NO 12 V" : String.format(Locale.ROOT, "%s · %d pieces, %d renewed (%d m) · rails %d sleepers %d clips %d · diesel %d%%", running >= 0 ? "WORKING " + STAGE[running] : fault.isEmpty() ? "ready" : fault,
                pieces.size(), done(), renewedM, B6.count(store(0), RAIL), B6.count(store(1), TIE), B6.count(store(2), CLIP), diesel.fuelPct());
    }
    @Override public int wiredLamp() { return !powered() ? 3 : !fault.isEmpty() ? 2 : 1; }

    int scope() { return Math.floorMod(ctl.get("s_scope"), 3); }
    int range() { return RANGE[Math.floorMod(ctl.get("s_range"), RANGE.length)]; }
    boolean doRail() { return scope() != 2; }
    boolean doTies() { return scope() != 1; }
    boolean gantryDown() { return ctl.get("m_gantry") == 1; }
    int done() { int n = 0; for (int s : stage) if (s >= 6) n++; return n; }

    /** does this stage apply to the scope? (rail only skips the sleeper stages, sleepers only skips the rail exchange) */
    static boolean applies(int st, int scope) {
        if (scope == 1) return st != 2 && st != 3;
        if (scope == 2) return st != 1 && st != 4;
        return true;
    }

    /** the next stage of a piece that applies to the scope from `from` on (6 = finished) */
    static int next(int from, int scope) { int s = from; while (s < 6 && !applies(s, scope)) s++; return s; }

    /** material for a piece: {rails, sleepers, clips} (static for the self-test) */
    static int[] bill(int lengthM, boolean rail, boolean ties) {
        int r = rail ? (int) Math.ceil(lengthM * Trk7Config.railsPerM) : 0;
        int t = ties ? (int) Math.ceil(lengthM * Trk7Config.tiesPerM) : 0;
        int c = (int) Math.ceil((ties ? t : lengthM * Trk7Config.tiesPerM) / 4.0);   // a bag of clips does four sleepers
        return new int[]{r, t, c};
    }

    /** the renewal's effect on the piece's condition (static for the self-test) */
    static void renew(Seg s, boolean rail, boolean ties, boolean unconsolidated) {
        if (rail) { s.set(Metric.RAIL, Metric.RAIL.fresh); s.set(Metric.SURFACE, Metric.SURFACE.fresh); s.set(Metric.GAUGE, s.get(Metric.GAUGE) * 0.5); }
        if (ties) { s.set(Metric.SLEEPERS, Metric.SLEEPERS.fresh); s.set(Metric.GAUGE, Metric.GAUGE.fresh); }
        if (unconsolidated) { s.set(Metric.TOP, Math.max(s.get(Metric.TOP), Metric.TOP.alert + 0.1)); s.set(Metric.LINE, Math.max(s.get(Metric.LINE), Metric.LINE.alert * 0.8)); }
    }

    /** does a piece want renewal? (rail or sleepers past the alert limit) */
    static boolean wants(Seg s) { return s.get(Metric.RAIL) >= Metric.RAIL.alert || s.get(Metric.SURFACE) >= Metric.SURFACE.alert || s.get(Metric.SLEEPERS) >= Metric.SLEEPERS.alert || s.get(Metric.GAUGE) >= Metric.GAUGE.alert; }

    int lengthOf(BlockPos p) { Seg s = TrackData.get(world).peek(p); return s != null && s.lengthM > 0 ? s.lengthM : 10; }

    void survey() {
        pieces.clear(); stage.clear();
        pieces.addAll(Trk7.pieces(world, Trk7.railLine(world, pos, controlFacing(), range())));
        TrackData d = TrackData.get(world);
        for (BlockPos p : pieces) {
            Seg s = d.seg(p);
            cam72cam.immersiverailroading.tile.TileRail r = Rails.pieceAt(world, p);
            if (r != null && s.lengthM == 0) { s.lengthM = Rails.lengthM(r); s.radius = Rails.radius(r); s.gaugeMm = Rails.gaugeMm(r); }
            s.seen = s.v.clone(); s.inspectedAt = world.getTotalWorldTime(); s.inspectedBy = "Rail renewal train (survey)";
            stage.add(wants(s) ? next(0, scope()) : -1);
        }
        d.markDirty();
        cur = firstOpen();
    }

    int firstOpen() { for (int i = 0; i < stage.size(); i++) if (stage.get(i) >= 0 && stage.get(i) < 6) return i; return -1; }

    /** start stage `st` on the current piece: null = started, else why not */
    String begin(int st) {
        if (cur < 0 || cur >= pieces.size()) return "No piece selected - SURVEY, then SELECT one (or the first marked one is taken)";
        int at = stage.get(cur);
        if (at < 0) return "That piece isn't marked for renewal - press MARK to add it";
        if (at >= 6) return "Piece " + (cur + 1) + " is already renewed";
        if (st != at) return "Next on piece " + (cur + 1) + " is " + STAGE[at] + (st < at ? " (" + STAGE[st] + " already done)" : " - stages go in order");
        if (!diesel.running) return "Engine not running: " + diesel.why;
        String t = Trk7.stockNear(world, pieces.get(cur), lengthOf(pieces.get(cur)) + 8, false);
        if (t != null) return "TRAIN ON THE WORKSITE: " + t;
        if ((st == 1 || st == 4) && !gantryDown()) return "Lower the rail gantry onto the rails first (GANTRY lever DOWN)";
        if (st != 1 && st != 4 && gantryDown() && (st == 2 || st == 3)) return "Raise the rail gantry clear - the sleeper chain works under it";
        int[] b = bill(lengthOf(pieces.get(cur)), doRail(), doTies());
        if (st == 3 && B6.count(store(1), TIE) < b[1]) return "Sleeper wagons short: need " + b[1] + " irTie, have " + B6.count(store(1), TIE);
        if (st == 4 && B6.count(store(0), RAIL) < b[0]) return "New rail wagon short: need " + b[0] + " irRail, have " + B6.count(store(0), RAIL);
        if (st == 5 && B6.count(store(2), CLIP) < b[2]) return "Clip bins short: need " + b[2] + " clips, have " + B6.count(store(2), CLIP);
        if (st == 1 && B6.free(store(3)) == 0) return "Scrap wagon full - empty it";
        running = st; progress = 0;
        need = Math.max(40, SECS[st] * 20 * lengthOf(pieces.get(cur)) / 10);
        return null;
    }

    /** a stage finished on the current piece */
    void finish() {
        int st = running;
        BlockPos p = pieces.get(cur);
        int len = lengthOf(p);
        int[] b = bill(len, doRail(), doTies());
        switch (st) {
            case 1 -> { int n = (int) Math.ceil(len * Trk7Config.railsPerM); B6.put(store(3), new ItemStack(Items.IRON_INGOT, n)); scrap += n; }   // worn rail cut up for scrap
            case 3 -> B6.take(store(1), TIE, b[1]);
            case 4 -> B6.take(store(0), RAIL, b[0]);
            case 5 -> B6.take(store(2), CLIP, b[2]);
            default -> { }
        }
        int nx = next(st + 1, scope());
        stage.set(cur, nx);
        note(String.format(Locale.ROOT, "piece %d %d,%d: %s done", cur + 1, p.getX(), p.getZ(), STAGE[st]));
        PackSounds.play(world, pos, "grid.relay_clunk", 0.7f, 0.7f);
        if (nx >= 6) {
            TrackData d = TrackData.get(world);
            Seg s = d.seg(p);
            renew(s, doRail(), doTies(), Trk7Config.renewNeedsTamping);
            s.workedAt = world.getTotalWorldTime();
            s.lastWork = "RENEWED " + SCOPE[scope()] + " (renewal train)" + (Trk7Config.renewNeedsTamping ? " - tamp before line speed" : "");
            d.markDirty();
            renewedM += len;
            event(String.format(Locale.ROOT, "PIECE %d,%d RENEWED (%s, %d m)%s", p.getX(), p.getZ(), SCOPE[scope()], len, Trk7Config.renewNeedsTamping ? " - unconsolidated, TSR until tamped" : ""));
            world.playSound(null, pos, SoundEvents.BLOCK_ANVIL_PLACE, SoundCategory.BLOCKS, 0.5f, 0.8f);
            int f = firstOpen();
            if (auto && f < 0) { auto = false; event("AUTO: worksite complete - " + done() + " pieces renewed"); }
            cur = f >= 0 ? f : cur;
        }
        running = -1;
        if (auto && cur >= 0 && stage.get(cur) < 6) { String w = begin(stage.get(cur)); if (w != null) { auto = false; fail("AUTO HELD: " + w); } }
    }

    void fail(String why) {
        fault = why; running = -1; auto = false;
        AlarmManager.get(world).raise(world, akey(), AlarmManager.Cat.MACHINE, why.contains("TRAIN") ? AlarmManager.Sev.MAJOR : AlarmManager.Sev.MINOR, "RAIL RENEWAL TRAIN " + pos.getX() + "," + pos.getZ() + ": " + why, pos, false);
        event("FAULT: " + why);
    }

    String akey() { return "trk7rrt:" + pos.toLong(); }

    void note(String s) { log.addFirst(com.dogpound.railmap.depot.DepotClock.hhmm(world) + " " + s); while (log.size() > 40) log.removeLast(); }
    void event(String s) { note(s); Recorder.event(world, "Rail renewal train " + pos.getX() + "," + pos.getZ() + ": " + s); }

    @Override
    protected String press(String id, EntityPlayer who) {
        for (int i = 0; i < SID.length; i++)
            if (id.equals(SID[i])) {
                if (running >= 0) return "§7Busy: " + STAGE[running];
                if (auto) return "§eAUTO is running the stages - press HOLD to take over";
                if (!applies(i, scope())) return "§7" + STAGE[i] + " isn't part of " + SCOPE[scope()];
                String w = begin(i);
                if (w != null) return "§c" + w;
                event(STAGE[i] + " started on piece " + (cur + 1) + " by " + who(who));
                return "§a" + STAGE[i] + " - piece " + (cur + 1);
            }
        switch (id) {
            case "screen" -> { if (who != null) PacketOps6.open(who, this, 0); return ""; }
            case "survey" -> {
                if (running >= 0 || auto) return "§7Busy";
                if (!diesel.running) return "§cStart the engine first: " + diesel.why;
                survey();
                if (pieces.isEmpty()) return "§cNo Immersive Railroading track under the train - set it down on the track, facing along it";
                int marked = 0; for (int s : stage) if (s >= 0) marked++;
                event("SURVEY: " + pieces.size() + " pieces, " + marked + " need renewal");
                return "§a" + pieces.size() + " pieces surveyed, " + marked + " marked for renewal";
            }
            case "prev", "nextp" -> {
                if (pieces.isEmpty()) return "§7SURVEY first";
                if (running >= 0) return "§7Finish the stage first";
                cur = Math.floorMod((cur < 0 ? 0 : cur) + (id.equals("prev") ? -1 : 1), pieces.size());
                return "§ePiece " + (cur + 1) + "/" + pieces.size() + " " + Rails.xz(pieces.get(cur)) + ": " + pieceLine(cur);
            }
            case "mark" -> {
                if (cur < 0) return "§7SURVEY and select a piece first";
                int s = stage.get(cur);
                if (s > 0 && s < 6) return "§cWork has started on it - finish it";
                stage.set(cur, s < 0 || s >= 6 ? next(0, scope()) : -1);
                return stage.get(cur) < 0 ? "§7Piece " + (cur + 1) + " unmarked" : "§ePiece " + (cur + 1) + " marked for renewal";
            }
            case "auto" -> {
                if (auto) return "§7AUTO already running";
                if (running >= 0) return "§7Busy";
                int f = cur >= 0 && stage.get(cur) >= 0 && stage.get(cur) < 6 ? cur : firstOpen();
                if (f < 0) return "§7Nothing marked for renewal";
                cur = f; fault = ""; AlarmManager.get(world).clear(akey());
                String w = begin(stage.get(cur));
                if (w != null) return "§c" + w;
                auto = true;
                event("AUTO started (" + SCOPE[scope()] + ") by " + who(who));
                return "§aAUTO: renewing every marked piece";
            }
            case "hold" -> { boolean was = auto || running >= 0; auto = false; if (running >= 0) { note("HOLD - " + STAGE[running] + " stopped part-way"); running = -1; } return was ? "§eHeld" : "§7Nothing running"; }
            case "reset" -> { fault = ""; AlarmManager.get(world).clear(akey()); return "§7Fault reset"; }
            default -> { return null; }
        }
    }

    @Override
    protected String mechanical(String id, EntityPlayer who) {
        if (id.equals("m_estop")) {
            ctl.set(id, ctl.get(id) == 1 ? 0 : 1);
            if (ctl.get(id) == 1) { auto = false; if (running >= 0) event("E-STOP during " + STAGE[running]); running = -1; }
            return ctl.get(id) == 1 ? "§cE-STOP - gantry, chain and threaders stopped, engine down" : "§aE-stop released";
        }
        if (id.equals("m_gantry") && running >= 0) return "§cNot while " + STAGE[running] + " is running";
        if ((id.equals("s_scope") || id.equals("s_range")) && (running >= 0 || auto)) return "§cNot while working";
        return null;
    }

    String pieceLine(int i) {
        Seg s = TrackData.get(world).peek(pieces.get(i));
        int st = stage.get(i);
        String what = st < 0 ? "not marked" : st >= 6 ? "RENEWED" : "next " + STAGE[st];
        return s == null ? what : String.format(Locale.ROOT, "rail %.1f mm, surface %.0f %%, sleepers %.0f %%, gauge +%.0f - %s", s.get(Metric.RAIL), s.get(Metric.SURFACE), s.get(Metric.SLEEPERS), s.get(Metric.GAUGE), what);
    }

    @Override
    protected void work() {
        if (age % 20 == 0) {
            diesel.tick(term, ctl.get("k_batt") == 1, ctl.get("k_engine") == 1, ctl.get("m_estop") == 1, running >= 0);
            if ((running >= 0 || auto) && !diesel.running) fail("ENGINE STOPPED: " + diesel.why);
            if (running >= 0 && cur >= 0) { String t = Trk7.stockNear(world, pieces.get(cur), lengthOf(pieces.get(cur)) + 8, false); if (t != null) fail("TRAIN ENTERED THE WORKSITE: " + t); }
        }
        if (running >= 0) {
            if (++progress >= need) finish();
            else if (progress % 15 == 0) world.playSound(null, pos, running == 1 || running == 4 ? SoundEvents.BLOCK_PISTON_EXTEND : SoundEvents.BLOCK_METAL_HIT, SoundCategory.BLOCKS, 0.6f, 0.7f);
        }
        if (age % 10 == 0) show();
    }

    void show() {
        int at = cur >= 0 && cur < stage.size() ? stage.get(cur) : -1;
        put("pwr", powered()); put("eng", diesel.running); put("batl", diesel.battery < 25); put("fuell", diesel.fuelPct() < 10);
        put("auto", auto); put("fault", !fault.isEmpty()); put("gant", gantryDown());
        put("train", age % 40 == 0 && cur >= 0 ? Trk7.stockNear(world, pieces.get(cur), lengthOf(pieces.get(cur)) + 8, false) != null : ctl.get("train") == 1);
        int[] b = cur >= 0 ? bill(lengthOf(pieces.get(cur)), doRail(), doTies()) : new int[3];
        put("railsl", B6.count(store(0), RAIL) < b[0]); put("tiesl", B6.count(store(1), TIE) < b[1]); put("clipsl", B6.count(store(2), CLIP) < b[2]); put("scrapf", B6.free(store(3)) == 0);
        for (int i = 0; i < 6; i++) {
            boolean ap = applies(i, scope());
            put("l" + i, at >= 0 && ap && (running == i ? (age / 10) % 2 == 0 : at > i));     // lit = done on this piece, flashing = running
            put("n" + i, at >= 0 && ap && running < 0 && at == i);                              // the next stage
        }
        put("fuelg", diesel.fuelPct()); put("batg", Math.round(diesel.battery)); put("rpmg", Math.round(diesel.rpm * 100 / 2200));
        put("stgg", running >= 0 ? progress * 100 / Math.max(1, need) : 0);
        put("siteg", pieces.isEmpty() ? 0 : done() * 100 / Math.max(1, marked()));
        text("rails", String.valueOf(B6.count(store(0), RAIL))); text("ties", String.valueOf(B6.count(store(1), TIE))); text("clips", String.valueOf(B6.count(store(2), CLIP)));
        text("piece", cur < 0 ? "--" : (cur + 1) + "/" + pieces.size()); text("renm", String.valueOf(renewedM));
        String[] l = new String[4];
        switch (Math.floorMod(ctl.get("page"), 4)) {
            case 0 -> {
                l[0] = running >= 0 ? STAGE[running] + " " + progress * 100 / Math.max(1, need) + "%" : auto ? "AUTO" : fault.isEmpty() ? "READY" : "FAULT";
                l[1] = cut((fault.isEmpty() ? diesel.why : fault).toUpperCase(Locale.ROOT), 30);
                l[2] = "SCOPE " + SCOPE[scope()];
                l[3] = String.format(Locale.ROOT, "RENEWED %d/%d %dM", done(), marked(), renewedM);
            }
            case 1 -> {
                if (cur < 0) { l[0] = "NO PIECE"; l[1] = "PRESS SURVEY"; l[2] = ""; l[3] = ""; break; }
                Seg s = TrackData.get(world).peek(pieces.get(cur));
                l[0] = String.format(Locale.ROOT, "PIECE %d %s %dM", cur + 1, Rails.xz(pieces.get(cur)), lengthOf(pieces.get(cur)));
                l[1] = s == null ? "" : String.format(Locale.ROOT, "RAIL %sMM SURF %d%%", B6.f1(s.get(Metric.RAIL)), Math.round(s.get(Metric.SURFACE)));
                l[2] = s == null ? "" : String.format(Locale.ROOT, "SLPR %d%% GAUGE +%d", Math.round(s.get(Metric.SLEEPERS)), Math.round(s.get(Metric.GAUGE)));
                l[3] = at < 0 ? "NOT MARKED" : at >= 6 ? "RENEWED" : "NEXT " + STAGE[at];
            }
            case 2 -> {
                l[0] = String.format(Locale.ROOT, "NEED R%d S%d C%d", b[0], b[1], b[2]);
                l[1] = String.format(Locale.ROOT, "HAVE R%d S%d C%d", B6.count(store(0), RAIL), B6.count(store(1), TIE), B6.count(store(2), CLIP));
                l[2] = String.format(Locale.ROOT, "SCRAP %d INGOTS", B6.count(store(3), x -> !x.isEmpty()));
                l[3] = log.isEmpty() ? "" : cut(log.peekFirst().toUpperCase(Locale.ROOT), 30);
            }
            default -> {
                l[0] = String.format(Locale.ROOT, "DIESEL %d L", diesel.tank.getFluidAmount());
                l[1] = String.format(Locale.ROOT, "ENG %d RPM OIL %s BAR", Math.round(diesel.rpm), B6.f1(diesel.oilBar));
                l[2] = String.format(Locale.ROOT, "BATT %d%% COOL %dC", Math.round(diesel.battery), Math.round(diesel.coolC));
                l[3] = gantryDown() ? "GANTRY DOWN" : "GANTRY UP";
            }
        }
        for (int i = 0; i < 4; i++) text("line" + (i + 1), l[i]);
    }

    int marked() { int n = 0; for (int s : stage) if (s >= 0) n++; return n; }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Rail Renewal Train " + pos.getX() + "," + pos.getZ(), !powered() ? "§cNO 12 V" : !diesel.running ? "§eENGINE OFF" : running >= 0 ? "§6" + STAGE[running] : auto ? "§6AUTO" : "§aREADY", page, "WORKSITE", "PIECE", "STORES", "LOG");
        switch (page) {
            case 1 -> {
                if (cur < 0) { s.line("§8SURVEY first"); break; }
                s.line("§fPiece " + (cur + 1) + " at " + Rails.xz(pieces.get(cur)) + " §7(" + lengthOf(pieces.get(cur)) + " m): " + pieceLine(cur));
                int at = stage.get(cur);
                for (int i = 0; i < 6; i++) {
                    boolean ap = applies(i, scope());
                    s.line((ap ? at > i || at >= 6 ? "§a✔ " : running == i ? "§e▶ " : "§7· " : "§8- ") + STAGE[i] + (ap ? "" : " (not in " + SCOPE[scope()] + ")"));
                    if (ap && at == i && running < 0) s.button(SID[i], STAGE[i], Scr.BLUE);
                }
                s.button("prev", "< PIECE", Scr.GREY).button("nextp", "PIECE >", Scr.GREY).button("mark", "MARK", Scr.AMBER);
            }
            case 2 -> {
                int[] b = cur >= 0 ? bill(lengthOf(pieces.get(cur)), doRail(), doTies()) : new int[3];
                s.bar("NEW RAIL", B6.count(store(0), RAIL), 27 * 64, 0x909090, B6.count(store(0), RAIL) + " irRail (piece needs " + b[0] + ")");
                s.bar("SLEEPERS", B6.count(store(1), TIE), 27 * 64, 0x8a6a40, B6.count(store(1), TIE) + " irTie (piece needs " + b[1] + ")");
                s.bar("CLIPS", B6.count(store(2), CLIP), 9 * 64, 0x506080, B6.count(store(2), CLIP) + " clips (piece needs " + b[2] + ")");
                s.bar("SCRAP", 27 - B6.free(store(3)), 27, 0xA05030, scrap + " ingots of old rail recovered");
                s.line("§7Rates: §f" + Trk7Config.railsPerM + " rail / m, " + Trk7Config.tiesPerM + " sleepers / m§7 (config irextras_trk7)");
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                s.bar("WORKSITE", done(), Math.max(1, marked()), 0x30A050, done() + " of " + marked() + " marked pieces renewed, " + renewedM + " m");
                if (running >= 0) s.bar(STAGE[running], progress, Math.max(1, need), 0xC08010, progress * 100 / Math.max(1, need) + " %");
                for (int i = 0; i < pieces.size() && i < 10; i++)
                    s.line((i == cur ? "§e> " : "§7  ") + (i + 1) + " " + Rails.xz(pieces.get(i)) + " §f" + pieceLine(i));
                s.button("survey", "SURVEY", Scr.BLUE).button("auto", "AUTO", Scr.GREEN).button("hold", "HOLD", Scr.RED).button("reset", "RESET", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return com.dogpound.railmap.controls.IControlled.operate(this, a, p); }

    @Override public boolean hasCapability(Capability<?> c, EnumFacing f) { return c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @SuppressWarnings("unchecked")
    @Override public <T> T getCapability(Capability<T> c, EnumFacing f) {
        if (c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return (T) diesel.tank;
        return super.getCapability(c, f);
    }

    @Override
    protected void saveExtra(NBTTagCompound t) {
        diesel.write(t);
        net.minecraft.nbt.NBTTagList ps = new net.minecraft.nbt.NBTTagList();
        for (BlockPos p : pieces) ps.appendTag(new net.minecraft.nbt.NBTTagLong(p.toLong()));
        t.setTag("pieces", ps);
        int[] st = new int[stage.size()]; for (int i = 0; i < st.length; i++) st[i] = stage.get(i);
        t.setIntArray("stage", st);
        t.setInteger("cur", cur); t.setInteger("run", running); t.setInteger("prog", progress); t.setInteger("need", need);
        t.setInteger("renM", renewedM); t.setInteger("scrap", scrap); t.setBoolean("auto", auto);
        t.setString("fault", fault); t.setString("log", String.join("\n", log));
    }

    @Override
    protected void loadExtra(NBTTagCompound t) {
        diesel.read(t);
        pieces.clear(); stage.clear();
        net.minecraft.nbt.NBTTagList ps = t.getTagList("pieces", net.minecraftforge.common.util.Constants.NBT.TAG_LONG);
        for (int i = 0; i < ps.tagCount(); i++) pieces.add(BlockPos.fromLong(((net.minecraft.nbt.NBTTagLong) ps.get(i)).getLong()));
        int[] st = t.getIntArray("stage");
        for (int i = 0; i < pieces.size(); i++) stage.add(i < st.length ? st[i] : -1);
        cur = t.hasKey("cur") ? t.getInteger("cur") : -1; running = t.hasKey("run") ? t.getInteger("run") : -1; progress = t.getInteger("prog"); need = t.getInteger("need");
        if (cur >= pieces.size()) cur = -1;
        if (running >= 6 || cur < 0) running = -1;
        renewedM = t.getInteger("renM"); scrap = t.getInteger("scrap"); auto = t.getBoolean("auto");
        fault = t.getString("fault");
        log.clear(); for (String s : t.getString("log").split("\n")) if (!s.isEmpty()) log.addLast(s);
    }
}
