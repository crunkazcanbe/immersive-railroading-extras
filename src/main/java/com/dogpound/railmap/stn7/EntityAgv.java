package com.dogpound.railmap.stn7;

import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * An automated guided vehicle of an AGV Dispatcher (batch 7 #53). Only a view of the dispatcher's simulated AGV (the way
 * the warehouse forklift is): the dispatcher moves it, this follows and shows the container on its deck, the deck lift
 * and the status beacon. Never saved - the dispatcher spawns them near players.
 */
public class EntityAgv extends Entity {
    static final DataParameter<ItemStack> LOAD = EntityDataManager.createKey(EntityAgv.class, DataSerializers.ITEM_STACK);
    static final DataParameter<Float> DECK = EntityDataManager.createKey(EntityAgv.class, DataSerializers.FLOAT);
    static final DataParameter<Integer> STATE = EntityDataManager.createKey(EntityAgv.class, DataSerializers.VARINT);
    private BlockPos home;
    private int idx;
    public float deck, prevDeck;

    public EntityAgv(World w) { super(w); setSize(2.0f, 1.0f); noClip = true; }

    public EntityAgv(World w, BlockPos home, int idx) { this(w); this.home = home; this.idx = idx; }

    @Override protected void entityInit() { dataManager.register(LOAD, ItemStack.EMPTY); dataManager.register(DECK, 0f); dataManager.register(STATE, 0); }

    public ItemStack load() { return dataManager.get(LOAD); }
    /** the beacon: 0 idle, 1 moving, 2 handling, 3 charging, 4 stopped / fault */
    public int beacon() { return dataManager.get(STATE); }

    @Override
    public void onUpdate() {
        prevPosX = posX; prevPosY = posY; prevPosZ = posZ; prevRotationYaw = rotationYaw;
        prevDeck = deck;
        if (world.isRemote) { deck += (dataManager.get(DECK) - deck) * 0.2f; return; }
        if (home == null || !(world.getTileEntity(home) instanceof TileAgvDispatcher d) || idx >= d.agvs.size()) { setDead(); return; }
        TileAgvDispatcher.Agv a = d.agvs.get(idx);
        if (a.entity != getEntityId() && a.entity >= 0) { setDead(); return; }
        setPositionAndRotation(a.x, a.y, a.z, a.yaw, 0);
        if (!ItemStack.areItemStacksEqual(load(), a.box)) dataManager.set(LOAD, a.box.copy());
        float dk = a.phase == TileAgvDispatcher.LOADING || a.phase == TileAgvDispatcher.UNLOADING ? 0.5f : a.box.isEmpty() ? 0f : 0.15f;
        if (Math.abs(dk - dataManager.get(DECK)) > 0.01f) dataManager.set(DECK, dk);
        int b = a.beacon();
        if (b != dataManager.get(STATE)) dataManager.set(STATE, b);
    }

    @Override public boolean canBeCollidedWith() { return false; }
    @Override public boolean canBePushed() { return false; }
    @Override public AxisAlignedBB getCollisionBoundingBox() { return null; }
    @Override public boolean isInRangeToRenderDist(double d) { return d < 128 * 128; }
    @Override public void setPositionAndRotationDirect(double x, double y, double z, float yaw, float pitch, int inc, boolean teleport) { setPosition(x, y, z); setRotation(yaw, pitch); }
    @Override public boolean writeToNBTOptional(NBTTagCompound t) { return false; }
    @Override public boolean writeToNBTAtomically(NBTTagCompound t) { return false; }
    @Override protected void readEntityFromNBT(NBTTagCompound t) {}
    @Override protected void writeEntityToNBT(NBTTagCompound t) {}
}
