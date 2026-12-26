package com.benchwarmer;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

import com.benchwarmer.ui.Appearance;

/** Runs once before any screen: applies the saved light / dark choice. */
public class BenchWarmerApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppCompatDelegate.setDefaultNightMode(Appearance.saved(this));
    }
}
