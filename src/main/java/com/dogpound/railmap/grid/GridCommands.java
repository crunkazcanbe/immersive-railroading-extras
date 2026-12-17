package com.dogpound.railmap.grid;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.List;
import java.util.Locale;

/**
 * /irextras grid ... - inspection and test commands for protection and grid automation (her ChatGPT list section 6):
 *   study x y z [earth]      protection study of a fault there (who trips first, margins, ratings)
 *   inject x y z            secondary-injection test of an IED
 *   log x y z               maintenance history of one part
 *   pq x y z                power quality of the network there
 *   permits                 the live permits to work
 *   fault x y z earth|short (op) put a real fault there - earth = insulation breakdown, short = short circuit now
 *   insul x y z <percent>   (op) set a part's insulation condition (ageing tests)
 *   ied x y z <key> <value> (op) set an IED setting directly (tests)
 */
public final class GridCommands {
    private GridCommands() {}

    static void say(ICommandSender s, String m) { s.sendMessage(new TextComponentString(m)); }

    private static BlockPos at(ICommandSender s, String[] a, int i) {
        try { return CommandBase.parseBlockPos(s, a, i, false); } catch (Exception e) { return null; }
    }

    /** true = handled */
    public static boolean run(World w, ICommandSender s, String[] a) {
        if (a.length < 2) return false;
        String c = a[1].toLowerCase(Locale.ROOT);
        GridData d = GridData.get(w);
        boolean op = s.canUseCommand(2, "irextras");
        switch (c) {
            case "help":
                say(s, "§b/irextras grid§7 study|inject|log|pq <x y z> · permits · (op) fault <x y z> earth|short · insul <x y z> <%> · ied <x y z> <key> <value> · set · press · fill");
                return true;
            case "audit": {   // 12-12 Requested: every cable end lands in a port - list dead ends / loose runs within r blocks
                int r = a.length > 2 ? Integer.parseInt(a[2]) : 48;
                BlockPos ctr = s.getPosition();
                int wires = 0, cables = 0, bad = 0, fronts = 0;
                StringBuilder out = new StringBuilder();
                for (BlockPos q : BlockPos.getAllInBoxMutable(ctr.add(-r, -6, -r), ctr.add(r, 6, r))) {
                    net.minecraft.tileentity.TileEntity t = w.getTileEntity(q);
                    int n = 0; String what = null;
                    if (t instanceof com.dogpound.railmap.wire.TileWire tw) {
                        if (tw.breakout()) continue;
                        wires++;
                        for (net.minecraft.util.EnumFacing f : net.minecraft.util.EnumFacing.HORIZONTALS) if (com.dogpound.railmap.wire.WireNet.joins(w, q, f, tw)) n++;
                        if (com.dogpound.railmap.wire.WireNet.joinsUp(w, tw)) n++;
                        if (tw.trunk()) for (BlockPos v : new BlockPos[]{q.up(), q.down()}) if (w.getTileEntity(v) instanceof com.dogpound.railmap.wire.TileWire o && o.trunk()) n++;
                        if (n < 2) what = tw.trunk() ? "trunk" : tw.bundled() ? "bundled" : "wire";
                    } else if (w.getBlockState(q).getBlock() instanceof BlockGrid g && g.kind == GridKind.CABLE) {
                        cables++;
                        for (net.minecraft.util.EnumFacing f : net.minecraft.util.EnumFacing.values()) if (BlockGrid.conn(w, q, f)) n++;
                        if (n < 2) what = "power cable";
                    }
                    if (what == null) continue;
                    bad++;
                    String fr = null;                                                     // 12-12b: a dead end against a device's FRONT
                    for (net.minecraft.util.EnumFacing f : net.minecraft.util.EnumFacing.HORIZONTALS)
                        if (com.dogpound.railmap.wire.WireNet.intoFront(w, q.offset(f), f.getOpposite())) fr = w.getBlockState(q.offset(f)).getBlock().getLocalizedName();
                    if (fr != null) { fronts++; what += " into the FRONT of " + fr + " (move it to the back / side)"; }
                    if (bad <= 12) out.append("\n§c").append(what).append(n == 0 ? " on its own" : " dead end").append(" §7at ").append(q.getX()).append(' ').append(q.getY()).append(' ').append(q.getZ());
                }
                say(s, "§bAUDIT§7 " + wires + " wire blocks, " + cables + " power cable blocks: " + (bad == 0 ? "§aevery end lands in a port, none in a front" : "§c" + bad + " ends go nowhere" + (fronts > 0 ? " (" + fronts + " at a device's FRONT)" : "")) + out);
                return true;
            }
            case "gear": {   // 12-11: what mains a single-block device is built for + its 12 V / mains state (showcase wiring)
                BlockPos p = at(s, a, 2);
                if (p == null) { say(s, "gear x y z"); return true; }
                net.minecraft.tileentity.TileEntity t = w.getTileEntity(p);
                String need = "none";
                net.minecraft.util.ResourceLocation rl = w.getBlockState(p).getBlock().getRegistryName();
                com.dogpound.railmap.infra.GearSupply.Spec sp = rl == null ? null : com.dogpound.railmap.infra.GearSupply.of(rl.getPath());
                if (sp != null) need = sp.levels[0].name();
                else if (t != null) {
                    outer:
                    for (Class<?> k = t.getClass(); k != null && k != net.minecraft.tileentity.TileEntity.class; k = k.getSuperclass())
                        for (java.lang.reflect.Field f : k.getDeclaredFields()) {
                            try {
                                f.setAccessible(true);
                                if (f.getType() == com.dogpound.railmap.infra.Supply.class) {
                                    Object o = f.get(t);
                                    if (o == null) continue;
                                    java.lang.reflect.Field b = com.dogpound.railmap.infra.Supply.class.getDeclaredField("built");
                                    b.setAccessible(true);
                                    Elec.Level[] lv = (Elec.Level[]) b.get(o);
                                    if (lv != null && lv.length > 0) { need = lv[0].name(); break outer; }
                                } else if (f.getType() == com.dogpound.railmap.depot.Mains.class) { need = "AC240"; break outer; }
                                else if (f.getType() == com.dogpound.railmap.track.GridFeed.class) { need = "FEED"; break outer; }
                            } catch (ReflectiveOperationException | RuntimeException ignored) { }
                        }
                }
                String v12 = t instanceof com.dogpound.railmap.wire.IWiredGear g ? g.term().status() : "-";
                say(s, "GEAR " + (rl == null ? "?" : rl.getPath()) + " need=" + need + " 12V=" + v12.replace(' ', '_') + " mainsTakes=" + com.dogpound.railmap.infra.MainsGear.takes(w, p));
                return true;
            }
            case "burn": {   // 12-12b (op, testing): burn out the grid machine at x y z - repair it through its door
                BlockPos p = a.length > 4 ? at(s, a, 2) : null;
                if (p == null || !(w.getTileEntity(p) instanceof TileGrid)) { say(s, "§cUsage: /irextras grid burn <x y z> (a grid machine)"); return true; }
                TileGrid.burnOut(w, p, "test burn-out (command)");
                say(s, "§c" + p + " burnt out - open its door, then a screwdriver");
                return true;
            }
            case "net": case "v12": {   // which network a block is on / what 12 V supply the gear at x y z gets (wiring checks)
                BlockPos p = a.length > 4 ? at(s, a, 2) : null;
                if (p == null) { say(s, "§cUsage: /irextras grid net|v12 <x y z>"); return true; }
                if (c.equals("v12")) { com.dogpound.railmap.wire.WireNet.Supply sp = com.dogpound.railmap.wire.WireNet.power(w, p); say(s, "§b12 V at " + p + ": §f" + sp.state + " " + sp.what); return true; }
                GridData.Net n = d.netOf(p);
                say(s, n == null ? "§7No grid network at " + p : "§bNet " + n.id + " at " + p + ": §f" + n.nodes.size() + " nodes, level " + (n.level == null ? "-" : n.level.label) + (n.problem.isEmpty() ? "" : " §c" + n.problem));
                return true;
            }
            case "cablespec": {   // (op) re-spec every cable in a box, like laying it from a spec'd stack: cablespec x1 y1 z1 x2 y2 z2 COPPER:300:MOTOR:LV
                if (!op) { say(s, "§cNeeds op."); return true; }
                BlockPos p1 = a.length > 8 ? at(s, a, 2) : null, p2 = a.length > 8 ? at(s, a, 5) : null;
                if (p1 == null || p2 == null) { say(s, "§cUsage: /irextras grid cablespec <x1 y1 z1> <x2 y2 z2> <MATERIAL:mm2:CORES:INSULATION>"); return true; }
                Elec.Spec sp = Elec.Spec.parse(a[8]);
                if (sp == Elec.Spec.LEGACY && !a[8].equalsIgnoreCase("legacy")) { say(s, "§cBad spec " + a[8] + " (e.g. COPPER:300:MOTOR:LV)"); return true; }
                int n = 0;
                for (BlockPos q : BlockPos.getAllInBox(p1, p2)) {
                    GridData.Node cn = d.node(q);
                    if (cn == null || cn.kind != GridKind.CABLE) continue;
                    cn.spec = sp == Elec.Spec.LEGACY ? "" : sp.key();
                    net.minecraft.block.state.IBlockState st = w.getBlockState(q);
                    if (st.getBlock() instanceof BlockGrid) w.setBlockState(q, BlockGrid.cableState(st, sp), 2);
                    n++;
                }
                d.touch();
                say(s, "§a" + n + " cable(s) now " + (sp == Elec.Spec.LEGACY ? "legacy 95 mm² MV" : sp.key()));
                return true;
            }
            case "permits": {
                List<Permits.Permit> l = Permits.get(w).live();
                say(s, l.isEmpty() ? "§7No permits to work are live" : "§b" + l.size() + " permit(s) live:");
                for (Permits.Permit p : l) say(s, String.format(Locale.ROOT, "§7#%d %s · %s · issued %s · %d isolation points, %d earths, %d parts in the section",
                        p.id, p.holder, p.what, History.clock(p.issued), p.points.size(), p.earths.size(), p.area.size()));
                return true;
            }
            case "study": case "inject": case "log": case "pq": case "fault": case "insul": case "ied": {
                if (a.length < 5) { say(s, "§cUsage: /irextras grid " + c + " <x> <y> <z> ..."); return true; }
                BlockPos p = at(s, a, 2);
                GridData.Node n = p == null ? null : d.node(p);
                if (n == null) { say(s, "§cNo grid part at that position"); return true; }
                switch (c) {
                    case "study": for (String l : Protection.study(w, p, a.length > 5 && a[5].equalsIgnoreCase("earth"))) say(s, l); return true;
                    case "inject": for (String l : Protection.inject(w, p)) say(s, l); return true;
                    case "log":
                        say(s, "§b" + n.kind.label + " " + p.getX() + " " + p.getY() + " " + p.getZ() + "§7 · " + History.counters(n));
                        for (String l : History.recent(n, 30)) say(s, "§f" + l);
                        return true;
                    case "pq": {
                        GridData.Net net = n.kind.control() ? PowerQuality.measured(d, p.toLong()) : d.netOf(p);
                        if (net == null || net.level == null) { say(s, "§7No real network there"); return true; }
                        say(s, String.format(Locale.ROOT, "§bNetwork #%d %s§7 · U %.1f%% · F %.2f Hz · VUF %.2f%% · THDv %.2f%% · THDi %.1f%% · ripple %.2f%% · PF %.2f · S %s · fault level %s %s",
                                net.id, net.level.label, net.puSource * 100, net.level.ac ? net.level.hz * net.hzPu : 0, net.vuf, net.thdV, net.thdI, net.ripple, net.pf, Elec.si(net.sVA, "VA"), Elec.si(net.faultVA, "VA"), net.resonance));
                        return true;
                    }
                    default: break;
                }
                if (!op) { say(s, "§cNeeds op"); return true; }
                if (c.equals("fault")) {
                    boolean earth = a.length <= 5 || !a[5].equalsIgnoreCase("short");
                    GridData.Net net = d.netOf(p);
                    if (earth) { n.insul = 0.2f; n.efault = (byte) (net != null && net.level != null && !net.level.ac && w.rand.nextBoolean() ? 2 : 1); d.touch(); History.log(w, p, "FAULT", "earth fault put here by command"); say(s, "§eEarth fault at " + n.kind.label + " - it acts next second"); }
                    else if (net == null || net.level == null || !net.problem.isEmpty()) say(s, "§7That point is dead - a short there draws nothing");
                    else { boolean t = Protection.clear(w, d, net, p.toLong(), net.isc, false, "short circuit (command)"); Protection.flush(); say(s, t ? "§cShort circuit cleared - see the alarm / log" : "§4Nothing cleared it!"); }
                    return true;
                }
                if (c.equals("insul")) {
                    if (a.length < 6) { say(s, "§cUsage: insul <x y z> <percent>"); return true; }
                    try { n.insul = Math.max(0, Math.min(1, Integer.parseInt(a[5]) / 100f)); if (n.insul >= 0.25f) n.efault = 0; d.touch(); say(s, "§7Insulation " + Math.round(n.insul * 100) + "% (" + Insulation.megohms(n) + ")"); }
                    catch (NumberFormatException e) { say(s, "§cNot a number"); }
                    return true;
                }
                if (a.length < 7) { say(s, "§cUsage: ied <x y z> <key> <value>  (keys: is curve tms hi hid efon efs efd dif h2 uv uvd ov ovd uf of ufd bf dcef aux test)"); return true; }
                try {
                    int v = Integer.parseInt(a[6]);
                    if (a[5].equals("test")) n.st.put("test", v);
                    else if (w.isBlockLoaded(p) && w.getTileEntity(p) instanceof TileGrid t) {
                        GridGear.P q = GridGear.param(a[5]);
                        if (q == null) { say(s, "§cNo setting " + a[5]); return true; }
                        if (q.key.equals("curve")) t.settings().put("curve", Protection.CURVES[Math.max(0, Math.min(4, v))]);
                        else if (q.max == 1 && q.min == 0) t.settings().put(q.key, Boolean.toString(v == 1));
                        else t.settings().put(q.key, Integer.toString(v));
                        GridGear.mirror(t, n);
                    }
                    d.markDirty();
                    say(s, "§7IED " + a[5] + " = " + a[6]);
                } catch (NumberFormatException e) { say(s, "§cNot a number"); }
                return true;
            }
            default: return false;
        }
    }
}
