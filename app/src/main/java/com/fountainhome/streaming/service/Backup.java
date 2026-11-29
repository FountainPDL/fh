package com.fountainhome.streaming.service;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.util.Map;

/**
 * Everything personal in one small file: library lists, watched / bookmarked episodes, history, progress,
 * private library (PIN stays hashed), local titles, watch time and settings. Downloaded videos are not included.
 */
public final class Backup {
    private Backup() {}

    private static final int VERSION = 1;

    private static boolean wanted(String name) {
        String n = name.toLowerCase();
        return !(n.contains("androidx") || n.contains("google") || n.contains("webview") || n.contains("firebase")
            || n.equals("fh_release") || n.equals("fh_subdub") || n.equals("anime_lookup") || n.contains("crash"));
    }

    public static String export(Context c) {
        JsonObject root = new JsonObject();
        root.addProperty("app", "fountain-home");
        root.addProperty("version", VERSION);
        root.addProperty("created", System.currentTimeMillis());
        JsonObject prefs = new JsonObject();
        File dir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".xml")) continue;
            name = name.substring(0, name.length() - 4);
            if (!wanted(name)) continue;
            SharedPreferences p = c.getSharedPreferences(name, 0);
            JsonObject o = new JsonObject();
            for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
                Object v = e.getValue();
                JsonObject cell = new JsonObject();
                if (v instanceof Boolean) { cell.addProperty("t", "b"); cell.addProperty("v", (Boolean) v); }
                else if (v instanceof Integer) { cell.addProperty("t", "i"); cell.addProperty("v", (Integer) v); }
                else if (v instanceof Long) { cell.addProperty("t", "l"); cell.addProperty("v", (Long) v); }
                else if (v instanceof Float) { cell.addProperty("t", "f"); cell.addProperty("v", (Float) v); }
                else if (v instanceof String) { cell.addProperty("t", "s"); cell.addProperty("v", (String) v); }
                else if (v instanceof java.util.Set) {
                    cell.addProperty("t", "set");
                    JsonArray a = new JsonArray();
                    for (Object x : (java.util.Set<?>) v) a.add(String.valueOf(x));
                    cell.add("v", a);
                } else continue;
                o.add(e.getKey(), cell);
            }
            prefs.add(name, o);
        }
        root.add("prefs", prefs);
        return new Gson().toJson(root);
    }

    /** Returns how many settings files were restored, or -1 when the file is not one of ours. */
    public static int restore(Context c, String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!root.has("app") || !"fountain-home".equals(root.get("app").getAsString())) return -1;
            JsonObject prefs = root.getAsJsonObject("prefs");
            int n = 0;
            for (Map.Entry<String, JsonElement> pe : prefs.entrySet()) {
                if (!wanted(pe.getKey())) continue;
                SharedPreferences.Editor ed = c.getSharedPreferences(pe.getKey(), 0).edit().clear();
                for (Map.Entry<String, JsonElement> e : pe.getValue().getAsJsonObject().entrySet()) {
                    JsonObject cell = e.getValue().getAsJsonObject();
                    String t = cell.get("t").getAsString();
                    JsonElement v = cell.get("v");
                    switch (t) {
                        case "b": ed.putBoolean(e.getKey(), v.getAsBoolean()); break;
                        case "i": ed.putInt(e.getKey(), v.getAsInt()); break;
                        case "l": ed.putLong(e.getKey(), v.getAsLong()); break;
                        case "f": ed.putFloat(e.getKey(), v.getAsFloat()); break;
                        case "s": ed.putString(e.getKey(), v.getAsString()); break;
                        case "set": {
                            java.util.Set<String> s = new java.util.HashSet<>();
                            for (JsonElement x : v.getAsJsonArray()) s.add(x.getAsString());
                            ed.putStringSet(e.getKey(), s);
                            break;
                        }
                        default: break;
                    }
                }
                ed.commit();
                n++;
            }
            EpisodeTracker.dropCache();
            PrivateLibrary.init(c);
            return n;
        } catch (Throwable t) { return -1; }
    }
}
