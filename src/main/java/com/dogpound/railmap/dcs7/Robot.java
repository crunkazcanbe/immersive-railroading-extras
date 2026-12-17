package com.dogpound.railmap.dcs7;

import java.util.List;

/**
 * The Robotic Welding Cell's 6-axis arm for the teach pendant (batch 7 E #105): base yaw J1, shoulder J2, elbow J3 set
 * where the torch is (J4-J6, the wrist, set its angle and take time to move); 700 + 700 mm links on a 400 mm pedestal.
 * Forward / inverse kinematics (elbow-up), the three seams the cell welds (PLATE: a straight 500 mm butt seam; FRAME: a
 * 300 x 400 mm rectangle; SHAFT: a 160 mm ring round the shaft), and how well a taught path welds them: how much of
 * the seam it covers, how far the torch strays, and the cycle time (air moves at the joint speed, welds at
 * 12 mm / tick).
 */
public final class Robot {
    private Robot() {}
    public static final double L1 = 700, L2 = 700, H = 400;
    public static final double[][] LIM = {{-170, 170}, {-30, 120}, {-160, 0}, {-180, 180}, {-120, 120}, {-180, 180}};
    public static final double WELD_MM_T = 12, JOINT_DEG_T = 8;
    public static final String[] SEAMS = {"PLATE", "FRAME", "SHAFT"};

    /** TCP (mm) of joint angles (deg) */
    public static double[] fk(double[] j) {
        double a1 = Math.toRadians(j[0]), a2 = Math.toRadians(j[1]), a3 = Math.toRadians(j[2]);
        double r = L1 * Math.cos(a2) + L2 * Math.cos(a2 + a3), z = H + L1 * Math.sin(a2) + L2 * Math.sin(a2 + a3);
        return new double[]{r * Math.cos(a1), r * Math.sin(a1), z};
    }

    /** joint angles for a TCP (keeps the wrist joints of `keep`), or null when out of reach / past a limit */
    public static double[] ik(double[] p, double[] keep) {
        double r = Math.hypot(p[0], p[1]), dz = p[2] - H;
        double d = (r * r + dz * dz - L1 * L1 - L2 * L2) / (2 * L1 * L2);
        if (d > 1 || d < -1) return null;
        double a3 = -Math.acos(d);
        double a2 = Math.atan2(dz, r) - Math.atan2(L2 * Math.sin(a3), L1 + L2 * Math.cos(a3));
        double[] j = keep.clone();
        j[0] = Math.toDegrees(Math.atan2(p[1], p[0])); j[1] = Math.toDegrees(a2); j[2] = Math.toDegrees(a3);
        return inLimits(j) ? j : null;
    }

    public static boolean inLimits(double[] j) { for (int i = 0; i < 6; i++) if (j[i] < LIM[i][0] - 1e-6 || j[i] > LIM[i][1] + 1e-6) return false; return true; }

    public static double[][] seam(int prog) {
        switch (prog) {
            case 1: return new double[][]{{800, -200, 200}, {800, 200, 200}, {1100, 200, 200}, {1100, -200, 200}, {800, -200, 200}};
            case 2: {
                double[][] s = new double[17][];
                for (int i = 0; i <= 16; i++) { double a = i * Math.PI / 8; s[i] = new double[]{1000, 80 * Math.cos(a), 350 + 80 * Math.sin(a)}; }
                return s;
            }
            default: return new double[][]{{900, -250, 200}, {900, 250, 200}};
        }
    }

    static double segDist(double[] p, double[] a, double[] b) {
        double[] ab = {b[0] - a[0], b[1] - a[1], b[2] - a[2]};
        double l2 = ab[0] * ab[0] + ab[1] * ab[1] + ab[2] * ab[2];
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((p[0] - a[0]) * ab[0] + (p[1] - a[1]) * ab[1] + (p[2] - a[2]) * ab[2]) / l2));
        double dx = a[0] + ab[0] * t - p[0], dy = a[1] + ab[1] * t - p[1], dz = a[2] + ab[2] * t - p[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
    static double polyDist(double[] p, double[][] poly) { double m = 1e9; for (int i = 1; i < poly.length; i++) m = Math.min(m, segDist(p, poly[i - 1], poly[i])); return m; }
    static double len(double[] a, double[] b) { return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2])); }

    /** a taught point: joints (deg), weld ON for the move that ends here */
    public static final class Pt { public final double[] j; public final boolean weld; public Pt(double[] j, boolean weld) { this.j = j; this.weld = weld; } }

    /** what the path does: cycle ticks, seam coverage 0..1, mean / max stray (mm), weld sigma + bias for the parts */
    public static final class Eval {
        public int ticks, welds;
        public double coverage, mean, max, sigma, bias, weldMm;
        public boolean ok() { return welds > 0; }
        public String verdict() { return welds == 0 ? "NO WELD" : coverage >= 0.95 && mean <= 2 ? "GOOD" : coverage >= 0.8 && mean <= 5 ? "MARGINAL" : "BAD - parts will fail"; }
    }

    public static Eval eval(List<Pt> pts, int prog, int overridePct) {
        Eval e = new Eval();
        double[][] seam = seam(prog);
        double[] home = {0, 0, 0, 0, 0, 0};
        double[] prevJ = home, prevP = fk(home);
        double sum = 0; int n = 0; double ticks = 10;                                   // 10 ticks to load / unload the part
        java.util.List<double[][]> welds = new java.util.ArrayList<>();
        double sp = JOINT_DEG_T * Math.max(10, overridePct) / 100.0;
        for (int k = 0; k <= pts.size(); k++) {
            double[] j = k < pts.size() ? pts.get(k).j : home;
            boolean weld = k < pts.size() && pts.get(k).weld;
            double[] p = fk(j);
            if (weld) {
                double l = len(prevP, p);
                ticks += l / WELD_MM_T;
                e.weldMm += l;
                welds.add(new double[][]{prevP, p});
                int steps = Math.max(1, (int) (l / 5));
                for (int s = 0; s <= steps; s++) {
                    double t = s / (double) steps;
                    double[] q = {prevP[0] + (p[0] - prevP[0]) * t, prevP[1] + (p[1] - prevP[1]) * t, prevP[2] + (p[2] - prevP[2]) * t};
                    double d = polyDist(q, seam);
                    sum += d; n++; e.max = Math.max(e.max, d);
                }
                e.welds++;
            } else {
                double dj = 0;
                for (int i = 0; i < 6; i++) dj = Math.max(dj, Math.abs(j[i] - prevJ[i]));
                ticks += dj / sp;
            }
            prevJ = j; prevP = p;
        }
        e.ticks = (int) Math.ceil(ticks);
        e.mean = n == 0 ? 0 : sum / n;
        int cov = 0, tot = 0;
        for (int i = 1; i < seam.length; i++) {
            int steps = Math.max(1, (int) (len(seam[i - 1], seam[i]) / 5));
            for (int s = 0; s < steps; s++) {
                double t = s / (double) steps;
                double[] q = {seam[i - 1][0] + (seam[i][0] - seam[i - 1][0]) * t, seam[i - 1][1] + (seam[i][1] - seam[i - 1][1]) * t, seam[i - 1][2] + (seam[i][2] - seam[i - 1][2]) * t};
                double best = 1e9;
                for (double[][] w : welds) best = Math.min(best, segDist(q, w[0], w[1]));
                if (best <= 4) cov++;
                tot++;
            }
        }
        e.coverage = tot == 0 ? 0 : cov / (double) tot;
        e.sigma = 0.25 + 0.4 * e.mean;
        e.bias = 0.5 * e.mean + (e.coverage < 0.95 ? (1 - e.coverage) * 12 : 0);
        return e;
    }
}
