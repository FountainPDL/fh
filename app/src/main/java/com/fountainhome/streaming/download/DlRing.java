package com.fountainhome.streaming.download;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatImageView;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.ui.theme.ThemeManager;

/**
 * The round download button of an episode row. While the episode downloads it shows a ring that fills with the progress and
 * the arrow bobs; while it waits (queued / finding the video) the ring spins; when paused the ring stays still.
 */
public class DlRing extends AppCompatImageView {
    public static final int NONE = 0, WAITING = 1, RUNNING = 2, PAUSED = 3;
    private int mode = NONE, pct;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float dp;

    public DlRing(Context c) { this(c, null); }
    public DlRing(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
        track.setStyle(Paint.Style.STROKE);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setProgressState(int mode, int percent) {
        this.mode = mode;
        this.pct = Math.max(0, Math.min(100, percent));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (mode == NONE) { super.onDraw(canvas); return; }
        float t = (SystemClock.uptimeMillis() % 1200) / 1200f;
        int save = canvas.save();
        if (mode != PAUSED) canvas.translate(0, (float) Math.sin(t * 2 * Math.PI) * 2f * dp);   // the arrow bobs
        super.onDraw(canvas);
        canvas.restoreToCount(save);
        int accent = ThemeManager.color(getContext(), R.attr.fhAccent);
        float w = 2.6f * dp;
        track.setStrokeWidth(w);
        track.setColor(accent);
        track.setAlpha(60);
        arc.setStrokeWidth(w);
        arc.setColor(accent);
        arc.setAlpha(mode == PAUSED ? 130 : 255);
        box.set(w / 2f, w / 2f, getWidth() - w / 2f, getHeight() - w / 2f);
        canvas.drawOval(box, track);
        if (mode == WAITING) canvas.drawArc(box, t * 360f, 100f, false, arc);
        else canvas.drawArc(box, -90f, Math.max(6f, 360f * pct / 100f), false, arc);
        if (mode != PAUSED) postInvalidateOnAnimation();
    }
}
