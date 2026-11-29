package com.fountainhome.streaming.download;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.fountainhome.streaming.ui.viewmodel.ContentItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import android.widget.Toast;
import com.fountainhome.streaming.service.EpisodeTracker;

/** "Download all episodes": one confirmation, one quality choice, then every episode is queued. */
public final class DownloadAll {
    private DownloadAll() {}

    public static void ask(final Context ctx, final ContentItem item, final int season, final List<Integer> episodes) {
        if (item == null || episodes == null || episodes.isEmpty()) return;
        final String type = item.mediaType;
        final int last = EpisodeTracker.lastWatched(ctx, item.id, type, season);
        final List<Integer> sorted = new ArrayList<>(episodes);
        Collections.sort(sorted);
        final List<Integer> after = new ArrayList<>();
        final List<Integer> unseen = new ArrayList<>();
        for (int e : sorted) {
            if (e > last) after.add(e);
            if (!EpisodeTracker.isWatched(ctx, item.id, type, season, e)) unseen.add(e);
        }
        final List<Integer> marked = new ArrayList<>(EpisodeTracker.bookmarked(ctx, item.id, type, season));
        marked.retainAll(sorted);
        final String[] labels = {"Next episode", "Next 5 episodes", "Next 10 episodes", "Next 25 episodes",
            "Unseen episodes (" + unseen.size() + ")", "Bookmarked episodes (" + marked.size() + ")",
            "All episodes (" + sorted.size() + ")"};
        new AlertDialog.Builder(ctx).setTitle("Download")
            .setItems(labels, (d, w) -> {
                List<Integer> pick;
                switch (w) {
                    case 0: pick = firstN(after, 1); break;
                    case 1: pick = firstN(after, 5); break;
                    case 2: pick = firstN(after, 10); break;
                    case 3: pick = firstN(after, 25); break;
                    case 4: pick = unseen; break;
                    case 5: pick = marked; break;
                    default: pick = sorted; break;
                }
                final List<Integer> todo = new ArrayList<>();
                for (int e : pick) if (!DownloadManager2.isDownloaded(ctx, item.id, type, season, e)) todo.add(e);
                if (todo.isEmpty()) {
                    Toast.makeText(ctx, "Nothing to download \u2014 already downloaded or none match", Toast.LENGTH_SHORT).show();
                    return;
                }
                QualityPicker.choose(ctx, q -> {
                    DownloadManager2.enqueueMany(ctx, item, season, todo, q);
                    Toast.makeText(ctx, todo.size() + " queued", Toast.LENGTH_SHORT).show();
                });
            }).setNegativeButton("Cancel", null).show();
    }

    private static List<Integer> firstN(List<Integer> l, int n) {
        return new ArrayList<>(l.subList(0, Math.min(n, l.size())));
    }

    /** A small text button for the season row. */
    public static TextView button(Context ctx, int accent, View.OnClickListener l) {
        TextView t = new TextView(ctx);
        t.setText("\u2B07  Download");
        float d = ctx.getResources().getDisplayMetrics().density;
        t.setPadding((int) (18 * d), (int) (9 * d), (int) (18 * d), (int) (9 * d));
        t.setTextColor(com.fountainhome.streaming.ui.theme.ThemeManager.color(ctx, com.fountainhome.streaming.R.attr.fhOnAccent));
        t.setTextSize(13);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setGravity(android.view.Gravity.CENTER);
        t.setBackgroundResource(com.fountainhome.streaming.R.drawable.bg_pill_button);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(-2, -2);
        lp.setMargins((int) (4 * d), (int) (2 * d), (int) (8 * d), (int) (2 * d));
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }
}
