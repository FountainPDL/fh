package com.fountainhome.streaming.ui;

import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.fountainhome.streaming.download.AppDatabase;
import com.fountainhome.streaming.download.DownloadItem;
import com.fountainhome.streaming.download.SubtitleFetcher;

import java.io.File;

/** Invisible helper: lets the user pick a subtitle file, saves it next to the downloaded video, and closes. */
public class SubtitlePickActivity extends BaseActivity {
    public static final String EXTRA_DOWNLOAD_ID = "download_id";

    private final ActivityResultLauncher<String[]> picker =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::picked);

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        if (s == null) picker.launch(new String[]{"*/*"});
    }

    private void picked(final Uri uri) {
        if (uri == null) { finish(); return; }
        final int id = getIntent().getIntExtra(EXTRA_DOWNLOAD_ID, -1);
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            DownloadItem d = AppDatabase.get(app).downloadDao().byId(id);
            final boolean ok = d != null && d.localPath != null && SubtitleFetcher.importFile(app.getContentResolver(), uri, new File(d.localPath));
            runOnUiThread(() -> {
                Toast.makeText(app, ok ? "Subtitles added" : "That file isn't a readable subtitle (srt, vtt or ass)", Toast.LENGTH_LONG).show();
                finish();
            });
        }, "fh-sub-import").start();
    }
}
