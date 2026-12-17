package com.dogpound.railmap.fac11;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.wire.IWiredGear;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Plant SCADA Hub (her ChatGPT factory list #27, 12-11): the plant-wide supervisory desk. Where the DCS Operator Station
 * runs one factory's process plants (48 blocks), the hub sees EVERY machine of the plant within 128 blocks - factory
 * plants and the full-size IR Extras machines - plus the safety and logistics systems (F+G panels, AGV fleets, cells,
 * condition monitors, sorters, twin walls).
 * <ul>
 *   <li>OVERVIEW: every machine as a tile coloured by state (RUN / STOP / FAULT / E-STOP / TRIP / BURNT / DEAD); click
 *   one for its faceplate.</li>
 *   <li>ALARMS: the plant-wide alarm list (every category, worst first) - ACK, SILENCE; a new critical alarm sounds the
 *   horn.</li>
 *   <li>HISTORIAN: plant kW, machines running and standing alarms, and the selected machine's kW / bearing temperature /
 *   vibration - 10 minutes at 5 s or 1 hour at 30 s.</li>
 *   <li>FACEPLATE: remote START / STOP / RESET / E-STOP of the selected machine (START / STOP need the ENGINEER key).</li>
 *   <li>SYSTEMS: the state line of every safety / logistics system in range.</li>
 * </ul>
 * The desk: PLANT ESD mushroom (every machine in range E-stopped and its breaker opened, latched until RESET ALL), the
 * horn, ACK, SILENCE, ENGINEER key, counters. 12 V + 120 / 240 V AC.
 */
public class TileScadaHub extends DcsTile {
    public static int RANGE = 128;
    final List<Long> seen = new ArrayList<>();
    long sel;
    boolean longSpan, silenced;
    int lastCrit;
    final Trend kw10 = new Trend(120), run10 = new Trend(120), alm10 = new Trend(120), kw60 = new Trend(120), run60 = new Trend(120), alm60 = new Trend(120);
    final Trend sKw = new Trend(120), sTemp = new Trend(120), sVib = new Trend(120);
    final Trend trMw = new Trend(120), rgMw = new Trend(120);   // R2: traction draw / regen back, MW at 5 s
    final Trend hz1 = new Trend(120), gen1 = new Trend(120), load1 = new Trend(120);   // R3: island Hz, generation, load at 1 s
    int tick5;

    @Override public String wiredName() { return "Plant SCADA hub " + tag(); }
    @Override protected double watts() { return 420; }
    boolean esd() { return ctl.get("m_esd") == 1; }
    boolean engineer() { return ctl.get("k_eng") == 1; }

    List<Plant> plants() {
        List<Plant> l = new ArrayList<>();
        for (long p : seen) { Plant x = Plant.at(world, BlockPos.fromLong(p)); if (x != null) l.add(x); }
        return l;
    }

    List<AlarmManager.Alarm> alarms() {
        List<AlarmManager.Alarm> l = new ArrayList<>();
        double r2 = (double) RANGE * RANGE;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all())
            if (a.active && (a.pos == 0 || BlockPos.fromLong(a.pos).distanceSq(pos) <= r2)) l.add(a);
        l.sort(Comparator.comparingInt((AlarmManager.Alarm a) -> a.sev.ordinal()).thenComparingLong(a -> -a.last));
        return l;
    }

    @Override
    public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        return seen.size() + " machines · " + alarms().size() + " alarms" + (esd() ? " · §cPLANT ESD" : "");
    }

    @Override public int wiredLamp() { return !live() ? 3 : esd() ? 2 : 1; }

    @Override
    public void gearInfo(Map<String, Object> m) {
        List<Plant> l = plants();
        int run = 0; double kw = 0;
        for (Plant p : l) { if (p.running()) run++; kw += p.kw(); }
        m.put("machines", l.size()); m.put("running", run); m.put("kw", Math.round(kw)); m.put("alarms", alarms().size()); m.put("esd", esd() ? 1 : 0);
    }

    @Override
    protected void second() {
        boolean on = live();
        if (age % 100 < 20 || seen.isEmpty()) { seen.clear(); for (Plant p : Plant.scan(world, pos, RANGE)) seen.add(p.pos.toLong()); }
        List<Plant> l = plants();
        if (esd() && powered()) for (Plant p : l) if (!p.estopped() || p.term != null && !p.tripped()) p.esd("plant ESD at SCADA hub " + tag());
        int run = 0, flt = 0; double kw = 0;
        for (Plant p : l) { if (p.running()) run++; String s = p.state(); if (!s.equals("RUN") && !s.equals("STOP")) flt++; kw += p.kw(); }
        List<AlarmManager.Alarm> al = alarms();
        int crit = 0, unack = 0;
        for (AlarmManager.Alarm a : al) { if (a.sev == AlarmManager.Sev.CRITICAL) crit++; if (!a.acked) unack++; }
        if (crit > lastCrit) silenced = false;
        lastCrit = crit;
        if (on && crit > 0 && !silenced && age % 40 < 20) world.playSound(null, pos, SoundEvents.BLOCK_NOTE_PLING, SoundCategory.BLOCKS, 1.2f, 0.6f);
        HubPower.sample(this);                                                       // R3: 1 s frequency trend
        if (++tick5 % 5 == 0) {
            kw10.add((float) kw); run10.add(run); alm10.add(al.size());
            double[] tr = tractionMw(); trMw.add((float) tr[0]); rgMw.add((float) tr[1]);
            if (tick5 % 30 == 0) { kw60.add((float) kw); run60.add(run); alm60.add(al.size()); }
            Plant s = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
            if (s != null) { sKw.add((float) s.kw()); sTemp.add((float) s.bearingTemp()); sVib.add((float) s.vibration(world.rand)); }
        }
        put("almL", on && unack > 0 ? (age % 40 < 20 ? 1 : 0) : on && !al.isEmpty() ? 1 : 0);
        put("critL", on && crit > 0); put("esdL", on && esd()); put("runL", on && run > 0); put("fltL", on && flt > 0);
        put("engL", on && engineer());
        text("d_plants", on ? "MCH " + l.size() + " RUN " + run : "");
        text("d_kw", on ? String.format(Locale.ROOT, "%.0f KW", kw) : "");
        text("d_alm", on ? "ALM " + al.size() + (unack > 0 ? " NEW " + unack : "") : "");
        put("g_load", (int) Math.min(100, l.isEmpty() ? 0 : run * 100 / l.size()));
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_esd")) {
            ctl.set(id, ctl.get(id) == 1 ? 0 : 1);
            event(esd() ? "PLANT ESD pressed by " + who(p) : "Plant ESD released by " + who(p) + " - RESET ALL to restore");
            if (esd()) AlarmManager.get(world).raise(world, akey("esd"), AlarmManager.Cat.FAULT, AlarmManager.Sev.CRITICAL, "PLANT ESD at SCADA hub " + tag() + " - every machine within " + RANGE + " blocks shut down", pos, true);
            else AlarmManager.get(world).clear(akey("esd"));
            return esd() ? "§c§lPLANT ESD - every machine in range is being shut down" : "§eESD released - RESET ALL (or each faceplate) to restore";
        }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "sil": silenced = true; return "§7Horn silenced";
            case "rstall": {
                if (esd()) return "§cRelease the ESD mushroom first";
                int n = 0;
                for (Plant x : plants()) if (x.tripped() || x.estopped()) { x.resetEsd(); n++; }
                event("RESET ALL: " + n + " machines (" + who(p) + ")");
                return "§a" + n + " machines reset";
            }
            case "span": longSpan = !longSpan; return "";
            default:
                if (id.startsWith("un:") || id.startsWith("bk:")) { String r = HubPower.push(this, id, p); event(r.replaceAll("§.", "") + " (" + who(p) + ")"); return r; }   // R3
                if (id.startsWith("tf:") || id.startsWith("ti:")) {               // R2: traction feeder breakers / OLE isolators
                    if (!engineer()) return "§cOperating the traction supply needs the ENGINEER key on the hub";
                    long at = Long.parseLong(id.substring(3));
                    String r;
                    if (id.startsWith("ti:")) r = com.dogpound.railmap.ohle.OhleConsole.op(world, 3, String.valueOf(at), who(p) + " (SCADA hub)");
                    else {
                        com.dogpound.railmap.ohle.OhleData.Cb cb = com.dogpound.railmap.ohle.OhleData.get(world).cbs.get(at);
                        r = com.dogpound.railmap.ohle.Ohle.feederOp(world, at, cb != null && cb.state != 0, who(p) + " (SCADA hub)");
                    }
                    event(r.replaceAll("§.", "") + " (" + who(p) + ")");
                    return r;
                }
                if (id.startsWith("sel:")) { sel = Long.parseLong(id.substring(4)); sKw.clear(); sTemp.clear(); sVib.clear(); return ""; }
                if (id.startsWith("fp:")) {
                    Plant x = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
                    if (x == null) return "§cSelect a machine on the OVERVIEW first";
                    String c = id.substring(3);
                    if ((c.equals("start") || c.equals("stop")) && !engineer()) return "§cRemote START / STOP needs the ENGINEER key on the hub";
                    if (c.equals("start") && esd()) return "§cPLANT ESD is active";
                    String r = x.command(c, p);
                    event(x.name() + " " + c.toUpperCase(Locale.ROOT) + " remote (" + who(p) + ")");
                    return r;
                }
                return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        if (jump) { jump = false; page = 3; }
        List<Plant> l = plants();
        Pg s = new Pg("Plant SCADA Hub " + tag(), Recorder.clock(world, world.getTotalWorldTime()) + (esd() ? " §cPLANT ESD" : ""), page, "OVERVIEW", "ALARMS", "HISTORIAN", "FACEPLATE", "SYSTEMS", "EVENTS", "TRACTION", "FREQUENCY", "GENERATION", "PROTECTION", "BLACK START");
        Plant selp = sel == 0 ? null : Plant.at(world, BlockPos.fromLong(sel));
        switch (page) {
            case 1 -> {
                List<AlarmManager.Alarm> al = alarms();
                s.line("§7" + al.size() + " active alarm(s) within " + RANGE + " blocks, worst first");
                int n = 0;
                for (AlarmManager.Alarm a : al) {
                    if (n++ >= 16) { s.line("§8... " + (al.size() - 16) + " more"); break; }
                    String c = switch (a.sev) { case CRITICAL -> "§c"; case MAJOR -> "§6"; case MINOR -> "§e"; default -> "§7"; };
                    s.line(c + (a.acked ? "" : "§l") + a.sev.name().charAt(0) + " " + Recorder.clock(world, a.last).replaceAll(".* ", "") + " §r" + c + a.text);
                }
                s.button("ack", "ACK ALL", Pg.AMBER).button("sil", "SILENCE", Pg.GREY);
            }
            case 2 -> {
                s.span(longSpan ? "last 1 h (30 s)" : "last 10 min (5 s)");
                double kmax = 50;
                for (Plant x : l) kmax += x.running() ? x.kw() : 0;
                s.pen("kW", Pg.CYAN, 0, Math.max(100, kmax * 1.3), Double.NaN, (longSpan ? kw60 : kw10).get());
                s.pen("RUN", Pg.GREEN, 0, Math.max(4, l.size()), Double.NaN, (longSpan ? run60 : run10).get());
                s.pen("ALM", Pg.RED, 0, 20, Double.NaN, (longSpan ? alm60 : alm10).get());
                if (selp != null && !longSpan) {
                    s.pen("SEL kW", Pg.BLUE, 0, Math.max(20, selp.kw() * 2), Double.NaN, sKw.get());
                    s.pen("BRG", Pg.AMBER, 0, 120, 85, sTemp.get());
                    s.pen("VIB", Pg.PURPLE, 0, 12, 7.1, sVib.get());
                }
                s.line("§7Pens: plant kW, machines running, standing alarms" + (selp != null ? ", and " + selp.name() + " (10 min view)" : " - select a machine for its own pens"));
                s.button("span", longSpan ? "10 MIN" : "1 HOUR", Pg.BLUE);
            }
            case 3 -> {
                if (selp == null) s.line("§7Select a machine on the OVERVIEW (click its tile)");
                else selp.faceplate(s, world);
                if (!engineer()) s.line("§8START / STOP from here need the ENGINEER key on the desk");
            }
            case 4 -> {
                s.line("§7Safety + logistics systems within " + RANGE + " blocks");
                int n = 0;
                double r2 = (double) RANGE * RANGE;
                for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) {
                    if (!(t instanceof IWiredGear g) || t == this || t.getPos().distanceSq(pos) > r2) continue;
                    String pk = t.getClass().getName();
                    if (!(pk.contains(".fac11.") || pk.contains("TileFgPanel") || pk.contains("Agv") || pk.contains("TileFirePanel") || pk.contains("TileMes") || pk.contains("TileVision") || pk.contains("TileDcsStation") || pk.contains("TileQualityLab") || pk.contains("TileAsrs")))
                        continue;
                    if (n++ >= 16) break;
                    String st = g.gearState();
                    s.line("§f" + (t instanceof com.dogpound.railmap.wire.IWiredMachine wm ? wm.wiredName() : t.getBlockType().getLocalizedName()) + " §7" + (st.length() > 70 ? st.substring(0, 70) : st));
                }
                if (n == 0) s.line("§8none");
            }
            case 5 -> { s.line("§7Operator actions and events"); for (String e : log) s.line("§7" + e); }
            case 6 -> traction(s);
            case 7 -> HubPower.frequency(this, s);
            case 8 -> HubPower.generation(this, s);
            case 9 -> HubPower.protection(this, s);
            case 10 -> HubPower.blackStart(this, s);
            default -> {
                int run = 0; double kw = 0;
                for (Plant x : l) { if (x.running()) run++; kw += x.kw(); }
                s.line(String.format(Locale.ROOT, "§f%d machines§7 · §a%d running§7 · §b%.0f kW§7 · §c%d alarms§7 - click a machine for its faceplate", l.size(), run, kw, alarms().size()));
                int cols = 6, i = 0;
                for (Plant x : l) {
                    if (i >= 36) break;
                    double bx = 1 + (i % cols) * 16.5, by = 2 + (i / cols) * 8;
                    s.box(bx, by, 15.5, 7, x.colour(), x.name().replaceAll(" -?\\d+,-?\\d+$", "") + "/" + x.state(), "sel:" + x.pos.toLong());
                    i++;
                }
                s.button("rstall", "RESET ALL", Pg.BLUE).button("ack", "ACK", Pg.AMBER).button("sil", "SILENCE", Pg.GREY);
            }
        }
        return s.build();
    }

    boolean jump;

    // ------------------------------------------------------------------------------------------------ R2 traction supply
    /** {MW drawn by electric trains, MW they give back} within RANGE */
    double[] tractionMw() {
        double in = 0, back = 0, r2 = (double) RANGE * RANGE;
        com.dogpound.railmap.server.RailProps props = com.dogpound.railmap.server.RailProps.get(world);
        try {
            for (cam72cam.immersiverailroading.entity.LocomotiveDiesel l : cam72cam.mod.world.World.get(world).getEntities(cam72cam.immersiverailroading.entity.LocomotiveDiesel.class)) {
                if (l.isDead() || pos.distanceSq(l.getPosition().x, l.getPosition().y, l.getPosition().z) > r2) continue;
                com.dogpound.railmap.server.RailProps.Props pr = props.peek(l.getUUID());
                if (pr == null || !l.prideElectric) continue;
                if (pr.source == 1) in += pr.kwDraw / 1000.0;
                if (pr.kwRegen > 0 && !pr.regenTo.isEmpty() && !pr.regenTo.equals("resistors")) back += pr.kwRegen / 1000.0;
            }
        } catch (LinkageError | RuntimeException e) { /* IR not loaded */ }
        return new double[]{in, back};
    }

    /** the TRACTION page: OLE sections, feeder breakers (click = open / close), isolators (click = operate), trains */
    void traction(Pg s) {
        double r2 = (double) RANGE * RANGE;
        com.dogpound.railmap.grid.GridData g = com.dogpound.railmap.grid.GridData.get(world);
        com.dogpound.railmap.ohle.OhleData od = com.dogpound.railmap.ohle.OhleData.get(world);
        double[] tr = tractionMw();
        s.line(String.format(Locale.ROOT, "§7Traction supply within %d blocks · §btrains draw %.2f MW§7 · §aregen back %.2f MW§7%s", RANGE, tr[0], tr[1], engineer() ? "" : " · §8ENGINEER key to operate"));
        int i = 0;
        for (com.dogpound.railmap.ohle.Ohle.Section x : com.dogpound.railmap.ohle.Ohle.known(world)) {
            if (BlockPos.fromLong(x.anchor).distanceSq(pos) > r2 || i >= 2) continue;
            String st = x.state();
            int c = st.equals("LIVE") || st.equals("radius-fed") ? Pg.GREEN : st.equals("EARTHED") ? Pg.AMBER : st.equals("FAULT") ? Pg.RED : Pg.GREY;
            s.box(1 + i * 50, 1, 48, 14, c, x.name().replace('/', ',') + " " + st, "noop");   // the mimic is 100 x 50; '/' would split the label
            i++;
        }
        i = 0;
        for (java.util.Map.Entry<Long, com.dogpound.railmap.grid.GridData.Node> en : g.nodes().entrySet()) {
            if (en.getValue().kind != com.dogpound.railmap.grid.GridKind.FEEDER || BlockPos.fromLong(en.getKey()).distanceSq(pos) > r2 || i >= 2) continue;
            com.dogpound.railmap.ohle.OhleData.Cb cb = od.cbs.get(en.getKey());
            int st = cb == null ? 0 : cb.state;
            com.dogpound.railmap.grid.GridData.Net net = g.netOf(BlockPos.fromLong(en.getKey()));
            double mw = en.getValue().drawLast * com.dogpound.railmap.grid.Elec.W_PER_FE_T / 20.0 / 1e6, rg = net == null ? 0 : net.regenLast * com.dogpound.railmap.grid.Elec.W_PER_FE_T / 20.0 / 1e6;
            String lbl = "FDR " + com.dogpound.railmap.ohle.Ohle.xz(BlockPos.fromLong(en.getKey())) + " " + new String[]{"CLOSED", "TRIPPED", "LOCKOUT", "OPEN"}[Math.min(3, st)]
                    + String.format(Locale.ROOT, " %.1fMW", mw) + (rg > 0.005 ? String.format(Locale.ROOT, " RG%.1f", rg) : "");
            s.box(1 + i * 50, 18, 48, 14, st == 0 ? Pg.GREEN : st == 3 ? Pg.GREY : Pg.RED, lbl, "tf:" + en.getKey());
            i++;
        }
        i = 0;
        for (com.dogpound.railmap.ohle.TileIsolator t : com.dogpound.railmap.ohle.TileIsolator.all(world)) {
            if (t.getPos().distanceSq(pos) > r2 || i >= 2) continue;
            s.box(1 + i * 50, 35, 48, 14, t.earthed() ? Pg.AMBER : t.closed() ? Pg.GREEN : Pg.GREY,
                    "ISO " + com.dogpound.railmap.ohle.Ohle.xz(t.getPos()) + " " + (t.moving() ? "MOVING" : t.closed() ? "CLOSED" : "OPEN"), "ti:" + t.getPos().toLong());
            i++;
        }
        s.pen("TRAIN MW", Pg.CYAN, 0, Math.max(2, tr[0] * 1.5), Double.NaN, trMw.get());
        s.pen("REGEN MW", Pg.GREEN, 0, Math.max(2, tr[0] * 1.5), Double.NaN, rgMw.get());
        int n = 0;
        try {
            for (cam72cam.immersiverailroading.entity.LocomotiveDiesel l : cam72cam.mod.world.World.get(world).getEntities(cam72cam.immersiverailroading.entity.LocomotiveDiesel.class)) {
                if (l.isDead() || !l.prideElectric || pos.distanceSq(l.getPosition().x, l.getPosition().y, l.getPosition().z) > r2 || n++ >= 6) continue;
                s.line("§f" + l.getDefinition().name() + " §7" + com.dogpound.railmap.server.Electric.status(world, l));
            }
        } catch (LinkageError | RuntimeException e) { /* IR not loaded */ }
        if (n == 0) s.line("§8no electric trains in range");
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = super.screenAction(p, page, a);
        if (a.startsWith("sel:")) jump = true;                                       // a tile clicked: straight to its faceplate
        return r;
    }

    @Override
    protected void ackAll(EntityPlayer p) {
        for (AlarmManager.Alarm a : alarms()) if (!a.acked) AlarmManager.get(world).ack(a.id, who(p));
    }

    @Override
    protected void store(NBTTagCompound t) { t.setLong("sel", sel); t.setBoolean("span", longSpan); }

    @Override
    protected void restore(NBTTagCompound t) { sel = t.getLong("sel"); longSpan = t.getBoolean("span"); }
}
