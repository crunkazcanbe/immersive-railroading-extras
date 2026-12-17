package com.dogpound.railmap.industry;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.big.BigSpec;
import com.dogpound.railmap.big.BlockBigMachine;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.GridKind;
import com.dogpound.railmap.grid.Protection;
import com.dogpound.railmap.settings.Setting;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;

import java.util.List;
import java.util.Locale;

/**
 * R3 (12-15): a full-size power station driving the railway grid - the generator behind the industry desk.
 * <p>
 * Its generator terminal (the "gen" port block, 13.8 kV) is a grid node of kind STATION; cable it to a switchyard
 * breaker. The governor is the island model in grid/Frequency: this class tells it the unit's ramp rate, minimum
 * stable load, ceiling (fuel / water) and inertia, and turns the governor's output into energy and fuel burnt.
 * <ul>
 *   <li><b>Coal</b>: slow (boiler warm-up 40 s, 2 %/s ramp, 35 % minimum load), coal from its yard (trains, hoppers).</li>
 *   <li><b>Gas turbine</b>: 12 s start, 12 %/s, any gas (or liquid fuel) piped in.</li>
 *   <li><b>Hydro</b>: 8 s start, 25 %/s, water source blocks in the reservoir behind it; its own battery starts it, so
 *   it is the one that can BLACK START a dead grid. Coal and gas need their 480 V auxiliaries (fans, pumps, fuel
 *   forwarding) through the Power Inlet: lose them and the unit trips.</li>
 * </ul>
 * Protection: generator under-frequency (57 Hz 2 s), loss of auxiliaries, flame failure / no water, E-STOP, and its
 * breakdowns (boiler tube leak, flame-out, governor oil). The GCB auto-synchronises (or closes onto a dead bus).
 */
public final class Station {
    public enum Type {
        COAL("Coal", 20, 0.02, 0.35, 40, 6.0, true),
        GAS("Gas turbine", 10, 0.12, 0.20, 12, 3.5, true),
        HYDRO("Hydro", 6, 0.25, 0.0, 8, 3.0, false);
        public final String label;
        public final int mw;                    // default rating
        public final double ramp, min, startS, h;
        public final boolean aux;               // needs its 480 V auxiliaries to start / run
        Type(String label, int mw, double ramp, double min, double startS, double h, boolean aux) {
            this.label = label; this.mw = mw; this.ramp = ramp; this.min = min; this.startS = startS; this.h = h; this.aux = aux;
        }
        static Type of(IndustryKind k) { return k == IndustryKind.GAS_STATION ? GAS : k == IndustryKind.HYDRO_STATION ? HYDRO : COAL; }
    }

    public static final String[] STATES = {"OFF", "STARTING", "SYNC", "ONLINE", "TRIPPED"};
    static final String[] RATINGS = {"0.5 MW", "1 MW", "2 MW", "5 MW", "10 MW", "20 MW", "50 MW"};
    static final double MJ_PER_COAL = 200, MJ_PER_MB = 0.5;

    final TileIndustry t;
    final Type type;
    public int state;
    double clock, fuelMJ, uf, of, auxLost, flameOut, mwh, used, water = -1, syncHz = 1;
    String why = "";
    public final FluidTank tank = new FluidTank(16000) {
        @Override public boolean canFillFluidType(FluidStack f) { return f != null && gas(f); }
    };

    Station(TileIndustry t) { this.t = t; type = Type.of(t.kind()); }

    static boolean gas(FluidStack f) {
        String n = f.getFluid().getName().toLowerCase(Locale.ROOT);
        return n.contains("gas") || n.contains("methane") || n.contains("propane") || n.contains("butane") || n.contains("hydrogen") || n.contains("ethylene")
                || n.contains("diesel") || n.contains("fuel") || n.contains("ethanol") || n.contains("kerosene") || n.contains("oil");
    }

    // ---- where its terminal is ------------------------------------------------------------------------------------
    /** the gen port block (null = not formed / built before R3: no terminal) */
    BlockPos genPos() { return portPos(t, "gen"); }

    static BlockPos portPos(TileIndustry t, String kind) {
        IBlockState s = t.getWorld().getBlockState(t.getPos());
        if (!BlockBigMachine.formed(s)) return null;
        BigSpec sp = ((BlockBigMachine) s.getBlock()).spec();
        BigSpec.Port p = sp == null ? null : sp.port(kind);
        if (p == null) return null;
        BlockPos at = BigSpec.cell(t.getPos(), s.getValue(BlockBigMachine.FACING), p.dx, p.dy, p.dz);
        return t.getWorld().getTileEntity(at) instanceof com.dogpound.railmap.big.TileBigPort ? at : null;
    }

    double ratingW() {
        String r = t.cfg.text("rating");
        try { return Double.parseDouble(r.replace(" MW", "")) * 1e6; } catch (RuntimeException e) { return type.mw * 1e6; }
    }

    GridData.Node node(GridData d, BlockPos gp) {
        GridData.Node n = d.node(gp);
        if (n == null || n.kind != GridKind.STATION) { d.add(gp, GridKind.STATION); n = d.node(gp); n.gcb = false; n.level = Elec.Level.MV13800.name(); }
        int kva = (int) Math.round(ratingW() / 1000);
        if (n.kva != kva) { n.kva = kva; d.touch(); }
        return n;
    }

    // ---- once a second ----------------------------------------------------------------------------------------------
    /** false = no terminal (old build): the industry runs its old FE way */
    boolean second() {
        BlockPos gp = genPos();
        if (gp == null) return false;
        GridData d = GridData.get(t.getWorld());
        GridData.Node n = node(d, gp);
        GridData.Net net = d.netOf(gp);
        boolean aux = t.bigMains.ok(t), ctl = t.term.powered() || !com.dogpound.railmap.RailMapConfig.bigNeeds12V;
        boolean estop = t.ctl.get("m_estop") == 1;
        double avail = availability();
        // trips
        String trip = null;
        if (estop && state != 0 && state != 4) trip = "E-STOP";
        if (state >= 1 && state <= 3 && type.aux && !aux) { if (++auxLost >= 5) trip = "LOSS OF AUXILIARIES (480 V " + t.bigMains.what(t) + ")"; } else auxLost = 0;
        if (state >= 1 && avail <= 0) { if (++flameOut >= 8) trip = type == Type.HYDRO ? "NO WATER - reservoir empty" : "FLAME FAILURE - out of fuel"; } else flameOut = 0;
        if (state == 3 && n.gcb && n.hz > 0 && n.hz * 60 < 57.0) { if (++uf >= 2) trip = String.format(Locale.ROOT, "81 GENERATOR UNDER-FREQUENCY %.2f Hz", n.hz * 60); } else uf = 0;
        if (state == 3 && n.gcb && n.hz * 60 > 62.4) { if (++of >= 3) trip = String.format(Locale.ROOT, "81O OVER-FREQUENCY / OVERSPEED %.2f Hz (load rejection)", n.hz * 60); } else of = 0;   // R4
        if (state == 3 && t.term.fail != null) trip = "PART FAILED: " + t.term.failText();
        if (state == 3 && t.getWorld().rand.nextInt(60 * 60 * 6) == 0)                // a few times a Minecraft week of running
            trip = type == Type.COAL ? "BOILER TUBE LEAK" : type == Type.GAS ? "COMBUSTOR FLAME-OUT" : "GOVERNOR OIL PRESSURE LOW";
        if (trip != null) trip(n, d, trip);
        // the sequence
        switch (state) {
            case 1 -> {                                                            // purge / warm-up / run-up
                if (type.aux && !aux) { why = "waiting for auxiliaries (480 V)"; break; }
                clock += 1;
                burn(0.05 * ratingW());                                            // warming fuel
                if (clock >= type.startS) { state = 2; clock = 0; event("at speed - synchronising"); }
            }
            case 2 -> {                                                            // auto-synchroniser
                double bus = busHz(d, net, n);
                if (bus < 0) { syncHz = 1; if (++clock >= 2) close(n, d, "closed onto a DEAD bus (black start)"); }
                else if (bus > 0.95 && bus < 1.04) { syncHz = bus; why = String.format(Locale.ROOT, "matching %.2f Hz", bus * 60); if (++clock >= 3) close(n, d, String.format(Locale.ROOT, "synchronised at %.2f Hz", bus * 60)); }
                else { clock = 0; why = String.format(Locale.ROOT, "bus %.2f Hz - too far off to synchronise", bus * 60); }
            }
            case 3 -> {
                if (!n.gcb) { state = 2; clock = 0; event("GCB opened from outside - unit running, ready to resynchronise"); break; }
                double p = Math.max(0, n.pm) * ratingW();
                burn(p);
                // the store the grid draws from: kept topped up to the unit's rating (the shaft carries whatever the load
                // asks; the governor / Frequency decide how well) - fuel is burnt for what it really gives
                n.energy = Math.min(GridKind.STATION.capacity, n.energy + Math.round(Math.max(p, avail * ratingW()) / 100));   // 1 FE/s = 100 W
                mwh += p / 3.6e9;
                why = "";
            }
            default -> {}
        }
        // what the governor may do
        n.gRamp = type.ramp;
        n.gMin = type.min;
        n.gMax = state == 3 ? Math.min(1.0, avail) : 0;
        n.gH = type.h;
        n.speed = state == 0 || state == 4 ? Math.max(0, n.speed - 0.1f) : state == 1 ? (float) Math.min(1, clock / Math.max(1, type.startS)) : n.hz > 0 && n.gcb ? (float) n.hz : (float) syncHz;
        n.st.put("stn", state);
        if (state != 3 && n.gcb) { n.gcb = false; d.touch(); }
        return true;
    }

    /** 0..1: how much of its rating the fuel / water can carry now */
    double availability() {
        switch (type) {
            case HYDRO: {
                if (water < 0 || t.getWorld().getTotalWorldTime() % 200 < 20) water = reservoir();
                return Math.min(1, water / 150.0);                                 // 150 water blocks behind the dam = full output
            }
            case GAS: return fuelMJ > 1 || tank.getFluidAmount() > 0 ? 1 : 0;
            default: return fuelMJ > 1 || coal() > 0 ? 1 : 0;
        }
    }

    /** water source blocks in the reservoir: a 15 x 15 x 6 box behind the machine */
    double reservoir() {
        IBlockState s = t.getWorld().getBlockState(t.getPos());
        EnumFacing f = s.getBlock() instanceof BlockBigMachine ? s.getValue(BlockBigMachine.FACING) : EnumFacing.NORTH;
        BigSpec sp = ((BlockBigMachine) s.getBlock()).spec();
        BlockPos c = BigSpec.cell(t.getPos(), f, 0, 0, sp == null ? 8 : sp.d + 7);
        int n = 0;
        for (BlockPos q : BlockPos.getAllInBoxMutable(c.add(-7, 0, -7), c.add(7, 5, 7)))
            if (t.getWorld().isBlockLoaded(q) && t.getWorld().getBlockState(q).getBlock() == Blocks.WATER && t.getWorld().getBlockState(q).getValue(net.minecraft.block.BlockLiquid.LEVEL) == 0) n++;
        return n;
    }

    int coal() {
        int c = 0;
        for (int i = 0; i < 9; i++) { ItemStack s = t.stock.getStackInSlot(i); if (s.getItem() == Items.COAL) c += s.getCount(); else if (s.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.COAL_BLOCK)) c += 9 * s.getCount(); }
        return c;
    }

    /** spend fuel for watts of output over one second */
    void burn(double watts) {
        if (type == Type.HYDRO) return;
        double need = watts / 1e6 / 0.38;                                          // MJ of fuel at 38 % efficiency
        while (fuelMJ < need) {
            if (type == Type.GAS) {
                FluidStack got = tank.drainInternal(200, true);
                if (got == null || got.amount <= 0) break;
                fuelMJ += got.amount * MJ_PER_MB;
            } else {
                boolean took = false;
                for (int i = 0; i < 9 && !took; i++) {
                    ItemStack s = t.stock.getStackInSlot(i);
                    if (s.getItem() == Items.COAL) { t.stock.extractItem(i, 1, false); fuelMJ += MJ_PER_COAL; took = true; }
                    else if (s.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.COAL_BLOCK)) { t.stock.extractItem(i, 1, false); fuelMJ += 9 * MJ_PER_COAL; took = true; }
                }
                if (!took) break;
                t.consumed++;
            }
        }
        double b = Math.min(fuelMJ, need);
        fuelMJ -= b; used += b;
    }

    /** the frequency of the bus the GCB closes onto (pu); -1 = dead */
    static double busHz(GridData d, GridData.Net net, GridData.Node self) {
        if (net == null) return -1;
        boolean other = false;
        for (long p : net.nodes) { GridData.Node o = d.nodes().get(p); if (o != null && o != self && o.kind.source() && o.feeding()) other = true; }
        for (long c : net.ins) { GridData.Node cv = d.nodes().get(c); if (cv != null && cv.passes() && cv.upNet >= 0 && cv.upNet < d.nets().size() && d.nets().get(cv.upNet).problem.isEmpty()) other = true; }
        if (!other) return -1;
        return net.utility ? 1 : net.hzPu;
    }

    void close(GridData.Node n, GridData d, String how) {
        n.gcb = true; n.pm = type.min; n.pset = type.min; n.hz = 0; d.touch();
        state = 3; clock = 0;
        event("GCB CLOSED - " + how);
        t.getWorld().playSound(null, t.getPos(), com.dogpound.railmap.ModSounds.BREAKER, net.minecraft.util.SoundCategory.BLOCKS, 1.2f, 1.1f);
    }

    void trip(GridData.Node n, GridData d, String why) {
        boolean wasOn = n.gcb;
        double lost = Math.max(0, n.pm) * ratingW() / 1e6;
        n.gcb = false; n.pm = 0; d.touch();
        state = 4; this.why = why;
        event("UNIT TRIPPED: " + why + (wasOn ? String.format(Locale.ROOT, " - %.1f MW lost to the grid", lost) : ""));
        Protection.event(t.getWorld(), t.label() + " TRIPPED: " + why);
        AlarmManager.get(t.getWorld()).raise(t.getWorld(), "station:" + t.getPos().toLong(), AlarmManager.Cat.POWER, AlarmManager.Sev.MAJOR, t.label() + " TRIPPED: " + why, t.getPos(), true);
        t.getWorld().playSound(null, t.getPos(), com.dogpound.railmap.ModSounds.BREAKER, net.minecraft.util.SoundCategory.BLOCKS, 1.5f, 0.6f);
    }

    void event(String s) { Recorder.event(t.getWorld(), t.label() + ": " + s); }

    // ---- operator -----------------------------------------------------------------------------------------------------
    String start(String who) {
        if (genPos() == null) return "§cNo generator terminal - this plant was built before R3 (break and place it again)";
        if (t.ctl.get("m_estop") == 1) return "§cE-STOP is in - release it first";
        if (state == 1 || state == 2 || state == 3) return "§7Already " + STATES[state];
        if (type.aux && !t.bigMains.ok(t)) return "§cNo auxiliary supply (480 V at the Power Inlet: " + t.bigMains.what(t) + ") - a " + type.label + " unit can't start without its fans and pumps. Black start it from a diesel or hydro first";
        if (availability() <= 0) return type == Type.HYDRO ? "§cNo water in the reservoir behind it" : "§cNo fuel";
        state = 1; clock = 0; why = "";
        AlarmManager.get(t.getWorld()).clear("station:" + t.getPos().toLong());
        event("START by " + who);
        return "§a" + type.label + " unit starting (" + (int) type.startS + " s to speed)";
    }

    String stop(String who) {
        if (state == 0) return "§7Already stopped";
        GridData d = GridData.get(t.getWorld());
        BlockPos gp = genPos();
        GridData.Node n = gp == null ? null : d.node(gp);
        if (n != null && n.gcb) { n.gcb = false; d.touch(); }
        state = 0; clock = 0; why = "";
        event("STOP by " + who);
        return "§eUnit stopping - GCB open";
    }

    // ---- desk -------------------------------------------------------------------------------------------------------------
    void panel() {
        GridData d = GridData.get(t.getWorld());
        BlockPos gp = genPos();
        GridData.Node n = gp == null ? null : d.node(gp);
        double mw = n == null || state != 3 ? 0 : n.pm * ratingW() / 1e6;
        double hz = n == null ? 0 : state == 3 && n.hz > 0 ? n.hz * 60 : n.speed * 60;
        t.ctl.set("runl", state == 3 ? 1 : 0);
        t.ctl.set("feedl", availability() < 0.3 ? 1 : 0);
        t.ctl.set("fulll", state == 1 || state == 2 ? 1 : 0);
        t.ctl.set("fel", type.aux && !t.bigMains.ok(t) ? 1 : 0);
        t.ctl.set("offl", state == 0 ? 1 : 0);
        t.ctl.set("alarml", state == 4 ? 1 : 0);
        t.ctl.set("g_prog", state == 1 ? (int) Math.min(100, clock * 100 / type.startS) : state >= 2 && state <= 3 ? 100 : 0);
        t.ctl.set("g_in", (int) Math.round(availability() * 100));
        t.ctl.set("g_out", n == null ? 0 : (int) Math.round(Math.max(0, n.pm) * 100));
        t.ctl.set("g_fe", (int) Math.max(0, Math.min(100, (hz - 55) * 10)));
        t.ctl.texts.put("d_state", state == 4 ? "TRIP" : STATES[state]);
        t.ctl.texts.put("d_out", String.format(Locale.ROOT, "%.1fMW", mw));
        t.ctl.texts.put("d_fe", String.format(Locale.ROOT, "%.2fHZ", hz));
        t.ctl.texts.put("d_made", String.format(Locale.ROOT, "%.1f", mwh));
        t.ctl.texts.put("d_in", type == Type.HYDRO ? String.valueOf((int) Math.max(0, water)) : type == Type.GAS ? String.valueOf(tank.getFluidAmount()) : String.valueOf(coal()));
        t.ctl.texts.put("d_used", String.format(Locale.ROOT, "%.0f", used));
        t.ctl.texts.put("d_cyc", n == null ? "-" : n.gcb ? "GCB ON" : "GCB OFF");
        t.status = state == 4 ? "TRIPPED: " + why : STATES[state] + (why.isEmpty() ? "" : " - " + why) + String.format(Locale.ROOT, " · %.1f MW · %.2f Hz", mw, hz);
    }

    public String line() {
        GridData d = GridData.get(t.getWorld());
        BlockPos gp = genPos();
        GridData.Node n = gp == null ? null : d.node(gp);
        return String.format(Locale.ROOT, "%s %s · %.2f of %.1f MW · ramp %.0f%%/s · min %.0f%% · %s", type.label, state == 4 ? "TRIPPED (" + why + ")" : STATES[state],
                n == null ? 0 : Math.max(0, n.pm) * ratingW() / 1e6 * (state == 3 ? 1 : 0), ratingW() / 1e6, type.ramp * 100, type.min * 100,
                type == Type.HYDRO ? (int) Math.max(0, water) + " water blocks" : type == Type.GAS ? tank.getFluidAmount() + " mB fuel" : coal() + " coal");
    }

    void settings(List<Setting> l) {
        l.add(Setting.choice("Station", "rating", "Unit rating", "The generator's MVA (its governor shares load by this)", type.mw + " MW", RATINGS));
        if (t.getWorld() != null && !t.getWorld().isRemote) l.add(Setting.info("Station", "Unit", line()));
    }

    // ---- saved ----------------------------------------------------------------------------------------------------------
    void write(NBTTagCompound c) {
        NBTTagCompound s = new NBTTagCompound();
        s.setInteger("st", state); s.setDouble("clk", clock); s.setDouble("fuel", fuelMJ); s.setDouble("mwh", mwh); s.setDouble("used", used); s.setString("why", why);
        s.setTag("tank", tank.writeToNBT(new NBTTagCompound()));
        c.setTag("r3stn", s);
    }

    void read(NBTTagCompound c) {
        if (!c.hasKey("r3stn")) return;
        NBTTagCompound s = c.getCompoundTag("r3stn");
        state = s.getInteger("st"); clock = s.getDouble("clk"); fuelMJ = s.getDouble("fuel"); mwh = s.getDouble("mwh"); used = s.getDouble("used"); why = s.getString("why");
        tank.readFromNBT(s.getCompoundTag("tank"));
    }
}
