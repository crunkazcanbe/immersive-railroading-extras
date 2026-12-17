package com.dogpound.railmap.shop7.client;

import com.dogpound.railmap.client.gui.PrideFrame;
import com.dogpound.railmap.shop7.PacketShop7;
import com.dogpound.railmap.shop7.Vibration;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Vibration Analyzer's screen (#75): the spectrum the server measured (velocity or envelope) with the defect
 * frequency cursors, overall level and ISO zone, the analyzer's diagnosis, the trend of saved readings, and the
 * BOX / MEASURE / SAVE / RAISE JOB keys.
 */
public class GuiVibration extends GuiScreen {
    private NBTTagCompound d;
    private int mode;                       // 0 velocity, 1 envelope, 2 trend
    private final List<int[]> hits = new ArrayList<>();
    private final List<String> hitIds = new ArrayList<>();
    private static final String[] MODES = {"VELOCITY", "ENVELOPE", "TREND"};
    private static final int[] ZCOL = {0xFF30B050, 0xFFB0C030, 0xFFE09020, 0xFFE02020};
    private static final int[] CUR = {0xFFFFFFFF, 0xFFB0B0FF, 0xFFFF6060, 0xFFFFA040, 0xFF60FF60, 0xFF60D0FF};

    GuiVibration(NBTTagCompound d) { this.d = d; }

    void update(NBTTagCompound n) { d = n; }
    String unit() { return d.getString("unit"); }

    @Override public boolean doesGuiPauseGame() { return false; }

    void send(String op, int box) {
        NBTTagCompound t = new NBTTagCompound();
        t.setString("op", op); t.setString("unit", unit()); t.setInteger("box", box);
        if (PacketShop7.NET != null) PacketShop7.NET.sendToServer(new PacketShop7(t));
    }

    @Override
    public void drawScreen(int mx, int my, float pt) {
        PrideFrame f = PrideFrame.sized(width, height, 600, 340);
        float batt = d.getFloat("batt");
        f.draw(this, "Vibration Analyzer - " + d.getString("name"), String.format(Locale.ROOT, "%sBATT %.0f%%", batt < 15 ? "§c" : "§a", batt));
        hits.clear(); hitIds.clear();
        int box = d.getInteger("box"), boxes = Math.max(1, d.getInteger("boxes"));
        int px = f.cx, py = f.cy, pw = f.cw - 170, ph = f.ch - 64;
        PrideFrame.card(px, py, pw, ph, PrideFrame.BLUE);
        Gui.drawRect(px + 1, py + 1, px + pw - 1, py + ph - 1, 0xFF06100A);
        if (mode == 2) trend(px, py, pw, ph);
        else if (d.getBoolean("still") || !d.hasKey("vel")) {
            String s = d.getBoolean("still") ? d.getString("diag") : "No reading";
            List<String> l = fontRenderer.listFormattedStringToWidth("§e" + s, pw - 20);
            for (int i = 0; i < l.size(); i++) fontRenderer.drawStringWithShadow(l.get(i), px + 10, py + ph / 2 - 10 + i * 11, 0xFFFFFF);
        } else spectrum(px, py, pw, ph);
        // ---- right panel ----
        int rx = px + pw + 8, ry = py;
        double rms = d.getDouble("rms"), ge = d.getDouble("ge");
        int z = d.getInteger("zone");
        boolean ok = d.hasKey("vel") && !d.getBoolean("still");
        fontRenderer.drawStringWithShadow("§7Axlebox §f" + (box + 1) + " / " + boxes + "  §7(" + (box % 2 == 0 ? "left" : "right") + ", axle " + (box / 2 + 1) + ")", rx, ry, 0xFFFFFF); ry += 12;
        fontRenderer.drawStringWithShadow(String.format(Locale.ROOT, "§7Speed §f%.0f km/h%s", d.getDouble("kmh"), d.getBoolean("rig") ? " §b(rig)" : ""), rx, ry, 0xFFFFFF); ry += 12;
        if (ok) {
            fontRenderer.drawStringWithShadow(String.format(Locale.ROOT, "§7Shaft 1X §f%.2f Hz", d.getDouble("fr")), rx, ry, 0xFFFFFF); ry += 14;
            Gui.drawRect(rx, ry, rx + 160, ry + 26, ZCOL[z]);
            fontRenderer.drawStringWithShadow(String.format(Locale.ROOT, "%.2f mm/s RMS", rms), rx + 4, ry + 3, 0xFFFFFF);
            fontRenderer.drawStringWithShadow("ISO ZONE " + Vibration.ZONE_TXT[z], rx + 4, ry + 14, 0xFFFFFF);
            ry += 30;
            fontRenderer.drawStringWithShadow(String.format(Locale.ROOT, "§7Envelope §f%.2f gE", ge), rx, ry, 0xFFFFFF); ry += 14;
            for (String s : d.getString("diag").split(";")) {
                for (String l : fontRenderer.listFormattedStringToWidth((s.contains("DEFECT") ? "§c" : s.startsWith("NO") ? "§a" : "§e") + s, 160)) {
                    if (ry > py + ph - 10) break;
                    fontRenderer.drawStringWithShadow(l, rx, ry, 0xFFFFFF); ry += 10;
                }
                ry += 2;
            }
        }
        String msg = d.getString("msg");
        if (!msg.isEmpty()) fontRenderer.drawStringWithShadow(fontRenderer.trimStringToWidth(msg, f.cw), f.cx, py + ph + 4, 0xFFFFFF);
        // ---- keys ----
        String[][] keys = {{"boxm", "< BOX"}, {"boxp", "BOX >"}, {"m0", "VELOCITY"}, {"m1", "ENVELOPE"}, {"m2", "TREND"}, {"measure", "MEASURE"}, {"save", "SAVE"}, {"job", "RAISE JOB"}};
        int bw = (f.cw - 7 * 4) / 8, by = py + ph + 18;
        for (int i = 0; i < keys.length; i++) {
            int bx = f.cx + i * (bw + 4);
            int col = keys[i][0].startsWith("m") && keys[i][0].length() == 2 ? (keys[i][0].charAt(1) - '0' == mode ? 0xFF2050B0 : 0xFF505860)
                    : keys[i][0].equals("job") ? 0xFFB02020 : keys[i][0].equals("save") ? 0xFF1F8A3A : 0xFF505860;
            PrideFrame.button(bx, by, bw, 16, keys[i][1], col, mx, my);
            hits.add(new int[]{bx, by, bw, 16}); hitIds.add(keys[i][0]);
        }
        super.drawScreen(mx, my, pt);
    }

    private void spectrum(int px, int py, int pw, int ph) {
        int[] a = d.getIntArray(mode == 1 ? "env" : "vel");
        if (a.length == 0) return;
        double fmax = d.getDouble("fmax");
        double top = mode == 1 ? 1.0 : 2.0;
        for (int v : a) top = Math.max(top, v / 1000.0 * 1.15);
        int gx = px + 34, gy = py + 14, gw = pw - 44, gh = ph - 34;
        for (int k = 0; k <= 4; k++) {                                       // grid + y labels
            int y = gy + gh - gh * k / 4;
            Gui.drawRect(gx, y, gx + gw, y + 1, 0x30FFFFFF);
            fontRenderer.drawString(String.format(Locale.ROOT, "%.1f", top * k / 4), px + 3, y - 4, 0x90C090);
        }
        for (int k = 0; k <= 5; k++) {
            int x = gx + gw * k / 5;
            Gui.drawRect(x, gy, x + 1, gy + gh, 0x20FFFFFF);
            String s = String.format(Locale.ROOT, "%.0f", fmax * k / 5);
            fontRenderer.drawString(s, x - fontRenderer.getStringWidth(s) / 2, gy + gh + 3, 0x90C090);
        }
        fontRenderer.drawString(mode == 1 ? "gE" : "mm/s", px + 3, py + 3, 0x90C090);
        fontRenderer.drawString("Hz", gx + gw - 10, gy + gh + 12, 0x90C090);
        int n = a.length;
        for (int i = 1; i < n; i++) {
            int x0 = gx + gw * i / n, x1 = Math.max(x0 + 1, gx + gw * (i + 1) / n - 1);
            int h = (int) Math.min(gh, gh * (a[i] / 1000.0) / top);
            Gui.drawRect(x0, gy + gh - h, x1, gy + gh, mode == 1 ? 0xFF60B0FF : 0xFF40E070);
        }
        NBTTagList pl = d.getTagList("peaks", 8);
        for (int i = 0; i < pl.tagCount(); i++) {
            String[] p = pl.getStringTagAt(i).split("\\|");
            if (p.length < 4) continue;
            double fq = Double.parseDouble(p[0]);
            if (fq > fmax) continue;
            int x = gx + (int) (gw * fq / fmax);
            int col = CUR[i % CUR.length];
            for (int y = gy; y < gy + gh; y += 4) Gui.drawRect(x, y, x + 1, y + 2, col & 0x90FFFFFF);
            String lab = p[1] + String.format(Locale.ROOT, " %.1f", fq);
            fontRenderer.drawString(lab, Math.min(x + 2, gx + gw - fontRenderer.getStringWidth(lab)), gy + 2 + (i % 3) * 9, col);
        }
    }

    private void trend(int px, int py, int pw, int ph) {
        NBTTagList h = d.getTagList("hist", 8);
        fontRenderer.drawStringWithShadow("§7Saved readings (newest right) - mm/s RMS, bar per reading; zone limits 1.8 / 4.5 / 7.1", px + 6, py + 4, 0xFFFFFF);
        if (h.tagCount() == 0) { fontRenderer.drawStringWithShadow("§8No readings saved for this vehicle yet - MEASURE then SAVE", px + 6, py + 30, 0xFFFFFF); return; }
        int gx = px + 34, gy = py + 18, gw = pw - 44, gh = ph - 40;
        double top = 8;
        for (int i = 0; i < h.tagCount(); i++) top = Math.max(top, Double.parseDouble(h.getStringTagAt(i).split("\\|")[2]) * 1.1);
        for (double lim : new double[]{1.8, 4.5, 7.1}) {
            int y = gy + gh - (int) (gh * lim / top);
            Gui.drawRect(gx, y, gx + gw, y + 1, lim < 2 ? 0x8030B050 : lim < 5 ? 0x80E09020 : 0x80E02020);
            fontRenderer.drawString(String.format(Locale.ROOT, "%.1f", lim), px + 4, y - 4, 0x90C090);
        }
        int n = h.tagCount(), bw = Math.max(4, gw / Math.max(n, 8) - 4);
        for (int i = 0; i < n; i++) {
            String[] p = h.getStringTagAt(n - 1 - i).split("\\|");
            double r = Double.parseDouble(p[2]);
            int x = gx + i * (bw + 4);
            int bh = (int) (gh * r / top);
            Gui.drawRect(x, gy + gh - bh, x + bw, gy + gh, ZCOL[Vibration.zone(r)]);
            fontRenderer.drawString("D" + p[0], x, gy + gh + 3, 0x90C090);
            fontRenderer.drawString("B" + p[1], x, gy + gh - bh - 9, 0xFFFFFF);
        }
    }

    @Override
    protected void mouseClicked(int mx, int my, int button) throws java.io.IOException {
        super.mouseClicked(mx, my, button);
        for (int i = 0; i < hits.size(); i++) {
            int[] h = hits.get(i);
            if (mx < h[0] || my < h[1] || mx >= h[0] + h[2] || my >= h[1] + h[3]) continue;
            mc.getSoundHandler().playSound(net.minecraft.client.audio.PositionedSoundRecord.getMasterRecord(net.minecraft.init.SoundEvents.UI_BUTTON_CLICK, 1.2f));
            String id = hitIds.get(i);
            int box = d.getInteger("box"), boxes = Math.max(1, d.getInteger("boxes"));
            switch (id) {
                case "boxm" -> send("measure", Math.floorMod(box - 1, boxes));
                case "boxp" -> send("measure", (box + 1) % boxes);
                case "m0", "m1", "m2" -> mode = id.charAt(1) - '0';
                default -> send(id, box);
            }
            return;
        }
    }
}
