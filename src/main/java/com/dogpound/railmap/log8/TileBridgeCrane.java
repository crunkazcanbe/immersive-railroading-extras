package com.dogpound.railmap.log8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.ctl.Drawers;
import com.dogpound.railmap.freight.TileYardGantry;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

import java.util.Arrays;
import java.util.Locale;

/**
 * Overhead Bridge Crane (batch 8 #17): the crane's main control panel + runway isolator, hung on the column at the
 * runway end. The crane itself is drawn over the bay: two runway beams on columns, the double-girder bridge on its end
 * trucks, the crab (trolley: hoist motor, gearbox, rope drum, brakes) and the 4-fall hook block on its ropes.
 * <ul>
 *   <li>Geometry: the runway runs BEHIND the panel. Pick the far corner of the bay (the top of the far runway column)
 *       with the Signal Wrench and click CORNER: runway length, span and rail height come from it.</li>
 *   <li>Driving: from the panel (LOCAL: inching pushbuttons, one block a press) or the radio belly-box remote (RADIO:
 *       two 2-step joysticks - bridge / trolley and hoist; sneak + right-click the panel with the remote to pair it).
 *       Real speeds with ramps; the load swings on its ropes (the yard gantry's pendulum) unless ANTI-SWAY is on.</li>
 *   <li>The hook: LATCH over a chest / machine / anything with an inventory takes a stack in the tote (rigging ITEMS),
 *       or slings the block itself (rigging BLOCK - tile entities go with their contents, so a full ladle is lifted
 *       with its steel); RELEASE puts it into the inventory under it, sets the block down, or puts the tote down.</li>
 *   <li>Safety: load limiter (rated load, real weights - a block of iron is 7.8 t, molten steel 7 t per m3), upper
 *       and lower hoist limits, slack rope, end-of-travel limits, sway check before set-down, E-stop (panel and radio),
 *       radio link loss stops it, no 12 V or no 480 V = brakes on, load held.</li>
 * </ul>
 */
public class TileBridgeCrane extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final Drawers drawers = new Drawers(this, new String[]{"dr1"}, new String[]{"Rigging gear locker"}, new int[]{18});
    @Override public IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); dropLoad(); }

    public static final int NONE = 0, ITEMS = 1, BLOCK = 2;
    static final double HOOK_DROP = 0.9;        // hook block height under the rope end (the load hangs below it)

    // geometry (corner link)
    public int len = 12, span = 7, railY = 7;
    // motion state (b along the runway, t across the span, rope = rope length below the girders)
    public double b = 2, t = 3, rope = 3, vb, vt, vh, swayB, swayT, svB, svT;
    private double tb = Double.NaN, tt = Double.NaN, th = Double.NaN;   // inching targets
    // the radio
    public int remoteSerial, jb, jt, jh;
    public String operator = "";
    long lastJoy = -1000;
    boolean radioStop, started;
    // the load
    public int loadKind;
    public ItemStack loadItems = ItemStack.EMPTY;
    public IBlockState loadState;
    public NBTTagCompound loadTile;
    public double loadT;
    // bookkeeping
    int lifts, liftsDay;
    long day = -1;
    double wattSum; int wattN;
    boolean wasMoving;
    // client smoothing
    public double drawB = Double.NaN, drawT, drawRope, drawSB, drawST;

    public TileBridgeCrane() { super(new Supply(Elec.Level.AC480, Elec.Level.AC208)); }

    @Override public String wiredName() { return "Overhead crane " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V - brakes on" : String.format(Locale.ROOT, "%s · hook %s · %.1f t · %d lifts today", started ? "RUNNING" : "OFF", loadName(), loadT, liftsDay); }
    @Override public int wiredLamp() { return !powered() ? 3 : overload() || ctl.get("m_estop") == 1 ? 2 : 1; }
    @Override public AxisAlignedBB getRenderBoundingBox() { return INFINITE_EXTENT_AABB; }

    // ---- geometry: local (b, t, y) -> world ---------------------------------------------------------------------------
    EnumFacing back() { return controlFacing().getOpposite(); }
    EnumFacing right() { return controlFacing().rotateYCCW(); }
    public double girderY() { return pos.getY() + railY + 1.2; }
    public double hookY() { return girderY() - rope; }
    public double[] world(double bb, double tt) {
        EnumFacing k = back(), r = right();
        return new double[]{pos.getX() + 0.5 + k.getXOffset() * (1 + bb) + r.getXOffset() * tt, pos.getZ() + 0.5 + k.getZOffset() * (1 + bb) + r.getZOffset() * tt};
    }
    /** the hook's world position {x, y, z} (with its swing) */
    public double[] hook() { double[] w = world(b + swayB, t + swayT); return new double[]{w[0], hookY(), w[1]}; }
    double ropeMax() { return Math.max(1.5, railY + 0.4); }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("corner")) return null;
        EnumFacing k = back(), r = right();
        int dx = pick.getX() - pos.getX(), dz = pick.getZ() - pos.getZ();
        int along = dx * k.getXOffset() + dz * k.getZOffset() - 1, across = dx * r.getXOffset() + dz * r.getZOffset(), up = pick.getY() - pos.getY();
        if (along < 4 || along > 64) return "§cThe far corner must be 5-65 blocks behind the panel (the runway runs behind it)";
        if (across < 3 || across > 32) return "§cThe span must be 3-32 blocks to the right of the panel (looking at it from behind)";
        if (up < 3 || up > 40) return "§cThe rail height must be 3-40 blocks above the panel";
        if (loadKind != NONE) return "§cSet the load down before you move the runway";
        len = along; span = across; railY = up;
        b = Math.min(b, len); t = Math.min(t, span); rope = Math.min(rope, ropeMax());
        event(String.format(Locale.ROOT, "RUNWAY %d m x SPAN %d m x RAIL %d m set by %s", len, span, railY, who(who)));
        controlsChanged();
        return String.format(Locale.ROOT, "§aRunway %d, span %d, rail height %d", len, span, railY);
    }

    // ---- control authority ------------------------------------------------------------------------------------------
    boolean radioMode() { return ctl.get("s_ctl") == 1; }
    boolean radioLive() { return remoteSerial != 0 && world.getTotalWorldTime() - lastJoy < 12; }
    boolean mainOn() { return ctl.get("k_main") == 1; }
    boolean canRun() { return live() && mainOn() && started && ctl.get("m_estop") == 0 && !radioStop; }
    boolean anti() { return ctl.get("k_sway") == 1; }
    boolean micro() { return ctl.get("k_micro") == 1; }
    public boolean overload() { return loadT > Log8Config.craneSwl * 1.0001; }

    /** the remote's joystick packet (ItemCraneRemote): axes -2..2, buttons */
    String radio(EntityPlayer p, int serial, int b, int tr, int h, String btn) {
        if (serial != remoteSerial) return "§cThis belly box is not paired to that crane";
        lastJoy = world.getTotalWorldTime();
        operator = p.getName();
        jb = clamp(b); jt = clamp(tr); jh = clamp(h);
        if (btn == null || btn.isEmpty()) return null;
        switch (btn) {
            case "start": if (!radioMode()) return "§eThe panel's CONTROL selector is on LOCAL"; return start(p);
            case "stop": radioStop = true; started = false; event("RADIO E-STOP by " + p.getName()); return "§cE-STOP";
            case "horn": PackSounds.play(world, hook()[0], girderY(), hook()[2], "alarm_horn", 1.2f, 1.1f); return null;
            case "latch": return radioMode() ? latch(p) : "§eLOCAL control";
            case "release": return radioMode() ? release(p) : "§eLOCAL control";
            case "sway": ctl.set("k_sway", 1 - ctl.get("k_sway")); controlsChanged(); return anti() ? "§aANTI-SWAY on" : "§eANTI-SWAY off";
            case "micro": ctl.set("k_micro", 1 - ctl.get("k_micro")); controlsChanged(); return micro() ? "§aMICRO speed" : "§7Normal speed";
            default: return null;
        }
    }

    void paired(int sn, EntityPlayer p) {
        int was = remoteSerial;
        remoteSerial = sn;
        event("REMOTE " + sn + " PAIRED by " + p.getName() + (was != 0 && was != sn ? " (replaces " + was + ")" : ""));
        controlsChanged();
    }

    static int clamp(int v) { return Math.max(-2, Math.min(2, v)); }

    String start(EntityPlayer p) {
        if (!powered()) return "§cNo 12 V control power";
        if (!live()) return "§cNo 480 V: " + mains.what;
        if (!mainOn()) return "§eMAIN key is OFF";
        if (ctl.get("m_estop") == 1) return "§cPanel E-STOP is in - pull it out first";
        radioStop = false; started = true;
        PackSounds.play(world, pos, "grid.contactor_close", 0.8f, 1f);
        event("MAIN CONTACTOR ON by " + who(p) + (radioMode() ? " (radio)" : " (local)"));
        return "§aCrane running - " + (radioMode() ? "RADIO control" : "LOCAL control");
    }

    // ---- load -------------------------------------------------------------------------------------------------------
    public String loadName() {
        return switch (loadKind) {
            case ITEMS -> loadItems.getCount() + "x " + loadItems.getDisplayName();
            case BLOCK -> loadState == null ? "block" : new ItemStack(loadState.getBlock(), 1, loadState.getBlock().damageDropped(loadState)).getDisplayName() + (loadTile != null ? " (+contents)" : "");
            default -> "empty";
        };
    }

    /** a block's weight in tonnes: 1 m3 of its material, plus what is inside it */
    public static double blockTonnes(IBlockState s, TileEntity te) {
        Material m = s.getMaterial();
        String n = s.getBlock().getRegistryName() == null ? "" : s.getBlock().getRegistryName().getPath();
        double t = m == Material.IRON ? (n.contains("gold") ? 19.3 : n.contains("ladle") || n.contains("tank") || n.contains("drum") ? 2.5 : 7.8)
                : m == Material.ROCK ? 2.6 : m == Material.WOOD ? 0.6 : m == Material.GLASS ? 2.5 : m == Material.GROUND || m == Material.SAND ? 1.6
                : m == Material.ANVIL ? 7.2 : m == Material.CLAY ? 1.8 : m == Material.ICE || m == Material.PACKED_ICE ? 0.92 : m == Material.CLOTH ? 0.3 : 1.0;
        if (te != null) {
            if (te instanceof IInventory inv) for (int i = 0; i < inv.getSizeInventory(); i++) t += itemTonnes(inv.getStackInSlot(i));
            else {
                IItemHandler h = TileAsrs.handler(te);
                if (h != null) for (int i = 0; i < h.getSlots(); i++) t += itemTonnes(h.getStackInSlot(i));
            }
            if (te.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, null)) {
                IFluidHandler f = te.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, null);
                if (f != null) for (IFluidTankProperties p : f.getTankProperties()) {
                    FluidStack fs = p.getContents();
                    if (fs != null && fs.getFluid() != null) t += fs.amount / 1000.0 * Math.max(0.6, fs.getFluid().getDensity(fs) / 1000.0);
                }
            }
        }
        return t;
    }

    /** an item stack's weight, tonnes (a full stack of iron ingots ~ 0.5 t) */
    public static double itemTonnes(ItemStack s) { return s.isEmpty() ? 0 : s.getCount() * (s.getItem() instanceof net.minecraft.item.ItemBlock ? 0.04 : 0.008); }

    BlockPos under(double dy) { double[] h = hook(); return new BlockPos(Math.floor(h[0]), Math.floor(h[1] - dy), Math.floor(h[2])); }

    /** how far below the hook the load hangs (the bottom of it) */
    double loadDrop() { return HOOK_DROP + (loadKind == BLOCK ? 1.0 : loadKind == ITEMS ? 0.6 : 0); }

    String latch(EntityPlayer p) {
        if (!canRun()) return "§eCrane not running (START)";
        if (loadKind != NONE) return "§eThe hook is already loaded: " + loadName();
        if (Math.abs(swayB) + Math.abs(swayT) > 0.2) return "§eThe hook is swinging - let it settle (ANTI-SWAY)";
        BlockPos at = under(HOOK_DROP + 0.4);
        if (world.isAirBlock(at)) return "§eNothing under the hook - lower it onto the load (the hook must touch it)";
        IBlockState s = world.getBlockState(at);
        TileEntity te = world.getTileEntity(at);
        boolean blockRig = ctl.get("s_rig") == 1;
        if (!blockRig) {
            IItemHandler h = TileAsrs.handler(te);
            if (h == null) return "§eNo inventory under the hook - rigging ITEMS takes a stack out of a chest / machine / rack (BLOCK slings the block)";
            for (int i = 0; i < h.getSlots(); i++) {
                ItemStack x = h.extractItem(i, 64, true);
                if (x.isEmpty()) continue;
                if (loadT + itemTonnes(x) > Log8Config.craneSwl) return "§cLOAD LIMITER: " + x.getDisplayName() + " is over the rated load";
                loadItems = h.extractItem(i, 64, false);
                loadKind = ITEMS; loadT = itemTonnes(loadItems);
                lifted(p, at);
                return "§aTote hooked on: " + loadName();
            }
            return "§eThat inventory is empty";
        }
        if (!Log8Config.liftBlocks) return "§cLifting blocks is switched off in the config";
        String reg = s.getBlock().getRegistryName() == null ? "" : s.getBlock().getRegistryName().toString();
        if (s.getBlockHardness(world, at) < 0 || Arrays.asList(Log8Config.neverLift).contains(reg) || s.getBlock() instanceof net.minecraft.block.BlockLiquid
                || s.getBlock() instanceof net.minecraftforge.fluids.IFluidBlock || te == this || at.equals(pos)) return "§cThat can't be slung";
        if (s.getBlock() instanceof com.dogpound.railmap.block.BlockOfficePart) return "§cThat is part of a bigger machine - sling the machine itself";
        double w = blockTonnes(s, te);
        if (w > Log8Config.craneSwl * 1.1) {
            standing("ovl", true, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "OVERHEAD CRANE " + at() + ": LOAD LIMITER - tried to lift " + f1(w) + " t (rated " + f1(Log8Config.craneSwl) + " t)");
            return String.format(Locale.ROOT, "§cLOAD LIMITER: about %.1f t, rated %.1f t - not lifted", w, Log8Config.craneSwl);
        }
        loadState = s;
        loadTile = te == null ? null : te.writeToNBT(new NBTTagCompound());
        if (te != null) world.removeTileEntity(at);        // its contents go with it (no break drops)
        world.setBlockState(at, net.minecraft.init.Blocks.AIR.getDefaultState(), 3);
        loadKind = BLOCK; loadT = w;
        lifted(p, at);
        return "§aSlung: " + loadName() + String.format(Locale.ROOT, " (%.1f t)", w);
    }

    void lifted(EntityPlayer p, BlockPos at) {
        lifts++; liftsDay++;
        PackSounds.play(world, at, "machine.clunk", 0.8f, 0.8f);
        event(String.format(Locale.ROOT, "LIFT %s %.2f t at %d,%d,%d by %s", loadName(), loadT, at.getX(), at.getY(), at.getZ(), who(p)));
        controlsChanged();
    }

    String release(EntityPlayer p) {
        if (!canRun()) return "§eCrane not running (START)";
        if (loadKind == NONE) return "§7The hook is empty";
        if (Math.abs(swayB) + Math.abs(swayT) > 0.15) return "§eThe load is swinging - let it settle before setting it down";
        double[] h = hook();
        double bottom = h[1] - loadDrop();
        BlockPos below = new BlockPos(Math.floor(h[0]), Math.floor(bottom - 0.3), Math.floor(h[2]));
        if (loadKind == ITEMS) {
            TileEntity te = world.getTileEntity(below);
            IItemHandler hd = TileAsrs.handler(te);
            if (hd != null) {
                ItemStack rest = ItemHandlerHelper.insertItem(hd, loadItems.copy(), false);
                if (rest.getCount() == loadItems.getCount()) return "§eThat inventory is full";
                String what = loadName();
                loadItems = rest;
                if (rest.isEmpty()) { loadKind = NONE; loadT = 0; } else loadT = itemTonnes(rest);
                event("SET DOWN " + what + " into " + below.getX() + "," + below.getY() + "," + below.getZ() + (rest.isEmpty() ? "" : " (" + rest.getCount() + " left on the hook)"));
                controlsChanged();
                return rest.isEmpty() ? "§aUnloaded into the inventory" : "§eInventory full - " + rest.getCount() + " still on the hook";
            }
            if (world.isAirBlock(below) || !world.getBlockState(below).isSideSolid(world, below, EnumFacing.UP)) return "§eLower the tote onto the floor or an inventory first";
            if (bottom - (below.getY() + 1) > 0.5) return "§eLower it right down first";
            EntityItem e = new EntityItem(world, h[0], below.getY() + 1.1, h[2], loadItems.copy());
            e.motionX = e.motionY = e.motionZ = 0;
            world.spawnEntity(e);
            event("SET DOWN " + loadName() + " on the floor at " + below.getX() + "," + (below.getY() + 1) + "," + below.getZ());
            loadItems = ItemStack.EMPTY; loadKind = NONE; loadT = 0;
            controlsChanged();
            return "§aTote emptied on the floor";
        }
        BlockPos place = below.up();
        IBlockState under = world.getBlockState(below);
        if (under.getBlock().isReplaceable(world, below)) return "§eLower the load until it sits on something";
        if (bottom - place.getY() > 0.5) return "§eLower it right down first (it is " + f1(bottom - place.getY()) + " m up)";
        if (!world.getBlockState(place).getBlock().isReplaceable(world, place)) return "§cSomething is in the way down there";
        world.setBlockState(place, loadState, 3);
        if (loadTile != null) {
            TileEntity te = world.getTileEntity(place);
            if (te != null) {
                NBTTagCompound c = loadTile.copy();
                c.setInteger("x", place.getX()); c.setInteger("y", place.getY()); c.setInteger("z", place.getZ());
                te.readFromNBT(c);
                te.markDirty();
                IBlockState st = world.getBlockState(place);
                world.notifyBlockUpdate(place, st, st, 3);
            }
        }
        PackSounds.play(world, place, "machine.clunk", 1f, 0.7f);
        event(String.format(Locale.ROOT, "SET DOWN %s (%.1f t) at %d,%d,%d by %s", loadName(), loadT, place.getX(), place.getY(), place.getZ(), who(p)));
        loadKind = NONE; loadState = null; loadTile = null; loadT = 0;
        controlsChanged();
        return "§aLoad set down";
    }

    /** the panel is broken with a load on the hook: the load comes down where the hook is (never lost) */
    void dropLoad() {
        if (loadKind == ITEMS && !loadItems.isEmpty()) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, loadItems);
        if (loadKind == BLOCK && loadState != null) {
            ItemStack s = new ItemStack(loadState.getBlock(), 1, loadState.getBlock().damageDropped(loadState));
            if (!s.isEmpty()) net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, s);
        }
        loadKind = NONE; loadItems = ItemStack.EMPTY; loadState = null; loadTile = null;
    }

    // ---- the drives -------------------------------------------------------------------------------------------------
    /** one tick of a drive toward a commanded speed: ramped (accel blocks/s per s), returns the new speed */
    static double ramp(double v, double cmd, double accel) {
        double a = accel / 400.0;
        return v + Math.max(-a, Math.min(a, cmd - v));
    }

    /** the commanded speed of one axis (blocks per tick): joystick step 1 = slow (quarter), 2 = fast; inching target */
    double command(int joy, double target, double now, double fast) {
        double f = fast / 20 * (micro() ? 0.1 : 1);
        if (joy != 0) return Math.signum(joy) * (Math.abs(joy) == 1 ? f * 0.25 : f);
        if (!Double.isNaN(target)) { double d = target - now; return Math.abs(d) < 0.02 ? 0 : Math.signum(d) * Math.min(f * 0.5, Math.abs(d) * 0.5); }
        return 0;
    }

    void motion() {
        boolean run = canRun();
        boolean radio = radioMode() && radioLive();
        int b0 = radio ? jb : 0, t0 = radio ? jt : 0, h0 = radio ? jh : 0;
        if (radioMode() && !radioLive() && (vb != 0 || vt != 0 || vh != 0) && run) { note("RADIO LINK LOST - crane stopped"); }
        double cb = run ? command(b0, tb, b, Log8Config.bridgeSpeed) : 0;
        double ct = run ? command(t0, tt, t, Log8Config.trolleySpeed) : 0;
        double ch = run ? command(h0 == 0 ? 0 : -h0, th, rope, Log8Config.hoistSpeed) : 0;   // joystick up = rope shorter
        if (!run) { vb = 0; vt = 0; vh = 0; }                                                 // brakes
        // limits
        if (ch < 0 && rope <= 1.0) { ch = 0; vh = Math.max(0, vh); }
        if (ch < 0 && overload()) { ch = 0; vh = Math.max(0, vh); }
        boolean slack = false;
        if (ch > 0) {
            double[] h = hook();
            double bottom = h[1] - loadDrop() - ch;
            BlockPos q = new BlockPos(Math.floor(h[0]), Math.floor(bottom), Math.floor(h[2]));
            if (!world.getBlockState(q).getBlock().isReplaceable(world, q) || bottom < 0) { ch = 0; vh = Math.min(0, vh); slack = true; }
        }
        if (cb < 0 && b <= 0 || cb > 0 && b >= len) { cb = 0; vb = 0; }
        if (ct < 0 && t <= 0 || ct > 0 && t >= span) { ct = 0; vt = 0; }
        double ob = vb, ot = vt;
        vb = ramp(vb, cb, 0.6); vt = ramp(vt, ct, 0.6); vh = ramp(vh, ch, 1.0);
        if (cb == 0 && Math.abs(vb) < 0.002) vb = 0;
        if (ct == 0 && Math.abs(vt) < 0.002) vt = 0;
        if (ch == 0 && Math.abs(vh) < 0.002) vh = 0;
        b = Math.max(0, Math.min(len, b + vb));
        t = Math.max(0, Math.min(span, t + vt));
        rope = Math.max(1.0, Math.min(ropeMax() + 64, rope + vh));
        if (!Double.isNaN(tb) && Math.abs(tb - b) < 0.03 && vb == 0) tb = Double.NaN;
        if (!Double.isNaN(tt) && Math.abs(tt - t) < 0.03 && vt == 0) tt = Double.NaN;
        if (!Double.isNaN(th) && Math.abs(th - rope) < 0.03 && vh == 0) th = Double.NaN;
        double[] sb = TileYardGantry.sway(swayB, svB, vb - ob, rope + loadDrop() * 0.5, anti() && run), st = TileYardGantry.sway(swayT, svT, vt - ot, rope + loadDrop() * 0.5, anti() && run);
        swayB = sb[0]; svB = sb[1]; swayT = st[0]; svT = st[1];
        put("slack", powered() && slack);
        double kw = Math.abs(vb) * 20 / Log8Config.bridgeSpeed * 8 + Math.abs(vt) * 20 / Log8Config.trolleySpeed * 3
                + (vh < 0 ? Math.abs(vh) * 20 / Log8Config.hoistSpeed * (4 + loadT * 0.9) : vh > 0 ? 1.5 : 0) + (run ? 0.4 : 0);
        wattSum += kw * 1000; wattN++;
        boolean moving = vb != 0 || vt != 0 || vh != 0;
        if (moving && age % 6 == 0) sync();
        if (!moving && wasMoving) sync();
        if (moving && age % 40 == 0) PackSounds.play(world, hook()[0], girderY(), hook()[2], "grid.motor_run", 0.35f, 0.9f + (float) Math.abs(vb) * 2);
        if (!moving && (Math.abs(swayB) + Math.abs(swayT) > 0.01) && age % 4 == 0) sync();
        wasMoving = moving;
    }

    void sync() { net.minecraft.block.state.IBlockState s = world.getBlockState(pos); world.notifyBlockUpdate(pos, s, s, 3); }

    @Override
    protected void serverTick() {
        motion();
        if (age % 20 != 7) return;
        long d = world.getWorldTime() / 24000L;
        if (d != day) { if (day >= 0) event("DAY END: " + liftsDay + " lifts"); day = d; liftsDay = 0; }
        double w = wattN == 0 ? 0 : wattSum / wattN;
        wattSum = 0; wattN = 0;
        double got = mainsTick(live() ? w : 0);
        postLoad(w);
        if (started && !live()) { started = false; event("POWER LOSS - brakes on" + (loadKind != NONE ? ", load held: " + loadName() : "")); }
        if (started && !mainOn()) { started = false; event("MAIN key OFF - crane stopped"); }
        boolean on = powered();
        standing("estop", on && (ctl.get("m_estop") == 1 || radioStop), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "OVERHEAD CRANE " + at() + ": EMERGENCY STOP" + (radioStop ? " (radio)" : ""));
        standing("susp", (!live() || !on) && loadKind != NONE, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "OVERHEAD CRANE " + at() + ": LOAD SUSPENDED WITH NO POWER - " + loadName());
        standing("ovl", on && overload(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "OVERHEAD CRANE " + at() + ": OVERLOAD " + f1(loadT) + " t");
        standing("radio", on && started && radioMode() && remoteSerial != 0 && !radioLive() && lastJoy > 0 && world.getTotalWorldTime() - lastJoy < 20 * 60, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR,
                "OVERHEAD CRANE " + at() + ": RADIO LINK LOST (" + operator + ")");
        display(got);
    }

    void display(double got) {
        boolean on = powered();
        double sway = Math.hypot(swayB, swayT);
        put("pwr", on); put("sup", live()); put("main", on && mainOn()); put("run", on && canRun());
        put("radio", on && radioLive()); put("local", on && !radioMode()); put("rmode", on && radioMode());
        put("swayl", on && sway > 0.12); put("as", on && anti()); put("ovl", on && overload()); put("estop", on && (ctl.get("m_estop") == 1 || radioStop));
        put("lim", on && (b <= 0 || b >= len || t <= 0 || t >= span || rope <= 1.0)); put("hook", on && loadKind != NONE);
        put("mov", on && (vb != 0 || vt != 0 || vh != 0)); put("micro", on && micro()); put("paired", on && remoteSerial != 0);
        put("g_load", on ? (int) Math.round(loadT) : 0);
        put("g_pct", on ? (int) Math.round(loadT * 100 / Log8Config.craneSwl) : 0);
        put("g_kw", on && mains.ok ? (int) Math.round(mains.kw) : 0);
        put("g_sway", on ? (int) Math.round(sway * 100) : 0);
        text("load", on ? String.format(Locale.ROOT, "%5.1f T", loadT) : "");
        text("posb", on ? String.format(Locale.ROOT, "B %4.1f", b) : "");
        text("post", on ? String.format(Locale.ROOT, "T %4.1f", t) : "");
        text("posh", on ? String.format(Locale.ROOT, "H %4.1f", hookY() - pos.getY()) : "");
        text("op", on ? (remoteSerial == 0 ? "NO REMOTE" : "BB " + remoteSerial + (radioLive() ? " " + operator : "")) : "");
        text("rig", on ? (ctl.get("s_rig") == 1 ? "SLING" : "TOTE") : "");
        text("line", on ? !mainOn() ? "MAIN OFF" : ctl.get("m_estop") == 1 || radioStop ? "E-STOP" : !started ? "PRESS START" : loadKind == NONE ? "HOOK EMPTY" : cut(loadName().toUpperCase(Locale.ROOT), 18) : "");
    }

    static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n); }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        boolean local = !radioMode();
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "start": if (radioMode()) return "§eCONTROL is on RADIO - START from the belly box"; return start(p);
            case "stop": started = false; vb = vt = vh = 0; event("STOP by " + who(p)); return "§7Crane stopped (main contactor off)";
            case "reset": radioStop = false; standing("ovl", false, null, null, ""); return "§aReset - press START";
            case "corner": return "§7Runway " + len + " x span " + span + " x rail height " + railY + " - pick the far corner with the Signal Wrench and click here to change it";
            case "unpair": { int was = remoteSerial; remoteSerial = 0; event("REMOTE " + was + " unpaired by " + who(p)); return "§7Belly box unpaired"; }
            case "latch": return local ? latch(p) : "§eCONTROL is on RADIO";
            case "release": return local ? release(p) : "§eCONTROL is on RADIO";
            case "horn": PackSounds.play(world, hook()[0], girderY(), hook()[2], "alarm_horn", 1.2f, 1.1f); return "";
            case "ack": return "§7" + gearState();
            default: break;
        }
        if (id.startsWith("i_")) {
            if (!local) return "§eCONTROL is on RADIO - the inching buttons are locked out";
            if (!canRun()) return "§eCrane not running (START)";
            switch (id) {
                case "i_fwd" -> tb = Math.min(len, Math.round((Double.isNaN(tb) ? b : tb)) + 1);
                case "i_rev" -> tb = Math.max(0, Math.round((Double.isNaN(tb) ? b : tb)) - 1);
                case "i_lft" -> tt = Math.max(0, Math.round((Double.isNaN(tt) ? t : tt)) - 1);
                case "i_rgt" -> tt = Math.min(span, Math.round((Double.isNaN(tt) ? t : tt)) + 1);
                case "i_up" -> th = Math.max(1, (Double.isNaN(th) ? rope : th) - 1);
                case "i_dn" -> th = Math.min(ropeMax() + 64, (Double.isNaN(th) ? rope : th) + 1);
                default -> { return null; }
            }
            return "";
        }
        return null;
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Overhead Bridge Crane " + at(), !powered() ? "§cNO 12 V" : canRun() ? "§aRUNNING" : "§eSTOPPED", page, "CRANE", "HOOK", "RADIO", "LOG");
        boolean on = powered();
        switch (page) {
            case 1 -> {
                s.line("§fHook: §e" + loadName() + String.format(Locale.ROOT, " §f· %.2f t of %.1f t rated · rigging %s", loadT, Log8Config.craneSwl, ctl.get("s_rig") == 1 ? "BLOCK (chain sling)" : "ITEMS (tote)"));
                s.bar("LOAD", loadT, Log8Config.craneSwl, overload() ? 0xC02020 : loadT > Log8Config.craneSwl * 0.9 ? 0xC08010 : 0x30C060, String.format(Locale.ROOT, "%.1f t", loadT));
                BlockPos u = under(loadDrop() + 0.4);
                IBlockState us = world.getBlockState(u);
                s.line(String.format(Locale.ROOT, "§7Under the hook: %s at %d %d %d", world.isAirBlock(u) ? "air" : new ItemStack(us.getBlock(), 1, us.getBlock().damageDropped(us)).getDisplayName(), u.getX(), u.getY(), u.getZ()));
                if (!world.isAirBlock(u)) s.line(String.format(Locale.ROOT, "§7  weighs about %.1f t%s", blockTonnes(us, world.getTileEntity(u)), TileAsrs.handler(world.getTileEntity(u)) != null ? " · has an inventory" : ""));
                s.line("§7LATCH: ITEMS takes a stack from the inventory under the hook; BLOCK slings the block (with its contents).");
                s.line("§7RELEASE: into the inventory under the load, onto the floor, or the block set down on what it rests on.");
                if (radioMode()) s.line("§eCONTROL is on RADIO - the belly box latches and releases."); else s.button("latch", "LATCH", Scr.GREEN).button("release", "RELEASE", Scr.AMBER);
            }
            case 2 -> {
                s.line("§fControl: " + (radioMode() ? "§bRADIO" : "§eLOCAL (panel)") + " §f· belly box " + (remoteSerial == 0 ? "§8not paired" : "§a#" + remoteSerial) + (radioLive() ? " §alink OK §f(" + operator + ")" : remoteSerial != 0 ? " §7no link" : ""));
                s.line(String.format(Locale.ROOT, "§fJoysticks: bridge %+d · trolley %+d · hoist %+d %s", jb, jt, jh, micro() ? "§b(MICRO)" : ""));
                s.line("§7Pair: sneak + right-click this panel with a Crane Radio Remote. Range " + Log8Config.remoteRange + " blocks; losing the link stops the crane.");
                s.line("§7Remote: W/S trolley, A/D bridge, R/F hoist (SHIFT = 2nd step), L latch, U release, SPACE horn, X E-stop, ENTER start.");
                s.button("unpair", "UNPAIR REMOTE", Scr.GREY);
            }
            case 3 -> logPage(s);
            default -> {
                s.line(String.format(Locale.ROOT, "§fRunway %d m · span %d m · rail +%d m · rated %.0f t · %s · %d lifts today (%d total)", len, span, railY, Log8Config.craneSwl, mains.status(), liftsDay, lifts));
                s.bar("BRIDGE", b, Math.max(1, len), 0x4080C0, String.format(Locale.ROOT, "%.1f / %d m  %+.2f m/s", b, len, vb * 20));
                s.bar("TROLLEY", t, Math.max(1, span), 0x40A0A0, String.format(Locale.ROOT, "%.1f / %d m  %+.2f m/s", t, span, vt * 20));
                s.bar("HOOK HEIGHT", Math.max(0, hookY() - pos.getY()), railY + 1.2, 0xC0A030, String.format(Locale.ROOT, "%.1f m  rope %.1f m  %+.2f m/s", hookY() - pos.getY(), rope, -vh * 20));
                double sway = Math.hypot(swayB, swayT);
                s.bar("SWAY", sway, 1.2, sway > 0.3 ? 0xC02020 : sway > 0.12 ? 0xC08010 : 0x30C060, String.format(Locale.ROOT, "%.0f cm  anti-sway %s", sway * 100, anti() ? "ON" : "OFF"));
                s.bar("DRIVES", on && mains.ok ? mains.kw : 0, 30, 0x8060C0, String.format(Locale.ROOT, "%.1f kW", on && mains.ok ? mains.kw : 0));
                s.button("start", "START", Scr.GREEN).button("stop", "STOP", Scr.RED).button("reset", "RESET", Scr.GREY).button("horn", "HORN", Scr.AMBER);
            }
        }
        return s.build();
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (a.equals("latch") || a.equals("release") || a.equals("unpair")) return controlPress(a, p);
        return super.screenAction(p, page, a);
    }

    @Override
    protected void store(NBTTagCompound tg) {
        drawers.write(tg);
        tg.setInteger("len", len); tg.setInteger("span", span); tg.setInteger("railY", railY);
        tg.setDouble("b", b); tg.setDouble("t", t); tg.setDouble("rope", rope);
        tg.setDouble("sb", swayB); tg.setDouble("st", swayT);
        tg.setInteger("serial", remoteSerial); tg.setString("op", operator); tg.setBoolean("started", started); tg.setBoolean("rstop", radioStop);
        tg.setInteger("lk", loadKind); tg.setDouble("lt", loadT);
        if (!loadItems.isEmpty()) tg.setTag("li", loadItems.writeToNBT(new NBTTagCompound()));
        if (loadState != null) tg.setTag("ls", NBTUtil.writeBlockState(new NBTTagCompound(), loadState));
        if (loadTile != null) tg.setTag("ltile", loadTile);
        tg.setInteger("lifts", lifts); tg.setInteger("liftsD", liftsDay); tg.setLong("day", day);
    }

    @Override
    protected void restore(NBTTagCompound tg) {
        drawers.read(tg);
        if (tg.hasKey("len")) { len = tg.getInteger("len"); span = tg.getInteger("span"); railY = tg.getInteger("railY"); }
        if (tg.hasKey("b")) { b = tg.getDouble("b"); t = tg.getDouble("t"); rope = tg.getDouble("rope"); }
        swayB = tg.getDouble("sb"); swayT = tg.getDouble("st");
        remoteSerial = tg.getInteger("serial"); operator = tg.getString("op"); started = tg.getBoolean("started"); radioStop = tg.getBoolean("rstop");
        loadKind = tg.getInteger("lk"); loadT = tg.getDouble("lt");
        loadItems = tg.hasKey("li") ? new ItemStack(tg.getCompoundTag("li")) : ItemStack.EMPTY;
        loadState = tg.hasKey("ls") ? NBTUtil.readBlockState(tg.getCompoundTag("ls")) : null;
        loadTile = tg.hasKey("ltile") ? tg.getCompoundTag("ltile") : null;
        lifts = tg.getInteger("lifts"); liftsDay = tg.getInteger("liftsD"); day = tg.hasKey("day") ? tg.getLong("day") : -1;
        if (world != null && world.isRemote && Double.isNaN(drawB)) { drawB = b; drawT = t; drawRope = rope; }
    }

    /** the remote's display (ItemCraneRemote -> GuiCraneRemote) */
    NBTTagCompound remoteState(EntityPlayer p) {
        NBTTagCompound s = new NBTTagCompound();
        s.setBoolean("link", true);
        s.setString("name", wiredName());
        s.setBoolean("pwr", powered()); s.setBoolean("live", live()); s.setBoolean("run", canRun()); s.setBoolean("radio", radioMode());
        s.setBoolean("estop", ctl.get("m_estop") == 1 || radioStop); s.setBoolean("as", anti()); s.setBoolean("micro", micro()); s.setBoolean("ovl", overload());
        s.setDouble("load", loadT); s.setDouble("swl", Log8Config.craneSwl); s.setString("hook", loadName());
        s.setDouble("b", b); s.setDouble("t", t); s.setDouble("h", hookY() - pos.getY()); s.setInteger("len", len); s.setInteger("span", span);
        s.setDouble("sway", Math.hypot(swayB, swayT));
        double[] h = hook();
        s.setDouble("dist", Math.sqrt(p.getDistanceSq(h[0], p.posY, h[2])));
        s.setInteger("range", Log8Config.remoteRange);
        s.setString("rig", ctl.get("s_rig") == 1 ? "SLING" : "TOTE");
        s.setString("msg", log.isEmpty() ? "" : log.peekFirst());
        return s;
    }
}
