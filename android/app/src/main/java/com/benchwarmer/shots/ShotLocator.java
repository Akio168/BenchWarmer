package com.benchwarmer.shots;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Finds where on the court a shot was taken from: where the shooter's FEET were just before the shot.
 *
 * Two traps (both handled here):
 *  - In a jump shot the feet are in the air at the release, and a point in the air does not belong to the floor map
 *    (it would land too far away). So the feet are taken from boxes a little BEFORE the release: the window 0.9 s to
 *    0.3 s before it (the shooter is still standing or just rising).
 *  - The bottom of a person box is only the feet if the person is fully in the picture, so boxes touching the edge of
 *    the frame are ignored.
 * The result is the median over the window, which ignores a few bad boxes. Plain Java, no Android.
 */
public final class ShotLocator {
    private ShotLocator() {
    }

    /** The app's "attempt" starts when the ball rises above the rim, about this long AFTER the release. */
    public static final double RELEASE_BEFORE_ATTEMPT = 0.3;

    /** A person box with its time. */
    public static final class TimedBox {
        public final double t, left, top, right, bottom;

        public TimedBox(double t, double left, double top, double right, double bottom) {
            this.t = t;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    /** Feet position {u, v} in picture pixels, or null if there were not at least 2 usable boxes. */
    public static double[] feet(List<TimedBox> boxes, double releaseTime, int frameW, int frameH) {
        double[] f = feetIn(boxes, releaseTime - 0.9, releaseTime - 0.3, frameW, frameH);
        return f != null ? f : feetIn(boxes, releaseTime - 1.5, releaseTime, frameW, frameH);
    }

    private static double[] feetIn(List<TimedBox> boxes, double from, double to, int frameW, int frameH) {
        List<Double> us = new ArrayList<>(), vs = new ArrayList<>();
        for (TimedBox b : boxes) {
            if (b.t < from || b.t > to) continue;
            if (b.bottom >= frameH - 2 || b.left <= 1 || b.right >= frameW - 1) continue;       // cut off by the frame
            us.add((b.left + b.right) / 2.0);
            vs.add(b.bottom);
        }
        if (us.size() < 2) return null;
        Collections.sort(us);
        Collections.sort(vs);
        return new double[]{us.get(us.size() / 2), vs.get(vs.size() / 2)};
    }

    /**
     * The court position {x, y} in metres, or null if the shooter's feet are unknown or the result is far off the court.
     *
     * @param offsetX, offsetY the camera shake offset (the rim tracker's) to subtract, so that the picture point is in
     *                         the same steady coordinates as the calibration taps
     */
    public static double[] locate(List<TimedBox> boxes, double releaseTime, int frameW, int frameH,
                                  CourtCalibration calibration, double offsetX, double offsetY) {
        double[] f = feet(boxes, releaseTime, frameW, frameH);
        if (f == null) return null;
        double[] c = calibration.toCourt(f[0] - offsetX, f[1] - offsetY);
        if (Double.isNaN(c[0]) || Double.isNaN(c[1]) || Math.abs(c[0]) > 14 || c[1] < -6 || c[1] > 22) return null;
        return c;
    }
}
