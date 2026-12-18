package com.fountainhome.streaming.service;

import android.content.Context;
import android.content.SharedPreferences;

import com.fountainhome.streaming.anime.AniListClient;
import com.fountainhome.streaming.api.Models;
import com.fountainhome.streaming.api.TMDBClient;
import com.fountainhome.streaming.ui.viewmodel.ContentItem;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** New episodes ("Updates") and release dates ("Upcoming") for the titles in the library. */
public final class ReleaseTracker {
    private ReleaseTracker() {}

    public static class Update {
        public int id, season, episode;
        public String type, title, poster;
        public long time;
    }

    public static class Upcoming {
        public int id, season, episode;
        public String type, title, poster;
        public long airAt;
    }

    private static final Gson GSON = new Gson();
    private static SharedPreferences p(Context c) { return c.getSharedPreferences("fh_release", 0); }

    public static List<Update> updates(Context c) {
        try {
            List<Update> l = JsonCache.list("rt_updates", p(c).getString("updates", "[]"), new TypeToken<List<Update>>() { }.getType(), GSON);
            return l != null ? l : new ArrayList<Update>();
        } catch (Exception e) { return new ArrayList<>(); }
    }

    public static List<Upcoming> upcoming(Context c) {
        try {
            List<Upcoming> l = JsonCache.list("rt_upcoming", p(c).getString("upcoming", "[]"), new TypeToken<List<Upcoming>>() { }.getType(), GSON);
            return l != null ? l : new ArrayList<Upcoming>();
        } catch (Exception e) { return new ArrayList<>(); }
    }

    public static long lastChecked(Context c) { return p(c).getLong("checked", 0L); }

    /** Everything the user keeps: watch list, favorites and saved pages (not the private library). */
    public static List<ContentItem> libraryItems(Context c) {
        List<ContentItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<ContentItem> all = new ArrayList<>();
        all.addAll(LibraryManager.get(c, LibraryManager.WATCHLIST));
        all.addAll(LibraryManager.get(c, LibraryManager.FAVORITES));
        try { for (OfflineStore.Saved s : OfflineStore.list(c)) if (s.item != null) all.add(s.item); } catch (Throwable ignored) { }
        for (ContentItem i : all) {
            if (i == null || PrivateLibrary.contains(c, i.id, i.mediaType)) continue;
            if (seen.add(i.mediaType + "_" + i.id)) out.add(i);
        }
        return out;
    }

    /** Checks the network for new and upcoming episodes. Blocking: call from a worker thread. */
    public static List<Update> refresh(Context c) {
        List<Update> fresh = new ArrayList<>();
        List<ContentItem> items = libraryItems(c);
        List<Update> updates = updates(c);
        List<Upcoming> upcoming = new ArrayList<>();
        SharedPreferences.Editor ed = p(c).edit();
        long now = System.currentTimeMillis();

        // ---- anime (AniList knows the exact airing time)
        List<Integer> ids = new ArrayList<>();
        java.util.Map<Integer, ContentItem> byId = new java.util.HashMap<>();
        for (ContentItem i : items) if ("anime".equals(i.mediaType) && i.id > 0) { ids.add(i.id); byId.put(i.id, i); }
        for (int from = 0; from < ids.size(); from += 50) {
            List<Integer> chunk = ids.subList(from, Math.min(ids.size(), from + 50));
            for (AniListClient.AnimeItem a : AniListClient.getByIdsSync(chunk)) {
                ContentItem ci = byId.get(a.id);
                if (ci == null) continue;
                int known = p(c).getInt("a_" + a.id, -1);
                int released = a.episodes;
                if (known >= 0 && released > known) {
                    for (int e = Math.max(known + 1, released - 4); e <= released; e++) {
                        Update u = new Update();
                        u.id = a.id; u.type = "anime"; u.title = ci.displayTitle(); u.poster = ci.posterPath;
                        u.season = 1; u.episode = e; u.time = now;
                        updates.add(0, u); fresh.add(u);
                    }
                }
                if (released > 0 || known < 0) ed.putInt("a_" + a.id, released);
                if (a.nextEp > 0 && a.nextAiringAt > 0) {
                    Upcoming up = new Upcoming();
                    up.id = a.id; up.type = "anime"; up.title = ci.displayTitle(); up.poster = ci.posterPath;
                    up.season = 1; up.episode = a.nextEp; up.airAt = a.nextAiringAt * 1000L;
                    upcoming.add(up);
                }
            }
        }

        // ---- TV (TMDB gives air dates)
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        int tvChecked = 0;
        for (ContentItem i : items) {
            if (!"tv".equals(i.mediaType) || i.id <= 0 || tvChecked++ >= 40) continue;
            try {
                Models.TVDetail d = TMDBClient.get().getTVDetail(i.id, "").execute().body();
                if (d == null) continue;
                if (d.last_episode_to_air != null) {
                    String cur = d.last_episode_to_air.season_number + ":" + d.last_episode_to_air.episode_number;
                    String known = p(c).getString("t_" + i.id, null);
                    if (known != null && !known.equals(cur)) {
                        Update u = new Update();
                        u.id = i.id; u.type = "tv"; u.title = i.displayTitle(); u.poster = i.posterPath;
                        u.season = d.last_episode_to_air.season_number; u.episode = d.last_episode_to_air.episode_number;
                        Date when = null;
                        try { when = df.parse(d.last_episode_to_air.air_date); } catch (Exception ignored) { }
                        u.time = when != null ? Math.min(now, when.getTime()) : now;
                        updates.add(0, u); fresh.add(u);
                    }
                    if (known == null || !known.equals(cur)) ed.putString("t_" + i.id, cur);
                }
                if (d.next_episode_to_air != null && d.next_episode_to_air.air_date != null) {
                    Date when = null;
                    try { when = df.parse(d.next_episode_to_air.air_date); } catch (Exception ignored) { }
                    if (when != null) {
                        Upcoming up = new Upcoming();
                        up.id = i.id; up.type = "tv"; up.title = i.displayTitle(); up.poster = i.posterPath;
                        up.season = d.next_episode_to_air.season_number; up.episode = d.next_episode_to_air.episode_number;
                        up.airAt = when.getTime();
                        upcoming.add(up);
                    }
                }
            } catch (Throwable ignored) { }
        }

        while (updates.size() > 200) updates.remove(updates.size() - 1);
        Collections.sort(upcoming, (x, y) -> Long.compare(x.airAt, y.airAt));
        ed.putString("updates", GSON.toJson(updates)).putString("upcoming", GSON.toJson(upcoming)).putLong("checked", now).apply();
        return fresh;
    }
}
