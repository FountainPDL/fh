package com.fountainhome.streaming.download;

import android.content.Context;

import com.fountainhome.streaming.anime.AniListClient;
import com.google.gson.Gson;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The download list lives in the app's database, which a reinstall or "clear data" wipes while the videos stay in
 * their folder. Every finished download now also gets a small "name.fhmeta" file next to the video; this finds the
 * videos that are not in the list and puts them back (from that file, or by a best guess for older downloads).
 */
public final class DownloadRecovery {
    private DownloadRecovery() {}
    private static final Gson GSON = new Gson();
    private static final Object LOCK = new Object();
    private static final Pattern EP = Pattern.compile("S(\\d{1,3})E(\\d{1,4})", Pattern.CASE_INSENSITIVE);

    public static File metaFile(File video) {
        String n = video.getName();
        int dot = n.lastIndexOf('.');
        return new File(video.getParentFile(), (dot > 0 ? n.substring(0, dot) : n) + ".fhmeta");
    }

    /** Remembers what a finished download is, next to its video. Never throws. */
    public static void writeMeta(DownloadItem it) {
        try {
            if (it == null || it.localPath == null) return;
            File v = new File(it.localPath);
            if (!v.isFile()) return;
            DownloadItem c = new DownloadItem();
            c.tmdbId = it.tmdbId; c.season = it.season; c.episode = it.episode; c.type = it.type; c.title = it.title;
            c.posterPath = it.posterPath; c.backdropPath = it.backdropPath; c.imdbId = it.imdbId; c.overview = it.overview;
            c.addedAt = it.addedAt; c.rating = it.rating;
            try (FileOutputStream o = new FileOutputStream(metaFile(v))) { o.write(GSON.toJson(c).getBytes(StandardCharsets.UTF_8)); }
        } catch (Throwable ignored) { }
    }

    private static boolean isVideo(String n) {
        String l = n.toLowerCase(Locale.ROOT);
        if (l.contains(".audio.") || l.contains(".part")) return false;
        return l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".webm") || l.endsWith(".m4v") || l.endsWith(".ts") || l.endsWith(".mov");
    }

    private static String key(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    /** Puts videos found in the download folders back into the list. Blocking. Returns how many were added. */
    public static int restore(Context ctx) {
        Context app = ctx.getApplicationContext();
        int added = 0;
        synchronized (LOCK) {
            try {
                DownloadDao dao = AppDatabase.get(app).downloadDao();
                Set<String> known = new HashSet<>();
                List<DownloadItem> have = dao.getCompletedNow();
                for (DownloadItem d : have) if (d.localPath != null) known.add(d.localPath);
                // finished downloads that predate the meta file get one now, so the next wipe cannot lose them
                for (DownloadItem d : have) if (d.localPath != null && new File(d.localPath).isFile() && !metaFile(new File(d.localPath)).isFile()) writeMeta(d);

                List<File> roots = new ArrayList<>();
                roots.add(DownloadManager2.offlineRoot(app));
                roots.add(DownloadFolder.appFolder(app));
                for (File f : DownloadFolder.appVolumes(app)) roots.add(f);
                Set<String> seenRoots = new HashSet<>();
                for (File root : roots) {
                    if (root == null || !seenRoots.add(root.getAbsolutePath())) continue;
                    File[] dirs = root.listFiles();
                    if (dirs == null) continue;
                    for (File dir : dirs) {
                        if (!dir.isDirectory()) continue;
                        File[] files = dir.listFiles();
                        if (files == null) continue;
                        for (File f : files) {
                            if (!f.isFile() || !isVideo(f.getName()) || f.length() <= 0 || known.contains(f.getAbsolutePath())) continue;
                            DownloadItem it = fromMeta(f);
                            if (it == null) it = guess(f, dir.getName());
                            if (it == null) continue;
                            it.localPath = f.getAbsolutePath();
                            it.status = DownloadItem.COMPLETED;
                            it.progress = 100;
                            it.totalBytes = f.length();
                            if (it.addedAt <= 0) it.addedAt = f.lastModified();
                            if (dao.find(it.tmdbId, it.type, it.season, it.episode) != null) continue;
                            dao.insert(it);
                            writeMeta(it);
                            known.add(it.localPath);
                            added++;
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        return added;
    }

    private static DownloadItem fromMeta(File video) {
        File m = metaFile(video);
        if (!m.isFile()) return null;
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(m), StandardCharsets.UTF_8)) {
            DownloadItem it = GSON.fromJson(r, DownloadItem.class);
            if (it != null && it.type != null && it.title != null) { it.id = 0; return it; }
        } catch (Throwable ignored) { }
        return null;
    }

    /** Older downloads: the folder is the title, "S01E05" in the name is the episode; anime are matched on AniList by name. */
    private static DownloadItem guess(File video, String folder) {
        DownloadItem it = new DownloadItem();
        it.title = folder;
        Matcher m = EP.matcher(video.getName());
        if (m.find()) {
            it.season = Integer.parseInt(m.group(1)); it.episode = Integer.parseInt(m.group(2));
            it.type = "tv";
            it.tmdbId = -(Math.abs(key(folder).hashCode() % 1_000_000_000) + 1);
            try {
                for (AniListClient.AnimeItem a : AniListClient.searchSync(folder)) {
                    String k = key(folder);
                    if (k.isEmpty()) break;
                    if (k.equals(key(a.titleEnglish)) || k.equals(key(a.titleRomaji))) {
                        it.type = "anime"; it.tmdbId = a.id; it.season = 1; it.posterPath = a.coverImage; it.backdropPath = a.bannerImage;
                        break;
                    }
                }
            } catch (Throwable ignored) { }
        } else {
            it.type = "movie"; it.season = 0; it.episode = 0;
            it.tmdbId = -(Math.abs(key(folder).hashCode() % 1_000_000_000) + 1);
        }
        return it;
    }
}
