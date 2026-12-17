package com.dogpound.railmap.furn10b;

import com.dogpound.railmap.dcs7.DcsTile;
import com.dogpound.railmap.dcs7.Pg;
import com.dogpound.railmap.sound.PackSounds;
import com.dogpound.railmap.wire.WireNet;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * Furniture Order Entry Terminal (batch 10 #10): a 12 V order desk - no mains, the 12 V pair is its whole supply. Browse
 * the whole Pride Furniture catalog (CATEGORY, PREV / NEXT, or the catalog screen), set the QTY and SEND ORDER: an ORDER
 * signal goes down its control wire to every Furniture Final Assembly Line on the same colour. CANCEL takes back its
 * last order. The displays show the line it finds on the bus (state, order book, what it last built - each JOB DONE the
 * line raises comes back here). LINE RUN / LINE STOP raise START / STOP.
 */
public class TileOrderTerminal extends DcsTile implements Sig10.Rx {
    static final int[] QTY = {1, 2, 4, 8, 16};
    String pick = "", lastBuilt = "", lastSent = "", lineState = "";
    int catIdx, sent, rxBlink, txBlink, lines;
    final Deque<String> busLog = new ArrayDeque<>();

    public TileOrderTerminal() { super(null); }

    @Override protected double watts() { return 0; }

    @Override
    protected void serverTick() {
        if (age % 20 != (int) (pos.toLong() & 15)) return;
        if (rxBlink > 0) rxBlink--;
        if (txBlink > 0) txBlink--;
        if (age % 100 < 20) scanLine();
        boolean on = powered();
        boolean cat = !Catalog.all().isEmpty();
        Catalog.Entry e = picked();
        put("pwr", on); put("catl", on && cat); put("nocatl", on && !cat); put("linel", on && lines > 0); put("nolinel", on && lines == 0);
        put("rxl", on && rxBlink > 0); put("txl", on && txBlink > 0); put("runl", on && lineState.startsWith("RUN"));
        put("g_qty", QTY[ix("s_qty", 5)] * 100 / 16);
        text("d_cat", cat ? cut(cat().toUpperCase(Locale.ROOT), 18) : "NO PRIDE FURNITURE");
        text("d_item", e == null ? "NO CATALOG" : cut(e.name().toUpperCase(Locale.ROOT), 22));
        text("d_qty", "QTY " + QTY[ix("s_qty", 5)] + " SENT " + sent);
        text("d_line", lines == 0 ? (term.ctl < 0 ? "LAND A CONTROL WIRE" : "NO LINE ON " + WireNet.name(term.ctl).toUpperCase(Locale.ROOT)) : cut(lineState, 22));
        text("d_last", lastBuilt.isEmpty() ? "LAST BUILT -" : cut("BUILT " + lastBuilt.toUpperCase(Locale.ROOT).replace('_', ' '), 22));
    }

    /** the assembly line(s) on this terminal's bus */
    void scanLine() {
        lines = 0;
        try {
            for (BlockPos q : Sig10.peers(world, pos))
                if (world.getTileEntity(q) instanceof TileAssemblyLine l) {
                    lines++;
                    lineState = (l.running() ? "RUN " : "STOP ") + l.line.size() + " ON " + l.queued() + " BOOK";
                }
        } catch (RuntimeException ignored) {}
    }

    int ix(String id, int n) { return Math.floorMod(ctl.get(id), n); }
    List<String> cats() { return Catalog.categories(); }
    String cat() { List<String> c = cats(); return c.isEmpty() ? "" : c.get(Math.floorMod(catIdx, c.size())); }
    List<Catalog.Entry> inCat() { return Catalog.in(cat().isEmpty() ? null : cat()); }
    Catalog.Entry picked() { Catalog.Entry e = Catalog.get(pick); if (e != null) return e; List<Catalog.Entry> l = inCat(); return l.isEmpty() ? null : l.get(0); }
    void step(int d) {
        List<Catalog.Entry> l = inCat();
        if (l.isEmpty()) return;
        int i = 0;
        for (int k = 0; k < l.size(); k++) if (l.get(k).id.equals(pick)) i = k;
        pick = l.get(Math.floorMod(i + d, l.size())).id;
    }

    int send(Sig10.S s, String arg) {
        int n = Sig10.raise(world, pos, wiredName(), s, arg, ix("s_tx", 8) + 1);
        txBlink = 3;
        log("TX " + s + (arg.isEmpty() ? "" : " " + arg) + " -> " + n);
        return n;
    }

    void log(String s) { busLog.addFirst(com.dogpound.railmap.alarm.Recorder.clock(world, world.getTotalWorldTime()) + " " + s); while (busLog.size() > 20) busLog.removeLast(); }

    @Override
    public String onSignal(World w, BlockPos from, String fromName, Sig10.S s, String arg) {
        if (!powered()) return null;
        rxBlink = 3;
        log("RX " + s + (arg.isEmpty() ? "" : " " + arg) + " from " + fromName);
        if (s == Sig10.S.JOB_DONE && w.getTileEntity(from) instanceof TileAssemblyLine) { lastBuilt = arg; PackSounds.play(world, pos, "ui.beep_ok", 0.4f, 1.4f); return "shown"; }
        return s == Sig10.S.FAULT ? "shown" : null;
    }

    @Override
    protected String push(String id, EntityPlayer p) {
        if (id.startsWith("pick") && id.length() > 4) {
            try { List<Catalog.Entry> l = inCat(); int i = Integer.parseInt(id.substring(4)); if (i >= 0 && i < l.size()) { pick = l.get(i).id; return "§b" + l.get(i).name(); } } catch (NumberFormatException ignored) {}
            return "§7?";
        }
        if (id.startsWith("cat") && id.length() > 3 && Character.isDigit(id.charAt(3))) { catIdx = Integer.parseInt(id.substring(3)); pick = ""; step(0); return "§b" + cat(); }
        switch (id) {
            case "catprev": case "catnext":
                if (cats().isEmpty()) return "§c" + Catalog.why();
                catIdx = Math.floorMod(catIdx + (id.equals("catnext") ? 1 : -1), cats().size()); pick = ""; step(0);
                return "§b" + cat();
            case "prev": case "next": { if (inCat().isEmpty()) return "§c" + Catalog.why(); step(id.equals("next") ? 1 : -1); Catalog.Entry e = picked(); return e == null ? "" : "§b" + e.name(); }
            case "send": {
                Catalog.Entry e = picked();
                if (e == null) return "§c" + Catalog.why();
                if (term.ctl < 0) return "§cNo control wire landed - right-click the terminal with Instrument Wire (the line's colour)";
                int q = QTY[ix("s_qty", 5)];
                int n = send(Sig10.S.ORDER, Sig10.order(e.id, q));
                scanLine();
                if (lines == 0) return "§cSent, but no Furniture Assembly Line is on the " + WireNet.name(term.ctl) + " bus";
                sent += q; lastSent = q + " x " + e.name();
                PackSounds.play(world, pos, "ui.beep_ok", 0.5f, 1.2f);
                return "§aORDER " + q + " x " + e.name() + " sent (" + n + " took it)";
            }
            case "cancel": return send(Sig10.S.ORDER, "cancel") > 0 ? "§7Cancel sent" : "§cNobody on the bus";
            case "linerun": return "§aLINE RUN sent to " + send(Sig10.S.START, "") + " machines";
            case "linestop": return "§eLINE STOP sent to " + send(Sig10.S.STOP, "") + " machines";
            default: return null;
        }
    }

    @Override
    public NBTTagCompound screen(EntityPlayer p, int page) {
        Pg s = new Pg("Furniture Order Entry " + tag(), (lines > 0 ? "§a" + lineState : "§cno line on the bus") + " §f· sent " + sent, page, "CATALOG", "LINE", "BUS LOG");
        Catalog.Entry e = picked();
        switch (page) {
            case 1 -> {
                for (BlockPos q : Sig10.peers(world, pos)) {
                    TileEntity t = world.getTileEntity(q);
                    if (t instanceof TileAssemblyLine l) {
                        s.line("§f" + l.wiredName() + " §7- " + l.gearState());
                        for (String[] o : l.queue) { Catalog.Entry x = Catalog.get(o[0]); s.line("  §f" + o[1] + " x " + (x == null ? o[0] : x.name()) + " §7from " + o[2]); }
                    }
                }
                if (lines == 0) s.line("§7No Furniture Assembly Line on this terminal's bus. Land the same Instrument Wire colour on both and run the wire between them.");
                s.line("§7Last sent: §f" + (lastSent.isEmpty() ? "-" : lastSent) + " §7· last built: §f" + (lastBuilt.isEmpty() ? "-" : lastBuilt));
                s.button("linerun", "LINE RUN", Pg.GREEN).button("linestop", "LINE STOP", Pg.AMBER).button("cancel", "CANCEL LAST", Pg.GREY);
            }
            case 2 -> { for (String l : busLog) s.line("§7" + l); if (busLog.isEmpty()) s.line("§8(no signals yet)"); }
            default -> {
                if (Catalog.all().isEmpty()) { s.line("§c" + Catalog.why()); break; }
                List<String> cs = cats();
                for (int i = 0; i < cs.size(); i++) s.button("cat" + i, cs.get(i).toUpperCase(Locale.ROOT), cs.get(i).equals(cat()) ? Pg.GREEN : Pg.GREY);
                List<Catalog.Entry> l = inCat();
                for (int i = 0; i < l.size() && i < 36; i++) s.button("pick" + i, cut(l.get(i).name().toUpperCase(Locale.ROOT), 18), e != null && l.get(i).id.equals(e.id) ? Pg.BLUE : Pg.PURPLE);
                if (e != null) { s.line("§f" + e.name() + " §7(" + e.category + ")"); s.line("§7Parts: §f" + e.needs.toString().replace("[", "").replace("]", "")); }
                s.button("s_qty", "QTY " + QTY[ix("s_qty", 5)], Pg.PURPLE).button("send", "SEND ORDER", Pg.GREEN);
            }
        }
        return s.build();
    }

    @Override public String wiredName() { return "Furniture Order Terminal " + tag(); }
    @Override public String gearState() { return !powered() ? term.status() : lines == 0 ? "no assembly line on the bus" : lineState + " · sent " + sent; }
    @Override public void gearInfo(Map<String, Object> m) { m.put("sent", sent); m.put("lastBuilt", lastBuilt); m.put("line", lineState); }

    @Override protected void second() {}

    @Override
    protected void store(NBTTagCompound t) {
        t.setString("pick", pick); t.setString("lastBuilt", lastBuilt); t.setString("lastSent", lastSent); t.setInteger("catIdx", catIdx); t.setInteger("sent", sent);
    }

    @Override
    protected void restore(NBTTagCompound t) {
        pick = t.getString("pick"); lastBuilt = t.getString("lastBuilt"); lastSent = t.getString("lastSent"); catIdx = t.getInteger("catIdx"); sent = t.getInteger("sent");
    }

    static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }
}
