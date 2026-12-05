package com.benchwarmer.dribble;

/**
 * One timed dribble round: READY (waiting for Start) -> COUNTDOWN (3 s: 3, 2, 1) -> RUNNING (30 or 60 s) -> DONE.
 * Only bounces whose time falls inside the RUNNING part count. Plain Java, tested in DribbleRoundTest.
 */
public final class DribbleRound {

    public enum State { READY, COUNTDOWN, RUNNING, DONE }

    public static final double COUNTDOWN_SEC = 3.0;

    private State state = State.READY;
    private double runStart, runEnd;
    private int seconds;
    private int count;

    /** Begins the countdown. Works from READY and from DONE (a new round). */
    public void start(double nowSec, int seconds) {
        this.seconds = seconds;
        this.runStart = nowSec + COUNTDOWN_SEC;
        this.runEnd = runStart + seconds;
        this.count = 0;
        this.state = State.COUNTDOWN;
    }

    /** Moves the state forward with the clock; call it for every frame. */
    public State update(double nowSec) {
        if (state == State.COUNTDOWN && nowSec >= runStart) state = State.RUNNING;
        if (state == State.RUNNING && nowSec >= runEnd) state = State.DONE;
        return state;
    }

    /** A bounce that happened at {@code bounceTimeSec} (the counter confirms bounces a little late, so the time can be slightly in the past). */
    public void onBounce(double bounceTimeSec) {
        if ((state == State.RUNNING || state == State.DONE) && bounceTimeSec >= runStart && bounceTimeSec < runEnd) count++;
    }

    public int count() {
        return count;
    }

    public State state() {
        return state;
    }

    /** COUNTDOWN: 3, 2, 1 (rounded up). RUNNING: whole seconds left in the round (runEnd already includes the countdown). */
    public double secondsLeft(double nowSec) {
        if (state == State.COUNTDOWN) return Math.ceil(runStart - nowSec);
        if (state == State.RUNNING) return Math.ceil(runEnd - nowSec) + 0.0;
        return 0;
    }

    /** Average dribbles per second over the whole round (meaningful when DONE). */
    public double averagePerSecond() {
        return seconds == 0 ? 0 : count / (double) seconds;
    }

    public void reset() {
        state = State.READY;
        count = 0;
    }
}
