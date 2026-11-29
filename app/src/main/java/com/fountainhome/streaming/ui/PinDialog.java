package com.fountainhome.streaming.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.CycleInterpolator;
import android.view.animation.TranslateAnimation;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.ui.theme.ThemeManager;

/** A themed PIN pad: dots show what you typed, a number pad replaces the plain text box, wrong PINs shake. */
public final class PinDialog {
    private PinDialog() {}

    /** Return true to close the dialog (PIN accepted), false to shake and let the user try again. */
    public interface Check { boolean accept(String pin); }

    public static final int MIN = 4, MAX = 8;

    /** Asks for an existing PIN. */
    public static void ask(Context c, String title, String subtitle, Check check) { new Pad(c, title, subtitle, check).show(); }

    /** Asks for a new PIN twice. onDone gets the confirmed PIN. */
    public static void create(final Context c, final String title, final Check onDone) {
        new Pad(c, title, "Choose " + MIN + " to " + MAX + " digits", first -> {
            // second step opens after this dialog closes
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                new Pad(c, title, "Enter it again to confirm", again -> {
                    if (again.equals(first)) return onDone.accept(again);
                    android.widget.Toast.makeText(c, "The two PINs didn't match", android.widget.Toast.LENGTH_SHORT).show();
                    return true;
                }).show());
            return true;
        }).show();
    }

    private static final class Pad {
        final Context c; final Dialog d; final StringBuilder pin = new StringBuilder();
        final LinearLayout dots; final TextView sub; final Check check;
        final LinearLayout card;

        Pad(Context ctx, String title, String subtitle, Check check) {
            this.c = ctx; this.check = check;
            d = new Dialog(ctx);
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
            card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(dp(24), dp(24), dp(24), dp(16));
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(24));
            g.setColor(ThemeManager.color(ctx, R.attr.fhSurface));
            card.setBackground(g);

            TextView lock = new TextView(ctx);
            lock.setText("🔒");
            lock.setTextSize(28);
            lock.setGravity(Gravity.CENTER);
            card.addView(lock);
            TextView t = new TextView(ctx);
            t.setText(title);
            t.setTextSize(18);
            t.setTypeface(null, Typeface.BOLD);
            t.setTextColor(ThemeManager.color(ctx, R.attr.fhText));
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(6), 0, dp(2));
            card.addView(t);
            sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(13);
            sub.setTextColor(ThemeManager.color(ctx, R.attr.fhTextDim));
            sub.setGravity(Gravity.CENTER);
            card.addView(sub);

            dots = new LinearLayout(ctx);
            dots.setGravity(Gravity.CENTER);
            dots.setPadding(0, dp(18), 0, dp(14));
            card.addView(dots);
            drawDots();

            String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "✓"};
            for (int r = 0; r < 4; r++) {
                LinearLayout row = new LinearLayout(ctx);
                row.setGravity(Gravity.CENTER);
                for (int k = 0; k < 3; k++) row.addView(key(keys[r * 3 + k]));
                card.addView(row);
            }
            TextView cancel = new TextView(ctx);
            cancel.setText("Cancel");
            cancel.setTextSize(14);
            cancel.setTextColor(ThemeManager.color(ctx, R.attr.fhTextDim));
            cancel.setGravity(Gravity.CENTER);
            cancel.setPadding(dp(16), dp(14), dp(16), dp(6));
            cancel.setOnClickListener(v -> d.dismiss());
            card.addView(cancel);

            d.setContentView(card, new ViewGroup.LayoutParams(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT));
            if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        }

        int dp(int v) { return (int) (v * c.getResources().getDisplayMetrics().density); }

        View key(final String label) {
            TextView k = new TextView(c);
            k.setText(label);
            boolean action = "⌫".equals(label) || "✓".equals(label);
            k.setTextSize(action ? 20 : 22);
            k.setTypeface(null, Typeface.BOLD);
            k.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor("✓".equals(label) ? ThemeManager.color(c, R.attr.fhAccent) : ThemeManager.color(c, R.attr.fhSurfaceAlt));
            k.setBackground(g);
            k.setTextColor("✓".equals(label) ? ThemeManager.color(c, R.attr.fhOnAccent) : ThemeManager.color(c, R.attr.fhText));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(66), dp(66));
            lp.setMargins(dp(6), dp(5), dp(6), dp(5));
            k.setLayoutParams(lp);
            k.setOnClickListener(v -> press(label));
            return k;
        }

        void press(String label) {
            if ("⌫".equals(label)) { if (pin.length() > 0) pin.deleteCharAt(pin.length() - 1); }
            else if ("✓".equals(label)) { submit(); return; }
            else if (pin.length() < MAX) pin.append(label);
            drawDots();
            sub.setTextColor(ThemeManager.color(c, R.attr.fhTextDim));
        }

        void drawDots() {
            dots.removeAllViews();
            int n = Math.max(MIN, pin.length());
            for (int i = 0; i < n; i++) {
                View v = new View(c);
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                if (i < pin.length()) g.setColor(ThemeManager.color(c, R.attr.fhAccent));
                else { g.setColor(0); g.setStroke(dp(2), ThemeManager.color(c, R.attr.fhTextFaint)); }
                v.setBackground(g);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(14), dp(14));
                lp.setMargins(dp(6), 0, dp(6), 0);
                dots.addView(v, lp);
            }
        }

        void submit() {
            if (pin.length() < MIN) { shake("At least " + MIN + " digits"); return; }
            if (check.accept(pin.toString())) d.dismiss();
            else { pin.setLength(0); drawDots(); shake("Wrong PIN, try again"); }
        }

        void shake(String msg) {
            sub.setText(msg);
            sub.setTextColor(ThemeManager.color(c, R.attr.fhDanger));
            TranslateAnimation a = new TranslateAnimation(0, dp(10), 0, 0);
            a.setDuration(350);
            a.setInterpolator(new CycleInterpolator(3));
            card.startAnimation(a);
        }

        void show() { d.show(); }
    }
}
