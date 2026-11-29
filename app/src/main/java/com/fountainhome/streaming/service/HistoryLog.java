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
    }

    private static final Gson GSON = new Gson();
    private static final String PREFS = "fh_history", KEY = "log";

    public static List<Entry> get(Context c) {
        try {
            List<Entry> l = GSON.fromJson(c.getSharedPreferences(PREFS, 0).getString(KEY, "[]"), new TypeToken<List<Entry>>() { }.getType());
            return l != null ? l : new ArrayList<Entry>();
        } catch (Exception e) { return new ArrayList<>(); }
    }

    private static void put(Context c, List<Entry> l) {
        c.getSharedPreferences(PREFS, 0).edit().putString(KEY, GSON.toJson(l)).apply();
    }

    public static void record(Context c, ContentItem item, int season, int episode) {
        if (item == null || PrivateLibrary.contains(c, item.id, item.mediaType)) return;
        List<Entry> l = get(c);
        for (int i = l.size() - 1; i >= 0; i--) {
            Entry e = l.get(i);
            if (e.id == item.id && e.type != null && e.type.equals(item.mediaType) && e.season == season && e.episode == episode) l.remove(i);
        }
        Entry e = new Entry();
        e.id = item.id; e.type = item.mediaType; e.title = item.displayTitle();
        e.poster = item.posterPath; e.backdrop = item.backdropPath; e.rating = item.rating;
        e.season = season; e.episode = episode; e.time = System.currentTimeMillis();
        l.add(0, e);
        while (l.size() > 500) l.remove(l.size() - 1);
        put(c, l);
    }

    public static void remove(Context c, Entry target) {
        List<Entry> l = get(c);
        for (int i = l.size() - 1; i >= 0; i--) {
            Entry e = l.get(i);
            if (e.id == target.id && e.time == target.time) l.remove(i);
        }
        put(c, l);
    }

    public static void clear(Context c) { put(c, new ArrayList<Entry>()); }
}
