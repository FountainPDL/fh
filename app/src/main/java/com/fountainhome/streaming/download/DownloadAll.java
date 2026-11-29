package com.fountainhome.streaming.download;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.fountainhome.streaming.ui.viewmodel.ContentItem;

import java.util.List;

/** "Download all episodes": one confirmation, one quality choice, then every episode is queued. */
public final class DownloadAll {
    private DownloadAll() {}

    public static void ask(final Context ctx, final ContentItem item, final int season, final List<Integer> episodes) {
        if (item == null || episodes == null || episodes.isEmpty()) return;
        new AlertDialog.Builder(ctx).setTitle("Download all episodes?")
            .setMessage(episodes.size() + " episodes will be queued. They download a few at a time (see Settings > Simultaneous downloads) and can be paused.")
            .setPositiveButton("Continue", (d, w) -> QualityPicker.choose(ctx, q -> DownloadManager2.enqueueMany(ctx, item, season, episodes, q)))
            .setNegativeButton("Cancel", null).show();
    }

    /** A small text button for the season row. */
    public static TextView button(Context ctx, int accent, View.OnClickListener l) {
        TextView t = new TextView(ctx);
        t.setText("\u2B07 Download all");
        t.setPadding(28, 14, 28, 14);
        t.setTextColor(accent);
        t.setTextSize(13);
        t.setOnClickListener(l);
        return t;
    }
}
