package com.dogpound.railmap.fac11;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.big.Big;
import com.dogpound.railmap.big.BigSpec;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.machine.TileMachine;
import com.dogpound.railmap.wire.Terminal;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * One machine of the plant as the factory systems (12-11: SCADA hub, digital twin wall, condition monitor, production
 * cells, F+G ESD) see it: a commissioned factory plant (TileMachine) or a full-size IR Extras machine (the 88 big ones),
 * with one way to read its state, power, temperature and wear and one way to START / STOP / RESET / E-STOP / ESD it.
 */
public final class Plant {
    public final TileEntity te;
    public final BlockPos pos;
    public final TileMachine tm;
    public final IControlled ic;
    public final BigSpec spec;
    public final Terminal term;

    private Plant(TileEntity te, TileMachine tm, IControlled ic, BigSpec spec, Terminal term) {
        this.te = te; this.pos = te.getPos(); this.tm = tm; this.ic = ic; this.spec = spec; this.term = term;
    }

    /** the plant at p (null: no machine there / not formed) */
    public static Plant at(World w, BlockPos p) {
        if (p == null || !w.isBlockLoaded(p)) return null;
        return of(w.getTileEntity(p));
    }

    static Plant of(TileEntity t) {
        if (t == null || t.isInvalid() || t.getWorld() == null) return null;
        if (t instanceof TileMachine m) return m.formed() && m.type() != null ? new Plant(t, m, null, m.bigExpanded() ? m.bigSpec() : null, m.bigExpanded() ? m.bigTerm() : null) : null;
        BigSpec sp = Big.formedSpec(t.getWorld(), t.getPos());
        if (sp == null || !(t instanceof IControlled c)) return null;
        return new Plant(t, null, c, sp, Big.termAt(t.getWorld(), t.getPos()));
    }

    /** every machine within r blocks of at, nearest first */
    public static List<Plant> scan(World w, BlockPos at, int r) {
        List<Plant> l = new ArrayList<>();
        double r2 = (double) r * r;
        for (TileEntity t : new ArrayList<>(w.loadedTileEntityList)) {
            if (t.getPos().distanceSq(at) > r2) continue;
            Plant p = of(t);
            if (p != null) l.add(p);
        }
        l.sort(Comparator.comparingDouble(p -> p.pos.distanceSq(at)));
        return l;
    }

    // ---- reading ---------------------------------------------------------------------------------------------------
    public String name() {
        if (tm != null) return DcsTile.name(tm);
        String n = fullName().toUpperCase(Locale.ROOT).replace("INDUSTRY ", "").replace("FURNACE", "FCE");
        return (n.length() > 16 ? n.substring(0, 16) : n) + " " + pos.getX() + "," + pos.getZ();
    }

    public String fullName() {
        if (tm != null) return tm.type().label;
        String l = te.getBlockType() == null ? spec.name : te.getBlockType().getLocalizedName();
        return l.startsWith("tile.") ? spec.name.replace('_', ' ').toLowerCase(Locale.ROOT) : l;
    }

    public boolean running() { return tm != null ? tm.planRunning() : BigSpec.lit(ic, spec.run); }

    public boolean burnt() { return tm != null ? tm.burnt : term != null && (term.burnt || term.fail != null); }

    public boolean estopped() {
        if (tm != null) return tm.dcsEstop();
        return ic.layout().control("m_estop") != null && ic.controlValue("m_estop") == 1;
    }

    public boolean tripped() { return term != null && term.tripped; }

    /** RUN / STOP / FAULT / E-STOP / TRIP / BURNT / DEAD */
    public String state() {
        if (tm != null) return DcsTile.state(tm);
        if (term != null && term.fail != null) return "FAULT";
        if (burnt()) return "BURNT";
        if (tripped()) return "TRIP";
        if (estopped()) return "E-STOP";
        if (term != null && !term.powered()) return "DEAD";
        return running() ? "RUN" : "STOP";
    }

    public static int colour(String st) {
        switch (st) {
            case "RUN": return Pg.GREEN;
            case "STOP": return Pg.GREY;
            case "FAULT": return Pg.AMBER;
            case "DEAD": return 0x303438;
            default: return Pg.RED;
        }
    }

    public int colour() { return colour(state()); }

    /** electrical load now, kW */
    public double kw() {
        if (tm != null) return tm.planRunning() ? tm.type().power * com.dogpound.railmap.grid.Elec.W_PER_FE_T * tm.dcsLoad() / 1000 : 0;
        Map<String, Object> m = com.dogpound.railmap.api.Telemetry.read(te);
        double k = m == null ? 0 : com.dogpound.railmap.api.Telemetry.num(m.get("kw"));
        if (k > 0) return k;
        return running() ? spec.k * 15 : 0;                                                   // nameplate estimate
    }

    /** 0..1 of the bearings' / belts' life used */
    public double wear() { return term == null ? 0 : Math.min(1, term.wear / (double) Terminal.WEAR_LIFE); }
    public int lube() { return term == null ? 100 : term.lube; }
    public double hours() { return term == null ? 0 : term.runSecs / 3600.0; }

    /** bearing housing temperature, °C: ambient + running heat + wear + dry bearings */
    public double bearingTemp() {
        if (tm != null && tm.dcsHeated()) return Math.min(160, 30 + tm.dcsTemp() / 20);
        double w = wear(), dry = Math.max(0, 30 - lube()) / 30.0;
        return 24 + (running() ? 18 + 45 * w * w + 30 * dry : 4 * w);
    }

    /** overall vibration velocity, mm/s RMS (ISO 10816), from the wear, lubrication and whether it turns */
    public double vibration(Random r) {
        if (!running()) return 0.1 + r.nextDouble() * 0.05;
        double w = wear(), dry = Math.max(0, 30 - lube()) / 30.0;
        return 0.9 + 1.2 * w + 9.5 * w * w * w + 3.0 * dry + r.nextGaussian() * 0.08;
    }

    /** ISO 10816 zone for a class II machine */
    public static String zone(double v) { return v < 1.12 ? "A" : v < 2.8 ? "B" : v < 7.1 ? "C" : "D"; }

    public int health() { return (int) Math.round(Math.max(0, 100 * (1 - wear()) - Math.max(0, 20 - lube()))); }

    /** a box round the whole machine in world blocks (min x,y,z max x,y,z) */
    public int[] bounds() {
        int[] b = {pos.getX(), pos.getY(), pos.getZ(), pos.getX(), pos.getY(), pos.getZ()};
        if (spec == null) return b;
        EnumFacing f = Big.facingAt(te.getWorld(), pos);
        for (BigSpec.Cell c : spec.cells) {
            BlockPos q = BigSpec.cell(pos, f, c.dx, c.dy, c.dz);
            b[0] = Math.min(b[0], q.getX()); b[1] = Math.min(b[1], q.getY()); b[2] = Math.min(b[2], q.getZ());
            b[3] = Math.max(b[3], q.getX()); b[4] = Math.max(b[4], q.getY()); b[5] = Math.max(b[5], q.getZ());
        }
        return b;
    }

    // ---- commands --------------------------------------------------------------------------------------------------
    /** start / stop / reset / estop, the way its own panel does it */
    public String press(String cmd) {
        if (cmd.equals("estop") && estopped()) return "§7already E-stopped";
        if (tm != null) return tm.press(cmd, null);
        String id = cmd.equals("estop") ? "m_estop" : cmd;
        if (cmd.equals("reset") && ic.layout().control("reset") == null) {
            if (estopped()) IControlled.operate(ic, "m_estop", null);
            return term != null && term.tripped ? term.resetTrip(spec.name) : "§7reset";
        }
        if (ic.layout().control(id) == null) return "§7" + spec.name + " has no " + cmd.toUpperCase(Locale.ROOT) + " control";
        return IControlled.operate(ic, id, null);
    }

    /** an emergency shutdown: E-STOP and open its supply breaker (latched until RESET) */
    public void esd(String why) {
        if (!estopped()) press("estop");
        if (term != null && !term.tripped) { term.tripped = true; term.mainsWhat = "ESD: " + why; }
        if (tm != null) { tm.procHold = "HOLD: ESD - " + why; tm.procHoldUntil = te.getWorld().getTotalWorldTime() + 200; }
    }

    /** undo an ESD: close the breaker, release the E-stop */
    public String resetEsd() {
        if (term != null && term.tripped) term.resetTrip(fullName());
        if (tm != null) { tm.procHoldUntil = 0; return tm.press("reset", null); }
        if (estopped()) IControlled.operate(ic, "m_estop", null);
        return "§a" + fullName() + " reset";
    }

    /** the faceplate page: what it is, internals, power, temperature, wear and the commands */
    public void faceplate(Pg s, World w) {
        String st = state();
        s.line("§b§l" + fullName() + "§r §7at " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " - " + (spec != null ? spec.w + "x" + spec.h + "x" + spec.d + " full-size" : "factory plant"));
        String sup;
        if (tm != null) sup = tm.dcsSupplyOk() ? "§aOK" : "§cOFF";
        else { net.minecraft.nbt.NBTTagCompound n = te.writeToNBT(new net.minecraft.nbt.NBTTagCompound()); sup = n.hasKey("mainsW") ? (n.getBoolean("mains") ? "§a" : "§c") + n.getString("mainsW") + (n.getBoolean("mains") ? " live" : " DEAD") : term == null ? "?" : term.mainsStatus(); }
        if (term != null && term.tripped) sup += " §c(breaker TRIPPED: " + term.mainsWhat + ")";
        s.line("State §f" + st + "§7 · 12 V " + (term == null ? "n/a" : term.status()) + "§7 · mains " + sup);
        if (term != null && term.fail != null) s.line("§6FAULT " + term.failText());
        s.bar("LOAD kW", kw(), Math.max(10, spec == null ? 200 : spec.k * 30), Pg.BLUE, String.format(Locale.ROOT, "%.1f kW", kw()));
        double t = bearingTemp();
        s.bar("BRG TEMP", t, 120, t > 85 ? Pg.RED : t > 70 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.0f °C", t));
        double v = vibration(w.rand);
        s.bar("VIBRATION", v, 12, zone(v).compareTo("B") > 0 ? Pg.AMBER : Pg.GREEN, String.format(Locale.ROOT, "%.2f mm/s zone %s", v, zone(v)));
        s.bar("WEAR", wear() * 100, 100, wear() > 0.8 ? Pg.RED : wear() > 0.6 ? Pg.AMBER : Pg.GREEN, Math.round(wear() * 100) + " % of bearing / belt life");
        s.bar("LUBE", lube(), 100, lube() < 20 ? Pg.RED : lube() < 40 ? Pg.AMBER : Pg.CYAN, lube() + " %");
        s.line(String.format(Locale.ROOT, "§7Run hours §f%.1f h§7 · health §f%d %%", hours(), health()));
        if (tm != null) s.line(String.format(Locale.ROOT, "§7Process: temp §f%.0f °C§7 · progress §f%d %%§7 · made §f%d§7 · in %d / out %d", tm.dcsTemp(), tm.dcsProgress(), tm.dcsMade(), tm.dcsBin(), tm.dcsOutCount()));
        Map<String, Object> tel = com.dogpound.railmap.api.Telemetry.read(te);
        if (tel != null) {
            StringBuilder b = new StringBuilder("§8");
            int n = 0;
            for (Map.Entry<String, Object> e : tel.entrySet()) {
                if (Arrays.asList("schema", "kind", "mod", "name", "x", "y", "z").contains(e.getKey()) || String.valueOf(e.getValue()).matches(".*[\\[{].*")) continue;
                if (n++ >= 10) break;
                b.append(e.getKey()).append('=').append(String.valueOf(e.getValue()), 0, Math.min(12, String.valueOf(e.getValue()).length())).append("  ");
            }
            s.line(b.toString());
        }
        int alarms = 0;
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) if (a.active && a.pos != 0 && BlockPos.fromLong(a.pos).distanceSq(pos) < 64) alarms++;
        if (alarms > 0) s.line("§c" + alarms + " active alarm(s) at this machine");
        s.button("fp:start", "START", Pg.GREEN).button("fp:stop", "STOP", Pg.GREY).button("fp:reset", "RESET", Pg.BLUE).button("fp:estop", "E-STOP", Pg.RED);
    }

    /** a faceplate button pressed on a hub / twin / cell */
    public String command(String cmd, EntityPlayer p) {
        return switch (cmd) {
            case "reset" -> resetEsd();
            case "start", "stop", "estop" -> press(cmd);
            default -> "§7?";
        };
    }
}
