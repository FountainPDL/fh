package com.fountainhome.streaming.download;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.ui.viewmodel.ContentItem;
import com.fountainhome.streaming.ui.adapter.EpisodeAdapter;
import com.fountainhome.streaming.ui.theme.ThemeManager;

import java.util.ArrayList;
import java.util.List;

/** The bar at the bottom of a details page while several episodes are selected: "N selected", Download, Cancel. */
public final class PickBar {
    private PickBar() {}
    private static final String TAG = "pickbar";

    public static void attach(final Activity a, final EpisodeAdapter adapter, final ContentItem item, final int season) {
        final ViewGroup root = a.findViewById(android.R.id.content);
        if (root == null || item == null) return;
        View old = root.findViewWithTag(TAG);
        if (old != null) root.removeView(old);
        final float dp = a.getResources().getDisplayMetrics().density;
        final LinearLayout bar = new LinearLayout(a);
        bar.setTag(TAG);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(ThemeManager.color(a, R.attr.fhSurfaceAlt));
        bar.setPadding((int) (16 * dp), 0, (int) (8 * dp), 0);
        bar.setElevation(8 * dp);
        bar.setClickable(true);
        bar.setVisibility(View.GONE);
        final TextView count = new TextView(a);
        count.setTextColor(ThemeManager.color(a, R.attr.fhText));
        count.setTextSize(14);
        count.setTypeface(null, android.graphics.Typeface.BOLD);
        bar.addView(count, new LinearLayout.LayoutParams(0, (int) (52 * dp), 1f));
        TextView dl = button(a, "Download", ThemeManager.color(a, R.attr.fhAccent), dp);
        TextView cancel = button(a, "Cancel", ThemeManager.color(a, R.attr.fhText), dp);
        bar.addView(dl); bar.addView(cancel);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        cancel.setOnClickListener(v -> adapter.clearPicked());
        dl.setOnClickListener(v -> {
            final List<Integer> todo = new ArrayList<>();
            for (int e : adapter.picked()) if (!DownloadManager2.isDownloaded(a, item.id, item.mediaType, season, e)) todo.add(e);
            if (todo.isEmpty()) { Toast.makeText(a, "Nothing to download \u2014 already downloaded", Toast.LENGTH_SHORT).show(); return; }
            QualityPicker.choose(a, q -> {
                DownloadManager2.enqueueMany(a, item, season, todo, q);
                Toast.makeText(a, todo.size() + " queued", Toast.LENGTH_SHORT).show();
                adapter.clearPicked();
            });
        });
        adapter.setOnPick(() -> {
            int n = adapter.picked().size();
            count.setText(n + (n == 1 ? " episode selected" : " episodes selected"));
            bar.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        });
    }

    private static TextView button(Activity a, String t, int color, float dp) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(14);
        v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setGravity(Gravity.CENTER);
        v.setPadding((int) (14 * dp), 0, (int) (14 * dp), 0);
        v.setLayoutParams(new LinearLayout.LayoutParams(-2, (int) (52 * dp)));
        return v;
    }
}
