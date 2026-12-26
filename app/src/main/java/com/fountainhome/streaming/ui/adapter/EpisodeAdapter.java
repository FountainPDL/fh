package com.fountainhome.streaming.ui.adapter;
import android.content.Context;
import android.view.*;
import android.widget.*;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.*;
import com.bumptech.glide.Glide;
import com.fountainhome.streaming.R;
import com.fountainhome.streaming.api.Models;
import com.fountainhome.streaming.download.DownloadItem;
import com.fountainhome.streaming.download.DownloadManager2;
import com.fountainhome.streaming.service.*;
import java.util.List;
public class EpisodeAdapter extends RecyclerView.Adapter<EpisodeAdapter.VH> {
    public interface OnEpClick { void onClick(Models.Episode ep, int num); }
    public interface OnDlClick { void onDownload(Models.Episode ep, int num); }
    private final List<Models.Episode> eps;
    private final OnEpClick l;
    private final OnDlClick dl;
    private final int tmdbId;
    private final String type;
    private final int season;
    private final Context ctx;
    private Runnable onChanged;
    /** Episode numbers that are downloaded; filled in the background so binding a row never touches the database. */
    private volatile java.util.Set<Integer> downloadedSet = new java.util.HashSet<>();
    private int limit = Integer.MAX_VALUE;
    private Runnable moreChanged;

    /** Show only the first n episodes (the rest appear with "Show more"); long seasons used to be built all at once. */
    public EpisodeAdapter setLimit(int n) { this.limit = n; return this; }

    /** Looks up which episodes are downloaded off the main thread, then refreshes the rows. */
    public EpisodeAdapter loadDownloads() {
        final android.content.Context app = ctx.getApplicationContext();
        new Thread(() -> {
            final java.util.Set<Integer> s = DownloadManager2.downloadedSet(app, tmdbId, type, season);
            if (ctx instanceof android.app.Activity) ((android.app.Activity) ctx).runOnUiThread(() -> { downloadedSet = s; notifyDataSetChanged(); });
        }, "fh-ep-dl").start();
        return this;
    }

    /** Adds a "Show more episodes" button under the list. */
    public EpisodeAdapter attachMore(final RecyclerView rv) {
        final ViewGroup parent = (ViewGroup) rv.getParent();
        View old = parent.findViewWithTag("ep_more");
        if (old != null) parent.removeView(old);
        final TextView more = new TextView(ctx);
        more.setTag("ep_more");
        more.setGravity(Gravity.CENTER);
        more.setTextSize(14);
        more.setTextColor(com.fountainhome.streaming.ui.theme.ThemeManager.color(ctx, R.attr.fhAccent));
        more.setPadding(0, 28, 0, 28);
        more.setOnClickListener(v -> { limit += 40; notifyDataSetChanged(); updateMore(more); });
        parent.addView(more, parent.indexOfChild(rv) + 1, new ViewGroup.LayoutParams(-1, -2));
        moreChanged = () -> updateMore(more);
        updateMore(more);
        return this;
    }

    private void updateMore(TextView more) {
        int left = eps.size() - Math.min(limit, eps.size());
        more.setVisibility(left > 0 ? View.VISIBLE : View.GONE);
        more.setText("Show more episodes (" + left + " left)");
    }
    public EpisodeAdapter setOnChanged(Runnable r) { this.onChanged = r; return this; }

    // ---- selecting several episodes (long-press > "Select several")
    private final java.util.TreeSet<Integer> picked = new java.util.TreeSet<>();
    private boolean picking;
    private Runnable onPick;
    public EpisodeAdapter setOnPick(Runnable r) { this.onPick = r; return this; }
    public java.util.List<Integer> picked() { return new java.util.ArrayList<>(picked); }
    public boolean isPicking() { return picking; }
    public void clearPicked() { picked.clear(); picking = false; notifyDataSetChanged(); if (onPick != null) onPick.run(); }
    private void togglePick(int num) {
        if (!picked.remove(num)) picked.add(num);
        picking = !picked.isEmpty();
        notifyDataSetChanged();
        if (onPick != null) onPick.run();
    }

    public EpisodeAdapter(List<Models.Episode> eps, OnEpClick l, int tmdbId, String type, int season, Context ctx) {
        this(eps, l, null, tmdbId, type, season, ctx);
    }
    public EpisodeAdapter(List<Models.Episode> eps, OnEpClick l, OnDlClick dl, int tmdbId, String type, int season, Context ctx) {
        this.eps = eps; this.l = l; this.dl = dl;
        this.tmdbId = tmdbId; this.type = type; this.season = season; this.ctx = ctx;
    }
    @NonNull @Override
    public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
        return new VH(LayoutInflater.from(p.getContext()).inflate(R.layout.item_episode, p, false));
    }
    @Override public void onBindViewHolder(@NonNull VH h, int pos) {
        Models.Episode ep = eps.get(pos);
        int num = ep.episode_number > 0 ? ep.episode_number : pos + 1;
        final boolean movie = "movie".equals(type);
        h.num.setText("E" + num);
        h.title.setText(ep.name != null ? ep.name : "Episode " + num);
        if (ep.overview != null && !ep.overview.isEmpty()) {
            h.overview.setText(ep.overview); h.overview.setVisibility(View.VISIBLE);
        } else h.overview.setVisibility(View.GONE);
        if (ep.runtime > 0) { h.duration.setText(ep.runtime + "m"); h.duration.setVisibility(View.VISIBLE); }
        Glide.with(ctx).load(OfflineStore.image(ctx, ep.still_path, "w300"))
            .placeholder(android.R.color.darker_gray).into(h.thumb);
        boolean downloaded = downloadedSet.contains(num);
        h.dlIcon.setImageResource(downloaded ? R.drawable.ic_check : R.drawable.ic_download);
        h.dlIcon.setBackgroundResource(downloaded ? R.drawable.bg_dl_done : R.drawable.bg_dl_idle);
        h.dlIcon.setColorFilter(com.fountainhome.streaming.ui.theme.ThemeManager.color(ctx, downloaded ? R.attr.fhOnAccent : R.attr.fhAccent));
        h.dlIcon.setAlpha(1f);
        long prog = WatchProgress.get(ctx, tmdbId, type, season, num);
        h.progress.setVisibility(prog > 0 ? View.VISIBLE : View.GONE);
        // FIXED: click on row plays, click on download icon downloads — no conflict
        boolean seen = EpisodeTracker.isWatched(ctx, tmdbId, type, season, num);
        boolean mark = EpisodeTracker.isBookmarked(ctx, tmdbId, type, season, num);
        h.title.setAlpha(seen ? 0.45f : 1f);
        h.num.setText(movie ? (seen ? "\u2713" : "\u25B6") : (mark ? "\u2605 E" : seen ? "\u2713 E" : "E") + num);
        boolean on = picking && picked.contains(num);
        h.itemView.setBackgroundColor(on ? (com.fountainhome.streaming.ui.theme.ThemeManager.color(ctx, R.attr.fhAccent) & 0x00FFFFFF) | 0x45000000
            : com.fountainhome.streaming.ui.theme.ThemeManager.color(ctx, R.attr.fhSurface));
        h.playArea.setOnClickListener(v -> {
            if (picking) { togglePick(num); return; }
            // already downloaded: play the file right here, no internet needed
            DownloadItem done = downloaded ? DownloadManager2.completed(ctx, tmdbId, type, season, num) : null;
            if (done != null) com.fountainhome.streaming.download.ExternalPlayers.play(ctx, done);
            else l.onClick(ep, num);
        });
        h.playArea.setOnLongClickListener(v -> { if (picking) togglePick(num); else showOptions(ep, num); return true; });
        h.dlIcon.setVisibility(dl != null ? View.VISIBLE : View.GONE);
        h.dlIcon.setOnClickListener(v -> {
            if (dl == null) return;
            if (picking) { togglePick(num); return; }
            if (downloadedSet.contains(num)) {
                DownloadItem got = DownloadManager2.completed(ctx, tmdbId, type, season, num);
                if (got != null) com.fountainhome.streaming.download.ExternalPlayers.play(ctx, got);
                return;
            }
            dl.onDownload(ep, num);
            h.dlIcon.setImageResource(R.drawable.ic_download);
            h.dlIcon.setAlpha(0.3f);
        });
    }
    private void showOptions(final Models.Episode ep, final int num) {
        final boolean seen = EpisodeTracker.isWatched(ctx, tmdbId, type, season, num);
        final boolean mark = EpisodeTracker.isBookmarked(ctx, tmdbId, type, season, num);
        final DownloadItem dl = DownloadManager2.completed(ctx, tmdbId, type, season, num);
        final boolean movie = "movie".equals(type);
        java.util.List<String> o = new java.util.ArrayList<>();
        o.add(seen ? "Mark as not watched" : "Mark as watched");
        if (!movie) { o.add("Mark previous episodes as watched"); o.add(mark ? "Remove bookmark" : "Bookmark episode"); }
        if (dl != null) { o.add("Subtitles\u2026"); o.add("Delete download"); }
        final int subAt = movie ? 1 : 3, delAt = movie ? 2 : 4;
        final int pickAt = o.size();
        if (!movie) o.add("Select several");
        new androidx.appcompat.app.AlertDialog.Builder(ctx).setTitle(movie ? "Movie" : "Episode " + num).setItems(o.toArray(new String[0]), (d, w) -> {
            if (!movie && w == pickAt) { togglePick(num); return; }
            if (w == subAt && dl != null) { com.fountainhome.streaming.ui.SubtitleDialog.show(ctx, dl); return; }
            if (w == delAt && dl != null) {
                new androidx.appcompat.app.AlertDialog.Builder(ctx).setMessage("Delete the downloaded file?")
                    .setPositiveButton("Delete", (x, y) -> { DownloadManager2.delete(ctx.getApplicationContext(), dl); loadDownloads(); })
                    .setNegativeButton("Cancel", null).show();
                return;
            }
            if (w == 0) EpisodeTracker.setWatched(ctx, tmdbId, type, season, num, !seen);
            else if (w == 1) EpisodeTracker.setWatchedUpTo(ctx, tmdbId, type, season, num - 1);
            else EpisodeTracker.toggleBookmark(ctx, tmdbId, type, season, num);
            notifyDataSetChanged();
            if (onChanged != null) onChanged.run();
        }).show();
    }
    @Override public int getItemCount() { return Math.min(limit, eps.size()); }
    static class VH extends RecyclerView.ViewHolder {
        TextView num, title, overview, duration;
        ImageView thumb, dlIcon;
        View progress, playArea;
        VH(View v) {
            super(v);
            num = v.findViewById(R.id.ep_number);
            title = v.findViewById(R.id.ep_title);
            overview = v.findViewById(R.id.ep_overview);
            duration = v.findViewById(R.id.ep_duration);
            thumb = v.findViewById(R.id.ep_thumbnail);
            dlIcon = v.findViewById(R.id.download_icon);
            progress = v.findViewById(R.id.ep_progress);
            // Play area = everything except download icon
            playArea = v.findViewById(R.id.play_area);
        }
    }
}
