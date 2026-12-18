package com.fountainhome.streaming.service;

import android.content.Context;

import com.fountainhome.streaming.ui.viewmodel.ContentItem;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.List;

/** What was watched and when (newest first). Titles in the private library are never logged. */
public final class HistoryLog {
    private HistoryLog() {}

    public static class Entry {
        public int id, season, episode;
        public String type, title, poster, backdrop;
        public double rating;
        public long time;
        /** How many different episodes of this title were started. */
        public int plays;
    }

    private static final Gson GSON = new Gson();
    private static final String PREFS = "fh_history", KEY = "log";

    public static List<Entry> get(Context c) {
        try {
            List<Entry> l = JsonCache.list("history", c.getSharedPreferences(PREFS, 0).getString(KEY, "[]"), new TypeToken<List<Entry>>() { }.getType(), GSON);
            if (l == null) return new ArrayList<>();
            // older versions logged one entry per episode: fold them into one per title (newest wins)
            List<Entry> out = new ArrayList<>();
            java.util.Map<String, Entry> seen = new java.util.HashMap<>();
            for (Entry e : l) {
                String k = e.type + ":" + e.id;
                Entry f = seen.get(k);
                if (f == null) { if (e.plays < 1) e.plays = 1; seen.put(k, e); out.add(e); }
                else if (e.plays < 1) f.plays += 1; else f.plays += e.plays;
            }
            return out;
        } catch (Exception e) { return new ArrayList<>(); }
    }

    private static void put(Context c, List<Entry> l) {
        c.getSharedPreferences(PREFS, 0).edit().putString(KEY, GSON.toJson(l)).apply();
    }

    public static void record(Context c, ContentItem item, int season, int episode) {
        if (item == null || PrivateLibrary.contains(c, item.id, item.mediaType)) return;
        List<Entry> l = get(c);
        boolean unchanged = !l.isEmpty() && l.get(0).id == item.id && item.mediaType.equals(l.get(0).type)
            && l.get(0).season == season && l.get(0).episode == episode;
        int plays = 1;
        for (int i = l.size() - 1; i >= 0; i--) {
            Entry o = l.get(i);
            if (o.id == item.id && o.type != null && o.type.equals(item.mediaType)) {
                boolean same = o.season == season && o.episode == episode;
                plays = same ? Math.max(1, o.plays) : Math.max(1, o.plays) + 1;
                l.remove(i);
            }
        }
        Entry e = new Entry();
        e.id = item.id; e.type = item.mediaType; e.title = item.displayTitle();
        e.poster = item.posterPath; e.backdrop = item.backdropPath; e.rating = item.rating;
        e.season = season; e.episode = episode; e.plays = plays; e.time = System.currentTimeMillis();
        l.add(0, e);
        while (l.size() > 500) l.remove(l.size() - 1);
        put(c, l);
        if (!unchanged) ContinueWidget.refresh(c);
    }

    /** Adds entries from another device: one per title, the newer one wins. */
    public static void mergeIn(Context c, List<Entry> incoming) {
        List<Entry> l = get(c);
        for (Entry n : incoming) {
            if (n == null || n.type == null || PrivateLibrary.contains(c, n.id, n.type)) continue;
            Entry have = null;
            for (Entry e : l) if (e.id == n.id && eq(e.type, n.type)) { have = e; break; }
            if (have != null) { if (have.time >= n.time) continue; l.remove(have); }
            l.add(n);
        }
        java.util.Collections.sort(l, new java.util.Comparator<Entry>() { @Override public int compare(Entry a, Entry b) { return Long.compare(b.time, a.time); } });
        while (l.size() > 500) l.remove(l.size() - 1);
        put(c, l);
    }

    public static void remove(Context c, Entry target) {
        List<Entry> l = get(c);
        for (int i = l.size() - 1; i >= 0; i--) {
            Entry e = l.get(i);
            if (e.id == target.id && eq(e.type, target.type)) l.remove(i);
        }
        put(c, l);
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    public static void clear(Context c) { put(c, new ArrayList<Entry>()); }
}
