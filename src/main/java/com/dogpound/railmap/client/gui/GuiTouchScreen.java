package com.dogpound.railmap.client.gui;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.program.PacketPlc;
import com.dogpound.railmap.program.TileTouchScreen;
import com.dogpound.railmap.program.TileTouchScreen.Kind;
import com.dogpound.railmap.program.TileTouchScreen.W;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.nbt.NBTTagCompound;
import org.lwjgl.input.Keyboard;

import java.io.IOException;

/**
 * 12-10 overhaul: lay out a Touch Screen (sneak + right-click it with an empty hand). The screen is a grid of 4-pixel
 * cells, 4 per block; drag widgets to move them, drag their bottom-right corner to size them. A widget shows text, a
 * value or a dial (any expression), a lamp, or is a touch button (momentary / toggle) on a variable or a channel.
 */
public class GuiTouchScreen extends GuiScreen {
    private static final String[] KIND_HELP = {"Fixed text", "Caption + a live value", "A dial: 0 to Max", "A lamp: lit when on",
            "Touch button: target = 1 while pressed", "Touch button: flips the target on / off"};
    private final TileTouchScreen tile;
    private final TileTouchScreen work = new TileTouchScreen();   // an editable copy (never placed in the world)
    private PrideFrame f;
    private int sel = -1;
    private GuiTextField title, cap, src, max;
    private int selFor = -2;
    private int gx, gy, cell;                                    // the preview grid on screen
    private int dragMode, grabX, grabY;                          // 1 move, 2 resize

    public GuiTouchScreen(TileTouchScreen t) {
        tile = t;
        work.readConfig(t.config());
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        f = PrideFrame.sized(width, height, 760, 420);
        int ix = f.x + f.w - 180;
        title = field(1, ix, f.cy + 34, 24); title.setText(work.title);
        cap = field(2, ix, 0, 40);
        src = field(3, ix, 0, 200);
        max = field(4, ix, 0, 12);
        selFor = -2;
    }

    private GuiTextField field(int id, int x, int y, int len) { GuiTextField t = new GuiTextField(id, fontRenderer, x, y, 166, 14); t.setMaxStringLength(len); return t; }

    @Override public void onGuiClosed() { Keyboard.enableRepeatEvents(false); }
    @Override public boolean doesGuiPauseGame() { return false; }

    private static boolean in(int mx, int my, int x, int y, int w, int h) { return mx >= x && my >= y && mx < x + w && my < y + h; }

    @Override
    public void drawScreen(int mx, int my, float pt) {
        commit();
        f.draw(this, "TOUCH SCREEN LAYOUT", work.sw + " x " + work.sh + " blocks, " + work.ws.size() + " widgets");
        // preview
        int areaW = f.w - 210, areaH = f.ch - 56;
        cell = Math.max(4, Math.min(areaW / work.cols(), areaH / work.rows()));
        gx = f.cx; gy = f.cy + 4;
        int gw = cell * work.cols(), gh = cell * work.rows();
        Gui.drawRect(gx - 3, gy - 3, gx + gw + 3, gy + gh + 3, 0xFF1C1E21);
        Gui.drawRect(gx, gy, gx + gw, gy + gh, 0xFF050706);
        for (int c = 0; c <= work.cols(); c++) Gui.drawRect(gx + c * cell, gy, gx + c * cell + 1, gy + gh, c % 4 == 0 ? 0x40FFFFFF : 0x12FFFFFF);
        for (int r = 0; r <= work.rows(); r++) Gui.drawRect(gx, gy + r * cell, gx + gw, gy + r * cell + 1, r % 4 == 0 ? 0x40FFFFFF : 0x12FFFFFF);
        for (int i = 0; i < work.ws.size(); i++) {
            W o = work.ws.get(i);
            int x = gx + o.x * cell, y = gy + o.y * cell, w = o.w * cell, h = o.h * cell;
            int col = 0xFF000000 | TileTouchScreen.COLOURS[Math.floorMod(o.col, TileTouchScreen.COLOURS.length)];
            boolean button = o.kind == Kind.BUTTON || o.kind == Kind.TOGGLE;
            Gui.drawRect(x + 1, y + 1, x + w, y + h, button ? (col & 0x00FFFFFF) | 0x60000000 : 0x40FFFFFF & 0x30FFFFFF);
            if (i == sel) { Gui.drawRect(x, y, x + w + 1, y + 1, PrideFrame.PINK); Gui.drawRect(x, y + h, x + w + 1, y + h + 1, PrideFrame.PINK); Gui.drawRect(x, y, x + 1, y + h, PrideFrame.PINK); Gui.drawRect(x + w, y, x + w + 1, y + h + 1, PrideFrame.PINK); Gui.drawRect(x + w - 4, y + h - 4, x + w, y + h, PrideFrame.PINK); }
            String s = o.kind == Kind.VALUE ? o.cap + " 123" : o.kind == Kind.DIAL ? "◔ " + o.cap : o.kind == Kind.LAMP ? "● " + o.cap : o.cap.isEmpty() ? o.kind.name() : o.cap;
            fontRenderer.drawString(fontRenderer.trimStringToWidth(s, Math.max(4, w - 4)), x + 3, y + Math.max(2, (h - 8) / 2), col);
        }
        int hy = gy + gh + 6;
        for (String s : fontRenderer.listFormattedStringToWidth("§7Drag to move, drag the corner to size. The screen grows right and up from the block.", areaW))
        { if (hy > f.y + f.h - 36) break; fontRenderer.drawString(s, gx, hy, 0xFFFFFF); hy += 10; }
        // inspector
        int ix = f.x + f.w - 180, y = f.cy;
        PrideFrame.card(ix - 4, y, 178, f.ch, PrideFrame.BLUE);
        fontRenderer.drawString("§7Size", ix, y + 6, 0xFFFFFF);
        btn(ix + 34, y + 2, 14, "-", mx, my); fontRenderer.drawString("§fW " + work.sw, ix + 52, y + 6, 0xFFFFFF); btn(ix + 76, y + 2, 14, "+", mx, my);
        btn(ix + 98, y + 2, 14, "-", mx, my); fontRenderer.drawString("§fH " + work.sh, ix + 116, y + 6, 0xFFFFFF); btn(ix + 140, y + 2, 14, "+", mx, my);
        fontRenderer.drawString("§7Title", ix, y + 24, 0xFFFFFF);
        title.drawTextBox();
        fontRenderer.drawString("§7Add", ix, y + 56, 0xFFFFFF);
        for (int k = 0; k < Kind.values().length; k++) PrideFrame.button(ix + (k % 3) * 56, y + 66 + (k / 3) * 16, 54, 14, Kind.values()[k].name(), PrideFrame.BUTTON, mx, my);
        int yy = y + 104;
        if (sel >= 0 && sel < work.ws.size()) {
            W o = work.ws.get(sel);
            if (selFor != sel) { selFor = sel; cap.setText(o.cap); src.setText(o.src); max.setText(com.dogpound.railmap.api.Expr.fmt(o.max)); }
            PrideFrame.button(ix, yy, 110, 14, o.kind.name(), PrideFrame.TILE_ON, mx, my);
            int col = 0xFF000000 | TileTouchScreen.COLOURS[Math.floorMod(o.col, TileTouchScreen.COLOURS.length)];
            Gui.drawRect(ix + 116, yy, ix + 166, yy + 14, col);
            yy += 16;
            fontRenderer.drawString(fontRenderer.trimStringToWidth("§7" + KIND_HELP[o.kind.ordinal()], 170), ix, yy, 0xFFFFFF);
            yy += 12;
            fontRenderer.drawString("§7Caption", ix, yy, 0xFFFFFF); cap.y = yy + 9; cap.drawTextBox(); yy += 26;
            if (o.kind != Kind.TEXT) {
                boolean btn = o.kind == Kind.BUTTON || o.kind == Kind.TOGGLE;
                fontRenderer.drawString("§7" + (btn ? "Target: variable or chN" : "Shows: expression"), ix, yy, 0xFFFFFF); src.y = yy + 9; src.drawTextBox(); yy += 26;
                if (!btn) { fontRenderer.drawString("§8e.g. @120,64,-40.kw  trains  ch5  speed", ix, yy - 2, 0xFFFFFF); yy += 8; }
            }
            if (o.kind == Kind.DIAL) { fontRenderer.drawString("§7Max", ix, yy, 0xFFFFFF); max.y = yy + 9; max.drawTextBox(); yy += 26; }
            PrideFrame.button(ix, yy, 80, 14, "DUPLICATE", PrideFrame.BUTTON, mx, my);
            PrideFrame.button(ix + 86, yy, 80, 14, "§cDELETE", 0xFF4A1820, mx, my);
        } else {
            for (String s : new String[]{"§7Click a widget to edit it.", "§7Buttons drive a variable", "§7(or chN) that Logic", "§7Controllers, rule cards", "§7and panel lamps read."})
            { fontRenderer.drawString(s, ix, yy, 0xFFFFFF); yy += 10; }
        }
        PrideFrame.button(f.cx, f.y + f.h - 24, 70, 18, "§lSAVE", 0xFF2E8B57, mx, my);
        PrideFrame.button(f.cx + 76, f.y + f.h - 24, 70, 18, "CANCEL", PrideFrame.BUTTON, mx, my);
        super.drawScreen(mx, my, pt);
    }

    private void btn(int x, int y, int w, String s, int mx, int my) { PrideFrame.button(x, y, w, 14, s, PrideFrame.BUTTON, mx, my); }

    /** text fields into the widget being edited */
    private void commit() {
        work.title = title == null ? work.title : title.getText();
        if (selFor < 0 || selFor >= work.ws.size()) return;
        W o = work.ws.get(selFor);
        o.cap = cap.getText(); o.src = src.getText().trim();
        try { o.max = Math.max(1e-6, Double.parseDouble(max.getText().trim())); } catch (NumberFormatException ignored) { }
    }

    private void resize(int dw, int dh) {
        commit();
        NBTTagCompound c = work.config();
        c.setInteger("sw", work.sw + dw);
        c.setInteger("sh", work.sh + dh);
        work.readConfig(c);
        selFor = -2;
    }

    @Override
    protected void mouseClicked(int mx, int my, int b) throws IOException {
        title.mouseClicked(mx, my, b); cap.mouseClicked(mx, my, b); src.mouseClicked(mx, my, b); max.mouseClicked(mx, my, b);
        int ix = f.x + f.w - 180, y = f.cy;
        if (in(mx, my, ix + 34, y + 2, 14, 14)) { resize(-1, 0); return; }
        if (in(mx, my, ix + 76, y + 2, 14, 14)) { resize(1, 0); return; }
        if (in(mx, my, ix + 98, y + 2, 14, 14)) { resize(0, -1); return; }
        if (in(mx, my, ix + 140, y + 2, 14, 14)) { resize(0, 1); return; }
        for (int k = 0; k < Kind.values().length; k++)
            if (in(mx, my, ix + (k % 3) * 56, y + 66 + (k / 3) * 16, 54, 14) && work.ws.size() < 48) {
                commit();
                W o = new W();
                o.kind = Kind.values()[k];
                o.w = Math.min(work.cols(), o.kind == Kind.DIAL ? 4 : o.kind == Kind.BUTTON || o.kind == Kind.TOGGLE ? 3 : 6);
                o.h = Math.min(work.rows(), o.kind == Kind.DIAL ? 4 : o.kind == Kind.BUTTON || o.kind == Kind.TOGGLE ? 2 : 1);
                o.cap = o.kind == Kind.TEXT ? "TEXT" : o.kind.name();
                o.col = k;
                work.ws.add(o);
                sel = work.ws.size() - 1;
                return;
            }
        if (sel >= 0 && sel < work.ws.size()) {
            W o = work.ws.get(sel);
            int yy = y + 104;
            if (in(mx, my, ix, yy, 110, 14)) { o.kind = Kind.values()[(o.kind.ordinal() + 1) % Kind.values().length]; selFor = -2; return; }
            if (in(mx, my, ix + 116, yy, 50, 14)) { o.col = (o.col + 1) % TileTouchScreen.COLOURS.length; return; }
            yy += 16 + 12 + 26;
            if (o.kind != Kind.TEXT) yy += 26 + (o.kind == Kind.BUTTON || o.kind == Kind.TOGGLE ? 0 : 8);
            if (o.kind == Kind.DIAL) yy += 26;
            if (in(mx, my, ix, yy, 80, 14)) { commit(); W c = new W(); c.kind = o.kind; c.cap = o.cap; c.src = o.src; c.col = o.col; c.max = o.max; c.w = o.w; c.h = o.h; c.x = Math.min(work.cols() - c.w, o.x + 1); c.y = Math.min(work.rows() - c.h, o.y + 1); work.ws.add(c); sel = work.ws.size() - 1; return; }
            if (in(mx, my, ix + 86, yy, 80, 14)) { work.ws.remove(sel); sel = -1; selFor = -2; return; }
        }
        if (in(mx, my, f.cx, f.y + f.h - 24, 70, 18)) { save(); return; }
        if (in(mx, my, f.cx + 76, f.y + f.h - 24, 70, 18)) { mc.displayGuiScreen(null); return; }
        // the preview: pick / move / resize
        for (int i = work.ws.size() - 1; i >= 0; i--) {
            W o = work.ws.get(i);
            int x = gx + o.x * cell, yy = gy + o.y * cell, w = o.w * cell, h = o.h * cell;
            if (!in(mx, my, x, yy, w + 1, h + 1)) continue;
            commit();
            sel = i;
            dragMode = mx >= x + w - 6 && my >= yy + h - 6 ? 2 : 1;
            grabX = mx - x; grabY = my - yy;
            return;
        }
        if (in(mx, my, gx, gy, cell * work.cols(), cell * work.rows())) { commit(); sel = -1; }
        super.mouseClicked(mx, my, b);
    }

    @Override
    protected void mouseClickMove(int mx, int my, int b, long t) {
        if (sel < 0 || sel >= work.ws.size() || dragMode == 0) return;
        W o = work.ws.get(sel);
        if (dragMode == 1) {
            o.x = Math.max(0, Math.min(work.cols() - o.w, Math.round((mx - grabX - gx) / (float) cell)));
            o.y = Math.max(0, Math.min(work.rows() - o.h, Math.round((my - grabY - gy) / (float) cell)));
        } else {
            o.w = Math.max(1, Math.min(work.cols() - o.x, Math.round((mx - gx) / (float) cell) - o.x));
            o.h = Math.max(1, Math.min(work.rows() - o.y, Math.round((my - gy) / (float) cell) - o.y));
        }
    }

    @Override protected void mouseReleased(int mx, int my, int s) { dragMode = 0; }

    @Override
    protected void keyTyped(char c, int key) throws IOException {
        if (title.textboxKeyTyped(c, key) || cap.textboxKeyTyped(c, key) || src.textboxKeyTyped(c, key) || max.textboxKeyTyped(c, key)) return;
        if (key == Keyboard.KEY_DELETE && sel >= 0 && sel < work.ws.size()) { work.ws.remove(sel); sel = -1; selFor = -2; return; }
        super.keyTyped(c, key);
    }

    private void save() {
        commit();
        NBTTagCompound d = new NBTTagCompound();
        d.setTag("cfg", work.config());
        RailMap.NETWORK.sendToServer(PacketPlc.of(PacketPlc.SCREEN, tile.getPos(), d));
        mc.displayGuiScreen(null);
    }
}
