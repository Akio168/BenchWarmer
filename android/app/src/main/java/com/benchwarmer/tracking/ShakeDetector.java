package com.benchwarmer.tracking;

/**
 * Decides from gyroscope readings whether the phone is moving too much to count shots.
 *
 * The gyroscope reports how fast the phone is rotating (radians per second) around 3 axes.
 * We smooth the overall rotation speed and use two thresholds ("hysteresis"):
 *  - above {@code movingAbove}: MOVING (pause counting),
 *  - back to steady only after staying below {@code steadyBelow} for {@code steadyForSec}.
 * Two thresholds stop the state flickering on and off around a single value.
 *
 * Small hand tremor stays below movingAbove - that's what motion compensation (RimTracker
 * offset) handles. Plain Java (no Android) → tested in ShakeDetectorTest.
 */
public final class ShakeDetector {

    public static final class Config {
        /** Smoothed rotation speed (rad/s) above which the camera counts as moving. ~0.6 rad/s ≈ 35°/s. */
        public double movingAbove = 0.6;
        /** Must drop below this (rad/s) ... */
        public double steadyBelow = 0.25;
        /** ... for this long (s) to count as steady again. */
        public double steadyForSec = 0.5;
        /** Smoothing factor per reading (0..1, higher = reacts faster). */
        public double smoothing = 0.2;
    }

    private final Config cfg;
    private double speed;            // smoothed rotation speed, rad/s
    private boolean moving;
    private double belowSince = Double.NaN;

    public ShakeDetector() {
        this(new Config());
    }

    public ShakeDetector(Config cfg) {
        this.cfg = cfg;
    }

    /**
     * @param t          time in seconds
     * @param wx wy wz   gyroscope rotation rates (rad/s)
     * @return true while the camera is moving too much
     */
    public boolean update(double t, double wx, double wy, double wz) {
        double raw = Math.sqrt(wx * wx + wy * wy + wz * wz);
        speed += cfg.smoothing * (raw - speed);
        if (!moving) {
            if (speed > cfg.movingAbove) {
                moving = true;
                belowSince = Double.NaN;
            }
        } else if (speed < cfg.steadyBelow) {
            if (Double.isNaN(belowSince)) belowSince = t;
            if (t - belowSince >= cfg.steadyForSec) moving = false;
        } else {
            belowSince = Double.NaN;
        }
        return moving;
    }

    public boolean isMoving() {
        return moving;
    }

    public double smoothedSpeed() {
        return speed;
    }
}
