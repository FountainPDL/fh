package com.fountainhome.streaming.service;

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
import com.fountainhome.streaming.ui.MainActivity;

import java.util.concurrent.TimeUnit;

/** Every few hours, even when the app is closed: look for a new release and put a notification up for it (once per version). */
public class UpdateWorker extends Worker {
    private static final String CHANNEL = "app_update", UNIQUE = "fh_update_check";
    public static final String EXTRA = "fh_update";

    public UpdateWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    public static void schedule(Context c) {
        try {
            Constraints cons = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
            PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(UpdateWorker.class, 4, TimeUnit.HOURS).setConstraints(cons).build();
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, req);
        } catch (Throwable ignored) { }
    }

    @NonNull @Override public Result doWork() {
        Context c = getApplicationContext();
        try {
            UpdateChecker.Result r = UpdateChecker.fetch();
            android.content.SharedPreferences p = c.getSharedPreferences("fh_update", 0);
            if (!r.newer || r.tag.equals(p.getString("notified", "")) || r.tag.equals(p.getString("skip", ""))) return Result.success();
            if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return Result.success();
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new android.app.NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT));
            Intent open = new Intent(c, MainActivity.class).putExtra(EXTRA, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, 7, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String v = r.tag.replaceFirst("^[vV]", "");
            nm.notify(7001, new NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_play)
                .setContentTitle("Fountain Home " + v + " is available")
                .setContentText("Tap to update. You have " + com.fountainhome.streaming.BuildConfig.VERSION_NAME + ".")
                .setContentIntent(pi).setAutoCancel(true).build());
            p.edit().putString("notified", r.tag).apply();
        } catch (java.io.IOException e) { return Result.retry(); }
        catch (Throwable t) { return Result.success(); }
        return Result.success();
    }
}
