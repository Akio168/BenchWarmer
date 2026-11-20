package com.benchwarmer.shots;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.BallTracker;
import com.benchwarmer.tracking.TrackPoint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

/**
 * Test helper: builds simulated ball paths (gravity arcs sampled at the phone's frame rate)
 * and runs them through BallTracker + ShotDetector, like the app will.
 *
 * Scene (landscape 640×480): rim box x 400–460, y 200–215 (centre x 430, middle line y 207.5).
 * Image y grows downward; gravity therefore has a POSITIVE y acceleration.
 */
final class BallPathSim {

    static final double FPS = 15;
    static final double DT = 1 / FPS;
    static final double G = 1200;                      // px/s², downward
    static final double BALL = 14;                     // ball diameter, px
    static final Detection RIM = new Detection(1, "rim", 0.95f, 400, 200, 460, 215);
    static final double RIM_CX = 430, RIM_LINE = 207.5;

    /** One frame of the simulation: the true ball position and whether the detector "sees" it. */
    static final class Frame {
        final double t, x, y;
        boolean visible = true;
        final List<Detection> extra = new ArrayList<>();   // false detections to add

        Frame(double t, double x, double y) {
            this.t = t;
            this.x = x;
            this.y = y;
        }
    }

    final List<Frame> frames = new ArrayList<>();
    private double t = 0, x, y, vx, vy;

    BallPathSim(double x0, double y0) {
        x = x0;
        y = y0;
    }

    /** Ball flies freely (gravity only) for `seconds`. */
    BallPathSim fly(double vx, double vy, double seconds) {
        // Exact projectile motion: x = x0 + vx·τ,  y = y0 + vy·τ + ½·G·τ².
        // Rounds the frame count DOWN so a segment never runs past its end point.
        int n = (int) Math.floor(seconds * FPS + 1e-9);
        double x0 = x, y0 = y;
        for (int i = 0; i < n; i++) {
            double tau = i * DT;
            frames.add(new Frame(t, x0 + vx * tau, y0 + vy * tau + 0.5 * G * tau * tau));
            t += DT;
        }
        double tau = n * DT;                    // state at the start of the next segment
        x = x0 + vx * tau;
        y = y0 + vy * tau + 0.5 * G * tau * tau;
        this.vx = vx;
        this.vy = vy + G * tau;
        return this;
    }

    /** Puts the ball at (x, y) for the next frame - e.g. the exact point where it hits the rim. */
    BallPathSim moveTo(double x, double y) {
        this.x = x;
        this.y = y;
        return this;
    }

    /**
     * A shot from the current position whose arc peaks at apexY and passes through (targetX, targetY)
     * on the way down; flies until `after` seconds past that point.
     */
    BallPathSim shotThrough(double apexY, double targetX, double targetY, double after) {
        double up = Math.sqrt(2 * G * (y - apexY));             // launch speed upward
        double tUp = up / G;
        double tDown = Math.sqrt(2 * (targetY - apexY) / G);
        double total = tUp + tDown;
        return fly((targetX - x) / total, -up, total + after);
    }

    /**
     * Ball rolls along the rim: moves horizontally to x + dx at constant height (no gravity - the
     * rim holds it up) over `seconds`. Used for rattles / roll-ins.
     */
    BallPathSim roll(double dx, double seconds) {
        int n = (int) Math.floor(seconds * FPS + 1e-9);
        double x0 = x;
        for (int i = 0; i < n; i++) {
            frames.add(new Frame(t, x0 + dx * i / n, y));
            t += DT;
        }
        x = x0 + dx;
        vx = dx / seconds;
        vy = 0;
        return this;
    }

    /** Ball sits still (e.g. held / on the floor) for `seconds`. */
    BallPathSim hold(double seconds) {
        int n = (int) Math.round(seconds * FPS);
        for (int i = 0; i < n; i++) {
            frames.add(new Frame(t, x, y));
            t += DT;
        }
        return this;
    }

    /** Current velocity (useful to start a bounce from where the last segment ended). */
    double vx() { return vx; }
    double vy() { return vy; }

    /** The detector misses the ball in frames matching `when`. */
    BallPathSim hideWhen(Predicate<Frame> when) {
        for (Frame f : frames) if (when.test(f)) f.visible = false;
        return this;
    }

    /** The detector randomly misses the ball in a fraction of frames (reproducible with seed). */
    BallPathSim dropRandom(double fraction, long seed) {
        Random r = new Random(seed);
        for (Frame f : frames) if (r.nextDouble() < fraction) f.visible = false;
        return this;
    }

    /** Adds a false "ball" detection at a fixed spot in every frame. */
    BallPathSim falseBallAt(double fx, double fy, float score) {
        for (Frame f : frames) f.extra.add(ball(fx, fy, score));
        return this;
    }

    /** Runs the frames through tracker + detector and returns the shots it decided. */
    List<ShotEvent> run() {
        BallTracker tracker = new BallTracker();
        ShotDetector detector = new ShotDetector();
        List<ShotEvent> events = new ArrayList<>();
        for (Frame f : frames) {
            List<Detection> balls = new ArrayList<>(f.extra);
            if (f.visible && f.y < 480) balls.add(ball(f.x, f.y, 0.8f));
            TrackPoint p = tracker.update(f.t, balls);
            ShotEvent e = detector.update(f.t, p, RIM);
            if (e != null) events.add(e);
        }
        return Collections.unmodifiableList(events);
    }

    static Detection ball(double cx, double cy, float score) {
        float h = (float) (BALL / 2);
        return new Detection(0, "ball", score, (float) cx - h, (float) cy - h, (float) cx + h, (float) cy + h);
    }
}
