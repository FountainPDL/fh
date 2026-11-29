package com.fountainhome.streaming.ui;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.player.OfflinePlayerActivity;
import com.fountainhome.streaming.service.EpisodeTracker;
import com.fountainhome.streaming.service.LocalLibrary;
import com.fountainhome.streaming.service.WatchProgress;
import com.fountainhome.streaming.ui.theme.ThemeManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Local source. Without an extra it lists the titles you added from your phone; with EXTRA_ID it shows
 * the episodes of one title. Everything plays in the Fountain player with the same tracking as other titles.
 */
public class LocalActivity extends BaseActivity {
    public static final String EXTRA_ID = "local_id";

    private LinearLayout body;
    private TextView titleView;
    private int entryId = 0;
    private float dp;

    private final ActivityResultLauncher<Uri> folderPicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> { if (uri != null) addFolder(uri); });
    private final ActivityResultLauncher<String[]> filePicker =
        registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> { if (uris != null && !uris.isEmpty()) askFiles(uris); });

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        dp = getResources().getDisplayMetrics().density;
        entryId = getIntent().getIntExtra(EXTRA_ID, 0);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.color(this, R.attr.fhBg));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(ThemeManager.color(this, R.attr.fhSurface));
        TextView back = text("←", 22, R.attr.fhText, true);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(px(52), px(56)));
        titleView = text("Local", 20, R.attr.fhText, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(bar);
        ScrollView sv = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, px(24));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
    }

    @Override protected void onResume() { super.onResume(); render(); }

    private int px(int v) { return (int) (v * dp); }

    private TextView text(String s, int sp, int attr, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(ThemeManager.color(this, attr));
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    private View row(String l1, String l2, View.OnClickListener tap, View.OnLongClickListener hold) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(px(16), px(12), px(16), px(12));
        TextView a = text(l1, 15, R.attr.fhText, true);
        a.setMaxLines(2);
        a.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(a);
        if (l2 != null && !l2.isEmpty()) r.addView(text(l2, 12, R.attr.fhTextDim, false));
        r.setBackgroundResource(android.R.drawable.list_selector_background);
        if (tap != null) r.setOnClickListener(tap);
        if (hold != null) r.setOnLongClickListener(hold);
        return r;
    }

    private TextView button(String label, View.OnClickListener l) {
        TextView t = text(label, 14, R.attr.fhOnAccent, true);
        t.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(px(22));
        g.setColor(ThemeManager.color(this, R.attr.fhAccent));
        t.setBackground(g);
        t.setOnClickListener(l);
        return t;
    }

    private void render() {
        body.removeAllViews();
        if (entryId != 0) renderEntry(); else renderList();
    }

    // ---------------------------------------------------------------- list of titles

    private void renderList() {
        titleView.setText("Local");
        LinearLayout btns = new LinearLayout(this);
        btns.setPadding(px(12), px(12), px(12), px(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(44), 1f);
        lp.setMargins(px(4), 0, px(4), 0);
        btns.addView(button("Add folder", v -> folderPicker.launch(null)), lp);
        btns.addView(button("Add files", v -> filePicker.launch(new String[]{"video/*", "application/octet-stream"})), lp);
        body.addView(btns);
        TextView hint = text("Pick a folder to add a show, anime or movie collection (a folder of folders adds one title per sub-folder), or pick video files. Episodes are worked out from the file names.", 12, R.attr.fhTextFaint, false);
        hint.setPadding(px(16), px(8), px(16), px(8));
        body.addView(hint);
        List<LocalLibrary.Entry> all = LocalLibrary.all(this);
        if (all.isEmpty()) {
            TextView e = text("Nothing added yet.", 14, R.attr.fhTextFaint, false);
            e.setGravity(Gravity.CENTER);
            e.setPadding(px(32), px(40), px(32), px(40));
            body.addView(e);
            return;
        }
        for (final LocalLibrary.Entry e : all) {
            EpisodeTracker.Summary sm = EpisodeTracker.summary(this, e.id, "local", e.videos.size());
            String info = kindName(e.kind) + "  ·  " + e.videos.size() + (e.videos.size() == 1 ? " video" : " videos");
            if (e.videos.size() > 1) info += "  ·  " + sm.watched + " watched";
            body.addView(row(e.title, info, v -> {
                Intent i = new Intent(this, LocalActivity.class);
                i.putExtra(EXTRA_ID, e.id);
                startActivity(i);
            }, v -> { entryMenu(e); return true; }));
        }
    }

    private static String kindName(String k) { return "movie".equals(k) ? "Movie" : "anime".equals(k) ? "Anime" : "TV show"; }

    private void entryMenu(final LocalLibrary.Entry e) {
        String[] o = {"Rename", "Type: " + kindName(e.kind) + " (change)", "Rescan folder", "Remove from Local"};
        new AlertDialog.Builder(this).setTitle(e.title).setItems(o, (d, w) -> {
            if (w == 0) rename(e);
            else if (w == 1) pickKind(e);
            else if (w == 2) rescan(e);
            else new AlertDialog.Builder(this).setTitle("Remove \"" + e.title + "\"?").setMessage("Your video files are not touched.")
                .setPositiveButton("Remove", (x, y) -> { LocalLibrary.remove(this, e.id); render(); if (entryId == e.id) finish(); })
                .setNegativeButton("Cancel", null).show();
        }).show();
    }

    private void rename(final LocalLibrary.Entry e) {
        final EditText et = new EditText(this);
        et.setText(e.title);
        new AlertDialog.Builder(this).setTitle("Rename").setView(et).setPositiveButton("Save", (d, w) -> {
            String v = et.getText().toString().trim();
            if (!v.isEmpty()) { e.title = v; LocalLibrary.save(this, e); render(); }
        }).setNegativeButton("Cancel", null).show();
    }

    private void pickKind(final LocalLibrary.Entry e) {
        final String[] kinds = {"movie", "tv", "anime"};
        new AlertDialog.Builder(this).setTitle("Type").setItems(new String[]{"Movie", "TV show", "Anime"}, (d, w) -> {
            e.kind = kinds[w]; LocalLibrary.save(this, e); render();
        }).show();
    }

    private void rescan(final LocalLibrary.Entry e) {
        if (e.source == null) { Toast.makeText(this, "This title was added from files, so there is no folder to rescan", Toast.LENGTH_LONG).show(); return; }
        final Context app = getApplicationContext();
        Toast.makeText(this, "Scanning…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            LocalLibrary.rescan(app, e);
            runOnUiThread(() -> { if (!isDestroyed()) render(); });
        }, "fh-local-scan").start();
    }

    private void addFolder(final Uri tree) {
        final Context app = getApplicationContext();
        Toast.makeText(this, "Scanning…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final List<LocalLibrary.Entry> made = LocalLibrary.addFolder(app, tree);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                Toast.makeText(this, made.isEmpty() ? "No videos found in that folder" : made.size() + (made.size() == 1 ? " title added" : " titles added"), Toast.LENGTH_LONG).show();
                render();
            });
        }, "fh-local-scan").start();
    }

    private void askFiles(final List<Uri> uris) {
        if (uris.size() == 1) { addFiles(uris, false, null); return; }
        new AlertDialog.Builder(this).setTitle(uris.size() + " files picked")
            .setItems(new String[]{"Add as one show (episodes)", "Add each as its own movie"}, (d, w) -> {
                if (w == 0) {
                    final EditText et = new EditText(this);
                    et.setText(LocalLibrary.niceName(String.valueOf(uris.get(0).getLastPathSegment())));
                    new AlertDialog.Builder(this).setTitle("Name").setView(et)
                        .setPositiveButton("Add", (x, y) -> addFiles(uris, true, et.getText().toString().trim()))
                        .setNegativeButton("Cancel", null).show();
                } else addFiles(uris, false, null);
            }).show();
    }

    private void addFiles(final List<Uri> uris, final boolean one, final String name) {
        final Context app = getApplicationContext();
        new Thread(() -> {
            final List<LocalLibrary.Entry> made = LocalLibrary.addFiles(app, uris, one, name);
            runOnUiThread(() -> { if (!isDestroyed()) { Toast.makeText(this, made.size() + " added", Toast.LENGTH_SHORT).show(); render(); } });
        }, "fh-local-add").start();
    }

    // ---------------------------------------------------------------- one title

    private void renderEntry() {
        final LocalLibrary.Entry e = LocalLibrary.get(this, entryId);
        if (e == null) { finish(); return; }
        titleView.setText(e.title);
        final int n = e.videos.size();
        EpisodeTracker.Summary sm = EpisodeTracker.summary(this, e.id, "local", n);
        TextView info = text(kindName(e.kind) + "  ·  " + n + (n == 1 ? " video" : " videos") + (n > 1 ? "\n" + sm.text() : ""), 13, R.attr.fhTextDim, false);
        info.setPadding(px(16), px(12), px(16), px(8));
        info.setOnLongClickListener(v -> { entryMenu(e); return true; });
        body.addView(info);

        // continue from where you left off (first unfinished episode)
        int next = 0;
        for (int i = 0; i < n; i++) if (!EpisodeTracker.isWatched(this, e.id, "local", 1, i + 1)) { next = i; break; }
        final int start = next;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(46));
        lp.setMargins(px(16), px(4), px(16), px(8));
        body.addView(button(n == 1 ? "▶  Play" : "▶  Play " + label(e, start), v -> play(e, start)), lp);

        for (int i = 0; i < n; i++) {
            final int idx = i;
            LocalLibrary.Video v = e.videos.get(i);
            boolean seen = EpisodeTracker.isWatched(this, e.id, "local", 1, i + 1);
            long pos = WatchProgress.get(this, e.id, "local", 1, i + 1);
            String l1 = (seen ? "✓ " : "") + label(e, i);
            String l2 = v.name + (pos > 5000 && !seen ? "  ·  resume at " + clock(pos) : "") + (v.size > 0 ? "  ·  " + size(v.size) : "");
            body.addView(row(l1, l2, x -> play(e, idx), x -> { episodeMenu(e, idx); return true; }));
        }
    }

    private static String label(LocalLibrary.Entry e, int i) {
        LocalLibrary.Video v = e.videos.get(i);
        if (e.videos.size() == 1 || "movie".equals(e.kind)) return LocalLibrary.niceName(v.name);
        boolean multiSeason = false;
        for (LocalLibrary.Video x : e.videos) if (x.season != e.videos.get(0).season) multiSeason = true;
        return multiSeason ? "S" + v.season + " E" + v.episode : "Episode " + v.episode;
    }

    private static String clock(long ms) {
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec) : String.format(Locale.US, "%d:%02d", m, sec);
    }

    private static String size(long b) {
        if (b >= 1L << 30) return String.format(Locale.US, "%.1f GB", b / (double) (1L << 30));
        return Math.max(1, b >> 20) + " MB";
    }

    private void episodeMenu(final LocalLibrary.Entry e, final int idx) {
        final boolean seen = EpisodeTracker.isWatched(this, e.id, "local", 1, idx + 1);
        new AlertDialog.Builder(this).setTitle(label(e, idx))
            .setItems(new String[]{seen ? "Mark as not watched" : "Mark as watched", "Mark previous as watched"}, (d, w) -> {
                if (w == 0) EpisodeTracker.setWatched(this, e.id, "local", 1, idx + 1, !seen);
                else EpisodeTracker.setWatchedUpTo(this, e.id, "local", 1, idx);
                render();
            }).show();
    }

    private void play(LocalLibrary.Entry e, int idx) {
        int n = e.videos.size();
        String[] uris = new String[n], names = new String[n];
        for (int i = 0; i < n; i++) { uris[i] = e.videos.get(i).uri; names[i] = label(e, i); }
        Intent i = new Intent(this, OfflinePlayerActivity.class);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_KIND, "local");
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_ANIME_ID, e.id);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_TITLE, e.title);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_EPISODE, idx + 1);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_TOTAL, n);
        i.putExtra(OfflinePlayerActivity.EXTRA_LOCAL_URIS, uris);
        i.putExtra(OfflinePlayerActivity.EXTRA_LOCAL_NAMES, names);
        startActivity(i);
    }
}
