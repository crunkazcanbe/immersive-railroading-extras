package com.dogpound.railmap.dcs7.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.dcs7.Dcs7Net;
import com.dogpound.railmap.dcs7.Dcs7Registry;
import com.dogpound.railmap.dcs7.PacketDcs7;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/** batch 7 E client: item models and the screens the server opens / feeds */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class Dcs7Client {
    private Dcs7Client() {}

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        for (Block b : Dcs7Registry.BLOCKS)
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(b), 0, new ModelResourceLocation(b.getRegistryName(), "inventory"));
        if (Dcs7Registry.pendant != null) ModelLoader.setCustomModelResourceLocation(Dcs7Registry.pendant, 0, new ModelResourceLocation(RailMap.MODID + ":teach_pendant", "inventory"));
    }

    static void send(PacketDcs7 p) { if (Dcs7Net.NET != null) Dcs7Net.NET.sendToServer(p); }

    public static void receive(NBTTagCompound t) {
        Minecraft mc = Minecraft.getMinecraft();
        NBTTagCompound d = t.getCompoundTag("d");
        BlockPos pos = BlockPos.fromLong(t.getLong("pos"));
        boolean pend = t.getBoolean("pend");
        switch (t.getString("op")) {
            case "open" -> mc.displayGuiScreen(new GuiDcs7(pos, d, pend));
            case "screen" -> { if (mc.currentScreen instanceof GuiDcs7 g && g.pos.equals(pos) && g.pend == pend) g.update(d); }
            default -> { }
        }
    }
}
