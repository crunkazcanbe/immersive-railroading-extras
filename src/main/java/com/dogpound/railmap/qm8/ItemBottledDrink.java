package com.dogpound.railmap.qm8;

import com.dogpound.railmap.RailMap;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumAction;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;

import java.util.List;

/**
 * Bottled drinks from the Food Bottling Line (batch 8 F #23): metadata 0-4 = one bottle (spring water, lemonade, cola,
 * apple juice, melon soda) - you drink it and get the glass bottle back; 8-12 = a shrink-wrapped case of six (use it to
 * break it open). Station vending machines sell them like anything else they are stocked with - the line's DELIVER
 * button / AUTO DELIVER key stocks them. The fill date and line are on the bottle (NBT "irxFill").
 */
public class ItemBottledDrink extends ItemFood {
    public static final String[] NAMES = {"water", "lemonade", "cola", "apple_juice", "melon_soda"};
    public static final String[] LABELS = {"Pride Spring Water", "Pride Lemonade", "Pride Cola", "Pride Apple Juice", "Pride Melon Soda"};
    /** food points, saturation x10, Speed seconds */
    static final int[][] STATS = {{1, 1, 0}, {3, 3, 30}, {3, 2, 60}, {4, 5, 0}, {3, 3, 30}};
    public static final int CASE = 8, PER_CASE = 6;

    public ItemBottledDrink() {
        super(2, 0.2f, false);
        setAlwaysEdible();
        setHasSubtypes(true);
        setMaxStackSize(16);
        setRegistryName(new ResourceLocation(RailMap.MODID, "qm8_drink"));
        setTranslationKey(RailMap.MODID + ".qm8_drink");
        setCreativeTab(CreativeTabs.FOOD);
    }

    public static int kind(ItemStack s) { return Math.floorMod(s.getMetadata() & 7, NAMES.length); }
    public static boolean isCase(ItemStack s) { return (s.getMetadata() & CASE) != 0; }
    public static ItemStack bottle(int kind, int n) { return new ItemStack(Qm8Registry.drink, n, Math.floorMod(kind, NAMES.length)); }
    public static ItemStack ofCase(int kind, int n) { return new ItemStack(Qm8Registry.drink, n, CASE | Math.floorMod(kind, NAMES.length)); }

    @Override public String getTranslationKey(ItemStack s) { return "item." + RailMap.MODID + ".qm8_drink." + NAMES[kind(s)] + (isCase(s) ? ".case" : ""); }
    @Override public int getHealAmount(ItemStack s) { return STATS[kind(s)][0]; }
    @Override public float getSaturationModifier(ItemStack s) { return STATS[kind(s)][1] / 10f; }
    @Override public EnumAction getItemUseAction(ItemStack s) { return isCase(s) ? EnumAction.NONE : EnumAction.DRINK; }
    @Override public int getMaxItemUseDuration(ItemStack s) { return isCase(s) ? 0 : 32; }

    @Override
    public ActionResult<ItemStack> onItemRightClick(World w, EntityPlayer p, EnumHand hand) {
        ItemStack s = p.getHeldItem(hand);
        if (!isCase(s)) return super.onItemRightClick(w, p, hand);
        if (!w.isRemote) {
            ItemStack b = bottle(kind(s), PER_CASE);
            if (s.hasTagCompound()) b.setTagCompound(s.getTagCompound().copy());
            s.shrink(1);
            if (!p.inventory.addItemStackToInventory(b)) p.dropItem(b, false);
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, s);
    }

    @Override
    public ItemStack onItemUseFinish(ItemStack s, World w, EntityLivingBase e) {
        ItemStack left = super.onItemUseFinish(s, w, e);
        if (e instanceof EntityPlayer p && !p.capabilities.isCreativeMode) {
            ItemStack glass = new ItemStack(Items.GLASS_BOTTLE);
            if (left.isEmpty()) return glass;
            if (!p.inventory.addItemStackToInventory(glass)) p.dropItem(glass, false);
        }
        return left;
    }

    @Override
    protected void onFoodEaten(ItemStack s, World w, EntityPlayer p) {
        int sp = STATS[kind(s)][2];
        if (!w.isRemote && sp > 0) p.addPotionEffect(new PotionEffect(MobEffects.SPEED, 20 * sp, 0, false, true));
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        if (isCase(s)) t.add("§7Case of " + PER_CASE + " - use it to break it open");
        if (s.hasTagCompound() && s.getTagCompound().hasKey("irxFill")) t.add("§8Filled " + s.getTagCompound().getString("irxFill"));
    }

    @Override
    public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> items) {
        if (!isInCreativeTab(tab)) return;
        for (int i = 0; i < NAMES.length; i++) items.add(new ItemStack(this, 1, i));
        for (int i = 0; i < NAMES.length; i++) items.add(new ItemStack(this, 1, CASE | i));
    }
}
