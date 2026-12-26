package com.fountainhome.streaming.stream;

import android.content.Context;

import com.fountainhome.streaming.CrashLogger;
import com.fountainhome.streaming.SafeDns;
import com.fountainhome.streaming.anime.source.AnimeNet;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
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
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * The playback gateway: a small server on this phone (127.0.0.1) that sits between the player and a site whose video
 * pieces need special treatment. The player only ever talks to it; it
 *  - asks the site with the headers that site wants (Referer, Origin, browser identity) through the app's own DNS,
 *  - rewrites playlists so every piece, key and sub-playlist comes back through here (nothing else is changed in them),
 *  - cleans video pieces: some sites put extra bytes (a fake image header) in front of the transport stream, which the
 *    player cannot find its way through after a jump; the bytes before the first real packet are cut off,
 *  - keeps what it fetched on disk for the length of the viewing, so going back to a part already seen does not ask the
 *    site again (cleared when the player closes and when the app starts),
 *  - tries again when a piece fails and tells the player "bad gateway" when it cannot, instead of leaving it waiting.
 * Used for playback only; downloads do not go through it.
 */
public final class StreamGateway {
    private static StreamGateway instance;
    public static synchronized StreamGateway get() throws IOException {
        if (instance == null) instance = new StreamGateway();
        return instance;
    }

    /** True on the thread that is looking for a stream to play (set by the player), so sites can answer with a gateway address. */
    private static final ThreadLocal<Boolean> PLAYBACK = new ThreadLocal<>();
    public static void setPlayback(boolean on) { if (on) PLAYBACK.set(Boolean.TRUE); else PLAYBACK.remove(); }
    public static boolean playback() { return Boolean.TRUE.equals(PLAYBACK.get()); }

    private static final Pattern URI_ATTR = Pattern.compile("URI=\"(.*?)\"");
    private static final long CACHE_LIMIT = 400L * 1024 * 1024;

    private final ServerSocket server;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Semaphore slots = new Semaphore(6);
    private final AtomicInteger nextSession = new AtomicInteger(1);
    private final Map<Integer, Map<String, String>> sessions = new HashMap<>();
    private final OkHttpClient http = new OkHttpClient.Builder()
        .dns(SafeDns.INSTANCE)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true).followSslRedirects(true).build();

    private StreamGateway() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try { final Socket s = server.accept(); pool.execute(() -> handle(s)); }
                catch (IOException e) { if (server.isClosed()) return; }
            }
        }, "fh-gateway");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ addresses the player is given

    /** The local address of a site's playlist. headers: what the site wants sent with every request (Referer, Origin, ...). */
    public String hls(String playlistUrl, Map<String, String> headers) {
        int id = nextSession.getAndIncrement();
        synchronized (sessions) {
            sessions.put(id, headers == null ? new HashMap<String, String>() : new HashMap<>(headers));
            if (sessions.size() > 40) sessions.remove(sessions.keySet().iterator().next());
        }
        return local("p", id, playlistUrl);
    }

    private String local(String kind, int session, String url) {
        return "http://127.0.0.1:" + server.getLocalPort() + "/" + kind + "?s=" + session + "&u=" + enc(url);
    }

    private String localPiece(int session, String url, String keyUrl, String iv, long seq) {
        String a = local("s", session, url);
        if (keyUrl == null) return a;
        return a + "&k=" + enc(keyUrl) + "&q=" + seq + (iv != null ? "&iv=" + enc(iv) : "");
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String dec(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    // ------------------------------------------------------------------ what happened lately (for the error log)

    private final ArrayDeque<String> trace = new ArrayDeque<>();
    private long lastFailureNote;

    private void note(String line) {
        synchronized (trace) {
            trace.addLast(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + line);
            while (trace.size() > 16) trace.removeFirst();
        }
    }

    /** The last requests, newest last. */
    public static String recent() {
        StreamGateway g = instance;
        if (g == null) return "(the gateway was not used)";
        synchronized (g.trace) { return android.text.TextUtils.join("\n", g.trace); }
    }

    private void noteFailure(String what) {
        long now = System.currentTimeMillis();
        if (now - lastFailureNote < 30_000L) return;
        lastFailureNote = now;
        Context c = AnimeNet.context();
        if (c != null) try { CrashLogger.append(c, "=== STREAM GATEWAY ===\n" + what + "\nLast requests:\n" + recent()); } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ one request from the player

    private void handle(Socket s) {
        try {
            s.setSoTimeout(30_000);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String line = in.readLine();
            if (line == null) return;
            String range = null, h;
            while ((h = in.readLine()) != null && !h.isEmpty()) if (h.toLowerCase(java.util.Locale.ROOT).startsWith("range:")) range = h.substring(6).trim();
            String[] parts = line.split(" ");
            if (parts.length < 2 || !"GET".equals(parts[0])) { reply(s.getOutputStream(), 405, "text/plain", "no".getBytes(), null); return; }
            String path = parts[1];
            int q = path.indexOf('?');
            String kind = path.substring(1, q < 0 ? path.length() : q);
            String query = q < 0 ? "" : path.substring(q + 1);
            int session = 0; String url = null, keyUrl = null, ivHex = null; long seq = 0;
            for (String kv : query.split("&")) {
                int e = kv.indexOf('=');
                if (e < 0) continue;
                if (kv.startsWith("s=")) { try { session = Integer.parseInt(kv.substring(2)); } catch (Exception ignored) { } }
                else if (kv.startsWith("u=")) url = dec(kv.substring(2));
                else if (kv.startsWith("k=")) keyUrl = dec(kv.substring(2));
                else if (kv.startsWith("iv=")) ivHex = dec(kv.substring(3));
                else if (kv.startsWith("q=")) { try { seq = Long.parseLong(kv.substring(2)); } catch (Exception ignored) { } }
            }
            if (url == null) { reply(s.getOutputStream(), 400, "text/plain", "no".getBytes(), null); return; }
            Map<String, String> hdr;
            synchronized (sessions) { hdr = sessions.get(session); }
            if (hdr == null) hdr = new HashMap<>();
            try {
                if ("p".equals(kind)) servePlaylist(s.getOutputStream(), session, url, hdr);
                else servePiece(s.getOutputStream(), url, hdr, range, keyUrl, ivHex, seq);
            } catch (IOException e) {
                note("FAILED " + shortName(url) + " : " + e.getMessage());
                noteFailure("The site did not answer: " + shortName(url) + " (" + e.getMessage() + ")");
                try { reply(s.getOutputStream(), 502, "text/plain", String.valueOf(e.getMessage()).getBytes(), null); } catch (IOException ignored) { }
            }
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private static String shortName(String url) {
        String p = url.split("[?#]")[0];
        int i = p.lastIndexOf('/');
        String n = i >= 0 ? p.substring(i + 1) : p;
        return n.length() > 60 ? n.substring(0, 60) : n;
    }

    private static void reply(OutputStream out, int code, String type, byte[] body, String range) throws IOException {
        String status = code == 200 ? "OK" : code == 206 ? "Partial Content" : code == 416 ? "Range Not Satisfiable" : code == 502 ? "Bad Gateway" : "Error";
        StringBuilder sb = new StringBuilder("HTTP/1.1 " + code + " " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nAccept-Ranges: bytes\r\n");
        if (range != null) sb.append("Content-Range: ").append(range).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    // ------------------------------------------------------------------ asking the site

    private byte[] fetch(String url, Map<String, String> hdr) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                if (!slots.tryAcquire(20, TimeUnit.SECONDS)) throw new IOException("busy");
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
            long t0 = System.currentTimeMillis();
            try {
                Request.Builder rb = new Request.Builder().url(url).header("User-Agent", AnimeNet.UA);
                for (Map.Entry<String, String> e : hdr.entrySet()) rb.header(e.getKey(), e.getValue());
                try (Response r = http.newCall(rb.build()).execute()) {
                    if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
                    byte[] b = r.body() != null ? r.body().bytes() : new byte[0];
                    note("ok " + (System.currentTimeMillis() - t0) + " ms " + shortName(url) + " (" + b.length / 1024 + " KB)");
                    return b;
                }
            } catch (IOException e) {
                last = e;
                note("try " + (attempt + 1) + " failed " + shortName(url) + " : " + e.getMessage());
                try { Thread.sleep(250L * (attempt + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            } finally { slots.release(); }
        }
        throw last != null ? last : new IOException("no answer");
    }

    // ------------------------------------------------------------------ playlists

    private void servePlaylist(OutputStream out, int session, String url, Map<String, String> hdr) throws IOException {
        String text = new String(fetch(url, hdr), StandardCharsets.UTF_8);
        if (!text.trim().startsWith("#EXTM3U")) throw new IOException("not a playlist");
        StringBuilder sb = new StringBuilder();
        String keyUrl = null, iv = null;   // the AES-128 key in force; the gateway opens those pieces itself
        long seq = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) { sb.append('\n'); continue; }
            if (line.startsWith("#")) {
                if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                    try { seq = Long.parseLong(line.substring(22).trim()); } catch (NumberFormatException ignored) { }
                } else if (line.startsWith("#EXT-X-KEY:")) {
                    String method = attr(line, "METHOD");
                    if ("AES-128".equalsIgnoreCase(method)) {
                        String u = attr(line, "URI");
                        keyUrl = u == null ? null : absolute(url, u);
                        iv = attr(line, "IV");
                        continue;                       // the player gets plain pieces, so no key line
                    }
                    if ("NONE".equalsIgnoreCase(method)) { keyUrl = null; iv = null; continue; }
                }
                Matcher m = URI_ATTR.matcher(line);
                if (m.find()) {
                    String abs = absolute(url, m.group(1));
                    String kind = abs.split("[?#]")[0].toLowerCase(java.util.Locale.ROOT).endsWith(".m3u8") ? "p" : "s";
                    line = line.substring(0, m.start()) + "URI=\"" + local(kind, session, abs) + "\"" + line.substring(m.end());
                }
                sb.append(line).append('\n');
            } else {
                String abs = absolute(url, line);
                boolean nested = abs.split("[?#]")[0].toLowerCase(java.util.Locale.ROOT).endsWith(".m3u8");
                sb.append(nested ? local("p", session, abs) : localPiece(session, abs, keyUrl, iv, seq)).append('\n');
                seq++;
            }
        }
        reply(out, 200, "application/vnd.apple.mpegurl", sb.toString().getBytes(StandardCharsets.UTF_8), null);
    }

    /** One attribute of a tag line: NAME="value" or NAME=value. */
    private static String attr(String line, String name) {
        Matcher m = Pattern.compile("(?:^|[:,])" + name + "=(\"([^\"]*)\"|[^,]*)").matcher(line);
        if (!m.find()) return null;
        return m.group(2) != null ? m.group(2) : m.group(1);
    }

    private final Map<String, byte[]> keys = new HashMap<>();
    private String lastOpening = "";

    private byte[] keyBytes(String keyUrl, Map<String, String> hdr) throws IOException {
        synchronized (keys) { byte[] k = keys.get(keyUrl); if (k != null) return k; }
        byte[] k = fetch(keyUrl, hdr);
        if (k.length != 16) throw new IOException("the key is " + k.length + " bytes, not 16");
        synchronized (keys) { keys.put(keyUrl, k); if (keys.size() > 20) keys.remove(keys.keySet().iterator().next()); }
        return k;
    }

    private static String absolute(String parent, String ref) {
        try { return URI.create(parent).resolve(ref.trim()).toString(); } catch (Exception e) { return ref.trim(); }
    }

    // ------------------------------------------------------------------ pieces

    private void servePiece(OutputStream out, String url, Map<String, String> hdr, String range, String keyUrl, String ivHex, long seq) throws IOException {
        String ck = keyUrl == null ? url : url + "|" + keyUrl + "|" + ivHex + "|" + seq;
        byte[] data = cached(ck);
        if (data == null) {
            byte[] raw = fetch(url, hdr);
            if (keyUrl != null) {
                SegmentCrypto.Opened o = SegmentCrypto.open(raw, keyBytes(keyUrl, hdr), ivHex, seq, shortName(url));
                raw = o.data;
                if (!o.label.equals(lastOpening)) { lastOpening = o.label; note("opening pieces with start value: " + o.label); }
            }
            data = clean(raw);
            store(ck, data);
        } else note("from disk " + shortName(url));
        long total = data.length, from = 0, to = total - 1;
        if (range != null && range.startsWith("bytes=")) {
            String[] r = range.substring(6).split(",")[0].split("-", -1);
            try {
                if (!r[0].isEmpty()) from = Long.parseLong(r[0]);
                if (r.length > 1 && !r[1].isEmpty()) to = Math.min(to, Long.parseLong(r[1]));
                if (r[0].isEmpty() && r.length > 1 && !r[1].isEmpty()) { from = Math.max(0, total - Long.parseLong(r[1])); to = total - 1; }
            } catch (NumberFormatException ignored) { }
            if (from >= total || from > to) { reply(out, 416, "text/plain", new byte[0], "bytes */" + total); return; }
            byte[] part = java.util.Arrays.copyOfRange(data, (int) from, (int) to + 1);
            reply(out, 206, "video/mp2t", part, "bytes " + from + "-" + to + "/" + total);
            return;
        }
        reply(out, 200, "video/mp2t", data, null);
    }

    /** Cuts off anything in front of the first transport-stream packet (a run of 0x47 bytes 188 apart). */
    static byte[] clean(byte[] b) {
        if (b.length < 188 * 4 || b[0] == 0x47) return b;
        int limit = Math.min(b.length - 188 * 3, 256 * 1024);
        for (int o = 1; o < limit; o++) {
            if (b[o] == 0x47 && b[o + 188] == 0x47 && b[o + 376] == 0x47 && b[o + 564] == 0x47) return java.util.Arrays.copyOfRange(b, o, b.length);
        }
        return b;
    }

    // ------------------------------------------------------------------ keeping what was fetched

    private static File dir() {
        Context c = AnimeNet.context();
        if (c == null) return null;
        File d = new File(c.getCacheDir(), "stream_gateway");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private static String name(String url) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : h) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) { return Integer.toHexString(url.hashCode()); }
    }

    private static byte[] cached(String url) {
        File d = dir();
        if (d == null) return null;
        File f = new File(d, name(url));
        if (!f.isFile() || f.length() == 0) return null;
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = 0;
            while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) return null; n += r; }
            //noinspection ResultOfMethodCallIgnored
            f.setLastModified(System.currentTimeMillis());
            return b;
        } catch (IOException e) { return null; }
    }

    private static void store(String url, byte[] b) {
        File d = dir();
        if (d == null || b.length == 0) return;
        File f = new File(d, name(url));
        File tmp = new File(d, name(url) + ".part");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); } catch (IOException e) { return; }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
        trim(d);
    }

    private static void trim(File d) {
        File[] all = d.listFiles();
        if (all == null) return;
        long sum = 0;
        for (File f : all) sum += f.length();
        if (sum <= CACHE_LIMIT) return;
        java.util.Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : all) {
            if (sum <= CACHE_LIMIT * 3 / 4) break;
            sum -= f.length();
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Throws away everything kept (called when the player closes and when the app starts). */
    public static void clearCache() {
        File d = dir();
        if (d == null) return;
        File[] all = d.listFiles();
        if (all != null) for (File f : all) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }
}
