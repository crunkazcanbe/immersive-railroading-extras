package com.dogpound.railmap.final9;

import com.dogpound.railmap.body9.ItemBody9;
import com.dogpound.railmap.depot.ItemSpare;
import com.dogpound.railmap.engine9.ItemEngine9;
import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;

import java.util.function.Predicate;

/**
 * The batch 9 major components the Locomotive Works' REALISTIC mode consumes, by the public names the other batch 9 shops
 * give them:
 * <ul>
 *   <li>wheel9 (Wheelset Shop, Bogie Assembly Line): the depot spares WHEELSET / BOGIE carrying a test certificate
 *   ("p7cert");</li>
 *   <li>engine9: ItemEngine9.certified (a test-cell certified diesel engine, "e9cert"), traction motors = the depot
 *   spare TRACTION_MOTOR with "p7cert";</li>
 *   <li>body9: ItemBody9.certBoiler / ItemBody9.shell.</li>
 * </ul>
 * Any other mod's part also counts when it is registered under the ore name of its kind ({@code irxWheelset, irxBogie,
 * irxCarbody, irxBoiler, irxDieselEngine, irxTractionMotor}). A part with a failed batch 8 F certificate is refused.
 */
public final class Components {
    private Components() {}

    public enum Kind {
        WHEELSET("Certified Wheelset", "irxWheelset"), BOGIE("Certified Bogie", "irxBogie"), CARBODY("Carbody Shell", "irxCarbody"),
        BOILER("Certified Boiler", "irxBoiler"), DIESEL_ENGINE("Certified Diesel Engine", "irxDieselEngine"), TRACTION_MOTOR("Certified Traction Motor", "irxTractionMotor");
        public final String label, ore;
        Kind(String label, String ore) { this.label = label; this.ore = ore; }
    }

    static boolean certSpare(ItemStack s, ItemSpare.Spare p) { return ItemSpare.is(s, p) && s.hasTagCompound() && s.getTagCompound().hasKey("p7cert"); }

    public static boolean is(ItemStack s, Kind k) {
        if (s.isEmpty()) return false;
        if (s.hasTagCompound() && s.getTagCompound().hasKey("irxCert") && !s.getTagCompound().getCompoundTag("irxCert").getBoolean("pass")) return false;
        boolean own = switch (k) {
            case WHEELSET -> certSpare(s, ItemSpare.Spare.WHEELSET);
            case BOGIE -> certSpare(s, ItemSpare.Spare.BOGIE);
            case TRACTION_MOTOR -> certSpare(s, ItemSpare.Spare.TRACTION_MOTOR);
            case CARBODY -> ItemBody9.shell(s);
            case BOILER -> ItemBody9.certBoiler(s);
            case DIESEL_ENGINE -> ItemEngine9.certified(s);
        };
        if (own) return true;
        for (int id : OreDictionary.getOreIDs(s)) if (OreDictionary.getOreName(id).equals(k.ore)) return true;
        return false;
    }

    public static Predicate<ItemStack> of(Kind k) { return s -> is(s, k); }
}
