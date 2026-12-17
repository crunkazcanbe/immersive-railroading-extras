package com.dogpound.railmap.trk7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.track.TileStructureBoard;
import com.dogpound.railmap.track.TrackHooks;
import net.minecraft.block.state.IBlockState;
import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Bridge Inspection Winch Controller (batch 7 K #45): an under-bridge inspection unit (a MOOG-style platform on a
 * slewing boom and a winch) parked on a bridge or viaduct, worked from its control desk. It finds the structure from
 * the nearest Structure Asset Board (track.TileStructureBoard - a bridge, viaduct or culvert whose ends are set) and
 * works along that real span:
 * <ul>
 *   <li>OUTRIGGERS down, BOOM key on, SLEW the boom over the parapet, then the joysticks: WINCH lowers / raises the
 *       platform, REACH runs it in under the deck, TRAVERSE drives the unit along the span. Every move is checked
 *       against the real blocks - the platform stops short of anything solid and will not go into water; the screen
 *       shows the under-deck clearance and what is above and below it;</li>
 *   <li>the CAMERA (pan / tilt / zoom joystick and selector, floodlight) looks for defects. They come from the
 *       structure's real condition (worse condition = more and wider cracks, spalling, corrosion, bearing and scour
 *       defects, placed along the span and at their depth); a defect is only seen with the platform near it, at its
 *       depth, the camera turned toward it and lit;</li>
 *   <li>RECORD measures the defect in view (crack width with the crack gauge) and files it; COMPLETE sends the
 *       inspection report to the structure asset board - its defects list, and the structure's examination when
 *       enough of the span was seen from under the deck (Trk7Config.inspectCoverPct); severe defects raise the
 *       board's work order.</li>
 * </ul>
 * 12 V control and a 240 / 480 V supply for the winch and slew motors. High wind (a thunderstorm) stops the work.
 */
public class TileBridgeWinch extends P7Tile {
    static final String[] ZOOM = {"1X", "2X", "4X", "8X"};
    static final String[] ZONES = {"SOFFIT", "BEARING", "PIER", "SCOUR"};
    static final String[] DTYPE = {"CRACK", "SPALLING", "CORROSION", "WASHOUT"};
    static final double SLEW_S = 6, MOTOR_W = 7500;

    long board;
    boolean slewed;
    double reach, depth, trav;
    int pan, tilt;               // degrees
    final BitSet seen = new BitSet();
    final Set<String> recorded = new LinkedHashSet<>();
    final List<String> found = new ArrayList<>();
    String lastView = "", contact = "";
    int moving;                  // seconds the motors run (load)

    public TileBridgeWinch() { super(new Supply(Elec.Level.AC240, Elec.Level.AC480)); }

    @Override public String wiredName() { return "Bridge inspection unit " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() {
        TileStructureBoard b = board();
        return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : (b == null ? "no structure" : b.kindName() + " " + b.id()) + String.format(Locale.ROOT, " · %s · depth %.0f m reach %.0f m at %.0f m · %d defects filed, %d %% seen", slewed ? "DEPLOYED" : "STOWED", depth, reach, trav, recorded.size(), cover());
    }
    @Override public int wiredLamp() { return !live() ? 3 : !contact.isEmpty() ? 2 : 1; }

    boolean boomKey() { return ctl.get("k_boom") == 1; }
    boolean outriggers() { return ctl.get("m_outr") == 1; }
    boolean lit() { return ctl.get("m_light") == 1; }
    int zoom() { return Math.floorMod(ctl.get("s_zoom"), 4); }
    int side() { return Math.floorMod(ctl.get("s_side"), 2) == 0 ? 1 : -1; }

    // ---- the structure ----------------------------------------------------------------------------------------------
    TileStructureBoard board() {
        if (board != 0) {
            BlockPos b = BlockPos.fromLong(board);
            if (world.isBlockLoaded(b) && world.getTileEntity(b) instanceof TileStructureBoard s && s.spanLinked()) return s;
        }
        return null;
    }

    /** the nearest bridge-type structure board with its ends set, within 64 blocks (skipping the current one when cycling) */
    TileStructureBoard find(boolean next) {
        List<TileStructureBoard> l = new ArrayList<>();
        for (TileStructureBoard s : TrackHooks.live(world, TileStructureBoard.class)) {
            if (!s.spanLinked() || s.getPos().distanceSq(pos) > 64 * 64) continue;
            String k = s.kindName();
            if (k.equals("BRIDGE") || k.equals("VIADUCT") || k.equals("CULVERT")) l.add(s);
        }
        l.sort(Comparator.comparingDouble(s -> s.getPos().distanceSq(pos)));
        if (l.isEmpty()) return null;
        if (!next) return l.get(0);
        for (int i = 0; i < l.size(); i++) if (l.get(i).getPos().toLong() == board) return l.get((i + 1) % l.size());
        return l.get(0);
    }

    double span() {
        TileStructureBoard b = board();
        if (b == null) return 0;
        return Math.max(1, Math.sqrt(b.endA().distanceSq(b.endB())));
    }

    /** the platform's block: along the span at trav, out past the parapet then back in under the deck by reach, down by depth */
    BlockPos platform() { return platformAt(trav, reach, depth); }

    BlockPos platformAt(double t, double r, double d) {
        TileStructureBoard b = board();
        if (b == null) return pos;
        BlockPos a = b.endA(), e = b.endB();
        double L = span();
        double ux = (e.getX() - a.getX()) / L, uz = (e.getZ() - a.getZ()) / L;
        double px = -uz * side(), pz = ux * side();                 // the side the boom is slewed to
        double off = 4 - r;                                          // reach 0 = hanging 4 m out from the centreline, 4 = under the centre
        double x = a.getX() + 0.5 + ux * t + px * off, z = a.getZ() + 0.5 + uz * t + pz * off;
        return new BlockPos(Math.floor(x), a.getY() + (e.getY() - a.getY()) * t / L - d, Math.floor(z));
    }

    /** what the platform would hit there ("" = clear) */
    String obstruction(BlockPos p) {
        for (BlockPos q : depth >= 3 ? new BlockPos[]{p, p.up()} : new BlockPos[]{p}) {   // the basket rail above it, once it is below the parapet
            if (!world.isBlockLoaded(q)) return "unloaded ground";
            IBlockState s = world.getBlockState(q);
            if (s.getMaterial().isLiquid()) return "WATER";
            if (s.getMaterial().blocksMovement()) return s.getBlock().getLocalizedName().toUpperCase(Locale.ROOT);
        }
        return "";
    }

    int deckY() { TileStructureBoard b = board(); return b == null ? pos.getY() : b.endA().getY(); }

    /** is the platform under the deck (something solid between it and the deck level above it)? */
    boolean underDeck(BlockPos p) {
        for (int y = p.getY() + 2; y <= deckY(); y++) if (world.getBlockState(new BlockPos(p.getX(), y, p.getZ())).getMaterial().blocksMovement()) return true;
        return false;
    }

    /** metres below the platform to the ground or water */
    int groundBelow(BlockPos p) {
        for (int k = 0; k < 64; k++) {
            IBlockState s = world.getBlockState(p.down(k + 1));
            if (s.getMaterial().blocksMovement() || s.getMaterial().isLiquid()) return k;
        }
        return 64;
    }

    int cover() { double L = span(); return L <= 0 ? 0 : (int) Math.min(100, Math.round(seen.cardinality() * 100.0 / Math.ceil(L + 1))); }

    // ---- defects (from the structure's real condition; static for the self-test) ------------------------------------
    static final class Defect {
        final String id; final int zone, type, sev; final double t, d, widthMm;
        Defect(String id, int zone, int type, int sev, double t, double d, double w) { this.id = id; this.zone = zone; this.type = type; this.sev = sev; this.t = t; this.d = d; this.widthMm = w; }
        String text(double span) {
            return String.format(Locale.ROOT, "%s %s at %.0f m, %s%s (sev %d)", ZONES[zone], DTYPE[type], t * span, type == 0 ? String.format(Locale.ROOT, "%.1f mm wide", widthMm) : type == 3 ? String.format(Locale.ROOT, "%.0f mm deep", widthMm * 40) : String.format(Locale.ROOT, "%.0f mm section loss", widthMm * 3), "", sev);
        }
    }

    /**
     * The defects in a structure: more and worse as its condition falls. Deterministic from the board position and a
     * condition band, so the same structure in the same state shows the same defects.
     * @param mat 0 steel, 1 concrete, 2 masonry; @param ground metres from deck to ground (pier depth)
     */
    static List<Defect> defects(long seed, float cond, int mat, int ground) {
        List<Defect> out = new ArrayList<>();
        int band = (int) Math.floor((100 - Math.max(0, Math.min(100, cond))) / 12.5);   // 0..8
        int n = 1 + band;
        Random r = new Random(seed * 31 + band);
        for (int i = 0; i < n; i++) {
            int zone = r.nextInt(ground >= 4 ? 4 : 2);
            int type = zone == 3 ? 3 : mat == 0 ? (r.nextInt(3) == 0 ? 0 : 2) : r.nextInt(2);
            double t = zone == 1 ? (r.nextBoolean() ? 0.03 : 0.97) : 0.05 + r.nextDouble() * 0.9;
            double d = zone <= 1 ? 1.5 : zone == 2 ? 3 + r.nextDouble() * Math.max(1, ground - 4) : ground - 0.5;
            int sev = Math.min(3, 1 + (band + r.nextInt(3)) / 3);
            double w = 0.1 + sev * 0.3 + r.nextDouble() * 0.4;
            out.add(new Defect(seed + ":" + i + ":" + zone + type, zone, type, sev, t, d, w));
        }
        return out;
    }

    /** can the camera see this defect from here? (static for the self-test) */
    static boolean sees(Defect d, double span, double trav, double depth, boolean under, int pan, int tilt, int zoom, boolean light) {
        double view = 2 + zoom * 1.5;
        double along = d.t * span - trav;
        if (Math.abs(along) > view) return false;
        if (Math.abs(depth - d.d) > 1.5 + zoom * 0.5) return false;
        if (d.zone <= 1 && !under) return false;                      // the soffit and bearings are only seen from under the deck
        if (!light && d.zone != 3) return false;                       // it is dark under a bridge
        if (Math.abs(along) > 1.5 && Math.signum(along) != Math.signum(pan)) return false;   // turned the wrong way along the span
        if (Math.abs(along) > 1.5 && Math.abs(pan) < 20) return false;
        if (d.zone <= 1 && tilt < 20) return false;                     // look UP at the soffit / bearings
        if (d.zone == 3 && tilt > -20) return false;                    // look DOWN at scour
        if (d.zone == 2 && Math.abs(tilt) > 40) return false;
        return true;
    }

    List<Defect> defects() {
        TileStructureBoard b = board();
        if (b == null) return Collections.emptyList();
        int mat = b.matName().equals("STEEL") ? 0 : b.matName().equals("CONCRETE") ? 1 : 2;
        BlockPos mid = platformAt(span() / 2, 4, 0);
        int g = Math.min(30, groundBelow(new BlockPos(mid.getX(), deckY() - 1, mid.getZ())) + 1);
        return defects(b.getPos().toLong(), b.condition(), mat, g);
    }

    List<Defect> inView() {
        List<Defect> out = new ArrayList<>();
        if (!slewed || !live()) return out;
        boolean under = underDeck(platform());
        for (Defect d : defects()) if (sees(d, span(), trav, depth, under, pan, tilt, zoom(), lit())) out.add(d);
        return out;
    }

    // ---- controls ---------------------------------------------------------------------------------------------------
    String move(String what, double dTrav, double dReach, double dDepth) {
        String l = lockedOut(null); if (l != null) return l;
        if (board() == null) return "§cNo structure - stand the unit on a bridge with a Structure Asset Board (ends set) and press FIND";
        if (!boomKey()) return "§eBOOM ENABLE key OFF";
        if (!outriggers()) return "§cOutriggers not down - the unit would tip";
        if (!slewed && (dReach != 0 || dDepth != 0)) return "§cSlew the boom over the parapet first";
        if (world.isThundering()) return "§cWIND TOO HIGH - thunderstorm, stow the platform";
        double t = Math.max(0, Math.min(span(), trav + dTrav)), r = Math.max(0, Math.min(6, reach + dReach)), d = Math.max(0, Math.min(40, depth + dDepth));
        if (dReach > 0 && depth < 2) return "§cLower the platform below the deck before reaching in";
        if (dDepth < 0 && depth <= 2 && reach > 0) return "§cRun the reach back out before raising past the deck";
        BlockPos p = platformAt(t, r, d);
        String ob = slewed ? obstruction(p) : "";
        if (!ob.isEmpty()) {
            contact = ob;
            standing("contact", true, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "BRIDGE INSPECTION PLATFORM " + at() + ": " + what + " stopped short of " + ob);
            PackSounds.play(world, pos, "ui.beep_error", 0.8f, 1f);
            return "§c" + what + " STOPPED - the platform would " + (ob.equals("WATER") ? "go into the WATER" : "strike " + ob);
        }
        contact = "";
        trav = t; reach = r; depth = d; moving = 2;
        PackSounds.play(world, pos, "grid.motor_run", 0.5f, dDepth != 0 ? 0.8f : 1.1f);
        return String.format(Locale.ROOT, "§e%s - platform %.0f m down, %.0f m in, %.0f m along", what, depth, reach, trav);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        boolean back = p != null && p.isSneaking();
        switch (id) {
            case "test": return lampTest();
            case "screen": if (p != null) PacketOps6.open(p, this, 0); return "";
            case "find": {
                String l = lockedOut(p); if (l != null) return l;
                if (slewed) return "§cStow the platform before changing structure";
                TileStructureBoard s = find(board != 0);
                if (s == null) return "§cNo bridge / viaduct / culvert Structure Asset Board with its ends set within 64 blocks";
                if (s.getPos().toLong() != board) { board = s.getPos().toLong(); seen.clear(); recorded.clear(); found.clear(); trav = 0; }
                event("STRUCTURE " + s.kindName() + " " + s.id() + " (" + s.matName() + ", " + Math.round(span()) + " m) selected");
                return "§a" + s.kindName() + " " + s.id() + " - span " + Math.round(span()) + " m";
            }
            case "slew": {
                String l = lockedOut(p); if (l != null) return l;
                if (board() == null) return "§cFIND the structure first";
                if (!boomKey()) return "§eBOOM ENABLE key OFF";
                if (!outriggers()) return "§cOutriggers not down - the unit would tip";
                if (slewed) {
                    if (depth > 0 || reach > 0) return "§cWinch the platform up and run the reach out before slewing back";
                    slewed = false; event("BOOM STOWED"); PackSounds.play(world, pos, "grid.motor_stop", 0.8f, 0.9f); return "§7Boom slewed back and stowed";
                }
                if (world.isThundering()) return "§cWIND TOO HIGH";
                String ob = obstruction(platformAt(trav, 0, 1));
                if (!ob.isEmpty()) return "§cThe boom can't swing out here - " + ob + " in the way";
                slewed = true; moving = (int) SLEW_S;
                event("BOOM SLEWED OUT over the parapet (" + (side() > 0 ? "right" : "left") + " side) at " + Math.round(trav) + " m");
                PackSounds.play(world, pos, "grid.motor_start", 0.8f, 0.9f);
                return "§aBoom slewed out over the parapet";
            }
            case "joyw": return move(back ? "RAISE" : "LOWER", 0, 0, back ? -1 : 1);
            case "joyr": return move(back ? "REACH OUT" : "REACH IN", 0, back ? -1 : 1, 0);
            case "joyt": return move(back ? "TRAVERSE BACK" : "TRAVERSE FWD", back ? -2 : 2, 0, 0);
            case "joyc": {
                if (!live()) return lockedOut(p);
                if (back) tilt = Math.max(-80, tilt + (tilt <= -80 ? 0 : -20)); else tilt = Math.min(80, tilt + 20);
                return "§eCamera tilt " + tilt + "°" + (tilt > 0 ? " (up)" : tilt < 0 ? " (down)" : "");
            }
            case "pan_l": case "pan_r": if (!live()) return lockedOut(p); pan = Math.max(-90, Math.min(90, pan + (id.equals("pan_l") ? -30 : 30))); return "§eCamera pan " + pan + "°";
            case "home": pan = 0; tilt = 0; return "§7Camera home";
            case "record": {
                String l = lockedOut(p); if (l != null) return l;
                if (!slewed) return "§cDeploy the platform first";
                List<Defect> v = inView();
                Defect best = null;
                for (Defect d : v) if (!recorded.contains(d.id)) { best = d; break; }
                if (best == null) return v.isEmpty() ? "§7Nothing in view - move closer, turn the camera, light it" : "§7Everything in view is already recorded";
                recorded.add(best.id);
                String txt = best.text(span());
                found.add(0, txt);
                event("DEFECT RECORDED: " + txt);
                PackSounds.play(world, pos, "ui.beep_ok", 0.8f, 1f);
                if (best.sev >= 3) trip("sev", AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "SEVERE DEFECT on " + board().kindName() + " " + board().id() + ": " + txt);
                return "§a" + txt;
            }
            case "complete": {
                String l = lockedOut(p); if (l != null) return l;
                TileStructureBoard b = board();
                if (b == null) return "§cNo structure";
                if (slewed) return "§cStow the platform first";
                boolean complete = cover() >= Trk7Config.inspectCoverPct;
                boolean severe = false;
                for (Defect d : defects()) if (recorded.contains(d.id) && d.sev >= 3) severe = true;
                b.inspectionReport(wiredName(), new ArrayList<>(found), complete, severe);
                event("INSPECTION REPORT to " + b.kindName() + " " + b.id() + ": " + found.size() + " defects, " + cover() + " % of the span seen - " + (complete ? "EXAMINATION CREDITED" : "PARTIAL"));
                int missed = 0; for (Defect d : defects()) if (!recorded.contains(d.id)) missed++;
                return (complete ? "§aInspection complete: " : "§eOnly " + cover() + " % of the span seen (" + Trk7Config.inspectCoverPct + " % needed) - partial: ") + found.size() + " defects filed" + (missed > 0 ? " §7(" + missed + " not yet found)" : "");
            }
            case "newinsp": if (slewed) return "§cStow first"; seen.clear(); recorded.clear(); found.clear(); event("NEW INSPECTION started"); return "§7New inspection - coverage and findings cleared";
            default: return null;
        }
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 3) return;
        double share = mainsTick(moving > 0 ? MOTOR_W : 400 + (lit() ? 1000 : 0));
        if (moving > 0) moving--;
        if (slewed && world.isThundering()) standing("wind", true, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "BRIDGE INSPECTION UNIT " + at() + ": HIGH WIND with the platform deployed - stow it");
        else standing("wind", false, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "");
        if (!contact.isEmpty() && age % 400 == 3) { contact = ""; standing("contact", false, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, ""); }
        BlockPos pl = platform();
        boolean under = slewed && board() != null && underDeck(pl);
        if (under && live()) seen.set((int) Math.round(trav));
        List<Defect> view = inView();
        lastView = view.isEmpty() ? "" : view.get(0).text(span());
        boolean on = powered();
        put("pwr", on); put("sup", on && mains.ok); put("str", on && board() != null); put("outr", on && outriggers()); put("slew", on && slewed);
        put("under", on && under); put("lamp", on && lit()); put("def", on && !view.isEmpty() && !recorded.contains(view.get(0).id)); put("cont", on && !contact.isEmpty());
        put("wind", on && world.isThundering()); put("mov", on && moving > 0 && share > 0.5); put("done", on && cover() >= Trk7Config.inspectCoverPct);
        put("depg", (int) Math.round(depth)); put("reag", (int) Math.round(reach * 10)); put("covg", cover()); put("pang", pan + 90); put("tilg", tilt + 90);
        put("joywv", depth > 0 ? 1 : 0); put("joyrv", reach > 0 ? 1 : 0);
        text("d_depth", String.format(Locale.ROOT, "%.0f", depth)); text("d_reach", String.format(Locale.ROOT, "%.1f", reach)); text("d_trav", String.format(Locale.ROOT, "%.0f", trav));
        text("d_span", String.format(Locale.ROOT, "%.0f", span())); text("d_cov", cover() + "%"); text("d_def", String.valueOf(recorded.size()));
        text("d_clear", slewed ? String.valueOf(groundBelow(pl)) : "--");
        TileStructureBoard b = board();
        text("line1", b == null ? "NO STRUCTURE - PRESS FIND" : (b.kindName() + " " + b.id() + " " + b.matName()));
        text("line2", !slewed ? "STOWED" : under ? "UNDER DECK" : "OUTSIDE PARAPET");
        text("line3", lastView.isEmpty() ? (slewed ? (lit() ? "NO DEFECT IN VIEW" : "DARK - LIGHT ON") : "") : lastView.toUpperCase(Locale.ROOT));
        text("line4", String.format(Locale.ROOT, "PAN %d TILT %d ZOOM %s", pan, tilt, ZOOM[zoom()]));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        TileStructureBoard b = board();
        Scr s = new Scr("Bridge Inspection Unit " + at(), !powered() ? "§cNO 12 V" : !mains.ok ? "§cNO SUPPLY" : slewed ? "§6DEPLOYED" : "§aSTOWED", page, "PLATFORM", "CAMERA", "FINDINGS", "LOG");
        BlockPos pl = platform();
        switch (page) {
            case 1 -> {
                if (!slewed) { s.line("§8Platform stowed - camera has no view"); break; }
                s.line(String.format(Locale.ROOT, "§7Camera: pan §f%d°§7 tilt §f%d°§7 zoom §f%s§7 floodlight §f%s", pan, tilt, ZOOM[zoom()], lit() ? "ON" : "OFF"));
                IBlockState above = null; int k;
                for (k = 1; k < 12; k++) { IBlockState st = world.getBlockState(pl.up(k)); if (st.getMaterial().blocksMovement()) { above = st; break; } }
                s.line("§7Above: §f" + (above == null ? "open sky" : above.getBlock().getLocalizedName() + " at " + k + " m (soffit)"));
                IBlockState below = world.getBlockState(pl.down(groundBelow(pl) + 1));
                s.line("§7Below: §f" + (below.getMaterial() == Material.WATER ? "water" : below.getBlock().getLocalizedName()) + " at " + (groundBelow(pl) + 1) + " m");
                for (int dx = -1; dx <= 1; dx++) {
                    StringBuilder row = new StringBuilder("§8");
                    for (int dz = -1; dz <= 1; dz++) { IBlockState st = world.getBlockState(pl.add(dx * 2, 0, dz * 2)); row.append(String.format(Locale.ROOT, "%-14s", st.getMaterial() == Material.AIR ? "·" : st.getBlock().getLocalizedName())); }
                    s.line(row.toString());
                }
                List<Defect> v = inView();
                if (v.isEmpty()) s.line(lit() ? "§7No defect in view" : "§7Too dark - floodlight ON");
                for (Defect d : v) s.line((recorded.contains(d.id) ? "§a✔ " : d.sev >= 3 ? "§c● " : "§e● ") + d.text(span()));
                s.button("pan_l", "PAN <", Scr.GREY).button("pan_r", "PAN >", Scr.GREY).button("joyc", "TILT UP", Scr.GREY).button("home", "HOME", Scr.GREY).button("record", "RECORD", Scr.GREEN);
            }
            case 2 -> {
                s.bar("COVERAGE", cover(), 100, cover() >= Trk7Config.inspectCoverPct ? 0x30A050 : 0xC09020, cover() + " % of the span seen from under the deck (" + Trk7Config.inspectCoverPct + " % for an examination)");
                if (b != null) {
                    s.line("§7Structure: §f" + b.kindName() + " " + b.id() + " " + b.matName() + String.format(Locale.ROOT, ", span %.0f m, condition on file %d %%", span(), Math.round(b.condition())));
                    for (String d : b.defects()) s.line("§8on file: §7" + d);
                }
                for (String f : found) s.line("§f" + f);
                if (found.isEmpty()) s.line("§8No defects recorded yet");
                s.button("complete", "COMPLETE", Scr.BLUE).button("newinsp", "NEW INSPECTION", Scr.GREY);
            }
            case 3 -> logPage(s);
            default -> {
                s.line("§7Structure: §f" + (b == null ? "none - press FIND" : b.kindName() + " " + b.id() + String.format(Locale.ROOT, ", span %.0f m", span())));
                s.bar("DEPTH", depth, 40, 0x2050B0, String.format(Locale.ROOT, "%.0f m below the deck", depth));
                s.bar("REACH", reach, 6, 0x2050B0, String.format(Locale.ROOT, "%.1f m in under the deck", reach));
                s.bar("TRAVERSE", trav, Math.max(1, span()), 0x2050B0, String.format(Locale.ROOT, "%.0f of %.0f m", trav, span()));
                if (slewed) s.line("§7Platform at §f" + pl.getX() + "," + pl.getY() + "," + pl.getZ() + "§7 - " + (underDeck(pl) ? "§aunder the deck" : "§eoutside the parapet") + "§7, ground / water §f" + (groundBelow(pl) + 1) + " m§7 below");
                if (!contact.isEmpty()) s.line("§cLAST MOVE STOPPED: " + contact);
                s.line("§7Supply: §f" + mains.what + "  §7outriggers §f" + (outriggers() ? "DOWN" : "UP") + "  §7boom key §f" + (boomKey() ? "ON" : "OFF"));
                s.button("find", "FIND", Scr.BLUE).button("slew", slewed ? "STOW" : "SLEW OUT", Scr.AMBER).button("joyw", "LOWER", Scr.GREY).button("joyr", "REACH IN", Scr.GREY).button("joyt", "TRAVERSE", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override protected void store(NBTTagCompound t) {
        t.setLong("board", board); t.setBoolean("slewed", slewed); t.setDouble("reach", reach); t.setDouble("depth", depth); t.setDouble("trav", trav);
        t.setInteger("pan", pan); t.setInteger("tilt", tilt); t.setByteArray("seen", seen.toByteArray());
        t.setString("rec", String.join("\n", recorded)); t.setString("found", String.join("\n", found));
        t.setString("log", String.join("\n", log));
    }
    @Override protected void restore(NBTTagCompound t) {
        board = t.getLong("board"); slewed = t.getBoolean("slewed"); reach = t.getDouble("reach"); depth = t.getDouble("depth"); trav = t.getDouble("trav");
        pan = t.getInteger("pan"); tilt = t.getInteger("tilt"); seen.clear(); seen.or(BitSet.valueOf(t.getByteArray("seen")));
        recorded.clear(); for (String s : t.getString("rec").split("\n")) if (!s.isEmpty()) recorded.add(s);
        found.clear(); for (String s : t.getString("found").split("\n")) if (!s.isEmpty()) found.add(s);
        log.clear(); for (String s : t.getString("log").split("\n")) if (!s.isEmpty()) log.addLast(s);
    }
}
