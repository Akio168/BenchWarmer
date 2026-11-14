package com.benchwarmer.tracking;

import com.benchwarmer.ml.Detection;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Keeps a steady rim box and measures how much the CAMERA has moved.
 *
 * 1. Locking: at the start we take the MEDIAN of the first rim detections (the median ignores the
 *    odd bad detection, unlike an average). Once enough frames agree, that box becomes the
 *    "reference rim" and the tracker is locked.
 * 2. Camera offset (motion compensation): after locking, every good rim detection tells us how far
 *    the rim now appears from its reference position - i.e. how far the camera has moved
 *    (a shaky hand, a slightly drifting tripod). That shift is the "offset". The shot logic
 *    subtracts it from the ball positions, so it always works in steady "reference" coordinates.
 *    The box drawn on screen is reference + offset, so it follows the rim.
 * 3. Re-locking: if the rim suddenly shows up far away and stays there (camera bumped, or a video
 *    cut to another take), the tracker re-locks there with offset 0.
 *
 * While the ball covers the rim (or the detector misses it) the last offset is kept.
 * Plain Java → tested in BallTrackerTest / ShotSessionTest.
 */
public final class RimTracker {

    public static final class Config {
        public int window = 15;            // frames used for the median before locking
        public int framesToLock = 10;      // agreeing frames needed before the rim counts as locked
        public double minScore = 0.5;
        /** A detection further than this × rim width from where the rim is expected is "elsewhere". */
        public double maxJumpFactor = 0.5;
        /** This many consistent detections elsewhere → re-lock there. */
        public int framesToRelock = 8;
        /**
         * If the rim hasn't been confirmed for this many frames (~1 s at 15 FPS), it's probably
         * gone (camera moved) - then fewer agreeing detections elsewhere are enough to re-lock.
         */
        public int staleFrames = 15;
        public int framesToRelockWhenStale = 3;
        /** How quickly the offset follows new rim detections (1 = jump straight to the newest). */
        public double offsetSmoothing = 0.6;
        /** A detection only updates the offset if its size is this close to the reference (fraction). */
        public double maxSizeChange = 0.3;
    }

    private final Config cfg;
    private final Deque<Detection> history = new ArrayDeque<>();
    private final Deque<Detection> elsewhere = new ArrayDeque<>();   // detections away from the expected rim
    private Detection reference;      // the locked rim (or the current median while not locked yet)
    private boolean locked = false;
    private double offX, offY;        // camera offset in pixels: rim now appears at reference + offset
    private int relocks = 0;
    private int framesSinceConfirmed = 0;

    public RimTracker() {
        this(new Config());
    }

    public RimTracker(Config cfg) {
        this.cfg = cfg;
    }

    /** @return the rim box where it currently appears (reference + offset), or null if none seen yet. */
    public Detection update(List<Detection> rims) {
        framesSinceConfirmed++;
        Detection best = null;
        for (Detection d : rims) {
            if (d.score >= cfg.minScore && (best == null || d.score > best.score)) best = d;
        }
        if (best == null) return currentRim();

        if (!locked) {                                   // still collecting: plain median
            history.addLast(best);
            if (history.size() > cfg.window) history.removeFirst();
            reference = median(history);
            if (history.size() >= cfg.framesToLock) locked = true;
            framesSinceConfirmed = 0;
            return currentRim();
        }

        // Locked: is this detection where we expect the rim (reference + offset)?
        double expCx = cx(reference) + offX, expCy = cy(reference) + offY;
        double jump = Math.hypot(cx(best) - expCx, cy(best) - expCy);
        if (jump <= cfg.maxJumpFactor * reference.width()) {
            elsewhere.clear();
            framesSinceConfirmed = 0;
            boolean sameSize = Math.abs(best.width() - reference.width()) <= cfg.maxSizeChange * reference.width()
                    && Math.abs(best.height() - reference.height()) <= cfg.maxSizeChange * reference.height();
            if (sameSize) {          // a half-covered rim box has a different size → ignored
                double a = cfg.offsetSmoothing;
                offX += a * ((cx(best) - cx(reference)) - offX);
                offY += a * ((cy(best) - cy(reference)) - offY);
            }
            return currentRim();
        }

        // Far from the expected rim: a glitch, or has the camera really moved? Collect these; if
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
            reference = median(history);
            offX = offY = 0;
            relocks++;
            framesSinceConfirmed = 0;
        }
        return currentRim();
    }

    /** The rim where it appears right now (reference + camera offset), or null. */
    public Detection currentRim() {
        if (reference == null) return null;
        return new Detection(1, "rim", 1f, (float) (reference.left + offX), (float) (reference.top + offY),
                (float) (reference.right + offX), (float) (reference.bottom + offY));
    }

    /** The locked rim in steady reference coordinates (camera movement removed), or null. */
    public Detection referenceRim() {
        return reference;
    }

    /** Camera offset in pixels: how far the picture has shifted since the rim was locked. */
    public double offsetX() { return offX; }
    public double offsetY() { return offY; }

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
        reference = null;
        locked = false;
        offX = offY = 0;
        framesSinceConfirmed = 0;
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
