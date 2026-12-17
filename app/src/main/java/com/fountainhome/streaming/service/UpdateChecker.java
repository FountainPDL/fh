package com.fountainhome.streaming.service;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.TextView;
import android.widget.Toast;

import com.fountainhome.streaming.BuildConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Asks GitHub whether a newer release exists and tells the person (at launch, and from More > About). */
public final class UpdateChecker {
    private UpdateChecker() {}

    private static final String API = "https://api.github.com/repos/FountainPDL/fh/releases/latest";
    private static final String PREFS = "fh_update";

    public static final class Result {
        public String tag = "", notes = "", apkUrl = "", page = "";
        public boolean newer;
    }

    public interface Callback { void done(Result r, String error); }

    static boolean isNewer(String tag, String current) {
        int[] a = parts(tag), b = parts(current);
        for (int i = 0; i < 3; i++) { if (a[i] != b[i]) return a[i] > b[i]; }
        return false;
    }

    private static int[] parts(String v) {
        int[] out = new int[3];
        String[] p = String.valueOf(v).replaceFirst("^[vV]", "").split("\\.");
        for (int i = 0; i < 3 && i < p.length; i++) { try { out[i] = Integer.parseInt(p[i].replaceAll("[^0-9]", "")); } catch (NumberFormatException ignored) { } }
        return out;
    }

    /** Looks it up on a background thread; the callback runs on the screen's thread. */
    public static void check(final Activity a, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Result r = null; String err = null;
                try {
                    OkHttpClient c = new OkHttpClient.Builder().callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build();
                    Request q = new Request.Builder().url(API).header("User-Agent", "FountainHome").header("Accept", "application/vnd.github+json").build();
                    try (Response resp = c.newCall(q).execute()) {
                        if (!resp.isSuccessful() || resp.body() == null) throw new IOException("GitHub answered " + resp.code());
                        JsonObject o = JsonParser.parseString(resp.body().string()).getAsJsonObject();
                        r = new Result();
                        r.tag = o.has("tag_name") ? o.get("tag_name").getAsString() : "";
                        r.notes = o.has("body") && !o.get("body").isJsonNull() ? o.get("body").getAsString() : "";
                        r.page = o.has("html_url") ? o.get("html_url").getAsString() : "";
                        JsonArray assets = o.has("assets") ? o.getAsJsonArray("assets") : new JsonArray();
                        for (JsonElement e : assets) {
                            JsonObject s = e.getAsJsonObject();
                            if (s.get("name").getAsString().toLowerCase().endsWith(".apk")) { r.apkUrl = s.get("browser_download_url").getAsString(); break; }
                        }
                        r.newer = isNewer(r.tag, BuildConfig.VERSION_NAME);
                    }
                } catch (Exception e) { err = "No internet connection"; }
                final Result fr = r; final String fe = err;
                a.runOnUiThread(new Runnable() { @Override public void run() { if (!a.isFinishing() && !a.isDestroyed()) cb.done(fr, fe); } });
            }
        }, "fh-update").start();
    }

    /** At launch: at most once every 6 hours, and never again for a version the person chose to skip. */
    public static void promptIfNew(final Activity a) {
        final android.content.SharedPreferences p = a.getSharedPreferences(PREFS, 0);
        if (System.currentTimeMillis() - p.getLong("last", 0) < 6L * 3600 * 1000) return;
        check(a, new Callback() {
            @Override public void done(Result r, String error) {
                if (r == null) return;
                p.edit().putLong("last", System.currentTimeMillis()).apply();
                if (r.newer && !r.tag.equals(p.getString("skip", ""))) show(a, r, true);
            }
        });
    }

    public static void show(final Activity a, final Result r, boolean offerSkip) {
        TextView tv = new TextView(a);
        tv.setPadding(48, 24, 48, 8);
        tv.setTextSize(14);
        String notes = r.notes == null ? "" : r.notes.trim();
        tv.setText("You have version " + BuildConfig.VERSION_NAME + ".\n\n" + (notes.isEmpty() ? "A new version is ready to download." : notes));
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Version " + r.tag.replaceFirst("^[vV]", "") + " is available").setView(tv)
            .setPositiveButton("Update", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int w) {
                    String u = !r.apkUrl.isEmpty() ? r.apkUrl : r.page;
                    try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception e) { Toast.makeText(a, "Could not open the download", Toast.LENGTH_LONG).show(); }
                }
            }).setNegativeButton("Later", null);
        if (offerSkip) b.setNeutralButton("Skip this version", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) { a.getSharedPreferences(PREFS, 0).edit().putString("skip", r.tag).apply(); }
        });
        b.show();
    }
}
