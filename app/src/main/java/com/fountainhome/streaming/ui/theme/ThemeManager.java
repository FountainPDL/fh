package com.fountainhome.streaming.ui.theme;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.AttrRes;
import androidx.annotation.ColorInt;
import androidx.annotation.ColorRes;
import androidx.annotation.StyleRes;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.fountainhome.streaming.R;
import com.fountainhome.streaming.service.AppPreferences;

/** One place for light/dark mode, AMOLED black and the accent palettes. */
public final class ThemeManager {
    private ThemeManager() {}

    public static final String MODE_SYSTEM = "system", MODE_LIGHT = "light", MODE_DARK = "dark", MODE_AMOLED = "amoled";
    public static final String[] MODES = {MODE_SYSTEM, MODE_LIGHT, MODE_DARK, MODE_AMOLED};
    public static final String[] MODE_LABELS = {"Follow system", "Light", "Dark", "AMOLED black"};

    public static final String[] ACCENTS = {"purple", "blue", "red", "green", "orange", "pink", "teal",
        "gold", "crimson", "mint", "slate", "dynamic"};
    public static final String[] ACCENT_LABELS = {"Purple", "Blue", "Rose", "Green", "Orange", "Pink", "Teal",
        "Gold", "Crimson", "Mint", "Slate", "Material You"};

    @StyleRes public static int overlayFor(String accent) {
        int hi = hueIndex(accent);
        if (hi >= 0) return HUE_OVERLAY[hi];
        switch (accent) {
            case "blue": return R.style.ThemeOverlay_Accent_Blue;
            case "red": return R.style.ThemeOverlay_Accent_Red;
            case "green": return R.style.ThemeOverlay_Accent_Green;
            case "orange": return R.style.ThemeOverlay_Accent_Orange;
            case "pink": return R.style.ThemeOverlay_Accent_Pink;
            case "teal": return R.style.ThemeOverlay_Accent_Teal;
            case "gold": return R.style.ThemeOverlay_Accent_Gold;
            case "crimson": return R.style.ThemeOverlay_Accent_Crimson;
            case "mint": return R.style.ThemeOverlay_Accent_Mint;
            case "slate": return R.style.ThemeOverlay_Accent_Slate;
            case "dynamic": return R.style.ThemeOverlay_Accent_Dynamic;
            default: return R.style.ThemeOverlay_Accent_Purple;
        }
    }

    @ColorRes public static int swatchFor(String accent) {
        int hi = hueIndex(accent);
        if (hi >= 0) return HUE_SWATCH[hi];
        switch (accent) {
            case "blue": return R.color.accent_blue;
            case "red": return R.color.accent_red;
            case "green": return R.color.accent_green;
            case "orange": return R.color.accent_orange;
            case "pink": return R.color.accent_pink;
            case "teal": return R.color.accent_teal;
            case "gold": return R.color.accent_gold;
            case "crimson": return R.color.accent_crimson;
            case "mint": return R.color.accent_mint;
            case "slate": return R.color.accent_slate;
            case "dynamic": return R.color.accent_dynamic;
            default: return R.color.accent_purple;
        }
    }


    // ---- more accents: a colour wheel in 30 steps
    public static final int HUES = 30;
    private static final int[] HUE_OVERLAY = {R.style.ThemeOverlay_Accent_H00, R.style.ThemeOverlay_Accent_H01, R.style.ThemeOverlay_Accent_H02, R.style.ThemeOverlay_Accent_H03, R.style.ThemeOverlay_Accent_H04, R.style.ThemeOverlay_Accent_H05, R.style.ThemeOverlay_Accent_H06, R.style.ThemeOverlay_Accent_H07, R.style.ThemeOverlay_Accent_H08, R.style.ThemeOverlay_Accent_H09, R.style.ThemeOverlay_Accent_H10, R.style.ThemeOverlay_Accent_H11, R.style.ThemeOverlay_Accent_H12, R.style.ThemeOverlay_Accent_H13, R.style.ThemeOverlay_Accent_H14, R.style.ThemeOverlay_Accent_H15, R.style.ThemeOverlay_Accent_H16, R.style.ThemeOverlay_Accent_H17, R.style.ThemeOverlay_Accent_H18, R.style.ThemeOverlay_Accent_H19, R.style.ThemeOverlay_Accent_H20, R.style.ThemeOverlay_Accent_H21, R.style.ThemeOverlay_Accent_H22, R.style.ThemeOverlay_Accent_H23, R.style.ThemeOverlay_Accent_H24, R.style.ThemeOverlay_Accent_H25, R.style.ThemeOverlay_Accent_H26, R.style.ThemeOverlay_Accent_H27, R.style.ThemeOverlay_Accent_H28, R.style.ThemeOverlay_Accent_H29};
    private static final int[] HUE_SWATCH = {R.color.accent_h00, R.color.accent_h01, R.color.accent_h02, R.color.accent_h03, R.color.accent_h04, R.color.accent_h05, R.color.accent_h06, R.color.accent_h07, R.color.accent_h08, R.color.accent_h09, R.color.accent_h10, R.color.accent_h11, R.color.accent_h12, R.color.accent_h13, R.color.accent_h14, R.color.accent_h15, R.color.accent_h16, R.color.accent_h17, R.color.accent_h18, R.color.accent_h19, R.color.accent_h20, R.color.accent_h21, R.color.accent_h22, R.color.accent_h23, R.color.accent_h24, R.color.accent_h25, R.color.accent_h26, R.color.accent_h27, R.color.accent_h28, R.color.accent_h29};

    // ---- backgrounds (dark ones apply in dark mode, light ones in light mode)
    public static final String[] BG_DARK = {"midnight", "ocean", "forest", "plum", "wine", "coffee", "graphite"};
    public static final String[] BG_DARK_LABELS = {"Midnight", "Ocean", "Forest", "Plum", "Wine", "Coffee", "Graphite"};
    private static final int[] BG_DARK_OVERLAY = {R.style.ThemeOverlay_Bg_Midnight, R.style.ThemeOverlay_Bg_Ocean, R.style.ThemeOverlay_Bg_Forest, R.style.ThemeOverlay_Bg_Plum, R.style.ThemeOverlay_Bg_Wine, R.style.ThemeOverlay_Bg_Coffee, R.style.ThemeOverlay_Bg_Graphite};
    private static final int[] BG_DARK_SWATCH = {R.color.bgx_midnight_alt, R.color.bgx_ocean_alt, R.color.bgx_forest_alt, R.color.bgx_plum_alt, R.color.bgx_wine_alt, R.color.bgx_coffee_alt, R.color.bgx_graphite_alt};
    public static final String[] BG_LIGHT = {"paper", "sky", "minty", "rose", "lavender", "fog"};
    public static final String[] BG_LIGHT_LABELS = {"Paper", "Sky", "Mist", "Blush", "Lavender", "Fog"};
    private static final int[] BG_LIGHT_OVERLAY = {R.style.ThemeOverlay_Bg_Paper, R.style.ThemeOverlay_Bg_Sky, R.style.ThemeOverlay_Bg_Minty, R.style.ThemeOverlay_Bg_Rose, R.style.ThemeOverlay_Bg_Lavender, R.style.ThemeOverlay_Bg_Fog};
    private static final int[] BG_LIGHT_SWATCH = {R.color.bgx_paper_alt, R.color.bgx_sky_alt, R.color.bgx_minty_alt, R.color.bgx_rose_alt, R.color.bgx_lavender_alt, R.color.bgx_fog_alt};

    public static String hueName(int i) { return "h" + (i < 10 ? "0" : "") + i; }

    private static int hueIndex(String accent) {
        if (accent != null && accent.length() == 3 && accent.charAt(0) == 'h') {
            try { int i = Integer.parseInt(accent.substring(1)); if (i >= 0 && i < HUES) return i; } catch (NumberFormatException ignored) { }
        }
        return -1;
    }

    private static int indexIn(String[] a, String k) { for (int i = 0; i < a.length; i++) if (a[i].equals(k)) return i; return -1; }

    /** Colour shown in the picker for a background name (empty = default). */
    @ColorRes public static int bgSwatch(boolean dark, int i) { return dark ? BG_DARK_SWATCH[i] : BG_LIGHT_SWATCH[i]; }

    // ---- text size
    public static final float[] TEXT_SCALES = {0.85f, 1.0f, 1.15f, 1.3f};
    public static final String[] TEXT_SCALE_LABELS = {"Small", "Normal", "Large", "Extra large"};

    /** Call once at startup and whenever the mode changes. */
    public static void applyNightMode(Context c) {
        String m = AppPreferences.getThemeMode(c);
        AppCompatDelegate.setDefaultNightMode(
            MODE_LIGHT.equals(m) ? AppCompatDelegate.MODE_NIGHT_NO
            : MODE_SYSTEM.equals(m) ? AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            : AppCompatDelegate.MODE_NIGHT_YES);
    }

    /** Wrap a base context so the chosen text size applies (call from attachBaseContext). */
    public static Context scaled(Context base) {
        float f = AppPreferences.getTextScale(base);
        if (Math.abs(f - 1f) < 0.01f) return base;
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.fontScale = cfg.fontScale * f;
        return base.createConfigurationContext(cfg);
    }

    /** Call at the very start of every activity's onCreate, before super.onCreate. */
    public static void apply(Activity a) {
        final boolean wall = dynamicAvailable() && AppPreferences.getDynamicTheme(a);
        a.getTheme().applyStyle(overlayFor(wall ? "dynamic" : AppPreferences.getThemeAccent(a)), true);
        String bg = AppPreferences.getThemeBg(a);
        if (wall) {
            a.getTheme().applyStyle(R.style.ThemeOverlay_Bg_Wallpaper, true);
        } else if (isNight(a)) {
            int i = indexIn(BG_DARK, bg);
            if (i >= 0) a.getTheme().applyStyle(BG_DARK_OVERLAY[i], true);
        } else {
            int i = indexIn(BG_LIGHT, bg);
            if (i >= 0) a.getTheme().applyStyle(BG_LIGHT_OVERLAY[i], true);
        }
        if (MODE_AMOLED.equals(AppPreferences.getThemeMode(a)) && isNight(a))
            a.getTheme().applyStyle(R.style.ThemeOverlay_Amoled, true);
    }

    /** Colours taken from the phone wallpaper need Android 12 or newer. */
    public static boolean dynamicAvailable() { return android.os.Build.VERSION.SDK_INT >= 31; }

    /** Status and navigation bar icons must be dark on a light theme and light on a dark one. */
    public static void styleBars(Activity a) {
        View decor = a.getWindow().getDecorView();
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(a.getWindow(), decor);
        boolean light = !isNight(a);
        c.setAppearanceLightStatusBars(light);
        c.setAppearanceLightNavigationBars(light);
    }

    public static boolean isNight(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Resolve a theme attribute (for example R.attr.fhAccent) to a color for this context's theme. */
    @ColorInt public static int color(Context c, @AttrRes int attr) {
        TypedValue tv = new TypedValue();
        if (!c.getTheme().resolveAttribute(attr, tv, true)) return 0;
        if (tv.resourceId != 0) return ContextCompat.getColor(c, tv.resourceId);
        return tv.data;
    }

    public static String statusLabel(String status) {
        switch (status) {
            case AppPreferences.STATUS_PLAN: return "Planning";
            case AppPreferences.STATUS_WATCH: return "Watching";
            case AppPreferences.STATUS_DONE: return "Watched";
            case AppPreferences.STATUS_DROP: return "Dropped";
            default: return "Set Status";
        }
    }

    @ColorInt public static int statusColor(Context c, String status) {
        switch (status) {
            case AppPreferences.STATUS_PLAN: return color(c, R.attr.fhInfo);
            case AppPreferences.STATUS_WATCH: return color(c, R.attr.fhSuccess);
            case AppPreferences.STATUS_DONE: return color(c, R.attr.fhAccent);
            case AppPreferences.STATUS_DROP: return color(c, R.attr.fhDanger);
            default: return color(c, R.attr.fhTextDim);
        }
    }

    @ColorInt public static int accent(Context c) { return color(c, R.attr.fhAccent); }
}
