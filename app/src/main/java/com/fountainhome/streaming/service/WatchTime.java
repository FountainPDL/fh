package com.fountainhome.streaming.service;

import android.content.Context;

/** How long you have really watched, per kind (movie / tv / anime / local), counted while the player is playing. */
public final class WatchTime {
    private WatchTime() {}

    public static void add(Context c, String type, long ms) {
        if (ms <= 0 || type == null) return;
        android.content.SharedPreferences p = c.getSharedPreferences("fh_stats", 0);
        p.edit().putLong("ms_" + type, p.getLong("ms_" + type, 0) + ms).apply();
    }

    public static long get(Context c, String type) { return c.getSharedPreferences("fh_stats", 0).getLong("ms_" + type, 0); }

    public static long total(Context c) {
        long t = 0;
        for (String k : new String[]{"movie", "tv", "anime", "local"}) t += get(c, k);
        return t;
    }

    public static String format(long ms) {
        long m = ms / 60000, h = m / 60;
        if (h >= 24) return (h / 24) + "d " + (h % 24) + "h";
        if (h > 0) return h + "h " + (m % 60) + "m";
        return m + "m";
    }
}
