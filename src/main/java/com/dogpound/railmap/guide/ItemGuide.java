package com.dogpound.railmap.guide;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.List;

/** The IR Extras Engineer's Handbook: right-click to read (the client opens GuiGuide through {@link #opener}). */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public class ItemGuide extends Item {
    public static ItemGuide INSTANCE;
    /** set by the client (GuideClient); null on a dedicated server */
    public static Runnable opener;

    public ItemGuide() {
        setRegistryName(RailMap.MODID, "guide_book");
        setTranslationKey(RailMap.MODID + ".guide_book");
        setCreativeTab(RailMapTab.INSTANCE);
        setMaxStackSize(1);
    }

    @SubscribeEvent
    public static void register(RegistryEvent.Register<Item> e) { e.getRegistry().register(INSTANCE = new ItemGuide()); }

    @Override
    public ActionResult<ItemStack> onItemRightClick(World w, EntityPlayer p, EnumHand hand) {
        if (w.isRemote && opener != null) opener.run();
        return new ActionResult<>(EnumActionResult.SUCCESS, p.getHeldItem(hand));
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> tip, ITooltipFlag f) {
        tip.add("§7Every machine, the grid, the railway - layer by layer.");
        tip.add("§8Right-click to read. Key G (Controls) opens it anywhere;");
        tip.add("§8G over an IR Extras item or block opens its page.");
    }

    public static ResourceLocation id() { return new ResourceLocation(RailMap.MODID, "guide_book"); }
}
