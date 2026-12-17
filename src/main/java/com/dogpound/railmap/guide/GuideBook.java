package com.dogpound.railmap.guide;

import com.dogpound.railmap.RailMap;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The Engineer's Handbook's text (requested feature): chapters of entries read from
 * assets/irextras/guide/*.txt (format: guide/FORMAT.txt). Plain data, no client classes, so it loads anywhere.
 */
public final class GuideBook {
    private GuideBook() {}

    /** the chapter files, in no particular order (each says its own order) */
    private static final String[] FILES = {"start", "progression", "power", "machines", "faults", "railway", "systems", "features"};

    public enum Kind { PARA, ITEMS, RECIPE, MACHINE, IMAGE, TIP, WARN, TABLE, BREAK }

    public static final class Block {
        public final Kind kind;
        public final String text;
        public final String[] args;
        public Block(Kind kind, String text, String... args) { this.kind = kind; this.text = text; this.args = args; }
    }

    public static final class Entry {
        public final String id, title, icon;
        public Chapter chapter;
        public final List<Block> blocks = new ArrayList<>();
        /** lower-case title + text, for the search box */
        public String plain = "";
        Entry(String id, String title, String icon) { this.id = id; this.title = title; this.icon = icon; }
    }

    public static final class Chapter {
        public final String id, title, icon;
        public final int order;
        public final Entry intro;
        public final List<Entry> entries = new ArrayList<>();
        Chapter(String id, String title, String icon, int order) {
            this.id = id; this.title = title; this.icon = icon; this.order = order;
            intro = new Entry("chapter:" + id, title, icon);
            intro.chapter = this;
        }
    }

    public static final List<Chapter> CHAPTERS = new ArrayList<>();
    public static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();
    /** item id ("irextras:bof", "irextras:part@2") -> the entry that is about it */
    public static final Map<String, Entry> BY_ITEM = new HashMap<>();
    private static final Map<String, Integer> ITEM_RANK = new HashMap<>();
    private static boolean loaded;

    public static synchronized void ensure() { if (!loaded) reload(); }

    public static synchronized void reload() {
        loaded = true;
        CHAPTERS.clear(); ENTRIES.clear(); BY_ITEM.clear(); ITEM_RANK.clear();
        for (String f : FILES) {
            try (InputStream in = GuideBook.class.getResourceAsStream("/assets/" + RailMap.MODID + "/guide/" + f + ".txt")) {
                if (in == null) { RailMap.LOG.warn("[IR Extras] guide chapter {} missing", f); continue; }
                parse(f, new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
            } catch (Exception ex) { RailMap.LOG.warn("[IR Extras] guide chapter {} unreadable: {}", f, ex.toString()); }
        }
        CHAPTERS.sort(Comparator.comparingInt(c -> c.order));
        for (Chapter c : CHAPTERS) {
            index(c.intro);
            for (Entry e : c.entries) index(e);
        }
    }

    private static void parse(String file, BufferedReader r) throws java.io.IOException {
        Chapter ch = null;
        Entry cur = null;
        StringBuilder para = new StringBuilder();
        String line;
        int n = 0;
        while ((line = r.readLine()) != null) {
            n++;
            String t = line.trim();
            if (t.startsWith("#")) continue;
            if (!t.startsWith("@")) {
                if (t.isEmpty() || t.startsWith("- ") || t.matches("^\\d+[.)] .*")) flush(cur, para);
                if (t.isEmpty()) continue;
                else { if (para.length() > 0) para.append(' '); para.append(t); }
                continue;
            }
            flush(cur, para);
            int sp = t.indexOf(' ');
            String cmd = sp < 0 ? t.substring(1) : t.substring(1, sp), rest = sp < 0 ? "" : t.substring(sp + 1).trim();
            String[] f = rest.split("\\|");
            for (int i = 0; i < f.length; i++) f[i] = f[i].trim();
            switch (cmd) {
                case "chapter" -> {
                    ch = new Chapter(f[0], at(f, 1, f[0]), at(f, 2, "irextras:guide_book"), Integer.parseInt(at(f, 3, "500")));
                    CHAPTERS.add(ch);
                    cur = ch.intro;
                }
                case "entry" -> {
                    if (ch == null) { RailMap.LOG.warn("[IR Extras] guide {}:{} entry before @chapter", file, n); continue; }
                    cur = new Entry(f[0], at(f, 1, f[0]), at(f, 2, ch.icon));
                    cur.chapter = ch;
                    if (ENTRIES.put(cur.id, cur) != null) RailMap.LOG.warn("[IR Extras] guide entry id {} twice ({}:{})", cur.id, file, n);
                    ch.entries.add(cur);
                }
                default -> {
                    if (cur == null) continue;
                    switch (cmd) {
                        case "page" -> cur.blocks.add(new Block(Kind.BREAK, ""));
                        case "item" -> cur.blocks.add(new Block(Kind.ITEMS, "", rest.split("\\s+")));
                        case "recipe" -> cur.blocks.add(new Block(Kind.RECIPE, "", rest.split("\\s+")));
                        case "machine" -> cur.blocks.add(new Block(Kind.MACHINE, "", rest));
                        case "image" -> cur.blocks.add(new Block(Kind.IMAGE, "", rest.split("\\s+")));
                        case "tip" -> cur.blocks.add(new Block(Kind.TIP, rest));
                        case "warn" -> cur.blocks.add(new Block(Kind.WARN, rest));
                        case "table" -> cur.blocks.add(new Block(Kind.TABLE, "", f));
                        default -> RailMap.LOG.warn("[IR Extras] guide {}:{} unknown @{}", file, n, cmd);
                    }
                }
            }
        }
        flush(cur, para);
    }

    private static String at(String[] f, int i, String d) { return i < f.length && !f[i].isEmpty() ? f[i] : d; }

    private static void flush(Entry e, StringBuilder para) {
        if (e != null && para.length() > 0) e.blocks.add(new Block(Kind.PARA, para.toString()));
        para.setLength(0);
    }

    private static void index(Entry e) {
        StringBuilder s = new StringBuilder(e.title).append(' ');
        for (Block b : e.blocks) {
            s.append(b.text).append(' ');
            switch (b.kind) {
                case MACHINE -> claim(machineItem(b.args[0]), e, 0);
                case RECIPE -> claim(b.args[0], e, 2);
                case ITEMS -> { for (String a : b.args) claim(a, e, 3); }
                case TABLE -> s.append(String.join(" ", b.args)).append(' ');
                default -> { }
            }
        }
        if (!e.id.startsWith("chapter:")) claim(e.icon, e, 1);
        e.plain = s.toString().toLowerCase(Locale.ROOT).replaceAll("\\*\\*|`|§.", "");
    }

    private static void claim(String item, Entry e, int rank) {
        if (item == null || item.isEmpty()) return;
        Integer have = ITEM_RANK.get(item);
        if (have != null && have <= rank) return;
        ITEM_RANK.put(item, rank);
        BY_ITEM.put(item, e);
    }

    /** the item of a full-size machine's spec: a factory plant's controller, else the machine itself */
    public static String machineItem(String spec) {
        return RailMap.MODID + ":" + (spec.startsWith("factory_") ? spec.substring(8) : spec);
    }

    /** the entry about an item (exact meta first, then any meta) */
    public static Entry forItem(String id, int meta) {
        ensure();
        Entry e = BY_ITEM.get(id + "@" + meta);
        if (e == null && meta == 0) e = BY_ITEM.get(id);
        if (e == null) e = BY_ITEM.get(id);
        return e;
    }

    public static List<Entry> search(String q) {
        ensure();
        List<Entry> title = new ArrayList<>(), body = new ArrayList<>();
        String[] words = q.toLowerCase(Locale.ROOT).trim().split("\\s+");
        for (Entry e : ENTRIES.values()) {
            boolean all = true;
            for (String w : words) if (!e.plain.contains(w)) { all = false; break; }
            if (!all) continue;
            (e.title.toLowerCase(Locale.ROOT).contains(words[0]) ? title : body).add(e);
        }
        title.addAll(body);
        return title;
    }
}
