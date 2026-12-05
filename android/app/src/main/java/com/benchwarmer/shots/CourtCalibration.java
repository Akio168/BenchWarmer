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
    private final int[] landmarkIds;                  // null = the four key corners in tap order; else indexes into CourtModel.landmarks()
    private final Homography toCourt, toImage;

    private CourtCalibration(CourtModel court, int frameWidth, int frameHeight, double[][] taps, int[] landmarkIds,
                             Homography toCourt, Homography toImage) {
        this.landmarkIds = landmarkIds;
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
        return new CourtCalibration(court, frameWidth, frameHeight, copy(taps), null, h, h.inverse());
    }

    /**
     * Calibration from ANY four or more named landmarks (see {@link CourtModel#landmarks()}): for set-ups where the four key
     * corners don't all fit in the picture. More than four taps are averaged out (least squares), which also makes the result
     * less sensitive to a finger that is a few pixels off.
     *
     * @param ids  which landmark each tap is (indexes into {@code court.landmarks()}), all different
     * @param taps the tapped picture points {x, y}, same order as {@code ids}
     * @throws IllegalArgumentException with a message fit for the screen when the taps can't be right
     */
    public static CourtCalibration createFromLandmarks(CourtModel.Type type, int frameWidth, int frameHeight, int[] ids, double[][] taps) {
        if (ids.length != taps.length || taps.length < 4) throw new IllegalArgumentException("Tap at least 4 landmarks.");
        CourtModel court = new CourtModel(type);
        double[][] all = court.landmarks();
        double[][] floor = new double[ids.length][];
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] < 0 || ids[i] >= all.length) throw new IllegalArgumentException("Unknown landmark.");
            for (int j = 0; j < i; j++) if (ids[j] == ids[i]) throw new IllegalArgumentException("The same landmark was tapped twice.");
            floor[i] = all[ids[i]];
            double[] p = taps[i];
            if (p[0] < -0.2 * frameWidth || p[1] < -0.2 * frameHeight || p[0] > 1.2 * frameWidth || p[1] > 1.2 * frameHeight) {
                throw new IllegalArgumentException("A tap is outside the picture.");
            }
        }
        // The landmarks must not (nearly) all lie on one line, and must not sit on only two lines' worth of depth: the
        // spread of the court points that is perpendicular to their best line has to be at least a metre.
        if (!spreadsInTwoDirections(floor)) {
            throw new IllegalArgumentException("These landmarks lie almost on one line. Add one that is further from the baseline (for example a free-throw-line point).");
        }
        Homography h = fitOrMirrored(floor, taps);
        double[][] mirroredFloor = mirrorX(floor);
        boolean mirrored = h == null;
        if (mirrored) {
            h = fitOrMirrored(mirroredFloor, taps);
            if (h == null) throw new IllegalArgumentException("The taps don't fit a court seen from above the floor. Check the landmarks and their left/right.");
            floor = mirroredFloor;
        }
        // How far are the taps from where the fitted court puts them?
        Homography toImg = h.inverse();
        double worst = 0;
        for (int i = 0; i < taps.length; i++) {
            double[] q = toImg.apply(floor[i][0], floor[i][1]);
            worst = Math.max(worst, Math.hypot(q[0] - taps[i][0], q[1] - taps[i][1]));
        }
        if (taps.length > 4 && worst > 0.12 * frameWidth) {
            throw new IllegalArgumentException(String.format(Locale.US,
                    "One tap is %.0f px away from where the others put it. Drag the wrong marker.", worst));
        }
        return new CourtCalibration(court, frameWidth, frameHeight, copy(taps), ids.clone(), h, toImg);
    }

    /** Fits taps (picture) to floor points (court); null when the result is a mirror image (impossible for a real camera). */
    private static Homography fitOrMirrored(double[][] floor, double[][] taps) {
        Homography h;
        try {
            h = Homography.fromPoints(taps, floor);
        } catch (IllegalArgumentException e) {
            return null;
        }
        // Court (0,0),(1,0),(0,1) goes round counter-clockwise from above; in the picture (y down) a real floor then
        // gives a NEGATIVE signed area, the same rule as for the key corners.
        Homography inv = h.inverse();
        double[][] tri = {inv.apply(0, 0), inv.apply(1, 0), inv.apply(0, 1)};
        for (double[] p : tri) if (Double.isNaN(p[0])) return null;
        return Homography.signedArea2(tri) < 0 ? h : null;
    }

    private static double[][] mirrorX(double[][] p) {
        double[][] m = new double[p.length][];
        for (int i = 0; i < p.length; i++) m[i] = new double[]{-p[i][0], p[i][1]};
        return m;
    }

    /**
     * True if some four of the points have no three on one line (needed for a perspective map: for example the two key corners
     * on the baseline plus the baseline middle are three points on one line, so they can't be the only support).
     */
    private static boolean spreadsInTwoDirections(double[][] p) {
        int n = p.length;
        for (int a = 0; a < n; a++)
            for (int b = a + 1; b < n; b++)
                for (int c = b + 1; c < n; c++)
                    for (int d = c + 1; d < n; d++) {
                        if (notLine(p[a], p[b], p[c]) && notLine(p[a], p[b], p[d]) && notLine(p[a], p[c], p[d]) && notLine(p[b], p[c], p[d])) return true;
                    }
        return false;
    }

    /** True if the three floor points form a triangle of at least 1 square metre. */
    private static boolean notLine(double[] a, double[] b, double[] c) {
        return Math.abs((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])) >= 2.0;
    }

    /** Builds a calibration from taps that were made as key corners ({@code ids == null}) or as named landmarks. */
    public static CourtCalibration build(CourtModel.Type type, int frameWidth, int frameHeight, int[] ids, double[][] taps) {
        return ids == null ? create(type, frameWidth, frameHeight, taps) : createFromLandmarks(type, frameWidth, frameHeight, ids, taps);
    }

    /** The same taps on another kind of court (the lines drawn change, the taps don't). */
    public CourtCalibration withCourt(CourtModel.Type type) {
        return build(type, frameWidth, frameHeight, landmarkIds, taps);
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

    /** The landmark of each tap (indexes into {@code court.landmarks()}), or null for the classic four key corners. */
    public int[] landmarkIds() {
        return landmarkIds == null ? null : landmarkIds.clone();
    }

    /** "FIBA|640|480|x1,y1;x2,y2;x3,y3;x4,y4" for saving in the settings. */
    public String toText() {
        StringBuilder sb = new StringBuilder(String.format(Locale.US, "%s|%d|%d|", court.type.name(), frameWidth, frameHeight));
        for (int i = 0; i < taps.length; i++) sb.append(i == 0 ? "" : ";").append(String.format(Locale.US, "%.2f,%.2f", taps[i][0], taps[i][1]));
        if (landmarkIds != null) {
            sb.append('|');
            for (int i = 0; i < landmarkIds.length; i++) sb.append(i == 0 ? "" : ",").append(landmarkIds[i]);
        }
        return sb.toString();
    }

    /** The calibration saved by {@link #toText}, or null if the text is missing or not valid. */
    public static CourtCalibration fromText(String text) {
        if (text == null || text.isEmpty()) return null;
        try {
            String[] parts = text.split("\\|");
            String[] pts = parts[3].split(";");
            double[][] taps = new double[pts.length][2];
            for (int i = 0; i < pts.length; i++) {
                String[] xy = pts[i].split(",");
                taps[i][0] = Double.parseDouble(xy[0]);
                taps[i][1] = Double.parseDouble(xy[1]);
            }
            CourtModel.Type type = CourtModel.Type.fromName(parts[0]);
            int w = Integer.parseInt(parts[1]), h = Integer.parseInt(parts[2]);
            if (parts.length > 4) {
                String[] idText = parts[4].split(",");
                int[] ids = new int[idText.length];
                for (int i = 0; i < ids.length; i++) ids[i] = Integer.parseInt(idText[i]);
                return createFromLandmarks(type, w, h, ids, taps);
            }
            return create(type, w, h, taps);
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
