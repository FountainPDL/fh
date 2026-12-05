# Fountain Home

A native Android app (Java) for watching **movies, TV series and anime** with no account, plus downloads, a library, and a built-in player.

- Package: `com.fountainhome.streaming`
- Min SDK 24, target/compile SDK 34
- Built by [FountainPDL](https://github.com/FountainPDL)

## Features

**Watching**
- Home, Movies, TV and Anime pages (TMDB for movies and TV, AniList for anime metadata).
- One built-in player (ExoPlayer / media3) for everything: seek, speed, subtitles, quality, picture-in-picture, gestures, intro/outro skip buttons, resume where you stopped. A web player stays as a fallback.
- Several stream sources; if one fails the next is tried.

**Library**
- Watch list, favorites, saved pages, **Updates** (new episodes), **History** (one entry per title with the last episode played) and **Upcoming** (release calendar).
- Per-episode tracking: watched, in progress, bookmarked.
- **Private library**: PIN-protected; hidden titles (and their downloads) do not show anywhere else.
- Your own videos can be added as a **Local** source.

**Downloads**
- HLS and direct downloads with pause/resume, several at once, Wi-Fi only, quality choice, custom folder.
- *Download all* with presets (next episode, next 5/10/25, unseen, bookmarked).
- Subtitles saved next to each video; manual subtitle search or pick-a-file per episode.
- Optional conversion to MP4 (off by default; videos whose pictures are stored out of order are left alone so sound never drifts).
- Downloaded episodes play straight from their details page.

**Extras**
- New-episode notifications and optional auto-download (checked in the background every few hours).
- Home-screen *Continue watching* widget.
- Stats, storage manager, backup and restore (single JSON file).
- Theme: light/dark/AMOLED, 12 palettes plus a 30-step colour wheel, background tints, text size.
- Built-in Help (About > Help).

## Windows app

The `windows/` folder is the Windows version (Electron). It has the same pages, player, subtitles, downloads, private library and stats, and it always shares the Android version number. CI builds an installer and a portable `.exe` on every push, and each version is published as a GitHub release; the app checks that release for updates.

Run it from source: `cd windows && npm install && npm start`. Backups from the two apps are not interchangeable yet.

## Build

Requirements: JDK 17 and the Android SDK (API 34).

```
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Pushing to `main` also builds it in GitHub Actions (`.github/workflows/build.yml`), and the APK is available as a workflow artifact.

## Project layout

```
app/src/main/java/com/fountainhome/streaming/
  anime/      AniList client and anime source scrapers
  api/        TMDB client and models
  download/   download pipeline (HLS, stream resolver, subtitles, MP4 remuxer, Room database)
  player/     built-in offline/stream player and the web fallback
  service/    preferences, library, history, release tracking, background worker, widget, backup
  ui/         activities, fragments (Home, Library, More, Settings...), PageKit helpers, theme
app/src/main/res/  layouts, drawables, themes
```

Notes for contributors:
- Settings are plain rows built in `SettingsFragment`; each section belongs to a settings sub page (`PAGES`).
- Preferences live in SharedPreferences (`AppPreferences`); avoid Room schema changes, store small data as JSON in preferences.
- Every release bumps `versionCode`/`versionName` in `app/build.gradle`, and the version is shown in More and About.

## Disclaimer

Fountain Home does not host any media. It reads publicly available metadata and links from third-party sources; you are responsible for what you watch and download.
