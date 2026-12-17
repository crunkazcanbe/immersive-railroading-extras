package com.dogpound.railmap.irmb9;

import com.dogpound.railmap.grid.Elec;

/**
 * Batch 9 #11: the five Immersive Railroading multiblocks a process-control panel can take over, with where their
 * working tiles sit (IR's own private offsets from the multiblock origin - her IR fork never merges upstream, so they
 * stay put) and the two process variables the panel adds to each (a furnace / heater and a press / pump / pour loop).
 */
public enum IrKind {
    HAMMER("STEAM_HAMMER", "irmb_hammer_panel", "STEAM HAMMER", Elec.Level.AC480, 140,
            o(2, 0, 0), o(2, 0, 0), 0, o(2, 0, 0), 1, o(2, 5, 0), null,
            new Pv("BILLET", "C", 0, 1400, new int[]{1000, 1100, 1150, 1200, 1280}, 1100, 1250, 1000, 1320, 600, 1450, 35),
            new Pv("STEAM", "BAR", 0, 16, new int[]{6, 8, 10, 12, 14}, 9, 12, 5, 15.5, 150, 16, 0.3)),
    PLATE("PLATE_MACHINE", "irmb_plate_panel", "PLATE ROLLING MILL", Elec.Level.MV4160, 900,
            o(2, 0, 14), o(2, 0, 0), 0, o(2, 0, 29), 0, o(1, 4, 14), null,
            new Pv("SLAB FCE", "C", 0, 1400, new int[]{1100, 1180, 1230, 1260, 1300}, 1180, 1270, 1100, 1330, 3000, 1450, 45),
            new Pv("ROLL FORCE", "MN", 0, 40, new int[]{15, 20, 25, 30, 35}, 20, 30, 12, 38, 400, 42, 0.8)),
    RAIL("RAIL_MACHINE", "irmb_rail_panel", "RAIL ROLLING MILL", Elec.Level.MV4160, 1200,
            o(1, 1, 15), o(1, 0, 0), 0, o(1, 0, 29), 0, o(1, 2, 15), null,
            new Pv("BLOOM FCE", "C", 0, 1400, new int[]{1150, 1200, 1240, 1270, 1300}, 1200, 1280, 1150, 1330, 2500, 1450, 40),
            new Pv("STAND LOAD", "MN", 0, 16, new int[]{6, 8, 10, 12, 14}, 8, 12, 5, 15, 300, 17, 0.4)),
    CASTING("CASTING", "irmb_casting_panel", "CASTING BASIN", Elec.Level.MV4160, 300,
            o(3, 2, 3), null, 0, o(1, 0, 14), -1, o(3, 7, 0), o(3, 3, 3),
            new Pv("MELT", "C", 0, 1750, new int[]{1520, 1560, 1590, 1620, 1660}, 1560, 1625, 1530, 1700, 4000, 1760, 25),
            new Pv("POUR", "%", 0, 100, new int[]{20, 40, 60, 80, 100}, 40, 80, 10, 999, 0, 100, 0)),
    BOILER("BOILER_MACHINE", "irmb_boiler_panel", "BOILER ROLLS", Elec.Level.AC480, 220,
            o(2, 0, 4), o(2, 0, 4), 0, o(2, 0, 4), 1, o(5, 0, 3), null,
            new Pv("PLATE", "C", 0, 300, new int[]{20, 80, 120, 160, 220}, 80, 180, 15, 260, 300, 320, 15),
            new Pv("ROLL HYD", "BAR", 0, 320, new int[]{100, 150, 200, 250, 300}, 150, 250, 80, 315, 120, 330, 6));

    /** IR's multiblock name (TileMultiblock.getName()) */
    public final String ir;
    /** our block's registry path */
    public final String id;
    public final String label;
    public final Elec.Level supply;
    /** kW of the machine's drive while running (the RF the panel feeds IR is billed at this) */
    public final double driveKw;
    /** offsets: the crafting tile (its progress is the cycle), the input tile + slot, the output tile + slot (-1 = all), power, molten metal */
    public final int[] crafter, in, out, power, fluid;
    public final int inSlot, outSlot;
    /** the furnace / heater loop and the press / pump / pour loop */
    public final Pv t, p;

    IrKind(String ir, String id, String label, Elec.Level supply, double driveKw, int[] crafter, int[] in, int inSlot, int[] out, int outSlot, int[] power, int[] fluid, Pv t, Pv p) {
        this.ir = ir; this.id = id; this.label = label; this.supply = supply; this.driveKw = driveKw;
        this.crafter = crafter; this.in = in; this.inSlot = inSlot; this.out = out; this.outSlot = outSlot; this.power = power; this.fluid = fluid;
        this.t = t; this.p = p;
    }

    private static int[] o(int x, int y, int z) { return new int[]{x, y, z}; }

    public static IrKind byIr(String name) { for (IrKind k : values()) if (k.ir.equals(name)) return k; return null; }

    /** the nominal of the second loop (middle of its quality window) */
    public double pNom() { return (p.qLo + p.qHi) / 2; }

    /**
     * One process variable: display range, the five setpoints of its selector, the quality window, the interlock
     * minimum (below it the panel holds the machine), the trip (above it the panel trips), the heater / pump kW, where
     * it runs to with the controller in MAN (no thermostat), and how much a fresh charge pulls it down.
     */
    public static final class Pv {
        public final String name, unit;
        public final double lo, hi, qLo, qHi, min, trip, kw, manMax, chargeDrop;
        public final int[] sp;
        Pv(String name, String unit, double lo, double hi, int[] sp, double qLo, double qHi, double min, double trip, double kw, double manMax, double chargeDrop) {
            this.name = name; this.unit = unit; this.lo = lo; this.hi = hi; this.sp = sp; this.qLo = qLo; this.qHi = qHi; this.min = min; this.trip = trip; this.kw = kw;
            this.manMax = manMax; this.chargeDrop = chargeDrop;
        }
    }
}
