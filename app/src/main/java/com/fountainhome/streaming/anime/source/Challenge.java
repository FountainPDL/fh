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

    /** Opens the check and waits (up to 4 minutes) until it is passed. */
    public static void solve(Context c, String url) throws IOException {
        if (c == null) throw new IOException("Not ready");
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IOException("Check requested on the main thread");
        synchronized (ONE_AT_A_TIME) {
            waiting = new CountDownLatch(1);
            passed = false;
            Intent i = new Intent(c, ChallengeActivity.class).putExtra("url", AnimeNet.origin(url) + "/").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { c.startActivity(i); } catch (Exception ignored) { /* the notification below still lets the person open it */ }
            notifyPerson(c, i);
            boolean finished;
            try { finished = waiting.await(4, TimeUnit.MINUTES); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Interrupted"); }
            cancelNotice(c);
            if (!finished || !passed) throw new IOException("The verification was not completed");
        }
    }

    /** Called by the check page when it is done (true) or closed early (false). */
    static void finished(Context c, String url, boolean ok, String ua) {
        if (ok) {
            SharedPreferences p = prefs(c);
            Set<String> hosts = new HashSet<>(p.getStringSet("hosts", new HashSet<String>()));
            String h = host(url);
            if (h != null) hosts.add(h);
            p.edit().putStringSet("hosts", hosts).putString("ua", ua).apply();
            try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        }
        passed = ok;
        CountDownLatch l = waiting;
        if (l != null) l.countDown();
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
