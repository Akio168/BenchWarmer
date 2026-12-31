package com.benchwarmer.data.sync;

import com.benchwarmer.BuildConfig;

/** The project to back up to, from local.properties. Empty in a build without it: the app then stays offline. */
public final class SupabaseConfig {
    public static final String URL = BuildConfig.SUPABASE_URL;
    public static final String KEY = BuildConfig.SUPABASE_KEY;

    public static boolean available() { return URL.startsWith("https://") && !KEY.isEmpty(); }
}
