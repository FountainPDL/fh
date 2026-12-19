package com.fountainhome.streaming;
import android.content.Context;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
public class CrashLogger {
    public static void init(Context ctx) {
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                File f = new File(ctx.getExternalFilesDir(null), "crash_log.txt");
                PrintWriter pw = new PrintWriter(new FileWriter(f, false));
                pw.println("=== CRASH " + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + " ===");
                pw.println(throwable.toString());
                for (StackTraceElement e : throwable.getStackTrace()) pw.println("  at " + e);
                if (throwable.getCause() != null) {
                    pw.println("CAUSED BY: " + throwable.getCause());
                    for (StackTraceElement e : throwable.getCause().getStackTrace()) pw.println("  at " + e);
                }
                pw.flush(); pw.close();
            } catch (Exception ignored) {}
            android.os.Process.killProcess(android.os.Process.myPid());
        });
    }
    public static String read(Context ctx) {
        try {
            File f = new File(ctx.getExternalFilesDir(null), "crash_log.txt");
            if (!f.exists()) return "No crash log yet.";
            BufferedReader br = new BufferedReader(new FileReader(f));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) { sb.append(line); sb.append("\n"); }
            br.close();
            return sb.toString();
        } catch (Exception e) { return "Error: " + e.getMessage(); }
    }

    /**
     * Crashes that leave no Java trace (the system killed the app, a native crash, out of memory) still have a reason on Android 11+.
     * Returns text about the newest one that has not been shown yet, or null.
     */
    public static String exitInfo(Context ctx) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 30) return null;
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            java.util.List<android.app.ApplicationExitInfo> l = am.getHistoricalProcessExitReasons(ctx.getPackageName(), 0, 5);
            android.content.SharedPreferences p = ctx.getSharedPreferences("fh_crash", 0);
            long seen = p.getLong("seen", 0);
            for (android.app.ApplicationExitInfo e : l) {
                int r = e.getReason();
                boolean bad = r == android.app.ApplicationExitInfo.REASON_CRASH || r == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE
                    || r == android.app.ApplicationExitInfo.REASON_LOW_MEMORY || r == android.app.ApplicationExitInfo.REASON_SIGNALED
                    || r == android.app.ApplicationExitInfo.REASON_ANR || r == android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE
                    || r == android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE;
                if (!bad || e.getTimestamp() <= seen) continue;
                p.edit().putLong("seen", e.getTimestamp()).apply();
                StringBuilder sb = new StringBuilder("=== THE APP CLOSED WITHOUT A CRASH LOG ===\n");
                sb.append("Reason code: ").append(r).append(" (2 low memory, 4 crash, 5 native crash, 6 ANR, 9 killed by system)\n");
                sb.append("Description: ").append(e.getDescription()).append("\n");
                sb.append("Importance: ").append(e.getImportance()).append("  Memory (PSS KB): ").append(e.getPss()).append("  RSS KB: ").append(e.getRss()).append("\n");
                sb.append("Time: ").append(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(e.getTimestamp()))).append("\n");
                try (java.io.InputStream in = e.getTraceInputStream()) {
                    if (in != null) {
                        byte[] b = new byte[6000];
                        int n = in.read(b);
                        if (n > 0) sb.append("\n").append(new String(b, 0, n, "UTF-8"));
                    }
                } catch (Throwable ignored) { }
                return sb.toString();
            }
        } catch (Throwable ignored) { }
        return null;
    }

    // ------------------------------------------------------------------ error log (Settings > Error log)

    private static final Object LOG_LOCK = new Object();
    private static final int LOG_MAX = 200_000;

    private static File logFile(Context ctx) { return new File(ctx.getFilesDir(), "error_log.txt"); }

    /** Adds one entry (newest last). Never throws. */
    public static void append(Context ctx, String text) {
        try {
            synchronized (LOG_LOCK) {
                File f = logFile(ctx);
                String old = "";
                if (f.isFile()) { try (java.io.InputStream in = new FileInputStream(f)) { old = new String(readAll(in), "UTF-8"); } }
                String all = old + (old.isEmpty() ? "" : "\n") + text.trim() + "\n";
                if (all.length() > LOG_MAX) { all = all.substring(all.length() - LOG_MAX); int nl = all.indexOf("\n=== "); if (nl > 0) all = all.substring(nl + 1); }
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(all.getBytes("UTF-8")); }
            }
        } catch (Throwable ignored) { }
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    /** A handled problem worth keeping for the Error log page. */
    public static void log(Context ctx, String where, Throwable t) {
        StringBuilder sb = new StringBuilder("=== ERROR " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " (" + where + ") ===\n");
        sb.append(t.toString()).append("\n");
        int n = 0;
        for (StackTraceElement e : t.getStackTrace()) { if (n++ >= 25) break; sb.append("  at ").append(e).append("\n"); }
        append(ctx, sb.toString());
    }

    /**
     * Moves what the last run left behind (a Java crash report, or the system's reason for closing the app) into the
     * error log. Runs quietly at launch: nothing is shown on the way in.
     */
    public static void collect(Context ctx) {
        try {
            File f = new File(ctx.getExternalFilesDir(null), "crash_log.txt");
            if (f.isFile()) {
                String t = read(ctx);
                if (t != null && !t.startsWith("Error:") && !t.startsWith("No crash log")) {
                    append(ctx, t.replaceFirst("=== CRASH ", "=== CRASH " + new SimpleDateFormat("yyyy-MM-dd ", Locale.US).format(new Date(f.lastModified()))));
                }
                f.delete();
            }
            String ex = exitInfo(ctx);
            if (ex != null) append(ctx, ex);
        } catch (Throwable ignored) { }
    }

    public static String readLog(Context ctx) {
        try {
            File f = logFile(ctx);
            if (!f.isFile()) return "";
            try (java.io.InputStream in = new FileInputStream(f)) { return new String(readAll(in), "UTF-8"); }
        } catch (Throwable e) { return ""; }
    }

    public static void clearLog(Context ctx) { synchronized (LOG_LOCK) { logFile(ctx).delete(); } }
}
