package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class StarGameTest {

    private static final List<StarGame.Hand> NO_HANDS = Collections.emptyList();

    private static StarGame newGame(StarGameConfig cfg) {
        StarGame g = new StarGame(cfg, 1.0);
        g.start(0.0);
        return g;
    }

    /** Steps the game from {@code from} to {@code to} in 0.05 s frames; returns every event. */
    private static List<StarGame.Event> run(StarGame g, double from, double to, List<StarGame.Hand> hands, boolean live) {
        List<StarGame.Event> all = new ArrayList<>();
        for (double t = from; t <= to + 1e-9; t += 0.05) all.addAll(g.update(t, hands, live));
        return all;
    }

    private static int count(List<StarGame.Event> events, StarGame.EventType type) {
        int n = 0;
        for (StarGame.Event e : events) if (e.type == type) n++;
        return n;
    }

    @Test
    public void firstStarAppearsAfterTheDelay_andFallsAtTheConfiguredSpeed() {
        StarGameConfig cfg = new StarGameConfig();
        StarGame g = newGame(cfg);
        run(g, 0.05, 0.45, NO_HANDS, true);
        assertEquals(0, g.snapshot(0.45).starX.length);                 // nothing before 0.5 s
        run(g, 0.5, 1.5, NO_HANDS, true);                               // spawns at 0.5, then falls for 1.0 s
        StarGame.Snapshot s = g.snapshot(1.5);
        assertTrue(s.starX.length >= 1);
        assertEquals(-cfg.starRadius + cfg.baseSpeed * 1.0, s.starY[0], 0.02);
    }

    @Test
    public void handOnAStarWhileLive_scoresTenAndRemovesIt() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        List<StarGame.Hand> hands = Collections.singletonList(new StarGame.Hand(s.starX[0], s.starY[0], 0.09));
        List<StarGame.Event> ev = g.update(1.55, hands, true);
        assertEquals(1, count(ev, StarGame.EventType.CAUGHT));
        assertEquals(10, g.score());
        assertEquals(1, g.snapshot(1.55).caught);
        assertEquals(10, ev.get(0).points);
        assertEquals(1.55, g.snapshot(1.55).lastCatchT, 1e-9);
    }

    @Test
    public void handOnAStarWhileDead_scoresNothingButRemovesIt() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        int before = s.starX.length;
        List<StarGame.Hand> hands = Collections.singletonList(new StarGame.Hand(s.starX[0], s.starY[0], 0.09));
        List<StarGame.Event> ev = g.update(1.55, hands, false);
        assertEquals(1, count(ev, StarGame.EventType.CAUGHT_DEAD));
        assertEquals(0, g.score());
        StarGame.Snapshot after = g.snapshot(1.55);
        assertEquals(before - 1, after.starX.length);
        assertEquals(1.55, after.lastDeadCatchT, 1e-9);
        assertTrue(Double.isNaN(after.lastCatchT));
    }

    @Test
    public void aHandTooFarAway_catchesNothing() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        double reach = 0.09 + s.starRadius[0];
        List<StarGame.Hand> hands = Collections.singletonList(new StarGame.Hand(s.starX[0] + reach + 0.05, s.starY[0], 0.09));
        assertEquals(0, count(g.update(1.55, hands, true), StarGame.EventType.CAUGHT));
        assertEquals(0, g.score());
    }

    @Test
    public void eitherOfTwoHandsCanCatch() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        List<StarGame.Hand> hands = new ArrayList<>();
        hands.add(new StarGame.Hand(0.0, 0.0, 0.09));                    // far away
        hands.add(new StarGame.Hand(s.starX[0], s.starY[0], 0.09));      // on the star
        assertEquals(1, count(g.update(1.55, hands, true), StarGame.EventType.CAUGHT));
    }

    @Test
    public void aStarThatReachesTheBottomIsMissed() {
        StarGame g = newGame(new StarGameConfig());
        List<StarGame.Event> ev = run(g, 0.05, 5.0, NO_HANDS, true);
        assertTrue(count(ev, StarGame.EventType.MISSED) >= 1);
        assertTrue(g.snapshot(5.0).missed >= 1);
        assertEquals(0, g.score());
    }

    @Test
    public void level_risesEvery15Seconds_andIsCappedAtThree() {
        StarGame g = newGame(new StarGameConfig());
        g.update(14.9, NO_HANDS, true);
        assertEquals(0, g.snapshot(14.9).level);
        g.update(15.0, NO_HANDS, true);
        assertEquals(1, g.snapshot(15.0).level);
        g.update(30.0, NO_HANDS, true);
        assertEquals(2, g.snapshot(30.0).level);
        g.update(45.0, NO_HANDS, true);
        assertEquals(3, g.snapshot(45.0).level);
        g.update(59.9, NO_HANDS, true);
        assertEquals(3, g.snapshot(59.9).level);
    }

    @Test
    public void speedGrows_radiusAndSpawnIntervalShrink_withTheLevel() {
        StarGameConfig cfg = new StarGameConfig();
        StarGame g = newGame(cfg);
        assertEquals(0.30, g.speedAt(0), 1e-9);
        assertEquals(0.36, g.speedAt(1), 1e-9);
        assertEquals(0.30 * 1.2 * 1.2 * 1.2, g.speedAt(3), 1e-9);
        assertEquals(0.075, g.radiusAt(0), 1e-9);
        assertEquals(0.075 * 0.95 * 0.95, g.radiusAt(2), 1e-9);
        assertEquals(0.05, g.radiusAt(30), 1e-9);                        // never below the minimum
        assertEquals(1.2, g.spawnIntervalAt(0), 1e-9);
        assertEquals(1.2 * 0.85, g.spawnIntervalAt(1), 1e-9);
        assertEquals(0.45, g.spawnIntervalAt(30), 1e-9);                 // never below the minimum
    }

    @Test
    public void neverMoreStarsThanTheLimit() {
        StarGameConfig cfg = new StarGameConfig();
        cfg.maxStars = 2;
        cfg.baseSpeed = 0.05;                                            // slow: stars pile up
        StarGame g = newGame(cfg);
        int most = 0;
        for (double t = 0.05; t < 20.0; t += 0.05) {
            g.update(t, NO_HANDS, true);
            most = Math.max(most, g.snapshot(t).starX.length);
        }
        assertEquals(2, most);
    }

    @Test
    public void roundEndsAtSixtySeconds_andNothingChangesAfterwards() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 59.9, NO_HANDS, true);
        assertFalse(g.isOver());
        g.update(60.0, NO_HANDS, true);
        assertTrue(g.isOver());
        assertTrue(g.snapshot(60.0).over);
        assertTrue(g.update(61.0, NO_HANDS, true).isEmpty());
    }

    @Test
    public void sameSeedGivesTheSameStars() {
        StarGame a = newGame(new StarGameConfig());
        StarGame b = newGame(new StarGameConfig());
        run(a, 0.05, 10.0, NO_HANDS, true);
        run(b, 0.05, 10.0, NO_HANDS, true);
        StarGame.Snapshot sa = a.snapshot(10.0), sb = b.snapshot(10.0);
        assertEquals(sa.starX.length, sb.starX.length);
        for (int i = 0; i < sa.starX.length; i++) assertEquals(sa.starX[i], sb.starX[i], 1e-12);
    }

    @Test
    public void starsSpawnInsideTheMiddleBandOfTheWidth() {
        StarGame g = new StarGame(new StarGameConfig(), 1.5);
        g.start(0.0);
        for (double t = 0.05; t < 30.0; t += 0.05) {
            for (StarGame.Event e : g.update(t, NO_HANDS, true)) {
                if (e.type == StarGame.EventType.SPAWNED) {
                    assertTrue(e.x >= 1.5 * 0.15 - 1e-9 && e.x <= 1.5 * 0.85 + 1e-9);
                }
            }
        }
    }

    // ---- the visible window (the screen shows only part of the camera picture) ----

    @Test
    public void windowStars_spawnInsideTheWindowInX_andAtTopOfTheWindow() {
        StarGameConfig cfg = new StarGameConfig();
        StarGame g = new StarGame(cfg, 1.0);
        g.setWindow(0.3, 0.7, 0.2, 0.8);
        g.start(0.0);
        double r = g.radiusAt(0);
        int seen = 0;
        for (int i = 0; i < 40; i++) {
            cfg.seed = 100 + i;                                        // another seed each round
            g.start(0.0);
            g.update(cfg.firstSpawnDelay + 1e-6, NO_HANDS, true);       // the first star spawns now, has not moved yet
            StarGame.Snapshot s = g.snapshot(0.6);
            assertEquals(1, s.starX.length);
            assertTrue("x " + s.starX[0], s.starX[0] >= 0.3 + 0.4 * cfg.bandMin - 1e-9 && s.starX[0] <= 0.3 + 0.4 * cfg.bandMax + 1e-9);
            assertEquals(0.2 - r, s.starY[0], 1e-9);
            seen++;
        }
        assertEquals(40, seen);
    }

    @Test
    public void windowStar_isMissedWhenItLeavesTheBottomOfTheWindow() {
        StarGameConfig cfg = new StarGameConfig();
        StarGame g = new StarGame(cfg, 1.0);
        g.setWindow(0.0, 1.0, 0.25, 0.75);
        g.start(0.0);
        double r = g.radiusAt(0);
        double t = 0.0;
        double missedAtY = Double.NaN;
        while (t < 5.0 && Double.isNaN(missedAtY)) {
            t += 0.05;
            for (StarGame.Event e : g.update(t, NO_HANDS, true)) if (e.type == StarGame.EventType.MISSED) missedAtY = e.y;
        }
        assertFalse("a star must be missed", Double.isNaN(missedAtY));
        assertTrue("missed at " + missedAtY, missedAtY - r > 0.75 && missedAtY - r < 0.75 + 0.05);
    }

    @Test
    public void windowStar_crossesAHalfHeightWindowInTheSameTimeAsTheFullPicture() {
        // fall speed is a fraction of the WINDOW height per second
        StarGameConfig cfg = new StarGameConfig();
        StarGame full = new StarGame(cfg, 1.0);
        StarGame half = new StarGame(cfg, 1.0);
        half.setWindow(0.0, 1.0, 0.25, 0.75);
        full.start(0.0);
        half.start(0.0);
        double r = full.radiusAt(0);
        double t0 = cfg.firstSpawnDelay;
        full.update(t0 + 1e-6, NO_HANDS, true);
        half.update(t0 + 1e-6, NO_HANDS, true);
        for (double t = t0 + 0.05; t <= t0 + 1.0 + 1e-9; t += 0.05) {
            full.update(t, NO_HANDS, true);
            half.update(t, NO_HANDS, true);
        }
        StarGame.Snapshot a = full.snapshot(t0 + 1.0), b = half.snapshot(t0 + 1.0);
        double fractionFull = (a.starY[0] + r - 0.0) / 1.0;
        double fractionHalf = (b.starY[0] + r - 0.25) / 0.5;
        assertEquals(fractionFull, fractionHalf, 0.01);
    }
}
