package com.dogpound.railmap.grid;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.RailMapTab;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;

import java.util.List;

/**
 * Unit substation kit (requested feature): drops a complete, correctly built 13.8 kV -> 480 V substation in front of you,
 * laid out like a real one along the direction you face:
 *
 *   in -> [MV cable] -> [MV breaker] -> [transformer] -+
 *          + earthing    + relay on top                    +-> [LV cable] -> [LV breaker] -> [LV cable] -> [LV cable] -> out
 *          + arrester                                          + earthing     + relay on top   + energy meter
 *
 * Panels face the aisle on your right. Feed the first cable from a 13.8 kV supply, take 480 V from the last one.
 */
public class ItemSubstationKit extends Item {
    /** R2: the traction version - same bay, but a Traction Transformer (25 kV single phase) and a Track Feeder at the end */
    final boolean traction;

    public ItemSubstationKit() { this(false); }

    public ItemSubstationKit(boolean traction) {
        this.traction = traction;
        String id = traction ? "traction_substation_kit" : "substation_kit";
        setRegistryName(RailMap.MODID, id);
        setTranslationKey(RailMap.MODID + "." + id);
        setCreativeTab(RailMapTab.INSTANCE);
        setMaxStackSize(16);
    }

    @Override
    public void addInformation(ItemStack s, World w, List<String> tip, ITooltipFlag f) {
        if (traction) {
            tip.add("§7Right-click beside the track: builds a 25 kV traction substation ahead of you");
            tip.add("§7(HV breaker + relay, traction transformer, feeder breaker + relay, meter, Track Feeder at the far end)");
            tip.add("§7Put the far end under the contact wire: the feeder energises that OLE section");
            return;
        }
        tip.add("§7Right-click the ground: builds a 13.8 kV → 480 V unit substation ahead of you");
        tip.add("§7(6 long × 4 wide: breakers, relays, transformer, earthing, arrester, meter)");
    }

    /** {along, across (+ = right), up, kind, facing: 0 = panel to the right aisle, 1 = forward, 2 = left}.
     *  The transformer faces forward, so its primary (back) meets the MV breaker and its 480 V leaves from its right side;
     *  protection relays sit on top of their breakers; no cable ever enters a control panel. */
    private static final Object[][] LAYOUT = {
            {0, 0, 0, GridKind.CABLE, 0}, {0, 1, 0, GridKind.EARTHING, 0}, {0, -1, 0, GridKind.ARRESTER, 2},
            {1, 0, 0, GridKind.BREAKER, 0}, {1, 0, 1, GridKind.RELAY, 0},
            {2, 0, 0, GridKind.TRANSFORMER, 1},
            {2, 1, 0, GridKind.CABLE, 0}, {2, 2, 0, GridKind.EARTHING, 0},
            {3, 1, 0, GridKind.BREAKER, 0}, {3, 1, 1, GridKind.RELAY, 0},
            {4, 1, 0, GridKind.CABLE, 0}, {4, 2, 0, GridKind.METER, 0},
            {5, 1, 0, GridKind.CABLE, 0},
    };

    /** the 69 kV incomer and the 25 kV side need HV-insulated cable (the default 15 kV MV cable flashes over there) */
    private static final Elec.Spec HV = new Elec.Spec(Elec.Material.COPPER, 150, Elec.Cores.SINGLE, Elec.Insulation.HV);

    /** R2 traction substation: the same bay, TRACTION transformer, and the last cable lands in a Track Feeder's back */
    private static final Object[][] TRACTION_LAYOUT = {
            {0, 0, 0, GridKind.CABLE, 0}, {0, 1, 0, GridKind.EARTHING, 0}, {0, -1, 0, GridKind.ARRESTER, 2},
            {1, 0, 0, GridKind.BREAKER, 0}, {1, 0, 1, GridKind.RELAY, 0},
            {2, 0, 0, GridKind.TRACTION, 1},
            {2, 1, 0, GridKind.CABLE, 0}, {2, 2, 0, GridKind.EARTHING, 0},
            {3, 1, 0, GridKind.BREAKER, 0}, {3, 1, 1, GridKind.RELAY, 0},
            {4, 1, 0, GridKind.CABLE, 0}, {4, 2, 0, GridKind.METER, 0},
            {5, 1, 0, GridKind.FEEDER, 1},
    };

    private static BlockPos at(BlockPos base, EnumFacing fwd, EnumFacing right, Object[] e) {
        return base.offset(fwd, (Integer) e[0]).offset(right, (Integer) e[1]).up((Integer) e[2]);
    }

    @Override
    public EnumActionResult onItemUse(EntityPlayer p, World w, BlockPos pos, EnumHand hand, EnumFacing side, float hx, float hy, float hz) {
        if (w.isRemote) return EnumActionResult.SUCCESS;
        EnumFacing fwd = p.getHorizontalFacing(), right = fwd.rotateY();
        BlockPos base = w.getBlockState(pos).getBlock().isReplaceable(w, pos) ? pos : pos.offset(side);
        Object[][] layout = traction ? TRACTION_LAYOUT : LAYOUT;
        for (Object[] e : layout) {
            BlockPos at = at(base, fwd, right, e);
            if (!w.getBlockState(at).getBlock().isReplaceable(w, at)) {
                p.sendStatusMessage(new TextComponentString("§cNo room: something is in the way at " + at.getX() + " " + at.getY() + " " + at.getZ() + " (needs 6 long × 4 wide × 2 high clear ahead)"), true);
                return EnumActionResult.FAIL;
            }
        }
        for (Object[] e : layout) {
            GridKind k = (GridKind) e[3];
            Block b = Block.REGISTRY.getObject(new ResourceLocation(RailMap.MODID, k.id));
            if (!(b instanceof BlockGrid)) continue;
            BlockPos at = at(base, fwd, right, e);
            IBlockState st = b.getDefaultState();
            int face = (Integer) e[4];
            if (k != GridKind.CABLE) st = st.withProperty(BlockGrid.FACING, face == 1 ? fwd : face == 2 ? right.getOpposite() : right);
            else if (traction) st = BlockGrid.cableState(st, HV);     // the HV cable look
            w.setBlockState(at, st, 3);
            if (traction && k == GridKind.CABLE) {
                // during an item use Forge captures block snapshots and runs onBlockAdded of TE-less blocks (cables) only
                // after we return - so add the node now; its own add later keeps it (computeIfAbsent) with this spec
                GridData d = GridData.get(w);
                d.add(at, k);
                d.node(at).spec = HV.key();
            }
        }
        if (!p.capabilities.isCreativeMode) p.getHeldItem(hand).shrink(1);
        if (traction) {
            p.sendMessage(new TextComponentString("§a⚡ Traction substation built: HV in at the first cable, 25 kV out of the Track Feeder at the far end - it feeds the contact wire within 4 blocks of it. Breakers have relays, both sides are earthed, the HV side has a surge arrester."));
            return EnumActionResult.SUCCESS;
        }
        p.sendMessage(new TextComponentString("§a⚡ Unit substation built: 13.8 kV in at the first cable, 480 V out at the last. Breakers have relays, both sides are earthed, the MV side has a surge arrester."));
        return EnumActionResult.SUCCESS;
    }
}
