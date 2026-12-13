package com.benchwarmer.shots;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.TrackPoint;

import java.util.ArrayList;
import java.util.List;

/**
 * "Is this attempt really a throw?" A ball thrown at the basket flies along a ballistic arc: in the picture its height follows a parabola in
 * time with a clear DOWNWARD acceleration (gravity, about 9.8 m/s^2; one rim width is 0.45 m, so roughly 22 rim widths per second squared when
 * the camera looks straight at the flight plane, less when it looks from above or at an angle). A ball that is dribbled, held, carried,
 * or a fixed false detection (a wheel, a sign) has about zero acceleration, a bouncing ball is not one parabola, and a false ball jumps around.
 *
 * Everything is measured in RIM WIDTHS (so it works at any distance) and only from frames in which the detector really saw the ball (measured).
 * The fit is least squares on the rising-and-falling part of the track, up to the moment the ball, after having been above the ring, first passes below it.
 * Plain Java, no Android imports. See {@link ShotConfig#throwCheck} for the evidence behind the thresholds.
 */
public final class ThrowCheck {
    private ThrowCheck() {
    }

    /** The numbers of one fit. {@link #n} = number of measured points used; all other numbers are NaN when n < 3. */
    public static final class Fit {
        public final int n;               // measured points used by the fit
        public final int nAll;            // measured points in the attempt window (before cutting at the ring)
        public final double span;         // seconds between the first and the last used point
        public final double accel;        // fitted vertical acceleration in rim widths per second squared, + = downward
        public final double rms;          // root-mean-square residual of the vertical fit, in rim widths
        public final double xRms;         // residual of a straight-line fit of the horizontal position, in rim widths
        public final double vRange;       // vertical range (highest to lowest used point), in rim widths
        public final double xRange;       // horizontal range, in rim widths

        Fit(int n, int nAll, double span, double accel, double rms, double xRms, double vRange, double xRange) {
            this.n = n;
            this.nAll = nAll;
            this.span = span;
            this.accel = accel;
            this.rms = rms;
            this.xRms = xRms;
            this.vRange = vRange;
            this.xRange = xRange;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.US, "n=%d/%d span=%.2f accel=%.1f rms=%.2f xrms=%.2f vrange=%.2f xrange=%.2f", n, nAll, span, accel, rms, xRms, vRange, xRange);
        }
    }

    /** What the check says about an attempt. */
    public enum Verdict { THROW, NOT_A_THROW, CANNOT_JUDGE }

    /**
     * Fits the vertical path of the attempt.
     *
     * @param window the attempt's track points (steady coordinates), oldest first; predicted points are ignored
     * @param rim    the rim box in the same coordinates
     * @param rimLineFraction where the ring is inside the rim box, from its top (ShotConfig.rimLineFraction)
     */
    public static Fit fit(List<TrackPoint> window, Detection rim, double rimLineFraction) {
        double w = Math.max(1e-6, rim.width());
        double cx = (rim.left + rim.right) / 2.0;
        double ringY = rim.top + rimLineFraction * rim.height();
        List<double[]> all = new ArrayList<>();              // {t, u, v}
        for (TrackPoint p : window) if (p.measured) all.add(new double[]{p.t, (p.x - cx) / w, (p.y - ringY) / w});
        // Cut at the first point clearly below the ring (after that the ball is in the net, on the rim or bouncing: not the throw any more).
        // (The ball starts BELOW the ring, in the shooter's hands, rises above it and comes down: cut only after it has been above the ring.)
        List<double[]> pts = new ArrayList<>();
        boolean wasAbove = false;
        for (double[] p : all) {
            if (p[2] < -0.3) wasAbove = true;
            if (wasAbove && p[2] > 0.5) break;
            pts.add(p);
        }
        int nAll = all.size();
        if (pts.size() < 3) return new Fit(pts.size(), nAll, spanOf(pts), Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        double[] q = quadratic(pts);
        // Robust: drop the worst point (up to two times) while it is far off the fit.
        for (int round = 0; round < 2 && pts.size() > 5; round++) {
            double rmsNow = rms(pts, q);
            int worst = -1;
            double worstR = 0;
            for (int i = 0; i < pts.size(); i++) {
                double r = Math.abs(residual(pts.get(i), q));
                if (r > worstR) {
                    worstR = r;
                    worst = i;
                }
            }
            if (worst < 0 || worstR <= 2.5 * Math.max(rmsNow, 0.05)) break;
            pts.remove(worst);
            q = quadratic(pts);
        }
        double vMin = Double.MAX_VALUE, vMax = -Double.MAX_VALUE, uMin = Double.MAX_VALUE, uMax = -Double.MAX_VALUE;
        for (double[] p : pts) {
            vMin = Math.min(vMin, p[2]);
            vMax = Math.max(vMax, p[2]);
            uMin = Math.min(uMin, p[1]);
            uMax = Math.max(uMax, p[1]);
        }
        return new Fit(pts.size(), nAll, spanOf(pts), 2 * q[0], rms(pts, q), lineRms(pts), vMax - vMin, uMax - uMin);
    }

    /**
     * Decides from a fit. Two ways to say NOT_A_THROW, both only with enough data (see {@link ShotConfig} for the evidence):
     *  1. a ball that does not move: enough points over enough time but it never moved vertically more than staticV or horizontally more than
     *     staticU rim widths (held in the hand, lying on the floor, a fixed false detection);
     *  2. very little ball for a MISS: the rules said MISS but the ball was measured in fewer than minPointsForMiss frames (a real miss is
     *     followed for many frames; a swish may be seen in only a couple, so a MAKE is never dropped for this).
     * Everything else is a THROW, and a track with too few points is CANNOT_JUDGE (the attempt is kept).
     */
    public static Verdict judge(Fit fit, boolean rulesMade, int minPointsToJudge, double minSpan, double staticV, double staticU, int minPointsForMiss) {
        if (fit.n >= minPointsToJudge && fit.span >= minSpan && fit.vRange < staticV && fit.xRange < staticU) return Verdict.NOT_A_THROW;
        if (!rulesMade && minPointsForMiss > 0 && fit.nAll < minPointsForMiss) return Verdict.NOT_A_THROW;
        return fit.n >= minPointsToJudge && fit.span >= minSpan ? Verdict.THROW : Verdict.CANNOT_JUDGE;
    }

    private static double spanOf(List<double[]> pts) {
        return pts.size() < 2 ? 0 : pts.get(pts.size() - 1)[0] - pts.get(0)[0];
    }

    /** v(t) = a t^2 + b t + c with t centred on the first point (a, b, c; t0 stored in q[3]). Least squares by the normal equations. */
    private static double[] quadratic(List<double[]> pts) {
        double t0 = pts.get(0)[0];
        double s0 = pts.size(), s1 = 0, s2 = 0, s3 = 0, s4 = 0, y0 = 0, y1 = 0, y2 = 0;
        for (double[] p : pts) {
            double t = p[0] - t0, v = p[2];
            s1 += t;
            s2 += t * t;
            s3 += t * t * t;
            s4 += t * t * t * t;
            y0 += v;
            y1 += t * v;
            y2 += t * t * v;
        }
        // Solve [s4 s3 s2; s3 s2 s1; s2 s1 s0] [a b c]^T = [y2 y1 y0]^T (Cramer's rule, 3x3).
        double[][] m = {{s4, s3, s2}, {s3, s2, s1}, {s2, s1, s0}};
        double[] r = {y2, y1, y0};
        double d = det(m);
        if (Math.abs(d) < 1e-12) return new double[]{0, 0, y0 / s0, t0};
        double[] out = new double[4];
        for (int c = 0; c < 3; c++) {
            double[][] mc = new double[3][3];
            for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) mc[i][j] = j == c ? r[i] : m[i][j];
            out[c] = det(mc) / d;
        }
        out[3] = t0;
        return out;
    }

    private static double det(double[][] m) {
        return m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1])
                - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0])
                + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0]);
    }

    private static double residual(double[] p, double[] q) {
        double t = p[0] - q[3];
        return p[2] - (q[0] * t * t + q[1] * t + q[2]);
    }

    private static double rms(List<double[]> pts, double[] q) {
        double s = 0;
        for (double[] p : pts) s += residual(p, q) * residual(p, q);
        return Math.sqrt(s / pts.size());
    }

    /** RMS residual of the straight line u(t) through the points (horizontal position in rim widths). */
    private static double lineRms(List<double[]> pts) {
        int n = pts.size();
        double mt = 0, mu = 0;
        for (double[] p : pts) {
            mt += p[0];
            mu += p[1];
        }
        mt /= n;
        mu /= n;
        double stt = 0, stu = 0;
        for (double[] p : pts) {
            stt += (p[0] - mt) * (p[0] - mt);
            stu += (p[0] - mt) * (p[1] - mu);
        }
        double slope = stt < 1e-12 ? 0 : stu / stt;
        double s = 0;
        for (double[] p : pts) {
            double r = p[1] - (mu + slope * (p[0] - mt));
            s += r * r;
        }
        return Math.sqrt(s / n);
    }
}
