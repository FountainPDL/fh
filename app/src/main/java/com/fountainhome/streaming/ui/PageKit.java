package com.fountainhome.streaming.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.ui.theme.ThemeManager;

/** Small helpers for pages built in code (Stats, Backup): top bar, cards, tiles, section titles. */
public final class PageKit {
    private PageKit() {}

    public static int dp(Context c, int v) { return (int) (v * c.getResources().getDisplayMetrics().density); }
    public static int color(Context c, int attr) { return ThemeManager.color(c, attr); }

    /** Page with a back arrow and a title; returns the scrolling column to add content to through bodyOut[0]. */
    public static View page(Context c, String title, View.OnClickListener back, LinearLayout[] bodyOut) {
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(color(c, R.attr.fhBg));
        LinearLayout bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(color(c, R.attr.fhSurface));
        TextView b = text(c, "←", 22, R.attr.fhText, true);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(back);
        bar.addView(b, new LinearLayout.LayoutParams(dp(c, 52), dp(c, 56)));
        TextView t = text(c, title, 20, R.attr.fhText, true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(t, new LinearLayout.LayoutParams(0, dp(c, 56), 1f));
        root.addView(bar);
        ScrollView sv = new ScrollView(c);
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 28));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        bodyOut[0] = body;
        return root;
    }

    public static TextView text(Context c, String s, int sp, int attr, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color(c, attr));
        if (bold) t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    public static void section(Context c, LinearLayout body, String title) {
        TextView t = text(c, title.toUpperCase(), 12, R.attr.fhAccent, true);
        t.setPadding(dp(c, 6), dp(c, 18), dp(c, 6), dp(c, 6));
        body.addView(t);
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 14));
        g.setColor(color(c, R.attr.fhSurface));
        l.setBackground(g);
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(c, 4), 0, dp(c, 4));
        l.setLayoutParams(lp);
        return l;
    }

    /** Big number with a caption, for rows of tiles. */
    public static View tile(Context c, String value, String caption) {
        LinearLayout l = card(c);
        l.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        l.setLayoutParams(lp);
        TextView v = text(c, value, 22, R.attr.fhAccent, true);
        v.setGravity(Gravity.CENTER);
        l.addView(v);
        TextView cap = text(c, caption, 11, R.attr.fhTextDim, false);
        cap.setGravity(Gravity.CENTER);
        l.addView(cap);
        return l;
    }

    public static LinearLayout tileRow(Context c, View... tiles) {
        LinearLayout r = new LinearLayout(c);
        for (View t : tiles) r.addView(t);
        return r;
    }

    /** Label on the left, value on the right. */
    public static View line(Context c, String label, String value) {
        LinearLayout r = new LinearLayout(c);
        r.setPadding(0, dp(c, 5), 0, dp(c, 5));
        TextView a = text(c, label, 14, R.attr.fhText, false);
        TextView b = text(c, value, 14, R.attr.fhTextDim, true);
        r.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(b);
        return r;
    }

    /** Horizontal bar: label, a bar filled to fraction (0..1), and a value. */
    public static View bar(Context c, String label, float fraction, String value) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(c, 5), 0, dp(c, 5));
        TextView a = text(c, label, 13, R.attr.fhText, false);
        r.addView(a, new LinearLayout.LayoutParams(dp(c, 70), -2));
        LinearLayout track = new LinearLayout(c);
        GradientDrawable tg = new GradientDrawable();
        tg.setCornerRadius(dp(c, 6));
        tg.setColor(color(c, R.attr.fhSurfaceAlt));
        track.setBackground(tg);
        View fill = new View(c);
        GradientDrawable fg = new GradientDrawable();
        fg.setCornerRadius(dp(c, 6));
        fg.setColor(color(c, R.attr.fhAccent));
        fill.setBackground(fg);
        float f = Math.max(0f, Math.min(1f, fraction));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(c, 10), f));
        track.addView(new View(c), new LinearLayout.LayoutParams(0, dp(c, 10), 1f - f));
        r.addView(track, new LinearLayout.LayoutParams(0, dp(c, 10), 1f));
        TextView v = text(c, value, 12, R.attr.fhTextDim, false);
        v.setGravity(Gravity.END);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(dp(c, 64), -2);
        vp.setMargins(dp(c, 8), 0, 0, 0);
        r.addView(v, vp);
        return r;
    }

    public static TextView button(Context c, String label, View.OnClickListener l) {
        TextView t = text(c, label, 14, R.attr.fhOnAccent, true);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundResource(R.drawable.bg_pill_button);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(c, 46));
        lp.setMargins(0, dp(c, 6), 0, dp(c, 6));
        t.setLayoutParams(lp);
        return t;
    }
}
