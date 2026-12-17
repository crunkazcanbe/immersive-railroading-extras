package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.grid.Panel;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.*;

/**
 * Industrial Recipe Controller (batch 7 E #103): eight recipe slots - each a named, versioned set of settings for one
 * kind of plant (any selector on that plant's own panel: rolling-mill pass, weld program, heat, hot blast, feed rate,
 * O2 lance...). DOWNLOAD writes the selected recipe into every plant of that kind within 32 blocks; CHANGE = STOPPED ONLY
 * skips running plants (a real recipe change waits for the batch to end), ON THE FLY changes them as they run. The
 * controller then VERIFIES: a plant whose settings no longer match what it was given raises RECIPE DEVIATION; in ENFORCE
 * it is put back. EDIT key: change the slot's plant kind, include / exclude a setting and its value, SAVE (version + 1).
 * Every download / edit / deviation goes in the recorder. 12 V + 120 / 240 V AC.
 */
public class TileRecipeCtl extends DcsTile {
    static final int SLOTS = 8, RANGE = 32;

    static final class Recipe {
        String name = "EMPTY";
        MachineType type;
        final LinkedHashMap<String, Integer> set = new LinkedHashMap<>();
        int version;
        String by = "";
        NBTTagCompound write() {
            NBTTagCompound t = new NBTTagCompound();
            t.setString("n", name); t.setString("t", type == null ? "" : type.name()); t.setInteger("v", version); t.setString("by", by);
            NBTTagCompound s = new NBTTagCompound();
            for (Map.Entry<String, Integer> e : set.entrySet()) s.setInteger(e.getKey(), e.getValue());
            t.setTag("s", s);
            return t;
        }
        static Recipe read(NBTTagCompound t) {
            Recipe r = new Recipe();
            r.name = t.getString("n"); r.version = t.getInteger("v"); r.by = t.getString("by");
            try { if (!t.getString("t").isEmpty()) r.type = MachineType.valueOf(t.getString("t")); } catch (IllegalArgumentException ignored) { }
            NBTTagCompound s = t.getCompoundTag("s");
            for (String k : s.getKeySet()) r.set.put(k, s.getInteger(k));
            return r;
        }
        String summary() {
            if (type == null) return "(empty)";
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, Integer> e : set.entrySet()) {
                Panel.C c = param(type, e.getKey());
                b.append(b.length() == 0 ? "" : ", ").append(c == null ? e.getKey() : c.label).append(" ").append(c == null ? e.getValue() : c.positions[Math.min(c.positions.length - 1, e.getValue())]);
            }
            return b.toString();
        }
    }

    final Recipe[] slots = new Recipe[SLOTS];
    /** what each plant was given: pos -> "slot:version" */
    final Map<Long, String> given = new HashMap<>();
    int edParam;                   // the setting the EDIT cursor is on
    private final List<String> devs = new ArrayList<>();
    private int dlFlash;

    public TileRecipeCtl() { for (int i = 0; i < SLOTS; i++) slots[i] = new Recipe(); defaults(); }

    private void defaults() {
        def(0, "RAIL PASS", MachineType.ROLLING_MILL, "gap", 2, "speed", 1);
        def(1, "PLATE STD", MachineType.ROLLING_MILL, "gap", 1, "speed", 0);
        def(2, "WELD FRAMES", MachineType.WELDING_CELL, "program", 1);
        def(3, "HOT BLAST", MachineType.BLAST_FURNACE, "setpoint", 2, "blast", 1);
        def(4, "ARC FAST", MachineType.ARC_FURNACE, "tap", 2, "lance", 1);
        def(5, "COKE STD", MachineType.COKE_OVEN, "setpoint", 1, "doors", 0);
        def(6, "SAW HIGH", MachineType.SAWMILL, "feed", 2, "speed", 1);
        def(7, "WIRE HEAVY", MachineType.WIRE_DRAWER, "die", 1, "speed", 1);
    }
    private void def(int i, String n, MachineType t, Object... kv) {
        Recipe r = slots[i]; r.name = n; r.type = t; r.version = 1; r.by = "factory"; r.set.clear();
        for (int k = 0; k < kv.length; k += 2) r.set.put((String) kv[k], (Integer) kv[k + 1]);
    }

    static Panel.C param(MachineType t, String id) { for (Panel.C c : params(t)) if (c.id.equals(id)) return c; return null; }

    int slot() { return Math.floorMod(ctl.get("s_slot"), SLOTS); }
    Recipe cur() { return slots[slot()]; }
    boolean edit() { return ctl.get("k_edit") == 1; }
    boolean onFly() { return ctl.get("s_chg") == 1; }
    boolean enforce() { return ctl.get("s_enf") == 1; }

    @Override public String wiredName() { return "Recipe controller " + tag(); }
    @Override protected double watts() { return 120; }
    @Override public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : "slot " + (slot() + 1) + " " + cur().name + " v" + cur().version + " · " + given.size() + " plants on recipe · " + devs.size() + " deviations" + (enforce() ? " · ENFORCE" : ""); }
    @Override public int wiredLamp() { return !live() ? 3 : devs.isEmpty() ? 1 : 2; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("recipe", cur().name); m.put("version", cur().version); m.put("plants", given.size()); m.put("deviations", devs.size()); }

    /** write recipe r (slot i) into the plants of its kind; returns {changed, skipped-running} */
    int[] download(int i, EntityPlayer p, boolean quiet) {
        Recipe r = slots[i];
        int ch = 0, sk = 0;
        if (r.type == null) return new int[]{0, 0};
        for (TileMachine m : plants(world, pos, RANGE)) {
            if (m.type() != r.type) continue;
            if (m.planRunning() && !onFly()) { sk++; continue; }
            for (Map.Entry<String, Integer> e : r.set.entrySet()) m.planSet(e.getKey(), e.getValue());
            given.put(m.getPos().toLong(), i + ":" + r.version);
            ch++;
        }
        if (!quiet) event("DOWNLOAD " + r.name + " v" + r.version + " -> " + ch + " " + r.type.label + "(s)" + (sk > 0 ? ", " + sk + " running skipped" : "") + " (" + who(p) + ")");
        dlFlash = 3;
        return new int[]{ch, sk};
    }

    /** compare every plant with what it was given */
    void verify() {
        devs.clear();
        for (Iterator<Map.Entry<Long, String>> it = given.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, String> e = it.next();
            TileMachine m = plant(world, e.getKey());
            if (m == null) { if (world.isBlockLoaded(net.minecraft.util.math.BlockPos.fromLong(e.getKey()))) it.remove(); continue; }
            String[] sv = e.getValue().split(":");
            int si = Integer.parseInt(sv[0]);
            Recipe r = slots[si];
            if (r.type != m.type()) { it.remove(); continue; }
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, Integer> x : r.set.entrySet())
                if (m.planGet(x.getKey()) != x.getValue()) { Panel.C c = param(r.type, x.getKey()); b.append(c == null ? x.getKey() : c.label).append(" ").append(c == null ? m.planGet(x.getKey()) : c.positions[Math.min(c.positions.length - 1, m.planGet(x.getKey()))]).append(" (want ").append(c == null ? x.getValue() : c.positions[x.getValue()]).append(") "); }
            if (Integer.parseInt(sv[1]) != r.version) b.append("recipe now v").append(r.version).append(" ");
            if (b.length() > 0) devs.add(name(m) + ": " + b.toString().trim() + " [" + r.name + "]");
        }
    }

    @Override
    protected void second() {
        boolean on = live();
        if (on) verify();
        if (on && enforce() && !devs.isEmpty()) {
            Set<Integer> want = new TreeSet<>();
            for (String v : given.values()) want.add(Integer.parseInt(v.split(":")[0]));
            for (int i : want) download(i, null, true);
            event("ENFORCE: " + devs.size() + " deviation(s) put back");
            verify();
        }
        alarm("dev", on && !devs.isEmpty(), AlarmManager.Cat.AUTO, AlarmManager.Sev.MINOR, "RECIPE DEVIATION: " + devs.size() + " plant(s) off recipe (recipe controller " + tag() + ")" + (devs.isEmpty() ? "" : " - " + devs.get(0)));
        if (dlFlash > 0) dlFlash--;
        Recipe r = cur();
        int n = 0; for (TileMachine m : plants(world, pos, RANGE)) if (m.type() == r.type) n++;
        put("dl", on && dlFlash > 0); put("dev", on && !devs.isEmpty() && world.getTotalWorldTime() / 10 % 2 == 0); put("edit", on && edit()); put("ok", on && devs.isEmpty() && !given.isEmpty()); put("enf", on && enforce());
        put("g_dev", Math.min(10, devs.size()));
        text("name", (slot() + 1) + " " + r.name);
        text("ver", "V" + r.version + " " + (r.type == null ? "" : shortT(r.type)));
        text("cnt", n + " PLANTS " + given.size() + " ON RCP");
        text("stat", !devs.isEmpty() ? devs.size() + " DEVIATION" + (devs.size() > 1 ? "S" : "") : edit() ? "EDIT MODE" : "VERIFIED OK");
    }

    static String shortT(MachineType t) { String l = t.label.toUpperCase(Locale.ROOT); return l.length() > 14 ? l.substring(0, 14) : l; }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("s_slot")) { ctl.set("s_slot", Math.floorMod(ctl.get("s_slot") + (p != null && p.isSneaking() ? -1 : 1), SLOTS)); edParam = 0; return "§eRecipe " + (slot() + 1) + ": " + cur().name + " v" + cur().version + " - " + cur().summary(); }
        if (id.equals("k_edit")) { ctl.set("k_edit", edit() ? 0 : 1); event("key " + (edit() ? "EDIT" : "RUN") + " (" + who(p) + ")"); return edit() ? "§eEDIT - recipes can be changed (SCREEN > EDIT)" : "§aRUN - recipes locked"; }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "dl": {
                if (edit()) return "§cTurn the key back to RUN before downloading";
                Recipe r = cur();
                if (r.type == null) return "§7Slot " + (slot() + 1) + " is empty";
                int[] x = download(slot(), p, false);
                verify();
                return x[0] == 0 && x[1] == 0 ? "§cNo " + r.type.label + " within " + RANGE + " blocks" : "§aDownloaded " + r.name + " v" + r.version + " to " + x[0] + " plant(s)" + (x[1] > 0 ? " §e(" + x[1] + " running - skipped, CHANGE is STOPPED ONLY)" : "");
            }
            case "ver": verify(); return devs.isEmpty() ? "§aAll " + given.size() + " plant(s) match their recipe" : "§e" + devs.size() + " deviation(s): " + devs.get(0);
            default:
                if (id.startsWith("ed:")) return editCmd(id.substring(3), p);
                return null;
        }
    }

    private String editCmd(String c, EntityPlayer p) {
        if (!edit()) return "§cTurn the EDIT key first";
        Recipe r = cur();
        List<MachineType> kinds = new ArrayList<>();
        for (MachineType t : MachineType.values()) if (!params(t).isEmpty()) kinds.add(t);
        switch (c) {
            case "type": {
                int i = r.type == null ? -1 : kinds.indexOf(r.type);
                r.type = kinds.get((i + 1) % kinds.size()); r.set.clear(); edParam = 0;
                if (r.name.equals("EMPTY")) r.name = "RECIPE " + (slot() + 1);
                return "§ePlant kind: " + r.type.label;
            }
            case "pnext": { if (r.type == null) return "§7Pick a plant kind"; edParam = (edParam + 1) % params(r.type).size(); return "§eSetting: " + params(r.type).get(edParam).label; }
            case "incl": {
                if (r.type == null) return "§7Pick a plant kind";
                Panel.C pc = params(r.type).get(edParam % params(r.type).size());
                if (r.set.containsKey(pc.id)) { r.set.remove(pc.id); return "§e" + pc.label + " - not part of the recipe (left as it is)"; }
                r.set.put(pc.id, 0); return "§e" + pc.label + " included: " + pc.positions[0];
            }
            case "val": {
                if (r.type == null) return "§7Pick a plant kind";
                Panel.C pc = params(r.type).get(edParam % params(r.type).size());
                if (!r.set.containsKey(pc.id)) return "§7Include " + pc.label + " first";
                r.set.put(pc.id, (r.set.get(pc.id) + 1) % pc.positions.length);
                return "§e" + pc.label + ": " + pc.positions[r.set.get(pc.id)];
            }
            case "save": {
                if (r.type == null) return "§7Nothing to save";
                r.version++; r.by = who(p);
                event("SAVED " + r.name + " v" + r.version + ": " + r.summary() + " (" + who(p) + ")");
                return "§aSaved " + r.name + " v" + r.version + " - DOWNLOAD to send it to the plants";
            }
            case "clear": { r.type = null; r.set.clear(); r.name = "EMPTY"; r.version = 0; event("slot " + (slot() + 1) + " cleared (" + who(p) + ")"); return "§eSlot cleared"; }
            default:
                if (c.startsWith("name")) {                                               // rename from a short list of real recipe names
                    String[] names = {"STANDARD", "HIGH RATE", "LOW ENERGY", "TRIAL", "WINTER", "NIGHT", "RAIL PASS", "PLATE STD", "HEAVY", "FINE"};
                    int i = Arrays.asList(names).indexOf(r.name);
                    r.name = names[(i + 1) % names.length];
                    return "§eName: " + r.name;
                }
                return "§7?";
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Recipe Controller " + tag(), (edit() ? "§eEDIT" : "§aRUN") + (enforce() ? " §bENFORCE" : ""), page, "RECIPES", "PLANTS", "EDIT", "LOG");
        Recipe r = cur();
        switch (page) {
            case 1 -> {
                s.line("§7" + given.size() + " plant(s) were given a recipe; " + devs.size() + " deviate");
                for (Map.Entry<Long, String> e : given.entrySet()) {
                    TileMachine m = plant(world, e.getKey());
                    if (m == null) continue;
                    Recipe x = slots[Integer.parseInt(e.getValue().split(":")[0])];
                    boolean bad = false; for (String d : devs) bad |= d.startsWith(name(m));
                    s.line((bad ? "§c" : "§a") + name(m) + " §7" + state(m) + " §f" + x.name + " v" + e.getValue().split(":")[1]);
                }
                for (String d : devs) s.line("§c" + d);
                s.button("ver", "VERIFY", Pg.BLUE).button("dl", "DOWNLOAD", Pg.GREEN).button("ack", "ACK", Pg.AMBER);
            }
            case 2 -> {
                s.line("§7Slot " + (slot() + 1) + ": §f" + r.name + " v" + r.version + " §7(" + (r.type == null ? "empty" : r.type.label) + ")" + (edit() ? "" : " §c- turn the EDIT key to change it"));
                if (r.type != null) {
                    List<Panel.C> ps = params(r.type);
                    for (int i = 0; i < ps.size(); i++) {
                        Panel.C c = ps.get(i);
                        Integer v = r.set.get(c.id);
                        s.line((i == edParam % ps.size() ? "§e> " : "§7  ") + c.label + ": " + (v == null ? "§8(not in recipe)" : "§f" + c.positions[Math.min(c.positions.length - 1, v)]));
                    }
                }
                s.button("s_slot", "SLOT >", Pg.GREY).button("ed:type", "PLANT KIND", Pg.PURPLE).button("ed:name", "NAME", Pg.PURPLE).button("ed:pnext", "SETTING >", Pg.BLUE).button("ed:incl", "IN / OUT", Pg.BLUE)
                        .button("ed:val", "VALUE >", Pg.CYAN).button("ed:save", "SAVE", Pg.GREEN).button("ed:clear", "CLEAR SLOT", Pg.RED);
            }
            case 3 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no events yet)"); }
            default -> {
                for (int i = 0; i < SLOTS; i++) {
                    Recipe x = slots[i];
                    s.line((i == slot() ? "§e> " : "§7  ") + (i + 1) + " §f" + x.name + " §7v" + x.version + " " + (x.type == null ? "" : x.type.label) + " §8" + x.summary());
                }
                s.line("§7CHANGE: §f" + (onFly() ? "ON THE FLY (running plants change at once)" : "STOPPED ONLY (running plants are skipped)") + "   §7MODE: §f" + (enforce() ? "ENFORCE" : "MONITOR"));
                s.button("s_slot", "SLOT >", Pg.GREY).button("dl", "DOWNLOAD", Pg.GREEN).button("ver", "VERIFY", Pg.BLUE).button("s_chg", onFly() ? "STOPPED ONLY" : "ON THE FLY", Pg.AMBER).button("s_enf", enforce() ? "MONITOR" : "ENFORCE", Pg.AMBER);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        NBTTagList l = new NBTTagList();
        for (Recipe r : slots) l.appendTag(r.write());
        t.setTag("rcp", l);
        NBTTagCompound g = new NBTTagCompound();
        for (Map.Entry<Long, String> e : given.entrySet()) g.setString(Long.toString(e.getKey()), e.getValue());
        t.setTag("given", g);
    }
    @Override
    protected void restore(NBTTagCompound t) {
        if (t.hasKey("rcp")) {
            NBTTagList l = t.getTagList("rcp", 10);
            for (int i = 0; i < Math.min(SLOTS, l.tagCount()); i++) slots[i] = Recipe.read(l.getCompoundTagAt(i));
        }
        given.clear();
        NBTTagCompound g = t.getCompoundTag("given");
        for (String k : g.getKeySet()) try { given.put(Long.parseLong(k), g.getString(k)); } catch (NumberFormatException ignored) { }
    }
}
