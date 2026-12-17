package com.dogpound.railmap.program;

import com.dogpound.railmap.api.Expr;
import com.dogpound.railmap.controls.Layout;
import com.dogpound.railmap.controls.Surface;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.safety.SafetyTile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Touch Screen (her 12-10 ask: "screens: custom, touch, choose what info shows"). One block on the wall that draws a
 * screen up to 4 x 3 blocks (to the right and up, over the wall), laid out on a 4-pixel grid with widgets the player
 * places in its editor (sneak + right-click with an empty hand): text, a value (any expression: variables, channels,
 * @x,y,z.key machine readings, trains ...), a dial, a lamp, and touch buttons (momentary or toggle) that drive a variable
 * or a channel - which the Logic Controllers, rule cards and panels read. 12 V gear: dark without its supply.
 */
public class TileTouchScreen extends SafetyTile {
    public enum Kind { TEXT, VALUE, DIAL, LAMP, BUTTON, TOGGLE }
    public static final int[] COLOURS = {0x7cf29a, 0xffb020, 0xff4040, 0x5bcefa, 0xf5a9b8, 0xf0f0f0, 0xc08cff, 0x30e060};

    public static final class W {
        public Kind kind = Kind.TEXT;
        public int x, y, w = 4, h = 1, col;
        public String cap = "", src = "";
        public double max = 100;

        NBTTagCompound write() {
            NBTTagCompound t = new NBTTagCompound();
            t.setString("k", kind.name()); t.setInteger("x", x); t.setInteger("y", y); t.setInteger("w", w); t.setInteger("h", h);
            t.setInteger("c", col); t.setString("cap", cap); t.setString("src", src); t.setDouble("max", max);
            return t;
        }

        static W read(NBTTagCompound t) {
            W o = new W();
            try { o.kind = Kind.valueOf(t.getString("k")); } catch (RuntimeException e) { o.kind = Kind.TEXT; }
            o.x = t.getInteger("x"); o.y = t.getInteger("y"); o.w = Math.max(1, t.getInteger("w")); o.h = Math.max(1, t.getInteger("h"));
            o.col = t.getInteger("c"); o.cap = t.getString("cap"); o.src = t.getString("src"); o.max = t.hasKey("max") ? t.getDouble("max") : 100;
            return o;
        }
    }

    public int sw = 2, sh = 1;
    public String title = "";
    public final List<W> ws = new ArrayList<>();
    private int ver;
    private transient Layout cached;
    private transient int cachedVer = -1;
    private final long[] pulseUntil = new long[64];

    public TileTouchScreen() { defaults(); }

    public static final int CELL = 4;   // px per grid cell (nominal: the layout squeezes it inside the bezel)
    static final double MARGIN = 0.9;   // px of bezel round the live area
    public int cols() { return sw * 16 / CELL; }
    public int rows() { return sh * 16 / CELL; }

    @Override public String wiredName() { return "Touch Screen" + (title.isEmpty() ? "" : " " + title); }
    @Override public String gearState() { return ws.size() + " widgets"; }

    // ---- the layout the controls renderer draws and the click hit-test uses ------------------------------------------
    @Override
    public Layout layout() {
        if (cached != null && cachedVer == ver) return cached;
        double face = 14.35, W = sw * 16, H = sh * 16;
        Panel p = new Panel(title, 0, 0, W, H, face, 0x050706);
        for (int i = 0; i < ws.size(); i++) {
            W o = ws.get(i);
            // 12-10: the grid is laid inside the bezel (MARGIN px all round), so a widget on the last column / row
            // (the default LIGHTS button) no longer runs onto the frame
            double cw = (W - 2 * MARGIN) / cols(), chh = (H - 2 * MARGIN) / rows();
            int gx = Math.max(0, Math.min(cols() - 1, o.x)), gy = Math.max(0, Math.min(rows() - 1, o.y));
            int gw = Math.max(1, Math.min(cols() - gx, o.w)), gh = Math.max(1, Math.min(rows() - gy, o.h));
            double u0 = MARGIN + gx * cw, uw = gw * cw, vh = gh * chh, vtop = H - MARGIN - gy * chh, uc = u0 + uw / 2, vc = vtop - vh / 2;
            int col = COLOURS[Math.floorMod(o.col, COLOURS.length)];
            String id = "w" + i;
            switch (o.kind) {
                case TEXT: case VALUE: add(p, id, Panel.T.DIGITS, uc, vc, uw - 0.6, Math.min(vh * 0.7, 2.4), col, "", "%s"); break;
                case DIAL: {
                    double d = Math.min(uw, vh - 1.4) - 0.4;
                    Panel.C g = add(p, id, Panel.T.GAUGE, uc, vtop - 0.2 - d / 2, d, d, 0xf2f0e6, "", null);
                    g.max = 100;
                    add(p, id + "c", Panel.T.DIGITS, uc, vtop - vh + 0.7, uw - 0.4, 0.9, col, "", "%s");
                    break;
                }
                case LAMP: {
                    double d = Math.min(vh, 4) * 0.7;
                    add(p, id, Panel.T.LAMP, u0 + d / 2 + 0.4, vc, d, d, col, "", null);
                    add(p, id + "c", Panel.T.DIGITS, u0 + d + 0.8 + (uw - d - 1.2) / 2, vc, uw - d - 1.2, Math.min(vh * 0.6, 1.6), 0xf0f0f0, "", "%s");
                    break;
                }
                default:                                                       // touch buttons: a lettered backlit tile + the touch zone
                    add(p, id + "t", Panel.T.TILE, uc, vc, uw - 0.5, vh - 0.5, col, o.cap.isEmpty() ? (o.kind == Kind.TOGGLE ? "ON/OFF" : "PUSH") : o.cap, null);
                    add(p, id, Panel.T.ZONE, uc, vc, uw - 0.5, vh - 0.5, 0, "", null);
            }
        }
        cached = Layout.build(Collections.singletonList(new Surface("north", 0, 0, true, p)), title);
        cachedVer = ver;
        return cached;
    }

    private static Panel.C add(Panel p, String id, Panel.T t, double u, double v, double w, double h, int col, String label, String fmt) {
        Panel.C c = new Panel.C(id, t, u, v, Math.max(0.3, w), Math.max(0.3, h), col, label);
        if (fmt != null) c.fmt = fmt;
        return p.add(c);
    }

    // ---- what the widgets show -----------------------------------------------------------------------------------------
    @Override
    protected void serverTick() {
        long now = world.getTotalWorldTime();
        ProgramData pd = ProgramData.get(world);
        for (int i = 0; i < ws.size() && i < pulseUntil.length; i++)
            if (pulseUntil[i] != 0 && now >= pulseUntil[i]) { pulseUntil[i] = 0; drive(pd, ws.get(i).src, 0); }
        if (age % 5 != 2) return;
        for (int i = 0; i < ws.size(); i++) {
            W o = ws.get(i);
            String id = "w" + i;
            switch (o.kind) {
                case TEXT: text(id, o.cap); break;
                case VALUE: text(id, (o.cap.isEmpty() ? "" : o.cap + " ") + Expr.fmt(val(o.src))); break;
                case DIAL: { double v = val(o.src); put(id, (int) Math.round(Math.max(0, Math.min(100, v * 100 / Math.max(1e-9, o.max))))); text(id + "c", (o.cap.isEmpty() ? "" : o.cap + " ") + Expr.fmt(v)); break; }
                case LAMP: put(id, Math.abs(val(o.src)) > 1e-9); text(id + "c", o.cap); break;
                default: put(id + "t", (o.kind == Kind.BUTTON ? pulseUntil.length > i && pulseUntil[i] != 0 : Math.abs(val(o.src)) > 1e-9) ? 2 : 0);
            }
        }
    }

    private double val(String src) { return src.trim().isEmpty() ? 0 : Expr.eval(world, src, null); }

    /** a touch button's target: "ch12" = channel 12, anything else = a program variable */
    private static void drive(ProgramData pd, String src, double v) {
        String s = src.trim();
        if (s.isEmpty()) return;
        if (s.toLowerCase().matches("ch\\d{1,2}")) pd.setChannel(Integer.parseInt(s.substring(2)), v != 0);
        else if (s.matches("[A-Za-z_][A-Za-z0-9_.]*")) pd.setVar(s, v);
    }

    @Override
    public String controlPress(String id, EntityPlayer who) {
        if (!id.startsWith("w")) return "§7";
        int i;
        try { i = Integer.parseInt(id.substring(1)); } catch (NumberFormatException e) { return "§7"; }
        if (i < 0 || i >= ws.size()) return "§7";
        if (!powered()) return "§cScreen dark - no 12 V";
        W o = ws.get(i);
        ProgramData pd = ProgramData.get(world);
        if (o.src.trim().isEmpty()) return "§7This button has no target yet (sneak + right-click the screen: Target = a variable or chN)";
        if (o.kind == Kind.BUTTON) { drive(pd, o.src, 1); if (i < pulseUntil.length) pulseUntil[i] = world.getTotalWorldTime() + 10; return "§e" + (o.cap.isEmpty() ? o.src : o.cap); }
        if (o.kind == Kind.TOGGLE) { boolean on = Math.abs(val(o.src)) > 1e-9; drive(pd, o.src, on ? 0 : 1); return "§e" + (o.cap.isEmpty() ? o.src : o.cap) + (on ? " OFF" : " ON"); }
        return "§7" + o.cap;
    }

    // ---- editor ----------------------------------------------------------------------------------------------------------
    public NBTTagCompound config() {
        NBTTagCompound t = new NBTTagCompound();
        t.setInteger("sw", sw); t.setInteger("sh", sh); t.setString("title", title);
        NBTTagList l = new NBTTagList();
        for (W o : ws) l.appendTag(o.write());
        t.setTag("ws", l);
        return t;
    }

    public void readConfig(NBTTagCompound t) {
        sw = Math.max(1, Math.min(4, t.hasKey("sw") ? t.getInteger("sw") : 2));
        sh = Math.max(1, Math.min(3, t.hasKey("sh") ? t.getInteger("sh") : 1));
        title = t.getString("title");
        ws.clear();
        NBTTagList l = t.getTagList("ws", 10);
        for (int i = 0; i < l.tagCount() && ws.size() < 48; i++) {
            W o = W.read(l.getCompoundTagAt(i));
            o.w = Math.min(o.w, cols()); o.h = Math.min(o.h, rows());
            o.x = Math.max(0, Math.min(cols() - o.w, o.x)); o.y = Math.max(0, Math.min(rows() - o.h, o.y));
            ws.add(o);
        }
        ver++;
    }

    public void applyConfig(NBTTagCompound t) { readConfig(t); controlsChanged(); }

    @Override protected void save(NBTTagCompound t) { t.setTag("screen", config()); }
    @Override protected void load(NBTTagCompound t) { if (t.hasKey("screen")) readConfig(t.getCompoundTag("screen")); }

    /** a fresh screen shows how it works */
    private void defaults() {
        sw = 2; sh = 1; title = "";
        ws.clear();
        W a = new W(); a.kind = Kind.TEXT; a.cap = "TOUCH SCREEN"; a.w = 8; a.h = 1; ws.add(a);
        W b = new W(); b.kind = Kind.VALUE; b.cap = "TRAINS"; b.src = "trains"; b.y = 1; b.w = 5; b.h = 1; b.col = 1; ws.add(b);
        W c = new W(); c.kind = Kind.TOGGLE; c.cap = "LIGHTS"; c.src = "lights"; c.x = 5; c.y = 1; c.w = 3; c.h = 2; c.col = 7; ws.add(c);
        W d = new W(); d.kind = Kind.TEXT; d.cap = "SNEAK+CLICK: EDIT"; d.y = 3; d.w = 8; d.h = 1; d.col = 5; ws.add(d);
        ver++;
    }
}
