package com.benchwarmer.shots;

/**
 * A "homography": the 3x3 matrix that turns points of one flat plane into points of another. Here it maps
 * picture pixels of the FLOOR to court coordinates in metres (and, inverted, back).
 *
 * Four points whose positions are known in both planes (the corners of the key, tapped in the picture) are enough
 * to find it. The calculation is the "direct linear transform" with normalised coordinates (the points are first
 * centred and scaled, which keeps the numbers well behaved), solved exactly for 4 points.
 *
 * Plain Java, no Android.
 */
public final class Homography {
    private final double[] h;                          // 9 numbers, row by row

    private Homography(double[] h) {
        this.h = h;
    }

    /** @param matrix the nine numbers of the 3x3 matrix, row by row */
    public static Homography of(double[] matrix) {
        if (matrix.length != 9) throw new IllegalArgumentException("need 9 numbers");
        return new Homography(matrix.clone());
    }

    /**
     * @param src four points {x, y} in the first plane (e.g. picture pixels)
     * @param dst the same four points in the second plane (e.g. court metres), in the same order
     * @throws IllegalArgumentException if the points are (nearly) on a line, so no unique solution exists
     */
    public static Homography fromPoints(double[][] src, double[][] dst) {
        if (src.length < 4 || src.length != dst.length) throw new IllegalArgumentException("at least 4 matching points are needed");
        int n = src.length;
        double[] ts = normalisation(src), td = normalisation(dst);
        double[][] a = new double[8][9];                  // 8 equations, 8 unknowns + right-hand side
        // With more than 4 points the equations can't all hold exactly: take the "least squares" solution (the one with the
        // smallest total error) by solving the normal equations Aᵀ·A·h = Aᵀ·b. With exactly 4 points this is the exact solution.
        double[][] rows = new double[2 * n][9];
        for (int i = 0; i < n; i++) {
            double x = ts[0] * src[i][0] + ts[1] * src[i][1] + ts[2];
            double y = ts[3] * src[i][0] + ts[4] * src[i][1] + ts[5];
            double u = td[0] * dst[i][0] + td[1] * dst[i][1] + td[2];
            double v = td[3] * dst[i][0] + td[4] * dst[i][1] + td[5];
            rows[2 * i] = new double[]{x, y, 1, 0, 0, 0, -u * x, -u * y, u};
            rows[2 * i + 1] = new double[]{0, 0, 0, x, y, 1, -v * x, -v * y, v};
        }
        for (double[] r : rows) {
            for (int i = 0; i < 8; i++) for (int j = 0; j < 9; j++) a[i][j] += r[i] * r[j];
        }
        double[] sol = solve(a);
        double[] hn = {sol[0], sol[1], sol[2], sol[3], sol[4], sol[5], sol[6], sol[7], 1};
        // Undo the normalisation: H = inverse(Td) * Hn * Ts.
        double[] tdMat = {td[0], td[1], td[2], td[3], td[4], td[5], 0, 0, 1};
        double[] tsMat = {ts[0], ts[1], ts[2], ts[3], ts[4], ts[5], 0, 0, 1};
        return new Homography(multiply(invert(tdMat), multiply(hn, tsMat)));
    }

    /** Maps a point; returns {x, y}, or {NaN, NaN} for a point at infinity. */
    public double[] apply(double x, double y) {
        double w = h[6] * x + h[7] * y + h[8];
        if (Math.abs(w) < 1e-12) return new double[]{Double.NaN, Double.NaN};
        return new double[]{(h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w};
    }

    /** The map in the other direction. */
    public Homography inverse() {
        return new Homography(invert(h));
    }

    public double[] matrix() {
        return h.clone();
    }

    /** True if the 4 points, in the given order, form a convex four-sided shape (no crossing, no dent). */
    public static boolean isConvexQuad(double[][] p) {
        double sign = 0;
        for (int i = 0; i < 4; i++) {
            double[] a = p[i], b = p[(i + 1) % 4], c = p[(i + 2) % 4];
            double cross = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]);
            if (Math.abs(cross) < 1e-9) return false;
            if (sign == 0) sign = Math.signum(cross);
            else if (Math.signum(cross) != sign) return false;
        }
        return true;
    }

    /** Twice the signed area of the polygon (positive = counter-clockwise when y points UP). */
    public static double signedArea2(double[][] p) {
        double s = 0;
        for (int i = 0; i < p.length; i++) {
            double[] a = p[i], b = p[(i + 1) % p.length];
            s += a[0] * b[1] - b[0] * a[1];
        }
        return s;
    }

    // ---- small linear algebra helpers ---------------------------------------------------------------------

    /** Scale and shift so the points have their centre at 0 and an average distance of sqrt(2): {a, b, tx, c, d, ty}. */
    private static double[] normalisation(double[][] p) {
        double cx = 0, cy = 0;
        for (double[] q : p) {
            cx += q[0] / p.length;
            cy += q[1] / p.length;
        }
        double mean = 0;
        for (double[] q : p) mean += Math.hypot(q[0] - cx, q[1] - cy) / p.length;
        if (mean < 1e-12) throw new IllegalArgumentException("the points are all the same");
        double s = Math.sqrt(2) / mean;
        return new double[]{s, 0, -s * cx, 0, s, -s * cy};
    }

    /** Gaussian elimination with row swapping on an 8 x 9 augmented matrix. */
    private static double[] solve(double[][] a) {
        int n = 8;
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int r = col + 1; r < n; r++) if (Math.abs(a[r][col]) > Math.abs(a[pivot][col])) pivot = r;
            if (Math.abs(a[pivot][col]) < 1e-9) throw new IllegalArgumentException("the points are on a line (or too close together)");
            double[] tmp = a[col];
            a[col] = a[pivot];
            a[pivot] = tmp;
            for (int r = col + 1; r < n; r++) {
                double f = a[r][col] / a[col][col];
                for (int c = col; c <= n; c++) a[r][c] -= f * a[col][c];
            }
        }
        double[] x = new double[n];
        for (int r = n - 1; r >= 0; r--) {
            double s = a[r][n];
            for (int c = r + 1; c < n; c++) s -= a[r][c] * x[c];
            x[r] = s / a[r][r];
        }
        return x;
    }

    private static double[] multiply(double[] a, double[] b) {
        double[] r = new double[9];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                for (int k = 0; k < 3; k++) r[3 * i + j] += a[3 * i + k] * b[3 * k + j];
            }
        }
        return r;
    }

    private static double[] invert(double[] m) {
        double a = m[0], b = m[1], c = m[2], d = m[3], e = m[4], f = m[5], g = m[6], hh = m[7], i = m[8];
        double det = a * (e * i - f * hh) - b * (d * i - f * g) + c * (d * hh - e * g);
        if (Math.abs(det) < 1e-18) throw new IllegalArgumentException("the matrix cannot be inverted");
        return new double[]{
                (e * i - f * hh) / det, (c * hh - b * i) / det, (b * f - c * e) / det,
                (f * g - d * i) / det, (a * i - c * g) / det, (c * d - a * f) / det,
                (d * hh - e * g) / det, (b * g - a * hh) / det, (a * e - b * d) / det};
    }
}
