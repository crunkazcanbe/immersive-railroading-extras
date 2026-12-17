package com.dogpound.railmap.net7;

import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** the security event feed: network gear posts what it sees (port security, rogue MACs), the SOC consoles read it */
public final class Net7Soc {
    private Net7Soc() {}

    public static final class Ev {
        public long seq, tick, dev;
        public int sev, port;            // sev 0 info, 1 low, 2 medium, 3 high, 4 critical
        public String type, text;
    }

    private static final Map<Integer, List<Ev>> FEED = new ConcurrentHashMap<>();
    private static long seq;

    public static synchronized void post(World w, int sev, String type, long dev, int port, String text) {
        List<Ev> l = FEED.computeIfAbsent(w.provider.getDimension(), k -> new ArrayList<>());
        Ev e = new Ev();
        e.seq = ++seq; e.tick = w.getTotalWorldTime(); e.dev = dev; e.port = port; e.sev = sev; e.type = type; e.text = text;
        l.add(e);
        while (l.size() > 64) l.remove(0);
    }

    /** events after this sequence number */
    public static synchronized List<Ev> since(World w, long after) {
        List<Ev> out = new ArrayList<>();
        for (Ev e : FEED.getOrDefault(w.provider.getDimension(), new ArrayList<>())) if (e.seq > after) out.add(e);
        return out;
    }
}
