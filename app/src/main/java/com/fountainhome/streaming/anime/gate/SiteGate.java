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
    private static final long SILENT_MS = 6_000L;
    private static final long WAIT_MS = 20_000L;      // how long one request waits for a check that needs a person; the window stays and keeps trying
    private static Session active;                     // the one session whose window is open
    private static final long CHECK_MS = 4L * 60_000L;   // the window stays open for a slow pass; "Other address" / Cancel leave sooner
    private static final long TOTAL_MS = 4L * 60_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Session> SESSIONS = new HashMap<>();
    private static String cleanUa;

    private SiteGate() { }

    /** The check is waiting for a person (or for Cloudflare); the window stays open and finishes it in the background. */
    static final class Pending extends IOException { Pending(String m) { super(m); } }

    /** State of one protected site: one live page, one request at a time. */
    public static final class Session {
        final String site;
        final Context app;
        final ReentrantLock lock = new ReentrantLock();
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
        volatile boolean reloadOnAttach;
        volatile boolean skipped;
        volatile boolean watching;
        volatile long windowAt;
        volatile boolean cancelled;
        volatile long pausedUntil;

        Session(Context app, String site) { this.app = app; this.site = site; }

        public int phase() { return phase; }
        public String status() { return status; }
        public String host() { return host; }
        public int progress() { return web != null ? web.getProgress() : progress; }
        public WebView web() { return web; }
    }

    // ---------------------------------------------------------------- public helpers

    /** A new start of the app begins with no check passed and no site cookies: nothing survives the app being closed. */
    public static void reset(Context c) {
        if (com.fountainhome.streaming.service.AppPreferences.getForgetChecks(c)) wipe(c);
    }

    /** Forgets every passed check and every site cookie now. */
    public static void wipe(Context c) {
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

    /** One gate (page, cookies, passed mark) per ADDRESS: a mirror that cannot pass must not hold up the other mirrors. */
    public static String hostKey(String url) {
        try { String h = new URI(url).getHost(); if (h == null) return ""; h = h.toLowerCase(Locale.ROOT); return h.startsWith("www.") ? h.substring(4) : h; }
        catch (Exception e) { return ""; }
    }

    private static final Map<String, Long> CANCELLED = new HashMap<>();

    private static boolean cancelledRecently(String url) {
        synchronized (CANCELLED) { Long u = CANCELLED.get(siteOf(url)); return u != null && System.currentTimeMillis() < u; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    public static boolean isGated(Context c, String url) {
        String s = hostKey(url);
        return !s.isEmpty() && System.currentTimeMillis() - prefs(c).getLong("g_" + s, 0L) < GATED_FOR;
    }

    public static void markGated(Context c, String url) {
        String s = hostKey(url);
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
        String site = hostKey(url);
        Session s = SESSIONS.get(site);
        if (s == null) { s = new Session(app.getApplicationContext(), site); SESSIONS.put(site, s); }
        return s;
    }

    public static synchronized Session find(String site) { return SESSIONS.get(site); }

    private static synchronized String cleanUa(Context c) {
        if (cleanUa == null) {
            String ua;
            try { ua = WebSettings.getDefaultUserAgent(c); } catch (Exception e) { ua = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"; }
            cleanUa = ua.replace("; wv", "").replace("Version/4.0 ", "");   // what Chrome itself says; the matching client hints are set in ensureWeb
        }
        return cleanUa;
    }

    // ---------------------------------------------------------------- the transport

    /** Makes the request from inside the site's own page. Opens the window only when a person is really needed. */
    public static String fetch(Context ctx, String method, String url, Map<String, String> headers, String form) throws IOException {
        final Context app = ctx.getApplicationContext();
        final Session s = sessionFor(app, url);
        if (System.currentTimeMillis() < s.pausedUntil || cancelledRecently(url)) throw new IOException("The site check was closed — try again in a moment");
        try {
            if (!s.lock.tryLock(TOTAL_MS, TimeUnit.MILLISECONDS)) throw new IOException("The site check is busy");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
        boolean ok = false, pending = false;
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
                    if (!s.windowShown && !openWindow(s)) throw new Pending("Another check is open");
                    status(s, WAITING, "The site asked again — checking once more…");
                    continue;
                }
                throw new IOException("HTTP " + code + " for " + url);
            }
            throw new IOException("The check was passed but " + last);
        } catch (Pending e) {
            pending = true;
            log(s.app, "waiting: " + e.getMessage() + " (" + url + ")");
            throw e;
        } catch (IOException e) {
            log(s.app, "failed for " + url + ": " + e.getMessage());
            if (s.windowShown && s.phase != VERIFIED) {
                status(s, FAILED, e.getMessage() == null ? "The check did not finish" : e.getMessage());
            }
            if (!"Cancelled".equals(e.getMessage()) && !"Skipped".equals(e.getMessage())) s.pausedUntil = System.currentTimeMillis() + FAIL_PAUSE;
            throw e;
        } finally {
            if (ok && s.windowShown) { status(s, VERIFIED, "Verified"); try { CookieManager.getInstance().flush(); } catch (Exception ignored) { } }
            if (ok) { markGated(s.app, url); s.pausedUntil = 0; }
            if (s.windowShown && !pending) { s.windowShown = false; clearNotice(s.app); }
            s.lock.unlock();
        }
    }

    // ---------------------------------------------------------------- readiness

    private static void ensureReady(final Session s, final String url, int round, boolean direct) throws IOException {
        if (s.ready && round == 0 && System.currentTimeMillis() - s.readyAt < READY_FOR) return;
        s.host = hostOf(url);
        if (!s.ready && s.watching) {                      // a window for this address is already working on it
            long until = System.currentTimeMillis() + 1500L;
            while (System.currentTimeMillis() < until && !s.ready) sleep(250);
            if (s.ready) return;
            throw new Pending("The check on " + s.host + " is still waiting");
        }
        s.ready = false;
        s.cancelled = false;
        s.progress = 0;
        if (!s.windowShown) status(s, LOADING, "Opening " + s.host + "\u2026");
        final String home = direct ? url : origin(url) + "/";   // after a refusal the refused address itself is opened, so its own check shows
        main(new Runnable() { public void run() { ensureWeb(s); s.web.loadUrl(home); } });
        long start = System.currentTimeMillis();
        int good = 0;
        while (true) {
            if (s.cancelled) { s.cancelled = false; s.pausedUntil = System.currentTimeMillis() + CANCEL_PAUSE; synchronized (CANCELLED) { CANCELLED.put(siteOf(url), System.currentTimeMillis() + CANCEL_PAUSE); } throw new IOException("Cancelled"); }
            if (s.skipped) { s.skipped = false; s.pausedUntil = System.currentTimeMillis() + 5 * 60_000L; throw new IOException("Skipped"); }
            long now = System.currentTimeMillis();
            if (s.windowShown && now - s.windowAt > WAIT_MS) throw new Pending("The check on " + s.host + " is still waiting");
            if (now - start > CHECK_MS) throw new IOException("The check did not finish on " + s.host);
            sleep(s.windowShown ? 1000 : 500);
            // a page nobody can see may never finish (no window, nothing drawn): after a few seconds the window opens whatever the state is
            if (!s.windowShown && System.currentTimeMillis() - start > SILENT_MS && !openWindow(s)) throw new Pending("Another check is open");
            JSONObject st = readState(s);
            if (st == null) continue;
            boolean[] c = classify(st);
            if (c[0]) {
                good = 0;
                if (!s.windowShown && c[1] && !openWindow(s)) throw new Pending("Another check is open");
                status(s, c[1] ? TAP : WAITING, c[1] ? "Tap the box if it shows" : "Waiting for the check to finish\u2026");
                continue;
            }
            if ("complete".equals(st.optString("r")) && st.optInt("n") > 40) {
                if (++good >= 2) break;
            } else good = 0;
            if (s.phase != TAP) status(s, LOADING, "Loading " + s.host + "\u2026");
        }
        s.ready = true;
        s.readyAt = System.currentTimeMillis();
    }

    /** {checking, human}: what the page in the gate says about itself. */
    private static boolean[] classify(JSONObject st) {
        String text = (st.optString("t") + " " + st.optString("x")).toLowerCase(Locale.ROOT);
        int len = st.optInt("n");
        boolean human = st.optBoolean("i") || text.contains("verify you are human") || text.contains("verify you are a human") || text.contains("not a robot");
        boolean checking = human || text.contains("just a moment") || text.contains("checking your browser") || text.contains("ddos-guard")
            || text.contains("attention required") || text.contains("security verification") || text.contains("verifying you are human")
            || text.contains("verifying...") || text.contains("security service to protect") || text.contains("security check") || text.contains("one more step")
            || text.contains("enable javascript and cookies") || text.contains("checking if the site connection")
            || text.contains("redirecting") || text.contains("please wait");
        return new boolean[]{checking, human};
    }

    private static final String STATE_JS = "(function(){try{var b=document.body?(document.body.innerText||''):'';"
        + "var i=!!document.querySelector('iframe[src*=\"challenges.cloudflare\"],iframe[src*=\"turnstile\"],.cf-turnstile,#challenge-stage,#cf-challenge-running,#challenge-form');"
        + "return JSON.stringify({t:document.title||'',x:b.substring(0,700),n:b.length,r:document.readyState,i:i,o:location.origin});}catch(e){return '';}})()";

    /**
     * What the page says about itself WITHOUT running any script in it: title, address and load progress come from the WebView itself.
     * (Injecting script into a page while its bot check runs is one of the things such checks notice.)
     */
    private static JSONObject readState(final Session s) {
        final JSONObject[] out = new JSONObject[1];
        final CountDownLatch l = new CountDownLatch(1);
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    if (s.web != null) {
                        String url = s.web.getUrl() == null ? "" : s.web.getUrl();
                        boolean http = url.startsWith("http");
                        JSONObject o = new JSONObject();
                        o.put("t", s.web.getTitle() == null ? "" : s.web.getTitle());
                        o.put("x", "");
                        o.put("n", http && s.web.getProgress() >= 100 ? 100 : 0);
                        o.put("r", http && s.web.getProgress() >= 100 ? "complete" : "loading");
                        o.put("i", false);
                        o.put("o", http ? origin(url) : "");
                        out[0] = o;
                    }
                } catch (Exception ignored) { }
                l.countDown();
            }
        });
        try { if (!l.await(3, TimeUnit.SECONDS)) return null; } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        return out[0];
    }

    private static JSONObject evalJson(final Session s, final String script) {
        final String[] out = new String[1];
        final CountDownLatch l = new CountDownLatch(1);
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    if (s.web == null) { l.countDown(); return; }
                    s.web.evaluateJavascript(script, new android.webkit.ValueCallback<String>() {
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
        final int id;
        synchronized (s) { id = s.nextId++; }
        JSONObject h = new JSONObject();
        try {
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) {
                String k = e.getKey().toLowerCase(Locale.ROOT);
                if (k.equals("user-agent") || k.equals("referer") || k.equals("cookie") || k.equals("origin") || k.equals("host")) continue;
                h.put(e.getKey(), e.getValue());
            }
            if (form != null && !h.has("Content-Type")) h.put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        } catch (Exception ignored) { }
        // no script bridge is added to the page (sites look for one); the answer is left in a page variable and read back by polling
        final String js = "(function(){window.__fh=window.__fh||{};var o={method:" + JSONObject.quote(method) + ",credentials:'include',headers:" + h.toString() + "};"
            + (form != null ? "o.body=" + JSONObject.quote(form) + ";" : "")
            + "fetch(" + JSONObject.quote(url) + ",o).then(function(r){return r.text().then(function(t){window.__fh[" + id + "]={s:r.status,t:t};});})"
            + ".catch(function(e){window.__fh[" + id + "]={e:String(e)};});})()";
        final String read = "(function(){var r=window.__fh&&window.__fh[" + id + "];if(!r)return '';delete window.__fh[" + id + "];return JSON.stringify(r);})()";
        final Session fs = s;
        main(new Runnable() { public void run() { fs.web.evaluateJavascript(js, null); } });
        long end = System.currentTimeMillis() + 60_000L;
        while (System.currentTimeMillis() < end) {
            sleep(250);
            JSONObject r = evalJson(s, read);
            if (r == null) continue;
            if (r.has("e")) throw new IOException("The page could not reach " + hostOf(url) + " (" + r.optString("e") + ")");
            return new String[]{String.valueOf(r.optInt("s")), r.optString("t")};
        }
        throw new IOException("The site did not answer in time");
    }

    // ---------------------------------------------------------------- the page

    /** A plain WebView, set up the way the first (working) check was: default identity, no script bridge, no custom clients. */
    private static void ensureWeb(final Session s) {
        if (s.web != null) return;
        s.ctx = new MutableContextWrapper(s.app);
        WebView w = new WebView(s.ctx);
        WebSettings ws = w.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        looksLikeChrome(s, w, ws);
        // Android WebView adds "X-Requested-With: <this app's package>" to its requests; Cloudflare's Turnstile fails whenever it is present
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(ws, java.util.Collections.<String>emptySet());
        } catch (Throwable ignored) { }
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient());
        s.web = w;
    }

    private static final String CHROME_SHIM = "if(!window.chrome){window.chrome={runtime:{},app:{isInstalled:false},loadTimes:function(){return {};},csi:function(){return {};}};}";

    /**
     * Cloudflare treats an embedded WebView differently from Chrome (the "wv" tag, the "Android WebView" client-hint brand, no window.chrome),
     * and its check then never completes. Make the gate's page say what Chrome says, all of it consistently.
     */
    private static void looksLikeChrome(Session s, WebView w, WebSettings ws) {
        try {
            String ua = cleanUa(s.app);
            ws.setUserAgentString(ua);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Chrome/((\\d+)[\\d.]*)").matcher(ua);
            if (m.find() && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) {
                String full = m.group(1), major = m.group(2);
                java.util.List<androidx.webkit.UserAgentMetadata.BrandVersion> brands = new java.util.ArrayList<>();
                brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(major).setFullVersion(full).build());
                brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(major).setFullVersion(full).build());
                brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Not_A Brand").setMajorVersion("99").setFullVersion("99.0.0.0").build());
                androidx.webkit.UserAgentMetadata md = new androidx.webkit.UserAgentMetadata.Builder()
                    .setBrandVersionList(brands).setFullVersion(full).setPlatform("Android").setMobile(true).build();
                androidx.webkit.WebSettingsCompat.setUserAgentMetadata(ws, md);
            }
        } catch (Throwable ignored) { }
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, CHROME_SHIM, java.util.Collections.singleton("*"));
        } catch (Throwable ignored) { }
    }

    public static void attach(Session s, android.app.Activity a, android.view.ViewGroup holder) {
        if (s.web == null) return;
        s.ctx.setBaseContext(a);
        if (s.web.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) s.web.getParent()).removeView(s.web);
        holder.addView(s.web, new android.view.ViewGroup.LayoutParams(-1, -1));
        if (s.reloadOnAttach) { s.reloadOnAttach = false; s.web.reload(); }   // a check begun out of sight is restarted in view
    }

    public static void detach(Session s) {
        if (s.web == null) return;
        if (s.web.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) s.web.getParent()).removeView(s.web);
        s.ctx.setBaseContext(s.app);
    }

    public static void reload(final Session s) { MAIN.post(new Runnable() { public void run() { if (s.web != null) s.web.reload(); } }); }

    /** "Other address": give up on this address only, so the next mirror is tried. */
    public static void skip(Session s) { s.skipped = true; }

    public static void cancel(Session s) { s.cancelled = true; s.pausedUntil = System.currentTimeMillis() + CANCEL_PAUSE; }

    // ---------------------------------------------------------------- the window

    private static void status(Session s, int phase, String text) { s.phase = phase; s.status = text; }

    /** Opens the check window. Only one window at a time: false when another address already has one open. */
    private static boolean openWindow(Session s) {
        synchronized (SiteGate.class) {
            if (active != null && active != s && active.windowShown && active.phase != VERIFIED && active.phase != FAILED && active.phase != CLOSED) return false;
            active = s;
        }
        s.windowShown = true;
        status(s, WAITING, "Waiting for the check to finish\u2026");   // never open on a stale "closed"/"verified" state of an earlier window
        s.windowAt = System.currentTimeMillis();
        s.reloadOnAttach = true;
        log(s.app, "window opened for " + s.host);
        Intent i = new Intent(s.app, GateActivity.class).putExtra("site", s.site).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { s.app.startActivity(i); } catch (Exception ignored) { }
        if (!inForeground(s.app)) notice(s.app, i);
        watch(s);
        return true;
    }

    /** Keeps working on an open check after the request that started it has stopped waiting: a late pass makes the address ready and closes the window. */
    private static void watch(final Session s) {
        if (s.watching) return;
        s.watching = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    int good = 0;
                    long end = System.currentTimeMillis() + TOTAL_MS;
                    while (System.currentTimeMillis() < end && !s.cancelled && !s.skipped) {
                        sleep(1500);
                        if (s.ready) break;
                        JSONObject st = readState(s);
                        if (st == null) continue;
                        boolean[] c = classify(st);
                        if (c[0]) { good = 0; status(s, c[1] ? TAP : WAITING, c[1] ? "Tap the box if it shows" : "Waiting for the check to finish\u2026"); continue; }
                        if ("complete".equals(st.optString("r")) && st.optInt("n") > 40) { if (++good >= 2) { s.ready = true; s.readyAt = System.currentTimeMillis(); break; } } else good = 0;
                    }
                    if (s.ready) {
                        markGated(s.app, "https://" + s.site + "/");
                        status(s, VERIFIED, "Verified");
                        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
                        log(s.app, "check passed late on " + s.host);
                    }
                } catch (Throwable ignored) {
                } finally {
                    s.watching = false;
                    s.windowShown = false;
                    clearNotice(s.app);
                }
            }
        }, "fh-gate-watch").start();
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
