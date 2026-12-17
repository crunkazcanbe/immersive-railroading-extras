package com.dogpound.railmap.env7;

import cam72cam.immersiverailroading.entity.EntityMoveableRollingStock;
import com.dogpound.railmap.planning.PlanData;
import com.dogpound.railmap.planning.TempWorks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

/** batch 7 J shared bits: real temporary speed restrictions (TempWorks - the trains obey them), the rolling stock in the world, taking items */
final class E7 {
    private E7() {}

    /** is TSR / works #id still out there (planned, going in, active or being taken out) */
    static boolean tsrLive(World w, int id) {
        if (id <= 0) return false;
        for (PlanData.Work k : PlanData.get(w).works) if (k.id == id) return k.phase != PlanData.Phase.CLEARED;
        return false;
    }

    /** put a TSR out (or keep the one already out); returns its id */
    static int tsr(World w, int had, String name, BlockPos at, double r, int kmh, String who) {
        if (tsrLive(w, had)) return had;
        return TempWorks.add(w, PlanData.Kind.TSR, name, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, r, kmh, 0, 0, who).id;
    }

    /** take a TSR in; returns 0 */
    static int lift(World w, int id, String who) {
        if (tsrLive(w, id)) TempWorks.remove(w, id, who);
        return 0;
    }

    static List<EntityMoveableRollingStock> stock(World w) {
        try {
            List<EntityMoveableRollingStock> l = new ArrayList<>();
            for (EntityMoveableRollingStock s : cam72cam.mod.world.World.get(w).getEntities(EntityMoveableRollingStock.class)) if (!s.isDead()) l.add(s);
            return l;
        } catch (RuntimeException | LinkageError e) { return Collections.emptyList(); }
    }

    static double kmh(EntityMoveableRollingStock s) {
        try { return s.getCurrentSpeed() == null ? 0 : Math.abs(s.getCurrentSpeed().metric()); } catch (RuntimeException e) { return 0; }
    }

    /** take n of an item from the player's inventory (all or nothing) */
    static boolean take(EntityPlayer p, Predicate<ItemStack> ok, int n) {
        if (p == null) return false;
        if (p.capabilities.isCreativeMode) return true;
        int have = 0;
        for (ItemStack s : p.inventory.mainInventory) if (!s.isEmpty() && ok.test(s)) have += s.getCount();
        if (have < n) return false;
        for (ItemStack s : p.inventory.mainInventory) {
            if (n <= 0) break;
            if (s.isEmpty() || !ok.test(s)) continue;
            int k = Math.min(n, s.getCount());
            s.shrink(k);
            n -= k;
        }
        return true;
    }

    /** count of an item the player carries */
    static int count(EntityPlayer p, Predicate<ItemStack> ok) {
        int have = 0;
        if (p != null) for (ItemStack s : p.inventory.mainInventory) if (!s.isEmpty() && ok.test(s)) have += s.getCount();
        return have;
    }

    static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
