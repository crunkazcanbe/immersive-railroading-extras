package com.dogpound.railmap.client.gui;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.program.PacketPlc;
import com.dogpound.railmap.safety.TilePanelElement;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.nbt.NBTTagCompound;
import org.lwjgl.input.Keyboard;

import java.io.IOException;

/**
 * 12-10 overhaul: settings of one control panel part (sneak + right-click it with an empty hand): what it is bound to -
 * a channel, a program variable or (readouts / lamps / gauges) any expression - and the legend on its plate.
 * Machines, signals, track and points are still bound with the Signal Wrench.
 */
public class GuiPanelPart extends GuiScreen {
    private static final String[] MODES = {"CHANNEL", "VAR", "EXPR", "NONE"};
    private static final String[] MODE_NAMES = {"Channel", "Variable", "Expression", "Unbound"};
    private final TilePanelElement part;
    private final NBTTagCompound s;
    private int mode, chan;
    private GuiTextField name, text;
    private PrideFrame f;

    public GuiPanelPart(TilePanelElement part) {
        this.part = part;
        s = part.settings();
        String b = s.getString("bind");
        mode = b.equals("CHANNEL") ? 0 : b.equals("VAR") ? 1 : b.equals("EXPR") ? 2 : 3;
        if (mode == 3 && !b.equals("NONE")) mode = -1;   // bound to a device by the wrench: keep unless changed
        chan = s.getInteger("chan");
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        f = PrideFrame.sized(width, height, 360, 210);
        name = new GuiTextField(1, fontRenderer, f.cx + 90, f.cy + 8, f.cw - 100, 14);
        name.setMaxStringLength(24);
        name.setText(s.getString("name"));
        text = new GuiTextField(2, fontRenderer, f.cx + 90, f.cy + 74, f.cw - 100, 14);
        text.setMaxStringLength(200);
        text.setText(mode == 2 ? s.getString("expr") : s.getString("var"));
    }

    @Override
    public void onGuiClosed() { Keyboard.enableRepeatEvents(false); }

    @Override
    public void drawScreen(int mx, int my, float pt) {
        f.draw(this, "PANEL PART - " + s.getString("kind").toUpperCase(), "now: " + s.getString("label"));
        int x = f.cx, y = f.cy;
        fontRenderer.drawString("Legend", x, y + 11, PrideFrame.DIM);
        name.drawTextBox();
        fontRenderer.drawString("Bound to", x, y + 37, PrideFrame.DIM);
        for (int i = 0; i < 4; i++) PrideFrame.button(x + 90 + i * 62, y + 32, 58, 16, (mode == i ? "§l" : "") + MODE_NAMES[i], mode == i ? PrideFrame.TILE_ON : PrideFrame.BUTTON, mx, my);
        if (mode == -1) fontRenderer.drawString("§7(a machine / signal / track, set with the Signal Wrench)", x + 90, y + 54, 0xFFFFFF);
        if (mode == 0) {
            PrideFrame.button(x + 90, y + 72, 18, 16, "-", PrideFrame.BUTTON, mx, my);
            fontRenderer.drawStringWithShadow("§fChannel §l" + chan, x + 114, y + 76, 0xFFFFFF);
            PrideFrame.button(x + 180, y + 72, 18, 16, "+", PrideFrame.BUTTON, mx, my);
        } else if (mode == 1 || mode == 2) {
            fontRenderer.drawString(mode == 1 ? "Variable" : "Expression", x, y + 77, PrideFrame.DIM);
            text.drawTextBox();
            fontRenderer.drawString(mode == 1 ? "§7e.g. pump_speed  (Logic Controllers / screens read it)" : "§7e.g. @120,64,-40.kw   trains >= 3   ch5 && !ch6", x + 90, y + 94, 0xFFFFFF);
        }
        fontRenderer.drawString("§7Switches, levers, keys and selectors hold their channel / variable;", x, f.y + f.h - 50, 0xFFFFFF);
        fontRenderer.drawString("§7buttons pulse it, knobs step it, lamps / readouts show it.", x, f.y + f.h - 40, 0xFFFFFF);
        PrideFrame.button(f.x + f.w - 150, f.y + f.h - 26, 66, 18, "§lSAVE", 0xFF2E8B57, mx, my);
        PrideFrame.button(f.x + f.w - 78, f.y + f.h - 26, 66, 18, "CANCEL", PrideFrame.BUTTON, mx, my);
        super.drawScreen(mx, my, pt);
    }

    private boolean in(int mx, int my, int x, int y, int w, int h) { return mx >= x && my >= y && mx < x + w && my < y + h; }

    @Override
    protected void mouseClicked(int mx, int my, int b) throws IOException {
        name.mouseClicked(mx, my, b);
        if (mode == 1 || mode == 2) text.mouseClicked(mx, my, b);
        int x = f.cx, y = f.cy;
        for (int i = 0; i < 4; i++) if (in(mx, my, x + 90 + i * 62, y + 32, 58, 16)) {
            if (i != mode && (i == 1 || i == 2) && (mode == 1 || mode == 2)) text.setText(i == 2 ? s.getString("expr") : s.getString("var"));
            mode = i;
        }
        if (mode == 0 && in(mx, my, x + 90, y + 72, 18, 16)) chan = chan <= 1 ? 64 : chan - 1;
        if (mode == 0 && in(mx, my, x + 180, y + 72, 18, 16)) chan = chan >= 64 ? 1 : chan + 1;
        if (in(mx, my, f.x + f.w - 150, f.y + f.h - 26, 66, 18)) { save(); return; }
        if (in(mx, my, f.x + f.w - 78, f.y + f.h - 26, 66, 18)) mc.displayGuiScreen(null);
        super.mouseClicked(mx, my, b);
    }

    @Override
    protected void keyTyped(char c, int key) throws IOException {
        if (key == Keyboard.KEY_RETURN) { save(); return; }
        if (name.textboxKeyTyped(c, key)) return;
        if ((mode == 1 || mode == 2) && text.textboxKeyTyped(c, key)) return;
        super.keyTyped(c, key);
    }

    private void save() {
        NBTTagCompound t = new NBTTagCompound();
        t.setString("name", name.getText().trim());
        t.setString("bind", mode < 0 ? "KEEP" : MODES[mode]);
        t.setInteger("chan", chan);
        t.setString("var", mode == 1 ? text.getText().trim() : s.getString("var"));
        t.setString("expr", mode == 2 ? text.getText().trim() : s.getString("expr"));
        RailMap.NETWORK.sendToServer(PacketPlc.of(PacketPlc.PART, part.getPos(), t));
        mc.displayGuiScreen(null);
    }

    @Override public boolean doesGuiPauseGame() { return false; }
}
