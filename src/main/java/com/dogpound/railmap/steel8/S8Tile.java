package com.dogpound.railmap.steel8;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.TileDcsStation;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.FluidTankProperties;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.function.Predicate;

/**
 * Shared base of the batch 8 A steelworks (BOF, Ladle Furnace, Ladle Crane, Continuous Caster, Hot Strip Mill): the
 * batch 7 E DcsTile (working model controls, 12 V terminal on the WIRED page, its own real HV supply, the paged screen
 * with process mimic + trends, alarms and recorder events) plus
 * <ul>
 *   <li>ladle spots: places a Steel Ladle stands (BOF ladle car, LF car, caster turret arms) that the Ladle Crane sees,
 *   picks up from and sets down on;</li>
 *   <li>real chest storages (IFurniture, the office-store GUI) exposed to hoppers / pipes: insert into the charge
 *   storage, extract from the output storage; outputs also go straight onto a factory conveyor or into a chest touching
 *   the plant;</li>
 *   <li>fluid tanks for pipes (hot metal, oxygen, water, hydrogen);</li>
 *   <li>DCS compatibility: its alarms carry its position (they show on any DCS Operator Station's ALARMS page in range)
 *   and a DCS station's plant-wide ESD within 48 blocks E-stops it.</li>
 * </ul>
 */
public abstract class S8Tile extends DcsTile implements IFurniture {
    protected final ItemStack[] ladle;
    private int esdScan;
    private boolean dcsEsd;

    protected S8Tile(Supply s, int ladleSpots) {
        super(s);
        ladle = new ItemStack[ladleSpots];
        java.util.Arrays.fill(ladle, ItemStack.EMPTY);
    }

    // ---- frame: model pixels (north-facing model) -> world ---------------------------------------------------------
    /** a point given in model px (x right, y up, z back, block = 0..16) in world coordinates */
    public Vec3d local(double px, double py, double pz) {
        double[] r = com.dogpound.railmap.big.Big.realPx(this, new double[]{px, py, pz});   // full size: where that part of the plant really is
        px = r[0]; py = r[1]; pz = r[2];
        EnumFacing f = controlFacing();
        EnumFacing right = f.rotateY();
        double lx = px / 16 - 0.5, lz = pz / 16 - 0.5;           // from the block centre: +x right, +z toward the back
        double wx = pos.getX() + 0.5 + right.getXOffset() * lx - f.getXOffset() * lz;
        double wz = pos.getZ() + 0.5 + right.getZOffset() * lx - f.getZOffset() * lz;
        return new Vec3d(wx, pos.getY() + py / 16, wz);
    }

    // ---- ladle spots ----------------------------------------------------------------------------------------------
    /** model px of where a ladle stands on spot i (its base centre) */
    protected abstract double[] spotPx(int i);
    public String spotName(int i) { return "LADLE " + (i + 1); }
    public int spots() { return ladle.length; }
    public Vec3d spot(int i) { double[] p = spotPx(i); return local(p[0], p[1], p[2]); }
    public ItemStack ladle(int i) { return ladle[i]; }
    /** the crane may take the ladle off this spot now (null = yes, else why not) */
    public String canTake(int i) { return null; }
    /** the crane may set a ladle down on this spot now */
    public String canPut(int i, ItemStack l) { return ladle[i].isEmpty() ? null : "spot occupied"; }
    public ItemStack take(int i) { ItemStack l = ladle[i]; ladle[i] = ItemStack.EMPTY; event("ladle lifted off " + spotName(i) + " (" + Heat.brief(l) + ")"); markDirty(); controlsChanged(); return l; }
    public void put(int i, ItemStack l) { ladle[i] = l; event("ladle set down on " + spotName(i) + " (" + Heat.brief(l) + ")"); markDirty(); controlsChanged(); }

    /** the LADLE push: set an empty cold ladle you hold on the first free spot, or take an empty cold one back */
    protected String handLadle(EntityPlayer p) {
        if (p == null) return "§7The ladle is set by hand or by the crane";
        ItemStack h = p.getHeldItemMainhand();
        if (h.getItem() instanceof ItemLadle) {
            if (Heat.hot(h)) return "§cA hot ladle goes on with the crane";
            for (int i = 0; i < ladle.length; i++) if (canPut(i, h) == null) { put(i, h.splitStack(1)); return "§aLadle set on " + spotName(i); }
            return "§eNo free ladle spot here";
        }
        for (int i = 0; i < ladle.length; i++)
            if (!ladle[i].isEmpty() && !Heat.hot(ladle[i]) && canTake(i) == null) { ItemHandlerHelper.giveItemToPlayer(p, take(i)); return "§7Empty ladle taken"; }
        return "§7Hold an empty Steel Ladle to set it here (hot / full ladles: the Ladle Crane)";
    }

    // ---- storages ------------------------------------------------------------------------------------------------
    /** where hoppers / pipes insert (null = nowhere) */
    protected IInventory chargeInv() { return null; }
    /** what they extract (null = nothing) */
    protected IInventory outInv() { return null; }
    protected FluidTank[] tanks() { return new FluidTank[0]; }
    /** may this fluid go into tank i */
    protected boolean tankTakes(int i, FluidStack f) { return true; }

    protected static InventoryBasic inv(String name, int n, S8Tile owner) { InventoryBasic b = new InventoryBasic(name, true, n); b.addInventoryChangeListener(i -> owner.markDirty()); return b; }

    @Override public void dropAll() {
        for (int k = 0; k < 4; k++) if (storage(k) != null) InventoryHelper.dropInventoryItems(world, pos, storage(k));
        for (int i = 0; i < ladle.length; i++) if (!ladle[i].isEmpty()) {
            if (Heat.full(ladle[i])) spill(spot(i), Heat.units(ladle[i]), "plant broken up with a full ladle on it");
            InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, ladle[i]);
            ladle[i] = ItemStack.EMPTY;
        }
    }

    /** count / take items matching a test from an inventory */
    protected static int count(IInventory v, Predicate<ItemStack> p) { int n = 0; for (int i = 0; i < v.getSizeInventory(); i++) if (p.test(v.getStackInSlot(i))) n += v.getStackInSlot(i).getCount(); return n; }
    protected static ItemStack takeOne(IInventory v, Predicate<ItemStack> p) {
        for (int i = 0; i < v.getSizeInventory(); i++) if (!v.getStackInSlot(i).isEmpty() && p.test(v.getStackInSlot(i))) return v.decrStackSize(i, 1);
        return ItemStack.EMPTY;
    }
    protected static boolean ore(ItemStack s, String... names) {
        if (s.isEmpty()) return false;
        for (int id : net.minecraftforge.oredict.OreDictionary.getOreIDs(s)) { String n = net.minecraftforge.oredict.OreDictionary.getOreName(id); for (String x : names) if (n.equals(x)) return true; }
        return false;
    }

    /** a product: straight onto a touching conveyor / into a touching chest (not another steel plant), else the output store */
    protected boolean emit(ItemStack s) {
        if (s.isEmpty()) return true;
        for (EnumFacing f : EnumFacing.values()) {
            TileEntity t = world.getTileEntity(pos.offset(f));
            if (t == null || t instanceof S8Tile) continue;
            IItemHandler h = t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, f.getOpposite());
            if (h == null) continue;
            s = ItemHandlerHelper.insertItemStacked(h, s, false);
            if (s.isEmpty()) return true;
        }
        IInventory o = outInv();
        if (o == null) return false;
        s = ItemHandlerHelper.insertItemStacked(new InvWrapper(o), s, false);
        return s.isEmpty();
    }

    protected boolean outRoom() { IInventory o = outInv(); if (o == null) return true; for (int i = 0; i < o.getSizeInventory(); i++) if (o.getStackInSlot(i).isEmpty()) return true; return false; }

    // ---- molten steel where it should not be ---------------------------------------------------------------------
    /** liquid steel on the floor: alarm, recorder, fire and burns around it (S8Config.spillsBurn) */
    protected void spill(Vec3d at, double units, String why) {
        String msg = String.format(java.util.Locale.ROOT, "MOLTEN STEEL SPILL %.0f t at %d,%d,%d - %s", units * Heat.UNIT_T, (int) at.x, (int) at.y, (int) at.z, why);
        AlarmManager.get(world).raise(world, "steel8:spill:" + pos.toLong() + ":" + world.getTotalWorldTime(), AlarmManager.Cat.FIRE, AlarmManager.Sev.CRITICAL, msg, new BlockPos(at), false);
        event(msg);
        PackSounds.play(world, new BlockPos(at), "machine.explosion", 1.2f, 0.7f);
        if (world instanceof WorldServer ws) {
            ws.spawnParticle(EnumParticleTypes.LAVA, at.x, at.y + 0.5, at.z, 60, 1.2, 0.4, 1.2, 0.1);
            ws.spawnParticle(EnumParticleTypes.SMOKE_LARGE, at.x, at.y + 1, at.z, 40, 1.0, 0.6, 1.0, 0.03);
        }
        if (!S8Config.spillsBurn) return;
        for (Entity e : world.getEntitiesWithinAABB(EntityLivingBase.class, new AxisAlignedBB(at.x - 3, at.y - 2, at.z - 3, at.x + 3, at.y + 3, at.z + 3))) {
            e.setFire(10);
            e.attackEntityFrom(DamageSource.LAVA, 8);
        }
        BlockPos c = new BlockPos(at);
        for (int i = 0; i < Math.min(12, 2 + units); i++) {
            BlockPos q = c.add(world.rand.nextInt(5) - 2, 0, world.rand.nextInt(5) - 2);
            for (int dy = 2; dy >= -3; dy--) {
                BlockPos r = q.up(dy);
                if (world.isAirBlock(r) && world.getBlockState(r.down()).isSideSolid(world, r.down(), EnumFacing.UP)) { world.setBlockState(r, Blocks.FIRE.getDefaultState()); break; }
            }
        }
    }

    // ---- DCS ------------------------------------------------------------------------------------------------------
    /** a DCS Operator Station within 48 blocks has its plant-wide ESD in */
    protected boolean dcsEsd() {
        if (esdScan-- > 0) return dcsEsd;
        esdScan = 5;
        dcsEsd = false;
        for (TileEntity t : world.loadedTileEntityList)
            if (t instanceof TileDcsStation d && !t.isInvalid() && t.getPos().distanceSq(pos) <= 48 * 48 && d.controls().get("m_esd") == 1) { dcsEsd = true; break; }
        return dcsEsd;
    }

    /** a momentary alarm (a trip) that waits for ACK, and a recorder event */
    protected void trip(String k, AlarmManager.Cat cat, AlarmManager.Sev sev, String text) {
        AlarmManager.get(world).raise(world, akey(k) + ":" + world.getTotalWorldTime(), cat, sev, text, pos, false);
        event("TRIP " + text);
    }

    protected boolean estop() { return ctl.get("m_estop") == 1 || dcsEsd(); }

    /** seconds of plant time that pass in one real second */
    protected static double dt() { return S8Config.speedup; }

    // ---- capabilities ---------------------------------------------------------------------------------------------
    @Override
    public boolean hasCapability(Capability<?> c, EnumFacing f) {
        if (c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return chargeInv() != null || outInv() != null;
        if (c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return tanks().length > 0;
        return super.hasCapability(c, f);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getCapability(Capability<T> c, EnumFacing f) {
        if (c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY && (chargeInv() != null || outInv() != null)) return (T) items();
        if (c == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY && tanks().length > 0) return (T) fluids();
        return super.getCapability(c, f);
    }

    private IItemHandler items() {
        IInventory in = chargeInv(), out = outInv();
        int ni = in == null ? 0 : in.getSizeInventory(), no = out == null ? 0 : out.getSizeInventory();
        InvWrapper wi = in == null ? null : new InvWrapper(in), wo = out == null ? null : new InvWrapper(out);
        return new IItemHandler() {
            @Override public int getSlots() { return ni + no; }
            @Override public ItemStack getStackInSlot(int s) { return s < ni ? wi.getStackInSlot(s) : wo.getStackInSlot(s - ni); }
            @Override public ItemStack insertItem(int s, ItemStack st, boolean sim) { return s < ni ? wi.insertItem(s, st, sim) : st; }
            @Override public ItemStack extractItem(int s, int n, boolean sim) { return s >= ni ? wo.extractItem(s - ni, n, sim) : ItemStack.EMPTY; }
            @Override public int getSlotLimit(int s) { return 64; }
        };
    }

    private IFluidHandler fluids() {
        FluidTank[] t = tanks();
        return new IFluidHandler() {
            @Override public IFluidTankProperties[] getTankProperties() {
                IFluidTankProperties[] p = new IFluidTankProperties[t.length];
                for (int i = 0; i < t.length; i++) p[i] = new FluidTankProperties(t[i].getFluid(), t[i].getCapacity());
                return p;
            }
            @Override public int fill(FluidStack r, boolean doFill) {
                if (r == null) return 0;
                for (int i = 0; i < t.length; i++)
                    if (tankTakes(i, r) && (t[i].getFluid() == null || t[i].getFluid().isFluidEqual(r))) { int n = t[i].fill(r, doFill); if (n > 0) { if (doFill) markDirty(); return n; } }
                return 0;
            }
            @Override public FluidStack drain(FluidStack r, boolean doDrain) { return null; }
            @Override public FluidStack drain(int max, boolean doDrain) { return null; }
        };
    }

    // ---- save ------------------------------------------------------------------------------------------------------
    protected void saveBase(NBTTagCompound t) {
        for (int i = 0; i < ladle.length; i++) t.setTag("ladle" + i, ladle[i].writeToNBT(new NBTTagCompound()));
        FluidTank[] tk = tanks();
        for (int i = 0; i < tk.length; i++) t.setTag("tank" + i, tk[i].writeToNBT(new NBTTagCompound()));
        for (int k = 0; k < 4; k++) if (storage(k) != null) t.setTag("store" + k, com.dogpound.railmap.block.TileFurniture.save(storage(k)));
    }

    protected void loadBase(NBTTagCompound t) {
        for (int i = 0; i < ladle.length; i++) ladle[i] = t.hasKey("ladle" + i) ? new ItemStack(t.getCompoundTag("ladle" + i)) : ItemStack.EMPTY;
        FluidTank[] tk = tanks();
        for (int i = 0; i < tk.length; i++) { tk[i].setFluid(null); if (t.hasKey("tank" + i)) tk[i].readFromNBT(t.getCompoundTag("tank" + i)); }
        for (int k = 0; k < 4; k++) if (storage(k) != null && t.hasKey("store" + k)) com.dogpound.railmap.block.TileFurniture.load(storage(k), t.getCompoundTag("store" + k));
    }

    @Override public String storeName(int k) { return storage(k) == null ? "" : storage(k).getName(); }
    @Override public int storeSize(int k) { return storage(k) == null ? 0 : storage(k).getSizeInventory(); }

    @Override public AxisAlignedBB getRenderBoundingBox() { return INFINITE_EXTENT_AABB; }
    @Override public double getMaxRenderDistanceSquared() { return 160 * 160; }

    protected static String f1(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }
    protected static String f3(double v) { return String.format(java.util.Locale.ROOT, "%.3f", v); }
    protected static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
