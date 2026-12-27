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
import com.fountainhome.streaming.service.EpisodeTracker;
import com.fountainhome.streaming.ui.theme.ThemeManager;

import java.util.ArrayList;
import java.util.List;

/** The bar at the bottom of a details page while several episodes are selected: "N selected", All, Actions (menu), Cancel. */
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
        TextView all = button(a, "All", ThemeManager.color(a, R.attr.fhAccent), dp);
        TextView actions = button(a, "Actions", ThemeManager.color(a, R.attr.fhAccent), dp);
        TextView cancel = button(a, "Cancel", ThemeManager.color(a, R.attr.fhText), dp);
        bar.addView(all); bar.addView(actions); bar.addView(cancel);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        cancel.setOnClickListener(v -> adapter.clearPicked());
        all.setOnClickListener(v -> adapter.selectAll());
        actions.setOnClickListener(v -> actions(a, adapter, item, season));
        adapter.setOnPick(() -> {
            int n = adapter.picked().size();
            count.setText(n + (n == 1 ? " episode selected" : " episodes selected"));
            bar.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        });
    }

    /** The menu for the selected episodes; only the entries that make sense for this selection are listed. */
    private static void actions(final Activity a, final EpisodeAdapter adapter, final ContentItem item, final int season) {
        final List<Integer> picked = adapter.picked();
        if (picked.isEmpty()) return;
        final android.content.Context app = a.getApplicationContext();
        new Thread(() -> {
            final List<Integer> notDone = new ArrayList<>(), hasDownload = new ArrayList<>();
            final List<Integer> unseen = new ArrayList<>(), seen = new ArrayList<>(), unmarked = new ArrayList<>(), marked = new ArrayList<>();
            for (int e : picked) {
                DownloadItem d = DownloadManager2.any(app, item.id, item.mediaType, season, e);
                boolean done = d != null && DownloadItem.COMPLETED.equals(d.status) && d.localPath != null && new java.io.File(d.localPath).isFile();
                if (!done) notDone.add(e);
                if (d != null) hasDownload.add(e);
                (EpisodeTracker.isWatched(app, item.id, item.mediaType, season, e) ? seen : unseen).add(e);
                (EpisodeTracker.isBookmarked(app, item.id, item.mediaType, season, e) ? marked : unmarked).add(e);
            }
            a.runOnUiThread(() -> {
                final List<String> names = new ArrayList<>();
                final List<Runnable> run = new ArrayList<>();
                if (!notDone.isEmpty()) {
                    names.add("Download" + (notDone.size() < picked.size() ? " (" + notDone.size() + " not yet downloaded)" : ""));
                    run.add(() -> QualityPicker.choose(a, q -> {
                        DownloadManager2.enqueueMany(a, item, season, notDone, q);
                        adapter.clearPicked();
                    }));
                }
                if (!hasDownload.isEmpty()) {
                    names.add("Delete download" + (hasDownload.size() > 1 ? "s (" + hasDownload.size() + ")" : ""));
                    run.add(() -> new androidx.appcompat.app.AlertDialog.Builder(a)
                        .setMessage("Delete " + hasDownload.size() + (hasDownload.size() == 1 ? " download" : " downloads") + " (files and unfinished ones)?")
                        .setPositiveButton("Delete", (x, y) -> new Thread(() -> {
                            for (int e : hasDownload) {
                                DownloadItem d = DownloadManager2.any(app, item.id, item.mediaType, season, e);
                                if (d != null) try { DownloadManager2.delete(app, d); } catch (Throwable ignored) { }
                            }
                            a.runOnUiThread(() -> { adapter.loadDownloads(); adapter.clearPicked(); Toast.makeText(a, "Deleted", Toast.LENGTH_SHORT).show(); });
                        }, "fh-pick-del").start())
                        .setNegativeButton("Cancel", null).show());
                }
                if (!unseen.isEmpty()) { names.add("Mark as watched"); run.add(() -> { for (int e : unseen) EpisodeTracker.setWatched(app, item.id, item.mediaType, season, e, true); adapter.refresh(); adapter.clearPicked(); }); }
                if (!seen.isEmpty()) { names.add("Mark as not watched"); run.add(() -> { for (int e : seen) EpisodeTracker.setWatched(app, item.id, item.mediaType, season, e, false); adapter.refresh(); adapter.clearPicked(); }); }
                if (!unmarked.isEmpty()) { names.add("Bookmark"); run.add(() -> { for (int e : unmarked) EpisodeTracker.toggleBookmark(app, item.id, item.mediaType, season, e); adapter.refresh(); adapter.clearPicked(); }); }
                if (!marked.isEmpty()) { names.add("Remove bookmark"); run.add(() -> { for (int e : marked) EpisodeTracker.toggleBookmark(app, item.id, item.mediaType, season, e); adapter.refresh(); adapter.clearPicked(); }); }
                names.add("Select all"); run.add(adapter::selectAll);
                names.add("Select none"); run.add(adapter::clearPicked);
                new androidx.appcompat.app.AlertDialog.Builder(a).setTitle(picked.size() + (picked.size() == 1 ? " episode" : " episodes"))
                    .setItems(names.toArray(new String[0]), (d, w) -> run.get(w).run()).show();
            });
        }, "fh-pick-menu").start();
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
