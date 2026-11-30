package com.fountainhome.streaming.ui;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.GestureDetector;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.fountainhome.streaming.service.SourceGenerator;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/** Full screen poster: pinch to zoom, drag, double tap to reset, and save to the gallery. */
public class PosterActivity extends BaseActivity {
    private static final String X_PATH = "path", X_TITLE = "title";
    private ImageView img;
    private Bitmap bmp;
    private String path, title;
    private final Matrix m = new Matrix();
    private float scale = 1f, minScale = 1f;

    public static void open(Context c, String path, String title) {
        if (path == null || path.isEmpty()) return;
        c.startActivity(new Intent(c, PosterActivity.class).putExtra(X_PATH, path).putExtra(X_TITLE, title));
    }

    @Override protected void onCreate(@Nullable Bundle s) {
        super.onCreate(s);
        path = getIntent().getStringExtra(X_PATH);
        title = getIntent().getStringExtra(X_TITLE);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.MATRIX);
        root.addView(img, new FrameLayout.LayoutParams(-1, -1));
        final int pad = PageKit.dp(this, 16);
        TextView close = pill("Close");
        close.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, PageKit.dp(this, 44), Gravity.TOP | Gravity.START);
        cl.setMargins(pad, pad * 2, 0, 0);
        root.addView(close, cl);
        TextView save = pill("Save to gallery");
        save.setOnClickListener(v -> save());
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-2, PageKit.dp(this, 44), Gravity.TOP | Gravity.END);
        sl.setMargins(0, pad * 2, pad, 0);
        root.addView(save, sl);
        setContentView(root);

        final ScaleGestureDetector sg = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float f = d.getScaleFactor();
                float ns = Math.max(minScale, Math.min(minScale * 6f, scale * f));
                f = ns / scale;
                scale = ns;
                m.postScale(f, f, d.getFocusX(), d.getFocusY());
                clamp();
                return true;
            }
        });
        final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (scale > minScale * 1.05f) fit();
                else {
                    float f = 2.5f;
                    scale *= f;
                    m.postScale(f, f, e.getX(), e.getY());
                    clamp();
                }
                return true;
            }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (scale > minScale * 1.01f) { m.postTranslate(-dx, -dy); clamp(); }
                return true;
            }
        });
        img.setOnTouchListener((v, e) -> { sg.onTouchEvent(e); if (!sg.isInProgress()) gd.onTouchEvent(e); return true; });
        img.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (bmp != null) fit(); });

        Glide.with(this).asBitmap().load(SourceGenerator.imageUrl(path, "original")).into(new CustomTarget<Bitmap>() {
            @Override public void onResourceReady(Bitmap r, @Nullable Transition<? super Bitmap> t) { bmp = r; img.setImageBitmap(r); fit(); }
            @Override public void onLoadCleared(@Nullable Drawable p) { }
            @Override public void onLoadFailed(@Nullable Drawable e) {
                Toast.makeText(PosterActivity.this, "Could not load the poster", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private TextView pill(String t) {
        TextView v = PageKit.text(this, t, 14, com.fountainhome.streaming.R.attr.fhOnAccent, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(PageKit.dp(this, 18), 0, PageKit.dp(this, 18), 0);
        v.setBackgroundResource(com.fountainhome.streaming.R.drawable.bg_pill_button);
        return v;
    }

    private void fit() {
        if (bmp == null || img.getWidth() == 0) return;
        float s = Math.min(img.getWidth() / (float) bmp.getWidth(), img.getHeight() / (float) bmp.getHeight());
        m.reset();
        m.postScale(s, s);
        m.postTranslate((img.getWidth() - bmp.getWidth() * s) / 2f, (img.getHeight() - bmp.getHeight() * s) / 2f);
        minScale = scale = s;
        img.setImageMatrix(m);
    }

    /** Keep the picture from being dragged off the screen. */
    private void clamp() {
        if (bmp == null) return;
        float[] v = new float[9];
        m.getValues(v);
        float w = bmp.getWidth() * v[Matrix.MSCALE_X], h = bmp.getHeight() * v[Matrix.MSCALE_Y];
        float x = v[Matrix.MTRANS_X], y = v[Matrix.MTRANS_Y];
        float vw = img.getWidth(), vh = img.getHeight();
        float nx = w <= vw ? (vw - w) / 2f : Math.min(0, Math.max(vw - w, x));
        float ny = h <= vh ? (vh - h) / 2f : Math.min(0, Math.max(vh - h, y));
        m.postTranslate(nx - x, ny - y);
        img.setImageMatrix(m);
    }

    private void save() {
        if (bmp == null) { Toast.makeText(this, "Still loading", Toast.LENGTH_SHORT).show(); return; }
        final Bitmap b = bmp;
        new Thread(() -> {
            boolean ok = false;
            try {
                String name = (title == null ? "poster" : title.replaceAll("[^A-Za-z0-9 _-]", "").trim()) + " poster " + System.currentTimeMillis() + ".jpg";
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Fountain Home");
                    Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (u != null) { try (OutputStream o = getContentResolver().openOutputStream(u)) { ok = b.compress(Bitmap.CompressFormat.JPEG, 95, o); } }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Fountain Home");
                    dir.mkdirs();
                    File f = new File(dir, name);
                    try (FileOutputStream o = new FileOutputStream(f)) { ok = b.compress(Bitmap.CompressFormat.JPEG, 95, o); }
                    sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(f)));
                }
            } catch (Throwable ignored) { }
            final boolean res = ok;
            runOnUiThread(() -> Toast.makeText(this, res ? "Saved in Pictures/Fountain Home" : "Could not save the poster", Toast.LENGTH_LONG).show());
        }).start();
    }
}
