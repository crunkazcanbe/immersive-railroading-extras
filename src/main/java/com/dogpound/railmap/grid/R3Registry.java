package com.dogpound.railmap.grid;

import com.dogpound.railmap.RailMap;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/** R3 power system (12-15): the arc flash suit (registers itself; no shared proxy lists touched) */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class R3Registry {
    private R3Registry() {}

    public static final Item[] SUIT = new Item[4];

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> e) {
        SUIT[0] = new ItemArcSuit("arc_flash_hood", EntityEquipmentSlot.HEAD, 40);
        SUIT[1] = new ItemArcSuit("arc_flash_coat", EntityEquipmentSlot.CHEST, 40);
        SUIT[2] = new ItemArcSuit("arc_flash_trousers", EntityEquipmentSlot.LEGS, 40);
        SUIT[3] = new ItemArcSuit("arc_flash_boots", EntityEquipmentSlot.FEET, 40);
        e.getRegistry().registerAll(SUIT);
    }
}
