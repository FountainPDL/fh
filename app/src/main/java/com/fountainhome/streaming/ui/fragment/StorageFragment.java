package com.fountainhome.streaming.ui.fragment;

import android.content.Context;
import android.os.Bundle;
import android.os.StatFs;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.download.DownloadItem;
import com.fountainhome.streaming.download.AppDatabase;
import com.fountainhome.streaming.service.EpisodeTracker;
import com.fountainhome.streaming.service.PrivateLibrary;
import com.fountainhome.streaming.ui.PageKit;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** More > Storage manager: what the downloaded videos take up, per title, with one-tap clean up. */
public class StorageFragment extends Fragment {
    private LinearLayout body;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inf, @Nullable ViewGroup c, @Nullable Bundle s) {
        LinearLayout[] out = new LinearLayout[1];
        View root = PageKit.page(requireContext(), "Storage manager", v -> requireActivity().getOnBackPressedDispatcher().onBackPressed(), out);
        body = out[0];
        return root;
    }

    @Override public void onResume() { super.onResume(); load(); }

    private static String size(long b) {
        if (b >= 1L << 30) return String.format(Locale.US, "%.1f GB", b / (double) (1L << 30));
        if (b >= 1L << 20) return (b >> 20) + " MB";
        return (b >> 10) + " KB";
    }

    private void load() {
        final Context c = requireContext();
        new Thread(() -> {
            final List<DownloadItem> all = new ArrayList<>();
            try {
                for (DownloadItem d : AppDatabase.get(c).downloadDao().getCompletedNow())
                    if (!PrivateLibrary.isPrivateDownload(d.tmdbId, d.type)) all.add(d);
            } catch (Throwable ignored) { }
            long free = 0;
            try { StatFs st = new StatFs(c.getFilesDir().getAbsolutePath()); free = st.getAvailableBytes(); } catch (Throwable ignored) { }
            final long freeF = free;
            if (getActivity() != null) getActivity().runOnUiThread(() -> { if (body != null && isAdded()) render(c, all, freeF); });
        }).start();
    }

    private void render(final Context c, List<DownloadItem> all, long free) {
        body.removeAllViews();
        long total = 0;
        Map<String, List<DownloadItem>> groups = new LinkedHashMap<>();
        for (DownloadItem d : all) {
            total += d.totalBytes;
            String k = d.type + ":" + d.tmdbId;
            List<DownloadItem> g = groups.get(k);
            if (g == null) { g = new ArrayList<>(); groups.put(k, g); }
            g.add(d);
        }
        PageKit.section(c, body, "Overview");
        LinearLayout o = PageKit.card(c);
        o.addView(PageKit.line(c, "Downloaded videos", String.valueOf(all.size())));
        o.addView(PageKit.line(c, "Space used by videos", size(total)));
        o.addView(PageKit.line(c, "Free space on phone", size(free)));
        body.addView(o);

        // one-tap clean up: watched episodes
        final List<DownloadItem> watched = new ArrayList<>();
        long wBytes = 0;
        for (DownloadItem d : all) {
            if ("movie".equals(d.type)) continue;
            if (EpisodeTracker.isWatched(c, d.tmdbId, d.type, d.season, d.episode)) { watched.add(d); wBytes += d.totalBytes; }
        }
        if (!watched.isEmpty()) {
            PageKit.section(c, body, "Quick clean up");
            LinearLayout q = PageKit.card(c);
            q.addView(PageKit.text(c, "You have already watched " + watched.size() + " downloaded episode" + (watched.size() == 1 ? "" : "s") + ". Deleting them frees " + size(wBytes) + ".", 13, R.attr.fhTextDim, false));
            q.addView(PageKit.button(c, "Delete watched episodes", v -> confirm(c, "Delete " + watched.size() + " watched episodes?", watched)));
            body.addView(q);
        }

        PageKit.section(c, body, "By title");
        if (groups.isEmpty()) {
            LinearLayout e = PageKit.card(c);
            e.addView(PageKit.text(c, "Nothing is downloaded.", 13, R.attr.fhTextDim, false));
            body.addView(e);
            return;
        }
        List<List<DownloadItem>> sorted = new ArrayList<>(groups.values());
        java.util.Collections.sort(sorted, (a, b) -> Long.compare(sum(b), sum(a)));
        for (final List<DownloadItem> g : sorted) {
            DownloadItem f = g.get(0);
            LinearLayout card = PageKit.card(c);
            View row = PageKit.line(c, f.title, size(sum(g)) + (g.size() > 1 ? "  ·  " + g.size() + " videos" : ""));
            card.addView(row);
            card.setOnClickListener(v -> confirm(c, "Delete all downloads of " + f.title + "?", g));
            body.addView(card);
        }
        body.addView(PageKit.text(c, "Tap a title to delete its downloads.", 12, R.attr.fhTextFaint, false));
    }

    private static long sum(List<DownloadItem> l) { long t = 0; for (DownloadItem d : l) t += d.totalBytes; return t; }

    private void confirm(final Context c, String title, final List<DownloadItem> items) {
        new AlertDialog.Builder(c).setTitle(title).setMessage("The video files and their subtitles are removed from your phone. This cannot be undone.")
            .setPositiveButton("Delete", (d, w) -> new Thread(() -> {
                for (DownloadItem it : items) {
                    try {
                        if (it.localPath != null) {
                            File f = new File(it.localPath);
                            File dir = f.getParentFile();
                            String name = f.getName();
                            int dot = name.lastIndexOf('.');
                            String stem = dot > 0 ? name.substring(0, dot) : name;
                            f.delete();
                            if (dir != null) {
                                File[] sib = dir.listFiles();
                                if (sib != null) for (File s : sib) {
                                    String n = s.getName();
                                    if (n.startsWith(stem) && (n.endsWith(".srt") || n.endsWith(".vtt"))) s.delete();
                                }
                            }
                        }
                        AppDatabase.get(c).downloadDao().delete(it);
                    } catch (Throwable ignored) { }
                }
                if (getActivity() != null) getActivity().runOnUiThread(() -> {
                    Toast.makeText(c, "Deleted", Toast.LENGTH_SHORT).show();
                    if (isAdded()) load();
                });
            }).start())
            .setNegativeButton("Cancel", null).show();
    }
}
