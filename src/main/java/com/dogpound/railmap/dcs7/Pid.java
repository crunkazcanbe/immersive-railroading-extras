package com.dogpound.railmap.dcs7;

/**
 * An ISA-form PID block, the way a DCS runs it: output (0-100 %) = Kc (e + 1/Ti ∫e dt + Td dPV/dt), all in % of the
 * transmitter span; reverse acting (PV low -> more heat); derivative on the measurement through a filter (no kick on a
 * setpoint change); integral clamped at the output limits (anti-windup); bumpless MAN -> AUTO. Plus a relay
 * auto-tuner (Åström-Hägglund): it swings the output ±D about the bias, measures the PV's limit cycle (amplitude a,
 * period Pu), and works out Ku = 4D / πa, then Tyreus-Luyben settings Kc = Ku / 3.2, Ti = 2.2 Pu.
 */
public final class Pid {
    public double integ, dterm, out;
    private double prev = Double.NaN;

    /** one execution: pv and sp in % of span, dt seconds; returns the output % */
    public double step(double pv, double sp, double kc, double ti, double td, double dt) {
        double e = sp - pv;
        if (ti > 0) integ += kc * e * dt / ti; else integ = 0;
        double d = 0;
        if (!Double.isNaN(prev) && td > 0) { double raw = -kc * td * (pv - prev) / dt; dterm += (raw - dterm) * 0.3; d = dterm; }
        else dterm = 0;
        prev = pv;
        double u = kc * e + integ + d;
        if (u > 100) { integ -= u - 100; u = 100; }
        if (u < 0) { integ -= u; u = 0; }
        return out = u;
    }

    /** MAN: the operator sets the output; the integral tracks it so AUTO picks up without a bump */
    public void track(double pv, double sp, double kc, double manual) { out = manual; integ = manual - kc * (sp - pv); dterm = 0; prev = pv; }

    public void reset() { integ = 0; dterm = 0; out = 0; prev = Double.NaN; }

    // ---- relay auto-tune ----------------------------------------------------------------------------------------------
    public static final class Relay {
        public final double bias, d;
        public boolean high = true, done;
        public int crossings;
        public double t, ku, pu;
        private double mn = 1e9, mx = -1e9, lastCross = -1, prevCross = -1;
        private final double[] amp = new double[8];
        private final double[] per = new double[8];
        public Relay(double bias, double d) { this.bias = Math.max(d, Math.min(100 - d, bias)); this.d = d; }

        /** feed the PV (% span), returns the output % to apply */
        public double step(double pv, double sp, double dt) {
            t += dt;
            mn = Math.min(mn, pv); mx = Math.max(mx, pv);
            if (high && pv > sp) {
                high = false;
                if (lastCross >= 0) { per[crossings % 8] = t - lastCross; amp[crossings % 8] = (mx - mn) / 2; crossings++; }
                prevCross = lastCross; lastCross = t; mn = 1e9; mx = -1e9;
                if (crossings >= 3) {
                    double a = 0, p = 0;
                    for (int i = crossings - 2; i < crossings; i++) { a += amp[i % 8]; p += per[i % 8]; }
                    a /= 2; p /= 2;
                    if (a > 0.05) { ku = 4 * d / (Math.PI * a); pu = p; done = true; }
                }
            } else if (!high && pv < sp) high = true;
            return high ? bias + d : bias - d;
        }
        public double kc() { return ku / 3.2; }
        public double ti() { return 2.2 * pu; }
    }

    // ---- the heated plant as a transfer function (for the self-test and the screen's "what if") ------------------------
    /** heater lag (the plant's own first-order heat-up), 2 s transport delay and a 3 s thermocouple-in-thermowell lag */
    public static final class Furnace {
        public double temp, meas;
        private final double[] dead = new double[4];
        private int di;
        public final double max;
        public Furnace(double max, double t0) { this.max = max; temp = t0; meas = t0; java.util.Arrays.fill(dead, t0); }
        public double step(double outPct) {
            double tg = 25 + (max - 25) * outPct / 100;
            for (int i = 0; i < 10; i++) temp += (tg - temp) * (tg > temp ? 0.004 : 0.002);
            double delayed = dead[di]; dead[di] = temp; di = (di + 1) % dead.length;
            meas += (delayed - meas) * (0.5 / 3.0);
            return meas;
        }
    }

    /** settles (true) or keeps oscillating: min / max of the last minute of a 400 s step test */
    public static double[] test(double kc, double ti, double td, double max, double spC) {
        Furnace f = new Furnace(max, 25);
        Pid p = new Pid();
        double lo = 1e9, hi = -1e9, sp = (spC - 25) / (max - 25) * 100, pv = 0;
        for (int k = 0; k < 800; k++) {
            pv = (f.meas - 25) / (max - 25) * 100;
            f.step(p.step(pv, sp, kc, ti, td, 0.5));
            if (k >= 680) { lo = Math.min(lo, pv); hi = Math.max(hi, pv); }
        }
        return new double[]{lo, hi, sp};
    }
}
