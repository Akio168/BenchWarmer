package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DribbleRoundTest {

    @Test
    public void startsReady_thenCountdown_thenRunning_thenDone() {
        DribbleRound r = new DribbleRound();
        assertEquals(DribbleRound.State.READY, r.state());
        r.start(100.0, 30);
        assertEquals(DribbleRound.State.COUNTDOWN, r.update(100.5));
        assertEquals(DribbleRound.State.RUNNING, r.update(103.2));
        assertEquals(DribbleRound.State.RUNNING, r.update(132.9));
        assertEquals(DribbleRound.State.DONE, r.update(133.1));
    }

    @Test
    public void countsOnlyBouncesInsideTheRunningPart() {
        DribbleRound r = new DribbleRound();
        r.start(10.0, 30);
        r.update(11.0);
        r.onBounce(11.0);                       // during the countdown: not counted
        r.update(13.5);
        r.onBounce(13.2);                       // running: counted
        r.onBounce(20.0);
        r.update(43.5);
        r.onBounce(43.2);                       // after the end (13.0 + 30): not counted
        assertEquals(2, r.count());
    }

    @Test
    public void secondsLeft_showsTheCountdownThenTheRemainingTime() {
        DribbleRound r = new DribbleRound();
        r.start(0.0, 30);
        r.update(0.2);
        assertEquals(3.0, r.secondsLeft(0.2), 0.0);          // countdown shows 3, 2, 1 (rounded up)
        r.update(2.5);
        assertEquals(1.0, r.secondsLeft(2.5), 0.0);
        r.update(10.0);
        assertEquals(23.0, r.secondsLeft(10.0), 0.0);        // 3 + 30 - 10 = 23 s left in the round
    }

    @Test
    public void averagePerSecond_isCountOverTheRoundLength() {
        DribbleRound r = new DribbleRound();
        r.start(0.0, 30);
        r.update(3.5);
        for (int i = 0; i < 100; i++) r.onBounce(3.0 + i * 0.4);  // 100 bounces 0.4 s apart: only those before 33.0 (the round's end) count
        r.update(34.0);
        assertEquals(DribbleRound.State.DONE, r.state());
        assertEquals(75, r.count());                              // i = 0..74 gives times 3.0 .. 32.6
        assertEquals(2.5, r.averagePerSecond(), 1e-9);
    }

    @Test
    public void resetGoesBackToReady_andARoundCanBeStartedAgain() {
        DribbleRound r = new DribbleRound();
        r.start(0.0, 30);
        r.update(5.0);
        r.onBounce(4.0);
        r.reset();
        assertEquals(DribbleRound.State.READY, r.state());
        assertEquals(0, r.count());
        r.start(50.0, 60);
        assertEquals(DribbleRound.State.COUNTDOWN, r.update(50.1));
    }

    @Test
    public void freeRound_neverEndsByItself_andCountsEveryBounceUntilFinished() {
        DribbleRound r = new DribbleRound();
        r.startFree(10.0);
        assertEquals(DribbleRound.State.COUNTDOWN, r.update(11.0));
        assertEquals(DribbleRound.State.RUNNING, r.update(13.1));
        r.onBounce(13.5);
        r.onBounce(100.0);
        assertEquals(DribbleRound.State.RUNNING, r.update(500.0));      // still running after 8 minutes
        r.onBounce(500.0);
        assertEquals(3, r.count());
        assertTrue(r.isFree());
    }

    @Test
    public void freeRound_finishEndsItAndFreezesTheTimeAndAverage() {
        DribbleRound r = new DribbleRound();
        r.startFree(10.0);
        r.update(13.1);
        r.onBounce(14.0);
        r.onBounce(15.0);
        r.update(23.0);
        r.finish(23.0);
        assertEquals(DribbleRound.State.DONE, r.state());
        assertEquals(10.0, r.elapsed(99.0), 1e-9);                      // 23 - 13 (the run began at 13.0), frozen
        assertEquals(0.2, r.averagePerSecond(), 1e-9);                  // 2 bounces in 10 s
        r.onBounce(30.0);                                               // after the end: not counted
        assertEquals(2, r.count());
    }

    @Test
    public void freeRound_finishDuringTheCountdownDoesNothing() {
        DribbleRound r = new DribbleRound();
        r.startFree(10.0);
        r.update(11.0);
        r.finish(11.0);
        assertEquals(DribbleRound.State.COUNTDOWN, r.state());
    }

    @Test
    public void timedRound_isNotFree_andElapsedFollowsTheClock() {
        DribbleRound r = new DribbleRound();
        r.start(10.0, 30);
        r.update(20.0);
        assertFalse(r.isFree());
        assertEquals(7.0, r.elapsed(20.0), 1e-9);
        r.update(50.0);
        assertEquals(30.0, r.elapsed(99.0), 1e-9);
    }
}
