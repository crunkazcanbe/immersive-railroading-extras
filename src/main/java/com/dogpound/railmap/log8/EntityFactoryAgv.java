package com.dogpound.railmap.log8;

import com.dogpound.railmap.stn7.EntityAgv;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** a factory tote AGV (batch 8 #19): the stn7 AGV view (the desk moves it), drawn as a small roller-deck tote AGV */
public class EntityFactoryAgv extends EntityAgv {
    public EntityFactoryAgv(World w) { super(w); setSize(1.2f, 0.8f); }
    public EntityFactoryAgv(World w, BlockPos home, int idx) { super(w, home, idx); setSize(1.2f, 0.8f); }
}
