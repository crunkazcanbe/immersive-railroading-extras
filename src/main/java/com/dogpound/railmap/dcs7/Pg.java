package com.dogpound.railmap.dcs7;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

/**
 * One page of a batch 7 E screen (GuiDcs7): tabs, a trend chart (several pens on one time axis, each with its own
 * scale, an optional setpoint line), a process mimic (boxes + pipes, the boxes clickable), bar graphs, text lines and
 * buttons. The server builds it; the client only draws it and sends clicks back.
 */
public final class Pg {
    private final NBTTagCompound t = new NBTTagCompound();
    private final NBTTagList tabs = new NBTTagList(), lines = new NBTTagList(), bars = new NBTTagList(), buttons = new NBTTagList(),
            pens = new NBTTagList(), boxes = new NBTTagList(), pipes = new NBTTagList();

    public Pg(String title, String right, int page, String... tabNames) {
        t.setString("title", title);
        t.setString("right", right == null ? "" : right);
        t.setInteger("page", page);
        for (String s : tabNames) tabs.appendTag(new NBTTagString(s));
    }

    public Pg line(String s) { lines.appendTag(new NBTTagString(s)); return this; }
    public Pg bar(String label, double v, double max, int rgb, String text) { bars.appendTag(new NBTTagString(label + "|" + v + "|" + max + "|" + rgb + "|" + text)); return this; }
    public Pg button(String id, String label, int rgb) { buttons.appendTag(new NBTTagString(id + "|" + label + "|" + rgb)); return this; }

    /** a trend pen: samples oldest first, drawn between lo and hi; sp = a dashed setpoint line (NaN = none) */
    public Pg pen(String label, int rgb, double lo, double hi, double sp, float[] samples) {
        NBTTagCompound p = new NBTTagCompound();
        p.setString("l", label); p.setInteger("c", rgb); p.setDouble("lo", lo); p.setDouble("hi", hi); p.setDouble("sp", sp);
        int[] a = new int[samples.length];
        for (int i = 0; i < a.length; i++) a[i] = Float.floatToIntBits(samples[i]);
        p.setTag("d", new NBTTagIntArray(a));
        pens.appendTag(p);
        return this;
    }

    /** the trend's time span label (e.g. "last 2 min") */
    public Pg span(String s) { t.setString("span", s); return this; }

    /** a mimic box on a 100 x 50 canvas: click id (empty = not clickable) */
    public Pg box(double x, double y, double w, double h, int rgb, String label, String id) { boxes.appendTag(new NBTTagString(x + "|" + y + "|" + w + "|" + h + "|" + rgb + "|" + label + "|" + id)); return this; }
    /** a pipe / conveyor between two points of the mimic; flowing = animated */
    public Pg pipe(double x1, double y1, double x2, double y2, int rgb, boolean flowing) { pipes.appendTag(new NBTTagString(x1 + "|" + y1 + "|" + x2 + "|" + y2 + "|" + rgb + "|" + (flowing ? 1 : 0))); return this; }

    public NBTTagCompound build() {
        t.setTag("tabs", tabs); t.setTag("lines", lines); t.setTag("bars", bars); t.setTag("buttons", buttons);
        t.setTag("pens", pens); t.setTag("boxes", boxes); t.setTag("pipes", pipes);
        return t;
    }

    public static final int GREEN = 0x1F8A3A, RED = 0xB02020, AMBER = 0xC08010, BLUE = 0x2050B0, GREY = 0x505860, CYAN = 0x20A0C0, WHITE = 0xE0E0E0, PURPLE = 0x7040B0;
}
