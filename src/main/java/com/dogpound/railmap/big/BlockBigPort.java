package com.dogpound.railmap.big;

import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.IStringSerializable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import java.util.Random;

/**
 * A full-size machine's dedicated port (requested feature): a real block in
 * the machine's outer wall that its cables plug into, and the ONLY place they do.
 * <ul>
 *   <li><b>12 V Control Port</b>: the low-voltage control bus. The 12 V DC pair and every signal colour (console, SCADA,
 *   remote buttons, gauges) land here; the machine's controls work only with 12 V on this port.</li>
 *   <li><b>Power Inlet</b>: the mains, marked with the machine's voltage class (120/240 V 1~, 480 V 3~, 4.16 / 13.8 kV,
 *   750 V DC). A grid intake, cable or breaker touching its plug face feeds the machine; no supply here = it won't run,
 *   the wrong voltage burns its motor winding.</li>
 * </ul>
 * Its lamp is lit while the port is live. It belongs to its machine like any frame block: break it and the machine goes.
 */
public class BlockBigPort extends Block {
    public static final PropertyDirection FACING = PropertyDirection.create("facing", EnumFacing.Plane.HORIZONTAL);
    public static final PropertyBool LIVE = PropertyBool.create("live");
    public static final PropertyEnum<Lv> LEVEL = PropertyEnum.create("level", Lv.class);

    /** the voltage classes a Power Inlet is marked with (the 12 V port always reads LV12) */
    public enum Lv implements IStringSerializable {
        lv12, ac120, ac240, ac480, mv4160, mv13800, dc750, hvdc60k;
        @Override public String getName() { return name(); }
        public static Lv of(String level) {
            try { return valueOf(level.toLowerCase(java.util.Locale.ROOT)); } catch (IllegalArgumentException e) { return ac480; }
        }
    }

    public final boolean control;

    public BlockBigPort(boolean control) {
        super(Material.IRON);
        this.control = control;
        String id = control ? "big_port_ctl" : "big_port_pwr";
        setRegistryName(com.dogpound.railmap.RailMap.MODID, id);
        setTranslationKey(com.dogpound.railmap.RailMap.MODID + "." + id);
        setHardness(5f); setResistance(20f); setSoundType(SoundType.METAL);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH).withProperty(LIVE, false).withProperty(LEVEL, control ? Lv.lv12 : Lv.ac480));
    }

    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING, LIVE, LEVEL); }
    @Override public IBlockState getStateFromMeta(int m) { return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(m & 3)); }
    @Override public int getMetaFromState(IBlockState s) { return s.getValue(FACING).getHorizontalIndex(); }

    @Override
    @SuppressWarnings("deprecation")
    public IBlockState getActualState(IBlockState s, IBlockAccess w, BlockPos p) {
        TileEntity t = w.getTileEntity(p);
        if (!(t instanceof TileBigPort tp)) return s;
        return s.withProperty(LIVE, tp.live).withProperty(LEVEL, control ? Lv.lv12 : Lv.of(tp.level));
    }

    @Override public boolean hasTileEntity(IBlockState s) { return true; }
    @Override public TileEntity createTileEntity(World w, IBlockState s) { return new TileBigPort(); }

    @Override @SuppressWarnings("deprecation") public boolean isOpaqueCube(IBlockState s) { return false; }
    @Override @SuppressWarnings("deprecation") public boolean isFullCube(IBlockState s) { return false; }
    @Override public int quantityDropped(Random r) { return 0; }

    @Override
    public boolean onBlockActivated(World w, BlockPos p, IBlockState s, EntityPlayer player, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (hand != EnumHand.MAIN_HAND || !player.getHeldItem(hand).isEmpty()) return false;
        if (!w.isRemote && w.getTileEntity(p) instanceof TileBigPort tp)
            player.sendStatusMessage(new net.minecraft.util.text.TextComponentString(tp.describe(control)), true);
        return true;
    }

    @Override
    public boolean removedByPlayer(IBlockState s, World w, BlockPos p, EntityPlayer player, boolean harvest) {
        if (!w.isRemote) Big.partBroken(w, p, !player.capabilities.isCreativeMode);
        return super.removedByPlayer(s, w, p, player, harvest);
    }

    @Override
    public void breakBlock(World w, BlockPos p, IBlockState s) {
        if (!w.isRemote) {                                                      // R3: a generator / HVDC terminal takes its grid node with it
            com.dogpound.railmap.grid.GridData d = com.dogpound.railmap.grid.GridData.get(w);
            com.dogpound.railmap.grid.GridData.Node n = d.node(p);
            if (n != null && n.kind.portOnly()) d.remove(p);
        }
        if (!w.isRemote) Big.partBroken(w, p, true);
        super.breakBlock(w, p, s);
    }

    @Override
    public void neighborChanged(IBlockState s, World w, BlockPos p, Block b, BlockPos from) {
        if (!w.isRemote && Big.orphan(w, p)) w.setBlockToAir(p);
    }

    @Override
    public ItemStack getPickBlock(IBlockState s, RayTraceResult target, World w, BlockPos p, EntityPlayer player) {
        BlockPos m = w.getTileEntity(p) instanceof TileBigPort tp ? tp.master() : null;
        return m == null ? ItemStack.EMPTY : new ItemStack(w.getBlockState(m).getBlock());
    }
}
