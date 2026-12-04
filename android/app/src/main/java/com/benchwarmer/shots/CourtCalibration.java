package com.benchwarmer.shots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Links the camera picture to the court: the user taps the four corners of the key on a frozen picture and
 * this class works out where on the court any floor point of the picture is (and the other way round).
 *
 * THE TAPS, in this order (physical descriptions, so nobody has to think about left and right):
 *   1. a corner of the key ON THE BASELINE (the line under the basket), either one;
 *   2. the OTHER corner of the key on the baseline;
 *   3. the free-throw-line corner of the key on the same side as tap 2;
 *   4. the free-throw-line corner of the key on the same side as tap 1.
 * Which of the two baseline corners is "left" on the court is NOT asked: a real camera can't mirror the floor, so
 * the direction in which the four taps go round in the picture tells it (see {@link #create}).
 *
 * The taps must be in the same coordinates as the ball and the person boxes AFTER the camera shake offset has
 * been removed ("steady" coordinates), so a bumped tripod doesn't move the map. A calibration only holds for ONE
 * tripod set-up: it stores the frame size and the caller drops it when the camera position or resolution changes.
 * Plain Java, no Android.
 */
public final class CourtCalibration {

    public final CourtModel court;
    public final int frameWidth, frameHeight;
    private final double[][] taps;                    // as tapped
    private final Homography toCourt, toImage;

    private CourtCalibration(CourtModel court, int frameWidth, int frameHeight, double[][] taps,
                             Homography toCourt, Homography toImage) {
        this.court = court;
        this.frameWidth = frameWidth;
        this.frameHeight = frameHeight;
        this.taps = taps;
        this.toCourt = toCourt;
        this.toImage = toImage;
    }

    /**
     * @param taps four points {x, y} in picture pixels, in the order described above
     * @throws IllegalArgumentException with a message fit for the screen when the taps can't be right
     */
    public static CourtCalibration create(CourtModel.Type type, int frameWidth, int frameHeight, double[][] taps) {
        if (taps.length != 4) throw new IllegalArgumentException("Tap all 4 corners.");
        for (double[] p : taps) {
            // A little outside is fine: the taps are stored without the camera shake offset, which can push one slightly out.
            if (p[0] < -0.2 * frameWidth || p[1] < -0.2 * frameHeight || p[0] > 1.2 * frameWidth || p[1] > 1.2 * frameHeight) {
                throw new IllegalArgumentException("A tap is outside the picture.");
            }
        }
        if (!Homography.isConvexQuad(taps)) {
            throw new IllegalArgumentException("The four taps cross each other. Follow the order: baseline corner, other baseline corner, "
                    + "free-throw corner above the second, free-throw corner above the first.");
        }
        // Which way do the taps go round in the picture (y points DOWN there)? For the floor seen by a real camera the
        // corners A, B, C, D (baseline-left, baseline-right, free-throw-right, free-throw-left) always give a NEGATIVE
        // signed area; if it is positive, the user started on the other baseline corner: the labels are mirrored.
        boolean mirrored = Homography.signedArea2(taps) > 0;
        double[][] image = mirrored
                ? new double[][]{taps[1], taps[0], taps[3], taps[2]}
                : new double[][]{taps[0], taps[1], taps[2], taps[3]};
        CourtModel court = new CourtModel(type);
        Homography h = Homography.fromPoints(image, court.keyCorners());
        return new CourtCalibration(court, frameWidth, frameHeight, copy(taps), h, h.inverse());
    }

    /** Court position {x, y} in metres of a floor point of the picture. */
    public double[] toCourt(double u, double v) {
        return toCourt.apply(u, v);
    }

    /** Picture position {u, v} of a court point on the floor. */
    public double[] toImage(double x, double y) {
        return toImage.apply(x, y);
    }

    /** The court's lines drawn into the picture (to check the calibration): polylines of {u, v} pixels. Points may lie outside the frame. */
    public List<List<double[]>> linesInImage() {
        List<List<double[]>> out = new ArrayList<>();
        for (List<double[]> line : court.lines()) {
            List<double[]> px = new ArrayList<>();
            for (double[] p : line) {
                double[] q = toImage(p[0], p[1]);
                if (!Double.isNaN(q[0]) && !Double.isNaN(q[1]) && Math.abs(q[0]) < 1e5 && Math.abs(q[1]) < 1e5) px.add(q);
            }
            out.add(px);
        }
        return out;
    }

    public double[][] taps() {
        return copy(taps);
    }

    /** "FIBA|640|480|x1,y1;x2,y2;x3,y3;x4,y4" for saving in the settings. */
    public String toText() {
        StringBuilder sb = new StringBuilder(String.format(Locale.US, "%s|%d|%d|", court.type.name(), frameWidth, frameHeight));
        for (int i = 0; i < 4; i++) sb.append(i == 0 ? "" : ";").append(String.format(Locale.US, "%.2f,%.2f", taps[i][0], taps[i][1]));
        return sb.toString();
    }

    /** The calibration saved by {@link #toText}, or null if the text is missing or not valid. */
    public static CourtCalibration fromText(String text) {
        if (text == null || text.isEmpty()) return null;
        try {
            String[] parts = text.split("\\|");
            double[][] taps = new double[4][2];
            String[] pts = parts[3].split(";");
            for (int i = 0; i < 4; i++) {
                String[] xy = pts[i].split(",");
                taps[i][0] = Double.parseDouble(xy[0]);
                taps[i][1] = Double.parseDouble(xy[1]);
            }
            return create(CourtModel.Type.fromName(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), taps);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static double[][] copy(double[][] a) {
        double[][] c = new double[a.length][];
        for (int i = 0; i < a.length; i++) c[i] = a[i].clone();
        return c;
    }
}
