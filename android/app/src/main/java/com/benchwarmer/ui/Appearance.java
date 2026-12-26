package com.benchwarmer.ui;

import android.app.Activity;
import android.content.Context;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/** Light / dark choice: "follow the phone", light, or dark. Saved on the phone and applied to the whole app. */
public final class Appearance {

    private static final String PREFS = "appearance";
    private static final String KEY = "mode";

    private Appearance() { }

    /** One of AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM / _NO / _YES. */
    public static int saved(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    public static void choose(Context context, int mode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, mode).apply();
        AppCompatDelegate.setDefaultNightMode(mode);        // screens that are open are redrawn with the new colours
    }

    /** Dark clock and battery icons on a light screen, white ones on a dark screen. */
    public static void matchSystemBars(Activity activity) {
        boolean light = activity.getResources().getBoolean(com.benchwarmer.R.bool.light_bars);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(activity.getWindow(), activity.getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(light);
        bars.setAppearanceLightNavigationBars(light);
    }
}
