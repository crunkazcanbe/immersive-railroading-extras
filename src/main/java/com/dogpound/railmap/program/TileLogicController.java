package com.dogpound.railmap.program;

import com.dogpound.railmap.safety.SafetyTile;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

/**
 * The Logic Controller (her 12-10 ask): a PLC cabinet whose whole program is one node graph you draw in its editor
 * (right-click the cabinet). It is 12 V control gear like the panel parts: dark and stopped without 12 V. The RUN / STOP
 * key stops the program (outputs hold where they were); RST clears every latch, counter and timer.
 */
public class TileLogicController extends SafetyTile {
    public Graph graph = new Graph();
    private int lastRs = -1, lastHash, syncWait;

    @Override public String wiredName() { return "Logic Controller" + (graph.name.isEmpty() ? "" : " " + graph.name); }
    @Override public String gearState() { return running() ? "RUN, " + graph.nodes.size() + " nodes" + (graph.error.isEmpty() ? "" : ", ERROR") : powered() ? "STOP" : "no 12 V"; }

    public boolean running() { return powered() && ctl.get("k_run") == 0; }

    /** the editor's SAVE: a new program (keeps the live state of nodes that are still there) */
    public void setGraph(Graph g) {
        for (Graph.Node n : g.nodes) {
            Graph.Node old = graph.node(n.id);
            if (old != null && old.type == n.type) { n.out = old.out; n.s1 = old.s1; n.s2 = old.s2; }
        }
        graph = g;
        controlsChanged();
    }

    @Override
    public String controlPress(String id, EntityPlayer who) {
        switch (id) {
            case "reset": for (Graph.Node n : graph.nodes) { n.s1 = 0; n.s2 = 0; n.out = 0; } controlsChanged(); return "§eController reset: latches, counters and timers cleared";
            case "test": return lampTest();
            default: return null;                                                     // the key turns by itself
        }
    }

    @Override
    protected void serverTick() {
        boolean run = running();
        if (run && age % 2 == 0) graph.run(world, pos);
        if (!run && graph.redstone != 0) graph.redstone = 0;
        if (graph.redstone != lastRs) { lastRs = graph.redstone; world.notifyNeighborsOfStateChange(pos, getBlockType(), false); }
        if (age % 10 != 3) return;
        put("pwr", powered());
        put("run", run);
        put("err", !graph.error.isEmpty());
        int q = 0;
        for (Graph.Node n : graph.nodes) if (n.type.cat == Graph.Cat.OUT && q < 8) put("q" + q++, Math.abs(n.out) > 1e-9);
        for (; q < 8; q++) put("q" + q, false);
        text("l0", (graph.name.isEmpty() ? "LOGIC CONTROLLER" : graph.name.toUpperCase()));
        text("l1", (run ? "RUN" : powered() ? "STOP" : "OFF") + "  " + graph.nodes.size() + " NODES  " + graph.links.size() + " WIRES");
        int ins = 0, outs = 0;
        for (Graph.Node n : graph.nodes) { if (n.type.cat == Graph.Cat.IN) ins++; if (n.type.cat == Graph.Cat.OUT) outs++; }
        text("l2", ins + " IN  " + outs + " OUT  RS " + graph.redstone);
        text("l3", "RIGHT-CLICK: EDIT");
        text("l4", graph.error.isEmpty() ? "" : graph.error.length() > 28 ? graph.error.substring(0, 28) : graph.error);
        // live wire values for an open editor: only while someone is near, only when something changed
        if (world.getClosestPlayer(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 24, false) == null) return;
        int h = graph.error.hashCode();
        for (Graph.Node n : graph.nodes) h = h * 31 + Double.hashCode(n.out);
        if (h != lastHash && ++syncWait >= 1) { lastHash = h; syncWait = 0; controlsChanged(); }
    }

    @Override protected void save(NBTTagCompound t) { t.setTag("graph", graph.write(true)); }
    @Override protected void load(NBTTagCompound t) { graph = Graph.read(t.getCompoundTag("graph")); }
}
