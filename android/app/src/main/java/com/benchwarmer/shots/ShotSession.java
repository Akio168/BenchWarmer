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
 * the score.
 *
 * Motion compensation: the RimTracker measures how far the camera has moved (the "offset"). Ball
 * detections are shifted back by that offset BEFORE tracking, so the ball's path is measured
 * relative to the rim and a shaky camera doesn't bend it. For drawing, positions are shifted
 * forward again so they line up with the live picture.
 *
 * Big camera movement (reported by the phone's gyroscope, see ShakeDetector) pauses counting:
 * the shot in progress is dropped rather than guessed. The app (VisionPipeline) and the real-video replay test (ReplayTest) both use this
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
        public final boolean paused;             // true while the camera is moving too much
        public final boolean[] recent;           // the last up to 10 results, oldest first (true = make)
        public final int streak, bestStreak;     // makes in a row now / the best run of the session
        public final double sessionSeconds;      // time since the first frame of this session

        Snapshot(Detection rim, boolean rimLocked, TrackPoint ball, List<TrackPoint> trail, int makes,
                 int attempts, double percent, ShotEvent lastShot, double secondsSinceLastShot,
                 ShotDetector.Phase phase, boolean paused, boolean[] recent, int streak, int bestStreak,
                 double sessionSeconds) {
            this.recent = recent;
            this.streak = streak;
            this.bestStreak = bestStreak;
            this.sessionSeconds = sessionSeconds;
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
            this.paused = paused;
        }
    }

    private final RimTracker rimTracker = new RimTracker();
    private final ShotConfig shotCfg;
    private final BallTracker.Config baseBallConfig;                // settings for 640-px-wide frames
    // Recent ball positions (steady coordinates): the make/miss model looks at the ones of each attempt.
    private final Deque<TrackPoint> history = new ArrayDeque<>();
    private static final double HISTORY_SECONDS = 8.0;
    private MakeMissModel model = MakeMissModel.loadDefault();      // null = no trained model yet
    private MakeMissModel realModel = MakeMissModel.loadReal();     // SHADOW model trained on real shots (never changes a verdict); null = none
    private int cameraIndex = -1;                                   // CameraPosition.ordinal(), -1 = unknown
    private double[] lastFeatures;                                  // features of the most recent shot
    private List<TrackPoint> lastWindow = new ArrayList<>();        // the track points of the most recent attempt (for the throw check and diagnostics)
    private ShotEvent dropped;                                    // the attempt dropped as "not a throw" in the latest update (taken by takeDropped())
    private Detection lastRim;                                      // the rim box those points were measured against
    private BallTracker ballTracker;                                // swapped by setFrameWidth()
    private final ShotDetector detector;
    private final ShotStats stats = new ShotStats();
    private final Deque<TrackPoint> trail = new ArrayDeque<>();   // in steady (reference) coordinates
    private TrackPoint ball;                                       // in steady (reference) coordinates
    private boolean paused;
    private boolean counting = true;                               // false before Start and after End: track, but count nothing
    private ShotEvent lastShot;
    private double lastT;
    private double firstT = Double.NaN;               // time of the first frame of this session

    public ShotSession() {
        this(new ShotConfig());
    }

    public ShotSession(ShotConfig cfg) {
        this(cfg, new BallTracker.Config());
    }

    /** @param ballCfg ball tracker settings, written for 640-px-wide frames (scaled by setFrameWidth) */
    public ShotSession(ShotConfig cfg, BallTracker.Config ballCfg) {
        this.detector = new ShotDetector(cfg);
        this.shotCfg = cfg;
        this.baseBallConfig = ballCfg;
        this.ballTracker = new BallTracker(ballCfg);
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
        return update(t, detections, false);
    }

    /**
     * @param cameraMoving true while the phone is moving too much to count reliably (gyroscope);
     *                     the rim and ball are still tracked, but no shot is counted and the shot
     *                     in progress is dropped.
     */
    public ShotEvent update(double t, List<Detection> detections, boolean cameraMoving) {
        List<Detection> balls = new ArrayList<>();
        List<Detection> rims = new ArrayList<>();
        for (Detection d : detections) {
            if ("ball".equals(d.label) || "sports ball".equals(d.label)) balls.add(d);
            else if ("rim".equals(d.label)) rims.add(d);
        }
        lastT = t;
        if (Double.isNaN(firstT)) firstT = t;
        paused = cameraMoving;

        // Camera offset: updated from every rim detection of the right size. (A rim box half-covered
        // by the ball changes size, and RimTracker ignores those for the offset. Freezing the offset
        // while the ball is near the rim was tried and made shaky-camera shots WORSE: the camera
        // keeps moving during exactly those frames - see ShotSessionTest.)
        rimTracker.update(rims);

        // Shift ball detections into steady reference coordinates (undo the camera movement).
        double ox = rimTracker.offsetX(), oy = rimTracker.offsetY();
        List<Detection> steadyBalls = new ArrayList<>(balls.size());
        for (Detection d : balls) {
            steadyBalls.add(new Detection(d.classId, d.label, d.score, (float) (d.left - ox),
                    (float) (d.top - oy), (float) (d.right - ox), (float) (d.bottom - oy)));
        }
        ball = ballTracker.update(t, steadyBalls);
        if (ball != null) {
            history.addLast(ball);
            while (!history.isEmpty() && history.getFirst().t < t - HISTORY_SECONDS) history.removeFirst();
        }
        if (ball == null) {
            trail.clear();
        } else {
            trail.addLast(ball);
            if (trail.size() > TRAIL_LENGTH) trail.removeFirst();
        }
        if (cameraMoving || !counting) {
            detector.reset();          // drop the shot in progress: can't judge it reliably, or nobody asked for it to be counted
            return null;
        }
        ShotEvent e = detector.update(t, ball, rimTracker.isLocked() ? rimTracker.referenceRim() : null);
        if (e != null) {
            e = withModelOpinion(e);                              // the model sees the rules' ORIGINAL verdict
            if (ballTooBig(e) || notAThrow(e)) {
                dropped = e;                                      // not counted, not shown; the pipeline logs it ("#dropped")
                return null;
            }
            e = centreRule(e, cameraIndex == CameraPosition.CENTER.ordinal(), shotCfg.lostBallNearRimIsMakeAtCentre);
            e = modelRule(e, decidingProbability(e, shotCfg.realModelDecides), cameraIndex, shotCfg.modelDecidesOffCentre,
                    ShotFeatures.value(lastFeatures, "min_radial"), shotCfg.modelMakeMaxRadial);
            e = rattleRule(e, cameraIndex, shotCfg.rimRattleBounces, ShotFeatures.value(lastFeatures, "n_bounces"));
            stats.add(e);
            lastShot = e;
        }
        return e;
    }

    /** Is the ball of this attempt far too big to be at the basket? See {@link ShotConfig#maxBallToRimWidth}. */
    private boolean ballTooBig(ShotEvent e) {
        if (shotCfg.maxBallToRimWidth <= 0 || lastRim == null) return false;
        double ringY = lastRim.top + shotCfg.rimLineFraction * lastRim.height();
        List<Double> sizes = new ArrayList<>();
        for (TrackPoint p : lastWindow) {
            if (p.measured && p.y < ringY && Math.abs(p.t - e.attemptTime) <= 0.6) sizes.add(p.size);
        }
        if (sizes.isEmpty()) return false;                        // nothing to judge by: keep the attempt
        Collections.sort(sizes);
        return sizes.get(sizes.size() / 2) > shotCfg.maxBallToRimWidth * lastRim.width();
    }

    /**
     * Sideline / behind camera only: is this finished attempt not a throw at all (the ball never moved, or a MISS with hardly any ball seen)?
     * See {@link ThrowCheck} and the evidence in {@link ShotConfig#throwCheck}. Not for the centre or an unknown camera.
     */
    private boolean notAThrow(ShotEvent e) {
        if (!shotCfg.throwCheck || cameraIndex < 0 || cameraIndex == CameraPosition.CENTER.ordinal() || lastRim == null) return false;
        ThrowCheck.Fit fit = ThrowCheck.fit(lastWindow, lastRim, shotCfg.rimLineFraction);
        return ThrowCheck.judge(fit, e.made, shotCfg.throwMinPoints, shotCfg.throwMinSpan, shotCfg.throwStaticV, shotCfg.throwStaticU,
                shotCfg.throwMinPointsForMiss) == ThrowCheck.Verdict.NOT_A_THROW;
    }

    /** The attempt dropped as "not a throw" by the latest update(), or null; reading it clears it. */
    public ShotEvent takeDropped() {
        ShotEvent d = dropped;
        dropped = null;
        return d;
    }

    /**
     * Sideline / behind camera: if the trained model disagrees with the rules, the model's verdict is used (see
     * {@link ShotConfig#modelDecidesOffCentre}). Not for the centre camera or an unknown camera, and not without a model opinion.
     * Guard (see {@link ShotConfig#modelMakeMaxRadial}): MISS -> MAKE only if the ball was seen near the ring (minRadial <= maxRadialForMake;
     * a NaN radius, i.e. no features, does not pass); 0 switches the guard off.
     */
    static ShotEvent modelRule(ShotEvent e, double probability, int cameraIndex, boolean enabled, double minRadial, double maxRadialForMake) {
        if (!enabled || cameraIndex < 0 || cameraIndex == CameraPosition.CENTER.ordinal() || Double.isNaN(probability)) return e;
        boolean modelSaysMake = probability >= 0.5;
        if (modelSaysMake == e.made) return e;
        if (modelSaysMake && maxRadialForMake > 0 && !(minRadial <= maxRadialForMake)) return e;      // no sign that the ball reached the ring
        return e.withVerdict(modelSaysMake, "model overruled the rules (" + e.reason + ")");
    }

    /** The opinion that counts: the real-shot model's if wanted and there is one, else the simulation model's (NaN = no model). */
    static double decidingProbability(ShotEvent e, boolean useReal) {
        return useReal && !Double.isNaN(e.modelRealProbability) ? e.modelRealProbability : e.modelMakeProbability;
    }

    /**
     * Sideline / behind camera: a MAKE whose ball path reversed direction at least minBounces times near the rim rattled out
     * ({@link ShotConfig#rimRattleBounces}) and is counted as a MISS. Applied last, after the model: the model cannot see these.
     */
    static ShotEvent rattleRule(ShotEvent e, int cameraIndex, int minBounces, double bounces) {
        if (minBounces <= 0 || !e.made || cameraIndex < 0 || cameraIndex == CameraPosition.CENTER.ordinal() || !(bounces >= minBounces)) return e;
        return e.withVerdict(false, "rattled on the rim, bounced out (" + e.reason + ")");
    }

    /** The locked rim in LIVE picture coordinates, or null while no rim is locked (used to place a closer look at the ball). */
    public Detection liveRim() {
        return rimTracker.isLocked() ? rimTracker.currentRim() : null;
    }

    /** What the shot detector is doing now (IDLE = no shot in progress). */
    public ShotDetector.Phase phase() {
        return detector.phase();
    }

    /** State for the screen, in LIVE picture coordinates (camera offset added back). */
    public Snapshot snapshot() {
        double ox = rimTracker.offsetX(), oy = rimTracker.offsetY();
        List<TrackPoint> screenTrail = new ArrayList<>(trail.size());
        for (TrackPoint p : trail) screenTrail.add(shift(p, ox, oy));
        return new Snapshot(rimTracker.currentRim(), rimTracker.isLocked(), ball == null ? null : shift(ball, ox, oy),
                Collections.unmodifiableList(screenTrail),
                stats.makes(), stats.attempts(), stats.percent(), lastShot,
                lastShot == null ? Double.POSITIVE_INFINITY : lastT - lastShot.resultTime,
                detector.phase(), paused, stats.recent(10), stats.currentStreak(), stats.bestStreak(),
                Double.isNaN(firstT) ? 0 : lastT - firstT);
    }

    /** A made-up snapshot for looking at the screen design without shooting (see MainActivity "ui_demo"). */
    public static Snapshot demo() {
        boolean[] recent = {true, true, false, true, true, true, false, true, true, true};
        return new Snapshot(null, false, null, Collections.<TrackPoint>emptyList(), 41, 58, 70.7, null,
                Double.POSITIVE_INFINITY, ShotDetector.Phase.IDLE, false, recent, 3, 9, 1125);
    }

    private static TrackPoint shift(TrackPoint p, double dx, double dy) {
        return new TrackPoint(p.t, p.x + dx, p.y + dy, p.vx, p.vy, p.size, p.measured, p.hits);
    }

    /**
     * Tells the session how wide the camera frames are, so the ball tracker's pixel settings (written
     * for 640-pixel-wide frames) are scaled to match. Call it before the first frame, or when the
     * resolution changes (then also {@link #reset()}). Not needed for 640-wide frames.
     */
    public void setFrameWidth(int widthPx) {
        ballTracker = new BallTracker(baseBallConfig.scaledForFrameWidth(widthPx));
    }

    /**
     * The user says the app got the most recent shot wrong: flips MAKE ↔ MISS and fixes the score.
     * Only the latest shot can be corrected. Calling it again flips it back.
     *
     * @return the corrected shot, or null if there is no shot to correct
     */
    public ShotEvent flipLastShot() {
        if (lastShot == null) return null;
        ShotEvent old = lastShot;
        stats.undo(old);
        lastShot = old.withVerdict(!old.made, "corrected by user");
        stats.add(lastShot);
        return lastShot;
    }

    /**
     * The user says the most recent "shot" wasn't a shot at all (e.g. a pass or a ball toss over the
     * rim): takes it out of the score.
     *
     * @return the shot that was removed, or null if there is none
     */
    public ShotEvent discardLastShot() {
        if (lastShot == null) return null;
        ShotEvent old = lastShot;
        stats.undo(old);
        lastShot = null;
        return old;
    }

    /** At half court a shot the rules could not follow to its end is counted as a make (see ShotConfig). */
    static ShotEvent centreRule(ShotEvent e, boolean centre, boolean enabled) {
        if (!enabled || !centre || e.made) return e;
        if (!"timeout".equals(e.reason) && !"decided after waiting at the rim".equals(e.reason)) return e;
        return e.withVerdict(true, "ball lost near the rim (centre view: counted as make)");
    }

    /**
     * Computes the make/miss features of a finished attempt and, if a model is loaded, attaches its
     * probability to the event. The model does not change the verdict (it runs in the background).
     */
    private ShotEvent withModelOpinion(ShotEvent e) {
        lastFeatures = null;
        lastWindow = new ArrayList<>();
        lastRim = null;
        Detection rim = rimTracker.isLocked() ? rimTracker.referenceRim() : null;
        if (rim == null) return e;
        List<TrackPoint> window = new ArrayList<>();
        for (TrackPoint p : history) {
            if (p.t >= e.attemptTime - 0.4 && p.t <= e.resultTime + 1e-6) window.add(p);
        }
        lastWindow = window;
        lastRim = rim;
        lastFeatures = ShotFeatures.compute(window, rim, shotCfg.rimLineFraction, e, cameraIndex);
        if (realModel != null && realModel.featureCount() == lastFeatures.length) e = e.withRealModelProbability(realModel.predict(lastFeatures));
        return model == null ? e : e.withModelProbability(model.predict(lastFeatures));
    }

    /** How far the camera has moved from where the rim was first locked (pixels): subtract it to get steady coordinates. */
    public double cameraOffsetX() {
        return rimTracker.offsetX();
    }

    public double cameraOffsetY() {
        return rimTracker.offsetY();
    }

    /** The track points (steady coordinates) of the most recent attempt, and the rim box they belong to (null if none). For analysis. */
    List<TrackPoint> lastWindow() {
        return lastWindow;
    }

    Detection lastRim() {
        return lastRim;
    }

    /** The features of the most recent shot (for exporting training data), or null. */
    public double[] lastFeatures() {
        return lastFeatures;
    }

    /** Where the phone stands (the model uses it as an input). */
    public void setCameraPosition(CameraPosition position) {
        cameraIndex = position == null ? -1 : position.ordinal();
        detector.setAtCentre(position == CameraPosition.CENTER);
    }

    /** Replaces (or, with null, switches off) the make/miss model. Mostly for tests and comparisons. */
    /** Replaces (or, with null, switches off) the SHADOW model trained on real shots. Mostly for tests. */
    public void setRealModel(MakeMissModel m) {
        realModel = m;
    }

    public void setModel(MakeMissModel m) {
        model = m;
    }

    /**
     * Start / End of a shooting session. While counting is off the rim and ball are still tracked (so the rim is already locked at
     * Start), but no shot is counted and a shot in progress is dropped. On by default (replay and tests). Not changed by reset().
     */
    public void setCounting(boolean on) {
        counting = on;
        if (!on) detector.reset();
    }

    public boolean isCounting() {
        return counting;
    }

    /** The Start button: score back to 0/0 and counting on. Unlike reset() the locked rim and the ball track are kept. */
    public void startSession() {
        detector.reset();
        stats.reset();
        trail.clear();
        history.clear();
        firstT = Double.NaN;
        lastShot = null;
        dropped = null;
        counting = true;
    }

    /** Starts a new session: score back to 0/0, rim and ball forgotten. */
    public void reset() {
        rimTracker.reset();
        ballTracker.reset();
        detector.reset();
        stats.reset();
        trail.clear();
        history.clear();
        firstT = Double.NaN;
        ball = null;
        lastShot = null;
        paused = false;
    }

    public int makes() { return stats.makes(); }
    public int attempts() { return stats.attempts(); }
    public int rimRelocks() { return rimTracker.relockCount(); }
}
