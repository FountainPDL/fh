package com.fountainhome.streaming.service;

import android.content.Context;

/** How long you have really watched, per kind (movie / tv / anime / local), counted while the player is playing. */
public final class WatchTime {
    private WatchTime() {}

    public static void add(Context c, String type, long ms) {
        if (ms <= 0 || type == null) return;
        android.content.SharedPreferences p = c.getSharedPreferences("fh_stats", 0);
        String dk = dayKey(System.currentTimeMillis());
        p.edit().putLong("ms_" + type, p.getLong("ms_" + type, 0) + ms).putLong(dk, p.getLong(dk, 0) + ms).apply();
    }

    private static String dayKey(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        return "day_" + c.get(java.util.Calendar.YEAR) + "_" + c.get(java.util.Calendar.DAY_OF_YEAR);
    }

    /** Takes a day's watch time from another device (the larger of the two is kept). date is yyyy-MM-dd. */
    public static void restoreDay(Context c, String date, long ms) {
        try {
            String[] p = date.split("-");
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]), 12, 0, 0);
            String dk = dayKey(cal.getTimeInMillis());
            android.content.SharedPreferences sp = c.getSharedPreferences("fh_stats", 0);
            if (sp.getLong(dk, 0) < ms) sp.edit().putLong(dk, ms).apply();
        } catch (Exception ignored) { }
    }

    /** Milliseconds watched on the day that contains t. */
    public static long onDay(Context c, long t) { return c.getSharedPreferences("fh_stats", 0).getLong(dayKey(t), 0); }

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
