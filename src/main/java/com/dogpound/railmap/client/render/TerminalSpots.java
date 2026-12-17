package com.dogpound.railmap.client.render;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Where a device's real body is, read from its Blockbench model turned by the blockstate - so a cable runs right up
 *  to it and its port plate sits on the body (12-12: the modelled terminal boxes are gone, ports are drawn where cables land). */
final class TerminalSpots {
    private TerminalSpots() {}

    private static final Map<IBlockState, List<double[]>> BOXES = new HashMap<>();

    /**
     * 12-11 Requested ("the wire ends before touching the machine ... make it touch"): how far (px, 0..8) the body of the
     * block in state s sits back from its `face` (the face looking at the wire), measured where a cable lane crosses it:
     * cross range c0..c1 (x for a north / south face, z for east / west, world-aligned px) and height y0..y1. Read from its
     * Blockbench model turned by the blockstate; a block with no model elements (drawn by a renderer) uses fallback.
     */
    static double depth(IBlockState s, net.minecraft.util.EnumFacing face, double c0, double c1, double y0, double y1, double fallback) {
        List<double[]> bs = BOXES.computeIfAbsent(s, TerminalSpots::boxes);
        if (bs.isEmpty()) return fallback;
        double best = Double.MAX_VALUE, any = Double.MAX_VALUE;
        for (double[] b : bs) {
            boolean ns = face.getAxis() == net.minecraft.util.EnumFacing.Axis.Z;
            double lo = ns ? b[0] : b[2], hi = ns ? b[3] : b[5];
            double d;
            switch (face) {
                case WEST: d = b[0]; break;
                case EAST: d = 16 - b[3]; break;
                case NORTH: d = b[2]; break;
                default: d = 16 - b[5]; break;
            }
            if (hi - lo < 0.01 || b[4] - b[1] < 0.01) continue;                         // flat decals don't stop a cable
            if (hi > c0 && lo < c1 && b[4] > y0 && b[1] < y1) best = Math.min(best, d);
            else if (hi > 2 && lo < 14) any = Math.min(any, d);
        }
        double r = best != Double.MAX_VALUE ? best : any != Double.MAX_VALUE ? any : 0;
        return Math.max(0, Math.min(8, r));
    }

    /** every element of the block's model as {x0,y0,z0,x1,y1,z1} px, turned with the blockstate's y rotation */
    private static List<double[]> boxes(IBlockState s) {
        List<double[]> out = new ArrayList<>();
        try {
            JsonObject vo = variant(s);
            if (vo == null) return out;
            ResourceLocation m = new ResourceLocation(vo.get("model").getAsString());
            int rot = vo.has("y") ? vo.get("y").getAsInt() : 0;
            JsonObject model = read(new ResourceLocation(m.getNamespace(), "models/block/" + m.getPath() + ".json"));
            for (int k = 0; k < 4 && model != null && !model.has("elements") && model.has("parent"); k++) {
                ResourceLocation par = new ResourceLocation(model.get("parent").getAsString());
                model = read(new ResourceLocation(par.getNamespace(), "models/" + (par.getPath().startsWith("block/") ? par.getPath() : "block/" + par.getPath()) + ".json"));
            }
            if (model == null || !model.has("elements")) return out;
            for (JsonElement e : model.getAsJsonArray("elements")) {
                JsonObject o = e.getAsJsonObject();
                double[] f = xyz(o, "from"), t = xyz(o, "to");
                double[] a = turn(f[0], f[2], rot), b = turn(t[0], t[2], rot);
                out.add(new double[]{Math.min(a[0], b[0]), Math.min(f[1], t[1]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(f[1], t[1]), Math.max(a[1], b[1])});
            }
        } catch (Exception ignored) {
            // odd JSON: no boxes, the caller falls back
        }
        return out;
    }

    private static JsonObject variant(IBlockState s) {
        ResourceLocation id = s.getBlock().getRegistryName();
        if (id == null) return null;
        JsonObject bs = read(new ResourceLocation(id.getNamespace(), "blockstates/" + id.getPath() + ".json"));
        JsonObject vars = bs == null ? null : bs.getAsJsonObject("variants");
        if (vars == null || vars.entrySet().isEmpty()) return null;
        JsonElement v = vars.get(variantKey(s));
        if (v == null) v = vars.entrySet().iterator().next().getValue();
        if (v.isJsonArray()) v = v.getAsJsonArray().get(0);
        return v.getAsJsonObject().has("model") ? v.getAsJsonObject() : null;
    }

    /** "facing=east,lit=false" - the vanilla variant key: properties sorted by name */
    private static String variantKey(IBlockState s) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<IProperty<?>, Comparable<?>> e : s.getProperties().entrySet()) parts.add(e.getKey().getName() + "=" + name(e.getKey(), e.getValue()));
        Collections.sort(parts);
        return parts.isEmpty() ? "normal" : String.join(",", parts);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String name(IProperty p, Comparable v) { return p.getName(v); }

    /** the model faces north; the blockstate turns it clockwise (seen from above) by y degrees about the block's centre */
    static double[] turn(double x, double z, int y) {
        switch (((y % 360) + 360) % 360) {
            case 90: return new double[]{16 - z, x};
            case 180: return new double[]{16 - x, 16 - z};
            case 270: return new double[]{z, 16 - x};
            default: return new double[]{x, z};
        }
    }

    private static double[] xyz(JsonObject o, String k) {
        com.google.gson.JsonArray a = o.getAsJsonArray(k);
        return new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
    }

    private static JsonObject read(ResourceLocation rl) {
        try (InputStreamReader r = new InputStreamReader(Minecraft.getMinecraft().getResourceManager().getResource(rl).getInputStream(), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(r).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }
}
