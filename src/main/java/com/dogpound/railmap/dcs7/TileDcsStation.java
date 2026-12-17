package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.factory.Planner;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * DCS Operator Station (batch 7 E #101): the factory control room's 3-wide console - four screens, alarm annunciator,
 * horn, plant-wide ESD. It sees every commissioned factory plant within 48 blocks.
 * <ul>
 *   <li>OVERVIEW: the process mimic - the plants by stage (crushing -> washing -> flotation -> coke / steel -> rolling ->
 *   sleepers -> fabrication, logistics underneath), coloured by state (green RUN, grey STOP, amber FAULT, red E-STOP /
 *   BURNT), the flows between running stages animated; click a plant to open its faceplate;</li>
 *   <li>TRENDS: the selected plant's temperature, load and output rate (4 minutes, 1 s samples);</li>
 *   <li>ALARMS: the alarm summary for the area (any alarm whose position is within range), ACK / SILENCE;</li>
 *   <li>FACEPLATE: START / STOP / RESET / E-STOP the plant and turn its own selectors (selectors need the ENGINEER key);</li>
 *   <li>EVENTS: every operator action (also in the recorder).</li>
 * </ul>
 * The desk: stage annunciator tiles, alarm horn (SILENCE), ACK, ESD mushroom (every plant in range is E-stopped and stays
 * so until each is reset), OPERATOR / ENGINEER key, the plant / alarm / kW counters. 12 V + 120 / 240 V AC.
 */
public class TileDcsStation extends DcsTile {
    static final int RANGE = 48;
    static final Planner.Stage[] STAGES = Planner.Stage.values();
    long sel;
    private boolean silenced, esdDone;
    private int lastAlarmCount;
    private final Map<Long, Trend[]> trends = new HashMap<>();
    private List<TileMachine> seen = Collections.emptyList();

    @Override public String wiredName() { return "DCS operator station " + tag(); }
    @Override protected double watts() { return 450; }
    boolean engineer() { return ctl.get("k_eng") == 1; }
    boolean esd() { return ctl.get("m_esd") == 1; }

    @Override
    public String gearState() {
        if (!powered()) return "dark - no 12 V";
        if (!live()) return "no supply: " + mains.what;
        int run = 0; for (TileMachine m : seen) if (m.planRunning()) run++;
        return seen.size() + " plants, " + run + " running · " + areaAlarms().size() + " alarms" + (esd() ? " · ESD ACTIVE" : "");
    }
    @Override public int wiredLamp() { return !live() ? 3 : esd() || !areaAlarms().isEmpty() ? 2 : 1; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("plants", seen.size()); m.put("alarms", areaAlarms().size()); m.put("esd", esd()); m.put("supply", mains.what); }

    List<AlarmManager.Alarm> areaAlarms() {
        List<AlarmManager.Alarm> l = new ArrayList<>();
        double r2 = (double) RANGE * RANGE;
        for (AlarmManager.Alarm a : AlarmManager.get(world).all())
            if ((a.active || !a.acked) && a.pos != 0 && BlockPos.fromLong(a.pos).distanceSq(pos) <= r2) l.add(a);
        l.sort((x, y) -> Long.compare(y.last, x.last));
        return l;
    }

    @Override
    protected void second() {
        seen = plants(world, pos, RANGE);
        boolean on = live();
        // trends: temperature, load, rate per plant
        Set<Long> keep = new HashSet<>();
        for (TileMachine m : seen) {
            long k = m.getPos().toLong();
            keep.add(k);
            Trend[] t = trends.computeIfAbsent(k, x -> new Trend[]{new Trend(240), new Trend(240), new Trend(240)});
            t[0].add(m.dcsTemp()); t[1].add(m.dcsLoad() * 100); t[2].add(m.planRate());
        }
        trends.keySet().retainAll(keep);
        if (sel != 0 && !keep.contains(sel)) sel = 0;
        // ESD: every plant in range E-stopped once on the way in
        if (esd() && !esdDone && powered()) {
            int n = 0;
            for (TileMachine m : seen) if (!m.dcsEstop()) { m.press("estop", null); n++; }
            esdDone = true;
            event("ESD ACTIVATED - " + n + " plants emergency-stopped");
            AlarmManager.get(world).raise(world, akey("esd"), AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "FACTORY ESD activated at DCS " + tag() + " - every plant E-stopped", pos, true);
        } else if (!esd() && esdDone) { esdDone = false; AlarmManager.get(world).clear(akey("esd")); event("ESD reset - reset and restart the plants one by one"); }
        // alarms + horn
        List<AlarmManager.Alarm> al = areaAlarms();
        int unacked = 0; for (AlarmManager.Alarm a : al) if (!a.acked) unacked++;
        if (unacked > lastAlarmCount) silenced = false;
        lastAlarmCount = unacked;
        if (on && unacked > 0 && !silenced && world.getTotalWorldTime() % 40 < 20) world.playSound(null, pos, com.dogpound.railmap.ModSounds.BUZZER, net.minecraft.util.SoundCategory.BLOCKS, 0.7f, 1.2f);
        long now = world.getTotalWorldTime();
        for (int i = 0; i < STAGES.length; i++) {
            int st = 0;
            for (TileMachine m : seen) {
                if (Planner.Stage.of(m.type()) != STAGES[i]) continue;
                String s = state(m);
                if (!s.equals("RUN") && !s.equals("STOP")) st = Math.max(st, 1);
            }
            put("a" + i, on ? st == 1 ? (unacked > 0 ? 1 : 2) : 0 : 0);
        }
        int run = 0, flt = 0; double kw = 0;
        for (TileMachine m : seen) { if (m.planRunning()) run++; if (!state(m).equals("RUN") && !state(m).equals("STOP")) flt++; kw += m.planRunning() ? m.type().power * com.dogpound.railmap.grid.Elec.W_PER_FE_T * m.dcsLoad() / 1000 : 0; }
        put("horn", on && unacked > 0 && !silenced); put("almL", on && unacked > 0 && now / 10 % 2 == 0); put("esdL", powered() && esd());
        put("engL", on && engineer()); put("fltL", on && flt > 0);
        put("g_load", seen.isEmpty() ? 0 : run * 100 / seen.size());
        text("cnt", String.format(Locale.ROOT, "PLANTS %d RUN %d FLT %d", seen.size(), run, flt));
        text("alm", String.format(Locale.ROOT, "ALARMS %d NEW %d", al.size(), unacked));
        text("kw", String.format(Locale.ROOT, "LOAD %.0f KW", kw));
        text("clk", com.dogpound.railmap.alarm.Recorder.clock(world, now));
        TileMachine s = sel == 0 ? null : plant(world, sel);
        text("selt", s == null ? "NO PLANT SELECTED" : name(s) + " " + state(s));
        for (int i = 0; i < 4; i++) {                                       // the four monitors' headline (the GUI has the detail)
            String l = i < al.size() ? al.get(i).text : "";
            text("m" + i, l.length() > 34 ? l.substring(0, 34) : l);
        }
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_esd")) {
            ctl.set("m_esd", esd() ? 0 : 1);
            if (esd()) PackSounds.play(world, pos, "ctl.mushroom", 1f, 0.8f);
            return esd() ? "§c§lFACTORY ESD - every plant in range is being E-stopped" : "§eESD released - reset each plant at its faceplate";
        }
        if (id.equals("k_eng")) { ctl.set("k_eng", engineer() ? 0 : 1); event("key -> " + (engineer() ? "ENGINEER" : "OPERATOR") + " (" + who(p) + ")"); return "§e" + (engineer() ? "ENGINEER - plant settings unlocked" : "OPERATOR"); }
        return null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        switch (id) {
            case "sil": silenced = true; return "§7Horn silenced";
            case "next": case "prev": {
                if (seen.isEmpty()) return "§7No plants in range";
                int i = 0;
                for (int k = 0; k < seen.size(); k++) if (seen.get(k).getPos().toLong() == sel) i = k;
                i = Math.floorMod(i + (id.equals("next") ? 1 : -1), seen.size());
                sel = seen.get(i).getPos().toLong();
                return "§eSelected " + name(seen.get(i));
            }
            default:
                if (id.startsWith("sel:")) { sel = Long.parseLong(id.substring(4)); return ""; }
                if (id.startsWith("fp:")) return faceplate(id.substring(3), p);
                return null;
        }
    }

    /** a faceplate command on the selected plant */
    private String faceplate(String cmd, EntityPlayer p) {
        TileMachine m = sel == 0 ? null : plant(world, sel);
        if (m == null) return "§cSelect a plant first (OVERVIEW: click it)";
        if (cmd.startsWith("p:")) {
            if (!engineer()) return "§cPlant settings need the ENGINEER key";
            String k = cmd.substring(2);
            Panel.C c = null;
            for (Panel.C x : params(m.type())) if (x.id.equals(k)) c = x;
            if (c == null) return "§7No such setting";
            m.planSet(k, (m.planGet(k) + 1) % c.positions.length);
            event(name(m) + " " + c.label + " -> " + c.positions[m.planGet(k)] + " (" + who(p) + ")");
            return "§e" + m.type().label + ": " + c.label + " " + c.positions[m.planGet(k)];
        }
        if (esd() && cmd.equals("start")) return "§cESD is active - release the ESD mushroom first";
        String r = m.press(cmd, null);
        event(name(m) + " " + cmd.toUpperCase(Locale.ROOT) + " (" + who(p) + ")");
        return r;
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("DCS Operator Station " + tag(), com.dogpound.railmap.alarm.Recorder.clock(world, world.getTotalWorldTime()) + (esd() ? " §cESD" : ""), page, "OVERVIEW", "TRENDS", "ALARMS", "FACEPLATE", "EVENTS");
        TileMachine m = sel == 0 ? null : plant(world, sel);
        switch (page) {
            case 1 -> {
                Trend[] t = m == null ? null : trends.get(sel);
                if (t == null) s.line("§7Select a plant on the OVERVIEW (click its box) or with < / >");
                else {
                    int hot = Math.max(100, m.dcsWorkTemp() > 0 ? (int) (m.dcsWorkTemp() * 1.3) : 200);
                    s.pen("TEMP °C", 0xFF6040, 0, hot, m.dcsWorkTemp() > 0 ? m.dcsWorkTemp() : Double.NaN, t[0].get()).pen("LOAD %", 0x50C0FF, 0, 150, Double.NaN, t[1].get()).pen("RATE /min", 0x60FF60, 0, 60, Double.NaN, t[2].get()).span("last 4 min");
                    s.line("§f" + m.type().label + " §7at " + m.getPos().getX() + "," + m.getPos().getY() + "," + m.getPos().getZ());
                    s.line(m.status());
                }
                s.button("prev", "< PLANT", Pg.GREY).button("next", "PLANT >", Pg.GREY);
            }
            case 2 -> {
                List<AlarmManager.Alarm> al = areaAlarms();
                long now = world.getTotalWorldTime();
                s.line("§7" + al.size() + " alarms within " + RANGE + " blocks (" + lastAlarmCount + " unacknowledged)");
                for (int i = 0; i < Math.min(22, al.size()); i++) {
                    AlarmManager.Alarm a = al.get(i);
                    String c = !a.active ? "§8" : !a.acked ? (now / 10 % 2 == 0 ? "§c" : "§4") : a.sev == AlarmManager.Sev.MAJOR ? "§c" : "§e";
                    s.line(c + com.dogpound.railmap.alarm.Recorder.clock(world, a.last) + " " + a.sev + " " + a.cat.name() + " §f" + a.text + (a.count > 1 ? " §7x" + a.count : "") + (a.acked ? " §7[ACK " + a.ackBy + "]" : ""));
                }
                s.button("ackarea", "ACK ALL", Pg.AMBER).button("sil", "SILENCE", Pg.GREY);
            }
            case 3 -> {
                if (m == null) { s.line("§7No plant selected - click one on the OVERVIEW"); s.button("next", "PLANT >", Pg.GREY); break; }
                s.line("§f§l" + m.type().label + " §7" + m.getPos().getX() + "," + m.getPos().getY() + "," + m.getPos().getZ() + "   §fstate " + state(m));
                s.line(m.status());
                if (!m.planFault().isEmpty()) s.line("§eFault: " + m.planFault());
                if (!m.planHold.isEmpty()) s.line("§dHeld by the production planner: " + m.planHold);
                if (m.dcsHeated()) s.bar("TEMP", m.dcsTemp(), m.dcsMaxTemp(), m.dcsTemp() >= m.dcsWorkTemp() ? Pg.GREEN : Pg.AMBER, f0(m.dcsTemp()) + " / " + m.dcsWorkTemp() + " °C");
                s.bar("LOAD", m.dcsLoad() * 100, 150, Pg.CYAN, f0(m.dcsLoad() * 100) + " %");
                s.bar("BATCH", m.dcsProgress(), 100, Pg.BLUE, m.dcsProgress() + " %");
                s.bar("RATE", m.planRate(), 60, Pg.GREEN, m.planRate() + " /min");
                s.bar("IN BIN", m.dcsBin(), 27 * 64, Pg.GREY, m.dcsBin() + " items");
                s.bar("OUTPUT", m.dcsOutCount(), 27 * 64, Pg.GREY, m.dcsOutCount() + " items");
                s.button("fp:start", "START", Pg.GREEN).button("fp:stop", "STOP", Pg.RED).button("fp:reset", "RESET", Pg.BLUE).button("fp:estop", "E-STOP", Pg.RED).button("next", "PLANT >", Pg.GREY);
                for (Panel.C c : params(m.type())) s.button("fp:p:" + c.id, c.label + " " + c.positions[Math.min(c.positions.length - 1, m.planGet(c.id))], engineer() ? Pg.PURPLE : Pg.GREY);
            }
            case 4 -> { for (String l : log) s.line("§7" + l); if (log.isEmpty()) s.line("§8(no operator actions yet)"); }
            default -> overview(s);
        }
        return s.build();
    }

    /** the mimic: one column per stage, the plants stacked in it; logistics plants along the bottom */
    private void overview(Pg s) {
        double cw = 100.0 / STAGES.length;
        int[] used = new int[STAGES.length];
        double[] lastY = new double[STAGES.length];
        boolean[] running = new boolean[STAGES.length];
        int lx = 0;
        for (int i = 0; i < STAGES.length; i++) s.box(i * cw + 0.5, 0.5, cw - 1, 4, 0x283040, STAGES[i].label.toUpperCase(Locale.ROOT).replace(" (RAIL)", ""), "");
        for (TileMachine m : seen) {
            Planner.Stage st = Planner.Stage.of(m.type());
            String lab = shortName(m.type()) + "/" + state(m) + (m.dcsHeated() ? " " + f0(m.dcsTemp()) + "C" : "");
            if (st == null) {
                if (lx < 8) s.box(lx * 12.5 + 0.5, 42, 11.5, 7, stateColour(m), lab, "sel:" + m.getPos().toLong());
                lx++;
                continue;
            }
            int c = st.ordinal();
            if (used[c] >= 5) continue;
            double y = 6 + used[c] * 7;
            s.box(c * cw + 0.8, y, cw - 1.6, 6, m.getPos().toLong() == sel ? 0x7040B0 : stateColour(m), lab, "sel:" + m.getPos().toLong());
            used[c]++; lastY[c] = y;
            running[c] |= m.planRunning();
        }
        int prev = -1;
        for (int i = 0; i < STAGES.length; i++) {
            if (used[i] == 0) continue;
            if (prev >= 0) s.pipe(prev * cw + cw - 0.8, 9, i * cw + 0.8, 9, running[prev] && running[i] ? 0x30A0D0 : 0x404850, running[prev] && running[i]);
            prev = i;
        }
        s.line("§7" + seen.size() + " plants within " + RANGE + " blocks - click one for its faceplate; flows animate between running stages");
        s.button("ackarea", "ACK ALL", Pg.AMBER).button("sil", "SILENCE", Pg.GREY).button("prev", "< PLANT", Pg.GREY).button("next", "PLANT >", Pg.GREY);
    }

    static String shortName(MachineType t) {
        String l = t.label.toUpperCase(Locale.ROOT);
        String[] w = l.split(" ");
        return w.length >= 2 ? (w[0].length() > 6 ? w[0].substring(0, 6) : w[0]) + " " + (w[1].length() > 5 ? w[1].substring(0, 5) : w[1]) : l.length() > 12 ? l.substring(0, 12) : l;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.equals("ackarea")) {
            if (!live()) return "§cDark";
            int n = 0;
            for (AlarmManager.Alarm a : areaAlarms()) if (!a.acked) { AlarmManager.get(world).ack(a.id, who(p)); n++; }
            silenced = true;
            event(n + " alarms acknowledged (" + who(p) + ")");
            return "§7" + n + " alarms acknowledged";
        }
        return super.controlPress(id, p);
    }

    @Override protected void store(NBTTagCompound t) { t.setLong("sel", sel); t.setBoolean("esdDone", esdDone); }
    @Override protected void restore(NBTTagCompound t) { sel = t.getLong("sel"); esdDone = t.getBoolean("esdDone"); }
}
