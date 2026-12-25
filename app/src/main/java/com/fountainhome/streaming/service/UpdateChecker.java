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
        OkHttpClient c = new OkHttpClient.Builder()
            .dns(com.fountainhome.streaming.SafeDns.INSTANCE).callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build();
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
        final float dp = a.getResources().getDisplayMetrics().density;
        final int pad = (int) (20 * dp);
        final int accent = com.fountainhome.streaming.ui.theme.ThemeManager.accent(a);
        final int bg = com.fountainhome.streaming.ui.theme.ThemeManager.color(a, com.fountainhome.streaming.R.attr.fhBg);
        final int fg = com.fountainhome.streaming.ui.theme.ThemeManager.color(a, com.fountainhome.streaming.R.attr.fhText);
        final int dim = com.fountainhome.streaming.ui.theme.ThemeManager.color(a, com.fountainhome.streaming.R.attr.fhTextDim);
        final android.app.Dialog dlg = new android.app.Dialog(a, android.R.style.Theme_DeviceDefault_NoActionBar);
        dlg.setCancelable(true);

        android.widget.LinearLayout root = new android.widget.LinearLayout(a);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);

        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        android.widget.LinearLayout col = new android.widget.LinearLayout(a);
        col.setOrientation(android.widget.LinearLayout.VERTICAL);
        col.setPadding(pad, (int) (56 * dp), pad, pad);

        android.widget.ImageView icon = new android.widget.ImageView(a);
        icon.setImageResource(com.fountainhome.streaming.R.drawable.ic_download);
        icon.setColorFilter(accent);
        col.addView(icon, new android.widget.LinearLayout.LayoutParams((int) (56 * dp), (int) (56 * dp)));

        TextView head = new TextView(a);
        head.setText("New version available!");
        head.setTextSize(32);
        head.setTextColor(fg);
        head.setPadding(0, (int) (28 * dp), 0, (int) (8 * dp));
        col.addView(head);

        TextView ver = new TextView(a);
        ver.setText("v" + r.tag.replaceFirst("^[vV]", "") + "   (you have " + BuildConfig.VERSION_NAME + ")");
        ver.setTextSize(16);
        ver.setTextColor(dim);
        ver.setPadding(0, 0, 0, (int) (20 * dp));
        col.addView(ver);

        TextView body = new TextView(a);
        body.setTextSize(15);
        body.setTextColor(fg);
        body.setLineSpacing(0, 1.15f);
        body.setText(notesText(r.notes, accent, fg));
        col.addView(body);

        if (r.page != null && !r.page.isEmpty()) {
            TextView gh = new TextView(a);
            gh.setText("Open on GitHub  \u2197");
            gh.setTextSize(15);
            gh.setTextColor(accent);
            gh.setPadding(0, (int) (24 * dp), 0, (int) (8 * dp));
            gh.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) { try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(r.page))); } catch (Exception ignored) { } }
            });
            col.addView(gh);
        }
        sv.addView(col);
        root.addView(sv, new android.widget.LinearLayout.LayoutParams(-1, 0, 1f));

        android.view.View line = new android.view.View(a);
        line.setBackgroundColor(0x33888888);
        root.addView(line, new android.widget.LinearLayout.LayoutParams(-1, Math.max(1, (int) dp)));

        android.widget.LinearLayout bar = new android.widget.LinearLayout(a);
        bar.setOrientation(android.widget.LinearLayout.VERTICAL);
        bar.setPadding(pad, (int) (16 * dp), pad, (int) (16 * dp));
        final boolean light = android.graphics.Color.luminance(accent) > 0.5f;
        final int onAccent = light ? 0xFF10151C : 0xFFFFFFFF;
        // one button, three steps: Download -> a progress bar while it downloads -> Install
        final android.widget.FrameLayout main = new android.widget.FrameLayout(a);
        final android.graphics.drawable.GradientDrawable track = new android.graphics.drawable.GradientDrawable();
        track.setCornerRadius(28 * dp);
        track.setColor(accent);
        main.setBackground(track);
        main.setClipToOutline(true);
        final android.view.View fill = new android.view.View(a);
        fill.setBackgroundColor(accent);
        main.addView(fill, new android.widget.FrameLayout.LayoutParams(-1, -1));
        final TextView mainLabel = new TextView(a);
        mainLabel.setTextSize(16);
        mainLabel.setTextColor(onAccent);
        mainLabel.setGravity(android.view.Gravity.CENTER);
        main.addView(mainLabel, new android.widget.FrameLayout.LayoutParams(-1, -1));
        bar.addView(main, rowParams(dp, 0));
        final TextView later = pill(a, "Not now", dim, 0, 0x55888888);
        bar.addView(later, rowParams(dp, 12));
        final java.io.File[] file = {ready(a, r)};
        final Runnable idle = new Runnable() { @Override public void run() {
            boolean haveApk = file[0] != null;
            track.setColor(accent);
            setFill(fill, main, 100);
            mainLabel.setTextColor(onAccent);
            mainLabel.setText(haveApk ? "Install" : "Download");
            later.setText("Not now");
        } };
        idle.run();
        later.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (isDownloading()) { cancelDownload(); return; }
            dlg.dismiss();
        } });
        main.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
            if (isDownloading()) return;
            if (file[0] != null) { dlg.dismiss(); installApk(a, file[0]); return; }
            if (r.apkUrl == null || r.apkUrl.isEmpty()) { dlg.dismiss(); openPage(a, r); return; }
            track.setColor(0x33888888);
            setFill(fill, main, 0);
            mainLabel.setTextColor(fg);
            mainLabel.setText("Downloading\u2026 0%");
            later.setText("Cancel");
            fetchApk(a, r, new FetchListener() {
                @Override public void onProgress(long g, long total) {
                    int pct = total > 0 ? (int) (g * 100 / total) : 0;
                    setFill(fill, main, pct);
                    mainLabel.setText(total > 0 ? "Downloading\u2026 " + pct + "%" : String.format(java.util.Locale.US, "Downloading\u2026 %.1f MB", g / 1048576.0));
                }
                @Override public void onDone(java.io.File done, String fe) {
                    if (!dlg.isShowing()) { if (done != null) file[0] = done; return; }
                    if (done != null) { file[0] = done; idle.run(); return; }
                    idle.run();
                    if (!"Cancelled".equals(fe)) { mainLabel.setText("Try again"); Toast.makeText(a, "Download failed: " + fe, Toast.LENGTH_LONG).show(); }
                }
            });
        } });
        if (offerSkip) {
            TextView skip = new TextView(a);
            skip.setText("Skip this version");
            skip.setTextSize(13);
            skip.setTextColor(dim);
            skip.setGravity(android.view.Gravity.CENTER);
            skip.setPadding(0, (int) (14 * dp), 0, 0);
            skip.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) { a.getSharedPreferences(PREFS, 0).edit().putString("skip", r.tag).apply(); dlg.dismiss(); }
            });
            bar.addView(skip);
        }
        root.addView(bar);

        dlg.setContentView(root);
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() { @Override public void onDismiss(android.content.DialogInterface d) { SHOWING = false; } });
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(-1, -1);
            dlg.getWindow().setStatusBarColor(bg);
            dlg.getWindow().setNavigationBarColor(bg);
        }
    }

    /** Fills the button from the left to pct percent (the rounded corners clip it). */
    private static void setFill(android.view.View fill, android.view.View parent, int pct) {
        int w = parent.getWidth();
        if (w <= 0) { parent.post(new Runnable() { @Override public void run() { } }); }
        android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams) fill.getLayoutParams();
        lp.width = pct >= 100 ? -1 : Math.max(0, (int) (Math.max(w, parent.getMeasuredWidth()) * pct / 100f));
        fill.setLayoutParams(lp);
    }

    private static android.widget.LinearLayout.LayoutParams rowParams(float dp, int top) {
        android.widget.LinearLayout.LayoutParams p = new android.widget.LinearLayout.LayoutParams(-1, (int) (56 * dp));
        p.topMargin = (int) (top * dp);
        return p;
    }

    /** A full-width rounded button: filled when fill != 0, outlined when stroke != 0. */
    private static TextView pill(Activity a, String label, int textColor, int fill, int stroke) {
        float dp = a.getResources().getDisplayMetrics().density;
        TextView t = new TextView(a);
        t.setText(label);
        t.setTextSize(16);
        t.setTextColor(textColor);
        t.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(28 * dp);
        if (fill != 0) g.setColor(fill);
        if (stroke != 0) g.setStroke((int) Math.max(1, 1.5f * dp), stroke);
        t.setBackground(g);
        return t;
    }

    /** Release notes as styled text: "## Heading" lines become headings, "- item" lines become bullets, links keep only their text. */
    private static CharSequence notesText(String notes, int accent, int fg) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        String src = notes == null ? "" : notes.trim();
        if (src.isEmpty()) return "A new version is ready.";
        for (String raw : src.split("\\r?\\n")) {
            String line = raw.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1").replace("**", "").replace("`", "");
            String t = line.trim();
            if (t.isEmpty()) continue;
            boolean head = t.startsWith("#") || t.toLowerCase(java.util.Locale.ROOT).startsWith("what's new");
            if (head && out.length() > 0) out.append("\n");
            int start = out.length();
            if (head) {
                out.append(t.replaceFirst("^#+\\s*", "")).append("\n");
                out.setSpan(new android.text.style.RelativeSizeSpan(1.5f), start, out.length(), 0);
                out.setSpan(new android.text.style.ForegroundColorSpan(fg), start, out.length(), 0);
            } else if (t.startsWith("- ") || t.startsWith("* ")) {
                out.append("\u2022  ").append(t.substring(2)).append("\n");
                out.setSpan(new android.text.style.LeadingMarginSpan.Standard(0, (int) (22 * 2.5f)), start, out.length(), 0);
            } else {
                out.append(t).append("\n");
            }
        }
        return out;
    }

    // ------------------------------------------------------------ download and install inside the app

    private static volatile boolean busy;
    private static volatile boolean cancelled;
    private static java.io.File pending;

    private static void openPage(Activity a, Result r) {
        String u = !r.apkUrl.isEmpty() ? r.apkUrl : r.page;
        try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception e) { Toast.makeText(a, "Could not open the download", Toast.LENGTH_LONG).show(); }
    }

    public interface FetchListener {
        void onProgress(long got, long total);
        /** file is null on failure (error says why; "Cancelled" when the person stopped it). */
        void onDone(java.io.File file, String error);
    }

    private static java.io.File apkFile(Activity a, Result r) {
        java.io.File base = a.getExternalFilesDir(null) != null ? a.getExternalFilesDir(null) : a.getCacheDir();
        return new java.io.File(new java.io.File(base, "updates"), "FountainHome-" + r.tag.replaceFirst("^[vV]", "") + ".apk");
    }

    /** The APK of this version when it is already downloaded and whole, else null. */
    public static java.io.File ready(Activity a, Result r) {
        java.io.File f = apkFile(a, r);
        return f.isFile() && f.length() > 1_000_000L ? f : null;
    }

    public static void cancelDownload() { cancelled = true; }
    public static boolean isDownloading() { return busy; }

    /** Downloads the new APK (progress and result arrive on the main thread). Nothing is installed here. */
    public static void fetchApk(final Activity a, final Result r, final FetchListener l) {
        if (busy) { l.onDone(null, "The update is already downloading"); return; }
        busy = true; cancelled = false;
        new Thread(new Runnable() {
            @Override public void run() {
                java.io.File out = null; String err = null;
                try {
                    out = apkFile(a, r);
                    java.io.File dir = out.getParentFile();
                    dir.mkdirs();
                    java.io.File[] old = dir.listFiles();
                    if (old != null) for (java.io.File o : old) if (!o.getName().equals(out.getName())) o.delete();
                    if (!(out.isFile() && out.length() > 1_000_000L)) {
                        java.io.File part = new java.io.File(dir, out.getName() + ".part");
                        OkHttpClient c = new OkHttpClient.Builder()
            .dns(com.fountainhome.streaming.SafeDns.INSTANCE).connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS).readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build();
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
                                    if (now - lastUi > 120) {
                                        lastUi = now;
                                        final long g = got;
                                        a.runOnUiThread(new Runnable() { @Override public void run() { l.onProgress(g, total); } });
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
                a.runOnUiThread(new Runnable() { @Override public void run() { l.onDone(done, fe); } });
            }
        }, "fh-update-dl").start();
    }

    /** Downloads the new APK in a progress dialog, then hands it to the system installer (used where there is no update screen). */
    public static void install(final Activity a, final Result r) {
        if (r.apkUrl == null || r.apkUrl.isEmpty()) { openPage(a, r); return; }
        java.io.File have = ready(a, r);
        if (have != null) { installApk(a, have); return; }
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
        fetchApk(a, r, new FetchListener() {
            @Override public void onProgress(long g, long total) {
                if (total > 0) { bar.setIndeterminate(false); bar.setProgress((int) (g * 100 / total)); }
                status.setText(String.format(java.util.Locale.US, "%.1f MB%s", g / 1048576.0, total > 0 ? String.format(java.util.Locale.US, " of %.1f MB", total / 1048576.0) : ""));
            }
            @Override public void onDone(java.io.File done, String fe) {
                try { dlg.dismiss(); } catch (Exception ignored) { }
                if (a.isFinishing() || a.isDestroyed()) return;
                if (done != null) { installApk(a, done); return; }
                if ("Cancelled".equals(fe)) return;
                new AlertDialog.Builder(a).setTitle("Could not download the update").setMessage(fe + "\n\nYou can try again, or download it in the browser.")
                    .setPositiveButton("Try again", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) { install(a, r); } })
                    .setNeutralButton("Open in browser", new android.content.DialogInterface.OnClickListener() { @Override public void onClick(android.content.DialogInterface d, int w) { openPage(a, r); } })
                    .setNegativeButton("Close", null).show();
            }
        });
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
