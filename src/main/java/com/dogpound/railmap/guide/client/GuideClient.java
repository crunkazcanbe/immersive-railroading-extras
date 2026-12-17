package com.dogpound.railmap.guide.client;

import com.dogpound.railmap.RailMap;
import com.dogpound.railmap.guide.GuideBook;
import com.dogpound.railmap.guide.ItemGuide;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.RayTraceResult;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.input.Keyboard;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** the handbook's client side: the G key (open / open the page of what you look at or hover), bookmarks, its model */
@Mod.EventBusSubscriber(modid = RailMap.MODID, value = Side.CLIENT)
public final class GuideClient {
    private GuideClient() {}

    public static KeyBinding KEY;
    /** where the reader left off, and the bookmarks (entry ids), kept in config/irextras_guide.txt */
    public static String lastEntry = "";
    public static int lastSpread;
    public static final List<String> BOOKMARKS = new ArrayList<>();
    private static boolean loaded;

    public static void init() {
        KEY = new KeyBinding("key.irextras.guide", Keyboard.KEY_G, "key.categories.irextras");
        ClientRegistry.registerKeyBinding(KEY);
        ItemGuide.opener = () -> open(null);
    }

    @SubscribeEvent
    public static void models(ModelRegistryEvent e) {
        if (ItemGuide.INSTANCE != null)
            ModelLoader.setCustomModelResourceLocation(ItemGuide.INSTANCE, 0, new ModelResourceLocation(ItemGuide.id(), "inventory"));
    }

    /** open the book: at an entry, or where the reader left off */
    public static void open(String entry) {
        load();
        GuideBook.ensure();
        Minecraft mc = Minecraft.getMinecraft();
        mc.displayGuiScreen(new GuiGuide(entry));
    }

    /** G in the world: the page of the IR Extras block you look at, else the book where you left it; sneak + G clears the hologram */
    @SubscribeEvent
    public static void key(InputEvent.KeyInputEvent e) {
        Minecraft mc = Minecraft.getMinecraft();
        if (KEY == null || !KEY.isPressed() || mc.player == null || mc.currentScreen != null) return;
        if (mc.player.isSneaking() && GuideHologram.active()) { GuideHologram.clear(true); return; }
        RayTraceResult r = mc.objectMouseOver;
        if (r != null && r.typeOfHit == RayTraceResult.Type.BLOCK) {
            IBlockState s = mc.world.getBlockState(r.getBlockPos());
            ItemStack st = s.getBlock().getPickBlock(s, r, mc.world, r.getBlockPos(), mc.player);
            GuideBook.Entry en = entryFor(st);
            if (en == null && s.getBlock() instanceof com.dogpound.railmap.big.BlockBigPart) {   // a full-size machine's invisible part: its master's page
                net.minecraft.tileentity.TileEntity t = mc.world.getTileEntity(r.getBlockPos());
                if (t instanceof com.dogpound.railmap.big.TileBigPart p && p.master() != null) {
                    IBlockState m = mc.world.getBlockState(p.master());
                    en = entryFor(new ItemStack(m.getBlock()));
                }
            }
            if (en != null) { open(en.id); return; }
        }
        open(null);
    }

    /** G over an item in any inventory screen: its page */
    @SubscribeEvent
    public static void guiKey(GuiScreenEvent.KeyboardInputEvent.Pre e) {
        if (KEY == null || !(e.getGui() instanceof GuiContainer g) || !Keyboard.getEventKeyState()) return;
        if (Keyboard.getEventKey() != KEY.getKeyCode() || KEY.getKeyCode() == 0) return;
        Slot s = g.getSlotUnderMouse();
        if (s == null || !s.getHasStack()) return;
        GuideBook.Entry en = entryFor(s.getStack());
        if (en == null) return;
        open(en.id);
        e.setCanceled(true);
    }

    public static GuideBook.Entry entryFor(ItemStack st) {
        if (st == null || st.isEmpty() || st.getItem().getRegistryName() == null) return null;
        return GuideBook.forItem(st.getItem().getRegistryName().toString(), st.getMetadata());
    }

    // ---- bookmarks / last page --------------------------------------------------------------------------------------
    private static File file() { return new File(Minecraft.getMinecraft().gameDir, "config/irextras_guide.txt"); }

    static void load() {
        if (loaded) return;
        loaded = true;
        try {
            File f = file();
            if (!f.exists()) return;
            for (String l : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                if (l.startsWith("last=")) {
                    String[] p = l.substring(5).split(":");
                    lastEntry = p[0];
                    lastSpread = p.length > 1 ? Integer.parseInt(p[1].trim()) : 0;
                } else if (l.startsWith("mark=")) BOOKMARKS.add(l.substring(5).trim());
            }
        } catch (Exception ex) { RailMap.LOG.warn("[IR Extras] guide bookmarks unreadable: {}", ex.toString()); }
    }

    static void save() {
        try {
            List<String> l = new ArrayList<>();
            l.add("last=" + lastEntry + ":" + lastSpread);
            for (String b : BOOKMARKS) l.add("mark=" + b);
            File f = file();
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), l, StandardCharsets.UTF_8);
        } catch (Exception ex) { RailMap.LOG.warn("[IR Extras] guide bookmarks not saved: {}", ex.toString()); }
    }
}
