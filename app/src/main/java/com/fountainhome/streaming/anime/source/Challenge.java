package com.fountainhome.streaming.anime.source;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Looper;
import android.webkit.CookieManager;

import androidx.core.app.NotificationCompat;

import java.io.IOException;
import java.net.URI;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Sites that ask the person to prove they are human (Cloudflare and similar).
 * A real browser page opens (ChallengeActivity), the person completes the check, and the pass (the browser's cookies and
 * identity) is then used by every request to that site. Blocking: call from a worker thread, never the main thread.
 */
public final class Challenge {
    private Challenge() {}

    private static final String PREFS = "site_check";
    private static final Object ONE_AT_A_TIME = new Object();
    private static volatile CountDownLatch waiting;
    private static volatile boolean passed;

    /** True when the answer is a "prove you are human" page and not a real answer. */
    public static boolean isBlocked(int code, String mitigated, String body) {
        if (code != 403 && code != 503 && code != 429) return false;
        if (mitigated != null && mitigated.toLowerCase().contains("challenge")) return true;
        String b = body == null ? "" : body.substring(0, Math.min(body.length(), 6000)).toLowerCase();
        return b.contains("just a moment") || b.contains("cf-chl") || b.contains("challenge-platform") || b.contains("attention required")
            || b.contains("checking your browser") || b.contains("ddos-guard") || b.contains("enable javascript and cookies");
    }

    private static String host(String url) {
        try { return new URI(url).getHost(); } catch (Exception e) { return null; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** The browser identity to use for a site that was checked (the check is tied to it), or the default. */
    public static String userAgentFor(Context c, String url, String fallback) {
        if (c == null) return fallback;
        String h = host(url);
        if (h == null) return fallback;
        Set<String> known = prefs(c).getStringSet("hosts", new HashSet<String>());
        String ua = prefs(c).getString("ua", null);
        return known.contains(h) && ua != null ? ua : fallback;
    }

    /** The cookies the browser holds for this address, for a site that was checked. */
    public static String cookiesFor(Context c, String url) {
        if (c == null) return null;
        String h = host(url);
        if (h == null || !prefs(c).getStringSet("hosts", new HashSet<String>()).contains(h)) return null;
        try { String ck = CookieManager.getInstance().getCookie(url); return ck == null || ck.isEmpty() ? null : ck; }
        catch (Exception e) { return null; }
    }

    /** One open check that every waiting request shares. */
    private static final class Check {
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean ok;
    }

    private static final Object LOCK = new Object();
    private static Check active;                                              // the check that is on screen right now, if any
    private static final java.util.Map<String, Long> PASSED = new java.util.concurrent.ConcurrentHashMap<>();   // host -> when it was last passed
    private static volatile long cancelledAt;

    /**
     * Asks for the check and waits (up to 4 minutes). since = when the request that got blocked began:
     * if the site was passed after that, the request just needs to be repeated, so no new window opens.
     * Many requests can be blocked at once; they all wait for the same window.
     */
    public static void solve(Context c, String url, long since) throws IOException {
        if (c == null) throw new IOException("Not ready");
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IOException("Check requested on the main thread");
        String h = host(url);
        final Check mine;
        boolean opener = false;
        synchronized (LOCK) {
            Long p = h == null ? null : PASSED.get(h);
            if (p != null && p >= since) return;
            if (p != null && System.currentTimeMillis() - p < 120_000L) return;   // just passed and still refused: do not reopen the window in a loop, the hidden browser route takes over
            if (System.currentTimeMillis() - cancelledAt < 90_000L) throw new IOException("The verification was cancelled");
            if (active == null) { active = new Check(); opener = true; }
            mine = active;
        }
        if (opener) {
            forgetPass(url);                                                       // the pass we hold is not accepted (or there is none): start from a clean one
            Intent i = new Intent(c, ChallengeActivity.class).putExtra("url", AnimeNet.origin(url) + "/")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try { c.startActivity(i); } catch (Exception ignored) { /* the notification below still lets the person open it */ }
            notifyPerson(c, i);
        }
        boolean finished;
        try { finished = mine.done.await(4, TimeUnit.MINUTES); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
        if (!finished || !mine.ok) throw new IOException("The verification was not completed");
    }

    /** Removes the site's pass cookie so the next check page shows a real check instead of closing at once on an old pass. */
    private static void forgetPass(String url) {
        try {
            CookieManager cm = CookieManager.getInstance();
            String h = host(url);
            cm.setCookie(url, "cf_clearance=; Max-Age=0; Path=/");
            if (h != null) cm.setCookie(url, "cf_clearance=; Max-Age=0; Path=/; Domain=" + h);
            cm.flush();
        } catch (Exception ignored) { }
    }

    /** Called by the check page when it is done (true) or closed early (false). */
    static void finished(Context c, String url, boolean ok, String ua) {
        if (ok) {
            SharedPreferences p = prefs(c);
            Set<String> hosts = new HashSet<>(p.getStringSet("hosts", new HashSet<String>()));
            String h = host(url);
            if (h != null) { hosts.add(h); PASSED.put(h, System.currentTimeMillis()); }
            p.edit().putStringSet("hosts", hosts).putString("ua", ua).apply();
            try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        } else cancelledAt = System.currentTimeMillis();
        Check ch;
        synchronized (LOCK) { ch = active; active = null; }
        if (ch != null) { ch.ok = ok; ch.done.countDown(); }
        cancelNotice(c);
    }

    // ------------------------------------------------------------ fetching through the browser

    private static final java.util.concurrent.Semaphore BROWSER = new java.util.concurrent.Semaphore(2);

    /**
     * For a site that keeps refusing the app's own requests even after the check: load the address in a hidden browser
     * (which the site already trusts) and read the page text back. Blocking; GET only.
     */
    public static String fetchViaBrowser(final Context c, final String url, final java.util.Map<String, String> headers) throws IOException {
        if (c == null) throw new IOException("Not ready");
        final android.os.Handler main = new android.os.Handler(Looper.getMainLooper());
        final String[] out = new String[1];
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
                        s.setUserAgentString(userAgentFor(c, url, cleanUa(s.getUserAgentString())));
                        CookieManager.getInstance().setAcceptCookie(true);
                        w.setWebViewClient(new android.webkit.WebViewClient());
                        java.util.Map<String, String> h = new java.util.HashMap<>();
                        if (headers != null && headers.get("Referer") != null) h.put("Referer", headers.get("Referer"));
                        w.loadUrl(url, h);
                        final long t0 = System.currentTimeMillis();
                        main.postDelayed(new Runnable() {
                            @Override public void run() {
                                if (out[0] != null || holder[0] == null) return;
                                if (System.currentTimeMillis() - t0 > 30000L) { done.countDown(); return; }
                                w.evaluateJavascript("(function(){var t=(document.title||'').toLowerCase(), b=document.body?document.body.innerText:'';"
                                    + "if(!document.body||t.indexOf('just a moment')>=0||t.indexOf('attention required')>=0||t.indexOf('redirecting')>=0||b.indexOf('Checking your browser')>=0)return null;"
                                    + "var h=document.documentElement.outerHTML.toLowerCase();"
                                    + "var pre=document.body.children.length==1&&document.body.firstElementChild.tagName=='PRE';"
                                    + "if(!pre&&(!(document.title||'').trim()||h.indexOf('challenge-platform')>=0||h.indexOf('cf-turnstile')>=0||h.indexOf('ddos-guard')>=0||b.trim().length<40))return null;"
                                    + "return pre?document.body.innerText:document.documentElement.outerHTML;})()", new android.webkit.ValueCallback<String>() {
                                    @Override public void onReceiveValue(String v) {
                                        if (v != null && !"null".equals(v) && v.length() > 4 && w.getProgress() >= 100) {
                                            try { out[0] = new com.google.gson.Gson().fromJson(v, String.class); } catch (Exception e) { out[0] = null; }
                                            if (out[0] != null) { done.countDown(); return; }
                                        }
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
        if (out[0] == null) throw new IOException("The site did not answer in the browser either");
        return out[0];
    }

    /** The WebView identity without the "wv" marker that makes sites treat it as an embedded browser. */
    static String cleanUa(String ua) {
        return ua == null ? null : ua.replace("; wv", "").replace("Version/4.0 ", "");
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

    private static void cancelNotice(Context c) {
        try { ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(7731); } catch (Exception ignored) { }
    }
}
