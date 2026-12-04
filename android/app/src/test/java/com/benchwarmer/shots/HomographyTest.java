package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

public class HomographyTest {

    /** A known projective map to test against: some rotation, scale, shift and perspective. */
    private static double[] map(double x, double y) {
        double w = 1 + 0.0007 * x + 0.0011 * y;
        return new double[]{(1.2 * x + 0.3 * y + 40) / w, (-0.2 * x + 0.9 * y + 15) / w};
    }

    @Test
    public void recoversAKnownMapFromFourPoints_andMapsOtherPointsCorrectly() {
        double[][] src = {{0, 0}, {400, 20}, {380, 300}, {-10, 280}};
        double[][] dst = new double[4][];
        for (int i = 0; i < 4; i++) dst[i] = map(src[i][0], src[i][1]);
        Homography h = Homography.fromPoints(src, dst);
        Random rnd = new Random(1);
        for (int i = 0; i < 50; i++) {
            double x = -50 + 500 * rnd.nextDouble(), y = -50 + 400 * rnd.nextDouble();
            double[] expected = map(x, y), got = h.apply(x, y);
            assertEquals(expected[0], got[0], 1e-6);
            assertEquals(expected[1], got[1], 1e-6);
        }
    }

    @Test
    public void inverseGoesBack() {
        double[][] src = {{100, 400}, {500, 410}, {450, 150}, {160, 140}};            // a picture-like quad
        double[][] dst = {{-2.45, -1.575}, {2.45, -1.575}, {2.45, 4.225}, {-2.45, 4.225}};
        Homography h = Homography.fromPoints(src, dst);
        Homography back = h.inverse();
        for (double[] p : new double[][]{{300, 300}, {120, 390}, {480, 200}}) {
            double[] court = h.apply(p[0], p[1]);
            double[] again = back.apply(court[0], court[1]);
            assertEquals(p[0], again[0], 1e-6);
            assertEquals(p[1], again[1], 1e-6);
        }
        // The four given points land exactly on the court corners.
        for (int i = 0; i < 4; i++) {
            double[] c = h.apply(src[i][0], src[i][1]);
            assertEquals(dst[i][0], c[0], 1e-9);
            assertEquals(dst[i][1], c[1], 1e-9);
        }
    }

    @Test
    public void numbersAreWellBehavedForLargePixelValues() {
        // 1280-wide pictures and metre-sized court coordinates: very different scales.
        double[][] src = {{300, 900}, {1000, 920}, {950, 400}, {360, 390}};
        double[][] dst = {{-2.45, -1.575}, {2.45, -1.575}, {2.45, 4.225}, {-2.45, 4.225}};
        Homography h = Homography.fromPoints(src, dst);
        double[] mid = h.apply(655, 650);
        assertTrue(Math.abs(mid[0]) < 1.0 && mid[1] > 0 && mid[1] < 3);        // the middle of the picture quad is the middle of the key
    }

    @Test(expected = IllegalArgumentException.class)
    public void pointsOnALineAreRejected() {
        Homography.fromPoints(new double[][]{{0, 0}, {1, 1}, {2, 2}, {3, 3}}, new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}});
    }

    @Test(expected = IllegalArgumentException.class)
    public void identicalPointsAreRejected() {
        Homography.fromPoints(new double[][]{{5, 5}, {5, 5}, {5, 5}, {5, 5}}, new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}});
    }

    @Test
    public void convexQuadCheck() {
        assertTrue(Homography.isConvexQuad(new double[][]{{0, 0}, {10, 0}, {10, 10}, {0, 10}}));
        assertTrue(Homography.isConvexQuad(new double[][]{{0, 10}, {10, 10}, {10, 0}, {0, 0}}));            // other direction is fine
        assertFalse("crossed (a bow tie)", Homography.isConvexQuad(new double[][]{{0, 0}, {10, 10}, {10, 0}, {0, 10}}));
        assertFalse("dented", Homography.isConvexQuad(new double[][]{{0, 0}, {10, 0}, {2, 2}, {0, 10}}));
    }

    @Test
    public void signedAreaSign() {
        assertTrue(Homography.signedArea2(new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}) > 0);              // counter-clockwise
        assertTrue(Homography.signedArea2(new double[][]{{0, 0}, {0, 1}, {1, 1}, {1, 0}}) < 0);
    }

    @Test
    public void matrixRoundTrip() {
        Homography h = Homography.fromPoints(new double[][]{{0, 0}, {4, 0}, {4, 3}, {0, 3}}, new double[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}});
        Homography same = Homography.of(h.matrix());
        assertEquals(h.apply(2, 1.5)[0], same.apply(2, 1.5)[0], 1e-12);
    }
}
