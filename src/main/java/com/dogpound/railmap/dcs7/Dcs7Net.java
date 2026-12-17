package com.dogpound.railmap.dcs7;

import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

/** batch 7 E's own network channel (from Dcs7Registry's block registration, preInit): no shared packet ids */
public final class Dcs7Net {
    private Dcs7Net() {}

    public static SimpleNetworkWrapper NET;

    static void init() {
        if (NET != null) return;
        NET = NetworkRegistry.INSTANCE.newSimpleChannel("irextras_dcs7");
        NET.registerMessage(PacketDcs7.Handler.class, PacketDcs7.class, 0, Side.CLIENT);
        NET.registerMessage(PacketDcs7.Handler.class, PacketDcs7.class, 1, Side.SERVER);
    }
}
