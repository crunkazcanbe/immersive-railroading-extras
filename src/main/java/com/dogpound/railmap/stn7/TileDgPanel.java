package com.dogpound.railmap.stn7;

import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.EntityRollingStock;
import cam72cam.immersiverailroading.entity.Freight;
import cam72cam.immersiverailroading.entity.FreightTank;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.TileContainerTerminal;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.incident.Announcer;
import com.dogpound.railmap.incident.Hazmat;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemContainer;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;

import java.util.*;

/**
 * Dangerous Goods Monitoring Panel (batch 7 #58): the yard's DG desk. Every 2 s it reads the REAL loads in reach -
 * IR tank cars by their fluid, box cars by their cargo, containers on cars and in Container Terminal stacks by their
 * contents - and placards them (incident.Hazmat: UN number + class). It shows the count per hazard class, checks
 * segregation (incompatible classes standing within 20 blocks of each other: explosives next to anything that burns,
 * corrosives beside flammables or toxic gas, radioactives beside explosives), watches every tank car for a LEAK (its
 * load going down while it is moving, or while standing when product transfer is not authorised), and runs the yard's
 * gas detection: vapour (% LEL) and toxic gas (ppm) build from a leak and are cleared by the ventilation fans, which
 * draw their real load from the panel's supply (AUTO: LOW at 5 % LEL, HIGH at 10 %).
 * <p>
 * Select a load (PREV / NEXT): its placard, cordon and the RESPONSE PROCEDURE (Hazmat rules). ISOLATE declares its
 * isolation zone (cordon radius, alarm, players walking in are warned); EVACUATE (mushroom) announces an evacuation at
 * every station inside the cordon. A fire alarm near any dangerous load is critical.
 */
public class TileDgPanel extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final com.dogpound.railmap.ctl.Drawers drawers = new com.dogpound.railmap.ctl.Drawers(this, new String[]{"dr1", "dr2"}, new String[]{"Emergency procedures drawer", "PPE + spill kit cupboard"}, new int[]{9, 18});
    @Override public net.minecraft.inventory.IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); }

    static final int[] RANGE = {48, 96, 160, 32};
    static final String[] FAN = {"AUTO", "OFF", "LOW", "HIGH"};
    static final double[] FAN_ACH = {0, 0, 0.04, 0.12};          // fraction of the yard's air changed per second
    static final double[] FAN_KW = {0, 0, 4, 15};
    /** segregation: kind -> kinds it may not stand beside */
    static final int[][] APART = {{}, {2}, {1, 3}, {2}, {5}, {1, 2, 3, 4, 6}, {5}};

    public static final class Load {
        public String id = "", name = "", where = "";
        public Hazmat.Placard pl;
        public BlockPos at;
        public double amount = -1;      // tank: mB (to watch for leaks)
        public boolean moving;
    }

    final List<Load> loads = new ArrayList<>();
    final Map<String, Double> lastAmt = new HashMap<>();
    final Map<String, Integer> leakS = new HashMap<>();
    final List<String> segs = new ArrayList<>();
    double lel, ppm, leakRate, fanKw;
    int sel = 0, fanNow;
    String leaking = "";
    // the isolation zone (Long.MIN_VALUE = none)
    long isoAt = Long.MIN_VALUE;
    int isoR, isoKind;
    String isoWhat = "";
    boolean fireNear;
    int warnT;

    public TileDgPanel() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240, Elec.Level.AC208, Elec.Level.AC480)); }

    @Override public String wiredName() { return "DG panel " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V" : !live() ? "supply: " + mains.what : dgCount() + " dangerous loads · " + String.format(Locale.ROOT, "%.0f %% LEL", lel) + (leaking.isEmpty() ? "" : " · LEAK " + leaking) + (isoAt != Long.MIN_VALUE ? " · ISOLATION" : ""); }
    @Override public int wiredLamp() { return !live() ? 3 : !leaking.isEmpty() || lel >= 10 || !segs.isEmpty() || fireNear ? 2 : 1; }

    int range() { return RANGE[Math.floorMod(ctl.get("s_range"), RANGE.length)]; }
    int fanSel() { return Math.floorMod(ctl.get("s_fan"), FAN.length); }
    boolean xferOk() { return ctl.get("k_xfer") == 0; }      // key: 0 TRANSFER AUTHORISED, 1 BLOCKED
    int dgCount() { int n = 0; for (Load l : loads) if (l.pl.kind != 0) n++; return n; }
    List<Load> dg() { List<Load> l = new ArrayList<>(); for (Load x : loads) if (x.pl.kind != 0) l.add(x); return l; }

    static boolean apart(int a, int b) { for (int k : APART[a]) if (k == b) return true; for (int k : APART[b]) if (k == a) return true; return false; }

    void scan() {
        loads.clear();
        int r = range();
        double cx = pos.getX() + 0.5, cz = pos.getZ() + 0.5;
        try {
            cam72cam.mod.world.World w = cam72cam.mod.world.World.get(world);
            if (w != null) for (EntityRollingStock s : w.getEntities(EntityRollingStock.class)) {
                if (s.isDead()) continue;
                cam72cam.mod.math.Vec3d p = s.getPosition();
                if (Math.hypot(p.x - cx, p.z - cz) > r || Math.abs(p.y - pos.getY()) > 32) continue;
                Load l = new Load();
                l.id = s.getUUID().toString().substring(0, 8);
                l.name = s.getDefinition() == null ? "car" : s.getDefinition().name();
                l.at = new BlockPos(p.x, p.y, p.z);
                l.where = "car @" + l.at.getX() + " " + l.at.getZ();
                l.pl = Hazmat.of(s);
                l.moving = s instanceof EntityMoveableRollingStock m && m.getCurrentSpeed() != null && Math.abs(m.getCurrentSpeed().metric()) > 2;
                if (s instanceof FreightTank t) l.amount = t.getLiquidAmount();
                if (s instanceof Freight f && f.cargoItems != null) {                 // containers carried on the car
                    for (int i = 0; i < f.cargoItems.getSlotCount(); i++) {
                        ItemStack st = f.cargoItems.get(i).internal;
                        if (ItemContainer.is(st)) { Hazmat.Placard q = boxPlacard(st); if (Hazmat.worse(q.kind, l.pl.kind)) l.pl = q; }
                    }
                }
                loads.add(l);
            }
        } catch (RuntimeException | LinkageError ignored) { }
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) {                // containers in terminal stacks
            if (!(t instanceof TileContainerTerminal ct) || t.isInvalid() || t.getPos().distanceSq(pos) > (double) r * r) continue;
            List<ItemStack> boxes = new ArrayList<>();
            boxes.add(ct.apron); boxes.add(ct.carrying);
            for (ItemStack[] row : ct.rows) Collections.addAll(boxes, row);
            for (ItemStack b : boxes) {
                if (b == null || !ItemContainer.is(b)) continue;
                Load l = new Load();
                l.id = ItemContainer.pretty(b); l.name = "container"; l.at = ct.getPos(); l.where = "terminal @" + ct.getPos().getX() + " " + ct.getPos().getZ();
                l.pl = boxPlacard(b);
                loads.add(l);
            }
        }
        loads.sort((a, b) -> Hazmat.worse(a.pl.kind, b.pl.kind) ? -1 : Hazmat.worse(b.pl.kind, a.pl.kind) ? 1 : a.id.compareTo(b.id));
    }

    /** the worst placard of what is packed in a container */
    static Hazmat.Placard boxPlacard(ItemStack box) {
        Hazmat.Placard best = new Hazmat.Placard();
        for (ItemStack x : ItemContainer.contents(box)) {
            if (x.isEmpty() || x.getItem().getRegistryName() == null) continue;
            Hazmat.Placard q = Hazmat.ofItem(x.getItem().getRegistryName().getPath());
            if (Hazmat.worse(q.kind, best.kind)) best = q;
        }
        return best;
    }

    @Override
    protected void serverTick() {
        if (age % 40 != 17) return;                            // every 2 s
        boolean on = live();
        int fs = fanSel();
        fanNow = !on ? 0 : fs == 0 ? (lel >= 10 || ppm >= 50 ? 3 : lel >= 5 || ppm >= 10 ? 2 : 0) : fs == 1 ? 0 : fs;
        fanKw = FAN_KW[fanNow];
        mainsTick(on ? 200 + fanKw * 1000 : 0);
        postLoad(on ? fanKw * 1000 : 0);
        if (!on) { put("pwr", powered()); put("sup", false); return; }
        scan();
        // leaks: a tank going down while moving, or standing with transfer not authorised
        leakRate = 0; leaking = "";
        Set<String> live = new HashSet<>();
        int vapourKind = 0;
        for (Load l : loads) {
            if (l.amount < 0) continue;
            live.add(l.id);
            Double was = lastAmt.put(l.id, l.amount);
            if (was == null) continue;
            double drop = was - l.amount;
            boolean leak = drop > 5 && (l.moving || !xferOk());
            int s = leak ? leakS.getOrDefault(l.id, 0) + 1 : 0;
            leakS.put(l.id, s);
            if (s >= 2) {
                leakRate += drop / 2;
                if (leaking.isEmpty() || Hazmat.worse(l.pl.kind, vapourKind)) { leaking = (l.pl.kind == 0 ? "" : "UN" + l.pl.un + " ") + l.id; vapourKind = l.pl.kind; }
                if (s == 2) event("LEAK DETECTED: " + l.name + " " + l.id + " " + l.pl.line() + String.format(Locale.ROOT, " losing %.0f mB/s", drop / 2) + (l.moving ? " (moving)" : " (standing, no transfer authorised)"));
            }
        }
        lastAmt.keySet().retainAll(live); leakS.keySet().retainAll(live);
        // gas detection: vapour from the leak, cleared by natural air change + the fans
        double air = 0.01 + FAN_ACH[fanNow];
        boolean flam = vapourKind == 1 || vapourKind == 3 || vapourKind == 5, tox = vapourKind == 2 || vapourKind == 3;
        lel = Math.max(0, lel + (flam ? leakRate * 0.02 : 0) * 2 - lel * air * 2);
        ppm = Math.max(0, ppm + (tox ? leakRate * 0.3 : 0) * 2 - ppm * air * 2);
        lel = Math.min(100, lel); ppm = Math.min(1000, ppm);
        // segregation
        segs.clear();
        List<Load> dg = dg();
        for (int i = 0; i < dg.size(); i++) for (int j = i + 1; j < dg.size(); j++) {
            Load a = dg.get(i), b = dg.get(j);
            if (apart(a.pl.kind, b.pl.kind) && a.at.distanceSq(b.at) < 400) segs.add(Hazmat.KIND[a.pl.kind] + " " + a.id + " beside " + Hazmat.KIND[b.pl.kind] + " " + b.id + String.format(Locale.ROOT, " (%.0f m)", Math.sqrt(a.at.distanceSq(b.at))));
        }
        // fire near a dangerous load
        fireNear = false;
        String fireTxt = "";
        for (AlarmManager.Alarm a : AlarmManager.get(world).all()) {
            if (!a.active || a.cat != AlarmManager.Cat.FIRE || a.pos == 0) continue;
            BlockPos fp = BlockPos.fromLong(a.pos);
            for (Load l : dg) if (l.at.distanceSq(fp) < (double) Hazmat.CORDON[l.pl.kind] * Hazmat.CORDON[l.pl.kind]) { fireNear = true; fireTxt = l.pl.line() + " " + l.id; break; }
            if (fireNear) break;
        }
        // isolation zone: warn players walking in
        if (isoAt != Long.MIN_VALUE && Stn7Config.dgWarnPlayers) {
            BlockPos c = BlockPos.fromLong(isoAt);
            for (EntityPlayer p : world.playerEntities)
                if (p.getDistanceSq(c) < (double) isoR * isoR) p.sendStatusMessage(new TextComponentString("§c⚠ DANGEROUS GOODS ISOLATION ZONE - " + isoWhat + " - leave the area (" + isoR + " m cordon)"), true);
        }
        standing("leak", !leaking.isEmpty(), AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MAJOR, "DG PANEL " + at() + ": LEAK " + leaking);
        standing("lel", lel >= 10, AlarmManager.Cat.FIRE, lel >= 25 ? AlarmManager.Sev.CRITICAL : AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "DG PANEL %s: flammable vapour %.0f %% LEL", at(), lel));
        standing("tox", ppm >= 25, AlarmManager.Cat.INCIDENT, AlarmManager.Sev.MAJOR, String.format(Locale.ROOT, "DG PANEL %s: toxic gas %.0f ppm", at(), ppm));
        standing("seg", !segs.isEmpty(), AlarmManager.Cat.FREIGHT, AlarmManager.Sev.MINOR, "DG PANEL " + at() + ": SEGREGATION " + (segs.isEmpty() ? "" : segs.get(0)));
        standing("fire", fireNear, AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, "DG PANEL " + at() + ": FIRE NEAR DANGEROUS GOODS " + fireTxt);
        if ((lel >= 10 || ppm >= 25 || fireNear) && age % 200 < 40) PackSounds.play(world, pos, "alarm.gas_release", 0.7f, 1f);
        // lamps + displays
        int[] n = new int[7];
        for (Load l : loads) n[l.pl.kind]++;
        for (int k = 1; k <= 6; k++) { put("c" + k, n[k] > 0); text("n" + k, String.valueOf(n[k])); }
        put("pwr", powered()); put("sup", true); put("seg", !segs.isEmpty()); put("leak", !leaking.isEmpty()); put("lel1", lel >= 10); put("lel2", lel >= 25); put("tox", ppm >= 25);
        put("vent", fanNow >= 2); put("iso", isoAt != Long.MIN_VALUE); put("evac", ctl.get("m_evac") == 1); put("fire", fireNear); put("xfer", !xferOk());
        put("g_lel", (int) Math.round(lel)); put("g_ppm", (int) Math.round(ppm)); put("g_fan", fanNow == 3 ? 100 : fanNow == 2 ? 35 : 0);
        sel = dg.isEmpty() ? 0 : Math.floorMod(sel, dg.size());
        Load s = dg.isEmpty() ? null : dg.get(sel);
        text("sel", s == null ? "NO DG IN RANGE" : "UN" + s.pl.un + " CL" + s.pl.cls + " " + s.pl.name);
        text("cord", s == null ? "" : Hazmat.CORDON[s.pl.kind] + "M");
        text("cnt", dg.size() + "/" + loads.size());
        text("line", !leaking.isEmpty() ? "LEAK " + leaking : !segs.isEmpty() ? "SEGREGATION" : fireNear ? "FIRE NEAR DG" : isoAt != Long.MIN_VALUE ? "ISOLATION ACTIVE" : "YARD NORMAL");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        List<Load> dg = dg();
        Load s = dg.isEmpty() ? null : dg.get(Math.floorMod(sel, dg.size()));
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "next": sel++; return dg.isEmpty() ? "§7No dangerous goods in range" : "§b" + describe(dg.get(Math.floorMod(sel, dg.size())));
            case "prev": sel--; return dg.isEmpty() ? "§7No dangerous goods in range" : "§b" + describe(dg.get(Math.floorMod(sel, dg.size())));
            case "proc": {
                if (s == null) return "§7No dangerous load selected";
                if (p != null) for (String l : procedure(s)) p.sendMessage(new TextComponentString(l));
                note("PROCEDURE issued for " + s.pl.line());
                return "§eResponse procedure for " + s.pl.line();
            }
            case "isolate": {
                if (!live()) return "§cPanel dead";
                if (ctl.get("k_auth") != 1) return "§eAUTHORITY key is OFF";
                if (s == null) return "§7Select a dangerous load first";
                isoAt = s.at.toLong(); isoR = Hazmat.CORDON[s.pl.kind]; isoKind = s.pl.kind; isoWhat = s.pl.line();
                AlarmManager.get(world).raise(world, "p7:" + pos.toLong() + ":iso", AlarmManager.Cat.INCIDENT, AlarmManager.Sev.MAJOR,
                        "DG ISOLATION ZONE " + isoR + " m around " + s.at.getX() + "," + s.at.getZ() + ": " + isoWhat, s.at, true);
                event("ISOLATION ZONE " + isoR + " m declared around " + s.name + " " + s.id + " " + isoWhat + " by " + who(p));
                PackSounds.play(world, pos, "alarm.klaxon", 0.8f, 1f);
                return "§cIsolation zone " + isoR + " m declared - " + Hazmat.RULE[s.pl.kind];
            }
            case "reset": {
                if (ctl.get("k_auth") != 1) return "§eAUTHORITY key is OFF";
                if (isoAt != Long.MIN_VALUE) { AlarmManager.get(world).clear("p7:" + pos.toLong() + ":iso"); event("ISOLATION ZONE lifted by " + who(p)); }
                isoAt = Long.MIN_VALUE; lel = Math.min(lel, 1); ppm = Math.min(ppm, 1);
                return "§aIsolation lifted, detectors re-zeroed";
            }
            case "m_evac": {
                boolean now = ctl.get("m_evac") == 0;
                if (now && live()) {
                    BlockPos c = isoAt != Long.MIN_VALUE ? BlockPos.fromLong(isoAt) : s != null ? s.at : pos;
                    int r = isoAt != Long.MIN_VALUE ? isoR : s != null ? Hazmat.CORDON[s.pl.kind] : 64;
                    int n = Announcer.sayNear(world, c.getX(), c.getZ(), Math.max(r, 64), "EVAC", "Dangerous goods emergency. Please leave this area now by the nearest exit, away from the railway.");
                    event("EVACUATION ordered (" + r + " m) by " + who(p) + " - " + n + " PA systems");
                }
                return null;
            }
            case "ack": return "§7" + gearState();
            default:
                if (id.equals("k_xfer")) event("PRODUCT TRANSFER " + (ctl.get("k_xfer") == 0 ? "BLOCKED" : "AUTHORISED") + " by " + who(p));
                return null;
        }
    }

    static String describe(Load l) { return l.pl.line() + " · " + l.name + " " + l.id + " · " + l.where + " · cordon " + Hazmat.CORDON[l.pl.kind] + " m"; }

    static List<String> procedure(Load l) {
        List<String> o = new ArrayList<>();
        o.add("§6━━ RESPONSE PROCEDURE  UN" + l.pl.un + "  CLASS " + l.pl.cls + "  " + l.pl.name + " ━━");
        o.add("§f1. " + Hazmat.RULE[l.pl.kind]);
        o.add("§f2. Cordon " + Hazmat.CORDON[l.pl.kind] + " m - ISOLATE on the DG panel" + (Hazmat.evacuates(l.pl.kind) ? ", EVACUATE the cordon" : ""));
        o.add("§f3. Stop movements on adjacent lines; isolate traction power if the load is flammable or a gas");
        o.add("§f4. Ventilation HIGH; watch % LEL / ppm - nobody enters above 10 % LEL or 25 ppm without breathing apparatus");
        o.add("§f5. Clean-up ~" + Hazmat.cleanup(l.pl.kind) + " s before the line reopens");
        return o;
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Dangerous Goods Monitoring Panel " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : !leaking.isEmpty() ? "§cLEAK" : "§a" + dgCount() + " DG loads", page, "LOADS", "GAS + ZONES", "PROCEDURE", "LOG");
        List<Load> dg = dg();
        Load sl = dg.isEmpty() ? null : dg.get(Math.floorMod(sel, dg.size()));
        switch (page) {
            case 1 -> {
                s.bar("% LEL", lel, 100, lel >= 25 ? 0xC02020 : lel >= 10 ? 0xC08010 : 0x30C060, String.format(Locale.ROOT, "%.1f %%", lel));
                s.bar("TOXIC", ppm, 200, ppm >= 25 ? 0xC02020 : 0x30C060, String.format(Locale.ROOT, "%.0f ppm", ppm));
                s.bar("FANS", fanKw, 15, 0x4080E0, FAN[fanSel()] + " -> " + new String[]{"stopped", "stopped", "LOW", "HIGH"}[fanNow] + String.format(Locale.ROOT, " %.0f kW", fanKw));
                s.line(leaking.isEmpty() ? "§aNo leak" : String.format(Locale.ROOT, "§cLEAK %s · %.0f mB/s", leaking, leakRate));
                s.line("§7Product transfer: " + (xferOk() ? "§aAUTHORISED§7 (a standing tank may load / unload)" : "§cBLOCKED§7 (any drop on a standing tank is a leak)"));
                s.line(isoAt == Long.MIN_VALUE ? "§7No isolation zone" : "§cISOLATION " + isoR + " m around " + BlockPos.fromLong(isoAt).getX() + "," + BlockPos.fromLong(isoAt).getZ() + " - " + isoWhat);
                for (String g : segs) s.line("§6SEGREGATION: " + g);
                s.button("isolate", "ISOLATE", Scr.RED).button("reset", "LIFT / RESET", Scr.GREY);
            }
            case 2 -> {
                if (sl == null) s.line("§7No dangerous load selected");
                else { for (String l : procedure(sl)) s.line(l); s.line("§7" + describe(sl)); }
                s.button("prev", "< PREV", Scr.GREY).button("next", "NEXT >", Scr.GREY).button("proc", "ISSUE", Scr.AMBER);
            }
            case 3 -> logPage(s);
            default -> {
                s.line(String.format(Locale.ROOT, "§fRange %d blocks · %d loads, %d dangerous", range(), loads.size(), dg.size()));
                int i = 0;
                for (Load l : loads) {
                    if (i++ > 22) { s.line("§8... " + (loads.size() - 23) + " more"); break; }
                    boolean me = l == sl;
                    s.line((me ? "§b> " : "  ") + (l.pl.kind == 0 ? "§7" : l.pl.kind == 5 || l.pl.kind == 3 ? "§c" : "§6") + String.format(Locale.ROOT, "%-11s %-22s %s %s%s", Hazmat.KIND[l.pl.kind], l.pl.kind == 0 ? "-" : l.pl.line(), l.where, l.id,
                            l.amount >= 0 ? String.format(Locale.ROOT, " %.0f mB", l.amount) : ""));
                }
                s.button("prev", "< PREV", Scr.GREY).button("next", "NEXT >", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) { drawers.write(t);
        t.setLong("isoAt", isoAt); t.setInteger("isoR", isoR); t.setInteger("isoK", isoKind); t.setString("isoW", isoWhat); t.setDouble("lel", lel); t.setDouble("ppm", ppm);
    }

    @Override
    protected void restore(NBTTagCompound t) { drawers.read(t);
        isoAt = t.hasKey("isoAt") ? t.getLong("isoAt") : Long.MIN_VALUE; isoR = t.getInteger("isoR"); isoKind = t.getInteger("isoK"); isoWhat = t.getString("isoW"); lel = t.getDouble("lel"); ppm = t.getDouble("ppm");
    }
}
