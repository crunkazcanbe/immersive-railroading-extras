package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Furniture Final Assembly Line (batch 10 #10): a pallet conveyor through five stations - FRAME, DRAWERS + DOORS,
 * HARDWARE + APPLIANCE, UPHOLSTERY + GLASS, QC + WRAP - building any piece of Pride Furniture's catalog (read by
 * reflection, Catalog) from the furniture parts (PartsMap: the workbench recipe turned into pfPart* parts). Without
 * Pride Furniture there is no catalog and it makes nothing - and says so.
 * <ul>
 *   <li>Orders: pick a piece on the desk (CATEGORY, PREV / NEXT, QTY, ORDER), on the screen's catalog, from a Furniture
 *   Order Entry Terminal on the same 12 V control wire, or any machine raising ORDER on the bus.</li>
 *   <li>KITTING: a build enters the line only when all its parts are in the kitting bins (SHORT shows what is missing).</li>
 *   <li>Each station's time grows with the parts it fits; LINE SPEED shortens it but raises the defect odds.</li>
 *   <li>TORQUE: wood carcasses want 4 N·m, metal appliance shells 6 N·m - under = loose hardware, over = stripped.
 *   GLUE on for wood frames (racking), SETTING BLOCKS on for glass (cracked glass).</li>
 *   <li>QC finds a defect: that station's work is redone in the rework bay at the current settings (twice, then the
 *   piece is scrapped and its parts lost). WRAP (stretch / carton - a paper / blanket) and out as the real furniture item.</li>
 * </ul>
 * Every finished piece raises JOB DONE &lt;id&gt; on the bus. 12 V + 480 V 3φ (conveyor drives, nutrunners, stretch wrapper).
 */
public class TileAssemblyLine extends F10Tile {
    static final String[] ST = {"FRAME", "DRAWERS + DOORS", "HARDWARE", "UPHOLSTERY + GLASS", "QC + WRAP"};
    static final int[] QTY = {1, 2, 4, 8, 16}, SPEED = {60, 80, 100, 120}, TORQUE = {2, 4, 6, 8};
    static final String[] WRAP = {"STRETCH", "CARTON", "BLANKET"};
    static final String[] DEFECT = {"racked frame (no glue)", "loose hardware (under-torqued)", "stripped screws (over-torqued)", "door misaligned", "cracked glass", "upholstery wrinkles", "finish scratched"};
    static final int[] DEFECT_ST = {0, 2, 2, 1, 3, 3, 0};

    // ---- saved ---------------------------------------------------------------------------------------------------------
    final List<String[]> queue = new ArrayList<>();                 // {id, qty left, from}
    /** pallets: id, station, seconds left, defect, reworks, metal (0/1) */
    final List<Object[]> line = new ArrayList<>();
    String pick = "";
    int catIdx, built, reworks;
    String shortOf = "";
    final Map<String, Integer> byId = new TreeMap<>();

    public TileAssemblyLine() {
        super(new Supply(Elec.Level.AC480), new String[]{"Kitting bin A (frames: boards, lumber, panels, shells, slabs)", "Kitting bin B (hardware + appliance parts)", "Kitting bin C (soft goods, glass, other)", "Finished furniture"},
                new int[]{27, 27, 27, 18}, new boolean[]{true, true, true});
        for (String[] d : new String[][]{{"s_speed", "2"}, {"s_torque", "1"}, {"k_glue", "1"}, {"k_setblk", "1"}, {"k_remote", "1"}}) ctl.set(d[0], Integer.parseInt(d[1]));   // REMOTE: orders from the 12 V terminal are taken out of the box
    }

    @Override protected boolean accepts(int k, ItemStack s) { return k < 3; }

    // ---- catalog -------------------------------------------------------------------------------------------------------
    List<String> cats() { return Catalog.categories(); }
    String cat() { List<String> c = cats(); return c.isEmpty() ? "" : c.get(Math.floorMod(catIdx, c.size())); }
    List<Catalog.Entry> inCat() { return Catalog.in(cat().isEmpty() ? null : cat()); }
    Catalog.Entry picked() {
        Catalog.Entry e = Catalog.get(pick);
        if (e != null) return e;
        List<Catalog.Entry> l = inCat();
        return l.isEmpty() ? null : l.get(0);
    }
    void step(int d) {
        List<Catalog.Entry> l = inCat();
        if (l.isEmpty()) return;
        int i = 0;
        for (int k = 0; k < l.size(); k++) if (l.get(k).id.equals(pick)) i = k;
        pick = l.get(Math.floorMod(i + d, l.size())).id;
    }

    int queued() { int n = 0; for (String[] q : queue) n += Integer.parseInt(q[1]); return n; }
    boolean running() { return ctl.get("k_run") == 1; }
    @Override public boolean busy() { return !line.isEmpty() || running() && !queue.isEmpty(); }
    int speed() { return SPEED[ix("s_speed", 4)]; }

    String addOrder(String id, int qty, String from) {
        if (!Catalog.present() || Catalog.all().isEmpty()) return "§c" + Catalog.why();
        Catalog.Entry e = Catalog.get(id);
        if (e == null) return "§cNot in the Pride Furniture catalog: " + id;
        if (queued() + qty > F10bConfig.maxQueue) return "§cThe order book is full (" + F10bConfig.maxQueue + ")";
        queue.add(new String[]{id, String.valueOf(qty), from});
        event("ORDER " + qty + " x " + e.name() + " from " + from);
        PackSounds.play(world, pos, "ui.paper", 0.5f, 1f);
        return "§aOrdered " + qty + " x " + e.name() + " (" + queued() + " in the book)";
    }

    @Override
    protected String order(String arg, String from) {
        if (arg.startsWith("cancel")) {
            for (int i = queue.size() - 1; i >= 0; i--) if (queue.get(i)[2].equals(from)) { String[] q = queue.remove(i); return "cancelled " + q[1] + " x " + q[0]; }
            return "nothing of theirs to cancel";
        }
        String[] o = Sig10.parseOrder(arg);
        if (o == null) return "bad order '" + arg + "'";
        return addOrder(o[0], Integer.parseInt(o[1]), from).replaceAll("§.", "");
    }

    // ---- kitting -------------------------------------------------------------------------------------------------------
    int have(PartsMap.Need n) { int c = 0; for (int k = 0; k < 3; k++) c += count(k, s -> Catalog.fits(n, s)); return c; }

    /** what is short for one build (empty = all there) */
    String shortFor(Catalog.Entry e) {
        if (!F10bConfig.assemblyNeedsParts) return "";
        List<String> m = new ArrayList<>();
        for (PartsMap.Need n : e.needs) { int h = have(n); if (h < n.n) m.add((n.n - h) + " " + n.label()); }
        return String.join(", ", m);
    }

    void kit(Catalog.Entry e) {
        if (!F10bConfig.assemblyNeedsParts) return;
        for (PartsMap.Need n : e.needs) {
            int left = n.n;
            for (int k = 0; k < 3 && left > 0; k++) { int c = Math.min(left, count(k, s -> Catalog.fits(n, s))); if (c > 0) { take(k, s -> Catalog.fits(n, s), c); left -= c; } }
        }
    }

    /** seconds a station takes for this piece */
    double stationTime(Catalog.Entry e, int st) {
        double base = new double[]{40, 20, 25, 20, 30}[st];
        if (e != null) for (PartsMap.Need n : e.needs) if (st < 4 && PartsMap.station(n) == st) base += 8 * n.n;
        return base * 100.0 / speed();
    }

    static boolean metal(Catalog.Entry e) { if (e == null) return false; for (PartsMap.Need n : e.needs) if ("pfPartMetalShell".equals(n.ore)) return true; return false; }
    static boolean has(Catalog.Entry e, int st) { if (e == null) return false; for (PartsMap.Need n : e.needs) if (PartsMap.station(n) == st) return true; return false; }
    static boolean hasGlass(Catalog.Entry e) { if (e == null) return false; for (PartsMap.Need n : e.needs) if (n.ore != null && (n.ore.contains("Glass") || n.ore.contains("Mirror") || n.ore.equals("pfPartScreen"))) return true; return false; }

    /** torque check: 0 ok, 1 under, 2 over (wood wants 4 N·m, metal 6; one step off a wood screw strips) */
    static int torqueCheck(int nm, boolean metal) { int want = metal ? 6 : 4; return nm < want ? 1 : nm > want ? 2 : 0; }

    /** the defect this station leaves in the piece (-1 none) at these settings */
    int defectAt(Catalog.Entry e, int st, Random r) {
        double extra = Math.max(0, speed() - 100) / 20.0 * 0.06;
        switch (st) {
            case 0: if (!metal(e) && ctl.get("k_glue") == 0 && has(e, 0) && r.nextDouble() < 0.7) return 0; if (r.nextDouble() < extra) return 6; return -1;
            case 1: if (has(e, 1) && r.nextDouble() < 0.03 + extra) return 3; return -1;
            case 2: {
                if (!has(e, 1) && !has(e, 2) && !metal(e)) return -1;
                int tq = torqueCheck(TORQUE[ix("s_torque", 4)], metal(e));
                if (tq == 1 && r.nextDouble() < 0.8) return 1;
                if (tq == 2 && r.nextDouble() < 0.8) return 2;
                return -1;
            }
            case 3:
                if (hasGlass(e) && ctl.get("k_setblk") == 0 && r.nextDouble() < 0.6) return 4;
                if (has(e, 3) && r.nextDouble() < 0.02 + extra) return 5;
                return -1;
            default: return -1;
        }
    }

    // ---- the line, once a second ---------------------------------------------------------------------------------------
    @Override protected double watts() {
        if (!live()) return 0;
        return 6_000 + (running() ? 7_500 * speed() / 100.0 : 0) + line.size() * 3_000;
    }

    @Override
    protected void run(boolean on) {
        double sp = sp();
        shortOf = "";
        if (on && running()) {
            // move pallets: the one furthest down the line first, so the line indexes forward
            line.sort((a, b) -> (Integer) b[1] - (Integer) a[1]);
            for (Object[] pl : new ArrayList<>(line)) {
                int st = (Integer) pl[1];
                double t = (Double) pl[2] - sp;
                pl[2] = t;
                if (t > 0) continue;
                Catalog.Entry e = Catalog.get((String) pl[0]);
                if (st < 4) {
                    if ((Integer) pl[3] < 0) pl[3] = defectAt(e, st, world.rand);
                    if (stationFree(st + 1, pl)) { pl[1] = st + 1; pl[2] = stationTime(e, st + 1); PackSounds.play(world, pos, "machine.conveyor", 0.3f, 1.1f); }
                } else qc(pl, e);
            }
            // a new build enters at FRAME
            if (!queue.isEmpty() && stationFree(0, null)) {
                String[] q = queue.get(0);
                Catalog.Entry e = Catalog.get(q[0]);
                if (e == null) { queue.remove(0); note("ORDER for " + q[0] + " dropped - not in the catalog any more"); }
                else {
                    String sh = shortFor(e);
                    if (!sh.isEmpty()) shortOf = e.name() + ": " + sh;
                    else if (outFree() > 0) {
                        kit(e);
                        line.add(new Object[]{e.id, 0, stationTime(e, 0), -1, 0, metal(e) ? 1 : 0});
                        int left = Integer.parseInt(q[1]) - 1;
                        if (left <= 0) queue.remove(0); else q[1] = String.valueOf(left);
                        note("KITTED " + e.name() + " onto a pallet");
                        PackSounds.play(world, pos, "machine.clunk", 0.4f, 1.3f);
                    }
                }
            }
            if (world.getTotalWorldTime() % 80 < 20 && !line.isEmpty()) PackSounds.play(world, pos, "machine.air_tool", 0.3f, 1.2f);
        }
        alarm("short", on && running() && !shortOf.isEmpty(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "ASSEMBLY LINE " + tag() + " WAITING FOR PARTS: " + cut(shortOf, 120));
        alarm("nocat", on && running() && Catalog.all().isEmpty(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "ASSEMBLY LINE " + tag() + ": " + Catalog.why());
        panel(on);
    }

    boolean stationFree(int st, Object[] me) { for (Object[] pl : line) if (pl != me && (Integer) pl[1] == st) return false; return true; }

    void qc(Object[] pl, Catalog.Entry e) {
        int d = (Integer) pl[3];
        String name = e == null ? (String) pl[0] : e.name();
        if (d >= 0) {
            int rw = (Integer) pl[4];
            if (rw >= 2) {
                line.remove(pl);
                reject(name + " SCRAPPED after 2 reworks: " + DEFECT[d]);
                return;
            }
            pl[4] = rw + 1; reworks++;
            int back = DEFECT_ST[d];
            pl[2] = stationTime(e, back) * 0.6;
            pl[3] = defectAt(e, back, world.rand);                         // redone in the rework bay at today's settings
            note("QC FAIL " + name + ": " + DEFECT[d] + " - " + ST[back] + " work redone in the rework bay");
            PackSounds.play(world, pos, "ui.beep_error", 0.5f, 1f);
            return;
        }
        ItemStack out = e == null ? ItemStack.EMPTY : e.output();
        if (out.isEmpty()) { line.remove(pl); reject(name + ": the furniture item is missing from the game"); return; }
        if (!give(out)) { pl[2] = 5.0; shortOf = "OUTPUT FULL"; return; }
        int w = ix("s_wrap", 3);
        boolean carton = w == 1 && !take(2, s -> s.getItem() == Items.PAPER, 1).isEmpty();
        line.remove(pl);
        built++;
        byId.merge(e.id, 1, Integer::sum);
        jobDone(e.id, name + " built + " + (w == 1 ? (carton ? "boxed" : "stretch-wrapped (no carton paper)") : WRAP[w].toLowerCase(Locale.ROOT) + " wrapped") + ((Integer) pl[4] > 0 ? " after " + pl[4] + " rework" : ""));
        PackSounds.play(world, pos, "ui.stamp", 0.6f, 1f);
    }

    // ---- controls ------------------------------------------------------------------------------------------------------
    @Override
    protected String start(EntityPlayer p) {
        if (!live()) return "§cNo power";
        if (Catalog.all().isEmpty()) return "§c" + Catalog.why();
        if (running()) return queue.isEmpty() ? "§eRunning - the order book is empty" : "§eRunning";
        ctl.set("k_run", 1);
        event("LINE RUN (" + who(p) + ")");
        PackSounds.play(world, pos, "grid.motor_start", 0.5f, 0.9f);
        return "§aLine running - " + queued() + " in the order book";
    }

    @Override protected String stop(EntityPlayer p) { if (!running()) return "§7Stopped"; ctl.set("k_run", 0); event("LINE STOP (" + who(p) + ")"); return "§eLine stopped (pallets stay where they are)"; }
    @Override protected void onEstop() { ctl.set("k_run", 0); }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("k_run") && ctl.get(id) == 0) {
            if (Catalog.all().isEmpty()) return "§c" + Catalog.why();
            if (estop()) return "§cE-STOP is in";
        }
        return super.mechanical(id, p);
    }

    @Override
    protected String act(String id, EntityPlayer p) {
        if (id.startsWith("pick") && id.length() > 4) {                  // a soft key on the catalog screen
            try { List<Catalog.Entry> l = inCat(); int i = Integer.parseInt(id.substring(4)); if (i >= 0 && i < l.size()) { pick = l.get(i).id; return "§b" + l.get(i).name(); } } catch (NumberFormatException ignored) {}
            return "§7?";
        }
        if (id.startsWith("cat") && id.length() > 3 && Character.isDigit(id.charAt(3))) { catIdx = Integer.parseInt(id.substring(3)); pick = ""; step(0); return "§b" + cat(); }
        switch (id) {
            case "catprev": case "catnext": {
                if (cats().isEmpty()) return "§c" + Catalog.why();
                catIdx = Math.floorMod(catIdx + (id.equals("catnext") ? 1 : -1), cats().size()); pick = ""; step(0);
                return "§b" + cat();
            }
            case "prev": case "next": { if (inCat().isEmpty()) return "§c" + Catalog.why(); step(id.equals("next") ? 1 : -1); Catalog.Entry e = picked(); return e == null ? "" : "§b" + e.name(); }
            case "order": { Catalog.Entry e = picked(); if (e == null) return "§c" + Catalog.why(); return addOrder(e.id, QTY[ix("s_qty", 5)], p == null ? "console" : p.getName()); }
            case "cancel": { if (queue.isEmpty()) return "§7The order book is empty"; String[] q = queue.remove(queue.size() - 1); return "§7Cancelled " + q[1] + " x " + q[0]; }
            case "clearq": { int n = queued(); queue.clear(); event("ORDER BOOK CLEARED (" + who(p) + ")"); return "§7" + n + " orders cleared"; }
            case "parts": { Catalog.Entry e = picked(); if (e == null) return "§c" + Catalog.why(); String sh = shortFor(e); return sh.isEmpty() ? "§aAll parts for " + e.name() + " are in the bins" : "§eShort for " + e.name() + ": " + sh; }
            default: return null;
        }
    }

    @Override protected String recipeSel() { return null; }

    // ---- panel + screen --------------------------------------------------------------------------------------------------
    Object[] at(int st) { for (Object[] pl : line) if ((Integer) pl[1] == st) return pl; return null; }

    void panel(boolean on) {
        boolean cat = !Catalog.all().isEmpty();
        for (int i = 0; i < ST.length; i++) { Object[] pl = at(i); put("st" + i, on && pl != null ? ((Double) pl[2] <= 0 ? 3 : (Integer) pl[4] > 0 ? 2 : 1) : 0); }
        put("runl", on && running()); put("shortl", on && !shortOf.isEmpty()); put("catl", powered() && cat); put("nocatl", powered() && !cat);
        put("gluel", on && ctl.get("k_glue") == 1); put("setl", on && ctl.get("k_setblk") == 1); put("rwl", on && line.stream().anyMatch(pl -> (Integer) pl[4] > 0));
        Catalog.Entry e = picked();
        put("tqok", on && e != null && torqueCheck(TORQUE[ix("s_torque", 4)], metal(e)) == 0);
        put("g_queue", Math.min(100, queued() * 100 / Math.max(1, F10bConfig.maxQueue))); put("g_speed", speed() * 100 / 120); put("g_torque", TORQUE[ix("s_torque", 4)] * 100 / 8);
        put("g_out", (int) Math.round(100.0 * (out().getSizeInventory() - outFree()) / out().getSizeInventory()));
        int fill = 0; for (int k = 0; k < 3; k++) for (int i = 0; i < stores[k].getSizeInventory(); i++) if (!stores[k].getStackInSlot(i).isEmpty()) fill++;
        put("g_kit", fill * 100 / 81);
        text("d_cat", cat ? cut(cat().toUpperCase(Locale.ROOT), 18) : "NO PRIDE FURNITURE");
        text("d_item", e == null ? "NO CATALOG" : cut(e.name().toUpperCase(Locale.ROOT), 22));
        text("d_qty", "QTY " + QTY[ix("s_qty", 5)] + " BOOK " + queued());
        text("d_line", running() ? "RUN " + line.size() + " ON LINE" : "STOPPED " + line.size() + " ON LINE");
        text("d_short", shortOf.isEmpty() ? (e == null ? "" : "PARTS OK") : cut("SHORT " + shortOf.replaceAll(".*: ", "").replace("pfPart", ""), 22));
        for (int i = 0; i < ST.length; i++) { Object[] pl = at(i); text("d_st" + i, pl == null ? "-" : cut(((String) pl[0]).toUpperCase(Locale.ROOT).replace('_', ' '), 12)); }
        text("d_made", fmt("BUILT %d REW %d", built, reworks));
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        boolean cat = !Catalog.all().isEmpty();
        Pg s = new Pg("Furniture Final Assembly Line " + tag(), (running() ? "§aRUN" : "§7stopped") + fmt(" §f· %d on the line · %d in the book · built %d · scrapped %d", line.size(), queued(), built, scrapped), page,
                "LINE", "CATALOG", "ORDER BOOK", "KITTING", "QC", "BUS", "LOG");
        int G = 0x30A050, A = 0xC08010, R = 0xB02020;
        Catalog.Entry e = picked();
        switch (page) {
            case 1 -> {
                if (!cat) { s.line("§c" + Catalog.why()); s.line("§7Install Pride Furniture (modid pridefurniture) - its whole Furniture Workbench catalog becomes this line's catalog."); break; }
                List<String> cs = cats();
                for (int i = 0; i < cs.size(); i++) s.button("cat" + i, cs.get(i).toUpperCase(Locale.ROOT), cs.get(i).equals(cat()) ? Pg.GREEN : Pg.GREY);
                List<Catalog.Entry> l = inCat();
                for (int i = 0; i < l.size() && i < 36; i++) s.button("pick" + i, cut(l.get(i).name().toUpperCase(Locale.ROOT), 18), l.get(i).id.equals(e == null ? "" : e.id) ? Pg.BLUE : Pg.PURPLE);
                if (e != null) {
                    s.line("§f" + e.name() + " §7(" + e.id + ", " + e.category + ") - makes " + e.count);
                    s.line("§7Parts: §f" + e.needs.toString().replace("[", "").replace("]", ""));
                    String sh = shortFor(e);
                    s.line(sh.isEmpty() ? "§aAll parts in the kitting bins" : "§eShort: " + sh);
                }
                s.button("s_qty", "QTY " + QTY[ix("s_qty", 5)], Pg.PURPLE).button("order", "ORDER", Pg.GREEN);
            }
            case 2 -> {
                if (queue.isEmpty()) s.line("§8(the order book is empty)");
                for (String[] q : queue) { Catalog.Entry x = Catalog.get(q[0]); s.line("§f" + q[1] + " x " + (x == null ? q[0] : x.name()) + " §7from " + q[2]); }
                s.button("cancel", "CANCEL LAST", Pg.AMBER).button("clearq", "CLEAR BOOK", Pg.RED).button("k_run", "RUN", running() ? Pg.GREEN : Pg.GREY);
            }
            case 3 -> {
                if (e != null) {
                    s.line("§7Kit for §f" + e.name() + "§7:");
                    for (PartsMap.Need n : e.needs) { int h = have(n); s.line(fmt("  %s%s §7x%d §8(have %d) §7-> %s", h >= n.n ? "§a" : "§c", n.label(), n.n, h, ST[PartsMap.station(n)])); }
                }
                if (!shortOf.isEmpty()) s.line("§eWaiting: " + shortOf);
                s.line("§7Parts come from the batch 10 shops (sheet metal, stone, porcelain, electronics, sawmill, finishing, upholstery, glass) by conveyor, pipe or hand.");
                s.button("parts", "CHECK PARTS", Pg.BLUE).button("z0", "BIN A", Pg.GREY).button("z1", "BIN B", Pg.GREY).button("z2", "BIN C", Pg.GREY);
            }
            case 4 -> {
                qcLines(s);
                StringBuilder b = new StringBuilder("§7Built: ");
                for (Map.Entry<String, Integer> x : byId.entrySet()) b.append("§f").append(x.getKey()).append(" §a").append(x.getValue()).append("  ");
                s.line(b.toString());
                s.line(fmt("§7Reworks §f%d §7· torque §f%d N·m §7(wood 4, metal 6) · glue %s §7· setting blocks %s §7· wrap §f%s", reworks, TORQUE[ix("s_torque", 4)], ctl.get("k_glue") == 1 ? "§aON" : "§cOFF", ctl.get("k_setblk") == 1 ? "§aON" : "§cOFF", WRAP[ix("s_wrap", 3)]));
                s.button("s_torque", TORQUE[ix("s_torque", 4)] + " NM", Pg.PURPLE).button("k_glue", "GLUE", ctl.get("k_glue") == 1 ? Pg.GREEN : Pg.GREY).button("k_setblk", "SETTING BLKS", ctl.get("k_setblk") == 1 ? Pg.GREEN : Pg.GREY)
                        .button("s_wrap", WRAP[ix("s_wrap", 3)], Pg.BLUE).button("k_eject", "EJECT", ctl.get("k_eject") == 1 ? Pg.GREEN : Pg.GREY).button("ack", "ACK", Pg.AMBER);
            }
            case 5 -> busPage(s);
            case 6 -> logLines(s);
            default -> {
                if (!cat) s.line("§c" + Catalog.why());
                for (int i = 0; i < ST.length; i++) {
                    Object[] pl = at(i);
                    String lab = pl == null ? "" : ((String) pl[0]).replace('_', ' ');
                    s.box(4 + i * 19, 14, 16, 16, pl == null ? 0x404850 : (Double) pl[2] <= 0 ? 0xC08010 : (Integer) pl[4] > 0 ? 0xB06030 : 0x30A050, ST[i].split(" ")[0] + "/" + cut(lab, 12), "");
                    if (i < ST.length - 1) s.pipe(20 + i * 19, 22, 23 + i * 19, 22, 0x909090, running() && pl != null);
                }
                s.box(4, 36, 26, 10, shortOf.isEmpty() ? 0x3A5A40 : 0xC08010, "KITTING/" + (shortOf.isEmpty() ? "OK" : "SHORT"), "parts");
                s.box(36, 36, 26, 10, 0x5A5070, "ORDER BOOK/" + queued(), "");
                s.box(70, 36, 26, 10, outFree() == 0 ? 0xC03020 : 0x2A70D0, "FINISHED/" + built, "z3");
                s.pipe(17, 36, 12, 30, 0x909090, running()).pipe(88, 30, 83, 36, 0x909090, false);
                if (!shortOf.isEmpty()) s.line("§eWaiting for parts: " + shortOf);
                s.line(fmt("§7Picked: §f%s §7· QTY %d · speed %d %%", e == null ? "-" : e.name(), QTY[ix("s_qty", 5)], speed()));
                s.button("catprev", "< CAT", Pg.GREY).button("catnext", "CAT >", Pg.GREY).button("prev", "< PREV", Pg.PURPLE).button("next", "NEXT >", Pg.PURPLE).button("s_qty", "QTY " + QTY[ix("s_qty", 5)], Pg.PURPLE)
                        .button("order", "ORDER", Pg.GREEN).button("k_run", "RUN", running() ? Pg.GREEN : Pg.GREY).button("s_speed", speed() + " %", Pg.BLUE).button("ack", "ACK", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Furniture Assembly Line " + tag(); }
    @Override public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        if (Catalog.all().isEmpty()) return Catalog.why();
        return (running() ? "RUN" : "stopped") + " · " + line.size() + " on the line · " + queued() + " in the book · built " + built + (shortOf.isEmpty() ? "" : " · SHORT " + cut(shortOf, 40));
    }
    @Override public void gearInfo(Map<String, Object> m) { super.gearInfo(m); m.put("queued", queued()); m.put("onLine", line.size()); m.put("built", built); m.put("short", shortOf); m.put("running", running()); }

    @Override
    protected void put10(NBTTagCompound t) {
        StringBuilder b = new StringBuilder();
        for (String[] q : queue) b.append(b.length() == 0 ? "" : "\n").append(q[0]).append('\t').append(q[1]).append('\t').append(q[2].replace('\t', ' ').replace('\n', ' '));
        t.setString("queue", b.toString());
        b = new StringBuilder();
        for (Object[] pl : line) b.append(b.length() == 0 ? "" : "\n").append(pl[0]).append('\t').append(pl[1]).append('\t').append(pl[2]).append('\t').append(pl[3]).append('\t').append(pl[4]).append('\t').append(pl[5]);
        t.setString("line", b.toString());
        t.setString("pick", pick); t.setInteger("catIdx", catIdx); t.setInteger("built", built); t.setInteger("reworks", reworks);
        NBTTagCompound by = new NBTTagCompound();
        for (Map.Entry<String, Integer> x : byId.entrySet()) by.setInteger(x.getKey(), x.getValue());
        t.setTag("byId", by);
    }

    @Override
    protected void get10(NBTTagCompound t) {
        queue.clear(); line.clear(); byId.clear();
        for (String r : t.getString("queue").split("\n")) { String[] q = r.split("\t"); if (q.length == 3) queue.add(q); }
        for (String r : t.getString("line").split("\n")) {
            String[] q = r.split("\t");
            if (q.length == 6) try { line.add(new Object[]{q[0], Integer.parseInt(q[1]), Double.parseDouble(q[2]), Integer.parseInt(q[3]), Integer.parseInt(q[4]), Integer.parseInt(q[5])}); } catch (NumberFormatException ignored) {}
        }
        pick = t.getString("pick"); catIdx = t.getInteger("catIdx"); built = t.getInteger("built"); reworks = t.getInteger("reworks");
        NBTTagCompound by = t.getCompoundTag("byId");
        for (String k : by.getKeySet()) byId.put(k, by.getInteger(k));
    }

    // ---- self-test ----------------------------------------------------------------------------------------------------------
    static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        if (torqueCheck(4, false) != 0 || torqueCheck(6, true) != 0 || torqueCheck(2, false) != 1 || torqueCheck(6, false) != 2 || torqueCheck(4, true) != 1) bad.add("torque rule");
        if (DEFECT.length != DEFECT_ST.length) bad.add("defect table");
        for (int d : DEFECT_ST) if (d < 0 || d >= ST.length - 1) bad.add("defect sent to a bad station");
        return bad;
    }
}
