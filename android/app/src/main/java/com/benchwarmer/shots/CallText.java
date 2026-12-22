package com.benchwarmer.shots;

/**
 * Decides what the app says out loud. It is told the score after every frame and returns a sentence only when something changed:
 * a new shot, a correction or a removed shot. Plain Java (the speaking itself is Android, in ui/SpeechCaller).
 */
public final class CallText {

    /** From this many makes in a row the streak is called out. */
    private static final int STREAK_WORTH_SAYING = 3;

    private int makes, attempts;

    /** Forget the previous score (a new session starts at 0 of 0). */
    public void reset() {
        makes = 0;
        attempts = 0;
    }

    /**
     * @param streak makes in a row right now
     * @return the sentence to speak, or null when the score did not change
     */
    public String update(int newMakes, int newAttempts, int streak) {
        int madeDiff = newMakes - makes, shotDiff = newAttempts - attempts;
        makes = newMakes;
        attempts = newAttempts;
        String score = newMakes + " of " + newAttempts;
        if (shotDiff > 0) {
            String call = (madeDiff > 0 ? "Make, " : "Miss, ") + score;
            return madeDiff > 0 && streak >= STREAK_WORTH_SAYING ? call + ". " + streak + " in a row" : call;
        }
        if (shotDiff < 0) return "Removed, " + score;
        if (madeDiff != 0) return "Changed to " + (madeDiff > 0 ? "make, " : "miss, ") + score;
        return null;
    }

    /** Said after End. */
    public static String sessionOver(int makes, int attempts) {
        if (attempts == 0) return "Session over. No shots.";
        return "Session over. " + makes + " of " + attempts + ", " + Math.round(100.0 * makes / attempts) + " percent";
    }
}
