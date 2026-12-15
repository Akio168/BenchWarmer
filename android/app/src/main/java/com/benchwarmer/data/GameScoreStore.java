package com.benchwarmer.data;

import android.content.Context;
import android.content.SharedPreferences;

/** The best Star game score on this phone (one number in SharedPreferences, no database yet). */
public final class GameScoreStore {

    private static final String PREFS = "benchwarmer_dribble";
    private static final String KEY_BEST = "best_star_score";

    private final SharedPreferences prefs;

    public GameScoreStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public int best() {
        return prefs.getInt(KEY_BEST, 0);
    }

    /** @return true when {@code score} is a new best (and it was saved) */
    public boolean submit(int score) {
        if (score > best()) {
            prefs.edit().putInt(KEY_BEST, score).apply();
            return true;
        }
        return false;
    }
}
