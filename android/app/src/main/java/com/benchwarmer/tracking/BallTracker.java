package com.benchwarmer.tracking;

import com.benchwarmer.ml.Detection;

import java.util.List;

/**
 * Follows ONE basketball from frame to frame.
 *
 * Each frame you pass in the ball detections (could be 0, 1 or several). The tracker:
 *  - predicts where its ball should be (Kalman filter per axis, see {@link KalmanAxis}),
 *  - accepts the detection closest to that prediction, but only inside a "gate" (a circle
 *    that grows when the tracker is unsure) - so a random round thing across the frame is ignored,
 *  - if nothing is inside the gate, keeps going on the prediction alone ("coasting") for up to
 *    {@code maxCoastSec}, which bridges the frames where the model misses the ball,
 *  - if the ball reappears near where it was last SEEN but far from the prediction, it bounced
 *    (backboard, rim) and changed direction: the track restarts there instead of being lost,
 *  - after maxCoastSec without any of that, gives up and waits for a confident detection.
 *
 * Plain Java (no Android imports) → tested in BallTrackerTest.
 */
public final class BallTracker {

    /** Tunable settings. Public fields with defaults keep tuning simple. */
    public static final class Config {
        /** A new track only starts from a detection at least this confident. */
        public double startScore = 0.45;
        /** Keep predicting without detections for at most this long. */
        public double maxCoastSec = 0.5;
        /** Gate radius = gateSigma × (prediction uncertainty) + ball size, at least minGatePx. */
        public double gateSigma = 3.0;
        public double minGatePx = 25;
        /**
         * The gate never grows beyond this many ball diameters. While coasting, the uncertainty
         * keeps growing; without a cap the tracker could jump to a false "ball" far away.
         */
        public double maxGateBallSizes = 6;
        /** Kalman noise settings (pixels, seconds). */
        public double jerkNoise = 2e7;
        public double measurementNoisePx = 4;
        public double initVelocityStd = 1000;
        public double initAccelerationStd = 3000;
    }

    private final Config cfg;
    private KalmanAxis kx, ky;
    private double lastT = Double.NaN;
    private double lastMeasuredT = Double.NaN;
    private double size;
    private double lastMx, lastMy;        // where the ball was last actually seen

    public BallTracker() {
        this(new Config());
    }

    public BallTracker(Config cfg) {
        this.cfg = cfg;
    }

    /**
     * @param t     frame time in seconds (must increase)
     * @param balls this frame's ball detections, in frame pixels
     * @return the tracked ball, or null if there is no track
     */
    public TrackPoint update(double t, List<Detection> balls) {
        if (kx != null) {
            double dt = Math.max(1e-3, t - lastT);
            kx.predict(dt);
            ky.predict(dt);

            Detection match = closestInGate(balls);
            if (match != null) {
                kx.update(centerX(match));
                ky.update(centerY(match));
                size = 0.7 * size + 0.3 * diameter(match);
                lastMeasuredT = t;
                lastMx = centerX(match);
                lastMy = centerY(match);
            } else {
                Detection bounced = nearLastSeen(balls);
                if (bounced != null) {
                    // Far from the prediction but close to where we last saw it: the ball bounced
                    // (e.g. off the backboard) and changed direction. Restart the track here.
                    startTrack(bounced, t);
                    lastT = t;
                    return point(t, true);
                }
                if (t - lastMeasuredT > cfg.maxCoastSec) {
                    kx = ky = null;                 // lost it
                }
            }
            lastT = t;
            if (kx != null) {
                return point(t, match != null);
            }
        }
        // No track: start one from the most confident detection.
        Detection best = null;
        for (Detection d : balls) {
            if (d.score >= cfg.startScore && (best == null || d.score > best.score)) best = d;
        }
        if (best == null) {
            lastT = t;
            return null;
        }
        startTrack(best, t);
        size = diameter(best);
        lastT = t;
        return point(t, true);
    }

    private void startTrack(Detection d, double t) {
        double r2 = cfg.measurementNoisePx * cfg.measurementNoisePx;
        double vv = cfg.initVelocityStd * cfg.initVelocityStd;
        double aa = cfg.initAccelerationStd * cfg.initAccelerationStd;
        kx = new KalmanAxis(centerX(d), cfg.jerkNoise, r2, vv, aa);
        ky = new KalmanAxis(centerY(d), cfg.jerkNoise, r2, vv, aa);
        lastMeasuredT = t;
        lastMx = centerX(d);
        lastMy = centerY(d);
    }

    /** A detection within maxGateBallSizes ball widths of where the ball was last SEEN, or null. */
    private Detection nearLastSeen(List<Detection> balls) {
        double radius = Math.max(cfg.minGatePx, cfg.maxGateBallSizes * size);
        Detection best = null;
        double bestDist = radius;
        for (Detection d : balls) {
            double dist = Math.hypot(centerX(d) - lastMx, centerY(d) - lastMy);
            if (dist <= bestDist) {
                bestDist = dist;
                best = d;
            }
        }
        return best;
    }

    /** Forgets the current track (e.g. when a session restarts). */
    public void reset() {
        kx = ky = null;
    }

    private Detection closestInGate(List<Detection> balls) {
        double uncertainty = Math.sqrt(kx.positionVariance() + ky.positionVariance()
                + 2 * kx.measurementNoise());
        double gate = Math.min(cfg.gateSigma * uncertainty + size, cfg.maxGateBallSizes * size);
        gate = Math.max(cfg.minGatePx, gate);
        Detection best = null;
        double bestDist = gate;
        for (Detection d : balls) {
            double dist = Math.hypot(centerX(d) - kx.position(), centerY(d) - ky.position());
            if (dist <= bestDist) {
                bestDist = dist;
                best = d;
            }
        }
        return best;
    }

    private TrackPoint point(double t, boolean measured) {
        return new TrackPoint(t, kx.position(), ky.position(), kx.velocity(), ky.velocity(), size, measured);
    }

    private static double centerX(Detection d) { return (d.left + d.right) / 2.0; }
    private static double centerY(Detection d) { return (d.top + d.bottom) / 2.0; }
    private static double diameter(Detection d) { return (d.width() + d.height()) / 2.0; }
}
