package com.fountainhome.streaming.anime.source;

import com.fountainhome.streaming.anime.gate.SiteGate;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.fountainhome.streaming.download.StreamResolver;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** HTTP and stream-finding helpers shared by every anime site (blocking: call from a worker thread). */
public final class AnimeNet {
    private AnimeNet() {}

    public static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .dns(com.fountainhome.streaming.SafeDns.INSTANCE)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true).followSslRedirects(true).build();

    private static Context app;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void init(Context c) { app = c.getApplicationContext(); }
    public static Context context() { return app; }

    public static String get(String url, Map<String, String> headers) throws IOException { return run(url, headers, null); }

    public static String post(String url, Map<String, String> form, Map<String, String> headers) throws IOException {
        okhttp3.FormBody.Builder fb = new okhttp3.FormBody.Builder();
        if (form != null) for (Map.Entry<String, String> e : form.entrySet()) fb.add(e.getKey(), e.getValue());
        return run(url, headers, fb.build());
    }

    /**
     * One request. A site that is known to be protected is asked through the gate (a real page of that site makes the request);
     * any other site is asked directly, and a "prove you are human" answer moves that site to the gate for good.
     */
    private static String run(String url, Map<String, String> headers, okhttp3.RequestBody form) throws IOException {
        boolean gateOn = SiteGate.enabled(app);
        if (gateOn && SiteGate.isGated(app, url)) return viaGate(url, headers, form);
        int waits = 0;
        while (true) {
            pace(url);
            Request.Builder rb = new Request.Builder().url(url).header("User-Agent", SiteGate.userAgentFor(app, url, UA));
            String ck = SiteGate.cookiesFor(app, url);
            if (ck != null) rb.header("Cookie", ck);
            if (form != null) rb.post(form);
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) rb.header(e.getKey(), e.getValue());
            try (Response r = HTTP.newCall(rb.build()).execute()) {
                String body = r.body() != null ? r.body().string() : "";
                if (r.isSuccessful()) {
                    if (gateOn && SiteGate.looksLikeCheck(body)) { SiteGate.log(app, "check-looking page (200) from " + url); SiteGate.markGated(app, url); return viaGate(url, headers, form); }
                    return body;
                }
                if (r.code() == 429 && waits < 3) {          // too many requests: wait a little and ask again (this is not a check)
                    waits++;
                    long ms = 1500L * waits;
                    try { ms = Math.max(ms, Math.min(10_000L, Long.parseLong(String.valueOf(r.header("Retry-After")).trim()) * 1000L)); } catch (NumberFormatException ignored) { }
                    try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
                    continue;
                }
                if (gateOn && SiteGate.isBlocked(r.code(), r.header("cf-mitigated"), body)) {
                    SiteGate.log(app, "blocked " + r.code() + " from " + url);
                    SiteGate.markGated(app, url);
                    return viaGate(url, headers, form);
                }
                throw new IOException("HTTP " + r.code() + " for " + url);
            }
        }
    }

    private static String viaGate(String url, Map<String, String> headers, okhttp3.RequestBody form) throws IOException {
        String body = null;
        if (form instanceof okhttp3.FormBody) {
            okhttp3.FormBody f = (okhttp3.FormBody) form;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < f.size(); i++) {
                if (i > 0) sb.append('&');
                sb.append(f.encodedName(i)).append('=').append(f.encodedValue(i));
            }
            body = sb.toString();
        }
        return SiteGate.fetch(app, form == null ? "GET" : "POST", url, headers, body);
    }

    private static final Map<String, Long> NEXT_AT = new java.util.HashMap<>();

    /** At most one request every 350 ms to the same site, so a busy list does not get "too many requests". */
    private static void pace(String url) throws IOException {
        String h;
        try { h = new URI(url).getHost(); } catch (Exception e) { return; }
        if (h == null) return;
        long wait;
        synchronized (NEXT_AT) {
            long now = System.currentTimeMillis();
            Long n = NEXT_AT.get(h);
            long at = n == null ? now : Math.max(now, n);
            NEXT_AT.put(h, at + 350L);
            wait = at - now;
        }
        if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
    }

    /** host + https check used by the stricter scrapers. */
    public static boolean sameSite(String url, String host) {
        try { URI u = new URI(url); return "https".equals(u.getScheme()) && host.equals(u.getHost()) && u.getUserInfo() == null; }
        catch (Exception e) { return false; }
    }

    public interface Check<T> { boolean keep(T t) throws IOException; }

    /** Keeps the items a check approves, running up to 4 checks at a time. Keeps the original order. */
    public static <T> List<T> filterParallel(List<T> items, final Check<T> check) throws IOException {
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<Boolean>> fs = new ArrayList<>();
            for (final T t : items) fs.add(ex.submit(() -> check.keep(t)));
            List<T> out = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                try { if (Boolean.TRUE.equals(fs.get(i).get())) out.add(items.get(i)); }
                catch (java.util.concurrent.ExecutionException e) { /* an unreachable page is dropped, never shown unchecked */ }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
            }
            return out;
        } finally { ex.shutdownNow(); }
    }

    public static float number(Pattern p, String text) {
        Matcher m = p.matcher(text == null ? "" : text);
        if (m.find()) { try { return Float.parseFloat(m.group(1)); } catch (Exception ignored) { } }
        return -1f;
    }

    public static Map<String, String> map(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    public static String enc(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    public static String origin(String url) {
        try { URI u = new URI(url); return u.getScheme() + "://" + u.getAuthority(); } catch (Exception e) { return url; }
    }

    public static boolean isDirect(String url) {
        String p = url.split("[?#]")[0].toLowerCase();
        return p.endsWith(".m3u8") || p.endsWith(".mp4");
    }

    // ------------------------------------------------------------------ packed JS (p.a.c.k.e.r)

    private static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final Pattern PACKED = Pattern.compile(
        "\\}\\('((?:[^'\\\\]|\\\\.)*)',\\s*(\\d+),\\s*(\\d+),\\s*'((?:[^'\\\\]|\\\\.)*)'\\.split\\('\\|'\\)");
    private static final Pattern TOKEN = Pattern.compile("\\b\\w+\\b");

    private static int decode(String v, int radix) {
        int n = 0;
        for (char ch : v.toCharArray()) {
            int d = ALPHABET.indexOf(ch);
            if (d < 0 || d >= radix) return -1;
            n = n * radix + d;
        }
        return n;
    }

    /** Many embed players hide their stream URL inside one of these packed scripts. */
    public static List<String> unpackAll(String js) {
        List<String> out = new ArrayList<>();
        Matcher m = PACKED.matcher(js);
        while (m.find()) {
            String payload = m.group(1).replace("\\'", "'").replace("\\\\", "\\");
            int radix;
            try { radix = Integer.parseInt(m.group(2)); } catch (Exception e) { continue; }
            if (radix < 2 || radix > 62) continue;
            String[] words = m.group(4).split("\\|", -1);
            Matcher t = TOKEN.matcher(payload);
            StringBuffer sb = new StringBuffer();
            while (t.find()) {
                int idx = decode(t.group(), radix);
                String w = idx >= 0 && idx < words.length && !words[idx].isEmpty() ? words[idx] : t.group();
                t.appendReplacement(sb, Matcher.quoteReplacement(w));
            }
            t.appendTail(sb);
            out.add(sb.toString());
        }
        return out;
    }

    private static final Pattern STREAM = Pattern.compile(
        "https?://[^\\s\"'<>\\\\)]+?\\.(?:m3u8|mp4)(?:\\?[^\\s\"'<>\\\\)]*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMBED = Pattern.compile(
        "https?://[^\\s\"'<>\\\\]+/(?:v|e|embed|player)/[A-Za-z0-9_\\-]{6,}[^\\s\"'<>\\\\]*", Pattern.CASE_INSENSITIVE);

    public static String findStreamUrl(String text) {
        String cleaned = text.replace("\\/", "/").replace("&amp;", "&");
        Matcher m = STREAM.matcher(cleaned);
        String first = null;
        while (m.find()) {
            if (m.group().toLowerCase().contains(".m3u8")) return m.group();
            if (first == null) first = m.group();
        }
        return first;
    }

    private static final Pattern SUB_OBJ = Pattern.compile("\\{[^{}]*\\}");
    private static final Pattern SUB_URL = Pattern.compile("\"(?:file|src|url)\"\\s*:\\s*\"([^\"]+?\\.(?:vtt|srt|ass)(?:\\?[^\"]*)?)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUB_LABEL = Pattern.compile("\"(?:label|lang|language|name)\"\\s*:\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);

    /** Subtitle tracks listed in a player's JSON (jwplayer / plyr style "tracks": [{file, label}]). */
    public static List<com.fountainhome.streaming.download.SubtitleFetcher.Track> findSubtitles(String text, String base) {
        List<com.fountainhome.streaming.download.SubtitleFetcher.Track> out = new ArrayList<>();
        String t = text.replace("\\/", "/").replace("&amp;", "&");
        Matcher o = SUB_OBJ.matcher(t);
        while (o.find() && out.size() < 12) {
            Matcher u = SUB_URL.matcher(o.group());
            if (!u.find()) continue;
            String url = u.group(1);
            try { url = new URI(base).resolve(url).toString(); } catch (Exception ignored) { }
            Matcher l = SUB_LABEL.matcher(o.group());
            out.add(new com.fountainhome.streaming.download.SubtitleFetcher.Track(url, l.find() ? l.group(1) : ""));
        }
        return out;
    }

    /** Opens an embed page and looks for a direct stream: HTML, unpacked scripts, then nested iframes (2 levels). */
    public static AnimeSource.Stream resolveEmbed(String pageUrl, String referer, int depth) throws IOException {
        String html = get(pageUrl, map("Referer", referer));
        List<String> texts = new ArrayList<>();
        texts.add(html);
        texts.addAll(unpackAll(html));
        for (String t : texts) {
            String s = findStreamUrl(t);
            if (s == null) continue;
            String o = origin(pageUrl);
            AnimeSource.Stream st = new AnimeSource.Stream(s, map("Referer", o + "/", "Origin", o));
            for (String tx : texts) st.subs.addAll(findSubtitles(tx, pageUrl));
            return st;
        }
        if (depth < 2) {
            org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse(html, pageUrl);
            java.util.LinkedHashSet<String> next = new java.util.LinkedHashSet<>();
            for (org.jsoup.nodes.Element e : doc.select("iframe[src], iframe[data-src]")) {
                String u = e.absUrl("src");
                next.add(u.isEmpty() ? e.absUrl("data-src") : u);
            }
            for (org.jsoup.nodes.Element e : doc.select("[data-embed], [data-video], [data-url], [data-link]")) {
                for (String a : new String[]{"data-embed", "data-video", "data-url", "data-link"}) {
                    String u = e.absUrl(a);
                    if (u.startsWith("http")) next.add(u);
                }
            }
            Matcher m = EMBED.matcher(html.replace("\\/", "/"));
            while (m.find()) next.add(m.group());
            for (String c : next) {
                if (!c.startsWith("http") || c.equals(pageUrl)) continue;
                try { return resolveEmbed(c, pageUrl, depth + 1); } catch (IOException ignored) { }
            }
        }
        throw new IOException("No playable stream found on " + origin(pageUrl));
    }

    /** Last resort: load the page in a hidden WebView and watch its requests (players that build the URL with JS). */
    public static AnimeSource.Stream webResolve(String pageUrl) throws IOException { return webResolve(pageUrl, null); }

    public static AnimeSource.Stream webResolve(String pageUrl, String referer) throws IOException {
        if (app == null) throw new IOException("Not ready");
        final StreamResolver.Found[] holder = new StreamResolver.Found[1];
        final CountDownLatch latch = new CountDownLatch(1);
        final StreamResolver r = new StreamResolver();
        MAIN.post(() -> {
            try {
                r.resolve(app, pageUrl, referer, 25000, found -> { holder[0] = found; latch.countDown(); });
            } catch (Throwable t) { latch.countDown(); }
        });
        try { latch.await(40, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        MAIN.post(r::cancel);
        if (holder[0] == null || holder[0].url == null) throw new IOException("The player did not reveal a stream");
        AnimeSource.Stream st = new AnimeSource.Stream(holder[0].url, new HashMap<>(holder[0].headers));
        st.subs.addAll(holder[0].subs);
        return st;
    }

    private static final Pattern DATA_ID = Pattern.compile("data-id\\s*=\\s*[\"']([A-Za-z0-9_-]+)[\"']");

    /** MegaPlay / VidWish style players: the page only holds an id, the playlist comes from a small JSON call. */
    public static AnimeSource.Stream megaplay(String pageUrl, String referer) throws IOException {
        String html = get(pageUrl, map("Referer", referer));
        Matcher m = DATA_ID.matcher(html);
        if (!m.find()) throw new IOException("Player page has no id");
        String o = origin(pageUrl);
        String json = get(o + "/stream/getSources?id=" + m.group(1),
            map("Referer", pageUrl, "X-Requested-With", "XMLHttpRequest", "Accept", "application/json, text/plain, */*"));
        String url = findStreamUrl(json);
        if (url == null) throw new IOException("Player gave no playlist");
        AnimeSource.Stream st = new AnimeSource.Stream(url, map("Referer", o + "/", "Origin", o));
        st.subs.addAll(findSubtitles(json, pageUrl));
        return st;
    }

    private static boolean isMegaplay(String url) {
        String h = origin(url).toLowerCase();
        return h.contains("megaplay") || h.contains("vidwish");
    }

    /** Asks a list of likely JSON endpoints in turn and returns the first one that contains a stream address. Null when none does. */
    public static AnimeSource.Stream probe(List<String> urls, Map<String, String> headers, String base) {
        for (String u : urls) {
            try {
                String body = get(u, headers);
                String s = findStreamUrl(body);
                if (s == null) continue;
                String o = origin(base);
                AnimeSource.Stream st = new AnimeSource.Stream(s, map("Referer", o + "/", "Origin", o));
                st.subs.addAll(findSubtitles(body, base));
                return st;
            } catch (IOException ignored) { }
        }
        return null;
    }

    /** Embed page or direct file to a playable stream: direct, known players, HTML scraping, then the hidden WebView. */
    public static AnimeSource.Stream toStream(String url, String referer) throws IOException {
        if (isDirect(url)) return new AnimeSource.Stream(url, map("Referer", referer, "Origin", origin(referer)));
        if (isMegaplay(url)) { try { return megaplay(url, referer); } catch (IOException ignored) { /* fall through to scraping */ } }
        try { return resolveEmbed(url, referer, 0); }
        catch (IOException first) {
            try { return webResolve(url, referer); }
            catch (IOException second) { throw new IOException(first.getMessage() + " (the player window found nothing either)"); }
        }
    }
}
