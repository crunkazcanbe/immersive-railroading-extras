package com.dogpound.railmap.steel8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.factory.ore.FactoryTab;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.List;
import java.util.Locale;

/**
 * Steel Ladle (batch 8 A): a 99 t teeming ladle - steel shell, refractory lining (heats left), slide gate, porous plug
 * for argon. Its heat (mass, temperature, chemistry, grade) is in its NBT (Heat). Empty and cold you can carry it and set
 * it on a BOF ladle car, the Ladle Furnace or a caster turret arm (hold it, push LADLE); hot or full only the Ladle Crane
 * moves it - it sets you on fire (S8Config.hotLadleBurns).
 */
public class ItemLadle extends Item {
    public ItemLadle() {
        setRegistryName(RailMap.MODID, "steel_ladle");
        setTranslationKey(RailMap.MODID + ".steel_ladle");
        setMaxStackSize(1);
        setCreativeTab(FactoryTab.INSTANCE);
    }

    @Override public String getItemStackDisplayName(ItemStack s) { return Heat.full(s) ? "Steel Ladle (" + Heat.brief(s) + ")" : "Steel Ladle"; }

    @Override
    public void onUpdate(ItemStack s, World w, Entity e, int slot, boolean held) {
        if (w.isRemote || w.getTotalWorldTime() % 20 != 0 || !S8Config.hotLadleBurns) return;
        if (!(e instanceof EntityPlayer p) || p.capabilities.isCreativeMode) return;
        if (!Heat.hot(s)) return;
        p.setFire(4);
        p.sendStatusMessage(new TextComponentString("§c§lThat ladle is " + Math.round(Heat.temp(s)) + " °C - only the Ladle Crane can move it"), true);
        Heat.cool(s, 20 * S8Config.speedup, false);
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> t, ITooltipFlag f) {
        NBTTagCompound n = Heat.of(s);
        t.add("§7" + Heat.brief(s));
        if (Heat.full(s)) {
            t.add("§f" + Heat.chem(n));
            t.add(String.format(Locale.ROOT, "§7liquidus %.0f °C · superheat %.0f °C · aim %s", Heat.liquidus(n), n.getDouble("t") - Heat.liquidus(n), n.getString("aim")));
        }
        t.add("§8Hot or full: moved by the Ladle Crane only");
    }
}
