package com.fountainhome.streaming.download;

import android.content.Context;

import com.fountainhome.streaming.anime.AniListClient;
import com.fountainhome.streaming.service.OfflineStore;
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
 * The download list and saved pages live in the app's private storage, which a reinstall or "clear data" wipes while
 * the videos stay in their folder. So every title folder also keeps one small file, "title.fhmeta": what the title is
 * (ids, poster, overview), which episode each video file is, and, when the page was saved, the whole saved page
 * (episode list, names, similar titles). At launch the folders are read and anything missing is put back.
 */
public final class DownloadRecovery {
    private DownloadRecovery() {}
    private static final Gson GSON = new Gson();
    private static final Object LOCK = new Object();
    private static final Pattern EP = Pattern.compile("S(\\d{1,3})E(\\d{1,4})", Pattern.CASE_INSENSITIVE);
    static final String META = "title.fhmeta";

    /** What one title folder remembers. */
    static final class Meta {
        int v = 1;
        String type, title, posterPath, backdropPath, imdbId, overview;
        int tmdbId;
        double rating;
        List<Ep> episodes = new ArrayList<>();
        OfflineStore.Saved page;
    }

    static final class Ep {
        int season, episode;
        String file;
        long addedAt;
    }

    // ------------------------------------------------------------------ reading and writing the title file

    private static Meta read(File dir) {
        File f = new File(dir, META);
        if (!f.isFile()) return null;
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            Meta m = GSON.fromJson(r, Meta.class);
            if (m != null && m.episodes == null) m.episodes = new ArrayList<>();
            return m;
        } catch (Throwable t) { return null; }
    }

    private static void write(File dir, Meta m) {
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File f = new File(dir, META), tmp = new File(dir, META + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(GSON.toJson(m).getBytes(StandardCharsets.UTF_8)); }
            if (f.exists()) f.delete();
            tmp.renameTo(f);
        } catch (Throwable ignored) { }
    }

    private static void fill(Meta m, DownloadItem it) {
        m.type = it.type; m.tmdbId = it.tmdbId; m.title = it.title;
        if (it.posterPath != null) m.posterPath = it.posterPath;
        if (it.backdropPath != null) m.backdropPath = it.backdropPath;
        if (it.imdbId != null) m.imdbId = it.imdbId;
        if (it.overview != null) m.overview = it.overview;
        if (it.rating > 0) m.rating = it.rating;
    }

    /** A finished download: remember it in its title folder. Never throws. */
    public static void recordDownload(DownloadItem it) {
        try {
            if (it == null || it.localPath == null) return;
            File v = new File(it.localPath);
            File dir = v.getParentFile();
            if (!v.isFile() || dir == null) return;
            synchronized (LOCK) {
                Meta m = read(dir);
                if (m == null) m = new Meta();
                fill(m, it);
                Ep e = null;
                for (Ep x : m.episodes) if (x.season == it.season && x.episode == it.episode) e = x;
                if (e == null) { e = new Ep(); m.episodes.add(e); }
                e.season = it.season; e.episode = it.episode; e.file = v.getName(); e.addedAt = it.addedAt;
                write(dir, m);
            }
        } catch (Throwable ignored) { }
    }

    /** A download was deleted: take its episode out of the title file, and the file itself once nothing is left in it. */
    public static void forget(DownloadItem it) {
        try {
            if (it == null || it.localPath == null) return;
            File dir = new File(it.localPath).getParentFile();
            if (dir == null) return;
            synchronized (LOCK) {
                Meta m = read(dir);
                if (m == null) return;
                String name = new File(it.localPath).getName();
                for (int i = m.episodes.size() - 1; i >= 0; i--) {
                    Ep x = m.episodes.get(i);
                    if (name.equals(x.file) || (x.season == it.season && x.episode == it.episode)) m.episodes.remove(i);
                }
                if (m.episodes.isEmpty() && m.page == null) new File(dir, META).delete(); else write(dir, m);
            }
        } catch (Throwable ignored) { }
    }

    /** A page was saved for offline: keep a copy of it in the title's folder too (survives a reinstall). */
    public static void savePage(Context ctx, OfflineStore.Saved s) {
        try {
            if (s == null || s.item == null || s.item.title == null) return;
            File dir = new File(DownloadManager2.offlineRoot(ctx), DownloadManager2.safeName(s.item.title));
            synchronized (LOCK) {
                Meta m = findFolderMeta(ctx, s.item.mediaType, s.item.id, dir);
                File home = m == null ? dir : lastDir;
                if (m == null) m = new Meta();
                m.type = s.item.mediaType; m.tmdbId = s.item.id; m.title = s.item.title;
                m.posterPath = s.item.posterPath; m.backdropPath = s.item.backdropPath; m.overview = s.item.overview; m.rating = s.item.rating;
                m.page = s;
                write(home, m);
            }
        } catch (Throwable ignored) { }
    }

    /** The saved page was removed: drop it from the title file as well. */
    public static void removePage(Context ctx, String type, int id) {
        try {
            synchronized (LOCK) {
                File[] dirs = DownloadManager2.offlineRoot(ctx).listFiles();
                if (dirs == null) return;
                for (File d : dirs) {
                    Meta m = read(d);
                    if (m == null || m.page == null || m.tmdbId != id || !String.valueOf(type).equals(m.type)) continue;
                    m.page = null;
                    if (m.episodes.isEmpty()) {
                        new File(d, META).delete();
                        String[] left = d.list();
                        if (left != null && left.length == 0) d.delete();
                    } else write(d, m);
                }
            }
        } catch (Throwable ignored) { }
    }

    private static File lastDir;

    /** The title file of this title: in the expected folder, or in any other folder that holds the same title. */
    private static Meta findFolderMeta(Context ctx, String type, int id, File expected) {
        Meta m = read(expected);
        if (m != null) { lastDir = expected; return m; }
        File[] dirs = DownloadManager2.offlineRoot(ctx).listFiles();
        if (dirs != null) for (File d : dirs) {
            Meta x = read(d);
            if (x != null && x.tmdbId == id && String.valueOf(type).equals(x.type)) { lastDir = d; return x; }
        }
        return null;
    }

    // ------------------------------------------------------------------ putting things back

    private static boolean isVideo(String n) {
        String l = n.toLowerCase(Locale.ROOT);
        if (l.contains(".audio.") || l.contains(".part") || l.contains(".convert.") || l.contains(".original.")) return false;
        return l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".webm") || l.endsWith(".m4v") || l.endsWith(".ts") || l.endsWith(".mov");
    }

    private static String key(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    /** Puts videos and saved pages found in the download folders back. Blocking. Returns how many downloads were added. */
    public static int restore(Context ctx) {
        Context app = ctx.getApplicationContext();
        int added = 0;
        synchronized (LOCK) {
            try {
                DownloadDao dao = AppDatabase.get(app).downloadDao();
                Set<String> known = new HashSet<>();
                List<DownloadItem> have = dao.getCompletedNow();
                for (DownloadItem d : have) if (d.localPath != null) known.add(d.localPath);

                // a conversion that went wrong left "<name>.original.<ext>" beside a missing or tiny result: take the original back
                for (DownloadItem d : have) {
                    if (d.localPath == null) continue;
                    File cur = new File(d.localPath);
                    File dir = cur.getParentFile();
                    if (dir == null || !dir.isDirectory()) continue;
                    String nm = cur.getName();
                    int dot = nm.lastIndexOf('.');
                    String stem = dot > 0 ? nm.substring(0, dot) : nm;
                    File[] sibs = dir.listFiles((x, n) -> n.startsWith(stem + ".original.") && isVideo(n.replace(".original.", ".")));
                    if (sibs == null || sibs.length == 0) continue;
                    File orig = sibs[0];
                    if (cur.isFile() && cur.length() >= orig.length() / 10) continue;
                    String ext = orig.getName().substring((stem + ".original").length());
                    File back = new File(dir, stem + ext);
                    if (cur.isFile() && !cur.delete()) continue;
                    if (back.exists() || !orig.renameTo(back)) continue;
                    d.localPath = back.getAbsolutePath();
                    d.totalBytes = back.length();
                    try { dao.update(d); recordDownload(d); known.add(d.localPath); added++; } catch (Throwable ignored) { }
                }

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
                        Meta m = read(dir);
                        boolean dirty = false;
                        for (File f : files) {
                            if (!f.isFile() || !isVideo(f.getName()) || f.length() <= 0) continue;
                            if (known.contains(f.getAbsolutePath())) {
                                if (m == null || !listed(m, f)) { DownloadItem d = byPath(have, f); if (d != null) { recordDownload(d); m = read(dir); } }
                                continue;
                            }
                            DownloadItem it = fromMeta(m, f);
                            if (it == null) it = guess(f, dir.getName());
                            if (it == null) continue;
                            it.localPath = f.getAbsolutePath();
                            it.status = DownloadItem.COMPLETED;
                            it.progress = 100;
                            it.totalBytes = f.length();
                            if (it.addedAt <= 0) it.addedAt = f.lastModified();
                            DownloadItem dup = dao.find(it.tmdbId, it.type, it.season, it.episode);
                            if (dup != null) {
                                // the list still points at a file that is gone: use this one
                                if (dup.localPath == null || !new File(dup.localPath).isFile()) {
                                    dup.localPath = f.getAbsolutePath();
                                    dup.status = DownloadItem.COMPLETED;
                                    dup.progress = 100;
                                    dup.totalBytes = f.length();
                                    dao.update(dup);
                                    recordDownload(dup);
                                    m = read(dir);
                                    known.add(dup.localPath);
                                    added++;
                                }
                                continue;
                            }
                            dao.insert(it);
                            recordDownload(it);
                            m = read(dir);
                            known.add(it.localPath);
                            added++;
                        }
                        // a saved page kept in the folder comes back too
                        if (m != null && m.page != null && m.page.item != null && !OfflineStore.isSaved(app, m.page.item.mediaType, m.page.item.id)) {
                            OfflineStore.restore(app, m.page);
                        }
                    }
                }
                // per-file ".fhmeta" files from 1.65 are no longer needed once their title file exists
                for (File root : roots) {
                    File[] dirs = root == null ? null : root.listFiles();
                    if (dirs != null) for (File dir : dirs) {
                        File[] old = dir.isDirectory() && new File(dir, META).isFile() ? dir.listFiles((x, n) -> n.endsWith(".fhmeta") && !n.equals(META)) : null;
                        if (old != null) for (File o : old) o.delete();
                    }
                }
            } catch (Throwable ignored) { }
        }
        return added;
    }

    private static DownloadItem byPath(List<DownloadItem> l, File f) {
        for (DownloadItem d : l) if (f.getAbsolutePath().equals(d.localPath)) return d;
        return null;
    }

    private static boolean listed(Meta m, File f) {
        for (Ep e : m.episodes) if (f.getName().equals(e.file)) return true;
        return false;
    }

    private static DownloadItem fromMeta(Meta m, File video) {
        // the 1.65 per-file form: "<video name>.fhmeta" holding the download itself
        File old = new File(video.getParentFile(), video.getName().replaceFirst("\\.[^.]+$", "") + ".fhmeta");
        if (old.isFile() && !old.getName().equals(META)) {
            try (InputStreamReader r = new InputStreamReader(new FileInputStream(old), StandardCharsets.UTF_8)) {
                DownloadItem it = GSON.fromJson(r, DownloadItem.class);
                if (it != null && it.type != null && it.title != null) { it.id = 0; return it; }
            } catch (Throwable ignored) { }
        }
        if (m == null || m.type == null || m.title == null) return null;
        DownloadItem it = new DownloadItem();
        it.type = m.type; it.tmdbId = m.tmdbId; it.title = m.title; it.posterPath = m.posterPath; it.backdropPath = m.backdropPath;
        it.imdbId = m.imdbId; it.overview = m.overview; it.rating = m.rating;
        for (Ep e : m.episodes) if (video.getName().equals(e.file)) { it.season = e.season; it.episode = e.episode; it.addedAt = e.addedAt; return it; }
        if ("movie".equals(m.type)) { it.season = 0; it.episode = 0; return it; }
        Matcher x = EP.matcher(video.getName());
        if (x.find()) { it.season = Integer.parseInt(x.group(1)); it.episode = Integer.parseInt(x.group(2)); return it; }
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
