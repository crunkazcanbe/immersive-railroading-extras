package com.dogpound.railmap.compat.create;

import com.dogpound.railmap.grid.BlockInstrument;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.grid.GridData;
import com.dogpound.railmap.grid.Reading;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.wire.IWiredGear;
import com.dogpound.railmap.wire.Terminal;
import com.melonstudios.melonlib.network.TrackedByteBuf;
import io.netty.buffer.ByteBuf;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.text.TextComponentString;
import nl.melonstudios.create.tileentity.IDisplaySource;
import nl.melonstudios.create.tileentity.TileEntityKineticGeneratorBase;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * 12-12 compat: the Motor-Generator joins a Create shaft to the IR Extras grid.
 * <ul>
 *   <li><b>MOTOR</b>: a 480 V 3-phase Power Cable on any face but the shaft turns the shaft at its set speed, giving up to
 *   10,000 SU; it draws what the shaft is really loaded with (plus its no-load losses) from the grid, at 93 %.</li>
 *   <li><b>GENERATOR</b>: a shaft turning it is loaded 40 SU per RPM (100 kW at 256 RPM) and the power goes into the grid
 *   at 95 %: into the batteries on that network first, then the intakes' buffers.</li>
 * </ul>
 * Ratio: 1 SU (Create stress x RPM) = 10 W. Its own panel works off its supply; the 12 V Control Port is for remote
 * control (Control Buttons / Data Link / consoles: start, stop, mode, faster, slower). Redstone on it = stop.
 */
public class TileMotorGenerator extends TileEntityKineticGeneratorBase implements IWiredGear, IDisplaySource {
    public static final double W_PER_SU = 10, RATED_W = 100_000, MOTOR_EFF = 0.93, GEN_EFF = 0.95, NO_LOAD = 0.02;
    public static final float GEN_IMPACT = 40;
    static final int[] SPEEDS = {16, 32, 64, 128, 256};

    public boolean generator, running = true;
    public int setRpm = 64;
    /** last second, synced: electrical kW (+ drawn as a motor, + exported as a generator) and what the supply says */
    public float kw;
    public String status = "";

    private final Terminal term = new Terminal();
    private final Supply sup = new Supply(Elec.Level.AC480);
    private float actualSpeed, actualCap, lastSpeed, lastCap, lastImpact = -1;
    private double share;

    public TileMotorGenerator() { sup.term = term; }

    // ---- Create kinetics -----------------------------------------------------------------------------------------
    @Override public float getGeneratedSpeed() { return generator ? 0 : actualSpeed; }

    @Override
    public float calculateCapacity() {
        return this.lastCapacityProvided = generator || actualSpeed == 0 ? 0 : actualCap / Math.abs(actualSpeed);
    }

    @Override
    public float calculateImpact() {
        return this.lastStressApplied = generator && running && sup.connected ? GEN_IMPACT : 0;
    }

    boolean stopped() { return !running || world.isBlockPowered(pos); }

    @Override
    public void tick() {
        super.tick();
        if (world.isRemote) return;
        if (term.tick(world, pos, wiredName())) gearChanged();
        if ((world.getTotalWorldTime() + (pos.toLong() & 15)) % 20 != 0) return;
        GridData d = GridData.get(world);
        if (!generator) {
            double load = Math.max(Math.abs(this.stress) * W_PER_SU, 0);
            double watts = stopped() ? 0 : Math.min(RATED_W, load + NO_LOAD * RATED_W) / MOTOR_EFF;
            share = sup.tick(world, pos, watts, null, null);
            boolean on = !stopped() && sup.ok;
            actualSpeed = on ? setRpm : 0;
            actualCap = on ? (float) (RATED_W / W_PER_SU * Math.min(1, share)) : 0;
            kw = on ? (float) (watts * share / 1000) : 0;
            status = stopped() ? "STOPPED" : sup.ok ? "RUNNING" : "NO SUPPLY";
            if (actualSpeed != lastSpeed || actualCap != lastCap) {
                updateGeneratedRotation();
                lastSpeed = actualSpeed; lastCap = actualCap;
            }
        } else {
            sup.tick(world, pos, 0, null, null);                               // finds the network + judges its voltage
            float impact = calculateImpact();
            if (impact != lastImpact) {
                lastImpact = impact;
                if (hasNetwork()) { getOrCreateNetwork().updateImpactFor(this, impact); getOrCreateNetwork().updateStress(); }
            }
            double mech = impact * Math.abs(getSpeed()) * W_PER_SU;          // getSpeed() is 0 when the shaft is overstressed
            long fe = Math.round(mech * GEN_EFF / 100);                       // 1 FE a second = 100 W (infra.Supply)
            long put = fe > 0 && sup.connected && sup.net != null ? d.inject(sup.net, fe) : 0;
            kw = (float) (put * 100 / 1000.0);
            status = !running ? "STOPPED" : !sup.connected ? "NO GRID" : getSpeed() == 0 ? "NO SHAFT" : put < fe ? "GRID FULL" : "GENERATING";
        }
        sync();
    }

    // ---- controls -----------------------------------------------------------------------------------------------
    String press(String id) {
        switch (id) {
            case "start": running = true; break;
            case "stop": running = false; break;
            case "mode":
                generator = !generator;
                actualSpeed = 0; actualCap = 0; lastImpact = -1;
                updateGeneratedRotation();
                detachKinetics(); attachKinetics();                          // re-joins the shaft as a source / a load
                break;
            case "faster": case "slower": {
                int i = 0;
                for (int k = 0; k < SPEEDS.length; k++) if (SPEEDS[k] == Math.abs(setRpm)) i = k;
                i = Math.max(0, Math.min(SPEEDS.length - 1, i + (id.equals("faster") ? 1 : -1)));
                setRpm = Integer.signum(setRpm == 0 ? 1 : setRpm) * SPEEDS[i];
                break;
            }
            case "reverse": setRpm = -setRpm; break;
            case "slowest": setRpm = Integer.signum(setRpm == 0 ? 1 : setRpm) * SPEEDS[0]; break;
            default: return null;
        }
        markDirty();
        sync();
        return "§a" + wiredName() + ": " + (generator ? "GENERATOR" : "MOTOR " + setRpm + " RPM") + (running ? "" : " (stopped)");
    }

    void say(net.minecraft.entity.player.EntityPlayer p, String id) {
        String r = press(id);
        if (r != null) p.sendStatusMessage(new TextComponentString(r), true);
    }

    // ---- IWiredGear (12 V Control Port) ---------------------------------------------------------------------------
    @Override public Terminal term() { return term; }
    @Override public void gearChanged() { markDirty(); sync(); }
    @Override public String wiredName() { return "Motor-Generator"; }
    @Override public String gearState() { return (generator ? "GENERATOR " : "MOTOR " + setRpm + " RPM ") + status; }

    @Override
    public String wiredPress(String id, String who) {
        if (!term.powered()) return "§cNo 12 V at the Motor-Generator's control port";
        String r = press(id);
        return r == null ? "§7The Motor-Generator has: start, stop, mode, faster, slower, reverse" : r;
    }

    @Override public int wiredLamp() { return term.burnt ? 3 : status.equals("RUNNING") || status.equals("GENERATING") ? 1 : 2; }

    @Override
    public void wiredRead(Reading r, BlockInstrument.Inst k) {
        r.value = kw; r.full = RATED_W / 1000; r.unit = "kW"; r.lamp = wiredLamp();
        r.line1 = wiredName(); r.line2 = String.format(Locale.ROOT, "%s %.0f kW", generator ? "GEN" : Math.abs(Math.round(getSpeed())) + " RPM", kw);
        r.line3 = status; r.status = status;
    }

    @Override
    public void gearInfo(Map<String, Object> m) {
        m.put("mode", generator ? "generator" : "motor"); m.put("running", running); m.put("setRpm", setRpm);
        m.put("rpm", getSpeed()); m.put("kw", kw); m.put("status", status); m.put("supply", sup.what);
    }

    @Override
    public String displayText() {
        return (generator ? "GENERATOR" : "MOTOR " + Math.abs(Math.round(getSpeed())) + " RPM") + "|" + String.format(Locale.ROOT, "%.1f kW %s", kw, status);
    }

    String supplyText() { return sup.what; }

    // ---- save / sync ----------------------------------------------------------------------------------------------
    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound n) {
        super.writeToNBT(n);
        n.setBoolean("Gen", generator); n.setBoolean("Run", running); n.setInteger("SetRpm", setRpm);
        n.setFloat("ASpeed", actualSpeed); n.setFloat("ACap", actualCap);
        NBTTagCompound t = new NBTTagCompound(); term.write(t); n.setTag("Term", t);
        sup.write(n);
        return n;
    }

    @Override
    public void readFromNBT(NBTTagCompound n) {
        super.readFromNBT(n);
        generator = n.getBoolean("Gen"); running = !n.hasKey("Run") || n.getBoolean("Run"); setRpm = n.hasKey("SetRpm") ? n.getInteger("SetRpm") : 64;
        actualSpeed = n.getFloat("ASpeed"); actualCap = n.getFloat("ACap");
        term.read(n.getCompoundTag("Term"));
        sup.read(n);
    }

    @Override
    public void writePacket(TrackedByteBuf buf) throws IOException {
        super.writePacket(buf);
        buf.writeBoolean(generator); buf.writeBoolean(running); buf.writeInt(setRpm); buf.writeFloat(kw);
        buf.writeFloat(actualCap); buf.writeFloat(actualSpeed);
        byte[] s = (status + "\n" + sup.what + "\n" + term.status()).getBytes(StandardCharsets.UTF_8);
        buf.writeInt(s.length); buf.writeBytes(s);
    }

    String supplyClient = "", termClient = "";

    @Override
    public void readPacket(ByteBuf buf) throws IOException {
        super.readPacket(buf);
        generator = buf.readBoolean(); running = buf.readBoolean(); setRpm = buf.readInt(); kw = buf.readFloat();
        actualCap = buf.readFloat(); actualSpeed = buf.readFloat();
        byte[] s = new byte[buf.readInt()]; buf.readBytes(s);
        String[] p = new String(s, StandardCharsets.UTF_8).split("\n", -1);
        status = p[0]; supplyClient = p.length > 1 ? p[1] : ""; termClient = p.length > 2 ? p[2] : "";
    }

    /** the shaft side (the block's FACING) */
    EnumFacing shaft() {
        IBlockState s = world.getBlockState(pos);
        return s.getBlock() instanceof BlockMotorGenerator ? s.getValue(BlockMotorGenerator.FACING) : EnumFacing.NORTH;
    }

    @Override
    protected net.minecraft.util.math.AxisAlignedBB createRenderBoundingBox() { return new net.minecraft.util.math.AxisAlignedBB(pos).grow(1); }
}
