package com.fountainhome.streaming.anime.source;

import android.content.Context;
import android.content.SharedPreferences;

import com.fountainhome.streaming.service.AppPreferences;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Connects an AniList title to the anime websites: finds the same show on a site (fuzzy title match, remembered),
 * lists its real episodes, and turns an episode into a direct stream. All methods block (worker thread only).
 */
public final class AnimeLookup {
    private AnimeLookup() {}

    /** The title as AniList knows it. */
    public static class Ref {
        public int id, episodes;
        public String english, romaji;
        /** Set for 18+ titles that come straight from a site (they have no AniList entry). */
        public String pinSource, pinUrl;
        /** Other names of the title (romaji, native, synonyms): used to find it on sites that list it differently. */
        public List<String> alts = new ArrayList<>();
        public Ref(int id, String english, String romaji, int episodes) {
            this.id = id; this.english = english; this.romaji = romaji; this.episodes = episodes;
        }
        List<String> queries() {
            Set<String> q = new LinkedHashSet<>();
            for (String t : new String[]{english, romaji}) {
                if (t == null || t.trim().length() < 2) continue;
                q.add(t.trim());
                int colon = t.indexOf(':');
                if (colon > 3) q.add(t.substring(0, colon).trim());
            }
            int extra = 0;
            if (alts != null) for (String t : alts) {
                if (t == null || t.trim().length() < 2 || extra >= 4) continue;
                if (q.add(t.trim())) extra++;
            }
            return new ArrayList<>(q);
        }
    }

    public static final String[] SITE_NAMES = {"Auto", "AnimePahe", "AnimeHeaven", "AniPM", "Anikoto", "AnimeFlixer", "AnimeParadise", "AnimeStream"};

    private static final List<AnimeSource> ALL = Arrays.asList(
        new AnimePaheSource(), new AnimeHeavenSource(), new AniPmSource(), new AnikotoSource(), new AnimeFlixerSource(),
        new AnimeParadiseSource(), new UniqueStreamSource(),
        new HentaiMamaSource(), new HentaiPlaySource(), new XAnimePornSource());

    /** The 18+ sites (used only by the 18+ browse and search). */
    public static List<AnimeSource> adultSources() {
        List<AnimeSource> out = new ArrayList<>();
        for (AnimeSource s : ALL) if (s.adult()) out.add(s);
        return out;
    }
    private static final Gson GSON = new Gson();

    private static List<AnimeSource> ordered(Context c) {
        String pref = AppPreferences.getAnimeSite(c);
        List<AnimeSource> out = new ArrayList<>();
        for (AnimeSource s : ALL) if (!s.adult() && s.name().equalsIgnoreCase(pref)) out.add(s);
        // AnimeStream lists a different series (or all seasons joined) too often: it is only used when picked by hand
        // next-site setting off (the default): the chosen site is the only one, for the episode list, streaming and downloads
        if (!AppPreferences.getAutoNextSource(c) && !out.isEmpty()) return out;
        for (AnimeSource s : ALL) if (!s.adult() && !out.contains(s) && !"animestream".equals(s.id())) out.add(s);
        return out;
    }

    private static AnimeSource byId(String id) {
        for (AnimeSource s : ALL) if (s.id().equals(id)) return s;
        return null;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("anime_lookup", Context.MODE_PRIVATE);
    }

    /** Remember an AniList title's names so downloads (which only know the id) can still match it. */
    public static void remember(Context c, Ref r) {
        prefs(c).edit().putString("ref_" + r.id, GSON.toJson(r)).apply();
    }

    public static Ref recall(Context c, int id, String fallbackTitle) {
        String j = prefs(c).getString("ref_" + id, null);
        if (j != null) { try { Ref r = GSON.fromJson(j, Ref.class); if (r != null) return r; } catch (Exception ignored) { } }
        return new Ref(id, fallbackTitle, null, 0);
    }

    // ------------------------------------------------------------------ matching

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)", " ")
            .replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    /** How well a search result fits the title: 1 when the site names the same AniList id, else the best name score. */
    private static double entryScore(Ref ref, AnimeSource.Entry e) {
        if (ref.id > 0 && e.anilistId == ref.id) return 1;
        double sc = 0;
        for (String t : ref.queries()) sc = Math.max(sc, score(t, e.title));
        if (ref.romaji != null) sc = Math.max(sc, score(ref.romaji, e.title));
        return sc;
    }

    private static double score(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1;
        Set<String> tx = new HashSet<>(Arrays.asList(x.split(" "))), ty = new HashSet<>(Arrays.asList(y.split(" ")));
        Set<String> inter = new HashSet<>(tx);
        inter.retainAll(ty);
        Set<String> union = new HashSet<>(tx);
        union.addAll(ty);
        double j = (double) inter.size() / union.size();
        if (x.contains(y) || y.contains(x)) j = Math.max(j, 0.8);
        // "Season 2" and "Season 1" of the same show share almost every word: a different season is a different title
        if (seasonOf(a) != seasonOf(b)) j *= 0.35;
        return j;
    }

    private static final java.util.regex.Pattern[] SEASON_PATTERNS = {
        java.util.regex.Pattern.compile("(\\d+)(?:st|nd|rd|th)\\s+season"),
        java.util.regex.Pattern.compile("season\\s*(\\d+)"),
        java.util.regex.Pattern.compile("\\bs(\\d)\\b"),
        java.util.regex.Pattern.compile("\\s(\\d)$"),
    };

    /** The season a title names (1 when it names none). */
    static int seasonOf(String title) {
        String t = title == null ? "" : title.toLowerCase(java.util.Locale.ROOT).replaceAll("[()\\[\\]:!?.,]", " ").trim();
        for (java.util.regex.Pattern p : SEASON_PATTERNS) {
            java.util.regex.Matcher m = p.matcher(t);
            if (m.find()) { try { int n = Integer.parseInt(m.group(1)); if (n >= 1 && n <= 20) return n; } catch (NumberFormatException ignored) { } }
        }
        if (t.matches(".*\\s(ii|iii|iv)$")) return t.endsWith("iii") ? 3 : t.endsWith("iv") ? 4 : 2;
        return 1;
    }

    private static class Hit { AnimeSource src; AnimeSource.Entry entry; double score; }

    /** Best match per site, best first. */
    private static List<Hit> matches(Context c, Ref ref) {
        List<Hit> hits = new ArrayList<>();
        for (AnimeSource s : ordered(c)) {
            Hit best = null;
            for (String q : ref.queries()) {
                try {
                    List<AnimeSource.Entry> r = s.search(q);
                    for (int i = 0; i < Math.min(r.size(), 10); i++) {
                        AnimeSource.Entry e = r.get(i);
                        double sc = entryScore(ref, e);
                        if (best == null || sc > best.score) { best = new Hit(); best.src = s; best.entry = e; best.score = sc; }
                    }
                    if (best != null && best.score >= 0.95) break;
                } catch (IOException ignored) { }
            }
            if (best != null && best.score >= 0.6) hits.add(best);
        }
        // a clearly good match on an earlier site (the chosen one first) beats a slightly better score on a later one
        java.util.Collections.sort(hits, (a, b) -> Integer.compare(b.score >= 0.85 ? 1 : 0, a.score >= 0.85 ? 1 : 0));
        return hits;
    }

    // ------------------------------------------------------------------ episodes

    public static class Series {
        public String sourceId, url, title;
        public List<AnimeSource.Ep> episodes = new ArrayList<>();
        public long fetchedAt;
    }

    private static File cacheFile(Context c, int id) {
        // lives with the app's data, not the cache folder: Android empties cache folders when space is low
        File d = new File(c.getFilesDir(), "anime_eps");
        if (!d.exists()) d.mkdirs();
        return new File(d, id + "_v4.json");   // v3: lists made before dub twins / AnimeHeaven numbering fixes are not reused
    }

    private static Series readCache(Context c, int id) {
        File f = cacheFile(c, id);
        if (!f.isFile()) return null;
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            Series cached = GSON.fromJson(r, new TypeToken<Series>() { }.getType());
            if (cached != null && cached.episodes != null) renumber(cached.episodes);      // lists saved before the renumbering existed
            return cached;
        } catch (Exception e) { return null; }
    }

    private static void writeCache(Context c, int id, Series s) {
        try (FileOutputStream o = new FileOutputStream(cacheFile(c, id))) {
            o.write(GSON.toJson(s).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    /** Drops the remembered site/episode list so the next lookup starts fresh (after the user changes the site). */
    public static void forget(Context c, int id) { cacheFile(c, id).delete(); }

    /** The show's episodes from the best site (cached for 3 hours, stale copy used if the site is down). */
    public static Series series(Context c, Ref ref) throws IOException {
        return series(c, ref, null);
    }

    private static Series series(Context c, Ref ref, Set<String> skipSources) throws IOException {
        if (ref.pinSource != null && ref.pinUrl != null) return pinned(c, ref, skipSources);
        Series cached = readCache(c, ref.id);
        boolean usable = cached != null && cached.url != null && (skipSources == null || !skipSources.contains(cached.sourceId));
        if (usable) { boolean mine = false; for (AnimeSource o : ordered(c)) if (o.id().equals(cached.sourceId)) mine = true; usable = mine; }   // a list from a site that is not in use is not reused
        if (usable && System.currentTimeMillis() - cached.fetchedAt < 3L * 3600 * 1000 && !cached.episodes.isEmpty()) return cached;
        IOException last = null;
        // the remembered site first, then fresh matches
        if (usable) {
            AnimeSource s = byId(cached.sourceId);
            if (s != null) {
                try {
                    Series fresh = build(s, new AnimeSource.Entry(cached.title, cached.url, null));
                    writeCache(c, ref.id, fresh);
                    return fresh;
                } catch (IOException e) { last = e; }
            }
        }
        for (Hit h : matches(c, ref)) {
            if (skipSources != null && skipSources.contains(h.src.id())) continue;
            try {
                Series s = build(h.src, h.entry);
                writeCache(c, ref.id, s);
                return s;
            } catch (IOException e) { last = e; }
        }
        if (usable && !cached.episodes.isEmpty()) return cached;
        // an 18+ title that lost its site (the pin is kept in the app's settings, which can be cleared while saved lists stay): find it again on the 18+ sites
        Hit adult = ref.id < 0 ? adultMatch(ref) : null;
        if (adult != null) {
            ref.pinSource = adult.src.id(); ref.pinUrl = adult.entry.url;
            remember(c, ref);
            try { return pinned(c, ref, skipSources); } catch (IOException e) { last = e; }
        }
        throw last != null ? last : new IOException("This anime was not found on any site");
    }

    /** Searches the 18+ sites for the title by its own name; the best match above a safe score, or null. */
    private static Hit adultMatch(Ref ref) {
        Hit best = null;
        List<AnimeSource> srcs = adultSources();
        for (AnimeSource s : srcs) {
            for (String q : ref.queries()) {
                try {
                    List<AnimeSource.Entry> r = s.search(q);
                    for (int i = 0; i < Math.min(r.size(), 10); i++) {
                        AnimeSource.Entry e = r.get(i);
                        double sc = 0;
                        for (String t : ref.queries()) sc = Math.max(sc, score(t, e.title));
                        if (best == null || sc > best.score) { best = new Hit(); best.src = s; best.entry = e; best.score = sc; }
                    }
                    if (best != null && best.score >= 0.95) return best;
                } catch (IOException ignored) { }
            }
        }
        return best != null && best.score >= 0.6 ? best : null;
    }

    /** 18+ titles: always the site they were found on. */
    private static Series pinned(Context c, Ref ref, Set<String> skip) throws IOException {
        AnimeSource s = byId(ref.pinSource);
        if (s == null || (skip != null && skip.contains(s.id()))) throw new IOException("This title is no longer available");
        Series cached = readCache(c, ref.id);
        if (cached != null && !cached.episodes.isEmpty() && System.currentTimeMillis() - cached.fetchedAt < 3L * 3600 * 1000) return cached;
        try {
            Series fresh = build(s, new AnimeSource.Entry(ref.english, ref.pinUrl, null));
            writeCache(c, ref.id, fresh);
            return fresh;
        } catch (IOException e) {
            if (cached != null && !cached.episodes.isEmpty()) return cached;
            throw e;
        }
    }

    /**
     * Some sites keep counting from the earlier season (a season of 11 episodes listed as 13 to 23). When the list is one
     * unbroken run that does not start at 1, it is numbered from 1 so it lines up with the season's own episodes.
     */
    static void renumber(List<AnimeSource.Ep> eps) {
        int n = eps.size();
        if (n == 0) return;
        float first = eps.get(0).number;
        if (first < 1.5f) return;
        for (int i = 0; i < n; i++) {
            float v = eps.get(i).number;
            if (v != Math.round(v) || Math.round(v) != Math.round(first) + i) return;
        }
        for (int i = 0; i < n; i++) eps.get(i).number = i + 1;
    }

    private static Series build(AnimeSource src, AnimeSource.Entry e) throws IOException {
        Series s = new Series();
        s.sourceId = src.id(); s.url = e.url; s.title = e.title;
        s.episodes = src.episodes(e);
        java.util.Collections.sort(s.episodes, (a, b) -> Float.compare(a.number, b.number));
        renumber(s.episodes);
        s.fetchedAt = System.currentTimeMillis();
        return s;
    }

    // ------------------------------------------------------------------ streams

    private static AnimeSource.Ep pick(Series s, int number) {
        for (AnimeSource.Ep e : s.episodes) if (Math.abs(e.number - number) < 0.01f) return e;
        if (number >= 1 && number <= s.episodes.size()) return s.episodes.get(number - 1);
        return null;
    }

    public static class Result {
        public AnimeSource.Stream stream;
        public String site, serverLabel;
        public boolean dub;
        /** Sites that were tried first and gave nothing. */
        public final List<String> skipped = new ArrayList<>();
        /** Set when the wanted language was not available anywhere. */
        public String note;
        /** Every quality label the site offered in the wanted language (for a quality picker). */
        public final List<String> labels = new ArrayList<>();
    }


    private static volatile IOException lastResolveError;

    /** 1 when a playlist offers the wanted height or lower, -1 when every variant is higher, 0 when there is nothing to judge by. */
    private static int fits(AnimeSource.Stream st, String quality) {
        java.util.regex.Matcher t = java.util.regex.Pattern.compile("(\\d{3,4})").matcher(quality == null ? "" : quality);
        if (!t.find() || st.url == null || !st.url.toLowerCase().contains("m3u8")) return 1;
        int target = Integer.parseInt(t.group(1));
        try {
            String text = AnimeNet.get(st.url, st.headers);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("RESOLUTION=(\\d+)x(\\d+)").matcher(text);
            int min = Integer.MAX_VALUE;
            while (m.find()) { int h = Math.max(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)) * 9 / 16); min = Math.min(min, h); }
            if (min == Integer.MAX_VALUE) return 0;
            return min <= target * 21 / 20 ? 1 : -1;
        } catch (IOException e) { return 1; }
    }

    private static Result made(AnimeSource src, AnimeSource.Option o, AnimeSource.Stream st, List<String> skipped, List<AnimeSource.Option> wanted) {
        Result r = new Result();
        r.stream = st; r.site = src.name(); r.serverLabel = o.label; r.dub = o.dub;
        r.skipped.addAll(skipped);
        for (AnimeSource.Option w : wanted) r.labels.add(w.label);
        return r;
    }

    /**
     * Tries a site's servers in preference order (two at a time when the site allows it) and returns the first that
     * plays. With a wanted quality, a server whose playlist only has bigger variants is kept as a fallback while the
     * others are tried, so files do not come out far larger than asked for.
     */
    private static Result resolveWanted(final AnimeSource src, final List<AnimeSource.Option> wanted, final String quality, boolean dub, List<String> skipped) {
        lastResolveError = null;
        Result fallback = null;
        if (src.parallel() && wanted.size() > 1) {
            java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(2);
            List<java.util.concurrent.Future<AnimeSource.Stream>> fs = new ArrayList<>();
            int n = Math.min(wanted.size(), 6);
            for (int i = 0; i < n; i++) {
                final AnimeSource.Option o = wanted.get(i);
                fs.add(ex.submit(new java.util.concurrent.Callable<AnimeSource.Stream>() { @Override public AnimeSource.Stream call() throws Exception { return src.resolve(o); } }));
            }
            try {
                for (int i = 0; i < n; i++) {
                    try {
                        AnimeSource.Stream st = fs.get(i).get();
                        int f = fits(st, quality);
                        if (f >= 0) { if (fallback == null || f == 1) return made(src, wanted.get(i), st, skipped, wanted); }
                        else if (fallback == null) fallback = made(src, wanted.get(i), st, skipped, wanted);
                    } catch (java.util.concurrent.ExecutionException e) {
                        lastResolveError = e.getCause() instanceof IOException ? (IOException) e.getCause() : new IOException(String.valueOf(e.getCause()));
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                }
            } finally { for (java.util.concurrent.Future<AnimeSource.Stream> f : fs) f.cancel(true); ex.shutdownNow(); }
            return fallback;
        }
        for (AnimeSource.Option o : wanted) {
            try {
                AnimeSource.Stream st = src.resolve(o);
                int f = fits(st, quality);
                if (f >= 0) return made(src, o, st, skipped, wanted);
                if (fallback == null) fallback = made(src, o, st, skipped, wanted);
            } catch (IOException e) { lastResolveError = e; }
        }
        return fallback;
    }

    private static int heightOf(String label) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{3,4})p").matcher(label == null ? "" : label);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /** Orders options for a quality ("best", "1080p", ...) or one exact label: the closest at or under the target first. */
    static List<AnimeSource.Option> byQuality(List<AnimeSource.Option> list, String quality, String label) {
        List<AnimeSource.Option> out = new ArrayList<>();
        if (label != null && !label.isEmpty()) {
            for (AnimeSource.Option o : list) if (label.equals(o.label)) out.add(o);
            if (!out.isEmpty()) { for (AnimeSource.Option o : list) if (!out.contains(o)) out.add(o); return out; }
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{3,4})").matcher(quality == null ? "" : quality);
        boolean any = false;
        for (AnimeSource.Option o : list) if (heightOf(o.label) > 0) any = true;
        if (!m.find() || !any) return list;
        final int target = Integer.parseInt(m.group(1));
        List<AnimeSource.Option> under = new ArrayList<>(), over = new ArrayList<>(), none = new ArrayList<>();
        for (AnimeSource.Option o : list) { int h = heightOf(o.label); if (h == 0) none.add(o); else if (h <= target) under.add(o); else over.add(o); }
        java.util.Collections.sort(under, new java.util.Comparator<AnimeSource.Option>() { @Override public int compare(AnimeSource.Option a, AnimeSource.Option b) { return heightOf(b.label) - heightOf(a.label); } });
        java.util.Collections.sort(over, new java.util.Comparator<AnimeSource.Option>() { @Override public int compare(AnimeSource.Option a, AnimeSource.Option b) { return heightOf(a.label) - heightOf(b.label); } });
        out.addAll(under); out.addAll(over); out.addAll(none);
        return out;
    }

    /** Which languages one episode has on the first site that lists it: {hasSub, hasDub}, or null when no site could be asked. Blocking. */
    public static boolean[] languages(Context c, Ref ref, int episode) {
        for (AnimeSource src : ordered(c)) {
            try {
                AnimeSource.Ep ep = pick(seriesOn(c, ref, src), episode);
                if (ep == null) continue;
                boolean sub = false, dub = false;
                for (AnimeSource.Option o : src.options(ep)) { if (o.dub) dub = true; else sub = true; }
                if (sub || dub) {
                    return new boolean[]{sub, dub};
                }
            } catch (IOException ignored) { }
        }
        return null;
    }

    /** Other sites that have a dub of this episode (the current source does not). Blocking; names only. */
    public static List<String> dubElsewhere(Context c, Ref ref, int episode) {
        List<String> out = new ArrayList<>();
        try {
            for (AnimeSource other : otherSites(ordered(c))) {
                try {
                    AnimeSource.Ep oe = pick(seriesOn(c, ref, other), episode);
                    if (oe == null) continue;
                    for (AnimeSource.Option o : other.options(oe)) if (o.dub) { out.add(other.name()); break; }
                } catch (IOException ignored) { }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** The quality labels of the first site that has this episode in the wanted language, as {site, label, label...}. Empty when none. */
    public static List<String> labels(Context c, Ref ref, int episode, boolean dub) {
        for (AnimeSource src : ordered(c)) {
            try {
                AnimeSource.Ep ep = pick(seriesOn(c, ref, src), episode);
                if (ep == null) continue;
                List<String> out = new ArrayList<>();
                for (AnimeSource.Option o : src.options(ep)) if (o.dub == dub) out.add(o.label);
                if (!out.isEmpty()) { out.add(0, src.name()); return out; }
            } catch (IOException ignored) { }
        }
        return new ArrayList<>();
    }

    /** The best title match on one site, or null. */
    private static final ThreadLocal<String> WHY = new ThreadLocal<>();

    private static Hit bestHit(AnimeSource s, Ref ref) {
        Hit best = null;
        String failed = null; int answered = 0;
        WHY.set(null);
        for (String q : ref.queries()) {
            try {
                List<AnimeSource.Entry> r = s.search(q);
                for (int i = 0; i < Math.min(r.size(), 10); i++) {
                    AnimeSource.Entry e = r.get(i);
                    double sc = entryScore(ref, e);
                    if (best == null || sc > best.score) { best = new Hit(); best.src = s; best.entry = e; best.score = sc; }
                }
                answered++;
                if (best != null && best.score >= 0.95) break;
            } catch (IOException e) { failed = shortWhy(e); }
        }
        if (best != null && best.score >= 0.6) return best;
        WHY.set(answered == 0 && failed != null ? " (search failed: " + failed + ")"
            : best != null ? " (closest: \"" + best.entry.title + "\")" : " (search returned nothing for \"" + (ref.queries().isEmpty() ? "" : ref.queries().get(0)) + "\")");
        return null;
    }

    /** This show's episodes on one specific site (cached per site for 3 hours). */
    private static Series seriesOn(Context c, Ref ref, AnimeSource src) throws IOException {
        File f = new File(cacheFile(c, ref.id).getParentFile(), ref.id + "_" + src.id() + "_v4.json");
        Series stale = null;
        if (f.isFile()) {
            try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
                Series cached = GSON.fromJson(r, new TypeToken<Series>() { }.getType());
                if (cached != null && cached.episodes != null && !cached.episodes.isEmpty()) {
                    renumber(cached.episodes);
                    if (System.currentTimeMillis() - f.lastModified() < 3L * 3600 * 1000) return cached;
                    stale = cached;                    // older than 3 hours: refresh it, but keep it when the site cannot be reached
                }
            } catch (Exception ignored) { }
        }
        try { return seriesFresh(c, ref, src, f); }
        catch (IOException e) { if (stale != null) return stale; throw e; }
    }

    private static Series seriesFresh(Context c, Ref ref, AnimeSource src, File f) throws IOException {
        AnimeSource.Entry entry;
        if (ref.pinSource != null && ref.pinUrl != null && src.id().equals(ref.pinSource)) entry = new AnimeSource.Entry(ref.english, ref.pinUrl, null);
        else {
            Hit h = bestHit(src, ref);
            if (h == null) throw new IOException("title not found" + (WHY.get() == null ? "" : WHY.get()));
            entry = h.entry;
        }
        Series s = build(src, entry);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(GSON.toJson(s).getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) { }
        return s;
    }

    private static String shortWhy(Throwable e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        m = m.replace('\n', ' ');
        return m.length() > 120 ? m.substring(0, 120) + "\u2026" : m;
    }

    /**
     * A direct stream for one episode in the wanted language. Every site is tried in turn (the chosen one first),
     * asking each for the wanted language; only when no site has it does the other language play, and the result says so.
     */
    public static Result stream(Context c, Ref ref, int episode, boolean dub) throws IOException { return stream(c, ref, episode, dub, "best", null); }

    /** Same, preferring a quality ("best", "720p", ...) or one exact server label. */
    public static Result stream(Context c, Ref ref, int episode, boolean dub, String quality, String label) throws IOException { return stream(c, ref, episode, dub, quality, label, true); }

    /** allowOtherSiteDub false (downloads): a dub is only taken from the site the episode was found on, never silently from another one. */
    public static Result stream(Context c, Ref ref, int episode, boolean dub, String quality, String label, boolean allowOtherSiteDub) throws IOException {
        List<String> skipped = new ArrayList<>();
        IOException last = null;
        AnimeSource fbSrc = null; List<AnimeSource.Option> fbOpts = null;
        Result tooBig = null;
        List<AnimeSource> order = new ArrayList<>();
        if (ref.pinSource != null && ref.pinUrl != null) { AnimeSource p = byId(ref.pinSource); if (p != null) order.add(p); }
        else order = ordered(c);
        for (AnimeSource src : order) {
            try {
                Series s = seriesOn(c, ref, src);
                AnimeSource.Ep ep = pick(s, episode);
                if (ep == null) { skipped.add(src.name() + ": no episode " + episode); continue; }
                List<AnimeSource.Option> options = src.options(ep);
                List<AnimeSource.Option> wanted = new ArrayList<>();
                for (AnimeSource.Option o : options) if (o.dub == dub) wanted.add(o);
                wanted = byQuality(wanted, quality, label);
                if (wanted.isEmpty()) {
                    if (fbSrc == null && !options.isEmpty()) { fbSrc = src; fbOpts = options; }
                    skipped.add(src.name() + ": no " + (dub ? "dub" : "sub") + (dub && src instanceof AnimePaheSource ? AnimePaheSource.dubNote() : ""));
                    continue;
                }
                IOException lastOpt = null;
                Result got = resolveWanted(src, wanted, quality, dub, skipped);
                if (got != null) {
                    // this site only has bigger pictures than asked for: keep it as the fallback and see if another site has the size
                    java.util.regex.Matcher qm = java.util.regex.Pattern.compile("(\\d{3,4})").matcher(quality == null ? "" : quality);
                    int hh = heightOf(got.serverLabel);
                    if (qm.find() && hh > Integer.parseInt(qm.group(1)) * 21 / 20 && !"best".equalsIgnoreCase(quality)) {
                        if (tooBig == null) tooBig = got;
                        skipped.add(src.name() + ": only " + hh + "p");
                        continue;
                    }
                    return got;
                }
                lastOpt = lastResolveError;
                skipped.add(src.name() + ": " + shortWhy(lastOpt != null ? lastOpt : new IOException("no server worked")));
            } catch (IOException e) { last = e; skipped.add(src.name() + ": " + shortWhy(e)); }
        }
        if (tooBig != null) return tooBig;
        if (allowOtherSiteDub && dub && !(ref.pinSource != null && ref.pinUrl != null)) {
            Result h = dubFromOtherSite(c, ref, episode, quality, label, order, skipped);
            if (h != null) return h;
        }
        if (fbSrc != null) {
            try {
                // the other language, in the quality that was asked for (not just the site's first server)
                List<AnimeSource.Option> other = new ArrayList<>();
                for (AnimeSource.Option o : fbOpts) if (o.dub != dub) other.add(o);
                if (other.isEmpty()) other = fbOpts;
                other = byQuality(other, quality, null);
                Result r = resolveWanted(fbSrc, other, quality, !dub, skipped);
                if (r == null) {
                    r = new Result();
                    r.stream = fbSrc.resolve(other.get(0));
                    r.site = fbSrc.name(); r.serverLabel = other.get(0).label; r.dub = other.get(0).dub;
                    r.skipped.addAll(skipped);
                }
                r.note = (dub ? "No dub found, playing sub" : "No sub found, playing dub");
                return r;
            } catch (IOException e) { last = e; }
        }
        throw last != null ? last : new IOException("No playable stream found");
    }

    /** Sites other than the ones already tried, in the usual order (the "use the next site" setting does not apply to this). */
    private static List<AnimeSource> otherSites(List<AnimeSource> tried) {
        List<AnimeSource> out = new ArrayList<>();
        for (AnimeSource s : ALL) if (!s.adult() && !tried.contains(s) && !"animestream".equals(s.id())) out.add(s);
        return out;
    }

    /**
     * Dub helper: the chosen site has no dub for this episode, so the other sites are asked for the dub (and only for the dub:
     * the sub is never taken from another site). The result says where the dub came from.
     */
    private static Result dubFromOtherSite(Context c, Ref ref, int episode, String quality, String label, List<AnimeSource> tried, List<String> skipped) {
        for (AnimeSource src : otherSites(tried)) {
            try {
                AnimeSource.Ep ep = pick(seriesOn(c, ref, src), episode);
                if (ep == null) { skipped.add(src.name() + ": no episode " + episode); continue; }
                List<AnimeSource.Option> wanted = new ArrayList<>();
                for (AnimeSource.Option o : src.options(ep)) if (o.dub) wanted.add(o);
                wanted = byQuality(wanted, quality, label);
                if (wanted.isEmpty()) { skipped.add(src.name() + ": no dub"); continue; }
                Result got = resolveWanted(src, wanted, quality, true, skipped);
                if (got != null) {
                    got.note = "Dub taken from " + src.name() + (tried.isEmpty() ? "" : " (" + tried.get(0).name() + " has none)");
                    return got;
                }
                skipped.add(src.name() + ": " + shortWhy(lastResolveError != null ? lastResolveError : new IOException("no server worked")));
            } catch (IOException e) { skipped.add(src.name() + ": " + shortWhy(e)); }
        }
        return null;
    }

    // ---- how many episodes exist subbed / dubbed on the site in use

    public interface CountCallback { void onCount(int sub, int dub, int checked, int total, boolean done); }

    /** Cached result of an earlier count (6 hours), or null. {sub, dub, total}. */
    public static int[] cachedCount(Context c, int id) {
        String v = c.getSharedPreferences("fh_subdub", Context.MODE_PRIVATE).getString("k4_" + id, null);
        if (v == null) return null;
        try {
            String[] a = v.split(",");
            if (System.currentTimeMillis() - Long.parseLong(a[3]) > 6L * 3600 * 1000) return null;
            return new int[]{Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2])};
        } catch (Exception e) { return null; }
    }

    /** Asks the site which languages each episode has. Blocking; reports progress as it goes. */
    public static void countLanguages(Context c, Ref ref, int id, final java.util.concurrent.atomic.AtomicBoolean stop, final CountCallback cb) throws IOException {
        Series sr = series(c, ref);
        final AnimeSource src = byId(sr.sourceId);
        if (src == null) throw new IOException("no source");
        final List<AnimeSource.Ep> eps = new ArrayList<>(sr.episodes);
        final int total = eps.size();
        final java.util.concurrent.atomic.AtomicInteger sub = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger dub = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        for (final AnimeSource.Ep e : eps) {
            pool.execute(() -> {
                if (stop.get()) return;
                try {
                    boolean hs = false, hd = false;
                    for (AnimeSource.Option o : src.options(e)) { if (o.dub) hd = true; else hs = true; }
                    if (hs) sub.incrementAndGet();
                    if (hd) dub.incrementAndGet();
                } catch (Throwable ignored) { }
                int d = done.incrementAndGet();
                if (d % 3 == 0 || d == total) cb.onCount(sub.get(), dub.get(), d, total, d == total);
            });
        }
        pool.shutdown();
        try { pool.awaitTermination(10, java.util.concurrent.TimeUnit.MINUTES); } catch (InterruptedException ignored) { }
        if (stop.get()) return;
        c.getSharedPreferences("fh_subdub", Context.MODE_PRIVATE).edit()
            .putString("k4_" + id, sub.get() + "," + dub.get() + "," + total + "," + System.currentTimeMillis()).apply();
    }
}
