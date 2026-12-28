package com.fountainhome.streaming.ui.view;

import android.annotation.SuppressLint;
import android.graphics.Outline;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;

/** The small touches that make cards feel alive: they dip when pressed, fade in when first shown, and have rounded corners. */
public final class Press {
    private static final java.util.WeakHashMap<View, Boolean> SEEN = new java.util.WeakHashMap<>();
    private Press() {}

    /** Card dips to 95% while a finger is on it. The touch still reaches the click listener. */
    @SuppressLint("ClickableViewAccessibility")
    public static void attach(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(110).start(); break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: view.animate().scaleX(1f).scaleY(1f).setDuration(160).start(); break;
                    default: break;
                }
                return false;
            }
        });
    }

    /** Rounds the corners of an image (radius in dp). */
    public static void round(final View v, final int dp) {
        final float r = dp * v.getResources().getDisplayMetrics().density;
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r); }
        });
        v.setClipToOutline(true);
    }

    /** A card slides up a little and fades in the first time it is bound. */
    public static void appear(View v, int position) {
        if (SEEN.put(v, Boolean.TRUE) != null) return;
        v.setAlpha(0f);
        v.setTranslationY(24f);
        v.animate().alpha(1f).translationY(0f).setStartDelay(Math.min(position, 6) * 40L).setDuration(260).start();
    }
}
