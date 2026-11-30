package com.fountainhome.streaming.ui;

import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

/** Makes a TextView's letters flow through every colour of the rainbow, forever. */
public final class ChromaText {
    private ChromaText() {}

    public static void start(final TextView t) {
        if (t == null) return;
        stop(t);
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 360f);
        a.setDuration(5000);
        a.setInterpolator(new LinearInterpolator());
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.addUpdateListener(an -> {
            float base = (Float) an.getAnimatedValue();
            float w = Math.max(1f, t.getPaint().measureText(t.getText().toString()));
            int[] cols = new int[7];
            for (int i = 0; i < cols.length; i++) cols[i] = Color.HSVToColor(new float[]{(base + i * 60f) % 360f, 0.7f, 1f});
            t.getPaint().setShader(new LinearGradient(0, 0, w, 0, cols, null, Shader.TileMode.CLAMP));
            t.invalidate();
        });
        t.setTag(com.fountainhome.streaming.R.id.app_title, a);
        a.start();
    }

    public static void stop(TextView t) {
        if (t == null) return;
        Object o = t.getTag(com.fountainhome.streaming.R.id.app_title);
        if (o instanceof ValueAnimator) ((ValueAnimator) o).cancel();
        t.setTag(com.fountainhome.streaming.R.id.app_title, null);
    }
}
