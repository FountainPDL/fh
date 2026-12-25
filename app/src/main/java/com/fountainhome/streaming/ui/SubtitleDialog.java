package com.fountainhome.streaming.ui;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.fountainhome.streaming.download.DownloadItem;
import com.fountainhome.streaming.download.SubtitleFetcher;

import java.io.File;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

/** Manual subtitles for a downloaded episode: get another language, use your own file, or remove them. */
public final class SubtitleDialog {
    private SubtitleDialog() {}

    public static void show(final Context ctx, final DownloadItem d) {
        if (d == null || d.localPath == null) return;
        final File video = new File(d.localPath);
        String cur = SubtitleFetcher.describe(video);
        final boolean online = true;
        String[] o = {online ? "Download subtitles (choose language)" : "Download subtitles (choose language)",
            "Choose a subtitle file from your phone", "Remove subtitles"};
        // (a message would hide the list of choices, so the state goes in the title)
        new AlertDialog.Builder(ctx).setTitle(cur == null ? "Subtitles: none yet" : "Subtitles: " + cur)
            .setItems(o, (x, w) -> {
                if (w == 0) {
                    if (online) pickLanguage(ctx, d, video);
                    else Toast.makeText(ctx, "Online subtitle lookup works for movies and TV. For anime, choose a file instead.", Toast.LENGTH_LONG).show();
                } else if (w == 1) {
                    Intent i = new Intent(ctx, SubtitlePickActivity.class);
                    i.putExtra(SubtitlePickActivity.EXTRA_DOWNLOAD_ID, d.id);
                    ctx.startActivity(i);
                } else {
                    SubtitleFetcher.deleteFor(video);
                    Toast.makeText(ctx, "Subtitles removed", Toast.LENGTH_SHORT).show();
                }
            }).setNegativeButton("Close", null).show();
    }

    private static void pickLanguage(final Context ctx, final DownloadItem d, final File video) {
        final String[][] langs = SubtitleFetcher.LANGS;
        String[] names = new String[langs.length];
        for (int i = 0; i < langs.length; i++) names[i] = langs[i][1];
        new AlertDialog.Builder(ctx).setTitle("Language").setItems(names, (x, w) -> {
            final String code = langs[w][0], name = langs[w][1];
            Toast.makeText(ctx, "Looking for " + name + " subtitles…", Toast.LENGTH_SHORT).show();
            final Context app = ctx.getApplicationContext();
            new Thread(() -> {
                OkHttpClient http = new OkHttpClient.Builder()
            .dns(com.fountainhome.streaming.SafeDns.INSTANCE).connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build();
                final File f = "anime".equals(d.type) ? SubtitleFetcher.saveAnime(http, d.title, d.episode, video, code)
                    : SubtitleFetcher.saveManual(http, d.type, d.tmdbId, d.imdbId, d.season, d.episode, video, code);
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    Toast.makeText(app, f != null ? name + " subtitles saved" : "No " + name + " subtitles found for this one. You can choose a subtitle file from your phone instead.", Toast.LENGTH_LONG).show());
            }, "fh-sub-manual").start();
        }).setNegativeButton("Cancel", null).show();
    }
}
