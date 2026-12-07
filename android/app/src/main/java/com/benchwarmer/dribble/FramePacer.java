package com.benchwarmer.dribble;

/**
 * Decides WHICH frames to keep as pictures when we want roughly one every {@code intervalSec} seconds (used by the dribble recorder: about 3
 * pictures per second while a round is on). Plain Java, no Android: tested in FramePacerTest.
 */
public final class FramePacer {

    private final double intervalSec;
    private double nextT = Double.NEGATIVE_INFINITY;

    public FramePacer(double intervalSec) {
        this.intervalSec = intervalSec;
    }

    /**
     * @param t      frame time in seconds
     * @param active true while pictures are wanted (round running); when false nothing is saved and the clock restarts
     * @return true if this frame should be saved
     */
    public boolean due(double t, boolean active) {
        if (!active) {
            nextT = Double.NEGATIVE_INFINITY;       // a new round starts with a picture straight away
            return false;
        }
        if (t < nextT) return false;
        nextT = t + intervalSec;
        return true;
    }
}
