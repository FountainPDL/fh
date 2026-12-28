package com.fountainhome.streaming.ui;

import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.Html;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.fountainhome.streaming.R;
import com.fountainhome.streaming.anime.AniListClient;
import com.fountainhome.streaming.anime.source.AnimeLookup;
import com.fountainhome.streaming.player.OfflinePlayerActivity;
import com.fountainhome.streaming.api.Models;
import com.fountainhome.streaming.databinding.ActivityWatchBinding;
import com.fountainhome.streaming.download.DownloadManager2;
import com.fountainhome.streaming.service.AppPreferences;
import com.fountainhome.streaming.service.LibraryManager;
import com.fountainhome.streaming.service.OfflineStore;
import com.fountainhome.streaming.service.WatchProgress;
import com.fountainhome.streaming.ui.adapter.EpisodeAdapter;
import com.fountainhome.streaming.ui.theme.ThemeManager;
import com.fountainhome.streaming.ui.viewmodel.ContentItem;

import java.util.ArrayList;
import java.util.List;

/** Anime details. It uses the very same layout as the movie and TV details page. */
public class AnimeDetailActivity extends BaseActivity {
    private static final String[] SERVERS = AnimeLookup.SITE_NAMES;

    private ActivityWatchBinding b;
    private int anilistId, totalEpisodes, selectedEp = 1;
    private String title, cover, banner;
    private double rating;
    private ContentItem item;
    private String desc, status, format, romaji;
    private AnimeLookup.Ref ref;
    private boolean userSaved;
    private final List<Models.Episode> eps = new ArrayList<>();
    private final List<Models.Episode> shown = new ArrayList<>();
    private EpisodeAdapter adapter;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        b = ActivityWatchBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        anilistId = getIntent().getIntExtra("anime_id", 0);
        title = getIntent().getStringExtra("title");
        cover = getIntent().getStringExtra("cover");
        banner = getIntent().getStringExtra("banner");
        desc = getIntent().getStringExtra("description");
        totalEpisodes = getIntent().getIntExtra("episodes", 0);
        rating = getIntent().getDoubleExtra("rating", 0);
        status = getIntent().getStringExtra("status");
        format = getIntent().getStringExtra("format");

        item = new ContentItem();
        item.id = anilistId; item.mediaType = "anime"; item.title = title;
        item.posterPath = cover; item.backdropPath = banner != null && !banner.isEmpty() ? banner : cover;
        item.rating = rating;
        item.isAnime = true;
        item.overview = desc; item.episodeCount = totalEpisodes; item.animeStatus = status; item.animeFormat = format;
        romaji = getIntent().getStringExtra("romaji");
        item.romajiTitle = romaji;
        ref = new AnimeLookup.Ref(anilistId, getIntent().getStringExtra("english") != null ? getIntent().getStringExtra("english") : title, romaji, totalEpisodes);
        AnimeLookup.Ref old = AnimeLookup.recall(this, anilistId, title);
        if (ref.romaji == null) ref.romaji = old.romaji;
        ref.pinSource = old.pinSource; ref.pinUrl = old.pinUrl;      // 18+ titles stay on the site they came from
        java.util.ArrayList<String> passedAlts = getIntent().getStringArrayListExtra("alts");
        if (passedAlts != null) ref.alts = passedAlts; else if (old.alts != null) ref.alts = old.alts;
        AnimeLookup.remember(this, ref);

        // a saved page fills in everything the opener did not pass (works with no network, nothing blank)
        final OfflineStore.Saved sv = anilistId > 0 ? OfflineStore.load(this, "anime", anilistId) : null;
        if (sv != null && sv.item != null) {
            if (desc == null || desc.isEmpty()) desc = sv.item.overview;
            if (status == null || status.isEmpty()) status = sv.item.animeStatus;
            if (format == null || format.isEmpty()) format = sv.item.animeFormat;
            if (rating <= 0) rating = sv.item.rating;
            if (title == null || title.isEmpty()) { title = sv.item.title; item.title = title; }
            if ((cover == null || cover.isEmpty()) && sv.item.posterPath != null) { cover = sv.item.posterPath; item.posterPath = cover; }
            if ((banner == null || banner.isEmpty()) && sv.item.backdropPath != null) { banner = sv.item.backdropPath; item.backdropPath = banner; }
            if (sv.item.romajiTitle != null && romaji == null) { romaji = sv.item.romajiTitle; item.romajiTitle = romaji; }
            Models.SeasonDetail sd1 = sv.seasons != null ? sv.seasons.get(1) : null;
            int savedCount = sv.item.episodeCount;
            if (sd1 != null && sd1.episodes != null) {
                for (Models.Episode e : sd1.episodes) {
                    if (e.name != null) epNames.put(e.episode_number, e.name);
                    if (e.still_path != null) epArt.put(e.episode_number, e.still_path);
                    savedCount = Math.max(savedCount, e.episode_number);
                }
            }
            if (totalEpisodes <= 0) totalEpisodes = savedCount;
            item.overview = desc; item.episodeCount = totalEpisodes; item.animeStatus = status; item.animeFormat = format; item.rating = rating;
        }
        b.loadingView.setVisibility(View.GONE);
        b.backBtn.setOnClickListener(v -> finish());
        Glide.with(this).load(OfflineStore.image(this, item.backdropPath, "w780"))
            .apply(new RequestOptions().diskCacheStrategy(DiskCacheStrategy.ALL)).centerCrop().into(b.backdropImage);
        Glide.with(this).load(OfflineStore.image(this, cover, "w500"))
            .apply(new RequestOptions().diskCacheStrategy(DiskCacheStrategy.ALL)).centerCrop().into(b.posterImage);
        final String pp = cover, pt = title;
        b.posterImage.setOnClickListener(v -> PosterActivity.open(this, pp, pt));
        b.titleText.setText(title != null ? title : "");

        bindInfo();

        updateStatusBadge();
        b.statusBtn.setOnClickListener(v -> showStatusDialog());
        refreshButtons();
        b.favoriteBtn.setOnClickListener(v -> { LibraryManager.toggleFavorite(this, item); refreshButtons(); });
        b.watchlistBtn.setOnClickListener(v -> {
            if (LibraryManager.isIn(this, anilistId, "anime", LibraryManager.WATCHLIST))
                LibraryManager.remove(this, anilistId, "anime", LibraryManager.WATCHLIST);
            else LibraryManager.add(this, item, LibraryManager.WATCHLIST);
            refreshButtons();
        });
        b.shareBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, (title != null ? title : "") + " — Fountain Home");
            startActivity(Intent.createChooser(i, "Share via"));
        });
        b.downloadMovieBtn.setVisibility(View.GONE);
        refreshSaveButton();
        b.downloadBtn.setOnClickListener(v -> {
            if (OfflineStore.isSaved(this, "anime", anilistId)) {
                new AlertDialog.Builder(this).setMessage("Remove the saved offline copy of this page?")
                    .setPositiveButton("Remove", (d, w) -> {
                        OfflineStore.remove(getApplicationContext(), "anime", anilistId);
                        refreshSaveButton();
                    }).setNegativeButton("Cancel", null).show();
            } else saveOffline();
        });
        b.similarSection.setVisibility(View.GONE);

        b.playBtn.setOnClickListener(v -> openPlayer(selectedEp));
        long pos = WatchProgress.get(this, anilistId, "anime", 1, 1);
        long lastEp = WatchProgress.get(this, anilistId, "anime", 1, selectedEp);
        if (pos > 10000 || lastEp > 10000) {
            b.resumeBtn.setVisibility(View.VISIBLE);
            b.resumeBtn.setOnClickListener(v -> openPlayer(selectedEp));
        }

        setupServer();
        setupDubSub();
        setupEpisodes();
        if (anilistId > 0 && (desc == null || desc.isEmpty() || totalEpisodes <= 0) && !getIntent().getBooleanExtra("offline", false)) fillMissing();
        if (anilistId > 0 && (ref.alts == null || ref.alts.isEmpty()) && !getIntent().getBooleanExtra("offline", false)) fetchNames();
        loadRealEpisodes();
        loadEpisodeArt();
        if (ref.pinSource != null) b.sourceSpinner.setVisibility(View.GONE);
        loadAiring();
        loadLanguageCounts();
        refreshTracking();
    }

    private final com.fountainhome.streaming.ui.Countdown countdown = new com.fountainhome.streaming.ui.Countdown();

    @Override protected void onResume() { super.onResume(); refreshTracking(); if (adapter != null) adapter.loadDownloads(); }
    @Override protected void onDestroy() { countdown.stop(); stopCount.set(true); super.onDestroy(); }

    private void refreshTracking() {
        final android.content.Context app = getApplicationContext();
        final int total = totalEpisodes, id = anilistId;
        new Thread(() -> {
            final String t = com.fountainhome.streaming.service.EpisodeTracker.summary(app, id, "anime", total).text();
            runOnUiThread(() -> { if (isDestroyed()) return; b.trackText.setText(t); b.trackText.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE); });
        }, "fh-track").start();
    }

    /** "Episode 12 in 2d 4h 13m 05s" for airing shows. */
    private void loadAiring() {
        if (anilistId <= 0 || getIntent().getBooleanExtra("offline", false)) return;
        AniListClient.getById(anilistId, new AniListClient.Callback<AniListClient.AnimeItem>() {
            @Override public void onSuccess(AniListClient.AnimeItem a) {
                if (isDestroyed() || a.nextAiringAt <= 0 || a.nextEp <= 0) return;
                countdown.start(b.countdownText, "Episode " + a.nextEp, a.nextAiringAt);
            }
            @Override public void onError(String e) {}
        });
    }

    private final java.util.concurrent.atomic.AtomicBoolean stopCount = new java.util.concurrent.atomic.AtomicBoolean();
    private boolean counting;

    /** Shows the cached count, or a line you tap to check (checking asks the site about every episode, so it never runs by itself). */
    private void loadLanguageCounts() {
        if ((anilistId <= 0 && ref.pinSource == null) || getIntent().getBooleanExtra("offline", false)) return;
        int[] c = AnimeLookup.cachedCount(getApplicationContext(), anilistId);
        if (c != null && (totalEpisodes <= 0 || c[2] == totalEpisodes)) { showCounts(Math.min(c[0], c[2]), Math.min(c[1], c[2]), c[2], c[2], true); return; }
        b.subdubText.setText("Subbed / dubbed episodes \u2014 tap to check");
        b.subdubText.setVisibility(View.VISIBLE);
        b.subdubText.setOnClickListener(v -> startCount());
    }

    private void startCount() {
        if (counting) return;
        counting = true;
        final android.content.Context app = getApplicationContext();
        final AnimeLookup.Ref r = ref;
        b.subdubText.setText("Checking\u2026");
        new Thread(() -> {
            try {
                AnimeLookup.countLanguages(app, r, anilistId, stopCount, (sub, dub, chk, tot, done) ->
                    runOnUiThread(() -> { if (!isDestroyed()) showCounts(sub, dub, chk, tot, done); }));
            } catch (Throwable ignored) {
                runOnUiThread(() -> { if (!isDestroyed()) b.subdubText.setText("Couldn't check \u2014 tap to retry"); });
            }
            counting = false;
        }, "fh-subdub").start();
    }

    private void showCounts(int sub, int dub, int checked, int total, boolean done) {
        b.subdubText.setText("Subbed " + sub + "  \u00B7  Dubbed " + dub + (done ? "  (of " + total + ")" : "  \u2014 checking " + checked + "/" + total));
        b.subdubText.setVisibility(View.VISIBLE);
    }

    /** Opened from a list that only knows the cover (home, history, search): fetch the rest from AniList. */
    /** Gets the English, romaji, native and synonym names so the title can be found on any site and shown with its other names. */
    private void fetchNames() {
        AniListClient.getById(anilistId, new AniListClient.Callback<AniListClient.AnimeItem>() {
            @Override public void onSuccess(AniListClient.AnimeItem a) {
                if (isDestroyed()) return;
                ref.alts = a.alts();
                if (a.titleEnglish != null && !a.titleEnglish.isEmpty()) ref.english = a.titleEnglish;
                if (a.titleRomaji != null) { ref.romaji = a.titleRomaji; romaji = a.titleRomaji; item.romajiTitle = romaji; }
                AnimeLookup.remember(AnimeDetailActivity.this, ref);
                bindInfo();
            }
            @Override public void onError(String m) { }
        });
    }

    private void fillMissing() {
        AniListClient.getById(anilistId, new AniListClient.Callback<AniListClient.AnimeItem>() {
            @Override public void onSuccess(AniListClient.AnimeItem a) {
                if (isDestroyed()) return;
                if (desc == null || desc.isEmpty()) desc = a.description;
                if (status == null || status.isEmpty()) status = a.status;
                if (format == null || format.isEmpty()) format = a.format;
                if (rating <= 0) rating = a.averageScore;
                if (a.bannerImage != null && !a.bannerImage.isEmpty() && (banner == null || banner.isEmpty())) {
                    banner = a.bannerImage; item.backdropPath = banner;
                    Glide.with(AnimeDetailActivity.this).load(OfflineStore.image(AnimeDetailActivity.this, banner, "w780")).centerCrop().into(b.backdropImage);
                }
                romaji = a.titleRomaji; item.romajiTitle = romaji;
                ref.english = a.titleEnglish != null && !a.titleEnglish.isEmpty() ? a.titleEnglish : ref.english;
                ref.romaji = romaji;
                if (ref.alts == null || ref.alts.isEmpty()) ref.alts = a.alts();
                if (a.episodes > 0 && totalEpisodes <= 0) { totalEpisodes = a.episodes; setupEpisodes(); }
                ref.episodes = totalEpisodes;
                AnimeLookup.remember(AnimeDetailActivity.this, ref);
                item.overview = desc; item.episodeCount = totalEpisodes; item.animeStatus = status; item.animeFormat = format; item.rating = rating;
                bindInfo();
            }
            @Override public void onError(String e) {}
        });
    }

    /** Replace the synthesized 1..N list with what the streaming site really has (airing shows, unknown counts). */
    private void loadRealEpisodes() {
        final android.content.Context app = getApplicationContext();
        final AnimeLookup.Ref r = ref;
        final int known = ref.episodes;
        new Thread(() -> {
            try {
                AnimeLookup.Series sr = AnimeLookup.series(app, r);
                int max = 0;
                for (com.fountainhome.streaming.anime.source.AnimeSource.Ep e : sr.episodes) max = Math.max(max, (int) e.number);
                max = Math.max(max, sr.episodes.size());
                // a site list more than twice as long as AniList's own count is a wrong match (joined seasons), not the show
                final int n = known > 0 && max > known * 2 ? 0 : max;
                runOnUiThread(() -> {
                    if (isDestroyed() || n <= 0 || n == totalEpisodes) return;
                    totalEpisodes = n; item.episodeCount = n;
                    getSharedPreferences("fh_subdub", MODE_PRIVATE).edit().remove("k4_" + anilistId).apply();
                    loadLanguageCounts();
                    eps.clear(); shown.clear();
                    for (int k = 1; k <= n; k++) {
                        eps.add(newEpisode(k));
                    }
                    shown.addAll(eps);
                    if (adapter == null) { eps.clear(); shown.clear(); setupEpisodes(); } else adapter.notifyDataSetChanged();
                    bindInfo();
                    if (OfflineStore.isSaved(AnimeDetailActivity.this, "anime", anilistId)) saveOffline(true);       // keep the saved copy current
                });
            } catch (Throwable t) { com.fountainhome.streaming.CrashLogger.log(app, "episode list " + r.english, t); }
        }, "fh-eps").start();
    }

    private final java.util.Map<Integer, String> epArt = new java.util.HashMap<>();
    private final java.util.Map<Integer, String> epNames = new java.util.HashMap<>();

    /** Every episode gets a picture: its own thumbnail when AniList has one, otherwise the show's banner/cover. */
    private Models.Episode newEpisode(int n) {
        Models.Episode e = new Models.Episode();
        e.episode_number = n;
        e.name = epNames.containsKey(n) ? epNames.get(n) : "Episode " + n;
        String art = epArt.get(n);
        if (art == null) art = banner != null && !banner.isEmpty() ? banner : cover;
        e.still_path = art;
        return e;
    }

    private void loadEpisodeArt() {
        if (anilistId <= 0) return;
        AniListClient.getById(anilistId, new AniListClient.Callback<AniListClient.AnimeItem>() {
            @Override public void onSuccess(AniListClient.AnimeItem a) {
                if (isDestroyed() || a.episodeThumbs.isEmpty() && a.episodeTitles.isEmpty()) return;
                epArt.putAll(a.episodeThumbs); epNames.putAll(a.episodeTitles);
                for (Models.Episode e : eps) {
                    if (epArt.containsKey(e.episode_number)) e.still_path = epArt.get(e.episode_number);
                    if (epNames.containsKey(e.episode_number)) e.name = epNames.get(e.episode_number);
                }
                if (adapter != null) adapter.notifyDataSetChanged();
            }
            @Override public void onError(String e) {}
        });
    }

    private void refreshSaveButton() {
        boolean saved = OfflineStore.isSaved(this, "anime", anilistId);
        b.downloadBtn.setVisibility(View.VISIBLE);
        b.downloadBtn.setImageResource(saved ? R.drawable.ic_check : R.drawable.ic_download);
        b.downloadBtn.setAlpha(1f);
    }

    private void saveOffline() { saveOffline(false); }

    private void saveOffline(final boolean quiet) {
        if (!quiet) {
            Toast.makeText(this, "Saving page for offline\u2026", Toast.LENGTH_SHORT).show();
            b.downloadBtn.setImageResource(R.drawable.ic_refresh);
            b.downloadBtn.setAlpha(0.6f);
        }
        final android.content.Context app = getApplicationContext();
        item.overview = desc; item.episodeCount = totalEpisodes; item.animeStatus = status; item.animeFormat = format; item.rating = rating;
        item.releaseDate = null;
        final OfflineStore.Saved sv = new OfflineStore.Saved();
        sv.item = item;
        Models.SeasonDetail sd = new Models.SeasonDetail();
        sd.season_number = 1; sd.name = "Episodes"; sd.episodes = new ArrayList<>(eps);
        sv.seasons.put(1, sd);
        new Thread(() -> {
            boolean ok = true;
            try { OfflineStore.save(app, sv); } catch (Throwable t) { ok = false; }
            final boolean fin = ok;
            if (quiet) return;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                refreshSaveButton();
                Toast.makeText(this, fin ? "Saved for offline \u2014 find it under More > Offline"
                    : "Could not save. Check your connection and try again.", Toast.LENGTH_LONG).show();
            });
        }, "fh-save").start();
    }

    private void bindInfo() {
        StringBuilder meta = new StringBuilder();
        if (rating > 0) meta.append(String.format("★%.1f", rating));
        if (totalEpisodes > 0) meta.append(meta.length() > 0 ? "  ·  " : "").append(totalEpisodes).append(" episodes");
        if (status != null && !status.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append(status);
        if (format != null && !format.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append(format);
        b.metaText.setText(meta);
        CharSequence body = desc != null && !desc.isEmpty() ? Html.fromHtml(desc, Html.FROM_HTML_MODE_COMPACT) : "";
        if (ref != null && ref.alts != null && !ref.alts.isEmpty()) {
            body = android.text.TextUtils.concat(body, body.length() > 0 ? "\n\n" : "", "Also known as: ", android.text.TextUtils.join("  \u00B7  ", ref.alts));
        }
        if (body.length() > 0) {
            b.overviewText.setText(body);
            b.overviewText.setVisibility(View.VISIBLE);
        }

    }

    private void setupServer() {
        ArrayAdapter<String> sa = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, SERVERS);
        sa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        b.sourceSpinner.setAdapter(sa);
        String cur = AppPreferences.getAnimeSite(this);
        for (int k = 0; k < SERVERS.length; k++) if (SERVERS[k].equals(cur)) { b.sourceSpinner.setSelection(k); break; }
        b.sourceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (SERVERS[pos].equalsIgnoreCase(AppPreferences.getAnimeSite(AnimeDetailActivity.this))) return;
                AppPreferences.setAnimeSite(AnimeDetailActivity.this, SERVERS[pos]);
                if (ref != null && ref.pinSource == null) { AnimeLookup.forget(AnimeDetailActivity.this, anilistId); loadRealEpisodes(); }
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private void setupDubSub() {
        b.dubsubRow.setVisibility(View.VISIBLE);
        b.subChip.setOnClickListener(v -> { AppPreferences.setAnimeDubSub(this, "sub"); styleDubSub(); });
        b.dubChip.setOnClickListener(v -> { AppPreferences.setAnimeDubSub(this, "dub"); styleDubSub(); });
        styleDubSub();
    }

    private void styleDubSub() {
        boolean dub = "dub".equals(AppPreferences.getAnimeDubSub(this));
        chip(b.subChip, !dub);
        chip(b.dubChip, dub);
    }

    private void chip(android.widget.TextView t, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(getResources().getDisplayMetrics().density * 18);
        g.setColor(on ? ThemeManager.accent(this) : ThemeManager.color(this, R.attr.fhSurfaceAlt));
        t.setBackground(g);
        t.setTextColor(on ? ThemeManager.color(this, R.attr.fhOnAccent) : ThemeManager.color(this, R.attr.fhText));
    }

    private void setupEpisodes() {
        if (totalEpisodes <= 0) return;
        for (int n = 1; n <= totalEpisodes; n++) {
            eps.add(newEpisode(n));
        }
        shown.addAll(eps);
        b.tvSection.setVisibility(View.VISIBLE);
        b.seasonButtonsContainer.removeAllViews();
        b.seasonButtonsContainer.setVisibility(View.VISIBLE);
        b.seasonButtonsContainer.addView(com.fountainhome.streaming.download.DownloadAll.button(this,
            com.fountainhome.streaming.service.AppPreferences.getAccentColor(this), v -> {
                List<Integer> all = new ArrayList<>();
                for (Models.Episode e : eps) all.add(e.episode_number);
                com.fountainhome.streaming.download.DownloadAll.ask(this, item, 1, all);
            }));
        b.episodeMenuBtn.setVisibility(View.GONE);
        b.epSearchBar.setVisibility(View.VISIBLE);
        b.epSearchBar.setHint("Jump to episode number");
        b.epSearchBar.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { filter(s.toString().trim()); }
            @Override public void afterTextChanged(Editable s) {}
        });
        adapter = new EpisodeAdapter(shown, (ep, num) -> { selectedEp = num; openPlayer(num); },
            (ep, num) -> startDownload(num), anilistId, "anime", 1, this).setOnChanged(this::refreshTracking);
        b.episodeListRv.setLayoutManager(new LinearLayoutManager(this));
        b.episodeListRv.setNestedScrollingEnabled(false);
        b.episodeListRv.setAdapter(adapter);
        adapter.setLimit(30).attachMore(b.episodeListRv).loadDownloads();
        com.fountainhome.streaming.download.PickBar.attach(this, adapter, item, 1);
    }

    private void filter(String q) {
        shown.clear();
        for (Models.Episode e : eps)
            if (q.isEmpty() || String.valueOf(e.episode_number).contains(q)) shown.add(e);
        adapter.notifyDataSetChanged();
    }

    /** One download: first Subbed or Dubbed (the one the episode lacks is greyed out), then the quality. */
    private void startDownload(final int ep) {
        final boolean wantDub = "dub".equals(AppPreferences.getAnimeDubSub(this));
        final android.app.AlertDialog wait = new android.app.AlertDialog.Builder(this)
            .setMessage("Checking which languages episode " + ep + " has\u2026").setCancelable(true).create();
        wait.show();
        final android.content.Context app = getApplicationContext();
        final AnimeLookup.Ref r = ref;
        new Thread(() -> {
            final boolean[] lang = AnimeLookup.languages(app, r, ep);
            final java.util.List<String> dubSites = lang != null && !lang[1] ? AnimeLookup.dubElsewhere(app, r, ep) : new java.util.ArrayList<String>();
            runOnUiThread(() -> {
                if (isDestroyed() || !wait.isShowing()) return;
                wait.dismiss();
                final boolean hasSub = lang == null || lang[0], hasDub = lang == null || lang[1];
                final String[] names = {"Subbed" + (hasSub ? "" : " \u2014 not available"), "Dubbed" + (hasDub ? "" : dubSites.isEmpty() ? " \u2014 not available yet" : " \u2014 not on this source; on " + android.text.TextUtils.join(", ", dubSites))};
                android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, names) {
                    @Override public boolean isEnabled(int pos) { return pos == 0 ? hasSub : hasDub; }
                    @Override public android.view.View getView(int pos, android.view.View v, android.view.ViewGroup parent) {
                        android.view.View row = super.getView(pos, v, parent);
                        row.setAlpha(isEnabled(pos) ? 1f : 0.35f);
                        if (row instanceof android.widget.TextView) ((android.widget.TextView) row).setTypeface(null, (pos == 1) == wantDub ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                        return row;
                    }
                };
                new AlertDialog.Builder(this).setTitle("Episode " + ep + " \u2014 which version?")
                    .setAdapter(ad, (d, which) -> {
                        if (which == 0 ? !hasSub : !hasDub) return;
                        final String chosen = which == 1 ? "dub" : "sub";
                        com.fountainhome.streaming.download.QualityPicker.choose(this, q -> {
                            DownloadManager2.enqueue(this, item, 1, ep, q, chosen);
                            Toast.makeText(this, ("dub".equals(chosen) ? "Dubbed" : "Subbed") + " download queued \u2014 see More > Offline", Toast.LENGTH_LONG).show();
                        });
                    })
                    .setNegativeButton("Cancel", null).show();
            });
        }, "fh-ep-lang").start();
    }

    private void openPlayer(int ep) {
        Intent i = new Intent(this, OfflinePlayerActivity.class);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_ANIME_ID, anilistId);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_EPISODE, ep);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_TOTAL, totalEpisodes);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_TITLE, title != null ? title : "");
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_ROMAJI, romaji);
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_POSTER, cover != null ? cover : "");
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_BACKDROP, banner != null ? banner : "");
        i.putExtra(OfflinePlayerActivity.EXTRA_STREAM_RATING, rating);
        startActivity(i);
        AppPreferences.setItemStatus(this, anilistId, "anime", AppPreferences.STATUS_WATCH);
        updateStatusBadge();
    }

    private void refreshButtons() {
        b.favoriteBtn.setAlpha(LibraryManager.isIn(this, anilistId, "anime", LibraryManager.FAVORITES) ? 1f : 0.4f);
        b.watchlistBtn.setAlpha(LibraryManager.isIn(this, anilistId, "anime", LibraryManager.WATCHLIST) ? 1f : 0.4f);
    }

    private void showStatusDialog() {
        String[] opts = {"Planning to Watch", "Watching", "Watched", "Dropped", "Remove Status"};
        new AlertDialog.Builder(this).setTitle("Set Status").setItems(opts, (d, w) -> {
            String[] keys = {AppPreferences.STATUS_PLAN, AppPreferences.STATUS_WATCH,
                AppPreferences.STATUS_DONE, AppPreferences.STATUS_DROP, AppPreferences.STATUS_NONE};
            AppPreferences.setItemStatus(this, anilistId, "anime", keys[w]);
            updateStatusBadge();
            Toast.makeText(this, "Status: " + opts[w], Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void updateStatusBadge() {
        String st = AppPreferences.getItemStatus(this, anilistId, "anime");
        b.statusBtn.setText(ThemeManager.statusLabel(st));
        b.statusBtn.setTextColor(ThemeManager.statusColor(this, st));
    }
}
