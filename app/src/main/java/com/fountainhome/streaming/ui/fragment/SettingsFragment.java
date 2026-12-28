package com.fountainhome.streaming.ui.fragment;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import android.content.Intent;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.databinding.FragmentSettingsBinding;
import com.fountainhome.streaming.download.AppDatabase;
import com.fountainhome.streaming.download.DownloadItem;
import com.fountainhome.streaming.download.DownloadFolder;
import com.fountainhome.streaming.download.DownloadManager2;
import com.fountainhome.streaming.service.AppPreferences;
import com.fountainhome.streaming.service.LibraryManager;
import com.fountainhome.streaming.service.OfflineStore;
import com.fountainhome.streaming.service.SourceGenerator;
import com.fountainhome.streaming.ui.theme.ThemeManager;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Settings are built from small rows so every option is one line of code and always themed. */
public class SettingsFragment extends Fragment {
    private FragmentSettingsBinding b;
    private LinearLayout box;
    private TextView downloadsInfo, cacheInfo, folderInfo, extInfo;

    private final ActivityResultLauncher<android.net.Uri> treePicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri == null || !isAdded()) return;
            String path = DownloadFolder.pathFromTree(uri);
            if (path == null) { toast("That location can't be used. Pick a folder on this phone or SD card."); return; }
            AppPreferences.setDownloadDir(ctx(), path);
            askFileAccessIfNeeded();
            refreshFolderInfo();
        });
    private final ActivityResultLauncher<String> legacyPermission =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), ok -> { if (isAdded()) refreshFolderInfo(); });

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater i, @Nullable ViewGroup c, @Nullable Bundle s) {
        b = FragmentSettingsBinding.inflate(i, c, false);
        return b.getRoot();
    }

    @Override public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        super.onViewCreated(v, s);
        b.backBtn.setOnClickListener(x -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        realBox = b.settingsContainer;
        box = realBox;
        page = getArguments() != null ? getArguments().getString("page") : null;
        if (page == null) buildMenu();
        else { b.settingsTitle.setText(page); build(); }
    }

    /** Settings are split into small pages; this is the one being shown (null = the list of pages). */
    private String page;
    private LinearLayout realBox, hiddenBox;

    private static final String[][] PAGES = {
        {"Appearance & Home", "Theme, colours, text size, which rows show on Home"},
        {"Streaming", "Servers, anime language, autoplay, picture-in-picture"},
        {"Player", "Gestures, skip buttons, speed, picture size, resume"},
        {"Downloads", "Quality, folder, Wi-Fi only, MP4 conversion"},
        {"Subtitles", "Language, size, colour, position"},
        {"Privacy & content", "Private library PIN, 18+ content"},
        {"Data & reset", "Cache, history, reset everything"},
    };

    private static String pageOf(String section) {
        switch (section) {
            case "APPEARANCE": case "HOME": return PAGES[0][0];
            case "STREAMING": return PAGES[1][0];
            case "OFFLINE PLAYER": return PAGES[2][0];
            case "DOWNLOADS": case "NEW EPISODES": return PAGES[3][0];
            case "SUBTITLES": return PAGES[4][0];
            case "PRIVATE LIBRARY": case "ANIME 18+": return PAGES[5][0];
            default: return PAGES[6][0];
        }
    }

    private void buildMenu() {
        for (final String[] p : PAGES) {
            View r = inflate(R.layout.row_choice);
            ((TextView) r.findViewById(R.id.title)).setText(p[0]);
            ((TextView) r.findViewById(R.id.summary)).setText(p[1]);
            TextView v = r.findViewById(R.id.value);
            v.setText("\u203A");
            v.setTextSize(22);
            r.findViewById(R.id.row).setOnClickListener(x -> {
                SettingsFragment f = new SettingsFragment();
                Bundle a = new Bundle();
                a.putString("page", p[0]);
                f.setArguments(a);
                requireActivity().getSupportFragmentManager().beginTransaction()
                    .setCustomAnimations(android.R.anim.slide_in_left, android.R.anim.fade_out, android.R.anim.fade_in, android.R.anim.slide_out_right)
                    .replace(R.id.fragment_container, f).addToBackStack(null).commit();
            });
            realBox.addView(r);
        }
    }

    @Override public void onDestroyView() { super.onDestroyView(); b = null; }

    private Context ctx() { return requireContext(); }

    // ------------------------------------------------------------------ content

    private void build() {
        Context c = ctx();

        section("APPEARANCE");
        choice("Theme", "Light, dark, or match your phone", ThemeManager.MODE_LABELS,
            indexOf(ThemeManager.MODES, AppPreferences.getThemeMode(c)), i -> {
                AppPreferences.setThemeMode(ctx(), ThemeManager.MODES[i]);
                ThemeManager.applyNightMode(ctx());
                requireActivity().recreate();
            });
        toggle("Dynamic theme", ThemeManager.dynamicAvailable() ? "Takes the accent and background colours from your phone wallpaper. Turns the colour pickers below off while on" : "Needs Android 12 or newer",
            ThemeManager.dynamicAvailable() && AppPreferences.getDynamicTheme(c), v -> {
                if (!ThemeManager.dynamicAvailable()) { Toast.makeText(ctx(), "Needs Android 12 or newer", Toast.LENGTH_SHORT).show(); return; }
                AppPreferences.setDynamicTheme(ctx(), v);
                requireActivity().recreate();
            });
        swatches();
        backgrounds();
        choice("Text size", "Makes everything in the app bigger or smaller", ThemeManager.TEXT_SCALE_LABELS,
            nearest(ThemeManager.TEXT_SCALES, AppPreferences.getTextScale(c)), i -> {
                AppPreferences.setTextScale(ctx(), ThemeManager.TEXT_SCALES[i]);
                requireActivity().recreate();
            });
        choice("Start screen", "What opens when you launch the app", new String[]{"Home", "Movies", "TV Shows", "Anime"},
            AppPreferences.getStartTab(c), i -> AppPreferences.setStartTab(ctx(), i));
        choice("Poster grid columns", "Automatic fits the screen and the poster size", new String[]{"Automatic", "2", "3", "4", "5", "6"},
            AppPreferences.getGridColumns(c) == 0 ? 0 : Math.max(0, Math.min(5, AppPreferences.getGridColumns(c) - 1)),
            i -> AppPreferences.setGridColumns(ctx(), i == 0 ? 0 : i + 1));
        choice("Poster size", "How big posters are when the columns are automatic", new String[]{"Small", "Medium", "Large"},
            AppPreferences.getPosterSize(c), i -> AppPreferences.setPosterSize(ctx(), i));
        toggle("Show ratings on posters", null, AppPreferences.getShowRating(c), v -> AppPreferences.setShowRating(ctx(), v));

        section("HOME");
        toggle("Continue Watching row", "Pick up where you left off", AppPreferences.getShowContinue(c), v -> AppPreferences.setShowContinue(ctx(), v));
        toggle("Top 10 row", "The numbered trending row", AppPreferences.getShowTop10(c), v -> AppPreferences.setShowTop10(ctx(), v));
        toggle("My List row", null, AppPreferences.getShowMyList(c), v -> AppPreferences.setShowMyList(ctx(), v));

        section("STREAMING");
        toggle("Play movies and TV in the Fountain player", "Same player as anime (seek, speed, skip intro, subtitles, quality). If no stream is found you can switch to the web player",
            AppPreferences.getBuiltinWebPlayer(c), v -> AppPreferences.setBuiltinWebPlayer(ctx(), v));
        choice("Default server (movies and TV)", "The server that is tried first", SourceGenerator.SERVER_NAMES,
            indexOf(SourceGenerator.SERVER_NAMES, AppPreferences.getSource(c)), i -> AppPreferences.setSource(ctx(), SourceGenerator.SERVER_NAMES[i]));
        choice("Anime language", "Subtitled or dubbed, where the server offers both", new String[]{"Subbed", "Dubbed"},
            "dub".equals(AppPreferences.getAnimeDubSub(c)) ? 1 : 0, i -> AppPreferences.setAnimeDubSub(ctx(), i == 1 ? "dub" : "sub"));
        final String[] sites = com.fountainhome.streaming.anime.source.AnimeLookup.SITE_NAMES;
        choice("Anime site", "Which site is tried first for streaming and downloads", sites,
            indexOf(sites, AppPreferences.getAnimeSite(c)), i -> AppPreferences.setAnimeSite(ctx(), sites[i]));
        toggle("Use the next site automatically", "When the chosen anime site cannot play an episode, try the other sites. Off: only the chosen site is used and the error is shown",
            AppPreferences.getAutoNextSource(c), v -> AppPreferences.setAutoNextSource(ctx(), v));
        final int[] waits = {8, 15, 25, 40};
        choice("Wait for each server", "How long to wait before trying the next server", new String[]{"8 seconds", "15 seconds", "25 seconds", "40 seconds"},
            indexOf(waits, AppPreferences.getServerWait(c)), i -> AppPreferences.setServerWait(ctx(), waits[i]));
        action("Forget \u201Cwrong video\u201D marks", "Servers you marked as showing the wrong show: " + com.fountainhome.streaming.service.SourceHealth.wrongCount(c) + " title(s)", false, () -> {
            com.fountainhome.streaming.service.SourceHealth.clearWrong(ctx());
            android.widget.Toast.makeText(ctx(), "Done", android.widget.Toast.LENGTH_SHORT).show();
        });
        final String[] sqLabels = {"Best available", "1080p", "720p", "480p", "360p"};
        final String[] sqValues = {"best", "1080p", "720p", "480p", "360p"};
        choice("Anime streaming quality", "Picks the closest quality the site offers. Change it for one episode from the player's Options menu", sqLabels,
            indexOf(sqValues, AppPreferences.getStreamQuality(c)), i -> AppPreferences.setStreamQuality(ctx(), sqValues[i]));
        toggle("Autoplay", "Start playing as soon as a server loads", AppPreferences.getAutoplay(c), v -> AppPreferences.setAutoplay(ctx(), v));
        toggle("Picture-in-picture", "Keep watching in a small window when you leave the app", AppPreferences.getPiP(c), v -> AppPreferences.setPiP(ctx(), v));
        toggle("Keep screen on while watching", null, AppPreferences.getKeepScreenOn(c), v -> AppPreferences.setKeepScreenOn(ctx(), v));
        toggle("Play in background", "Keep the sound going when the screen is off", AppPreferences.getBackgroundPlayback(c), v -> AppPreferences.setBackgroundPlayback(ctx(), v));
        toggle("Compatibility mode", "Load the server page directly. Turn on if a server shows a blank player.", AppPreferences.getEmbedDirect(c), v -> AppPreferences.setEmbedDirect(ctx(), v));

        section("OFFLINE PLAYER");
        final String[] playerVals = {"builtin", "external", "ask"};
        choice("Play downloads in", "Built-in player, one external app you choose once, or pick an app every time",
            new String[]{"Built-in player", "External player", "Ask every time"},
            indexOf(playerVals, AppPreferences.getOfflinePlayer(c)), i -> {
                AppPreferences.setOfflinePlayer(ctx(), playerVals[i]);
                if (i == 1 && AppPreferences.getExternalPlayerPkg(ctx()).isEmpty()) pickExternalApp();
            });
        extInfo = action("External player app", externalSummary(), false, this::pickExternalApp);
        toggle("Auto picture-in-picture", "Keep the built-in player floating when you leave the app", AppPreferences.getAutoPip(c), v -> AppPreferences.setAutoPip(ctx(), v));
        toggle("Show the skip button", "One button: skips the intro near the start and the outro near the end", AppPreferences.getShowSkipIntro(c), v -> AppPreferences.setShowSkipIntro(ctx(), v));
        toggle("Skip the intro automatically", "Jumps ahead by the intro length when an episode starts", AppPreferences.getAutoSkipIntro(c), v -> AppPreferences.setAutoSkipIntro(ctx(), v));
        final TextView[] introSum = new TextView[1], outroSum = new TextView[1];
        introSum[0] = action("Skip intro button", "Skips " + AppPreferences.getSkipIntroSec(c) + " seconds", false,
            () -> askSeconds("Skip intro length", AppPreferences.getSkipIntroSec(ctx()), v -> AppPreferences.setSkipIntroSec(ctx(), v), introSum[0]));
        outroSum[0] = action("Skip outro button", "Skips " + AppPreferences.getSkipOutroSec(c) + " seconds", false,
            () -> askSeconds("Skip outro length", AppPreferences.getSkipOutroSec(ctx()), v -> AppPreferences.setSkipOutroSec(ctx(), v), outroSum[0]));
        int[] skips = {5, 10, 15, 30};
        choice("Double-tap skip", "Seconds to jump when you double-tap or press skip", new String[]{"5 seconds", "10 seconds", "15 seconds", "30 seconds"},
            indexOf(skips, AppPreferences.getDoubleTapSeek(c)), i -> AppPreferences.setDoubleTapSeek(ctx(), skips[i]));
        toggle("Swipe gestures", "Left side brightness, right side volume, hold for fast speed", AppPreferences.getGestureControls(c), v -> AppPreferences.setGestureControls(ctx(), v));
        toggle("Swipe to seek", "Drag left or right to scrub through the video", AppPreferences.getSwipeSeek(c), v -> AppPreferences.setSwipeSeek(ctx(), v));
        float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};
        String[] speedNames = {"0.5x", "0.75x", "Normal", "1.25x", "1.5x", "1.75x", "2x"};
        choice("Default playback speed", null, speedNames, indexOf(speeds, AppPreferences.getPlaybackSpeed(c)), i -> AppPreferences.setPlaybackSpeed(ctx(), speeds[i]));
        float[] holds = {1.5f, 2f, 3f};
        choice("Hold-to-speed-up", "Speed while you press and hold the screen", new String[]{"1.5x", "2x", "3x"},
            indexOf(holds, AppPreferences.getHoldSpeed(c)), i -> AppPreferences.setHoldSpeed(ctx(), holds[i]));
        String[] resizes = {"fit", "fill", "zoom"};
        choice("Default picture size", "Fit shows everything, Crop fills the screen", new String[]{"Fit", "Stretch", "Crop"},
            indexOf(resizes, AppPreferences.getResizeMode(c)), i -> AppPreferences.setResizeMode(ctx(), resizes[i]));
        int[] hides = {2, 4, 6, 10};
        choice("Hide controls after", null, new String[]{"2 seconds", "4 seconds", "6 seconds", "10 seconds"},
            indexOf(hides, AppPreferences.getControlsTimeout(c)), i -> AppPreferences.setControlsTimeout(ctx(), hides[i]));
        toggle("Resume where I stopped", null, AppPreferences.getResumePlayback(c), v -> AppPreferences.setResumePlayback(ctx(), v));
        toggle("Play next downloaded episode", "Continue automatically when an episode ends", AppPreferences.getAutoPlayNext(c), v -> AppPreferences.setAutoPlayNext(ctx(), v));

        section("DOWNLOADS");
        final int[] par = {1, 2, 3, 4, 5};
        choice("Simultaneous downloads", "How many videos download at the same time", new String[]{"1", "2", "3", "4", "5"},
            indexOf(par, AppPreferences.getParallelDownloads(c)), i -> AppPreferences.setParallelDownloads(ctx(), par[i]));
        toggle("Wi-Fi only", "Do not download over mobile data", AppPreferences.getWifiOnly(c), v -> AppPreferences.setWifiOnly(ctx(), v));
        final String[] qLabels = {"Ask every time", "Best available", "1080p", "720p", "480p", "360p"};
        final String[] qValues = {"ask", "best", "1080p", "720p", "480p", "360p"};
        choice("Download quality", "Picks the closest quality the server offers (some servers offer only one)", qLabels,
            indexOf(qValues, AppPreferences.getDlQuality(c)), i -> AppPreferences.setDlQuality(ctx(), qValues[i]));
        folderInfo = action("Download folder", DownloadFolder.describe(c), false, this::pickFolder);
        refreshFolderInfo();
        downloadsInfo = action("Downloaded videos", "Computing…", false, null);
        action("Find existing downloads", "Adds videos in the download folder that are missing from the list (after a reinstall)", false, () -> {
            toast("Searching\u2026");
            final android.content.Context app = ctx().getApplicationContext();
            new Thread(() -> {
                final int n = com.fountainhome.streaming.download.DownloadRecovery.restore(app);
                if (getActivity() != null) getActivity().runOnUiThread(() -> toast(n == 0 ? "No new downloads found" : "Added " + n + " download" + (n == 1 ? "" : "s")));
            }, "fh-dl-scan").start();
        });
        action("Delete all downloads", "Removes every downloaded video from this phone", true, this::confirmDeleteDownloads);
        action("Delete all saved pages", "Removes pages saved for offline viewing", true, this::confirmDeleteSavedPages);
        refreshStorage();

        convertInfo = action("Convert new downloads to MP4", convertSummary(c), false, this::pickConvertTypes);
        toggle("Keep the original after converting", "Keeps the video as it was downloaded next to the converted one, so nothing is lost if a converted file misbehaves. Uses more storage",
            AppPreferences.getKeepOriginal(c), v -> AppPreferences.setKeepOriginal(ctx(), v));
        action("Delete kept originals", "Frees the space used by originals kept after converting", true, this::deleteKeptOriginals);
        action("Convert existing downloads", "Converts the videos already downloaded (for the kinds chosen above) so they seek smoothly. A video is only replaced when the new copy passes every check", false, this::convertExisting);

        section("PRIVACY");
        toggle("Site check window", "When a site asks to prove you are human, a page opens so you can pass it. Off: it never opens and that site may fail",
            AppPreferences.getSiteCheck(c), v -> AppPreferences.setSiteCheck(ctx(), v));
        toggle("Forget site checks when the app closes", "Off (recommended): a passed check is remembered, so the check window appears far less often. On: every start of the app asks again",
            AppPreferences.getForgetChecks(c), v -> AppPreferences.setForgetChecks(ctx(), v));
        action("Clear site checks", "Forgets passed checks and site cookies, so the next visit to a protected site is checked again", false, () -> {
            com.fountainhome.streaming.anime.gate.SiteGate.wipe(ctx());
            Toast.makeText(ctx(), "Site checks cleared", Toast.LENGTH_SHORT).show();
        });
        toggle("Block ads with AdGuard DNS", "The app looks up web addresses through AdGuard's DNS, which blocks advertising and tracking hosts. If AdGuard cannot be reached the normal DNS is used. Turn off if a source stops loading",
            AppPreferences.getAdGuardDns(c), v -> AppPreferences.setAdGuardDns(ctx(), v));

        section("NEW EPISODES");
        toggle("New episode notifications", "Checks every few hours and tells you when a title in your library has a new episode",
            AppPreferences.getNotifyEpisodes(c), v -> AppPreferences.setNotifyEpisodes(ctx(), v));
        toggle("Auto-download new episodes", "Downloads new episodes of titles you have started watching, using your quality, folder and Wi-Fi settings. Uses storage and data",
            AppPreferences.getAutoDownloadNew(c), v -> AppPreferences.setAutoDownloadNew(ctx(), v));

        section("PRIVATE LIBRARY");
        action("Private library PIN", "Long-press the Library title to open it. Change or remove the PIN here.", false, this::privatePin);

        section("SUBTITLES");
        action("Subtitle service key (optional)", "For more subtitle results. Free key from sub.wyzie.io/redeem", false, () -> {
            final android.widget.EditText et = new android.widget.EditText(ctx());
            et.setText(AppPreferences.getWyzieKey(ctx()));
            et.setHint("Paste your key");
            new AlertDialog.Builder(ctx()).setTitle("Subtitle service key").setMessage("Subtitles are found through OpenSubtitles automatically. A free Wyzie key adds a second source.").setView(et)
                .setPositiveButton("Save", (d, w) -> { AppPreferences.setWyzieKey(ctx(), et.getText().toString()); Toast.makeText(ctx(), "Saved", Toast.LENGTH_SHORT).show(); })
                .setNegativeButton("Cancel", null).show();
        });
        toggle("Download subtitles", "Save them next to the video with the same name so any player finds them",
            AppPreferences.getSubDownload(c), v -> AppPreferences.setSubDownload(ctx(), v));
        final String[][] langs = com.fountainhome.streaming.download.SubtitleFetcher.LANGS;
        final String[] langNames = new String[langs.length];
        int langSel = 0;
        for (int i = 0; i < langs.length; i++) { langNames[i] = langs[i][1]; if (langs[i][0].equals(AppPreferences.getSubLang(c))) langSel = i; }
        choice("Subtitle language", "Used for downloads and as the language the player turns on", langNames, langSel,
            i -> AppPreferences.setSubLang(ctx(), langs[i][0]));
        final int[] sizes = {75, 100, 130, 170};
        choice("Text size", null, new String[]{"Small", "Normal", "Large", "Extra large"},
            indexOf(sizes, AppPreferences.getSubSize(c)), i -> AppPreferences.setSubSize(ctx(), sizes[i]));
        final int[] colors = {0xFFFFFFFF, 0xFFFFEB3B, 0xFF80DEEA, 0xFFA5D6A7};
        int colSel = 0;
        for (int i = 0; i < colors.length; i++) if (colors[i] == AppPreferences.getSubColor(c)) colSel = i;
        choice("Text color", null, new String[]{"White", "Yellow", "Cyan", "Green"}, colSel,
            i -> AppPreferences.setSubColor(ctx(), colors[i]));
        final int[] bgs = {0, 25, 50, 75, 100};
        choice("Background", "Box behind the text", new String[]{"None", "Light", "Medium", "Dark", "Solid"},
            indexOf(bgs, AppPreferences.getSubBg(c)), i -> AppPreferences.setSubBg(ctx(), bgs[i]));
        choice("Text edge", null, new String[]{"None", "Outline", "Shadow"},
            AppPreferences.getSubEdge(c), i -> AppPreferences.setSubEdge(ctx(), i));
        final int[] pos = {3, 8, 16, 26};
        choice("Position", "How high the subtitles sit", new String[]{"Lowest", "Low", "Higher", "High"},
            indexOf(pos, AppPreferences.getSubBottom(c)), i -> AppPreferences.setSubBottom(ctx(), pos[i]));

        section("ANIME 18+");
        toggle("Enable 18+ content", "Adds an 18+ filter button on the Anime page. Off by default. Adults only.",
            AppPreferences.getAdultEnabled(c), v -> {
                if (v) {
                    new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle("Adults only")
                        .setMessage("This unlocks adult anime from 18+ sites. Only turn it on if you are 18 or older.")
                        .setPositiveButton("I am 18 or older", (d, w) -> AppPreferences.setAdultEnabled(ctx(), true))
                        .setNegativeButton("Cancel", (d, w) -> requireActivity().recreate())
                        .setOnCancelListener(d -> requireActivity().recreate())
                        .show();
                } else {
                    AppPreferences.setAdultEnabled(ctx(), false);
                    AppPreferences.setAdultMode(ctx(), false);
                }
            });

        section("DATA");
        int[] imgMb = {100, 250, 500, 1000};
        choice("Image cache size", "Posters and backdrops kept on this phone (applies after restart)",
            new String[]{"100 MB", "250 MB", "500 MB", "1 GB"}, indexOf(imgMb, AppPreferences.getImageCacheMb(c)),
            i -> AppPreferences.setImageCacheMb(ctx(), imgMb[i]));
        cacheInfo = action("Clear cache", "Frees space used by saved images and info", false, this::clearCache);
        action("Clear watch history", "Empties Continue Watching", false, () -> {
            LibraryManager.clearList(ctx(), LibraryManager.CONTINUE);
            toast("History cleared");
        });
        action("Clear My List and Favorites", null, true, () -> confirm("Clear your list and favorites?", () -> {
            LibraryManager.clearList(ctx(), LibraryManager.FAVORITES);
            LibraryManager.clearList(ctx(), LibraryManager.WATCHLIST);
            toast("Cleared");
        }));
        action("Error log", "Crashes and errors the app has run into, to copy or send", false,
            () -> startActivity(new android.content.Intent(ctx(), com.fountainhome.streaming.ui.ErrorLogActivity.class)));
        action("Reset all settings", "Puts every option back to its default", true, () -> confirm("Reset all settings?", () -> {
            AppPreferences.clearAll(ctx());
            ThemeManager.applyNightMode(ctx());
            requireActivity().recreate();
        }));
    }

    // ------------------------------------------------------------------ row builders

    private View inflate(int layout) {
        View v = LayoutInflater.from(ctx()).inflate(layout, box, false);
        // Rows share view ids; letting Android "restore" their state after a theme change made every switch copy one value.
        v.setSaveFromParentEnabled(false);
        return v;
    }

    private void section(String name) {
        // rows of other pages are still built (so every field exists) but go into a box that is never shown
        if (hiddenBox == null) hiddenBox = new LinearLayout(ctx());
        boolean mine = pageOf(name).equals(page);
        box = mine ? realBox : hiddenBox;
        if (!mine) return;
        TextView t = (TextView) inflate(R.layout.row_section);
        t.setText(name);
        box.addView(t);
    }

    private void toggle(String title, @Nullable String summary, boolean value, Consumer<Boolean> on) {
        View r = inflate(R.layout.row_switch);
        ((TextView) r.findViewById(R.id.title)).setText(title);
        TextView sum = r.findViewById(R.id.summary);
        if (summary == null) sum.setVisibility(View.GONE); else sum.setText(summary);
        SwitchCompat sw = r.findViewById(R.id.sw);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((v, checked) -> on.accept(checked));
        r.findViewById(R.id.row).setOnClickListener(v -> sw.toggle());
        box.addView(r);
    }

    private void choice(String title, @Nullable String summary, String[] labels, int selected, IntConsumer onPick) {
        View r = inflate(R.layout.row_choice);
        ((TextView) r.findViewById(R.id.title)).setText(title);
        TextView sum = r.findViewById(R.id.summary);
        if (summary == null) sum.setVisibility(View.GONE); else sum.setText(summary);
        TextView value = r.findViewById(R.id.value);
        final int[] cur = {Math.max(0, Math.min(labels.length - 1, selected))};
        value.setText(labels[cur[0]]);
        r.findViewById(R.id.row).setOnClickListener(v -> new AlertDialog.Builder(ctx())
            .setTitle(title)
            .setSingleChoiceItems(labels, cur[0], (d, which) -> {
                cur[0] = which;
                value.setText(labels[which]);
                onPick.accept(which);
                d.dismiss();
            })
            .setNegativeButton("Cancel", null).show());
        box.addView(r);
    }

    private void privatePin() {
        final android.content.Context c = ctx();
        if (!com.fountainhome.streaming.service.PrivateLibrary.hasPin(c)) {
            Toast.makeText(c, "No PIN yet. Long-press the Library title to create one.", Toast.LENGTH_LONG).show();
            return;
        }
        com.fountainhome.streaming.ui.PinDialog.ask(c, "Current PIN", "Enter it to change or remove it", cur -> {
            if (!com.fountainhome.streaming.service.PrivateLibrary.checkPin(c, cur)) return false;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                new AlertDialog.Builder(c).setTitle("Private library PIN").setItems(new String[]{"Change PIN", "Remove PIN"}, (d2, k) -> {
                    if (k == 1) {
                        com.fountainhome.streaming.service.PrivateLibrary.removePin(c);
                        Toast.makeText(c, "PIN removed. Hidden titles stay hidden; long-press the Library title to set a new PIN.", Toast.LENGTH_LONG).show();
                    } else {
                        com.fountainhome.streaming.ui.PinDialog.create(c, "New PIN", pin -> {
                            com.fountainhome.streaming.service.PrivateLibrary.setPin(c, pin);
                            Toast.makeText(c, "PIN changed", Toast.LENGTH_SHORT).show();
                            return true;
                        });
                    }
                }).show());
            return true;
        });
    }

    /** Asks for a number of seconds. */
    private void askSeconds(String title, int current, final java.util.function.IntConsumer save, final TextView summary) {
        final android.widget.EditText et = new android.widget.EditText(ctx());
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(current));
        et.setSelection(et.getText().length());
        new AlertDialog.Builder(ctx()).setTitle(title).setMessage("Seconds (5 to 600)").setView(et)
            .setPositiveButton("Save", (d, w) -> {
                try {
                    int v = Math.max(5, Math.min(600, Integer.parseInt(et.getText().toString().trim())));
                    save.accept(v);
                    if (summary != null) summary.setText("Skips " + v + " seconds");
                } catch (NumberFormatException ignored) { }
            }).setNegativeButton("Cancel", null).show();
    }

    /** A tappable row. Returns the summary TextView so callers can update it. */
    private TextView convertInfo;

    private void deleteKeptOriginals() {
        confirm("Delete the kept original files?", () -> {
            final Context app = ctx().getApplicationContext();
            new Thread(() -> {
                long freed = 0;
                java.util.List<java.io.File> roots = new java.util.ArrayList<>();
                roots.add(com.fountainhome.streaming.download.DownloadManager2.offlineRoot(app));
                for (java.io.File r : roots) {
                    java.io.File[] dirs = r == null ? null : r.listFiles();
                    if (dirs != null) for (java.io.File d : dirs) {
                        java.io.File[] fs = d.isDirectory() ? d.listFiles((x, n) -> n.contains(".original.")) : null;
                        if (fs != null) for (java.io.File f : fs) { long l = f.length(); if (f.delete()) freed += l; }
                    }
                }
                final long fr = freed;
                if (getActivity() != null) requireActivity().runOnUiThread(() -> { toast("Freed " + (fr >> 20) + " MB"); refreshStorage(); });
            }, "fh-del-originals").start();
        });
    }

    private void convertExisting() {
        final Context app = ctx().getApplicationContext();
        final android.widget.ProgressBar bar = new android.widget.ProgressBar(ctx(), null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        final android.widget.FrameLayout box = new android.widget.FrameLayout(ctx());
        box.setPadding(48, 24, 48, 0);
        box.addView(bar);
        final java.util.concurrent.atomic.AtomicBoolean cancel = new java.util.concurrent.atomic.AtomicBoolean(false);
        final AlertDialog dlg = new AlertDialog.Builder(ctx()).setTitle("Looking for videos\u2026").setView(box).setCancelable(false)
            .setNegativeButton("Stop", (x, w) -> cancel.set(true)).show();
        new Thread(() -> {
            int ok = 0, kept = 0, total = 0;
            try {
                final java.util.List<com.fountainhome.streaming.download.DownloadItem> todo = new java.util.ArrayList<>();
                for (com.fountainhome.streaming.download.DownloadItem d : com.fountainhome.streaming.download.AppDatabase.get(app).downloadDao().getCompletedNow()) {
                    if (d.localPath != null && AppPreferences.convertsType(app, d.type) && com.fountainhome.streaming.download.Mp4Converter.canConvert(new java.io.File(d.localPath))) todo.add(d);
                }
                total = todo.size();
                int n = 0;
                for (com.fountainhome.streaming.download.DownloadItem d : todo) {
                    if (cancel.get()) break;
                    n++;
                    final String head = "Converting " + n + " of " + todo.size();
                    final String name = d.title + ("movie".equals(d.type) ? "" : "  S" + d.season + "E" + d.episode);
                    if (getActivity() != null) requireActivity().runOnUiThread(() -> { dlg.setTitle(head); dlg.setMessage(name); bar.setProgress(0); });
                    com.fountainhome.streaming.download.Mp4Converter.Result r = com.fountainhome.streaming.download.Mp4Converter.convert(new java.io.File(d.localPath),
                        pct -> { if (getActivity() != null) requireActivity().runOnUiThread(() -> bar.setProgress(pct)); }, cancel, AppPreferences.getKeepOriginal(app));
                    if (r.ok()) {
                        d.localPath = r.file.getAbsolutePath();
                        d.totalBytes = r.file.length();
                        com.fountainhome.streaming.download.AppDatabase.get(app).downloadDao().update(d);
                        com.fountainhome.streaming.download.DownloadRecovery.recordDownload(d);
                        ok++;
                    } else if (!cancel.get()) {
                        kept++;
                        com.fountainhome.streaming.CrashLogger.append(app, "=== NOT CONVERTED " + name + " ===\n" + r.error);
                    }
                }
            } catch (Throwable t) { com.fountainhome.streaming.CrashLogger.log(app, "convert existing", t); }
            final int fOk = ok, fKept = kept, fTotal = total;
            if (getActivity() != null) requireActivity().runOnUiThread(() -> {
                try { dlg.dismiss(); } catch (Throwable ignored) { }
                toast(fTotal == 0 ? "Nothing to convert" : "Converted " + fOk + (fKept > 0 ? ", kept " + fKept + " as downloaded (see Error log)" : ""));
                refreshStorage();
            });
        }, "fh-convert-all").start();
    }

    private static String convertSummary(android.content.Context c) {
        int m = AppPreferences.getConvertTypes(c);
        if (m == 0) return "Off. New downloads stay exactly as downloaded";
        java.util.List<String> l = new java.util.ArrayList<>();
        if ((m & 1) != 0) l.add("Movies");
        if ((m & 2) != 0) l.add("Series");
        if ((m & 4) != 0) l.add("Anime");
        return "On for " + android.text.TextUtils.join(", ", l) + ". Makes seeking smooth. Existing videos: Options > Convert to MP4 in the player";
    }

    private void pickConvertTypes() {
        final String[] names = {"Movies", "Series", "Anime"};
        final int m = AppPreferences.getConvertTypes(ctx());
        final boolean[] on = {(m & 1) != 0, (m & 2) != 0, (m & 4) != 0};
        new AlertDialog.Builder(ctx()).setTitle("Convert new downloads to MP4")
            .setMultiChoiceItems(names, on, (d, which, checked) -> on[which] = checked)
            .setPositiveButton("Save", (d, w) -> {
                AppPreferences.setConvertTypes(ctx(), (on[0] ? 1 : 0) | (on[1] ? 2 : 0) | (on[2] ? 4 : 0));
                if (convertInfo != null) convertInfo.setText(convertSummary(ctx()));
            }).setNegativeButton("Cancel", null).show();
    }

    private TextView action(String title, @Nullable String summary, boolean danger, @Nullable Runnable run) {
        View r = inflate(R.layout.row_choice);
        TextView t = r.findViewById(R.id.title);
        t.setText(title);
        if (danger) t.setTextColor(ThemeManager.color(ctx(), R.attr.fhDanger));
        TextView sum = r.findViewById(R.id.summary);
        if (summary == null) sum.setVisibility(View.GONE); else sum.setText(summary);
        r.findViewById(R.id.value).setVisibility(View.GONE);
        if (run != null) r.findViewById(R.id.row).setOnClickListener(v -> run.run());
        box.addView(r);
        return sum;
    }

    private void swatches() {
        View r = inflate(R.layout.row_swatches);
        ((TextView) r.findViewById(R.id.title)).setText("Accent color");
        ((TextView) r.findViewById(R.id.summary)).setText("Scroll the row: 12 palettes, then a full colour wheel");
        LinearLayout row = r.findViewById(R.id.swatches);
        String cur = AppPreferences.getThemeAccent(ctx());
        int d = (int) (44 * getResources().getDisplayMetrics().density);
        int m = (int) (6 * getResources().getDisplayMetrics().density);
        int ring = (int) (3 * getResources().getDisplayMetrics().density);
        final int n0 = ThemeManager.ACCENTS.length;
        for (int i = 0; i < n0 + ThemeManager.HUES; i++) {
            final String name = i < n0 ? ThemeManager.ACCENTS[i] : ThemeManager.hueName(i - n0);
            View sw = new View(ctx());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(d, d);
            lp.setMargins(m, m, m, m);
            sw.setLayoutParams(lp);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(ContextCompat.getColor(ctx(), ThemeManager.swatchFor(name)));
            if (name.equals(cur)) g.setStroke(ring, ThemeManager.color(ctx(), R.attr.fhText));
            sw.setBackground(g);
            sw.setContentDescription(i < n0 ? ThemeManager.ACCENT_LABELS[i] : "Colour " + (i - n0 + 1));
            sw.setOnClickListener(v -> {
                AppPreferences.setThemeAccent(ctx(), name);
                requireActivity().recreate();
            });
            row.addView(sw);
        }
        box.addView(r);
    }

    private static int nearest(float[] a, float v) {
        int best = 0;
        for (int i = 1; i < a.length; i++) if (Math.abs(a[i] - v) < Math.abs(a[best] - v)) best = i;
        return best;
    }

    private void backgrounds() {
        final boolean dark = ThemeManager.isNight(ctx());
        final String[] keys = dark ? ThemeManager.BG_DARK : ThemeManager.BG_LIGHT;
        final String[] labels = dark ? ThemeManager.BG_DARK_LABELS : ThemeManager.BG_LIGHT_LABELS;
        View r = inflate(R.layout.row_swatches);
        ((TextView) r.findViewById(R.id.title)).setText("Background tint");
        ((TextView) r.findViewById(R.id.summary)).setText(dark ? "Colour of the dark background (first circle = standard). AMOLED black ignores this" : "Colour of the light background (first circle = standard)");
        LinearLayout row = r.findViewById(R.id.swatches);
        String cur = AppPreferences.getThemeBg(ctx());
        float den = getResources().getDisplayMetrics().density;
        int d = (int) (44 * den), m = (int) (6 * den), ring = (int) (3 * den);
        for (int i = -1; i < keys.length; i++) {
            final String key = i < 0 ? "default" : keys[i];
            View sw = new View(ctx());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(d, d);
            lp.setMargins(m, m, m, m);
            sw.setLayoutParams(lp);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(i < 0 ? ThemeManager.color(ctx(), R.attr.fhSurfaceAlt) : ContextCompat.getColor(ctx(), ThemeManager.bgSwatch(dark, i)));
            g.setStroke(key.equals(cur) ? ring : (int) den, key.equals(cur) ? ThemeManager.color(ctx(), R.attr.fhAccent) : ThemeManager.color(ctx(), R.attr.fhDivider));
            sw.setBackground(g);
            sw.setContentDescription(i < 0 ? "Standard" : labels[i]);
            sw.setOnClickListener(v -> {
                AppPreferences.setThemeBg(ctx(), key);
                requireActivity().recreate();
            });
            row.addView(sw);
        }
        box.addView(r);
    }

    // ------------------------------------------------------------------ actions

    private void refreshStorage() {
        final Context app = ctx().getApplicationContext();
        new Thread(() -> {
            List<DownloadItem> done = AppDatabase.get(app).downloadDao().getCompletedNow();
            long size = 0;
            for (DownloadItem d : done) if (d.localPath != null) size += new File(d.localPath).length();
            String text = done.size() + " videos  ·  " + fmt(size);
            if (getActivity() != null) requireActivity().runOnUiThread(() -> { if (downloadsInfo != null) downloadsInfo.setText(text); });
        }, "fh-settings-storage").start();
        if (cacheInfo != null) cacheInfo.setText("Frees space used by saved images and info  ·  " + fmt(size(ctx().getCacheDir())));
    }

    private void confirmDeleteDownloads() {
        confirm("Delete every downloaded video?", () -> {
            final Context app = ctx().getApplicationContext();
            new Thread(() -> {
                for (DownloadItem d : AppDatabase.get(app).downloadDao().getCompletedNow()) DownloadManager2.delete(app, d);
                if (getActivity() != null) requireActivity().runOnUiThread(() -> { toast("Downloads deleted"); refreshStorage(); });
            }, "fh-delete-downloads").start();
        });
    }

    private void confirmDeleteSavedPages() {
        confirm("Delete all saved pages?", () -> {
            final Context app = ctx().getApplicationContext();
            new Thread(() -> {
                for (OfflineStore.Saved s : OfflineStore.list(app)) OfflineStore.remove(app, s.item.mediaType, s.item.id);
                if (getActivity() != null) requireActivity().runOnUiThread(() -> toast("Saved pages deleted"));
            }, "fh-delete-pages").start();
        });
    }

    private void clearCache() {
        final Context app = ctx().getApplicationContext();
        new Thread(() -> {
            try { com.bumptech.glide.Glide.get(app).clearDiskCache(); } catch (Throwable ignored) {}
            com.fountainhome.streaming.api.TMDBClient.clearCache();
            com.fountainhome.streaming.anime.AniListClient.clearCache();
            if (getActivity() != null) requireActivity().runOnUiThread(() -> {
                try { com.bumptech.glide.Glide.get(app).clearMemory(); } catch (Throwable ignored) {}
                toast("Cache cleared");
                refreshStorage();
            });
        }, "fh-clear-cache").start();
    }

    // ------------------------------------------------------------------ external player

    private String externalSummary() {
        String pkg = AppPreferences.getExternalPlayerPkg(ctx());
        if (pkg.isEmpty() || !com.fountainhome.streaming.download.ExternalPlayers.isInstalled(ctx(), pkg))
            return "Not chosen yet. Tap to pick the app used by \"External player\"";
        return com.fountainhome.streaming.download.ExternalPlayers.labelOf(ctx(), pkg) + "  \u00b7  tap to change";
    }

    private void pickExternalApp() {
        final java.util.List<android.content.pm.ResolveInfo> apps =
            com.fountainhome.streaming.download.ExternalPlayers.installedPlayers(ctx());
        if (apps.isEmpty()) { toast("No other video player is installed on this phone"); return; }
        final android.content.pm.PackageManager pm = ctx().getPackageManager();
        String[] names = new String[apps.size()];
        for (int i = 0; i < names.length; i++) names[i] = String.valueOf(apps.get(i).loadLabel(pm));
        new AlertDialog.Builder(ctx()).setTitle("External player")
            .setItems(names, (d, which) -> {
                AppPreferences.setExternalPlayerPkg(ctx(), apps.get(which).activityInfo.packageName);
                if (extInfo != null) extInfo.setText(externalSummary());
                toast("Downloads will open in " + names[which]);
            }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------------ download folder

    private void refreshFolderInfo() {
        if (folderInfo == null) return;
        String t = DownloadFolder.describe(ctx());
        if (DownloadFolder.customUnavailable(ctx())) t += "  ·  waiting for file access, using app storage for now";
        folderInfo.setText(t);
    }

    @Override public void onResume() { super.onResume(); refreshFolderInfo(); }

    private void pickFolder() {
        final java.util.List<String> names = new java.util.ArrayList<>();
        final java.util.List<Runnable> acts = new java.util.ArrayList<>();
        names.add("App storage (default)");
        acts.add(() -> { AppPreferences.setDownloadDir(ctx(), ""); refreshFolderInfo(); });
        File[] vols = DownloadFolder.appVolumes(ctx());
        for (int i = 1; i < vols.length; i++) {
            final File v = vols[i];
            names.add("SD card / external volume");
            acts.add(() -> { AppPreferences.setDownloadDir(ctx(), v.getAbsolutePath()); refreshFolderInfo(); });
        }
        names.add("Choose a folder\u2026");
        acts.add(() -> treePicker.launch(null));
        new AlertDialog.Builder(ctx()).setTitle("Download folder")
            .setItems(names.toArray(new String[0]), (d, which) -> acts.get(which).run())
            .setNegativeButton("Cancel", null).show();
    }

    /** Folders outside the app's own storage need the "All files access" permission. */
    private void askFileAccessIfNeeded() {
        if (DownloadFolder.hasAllFilesAccess(ctx())) return;
        new AlertDialog.Builder(ctx())
            .setTitle("Allow file access")
            .setMessage("To save downloads in a folder you picked, Fountain Home needs permission to manage files. Until you allow it, downloads go to app storage.")
            .setPositiveButton("Allow", (d, w) -> {
                Intent i = DownloadFolder.allFilesAccessIntent(ctx());
                if (i != null) { try { startActivity(i); } catch (Exception e) { toast("Open Settings > Apps > Fountain Home > Permissions"); } }
                else legacyPermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
            })
            .setNegativeButton("Not now", null).show();
    }

    private void confirm(String message, Runnable yes) {
        new AlertDialog.Builder(ctx()).setMessage(message)
            .setPositiveButton("Yes", (d, w) -> yes.run()).setNegativeButton("Cancel", null).show();
    }

    private void toast(String m) { Toast.makeText(ctx(), m, Toast.LENGTH_SHORT).show(); }

    private static void delete(File d, boolean self) {
        if (d == null) return;
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) delete(f, true);
        if (self) //noinspection ResultOfMethodCallIgnored
            d.delete();
    }

    private static long size(File d) {
        if (d == null) return 0;
        if (d.isFile()) return d.length();
        long s = 0;
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) s += size(f);
        return s;
    }

    private static String fmt(long v) {
        if (v < 1024) return v + " B";
        if (v < 1048576) return (v / 1024) + " KB";
        if (v < 1073741824L) return (v / 1048576) + " MB";
        return String.format(java.util.Locale.US, "%.1f GB", v / 1073741824.0);
    }

    private static int indexOf(String[] a, String v) { for (int i = 0; i < a.length; i++) if (a[i].equalsIgnoreCase(v)) return i; return 0; }
    private static int indexOf(int[] a, int v) { for (int i = 0; i < a.length; i++) if (a[i] == v) return i; return 0; }
    private static int indexOf(float[] a, float v) { for (int i = 0; i < a.length; i++) if (Math.abs(a[i] - v) < 0.01f) return i; return 2; }
}
