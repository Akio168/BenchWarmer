package com.benchwarmer.data;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

public class HomeStatsTest {

    private static SessionRecord record(long started, int makes, int attempts, int streak) {
        return new SessionRecord(started, 60, makes, attempts, streak, "sideline", "FIBA", "", new ArrayList<>());
    }

    @Test
    public void totalsCoverEverySession_chartOnlyTheNewestOldestFirst() {
        HomeStats h = new HomeStats(Arrays.asList(record(3, 8, 10, 4), record(2, 1, 10, 1), record(1, 6, 20, 7)), 2);
        assertEquals(3, h.sessions);
        assertEquals(40, h.shots);
        assertEquals(15, h.makes);
        assertEquals(7, h.bestStreak);
        assertEquals(37.5, h.percent(), 1e-9);
        assertEquals(2, h.trend.size());
        assertEquals(2, h.trend.get(0).startedAtMillis);
        assertEquals(3, h.trend.get(1).startedAtMillis);
    }

    @Test
    public void emptyHistory() {
        HomeStats h = new HomeStats(Collections.<SessionRecord>emptyList(), 10);
        assertEquals(0, h.shots);
        assertEquals(0.0, h.percent(), 1e-9);
        assertEquals(0, h.trend.size());
    }
}
