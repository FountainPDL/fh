package com.fountainhome.streaming;

import android.app.Application;
import com.fountainhome.streaming.ui.theme.ThemeManager;
import com.fountainhome.streaming.download.AppDatabase;

public class FountainApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        SafeDns.init(this);
        com.fountainhome.streaming.anime.gate.SiteGate.reset(this);
        new Thread(() -> { com.fountainhome.streaming.anime.source.AniPmProxy.clearCache(); com.fountainhome.streaming.stream.StreamGateway.clearCache(); }, "fh-stream-cache").start();
        ThemeManager.applyNightMode(this);
        com.fountainhome.streaming.api.TMDBClient.init(this);
        com.fountainhome.streaming.anime.AniListClient.init(this);
        com.fountainhome.streaming.anime.source.AnimeNet.init(this);
        // Was never called before, so the in-app crash report screen could not work.
        com.fountainhome.streaming.service.PrivateLibrary.init(this);
        com.fountainhome.streaming.download.SubtitleFetcher.setWyzieKey(com.fountainhome.streaming.service.AppPreferences.getWyzieKey(this));
        CrashLogger.init(this);
        com.fountainhome.streaming.service.ReleaseWorker.schedule(this);
        // A download that was running when the process died is not running any more.
        new Thread(() -> {
            try { AppDatabase.get(this).downloadDao().failInterrupted(); } catch (Throwable ignored) {}
            // after a reinstall the videos are still in their folder: put them back in the list
            try { com.fountainhome.streaming.download.DownloadRecovery.restore(this); } catch (Throwable ignored) {}
        }, "fh-dl-cleanup").start();
    }
}
