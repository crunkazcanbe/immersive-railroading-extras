package com.dogpound.railmap.dcs7;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import com.dogpound.railmap.alarm.Recorder;
import com.dogpound.railmap.factory.machine.IndustryData;
import com.dogpound.railmap.factory.machine.MachineType;
import com.dogpound.railmap.factory.machine.TileMachine;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.*;

/**
 * Robot Teach Pendant (batch 7 E #105): the Robotic Welding Cell's hand-held pendant on its cable (12 blocks). Sneak +
 * right-click the cell's controller to plug it in; right-click to use it.
 * <ul>
 *   <li>MODE T1 (reduced speed, the cell is held - nobody runs AUTO while someone teaches inside), T2 (full speed,
 *   still held), AUTO (the pendant lets go; the cell runs its taught path);</li>
 *   <li>JOG: hold J1..J6 ± (JOINT frame) or X / Y / Z ± (WORLD frame, the arm's inverse kinematics) - the keys only move
 *   while held, like the enabling switch; FINE INC moves one small step a click;</li>
 *   <li>POINTS: RECORD (an air move) / RECORD WELD (the arc is ON for the move to this point), TOUCH UP, DELETE, GOTO,
 *   CLEAR; the screen shows the torch position and how far it is from the seam;</li>
 *   <li>PROGRAM: PLATE / FRAME / SHAFT seam; the path's seam coverage, how far the torch strays, the cycle time and a
 *   verdict; UPLOAD writes it into the cell (its parts then carry that weld accuracy - the Machine Vision Inspection
 *   Station measures it), CLEAR CELL goes back to the cell's built-in programs.</li>
 * </ul>
 */
public class ItemTeachPendant extends Item {
    static final String[] MODES = {"T1", "T2", "AUTO"}, FRAMES = {"JOINT", "WORLD"};
    static final int CABLE = 12;

    public ItemTeachPendant() {
        setRegistryName(RailMap.MODID, "teach_pendant");
        setTranslationKey(RailMap.MODID + ".teach_pendant");
        setCreativeTab(RailMapTab.INSTANCE);
        setMaxStackSize(1);
    }

    static NBTTagCompound tag(ItemStack s) { if (!s.hasTagCompound()) s.setTagCompound(new NBTTagCompound()); return s.getTagCompound(); }

    @Override
    public EnumActionResult onItemUse(EntityPlayer p, World w, BlockPos pos, EnumHand hand, EnumFacing f, float hx, float hy, float hz) {
        if (!p.isSneaking()) return EnumActionResult.PASS;
        if (w.isRemote) return EnumActionResult.SUCCESS;
        BlockPos c = w.getTileEntity(pos) instanceof TileMachine ? pos : IndustryData.get(w).owner(pos);
        if (c == null || !(w.getTileEntity(c) instanceof TileMachine m) || m.type() != MachineType.WELDING_CELL) {
            p.sendStatusMessage(new TextComponentString("§7Plug the pendant into a Robotic Welding Cell (sneak + right-click it)"), true);
            return EnumActionResult.SUCCESS;
        }
        tag(p.getHeldItem(hand)).setLong("cell", c.toLong());
        p.sendStatusMessage(new TextComponentString("§aPendant plugged into the welding cell at " + c.getX() + "," + c.getY() + "," + c.getZ() + " - right-click to teach"), true);
        Recorder.event(w, "Teach pendant plugged into the welding cell at " + c.getX() + "," + c.getZ() + " by " + p.getName());
        return EnumActionResult.SUCCESS;
    }

    @Override
    public ActionResult<ItemStack> onItemRightClick(World w, EntityPlayer p, EnumHand hand) {
        ItemStack s = p.getHeldItem(hand);
        if (!w.isRemote && p instanceof EntityPlayerMP mp) {
            long c = tag(s).getLong("cell");
            if (c == 0) p.sendStatusMessage(new TextComponentString("§7Not plugged in - sneak + right-click a Robotic Welding Cell's controller"), true);
            else PacketDcs7.openPendant(mp, BlockPos.fromLong(c), new Screen(mp));
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, s);
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> tip, ITooltipFlag flag) {
        NBTTagCompound t = s.getTagCompound();
        tip.add("§7Sneak + right-click a Robotic Welding Cell to plug in; right-click to teach");
        if (t != null && t.getLong("cell") != 0) { BlockPos c = BlockPos.fromLong(t.getLong("cell")); tip.add("§bCell " + c.getX() + "," + c.getY() + "," + c.getZ() + " · " + MODES[t.getInteger("mode") % 3] + " · " + t.getTagList("pts", 10).tagCount() + " points"); }
    }

    /** the pendant in the player's hand as a screen (null when they put it away) */
    static PacketDcs7.Screen screenFor(EntityPlayer p) {
        ItemStack s = held(p);
        return s.isEmpty() ? null : new Screen(p);
    }

    static ItemStack held(EntityPlayer p) {
        for (EnumHand h : EnumHand.values()) if (p.getHeldItem(h).getItem() instanceof ItemTeachPendant) return p.getHeldItem(h);
        return ItemStack.EMPTY;
    }

    static double[] joints(NBTTagCompound t) {
        int[] a = t.getIntArray("j");
        double[] j = new double[6];
        for (int i = 0; i < 6 && i < a.length; i++) j[i] = a[i] / 1000.0;
        return j;
    }
    static void joints(NBTTagCompound t, double[] j) { int[] a = new int[6]; for (int i = 0; i < 6; i++) a[i] = (int) Math.round(j[i] * 1000); t.setIntArray("j", a); }

    static List<Robot.Pt> points(NBTTagCompound t) {
        List<Robot.Pt> l = new ArrayList<>();
        NBTTagList pl = t.getTagList("pts", 10);
        for (int i = 0; i < pl.tagCount(); i++) { NBTTagCompound c = pl.getCompoundTagAt(i); int[] a = c.getIntArray("j"); double[] j = new double[6]; for (int k = 0; k < 6 && k < a.length; k++) j[k] = a[k] / 1000.0; l.add(new Robot.Pt(j, c.getBoolean("w"))); }
        return l;
    }
    static NBTTagCompound pt(double[] j, boolean weld) { NBTTagCompound c = new NBTTagCompound(); int[] a = new int[6]; for (int i = 0; i < 6; i++) a[i] = (int) Math.round(j[i] * 1000); c.setIntArray("j", a); c.setBoolean("w", weld); return c; }

    /** the pendant's pages and keys */
    static final class Screen implements PacketDcs7.Screen {
        final EntityPlayer p;
        Screen(EntityPlayer p) { this.p = p; }

        TileMachine cell(NBTTagCompound t) {
            long c = t.getLong("cell");
            if (c == 0) return null;
            BlockPos b = BlockPos.fromLong(c);
            if (p.getDistanceSq(b) > CABLE * CABLE || !p.world.isBlockLoaded(b)) return null;
            return p.world.getTileEntity(b) instanceof TileMachine m && m.formed() && m.type() == MachineType.WELDING_CELL ? m : null;
        }

        /** why the pendant is dead (empty = it works) */
        String dead(TileMachine m) {
            if (m == null) return "NO CELL - cable is " + CABLE + " blocks; plug it into a commissioned welding cell";
            if (m.burnt) return "CELL BURNT OUT - screwdriver on its controller";
            if (!m.dcsSupplyOk()) return "CELL HAS NO SUPPLY (480 V at its Power Inlet)";
            return "";
        }

        @Override
        public NBTTagCompound screen(EntityPlayer pl, int page) {
            ItemStack s = held(p);
            NBTTagCompound t = tag(s);
            TileMachine m = cell(t);
            String dd = dead(m);
            int mode = t.getInteger("mode") % 3;
            if (dd.isEmpty() && mode < 2) m.teachUntil = p.world.getTotalWorldTime() + 40;   // T1 / T2: the pendant holds the cell
            double[] j = joints(t), tcp = Robot.fk(j);
            int prog = t.getInteger("prog") % 3, ov = t.hasKey("ov") ? t.getInteger("ov") : 25;
            List<Robot.Pt> pts = points(t);
            Pg g = new Pg("Teach Pendant", (dd.isEmpty() ? "§a" : "§c") + MODES[mode] + " " + FRAMES[t.getInteger("frame") % 2] + " " + ov + "%", page, "JOG", "POINTS", "PROGRAM");
            if (!dd.isEmpty()) g.line("§c" + dd);
            double[][] seam = Robot.seam(prog);
            double sd = Robot.polyDist(tcp, seam);
            switch (page) {
                case 1 -> {
                    int sel = t.getInteger("sel");
                    g.line("§7" + pts.size() + " points (max 24). §fW§7 = the arc is on for the move to that point.");
                    for (int i = 0; i < pts.size(); i++) {
                        double[] q = Robot.fk(pts.get(i).j);
                        g.line((i == sel ? "§e> " : "§7  ") + "P" + (i + 1) + (pts.get(i).weld ? " §cW§7" : "  ") + String.format(Locale.ROOT, "  X %5.0f Y %5.0f Z %5.0f  §8seam %.1f mm", q[0], q[1], q[2], Robot.polyDist(q, seam)));
                    }
                    g.button("rec", "RECORD", Pg.GREEN).button("recw", "RECORD WELD", Pg.RED).button("touch", "TOUCH UP", Pg.AMBER).button("del", "DELETE", Pg.RED).button("goto", "GOTO", Pg.BLUE)
                            .button("selu", "SELECT UP", Pg.GREY).button("seld", "SELECT DN", Pg.GREY).button("clear", "CLEAR ALL", Pg.RED);
                }
                case 2 -> {
                    Robot.Eval e = Robot.eval(pts, prog, 100);
                    g.line("§7Seam: §f" + Robot.SEAMS[prog] + "  §7points §f" + pts.size() + "  §7weld moves §f" + e.welds + String.format(Locale.ROOT, " §7(%.0f mm of arc)", e.weldMm));
                    g.line(String.format(Locale.ROOT, "§7Coverage §f%.0f %%  §7torch strays §fmean %.1f mm, max %.1f mm", e.coverage * 100, e.mean, e.max));
                    g.line(String.format(Locale.ROOT, "§7Cycle §f%d ticks (%.1f s)  §7built-in %s program: §f%d ticks", e.ticks, e.ticks / 20.0, Robot.SEAMS[prog], new int[]{80, 120, 60}[prog]));
                    g.line(String.format(Locale.ROOT, "§7Parts will measure ±%.2f mm (bias %.2f mm)  §7verdict %s%s", e.sigma, e.bias, e.verdict().startsWith("GOOD") ? "§a" : e.verdict().startsWith("MARG") ? "§e" : "§c", e.verdict()));
                    if (m != null) g.line("§7Cell now runs: §f" + (m.taughtTicks > 0 ? "TAUGHT \"" + m.taughtName + "\" " + m.taughtPts + " pts, " + m.taughtTicks + " ticks" : "its built-in program") + "  §7" + DcsTile.state(m) + (m.planFault().isEmpty() ? "" : " §e" + m.planFault()));
                    g.bar("COVERAGE", e.coverage * 100, 100, e.coverage >= 0.95 ? Pg.GREEN : Pg.AMBER, String.format(Locale.ROOT, "%.0f %%", e.coverage * 100));
                    g.bar("STRAY", Math.min(20, e.mean), 20, e.mean <= 2 ? Pg.GREEN : Pg.RED, String.format(Locale.ROOT, "%.1f mm", e.mean));
                    g.button("prog", "SEAM " + Robot.SEAMS[(prog + 1) % 3], Pg.PURPLE).button("upload", "UPLOAD", Pg.GREEN).button("unteach", "CLEAR CELL", Pg.RED).button("demo", "AUTO-POINTS", Pg.GREY);
                }
                default -> {
                    g.line(String.format(Locale.ROOT, "§7J1 §f%7.1f  §7J2 §f%7.1f  §7J3 §f%7.1f  §7J4 §f%7.1f  §7J5 §f%7.1f  §7J6 §f%7.1f", j[0], j[1], j[2], j[3], j[4], j[5]));
                    g.line(String.format(Locale.ROOT, "§7TCP  X §f%.1f  §7Y §f%.1f  §7Z §f%.1f mm   §7to the %s seam §f%.1f mm", tcp[0], tcp[1], tcp[2], Robot.SEAMS[prog], sd));
                    double[] nextV = seam[Math.min(seam.length - 1, countWeldEnds(pts))];
                    g.line(String.format(Locale.ROOT, "§7next seam vertex X %.0f Y %.0f Z %.0f  §8(dX %+.0f dY %+.0f dZ %+.0f)", nextV[0], nextV[1], nextV[2], nextV[0] - tcp[0], nextV[1] - tcp[1], nextV[2] - tcp[2]));
                    g.line("§8Hold a jog key: it moves while held (the enabling switch). SHIFT/right-click = one FINE step.");
                    boolean world = t.getInteger("frame") % 2 == 1;
                    if (world) for (String a : new String[]{"x", "y", "z"}) g.button("hold:" + a + "+", a.toUpperCase(Locale.ROOT) + " +", Pg.CYAN).button("hold:" + a + "-", a.toUpperCase(Locale.ROOT) + " -", Pg.BLUE);
                    else for (int i = 0; i < 6; i++) g.button("hold:j" + i + "+", "J" + (i + 1) + " +", Pg.CYAN).button("hold:j" + i + "-", "J" + (i + 1) + " -", Pg.BLUE);
                    g.button("frame", "FRAME " + FRAMES[(t.getInteger("frame") + 1) % 2], Pg.PURPLE).button("mode", "MODE " + MODES[(mode + 1) % 3], Pg.AMBER).button("ov", "OVERRIDE " + (ov >= 100 ? 10 : ov < 25 ? 25 : ov < 50 ? 50 : 100) + "%", Pg.GREY).button("home", "HOME", Pg.GREY);
                }
            }
            return g.build();
        }

        static int countWeldEnds(List<Robot.Pt> pts) { int n = 0; for (Robot.Pt q : pts) if (q.weld) n++; return n == 0 && !pts.isEmpty() ? 0 : n; }

        @Override
        public String screenAction(EntityPlayer pl, int page, String a) {
            ItemStack s = held(p);
            if (s.isEmpty()) return "§7Hold the pendant";
            NBTTagCompound t = tag(s);
            TileMachine m = cell(t);
            String dd = dead(m);
            if (!dd.isEmpty() && !a.equals("mode")) return "§c" + dd;
            int mode = t.getInteger("mode") % 3, ov = t.hasKey("ov") ? t.getInteger("ov") : 25;
            boolean fine = a.startsWith("alt:hold:");
            if (a.startsWith("alt:")) a = a.substring(4);
            if (a.startsWith("rel:")) return null;
            if (a.startsWith("hold:")) {
                if (mode == 2) return "§cAUTO - switch to T1 / T2 to jog";
                double[] j = joints(t);
                char ax = a.charAt(5);
                boolean plus = a.endsWith("+");
                double scale = (mode == 0 ? 0.25 : 1.0) * Math.max(10, ov) / 100.0 * (fine ? 0.1 : 1);
                if (ax == 'j') {
                    int i = a.charAt(6) - '0';
                    j[i] = Math.max(Robot.LIM[i][0], Math.min(Robot.LIM[i][1], j[i] + (plus ? 1 : -1) * 4.0 * scale));
                } else {
                    double[] tcp = Robot.fk(j);
                    tcp["xyz".indexOf(ax)] += (plus ? 1 : -1) * 40.0 * scale;
                    double[] n = Robot.ik(tcp, j);
                    if (n == null) return "§cOUT OF REACH / joint limit";
                    j = n;
                }
                joints(t, j);
                if (p.world.rand.nextInt(3) == 0) com.dogpound.railmap.sound.PackSounds.play(p.world, m.getPos(), "machine.servo", 0.4f, 1.2f);
                return null;
            }
            List<Robot.Pt> pts = points(t);
            NBTTagList pl2 = t.getTagList("pts", 10);
            int sel = t.getInteger("sel");
            switch (a) {
                case "mode": t.setInteger("mode", (mode + 1) % 3); Recorder.event(p.world, "Teach pendant " + MODES[(mode + 1) % 3] + " by " + p.getName()); return "§e" + MODES[(mode + 1) % 3] + ((mode + 1) % 3 == 2 ? " - the cell is released to run" : " - the cell is held");
                case "frame": t.setInteger("frame", (t.getInteger("frame") + 1) % 2); return "§eJog frame " + FRAMES[t.getInteger("frame")];
                case "ov": t.setInteger("ov", ov >= 100 ? 10 : ov < 25 ? 25 : ov < 50 ? 50 : 100); return "§eOverride " + t.getInteger("ov") + " %";
                case "home": if (mode == 2) return "§cAUTO"; joints(t, new double[6]); return "§eHOME";
                case "rec": case "recw": {
                    if (mode == 2) return "§cRecord in T1 / T2";
                    if (pl2.tagCount() >= 24) return "§c24 points max";
                    pl2.appendTag(pt(joints(t), a.equals("recw")));
                    t.setTag("pts", pl2); t.setInteger("sel", pl2.tagCount() - 1);
                    return "§aP" + pl2.tagCount() + (a.equals("recw") ? " WELD" : "") + " recorded";
                }
                case "touch": if (sel >= pl2.tagCount()) return "§7No point selected"; { boolean w = pl2.getCompoundTagAt(sel).getBoolean("w"); pl2.set(sel, pt(joints(t), w)); } return "§eP" + (sel + 1) + " touched up";
                case "del": if (sel >= pl2.tagCount()) return "§7No point selected"; pl2.removeTag(sel); t.setInteger("sel", Math.max(0, sel - 1)); return "§eP" + (sel + 1) + " deleted";
                case "goto": if (sel >= pts.size()) return "§7No point selected"; if (mode == 2) return "§cAUTO"; joints(t, pts.get(sel).j.clone()); return "§eAt P" + (sel + 1);
                case "selu": t.setInteger("sel", Math.max(0, sel - 1)); return null;
                case "seld": t.setInteger("sel", Math.min(Math.max(0, pl2.tagCount() - 1), sel + 1)); return null;
                case "clear": t.setTag("pts", new NBTTagList()); t.setInteger("sel", 0); return "§ePoints cleared";
                case "prog": t.setInteger("prog", (t.getInteger("prog") + 1) % 3); return "§eSeam " + Robot.SEAMS[t.getInteger("prog")];
                case "demo": {                                                         // the pendant's "point wizard": approach, the seam vertices as welds, retract
                    int prog = t.getInteger("prog") % 3;
                    double[][] seam = Robot.seam(prog);
                    NBTTagList l = new NBTTagList();
                    double[] j = new double[6];
                    double[] above = seam[0].clone(); above[2] += 150;
                    double[] q = Robot.ik(above, j); if (q != null) l.appendTag(pt(q, false));
                    for (int i = 0; i < seam.length; i++) { double[] r = Robot.ik(seam[i], j); if (r == null) return "§cSeam out of reach?"; l.appendTag(pt(r, i > 0)); }
                    double[] up = seam[seam.length - 1].clone(); up[2] += 150;
                    q = Robot.ik(up, j); if (q != null) l.appendTag(pt(q, false));
                    t.setTag("pts", l);
                    return "§eWizard path for the " + Robot.SEAMS[prog] + " seam: " + l.tagCount() + " points - check it, then UPLOAD";
                }
                case "upload": {
                    if (mode == 2) return "§cUpload in T1 / T2";
                    if (m.planRunning()) return "§cStop the cell first";
                    int prog = t.getInteger("prog") % 3;
                    Robot.Eval e = Robot.eval(pts, prog, 100);
                    if (!e.ok()) return "§cThe path has no weld moves (RECORD WELD)";
                    m.planSet("program", prog);
                    m.teach(e.ticks, (float) e.sigma, (float) e.bias, pts.size(), Robot.SEAMS[prog] + "-" + pts.size());
                    Recorder.event(p.world, String.format(Locale.ROOT, "Welding cell %d,%d: taught %s path uploaded by %s (%d pts, %d ticks, coverage %.0f%%, stray %.1f mm - %s)",
                            m.getPos().getX(), m.getPos().getZ(), Robot.SEAMS[prog], p.getName(), pts.size(), e.ticks, e.coverage * 100, e.mean, e.verdict()));
                    return "§aUploaded: " + e.ticks + " ticks a part, " + e.verdict() + " - switch the pendant to AUTO and START the cell";
                }
                case "unteach": { if (m.planRunning()) return "§cStop the cell first"; m.teach(0, 0, 0, 0, ""); Recorder.event(p.world, "Welding cell " + m.getPos().getX() + "," + m.getPos().getZ() + ": taught path cleared by " + p.getName()); return "§eCell back on its built-in programs"; }
                default: return null;
            }
        }
    }
}
