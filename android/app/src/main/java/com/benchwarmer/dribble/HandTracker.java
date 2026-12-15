package com.benchwarmer.dribble;

import com.benchwarmer.ml.PoseResult;
import com.benchwarmer.tracking.LandmarkSmoother;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the pose model's wrists into two hand circles for the star game.
 *
 * The pose model runs only 6-8 times a second and its wrist points jitter, so
 *  - the points go through {@link LandmarkSmoother} (One Euro filter),
 *  - a hand's position is pushed forward by its speed (about 0.1 s plus the time since the last pose result, never more than maxShift)
 *    to hide the pose delay,
 *  - a hand that was not seen is kept for holdSec, then dropped,
 *  - x is mirrored, because the front-camera preview is mirrored and the game works in what the player SEES.
 * Coordinates out: picture-height units, x in 0..aspect. Plain Java, no Android; tested in HandTrackerTest.
 */
public final class HandTracker {

    public static final class Config {
        public double minVisibility = 0.5;
        public double holdSec = 0.3;
        public double predictSec = 0.1;
        public double maxShift = 0.15;      // longest forward prediction, in picture heights
        public double jumpDist = 0.5;       // a wrist that moves farther than this between two pose results is a different arm: no speed from it
        public double handRadius = 0.09;
    }

    private static final class Wrist {
        boolean has;
        double x, y, vx, vy, t;
    }

    private static final int[] LANDMARKS = {PoseResult.LEFT_WRIST, PoseResult.RIGHT_WRIST};

    private final Config cfg;
    private final double aspect;
    private final LandmarkSmoother smoother;
    private final Wrist[] wrists = {new Wrist(), new Wrist()};

    public HandTracker(double aspect) {
        this(aspect, new Config());
    }

    public HandTracker(double aspect, Config cfg) {
        this.cfg = cfg;
        this.aspect = aspect;
        LandmarkSmoother.Config sc = new LandmarkSmoother.Config();
        sc.minCutoff = 2.5;                  // the pose model runs about 7 times a second here (same setting as the shooter skeleton)
        this.smoother = new LandmarkSmoother(sc);
    }

    /** @param pose the newest pose result (upright picture, normalised 0..1), or null when there is nothing new (then nothing changes) */
    public void update(double t, PoseResult pose) {
        if (pose == null) return;
        PoseResult s = smoother.update(t, pose);
        if (s == null) return;
        for (int i = 0; i < 2; i++) {
            int lm = LANDMARKS[i];
            if (pose.visibility[lm] < cfg.minVisibility) continue;        // keep the old position, it expires by itself
            double gx = (1.0 - s.x[lm]) * aspect;
            double gy = s.y[lm];
            Wrist w = wrists[i];
            if (w.has && t - w.t <= cfg.holdSec + 0.2) {
                double dt = Math.max(1e-3, t - w.t);
                if (Math.hypot(gx - w.x, gy - w.y) > cfg.jumpDist) {
                    w.vx = 0;
                    w.vy = 0;
                } else {
                    w.vx = 0.5 * w.vx + 0.5 * (gx - w.x) / dt;
                    w.vy = 0.5 * w.vy + 0.5 * (gy - w.y) / dt;
                }
            } else {
                w.vx = 0;
                w.vy = 0;
            }
            w.x = gx;
            w.y = gy;
            w.t = t;
            w.has = true;
        }
    }

    /** The hand circles at time {@code t} (empty when no wrist was seen within holdSec). */
    public List<StarGame.Hand> hands(double t) {
        List<StarGame.Hand> out = new ArrayList<>(2);
        for (StarGame.Hand h : slotted(t)) if (h != null) out.add(h);
        return out;
    }

    /** The two hand circles by wrist: index 0 = left wrist, 1 = right wrist; null where that wrist is not tracked (or held out too long). */
    public StarGame.Hand[] slotted(double t) {
        StarGame.Hand[] out = new StarGame.Hand[2];
        for (int i = 0; i < 2; i++) {
            Wrist w = wrists[i];
            if (!w.has) continue;
            double age = t - w.t;
            if (age > cfg.holdSec) continue;
            double horizon = Math.max(0.0, age) + cfg.predictSec;
            double dx = w.vx * horizon, dy = w.vy * horizon;
            double len = Math.hypot(dx, dy);
            if (len > cfg.maxShift) {
                dx *= cfg.maxShift / len;
                dy *= cfg.maxShift / len;
            }
            out[i] = new StarGame.Hand(w.x + dx, w.y + dy, cfg.handRadius);
        }
        return out;
    }

    public void reset() {
        for (Wrist w : wrists) w.has = false;
    }
}
