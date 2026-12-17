package com.dogpound.railmap.furn10b;

import java.util.*;

/**
 * Raw Furniture Workbench ingredients -> the batch 10 furniture parts (pfPart* ore names). Pure: no game classes, so
 * the self-test runs it and Pride Furniture carries the same table (its realisticParts switch) without needing IR
 * Extras. Anything it has no part for (buckets, books, flower pots, carpet...) stays a raw ingredient.
 * <ul>
 *   <li>planks -> boards (1 per 2), logs -> lumber, sticks -> turned spindles (1 per 2), dye -> a finish;</li>
 *   <li>a chest (the carcass storage) -> drawer boxes + slides on drawer units, else a door panel + 2 hinges (just the
 *   hinges on a metal appliance), and a knob;</li>
 *   <li>iron ingots -> metal shells (1 per 3), nuggets -> a knob, redstone -> control boards, furnace -> heating
 *   element, snow / ice -> compressor, piston -> motor (plus a motor for anything that spins);</li>
 *   <li>glass panes -> glass panels (1 per 2), or an LCD screen on a TV / computer / smart appliance, or a mirror;
 *   glass blocks -> tempered glass;</li>
 *   <li>quartz blocks -> a toilet bowl / tub shell / tiles in the bathroom, else countertop; cauldron -> sink basin;
 *   wool / leather -> cushions (1 per 2) + foam; a bed -> a mattress; countertop_* -> one countertop slab of that
 *   stone.</li>
 * </ul>
 */
public final class PartsMap {
    private PartsMap() {}

    /** one raw ingredient: an item registry name + data (-1 any) or an ore name, and a count */
    public static final class In {
        public final String item, ore; public final int data, n;
        public In(String item, int data, String ore, int n) { this.item = item; this.data = data; this.ore = ore; this.n = n; }
        String key() { return ore != null ? "ore:" + ore : item; }
        @Override public String toString() { return (ore != null ? ore : item + (data >= 0 ? ":" + data : "")) + " x" + n; }
    }

    /** what the realistic recipe needs: an ore name (a part) or a raw item, and a count */
    public static final class Need {
        public final String ore, item; public final int data; public int n;
        Need(String ore, String item, int data, int n) { this.ore = ore; this.item = item; this.data = data; this.n = n; }
        public boolean part() { return ore != null && ore.startsWith("pfPart"); }
        public String label() { return ore != null ? ore : item + (data >= 0 ? ":" + data : ""); }
        @Override public String toString() { return label() + " x" + n; }
    }

    public static final String[] COUNTERS = {"granite", "marble", "quartz", "butcher", "black", "white", "concrete"};

    static int half(int n) { return Math.max(1, (n + 1) / 2); }
    static int third(int n) { return Math.max(1, (n + 2) / 3); }

    static boolean has(String id, String... w) { for (String x : w) if (id.contains(x)) return true; return false; }

    /** is this already a parts recipe (Pride Furniture with realisticParts on hands them over ready) */
    public static boolean realistic(List<In> ins) { for (In i : ins) if (i.ore != null && i.ore.startsWith("pfPart")) return true; return false; }

    public static List<Need> map(String id, String category, List<In> ins) {
        id = id.toLowerCase(Locale.ROOT);
        List<Need> out = new ArrayList<>();
        if (realistic(ins)) { for (In i : ins) add(out, i.ore, i.item, i.data, i.n); return out; }
        if (id.startsWith("countertop_")) {
            String k = id.substring(11);
            for (String c : COUNTERS) if (c.equals(k)) { add(out, "pfPartCountertop" + Character.toUpperCase(c.charAt(0)) + c.substring(1), null, -1, 1); return out; }
            add(out, "pfPartCountertop", null, -1, 1);
            return out;
        }
        boolean drawer = has(id, "drawer", "dresser"), screen = has(id, "tv", "computer", "smart", "scale", "monitor", "laptop") && !has(id, "tv_stand", "stand");
        boolean mirror = has(id, "mirror", "medicine"), spins = has(id, "dishwasher", "washing", "blender", "dryer", "compactor", "fan", "mixer");
        boolean bath = category != null && category.toLowerCase(Locale.ROOT).contains("bath");
        boolean metal = false;
        for (In i : ins) metal |= "minecraft:iron_ingot".equals(i.item);
        boolean screenDone = false, foam = false;
        for (In i : ins) {
            int n = i.n;
            switch (i.key()) {
                case "ore:plankWood", "minecraft:planks" -> add(out, "pfPartBoard", null, -1, half(n));
                case "minecraft:log", "minecraft:log2", "ore:logWood" -> add(out, "pfPartLumber", null, -1, n);
                case "minecraft:stick", "ore:stickWood" -> add(out, "pfPartSpindle", null, -1, half(n));
                case "minecraft:chest" -> {
                    if (drawer) { add(out, "pfPartDrawerBox", null, -1, n); add(out, "pfPartSlide", null, -1, 2 * n); }
                    else if (metal) add(out, "pfPartHinge", null, -1, 2 * n);
                    else { add(out, "pfPartDoorPanel", null, -1, n); add(out, "pfPartHinge", null, -1, 2 * n); }
                    add(out, "pfPartKnob", null, -1, n);
                }
                case "minecraft:dye" -> add(out, "pfPartFinish", null, -1, 1);
                case "minecraft:iron_ingot" -> add(out, "pfPartMetalShell", null, -1, third(n));
                case "minecraft:iron_nugget", "minecraft:gold_nugget" -> add(out, "pfPartKnob", null, -1, 1);
                case "minecraft:redstone" -> add(out, "pfPartBoardPCB", null, -1, n);
                case "minecraft:furnace" -> add(out, "pfPartHeatingElement", null, -1, n);
                case "minecraft:snow", "minecraft:snowball", "minecraft:ice", "minecraft:packed_ice" -> add(out, "pfPartCompressor", null, -1, 1);
                case "minecraft:piston" -> add(out, "pfPartMotor", null, -1, n);
                case "minecraft:cauldron" -> add(out, "pfPartPorcelainSink", null, -1, n);
                case "minecraft:wool", "minecraft:leather" -> { add(out, "pfPartCushion", null, -1, half(n)); if (!foam) { add(out, "pfPartFoam", null, -1, 1); foam = true; } }
                case "minecraft:bed" -> add(out, "pfPartMattress", null, -1, n);
                case "minecraft:glass_pane" -> {
                    if (screen && !screenDone) { add(out, "pfPartScreen", null, -1, 1); screenDone = true; }
                    else if (mirror) add(out, "pfPartMirror", null, -1, 1);
                    else add(out, "pfPartGlassPanel", null, -1, half(n));
                }
                case "minecraft:glass" -> add(out, mirror ? "pfPartMirror" : "pfPartTemperedGlass", null, -1, half(n));
                case "minecraft:quartz_block" -> {
                    if (has(id, "toilet")) add(out, "pfPartPorcelainToilet", null, -1, 1);
                    else if (has(id, "tub", "bath_")) add(out, "pfPartPorcelainTub", null, -1, 1);
                    else if (bath) add(out, "pfPartTile", null, -1, half(n));
                    else add(out, "pfPartCountertop", null, -1, third(n));
                }
                default -> add(out, i.ore, i.ore != null ? null : i.item, i.data, n);
            }
        }
        if (spins && !contains(out, "pfPartMotor")) add(out, "pfPartMotor", null, -1, 1);
        if (has(id, "bed") && !has(id, "bedside") && !contains(out, "pfPartMattress")) add(out, "pfPartMattress", null, -1, 1);
        return out;
    }

    static boolean contains(List<Need> l, String ore) { for (Need x : l) if (ore.equals(x.ore)) return true; return false; }

    static void add(List<Need> l, String ore, String item, int data, int n) {
        for (Need x : l) if (Objects.equals(x.ore, ore) && Objects.equals(x.item, item) && x.data == data) { x.n += n; return; }
        l.add(new Need(ore, item, data, n));
    }

    /** which assembly station fits a part: 0 FRAME, 1 DRAWERS + DOORS, 2 HARDWARE + APPLIANCE, 3 UPHOLSTERY + GLASS */
    public static int station(Need n) {
        String o = n.ore == null ? "" : n.ore;
        if (o.startsWith("pfPartDoor") || o.startsWith("pfPartDrawer") || o.equals("pfPartSlide") || o.equals("pfPartHinge")) return 1;
        if (o.startsWith("pfPartKnob") || o.equals("pfPartMotor") || o.equals("pfPartHeatingElement") || o.equals("pfPartCompressor") || o.equals("pfPartBoardPCB") || o.equals("pfPartScreen")) return 2;
        if (o.equals("pfPartCushion") || o.equals("pfPartFoam") || o.equals("pfPartMattress") || o.equals("pfPartGlassPanel") || o.equals("pfPartTemperedGlass") || o.equals("pfPartMirror")) return 3;
        return 0;
    }

    // ---- self-test ---------------------------------------------------------------------------------------------------
    static List<In> ins(Object... a) {
        List<In> l = new ArrayList<>();
        for (int i = 0; i < a.length; i += 2) {
            String k = (String) a[i]; int n = (Integer) a[i + 1];
            if (k.startsWith("ore:")) l.add(new In(null, -1, k.substring(4), n));
            else { String[] p = k.split("@"); l.add(new In(p[0], p.length > 1 ? Integer.parseInt(p[1]) : -1, null, n)); }
        }
        return l;
    }

    static int need(List<Need> l, String ore) { for (Need x : l) if (ore.equals(x.ore)) return x.n; return 0; }

    public static List<String> selftest() {
        List<String> bad = new ArrayList<>();
        List<Need> cab = map("cabinet_white", "Cabinets", ins("ore:plankWood", 7, "minecraft:dye@15", 1, "minecraft:chest", 1));
        if (need(cab, "pfPartBoard") != 4 || need(cab, "pfPartDoorPanel") != 1 || need(cab, "pfPartHinge") != 2 || need(cab, "pfPartKnob") != 1 || need(cab, "pfPartFinish") != 1) bad.add("cabinet -> " + cab);
        List<Need> dr = map("drawers_oak", "Cabinets", ins("ore:plankWood", 6, "minecraft:chest", 2, "minecraft:dye@15", 1));
        if (need(dr, "pfPartDrawerBox") != 2 || need(dr, "pfPartSlide") != 4 || need(dr, "pfPartHinge") != 0) bad.add("drawers -> " + dr);
        List<Need> fr = map("fridge_basic", "Fridges", ins("minecraft:iron_ingot", 7, "minecraft:snow", 1, "minecraft:chest", 1));
        if (need(fr, "pfPartMetalShell") != 3 || need(fr, "pfPartCompressor") != 1 || need(fr, "pfPartDoorPanel") != 0 || need(fr, "pfPartHinge") != 2) bad.add("fridge -> " + fr);
        List<Need> tv = map("tv", "Living Room", ins("minecraft:glass_pane", 5, "minecraft:redstone", 1, "minecraft:iron_ingot", 1));
        if (need(tv, "pfPartScreen") != 1 || need(tv, "pfPartGlassPanel") != 0 || need(tv, "pfPartBoardPCB") != 1) bad.add("tv -> " + tv);
        List<Need> ts = map("tv_stand", "Living Room", ins("ore:plankWood", 5, "minecraft:chest", 1));
        if (need(ts, "pfPartScreen") != 0) bad.add("tv stand got a screen");
        if (need(map("toilet", "Bathroom", ins("minecraft:quartz_block", 5, "minecraft:bucket", 1)), "pfPartPorcelainToilet") != 1) bad.add("toilet bowl");
        List<Need> toilet = map("toilet", "Bathroom", ins("minecraft:quartz_block", 5, "minecraft:bucket", 1));
        boolean bucket = false; for (Need x : toilet) bucket |= "minecraft:bucket".equals(x.item);
        if (!bucket) bad.add("raw bucket did not pass through");
        if (need(map("bathtub", "Bathroom", ins("minecraft:quartz_block", 5)), "pfPartPorcelainTub") != 1) bad.add("tub shell");
        if (need(map("countertop_granite", "Countertops", ins("minecraft:stone@1", 3, "minecraft:iron_nugget", 1)), "pfPartCountertopGranite") != 1) bad.add("granite counter");
        if (map("countertop_granite", "Countertops", ins("minecraft:stone@1", 3, "minecraft:iron_nugget", 1)).size() != 1) bad.add("countertop takes only the slab");
        List<Need> sofa = map("sofa_pink", "Living Room", ins("minecraft:wool@9", 4, "ore:plankWood", 2));
        if (need(sofa, "pfPartCushion") != 2 || need(sofa, "pfPartFoam") != 1 || need(sofa, "pfPartBoard") != 1) bad.add("sofa -> " + sofa);
        if (need(map("dishwasher", "Appliances", ins("minecraft:iron_ingot", 7, "minecraft:bucket", 1, "minecraft:redstone", 1)), "pfPartMotor") != 1) bad.add("dishwasher motor");
        if (need(map("mirror", "Bathroom", ins("minecraft:gold_nugget", 8, "minecraft:glass_pane", 1)), "pfPartMirror") != 1) bad.add("mirror glass");
        List<Need> bed = map("bed_double_pink", "Bedroom", ins("minecraft:bed", 1, "minecraft:wool@6", 3, "ore:plankWood", 4));
        if (need(bed, "pfPartMattress") != 1 || need(bed, "pfPartCushion") != 2) bad.add("bed -> " + bed);
        List<Need> already = map("x", "y", Collections.singletonList(new In(null, -1, "pfPartHinge", 3)));
        if (already.size() != 1 || need(already, "pfPartHinge") != 3) bad.add("realistic recipe not passed through");
        if (station(new Need("pfPartHinge", null, -1, 1)) != 1 || station(new Need("pfPartMotor", null, -1, 1)) != 2 || station(new Need("pfPartCushion", null, -1, 1)) != 3 || station(new Need("pfPartBoard", null, -1, 1)) != 0) bad.add("station table");
        return bad;
    }
}
