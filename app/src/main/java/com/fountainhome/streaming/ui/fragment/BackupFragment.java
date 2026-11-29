package com.fountainhome.streaming.ui.fragment;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.service.Backup;
import com.fountainhome.streaming.ui.PageKit;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** More > Backup and restore: one file with your library, progress, history, private titles and settings. */
public class BackupFragment extends Fragment {
    private final ActivityResultLauncher<String> saver =
        registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), this::saveTo);
    private final ActivityResultLauncher<String[]> opener =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::readFrom);

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inf, @Nullable ViewGroup c, @Nullable Bundle s) {
        final Context ctx = requireContext();
        LinearLayout[] out = new LinearLayout[1];
        View root = PageKit.page(ctx, "Backup & restore", v -> requireActivity().getOnBackPressedDispatcher().onBackPressed(), out);
        LinearLayout body = out[0];
        PageKit.section(ctx, body, "Save a backup");
        LinearLayout a = PageKit.card(ctx);
        TextView t = PageKit.text(ctx, "Saves your watch list and favorites, watched and bookmarked episodes, history, progress, private library (the PIN stays scrambled), local titles, watch time and settings into one file. Videos you downloaded are not included. Keep the file somewhere safe, for example Google Drive.", 13, R.attr.fhTextDim, false);
        a.addView(t);
        a.addView(PageKit.button(ctx, "Save backup file", v ->
            saver.launch("fountain-home-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".json")));
        body.addView(a);
        PageKit.section(ctx, body, "Restore");
        LinearLayout r = PageKit.card(ctx);
        r.addView(PageKit.text(ctx, "Replaces what is in the app now with the contents of a backup file. Use it after a reinstall or on a new phone.", 13, R.attr.fhTextDim, false));
        r.addView(PageKit.button(ctx, "Restore from file", v -> opener.launch(new String[]{"application/json", "*/*"})));
        body.addView(r);
        return root;
    }

    private void saveTo(Uri uri) {
        if (uri == null) return;
        final Context app = requireContext().getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try (OutputStream o = app.getContentResolver().openOutputStream(uri)) {
                o.write(Backup.export(app).getBytes(StandardCharsets.UTF_8));
                ok = true;
            } catch (Throwable t) { ok = false; }
            final boolean fin = ok;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                Toast.makeText(app, fin ? "Backup saved" : "Couldn't save the backup", Toast.LENGTH_LONG).show());
        }, "fh-backup").start();
    }

    private void readFrom(final Uri uri) {
        if (uri == null) return;
        final Context ctx = requireContext();
        new AlertDialog.Builder(ctx).setTitle("Restore this backup?")
            .setMessage("Your current library, progress, history and settings will be replaced.")
            .setPositiveButton("Restore", (d, w) -> {
                final Context app = ctx.getApplicationContext();
                new Thread(() -> {
                    int n = -1;
                    try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int k;
                        while ((k = in.read(buf)) > 0) bo.write(buf, 0, k);
                        n = Backup.restore(app, new String(bo.toByteArray(), StandardCharsets.UTF_8));
                    } catch (Throwable ignored) { }
                    final int fin = n;
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> Toast.makeText(app,
                        fin < 0 ? "That isn't a Fountain Home backup" : "Restored. Close and reopen the app to see everything.", Toast.LENGTH_LONG).show());
                }, "fh-restore").start();
            }).setNegativeButton("Cancel", null).show();
    }
}
