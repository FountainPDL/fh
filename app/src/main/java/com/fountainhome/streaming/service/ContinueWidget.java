package com.fountainhome.streaming.service;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.widget.RemoteViews;

import com.bumptech.glide.Glide;
import com.fountainhome.streaming.R;
import com.fountainhome.streaming.ui.MainActivity;

import java.util.List;

/** Home-screen widget: the last thing you watched, one tap to open the app. Private titles are never logged, so never shown. */
public class ContinueWidget extends AppWidgetProvider {

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { refresh(c); }

    /** Redraws every placed widget. Safe to call from any thread. */
    public static void refresh(final Context ctx) {
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                AppWidgetManager m = AppWidgetManager.getInstance(c);
                int[] ids = m.getAppWidgetIds(new ComponentName(c, ContinueWidget.class));
                if (ids == null || ids.length == 0) return;
                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_continue);
                List<HistoryLog.Entry> h = HistoryLog.get(c);
                if (h.isEmpty()) {
                    v.setTextViewText(R.id.widget_title, "Nothing yet");
                    v.setTextViewText(R.id.widget_sub, "Watch something and it shows up here");
                    v.setImageViewResource(R.id.widget_poster, R.mipmap.ic_launcher);
                } else {
                    HistoryLog.Entry e = h.get(0);
                    v.setTextViewText(R.id.widget_title, e.title != null ? e.title : "");
                    v.setTextViewText(R.id.widget_sub, "movie".equals(e.type) ? "Movie" : "anime".equals(e.type) ? "Episode " + e.episode : "S" + e.season + " E" + e.episode);
                    try {
                        Bitmap bm = Glide.with(c).asBitmap().load(OfflineStore.image(c, e.poster, "w185")).submit(192, 288).get();
                        if (bm != null) v.setImageViewBitmap(R.id.widget_poster, bm);
                    } catch (Throwable ignored) { v.setImageViewResource(R.id.widget_poster, R.mipmap.ic_launcher); }
                }
                PendingIntent pi = PendingIntent.getActivity(c, 1, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                v.setOnClickPendingIntent(R.id.widget_root, pi);
                m.updateAppWidget(ids, v);
            } catch (Throwable ignored) { }
        }, "fh-widget").start();
    }
}
