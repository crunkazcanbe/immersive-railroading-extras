package com.dogpound.railmap.log8.client;

import com.dogpound.railmap.log8.PacketLog8;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The crane radio remote's face (batch 8 #17): the orange belly box with its LCD (load against the rated load, hook
 * height, bridge / trolley position, sway, radio bars, the last event), two 2-step joysticks (left: bridge + trolley,
 * right: hoist), START, the red E-STOP, HORN, LATCH, RELEASE, ANTI-SWAY and MICRO. Hold the keys (or drag the knobs):
 * W/S trolley, A/D bridge, R/F hoist, SHIFT = second step; ENTER start, X stop, SPACE horn, L latch, U release,
 * Y anti-sway, M micro. The joysticks go out every 2 ticks; let go and the crane stops.
 */
public class GuiCraneRemote extends GuiScreen {
    private static GuiCraneRemote open;
    private NBTTagCompound s = new NBTTagCompound(), st = new NBTTagCompound();
    private int tick, jb, jt, jh, dragging = -1;
    private String pending = "";
    private final List<Object[]> hits = new ArrayList<>();
    private int lx, ly, rx, ry;                       // joystick centres
    static final int R = 26;

    public static void open() { Minecraft.getMinecraft().displayGuiScreen(open = new GuiCraneRemote()); }

    public static void receive(NBTTagCompound t) {
        if (open == null || Minecraft.getMinecraft().currentScreen != open) return;
        open.s = t;
        open.st = t.getCompoundTag("s");
    }

    @Override public boolean doesGuiPauseGame() { return false; }
    @Override public void onGuiClosed() { send(0, 0, 0, ""); open = null; }

    void send(int b, int t, int h, String btn) {
        NBTTagCompound n = new NBTTagCompound();
        n.setString("op", "joy"); n.setInteger("b", b); n.setInteger("t", t); n.setInteger("h", h); n.setString("btn", btn);
        PacketLog8.NET.sendToServer(new PacketLog8(n));
    }

    void press(String b) { pending = b; mc.getSoundHandler().playSound(net.minecraft.client.audio.PositionedSoundRecord.getMasterRecord(net.minecraft.init.SoundEvents.UI_BUTTON_CLICK, 1.4f)); }

    @Override
    public void updateScreen() {
        tick++;
        boolean shift = Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT);
        int step = shift ? 2 : 1;
        int kb = (Keyboard.isKeyDown(Keyboard.KEY_D) ? step : 0) - (Keyboard.isKeyDown(Keyboard.KEY_A) ? step : 0);
        int kt = (Keyboard.isKeyDown(Keyboard.KEY_W) ? step : 0) - (Keyboard.isKeyDown(Keyboard.KEY_S) ? step : 0);
        int kh = (Keyboard.isKeyDown(Keyboard.KEY_R) ? step : 0) - (Keyboard.isKeyDown(Keyboard.KEY_F) ? step : 0);
        if (dragging < 0 || !Mouse.isButtonDown(0)) { dragging = -1; jb = kb; jt = kt; jh = kh; }
        if (tick % 2 == 0 || !pending.isEmpty()) { send(jb, jt, jh, pending); pending = ""; }
    }

    static int quant(int d) { int a = Math.abs(d); return a < R * 0.25 ? 0 : (int) Math.signum(d) * (a < R * 0.7 ? 1 : 2); }

    @Override
    protected void mouseClicked(int mx, int my, int button) throws java.io.IOException {
        super.mouseClicked(mx, my, button);
        if (Math.hypot(mx - lx, my - ly) < R + 6) { dragging = 0; mouseClickMove(mx, my, button, 0); return; }
        if (Math.hypot(mx - rx, my - ry) < R + 6) { dragging = 1; mouseClickMove(mx, my, button, 0); return; }
        for (Object[] h : hits) {
            int x = (int) h[0], y = (int) h[1], w = (int) h[2], hh = (int) h[3];
            if (mx >= x && my >= y && mx < x + w && my < y + hh) { press((String) h[4]); return; }
        }
    }

    @Override
    protected void mouseClickMove(int mx, int my, int button, long held) {
        if (dragging == 0) { jb = quant(mx - lx); jt = quant(ly - my); }
        if (dragging == 1) { jh = quant(ry - my); }
    }

    @Override
    protected void mouseReleased(int mx, int my, int state) { if (dragging >= 0) { dragging = -1; jb = jt = jh = 0; } }

    @Override
    protected void keyTyped(char c, int key) throws java.io.IOException {
        switch (key) {
            case Keyboard.KEY_RETURN -> press("start");
            case Keyboard.KEY_X -> press("stop");
            case Keyboard.KEY_SPACE -> press("horn");
            case Keyboard.KEY_L -> press("latch");
            case Keyboard.KEY_U -> press("release");
            case Keyboard.KEY_Y -> press("sway");
            case Keyboard.KEY_M -> press("micro");
            case Keyboard.KEY_W, Keyboard.KEY_A, Keyboard.KEY_S, Keyboard.KEY_D, Keyboard.KEY_R, Keyboard.KEY_F -> { }
            default -> super.keyTyped(c, key);
        }
    }

    private void btn(int x, int y, int w, int h, String label, int col, boolean lit, int mx, int my, String id) {
        boolean over = mx >= x && my >= y && mx < x + w && my < y + h;
        Gui.drawRect(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF101010);
        Gui.drawRect(x, y, x + w, y + h, lit ? bright(col, 80) : over ? bright(col, 30) : 0xFF000000 | col);
        Gui.drawRect(x, y + h - 2, x + w, y + h, 0x50000000);
        fontRenderer.drawString(label, x + (w - fontRenderer.getStringWidth(label)) / 2, y + (h - 8) / 2, lit ? 0x101010 : 0xFFFFFF);
        hits.add(new Object[]{x, y, w, h, id});
    }

    static int bright(int c, int k) { return 0xFF000000 | Math.min(255, ((c >> 16) & 255) + k) << 16 | Math.min(255, ((c >> 8) & 255) + k) << 8 | Math.min(255, (c & 255) + k); }

    private void stick(int cx, int cy, int ax, int ay, String top, String bottom, String left, String right) {
        Gui.drawRect(cx - R - 4, cy - R - 4, cx + R + 4, cy + R + 4, 0xFF1A1A1A);
        Gui.drawRect(cx - R, cy - R, cx + R, cy + R, 0xFF2A2A2A);
        for (int k = 1; k <= 2; k++) { int q = (int) (R * (k == 1 ? 0.45 : 0.85)); Gui.drawRect(cx - q, cy - 1, cx + q, cy + 1, 0xFF3A3A3A); Gui.drawRect(cx - 1, cy - q, cx + 1, cy + q, 0xFF3A3A3A); }
        int kx = cx + ax * R * 2 / 5, ky = cy - ay * R * 2 / 5;
        Gui.drawRect(kx - 9, ky - 9, kx + 9, ky + 9, 0xFF101010);                                   // the knob + rubber boot
        Gui.drawRect(kx - 7, ky - 7, kx + 7, ky + 7, 0xFF404040);
        Gui.drawRect(kx - 4, ky - 6, kx + 4, ky - 3, 0xFF707070);
        fontRenderer.drawString(top, cx - fontRenderer.getStringWidth(top) / 2, cy - R - 13, 0x202020);
        fontRenderer.drawString(bottom, cx - fontRenderer.getStringWidth(bottom) / 2, cy + R + 6, 0x202020);
        if (!left.isEmpty()) fontRenderer.drawString(left, cx - R - 6 - fontRenderer.getStringWidth(left), cy - 4, 0x202020);
        if (!right.isEmpty()) fontRenderer.drawString(right, cx + R + 6, cy - 4, 0x202020);
    }

    @Override
    public void drawScreen(int mx, int my, float pt) {
        drawDefaultBackground();
        hits.clear();
        int W = 320, H = 250, x = (width - W) / 2, y = (height - H) / 2;
        // the case: safety orange, black bumpers, the antenna and the strap rings
        Gui.drawRect(x + W - 26, y - 24, x + W - 20, y, 0xFF202020);
        Gui.drawRect(x - 4, y - 4, x + W + 4, y + H + 4, 0xFF151515);
        Gui.drawRect(x, y, x + W, y + H, 0xFFE07018);
        Gui.drawRect(x, y, x + W, y + 3, 0xFFF89040);
        for (int i = 0; i < 2; i++) Gui.drawRect(x + (i == 0 ? -10 : W + 4), y + 30, x + (i == 0 ? -4 : W + 10), y + 50, 0xFF2A2A2A);
        fontRenderer.drawString("CRANE RADIO  #" + s.getInteger("serial"), x + 8, y + 6, 0x202020);
        // LCD
        int lx0 = x + 8, ly0 = y + 18, lw = W - 16, lh = 58;
        Gui.drawRect(lx0 - 1, ly0 - 1, lx0 + lw + 1, ly0 + lh + 1, 0xFF303030);
        Gui.drawRect(lx0, ly0, lx0 + lw, ly0 + lh, 0xFF9DB58A);
        int ink = 0x10200A;
        boolean blink = (tick / 5) % 2 == 0;
        if (s.hasKey("err")) { fontRenderer.drawString(s.getString("err"), lx0 + 4, ly0 + 4, ink); fontRenderer.drawString("CRANE STOPPED", lx0 + 4, ly0 + 16, ink); }
        else if (!st.getBoolean("link")) fontRenderer.drawString("CONNECTING...", lx0 + 4, ly0 + 4, ink);
        else {
            fontRenderer.drawString(fontRenderer.trimStringToWidth(st.getString("name").toUpperCase(Locale.ROOT), 170), lx0 + 4, ly0 + 3, ink);
            double dist = st.getDouble("dist"), range = Math.max(1, st.getInteger("range"));
            int bars = dist > range ? 0 : (int) Math.ceil(5 * (1 - dist / range));
            for (int i = 0; i < 5; i++) Gui.drawRect(lx0 + lw - 40 + i * 7, ly0 + 11 - i * 2 - 2, lx0 + lw - 35 + i * 7, ly0 + 11, i < bars ? 0xFF10200A : 0x3010200A);
            double load = st.getDouble("load"), swl = Math.max(1, st.getDouble("swl"));
            fontRenderer.drawString(String.format(Locale.ROOT, "LOAD %5.1f T / %.0f T", load, swl), lx0 + 4, ly0 + 14, ink);
            int bw = 100;
            Gui.drawRect(lx0 + 150, ly0 + 14, lx0 + 150 + bw, ly0 + 21, 0x3010200A);
            Gui.drawRect(lx0 + 150, ly0 + 14, lx0 + 150 + (int) (bw * Math.min(1, load / swl)), ly0 + 21, st.getBoolean("ovl") && blink ? 0xFF600000 : 0xFF10200A);
            fontRenderer.drawString(String.format(Locale.ROOT, "B %4.1f/%d  T %4.1f/%d  H %4.1f M  SWAY %2.0f CM", st.getDouble("b"), st.getInteger("len"), st.getDouble("t"), st.getInteger("span"), st.getDouble("h"), st.getDouble("sway") * 100), lx0 + 4, ly0 + 25, ink);
            String state = st.getBoolean("estop") ? (blink ? "E-STOP" : "") : !st.getBoolean("pwr") ? "NO 12 V" : !st.getBoolean("live") ? "NO 480 V" : !st.getBoolean("radio") ? "PANEL ON LOCAL" : st.getBoolean("run") ? "RUN" : "PRESS START";
            fontRenderer.drawString(state + (st.getBoolean("as") ? "  AS" : "") + (st.getBoolean("micro") ? "  MICRO" : "") + "  " + st.getString("rig") + "  HOOK: " + st.getString("hook").toUpperCase(Locale.ROOT), lx0 + 4, ly0 + 36, ink);
            fontRenderer.drawString(fontRenderer.trimStringToWidth(st.getString("msg"), lw - 8), lx0 + 4, ly0 + 47, 0x40502A);
        }
        // joysticks
        lx = x + 70; ly = y + 140; rx = x + W - 70; ry = y + 140;
        stick(lx, ly, jb, jt, "TROLLEY FWD", "TROLLEY BACK", "BRIDGE <", "> BRIDGE");
        stick(rx, ry, 0, jh, "HOIST UP", "HOIST DOWN", "", "");
        // the buttons between and below
        int cx = x + W / 2;
        btn(cx - 30, y + 92, 60, 18, "START", 0x1A7A3A, false, mx, my, "start");
        btn(cx - 30, y + 114, 60, 38, "E-STOP", 0xC01818, st.getBoolean("estop") && blink, mx, my, "stop");
        btn(cx - 30, y + 156, 60, 16, "HORN", 0x505050, false, mx, my, "horn");
        int by = y + H - 30;
        btn(x + 10, by, 70, 20, "LATCH", 0x2050A0, false, mx, my, "latch");
        btn(x + 84, by, 70, 20, "RELEASE", 0xA06010, false, mx, my, "release");
        btn(x + 158, by, 76, 20, "ANTI-SWAY", 0x2A6A6A, st.getBoolean("as"), mx, my, "sway");
        btn(x + 238, by, 72, 20, "MICRO", 0x5A3A8A, st.getBoolean("micro"), mx, my, "micro");
        fontRenderer.drawString("WASD bridge/trolley  R/F hoist  SHIFT 2nd step  ENTER start  X stop", x + 6, y + H - 8, 0x402010);
        super.drawScreen(mx, my, pt);
    }
}
