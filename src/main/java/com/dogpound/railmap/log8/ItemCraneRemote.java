package com.dogpound.railmap.log8;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.List;

/**
 * Crane Radio Remote (batch 8 #17): the overhead crane's belly box - strap, two 2-step joysticks (bridge + trolley,
 * hoist), START, E-STOP mushroom, horn, LATCH / RELEASE, anti-sway and micro-speed switches, a display. Sneak +
 * right-click an Overhead Crane panel pairs it; right-click opens its face. While the face is open the joysticks are
 * sent every two ticks; the crane stops the moment they stop arriving (link loss), out of range or when the box is
 * no longer in hand.
 */
public class ItemCraneRemote extends Item {
    public ItemCraneRemote() {
        setRegistryName(RailMap.MODID, "crane_remote");
        setTranslationKey(RailMap.MODID + ".crane_remote");
        setCreativeTab(RailMapTab.INSTANCE);
        setMaxStackSize(1);
    }

    public static int serial(ItemStack s) {
        NBTTagCompound t = s.getTagCompound();
        if (t == null) { t = new NBTTagCompound(); s.setTagCompound(t); }
        if (!t.hasKey("serial")) t.setInteger("serial", 2000 + (int) (Math.random() * 7999));
        return t.getInteger("serial");
    }

    public static BlockPos crane(ItemStack s) { NBTTagCompound t = s.getTagCompound(); return t != null && t.hasKey("crane") ? BlockPos.fromLong(t.getLong("crane")) : null; }

    @Override
    public EnumActionResult onItemUse(EntityPlayer p, World w, BlockPos pos, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        TileEntity te = w.getTileEntity(pos);
        if (!(te instanceof TileBridgeCrane c)) return EnumActionResult.PASS;
        if (!w.isRemote) {
            ItemStack s = p.getHeldItem(hand);
            int sn = serial(s);
            s.getTagCompound().setLong("crane", pos.toLong());
            c.paired(sn, p);
            p.sendStatusMessage(new TextComponentString("§aBelly box " + sn + " paired to " + c.wiredName() + " - put the panel's CONTROL selector on RADIO"), true);
        }
        return EnumActionResult.SUCCESS;
    }

    @Override
    public ActionResult<ItemStack> onItemRightClick(World w, EntityPlayer p, EnumHand hand) {
        ItemStack s = p.getHeldItem(hand);
        if (w.isRemote) com.dogpound.railmap.log8.client.GuiCraneRemote.open();
        return new ActionResult<>(EnumActionResult.SUCCESS, s);
    }

    static ItemStack held(EntityPlayer p) {
        for (EnumHand h : EnumHand.values()) if (p.getHeldItem(h).getItem() instanceof ItemCraneRemote) return p.getHeldItem(h);
        return ItemStack.EMPTY;
    }

    /** server: a "joy" packet from the face */
    static void server(EntityPlayerMP p, NBTTagCompound t) {
        if (!t.getString("op").equals("joy")) return;
        NBTTagCompound out = new NBTTagCompound();
        out.setString("op", "crane");
        ItemStack s = held(p);
        if (s.isEmpty()) out.setString("err", "NO BELLY BOX IN HAND");
        else {
            BlockPos at = crane(s);
            out.setInteger("serial", serial(s));
            TileEntity te = at == null || !p.world.isBlockLoaded(at) ? null : p.world.getTileEntity(at);
            if (!(te instanceof TileBridgeCrane c)) out.setString("err", at == null ? "NOT PAIRED - SNEAK + RIGHT-CLICK A CRANE PANEL" : "NO LINK - CRANE NOT LOADED");
            else {
                double[] h = c.hook();
                double d = Math.sqrt(p.getDistanceSq(h[0], p.posY, h[2]));
                if (d > Log8Config.remoteRange) out.setString("err", String.format(java.util.Locale.ROOT, "OUT OF RANGE %.0f M", d));
                else {
                    String r = c.radio(p, serial(s), t.getInteger("b"), t.getInteger("t"), t.getInteger("h"), t.getString("btn"));
                    if (r != null && !r.isEmpty()) p.sendStatusMessage(new TextComponentString(r), true);
                }
                out.setTag("s", c.remoteState(p));
            }
        }
        PacketLog8.NET.sendTo(new PacketLog8(out), p);
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> tip, ITooltipFlag flag) {
        tip.add("§7Radio belly box for an Overhead Bridge Crane");
        BlockPos c = crane(s);
        tip.add(c == null ? "§8Not paired: sneak + right-click a crane panel" : "§aPaired to the crane at " + c.getX() + " " + c.getY() + " " + c.getZ());
        tip.add("§8Right-click: the joysticks. Panel CONTROL on RADIO.");
    }
}
