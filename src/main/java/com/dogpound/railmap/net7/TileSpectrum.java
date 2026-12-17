package com.dogpound.railmap.net7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.api.Audit;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.safety.RadioNet;
import com.dogpound.railmap.safety.SafetyTicker;
import com.dogpound.railmap.safety.TileRadioMast;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.util.*;

/**
 * Radio Spectrum Analyzer (batch 7 #83): a bench analyzer with a mast antenna, tuned over the GSM-R downlink band
 * (921.2-925.0 MHz, ARFCN 955-974). It receives the REAL radio masts with the same propagation model the trains use
 * (RadioNet: free-space loss at 900 MHz, -30 dB through terrain, roll-off beyond the cell edge), so what it shows is
 * what a cab radio standing here would get. Real instrument behaviour: the noise floor is kTB + noise figure (RBW and
 * the preamp move it; static from a storm raises it), the input attenuator lifts the floor but stops the ADC
 * overloading on a strong nearby mast, MAX HOLD / AVERAGE traces, peak and next-peak markers.
 * <p>
 * Interference is real too: two masts on one channel both heard with a carrier-to-interference ratio under 9 dB means a
 * train here loses its radio (Net7.ci is used by RadioNet's best-server choice). SURVEY lists every cell heard and its
 * clashes; COVERAGE maps best-server level and C/I on a 15 x 15 grid (16-block steps) round the analyzer to find weak
 * spots. RETUNE (AUTH key) moves the marked mast to another channel - saved in the world's frequency plan.
 */
public class TileSpectrum extends P7Tile {
    static final double[] SPAN = {5.0, 1.0, 0.2};
    static final double[] RBW = {30e3, 10e3, 3e3, 100e3};
    static final int[] ATT = {10, 0, 20, 30};
    static final int BINS = 13;

    double cf = 923.2;
    int marked = -1, tuneTo = Net7.ARFCN_LO;
    // live
    final List<Rx> heard = new ArrayList<>();
    final double[] trace = new double[BINS], hold = new double[BINS];
    double nf, peakIn;
    boolean ovld;
    String intf = "";
    String[] cover = new String[0];
    String coverSum = "";

    static final class Rx { TileRadioMast m; int ch; double mhz, dbm, dist; }

    public TileSpectrum() {
        super(new Supply(Elec.Level.AC120, Elec.Level.AC240));
        Arrays.fill(hold, -200);
    }

    @Override public String wiredName() { return "Spectrum analyzer " + pos.getX() + "," + pos.getZ(); }
    @Override public int wiredLamp() { return !live() ? 3 : !intf.isEmpty() ? 2 : 1; }
    @Override public String gearState() {
        return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : String.format(Locale.ROOT, "CF %.1f MHz span %.1f · %d cell(s) heard · floor %.0f dBm%s", cf, span(), heard.size(), nf, intf.isEmpty() ? "" : " · INTERFERENCE " + intf);
    }

    double span() { return SPAN[Math.floorMod(ctl.get("s_span"), SPAN.length)]; }
    double rbw() { return RBW[Math.floorMod(ctl.get("s_rbw"), RBW.length)]; }
    int att() { return ATT[Math.floorMod(ctl.get("s_att"), ATT.length)]; }
    boolean pre() { return ctl.get("s_pre") == 1; }
    int mode() { return Math.floorMod(ctl.get("s_mode"), 3); }     // 0 CLEAR/WRITE, 1 MAX HOLD, 2 AVERAGE
    boolean auth() { return ctl.get("k_auth") == 1; }

    /** displayed noise floor (dBm, referred to the input): kTB + NF, plus the attenuator */
    double floor() { return Net7.noiseFloor(world, rbw(), pre() ? 9 : 24) + att(); }

    /** what a 200 kHz GMSK carrier at level L, offset df MHz from the bin, shows in this RBW */
    static double shown(double level, double df, double rbw) {
        double dens = level + 10 * Math.log10(Math.min(1, rbw / 200e3));
        double a = Math.abs(df);
        if (a <= 0.1) return dens;
        return dens - 30 * (a - 0.1) / 0.1 - 10;      // adjacent-channel roll-off: about -40 dB at the next channel
    }

    static double sum(double a, double b) { return 10 * Math.log10(Math.pow(10, a / 10) + Math.pow(10, b / 10)); }

    void receive() {
        heard.clear();
        double x = pos.getX() + 0.5, y = pos.getY() + 1.5, z = pos.getZ() + 0.5;
        for (TileRadioMast m : SafetyTicker.radioMasts(world)) {
            if (!m.healthy()) continue;
            double d = Math.sqrt(m.getPos().distanceSq(pos));
            if (d > m.radius() * 3.0 + 64) continue;
            Rx r = new Rx();
            r.m = m; r.ch = Net7.channel(world, m); r.mhz = Net7.mhz(r.ch); r.dbm = RadioNet.rssi(world, m, x, y, z); r.dist = d;
            heard.add(r);
        }
        heard.sort((a, b) -> Double.compare(b.dbm, a.dbm));
    }

    /** co-channel clashes heard here: "ARFCN n Cxx/Cyy C/I d dB", empty = clean */
    static String clashes(List<Rx> heard, double floor, StringBuilder all) {
        Map<Integer, List<Rx>> by = new TreeMap<>();
        for (Rx r : heard) if (r.dbm > floor + 3) by.computeIfAbsent(r.ch, k -> new ArrayList<>()).add(r);
        String worst = "";
        double wci = 99;
        for (Map.Entry<Integer, List<Rx>> e : by.entrySet()) {
            List<Rx> l = e.getValue();
            if (l.size() < 2) continue;
            double ci = l.get(0).dbm - l.get(1).dbm;
            String s = String.format(Locale.ROOT, "ARFCN %d %s/%s C/I %.1f dB", e.getKey(), l.get(0).m.cell(), l.get(1).m.cell(), ci);
            if (all != null) all.append(s).append(ci < Net7.CI_MIN ? " INTERFERED" : " ok").append('\n');
            if (ci < Net7.CI_MIN && l.get(0).dbm >= RadioNet.THRESHOLD && ci < wci) { wci = ci; worst = s; }
        }
        return worst;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 13) return;
        double share = mainsTick(live() ? 95 : 0);
        boolean alive = live() && share > 0.5;
        boolean on = powered();
        if (!alive) {
            heard.clear();
            put("pwr", on); put("sup", on && mains.ok);
            for (String l : new String[]{"ovld", "intf", "weak", "swp", "holdl", "prel"}) put(l, false);
            text("d_cf", ""); text("d_mk", ""); text("d_ci", ""); text("d_line", ""); text("d_tune", "");
            return;
        }
        receive();
        nf = floor();
        peakIn = heard.isEmpty() ? -200 : heard.get(0).dbm;
        ovld = peakIn > (pre() ? -30 : -10) + att();
        double lo = cf - span() / 2, step = span() / (BINS - 1);
        for (int i = 0; i < BINS; i++) {
            double f = lo + i * step, v = nf + (world.rand.nextDouble() - 0.5) * 2;
            for (Rx r : heard) { double s = shown(r.dbm, f - r.mhz, rbw()); if (s > nf - 20) v = sum(v, s); }
            if (ovld) v += world.rand.nextDouble() * 6;           // overload: spurious junk
            trace[i] = v;
            hold[i] = mode() == 1 ? Math.max(hold[i], v) : mode() == 2 ? (hold[i] < -150 ? v : hold[i] * 0.8 + v * 0.2) : v;
        }
        String was = intf;
        intf = clashes(heard, nf, null);
        if (!intf.equals(was) && !intf.isEmpty()) event("CO-CHANNEL INTERFERENCE HERE: " + intf);
        standing("intf", !intf.isEmpty(), AlarmManager.Cat.SIGNAL, AlarmManager.Sev.MAJOR, "RADIO INTERFERENCE at analyzer " + at() + ": " + intf);
        Rx mk = marker();
        boolean weak = heard.isEmpty() || heard.get(0).dbm < RadioNet.THRESHOLD;
        put("pwr", on); put("sup", on && mains.ok); put("ovld", ovld); put("intf", !intf.isEmpty()); put("weak", weak); put("swp", age % 40 < 20);
        put("holdl", mode() != 0); put("prel", pre()); put("authl", auth());
        put("g_peak", (int) Math.round(Math.max(0, peakIn + 120)));
        put("g_nf", (int) Math.round(Math.max(0, nf + 140)));
        text("d_cf", String.format(Locale.ROOT, "CF %.3f MHZ SPAN %.1f", cf, span()));
        text("d_mk", mk == null ? "MKR --" : String.format(Locale.ROOT, "MKR %.3f %.1f DBM", mk.mhz, mk.dbm));
        text("d_ci", mk == null ? "" : String.format(Locale.ROOT, "%s ARFCN %d %.0fM", mk.m.cell(), mk.ch, mk.dist));
        text("d_line", ovld ? "ADC OVERLOAD ADD ATTEN" : !intf.isEmpty() ? "INTERFERENCE" : weak ? "WEAK COVERAGE HERE" : String.format(Locale.ROOT, "%d CELLS FLOOR %.0f", heard.size(), nf));
        text("d_tune", String.format(Locale.ROOT, "RETUNE TO %d %.1f", tuneTo, Net7.mhz(tuneTo)));
    }

    Rx marker() {
        if (marked < 0) return null;
        for (Rx r : heard) if (r.m.getPos().toLong() == markPos) return r;
        return null;
    }
    long markPos;

    String peak(boolean next) {
        if (heard.isEmpty()) return "§7No carrier above the noise floor";
        double lo = cf - span() / 2, hi = cf + span() / 2;
        List<Rx> in = new ArrayList<>();
        for (Rx r : heard) if (r.mhz >= lo - 0.1 && r.mhz <= hi + 0.1 && r.dbm > nf + 3) in.add(r);
        if (in.isEmpty()) return "§7No peak in the span";
        int k = 0;
        if (next) { Rx cur = marker(); if (cur != null) { int i = in.indexOf(cur); k = i < 0 ? 0 : (i + 1) % in.size(); } }
        Rx r = in.get(k);
        marked = 1; markPos = r.m.getPos().toLong();
        return String.format(Locale.ROOT, "§bMarker: %s ARFCN %d %.1f MHz %.1f dBm (%.0f m)", r.m.cell(), r.ch, r.mhz, r.dbm, r.dist);
    }

    /** the coverage map: best server level and C/I on a 15 x 15 grid, 16-block steps */
    void coverage() {
        List<TileRadioMast> masts = new ArrayList<>();
        for (TileRadioMast m : SafetyTicker.radioMasts(world)) if (m.healthy()) masts.add(m);
        String[] rows = new String[15];
        int good = 0, marg = 0, none = 0, intfN = 0;
        for (int j = 0; j < 15; j++) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 15; i++) {
                double x = pos.getX() + (i - 7) * 16 + 0.5, z = pos.getZ() + (j - 7) * 16 + 0.5, y = pos.getY() + 1;
                TileRadioMast best = null; double br = -999;
                for (TileRadioMast m : masts) {
                    double dx = x - m.getPos().getX(), dz = z - m.getPos().getZ();
                    if (dx * dx + dz * dz > (double) m.radius() * m.radius() * 2.25) continue;
                    double r = RadioNet.rssi(world, m, x, y, z);
                    if (r > br) { br = r; best = m; }
                }
                char c; String col;
                if (i == 7 && j == 7) { col = "§f"; c = '+'; }
                else if (best == null || br < RadioNet.THRESHOLD) { col = "§c"; c = '#'; none++; }
                else if (Net7.ci(world, best, br, x, y, z) < Net7.CI_MIN) { col = "§d"; c = '#'; intfN++; }
                else if (br < -85) { col = "§e"; c = '#'; marg++; }
                else { col = "§a"; c = '#'; good++; }
                b.append(col).append(c);
            }
            rows[j] = b.toString();
        }
        cover = rows;
        int n = good + marg + none + intfN;
        coverSum = String.format(Locale.ROOT, "%d%% good (>= -85 dBm), %d%% marginal, %d%% NO SERVICE (< %.0f dBm), %d%% INTERFERED (C/I < %.0f dB)", good * 100 / Math.max(1, n), marg * 100 / Math.max(1, n), none * 100 / Math.max(1, n), RadioNet.THRESHOLD, intfN * 100 / Math.max(1, n), Net7.CI_MIN);
        event("COVERAGE SURVEY: " + coverSum);
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "fup": cf = Math.min(926.0, cf + (span() < 1 ? 0.05 : 0.2)); return String.format(Locale.ROOT, "§7CF %.3f MHz", cf);
            case "fdn": cf = Math.max(920.0, cf - (span() < 1 ? 0.05 : 0.2)); return String.format(Locale.ROOT, "§7CF %.3f MHz", cf);
            case "peak": { String l = lockedOut(p); return l != null ? l : peak(false); }
            case "npeak": { String l = lockedOut(p); return l != null ? l : peak(true); }
            case "mkcf": { Rx r = marker(); if (r == null) return "§7Set a marker first (PEAK)"; cf = r.mhz; return String.format(Locale.ROOT, "§7CF = marker %.3f MHz", cf); }
            case "clr": Arrays.fill(hold, -200); return "§7Trace cleared";
            case "aup": tuneTo = Math.min(Net7.ARFCN_HI, tuneTo + 1); return "§7Retune target ARFCN " + tuneTo;
            case "adn": tuneTo = Math.max(Net7.ARFCN_LO, tuneTo - 1); return "§7Retune target ARFCN " + tuneTo;
            case "survey": {
                String l = lockedOut(p); if (l != null) return l;
                StringBuilder b = new StringBuilder();
                clashes(heard, nf, b);
                event("SURVEY: " + heard.size() + " cell(s) heard" + (b.length() == 0 ? ", no co-channel pairs" : ": " + b.toString().trim().replace('\n', ';')));
                return "§b" + heard.size() + " cell(s) heard - see the SURVEY page";
            }
            case "cover": { String l = lockedOut(p); if (l != null) return l; coverage(); return "§bCoverage map done - COVERAGE page: " + coverSum; }
            case "retune": {
                String l = lockedOut(p); if (l != null) return l;
                if (!auth()) return "§eTurn the AUTH key - retuning a mast changes the frequency plan";
                Rx r = marker();
                if (r == null) return "§eMark the mast to retune first (PEAK / NEXT PEAK)";
                int was = r.ch;
                Net7Data d = Net7Data.get(world);
                d.freq.put(r.m.getPos().toLong(), tuneTo); d.markDirty(); Net7.replan(world);
                Audit.log(world, Audit.Src.PANEL, who(p), r.m.getPos(), "radio mast " + r.m.cell(), "retune ARFCN", "" + was, "" + tuneTo, "ok");
                event("RETUNED cell " + r.m.cell() + " ARFCN " + was + " -> " + tuneTo + " by " + who(p));
                return String.format(Locale.ROOT, "§aCell %s now on ARFCN %d (%.1f MHz)", r.m.cell(), tuneTo, Net7.mhz(tuneTo));
            }
            case "autoplan": {
                String l = lockedOut(p); if (l != null) return l;
                if (!auth()) return "§eTurn the AUTH key";
                Rx r = marker();
                if (r == null) return "§eMark a mast first";
                Net7Data d = Net7Data.get(world);
                if (d.freq.remove(r.m.getPos().toLong()) == null) return "§7Cell " + r.m.cell() + " is already on the automatic plan";
                d.markDirty(); Net7.replan(world);
                event("Cell " + r.m.cell() + " back on the automatic frequency plan by " + who(p));
                return "§aCell " + r.m.cell() + " back on the automatic plan";
            }
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Radio Spectrum Analyzer " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : ovld ? "§cOVERLOAD" : !intf.isEmpty() ? "§cINTERFERENCE" : "§aSWEEPING",
                page, "SPECTRUM", "SURVEY", "COVERAGE", "LOG");
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§7GSM-R downlink, threshold %.0f dBm, co-channel C/I needs %.0f dB. Floor here %.0f dBm (RBW %.0f kHz, preamp %s, atten %d dB%s)",
                        RadioNet.THRESHOLD, Net7.CI_MIN, nf, rbw() / 1e3, pre() ? "ON" : "OFF", att(), world.isThundering() ? ", STORM STATIC" : ""));
                Rx mk = marker();
                for (Rx r : heard) {
                    int same = 0; for (Rx o : heard) if (o != r && o.ch == r.ch && o.dbm > nf + 3) same++;
                    s.line(String.format(Locale.ROOT, "%s%s §fARFCN %d %.1f MHz  %s%.1f dBm  §7%.0f m %s", r == mk ? "§e>" : " ", r.m.cell(), r.ch, r.mhz,
                            r.dbm >= -85 ? "§a" : r.dbm >= RadioNet.THRESHOLD ? "§e" : "§c", r.dbm, r.dist, same > 0 ? "§d(co-channel x" + same + ")" : ""));
                }
                if (heard.isEmpty()) s.line("§cNo cell heard - no radio coverage here");
                StringBuilder b = new StringBuilder();
                clashes(heard, nf, b);
                for (String l : b.toString().split("\n")) if (!l.isEmpty()) s.line((l.contains("INTERFERED") ? "§c" : "§7") + l);
                s.button("peak", "PEAK", Scr.BLUE).button("npeak", "NEXT PEAK", Scr.BLUE).button("adn", "ARFCN -", Scr.GREY).button("aup", "ARFCN +", Scr.GREY);
                s.button("retune", "RETUNE " + tuneTo, Scr.AMBER).button("autoplan", "AUTO PLAN", Scr.GREEN).button("survey", "SURVEY", Scr.BLUE);
            }
            case 2 -> {
                if (cover.length == 0) s.line("§7No survey yet - press COVERAGE (15 x 15 points, 16 blocks apart, north up, + = here)");
                for (String r : cover) s.line(r);
                if (!coverSum.isEmpty()) s.line("§7" + coverSum);
                s.line("§a# §7>= -85  §e# §7-85..-95  §c# §7no service  §d# §7co-channel interfered");
                s.button("cover", "COVERAGE", Scr.BLUE);
            }
            case 3 -> logPage(s);
            default -> {
                double lo = cf - span() / 2, step = span() / (BINS - 1);
                double[] tr = mode() == 0 ? trace : hold;
                for (int i = 0; i < BINS; i++) {
                    double f = lo + i * step, v = tr[i];
                    s.bar(String.format(Locale.ROOT, "%.2f", f), v + 130, 100, v > -85 ? 0x30A050 : v > RadioNet.THRESHOLD ? 0xC0A020 : 0x405060, String.format(Locale.ROOT, "%.1f dBm", v));
                }
                Rx mk = marker();
                s.line(String.format(Locale.ROOT, "§7%s  RBW %.0f kHz  ATT %d dB  PRE %s  floor %.0f dBm%s", new String[]{"CLEAR/WRITE", "MAX HOLD", "AVERAGE"}[mode()], rbw() / 1e3, att(), pre() ? "ON" : "OFF", nf,
                        mk == null ? "" : String.format(Locale.ROOT, "  §bMKR %s %.3f MHz %.1f dBm", mk.m.cell(), mk.mhz, mk.dbm)));
                if (ovld) s.line("§cADC OVERLOAD - the strongest carrier is too hot for the mixer: add attenuation");
                s.button("fdn", "< CF", Scr.GREY).button("fup", "CF >", Scr.GREY).button("peak", "PEAK", Scr.BLUE).button("mkcf", "MKR > CF", Scr.BLUE);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        String r = controlPress(a, p);
        return r != null ? r : super.screenAction(p, page, a);
    }

    @Override protected void store(NBTTagCompound t) { t.setDouble("saCf", cf); t.setInteger("saTune", tuneTo); t.setLong("saMark", markPos); t.setInteger("saMarked", marked); }
    @Override protected void restore(NBTTagCompound t) {
        if (!t.hasKey("saCf")) return;
        cf = t.getDouble("saCf"); tuneTo = Math.max(Net7.ARFCN_LO, Math.min(Net7.ARFCN_HI, t.getInteger("saTune"))); markPos = t.getLong("saMark"); marked = t.getInteger("saMarked");
    }
}
