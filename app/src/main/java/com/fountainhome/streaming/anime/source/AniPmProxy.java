package com.fountainhome.streaming.anime.source;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Loopback helper for ani.pm streams. The player asks 127.0.0.1, this fetches the real address with the headers the site
 * wants (Referer ani.pm, Origin embed.settlar.io), rewrites playlists so every segment and key goes back through here,
 * and turns subtitle playlists into one plain WebVTT file.
 */
public final class AniPmProxy {
    private static AniPmProxy instance;
    public static synchronized AniPmProxy get() throws IOException {
        if (instance == null) instance = new AniPmProxy();
        return instance;
    }

    private static final Pattern URI_ATTR = Pattern.compile("URI=\"(.*?)\"");
    private final ServerSocket server;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final OkHttpClient http = new OkHttpClient.Builder()
            .dns(com.fountainhome.streaming.SafeDns.INSTANCE)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true).followSslRedirects(true).build();

    // ------------------------------------------------------------------ cache of what was already fetched (video pieces and keys)
    private static final long CACHE_LIMIT = 400L * 1024 * 1024;

    private static java.io.File cacheDir() {
        android.content.Context c = AnimeNet.context();
        if (c == null) return null;
        java.io.File d = new java.io.File(c.getCacheDir(), "stream_cache");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private static String cacheName(String url) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return Integer.toHexString(url.hashCode()); }
    }

    /** Throws away everything kept for streaming. Called when the player closes and when the app starts. */
    public static void clearCache() {
        java.io.File d = cacheDir();
        java.io.File[] fs = d == null ? null : d.listFiles();
        if (fs != null) for (java.io.File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    private static void trimCache(java.io.File d) {
        java.io.File[] fs = d.listFiles();
        if (fs == null) return;
        long total = 0;
        for (java.io.File f : fs) total += f.length();
        if (total <= CACHE_LIMIT) return;
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (java.io.File f : fs) { if (total <= CACHE_LIMIT * 3 / 4) break; total -= f.length(); //noinspection ResultOfMethodCallIgnored
            f.delete(); }
    }

    /** Serves a piece from the cache (whole or the asked range). False when it is not there. */
    private boolean serveCached(OutputStream out, java.io.File f, String range) throws IOException {
        if (!f.isFile() || f.length() == 0) return false;
        long len = f.length(), from = 0, to = len - 1;
        boolean partial = false;
        if (range != null) {
            Matcher m = Pattern.compile("bytes=(\\d*)-(\\d*)").matcher(range);
            if (m.find()) {
                try {
                    if (!m.group(1).isEmpty()) from = Long.parseLong(m.group(1));
                    if (!m.group(2).isEmpty()) to = Math.min(len - 1, Long.parseLong(m.group(2)));
                    if (m.group(1).isEmpty() && !m.group(2).isEmpty()) { from = Math.max(0, len - Long.parseLong(m.group(2))); to = len - 1; }
                    partial = true;
                } catch (NumberFormatException e) { return false; }
            }
            if (from > to || from >= len) return false;
        }
        //noinspection ResultOfMethodCallIgnored
        f.setLastModified(System.currentTimeMillis());
        StringBuilder head = new StringBuilder("HTTP/1.1 ").append(partial ? "206 Partial Content" : "200 OK")
            .append("\r\nContent-Type: application/octet-stream\r\nContent-Length: ").append(to - from + 1);
        if (partial) head.append("\r\nContent-Range: bytes ").append(from).append('-').append(to).append('/').append(len);
        head.append("\r\nConnection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            raf.seek(from);
            byte[] buf = new byte[16384];
            long left = to - from + 1;
            while (left > 0) {
                int n = raf.read(buf, 0, (int) Math.min(buf.length, left));
                if (n <= 0) break;
                out.write(buf, 0, n);
                left -= n;
            }
        }
        out.flush();
        return true;
    }

    private AniPmProxy() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try { final Socket s = server.accept(); pool.execute(() -> handle(s)); }
                catch (IOException e) { break; }
            }
        }, "fh-anipm-proxy");
        t.setDaemon(true);
        t.start();
    }

    public String proxyUrl(String url) { return proxyUrl(url, null, null); }
    /** Ends in .m3u8 so the player knows it is an HLS playlist (it decides by the address). */
    public String manifestUrl(String url) { return manifestUrl(url, null, null); }
    public String subtitleUrl(String url) { return "http://127.0.0.1:" + server.getLocalPort() + "/subtitle.vtt?url=" + enc(url); }

    /** Other sites can use the same helper with their own Referer and Origin (the address must stay last in the query). */
    public String proxyUrl(String url, String referer, String origin) { return "http://127.0.0.1:" + server.getLocalPort() + "/proxy" + hdr(referer, origin) + "url=" + enc(url); }
    public String manifestUrl(String url, String referer, String origin) { return "http://127.0.0.1:" + server.getLocalPort() + "/proxy.m3u8" + hdr(referer, origin) + "url=" + enc(url); }
    /** Same, but every segment is marked as its own timeline piece (for streams whose segment clocks do not follow the playlist). */
    public String manifestUrl(String url, String referer, String origin, boolean eachSegmentOwnClock) {
        return "http://127.0.0.1:" + server.getLocalPort() + "/proxy.m3u8" + hdr(referer, origin) + (eachSegmentOwnClock ? "d=1&" : "") + "url=" + enc(url);
    }
    private static String hdr(String r, String o) { return "?" + (r != null ? "r=" + enc(r) + "&" : "") + (o != null ? "o=" + enc(o) + "&" : ""); }
    private static String param(String path, String key) {
        Matcher m = Pattern.compile("[?&]" + key + "=([^&]*)").matcher(path.contains("url=") ? path.substring(0, path.indexOf("url=")) : path);
        return m.find() ? dec(m.group(1)) : null;
    }

    private static String enc(String s) { try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; } }
    private static String dec(String s) { try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; } }

    private Request.Builder upstream(String url, String referer, String origin) {
        android.content.Context app = AnimeNet.context();
        Request.Builder rb = new Request.Builder().url(url)
            .header("User-Agent", com.fountainhome.streaming.anime.gate.SiteGate.userAgentFor(app, url, AnimeNet.UA))
            .header("Referer", referer != null ? referer : "https://ani.pm/")
            .header("Origin", origin != null ? origin : "https://embed.settlar.io");
        String ck = com.fountainhome.streaming.anime.gate.SiteGate.cookiesFor(app, url);
        if (ck != null) rb.header("Cookie", ck);
        return rb;
    }

    /** At most 4 requests to the sites at once (video hosts refuse a player that opens many), and a busy or failing answer is tried again. */
    private final java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(4);

    private Response send(Request.Builder rb) throws IOException {
        try { slots.acquire(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
        try {
            IOException last = null;
            for (int attempt = 0; attempt < 3; attempt++) {
                try {
                    Response r = http.newCall(rb.build()).execute();
                    int c = r.code();
                    if ((c == 429 || c >= 500) && attempt < 2) { r.close(); Thread.sleep(400L * (attempt + 1)); continue; }
                    return r;
                } catch (IOException e) { last = e; try { Thread.sleep(300L * (attempt + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; } }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            throw last != null ? last : new IOException("No answer");
        } finally { slots.release(); }
    }

    private static void reply(OutputStream out, int code, String type, byte[] body) throws IOException {
        String head = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "Error") + "\r\nContent-Type: " + type
            + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private void handle(Socket s) {
        try {
            final Socket sock = s;
            sock.setSoTimeout(30000);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.ISO_8859_1));
            String line = in.readLine();
            if (line == null) return;
            String range = null, h;
            while ((h = in.readLine()) != null && !h.isEmpty()) if (h.toLowerCase().startsWith("range:")) range = h.substring(6).trim();
            String[] parts = line.split(" ");
            String path = parts.length > 1 ? parts[1] : "";
            int q = path.indexOf("url=");
            OutputStream out = sock.getOutputStream();
            if (q < 0) { reply(out, 400, "text/plain", "Missing url".getBytes()); return; }
            String url = dec(path.substring(q + 4));
            final String ref = param(path, "r"), org = param(path, "o");
            final boolean disc = "1".equals(param(path, "d"));
            if (!url.startsWith("https://")) { reply(out, 400, "text/plain", "Bad url".getBytes()); return; }
            if (path.startsWith("/subtitle")) { reply(out, 200, "text/vtt", subtitle(url, ref, org).getBytes(StandardCharsets.UTF_8)); return; }

            final boolean playlistPath = URI.create(url).getPath().toLowerCase().endsWith(".m3u8");
            java.io.File cdir = playlistPath ? null : cacheDir();
            java.io.File hit = cdir == null ? null : new java.io.File(cdir, cacheName(url));
            if (hit != null && serveCached(out, hit, range)) return;
            final long began = System.currentTimeMillis();
            trace((playlistPath ? "playlist " : "piece ") + (range != null ? "[" + range + "] " : "") + tail(url));

            Request.Builder rb = upstream(url, ref, org);
            if (range != null) rb.header("Range", range);
            try (Response r = send(rb)) {
                if (!r.isSuccessful() && r.code() != 206) { trace("-> " + r.code() + " " + tail(url)); reply(out, r.code(), "text/plain", ("Upstream " + r.code()).getBytes()); return; }
                String type = r.header("Content-Type", "");
                boolean manifest = URI.create(url).getPath().toLowerCase().endsWith(".m3u8") || type.toLowerCase().contains("mpegurl");
                if (manifest) {
                    String text = r.body() != null ? r.body().string() : "";
                    reply(out, 200, "application/vnd.apple.mpegurl", rewrite(text, url, ref, org, disc).getBytes(StandardCharsets.UTF_8));
                    return;
                }
                StringBuilder head = new StringBuilder("HTTP/1.1 ").append(r.code()).append(r.code() == 206 ? " Partial Content" : " OK")
                    .append("\r\nContent-Type: ").append(type.isEmpty() ? "application/octet-stream" : type);
                long len = r.body() != null ? r.body().contentLength() : -1;
                if (len >= 0) head.append("\r\nContent-Length: ").append(len);
                String cr = r.header("Content-Range");
                if (cr != null) head.append("\r\nContent-Range: ").append(cr);
                head.append("\r\nConnection: close\r\n\r\n");
                out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
                if (r.body() != null) {
                    // a whole piece (no range) is kept while it is passed on, so seeking back to it needs no new download
                    boolean keep = hit != null && range == null && r.code() == 200 && len > 0 && len < 40L * 1024 * 1024;
                    java.io.File tmp = keep ? new java.io.File(hit.getPath() + ".part" + Thread.currentThread().getId()) : null;
                    java.io.OutputStream fo = null;
                    long got = 0;
                    try {
                        if (tmp != null) { try { fo = new java.io.FileOutputStream(tmp); } catch (IOException e) { fo = null; } }
                        InputStream bin = r.body().byteStream();
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = bin.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            got += n;
                            if (fo != null) { try { fo.write(buf, 0, n); } catch (IOException e) { try { fo.close(); } catch (IOException ignored) { } fo = null; } }
                        }
                    } finally {
                        if (fo != null) try { fo.close(); } catch (IOException ignored) { }
                        if (tmp != null) {
                            if (fo != null && got == len && tmp.renameTo(hit)) trimCache(cdir); else //noinspection ResultOfMethodCallIgnored
                                tmp.delete();
                        }
                    }
                }
                out.flush();
                long took = System.currentTimeMillis() - began;
                trace("-> done in " + took + " ms " + tail(url));
                if (took > 12000) noteSlow(url, took);
            }
        } catch (Throwable t) {
            // tell the player at once (it then retries or reports) instead of leaving it waiting on a closed socket, and keep a trace
            trace("-> failed " + t);
            noteFailure(t);
            try { reply(s.getOutputStream(), 502, "text/plain", ("Helper: " + t).getBytes()); } catch (Throwable ignored) { }
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }

    /** The last few requests the player made through here, for the Error log when a stream gets stuck. */
    private static final java.util.ArrayDeque<String> RECENT = new java.util.ArrayDeque<>();
    private static void trace(String what) {
        synchronized (RECENT) {
            RECENT.addLast(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + what);
            while (RECENT.size() > 14) RECENT.removeFirst();
        }
    }
    public static String recent() {
        synchronized (RECENT) { return RECENT.isEmpty() ? "(no requests seen)" : android.text.TextUtils.join("\n", RECENT); }
    }
    private static String tail(String url) { return url.length() > 60 ? "..." + url.substring(url.length() - 60) : url; }

    private volatile long lastSlow;
    private void noteSlow(String url, long ms) {
        long now = System.currentTimeMillis();
        if (now - lastSlow < 30_000L) return;
        lastSlow = now;
        try {
            String tail = url.length() > 70 ? "..." + url.substring(url.length() - 70) : url;
            com.fountainhome.streaming.CrashLogger.append(AnimeNet.context(), "=== STREAM HELPER ===\nA video piece took " + (ms / 1000) + " s: " + tail);
        } catch (Throwable ignored) { }
    }

    private volatile long lastNote;
    private void noteFailure(Throwable t) {
        String m = String.valueOf(t);
        if (m.contains("Broken pipe") || m.contains("Socket closed") || m.contains("reset by peer") || m.contains("Connection reset")) return;   // the player moved on
        long now = System.currentTimeMillis();
        if (now - lastNote < 30_000L) return;                 // one line per 30 s is enough
        lastNote = now;
        try { com.fountainhome.streaming.CrashLogger.append(AnimeNet.context(), "=== STREAM HELPER ===\nA video request failed: " + m); } catch (Throwable ignored) { }
    }

    private String abs(String parent, String ref) {
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref;
        try { return URI.create(parent).resolve(ref).toString(); } catch (Exception e) { return ref; }
    }

    private String rewrite(String text, String parent, String ref, String org, boolean disc) {
        StringBuilder sb = new StringBuilder();
        boolean firstSeg = true;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) { sb.append('\n'); continue; }
            if (disc && line.startsWith("#EXT-X-DISCONTINUITY")) continue;
            if (disc && line.startsWith("#EXTINF")) {
                if (!firstSeg) sb.append("#EXT-X-DISCONTINUITY\n");
                firstSeg = false;
            }
            if (line.startsWith("#")) {
                Matcher m = URI_ATTR.matcher(line);
                if (m.find()) {
                    String u = proxyUrl(abs(parent, m.group(1)), ref, org);
                    if (disc && line.startsWith("#EXT-X-STREAM-INF") == false && u.contains("/proxy?")) u = u.replace("/proxy?", "/proxy?d=1&");
                    line = line.substring(0, m.start()) + "URI=\"" + u + "\"" + line.substring(m.end());
                }
                sb.append(line).append('\n');
            } else {
                String u = proxyUrl(abs(parent, line), ref, org);
                if (disc && URI.create(abs(parent, line)).getPath().toLowerCase().endsWith(".m3u8")) u = u.replace("/proxy?", "/proxy.m3u8?d=1&");
                sb.append(u).append('\n');
            }
        }
        return sb.toString();
    }

    private String subtitle(String url, String ref, String org) throws IOException {
        String text = fetch(url, ref, org);
        if (!text.startsWith("#EXTM3U")) return text.trim().isEmpty() ? "WEBVTT\n\n" : text;
        StringBuilder all = new StringBuilder();
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            if (l.isEmpty() || l.startsWith("#")) continue;
            try { String part = fetch(abs(url, l), ref, org); if (!part.trim().isEmpty()) all.append(part).append("\n\n"); } catch (IOException ignored) { }
        }
        return all.length() == 0 ? "WEBVTT\n\n" : all.toString();
    }

    private String fetch(String url, String ref, String org) throws IOException {
        try (Response r = send(upstream(url, ref, org))) {
            if (!r.isSuccessful()) throw new IOException("Upstream " + r.code());
            return r.body() != null ? r.body().string() : "";
        }
    }
}
