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

    @Override public List<Ep> episodes(Entry series) throws IOException {
        String html = AnimeNet.get(series.url, page(BASE + "/"));
        Document doc = Jsoup.parse(html, BASE + "/");
        // number -> [key:dub, key:dub...]
        Map<Float, List<String>> byNumber = new LinkedHashMap<>();
        List<Element> links = doc.select(".linetitle2 > a, .linetitle2 a[id]");
        int index = 0;
        for (Element a : links) {
            String key = a.id().trim();
            if (key.isEmpty()) continue;
            index++;
            String text = a.text();
            float num = -1;
            Matcher m = NUM.matcher(text);
            String last = null;
            while (m.find()) last = m.group(1);
            if (last != null) try { num = Float.parseFloat(last); } catch (NumberFormatException ignored) { }
            if (num < 0) num = -index;                         // numbered by position below
            String low = (text + " " + a.parent().text() + " " + a.className()).toLowerCase(Locale.ROOT);
            boolean dub = low.contains("dub");
            List<String> l = byNumber.get(num);
            if (l == null) { l = new ArrayList<>(); byNumber.put(num, l); }
            l.add(key + ":" + (dub ? "1" : "0"));
        }
        if (byNumber.isEmpty()) throw new IOException("AnimeHeaven showed no episodes for this title");
        // the page lists the newest first; links without a readable number are numbered from the oldest
        List<Float> nums = new ArrayList<>(byNumber.keySet());
        List<Ep> out = new ArrayList<>();
        int unnamed = 0, total = nums.size();
        for (Float n : nums) {
            float number = n;
            if (n < 0) { unnamed++; number = total - (nums.indexOf(n)); }
            StringBuilder v = new StringBuilder();
            for (String s : byNumber.get(n)) { if (v.length() > 0) v.append(','); v.append(s); }
            String label = number == (int) number ? String.valueOf((int) number) : String.valueOf(number);
            out.add(new Ep("Episode " + label, series.url + "#v=" + v, number));
        }
        java.util.Collections.sort(out, (a, b) -> Float.compare(a.number, b.number));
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
