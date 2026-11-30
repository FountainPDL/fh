package com.fountainhome.streaming.service;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.download.DownloadManager2;
import com.fountainhome.streaming.ui.MainActivity;
import com.fountainhome.streaming.ui.viewmodel.ContentItem;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Every few hours: look for new episodes of your titles, tell you, and (if you turned it on) download them. */
public class ReleaseWorker extends Worker {
    private static final String CHANNEL = "new_episodes", UNIQUE = "fh_release_check";

    public ReleaseWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    public static void schedule(Context c) {
        try {
            Constraints cons = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
            PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(ReleaseWorker.class, 3, TimeUnit.HOURS).setConstraints(cons).build();
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, req);
        } catch (Throwable ignored) { }
    }

    @NonNull @Override public Result doWork() {
        Context c = getApplicationContext();
        try {
            boolean notify = AppPreferences.getNotifyEpisodes(c), auto = AppPreferences.getAutoDownloadNew(c);
            // When both are off there is nothing to do with the result, so do not spend data on it.
            if (!notify && !auto) return Result.success();
            boolean first = ReleaseTracker.lastChecked(c) == 0L;
            List<ReleaseTracker.Update> fresh = ReleaseTracker.refresh(c);
            if (first || fresh == null || fresh.isEmpty()) return Result.success();
            Map<String, ContentItem> items = new HashMap<>();
            for (ContentItem i : ReleaseTracker.libraryItems(c)) items.put(i.mediaType + ":" + i.id, i);
            int n = 0;
            for (ReleaseTracker.Update u : fresh) {
                ContentItem it = items.get(u.type + ":" + u.id);
                if (it == null) continue;
                if (auto && isWatching(c, it)) {
                    try { DownloadManager2.enqueueQuiet(c, it, u.season, u.episode); } catch (Throwable ignored) { }
                }
                if (notify) { tell(c, u, ++n, auto && isWatching(c, it)); }
            }
        } catch (Throwable t) { return Result.retry(); }
        return Result.success();
    }

    /** "Watching" = you have watched or started at least one episode of it. */
    private static boolean isWatching(Context c, ContentItem it) {
        try {
            if (EpisodeTracker.watchedCount(c, it.id, it.mediaType) > 0) return true;
            for (HistoryLog.Entry e : HistoryLog.get(c)) if (e.id == it.id && it.mediaType.equals(e.type)) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    private static void tell(Context c, ReleaseTracker.Update u, int n, boolean downloading) {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel(CHANNEL, "New episodes", NotificationManager.IMPORTANCE_DEFAULT));
        String ep = "movie".equals(u.type) ? "" : ("anime".equals(u.type) ? "Episode " + u.episode : "S" + u.season + " E" + u.episode);
        PendingIntent pi = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_play)
            .setContentTitle(u.title)
            .setContentText("New episode out: " + ep + (downloading ? " \u00B7 downloading" : ""))
            .setContentIntent(pi).setAutoCancel(true);
        nm.notify(("new:" + u.type + u.id + ":" + u.season + ":" + u.episode).hashCode(), b.build());
    }
}
