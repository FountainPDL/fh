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
    private static final String[] MIRRORS = {"https://animepahe.pw", "https://animepahe.si", "https://animepahe.ru", "https://animepahe.com", "https://animepahe.org"};
    private static final Pattern SESSION = Pattern.compile("/(?:anime|play)/([0-9a-fA-F-]{8,})");
    private static volatile String base;       // the mirror that last worked

    @Override public String id() { return "animepahe"; }
    @Override public String name() { return "AnimePahe"; }

    private static List<String> bases(String preferred) {
        List<String> l = new ArrayList<>();
        if (preferred != null) l.add(preferred);
        if (base != null && !l.contains(base)) l.add(base);
        for (String m : MIRRORS) if (!l.contains(m)) l.add(m);
        return l;
    }

    private static final class Page { final String body, base; Page(String b, String base) { this.body = b; this.base = base; } }

    /** Gets a path from the first mirror that answers. A cancelled or failed check stops everything. */
    private static Page fetchPath(String path, String referer, String preferred) throws IOException {
        IOException last = null;
        for (String b : bases(preferred)) {
            try {
                String body = AnimeNet.get(b + path, AnimeNet.map("Referer", referer != null ? referer : b + "/", "Accept", "application/json, text/html, */*"));
                base = b;
                return new Page(body, b);
            } catch (IOException e) {
                last = e;
                if (String.valueOf(e.getMessage()).toLowerCase().contains("verif")) throw e;
            }
        }
        throw last != null ? last : new IOException("AnimePahe is not reachable");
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

    private static final class Raw { float number; String title, session; }

    /** Every episode of one AnimePahe title (its pages of the release list). */
    private List<Raw> loadEpisodes(String animeId, String referer, String pref, String[] baseOut) throws IOException {
        List<Raw> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String b = pref;
        int page = 1, last = 1;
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
        baseOut[0] = b;
        return out;
    }

    private static String plain(String t) { return t.toLowerCase().replaceAll("\\(dub\\)|\\bdub\\b", " ").replaceAll("[^a-z0-9]+", " ").trim(); }

    /** The dubbed copy is its own title on the site: find it so this title can offer both languages. Null when there is none. */
    private String dubTwin(Entry series) {
        try {
            if (series.title.toLowerCase().matches(".*(\\(dub\\)|\\bdub\\b).*")) return null;
            Page p = fetchPath("/api?m=search&q=" + AnimeNet.enc(series.title.trim()), null, AnimeNet.origin(series.url));
            JSONArray data = new JSONObject(p.body).optJSONArray("data");
            if (data == null) return null;
            String want = plain(series.title);
            for (int i = 0; i < data.length(); i++) {
                JSONObject o = data.optJSONObject(i);
                if (o == null) continue;
                String t = o.optString("title"), session = o.optString("session");
                if (!session.isEmpty() && t.toLowerCase().matches(".*(\\(dub\\)|\\bdub\\b).*") && plain(t).equals(want)) return session;
            }
        } catch (Exception e) { /* no dub twin */ }
        return null;
    }

    @Override public List<Ep> episodes(Entry series) throws IOException {
        Matcher m = SESSION.matcher(series.url);
        if (!m.find()) throw new IOException("Bad AnimePahe URL");
        String animeId = m.group(1);
        String[] bo = new String[1];
        List<Raw> main = loadEpisodes(animeId, series.url, AnimeNet.origin(series.url), bo);
        String b = bo[0];
        // dubbed copy: its sessions by episode number, carried in the address after a # so options() can ask both pages
        java.util.Map<Integer, String> dub = new java.util.HashMap<>();
        String twin = dubTwin(series);
        if (twin != null) {
            try { for (Raw r : loadEpisodes(twin, b + "/anime/" + twin, b, new String[1])) dub.put(Math.round(r.number * 100), twin + "/" + r.session); }
            catch (IOException e) { /* sub only */ }
        }
        List<Ep> out = new ArrayList<>();
        for (Raw r : main) {
            String num = r.number % 1f == 0f ? String.valueOf((int) r.number) : String.valueOf(r.number);
            String d = dub.get(Math.round(r.number * 100));
            out.add(new Ep(r.title.isEmpty() ? "Episode " + num : r.title, b + "/play/" + animeId + "/" + r.session + (d != null ? "#dub=" + d : ""), r.number));
        }
        if (out.isEmpty()) throw new IOException("AnimePahe returned no episodes");
        Collections.sort(out, new Comparator<Ep>() { @Override public int compare(Ep a, Ep c) { return Float.compare(a.number, c.number); } });
        return out;
    }

    private void players(String url, String referer, boolean forceDub, List<Option> found, List<Integer> heights) throws IOException {
        String path = url.substring(AnimeNet.origin(url).length());
        Page p = fetchPath(path, referer, AnimeNet.origin(url));
        Document doc = Jsoup.parse(p.body, p.base + "/");
        int before = found.size();
        for (Element e : doc.select("#resolutionMenu button, #resolutionMenu [data-src]")) {
            String src = e.attr("data-src").trim();
            if (src.isEmpty()) continue;
            String u = e.absUrl("data-src");
            if (u.isEmpty()) u = src;
            String res = e.attr("data-resolution").trim();
            String audio = e.attr("data-audio").trim().toLowerCase();
            String fan = e.attr("data-fansub").trim();
            boolean dub = forceDub || audio.equals("eng") || audio.equals("en") || e.text().toLowerCase().contains("dub");
            String label = "Kwik" + (res.isEmpty() ? "" : " " + res + "p") + (fan.isEmpty() ? "" : " \u00B7 " + fan);
            if (res.isEmpty()) { // the button may carry the height only in its text ("SubsPlease · 720p")
                Matcher rm = Pattern.compile("(\\d{3,4})p").matcher(e.text());
                if (rm.find()) { res = rm.group(1); label = "Kwik " + res + "p" + (fan.isEmpty() ? "" : " \u00B7 " + fan); }
            }
            int h; try { h = Integer.parseInt(res); } catch (NumberFormatException x) { h = 0; }
            found.add(new Option(label, dub, u, referer));
            heights.add(h);
        }
        if (found.size() == before) {
            Matcher m = Pattern.compile("https?://kwik\\.[a-z]+/e/[A-Za-z0-9]+").matcher(p.body.replace("\\/", "/"));
            Set<String> seen = new HashSet<>();
            while (m.find()) if (seen.add(m.group())) { found.add(new Option("Kwik", forceDub, m.group(), referer)); heights.add(0); }
        }
    }

    @Override public List<Option> options(Ep ep) throws IOException {
        String url = ep.url, dubPart = null;
        int hash = url.indexOf("#dub=");
        if (hash >= 0) { dubPart = url.substring(hash + 5); url = url.substring(0, hash); }
        List<Option> found = new ArrayList<>();
        List<Integer> heights = new ArrayList<>();
        players(url, url, false, found, heights);
        if (dubPart != null) {
            try { players(AnimeNet.origin(url) + "/play/" + dubPart, url, true, found, heights); }
            catch (IOException e) { if (String.valueOf(e.getMessage()).toLowerCase().contains("verif")) throw e; /* the dub page is optional */ }
        }
        if (found.isEmpty()) throw new IOException("AnimePahe returned no servers");
        // highest resolution first within each language
        List<Option> out = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < found.size(); i++) if (found.get(i).dub == (pass == 1)) idx.add(i);
            final List<Integer> hs = heights;
            Collections.sort(idx, new Comparator<Integer>() { @Override public int compare(Integer a, Integer b) { return hs.get(b) - hs.get(a); } });
            for (int i : idx) out.add(found.get(i));
        }
        return out;
    }

    /** The player page hides the real playlist in a packed script. The playlist is then served through the local helper with the headers kwik wants. */
    @Override public Stream resolve(Option o) throws IOException {
        String html = AnimeNet.get(o.url, AnimeNet.map("Referer", o.referer));
        List<String> texts = new ArrayList<>();
        texts.add(html);
        texts.addAll(AnimeNet.unpackAll(html));
        String found = null;
        for (String t : texts) { found = AnimeNet.findStreamUrl(t); if (found != null) break; }
        if (found == null) return AnimeNet.toStream(o.url, o.referer);
        String org = AnimeNet.origin(o.url);
        if (found.toLowerCase().split("[?#]")[0].endsWith(".m3u8")) return new Stream(AniPmProxy.get().manifestUrl(found, org + "/", org), new java.util.HashMap<String, String>());
        return new Stream(found, AnimeNet.map("Referer", org + "/", "Origin", org));
    }
}
