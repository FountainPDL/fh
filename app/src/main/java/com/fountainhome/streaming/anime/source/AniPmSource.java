package com.fountainhome.streaming.anime.source;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ani.pm (the app's own source). JSON API: catalog search, series with episodes, then a playback chain
 * (bootstrap, settlar session, embed session) that ends in a signed HLS manifest plus subtitle files.
 */
public class AniPmSource extends AnimeSource {
    private static final String HOST = "ani.pm";
    private static final String BASE = "https://" + HOST;
    private static final String API = BASE + "/api";
    private static final String EMBED = "https://embed.settlar.io";
    private static final String SCHEME = "anipm::";

    @Override public String id() { return "anipm"; }
    @Override public String name() { return "AniPM"; }

    private static Map<String, String> hdr() { return AnimeNet.map("Referer", BASE + "/", "Accept", "application/json"); }

    private static JSONObject json(String url) throws IOException {
        try { return new JSONObject(AnimeNet.get(url, hdr())); }
        catch (JSONException e) { throw new IOException("AniPM sent an unexpected answer"); }
    }

    private static JSONObject step(String name, String url) throws IOException {
        try { return json(url); }
        catch (IOException e) { throw new IOException("AniPM " + name + " failed: " + e.getMessage()); }
    }

    @Override public List<Entry> search(String q) throws IOException {
        JSONArray items = json(API + "/anime/catalog?page=1&limit=30&q=" + AnimeNet.enc(q.trim())).optJSONArray("items");
        if (items == null) items = json(API + "/anime/search?q=" + AnimeNet.enc(q.trim())).optJSONArray("items");
        List<Entry> out = new ArrayList<>();
        if (items == null) return out;
        Map<String, Entry> seen = new LinkedHashMap<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            String handle = handleOf(it);
            String title = it.optString("title").trim();
            if (handle.isEmpty() || title.isEmpty()) continue;
            String poster = it.optString("poster");
            String u = BASE + "/anime/" + handle;
            if (!seen.containsKey(u)) {
                Entry en = new Entry(title, u, poster.isEmpty() || "null".equals(poster) ? null : poster);
                try { long al = Long.parseLong(it.optString("anilistId").trim()); if (al > 0 && al < 800000000L) en.anilistId = (int) al; } catch (Exception ignored) { }
                seen.put(u, en);
            }
        }
        out.addAll(seen.values());
        return out;
    }

    /** Same rule as the site's own extension: AniList entries use ani-<id>, normal ids set-<id>, else the route id. */
    private static String handleOf(JSONObject it) {
        long id = it.optLong("id", 0);
        String src = it.optString("source");
        String route = it.optString("routeId");
        if ("null".equals(route)) route = "";
        long al = 0;
        try { al = Long.parseLong(it.optString("anilistId").trim()); } catch (Exception ignored) { }
        if (al < 1 || al >= 800000000L) al = 0;
        if ("anilist".equals(src) && al > 0) return "ani-" + al;
        if (id >= 1 && id < 800000000L) return "set-" + id;
        if (!route.isEmpty()) return route;
        return al > 0 ? "ani-" + al : "";
    }

    private static String handle(String url) throws IOException {
        if (!AnimeNet.sameSite(url, HOST)) throw new IOException("Invalid AniPM URL");
        String h = url.substring(url.lastIndexOf('/') + 1);
        if (!h.matches("[A-Za-z0-9_.:-]+")) throw new IOException("Invalid AniPM series");
        return h;
    }

    private JSONObject series(String h) throws IOException {
        String clean = h.replaceFirst("^(ani-|set-)", "");
        String tail = clean.contains("-") ? clean.substring(clean.lastIndexOf('-') + 1) : clean;
        List<String> urls = new ArrayList<>();
        if (h.startsWith("ani-")) { urls.add("ani/" + clean); }
        else if (h.startsWith("set-")) { urls.add("series/" + clean); }
        else { urls.add("series/" + clean); urls.add("ani/" + clean); }
        if (tail.matches("\\d+") && !tail.equals(clean)) { urls.add("series/" + tail); urls.add("ani/" + tail); }
        if (clean.matches("\\d+")) { if (!urls.contains("series/" + clean)) urls.add("series/" + clean); if (!urls.contains("ani/" + clean)) urls.add("ani/" + clean); }
        IOException last = null;
        for (String u : urls) {
            try { return json(API + "/anime/" + u.substring(0, u.indexOf('/') + 1) + AnimeNet.enc(u.substring(u.indexOf('/') + 1)) + "?routes=e4"); }
            catch (IOException e) { last = e; }
        }
        throw last != null ? last : new IOException("AniPM series not found");
    }

    @Override public List<Ep> episodes(Entry s) throws IOException {
        JSONObject d = series(handle(s.url));
        JSONArray eps = d.optJSONArray("episodes");
        if (eps == null || eps.length() == 0) throw new IOException("AniPM returned no episodes");
        String source = d.optString("source");
        if (source.isEmpty() || "null".equals(source)) source = "settlar";
        String sid = d.optString("id");
        if (sid.isEmpty() || "null".equals(sid)) sid = d.optString("routeId");
        if (sid.isEmpty() || "null".equals(sid)) sid = handle(s.url);
        List<Ep> out = new ArrayList<>();
        for (int i = 0; i < eps.length(); i++) {
            JSONObject e = eps.optJSONObject(i);
            if (e == null) continue;
            double num = e.optDouble("number", -1);
            if (num < 0) continue;
            String numS = num == Math.floor(num) ? String.valueOf((long) num) : String.valueOf(num);
            String title = e.optString("title").trim();
            if ("null".equals(title)) title = "";
            StringBuilder flags = new StringBuilder();
            if (e.optBoolean("sub", true)) flags.append('s');
            if (e.optBoolean("dub", false)) flags.append('d');
            if (e.optBoolean("subhard", false)) flags.append('h');
            if (e.optBoolean("dubhard", false)) flags.append('H');
            // internal episode URL: provider / series id / number / language flags
            String url = SCHEME + AnimeNet.enc(source) + "/" + AnimeNet.enc(sid) + "/" + numS + "/" + flags;
            out.add(new Ep("Episode " + numS + (title.isEmpty() ? "" : " - " + title), url, (float) num));
        }
        if (out.isEmpty()) throw new IOException("AniPM returned no episodes");
        Collections.sort(out, (a, b) -> Float.compare(a.number, b.number));
        return out;
    }

    @Override public List<Option> options(Ep ep) throws IOException {
        if (!ep.url.startsWith(SCHEME)) throw new IOException("Invalid AniPM episode");
        String flags = ep.url.substring(ep.url.lastIndexOf('/') + 1);
        // the playback bootstrap knows which languages really exist; it overrides the series list's flags
        try {
            String[] p = ep.url.substring(SCHEME.length(), ep.url.lastIndexOf('/')).split("/");
            JSONObject boot = json(API + "/anime/playback-bootstrap/" + AnimeNet.enc(dec(p[0])) + "/" + AnimeNet.enc(dec(p[1])) + "?ep=" + p[2] + "&lang=sub");
            JSONObject pk = boot.optJSONObject("anipmPackages");
            JSONObject eps = pk == null ? null : pk.optJSONObject("episodes");
            JSONObject e = eps == null ? null : eps.optJSONObject(p[2]);
            if (e != null) {
                StringBuilder f = new StringBuilder();
                if (e.optBoolean("sub", flags.indexOf('s') >= 0)) f.append('s');
                if (e.optBoolean("dub", flags.indexOf('d') >= 0)) f.append('d');
                if (e.optBoolean("subhard", flags.indexOf('h') >= 0)) f.append('h');
                if (e.optBoolean("dubhard", flags.indexOf('H') >= 0)) f.append('H');
                flags = f.toString();
            }
        } catch (Throwable ignored) { }
        List<Option> o = new ArrayList<>();
        if (flags.indexOf('s') >= 0) o.add(new Option("SUB", false, ep.url + "#sub", BASE + "/"));
        if (flags.indexOf('d') >= 0) o.add(new Option("DUB", true, ep.url + "#dub", BASE + "/"));
        if (flags.indexOf('h') >= 0) o.add(new Option("SUB (hardsub)", false, ep.url + "#subhard", BASE + "/"));
        if (flags.indexOf('H') >= 0) o.add(new Option("DUB (hardsub)", true, ep.url + "#dubhard", BASE + "/"));
        if (o.isEmpty()) o.add(new Option("SUB", false, ep.url + "#sub", BASE + "/"));
        return o;
    }

    @Override public Stream resolve(Option o) throws IOException {
        int hash = o.url.lastIndexOf('#');
        if (!o.url.startsWith(SCHEME) || hash < 0) throw new IOException("Invalid AniPM option");
        String channel = o.url.substring(hash + 1);
        String[] p = o.url.substring(SCHEME.length(), hash).split("/");
        if (p.length < 3) throw new IOException("Invalid AniPM option");
        String provider = dec(p[0]), sid = dec(p[1]), ep = p[2];
        String lang = channel.startsWith("dub") ? "dub" : "sub";

        JSONObject boot = step("playback", API + "/anime/playback-bootstrap/" + AnimeNet.enc(provider) + "/" + AnimeNet.enc(sid)
            + "?ep=" + ep + "&lang=" + lang);
        String selection = boot.optString("settlarSelection");
        if (selection.isEmpty() || "null".equals(selection)) throw new IOException("AniPM has no stream for this episode");

        JSONObject sess = step("session", API + "/anime/settlar/session?selection=" + AnimeNet.enc(selection)
            + "&provider=anipm&ep=" + ep + "&channel=" + channel + "&telemetry=0");
        String embedUrl = sess.optString("embedUrl");
        String token = queryParam(embedUrl, "t");
        if (token.isEmpty()) throw new IOException("AniPM did not give a playback token");

        JSONObject emb;
        try {
            emb = new JSONObject(AnimeNet.get(EMBED + "/api/embed/session?t=" + AnimeNet.enc(token),
                AnimeNet.map("Referer", BASE + "/", "Accept", "application/json")));
        } catch (JSONException e) { throw new IOException("AniPM sent an unexpected answer"); }
        String src = emb.optString("source");
        if (!src.startsWith("http")) throw new IOException("AniPM returned no stream");

        // the site rejects the player's own requests, so everything goes through the app's loopback helper
        AniPmProxy px = AniPmProxy.get();
        Stream st = new Stream(px.manifestUrl(src), new java.util.HashMap<String, String>());
        JSONArray subs = emb.optJSONArray("subtitles");
        if (subs != null) for (int i = 0; i < subs.length(); i++) {
            JSONObject s = subs.optJSONObject(i);
            if (s == null) continue;
            String u = s.optString("url");
            if (!u.startsWith("http")) continue;
            String label = s.optString("label");
            if (label.isEmpty()) label = s.optString("srclang");
            st.subs.add(new com.fountainhome.streaming.download.SubtitleFetcher.Track(px.subtitleUrl(u), label));
        }
        return st;
    }

    private static String dec(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String queryParam(String url, String key) {
        int q = url.indexOf('?');
        if (q < 0) return "";
        for (String kv : url.substring(q + 1).split("&")) {
            int eq = kv.indexOf('=');
            if (eq > 0 && kv.substring(0, eq).equals(key)) return dec(kv.substring(eq + 1));
        }
        return "";
    }
}
