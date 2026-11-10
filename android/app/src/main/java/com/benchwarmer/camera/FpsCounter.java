package com.benchwarmer.camera;

/**
 * Counts frames and calculates frames-per-second (FPS) about once per second.
 *
 * This is plain Java with no Android imports, so it can be tested with JUnit on the PC.
 * Time is passed in by the caller (instead of read inside) for the same reason: a test
 * can feed in fake timestamps.
 */
public class FpsCounter {

    private static final long ONE_SECOND_NANOS = 1_000_000_000L;

    private long windowStartNanos = -1; // -1 means "no frame seen yet"
    private int framesInWindow = 0;
    private double fps = 0;

    /**
     * Call once for every frame.
     *
     * @param nowNanos current time in nanoseconds (e.g. System.nanoTime())
     * @return true if a new FPS value was just calculated (about once per second)
     */
    public boolean onFrame(long nowNanos) {
        if (windowStartNanos < 0) {
            // The first frame only starts the clock. We count the frames that arrive *after* it.
            windowStartNanos = nowNanos;
            return false;
        }

        framesInWindow++;
        long elapsed = nowNanos - windowStartNanos;
        if (elapsed >= ONE_SECOND_NANOS) {
            fps = framesInWindow * (double) ONE_SECOND_NANOS / elapsed;
            framesInWindow = 0;
            windowStartNanos = nowNanos;
            return true;
        }
        return false;
    }

    /** The most recently calculated FPS (0 until the first full second has passed). */
    public double getFps() {
        return fps;
    }
}
