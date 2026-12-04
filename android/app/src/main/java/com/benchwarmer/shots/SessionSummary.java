package com.benchwarmer.shots;

import java.util.Locale;

/** Turns the numbers of a finished (or running) session into the text shown on the summary screen. Plain Java. */
public final class SessionSummary {
    private SessionSummary() {
    }

    /** "18:42" or "1:02:05". */
    public static String duration(double seconds) {
        long s = Math.max(0, Math.round(seconds));
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec) : String.format(Locale.US, "%d:%02d", m, sec);
    }

    /** The headline: "63 / 85  (74%)", or a friendly line when nothing was shot. */
    public static String headline(int makes, int attempts) {
        if (attempts == 0) return "No shots yet";
        return String.format(Locale.US, "%d / %d  (%.0f%%)", makes, attempts, 100.0 * makes / attempts);
    }

    /** A few lines of detail, e.g. "Time 18:42\nBest streak 9 makes\nMisses 22". */
    public static String details(int makes, int attempts, double seconds, int bestStreak) {
        StringBuilder sb = new StringBuilder("Time ").append(duration(seconds));
        if (attempts > 0) {
            sb.append("\nBest streak ").append(bestStreak).append(bestStreak == 1 ? " make" : " makes");
            sb.append("\nMisses ").append(attempts - makes);
            if (seconds >= 60) sb.append(String.format(Locale.US, "\nShots per minute %.1f", attempts / (seconds / 60.0)));
        }
        return sb.toString();
    }
}
