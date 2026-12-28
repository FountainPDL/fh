package com.fountainhome.streaming.anime.gate;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** The site check window: dark full screen, three steps, the page in a rounded card. It closes only after a real request succeeded. */
public class GateActivity extends Activity {
    private static final int BG = 0xFF0B0F14, CARD = 0xFF141A22, ACCENT = 0xFF4C8DFF, OK = 0xFF3DDC84, TEXT = 0xFFE8EDF3, SUB = 0xFF8A96A5, IDLE = 0xFF222B36, BAD = 0xFFFF6B6B;

    private final Handler h = new Handler(Looper.getMainLooper());
    private SiteGate.Session s;
    private TextView title, sub, status, hint, cancel;
    private TextView[] steps = new TextView[3];
    private ProgressBar bar;
    private FrameLayout holder;
    private boolean closing, skipping;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable pill(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String t, int sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private TextView button(String t, int bg) {
        TextView b = text(t, 15, TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(pill(bg, 14));
        b.setPadding(dp(16), dp(13), dp(16), dp(13));
        return b;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        s = SiteGate.find(getIntent().getStringExtra("site"));
        if (s == null) { finish(); return; }
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        title = text("Quick check", 22, TEXT, true);
        sub = text(s.host(), 14, SUB, false);
        head.addView(title);
        head.addView(sub);
        root.addView(head);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"1  Load", "2  Check", "3  Verify"};
        for (int i = 0; i < 3; i++) {
            steps[i] = text(names[i], 13, TEXT, true);
            steps[i].setGravity(Gravity.CENTER);
            steps[i].setPadding(dp(10), dp(7), dp(10), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(i == 0 ? 0 : dp(6), dp(14), 0, dp(10));
            row.addView(steps[i], lp);
        }
        root.addView(row);

        status = text("", 15, TEXT, false);
        root.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(4));
        bp.setMargins(0, dp(8), 0, dp(10));
        root.addView(bar, bp);

        holder = new FrameLayout(this);
        holder.setBackground(pill(CARD, 18));
        holder.setClipToOutline(true);
        holder.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(18)); }
        });
        root.addView(holder, new LinearLayout.LayoutParams(-1, 0, 1f));

        hint = text("If a box or button shows up, tap it. This window closes by itself once the site lets the app in.", 12, SUB, false);
        hint.setPadding(0, dp(10), 0, dp(10));
        root.addView(hint);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView reload = button("Reload", IDLE);
        TextView other = button("Other address", IDLE);
        cancel = button("Cancel", 0xFF3A2226);
        reload.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { SiteGate.reload(s); } });
        other.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { skipping = true; SiteGate.skip(s); finish(); } });
        cancel.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { leave(); } });
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1f);
        l2.setMargins(dp(8), 0, 0, 0);
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(0, -2, 1f);
        l3.setMargins(dp(8), 0, 0, 0);
        btns.addView(reload, l1);
        btns.addView(other, l2);
        btns.addView(cancel, l3);
        root.addView(btns);

        setContentView(root);
        SiteGate.attach(s, this, holder);
        tick.run();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (s == null || isFinishing()) return;
            int p = s.phase();
            sub.setText(s.host());
            status.setText(s.status());
            bar.setProgress(s.progress());
            int step = p == SiteGate.LOADING ? 0 : (p == SiteGate.VERIFIED ? 3 : (p == SiteGate.FAILED ? 1 : 1));
            for (int i = 0; i < 3; i++) {
                int c = i < step ? OK : (i == step ? (p == SiteGate.FAILED ? BAD : ACCENT) : IDLE);
                steps[i].setBackground(pill(c, 20));
                steps[i].setTextColor(c == IDLE ? SUB : (c == OK ? 0xFF06210F : Color.WHITE));
            }
            if (p == SiteGate.VERIFIED && !closing) {
                closing = true;
                title.setText("✓ Verified");
                status.setText("The site let the app in");
                bar.setProgress(100);
                h.postDelayed(new Runnable() { public void run() { finish(); } }, 800);
            } else if (p == SiteGate.FAILED) {
                title.setText("Check did not finish");
                cancel.setText("Close");
                hint.setText("Close this window and try again from the app. It will not reopen by itself.");
                return;
            } else if (p == SiteGate.CLOSED) {
                finish();
                return;
            }
            h.postDelayed(this, 350);
        }
    };

    private void leave() {
        if (s != null && s.phase() != SiteGate.VERIFIED && s.phase() != SiteGate.FAILED) SiteGate.cancel(s);
        finish();
    }

    @Override public void onBackPressed() { leave(); }

    @Override protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (s != null) {
            SiteGate.detach(s);
            int p = s.phase();
            if (isFinishing() && !closing && !skipping && p != SiteGate.VERIFIED && p != SiteGate.FAILED && p != SiteGate.CLOSED) SiteGate.cancel(s);
        }
        super.onDestroy();
    }
}
