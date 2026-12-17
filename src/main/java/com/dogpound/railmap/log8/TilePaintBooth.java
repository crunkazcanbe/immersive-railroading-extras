package com.dogpound.railmap.log8;

import cam72cam.immersiverailroading.entity.EntityCoupleableRollingStock;
import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import cam72cam.immersiverailroading.entity.EntityRollingStock;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.ctl.Drawers;
import com.dogpound.railmap.depot.DepotTicker;
import com.dogpound.railmap.depot.FleetData;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sim.SimData;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.util.*;

/**
 * Paint Booth (batch 8 #20): a downdraft spray booth with two six-axis paint robots on a turntable, a paint kitchen
 * (five pigment tanks: cyan, magenta, yellow, black, white - fed with dyes), the booth's extract fan and filter wall,
 * solvent (LEL) monitoring and the control panel.
 * <ul>
 *   <li>Colour mixing: the five tint selectors set the recipe (parts of each pigment); MIX makes a 5 L pot from the
 *       tanks - the colour comes out of a Kubelka-Munk mix, shown in hex. FLUSH empties the pot.</li>
 *   <li>PARTS: whatever goes in the IN hatch (by hand, belt, hopper or AGV) is sprayed: PASSES x gun FLOW sets the dry
 *       film thickness (60-150 um is right; thinner is THIN, thicker RUNS). Painted parts come out WET at the OUT hatch -
 *       cure them in a Curing Oven. Leather takes the colour, containers are repainted, wool / glass / clay / concrete
 *       take the nearest dye; every part carries its coat.</li>
 *   <li>TRAIN: Signal-Wrench the paint-bay rail onto RAIL; the stopped train there is sprayed car by car and baked at
 *       60 C, then gets its new livery through the depot's livery system (the MIX colour, the operating company's
 *       colours or the builder's paint) - the paint weathering starts again from that day.</li>
 *   <li>Interlocks: no spraying under 0.3 m/s downdraft or at 25 % LEL; a loaded filter cuts the airflow (FILTER needs 4
 *       paper in the filter cupboard). E-stop, no 12 V or no 480 V stop the guns. Alarms + recorder events.</li>
 * </ul>
 */
public class TilePaintBooth extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final Drawers drawers = new Drawers(this, new String[]{"pin", "pout", "kit", "filt"}, new String[]{"IN hatch (parts to paint)", "OUT hatch (painted parts)", "Paint kitchen (dyes = pigments)", "Filter cupboard (paper)"}, new int[]{9, 9, 9, 9});
    @Override public IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); if (!work.isEmpty()) { net.minecraft.inventory.InventoryHelper.spawnItemStack(world, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, work); work = ItemStack.EMPTY; } }

    static final double TANK = 20, POT = 5;
    static final int[] FLOW_UM = {15, 25, 40};
    static final double[] FAN = {0, 0.35, 0.55};
    static final String[] JOB = {"PARTS", "TRAIN"}, COL = {"MIX", "COMPANY", "BUILDER"};
    static final int PASS_TICKS = 60, CAR_TICKS = 400, BAKE_TICKS = 600;

    public final double[] tanks = new double[5];
    public double pot, filter, lel, boothT = 20, air, lastDft;
    public int potRgb = 0xF4F4F0;
    int[] potParts = new int[5];
    public ItemStack work = ItemStack.EMPTY;
    public int workT, workNeed;
    public boolean spraying;
    // train job
    long rail = Long.MIN_VALUE;
    final List<UUID> cars = new ArrayList<>();
    int carIdx, trainPhase, trainT;            // phase 0 none, 1 spray, 2 bake
    int parts, trainsDone;
    double wattSum; int wattN;
    boolean wasSpray;

    public TilePaintBooth() { super(new Supply(Elec.Level.AC480, Elec.Level.AC208)); }

    @Override public String wiredName() { return "Paint booth " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V" : String.format(Locale.ROOT, "%s · pot %.1f L %s · airflow %.2f m/s · LEL %.0f %% · %d parts painted", running() ? "ON" : "OFF", pot, Paint.hex(potRgb), air, lel, parts); }
    @Override public int wiredLamp() { return !powered() ? 3 : lel >= 25 || ctl.get("m_estop") == 1 ? 2 : 1; }
    @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(pos).grow(3, 3, 3); }

    boolean running() { return live() && ctl.get("k_on") == 1 && ctl.get("m_estop") == 0; }
    int sel(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    int[] recipe() { return new int[]{sel("s_c", 6), sel("s_m", 6), sel("s_y", 6), sel("s_k", 6), sel("s_w", 6)}; }
    double te() { return ctl.get("k_estat") == 1 ? 0.85 : 0.55; }
    boolean sprayOk() { return running() && air >= 0.3 && lel < 25; }

    /** litres of paint a part job takes */
    static double litres(double dft, int count, double te) { return 0.05 * (dft / 20.0) * Math.max(1, count / 8.0) / te; }

    // ---- outside world: IN hatch insert, OUT hatch extract --------------------------------------------------------------
    private final IItemHandler face = new ItemStackHandler(0) {
        @Override public int getSlots() { return 18; }
        @Override public ItemStack getStackInSlot(int s) { return s < 9 ? drawers.storage(0).getStackInSlot(s) : drawers.storage(1).getStackInSlot(s - 9); }
        @Override public ItemStack insertItem(int s, ItemStack st, boolean sim) { return s < 9 ? new InvWrapper(drawers.storage(0)).insertItem(s, st, sim) : st; }
        @Override public ItemStack extractItem(int s, int n, boolean sim) { return s >= 9 ? new InvWrapper(drawers.storage(1)).extractItem(s - 9, n, sim) : ItemStack.EMPTY; }
        @Override public int getSlotLimit(int s) { return 64; }
        @Override public void setStackInSlot(int s, ItemStack st) { if (s < 9) drawers.storage(0).setInventorySlotContents(s, st); else drawers.storage(1).setInventorySlotContents(s - 9, st); }
    };
    @Override public boolean hasCapability(Capability<?> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @Override @SuppressWarnings("unchecked") public <T> T getCapability(Capability<T> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY ? (T) face : super.getCapability(c, f); }

    // ---- paint kitchen -----------------------------------------------------------------------------------------------
    void dissolve() {
        IInventory k = drawers.storage(2);
        for (int i = 0; i < k.getSizeInventory(); i++) {
            ItemStack s = k.getStackInSlot(i);
            double[] p = Paint.pigment(s);
            if (p == null) continue;
            boolean room = true;
            for (int j = 0; j < 5; j++) if (tanks[j] + p[j] > TANK) room = false;
            if (!room) continue;
            for (int j = 0; j < 5; j++) tanks[j] += p[j];
            s.shrink(1);
            k.markDirty();
            return;                                                    // one dye a second
        }
    }

    String mix(EntityPlayer p) {
        if (!powered()) return "§cNo 12 V";
        int[] r = recipe();
        int tot = 0;
        for (int x : r) tot += x;
        if (tot == 0) return "§eSet a recipe on the tint selectors first (parts of C M Y K W)";
        double need = POT - pot;
        if (need < 0.1) return "§7The pot is full - FLUSH it to mix a new colour";
        if (pot > 0.1 && !Arrays.equals(r, potParts)) return "§eThe pot holds " + Paint.hex(potRgb) + " - FLUSH it before mixing another colour";
        for (int j = 0; j < 5; j++) if (tanks[j] < need * r[j] / tot - 1e-6) return String.format(Locale.ROOT, "§cNot enough %s pigment: need %.1f L, %.1f L in the tank (feed dyes into the paint kitchen)", Paint.PIG[j], need * r[j] / tot, tanks[j]);
        for (int j = 0; j < 5; j++) tanks[j] -= need * r[j] / tot;
        pot = POT; potParts = r.clone(); potRgb = Paint.mix(r);
        PackSounds.play(world, pos, "machine.bubbles", 0.6f, 1.2f);
        event("MIXED " + Paint.hex(potRgb) + " (C" + r[0] + " M" + r[1] + " Y" + r[2] + " K" + r[3] + " W" + r[4] + ") " + f1(need) + " L by " + who(p));
        sync();
        return "§aMixed " + Paint.hex(potRgb) + " - " + f1(pot) + " L in the pot";
    }

    // ---- train -------------------------------------------------------------------------------------------------------
    BlockPos railPos() { return rail == Long.MIN_VALUE ? null : BlockPos.fromLong(rail); }

    List<EntityCoupleableRollingStock> trainInBay() {
        BlockPos r = railPos();
        if (r == null) return Collections.emptyList();
        try {
            EntityCoupleableRollingStock best = null; double bd = 64;
            for (EntityCoupleableRollingStock s : cam72cam.mod.world.World.get(world).getEntities(EntityCoupleableRollingStock.class)) {
                if (s.isDead()) continue;
                cam72cam.mod.math.Vec3d v = s.getPosition();
                double d = (v.x - r.getX() - 0.5) * (v.x - r.getX() - 0.5) + (v.z - r.getZ() - 0.5) * (v.z - r.getZ() - 0.5);
                if (d < bd && Math.abs(v.y - r.getY()) < 4) { bd = d; best = s; }
            }
            return best == null ? Collections.emptyList() : best.getTrain(false);
        } catch (RuntimeException | LinkageError e) { return Collections.emptyList(); }
    }

    static boolean moving(EntityRollingStock s) { return s instanceof EntityMoveableRollingStock m && m.getCurrentSpeed() != null && Math.abs(m.getCurrentSpeed().metric()) > 1; }

    EntityRollingStock car(UUID u) {
        try { for (EntityRollingStock s : cam72cam.mod.world.World.get(world).getEntities(EntityRollingStock.class)) if (s.getUUID().equals(u)) return s; } catch (RuntimeException | LinkageError ignored) { }
        return null;
    }

    String startTrain(EntityPlayer p) {
        if (lockedOut(p) != null) return lockedOut(p);
        if (trainPhase != 0) return "§eA train is already being painted (STOP to abort)";
        if (railPos() == null) return "§eLink the paint-bay rail first (Signal Wrench onto RAIL)";
        List<EntityCoupleableRollingStock> t = trainInBay();
        if (t.isEmpty()) return "§eNo train in the paint bay";
        for (EntityCoupleableRollingStock s : t) if (moving(s)) return "§eThe train is moving - stop it in the bay";
        int col = sel("s_col", 3);
        if (col == 0 && pot < Log8Config.litresPerCar) return "§cNot enough paint in the pot for a car (" + f1(Log8Config.litresPerCar) + " L each) - MIX";
        cars.clear();
        for (EntityCoupleableRollingStock s : t) cars.add(s.getUUID());
        carIdx = 0; trainPhase = 1; trainT = 0;
        event("TRAIN PAINT JOB: " + cars.size() + " vehicles, " + (col == 0 ? Paint.hex(potRgb) : COL[col] + " livery") + " by " + who(p));
        return "§aPainting " + cars.size() + " vehicles";
    }

    void trainTick() {
        if (trainPhase == 0) return;
        if (!running()) return;
        EntityRollingStock c = carIdx < cars.size() ? car(cars.get(carIdx)) : null;
        for (UUID u : cars) { EntityRollingStock s = car(u); if (s != null && moving(s)) { abortTrain("the train moved during painting"); return; } }
        if (trainPhase == 1) {
            if (c == null) { abortTrain("a vehicle left the bay"); return; }
            if (!sprayOk()) { spraying = false; return; }
            spraying = true;
            int col = sel("s_col", 3);
            if (col == 0) {
                double use = Log8Config.litresPerCar / CAR_TICKS;
                if (pot < use) { abortTrain("ran out of paint"); return; }
                pot -= use;
            }
            if (++trainT % 5 == 0 && world instanceof WorldServer ws) {
                cam72cam.mod.math.Vec3d v = c.getPosition();
                int rgb = col == 0 ? potRgb : 0xD0D0D0;
                for (int k = 0; k < 6; k++) ws.spawnParticle(EnumParticleTypes.REDSTONE, v.x + (world.rand.nextDouble() - 0.5) * 3, v.y + 1 + world.rand.nextDouble() * 2.5, v.z + (world.rand.nextDouble() - 0.5) * 3, 0,
                        Math.max(0.01, ((rgb >> 16) & 255) / 255.0), ((rgb >> 8) & 255) / 255.0, (rgb & 255) / 255.0, 1.0);
            }
            if (trainT >= CAR_TICKS) { trainT = 0; carIdx++; note("Car " + carIdx + " of " + cars.size() + " sprayed"); if (carIdx >= cars.size()) { trainPhase = 2; spraying = false; event("TRAIN SPRAYED - baking at 60 C"); } }
        } else if (trainPhase == 2) {
            spraying = false;
            if (boothT < 58) return;
            if (++trainT >= BAKE_TICKS) finishTrain();
        }
    }

    void finishTrain() {
        int col = sel("s_col", 3);
        SimData data = SimData.get(world);
        int n = 0;
        for (UUID u : cars) {
            SimData.Car c = data.of(u);
            c.livery = col == 0 ? 2 : col == 1 ? 1 : 0;
            c.liveryRgb = col == 0 ? potRgb : -1;
            FleetData.Unit fu = DepotTicker.live(u);
            c.paintKm = fu == null ? 0 : fu.km;
            if (fu != null) fu.note(world, "repainted at the paint shop - " + (col == 0 ? Paint.hex(potRgb) : COL[col] + " livery"));
            n++;
        }
        data.markDirty();
        trainsDone++;
        event("TRAIN REPAINTED: " + n + " vehicles in " + (col == 0 ? Paint.hex(potRgb) : COL[col] + " livery"));
        PackSounds.play(world, pos, "ui.stamp", 0.8f, 1f);
        trainPhase = 0; cars.clear(); trainT = 0;
    }

    void abortTrain(String why) {
        spraying = false;
        trip("train", AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PAINT BOOTH " + at() + ": train job aborted - " + why);
        trainPhase = 0; cars.clear(); trainT = 0;
    }

    // ---- parts -------------------------------------------------------------------------------------------------------
    void partTick() {
        if (sel("s_job", 2) != 0 || trainPhase != 0) return;
        if (work.isEmpty()) {
            if (!running() || pot <= 0.01 || age % 20 != 0) { spraying = false; return; }
            IInventory in = drawers.storage(0);
            for (int i = 0; i < in.getSizeInventory(); i++) if (!in.getStackInSlot(i).isEmpty()) { work = in.removeStackFromSlot(i); in.markDirty(); break; }
            if (work.isEmpty()) { spraying = false; return; }
            workT = 0; workNeed = PASS_TICKS * (sel("s_pass", 4) + 1);
            note("ON THE TURNTABLE: " + work.getCount() + "x " + work.getDisplayName());
            sync();
        }
        if (workT >= workNeed) {                                                                           // done: out it goes
            double dft = (sel("s_pass", 4) + 1) * FLOW_UM[sel("s_flow", 3)] * (1 - filter * 0.15) * (0.95 + world.rand.nextDouble() * 0.1);
            ItemStack out = Paint.coat(work, potRgb, dft);
            if (!ItemHandlerHelper.insertItemStacked(new InvWrapper(drawers.storage(1)), out.copy(), true).isEmpty()) { spraying = false; if (age % 200 == 0) note("OUT hatch full - waiting"); return; }
            ItemHandlerHelper.insertItemStacked(new InvWrapper(drawers.storage(1)), out, false);
            double l = litres(dft, work.getCount(), te());
            pot = Math.max(0, pot - l);
            filter = Math.min(1, filter + l * (1 - te()) * 0.08);
            lastDft = dft; parts += work.getCount();
            event(String.format(Locale.ROOT, "PAINTED %dx %s %s %.0f um %s (%.2f L)", work.getCount(), work.getDisplayName(), Paint.hex(potRgb), dft, Paint.QUAL[Paint.quality(dft)], l));
            work = ItemStack.EMPTY; spraying = false;
            sync();
            return;
        }
        spraying = sprayOk() && pot > 0.01;
        if (spraying) workT++;
    }

    @Override
    public String link(String control, BlockPos pick, EntityPlayer who) {
        if (!control.equals("rail")) return null;
        if (!com.dogpound.railmap.scan.SwitchControl.isRail(world, pick)) return "§cRAIL is the IR track in the paint bay";
        if (pick.distanceSq(pos) > 32 * 32) return "§cThe paint bay must be within 32 blocks of the booth";
        rail = pick.toLong();
        event("PAINT BAY RAIL at " + pick.getX() + "," + pick.getY() + "," + pick.getZ() + " by " + who(who));
        controlsChanged();
        return "§aPaint bay rail linked";
    }

    void sync() { net.minecraft.block.state.IBlockState s = world.getBlockState(pos); world.notifyBlockUpdate(pos, s, s, 3); }

    @Override
    protected void serverTick() {
        partTick();
        trainTick();
        if (spraying != wasSpray) { wasSpray = spraying; sync(); }
        if (spraying && age % 3 == 0 && world instanceof WorldServer ws && trainPhase == 0) {
            EnumFacing f = controlFacing();
            double x = pos.getX() + 0.5 - f.getXOffset() * 0.3, z = pos.getZ() + 0.5 - f.getZOffset() * 0.3;
            ws.spawnParticle(EnumParticleTypes.REDSTONE, x + (world.rand.nextDouble() - 0.5) * 1.2, pos.getY() + 0.7 + world.rand.nextDouble() * 0.5, z + (world.rand.nextDouble() - 0.5) * 1.2, 0,
                    Math.max(0.01, ((potRgb >> 16) & 255) / 255.0), ((potRgb >> 8) & 255) / 255.0, (potRgb & 255) / 255.0, 1.0);
        }
        if (age % 20 != 5) return;
        dissolve();
        boolean on = running();
        air = on ? FAN[sel("s_fan", 3)] * (1 - 0.6 * filter) : 0;
        double sprayRate = spraying ? (trainPhase == 1 ? 1.5 : 0.6 + 0.4 * sel("s_flow", 3)) : 0;
        lel = Math.max(0, Math.min(100, lel + sprayRate * 6 * (ctl.get("k_estat") == 1 ? 0.7 : 1) - lel * (air * 0.6 + 0.02)));
        boolean bake = on && trainPhase == 2;
        boothT += ((bake ? 62 : 20) - boothT) * (bake ? 0.05 : 0.02);
        double w = !live() ? 0 : 400 + (on ? (sel("s_fan", 3) == 2 ? 7500 : sel("s_fan", 3) == 1 ? 4000 : 0) : 0) + (spraying ? 4000 : 0) + (bake && boothT < 61 ? 30000 : bake ? 8000 : 0);
        mainsTick(w);
        postLoad(w);
        if (Log8Config.fumesHurt && spraying && lel > 10)
            for (EntityPlayer p : world.getEntitiesWithinAABB(EntityPlayer.class, new AxisAlignedBB(pos).grow(4, 2, 4)))
                if (p.getItemStackFromSlot(net.minecraft.inventory.EntityEquipmentSlot.HEAD).isEmpty()) p.addPotionEffect(new PotionEffect(MobEffects.NAUSEA, 120, 0));
        boolean pw = powered();
        boolean wantSpray = on && (!work.isEmpty() || trainPhase == 1);
        standing("lel", pw && lel >= 25, AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "PAINT BOOTH " + at() + ": SOLVENT " + Math.round(lel) + " % LEL - guns interlocked");
        standing("air", pw && wantSpray && air < 0.3, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PAINT BOOTH " + at() + ": LOW DOWNDRAFT " + String.format(Locale.ROOT, "%.2f", air) + " m/s - guns interlocked");
        standing("filt", pw && filter > 0.7, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PAINT BOOTH " + at() + ": FILTER WALL LOADED " + Math.round(filter * 100) + " % - change it");
        standing("estop", pw && ctl.get("m_estop") == 1, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MAJOR, "PAINT BOOTH " + at() + ": EMERGENCY STOP");
        standing("paint", pw && on && (!work.isEmpty() || sel("s_job", 2) == 0 && !drawers.storage(0).isEmpty()) && pot < 0.05, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "PAINT BOOTH " + at() + ": NO PAINT IN THE POT - MIX");
        display();
    }

    void display() {
        boolean on = powered();
        put("pwr", on); put("sup", live()); put("run", on && running()); put("fan", on && air > 0); put("air", on && air >= 0.3); put("lowair", on && running() && air < 0.3);
        put("lel1", on && lel >= 10); put("lel2", on && lel >= 25); put("filtl", on && filter > 0.7); put("spray", on && spraying); put("potl", on && pot > 0.05); put("lowpaint", on && pot < 1);
        put("train", on && !trainInBay().isEmpty()); put("bake", on && trainPhase == 2); put("estop", ctl.get("m_estop") == 1); put("estat", on && ctl.get("k_estat") == 1);
        put("rob1", on && spraying); put("rob2", on && spraying && (trainPhase == 1 || sel("s_pass", 4) > 0));
        String[] tk = {"tc", "tm", "ty", "tk", "tw"};
        for (int j = 0; j < 5; j++) { text(tk[j], on ? String.format(Locale.ROOT, "%4.1fL", tanks[j]) : ""); put("l" + tk[j].charAt(1), on && tanks[j] < 2); }
        put("g_air", on ? (int) Math.round(air * 100) : 0);
        put("g_lel", on ? (int) Math.round(lel) : 0);
        put("g_dft", on ? (int) Math.round(lastDft) : 0);
        put("g_pot", on ? (int) Math.round(pot * 10) : 0);
        put("g_temp", on ? (int) Math.round(boothT) : 0);
        text("col", on ? Paint.hex(Paint.mix(recipe())) : "");
        text("potc", on ? (pot > 0.05 ? Paint.hex(potRgb) : "EMPTY") : "");
        text("pot", on ? String.format(Locale.ROOT, "%.1f L", pot) : "");
        text("dft", on ? String.format(Locale.ROOT, "%.0f UM %s", lastDft, lastDft == 0 ? "" : Paint.QUAL[Paint.quality(lastDft)]) : "");
        text("job", on ? trainPhase == 1 ? "CAR " + (carIdx + 1) + "/" + cars.size() : trainPhase == 2 ? "BAKE " + Math.round(boothT) + " C" : !work.isEmpty() ? "PASS " + (workT / PASS_TICKS + 1) + "/" + (workNeed / PASS_TICKS) : JOB[sel("s_job", 2)] : "");
        text("line", on ? ctl.get("m_estop") == 1 ? "E-STOP" : !running() ? "BOOTH OFF" : lel >= 25 ? "LEL INTERLOCK" : air < 0.3 ? "LOW AIRFLOW" : spraying ? "SPRAYING" : pot < 0.05 ? "MIX PAINT" : "READY" : "");
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "mix": return mix(p);
            case "flush": { double was = pot; pot = 0; event("POT FLUSHED (" + f1(was) + " L " + Paint.hex(potRgb) + ") by " + who(p)); sync(); return "§7Pot flushed to the solvent recovery drum"; }
            case "start": return sel("s_job", 2) == 1 ? startTrain(p) : running() ? "§aParts in the IN hatch are painted as they arrive" : "§eBooth key OFF / no supply";
            case "stop": { if (trainPhase != 0) abortTrain("stopped by " + who(p)); return "§7Stopped"; }
            case "filter": {
                IInventory f = drawers.storage(3);
                int paper = 0;
                for (int i = 0; i < f.getSizeInventory(); i++) if (f.getStackInSlot(i).getItem() == Items.PAPER) paper += f.getStackInSlot(i).getCount();
                if (paper < 4) return "§cA filter change needs 4 paper in the filter cupboard";
                int need = 4;
                for (int i = 0; i < f.getSizeInventory() && need > 0; i++) if (f.getStackInSlot(i).getItem() == Items.PAPER) need -= f.decrStackSize(i, need).getCount();
                event("FILTER WALL CHANGED at " + Math.round(filter * 100) + " % by " + who(p));
                filter = 0;
                return "§aNew filter wall fitted";
            }
            case "rail": { BlockPos r = railPos(); return r == null ? "§7Paint bay rail not linked - pick it with the Signal Wrench and click here" : "§bPaint bay at " + r.getX() + " " + r.getY() + " " + r.getZ() + " · " + trainInBay().size() + " vehicles there"; }
            case "reset": lel = Math.min(lel, 20); return "§aReset";
            case "ack": return "§7" + gearState();
            default: return null;
        }
    }

    @Override
    public String screenAction(EntityPlayer p, int page, String a) {
        if (Arrays.asList("mix", "flush", "start", "stop", "filter").contains(a)) return controlPress(a, p);
        return super.screenAction(p, page, a);
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Paint Booth " + at(), !powered() ? "§cNO 12 V" : spraying ? "§aSPRAYING" : running() ? "§eREADY" : "§7OFF", page, "BOOTH", "KITCHEN", "TRAIN", "LOG");
        switch (page) {
            case 1 -> {
                int[] r = recipe();
                s.line(String.format(Locale.ROOT, "§fRecipe C%d M%d Y%d K%d W%d = §e%s§f · pot %.1f L of %s", r[0], r[1], r[2], r[3], r[4], Paint.hex(Paint.mix(r)), pot, pot > 0.05 ? Paint.hex(potRgb) : "nothing"));
                int[] col = {0x10A0C0, 0xC020A0, 0xE0C020, 0x303030, 0xE8E8E8};
                for (int j = 0; j < 5; j++) s.bar(Paint.PIG[j], tanks[j], TANK, col[j], String.format(Locale.ROOT, "%.1f L", tanks[j]));
                s.line("§7Feed dyes into the paint kitchen drawer: cyan, magenta, yellow, black (ink), white (bone meal) - red, blue, green... split.");
                s.button("mix", "MIX 5 L", Scr.GREEN).button("flush", "FLUSH POT", Scr.GREY);
            }
            case 2 -> {
                BlockPos rp = railPos();
                List<EntityCoupleableRollingStock> t = trainInBay();
                s.line("§fPaint bay rail: " + (rp == null ? "§cnot linked" : rp.getX() + " " + rp.getY() + " " + rp.getZ()) + " §f· " + t.size() + " vehicles there · livery: " + COL[sel("s_col", 3)] + (sel("s_col", 3) == 0 ? " " + Paint.hex(potRgb) : ""));
                for (EntityCoupleableRollingStock c : t) {
                    SimData.Car sc = SimData.get(world).peek(c.getUUID());
                    s.line("§7  " + com.dogpound.railmap.track.Rails.name(c) + " - " + (sc == null || sc.livery == 0 ? "builder's paint" : sc.livery == 1 ? "company livery" : "paint-shop " + Paint.hex(sc.liveryRgb)));
                }
                if (trainPhase == 1) s.bar("SPRAYING", carIdx * CAR_TICKS + trainT, Math.max(1, cars.size() * CAR_TICKS), 0x40A0E0, "car " + (carIdx + 1) + " / " + cars.size());
                if (trainPhase == 2) s.bar("BAKE", trainT, BAKE_TICKS, 0xE06020, String.format(Locale.ROOT, "%.0f C", boothT));
                s.line(String.format(Locale.ROOT, "§7%.1f L of paint per car · %d trains repainted here", Log8Config.litresPerCar, trainsDone));
                s.button("start", "PAINT TRAIN", Scr.GREEN).button("stop", "STOP", Scr.RED);
            }
            case 3 -> logPage(s);
            default -> {
                s.line(String.format(Locale.ROOT, "§fJob %s · %s · %d parts painted · last coat %.0f um %s", JOB[sel("s_job", 2)], mains.status(), parts, lastDft, lastDft == 0 ? "" : Paint.QUAL[Paint.quality(lastDft)]));
                s.bar("DOWNDRAFT", air, 0.6, air >= 0.3 ? 0x30C060 : 0xC02020, String.format(Locale.ROOT, "%.2f m/s (min 0.30)", air));
                s.bar("SOLVENT", lel, 100, lel >= 25 ? 0xC02020 : lel >= 10 ? 0xC08010 : 0x30C060, String.format(Locale.ROOT, "%.0f %% LEL", lel));
                s.bar("FILTER", filter, 1, filter > 0.7 ? 0xC08010 : 0x6080A0, Math.round(filter * 100) + " % loaded");
                s.bar("POT", pot, POT, potRgb, String.format(Locale.ROOT, "%.1f L %s", pot, Paint.hex(potRgb)));
                if (!work.isEmpty()) s.bar("PART", workT, Math.max(1, workNeed), 0x4080C0, work.getCount() + "x " + work.getDisplayName());
                s.line(String.format(Locale.ROOT, "§7Passes %d x %d um flow · electrostatic %s (transfer %.0f %%) · booth %.0f C", sel("s_pass", 4) + 1, FLOW_UM[sel("s_flow", 3)], ctl.get("k_estat") == 1 ? "ON" : "OFF", te() * 100, boothT));
                s.button("filter", "CHANGE FILTER", Scr.AMBER).button("mix", "MIX", Scr.GREEN);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) {
        drawers.write(t);
        for (int j = 0; j < 5; j++) t.setDouble("tank" + j, tanks[j]);
        t.setDouble("pot", pot); t.setInteger("potRgb", potRgb); t.setIntArray("potParts", potParts);
        t.setDouble("filter", filter); t.setDouble("lel", lel); t.setDouble("boothT", boothT); t.setDouble("dft", lastDft);
        if (!work.isEmpty()) t.setTag("work", work.writeToNBT(new NBTTagCompound()));
        t.setInteger("workT", workT); t.setInteger("workN", workNeed); t.setBoolean("spray", spraying);
        t.setLong("rail", rail); t.setInteger("parts", parts); t.setInteger("trains", trainsDone);
        t.setInteger("tph", trainPhase); t.setInteger("tt", trainT); t.setInteger("ci", carIdx);
        NBTTagList l = new NBTTagList();
        for (UUID u : cars) l.appendTag(new NBTTagString(u.toString()));
        t.setTag("cars", l);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        drawers.read(t);
        for (int j = 0; j < 5; j++) tanks[j] = t.getDouble("tank" + j);
        pot = t.getDouble("pot"); potRgb = t.hasKey("potRgb") ? t.getInteger("potRgb") : 0xF4F4F0;
        int[] pp = t.getIntArray("potParts"); potParts = pp.length == 5 ? pp : new int[5];
        filter = t.getDouble("filter"); lel = t.getDouble("lel"); boothT = t.hasKey("boothT") ? t.getDouble("boothT") : 20; lastDft = t.getDouble("dft");
        work = t.hasKey("work") ? new ItemStack(t.getCompoundTag("work")) : ItemStack.EMPTY;
        workT = t.getInteger("workT"); workNeed = t.getInteger("workN"); spraying = t.getBoolean("spray");
        rail = t.hasKey("rail") ? t.getLong("rail") : Long.MIN_VALUE; parts = t.getInteger("parts"); trainsDone = t.getInteger("trains");
        trainPhase = t.getInteger("tph"); trainT = t.getInteger("tt"); carIdx = t.getInteger("ci");
        cars.clear();
        NBTTagList l = t.getTagList("cars", 8);
        for (int i = 0; i < l.tagCount(); i++) try { cars.add(UUID.fromString(l.getStringTagAt(i))); } catch (IllegalArgumentException ignored) { }
    }
}
