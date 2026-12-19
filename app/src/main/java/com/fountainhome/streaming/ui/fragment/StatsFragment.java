package com.fountainhome.streaming.ui.fragment;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.fountainhome.streaming.download.AppDatabase;
import com.fountainhome.streaming.download.DownloadItem;
import com.fountainhome.streaming.service.HistoryLog;
import com.fountainhome.streaming.service.LibraryManager;
import com.fountainhome.streaming.service.LocalLibrary;
import com.fountainhome.streaming.service.OfflineStore;
import com.fountainhome.streaming.service.PrivateLibrary;
import com.fountainhome.streaming.service.WatchTime;
import com.fountainhome.streaming.ui.PageKit;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** More > Stats: what you watched, for how long, what you keep, and how the week looked. Private titles never count. */
public class StatsFragment extends Fragment {
    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inf, @Nullable ViewGroup c, @Nullable Bundle s) {
        Context ctx = requireContext();
        LinearLayout[] out = new LinearLayout[1];
        View root = PageKit.page(ctx, "Stats", v -> requireActivity().getOnBackPressedDispatcher().onBackPressed(), out);
        fill(ctx, out[0]);
        return root;
    }

    private void fill(Context c, LinearLayout body) {
        // episodes marked watched, per kind
        int[] eps = new int[3];                       // movie, tv, anime
        for (Map.Entry<String, ?> e : c.getSharedPreferences("fh_tracker", 0).getAll().entrySet()) {
            if (!e.getKey().startsWith("w_") || !(e.getValue() instanceof java.util.Set)) continue;
            String[] p = e.getKey().split("_");
            if (p.length < 3) continue;
            int id;
            try { id = Integer.parseInt(p[2]); } catch (NumberFormatException x) { continue; }
            if (PrivateLibrary.isHidden(id, p[1])) continue;
            int n = ((java.util.Set<?>) e.getValue()).size();
            if ("movie".equals(p[1])) eps[0] += n; else if ("tv".equals(p[1])) eps[1] += n; else if ("anime".equals(p[1])) eps[2] += n;
        }
        long total = WatchTime.total(c);
        body.addView(PageKit.tileRow(c,
            PageKit.tile(c, total > 0 ? WatchTime.format(total) : "0m", "watched in app"),
            PageKit.tile(c, String.valueOf(eps[1] + eps[2]), "episodes"),
            PageKit.tile(c, String.valueOf(eps[0]), "movies")));

        PageKit.section(c, body, "Watch time");
        LinearLayout card = PageKit.card(c);
        String[][] kinds = {{"anime", "Anime"}, {"tv", "TV"}, {"movie", "Movies"}, {"local", "Local"}};
        long max = 1;
        for (String[] k : kinds) max = Math.max(max, WatchTime.get(c, k[0]));
        for (String[] k : kinds) card.addView(PageKit.bar(c, k[1], WatchTime.get(c, k[0]) / (float) max, WatchTime.format(WatchTime.get(c, k[0]))));
        body.addView(card);

        // last 7 days from history
        PageKit.section(c, body, "Last 7 days");
        List<HistoryLog.Entry> hist = HistoryLog.get(c);
        long[] perDay = new long[7];
        Calendar today = Calendar.getInstance();
        clear(today);
        long startToday = today.getTimeInMillis();
        for (int i = 0; i < 7; i++) perDay[i] = WatchTime.onDay(c, startToday - i * 86400000L + 3600000L * 12);
        long best = 1;
        for (long v : perDay) best = Math.max(best, v);
        LinearLayout week = PageKit.card(c);
        SimpleDateFormat df = new SimpleDateFormat("EEE", Locale.getDefault());
        for (int i = 6; i >= 0; i--) {
            Calendar d = (Calendar) today.clone();
            d.add(Calendar.DAY_OF_YEAR, -i);
            week.addView(PageKit.bar(c, i == 0 ? "Today" : df.format(d.getTime()), perDay[i] / (float) best, perDay[i] > 0 ? WatchTime.format(perDay[i]) : "–"));
        }
        body.addView(week);
        LinearLayout streak = PageKit.card(c);
        streak.addView(PageKit.line(c, "Current streak", streak(c, hist, startToday) + " days"));
        body.addView(streak);

        // most watched
        Map<String, Integer> counts = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        for (HistoryLog.Entry e : hist) { String k = e.type + e.id; counts.put(k, counts.containsKey(k) ? counts.get(k) + Math.max(1, e.plays) : Math.max(1, e.plays)); names.put(k, e.title); }
        if (!counts.isEmpty()) {
            PageKit.section(c, body, "Most watched");
            LinearLayout top = PageKit.card(c);
            java.util.List<Map.Entry<String, Integer>> l = new java.util.ArrayList<>(counts.entrySet());
            java.util.Collections.sort(l, (a, b) -> b.getValue() - a.getValue());
            for (int i = 0; i < Math.min(5, l.size()); i++)
                top.addView(PageKit.line(c, names.get(l.get(i).getKey()), l.get(i).getValue() + (l.get(i).getValue() == 1 ? " episode" : " episodes")));
            body.addView(top);
        }

        // what you keep
        PageKit.section(c, body, "Your collection");
        LinearLayout keep = PageKit.card(c);
        keep.addView(PageKit.line(c, "Watch list", String.valueOf(LibraryManager.get(c, LibraryManager.WATCHLIST).size())));
        keep.addView(PageKit.line(c, "Favorites", String.valueOf(LibraryManager.get(c, LibraryManager.FAVORITES).size())));
        keep.addView(PageKit.line(c, "Saved pages", String.valueOf(OfflineStore.list(c).size())));
        keep.addView(PageKit.line(c, "Local titles", String.valueOf(LocalLibrary.all(c).size())));
        int files = 0; long bytes = 0;
        try {
            for (DownloadItem d : AppDatabase.get(c).downloadDao().getCompletedNow()) {
                if (PrivateLibrary.isPrivateDownload(d.tmdbId, d.type)) continue;
                files++; bytes += d.totalBytes;
            }
        } catch (Throwable ignored) { }
        keep.addView(PageKit.line(c, "Downloaded videos", files + (bytes > 0 ? "  ·  " + size(bytes) : "")));
        body.addView(keep);
    }

    private static String size(long b) {
        if (b >= 1L << 30) return String.format(Locale.US, "%.1f GB", b / (double) (1L << 30));
        return (b >> 20) + " MB";
    }

    private static void clear(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
    }

    private static long startOfDay(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        clear(c);
        return c.getTimeInMillis();
    }

    private static int streak(Context ctx, List<HistoryLog.Entry> h, long startToday) {
        java.util.Set<Long> days = new java.util.HashSet<>();
        for (HistoryLog.Entry e : h) days.add(startOfDay(e.time));
        for (int i = 0; i < 60; i++) { long dd = startToday - i * 86400000L; if (WatchTime.onDay(ctx, dd + 3600000L * 12) > 0) days.add(dd); }
        int n = 0;
        long d = startToday;
        if (!days.contains(d)) d -= 86400000L;         // today not watched yet: the streak may still be alive
        while (days.contains(d)) { n++; d -= 86400000L; }
        return n;
    }
}
