package com.dogpound.railmap.big7;

import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.wire.IWiredGear;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Control Desk Builder module (batch 7 #115): one interchangeable desk section. Place modules in a straight row beside a
 * Desk Builder Controller (the head with the 12 V terminal) - they plug into its desk bus and take their power and
 * MASTER enable from it. Each control on a module BINDS to a control of any machine: pick the machine with the Signal
 * Wrench, then wrench-click the module control; wrench-click again to step to the machine's next fitting control.
 * <ul>
 *   <li>SCREEN - two display lines: the bound machine's state and its bound display / reading;</li>
 *   <li>BUTTON BANK - four push buttons, each with a lamp showing what it drives;</li>
 *   <li>ROTARY ENCODERS - two knobs: a turn steps the bound selector, the knob shows its position;</li>
 *   <li>KEY SWITCH - a key that works the bound key / switch, with an ENABLED lamp;</li>
 *   <li>GAUGES - two dials and a readout, each reading the bound gauge / meter scaled to its full scale;</li>
 *   <li>JOYSTICK - a joystick (forward / back works the bound lever or selector) and two thumb buttons.</li>
 * </ul>
 * Everything goes through the machine's own control code (IControlled.operate), so its interlocks, keys, 12 V and
 * permits still apply - the desk can never do what the machine would refuse.
 */
public class TileDeskModule extends P7Tile {
    public static final String[] TYPES = {"screen", "buttons", "encoder", "key", "gauge", "joystick"};
    /** the bindable controls of each module type */
    static final String[][] SLOTS = {{"t1", "t2"}, {"b1", "b2", "b3", "b4"}, {"e1", "e2"}, {"k_1"}, {"g1", "g2"}, {"j1", "u1", "u2"}};

    final int type;
    final Map<String, long[]> bind = new HashMap<>();      // slot -> {target pos}
    final Map<String, String> bindId = new HashMap<>();    // slot -> the target's control id
    long head = Long.MIN_VALUE;

    public TileDeskModule(int type) { super(null); this.type = type; }
    public TileDeskModule() { this(0); }

    @Override public String wiredName() { return "Desk module (" + TYPES[type] + ") " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return headTile() == null ? "not on a desk - place it in a row with a Desk Builder Controller" : !powered() ? "desk dark" : bind.size() + " of " + SLOTS[type].length + " bound"; }

    /** power and MASTER come over the desk bus from the controller */
    @Override public boolean powered() { TileDeskHead h = headTile(); return h != null && h.powered(); }
    @Override public int wiredLamp() { return powered() ? 1 : 3; }
    boolean enabled() { TileDeskHead h = headTile(); return h != null && h.powered() && h.master(); }

    TileDeskHead headTile() {
        if (world == null || head == Long.MIN_VALUE) return null;
        BlockPos h = BlockPos.fromLong(head);
        return world.isBlockLoaded(h) && world.getTileEntity(h) instanceof TileDeskHead t && !t.isInvalid() ? t : null;
    }

    /** walk the row both ways along the desk front through modules to a controller */
    void findHead() {
        EnumFacing f = controlFacing().rotateY();
        long found = Long.MIN_VALUE;
        for (EnumFacing d : new EnumFacing[]{f, f.getOpposite()}) {
            BlockPos p = pos;
            for (int i = 0; i < Big7Config.deskRow && found == Long.MIN_VALUE; i++) {
                p = p.offset(d);
                TileEntity t = world.getTileEntity(p);
                if (t instanceof TileDeskHead) found = p.toLong();
                else if (!(t instanceof TileDeskModule)) break;
            }
        }
        if (found != head) { head = found; controlsChanged(); }
    }

    // ---- binding -----------------------------------------------------------------------------------------------------------
    static boolean fits(String slot, Panel.T t) {
        switch (slot.charAt(0)) {
            case 't': return t == Panel.T.DIGITS || t == Panel.T.GAUGE || t == Panel.T.LAMP;
            case 'g': return t == Panel.T.GAUGE || t == Panel.T.DIGITS;
            case 'e': return t == Panel.T.SELECTOR;
            case 'k': return t == Panel.T.KEY || t == Panel.T.SELECTOR || t == Panel.T.LEVER;
            case 'j': return t == Panel.T.LEVER || t == Panel.T.SELECTOR || t == Panel.T.PULL;
            default: return t == Panel.T.PUSH || t == Panel.T.MUSHROOM || t == Panel.T.SELECTOR || t == Panel.T.KEY || t == Panel.T.LEVER;
        }
    }

    /** the next control of the machine that fits the slot after `after` (null = the first) */
    static Panel.C nextFit(IControlled m, String slot, String after) {
        List<Panel.C> all = new ArrayList<>(m.layout().all.cs);
        List<Panel.C> fit = new ArrayList<>();
        for (Panel.C c : all) if (!c.id.isEmpty() && fits(slot, c.t)) fit.add(c);
        if (fit.isEmpty()) return null;
        for (int i = 0; i < fit.size(); i++) if (fit.get(i).id.equals(after)) return fit.get((i + 1) % fit.size());
        return fit.get(0);
    }

    static String lbl(Panel.C c) { return (c.label.isEmpty() ? c.id : c.label.replace("|", " ")).toUpperCase(Locale.ROOT); }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!Arrays.asList(SLOTS[type]).contains(control)) return null;
        if (pick.equals(pos)) return "§cA module can't drive itself";
        if (pick.distanceSq(pos) > (double) Big7Config.bindRange * Big7Config.bindRange) return "§cThat machine is more than " + Big7Config.bindRange + " blocks away";
        if (!(world.getTileEntity(pick) instanceof IControlled m) || m.layout().isEmpty()) return "§cThat has no working controls to bind";
        long[] old = bind.get(control);
        Panel.C c = nextFit(m, control, old != null && old[0] == pick.toLong() ? bindId.get(control) : null);
        if (c == null) return "§cThat machine has no control a " + control.toUpperCase(Locale.ROOT) + " can drive / read";
        bind.put(control, new long[]{pick.toLong()}); bindId.put(control, c.id);
        String name = m instanceof IWiredGear g ? g.wiredName() : world.getBlockState(pick).getBlock().getLocalizedName();
        event(control.toUpperCase(Locale.ROOT) + " bound to " + name + " / " + lbl(c) + " by " + who(who));
        controlsChanged();
        return "§a" + control.toUpperCase(Locale.ROOT) + " -> " + name + " : " + lbl(c) + " §7(wrench-click again for the next control)";
    }

    IControlled target(String slot) {
        long[] b = bind.get(slot);
        if (b == null) return null;
        BlockPos p = BlockPos.fromLong(b[0]);
        return world.isBlockLoaded(p) && world.getTileEntity(p) instanceof IControlled m && !((TileEntity) m).isInvalid() ? m : null;
    }

    /** the bound control's value scaled 0..100 of its full scale */
    int pct(String slot) {
        IControlled m = target(slot);
        if (m == null) return 0;
        Panel.C c = m.layout().control(bindId.get(slot));
        if (c == null) return 0;
        int v = m.controlValue(c.id);
        int full = c.t == Panel.T.GAUGE ? Math.max(1, c.max) : c.t == Panel.T.LAMP ? 1 : Math.max(1, c.max);
        return (int) Math.max(0, Math.min(100, Math.round(v * 100.0 / full)));
    }

    String reading(String slot) {
        IControlled m = target(slot);
        if (m == null) return bind.containsKey(slot) ? "NO COMMS" : "UNBOUND";
        Panel.C c = m.layout().control(bindId.get(slot));
        if (c == null) return "?";
        String txt = m.ptext(c.id);
        if (!txt.isEmpty()) return lbl(c) + " " + txt;
        int v = m.controlValue(c.id);
        if (c.positions.length > 0) return lbl(c) + " " + IControlled.pos(c, v);
        return lbl(c) + " " + v;
    }

    // ---- live ---------------------------------------------------------------------------------------------------------------
    @Override
    protected void serverTick() {
        if (age % 40 == 11) findHead();
        if (age % 10 != 3) return;
        boolean on = enabled();
        put("pwr", powered());
        switch (type) {
            case 0 -> {
                IControlled m = target("t1");
                text("d1", on ? m instanceof IWiredGear g ? (g.wiredName() + ": " + g.gearState()).toUpperCase(Locale.ROOT) : reading("t1") : "");
                text("d2", on ? reading("t1") : "");
                text("d3", on ? reading("t2") : "");
            }
            case 1 -> { for (int i = 1; i <= 4; i++) put("l" + i, on && pct("b" + i) > 0); }
            case 2 -> { for (int i = 1; i <= 2; i++) { text("d" + i, on ? reading("e" + i) : ""); put("l" + i, on && target("e" + i) != null); } }
            case 3 -> { put("en", on && target("k_1") != null); text("d1", on ? reading("k_1") : ""); }
            case 4 -> { put("gv1", on ? pct("g1") : 0); put("gv2", on ? pct("g2") : 0); text("d1", on ? reading("g1") : ""); text("d2", on ? reading("g2") : ""); }
            default -> { text("d1", on ? reading("j1") : ""); put("l1", on && target("j1") != null); }
        }
        put("bnd", on && !bind.isEmpty());
    }

    @Override
    public int controlValue(String id) {
        // knobs, keys and the joystick show where the bound machine control really is
        if ((type == 2 && id.startsWith("e") || type == 3 && id.equals("k_1") || type == 5 && id.equals("j1")) && target(id) != null)
            return Math.max(0, target(id).controlValue(bindId.get(id)));
        return super.controlValue(id);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("test")) return lampTest();
        if (!Arrays.asList(SLOTS[type]).contains(id)) return null;
        if (!powered()) return "§cDesk dark - no 12 V at the controller";
        if (!enabled()) return "§eThe desk MASTER key is OFF";
        if (id.startsWith("t") || id.startsWith("g")) return "§7" + reading(id);
        IControlled m = target(id);
        if (m == null) return bind.containsKey(id) ? "§cBound machine not reachable (chunk not loaded / removed)" : "§7Unbound: Signal Wrench a machine, then wrench-click this control";
        String r = IControlled.operate(m, bindId.get(id), p);
        TileDeskHead h = headTile();
        if (h != null) h.log(TYPES[type].toUpperCase(Locale.ROOT) + " " + id.toUpperCase(Locale.ROOT) + " -> " + reading(id) + " (" + who(p) + ")");
        return r;
    }

    @Override public String screenAction(EntityPlayer p, int page, String a) { return controlPress(a, p); }
    @Override public NBTTagCompound screen(EntityPlayer p, int page) { TileDeskHead h = headTile(); return h != null ? h.screen(p, page) : new com.dogpound.railmap.ops6.Scr("Desk module", "§cNO CONTROLLER", 0, "INFO").line("§7Place it in a row with a Desk Builder Controller").build(); }

    @Override protected void store(NBTTagCompound t) {
        t.setLong("head", head);
        NBTTagCompound b = new NBTTagCompound();
        for (Map.Entry<String, long[]> e : bind.entrySet()) { b.setLong(e.getKey(), e.getValue()[0]); b.setString(e.getKey() + "#", bindId.getOrDefault(e.getKey(), "")); }
        t.setTag("bind", b);
    }
    @Override protected void restore(NBTTagCompound t) {
        head = t.hasKey("head") ? t.getLong("head") : Long.MIN_VALUE;
        bind.clear(); bindId.clear();
        NBTTagCompound b = t.getCompoundTag("bind");
        for (String s : SLOTS[type]) if (b.hasKey(s)) { bind.put(s, new long[]{b.getLong(s)}); bindId.put(s, b.getString(s + "#")); }
    }

    // one class per module block (the tile registry needs a class each so a module keeps its type after a reload)
    public static class Screen extends TileDeskModule { public Screen() { super(0); } }
    public static class Buttons extends TileDeskModule { public Buttons() { super(1); } }
    public static class Encoder extends TileDeskModule { public Encoder() { super(2); } }
    public static class Key extends TileDeskModule { public Key() { super(3); } }
    public static class Gauge extends TileDeskModule { public Gauge() { super(4); } }
    public static class Joystick extends TileDeskModule { public Joystick() { super(5); } }
}
