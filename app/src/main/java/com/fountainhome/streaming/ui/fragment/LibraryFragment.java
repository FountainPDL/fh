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
    private boolean privateMode = false;
    private int selDay = -1;            // upcoming: selected day of year, -1 = whole agenda
    private final Calendar month = Calendar.getInstance();

    private TextView title, tabViews[], note;
    private LinearLayout body;
    private ScrollView scroll;
    private boolean refreshing;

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
        render();
        long last = ReleaseTracker.lastChecked(requireContext());
        if (System.currentTimeMillis() - last > 3L * 3600 * 1000) refreshReleases(false);
    }

    @Override public void onPause() {
        super.onPause();
        if (privateMode) { privateMode = false; }   // locks again whenever you leave
    }

    @Override public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) privateMode = false; else render();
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
        body.removeAllViews();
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
        for (final String f : new String[]{"All", "Watch list", "Favorites", "Saved", "Anime", "Movies", "TV"}) {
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

        List<ContentItem> all = ReleaseTracker.libraryItems(c);
        List<ContentItem> shown = new ArrayList<>();
        for (ContentItem it : all) {
            boolean wl = LibraryManager.isIn(c, it.id, it.mediaType, LibraryManager.WATCHLIST);
            boolean fav = LibraryManager.isIn(c, it.id, it.mediaType, LibraryManager.FAVORITES);
            boolean keep;
            switch (filter) {
                case "Watch list": keep = wl; break;
                case "Favorites": keep = fav; break;
                case "Saved": keep = !wl && !fav; break;
                case "Anime": keep = "anime".equals(it.mediaType); break;
                case "Movies": keep = "movie".equals(it.mediaType); break;
                case "TV": keep = "tv".equals(it.mediaType); break;
                default: keep = true;
            }
            if (keep) shown.add(it);
        }
        if (shown.isEmpty()) { empty("Nothing here yet.\nAdd titles to your watch list or favorites and they show up here."); return; }
        for (final ContentItem it : shown) {
            int total = it.episodeCount;
            EpisodeTracker.Summary sm = EpisodeTracker.summary(c, it.id, it.mediaType, total);
            String info = typeName(it.mediaType);
            if (!"movie".equals(it.mediaType)) {
                info += "  ·  " + sm.watched + (total > 0 ? "/" + total : "") + " watched";
                if (sm.watching > 0) info += "  ·  " + sm.watching + " in progress";
            }
            if (LibraryManager.isIn(c, it.id, it.mediaType, LibraryManager.FAVORITES)) info += "  ★";
            body.addView(row(it.posterPath, it.displayTitle(), info, v -> open(it), v -> { libraryMenu(it); return true; }));
        }
    }

    private void libraryMenu(final ContentItem it) {
        final Context c = requireContext();
        final boolean wl = LibraryManager.isIn(c, it.id, it.mediaType, LibraryManager.WATCHLIST);
        final boolean fav = LibraryManager.isIn(c, it.id, it.mediaType, LibraryManager.FAVORITES);
        String[] o = {"Open", wl ? "Remove from watch list" : "Add to watch list", fav ? "Remove from favorites" : "Add to favorites", "Move to private library"};
        new AlertDialog.Builder(c).setTitle(it.displayTitle()).setItems(o, (d, w) -> {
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
            String ep = "movie".equals(e.type) ? "Movie" : "anime".equals(e.type) ? "Episode " + e.episode : "S" + e.season + " E" + e.episode;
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
            x.setTimeInMillis(u.airAt * 1000L);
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
        long now = System.currentTimeMillis() / 1000;
        for (ReleaseTracker.Upcoming u : all) {
            Calendar x = Calendar.getInstance();
            x.setTimeInMillis(u.airAt * 1000L);
            if (selDay > 0) {
                if (x.get(Calendar.YEAR) == month.get(Calendar.YEAR) && x.get(Calendar.MONTH) == month.get(Calendar.MONTH) && x.get(Calendar.DAY_OF_MONTH) == selDay) list.add(u);
            } else if (u.airAt >= now - 86400) list.add(u);
        }
        java.util.Collections.sort(list, (a, b2) -> Long.compare(a.airAt, b2.airAt));
        if (list.isEmpty()) { empty(all.isEmpty() ? "Nothing scheduled.\nAiring shows in your library appear here once they have a release date." : "No releases on this day."); return; }
        String lastDay = "";
        SimpleDateFormat tf = new SimpleDateFormat("h:mm a", Locale.getDefault());
        for (final ReleaseTracker.Upcoming u : list) {
            long ms = u.airAt * 1000L;
            String d = dayLabel(ms);
            if (!d.equals(lastDay)) { header(d); lastDay = d; }
            String ep = "anime".equals(u.type) ? "Episode " + u.episode : "S" + u.season + " E" + u.episode;
            long left = u.airAt - now;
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
            askPin("Create a PIN for your private library", "Choose at least 4 digits. Nothing in the app lists this library.", pin -> {
                PrivateLibrary.setPin(c, pin);
                privateMode = true; render();
            });
        } else {
            askPin("Private library", "Enter your PIN", pin -> {
                if (PrivateLibrary.checkPin(c, pin)) { privateMode = true; render(); }
                else Toast.makeText(c, "Wrong PIN", Toast.LENGTH_SHORT).show();
            });
        }
    }

    /** Makes sure a PIN exists before something is hidden. */
    private void ensurePin(final Runnable then) {
        final Context c = requireContext();
        if (PrivateLibrary.hasPin(c)) { then.run(); return; }
        askPin("Create a PIN for your private library", "Choose at least 4 digits.", pin -> { PrivateLibrary.setPin(c, pin); then.run(); });
    }

    private interface PinResult { void ok(String pin); }

    private void askPin(String title, String msg, final PinResult r) {
        final EditText et = new EditText(requireContext());
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(requireContext()).setTitle(title).setMessage(msg).setView(et)
            .setPositiveButton("OK", (d, w) -> {
                String p = et.getText().toString().trim();
                if (p.length() < 4) { Toast.makeText(requireContext(), "PIN must be at least 4 digits", Toast.LENGTH_SHORT).show(); return; }
                r.ok(p);
            }).setNegativeButton("Cancel", null).show();
    }

    private void renderPrivate() {
        final Context c = requireContext();
        TextView lock = text("Lock", 13, col(R.attr.fhAccent), true);
        lock.setPadding(px(16), px(10), px(16), 0);
        lock.setOnClickListener(v -> { privateMode = false; render(); });
        body.addView(lock);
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
