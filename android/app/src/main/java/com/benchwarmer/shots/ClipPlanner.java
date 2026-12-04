package com.benchwarmer.shots;

/**
 * Decides which camera frames are worth saving as clean pictures (no overlays) for later labelling
 * and training. The Android part (ClipSaver) just does what this class says, so the rules live in
 * plain Java and are unit-tested.
 *
 * Two kinds of saved frames:
 *  - CLIP frames: every {@code step}-th frame from {@code preRoll} frames BEFORE a shot attempt starts
 *    until the shot is over (the detector leaves IDLE and comes back). Shows the release, the flight
 *    and the ball going through (or not) the net.
 *  - BACKGROUND frames: about one frame every {@code backgroundSec} while nothing is happening
 *    (different poses, people walking, lighting: good variety for the detector).
 *
 * Why not just save everything? 15 frames/s × 20 min is 18,000 JPEGs (~800 MB) and the JPEG encoding
 * would heat the phone. Saving only around shots keeps a session around 100-150 MB.
 */
public final class ClipPlanner {

    /** What to do with the current frame. */
    public enum Action {
        /** Don't keep this frame. */
        SKIP,
        /** Keep it in the short memory ring (it becomes pre-roll if a shot starts soon). */
        BUFFER,
        /** Save it to disk as part of a shot clip. */
        CLIP,
        /** Save it to disk as a background (nothing happening) frame. */
        BACKGROUND
    }

    /** The answer for one frame. */
    public static final class Decision {
        public final Action action;
        /** True on the first frame of a shot: first write the buffered pre-roll frames to disk as clip frames. */
        public final boolean flushRing;

        Decision(Action action, boolean flushRing) {
            this.action = action;
            this.flushRing = flushRing;
        }
    }

    private final int step;
    private final double backgroundSec;
    private int frameNumber = 0;
    private boolean wasActive = false;
    private double lastBackgroundT = Double.NEGATIVE_INFINITY;

    /**
     * @param step          keep every step-th frame (2 = half of them, ~7.5 per second at 15 FPS)
     * @param backgroundSec minimum seconds between background frames
     */
    public ClipPlanner(int step, double backgroundSec) {
        this.step = Math.max(1, step);
        this.backgroundSec = backgroundSec;
    }

    /**
     * @param t          frame time in seconds
     * @param shotActive true from the moment the shot detector sees an attempt until it is back to idle
     */
    public Decision onFrame(double t, boolean shotActive) {
        boolean candidate = frameNumber++ % step == 0;
        boolean flush = shotActive && !wasActive;
        wasActive = shotActive;
        if (!candidate) {
            // The first frame of a shot may not be a "kept" frame, but the ring still has to be flushed.
            return new Decision(Action.SKIP, flush);
        }
        if (shotActive) {
            return new Decision(Action.CLIP, flush);
        }
        if (t - lastBackgroundT >= backgroundSec) {
            lastBackgroundT = t;
            return new Decision(Action.BACKGROUND, false);
        }
        return new Decision(Action.BUFFER, false);
    }
}
