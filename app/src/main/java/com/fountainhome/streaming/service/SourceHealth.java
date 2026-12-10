package com.fountainhome.streaming.service;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

/**
 * Remembers which servers recently failed to give a stream, so a dead server costs one wait
 * (not one wait on every play or download). Servers that failed in the last few hours are
 * tried last; one success clears the mark.
 */
public final class SourceHealth {
    private static final long TTL_MS = 3L * 60 * 60 * 1000;
    private SourceHealth() { }

    private static SharedPreferences p(Context c) { return c.getSharedPreferences("source_health", Context.MODE_PRIVATE); }
    private static String host(String url) {
        try { String h = Uri.parse(url).getHost(); return h == null ? url : h; } catch (Throwable t) { return url; }
    }

    public static boolean isBad(Context c, String url) {
        long t = p(c).getLong(host(url), 0);
        return t > 0 && System.currentTimeMillis() - t < TTL_MS;
    }

    /** Marks a server as failing, but only when the phone is actually online (offline says nothing about the server). */
    public static void bad(Context c, String url) {
        if (!online(c)) return;
        p(c).edit().putLong(host(url), System.currentTimeMillis()).apply();
    }

    public static void good(Context c, String url) { p(c).edit().remove(host(url)).apply(); }

    private static boolean online(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm != null && cm.getActiveNetworkInfo() != null && cm.getActiveNetworkInfo().isConnected();
        } catch (Throwable t) { return true; }
    }

    /** Preferred server first, then the rest; servers that failed recently go to the back. Order is otherwise kept. */
    public static List<SourceGenerator.Source> order(Context c, List<SourceGenerator.Source> list, String pref) {
        List<SourceGenerator.Source> a = new ArrayList<>(), b = new ArrayList<>(), bad = new ArrayList<>();
        for (SourceGenerator.Source s : list) {
            if (isBad(c, s.url)) bad.add(s);
            else if (pref != null && s.label.startsWith(pref)) a.add(s);
            else b.add(s);
        }
        a.addAll(b); a.addAll(bad);
        return a;
    }

    // ---- which source a download is currently using (shown in the notification and the Downloads list)
    private static final java.util.Map<Integer, String> DL = new java.util.concurrent.ConcurrentHashMap<>();
    public static void setDownloadSource(Context c, int id, String name) {
        if (name == null) DL.remove(id); else DL.put(id, name);
        try { c.getSharedPreferences("dl_source", Context.MODE_PRIVATE).edit().putString("d" + id, name == null ? "" : name).apply(); } catch (Throwable ignored) { }
    }
    public static String downloadSource(Context c, int id) {
        String n = DL.get(id);
        if (n != null) return n;
        try { n = c.getSharedPreferences("dl_source", Context.MODE_PRIVATE).getString("d" + id, ""); } catch (Throwable t) { n = ""; }
        return n == null ? "" : n;
    }
}
