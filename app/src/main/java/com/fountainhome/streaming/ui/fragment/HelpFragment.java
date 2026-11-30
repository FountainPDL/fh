package com.fountainhome.streaming.ui.fragment;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.ui.PageKit;

/** About > Help: plain-language, step by step. Every topic opens and closes when you tap it. */
public class HelpFragment extends Fragment {

    private static final String[][] TOPICS = {
        {"The basics: what is this app?",
            "Fountain Home lets you watch movies, TV series and anime on your phone. You do not need an account.\n\n"
            + "The bar at the bottom of the screen has the main pages:\n"
            + "• Home: new and popular things to watch.\n"
            + "• Search: type a name to find something.\n"
            + "• Anime: the anime page.\n"
            + "• Library: everything you saved and watched.\n"
            + "• More: settings, downloads, stats and this help.\n\n"
            + "If you are lost, press the back button on your phone. It always takes you one step back."},
        {"How do I watch something?",
            "1. Find a title on Home, or tap Search and type its name.\n"
            + "2. Tap the picture (the poster) of the title. A page with details opens.\n"
            + "3. For a movie, tap the big Play button.\n"
            + "4. For a series or anime, pick the season (if there is one), then tap the episode you want.\n\n"
            + "If it does not start, wait a few seconds. The app tries other video sources by itself. You can also try another source from the list on the page."},
        {"The video player",
            "• Tap the screen once to show the buttons. They hide by themselves after a few seconds.\n"
            + "• Double tap the left or right side to jump back or forward.\n"
            + "• Drag the bar at the bottom to move to another part of the video.\n"
            + "• Skip intro / Skip outro: these buttons appear with the other buttons. Tap one to jump forward. How many seconds it jumps can be changed in More > Settings.\n"
            + "• The lock button stops accidental touches. Tap the lock again to unlock.\n"
            + "• Turn your phone sideways for a bigger picture.\n"
            + "• The three dots open speed, subtitles and quality."},
        {"Saving things to watch later",
            "On any title page you will find buttons to add it to your Watch List (things you plan to watch) or Favorites (things you love). Everything you save is in the Library page.\n\n"
            + "Tip: press and hold a poster anywhere in the app for quick options."},
        {"The Library page",
            "The Library has four tabs at the top:\n"
            + "• Library: all your saved titles. Use the chips (All, Watching, Downloaded...) to filter.\n"
            + "• Updates: shows when new episodes of your series come out.\n"
            + "• History: the titles you watched, newest first. Each title appears once, with the last episode you played.\n"
            + "• Upcoming: a calendar of episodes that are coming soon.\n\n"
            + "To remove something from History, press and hold it."},
        {"Downloading to watch without internet",
            "On a title page, tap the download button next to an episode (or the movie). Choose the quality if asked. The video is saved on your phone.\n\n"
            + "Download several at once: on a series page use Download all and pick, for example, the next episode, the next 5, or only the ones you have not watched.\n\n"
            + "See progress, pause or resume in More > Downloads. Downloads keep going when you leave the app. Do not force close the app while downloading.\n\n"
            + "To watch a download, just open the title page and press play. The app uses the saved file by itself, so no internet is used."},
        {"Subtitles",
            "Downloaded videos try to bring subtitles by themselves. If there are none, or you want another language, open the title page and use the subtitles button on the episode. You can search by language, or pick a subtitle file (.srt or .vtt) from your phone.\n\n"
            + "In the player, open the three dots menu to turn subtitles on or off."},
        {"Private library",
            "If you want some titles to be hidden from everyone, you can put them in the private library. They then disappear from every other page of the app. Set a PIN in More > Settings. To see the private library, open the Library page and unlock it with your PIN. It locks again by itself after a few minutes.\n\n"
            + "Do not forget your PIN. The PIN is also part of a backup."},
        {"Videos from your own phone",
            "In the Library you can add your own video files (Local). Pick them from your phone and they appear in the app like any other title with a player that remembers where you stopped."},
        {"Stats, Storage and Backup (in More)",
            "• Stats: how long you watched, your streak of days, your most watched titles.\n"
            + "• Storage manager: shows how much space downloads use. Delete watched episodes in one tap, or remove a whole title.\n"
            + "• Backup: saves your library, progress and settings to a file. Use it before you reinstall the app or change phones, then restore it from the same page."},
        {"New episode alerts and auto-download",
            "The app checks a few times a day for new episodes of the titles in your Library and sends you a notification. Turn it on or off in More > Settings > Downloads.\n\n"
            + "You can also turn on Auto-download new episodes there. It is off by default. When on, new episodes of titles you already started watching are downloaded for you. This uses phone storage and data, so keep Wi-Fi only on if you have little data.\n\n"
            + "On Android 13 and newer, allow notifications when the app asks."},
        {"Home-screen widget",
            "Press and hold an empty spot on your home screen, choose Widgets, find Fountain Home and drag Continue watching out. It shows the last thing you watched. Tap it to open the app."},
        {"Making the app look yours",
            "Open More > Settings > Theme. Choose a style and an accent colour, or drag the sliders to make any colour you like. The change happens right away."},
        {"Something does not work",
            "• A video will not play: go back and try again, or choose another source on the title page.\n"
            + "• Pictures or lists are empty: check your internet and pull down on the page to refresh.\n"
            + "• A download is stuck: open More > Downloads and tap resume.\n"
            + "• Sound comes late after downloading: turn off \"Convert downloads to MP4\" in More > Settings.\n"
            + "• If nothing helps, close the app fully and open it again."},
    };

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inf, @Nullable ViewGroup c, @Nullable Bundle s) {
        final Context ctx = requireContext();
        LinearLayout[] out = new LinearLayout[1];
        View root = PageKit.page(ctx, "Help", v -> requireActivity().getOnBackPressedDispatcher().onBackPressed(), out);
        LinearLayout body = out[0];
        body.addView(PageKit.text(ctx, "Tap a question to open the answer. Tap it again to close it.", 13, R.attr.fhTextDim, false));
        for (final String[] t : TOPICS) {
            LinearLayout card = PageKit.card(ctx);
            final TextView head = PageKit.text(ctx, "+  " + t[0], 15, R.attr.fhText, true);
            final TextView answer = PageKit.text(ctx, t[1], 14, R.attr.fhTextDim, false);
            answer.setLineSpacing(PageKit.dp(ctx, 3), 1f);
            answer.setPadding(0, PageKit.dp(ctx, 10), 0, 0);
            answer.setVisibility(View.GONE);
            card.addView(head);
            card.addView(answer);
            card.setOnClickListener(v -> {
                boolean open = answer.getVisibility() == View.VISIBLE;
                answer.setVisibility(open ? View.GONE : View.VISIBLE);
                head.setText((open ? "+  " : "−  ") + t[0]);
            });
            body.addView(card);
        }
        return root;
    }
}
