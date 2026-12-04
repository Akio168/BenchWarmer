package com.benchwarmer.tracking;

import com.benchwarmer.ml.PoseResult;

/**
 * Keeps the skeleton drawn on the shooter steady and always on screen.
 *
 * The pose model runs only every 2nd-3rd frame and its landmarks jitter a little. This class
 *  - smooths them with a "One Euro" filter: strong smoothing while a joint barely moves (no jitter), almost none
 *    while it moves fast (no lag). cutoff = minCutoff + beta x speed;
 *  - when the pose model gave nothing for a moment, keeps showing the last skeleton for holdSec, then fades it out
 *    over fadeSec (the visibility drops), instead of making it vanish and flicker;
 *  - starts again from scratch after a long gap, so it doesn't smooth between two different positions.
 *
 * Coordinates are the normalised 0..1 landmarks of PoseResult. Plain Java, no Android.
 */
public final class LandmarkSmoother {

    public static final class Config {
        public double minCutoff = 0.4;     // Hz: smoothing strength for still joints (lower = smoother); the pose model runs ~5x a second
        public double beta = 3.0;          // how fast the cutoff grows with the joint's speed (frame fractions per second)
        public double dCutoff = 1.0;       // Hz: smoothing of the speed estimate
        public double holdSec = 0.5;       // show the last skeleton unchanged this long when nothing new arrives
        public double fadeSec = 0.7;       // ... then fade it out over this long
        public double resetGapSec = 1.0;   // a gap this long restarts the filter
    }

    private static final int N = PoseResult.NUM_LANDMARKS;

    private final Config cfg;
    private final double[] fx = new double[2 * N], fdx = new double[2 * N];   // filtered value and speed per coordinate
    private final float[] vis = new float[N];
    private boolean hasState;
    private double lastRawT = Double.NEGATIVE_INFINITY;
    private double lastFilterT;

    public LandmarkSmoother() {
        this(new Config());
    }

    public LandmarkSmoother(Config cfg) {
        this.cfg = cfg;
    }

    /**
     * @param raw the pose model's newest result, or null if it gave nothing this frame
     * @return the skeleton to draw, or null when there has been nothing for too long
     */
    public PoseResult update(double t, PoseResult raw) {
        if (raw != null) {
            if (hasState && t - lastRawT > cfg.resetGapSec) hasState = false;
            if (!hasState) {
                for (int i = 0; i < N; i++) {
                    fx[2 * i] = raw.x[i];
                    fx[2 * i + 1] = raw.y[i];
                    fdx[2 * i] = fdx[2 * i + 1] = 0;
                    vis[i] = raw.visibility[i];
                }
                hasState = true;
            } else {
                double dt = Math.max(1e-3, t - lastFilterT);
                for (int i = 0; i < N; i++) {
                    filter(2 * i, raw.x[i], dt);
                    filter(2 * i + 1, raw.y[i], dt);
                    vis[i] += (float) (0.5 * (raw.visibility[i] - vis[i]));
                }
            }
            lastFilterT = t;
            lastRawT = t;
            return snapshot(1.0);
        }
        if (!hasState) return null;
        double age = t - lastRawT;
        if (age <= cfg.holdSec) return snapshot(1.0);
        if (age <= cfg.holdSec + cfg.fadeSec) return snapshot(1.0 - (age - cfg.holdSec) / cfg.fadeSec);
        hasState = false;
        return null;
    }

    private void filter(int k, double value, double dt) {
        double dx = (value - fx[k]) / dt;
        fdx[k] += alpha(cfg.dCutoff, dt) * (dx - fdx[k]);
        double cutoff = cfg.minCutoff + cfg.beta * Math.abs(fdx[k]);
        fx[k] += alpha(cutoff, dt) * (value - fx[k]);
    }

    private static double alpha(double cutoffHz, double dt) {
        double tau = 1.0 / (2 * Math.PI * cutoffHz);
        return 1.0 / (1.0 + tau / dt);
    }

    private PoseResult snapshot(double visibilityFactor) {
        PoseResult out = new PoseResult();
        for (int i = 0; i < N; i++) {
            out.x[i] = (float) fx[2 * i];
            out.y[i] = (float) fx[2 * i + 1];
            out.visibility[i] = (float) (vis[i] * visibilityFactor);
        }
        return out;
    }

    public void reset() {
        hasState = false;
        lastRawT = Double.NEGATIVE_INFINITY;
    }
}
