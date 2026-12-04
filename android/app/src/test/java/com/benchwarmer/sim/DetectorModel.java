package com.benchwarmer.sim;

import com.benchwarmer.ml.Detection;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Pretends to be the YOLO detector: for each frame it looks at where the ball and the rim really are
 * (as the camera sees them) and returns the boxes the detector would plausibly output, with misses,
 * position noise, false balls and the typical failures (hidden in the net, behind the shooter,
 * too small, blurred, outside the picture). All the assumed numbers are in {@link NoiseProfile}.
 */
public final class DetectorModel {
    private final CameraModel cam;
    private final NoiseProfile np;
    private final Random rnd;
    private final double[] staticFalse;     // {u, v, size} of a fixed false "ball" for this session, or null
    private final Random personRnd;         // person detections use their OWN random numbers, so adding them
                                            // doesn't change anything else in a simulated session

    DetectorModel(CameraModel cam, NoiseProfile np, Random rnd) {
        this(cam, np, rnd, new Random(12345));
    }

    DetectorModel(CameraModel cam, NoiseProfile np, Random rnd, Random personRnd) {
        this.cam = cam;
        this.np = np;
        this.rnd = rnd;
        this.personRnd = personRnd;
        staticFalse = rnd.nextDouble() < np.staticFalseBallSessionProb
                ? new double[]{cam.width * (0.05 + 0.9 * rnd.nextDouble()), cam.height * (0.4 + 0.5 * rnd.nextDouble()),
                cam.width * 0.02}
                : null;
    }

    /**
     * @param ball     true ball centre now (null = no ball in play)
     * @param ballPrev ball centre in the previous frame (for motion blur), or null
     * @param shooter  position of the shooter (floor), or null if nobody
     */
    List<Detection> detect(V3 ball, V3 ballPrev, V3 shooter) {
        List<Detection> out = new ArrayList<>();
        double[] rim = cam.rimBox();
        double rw = rim[2] - rim[0], rh = rim[3] - rim[1];

        boolean ballOverRim = false;
        if (ball != null) {
            double[] p = cam.project(ball);
            if (p != null) {
                ballOverRim = p[0] > rim[0] - rw * 0.2 && p[0] < rim[2] + rw * 0.2
                        && p[1] > rim[1] - rh * 0.2 && p[1] < rim[3] + rh * 0.2;
            }
            Detection d = detectBall(ball, ballPrev, shooter);
            if (d != null) out.add(d);
        }

        // Rim.
        if (rnd.nextDouble() < (ballOverRim ? np.rimDetectProbBallOver : np.rimDetectProb)) {
            double ne = np.rimEdgeNoiseRel;
            float l = (float) (rim[0] + ne * rw * rnd.nextGaussian()), r = (float) (rim[2] + ne * rw * rnd.nextGaussian());
            float t = (float) (rim[1] + ne * rh * rnd.nextGaussian()), b = (float) (rim[3] + ne * rh * rnd.nextGaussian());
            out.add(new Detection(1, "rim", (float) clamp(0.80 + 0.07 * rnd.nextGaussian(), 0.4, 0.97), l, t, r, b));
        }

        // False balls.
        if (rnd.nextDouble() < np.falseBallPerFrame) {
            double s = cam.width * (0.012 + 0.015 * rnd.nextDouble());
            double u = cam.width * rnd.nextDouble(), v = cam.height * rnd.nextDouble();
            out.add(box(u, v, s, 0.36 + 0.19 * rnd.nextDouble()));
        }
        if (staticFalse != null && rnd.nextDouble() < 0.9) {
            out.add(box(staticFalse[0], staticFalse[1], staticFalse[2], clamp(0.45 + 0.05 * rnd.nextGaussian(), 0.36, 0.6)));
        }
        return out;
    }

    /**
     * "person" detections for the shooter and for bystanders standing on the court. A person is found in about
     * 90 % of frames (less when small), with a little jitter on the box edges. (Assumed numbers, like the rest.)
     */
    List<Detection> persons(V3 shooter, List<V3> bystanders) {
        List<Detection> out = new ArrayList<>();
        List<V3> all = new ArrayList<>();
        if (shooter != null) all.add(shooter);
        all.addAll(bystanders);
        for (V3 p : all) {
            double[] b = cam.personBox(p);
            if (b == null) continue;
            double cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2;
            if (cx < 0 || cx > cam.width || cy < 0 || cy > cam.height) continue;
            double h320 = (b[3] - b[1]) * 320.0 / cam.width;
            double prob = 0.92 / (1 + Math.exp(-(h320 - 14) / 4));
            if (personRnd.nextDouble() >= prob) continue;
            double w = b[2] - b[0], h = b[3] - b[1], n = 0.03;
            out.add(new Detection(2, "person", (float) clamp(0.7 + 0.12 * personRnd.nextGaussian(), 0.4, 0.97),
                    (float) (b[0] + n * w * personRnd.nextGaussian()), (float) (b[1] + n * h * personRnd.nextGaussian()),
                    (float) (b[2] + n * w * personRnd.nextGaussian()), (float) (b[3] + n * h * personRnd.nextGaussian())));
        }
        return out;
    }

    private Detection detectBall(V3 ball, V3 prev, V3 shooter) {
        double[] p = cam.project(ball);
        if (p == null) return null;
        double u = p[0], v = p[1], depth = p[2];
        if (u < 0 || u > cam.width || v < 0 || v > cam.height) return null;     // outside the picture
        double d = cam.ballDiameterPx(depth);
        double d320 = d * 320.0 / cam.width;                                      // size as the model sees it
        double prob = np.ballDetectMax / (1 + Math.exp(-(d320 - np.ballSizeD50) / np.ballSizeWidth));
        if (prev != null) {
            double[] q = cam.project(prev);
            if (q != null) {
                double ratio = Math.hypot(u - q[0], v - q[1]) / d;
                if (ratio > np.blurRatio2) prob *= np.blurFactor2;
                else if (ratio > np.blurRatio1) prob *= np.blurFactor1;
            }
        }
        if (inNet(ball)) prob *= 1 - np.netHiddenProb;
        if (shooter != null && hiddenByShooter(ball, shooter)) prob *= np.bodyOcclusionFactor;
        if (rnd.nextDouble() >= prob) return null;

        double score = clamp(0.55 + 0.25 * Math.min(1, (d320 - 3) / 10) + 0.12 * rnd.nextGaussian(), np.minScore, 0.97);
        double sigma = np.ballPosNoiseRel * d + np.ballPosNoisePx640 * cam.width / 640.0;
        return box(u + sigma * rnd.nextGaussian(), v + sigma * rnd.nextGaussian(),
                d * np.ballBoxScale * (1 + 0.08 * rnd.nextGaussian()), score);
    }

    /** True while the ball is in the net: from just above the ring to the bottom of the net. */
    static boolean inNet(V3 ball) {
        return ball.z < 0.5 * Court.BALL_R && ball.z > -Court.NET_LENGTH - Court.BALL_R
                && ball.horizontal() < Court.RING_R + 0.04;
    }

    /** Is the shooter's body (an upright cylinder) on the line between the camera and the ball? */
    private boolean hiddenByShooter(V3 ball, V3 shooter) {
        V3 toBall = ball.sub(cam.pos);
        for (int i = 1; i <= 16; i++) {
            V3 p = cam.pos.add(toBall.mul(i / 17.0));
            if (Math.hypot(p.x - shooter.x, p.y - shooter.y) < Court.SHOOTER_RADIUS
                    && p.z < Court.SHOOTER_TOP && p.z > Court.FLOOR) {
                return true;
            }
        }
        return false;
    }

    private static Detection box(double cx, double cy, double size, double score) {
        float h = (float) (size / 2);
        return new Detection(0, "ball", (float) score, (float) cx - h, (float) cy - h, (float) cx + h, (float) cy + h);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
