package com.fountainhome.streaming.service;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The local source: movies, shows and anime the user keeps on the phone. Folders and files are picked
 * with the system picker (access is remembered), episodes are worked out from the file names.
 */
public final class LocalLibrary {
    private LocalLibrary() {}

    public static class Video {
        public String name, uri;
        public int season = 1, episode;
        public long size;
    }

    public static class Entry {
        public int id;                 // negative, so it can never clash with a TMDB or AniList id
        public String title;
        public String kind = "tv";     // movie | tv | anime
        public String source;          // the folder it was scanned from (null for single files)
        public List<Video> videos = new ArrayList<>();
    }

    private static final Gson GSON = new Gson();
    private static final String PREFS = "fh_local";

    private static final Pattern[] EP = {
        Pattern.compile("(?i)s(\\d{1,2})\\s*[ ._-]?\\s*e(\\d{1,4})"),
        Pattern.compile("(?i)\\b(\\d{1,2})x(\\d{2,3})\\b"),
        Pattern.compile("(?i)(?:episode|ep|e)[ ._-]?(\\d{1,4})(?!\\d)"),
        Pattern.compile("[ ._\\-\\[(](\\d{1,3})(?:v\\d)?[ ._\\-\\])]"),
    };
    private static final Pattern SEASON_DIR = Pattern.compile("(?i)(?:season|series|s)[ ._-]?(\\d{1,2})");

    // ---- storage

    public static List<Entry> all(Context c) {
        try {
            List<Entry> l = GSON.fromJson(c.getSharedPreferences(PREFS, 0).getString("entries", "[]"), new TypeToken<List<Entry>>() { }.getType());
            return l != null ? l : new ArrayList<Entry>();
        } catch (Exception e) { return new ArrayList<>(); }
    }

    public static Entry get(Context c, int id) {
        for (Entry e : all(c)) if (e.id == id) return e;
        return null;
    }

    private static void put(Context c, List<Entry> l) { c.getSharedPreferences(PREFS, 0).edit().putString("entries", GSON.toJson(l)).apply(); }

    public static void save(Context c, Entry e) {
        List<Entry> l = all(c);
        for (int i = 0; i < l.size(); i++) if (l.get(i).id == e.id) { l.set(i, e); put(c, l); return; }
        l.add(0, e);
        put(c, l);
    }

    public static void remove(Context c, int id) {
        List<Entry> l = all(c);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id == id) l.remove(i);
        put(c, l);
    }

    private static int newId(String seed) {
        int h = seed.hashCode();
        return h > 0 ? -h : h == Integer.MIN_VALUE ? -1 : h == 0 ? -1 : h;
    }

    // ---- adding

    /** A picked folder. Returns the titles created (a folder without videos of its own becomes one title per sub-folder). */
    public static List<Entry> addFolder(Context c, Uri tree) {
        try { c.getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Throwable ignored) { }
        List<Entry> made = new ArrayList<>();
        String rootDoc = DocumentsContract.getTreeDocumentId(tree);
        List<Child> kids = children(c, tree, rootDoc);
        List<Video> direct = new ArrayList<>();
        List<Child> dirs = new ArrayList<>();
        for (Child k : kids) { if (k.dir) dirs.add(k); else if (isVideo(k.name, k.mime)) direct.add(toVideo(tree, k, null)); }
        boolean directHasVideo = !direct.isEmpty();
        if (!directHasVideo && !dirs.isEmpty()) {
            for (Child d : dirs) {
                List<Video> v = new ArrayList<>();
                scan(c, tree, d.id, d.name, v, 0);
                if (!v.isEmpty()) made.add(build(c, d.name, v, tree.toString() + "|" + d.id));
            }
            if (!made.isEmpty()) return made;
        }
        List<Video> v = new ArrayList<>(direct);
        for (Child d : dirs) scan(c, tree, d.id, d.name, v, 0);
        if (!v.isEmpty()) made.add(build(c, niceName(displayName(c, tree, rootDoc)), v, tree.toString()));
        return made;
    }

    /** Picked individual files (each file becomes its own movie, or all together when asked). */
    public static List<Entry> addFiles(Context c, List<Uri> files, boolean oneTitle, String title) {
        List<Video> vids = new ArrayList<>();
        for (Uri u : files) {
            try { c.getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Throwable ignored) { }
            Video v = new Video();
            v.uri = u.toString();
            v.name = queryName(c, u);
            v.size = querySize(c, u);
            vids.add(v);
        }
        List<Entry> made = new ArrayList<>();
        if (vids.isEmpty()) return made;
        if (oneTitle && vids.size() > 1) {
            made.add(build(c, title != null && !title.isEmpty() ? title : niceName(vids.get(0).name), vids, null));
        } else {
            for (Video v : vids) {
                List<Video> one = new ArrayList<>();
                one.add(v);
                Entry e = build(c, niceName(v.name), one, null);
                e.kind = "movie";
                save(c, e);
                made.add(e);
            }
            return made;
        }
        return made;
    }

    private static Entry build(Context c, String title, List<Video> v, String source) {
        parseEpisodes(v);
        Entry e = new Entry();
        e.title = title;
        e.source = source;
        e.videos = v;
        e.kind = v.size() == 1 ? "movie" : "tv";
        e.id = newId((source != null ? source : title) + title);
        Entry old = get(c, e.id);
        if (old != null) e.kind = old.kind;
        save(c, e);
        return e;
    }

    /** Re-reads a folder-based title so new files show up. */
    public static void rescan(Context c, Entry e) {
        if (e.source == null) return;
        try {
            Uri tree; String doc;
            if (e.source.contains("|")) {
                String[] p = e.source.split("\\|", 2);
                tree = Uri.parse(p[0]); doc = p[1];
            } else { tree = Uri.parse(e.source); doc = DocumentsContract.getTreeDocumentId(tree); }
            List<Video> v = new ArrayList<>();
            for (Child k : children(c, tree, doc)) if (k.dir) scan(c, tree, k.id, k.name, v, 0); else if (isVideo(k.name, k.mime)) v.add(toVideo(tree, k, null));
            if (v.isEmpty()) return;
            parseEpisodes(v);
            e.videos = v;
            save(c, e);
        } catch (Throwable ignored) { }
    }

    // ---- scanning

    private static class Child { String id, name, mime; boolean dir; long size; }

    private static List<Child> children(Context c, Uri tree, String docId) {
        List<Child> out = new ArrayList<>();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor q = c.getContentResolver().query(kids, new String[]{
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
            if (q == null) return out;
            while (q.moveToNext()) {
                Child k = new Child();
                k.id = q.getString(0); k.name = q.getString(1); k.mime = q.getString(2);
                k.size = q.isNull(3) ? 0 : q.getLong(3);
                k.dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(k.mime);
                out.add(k);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static void scan(Context c, Uri tree, String docId, String path, List<Video> out, int depth) {
        if (depth > 4) return;
        for (Child k : children(c, tree, docId)) {
            if (k.dir) scan(c, tree, k.id, path + "/" + k.name, out, depth + 1);
            else if (isVideo(k.name, k.mime)) out.add(toVideo(tree, k, path));
        }
    }

    private static Video toVideo(Uri tree, Child k, String dirPath) {
        Video v = new Video();
        v.name = k.name; v.size = k.size;
        v.uri = DocumentsContract.buildDocumentUriUsingTree(tree, k.id).toString();
        if (dirPath != null) {
            Matcher m = SEASON_DIR.matcher(dirPath.substring(dirPath.lastIndexOf('/') + 1));
            if (m.find()) v.season = Integer.parseInt(m.group(1));
        }
        return v;
    }

    private static boolean isVideo(String name, String mime) {
        if (mime != null && mime.startsWith("video/")) return true;
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String e : new String[]{".mp4", ".mkv", ".avi", ".webm", ".mov", ".m4v", ".ts", ".flv", ".wmv", ".3gp", ".mpg", ".mpeg"}) if (n.endsWith(e)) return true;
        return false;
    }

    private static String displayName(Context c, Uri tree, String docId) {
        Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
        try (Cursor q = c.getContentResolver().query(doc, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst()) return q.getString(0);
        } catch (Throwable ignored) { }
        return "Local videos";
    }

    private static String queryName(Context c, Uri u) {
        try (Cursor q = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        } catch (Throwable ignored) { }
        String p = u.getLastPathSegment();
        return p != null ? p : "Video";
    }

    private static long querySize(Context c, Uri u) {
        try (Cursor q = c.getContentResolver().query(u, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (q != null && q.moveToFirst() && !q.isNull(0)) return q.getLong(0);
        } catch (Throwable ignored) { }
        return 0;
    }

    // ---- names

    public static String niceName(String raw) {
        String n = raw == null ? "" : raw;
        int dot = n.lastIndexOf('.');
        if (dot > 0 && n.length() - dot <= 5) n = n.substring(0, dot);
        n = n.replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)", " ").replaceAll("[._]", " ");
        n = n.replaceAll("(?i)\\b(1080p|720p|480p|2160p|4k|bluray|brrip|webrip|web-dl|hdtv|x264|x265|h264|h265|hevc|aac|dual audio|multi)\\b.*", " ");
        n = n.replaceAll("(?i)\\bs\\d{1,2}\\s*e\\d{1,4}.*", " ").replaceAll("\\s+", " ").trim();
        return n.isEmpty() ? raw : n;
    }

    /** Works out season and episode of each file from its name; files without a number follow their sort order. */
    public static void parseEpisodes(List<Video> v) {
        boolean all = true;
        for (Video x : v) {
            int season = x.season, ep = 0;
            String n = x.name == null ? "" : x.name;
            int dot = n.lastIndexOf('.');
            if (dot > 0) n = n.substring(0, dot);
            Matcher m = EP[0].matcher(n);
            if (m.find()) { season = Integer.parseInt(m.group(1)); ep = Integer.parseInt(m.group(2)); }
            else if ((m = EP[1].matcher(n)).find()) { season = Integer.parseInt(m.group(1)); ep = Integer.parseInt(m.group(2)); }
            else if ((m = EP[2].matcher(n)).find()) ep = Integer.parseInt(m.group(1));
            else {
                String s = " " + n + " ";
                m = EP[3].matcher(s);
                int pick = 0;
                while (m.find()) {
                    int val = Integer.parseInt(m.group(1));
                    if (val == 264 || val == 265 || val == 480 || val == 720 || val == 1080) continue;
                    pick = val;
                }
                ep = pick;
            }
            x.season = season; x.episode = ep;
            if (ep <= 0) all = false;
        }
        Collections.sort(v, (a, b) -> {
            if (a.season != b.season) return Integer.compare(a.season, b.season);
            if (a.episode != b.episode) return Integer.compare(a.episode, b.episode);
            return String.CASE_INSENSITIVE_ORDER.compare(a.name == null ? "" : a.name, b.name == null ? "" : b.name);
        });
        if (!all || v.size() == 1) {
            int k = 1;
            for (Video x : v) x.episode = k++;
        }
    }
}
