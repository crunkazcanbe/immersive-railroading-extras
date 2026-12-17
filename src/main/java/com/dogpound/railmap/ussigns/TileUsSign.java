package com.dogpound.railmap.ussigns;

import com.dogpound.railmap.settings.Setting;
import com.dogpound.railmap.settings.SettingsStore;
import com.dogpound.railmap.signal.IScalable;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;

import java.util.*;

/**
 * One US railroad sign. The block decides the category (crossing / authority / speed / lineside / station), the tile
 * holds which face it shows, the face's editable fields, crossbuck plates and the look. Pick the face in the Settings
 * Console (bare-hand right-click or sneak + wrench) or sneak + mouse wheel while looking at it.
 * Signs with a speed role (speed boards, slow-order boards, flags) are read by train protection - see {@link #ALL}.
 */
public class TileUsSign extends TileEntity implements IScalable, com.dogpound.railmap.settings.ISettingsHolder {
    /** every loaded US sign per dimension, for train protection (auto/Wayside) */
    public static final Map<Integer, Set<TileUsSign>> ALL = new HashMap<>();

    private final SettingsStore cfg = new SettingsStore(this);
    private UsSign.Cat cat;
    private float scale = 1f;

    static final String[] POSTS = {"Galvanized", "Black", "Green", "White", "Rust", "Wood"};
    static final int[] POST_RGB = {0x9AA0A6, 0x1E1F22, 0x2F5A3A, 0xE8E8E8, 0x7A4A2C, 0x6B4A2B};

    public TileUsSign() {}

    public UsSign.Cat cat() {
        if (cat == null && world != null && world.getBlockState(pos).getBlock() instanceof BlockUsSign b) cat = b.cat;
        return cat == null ? UsSign.Cat.CROSSING : cat;
    }

    public UsSign face() { return UsSign.byName(cfg.text("face"), cat()); }

    public String field(int i) {
        UsSign f = face();
        String v = cfg.has("f" + i) ? cfg.text("f" + i) : i < f.fieldDefaults.length ? f.fieldDefaults[i] : "";
        return v;
    }

    public String[] legend() { return face().render(new String[]{field(0), field(1), field(2)}); }

    public int tracksPlate() { return cfg.num("tracks"); }
    public boolean exemptPlate() { return cfg.bool("exempt"); }
    public boolean glows() { return cfg.bool("glow"); }
    public boolean twoSided() { return cfg.bool("both"); }
    public double lift() { return Math.max(0, cfg.num("lift")) / 16.0; }
    public int postColour() { String p = cfg.text("post"); for (int i = 0; i < POSTS.length; i++) if (POSTS[i].equals(p)) return POST_RGB[i]; return POST_RGB[0]; }

    /** km/h a train is held to from this sign, for train protection: <0 = not a limit */
    public double limitKmh() {
        UsSign f = face();
        if (f.role != UsSign.Role.LIMIT) return -1;
        double mph = Double.MAX_VALUE;
        for (int i = 0; i < f.fieldNames.length; i++) {
            String digits = field(i).replaceAll("[^0-9]", "");
            if (!digits.isEmpty() && f.fieldNames[i].toLowerCase(Locale.ROOT).contains("mph")) mph = Math.min(mph, Integer.parseInt(digits.length() > 3 ? digits.substring(0, 3) : digits));
        }
        return mph == Double.MAX_VALUE ? -1 : Math.max(3, mph) * 1.609344;
    }

    /** the next / previous face in this block's category (sneak + mouse wheel) */
    public String nextFaceLabel(boolean back) {
        List<UsSign> l = cat().faces();
        int i = Math.max(0, l.indexOf(face()));
        return l.get(((i + (back ? -1 : 1)) % l.size() + l.size()) % l.size()).label;
    }

    // ---- Settings Console --------------------------------------------------------------
    @Override public String settingsTitle() { return cat().label; }
    @Override public SettingsStore settings() { return cfg; }

    @Override
    public List<Setting> settingDefs() {
        List<Setting> l = new ArrayList<>();
        List<UsSign> faces = cat().faces();
        String[] labels = new String[faces.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = faces.get(i).label;
        l.add(Setting.choice("Sign", "face", "Which sign", "Sneak + mouse wheel while looking at it also flips through them", labels[0], labels));
        UsSign f = UsSign.byName(cfg.text("face").isEmpty() ? labels[0] : cfg.text("face"), cat());
        for (int i = 0; i < f.fieldNames.length; i++)
            l.add(Setting.text("Sign", "f" + i, f.fieldNames[i], "What the sign says here", f.fieldDefaults[i], 24));
        if (f.shape == UsSign.Shape.CROSSBUCK || f.shape == UsSign.Shape.CROSSBUCK_YIELD || f.shape == UsSign.Shape.CROSSBUCK_STOP) {
            l.add(Setting.num("Sign", "tracks", "Number-of-tracks plate", "R15-2P under the crossbuck; 0 or 1 = no plate", 0, 0, 9, 1, "tracks"));
            l.add(Setting.bool("Sign", "exempt", "EXEMPT plate", "R15-3P: buses and hazmat trucks need not stop", false));
        }
        if (f.role != UsSign.Role.NONE) l.add(Setting.info("Sign", "Train protection", switch (f.role) {
            case LIMIT -> limitKmh() > 0 ? "holds trains to " + Math.round(limitKmh() / 1.609344) + " mph from here" : "type a speed to make it a limit";
            case STOP -> "trains must stop short of it (PTC brakes them)";
            case RESUME -> "lifts the last speed limit";
            default -> "advance warning only - the limit is at the next board";
        }));
        l.add(Setting.bool("Look", "glow", "Reflective (bright at night)", "Real signs are retroreflective", true));
        l.add(Setting.bool("Look", "both", "Face on both sides", "Off = galvanized back, like the real thing", false));
        l.add(Setting.num("Post", "lift", "Raise the sign", "Taller post, in pixels", 0, 0, 32, 2, "px"));
        l.add(Setting.choice("Post", "post", "Post", "", POSTS[0], POSTS));
        l.add(Setting.info("Post", "Size", Math.round(scale * 100) + "% (Signal Wrench sneak-click on the sign's scale page)"));
        return l;
    }

    @Override
    public void onSettingsChanged(String key) {
        if ("face".equals(key)) {   // new face: its own fields, back to that face's defaults
            for (int i = 0; i < 3; i++) cfg.put("f" + i, i < face().fieldDefaults.length ? face().fieldDefaults[i] : "");
            cfg.invalidate();
        }
        sync();
    }

    private void sync() {
        markDirty();
        if (world != null && !world.isRemote) { IBlockState st = world.getBlockState(pos); world.notifyBlockUpdate(pos, st, st, 3); }
    }

    public EnumFacing facing() {
        IBlockState s = world.getBlockState(pos);
        return s.getPropertyKeys().contains(BlockUsSign.FACING) ? s.getValue(BlockUsSign.FACING) : EnumFacing.NORTH;
    }

    @Override public float scale() { return scale; }
    @Override public void setScale(float s) { scale = IScalable.clamp(s); sync(); }

    // ---- registry --------------------------------------------------------------------------
    @Override public void onLoad() { if (world != null && !world.isRemote) ALL.computeIfAbsent(world.provider.getDimension(), d -> new HashSet<>()).add(this); }
    @Override public void invalidate() { super.invalidate(); drop(); }
    @Override public void onChunkUnload() { super.onChunkUnload(); drop(); }
    private void drop() { if (world != null && !world.isRemote) { Set<TileUsSign> s = ALL.get(world.provider.getDimension()); if (s != null) s.remove(this); } }

    // ---- save + sync ---------------------------------------------------------------------
    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound t) {
        super.writeToNBT(t);
        cfg.write(t);
        if (scale != 1f) t.setFloat("scale", scale);
        return t;
    }

    @Override
    public void readFromNBT(NBTTagCompound t) {
        super.readFromNBT(t);
        cfg.read(t);
        cfg.invalidate();
        scale = t.hasKey("scale") ? IScalable.clamp(t.getFloat("scale")) : 1f;
    }

    @Override public net.minecraft.util.math.AxisAlignedBB getRenderBoundingBox() { return new net.minecraft.util.math.AxisAlignedBB(pos.add(-2, 0, -2), pos.add(3, 7, 3)); }

    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager net, SPacketUpdateTileEntity pkt) { readFromNBT(pkt.getNbtCompound()); }
}
