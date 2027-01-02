# Fountain Home: Roadmap

Status key: ✅ done and pushed (CI passes) · 🧪 done but untested on a real phone · 🔜 planned · 💡 idea

Everything up to 1.41 builds in CI. Nothing has been run on a device by the assistant, so each ✅ below means "built and statically checked", and the testing phase (Phase 6) is how that gets confirmed.

---

## Where we have been

### Phase 1: Foundation (up to ~1.30)
- ✅ Native Android Java app, package `com.fountainhome.streaming`, GitHub Actions CI
- ✅ Home, Movies, TV, Anime, Library, More pages; search; details pages
- ✅ Hybrid anime design (AniList metadata plus scraped sources); TMDB for movies and TV
- ✅ Built-in ExoPlayer player (seek, speed, subtitles, PiP, resume, gestures)
- ✅ HLS download pipeline: download service, stream resolver (hidden WebView), pause/resume
- ✅ Download options: quality, folder, Wi-Fi only, subtitle auto-download
- ✅ Optional MP4 conversion (default off), converter rebuild and notification pause
- ✅ Download all with presets (next episode, next 5/10/25, unseen, bookmarked)
- ✅ Episode tracking: watched / watching / unwatched, sub/dub counts, next-episode timer
- ✅ Skip intro/outro defaults (85 s), configurable
- ✅ Backup and restore to a JSON file

### Phase 2: Library overhaul (1.31 to 1.34)
- ✅ Library page outside More: tabs Library / Updates / History / Upcoming, filter chips
- ✅ Private library with PIN; local-video source
- ✅ Movies and TV streamed in the same player as anime
- ✅ Version shown in More and About on every release

### Phase 3: Stabilisation (1.35)
- ✅ Tracking speed, Upcoming date bug (year 58884), Library scroll retention
- ✅ Private titles hidden everywhere else; relock after 3 minutes
- ✅ Watch List and Offline pages replaced by Stats and Backup
- ✅ Play downloads straight from details pages
- ✅ Manual subtitles per episode, styled PIN pad, styled download buttons
- ✅ Web streams through the download resolver

### Phase 4: Polish batch (1.36)
- ✅ Single-entry history per series (last episode played)
- ✅ Storage manager replaces History in More
- ✅ Help page inside About
- ✅ Full-screen poster viewer (zoom, save to gallery)
- ✅ Themes: 12 palettes, 30-step colour wheel, background tints, text size
- ✅ Animated, colour-cycling "Fountain Home" title
- ✅ Settings split into 7 sub-pages
- ✅ Light-mode text fixes
- 🧪 Converter skips out-of-order (B-frame) videos to avoid late sound
- 🧪 Subtitles via OpenSubtitles when the Wyzie key is missing

### Phase 5: Background and fixes (1.37 to 1.41)
- 🧪 New-episode notifications (every 3 h) and optional auto-download (off by default)
- 🧪 "Continue watching" home-screen widget
- ✅ Private library Downloaded tab
- ✅ Home hero text readable in light mode
- ✅ README; static checker cleaned (0 problems)
- ✅ Library chip row keeps its scroll position; subtitle dialog shows its options
- 🧪 Anime subtitles from OpenSubtitles (by name and episode)
- ✅ Skip button fix, then merged into one button (intro near start, outro near end)

---

### Phase 5b: Windows app (1.42)
- Electron app in `windows/`, built by CI alongside the APK and versioned from the same `versionName`.
- Ported: browsing, details, stream resolver, hls.js player with one skip button, subtitles (OpenSubtitles incl. anime), downloads (ffmpeg), private library, stats, themes, help, update check.
- Not yet: notifications, auto-download, widget equivalent, pause/resume downloads, cross-app backup.
- Still to verify on a real Windows machine.

### Phase 5c: Search and downloads (1.43)
- Search keeps loading as you scroll until every match is shown (movies, TV and anime), on Android and Windows.
- Downloads show the size so far and an estimated total.
- Movie pages use the same row layout as series; the Save button matches its neighbours.

### Phase 5d: Source refresh (1.44)
- VidSrc moved to vidsrc.sh with path-style URLs; VidFast to vidfast.vc; VidCore added. VidLink and Videasy checked, unchanged.
- Servers that fail are remembered for 3 hours and tried last, so a dead server no longer slows every play and download.
- Fixed the movie page hiding its episode-style row.

## Where we are going

### Phase 5e: Sources, speed, AniPM (1.45)
- Embed servers: VidRock `.net`, Peachify `.top`, AutoEmbed `.me` (dash TV format) added as fallbacks; old domains kept until confirmed dead.
- Library page: data is loaded off the main thread (it used to parse the lists twice per title and read every saved page on the UI thread).
- New anime source **AniPM** (ani.pm, the app's own): catalog search, episodes, SUB/DUB, subtitles. Windows has no AniPM yet.
- Untested on a real device.

### Phase 5f: Source names, Gogoanime removed (1.46)
- Player shows the current source under the title (and which ones failed before it); downloads show the source in the notification and the Downloads list.
- Gogoanime removed. AniPM errors now name the failing step.

### Phase 5g: Sub/dub and site order (1.47)
- Streams now try every site in order (chosen one first) asking for the wanted language; the other language plays only when no site has it, and the player says so. Previously one remembered site (often Anikoto) was used and AniPM was never reached.
- AniPM reads real SUB/DUB availability from its bootstrap. The player line lists skipped sites with the reason.

### Phase 5h: AniPM lookup, audio language (1.48)
- AniPM now builds the series handle like the site's own extension (ani-<id> / set-<id> / route id) and tries every endpoint form; the 404 came from using the wrong id.
- Anime streams that carry two audio tracks now start on the language chosen (English for dub, Japanese for sub).

### Phase 5i: AniPM stream proxy (1.49)
- AniPM streams (video, segments, keys, subtitles) go through a small loopback helper inside the app, like the site's own extension does, because the site rejects the player's direct requests (HTTP status error). Subtitle playlists are merged into one WebVTT file.

### Phase 5j: AniPM playlist type, download audio (1.50)
- The AniPM helper address now ends in .m3u8 so the player treats it as HLS (it was read as a plain video file: "container unsupported").
- Anime downloads pick the English sound track for Dubbed and the Japanese one for Subbed when the stream carries both.

### Phase 5k: Anime names (1.51)
- Anime show their English name (romaji only when there is none). The other names (romaji, native, AniList synonyms) are kept as alternative names: shown as "Also known as" on the anime's page and used to find the title on each site. 1.52 fixes a malformed AniList query from 1.51 that made anime pages say "could not load".

### Phase 5l: Unreleased movies, search clean-up (1.53)
- A movie with a future release date no longer shows play/download; the page says "Not released yet · Releases <date>".
- Search drops entries that are single episodes or seasons of a series (e.g. "Show S2E4", "Show: Season 2", "Episode 5") and AniList music entries.

### Phase 5m: Wrong video on a server (1.54)
- Player menu (movies/TV streams): "Wrong video? Try another server" marks that server as wrong for this title; it is skipped for streaming and downloading of that title from then on.

### Phase 5n: Windows catches up with Android (1.55)
- Windows now has the same anime sites as Android (AniPM, Anikoto, AnimeFlixer, AnimePahe, AnimeParadise, AnimeStream, plus the 18+ sites behind the 18+ switch), with automatic fallback to the next site, sub/dub per site, and the AniPM local helper.
- Anime page: site picker, Subbed/Dubbed switch, subbed/dubbed episode counts, real episode list from the site, alternative names, jump to episode, set status, share.
- Movies/TV: default server picker on the title page, "Wrong video?" memory, unreleased movies show the release date, search drops single episodes/seasons.
- Player: source name under the title, failed sites list, Options menu (speed, quality, audio track, picture size, subtitles search/file, loop, sleep timer, choose site/server, wrong video, play in another app, file info), jump seconds, auto skip intro, keep screen on, subtitle edge and position.
- Downloads: quality "ask", 360p, up to 5 at once, source name shown, dub/sub audio picked for anime, delete all.
- Settings: Home and lists, New episodes (notifications and automatic downloads), Anime 18+, full Streaming/Downloads/Player/Subtitles/Data pages.
- Not done on Windows yet: see Phase 16.

### Phase 5o: AnimePahe rebuilt with a human check (1.56)
- AnimePahe rewritten on the real site and its API (search, release pages, kwik players with sub/dub and resolution per player), trying the known mirrors in turn.
- New check window (Android and Windows): when a site answers with a Cloudflare-style "prove you are human" page, a real browser page opens, you complete it once, it closes by itself, and the site's requests then use that pass. A notification (Android) or a toast (Windows) tells you when it is waiting. The pass is kept between launches; the check is asked again only when it expires.

### Phase 5p: AnimePahe dubs, stream fix and quality choice (1.57)
- Dubs: AnimePahe lists the dubbed copy as its own title. The app now finds that copy, matches episodes by number and offers sub and dub together, so dub is no longer skipped.
- Playback: the kwik playlist is now fetched with the headers kwik requires and served through the local helper (the same way as AniPM), which fixes the "stream stopped working" error on Android.
- Quality: Streaming settings gain "Anime streaming quality" (Best, 1080p, 720p, 480p, 360p). The player Options menu has "Quality (this site)" to pick one for the episode. Downloads now honour the download quality setting for anime instead of always taking 1080p. Same on Windows.

### Phase 5q: Sources rebuilt, offline and shared backup (1.58)
- AnimeFlixer: the MegaPlay player is now read directly (its id, then its playlist call). AnimeParadise and AnimeStream ask the site's own data addresses first, then fall back to the page player.
- Anikoto: the server ids are kept with each episode, so playing needs one request instead of four. Up to three servers are tried at the same time and the one that worked last goes first. A download picks the server whose playlist really has the wanted quality, so files are not larger than asked.
- AnimePahe is the default anime site on both apps.
- Settings parity: Android gained skip button, auto skip intro, wait per server and forget wrong marks. Windows gained subtitle service key, hold to speed up and play downloads in a video app.
- Android saved pages: details and episodes show at once from the saved copy and refresh quietly; anime episode lists live in app data, not the cache.
- Windows offline: Save page (details, seasons, anime episodes, pictures), Saved pages tab in Library, Delete all saved pages.
- One backup file for both apps (library, history, progress, watched episodes, status, watch time, shared settings). Older Android backups still open on Windows.
- Update prompt at launch (Update, Later, Skip this version) on both apps; Check for updates on Android; Terms and conditions on both; the Windows app icon.
- Windows: Anime 18+ titles in the library no longer call AniList.
- Still open (Phase 16): Windows local video library, Android backup import of private titles, widget, touch gestures. A source from the screenshot site for movies and TV is waiting for the site name.

### Phase 5r: Poster grid, Library view, in-app update (1.59)
- One column helper (Android `PosterGrid`) decides the columns for Movies, TV, Anime, anime lists and Search. Automatic fits the screen and the chosen poster size (Small, Medium, Large); a fixed number is capped so posters never get thinner than 70dp. Poster items are now full cell width with a 2:3 ratio frame instead of a fixed 115dp. New "Poster size" setting on both apps; Windows poster size drives the grid column width.
- Library: Grid, List and Compact list; columns; sort (recently added, title, rating, year); toggles for titles, type badge, progress and rating. Android dialog from "View"; Windows "View" button.
- Same-tab taps do nothing: Library tabs and filter chips, the Android bottom bar, and the Windows sidebar.
- Update install: Android downloads the APK in the app (progress, cancel, retry, resume from a finished download), asks once for the install permission, then opens the installer. Windows downloads the Setup file, runs it quietly with the same flags the auto-updater uses and restarts.
- Still open: nothing new. Phase 16 items remain; the movies/TV source and the tokusatsu source still wait for a site name.

### Phase 5s: Library speed and cache rework (1.60)
- Library tabs opened slowly because every visit re-read and re-parsed all saved data before drawing. Now the last result of each filter is drawn at once and a fresh one is worked out in the background, replacing it only if something changed. The Library is also worked out in the background when the app starts.
- New `JsonCache`: the watch list, favorites, history, new-episode updates, upcoming list and private list are parsed only when their stored text changes.
- `OfflineStore.list`: a saved page file is parsed again only when the file changed.

### Phase 5t: More Like This fix (1.61)
- The poster grid rebuild (1.59) made the "More Like This" posters fill the whole row. That row now gives each poster a fixed 115dp width (`ContentAdapter.fixedWidthDp`).
- Series page crash: not reproduced from here; the saved-season code was made null-safe. The app's own crash screen (shown the next time it opens) holds the real cause.

### Phase 5u: Update notification, player quality, matching (1.62)
- Update notification: a background check every 4 hours posts a "Fountain Home X is available" notification (once per version); tapping it opens the update dialog. The in-app check also runs when the app comes back to the front (every 20 minutes at most, was 6 hours at launch only, which hid new versions).
- Player: "Video quality" now lists the qualities the anime site offers (AnimePahe 360p/720p/1080p...) and restarts the episode in the one picked; single-file streams still get the player's own list. "Quality (this site)" was folded into it.
- Matching: a title naming another season (Season 2 vs Season 1) now scores low, so a site no longer shows a different season or series. 
- Player windows used for MegaPlay-type servers (Anikoto, AnimeFlixer) now open with the source site as referer, since those players refuse to start without it. Unverified from here.
- Crash screen: when the app is closed by the system with no Java trace (memory, native crash), Android 11+ now gives a reason and the screen shows it on the next launch.

### Phase 5v: Series page rebuild, verification window rebuild (1.63)
- The series freeze was an ANR: the episode list built every episode at once, and each row asked the database on the main thread. The list now loads 30 episodes at a time ("Show more"), downloads are looked up once in the background, tracking counts are computed in the background, and the episode search is wired once. Same list on the anime page.
- Anime page: the subbed/dubbed count is ignored when it does not match the episodes on screen (it showed 52 for an 11-episode show from a wrong earlier match); it is cleared and re-checked after the real list loads.
- Verification window (AnimePahe): requests blocked together now share one window; a request that began before the last pass is just repeated; a cancel is respected for 90 seconds; a site that still refuses the app's own requests is read through a hidden browser. The page uses the plain browser identity (the WebView marker caused the loading loop), shows a progress bar, has Reload, and closes when the site's pass cookie appears.
- Video helper: at most 4 requests at once, and failing or busy answers are tried again (the stream stopped with a bad HTTP status after a few seconds).

### Phase 5w: Error log, AnimeStream out of Auto, AnimePahe first (1.64)
- No error screen at launch any more. Crash reports and the system's reason for closing the app are moved into a log; Settings > Error log shows it (copy, send, clear).
- AnimeStream is never used for episode lists, counts or streams unless it is the site picked by hand (it kept matching a different series or all seasons joined, e.g. 52 episodes for an 11-episode show). A site list more than twice AniList's own count is ignored as a wrong match.
- A good match on the chosen site now wins over a slightly better score on another site.
- AnimePahe is first under Auto in every site list (Android and Windows).

### Phase 5x: Downloads survive a reinstall, season numbering (1.65)
- Each finished download now writes a small ".fhmeta" file next to the video (title, ids, poster, episode). At every launch the download folders are scanned and any video missing from the list is added back, from that file or, for older downloads, by a guess (folder = title, "S01E05" = episode, anime matched by name on AniList). Settings > Find existing downloads does the same on demand. Only works when the videos survive the reinstall (a folder you picked, not the app's own folder, which Android deletes on uninstall).
- Episode lists that keep counting from the earlier season (13 to 23 for an 11-episode season) are renumbered from 1, so the page shows 11 episodes instead of 23.

### Phase 5y: New MP4 converter, one title file, new update screen (1.66)
- The old converter (Remuxer, built on Android's MediaMuxer) is deleted. The new one (Mp4Writer + Mp4Converter) writes the MP4 itself: full sample index, key pictures marked, B-frame timing stored as an edit list so sound stays in step, joined streams (clock jumps) carried on, sound kept as AAC with its language. Written to be testable off the phone: checked here against ffmpeg/ffprobe on a B-frame stream (959 frames, every timestamp within 0.3 ms, decodes clean, seeks to 5 s, 17 s and 39 s) and on two streams joined with a clock jump. On the phone every converted file is read back (frame counts, and a jump to the middle must land on a key picture) before it replaces the original. H.264 + AAC only; anything else stays as downloaded.
- Settings > Convert new downloads to MP4: pick any of Movies, Series, Anime (default all three). Settings > Convert existing downloads converts what is already on the phone.
- One "title.fhmeta" per title folder replaces the per-episode files: title info, which file is which episode, and the saved page (episode list, names, similar titles). Saved pages and downloads come back after a reinstall.
- Update screen is now a full page: big title, version, styled release notes, Install and Not now buttons.
- 18+ titles get the subbed/dubbed check. Season numbering is also fixed for lists cached before 1.65.

### Phase 5z: Converter hardening, kept originals, private downloads (1.67)
- Converter: each video sample is checked for what it really is (length-prefixed or start-code stream) instead of guessed from its first bytes; unrecognised data stops the conversion instead of producing a broken picture. Smaller buffers. A failure now logs the exception and where it happened in Settings > Error log.
- "Keep the original after converting" (default on): the file as downloaded stays beside the new one as "name.original.ext" (not listed anywhere). Settings > Delete kept originals frees the space.
- Downloads of 18+ titles (negative ids) always go to the private library's Downloaded page, and are left out of the normal Downloaded list, storage and stats, even before the title is moved to the private library.

### Phase 6a: Update flow, Windows fixes, smoother seeking (1.68)
- Update popup (Android and Windows): first shows "Download"; pressing it turns the button into a progress bar, then "Install" once the file is ready. Cancel while downloading.
- Windows: Cloudflare check window rebuilt (one window per site, auto-retry on load failure, Reload/Cancel menu, cool-down after Cancel). Error log page added under More. Player: skip intro/outro text fits its button; player menu is paged inside the card (Speed, Quality, Audio, Picture size, Subtitles, More).
- Android player: seeks land on the nearest clean picture (CLOSEST_SYNC) so video no longer freezes after a seek on unconverted files.

### Phase 6b: Smooth seeking on unconverted files (1.69)
- Transport-stream downloads have no key-picture list, so a seek started the sound at once while the picture waited 1 to 2 s for the next key picture. The reader now starts a few seconds before the target and the player drops everything before it, so picture and sound start together at the exact spot. Replaces the 1.68 nearest-key-picture setting.

### Phase 6c: Converter completeness check (1.70)
- A converted file was only compared with what the converter itself had written, so a reader that stopped early (23 min became 14 s, 9 MB) still passed. The converter now compares what it read with the source (time covered and bytes) and refuses to replace the file when much is missing; the Error log says how far it got and why it stopped.

### Phase 6d: Second reader for converting transport streams (1.71)
- Real log: "only 14 s of 1338 s could be read, reader stopped at 14 s" (Android's MediaExtractor gives up on these downloads). When that happens the converter now retries with the same reader the player uses (media3 TsExtractor), which plays these files to the end. Same writer, same checks.

### Phase 6e: Converter fallback for unopenable files, AnimePahe quality diagnostics (1.72)
- Real log: "Failed to instantiate extractor" (Android's reader can't open some movie .ts files at all). Any reader failure now falls back to the player's own reader.
- AnimePahe: quality read from the button text when the site gives no data-resolution; the download's source line now lists every quality the site offered ("offered: ...") so a wrong pick can be seen.

### Phase 6f: Second reader fixes (1.73)
- A 2 h 30 min movie came out 56 min long. The second reader asked for the file's end (to learn its length) and was then wrongly told to restart there, so most of the movie was skipped. It now follows the reader's seek requests without restarting it.
- New checks before a file is replaced: length against the source's own length, amount of picture and sound found against file size, and sound that cannot be stored is refused instead of dropped. A refusal in the Error log lists frames, MB and clock jumps.

### Phase 6g: Take the original back, quality across sites (1.74)
- Settings > Find existing downloads now repairs a title whose converted file is missing or tiny: the kept "name.original.ext" is renamed back and used. A video file in the folder also replaces a list entry whose file is gone.
- Anime quality: when the first site only has pictures bigger than the chosen quality (AnimePahe showed only 1080p, "offered" list had one entry), the other sites are tried; the bigger one is used only when none has the size.

### Phase 6h: Keep long gaps in the picture's clock (1.75)
- A 2 h 30 movie came out 56 min: the converter closed up every forward jump in the stream's clock longer than 30 s (meant for joined pieces). When those jumps add up to a large part of the video, the file is now written with the gaps kept, so the length matches the player's. Backward clock resets are still closed up.

### Phase 6i: AdGuard DNS and first items of the next phases (1.76)
- AdGuard DNS (dns.adguard-dns.com, DNS over HTTPS): Android app requests (sources, TMDB, AniList, downloads, subtitles, updates) look names up through it; blocked hosts fail as unknown; if AdGuard is unreachable the normal DNS is used. Settings > Privacy toggle (default on). Windows uses Chromium's secure DNS for everything it loads (toggle in General, applies on next start). Not covered on Android: the video player's own stream requests and web pages inside the app.
- Library search box (Android), filters by title within the chosen chip.
- Each title remembers the playback speed it was last watched at (Android).

### Phase 6j: AnimePahe source rebuilt from scratch (1.77)
- Old source removed and written again (Android and Windows): one place talks to the site (remembers the working mirror, one-minute page cache, other mirrors only when one cannot be reached, never after a cancelled check); server buttons are read by what they say (resolution, group, language, AV1) wherever they sit; every quality the page has is listed, best picture first per language with AV1 last; dub twin found with two searches; a page with no servers reports what it saw (title, size, button count). Cannot be tested from here (the site is not reachable): check the Downloads line "(offered: ...)" and the Error log.

### Phase 6k: Streaming stalls (1.78)
- Streamed AnimePahe episode stuck loading at 7:56 while downloads work. Two fixes and a trace: AdGuard DNS lookups are now remembered for 5 minutes and, when AdGuard is slow or unreachable, left alone for 2 minutes (before, each new connection could wait several seconds for it); the video helper answers a failed request with an error at once instead of silently closing the connection and waits at most 20 s on a segment; a failed request leaves one line in Settings > Error log ("STREAM HELPER").

### Phase 6l: Streaming cache (1.79)
- Streamed AnimePahe episode loads from 0:00 but hangs when started at a saved spot (7 min). Cause not found from here; every request slower than 12 s now leaves a "STREAM HELPER" line in the Error log.
- Streaming cache: video pieces and keys the helper has fetched are kept (up to 400 MB, oldest removed first) and served from the phone when the player asks again, so seeking back to something already seen needs no new download. The player also keeps the last 3 minutes it played in memory. Everything kept is deleted when the player closes and when the app starts.

### Phase 6m: Stuck streams, 18+ titles that lose their site (1.80)
- A streamed episode that sits on "loading" for 15 s now writes a "STREAM STALL" entry to the Error log (position, buffered, the last 14 requests the helper saw), asks for the same spot again, and if still stuck 15 s later starts the stream again at that spot. Needed because a jump forward in a Kwik stream hung with nothing in the log.
- 18+ titles: when the remembered site is missing (settings cleared while saved lists stay) the title is searched again on the 18+ sites by its name (best match 0.6 or better) and pinned again, instead of "This anime was not found on any site".

### Phase 6n: AnimePahe seeking forward hangs (1.81)
- Kwik streams: the helper now marks every piece of the playlist as its own timeline piece (discontinuity tag before each one), so a piece's own clock no longer has to match the playlist after a seek. Fixes playback stuck on loading when jumping forward (and the "container malformed" error that followed). Only used for AnimePahe.

### Phase 6o: Verification window counted as cancelled (1.82)
- The site check window (AnimePahe and others) was treated as "cancelled" when Android restarted it (rotating the phone while the player is open, or the system recreating it), which blocked that site for 90 s ("The verification was cancelled"). The window now survives rotation and only counts as cancelled when it is really closed (Cancel, Back).

### Phase 6p: Verification window opening and closing in a loop (1.83)
- When the site's pass cookie was present but the site still refused the app's requests, the window saw a normal page, closed at once as "passed", and the next request opened it again. Now the old pass cookie is removed before the window opens (so a real check shows), and a site passed in the last 2 minutes does not get another window: the hidden-browser route is used instead.

### Phase 6q: AnimePahe play page "had no servers" (1.84)
- The hidden-browser route could hand back a half-loaded or check page (no title, 6 KB, one button). It now waits until the page has a title, real text and no check markers. A play page without servers is no longer kept in the page cache, and the error shows the first words of the page so the next log says what the site sent.

### Phase 6r: "title not found" says why (1.85)
- When a site's search does not give a match, the skipped line now says whether the search failed (and why) or what the closest result was, instead of only "title not found". Longer reason text in the player's "Skipped" line.

### Phase 6s: Same-title matching by AniList id, "Redirecting..." page, next-site setting, select several (1.86)
- AniPM entries carry the AniList id; a search result with the title's own id is an exact match whatever it is called ("There Is Also a Hole in the Student Organization!" for "Even the Student Council Has Its Holes!").
- AnimePahe: the "Redirecting... Loading..." page is loaded through the hidden browser and the real play page is read from it.
- Settings > Streaming: "Use the next site automatically" (off by default). Off: only the site the episode list came from (else the chosen site) is used for streaming and downloads, and its error is shown. On: the other sites are tried as before.
- Select several: Library (long-press a title > Select several: watch list, favorites, private library, delete saved pages; in Downloaded: delete several) and the episode list on anime / movie / TV pages (long-press an episode > Select several, then Download from the bar at the bottom).

### Phase 6t: Site check rebuilt for AnimePahe only (1.87)
- Removed and rebuilt (Challenge, ChallengeActivity): used for AnimePahe and its Kwik player only. The check window and the background browser are locked to AnimePahe's own addresses: a redirect to anything else (the ad / news sites the mirrors bounce to, e.g. aniflixer or "HeadlineLogic News Portal") is blocked and named in the error, and pop-ups never open. The same guard sits in the normal requests: an AnimePahe address that ends on another site counts as a bad mirror and the next mirror is tried.
- One window for everybody waiting, old pass cookies removed before it opens, no reopen within 2 minutes of a pass, 90 s pause after Cancel, rotation is not a cancel.
- Settings > Streaming: "AnimePahe site check" (on by default). Off: no window and no background browser; a check page is an error. Other sites no longer use the check.

### Phase 6u: Chosen site only, AdGuard DNS leaves AnimePahe alone (1.88)
- "Use the next site automatically" off now really means one site: the chosen one is the only site used for the episode list, streaming and downloads (before, an episode list saved from another site, e.g. AniPM, was still used). An episode list from a site that is not in use is not reused.
- AdGuard DNS is not used for AnimePahe, Kwik and Cloudflare's own addresses (an ad-blocking answer for one of the page's addresses can stop the check page from finishing); the normal DNS is used for those.

### Phase 6v: AnimePahe mirrors that are parked or sold (1.89)
- Several AnimePahe addresses now answer with another site ("This domain is for sale", "HeadlineLogic News Portal"). An answer that is not what the path should give (data for the search / episode list, the server list for a play page) marks that address as bad for 15 minutes and the next address is tried; the error names the address and the first words it showed. Address order now: .pw, .com, .org, .si, .ru (.com and .org send you on to .pw).
- Checked: the app's own ad blocker (player/AdBlocker.java) is only used by the embedded web player and the stream finder, never by the check window or the AnimePahe requests.

### Phase 6w: Check window and AnimePahe back to the 1.56 versions (1.90)
- On request, the site check (Challenge, ChallengeActivity, the check hook in AnimeNet) and the AnimePahe source are the 1.56 versions again: the check works for any site that asks, AnimePahe's streams go straight to the Kwik player page (no helper, no mirror validation, no browser route). Kept: the setting "Site check window" (off = never opens), AdGuard DNS, the next-site setting, select several, AniList-id matching, the stream cache / stall handler, and everything on the download side.

### Phase 6x: AnimeHeaven source, site check v3 (1.91)
- New site AnimeHeaven (animeheaven.me), second after AnimePahe in the list and in Settings / the anime page: search.php, episode links (.linetitle2) with their key, gate.php with the key cookie for the MP4 servers (sub / dub versions kept together). Built from how the site is described by other open-source clients; not verified against the live site from here.
- Site check rebuilt (Challenge, ChallengeActivity): any site, window locked to the site that asked (redirects elsewhere are blocked and named), one window for all waiting requests, old pass cookies cleared before it opens. New: if the site still refuses the app's own connection after the check, a background page of the site makes the request (fetch with its cookies) and that route is used first for that site for 30 minutes.
- AnimePahe: addresses that answer with another site (parked / for sale / news) are skipped for 15 minutes; address order .pw, .com, .org, .si, .ru.

### Phase 6y: Playback side rebuilt (1.92)
- New playback gateway (stream/StreamGateway.java, written from scratch, replaces the AniPM helper for AnimePahe playback): the player talks to 127.0.0.1, the gateway asks the site with its headers through the app's DNS, rewrites playlists (nothing else changed, no timeline tricks), cuts any extra bytes in front of a video piece's first real packet (the likely cause of the jump-forward hang and "container malformed"), keeps what it fetched on disk for the viewing (cleared when the player closes / the app starts), retries pieces and answers "bad gateway" instead of leaving the player waiting, and writes a STREAM GATEWAY entry to the Error log when the site stops answering.
- Used for playback only (a thread flag set by the player); downloads still use the plain address.
- Player: if the stream fails or stays stuck after the nudges (re-seek, restart), it asks the site for a new address and resumes at the same spot (twice at most, "Reconnecting..."), and logs what it was doing.

### Phase 6z: Encrypted pieces opened by the gateway (1.93)
- [x] Seeking far ahead hung (pieces downloaded, nothing played, then PARSING_CONTAINER_MALFORMED). The pieces are AES-128 encrypted; the player's own start value (IV) can differ from the site's, which garbles only each piece's first 16 bytes. Fixed by the gateway: removes the key line, opens each piece itself (`SegmentCrypto`), picks the start value by checking the piece's table packet checksum, serves plain pieces.

### Phase 6za: Dubs back, selection menu, download progress on rows (1.94)
- [x] AnimePahe dub twin and per-button resolution/AV1 reading re-added on top of the 1.56 source (episode url carries `#dub=`, options() reads both play pages).
- [x] Details page selection bar: All / Actions / Cancel; Actions menu built from the selection (download, delete downloads, watched, bookmark, select all/none).
- [x] Episode download button (`DlRing`): live progress from the downloads table (LiveData), waiting spinner, paused state, tick when done, tap while active = pause/resume/cancel.

### Phase 6zb: Dub look-up fixes, fallback quality, language choice on single downloads (1.95)
- [x] Episode/count caches versioned (`_v2`, `k2_`) so lists made before the dub twin existed are not reused; twin matched by word overlap (>= 0.6), reason shown in the Skipped line (`AnimePaheSource.dubNote`).
- [x] `AnimeLookup.stream` fallback to the other language keeps the asked quality (byQuality + resolveWanted) instead of options.get(0).
- [x] Single download: language dialog (`AnimeLookup.languages`), unavailable one greyed; chosen language stored per download (`AppPreferences.setDlLang/effectiveLang`, used by DownloadService).

### Phase 6zc: AnimeHeaven numbering and dub twin (1.96)
- [x] AnimeHeaven episode number = first number after removing "N days ago"/dates/times; unsteady numbers -> numbered by position (newest first); dub twin title read as dub links; ANIMEHEAVEN EPISODE LIST entry in the Error log. Series/count caches bumped again (_v3, k3_).

### Phase 6zd: Check window mirror hops, dub look-up errors (1.97)
- [x] `Challenge.site()` compares the name before the ending, so AnimePahe mirror redirects are not "foreign"; `fetchPath` reports per-address reasons and only HTML answers set an address aside; dub search tolerates a failing query. Caches `_v4` / `k4_`.

### Phase 6ze: Dub helper across sites (1.98)
- [x] `AnimeLookup.dubFromOtherSite`: dub wanted, chosen site has none -> other sites asked for the dub only; `languages()` counts a dub on another site.

### Phase 6zf: Check window loop after mirror hops (1.99)
- [x] `Challenge.finished(..., landedUrl)` records the pass for the host the window ended on and a HOP map (`Challenge.rewrite`, applied in `AnimeNet.run`) sends later requests for the mirror to that host; the window's cookie test reads the cookie of the page it is on.

### Phase 6zg: 429 is not a check (2.00)
- [x] `Challenge.isBlocked` ignores 429 (unless the site says "challenge"); `AnimeNet.run` waits (Retry-After / 1.5 s steps, 3 times) and `pace()` spaces requests per host (350 ms); window pass needs cf_clearance or 3 real-page polls (no `__ddg` shortcut); `Challenge.solve` opens at most 2 windows per site per 10 min; dub search asks at most twice.

### Phase 6zh: Site check back to the first version (2.01)
- [x] `Challenge`/`ChallengeActivity` restored to the 1.90 files (the 1.56 check + setting gate); `AnimeNet.run` keeps the 429 wait and per-host pacing before the original "open once, repeat the request" hook.

### Phase 6zi: Site gate, new check from scratch (2.02)
- [x] Deleted `Challenge`/`ChallengeActivity`; new `anime/gate/SiteGate` + `GateActivity`.
- [x] Protected sites are asked through a persistent in-app browser page (fetch inside the page), proven by a real request; window opens only for a human check, closes only after success, never reopens by itself (cancel/fail pause the site).
- [x] New dark three-step window; notification when the app is in the background.

### Phase 6zj: Site gate starts reliably (2.03)
- [x] Gate also starts for 200 "check/redirecting" pages and any unreadable 403/503; log lines under "=== SITE GATE ===".

### Phase 6zk: Movie/TV player server picker (2.04)
- [x] "Choose server…" in the built-in player for movies and TV.

### Phase 6zl: Continue watching + gate window on refusal (2.05)
- [x] Home "Continue watching" uses the built-in player; gate opens its window on a refusal and loads the refused address.

### Phase 6zm: Gate window always opens after 8 s (2.06)
- [x] Hidden page that never finished ("The check took too long", no window) now gets the window after 8 s.

### Phase 6zn: Gate cookies reset at start, untouched browser identity (2.07)
- [x] `SiteGate.reset` at app start (cookies + gated marks); UA no longer rewritten.

### Phase 6zo: Gate recognises "security verification" pages, plain browser (2.08)
- [x] New check wording recognised; no JS bridge/clients on the gate WebView; results polled; reload on window attach.

### Phase 6zp: Gate per address, 90 s check limit (2.09)
- [x] Sessions, cookies and passed marks keyed by address; stuck check fails after 90 s so other mirrors are tried; cancel pause stays site-wide.

### Phase 6zq: Gate window stays for slow passes, dub choice, multi-select language, tick delete, About buttons (2.10)
- [x] Window up to 4 min, "Other address" button, gentler polling.
- [x] Dub only from the source in hand for downloads; greyed Dubbed names the sources that have it.
- [x] Language choice for multi-select downloads; tap the downloaded tick to delete.
- [x] About buttons consistent.

### Phase 6zr: Dynamic theme, card motion, settings audit (2.11)
- [x] Wallpaper-based theme (accent + background overlay, API 31+).
- [x] Press/entrance motion and rounded home pictures.
- [x] Settings audit: every saved value is read somewhere; "Clear site checks" added.

### Phase 6zs: Blank grid fix, check never blocks lookups (2.12)
- [x] Removed the card entrance animation (invisible posters).
- [x] Gate: requests wait at most ~20 s, window keeps trying in the background (watcher), single window, cookies kept unless "Forget site checks when the app closes" is on.

### Phase 6zt: Gate browser looks like Chrome (2.13)
- [x] androidx.webkit: Chrome UA + client-hint brands + window.chrome shim on the gate WebView.

### Phase 6zu: Gate without X-Requested-With and without script injection during the check (2.14)
- [x] `setRequestedWithHeaderOriginAllowList(empty)`; page state read natively (title/url/progress); JS only for the final request.

### Phase 6zv: Gate window starts on a fresh state (2.15)
- [x] openWindow sets WAITING; activity no longer self-closes on CLOSED nor cancels from onDestroy.

### Phase 6zw: General search without anime (2.16)
- [x] SearchViewModel no longer queries AniList; anime is searched from the Anime tab.

### Queued by the user on 2026-12-28 (not started, waiting for "go")
- ✅ Site check: window must close by itself once the check really passed (it stayed open showing "Check did not finish" although the pass happened later); its buttons were unresponsive while the check page ran; the check on animepahe.pw loops for a long time before it passes.
- ✅ Dub helper: never switch to another site's dub on its own for downloads; keep Dubbed greyed when the current source has none and list the sources that do have it.
- ✅ Language choice (Subbed/Dubbed) for multi-select downloads.
- ✅ Tap the "downloaded" tick on an episode to be asked whether to delete that download.
- ✅ App UI lift inspired by Netflix (keep the current look, add what is missing).
- ✅ Dynamic theme option that takes its colours from the phone wallpaper.
- ✅ About page: make all buttons consistent.
- ✅ Settings audit: what works, what does not, what is missing.

### Phase 6: Real-device test pass (next, before any new feature)
- 🔜 Test list covering: movie and TV streaming, anime streaming, downloads (pause/resume, Wi-Fi only), MP4 conversion with sound sync, subtitles (movie, TV, anime, manual file), notifications, auto-download, widget, private library, backup and restore, every settings sub-page, light and dark themes
- 🔜 Record each failure with title, source and steps; fix in small releases
- 🔜 Verify Help text against the real behaviour
- 🔜 Decide the fate of MP4 conversion (keep, improve with proper timestamp handling, or remove)

### Phase 7: Reliability and quality
- 🔜 In-app crash and error report you can share (copy or file), instead of local logs only
- 🔜 Smarter stream-source ordering (remember which source worked for a title)
- 🔜 Better subtitle matching for anime (season and absolute episode numbers)
- 🔜 Real automated tests for pure logic (history, tracker, backup, subtitle parsing) in CI
- 🔜 Clear fix for the 3 genuinely fragile areas found in testing (streams, subtitles, converter)
- 💡 Network-quality awareness: lower default quality on slow connections

### Phase 8: Discovery and library
- ✅ Search inside the library (1.76, Android)
- 🔜 Search filters: genre, year, rating, type
- 🔜 Custom lists and collections beyond Watch List and Favorites
- 🔜 Sort options everywhere (recently added, title, rating, progress)
- 💡 "Because you watched X" recommendations from history
- 💡 Mark a whole season watched / unwatched in one tap
- 💡 Ratings and short personal notes on titles

### Phase 9: Player
- 🔜 Audio-track and language selection for multi-audio videos
- 🔜 Subtitle styling inside the player (size, colour, background, delay adjustment)
- 🔜 Sleep timer
- 🔜 Cast to TV (Chromecast)
- 💡 Brightness and volume gesture indicators
- 💡 Gesture and button layout customisation
- ✅ Remember chosen speed per title (1.76, Android)
- 💡 Remember subtitle language per title
- 💡 Player-side chapter markers when a file has them

### Phase 10: Downloads
- 🔜 Download queue controls: priority, reorder, schedule for night, storage cap
- 🔜 Automatic clean-up rule (delete watched episodes after N days, optional)
- 🔜 Retry rules and clearer error messages per failure type
- 💡 Download only new episodes on charging
- 💡 Per-title quality overrides

### Phase 11: Notifications and widgets
- 🔜 Per-title notification on/off
- 🔜 Notification actions: "Download now", "Open"
- 🔜 Notify before an upcoming episode airs (not only when it is out)
- 💡 More widget sizes (Upcoming this week, Downloads progress)
- 💡 Quiet hours for notifications

### Phase 12: Data and sync
- 🔜 Scheduled automatic backups to a folder you choose
- 🔜 Backup includes private library with a re-set PIN prompt
- 💡 Cross-device sync of library, history and progress (needs a small backend or a cloud file)
- 💡 Import from other trackers (AniList, MyAnimeList lists)

### Phase 13: Safety and content controls
- 🔜 Stronger private library: biometric unlock option, hide app preview in recents
- 🔜 Content filters: hide adult titles globally, parental PIN for settings
- 💡 Decoy PIN that opens an empty private library

### Phase 14: Accessibility and polish
- 🔜 Full screen-reader labels and focus order pass
- 🔜 Large touch targets audit; high-contrast theme
- 🔜 Tablet and landscape layouts
- 💡 Reduce-motion option (turn off the animated title and transitions)
- 💡 Translations (start with French, Spanish, Arabic, Hausa, Yoruba, Igbo, Pidgin)

### Phase 15: Release readiness
- 🔜 Signed release builds and a stable update channel
- 🔜 In-app "what's new" screen on update
- 🔜 Changelog file generated per version
- 🔜 Performance pass: startup time, list scrolling, memory on low-end phones
- 💡 Optional update checker against GitHub releases

### Phase 16: Windows gaps (not started)
- 🔜 Local video library on Windows (add folders, scan, play, resume, same as Android's Local page)
- 🔜 Saved pages for offline on Windows (save a title page and read it without a connection)
- 🔜 Import an Android backup into the Windows app (and export one back)
- 🔜 Windows version of the widget (a small always-on-top or tray quick view: continue watching, new episodes)
- 🔜 Mobile-style gestures on Windows (swipe and drag to seek, double-click sides to jump, scroll wheel volume, touch-screen support)

---

## Working rules (apply to every phase)
1. Always bump `versionCode` / `versionName` and show the version in More and About.
2. Every commit message ends with the Co-Authored-By and Claude-Session lines.
3. When something is to be removed and rebuilt, remove it completely and rebuild it properly rather than patching around it.
4. Avoid Room schema changes; keep small data in SharedPreferences / JSON.
5. CI is the compiler: static checks first, push, confirm the build passes.
6. Nothing in Phases 6 to 15 is started until asked for.
