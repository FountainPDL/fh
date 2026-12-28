package com.fountainhome.streaming.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.fountainhome.streaming.anime.AniListClient;
import com.fountainhome.streaming.download.AppDatabase;
import com.fountainhome.streaming.download.DownloadDao;
import com.fountainhome.streaming.download.DownloadItem;
import com.fountainhome.streaming.download.DownloadManager2;
import com.fountainhome.streaming.download.HlsDownloader;
import com.fountainhome.streaming.download.Mp4Converter;
import com.fountainhome.streaming.download.StreamResolver;
import com.fountainhome.streaming.ui.MainActivity;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

/**
 * Foreground service that works through the download queue, one video at a time:
 *   1. find the real stream URL on each server in turn (StreamResolver),
 *   2. download it into the Offline folder (HlsDownloader),
 *   3. record progress / result in the database so the Downloads and Offline pages update live.
 */
public class DownloadService extends Service {
    public static final String ACTION_START = "com.fountainhome.streaming.DL_START";
    public static final String ACTION_CANCEL = "com.fountainhome.streaming.DL_CANCEL";
    public static final String ACTION_PAUSE = "com.fountainhome.streaming.DL_PAUSE";
    public static final String EXTRA_ID = "id";

    private static final String CHANNEL = "fh_downloads";
    private static final int FG_ID = 4242;
    private static final int RESOLVE_TIMEOUT_MS = 15000;
    private static final int MAX_SERVERS = 8;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Up to MAX_THREADS downloads can exist; how many actually run at once is the "Simultaneous downloads" setting. */
    private static final int MAX_THREADS = 6;
    private final ExecutorService worker = Executors.newFixedThreadPool(MAX_THREADS);
    private final Object gate = new Object();
    private int running = 0;
    private final java.util.Map<Integer, StreamResolver> resolvers = new ConcurrentHashMap<>();
    private final java.util.Map<Integer, Long> lastNotif = new ConcurrentHashMap<>();
    private final Set<Integer> cancelled = ConcurrentHashMap.newKeySet();
    /** Downloads the user paused by hand (they stay paused until resumed). */
    private final Set<Integer> paused = ConcurrentHashMap.newKeySet();
    /** Downloads that have a worker thread right now (running, queued, or waiting for the network). */
    private final Set<Integer> live = ConcurrentHashMap.newKeySet();
    private static final int R_DONE = 0, R_PAUSED = 1, R_WAIT = 2;

    private static final class StopException extends IOException { StopException() { super("Stopped"); } }
    private static final class NetException extends IOException { NetException(String m) { super(m); } }
    private OkHttpClient http;
    private volatile int pending = 0;                       // main thread only

    @Override public void onCreate() {
        super.onCreate();
        http = new OkHttpClient.Builder()
            .dns(com.fountainhome.streaming.SafeDns.INSTANCE)
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true).followSslRedirects(true).build();
        createChannel();
        startFg(progressNotif("Fountain Home", "Preparing download…", -1));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) { maybeStop(); return START_NOT_STICKY; }
        final int id = intent.getIntExtra(EXTRA_ID, -1);
        if (ACTION_CANCEL.equals(intent.getAction())) {
            cancelled.add(id);
            main.post(() -> { StreamResolver r = resolvers.get(id); if (r != null) r.cancel(); });
            synchronized (gate) { gate.notifyAll(); }
            if (!live.contains(id)) {                                          // paused or stale: nothing is running to do it
                pending++;
                worker.execute(() -> { dropQueued(id); main.post(() -> { pending--; maybeStop(); }); });
            }
            maybeStop();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(intent.getAction())) {
            paused.add(id);
            main.post(() -> { StreamResolver r = resolvers.get(id); if (r != null) r.cancel(); });
            synchronized (gate) { gate.notifyAll(); }
            maybeStop();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(intent.getAction()) && id >= 0) {
            cancelled.remove(id);
            paused.remove(id);
            if (!live.add(id)) return START_NOT_STICKY;   // already has a worker: it simply carries on
            pending++;
            worker.execute(() -> {
                try { runJob(id); }
                catch (Throwable t) { safeFail(id, "Unexpected error: " + t.getMessage()); }
                finally {
                    live.remove(id);
                    main.post(() -> { pending--; maybeStop(); });
                }
            });
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        worker.shutdownNow();
        main.post(() -> { for (StreamResolver r : resolvers.values()) r.cancel(); });
        super.onDestroy();
    }

    @Nullable @Override public IBinder onBind(Intent i) { return null; }

    // ------------------------------------------------------------------ the job

    /** Waits (state stays "queued") until fewer than the allowed number of downloads are running. */
    private boolean acquireSlot(int id) throws InterruptedException {
        synchronized (gate) {
            while (true) {
                if (cancelled.contains(id) || paused.contains(id)) return false;
                int limit = Math.max(1, Math.min(MAX_THREADS, AppPreferences.getParallelDownloads(this)));
                if (running < limit) { running++; updateSummary(); return true; }
                gate.wait(2000);
            }
        }
    }

    private void releaseSlot() {
        synchronized (gate) { running--; gate.notifyAll(); }
        updateSummary();
    }

    private void dropQueued(int id) {
        try {
            DownloadDao dao = AppDatabase.get(this).downloadDao();
            DownloadItem it = dao.byId(id);
            if (it != null) dropCancelled(dao, it);
        } catch (Throwable ignored) { }
    }

    /** The one foreground notification just says how many are going. */
    private void updateSummary() {
        final int n, waiting;
        synchronized (gate) { n = running; }
        waiting = Math.max(0, pending - n);
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(FG_ID,
                progressNotif("Fountain Home downloads",
                    n + (n == 1 ? " download" : " downloads") + " running" + (waiting > 0 ? ", " + waiting + " waiting" : ""), -1));
        } catch (Throwable ignored) { }
    }

    /** Runs one download to the end, pausing (and later resuming by itself) whenever the network drops. */
    private void runJob(int id) throws InterruptedException {
        final DownloadDao dao = AppDatabase.get(this).downloadDao();
        try {
            DownloadItem cur = dao.byId(id);
            if (cur != null && DownloadItem.PAUSED.equals(cur.status)) dao.setStatus(id, DownloadItem.QUEUED, null);
        } catch (Throwable ignored) { }
        int attempts = 0;
        while (true) {
            boolean got = false;
            int res;
            try {
                got = acquireSlot(id);
                if (!got) {
                    if (cancelled.contains(id)) dropQueued(id);
                    else { dao.setStatus(id, DownloadItem.PAUSED, null); postPaused(dao.byId(id), null); }
                    return;
                }
                res = process(id);
            } finally {
                if (got) releaseSlot();
            }
            if (res == R_DONE) return;
            if (res == R_PAUSED && paused.contains(id)) return;           // paused by hand: stays paused
            // Waiting for the network (or a short hiccup): continue by itself when it is back.
            if (networkOk()) attempts++;
            if (attempts > 40) { safeFail(id, "The connection kept failing. Tap resume to try again."); return; }
            final long delay = networkOk() ? Math.min(30000L, 4000L * attempts) : 1500L;
            long until = System.currentTimeMillis() + delay;
            while (true) {
                if (cancelled.contains(id)) { dropQueued(id); return; }
                if (paused.contains(id)) { dao.setStatus(id, DownloadItem.PAUSED, null); postPaused(dao.byId(id), null); return; }
                if (networkOk() && System.currentTimeMillis() >= until) break;
                synchronized (gate) { gate.wait(1000); }
            }
            dao.setStatus(id, DownloadItem.QUEUED, null);
        }
    }

    private boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable t) { return true; }
    }

    private boolean networkOk() {
        return online() && (!AppPreferences.getWifiOnly(this) || onUnmeteredNetwork());
    }

    private void cancelNotif(int id) {
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(30000 + id); } catch (Throwable ignored) { }
        lastNotif.remove(id);
    }

    /** -1 = carry on; otherwise the result to return because the user cancelled or paused. */
    private int stop(DownloadDao dao, DownloadItem it) {
        if (cancelled.contains(it.id)) { dropCancelled(dao, it); return R_DONE; }
        if (paused.contains(it.id)) { dao.setStatus(it.id, DownloadItem.PAUSED, null); postPaused(dao.byId(it.id), null); return R_PAUSED; }
        return -1;
    }

    private int autoPause(DownloadDao dao, DownloadItem it, String why) {
        dao.setStatus(it.id, DownloadItem.PAUSED, why);
        postPaused(dao.byId(it.id), why);
        return R_WAIT;
    }

    private int failOrWait(DownloadDao dao, DownloadItem it, String why) {
        if (!networkOk()) return autoPause(dao, it, online() ? "Waiting for Wi-Fi" : "Waiting for network");
        fail(dao, it, why);
        return R_DONE;
    }

    private static boolean looksLikeNetwork(IOException e) {
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketException
            || e instanceof java.net.SocketTimeoutException || e instanceof javax.net.ssl.SSLException
            || e instanceof java.io.EOFException) return true;
        String m = e.getMessage() == null ? "" : e.getMessage().toLowerCase(java.util.Locale.ROOT);
        return m.contains("timeout") || m.contains("timed out") || m.contains("unexpected end") || m.contains("connection")
            || m.contains("http 5") || m.contains("http 429") || m.contains("unable to resolve") || m.contains("stream was reset");
    }

    private int process(int id) {
        final DownloadDao dao = AppDatabase.get(this).downloadDao();
        final DownloadItem it = dao.byId(id);
        if (it == null) return R_DONE;
        int sc = stop(dao, it);
        if (sc >= 0) return sc;

        if (!networkOk()) return autoPause(dao, it, AppPreferences.getWifiOnly(this) && online() ? "Waiting for Wi-Fi" : "Waiting for network");
        final String label = label(it);
        SourceHealth.setDownloadSource(this, id, null);
        dao.setState(id, DownloadItem.RESOLVING, it.progress, null);
        notifyProgress(id, label, "Finding a download link\u2026", -1, true);

        String lastError = "No downloadable link was found on any server";
        // Anime: ask the anime sites for a direct stream first (no embed page, no ads, real quality choice).
        if ("anime".equals(it.type)) {
            try {
                notifyProgress(id, label, "Finding this episode\u2026", -1, true);
                com.fountainhome.streaming.anime.source.AnimeLookup.Ref ref =
                    com.fountainhome.streaming.anime.source.AnimeLookup.recall(this, it.tmdbId, it.title);
                com.fountainhome.streaming.anime.source.AnimeLookup.Result r =
                    com.fountainhome.streaming.anime.source.AnimeLookup.stream(this, ref, Math.max(1, it.episode),
                        "dub".equals(AppPreferences.effectiveLang(this, id)), AppPreferences.effectiveQuality(this, id), null, false);
                SourceHealth.setDownloadSource(this, id, r.site + (r.serverLabel != null && !r.serverLabel.isEmpty() ? " " + r.serverLabel : "")
                    + (r.labels.size() > 1 ? "  (offered: " + android.text.TextUtils.join(", ", r.labels) + ")" : ""));
                StreamResolver.Found direct = new StreamResolver.Found();
                direct.url = r.stream.url;
                direct.headers.putAll(r.stream.headers);
                direct.subs.addAll(r.stream.subs);
                sc = stop(dao, it);
                if (sc >= 0) return sc;
                if (attempt(dao, it, id, label, direct)) return R_DONE;
            } catch (IOException e) {
                sc = stop(dao, it);
                if (sc >= 0) return sc;
                if (e instanceof StopException) return R_PAUSED;
                if (e instanceof NetException) return autoPause(dao, it, "Waiting for network");
                lastError = e.getMessage() != null ? e.getMessage() : lastError;
            }
        }

        if ("anime".equals(it.type)) return failOrWait(dao, it, lastError);

        List<SourceGenerator.Source> embeds = embedUrls(it);
        if (embeds.isEmpty()) return failOrWait(dao, it, lastError.startsWith("No downloadable") ? "No servers available for this title" : lastError);

        int tried = 0;
        for (SourceGenerator.Source embedSrc : embeds) {
            final String embed = embedSrc.url;
            sc = stop(dao, it);
            if (sc >= 0) return sc;
            if (!networkOk()) return autoPause(dao, it, "Waiting for network");
            if (++tried > MAX_SERVERS) break;
            SourceHealth.setDownloadSource(this, id, embedSrc.label);
            notifyProgress(id, label, "Checking server " + tried + " of " + Math.min(embeds.size(), MAX_SERVERS) + "\u2026", -1, true);

            StreamResolver.Found found = resolveBlocking(id, embed);
            sc = stop(dao, it);
            if (sc >= 0) return sc;
            if (found == null) { SourceHealth.bad(this, embed); continue; }
            SourceHealth.good(this, embed);

            try {
                if (attempt(dao, it, id, label, found)) return R_DONE;
            } catch (IOException e) {
                sc = stop(dao, it);
                if (sc >= 0) return sc;
                if (e instanceof StopException) return R_PAUSED;
                if (e instanceof NetException) return autoPause(dao, it, "Waiting for network");
                lastError = e.getMessage() != null ? e.getMessage() : "Download failed";
                // try the next server
            }
        }
        return failOrWait(dao, it, lastError);
    }

    /** Downloads one resolved stream, converts it, fetches subtitles and records the result. Returns true when done. */
    private boolean attempt(final DownloadDao dao, final DownloadItem it, final int id, final String label,
                            final StreamResolver.Found found) throws IOException {
        dao.setState(id, DownloadItem.DOWNLOADING, it.progress, null);
        final String[] qualityNote = new String[1];
        File dir = new File(DownloadManager2.offlineRoot(this), DownloadManager2.safeName(it.title));
        String base = "movie".equals(it.type)
            ? DownloadManager2.safeName(it.title)
            : String.format("S%02dE%02d", it.season, it.episode);
        File out;
        HlsDownloader.AUDIO_LANG.set("anime".equals(it.type) ? ("dub".equals(AppPreferences.effectiveLang(this, id)) ? "en" : "ja") : null);
        try {
            out = HlsDownloader.download(http, found.url, found.headers,
                AppPreferences.effectiveQuality(this, id), dir, base, new HlsDownloader.Progress() {
                    int last = -1;
                    @Override public void onInfo(String info) { qualityNote[0] = info; notifyProgress(id, label, "Quality: " + info, -1, true); }
                    @Override public void onProgress(int pct) {
                        if (pct == last) return;
                        last = pct;
                        dao.setProgress(id, pct); it.progress = pct;
                        notifyProgress(id, label, pct + "%" + sizeSuffix(it), pct, false);
                    }
                    @Override public boolean isCancelled() { return cancelled.contains(id) || paused.contains(id); }
                });
        } catch (IOException e) {
            if (cancelled.contains(id) || paused.contains(id)) throw new StopException();
            if (!networkOk() || looksLikeNetwork(e)) throw new NetException(e.getMessage());
            throw e;
        }
        dao.setProgress(id, 100);
        // Converting is only done for the kinds of video chosen in Settings; anything else stays exactly as downloaded.
        if (AppPreferences.convertsType(this, it.type) && Mp4Converter.canConvert(out)) {
            notifyProgress(id, label, "Converting to MP4\u2026", 0, false);
            Mp4Converter.Result r = Mp4Converter.convert(out, pct -> notifyProgress(id, label, "Converting to MP4 " + pct + "%", pct, false), null, AppPreferences.getKeepOriginal(this));
            if (r.ok()) out = r.file;
            else com.fountainhome.streaming.CrashLogger.append(this, "=== NOT CONVERTED " + label + " ===\n" + r.error);
        }
        if (AppPreferences.getSubDownload(this)) {
            notifyProgress(id, label, "Getting subtitles\u2026", -1, true);
            for (int tryNo = 0; tryNo < 3; tryNo++) {
                try {
                    com.fountainhome.streaming.download.SubtitleFetcher.fetch(http, found.url, found.headers,
                        it.type, it.tmdbId, it.imdbId, it.season, it.episode, out, found.subs, AppPreferences.getSubLang(this));
                    if (com.fountainhome.streaming.download.SubtitleFetcher.find(out) != null) break;
                } catch (Throwable ignored) { }
                if (cancelled.contains(id) || paused.contains(id)) break;
                try { Thread.sleep(2500L * (tryNo + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
            if ("anime".equals(it.type) && com.fountainhome.streaming.download.SubtitleFetcher.find(out) == null) {
                try { com.fountainhome.streaming.download.SubtitleFetcher.saveAnime(http, it.title, it.episode, out, AppPreferences.getSubLang(this)); } catch (Throwable ignored) { }
            }
        }
        it.localPath = out.getAbsolutePath();
        it.totalBytes = out.length();
        it.status = DownloadItem.COMPLETED;
        it.progress = 100;
        it.error = null;
        dao.update(it);
        com.fountainhome.streaming.download.DownloadRecovery.recordDownload(it);
        cacheArtwork(it);
        notifyDone(it, label, true, qualityNote[0]);
        return true;
    }

    /** Runs the resolver on the main thread and waits for its answer on this worker thread. */
    private StreamResolver.Found resolveBlocking(final int id, String embed) {
        final StreamResolver.Found[] holder = new StreamResolver.Found[1];
        final CountDownLatch latch = new CountDownLatch(1);
        final StreamResolver r = new StreamResolver();
        main.post(() -> {
            resolvers.put(id, r);
            try {
                r.resolve(DownloadService.this, embed, RESOLVE_TIMEOUT_MS, found -> {
                    holder[0] = found;
                    latch.countDown();
                });
            } catch (Throwable t) {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(RESOLVE_TIMEOUT_MS + 5000L, TimeUnit.MILLISECONDS)) {
                main.post(r::cancel);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            main.post(r::cancel);
        }
        resolvers.remove(id);
        return holder[0];
    }

    /** All embed URLs for this item, the user's preferred server first. */
    private List<SourceGenerator.Source> embedUrls(DownloadItem it) {
        List<SourceGenerator.Source> list;
        if ("anime".equals(it.type)) {
            int mal = AniListClient.getMalIdSync(it.tmdbId);
            list = SourceGenerator.getAnimeSources(it.tmdbId, mal, Math.max(1, it.season), Math.max(1, it.episode));
        } else if ("movie".equals(it.type)) {
            list = SourceGenerator.getMovieSources(it.imdbId, it.tmdbId);
        } else {
            list = SourceGenerator.getTVSources(it.imdbId, it.tmdbId, Math.max(1, it.season), Math.max(1, it.episode));
        }
        String pref = "anime".equals(it.type) ? AppPreferences.getAnimeSource(this) : AppPreferences.getSource(this);
        return new ArrayList<>(SourceHealth.order(this, list, pref, "movie".equals(it.type) ? "movie" : "tv", it.tmdbId));
    }

    private void cacheArtwork(DownloadItem it) {
        try { OfflineStore.cacheImage(this, it.posterPath, "w342"); } catch (Exception ignored) {}
        try { OfflineStore.cacheImage(this, it.backdropPath, "w780"); } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ outcomes

    private void fail(DownloadDao dao, DownloadItem it, String why) {
        dao.setState(it.id, DownloadItem.FAILED, 0, why);
        notifyDone(it, label(it), false, why);
    }

    private void safeFail(int id, String why) {
        try {
            DownloadDao dao = AppDatabase.get(this).downloadDao();
            DownloadItem it = dao.byId(id);
            if (it != null) fail(dao, it, why);
        } catch (Throwable ignored) {}
    }

    /** User cancelled: remove the row and any partial file. */
    private void dropCancelled(DownloadDao dao, DownloadItem it) {
        DownloadItem fresh = dao.byId(it.id);
        if (fresh != null) dao.delete(fresh);
        cancelNotif(it.id);
        DownloadManager2.cleanPartials(this, it);
    }

    private void maybeStop() {
        if (pending > 0) return;
        stopForeground(true);
        stopSelf();
    }

    private boolean onUnmeteredNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            return c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Throwable t) {
            return true;
        }
    }

    // ------------------------------------------------------------------ notifications

    private static String label(DownloadItem it) {
        return "movie".equals(it.type) ? it.title : it.title + "  S" + it.season + " E" + it.episode;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Download progress and results");
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
    }

    private PendingIntent openOfflineIntent() {
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra("open_offline", true);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getActivity(this, 1, i, fl);
    }

    private PendingIntent actionIntent(String action, int id) {
        Intent i = new Intent(this, DownloadService.class).setAction(action).putExtra(EXTRA_ID, id);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        int req = id * 4 + (ACTION_PAUSE.equals(action) ? 1 : ACTION_START.equals(action) ? 2 : 3);
        return Build.VERSION.SDK_INT >= 26 ? PendingIntent.getForegroundService(this, req, i, fl)
            : PendingIntent.getService(this, req, i, fl);
    }

    /** Stays on screen while a download is paused, with buttons to continue or drop it. */
    private void postPaused(DownloadItem it, String why) {
        if (it == null) return;
        try {
            String text = (it.progress > 0 ? "Paused at " + it.progress + "%" : "Paused")
                + (why != null && !why.isEmpty() ? " \u2014 " + why : "");
            NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(label(it)).setContentText(text)
                .setOngoing(false).setOnlyAlertOnce(true).setAutoCancel(false)
                .setContentIntent(openOfflineIntent())
                .addAction(0, "Resume", actionIntent(ACTION_START, it.id))
                .addAction(0, "Cancel", actionIntent(ACTION_CANCEL, it.id));
            if (it.progress > 0) b.setProgress(100, it.progress, false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(30000 + it.id, b.build());
            lastNotif.put(it.id, System.currentTimeMillis());
        } catch (Throwable ignored) { }
    }

    private String sizeSuffix(DownloadItem d) {
        d.progress = Math.max(d.progress, 0);
        String n = DownloadManager2.sizeNote(this, d);
        return n.isEmpty() ? "" : " \u00B7 " + n;
    }
    private Notification progressNotif(String title, String text, int pct) { return progressNotif(title, text, pct, -1); }

    private Notification progressNotif(String title, String text, int pct, int id) {
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(openOfflineIntent());
        if (pct >= 0) b.setProgress(100, pct, false); else b.setProgress(0, 0, true);
        if (id >= 0) {
            b.addAction(0, "Pause", actionIntent(ACTION_PAUSE, id));
            b.addAction(0, "Cancel", actionIntent(ACTION_CANCEL, id));
        }
        return b.build();
    }

    private void startFg(Notification n) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(FG_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(FG_ID, n);
    }

    private void notifyProgress(int id, String title, String text, int pct, boolean force) {
        long now = System.currentTimeMillis();
        Long last = lastNotif.get(id);
        if (!force && last != null && now - last < 800) return;
        lastNotif.put(id, now);
        String sn = SourceHealth.downloadSource(this, id);
        if (!sn.isEmpty() && text != null && !text.startsWith(sn)) text = sn + "  \u00B7  " + text;
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(30000 + id, progressNotif(title, text, pct, id));
        } catch (Throwable ignored) {}
    }

    private void notifyDone(DownloadItem it, String title, boolean ok, String why) {
        try {
            NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(ok ? android.R.drawable.stat_sys_download_done : android.R.drawable.stat_notify_error)
                .setContentTitle(title)
                .setContentText(ok ? "Download complete" + (why != null ? " (" + why + ")" : "") + " — watch it under More › Offline" : "Download failed: " + why)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(ok ? "Download complete" : "Download failed: " + why))
                .setAutoCancel(true).setContentIntent(openOfflineIntent());
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.cancel(30000 + it.id);
            lastNotif.remove(it.id);
            nm.notify(10000 + it.id, b.build());
        } catch (Throwable ignored) {}
    }
}
