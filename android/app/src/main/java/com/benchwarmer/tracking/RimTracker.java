package com.benchwarmer.tracking;

import com.benchwarmer.ml.Detection;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Keeps a steady rim box. The camera is on a tripod, so the rim doesn't move: we take the
 * MEDIAN of the last few rim detections (the median ignores the odd bad detection, unlike an
 * average), and once enough frames agree the rim is "locked".
 *
 * While the ball covers the rim (or the detector misses it) the last good box is kept.
 * If the camera gets bumped (or a video cuts to another take), the rim shows up somewhere else:
 * once enough detections in a row agree on a NEW place, the tracker re-locks there.
 * Plain Java → tested in RimTrackerTest.
 */
public final class RimTracker {

    public static final class Config {
        public int window = 15;            // frames used for the median
        public int framesToLock = 10;      // agreeing frames needed before the rim counts as locked
        public double minScore = 0.5;
        /** A detection whose centre is further than this × rim width from the median is ignored once locked. */
        public double maxJumpFactor = 0.5;
        /** This many consistent detections in a new place (while locked) → re-lock there. */
        public int framesToRelock = 8;
        /**
         * If the locked rim hasn't been seen for this many frames (~1 s at 15 FPS), it's probably
         * gone (camera moved) - then fewer agreeing detections elsewhere are enough to re-lock.
         */
        public int staleFrames = 15;
        public int framesToRelockWhenStale = 3;
    }

    private final Config cfg;
    private final Deque<Detection> history = new ArrayDeque<>();
    private final Deque<Detection> elsewhere = new ArrayDeque<>();   // detections away from the locked rim
    private Detection rim;            // current smoothed box
    private boolean locked = false;
    private int relocks = 0;
    private int framesSinceConfirmed = 0;   // frames since a detection agreed with the locked rim

    public RimTracker() {
        this(new Config());
    }

    public RimTracker(Config cfg) {
        this.cfg = cfg;
    }

    /** @return the smoothed rim box, or null if no rim has been seen yet. */
    public Detection update(List<Detection> rims) {
        framesSinceConfirmed++;
        Detection best = null;
        for (Detection d : rims) {
            if (d.score >= cfg.minScore && (best == null || d.score > best.score)) best = d;
        }
        if (best != null && locked && rim != null) {
            double jump = Math.hypot(cx(best) - cx(rim), cy(best) - cy(rim));
            if (jump > cfg.maxJumpFactor * rim.width()) {
                // Far from the locked rim: a glitch, or has the camera moved? Collect these; if
                // enough of them agree with each other, the rim really is somewhere else now.
                elsewhere.addLast(best);
                if (elsewhere.size() > cfg.window) elsewhere.removeFirst();
                Detection m = median(elsewhere);
                int needed = framesSinceConfirmed > cfg.staleFrames ? cfg.framesToRelockWhenStale : cfg.framesToRelock;
                boolean consistent = elsewhere.size() >= needed;
                for (Detection d : elsewhere) {
                    if (Math.hypot(cx(d) - cx(m), cy(d) - cy(m)) > cfg.maxJumpFactor * m.width()) consistent = false;
                }
                if (consistent) {
                    history.clear();
                    history.addAll(elsewhere);
                    elsewhere.clear();
                    rim = median(history);
                    relocks++;
                    framesSinceConfirmed = 0;
                }
                return rim;
            }
            elsewhere.clear();
        }
        if (best != null) framesSinceConfirmed = 0;
        if (best != null) {
            history.addLast(best);
            if (history.size() > cfg.window) history.removeFirst();
            rim = median(history);
            if (history.size() >= cfg.framesToLock) locked = true;
        }
        return rim;
    }

    public boolean isLocked() {
        return locked;
    }

    /** How many times the rim moved and was re-locked (handy for logs/tests). */
    public int relockCount() {
        return relocks;
    }

    public void reset() {
        history.clear();
        elsewhere.clear();
        rim = null;
        locked = false;
    }

    private static Detection median(Deque<Detection> boxes) {
        int n = boxes.size();
        double[] l = new double[n], t = new double[n], r = new double[n], b = new double[n];
        int i = 0;
        for (Detection d : boxes) {
            l[i] = d.left; t[i] = d.top; r[i] = d.right; b[i] = d.bottom; i++;
        }
        return new Detection(1, "rim", 1f, (float) med(l), (float) med(t), (float) med(r), (float) med(b));
    }

    private static double med(double[] v) {
        double[] s = v.clone();
        Arrays.sort(s);
        int n = s.length;
        return n % 2 == 1 ? s[n / 2] : (s[n / 2 - 1] + s[n / 2]) / 2.0;
    }

    private static double cx(Detection d) { return (d.left + d.right) / 2.0; }
    private static double cy(Detection d) { return (d.top + d.bottom) / 2.0; }
}
