package com.fountainhome.streaming.ui;

import android.content.Context;
import android.util.DisplayMetrics;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.fountainhome.streaming.service.AppPreferences;

/**
 * One place that decides how many poster columns a page gets.
 * "Automatic" fits as many posters of the chosen size as the screen holds (so it follows rotation and tablets);
 * a fixed number is used as is, but never so many that a poster would be thinner than 70dp.
 */
public final class PosterGrid {
    private PosterGrid() {}

    public static final int MIN = 2, MAX = 8;
    /** Target poster width in dp for Small / Medium / Large. */
    private static final int[] TARGET_DP = {96, 120, 150};

    public static int columns(Context c) { return columns(c, AppPreferences.getGridColumns(c)); }

    /** want = 0 for automatic, otherwise the column count asked for. */
    public static int columns(Context c, int want) {
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        float widthDp = m.widthPixels / m.density;
        int fit = Math.max(MIN, Math.min(MAX, (int) (widthDp / 70f)));
        if (want >= MIN) return Math.min(want, fit);
        int size = Math.max(0, Math.min(2, AppPreferences.getPosterSize(c)));
        int auto = Math.round(widthDp / TARGET_DP[size]);
        return Math.max(MIN, Math.min(MAX, auto));
    }

    /** Puts a grid layout manager on the list (or updates its columns), and returns it. */
    public static GridLayoutManager apply(RecyclerView rv) {
        int n = columns(rv.getContext());
        RecyclerView.LayoutManager cur = rv.getLayoutManager();
        if (cur instanceof GridLayoutManager) {
            GridLayoutManager g = (GridLayoutManager) cur;
            if (g.getSpanCount() != n) g.setSpanCount(n);
            return g;
        }
        GridLayoutManager g = new GridLayoutManager(rv.getContext(), n);
        rv.setLayoutManager(g);
        return g;
    }
}
