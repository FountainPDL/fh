package com.fountainhome.streaming.anime.source;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;

import androidx.core.app.NotificationCompat;

import com.fountainhome.streaming.service.AppPreferences;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * The site check ("prove you are human") for any site that asks.
 *
 * How it works:
 *  1. A request that comes back as a check page asks for a check (solve). One window opens for everybody who is waiting.
 *  2. The window is a real browser page locked to the site that asked: anything that sends it elsewhere
 *     (the ad / news sites a mirror sometimes bounces to) is blocked and remembered, and pop-ups never open.
 *  3. When the check is passed the browser's cookies and identity are kept and every later request to the site uses them.
 *  4. If the site still refuses the app's own request, a background page of the site makes the request instead (relay).
 * Turned off in Settings: no window ever opens, a check page is simply an error.
 * Relay: when the site refuses the app's own connection even after the check, the requests are made by a background page of the site (see relay).
 * Blocking: call from a worker thread, never the main thread.
 */
public final class Challenge {
    private Challenge() {}

    private static final String PREFS = "site_check";

    // ------------------------------------------------------------ which sites, and the setting

    /** True for web addresses (the check is used for any site that asks for it). */
    public static boolean covers(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://")) && host(url) != null;
    }

    /** True when both addresses belong to the same site (same last two parts of the host name). */
    static boolean sameSite(String a, String b) {
        String x = host(a), y = host(b);
        if (x == null || y == null) return false;
        return site(x).equals(site(y));
    }

    private static String site(String host) {
        // the name in front of the ending: animepahe.pw, www.animepahe.com and animepahe.si are one site (it moves between mirrors)
        String[] p = host.toLowerCase(Locale.ROOT).split("\\.");
        return p.length <= 1 ? host.toLowerCase(Locale.ROOT) : p[p.length - 2];
    }

    public static boolean enabled(Context c) { return c != null && AppPreferences.getSiteCheck(c); }

    /** True when the answer is a "prove you are human" page and not a real answer. */
    public static boolean isBlocked(int code, String mitigated, String body) {
        // 429 is "too many requests": the app waits and asks again, a check window cannot help
        if (code != 403 && code != 503 && !(code == 429 && mitigated != null)) return false;
        if (mitigated != null && mitigated.toLowerCase(Locale.ROOT).contains("challenge")) return true;
        String b = body == null ? "" : body.substring(0, Math.min(body.length(), 6000)).toLowerCase(Locale.ROOT);
        return b.contains("just a moment") || b.contains("cf-chl") || b.contains("challenge-platform") || b.contains("attention required")
            || b.contains("checking your browser") || b.contains("ddos-guard") || b.contains("enable javascript and cookies");
    }

    /** True when page text is still a check (used by the window and the background browser). */
    static boolean looksLikeCheck(String titleAndText) {
        String v = titleAndText == null ? "" : titleAndText.toLowerCase(Locale.ROOT);
        return v.contains("just a moment") || v.contains("attention required") || v.contains("checking your browser")
            || v.contains("ddos-guard") || v.contains("verify you are human") || v.contains("verifying you are human")
            || v.contains("performing security verification") || v.contains("enable javascript and cookies") || v.contains("redirecting");
    }

    static String host(String url) {
        try { return new URI(url).getHost(); } catch (Exception e) { return null; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ------------------------------------------------------------ what a passed check leaves behind

    /** The browser identity the check was passed with (the pass is tied to it), or the fallback. */
    public static String userAgentFor(Context c, String url, String fallback) {
        if (c == null || !covers(url)) return fallback;
        String ua = prefs(c).getString("ua", null);
        return ua != null && prefs(c).getBoolean("passed", false) ? ua : fallback;
    }

    /** The cookies the browser holds for this address once a check was passed. */
    public static String cookiesFor(Context c, String url) {
        if (c == null || !covers(url) || !prefs(c).getBoolean("passed", false)) return null;
        try { String ck = CookieManager.getInstance().getCookie(url); return ck == null || ck.isEmpty() ? null : ck; }
        catch (Exception e) { return null; }
    }

    /** The WebView identity without the "wv" marker that makes sites treat it as an embedded browser. */
    static String cleanUa(String ua) {
        return ua == null ? null : ua.replace("; wv", "").replace("Version/4.0 ", "");
    }

    /** Removes the site's pass cookies so the next window shows a real check instead of closing at once on an old pass. */
    private static void forgetPass(String url) {
        try {
            CookieManager cm = CookieManager.getInstance();
            String h = host(url);
            for (String name : new String[]{"cf_clearance", "__ddg1_", "__ddg2_", "__ddgid_", "__ddgmark_"}) {
                cm.setCookie(url, name + "=; Max-Age=0; Path=/");
                if (h != null) cm.setCookie(url, name + "=; Max-Age=0; Path=/; Domain=" + h);
            }
            cm.flush();
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------ asking for the check

    private static final class Check {
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean ok;
        volatile String why;
    }

    private static final Object LOCK = new Object();
    private static Check active;                                              // the window that is on screen right now, if any
    private static final Map<String, Long> PASSED = new ConcurrentHashMap<>();    // host -> when it was last passed
    private static final Map<String, java.util.List<Long>> OPENED = new ConcurrentHashMap<>();   // site name -> when windows were opened (last 10 min)
    private static final Map<String, Long> CANCELLED = new ConcurrentHashMap<>(); // host -> when the person closed the window

    /**
     * Asks for the check and waits (up to 4 minutes). since = when the request that got blocked began.
     * No window opens when: the check is off, the site was passed after the request began, it was passed in the last
     * 2 minutes (the request is then retried through the background browser), or the window was closed in the last 90 s.
     */
    public static void solve(Context c, String url, long since) throws IOException {
        if (c == null) throw new IOException("Not ready");
        if (!covers(url)) throw new IOException("This address cannot be checked");
        if (!enabled(c)) throw new IOException(host(url) + " asked for a check, and the site check is turned off in Settings");
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IOException("Check requested on the main thread");
        String h = host(url);
        final Check mine;
        boolean opener = false;
        synchronized (LOCK) {
            Long p = h == null ? null : PASSED.get(h);
            long now = System.currentTimeMillis();
            if (p != null && (p >= since || now - p < 120_000L)) return;
            Long x = h == null ? null : CANCELLED.get(h);
            if (x != null && now - x < 90_000L) throw new IOException("The verification was cancelled");
            if (active == null) {
                // a site that keeps asking although the window just passed it is not asking for a check: stop opening windows for it
                String key = site(h == null ? "" : h);
                java.util.List<Long> t = OPENED.get(key);
                if (t == null) { t = new java.util.ArrayList<>(); OPENED.put(key, t); }
                for (java.util.Iterator<Long> it = t.iterator(); it.hasNext(); ) if (now - it.next() > 600_000L) it.remove();
                if (t.size() >= 2) throw new IOException(h + " keeps refusing the app although the check window passed; try again in a few minutes");
                t.add(now);
                active = new Check(); opener = true;
            }
            mine = active;
        }
        if (opener) {
            forgetPass(url);
            Intent i = new Intent(c, ChallengeActivity.class).putExtra("url", AnimeNet.origin(url) + "/")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try { c.startActivity(i); } catch (Exception ignored) { /* the notification below still lets the person open it */ }
            notifyPerson(c, i);
        }
        boolean finished;
        try { finished = mine.done.await(4, TimeUnit.MINUTES); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
        if (!finished) throw new IOException("The verification was not completed");
        if (!mine.ok) throw new IOException(mine.why != null ? mine.why : "The verification was cancelled");
    }

    /** Called by the window when it is done (ok) or closed (not ok; why says what happened, e.g. a blocked redirect). */
    static void finished(Context c, String url, boolean ok, String ua, String why) { finished(c, url, ok, ua, why, null); }

    /** Addresses of one site that sent the check window on to another (mirrors): asked-for host -> host the page ended on. */
    private static final Map<String, String> HOP = new ConcurrentHashMap<>();

    /** Sends a request for a mirror that the check window found redirecting to the real address straight to that address. */
    public static String rewrite(String url) {
        String h = host(url);
        String to = h == null ? null : HOP.get(h);
        if (to == null || to.equals(h)) return url;
        return url.replaceFirst("^(https?://)" + java.util.regex.Pattern.quote(h), "$1" + to);
    }

    static void finished(Context c, String url, boolean ok, String ua, String why, String landedUrl) {
        String h = host(url);
        if (ok) {
            prefs(c).edit().putBoolean("passed", true).putString("ua", ua).apply();
            if (h != null) PASSED.put(h, System.currentTimeMillis());
            String lh = landedUrl == null ? null : host(landedUrl);
            if (h != null && lh != null && !lh.equals(h) && sameSite(url, landedUrl)) {
                HOP.put(h, lh);                                  // the pass belongs to the address the page ended on
                PASSED.put(lh, System.currentTimeMillis());
            }
            try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        } else if (h != null && why == null) CANCELLED.put(h, System.currentTimeMillis());
        Check ch;
        synchronized (LOCK) { ch = active; active = null; }
        if (ch != null) { ch.ok = ok; ch.why = why; ch.done.countDown(); }
        try { ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(7731); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------ asking through the browser (relay)

    /**
     * A request the site keeps refusing from the app (the pass belongs to the browser's own connection, not the app's) is
     * made by the browser instead: a background page of the site, already past the check, runs fetch() with its cookies
     * and hands back the status and the text. Same site only. Blocking; GET only.
     */
    public static String relay(final Context c, final String url, final Map<String, String> headers) throws IOException {
        if (c == null) throw new IOException("Not ready");
        if (!covers(url)) throw new IOException("This address cannot be asked through the browser");
        if (!enabled(c)) throw new IOException("The site check is turned off in Settings");
        final String origin = AnimeNet.origin(url);
        final Relay r = relayFor(c, origin);
        final int id = NEXT.incrementAndGet();
        final Answer a = new Answer();
        WAITING.put(id, a);
        try {
            if (!r.ready.await(30, TimeUnit.SECONDS)) throw new IOException("The browser page of " + host(url) + " did not load");
            if (r.failure != null) throw new IOException(r.failure);
            org.json.JSONObject h = new org.json.JSONObject();
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) {
                String k = e.getKey();
                if ("Accept".equalsIgnoreCase(k) || "X-Requested-With".equalsIgnoreCase(k) || "Accept-Language".equalsIgnoreCase(k)) {
                    try { h.put(k, e.getValue()); } catch (Exception ignored) { }
                }
            }
            final String js = "(function(u,h,id){try{fetch(u,{credentials:'include',headers:h}).then(function(x){return x.text().then(function(t){FHRelay.done(id,x.status,t);});})"
                + ".catch(function(e){FHRelay.fail(id,String(e));});}catch(e){FHRelay.fail(id,String(e));}})("
                + org.json.JSONObject.quote(url) + "," + h + "," + id + ")";
            new Handler(Looper.getMainLooper()).post(() -> { try { r.web.evaluateJavascript(js, null); } catch (Throwable t) { a.fail("browser error: " + t); } });
            r.touch();
            if (!a.done.await(40, TimeUnit.SECONDS)) throw new IOException("The browser did not answer in time");
            if (a.error != null) throw new IOException(a.error);
            if (a.status >= 200 && a.status < 300) return a.text;
            String peek = a.text == null ? "" : a.text;
            if (isBlocked(a.status, null, peek)) { PASSED.remove(host(url)); throw new IOException("The site asked for a check again"); }
            throw new IOException("HTTP " + a.status + " for " + url);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        } finally {
            WAITING.remove(id);
        }
    }

    /** True when the app's own requests to this site are refused even after the check: ask through the browser straight away. */
    public static boolean preferRelay(Context c, String url) {
        if (c == null || !covers(url) || !enabled(c)) return false;
        Long t = RELAY_ONLY.get(host(url));
        return t != null && System.currentTimeMillis() - t < 30L * 60_000L;
    }

    static void markRelayOnly(String url) { String h = host(url); if (h != null) RELAY_ONLY.put(h, System.currentTimeMillis()); }

    private static final java.util.concurrent.atomic.AtomicInteger NEXT = new java.util.concurrent.atomic.AtomicInteger();
    private static final Map<Integer, Answer> WAITING = new ConcurrentHashMap<>();
    private static final Map<String, Long> RELAY_ONLY = new ConcurrentHashMap<>();
    private static final Map<String, Relay> RELAYS = new ConcurrentHashMap<>();

    private static final class Answer {
        final CountDownLatch done = new CountDownLatch(1);
        volatile int status; volatile String text, error;
        void fail(String e) { error = e; done.countDown(); }
    }

    /** What the page's script calls back into. */
    private static final class Bridge {
        @android.webkit.JavascriptInterface public void done(int id, int status, String text) {
            Answer a = WAITING.get(id);
            if (a != null) { a.status = status; a.text = text; a.done.countDown(); }
        }
        @android.webkit.JavascriptInterface public void fail(int id, String why) {
            Answer a = WAITING.get(id);
            if (a != null) a.fail("The browser could not load it (" + why + ")");
        }
    }

    /** One background page per site, kept for a while and dropped when unused. */
    private static final class Relay {
        final CountDownLatch ready = new CountDownLatch(1);
        volatile android.webkit.WebView web;
        volatile String failure;
        volatile long used = System.currentTimeMillis();
        void touch() { used = System.currentTimeMillis(); }
    }

    private static Relay relayFor(final Context c, final String origin) {
        synchronized (RELAYS) {
            Relay r = RELAYS.get(origin);
            if (r != null && r.web != null && r.failure == null) return r;
            final Relay fresh = new Relay();
            RELAYS.put(origin, fresh);
            final Handler main = new Handler(Looper.getMainLooper());
            main.post(new Runnable() {
                @android.annotation.SuppressLint("SetJavaScriptEnabled")
                @Override public void run() {
                    try {
                        final android.webkit.WebView w = new android.webkit.WebView(c.getApplicationContext());
                        fresh.web = w;
                        android.webkit.WebSettings s = w.getSettings();
                        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
                        s.setSupportMultipleWindows(false); s.setJavaScriptCanOpenWindowsAutomatically(false);
                        s.setUserAgentString(userAgentFor(c, origin + "/", cleanUa(s.getUserAgentString())));
                        CookieManager.getInstance().setAcceptCookie(true);
                        w.addJavascriptInterface(new Bridge(), "FHRelay");
                        w.setWebViewClient(new android.webkit.WebViewClient() {
                            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest rq) {
                                return rq.isForMainFrame() && !sameSite(origin + "/", rq.getUrl().toString());
                            }
                            @Override public void onPageFinished(android.webkit.WebView v, String u) {
                                if (fresh.ready.getCount() == 0) return;
                                v.evaluateJavascript("(document.title||'')+' '+(document.body?document.body.innerText.substring(0,400):'')", val -> {
                                    if (fresh.ready.getCount() == 0) return;
                                    if (val != null && looksLikeCheck(val) && !val.toLowerCase(Locale.ROOT).contains("redirecting")) fresh.failure = "The site asked for a check again";
                                    fresh.ready.countDown();
                                });
                            }
                        });
                        w.loadUrl(origin + "/");
                        main.postDelayed(new Runnable() { @Override public void run() {
                            if (fresh.web == null) return;
                            if (System.currentTimeMillis() - fresh.used > 180_000L) {
                                synchronized (RELAYS) { if (RELAYS.get(origin) == fresh) RELAYS.remove(origin); }
                                try { w.destroy(); } catch (Throwable ignored) { }
                                fresh.web = null;
                            } else main.postDelayed(this, 30_000L);
                        } }, 60_000L);
                    } catch (Throwable t) { fresh.failure = "The browser page could not start"; fresh.ready.countDown(); }
                }
            });
            return fresh;
        }
    }

    private static void notifyPerson(Context c, Intent open) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("site_check", "Verification", NotificationManager.IMPORTANCE_HIGH));
            PendingIntent pi = PendingIntent.getActivity(c, 7731, open, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            nm.notify(7731, new NotificationCompat.Builder(c, "site_check").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("A site needs a quick check").setContentText("Tap to finish the check so the episode can load")
                .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build());
        } catch (Exception ignored) { }
    }
}
