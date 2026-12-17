package com.dogpound.railmap.sig7;

import com.dogpound.railmap.auto.Ars;
import com.dogpound.railmap.auto.Interlocking;
import com.dogpound.railmap.safety.SafetyData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * R1 CTC dispatcher desk: the train dispatcher's position over the interlocking within {@link Ars#REACH} blocks.
 * <ul>
 *   <li>ARS key ON (with 12 V + mains): automatic route setting runs for the ARS rules whose entrance is in reach (set
 *       on the Signal Box / Dispatcher Board map with the ARS button, or /irextras route ars add);</li>
 *   <li>pages: ROUTES (state of every route, overlap + flank counts), ARS (rules, last result), FLANK (signals held for
 *       flank protection / opposing locking, points called away), TRAINS (train describer: headcode, berth, speed,
 *       cab code), EVENTS;</li>
 *   <li>PREV / NEXT pick a route, CANCEL it (refused while a train approaches - the Route Release cabinet times those
 *       out), ALL SIG ON cancels every route in reach that no train has entered.</li>
 * </ul>
 * The live track diagram itself is the Signal Box / Dispatcher Board map (click entrance then exit to set a route).
 */
public class TileCtcDesk extends Sig7Tile {
    static final String[] PAGES = {"ROUTES", "ARS", "FLANK", "TRAINS", "EVENTS"};
    private int pick, setCount, refused;
    private final Map<Long, String> lastArs = new HashMap<>();

    public TileCtcDesk() { super(0); }

    @Override public String wiredName() { return "CTC desk " + Sig7.xz(pos); }

    boolean arsKey() { return ctl.get("k_ars") == 1; }

    List<Interlocking.Route> mine() {
        List<Interlocking.Route> o = new ArrayList<>();
        for (Interlocking.Route r : Interlocking.routes(world)) if (r.start.distanceSq(pos) <= (double) Ars.REACH * Ars.REACH) o.add(r);
        o.sort(Comparator.comparingLong(r -> r.start.toLong()));
        return o;
    }

    List<SafetyData.ArsRule> rules() {
        List<SafetyData.ArsRule> o = new ArrayList<>();
        for (SafetyData.ArsRule r : SafetyData.get(world).ars) if (BlockPos.fromLong(r.from).distanceSq(pos) <= (double) Ars.REACH * Ars.REACH) o.add(r);
        return o;
    }

    @Override
    public String gearState() {
        return !powered() ? "dark - no 12 V" : !on() ? "NO MAINS - ARS stopped" : (arsKey() ? "ARS ON" : "ARS OFF") + " · " + mine().size() + " routes · " + rules().size() + " ARS rules";
    }

    @Override public int wiredLamp() { return !powered() ? 3 : !on() || refused > 0 ? 2 : 1; }

    @Override
    protected void serverTick() {
        if (age % 20 == 5) mainsTick(40);
        if (age % 10 != 0) return;
        boolean pw = powered(), live = on() && arsKey() && SafetyData.get(world).arsOn;
        Ars.deskLive(world, pos, live);
        List<Interlocking.Route> l = mine();
        List<SafetyData.ArsRule> rl = rules();
        // ARS results into the event log (only when they change)
        refused = 0;
        for (SafetyData.ArsRule r : rl) {
            String was = lastArs.put(r.from, r.last);
            if (!r.last.isEmpty() && !r.last.equals(was)) { event("ARS " + Sig7.xz(r.from) + " " + r.last); if (r.last.startsWith("SET")) { setCount++; markDirty(); } }
            if (!r.last.isEmpty() && !r.last.startsWith("SET")) refused++;
        }
        int flankSigs = 0, flankPts = 0, ovl = 0;
        boolean trainIn = false;
        for (Interlocking.Route r : l) { flankSigs += r.flankSigs.size(); flankPts += r.flankSw.size(); ovl += r.overlapSw.size(); trainIn |= r.entered; }
        Interlocking.Route s = l.isEmpty() ? null : l.get(Math.floorMod(pick, l.size()));
        put("l_pwr", pw);
        put("l_mains", pw && on());
        put("l_ars", pw && live);
        put("l_set", pw && !l.isEmpty());
        put("l_train", pw && trainIn);
        put("l_flank", pw && flankSigs + flankPts > 0);
        put("l_conf", pw && refused > 0);
        text("ctr", String.format(Locale.ROOT, "%02d", l.size()));
        switch (page(PAGES.length)) {
            case 0 -> {
                String[] o = new String[6];
                o[0] = "ROUTES " + l.size() + "  OVL PTS " + ovl;
                for (int i = 0; i < 5; i++) {
                    if (i >= l.size()) { o[i + 1] = i == 0 ? "NO ROUTES SET" : ""; continue; }
                    Interlocking.Route r = l.get(i);
                    o[i + 1] = (r == s ? ">" : " ") + Sig7.xz(r.start) + ">" + Sig7.xz(r.end) + " " + (r.entered ? "TRAIN IN" : "SET")
                            + (r.ars.isEmpty() ? "" : " A:" + r.ars) + (r.flankSigs.isEmpty() && r.flankSw.isEmpty() ? "" : " F" + (r.flankSigs.size() + r.flankSw.size()));
                }
                screen(o);
            }
            case 1 -> {
                String[] o = new String[6];
                o[0] = "ARS " + (live ? "ON" : "OFF") + "  RULES " + rl.size() + "  SET " + setCount;
                for (int i = 0; i < 5; i++) {
                    if (i >= rl.size()) { o[i + 1] = i == 0 ? "NO ARS RULES IN REACH" : ""; continue; }
                    SafetyData.ArsRule r = rl.get(i);
                    o[i + 1] = Sig7.xz(r.from) + ">" + Sig7.xz(r.to) + " " + r.pattern + " " + (r.last.isEmpty() ? "WAITING" : r.last);
                }
                screen(o);
            }
            case 2 -> {
                List<String> o = new ArrayList<>();
                o.add("FLANK SIGS " + flankSigs + "  PTS " + flankPts);
                for (Interlocking.Route r : l) {
                    for (Long k : r.flankSigs.keySet()) o.add("HELD " + Sig7.xz(k) + (r.flankSigs.get(k).startsWith("opposing") ? " OPPOSING" : " FLANK"));
                    for (cam72cam.mod.math.Vec3i v : r.flankSw.keySet()) o.add("PTS " + v.x + "/" + v.z + " CALLED " + (r.flankSw.get(v) == cam72cam.immersiverailroading.library.SwitchState.TURN ? "REVERSE" : "NORMAL"));
                }
                if (o.size() == 1) o.add("NO FLANK PROTECTION IN USE");
                screen(o.subList(0, Math.min(6, o.size())).toArray(new String[0]));
            }
            case 3 -> {
                List<String> o = new ArrayList<>();
                o.add("TRAIN DESCRIBER");
                for (SafetyData.TrainRec r : SafetyData.get(world).trains.values()) {
                    if (r.gone || r.berthPos == 0 || BlockPos.fromLong(r.berthPos).distanceSq(pos) > (double) Ars.REACH * Ars.REACH) continue;
                    int code = r.lead == null ? -1 : com.dogpound.railmap.auto.CabCodes.codeOf(r.lead);
                    o.add(r.headcode + " AT " + Sig7.xz(r.berthPos) + " " + Math.round(Math.abs(r.speed)) + "KMH" + (code < 0 ? "" : " C" + com.dogpound.railmap.auto.CabCodes.CODES[code]));
                }
                if (o.size() == 1) o.add("NO TRAINS IN REACH");
                screen(o.subList(0, Math.min(6, o.size())).toArray(new String[0]));
            }
            default -> screen(logLines("EVENTS", 6));
        }
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (id.startsWith("s_") || id.startsWith("k_") || id.startsWith("m_")) return null;
        if (!powered()) return "§cDesk dark - no 12 V";
        List<Interlocking.Route> l = mine();
        switch (id) {
            case "prev", "next" -> {
                if (l.isEmpty()) return "§7No routes set within " + Ars.REACH + " blocks";
                pick = Math.floorMod(pick + (id.equals("next") ? 1 : -1), l.size());
                Interlocking.Route r = l.get(pick);
                return "§7Route " + Sig7.xz(r.start) + " > " + Sig7.xz(r.end);
            }
            case "cancel" -> {
                if (l.isEmpty()) return "§7No route selected";
                Interlocking.Route r = l.get(Math.floorMod(pick, l.size()));
                if (r.entered) return "§7A train is in that route - it releases behind the train";
                if (approaching(r)) return "§6Approach locked - a train is coming: cancel it on the Route Release cabinet (time release)";
                event("ROUTE CANCELLED " + Sig7.xz(r.start) + " BY " + who(p));
                return "§a" + Interlocking.cancelRoute(world, r.start);
            }
            case "allsig" -> {
                int n = 0, kept = 0;
                for (Interlocking.Route r : l) {
                    if (r.entered || approaching(r)) { kept++; continue; }
                    Interlocking.cancelRoute(world, r.start);
                    n++;
                }
                event("ALL SIGNALS ON " + n + " CANCELLED");
                return "§eAll signals on: " + n + " route(s) cancelled" + (kept > 0 ? ", " + kept + " kept (train in / approach locked)" : "");
            }
            case "ack" -> { refused = 0; for (SafetyData.ArsRule r : rules()) r.last = ""; return "§7ARS messages acknowledged"; }
            default -> { return null; }
        }
    }

    /** a train within 200 m of a route's entrance that has not entered it */
    private boolean approaching(Interlocking.Route r) {
        if (r.entered) return false;
        for (com.dogpound.railmap.graph.TrainNode t : com.dogpound.railmap.server.TrainTracker.latest(world)) {
            double dx = t.x - r.start.getX() - 0.5, dz = t.z - r.start.getZ() - 0.5;
            if (dx * dx + dz * dz <= 200 * 200 && Math.abs(t.y - r.start.getY()) < 8) return true;
        }
        return false;
    }

    @Override protected void save7(NBTTagCompound t) { t.setInteger("pick", pick); t.setInteger("arsSet", setCount); }
    @Override protected void load7(NBTTagCompound t) { pick = t.getInteger("pick"); setCount = t.getInteger("arsSet"); }
}
