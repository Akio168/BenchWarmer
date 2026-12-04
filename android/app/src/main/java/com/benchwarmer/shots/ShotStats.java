package com.benchwarmer.shots;

import java.util.ArrayList;
import java.util.List;

/** Running totals for a session: makes, attempts, accuracy, recent results and streaks. */
public final class ShotStats {

    private int attempts, makes;
    private final List<Boolean> results = new ArrayList<>();      // every counted shot, oldest first (true = make)

    public void add(ShotEvent e) {
        attempts++;
        if (e.made) makes++;
        results.add(e.made);
    }

    /** Takes the latest shot back out of the totals (used when the user corrects or removes it). */
    public void undo(ShotEvent e) {
        if (attempts == 0) return;
        attempts--;
        if (e.made && makes > 0) makes--;
        if (!results.isEmpty()) results.remove(results.size() - 1);
    }

    public int attempts() { return attempts; }
    public int makes() { return makes; }

    /** Accuracy in percent (0 when there are no attempts yet). */
    public double percent() {
        return attempts == 0 ? 0 : 100.0 * makes / attempts;
    }

    /** The last up to {@code n} results, oldest first (true = make). */
    public boolean[] recent(int n) {
        int count = Math.min(n, results.size());
        boolean[] out = new boolean[count];
        for (int i = 0; i < count; i++) out[i] = results.get(results.size() - count + i);
        return out;
    }

    /** Makes in a row at the end of the session (0 if the last shot was a miss). */
    public int currentStreak() {
        int n = 0;
        for (int i = results.size() - 1; i >= 0 && results.get(i); i--) n++;
        return n;
    }

    /** The longest run of makes in the whole session. */
    public int bestStreak() {
        int best = 0, run = 0;
        for (boolean made : results) {
            run = made ? run + 1 : 0;
            best = Math.max(best, run);
        }
        return best;
    }

    public void reset() {
        attempts = makes = 0;
        results.clear();
    }
}
