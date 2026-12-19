package com.fountainhome.streaming.service;

import android.content.Context;
import android.content.SharedPreferences;

import com.fountainhome.streaming.ui.viewmodel.ContentItem;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Secret entries. They are taken out of every normal list (library, history, continue watching) and live
 * only here, behind a PIN. The entrance is not shown anywhere: long-press the "Library" title.
 */
public final class PrivateLibrary {
    private PrivateLibrary() {}

    private static final Gson GSON = new Gson();
    private static SharedPreferences p(Context c) { return c.getSharedPreferences("fh_private", 0); }

    // ---- PIN

    public static boolean hasPin(Context c) { return p(c).getString("pin", null) != null; }

    private static String hash(Context c, String pin) {
        try {
            String salt = p(c).getString("salt", null);
            if (salt == null) {
                salt = Long.toHexString(System.nanoTime()) + Long.toHexString(new java.util.Random().nextLong());
                p(c).edit().putString("salt", salt).apply();
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((salt + ":" + pin).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return pin; }
    }

    public static void setPin(Context c, String pin) { p(c).edit().putString("pin", hash(c, pin)).apply(); }
    public static boolean checkPin(Context c, String pin) { String h = p(c).getString("pin", null); return h != null && h.equals(hash(c, pin)); }
    public static void removePin(Context c) { p(c).edit().remove("pin").apply(); }

    // ---- entries

    public static List<ContentItem> items(Context c) {
        try {
            List<ContentItem> l = JsonCache.list("private", p(c).getString("items", "[]"), new TypeToken<List<ContentItem>>() { }.getType(), GSON);
            return l != null ? l : new ArrayList<ContentItem>();
        } catch (Exception e) { return new ArrayList<>(); }
    }

    private static volatile java.util.Set<String> KEYS = new java.util.HashSet<>();

    /** Loads which titles are hidden so every list can leave them out without touching storage. Called once at start-up. */
    public static void init(Context c) { reload(c); }

    private static void reload(Context c) {
        java.util.Set<String> k = new java.util.HashSet<>();
        for (ContentItem i : items(c)) k.add(i.mediaType + ":" + i.id);
        KEYS = k;
    }

    /** 18+ sites give their titles a negative id: their downloads belong to the private library even before the title is moved there. */
    public static boolean isPrivateDownload(int id, String type) { return isHidden(id, type) || ("anime".equals(type) && id < 0); }

    public static boolean isHidden(int id, String type) { return KEYS.contains(type + ":" + id); }

    /** The list without the hidden titles. */
    public static List<ContentItem> filter(List<ContentItem> l) {
        if (l == null || KEYS.isEmpty()) return l;
        List<ContentItem> out = new ArrayList<>(l.size());
        for (ContentItem i : l) if (!isHidden(i.id, i.mediaType)) out.add(i);
        return out;
    }

    private static void put(Context c, List<ContentItem> l) { p(c).edit().putString("items", GSON.toJson(l)).apply(); reload(c); }

    public static boolean contains(Context c, int id, String type) {
        for (ContentItem i : items(c)) if (i.id == id && eq(i.mediaType, type)) return true;
        return false;
    }

    /** Takes the title out of every normal list and hides it here. */
    public static void hide(Context c, ContentItem item) {
        List<ContentItem> l = items(c);
        boolean have = false;
        for (ContentItem i : l) if (i.id == item.id && eq(i.mediaType, item.mediaType)) have = true;
        if (!have) { l.add(0, item); put(c, l); }
        for (String list : new String[]{LibraryManager.WATCHLIST, LibraryManager.FAVORITES, LibraryManager.CONTINUE})
            LibraryManager.remove(c, item.id, item.mediaType, list);
        List<HistoryLog.Entry> h = HistoryLog.get(c);
        for (HistoryLog.Entry e : h) if (e.id == item.id && eq(e.type, item.mediaType)) HistoryLog.remove(c, e);
    }

    /** Brings the title back as a normal watch-list entry. */
    public static void unhide(Context c, ContentItem item) {
        List<ContentItem> l = items(c);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).id == item.id && eq(l.get(i).mediaType, item.mediaType)) l.remove(i);
        put(c, l);
        LibraryManager.add(c, item, LibraryManager.WATCHLIST);
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }
}
