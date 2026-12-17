package com.dogpound.railmap.cab7;

import com.dogpound.railmap.alarm.AlarmManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** standing alarms raised once on the way in and cleared on the way out; trips raised once, waiting for ACK */
final class Cab7Alarms {
    private Cab7Alarms() {}

    static AlarmManager.Alarm find(World w, String key) {
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) if (a.key.equals(key) && a.active) return a;
        return null;
    }

    static boolean set(World w, String key, boolean on, AlarmManager.Cat cat, AlarmManager.Sev sev, String text, BlockPos at) {
        boolean was = find(w, key) != null;
        if (on && !was) { AlarmManager.get(w).raise(w, key, cat, sev, text, at, true); return true; }
        if (!on && was) AlarmManager.get(w).clear(key);
        return false;
    }

    static void trip(World w, String key, AlarmManager.Cat cat, AlarmManager.Sev sev, String text, BlockPos at) {
        AlarmManager.get(w).raise(w, key, cat, sev, text, at, false);
    }

    /** acknowledge every alarm whose key starts with prefix; returns how many */
    static int ack(World w, String prefix, String who) {
        int n = 0;
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) if (a.key.startsWith(prefix) && !a.acked) { AlarmManager.get(w).ack(a.id, who); n++; }
        return n;
    }
}
