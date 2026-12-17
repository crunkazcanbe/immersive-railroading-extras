package com.dogpound.railmap.big;

import com.dogpound.railmap.block.BlockOfficePart;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.controls.Layout;
import com.dogpound.railmap.grid.Panel;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.List;

/** full-size machines: build / tear down the footprint, hand clicks on any part to the machine, pick its controls */
public final class Big {
    private Big() {}

    /** true while a machine adds or removes its parts (their own break / neighbour hooks stay quiet) */
    private static boolean busy;

    /** the item for a registry's block: a full-size machine's places only where it fits */
    public static Item item(Block b) { return b instanceof BlockBigMachine ? new ItemBlockBig(b) : new ItemBlock(b).setRegistryName(b.getRegistryName()); }

    /** the footprint blocks that are not free (also the console's two side parts), into `out` */
    public static void free(World w, BlockPos m, EnumFacing f, BigSpec sp, List<BlockPos> out, EntityPlayer placer) {
        for (BigSpec.Cell c : sp.cells) check(w, BigSpec.cell(m, f, c.dx, c.dy, c.dz), out, placer);
        for (BigSpec.Port c : sp.ports) check(w, BigSpec.cell(m, f, c.dx, c.dy, c.dz), out, placer);
        for (BlockPos p : BlockOfficePart.parts(m, f)) check(w, p, out, placer);
    }

    private static void check(World w, BlockPos p, List<BlockPos> out, EntityPlayer placer) {
        if (p.getY() < 0 || p.getY() > 255 || !w.getBlockState(p).getBlock().isReplaceable(w, p)
                || !w.getEntitiesWithinAABB(EntityLivingBase.class, new AxisAlignedBB(p)).isEmpty()) out.add(p);
    }

    public static String blockedMsg(BigSpec sp, BlockPos m, List<BlockPos> in) {
        BlockPos p = in.get(0);
        return String.format("§cThe full-size machine needs %d wide x %d deep x %d high clear (console at the front, the machine behind it) - %d block%s in the way, first at %d %d %d",
                sp.w, sp.d, sp.h, in.size(), in.size() == 1 ? "" : "s", p.getX(), p.getY(), p.getZ());
    }

    /** put the invisible parts in (the space was checked) */
    static void form(World w, BlockPos m, IBlockState s) {
        BigSpec sp = ((BlockBigMachine) s.getBlock()).spec();
        if (sp == null) return;
        formCells(w, m, s.getValue(BlockBigMachine.FACING), sp);
        if (w.getTileEntity(m) instanceof com.dogpound.railmap.wire.IWiredGear g) { g.term().builtAt = w.getTotalWorldTime(); g.gearChanged(); }   // the client plays the assembly
    }

    /** the invisible parts of spec sp around master m facing f (a factory plant's full-size dressing too) */
    public static void formCells(World w, BlockPos m, EnumFacing f, BigSpec sp) {
        IBlockState part = BigRegistry.part.getDefaultState();
        busy = true;
        try {
            for (BigSpec.Cell c : sp.cells) {
                BlockPos p = BigSpec.cell(m, f, c.dx, c.dy, c.dz);
                if (!w.getBlockState(p).getBlock().isReplaceable(w, p)) continue;
                w.setBlockState(p, part, 2);
                if (w.getTileEntity(p) instanceof TileBigPart t) {
                    AxisAlignedBB[] b = new AxisAlignedBB[c.boxes.length];
                    for (int i = 0; i < b.length; i++) b[i] = BigSpec.box(f, c.boxes[i]);
                    t.init(m, b);
                }
            }
            for (BigSpec.Port c : sp.ports) {                                  // the dedicated ports: real blocks in its wall
                BlockPos p = BigSpec.cell(m, f, c.dx, c.dy, c.dz);
                IBlockState cur = w.getBlockState(p);
                if (!cur.getBlock().isReplaceable(w, p) && cur.getBlock() != BigRegistry.part) continue;
                BlockBigPort b = c.kind.equals("ctl") ? BigRegistry.portCtl : BigRegistry.portPwr;
                w.setBlockState(p, b.getDefaultState().withProperty(BlockBigPort.FACING, BigSpec.turn(c.face, f)), 3);
                if (w.getTileEntity(p) instanceof TileBigPort t) { t.initPort(m, c.kind.equals("ctl") ? "LV12" : !c.lv.isEmpty() ? c.lv : sp.level); t.kind = c.kind; }
            }
        } finally { busy = false; }
    }

    /** the spec of the full-size machine whose master is at p: a formed BlockBigMachine or an expanded factory plant (null: none) */
    public static BigSpec specAt(World w, BlockPos p) {
        BigSpec sp = formedSpec(w, p);
        if (sp != null) return sp;
        return w.getTileEntity(p) instanceof com.dogpound.railmap.factory.machine.TileMachine tm && tm.bigExpanded() ? tm.bigSpec() : null;
    }

    /** the facing of the full-size machine at p (specAt non-null) */
    public static EnumFacing facingAt(World w, BlockPos p) {
        if (w.getTileEntity(p) instanceof com.dogpound.railmap.factory.machine.TileMachine tm && tm.bigExpanded()) return tm.bigFacing();
        return w.getBlockState(p).getValue(BlockBigMachine.FACING);
    }

    /** the 12 V terminal of the full-size machine at m (wired gear or an expanded factory plant), null: none */
    public static com.dogpound.railmap.wire.Terminal termAt(World w, BlockPos m) {
        net.minecraft.tileentity.TileEntity t = w.getTileEntity(m);
        if (t instanceof com.dogpound.railmap.wire.IWiredGear g) return g.term();
        return t instanceof com.dogpound.railmap.factory.machine.TileMachine tm && tm.bigExpanded() ? tm.bigTerm() : null;
    }

    /** the spec of the formed full-size machine whose master is at p (null: none / compact / not a big machine) */
    public static BigSpec formedSpec(World w, BlockPos p) {
        IBlockState s = w.getBlockState(p);
        return BlockBigMachine.formed(s) ? ((BlockBigMachine) s.getBlock()).spec() : null;
    }

    /** take the parts out (the master is going or turning compact) */
    static void unform(World w, BlockPos m, IBlockState s) {
        BigSpec sp = ((BlockBigMachine) s.getBlock()).spec();
        if (sp != null) removeCells(w, m, s.getValue(BlockBigMachine.FACING), sp);
    }

    /** take out the invisible parts of spec sp that belong to master m */
    public static void removeCells(World w, BlockPos m, EnumFacing f, BigSpec sp) {
        busy = true;
        try {
            for (BigSpec.Cell c : sp.cells) {
                BlockPos p = BigSpec.cell(m, f, c.dx, c.dy, c.dz);
                if (w.getTileEntity(p) instanceof TileBigPart t && m.equals(t.master())) w.setBlockState(p, Blocks.AIR.getDefaultState(), 3);
            }
            for (BigSpec.Port c : sp.ports) {
                BlockPos p = BigSpec.cell(m, f, c.dx, c.dy, c.dz);
                if (w.getTileEntity(p) instanceof TileBigPort t && m.equals(t.master())) w.setBlockState(p, Blocks.AIR.getDefaultState(), 3);
            }
        } finally { busy = false; }
    }

    /** a part was broken: the whole machine goes (dropping itself and what is in its bins) */
    static void partBroken(World w, BlockPos p, boolean drop) {
        if (busy) return;
        TileBigPart t = BlockBigPart.tile(w, p);
        BlockPos m = t == null ? null : t.master();
        if (m != null && w.getBlockState(m).getBlock() instanceof BlockBigMachine) w.destroyBlock(m, drop);
        else if (m != null && w.getTileEntity(m) instanceof com.dogpound.railmap.factory.machine.TileMachine tm && tm.bigExpanded())
            tm.bigCollapse("a part of its full-size frame was broken");      // a factory plant: back to its bare controller, nothing dropped
    }

    /**
     * Where a supply may touch the machine at m (requested feature): the six faces of its controller first, then every outside face of its
     * full-size frame. Each entry = the neighbouring block and the face of it that is touched.
     */
    public static List<java.util.Map.Entry<BlockPos, EnumFacing>> feedPoints(World w, BlockPos m) {
        List<java.util.Map.Entry<BlockPos, EnumFacing>> out = new java.util.ArrayList<>();
        EnumFacing front = com.dogpound.railmap.wire.WireNet.front(w, m);              // 12-12b: no supply in through its front
        for (EnumFacing f : EnumFacing.values()) if (f != front) out.add(new java.util.AbstractMap.SimpleEntry<>(m.offset(f), f.getOpposite()));
        IBlockState s = w.getBlockState(m);
        List<BlockPos> body = new java.util.ArrayList<>();
        BigSpec sp = null; EnumFacing face = null;
        if (formed(s) && s.getBlock().getRegistryName() != null) { sp = BigSpec.of(s.getBlock().getRegistryName().getPath()); face = s.getValue(BlockBigMachine.FACING); }
        else if (w.getTileEntity(m) instanceof com.dogpound.railmap.factory.machine.TileMachine tm && tm.bigExpanded()) { sp = tm.bigSpec(); face = tm.bigFacing(); }
        if (sp == null) return out;
        BigSpec.Port pw = sp.port("pwr");
        if (pw != null && !(w.getBlockState(BigSpec.cell(m, face, pw.dx, pw.dy, pw.dz)).getBlock() instanceof BlockBigPort)) pw = null;   // built before ports existed: old rule
        if (pw != null) {                                                       // a dedicated Power Inlet: the supply comes in there and nowhere else
            out.clear();
            BlockPos ip = BigSpec.cell(m, face, pw.dx, pw.dy, pw.dz);
            for (EnumFacing f : EnumFacing.values()) {
                BlockPos q = ip.offset(f);
                if (!(w.getTileEntity(q) instanceof TileBigPart) && !q.equals(m)) out.add(new java.util.AbstractMap.SimpleEntry<>(q, f.getOpposite()));
            }
            return out;
        }
        java.util.Set<Long> in = new java.util.HashSet<>();
        in.add(m.toLong());
        for (BigSpec.Cell c : sp.cells) { BlockPos p = BigSpec.cell(m, face, c.dx, c.dy, c.dz); if (in.add(p.toLong())) body.add(p); }
        for (int[] mm : sp.members) { BlockPos p = BigSpec.cell(m, face, mm[0], mm[1], mm[2]); if (in.add(p.toLong())) body.add(p); }
        for (BlockPos p : body) for (EnumFacing f : EnumFacing.values()) {
            BlockPos q = p.offset(f);
            if (!in.contains(q.toLong())) out.add(new java.util.AbstractMap.SimpleEntry<>(q, f.getOpposite()));
        }
        return out;
    }

    private static boolean formed(IBlockState s) { return BlockBigMachine.formed(s); }

    /** a part whose machine is gone (never one still being set up) */
    static boolean orphan(World w, BlockPos p) {
        if (busy) return false;
        TileBigPart t = BlockBigPart.tile(w, p);
        BlockPos m = t == null ? null : t.master();
        if (m != null && w.getTileEntity(m) instanceof com.dogpound.railmap.factory.machine.TileMachine tm) return !tm.bigExpanded();
        return m != null && !BlockBigMachine.formed(w.getBlockState(m));
    }

    /** is this block free for a full-size machine to take (nothing solid, nobody standing in it) */
    public static boolean free(World w, BlockPos p) {
        List<BlockPos> l = new java.util.ArrayList<>();
        check(w, p, l, null);
        return l.isEmpty();
    }

    /** an old compact machine (or one placed by a command): grow it to full size if the space behind it is clear */
    public static String expandAt(World w, BlockPos m) {
        IBlockState s = w.getBlockState(m);
        if (!(s.getBlock() instanceof BlockBigMachine b)) return "§cNot a full-size machine";
        BigSpec sp = b.spec();
        if (sp == null) return "§cNo full-size model for " + b.name();
        if (s.getValue(BlockBigMachine.FORMED)) return "§7Already full size (" + sp.w + " x " + sp.d + " x " + sp.h + ")";
        EnumFacing f = s.getValue(BlockBigMachine.FACING);
        List<BlockPos> in = new java.util.ArrayList<>();
        for (BigSpec.Cell c : sp.cells) check(w, BigSpec.cell(m, f, c.dx, c.dy, c.dz), in, null);
        for (BigSpec.Port c : sp.ports) check(w, BigSpec.cell(m, f, c.dx, c.dy, c.dz), in, null);
        if (!in.isEmpty()) return blockedMsg(sp, m, in);
        IBlockState ns = s.withProperty(BlockBigMachine.FORMED, true);
        w.setBlockState(m, ns, 3);                                         // same block: its tile (and everything in it) stays
        form(w, m, ns);
        for (BlockPos p : BlockOfficePart.parts(m, f))
            if (w.getBlockState(p).getBlock().isReplaceable(w, p)) w.setBlockState(p, com.dogpound.railmap.proxy.CommonProxy.officePart.getDefaultState(), 3);
        com.dogpound.railmap.alarm.Recorder.event(w, b.getLocalizedName() + " expanded to full size at " + m.getX() + " " + m.getY() + " " + m.getZ());
        return "§aExpanded to full size: " + sp.w + " wide x " + sp.d + " deep x " + sp.h + " high";
    }

    static void expand(World w, BlockPos m, EntityPlayer p) { p.sendStatusMessage(new TextComponentString(expandAt(w, m)), true); }

    /**
     * The control the player aims at on machine m that is not hidden behind what the click hit (`maxPx` from the eye,
     * px): IControlled.aimed takes the nearest control anywhere along the ray, but on a full-size machine there are
     * controls behind controls (the local stations behind the console, bins behind the stations).
     */
    public static Panel.C aim(IControlled m, EntityPlayer player, double maxPx) {
        Layout l = m.layout();
        if (l.isEmpty()) return null;
        TileEntity t = (TileEntity) m;
        net.minecraft.util.math.Vec3d eye = player.getPositionEyes(1f), look = player.getLook(1f);
        double ex = eye.x - t.getPos().getX() - 0.5, ey = eye.y - t.getPos().getY(), ez = eye.z - t.getPos().getZ() - 0.5, dx = look.x, dy = look.y, dz = look.z;
        for (int i = 0; i < BigSpec.turns(m.controlFacing()); i++) { double nx = ez, nz = -ex; ex = nx; ez = nz; nx = dz; nz = -dx; dx = nx; dz = nz; }
        double[] eyeM = {(ex + 0.5) * 16, ey * 16, (ez + 0.5) * 16}, lookM = {dx, dy, dz};
        Panel.C best = null;
        double bd = maxPx;
        for (com.dogpound.railmap.controls.Surface s : l.surfaces) {
            double[] d = new double[1];
            Panel.C c = s.hit(eyeM, lookM, d);
            if (c != null && d[0] <= bd) { best = c; bd = d[0]; }
        }
        return best;
    }

    /** how far (px) from the eye the player's click landed */
    static double reach(EntityPlayer p, BlockPos pos, float hx, float hy, float hz) {
        return p.getPositionEyes(1f).distanceTo(new net.minecraft.util.math.Vec3d(pos.getX() + hx, pos.getY() + hy, pos.getZ() + hz)) * 16 + 0.6;
    }

    /** a click on any part: the control you aim at (wherever it is on the machine), else the machine's screen */
    static boolean click(World w, BlockPos p, EntityPlayer player, EnumHand hand, double reachPx) {
        TileBigPart t = BlockBigPart.tile(w, p);
        BlockPos m = t == null ? null : t.master();
        if (m != null && w.getTileEntity(m) instanceof com.dogpound.railmap.factory.machine.TileMachine tm && tm.bigExpanded()) {
            if (!w.isRemote) player.sendStatusMessage(new TextComponentString(tm.clickPanel(player)), true);   // the plant's desk: its live panel
            return true;
        }
        if (m == null || !(w.getTileEntity(m) instanceof IControlled c)) return false;
        Panel.C k = aim(c, player, reachPx);
        if (k == null && player.getHeldItem(hand).isEmpty()) k = c.layout().control("screen");
        if (k != null) {
            if (!w.isRemote) {
                String r = IControlled.operate(c, k.id, player);
                if (r != null && !r.isEmpty()) player.sendStatusMessage(new TextComponentString(r), true);
            }
            return true;
        }
        IBlockState ms = w.getBlockState(m);
        return ms.getBlock().onBlockActivated(w, m, ms, player, hand, EnumFacing.UP, 0.5f, 0.5f, 0.5f);
    }

    /** a point of a machine's old model (px) where it really is now: scaled into the full-size frame when formed */
    public static double[] realPx(TileEntity t, double[] dio) {
        if (t.getWorld() == null) return dio;
        IBlockState s = t.getWorld().getBlockState(t.getPos());
        BigSpec sp = BlockBigMachine.formed(s) ? ((BlockBigMachine) s.getBlock()).spec() : null;
        return sp == null ? dio : sp.real(dio);
    }

    /** SafetyTile.layout(): a compact (old / unformed) machine keeps its old one-block controls */
    public static Layout layout(TileEntity t) {
        Block b = t.getBlockType();
        if (b == null || b.getRegistryName() == null) return Layout.NONE;
        String n = b.getRegistryName().getPath();
        if (b instanceof BlockBigMachine && t.getWorld() != null) {
            IBlockState s = t.getWorld().getBlockState(t.getPos());
            if (s.getBlock() == b && !s.getValue(BlockBigMachine.FORMED)) {
                Layout l = Layout.of(n + "_compact");
                if (!l.isEmpty() || b instanceof BlockBigUnit) return l;      // a one-block machine (an industry had none) keeps exactly its old controls
            }
        }
        return Layout.of(n);
    }
}
