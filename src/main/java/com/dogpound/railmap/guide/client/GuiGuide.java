package com.dogpound.railmap.guide.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.guide.GuideBook;
import com.dogpound.railmap.guide.GuideBook.Block;
import com.dogpound.railmap.guide.GuideBook.Entry;
import com.dogpound.railmap.guide.GuideBook.Kind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import java.util.*;

/**
 * The IR Extras Engineer's Handbook (requested feature): a two-page book with chapter tabs, bookmarks, search, back / forward,
 * cross-links, live item and recipe pictures, real screenshots, and a 3D multiblock viewer with layer controls and a
 * hologram projector on every machine page. Text from assets/irextras/guide/*.txt (GuideBook), pages laid out here.
 */
public class GuiGuide extends GuiScreen {
    static final ResourceLocation TEX = new ResourceLocation(RailMap.MODID, "textures/gui/guide.png");
    static final int BW = 384, BH = 240, PW = 160, PH = 178, LX = 22, RX = 202, PY = 32;
    static final int VY = 12, VH = PH - 52;
    static final int INK = 0x2B2B2B, FAINT = 0x7A6F5C;

    enum Mode { HOME, CHAPTER, ENTRY, SEARCH, MARKS }

    static final class View {
        final Mode mode; String id; int spread;
        View(Mode m, String id, int spread) { this.mode = m; this.id = id; this.spread = spread; }
        View copy() { return new View(mode, id, spread); }
    }

    private View view;
    private final Deque<View> back = new ArrayDeque<>(), fwd = new ArrayDeque<>();
    private List<Page> pages = new ArrayList<>();
    private String pagesKey = "";
    private GuiTextField search;
    private float s = 1;
    private int left, top;
    /** a viewer being turned with the mouse */
    private GuideViewer drag;
    private int lastMx, lastMy;
    // hover results of this frame (drawn last, in screen space)
    private ItemStack hoverStack = ItemStack.EMPTY;
    private List<String> hoverText;

    public GuiGuide(String entry) {
        GuideBook.ensure();
        if (entry != null && GuideBook.ENTRIES.containsKey(entry)) view = new View(Mode.ENTRY, entry, 0);
        else if (entry == null && GuideBook.ENTRIES.containsKey(GuideClient.lastEntry)) view = new View(Mode.ENTRY, GuideClient.lastEntry, GuideClient.lastSpread);
        else view = new View(Mode.HOME, "", 0);
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        s = Math.min(1f, Math.min((height - 8) / (float) BH, (width - 56) / (float) BW));
        left = (int) ((width - BW * s) / 2);
        top = (int) ((height - BH * s) / 2);
        String q = search == null ? "" : search.getText();
        search = new GuiTextField(0, fontRenderer, 250, 13, 108, 11);
        search.setMaxStringLength(40);
        search.setEnableBackgroundDrawing(false);
        search.setTextColor(0xF0E6C8);
        search.setText(q);
        pagesKey = "";
    }

    @Override public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        if (view.mode == Mode.ENTRY) { GuideClient.lastEntry = view.id; GuideClient.lastSpread = view.spread; }
        else if (view.mode == Mode.HOME) GuideClient.lastEntry = "";
        GuideClient.save();
    }

    @Override public boolean doesGuiPauseGame() { return false; }

    // ---- navigation -------------------------------------------------------------------------------------------------
    void go(Mode m, String id) {
        if (m == view.mode && id.equals(view.id)) return;
        back.push(view.copy());
        fwd.clear();
        view = new View(m, id, 0);
        click();
    }

    void goEntry(Entry e) { if (e != null) go(e.id.startsWith("chapter:") ? Mode.CHAPTER : Mode.ENTRY, e.id.startsWith("chapter:") ? e.chapter.id : e.id); }

    private void history(boolean backwards) {
        Deque<View> from = backwards ? back : fwd, to = backwards ? fwd : back;
        if (from.isEmpty()) return;
        to.push(view.copy());
        view = from.pop();
        click();
    }

    private void turn(int d) {
        int n = (pages.size() + 1) / 2;
        int sp = Math.max(0, Math.min(n - 1, view.spread + d));
        if (sp != view.spread) { view.spread = sp; click(); }
    }

    private void click() { mc.getSoundHandler().playSound(PositionedSoundRecord.getMasterRecord(SoundEvents.UI_BUTTON_CLICK, 1.6f)); }

    // ---- pages ------------------------------------------------------------------------------------------------------
    static final class Page { final List<El> els = new ArrayList<>(); final List<Integer> ys = new ArrayList<>(); int used; }

    abstract static class El {
        int h;
        abstract void draw(GuiGuide g, int x, int y, int mx, int my);
        boolean click(GuiGuide g, int x, int y, int mx, int my, int button) { return false; }
    }

    private final class Pager {
        final List<Page> out = new ArrayList<>();
        Page cur = new Page();
        Pager() { out.add(cur); }
        void add(El e) {
            if (cur.used + e.h > PH && cur.used > 0) newPage();
            cur.els.add(e); cur.ys.add(cur.used); cur.used += e.h;
        }
        void gap(int g) { if (cur.used > 0) cur.used = Math.min(PH, cur.used + g); }
        void newPage() { if (cur.used == 0 && out.size() > 0 && cur.els.isEmpty()) return; cur = new Page(); out.add(cur); }
    }

    private void layout() {
        String key = view.mode + ":" + view.id + ":" + (view.mode == Mode.MARKS ? GuideClient.BOOKMARKS.toString() : "");
        if (key.equals(pagesKey)) return;
        pagesKey = key;
        Pager p = new Pager();
        switch (view.mode) {
            case HOME -> {
                p.add(new Cover());
                p.newPage();
                p.add(new Heading("Contents", "irextras:guide_book"));
                for (GuideBook.Chapter c : GuideBook.CHAPTERS) p.add(new LinkRow(c.title, c.icon, () -> go(Mode.CHAPTER, c.id), c.entries.size() + " entries"));
            }
            case CHAPTER -> {
                GuideBook.Chapter c = chapter(view.id);
                if (c == null) break;
                p.add(new Heading(c.title, c.icon));
                blocks(p, c.intro.blocks);
                p.newPage();
                p.add(new Heading("Entries", c.icon));
                for (Entry e : c.entries) p.add(new LinkRow(e.title, e.icon, () -> go(Mode.ENTRY, e.id), null));
            }
            case ENTRY -> {
                Entry e = GuideBook.ENTRIES.get(view.id);
                if (e == null) break;
                p.add(new Heading(e.title, e.icon));
                blocks(p, e.blocks);
            }
            case SEARCH -> {
                List<Entry> r = view.id.trim().isEmpty() ? Collections.emptyList() : GuideBook.search(view.id);
                p.add(new Heading("Search: " + view.id, "minecraft:compass"));
                for (Line l : lines("**" + r.size() + "** entr" + (r.size() == 1 ? "y" : "ies") + " found", PW, "")) p.add(l);
                p.gap(4);
                for (Entry e : r) p.add(new LinkRow(e.title, e.icon, () -> go(Mode.ENTRY, e.id), e.chapter == null ? null : e.chapter.title));
            }
            case MARKS -> {
                p.add(new Heading("Bookmarks", "minecraft:paper"));
                if (GuideClient.BOOKMARKS.isEmpty()) for (Line l : lines("No bookmarks yet. Open an entry and click the red ribbon at the top right of the book to keep it here.", PW, "")) p.add(l);
                for (String id : GuideClient.BOOKMARKS) {
                    Entry e = GuideBook.ENTRIES.get(id);
                    if (e != null) p.add(new LinkRow(e.title, e.icon, () -> go(Mode.ENTRY, e.id), e.chapter == null ? null : e.chapter.title));
                }
            }
        }
        if (p.out.size() > 1 && p.cur.els.isEmpty()) p.out.remove(p.out.size() - 1);
        pages = p.out;
        view.spread = Math.max(0, Math.min((pages.size() - 1) / 2, view.spread));
    }

    private static GuideBook.Chapter chapter(String id) { for (GuideBook.Chapter c : GuideBook.CHAPTERS) if (c.id.equals(id)) return c; return null; }

    private void blocks(Pager p, List<Block> bl) {
        for (int i = 0; i < bl.size(); i++) {
            Block b = bl.get(i);
            switch (b.kind) {
                case PARA -> { for (Line l : lines(b.text, PW, "")) p.add(l); p.gap(4); }
                case BREAK -> p.newPage();
                case ITEMS -> { p.add(new Items(b.args)); p.gap(3); }
                case RECIPE -> { for (String a : b.args) { p.add(new Recipe(a)); p.gap(3); } }
                case IMAGE -> { p.add(new Image(b.args)); p.gap(3); }
                case TIP, WARN -> { p.add(new Box(b.text, b.kind == Kind.WARN)); p.gap(4); }
                case TABLE -> {
                    List<String[]> rows = new ArrayList<>();
                    while (i < bl.size() && bl.get(i).kind == Kind.TABLE) rows.add(bl.get(i++).args);
                    i--;
                    int[] w = colWidths(rows);
                    for (int r = 0; r < rows.size(); r++) p.add(new Row(rows.get(r), w, r == 0));
                    p.gap(4);
                }
                case MACHINE -> {
                    GuideViewer v = GuideViewer.of(b.args[0]);
                    if (!v.valid()) { for (Line l : lines("§c(no machine '" + b.args[0] + "')", PW, "")) p.add(l); break; }
                    p.newPage();
                    p.add(new Viewer(v));
                    p.newPage();
                    blocks(p, v.bom());
                    p.newPage();
                }
            }
        }
    }

    private int[] colWidths(List<String[]> rows) {
        int n = 0;
        for (String[] r : rows) n = Math.max(n, r.length);
        double[] m = new double[n];
        for (String[] r : rows) for (int c = 0; c < r.length; c++) m[c] = Math.max(m[c], Math.min(90, fontRenderer.getStringWidth(clean(r[c])) * 0.8 + 6));
        double sum = 0;
        for (double d : m) sum += d;
        int[] w = new int[n];
        for (int c = 0; c < n; c++) w[c] = (int) (m[c] / sum * PW);
        return w;
    }

    // ---- text -------------------------------------------------------------------------------------------------------
    static final class W { int x, w; String s; String link; boolean space; }

    final class Line extends El {
        final List<W> ws = new ArrayList<>();
        Line() { h = 10; }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            for (W w : ws) {
                boolean over = w.link != null && mx >= x + w.x && mx < x + w.x + w.w && my >= y && my < y + 9;
                String t = over ? w.s.replace("§9", "§c") : w.s;
                fontRenderer.drawString(t, x + w.x, y, INK);
                if (over) hoverText = Collections.singletonList(GuideBook.ENTRIES.containsKey(w.link) ? "§7Go to: §f" + GuideBook.ENTRIES.get(w.link).title : "§c(missing page: " + w.link + ")");
            }
        }
        @Override boolean click(GuiGuide g, int x, int y, int mx, int my, int b) {
            for (W w : ws) if (w.link != null && mx >= x + w.x && mx < x + w.x + w.w && my >= y && my < y + 9) {
                Entry e = GuideBook.ENTRIES.get(w.link);
                if (e != null) go(Mode.ENTRY, e.id);
                return true;
            }
            return false;
        }
    }

    /** markup -> wrapped lines: **bold**, `mono`, [[id|text]] links, section-sign codes */
    List<Line> lines(String text, int width, String base) {
        List<W> words = new ArrayList<>();
        boolean bold = false, mono = false, space = false;
        String user = base;
        StringBuilder cur = new StringBuilder();
        String link = null;
        int i = 0;
        while (i <= text.length()) {
            char c = i < text.length() ? text.charAt(i) : ' ';
            boolean end = i == text.length();
            if (!end && text.startsWith("[[", i) && link == null) {
                int e = text.indexOf("]]", i);
                if (e > 0) {
                    if (emit(words, cur, user, bold, mono, null, space)) space = false;
                    String in = text.substring(i + 2, e);
                    int bar = in.indexOf('|');
                    String id = bar < 0 ? in : in.substring(0, bar);
                    String shown = bar < 0 ? (GuideBook.ENTRIES.containsKey(id) ? GuideBook.ENTRIES.get(id).title : id) : in.substring(bar + 1);
                    String[] parts = shown.split(" ");
                    for (int k = 0; k < parts.length; k++) {
                        cur.append(parts[k]);
                        emit(words, cur, user, bold, mono, id.trim(), space || k > 0);
                        space = false;
                    }
                    i = e + 2;
                    continue;
                }
            }
            if (!end && text.startsWith("**", i)) { if (emit(words, cur, user, bold, mono, null, space)) space = false; bold = !bold; i += 2; continue; }
            if (!end && c == '`') { if (emit(words, cur, user, bold, mono, null, space)) space = false; mono = !mono; i++; continue; }
            if (c == ' ') {
                String before = cur.toString();
                emit(words, cur, user, bold, mono, null, space);
                if (!before.isEmpty()) user = FontRenderer.getFormatFromString(user + before);
                space = true; i++; continue;
            }
            cur.append(c);
            i++;
        }
        // wrap
        List<Line> out = new ArrayList<>();
        Line line = new Line();
        int x = 0, sw = fontRenderer.getCharWidth(' ');
        for (W w : words) {
            int gap = w.space && x > 0 ? sw : 0;
            if (x > 0 && x + gap + w.w > width) { out.add(line); line = new Line(); x = 0; gap = 0; }
            w.x = x + gap;
            x = w.x + w.w;
            line.ws.add(w);
        }
        if (!line.ws.isEmpty() || out.isEmpty()) out.add(line);
        return out;
    }

    private boolean emit(List<W> out, StringBuilder cur, String user, boolean bold, boolean mono, String link, boolean space) {
        if (cur.length() == 0) return false;
        W w = new W();
        String pre = user + (link != null ? "§9" : mono ? "§3" : "") + (bold ? "§l" : "") + (link != null ? "§n" : "");
        w.s = pre + cur;
        w.w = fontRenderer.getStringWidth(w.s);
        w.link = link;
        w.space = space;
        out.add(w);
        cur.setLength(0);
        return true;
    }

    static String clean(String s) { return s.replace("**", "").replace("`", ""); }

    // ---- elements ---------------------------------------------------------------------------------------------------
    final class Heading extends El {
        final String title; final ItemStack icon;
        Heading(String t, String icon) { title = t; this.icon = stack(icon); h = 22; }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            item(icon, x, y + 1, mx, my);
            String t = fontRenderer.trimStringToWidth(title, PW - 22);
            fontRenderer.drawString("§l" + t, x + 20, y + 5, 0x1D3557);
            Gui.drawRect(x, y + 18, x + PW, y + 19, 0xFF8C6A3C);
            Gui.drawRect(x, y + 19, x + PW / 3, y + 20, 0xFFC8A060);
        }
    }

    final class Cover extends El {
        Cover() { h = PH; }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            mc.getTextureManager().bindTexture(TEX);
            GlStateManager.color(1, 1, 1, 1);
            GlStateManager.enableBlend();
            drawModalRectWithCustomSizedTexture(x, y + 4, 0, 256, 160, 80, 512, 512);   // title plate art
            GlStateManager.disableBlend();
            int yy = y + 90;
            for (String l : new String[]{
                    "\u00a7lHow to use this book",
                    "Tabs on the left: the chapters",
                    "Top bar: search, back, forward",
                    "\u00a79Blue words\u00a7r are links; click items",
                    "Red ribbon: bookmark a page",
                    "Machine pages: drag the 3D model,",
                    "layer buttons, hologram projector",
                    "Key \u00a73G\u00a7r: open; G on an item: its page"}) {
                fontRenderer.drawString(l, x, yy, INK);
                yy += 11;
            }
        }
    }

    final class LinkRow extends El {
        final String title, sub; final ItemStack icon; final Runnable go;
        LinkRow(String t, String icon, Runnable go, String sub) { title = t; this.icon = stack(icon); this.go = go; this.sub = sub; h = 18; }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            boolean over = mx >= x && mx < x + PW && my >= y && my < y + 17;
            if (over) Gui.drawRect(x - 2, y, x + PW + 2, y + 17, 0x30A0703C);
            item(icon, x, y, -1, -1);
            fontRenderer.drawString((over ? "§n" : "") + fontRenderer.trimStringToWidth(title, PW - 20), x + 19, y + 4, over ? 0x8B1E1E : 0x1D3557);
            if (over && sub != null) hoverText = Collections.singletonList("§7" + sub);
        }
        @Override boolean click(GuiGuide g, int x, int y, int mx, int my, int b) {
            if (mx >= x && mx < x + PW && my >= y && my < y + 17) { go.run(); return true; }
            return false;
        }
    }

    final class Items extends El {
        final ItemStack[] st;
        Items(String[] ids) {
            List<ItemStack> l = new ArrayList<>();
            for (String id : ids) if (!id.isEmpty()) l.add(stack(id));
            st = l.toArray(new ItemStack[0]);
            h = 28;
        }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            int n = Math.min(st.length, 6), w = n * 26, x0 = x + (PW - w) / 2;
            for (int i = 0; i < n; i++) {
                int ix = x0 + i * 26;
                Gui.drawRect(ix, y, ix + 24, y + 24, 0x40765A30);
                Gui.drawRect(ix + 1, y + 1, ix + 23, y + 23, 0x60FFF8E8);
                GlStateManager.pushMatrix();
                GlStateManager.translate(ix + 2, y + 2, 0);
                GlStateManager.scale(1.25, 1.25, 1);
                item(st[i], 0, 0, -1, -1);
                GlStateManager.popMatrix();
                if (mx >= ix && mx < ix + 24 && my >= y && my < y + 24) hoverStack = st[i];
            }
        }
        @Override boolean click(GuiGuide g, int x, int y, int mx, int my, int b) {
            int n = Math.min(st.length, 6), x0 = x + (PW - n * 26) / 2;
            for (int i = 0; i < n; i++) if (mx >= x0 + i * 26 && mx < x0 + i * 26 + 24 && my >= y && my < y + 24) return open(st[i]);
            return false;
        }
    }

    final class Recipe extends El {
        final ItemStack out;
        final Ingredient[] grid = new Ingredient[9];
        final boolean found;
        Recipe(String id) {
            out = stack(id);
            IRecipe r = find(out);
            found = r != null;
            if (r != null) {
                int w = 3;
                if (r instanceof net.minecraftforge.common.crafting.IShapedRecipe sh) w = sh.getRecipeWidth();
                List<Ingredient> in = r.getIngredients();
                for (int i = 0; i < in.size() && i < 9; i++) grid[(i / w) * 3 + i % w] = in.get(i);
            }
            h = found ? 66 : 22;
        }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            fontRenderer.drawString("§oCrafting: " + fontRenderer.trimStringToWidth(out.getDisplayName(), PW - 50), x, y, FAINT);
            if (!found) { fontRenderer.drawString("§7no crafting recipe (see text)", x, y + 11, FAINT); return; }
            int gx = x + 14, gy = y + 11;
            long t = mc.world == null ? System.currentTimeMillis() / 50 : mc.world.getTotalWorldTime();
            for (int i = 0; i < 9; i++) {
                int sx = gx + (i % 3) * 18, sy = gy + (i / 3) * 18;
                slot(sx, sy);
                Ingredient in = grid[i];
                if (in == null) continue;
                ItemStack[] m = in.getMatchingStacks();
                if (m.length == 0) continue;
                ItemStack st = m[(int) ((t / 30) % m.length)].copy();
                if (st.getMetadata() == net.minecraftforge.oredict.OreDictionary.WILDCARD_VALUE) st.setItemDamage(0);
                item(st, sx + 1, sy + 1, mx, my);
            }
            fontRenderer.drawString("§l→", gx + 60, gy + 21, 0x8C6A3C);
            slot(gx + 76, gy + 17);
            slot(gx + 75, gy + 16);
            item(out, gx + 77, gy + 18, mx, my);
        }
        @Override boolean click(GuiGuide g, int x, int y, int mx, int my, int b) {
            if (!found) return false;
            int gx = x + 14, gy = y + 11;
            for (int i = 0; i < 9; i++) {
                int sx = gx + (i % 3) * 18, sy = gy + (i / 3) * 18;
                if (grid[i] != null && grid[i].getMatchingStacks().length > 0 && mx >= sx && mx < sx + 18 && my >= sy && my < sy + 18) return open(grid[i].getMatchingStacks()[0]);
            }
            return false;
        }
    }

    private static IRecipe find(ItemStack out) {
        for (IRecipe r : ForgeRegistries.RECIPES) {
            ItemStack o = r.getRecipeOutput();
            if (!o.isEmpty() && o.getItem() == out.getItem() && o.getMetadata() == out.getMetadata()) return r;
        }
        return null;
    }

    final class Image extends El {
        final ResourceLocation tex; final int w, hh;
        Image(String[] a) {
            tex = new ResourceLocation(RailMap.MODID, "textures/guide/" + a[0]);
            int iw = a.length > 1 ? Integer.parseInt(a[1]) : 160, ih = a.length > 2 ? Integer.parseInt(a[2]) : 90;
            double k = Math.min(1.0, PW / (double) iw);
            w = (int) (iw * k); hh = (int) (ih * k);
            h = hh + 4;
        }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            int x0 = x + (PW - w) / 2;
            Gui.drawRect(x0 - 1, y - 1, x0 + w + 1, y + hh + 1, 0xFF5A4630);
            mc.getTextureManager().bindTexture(tex);
            GlStateManager.color(1, 1, 1, 1);
            drawModalRectWithCustomSizedTexture(x0, y, 0, 0, w, hh, w, hh);
        }
    }

    final class Box extends El {
        final List<Line> ls; final boolean warn;
        Box(String text, boolean warn) {
            this.warn = warn;
            ls = lines((warn ? "§4§lCAUTION§r " : "§2§lTIP§r ") + text, PW - 10, "");
            h = ls.size() * 10 + 7;
        }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            Gui.drawRect(x, y, x + PW, y + h - 1, warn ? 0x40C03020 : 0x40409040);
            Gui.drawRect(x, y, x + 2, y + h - 1, warn ? 0xFFB02818 : 0xFF2E7D32);
            int yy = y + 4;
            for (Line l : ls) { l.draw(g, x + 6, yy, mx, my); yy += 10; }
        }
        @Override boolean click(GuiGuide g, int x, int y, int mx, int my, int b) {
            int yy = y + 4;
            for (Line l : ls) { if (l.click(g, x + 6, yy, mx, my, b)) return true; yy += 10; }
            return false;
        }
    }

    final class Row extends El {
        final String[] cells; final int[] w; final boolean head;
        Row(String[] c, int[] w, boolean head) { cells = c; this.w = w; this.head = head; h = 11; }
        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            Gui.drawRect(x, y, x + PW, y + 11, head ? 0x5076553A : 0x18765A30);
            Gui.drawRect(x, y + 10, x + PW, y + 11, 0x60765A30);
            int cx = x;
            for (int c = 0; c < cells.length && c < w.length; c++) {
                String t = clean(cells[c]);
                GlStateManager.pushMatrix();
                GlStateManager.translate(cx + 2, y + 2.5, 0);
                GlStateManager.scale(0.8, 0.8, 1);
                String shown = fontRenderer.trimStringToWidth(t, (int) ((w[c] - 3) / 0.8));
                fontRenderer.drawString((head ? "§l" : "") + shown, 0, 0, head ? 0x1D3557 : INK);
                GlStateManager.popMatrix();
                if (!shown.equals(t) && mx >= cx && mx < cx + w[c] && my >= y && my < y + 11) hoverText = Collections.singletonList(t);
                cx += w[c];
            }
        }
    }

    /** the machine page: 3D model, layer controls, hologram */
    final class Viewer extends El {
        final GuideViewer v;
        Viewer(GuideViewer v) { this.v = v; h = PH; }

        @Override void draw(GuiGuide g, int x, int y, int mx, int my) {
            fontRenderer.drawString("§l" + (v.showPattern ? "Hand-built pattern" : "Full-size machine"), x, y, 0x1D3557);
            int vy = y + VY;
            Gui.drawRect(x - 1, vy - 1, x + PW + 1, vy + VH + 1, 0xFF5A4630);
            drawGradientRect(x, vy, x + PW, vy + VH, 0xFF22303F, 0xFF3C5068);
            for (int gx = 0; gx < PW; gx += 10) Gui.drawRect(x + gx, vy, x + gx + 1, vy + VH, 0x18FFFFFF);
            for (int gy = 0; gy < VH; gy += 10) Gui.drawRect(x, vy + gy, x + PW, vy + gy + 1, 0x18FFFFFF);
            scissor(x, vy, PW, VH);
            GlStateManager.clear(GL11.GL_DEPTH_BUFFER_BIT);
            v.render(x, vy, PW, VH);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GlStateManager.disableDepth();
            RenderHelper.disableStandardItemLighting();
            GlStateManager.disableLighting();
            int n = v.layers();
            String lab = v.layer < 0 ? "All layers (" + n + ")" : "Layer " + (v.layer + 1) + " / " + n;
            fontRenderer.drawString(lab, x + 2, vy + VH - 10, 0xF0E6C8);
            String[] tb = {"\u21ba", "\u21bb", "+", "-"};
            for (int i = 0; i < 4; i++) button(x + PW - 50 + i * 12, vy + 2, 11, tb[i], mx, my);
            if (mx >= x && mx < x + PW && my >= vy + 15 && my < vy + VH) hoverText = Arrays.asList("\u00a7eDrag\u00a77 to turn, \u00a7ewheel\u00a77 to zoom", "\u00a77or use the buttons top right");
            int by = y + PH - 38;
            button(x, by, 14, "<", mx, my);
            fontRenderer.drawString(v.layer < 0 ? "all" : "" + (v.layer + 1), x + 18, by + 3, INK);
            button(x + 34, by, 14, ">", mx, my);
            button(x + 52, by, 24, "All", mx, my);
            if (v.mt != null && v.sp != null) button(x + 80, by, 80, v.showPattern ? "Show full size" : "Show pattern", mx, my);
            // per-layer toggles
            int ty = by + 17;
            for (int l = 0; l < n && l < 12; l++) {
                int tx = x + l * 11;
                boolean on = l >= v.hidden.length || !v.hidden[l];
                Gui.drawRect(tx, ty, tx + 10, ty + 10, on ? (v.layer == l ? 0xFFE0A030 : 0xFF4C8C4C) : 0xFF8A8478);
                fontRenderer.drawString("" + (l + 1), tx + 5 - fontRenderer.getStringWidth("" + (l + 1)) / 2, ty + 1, 0xFFFFFF);
                if (mx >= tx && mx < tx + 10 && my >= ty && my < ty + 10) {
                    List<String> tip = new ArrayList<>();
                    tip.add("§eLayer " + (l + 1) + (on ? "" : " §7(hidden)"));
                    for (Map.Entry<String, Integer> e : v.layerCount(l).entrySet()) tip.add("§7" + e.getValue() + " x " + e.getKey());
                    tip.add("§8click: show / hide · right-click: only this one");
                    hoverText = tip;
                }
            }
            button(x + PW - 48, ty - 1, 48, GuideHologram.active() ? "Holo off" : "Hologram", mx, my);
            if (mx >= x + PW - 48 && mx < x + PW && my >= ty - 1 && my < ty + 11)
                hoverText = Arrays.asList("§bHologram projector", "§7Shows " + (v.layer < 0 ? "layer 1" : "layer " + (v.layer + 1)) + " where you look,", "§7the console / controller facing you.", "§8Sneak + G clears it.");
        }

        @Override boolean click(GuiGuide g, int x, int y, int mx, int my, int b) {
            int vy = y + VY, by = y + PH - 38, ty = by + 17, n = v.layers();
            for (int i = 0; i < 4; i++) if (mx >= x + PW - 50 + i * 12 && mx < x + PW - 39 + i * 12 && my >= vy + 2 && my < vy + 15) {
                if (i == 0) v.yaw -= 45; else if (i == 1) v.yaw += 45; else if (i == 2) v.zoom = Math.min(5f, v.zoom * 1.25f); else v.zoom = Math.max(0.4f, v.zoom / 1.25f);
                return true;
            }
            if (mx >= x && mx < x + PW && my >= vy && my < vy + VH) { drag = v; lastMx = mx; lastMy = my; return true; }
            if (in(mx, my, x, by, 14)) { v.layer = v.layer < 0 ? n - 1 : v.layer == 0 ? -1 : v.layer - 1; GuiGuide.this.click(); return true; }
            if (in(mx, my, x + 34, by, 14)) { v.layer = v.layer + 1 >= n ? -1 : v.layer + 1; GuiGuide.this.click(); return true; }
            if (in(mx, my, x + 52, by, 24)) { v.layer = -1; Arrays.fill(v.hidden, false); GuiGuide.this.click(); return true; }
            if (v.mt != null && v.sp != null && in(mx, my, x + 80, by, 80)) { v.toggleMode(); GuiGuide.this.click(); return true; }
            for (int l = 0; l < n && l < 12; l++) {
                int tx = x + l * 11;
                if (mx >= tx && mx < tx + 10 && my >= ty && my < ty + 10) {
                    if (b == 1) v.layer = v.layer == l ? -1 : l;
                    else if (l < v.hidden.length) v.hidden[l] = !v.hidden[l];
                    GuiGuide.this.click();
                    return true;
                }
            }
            if (mx >= x + PW - 48 && mx < x + PW && my >= ty - 1 && my < ty + 11) {
                if (GuideHologram.active()) { GuideHologram.clear(true); GuiGuide.this.click(); return true; }
                GuideHologram.project(v, Math.max(0, v.layer));
                mc.displayGuiScreen(null);
                return true;
            }
            return false;
        }

        private boolean in(int mx, int my, int bx, int by, int bw) { return mx >= bx && mx < bx + bw && my >= by && my < by + 13; }
    }

    private void button(int x, int y, int w, String t, int mx, int my) {
        boolean over = mx >= x && mx < x + w && my >= y && my < y + 13;
        Gui.drawRect(x, y, x + w, y + 13, over ? 0xFF9C7A44 : 0xFF6E5432);
        Gui.drawRect(x + 1, y + 1, x + w - 1, y + 12, over ? 0xFFD8B474 : 0xFFC2A066);
        fontRenderer.drawString(t, x + (w - fontRenderer.getStringWidth(t)) / 2, y + 3, 0x2B1D0E);
    }

    private void slot(int x, int y) {
        Gui.drawRect(x, y, x + 18, y + 18, 0xFF8B8B8B);
        Gui.drawRect(x, y, x + 17, y + 1, 0xFF373737);
        Gui.drawRect(x, y, x + 1, y + 17, 0xFF373737);
        Gui.drawRect(x + 1, y + 17, x + 18, y + 18, 0xFFFFFFFF);
        Gui.drawRect(x + 17, y + 1, x + 18, y + 18, 0xFFFFFFFF);
    }

    /** a GUI-local rect -> GL scissor (screen pixels, bottom-left origin) */
    private void scissor(int x, int y, int w, int h) {
        int f = new net.minecraft.client.gui.ScaledResolution(mc).getScaleFactor();
        double sx = left + x * s, sy = top + y * s;
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor((int) (sx * f), (int) (mc.displayHeight - (sy + h * s) * f), (int) (w * s * f), (int) (h * s * f));
    }

    // ---- items ------------------------------------------------------------------------------------------------------
    private static final Map<String, ItemStack> STACKS = new HashMap<>();

    static ItemStack stack(String id) {
        return STACKS.computeIfAbsent(id, k -> {
            int at = k.indexOf('@');
            Item i = Item.getByNameOrId(at < 0 ? k : k.substring(0, at));
            if (i == null) { RailMap.LOG.warn("[IR Extras] guide: no item {}", k); return new ItemStack(net.minecraft.init.Blocks.BARRIER); }
            return new ItemStack(i, 1, at < 0 ? 0 : Integer.parseInt(k.substring(at + 1)));
        });
    }

    private void item(ItemStack st, int x, int y, int mx, int my) {
        if (st.isEmpty()) return;
        RenderHelper.enableGUIStandardItemLighting();
        GlStateManager.enableDepth();
        itemRender.renderItemAndEffectIntoGUI(st, x, y);
        GlStateManager.disableDepth();
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableLighting();
        if (mx >= x && mx < x + 16 && my >= y && my < y + 16) hoverStack = st;
    }

    private boolean open(ItemStack st) {
        Entry e = GuideClient.entryFor(st);
        if (e == null || (view.mode == Mode.ENTRY && e.id.equals(view.id))) return false;
        go(Mode.ENTRY, e.id);
        return true;
    }

    // ---- frame ------------------------------------------------------------------------------------------------------
    private int lx(int mx) { return (int) ((mx - left) / s); }
    private int ly(int my) { return (int) ((my - top) / s); }

    @Override
    public void drawScreen(int mouseX, int mouseY, float pt) {
        drawDefaultBackground();
        layout();
        int mx = lx(mouseX), my = ly(mouseY);
        hoverStack = ItemStack.EMPTY;
        hoverText = null;
        GlStateManager.pushMatrix();
        GlStateManager.translate(left, top, 0);
        GlStateManager.scale(s, s, 1);
        GlStateManager.color(1, 1, 1, 1);
        // chapter tabs (behind the cover)
        mc.getTextureManager().bindTexture(TEX);
        for (int i = 0; i < GuideBook.CHAPTERS.size(); i++) {
            GuideBook.Chapter c = GuideBook.CHAPTERS.get(i);
            boolean here = view.mode == Mode.CHAPTER && view.id.equals(c.id) || view.mode == Mode.ENTRY && GuideBook.ENTRIES.containsKey(view.id) && GuideBook.ENTRIES.get(view.id).chapter == c;
            int ty = 26 + i * 23, tx = here ? -28 : -24;
            mc.getTextureManager().bindTexture(TEX);
            GlStateManager.color(1, 1, 1, 1);
            drawModalRectWithCustomSizedTexture(tx, ty, 384, 0, 32, 22, 512, 512);
        }
        // bookmark ribbons
        for (int i = 0; i < GuideClient.BOOKMARKS.size() && i < 9; i++) {
            mc.getTextureManager().bindTexture(TEX);
            GlStateManager.color(1, 1, 1, 1);
            drawModalRectWithCustomSizedTexture(BW - 8, 30 + i * 21, 416, 0, 30, 20, 512, 512);
        }
        mc.getTextureManager().bindTexture(TEX);
        GlStateManager.color(1, 1, 1, 1);
        drawModalRectWithCustomSizedTexture(0, 0, 0, 0, BW, BH, 512, 512);
        for (int i = 0; i < GuideBook.CHAPTERS.size(); i++) {
            GuideBook.Chapter c = GuideBook.CHAPTERS.get(i);
            int ty = 26 + i * 23;
            item(stack(c.icon), -20, ty + 3, mx, my);
            if (mx >= -28 && mx < 0 && my >= ty && my < ty + 22) { hoverText = Collections.singletonList("§e" + c.title); hoverStack = ItemStack.EMPTY; }
        }
        for (int i = 0; i < GuideClient.BOOKMARKS.size() && i < 9; i++) {
            Entry e = GuideBook.ENTRIES.get(GuideClient.BOOKMARKS.get(i));
            int by = 30 + i * 21;
            if (e != null) item(stack(e.icon), BW + 4, by + 2, -1, -1);
            if (e != null && mx >= BW - 2 && mx < BW + 22 && my >= by && my < by + 20) hoverText = Collections.singletonList("§c★ §f" + e.title);
        }
        // top bar
        headerButton(26, 11, 0, mx, my, "Contents");
        headerButton(42, 11, 1, mx, my, back.isEmpty() ? null : "Back");
        headerButton(58, 11, 2, mx, my, fwd.isEmpty() ? null : "Forward");
        headerButton(74, 11, 3, mx, my, "Bookmarks");
        if (view.mode == Mode.ENTRY) headerButton(230, 11, GuideClient.BOOKMARKS.contains(view.id) ? 5 : 4, mx, my, GuideClient.BOOKMARKS.contains(view.id) ? "Remove bookmark" : "Bookmark this page");
        String crumb = crumb();
        fontRenderer.drawString(fontRenderer.trimStringToWidth(crumb, 132), 94, 13, 0xD8C8A0);
        fontRenderer.drawString(search.getText().isEmpty() && !search.isFocused() ? "§8search..." : "", 252, 13, 0);
        search.drawTextBox();
        // pages
        int sp = view.spread;
        for (int side = 0; side < 2; side++) {
            int pi = sp * 2 + side;
            if (pi >= pages.size()) continue;
            Page p = pages.get(pi);
            int px = side == 0 ? LX : RX;
            for (int k = 0; k < p.els.size(); k++) p.els.get(k).draw(this, px, PY + p.ys.get(k), mx, my);
            String num = "" + (pi + 1);
            fontRenderer.drawString(num, px + PW / 2 - fontRenderer.getStringWidth(num) / 2, BH - 24, FAINT);
        }
        int n = (pages.size() + 1) / 2;
        if (sp > 0) arrow(LX - 4, BH - 27, 6, mx, my);
        if (sp < n - 1) arrow(RX + PW - 14, BH - 27, 7, mx, my);
        GlStateManager.popMatrix();
        if (!hoverStack.isEmpty()) {
            List<String> tip = hoverStack.getTooltip(mc.player, ITooltipFlag.TooltipFlags.NORMAL);
            Entry e = GuideClient.entryFor(hoverStack);
            if (e != null && !(view.mode == Mode.ENTRY && e.id.equals(view.id))) tip.add("§9Click: " + e.title);
            drawHoveringText(tip, mouseX, mouseY);
        } else if (hoverText != null) drawHoveringText(hoverText, mouseX, mouseY);
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableLighting();
    }

    private String crumb() {
        return switch (view.mode) {
            case HOME -> "Engineer's Handbook";
            case CHAPTER -> { GuideBook.Chapter c = chapter(view.id); yield c == null ? "" : c.title; }
            case ENTRY -> { Entry e = GuideBook.ENTRIES.get(view.id); yield e == null || e.chapter == null ? "" : e.chapter.title; }
            case SEARCH -> "Search";
            case MARKS -> "Bookmarks";
        };
    }

    /** an icon from the art sheet (row of 14 px icons at y 240) */
    private void headerButton(int x, int y, int icon, int mx, int my, String tip) {
        boolean over = tip != null && mx >= x && mx < x + 14 && my >= y - 2 && my < y + 12;
        mc.getTextureManager().bindTexture(TEX);
        if (tip == null) GlStateManager.color(0.45f, 0.45f, 0.45f, 1);
        else if (over) GlStateManager.color(1f, 0.9f, 0.6f, 1);
        else GlStateManager.color(1, 1, 1, 1);
        drawModalRectWithCustomSizedTexture(x, y - 2, icon * 14, 242, 14, 14, 512, 512);
        GlStateManager.color(1, 1, 1, 1);
        if (over) hoverText = Collections.singletonList(tip);
    }

    private void arrow(int x, int y, int icon, int mx, int my) {
        boolean over = mx >= x && mx < x + 18 && my >= y && my < y + 12;
        mc.getTextureManager().bindTexture(TEX);
        GlStateManager.color(over ? 1f : 0.85f, over ? 0.75f : 0.85f, over ? 0.45f : 0.85f, 1);
        drawModalRectWithCustomSizedTexture(x, y, 98 + (icon - 6) * 18, 242, 18, 12, 512, 512);
        GlStateManager.color(1, 1, 1, 1);
    }

    // ---- input ------------------------------------------------------------------------------------------------------
    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) throws java.io.IOException {
        int mx = lx(mouseX), my = ly(mouseY);
        search.mouseClicked(mx, my, button);
        if (button == 3 || button == 4) return;
        if (my >= 9 && my < 23) {
            if (mx >= 26 && mx < 40) { go(Mode.HOME, ""); return; }
            if (mx >= 42 && mx < 56) { history(true); return; }
            if (mx >= 58 && mx < 72) { history(false); return; }
            if (mx >= 74 && mx < 88) { go(Mode.MARKS, ""); return; }
            if (view.mode == Mode.ENTRY && mx >= 230 && mx < 244) {
                if (!GuideClient.BOOKMARKS.remove(view.id)) GuideClient.BOOKMARKS.add(view.id);
                GuideClient.save();
                click();
                return;
            }
        }
        for (int i = 0; i < GuideBook.CHAPTERS.size(); i++) {
            int ty = 26 + i * 23;
            if (mx >= -28 && mx < 0 && my >= ty && my < ty + 22) { go(Mode.CHAPTER, GuideBook.CHAPTERS.get(i).id); return; }
        }
        for (int i = 0; i < GuideClient.BOOKMARKS.size() && i < 9; i++) {
            int by = 30 + i * 21;
            if (mx >= BW - 2 && mx < BW + 22 && my >= by && my < by + 20) { go(Mode.ENTRY, GuideClient.BOOKMARKS.get(i)); return; }
        }
        int n = (pages.size() + 1) / 2;
        if (my >= BH - 27 && my < BH - 15) {
            if (view.spread > 0 && mx >= LX - 4 && mx < LX + 14) { turn(-1); return; }
            if (view.spread < n - 1 && mx >= RX + PW - 14 && mx < RX + PW + 4) { turn(1); return; }
        }
        for (int side = 0; side < 2; side++) {
            int pi = view.spread * 2 + side;
            if (pi >= pages.size()) continue;
            Page p = pages.get(pi);
            int px = side == 0 ? LX : RX;
            for (int k = 0; k < p.els.size(); k++) if (p.els.get(k).click(this, px, PY + p.ys.get(k), mx, my, button)) return;
        }
        if (button == 1) history(true);                                        // right-click on paper: back
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int button, long t) {
        if (drag == null) return;
        int mx = lx(mouseX), my = ly(mouseY);
        drag.yaw += (mx - lastMx) * 1.6f;
        drag.pitch = Math.max(-89, Math.min(89, drag.pitch + (my - lastMy) * 1.6f));
        lastMx = mx; lastMy = my;
    }

    @Override protected void mouseReleased(int mx, int my, int state) { drag = null; }

    @Override
    public void handleMouseInput() throws java.io.IOException {
        super.handleMouseInput();
        int d = Mouse.getEventDWheel();
        if (d == 0) return;
        int mx = lx(Mouse.getEventX() * width / mc.displayWidth), my = ly(height - Mouse.getEventY() * height / mc.displayHeight - 1);
        for (int side = 0; side < 2; side++) {
            int pi = view.spread * 2 + side;
            if (pi >= pages.size()) continue;
            Page p = pages.get(pi);
            int px = side == 0 ? LX : RX;
            for (int k = 0; k < p.els.size(); k++) {
                if (!(p.els.get(k) instanceof Viewer v)) continue;
                int vy = PY + p.ys.get(k) + VY;
                if (mx >= px && mx < px + PW && my >= vy && my < vy + VH) {
                    v.v.zoom = Math.max(0.4f, Math.min(5f, v.v.zoom * (d > 0 ? 1.15f : 1 / 1.15f)));
                    return;
                }
            }
        }
        turn(d > 0 ? -1 : 1);
    }

    @Override
    protected void keyTyped(char c, int key) throws java.io.IOException {
        if (search.isFocused()) {
            if (key == Keyboard.KEY_ESCAPE) { search.setFocused(false); return; }
            if (search.textboxKeyTyped(c, key)) {
                String q = search.getText();
                if (q.trim().isEmpty()) { if (view.mode == Mode.SEARCH) history(true); }
                else if (view.mode == Mode.SEARCH) { view.id = q; view.spread = 0; }
                else go(Mode.SEARCH, q);
                return;
            }
            if (key == Keyboard.KEY_RETURN) { search.setFocused(false); return; }
        }
        if (key == Keyboard.KEY_LEFT || key == Keyboard.KEY_PRIOR) { turn(-1); return; }
        if (key == Keyboard.KEY_RIGHT || key == Keyboard.KEY_NEXT) { turn(1); return; }
        if (key == Keyboard.KEY_BACK) { history(true); return; }
        if (GuideClient.KEY != null && key == GuideClient.KEY.getKeyCode() && key != 0) { mc.displayGuiScreen(null); return; }
        super.keyTyped(c, key);
    }

    /** for tests (/irx guide ...): jump straight to an entry */
    public void show(String id, int spread) {
        if (GuideBook.ENTRIES.containsKey(id)) { go(Mode.ENTRY, id); layout(); view.spread = Math.max(0, Math.min((pages.size() - 1) / 2, spread)); }
    }
}
