package com.dogpound.railmap.dcs7.client;

import com.dogpound.railmap.client.gui.PrideFrame;
import com.dogpound.railmap.dcs7.PacketDcs7;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.input.Mouse;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 7 E screens (DCS operator station, PID panel, recipe controller, batch sequencer, vision station, teach
 * pendant): tabbed pages the server fills (Pg) - a trend chart, a clickable process mimic, bars, text and buttons -
 * refreshed twice a second while open. Buttons whose id starts "hold:" repeat while the mouse is held (the pendant's
 * jog keys work only while you hold them, like the real enabling switch).
 */
public class GuiDcs7 extends GuiScreen {
    final BlockPos pos;
    final boolean pend;
    private NBTTagCompound d;
    private int page, tick;
    private String held;
    private final List<int[]> hits = new ArrayList<>();   // x, y, w, h, kind (0 tab, 1 button, 2 mimic box)
    private final List<String> hitIds = new ArrayList<>();

    GuiDcs7(BlockPos pos, NBTTagCompound d, boolean pend) { this.pos = pos; this.d = d; this.pend = pend; page = d.getInteger("page"); }

    void update(NBTTagCompound n) { d = n; if (n.hasKey("page")) page = n.getInteger("page"); }

    @Override public boolean doesGuiPauseGame() { return false; }

    private PacketDcs7 msg(String op) { PacketDcs7 m = PacketDcs7.of(op).pos(pos).num("page", page); if (pend) m.tag.setBoolean("pend", true); return m; }

    @Override
    public void updateScreen() {
        tick++;
        if (held != null) {
            if (!Mouse.isButtonDown(0)) { Dcs7Client.send(msg("act").str("a", held.replace("hold:", "rel:"))); held = null; }
            else if (tick % 3 == 0) Dcs7Client.send(msg("act").str("a", held));
        }
        if (tick % 10 == 0) Dcs7Client.send(msg("poll"));
        if (!pend && mc.player != null && mc.player.getDistanceSq(pos) > 14 * 14) mc.displayGuiScreen(null);
    }

    @Override
    public void drawScreen(int mx, int my, float pt) {
        PrideFrame f = PrideFrame.sized(width, height, 640, 380);
        f.draw(this, d.getString("title"), d.getString("right"));
        hits.clear(); hitIds.clear();
        NBTTagList tabs = d.getTagList("tabs", 8);
        int x = f.cx, y = f.cy;
        for (int i = 0; i < tabs.tagCount(); i++) {
            String s = tabs.getStringTagAt(i);
            int w = fontRenderer.getStringWidth(s) + 12;
            if (x + w > f.cx + f.cw && x > f.cx) { x = f.cx; y += 18; }      // R3: more tabs than one row holds (SCADA hub) - wrap
            PrideFrame.tile(x, y, w, 15, PrideFrame.RAINBOW[i % PrideFrame.RAINBOW.length], in(mx, my, x, y, w, 15), i == page);
            fontRenderer.drawStringWithShadow(s, x + 6, y + 4, 0xFFFFFF);
            hits.add(new int[]{x, y, w, 15, 0, i}); hitIds.add("");
            x += w + 3;
        }
        y += 19;
        NBTTagList btns = d.getTagList("buttons", 8);
        int cols = 5, rows = (btns.tagCount() + cols - 1) / cols;
        int bottom = f.y + f.h - 10 - rows * 18;
        NBTTagList pens = d.getTagList("pens", 10);
        NBTTagList boxes = d.getTagList("boxes", 8);
        if (pens.tagCount() > 0) { int h = boxes.tagCount() > 0 ? 90 : 120; chart(pens, f.cx, y, f.cw, h); y += h + 6; }
        if (boxes.tagCount() > 0) { int h = Math.max(60, Math.min(170, (bottom - y) * 2 / 3)); mimic(boxes, d.getTagList("pipes", 8), f.cx, y, f.cw, h, mx, my); y += h + 4; }
        NBTTagList bars = d.getTagList("bars", 8);
        for (int i = 0; i < bars.tagCount(); i++) {
            String[] b = bars.getStringTagAt(i).split("\\|", 5);
            if (b.length < 5) continue;
            double v = Double.parseDouble(b[1]), max = Math.max(1e-6, Double.parseDouble(b[2]));
            int col = 0xFF000000 | Integer.parseInt(b[3]);
            int half = i % 2, bw0 = (f.cw - 8) / 2, bx0 = f.cx + half * (bw0 + 8);
            fontRenderer.drawStringWithShadow("§7" + b[0], bx0, y + 2, 0xFFFFFF);
            int bx = bx0 + 70, bw = bw0 - 72;
            Gui.drawRect(bx, y, bx + bw, y + 11, 0x60000000);
            Gui.drawRect(bx, y, bx + (int) (bw * Math.max(0, Math.min(1, v / max))), y + 11, col);
            fontRenderer.drawStringWithShadow(fontRenderer.trimStringToWidth(b[4], bw - 4), bx + 3, y + 2, 0xFFFFFF);
            if (half == 1 || i == bars.tagCount() - 1) y += 14;
        }
        NBTTagList lines = d.getTagList("lines", 8);
        if (lines.tagCount() > 0 && bottom - y > 14) {
            PrideFrame.card(f.cx, y, f.cw, bottom - y - 4, PrideFrame.BLUE);
            int ly = y + 3;
            for (int i = 0; i < lines.tagCount() && ly < bottom - 14; i++) {
                fontRenderer.drawStringWithShadow(fontRenderer.trimStringToWidth(lines.getStringTagAt(i), f.cw - 8), f.cx + 4, ly, 0xFFFFFF);
                ly += 10;
            }
        }
        int bw = (f.cw - (cols - 1) * 4) / cols;
        for (int i = 0; i < btns.tagCount(); i++) {
            String[] b = btns.getStringTagAt(i).split("\\|", 3);
            if (b.length < 3) continue;
            int bx = f.cx + (i % cols) * (bw + 4), by = bottom + (i / cols) * 18;
            boolean on = b[0].equals(held);
            PrideFrame.button(bx, by, bw, 15, b[1], 0xFF000000 | (on ? 0xFFFFFF & PrideFrame.brighten(Integer.parseInt(b[2])) : Integer.parseInt(b[2])), mx, my);
            hits.add(new int[]{bx, by, bw, 15, 1, i}); hitIds.add(b[0]);
        }
        super.drawScreen(mx, my, pt);
    }

    /** the trend: grid, each pen scaled to its own lo..hi, its setpoint dashed, the legend with the live value */
    private void chart(NBTTagList pens, int x, int y, int w, int h) {
        Gui.drawRect(x, y, x + w, y + h, 0xE0060A08);
        for (int k = 1; k < 4; k++) Gui.drawRect(x, y + h * k / 4, x + w, y + h * k / 4 + 1, 0x30FFFFFF);
        for (int k = 1; k < 6; k++) Gui.drawRect(x + w * k / 6, y, x + w * k / 6 + 1, y + h, 0x20FFFFFF);
        int lx = x + 4;
        for (int i = 0; i < pens.tagCount(); i++) {
            NBTTagCompound p = pens.getCompoundTagAt(i);
            int c = 0xFF000000 | p.getInteger("c");
            double lo = p.getDouble("lo"), hi = p.getDouble("hi"), sp = p.getDouble("sp");
            if (hi <= lo) hi = lo + 1;
            int[] a = p.getIntArray("d");
            if (!Double.isNaN(sp)) {
                int sy = y + h - 1 - (int) ((h - 2) * clamp((sp - lo) / (hi - lo)));
                for (int sx = x; sx < x + w; sx += 6) Gui.drawRect(sx, sy, sx + 3, sy + 1, c & 0xA0FFFFFF);
            }
            int prevY = -1;
            for (int k = 0; k < a.length; k++) {
                float v = Float.intBitsToFloat(a[k]);
                if (Float.isNaN(v)) { prevY = -1; continue; }
                int px = x + (a.length < 2 ? 0 : (int) ((long) (w - 1) * k / (a.length - 1)));
                int py = y + h - 1 - (int) ((h - 2) * clamp((v - lo) / (hi - lo)));
                if (prevY >= 0) Gui.drawRect(px - 1, Math.min(prevY, py), px + 1, Math.max(prevY, py) + 1, c);
                else Gui.drawRect(px, py, px + 1, py + 1, c);
                prevY = py;
            }
            float last = a.length == 0 ? Float.NaN : Float.intBitsToFloat(a[a.length - 1]);
            String leg = p.getString("l") + (Float.isNaN(last) ? "" : " " + fmt(last)) + " [" + fmt(lo) + "-" + fmt(hi) + "]";
            fontRenderer.drawStringWithShadow(leg, lx, y + 3, c);
            lx += fontRenderer.getStringWidth(leg) + 10;
        }
        String span = d.getString("span");
        if (!span.isEmpty()) fontRenderer.drawStringWithShadow("§8" + span, x + w - fontRenderer.getStringWidth(span) - 4, y + h - 10, 0xFFFFFF);
    }

    private void mimic(NBTTagList boxes, NBTTagList pipes, int x, int y, int w, int h, int mx, int my) {
        Gui.drawRect(x, y, x + w, y + h, 0xE0101418);
        double sx = w / 100.0, sy = h / 50.0;
        for (int i = 0; i < pipes.tagCount(); i++) {
            String[] p = pipes.getStringTagAt(i).split("\\|");
            if (p.length < 6) continue;
            int x1 = x + (int) (Double.parseDouble(p[0]) * sx), y1 = y + (int) (Double.parseDouble(p[1]) * sy), x2 = x + (int) (Double.parseDouble(p[2]) * sx), y2 = y + (int) (Double.parseDouble(p[3]) * sy);
            int c = 0xFF000000 | Integer.parseInt(p[4]);
            boolean flow = p[5].equals("1");
            Gui.drawRect(Math.min(x1, x2), y1 - 1, Math.max(x1, x2) + 1, y1 + 2, c);           // horizontal run, then vertical
            Gui.drawRect(x2 - 1, Math.min(y1, y2), x2 + 2, Math.max(y1, y2) + 1, c);
            if (flow) {
                int len = Math.abs(x2 - x1), ph = (tick * 2) % 8;
                for (int k = ph; k < len; k += 8) { int fx = x1 < x2 ? x1 + k : x1 - k; Gui.drawRect(fx, y1, fx + 2, y1 + 1, 0xFFFFFFFF); }
            }
        }
        for (int i = 0; i < boxes.tagCount(); i++) {
            String[] b = boxes.getStringTagAt(i).split("\\|", 7);
            if (b.length < 7) continue;
            int bx = x + (int) (Double.parseDouble(b[0]) * sx), by = y + (int) (Double.parseDouble(b[1]) * sy);
            int bw = Math.max(4, (int) (Double.parseDouble(b[2]) * sx)), bh = Math.max(4, (int) (Double.parseDouble(b[3]) * sy));
            int c = 0xFF000000 | Integer.parseInt(b[4]);
            boolean hov = !b[6].isEmpty() && in(mx, my, bx, by, bw, bh);
            Gui.drawRect(bx - 1, by - 1, bx + bw + 1, by + bh + 1, hov ? 0xFFFFFFFF : 0xFF000000);
            Gui.drawRect(bx, by, bx + bw, by + bh, c);
            String[] ls = b[5].split("/");
            for (int k = 0; k < ls.length; k++) {
                String s = fontRenderer.trimStringToWidth(ls[k], bw - 2);
                fontRenderer.drawStringWithShadow(s, bx + (bw - fontRenderer.getStringWidth(s)) / 2, by + 2 + k * 9, 0xFFFFFF);
            }
            if (!b[6].isEmpty()) { hits.add(new int[]{bx, by, bw, bh, 2, i}); hitIds.add(b[6]); }
        }
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
    private static String fmt(double v) { return Math.abs(v) >= 100 ? String.valueOf(Math.round(v)) : String.format(java.util.Locale.ROOT, "%.2f", v); }
    static boolean in(int mx, int my, int x, int y, int w, int h) { return mx >= x && my >= y && mx < x + w && my < y + h; }

    @Override
    protected void mouseClicked(int mx, int my, int button) throws java.io.IOException {
        super.mouseClicked(mx, my, button);
        for (int i = hits.size() - 1; i >= 0; i--) {
            int[] h = hits.get(i);
            if (!in(mx, my, h[0], h[1], h[2], h[3])) continue;
            mc.getSoundHandler().playSound(net.minecraft.client.audio.PositionedSoundRecord.getMasterRecord(net.minecraft.init.SoundEvents.UI_BUTTON_CLICK, 1f));
            if (h[4] == 0) { page = h[5]; Dcs7Client.send(msg("poll")); return; }
            String id = hitIds.get(i);
            boolean alt = button == 1 || isShiftKeyDown();                    // right-click / shift: the other way (a knob back, one FINE jog step)
            if (id.startsWith("hold:") && !alt) held = id;
            Dcs7Client.send(msg("act").str("a", alt ? "alt:" + id : id));
            return;
        }
    }

    @Override public void onGuiClosed() { if (held != null) Dcs7Client.send(msg("act").str("a", held.replace("hold:", "rel:"))); }
}
