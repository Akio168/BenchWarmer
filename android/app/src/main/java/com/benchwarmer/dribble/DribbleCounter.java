package com.benchwarmer.dribble;

import com.benchwarmer.ml.Detection;

import java.util.ArrayList;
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
        public double resetAfterSec = 1.5;       // no ball for this long: forget the path
        public double liveStartSec = 0.8;        // "live" window after a single bounce
        public double liveMinSec = 0.5, liveMaxSec = 1.2, liveFactor = 2.2;   // live window = clamp(factor x typical interval)
        public double rateWindowSec = 3.0;
        public int fillMaxMissed = 3;            // gap filling: at most this many unseen bounces are added between two seen ones
        public double fillTolerance = 0.2;       // ... when their spacing is a whole multiple of the usual interval (+- this fraction)
    }

    private enum Mode { UNKNOWN, DOWN, UP }

    private final Config cfg;
    private Mode mode = Mode.UNKNOWN;
    private double lo = Double.NaN, hi = Double.NaN;                 // UNKNOWN: the range of y seen so far
    private double extY, extT, extPrevT = Double.NaN, afterExtT = Double.NaN;   // the current extreme point of the path
    private boolean hasLast;
    private double lastX, lastY, lastSize, lastT = Double.NEGATIVE_INFINITY, prevSampleT = Double.NaN;
    private int count;
    private final List<Double> bounceTimes = new ArrayList<>();
    private final List<Double> unitIntervals = new ArrayList<>();   // times between two bounces that were seen one after the other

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
        Detection b = choose(t, balls);
        if (b == null) return Double.NaN;

        double x = (b.left + b.right) / 2.0, y = (b.top + b.bottom) / 2.0, s = (b.width() + b.height()) / 2.0;
        double fall = cfg.fallMinBalls * s, rise = cfg.riseMinBalls * s;
        double result = Double.NaN;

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
                            addBounce(extT);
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
        hasLast = true;
        lastX = x;
        lastY = y;
        lastSize = s;
        lastT = t;
        prevSampleT = t;
        return result;
    }

    /**
     * Records a seen bounce. If the ball was hidden for a while (the zigzag filter cannot see a bounce when its low points were not detected),
     * the unseen bounces in between are added when the spacing is a whole multiple of the recent regular interval, e.g. 0.8 s when the
     * dribble has been going at 0.4 s per bounce means exactly one was missed. Irregular gaps (the dribble really stopped) add nothing.
     */
    private void addBounce(double bt) {
        if (!bounceTimes.isEmpty()) {
            double prev = bounceTimes.get(bounceTimes.size() - 1);
            double gap = bt - prev;
            double unit = typicalUnit();
            int k = Double.isNaN(unit) ? 1 : (int) Math.round(gap / unit);
            if (k >= 2 && k - 1 <= cfg.fillMaxMissed && Math.abs(gap - k * unit) <= cfg.fillTolerance * k * unit) {
                for (int i = 1; i < k; i++) {
                    bounceTimes.add(prev + gap * i / k);
                    count++;
                }
            } else {
                unitIntervals.add(gap);
                if (unitIntervals.size() > 5) unitIntervals.remove(0);
            }
        }
        bounceTimes.add(bt);
        count++;
    }

    /** Median of the recent intervals between consecutively seen bounces; NaN until there is one. */
    private double typicalUnit() {
        if (unitIntervals.size() < 1) return Double.NaN;
        List<Double> sorted = new ArrayList<>(unitIntervals);
        java.util.Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    private void setExtreme(double y, double t) {
        extY = y;
        extT = t;
        extPrevT = prevSampleT;
        afterExtT = Double.NaN;
    }

    /** The ball to follow: the one nearest to where it was a moment ago; right after a gap, the most confident one. */
    private Detection choose(double t, List<Detection> balls) {
        Detection best = null;
        if (hasLast) {
            double bestDist = (cfg.followGateBalls + cfg.followGateGrowPerSec * (t - lastT)) * lastSize;
            for (Detection d : balls) {
                double dist = Math.hypot((d.left + d.right) / 2.0 - lastX, (d.top + d.bottom) / 2.0 - lastY);
                if (dist <= bestDist) {
                    bestDist = dist;
                    best = d;
                }
            }
            if (best != null || t - lastT <= cfg.recentSec) return best;      // just seen: ignore far-away balls (a second ball, a false ball)
        }
        for (Detection d : balls) if (best == null || d.score > best.score) best = d;
        return best;
    }

    private void resetTracking() {
        mode = Mode.UNKNOWN;
        lo = Double.NaN;
        hi = Double.NaN;
        hasLast = false;
        prevSampleT = Double.NaN;
        extPrevT = Double.NaN;
        afterExtT = Double.NaN;
    }

    /** Forgets everything, including the count (start of a new round). */
    public void reset() {
        resetTracking();
        count = 0;
        bounceTimes.clear();
        unitIntervals.clear();
        lastT = Double.NEGATIVE_INFINITY;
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
            java.util.Collections.sort(intervals);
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
