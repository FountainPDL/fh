package com.fountainhome.streaming.anime.source;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * animeheaven.me: plain HTML, no browser check. Direct MP4 files.
 *  - search: search.php (the query goes in "s"; "q" is tried when that finds nothing)
 *  - series page: anime.php?<id>; every episode is a link inside .linetitle2 whose id attribute is the episode's key
 *  - the episode's key is sent as the cookie "key" to gate.php, which answers with a page holding <video><source src=mp4> tags
 *    (the stream address carries an expiring token, so it is only fetched when playing).
 *  An episode can have several versions (sub / dub) with a key each; they are kept together in the episode's address.
 */
public class AnimeHeavenSource extends AnimeSource {
    private static final String BASE = "https://animeheaven.me";
    private static final Pattern NUM = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    @Override public String id() { return "animeheaven"; }
    @Override public String name() { return "AnimeHeaven"; }

    private static Map<String, String> page(String referer) {
        return AnimeNet.map("Referer", referer != null ? referer : BASE + "/", "Accept", "text/html,application/xhtml+xml,*/*");
    }

    // ------------------------------------------------------------------ search

    @Override public List<Entry> search(String q) throws IOException {
        String query = q.trim();
        List<Entry> out = searchWith("s", query);
        if (out.isEmpty()) out = searchWith("q", query);
        return out;
    }

    private List<Entry> searchWith(String param, String query) throws IOException {
        String html = AnimeNet.get(BASE + "/search.php?" + param + "=" + AnimeNet.enc(query), page(BASE + "/"));
        Document doc = Jsoup.parse(html, BASE + "/");
        Map<String, Entry> found = new LinkedHashMap<>();
        for (Element a : doc.select("a[href*=anime.php?]")) {
            String href = a.absUrl("href");
            if (href.isEmpty()) continue;
            int at = href.indexOf("anime.php?");
            String key = href.substring(at + 10).split("[&#]")[0];
            if (key.isEmpty()) continue;
            String url = BASE + "/anime.php?" + key;
            String title = a.attr("title").trim();
            if (title.isEmpty()) {
                Element t = a.selectFirst(".similarname, .charttitle, .infotitle, .c, .cona");
                title = t != null ? t.text().trim() : a.ownText().trim();
            }
            if (title.isEmpty()) title = a.text().trim();
            Element img = a.selectFirst("img");
            if (title.isEmpty() && img != null) title = img.attr("alt").trim();
            String thumb = img != null ? img.absUrl("src") : null;
            Entry old = found.get(url);
            if (old == null) {
                if (!title.isEmpty() || thumb != null) found.put(url, new Entry(title, url, thumb == null || thumb.isEmpty() ? null : thumb));
            } else {
                if (old.title.length() < title.length()) old.title = title;
                if (old.thumb == null && thumb != null && !thumb.isEmpty()) old.thumb = thumb;
            }
        }
        List<Entry> out = new ArrayList<>();
        for (Entry e : found.values()) if (e.title != null && !e.title.isEmpty()) out.add(e);
        return out;
    }

    // ------------------------------------------------------------------ episodes

    private static final Pattern AGO = Pattern.compile("(\\d+\\s*(sec|min|hour|hr|day|week|month|year)\\w*(\\s*ago)?)|(\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4})|(\\d{1,2}:\\d{2})", Pattern.CASE_INSENSITIVE);

    private static final class Link { String key, text; boolean dub; float num = -1; }

    /** The episode links of one anime page, newest first as the page lists them. */
    private static List<Link> readLinks(String url, boolean forceDub, List<String> shape) throws IOException {
        String html = AnimeNet.get(url, page(BASE + "/"));
        Document doc = Jsoup.parse(html, BASE + "/");
        List<Link> out = new ArrayList<>();
        for (Element a : doc.select(".linetitle2 > a, .linetitle2 a[id]")) {
            String key = a.id().trim();
            if (key.isEmpty()) continue;
            Link l = new Link();
            l.key = key;
            l.text = a.text().trim();
            String low = (l.text + " " + a.parent().text() + " " + a.className()).toLowerCase(Locale.ROOT);
            l.dub = forceDub || low.contains("dub");
            // the number is the first one left once "3 days ago", dates and times are taken out of the text
            String clean = AGO.matcher(l.text).replaceAll(" ");
            Matcher m = NUM.matcher(clean);
            if (m.find()) { try { l.num = Float.parseFloat(m.group(1)); } catch (NumberFormatException ignored) { } }
            out.add(l);
            if (shape != null && shape.size() < 3) shape.add(a.outerHtml().replaceAll("\\s+", " "));
        }
        return out;
    }

    /** True when the numbers read from the links go steadily one way (the page lists newest first, so downwards). */
    private static boolean steady(List<Link> links) {
        float prev = Float.NaN; int dir = 0;
        for (Link l : links) {
            if (l.num < 0) return false;
            if (!Float.isNaN(prev) && l.num != prev) {
                int d = l.num > prev ? 1 : -1;
                if (dir == 0) dir = d; else if (d != dir) return false;
            }
            prev = l.num;
        }
        return true;
    }

    /** The dubbed copy of a title, if the site lists it as its own title: its address, or null. */
    private String dubTwin(Entry series) {
        try {
            if (series.title != null && series.title.toLowerCase(Locale.ROOT).contains("dub")) return null;
            String want = words(series.title);
            String bestUrl = null; double best = 0;
            for (String q : new String[]{series.title + " dub", series.title}) {
                for (Entry e : search(q)) {
                    if (e.title == null || !e.title.toLowerCase(Locale.ROOT).contains("dub") || e.url.equals(series.url)) continue;
                    double sc = overlap(words(e.title), want);
                    if (sc > best) { best = sc; bestUrl = e.url; }
                }
                if (best >= 0.99) break;
            }
            return best >= 0.6 ? bestUrl : null;
        } catch (IOException e) { return null; }
    }

    private static String words(String t) { return t == null ? "" : t.toLowerCase(Locale.ROOT).replaceAll("\\(dub\\)|\\bdub(bed)?\\b", " ").replaceAll("[^a-z0-9]+", " ").trim(); }
    private static double overlap(String a, String b) {
        java.util.Set<String> x = new java.util.HashSet<>(java.util.Arrays.asList(a.split(" "))), y = new java.util.HashSet<>(java.util.Arrays.asList(b.split(" ")));
        java.util.Set<String> both = new java.util.HashSet<>(x); both.retainAll(y);
        java.util.Set<String> all = new java.util.HashSet<>(x); all.addAll(y);
        return all.isEmpty() ? 0 : (double) both.size() / all.size();
    }

    /** Gives each link its episode number: as read when they run steadily, otherwise by position (the oldest is episode 1). */
    private static void number(List<Link> links, String note[]) {
        if (links.isEmpty()) return;
        if (steady(links)) return;
        int n = links.size();
        for (int i = 0; i < n; i++) links.get(i).num = n - i;      // listed newest first
        note[0] = "numbers could not be read from the links; numbered by position";
    }

    @Override public List<Ep> episodes(Entry series) throws IOException {
        List<String> shape = new ArrayList<>();
        List<Link> sub = readLinks(series.url, false, shape);
        if (sub.isEmpty()) throw new IOException("AnimeHeaven showed no episodes for this title");
        String[] note = new String[1];
        // links the site marks as dub inside one page stay in the same list; a separate "(Dub)" title is read as its own list
        boolean own = false;
        for (Link l : sub) if (l.dub) own = true;
        List<Link> main = new ArrayList<>(), mixedDub = new ArrayList<>();
        for (Link l : sub) (l.dub ? mixedDub : main).add(l);
        if (main.isEmpty()) { main = sub; mixedDub.clear(); }
        number(main, note);
        if (!mixedDub.isEmpty()) number(mixedDub, new String[1]);
        List<Link> dubs = new ArrayList<>(mixedDub);
        String twin = own ? null : dubTwin(series);
        if (twin != null) {
            try {
                List<Link> d = readLinks(twin, true, null);
                number(d, new String[1]);
                dubs.addAll(d);
            } catch (IOException ignored) { /* sub only */ }
        }
        // number -> [key:dub, ...]
        Map<Float, List<String>> byNumber = new java.util.TreeMap<>();
        for (Link l : main) { List<String> v = byNumber.get(l.num); if (v == null) { v = new ArrayList<>(); byNumber.put(l.num, v); } v.add(l.key + ":0"); }
        for (Link l : dubs) { List<String> v = byNumber.get(l.num); if (v != null) v.add(l.key + ":1"); }
        List<Ep> out = new ArrayList<>();
        for (Map.Entry<Float, List<String>> e : byNumber.entrySet()) {
            StringBuilder v = new StringBuilder();
            for (String x : e.getValue()) { if (v.length() > 0) v.append(','); v.append(x); }
            float number = e.getKey();
            String label = number == (int) number ? String.valueOf((int) number) : String.valueOf(number);
            out.add(new Ep("Episode " + label, series.url + "#v=" + v, number));
        }
        android.content.Context c = AnimeNet.context();
        if (c != null) try {
            com.fountainhome.streaming.CrashLogger.append(c, "=== ANIMEHEAVEN EPISODE LIST ===\n" + series.title + " (" + series.url + "): " + main.size() + " links, "
                + dubs.size() + " dub links" + (twin != null ? " (dub title " + twin + ")" : "") + ", " + out.size() + " episodes"
                + (note[0] != null ? "; " + note[0] : "") + "\nFirst links:\n" + android.text.TextUtils.join("\n", shape));
        } catch (Throwable ignored) { }
        return out;
    }

    // ------------------------------------------------------------------ servers

    @Override public List<Option> options(Ep ep) throws IOException {
        int at = ep.url.indexOf("#v=");
        if (at < 0) throw new IOException("AnimeHeaven episode address is missing its key");
        String animeUrl = ep.url.substring(0, at);
        String[] versions = ep.url.substring(at + 3).split(",");
        List<Option> found = new ArrayList<>();
        IOException last = null;
        for (String ver : versions) {
            String[] kv = ver.split(":");
            String key = kv[0];
            boolean dub = kv.length > 1 && "1".equals(kv[1]);
            if (key.isEmpty()) continue;
            try {
                // the gate answers to the key cookie only, and only to a client that carries no other cookies
                String html = AnimeNet.get(BASE + "/gate.php", AnimeNet.map("Cookie", "key=" + key, "Referer", animeUrl, "Accept", "text/html,*/*"));
                Document doc = Jsoup.parse(html, BASE + "/");
                List<String> srcs = new ArrayList<>();
                for (Element s : doc.select("#vid source[src], video source[src], source[src]")) {
                    String src = s.absUrl("src");
                    if (src.isEmpty()) src = s.attr("src");
                    src = src.replaceAll("&error\\d*$", "");
                    if (src.isEmpty() || srcs.contains(src)) continue;
                    srcs.add(src);
                }
                // links that do not carry the episode's key are decoys
                List<String> real = new ArrayList<>();
                for (String s : srcs) if (s.contains(key)) real.add(s);
                if (real.isEmpty()) real = srcs;
                int n = 0;
                for (String s : real) { n++; found.add(new Option("Server " + n, dub, s, animeUrl)); }
            } catch (IOException e) { last = e; }
        }
        if (found.isEmpty()) throw last != null ? last : new IOException("AnimeHeaven returned no servers");
        return found;
    }

    @Override public Stream resolve(Option o) throws IOException {
        Map<String, String> h = new java.util.HashMap<>();
        h.put("Referer", BASE + "/");
        h.put("Origin", BASE);
        return new Stream(o.url, h);
    }
}
