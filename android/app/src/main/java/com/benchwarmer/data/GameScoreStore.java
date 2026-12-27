package com.benchwarmer.data;

import android.content.Context;
import android.content.SharedPreferences;

/** The best results on this phone: the Star game score, the most dribbles in a 30 s and a 60 s round, and the 3-point contest. */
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

    public int bestTimed(int seconds) {
        return prefs.getInt("best_timed_" + seconds, 0);
    }

    /** Best 3-point contest score (0 = none yet). */
    public int bestContest() {
        return prefs.getInt("best_contest", 0);
    }

    public void submitContest(int points) {
        if (points > bestContest()) prefs.edit().putInt("best_contest", points).apply();
    }

    /** The last full contest round, as {@code ContestRound.code()}; empty before the first one. */
    public String lastContest() {
        return prefs.getString("last_contest", "");
    }

    public void saveLastContest(String code) {
        prefs.edit().putString("last_contest", code).apply();
    }

    /** The finished rounds, for the chart on the Dribble tab (see {@link DribbleHistory}). */
    public void addRound(String mode, int seconds, int count) {
        prefs.edit().putString("rounds", DribbleHistory.add(prefs.getString("rounds", ""), mode, seconds, count)).apply();
    }

    public int[] lastRounds(String mode, int seconds, int max) {
        return DribbleHistory.counts(prefs.getString("rounds", ""), mode, seconds, max);
    }

    /** @return true when {@code count} dribbles is a new best for a round of this length (and it was saved) */
    public boolean submitTimed(int seconds, int count) {
        if (count <= bestTimed(seconds)) return false;
        prefs.edit().putInt("best_timed_" + seconds, count).apply();
        return true;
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
