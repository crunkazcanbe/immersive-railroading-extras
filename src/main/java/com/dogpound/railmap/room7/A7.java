package com.dogpound.railmap.room7;

import com.dogpound.railmap.alarm.AlarmManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** standing alarms raised once on the way in and cleared on the way out, and one-off trips (waits for ACK) */
final class A7 {
    private A7() {}

    static boolean active(World w, String key) {
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) if (a.key.equals(key) && a.active) return true;
        return false;
    }

    static void set(World w, String key, boolean on, AlarmManager.Cat cat, AlarmManager.Sev sev, String text, BlockPos at) {
        boolean was = active(w, key);
        if (on && !was) AlarmManager.get(w).raise(w, key, cat, sev, text, at, true);
        if (!on && was) AlarmManager.get(w).clear(key);
    }

    static void trip(World w, String key, AlarmManager.Cat cat, AlarmManager.Sev sev, String text, BlockPos at) { AlarmManager.get(w).raise(w, key, cat, sev, text, at, false); }

    /** acknowledge every unacked alarm whose key starts with the prefix; returns how many */
    static int ack(World w, String prefix, String who) {
        int n = 0;
        for (AlarmManager.Alarm a : AlarmManager.get(w).all()) if (a.key.startsWith(prefix) && !a.acked) { AlarmManager.get(w).ack(a.id, who); n++; }
        return n;
    }
}
