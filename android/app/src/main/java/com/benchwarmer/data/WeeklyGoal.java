package com.benchwarmer.data;

import java.util.List;

/** Shots taken in the last seven days, against a fixed goal. Plain Java. */
public final class WeeklyGoal {

    public static final int SHOTS = 100;
    private static final long WEEK_MS = 7L * 24 * 60 * 60 * 1000;

    private WeeklyGoal() { }

    public static int shotsThisWeek(List<SessionRecord> sessions, long nowMillis) {
        int n = 0;
        for (SessionRecord r : sessions) {
            if (nowMillis - r.startedAtMillis < WEEK_MS) n += r.attempts;
        }
        return n;
    }
}
