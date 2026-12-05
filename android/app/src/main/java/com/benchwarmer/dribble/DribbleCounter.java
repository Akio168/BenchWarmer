package com.benchwarmer.dribble;

import com.benchwarmer.ml.Detection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Counts dribbles from the vertical path of the ball.
 *
 * In the picture, y grows DOWNWARDS. A dribble bounce is the lowest point of the ball's path (the largest y): the ball falls, touches the floor,
 * then rises. We follow the path with a "zigzag" filter: it only switches between FALLING and RISING when the ball has moved by a clear amount
 * (a fraction of its own width), so jitter in the detector's boxes does not create bounces.
 *
 * A bounce is confirmed a few frames AFTER it happened (when the ball has risen by {@link Config#riseMinBalls}); the returned time is the time
 * of the lowest sample. Frames where the ball was not detected are fine, but a bounce whose lowest point lies in a data gap longer than
 * {@link Config#maxGapAroundSec} is ignored (we cannot tell what happened).
 *
 * Which ball do we follow? (several balls may be in view; the rules, in order)
 *  1. Follow gate: take the detection nearest to where the ball was last, but only within followGateBalls ball widths (+ a little more per
 *     second unseen, capped at recentSec so the gate never grows large).
 *  2. Same-spot skip: a detection exactly where some detection was in the previous frame, but not where we follow, is a ball lying still: skip it.
 *  3. everMoved: a followed ball that moved in two consecutive frames is a real ball and is never abandoned (it may be held still in the hand).
 *     A single jump does not count (a lying ball re-picked after one missed frame jumps too), and a re-pick after a gap clears the flag.
 *  4. Re-target: a ball that never moved and has lain still for recentSec is abandoned for the most confident ball elsewhere.
 *  5. forgetPath(): whenever we switch to another ball (re-target or a far jump) the old up/down path is dropped, so the height difference
 *     between two balls is never counted as a bounce.
 *
 * Plain Java, no Android imports: tested in DribbleCounterTest with simulated dribbles. Not thread-safe (use it from the camera analysis thread).
 */
public final class DribbleCounter {

    public static final class Config {
        public double fallMinBalls = 0.6;        // the ball must fall this far (in ball widths) before a bounce counts
        public double riseMinBalls = 0.3;        // ... and rise this far after it (this confirms the bounce)
        public double minBounceGapSec = 0.18;    // at most about 5.5 bounces per second
        public double maxGapAroundSec = 0.5;     // data gap around the lowest point beyond which the bounce is ignored
        public double followGateBalls = 4.0;     // the ball we follow moves less than this many ball widths between two frames ...
        public double followGateGrowPerSec = 20; // ... plus this many more per second since we last saw it (a missed frame = a bigger jump)
        public double recentSec = 0.3;           // for this long after the last sighting we do not jump to a far-away ball
        public double sameSpotBalls = 0.5;       // a detection within this many ball widths of one in the previous frame is "the same ball, not moved"
        public double resetAfterSec = 1.5;       // no ball for this long: forget the path
        public double liveStartSec = 0.8;        // "live" window after a single bounce
        public double liveMinSec = 0.5, liveMaxSec = 1.2, liveFactor = 2.2;   // live window = clamp(factor x typical interval)
        public double rateWindowSec = 3.0;
    }

    private enum Mode { UNKNOWN, DOWN, UP }

    private final Config cfg;
    private Mode mode = Mode.UNKNOWN;
    private double lo = Double.NaN, hi = Double.NaN;                 // UNKNOWN: the range of y seen so far
    private double extY, extT, extPrevT = Double.NaN, afterExtT = Double.NaN;   // the current extreme point of the path
    private boolean hasLast;
    private boolean everMoved;                                     // has the ball we follow been seen moving since we picked it?
    private boolean choseLastFrame;                                // did the previous update() follow a ball?
    private int moveStreak;                                        // consecutive frames in which the followed ball moved (see update())
    private double lastX, lastY, lastSize, lastT = Double.NEGATIVE_INFINITY, prevSampleT = Double.NaN;
    private double stillX, stillY, stillSince;                    // where the followed ball last moved, and since when it has stayed there
    private double[] prevCentres = new double[0];                  // x, y pairs of every ball detection of the previous frame
    private int count;
    private final List<Double> bounceTimes = new ArrayList<>();

    public DribbleCounter() {
        this(new Config());
    }

    public DribbleCounter(Config cfg) {
        this.cfg = cfg;
    }

    /**
     * @param t     frame time in seconds
     * @param balls the ball detections of this frame (may be empty); other classes must be filtered out by the caller
     * @return the time of a bounce confirmed by this frame, or NaN
     */
    public double update(double t, List<Detection> balls) {
        if (hasLast && t - lastT > cfg.resetAfterSec) resetTracking();
        // Not seen for more than recentSec: whatever we see now may be a different ball, so "has moved" is no longer proven.
        if (hasLast && t - lastT > cfg.recentSec) {
            everMoved = false;
            moveStreak = 0;
        }
        Detection b = choose(t, balls);
        remember(balls);
        boolean choseBefore = choseLastFrame;
        choseLastFrame = b != null;
        if (b == null) return Double.NaN;

        double x = (b.left + b.right) / 2.0, y = (b.top + b.bottom) / 2.0, s = (b.width() + b.height()) / 2.0;
        double fall = cfg.fallMinBalls * s, rise = cfg.riseMinBalls * s;
        double result = Double.NaN;

        if (hasLast) {
            double dist = Math.hypot(x - lastX, y - lastY);
            double gate = (cfg.followGateBalls + cfg.followGateGrowPerSec * Math.min(t - lastT, cfg.recentSec)) * lastSize;
            if (dist > gate) {
                // We moved to a different ball (a far-away one): the old up/down path says nothing about this ball. Start the path again,
                // otherwise the height difference between the two balls would look like a rise or a fall and count a phantom bounce.
                forgetPath();
                everMoved = false;
                moveStreak = 0;
            } else if (dist > cfg.sameSpotBalls * s) {
                if (!choseBefore || t - lastT > cfg.recentSec) {
                    // A RE-PICK, not continuous following: we had no ball in the previous frame (or for a while), and now the ball we
                    // pick is somewhere else. It can be a lying ball that missed one frame, so it has not proven that it moves.
                    everMoved = false;
                    moveStreak = 1;
                } else if (++moveStreak >= 2) {
                    everMoved = true;       // two moves in a row between consecutive frames: a real, moving ball (one single jump is not)
                }
            } else {
                moveStreak = 0;
            }
        }

        switch (mode) {
            case UNKNOWN:
                if (Double.isNaN(lo)) {
                    lo = y;
                    hi = y;
                }
                lo = Math.min(lo, y);
                hi = Math.max(hi, y);
                if (y - lo >= fall) {                                  // it has gone down since its highest point: it is falling
                    mode = Mode.DOWN;
                    setExtreme(y, t);
                } else if (hi - y >= fall) {                           // it has gone up since its lowest point: it is rising
                    mode = Mode.UP;
                    setExtreme(y, t);
                }
                break;
            case DOWN:
                if (y >= extY) {                                       // still falling: a new lowest point
                    setExtreme(y, t);
                } else {
                    if (Double.isNaN(afterExtT)) afterExtT = t;
                    if (extY - y >= rise) {                            // risen enough: the lowest point was a bounce
                        double previous = bounceTimes.isEmpty() ? Double.NEGATIVE_INFINITY : bounceTimes.get(bounceTimes.size() - 1);
                        boolean gapsOk = (Double.isNaN(extPrevT) || extT - extPrevT <= cfg.maxGapAroundSec)
                                && afterExtT - extT <= cfg.maxGapAroundSec;
                        if (gapsOk && extT - previous >= cfg.minBounceGapSec) {
                            bounceTimes.add(extT);
                            count++;
                            result = extT;
                        }
                        mode = Mode.UP;
                        setExtreme(y, t);
                    }
                }
                break;
            case UP:
                if (y <= extY) {                                       // still rising: a new highest point
                    setExtreme(y, t);
                } else if (y - extY >= fall) {                         // fallen enough from the top: falling again
                    mode = Mode.DOWN;
                    setExtreme(y, t);
                }
                break;
        }
        // Restart the "lying still" clock when the ball moved, or when we lost sight of it for longer than recentSec (a dribbled ball that
        // is seen at the same height before and after a long gap has not been lying still in between; one missed frame does not restart it).
        if (!hasLast || t - lastT > cfg.recentSec || Math.hypot(x - stillX, y - stillY) > cfg.sameSpotBalls * s) {
            stillX = x;
            stillY = y;
            stillSince = t;
        }
        hasLast = true;
        lastX = x;
        lastY = y;
        lastSize = s;
        lastT = t;
        prevSampleT = t;
        return result;
    }

    private void setExtreme(double y, double t) {
        extY = y;
        extT = t;
        extPrevT = prevSampleT;
        afterExtT = Double.NaN;
    }

    /**
     * The ball to follow: the one nearest to where it was a moment ago. Far-away balls are ignored for recentSec after the last sighting;
     * only after a longer gap do we take the most confident ball anywhere.
     */
    private Detection choose(double t, List<Detection> balls) {
        Detection best = null;
        if (hasLast) {
            // The gate grows while the ball is unseen (a missed frame = a bigger jump) but stops growing at recentSec, so a second ball
            // lying still far away can never be followed instead of the real ball.
            double bestDist = (cfg.followGateBalls + cfg.followGateGrowPerSec * Math.min(t - lastT, cfg.recentSec)) * lastSize;
            for (Detection d : balls) {
                double dist = Math.hypot((d.left + d.right) / 2.0 - lastX, (d.top + d.bottom) / 2.0 - lastY);
                // A detection that sits exactly where some detection sat in the previous frame, but not where WE were following the ball, is
                // another ball lying still. Skip it: in a wide gate (real ball missing for a frame) we would otherwise jump to it and lose the real one.
                if (dist > cfg.sameSpotBalls * lastSize && wasThereLastFrame(d)) continue;
                if (dist <= bestDist) {
                    bestDist = dist;
                    best = d;
                }
            }
            // Stuck on a ball that has lain still for recentSec (we started on a second ball because the real one was not detected yet):
            // follow the most confident ball that is somewhere else instead.
            // A ball that has been seen MOVING since we picked it is never abandoned (a real ball held still in the hand is not a lying ball).
            if (best != null && !everMoved && lastT - stillSince >= cfg.recentSec) {
                Detection other = null;
                for (Detection d : balls) {
                    boolean elsewhere = Math.hypot((d.left + d.right) / 2.0 - stillX, (d.top + d.bottom) / 2.0 - stillY) > cfg.sameSpotBalls * lastSize;
                    if (elsewhere && (other == null || d.score > other.score)) other = d;
                }
                if (other != null) {
                    forgetPath();                                  // a different ball: its height says nothing about the old path
                    everMoved = false;
                    moveStreak = 0;
                    return other;
                }
            }
            if (best != null || t - lastT <= cfg.recentSec) return best;      // just seen: ignore far-away balls (a second ball, a false ball)
        }
        for (Detection d : balls) {
            // after a longer gap the real ball may reappear anywhere, but a ball that has been lying at this very spot all along is not it
            if (hasLast && Math.hypot((d.left + d.right) / 2.0 - lastX, (d.top + d.bottom) / 2.0 - lastY) > cfg.sameSpotBalls * lastSize
                    && wasThereLastFrame(d)) continue;
            if (best == null || d.score > best.score) best = d;
        }
        return best;
    }

    private void remember(List<Detection> balls) {
        prevCentres = new double[balls.size() * 2];
        for (int i = 0; i < balls.size(); i++) {
            Detection d = balls.get(i);
            prevCentres[2 * i] = (d.left + d.right) / 2.0;
            prevCentres[2 * i + 1] = (d.top + d.bottom) / 2.0;
        }
    }

    /** True if some detection of the previous frame lies (almost) exactly where d lies now. */
    private boolean wasThereLastFrame(Detection d) {
        double x = (d.left + d.right) / 2.0, y = (d.top + d.bottom) / 2.0, limit = cfg.sameSpotBalls * (d.width() + d.height()) / 2.0;
        for (int i = 0; i + 1 < prevCentres.length; i += 2) {
            if (Math.hypot(x - prevCentres[i], y - prevCentres[i + 1]) <= limit) return true;
        }
        return false;
    }

    /** Forgets the up/down path (not the count). */
    private void forgetPath() {
        mode = Mode.UNKNOWN;
        lo = Double.NaN;
        hi = Double.NaN;
        prevSampleT = Double.NaN;
        extPrevT = Double.NaN;
        afterExtT = Double.NaN;
    }

    private void resetTracking() {
        forgetPath();
        hasLast = false;
        everMoved = false;
        moveStreak = 0;
        choseLastFrame = false;
    }

    /** Forgets everything, including the count (start of a new round). */
    public void reset() {
        resetTracking();
        count = 0;
        bounceTimes.clear();
        lastT = Double.NEGATIVE_INFINITY;
        prevCentres = new double[0];
    }

    public int count() {
        return count;
    }

    public double lastBounceTime() {
        return bounceTimes.isEmpty() ? Double.NEGATIVE_INFINITY : bounceTimes.get(bounceTimes.size() - 1);
    }

    /** True while the dribble is alive: the last bounce is younger than about 2.2 typical bounce intervals (0.5-1.2 s). */
    public boolean isLive(double t) {
        int n = bounceTimes.size();
        if (n == 0) return false;
        double window = cfg.liveStartSec;
        if (n >= 2) {
            List<Double> intervals = new ArrayList<>();
            for (int i = Math.max(1, n - 3); i < n; i++) intervals.add(bounceTimes.get(i) - bounceTimes.get(i - 1));
            Collections.sort(intervals);
            double median = intervals.get(intervals.size() / 2);
            window = Math.max(cfg.liveMinSec, Math.min(cfg.liveMaxSec, cfg.liveFactor * median));
        }
        return t - bounceTimes.get(n - 1) <= window;
    }

    /** Dribbles per second over the last few seconds: (bounces - 1) / time between the first and the last of them. 0 if fewer than two. */
    public double ratePerSecond(double t) {
        int first = -1, last = -1;
        for (int i = 0; i < bounceTimes.size(); i++) {
            double bt = bounceTimes.get(i);
            if (bt > t - cfg.rateWindowSec && bt <= t) {
                if (first < 0) first = i;
                last = i;
            }
        }
        if (first < 0 || last == first) return 0;
        return (last - first) / (bounceTimes.get(last) - bounceTimes.get(first));
    }
}
