package com.fountainhome.streaming.ui.fragment;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.bumptech.glide.Glide;
import com.fountainhome.streaming.R;
import com.fountainhome.streaming.service.EpisodeTracker;
import com.fountainhome.streaming.service.HistoryLog;
import com.fountainhome.streaming.service.LibraryManager;
import com.fountainhome.streaming.service.OfflineStore;
import com.fountainhome.streaming.service.PrivateLibrary;
import com.fountainhome.streaming.service.ReleaseTracker;
import com.fountainhome.streaming.ui.AnimeDetailActivity;
import com.fountainhome.streaming.ui.Countdown;
import com.fountainhome.streaming.ui.WatchActivity;
import com.fountainhome.streaming.ui.theme.ThemeManager;
import com.fountainhome.streaming.ui.viewmodel.ContentItem;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The Library tab: your titles (watch list, favorites, saved), Updates (new episodes of those),
 * History (what you watched) and Upcoming (what airs next, as a calendar and an agenda).
 * Long-press the "Library" title to open the private library (PIN protected, not listed anywhere else).
 */
public class LibraryFragment extends Fragment {
    private static final String[] TABS = {"Library", "Updates", "History", "Upcoming"};
    private int tab = 0;
    private String filter = "All";
    /** Unlocked state survives leaving the page (opening a title, switching tabs); it locks after 3 minutes away. */
    private static boolean privateMode = false;
    private static String privTab = "Titles";
    private static int chipX = 0;
    private static long leftAt = 0;
    /** Set by other screens (download notification, Home) to open the Library on a filter. */
    public static String pendingFilter = null;

    private void applyPending() {
        if (pendingFilter != null) { filter = pendingFilter; pendingFilter = null; tab = 0; privateMode = false; }
    }
    private int selDay = -1;            // upcoming: selected day of year, -1 = whole agenda
    private final Calendar month = Calendar.getInstance();

    private TextView title, tabViews[], note;
    private LinearLayout body;
    private ScrollView scroll;
    private boolean refreshing;
    /** Scroll position of each view (library, updates, history, upcoming, private) so nothing jumps back to the top. */
    private static final int[] SCROLL = new int[5];
    private int shownKey = -1;

    private int viewKey() { return privateMode ? 4 : tab; }

    private void keepScroll() { if (scroll != null && shownKey >= 0) SCROLL[shownKey] = scroll.getScrollY(); }

    private float dp;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inf, @Nullable ViewGroup c, @Nullable Bundle s) {
        Context ctx = requireContext();
        dp = ctx.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(col(R.attr.fhBg));

        LinearLayout bar = new LinearLayout(ctx);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(col(R.attr.fhSurface));
        bar.setPadding(px(16), 0, px(8), 0);
        title = new TextView(ctx);
        title.setTextSize(20);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(col(R.attr.fhText));
        title.setOnLongClickListener(v -> { openPrivate(); return true; });
        bar.addView(title, new LinearLayout.LayoutParams(0, px(56), 1f));
        TextView local = new TextView(ctx);
        local.setText("Local");
        local.setTextSize(13);
        local.setTypeface(null, android.graphics.Typeface.BOLD);
        local.setGravity(Gravity.CENTER);
        local.setTextColor(col(R.attr.fhAccent));
        local.setOnClickListener(v -> startActivity(new Intent(requireContext(), com.fountainhome.streaming.ui.LocalActivity.class)));
        bar.addView(local, new LinearLayout.LayoutParams(px(64), px(56)));
        TextView refresh = new TextView(ctx);
        refresh.setText("↻");
        refresh.setTextSize(22);
        refresh.setGravity(Gravity.CENTER);
        refresh.setTextColor(col(R.attr.fhText));
        refresh.setOnClickListener(v -> refreshReleases(true));
        bar.addView(refresh, new LinearLayout.LayoutParams(px(48), px(56)));
        root.addView(bar);

        LinearLayout tabs = new LinearLayout(ctx);
        tabs.setPadding(px(8), 0, px(8), 0);
        tabViews = new TextView[TABS.length];
        for (int i = 0; i < TABS.length; i++) {
            final int k = i;
            TextView t = new TextView(ctx);
            t.setText(TABS[i]);
            t.setTextSize(14);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(v -> { tab = k; privateMode = false; selDay = -1; render(); });
            tabViews[i] = t;
            tabs.addView(t, new LinearLayout.LayoutParams(0, px(44), 1f));
        }
        root.addView(tabs);

        note = new TextView(ctx);
        note.setTextSize(11);
        note.setTextColor(col(R.attr.fhTextFaint));
        note.setPadding(px(16), px(4), px(16), px(4));
        note.setVisibility(View.GONE);
        root.addView(note);

        scroll = new ScrollView(ctx);
        body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, px(24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    @Override public void onResume() {
        super.onResume();
        relockIfAway();
        applyPending();
        render();
        long last = ReleaseTracker.lastChecked(requireContext());
        if (System.currentTimeMillis() - last > 3L * 3600 * 1000) refreshReleases(false);
    }

    @Override public void onPause() {
        super.onPause();
        leftAt = System.currentTimeMillis();
        keepScroll();
    }

    @Override public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) { leftAt = System.currentTimeMillis(); keepScroll(); } else { relockIfAway(); applyPending(); render(); }
    }

    private void relockIfAway() {
        if (privateMode && System.currentTimeMillis() - leftAt > 3 * 60 * 1000L) privateMode = false;
    }

    // ---------------------------------------------------------------- helpers

    private int col(int attr) { return ThemeManager.color(requireContext(), attr); }
    private int px(int v) { return (int) (v * dp); }

    private TextView text(String s, int sizeSp, int color, boolean bold) {
        TextView t = new TextView(requireContext());
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    private void header(String s) {
        TextView t = text(s, 12, col(R.attr.fhAccent), true);
        t.setPadding(px(16), px(14), px(16), px(6));
        body.addView(t);
    }

    private void empty(String s) {
        TextView t = text(s, 14, col(R.attr.fhTextFaint), false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(32), px(48), px(32), px(48));
        body.addView(t);
    }

    /** poster + two lines of text, tappable. */
    private View row(String poster, String line1, String line2, View.OnClickListener tap, View.OnLongClickListener hold) {
        Context ctx = requireContext();
        LinearLayout r = new LinearLayout(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(16), px(6), px(16), px(6));
        ImageView im = new ImageView(ctx);
        im.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(px(6));
        g.setColor(col(R.attr.fhSurfaceAlt));
        im.setBackground(g);
        im.setClipToOutline(true);
        if (poster != null && !poster.isEmpty())
            Glide.with(this).load(OfflineStore.image(ctx, poster, "w185")).centerCrop().into(im);
        r.addView(im, new LinearLayout.LayoutParams(px(48), px(68)));
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(12), 0, 0, 0);
        TextView a = text(line1, 15, col(R.attr.fhText), true);
        a.setMaxLines(2);
        a.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(a);
        if (line2 != null && !line2.isEmpty()) col.addView(text(line2, 12, col(R.attr.fhTextDim), false));
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        r.setBackgroundResource(android.R.drawable.list_selector_background);
        if (tap != null) r.setOnClickListener(tap);
        if (hold != null) r.setOnLongClickListener(hold);
        return r;
    }

    private void open(int id, String type, String title, String poster, String backdrop, double rating) {
        Context ctx = requireContext();
        if ("local".equals(type)) {
            Intent i = new Intent(ctx, com.fountainhome.streaming.ui.LocalActivity.class);
            i.putExtra(com.fountainhome.streaming.ui.LocalActivity.EXTRA_ID, id);
            startActivity(i);
        } else if ("anime".equals(type)) {
            Intent i = new Intent(ctx, AnimeDetailActivity.class);
            i.putExtra("anime_id", id); i.putExtra("title", title);
            i.putExtra("cover", poster); i.putExtra("banner", backdrop); i.putExtra("rating", rating);
            startActivity(i);
        } else {
            Intent i = new Intent(ctx, WatchActivity.class);
            i.putExtra("type", type); i.putExtra("id", id);
            startActivity(i);
        }
    }

    private void open(ContentItem it) { open(it.id, it.mediaType, it.displayTitle(), it.posterPath, it.backdropPath, it.rating); }

    private static String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 3600) return Math.max(1, s / 60) + " min ago";
        if (s < 86400) return (s / 3600) + " h ago";
        return (s / 86400) + " d ago";
    }

    private static String dayLabel(long t) {
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        b.setTimeInMillis(t);
        if (a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return "TODAY";
        a.add(Calendar.DAY_OF_YEAR, -1);
        if (a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return "YESTERDAY";
        a.add(Calendar.DAY_OF_YEAR, 2);
        if (a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return "TOMORROW";
        return new SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault()).format(new Date(t)).toUpperCase(Locale.getDefault());
    }

    private static String typeName(String t) { return "anime".equals(t) ? "Anime" : "movie".equals(t) ? "Movie" : "local".equals(t) ? "Local" : "TV"; }

    // ---------------------------------------------------------------- rendering

    private void render() {
        if (body == null || !isAdded()) return;
        int on = col(R.attr.fhAccent), off = col(R.attr.fhTextDim);
        for (int i = 0; i < tabViews.length; i++) {
            tabViews[i].setTextColor(i == tab && !privateMode ? on : off);
            tabViews[i].setTypeface(null, i == tab && !privateMode ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }
        title.setText(privateMode ? "🔒 Private" : "Library");
        long last = ReleaseTracker.lastChecked(requireContext());
        if (tab == 1 || tab == 3) {
            note.setText(refreshing ? "Checking for new episodes…" : last == 0 ? "Not checked yet" : "Checked " + ago(last));
            note.setVisibility(View.VISIBLE);
        } else note.setVisibility(View.GONE);
        keepScroll();
        gen++;
        body.removeAllViews();
        shownKey = viewKey();
        final int y = SCROLL[shownKey];
        scroll.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                scroll.scrollTo(0, y);
                return true;
            }
        });
        if (privateMode) renderPrivate();
        else if (tab == 0) renderLibrary();
        else if (tab == 1) renderUpdates();
        else if (tab == 2) renderHistory();
        else renderUpcoming();
    }

    // ---- Library

    private void renderLibrary() {
        final Context c = requireContext();
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(c);
        chips.setPadding(px(12), px(8), px(12), px(4));
        for (final String f : new String[]{"All", "Watch list", "Favorites", "Downloaded", "Saved", "Anime", "Movies", "TV"}) {
            TextView t = text(f, 13, f.equals(filter) ? col(R.attr.fhOnAccent) : col(R.attr.fhText), false);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(px(18));
            g.setColor(f.equals(filter) ? col(R.attr.fhAccent) : col(R.attr.fhSurfaceAlt));
            t.setBackground(g);
            t.setPadding(px(14), px(7), px(14), px(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(px(4), 0, px(4), 0);
            t.setOnClickListener(v -> { filter = f; render(); });
            chips.addView(t, lp);
        }
        hs.addView(chips);
        body.addView(hs);
        // the row is rebuilt on every tap; put it back where the user had scrolled it
        hs.setOnScrollChangeListener((v, x, y, ox, oy) -> chipX = x);
        final HorizontalScrollView hsf = hs;
        hs.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                hsf.getViewTreeObserver().removeOnPreDrawListener(this);
                hsf.scrollTo(chipX, 0);
                return true;
            }
        });

        if ("Downloaded".equals(filter)) { renderDownloaded(c, false); return; }
        // everything below reads disk and parses JSON, so it runs off the main thread and the page opens at once
        final int myGen = ++gen;
        final String flt = filter;
        final Context app = c.getApplicationContext();
        BG.execute(() -> {
            final List<Object[]> rows = new ArrayList<>();
            try {
                java.util.Set<String> wlKeys = keys(LibraryManager.get(app, LibraryManager.WATCHLIST));
                List<ContentItem> favs = LibraryManager.get(app, LibraryManager.FAVORITES);
                java.util.Set<String> favKeys = keys(favs);
                List<ContentItem> all = new ArrayList<>(LibraryManager.get(app, LibraryManager.WATCHLIST));
                all.addAll(favs);
                java.util.Set<String> savedKeys = new java.util.HashSet<>();
                try { for (OfflineStore.Saved sv : OfflineStore.list(app)) if (sv.item != null) { all.add(sv.item); savedKeys.add(sv.item.mediaType + "_" + sv.item.id); } } catch (Throwable ignored) { }
                java.util.Set<String> hidden = keys(PrivateLibrary.items(app));
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (ContentItem it : all) {
                    if (it == null) continue;
                    String k = it.mediaType + "_" + it.id;
                    if (hidden.contains(k) || !seen.add(k)) continue;
                    boolean wl = wlKeys.contains(k), fav = favKeys.contains(k);
                    boolean keep;
                    switch (flt) {
                        case "Watch list": keep = wl; break;
                        case "Favorites": keep = fav; break;
                        case "Saved": keep = !wl && !fav && savedKeys.contains(k); break;
                        case "Anime": keep = "anime".equals(it.mediaType); break;
                        case "Movies": keep = "movie".equals(it.mediaType); break;
                        case "TV": keep = "tv".equals(it.mediaType); break;
                        default: keep = true;
                    }
                    if (!keep) continue;
                    int total = it.episodeCount;
                    String info = typeName(it.mediaType);
                    if (!"movie".equals(it.mediaType)) {
                        EpisodeTracker.Summary sm = EpisodeTracker.summary(app, it.id, it.mediaType, total);
                        info += "  \u00B7  " + sm.watched + (total > 0 ? "/" + total : "") + " watched";
                        if (sm.watching > 0) info += "  \u00B7  " + sm.watching + " in progress";
                    }
                    if (fav) info += "  \u2605";
                    rows.add(new Object[]{it, info});
                }
            } catch (Throwable ignored) { }
            if (getActivity() == null) return;
            getActivity().runOnUiThread(() -> {
                if (myGen != gen || !isAdded() || body == null || privateMode || tab != 0 || !flt.equals(filter)) return;
                if (rows.isEmpty()) { empty("Nothing here yet.\nAdd titles to your watch list or favorites and they show up here."); }
                for (Object[] r : rows) {
                    final ContentItem it = (ContentItem) r[0];
                    body.addView(row(it.posterPath, it.displayTitle(), (String) r[1], v -> open(it), v -> { libraryMenu(it); return true; }));
                }
                final int y = SCROLL[shownKey < 0 ? 0 : shownKey];
                scroll.post(() -> scroll.scrollTo(0, y));
            });
        });
    }

    private static final java.util.concurrent.ExecutorService BG = java.util.concurrent.Executors.newSingleThreadExecutor();
    /** Bumped by every render so a slow, outdated background load never paints over a newer page. */
    private volatile int gen = 0;

    private static java.util.Set<String> keys(List<ContentItem> l) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (l != null) for (ContentItem i : l) if (i != null) out.add(i.mediaType + "_" + i.id);
        return out;
    }

    /** Videos saved on the phone, one row per movie or show. Tap a movie to play it; shows open their page, where each downloaded episode plays directly. */
    private void renderDownloaded(final Context c, final boolean priv) {
        final int myGen = ++gen;
        final Context app = c.getApplicationContext();
        BG.execute(() -> {
            List<com.fountainhome.streaming.download.DownloadItem> done;
            try { done = com.fountainhome.streaming.download.AppDatabase.get(app).downloadDao().getCompletedNow(); }
            catch (Throwable t) { done = new ArrayList<>(); }
            final java.util.LinkedHashMap<String, List<com.fountainhome.streaming.download.DownloadItem>> groups = new java.util.LinkedHashMap<>();
            for (com.fountainhome.streaming.download.DownloadItem d : done) {
                if (PrivateLibrary.isHidden(d.tmdbId, d.type) != priv) continue;
                if (d.localPath == null || !new java.io.File(d.localPath).isFile()) continue;
                String k = d.type + ":" + d.tmdbId;
                List<com.fountainhome.streaming.download.DownloadItem> g = groups.get(k);
                if (g == null) { g = new ArrayList<>(); groups.put(k, g); }
                g.add(d);
            }
            if (getActivity() == null) return;
            getActivity().runOnUiThread(() -> {
                if (myGen != gen || !isAdded() || body == null) return;
                if (groups.isEmpty()) { empty("No downloads yet.\nDownload movies and episodes from their pages and they play here without internet."); return; }
                for (final List<com.fountainhome.streaming.download.DownloadItem> g : groups.values()) {
                    final com.fountainhome.streaming.download.DownloadItem f = g.get(0);
                    long bytes = 0;
                    for (com.fountainhome.streaming.download.DownloadItem d : g) bytes += d.totalBytes;
                    final boolean movie = "movie".equals(f.type);
                    String info = (movie ? "Movie" : g.size() + (g.size() == 1 ? " episode" : " episodes")) + (bytes > 0 ? "  \u00B7  " + (bytes >> 20) + " MB" : "");
                    body.addView(row(f.posterPath, f.title, info,
                        v -> { if (movie) com.fountainhome.streaming.download.ExternalPlayers.play(requireContext(), f); else open(f.tmdbId, f.type, f.title, f.posterPath, f.backdropPath, f.rating); },
                        v -> { downloadedMenu(g); return true; }));
                }
                final int y = SCROLL[shownKey < 0 ? 0 : shownKey];
                scroll.post(() -> scroll.scrollTo(0, y));
            });
        });
    }

    private void downloadedMenu(final List<com.fountainhome.streaming.download.DownloadItem> g) {
        final Context c = requireContext();
        final com.fountainhome.streaming.download.DownloadItem f = g.get(0);
        final boolean movie = "movie".equals(f.type);
        String[] o = {movie ? "Play" : "Open page", movie ? "Subtitles\u2026" : "Share first episode", "Delete download" + (g.size() > 1 ? "s" : "")};
        new AlertDialog.Builder(c).setTitle(f.title).setItems(o, (d, w) -> {
            if (w == 0) { if (movie) com.fountainhome.streaming.download.ExternalPlayers.play(c, f); else open(f.tmdbId, f.type, f.title, f.posterPath, f.backdropPath, f.rating); }
            else if (w == 1) { if (movie) com.fountainhome.streaming.ui.SubtitleDialog.show(c, f); else com.fountainhome.streaming.download.ShareHelper.shareVideo(c, f); }
            else new AlertDialog.Builder(c).setMessage("Delete " + g.size() + (g.size() == 1 ? " video" : " videos") + " of \"" + f.title + "\" from this phone?")
                .setPositiveButton("Delete", (x, y) -> { for (com.fountainhome.streaming.download.DownloadItem it : g) com.fountainhome.streaming.download.DownloadManager2.delete(c.getApplicationContext(), it); render(); })
                .setNegativeButton("Cancel", null).show();
        }).show();
    }

    private void libraryMenu(final ContentItem it) {
        final Context c = requireContext();
        final boolean wl = LibraryManager.isIn(c, it.id, it.mediaType, LibraryManager.WATCHLIST);
        final boolean fav = LibraryManager.isIn(c, it.id, it.mediaType, LibraryManager.FAVORITES);
        final boolean saved = OfflineStore.isSaved(c, it.mediaType, it.id);
        java.util.List<String> ol = new ArrayList<>(java.util.Arrays.asList("Open", wl ? "Remove from watch list" : "Add to watch list", fav ? "Remove from favorites" : "Add to favorites", "Move to private library"));
        if (saved) ol.add("Delete saved page");
        new AlertDialog.Builder(c).setTitle(it.displayTitle()).setItems(ol.toArray(new String[0]), (d, w) -> {
            if (w == 4) { OfflineStore.remove(c, it.mediaType, it.id); render(); return; }
            if (w == 0) open(it);
            else if (w == 1) { if (wl) LibraryManager.remove(c, it.id, it.mediaType, LibraryManager.WATCHLIST); else LibraryManager.add(c, it, LibraryManager.WATCHLIST); render(); }
            else if (w == 2) { if (fav) LibraryManager.remove(c, it.id, it.mediaType, LibraryManager.FAVORITES); else LibraryManager.add(c, it, LibraryManager.FAVORITES); render(); }
            else ensurePin(() -> { PrivateLibrary.hide(c, it); Toast.makeText(c, "Moved to the private library (long-press \"Library\" to open it)", Toast.LENGTH_LONG).show(); render(); });
        }).show();
    }

    // ---- Updates

    private void renderUpdates() {
        List<ReleaseTracker.Update> l = ReleaseTracker.updates(requireContext());
        if (l.isEmpty()) { empty("No new episodes yet.\nTitles in your watch list, favorites and saved pages are checked for new episodes."); return; }
        String lastDay = "";
        for (final ReleaseTracker.Update u : l) {
            String d = dayLabel(u.time);
            if (!d.equals(lastDay)) { header(d); lastDay = d; }
            String ep = "movie".equals(u.type) ? "" : u.season > 1 || "tv".equals(u.type) ? "S" + u.season + " E" + u.episode : "Episode " + u.episode;
            body.addView(row(u.poster, u.title, ep + "  ·  " + ago(u.time), v -> open(u.id, u.type, u.title, u.poster, null, 0), null));
        }
    }

    // ---- History

    private void renderHistory() {
        final Context c = requireContext();
        List<HistoryLog.Entry> l = HistoryLog.get(c);
        if (l.isEmpty()) { empty("Nothing watched yet."); return; }
        TextView clear = text("Clear history", 12, col(R.attr.fhDanger), false);
        clear.setPadding(px(16), px(10), px(16), 0);
        clear.setOnClickListener(v -> new AlertDialog.Builder(c).setTitle("Clear history?").setPositiveButton("Clear", (d, w) -> { HistoryLog.clear(c); render(); }).setNegativeButton("Cancel", null).show());
        body.addView(clear);
        String lastDay = "";
        SimpleDateFormat tf = new SimpleDateFormat("h:mm a", Locale.getDefault());
        for (final HistoryLog.Entry e : l) {
            String d = dayLabel(e.time);
            if (!d.equals(lastDay)) { header(d); lastDay = d; }
            String ep = "movie".equals(e.type) ? "Movie" : "anime".equals(e.type) ? "Last watched: Episode " + e.episode : "Last watched: S" + e.season + " E" + e.episode;
            body.addView(row(e.poster, e.title, ep + "  ·  " + tf.format(new Date(e.time)),
                v -> open(e.id, e.type, e.title, e.poster, e.backdrop, e.rating),
                v -> { new AlertDialog.Builder(c).setTitle(e.title).setItems(new String[]{"Remove from history"}, (d2, w) -> { HistoryLog.remove(c, e); render(); }).show(); return true; }));
        }
    }

    // ---- Upcoming

    private void renderUpcoming() {
        final Context c = requireContext();
        final List<ReleaseTracker.Upcoming> all = ReleaseTracker.upcoming(c);

        // month header
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(px(8), px(8), px(8), 0);
        TextView prev = text("‹", 24, col(R.attr.fhText), true);
        prev.setGravity(Gravity.CENTER);
        prev.setOnClickListener(v -> { month.add(Calendar.MONTH, -1); selDay = -1; render(); });
        TextView next = text("›", 24, col(R.attr.fhText), true);
        next.setGravity(Gravity.CENTER);
        next.setOnClickListener(v -> { month.add(Calendar.MONTH, 1); selDay = -1; render(); });
        TextView mt = text(new SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(month.getTime()), 16, col(R.attr.fhText), true);
        mt.setGravity(Gravity.CENTER);
        head.addView(prev, new LinearLayout.LayoutParams(px(48), px(40)));
        head.addView(mt, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(next, new LinearLayout.LayoutParams(px(48), px(40)));
        body.addView(head);

        // which days (of this month) have releases
        final boolean[] has = new boolean[32];
        for (ReleaseTracker.Upcoming u : all) {
            Calendar x = Calendar.getInstance();
            x.setTimeInMillis(u.airAt);
            if (x.get(Calendar.YEAR) == month.get(Calendar.YEAR) && x.get(Calendar.MONTH) == month.get(Calendar.MONTH)) has[x.get(Calendar.DAY_OF_MONTH)] = true;
        }

        GridLayout grid = new GridLayout(c);
        grid.setColumnCount(7);
        grid.setPadding(px(8), px(4), px(8), px(4));
        String[] wd = {"M", "T", "W", "T", "F", "S", "S"};
        int cell = (c.getResources().getDisplayMetrics().widthPixels - px(16)) / 7;
        for (String w : wd) {
            TextView t = text(w, 11, col(R.attr.fhTextFaint), false);
            t.setGravity(Gravity.CENTER);
            grid.addView(t, new GridLayout.LayoutParams() {{ width = cell; height = px(24); }});
        }
        Calendar first = (Calendar) month.clone();
        first.set(Calendar.DAY_OF_MONTH, 1);
        int offset = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7;     // Monday first
        for (int i = 0; i < offset; i++) {
            View sp = new View(c);
            grid.addView(sp, new GridLayout.LayoutParams() {{ width = cell; height = px(44); }});
        }
        int days = first.getActualMaximum(Calendar.DAY_OF_MONTH);
        Calendar today = Calendar.getInstance();
        for (int d = 1; d <= days; d++) {
            final int dd = d;
            boolean isToday = today.get(Calendar.YEAR) == month.get(Calendar.YEAR) && today.get(Calendar.MONTH) == month.get(Calendar.MONTH) && today.get(Calendar.DAY_OF_MONTH) == d;
            boolean sel = selDay == d;
            TextView t = text(d + (has[d] ? "\n•" : ""), 13, sel ? col(R.attr.fhOnAccent) : isToday ? col(R.attr.fhAccent) : col(R.attr.fhText), isToday || has[d]);
            t.setGravity(Gravity.CENTER);
            if (sel) {
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(col(R.attr.fhAccent));
                t.setBackground(g);
            }
            t.setOnClickListener(v -> { selDay = selDay == dd ? -1 : dd; render(); });
            grid.addView(t, new GridLayout.LayoutParams() {{ width = cell; height = px(44); }});
        }
        body.addView(grid);

        // agenda
        List<ReleaseTracker.Upcoming> list = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (ReleaseTracker.Upcoming u : all) {
            Calendar x = Calendar.getInstance();
            x.setTimeInMillis(u.airAt);
            if (selDay > 0) {
                if (x.get(Calendar.YEAR) == month.get(Calendar.YEAR) && x.get(Calendar.MONTH) == month.get(Calendar.MONTH) && x.get(Calendar.DAY_OF_MONTH) == selDay) list.add(u);
            } else if (u.airAt >= now - 86400000L) list.add(u);
        }
        java.util.Collections.sort(list, (a, b2) -> Long.compare(a.airAt, b2.airAt));
        if (list.isEmpty()) { empty(all.isEmpty() ? "Nothing scheduled.\nAiring shows in your library appear here once they have a release date." : "No releases on this day."); return; }
        String lastDay = "";
        SimpleDateFormat tf = new SimpleDateFormat("h:mm a", Locale.getDefault());
        for (final ReleaseTracker.Upcoming u : list) {
            long ms = u.airAt;
            String d = dayLabel(ms);
            if (!d.equals(lastDay)) { header(d); lastDay = d; }
            String ep = "anime".equals(u.type) ? "Episode " + u.episode : "S" + u.season + " E" + u.episode;
            long left = (u.airAt - now) / 1000;
            String when = left > 0 ? "in " + Countdown.format(left).replaceAll(" \\d\\ds$", "") : "out now";
            body.addView(row(u.poster, u.title, ep + "  ·  " + tf.format(new Date(ms)) + "  ·  " + when, v -> open(u.id, u.type, u.title, u.poster, null, 0), null));
        }
    }

    // ---------------------------------------------------------------- refresh

    private void refreshReleases(final boolean userAsked) {
        if (refreshing) return;
        final Context app = requireContext().getApplicationContext();
        refreshing = true;
        render();
        new Thread(() -> {
            try { ReleaseTracker.refresh(app); } catch (Throwable ignored) { }
            if (getActivity() == null) { refreshing = false; return; }
            getActivity().runOnUiThread(() -> {
                refreshing = false;
                if (isAdded()) {
                    render();
                    if (userAsked) Toast.makeText(app, "Up to date", Toast.LENGTH_SHORT).show();
                }
            });
        }, "fh-release").start();
    }

    // ---------------------------------------------------------------- private library

    private void openPrivate() {
        final Context c = requireContext();
        if (!PrivateLibrary.hasPin(c)) {
            com.fountainhome.streaming.ui.PinDialog.create(c, "Create a PIN", pin -> {
                PrivateLibrary.setPin(c, pin);
                privateMode = true; render();
                return true;
            });
        } else {
            com.fountainhome.streaming.ui.PinDialog.ask(c, "Private library", "Enter your PIN", pin -> {
                if (!PrivateLibrary.checkPin(c, pin)) return false;
                privateMode = true; render();
                return true;
            });
        }
    }

    /** Makes sure a PIN exists before something is hidden. */
    private void ensurePin(final Runnable then) {
        final Context c = requireContext();
        if (PrivateLibrary.hasPin(c)) { then.run(); return; }
        com.fountainhome.streaming.ui.PinDialog.create(c, "Create a PIN", pin -> { PrivateLibrary.setPin(c, pin); then.run(); return true; });
    }

    private void renderPrivate() {
        final Context c = requireContext();
        TextView lock = text("Lock", 13, col(R.attr.fhAccent), true);
        lock.setPadding(px(16), px(10), px(16), 0);
        lock.setOnClickListener(v -> { privateMode = false; render(); });
        body.addView(lock);
        LinearLayout tabs = new LinearLayout(c);
        tabs.setPadding(px(12), px(8), px(12), px(4));
        for (final String f : new String[]{"Titles", "Downloaded"}) {
            boolean on = f.equals(privTab);
            TextView t = text(f, 13, on ? col(R.attr.fhOnAccent) : col(R.attr.fhText), false);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(px(18));
            g.setColor(on ? col(R.attr.fhAccent) : col(R.attr.fhSurfaceAlt));
            t.setBackground(g);
            t.setPadding(px(14), px(7), px(14), px(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(px(4), 0, px(4), 0);
            t.setOnClickListener(v -> { privTab = f; render(); });
            tabs.addView(t, lp);
        }
        body.addView(tabs);
        if ("Downloaded".equals(privTab)) { renderDownloaded(c, true); return; }
        List<ContentItem> l = PrivateLibrary.items(c);
        if (l.isEmpty()) { empty("Empty.\nLong-press a title in Library and choose \"Move to private library\"."); return; }
        for (final ContentItem it : l) {
            body.addView(row(it.posterPath, it.displayTitle(), typeName(it.mediaType), v -> open(it), v -> {
                new AlertDialog.Builder(c).setTitle(it.displayTitle()).setItems(new String[]{"Open", "Move back to watch list"}, (d, w) -> {
                    if (w == 0) open(it); else { PrivateLibrary.unhide(c, it); render(); }
                }).show();
                return true;
            }));
        }
    }
}
