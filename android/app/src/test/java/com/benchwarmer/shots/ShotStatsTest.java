package com.benchwarmer.shots;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ShotStatsTest {

    private static ShotEvent shot(boolean made) {
        return new ShotEvent(made, 0, 1, "t");
    }

    private static ShotStats with(boolean... results) {
        ShotStats s = new ShotStats();
        for (boolean r : results) s.add(shot(r));
        return s;
    }

    @Test
    public void recentReturnsTheLastResultsOldestFirst() {
        ShotStats s = with(true, false, true, true, false);
        assertArrayEquals(new boolean[]{true, true, false}, s.recent(3));
        assertArrayEquals(new boolean[]{true, false, true, true, false}, s.recent(10));    // fewer than asked: all of them
        assertEquals(0, new ShotStats().recent(10).length);
    }

    @Test
    public void streaks() {
        ShotStats s = with(true, true, true, false, true, true);
        assertEquals(2, s.currentStreak());
        assertEquals(3, s.bestStreak());
        s.add(shot(false));
        assertEquals(0, s.currentStreak());
        assertEquals(3, s.bestStreak());
        assertEquals(0, new ShotStats().bestStreak());
    }

    @Test
    public void undoRemovesTheLatestResultFromEverything() {
        ShotStats s = with(true, false, true);
        s.undo(shot(true));                                    // the user removes the last shot (a make)
        assertEquals(2, s.attempts());
        assertEquals(1, s.makes());
        assertArrayEquals(new boolean[]{true, false}, s.recent(10));
        s.add(shot(false));                                    // ... or flips it: undo + add the corrected one
        assertEquals(3, s.attempts());
        assertArrayEquals(new boolean[]{true, false, false}, s.recent(10));
    }

    @Test
    public void resetClearsTheHistory() {
        ShotStats s = with(true, true);
        s.reset();
        assertEquals(0, s.attempts());
        assertEquals(0, s.recent(10).length);
        assertEquals(0, s.bestStreak());
    }

    @Test
    public void sessionSummaryText() {
        assertEquals("No shots yet", SessionSummary.headline(0, 0));
        assertEquals("63 / 85  (74%)", SessionSummary.headline(63, 85));
        assertEquals("18:42", SessionSummary.duration(1122));
        assertEquals("1:02:05", SessionSummary.duration(3725));
        assertEquals("0:00", SessionSummary.duration(-5));
        assertEquals("Time 0:30", SessionSummary.details(0, 0, 30, 0));
        String d = SessionSummary.details(63, 85, 1122, 9);
        org.junit.Assert.assertTrue(d, d.contains("Best streak 9 makes") && d.contains("Misses 22") && d.contains("Shots per minute 4.5"));
        org.junit.Assert.assertTrue(SessionSummary.details(1, 1, 20, 1).contains("Best streak 1 make\n"));
    }

    @Test
    public void snapshotCarriesTheRecentResultsAndTheSessionTime() {
        ShotSession session = new ShotSession();
        session.update(100.0, new java.util.ArrayList<>());
        session.update(160.0, new java.util.ArrayList<>());
        assertEquals(60.0, session.snapshot().sessionSeconds, 1e-9);
        assertEquals(0, session.snapshot().recent.length);
        session.reset();
        assertEquals(0.0, session.snapshot().sessionSeconds, 1e-9);
    }
}
