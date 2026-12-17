package com.dogpound.railmap.stn7;

import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.block.TileTicketGate;
import com.dogpound.railmap.economy.Coins;
import com.dogpound.railmap.grid.Elec;
import com.dogpound.railmap.infra.Supply;
import com.dogpound.railmap.item.ItemTicket;
import com.dogpound.railmap.ops6.PacketOps6;
import com.dogpound.railmap.ops6.Scr;
import com.dogpound.railmap.power7.P7Tile;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.travel6.Cards;
import com.dogpound.railmap.travel6.ItemTravel;
import com.dogpound.railmap.travel6.TileCardReader;
import com.dogpound.railmap.travel6.TravelData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

import java.util.*;

/**
 * Fare Inspection Gate Console (batch 7 #66): the gate line supervisor's pedestal. It drives the REAL fare gates
 * (block.TileTicketGate) and Pride Card readers (travel6.TileCardReader) within reach:
 * <ul>
 *   <li>FARE RULE selector -> every gate's "Accept tickets" rule (to or from here / entry only / exit only / any valid);</li>
 *   <li>READERS selector -> every card reader's mode key (AUTO / ENTRY / EXIT);</li>
 *   <li>PUNCH selector -> gates punch (spend) tickets or not;</li>
 *   <li>ACCESSIBLE key -> wide-aisle mode: the paddles stay open 10 s for wheelchairs, buggies and luggage;</li>
 *   <li>FREE FLOW key -> every gate held open by its staff override (disruption, crowding); off again releases them;</li>
 *   <li>EMERGENCY mushroom -> gates open + PA evacuation message + a critical alarm, until pulled back.</li>
 * </ul>
 * It counts entries / exits validated and rejected per gate (today, and the reject rate over the last 5 minutes - a
 * high rate is a faulty reader or fare evasion: alarm), shows dead gates (no 12 V). INSPECT checks the ticket / pass /
 * Pride Card of the passenger standing at the console (VALID / INVALID and why); PENALTY then charges the penalty fare.
 * No 12 V: the console changes nothing - the gates keep the rules they were last given.
 */
public class TileFareConsole extends P7Tile implements com.dogpound.railmap.block.IFurniture {
    final com.dogpound.railmap.ctl.Drawers drawers = new com.dogpound.railmap.ctl.Drawers(this, new String[]{"dr1"}, new String[]{"Ticket rolls + penalty notices drawer"}, new int[]{9});
    @Override public net.minecraft.inventory.IInventory storage(int k) { return drawers.storage(k); }
    @Override public String storeName(int k) { return drawers.name(k); }
    @Override public int storeSize(int k) { return drawers.size(k); }
    @Override public void dropAll() { drawers.dropAll(this); }

    static final String[] RULE = {"To or from here", "Leaving from here", "Arriving here", "Any valid ticket"};
    static final String[] RULE_N = {"IN+OUT", "ENTRY ONLY", "EXIT ONLY", "ANY VALID"};
    static final String[] RDR_N = {"AUTO", "ENTRY", "EXIT"};

    final List<BlockPos> gates = new ArrayList<>(), readers = new ArrayList<>();
    final Set<Long> held = new HashSet<>();                  // gates this console holds open (free flow / emergency)
    final Map<Long, int[]> seen = new HashMap<>();            // gate / reader -> last {passed, refused}
    final int[] minPass = new int[5], minRej = new int[5];   // last 5 minutes
    int passDay, rejDay, inspected, invalid, penalties, minute, gatesDead;
    long day = -1;
    String applied = "";
    String inspTxt = "";
    boolean inspOk;
    UUID inspWho;
    long inspAt;
    boolean wasEmer;

    public TileFareConsole() { super(new Supply(Elec.Level.AC120, Elec.Level.AC240)); }

    @Override public String wiredName() { return "Fare console " + pos.getX() + "," + pos.getZ(); }
    @Override public String gearState() { return !powered() ? "NO 12 V - gates keep their last rules" : gates.size() + " gates, " + readers.size() + " readers · " + RULE_N[rule()] + " · " + passDay + " in/out, " + rejDay + " rejected today"; }
    @Override public int wiredLamp() { return !live() ? 3 : emergency() || gatesDead > 0 || highRate() ? 2 : 1; }

    int rule() { return Math.floorMod(ctl.get("s_rule"), RULE.length); }
    int rdr() { return Math.floorMod(ctl.get("s_rdr"), 3); }
    boolean punch() { return ctl.get("s_punch") == 1; }
    boolean acc() { return ctl.get("k_acc") == 1; }
    boolean free() { return ctl.get("k_free") == 1; }
    boolean emergency() { return ctl.get("m_emer") == 1; }
    int rate5() { int p = 0, r = 0; for (int i = 0; i < 5; i++) { p += minPass[i]; r += minRej[i]; } return p + r == 0 ? 0 : r * 100 / (p + r); }
    int flow5() { int p = 0; for (int v : minPass) p += v; return p / 5; }
    boolean highRate() { int p = 0, r = 0; for (int i = 0; i < 5; i++) { p += minPass[i]; r += minRej[i]; } return r >= 5 && rate5() >= 30; }

    void find() {
        gates.clear(); readers.clear();
        double r2 = (double) Stn7Config.fareRadius * Stn7Config.fareRadius;
        for (TileEntity t : new ArrayList<>(world.loadedTileEntityList)) {
            if (t.isInvalid() || t.getPos().distanceSq(pos) > r2) continue;
            if (t instanceof TileTicketGate) gates.add(t.getPos());
            else if (t instanceof TileCardReader) readers.add(t.getPos());
        }
    }

    /** push the rules to every gate and reader (only when something changed, or a new gate turned up) */
    void apply(boolean force) {
        boolean open = free() || emergency();
        String want = rule() + "|" + rdr() + "|" + punch() + "|" + acc() + "|" + open + "|" + gates + "|" + readers;
        if (!force && want.equals(applied)) return;
        int n = 0;
        for (BlockPos g : gates) {
            if (!world.isBlockLoaded(g) || !(world.getTileEntity(g) instanceof TileTicketGate t)) continue;
            t.settings().set("accept", RULE[rule()]);
            t.settings().set("punch", String.valueOf(punch()));
            t.settings().set("openSec", acc() ? "10" : "3");
            boolean mine = held.contains(g.toLong());
            if (open && !t.heldOpen()) { t.controls().set("override", 1); held.add(g.toLong()); }
            else if (!open && mine) { t.controls().set("override", 0); held.remove(g.toLong()); }
            t.markDirty(); t.gearChanged();
            n++;
        }
        for (BlockPos r : readers) {
            if (!world.isBlockLoaded(r) || !(world.getTileEntity(r) instanceof TileCardReader t)) continue;
            t.controls().set("k_mode", rdr());
            t.controlsChanged();
            n++;
        }
        if (!applied.isEmpty() || force) event("RULES APPLIED to " + n + " devices: " + RULE_N[rule()] + ", readers " + RDR_N[rdr()] + (punch() ? ", punch" : "") + (acc() ? ", ACCESSIBLE" : "") + (open ? ", GATES OPEN" : ""));
        applied = want;
    }

    @Override
    protected void serverTick() {
        if (age % 20 != 13) return;
        boolean on = live();
        if (age % 100 == 13 || gates.isEmpty() && readers.isEmpty()) find();
        mainsTick(on ? 60 + 40 * (gates.size() + readers.size()) : 0);
        long d = world.getWorldTime() / 24000L;
        if (d != day) { if (day >= 0) event("DAY END: " + passDay + " validated, " + rejDay + " rejected, " + inspected + " inspected, " + invalid + " invalid"); day = d; passDay = rejDay = 0; }
        if (on) apply(false);
        // counters
        int dead = 0, p = 0, r = 0;
        for (BlockPos g : gates) {
            if (!world.isBlockLoaded(g) || !(world.getTileEntity(g) instanceof TileTicketGate t)) continue;
            if (!t.term().powered()) dead++;
            int[] was = seen.computeIfAbsent(g.toLong(), k -> new int[]{t.passedCount(), t.refusedCount()});
            p += Math.max(0, t.passedCount() - was[0]); r += Math.max(0, t.refusedCount() - was[1]);
            was[0] = t.passedCount(); was[1] = t.refusedCount();
        }
        for (BlockPos rd : readers) {
            if (!world.isBlockLoaded(rd) || !(world.getTileEntity(rd) instanceof TileCardReader t)) continue;
            if (!t.powered()) dead++;
            int[] was = seen.computeIfAbsent(rd.toLong(), k -> new int[]{t.tapsToday(), t.refusedToday()});
            if (t.tapsToday() < was[0] || t.refusedToday() < was[1]) { was[0] = 0; was[1] = 0; }   // the reader's own day rolled over
            p += t.tapsToday() - was[0]; r += t.refusedToday() - was[1];
            was[0] = t.tapsToday(); was[1] = t.refusedToday();
        }
        gatesDead = dead;
        passDay += p; rejDay += r;
        int m = (int) (world.getTotalWorldTime() / 1200 % 5);
        if (m != minute) { minute = m; minPass[m] = 0; minRej[m] = 0; }
        minPass[m] += p; minRej[m] += r;
        if (r > 0) note(r + " REJECTED at the gate line");
        if (emergency() != wasEmer) {
            wasEmer = emergency();
            if (on && wasEmer) {
                Long st = com.dogpound.railmap.station.StationFacilities.stationOf(world, pos);
                if (st != null) com.dogpound.railmap.incident.Announcer.say(world, st, com.dogpound.railmap.server.StationData.get(world).names().getOrDefault(st, ""), "EVAC",
                        "This is an emergency. Please leave the station by the nearest exit. The ticket gates are open.");
            }
            event(wasEmer ? "EMERGENCY - ALL GATES OPEN" : "emergency reset - gates back to " + RULE_N[rule()]);
        }
        standing("emer", emergency(), AlarmManager.Cat.INCIDENT, AlarmManager.Sev.CRITICAL, "FARE GATES " + at() + ": EMERGENCY - all gates open");
        standing("dead", on && dead > 0, AlarmManager.Cat.WIRED, AlarmManager.Sev.MINOR, "FARE GATES " + at() + ": " + dead + " gate(s) / reader(s) without 12 V (paddles open / out of order)");
        standing("rate", on && highRate(), AlarmManager.Cat.GENERAL, AlarmManager.Sev.MINOR, "FARE GATES " + at() + ": " + rate5() + " % of tickets rejected in 5 min - reader fault or fare evasion");
        boolean flash = world.getTotalWorldTime() - inspAt < 200;
        put("pwr", powered()); put("sup", on); put("gok", on && dead == 0 && !gates.isEmpty()); put("goff", on && dead > 0); put("high", on && highRate());
        put("free", on && free()); put("emer", emergency()); put("acc", on && acc()); put("insv", on && flash && inspOk); put("insx", on && flash && !inspOk && !inspTxt.isEmpty());
        put("g_flow", on ? Math.min(60, flow5()) : 0); put("g_rej", on ? rate5() : 0);
        text("gates", on ? (gates.size() + readers.size() - dead) + "/" + (gates.size() + readers.size()) : "");
        text("pass", on ? String.valueOf(passDay) : "");
        text("rej", on ? String.valueOf(rejDay) : "");
        text("rate", on ? rate5() + "%" : "");
        text("insp", on && flash ? inspTxt : "");
        text("rule", on ? RULE_N[rule()] : "");
        text("line", on ? (emergency() ? "EMERGENCY OPEN" : free() ? "FREE FLOW" : acc() ? "ACCESSIBLE MODE" : RULE_N[rule()]) : "");
    }

    /** the passenger at the console: nearest player within 4 blocks other than the operator (or the operator) */
    EntityPlayer passenger(EntityPlayer op) {
        EntityPlayer best = null;
        double bd = 16;
        for (EntityPlayer pl : world.playerEntities) { double dd = pl.getDistanceSq(pos); if (pl != op && dd < bd) { bd = dd; best = pl; } }
        return best != null ? best : op;
    }

    /** a ticket inspection: {valid, why} */
    static String[] inspect(net.minecraft.world.World w, ItemStack s, long station) {
        if (s.isEmpty()) return new String[]{"0", "NO TICKET"};
        if (Cards.isCard(s)) {
            TravelData.Card c = TravelData.get(w).cards.get(ItemTravel.cardId(s));
            if (c == null) return new String[]{"0", "CARD NOT RECOGNISED"};
            if (c.blocked) return new String[]{"0", "CARD BLOCKED"};
            if (!c.in()) return new String[]{"0", "NOT TOUCHED IN"};
            return new String[]{"1", "CARD OK FROM " + c.inName.toUpperCase(Locale.ROOT)};
        }
        if (ItemTicket.isPass(s)) {
            int zone = com.dogpound.railmap.economy.PassengerData.get(w).zoneOf(station);
            String no = ItemTicket.passRefused(s, w.getTotalWorldTime(), zone);
            return no == null ? new String[]{"1", "PASS VALID ZONE " + zone} : new String[]{"0", no.toUpperCase(Locale.ROOT)};
        }
        if (!ItemTicket.valid(s)) return new String[]{"0", "NOT A TICKET"};
        if (station != Long.MIN_VALUE && ItemTicket.from(s) != station && ItemTicket.to(s) != station) return new String[]{"0", "WRONG STATION"};
        return new String[]{"1", "TICKET OK " + ItemTicket.fromName(s).toUpperCase(Locale.ROOT) + ">" + ItemTicket.toName(s).toUpperCase(Locale.ROOT)};
    }

    @Override
    public String controlPress(String id, EntityPlayer p) {
        { String dr = drawers.open(id, p, this); if (dr != null) return dr; }
        switch (id) {
            case "test": return lampTest();
            case "screen": PacketOps6.open(p, this, 0); return "";
            case "find": find(); apply(true); return "§a" + gates.size() + " gates and " + readers.size() + " card readers within " + Stn7Config.fareRadius + " blocks";
            case "apply": if (!live()) return "§cConsole dead"; apply(true); return "§aRules sent to the gate line";
            case "inspect": {
                if (!live()) return "§cConsole dead";
                EntityPlayer who = passenger(p);
                if (who == null) return "§7Nobody at the console";
                Long st = com.dogpound.railmap.station.StationFacilities.stationOf(world, pos);
                ItemStack h = Cards.isCard(who.getHeldItemMainhand()) || ItemTicket.valid(who.getHeldItemMainhand()) || ItemTicket.isPass(who.getHeldItemMainhand()) ? who.getHeldItemMainhand() : who.getHeldItemOffhand();
                String[] r = inspect(world, h, st == null ? Long.MIN_VALUE : st);
                inspOk = r[0].equals("1"); inspTxt = r[1]; inspWho = who.getUniqueID(); inspAt = world.getTotalWorldTime();
                inspected++;
                if (!inspOk) invalid++;
                event("INSPECTION " + who.getName() + ": " + (inspOk ? "VALID " : "INVALID ") + r[1]);
                PackSounds.play(world, pos, inspOk ? "ui.beep_ok" : "ui.beep_error", 0.7f, 1f);
                return (inspOk ? "§a" : "§c") + who.getName() + ": " + r[1];
            }
            case "penalty": {
                if (!live()) return "§cConsole dead";
                if (inspOk || inspWho == null || world.getTotalWorldTime() - inspAt > 1200) return "§7INSPECT a passenger first - a penalty fare is only for an invalid ticket, within a minute";
                EntityPlayer who = world.getPlayerEntityByUUID(inspWho);
                if (!(who instanceof EntityPlayerMP mp)) return "§7That passenger has gone";
                if (!Stn7Config.penaltyFares) { event("PENALTY NOTICE (no charge, config) to " + who.getName()); inspWho = null; return "§ePenalty notice issued (charging is off in the config)"; }
                if (!Coins.charge(mp, Stn7Config.penaltyCents, "Penalty fare at " + wiredName())) return "§c" + who.getName() + " can't pay " + Coins.fmt(Stn7Config.penaltyCents) + " - reported";
                penalties++;
                event("PENALTY FARE " + Coins.fmt(Stn7Config.penaltyCents) + " charged to " + who.getName() + " by " + who(p));
                PackSounds.play(world, pos, "ui.cash", 0.7f, 1f);
                inspWho = null;
                return "§aPenalty fare " + Coins.fmt(Stn7Config.penaltyCents) + " charged to " + who.getName();
            }
            case "reset": passDay = rejDay = inspected = invalid = 0; java.util.Arrays.fill(minPass, 0); java.util.Arrays.fill(minRej, 0); event("Counters reset by " + who(p)); return "§7Counters reset";
            case "ack": return "§7" + gearState();
            case "m_emer": return null;
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Scr s = new Scr("Fare Inspection Gate Console " + at(), !powered() ? "§cNO 12 V" : !live() ? "§cNO SUPPLY" : emergency() ? "§cEMERGENCY" : "§a" + RULE_N[rule()], page, "GATE LINE", "INSPECTION", "LOG");
        switch (page) {
            case 1 -> {
                s.line(String.format(Locale.ROOT, "§fInspected today §e%d§f · invalid §c%d§f · penalty fares %d (%s each%s)", inspected, invalid, penalties, Coins.fmt(Stn7Config.penaltyCents), Stn7Config.penaltyFares ? "" : ", not charged"));
                s.line(inspTxt.isEmpty() ? "§8No inspection yet" : (inspOk ? "§aLast: VALID - " : "§cLast: INVALID - ") + inspTxt);
                s.line("§7Stand the passenger at the console (within 4 blocks) holding their ticket, pass or Pride Card, press INSPECT.");
                s.button("inspect", "INSPECT", Scr.BLUE).button("penalty", "PENALTY FARE", Scr.RED);
            }
            case 2 -> logPage(s);
            default -> {
                s.line(String.format(Locale.ROOT, "§fRule §e%s§f · readers §e%s§f · punch %s · %s%s%s", RULE_N[rule()], RDR_N[rdr()], punch() ? "ON" : "off", acc() ? "§bACCESSIBLE §f" : "", free() ? "§eFREE FLOW §f" : "", emergency() ? "§cEMERGENCY" : ""));
                s.bar("THROUGH", flow5(), 60, 0x30C060, flow5() + " / min (5 min)");
                s.bar("REJECTED", rate5(), 100, rate5() >= 30 ? 0xC04020 : 0xC08010, rate5() + " %");
                for (BlockPos g : gates) {
                    if (!world.isBlockLoaded(g) || !(world.getTileEntity(g) instanceof TileTicketGate t)) { s.line("§8gate @" + g.getX() + " " + g.getZ() + " not loaded"); continue; }
                    s.line(String.format(Locale.ROOT, "%sGATE @%d %d %d  %s  %d through · %d rejected%s", t.term().powered() ? "§f" : "§c", g.getX(), g.getY(), g.getZ(), !t.term().powered() ? "NO 12 V (open)" : t.isOpen() ? "§aOPEN§f" : "closed",
                            t.passedCount(), t.refusedCount(), held.contains(g.toLong()) ? " §e[held open]" : ""));
                }
                for (BlockPos r : readers) {
                    if (!world.isBlockLoaded(r) || !(world.getTileEntity(r) instanceof TileCardReader t)) continue;
                    s.line(String.format(Locale.ROOT, "%sREADER @%d %d %d  %s  %d taps · %d refused today", t.powered() ? "§f" : "§c", r.getX(), r.getY(), r.getZ(), t.powered() ? RDR_N[Math.floorMod(t.controls().get("k_mode"), 3)] : "OUT OF ORDER", t.tapsToday(), t.refusedToday()));
                }
                if (gates.isEmpty() && readers.isEmpty()) s.line("§eNo fare gates or Pride Card readers within " + Stn7Config.fareRadius + " blocks");
                s.button("apply", "APPLY RULES", Scr.GREEN).button("find", "FIND GATES", Scr.GREY).button("reset", "RESET COUNTS", Scr.GREY);
            }
        }
        return s.build();
    }

    @Override
    protected void store(NBTTagCompound t) { drawers.write(t);
        NBTTagList l = new NBTTagList(); for (long h : held) l.appendTag(new NBTTagLong(h)); t.setTag("held", l);
        t.setInteger("passD", passDay); t.setInteger("rejD", rejDay); t.setInteger("insp", inspected); t.setInteger("inv", invalid); t.setInteger("pen", penalties); t.setLong("day", day);
        t.setBoolean("emer", wasEmer);
    }

    @Override
    protected void restore(NBTTagCompound t) { drawers.read(t);
        held.clear(); NBTTagList l = t.getTagList("held", 4); for (int i = 0; i < l.tagCount(); i++) held.add(((NBTTagLong) l.get(i)).getLong());
        passDay = t.getInteger("passD"); rejDay = t.getInteger("rejD"); inspected = t.getInteger("insp"); invalid = t.getInteger("inv"); penalties = t.getInteger("pen"); day = t.hasKey("day") ? t.getLong("day") : -1;
        wasEmer = t.getBoolean("emer");
    }
}
