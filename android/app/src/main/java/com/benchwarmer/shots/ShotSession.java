package com.benchwarmer.shots;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.BallTracker;
import com.benchwarmer.tracking.RimTracker;
import com.benchwarmer.tracking.TrackPoint;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * One shooting session: everything between "Start/Reset" and the next reset.
 *
 * Feed it each frame's detections; it runs RimTracker → BallTracker → ShotDetector and keeps
 * the score. The app (VisionPipeline) and the real-video replay test (ReplayTest) both use this
 * class, so the logic that passes the replay is exactly the logic running on the phone.
 *
 * Not thread-safe: call it from one thread (the camera analysis thread). Plain Java → testable.
 */
public final class ShotSession {

    /** How many recent ball positions to keep for drawing the trail. */
    static final int TRAIL_LENGTH = 20;

    /** A read-only copy of the session's state for the screen. Safe to hand to the UI thread. */
    public static final class Snapshot {
        public final Detection rim;              // null until a rim has been seen
        public final boolean rimLocked;
        public final TrackPoint ball;            // null when no ball is tracked
        public final List<TrackPoint> trail;     // oldest first
        public final int makes, attempts;
        public final double percent;
        public final ShotEvent lastShot;         // null before the first shot
        public final double secondsSinceLastShot;
        public final ShotDetector.Phase phase;

        Snapshot(Detection rim, boolean rimLocked, TrackPoint ball, List<TrackPoint> trail, int makes,
                 int attempts, double percent, ShotEvent lastShot, double secondsSinceLastShot,
                 ShotDetector.Phase phase) {
            this.rim = rim;
            this.rimLocked = rimLocked;
            this.ball = ball;
            this.trail = trail;
            this.makes = makes;
            this.attempts = attempts;
            this.percent = percent;
            this.lastShot = lastShot;
            this.secondsSinceLastShot = secondsSinceLastShot;
            this.phase = phase;
        }
    }

    private final RimTracker rimTracker = new RimTracker();
    private final BallTracker ballTracker = new BallTracker();
    private final ShotDetector detector;
    private final ShotStats stats = new ShotStats();
    private final Deque<TrackPoint> trail = new ArrayDeque<>();
    private Detection rim;
    private TrackPoint ball;
    private ShotEvent lastShot;
    private double lastT;

    public ShotSession() {
        this(new ShotConfig());
    }

    public ShotSession(ShotConfig cfg) {
        this.detector = new ShotDetector(cfg);
    }

    /**
     * Processes one frame.
     *
     * @param t          frame time in seconds (must increase)
     * @param detections this frame's detector output, in frame pixels; boxes labelled "ball"
     *                   (or COCO "sports ball") and "rim" are used, others ignored
     * @return the shot decided in this frame, or null
     */
    public ShotEvent update(double t, List<Detection> detections) {
        List<Detection> balls = new ArrayList<>();
        List<Detection> rims = new ArrayList<>();
        for (Detection d : detections) {
            if ("ball".equals(d.label) || "sports ball".equals(d.label)) balls.add(d);
            else if ("rim".equals(d.label)) rims.add(d);
        }
        lastT = t;
        rim = rimTracker.update(rims);
        ball = ballTracker.update(t, balls);
        if (ball == null) {
            trail.clear();
        } else {
            trail.addLast(ball);
            if (trail.size() > TRAIL_LENGTH) trail.removeFirst();
        }
        ShotEvent e = detector.update(t, ball, rimTracker.isLocked() ? rim : null);
        if (e != null) {
            stats.add(e);
            lastShot = e;
        }
        return e;
    }

    public Snapshot snapshot() {
        return new Snapshot(rim, rimTracker.isLocked(), ball,
                Collections.unmodifiableList(new ArrayList<>(trail)),
                stats.makes(), stats.attempts(), stats.percent(), lastShot,
                lastShot == null ? Double.POSITIVE_INFINITY : lastT - lastShot.resultTime,
                detector.phase());
    }

    /** Starts a new session: score back to 0/0, rim and ball forgotten. */
    public void reset() {
        rimTracker.reset();
        ballTracker.reset();
        detector.reset();
        stats.reset();
        trail.clear();
        rim = null;
        ball = null;
        lastShot = null;
    }

    public int makes() { return stats.makes(); }
    public int attempts() { return stats.attempts(); }
    public int rimRelocks() { return rimTracker.relockCount(); }
}
