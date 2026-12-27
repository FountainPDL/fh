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

    /** Gets a path from the first mirror that answers. A cancelled or failed check stops everything; if every mirror fails the message says what each one did. */
    private static Page fetchPath(String path, String referer, String preferred) throws IOException {
        IOException last = null;
        StringBuilder all = new StringBuilder();
        for (String b : bases(preferred)) {
            String host = b.replace("https://", "");
            try {
                String body = AnimeNet.get(b + path, AnimeNet.map("Referer", referer != null ? referer : b + "/", "Accept", "application/json, text/html, */*"));
                if (!real(path, body)) {
                    // only a page that is plainly another website (HTML) puts a mirror aside; an odd answer to one question does not
                    String t = body == null ? "" : body.toLowerCase(java.util.Locale.ROOT);
                    if (t.contains("<html") || t.contains("<!doctype")) BAD.put(b, System.currentTimeMillis());
                    last = new IOException(host + " is not AnimePahe (\"" + peek(body) + "\")");
                    all.append(host).append(": not AnimePahe (\"").append(peek(body)).append("\"); ");
                    continue;
                }
                base = b;
                return new Page(body, b);
            } catch (IOException e) {
                last = e;
                if (String.valueOf(e.getMessage()).toLowerCase().contains("verif")) throw e;
                String m = String.valueOf(e.getMessage());
                all.append(host).append(": ").append(m.length() > 60 ? m.substring(0, 60) : m).append("; ");
            }
        }
        if (all.length() > 0) throw new IOException("no AnimePahe address answered \u2014 " + all.toString().trim());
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

    // ------------------------------------------------------------------ dubbed copies
    // AnimePahe lists a dubbed show as its own title ("Name (Dub)") with its own episodes. The episode list of the original carries
    // the matching dubbed episode after DUB_MARK, and options() reads both play pages, so the dub shows up as extra servers.

    private static final String DUB_MARK = "#dub=";
    private static final Pattern DUB_WORD = Pattern.compile(".*(\\(dub\\)|\\bdub\\b).*", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEIGHT = Pattern.compile("(\\d{3,4})\\s*p", Pattern.CASE_INSENSITIVE);

    private static boolean isDubTitle(String t) { return t != null && DUB_WORD.matcher(t).matches(); }
    private static String plain(String t) { return t.toLowerCase(java.util.Locale.ROOT).replaceAll("\\(dub\\)|\\bdub\\b", " ").replaceAll("[^a-z0-9]+", " ").trim(); }

    private static final class Raw { float number; String title, session; }

    private static List<Raw> release(String animeId, String referer, String preferred, String[] baseOut) throws IOException {
        List<Raw> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int page = 1, last = 1;
        String b = preferred;
        try {
            do {
                Page p = fetchPath("/api?m=release&id=" + animeId + "&sort=episode_asc&page=" + page, referer, b);
                b = p.base;
                JSONObject r = new JSONObject(p.body);
                JSONArray data = r.optJSONArray("data");
                if (data != null) for (int i = 0; i < data.length(); i++) {
                    JSONObject o = data.optJSONObject(i);
                    if (o == null) continue;
                    String session = o.optString("session");
                    if (session.isEmpty() || !seen.add(session)) continue;
                    Raw x = new Raw();
                    x.number = (float) o.optDouble("episode", out.size() + 1);
                    x.title = o.optString("title");
                    x.session = session;
                    out.add(x);
                }
                last = Math.max(1, r.optInt("last_page", 1));
                page++;
            } while (page <= last && page < 60);
        } catch (JSONException e) { throw new IOException("AnimePahe sent an unexpected answer"); }
        if (baseOut != null) baseOut[0] = b;
        return out;
    }

    private static volatile String dubWhy = "";
    /** What the last dub look-up saw, for the "Skipped" line when no dub is found. */
    static String dubNote() { return dubWhy; }

    private static java.util.Set<String> words(String t) {
        java.util.Set<String> w = new HashSet<>();
        for (String x : plain(t).split(" ")) if (x.length() > 0) w.add(x);
        return w;
    }

    private static double overlap(String a, String b) {
        java.util.Set<String> x = words(a), y = words(b), both = new HashSet<>(x);
        both.retainAll(y);
        java.util.Set<String> all = new HashSet<>(x);
        all.addAll(y);
        return all.isEmpty() ? 0 : (double) both.size() / all.size();
    }

    /** The dubbed copy of a title (its id), found by asking the site for the same name; null when there is none. */
    private static String dubTwin(Entry series, String base) {
        dubWhy = "";
        try {
            if (isDubTitle(series.title)) return null;
            String bestId = null, bestTitle = null; double best = 0;
            List<String> seenDubs = new ArrayList<>();
            String failures = null;
            for (String q : new String[]{series.title + " dub", series.title, series.title + " (Dub)"}) {
                JSONArray data;
                try {
                    Page p = fetchPath("/api?m=search&q=" + AnimeNet.enc(q.trim()), null, base);
                    data = new JSONObject(p.body).optJSONArray("data");
                } catch (IOException | JSONException e) {
                    if (String.valueOf(e.getMessage()).toLowerCase().contains("verif")) throw new IOException(e.getMessage());
                    failures = e.getMessage();
                    continue;
                }
                if (data != null) for (int i = 0; i < data.length(); i++) {
                    JSONObject o = data.optJSONObject(i);
                    if (o == null) continue;
                    String t = o.optString("title"), id = o.optString("session");
                    if (id.isEmpty() || !isDubTitle(t)) continue;
                    if (!seenDubs.contains(t)) seenDubs.add(t);
                    double sc = overlap(t, series.title);
                    if (sc > best) { best = sc; bestId = id; bestTitle = t; }
                }
                if (best >= 0.99) break;
            }
            if (bestId != null && best >= 0.6) { dubWhy = ""; return bestId; }
            dubWhy = seenDubs.isEmpty() && failures != null ? " (the search failed: " + failures + ")"
                : seenDubs.isEmpty() ? " (the site has no dubbed copy of \"" + series.title + "\")"
                : " (dubbed copies seen: " + android.text.TextUtils.join(", ", seenDubs.subList(0, Math.min(3, seenDubs.size()))) + " \u2014 none matched \"" + series.title + "\")";
        } catch (Exception e) { dubWhy = " (looking for a dub failed: " + e.getMessage() + ")"; }
        return null;
    }

    @Override public List<Ep> episodes(Entry series) throws IOException {
        Matcher m = SESSION.matcher(series.url);
        if (!m.find()) throw new IOException("Bad AnimePahe URL");
        String animeId = m.group(1);
        String[] bo = new String[1];
        List<Raw> main = release(animeId, series.url, AnimeNet.origin(series.url), bo);
        if (main.isEmpty()) throw new IOException("AnimePahe returned no episodes");
        String b = bo[0];
        java.util.Map<Integer, String> dub = new java.util.HashMap<>();
        String twin = dubTwin(series, b);
        if (twin != null) {
            try { for (Raw r : release(twin, b + "/anime/" + twin, b, null)) dub.put(Math.round(r.number * 100), twin + "/" + r.session); }
            catch (IOException e) { if (String.valueOf(e.getMessage()).toLowerCase().contains("verif")) throw e; /* sub only */ }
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

    /** Reads the server buttons of one play page. forceDub marks all of them as dubbed (the page of the dubbed copy). */
    private static void readServers(String url, String referer, boolean forceDub, List<Option> found, List<Integer> heights) throws IOException {
        String path = url.substring(AnimeNet.origin(url).length());
        Page p = fetchPath(path, referer, AnimeNet.origin(url));
        Document doc = Jsoup.parse(p.body, p.base + "/");
        int before = found.size();
        for (Element e : doc.select("[data-src]")) {
            String src = e.attr("data-src").trim();
            if (src.isEmpty()) continue;
            String u = e.absUrl("data-src");
            if (u.isEmpty()) u = src;
            if (!u.startsWith("http") || u.equals(p.base + "/")) continue;
            String text = e.text().trim();
            String res = e.attr("data-resolution").trim();
            if (res.isEmpty()) res = e.attr("data-quality").trim();
            int h = 0;
            Matcher hm = HEIGHT.matcher(res.isEmpty() ? text : res);
            if (hm.find()) h = Integer.parseInt(hm.group(1));
            else { try { h = Integer.parseInt(res); } catch (NumberFormatException x) { h = 0; } }
            String audio = e.attr("data-audio").trim().toLowerCase();
            String fan = e.attr("data-fansub").trim();
            boolean av1 = "1".equals(e.attr("data-av1").trim()) || text.toLowerCase().contains("av1");
            boolean dub = forceDub || audio.equals("eng") || audio.equals("en") || audio.equals("english") || text.toLowerCase().contains("dub");
            String label = "Kwik" + (h > 0 ? " " + h + "p" : "") + (fan.isEmpty() ? "" : " \u00B7 " + fan) + (av1 ? " \u00B7 AV1" : "");
            boolean dup = false;
            for (Option o : found) if (o.url.equals(u)) { dup = true; break; }
            if (dup) continue;
            // sub first, then dub; inside each, the highest resolution first
            int at = 0;
            while (at < found.size() && (found.get(at).dub == dub ? heights.get(at) >= h : (!found.get(at).dub && dub))) at++;
            heights.add(at, h);
            found.add(at, new Option(label, dub, u, referer));
        }
        if (found.size() == before) {
            Matcher m = Pattern.compile("https?://kwik\\.[a-z]+/e/[A-Za-z0-9]+").matcher(p.body.replace("\\/", "/"));
            Set<String> seen = new HashSet<>();
            while (m.find()) if (seen.add(m.group())) { found.add(new Option("Kwik", forceDub, m.group(), referer)); heights.add(0); }
        }
    }

    @Override public List<Option> options(Ep ep) throws IOException {
        String url = ep.url, dubPart = null;
        int hash = url.indexOf(DUB_MARK);
        if (hash >= 0) { dubPart = url.substring(hash + DUB_MARK.length()); url = url.substring(0, hash); }
        final List<Option> found = new ArrayList<>();
        final List<Integer> heights = new ArrayList<>();
        readServers(url, url, false, found, heights);
        if (dubPart != null) {
            try { readServers(AnimeNet.origin(url) + "/play/" + dubPart, url, true, found, heights); }
            catch (IOException e) { if (String.valueOf(e.getMessage()).toLowerCase().contains("verif")) throw e; /* the dub page is optional */ }
        }
        if (found.isEmpty()) throw new IOException("AnimePahe returned no servers");
        return found;
    }
}
