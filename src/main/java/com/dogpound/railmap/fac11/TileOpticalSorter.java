package com.dogpound.railmap.fac11;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.block.IFurniture;
import com.dogpound.railmap.block.TileFurniture;
import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.factory.conveyor.TileConveyor;
import com.dogpound.railmap.qm8.Cert;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.block.Block;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.InvWrapper;
import net.minecraftforge.oredict.OreDictionary;

import java.util.*;

/**
 * Optical Sorter (her ChatGPT factory list #8, 12-11): a camera hood with a line-scan camera, a light bar and an
 * air-jet manifold over a factory conveyor. Every part crossing the scan line is looked at and blown off into a lane:
 * <ul>
 *   <li>LANE A (left of the belt) and LANE B (right) - each with a rule: ITEM (same item as a sample in its drawer),
 *   ORE (shares an ore-dictionary name with a sample: any copper ingot, any log), COLOUR (the same colour as a sample -
 *   wool, dyes, concrete, blocks by their map colour), QC PASS (mill certificate passed) or QC FAIL (rejected lot);</li>
 *   <li>LANE C (reject bin in the hood) - rule QC FAIL, UNCERTIFIED or OFF;</li>
 *   <li>anything else rides on down the belt.</li>
 * </ul>
 * A lane needs an inventory beside the belt (a chest, a hatch, another conveyor). Full lane: the part rides on and a LANE
 * FULL alarm stands. The light bar has to be on (no light = no image: nothing is sorted). The air jets need the 12 V
 * solenoid valves: no 12 V = belt only. Counters per lane, throughput per minute. 12 V + 120 / 240 V AC.
 */
public class TileOpticalSorter extends DcsTile implements IFurniture {
    static final String[] RULE = {"OFF", "ITEM", "ORE", "COLOUR", "QC PASS", "QC FAIL"}, RULE_C = {"OFF", "QC FAIL", "UNCERT"};
    static final String[] STORES = {"Lane A samples", "Lane B samples", "Reject bin (lane C)"};
    final InventoryBasic[] inv = {new InventoryBasic(STORES[0], true, 9), new InventoryBasic(STORES[1], true, 9), new InventoryBasic(STORES[2], true, 27)};
    final int[] count = new int[4];
    final int[] flash = new int[3];
    final Deque<Long> recent = new ArrayDeque<>();
    final Set<TileConveyor.Load> seenLoads = Collections.newSetFromMap(new WeakHashMap<>());
    String last = "", lastLane = "";
    int lastRgb;
    boolean fullA, fullB, fullC;
    /** air-jet shots since the solenoid valves were last changed (they wear out: Relay Contactor part) */
    int shots;
    public static int VALVE_LIFE = 3000;

    public TileOpticalSorter() { for (InventoryBasic i : inv) i.addInventoryChangeListener(x -> markDirty()); }

    @Override public IInventory storage(int k) { return k >= 0 && k < 3 ? inv[k] : null; }
    @Override public String storeName(int k) { return STORES[k]; }
    @Override public int storeSize(int k) { return k == 2 ? 27 : 9; }
    @Override public void dropAll() { for (InventoryBasic i : inv) InventoryHelper.dropInventoryItems(world, pos, i); }

    @Override public String wiredName() { return "Optical sorter " + tag(); }
    @Override protected double watts() { return 80 + (ctl.get("k_run") == 1 ? 120 : 0); }
    boolean running() { return ctl.get("k_run") == 1; }
    boolean light() { return ctl.get("s_light") == 1; }
    int rule(int lane) { return lane == 2 ? Math.floorMod(ctl.get("s_rc"), RULE_C.length) : Math.floorMod(ctl.get(lane == 0 ? "s_ra" : "s_rb"), RULE.length); }

    TileConveyor conveyor() {
        EnumFacing f = controlFacing();
        for (EnumFacing d : new EnumFacing[]{EnumFacing.DOWN, f, f.getOpposite(), f.rotateY(), f.rotateYCCW()})
            if (world.getTileEntity(pos.offset(d)) instanceof TileConveyor c) return c;
        return null;
    }

    /** the inventory beside the belt for lane 0 (left) / 1 (right) */
    IItemHandler lane(TileConveyor c, int k) {
        EnumFacing r = controlFacing().rotateYCCW();
        BlockPos at = c.getPos().offset(k == 0 ? r.getOpposite() : r);
        TileEntity t = world.getTileEntity(at);
        if (t == null || t == c) return null;
        if (t.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null)) return t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        return t instanceof IInventory ii ? new InvWrapper(ii) : null;
    }

    /** the camera's colour reading of a part (RGB) */
    static int colour(ItemStack s) {
        if (s.getItem() instanceof ItemBlock ib) {
            Block b = ib.getBlock();
            try {
                @SuppressWarnings("deprecation") IBlockState st = b.getStateFromMeta(s.getMetadata());
                @SuppressWarnings("deprecation") MapColor mc = st.getMaterial().getMaterialMapColor();
                MapColor m2 = b.getMapColor(st, null, BlockPos.ORIGIN);
                return (m2 != null ? m2 : mc).colorValue;
            } catch (RuntimeException e) { return 0x808080; }
        }
        for (EnumDyeColor d : EnumDyeColor.values()) for (int id : OreDictionary.getOreIDs(s)) if (OreDictionary.getOreName(id).equalsIgnoreCase("dye" + d.getDyeColorName().replace("_", ""))) return d.getColorValue();
        return Math.abs(s.getItem().getRegistryName() == null ? 0 : s.getItem().getRegistryName().hashCode()) & 0xffffff;
    }

    static boolean near(int a, int b) {
        int dr = (a >> 16 & 255) - (b >> 16 & 255), dg = (a >> 8 & 255) - (b >> 8 & 255), db = (a & 255) - (b & 255);
        return dr * dr + dg * dg + db * db < 40 * 40;
    }

    boolean matches(int lane, ItemStack s) {
        int r = rule(lane);
        if (lane == 2) return r == 1 ? Cert.rejected(s) : r == 2 && !Cert.certified(s);
        switch (r) {
            case 4: return Cert.certified(s);
            case 5: return Cert.rejected(s);
            case 0: return false;
            default: break;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack q = inv[lane].getStackInSlot(i);
            if (q.isEmpty()) continue;
            if (r == 1 && q.getItem() == s.getItem() && (!q.getHasSubtypes() || q.getMetadata() == s.getMetadata())) return true;
            if (r == 2) { for (int a : OreDictionary.getOreIDs(q)) for (int b : OreDictionary.getOreIDs(s)) if (a == b) return true; }
            if (r == 3 && near(colour(q), colour(s))) return true;
        }
        return false;
    }

    @Override
    protected void fast() {
        for (int i = 0; i < 3; i++) if (flash[i] > 0) flash[i]--;
        if (!live() || !running() || term.fail != null) return;
        TileConveyor c = conveyor();
        if (c == null) return;
        boolean changed = false;
        for (Iterator<TileConveyor.Load> it = c.loads.iterator(); it.hasNext(); ) {
            TileConveyor.Load l = it.next();
            if (!(l.prev < 0.5f && l.pos >= 0.5f) || seenLoads.contains(l)) continue;
            seenLoads.add(l);
            last = l.stack.getDisplayName();
            lastRgb = colour(l.stack);
            recent.addLast(world.getTotalWorldTime());
            if (!light()) { lastLane = "NO IMAGE"; count[3]++; continue; }
            int lane = -1;
            for (int k : new int[]{2, 0, 1}) if (matches(k, l.stack)) { lane = k; break; }
            if (lane < 0) { lastLane = "PASS"; count[3]++; continue; }
            ItemStack left;
            if (lane == 2) left = ItemHandlerHelper.insertItemStacked(new InvWrapper(inv[2]), l.stack.copy(), false);
            else { IItemHandler h = lane(c, lane); left = h == null ? l.stack : ItemHandlerHelper.insertItemStacked(h, l.stack.copy(), false); }
            if (!left.isEmpty()) {
                if (lane == 0) fullA = true; else if (lane == 1) fullB = true; else fullC = true;
                lastLane = "LANE " + "ABC".charAt(lane) + " FULL"; count[3]++; continue;
            }
            it.remove(); changed = true;
            count[lane]++; flash[lane] = 8; lastLane = "LANE " + "ABC".charAt(lane);
            if (++shots >= VALVE_LIFE) term.fail(world, pos, com.dogpound.railmap.wire.Terminal.Fail.CONTACTOR, "air-jet solenoid valves worn out after " + shots + " shots", wiredName());
            PackSounds.play(world, pos, "machine.air_tool", 0.4f, 1.6f);
            if (world instanceof WorldServer ws) {
                EnumFacing r = controlFacing().rotateYCCW();
                double sx = lane == 0 ? -0.5 : lane == 1 ? 0.5 : 0;
                ws.spawnParticle(EnumParticleTypes.CLOUD, c.getPos().getX() + 0.5 + r.getXOffset() * sx, c.getPos().getY() + 0.6, c.getPos().getZ() + 0.5 + r.getZOffset() * sx, 4, 0.1, 0.05, 0.1, 0.02);
            }
        }
        long now = world.getTotalWorldTime();
        while (!recent.isEmpty() && now - recent.peekFirst() > 1200) recent.removeFirst();
        if (changed) { c.markDirty(); IBlockState s = world.getBlockState(c.getPos()); world.notifyBlockUpdate(c.getPos(), s, s, 2); }
    }

    @Override
    protected void second() {
        boolean on = live();
        TileConveyor c = conveyor();
        if (c != null) { if (lane(c, 0) != null && rule(0) != 0 && age % 200 < 20) fullA = false; if (lane(c, 1) != null && rule(1) != 0 && age % 200 < 20) fullB = false; }
        boolean binFull = true; for (int i = 0; i < 27; i++) if (inv[2].getStackInSlot(i).isEmpty()) binFull = false;
        fullC = binFull;
        alarm("full", on && running() && (fullA || fullB || fullC), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "OPTICAL SORTER " + tag() + " LANE FULL (" + (fullA ? "A " : "") + (fullB ? "B " : "") + (fullC ? "C" : "") + ") - parts ride on unsorted");
        alarm("img", on && running() && !light(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, "OPTICAL SORTER " + tag() + " NO IMAGE - light bar off");
        alarm("belt", on && running() && c == null, AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, "OPTICAL SORTER " + tag() + " has no conveyor under / beside it");
        put("run", on && running()); put("lightL", on && light()); put("beltL", on && c != null);
        put("aL", on && flash[0] > 0); put("bL", on && flash[1] > 0); put("cL", on && flash[2] > 0); put("fullL", on && (fullA || fullB || fullC));
        text("d_cnt", on ? "A" + count[0] + " B" + count[1] + " C" + count[2] : "");
        text("d_last", on ? (last.isEmpty() ? "--" : (last.length() > 10 ? last.substring(0, 10) : last).toUpperCase(Locale.ROOT)) : "");
        text("d_lane", on ? lastLane : "");
        text("d_rate", on ? recent.size() + "/MIN P" + count[3] : "");
    }

    @Override
    protected String mechanical(String id, EntityPlayer p) {
        int n = switch (id) { case "s_ra", "s_rb" -> RULE.length; case "s_rc" -> RULE_C.length; case "s_light" -> 2; default -> 0; };
        if (n == 0) return null;
        ctl.set(id, Math.floorMod(ctl.get(id) + (p != null && p.isSneaking() ? -1 : 1), n));
        String w = switch (id) { case "s_ra" -> "LANE A rule " + RULE[rule(0)]; case "s_rb" -> "LANE B rule " + RULE[rule(1)]; case "s_rc" -> "LANE C rule " + RULE_C[rule(2)]; default -> "LIGHT BAR " + (light() ? "ON" : "OFF"); };
        note(w);
        return "§e" + w;
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        int z = switch (id) { case "za" -> 0; case "zb" -> 1; case "zc" -> 2; default -> -1; };
        if (z >= 0) { if (p == null) return "§7Opened by hand"; p.openGui(RailMap.instance, RailMap.GUI_OFFICE_STORE + z, world, pos.getX(), pos.getY(), pos.getZ()); return ""; }
        return super.controlPress(id, p);
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (id.equals("clr")) { Arrays.fill(count, 0); recent.clear(); return "§7Counters cleared"; }
        return null;
    }

    @Override
    public void gearInfo(Map<String, Object> m) { m.put("laneA", count[0]); m.put("laneB", count[1]); m.put("laneC", count[2]); m.put("passed", count[3]); m.put("perMin", recent.size()); m.put("running", running() && live() ? 1 : 0); }

    @Override
    public String gearState() { return !powered() ? "dark - no 12 V" : !live() ? "no supply: " + mains.what : (running() ? "SORTING" : "stopped") + " · A " + count[0] + " B " + count[1] + " C " + count[2] + " pass " + count[3] + " · " + (conveyor() == null ? "NO CONVEYOR" : recent.size() + "/min"); }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Optical Sorter " + tag(), Recorder.clock(world, world.getTotalWorldTime()), page, "SORTING");
        s.line("§7Last part: §f" + (last.isEmpty() ? "--" : last) + String.format(Locale.ROOT, " §7colour #%06X -> §b%s", lastRgb, lastLane));
        s.bar("LANE A", count[0], Math.max(10, count[0] + count[1] + count[2] + count[3]), Pg.GREEN, RULE[rule(0)] + ": " + count[0] + " parts" + (fullA ? " - FULL" : ""));
        s.bar("LANE B", count[1], Math.max(10, count[0] + count[1] + count[2] + count[3]), Pg.BLUE, RULE[rule(1)] + ": " + count[1] + " parts" + (fullB ? " - FULL" : ""));
        s.bar("LANE C", count[2], Math.max(10, count[0] + count[1] + count[2] + count[3]), Pg.RED, RULE_C[rule(2)] + ": " + count[2] + " parts" + (fullC ? " - BIN FULL" : ""));
        s.bar("PASSED ON", count[3], Math.max(10, count[0] + count[1] + count[2] + count[3]), Pg.GREY, count[3] + " parts");
        s.line("§7Throughput §f" + recent.size() + " parts/min§7 · light " + (light() ? "§aON" : "§cOFF") + "§7 · samples go in the lane drawers");
        s.line(String.format(Locale.ROOT, "§7Air-jet valves §f%d / %d§7 shots%s", shots, VALVE_LIFE, term.fail != null ? " §c- " + term.failText() : ""));
        s.button("clr", "CLEAR COUNTS", Pg.GREY);
        return s.build();
    }

    /** a part pushed straight in (hopper, belt tunnel, a belt ending at it): sorted at once - lanes A / B out of the
     *  left / right faces, C into the bin, the rest out of the front */
    ItemStack sortIn(ItemStack s, boolean sim) {
        if (!live() || !running() || term.fail != null || !light()) return s;
        EnumFacing f = controlFacing(), r = f.rotateYCCW();
        int lane = -1;
        for (int k : new int[]{2, 0, 1}) if (matches(k, s)) { lane = k; break; }
        if (lane == 2) { ItemStack left = ItemHandlerHelper.insertItemStacked(new InvWrapper(inv[2]), s, sim); if (!sim && left.getCount() < s.getCount()) { count[2]++; flash[2] = 8; } return left; }
        EnumFacing out = lane == 0 ? r.getOpposite() : lane == 1 ? r : f;
        TileEntity t = world.getTileEntity(pos.offset(out));
        IItemHandler h = t == null ? null : t.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, out.getOpposite()) ? t.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, out.getOpposite()) : t instanceof IInventory ii ? new InvWrapper(ii) : null;
        if (h == null) return s;
        ItemStack left = ItemHandlerHelper.insertItemStacked(h, s, sim);
        if (!sim && left.getCount() < s.getCount()) { if (lane >= 0) { count[lane]++; flash[lane] = 8; if (++shots >= VALVE_LIFE) term.fail(world, pos, com.dogpound.railmap.wire.Terminal.Fail.CONTACTOR, "air-jet solenoid valves worn out after " + shots + " shots", wiredName()); } else count[3]++; recent.addLast(world.getTotalWorldTime()); last = s.getDisplayName(); lastRgb = colour(s); lastLane = lane < 0 ? "PASS" : "LANE " + "ABC".charAt(lane); }
        return left;
    }

    private final IItemHandler input = new IItemHandler() {
        @Override public int getSlots() { return 1; }
        @Override public ItemStack getStackInSlot(int i) { return ItemStack.EMPTY; }
        @Override public ItemStack insertItem(int i, ItemStack st, boolean sim) { return st.isEmpty() ? st : sortIn(st, sim); }
        @Override public ItemStack extractItem(int i, int n, boolean sim) { return ItemStack.EMPTY; }
        @Override public int getSlotLimit(int i) { return 64; }
    };

    @Override public boolean hasCapability(net.minecraftforge.common.capabilities.Capability<?> c, EnumFacing f) { return c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || super.hasCapability(c, f); }
    @SuppressWarnings("unchecked")
    @Override public <T> T getCapability(net.minecraftforge.common.capabilities.Capability<T> c, EnumFacing f) {
        if (c == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return (T) (f == EnumFacing.DOWN ? new InvWrapper(inv[2]) : input);
        return super.getCapability(c, f);
    }

    @Override
    protected void store(NBTTagCompound t) { for (int i = 0; i < 3; i++) t.setTag("inv" + i, TileFurniture.save(inv[i])); t.setIntArray("cnt", count); t.setInteger("shots", shots); }

    @Override
    protected void restore(NBTTagCompound t) { for (int i = 0; i < 3; i++) TileFurniture.load(inv[i], t.getCompoundTag("inv" + i)); int[] c = t.getIntArray("cnt"); System.arraycopy(c, 0, count, 0, Math.min(c.length, 4)); shots = t.getInteger("shots"); }
}
