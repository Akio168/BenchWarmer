package com.benchwarmer.data;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The last dribble rounds as one line of text, "MODE,seconds,count,playedAt,id;" per round, oldest first. Plain Java; {@link GameScoreStore}
 * keeps the text on the phone.
 */
public final class DribbleHistory {

    public static final int KEEP = 500;      // large enough that nothing drops out before it is backed up

    public static final class Round {
        public final String mode, id;
        public final int seconds, count;
        public final long playedAt;          // 0 = from before dates were kept

        public Round(String mode, int seconds, int count, long playedAt, String id) {
            this.mode = mode;
            this.seconds = seconds;
            this.count = count;
            this.playedAt = playedAt;
            this.id = id;
        }
    }

    private DribbleHistory() { }

    /** Every readable round, oldest first. An old three-field entry gets a new ID here: save {@link #text} to keep it. */
    public static List<Round> rounds(String history) {
        List<Round> out = new ArrayList<>();
        for (String entry : history.split(";")) {
            String[] p = entry.split(",");
            if (p.length != 3 && p.length != 5) continue;
            try {
                out.add(new Round(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                        p.length == 5 ? Long.parseLong(p[3]) : 0, p.length == 5 ? p[4] : UUID.randomUUID().toString()));
            } catch (NumberFormatException ignored) {
                // a damaged entry: skip it
            }
        }
        return out;
    }

    /** The rounds as one line of text, "MODE,seconds,count,playedAt,id;", the newest {@link #KEEP} of them. */
    public static String text(List<Round> rounds) {
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, rounds.size() - KEEP); i < rounds.size(); i++) {
            Round r = rounds.get(i);
            sb.append(r.mode).append(',').append(r.seconds).append(',').append(r.count).append(',')
              .append(r.playedAt).append(',').append(r.id).append(';');
        }
        return sb.toString();
    }

    public static String add(String history, String mode, int seconds, int count, long playedAt, String id) {
        List<Round> all = rounds(history);
        all.add(new Round(mode, seconds, count, playedAt, id));
        return text(all);
    }

    /** The counts of the newest {@code max} rounds of one mode and length, oldest first. */
    public static int[] counts(String history, String mode, int seconds, int max) {
        int[] found = new int[max];
        int n = 0;
        String[] rounds = history.split(";");
        for (int i = rounds.length - 1; i >= 0 && n < max; i--) {
            String[] p = rounds[i].split(",");
            if ((p.length != 3 && p.length != 5) || !p[0].equals(mode) || !p[1].equals(String.valueOf(seconds))) continue;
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
