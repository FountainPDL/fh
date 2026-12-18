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
    private static volatile boolean SHOWING;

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

    /** Asks GitHub for the newest release. Blocking: call from a background thread. */
    public static Result fetch() throws IOException {
        OkHttpClient c = new OkHttpClient.Builder().callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build();
        Request q = new Request.Builder().url(API).header("User-Agent", "FountainHome").header("Accept", "application/vnd.github+json").build();
        try (Response resp = c.newCall(q).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) throw new IOException("GitHub answered " + resp.code());
            JsonObject o = JsonParser.parseString(resp.body().string()).getAsJsonObject();
            Result r = new Result();
            r.tag = o.has("tag_name") ? o.get("tag_name").getAsString() : "";
            r.notes = o.has("body") && !o.get("body").isJsonNull() ? o.get("body").getAsString() : "";
            r.page = o.has("html_url") ? o.get("html_url").getAsString() : "";
            JsonArray assets = o.has("assets") ? o.getAsJsonArray("assets") : new JsonArray();
            for (JsonElement e : assets) {
                JsonObject s = e.getAsJsonObject();
                if (s.get("name").getAsString().toLowerCase().endsWith(".apk")) { r.apkUrl = s.get("browser_download_url").getAsString(); break; }
            }
            r.newer = isNewer(r.tag, BuildConfig.VERSION_NAME);
            return r;
        }
    }

    /** Looks it up on a background thread; the callback runs on the screen's thread. */
    public static void check(final Activity a, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Result r = null; String err = null;
                try { r = fetch(); } catch (Exception e) { err = "No internet connection"; }
                final Result fr = r; final String fe = err;
                a.runOnUiThread(new Runnable() { @Override public void run() { if (!a.isFinishing() && !a.isDestroyed()) cb.done(fr, fe); } });
            }
        }, "fh-update").start();
    }

    /** When the app opens or comes back to the front: at most every 20 minutes, and never for a version the person chose to skip. */
    public static void promptIfNew(final Activity a) { promptIfNew(a, false); }

    /** force = true (the person tapped the update notification): ask right now and ignore "skip this version". */
    public static void promptIfNew(final Activity a, final boolean force) {
        final android.content.SharedPreferences p = a.getSharedPreferences(PREFS, 0);
        if (!force && System.currentTimeMillis() - p.getLong("last", 0) < 20L * 60 * 1000) return;
        if (SHOWING) return;
        check(a, new Callback() {
            @Override public void done(Result r, String error) {
                if (r == null || SHOWING) return;
                p.edit().putLong("last", System.currentTimeMillis()).apply();
                if (r.newer && (force || !r.tag.equals(p.getString("skip", "")))) { SHOWING = true; show(a, r, true); }
            }
        });
    }

    public static void show(final Activity a, final Result r, boolean offerSkip) {
        TextView tv = new TextView(a);
        tv.setPadding(48, 24, 48, 8);
        tv.setTextSize(14);
        String notes = r.notes == null ? "" : r.notes.trim();
        tv.setText("You have version " + BuildConfig.VERSION_NAME + ".\n\n" + (notes.isEmpty() ? "A new version is ready." : notes));
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Version " + r.tag.replaceFirst("^[vV]", "") + " is available").setView(tv)
            .setPositiveButton("Update now", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int w) { install(a, r); }
            }).setNegativeButton("Later", null);
        if (offerSkip) b.setNeutralButton("Skip this version", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int w) { a.getSharedPreferences(PREFS, 0).edit().putString("skip", r.tag).apply(); }
        });
        b.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() { @Override public void onDismiss(android.content.DialogInterface d) { SHOWING = false; } });
        b.show();
    }

    // ------------------------------------------------------------ download and install inside the app

    private static volatile boolean busy;
    private static volatile boolean cancelled;
    private static java.io.File pending;

    private static void openPage(Activity a, Result r) {
        String u = !r.apkUrl.isEmpty() ? r.apkUrl : r.page;
        try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception e) { Toast.makeText(a, "Could not open the download", Toast.LENGTH_LONG).show(); }
    }

    /** Downloads the new APK here (with progress), then hands it to the system installer. */
    public static void install(final Activity a, final Result r) {
        if (r.apkUrl == null || r.apkUrl.isEmpty()) { openPage(a, r); return; }
        if (busy) { Toast.makeText(a, "The update is already downloading", Toast.LENGTH_SHORT).show(); return; }
        busy = true; cancelled = false;
        final android.widget.LinearLayout box = new android.widget.LinearLayout(a);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(56, 32, 56, 8);
        final TextView status = new TextView(a);
        status.setTextSize(14);
        status.setText("Starting\u2026");
        final android.widget.ProgressBar bar = new android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100); bar.setIndeterminate(true);
        box.addView(status); box.addView(bar);
        final AlertDialog dlg = new AlertDialog.Builder(a).setTitle("Downloading version " + r.tag.replaceFirst("^[vV]", "")).setView(box).setCancelable(false)
            .setNegativeButton("Cancel", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int w) { cancelled = true; }
            }).show();
        new Thread(new Runnable() {
            @Override public void run() {
                java.io.File out = null; String err = null;
                try {
                    java.io.File dir = new java.io.File(a.getExternalFilesDir(null) != null ? a.getExternalFilesDir(null) : a.getCacheDir(), "updates");
                    dir.mkdirs();
                    java.io.File[] old = dir.listFiles();
                    String keep = "FountainHome-" + r.tag.replaceFirst("^[vV]", "") + ".apk";
                    if (old != null) for (java.io.File o : old) if (!o.getName().equals(keep)) o.delete();
                    out = new java.io.File(dir, keep);
                    if (!(out.isFile() && out.length() > 1_000_000L)) {
                        java.io.File part = new java.io.File(dir, keep + ".part");
                        OkHttpClient c = new OkHttpClient.Builder().connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS).readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build();
                        try (Response resp = c.newCall(new Request.Builder().url(r.apkUrl).header("User-Agent", "FountainHome").build()).execute()) {
                            if (!resp.isSuccessful() || resp.body() == null) throw new IOException("The server answered " + resp.code());
                            final long total = resp.body().contentLength();
                            long got = 0, lastUi = 0;
                            try (java.io.InputStream in = resp.body().byteStream(); java.io.OutputStream os = new java.io.FileOutputStream(part)) {
                                byte[] buf = new byte[64 * 1024];
                                int n;
                                while ((n = in.read(buf)) > 0) {
                                    if (cancelled) throw new IOException("Cancelled");
                                    os.write(buf, 0, n);
                                    got += n;
                                    long now = System.currentTimeMillis();
                                    if (now - lastUi > 150) {
                                        lastUi = now;
                                        final long g = got;
                                        a.runOnUiThread(new Runnable() { @Override public void run() {
                                            if (total > 0) { bar.setIndeterminate(false); bar.setProgress((int) (g * 100 / total)); }
                                            status.setText(String.format(java.util.Locale.US, "%.1f MB%s", g / 1048576.0, total > 0 ? String.format(java.util.Locale.US, " of %.1f MB", total / 1048576.0) : ""));
                                        } });
                                    }
                                }
                            }
                            if (total > 0 && got != total) throw new IOException("The download was cut short");
                        }
                        if (!part.renameTo(out)) throw new IOException("Could not save the file");
                    }
                } catch (Exception e) { err = e.getMessage() == null ? "Download failed" : e.getMessage(); out = null; }
                final java.io.File done = out; final String fe = err;
                busy = false;
                a.runOnUiThread(new Runnable() { @Override public void run() {
                    try { dlg.dismiss(); } catch (Exception ignored) { }
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (done != null) { installApk(a, done); return; }
                    if ("Cancelled".equals(fe)) return;
                    new AlertDialog.Builder(a).setTitle("Could not download the update").setMessage(fe + "\n\nYou can try again, or download it in the browser.")
                        .setPositiveButton("Try again", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) { install(a, r); } })
                        .setNeutralButton("Open in browser", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) { openPage(a, r); } })
                        .setNegativeButton("Close", null).show();
                } });
            }
        }, "fh-update-dl").start();
    }

    /** Opens the system installer for the downloaded file. Android asks once to allow installs from this app. */
    public static void installApk(final Activity a, final java.io.File f) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
                pending = f;
                new AlertDialog.Builder(a).setTitle("Allow installing updates").setMessage("The update is downloaded. Android needs your permission for Fountain Home to install it. Turn on \u201CAllow from this source\u201D, then come back and the install starts by itself.")
                    .setPositiveButton("Open settings", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int w) {
                            try { a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))); } catch (Exception e) { Toast.makeText(a, "Open Settings and allow installs for Fountain Home", Toast.LENGTH_LONG).show(); }
                        }
                    }).setNegativeButton("Cancel", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) { pending = null; } }).show();
                return;
            }
            Uri u = androidx.core.content.FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(a, "Could not start the installer: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Called when the app comes back to the front: if the person just allowed installs, continue with the install. */
    public static void resumePending(Activity a) {
        java.io.File f = pending;
        if (f == null || !f.isFile()) { pending = null; return; }
        if (android.os.Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) return;
        pending = null;
        installApk(a, f);
    }
}
