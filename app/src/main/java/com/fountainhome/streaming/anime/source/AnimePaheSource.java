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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AnimePahe (the real site): JSON API for search and episodes, the play page lists the kwik players (sub/dub and resolution per button).
 * The site sits behind a browser check: AnimeNet opens the check page (Challenge) when asked and repeats the request.
 */
public class AnimePaheSource extends AnimeSource {
    private static final String[] MIRRORS = {"https://animepahe.pw", "https://animepahe.com", "https://animepahe.org", "https://animepahe.si", "https://animepahe.ru"};
    private static final Pattern SESSION = Pattern.compile("/(?:anime|play)/([0-9a-fA-F-]{8,})");
    private static volatile String base;       // the mirror that last worked

    @Override public String id() { return "animepahe"; }
    @Override public String name() { return "AnimePahe"; }

    /** Addresses that answered with some other site (parked, "for sale", ads): skipped for 15 minutes. */
    private static final java.util.Map<String, Long> BAD = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<String> bases(String preferred) {
        List<String> l = new ArrayList<>();
        if (preferred != null) l.add(preferred);
        if (base != null && !l.contains(base)) l.add(base);
        for (String m : MIRRORS) if (!l.contains(m)) l.add(m);
        List<String> ok = new ArrayList<>();
        for (String m : l) { Long t = BAD.get(m); if (t == null || System.currentTimeMillis() - t > 900_000L) ok.add(m); }
        return ok.isEmpty() ? l : ok;
    }

    /** True when the answer is what this path should give: data for /api, the server list (or its redirect page) for /play. */
    private static boolean real(String path, String body) {
        String t = body == null ? "" : body.trim();
        if (path.startsWith("/api")) return t.startsWith("{") || t.startsWith("[");
        if (path.startsWith("/play")) return t.contains("data-src") || t.toLowerCase(java.util.Locale.ROOT).contains("redirecting");
        return !t.isEmpty();
    }

    private static String peek(String body) {
        String t = body == null ? "" : body.replaceAll("(?s)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return t.length() > 70 ? t.substring(0, 70) : t;
    }

    private static final class Page { final String body, base; Page(String b, String base) { this.body = b; this.base = base; } }

    /** Gets a path from the first mirror that answers. A cancelled or failed check stops everything. */
    private static Page fetchPath(String path, String referer, String preferred) throws IOException {
        IOException last = null;
        for (String b : bases(preferred)) {
            try {
                String body = AnimeNet.get(b + path, AnimeNet.map("Referer", referer != null ? referer : b + "/", "Accept", "application/json, text/html, */*"));
                if (!real(path, body)) { BAD.put(b, System.currentTimeMillis()); last = new IOException(b.replace("https://", "") + " is not AnimePahe (\"" + peek(body) + "\")"); continue; }
                base = b;
                return new Page(body, b);
            } catch (IOException e) {
                last = e;
                if (String.valueOf(e.getMessage()).toLowerCase().contains("verif")) throw e;
            }
        }
        throw last != null ? last : new IOException("AnimePahe is not reachable");
    }

    /** Playback goes through the gateway (cleans the pieces, keeps what was seen); downloads use the plain address. */
    @Override public Stream resolve(Option o) throws IOException {
        Stream s = super.resolve(o);
        if (com.fountainhome.streaming.stream.StreamGateway.playback() && s.url.toLowerCase(java.util.Locale.ROOT).contains(".m3u8")) {
            Stream g = new Stream(com.fountainhome.streaming.stream.StreamGateway.get().hls(s.url, s.headers), new java.util.HashMap<String, String>());
            g.subs.addAll(s.subs);
            return g;
        }
        return s;
    }

    @Override public List<Entry> search(String q) throws IOException {
        Page p = fetchPath("/api?m=search&q=" + AnimeNet.enc(q.trim()), null, null);
        List<Entry> main = new ArrayList<>(), dubbed = new ArrayList<>();
        try {
            JSONArray data = new JSONObject(p.body).optJSONArray("data");
            if (data != null) for (int i = 0; i < data.length(); i++) {
                JSONObject o = data.optJSONObject(i);
                if (o == null) continue;
                String session = o.optString("session"), title = o.optString("title");
                if (session.isEmpty() || title.isEmpty()) continue;
                String poster = o.optString("poster");
                Entry e = new Entry(title, p.base + "/anime/" + session, poster.isEmpty() ? null : poster);
                // dubbed copies are listed as their own titles: keep the original first
                (title.toLowerCase().matches(".*(\\(dub\\)|\\bdub\\b).*") ? dubbed : main).add(e);
            }
        } catch (JSONException e) { throw new IOException("AnimePahe sent an unexpected answer"); }
        main.addAll(dubbed);
        return main;
    }

    @Override public List<Ep> episodes(Entry series) throws IOException {
        Matcher m = SESSION.matcher(series.url);
        if (!m.find()) throw new IOException("Bad AnimePahe URL");
        String animeId = m.group(1);
        String b = AnimeNet.origin(series.url);
        List<Ep> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int page = 1, last = 1;
        try {
            do {
                Page p = fetchPath("/api?m=release&id=" + animeId + "&sort=episode_asc&page=" + page, series.url, b);
                b = p.base;
                JSONObject r = new JSONObject(p.body);
                JSONArray data = r.optJSONArray("data");
                if (data != null) for (int i = 0; i < data.length(); i++) {
                    JSONObject o = data.optJSONObject(i);
                    if (o == null) continue;
                    String session = o.optString("session");
                    if (session.isEmpty() || !seen.add(session)) continue;
                    float n = (float) o.optDouble("episode", out.size() + 1);
                    String title = o.optString("title");
                    String num = n % 1f == 0f ? String.valueOf((int) n) : String.valueOf(n);
                    out.add(new Ep(title.isEmpty() ? "Episode " + num : title, b + "/play/" + animeId + "/" + session, n));
                }
                last = Math.max(1, r.optInt("last_page", 1));
                page++;
            } while (page <= last && page < 60);
        } catch (JSONException e) { throw new IOException("AnimePahe sent an unexpected answer"); }
        if (out.isEmpty()) throw new IOException("AnimePahe returned no episodes");
        Collections.sort(out, new Comparator<Ep>() { @Override public int compare(Ep a, Ep c) { return Float.compare(a.number, c.number); } });
        return out;
    }

    @Override public List<Option> options(Ep ep) throws IOException {
        String path = ep.url.substring(AnimeNet.origin(ep.url).length());
        Page p = fetchPath(path, ep.url, AnimeNet.origin(ep.url));
        Document doc = Jsoup.parse(p.body, p.base + "/");
        final List<Option> found = new ArrayList<>();
        final List<Integer> heights = new ArrayList<>();
        for (Element e : doc.select("#resolutionMenu button, #resolutionMenu [data-src]")) {
            String src = e.attr("data-src").trim();
            if (src.isEmpty()) continue;
            String url = e.absUrl("data-src");
            if (url.isEmpty()) url = src;
            String res = e.attr("data-resolution").trim();
            String audio = e.attr("data-audio").trim().toLowerCase();
            String fan = e.attr("data-fansub").trim();
            boolean dub = audio.equals("eng") || audio.equals("en") || e.text().toLowerCase().contains("dub");
            String label = "Kwik" + (res.isEmpty() ? "" : " " + res + "p") + (fan.isEmpty() ? "" : " · " + fan);
            int h; try { h = Integer.parseInt(res); } catch (NumberFormatException x) { h = 0; }
            // keep the list sorted: highest resolution first
            int at = 0; while (at < heights.size() && heights.get(at) >= h) at++;
            heights.add(at, h);
            found.add(at, new Option(label, dub, url, ep.url));
        }
        if (found.isEmpty()) {
            Matcher m = Pattern.compile("https?://kwik\\.[a-z]+/e/[A-Za-z0-9]+").matcher(p.body.replace("\\/", "/"));
            Set<String> seen = new HashSet<>();
            while (m.find()) if (seen.add(m.group())) found.add(new Option("Kwik", false, m.group(), ep.url));
        }
        if (found.isEmpty()) throw new IOException("AnimePahe returned no servers");
        return found;
    }
}
