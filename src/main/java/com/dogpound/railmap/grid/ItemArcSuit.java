package com.dogpound.railmap.grid;

import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.util.EnumHelper;

import java.util.List;

/** R3 (12-15): arc-rated PPE - a CAT 4 (40 cal/cm²) flash suit: hood with visor, coat, trousers, boots (ArcFlash reads it) */
public class ItemArcSuit extends ItemArmor {
    public static final ArmorMaterial MAT = EnumHelper.addArmorMaterial("irextras_arc_suit", "irextras:arc_suit", 12, new int[]{1, 2, 3, 1}, 8,
            SoundEvents.ITEM_ARMOR_EQUIP_LEATHER, 0f);
    public final int atpv;

    public ItemArcSuit(String id, EntityEquipmentSlot slot, int atpv) {
        super(MAT, 0, slot);
        this.atpv = atpv;
        setRegistryName(com.dogpound.railmap.RailMap.MODID, id);
        setTranslationKey(com.dogpound.railmap.RailMap.MODID + "." + id);
        setCreativeTab(com.dogpound.railmap.RailMapTab.INSTANCE);
    }

    @Override
    public String getArmorTexture(ItemStack stack, Entity e, EntityEquipmentSlot slot, String type) {
        return "irextras:textures/models/armor/arc_suit_layer_" + (slot == EntityEquipmentSlot.LEGS ? 2 : 1) + ".png";
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> tip, ITooltipFlag f) {
        tip.add("§6Arc rated " + atpv + " cal/cm² (PPE CAT 4)");
        tip.add("§7Wear all four pieces: each one missing leaves a quarter of you bare to an arc flash");
    }
}
