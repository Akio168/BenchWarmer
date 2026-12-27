package com.benchwarmer.data;

/**
 * The last dribble rounds as one line of text, "MODE,seconds,count;" per round, oldest first. Plain Java; {@link GameScoreStore}
 * keeps the text on the phone.
 */
public final class DribbleHistory {

    public static final int KEEP = 20;

    private DribbleHistory() { }

    /** @return the history with this round at the end, the oldest ones dropped beyond {@link #KEEP} */
    public static String add(String history, String mode, int seconds, int count) {
        String[] rounds = (history + mode + "," + seconds + "," + count).split(";");
        StringBuilder out = new StringBuilder();
        for (int i = Math.max(0, rounds.length - KEEP); i < rounds.length; i++) out.append(rounds[i]).append(';');
        return out.toString();
    }

    /** The counts of the newest {@code max} rounds of one mode and length, oldest first. */
    public static int[] counts(String history, String mode, int seconds, int max) {
        int[] found = new int[max];
        int n = 0;
        String[] rounds = history.split(";");
        for (int i = rounds.length - 1; i >= 0 && n < max; i--) {
            String[] p = rounds[i].split(",");
            if (p.length != 3 || !p[0].equals(mode) || !p[1].equals(String.valueOf(seconds))) continue;
            try {
                found[max - 1 - n] = Integer.parseInt(p[2]);
                n++;
            } catch (NumberFormatException ignored) {
                // a damaged entry: skip it
            }
        }
        int[] out = new int[n];
        System.arraycopy(found, max - n, out, 0, n);
        return out;
    }
}
