package com.fountainhome.streaming.download;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.fountainhome.streaming.service.DownloadService;
import com.fountainhome.streaming.ui.viewmodel.ContentItem;

import java.io.File;

/**
 * Entry point the UI uses for downloads. It only creates / updates the database row and
 * starts {@link DownloadService}; the service does the actual work.
 */
public class DownloadManager2 {
    private DownloadManager2() {}

    /** The folder downloads are saved in (see {@link DownloadFolder}). */
    public static File offlineRoot(Context c) {
        return DownloadFolder.resolve(c);
    }

    public static String safeName(String s) {
        String n = s == null ? "" : s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "").trim();
        if (n.length() > 60) n = n.substring(0, 60).trim();
        return n.isEmpty() ? "video" : n;
    }

    public static boolean isDownloaded(Context c, int tmdbId, String type, int season, int episode) {
        DownloadItem d = AppDatabase.get(c).downloadDao().find(tmdbId, type, norm(type, season), norm(type, episode));
        return d != null && DownloadItem.COMPLETED.equals(d.status) && d.localPath != null && new File(d.localPath).isFile();
    }

    /** Episode numbers of one season that are fully downloaded: one query for the whole list instead of one per row. Blocking. */
    public static java.util.Set<Integer> downloadedSet(Context c, int tmdbId, String type, int season) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        try {
            for (DownloadItem d : AppDatabase.get(c).downloadDao().getCompletedNow()) {
                if (d.tmdbId != tmdbId || !type.equals(d.type) || d.season != norm(type, season)) continue;
                if (d.localPath != null && new File(d.localPath).isFile()) out.add(d.episode);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** The download of one episode in any state (queued, running, paused, failed, finished), or null. Blocking. */
    public static DownloadItem any(Context c, int tmdbId, String type, int season, int episode) {
        return AppDatabase.get(c).downloadDao().find(tmdbId, type, norm(type, season), norm(type, episode));
    }

    /** Bytes written so far for a running download (partial and joined files in its folder), or 0. */
    public static long partialBytes(Context c, DownloadItem d) {
        try {
            File dir = new File(offlineRoot(c), safeName(d.title));
            String base = "movie".equals(d.type) ? safeName(d.title) : String.format("S%02dE%02d", d.season, d.episode);
            File[] fs = dir.listFiles();
            if (fs == null) return 0;
            long n = 0;
            for (File f : fs) if (f.getName().startsWith(base)) n += f.length();
            return n;
        } catch (Throwable t) { return 0; }
    }

    /** "312 MB of about 740 MB" once there is enough progress to estimate the total. */
    public static String sizeNote(Context c, DownloadItem d) {
        long n = partialBytes(c, d);
        if (n <= 0) return "";
        String a = android.text.format.Formatter.formatShortFileSize(c, n);
        if (d.progress >= 3 && d.progress < 100) return a + " of about " + android.text.format.Formatter.formatShortFileSize(c, n * 100 / d.progress);
        return a;
    }

    /** The finished download of this movie or episode, or null. */
    public static DownloadItem completed(Context c, int tmdbId, String type, int season, int episode) {
        DownloadItem d = AppDatabase.get(c).downloadDao().find(tmdbId, type, norm(type, season), norm(type, episode));
        return d != null && DownloadItem.COMPLETED.equals(d.status) && d.localPath != null && new File(d.localPath).isFile() ? d : null;
    }

    /** Queue a movie (season/episode ignored) or one episode for download. */
    public static void enqueue(Context ctx, ContentItem item, int season, int episode) {
        enqueue(ctx, item, season, episode, null);
    }

    /** quality: "best", "1080p"... or null to use the setting. */
    public static void enqueue(Context ctx, ContentItem item, int season, int episode, String quality) {
        enqueueOne(ctx, item, season, episode, quality, null, false);
    }

    /** Same, with the language (anime): "sub" or "dub"; null follows the switch on the details page. */
    public static void enqueue(Context ctx, ContentItem item, int season, int episode, String quality, String lang) {
        enqueueOne(ctx, item, season, episode, quality, lang, false);
    }

    /** Queues one episode with no messages on screen (safe from a background thread). */
    public static boolean enqueueQuiet(Context ctx, ContentItem item, int season, int episode) {
        return enqueueOne(ctx, item, season, episode, null, null, true);
    }

    /** Queues many episodes at once (one message at the end). Returns how many were newly queued. */
    public static int enqueueMany(Context ctx, ContentItem item, int season, java.util.List<Integer> episodes, String quality) {
        int n = 0;
        for (int ep : episodes) if (enqueueOne(ctx, item, season, ep, quality, null, true)) n++;
        Context app = ctx.getApplicationContext();
        Toast.makeText(app, n > 0 ? n + " episodes queued \u2014 see More \u203a Downloads" : "Nothing new to download", Toast.LENGTH_LONG).show();
        return n;
    }

    public static int enqueueMany(Context ctx, ContentItem item, int season, java.util.List<Integer> episodes, String quality, String lang) {
        int n = 0;
        for (int ep : episodes) if (enqueueOne(ctx, item, season, ep, quality, lang, true)) n++;
        Toast.makeText(ctx.getApplicationContext(), n > 0 ? n + ("dub".equals(lang) ? " dubbed" : " subbed") + " episodes queued \u2014 see More \u203a Downloads" : "Nothing new to download", Toast.LENGTH_LONG).show();
        return n;
    }

    private static boolean enqueueOne(Context ctx, ContentItem item, int season, int episode, String quality, String lang, boolean quiet) {
        Context app = ctx.getApplicationContext();
        DownloadDao dao = AppDatabase.get(app).downloadDao();
        int s = norm(item.mediaType, season), e = norm(item.mediaType, episode);

        DownloadItem d = dao.find(item.id, item.mediaType, s, e);
        if (d != null) {
            if (d.isActive()) {
                if (!quiet) Toast.makeText(app, "Already downloading", Toast.LENGTH_SHORT).show();
                return false;
            }
            if (DownloadItem.COMPLETED.equals(d.status) && d.localPath != null && new File(d.localPath).isFile()) {
                if (!quiet) Toast.makeText(app, "Already downloaded — find it under More › Offline", Toast.LENGTH_LONG).show();
                return false;
            }
        }
        boolean fresh = d == null;
        if (fresh) d = new DownloadItem();
        d.tmdbId = item.id;
        d.type = item.mediaType;
        d.season = s;
        d.episode = e;
        d.title = item.displayTitle();
        d.posterPath = item.posterPath != null ? item.posterPath : "";
        d.backdropPath = item.backdropPath != null ? item.backdropPath : "";
        d.imdbId = item.imdbId != null ? item.imdbId : "";
        d.overview = item.overview != null ? item.overview : "";
        d.rating = item.rating;
        d.status = DownloadItem.QUEUED;
        d.progress = 0;
        d.error = null;
        d.localPath = null;
        d.totalBytes = 0;
        d.addedAt = System.currentTimeMillis();
        if (fresh) d.id = (int) dao.insert(d); else dao.update(d);
        com.fountainhome.streaming.service.AppPreferences.setDlOverride(app, d.id, quality != null ? quality : "");
        com.fountainhome.streaming.service.AppPreferences.setDlLang(app, d.id, lang != null ? lang : "");

        start(app, d.id);
        if (!quiet) Toast.makeText(app, "Download started — progress is in the notification and under More › Downloads",
            Toast.LENGTH_LONG).show();
        return true;
    }

    public static void retry(Context ctx, DownloadItem d) {
        Context app = ctx.getApplicationContext();
        DownloadDao dao = AppDatabase.get(app).downloadDao();
        dao.setState(d.id, DownloadItem.QUEUED, 0, null);
        start(app, d.id);
    }

    /** Stop a running download but keep what is already downloaded. */
    public static void pause(Context ctx, DownloadItem d) {
        Context app = ctx.getApplicationContext();
        AppDatabase.get(app).downloadDao().setStatus(d.id, DownloadItem.PAUSED, null);
        Intent i = new Intent(app, DownloadService.class)
            .setAction(DownloadService.ACTION_PAUSE).putExtra(DownloadService.EXTRA_ID, d.id);
        try { app.startService(i); } catch (Exception ignored) {}
    }

    /** Continue a paused download from where it stopped. */
    public static void resume(Context ctx, DownloadItem d) {
        Context app = ctx.getApplicationContext();
        AppDatabase.get(app).downloadDao().setStatus(d.id, DownloadItem.QUEUED, null);
        start(app, d.id);
    }

    /** Removes the half-finished files of a download that never completed. */
    public static void cleanPartials(Context ctx, DownloadItem d) {
        try {
            File dir = new File(offlineRoot(ctx), safeName(d.title));
            final String base = "movie".equals(d.type) ? safeName(d.title) : String.format("S%02dE%02d", d.season, d.episode);
            File[] parts = dir.listFiles((x, n) -> n.startsWith(base + ".") && (n.endsWith(".part") || n.endsWith(".part.state")));
            if (parts != null) for (File f : parts) f.delete();
            String[] left = dir.list();
            if (left != null && left.length == 0) dir.delete();
        } catch (Throwable ignored) { }
    }

    /** Stop (if running) and remove the download together with its file. */
    public static void delete(Context ctx, DownloadItem d) {
        Context app = ctx.getApplicationContext();
        if (d.isActive()) {
            Intent i = new Intent(app, DownloadService.class)
                .setAction(DownloadService.ACTION_CANCEL).putExtra(DownloadService.EXTRA_ID, d.id);
            try { app.startService(i); } catch (Exception ignored) {}
        }
        if (d.localPath != null) {
            File f = new File(d.localPath);
            DownloadRecovery.forget(d);
            SubtitleFetcher.deleteFor(f);
            File aud = audioSidecar(f);
            if (aud != null) aud.delete();
            f.delete();
            File dir = f.getParentFile();
            if (dir != null && !dir.equals(offlineRoot(app))) {
                String[] left = dir.list();
                if (left != null && left.length == 0) dir.delete();   // tidy empty show folders
            }
        }
        if (!DownloadItem.COMPLETED.equals(d.status)) cleanPartials(app, d);
        AppDatabase.get(app).downloadDao().delete(d);
    }

    private static void start(Context app, int id) {
        Intent i = new Intent(app, DownloadService.class)
            .setAction(DownloadService.ACTION_START).putExtra(DownloadService.EXTRA_ID, id);
        ContextCompat.startForegroundService(app, i);
    }

    /** Movies have no season/episode; TV and anime do. */
    private static int norm(String type, int v) {
        return "movie".equals(type) ? 0 : v;
    }

    /** A separate sound file stored next to a video ("name.audio.ts"), or null. */
    public static File audioSidecar(File video) {
        if (video == null || video.getParentFile() == null) return null;
        String n = video.getName();
        int dot = n.lastIndexOf('.');
        String stem = dot > 0 ? n.substring(0, dot) : n;
        for (String e : new String[]{"ts", "mp4", "aac", "m4a"}) {
            File f = new File(video.getParentFile(), stem + ".audio." + e);
            if (f.isFile() && f.length() > 0) return f;
        }
        return null;
    }
}
