package com.fountainhome.streaming.ui;

import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

/** A live "next episode in 2d 4h 13m 05s" label that ticks every second until stopped. */
public final class Countdown {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView view;
    private long airAtSec;
    private String prefix = "";
    private boolean running;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running || view == null) return;
            long left = airAtSec - System.currentTimeMillis() / 1000;
            if (left <= 0) { view.setText(prefix + " is out now"); running = false; return; }
            view.setText(prefix + " in " + format(left));
            h.postDelayed(this, 1000);
        }
    };

    public void start(TextView v, String prefix, long airAtSec) {
        stop();
        if (airAtSec <= 0) { v.setVisibility(android.view.View.GONE); return; }
        this.view = v; this.prefix = prefix; this.airAtSec = airAtSec; this.running = true;
        v.setVisibility(android.view.View.VISIBLE);
        h.post(tick);
    }

    public void stop() { running = false; h.removeCallbacks(tick); }

    public static String format(long s) {
        long d = s / 86400, hr = (s % 86400) / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (d > 0) return String.format(java.util.Locale.US, "%dd %dh %02dm %02ds", d, hr, m, sec);
        if (hr > 0) return String.format(java.util.Locale.US, "%dh %02dm %02ds", hr, m, sec);
        return String.format(java.util.Locale.US, "%dm %02ds", m, sec);
    }
}
