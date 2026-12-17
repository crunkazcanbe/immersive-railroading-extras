package com.dogpound.railmap.fac11;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.alarm.AlarmManager;
import com.dogpound.railmap.qm8.TileFgPanel;
import net.minecraft.block.Block;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.init.SoundEvents;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Sprinkler Head (her ChatGPT factory list #28, 12-11): a pendant sprinkler hung under a ceiling on the fire main of the
 * nearest Factory Fire + Gas Safety Panel (64 blocks). Each head works on its own, like a real one: its 68 °C glass bulb
 * bursts when fire burns below it (3 blocks round, 5 down) for 2 s - or the F+G panel opens every head in a zone it
 * discharges on. An open head sprays while the fire main has pressure and the tank has water (the panel's fire pump):
 * fire blocks and burning things under it go out. The flow switch raises a SPRINKLER OPERATED fire alarm (which closes
 * the fire doors and shows on the SCADA hub and the twin wall). Right-click an open head = fit a new bulb (re-arms it).
 */
public class TileSprinkler extends TileEntity implements ITickable {
    public static final PropertyBool OPEN = PropertyBool.create("open");
    boolean open;
    int heat, flowing, dry, quiet;
    long panel;

    @Override
    public void update() {
        if (world.isRemote || (world.getTotalWorldTime() + pos.toLong()) % 20 != 0) return;
        if (!open) {
            heat = fireBelow(3) ? heat + 1 : 0;
            if (heat >= 2) burst("68 °C bulb burst");
            return;
        }
        TileFgPanel p = panel();
        quiet = fireBelow(4) ? 0 : quiet + 1;                                          // the fire service shuts the valve once it is out
        if (quiet > 30) { AlarmManager.get(world).raise(world, key(), AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR, "SPRINKLER OPERATED at " + pos.getX() + "," + pos.getY() + "," + pos.getZ() + " - fire out, valve shut: fit a new bulb", pos, true); return; }
        if (p != null && p.feedSprinkler()) {
            flowing++; dry = 0;
            int out = 0;
            for (BlockPos q : BlockPos.getAllInBox(pos.add(-4, -6, -4), pos.add(4, 0, 4)))
                if (world.getBlockState(q).getMaterial() == Material.FIRE) { world.setBlockToAir(q); out++; }
            for (Entity e : world.getEntitiesWithinAABB(Entity.class, new AxisAlignedBB(pos).grow(4, 6, 4))) if (e.isBurning()) e.extinguish();
            if (world instanceof WorldServer ws) {
                ws.spawnParticle(EnumParticleTypes.WATER_SPLASH, pos.getX() + 0.5, pos.getY() + 0.3, pos.getZ() + 0.5, 50, 1.6, 0.2, 1.6, 0.2);
                ws.spawnParticle(EnumParticleTypes.WATER_DROP, pos.getX() + 0.5, pos.getY() - 1.5, pos.getZ() + 0.5, 40, 2.0, 1.5, 2.0, 0.1);
            }
            if (flowing % 3 == 1) world.playSound(null, pos, SoundEvents.WEATHER_RAIN, SoundCategory.BLOCKS, 0.9f, 1.4f);
        } else dry++;
        AlarmManager.get(world).raise(world, key(), AlarmManager.Cat.FIRE, AlarmManager.Sev.MAJOR,
                "SPRINKLER OPERATED at " + pos.getX() + "," + pos.getY() + "," + pos.getZ() + (p == null ? " - NOT ON A FIRE MAIN (no F+G panel in 64 blocks)" : dry > 0 ? " - NO WATER / NO PRESSURE on the fire main" : " - water flowing"), pos, true);
    }

    String key() { return "sprk:" + pos.toLong(); }

    boolean fireBelow(int r) {
        for (BlockPos q : BlockPos.getAllInBox(pos.add(-r, -5, -r), pos.add(r, 0, r))) if (world.getBlockState(q).getMaterial() == Material.FIRE) return true;
        return false;
    }

    TileFgPanel panel() {
        if (panel != 0 && world.isBlockLoaded(BlockPos.fromLong(panel)) && world.getTileEntity(BlockPos.fromLong(panel)) instanceof TileFgPanel p) return p;
        TileFgPanel best = null; double bd = 64 * 64;
        for (TileEntity t : world.loadedTileEntityList) if (t instanceof TileFgPanel p && t.getPos().distanceSq(pos) < bd) { bd = t.getPos().distanceSq(pos); best = p; }
        panel = best == null ? 0 : best.getPos().toLong();
        return best;
    }

    void burst(String why) {
        if (open) return;
        open = true; flowing = 0; heat = 0; quiet = 0;
        markDirty();
        world.setBlockState(pos, world.getBlockState(pos).withProperty(OPEN, true), 3);
        world.playSound(null, pos, SoundEvents.BLOCK_GLASS_BREAK, SoundCategory.BLOCKS, 0.8f, 1.8f);
        com.dogpound.railmap.alarm.Recorder.event(world, "Sprinkler head " + pos.getX() + "," + pos.getY() + "," + pos.getZ() + " operated: " + why);
    }

    void refit(EntityPlayer p) {
        open = false; flowing = 0; dry = 0; heat = 0;
        markDirty();
        world.setBlockState(pos, world.getBlockState(pos).withProperty(OPEN, false), 3);
        AlarmManager.get(world).clear(key());
        p.sendStatusMessage(new TextComponentString("§aNew 68 °C bulb fitted - the head is armed again"), true);
    }

    /** the F+G panel discharging round point c: every armed head within r opens; returns how many */
    public static int panelSpray(World w, BlockPos c, int r) {
        int n = 0;
        double r2 = (double) r * r;
        for (TileEntity t : new java.util.ArrayList<>(w.loadedTileEntityList))
            if (t instanceof TileSprinkler s && !s.open && t.getPos().distanceSq(c) <= r2) { s.burst("opened by the F+G panel discharge"); n++; }
        return n;
    }

    @Override public boolean shouldRefresh(World w, BlockPos p, IBlockState o, IBlockState n) { return o.getBlock() != n.getBlock(); }
    @Override public NBTTagCompound writeToNBT(NBTTagCompound t) { super.writeToNBT(t); t.setBoolean("open", open); t.setLong("panel", panel); return t; }
    @Override public void readFromNBT(NBTTagCompound t) { super.readFromNBT(t); open = t.getBoolean("open"); panel = t.getLong("panel"); }
    @Override public void invalidate() { super.invalidate(); if (world != null && !world.isRemote) AlarmManager.get(world).clear(key()); }

    // ---- the block --------------------------------------------------------------------------------------------------
    public static class BlockSprinkler extends Block implements ITileEntityProvider {
        static final AxisAlignedBB BOX = new AxisAlignedBB(5 / 16.0, 9 / 16.0, 5 / 16.0, 11 / 16.0, 1, 11 / 16.0);

        public BlockSprinkler() {
            super(Material.IRON);
            setRegistryName(RailMap.MODID, "sprinkler_head");
            setTranslationKey(RailMap.MODID + ".sprinkler_head");
            setHardness(1.5f);
            setCreativeTab(com.dogpound.railmap.RailMapTab.INSTANCE);
            setDefaultState(blockState.getBaseState().withProperty(OPEN, false));
        }

        @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, OPEN); }
        @Override public IBlockState getStateFromMeta(int m) { return getDefaultState().withProperty(OPEN, m == 1); }
        @Override public int getMetaFromState(IBlockState s) { return s.getValue(OPEN) ? 1 : 0; }
        @Override public TileEntity createNewTileEntity(World w, int m) { return new TileSprinkler(); }
        @Override public boolean isOpaqueCube(IBlockState s) { return false; }
        @Override public boolean isFullCube(IBlockState s) { return false; }
        @Override public AxisAlignedBB getBoundingBox(IBlockState s, IBlockAccess w, BlockPos p) { return BOX; }
        @Override public BlockFaceShape getBlockFaceShape(IBlockAccess w, IBlockState s, BlockPos p, EnumFacing f) { return BlockFaceShape.UNDEFINED; }
        @Override public BlockRenderLayer getRenderLayer() { return BlockRenderLayer.CUTOUT; }

        @Override
        public boolean onBlockActivated(World w, BlockPos p, IBlockState s, EntityPlayer pl, EnumHand h, EnumFacing f, float x, float y, float z) {
            if (w.isRemote) return true;
            if (w.getTileEntity(p) instanceof TileSprinkler t) {
                if (t.open) t.refit(pl);
                else {
                    TileFgPanel fp = t.panel();
                    pl.sendStatusMessage(new TextComponentString("§7Sprinkler head armed (68 °C bulb) · fire main: " + (fp == null ? "§cnone - put a Factory F+G panel within 64 blocks" : "§aF+G panel " + fp.getPos().getX() + "," + fp.getPos().getY() + "," + fp.getPos().getZ())), true);
                }
            }
            return true;
        }

        @Override
        public void addInformation(ItemStack s, @Nullable World w, List<String> t, ITooltipFlag f) {
            t.add("§7Pendant sprinkler: hang it under a ceiling. Bursts at 68 °C (fire below it) and sprays");
            t.add("§7from the fire main of the nearest Factory F+G panel (64 blocks). Right-click to re-arm.");
        }
    }
}
