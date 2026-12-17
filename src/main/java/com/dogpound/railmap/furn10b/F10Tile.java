package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.furn10a.SigBus;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.shape8.Shape8Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.wire.WireNet;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * Batch 10 B shared base (furniture factory shops): batch 8's Shape8Tile (working model controls, 12 V terminal on the
 * WIRED page, the real mains Supply, input bins + finished-parts bin as chest screens and as an item handler for
 * conveyors / pipes, EJECT, the DCS factory ESD, GuiDcs7 paged screens, dcs7 alarms) plus the same 12 V SIGNAL I/O card
 * as batch 10 A's machines (furn10a.SigBus - so both halves of the factory chain to each other):
 * <ul>
 *   <li>LISTEN group (OFF, 1-8) and TALK group (1-8): START / STOP / E-STOP / RECIPE / JOB DONE / FAULT go out on the
 *   TALK group; a machine reacts to what arrives on its LISTEN group;</li>
 *   <li>LOCAL / REMOTE key: in LOCAL a bus START / RECIPE / ORDER is refused; a STOP is always obeyed and an E-STOP always
 *   holds the machine (fail safe);</li>
 *   <li>DONE IN: START on an upstream JOB DONE (chain the shops); FAULT IN: HOLD on an upstream FAULT;</li>
 *   <li>E-STOP ZONE: LINE = this machine's E-STOP mushroom also sends E-STOP down the bus; a bus E-STOP / FAULT hold is
 *   reset with BUS RESET at the machine;</li>
 *   <li>TX START / TX STOP / TX RECIPE / TX E-STOP keys; IN / OUT lamps for every signal; AUTO START (start whenever the
 *   bins hold a job's worth).</li>
 * </ul>
 * ORDER (the Furniture Order Entry Terminal) and RESET travel on batch 10 B's own Sig10 path. Every control is on the
 * model, so all of it is reachable from the console WIRED page and Control Buttons too.
 */
public abstract class F10Tile extends Shape8Tile implements Sig10.Rx, SigBus.Node {
    public static final String[] RX = {"OFF", "1", "2", "3", "4", "5", "6", "7", "8"};
    protected final Deque<String> busLog = new ArrayDeque<>();
    protected final List<String> results = new ArrayList<>();
    protected final int[] sigIn = new int[6], sigOut = new int[6];
    protected int made, scrapped, txCount, rxCount;
    protected boolean busHold, busEstop;
    protected String lastBus = "", starve = "";

    protected F10Tile(Supply s, String[] names, int[] sizes, boolean[] input) { super(s, names, sizes, input); }

    // ---- what each shop supplies --------------------------------------------------------------------------------------
    /** start (or resume) a job; p = null from the bus / console; returns the message (a §c message = it could not) */
    protected abstract String start(EntityPlayer p);
    /** a controlled stop (finish the step in hand, take no new job) */
    protected abstract String stop(EntityPlayer p);
    /** a job in progress */
    public abstract boolean busy();
    /** a push of the shop's own; null = unknown */
    protected abstract String act(String id, EntityPlayer p);
    /** once a second, after the shared work */
    protected abstract void run(boolean on);
    /** the selector RECIPE sets (null = none) and its position names */
    protected String recipeSel() { return null; }
    protected String[] recipeNames() { return new String[0]; }
    /** an ORDER arrived (the assembly line) */
    protected String order(String arg, String from) { return null; }
    /** E-STOP / bus hold (stop every drive, hold the job) */
    protected void onEstop() {}
    protected abstract void put10(NBTTagCompound t);
    protected abstract void get10(NBTTagCompound t);

    // ---- shared state -------------------------------------------------------------------------------------------------
    public boolean remote() { return ctl.get("k_remote") == 1; }
    public int rxGroup() { return ix("s_rx", RX.length); }
    public int txGroup() { return ix("s_tx", 8) + 1; }
    public boolean estop() { return ctl.get("m_estop") == 1 || dcsEsd || busHold; }
    protected boolean auto() { return ctl.get("k_auto") == 1; }
    protected int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    protected static double sp() { return F10bConfig.speedup; }

    @Override
    protected final void second() {
        boolean on = live();
        esdScan();
        for (int i = 0; i < 6; i++) { if (sigIn[i] > 0) sigIn[i]--; if (sigOut[i] > 0) sigOut[i]--; }
        if (on && !estop() && ctl.get("k_pin") == 1 && !busy()) { String r = start(null); starve = r != null && r.startsWith("§c") ? r.replaceAll("§.", "") : ""; }
        else if (busy() || ctl.get("k_pin") == 0) starve = "";
        run(on && !estop());
        if (ctl.get("k_eject") == 1 && on) eject();
        alarm("esd", powered() && dcsEsd, AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, wiredName() + " held by the DCS FACTORY ESD");
        alarm("hold", powered() && busHold && !busEstop, AlarmManager.Cat.MACHINE, AlarmManager.Sev.MINOR, wiredName() + " held by a FAULT on the 12 V bus - BUS RESET");
        alarm("starve", on && !starve.isEmpty(), AlarmManager.Cat.MACHINE, AlarmManager.Sev.INFO, wiredName() + " STARVED: " + cut(starve, 80));
        outFullAlarm(on && outFree() == 0);
        put("busok", powered() && term.ctl >= 0); put("reml", powered() && remote()); put("holdl", powered() && busHold); put("starvl", on && !starve.isEmpty());
        put("estl", powered() && estop()); put("ejl", on && ctl.get("k_eject") == 1); put("fulll", on && outFree() == 0); put("autol", on && ctl.get("k_pin") == 1);
        for (SigBus.Sig s : SigBus.Sig.values()) { put("bi_" + s.abbr.toLowerCase(Locale.ROOT), powered() && sigIn[s.ordinal()] > 0); put("bo_" + s.abbr.toLowerCase(Locale.ROOT), powered() && sigOut[s.ordinal()] > 0); }
        text("d_bus", lastBus.isEmpty() ? "BUS IDLE" : cut(lastBus, 20));
        text("d_busg", "RX " + RX[rxGroup()] + " TX " + txGroup() + (remote() ? " REM" : " LOC"));
    }

    // ---- the bus ------------------------------------------------------------------------------------------------------
    /** put a signal on the wire on the TALK group (a dead I/O card sends nothing) */
    protected int raise(Sig10.S s, String arg) {
        if (!powered()) return 0;
        int n = Sig10.raise(world, pos, wiredName(), s, arg == null ? "" : arg, txGroup());
        SigBus.Sig sh = Sig10.shared(s);
        if (sh != null) sigOut[sh.ordinal()] = 3;
        txCount++;
        lastBus = "TX " + s.name().replace('_', ' ') + " G" + txGroup();
        bus("TX " + s.name().replace('_', ' ') + (arg == null || arg.isEmpty() ? "" : " " + arg) + " G" + txGroup() + " -> " + n + " machine" + (n == 1 ? "" : "s"));
        return n;
    }

    protected void bus(String s) {
        busLog.addFirst(com.dogpound.railmap.alarm.Recorder.clock(world, world.getTotalWorldTime()) + " " + s);
        while (busLog.size() > 24) busLog.removeLast();
    }

    /** batch 10 A's SigBus: a line signal on a group */
    @Override
    public boolean busSignal(SigBus.Sig s, int grp, int arg, String from) {
        if (!SigBus.hears(rxGroup(), grp)) return false;
        return onSignal(world, pos, from, Sig10.of(s), String.valueOf(arg)) != null;
    }

    @Override
    public String onSignal(World w, BlockPos from, String fromName, Sig10.S s, String arg) {
        if (!powered() || isInvalid()) return null;                         // a dead I/O card hears nothing
        SigBus.Sig sh = Sig10.shared(s);
        if (sh != null) sigIn[sh.ordinal()] = 3;
        rxCount++;
        lastBus = "RX " + s.name().replace('_', ' ');
        String r = rx(fromName, s, arg);
        bus("RX " + s.name().replace('_', ' ') + (arg.isEmpty() ? "" : " " + arg) + " from " + cut(fromName, 26) + ": " + (r == null ? "ignored" : r.replaceAll("§.", "")));
        controlsChanged();
        return r == null ? "ignored" : r;
    }

    private String rx(String from, Sig10.S s, String arg) {
        switch (s) {
            case STOP: return busy() ? stop(null) : "not running";               // a stop is always obeyed
            case ESTOP:                                                         // and an E-stop always holds (fail safe)
                if (!F10bConfig.busEstop) return null;
                if (!busEstop) {
                    busHold = true; busEstop = true; onEstop();
                    AlarmManager.get(world).raise(world, akey("busest"), AlarmManager.Cat.ALLSTOP, AlarmManager.Sev.MAJOR, "LINE E-STOP on the 12 V bus (from " + from + ") holds " + wiredName() + " - BUS RESET at the machine", pos, true);
                    event("LINE E-STOP from the bus (" + from + ")");
                    PackSounds.play(world, pos, "alarm.klaxon", 0.5f, 1.2f);
                }
                return "held: line E-STOP";
            case FAULT:
                if (ix("s_onflt", 2) == 1) { busHold = true; onEstop(); return "held: upstream FAULT"; }
                return null;
            case RESET:
                return remote() ? (busHold && !busEstop ? clearHold("bus") : "noted") : "refused - LOCAL";
            default:
        }
        if (!remote()) return "refused - LOCAL/REMOTE key in LOCAL";
        switch (s) {
            case START: return live() && !estop() ? start(null) : "not ready";
            case RECIPE: {
                String sel = recipeSel();
                if (sel == null) return null;
                String[] names = recipeNames();
                int k = -1;
                try { k = Integer.parseInt(arg.trim()); } catch (NumberFormatException e) { for (int i = 0; i < names.length; i++) if (names[i].equalsIgnoreCase(arg.trim())) k = i; }
                if (k < 0 || k >= Math.max(1, names.length)) return "no recipe " + arg;
                if (busy()) return "recipe change refused - running";
                ctl.set(sel, k);
                return "recipe -> " + (k < names.length ? names[k] : String.valueOf(k));
            }
            case JOB_DONE:
                if (ix("s_onjd", 2) == 0) return null;
                if (busy() || !live() || estop()) return "busy";
                return start(null);
            case ORDER: return order(arg, from);
            default: return null;
        }
    }

    String clearHold(String who) {
        busHold = false; busEstop = false;
        AlarmManager.get(world).clear(akey("busest"));
        event("BUS RESET (" + who + ")");
        return "§aBus hold reset - START when ready";
    }

    String busReset(EntityPlayer p) {
        if (!busHold) return "§7No bus hold";
        if (busEstop && p == null) return "§cA line E-STOP is reset at the machine, not remotely";
        return clearHold(who(p));
    }

    /** the job finished: count it, log it, tell the bus */
    protected void jobDone(String what, String result) {
        made++;
        results.add(0, "§a" + result);
        while (results.size() > 16) results.remove(results.size() - 1);
        event(result.replaceAll("§.", ""));
        raise(Sig10.S.JOB_DONE, what);
        PackSounds.play(world, pos, "station.chime_two_tone", 0.4f, 1.1f);
    }

    protected void reject(String result) {
        scrapped++;
        results.add(0, "§c" + result);
        while (results.size() > 16) results.remove(results.size() - 1);
        event(result.replaceAll("§.", ""));
    }

    /** a MAJOR / CRITICAL alarm coming in is a FAULT on the bus */
    @Override
    protected boolean alarm(String k, boolean on, AlarmManager.Cat cat, AlarmManager.Sev sev, String text) {
        boolean in = super.alarm(k, on, cat, sev, text);
        if (in && (sev == AlarmManager.Sev.MAJOR || sev == AlarmManager.Sev.CRITICAL) && !k.equals("esd") && !k.equals("busest")) raise(Sig10.S.FAULT, "");
        return in;
    }

    // ---- controls -------------------------------------------------------------------------------------------------------
    @Override
    protected String mechanical(String id, EntityPlayer p) {
        if (id.equals("m_estop")) {
            boolean in = ctl.get(id) == 0;
            ctl.set(id, in ? 1 : 0);
            if (in) {
                event("E-STOP (" + who(p) + ")"); onEstop();
                boolean line = ix("s_ezone", 2) == 1;
                if (line) raise(Sig10.S.ESTOP, "");
                return "§cE-STOP - every drive stopped" + (line ? " §7(LINE zone: E-STOP sent on group " + txGroup() + ")" : "");
            }
            event("E-stop released (" + who(p) + ")");
            return "§aE-stop released - RESET alarms, then START";
        }
        return null;
    }

    @Override
    protected final String push(String id, EntityPlayer p) {
        switch (id) {
            case "start": return estop() ? (busHold ? "§cHeld by the 12 V bus - BUS RESET" : "§cE-STOP is in") : start(p);
            case "stop": return stop(p);
            case "tx_start": return "§bSTART sent on group " + txGroup() + " to " + raise(Sig10.S.START, "") + " machine(s)";
            case "tx_stop": return "§bSTOP sent on group " + txGroup() + " to " + raise(Sig10.S.STOP, "") + " machine(s)";
            case "tx_estop": return "§cE-STOP sent on group " + txGroup() + " to " + raise(Sig10.S.ESTOP, "") + " machine(s)";
            case "tx_rcp": {
                String sel = recipeSel();
                if (sel == null) return "§7No recipe on this machine to send";
                int k = ix(sel, recipeNames().length);
                return "§bRECIPE " + recipeNames()[k] + " sent on group " + txGroup() + " to " + raise(Sig10.S.RECIPE, String.valueOf(k)) + " machine(s)";
            }
            case "bus_reset": { String r = busReset(p); ackAll(p); return r; }
            default: return act(id, p);
        }
    }

    /** the storage zones z0, z1 ... open the bins (works dead: they are just doors) */
    @Override
    public String controlPress(String id, EntityPlayer p) {
        if (id.length() == 2 && id.charAt(0) == 'z' && Character.isDigit(id.charAt(1))) return openStore(p, id.charAt(1) - '0');
        return super.controlPress(id, p);
    }

    // ---- screen helpers -----------------------------------------------------------------------------------------------
    protected void busPage(Pg s) {
        s.line(fmt("§7Control wire: %s §7· 12 V %s", term.ctl < 0 ? "§cnone landed (right-click with Instrument Wire)" : "§f" + WireNet.name(term.ctl), term.status()));
        s.line(fmt("§7LISTEN group §f%s §7· TALK group §f%d §7· key §f%s §7· JOB DONE in: §f%s §7· FAULT in: §f%s §7· E-STOP zone: §f%s §7· AUTO START §f%s",
                RX[rxGroup()], txGroup(), remote() ? "REMOTE" : "LOCAL", ix("s_onjd", 2) == 1 ? "START" : "ignore", ix("s_onflt", 2) == 1 ? "HOLD" : "ignore", ix("s_ezone", 2) == 1 ? "LINE" : "local", ctl.get("k_pin") == 1 ? "on" : "off"));
        s.line(fmt("§7Sent §f%d §7· received §f%d §7· hold: %s", txCount, rxCount, busHold ? (busEstop ? "§cLINE E-STOP" : "§6FAULT") : "§anone"));
        List<String> peers = new ArrayList<>();
        try {
            for (BlockPos q : Sig10.peers(world, pos)) {
                TileEntity t = world.getTileEntity(q);
                if (t instanceof com.dogpound.railmap.wire.IWiredMachine m) peers.add(m.wiredName() + (t instanceof SigBus.Node || t instanceof Sig10.Rx ? "" : " (start/stop)"));
            }
        } catch (RuntimeException ignored) {}
        s.line("§7On this wire (" + peers.size() + "): §f" + (peers.isEmpty() ? "§8nobody - land the same colour on the other machines" : String.join(" · ", peers.subList(0, Math.min(6, peers.size()))) + (peers.size() > 6 ? " ..." : "")));
        s.line("§8Chain: set this machine's TALK group = the next machine's LISTEN group, put the next one in REMOTE with JOB DONE -> START.");
        for (String l : busLog) s.line("§7" + l);
        if (busLog.isEmpty()) s.line("§8(no bus traffic yet)");
        for (SigBus.Sig g : SigBus.Sig.values())
            s.bar(g.label, (sigIn[g.ordinal()] > 0 ? 1 : 0) + (sigOut[g.ordinal()] > 0 ? 1 : 0), 2, sigIn[g.ordinal()] > 0 ? Pg.CYAN : sigOut[g.ordinal()] > 0 ? Pg.AMBER : Pg.GREY,
                    (sigIn[g.ordinal()] > 0 ? "IN " : "") + (sigOut[g.ordinal()] > 0 ? "OUT" : ""));
        s.button("s_rx", "LISTEN " + RX[rxGroup()], Pg.PURPLE).button("s_tx", "TALK " + txGroup(), Pg.PURPLE).button("k_remote", remote() ? "REMOTE" : "LOCAL", remote() ? Pg.GREEN : Pg.GREY)
                .button("s_onjd", ix("s_onjd", 2) == 1 ? "JD->START" : "JD IGNORE", Pg.PURPLE).button("s_onflt", ix("s_onflt", 2) == 1 ? "FAULT HOLD" : "FAULT IGN", Pg.PURPLE)
                .button("s_ezone", ix("s_ezone", 2) == 1 ? "ESTOP LINE" : "ESTOP LOCAL", Pg.PURPLE).button("k_pin", "AUTO START", ctl.get("k_pin") == 1 ? Pg.GREEN : Pg.GREY)
                .button("tx_start", "TX START", Pg.GREEN).button("tx_stop", "TX STOP", Pg.AMBER).button("tx_rcp", "TX RECIPE", Pg.BLUE).button("tx_estop", "TX E-STOP", Pg.RED)
                .button("bus_reset", "BUS RESET", busHold ? Pg.RED : Pg.GREY);
    }

    protected void qcLines(Pg s) {
        s.line(fmt("§7Good §a%d §7· scrapped §c%d §7· first-pass yield §f%s", made, scrapped, made + scrapped == 0 ? "-" : fmt("%.0f %%", 100.0 * made / (made + scrapped))));
        if (!starve.isEmpty()) s.line("§6STARVED: " + starve);
        for (String r : results) s.line(r);
        if (results.isEmpty()) s.line("§8(nothing made yet)");
    }

    @Override public void gearInfo(Map<String, Object> m) { m.put("good", made); m.put("scrap", scrapped); m.put("busy", busy()); m.put("remote", remote()); m.put("listen", RX[rxGroup()]); m.put("talk", txGroup()); m.put("hold", busHold); m.put("lastBus", lastBus); if (mains != null) m.put("supply", mains.what); }
    @Override public int wiredLamp() { return !live() || estop() ? 3 : busy() ? 1 : 2; }

    // ---- save ---------------------------------------------------------------------------------------------------------
    @Override
    protected final void store(NBTTagCompound t) {
        storeInv(t);
        t.setInteger("made10", made); t.setInteger("scrap10", scrapped); t.setInteger("tx10", txCount); t.setInteger("rx10", rxCount);
        t.setBoolean("busHold", busHold); t.setBoolean("busEstop", busEstop);
        t.setString("res10", String.join("\n", results));
        t.setString("bus10", String.join("\n", busLog));
        put10(t);
    }

    @Override
    protected final void restore(NBTTagCompound t) {
        restoreInv(t);
        made = t.getInteger("made10"); scrapped = t.getInteger("scrap10"); txCount = t.getInteger("tx10"); rxCount = t.getInteger("rx10");
        busHold = t.getBoolean("busHold"); busEstop = t.getBoolean("busEstop");
        results.clear(); for (String r : t.getString("res10").split("\n")) if (!r.isEmpty()) results.add(r);
        busLog.clear(); for (String r : t.getString("bus10").split("\n")) if (!r.isEmpty()) busLog.addLast(r);
        get10(t);
    }

    protected static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }
    protected static String fmt(String f, Object... a) { return String.format(Locale.ROOT, f, a); }
}
