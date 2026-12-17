package com.dogpound.railmap.compat.create;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import nl.melonstudios.create.block.BlockKineticDirectionalBase;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * 12-12 compat: the Motor-Generator, a Create kinetic block (shaft out of its FACING side) that is also an IR Extras
 * 480 V 3-phase machine. Right-click: start / stop. Sneak right-click: MOTOR <-> GENERATOR. Wrench a side: motor
 * speed 16 / 32 / 64 / 128 / 256 RPM (sneak-wrench the shaft face: reverse). See {@link TileMotorGenerator}.
 */
public class BlockMotorGenerator extends BlockKineticDirectionalBase implements ITileEntityProvider {
    public BlockMotorGenerator() {
        super(Material.IRON, MapColor.GREEN_STAINED_HARDENED_CLAY);
        setRegistryName(RailMap.MODID, "motor_generator");
        setTranslationKey(RailMap.MODID + ".motor_generator");
        setCreativeTab(RailMapTab.INSTANCE);
        setSoundType(SoundType.METAL);
        setHardness(3.5F);
    }

    @Override public boolean hasShaftTowards(World w, BlockPos p, IBlockState s, EnumFacing side) { return side == s.getValue(FACING); }
    @Override public EnumFacing.Axis getRotationAxis(IBlockState s) { return s.getValue(FACING).getAxis(); }

    @Nullable
    @Override
    public EnumFacing getPreferredFacing(World world, BlockPos pos) {
        EnumFacing f = super.getPreferredFacing(world, pos);
        return f == null ? null : f.getOpposite();
    }

    @SideOnly(Side.CLIENT)
    @Override
    public BlockRenderLayer getRenderLayer() { return BlockRenderLayer.CUTOUT; }

    @Nullable @Override public TileEntity createNewTileEntity(World w, int meta) { return new TileMotorGenerator(); }

    @Override
    public boolean onBlockActivated(World w, BlockPos pos, IBlockState s, EntityPlayer p, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (hand != EnumHand.MAIN_HAND || !p.getHeldItem(hand).isEmpty()) return false;
        if (w.isRemote) return true;
        TileEntity te = w.getTileEntity(pos);
        if (!(te instanceof TileMotorGenerator m)) return false;
        m.say(p, p.isSneaking() ? "mode" : m.running ? "stop" : "start");
        return true;
    }

    @Override
    public boolean onWrenched(World w, BlockPos pos, IBlockState s, EnumFacing side, float hx, float hy, float hz) {
        TileEntity te = w.getTileEntity(pos);
        if (!(te instanceof TileMotorGenerator m)) return false;
        if (!w.isRemote) {
            m.press(side == s.getValue(FACING) ? "reverse" : Math.abs(m.setRpm) >= 256 ? "slowest" : "faster");
            for (EntityPlayer pl : w.playerEntities) if (pl.getDistanceSq(pos) < 64) pl.sendStatusMessage(new net.minecraft.util.text.TextComponentString(
                    "§aMotor-Generator: " + (m.generator ? "GENERATOR" : "MOTOR " + m.setRpm + " RPM")), true);
        }
        return true;
    }

    @Override
    public List<String> getGoggleInfo(World w, BlockPos pos, IBlockState s) {
        List<String> l = new ArrayList<>(super.getGoggleInfo(w, pos, s));
        TileEntity te = w.getTileEntity(pos);
        if (te instanceof TileMotorGenerator m) {
            l.add(TextFormatting.GRAY + "Motor-Generator: " + TextFormatting.AQUA + (m.generator ? "GENERATOR" : "MOTOR, set " + m.setRpm + " RPM")
                    + TextFormatting.GRAY + " - " + (m.status.equals("RUNNING") || m.status.equals("GENERATING") ? TextFormatting.GREEN : TextFormatting.GOLD) + m.status);
            l.add(TextFormatting.GRAY + " Electrical: " + TextFormatting.AQUA + String.format("%.1f kW", m.kw) + TextFormatting.GRAY + (m.generator ? " into the grid" : " from the grid"));
            l.add(TextFormatting.GRAY + " 480 V 3-phase: " + TextFormatting.WHITE + m.supplyClient);
            l.add(TextFormatting.GRAY + " 12 V control: " + TextFormatting.WHITE + m.termClient);
        }
        return l;
    }

    @Override
    public void addInformation(ItemStack st, @Nullable World w, List<String> tip, ITooltipFlag f) {
        tip.add(TextFormatting.GRAY + "Create shaft <-> IR Extras 480 V 3-phase grid, 100 kW");
        tip.add(TextFormatting.GRAY + "MOTOR: up to 10,000 SU at 16-256 RPM off the grid (93 %)");
        tip.add(TextFormatting.GRAY + "GENERATOR: loads the shaft 40 SU/RPM, feeds the grid (95 %)");
        tip.add(TextFormatting.DARK_GRAY + "1 SU = 10 W. Right-click run/stop, sneak: mode, wrench: speed");
        tip.add(TextFormatting.DARK_GRAY + "Power Cable on any face but the shaft; 12 V port for remote control");
    }
}
