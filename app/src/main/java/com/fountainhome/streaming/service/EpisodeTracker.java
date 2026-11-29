package com.fountainhome.streaming.service;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Which episodes of a title are watched or bookmarked, and the watched / watching / not watched counts. */
public final class EpisodeTracker {
    private EpisodeTracker() {}

    private static SharedPreferences p(Context c) { return c.getSharedPreferences("fh_tracker", 0); }
    private static String key(String pre, String type, int id) { return pre + "_" + type + "_" + id; }
    private static String ep(int season, int episode) { return season + ":" + episode; }

    /** Sets are read from disk once and kept in memory; lists with hundreds of episodes ask for them on every row. */
    private static final java.util.Map<String, Set<String>> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /** Read-only view (do not modify). */
    private static Set<String> view(Context c, String key) {
        Set<String> s = CACHE.get(key);
        if (s == null) {
            s = new HashSet<>(p(c).getStringSet(key, new HashSet<String>()));
            CACHE.put(key, s);
        }
        return s;
    }

    /** A copy that may be changed; store it with save(). */
    private static Set<String> read(Context c, String key) { return new HashSet<>(view(c, key)); }

    private static void save(Context c, String key, Set<String> s) {
        CACHE.put(key, s);
        p(c).edit().putStringSet(key, new HashSet<>(s)).apply();
    }

    /** Called after a restore so the cache forgets what it held. */
    public static void dropCache() { CACHE.clear(); }

    // ---- watched

    public static boolean isWatched(Context c, int id, String type, int season, int episode) {
        return view(c, key("w", type, id)).contains(ep(season, episode));
    }

    public static void setWatched(Context c, int id, String type, int season, int episode, boolean watched) {
        Set<String> s = read(c, key("w", type, id));
        if (watched) s.add(ep(season, episode)); else s.remove(ep(season, episode));
        save(c, key("w", type, id), s);
        if (watched) WatchProgress.clear(c, id, type, season, episode);
    }

    /** Marks episodes 1..upTo of a season as watched (used by "mark previous as watched"). */
    public static void setWatchedUpTo(Context c, int id, String type, int season, int upTo) {
        Set<String> s = read(c, key("w", type, id));
        for (int e = 1; e <= upTo; e++) s.add(ep(season, e));
        save(c, key("w", type, id), s);
    }

    public static int watchedCount(Context c, int id, String type) {
        return view(c, key("w", type, id)).size();
    }

    /** Highest watched episode number in a season, or 0. */
    public static int lastWatched(Context c, int id, String type, int season) {
        int max = 0;
        String pre = season + ":";
        for (String s : view(c, key("w", type, id))) {
            if (!s.startsWith(pre)) continue;
            try { max = Math.max(max, Integer.parseInt(s.substring(pre.length()))); } catch (NumberFormatException ignored) { }
        }
        return max;
    }

    // ---- bookmarks

    public static boolean isBookmarked(Context c, int id, String type, int season, int episode) {
        return view(c, key("b", type, id)).contains(ep(season, episode));
    }

    public static boolean toggleBookmark(Context c, int id, String type, int season, int episode) {
        Set<String> s = read(c, key("b", type, id));
        String k = ep(season, episode);
        boolean now = !s.contains(k);
        if (now) s.add(k); else s.remove(k);
        save(c, key("b", type, id), s);
        return now;
    }

    public static List<Integer> bookmarked(Context c, int id, String type, int season) {
        List<Integer> out = new ArrayList<>();
        String pre = season + ":";
        for (String s : view(c, key("b", type, id))) {
            if (!s.startsWith(pre)) continue;
            try { out.add(Integer.parseInt(s.substring(pre.length()))); } catch (NumberFormatException ignored) { }
        }
        Collections.sort(out);
        return out;
    }

    // ---- summary

    public static final class Summary {
        public int watched, watching, unwatched, total;
        public String text() {
            if (total <= 0 && watched == 0 && watching == 0) return "";
            return "Watched " + watched + "  ·  Watching " + watching + "  ·  Not watched " + unwatched;
        }
    }

    /** total = number of episodes the title has (0 = unknown: not-watched is then left at 0). */
    public static Summary summary(Context c, int id, String type, int total) {
        Summary s = new Summary();
        Set<String> watched = read(c, key("w", type, id));
        s.watched = watched.size();
        Set<String> prog = WatchProgress.inProgress(c, id, type);
        int watching = 0;
        for (String k : prog) if (!watched.contains(k)) watching++;
        s.watching = watching;
        s.total = total;
        s.unwatched = total > 0 ? Math.max(0, total - s.watched - s.watching) : 0;
        return s;
    }
}
