package com.fountainhome.streaming.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.fountainhome.streaming.CrashLogger;
import com.fountainhome.streaming.R;
import com.fountainhome.streaming.ui.theme.ThemeManager;

/** Settings > Error log: crashes and handled errors, newest at the bottom. Copy, send or clear them. */
public class ErrorLogActivity extends BaseActivity {
    private TextView text;
    private ScrollView scroll;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        final float dp = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.color(this, R.attr.fhBg));
        root.setPadding(0, (int) (28 * dp), 0, 0);

        TextView title = new TextView(this);
        title.setText("Error log");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeManager.color(this, R.attr.fhText));
        title.setPadding((int) (16 * dp), (int) (8 * dp), (int) (16 * dp), (int) (4 * dp));
        root.addView(title);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding((int) (8 * dp), 0, (int) (8 * dp), (int) (4 * dp));
        bar.addView(button("Copy", v -> copy()));
        bar.addView(button("Send", v -> send()));
        bar.addView(button("Clear", v -> new AlertDialog.Builder(this).setMessage("Clear the error log?")
            .setPositiveButton("Clear", (d, w) -> { CrashLogger.clearLog(this); show(); }).setNegativeButton("Cancel", null).show()));
        bar.addView(button("Back", v -> finish()));
        root.addView(bar);

        scroll = new ScrollView(this);
        text = new TextView(this);
        text.setTextSize(11);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextIsSelectable(true);
        text.setPadding((int) (16 * dp), (int) (8 * dp), (int) (16 * dp), (int) (24 * dp));
        scroll.addView(text);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        show();
    }

    private Button button(String label, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        return b;
    }

    private void show() {
        // pick up anything the last run left behind, then show the log
        new Thread(() -> {
            CrashLogger.collect(getApplicationContext());
            final String log = CrashLogger.readLog(getApplicationContext());
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (log.isEmpty()) {
                    text.setTextColor(ThemeManager.color(this, R.attr.fhTextDim));
                    text.setGravity(Gravity.START);
                    text.setText("No errors have been recorded.");
                } else {
                    text.setTextColor(ThemeManager.color(this, R.attr.fhText));
                    text.setText(log);
                    scroll.post(() -> scroll.fullScroll(android.view.View.FOCUS_DOWN));
                }
            });
        }, "fh-errlog-read").start();
    }

    private void copy() {
        String log = CrashLogger.readLog(this);
        if (log.isEmpty()) { Toast.makeText(this, "Nothing to copy", Toast.LENGTH_SHORT).show(); return; }
        ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Fountain Home error log", log));
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    }

    private void send() {
        String log = CrashLogger.readLog(this);
        if (log.isEmpty()) { Toast.makeText(this, "Nothing to send", Toast.LENGTH_SHORT).show(); return; }
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, log).putExtra(Intent.EXTRA_SUBJECT, "Fountain Home error log");
        startActivity(Intent.createChooser(i, "Send error log"));
    }
}
