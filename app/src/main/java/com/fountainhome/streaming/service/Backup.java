package com.fountainhome.streaming.service;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.util.Map;

/**
 * Everything personal in one small file: library lists, watched / bookmarked episodes, history, progress,
 * private library (PIN stays hashed), local titles, watch time and settings. Downloaded videos are not included.
 */
public final class Backup {
    private Backup() {}

    private static final int VERSION = 2;

    private static boolean wanted(String name) {
        String n = name.toLowerCase();
        return !(n.contains("androidx") || n.contains("google") || n.contains("webview") || n.contains("firebase")
            || n.equals("fh_release") || n.equals("fh_subdub") || n.equals("anime_lookup") || n.contains("crash"));
    }

    public static String export(Context c) {
        JsonObject root = new JsonObject();
        root.addProperty("app", "fountain-home");
        root.addProperty("version", VERSION);
        root.addProperty("created", System.currentTimeMillis());
        JsonObject prefs = new JsonObject();
        File dir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".xml")) continue;
            name = name.substring(0, name.length() - 4);
            if (!wanted(name)) continue;
            SharedPreferences p = c.getSharedPreferences(name, 0);
            JsonObject o = new JsonObject();
            for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
                Object v = e.getValue();
                JsonObject cell = new JsonObject();
                if (v instanceof Boolean) { cell.addProperty("t", "b"); cell.addProperty("v", (Boolean) v); }
                else if (v instanceof Integer) { cell.addProperty("t", "i"); cell.addProperty("v", (Integer) v); }
                else if (v instanceof Long) { cell.addProperty("t", "l"); cell.addProperty("v", (Long) v); }
                else if (v instanceof Float) { cell.addProperty("t", "f"); cell.addProperty("v", (Float) v); }
                else if (v instanceof String) { cell.addProperty("t", "s"); cell.addProperty("v", (String) v); }
                else if (v instanceof java.util.Set) {
                    cell.addProperty("t", "set");
                    JsonArray a = new JsonArray();
                    for (Object x : (java.util.Set<?>) v) a.add(String.valueOf(x));
                    cell.add("v", a);
                } else continue;
                o.add(e.getKey(), cell);
            }
            prefs.add(name, o);
        }
        root.add("prefs", prefs);
        root.addProperty("platform", "android");
        try { root.add("portable", portable(c)); } catch (Throwable ignored) { }
        return new Gson().toJson(root);
    }

    /** Returns how many settings files were restored, or -1 when the file is not one of ours. */
    public static int restore(Context c, String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!root.has("app") || !"fountain-home".equals(root.get("app").getAsString())) return -1;
            if (!root.has("prefs") || !root.has("platform") || !"android".equals(root.get("platform").getAsString())) {
                // from the Windows app (or an Android file without its own copy): bring over the shared part
                if (root.has("portable")) { importPortable(c, root.getAsJsonObject("portable")); return 1; }
                if (!root.has("prefs")) return -1;
            }
            JsonObject prefs = root.getAsJsonObject("prefs");
            int n = 0;
            for (Map.Entry<String, JsonElement> pe : prefs.entrySet()) {
                if (!wanted(pe.getKey())) continue;
                SharedPreferences.Editor ed = c.getSharedPreferences(pe.getKey(), 0).edit().clear();
                for (Map.Entry<String, JsonElement> e : pe.getValue().getAsJsonObject().entrySet()) {
                    JsonObject cell = e.getValue().getAsJsonObject();
                    String t = cell.get("t").getAsString();
                    JsonElement v = cell.get("v");
                    switch (t) {
                        case "b": ed.putBoolean(e.getKey(), v.getAsBoolean()); break;
                        case "i": ed.putInt(e.getKey(), v.getAsInt()); break;
                        case "l": ed.putLong(e.getKey(), v.getAsLong()); break;
                        case "f": ed.putFloat(e.getKey(), v.getAsFloat()); break;
                        case "s": ed.putString(e.getKey(), v.getAsString()); break;
                        case "set": {
                            java.util.Set<String> s = new java.util.HashSet<>();
                            for (JsonElement x : v.getAsJsonArray()) s.add(x.getAsString());
                            ed.putStringSet(e.getKey(), s);
                            break;
                        }
                        default: break;
                    }
                }
                ed.commit();
                n++;
            }
            EpisodeTracker.dropCache();
            PrivateLibrary.init(c);
            return n;
        } catch (Throwable t) { return -1; }
    }

    // ------------------------------------------------------------------ shared part (the same shape the Windows app writes)

    private static JsonObject pItem(com.fountainhome.streaming.ui.viewmodel.ContentItem x) {
        JsonObject o = new JsonObject();
        o.addProperty("type", x.mediaType); o.addProperty("id", x.id); o.addProperty("title", x.displayTitle());
        o.addProperty("poster", x.posterPath == null ? "" : x.posterPath); o.addProperty("backdrop", x.backdropPath == null ? "" : x.backdropPath);
        o.addProperty("rating", x.rating); o.addProperty("year", x.year());
        return o;
    }

    private static boolean shareable(String t) { return "movie".equals(t) || "tv".equals(t) || "anime".equals(t); }

    private static JsonObject portable(Context c) {
        JsonObject p = new JsonObject();
        JsonObject lists = new JsonObject();
        for (String l : new String[]{LibraryManager.WATCHLIST, LibraryManager.FAVORITES, LibraryManager.CONTINUE}) {
            JsonArray a = new JsonArray();
            for (com.fountainhome.streaming.ui.viewmodel.ContentItem x : LibraryManager.get(c, l)) {
                if (!shareable(x.mediaType) || PrivateLibrary.contains(c, x.id, x.mediaType)) continue;
                JsonObject o = pItem(x);
                if (LibraryManager.CONTINUE.equals(l)) { o.addProperty("season", x.lastSeason); o.addProperty("episode", x.lastEpisode); o.addProperty("posMs", x.lastPositionMs); o.addProperty("durMs", x.durationMs); }
                a.add(o);
            }
            lists.add(l, a);
        }
        p.add("lists", lists);
        JsonArray hist = new JsonArray();
        for (HistoryLog.Entry e : HistoryLog.get(c)) {
            if (!shareable(e.type)) continue;
            JsonObject o = new JsonObject();
            o.addProperty("type", e.type); o.addProperty("id", e.id); o.addProperty("title", e.title == null ? "" : e.title);
            o.addProperty("poster", e.poster == null ? "" : e.poster); o.addProperty("backdrop", e.backdrop == null ? "" : e.backdrop);
            o.addProperty("rating", e.rating); o.addProperty("season", e.season); o.addProperty("episode", e.episode);
            o.addProperty("plays", Math.max(1, e.plays)); o.addProperty("time", e.time);
            hist.add(o);
        }
        p.add("history", hist);
        JsonArray prog = new JsonArray();
        java.util.regex.Pattern pk = java.util.regex.Pattern.compile("^(movie|tv|anime)_(\\d+)_s(\\d+)_e(\\d+)$");
        for (Map.Entry<String, ?> e : c.getSharedPreferences("fh_progress", 0).getAll().entrySet()) {
            java.util.regex.Matcher m = pk.matcher(e.getKey());
            if (!m.matches() || !(e.getValue() instanceof Long) || (Long) e.getValue() <= 5000L || PrivateLibrary.contains(c, Integer.parseInt(m.group(2)), m.group(1))) continue;
            JsonObject o = new JsonObject();
            o.addProperty("type", m.group(1)); o.addProperty("id", Integer.parseInt(m.group(2))); o.addProperty("season", Integer.parseInt(m.group(3)));
            o.addProperty("episode", Integer.parseInt(m.group(4))); o.addProperty("posMs", (Long) e.getValue()); o.addProperty("durMs", 0); o.addProperty("watched", false);
            prog.add(o);
        }
        java.util.regex.Pattern wk = java.util.regex.Pattern.compile("^w_(movie|tv|anime)_(\\d+)$");
        for (Map.Entry<String, ?> e : c.getSharedPreferences("fh_tracker", 0).getAll().entrySet()) {
            java.util.regex.Matcher m = wk.matcher(e.getKey());
            if (!m.matches() || !(e.getValue() instanceof java.util.Set) || PrivateLibrary.contains(c, Integer.parseInt(m.group(2)), m.group(1))) continue;
            for (Object x : (java.util.Set<?>) e.getValue()) {
                String[] se = String.valueOf(x).split(":");
                if (se.length != 2) continue;
                JsonObject o = new JsonObject();
                o.addProperty("type", m.group(1)); o.addProperty("id", Integer.parseInt(m.group(2)));
                try { o.addProperty("season", Integer.parseInt(se[0])); o.addProperty("episode", Integer.parseInt(se[1])); } catch (NumberFormatException ex) { continue; }
                o.addProperty("posMs", 0); o.addProperty("durMs", 0); o.addProperty("watched", true);
                prog.add(o);
            }
        }
        p.add("progress", prog);
        JsonArray status = new JsonArray();
        java.util.regex.Pattern sk = java.util.regex.Pattern.compile("^status_(movie|tv|anime)_(\\d+)$");
        for (Map.Entry<String, ?> e : c.getSharedPreferences("fh_prefs", 0).getAll().entrySet()) {
            java.util.regex.Matcher m = sk.matcher(e.getKey());
            if (!m.matches() || !(e.getValue() instanceof String) || "none".equals(e.getValue()) || PrivateLibrary.contains(c, Integer.parseInt(m.group(2)), m.group(1))) continue;
            JsonObject o = new JsonObject();
            o.addProperty("type", m.group(1)); o.addProperty("id", Integer.parseInt(m.group(2))); o.addProperty("status", (String) e.getValue());
            status.add(o);
        }
        p.add("status", status);
        JsonObject stats = new JsonObject(), days = new JsonObject();
        java.util.regex.Pattern dk = java.util.regex.Pattern.compile("^day_(\\d+)_(\\d+)$");
        for (Map.Entry<String, ?> e : c.getSharedPreferences("fh_stats", 0).getAll().entrySet()) {
            java.util.regex.Matcher m = dk.matcher(e.getKey());
            if (!m.matches() || !(e.getValue() instanceof Long)) continue;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.clear(); cal.set(java.util.Calendar.YEAR, Integer.parseInt(m.group(1))); cal.set(java.util.Calendar.DAY_OF_YEAR, Integer.parseInt(m.group(2)));
            days.addProperty(String.format(java.util.Locale.US, "%04d-%02d-%02d", cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH)), (Long) e.getValue());
        }
        stats.addProperty("totalMs", WatchTime.total(c));
        stats.add("days", days);
        p.add("stats", stats);
        JsonObject s = new JsonObject();
        s.addProperty("theme", AppPreferences.getThemeMode(c)); s.addProperty("startTab", AppPreferences.getStartTab(c)); s.addProperty("gridCols", AppPreferences.getGridColumns(c));
        s.addProperty("showRating", AppPreferences.getShowRating(c)); s.addProperty("showContinue", AppPreferences.getShowContinue(c));
        s.addProperty("showTop10", AppPreferences.getShowTop10(c)); s.addProperty("showMyList", AppPreferences.getShowMyList(c));
        s.addProperty("animeLang", AppPreferences.getAnimeDubSub(c)); s.addProperty("animeSite", AppPreferences.getAnimeSite(c));
        s.addProperty("streamQuality", AppPreferences.getStreamQuality(c)); s.addProperty("serverWait", AppPreferences.getServerWait(c));
        s.addProperty("dlQuality", AppPreferences.getDlQuality(c)); s.addProperty("parallel", AppPreferences.getParallelDownloads(c));
        s.addProperty("dlSubs", AppPreferences.getSubDownload(c)); s.addProperty("notifyEpisodes", AppPreferences.getNotifyEpisodes(c));
        s.addProperty("autoDownloadNew", AppPreferences.getAutoDownloadNew(c)); s.addProperty("subLang", AppPreferences.getSubLang(c));
        s.addProperty("wyzieKey", AppPreferences.getWyzieKey(c));
        s.addProperty("skipIntro", AppPreferences.getSkipIntroSec(c)); s.addProperty("skipOutro", AppPreferences.getSkipOutroSec(c));
        s.addProperty("showSkip", AppPreferences.getShowSkipIntro(c)); s.addProperty("autoSkipIntro", AppPreferences.getAutoSkipIntro(c));
        s.addProperty("autoNext", AppPreferences.getAutoPlayNext(c)); s.addProperty("resume", AppPreferences.getResumePlayback(c));
        s.addProperty("speed", AppPreferences.getPlaybackSpeed(c)); s.addProperty("hold", AppPreferences.getHoldSpeed(c));
        s.addProperty("autoplay", AppPreferences.getAutoplay(c)); s.addProperty("keepAwake", AppPreferences.getKeepScreenOn(c));
        s.addProperty("adultEnabled", AppPreferences.getAdultEnabled(c));
        p.add("settings", s);
        return p;
    }

    private static String str(JsonObject o, String k, String d) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : d; }
    private static int num(JsonObject o, String k, int d) { try { return o.has(k) && !o.get(k).isJsonNull() ? (int) Math.round(o.get(k).getAsDouble()) : d; } catch (Exception e) { return d; } }
    private static long lng(JsonObject o, String k, long d) { try { return o.has(k) && !o.get(k).isJsonNull() ? (long) o.get(k).getAsDouble() : d; } catch (Exception e) { return d; } }
    private static boolean bool(JsonObject o, String k, boolean d) { try { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsBoolean() : d; } catch (Exception e) { return d; } }

    private static com.fountainhome.streaming.ui.viewmodel.ContentItem cItem(JsonObject o) {
        com.fountainhome.streaming.ui.viewmodel.ContentItem x = new com.fountainhome.streaming.ui.viewmodel.ContentItem();
        x.mediaType = str(o, "type", "movie"); x.id = num(o, "id", 0);
        x.title = str(o, "title", ""); x.name = x.title;
        x.posterPath = str(o, "poster", ""); x.backdropPath = str(o, "backdrop", "");
        x.rating = o.has("rating") && !o.get("rating").isJsonNull() ? o.get("rating").getAsDouble() : 0;
        String y = str(o, "year", ""); if (y.length() >= 4) x.releaseDate = y;
        x.isAnime = "anime".equals(x.mediaType);
        return x;
    }

    /** Adds what another device saved (lists, history, progress, watched episodes, status, watch time, shared settings). Nothing is removed. */
    private static void importPortable(Context c, JsonObject p) {
        if (p.has("lists")) {
            JsonObject lists = p.getAsJsonObject("lists");
            for (String l : new String[]{LibraryManager.WATCHLIST, LibraryManager.FAVORITES, LibraryManager.CONTINUE}) {
                if (!lists.has(l)) continue;
                JsonArray a = lists.getAsJsonArray(l);
                for (int i = a.size() - 1; i >= 0; i--) {
                    JsonObject o = a.get(i).getAsJsonObject();
                    com.fountainhome.streaming.ui.viewmodel.ContentItem x = cItem(o);
                    if (x.id <= 0 || !shareable(x.mediaType)) continue;
                    if (LibraryManager.CONTINUE.equals(l)) { x.lastSeason = Math.max(1, num(o, "season", 1)); x.lastEpisode = Math.max(1, num(o, "episode", 1)); x.lastPositionMs = lng(o, "posMs", 0); x.durationMs = lng(o, "durMs", 0); }
                    if (!LibraryManager.isIn(c, x.id, x.mediaType, l)) LibraryManager.add(c, x, l);
                }
            }
        }
        if (p.has("history")) {
            java.util.List<HistoryLog.Entry> in = new java.util.ArrayList<>();
            for (JsonElement el : p.getAsJsonArray("history")) {
                JsonObject o = el.getAsJsonObject();
                HistoryLog.Entry e = new HistoryLog.Entry();
                e.type = str(o, "type", null); e.id = num(o, "id", 0); e.title = str(o, "title", "");
                e.poster = str(o, "poster", ""); e.backdrop = str(o, "backdrop", ""); e.season = Math.max(1, num(o, "season", 1)); e.episode = Math.max(1, num(o, "episode", 1));
                e.plays = Math.max(1, num(o, "plays", 1)); e.time = lng(o, "time", 0);
                e.rating = o.has("rating") && !o.get("rating").isJsonNull() ? o.get("rating").getAsDouble() : 0;
                if (e.id > 0 && shareable(e.type)) in.add(e);
            }
            HistoryLog.mergeIn(c, in);
        }
        if (p.has("progress")) for (JsonElement el : p.getAsJsonArray("progress")) {
            JsonObject o = el.getAsJsonObject();
            String t = str(o, "type", ""); int id = num(o, "id", 0), s = Math.max(1, num(o, "season", 1)), e = Math.max(1, num(o, "episode", 1));
            if (id <= 0 || !shareable(t) || PrivateLibrary.contains(c, id, t)) continue;
            if (bool(o, "watched", false)) EpisodeTracker.setWatched(c, id, t, s, e, true);
            else { long ms = lng(o, "posMs", 0); if (ms > WatchProgress.get(c, id, t, s, e) && !EpisodeTracker.isWatched(c, id, t, s, e)) WatchProgress.save(c, id, t, s, e, ms); }
        }
        if (p.has("status")) for (JsonElement el : p.getAsJsonArray("status")) {
            JsonObject o = el.getAsJsonObject();
            String t = str(o, "type", ""), st = str(o, "status", "none");
            int id = num(o, "id", 0);
            if (id > 0 && shareable(t) && "none".equals(AppPreferences.getItemStatus(c, id, t))) AppPreferences.setItemStatus(c, id, t, st);
        }
        if (p.has("stats") && p.getAsJsonObject("stats").has("days"))
            for (Map.Entry<String, JsonElement> e : p.getAsJsonObject("stats").getAsJsonObject("days").entrySet()) WatchTime.restoreDay(c, e.getKey(), e.getValue().getAsLong());
        if (p.has("settings")) {
            JsonObject o = p.getAsJsonObject("settings");
            String th = str(o, "theme", ""); for (String m : com.fountainhome.streaming.ui.theme.ThemeManager.MODES) if (m.equals(th)) AppPreferences.setThemeMode(c, th);
            if (o.has("startTab")) AppPreferences.setStartTab(c, Math.max(0, Math.min(3, num(o, "startTab", 0))));
            if (o.has("gridCols")) { int g = num(o, "gridCols", 0); if (g == 0 || (g >= 2 && g <= 8)) AppPreferences.setGridColumns(c, g); }
            if (o.has("showRating")) AppPreferences.setShowRating(c, bool(o, "showRating", true));
            if (o.has("showContinue")) AppPreferences.setShowContinue(c, bool(o, "showContinue", true));
            if (o.has("showTop10")) AppPreferences.setShowTop10(c, bool(o, "showTop10", true));
            if (o.has("showMyList")) AppPreferences.setShowMyList(c, bool(o, "showMyList", true));
            String l = str(o, "animeLang", ""); if (l.equals("sub") || l.equals("dub")) AppPreferences.setAnimeDubSub(c, l);
            for (String site : com.fountainhome.streaming.anime.source.AnimeLookup.SITE_NAMES) if (site.equals(str(o, "animeSite", ""))) AppPreferences.setAnimeSite(c, site);
            String sq = str(o, "streamQuality", ""); if (sq.matches("best|\\d{3,4}p")) AppPreferences.setStreamQuality(c, sq);
            if (o.has("serverWait")) AppPreferences.setServerWait(c, Math.max(8, Math.min(40, num(o, "serverWait", 15))));
            String dq = str(o, "dlQuality", ""); if (dq.matches("ask|best|\\d{3,4}p")) AppPreferences.setDlQuality(c, dq);
            if (o.has("parallel")) AppPreferences.setParallelDownloads(c, Math.max(1, Math.min(5, num(o, "parallel", 2))));
            if (o.has("dlSubs")) AppPreferences.setSubDownload(c, bool(o, "dlSubs", true));
            if (o.has("notifyEpisodes")) AppPreferences.setNotifyEpisodes(c, bool(o, "notifyEpisodes", true));
            if (o.has("autoDownloadNew")) AppPreferences.setAutoDownloadNew(c, bool(o, "autoDownloadNew", false));
            if (!str(o, "subLang", "").isEmpty()) AppPreferences.setSubLang(c, str(o, "subLang", "en"));
            if (o.has("wyzieKey")) AppPreferences.setWyzieKey(c, str(o, "wyzieKey", ""));
            if (o.has("skipIntro")) AppPreferences.setSkipIntroSec(c, Math.max(5, num(o, "skipIntro", 85)));
            if (o.has("skipOutro")) AppPreferences.setSkipOutroSec(c, Math.max(5, num(o, "skipOutro", 85)));
            if (o.has("showSkip")) AppPreferences.setShowSkipIntro(c, bool(o, "showSkip", true));
            if (o.has("autoSkipIntro")) AppPreferences.setAutoSkipIntro(c, bool(o, "autoSkipIntro", false));
            if (o.has("autoNext")) AppPreferences.setAutoPlayNext(c, bool(o, "autoNext", true));
            if (o.has("resume")) AppPreferences.setResumePlayback(c, bool(o, "resume", true));
            if (o.has("speed")) { float sp = (float) o.get("speed").getAsDouble(); if (sp >= 0.5f && sp <= 2f) AppPreferences.setPlaybackSpeed(c, sp); }
            if (o.has("hold")) { float h = (float) o.get("hold").getAsDouble(); if (h >= 1.5f && h <= 3f) AppPreferences.setHoldSpeed(c, h); }
            if (o.has("autoplay")) AppPreferences.setAutoplay(c, bool(o, "autoplay", true));
            if (o.has("keepAwake")) AppPreferences.setKeepScreenOn(c, bool(o, "keepAwake", true));
            if (o.has("adultEnabled")) AppPreferences.setAdultEnabled(c, bool(o, "adultEnabled", false));
        }
        EpisodeTracker.dropCache();
    }
}
