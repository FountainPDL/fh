package com.fountainhome.streaming.anime.gate;

import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.MutableContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The site gate (2.02). A completely different approach from the old "check window":
 *
 *  - The BROWSER is the transport. Once a site is known to be protected, every request to it is made by a real
 *    page of that site (fetch() inside a WebView that stays alive), so it carries the browser's own TLS, cookies and
 *    identity. There is no cookie copying and no second client that can be refused after a "pass".
 *  - The pass is PROVEN by a real request: the window closes only after an actual request has come back successfully.
 *  - The window opens only when the page really asks for a human (a box to tap) or an automatic check drags on,
 *    and it never reopens by itself: cancel or failure pauses the site for a while.
 */
public final class SiteGate {
    public static final int LOADING = 0, WAITING = 1, TAP = 2, VERIFIED = 3, FAILED = 4, CLOSED = 5;

    private static final String PREFS = "fh_gate";
    private static final long GATED_FOR = 12L * 3600_000L;
    private static final long READY_FOR = 20L * 60_000L;
    private static final long CANCEL_PAUSE = 60_000L;
    private static final long FAIL_PAUSE = 30_000L;
    private static final long SILENT_MS = 8_000L;
    private static final long TOTAL_MS = 4L * 60_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Session> SESSIONS = new HashMap<>();
    private static String cleanUa;

    private SiteGate() { }

    /** State of one protected site: one live page, one request at a time. */
    public static final class Session {
        final String site;
        final Context app;
        final ReentrantLock lock = new ReentrantLock();
        final Map<Integer, BlockingQueue<String[]>> pending = new ConcurrentHashMap<>();
        MutableContextWrapper ctx;
        WebView web;
        boolean ready;
        long readyAt;
        int nextId = 1;
        volatile int phase = CLOSED;
        volatile String status = "";
        volatile String host = "";
        volatile int progress;
        volatile boolean windowShown;
        volatile boolean cancelled;
        volatile long pausedUntil;

        Session(Context app, String site) { this.app = app; this.site = site; }

        public int phase() { return phase; }
        public String status() { return status; }
        public String host() { return host; }
        public int progress() { return progress; }
        public WebView web() { return web; }
    }

    // ---------------------------------------------------------------- public helpers

    /** A new start of the app begins with no check passed and no site cookies: nothing survives the app being closed. */
    public static void reset(Context c) {
        try { prefs(c).edit().clear().apply(); } catch (Throwable ignored) { }
        try { CookieManager cm = CookieManager.getInstance(); cm.removeAllCookies(null); cm.flush(); } catch (Throwable ignored) { }
    }

    public static boolean enabled(Context c) { return com.fountainhome.streaming.service.AppPreferences.getSiteCheck(c); }

    public static String siteOf(String url) {
        try {
            String h = new URI(url).getHost();
            if (h == null) return "";
            h = h.toLowerCase(Locale.ROOT);
            if (h.startsWith("www.")) h = h.substring(4);
            if (h.contains("animepahe")) return "animepahe";
            String[] p = h.split("\\.");
            return p.length >= 2 ? p[p.length - 2] + "." + p[p.length - 1] : h;
        } catch (Exception e) { return ""; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    public static boolean isGated(Context c, String url) {
        String s = siteOf(url);
        return !s.isEmpty() && System.currentTimeMillis() - prefs(c).getLong("g_" + s, 0L) < GATED_FOR;
    }

    public static void markGated(Context c, String url) {
        String s = siteOf(url);
        if (!s.isEmpty()) prefs(c).edit().putLong("g_" + s, System.currentTimeMillis()).apply();
    }

    /** A page of the site said "a human is needed" (or refused a plain request in the way checks do). */
    public static boolean isBlocked(int code, String mitigated, String body) {
        if (code != 403 && code != 503 && code != 429) return false;
        if (code != 429) return true;                 // a 403/503 from a site we could not read is sent to the gate, which settles it
        if (mitigated != null && mitigated.toLowerCase(Locale.ROOT).contains("challenge")) return true;
        if (code == 429) return false;               // plain "too many requests" is waited out, never a check
        String b = body == null ? "" : body.substring(0, Math.min(body.length(), 6000)).toLowerCase(Locale.ROOT);
        return b.contains("just a moment") || b.contains("cf-chl") || b.contains("challenge-platform") || b.contains("attention required")
            || b.contains("checking your browser") || b.contains("ddos-guard") || b.contains("enable javascript and cookies");
    }

    /** A 200 answer that is really a check or "redirecting" page (small HTML with the usual words). */
    public static boolean looksLikeCheck(String body) {
        if (body == null || body.length() > 8000) return false;
        String b = body.toLowerCase(Locale.ROOT);
        if (!b.contains("<html") && !b.contains("<!doctype")) return false;
        return b.contains("just a moment") || b.contains("cf-chl") || b.contains("challenge-platform") || b.contains("ddos-guard")
            || b.contains("checking your browser") || (b.contains("redirecting") && body.length() < 3000);
    }

    public static void log(Context c, String line) {
        try { com.fountainhome.streaming.CrashLogger.append(c, "=== SITE GATE ===\n" + line); } catch (Throwable ignored) { }
    }

    /** The identity of the gate's browser, for the few requests (video pieces) that must match the page's cookies. */
    public static String userAgentFor(Context c, String url, String fallback) {
        return c != null && isGated(c, url) ? cleanUa(c) : fallback;
    }

    public static String cookiesFor(Context c, String url) {
        if (c == null || !isGated(c, url)) return null;
        try { return CookieManager.getInstance().getCookie(url); } catch (Exception e) { return null; }
    }

    public static synchronized Session sessionFor(Context app, String url) {
        String site = siteOf(url);
        Session s = SESSIONS.get(site);
        if (s == null) { s = new Session(app.getApplicationContext(), site); SESSIONS.put(site, s); }
        return s;
    }

    public static synchronized Session find(String site) { return SESSIONS.get(site); }

    private static synchronized String cleanUa(Context c) {
        if (cleanUa == null) {
            String ua;
            try { ua = WebSettings.getDefaultUserAgent(c); } catch (Exception e) { ua = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"; }
            cleanUa = ua;   // the browser's own identity, untouched: a changed one no longer matches its other headers and the site keeps re-checking
        }
        return cleanUa;
    }

    // ---------------------------------------------------------------- the transport

    /** Makes the request from inside the site's own page. Opens the window only when a person is really needed. */
    public static String fetch(Context ctx, String method, String url, Map<String, String> headers, String form) throws IOException {
        final Context app = ctx.getApplicationContext();
        final Session s = sessionFor(app, url);
        if (System.currentTimeMillis() < s.pausedUntil) throw new IOException("The site check was closed — try again in a moment");
        try {
            if (!s.lock.tryLock(TOTAL_MS, TimeUnit.MILLISECONDS)) throw new IOException("The site check is busy");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
        boolean ok = false;
        try {
            if (System.currentTimeMillis() < s.pausedUntil) throw new IOException("The site check was closed — try again in a moment");
            String last = "";
            for (int round = 0; round < 3; round++) {
                ensureReady(s, url, round, round > 0 && form == null);
                String origin = pageOrigin(s);
                String target = rewrite(url, origin);
                String[] r = null;
                for (int wait = 0; wait < 4; wait++) {
                    r = pageFetch(s, method, target, headers, form);
                    if (!"429".equals(r[0])) break;
                    sleep(1500L * (wait + 1));
                }
                int code = Integer.parseInt(r[0]);
                if (code >= 200 && code < 300) { ok = true; return r[1]; }
                if (isBlocked(code, null, r[1])) {
                    last = "the site still refused the request (" + code + ")";
                    s.ready = false;
                    if (!s.windowShown) openWindow(s);
                    status(s, WAITING, "The site asked again — checking once more…");
                    continue;
                }
                throw new IOException("HTTP " + code + " for " + url);
            }
            throw new IOException("The check was passed but " + last);
        } catch (IOException e) {
            log(s.app, "failed for " + url + ": " + e.getMessage());
            if (s.windowShown && s.phase != VERIFIED) {
                status(s, FAILED, e.getMessage() == null ? "The check did not finish" : e.getMessage());
            }
            if (!"Cancelled".equals(e.getMessage())) s.pausedUntil = System.currentTimeMillis() + FAIL_PAUSE;
            throw e;
        } finally {
            if (ok && s.windowShown) { status(s, VERIFIED, "Verified"); try { CookieManager.getInstance().flush(); } catch (Exception ignored) { } }
            if (ok) { markGated(s.app, url); s.pausedUntil = 0; }
            if (s.windowShown) { s.windowShown = false; clearNotice(s.app); }
            s.lock.unlock();
        }
    }

    // ---------------------------------------------------------------- readiness

    private static void ensureReady(final Session s, final String url, int round, boolean direct) throws IOException {
        if (s.ready && round == 0 && System.currentTimeMillis() - s.readyAt < READY_FOR) return;
        s.ready = false;
        s.cancelled = false;
        s.host = hostOf(url);
        s.progress = 0;
        if (!s.windowShown) status(s, LOADING, "Opening " + s.host + "…");
        final String home = direct ? url : origin(url) + "/";   // after a refusal the refused address itself is opened, so its own check shows
        main(new Runnable() { public void run() { ensureWeb(s); s.web.loadUrl(home); } });
        long start = System.currentTimeMillis();
        int good = 0;
        while (true) {
            if (s.cancelled) { s.cancelled = false; s.pausedUntil = System.currentTimeMillis() + CANCEL_PAUSE; throw new IOException("Cancelled"); }
            long now = System.currentTimeMillis();
            if (now - start > TOTAL_MS) throw new IOException("The check took too long");
            sleep(600);
            // a page nobody can see may never finish (no window, nothing drawn): after a few seconds the window opens whatever the state is
            if (!s.windowShown && System.currentTimeMillis() - start > SILENT_MS) openWindow(s);
            JSONObject st = readState(s);
            if (st == null) continue;
            String text = (st.optString("t") + " " + st.optString("x")).toLowerCase(Locale.ROOT);
            int len = st.optInt("n");
            boolean human = st.optBoolean("i") || text.contains("verify you are human") || text.contains("verify you are a human") || text.contains("not a robot");
            boolean checking = human || text.contains("just a moment") || text.contains("checking your browser") || text.contains("ddos-guard")
                || text.contains("attention required") || text.contains("security check") || text.contains("one more step")
                || text.contains("enable javascript and cookies") || text.contains("checking if the site connection")
                || (len < 160 && (text.contains("redirecting") || text.contains("please wait")));
            if (checking) {
                good = 0;
                if (!s.windowShown && (human || now - start > SILENT_MS)) openWindow(s);
                status(s, human ? TAP : WAITING, human ? "Tap the box if it shows" : "Waiting for the check to finish…");
                continue;
            }
            if ("complete".equals(st.optString("r")) && len > 40) {
                if (++good >= 2) break;
            } else good = 0;
            if (s.phase != TAP) status(s, LOADING, "Loading " + s.host + "…");
        }
        s.ready = true;
        s.readyAt = System.currentTimeMillis();
    }

    private static final String STATE_JS = "(function(){try{var b=document.body?(document.body.innerText||''):'';"
        + "var i=!!document.querySelector('iframe[src*=\"challenges.cloudflare\"],iframe[src*=\"turnstile\"],.cf-turnstile,#challenge-stage,#cf-challenge-running,#challenge-form');"
        + "return JSON.stringify({t:document.title||'',x:b.substring(0,700),n:b.length,r:document.readyState,i:i,o:location.origin});}catch(e){return '';}})()";

    private static JSONObject readState(final Session s) {
        final String[] out = new String[1];
        final CountDownLatch l = new CountDownLatch(1);
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    if (s.web == null) { l.countDown(); return; }
                    s.web.evaluateJavascript(STATE_JS, new android.webkit.ValueCallback<String>() {
                        public void onReceiveValue(String v) { out[0] = v; l.countDown(); }
                    });
                } catch (Exception e) { l.countDown(); }
            }
        });
        try { if (!l.await(3, TimeUnit.SECONDS)) return null; } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        if (out[0] == null || out[0].equals("null") || out[0].length() < 3) return null;
        try {
            Object v = new JSONTokener(out[0]).nextValue();
            if (!(v instanceof String) || ((String) v).isEmpty()) return null;
            return new JSONObject((String) v);
        } catch (Exception e) { return null; }
    }

    private static String pageOrigin(Session s) {
        JSONObject st = readState(s);
        String o = st == null ? "" : st.optString("o");
        return o.startsWith("http") ? o : "";
    }

    /** A mirror hop moved the page to another address of the same site: ask that address, so the page may read the answer. */
    private static String rewrite(String url, String origin) {
        if (origin.isEmpty() || !siteOf(origin).equals(siteOf(url))) return url;
        try {
            URI u = new URI(url), o = new URI(origin);
            return new URI(o.getScheme(), o.getAuthority(), u.getPath(), u.getQuery(), u.getFragment()).toString();
        } catch (Exception e) { return url; }
    }

    // ---------------------------------------------------------------- the real request, made by the page

    private static String[] pageFetch(Session s, String method, String url, Map<String, String> headers, String form) throws IOException {
        int id;
        BlockingQueue<String[]> q = new ArrayBlockingQueue<>(1);
        synchronized (s) { id = s.nextId++; }
        s.pending.put(id, q);
        try {
            JSONObject h = new JSONObject();
            try {
                if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) {
                    String k = e.getKey().toLowerCase(Locale.ROOT);
                    if (k.equals("user-agent") || k.equals("referer") || k.equals("cookie") || k.equals("origin") || k.equals("host")) continue;
                    h.put(e.getKey(), e.getValue());
                }
                if (form != null && !h.has("Content-Type")) h.put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            } catch (Exception ignored) { }
            final String js = "(function(){var o={method:" + JSONObject.quote(method) + ",credentials:'include',headers:" + h.toString() + "};"
                + (form != null ? "o.body=" + JSONObject.quote(form) + ";" : "")
                + "fetch(" + JSONObject.quote(url) + ",o).then(function(r){return r.text().then(function(t){FHGate.done(" + id + ",r.status,t);});})"
                + ".catch(function(e){FHGate.fail(" + id + ",String(e));});})()";
            final Session fs = s;
            main(new Runnable() { public void run() { fs.web.evaluateJavascript(js, null); } });
            String[] r;
            try { r = q.poll(60, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
            if (r == null) throw new IOException("The site did not answer in time");
            if ("err".equals(r[0])) throw new IOException("The page could not reach " + hostOf(url) + " (" + r[1] + ")");
            return r;
        } finally { s.pending.remove(id); }
    }

    private static final class Bridge {
        private final Session s;
        Bridge(Session s) { this.s = s; }
        @JavascriptInterface public void done(int id, int status, String body) {
            BlockingQueue<String[]> q = s.pending.get(id);
            if (q != null) q.offer(new String[]{String.valueOf(status), body == null ? "" : body});
        }
        @JavascriptInterface public void fail(int id, String msg) {
            BlockingQueue<String[]> q = s.pending.get(id);
            if (q != null) q.offer(new String[]{"err", msg == null ? "" : msg});
        }
    }

    // ---------------------------------------------------------------- the page

    private static void ensureWeb(final Session s) {
        if (s.web != null) return;
        s.ctx = new MutableContextWrapper(s.app);
        WebView w = new WebView(s.ctx);
        WebSettings ws = w.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUserAgentString(cleanUa(s.app));
        ws.setSupportMultipleWindows(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.addJavascriptInterface(new Bridge(s), "FHGate");
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String sc = u.getScheme();
                if (!"http".equals(sc) && !"https".equals(sc)) return true;
                return !siteOf(u.toString()).equals(s.site);     // stay on the site; nothing else may take the window over
            }
            @Override public void onPageStarted(WebView v, String url, Bitmap f) { s.progress = 5; }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) { s.progress = p; }
            @Override public boolean onCreateWindow(WebView v, boolean d, boolean g, android.os.Message m) { return false; }
        });
        s.web = w;
    }

    public static void attach(Session s, android.app.Activity a, android.view.ViewGroup holder) {
        if (s.web == null) return;
        s.ctx.setBaseContext(a);
        if (s.web.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) s.web.getParent()).removeView(s.web);
        holder.addView(s.web, new android.view.ViewGroup.LayoutParams(-1, -1));
    }

    public static void detach(Session s) {
        if (s.web == null) return;
        if (s.web.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) s.web.getParent()).removeView(s.web);
        s.ctx.setBaseContext(s.app);
    }

    public static void reload(final Session s) { MAIN.post(new Runnable() { public void run() { if (s.web != null) s.web.reload(); } }); }

    public static void cancel(Session s) { s.cancelled = true; s.pausedUntil = System.currentTimeMillis() + CANCEL_PAUSE; }

    // ---------------------------------------------------------------- the window

    private static void status(Session s, int phase, String text) { s.phase = phase; s.status = text; }

    private static void openWindow(Session s) {
        s.windowShown = true;
        log(s.app, "window opened for " + s.host);
        Intent i = new Intent(s.app, GateActivity.class).putExtra("site", s.site).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { s.app.startActivity(i); } catch (Exception ignored) { }
        if (!inForeground(s.app)) notice(s.app, i);
    }

    private static boolean inForeground(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> l = am.getRunningAppProcesses();
            if (l != null) for (ActivityManager.RunningAppProcessInfo p : l)
                if (p.pid == Process.myPid()) return p.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
        } catch (Exception ignored) { }
        return true;
    }

    private static void notice(Context c, Intent open) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("site_gate", "Site checks", NotificationManager.IMPORTANCE_HIGH));
            PendingIntent pi = PendingIntent.getActivity(c, 7732, open, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            nm.notify(7732, new NotificationCompat.Builder(c, "site_gate").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("A site needs a quick check").setContentText("Tap to open it so the episode can load")
                .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build());
        } catch (Exception ignored) { }
    }

    private static void clearNotice(Context c) {
        try { ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(7732); } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------- small things

    private static void main(final Runnable r) throws IOException {
        if (Looper.myLooper() == Looper.getMainLooper()) { r.run(); return; }
        final CountDownLatch l = new CountDownLatch(1);
        final Throwable[] err = new Throwable[1];
        MAIN.post(new Runnable() { public void run() { try { r.run(); } catch (Throwable t) { err[0] = t; } l.countDown(); } });
        try { if (!l.await(10, TimeUnit.SECONDS)) throw new IOException("The browser did not respond"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
        if (err[0] != null) throw new IOException("The browser could not start: " + err[0].getMessage());
    }

    private static void sleep(long ms) throws IOException {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
    }

    private static String origin(String url) {
        try { URI u = new URI(url); return u.getScheme() + "://" + u.getAuthority(); } catch (Exception e) { return url; }
    }

    private static String hostOf(String url) {
        try { String h = new URI(url).getHost(); return h == null ? url : h; } catch (Exception e) { return url; }
    }
}
