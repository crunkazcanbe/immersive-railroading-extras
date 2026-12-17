package com.dogpound.railmap.wire;

import com.dogpound.railmap.RailMapConfig;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * The 12 V control terminal every piece of railway gear carries (requested feature). Lay the 12 V DC power pair beside
 * it and it powers up; land a signal colour on it (right-click with Instrument Wire) and the Control Center console,
 * gauges, Control Buttons and the Data Link on that colour see it and work its controls. With no 12 V it fails safe
 * (signals dark = stop, crossings down, track circuits occupied, screens dark); the wrong voltage burns its electronics
 * out until a screwdriver puts a new board in. Gear placed before this existed keeps working unpowered ("legacy") until
 * the first time it gets 12 V, so nothing in an old world goes dark by itself.
 */
public final class Terminal {
    public int ctl = -1;
    public boolean burnt;
    public boolean legacy;
    /** 0 dead, 1 12 V DC ok */
    public int supply;
    public String what = "no 12 V DC supply";
    private int age = -1;
    /**
     * Her rule 2026-11-25 ("machines look funny... the wire that goes into that flat looking panel"): a machine with a
     * live supply of its own makes its 12 V control power on the spot, from its own control transformer, exactly like
     * the real thing - so its desk, buttons and screens light up with nothing wired to them. The 12 V pair is still
     * what you lay when you want EXTERNAL buttons, screens, gauges or a console on it. Whoever knows the gear's supply
     * is live sets this each tick (infra.Supply through mains() below, depot.Mains, a factory plant's own store).
     */
    public boolean selfPowered;
    /** real 12 V DC reaches it by wire (not its own control transformer): what the control bus needs (option B, 12-05) */
    public transient boolean wired12;

    // ---- the gear's MAINS (her rule 2026-10-26: 12 V control AND a real grid supply at its proper voltage) ------------
    /** its supply breaker tripped on overload (Supply / Mains / GridFeed latch it here; the screwdriver resets it) */
    public boolean tripped;
    /** mains as the server judged it (synced): 0 none needed, 1 ok, 2 NO SUPPLY, 3 WRONG VOLTAGE, 4 TRIPPED */
    public byte mainsSt;
    public String mainsWhat = "";
    private transient com.dogpound.railmap.infra.Supply feed;
    private transient com.dogpound.railmap.infra.GearSupply.Spec spec;
    private transient boolean looked;
    private static final String[] CODES = {"", "", "NO SUPPLY", "WRONG VOLTAGE", "TRIPPED"};

    /** once a second: the mains this block is built for (infra.GearSupply) from the grid cable touching it */
    private void mains(World w, BlockPos p, String name) {
        if (!looked) {
            looked = true;
            net.minecraft.util.ResourceLocation rl = w.getBlockState(p).getBlock().getRegistryName();
            spec = rl == null ? null : com.dogpound.railmap.infra.GearSupply.of(rl.getPath());
            if (spec != null) { feed = spec.supply(); feed.term = this; }
        }
        if (feed == null) { mainsSt = 0; return; }
        if (!RailMapConfig.gearNeedsMains) { mainsSt = 1; mainsWhat = "mains not required (config)"; return; }
        feed.name = name;
        feed.burnt = burnt && feed.burnt;                                       // a screwdriver repair renews the mains side too
        feed.tick(w, p, spec.watts, () -> { fail(w, p, Fail.WINDING, "fed " + (feed.level == null ? "?" : feed.level.label), name); WireNet.burnOut(w, p, name, feed.level == null ? "?" : feed.level.label); },
                m -> { for (net.minecraft.entity.player.EntityPlayer pl : w.playerEntities) if (pl.getDistanceSq(p) < 24 * 24) pl.sendStatusMessage(new net.minecraft.util.text.TextComponentString(m), true); });
        selfPowered = feed.ok;                                                 // live supply = its control transformer runs
        String c = feed.code();
        mainsSt = (byte) (c == null ? 1 : c.equals("TRIPPED") ? 4 : c.equals("WRONG VOLTAGE") ? 3 : 2);
        mainsWhat = feed.what + (feed.ok ? "" : " (needs " + feed.built() + ")");
    }

    /** the screen line a powered controller shows while its mains is missing: NO SUPPLY / WRONG VOLTAGE / TRIPPED (null = none) */
    public String fault() {
        if (fail != null && !burnt) return failText();
        if (isolated || testCut || burnt || !(supply == 1 || backup > 0 || legacy || !RailMapConfig.gearNeedsPower)) return null;
        if (tripped) return "TRIPPED";
        return mainsSt >= 2 ? CODES[mainsSt] : null;
    }

    /** a screen showing the fault: the first of its text keys says why, the rest stay blank (null = show what it shows) */
    public String faultScreen(java.util.Map<String, String> texts, String key) {
        String f = fault();
        if (f == null) return null;
        String first = null;
        for (String k : texts.keySet()) if (first == null || k.compareTo(first) < 0) first = k;
        return key.equals(first) ? f : "";
    }

    /** the mains line for settings, chat and the console */
    public String mainsStatus() {
        if (tripped) return "§cTRIPPED§7 - " + mainsWhat + " - screwdriver to reset";
        return mainsSt == 0 ? "§7none (12 V gear)" : mainsSt == 1 ? "§a" + mainsWhat : "§c" + CODES[mainsSt] + "§7 - " + mainsWhat;
    }

    /** the screwdriver on gear that is not burnt out: reset its tripped supply breaker (null = nothing tripped) */
    public String resetTrip(String name) {
        if (!tripped) return null;
        tripped = false; age = 0;
        if (feed != null) feed.tripped = false;
        return "§aSupply breaker reset on the " + name + " - if the overload is still there it will trip again";
    }

    /** server tick: re-checks the 12 V supply once a second; returns true when powered() changed (sync the client) */
    public boolean tick(World w, BlockPos p, String name) {
        if (w.isRemote) return false;
        if (age < 0) age = (int) (p.toLong() & 15);                             // stagger the wire walks
        if (age++ % 20 != 0) return false;
        boolean was = lastPowered == null ? powered() : lastPowered;
        if (backup > 0) backup--;
        if (burnt) { supply = 0; what = "BURNT OUT - screwdriver to fix"; }
        else {
            WireNet.Supply s = WireNet.power(w, p);
            wired12 = s.state == 1;
            if (s.state == 2) { fail(w, p, Fail.PCB, "12 V side fed " + s.what, name); supply = 0; what = "BURNT OUT - fed " + s.what; WireNet.burnOut(w, p, name, s.what); }
            else {
                int had = supply;
                supply = s.state; what = s.what; if (supply == 1) legacy = false;
                if (had != 1 && supply == 1 && com.dogpound.railmap.api.QuestEvents.active())   // quest hook: this gear just got its 12 V
                    com.dogpound.railmap.api.QuestEvents.fire(w, null, p, "gear_powered", "block", String.valueOf(w.getBlockState(p).getBlock().getRegistryName()), "name", name);
            }
        }
        mains(w, p, name);
        com.dogpound.railmap.big.BigSpec big = com.dogpound.railmap.big.Big.specAt(w, p);
        boolean portOnly = big != null && big.ctlRequired() && WireNet.ctlPort(w, p) != null;                      // option A: the 12 V must come in at its Control Port (config bigNeeds12V)
        if (big != null && fail == null && (w.getTileEntity(p) instanceof com.dogpound.railmap.controls.IControlled ic ? com.dogpound.railmap.big.BigSpec.lit(ic, big.run)
                : w.getTileEntity(p) instanceof com.dogpound.railmap.factory.machine.TileMachine tm && tm.isRunning())) {
            runSecs++;                                                          // 12-11: operating hours + lubrication (condition monitor)
            if (runSecs % LUBE_SECS == 0 && lube > 0) lube--;
            wear += lube == 0 ? 4 : lube < 20 ? 2 : 1;                          // dry bearings wear out fast
            if (wear >= WEAR_LIFE)                                              // running hours: bearings and belts wear out
                fail(w, p, (p.hashCode() & 1) == 0 ? Fail.BEARING : Fail.BELT, "worn out after " + runSecs / 3600 + " h running" + (lube < 20 ? " with dry bearings" : " without a service"), name);
        }
        if (supply != 1 && !burnt && selfPowered && !portOnly) {                             // its own control transformer, off its supply
            supply = 1; legacy = false;
            what = "12 V from its own control transformer";
        }
        lastPowered = powered();
        return was != lastPowered;
    }

    // ---- breakdowns (requested feature): a real part burns up or wears out and has to be changed ------------------
    /**
     * What failed inside the machine: its fault code, the part, the replacement (ItemPart.Part) and the tool that takes
     * the burnt one out (true = Signal Wrench for mechanical parts, false = screwdriver for electrical ones). Only a
     * burnt control board (PCB) kills the 12 V side; anything else leaves the screens up showing the code.
     */
    public enum Fail {
        PCB("E10", "control board (PCB)", "CIRCUIT", false),
        CONTACTOR("E21", "motor contactor", "CONTACTOR", false),
        WINDING("E31", "motor winding", "WINDING", true),
        BEARING("E42", "main bearing", "BEARING", true),
        BELT("E44", "drive belt", "BELT", true),
        HEATER("E55", "heater element", "HEATING_COIL", false);
        public final String code, label, part;
        public final boolean wrench;
        Fail(String code, String label, String part, boolean wrench) { this.code = code; this.label = label; this.part = part; this.wrench = wrench; }
        public String tool() { return wrench ? "Signal Wrench" : "Screwdriver"; }
        public String partName() { return com.dogpound.railmap.item.ItemPart.Part.valueOf(part).label; }
    }
    /** the failed part (null = healthy), whether the burnt one is already out, why it went, when (world ticks) */
    public Fail fail;
    public boolean failOut;
    public String failWhy = "";
    public long failAt, builtAt;
    /** seconds run since the wearing parts were last changed (bearings / belts give up at WEAR_LIFE) */
    public int wear;
    public static int WEAR_LIFE = 6 * 3600;
    /** 12-11: total seconds run (operating hours) and the bearings' grease, % (an auto-lubricator tops it up) */
    public int runSecs, lube = 100;
    public static int LUBE_SECS = 180;

    /** a part fails: the machine stops (its breaker opens), alarms, sparks and smokes; a PCB also takes the 12 V side */
    public void fail(World w, BlockPos p, Fail f, String why, String name) {
        if (fail != null) return;
        com.dogpound.railmap.big.BigSpec sp = f == Fail.WINDING ? com.dogpound.railmap.big.Big.specAt(w, p) : null;
        if (sp != null && sp.heater) f = Fail.HEATER;                           // a furnace / oven / kiln: its heater element goes first
        fail = f; failOut = false; failWhy = why; failAt = w.getTotalWorldTime();
        if (f == Fail.PCB) burnt = true;
        String msg = name + " " + f.code + " " + f.label.toUpperCase(java.util.Locale.ROOT) + " FAILED: " + why;
        com.dogpound.railmap.infra.Faults.trip(w, p, name, f.code + " " + f.label + " - " + why);
        w.playSound(null, p, com.dogpound.railmap.ModSounds.ARC_FLASH, net.minecraft.util.SoundCategory.BLOCKS, 1f, 1.1f);
        com.dogpound.railmap.alarm.AlarmManager.get(w).raise(w, "partfail:" + p.toLong(), com.dogpound.railmap.alarm.AlarmManager.Cat.POWER,
                com.dogpound.railmap.alarm.AlarmManager.Sev.MAJOR, msg + " - multimeter to diagnose", p, true);
        com.dogpound.railmap.incident.IncidentLog.get(w).workOrder(w, p, name, "BREAKDOWN " + f.code + " " + f.label + " - " + why, "AUTO (fault)", false);   // R4: breakdowns raise their own work order
        w.notifyBlockUpdate(p, w.getBlockState(p), w.getBlockState(p), 3);
    }

    /** the fault line on its screen: "E31 WINDING", null = healthy */
    public String failText() {
        if (fail == null) return null;
        return fail.code + " " + fail.label.toUpperCase(java.util.Locale.ROOT) + (failOut ? " OUT - FIT NEW" : " FAILED");
    }

    /** a screen in the first seconds after a part blew: static and garbage, then the fault code (client side) */
    public String glitch(String text, World w) {
        if (fail == null || w == null || w.getTotalWorldTime() - failAt > 70 || text == null) return text;
        String g = "#%&@$*!?/\\|=+<>";
        StringBuilder b = new StringBuilder();
        java.util.Random r = new java.util.Random(w.getTotalWorldTime() / 2 * 31 + text.hashCode());
        int n = Math.max(4, text.length());
        for (int i = 0; i < n; i++) b.append(r.nextInt(3) == 0 && i < text.length() ? text.charAt(i) : g.charAt(r.nextInt(g.length())));
        return b.toString();
    }

    /** the multimeter's diagnosis */
    public String diagnose(String name) {
        if (fail == null) return String.format(java.util.Locale.ROOT, "§a%s healthy§7 - 12 V: %s§7, wear %d%% (bearings / belts at 100%%)", name, status(), wear * 100 / WEAR_LIFE);
        return "§c" + fail.code + " " + fail.label + "§7 (" + failWhy + ") - " + (failOut ? "burnt part is out: fit a new §f" + fail.partName()
                : "take the burnt part out with a §f" + fail.tool() + "§7, then fit a new §f" + fail.partName());
    }

    /** the right tool on a failed machine: out comes the burnt part (null = not this tool / nothing to do) */
    public String removePart(boolean wrench) {
        if (fail == null || failOut) return null;
        if (fail.wrench != wrench) return "§eThe " + fail.label + " needs a " + fail.tool() + " to come out";
        failOut = true;
        return "§7Burnt " + fail.label + " removed - now fit a new §f" + fail.partName();
    }

    /** a new part fitted: healthy again, but its supply breaker stays open until reset (screwdriver) */
    public String fitPart(String part, World w, BlockPos p, String name) {
        if (fail == null || !failOut || !fail.part.equals(part)) return null;
        Fail was = fail;
        fail = null; failOut = false; failWhy = ""; burnt = false; tripped = true;
        if (was == Fail.BEARING || was == Fail.BELT) { wear = 0; lube = 100; }
        com.dogpound.railmap.alarm.AlarmManager.get(w).clear("partfail:" + p.toLong());
        com.dogpound.railmap.alarm.Recorder.event(w, name + ": new " + was.label + " fitted");
        return "§aNew " + was.label + " fitted§7 - reset its supply breaker with a screwdriver to run";
    }

    /** batch-3 #14: seconds of battery feed left from a Signal Battery Cabinet (memory only; the cabinet refreshes it each second it feeds) */
    public int backup;
    private Boolean lastPowered;

    /** running on a battery cabinet's feed right now */
    public boolean onBackup() { return backup > 0 && supply != 1 && !burnt && !testCut; }

    /** the fault lab's 12 V supply cut (memory only, never saved: a restart can't leave gear dead) */
    public boolean testCut;

    /** its cabinet's 12 V control MCB is off or fuse out (cabinet.Cabinet sets it; memory only, re-applied each half second) */
    public boolean isolated;

    public boolean powered() { return !isolated && !testCut && !burnt && !tripped && mainsSt < 2 && (supply == 1 || backup > 0 || legacy || !RailMapConfig.gearNeedsPower); }

    /** one line for chat, settings and the console */
    public String status() {
        if (fail != null) return "§c" + failText() + "§7 - " + failWhy + (failOut ? "" : " - multimeter to diagnose");
        if (testCut) return "§6SUPPLY CUT by the fault lab (test mode)";
        if (isolated) return "§cISOLATED§7 - 12 V control MCB off or fuse out in its cabinet";
        if (burnt) return "§cBURNT OUT§7 - screwdriver to fix";
        if (tripped || mainsSt >= 2) return "§cMAINS: " + mainsStatus();
        if (supply == 1) return "§a12 V DC ok";
        if (backup > 0) return "§e12 V from a battery cabinet§7 - mains supply lost (" + what + ")";
        if (legacy || !RailMapConfig.gearNeedsPower) return "§7runs without 12 V (placed before wiring / config) - " + what;
        return "§cNO 12 V§7 - " + what;
    }

    public String repair(String name) {
        if (!burnt) return null;
        burnt = false; age = 0; tripped = false;
        if (feed != null) { feed.burnt = false; feed.tripped = false; }
        return "§aRepaired - new electronics in the " + name;
    }

    public void write(NBTTagCompound t) {
        NBTTagCompound c = new NBTTagCompound();
        c.setInteger("ctl", ctl); c.setBoolean("burnt", burnt); c.setBoolean("legacy", legacy); c.setByte("sup", (byte) supply);
        c.setBoolean("trip", tripped); c.setByte("ms", mainsSt); c.setString("mw", mainsWhat);
        if (fail != null) { c.setString("fail", fail.name()); c.setBoolean("fOut", failOut); c.setString("fWhy", failWhy); c.setLong("fAt", failAt); }
        c.setInteger("wear", wear); c.setLong("built", builtAt); c.setInteger("run", runSecs); c.setByte("lube", (byte) lube);
        t.setTag("term", c);
    }

    public void read(NBTTagCompound t) {
        if (!t.hasKey("term")) { legacy = true; return; }                       // saved before the terminal existed
        NBTTagCompound c = t.getCompoundTag("term");
        ctl = c.getInteger("ctl"); burnt = c.getBoolean("burnt"); legacy = c.getBoolean("legacy"); supply = c.getByte("sup");
        tripped = c.getBoolean("trip"); mainsSt = c.getByte("ms"); mainsWhat = c.getString("mw");
        try { fail = c.hasKey("fail") ? Fail.valueOf(c.getString("fail")) : null; } catch (IllegalArgumentException e) { fail = null; }
        failOut = c.getBoolean("fOut"); failWhy = c.getString("fWhy"); failAt = c.getLong("fAt"); wear = c.getInteger("wear"); builtAt = c.getLong("built");
        runSecs = c.getInteger("run"); lube = c.hasKey("lube") ? c.getByte("lube") : 100;
    }
}
