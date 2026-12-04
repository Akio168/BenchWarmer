package com.benchwarmer.shots;

/** Running totals for a session: makes, attempts, accuracy. */
public final class ShotStats {

    private int attempts, makes;

    public void add(ShotEvent e) {
        attempts++;
        if (e.made) makes++;
    }

    /** Takes a shot back out of the totals (used when the user corrects a verdict). */
    public void undo(ShotEvent e) {
        if (attempts == 0) return;
        attempts--;
        if (e.made && makes > 0) makes--;
    }

    public int attempts() { return attempts; }
    public int makes() { return makes; }

    /** Accuracy in percent (0 when there are no attempts yet). */
    public double percent() {
        return attempts == 0 ? 0 : 100.0 * makes / attempts;
    }

    public void reset() {
        attempts = makes = 0;
    }
}
