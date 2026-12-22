package com.benchwarmer.data;

import java.util.ArrayList;
import java.util.List;

/** The numbers the start screen shows, worked out from the history. Plain Java. */
public final class HomeStats {

    public final int sessions, shots, makes, bestStreak;
    /** The most recent sessions for the chart, OLDEST first (time runs left to right). */
    public final List<SessionRecord> trend;

    /** @param newestFirst the history as {@link HistoryStore#list()} returns it */
    public HomeStats(List<SessionRecord> newestFirst, int trendLength) {
        int s = 0, m = 0, best = 0;
        for (SessionRecord r : newestFirst) {
            s += r.attempts;
            m += r.makes;
            best = Math.max(best, r.bestStreak);
        }
        sessions = newestFirst.size();
        shots = s;
        makes = m;
        bestStreak = best;
        trend = new ArrayList<>();
        for (int i = Math.min(trendLength, newestFirst.size()) - 1; i >= 0; i--) trend.add(newestFirst.get(i));
    }

    /** Made shots out of all shots ever, 0-100. */
    public double percent() {
        return shots == 0 ? 0 : 100.0 * makes / shots;
    }
}
