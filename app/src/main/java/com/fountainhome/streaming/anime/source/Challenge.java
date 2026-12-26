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
 * The site check ("prove you are human") for AnimePahe, and only for AnimePahe (its own hosts and its Kwik player).
 *
 * How it works:
 *  1. A request that comes back as a check page asks for a check (solve). One window opens for everybody who is waiting.
 *  2. The window is a real browser page locked to AnimePahe's own addresses: anything that sends it elsewhere
 *     (the ad / news sites the mirrors sometimes bounce to) is blocked and remembered, and pop-ups never open.
 *  3. When the check is passed the browser's cookies and identity are kept and every later request to the site uses them.
 *  4. If the site still refuses the app's own request, the same locked browser loads the address in the background and
 *     the page it ends on is read back.
 * Turned off in Settings: no window ever opens, a check page is simply an error.
 * Blocking: call from a worker thread, never the main thread.
 */
public final class Challenge {
    private Challenge() {}

    private static final String PREFS = "site_check";

    // ------------------------------------------------------------ which sites, and the setting

    /** True for the hosts this check is used for. */
    public static boolean covers(String url) {
        String h = host(url);
        if (h == null) return false;
        h = h.toLowerCase(Locale.ROOT);
        return h.contains("animepahe") || h.startsWith("kwik.") || h.contains(".kwik.");
    }

    public static boolean enabled(Context c) { return c != null && AppPreferences.getSiteCheck(c); }

    /** True when the answer is a "prove you are human" page and not a real answer. */
    public static boolean isBlocked(int code, String mitigated, String body) {
        if (code != 403 && code != 503 && code != 429) return false;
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
    private static final Map<String, Long> CANCELLED = new ConcurrentHashMap<>(); // host -> when the person closed the window

    /**
     * Asks for the check and waits (up to 4 minutes). since = when the request that got blocked began.
     * No window opens when: the check is off, the site was passed after the request began, it was passed in the last
     * 2 minutes (the request is then retried through the background browser), or the window was closed in the last 90 s.
     */
    public static void solve(Context c, String url, long since) throws IOException {
        if (c == null) throw new IOException("Not ready");
        if (!covers(url)) throw new IOException("This site asked for a check, which is only used for AnimePahe");
        if (!enabled(c)) throw new IOException("AnimePahe asked for a check, and the site check is turned off in Settings");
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
            if (active == null) { active = new Check(); opener = true; }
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
    static void finished(Context c, String url, boolean ok, String ua, String why) {
        String h = host(url);
        if (ok) {
            prefs(c).edit().putBoolean("passed", true).putString("ua", ua).apply();
            if (h != null) PASSED.put(h, System.currentTimeMillis());
            try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        } else if (h != null && why == null) CANCELLED.put(h, System.currentTimeMillis());
        Check ch;
        synchronized (LOCK) { ch = active; active = null; }
        if (ch != null) { ch.ok = ok; ch.why = why; ch.done.countDown(); }
        try { ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(7731); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------ fetching through the browser

    private static final Semaphore BROWSER = new Semaphore(1);

    /**
     * For a request the site keeps refusing even after the check (or answers with a page only a browser follows):
     * load the address in a background browser locked to the site, wait until it ends on a real page, and read the page
     * (the text of a JSON answer, or the page's HTML). Blocking; GET only.
     */
    public static String fetchViaBrowser(final Context c, final String url, final Map<String, String> headers) throws IOException {
        if (c == null) throw new IOException("Not ready");
        if (!covers(url)) throw new IOException("The browser route is only used for AnimePahe");
        if (!enabled(c)) throw new IOException("The site check is turned off in Settings");
        final Handler main = new Handler(Looper.getMainLooper());
        final String[] out = new String[1];
        final String[] foreign = new String[1];
        final CountDownLatch done = new CountDownLatch(1);
        try { if (!BROWSER.tryAcquire(60, TimeUnit.SECONDS)) throw new IOException("Browser busy"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
        final android.webkit.WebView[] holder = new android.webkit.WebView[1];
        try {
            main.post(new Runnable() {
                @android.annotation.SuppressLint("SetJavaScriptEnabled")
                @Override public void run() {
                    try {
                        final android.webkit.WebView w = new android.webkit.WebView(c.getApplicationContext());
                        holder[0] = w;
                        android.webkit.WebSettings s = w.getSettings();
                        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
                        s.setSupportMultipleWindows(false); s.setJavaScriptCanOpenWindowsAutomatically(false);
                        s.setUserAgentString(userAgentFor(c, url, cleanUa(s.getUserAgentString())));
                        CookieManager.getInstance().setAcceptCookie(true);
                        w.setWebViewClient(new android.webkit.WebViewClient() {
                            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest r) {
                                String u = r.getUrl().toString();
                                if (r.isForMainFrame() && !covers(u)) { foreign[0] = host(u); done.countDown(); return true; }
                                return false;
                            }
                        });
                        java.util.Map<String, String> h = new java.util.HashMap<>();
                        if (headers != null && headers.get("Referer") != null) h.put("Referer", headers.get("Referer"));
                        w.loadUrl(url, h);
                        final long t0 = System.currentTimeMillis();
                        main.postDelayed(new Runnable() {
                            @Override public void run() {
                                if (out[0] != null || holder[0] == null || foreign[0] != null) return;
                                if (System.currentTimeMillis() - t0 > 30000L) { done.countDown(); return; }
                                if (!covers(String.valueOf(w.getUrl()))) { foreign[0] = host(String.valueOf(w.getUrl())); done.countDown(); return; }
                                w.evaluateJavascript("(function(){var t=(document.title||''), b=document.body?document.body.innerText:'';"
                                    + "if(!document.body)return null;"
                                    + "var pre=document.body.children.length==1&&document.body.firstElementChild.tagName=='PRE';"
                                    + "return JSON.stringify({pre:pre,title:t,text:b.substring(0,600),len:b.trim().length,html:pre?b:document.documentElement.outerHTML});})()",
                                    new android.webkit.ValueCallback<String>() {
                                        @Override public void onReceiveValue(String v) {
                                            if (v == null || "null".equals(v) || w.getProgress() < 100 || out[0] != null) return;
                                            try {
                                                String json = new com.google.gson.Gson().fromJson(v, String.class);
                                                org.json.JSONObject o = new org.json.JSONObject(json);
                                                boolean pre = o.optBoolean("pre");
                                                if (!pre && (o.optString("title").trim().isEmpty() || o.optInt("len") < 40
                                                    || looksLikeCheck(o.optString("title") + " " + o.optString("text")))) return;   // not the real page yet
                                                out[0] = o.optString("html");
                                                done.countDown();
                                            } catch (Exception ignored) { }
                                        }
                                    });
                                main.postDelayed(this, 800);
                            }
                        }, 1200);
                    } catch (Throwable t) { done.countDown(); }
                }
            });
            try { done.await(40, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        } finally {
            main.post(new Runnable() { @Override public void run() { try { if (holder[0] != null) { holder[0].stopLoading(); holder[0].destroy(); holder[0] = null; } } catch (Throwable ignored) { } } });
            BROWSER.release();
        }
        if (foreign[0] != null) throw new IOException("AnimePahe sent the browser to " + foreign[0] + " (blocked)");
        if (out[0] == null) throw new IOException("The site did not answer in the browser either");
        return out[0];
    }

    private static void notifyPerson(Context c, Intent open) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("site_check", "Verification", NotificationManager.IMPORTANCE_HIGH));
            PendingIntent pi = PendingIntent.getActivity(c, 7731, open, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            nm.notify(7731, new NotificationCompat.Builder(c, "site_check").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("AnimePahe needs a quick check").setContentText("Tap to finish the check so the episode can load")
                .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build());
        } catch (Exception ignored) { }
    }
}
