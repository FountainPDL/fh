package com.fountainhome.streaming.ui.view;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/** A frame whose height is always 1.5 times its width, so a poster fills its grid cell at any column count. */
public class RatioFrameLayout extends FrameLayout {
    public RatioFrameLayout(Context c) { super(c); }
    public RatioFrameLayout(Context c, AttributeSet a) { super(c, a); }
    public RatioFrameLayout(Context c, AttributeSet a, int s) { super(c, a, s); }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        if (width <= 0) { super.onMeasure(w, h); return; }
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Math.round(width * 1.5f), MeasureSpec.EXACTLY));
    }
}
