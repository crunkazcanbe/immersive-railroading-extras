package com.dogpound.railmap.grid;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.MobEffects;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import java.util.Locale;

/**
 * R3 (12-15): arc flash. Every fault the protection clears (or fails to) releases energy at the fault for as long as it
 * takes the breaker to open: incident energy by the Lee method, E = 5.12e5 x V(kV) x I(kA) x t / D^2 (cal/cm^2,
 * D in mm). The flash you see scales with it (sparks, flame, a blinding flash, fire round the gear for big ones);
 * anyone standing near takes burns by the energy at THEIR distance minus what their arc-rated PPE stops. A clean
 * fast trip is a pop; a slow upstream backup at 13.8 kV is lethal at arm's length. 1.2 cal/cm^2 is the onset of a
 * second-degree burn (the arc-flash boundary).
 */
public final class ArcFlash {
    private ArcFlash() {}

    public static final DamageSource ARC = new DamageSource("irextras.arcflash").setFireDamage().setDamageBypassesArmor();

    /** cal/cm^2 at distance mm */
    public static double energy(double kv, double kA, double t, double mm) {
        return 5.12e5 * kv * kA * Math.min(2.0, t) / Math.max(300, mm) / Math.max(300, mm);
    }

    /** NFPA 70E PPE category for an energy (0 = none needed, 5 = more than 40 cal: no PPE is enough) */
    public static int category(double cal) { return cal < 1.2 ? 0 : cal <= 4 ? 1 : cal <= 8 ? 2 : cal <= 25 ? 3 : cal <= 40 ? 4 : 5; }

    /** distance (m) at which the energy falls to 1.2 cal/cm^2 */
    public static double boundary(double kv, double kA, double t) { return Math.sqrt(5.12e5 * kv * kA * Math.min(2.0, t) / 1.2) / 1000.0; }

    /** the Protection Study's line */
    static String studyLine(Elec.Level lv, double amps, double t) {
        if (lv == null) return "";
        double kv = lv.volts / 1000.0, ka = amps / 1000.0, e = energy(kv, ka, t, 455), e9 = energy(kv, ka, t, 910);
        int c = category(e);
        return String.format(Locale.ROOT, "%s⚡ ARC FLASH: %.1f cal/cm² at 455 mm, %.1f at 910 mm (cleared in %.2f s) · %s · boundary %.1f m",
                c >= 4 ? "§c" : c >= 2 ? "§e" : "§7", e, e9, t, c == 0 ? "no arc PPE needed" : c == 5 ? "NO PPE IS ENOUGH - work it dead only" : "PPE CATEGORY " + c, boundary(kv, ka, t));
    }

    /** the fault at node `at` released its energy for t seconds */
    public static void fault(World w, long at, Elec.Level lv, double amps, double t, String what) {
        if (lv == null || amps <= 0) return;
        BlockPos p = BlockPos.fromLong(at);
        if (!w.isBlockLoaded(p)) return;
        double kv = lv.volts / 1000.0, ka = amps / 1000.0;
        flash(w, p, energy(kv, ka, t, 455), boundary(kv, ka, t), (m) -> energy(kv, ka, t, m), what + String.format(Locale.ROOT, " (%s, %.2f s)", Elec.si(amps, "A"), t));
    }

    /** an arc of known energy at 455 mm (disconnector opened on load, a terminal shorted): the same effects */
    public static void flash(World w, BlockPos p, double e455, String what) {
        double k = e455 * 455 * 455;
        flash(w, p, e455, Math.sqrt(k / 1.2) / 1000.0, (m) -> k / Math.max(300, m) / Math.max(300, m), what);
    }

    private static void flash(World w, BlockPos p, double e455, double bound, java.util.function.DoubleUnaryOperator atMm, String what) {
        double x = p.getX() + 0.5, y = p.getY() + 0.5, z = p.getZ() + 0.5;
        int c = category(e455);
        if (w instanceof WorldServer ws) {
            ws.spawnParticle(EnumParticleTypes.FIREWORKS_SPARK, x, y, z, 20 + 30 * c, 0.3, 0.3, 0.3, 0.25 + 0.1 * c);
            ws.spawnParticle(EnumParticleTypes.FLAME, x, y, z, 6 + 10 * c, 0.4, 0.4, 0.4, 0.05);
            ws.spawnParticle(EnumParticleTypes.SMOKE_LARGE, x, y + 0.4, z, 4 + 6 * c, 0.4, 0.3, 0.4, 0.02);
            if (c >= 2) ws.spawnParticle(EnumParticleTypes.EXPLOSION_LARGE, x, y, z, c - 1, 0.3, 0.3, 0.3, 0);
            if (c >= 3) w.addWeatherEffect(new net.minecraft.entity.effect.EntityLightningBolt(w, x, y, z, true));   // the blinding flash (effect only)
        }
        w.playSound(null, p, com.dogpound.railmap.ModSounds.ARC_FLASH, SoundCategory.BLOCKS, Math.min(4f, 1f + c), c >= 3 ? 0.7f : 1.0f);
        if (c >= 4)                                                                 // a big one sets the area round the gear alight
            for (EnumFacing f : EnumFacing.HORIZONTALS) {
                BlockPos q = p.offset(f);
                if (w.isAirBlock(q) && w.getBlockState(q.down()).isSideSolid(w, q.down(), EnumFacing.UP) && w.rand.nextInt(3) == 0) w.setBlockState(q, Blocks.FIRE.getDefaultState());
            }
        double reach = Math.min(24, Math.max(2, bound * 1.5));
        for (EntityPlayer pl : w.getEntitiesWithinAABB(EntityPlayer.class, new net.minecraft.util.math.AxisAlignedBB(p).grow(reach))) {
            double m = Math.max(0.3, pl.getDistance(x, y, z));
            double e = atMm.applyAsDouble(m * 1000);
            int worn = 0;
            double rating = 0;
            for (EntityEquipmentSlot s : new EntityEquipmentSlot[]{EntityEquipmentSlot.HEAD, EntityEquipmentSlot.CHEST, EntityEquipmentSlot.LEGS, EntityEquipmentSlot.FEET}) {
                ItemStack st = pl.getItemStackFromSlot(s);
                if (st.getItem() instanceof ItemArcSuit a) { worn++; rating = rating == 0 ? a.atpv : Math.min(rating, a.atpv); }
            }
            // each missing piece leaves a quarter of you bare; a suit rated below the energy lets the rest through
            double bare = e * (4 - worn) / 4.0, through = worn == 0 ? 0 : Math.max(0, e - rating) * worn / 4.0;
            double burn = bare + through;
            String msg;
            if (burn >= 1.2) {
                float dmg = (float) Math.min(60, 1.5 * burn + 1);
                pl.attackEntityFrom(ARC, dmg);
                if (burn > 4) pl.setFire((int) Math.min(8, burn / 4));
                if (pl.getItemStackFromSlot(EntityEquipmentSlot.HEAD).isEmpty() || !(pl.getItemStackFromSlot(EntityEquipmentSlot.HEAD).getItem() instanceof ItemArcSuit))
                    pl.addPotionEffect(new PotionEffect(MobEffects.BLINDNESS, 60 + (int) Math.min(200, burn * 10), 0));
                msg = String.format(Locale.ROOT, "§c§l⚡ ARC FLASH§r§c %.1f cal/cm² at %.1f m - you were burnt (%s)%s", e, m, worn == 0 ? "no arc PPE" : worn + "/4 PPE pieces, rated " + (int) rating + " cal",
                        category(e) >= 1 ? " - needs PPE CAT " + Math.min(4, category(e)) : "");
            } else if (e >= 1.2) msg = String.format(Locale.ROOT, "§e⚡ ARC FLASH %.1f cal/cm² at %.1f m - your arc-rated PPE (%d cal) took it", e, m, (int) rating);
            else msg = String.format(Locale.ROOT, "§7⚡ arc flash nearby (%.2f cal/cm² where you stand)", e);
            pl.sendMessage(new TextComponentString(msg + " §8[" + what + "]"));
        }
        Protection.event(w, String.format(Locale.ROOT, "ARC FLASH %d %d %d: %.1f cal/cm² @455 mm, CAT %s, boundary %.1f m - %s", p.getX(), p.getY(), p.getZ(), e455,
                c == 5 ? ">4" : String.valueOf(c), bound, what));
    }
}
