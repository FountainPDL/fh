package com.fountainhome.streaming.anime.source;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AnimePahe, written again from the start.
 *
 * How the site works: a JSON API (search, release list) and, per episode, a play page whose server menu lists one
 * kwik player per group, resolution and language. The player page hides the real playlist in a packed script.
 * The site sits behind a browser check which AnimeNet handles (it opens the check once and repeats the request).
 *
 * What this version does on purpose:
 *  - one place that talks to the site (Site), remembers the mirror that worked and a short-lived page cache,
 *  - tries the other mirrors only when a mirror cannot be reached, never after a cancelled check,
 *  - reads the server menu by what each button says (resolution, group, language, AV1), not by where it sits,
 *  - lists every quality the page has, best picture first inside each language, AV1 (hard on many phones) last,
 *  - says what it saw when a page has no servers, so a site change is visible in the error log.
 */
public class AnimePaheSource extends AnimeSource {
    private static final String[] MIRRORS = {"https://animepahe.pw", "https://animepahe.com", "https://animepahe.org", "https://animepahe.si", "https://animepahe.ru"};
    private static final Pattern SESSION = Pattern.compile("/(?:anime|play)/([0-9a-fA-F-]{8,})");
    private static final Pattern DUB_WORD = Pattern.compile(".*(\\(dub\\)|\\bdub\\b).*", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEIGHT = Pattern.compile("(\\d{3,4})\\s*p", Pattern.CASE_INSENSITIVE);
    private static final String DUB_MARK = "#dub=";

    @Override public String id() { return "animepahe"; }
    @Override public String name() { return "AnimePahe"; }

    // ------------------------------------------------------------------ talking to the site

    private static final class Site {
        private static volatile String good;                                   // the mirror that last answered
        private static final Map<String, Object[]> CACHE = new LinkedHashMap<String, Object[]>() {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > 24; }
        };

        static final class Page { final String body, base; Page(String body, String base) { this.body = body; this.base = base; } }

        static boolean cancelled(IOException e) {
            String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
            return m.contains("verif") || m.contains("cancel");
        }

        /** Addresses that answered with some other site (parked, "for sale", ads): skipped for 15 minutes. */
        private static final Map<String, Long> BAD = new java.util.concurrent.ConcurrentHashMap<>();

        private static boolean bad(String b) { Long t = BAD.get(b); return t != null && System.currentTimeMillis() - t < 900_000L; }

        private static List<String> order(String preferred) {
            List<String> l = new ArrayList<>();
            if (preferred != null && preferred.startsWith("http")) l.add(preferred);
            if (good != null && !l.contains(good)) l.add(good);
            for (String m : MIRRORS) if (!l.contains(m)) l.add(m);
            List<String> ok = new ArrayList<>();
            for (String m : l) if (!bad(m)) ok.add(m);
            return ok.isEmpty() ? l : ok;
        }

        /** True when the answer is what this path should give: data for /api, the server list page for /play. */
        private static boolean real(String path, String body) {
            String t = body == null ? "" : body.trim();
            if (path.startsWith("/api")) return t.startsWith("{") || t.startsWith("[");
            if (path.startsWith("/play")) return t.contains("data-src") || t.toLowerCase(Locale.ROOT).contains("redirecting");
            return !t.isEmpty();
        }

        private static String peek(String body) {
            String t = body == null ? "" : body.replaceAll("(?s)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
            return t.length() > 70 ? t.substring(0, 70) : t;
        }

        /** Gets a path from the first mirror that answers; pages are kept for a minute so one episode is not fetched twice. */
        static Page get(String path, String referer, String preferred) throws IOException {
            String key = path;
            synchronized (CACHE) {
                Object[] c = CACHE.get(key);
                if (c != null && System.currentTimeMillis() - (Long) c[0] < 60_000) return (Page) c[1];
            }
            IOException last = null;
            for (String b : order(preferred)) {
                try {
                    String body = AnimeNet.get(b + path, AnimeNet.map("Referer", referer != null ? referer : b + "/", "Accept", "application/json, text/html, */*"));
                    if (!real(path, body)) { BAD.put(b, System.currentTimeMillis()); last = new IOException(b.replace("https://", "") + " is not AnimePahe (\"" + peek(body) + "\")"); continue; }
                    good = b;
                    if (path.startsWith("/play") && !body.contains("data-src") && body.length() < 20000 && body.toLowerCase(Locale.ROOT).contains("redirecting")) {
                        // a "Redirecting..." page that only a real browser follows: let the hidden browser load it and read the page it ends on
                        body = com.fountainhome.streaming.anime.source.Challenge.fetchViaBrowser(AnimeNet.context(), b + path,
                            AnimeNet.map("Referer", referer != null ? referer : b + "/"));
                    }
                    if (!real(path, body) || (path.startsWith("/play") && !body.contains("data-src") && !body.toLowerCase(Locale.ROOT).contains("redirecting"))) {
                        BAD.put(b, System.currentTimeMillis()); last = new IOException(b.replace("https://", "") + " is not AnimePahe (\"" + peek(body) + "\")"); continue;
                    }
                    Page p = new Page(body, b);
                    if (path.startsWith("/api") || body.contains("data-src")) synchronized (CACHE) { CACHE.put(key, new Object[]{System.currentTimeMillis(), p}); }
                    return p;
                } catch (IOException e) {
                    last = e;
                    if (cancelled(e)) throw e;
                }
            }
            throw last != null ? last : new IOException("AnimePahe is not reachable");
        }

        static JSONObject json(String path, String referer, String preferred, String[] baseOut) throws IOException {
            Page p = get(path, referer, preferred);
            if (baseOut != null) baseOut[0] = p.base;
            try { return new JSONObject(p.body); }
            catch (JSONException e) { throw new IOException("AnimePahe sent something that is not data (" + (p.body.length() > 80 ? p.body.substring(0, 80).replaceAll("\\s+", " ") : p.body) + ")"); }
        }
    }

    private static boolean isDubTitle(String t) { return t != null && DUB_WORD.matcher(t).matches(); }
    private static String plain(String t) { return t.toLowerCase(Locale.ROOT).replaceAll("\\(dub\\)|\\bdub\\b", " ").replaceAll("[^a-z0-9]+", " ").trim(); }

    // ------------------------------------------------------------------ search

    private static final class Hit { String title, session, poster; }

    private static List<Hit> searchHits(String q, String preferred, String[] baseOut) throws IOException {
        JSONObject r = Site.json("/api?m=search&q=" + AnimeNet.enc(q.trim()), null, preferred, baseOut);
        List<Hit> out = new ArrayList<>();
        JSONArray data = r.optJSONArray("data");
        if (data != null) for (int i = 0; i < data.length(); i++) {
            JSONObject o = data.optJSONObject(i);
            if (o == null) continue;
            Hit h = new Hit();
            h.session = o.optString("session");
            h.title = o.optString("title");
            h.poster = o.optString("poster");
            if (!h.session.isEmpty() && !h.title.isEmpty()) out.add(h);
        }
        return out;
    }

    @Override public List<Entry> search(String q) throws IOException {
        String[] b = new String[1];
        List<Hit> hits = searchHits(q, null, b);
        List<Entry> main = new ArrayList<>(), dubbed = new ArrayList<>();
        for (Hit h : hits) {
            Entry e = new Entry(h.title, b[0] + "/anime/" + h.session, h.poster.isEmpty() ? null : h.poster);
            (isDubTitle(h.title) ? dubbed : main).add(e);     // a dubbed copy is its own title: the original comes first
        }
        main.addAll(dubbed);
        return main;
    }

    // ------------------------------------------------------------------ episodes

    private static final class Raw { float number; String title, session; }

    private static List<Raw> release(String animeId, String referer, String preferred, String[] baseOut) throws IOException {
        List<Raw> out = new ArrayList<>();
        Map<String, Boolean> seen = new HashMap<>();
        int page = 1, last = 1;
        String b = preferred;
        do {
            String[] bo = new String[1];
            JSONObject r = Site.json("/api?m=release&id=" + animeId + "&sort=episode_asc&page=" + page, referer, b, bo);
            b = bo[0];
            JSONArray data = r.optJSONArray("data");
            if (data != null) for (int i = 0; i < data.length(); i++) {
                JSONObject o = data.optJSONObject(i);
                if (o == null) continue;
                String session = o.optString("session");
                if (session.isEmpty() || seen.put(session, true) != null) continue;
                Raw x = new Raw();
                double n = o.optDouble("episode", Double.NaN);
                x.number = Double.isNaN(n) ? out.size() + 1 : (float) n;
                x.title = o.optString("title");
                x.session = session;
                out.add(x);
            }
            last = Math.max(1, r.optInt("last_page", 1));
            page++;
        } while (page <= last && page < 80);
        if (baseOut != null) baseOut[0] = b;
        return out;
    }

    /** The dubbed copy of a title, found by asking the site for the same name. Null when there is none. */
    private static String dubTwin(Entry series, String base) {
        try {
            if (isDubTitle(series.title)) return null;
            String want = plain(series.title);
            for (String q : new String[]{series.title, series.title + " dub"}) {
                for (Hit h : searchHits(q, base, null)) if (isDubTitle(h.title) && plain(h.title).equals(want)) return h.session;
            }
        } catch (Exception e) { /* no dub */ }
        return null;
    }

    @Override public List<Ep> episodes(Entry series) throws IOException {
        Matcher m = SESSION.matcher(series.url);
        if (!m.find()) throw new IOException("Bad AnimePahe address");
        String animeId = m.group(1);
        String[] bo = new String[1];
        List<Raw> main = release(animeId, series.url, AnimeNet.origin(series.url), bo);
        if (main.isEmpty()) throw new IOException("AnimePahe returned no episodes");
        String b = bo[0];
        Map<Integer, String> dub = new HashMap<>();
        String twin = dubTwin(series, b);
        if (twin != null) {
            try { for (Raw r : release(twin, b + "/anime/" + twin, b, null)) dub.put(Math.round(r.number * 100), twin + "/" + r.session); }
            catch (IOException e) { if (Site.cancelled(e)) throw e; /* sub only */ }
        }
        List<Ep> out = new ArrayList<>();
        for (Raw r : main) {
            String num = r.number % 1f == 0f ? String.valueOf((int) r.number) : String.valueOf(r.number);
            String d = dub.get(Math.round(r.number * 100));
            out.add(new Ep(r.title.isEmpty() ? "Episode " + num : r.title, b + "/play/" + animeId + "/" + r.session + (d != null ? DUB_MARK + d : ""), r.number));
        }
        Collections.sort(out, new Comparator<Ep>() { @Override public int compare(Ep a, Ep c) { return Float.compare(a.number, c.number); } });
        return out;
    }

    // ------------------------------------------------------------------ servers of one episode

    private static final class Server {
        String url, group, audio, text;
        int height;
        boolean av1, dub;
    }

    /** Reads every server button of a play page, whatever the menu around it is called. */
    private static List<Server> readServers(String url, String referer, boolean forceDub) throws IOException {
        Site.Page p = Site.get(url.substring(AnimeNet.origin(url).length()), referer, AnimeNet.origin(url));
        Document doc = Jsoup.parse(p.body, p.base + "/");
        Map<String, Server> byUrl = new LinkedHashMap<>();
        for (Element e : doc.select("[data-src]")) {
            String src = e.attr("data-src").trim();
            if (src.isEmpty()) continue;
            String abs = e.absUrl("data-src");
            if (abs.isEmpty()) abs = src;
            if (!abs.startsWith("http") || abs.equals(p.base + "/") ) continue;
            Server s = new Server();
            s.url = abs;
            s.text = e.text().trim();
            s.group = e.attr("data-fansub").trim();
            s.audio = e.attr("data-audio").trim().toLowerCase(Locale.ROOT);
            s.av1 = "1".equals(e.attr("data-av1").trim()) || s.text.toLowerCase(Locale.ROOT).contains("av1");
            String res = e.attr("data-resolution").trim();
            if (res.isEmpty()) res = e.attr("data-quality").trim();
            Matcher hm = HEIGHT.matcher(res.isEmpty() ? s.text : res);
            if (hm.find()) s.height = Integer.parseInt(hm.group(1));
            else { try { s.height = Integer.parseInt(res); } catch (NumberFormatException x) { s.height = 0; } }
            s.dub = forceDub || s.audio.equals("eng") || s.audio.equals("en") || s.audio.equals("english") || s.text.toLowerCase(Locale.ROOT).contains("dub");
            byUrl.put(abs, s);
        }
        if (byUrl.isEmpty()) { // an older or changed page: take any kwik player address in the text
            Matcher m = Pattern.compile("https?://kwik\\.[a-z]+/e/[A-Za-z0-9]+").matcher(p.body.replace("\\/", "/"));
            while (m.find()) if (!byUrl.containsKey(m.group())) {
                Server s = new Server();
                s.url = m.group(); s.dub = forceDub; s.audio = ""; s.group = ""; s.text = "";
                byUrl.put(m.group(), s);
            }
        }
        if (byUrl.isEmpty()) {
            String title = doc.title();
            throw new IOException("AnimePahe's play page had no servers (page \"" + (title.length() > 40 ? title.substring(0, 40) : title) + "\", "
                + (p.body.length() / 1024) + " KB, " + doc.select("button").size() + " buttons, text: \"" + (doc.text().length() > 100 ? doc.text().substring(0, 100) : doc.text()) + "\"). The site may have changed");
        }
        return new ArrayList<>(byUrl.values());
    }

    private static Option toOption(Server s, String referer) {
        String label = "Kwik" + (s.height > 0 ? " " + s.height + "p" : "") + (s.group.isEmpty() ? "" : " \u00B7 " + s.group) + (s.av1 ? " \u00B7 AV1" : "");
        return new Option(label, s.dub, s.url, referer);
    }

    @Override public List<Option> options(Ep ep) throws IOException {
        String url = ep.url, dubPart = null;
        int hash = url.indexOf(DUB_MARK);
        if (hash >= 0) { dubPart = url.substring(hash + DUB_MARK.length()); url = url.substring(0, hash); }
        List<Server> all = readServers(url, url, false);
        if (dubPart != null) {
            try { all.addAll(readServers(AnimeNet.origin(url) + "/play/" + dubPart, url, true)); }
            catch (IOException e) { if (Site.cancelled(e)) throw e; /* the dub page is optional */ }
        }
        // per language: normal encodes before AV1, then the biggest picture first
        Collections.sort(all, new Comparator<Server>() {
            @Override public int compare(Server a, Server b) {
                if (a.dub != b.dub) return a.dub ? 1 : -1;
                if (a.av1 != b.av1) return a.av1 ? 1 : -1;
                return b.height - a.height;
            }
        });
        List<Option> out = new ArrayList<>();
        for (Server s : all) out.add(toOption(s, url));
        return out;
    }

    // ------------------------------------------------------------------ the stream

    /** The player page hides the playlist in a packed script. It is then served through the local helper with the headers kwik wants. */
    @Override public Stream resolve(Option o) throws IOException {
        String html = AnimeNet.get(o.url, AnimeNet.map("Referer", o.referer));
        List<String> texts = new ArrayList<>();
        texts.add(html);
        texts.addAll(AnimeNet.unpackAll(html));
        String found = null;
        for (String t : texts) { found = AnimeNet.findStreamUrl(t); if (found != null) break; }
        if (found == null) return AnimeNet.toStream(o.url, o.referer);
        String org = AnimeNet.origin(o.url);
        if (found.toLowerCase(Locale.ROOT).split("[?#]")[0].endsWith(".m3u8"))
            return new Stream(AniPmProxy.get().manifestUrl(found, org + "/", org, true), new HashMap<String, String>());
        return new Stream(found, AnimeNet.map("Referer", org + "/", "Origin", org));
    }
}
