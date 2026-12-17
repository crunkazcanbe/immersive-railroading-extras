package com.dogpound.railmap.industry;

import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.Protection;
import com.dogpound.railmap.settings.Setting;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * R3 (12-15): an HVDC converter station (VSC). Two of them joined by a 60 kV DC cable between their "dc" pole
 * terminals make a link; each one's "gen" terminal is its AC side (a grid node of kind HVDC). The one set to SEND
 * (rectifier) takes its power order out of its AC grid; the far one (inverter) puts it, less ~2.5 % converter and
 * line losses, into its own AC grid - which need not run at the same frequency: an asynchronous link.
 * <p>
 * FREQUENCY SUPPORT (on by default): when the receiving island's frequency sags the power order is raised by
 * 10 x the deviation (1 % low = +10 % of rating), so the link helps carry a lost unit. The receiving end is
 * grid-forming: it can energise a dead AC network on its own (a black-start path from the other grid).
 * Both converters must be started (DEBLOCK, the desk's START) with their AC breakers closed by that.
 */
public final class Hvdc {
    final TileIndustry t;
    public boolean on;
    public double pW;                       // power flowing now (sending end), W
    String why = "";
    /** loaded converters: DC pole terminal -> its station's master (so the sending end finds the far end) */
    static final Map<Long, Long> POLES = new HashMap<>();

    Hvdc(TileIndustry t) { this.t = t; }

    double ratingW() {
        try { return Double.parseDouble(t.cfg.text("hvmw").replace(" MW", "")) * 1e6; } catch (RuntimeException e) { return 5e6; }
    }
    boolean sender() { return t.cfg.text("role").startsWith("Send"); }

    BlockPos acPos() { return Station.portPos(t, "gen"); }
    BlockPos dcPos() { return Station.portPos(t, "dc"); }

    GridData.Node ac(GridData d, BlockPos p) {
        GridData.Node n = d.node(p);
        if (n == null || n.kind != GridKind.HVDC) { d.add(p, GridKind.HVDC); n = d.node(p); n.gcb = false; }
        String lv = t.cfg.text("hvac").startsWith("4.16") ? Elec.Level.MV4160.name() : t.cfg.text("hvac").startsWith("480") ? Elec.Level.AC480.name() : Elec.Level.MV13800.name();
        if (!lv.equals(n.level)) { n.level = lv; d.touch(); }
        int kva = (int) (ratingW() / 1000);
        if (n.kva != kva) { n.kva = kva; d.touch(); }
        return n;
    }

    GridData.Node dc(GridData d, BlockPos p) {
        GridData.Node n = d.node(p);
        if (n == null || n.kind != GridKind.HVDC || n.get("dc", 0) != 1) { d.add(p, GridKind.HVDC); n = d.node(p); n.set.put("dc", 1); n.gcb = false; d.touch(); }
        return n;
    }

    /** once a second; false = no terminals (not formed) */
    boolean second() {
        BlockPos ap = acPos(), dp = dcPos();
        if (ap == null || dp == null) return false;
        GridData d = GridData.get(t.getWorld());
        GridData.Node a = ac(d, ap);
        dc(d, dp);
        POLES.put(dp.toLong(), t.getPos().toLong());
        boolean ready = on && t.ctl.get("m_estop") == 0 && t.bigMains.ok(t);
        if (a.gcb != ready) { a.gcb = ready; d.touch(); }
        a.st.put("inv", sender() ? 0 : 1);
        if (!sender()) { a.st.put("pord", 0); return true; }          // the far end is worked by the sending end
        pW = 0;
        Hvdc far = far(d, dp);
        GridData.Net mine = d.netOf(ap), pole = d.netOf(dp);
        if (!ready) { why = !on ? "BLOCKED (press START to deblock)" : "no auxiliary supply / E-STOP"; a.hvdcW = 0; return true; }
        if (far == null) { why = "no far converter on this DC pole (lay 60 kV DC cable, HV-insulated, to the other station's DC terminal)"; return true; }
        if (pole == null || !pole.problem.isEmpty()) { why = "DC pole fault: " + (pole == null ? "?" : pole.problem); return true; }
        if (!far.on || far.sender()) { why = far.sender() ? "both ends set to SEND - set one to RECEIVE" : "far converter BLOCKED"; return true; }
        if (mine == null || !mine.problem.isEmpty()) { why = "AC side dead" + (mine == null ? "" : ": " + mine.problem); return true; }
        BlockPos fap = far.acPos();
        GridData.Node fa = fap == null ? null : d.node(fap);
        if (fa == null || !fa.gcb) { why = "far AC breaker open"; return true; }
        GridData.Net theirs = d.netOf(fap);
        double order = t.cfg.num("hvord") * 1e6 / 10.0;                     // tenths of MW
        if (t.cfg.bool("fsup") && theirs != null && !theirs.utility && Math.abs(1 - theirs.hzPu) > 0.0005) order += (1 - theirs.hzPu) * 5 * ratingW();   // both ways: less when it runs fast
        order = Math.max(0, Math.min(ratingW(), order));
        double ramp = 0.25 * ratingW();
        double last = a.st("pw") * 1000.0;
        double p = last + Math.max(-ramp, Math.min(ramp, order - last));
        long fe = Math.round(p / 100);                                      // 1 FE/s = 100 W
        long got = fe <= 0 ? 0 : d.draw(mine, fe);
        a.drawThis += got;                                                  // the solver sees it as load at this terminal
        pW = got * 100.0;
        double delivered = pW * 0.975;
        fa.energy = Math.min(GridKind.HVDC.capacity, fa.energy + Math.round(delivered / 100));
        fa.hvdcW = delivered;
        a.st.put("pw", (int) Math.round(pW / 1000));
        why = String.format(Locale.ROOT, "SEND %.2f MW (order %.2f) -> %.2f MW delivered, DC %.0f A", pW / 1e6, order / 1e6, delivered / 1e6, pW / 60_000);
        far.pW = delivered; far.why = String.format(Locale.ROOT, "RECEIVE %.2f MW (%s)", delivered / 1e6, theirs == null ? "-" : String.format(Locale.ROOT, "%.2f Hz", theirs.hzPu * 60));
        return true;
    }

    /** the converter at the other end of the DC pole (loaded), null = none */
    Hvdc far(GridData d, BlockPos dp) {
        GridData.Net pole = d.netOf(dp);
        if (pole == null) return null;
        for (long p : pole.nodes) {
            if (p == dp.toLong()) continue;
            GridData.Node n = d.nodes().get(p);
            if (n == null || n.kind != GridKind.HVDC || n.get("dc", 0) != 1) continue;
            Long m = POLES.get(p);
            if (m != null && t.getWorld().getTileEntity(BlockPos.fromLong(m)) instanceof TileIndustry o && o.hvdc != null) return o.hvdc;
        }
        return null;
    }

    String start(String who) {
        if (acPos() == null || dcPos() == null) return "§cNo AC / DC terminals - this converter was built before R3 (place it again)";
        if (!t.bigMains.ok(t)) return "§cNo auxiliary supply (480 V at the Power Inlet) - cooling and valve control need it";
        on = true;
        Recorder.event(t.getWorld(), t.label() + " DEBLOCKED by " + who);
        Protection.event(t.getWorld(), t.label() + " deblocked (" + (sender() ? "SEND" : "RECEIVE") + ")");
        return "§aConverter DEBLOCKED - AC breaker closing";
    }

    String stop(String who) {
        on = false;
        Recorder.event(t.getWorld(), t.label() + " BLOCKED by " + who);
        return "§eConverter BLOCKED - AC breaker open";
    }

    void panel() {
        t.ctl.set("runl", on && pW > 0 ? 1 : 0);
        t.ctl.set("offl", on ? 0 : 1);
        t.ctl.set("fulll", on && pW <= 0 ? 1 : 0);
        t.ctl.set("fel", t.bigMains.ok(t) ? 0 : 1);
        t.ctl.set("feedl", 0);
        t.ctl.set("alarml", on && why.contains("fault") ? 1 : 0);
        t.ctl.set("g_out", (int) Math.min(100, pW * 100 / ratingW()));
        t.ctl.texts.put("d_state", !on ? "BLOCKED" : sender() ? "SEND" : "RECEIVE");
        t.ctl.texts.put("d_out", String.format(Locale.ROOT, "%.2fMW", pW / 1e6));
        t.ctl.texts.put("d_fe", String.format(Locale.ROOT, "%.0fA", pW / 60_000));
        t.status = (on ? "" : "BLOCKED · ") + why;
    }

    void settings(List<Setting> l) {
        l.add(Setting.choice("HVDC", "role", "Role", "SEND = rectifier (takes the power order from this AC grid), RECEIVE = inverter (puts it into this grid, grid-forming)", "Send (rectifier)", "Send (rectifier)", "Receive (inverter)"));
        l.add(Setting.num("HVDC", "hvord", "Power order", "Tenths of MW the sending end transfers", 20, 0, 500, 5, "x0.1 MW"));
        l.add(Setting.choice("HVDC", "hvmw", "Converter rating", "", "5 MW", "1 MW", "2 MW", "5 MW", "10 MW", "50 MW"));
        l.add(Setting.choice("HVDC", "hvac", "AC side", "The AC voltage of its gen terminal", "13.8 kV", "480 V", "4.16 kV", "13.8 kV"));
        l.add(Setting.bool("HVDC", "fsup", "Frequency support", "Raise the transfer when the receiving island's frequency sags, lower it when it runs fast (5 x the deviation)", true));
        if (t.getWorld() != null && !t.getWorld().isRemote) l.add(Setting.info("HVDC", "Now", (on ? "DEBLOCKED · " : "BLOCKED · ") + why));
    }

    void write(NBTTagCompound c) { c.setBoolean("hvOn", on); }
    void read(NBTTagCompound c) { on = c.getBoolean("hvOn"); }
}
