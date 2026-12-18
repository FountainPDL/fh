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
}
