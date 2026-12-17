package com.dogpound.railmap.big;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.controls.IControlled;
import com.dogpound.railmap.grid.ItemScrewdriver;
import com.dogpound.railmap.grid.Panel;
import com.dogpound.railmap.item.ItemSignalWrench;
import com.dogpound.railmap.wire.ItemWire;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * A click on a full-size machine's console works the console control you aim at, never one on a local station or a
 * bin standing behind the console (GearEvents takes the nearest control anywhere along your aim, which on a one-block
 * machine is right, here not). Runs before GearEvents and settles the click itself.
 */
@Mod.EventBusSubscriber(modid = RailMap.MODID)
public final class BigEvents {
    private BigEvents() {}

    /** the master of the full-size machine at p (its console, a frame block or a port), or null */
    static net.minecraft.util.math.BlockPos masterOf(net.minecraft.world.World w, net.minecraft.util.math.BlockPos p) {
        if (Big.specAt(w, p) != null) return p;
        net.minecraft.tileentity.TileEntity te = w.getTileEntity(p);
        net.minecraft.util.math.BlockPos m = te instanceof TileBigPart t ? t.master() : te instanceof TileBigPort tp ? tp.master()
                : com.dogpound.railmap.factory.block.BlockCasing.ownerOf(w, p);
        return m != null && Big.specAt(w, m) != null ? m : null;
    }

    /**
     * Breakdown repairs (requested feature), anywhere on the machine:
     * multimeter = diagnosis (fault code, failed part, what to do); screwdriver / Signal Wrench = take the burnt part
     * out (electrical / mechanical); the right IR Extras part = fit the new one; screwdriver again = reset its breaker.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void repair(PlayerInteractEvent.RightClickBlock e) {
        net.minecraft.world.World w = e.getWorld();
        net.minecraft.util.math.BlockPos m = masterOf(w, e.getPos());
        com.dogpound.railmap.wire.Terminal t = m == null ? null : Big.termAt(w, m);
        if (t == null && w.getTileEntity(e.getPos()) instanceof com.dogpound.railmap.wire.IWiredGear sg && sg.term().fail != null) {
            m = e.getPos(); t = sg.term();                                       // one-block gear with a failed part: the same hand repair
        }
        if (t == null) return;
        Gear g = gear(w, m, t);
        net.minecraft.item.ItemStack st = e.getItemStack();
        Item held = st.getItem();
        EntityPlayer p = e.getEntityPlayer();
        String say;
        net.minecraft.util.SoundEvent snd = null;
        if (held == com.dogpound.railmap.proxy.CommonProxy.multimeter) {
            say = t.diagnose(g.wiredName());
            snd = net.minecraft.init.SoundEvents.UI_BUTTON_CLICK;
        } else if (held instanceof ItemScrewdriver && t.burnt && t.fail == null) {       // burnt before parts existed: same flow, a new board
            t.fail = com.dogpound.railmap.wire.Terminal.Fail.PCB; t.failWhy = "burnt out";
            say = t.removePart(false);
            snd = net.minecraft.init.SoundEvents.BLOCK_IRON_TRAPDOOR_OPEN;
        } else if (t.fail != null && (held instanceof ItemScrewdriver || held instanceof ItemSignalWrench || held instanceof com.dogpound.railmap.item.ItemPart)
                && com.dogpound.railmap.cabinet.Cabinet.needDoorOpen(w.getTileEntity(m)) != null) {
            say = com.dogpound.railmap.cabinet.Cabinet.needDoorOpen(w.getTileEntity(m));   // 12-12b: parts are behind its door
        } else if (t.fail != null && !t.failOut && (held instanceof ItemScrewdriver || held instanceof ItemSignalWrench)) {
            say = t.removePart(held instanceof ItemSignalWrench);
            snd = t.failOut ? net.minecraft.init.SoundEvents.BLOCK_ANVIL_USE : null;
        } else if (t.fail != null && held instanceof com.dogpound.railmap.item.ItemPart) {
            boolean out = t.failOut;
            String need = t.fail.partName();
            say = t.fitPart(com.dogpound.railmap.item.ItemPart.part(st).name(), w, m, g.wiredName());
            if (say == null) say = out ? "§eWrong part - this needs a new " + need : "§eTake the burnt part out first (" + t.fail.tool() + ")";
            else { if (!p.capabilities.isCreativeMode) st.shrink(1); snd = net.minecraft.init.SoundEvents.BLOCK_IRON_TRAPDOOR_CLOSE; if (!w.isRemote) com.dogpound.railmap.infra.Faults.repaired(w, m); }
        } else if (held instanceof ItemScrewdriver && t.tripped && t.fail == null) {
            say = t.resetTrip(g.wiredName());
            snd = com.dogpound.railmap.ModSounds.BREAKER_CLOSE;
        } else return;
        e.setCanceled(true);
        e.setCancellationResult(EnumActionResult.SUCCESS);
        if (w.isRemote) return;
        if (say != null) p.sendStatusMessage(new TextComponentString(say), true);
        if (snd != null) w.playSound(null, e.getPos(), snd, net.minecraft.util.SoundCategory.BLOCKS, 0.9f, 1f);
        g.gearChanged();
        w.notifyBlockUpdate(m, w.getBlockState(m), w.getBlockState(m), 3);
    }

    /** what the repair talks to: wired gear, or an expanded factory plant (its own name, save + sync) */
    interface Gear { String wiredName(); void gearChanged(); }
    private static Gear gear(net.minecraft.world.World w, net.minecraft.util.math.BlockPos m, com.dogpound.railmap.wire.Terminal t) {
        if (w.getTileEntity(m) instanceof com.dogpound.railmap.wire.IWiredGear g) return new Gear() { public String wiredName() { return g.wiredName(); } public void gearChanged() { g.gearChanged(); } };
        com.dogpound.railmap.factory.machine.TileMachine tm = (com.dogpound.railmap.factory.machine.TileMachine) w.getTileEntity(m);
        return new Gear() { public String wiredName() { return tm.wiredName(); } public void gearChanged() { tm.bigTermChanged(); } };
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void click(PlayerInteractEvent.RightClickBlock e) {
        EntityPlayer p = e.getEntityPlayer();
        if (p.isSneaking() || !BlockBigMachine.formed(e.getWorld().getBlockState(e.getPos()))) return;
        Item held = e.getItemStack().getItem();
        if (held instanceof ItemWire || held instanceof ItemScrewdriver || held instanceof ItemSignalWrench
                || held == com.dogpound.railmap.proxy.CommonProxy.multimeter) return;
        if (!(e.getWorld().getTileEntity(e.getPos()) instanceof IControlled m)) return;
        // the console's controls are inside its block: anything up to where your aim leaves the block counts
        Vec3d eye = p.getPositionEyes(1f), far = eye.add(p.getLook(1f).scale(8));
        net.minecraft.util.math.RayTraceResult out = new net.minecraft.util.math.AxisAlignedBB(e.getPos()).calculateIntercept(far, eye);
        double reach = out == null ? 6 * 16 : eye.distanceTo(out.hitVec) * 16 + 0.6;
        Panel.C c = Big.aim(m, p, reach);
        if (c == null && IControlled.aimed(m, p) == null) return;             // nothing anywhere: the block's own click
        e.setCanceled(true);
        e.setCancellationResult(EnumActionResult.SUCCESS);
        if (e.getWorld().isRemote || c == null) return;
        String r = IControlled.operate(m, c.id, p);
        if (r != null && !r.isEmpty()) p.sendStatusMessage(new TextComponentString(r), true);
    }
}
