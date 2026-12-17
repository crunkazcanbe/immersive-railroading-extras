package com.dogpound.railmap.shop7;

import cam72cam.immersiverailroading.entity.EntityRollingStock;
import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.depot.Condition;
import com.dogpound.railmap.depot.DepotClock;
import com.dogpound.railmap.depot.Fleet;
import com.dogpound.railmap.depot.FleetData;
import com.dogpound.railmap.depot.Jobs;
import com.dogpound.railmap.depot.TileDepotOffice;
import com.dogpound.railmap.ops6.Alarms6;
import com.dogpound.railmap.sound.PackSounds;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Bearing Vibration Analyzer (batch 7 F #75): a handheld data collector with a magnetic accelerometer on a coiled
 * lead. Right-click near a vehicle (6 blocks): it clamps the sensor on axlebox 1 and shows the spectrum - velocity
 * (mm/s RMS, 0 to 4.5 x BPFI), the envelope (gE) and the trend of the saved readings. BOX < > walks the axleboxes,
 * SAVE stores the reading on the vehicle's route (an ISO zone C / D reading raises an alarm), RAISE JOB puts a bearing
 * repair card at the nearest depot office. The shaft has to turn: a moving train, or the wheelsets spun on the Bogie
 * Alignment Rig. Battery: a few % per reading, recharged in the Train Wiring Test Rack's charger bay.
 */
public class ItemVibAnalyzer extends Item {
    /** player -> {vehicle, reading} last shown (SAVE stores that one) */
    private static final Map<UUID, Object[]> LAST = new HashMap<>();

    public ItemVibAnalyzer() {
        setRegistryName(RailMap.MODID, "vibration_analyzer");
        setTranslationKey(RailMap.MODID + ".vibration_analyzer");
        setMaxStackSize(1);
        setCreativeTab(RailMapTab.INSTANCE);
    }

    public static float battery(ItemStack s) { return s.hasTagCompound() && s.getTagCompound().hasKey("batt") ? s.getTagCompound().getFloat("batt") : 100f; }
    public static void setBattery(ItemStack s, float v) {
        if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound());
        s.getTagCompound().setFloat("batt", Math.max(0, Math.min(100, v)));
    }

    @Override public boolean showDurabilityBar(ItemStack s) { return battery(s) < 100; }
    @Override public double getDurabilityForDisplay(ItemStack s) { return 1 - battery(s) / 100.0; }
    @Override public int getRGBDurabilityForDisplay(ItemStack s) { return battery(s) < 15 ? 0xD03020 : 0x30C060; }

    @Override
    public void addInformation(ItemStack s, World w, List<String> tip, ITooltipFlag f) {
        tip.add("§7Accelerometer + data collector: bearing defect frequencies, envelope gE, ISO 10816 zones");
        tip.add("§7Right-click near a vehicle; the wheels must turn (moving, or ROTATE on an alignment rig)");
        tip.add(String.format(Locale.ROOT, "§%sBattery %.0f %%", battery(s) < 15 ? "c" : "a", battery(s)) + " §8- charge it in a Wiring Test Rack's charger bay");
    }

    @Override
    public ActionResult<ItemStack> onItemRightClick(World w, EntityPlayer p, EnumHand hand) {
        ItemStack st = p.getHeldItem(hand);
        if (w.isRemote) return new ActionResult<>(EnumActionResult.SUCCESS, st);
        EntityRollingStock s = com.dogpound.railmap.asset.Ndt.nearVehicle(w, p, 6);
        if (s == null) { p.sendStatusMessage(new TextComponentString("§7No vehicle within 6 blocks - stand next to an axlebox"), true); return new ActionResult<>(EnumActionResult.SUCCESS, st); }
        NBTTagCompound q = new NBTTagCompound();
        q.setString("op", "measure"); q.setString("unit", s.getUUID().toString()); q.setInteger("box", 0); q.setBoolean("open", true);
        request((EntityPlayerMP) p, q);
        return new ActionResult<>(EnumActionResult.SUCCESS, st);
    }

    static ItemStack held(EntityPlayer p) {
        for (EnumHand h : EnumHand.values()) if (p.getHeldItem(h).getItem() instanceof ItemVibAnalyzer) return p.getHeldItem(h);
        return ItemStack.EMPTY;
    }

    static EntityRollingStock find(World w, EntityPlayer p, UUID u) {
        try {
            for (EntityRollingStock s : cam72cam.mod.world.World.get(w).getEntities(EntityRollingStock.class))
                if (s.getUUID().equals(u) && !s.isDead() && p.getDistanceSq(s.getPosition().x, s.getPosition().y, s.getPosition().z) < 10 * 10) return s;
        } catch (LinkageError | RuntimeException ignored) { }
        return null;
    }

    /** server: a request from the analyzer screen (or the first right-click) */
    static void request(EntityPlayerMP p, NBTTagCompound q) {
        ItemStack st = held(p);
        if (st.isEmpty()) return;
        World w = p.world;
        UUID u;
        try { u = UUID.fromString(q.getString("unit")); } catch (IllegalArgumentException e) { return; }
        EntityRollingStock s = find(w, p, u);
        String op = q.getString("op"), msg = "";
        NBTTagCompound res;
        Object[] last = LAST.get(p.getUniqueID());
        if (s == null) { p.sendStatusMessage(new TextComponentString("§cThe vehicle is out of the sensor lead's reach"), true); return; }
        String name = Alignment.name(w, s);
        switch (op) {
            case "save" -> {
                if (last == null || !u.equals(last[0])) { msg = "§7Nothing measured to save"; res = null; }
                else {
                    res = (NBTTagCompound) last[1];
                    if (res.getBoolean("still")) msg = "§7No reading - the shaft wasn't turning";
                    else {
                        Shop7Data.Vib v = new Shop7Data.Vib();
                        v.tick = w.getTotalWorldTime(); v.box = res.getInteger("box"); v.rms = (float) res.getDouble("rms"); v.ge = (float) res.getDouble("ge"); v.kmh = (float) res.getDouble("kmh");
                        Shop7Data.get(w).addVib(u, v);
                        int z = res.getInteger("zone");
                        String line = String.format(Locale.ROOT, "%s axlebox %d: %.2f mm/s zone %s, %.2f gE", name, v.box + 1, v.rms, Vibration.ZONE[z], v.ge);
                        FleetData.get(w).unit(u).note(w, "vibration " + line.substring(name.length() + 1));
                        Recorder.event(w, "Vibration survey: " + line);
                        if (z >= 2) Alarms6.trip(w, "vib:" + u + ":" + v.box, AlarmManager.Cat.MACHINE, z == 3 ? AlarmManager.Sev.MAJOR : AlarmManager.Sev.MINOR,
                                "BEARING VIBRATION ZONE " + Vibration.ZONE[z] + ": " + line + " - " + res.getString("diag").split(";")[0], p.getPosition());
                        msg = "§aSaved to the route: " + line;
                    }
                }
            }
            case "job" -> {
                res = last != null && u.equals(last[0]) ? (NBTTagCompound) last[1] : null;
                if (res == null || res.getBoolean("still")) msg = "§7Measure first";
                else if (res.getInteger("zone") < 2 && !res.getString("diag").contains("DEFECT")) msg = "§7Zone " + Vibration.ZONE[res.getInteger("zone")] + " and no defect pattern - no job needed, keep trending";
                else {
                    TileDepotOffice o = Fleet.nearestOffice(w, p.getPosition(), false);
                    FleetData.Job j = Jobs.raise(w, u, name, Jobs.REPAIR, Condition.BR, o == null ? 0 : o.getPos().toLong(),
                            String.format(Locale.ROOT, "vibration %.1f mm/s zone %s axlebox %d", res.getDouble("rms"), Vibration.ZONE[res.getInteger("zone")], res.getInteger("box") + 1));
                    msg = "§aJob card #" + j.id + " " + j.task + " for " + name + (o == null ? " (no depot office found - it waits unassigned)" : "");
                }
            }
            default -> {                                                        // measure (also "box" moves)
                float b = battery(st);
                float cost = Shop7Config.vibBatteryPerTest;
                if (b < cost) { p.sendStatusMessage(new TextComponentString("§cBattery flat - charge it in a Train Wiring Test Rack's charger bay"), true); return; }
                if (!p.isCreative()) setBattery(st, b - cost);
                res = Vibration.measure(w, s, q.getInteger("box"), w.rand);
                LAST.put(p.getUniqueID(), new Object[]{u, res});
                PackSounds.play(w, p.getPosition(), "ui.beep_ok", 0.3f, 1.6f);
            }
        }
        if (res == null) res = new NBTTagCompound();
        res = res.copy();
        res.setString("op", q.getBoolean("open") ? "vibopen" : "vibres");
        res.setString("unit", u.toString());
        res.setString("name", name);
        res.setFloat("batt", battery(st));
        res.setString("msg", msg);
        res.setString("stamp", DepotClock.stamp(w));
        NBTTagList hist = new NBTTagList();
        LinkedList<Shop7Data.Vib> l = Shop7Data.get(w).vib.get(u);
        if (l != null) for (Shop7Data.Vib v : l)
            hist.appendTag(new NBTTagString(String.format(Locale.ROOT, "%d|%d|%.2f|%.2f|%.0f", DepotClock.day(w) - (int) ((w.getTotalWorldTime() - v.tick) / 24000), v.box + 1, v.rms, v.ge, v.kmh)));
        res.setTag("hist", hist);
        PacketShop7.NET.sendTo(new PacketShop7(res), p);
    }
}
